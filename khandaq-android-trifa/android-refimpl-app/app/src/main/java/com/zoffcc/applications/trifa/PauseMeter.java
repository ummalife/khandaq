package com.zoffcc.applications.trifa;

import java.util.Collections;
import java.util.List;

/** KHANDAQ (Android NET-09, docs/NETWORK.md rule 66): the pauses of the tox loop of more than 30 s. Not yet. */
final class PauseMeter
{
    static final int MAX_PAUSES = 20;
    static final long WATCH_MS = 180_000L;

    static final class Pause
    {
        long wallMs;
        boolean battery;
        long awayMs;
        long sleptMs;
        int status;
        long dropped = -1L;
        long offlineMs = -1L;
        long onlineMs = -1L;
        long friendDropMs = -1L;
        long friendUpMs = -1L;
        long watchedMs;
    }

    void paused(final LoopPause.Kind kind, final long wallMs, final long awayMs, final long sleptMs, final int status,
                final long nowMs)
    {
    }

    void dropped(final long count)
    {
    }

    void ownNode(final int status, final long nowMs)
    {
    }

    void friendLink(final boolean up, final long nowMs)
    {
    }

    List<Pause> pauses(final long nowMs)
    {
        return Collections.emptyList();
    }
}
