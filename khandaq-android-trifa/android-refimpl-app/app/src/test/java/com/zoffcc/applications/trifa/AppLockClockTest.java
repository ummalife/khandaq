package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (security, 05.12.2026): the app lock's timeout counted by two clocks, elapsedRealtime, which counts deep sleep
 * and cannot be set, and the wall clock; the app locks once either says the timeout passed (AppLockHelper.awayPastTimeout),
 * as iOS and the desktop do. The wall clock alone was read: set back an hour while the app was away, it said the timeout
 * had not passed, and the app opened without the PIN. The return from our own picker is timed by elapsedRealtime too.
 */
public class AppLockClockTest
{
    private static final long MINUTE = 60_000L;
    private static final long TIMEOUT = 5 * MINUTE;
    /** When the app left: elapsedRealtime and the wall clock. */
    private static final long ELAPSED_LEFT = 1_000_000L;
    private static final long WALL_LEFT = 1_800_000_000_000L;

    @Test
    public void a_wall_clock_set_back_does_not_open_the_app_before_its_timeout()
    {
        // An hour away by the clock that cannot be set; the wall clock was put back two hours meanwhile.
        assertTrue(AppLockHelper.awayPastTimeout(ELAPSED_LEFT + 60 * MINUTE, ELAPSED_LEFT, WALL_LEFT - 120 * MINUTE,
                                                 WALL_LEFT, TIMEOUT));
        // A few seconds away and the wall clock put back: still open, and not locked either.
        assertFalse(AppLockHelper.awayPastTimeout(ELAPSED_LEFT + 10_000L, ELAPSED_LEFT, WALL_LEFT - 120 * MINUTE,
                                                  WALL_LEFT, TIMEOUT));
    }

    @Test
    public void either_clock_past_the_timeout_locks_and_neither_before_it()
    {
        assertFalse(AppLockHelper.awayPastTimeout(ELAPSED_LEFT + TIMEOUT - 1, ELAPSED_LEFT, WALL_LEFT + TIMEOUT - 1,
                                                  WALL_LEFT, TIMEOUT));
        assertTrue(AppLockHelper.awayPastTimeout(ELAPSED_LEFT + TIMEOUT, ELAPSED_LEFT, WALL_LEFT, WALL_LEFT, TIMEOUT));
        assertTrue(AppLockHelper.awayPastTimeout(ELAPSED_LEFT, ELAPSED_LEFT, WALL_LEFT + TIMEOUT, WALL_LEFT, TIMEOUT));
        // "Immediately": a timeout of 0 locks at once.
        assertTrue(AppLockHelper.awayPastTimeout(ELAPSED_LEFT, ELAPSED_LEFT, WALL_LEFT, WALL_LEFT, 0L));
    }

    @Test
    public void the_return_from_our_picker_is_timed_by_the_clock_that_cannot_be_set()
    {
        assertTrue(AppLockHelper.withinPickerWindow(ELAPSED_LEFT + 30_000L, ELAPSED_LEFT));
        assertFalse(AppLockHelper.withinPickerWindow(ELAPSED_LEFT + 60_000L, ELAPSED_LEFT));
        assertFalse("a time before the picker", AppLockHelper.withinPickerWindow(ELAPSED_LEFT - 1L, ELAPSED_LEFT));
    }

    @Test
    public void the_lock_reads_both_clocks_where_it_decides() throws IOException
    {
        final String helper = bare(new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/AppLockHelper.java")), StandardCharsets.UTF_8));
        // When the app left, by both clocks; the picker by the one that cannot be set.
        assertTrue(helper.contains(bare("backgrounded_at_ms = System.currentTimeMillis();"
                                        + " backgrounded_at_elapsed_ms = SystemClock.elapsedRealtime();")));
        assertTrue(helper.contains(bare("suppress_next_lock_ts = SystemClock.elapsedRealtime();")));
        assertTrue(helper.contains(bare("if (withinPickerWindow(SystemClock.elapsedRealtime(), suppress_next_lock_ts))")));
        // The three places that decide: the screen that starts, a link that waits for the PIN (isLockDue), and the
        // return that the pages of the lock count (longLeaves).
        assertEquals(3, count(helper, bare("awayPastTimeout(SystemClock.elapsedRealtime(), backgrounded_at_elapsed_ms,")));
        // No time is told apart by the wall clock alone any more.
        assertFalse(helper.contains(bare("System.currentTimeMillis() - backgrounded_at_ms")));
        assertFalse(helper.contains(bare("System.currentTimeMillis() - suppress_next_lock_ts")));
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }
}
