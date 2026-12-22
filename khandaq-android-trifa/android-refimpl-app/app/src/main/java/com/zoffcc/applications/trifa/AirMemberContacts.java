package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.zoffcc.applications.sorm.FriendList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (inbox #81): the photos of the contacts behind the members of our groups. A member we traded IDs with
 * through a group (GroupContactExchange, #221) shows the photo of the contact they became wherever the member's
 * tile is drawn, while that contact is still ours; any other member keeps their initials, and their name stays the
 * one they have in the group.
 * <p>
 * The rows of a group ask on the main thread, row by row, so the answer never waits for the database (opening a
 * group was slow once for that, inbox #5): the links of a group are read in one go off the main thread the first time
 * the group is asked for, and kept; the screens in front hear when they are there. An exchange made in the group, and
 * a contact removed or with a new photo, make what was kept old, and the next ask reads it again.
 */
final class AirMemberContacts
{
    private static final String TAG = "AirMemberContacts";
    /** Reads that a forget overtook are made again this many times at most; then the screens ask again. */
    private static final int READ_ATTEMPTS = 3;

    /** Where the links and the photos come from. A unit test, which has no database, puts its own. */
    interface Source
    {
        /** Member key -> contact key, upper case, for one group (GroupContactExchange.contactsOfMembers). */
        Map<String, String> linksOf(String groupId);

        /** The contact's photo now (not loadable without one); null when the key is no contact of ours. */
        @Nullable
        ChatBubbleUiHelper.AvatarMeta photoOf(String contactKey);
    }

    static volatile Source SOURCE = new Source()
    {
        @Override
        public Map<String, String> linksOf(final String groupId)
        {
            return GroupContactExchange.contactsOfMembers(groupId);
        }

        @Override
        public ChatBubbleUiHelper.AvatarMeta photoOf(final String contactKey)
        {
            final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(contactKey);
            return friend == null ? null : ChatBubbleUiHelper.peer_avatar_meta(friend);
        }
    };

    /** Runs the reads the main thread asks for, one at a time. A test runs them when it wants. */
    static volatile Executor READER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-member-photos");
        thread.setDaemon(true);
        return thread;
    });

    /** Where the screens hear that what is kept changed: the main thread. A test hears at once. */
    static volatile Executor MAIN = command -> new Handler(Looper.getMainLooper()).post(command);

    /** A member we traded IDs with, and the contact they became. */
    private static final class Link
    {
        final String contactKey;
        /** Null while the key is no contact of ours (removed since). */
        @Nullable
        final ChatBubbleUiHelper.AvatarMeta photo;

        Link(final String contactKey, final ChatBubbleUiHelper.AvatarMeta photo)
        {
            this.contactKey = contactKey;
            this.photo = photo;
        }
    }

    private static final Object LOCK = new Object();
    /** Group id, lower case -> member key, upper case -> the contact behind them. Under LOCK. */
    private static final Map<String, Map<String, Link>> BY_GROUP = new HashMap<>();
    /** The groups a read is on its way for. Under LOCK. */
    private static final Set<String> READING = new HashSet<>();
    /** Moves on with every forget: a read that began before one keeps nothing. Under LOCK. */
    private static long forgets = 0L;
    private static final Set<Runnable> LISTENERS = new CopyOnWriteArraySet<>();

    private AirMemberContacts()
    {
    }

    /**
     * The photo of the contact behind this member of this group; null for a member who is no contact of ours, for a
     * contact without a photo, and while the group's links are on their way (the first ask of a group sends for them;
     * the listeners hear when they are kept). Never reads the database: for the main thread, row by row.
     */
    @Nullable
    static ChatBubbleUiHelper.AvatarMeta photoOf(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final Link link = linkOf(groupId, memberKey);
        return link == null || link.photo == null || !link.photo.loadable ? null : link.photo;
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 2): the key of the contact behind this member, whose word
     * on who sees them online counts first (AirMemberPresence); null for a member nobody is known behind, and while the
     * group's links are on their way, as {@link #photoOf} has it. A contact removed since has no link and asks nothing.
     */
    @Nullable
    static String contactOf(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final Link link = linkOf(groupId, memberKey);
        return link == null ? null : link.contactKey;
    }

    /** The groups whose links are kept, those of every group open now among them, with this contact behind a member. */
    static List<String> groupsOf(@Nullable final String contactKey)
    {
        final List<String> groups = new ArrayList<>();
        final String contact = ContactIds.cleanKey(contactKey);
        if (contact == null)
        {
            return groups;
        }
        synchronized (LOCK)
        {
            for (final Map.Entry<String, Map<String, Link>> group : BY_GROUP.entrySet())
            {
                for (final Link link : group.getValue().values())
                {
                    if (contact.equals(link.contactKey))
                    {
                        groups.add(group.getKey());
                        break;
                    }
                }
            }
        }
        return groups;
    }

    /** The link of this member as it is kept; the first ask of a group sends for its links. */
    @Nullable
    private static Link linkOf(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        final String member = ContactIds.cleanKey(memberKey);
        if (gid == null || member == null)
        {
            return null;
        }
        final Map<String, Link> links;
        final boolean send;
        synchronized (LOCK)
        {
            links = BY_GROUP.get(gid);
            send = links == null && READING.add(gid);
        }
        if (send)
        {
            sendForLinks(gid);
        }
        return links == null ? null : links.get(member);
    }

    /**
     * Reads the links of a group here and now unless they are kept: for a screen that reads its group off the main
     * thread anyway, so that its first look has the photos. The listeners hear nothing: that screen draws them.
     */
    static void readNow(@Nullable final String groupId)
    {
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        if (gid == null)
        {
            return;
        }
        synchronized (LOCK)
        {
            if (BY_GROUP.containsKey(gid))
            {
                return;
            }
        }
        read(gid);
    }

    /** Hears, on the main thread, that the photos of members may be others now: the rows drawn before are old. */
    static void addListener(@Nullable final Runnable listener)
    {
        if (listener != null)
        {
            LISTENERS.add(listener);
        }
    }

    static void removeListener(@Nullable final Runnable listener)
    {
        if (listener != null)
        {
            LISTENERS.remove(listener);
        }
    }

    /** An exchange was made in this group: its links are read again when next asked for. */
    static void forgetGroup(@Nullable final String groupId)
    {
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        if (gid == null)
        {
            return;
        }
        final boolean kept;
        synchronized (LOCK)
        {
            forgets++;
            kept = BY_GROUP.remove(gid) != null;
        }
        if (kept)
        {
            tell();
        }
    }

    /** A contact was removed, or has a new photo: every group with a member behind them is read again. */
    static void forgetContact(@Nullable final String contactKey)
    {
        final String contact = ContactIds.cleanKey(contactKey);
        if (contact == null)
        {
            return;
        }
        boolean kept = false;
        synchronized (LOCK)
        {
            forgets++;
            final Iterator<Map<String, Link>> groups = BY_GROUP.values().iterator();
            while (groups.hasNext())
            {
                for (final Link link : groups.next().values())
                {
                    if (contact.equals(link.contactKey))
                    {
                        groups.remove();
                        kept = true;
                        break;
                    }
                }
            }
        }
        if (kept)
        {
            tell();
        }
    }

    /** Another profile: nothing kept is theirs. */
    static void forgetAll()
    {
        final boolean kept;
        synchronized (LOCK)
        {
            forgets++;
            kept = !BY_GROUP.isEmpty();
            BY_GROUP.clear();
        }
        if (kept)
        {
            tell();
        }
    }

    private static void sendForLinks(final String gid)
    {
        try
        {
            READER.execute(() -> {
                final Boolean kept = read(gid);
                synchronized (LOCK)
                {
                    READING.remove(gid);
                }
                // Links to show, or a read that forgets kept overtaking: the screens draw again, and ask again.
                if (kept == null || kept)
                {
                    tell();
                }
            });
        }
        catch (RuntimeException e)
        {
            synchronized (LOCK)
            {
                READING.remove(gid);
            }
            Log.i(TAG, "send:EE:" + e.getMessage());
        }
    }

    /**
     * Reads the group's links and keeps them, unless a forget came in between. True when it kept a member behind
     * whom a contact is, false when it kept none or the database is not there (a profile switching: nothing is kept,
     * the next ask reads again), null when forgets kept overtaking it.
     */
    @Nullable
    private static Boolean read(final String gid)
    {
        for (int attempt = 0; attempt < READ_ATTEMPTS; attempt++)
        {
            final long before;
            synchronized (LOCK)
            {
                before = forgets;
            }
            final Map<String, Link> links;
            try
            {
                links = load(gid);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "read:EE:" + e.getMessage());
                return false;
            }
            synchronized (LOCK)
            {
                if (forgets == before)
                {
                    BY_GROUP.put(gid, links);
                    return anyContact(links);
                }
            }
        }
        return null;
    }

    private static Map<String, Link> load(final String gid)
    {
        final Source source = SOURCE;
        final Map<String, String> links = source.linksOf(gid);
        if (links == null || links.isEmpty())
        {
            return Collections.emptyMap();
        }
        final Map<String, Link> kept = new HashMap<>();
        final Map<String, ChatBubbleUiHelper.AvatarMeta> photos = new HashMap<>();
        for (final Map.Entry<String, String> link : links.entrySet())
        {
            final String member = ContactIds.cleanKey(link.getKey());
            final String contact = ContactIds.cleanKey(link.getValue());
            if (member == null || contact == null)
            {
                continue;
            }
            if (!photos.containsKey(contact))
            {
                photos.put(contact, source.photoOf(contact));
            }
            // No contact of ours (any more): no photo, the member keeps their initials. The link is kept all the
            // same: the exchange's rows outlive the contact, so one added again by their ID is behind the member
            // again (GroupContactExchange.contactOfMember), and their photo coming reads the group again.
            kept.put(member, new Link(contact, photos.get(contact)));
        }
        return Collections.unmodifiableMap(kept);
    }

    /** Whether a contact of ours is behind one of these members now. */
    private static boolean anyContact(final Map<String, Link> links)
    {
        for (final Link link : links.values())
        {
            if (link.photo != null)
            {
                return true;
            }
        }
        return false;
    }

    private static void tell()
    {
        if (LISTENERS.isEmpty())
        {
            return;
        }
        try
        {
            MAIN.execute(() -> {
                for (final Runnable listener : LISTENERS)
                {
                    try
                    {
                        listener.run();
                    }
                    catch (Throwable e)
                    {
                        Log.i(TAG, "listener:EE:" + e.getMessage());
                    }
                }
            });
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "tell:EE:" + e.getMessage());
        }
    }
}
