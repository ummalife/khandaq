package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): a group's moderation on this device: the packets {@code 02 6F} and
 * {@code 02 70} as they come (both packet paths of MainActivity, before the mute check), the entries held for each
 * group (rules 11, 16 and 73), what they take from this device's rows (sections 6 and 7, by the platform), what goes to
 * a peer that joins and to a banned peer (rules 24 and 28), the asks of a joiner and the answers of a manager (rules 25
 * to 27), a manager's action here (rules 8, 23 and 43), and our own device removed or banned (rules 39 to 41).
 * GroupModerationRules holds the rules; this holds the entries, the clock and the timers.
 *
 * <p>Every change runs on one thread of its own. What the other threads read (who is banned, the ban list, the line of
 * a group that we left) is a store that is never changed once it is published. Logs name a group by its number and say
 * how many entries came or went, never a key or a name (rule 77).
 */
final class GroupModeration
{
    private static final String TAG = "trifa.Moderation";

    /** The preferences of this contract: the entries of each group and its line (rule 73), never in a backup. */
    static final String PREFS_NAME = "group_moderation";
    private static final String ENTRIES = "entries:";
    private static final String LINE = "line:";

    /** What an action made here came to. */
    enum Result
    {
        DONE,
        /**
         * Not a founder or moderator of the group now, a member whom rule 1 keeps from us, our own key, nothing to do,
         * or a group that we left (rules 1 and 3).
         */
        NOT_ALLOWED,
        /** The group is not connected on this device (rule 3). */
        NOT_CONNECTED,
        /** The store refused it, or an entry would not read (rule 18). */
        FAILED
    }

    /** Told on the main thread when a group's entries or its line changed on this device. */
    interface Listener
    {
        void onGroupModerationChanged(String groupId);
    }

    /**
     * What a manager does at once (rules 8, 10 and 43), in the order its entries go: the deletion of each message
     * chosen, Delete all from, Ban, or Unban.
     */
    static final class Action
    {
        private final List<Wanted> wanted = new ArrayList<>();

        /** The deletion of a member's text by its id, the u32 of its {@code 01 42} (rule 18). */
        Action deleteText(final String author, final long textId)
        {
            wanted.add(new Wanted(GroupModerationRules.KIND_DELETION, author, GroupModerationRules.ANCHOR_TEXT,
                                  GroupModerationRules.textAnchor(textId)));
            return this;
        }

        /** The deletion of a member's file by its 32-byte id; any other length reads as no entry (rule 18). */
        Action deleteFile(final String author, final byte[] fileId)
        {
            wanted.add(new Wanted(GroupModerationRules.KIND_DELETION, author, GroupModerationRules.ANCHOR_FILE,
                                  fileId.length == GroupModerationRules.KEY_SIZE ? fileId.clone()
                                                                                  : new byte[GroupModerationRules.KEY_SIZE]));
            return this;
        }

        /** Delete all from: every message of the group that the member sent up to now (rule 31). */
        Action purge(final String author)
        {
            wanted.add(new Wanted(GroupModerationRules.KIND_PURGE, author, GroupModerationRules.ANCHOR_NONE, null));
            return this;
        }

        Action ban(final String author)
        {
            wanted.add(new Wanted(GroupModerationRules.KIND_BAN, author, GroupModerationRules.ANCHOR_NONE, null));
            return this;
        }

        Action unban(final String author)
        {
            wanted.add(new Wanted(GroupModerationRules.KIND_UNBAN, author, GroupModerationRules.ANCHOR_NONE, null));
            return this;
        }
    }

    /** One entry of an action, before its {@code at}, which the writer sets from what it holds (rule 13). */
    private static final class Wanted
    {
        final int kind;
        final String key;
        final int anchorKind;
        final byte[] anchor;

        Wanted(final int kind, final String key, final int anchorKind, @Nullable final byte[] anchor)
        {
            this.kind = kind;
            this.key = GroupPhotoRules.key(key);
            this.anchorKind = anchorKind;
            this.anchor = anchor == null ? new byte[GroupModerationRules.KEY_SIZE] : anchor;
        }

        /** The entry, or null for a key that is not 64 hex digits. */
        @Nullable
        GroupModerationRules.Entry entry(final GroupModerationRules.Store held, final long nowSeconds)
        {
            final byte[] k = GroupContactPackets.fromHex(key, GroupModerationRules.KEY_SIZE);
            if (k == null)
            {
                return null;
            }
            final GroupModerationRules.Entry before = kind == GroupModerationRules.KIND_PURGE ? held.purge(key)
                                                      : kind == GroupModerationRules.KIND_DELETION ? null
                                                                                                   : held.register(key);
            final long at = GroupModerationRules.writeAt(kind, before == null ? 0L : before.at(), nowSeconds);
            return GroupModerationRules.Entry.of(kind, k, at, anchorKind, anchor);
        }
    }

    /** What GroupModeration needs of the app: its thread, its clock, its preferences, toxcore and the group's log. */
    interface Platform
    {
        long nowMs();

        int random(int bound);

        /** Runs on the moderation's thread. */
        void run(Runnable task);

        /** Runs on the moderation's thread after the delay; what it returns cancels it. */
        Runnable schedule(Runnable task, long delayMs);

        /** Runs on the moderation's thread and waits for its result. */
        <T> T call(Callable<T> task) throws Exception;

        /** The preferences of this contract, or null while the app has no context yet. */
        @Nullable
        SharedPreferences prefs();

        long groupNumber(String groupId);

        @Nullable
        String groupId(long groupNumber);

        boolean connected(long groupNumber);

        int selfRole(long groupNumber);

        @Nullable
        String selfKey(long groupNumber);

        int peerRole(long groupNumber, long peerId);

        @Nullable
        String peerKey(long groupNumber, long peerId);

        /** The peer number of a member online by its key, below 0 when it is not online. */
        long peerId(String groupId, String peerKey);

        /**
         * The role of a member by key (rule 1): toxcore's while it lists them, else the one kept here for the key,
         * else member.
         */
        int memberRole(String groupId, long groupNumber, String key);

        boolean sendGroup(long groupNumber, byte[] packet);

        boolean sendPrivate(long groupNumber, long peerId, byte[] packet);

        /** toxcore's removal of a member online (rules 8 and 28). */
        boolean remove(String groupId, long groupNumber, long peerId, String key);

        /**
         * What a deletion or a purge takes from this device's rows (rules 30, 31 and 34); {@code moment}: taken at the
         * moment of the action, ours or with bit 0.
         */
        void apply(String groupId, GroupModerationRules.Entry entry, boolean moment);

        /** Our own device leaves the group and keeps it as a group that we left, its line kept already (rule 39). */
        void leave(String groupId, long groupNumber);

        /** The listeners, on the main thread. */
        void changed(String groupId);
    }

    private static volatile GroupModeration instance;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private final Platform platform;
    /** The entries of each group as every thread reads them: a store put here is never changed again. */
    private final ConcurrentHashMap<String, GroupModerationRules.Store> views = new ConcurrentHashMap<>();
    private final Object viewsLock = new Object();

    // Everything below is the moderation's thread's alone.
    /** The asks of a joiner (rule 25), the one that waits for its answer, and the pace of the answers (rule 27). */
    private final Map<String, GroupModerationRules.Asks> asks = new HashMap<>();
    private final Map<String, Runnable> askWaits = new HashMap<>();
    private final Map<String, GroupModerationRules.AnswerPace> paces = new HashMap<>();

    /** The red step of the series: the code of this rule comes in the next commit. */
    private static UnsupportedOperationException notYet(final int rule)
    {
        return new UnsupportedOperationException("docs/GROUP-MODERATION.md rule " + rule + " is not here yet");
    }

    GroupModeration(final Platform platform)
    {
        this.platform = platform;
    }

    static GroupModeration get()
    {
        GroupModeration g = instance;
        if (g == null)
        {
            synchronized (GroupModeration.class)
            {
                g = instance;
                if (g == null)
                {
                    g = new GroupModeration(new AppPlatform());
                    instance = g;
                }
            }
        }
        return g;
    }

    /** Tests: the GroupModeration the static calls use. */
    static void use(@Nullable final GroupModeration moderation)
    {
        instance = moderation;
    }

    // ---- what the rest of the app calls ----

    /** Whether a group's custom packet is this contract's ({@code 02 6F} or {@code 02 70}), whatever its length. */
    static boolean isOurs(final byte[] data, final long length)
    {
        return GroupModerationRules.isOurs(data, length);
    }

    /** A packet of this contract from a peer, by either path (rule 22): its role and key as toxcore gives them now. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        get().packet(groupNumber, peerId, data, length);
    }

    /** toxcore's peer join (rules 24 and 28). */
    static void onPeerJoined(final long groupNumber, final long peerId)
    {
        get().peerJoined(groupNumber, peerId, true);
    }

    /** A manager made a peer member, from observer or from moderator: it counts as a peer that joins (rule 24). */
    static void onMadeMember(final long groupNumber, final long peerId)
    {
        get().peerJoined(groupNumber, peerId, false);
    }

    /** toxcore's join of our own: three asks again (rule 25). */
    static void onSelfJoined(final long groupNumber)
    {
        get().selfJoined(groupNumber);
    }

    /**
     * toxcore removed us, by its moderation event of a kick whose target is our own peer (rules 39 and 42). Done at
     * once, on toxcore's thread: the group is left before anything could connect it again.
     */
    static void onRemoved(final long groupNumber)
    {
        get().removed(groupNumber);
    }

    /** A group went from this device, deleted or left with its history deleted (rule 74). */
    static void groupGone(@Nullable final String groupId)
    {
        if (GroupPhotoBook.id(groupId) != null)
        {
            get().gone(groupId);
        }
    }

    /** Every group went: a profile was imported over this one. */
    static void everythingGone()
    {
        get().allGone();
    }

    /** We are in the group again, by an invitation, its ID or its link: the line of a removal goes (rule 39). */
    static void joinedAgain(@Nullable final String groupId)
    {
        get().lineGone(groupId);
    }

    /** The line kept with a group that we left: {@link GroupModerationRules#LINE_REMOVED}, banned, or null. */
    @Nullable
    static String line(@Nullable final String groupId)
    {
        return get().lineOf(groupId);
    }

    /** Rule 40: a join of the group is refused while it is kept with the line of a ban. */
    static boolean refusesJoin(@Nullable final String groupId)
    {
        return GroupModerationRules.refusesJoin(line(groupId));
    }

    /** The words of a group that we left, in place of its field and under its name (rules 39 and 40). */
    static int leftWords(@Nullable final String groupId)
    {
        throw notYet(39);
    }

    /**
     * The words of a join from an invitation's card that did not go: the line of a ban for a group kept with it
     * (rule 40), else {@code otherwise}.
     */
    static int joinFailedWords(@Nullable final AirInviteStore.Invite invite, final int otherwise)
    {
        throw notYet(40);
    }

    /** Whether a member's key is banned here (rule 11). */
    static boolean banned(@Nullable final String groupId, @Nullable final String key)
    {
        final String g = GroupPhotoBook.id(groupId);
        return g != null && GroupPhotoBook.id(key) != null && get().view(g).banned(key);
    }

    /** The bans held for a group, the newest first (rule 44). */
    static List<GroupModerationRules.Entry> bans(@Nullable final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        return g == null ? Collections.emptyList() : get().view(g).bans();
    }

    /**
     * A manager's action here (rules 8, 23 and 43): done once its entries are held and went to the group. It waits
     * for the moderation's thread, so never on the main thread.
     */
    static Result moderate(@Nullable final String groupId, final Action action)
    {
        return get().act(groupId, action);
    }

    static void addListener(final Listener listener)
    {
        LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(final Listener listener)
    {
        LISTENERS.remove(listener);
    }

    // ---- the entries held (rules 11, 16 and 73) ----

    /** Every entry held for a group, in ascending order of its bytes. */
    List<GroupModerationRules.Entry> held(@Nullable final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        return g == null ? Collections.emptyList() : view(g).entries();
    }

    /** The store of a group as it is now, read from the preferences once. Never change what this returns. */
    GroupModerationRules.Store view(final String groupId)
    {
        throw notYet(73);
    }

    private void publish(final String groupId, final GroupModerationRules.Store store)
    {
        synchronized (viewsLock)
        {
            views.put(groupId, store);
        }
    }

    private GroupModerationRules.Store load(final String groupId)
    {
        final GroupModerationRules.Store store = new GroupModerationRules.Store();
        final SharedPreferences prefs = platform.prefs();
        final String kept = prefs == null ? null : prefs.getString(ENTRIES + groupId, null);
        if (kept == null)
        {
            return store;
        }
        final byte[] bytes;
        try
        {
            bytes = Base64.getDecoder().decode(kept);
        }
        catch (IllegalArgumentException e)
        {
            Log.i(TAG, "load:unreadable");
            return store;
        }
        // Each entry as it reads (rule 18); what does not read, and a tail shorter than an entry, is passed over.
        for (int at = 0; at + GroupModerationRules.ENTRY_SIZE <= bytes.length; at += GroupModerationRules.ENTRY_SIZE)
        {
            final GroupModerationRules.EntryRead read = GroupModerationRules.readEntry(bytes, at);
            if (read.entry != null)
            {
                store.offer(read.entry);
            }
        }
        return store;
    }

    /** A copy of a store to change: the entries of a store within its limits, each in its own place. */
    private static GroupModerationRules.Store copy(final GroupModerationRules.Store store)
    {
        final GroupModerationRules.Store copy = new GroupModerationRules.Store();
        for (final GroupModerationRules.Entry e : store.entries())
        {
            copy.offer(e);
        }
        return copy;
    }

    private boolean save(final String groupId, final GroupModerationRules.Store store)
    {
        final SharedPreferences prefs = platform.prefs();
        if (prefs == null)
        {
            return false;
        }
        final List<GroupModerationRules.Entry> entries = store.entries();
        if (entries.isEmpty())
        {
            return prefs.edit().remove(ENTRIES + groupId).commit();
        }
        final byte[] bytes = new byte[entries.size() * GroupModerationRules.ENTRY_SIZE];
        for (int i = 0; i < entries.size(); i++)
        {
            System.arraycopy(entries.get(i).bytes(), 0, bytes, i * GroupModerationRules.ENTRY_SIZE,
                             GroupModerationRules.ENTRY_SIZE);
        }
        return prefs.edit().putString(ENTRIES + groupId, Base64.getEncoder().encodeToString(bytes)).commit();
    }

    private long nowS()
    {
        return platform.nowMs() / 1000L;
    }

    // ---- the packets (rules 14, 20, 21, 25 and 27) ----

    void packet(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        throw notYet(14);
    }

    private void takeEntries(final String groupId, final long groupNumber, final String senderKey,
                             final int senderRole, final byte[] bytes)
    {
        final GroupModerationRules.EntriesRead read = GroupModerationRules.readEntries(bytes);
        if (read.dropped())
        {
            Log.i(TAG, "entries:gn=" + groupNumber + ":dropped:" + read.reason);
            return;
        }
        final GroupModerationRules.Store working = copy(view(groupId));
        final String self = GroupPhotoRules.key(platform.selfKey(groupNumber));
        final long now = nowS();
        final Map<String, Integer> roles = new HashMap<>();
        final List<GroupModerationRules.Entry> taken = new ArrayList<>();
        for (int i = 0; i < read.entries.size(); i++)
        {
            final GroupModerationRules.Entry e = read.entries.get(i).entry;
            final int target = e == null ? GroupModerationRules.ROLE_NONE
                                         : roleOf(groupId, groupNumber, self, e.keyHex(), roles);
            final GroupModerationRules.Taken t = GroupModerationRules.take(
                    senderRole, senderKey, target, bytes,
                    GroupModerationRules.ENTRIES_HEAD + GroupModerationRules.ENTRY_SIZE * i, now, working);
            if (t.taken())
            {
                taken.add(t.entry);
            }
        }
        if (!taken.isEmpty())
        {
            if (!save(groupId, working))
            {
                Log.i(TAG, "entries:gn=" + groupNumber + ":not written");
                return;
            }
            publish(groupId, working);
            Log.i(TAG, "entries:gn=" + groupNumber + ":taken=" + taken.size() + "/" + read.entries.size() + ":held="
                       + working.count());
            boolean bannedUs = false;
            for (final GroupModerationRules.Entry e : taken)
            {
                if (takesRows(e))
                {
                    platform.apply(groupId, e, read.change);
                }
                else if (e.kind() == GroupModerationRules.KIND_BAN && e.keyHex().equals(self))
                {
                    bannedUs = true;
                }
            }
            if (bannedUs)
            {
                bannedOurselves(groupId, groupNumber, senderRole);
            }
            platform.changed(groupId);
        }
        // Rule 25: the last packet of the answer that our ask waits for.
        if (read.last)
        {
            answerEnded(groupId, groupNumber, senderKey);
        }
    }

    /** The role of an entry's key (rules 1 and 14): ours for our own key, else the member's; once a packet. */
    private int roleOf(final String groupId, final long groupNumber, final String self, final String key,
                       final Map<String, Integer> known)
    {
        final Integer role = known.get(key);
        if (role != null)
        {
            return role;
        }
        final int read = key.equals(self) ? platform.selfRole(groupNumber)
                                          : platform.memberRole(groupId, groupNumber, key);
        known.put(key, read);
        return read;
    }

    private void takeState(final String groupId, final long groupNumber, final long peerId, final String senderKey,
                           final int senderRole, final byte[] bytes)
    {
        final GroupModerationRules.StateRead read = GroupModerationRules.readState(bytes);
        if (read.dropped())
        {
            Log.i(TAG, "state:gn=" + groupNumber + ":dropped:" + read.reason);
            return;
        }
        final GroupModerationRules.Store held = view(groupId);
        if (read.kind == GroupModerationRules.STATE_KIND_STATE)
        {
            // Rule 21: the state is a manager's; any other is dropped. Rule 25: compared when its turn comes.
            if (!GroupPhotoRules.isManager(senderRole))
            {
                return;
            }
            asksOf(groupId).stateCame(senderKey, senderRole, stateOf(read.count, read.digest));
            askNext(groupId, groupNumber);
            return;
        }
        // Rule 27: an ask, answered by a manager within its pace, unless it holds what we hold.
        final boolean same = read.count == held.count() && Arrays.equals(read.digest, held.digest());
        if (!paceOf(groupId, groupNumber).answer(platform.selfRole(groupNumber), senderKey, platform.nowMs(), same))
        {
            return;
        }
        final List<byte[]> answer = GroupModerationRules.answerPackets(held.entries());
        int sent = 0;
        for (final byte[] p : answer)
        {
            if (platform.sendPrivate(groupNumber, peerId, p))
            {
                sent++;
            }
        }
        Log.i(TAG, "answer:gn=" + groupNumber + ":entries=" + held.count() + ":sent=" + sent + "/" + answer.size());
    }

    private static String stateOf(final int count, final byte[] digest)
    {
        return count + ":" + GroupContactPackets.toHex(digest, 0, digest.length);
    }

    private GroupModerationRules.Asks asksOf(final String groupId)
    {
        GroupModerationRules.Asks a = asks.get(groupId);
        if (a == null)
        {
            a = new GroupModerationRules.Asks();
            asks.put(groupId, a);
        }
        return a;
    }

    private GroupModerationRules.AnswerPace paceOf(final String groupId, final long groupNumber)
    {
        GroupModerationRules.AnswerPace pace = paces.get(groupId);
        if (pace == null)
        {
            pace = new GroupModerationRules.AnswerPace(KhandaqCommunity.isCommunity(groupId)
                                                       && platform.selfRole(groupNumber)
                                                          == GroupPhotoRules.ROLE_FOUNDER);
            paces.put(groupId, pace);
        }
        return pace;
    }

    /** Rule 25: the next manager whose state differs from what is held now, asked once the one before ended. */
    private void askNext(final String groupId, final long groupNumber)
    {
        // Rule 26: what an observer sends, toxcore drops: it never asks.
        if (platform.selfRole(groupNumber) == GroupPhotoRules.ROLE_OBSERVER)
        {
            return;
        }
        final GroupModerationRules.Asks a = asksOf(groupId);
        final GroupModerationRules.Store held = view(groupId);
        final String asked = a.next(stateOf(held.count(), held.digest()));
        if (asked == null)
        {
            return;
        }
        final long peerId = platform.peerId(groupId, asked);
        final boolean sent = peerId >= 0 && platform.sendPrivate(
                groupNumber, peerId,
                GroupModerationRules.statePacket(GroupModerationRules.STATE_KIND_ASK, held.count(), held.digest()));
        Log.i(TAG, "ask:gn=" + groupNumber + ":sent=" + sent);
        if (!sent)
        {
            // Gone, or not sent: nothing will answer it, and the next one is asked now.
            a.ended(asked);
            askNext(groupId, groupNumber);
            return;
        }
        cancel(askWaits.remove(groupId));
        askWaits.put(groupId, platform.schedule(() -> {
            askWaits.remove(groupId);
            a.ended(asked);
            final long n = platform.groupNumber(groupId);
            if (n >= 0)
            {
                askNext(groupId, n);
            }
        }, GroupModerationRules.ASK_WAIT_SECONDS * 1000L));
    }

    private void answerEnded(final String groupId, final long groupNumber, final String senderKey)
    {
        final GroupModerationRules.Asks a = asks.get(groupId);
        if (a == null || !senderKey.equals(a.waiting()))
        {
            return;
        }
        cancel(askWaits.remove(groupId));
        a.ended(senderKey);
        askNext(groupId, groupNumber);
    }

    void selfJoined(final long groupNumber)
    {
        throw notYet(25);
    }

    // ---- a peer that joins (rules 24 and 28) ----

    void peerJoined(final long groupNumber, final long peerId, final boolean join)
    {
        throw notYet(24);
    }

    private void joined(final String groupId, final long groupNumber, final String key, final int ourRole,
                        final int peerRole, final boolean join)
    {
        final GroupModerationRules.Store held = view(groupId);
        if (join)
        {
            final GroupModerationRules.BanJoin ban = GroupModerationRules.banJoin(ourRole, held.banned(key), peerRole);
            if (ban != null)
            {
                // At once, and again right before the removal: the first can come before its toxcore knows our role.
                sendBan(groupId, groupNumber, key);
                platform.schedule(() -> removeBanned(groupId, key),
                                  ban.removeDelayMs(platform.random((int) (ban.jitterSeconds * 1000L) + 1)));
            }
        }
        if (GroupModerationRules.sendsState(ourRole, held.count(), peerRole))
        {
            platform.schedule(() -> sendState(groupId, key), GroupModerationRules.stateDelayMs(
                    platform.random((int) (GroupModerationRules.JOIN_JITTER_SECONDS * 1000L) + 1)));
        }
    }

    private void sendBan(final String groupId, final long groupNumber, final String key)
    {
        final GroupModerationRules.Entry ban = view(groupId).register(key);
        final long peerId = platform.peerId(groupId, key);
        if (ban == null || ban.kind() != GroupModerationRules.KIND_BAN || peerId < 0)
        {
            return;
        }
        final boolean sent = platform.sendPrivate(groupNumber, peerId,
                                                  GroupModerationRules.entriesPacket(0, Collections.singletonList(ban)));
        Log.i(TAG, "banJoin:gn=" + groupNumber + ":sent=" + sent);
    }

    private void removeBanned(final String groupId, final String key)
    {
        final long groupNumber = platform.groupNumber(groupId);
        final long peerId = groupNumber < 0 ? -1L : platform.peerId(groupId, key);
        if (peerId < 0)
        {
            return;
        }
        // Still a manager, still banned here, still a member or an observer.
        if (GroupModerationRules.banJoin(platform.selfRole(groupNumber), view(groupId).banned(key),
                                         platform.peerRole(groupNumber, peerId)) == null)
        {
            return;
        }
        sendBan(groupId, groupNumber, key);
        final boolean removed = platform.remove(groupId, groupNumber, peerId, key);
        Log.i(TAG, "banJoin:gn=" + groupNumber + ":removed=" + removed);
    }

    private void sendState(final String groupId, final String key)
    {
        final long groupNumber = platform.groupNumber(groupId);
        final long peerId = groupNumber < 0 ? -1L : platform.peerId(groupId, key);
        if (peerId < 0)
        {
            return;
        }
        final GroupModerationRules.Store held = view(groupId);
        if (!GroupModerationRules.sendsState(platform.selfRole(groupNumber), held.count(),
                                             platform.peerRole(groupNumber, peerId)))
        {
            return;
        }
        final boolean sent = platform.sendPrivate(groupNumber, peerId, GroupModerationRules.statePacket(
                GroupModerationRules.STATE_KIND_STATE, held.count(), held.digest()));
        Log.i(TAG, "state:gn=" + groupNumber + ":held=" + held.count() + ":sent=" + sent);
    }

    // ---- an action made here (rules 1, 3, 8, 13, 23 and 43) ----

    Result act(@Nullable final String groupId, final Action action)
    {
        throw notYet(23);
    }

    private Result make(final String groupId, final long groupNumber, final Action action)
    {
        final GroupModerationRules.Store working = copy(view(groupId));
        final long now = nowS();
        final List<GroupModerationRules.Entry> made = new ArrayList<>();
        for (final Wanted w : action.wanted)
        {
            final GroupModerationRules.Entry e = w.entry(working, now);
            if (e == null || GroupModerationRules.readEntry(e.bytes(), 0).entry == null)
            {
                return Result.FAILED;
            }
            if (working.offer(e).taken())
            {
                made.add(e);
            }
        }
        if (made.isEmpty())
        {
            return Result.DONE;
        }
        if (!save(groupId, working))
        {
            return Result.FAILED;
        }
        publish(groupId, working);
        // Rule 23: to the group with bit 0, 18 to a packet, at once.
        int sent = 0;
        int packets = 0;
        for (int from = 0; from < made.size(); from += GroupModerationRules.ENTRIES_PER_PACKET)
        {
            final List<GroupModerationRules.Entry> part = made.subList(
                    from, Math.min(made.size(), from + GroupModerationRules.ENTRIES_PER_PACKET));
            packets++;
            if (platform.sendGroup(groupNumber, GroupModerationRules.entriesPacket(GroupModerationRules.FLAG_CHANGE,
                                                                                    part)))
            {
                sent++;
            }
        }
        Log.i(TAG, "act:gn=" + groupNumber + ":made=" + made.size() + ":sent=" + sent + "/" + packets);
        // Rule 8, step 3: a ban removes the member right after the entries went, while toxcore lists them.
        for (final GroupModerationRules.Entry e : made)
        {
            if (e.kind() == GroupModerationRules.KIND_BAN)
            {
                final long peerId = platform.peerId(groupId, e.keyHex());
                if (peerId >= 0)
                {
                    final boolean removed = platform.remove(groupId, groupNumber, peerId, e.keyHex());
                    Log.i(TAG, "act:gn=" + groupNumber + ":removed=" + removed);
                }
            }
        }
        platform.changed(groupId);
        // Sections 6 and 7: what the deletions and the purge take from the rows here goes right after, on this thread,
        // so that a purge of many rows keeps neither the packets nor the person waiting.
        platform.run(() -> {
            for (final GroupModerationRules.Entry e : made)
            {
                if (takesRows(e))
                {
                    platform.apply(groupId, e, true);
                }
            }
        });
        return Result.DONE;
    }

    /** A deletion or a purge takes rows; a ban and an unban take none (rule 32). */
    private static boolean takesRows(final GroupModerationRules.Entry e)
    {
        return e.kind() == GroupModerationRules.KIND_DELETION || e.kind() == GroupModerationRules.KIND_PURGE;
    }

    // ---- our own device (rules 39 to 41) ----

    void removed(final long groupNumber)
    {
        throw notYet(39);
    }

    private void bannedOurselves(final String groupId, final long groupNumber, final int senderRole)
    {
        final GroupModerationRules.SelfOutcome out = GroupModerationRules.self(
                true, false, senderRole, platform.selfRole(groupNumber), false);
        if (!out.leave)
        {
            return;
        }
        keepLine(groupId, out.line);
        Log.i(TAG, "self:gn=" + groupNumber + ":" + out.line);
        platform.leave(groupId, groupNumber);
    }

    private void keepLine(final String groupId, @Nullable final String line)
    {
        final SharedPreferences prefs = platform.prefs();
        if (prefs != null && line != null)
        {
            prefs.edit().putString(LINE + groupId, line).commit();
        }
    }

    @Nullable
    String lineOf(@Nullable final String groupId)
    {
        throw notYet(40);
    }

    void lineGone(@Nullable final String groupId)
    {
        throw notYet(39);
    }

    // ---- gone (rule 74) ----

    void gone(final String groupId)
    {
        throw notYet(74);
    }

    void allGone()
    {
        throw notYet(74);
    }

    private static void cancel(@Nullable final Runnable r)
    {
        if (r != null)
        {
            r.run();
        }
    }

    // ---- the app ----

    /** The app's thread for the moderation, toxcore and the group's log. */
    static final class AppPlatform implements Platform
    {
        private static final ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor(r -> {
            final Thread t = new Thread(r, "GroupModeration");
            t.setDaemon(true);
            return t;
        });
        private static final Random RANDOM = new Random();
        private static final Handler MAIN = new Handler(Looper.getMainLooper());

        private static Runnable guarded(final Runnable task)
        {
            return () -> {
                try
                {
                    task.run();
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "EE:" + e.getMessage());
                }
            };
        }

        @Override
        public long nowMs()
        {
            return System.currentTimeMillis();
        }

        @Override
        public int random(final int bound)
        {
            return RANDOM.nextInt(bound);
        }

        @Override
        public void run(final Runnable task)
        {
            LATER.execute(guarded(task));
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            final java.util.concurrent.ScheduledFuture<?> f = LATER.schedule(guarded(task), delayMs,
                                                                               TimeUnit.MILLISECONDS);
            return () -> f.cancel(false);
        }

        @Override
        public <T> T call(final Callable<T> task) throws Exception
        {
            return LATER.submit(task).get(30, TimeUnit.SECONDS);
        }

        @Override
        @Nullable
        public SharedPreferences prefs()
        {
            final Context context = MainActivity.context_s;
            return context == null ? null
                                   : context.getApplicationContext().getSharedPreferences(PREFS_NAME,
                                                                                         Context.MODE_PRIVATE);
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return HelperGroup.tox_group_by_groupid__wrapper(groupId);
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        }

        @Override
        public boolean connected(final long groupNumber)
        {
            try
            {
                return MainActivity.tox_group_is_connected(groupNumber)
                       == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public int selfRole(final long groupNumber)
        {
            try
            {
                return MainActivity.tox_group_self_get_role(groupNumber);
            }
            catch (Throwable e)
            {
                return GroupModerationRules.ROLE_NONE;
            }
        }

        @Override
        @Nullable
        public String selfKey(final long groupNumber)
        {
            try
            {
                return MainActivity.tox_group_self_get_public_key(groupNumber);
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public int peerRole(final long groupNumber, final long peerId)
        {
            try
            {
                return MainActivity.tox_group_peer_get_role(groupNumber, peerId);
            }
            catch (Throwable e)
            {
                return GroupModerationRules.ROLE_NONE;
            }
        }

        @Override
        public String peerKey(final long groupNumber, final long peerId)
        {
            return HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
        }

        @Override
        public long peerId(final String groupId, final String peerKey)
        {
            return HelperGroup.get_group_peernum_from_peer_pubkey(groupId, peerKey);
        }

        @Override
        public int memberRole(final String groupId, final long groupNumber, final String key)
        {
            throw notYet(1);
        }

        @Override
        public boolean sendGroup(final long groupNumber, final byte[] packet)
        {
            try
            {
                return HelperGroup.is_ngc_custom_packet_send_ok(
                        MainActivity.tox_group_send_custom_packet(groupNumber, 1, packet, packet.length));
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean sendPrivate(final long groupNumber, final long peerId, final byte[] packet)
        {
            try
            {
                return HelperGroup.is_ngc_custom_packet_send_ok(
                        MainActivity.tox_group_send_custom_private_packet(groupNumber, peerId, 1, packet,
                                                                          packet.length));
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean remove(final String groupId, final long groupNumber, final long peerId, final String key)
        {
            throw notYet(28);
        }

        @Override
        public void apply(final String groupId, final GroupModerationRules.Entry entry, final boolean moment)
        {
            throw notYet(30);
        }

        @Override
        public void leave(final String groupId, final long groupNumber)
        {
            throw notYet(39);
        }

        @Override
        public void changed(final String groupId)
        {
            MAIN.post(() -> {
                for (final Listener l : LISTENERS)
                {
                    try
                    {
                        l.onGroupModerationChanged(groupId);
                    }
                    catch (Throwable e)
                    {
                        Log.i(TAG, "listener:EE:" + e.getMessage());
                    }
                }
            });
        }
    }
}
