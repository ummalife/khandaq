package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md): a group's hidden member list on this device: the packet {@code 02 6D}
 * as it comes (both packet paths of MainActivity, before the mute check), the state held (rule 27), what goes to a
 * peer that joins (rule 14), a change made here and its pace (rules 13 and 15), the line of rule 26, and what the
 * screens ask (sections 5 and 6). GroupHiddenListRules holds the rules; this holds the state and the clock.
 *
 * <p>For the screens:
 * <ul>
 *   <li>{@link #hiddenFrom}: whether the list is hidden from us in a group now (rule 17);</li>
 *   <li>{@link #isHidden}, {@link #allowed} and {@link #set}: the switch of rule 25;</li>
 *   <li>{@link #writesPeerLines} and {@link #writesRoleLine}: the service lines of rule 23;</li>
 *   <li>{@link #authors}: the authors of the group's log, for the @mentions of rule 21;</li>
 *   <li>{@link #addListener}: told on the main thread when a group's state changed here.</li>
 * </ul>
 *
 * <p>Every change of a state runs on one thread of its own, so the store, the paces and the second sends never race.
 * Logs name a group by its number and say what happened, never a member (rule 31).
 */
final class GroupHiddenList
{
    private static final String TAG = "trifa.HiddenList";

    /** The preferences of this contract: the state of each group (rule 27), never in a backup (rule 29). */
    static final String PREFS_NAME = "group_hidden_list";
    private static final String AT = "at:";
    private static final String HIDDEN = "hidden:";

    /** The authors of a group's log, for its @mentions: kept a few seconds while a mention is typed. */
    private static final long AUTHORS_KEPT_MS = 5_000L;
    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row nobody confirmed is no author's
     * message here. The key it names is what the member who relayed it put there, so a key only such rows name is
     * nobody's. Every row is stored with its type, and StartupBackfill gives the rows of an older schema 0, so the
     * column is never empty.
     */
    private static final int UNCONFIRMED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
    private static final String AUTHORS_SQL = "SELECT DISTINCT `tox_group_peer_pubkey` FROM `GroupMessage`"
                                              + " WHERE `group_identifier` = ? AND `direction` = 0"
                                              + " AND `TRIFA_SYNC_TYPE` <> " + UNCONFIRMED;

    /** What a change made here came to. */
    enum Result
    {
        DONE,
        /** Not a founder or moderator of the group now, or Khandaq Community (rules 1 and 3). */
        NOT_ALLOWED,
        /** The group is not connected on this device (rule 2). */
        NOT_CONNECTED,
        /** The store refused it. */
        FAILED
    }

    /** Told on the main thread when a group's state changed on this device. */
    interface Listener
    {
        void onGroupHiddenListChanged(String groupId);
    }

    /** What GroupHiddenList needs of the app: its thread, its clock, its preferences, toxcore and the group's log. */
    interface Platform
    {
        long nowMs();

        int random(int bound);

        /** Runs on the list's thread. */
        void run(Runnable task);

        /** Runs on the list's thread after the delay; what it returns cancels it. */
        Runnable schedule(Runnable task, long delayMs);

        /** Runs on the list's thread and waits for its result. */
        <T> T call(Callable<T> task) throws Exception;

        /** The preferences of this contract, or null while the app has no context yet. */
        @Nullable
        SharedPreferences prefs();

        long groupNumber(String groupId);

        @Nullable
        String groupId(long groupNumber);

        boolean connected(long groupNumber);

        int selfRole(long groupNumber);

        int peerRole(long groupNumber, long peerId);

        @Nullable
        String peerKey(long groupNumber, long peerId);

        /** The peer number of a member online by its key, below 0 when it is not online. */
        long peerId(String groupId, String peerKey);

        boolean sendGroup(long groupNumber, byte[] packet);

        boolean sendPrivate(long groupNumber, long peerId, byte[] packet);

        /** The service line of rule 26, naming the peer (ourselves for our own change). */
        void line(String groupId, long groupNumber, long peerId, boolean hidden);

        /** The listeners, on the main thread. */
        void changed(String groupId);
    }

    private static volatile GroupHiddenList instance;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Object AUTHORS_LOCK = new Object();
    @Nullable
    private static String authorsGroup;
    private static long authorsReadMs;
    private static Set<String> authorsKept = new HashSet<>();

    private final Platform platform;

    // Everything below is the list's thread's alone.
    /** The pace of our changes to each group (rule 15), and the end of its 30 s while a change waits for it. */
    private final Map<String, GroupHiddenListRules.ChangePace> paces = new HashMap<>();
    private final Map<String, Runnable> paceWaits = new HashMap<>();

    GroupHiddenList(final Platform platform)
    {
        this.platform = platform;
    }

    static GroupHiddenList get()
    {
        GroupHiddenList g = instance;
        if (g == null)
        {
            synchronized (GroupHiddenList.class)
            {
                g = instance;
                if (g == null)
                {
                    g = new GroupHiddenList(new AppPlatform());
                    instance = g;
                }
            }
        }
        return g;
    }

    /** Tests: the GroupHiddenList the static calls use. */
    static void use(@Nullable final GroupHiddenList list)
    {
        instance = list;
    }

    // ---- what the rest of the app calls ----

    /** Whether a group's custom packet is this contract's ({@code 02 6D}), whatever its length. */
    static boolean isOurs(final byte[] data, final long length)
    {
        return GroupHiddenListRules.isOurs(data, length);
    }

    /** A packet of this contract from a peer, by either path (rule 12): its role as toxcore gives it now. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        get().packet(groupNumber, peerId, data, length);
    }

    /** toxcore's peer join (rule 14): the state goes to the peer at once, on toxcore's thread, and again later. */
    static void onPeerJoined(final long groupNumber, final long peerId)
    {
        get().peerJoined(groupNumber, peerId);
    }

    /** A group went from this device, deleted or left with its history deleted (rule 28). */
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

    static void addListener(final Listener listener)
    {
        LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(final Listener listener)
    {
        LISTENERS.remove(listener);
    }

    /** Whether the list of the group is hidden from us now, our role read from toxcore (rule 17). */
    static boolean hiddenFrom(@Nullable final String groupId)
    {
        final GroupHiddenList list = get();
        final String g = GroupPhotoBook.id(groupId);
        if (g == null)
        {
            return false;
        }
        final long groupNumber = list.platform.groupNumber(g);
        return list.hiddenFromUs(g, groupNumber < 0 ? -1 : list.platform.selfRole(groupNumber));
    }

    /** Whether the list of the group is hidden from us, our role being {@code ourRole} (-1: not known, rule 4). */
    static boolean hiddenFrom(@Nullable final String groupId, final int ourRole)
    {
        return get().hiddenFromUs(groupId, ourRole);
    }

    /** Whether the state held says hidden: what the switch shows (rule 25). */
    static boolean isHidden(@Nullable final String groupId)
    {
        final GroupHiddenListRules.State held = get().held(groupId);
        return held != null && held.hidden;
    }

    /** Whether the lines of another member's join, exit and change of name are written in the group now (rule 23). */
    static boolean writesPeerLines(@Nullable final String groupId)
    {
        return GroupHiddenListRules.writesPeerLines(hiddenFrom(groupId));
    }

    /**
     * Whether the line of a new role is written (rule 23): about ourselves always; about another member, every one
     * while the list is shown to us, only a new role of moderator while it is hidden.
     */
    static boolean writesRoleLine(@Nullable final String groupId, final boolean aboutUs, final int newRole)
    {
        return aboutUs || GroupHiddenListRules.writesRoleLine(hiddenFrom(groupId), newRole);
    }

    /**
     * Whether the list hides this member from us (rule 22): it is hidden from us, our role being {@code ourRole}, and
     * their role last known (toxcore's, else the one stored here) is neither founder nor moderator. Add to contacts is
     * not offered for them, nor a request through the group by their key. Reads toxcore and the database. A key not
     * of 64 hex digits, the empty one too, hides nobody, as on iOS and the desktop; one of that form whose role
     * nothing knows is an ordinary member's.
     */
    static boolean hidesMember(@Nullable final String groupId, final long groupNumber, final int ourRole,
                               @Nullable final String memberKey)
    {
        // A member's key has the form of a group's id (GroupPhotoBook.id): any other is nobody's.
        if (GroupPhotoBook.id(memberKey) == null || !hiddenFrom(groupId, ourRole))
        {
            return false;
        }
        return !GroupHiddenListRules.offersContact(
                true, GroupPhotoRules.isManager(AirGroupPanel.roleOf(groupId, groupNumber, memberKey, true)));
    }

    /** Whether this device may hide or show the list now (rules 1 to 3). Fast: toxcore only. */
    static Result allowed(@Nullable final String groupId)
    {
        return get().allowedHere(groupId);
    }

    /** Hides or shows the list: the change of a founder or moderator here (rules 7, 13, 15 and 26). */
    static Result set(final String groupId, final boolean hidden)
    {
        return get().change(groupId, hidden);
    }

    /**
     * The authors of a message this device keeps in the group's log, in upper case: whom the @mentions offer besides
     * the founder and the moderators while the list is hidden (rule 21). Read from the database, kept a few seconds.
     * A row nobody confirmed names no author (GRP-29, rule 5 of section 13 of DESIGN-ngc-signed-history-sync.md).
     */
    static Set<String> authors(@Nullable final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        if (g == null)
        {
            return new HashSet<>();
        }
        final long now = System.currentTimeMillis();
        synchronized (AUTHORS_LOCK)
        {
            if (g.equals(authorsGroup) && now - authorsReadMs >= 0 && now - authorsReadMs < AUTHORS_KEPT_MS)
            {
                return new HashSet<>(authorsKept);
            }
        }
        final Set<String> read = new HashSet<>();
        try
        {
            for (final Object[] row : com.zoffcc.applications.sorm.OrmaDatabase.run_query_rows_with_args(
                    AUTHORS_SQL, 1, g))
            {
                if (row[0] != null)
                {
                    read.add(row[0].toString().trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "authors:EE:" + e.getMessage());
        }
        synchronized (AUTHORS_LOCK)
        {
            authorsGroup = g;
            authorsReadMs = now;
            authorsKept = read;
        }
        return new HashSet<>(read);
    }

    // ---- the state held (rule 27) ----

    @Nullable
    GroupHiddenListRules.State held(@Nullable final String groupId)
    {
        return held(platform.prefs(), groupId);
    }

    /** The state held for a group, null for none: one never heard, Khandaq Community, or no preferences yet. */
    @Nullable
    static GroupHiddenListRules.State held(@Nullable final SharedPreferences prefs, @Nullable final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        if (prefs == null || g == null || community(g))
        {
            return null;
        }
        final long setAt = prefs.getLong(AT + g, 0L);
        return setAt == 0L ? null : new GroupHiddenListRules.State(setAt, prefs.getBoolean(HIDDEN + g, false));
    }

    private boolean hold(final String groupId, final GroupHiddenListRules.State state)
    {
        final SharedPreferences prefs = platform.prefs();
        final String g = GroupPhotoBook.id(groupId);
        if (prefs == null || g == null || community(g))
        {
            return false;
        }
        return prefs.edit().putLong(AT + g, state.setAt).putBoolean(HIDDEN + g, state.hidden).commit();
    }

    private static boolean community(final String groupId)
    {
        return KhandaqCommunity.isCommunity(groupId);
    }

    boolean hiddenFromUs(@Nullable final String groupId, final int ourRole)
    {
        final String g = GroupPhotoBook.id(groupId);
        return g != null && GroupHiddenListRules.hiddenFrom(community(g), ourRole, held(g));
    }

    private long nowS()
    {
        return platform.nowMs() / 1000L;
    }

    // ---- the packets (rules 8 to 12) ----

    void packet(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        final String groupId = GroupPhotoBook.id(platform.groupId(groupNumber));
        if (groupId == null || data == null || length < 0 || data.length < length)
        {
            return;
        }
        final byte[] bytes = Arrays.copyOf(data, (int) length);
        // The role as toxcore gives it at the packet's moment (rule 8).
        final int role = platform.peerRole(groupNumber, peerId);
        platform.run(() -> takeState(groupId, groupNumber, peerId, role, bytes));
    }

    private void takeState(final String groupId, final long groupNumber, final long peerId, final int role,
                           final byte[] bytes)
    {
        final GroupHiddenListRules.StateOutcome out = GroupHiddenListRules.takeState(held(groupId), bytes, role,
                                                                                     community(groupId), nowS());
        if (!out.taken())
        {
            if (GroupHiddenListRules.DROPPED.equals(out.outcome))
            {
                Log.i(TAG, "state:gn=" + groupNumber + ":dropped:" + out.reason);
            }
            return;
        }
        if (!hold(groupId, out.held))
        {
            Log.i(TAG, "state:gn=" + groupNumber + ":not written");
            return;
        }
        Log.i(TAG, "state:gn=" + groupNumber + ":" + (out.held.hidden ? "hidden" : "shown")
                   + (out.line != null ? ":line" : ""));
        if (out.line != null)
        {
            platform.line(groupId, groupNumber, peerId, out.held.hidden);
        }
        platform.changed(groupId);
    }

    // ---- a peer that joins (rule 14) ----

    void peerJoined(final long groupNumber, final long peerId)
    {
        final String groupId = GroupPhotoBook.id(platform.groupId(groupNumber));
        if (groupId == null || community(groupId))
        {
            return;
        }
        final GroupHiddenListRules.State held = held(groupId);
        if (!GroupHiddenListRules.sendsAtJoin(false, platform.selfRole(groupNumber), held))
        {
            return;
        }
        // At once, as 01 72 goes: before the newcomer has looked at the list.
        final boolean sent = platform.sendPrivate(groupNumber, peerId, GroupHiddenListRules.statePacket(false, held));
        final String peerKey = GroupPhotoRules.key(platform.peerKey(groupNumber, peerId));
        Log.i(TAG, "join:gn=" + groupNumber + ":now=" + sent);
        if (peerKey.isEmpty())
        {
            return;
        }
        // Again later: the first may have come before the newcomer's toxcore knew our role.
        final long delayMs = GroupHiddenListRules.secondSendMs(
                platform.random((int) (GroupHiddenListRules.JOIN_JITTER_SECONDS * 1000L) + 1));
        platform.schedule(() -> sendAgain(groupId, peerKey), delayMs);
    }

    private void sendAgain(final String groupId, final String peerKey)
    {
        final long groupNumber = platform.groupNumber(groupId);
        final long peerId = groupNumber < 0 ? -1L : platform.peerId(groupId, peerKey);
        if (peerId < 0)
        {
            return;
        }
        final GroupHiddenListRules.State held = held(groupId);
        if (!GroupHiddenListRules.sendsAtJoin(community(groupId), platform.selfRole(groupNumber), held))
        {
            return;
        }
        final boolean sent = platform.sendPrivate(groupNumber, peerId, GroupHiddenListRules.statePacket(false, held));
        Log.i(TAG, "join:gn=" + groupNumber + ":again=" + sent);
    }

    // ---- a change made here (rules 2, 7, 13, 15 and 26) ----

    Result allowedHere(@Nullable final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        if (g == null || community(g))
        {
            return Result.NOT_ALLOWED;
        }
        final long groupNumber = platform.groupNumber(g);
        if (groupNumber < 0)
        {
            return Result.NOT_ALLOWED;
        }
        if (!GroupPhotoRules.isManager(platform.selfRole(groupNumber)))
        {
            return Result.NOT_ALLOWED;
        }
        return platform.connected(groupNumber) ? Result.DONE : Result.NOT_CONNECTED;
    }

    Result change(final String groupId, final boolean hidden)
    {
        final Result allowed = allowedHere(groupId);
        if (allowed != Result.DONE)
        {
            return allowed;
        }
        final String g = GroupPhotoBook.id(groupId);
        try
        {
            return platform.call(() -> {
                final GroupHiddenListRules.State held = held(g);
                if ((held != null && held.hidden) == hidden)
                {
                    // What the switch asks for is what is held already: nothing changes, nothing goes.
                    return Result.DONE;
                }
                final GroupHiddenListRules.State state = new GroupHiddenListRules.State(
                        GroupHiddenListRules.setAtFor(held, nowS()), hidden);
                if (!hold(g, state))
                {
                    return Result.FAILED;
                }
                final long groupNumber = platform.groupNumber(g);
                Log.i(TAG, "change:gn=" + groupNumber + ":" + (hidden ? "hidden" : "shown"));
                if (groupNumber >= 0 && GroupHiddenListRules.lineOf(true, held, state) != null)
                {
                    platform.line(g, groupNumber, -1L, hidden);
                }
                platform.changed(g);
                sendWhenAllowed(g, state);
                return Result.DONE;
            });
        }
        catch (Exception e)
        {
            Log.i(TAG, "change:EE:" + e.getMessage());
            return Result.FAILED;
        }
    }

    /** Rule 15: one change a group in 30 s; a change made sooner goes when they end, the last one alone. */
    private void sendWhenAllowed(final String groupId, final GroupHiddenListRules.State state)
    {
        GroupHiddenListRules.ChangePace pace = paces.get(groupId);
        if (pace == null)
        {
            pace = new GroupHiddenListRules.ChangePace();
            paces.put(groupId, pace);
        }
        final long now = platform.nowMs();
        if (pace.change(now, state))
        {
            sendChange(groupId, state);
            return;
        }
        if (paceWaits.containsKey(groupId))
        {
            return;
        }
        final GroupHiddenListRules.ChangePace waiting = pace;
        final long waitMs = Math.max(0L, Math.min(GroupHiddenListRules.ChangePace.SPAN_MS, waiting.dueAtMs() - now));
        paceWaits.put(groupId, platform.schedule(() -> {
            paceWaits.remove(groupId);
            // The timer is the end of the 30 s, whatever the wall clock did meanwhile.
            final GroupHiddenListRules.State due = waiting.takeDue(Math.max(platform.nowMs(), waiting.dueAtMs()));
            if (due != null)
            {
                sendChange(groupId, due);
            }
        }, waitMs));
    }

    private void sendChange(final String groupId, final GroupHiddenListRules.State state)
    {
        final long groupNumber = platform.groupNumber(groupId);
        final GroupHiddenListRules.State held = held(groupId);
        if (groupNumber < 0 || held == null || GroupHiddenListRules.compare(state, held) < 0
            || !GroupPhotoRules.isManager(platform.selfRole(groupNumber)))
        {
            // Gone, no longer ours to send, or a newer state of another founder or moderator came meanwhile.
            return;
        }
        final boolean sent = platform.sendGroup(groupNumber, GroupHiddenListRules.statePacket(true, state));
        Log.i(TAG, "change:gn=" + groupNumber + ":sent=" + sent);
    }

    // ---- gone (rule 28) ----

    void gone(final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        if (g == null)
        {
            return;
        }
        platform.run(() -> {
            cancel(paceWaits.remove(g));
            paces.remove(g);
            final SharedPreferences prefs = platform.prefs();
            if (prefs != null)
            {
                prefs.edit().remove(AT + g).remove(HIDDEN + g).commit();
            }
            platform.changed(g);
        });
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1b): whether a key of this file is one this contract writes. */
    static boolean isStoreKey(final String key)
    {
        return key.startsWith(AT) || key.startsWith(HIDDEN);
    }

    void allGone()
    {
        platform.run(() -> {
            for (final Runnable r : paceWaits.values())
            {
                cancel(r);
            }
            paceWaits.clear();
            paces.clear();
            final SharedPreferences prefs = platform.prefs();
            if (prefs != null)
            {
                prefs.edit().clear().commit();
            }
        });
    }

    private static void cancel(@Nullable final Runnable r)
    {
        if (r != null)
        {
            r.run();
        }
    }

    // ---- the app ----

    /** The app's thread for the list, toxcore and the group's log. */
    static final class AppPlatform implements Platform
    {
        private static final ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor(r -> {
            final Thread t = new Thread(r, "GroupHiddenList");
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
                return -1;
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
                return -1;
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
        public void line(final String groupId, final long groupNumber, final long peerId, final boolean hidden)
        {
            HelperGroup.add_group_hidden_list_line(groupId, groupNumber, peerId, hidden);
        }

        @Override
        public void changed(final String groupId)
        {
            MAIN.post(() -> {
                for (final Listener l : LISTENERS)
                {
                    try
                    {
                        l.onGroupHiddenListChanged(groupId);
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
