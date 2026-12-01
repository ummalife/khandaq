package com.zoffcc.applications.trifa;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * KHANDAQ (power, task 10, P1): whether a group needs the 20 ms tox_iterate.
 *
 * <p>needs_fast_group_iterate was true for any active public group, connected and full or not, and for any private
 * group with a member: with Khandaq Community joined, the loop ran at 20 ms for the life of the process. Now only a
 * group with trouble asks for it: connecting, a public group alone (still finding its members), or a mesh that lost
 * peers. And only in the first {@link #WINDOW_MS} after it came into that state: a dead public group that stays
 * alone or connecting for hours does not hold the loop at 20 ms for hours. A change of its state starts the window
 * again.
 *
 * <p>maintain_all_groups tells it each group of a pass ({@link #startPass}, {@link #observe}, {@link #endPass}), once
 * a second; the loop asks {@link #needsFast} on every tick.
 */
final class FastGroupIterate
{
    static final long WINDOW_MS = 60_000L;

    private static final class Seen
    {
        final int state;
        final long sinceMs;
        boolean inPass;

        Seen(final int state, final long sinceMs)
        {
            this.state = state;
            this.sinceMs = sinceMs;
        }
    }

    private final Map<String, Seen> seen = new HashMap<>();
    private long passFastUntilMs = 0L;
    private long fastUntilMs = 0L;

    synchronized void startPass()
    {
        passFastUntilMs = 0L;
        for (final Seen s : seen.values())
        {
            s.inPass = false;
        }
    }

    /**
     * One group in this pass.
     *
     * @param nowMs a monotonic clock
     */
    synchronized void observe(final String groupId, final boolean connected, final long peerCount,
                              final boolean isPublic, final boolean meshDegraded, final long nowMs)
    {
        final boolean alone = peerCount <= 1L;
        final boolean trouble = !connected || meshDegraded || (isPublic && alone);
        final int state = (connected ? 1 : 0) | (alone ? 2 : 0) | (meshDegraded ? 4 : 0) | (isPublic ? 8 : 0);
        Seen s = seen.get(groupId);
        if ((s == null) || (s.state != state))
        {
            s = new Seen(state, nowMs);
            seen.put(groupId, s);
        }
        s.inPass = true;
        if (trouble)
        {
            passFastUntilMs = Math.max(passFastUntilMs, s.sinceMs + WINDOW_MS);
        }
    }

    /** The pass is over: groups not in it are gone (left, deleted). */
    synchronized void endPass()
    {
        final Iterator<Seen> it = seen.values().iterator();
        while (it.hasNext())
        {
            if (!it.next().inPass)
            {
                it.remove();
            }
        }
        fastUntilMs = passFastUntilMs;
    }

    synchronized boolean needsFast(final long nowMs)
    {
        return nowMs < fastUntilMs;
    }
}
