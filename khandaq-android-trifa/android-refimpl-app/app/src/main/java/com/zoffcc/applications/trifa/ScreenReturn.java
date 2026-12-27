package com.zoffcc.applications.trifa;

import java.util.function.BooleanSupplier;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rules 67 and 69): which pause of the tox loop is a return to the screen, in
 * every build, to be checked as the return of battery saving with the screen on is: for 15 s the passes plan as offline
 * (BootstrapPlanner.doubtConnectedRelays), and our node reads connecting until somebody is heard from (ReturnCheck).
 * <p>
 * A pause of more than LoopPause.CHECK_AFTER_MS that ends with the screen on is one, checked right before the
 * tox_iterate that ends it, which then reads what waited in the sockets through the pause. One that ends with the
 * screen off is one if the screen comes on within SCREEN_FOLLOWS_MS of its end, as Android may run the loop before it
 * tells the app that the screen came on (PowerSignals): checked right before the first tox_iterate that finds the
 * screen on, the sockets read by the turns of the loop since. A pause the screen stays off through is none, as each
 * relay more would cost a TCP handshake at every wake while nobody looks; so is one of a session before. Each pause is
 * checked once at most. Only the tox thread calls it, from the gate of its tox_iterate.
 */
final class ScreenReturn
{
    /** What the tox_iterate that comes starts of the check of a return. */
    enum Check
    {
        /** No return to the screen to check. */
        NONE,
        /** A pause ends with the screen on: the check starts now, and the tox_iterate reads the pause's sockets. */
        AT_THE_END,
        /** The screen came on after the end of a pause: the check starts now, the sockets read already. */
        AFTER_THE_END
    }

    /**
     * How long after the end of a pause the screen coming on still makes it a return: by then toxcore has had the
     * answer to the ping of each connected relay at the end of the pause, or taken the relay for dead (rule 67).
     */
    static final long SCREEN_FOLLOWS_MS = 10_000L;

    /** The screen, as the pacer of the loop last heard it. */
    private final BooleanSupplier screenOn;
    /** A pause that ended with the screen off waits for the screen: one of the session waitingSession, at endedMs. */
    private boolean waiting;
    private long waitingSession;
    private long endedMs;

    ScreenReturn(final BooleanSupplier screenOn)
    {
        this.screenOn = screenOn;
    }

    /**
     * Right before a tox_iterate of the session {@code session} at nowMs (SystemClock.elapsedRealtime), with the pause
     * that ends there (LoopPause.ends: how long it was in ms, -1 for none): the check that the tox_iterate starts.
     */
    Check before(final long pausedMs, final long session, final long nowMs)
    {
        if (waiting && ((session != waitingSession) || (nowMs - endedMs > SCREEN_FOLLOWS_MS)))
        {
            waiting = false;
        }
        final boolean on = screenOn.getAsBoolean();
        if (pausedMs > LoopPause.CHECK_AFTER_MS)
        {
            waiting = !on;
            waitingSession = session;
            endedMs = nowMs;
            return on ? Check.AT_THE_END : Check.NONE;
        }
        if (waiting && on)
        {
            waiting = false;
            return Check.AFTER_THE_END;
        }
        return Check.NONE;
    }
}
