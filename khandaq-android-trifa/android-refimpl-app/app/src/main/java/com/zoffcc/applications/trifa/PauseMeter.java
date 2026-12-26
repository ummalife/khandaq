package com.zoffcc.applications.trifa;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (Android NET-09, docs/NETWORK.md rule 66): the pauses of the tox loop of more than 30 s (LoopPause), the
 * last MAX_PAUSES, kept in memory for the run of the app, and what toxcore said in the WATCH_MS after each, or until
 * the next: when it first said our node was offline; said it was online, once it was offline at the return or went
 * offline since; first said the link of a friend was down; and first said one was up. Copy diagnostics ends with
 * them. Durations, states and counts only: no key, name or address. The tox thread tells it, Copy diagnostics reads
 * it.
 */
final class PauseMeter
{
    static final int MAX_PAUSES = 20;
    static final long WATCH_MS = 180_000L;

    /** TOX_CONNECTION_NONE. */
    private static final int OFFLINE = 0;

    /** A pause as Copy diagnostics says it; -1 where there is nothing. */
    static final class Pause
    {
        /** The wall clock as the loop came back, for how long ago. */
        final long wallMs;
        /** The sleep of battery saving, not the loop standing. */
        final boolean battery;
        final long awayMs;
        /** How much of awayMs the device slept. */
        final long sleptMs;
        /** toxcore's status of our node as the loop came back: TOX_CONNECTION, -1 when it could not be read. */
        final int status;
        /** The links rule 70 dropped; -1 for none known. */
        final long dropped;
        /** After the return, when toxcore first said our node was offline. */
        final long offlineMs;
        /** After the return, when toxcore said it was online, once it was offline then or went offline since. */
        final long onlineMs;
        /** After the return, when toxcore first said the link of a friend was down. */
        final long friendDropMs;
        /** After the return, when toxcore first said the link of a friend was up. */
        final long friendUpMs;
        /** How long it has been watched: WATCH_MS at most, less when the next came sooner. */
        final long watchedMs;

        Pause(final long wallMs, final boolean battery, final long awayMs, final long sleptMs, final int status,
              final long dropped, final long offlineMs, final long onlineMs, final long friendDropMs,
              final long friendUpMs, final long watchedMs)
        {
            this.wallMs = wallMs;
            this.battery = battery;
            this.awayMs = awayMs;
            this.sleptMs = sleptMs;
            this.status = status;
            this.dropped = dropped;
            this.offlineMs = offlineMs;
            this.onlineMs = onlineMs;
            this.friendDropMs = friendDropMs;
            this.friendUpMs = friendUpMs;
            this.watchedMs = watchedMs;
        }
    }

    /** A pause while it is watched, on SystemClock.elapsedRealtime. */
    private static final class Watch
    {
        final long wallMs;
        final boolean battery;
        final long awayMs;
        final long sleptMs;
        final int status;
        final long backMs;
        long endMs;
        long dropped = -1L;
        long offlineMs = -1L;
        long onlineMs = -1L;
        long friendDropMs = -1L;
        long friendUpMs = -1L;
        /** Offline at the return, or toxcore said so since: online after that counts. */
        boolean wasOffline;

        Watch(final LoopPause.Kind kind, final long wallMs, final long awayMs, final long sleptMs, final int status,
              final long backMs)
        {
            this.wallMs = wallMs;
            this.battery = kind == LoopPause.Kind.BATTERY;
            this.awayMs = awayMs;
            this.sleptMs = sleptMs;
            this.status = status;
            this.backMs = backMs;
            this.endMs = backMs + WATCH_MS;
            this.wasOffline = status == OFFLINE;
        }
    }

    private final ArrayDeque<Watch> watches = new ArrayDeque<>();

    /** The loop came back at nowMs from a pause of awayMs; the one before is watched no more. */
    synchronized void paused(final LoopPause.Kind kind, final long wallMs, final long awayMs, final long sleptMs,
                             final int status, final long nowMs)
    {
        final Watch last = watches.peekLast();
        if (last != null && last.endMs > nowMs)
        {
            last.endMs = Math.max(last.backMs, nowMs);
        }
        watches.addLast(new Watch(kind, wallMs, awayMs, sleptMs, status, nowMs));
        while (watches.size() > MAX_PAUSES)
        {
            watches.removeFirst();
        }
    }

    /** The links rule 70 dropped at the last pause; -1 for none known. */
    synchronized void dropped(final long count)
    {
        final Watch last = watches.peekLast();
        if (last != null)
        {
            last.dropped = count < 0L ? -1L : count;
        }
    }

    /** toxcore said our node's status (TOX_CONNECTION). */
    synchronized void ownNode(final int status, final long nowMs)
    {
        final Watch w = watching(nowMs);
        if (w == null)
        {
            return;
        }
        if (status == OFFLINE)
        {
            if (w.offlineMs < 0L)
            {
                w.offlineMs = nowMs - w.backMs;
            }
            w.wasOffline = true;
        }
        else if (w.wasOffline && w.onlineMs < 0L)
        {
            w.onlineMs = nowMs - w.backMs;
        }
    }

    /** toxcore said the link of a friend was up (TCP or UDP) or down. */
    synchronized void friendLink(final boolean up, final long nowMs)
    {
        final Watch w = watching(nowMs);
        if (w == null)
        {
            return;
        }
        if (up)
        {
            if (w.friendUpMs < 0L)
            {
                w.friendUpMs = nowMs - w.backMs;
            }
        }
        else if (w.friendDropMs < 0L)
        {
            w.friendDropMs = nowMs - w.backMs;
        }
    }

    /** The pauses kept, the oldest first. */
    synchronized List<Pause> pauses(final long nowMs)
    {
        final List<Pause> out = new ArrayList<>(watches.size());
        for (final Watch w : watches)
        {
            out.add(new Pause(w.wallMs, w.battery, w.awayMs, w.sleptMs, w.status, w.dropped, w.offlineMs, w.onlineMs,
                              w.friendDropMs, w.friendUpMs, Math.max(0L, Math.min(nowMs, w.endMs) - w.backMs)));
        }
        return out;
    }

    /** The last pause, while it is watched. */
    private Watch watching(final long nowMs)
    {
        final Watch last = watches.peekLast();
        return last != null && nowMs >= last.backMs && nowMs < last.endMs ? last : null;
    }
}
