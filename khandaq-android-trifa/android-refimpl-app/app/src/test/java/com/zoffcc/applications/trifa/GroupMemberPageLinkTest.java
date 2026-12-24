package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupPeerDB;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Counted;
import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Tox;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/MEMBERS.md, "Automated test clients"; X-3, docs/GROUP-SETTINGS.md section 7, rule 5): a member's own
 * page says what toxcore says of their link, of the peer toxcore lists by the member's key, as the rows of the list of
 * the members read it (GroupPeerInfoActivity). toxcore also has peers it has not confirmed yet: one it dropped after
 * 58 s of silence and has again at once while it tries to reach them, at a new number while the one it drops is still
 * in its list. Its lookup by key finds such a peer and toxcore gives its link, over TCP, yet lists it nowhere. The page
 * reads the link of none such: not of a member whose row it shows, nor of an automated test client who is not a
 * contact, whom no list of this device's has and whose page reads their link from toxcore while toxcore lists them.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class GroupMemberPageLinkTest
{
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    private static final int TCP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value;
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;

    private final boolean started = TrifaToxService.is_tox_started;
    private final int selfConnection = TRIFAGlobals.global_self_connection_status;

    @Before
    public void setUp()
    {
        // Our own node is online, so what toxcore says of the members' presence counts (AirGroupPanel).
        TRIFAGlobals.global_self_connection_status = UDP;
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_self_connection_status = selfConnection;
        TrifaToxService.is_tox_started = started;
        TrifaToxService.orma = null;
        Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_member_whose_row_is_online_has_the_link_of_the_peer_toxcore_lists_never_of_one_not_confirmed()
            throws Exception
    {
        final Counted db = new Counted();
        final String group = group(db);
        final String key = GroupPresenceCostTest.key(9);
        final Object page = read(group, key);
        assertEquals("Member 9", member(page).name);
        assertTrue(member(page).online);
        assertEquals(UDP, link(page));

        // toxcore drops them, still listed, and has them again at once at another number, not confirmed.
        Tox.dropping(9L);
        Tox.unconfirmed(90L, key);
        assertEquals(90L, MainActivity.tox_group_peer_by_public_key(Tox.group, key));
        assertEquals(TCP, MainActivity.tox_group_peer_get_connection_status(Tox.group, 90L));
        assertEquals(HelperGroup.GROUP_PEER_NOT_LISTED, HelperGroup.group_peer_number_listed(Tox.group, key));
        final Object again = read(group, key);
        // Their row is the one the list has, online; the peer not confirmed gives it no link.
        assertEquals("Member 9", member(again).name);
        assertTrue(member(again).online);
        assertEquals(NONE, link(again));
    }

    @Test
    public void a_test_client_has_the_link_of_the_peer_toxcore_lists_and_is_offline_while_not_confirmed()
            throws Exception
    {
        final Counted db = new Counted();
        final String group = group(db);
        final String listed = GroupPresenceCostTest.key(73);
        Tox.member(73L, listed, "tt2 73");
        final Object page = read(group, listed);
        // Their page takes them for a test client, by the name toxcore gives.
        assertEquals("tt2 73", member(page).name);
        assertTrue(member(page).online);
        assertEquals(UDP, link(page));

        // A test client toxcore dropped and has again, not confirmed: the row of their time here keeps their name.
        final String away = GroupPresenceCostTest.key(71);
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = away;
        row.peer_name = "tt2 71";
        row.last_update_timestamp = System.currentTimeMillis() - 3_600_000L;
        row.first_join_timestamp = System.currentTimeMillis() - 86_400_000L;
        db.insertIntoGroupPeerDB(row);
        GroupPeerSnapshot.changed();
        Tox.unconfirmed(71L, away);
        // toxcore finds them by key and gives their link, but lists them nowhere.
        assertEquals(71L, MainActivity.tox_group_peer_by_public_key(Tox.group, away));
        assertEquals(TCP, MainActivity.tox_group_peer_get_connection_status(Tox.group, 71L));
        assertEquals(HelperGroup.GROUP_PEER_NOT_LISTED, HelperGroup.group_peer_number_listed(Tox.group, away));
        final Object notConfirmed = read(group, away);
        // Their page takes them for a test client, by the name kept, offline and with no link.
        assertEquals("tt2 71", member(notConfirmed).name);
        assertFalse(member(notConfirmed).online);
        assertEquals(NONE, link(notConfirmed));
    }

    /** A connected group with 10 members toxcore lists, none of them a test client. */
    private static String group(final Counted db)
    {
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        TrifaToxService.is_tox_started = true;
        return HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
    }

    /** What the page of the member of {@code key} reads of them, on its worker (GroupPeerInfoActivity.read). */
    private static Object read(final String group, final String key) throws Exception
    {
        final Method read = GroupPeerInfoActivity.class.getDeclaredMethod("read", String.class, String.class,
                                                                           int.class);
        read.setAccessible(true);
        return read.invoke(null, group, key, 0);
    }

    private static AirGroupModel.Member member(final Object page) throws Exception
    {
        return (AirGroupModel.Member) field(page, "member");
    }

    private static int link(final Object page) throws Exception
    {
        return (Integer) field(page, "link");
    }

    private static Object field(final Object page, final String name) throws Exception
    {
        final Field field = page.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(page);
    }
}
