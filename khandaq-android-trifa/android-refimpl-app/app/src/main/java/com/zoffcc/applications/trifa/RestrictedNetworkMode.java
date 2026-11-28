package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (RU 2026-11, C5): restricted-network mode, for mobile internet under a whitelist or shut down.
 * <ul>
 * <li>It comes when the system reports a network, yet for {@link #TRIGGER_MS} no relay finished its handshake and
 * the DHT answered nothing: our node stayed offline and no pass found a relay connected. The Air line and the Network
 * screen then say that Khandaq gets no connection through this internet (AirModel.NetworkState.RESTRICTED), one hint
 * for the episode. The episode lasts until the node connects, the network goes, or another network comes.</li>
 * <li>The passes slow down: one every 2 to 5 minutes, drawn afresh each time, with the fast set only. They never
 * stop, so a network that opens again is found within a pass.</li>
 * <li>A network change, the app coming to the front, a push wake or "Connect again" bring the passes back to full
 * speed; only another {@link #TRIGGER_MS} without a way through slows them again. A network change also ends the
 * episode: the new network gets its own {@link #TRIGGER_MS}.</li>
 * </ul>
 * Not through a proxy, Orbot's or the user's own (SocksProxy, C7): there the proxy is the way through, and the Network
 * screen says whether it answers. A real outage looks the same from here, so the hint says "usually". Times are
 * SystemClock.elapsedRealtime().
 * Note that HAVE_INTERNET_CONNECTIVITY counts any Wi-Fi, cellular or Ethernet transport as internet, validated or
 * not (HelperGeneric.sync_have_internet_connectivity): that is "the system reports a network" here.
 */
final class RestrictedNetworkMode
{
    /** A network with no way through for this long is restricted. */
    static final long TRIGGER_MS = 3L * 60L * 1000L;
    /** Restricted, a pass runs this long after the one before at the soonest... */
    static final long SLOW_MIN_MS = 2L * 60L * 1000L;
    /** ...and at the latest. */
    static final long SLOW_MAX_MS = 5L * 60L * 1000L;

    /** The app's one mode: the tox loop feeds it, bootstrap paces by it, the screens read it. */
    static final RestrictedNetworkMode MODE = new RestrictedNetworkMode();

    /** How a pass that is asked for goes. */
    enum Pace
    {
        /** As asked: not restricted, or brought back to full speed. */
        FULL,
        /** Restricted, and a pass is due: the fast set only. */
        SLOW,
        /** Restricted, and the next pass is not due yet: none now. */
        WAIT
    }

    /** What brings the passes back to full speed. */
    enum Resume
    {
        NETWORK_CHANGE,
        FOREGROUND,
        PUSH_WAKE,
        MANUAL
    }

    /** Since when the system has had a network and our node no way through; -1 while it has one, or no network. */
    private long failingSinceMs = -1L;
    /** Passes go at full speed until then, whatever the mode. */
    private long fullSpeedUntilMs = -1L;
    /** The soonest the next slow pass runs: 2 to 5 minutes after the last pass of any kind. */
    private long nextSlowPassAtMs = -1L;
    private boolean restricted = false;
    private long restrictedSinceMs = -1L;
    private int episodes = 0;

    /**
     * The state now, from the tox loop. {@code network}: the system reports one; {@code reached}: our node is online,
     * through a relay or the DHT. True when the mode came or went, for the screens to show it.
     */
    synchronized boolean update(final boolean network, final boolean reached, final long nowMs)
    {
        if (!network || reached)
        {
            failingSinceMs = -1L;
        }
        else if (failingSinceMs < 0L)
        {
            failingSinceMs = nowMs;
        }
        final boolean next = failingSinceMs >= 0L && nowMs - failingSinceMs >= TRIGGER_MS;
        if (next == restricted)
        {
            return false;
        }
        restricted = next;
        if (next)
        {
            episodes++;
            restrictedSinceMs = nowMs;
        }
        else
        {
            restrictedSinceMs = -1L;
            fullSpeedUntilMs = -1L;
        }
        return true;
    }

    /** A pass found relays connected: their handshake completed, so this network lets the node through. */
    synchronized void relaysConnected(final long nowMs)
    {
        if (failingSinceMs >= 0L)
        {
            failingSinceMs = nowMs;
        }
    }

    /**
     * Full speed again, for {@link #TRIGGER_MS} at least. True when the passes were slow, so that the caller asks for
     * one now.
     */
    synchronized boolean resume(final Resume why, final long nowMs)
    {
        final boolean wasSlow = slowAt(nowMs);
        fullSpeedUntilMs = nowMs + TRIGGER_MS;
        if (why == Resume.NETWORK_CHANGE && failingSinceMs >= 0L)
        {
            // Another network: what the one before did says nothing of it.
            failingSinceMs = nowMs;
        }
        return wasSlow;
    }

    /** The episode is on: the screens say so. */
    synchronized boolean restricted()
    {
        return restricted;
    }

    /** Restricted and not brought back to full speed: the passes keep the slow pace. */
    synchronized boolean slow(final long nowMs)
    {
        return slowAt(nowMs);
    }

    /** The slow pace has a pass due now: the tox loop asks for one then. */
    synchronized boolean slowPassDue(final long nowMs)
    {
        return slowAt(nowMs) && nowMs >= nextSlowPassAtMs;
    }

    /**
     * For a pass about to run: how it goes. Every pass that runs, of either kind, sets when the next slow one is due.
     *
     * @param random in [0, 1): where the next gap falls between SLOW_MIN_MS and SLOW_MAX_MS
     */
    synchronized Pace pace(final long nowMs, final double random)
    {
        final boolean slow = slowAt(nowMs);
        if (slow && nowMs < nextSlowPassAtMs)
        {
            return Pace.WAIT;
        }
        final double r = Math.max(0d, Math.min(1d, random));
        nextSlowPassAtMs = nowMs + SLOW_MIN_MS + (long) ((SLOW_MAX_MS - SLOW_MIN_MS) * r);
        return slow ? Pace.SLOW : Pace.FULL;
    }

    /** For "Copy diagnostics": "no", or since when, how many episodes, the pace and the next pass. */
    synchronized String summary(final long nowMs)
    {
        if (!restricted)
        {
            return "no episodes=" + episodes;
        }
        final boolean slow = slowAt(nowMs);
        return "yes for=" + NetworkDiagnosticsReport.duration(nowMs - restrictedSinceMs) + " episodes=" + episodes
               + " pace=" + (slow ? "slow next_pass_in=" + NetworkDiagnosticsReport.duration(
                Math.max(0L, nextSlowPassAtMs - nowMs)) : "full for=" + NetworkDiagnosticsReport.duration(
                fullSpeedUntilMs - nowMs));
    }

    private boolean slowAt(final long nowMs)
    {
        return restricted && nowMs >= fullSpeedUntilMs;
    }
}
