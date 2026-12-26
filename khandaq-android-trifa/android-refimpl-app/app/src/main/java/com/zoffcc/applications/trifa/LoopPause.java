package com.zoffcc.applications.trifa;

import java.util.function.Consumer;

/** KHANDAQ (Android NET-09, docs/NETWORK.md rules 66, 67 and 70): the pauses of the tox loop. Not yet. */
final class LoopPause
{
    interface Natives
    {
        long dropQuietFriendLinks();

        void forgetRelayStalls();

        int selfConnection();
    }

    enum Kind
    {
        LOOP,
        BATTERY
    }

    static final long DROP_AFTER_MS = 1_000L;
    static final long CHECK_AFTER_MS = 30_000L;

    LoopPause(final Natives natives, final PauseMeter meter, final Consumer<String> log)
    {
    }

    long ends(final Kind kind, final long session, final long nowMs, final long uptimeMs, final long wallMs)
    {
        return -1L;
    }

    void iterated(final long session, final long nowMs, final long uptimeMs)
    {
    }
}
