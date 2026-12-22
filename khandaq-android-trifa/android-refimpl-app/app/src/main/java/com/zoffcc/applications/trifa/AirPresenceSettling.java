package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (PRS-03, the owner's task 36, docs/DESIGN-online-badge.md section 4): the first seconds after our own node
 * came online, while toxcore reports one contact after another. The chat list keeps showing our node as it was until
 * the reports settle, {@link #QUIET_MS} without one and {@link #LONGEST_MS} after it came online at the most, so that
 * the dots of that moment come together, not one by one. Our node going off again shows at once. As iOS's
 * AirPresenceSettling (AirListDataSource.swift); the times are SystemClock.elapsedRealtime. Reports come on toxcore's
 * thread and the list is built on its worker, so the end is kept under a lock.
 */
final class AirPresenceSettling
{
    /** A contact's report keeps the list waiting this long for the next one. */
    static final long QUIET_MS = 1_500L;
    /** And never longer than this after our node came online. */
    static final long LONGEST_MS = 6_000L;

    /** Our own node as the list showed it before it came online. */
    final AirModel.NetworkState shown;
    /** When the list heard our node come online. */
    final long began;
    private long ends;

    AirPresenceSettling(final AirModel.NetworkState shown, final long now)
    {
        this.shown = shown;
        this.began = now;
        this.ends = now + QUIET_MS;
    }

    /** A contact's presence was reported at {@code now}: the list waits for quiet again, never past the longest. */
    synchronized void presenceChanged(final long now)
    {
        ends = Math.min(Math.max(ends, now + QUIET_MS), began + LONGEST_MS);
    }

    synchronized long ends()
    {
        return ends;
    }

    synchronized boolean holds(final long now)
    {
        return now < ends;
    }

    /** Our own node as the list shows it at {@code now}: as it was while this holds and our node stays online. */
    AirModel.NetworkState ownNode(final AirModel.NetworkState actual, final long now)
    {
        return holds(now) && actual.isOnline() ? shown : actual;
    }

    /**
     * What the chat list shows of our own node from one build to the next (AirRepository): a hold begins when a build
     * finds it online where the one before, on the screen, did not; our node going off ends it, and so does the
     * screen coming back, which shows our node as it is. Builds run on one thread; a contact's report may come on any.
     */
    static final class Tracker
    {
        /** Our own node as the last build read it; null before the first build since the screen came. */
        private AirModel.NetworkState heard = null;
        private volatile AirPresenceSettling hold = null;

        /** The screen came (back): no hold, and the next build is the first. */
        void forget()
        {
            heard = null;
            hold = null;
        }

        /**
         * Our own node as the list shows it at {@code now}, read as {@code actual}; {@code shownBefore}: the list
         * the last build made is on the screen.
         */
        AirModel.NetworkState ownNode(final AirModel.NetworkState actual, final boolean shownBefore, final long now)
        {
            final AirModel.NetworkState before = heard;
            heard = actual;
            if (!actual.isOnline())
            {
                hold = null;
                return actual;
            }
            if (before != null && !before.isOnline() && shownBefore)
            {
                hold = new AirPresenceSettling(before, now);
            }
            final AirPresenceSettling current = hold;
            if (current == null)
            {
                return actual;
            }
            if (!current.holds(now))
            {
                hold = null;
                return actual;
            }
            return current.ownNode(actual, now);
        }

        /** A contact's presence was reported at {@code now}: a hold waits for the others. Any thread. */
        void presenceChanged(final long now)
        {
            final AirPresenceSettling current = hold;
            if (current != null)
            {
                current.presenceChanged(now);
            }
        }

        /** When the hold ends, for the build that shows our node as it is then; -1 without one. */
        long ends()
        {
            final AirPresenceSettling current = hold;
            return current == null ? -1L : current.ends();
        }
    }
}
