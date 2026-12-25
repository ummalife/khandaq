package com.zoffcc.applications.trifa;

import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.3 to 12.7): the topics of the groups on this device as they come
 * and go: an event taken as its row is stored or comes to name its author (rule 9), the packet 02 71 by either path
 * (rules 22 to 27), what goes to a peer that joins (rule 29), the asks of a join of our own (rule 30), the answers to
 * the asks of others (rule 31), and what leaving a group forgets (rule 21). The rules are ForumTopicListRules', the
 * topics held ForumTopicBook's. The packets and the joins run on one thread of their own; an event is taken on the
 * thread that stores its row, with the role toxcore gives its author at that moment.
 */
final class ForumTopics
{
    private static final String TAG = "trifa.ForumTopics";
    private static final int LIVE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
    private static final int UNATTRIBUTED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;

    /** What ForumTopics needs of the app: its thread, its clocks, toxcore and the rows of the groups. */
    interface Platform
    {
        long nowMs();

        /** A clock that does not go back, in ms: the pace of the answers (rule 31). */
        long elapsedMs();

        int random(int bound);

        /** Runs on the thread of the topics. */
        void run(Runnable task);

        /** Runs on the thread of the topics after the delay; what it returns cancels it. */
        Runnable schedule(Runnable task, long delayMs);

        long groupNumber(String groupId);

        @Nullable
        String groupId(long groupNumber);

        int selfRole(long groupNumber);

        /** Our peer number in the group, below 0 when toxcore has none. */
        long selfPeerId(long groupNumber);

        /** Our key in the group, 64 hex digits; null when toxcore has none. */
        @Nullable
        String selfKey(long groupNumber);

        int peerRole(long groupNumber, long peerId);

        @Nullable
        String peerKey(long groupNumber, long peerId);

        /** The peer number of a member online by its key, below 0 when it is not online. */
        long peerId(String groupId, String peerKey);

        boolean sendPrivate(long groupNumber, long peerId, byte[] packet);

        boolean community(String groupId);

        /** The row of {@code rowId} is an event taken (GroupMessage.forum_topic_taken). */
        boolean markTaken(long rowId);
    }

    private static volatile ForumTopics instance;

    private final Platform platform;
    // Everything below is the thread's alone.
    private final Map<String, ForumTopicListRules.Asking> asking = new HashMap<>();
    private final Map<String, Runnable> askWaits = new HashMap<>();
    private final Map<String, ForumTopicListRules.AnswerPace> paces = new HashMap<>();

    ForumTopics(final Platform platform)
    {
        this.platform = platform;
    }

    static ForumTopics get()
    {
        ForumTopics t = instance;
        if (t == null)
        {
            synchronized (ForumTopics.class)
            {
                t = instance;
                if (t == null)
                {
                    t = new ForumTopics(new AppPlatform());
                    instance = t;
                }
            }
        }
        return t;
    }

    /** Tests: the ForumTopics the static calls use. */
    static void use(@Nullable final ForumTopics topics)
    {
        instance = topics;
    }

    // ---- what the rest of the app calls ----

    /** Whether a group's custom packet is a 02 71, whatever its length. */
    static boolean isOurs(final byte[] data, final long length)
    {
        return ForumTopicListRules.isOurs(data, length);
    }

    /** A 02 71 from a peer, by either path (rule 27), with its role as toxcore gives it now (rule 26). */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        get().packet(groupNumber, peerId, data, length);
    }

    /**
     * toxcore's peer join (rule 29), by the group id the callback has. Task 48: a group without topics here pays
     * nothing for it, no call of toxcore, no query and nothing to wait for (ForumTopicPlaces.knowsTopicsOf); in one
     * with topics a member that manages nothing pays one call, for its role.
     */
    static void onPeerJoined(final long groupNumber, final long peerId, @Nullable final String groupId)
    {
        if (ForumTopicPlaces.knowsTopicsOf(groupId))
        {
            get().peerJoined(groupNumber, peerId, groupId, false);
        }
    }

    /**
     * Rule 29: another member made member joins too, never ourselves (task 51). toxcore does not say the role before
     * it, so one made member from moderator counts as one too, and is told the state. As a peer join, a group without
     * topics pays nothing for it, and in one with topics a member that manages nothing pays one call, for its role.
     */
    static void onMadeMember(final long groupNumber, final long peerId, @Nullable final String groupId)
    {
        if (ForumTopicPlaces.knowsTopicsOf(groupId))
        {
            get().peerJoined(groupNumber, peerId, groupId, true);
        }
    }

    /**
     * A join of our own (rule 30): the asks start again, three at most. Only a group with topics here has asks: a
     * manager that holds none sends no state (rule 31), and a state of one that holds some marks the group.
     */
    static void onSelfJoined(@Nullable final String groupId)
    {
        if (ForumTopicPlaces.knowsTopicsOf(groupId))
        {
            get().selfJoined(groupId);
        }
    }

    /**
     * Rule 9, as a row of a group is stored, whichever way it came (HelperGroup.insert_into_group_message_db): an event
     * taken sets what it says, and its row is stored as one taken.
     */
    static void beforeInsert(@Nullable final GroupMessage m)
    {
        try
        {
            get().take(m);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "beforeInsert:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * Rule 9: a row of the history came to name its author (HelperGroup.attribute_synced_text_row): its event is read
     * again, and the row is an event taken when it is.
     */
    static void onRowNamed(@Nullable final GroupMessage row)
    {
        try
        {
            final ForumTopics topics = get();
            if ((row != null) && (row.id >= 0L) && topics.take(row) && !topics.platform.markTaken(row.id))
            {
                Log.i(TAG, "named:not written");
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onRowNamed:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 55): a text of ours that waited went, toxcore took it
     * (HelperGroup.pending_part_went): an event of ours is taken now, by the role toxcore gives us at this moment, and
     * its row is marked as one taken.
     */
    static void ownTextWent(@Nullable final GroupMessage row)
    {
        try
        {
            final ForumTopics topics = get();
            if ((row != null) && (row.id >= 0L) && topics.take(row, true) && !topics.platform.markTaken(row.id))
            {
                Log.i(TAG, "went:not written");
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "ownTextWent:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * Rule 37: the title this device holds for the topic {@code topicId} of the group, for a push preview of ours;
     * null for General, a topic not held and one held with no name. Nothing is read for General.
     */
    @Nullable
    static String titleHeld(@Nullable final String groupId, @Nullable final String topicId)
    {
        if (!ForumTopicRules.isTopicId(topicId))
        {
            return null;
        }
        final ForumTopicListRules.Topic topic = ForumTopicBook.held(groupId).get(topicId);
        return ((topic == null) || (topic.title == null)) ? null
                                                          : new String(topic.title, StandardCharsets.UTF_8);
    }

    /** Rule 21: the group was left or deleted here: what is held for it is forgotten. */
    static void groupLeft(@Nullable final String groupId)
    {
        final String g = GroupPhotoBook.id(groupId);
        if (g == null)
        {
            return;
        }
        ForumTopicBook.forget(g);
        // KHANDAQ (GRP-16): and what this device kept for its screens (Show as messages).
        ForumTopicScreens.groupGone(g);
        // KHANDAQ (rule 42, 12.15): and it is no group with topics any more.
        ForumTopicPlaces.groupGone(g);
        final ForumTopics topics = get();
        topics.platform.run(() -> topics.forgetHere(g));
    }

    /** A profile imported over this one: every group's topics go. */
    static void everythingGone()
    {
        ForumTopicBook.everythingGone();
        ForumTopicPlaces.everythingGone();
        final ForumTopics topics = get();
        topics.platform.run(() -> {
            for (final Runnable r : topics.askWaits.values())
            {
                cancel(r);
            }
            topics.askWaits.clear();
            topics.asking.clear();
            topics.paces.clear();
        });
    }

    // ---- events (rule 9) ----

    /** Whether {@code m} is an event that this device takes now; it is marked taken (forum_topic_taken) when it is. */
    boolean take(@Nullable final GroupMessage m)
    {
        return take(m, false);
    }

    /** {@link #take(GroupMessage)}; {@code went}: toxcore took our text of {@code m} now, after it waited. */
    private boolean take(@Nullable final GroupMessage m, final boolean went)
    {
        if ((m == null) || m.forum_topic_taken || (m.text == null)
            || !m.text.startsWith(ForumTopicRules.EVENT_PREFIX))
        {
            return false;
        }
        // KHANDAQ (rule 55): our own event is taken as toxcore takes its text, at once or from the queue of the group
        // (ownTextWent), never as it waits there: one whose text ends there unsent changes nothing.
        if (!went && (m.direction == 1) && HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(m.message_id_tox))
        {
            return false;
        }
        final String groupId = GroupPhotoBook.id(m.group_identifier);
        final ForumTopicRules.EventRead read = ForumTopicRules.readEvent(m.text);
        if ((groupId == null) || (read.event == null))
        {
            return false;
        }
        final boolean own = m.direction == 1;
        final long groupNumber = platform.groupNumber(groupId);
        final String key = own ? GroupPhotoRules.key(platform.selfKey(groupNumber))
                               : GroupPhotoRules.key(m.tox_group_peer_pubkey);
        final int role = own ? platform.selfRole(groupNumber) : roleOf(groupId, groupNumber, key);
        final ForumTopicListRules.Taking taking = ForumTopicListRules.takeEvent(
                read, m.private_message != 0, false, !own && (m.TRIFA_SYNC_TYPE != LIVE),
                m.TRIFA_SYNC_TYPE != UNATTRIBUTED, role, nowS());
        if (!taking.taken())
        {
            Log.i(TAG, "event:dropped:" + taking.reason);
            return false;
        }
        final byte[] author = ForumTopicBook.keyBytes(key);
        if (author == null)
        {
            Log.i(TAG, "event:no key");
            return false;
        }
        final ForumTopicListRules.Offer offer = ForumTopicBook.offer(
                groupId, read.event.topic, ForumTopicListRules.ofEvent(read.event, author));
        Log.i(TAG, "event:" + read.event.op + ":" + offer.outcome + (offer.gone != null ? ":one went" : ""));
        if (ForumTopicListRules.LIMIT.equals(offer.outcome))
        {
            return false;
        }
        m.forum_topic_taken = true;
        return true;
    }

    private int roleOf(final String groupId, final long groupNumber, final String key)
    {
        if ((groupNumber < 0L) || key.isEmpty())
        {
            return -1;
        }
        final long peerId = platform.peerId(groupId, key);
        return (peerId < 0L) ? -1 : platform.peerRole(groupNumber, peerId);
    }

    // ---- the packets (rules 22 to 27, 30 and 31) ----

    void packet(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        final String groupId = GroupPhotoBook.id(platform.groupId(groupNumber));
        if ((groupId == null) || (data == null) || (length < 0L) || (data.length < length))
        {
            return;
        }
        final byte[] bytes = Arrays.copyOf(data, (int) length);
        // The role and the key as toxcore gives them at the packet's moment (rule 26).
        final int role = platform.peerRole(groupNumber, peerId);
        final String peerKey = GroupPhotoRules.key(platform.peerKey(groupNumber, peerId));
        final long nowS = nowS();
        platform.run(() -> take(groupId, groupNumber, peerId, peerKey, role, bytes, nowS));
    }

    private void take(final String groupId, final long groupNumber, final long peerId, final String peerKey,
                      final int role, final byte[] bytes, final long nowS)
    {
        final ForumTopicListRules.PacketRead read = ForumTopicListRules.readPacket(bytes);
        if ((read.reason == null) && (read.kind == ForumTopicListRules.KIND_ASK))
        {
            answer(groupId, groupNumber, peerId, peerKey, read);
            return;
        }
        final ForumTopicListRules.Taking taking = ForumTopicListRules.takePacket(read, role, nowS);
        if (!taking.taken() || peerKey.isEmpty())
        {
            Log.i(TAG, "packet:gn=" + groupNumber + ":dropped:" + taking.reason);
            return;
        }
        if (read.kind == ForumTopicListRules.KIND_STATE)
        {
            if (read.count > 0)
            {
                // A manager holds topics of the group: it has topics, and our next join asks again (onSelfJoined).
                ForumTopicPlaces.groupHasTopics(groupId);
            }
            final Map<String, ForumTopicListRules.Topic> held = ForumTopicBook.held(groupId);
            final String who = asking(groupId).state(peerKey, role,
                                                     ForumTopicListRules.stateKey(read.count, read.digest),
                                                     stateOf(held));
            if (who != null)
            {
                ask(groupId, who, held);
            }
            return;
        }
        final ForumTopicListRules.Offer offer = ForumTopicBook.offer(groupId, read.id, read.topic);
        Log.i(TAG, "topic:gn=" + groupNumber + ":" + offer.outcome + (read.last ? ":last" : ""));
        final ForumTopicListRules.Asking a = asking.get(groupId);
        if (read.last && (a != null) && peerKey.equals(a.asked()))
        {
            settle(groupId);
        }
    }

    /** Rule 30: an ask to a manager whose state differs, which waits 10 s at most for the topic with bit 0. */
    private void ask(final String groupId, final String managerKey, final Map<String, ForumTopicListRules.Topic> held)
    {
        cancel(askWaits.remove(groupId));
        final long groupNumber = platform.groupNumber(groupId);
        final long peerId = (groupNumber < 0L) ? -1L : platform.peerId(groupId, managerKey);
        final boolean sent = (peerId >= 0L) && platform.sendPrivate(
                groupNumber, peerId, ForumTopicListRules.statePacket(ForumTopicListRules.KIND_ASK, held.size(),
                                                                     ForumTopicListRules.digest(held)));
        Log.i(TAG, "ask:gn=" + groupNumber + ":sent=" + sent);
        if (!sent)
        {
            settle(groupId);
            return;
        }
        askWaits.put(groupId, platform.schedule(() -> settle(groupId),
                                                ForumTopicListRules.ASK_WAIT_SECONDS * 1000L));
    }

    /** The ask waiting ended, answered or not: the next state that differs from what is held now is asked about. */
    private void settle(final String groupId)
    {
        cancel(askWaits.remove(groupId));
        final ForumTopicListRules.Asking a = asking.get(groupId);
        if (a == null)
        {
            return;
        }
        final Map<String, ForumTopicListRules.Topic> held = ForumTopicBook.held(groupId);
        final String who = a.settled(stateOf(held));
        if (who != null)
        {
            ask(groupId, who, held);
        }
    }

    /** Rule 31: every topic held, to a peer that asked, unless the pace or what it holds says no. */
    private void answer(final String groupId, final long groupNumber, final long peerId, final String peerKey,
                        final ForumTopicListRules.PacketRead read)
    {
        final Map<String, ForumTopicListRules.Topic> held = ForumTopicBook.held(groupId);
        final boolean same = (read.count == held.size())
                             && Arrays.equals(read.digest, ForumTopicListRules.digest(held));
        if (peerKey.isEmpty() || !ForumTopicListRules.answersAsk(platform.selfRole(groupNumber), held.size(),
                                                                 platform.community(groupId), same, pace(groupId),
                                                                 peerKey, elapsedS()))
        {
            Log.i(TAG, "ask:gn=" + groupNumber + ":not answered");
            return;
        }
        Log.i(TAG, "ask:gn=" + groupNumber + ":answered=" + send(groupNumber, peerId,
                                                                 ForumTopicListRules.answer(held)));
    }

    // ---- a peer that joins (rule 29) and a join of our own (rule 30) ----

    void peerJoined(final long groupNumber, final long peerId, @Nullable final String id, final boolean madeMember)
    {
        final String groupId = GroupPhotoBook.id(id);
        // Only a manager sends (rule 29), and it is one still when its turn comes (atJoin).
        if ((groupId == null) || !GroupPhotoRules.isManager(platform.selfRole(groupNumber)))
        {
            return;
        }
        // Task 51: one made member other than ourselves, should toxcore give our role late.
        if (madeMember && (peerId == platform.selfPeerId(groupNumber)))
        {
            return;
        }
        final String peerKey = GroupPhotoRules.key(platform.peerKey(groupNumber, peerId));
        if (peerKey.isEmpty())
        {
            return;
        }
        // The wait lets the peer's toxcore learn our role first.
        final long delayMs = ForumTopicListRules.joinDelayMs(
                platform.random((int) (ForumTopicListRules.JOIN_JITTER_SECONDS * 1000L) + 1));
        platform.schedule(() -> atJoin(groupId, peerKey), delayMs);
    }

    /** What goes to the peer that joined, if it is still there and we still manage the group. */
    private void atJoin(final String groupId, final String peerKey)
    {
        final long groupNumber = platform.groupNumber(groupId);
        final long peerId = (groupNumber < 0L) ? -1L : platform.peerId(groupId, peerKey);
        if (peerId < 0L)
        {
            return;
        }
        final Map<String, ForumTopicListRules.Topic> held = ForumTopicBook.held(groupId);
        final String what = ForumTopicListRules.atJoin(platform.selfRole(groupNumber), held.size(),
                                                       platform.peerRole(groupNumber, peerId),
                                                       platform.community(groupId));
        if (ForumTopicListRules.STATE.equals(what))
        {
            Log.i(TAG, "join:gn=" + groupNumber + ":state=" + platform.sendPrivate(
                    groupNumber, peerId, ForumTopicListRules.statePacket(ForumTopicListRules.KIND_STATE, held.size(),
                                                                         ForumTopicListRules.digest(held))));
        }
        else if (ForumTopicListRules.LIST.equals(what))
        {
            // An observer cannot ask: it gets what an answer carries, within the pace of the answers.
            final boolean paced = pace(groupId).answers(peerKey, elapsedS());
            Log.i(TAG, "join:gn=" + groupNumber + ":list=" + (paced && send(groupNumber, peerId,
                                                                             ForumTopicListRules.answer(held))));
        }
    }

    void selfJoined(@Nullable final String id)
    {
        final String groupId = GroupPhotoBook.id(id);
        if (groupId == null)
        {
            return;
        }
        platform.run(() -> {
            cancel(askWaits.remove(groupId));
            asking.put(groupId, new ForumTopicListRules.Asking());
        });
    }

    private void forgetHere(final String groupId)
    {
        cancel(askWaits.remove(groupId));
        asking.remove(groupId);
        paces.remove(groupId);
    }

    // ---- helpers ----

    private ForumTopicListRules.Asking asking(final String groupId)
    {
        ForumTopicListRules.Asking a = asking.get(groupId);
        if (a == null)
        {
            a = new ForumTopicListRules.Asking();
            asking.put(groupId, a);
        }
        return a;
    }

    private ForumTopicListRules.AnswerPace pace(final String groupId)
    {
        ForumTopicListRules.AnswerPace p = paces.get(groupId);
        if (p == null)
        {
            p = new ForumTopicListRules.AnswerPace();
            paces.put(groupId, p);
        }
        return p;
    }

    private static String stateOf(final Map<String, ForumTopicListRules.Topic> held)
    {
        return ForumTopicListRules.stateKey(held.size(), ForumTopicListRules.digest(held));
    }

    /** Every packet, in order; whether all of them went. */
    private boolean send(final long groupNumber, final long peerId, final List<byte[]> packets)
    {
        boolean all = true;
        for (final byte[] p : packets)
        {
            all &= platform.sendPrivate(groupNumber, peerId, p);
        }
        return all;
    }

    private long nowS()
    {
        return platform.nowMs() / 1000L;
    }

    private long elapsedS()
    {
        return platform.elapsedMs() / 1000L;
    }

    private static void cancel(@Nullable final Runnable r)
    {
        if (r != null)
        {
            r.run();
        }
    }

    // ---- the app ----

    /** The app's thread for the topics, toxcore and the rows of the groups. */
    static final class AppPlatform implements Platform
    {
        private static final ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor(r -> {
            final Thread t = new Thread(r, "ForumTopics");
            t.setDaemon(true);
            return t;
        });
        private static final Random RANDOM = new Random();

        private static Runnable guarded(final Runnable task)
        {
            return () -> {
                try
                {
                    task.run();
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "EE:" + e.getClass().getSimpleName());
                }
            };
        }

        @Override
        public long nowMs()
        {
            return System.currentTimeMillis();
        }

        @Override
        public long elapsedMs()
        {
            return SystemClock.elapsedRealtime();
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
            final ScheduledFuture<?> f = LATER.schedule(guarded(task), delayMs, TimeUnit.MILLISECONDS);
            return () -> f.cancel(false);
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
        public long selfPeerId(final long groupNumber)
        {
            try
            {
                return MainActivity.tox_group_self_get_peer_id(groupNumber);
            }
            catch (Throwable e)
            {
                return -1L;
            }
        }

        @Override
        public String selfKey(final long groupNumber)
        {
            return (groupNumber < 0L) ? null : HelperGroup.tox_group_self_get_public_key__wrapper(groupNumber);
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
        public boolean community(final String groupId)
        {
            return KhandaqCommunity.isCommunity(groupId);
        }

        @Override
        public boolean markTaken(final long rowId)
        {
            try
            {
                orma.updateGroupMessage().idEq(rowId).forum_topic_taken(true).execute();
                return true;
            }
            catch (Throwable e)
            {
                return false;
            }
        }
    }
}
