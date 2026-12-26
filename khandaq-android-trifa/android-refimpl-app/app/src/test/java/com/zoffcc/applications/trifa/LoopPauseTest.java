package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rules 66, 67 and 70): the pauses of the tox loop, from the end of one
 * tox_iterate to the start of the next. After 1 s or more toxcore drops the friends' quiet links right before the
 * tox_iterate; after more than 30 s the pause is recorded, and toxcore forgets the relays' stalls right before that
 * tox_iterate and again right after it. The return of battery saving ends its pause itself, and the gate then finds it
 * ended. A library without the drop turns the drop off, and nothing else.
 */
public class LoopPauseTest
{
    private static final int NONE = 0;
    private static final int TCP = 1;
    /** 2026-12-26 10:00:00 UTC. */
    private static final long WALL = 1798279200000L;

    /** toxcore's calls as a test has them answer, each by its name, in order. */
    private static class Toxcore implements LoopPause.Natives
    {
        final List<String> calls = new ArrayList<>();
        /** What the next drops return. */
        long drops = 0L;
        /** What the next drops throw, if anything. */
        Throwable dropThrows;
        int status = TCP;

        @Override
        public long dropQuietFriendLinks()
        {
            calls.add("drop");
            if (dropThrows instanceof RuntimeException)
            {
                throw (RuntimeException) dropThrows;
            }
            if (dropThrows instanceof Error)
            {
                throw (Error) dropThrows;
            }
            return drops;
        }

        @Override
        public void forgetRelayStalls()
        {
            calls.add("forget");
        }

        @Override
        public int selfConnection()
        {
            calls.add("status");
            return status;
        }

        List<String> take()
        {
            final List<String> out = new ArrayList<>(calls);
            calls.clear();
            return out;
        }
    }

    /**
     * A native library from before the drop: no library holds it, so the JVM, as ART does, throws UnsatisfiedLinkError
     * at its first call.
     */
    private static final class Unlinked extends Toxcore
    {
        private static native long tox_khandaq_drop_quiet_friend_links();

        @Override
        public long dropQuietFriendLinks()
        {
            calls.add("drop");
            return tox_khandaq_drop_quiet_friend_links();
        }
    }

    private final List<String> log = new ArrayList<>();
    private final PauseMeter meter = new PauseMeter();

    private LoopPause pause(final Toxcore toxcore)
    {
        return new LoopPause(toxcore, meter, log::add);
    }

    // =============================================================================================
    // rule 70: the drop
    // =============================================================================================

    @Test
    public void the_first_tox_iterate_of_a_session_ends_no_pause()
    {
        final Toxcore toxcore = new Toxcore();
        final LoopPause pause = pause(toxcore);
        assertEquals(-1L, pause.ends(LoopPause.Kind.LOOP, 1, 50_000L, 50_000L, WALL));
        pause.iterated(1, 50_000L, 50_000L);
        assertEquals(Collections.<String>emptyList(), toxcore.take());

        // A new session after a stop: its first tox_iterate ends none either, however long since the last one.
        pause.iterated(1, 60_000L, 60_000L);
        assertEquals(-1L, pause.ends(LoopPause.Kind.LOOP, 2, 900_000L, 61_000L, WALL));
        pause.iterated(2, 900_000L, 61_000L);
        assertEquals(Collections.<String>emptyList(), toxcore.take());
        assertEquals(0, meter.pauses(900_000L).size());
        // And the next pause of that session counts from its own tox_iterate.
        assertEquals(1_500L, pause.ends(LoopPause.Kind.LOOP, 2, 901_500L, 62_500L, WALL));
        assertEquals(Collections.singletonList("drop"), toxcore.take());
    }

    @Test
    public void a_pause_of_a_second_or_more_has_toxcore_drop_the_quiet_links_right_before_the_tox_iterate()
    {
        final Toxcore toxcore = new Toxcore();
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 0L, 0L);
        assertEquals(999L, pause.ends(LoopPause.Kind.LOOP, 1, 999L, 999L, WALL));
        assertEquals(Collections.<String>emptyList(), toxcore.take());
        pause.iterated(1, 1_000L, 1_000L);

        // From the end of the last tox_iterate, on the clock that goes on while the device sleeps.
        assertEquals(1_000L, pause.ends(LoopPause.Kind.LOOP, 1, 2_000L, 1_010L, WALL));
        assertEquals(Collections.singletonList("drop"), toxcore.take());
        pause.iterated(1, 2_000L, 1_010L);
        assertEquals("no forget after it", Collections.<String>emptyList(), toxcore.take());

        // Up to 30 s: the drop alone, nothing recorded, and the log says it only when links went.
        assertEquals(30_000L, pause.ends(LoopPause.Kind.LOOP, 1, 32_000L, 1_020L, WALL));
        assertEquals(Collections.singletonList("drop"), toxcore.take());
        pause.iterated(1, 32_000L, 1_020L);
        assertEquals(Collections.<String>emptyList(), toxcore.take());
        assertEquals(0, meter.pauses(32_000L).size());
        assertEquals(Collections.<String>emptyList(), log);

        toxcore.drops = 2L;
        assertEquals(5_000L, pause.ends(LoopPause.Kind.LOOP, 1, 37_000L, 2_020L, WALL));
        assertEquals(Collections.singletonList("away=5s slept=4s dropped=2"), log);
    }

    @Test
    public void a_pause_ends_once_before_its_tox_iterate()
    {
        final Toxcore toxcore = new Toxcore();
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 0L, 0L);
        assertEquals(5_000L, pause.ends(LoopPause.Kind.LOOP, 1, 5_000L, 5_000L, WALL));
        // Once ended (the return of battery saving ends its own before its pass), a gate finds it ended until a
        // tox_iterate ends.
        assertEquals(-1L, pause.ends(LoopPause.Kind.LOOP, 1, 9_000L, 9_000L, WALL));
        assertEquals(Collections.singletonList("drop"), toxcore.take());
        pause.iterated(1, 9_100L, 9_100L);
        assertEquals(900L, pause.ends(LoopPause.Kind.LOOP, 1, 10_000L, 10_000L, WALL));
    }

    @Test
    public void a_library_without_the_drop_turns_it_off_once_and_the_rest_goes_on()
    {
        final Unlinked unlinked = new Unlinked();
        final LoopPause pause = pause(unlinked);
        pause.iterated(1, 0L, 0L);
        assertEquals(2_000L, pause.ends(LoopPause.Kind.LOOP, 1, 2_000L, 2_000L, WALL));
        assertEquals(Collections.singletonList("drop"), unlinked.take());
        assertEquals(1, log.size());
        assertTrue(log.get(0), log.get(0).startsWith("off: the native library has no drop of quiet links ("));
        pause.iterated(1, 2_000L, 2_000L);

        // Never asked again; a long pause is still recorded, with no drop, and the stalls are forgotten.
        assertEquals(60_000L, pause.ends(LoopPause.Kind.LOOP, 1, 62_000L, 2_000L, WALL));
        assertEquals(Arrays.asList("status", "forget"), unlinked.take());
        pause.iterated(1, 62_000L, 2_000L);
        assertEquals(Collections.singletonList("forget"), unlinked.take());
        final List<PauseMeter.Pause> said = meter.pauses(62_000L);
        assertEquals(1, said.size());
        assertEquals(-1L, said.get(0).dropped);
        assertEquals(Arrays.asList(log.get(0), "kind=loop away=1m00s slept=1m00s status=tcp dropped=-"), log);
    }

    @Test
    public void a_drop_that_fails_otherwise_is_logged_and_stays_on()
    {
        final Toxcore toxcore = new Toxcore();
        toxcore.dropThrows = new IllegalStateException("no");
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 0L, 0L);
        assertEquals(1_000L, pause.ends(LoopPause.Kind.LOOP, 1, 1_000L, 1_000L, WALL));
        assertEquals(Collections.singletonList("drop failed: java.lang.IllegalStateException: no"), log);
        pause.iterated(1, 1_000L, 1_000L);
        toxcore.dropThrows = null;
        toxcore.drops = 1L;
        pause.ends(LoopPause.Kind.LOOP, 1, 2_000L, 2_000L, WALL);
        assertEquals(Arrays.asList("drop", "drop"), toxcore.take());
        assertEquals("away=1s slept=0s dropped=1", log.get(1));
    }

    @Test
    public void without_a_tox_the_drop_says_nothing_went()
    {
        final Toxcore toxcore = new Toxcore();
        toxcore.drops = -1L;
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 0L, 0L);
        pause.ends(LoopPause.Kind.LOOP, 1, 31_000L, 0L, WALL);
        pause.iterated(1, 31_000L, 0L);
        assertEquals(-1L, meter.pauses(31_000L).get(0).dropped);
        assertEquals(Collections.singletonList("kind=loop away=31s slept=31s status=tcp dropped=-"), log);
    }

    // =============================================================================================
    // rules 66 and 67: a pause of more than 30 s
    // =============================================================================================

    @Test
    public void more_than_30_s_is_recorded_and_has_the_stalls_forgotten_before_and_after_its_tox_iterate()
    {
        final Toxcore toxcore = new Toxcore();
        toxcore.drops = 3L;
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 10_000L, 4_000L);
        // 30 s and 1 ms, of which the device was awake 1 s.
        assertEquals(30_001L, pause.ends(LoopPause.Kind.LOOP, 1, 40_001L, 5_000L, WALL));
        // toxcore's status before the drop, which comes through the callbacks; the forget last, before the tox_iterate.
        assertEquals(Arrays.asList("status", "drop", "forget"), toxcore.take());
        pause.iterated(1, 40_050L, 5_049L);
        // And once more after it: toxcore counts the 60 s of a forget from its own time, which tox_iterate moves.
        assertEquals(Collections.singletonList("forget"), toxcore.take());
        pause.ends(LoopPause.Kind.LOOP, 1, 40_100L, 5_099L, WALL);
        pause.iterated(1, 40_100L, 5_099L);
        assertEquals(Collections.<String>emptyList(), toxcore.take());

        final List<PauseMeter.Pause> said = meter.pauses(40_100L);
        assertEquals(1, said.size());
        final PauseMeter.Pause p = said.get(0);
        assertEquals(WALL, p.wallMs);
        assertEquals(false, p.battery);
        assertEquals(30_001L, p.awayMs);
        assertEquals(29_001L, p.sleptMs);
        assertEquals(TCP, p.status);
        assertEquals(3L, p.dropped);
        assertEquals(Collections.singletonList("kind=loop away=30s slept=29s status=tcp dropped=3"), log);
    }

    @Test
    public void the_return_of_battery_saving_ends_its_pause_and_the_gate_finds_it_ended()
    {
        final Toxcore toxcore = new Toxcore();
        toxcore.status = NONE;
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 0L, 0L);
        // The sleep of 5 minutes, the device awake 20 s of it, then the pass of the return, then the gate.
        assertEquals(300_000L, pause.ends(LoopPause.Kind.BATTERY, 1, 300_000L, 20_000L, WALL));
        assertEquals(Arrays.asList("status", "drop", "forget"), toxcore.take());
        assertEquals(-1L, pause.ends(LoopPause.Kind.LOOP, 1, 300_040L, 20_040L, WALL));
        assertEquals(Collections.<String>emptyList(), toxcore.take());
        pause.iterated(1, 300_060L, 20_060L);
        assertEquals(Collections.singletonList("forget"), toxcore.take());

        final PauseMeter.Pause p = meter.pauses(300_060L).get(0);
        assertEquals(true, p.battery);
        assertEquals(280_000L, p.sleptMs);
        assertEquals(NONE, p.status);
        assertEquals(0L, p.dropped);
        assertEquals(Collections.singletonList("kind=battery away=5m00s slept=4m40s status=none dropped=0"), log);
    }

    @Test
    public void a_clock_that_seems_to_go_back_counts_no_sleep()
    {
        final Toxcore toxcore = new Toxcore();
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 0L, 0L);
        // The awake clock moved more than the other: no sleep, never less than none.
        pause.ends(LoopPause.Kind.LOOP, 1, 40_000L, 41_000L, WALL);
        assertEquals(0L, meter.pauses(40_000L).get(0).sleptMs);
    }

    @Test
    public void natives_that_fail_never_keep_the_loop_from_its_tox_iterate()
    {
        final Toxcore toxcore = new Toxcore()
        {
            @Override
            public void forgetRelayStalls()
            {
                calls.add("forget");
                throw new IllegalStateException("forget");
            }

            @Override
            public int selfConnection()
            {
                calls.add("status");
                throw new IllegalStateException("status");
            }
        };
        final LoopPause pause = pause(toxcore);
        pause.iterated(1, 0L, 0L);
        assertEquals(31_000L, pause.ends(LoopPause.Kind.LOOP, 1, 31_000L, 0L, WALL));
        pause.iterated(1, 31_000L, 0L);
        assertEquals(Arrays.asList("status", "drop", "forget", "forget"), toxcore.take());
        assertEquals(-1, meter.pauses(31_000L).get(0).status);
        assertTrue(log.toString(), log.contains("forget failed: java.lang.IllegalStateException: forget"));
        assertTrue(log.toString(), log.contains("status failed: java.lang.IllegalStateException: status"));
        assertTrue(log.toString(), log.contains("kind=loop away=31s slept=31s status=- dropped=0"));
    }
}
