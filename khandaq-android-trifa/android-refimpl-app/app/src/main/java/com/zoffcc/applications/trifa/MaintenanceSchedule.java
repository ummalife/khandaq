package com.zoffcc.applications.trifa;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * KHANDAQ (power, task 10, P2): when a periodic pass of the tox thread runs: at most once per interval, and on the
 * next tick after something asked for it. maintain_all_groups ran on every tox_iterate (every 20 ms with a public
 * group), although every step inside it keeps its own interval of 8 to 60 seconds.
 *
 * <p>{@link #due} is for the thread that runs the pass; {@link #request} is safe from any thread. A request that
 * comes while a pass runs is not lost: the pass after it runs on the next tick.
 */
final class MaintenanceSchedule
{
    private final long intervalMs;
    private final AtomicBoolean requested = new AtomicBoolean(true);
    private long lastRunMs = 0L;

    MaintenanceSchedule(final long intervalMs)
    {
        this.intervalMs = intervalMs;
    }

    /** Something changed that the pass looks at: it runs on the next tick, whatever the interval. */
    void request()
    {
        requested.set(true);
    }

    /**
     * Whether the pass runs now. True stamps the run.
     *
     * @param nowMs a monotonic clock (SystemClock.elapsedRealtime); a clock that went back runs the pass
     */
    boolean due(final long nowMs)
    {
        final boolean asked = requested.getAndSet(false);
        if (asked || (nowMs - lastRunMs >= intervalMs) || (nowMs < lastRunMs))
        {
            lastRunMs = nowMs;
            return true;
        }
        return false;
    }
}
