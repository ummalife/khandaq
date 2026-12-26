package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): back from battery saving after more than 30 s with the screen on,
 * our node reads connecting while toxcore says it is online: until toxcore brings up the link of a friend, until the
 * relays' check of the return is over (15 s), or until toxcore says anything of our node again. What the first
 * tox_iterate of the return reads waited in the sockets through the sleep: of it, only toxcore saying our node is
 * offline counts. Our node off, connecting or on a restricted network reads as it is. The loop takes the end of a check
 * once.
 */
public class ReturnCheckTest
{
    private static final int NONE = 0;
    private static final int TCP = 1;
    private static final int UDP = 2;
    private static final AirModel.NetworkState[] NOT_ONLINE = {AirModel.NetworkState.CONNECTING,
                                                               AirModel.NetworkState.RESTRICTED,
                                                               AirModel.NetworkState.OFFLINE};

    @Test
    public void with_no_return_our_node_reads_as_toxcore_says()
    {
        final ReturnCheck check = new ReturnCheck();
        assertFalse(check.selfChecking(0L));
        assertEquals(AirModel.NetworkState.DIRECT, check.ownNode(AirModel.NetworkState.DIRECT, 0L));
        assertEquals(AirModel.NetworkState.RELAY, check.ownNode(AirModel.NetworkState.RELAY, 1_000L));
        assertFalse(check.takeEnd(1_000L));
        // The check of the app, which the screens read and toxcore's callbacks end.
        assertNotNull(ReturnCheck.SHARED);
    }

    @Test
    public void back_with_toxcore_saying_online_our_node_reads_connecting_for_the_relays_check()
    {
        final ReturnCheck check = new ReturnCheck();
        check.returned(true, 100_000L);
        check.socketsRead();
        assertTrue(check.selfChecking(100_000L));
        assertEquals(AirModel.NetworkState.CONNECTING, check.ownNode(AirModel.NetworkState.DIRECT, 100_000L));
        assertEquals(AirModel.NetworkState.CONNECTING, check.ownNode(AirModel.NetworkState.RELAY, 114_999L));
        for (final AirModel.NetworkState state : NOT_ONLINE)
        {
            assertEquals(state, check.ownNode(state, 105_000L));
        }
        assertFalse("not over yet", check.takeEnd(114_999L));
        // The relays' check of the return, as the passes have it.
        assertEquals(15_000L, BootstrapPlanner.RETURN_CHECK_MS);
        assertFalse(check.selfChecking(115_000L));
        assertEquals(AirModel.NetworkState.RELAY, check.ownNode(AirModel.NetworkState.RELAY, 115_000L));
        assertTrue(check.takeEnd(115_000L));
        assertFalse("once", check.takeEnd(116_000L));
    }

    @Test
    public void a_link_of_a_friend_brought_up_ends_it_once_the_sockets_were_read()
    {
        final ReturnCheck check = new ReturnCheck();
        check.returned(true, 0L);
        // In the first tox_iterate: what made it waited in the sockets.
        check.friendLinkUp();
        assertTrue(check.selfChecking(500L));
        check.socketsRead();
        assertTrue(check.selfChecking(600L));
        check.friendLinkUp();
        assertFalse(check.selfChecking(1_000L));
        assertEquals(AirModel.NetworkState.DIRECT, check.ownNode(AirModel.NetworkState.DIRECT, 1_000L));
        assertTrue(check.takeEnd(1_000L));
        assertFalse(check.takeEnd(2_000L));
    }

    @Test
    public void toxcore_saying_offline_ends_it_at_once_and_anything_else_once_the_sockets_were_read()
    {
        final ReturnCheck offline = new ReturnCheck();
        offline.returned(true, 0L);
        offline.ownNodeSaid(NONE);
        assertFalse(offline.selfChecking(1L));
        assertTrue(offline.takeEnd(1L));

        final ReturnCheck other = new ReturnCheck();
        other.returned(true, 0L);
        other.ownNodeSaid(UDP);
        assertTrue("from what waited in the sockets", other.selfChecking(1L));
        other.socketsRead();
        other.ownNodeSaid(TCP);
        assertFalse(other.selfChecking(2L));
        assertTrue(other.takeEnd(2L));
    }

    @Test
    public void back_with_toxcore_saying_offline_nothing_is_checked()
    {
        final ReturnCheck check = new ReturnCheck();
        check.returned(false, 0L);
        check.socketsRead();
        assertFalse(check.selfChecking(0L));
        assertEquals(AirModel.NetworkState.DIRECT, check.ownNode(AirModel.NetworkState.DIRECT, 0L));
        assertFalse("no check held our node, so none ends", check.takeEnd(20_000L));
    }

    @Test
    public void a_new_return_checks_anew()
    {
        final ReturnCheck check = new ReturnCheck();
        check.returned(true, 0L);
        check.socketsRead();
        check.friendLinkUp();
        check.returned(true, 50_000L);
        assertTrue(check.selfChecking(50_000L));
        assertFalse(check.takeEnd(50_000L));
        // Its own sockets are read anew: a friend's link before that counts for nothing.
        check.friendLinkUp();
        assertTrue(check.selfChecking(64_999L));
        assertTrue(check.takeEnd(65_000L));
    }
}
