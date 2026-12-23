package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): when the Tox profile is saved (ToxSaveWindow), on a clock of the test's own. A save asked for soon
 * is due 3 s after the first ask that waits, whatever comes after it; it is taken once; any save that is written takes
 * what waits.
 */
public class ToxSaveWindowTest
{
    private long now = 1_000_000L;
    private final ToxSaveWindow window = new ToxSaveWindow(() -> now);

    @Test
    public void a_save_asked_for_soon_is_due_three_seconds_after_the_first_ask_and_later_asks_go_into_it()
    {
        assertEquals(3000L, ToxSaveWindow.WINDOW_MS);
        final long first = now;
        window.soon();
        now = first + 1000L;
        window.soon();
        now = first + 2999L;
        window.soon();
        assertFalse("not before its window", window.takeIfDue());
        now = first + 3000L;
        assertTrue(window.takeIfDue());
        assertFalse("taken once", window.takeIfDue());
        now = first + 60_000L;
        assertFalse("and nothing waits after it", window.takeIfDue());
        assertFalse(window.takeWaiting());
    }

    @Test
    public void nothing_asked_nothing_is_due()
    {
        assertFalse(window.takeIfDue());
        now += 3_600_000L;
        assertFalse(window.takeIfDue());
        assertFalse(window.takeWaiting());
    }

    @Test
    public void a_save_written_in_the_window_takes_what_waits()
    {
        window.soon();
        now += 1000L;
        window.taken();
        now += 2000L;
        assertFalse(window.takeIfDue());
        now += 60_000L;
        assertFalse(window.takeIfDue());
        assertFalse(window.takeWaiting());
    }

    @Test
    public void an_ask_after_a_save_was_taken_opens_a_window_of_its_own()
    {
        final long first = now;
        window.soon();
        now = first + 3000L;
        assertTrue(window.takeIfDue());
        // Asked while that save is written: it may not be in it.
        now = first + 3100L;
        window.soon();
        now = first + 6099L;
        assertFalse(window.takeIfDue());
        now = first + 6100L;
        assertTrue(window.takeIfDue());
    }

    @Test
    public void what_waits_is_taken_once_before_its_window_ends_and_not_again_after_it()
    {
        // The end of the tox thread's loop, or the long sleep to save the battery.
        final long first = now;
        window.soon();
        now = first + 10L;
        assertTrue(window.takeWaiting());
        assertFalse(window.takeWaiting());
        now = first + 3000L;
        assertFalse("no second save of what was written", window.takeIfDue());
        now = first + 600_000L;
        assertFalse(window.takeIfDue());
    }

    @Test
    public void a_save_asked_for_with_no_tox_thread_waits_for_the_save_of_the_next_start()
    {
        // Nothing takes it while no tox thread runs; the save of the next start, before its first tox_iterate, does.
        window.soon();
        now += 3_600_000L;
        window.taken();
        assertFalse("the start's save held it: no second save at the first pass", window.takeIfDue());
        assertFalse(window.takeWaiting());
    }
}
