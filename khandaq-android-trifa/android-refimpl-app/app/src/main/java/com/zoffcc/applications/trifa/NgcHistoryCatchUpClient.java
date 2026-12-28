package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 35): the client side of the long catch-up. When this device asks members of a public
 * group for its history (HelperGroup) and its newest row there as it asks is more than 130 minutes old, it asks two
 * members online whose history-signing key it knows with the long request, and the next two 60 s on while no answer
 * came, three pairs at most; once in 30 minutes for a group, and once a run for one since. A catch-up that finds nobody
 * to ask has not started, and its look keeps the row it read: a later look starts from the older of that row and its
 * own, as the rows the serves of the 130 minutes brought in between are newer than the absence; the row kept goes
 * once a catch-up starts. The members it asks got the plain request with the others: within the 20 s of that serve,
 * theirs sends the long part alone (rule 36). The rules are NgcHistoryCatchUp's; here are the state, the one thread
 * that changes it, and the ways to toxcore and the database ({@link Device}).
 *
 * <p>In a private group (docs/NETWORK.md rule 74) it asks at the same moments when its newest row there was more than
 * 60 s old as it read it, once in 30 minutes whatever its since; a look that finds nobody to ask keeps the row it read
 * there too. Only a member it asked may serve it there, while 60 s did not pass since the request to that member or the
 * last row taken from it ({@link #takesPrivate}); the first row taken ends the catch-up ({@link #privateRowCame}), and
 * the members asked go on.
 */
final class NgcHistoryCatchUpClient
{
    private static final String TAG = "trifa.NgcCatchUp";
    /**
     * How long after a request for the history the client looks whether to start: the members that came with it are
     * listed by then, and the requests meanwhile are looked at once.
     */
    static final long START_DELAY_MS = 10_000L;

    /** What the client reads and does beyond its state: the app's, or a test's own. */
    interface Device
    {
        long nowMs();

        /** Whether the group is public (NgcHistoryPrivacy.servesRecent). */
        boolean isPublic(String groupId);

        /** Whether the group's privacy reads as private (NgcHistoryPrivacy.isPrivate). */
        boolean isPrivate(String groupId);

        /** The time of the newest text or file of the group here, neither private nor a system line; 0 for none. */
        long newestMs(String groupId);

        /** The keys of the members of the group online now, ours left out, in the order toxcore lists them. */
        List<String> online(String groupId);

        /** Whether this device knows the member's history-signing key in the group (NgcHskDirectory). */
        boolean knows(String groupId, String member);

        /** Sends the member the long request from {@code since}. */
        void ask(String groupId, String member, long since);

        /** A catch-up of the group ended, as NgcHistoryCatchUp.Asking says, after so many pairs. */
        void ended(String groupId, int end, int pairs);

        /** Runs {@code r} on the client's one thread, {@code delayMs} on. */
        void schedule(Runnable r, long delayMs);
    }

    private static final ScheduledExecutorService LOOP = Executors.newSingleThreadScheduledExecutor();

    static final Device APP = new Device()
    {
        @Override
        public long nowMs()
        {
            return System.currentTimeMillis();
        }

        @Override
        public boolean isPublic(final String groupId)
        {
            return TrifaToxService.is_tox_started
                   && NgcHistoryPrivacy.servesRecent(HelperGroup.tox_group_by_groupid__wrapper(groupId));
        }

        @Override
        public boolean isPrivate(final String groupId)
        {
            return TrifaToxService.is_tox_started
                   && NgcHistoryPrivacy.isPrivate(HelperGroup.tox_group_by_groupid__wrapper(groupId));
        }

        @Override
        public long newestMs(final String groupId)
        {
            try
            {
                final List<GroupMessage> newest = TrifaToxService.orma.selectFromGroupMessage()
                                                                      .group_identifierEq(groupId)
                                                                      .private_messageEq(0)
                                                                      .tox_group_peer_pubkeyNotEq(
                                                                              TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY)
                                                                      .orderBySent_timestampDesc()
                                                                      .limit(1)
                                                                      .toList();
                return (newest == null || newest.isEmpty()) ? 0L : newest.get(0).sent_timestamp;
            }
            catch (Exception e)
            {
                return 0L;
            }
        }

        @Override
        public List<String> online(final String groupId)
        {
            final List<String> out = new ArrayList<>();
            try
            {
                final long gn = HelperGroup.tox_group_by_groupid__wrapper(groupId);
                final long[] peers = (gn < 0) ? null : MainActivity.tox_group_get_peerlist(gn);
                if (peers == null)
                {
                    return out;
                }
                final long self = MainActivity.tox_group_self_get_peer_id(gn);
                for (final long peer : peers)
                {
                    if (peer < 0 || peer == self || !HelperGroup.is_group_peer_online(
                            MainActivity.tox_group_peer_get_connection_status(gn, peer)))
                    {
                        continue;
                    }
                    final String key = HelperGroup.tox_group_peer_get_public_key__wrapper(gn, peer);
                    if (key != null && !key.isEmpty())
                    {
                        out.add(key);
                    }
                }
            }
            catch (Exception ignored)
            {
            }
            return out;
        }

        @Override
        public boolean knows(final String groupId, final String member)
        {
            final String row = NgcHskDirectory.rowKey(groupId, member);
            return row != null && NgcHskDirectory.decode(HelperGeneric.get_g_opts(row)) != null;
        }

        @Override
        public void ask(final String groupId, final String member, final long since)
        {
            try
            {
                final long gn = HelperGroup.tox_group_by_groupid__wrapper(groupId);
                final long peer = HelperGroup.group_peer_number_by_key(gn, member);
                if (gn < 0 || peer < 0 || !TrifaToxService.is_tox_started)
                {
                    return;
                }
                final byte[] data = NgcHistoryCatchUp.longRequest(since);
                final int result = MainActivity.tox_group_send_custom_private_packet(gn, peer, 1, data, data.length);
                HelperGeneric.logI(TAG, "long request:id=" + HelperGroup.group_identifier_short(groupId, false)
                                        + " peer=" + peer + " since=" + since + " result=" + result);
            }
            catch (Exception e)
            {
                HelperGeneric.logI(TAG, "long request:EE:" + e.getMessage());
            }
        }

        @Override
        public void ended(final String groupId, final int end, final int pairs)
        {
            HelperGeneric.logI(TAG, "catch-up:id=" + HelperGroup.group_identifier_short(groupId, false) + " end=" + end
                                    + " pairs=" + pairs);
        }

        @Override
        public void schedule(final Runnable r, final long delayMs)
        {
            LOOP.schedule(r, delayMs, TimeUnit.MILLISECONDS);
        }
    };

    /** A group's catch-ups this run, changed on the client's thread. */
    private static final class Group
    {
        /** The sinces it started one for. */
        final Set<Long> sinces = new HashSet<>();
        /** When it started the last one, null for none. */
        Long lastStartMs;
        /** The newest row as a look that found nobody to ask read it, 0 for none: the next looks start from it. */
        long keptNewestMs;
        /** The one going on, null for none: the thread of toxcore gives it its answer (rowCame). */
        volatile NgcHistoryCatchUp.Asking asking;
    }

    /**
     * KHANDAQ (docs/NETWORK.md rule 74): a member a catch-up of a private group asked, from its since, and when the
     * request to it went or the last row from it was taken; read on toxcore's thread.
     */
    private static final class Window
    {
        final long since;
        volatile long lastMs;

        Window(final long since, final long lastMs)
        {
            this.since = since;
            this.lastMs = lastMs;
        }
    }

    private static final Map<String, Group> GROUPS = new ConcurrentHashMap<>();
    /** The members asked in private groups, by group and key ({@link #windowKey}). */
    private static final Map<String, Window> WINDOWS = new ConcurrentHashMap<>();
    /** The groups a look to start is due in: one for all the requests meanwhile. */
    private static final Set<String> DUE = ConcurrentHashMap.newKeySet();
    private static volatile Device device = APP;

    private NgcHistoryCatchUpClient()
    {
    }

    /** Tests: the device ({@code null} for the app's), and no state. Not for the app. */
    static void useForTest(final Device d)
    {
        device = (d == null) ? APP : d;
        GROUPS.clear();
        DUE.clear();
        WINDOWS.clear();
    }

    /**
     * A request for the history goes to members of the group: the group's newest row is read now, before a member can
     * answer, and whether to start a catch-up from it is looked at 10 s on (GRP-32). The rows their serves of the 130
     * minutes bring meanwhile are newer than the absence; the requests that come meanwhile read nothing. In a private
     * group the row's age as it was read decides (rule 74): what rule 73 or a live text bring meanwhile is no answer.
     */
    static void requested(final String groupId)
    {
        if (groupId == null || groupId.isEmpty())
        {
            return;
        }
        final String key = groupId.toLowerCase(Locale.ROOT);
        final Device d = device;
        if (DUE.add(key))
        {
            final long newestMs = d.newestMs(groupId);
            final long readMs = d.nowMs();
            d.schedule(() -> {
                DUE.remove(key);
                start(d, groupId, newestMs, readMs);
            }, START_DELAY_MS);
        }
    }

    /**
     * A row of the history {@code ageSeconds} old came from {@code member}, its author's signature proving it: a 01 02
     * whose 02 02 verified, or a 02 53 that verifies, stored or already here. One older than 130 minutes is the answer
     * of a catch-up that asked the member: it ends as it comes, before a look of the client's thread that is due.
     */
    static void rowCame(final String groupId, final String member, final long ageSeconds)
    {
        if (groupId == null || member == null || !NgcHistoryCatchUp.answers(ageSeconds))
        {
            return;
        }
        final Group g = GROUPS.get(groupId.toLowerCase(Locale.ROOT));
        final NgcHistoryCatchUp.Asking a = (g == null) ? null : g.asking;
        if (a != null && !a.privateGroup && a.answer(member))
        {
            final Device d = device;
            d.schedule(() -> ended(d, groupId, a), 0L);
        }
    }

    /**
     * KHANDAQ (docs/NETWORK.md rule 74): whether a row of the history in a private group, of time {@code tsSeconds},
     * is taken from {@code member}, a 01 02 or its 02 02, or (GRP-28) a 02 53: only from a member a catch-up there
     * asked, while 60 s did not pass since the request to it or the last row taken from it, from that catch-up's since
     * to 5 minutes ahead. A 01 02 is taken only with its 02 02 verified
     * (HelperGroup.handle_incoming_sync_group_message), a 02 53 only signed and verifying (GroupFileRecordClient.take).
     */
    static boolean takesPrivate(final String groupId, final String member, final long tsSeconds)
    {
        if (groupId == null || member == null)
        {
            return false;
        }
        final Window w = WINDOWS.get(windowKey(groupId, member));
        if (w == null)
        {
            return false;
        }
        final long nowMs = device.nowMs();
        return NgcHistoryCatchUp.privateTakes(w.since, nowMs - w.lastMs, tsSeconds, nowMs / 1000L);
    }

    /**
     * KHANDAQ (docs/NETWORK.md rule 74): a row {@link #takesPrivate} let in came from {@code member}, its 02 02
     * verified or (GRP-28) a 02 53 that verifies, stored or already here: the member may serve 60 s more, and the
     * catch-up that asked it ends as it comes, as by an answer of C6 rule 35; the members asked go on.
     */
    static void privateRowCame(final String groupId, final String member)
    {
        if (groupId == null || member == null)
        {
            return;
        }
        final Device d = device;
        final Window w = WINDOWS.get(windowKey(groupId, member));
        if (w != null)
        {
            w.lastMs = d.nowMs();
        }
        final Group g = GROUPS.get(groupId.toLowerCase(Locale.ROOT));
        final NgcHistoryCatchUp.Asking a = (g == null) ? null : g.asking;
        if (a != null && a.privateGroup && a.answer(member))
        {
            d.schedule(() -> ended(d, groupId, a), 0L);
        }
    }

    private static String windowKey(final String groupId, final String member)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + member.toUpperCase(Locale.ROOT);
    }

    /**
     * Each step of a catch-up runs with the device its request came with; {@code newestMs} is the newest row as that
     * request went, read at {@code readMs}.
     */
    private static void start(final Device d, final String groupId, final long newestMs, final long readMs)
    {
        final Group g = GROUPS.computeIfAbsent(groupId.toLowerCase(Locale.ROOT), k -> new Group());
        if (g.asking != null)
        {
            return;
        }
        final boolean publicGroup = d.isPublic(groupId);
        // KHANDAQ (docs/NETWORK.md rule 74): a private group, from its newest row as it was read.
        final boolean privateGroup = !publicGroup && d.isPrivate(groupId);
        if (!publicGroup && !privateGroup)
        {
            return;
        }
        final long nowMs = d.nowMs();
        // A look that found nobody to ask kept the row it read: the rows that came after it are newer than the absence.
        final long fromMs = (g.keptNewestMs > 0L && newestMs > 0L) ? Math.min(newestMs, g.keptNewestMs) : newestMs;
        final long since = privateGroup ? NgcHistoryCatchUp.privateSince(fromMs, readMs)
                                        : NgcHistoryCatchUp.since(fromMs, nowMs);
        final Long sinceLastMs = (g.lastStartMs == null) ? null : nowMs - g.lastStartMs;
        if (since == NgcHistoryCatchUp.PLAIN
            || !(privateGroup ? NgcHistoryCatchUp.mayStartPrivate(sinceLastMs)
                              : NgcHistoryCatchUp.mayStart(sinceLastMs, since, g.sinces)))
        {
            return;
        }
        if (privateGroup)
        {
            // The windows of the catch-ups before it, 30 minutes back at least, are long closed.
            WINDOWS.keySet().removeIf(k -> k.startsWith(groupId.toLowerCase(Locale.ROOT) + "|"));
        }
        // Going on before the first pair is asked: its answer may come at once.
        final NgcHistoryCatchUp.Asking a = new NgcHistoryCatchUp.Asking(since, privateGroup);
        g.asking = a;
        if (!askNext(d, groupId, a))
        {
            g.asking = null;
            g.keptNewestMs = fromMs;
            d.ended(groupId, a.end(), a.pairs());
            return;
        }
        g.keptNewestMs = 0L;
        g.lastStartMs = nowMs;
        g.sinces.add(since);
    }

    /** Asks the next pair of a catch-up and looks 60 s on; false when nobody was left to ask. */
    private static boolean askNext(final Device d, final String groupId, final NgcHistoryCatchUp.Asking a)
    {
        final List<String> pair = a.next(d.online(groupId), member -> d.knows(groupId, member));
        if (pair.isEmpty())
        {
            return false;
        }
        for (final String member : pair)
        {
            if (a.privateGroup)
            {
                // KHANDAQ (docs/NETWORK.md rule 74): open before the request goes, as its rows may come at once.
                WINDOWS.put(windowKey(groupId, member), new Window(a.since, d.nowMs()));
            }
            d.ask(groupId, member, a.since);
        }
        d.schedule(() -> look(d, groupId, a), NgcHistoryCatchUp.ASK_WAIT_MS);
        return true;
    }

    private static void look(final Device d, final String groupId, final NgcHistoryCatchUp.Asking a)
    {
        final Group g = GROUPS.get(groupId.toLowerCase(Locale.ROOT));
        if (g == null || g.asking != a)
        {
            return;
        }
        if (a.look() == NgcHistoryCatchUp.Asking.ASKING && askNext(d, groupId, a))
        {
            return;
        }
        ended(d, groupId, a);
    }

    /** The catch-up {@code a} ended: the group has none going on, once. */
    private static void ended(final Device d, final String groupId, final NgcHistoryCatchUp.Asking a)
    {
        final Group g = GROUPS.get(groupId.toLowerCase(Locale.ROOT));
        if (g == null || g.asking != a)
        {
            return;
        }
        g.asking = null;
        d.ended(groupId, a.end(), a.pairs());
    }
}
