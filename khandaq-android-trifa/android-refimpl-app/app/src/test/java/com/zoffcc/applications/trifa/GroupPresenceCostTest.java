package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, PWR-02): what one presence event of a group costs on Android, counted, in a synthetic group of
 * 128 and of 1000 members, and the bounds it must stay under. toxcore is the stand-in {@link Tox}, which counts every
 * call the app makes into it; the database is {@link CountingOrma}, which counts every query. Times are of the JVM and
 * of an in-memory database that scans its rows, not of a device: the counts are the measure, the times only rank the
 * steps.
 *
 * <p>Steps measured: the read of the header (AirGroupPanel.read, what an event asks for and what a tick reads when it
 * sees a change, GroupHeaderTickCostTest), the model work of one join (HelperGroup.record_group_peer_on_join) and the
 * read of toxcore's whole list (sync_group_peers_from_tox_to_db), which a join and an exit ran until task 19A's last
 * part, and which the maintenance runs every 30 s and our own join once. The read walked toxcore's whole peer list once
 * per listed peer (ensure_group_peer_recorded looking for the number the walk had), about 46 000 calls at 1000 members
 * with 290 online; it is now a few calls per listed peer. GroupJoinExitCostTest counts a join and an exit whole.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupPresenceCostTest.Tox.class})
public class GroupPresenceCostTest
{
    /**
     * Calls into toxcore the read of the list may make per member toxcore lists, and once (the slots of toxcore's
     * saved peers among them), and so a join, which makes 6 now. Measured: about 6 per listed member for the read,
     * 100 once; it was about 160 per listed member, at 1000 members with 290 online.
     */
    static final long JNI_PER_LISTED = 10L;
    static final long JNI_ONCE = 128L;
    /** Queries a join or an exit may make per member this device keeps, listed or not, and once. */
    static final long DB_PER_MEMBER = 5L;
    static final long DB_ONCE = 64L;

    private static final AtomicInteger GROUPS = new AtomicInteger();

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_member_who_comes_or_goes_in_a_group_of_128_costs_a_few_calls_per_member_online()
    {
        measure(128, 37);
    }

    @Test
    public void a_member_who_comes_or_goes_in_a_group_of_1000_costs_a_few_calls_per_member_online()
    {
        measure(1000, 290);
    }

    private void measure(final int members, final int online)
    {
        final CountingOrma db = new CountingOrma();
        final String group = syntheticGroup(db, members, online);

        // 1. One read of the header, as each event asks for it.
        final long[] read = cost(() -> AirGroupPanel.read(group), db, 5);
        final AirGroupPanel.Snapshot snapshot = AirGroupPanel.read(group);
        report(members, "header read (AirGroupPanel.read)", read);

        // 2. The model work of one join, and of one exit (sync_group_peers_from_tox_to_db, the bulk of it).
        final int joiner = online + 1;
        final long[] join = cost(() ->
                                 {
                                     Tox.member(joiner, key(joiner), "Member " + joiner);
                                     HelperGroup.record_group_peer_on_join(Tox.group, group, joiner, key(joiner), 2);
                                 }, db, 1);
        report(members, "join model work (record_group_peer_on_join)", join);
        final long[] exit = cost(() -> HelperGroup.sync_group_peers_from_tox_to_db(Tox.group), db, 3);
        report(members, "list read (sync_group_peers_from_tox_to_db)", exit);

        // 3. One event as the app handles it: the model work, then the header read the event asks for.
        System.out.println(String.format(Locale.ROOT, "T19A android members=%d step=one join event jni=%d db=%d AFTER",
                                         members, join[1] + read[1], join[2] + read[2]));
        assertTrue(snapshot.counts != null);

        final long listed = online + 1;
        assertTrue("join jni " + join[1], join[1] <= JNI_PER_LISTED * listed + JNI_ONCE);
        assertTrue("exit jni " + exit[1], exit[1] <= JNI_PER_LISTED * listed + JNI_ONCE);
        assertTrue("join db " + join[2], join[2] <= DB_PER_MEMBER * members + DB_ONCE);
        assertTrue("exit db " + exit[2], exit[2] <= DB_PER_MEMBER * members + DB_ONCE);
        // The read itself stays a walk over the members (each listed one is asked for its state once).
        assertTrue("read jni " + read[1], read[1] <= JNI_PER_LISTED * listed + JNI_ONCE);
    }

    /**
     * A private group of {@code members}: {@code online} of them listed by toxcore, the others rows this device keeps,
     * seen within 30 days, as the app has them once it read the listed peers into the database.
     */
    static String syntheticGroup(final CountingOrma db, final int members, final int online)
    {
        TrifaToxService.orma = db;
        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x5C);
        chatId[31] = (byte) n;
        Tox.reset(300L + n, chatId);
        for (int i = 1; i <= online; i++)
        {
            Tox.member(i, key(i), "Member " + i);
        }
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Synthetic " + members;
        db.insertIntoGroupDB(g);
        final long now = System.currentTimeMillis();
        for (int i = online + 1; i < members; i++)
        {
            final GroupPeerDB row = new GroupPeerDB();
            row.group_identifier = group;
            row.tox_group_peer_pubkey = key(i);
            row.peer_name = "Member " + i;
            row.last_update_timestamp = now - 3_600_000L;
            row.first_join_timestamp = now - 86_400_000L;
            db.insertIntoGroupPeerDB(row);
        }
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        AirGroupPanel.read(group);
        return group;
    }

    /** {elapsed ns median, jni calls, db queries} of one run of step, the median of runs. */
    static long[] cost(final Runnable step, final CountingOrma db, final int runs)
    {
        final long[] times = new long[runs];
        long jni = 0;
        long queries = 0;
        for (int r = 0; r < runs; r++)
        {
            Tox.CALLS.set(0);
            db.queries.set(0);
            final long start = System.nanoTime();
            step.run();
            times[r] = System.nanoTime() - start;
            jni = Tox.CALLS.get();
            queries = db.queries.get();
        }
        Arrays.sort(times);
        return new long[]{times[runs / 2], jni, queries};
    }

    static void report(final int members, final String step, final long[] cost)
    {
        System.out.println(String.format(Locale.ROOT, "T19A android members=%d step=%s ms=%.2f jni=%d db=%d AFTER",
                                         members, step, cost[0] / 1e6, cost[1], cost[2]));
    }

    static String key(final int i)
    {
        return String.format(Locale.ROOT, "%064X", (long) i + 0x1000L);
    }

    /** The in-memory database, counting every query the app builds on it. */
    static final class CountingOrma extends InMemoryOrma
    {
        final AtomicLong queries = new AtomicLong();

        @Override
        public GroupMessage selectFromGroupMessage()
        {
            queries.incrementAndGet();
            return super.selectFromGroupMessage();
        }

        @Override
        public GroupMessage updateGroupMessage()
        {
            queries.incrementAndGet();
            return super.updateGroupMessage();
        }

        @Override
        public GroupDB selectFromGroupDB()
        {
            queries.incrementAndGet();
            return super.selectFromGroupDB();
        }

        @Override
        public GroupDB updateGroupDB()
        {
            queries.incrementAndGet();
            return super.updateGroupDB();
        }

        @Override
        public GroupPeerDB selectFromGroupPeerDB()
        {
            queries.incrementAndGet();
            return super.selectFromGroupPeerDB();
        }

        @Override
        public long insertIntoGroupPeerDB(final GroupPeerDB obj)
        {
            queries.incrementAndGet();
            return super.insertIntoGroupPeerDB(obj);
        }

        @Override
        public GroupPeerDB updateGroupPeerDB()
        {
            queries.incrementAndGet();
            return super.updateGroupPeerDB();
        }

        @Override
        public GroupPeerDB deleteFromGroupPeerDB()
        {
            queries.incrementAndGet();
            return super.deleteFromGroupPeerDB();
        }

        @Override
        public FriendList selectFromFriendList()
        {
            queries.incrementAndGet();
            return super.selectFromFriendList();
        }

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            queries.incrementAndGet();
            return super.selectFromTRIFADatabaseGlobalsNew();
        }
    }

    /** toxcore with one connected private group of listed peers, all online; every call counted. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final AtomicLong CALLS = new AtomicLong();
        static volatile long group = -1L;
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> LISTED = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
        private static final String SELF_KEY = String.format(Locale.ROOT, "%064X", 0x0EL);

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            chatId = id.clone();
            LISTED.clear();
            NAMES.clear();
            CALLS.set(0);
        }

        static void member(final long peer, final String publicKey, final String name)
        {
            LISTED.put(peer, publicKey);
            NAMES.put(peer, name);
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            CALLS.incrementAndGet();
            return group_number == group ? 0L : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            CALLS.incrementAndGet();
            return group_number == group ? SELF_KEY : "-1";
        }

        @Implementation
        protected static int tox_group_self_get_role(final long group_number)
        {
            CALLS.incrementAndGet();
            return group_number == group ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            CALLS.incrementAndGet();
            return group_number == group ? 1 : 0;
        }

        @Implementation
        protected static int tox_group_get_privacy_state(final long group_number)
        {
            CALLS.incrementAndGet();
            // TOX_GROUP_PRIVACY_STATE_PRIVATE: an invite-only group, which says "N members, M online now".
            return 1;
        }

        @Implementation
        protected static int tox_group_get_voice_state(final long group_number)
        {
            CALLS.incrementAndGet();
            return 0;
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            CALLS.incrementAndGet();
            if (group_number != group)
            {
                return -1;
            }
            chat_id_buffer.put(chatId);
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            CALLS.incrementAndGet();
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            CALLS.incrementAndGet();
            if (group_number != group)
            {
                return null;
            }
            return peer_id == 0L ? SELF_KEY : LISTED.get(peer_id);
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            CALLS.incrementAndGet();
            return group_number == group ? LISTED.size() : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            CALLS.incrementAndGet();
            if (group_number != group)
            {
                return null;
            }
            final long[] peers = new long[LISTED.size()];
            int i = 0;
            for (final Long peer : LISTED.keySet())
            {
                peers[i++] = peer;
            }
            Arrays.sort(peers);
            return peers;
        }

        /** A peer by its key, as toxcore finds it (HelperGroup asks so for a name and for a peer it lists). */
        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key_string)
        {
            CALLS.incrementAndGet();
            if ((group_number != group) || peer_public_key_string == null)
            {
                return -1L;
            }
            for (final Long peer : LISTED.keySet())
            {
                if (peer_public_key_string.equalsIgnoreCase(LISTED.get(peer)))
                {
                    return peer;
                }
            }
            return -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_name(final long group_number, final long peer_id)
        {
            CALLS.incrementAndGet();
            return group_number == group ? NAMES.get(peer_id) : null;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            CALLS.incrementAndGet();
            return (group_number == group && LISTED.containsKey(peer_id)) ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            CALLS.incrementAndGet();
            return (group_number == group && LISTED.containsKey(peer_id)) ? 2 : 0;
        }

        @Implementation
        protected static String tox_group_savedpeer_get_public_key(final long group_number, final long slot_num)
        {
            CALLS.incrementAndGet();
            return "-1";
        }

        @Implementation
        protected static long tox_group_offline_peer_count(final long group_number)
        {
            CALLS.incrementAndGet();
            return 0L;
        }
    }
}
