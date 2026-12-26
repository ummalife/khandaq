package com.zoffcc.applications.trifa;

import java.util.function.Consumer;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rules 66, 67 and 70): the pauses of the tox loop, from the end of one
 * tox_iterate to the start of the next, on the clock that goes on while the device sleeps.
 * <p>
 * The service holds no wake lock while it is idle, so the loop stands while the device sleeps, and the battery saving
 * of the debug builds sleeps 5 to 120 minutes with no tox_iterate. After a pause of DROP_AFTER_MS or more, toxcore
 * drops the links of the friends that no alive packet of ours went to for its timeout, right before the tox_iterate
 * (rule 70); a library without that drop turns it off at its first call. After more than CHECK_AFTER_MS the pause is
 * recorded (PauseMeter, rule 66), and toxcore forgets the stalls of the relays and pings the connected ones right
 * before the tox_iterate and again right after it, as toxcore counts the time of a forget from its own clock, which
 * the tox_iterate moves (rules 67 and 19).
 * <p>
 * The first tox_iterate of a session ends no pause. The return of battery saving ends its pause itself, before the
 * friends and our node are read from toxcore again, and the gate of the tox_iterate after it then finds it ended. Only
 * the tox thread calls it; nothing it does keeps the loop from its tox_iterate.
 */
final class LoopPause
{
    /** toxcore's calls; each may throw, which is logged. */
    interface Natives
    {
        /**
         * tox_khandaq_drop_quiet_friend_links: how many links went, -1 without a tox; UnsatisfiedLinkError from a
         * library without it.
         */
        long dropQuietFriendLinks();

        /** The forget of the relays' stalls, with a ping of each connected one at the next tox_iterate (rule 19). */
        void forgetRelayStalls();

        /** toxcore's status of our node: TOX_CONNECTION, 0 none, 1 TCP, 2 UDP. */
        int selfConnection();
    }

    enum Kind
    {
        /** The loop stood: the device slept, or the tox thread was held up. */
        LOOP,
        /** The sleep of battery saving. */
        BATTERY
    }

    /** Rule 70: a pause this long or longer has toxcore drop the quiet links. */
    static final long DROP_AFTER_MS = 1_000L;
    /** Rules 66 and 67: a pause longer than this is recorded and has the stalls of the relays forgotten. */
    static final long CHECK_AFTER_MS = 30_000L;

    private final Natives natives;
    private final PauseMeter meter;
    private final Consumer<String> log;

    /** The session of the last tox_iterate that ended; none before the first. */
    private long session = -1L;
    private long iteratedMs;
    private long iteratedUptimeMs;
    /** A pause ended since the last tox_iterate ended. */
    private boolean ended;
    /** The forget to make once more right after the next tox_iterate. */
    private boolean forgetAgain;
    /** Off once the library turned out to have no drop. */
    private boolean dropOn = true;

    LoopPause(final Natives natives, final PauseMeter meter, final Consumer<String> log)
    {
        this.natives = natives;
        this.meter = meter;
        this.log = log;
    }

    /**
     * Right before a tox_iterate of the session {@code session}, or at the return of battery saving: the pause that
     * ends now, if one does. The clocks are SystemClock.elapsedRealtime (nowMs), SystemClock.uptimeMillis (uptimeMs),
     * which stops while the device sleeps, and the wall clock (wallMs) for Copy diagnostics.
     *
     * @return how long the pause was, in ms; -1 for none: the first tox_iterate of a session, or a pause that ended
     * since the last tox_iterate
     */
    long ends(final Kind kind, final long session, final long nowMs, final long uptimeMs, final long wallMs)
    {
        if (session != this.session || ended)
        {
            return -1L;
        }
        ended = true;
        final long pausedMs = nowMs - iteratedMs;
        if (pausedMs < DROP_AFTER_MS)
        {
            return pausedMs;
        }
        final long sleptMs = Math.max(0L, pausedMs - Math.max(0L, uptimeMs - iteratedUptimeMs));
        final boolean recorded = pausedMs > CHECK_AFTER_MS;
        int status = -1;
        if (recorded)
        {
            // toxcore's status as the loop comes back, before the drop says anything through the callbacks.
            try
            {
                status = natives.selfConnection();
            }
            catch (Throwable t)
            {
                log.accept("status failed: " + t);
            }
            meter.paused(kind, wallMs, pausedMs, sleptMs, status, nowMs);
        }
        final long dropped = drop();
        if (!recorded)
        {
            if (dropped > 0L)
            {
                log.accept("away=" + NetworkDiagnosticsReport.duration(pausedMs) + " slept="
                           + NetworkDiagnosticsReport.duration(sleptMs) + " dropped=" + dropped);
            }
            return pausedMs;
        }
        meter.dropped(dropped);
        forget();
        forgetAgain = true;
        log.accept("kind=" + (kind == Kind.BATTERY ? "battery" : "loop")
                   + " away=" + NetworkDiagnosticsReport.duration(pausedMs)
                   + " slept=" + NetworkDiagnosticsReport.duration(sleptMs)
                   + " status=" + (status < 0 ? "-" : NetworkDiagnosticsReport.connectionName(status))
                   + " dropped=" + (dropped < 0L ? "-" : String.valueOf(dropped)));
        return pausedMs;
    }

    /** Right after a tox_iterate of the session {@code session} ended, whether it threw or not. */
    void iterated(final long session, final long nowMs, final long uptimeMs)
    {
        this.session = session;
        iteratedMs = nowMs;
        iteratedUptimeMs = uptimeMs;
        ended = false;
        if (forgetAgain)
        {
            forgetAgain = false;
            forget();
        }
    }

    /** How many links went; -1 for none known: no drop in the library, no tox, or a call that failed. */
    private long drop()
    {
        if (!dropOn)
        {
            return -1L;
        }
        try
        {
            final long dropped = natives.dropQuietFriendLinks();
            return dropped < 0L ? -1L : dropped;
        }
        catch (UnsatisfiedLinkError e)
        {
            dropOn = false;
            log.accept("off: the native library has no drop of quiet links (" + e.getMessage() + ")");
        }
        catch (Throwable t)
        {
            log.accept("drop failed: " + t);
        }
        return -1L;
    }

    private void forget()
    {
        try
        {
            natives.forgetRelayStalls();
        }
        catch (Throwable t)
        {
            log.accept("forget failed: " + t);
        }
    }
}
