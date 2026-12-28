package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the ladder of a call's video. The rate toxav reports picks
 * the short side of what is sent, 1080, 720 or 480, never above the camera's: below 1500 kbit/s 720, below 600 480.
 * Down is at once; up is one rung at a time, only after the rate stayed at the rung's threshold and a fifth more for
 * ten seconds, counted again after every step. A mean of more than 40 ms over the last 30 encodes takes one rung down
 * for the rest of the call. The numbers are the same on every client.
 */
public class CallVideoLadderTest
{
    private static final int FULL_HD = 1080;

    @Test
    public void the_rate_alone_gives_the_rung()
    {
        assertEquals(480, CallVideoLadder.rungFor(0));
        assertEquals(480, CallVideoLadder.rungFor(599));
        assertEquals(720, CallVideoLadder.rungFor(600));
        assertEquals(720, CallVideoLadder.rungFor(1499));
        assertEquals(1080, CallVideoLadder.rungFor(1500));
        assertEquals(1080, CallVideoLadder.rungFor(4000));
        // A step up waits for the threshold and a fifth more.
        assertEquals(1800, CallVideoLadder.upKbps(1080));
        assertEquals(720, CallVideoLadder.upKbps(720));
    }

    @Test
    public void the_first_frame_takes_the_rung_of_the_rate_at_once()
    {
        assertEquals(720, new CallVideoLadder().shortSide(FULL_HD, 600, 0));
        assertEquals(1080, new CallVideoLadder().shortSide(FULL_HD, 2000, 0));
        assertEquals(480, new CallVideoLadder().shortSide(FULL_HD, 300, 0));
    }

    @Test
    public void down_is_at_once_and_may_take_two_rungs()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(1080, ladder.shortSide(FULL_HD, 2000, 0));
        assertEquals(720, ladder.shortSide(FULL_HD, 1499, 1));
        final CallVideoLadder other = new CallVideoLadder();
        assertEquals(1080, other.shortSide(FULL_HD, 2000, 0));
        assertEquals(480, other.shortSide(FULL_HD, 599, 1));
    }

    @Test
    public void up_waits_ten_seconds_at_the_threshold_and_its_margin()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(720, ladder.shortSide(FULL_HD, 600, 0));
        for (long t = 1; t < 10_001; t += 100)
        {
            assertEquals("at " + t + " ms", 720, ladder.shortSide(FULL_HD, 1800, t));
        }
        // The rate came to 1800 at 1 ms: ten seconds later, not before.
        assertEquals(720, ladder.shortSide(FULL_HD, 1800, 10_000));
        assertEquals(1080, ladder.shortSide(FULL_HD, 1800, 10_001));
    }

    @Test
    public void a_rate_over_the_threshold_but_under_its_margin_never_climbs()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(720, ladder.shortSide(FULL_HD, 600, 0));
        for (long t = 1; t <= 60_000; t += 100)
        {
            assertEquals("at " + t + " ms", 720, ladder.shortSide(FULL_HD, 1799, t));
        }
        final CallVideoLadder low = new CallVideoLadder();
        assertEquals(480, low.shortSide(FULL_HD, 500, 0));
        for (long t = 1; t <= 60_000; t += 100)
        {
            assertEquals("at " + t + " ms", 480, low.shortSide(FULL_HD, 719, t));
        }
    }

    @Test
    public void a_dip_under_the_margin_starts_the_ten_seconds_again()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(720, ladder.shortSide(FULL_HD, 600, 0));
        assertEquals(720, ladder.shortSide(FULL_HD, 1800, 1));
        assertEquals(720, ladder.shortSide(FULL_HD, 1800, 6_000));
        assertEquals(720, ladder.shortSide(FULL_HD, 1700, 6_050));
        assertEquals(720, ladder.shortSide(FULL_HD, 1800, 6_100));
        assertEquals(720, ladder.shortSide(FULL_HD, 1800, 12_000));
        assertEquals(720, ladder.shortSide(FULL_HD, 1800, 16_099));
        assertEquals(1080, ladder.shortSide(FULL_HD, 1800, 16_100));
    }

    @Test
    public void up_is_one_rung_at_a_time_and_each_step_starts_the_ten_seconds_again()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(480, ladder.shortSide(FULL_HD, 500, 0));
        assertEquals(480, ladder.shortSide(FULL_HD, 3000, 1));
        assertEquals(720, ladder.shortSide(FULL_HD, 3000, 10_001));
        // The rate stayed over 1800 all along: 1080 still waits ten seconds from the step.
        assertEquals(720, ladder.shortSide(FULL_HD, 3000, 10_002));
        assertEquals(720, ladder.shortSide(FULL_HD, 3000, 20_001));
        assertEquals(1080, ladder.shortSide(FULL_HD, 3000, 20_002));
    }

    @Test
    public void a_step_down_starts_the_ten_seconds_again()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(1080, ladder.shortSide(FULL_HD, 2000, 0));
        assertEquals(720, ladder.shortSide(FULL_HD, 1400, 1));
        assertEquals(720, ladder.shortSide(FULL_HD, 1900, 2));
        assertEquals(720, ladder.shortSide(FULL_HD, 1900, 10_001));
        assertEquals(1080, ladder.shortSide(FULL_HD, 1900, 10_002));
    }

    @Test
    public void the_camera_is_the_top()
    {
        final CallVideoLadder hd = new CallVideoLadder();
        for (long t = 0; t <= 60_000; t += 100)
        {
            assertEquals(720, hd.shortSide(720, 5000, t));
        }
        final CallVideoLadder small = new CallVideoLadder();
        for (long t = 0; t <= 60_000; t += 100)
        {
            assertEquals(480, small.shortSide(480, 5000, t));
            assertEquals(480, small.shortSide(480, 100, t));
        }
        assertEquals(360, new CallVideoLadder().shortSide(360, 100, 0));
        // A smaller camera (the other one) is its own top at once.
        final CallVideoLadder turned = new CallVideoLadder();
        assertEquals(1080, turned.shortSide(FULL_HD, 2000, 0));
        assertEquals(720, turned.shortSide(720, 2000, 1));
    }

    @Test
    public void a_camera_of_fewer_lines_than_the_ladder_gives_way_to_a_larger_one_at_once()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(360, ladder.shortSide(360, 3000, 0));
        assertEquals(360, ladder.shortSide(360, 3000, 20_000));
        // The other camera has 1080 lines: the rung of the rate at once, as for a first frame.
        assertEquals(1080, ladder.shortSide(FULL_HD, 3000, 20_001));
    }

    @Test
    public void slow_encodes_take_one_rung_down_for_the_rest_of_the_call()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(1080, ladder.shortSide(FULL_HD, 3000, 0));
        for (int i = 0; i < CallVideoLadder.ENCODES_MEASURED - 1; i++)
        {
            ladder.encoded(50);
        }
        assertEquals("29 encodes say nothing yet", 1080, ladder.shortSide(FULL_HD, 3000, 1));
        ladder.encoded(50);
        assertEquals(720, ladder.shortSide(FULL_HD, 3000, 2));
        for (long t = 3; t <= 120_000; t += 100)
        {
            assertEquals("at " + t + " ms", 720, ladder.shortSide(FULL_HD, 3000, t));
        }
        // The 30 after the step are measured again: still slow, one rung more.
        for (int i = 0; i < CallVideoLadder.ENCODES_MEASURED; i++)
        {
            ladder.encoded(45);
        }
        assertEquals(480, ladder.shortSide(FULL_HD, 3000, 120_001));
        // A new call starts afresh.
        ladder.reset();
        assertEquals(1080, ladder.shortSide(FULL_HD, 3000, 0));
    }

    @Test
    public void a_mean_of_40_ms_is_not_slow()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(1080, ladder.shortSide(FULL_HD, 3000, 0));
        for (int i = 0; i < 3 * CallVideoLadder.ENCODES_MEASURED; i++)
        {
            ladder.encoded(i % 2 == 0 ? 30 : 50);
        }
        assertEquals(1080, ladder.shortSide(FULL_HD, 3000, 1));
        ladder.encoded(80);
        assertEquals("the last 30: a mean over 40", 720, ladder.shortSide(FULL_HD, 3000, 2));
    }

    @Test
    public void the_encodes_of_another_rung_do_not_count()
    {
        final CallVideoLadder ladder = new CallVideoLadder();
        assertEquals(1080, ladder.shortSide(FULL_HD, 3000, 0));
        for (int i = 0; i < 20; i++)
        {
            ladder.encoded(60);
        }
        assertEquals(720, ladder.shortSide(FULL_HD, 1000, 1));
        for (int i = 0; i < 10; i++)
        {
            ladder.encoded(60);
        }
        assertEquals(720, ladder.shortSide(FULL_HD, 1000, 2));
        assertEquals("the rate takes it up again: nothing capped it", 1080, climb(ladder, 3, 3000));
    }

    /** The rung after the rate {@code kbps} held from {@code from} for ten seconds and a millisecond. */
    private static int climb(final CallVideoLadder ladder, final long from, final long kbps)
    {
        ladder.shortSide(FULL_HD, kbps, from);
        return ladder.shortSide(FULL_HD, kbps, from + CallVideoLadder.UP_HOLD_MS + 1);
    }

    @Test
    public void the_rungs_keep_the_proportions_on_sides_of_16()
    {
        assertArrayEquals(new int[]{1280, 720}, CallVideoLadder.size(1920, 1080, 720));
        assertArrayEquals(new int[]{848, 480}, CallVideoLadder.size(1920, 1080, 480));
        assertArrayEquals(new int[]{480, 848}, CallVideoLadder.size(1080, 1920, 480));
        assertArrayEquals(new int[]{720, 1280}, CallVideoLadder.size(1080, 1920, 720));
        assertArrayEquals(new int[]{848, 480}, CallVideoLadder.size(1280, 720, 480));
        assertArrayEquals(new int[]{1280, 720}, CallVideoLadder.size(1280, 720, 720));
        assertArrayEquals(new int[]{1920, 1080}, CallVideoLadder.size(1920, 1080, 1080));
        assertArrayEquals(new int[]{640, 480}, CallVideoLadder.size(640, 480, 480));
        assertEquals(10_000L, CallVideoLadder.UP_HOLD_MS);
        assertEquals(40, CallVideoLadder.SLOW_ENCODE_MS);
        assertEquals(30, CallVideoLadder.ENCODES_MEASURED);
    }
}
