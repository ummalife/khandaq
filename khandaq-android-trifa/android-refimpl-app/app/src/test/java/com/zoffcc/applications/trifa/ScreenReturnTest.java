package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rules 67 and 69): which pause of the tox loop is a return to the screen, in
 * every build. A pause of more than 30 s that ends with the screen on is checked right before the tox_iterate that ends
 * it; one that ends with the screen off is checked once the screen comes on, if it does within 10 s of its end, as
 * Android may run the loop before it tells the app that the screen came on. A pause the screen stays off through, and
 * one of a session before, check nothing; each pause is checked once at most.
 */
public class ScreenReturnTest
{
    private static final ScreenReturn.Check NONE = ScreenReturn.Check.NONE;
    private static final ScreenReturn.Check AT_THE_END = ScreenReturn.Check.AT_THE_END;
    private static final ScreenReturn.Check AFTER_THE_END = ScreenReturn.Check.AFTER_THE_END;

    /** The screen as the pacer of the loop last heard it. */
    private final boolean[] screen = {true};
    private final ScreenReturn back = new ScreenReturn(() -> screen[0]);

    @Test
    public void a_pause_of_more_than_30_s_that_ends_with_the_screen_on_is_checked_right_before_its_tox_iterate()
    {
        // The first tox_iterate of a session ends no pause.
        assertEquals(NONE, back.before(-1L, 1L, 0L));
        assertEquals(NONE, back.before(5L, 1L, 5L));
        // 30 s is not more than 30 s, as for the record of a pause and the forget of the relays' stalls.
        assertEquals(NONE, back.before(LoopPause.CHECK_AFTER_MS, 1L, 30_005L));
        assertEquals(AT_THE_END, back.before(LoopPause.CHECK_AFTER_MS + 1L, 1L, 60_006L));
        // Once: the turns of the loop after it are no return.
        assertEquals(NONE, back.before(5L, 1L, 60_011L));
        assertEquals(NONE, back.before(250L, 1L, 60_261L));
        // The next pause of more than 30 s is a return of its own.
        assertEquals(AT_THE_END, back.before(3_600_000L, 1L, 3_660_261L));
        assertEquals(NONE, back.before(5L, 1L, 3_660_266L));
    }

    @Test
    public void a_pause_that_ends_with_the_screen_off_is_checked_once_the_screen_comes_on_within_10_s_of_its_end()
    {
        screen[0] = false;
        assertEquals(NONE, back.before(600_000L, 1L, 1_000_000L));
        // The loop turns with the screen off, as last heard.
        assertEquals(NONE, back.before(250L, 1L, 1_000_250L));
        assertEquals(NONE, back.before(250L, 1L, 1_009_000L));
        // Android says the screen came on: the next tox_iterate checks, its sockets read by the turns since.
        screen[0] = true;
        assertEquals(10_000L, ScreenReturn.SCREEN_FOLLOWS_MS);
        assertEquals(AFTER_THE_END, back.before(5L, 1L, 1_010_000L));
        // Once.
        assertEquals(NONE, back.before(5L, 1L, 1_010_005L));
        assertEquals(NONE, back.before(5L, 1L, 1_010_010L));
        // A pause of a few seconds the device slept since, not more than 30 s, keeps the wait for the one before.
        screen[0] = false;
        assertEquals(NONE, back.before(120_000L, 1L, 2_000_000L));
        assertEquals(NONE, back.before(4_000L, 1L, 2_004_000L));
        screen[0] = true;
        assertEquals(AFTER_THE_END, back.before(5L, 1L, 2_004_005L));
        assertEquals(NONE, back.before(5L, 1L, 2_004_010L));
    }

    @Test
    public void the_screen_that_comes_on_more_than_10_s_after_the_end_of_the_pause_checks_nothing()
    {
        screen[0] = false;
        assertEquals(NONE, back.before(600_000L, 1L, 1_000_000L));
        screen[0] = true;
        assertEquals(AFTER_THE_END, back.before(5L, 1L, 1_009_999L));
        screen[0] = false;
        assertEquals(NONE, back.before(600_000L, 1L, 2_000_000L));
        screen[0] = true;
        assertEquals(NONE, back.before(5L, 1L, 2_010_001L));
        assertEquals(NONE, back.before(5L, 1L, 2_010_006L));
        // The same with turns of the loop in between, the screen still off then.
        screen[0] = false;
        assertEquals(NONE, back.before(600_000L, 1L, 3_000_000L));
        assertEquals(NONE, back.before(5L, 1L, 3_009_999L));
        screen[0] = true;
        assertEquals(NONE, back.before(250L, 1L, 3_010_249L));
        assertEquals(NONE, back.before(5L, 1L, 3_010_254L));
    }

    @Test
    public void a_pause_the_screen_stays_off_through_checks_nothing_and_the_last_pause_is_the_one_waited_for()
    {
        screen[0] = false;
        assertEquals(NONE, back.before(600_000L, 1L, 1_000_000L));
        for (long now = 1_000_250L; now <= 1_012_000L; now += 250L)
        {
            assertEquals(NONE, back.before(250L, 1L, now));
        }
        screen[0] = true;
        assertEquals(NONE, back.before(250L, 1L, 1_012_250L));
        // The device slept again with the screen off: the screen is waited for from the end of that pause.
        screen[0] = false;
        assertEquals(NONE, back.before(300_000L, 1L, 2_000_000L));
        assertEquals(NONE, back.before(300_000L, 1L, 2_300_000L));
        screen[0] = true;
        assertEquals(AFTER_THE_END, back.before(5L, 1L, 2_309_000L));
        assertEquals(NONE, back.before(5L, 1L, 2_309_005L));
    }

    @Test
    public void a_pause_of_a_session_before_is_no_return_in_the_next()
    {
        screen[0] = false;
        assertEquals(NONE, back.before(600_000L, 1L, 1_000_000L));
        // Tox started again: its first tox_iterate ends no pause, and the screen comes on.
        screen[0] = true;
        assertEquals(NONE, back.before(-1L, 2L, 1_002_000L));
        assertEquals(NONE, back.before(5L, 2L, 1_002_005L));
        // Its own pauses are returns as before.
        screen[0] = false;
        assertEquals(NONE, back.before(600_000L, 2L, 2_000_000L));
        screen[0] = true;
        assertEquals(AFTER_THE_END, back.before(5L, 2L, 2_000_005L));
        assertEquals(AT_THE_END, back.before(600_000L, 2L, 2_600_005L));
    }
}
