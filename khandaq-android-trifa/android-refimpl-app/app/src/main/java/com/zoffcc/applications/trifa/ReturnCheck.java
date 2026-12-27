package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): the check of a return to the screen, from battery saving or from a
 * pause of the loop (ScreenReturn). Back after more than 30 s with the screen on, toxcore's word that our node is
 * online is as old as the pause: our node reads connecting while toxcore says it is online, until toxcore brings up the
 * link of a friend, until the relays' check of the return is over (BootstrapPlanner.RETURN_CHECK_MS, rule 67), or until
 * toxcore says anything of our node again. What the first tox_iterate of the return takes waited in the sockets
 * through the pause: of it, only toxcore saying our node is offline counts. Our node off, connecting or on a restricted
 * network reads as it is.
 * <p>
 * The service starts a check (TrifaToxService: the return of battery saving with the screen on, and a return to the
 * screen from a pause of the loop), toxcore's callbacks end it, every reader of our node reads it
 * (AirNetworkActivity.stateNow), and the tox loop takes its end once, to read our node again.
 */
final class ReturnCheck
{
    /** The check of the app. */
    static final ReturnCheck SHARED = new ReturnCheck();

    private static final int OFFLINE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;

    /** A return with toxcore online started it, and nothing toxcore said has ended it yet. */
    private boolean holding;
    private long returnedAtMs;
    /** The first tox_iterate of the return has ended: what toxcore says is new. */
    private boolean afterFirstIterate;
    /** The loop took the end of the last check, or no check held our node. */
    private boolean endTaken = true;

    /**
     * A return to the screen, with toxcore's status of our node as it was read: online starts a check, offline checks
     * nothing. A check that held our node and ends here is taken once too.
     */
    synchronized void returned(final boolean selfOnline, final long nowMs)
    {
        final boolean held = selfChecking(nowMs);
        holding = selfOnline;
        returnedAtMs = nowMs;
        afterFirstIterate = false;
        endTaken = !selfOnline && !held;
    }

    /** Right after the first tox_iterate of the return. */
    synchronized void socketsRead()
    {
        afterFirstIterate = true;
    }

    /** toxcore brought up the link of a friend: from none to TCP or UDP. */
    synchronized void friendLinkUp()
    {
        if (afterFirstIterate)
        {
            holding = false;
        }
    }

    /** toxcore said our node's status (TOX_CONNECTION). */
    synchronized void ownNodeSaid(final int status)
    {
        if (status == OFFLINE || afterFirstIterate)
        {
            holding = false;
        }
    }

    /** Whether a check holds our node at nowMs (SystemClock.elapsedRealtime). */
    synchronized boolean selfChecking(final long nowMs)
    {
        return holding && nowMs - returnedAtMs < BootstrapPlanner.RETURN_CHECK_MS;
    }

    /** Our node as the app reads it: connecting while a check holds it, else as {@code actual}. */
    AirModel.NetworkState ownNode(final AirModel.NetworkState actual, final long nowMs)
    {
        return actual.isOnline() && selfChecking(nowMs) ? AirModel.NetworkState.CONNECTING : actual;
    }

    /** For the tox loop: whether a check that held our node has ended since, once for each check. */
    synchronized boolean takeEnd(final long nowMs)
    {
        if (endTaken || selfChecking(nowMs))
        {
            return false;
        }
        endTaken = true;
        return true;
    }
}
