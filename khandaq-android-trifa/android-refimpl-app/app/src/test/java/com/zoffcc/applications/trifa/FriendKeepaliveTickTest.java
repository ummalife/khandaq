package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PWR-01, inbox #87): the keepalive tick takes the friends and the state of their links from toxcore at
 * each tick, not from the database, so a friend added, removed, or whose link came up or went down is seen at the
 * next tick. toxcore is played here by a map of friend numbers to TOX_CONNECTION values.
 */
public class FriendKeepaliveTickTest
{
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    private static final int TCP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value;
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final byte[] KEEPALIVE_WITH_CHUNKS = {(byte) ConnectionHealthMonitor.PKT_CONN_KEEPALIVE,
            (byte) ConnectionHealthMonitor.KEEPALIVE_FLAG_REASSEMBLES_CHUNKS};
    private static final long KEEPALIVE = ConnectionHealthMonitor.FRIEND_KEEPALIVE_INTERVAL_MS;

    private static final class Toxcore implements ConnectionHealthMonitor.FriendLinks
    {
        final Map<Long, Integer> links = new LinkedHashMap<>();
        final List<Long> sent = new ArrayList<>();

        @Override
        public long[] friendNumbers()
        {
            final long[] numbers = new long[links.size()];
            int i = 0;
            for (long fn : links.keySet())
            {
                numbers[i++] = fn;
            }
            return numbers;
        }

        @Override
        public int connectionStatus(final long friendNumber)
        {
            final Integer status = links.get(friendNumber);
            return status == null ? NONE : status;
        }

        @Override
        public boolean sendKeepalive(final long friendNumber)
        {
            sent.add(friendNumber);
            return true;
        }

        List<Long> tick(final long now)
        {
            sent.clear();
            ConnectionHealthMonitor.tickFriendKeepalives(now, this);
            return new ArrayList<>(sent);
        }
    }

    /** The monitor stamps activity with the wall clock, so the ticks of a test run from its start. */
    private final long t0 = System.currentTimeMillis();

    @After
    public void forgetTheFriendsOfThisTest()
    {
        ConnectionHealthMonitor.forgetRemovedFriends(new long[0]);
    }

    @Test
    public void aLinkThatComesUpGetsAKeepaliveAtTheNextTickAndALinkThatWentDownGetsNone()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9101L, UDP);
        tox.links.put(9102L, NONE);
        assertEquals(Arrays.asList(9101L), tox.tick(t0));
        // a keepalive every 30 s while the link is up, none to a friend with no link
        assertEquals(Arrays.<Long>asList(), tox.tick(t0 + 5_000L));
        assertEquals(Arrays.asList(9101L), tox.tick(t0 + KEEPALIVE + 1_000L));

        // toxcore's links change between two ticks: the database is not asked and may still say the old ones
        tox.links.put(9101L, NONE);
        tox.links.put(9102L, TCP);
        assertEquals(Arrays.asList(9102L), tox.tick(t0 + 2 * KEEPALIVE + 2_000L));
        tox.links.put(9102L, UDP);
        // TCP to UDP is the same link: no keepalive before its 30 s
        assertEquals(Arrays.<Long>asList(), tox.tick(t0 + 2 * KEEPALIVE + 7_000L));
    }

    @Test
    public void aFriendAddedWithALinkGetsAKeepaliveAtTheNextTick()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9111L, UDP);
        assertEquals(Arrays.asList(9111L), tox.tick(t0));

        tox.links.put(9112L, UDP);
        assertEquals(Arrays.asList(9112L), tox.tick(t0 + 5_000L));
        // added with no link yet: nothing until toxcore has one
        tox.links.put(9113L, NONE);
        assertEquals(Arrays.<Long>asList(), tox.tick(t0 + 10_000L));
        tox.links.put(9113L, TCP);
        assertEquals(Arrays.asList(9113L), tox.tick(t0 + 15_000L));
    }

    @Test
    public void aRemovedFriendIsForgottenAndItsNumberComesBackAsSomeoneNew()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9121L, UDP);
        tox.links.put(9122L, UDP);
        ConnectionHealthMonitor.onKeepaliveReceived(9121L, KEEPALIVE_WITH_CHUNKS, KEEPALIVE_WITH_CHUNKS.length);
        ConnectionHealthMonitor.onKeepaliveReceived(9122L, KEEPALIVE_WITH_CHUNKS, KEEPALIVE_WITH_CHUNKS.length);
        assertEquals(Arrays.asList(9121L, 9122L), tox.tick(t0));
        assertTrue(ConnectionHealthMonitor.sendsKeepalives(9121L));
        assertTrue(ConnectionHealthMonitor.reassemblesChunks(9121L));

        // removed while online: toxcore drops it from its list and reports no change of its link
        tox.links.remove(9121L);
        assertEquals(Arrays.<Long>asList(), tox.tick(t0 + 5_000L));
        assertFalse(ConnectionHealthMonitor.sendsKeepalives(9121L));
        assertFalse(ConnectionHealthMonitor.reassemblesChunks(9121L));
        // the friend that stays keeps what it told us
        assertTrue(ConnectionHealthMonitor.sendsKeepalives(9122L));
        assertTrue(ConnectionHealthMonitor.reassemblesChunks(9122L));

        // toxcore gives the number to the next friend added, here a client that sends no keepalives: it gets
        // ours at once, and its silence is not taken for a dead link
        tox.links.put(9121L, UDP);
        assertEquals(Arrays.asList(9121L), tox.tick(t0 + 10_000L));
        assertFalse(ConnectionHealthMonitor.isSilent(9121L, t0 + 10 * 60_000L));
        assertFalse(ConnectionHealthMonitor.reassemblesChunks(9121L));
    }

    @Test
    public void noFriendsLeftForgetsThemAll()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9131L, UDP);
        ConnectionHealthMonitor.onKeepaliveReceived(9131L, KEEPALIVE_WITH_CHUNKS, KEEPALIVE_WITH_CHUNKS.length);
        assertEquals(Arrays.asList(9131L), tox.tick(t0));

        tox.links.clear();
        assertEquals(Arrays.<Long>asList(), tox.tick(t0 + 5_000L));
        assertFalse(ConnectionHealthMonitor.sendsKeepalives(9131L));
    }

    @Test
    public void aFailedListChangesNothing()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9141L, UDP);
        ConnectionHealthMonitor.onKeepaliveReceived(9141L, KEEPALIVE_WITH_CHUNKS, KEEPALIVE_WITH_CHUNKS.length);
        final ConnectionHealthMonitor.FriendLinks failing = new ConnectionHealthMonitor.FriendLinks()
        {
            @Override
            public long[] friendNumbers()
            {
                throw new IllegalStateException("tox is not running");
            }

            @Override
            public int connectionStatus(final long friendNumber)
            {
                return UDP;
            }

            @Override
            public boolean sendKeepalive(final long friendNumber)
            {
                throw new AssertionError("no keepalive without the list");
            }
        };
        ConnectionHealthMonitor.tickFriendKeepalives(t0, failing);
        assertTrue(ConnectionHealthMonitor.sendsKeepalives(9141L));
        assertTrue(ConnectionHealthMonitor.reassemblesChunks(9141L));
    }
}
