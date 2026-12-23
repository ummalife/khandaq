package com.zoffcc.applications.trifa;

import java.util.function.LongSupplier;

/**
 * KHANDAQ (task 48): when an old list (FriendListFragment, the chats or the contacts) reads itself again for a change:
 * at once when it has not read for {@link #WINDOW_MS}, else once at the end of the window, however many changes come
 * within it. Before, each change within the window started a thread of its own, which slept to the end of the window
 * and asked again; of the threads that woke together one read and each other started a thread again, so they never
 * merged: a message a second added a thread about every two seconds, the sync of 500 rows of a group's history started
 * 499 at once, and a thread that could not be started any more ended the app.
 */
final class ListReloadWindow
{
    /** Runs {@code run} after {@code delayMs} on the main thread; false when it cannot (no handler yet). */
    interface Later
    {
        boolean postDelayed(Runnable run, long delayMs);
    }

    /** The least time between two reads of a list. */
    static final long WINDOW_MS = TRIFAGlobals.INTERVAL_ADD_ALL_FRIENDS_CLEAR_MS;
    /** The read that waits comes this long after the end of the window, as before, so that it is due then. */
    static final long PAST_THE_END_MS = 2L;
    private static final long NEVER = Long.MIN_VALUE;

    private final LongSupplier clock;
    private final Later later;
    private final Runnable due;
    /** When the list last read itself, on {@link #clock}; NEVER before its first read. Guarded by this. */
    private long readAt = NEVER;
    /** A read waits for the end of the window. Guarded by this. */
    private boolean waiting = false;

    /**
     * @param clock milliseconds that never go back (SystemClock.elapsedRealtime)
     * @param later what posts the read that waits
     * @param due what the read that waits runs when it comes: the list asks again ({@link #ask}) and reads then
     */
    ListReloadWindow(final LongSupplier clock, final Later later, final Runnable due)
    {
        this.clock = clock;
        this.later = later;
        this.due = due;
    }

    /**
     * A change of the list. True: the caller reads the list now. False: a read waits for the end of the window,
     * posted by this call or by one before it.
     */
    synchronized boolean ask()
    {
        final long now = clock.getAsLong();
        if ((readAt == NEVER) || (now - readAt >= WINDOW_MS) || (now < readAt))
        {
            readAt = now;
            return true;
        }
        if (!waiting)
        {
            waiting = later.postDelayed(this::come, WINDOW_MS - (now - readAt) + PAST_THE_END_MS);
        }
        return false;
    }

    /** The next change reads at once: the list came to the front, or a read of it was forced. */
    synchronized void reset()
    {
        readAt = NEVER;
    }

    private void come()
    {
        synchronized (this)
        {
            waiting = false;
        }
        due.run();
    }
}
