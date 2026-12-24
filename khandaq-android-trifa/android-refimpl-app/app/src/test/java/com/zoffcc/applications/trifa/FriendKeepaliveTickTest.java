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
import static org.junit.Assert.assertNull;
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
    private static final byte[] BARE_KEEPALIVE = {(byte) ConnectionHealthMonitor.PKT_CONN_KEEPALIVE};
    private static final long KEEPALIVE = ConnectionHealthMonitor.FRIEND_KEEPALIVE_INTERVAL_MS;

    private static final class Toxcore implements ConnectionHealthMonitor.FriendLinks
    {
        final Map<Long, Integer> links = new LinkedHashMap<>();
        final List<Long> sent = new ArrayList<>();
        /** The friends for whose silence the network started again, in order. */
        final List<Long> rebootstraps = new ArrayList<>();
        /** The friends whose link was up for 10 s with no keepalive, in order. */
        final List<Long> graceOver = new ArrayList<>();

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

        @Override
        public void rebootstrap(final long friendNumber, final int missed)
        {
            assertEquals(ConnectionHealthMonitor.MAX_MISSED_KEEPALIVES, missed);
            rebootstraps.add(friendNumber);
        }

        @Override
        public void keepaliveGraceOver(final long friendNumber)
        {
            graceOver.add(friendNumber);
        }

        /** The ticks of a test from {@code from} to {@code to}, 5 s apart, as the monitor ticks. */
        void ticks(final long from, final long to)
        {
            for (long at = from; at <= to; at += ConnectionHealthMonitor.TICK_INTERVAL_MS)
            {
                tick(at);
            }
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

            @Override
            public void rebootstrap(final long friendNumber, final int missed)
            {
                throw new AssertionError("no rebootstrap without the list");
            }

            @Override
            public void keepaliveGraceOver(final long friendNumber)
            {
                throw new AssertionError("nothing is told without the list");
            }
        };
        ConnectionHealthMonitor.tickFriendKeepalives(t0, failing);
        assertTrue(ConnectionHealthMonitor.sendsKeepalives(9141L));
        assertTrue(ConnectionHealthMonitor.reassemblesChunks(9141L));
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.4): a phone that falls asleep stops its keepalive and toxcore's own pings
     * together (iOS sends its keepalive only from the loop that runs Tox), so toxcore drops the link 32 s after the
     * last ping it heard, at most 62 s after that phone's last keepalive: the next one was due within 30 s. The
     * network starts again only after 60 s of silence and three ticks more on a link that is still up: never for a
     * phone asleep, however long it sleeps.
     */
    @Test
    public void aPhoneThatFallsAsleepNeverStartsTheNetworkAgain()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9151L, UDP);
        ConnectionHealthMonitor.onKeepaliveReceived(9151L, KEEPALIVE_WITH_CHUNKS, KEEPALIVE_WITH_CHUNKS.length);
        // Asleep from here: toxcore keeps its link until it times out, at t0 + 62 s at the latest.
        tox.ticks(t0 + 5_000L, t0 + 60_000L);
        tox.links.put(9151L, NONE);
        // What the callback of the link going down does (onFriendConnectionChanged).
        ConnectionHealthMonitor.noteFriendOffline(9151L);
        tox.ticks(t0 + 65_000L, t0 + 30 * 60_000L);
        assertEquals(Arrays.<Long>asList(), tox.rebootstraps);

        // It wakes: its link comes up, and its keepalive with it, or a little after.
        tox.links.put(9151L, UDP);
        tox.ticks(t0 + 30 * 60_000L + 5_000L, t0 + 30 * 60_000L + 60_000L);
        assertEquals(Arrays.<Long>asList(), tox.rebootstraps);
        assertFalse(ConnectionHealthMonitor.sendsKeepalives(9151L));
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.4): what the test above relies on. A friend that sends keepalives and
     * stays silent on a link that stays up, 60 s and three ticks more, starts the network again, at least 70 s after
     * the last thing it said; once its link is down, it starts nothing more.
     */
    @Test
    public void aLinkThatStaysUpInSilenceStartsTheNetworkAgain()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9161L, UDP);
        ConnectionHealthMonitor.onKeepaliveReceived(9161L, KEEPALIVE_WITH_CHUNKS, KEEPALIVE_WITH_CHUNKS.length);
        tox.ticks(t0 + 5_000L, t0 + 65_000L);
        assertEquals("not before 70 s", Arrays.<Long>asList(), tox.rebootstraps);
        tox.ticks(t0 + 70_000L, t0 + 80_000L);
        assertEquals(Arrays.asList(9161L), tox.rebootstraps);

        tox.links.put(9161L, NONE);
        ConnectionHealthMonitor.noteFriendOffline(9161L);
        tox.ticks(t0 + 85_000L, t0 + 10 * 60_000L);
        assertEquals(Arrays.asList(9161L), tox.rebootstraps);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a link up for 10 s with no keepalive is told once, so that a whole text
     * that waited for its keepalive goes in parts; one whose keepalive came is not. A link that comes back has its own
     * 10 s, from when it is seen up.
     */
    @Test
    public void aLinkUpTenSecondsWithNoKeepaliveIsToldOnce()
    {
        final Toxcore tox = new Toxcore();
        tox.links.put(9171L, UDP);
        tox.links.put(9172L, UDP);
        tox.tick(t0);
        ConnectionHealthMonitor.onKeepaliveReceived(9172L, KEEPALIVE_WITH_CHUNKS, KEEPALIVE_WITH_CHUNKS.length);
        tox.tick(t0 + 5_000L);
        assertEquals(Arrays.<Long>asList(), tox.graceOver);
        assertEquals(5_000L, ConnectionHealthMonitor.linkedForMs(9171L, t0 + 5_000L));
        assertNull(ConnectionHealthMonitor.liveAnswer(9171L));
        assertEquals(Boolean.TRUE, ConnectionHealthMonitor.liveAnswer(9172L));

        tox.tick(t0 + 10_000L);
        assertEquals(Arrays.asList(9171L), tox.graceOver);
        tox.ticks(t0 + 15_000L, t0 + 60_000L);
        assertEquals(Arrays.asList(9171L), tox.graceOver);

        tox.links.put(9171L, NONE);
        ConnectionHealthMonitor.noteFriendOffline(9171L);
        tox.tick(t0 + 65_000L);
        assertEquals(0L, ConnectionHealthMonitor.linkedForMs(9171L, t0 + 65_000L));
        tox.links.put(9171L, TCP);
        tox.ticks(t0 + 70_000L, t0 + 75_000L);
        assertEquals(Arrays.asList(9171L), tox.graceOver);
        tox.tick(t0 + 80_000L);
        assertEquals(Arrays.asList(9171L, 9171L), tox.graceOver);
    }

    /** KHANDAQ (task 50, docs/LONG-TEXTS.md 4.2): a keepalive says something new on its link only when it is news. */
    @Test
    public void aKeepaliveIsNewsWhenItIsTheFirstOfItsLinkOrSaysOtherwise()
    {
        assertTrue(ConnectionHealthMonitor.onKeepaliveReceived(9181L, KEEPALIVE_WITH_CHUNKS,
                                                               KEEPALIVE_WITH_CHUNKS.length));
        assertFalse(ConnectionHealthMonitor.onKeepaliveReceived(9181L, KEEPALIVE_WITH_CHUNKS,
                                                                KEEPALIVE_WITH_CHUNKS.length));
        assertTrue(ConnectionHealthMonitor.onKeepaliveReceived(9181L, BARE_KEEPALIVE, BARE_KEEPALIVE.length));
        assertFalse(ConnectionHealthMonitor.onKeepaliveReceived(9181L, BARE_KEEPALIVE, BARE_KEEPALIVE.length));
        assertEquals(Boolean.FALSE, ConnectionHealthMonitor.liveAnswer(9181L));
        ConnectionHealthMonitor.noteFriendOffline(9181L);
        assertNull(ConnectionHealthMonitor.liveAnswer(9181L));
        assertTrue(ConnectionHealthMonitor.onKeepaliveReceived(9181L, BARE_KEEPALIVE, BARE_KEEPALIVE.length));
    }
}
