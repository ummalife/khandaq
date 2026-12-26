package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rule 66): the pauses of the tox loop of more than 30 s, the last 20, and
 * what toxcore said in the 3 minutes after each: when it first said our node was offline, said it was online once it
 * was offline then or had gone offline since, first said a friend's link was down, and first that one was up.
 */
public class PauseMeterTest
{
    private static final int NONE = 0;
    private static final int TCP = 1;
    private static final int UDP = 2;
    private static final long WALL = 1798279200000L;

    @Test
    public void the_last_20_are_kept_the_oldest_first()
    {
        final PauseMeter meter = new PauseMeter();
        assertTrue(meter.pauses(0L).isEmpty());
        for (int i = 0; i < 25; i++)
        {
            meter.paused(LoopPause.Kind.LOOP, WALL + i, 31_000L + i, 0L, TCP, 1_000L * i);
        }
        final List<PauseMeter.Pause> kept = meter.pauses(100_000L);
        assertEquals(PauseMeter.MAX_PAUSES, kept.size());
        assertEquals(20, PauseMeter.MAX_PAUSES);
        assertEquals(31_005L, kept.get(0).awayMs);
        assertEquals(31_024L, kept.get(19).awayMs);
        assertEquals(WALL + 24, kept.get(19).wallMs);
    }

    @Test
    public void what_toxcore_says_counts_from_the_return_the_first_of_each()
    {
        final PauseMeter meter = new PauseMeter();
        // Before any pause: nothing is kept.
        meter.ownNode(NONE, 500L);
        meter.friendLink(true, 600L);
        meter.paused(LoopPause.Kind.BATTERY, WALL, 300_000L, 290_000L, TCP, 1_000L);
        meter.dropped(4L);
        meter.friendLink(false, 1_500L);
        meter.friendLink(false, 1_700L);
        meter.ownNode(NONE, 3_000L);
        meter.ownNode(TCP, 5_000L);
        meter.ownNode(NONE, 6_000L);
        meter.friendLink(true, 7_000L);
        meter.friendLink(true, 8_000L);
        final PauseMeter.Pause p = meter.pauses(10_000L).get(0);
        assertEquals(true, p.battery);
        assertEquals(300_000L, p.awayMs);
        assertEquals(290_000L, p.sleptMs);
        assertEquals(TCP, p.status);
        assertEquals(4L, p.dropped);
        assertEquals(500L, p.friendDropMs);
        assertEquals(2_000L, p.offlineMs);
        assertEquals(4_000L, p.onlineMs);
        assertEquals(6_000L, p.friendUpMs);
        assertEquals(9_000L, p.watchedMs);
    }

    @Test
    public void online_counts_once_our_node_was_offline_at_the_return_or_went_offline_since()
    {
        final PauseMeter meter = new PauseMeter();
        meter.paused(LoopPause.Kind.LOOP, WALL, 31_000L, 31_000L, TCP, 0L);
        // TCP to UDP is no coming back: it was online all along.
        meter.ownNode(UDP, 2_000L);
        assertEquals(-1L, meter.pauses(3_000L).get(0).onlineMs);
        assertEquals(-1L, meter.pauses(3_000L).get(0).offlineMs);

        meter.paused(LoopPause.Kind.LOOP, WALL, 31_000L, 31_000L, NONE, 10_000L);
        meter.ownNode(UDP, 12_500L);
        final PauseMeter.Pause second = meter.pauses(13_000L).get(1);
        assertEquals(2_500L, second.onlineMs);
        assertEquals(-1L, second.offlineMs);
        assertEquals(-1L, second.dropped);
        assertEquals(-1L, second.friendDropMs);
        assertEquals(-1L, second.friendUpMs);
    }

    @Test
    public void a_pause_is_watched_for_3_minutes_or_until_the_next()
    {
        final PauseMeter meter = new PauseMeter();
        meter.paused(LoopPause.Kind.LOOP, WALL, 40_000L, 40_000L, TCP, 0L);
        meter.ownNode(NONE, PauseMeter.WATCH_MS);
        meter.friendLink(true, PauseMeter.WATCH_MS + 1L);
        PauseMeter.Pause p = meter.pauses(500_000L).get(0);
        assertEquals(180_000L, PauseMeter.WATCH_MS);
        assertEquals(-1L, p.offlineMs);
        assertEquals(-1L, p.friendUpMs);
        assertEquals(PauseMeter.WATCH_MS, p.watchedMs);

        meter.paused(LoopPause.Kind.LOOP, WALL, 40_000L, 40_000L, TCP, 600_000L);
        meter.paused(LoopPause.Kind.LOOP, WALL, 40_000L, 40_000L, TCP, 660_000L);
        meter.friendLink(true, 670_000L);
        final List<PauseMeter.Pause> said = meter.pauses(700_000L);
        // The one before ends where the next begins, and what comes then is the next one's.
        assertEquals(60_000L, said.get(1).watchedMs);
        assertEquals(-1L, said.get(1).friendUpMs);
        assertEquals(10_000L, said.get(2).friendUpMs);
        assertEquals(40_000L, said.get(2).watchedMs);
        // dropped names the last pause only.
        meter.dropped(2L);
        p = meter.pauses(700_000L).get(2);
        assertEquals(2L, p.dropped);
        assertEquals(-1L, meter.pauses(700_000L).get(1).dropped);
    }
}
