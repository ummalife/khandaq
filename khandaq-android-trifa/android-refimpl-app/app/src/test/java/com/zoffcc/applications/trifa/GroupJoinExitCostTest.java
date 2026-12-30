package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, PWR-02): what a member who comes to a group or goes from it costs on Android, as toxcore's
 * callbacks hand it to the app (android_tox_callback_group_peer_join_cb_method, ..._exit_cb_method), counted with
 * 10, 100 and 500 members online. toxcore is the stand-in {@link Tox}, which counts every call the app makes into
 * it, by name; the database is {@link Counted}, which counts every query, by name. The counts are the measure; the
 * times are of the JVM and of an in-memory database, and only rank the sizes.
 *
 * <p>A join or an exit read toxcore's whole list of peers into the database again (sync_group_peers_from_tox_to_db,
 * about 6 calls into toxcore per member online) and walked it once more for a log line: one member who came cost
 * about 3 000 calls with 500 online. It costs what the member who came or went needs, whatever the number online.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class GroupJoinExitCostTest
{
    /**
     * Calls into toxcore one join or one exit may make, with any number online. Measured: 15 for a join (23 in a public
     * group), 4 for an exit and 5 for a timeout, with 10, 100 and 500 online; it was about 9 per member online for a
     * join and 7 for an exit, and grew with the square of the members online for a timeout (390 868 with 500 online).
     */
    static final long JNI_PER_EVENT = 32L;
    /** Database queries one join or one exit may make, with any number online. Measured: 5 and 4; it was 4 per online. */
    static final long DB_PER_EVENT = 16L;
    /**
     * The group's recovery after a member's connection was lost, once in HelperGroup.GROUP_TRANSPORT_RECOVERY_MS: a
     * walk over the members online, which pings those without a path and asks each of the others for history and
     * serves them ours (on a thread of its own, not counted). Calls into toxcore and queries it may make per member
     * online, and once. Measured: 11 calls per member online and 15 once, 4 queries.
     */
    static final long RECOVERY_JNI_PER_ONLINE = 16L;
    static final long RECOVERY_DB_PER_ONLINE = 2L;
    static final long RECOVERY_ONCE = 128L;

    private static final AtomicInteger GROUPS = new AtomicInteger();
    private final boolean started = TrifaToxService.is_tox_started;

    @After
    public void tearDown()
    {
        TrifaToxService.is_tox_started = started;
        TrifaToxService.orma = null;
        Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_member_who_comes_or_goes_costs_the_same_with_10_100_and_500_online()
    {
        final int[] sizes = {10, 100, 500};
        final List<long[]> rows = new ArrayList<>();
        for (final int online : sizes)
        {
            rows.add(measure(online));
        }
        for (int i = 0; i < sizes.length; i++)
        {
            final long[] cost = rows.get(i);
            assertTrue(sizes[i] + " online: join jni " + cost[1], cost[1] <= JNI_PER_EVENT);
            assertTrue(sizes[i] + " online: join db " + cost[2], cost[2] <= DB_PER_EVENT);
            assertTrue(sizes[i] + " online: exit jni " + cost[4], cost[4] <= JNI_PER_EVENT);
            assertTrue(sizes[i] + " online: exit db " + cost[5], cost[5] <= DB_PER_EVENT);
            assertTrue(sizes[i] + " online: lost jni " + cost[7], cost[7] <= JNI_PER_EVENT);
            assertTrue(sizes[i] + " online: lost db " + cost[8], cost[8] <= DB_PER_EVENT);
            assertTrue(sizes[i] + " online: public join jni " + cost[13], cost[13] <= JNI_PER_EVENT);
            assertTrue(sizes[i] + " online: public join db " + cost[14], cost[14] <= DB_PER_EVENT);
            assertTrue(sizes[i] + " online: recovery jni " + cost[10],
                       cost[10] <= RECOVERY_JNI_PER_ONLINE * sizes[i] + RECOVERY_ONCE);
            assertTrue(sizes[i] + " online: recovery db " + cost[11],
                       cost[11] <= RECOVERY_DB_PER_ONLINE * sizes[i] + RECOVERY_ONCE);
        }
        // Not a step per member online: what 500 online cost is what 10 cost.
        assertTrue("join jni grows", rows.get(2)[1] <= rows.get(0)[1] + 4);
        assertTrue("exit jni grows", rows.get(2)[4] <= rows.get(0)[4] + 4);
        assertTrue("join db grows", rows.get(2)[2] <= rows.get(0)[2] + 4);
        assertTrue("exit db grows", rows.get(2)[5] <= rows.get(0)[5] + 4);
        assertTrue("timeout jni grows", rows.get(2)[7] <= rows.get(0)[7] + 4);
        assertTrue("timeout db grows", rows.get(2)[8] <= rows.get(0)[8] + 4);
        assertTrue("public join jni grows", rows.get(2)[13] <= rows.get(0)[13] + 4);
        assertTrue("public join db grows", rows.get(2)[14] <= rows.get(0)[14] + 4);
    }

    /**
     * {join ms, join jni, join db, exit ms, exit jni, exit db, timeout ms, timeout jni, timeout db, first timeout ms,
     * first timeout jni, first timeout db, public join ms, public join jni, public join db} of one member who comes and
     * goes (its app closes: a QUIT), and comes and is lost (a timeout), in a private group with {@code online} members
     * listed and as many kept offline: the last of three rounds, and the first timeout, which runs the group's
     * recovery; then of one more member who comes to the group made public. The app started; what the callbacks hand to
     * threads of their own (a request to the member who came after 1 to 7 s, the group's resync) is not counted.
     */
    private static long[] measure(final int online)
    {
        final Counted db = new Counted();
        syntheticGroup(db, online, online);
        TrifaToxService.is_tox_started = true;
        final long joiner = online + 1;
        final long[] cost = new long[15];
        Map<String, Long> joinCalls = null;
        Map<String, Long> exitCalls = null;
        Map<String, Long> lostCalls = null;
        Map<String, Long> firstLostCalls = null;
        for (int round = 0; round < 3; round++)
        {
            Tox.member(joiner, GroupPresenceCostTest.key((int) joiner), "Member " + joiner);
            start(db);
            long at = System.nanoTime();
            MainActivity.android_tox_callback_group_peer_join_cb_method(Tox.group, joiner);
            cost[0] = System.nanoTime() - at;
            cost[1] = Tox.CALLS.get();
            cost[2] = db.queries.get();
            joinCalls = calls(db);

            Tox.exit(joiner);
            start(db);
            at = System.nanoTime();
            MainActivity.android_tox_callback_group_peer_exit_cb_method(
                    Tox.group, joiner, ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_QUIT.value);
            cost[3] = System.nanoTime() - at;
            cost[4] = Tox.CALLS.get();
            cost[5] = db.queries.get();
            exitCalls = calls(db);

            // The member comes back and its connection is lost (a timeout): the exit of a phone that went away.
            Tox.member(joiner, GroupPresenceCostTest.key((int) joiner), "Member " + joiner);
            MainActivity.android_tox_callback_group_peer_join_cb_method(Tox.group, joiner);
            Tox.exit(joiner);
            start(db);
            at = System.nanoTime();
            MainActivity.android_tox_callback_group_peer_exit_cb_method(
                    Tox.group, joiner, ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_TIMEOUT.value);
            cost[6] = System.nanoTime() - at;
            cost[7] = Tox.CALLS.get();
            cost[8] = db.queries.get();
            lostCalls = calls(db);
            if (round == 0)
            {
                // The first loss of a member's connection in the group runs the group's recovery.
                cost[9] = cost[6];
                cost[10] = cost[7];
                cost[11] = cost[8];
                firstLostCalls = lostCalls;
            }
        }
        // The same group made public: a member who comes is served the group's history, and asked for its own.
        Tox.PRIVACY = 0;
        final long visitor = joiner + 1;
        Tox.member(visitor, GroupPresenceCostTest.key((int) visitor), "Member " + visitor);
        start(db);
        final long at = System.nanoTime();
        MainActivity.android_tox_callback_group_peer_join_cb_method(Tox.group, visitor);
        cost[12] = System.nanoTime() - at;
        cost[13] = Tox.CALLS.get();
        cost[14] = db.queries.get();
        final Map<String, Long> publicCalls = calls(db);
        // What the callbacks handed to threads of their own (the request to the member, the group's resync) stops.
        TrifaToxService.is_tox_started = false;
        Tox.COUNTED = null;

        System.out.println(String.format(Locale.ROOT, "PWR02 android online=%d join ms=%.2f jni=%d db=%d | exit ms=%.2f"
                                                      + " jni=%d db=%d | timeout ms=%.2f jni=%d db=%d", online,
                                         cost[0] / 1e6, cost[1], cost[2], cost[3] / 1e6, cost[4], cost[5],
                                         cost[6] / 1e6, cost[7], cost[8]));
        System.out.println("PWR02 android online=" + online + " join calls " + joinCalls);
        System.out.println("PWR02 android online=" + online + " exit calls " + exitCalls);
        System.out.println("PWR02 android online=" + online + " timeout calls " + lostCalls);
        System.out.println(String.format(Locale.ROOT, "PWR02 android online=%d first timeout ms=%.2f jni=%d db=%d",
                                         online, cost[9] / 1e6, cost[10], cost[11]));
        System.out.println("PWR02 android online=" + online + " first timeout calls " + firstLostCalls);
        System.out.println(String.format(Locale.ROOT, "PWR02 android online=%d public join ms=%.2f jni=%d db=%d",
                                         online, cost[12] / 1e6, cost[13], cost[14]));
        System.out.println("PWR02 android online=" + online + " public join calls " + publicCalls);
        return cost;
    }

    /**
     * A private group with {@code online} members listed by toxcore and {@code offline} rows this device keeps, seen
     * within 30 days, as the app has them once it read the listed peers into the database.
     */
    static void syntheticGroup(final Counted db, final int online, final int offline)
    {
        TrifaToxService.orma = db;
        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6D);
        chatId[31] = (byte) n;
        Tox.reset(400L + n, chatId);
        for (int i = 1; i <= online; i++)
        {
            Tox.member(i, GroupPresenceCostTest.key(i), "Member " + i);
        }
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Synthetic " + online;
        db.insertIntoGroupDB(g);
        final long now = System.currentTimeMillis();
        for (int i = online + 2; i < online + 2 + offline; i++)
        {
            final GroupPeerDB row = new GroupPeerDB();
            row.group_identifier = group;
            row.tox_group_peer_pubkey = GroupPresenceCostTest.key(i);
            row.peer_name = "Member " + i;
            row.last_update_timestamp = now - 3_600_000L;
            row.first_join_timestamp = now - 86_400_000L;
            db.insertIntoGroupPeerDB(row);
        }
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        AirGroupPanel.read(group);
    }

    static void start(final Counted db)
    {
        Tox.COUNTED = Thread.currentThread();
        Tox.CALLS.set(0);
        Tox.BY_NAME.clear();
        db.queries.set(0);
        db.byName.clear();
    }

    /** The calls into toxcore and the queries of the step, by name. */
    static Map<String, Long> calls(final Counted db)
    {
        final Map<String, Long> all = new TreeMap<>();
        for (final Map.Entry<String, AtomicLong> e : Tox.BY_NAME.entrySet())
        {
            all.put(e.getKey(), e.getValue().get());
        }
        for (final Map.Entry<String, AtomicLong> e : db.byName.entrySet())
        {
            all.put("db." + e.getKey(), e.getValue().get());
        }
        return all;
    }

    /** The in-memory database, counting every query the app builds on it, by name. */
    static final class Counted extends InMemoryOrma
    {
        final AtomicLong queries = new AtomicLong();
        final Map<String, AtomicLong> byName = new ConcurrentHashMap<>();

        private void count(final String name)
        {
            if (Thread.currentThread() != Tox.COUNTED)
            {
                return;
            }
            queries.incrementAndGet();
            byName.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
        }

        @Override
        public GroupMessage selectFromGroupMessage()
        {
            count("selectFromGroupMessage");
            return super.selectFromGroupMessage();
        }

        @Override
        public long insertIntoGroupMessage(final GroupMessage obj)
        {
            count("insertIntoGroupMessage");
            return super.insertIntoGroupMessage(obj);
        }

        @Override
        public GroupMessage updateGroupMessage()
        {
            count("updateGroupMessage");
            return super.updateGroupMessage();
        }

        @Override
        public GroupMessage deleteFromGroupMessage()
        {
            count("deleteFromGroupMessage");
            return super.deleteFromGroupMessage();
        }

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            count("selectFromTRIFADatabaseGlobalsNew");
            return super.selectFromTRIFADatabaseGlobalsNew();
        }

        @Override
        public long insertIntoTRIFADatabaseGlobalsNew(final TRIFADatabaseGlobalsNew obj)
        {
            count("insertIntoTRIFADatabaseGlobalsNew");
            return super.insertIntoTRIFADatabaseGlobalsNew(obj);
        }

        @Override
        public TRIFADatabaseGlobalsNew updateTRIFADatabaseGlobalsNew()
        {
            count("updateTRIFADatabaseGlobalsNew");
            return super.updateTRIFADatabaseGlobalsNew();
        }

        @Override
        public TRIFADatabaseGlobalsNew deleteFromTRIFADatabaseGlobalsNew()
        {
            count("deleteFromTRIFADatabaseGlobalsNew");
            return super.deleteFromTRIFADatabaseGlobalsNew();
        }

        @Override
        public GroupDB selectFromGroupDB()
        {
            count("selectFromGroupDB");
            return super.selectFromGroupDB();
        }

        @Override
        public long insertIntoGroupDB(final GroupDB obj)
        {
            count("insertIntoGroupDB");
            return super.insertIntoGroupDB(obj);
        }

        @Override
        public GroupDB updateGroupDB()
        {
            count("updateGroupDB");
            return super.updateGroupDB();
        }

        @Override
        public GroupDB deleteFromGroupDB()
        {
            count("deleteFromGroupDB");
            return super.deleteFromGroupDB();
        }

        @Override
        public GroupPeerDB selectFromGroupPeerDB()
        {
            count("selectFromGroupPeerDB");
            return super.selectFromGroupPeerDB();
        }

        @Override
        public long insertIntoGroupPeerDB(final GroupPeerDB obj)
        {
            count("insertIntoGroupPeerDB");
            return super.insertIntoGroupPeerDB(obj);
        }

        @Override
        public GroupPeerDB updateGroupPeerDB()
        {
            count("updateGroupPeerDB");
            return super.updateGroupPeerDB();
        }

        @Override
        public GroupPeerDB deleteFromGroupPeerDB()
        {
            count("deleteFromGroupPeerDB");
            return super.deleteFromGroupPeerDB();
        }

        @Override
        public Message selectFromMessage()
        {
            count("selectFromMessage");
            return super.selectFromMessage();
        }

        @Override
        public long insertIntoMessage(final Message obj)
        {
            count("insertIntoMessage");
            return super.insertIntoMessage(obj);
        }

        @Override
        public Message updateMessage()
        {
            count("updateMessage");
            return super.updateMessage();
        }

        @Override
        public Message deleteFromMessage()
        {
            count("deleteFromMessage");
            return super.deleteFromMessage();
        }

        @Override
        public FriendList selectFromFriendList()
        {
            count("selectFromFriendList");
            return super.selectFromFriendList();
        }

        @Override
        public long insertIntoFriendList(final FriendList obj)
        {
            count("insertIntoFriendList");
            return super.insertIntoFriendList(obj);
        }

        @Override
        public FriendList updateFriendList()
        {
            count("updateFriendList");
            return super.updateFriendList();
        }

        @Override
        public FriendList deleteFromFriendList()
        {
            count("deleteFromFriendList");
            return super.deleteFromFriendList();
        }

        @Override
        public Filetransfer selectFromFiletransfer()
        {
            count("selectFromFiletransfer");
            return super.selectFromFiletransfer();
        }

        @Override
        public long insertIntoFiletransfer(final Filetransfer obj)
        {
            count("insertIntoFiletransfer");
            return super.insertIntoFiletransfer(obj);
        }

        @Override
        public Filetransfer updateFiletransfer()
        {
            count("updateFiletransfer");
            return super.updateFiletransfer();
        }

        @Override
        public Filetransfer deleteFromFiletransfer()
        {
            count("deleteFromFiletransfer");
            return super.deleteFromFiletransfer();
        }
    }

    /** toxcore with one connected private group of listed peers, all online; every call counted, by name. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final AtomicLong CALLS = new AtomicLong();
        static final Map<String, AtomicLong> BY_NAME = new ConcurrentHashMap<>();
        static volatile long group = -1L;
        /** TOX_GROUP_PRIVACY_STATE: 1 a private group (invite only), 0 a public one. */
        static volatile int PRIVACY = 1;
        /** Our own role in the group (Tox_Group_Role): 0 founder, 1 moderator, 2 user, 3 observer. */
        static volatile int SELF_ROLE = 2;
        /** The thread whose calls are counted: the callbacks' own work, not what they hand to threads of their own. */
        static volatile Thread COUNTED = null;
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> LISTED = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
        /**
         * Peers toxcore has but does not list yet, not confirmed (their handshake done, their info not come): found by
         * key (tox_group_peer_by_public_key), with no name and the role toxcore gives every peer it adds (GR_USER),
         * with their link over TCP while toxcore tries to reach them (tox_group_peer_get_connection_status), and left
         * out of tox_group_get_peerlist and tox_group_peer_count.
         */
        private static final Map<Long, String> UNCONFIRMED = new ConcurrentHashMap<>();
        /**
         * Peers toxcore drops now, marked for deletion at its next iteration: its list still has them, while its lookup
         * by key (tox_group_peer_by_public_key) passes over them.
         */
        private static final Set<Long> DROPPING = ConcurrentHashMap.newKeySet();
        private static final String SELF_KEY = String.format(Locale.ROOT, "%064X", 0x0EL);
        private static final String SELF_NAME = "Me";
        /**
         * KHANDAQ (GRP-38): our own key and name in the group, those above unless a test gives others; reset gives
         * those above back.
         */
        static volatile String selfKey = SELF_KEY;
        static volatile String selfName = SELF_NAME;

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            PRIVACY = 1;
            SELF_ROLE = 2;
            selfKey = SELF_KEY;
            selfName = SELF_NAME;
            chatId = id.clone();
            LISTED.clear();
            NAMES.clear();
            UNCONFIRMED.clear();
            DROPPING.clear();
            CALLS.set(0);
            BY_NAME.clear();
        }

        static void member(final long peer, final String publicKey, final String name)
        {
            LISTED.put(peer, publicKey);
            NAMES.put(peer, name);
        }

        static void exit(final long peer)
        {
            LISTED.remove(peer);
            NAMES.remove(peer);
        }

        /** The listed peer {@code peer}, dropped now: still in toxcore's list, no longer found by its key. */
        static void dropping(final long peer)
        {
            DROPPING.add(peer);
        }

        /** A peer of {@code publicKey} toxcore has but does not list: not confirmed yet. */
        static void unconfirmed(final long peer, final String publicKey)
        {
            UNCONFIRMED.put(peer, publicKey);
        }

        private static void count(final String name)
        {
            if (Thread.currentThread() != COUNTED)
            {
                return;
            }
            CALLS.incrementAndGet();
            BY_NAME.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
        }

        @Implementation
        protected static long tox_group_new(final int a_TOX_GROUP_PRIVACY_STATE, final String group_name, final String my_peer_name)
        {
            count("tox_group_new");
            return 0L;
        }

        @Implementation
        protected static long tox_group_join(final ByteBuffer chat_id_buffer, final long chat_id_length, final String my_peer_name, final String password)
        {
            count("tox_group_join");
            return 0L;
        }

        @Implementation
        protected static int tox_group_leave(final long group_number, final String part_message)
        {
            count("tox_group_leave");
            return 1;
        }

        @Implementation
        protected static int tox_group_disconnect(final long group_number)
        {
            count("tox_group_disconnect");
            return 1;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            count("tox_group_self_get_peer_id");
            return group_number == group ? 0L : -1L;
        }

        @Implementation
        protected static int tox_group_self_set_name(final long group_number, final String my_peer_name)
        {
            count("tox_group_self_set_name");
            return 1;
        }

        @Implementation
        protected static String tox_group_self_get_name(final long group_number)
        {
            count("tox_group_self_get_name");
            return group_number == group ? selfName : null;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            count("tox_group_self_get_public_key");
            return group_number == group ? selfKey : "-1";
        }

        @Implementation
        protected static int tox_group_self_get_role(final long group_number)
        {
            count("tox_group_self_get_role");
            return group_number == group ? SELF_ROLE : -1;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            count("tox_group_peer_get_role");
            return (group_number == group && (LISTED.containsKey(peer_id) || UNCONFIRMED.containsKey(peer_id))) ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            count("tox_group_get_chat_id");
            if (group_number != group) { return -1; } chat_id_buffer.put(chatId); chat_id_buffer.rewind(); return 0;
        }

        @Implementation
        protected static long tox_group_get_number_groups()
        {
            count("tox_group_get_number_groups");
            return group >= 0 ? 1L : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_grouplist()
        {
            count("tox_group_get_grouplist");
            return group >= 0 ? new long[]{group} : new long[0];
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            count("tox_group_peer_count");
            return group_number == group ? LISTED.size() : 0L;
        }

        @Implementation
        protected static int tox_group_get_peer_limit(final long group_number)
        {
            count("tox_group_get_peer_limit");
            return 1;
        }

        @Implementation
        protected static int tox_group_founder_set_peer_limit(final long group_number, final int max_peers)
        {
            count("tox_group_founder_set_peer_limit");
            return 1;
        }

        @Implementation
        protected static int tox_group_founder_set_password(final long group_number, final String password)
        {
            count("tox_group_founder_set_password");
            return 1;
        }

        @Implementation
        protected static int tox_group_founder_set_topic_lock(final long group_number, final int topic_lock)
        {
            count("tox_group_founder_set_topic_lock");
            return 1;
        }

        @Implementation
        protected static int tox_group_founder_set_privacy_state(final long group_number, final int privacy_state)
        {
            count("tox_group_founder_set_privacy_state");
            return 1;
        }

        @Implementation
        protected static int tox_group_get_topic_lock(final long group_number)
        {
            count("tox_group_get_topic_lock");
            return 1;
        }

        @Implementation
        protected static long tox_group_offline_peer_count(final long group_number)
        {
            count("tox_group_offline_peer_count");
            return 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            count("tox_group_get_peerlist");
            if (group_number != group) { return null; } final long[] peers = new long[LISTED.size()]; int i = 0; for (final Long peer : LISTED.keySet()) { peers[i++] = peer; } Arrays.sort(peers); return peers;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            count("tox_group_by_chat_id");
            final byte[] id = new byte[32]; chat_id_buffer.rewind(); chat_id_buffer.get(id); chat_id_buffer.rewind(); return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static int tox_group_get_privacy_state(final long group_number)
        {
            count("tox_group_get_privacy_state");
            return PRIVACY;
        }

        /** A removal toxcore makes of any peer it has (gc_kick_peer asks nothing of its confirmation). */
        @Implementation
        protected static int tox_group_mod_kick_peer(final long group_number, final long peer_id)
        {
            count("tox_group_mod_kick_peer");
            return 1;
        }

        /**
         * A change of role toxcore refuses a peer it has not confirmed, as one it does not have: gc_set_peer_role gives
         * -2, PEER_NOT_FOUND, which the bridge returns negative.
         */
        @Implementation
        protected static int tox_group_mod_set_role(final long group_number, final long peer_id, final int a_Tox_Group_Role)
        {
            count("tox_group_mod_set_role");
            return UNCONFIRMED.containsKey(peer_id) ? -2 : 1;
        }

        @Implementation
        protected static int tox_group_founder_set_voice_state(final long group_number, final int a_Tox_Group_Voice_State)
        {
            count("tox_group_founder_set_voice_state");
            return 1;
        }

        @Implementation
        protected static int tox_group_get_voice_state(final long group_number)
        {
            count("tox_group_get_voice_state");
            return 1;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            count("tox_group_peer_get_public_key");
            if (group_number != group) { return null; } return peer_id == 0L ? selfKey : LISTED.containsKey(peer_id) ? LISTED.get(peer_id) : UNCONFIRMED.get(peer_id);
        }

        @Implementation
        protected static String tox_group_savedpeer_get_public_key(final long group_number, final long slot_num)
        {
            count("tox_group_savedpeer_get_public_key");
            return "-1";
        }

        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key_string)
        {
            count("tox_group_peer_by_public_key");
            if (group_number != group || peer_public_key_string == null) { return -1L; } for (final Map.Entry<Long, String> e : LISTED.entrySet()) { if (!DROPPING.contains(e.getKey()) && peer_public_key_string.equalsIgnoreCase(e.getValue())) { return e.getKey(); } } for (final Map.Entry<Long, String> e : UNCONFIRMED.entrySet()) { if (peer_public_key_string.equalsIgnoreCase(e.getValue())) { return e.getKey(); } } return -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_name(final long group_number, final long peer_id)
        {
            count("tox_group_peer_get_name");
            // A peer not confirmed has no name yet: its name comes with its info, which confirms it.
            return group_number != group ? null : UNCONFIRMED.containsKey(peer_id) ? "" : NAMES.get(peer_id);
        }

        @Implementation
        protected static String tox_group_get_name(final long group_number)
        {
            count("tox_group_get_name");
            return group_number == group ? "Synthetic" : null;
        }

        @Implementation
        protected static String tox_group_get_topic(final long group_number)
        {
            count("tox_group_get_topic");
            return null;
        }

        @Implementation
        protected static int tox_group_set_topic(final long group_number, final String topic)
        {
            count("tox_group_set_topic");
            return 1;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            count("tox_group_peer_get_connection_status");
            if (group_number != group)
            {
                return 0;
            }
            // toxcore (gc_get_peer_connection_status) gives the link of every peer it has, confirmed or not.
            return LISTED.containsKey(peer_id) ? 2 : UNCONFIRMED.containsKey(peer_id) ? 1 : 0;
        }

        @Implementation
        protected static int tox_group_invite_friend(final long group_number, final long friend_number)
        {
            count("tox_group_invite_friend");
            return 1;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            count("tox_group_is_connected");
            return group_number == group ? 1 : 0;
        }

        @Implementation
        protected static int tox_group_reconnect(final long group_number)
        {
            count("tox_group_reconnect");
            return 1;
        }

        @Implementation
        protected static int tox_group_send_custom_packet(final long group_number, final int lossless, final byte[] data, final int data_length)
        {
            count("tox_group_send_custom_packet");
            return 1;
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id, final int lossless, final byte[] data, final int data_length)
        {
            count("tox_group_send_custom_private_packet");
            return 1;
        }

        @Implementation
        protected static long tox_group_send_message(final long group_number, final int a_TOX_MESSAGE_TYPE, final String message)
        {
            count("tox_group_send_message");
            return 0L;
        }

        @Implementation
        protected static int tox_group_send_private_message(final long group_number, final long peer_id, final int a_TOX_MESSAGE_TYPE, final String message)
        {
            count("tox_group_send_private_message");
            return 1;
        }

        @Implementation
        protected static int tox_group_send_private_message_by_peerpubkey(final long group_number, final String peer_public_key_string, final int a_TOX_MESSAGE_TYPE, final String message)
        {
            count("tox_group_send_private_message_by_peerpubkey");
            return 1;
        }

        @Implementation
        protected static long tox_group_invite_accept(final long friend_number, final ByteBuffer invite_data_buffer, final long invite_data_length, final String my_peer_name, final String password)
        {
            count("tox_group_invite_accept");
            return 0L;
        }
    }
}
