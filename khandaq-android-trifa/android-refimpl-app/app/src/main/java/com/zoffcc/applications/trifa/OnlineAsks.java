package com.zoffcc.applications.trifa;

import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 12.5): what this profile keeps of who sees whom online: our own
 * setting ({@link OnlineSeenBy}) with the mark that it was changed at some time, and who of the contacts and of the
 * members of our groups asked not to be shown online.
 *
 * <p>All of it stands in the profile's encrypted globals table, beside its block list: one row for the setting, there
 * once it was changed (the mark), and one for each who asks: "may be shown" takes the row away, so one who never said
 * anything and one who may be shown are the same. A member's request goes to disk only with the row of the member
 * (HelperGroup, GroupPeerDB); one that comes before their join waits in memory for it, so a stranger who comes with a
 * new key each time adds nothing here beyond the rows of members. A contact's goes with the contact, a member's as they
 * leave, are removed, or the group is left.
 *
 * <p>Read whole once for a profile, then from memory: any thread asks, the main thread for every row it draws. Changes
 * are taken into memory at once and written on one background thread, in order.
 */
final class OnlineAsks
{
    private static final String TAG = "trifa.OnlineAsks";

    /** The setting, one of the values of OnlineSeenBy; the row is there once the setting was changed: the mark. */
    static final String SETTING_ROW = "kq_online_seen_by";
    /** A contact who asks: their key, upper case, follows. */
    static final String CONTACT_ROW = "kq_online_ask_contact:";
    /** A member who asks: "{group id, lower case}:{their key there, upper case}" follows. */
    static final String MEMBER_ROW = "kq_online_ask_member:";
    /** All three, by the keyLike pattern of what their keys start with (its "_" escaped). */
    private static final String ROWS_START = "kq_online_";
    private static final String ROWS_LIKE = "kq\\_online\\_%";
    private static final String ASKS = "1";
    /** The requests that wait in memory for the row of their member, at most; past it the oldest go. */
    static final int MAX_WAITING = 1024;
    private static final long IMPORT_WAIT_S = 20L;

    /** Whether this device keeps a row of the member. A unit test, which has no database, answers instead. */
    interface Members
    {
        boolean has(String groupId, String memberKey);
    }

    /**
     * The rows whose keys start with prefix, found by the keyLike pattern like (its "_" escaped). KHANDAQ
     * (docs/KEEP-HISTORY.md, SYS-08): a read that does not go through throws.
     */
    interface Scan
    {
        List<Map.Entry<String, String>> rows(String like, String prefix) throws HelperGeneric.GOptsUnread;
    }

    static volatile GroupMessageTombstones.Rows ROWS = HelperMessageDelete.G_OPTS_ROWS;
    static volatile Scan SCAN = GroupContactExchange::scanDatabase;
    static volatile Members MEMBERS = (groupId, memberKey) ->
            HelperGroup.lookup_group_peer_by_pubkey(groupId, memberKey) != null;
    /** The profile whose rows are read and written: its database. */
    static volatile java.util.function.Supplier<Object> PROFILE = () -> TrifaToxService.orma;
    /** Writes, one after the other. */
    static volatile Executor WRITER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-online-asks");
        thread.setDaemon(true);
        return thread;
    });
    /** What is open draws the presence it shows again. */
    static volatile Shown SHOWN = new Shown();

    /** What one profile keeps, in memory. */
    private static final class Kept
    {
        /** The profile's database it was read from: another profile opens another one, and this is not theirs. */
        final Object profile;
        volatile OnlineSeenBy setting = OnlineSeenBy.EVERYONE;
        /** The setting as it stands on disk; null while it was never changed. */
        @Nullable
        volatile OnlineSeenBy told = null;
        final Set<String> contacts = ConcurrentHashMap.newKeySet();
        final Set<String> members = ConcurrentHashMap.newKeySet();
        /** The members whose request stands on disk. The writer's thread alone, once this is read. */
        final Set<String> written = new HashSet<>();
        /** The members whose request waits for their row, the oldest first. The writer's thread alone. */
        final Set<String> waiting = new LinkedHashSet<>();

        Kept(final Object profile)
        {
            this.profile = profile;
        }
    }

    private static final Object LOCK = new Object();
    @Nullable
    private static volatile Kept kept = null;

    private OnlineAsks()
    {
    }

    // ---- our own setting ----

    /** Who sees that we are online, as Settings show it. */
    static OnlineSeenBy setting()
    {
        return kept().setting;
    }

    /**
     * What the others are told: the setting as it stands on disk, for one that went and was not kept would stand with
     * them for good. Null while the setting of this profile was never changed: then no packet goes to anybody.
     */
    @Nullable
    static OnlineSeenBy told()
    {
        return kept().told;
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): what the others are told, for a backup; as told, for now. */
    @Nullable
    static OnlineSeenBy toldOrFail() throws HelperGeneric.GOptsUnread
    {
        return told();
    }

    /**
     * KHANDAQ (SYS-08): whether what this profile keeps reads, read again now, for the choice of the person in
     * Settings; always, for now.
     */
    static boolean readsNow()
    {
        return true;
    }

    /**
     * The person chose who sees that they are online. The same choice again does nothing. KHANDAQ (SYS-08): whether
     * the choice is kept; always, for now.
     */
    static boolean choose(final OnlineSeenBy now)
    {
        final Kept k = kept();
        synchronized (k)
        {
            if (k.setting == now)
            {
                return true;
            }
            k.setting = now;
        }
        write(k, () -> {
            final OnlineSeenBy before = k.told == null ? OnlineSeenBy.EVERYONE : k.told;
            final OnlineSeenBy chosen = k.setting;
            ROWS.put(SETTING_ROW, chosen.value);
            k.told = chosen;
            OnlineAskSender.settingChosen(before, chosen);
        });
        SHOWN.everybody();
        return true;
    }

    /**
     * A Tox save takes the place of this profile (section 12.9, rule 2): what the others asked was said to another one,
     * and what this one said before nobody here knows, so its setting counts as changed: a contact may keep a request
     * that Settings no longer show, and only a packet corrects it. Written before this returns: toxcore starts next.
     */
    static void profileImported()
    {
        final Kept k = kept();
        k.contacts.clear();
        k.members.clear();
        final FutureTask<Void> all = new FutureTask<>(() -> {
            if (k.profile == PROFILE.get() && ROWS.ready())
            {
                k.written.clear();
                k.waiting.clear();
                for (final Map.Entry<String, String> row : SCAN.rows(ROWS_LIKE, ROWS_START))
                {
                    if (!SETTING_ROW.equals(row.getKey()))
                    {
                        ROWS.remove(row.getKey());
                    }
                }
                ROWS.put(SETTING_ROW, k.setting.value);
                k.told = k.setting;
            }
            return null;
        });
        try
        {
            WRITER.execute(all);
            all.get(IMPORT_WAIT_S, TimeUnit.SECONDS);
        }
        catch (Exception e)
        {
            Log.i(TAG, "profileImported:EE:" + e.getClass().getSimpleName());
        }
    }

    // ---- a contact ----

    /** Whether this contact asked not to be shown online. */
    static boolean contactAsks(@Nullable final String contactKey)
    {
        final Set<String> contacts = kept().contacts;
        // Nobody asks, as a rule: no key is looked at then.
        final String key = contacts.isEmpty() ? null : ContactIds.cleanKey(contactKey);
        return key != null && contacts.contains(key);
    }

    /** A packet 163 from a friend, on toxcore's thread; one that is not whole is dropped (section 12.3). */
    static void onPacket(final long friendNumber, @Nullable final byte[] data, final long length)
    {
        try
        {
            final Boolean asks = OnlineSeenBy.readContact(data, length);
            if (asks != null)
            {
                contactSaid(HelperFriend.tox_friend_get_public_key__wrapper(friendNumber), asks);
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getClass().getSimpleName());
        }
    }

    /** What a contact said last. A copy of what is kept writes nothing and draws nothing. */
    static void contactSaid(@Nullable final String contactKey, final boolean asks)
    {
        final Kept k = kept();
        final String key = ContactIds.cleanKey(contactKey);
        final boolean changed = key != null && (asks ? k.contacts.add(key) : k.contacts.remove(key));
        // KHANDAQ (PRS-03, the owner's task 36): with the list's log (trifa.AirPresence), the first seconds after a
        // start: when a contact's word came and whether it changed what this profile keeps. Debug builds only; no key.
        HelperGeneric.logI(TAG, "contactSaid:asks=" + asks + (changed ? ":kept now" : ":as kept"));
        if (!changed)
        {
            return;
        }
        writeContact(k, key);
        SHOWN.contact(key);
    }

    /** The contact was removed: what they asked goes with them. */
    static void contactGone(@Nullable final String contactKey)
    {
        final Kept k = kept();
        final String key = ContactIds.cleanKey(contactKey);
        if (key != null && k.contacts.remove(key))
        {
            writeContact(k, key);
        }
    }

    private static void writeContact(final Kept k, final String key)
    {
        write(k, () -> {
            // As it is by now: a later packet may have said otherwise.
            if (k.contacts.contains(key))
            {
                ROWS.put(CONTACT_ROW + key, ASKS);
            }
            else
            {
                ROWS.remove(CONTACT_ROW + key);
            }
        });
    }

    // ---- a member ----

    /** Whether anybody of this profile asks: as a rule nobody does, and nothing of a member needs to be looked up. */
    static boolean anybodyAsks()
    {
        final Kept k = kept();
        return !k.contacts.isEmpty() || !k.members.isEmpty();
    }

    /** Whether this member of this group asked not to be shown online, in memory or on disk. */
    static boolean memberAsks(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final Set<String> members = kept().members;
        final String id = members.isEmpty() ? null : memberId(groupId, memberKey);
        return id != null && members.contains(id);
    }

    /**
     * A custom packet of a group, private or not, on toxcore's thread: true when it is one of ours, read here. One that
     * is not whole is none of ours (section 12.3): it goes on as an unknown one. Who sent it is the key toxcore gives
     * for the peer, before their join too.
     */
    static boolean onMemberPacket(final long groupNumber, final long peerId, @Nullable final byte[] data,
                                  final long length)
    {
        final Boolean asks = OnlineSeenBy.readMember(data, length);
        if (asks == null)
        {
            return false;
        }
        try
        {
            memberSaid(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),
                       HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId), asks);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onMemberPacket:EE:" + e.getClass().getSimpleName());
        }
        return true;
    }

    /** What a member said last; it may come before their join. */
    static void memberSaid(@Nullable final String groupId, @Nullable final String memberKey, final boolean asks)
    {
        final Kept k = kept();
        final String id = memberId(groupId, memberKey);
        if (id == null || !(asks ? k.members.add(id) : k.members.remove(id)))
        {
            return;
        }
        write(k, () -> writeMember(k, id));
        SHOWN.member(groupOf(id));
    }

    /** This device wrote the row of a member (HelperGroup): a request that waited for it goes to disk. */
    static void memberRowWritten(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final Kept k = kept();
        final String id = k.members.isEmpty() ? null : memberId(groupId, memberKey);
        if (id != null && k.members.contains(id))
        {
            write(k, () -> writeMember(k, id));
        }
    }

    /** The member left or was removed: one who comes back says it again. */
    static void memberGone(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final Kept k = kept();
        final String id = k.members.isEmpty() ? null : memberId(groupId, memberKey);
        if (id != null && k.members.remove(id))
        {
            write(k, () -> writeMember(k, id));
        }
    }

    /** The group was left or deleted: what its members asked goes with it. */
    static void groupGone(@Nullable final String groupId)
    {
        final Kept k = kept();
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        if (gid == null)
        {
            return;
        }
        for (final String id : new ArrayList<>(k.members))
        {
            if (gid.equals(groupOf(id)) && k.members.remove(id))
            {
                write(k, () -> writeMember(k, id));
            }
        }
    }

    /** On the writer's thread: the row of a member's request as it is by now. */
    private static void writeMember(final Kept k, final String id)
    {
        final boolean asks = k.members.contains(id);
        final boolean known = asks && MEMBERS.has(groupOf(id), id.substring(id.indexOf(':') + 1));
        if (asks && !known)
        {
            // Before their join: it waits in memory, never on disk without a row of theirs.
            k.waiting.add(id);
            final Iterator<String> oldest = k.waiting.iterator();
            while (k.waiting.size() > MAX_WAITING && oldest.hasNext())
            {
                k.members.remove(oldest.next());
                oldest.remove();
            }
            return;
        }
        k.waiting.remove(id);
        if (asks && k.written.add(id))
        {
            ROWS.put(MEMBER_ROW + id, ASKS);
        }
        else if (!asks && k.written.remove(id))
        {
            ROWS.remove(MEMBER_ROW + id);
        }
    }

    /** "{group id, lower case}:{key, upper case}"; null when one of the two is not one. */
    @Nullable
    private static String memberId(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        final String key = gid == null ? null : ContactIds.cleanKey(memberKey);
        return key == null ? null : gid + ":" + key;
    }

    private static String groupOf(final String memberId)
    {
        return memberId.substring(0, memberId.indexOf(':'));
    }

    // ---- the profile's rows ----

    /** Reads what the open profile keeps, off the caller's thread, before a screen has to wait for it. */
    static void readLater()
    {
        WRITER.execute(OnlineAsks::kept);
    }

    private static Kept kept()
    {
        final Object profile = PROFILE.get();
        final Kept now = kept;
        if (now != null && (now.profile == profile || profile == null))
        {
            return now;
        }
        if (profile == null)
        {
            // No database is open yet: nothing is kept of anybody.
            return new Kept(null);
        }
        synchronized (LOCK)
        {
            final Kept again = kept;
            if (again != null && again.profile == profile)
            {
                return again;
            }
            final Kept read = read(profile);
            kept = read;
            return read;
        }
    }

    private static Kept read(final Object profile)
    {
        final Kept k = new Kept(profile);
        List<Map.Entry<String, String>> rows;
        try
        {
            rows = SCAN.rows(ROWS_LIKE, ROWS_START);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            rows = Collections.emptyList();
        }
        for (final Map.Entry<String, String> row : rows)
        {
            final String key = row.getKey();
            if (SETTING_ROW.equals(key))
            {
                k.setting = OnlineSeenBy.of(row.getValue());
                k.told = k.setting;
            }
            else if (key.startsWith(CONTACT_ROW))
            {
                final String contact = ContactIds.cleanKey(key.substring(CONTACT_ROW.length()));
                if (contact != null)
                {
                    k.contacts.add(contact);
                }
            }
            else if (key.startsWith(MEMBER_ROW))
            {
                final int colon = key.lastIndexOf(':');
                final String id = memberId(key.substring(MEMBER_ROW.length(), Math.max(MEMBER_ROW.length(), colon)),
                                           key.substring(colon + 1));
                if (id != null)
                {
                    k.members.add(id);
                    k.written.add(id);
                }
            }
        }
        return k;
    }

    private static void write(final Kept k, final Runnable change)
    {
        WRITER.execute(() -> {
            try
            {
                // Another profile was opened since, or none is: these rows are not in it.
                if (k.profile != null && k.profile == PROFILE.get() && ROWS.ready())
                {
                    change.run();
                }
            }
            catch (Throwable e)
            {
                Log.i(TAG, "write:EE:" + e.getClass().getSimpleName());
            }
        });
    }

    /** What shows of somebody's presence changed: what is open says it at once (section 12.6, rule 6). */
    static class Shown
    {
        /** Our own setting changed. */
        void everybody()
        {
            AirRepository.requestRefresh();
            AirMemberPresence.changed(null);
        }

        /** A contact asks otherwise: their rows and chat, and the members who stand for them in our groups. */
        void contact(final String contactKey)
        {
            // KHANDAQ (PRS-03): a report Air's first seconds online wait for, as for a link.
            AirRepository.presenceReported();
            AirMemberPresence.contactChanged(contactKey);
        }

        /** A member of this group does: what is open of it, and the chat of a contact who is "online in" it. */
        void member(final String groupId)
        {
            AirRepository.requestChatRefresh();
            AirMemberPresence.changed(groupId);
        }
    }
}
