package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (power, task 10, P4): how long after a public group's DHT nudge the next one may bootstrap again.
 *
 * <p>A public group alone (or with its mesh broken) asked for a bootstrap pass every 20 s for as long as it stayed so,
 * in the background too: a dead public group cost a burst to the bootstrap nodes three times a minute for hours.
 * While someone looks (the group's chat is open, or a join is still discovering members) it stays 20 s; otherwise each
 * nudge doubles the wait, 20 s, 40 s, 80 s and so on up to 10 minutes. Coming back to the app, another network, or
 * a group finding its members again start over at 20 s. Every wait has the ±30 % jitter of docs/NETWORK.md rule 4.
 */
final class NudgeBackoff
{
    static final long BASE_MS = 20_000L;
    static final long MAX_MS = 10L * 60_000L;

    private int step = 0;

    /**
     * The wait after a nudge that bootstrapped, before the next may.
     *
     * @param fast someone looks: the base wait, and the next quiet one starts over from it
     * @param unit a uniform random number in [0, 1] for the jitter
     */
    synchronized long afterNudge(final boolean fast, final double unit)
    {
        final long base;
        if (fast)
        {
            step = 0;
            base = BASE_MS;
        }
        else
        {
            base = Math.min(MAX_MS, BASE_MS << Math.min(step, 5));
            step = Math.min(step + 1, 5);
        }
        return BootstrapPlanner.jitter(base, unit);
    }

    /** The next wait is the base one again. */
    synchronized void reset()
    {
        step = 0;
    }
}
