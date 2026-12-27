package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #50, 29.11.2026; iOS #368 and #372, desktop #365): a member we remove from a group is out of it at
 * once: out of the members, the count and the wakes, also after a start, until the same key is in the group again.
 *
 * <p>toxcore calls back nothing for a member we remove: gc_kick_peer marks the peer for deletion with no exit
 * (GC_EXIT_TYPE_NO_CALLBACK), drops it at its next iteration and lists it, online, until then; from the kick on its
 * saved peers give the key as a member offline. Android set the member an observer and kept it: in the dossier, the
 * side panel and the header's count, in the wakes of our group messages, and after a start, since the import of the
 * saved peers wrote its row back.
 *
 * <p>These remove a member as the member's screen does (GroupMemberActions.kickPeer) and read the members as the
 * dossier, the side panel and the header do, their database included (InMemoryOrma). toxcore is the stand-in
 * {@link Tox}, which answers a kick as toxcore does. The members: PersonA and Dana online, PersonD away (a saved peer).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupMemberWeRemoveTest.Tox.class})
public class GroupMemberWeRemoveTest
{
    private static final long SELF = 0L;
    private static final long PERSON_A = 3L;
    private static final long DANA = 4L;
    private static final long PERSON_C = 5L;

    private static final String SELF_KEY = key("0E");
    private static final String PERSON_A_KEY = key("A1");
    private static final String DANA_KEY = key("D4");
    private static final String PERSON_C_KEY = key("B2");
    private static final String PERSON_D_KEY = key("E5");

    /** The caches of the member reads are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private Context context;
    private String group;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6B);
        chatId[31] = (byte) n;
        Tox.reset(200L + n, chatId);
        Tox.member(PERSON_A, PERSON_A_KEY, "Ample");
        Tox.member(DANA, DANA_KEY, "Dana");
        // toxcore saves a member when it is confirmed, so the members online are among its saved peers too.
        Tox.saved(PERSON_A_KEY, DANA_KEY, PERSON_D_KEY);

        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);
        // PersonD is away: this device knows PersonD from an earlier run.
        final GroupPeerDB personD = new GroupPeerDB();
        personD.group_identifier = group;
        personD.tox_group_peer_pubkey = PERSON_D_KEY;
        personD.peer_name = "Yucca";
        personD.last_update_timestamp = System.currentTimeMillis();
        personD.first_join_timestamp = System.currentTimeMillis();
        db.insertIntoGroupPeerDB(personD);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_member_we_remove_is_out_of_the_members_and_the_count_at_once() throws Exception
    {
        startWithTheMembersRead();
        assertEquals(keys(PERSON_A_KEY, DANA_KEY, PERSON_D_KEY), members());
        // The group list's count, as it was read a moment before the kick.
        assertArrayEquals(new long[]{2L, 1L}, HelperGroup.count_authoritative_group_members(group));

        kick(DANA_KEY, "Dana");

        // toxcore still lists Dana, online, until its next iteration.
        assertTrue(Tox.listed(DANA_KEY));
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, HelperGroup.count_authoritative_group_members(group));
        assertNull(rowOf(DANA_KEY));
        assertTrue(HelperGroup.is_group_peer_departed(group, DANA_KEY));

        // A read of the peers while toxcore lists her does not write her back.
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        assertNull(rowOf(DANA_KEY));
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, freshCounts());

        // toxcore's next iteration drops her, with no exit; its saved peers give her key as a member away.
        Tox.iterate();
        assertFalse(Tox.listed(DANA_KEY));
        assertEquals(keys(DANA_KEY, PERSON_D_KEY), Tox.savedAway());
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        assertNull(rowOf(DANA_KEY));
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, freshCounts());
        assertTrue(HelperGroup.is_group_peer_departed(group, DANA_KEY));
    }

    @Test
    public void a_member_we_removed_stays_out_after_a_start() throws Exception
    {
        startWithTheMembersRead();
        kick(DANA_KEY, "Dana");
        Tox.iterate();

        startAgain();
        // The start reads the peers: toxcore has Dana among its saved peers.
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        assertNull(rowOf(DANA_KEY));
        assertTrue(HelperGroup.is_group_peer_departed(group, DANA_KEY));
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, freshCounts());
        // And once the saved peers are read for the members.
        readSavedPeers();
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, freshCounts());
    }

    @Test
    public void the_key_we_removed_is_a_member_again_when_it_joins_again() throws Exception
    {
        startWithTheMembersRead();
        kick(DANA_KEY, "Dana");
        Tox.iterate();
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());

        // Dana comes back with the same key, on the lowest free peer id.
        Tox.member(DANA, DANA_KEY, "Dana");
        HelperGroup.record_group_peer_on_join(Tox.group, group, DANA, DANA_KEY, 2);

        assertFalse(HelperGroup.is_group_peer_departed(group, DANA_KEY));
        assertNotNull(rowOf(DANA_KEY));
        assertEquals(keys(PERSON_A_KEY, DANA_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{2L, 1L}, freshCounts());
    }

    // ---- inbox #105: the numbers of the header and the dossier, and a key that is back without a join ----

    @Test
    public void a_member_we_remove_is_in_none_of_the_numbers() throws Exception
    {
        startWithTheMembersRead();
        assertEquals(keys(PERSON_A_KEY, DANA_KEY), counted(true));
        assertEquals(keys(PERSON_D_KEY), counted(false));
        assertEquals(2L, HelperGroup.read_members_for_counts(group).peer_count);

        kick(DANA_KEY, "Dana");

        // toxcore lists and counts Dana until its next iteration: GroupMemberCounts takes her out of its count.
        HelperGroup.GroupMembersRead read = HelperGroup.read_members_for_counts(group);
        assertEquals(2L, read.peer_count);
        assertEquals(Collections.singletonList(DANA_KEY), read.listed_left_out);
        assertTrue(read.gone.contains(DANA_KEY.toLowerCase(Locale.ROOT)));
        assertEquals(keys(PERSON_A_KEY), counted(true));
        assertEquals(keys(PERSON_D_KEY), counted(false));

        Tox.iterate();
        read = HelperGroup.read_members_for_counts(group);
        assertEquals(1L, read.peer_count);
        assertTrue(read.listed_left_out.isEmpty());
        assertTrue(read.gone.contains(DANA_KEY.toLowerCase(Locale.ROOT)));
        assertEquals(keys(PERSON_A_KEY), counted(true));
        assertEquals(keys(PERSON_D_KEY), counted(false));
    }

    @Test
    public void a_member_away_is_in_the_numbers_whether_toxcore_saves_it_or_not() throws Exception
    {
        Tox.saved(PERSON_A_KEY, DANA_KEY);
        startWithTheMembersRead();
        assertEquals(keys(PERSON_D_KEY), counted(false));
    }

    @Test
    public void a_text_right_after_the_removal_is_no_return_and_one_of_another_run_is() throws Exception
    {
        startWithTheMembersRead();
        kick(DANA_KEY, "Dana");
        // toxcore still hands over what she sent before.
        HelperGroup.on_group_message_received_from_peer(group, Tox.group, DANA_KEY);
        assertTrue(HelperGroup.is_group_peer_departed(group, DANA_KEY));
        assertNull(rowOf(DANA_KEY));

        Tox.iterate();
        startAgain();
        // Her mark has no time now. She is in the group: this device missed her join.
        Tox.member(DANA, DANA_KEY, "Dana");
        HelperGroup.on_group_message_received_from_peer(group, Tox.group, DANA_KEY);
        assertFalse(HelperGroup.is_group_peer_departed(group, DANA_KEY));
        assertNotNull(rowOf(DANA_KEY));
        assertEquals(keys(PERSON_A_KEY, DANA_KEY, PERSON_D_KEY), members());
        assertEquals(keys(PERSON_A_KEY, DANA_KEY), counted(true));
    }

    @Test
    public void a_key_toxcore_lists_again_after_a_start_is_a_member_and_stays_one_when_it_goes_offline()
            throws Exception
    {
        startWithTheMembersRead();
        kick(DANA_KEY, "Dana");
        Tox.iterate();
        startAgain();

        Tox.member(DANA, DANA_KEY, "Dana");
        // Before the peers are read into the database she is live already.
        assertEquals(keys(PERSON_A_KEY, DANA_KEY), counted(true));
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        assertFalse(HelperGroup.is_group_peer_departed(group, DANA_KEY));
        assertNotNull(rowOf(DANA_KEY));

        Tox.exit(DANA);
        assertEquals(keys(PERSON_A_KEY), counted(true));
        assertEquals(keys(DANA_KEY, PERSON_D_KEY), counted(false));
        assertEquals(keys(PERSON_A_KEY, DANA_KEY, PERSON_D_KEY), members());
    }

    @Test
    public void a_member_we_remove_is_not_written_back_while_listed_also_without_a_saved_slot() throws Exception
    {
        // toxcore saves a peer only while it has a slot for it: in a group with more members than it saves, Dana
        // has none.
        Tox.saved(PERSON_A_KEY, PERSON_D_KEY);
        startWithTheMembersRead();

        kick(DANA_KEY, "Dana");
        assertTrue(Tox.listed(DANA_KEY));
        // Two reads of the peers while toxcore lists her: the first reads saved peers that have no slot of hers.
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        assertNull(rowOf(DANA_KEY));
        assertTrue(HelperGroup.is_group_peer_departed(group, DANA_KEY));
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
    }

    @Test
    public void a_member_that_said_it_is_leaving_and_we_remove_is_counted_once() throws Exception
    {
        startWithTheMembersRead();
        // Dana's leave notice comes; toxcore lists her until her exit.
        HelperGroup.on_group_leave_notice(Tox.group, DANA);
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, freshCounts());

        // We remove her before that exit: there is none to come, and toxcore counts her away from now on.
        kick(DANA_KEY, "Dana");
        assertEquals(keys(DANA_KEY, PERSON_D_KEY), Tox.savedAway());
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, freshCounts());

        Tox.iterate();
        assertEquals(keys(PERSON_A_KEY, PERSON_D_KEY), members());
        assertArrayEquals(new long[]{1L, 1L}, freshCounts());
    }

    @Test
    public void a_reaction_of_ours_wakes_a_members_contact_and_not_one_removed_by_us_or_another_moderator()
            throws Exception
    {
        Tox.member(PERSON_C, PERSON_C_KEY, "Birch");
        Tox.saved(PERSON_A_KEY, DANA_KEY, PERSON_C_KEY, PERSON_D_KEY);
        startWithTheMembersRead();
        // Each author's contact told us by its presence (190/02) which member of the group it is.
        final String personAContact = key("1A");
        final String danaContact = key("4D");
        final String personCContact = key("2B");
        final String personDContact = key("5E");
        presence(personAContact, PERSON_A_KEY);
        presence(danaContact, DANA_KEY);
        presence(personCContact, PERSON_C_KEY);
        presence(personDContact, PERSON_D_KEY);
        assertEquals(danaContact, PushPreviewSender.reactionWakeContact(context, group, DANA_KEY));
        assertEquals(personCContact, PushPreviewSender.reactionWakeContact(context, group, PERSON_C_KEY));

        // We remove Dana; another moderator removes PersonC, whose exit toxcore reports as a kick.
        kick(DANA_KEY, "Dana");
        Tox.exit(PERSON_C);
        MainActivity.android_tox_callback_group_peer_exit_cb_method(
                Tox.group, PERSON_C, ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_KICK.value);

        assertNull(PushPreviewSender.reactionWakeContact(context, group, DANA_KEY));
        assertNull(PushPreviewSender.reactionWakeContact(context, group, PERSON_C_KEY));
        // A member online and one away (his app closed) are members: a reaction wakes their contact as before.
        assertEquals(personAContact, PushPreviewSender.reactionWakeContact(context, group, PERSON_A_KEY));
        assertEquals(personDContact, PushPreviewSender.reactionWakeContact(context, group, PERSON_D_KEY));

        // And after a start.
        Tox.iterate();
        startAgain();
        assertNull(PushPreviewSender.reactionWakeContact(context, group, DANA_KEY));
        assertNull(PushPreviewSender.reactionWakeContact(context, group, PERSON_C_KEY));
        assertEquals(personAContact, PushPreviewSender.reactionWakeContact(context, group, PERSON_A_KEY));
        assertEquals(personDContact, PushPreviewSender.reactionWakeContact(context, group, PERSON_D_KEY));
    }

    // ---- steps ----

    /** A contact's presence (190/02): the hash of this group and its member's key in it. */
    private void presence(final String contact, final String member)
    {
        final byte[] hash = PushPreviewCrypto.presenceHash(
                PushPreviewCrypto.unhex(group, PushPreviewCrypto.CHAT_ID_BYTES),
                PushPreviewCrypto.unhex(member, PushPreviewCrypto.PUBLIC_KEY_BYTES));
        assertNotNull(hash);
        PushPreviewStore.storePresence(context, contact, Collections.singletonList(PushPreviewCrypto.hex(hash)));
    }

    /** The app as it runs: the peers read into the database, and the saved peers read for the members. */
    private void startWithTheMembersRead() throws Exception
    {
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        readSavedPeers();
        freshCounts();
    }

    /** The removal as the member's screen asks for it once the user confirmed it. */
    private void kick(final String key, final String name) throws Exception
    {
        final Method kick = GroupMemberActions.class.getDeclaredMethod("kickPeer", Context.class, String.class,
                                                                       String.class, String.class, Runnable.class);
        kick.setAccessible(true);
        kick.invoke(null, context, group, key, name, null);
        assertTrue("toxcore took the kick", Tox.kicked(key));
    }

    /**
     * A start of the app: what it kept in memory is gone, the database and toxcore's saved peers stay. toxcore no
     * longer lists the member, as after the iteration that dropped it.
     */
    private static void startAgain() throws Exception
    {
        for (final Field f : GroupPeerKeys.class.getDeclaredFields())
        {
            if (Modifier.isStatic(f.getModifiers()) && Map.class.isAssignableFrom(f.getType()))
            {
                f.setAccessible(true);
                ((Map<?, ?>) f.get(null)).clear();
            }
        }
        for (final String name : new String[]{"group_departed_peers", "saved_peer_roster_cache",
                                              "saved_peer_roster_cache_ts", "ngc_member_count_cache",
                                              "ngc_member_count_cache_ts", "group_peer_last_online_ms"})
        {
            final Field f = HelperGroup.class.getDeclaredField(name);
            f.setAccessible(true);
            ((Map<?, ?>) f.get(null)).clear();
        }
    }

    /** toxcore's saved peers read for the members (on a thread of its own), as when the dossier opens. */
    @SuppressWarnings("unchecked")
    private void readSavedPeers() throws Exception
    {
        final Field f = HelperGroup.class.getDeclaredField("saved_peer_roster_cache_ts");
        f.setAccessible(true);
        final Map<String, Long> readAt = (Map<String, Long>) f.get(null);
        final Field g = HelperGroup.class.getDeclaredField("saved_peer_roster_inflight");
        g.setAccessible(true);
        final Set<String> reading = (Set<String>) g.get(null);
        final String id = group.toLowerCase(Locale.ENGLISH);
        // A read an earlier look at the members started may still be on its way: once it has noted its time and
        // before it ends, a look starts no read of its own, and the time removed below would never come back.
        // KHANDAQ (23.12.2026): the end of each read is waited for, by no clock: the 5 s of the wall clock this
        // waited before ran out once in a full run of the JVM tests, in GroupOwnOldTextsTest, which reads alike.
        awaitSavedPeerReads();
        assertFalse("an earlier read of the saved peers ended", reading.contains(id));
        readAt.remove(id);
        members();
        awaitSavedPeerReads();
        assertTrue("saved peers read", readAt.containsKey(id));
    }

    /**
     * Waits, by no clock, for the reads of saved peers on their way to end, however long they take: each runs on a
     * thread of its own, which HelperGroup.get_saved_peer_roster_cached starts before it returns.
     */
    private static void awaitSavedPeerReads() throws InterruptedException
    {
        for (final Thread read : Thread.getAllStackTraces().keySet())
        {
            if ("roster-cache".equals(read.getName()))
            {
                read.join();
            }
        }
    }

    // ---- what is read ----

    /** The members the numbers are made of and the dossier shows: toxcore's, or the others; ourselves left out. */
    private Set<String> counted(final boolean listed)
    {
        final Set<String> keys = new TreeSet<>();
        for (final HelperGroup.GroupMemberDisplay m : HelperGroup.read_members_for_counts(group).members)
        {
            if (!m.self && m.listed == listed)
            {
                keys.add(m.pubkey.toUpperCase(Locale.ROOT));
            }
        }
        return keys;
    }

    /** The members the side panel and the invite list show, ourselves left out. */
    private Set<String> members()
    {
        final Set<String> keys = new TreeSet<>();
        for (final HelperGroup.GroupMemberDisplay m : HelperGroup.collect_group_members_for_display(group))
        {
            if (!m.self)
            {
                keys.add(m.pubkey.toUpperCase(Locale.ROOT));
            }
        }
        return keys;
    }

    /** The group list's count, online and away, read again (its cache lives 1.5 s; toxcore's drop tells nothing). */
    private long[] freshCounts()
    {
        HelperGroup.on_group_members_changed(group);
        return HelperGroup.count_authoritative_group_members(group);
    }

    private GroupPeerDB rowOf(final String key)
    {
        for (final GroupPeerDB row : db.groupPeers.all())
        {
            if (row != null && group.equalsIgnoreCase(row.group_identifier)
                && key.equalsIgnoreCase(row.tox_group_peer_pubkey))
            {
                return row;
            }
        }
        return null;
    }

    private static Set<String> keys(final String... keys)
    {
        return new TreeSet<>(Arrays.asList(keys));
    }

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    // ---- toxcore ----

    /**
     * toxcore, as far as the member reads and a kick ask it: one group, the peers it lists, its saved peers. A peer we
     * kick is marked for deletion: listed and online until {@link #iterate}, which drops it with no exit; its saved
     * peers give a key as a member away when it is not listed or is marked (group_chats.c skips such a peer).
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static volatile long group = -1L;
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> LISTED = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
        private static final Set<Long> MARKED = ConcurrentHashMap.newKeySet();
        private static final Set<String> KICKED = ConcurrentHashMap.newKeySet();
        private static final List<String> SAVED = new CopyOnWriteArrayList<>();

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            chatId = id.clone();
            LISTED.clear();
            NAMES.clear();
            MARKED.clear();
            KICKED.clear();
            SAVED.clear();
        }

        static void member(final long peer, final String publicKey, final String name)
        {
            LISTED.put(peer, publicKey);
            NAMES.put(peer, name);
        }

        /** toxcore's saved peers, a slot each. */
        static void saved(final String... keys)
        {
            SAVED.clear();
            SAVED.addAll(Arrays.asList(keys));
        }

        /** toxcore drops a peer and reports its exit (a member that left, or one another moderator removed). */
        static void exit(final long peer)
        {
            LISTED.remove(peer);
            NAMES.remove(peer);
        }

        /** toxcore's next iteration: the peers marked for deletion are dropped, with no exit. */
        static void iterate()
        {
            for (final Long peer : MARKED)
            {
                LISTED.remove(peer);
                NAMES.remove(peer);
            }
            MARKED.clear();
        }

        static boolean listed(final String key)
        {
            for (final String k : LISTED.values())
            {
                if (k.equalsIgnoreCase(key))
                {
                    return true;
                }
            }
            return false;
        }

        static boolean kicked(final String key)
        {
            return KICKED.contains(key.toUpperCase(Locale.ROOT));
        }

        /** The saved peers toxcore gives as members away. */
        static Set<String> savedAway()
        {
            final Set<String> away = new TreeSet<>();
            for (final String key : SAVED)
            {
                if (!inGroup(key))
                {
                    away.add(key);
                }
            }
            return away;
        }

        private static boolean inGroup(final String key)
        {
            for (final Map.Entry<Long, String> peer : LISTED.entrySet())
            {
                if (peer.getValue().equalsIgnoreCase(key) && !MARKED.contains(peer.getKey()))
                {
                    return true;
                }
            }
            return false;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return group_number == group ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return group_number == group ? SELF_KEY : "-1";
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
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
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (group_number != group)
            {
                return null;
            }
            return peer_id == SELF ? SELF_KEY : LISTED.get(peer_id);
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return group_number == group ? LISTED.size() : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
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
            return group_number == group ? NAMES.get(peer_id) : null;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            // TOX_GROUP_ROLE_USER
            return (group_number == group && LISTED.containsKey(peer_id)) ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            // TOX_CONNECTION_UDP while listed: toxcore keeps the connection of a marked peer until it drops it.
            return (group_number == group && LISTED.containsKey(peer_id)) ? 2 : 0;
        }

        @Implementation
        protected static String tox_group_savedpeer_get_public_key(final long group_number, final long slot_num)
        {
            if (group_number != group || slot_num < 0 || slot_num >= SAVED.size())
            {
                return "-1";
            }
            final String key = SAVED.get((int) slot_num);
            return inGroup(key) ? "-1" : key;
        }

        @Implementation
        protected static long tox_group_offline_peer_count(final long group_number)
        {
            return group_number == group ? savedAway().size() : 0L;
        }

        @Implementation
        protected static int tox_group_mod_kick_peer(final long group_number, final long peer_id)
        {
            final String key = LISTED.get(peer_id);
            if (group_number != group || peer_id == SELF || key == null || MARKED.contains(peer_id))
            {
                // -(TOX_ERR_GROUP_MOD_KICK_PEER_PEER_NOT_FOUND)
                return -2;
            }
            MARKED.add(peer_id);
            KICKED.add(key.toUpperCase(Locale.ROOT));
            return 1;
        }
    }
}
