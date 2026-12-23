package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #105): the date of a member's row is when this device last saw the member in the group
 * (docs/MEMBERS.md, "The date"): toxcore lists it, it joins, it exits, a live message comes from it. The import of
 * toxcore's saved peers, a mute and a name wrote the moment they happened, so nobody this device keeps ever became one
 * not seen for a long time.
 *
 * <p>toxcore is the stand-in of GroupMemberWeRemoveTest, the database InMemoryOrma.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupMemberWeRemoveTest.Tox.class})
public class GroupMemberDateTest
{
    private static final long AMINA = 3L;
    private static final long DANA = 4L;

    private static final String AMINA_KEY = key("A1");
    private static final String BILAL_KEY = key("B2");
    private static final String DANA_KEY = key("D4");
    private static final String YUSUF_KEY = key("E5");

    private static final long LONG_AGO = 1_600_000_000_000L;

    /** The caches of the member reads are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private String group;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6D);
        chatId[31] = (byte) n;
        GroupMemberWeRemoveTest.Tox.reset(600L + n, chatId);
        GroupMemberWeRemoveTest.Tox.member(AMINA, AMINA_KEY, "Amina");
        GroupMemberWeRemoveTest.Tox.saved(AMINA_KEY, YUSUF_KEY);

        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupMemberWeRemoveTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        GroupMemberWeRemoveTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_member_toxcore_lists_is_seen_now_and_a_saved_peer_was_never_seen()
    {
        final long before = System.currentTimeMillis();
        sync();
        assertTrue(dateOf(AMINA_KEY) >= before);
        assertEquals(0L, dateOf(YUSUF_KEY));
        sync();
        assertEquals(0L, dateOf(YUSUF_KEY));
        assertEquals(0L, HelperGroup.resolve_group_peer_last_seen_ms(group, YUSUF_KEY, rowOf(YUSUF_KEY)));
    }

    @Test
    public void a_date_that_is_stored_stays_until_the_member_is_seen_again()
    {
        row(AMINA_KEY, "Amina", LONG_AGO);
        row(YUSUF_KEY, "Yusuf", LONG_AGO);
        final long before = System.currentTimeMillis();
        sync();
        assertTrue(dateOf(AMINA_KEY) >= before);
        assertEquals(LONG_AGO, dateOf(YUSUF_KEY));
    }

    @Test
    public void a_name_and_a_role_without_the_member_move_no_date()
    {
        row(YUSUF_KEY, null, LONG_AGO);
        HelperGroup.ensure_group_peer_recorded(group, GroupMemberWeRemoveTest.Tox.group, YUSUF_KEY, "Yusuf");
        assertEquals("Yusuf", rowOf(YUSUF_KEY).peer_name);
        assertEquals(LONG_AGO, dateOf(YUSUF_KEY));
        // Without the peer id toxcore gives a member it lists.
        HelperGroup.update_group_peer_in_db(GroupMemberWeRemoveTest.Tox.group, group, -1L, YUSUF_KEY, 2);
        assertEquals(LONG_AGO, dateOf(YUSUF_KEY));
    }

    @Test
    public void a_mute_moves_no_date_and_gives_none()
    {
        row(YUSUF_KEY, "Yusuf", LONG_AGO);
        HelperGroup.group_notification_silent_peer_set(group, YUSUF_KEY, true);
        assertTrue(rowOf(YUSUF_KEY).notification_silent);
        assertEquals(LONG_AGO, dateOf(YUSUF_KEY));
        HelperGroup.group_notification_silent_peer_set(group, BILAL_KEY, true);
        assertTrue(rowOf(BILAL_KEY).notification_silent);
        assertEquals(0L, dateOf(BILAL_KEY));
    }

    @Test
    public void a_join_and_an_exit_move_the_date()
    {
        row(DANA_KEY, "Dana", LONG_AGO);
        final long before = System.currentTimeMillis();
        GroupMemberWeRemoveTest.Tox.member(DANA, DANA_KEY, "Dana");
        HelperGroup.record_group_peer_on_join(GroupMemberWeRemoveTest.Tox.group, group, DANA, DANA_KEY, 2);
        assertTrue(dateOf(DANA_KEY) >= before);

        row(YUSUF_KEY, "Yusuf", LONG_AGO);
        HelperGroup.record_group_peer_last_seen_on_exit(group, YUSUF_KEY);
        assertTrue(dateOf(YUSUF_KEY) >= before);
    }

    /**
     * KHANDAQ (docs/NETWORK.md C6 rule 36): when this device first saw a member in the group, which the long catch-up
     * serves it by. The import of toxcore's saved peers and a mute see nobody; the first time toxcore lists such a
     * member, or it joins, is its first sight, and a first sight stored stays.
     */
    @Test
    public void a_member_is_first_seen_when_toxcore_lists_it_never_by_a_saved_peer_or_a_mute()
    {
        row(DANA_KEY, "Dana", LONG_AGO);
        final long before = System.currentTimeMillis();
        sync();
        final long amina = firstSeen(AMINA_KEY);
        assertTrue(amina >= before);
        assertEquals(0L, firstSeen(YUSUF_KEY));
        HelperGroup.group_notification_silent_peer_set(group, BILAL_KEY, true);
        assertEquals(0L, firstSeen(BILAL_KEY));
        // A name without the member sees nobody either.
        HelperGroup.ensure_group_peer_recorded(group, GroupMemberWeRemoveTest.Tox.group, YUSUF_KEY, "Yusuf");
        assertEquals(0L, firstSeen(YUSUF_KEY));

        // Yusuf is listed and Bilal joins: first seen now; Amina and Dana keep theirs.
        GroupMemberWeRemoveTest.Tox.member(6L, YUSUF_KEY, "Yusuf");
        sync();
        assertTrue(firstSeen(YUSUF_KEY) >= before);
        GroupMemberWeRemoveTest.Tox.member(5L, BILAL_KEY, "Bilal");
        HelperGroup.record_group_peer_on_join(GroupMemberWeRemoveTest.Tox.group, group, 5L, BILAL_KEY, 2);
        assertTrue(firstSeen(BILAL_KEY) >= before);
        assertEquals(amina, firstSeen(AMINA_KEY));
        assertEquals(LONG_AGO, firstSeen(DANA_KEY));
    }

    @Test
    public void a_live_message_moves_the_date()
    {
        row(YUSUF_KEY, "Yusuf", LONG_AGO);
        final long before = System.currentTimeMillis();
        HelperGroup.on_group_message_received_from_peer(group, -1L, YUSUF_KEY);
        assertTrue(HelperGroup.resolve_group_peer_last_seen_ms(group, YUSUF_KEY, rowOf(YUSUF_KEY)) >= before);
    }

    private static void sync()
    {
        HelperGroup.sync_group_peers_from_tox_to_db(GroupMemberWeRemoveTest.Tox.group);
    }

    private void row(final String key, final String name, final long date)
    {
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = key;
        row.peer_name = name;
        row.last_update_timestamp = date;
        row.first_join_timestamp = date;
        db.insertIntoGroupPeerDB(row);
    }

    private GroupPeerDB rowOf(final String key)
    {
        final GroupPeerDB row = HelperGroup.lookup_group_peer_by_pubkey(group, key);
        assertNotNull(key, row);
        return row;
    }

    private long dateOf(final String key)
    {
        return rowOf(key).last_update_timestamp;
    }

    private long firstSeen(final String key)
    {
        return rowOf(key).first_join_timestamp;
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
}
