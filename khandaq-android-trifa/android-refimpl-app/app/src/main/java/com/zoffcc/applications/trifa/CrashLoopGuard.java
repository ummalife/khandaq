package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (inbox 9639, 19.12.2026): where an uncaught exception goes, our crash screen (CrashActivity) or the system's
 * handler. The crash screen starts in a new process, and that process makes the Application again: an exception in it,
 * in the making of the Application itself, or one more within a minute of two others would only bring the next crash
 * screen, and the next, with no window of the system's in between and nothing for Play's vitals. Those go to the
 * system instead, which says the app stopped and counts the crash.
 */
final class CrashLoopGuard
{
    /** The times of the last crashes taken to the crash screen, in ms, comma-separated (default preferences). */
    static final String PREF_TIMES = "crash_screen_times";
    /** The window in which crashes count together. */
    static final long WINDOW_MS = 60_000L;
    /** The crash screen at most this many times in the window; the next crash goes to the system. */
    static final int MOST_IN_WINDOW = 2;

    /** True from Application.attachBaseContext to the end of Application.onCreate. */
    static volatile boolean appStarting = false;
    /** True once CrashActivity is being made in this process. */
    static volatile boolean inCrashScreen = false;

    private CrashLoopGuard()
    {
    }

    /**
     * Whether the crash goes to the system's handler: in the making of the Application, in the process of the crash
     * screen, or after {@link #MOST_IN_WINDOW} crash screens within {@link #WINDOW_MS} of {@code now}.
     */
    static boolean toSystem(final boolean starting, final boolean crashScreen, @Nullable final String stored,
                            final long now)
    {
        return starting || crashScreen || recent(stored, now) >= MOST_IN_WINDOW;
    }

    /** How many crash times of {@code stored} fall within the window before {@code now}. */
    static int recent(@Nullable final String stored, final long now)
    {
        int count = 0;
        for (final long time : times(stored))
        {
            if (time <= now && now - time < WINDOW_MS)
            {
                count++;
            }
        }
        return count;
    }

    /** {@code stored} with {@code now} added, the times out of the window dropped, the last few kept. */
    static String record(@Nullable final String stored, final long now)
    {
        final StringBuilder kept = new StringBuilder();
        final long[] all = times(stored);
        for (int i = Math.max(0, all.length - MOST_IN_WINDOW); i < all.length; i++)
        {
            if (all[i] <= now && now - all[i] < WINDOW_MS)
            {
                kept.append(all[i]).append(',');
            }
        }
        return kept.append(now).toString();
    }

    private static long[] times(@Nullable final String stored)
    {
        if (stored == null || stored.isEmpty())
        {
            return new long[0];
        }
        final String[] parts = stored.split(",");
        final long[] out = new long[parts.length];
        int n = 0;
        for (final String part : parts)
        {
            try
            {
                out[n] = Long.parseLong(part.trim());
                n++;
            }
            catch (NumberFormatException ignored)
            {
                // a word that is no time counts as none
            }
        }
        final long[] exact = new long[n];
        System.arraycopy(out, 0, exact, 0, n);
        return exact;
    }
}
