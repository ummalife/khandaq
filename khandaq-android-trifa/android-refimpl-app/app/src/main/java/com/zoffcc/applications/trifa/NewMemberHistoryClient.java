package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_peerlist;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_connection_status;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_public_key;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_role;

/**
 * KHANDAQ (inbox #137): the new member's side of the history for new members (docs/DESIGN-history-new-members.md,
 * sections 3 and 5): the attempt that asks one member at a time, lowest key first, the session it opens, the rows it
 * takes in it and what it asks next. Every change of state runs on one thread of its own.
 */
final class NewMemberHistoryClient
{
    private static final String TAG = "trifa.NewMemberHistory";
    private static final ScheduledExecutorService LOOP = Executors.newSingleThreadScheduledExecutor();
    private static final Random RANDOM = new Random();
    private static final Map<String, Attempt> ATTEMPTS = new HashMap<>();
    /** The open session of each group, read by the threads that store history rows without waiting on LOOP. */
    private static final ConcurrentHashMap<String, Session> OPEN = new ConcurrentHashMap<>();
    /**
     * KHANDAQ (05.12.2026): the request each group awaits an answer to, put on LOOP before the request goes and read on
     * the thread of toxcore's callbacks (answerCame).
     */
    private static final ConcurrentHashMap<String, Awaited> AWAITED = new ConcurrentHashMap<>();

    /** An open session: its server, the start of its window, and what it stored (rules 19, 27 and 30). */
    private static final class Session
    {
        final String server;
        final long since;
        /** The id of the request it serves. */
        final int id;
        final AtomicInteger got = new AtomicInteger();
        final AtomicLong bytes = new AtomicLong();
        final AtomicLong newest = new AtomicLong();
        /** The records of files (02 53) it brought: no rows of it, at most the 64 of a serve. */
        final AtomicInteger records = new AtomicInteger();
        /** Taken by the attempt on LOOP; until then only opened as its answer came (answerCame). */
        volatile boolean mirrored;

        Session(final String server, final long since, final int id)
        {
            this.server = server;
            this.since = since;
            this.id = id;
        }

        boolean fits(final long more)
        {
            return got.get() < NewMemberHistory.MOST_ROWS && bytes.get() + more <= NewMemberHistory.SERVE_BYTES;
        }

        void stored(final long ts, final long more)
        {
            got.incrementAndGet();
            bytes.addAndGet(more);
            newest.accumulateAndGet(ts, Math::max);
        }
    }

    /** A request sent: to whom, its session and since, and when (a monotonic clock, in ms). */
    private static final class Awaited
    {
        final String server;
        final int session;
        final long since;
        final long askedMs;

        Awaited(final String server, final int session, final long since, final long askedMs)
        {
            this.server = server;
            this.session = session;
            this.since = since;
            this.askedMs = askedMs;
        }
    }

    /** One attempt of one group (rule 16 to 20). Touched on LOOP only. */
    private static final class Attempt
    {
        final String groupId;
        final Set<String> asked = new HashSet<>();
        NewMemberHistory.Request request;
        String asking;
        Session session;
        int servesDone;
        int probesDone;
        int answerRows;
        long coverFrom;
        ScheduledFuture<?> timer;
        boolean scheduled;
        Voice voice;

        Attempt(final String groupId)
        {
            this.groupId = groupId;
        }
    }

    /** A voice note under way (rule 32). */
    private static final class Voice
    {
        final NewMemberHistory.Voice head;
        final byte[] bytes;
        int next;
        int at;

        Voice(final NewMemberHistory.Voice head)
        {
            this.head = head;
            this.bytes = new byte[head.size];
        }
    }

    private NewMemberHistoryClient()
    {
    }

    private static SharedPreferences prefs()
    {
        final Context context = context_s;
        return context == null ? null : NewMemberHistoryStore.prefs(context);
    }

    // ---- what the rest of the app tells ----

    /** This device joined a group it did not hold (rule 8), or created one (no attempt then). */
    static void onJoined(final String groupId, final boolean newMember)
    {
        final SharedPreferences prefs = prefs();
        if (prefs == null || groupId == null)
        {
            return;
        }
        NewMemberHistoryStore.joined(prefs, groupId, System.currentTimeMillis(), newMember);
    }

    /** The device left the group: what it kept for it goes. */
    static void onLeft(final String groupId)
    {
        final SharedPreferences prefs = prefs();
        if (prefs == null || groupId == null)
        {
            return;
        }
        NewMemberHistoryStore.forget(prefs, groupId);
        LOOP.execute(() -> drop(groupId.toLowerCase(Locale.ROOT)));
    }

    /** A peer of the group came online, or the device joined it: a waiting attempt asks (rule 16). */
    static void onPeersChanged(final long groupNumber)
    {
        final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        if (groupId == null)
        {
            return;
        }
        LOOP.execute(() -> wake(groupId.toLowerCase(Locale.ROOT)));
    }

    /** A peer left the group: the attempt goes on without it (rules 17 and 18). */
    static void onPeerLeft(final long groupNumber, final String peerKey)
    {
        final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        if (groupId == null || peerKey == null)
        {
            return;
        }
        final String key = peerKey.toUpperCase(Locale.ROOT);
        LOOP.execute(() -> {
            final Attempt a = ATTEMPTS.get(groupId.toLowerCase(Locale.ROOT));
            if (a == null)
            {
                return;
            }
            if (a.session != null && key.equals(a.session.server))
            {
                ended(a, NewMemberHistory.STATUS_CUT);
            }
            else if (a.session == null && key.equals(a.asking))
            {
                askNext(a);
            }
        });
    }

    /** A packet {@code 02 61} to {@code 02 65} from a peer of a group. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        final String peerKey = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
        if (groupId == null || peerKey == null || data == null || length < 8)
        {
            return;
        }
        final byte[] copy = Arrays.copyOf(data, (int) length);
        final String key = peerKey.toUpperCase(Locale.ROOT);
        final String group = groupId.toLowerCase(Locale.ROOT);
        // KHANDAQ (05.12.2026): the answer that serves our request opens the session here, on the thread of toxcore's
        // callbacks, before the rows the server sends right behind it are judged on this thread (rule 27); LOOP then
        // takes it as the attempt's.
        answerCame(group, key, copy, nowMs());
        LOOP.execute(() -> packet(groupNumber, group, key, copy));
    }

    /** A monotonic clock, in milliseconds. */
    private static long nowMs()
    {
        return System.nanoTime() / 1_000_000L;
    }

    /** KHANDAQ (05.12.2026): our request goes to server: its answer is the one awaited in the group. */
    static void awaitAnswer(final String groupId, final String server, final NewMemberHistory.Request request,
                            final long nowMs)
    {
        if (groupId == null || server == null || request == null)
        {
            return;
        }
        AWAITED.put(groupId.toLowerCase(Locale.ROOT),
                    new Awaited(server.toUpperCase(Locale.ROOT), request.session, request.since, nowMs));
    }

    /**
     * KHANDAQ (05.12.2026): a packet of a member came, on the thread of toxcore's callbacks. An answer ({@code 02 61})
     * to the request awaited from that member ends the wait; when it serves within ANSWER_WAIT_MS its session opens at
     * once, unless the attempt holds one, so the rows that follow it on this thread are judged in it. True when it
     * opened.
     */
    static boolean answerCame(final String groupId, final String peerKey, final byte[] data, final long nowMs)
    {
        if (groupId == null || peerKey == null || data == null || !NewMemberHistory.is(data, data.length,
                                                                                         NewMemberHistory.PKT_ANSWER))
        {
            return false;
        }
        final String group = groupId.toLowerCase(Locale.ROOT);
        final Awaited wait = AWAITED.get(group);
        final NewMemberHistory.Answer answer = NewMemberHistory.readAnswer(data, data.length);
        if (wait == null || answer == null || !peerKey.equalsIgnoreCase(wait.server) || answer.session != wait.session
            || !AWAITED.remove(group, wait))
        {
            return false;
        }
        if (answer.verdict != NewMemberHistory.VERDICT_SERVING
            || nowMs - wait.askedMs > NewMemberHistory.ANSWER_WAIT_MS)
        {
            return false;
        }
        final Session opened = new Session(wait.server, wait.since, wait.session);
        return OPEN.compute(group, (k, held) -> held != null && held.mirrored ? held : opened) == opened;
    }

    /**
     * Whether a history row ({@code 01 02}, {@code 02 02}, {@code 01 03}) from this peer falls in an open session, and
     * so takes its window (rule 27): ACCEPT_SESSION, ACCEPT_DROP, or ACCEPT_TODAY for today's rules.
     */
    static int accept(final String groupId, final String peerKey, final long tsSeconds)
    {
        final Session open = groupId == null ? null : OPEN.get(groupId.toLowerCase(Locale.ROOT));
        if (open == null || peerKey == null)
        {
            return NewMemberHistory.ACCEPT_TODAY;
        }
        return NewMemberHistory.accept(true, peerKey.equalsIgnoreCase(open.server), open.since,
                                       System.currentTimeMillis() / 1000L, tsSeconds);
    }

    /** Whether a row of the open session still fits its own bounds (rule 30). */
    static boolean fits(final String groupId, final long bytes)
    {
        final Session open = groupId == null ? null : OPEN.get(groupId.toLowerCase(Locale.ROOT));
        return open != null && open.fits(bytes);
    }

    /** A row of the session was stored: rule 19 counts it, and the server is not stalled. */
    static void rowStored(final String groupId, final String peerKey, final long tsSeconds, final long bytes)
    {
        final Session open = groupId == null ? null : OPEN.get(groupId.toLowerCase(Locale.ROOT));
        if (open == null || peerKey == null || !peerKey.equalsIgnoreCase(open.server))
        {
            return;
        }
        open.stored(tsSeconds, bytes);
        LOOP.execute(() -> {
            final Attempt a = ATTEMPTS.get(groupId.toLowerCase(Locale.ROOT));
            if (a != null && a.session == open)
            {
                stallTimer(a);
            }
        });
    }

    /**
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rules 4 and 5): a record of a file (02 53) from
     * the server of the open session. It is no row of the session: it counts toward neither its 500 rows nor its
     * 8 MiB. The server is not stalled, and the session takes at most the 64 records one serve carries: false for one
     * past them. True for a record of another member, which the session does not bound.
     */
    static boolean recordCame(final String groupId, final String peerKey)
    {
        final Session open = groupId == null ? null : OPEN.get(groupId.toLowerCase(Locale.ROOT));
        if (open == null || peerKey == null || !peerKey.equalsIgnoreCase(open.server))
        {
            return true;
        }
        if (open.records.incrementAndGet() > GroupFileRecord.RECORDS_A_SERVE)
        {
            return false;
        }
        LOOP.execute(() -> {
            final Attempt a = ATTEMPTS.get(groupId.toLowerCase(Locale.ROOT));
            if (a != null && a.session == open)
            {
                stallTimer(a);
            }
        });
        return true;
    }

    /**
     * A row is about to be stored: when it is the full file of a picture this device holds as a preview (rule 31), the
     * preview goes and the full one takes its place.
     */
    static void beforeInsert(final com.zoffcc.applications.sorm.GroupMessage m)
    {
        final Context context = context_s;
        if (context == null || m == null || m.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
            || m.msg_id_hash == null || m.group_identifier == null)
        {
            return;
        }
        final SharedPreferences prefs = NewMemberHistoryStore.prefs(context);
        if (!NewMemberHistoryStore.isPreview(prefs, m.group_identifier, m.msg_id_hash))
        {
            return;
        }
        try
        {
            TrifaToxService.orma.deleteFromGroupMessage().group_identifierEq(m.group_identifier.toLowerCase(Locale.ROOT))
                    .msg_id_hashEq(m.msg_id_hash).execute();
            NewMemberHistoryStore.markPreview(prefs, m.group_identifier, m.msg_id_hash, false);
            HelperGeneric.logI(TAG, "a preview gave way to its full picture");
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "beforeInsert:EE:" + e.getMessage());
        }
    }

    /** The router of the private packets {@code 02 60} to {@code 02 66} (MainActivity). */
    static void route(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        switch (data[7])
        {
            case NewMemberHistory.PKT_REQUEST:
                NewMemberHistoryServer.onRequest(groupNumber, peerId, data, length);
                return;
            case NewMemberHistory.PKT_SETTING:
                NewMemberHistorySetting.onPacket(groupNumber, peerId, data, length);
                return;
            default:
                onPacket(groupNumber, peerId, data, length);
        }
    }

    /** Whether this device holds the group now, as a member that did not leave it (rule 8). */
    static boolean heldHere(final String groupId)
    {
        if (groupId == null)
        {
            return false;
        }
        try
        {
            return !TrifaToxService.orma.selectFromGroupDB().group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                    .toList().isEmpty() && !HelperGroup.is_group_we_left(groupId);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    // ---- the attempt (on LOOP) ----

    private static void wake(final String groupId)
    {
        final SharedPreferences prefs = prefs();
        if (prefs == null)
        {
            return;
        }
        final long since = NewMemberHistoryStore.attemptSince(prefs, groupId);
        if (since <= 0L)
        {
            return;
        }
        if (System.currentTimeMillis() - since > NewMemberHistory.ATTEMPT_MS)
        {
            over(groupId);
            return;
        }
        Attempt a = ATTEMPTS.get(groupId);
        if (a == null)
        {
            a = new Attempt(groupId);
            ATTEMPTS.put(groupId, a);
        }
        if (a.session != null || a.asking != null || a.scheduled)
        {
            return;
        }
        a.scheduled = true;
        final Attempt attempt = a;
        LOOP.schedule(() -> {
            attempt.scheduled = false;
            if (ATTEMPTS.get(groupId) == attempt && attempt.session == null && attempt.asking == null)
            {
                askNext(attempt);
            }
        }, 5_000L + RANDOM.nextInt(6_001), TimeUnit.MILLISECONDS);
    }

    private static void askNext(final Attempt a)
    {
        cancelTimer(a);
        a.asking = null;
        if (a.probesDone >= NewMemberHistory.PROBES_PER_ATTEMPT || a.servesDone >= NewMemberHistory.SERVES_PER_ATTEMPT)
        {
            over(a.groupId);
            return;
        }
        final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(a.groupId);
        if (groupNumber < 0
            || tox_group_self_get_role(groupNumber) == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value)
        {
            // Not connected, or an observer that cannot ask: it waits for the next peer (rule 15).
            return;
        }
        final List<String> keys = NewMemberHistory.candidates(peers(groupNumber, a.groupId), a.asked);
        if (keys.isEmpty())
        {
            return;
        }
        if (a.request == null)
        {
            final long now = System.currentTimeMillis() / 1000L;
            a.request = new NewMemberHistory.Request(session(), now - NewMemberHistory.WINDOW_SECONDS, 0L,
                                                     NewMemberHistory.MOST_ROWS, 0);
        }
        final String key = keys.get(0);
        a.asked.add(key);
        a.probesDone++;
        a.asking = key;
        final NewMemberHistory.Request r = a.request;
        awaitAnswer(a.groupId, key, r, nowMs());
        NewMemberHistoryServer.send(a.groupId, key, NewMemberHistory.request(r.session, r.since, r.until, r.most,
                                                                            r.flags));
        HelperGeneric.logI(TAG, "asked gid=" + HelperGroup.group_identifier_short(a.groupId, false) + " peer="
                                + key.substring(0, 8) + " probe=" + a.probesDone);
        a.timer = LOOP.schedule(() -> {
            if (key.equals(a.asking) && a.session == null)
            {
                askNext(a);
            }
        }, NewMemberHistory.ANSWER_WAIT_MS, TimeUnit.MILLISECONDS);
    }

    private static List<NewMemberHistory.Peer> peers(final long groupNumber, final String groupId)
    {
        final List<NewMemberHistory.Peer> peers = new ArrayList<>();
        final long[] ids;
        try
        {
            ids = tox_group_get_peerlist(groupNumber);
        }
        catch (Exception e)
        {
            return peers;
        }
        if (ids == null)
        {
            return peers;
        }
        final String self = tox_group_self_get_public_key(groupNumber);
        final Set<String> own = new HashSet<>();
        if (self != null)
        {
            own.add(self.toUpperCase(Locale.ROOT));
            for (final String previous : OwnGroupKeys.previousKeys(groupId, self))
            {
                own.add(previous.toUpperCase(Locale.ROOT));
            }
        }
        for (final long id : ids)
        {
            final String key = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, id);
            if (key == null)
            {
                continue;
            }
            final boolean observer =
                    tox_group_peer_get_role(groupNumber, id) == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value;
            final boolean online = tox_group_peer_get_connection_status(groupNumber, id) != 0;
            peers.add(new NewMemberHistory.Peer(key, observer, online, own.contains(key.toUpperCase(Locale.ROOT))));
        }
        return peers;
    }

    private static int session()
    {
        int session = 0;
        while (session == 0)
        {
            session = RANDOM.nextInt();
        }
        return session;
    }

    private static void packet(final long groupNumber, final String groupId, final String peerKey, final byte[] data)
    {
        final Attempt a = ATTEMPTS.get(groupId);
        if (a == null || a.request == null)
        {
            if (data[7] == NewMemberHistory.PKT_ANSWER)
            {
                forget(groupId, peerKey, NewMemberHistory.readAnswer(data, data.length), null);
            }
            return;
        }
        switch (data[7])
        {
            case NewMemberHistory.PKT_ANSWER:
                answer(a, peerKey, NewMemberHistory.readAnswer(data, data.length));
                return;
            case NewMemberHistory.PKT_PREVIEW:
                if (inSession(a, peerKey))
                {
                    preview(groupNumber, a, peerKey, NewMemberHistory.readPreview(data, data.length));
                }
                return;
            case NewMemberHistory.PKT_VOICE:
                if (inSession(a, peerKey))
                {
                    voice(a, NewMemberHistory.readVoice(data, data.length));
                }
                return;
            case NewMemberHistory.PKT_PART:
                if (inSession(a, peerKey))
                {
                    part(groupNumber, a, peerKey, NewMemberHistory.readPart(data, data.length));
                }
                return;
            case NewMemberHistory.PKT_END:
                final NewMemberHistory.End end = NewMemberHistory.readEnd(data, data.length);
                if (end != null && inSession(a, peerKey) && end.session == a.request.session)
                {
                    ended(a, end.status);
                }
                return;
            default:
        }
    }

    private static boolean inSession(final Attempt a, final String peerKey)
    {
        return a.session != null && peerKey.equals(a.session.server);
    }

    private static void answer(final Attempt a, final String peerKey, final NewMemberHistory.Answer answer)
    {
        if (answer == null || a.session != null || !peerKey.equals(a.asking) || answer.session != a.request.session)
        {
            forget(a.groupId, peerKey, answer, a.session);
            return;
        }
        cancelTimer(a);
        a.asking = null;
        switch (answer.verdict)
        {
            case NewMemberHistory.VERDICT_SERVING:
                // The session answerCame opened, with what it stored already, or a new one when it did not.
                final Session held = OPEN.get(a.groupId);
                a.session = held != null && !held.mirrored && peerKey.equalsIgnoreCase(held.server)
                            && held.id == answer.session ? held : new Session(peerKey, a.request.since, answer.session);
                a.session.mirrored = true;
                OPEN.put(a.groupId, a.session);
                a.servesDone++;
                a.answerRows = answer.rows;
                a.coverFrom = answer.coverFrom;
                stallTimer(a);
                return;
            case NewMemberHistory.VERDICT_HIDDEN:
                over(a.groupId);
                return;
            default:
                askNext(a);
        }
    }

    /**
     * KHANDAQ (05.12.2026): an answer the attempt does not take: a session answerCame opened for it goes, never one
     * the attempt holds.
     */
    private static void forget(final String groupId, final String peerKey, final NewMemberHistory.Answer answer,
                               final Session kept)
    {
        final Session held = OPEN.get(groupId);
        if (answer != null && held != null && held != kept && !held.mirrored && peerKey.equalsIgnoreCase(held.server)
            && held.id == answer.session)
        {
            OPEN.remove(groupId, held);
        }
    }

    private static void ended(final Attempt a, final int status)
    {
        cancelTimer(a);
        final Session session = a.session;
        a.session = null;
        a.voice = null;
        OPEN.remove(a.groupId, session);
        final int got = session == null ? 0 : session.got.get();
        final long newest = session == null ? 0L : session.newest.get();
        final NewMemberHistory.Request next = NewMemberHistory.next(a.request, status, got, newest, a.answerRows,
                                                                    a.coverFrom, a.servesDone, a.probesDone);
        HelperGeneric.logI(TAG, "serve over gid=" + HelperGroup.group_identifier_short(a.groupId, false) + " status="
                                + status + " got=" + got + " next=" + (next != null));
        if (next == null)
        {
            over(a.groupId);
            return;
        }
        a.request = next;
        askNext(a);
    }

    private static void stallTimer(final Attempt a)
    {
        cancelTimer(a);
        final Session session = a.session;
        a.timer = LOOP.schedule(() -> {
            if (session != null && a.session == session)
            {
                ended(a, NewMemberHistory.STATUS_CUT);
            }
        }, NewMemberHistory.STALL_MS, TimeUnit.MILLISECONDS);
    }

    private static void cancelTimer(final Attempt a)
    {
        if (a.timer != null)
        {
            a.timer.cancel(false);
            a.timer = null;
        }
    }

    private static void over(final String groupId)
    {
        final SharedPreferences prefs = prefs();
        if (prefs != null)
        {
            NewMemberHistoryStore.attemptOver(prefs, groupId);
        }
        drop(groupId);
    }

    private static void drop(final String groupId)
    {
        final Attempt a = ATTEMPTS.remove(groupId);
        OPEN.remove(groupId);
        AWAITED.remove(groupId);
        if (a != null)
        {
            cancelTimer(a);
        }
    }

    // ---- files of the session (rules 31 and 32) ----

    private static void preview(final long groupNumber, final Attempt a, final String peerKey,
                                final NewMemberHistory.Preview p)
    {
        if (p == null || p.session != a.request.session)
        {
            return;
        }
        stallTimer(a);
        if (accept(a, p.ts) && a.session.fits(p.jpeg.length)
            && HelperGroup.store_new_member_file(groupNumber, peerKey, p.author, p.ts, p.name, p.filename,
                                                 NewMemberHistory.upperHex(p.msgId, 0, 32), p.jpeg, true))
        {
            a.session.stored(p.ts, p.jpeg.length);
        }
    }

    private static void voice(final Attempt a, final NewMemberHistory.Voice v)
    {
        if (v == null || v.session != a.request.session)
        {
            return;
        }
        stallTimer(a);
        a.voice = accept(a, v.ts) && a.session.fits(v.size) ? new Voice(v) : null;
    }

    private static void part(final long groupNumber, final Attempt a, final String peerKey,
                             final NewMemberHistory.Part p)
    {
        if (p == null || p.session != a.request.session)
        {
            return;
        }
        stallTimer(a);
        final Voice v = a.voice;
        if (v == null || !Arrays.equals(v.head.msgId, p.msgId))
        {
            return;
        }
        final int expected = Math.min(NewMemberHistory.CHUNK_PAYLOAD, v.bytes.length - v.at);
        if (p.index != v.next || p.payload.length != expected)
        {
            // Out of order, or a part of the wrong size: the note is dropped (rule 26).
            a.voice = null;
            return;
        }
        System.arraycopy(p.payload, 0, v.bytes, v.at, expected);
        v.at += expected;
        v.next++;
        if (v.next < v.head.chunks)
        {
            return;
        }
        a.voice = null;
        if (!Arrays.equals(sha256(v.bytes), v.head.sha256))
        {
            HelperGeneric.logI(TAG, "voice note dropped: its SHA-256 does not match");
            return;
        }
        if (HelperGroup.store_new_member_file(groupNumber, peerKey, v.head.author, v.head.ts, v.head.name,
                                              v.head.filename, NewMemberHistory.upperHex(v.head.msgId, 0, 32), v.bytes,
                                              false))
        {
            a.session.stored(v.head.ts, v.bytes.length);
        }
    }

    private static boolean accept(final Attempt a, final long ts)
    {
        return NewMemberHistory.accept(true, true, a.session.since, System.currentTimeMillis() / 1000L, ts)
               == NewMemberHistory.ACCEPT_SESSION;
    }

    private static byte[] sha256(final byte[] bytes)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        }
        catch (Exception e)
        {
            return new byte[0];
        }
    }
}
