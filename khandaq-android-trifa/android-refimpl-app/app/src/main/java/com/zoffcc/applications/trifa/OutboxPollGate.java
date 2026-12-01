package com.zoffcc.applications.trifa;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * KHANDAQ (power, task 10, P3): whether the tox thread's periodic outbox passes read the database on this tick.
 *
 * <p>Seven passes (pushes for undelivered texts, three kinds of resends, the unsent texts, the delivery watchdog
 * and the queued files) each ran a SELECT every 4 to 30 seconds, in an idle profile too, where every one of them
 * found nothing. Now a check after the passes asks whether any of them can act; when none can, the passes go idle
 * and read nothing until
 * <ul>
 * <li>Message or GroupMessage is written (OrmaDatabase.message_writes: a text or a file of ours, one that came in,
 * a receipt, a retry from the tray),</li>
 * <li>something else they look at changed ({@link #wake}: a friend came online or went, a group member came or
 * went),</li>
 * <li>a push wake of an undelivered text falls due (its slot in PushBackoffPolicy), or</li>
 * <li>{@link #SAFETY_SCAN_MS} passed, for whatever changed without a write or a wake.</li>
 * </ul>
 * The passes keep their own cadence: while idle their times move on as if they had run and found nothing, so a
 * write brings each one back at its usual distance, not all of them at once.
 *
 * <p>The tox thread calls {@link #shouldPoll}, {@link #shouldCheck} and {@link #checked}; {@link #wake} and
 * {@link #sendingUntilMs} are safe from any thread.
 */
final class OutboxPollGate
{
    /** Idle passes look once in this time anyway. */
    static final long SAFETY_SCAN_MS = 5L * 60_000L;
    /** While busy, the check runs again after a write or a wake, else at most this often. */
    static final long BUSY_RECHECK_MS = 60_000L;
    /** A text or a file of ours counts as still being sent for this long after it was written. */
    static final long SENDING_WINDOW_MS = 2L * 60_000L;

    private final AtomicLong wakes = new AtomicLong();
    private boolean idle = false;
    private long idleSequence;
    private long idleSinceMs;
    private long idleUntilMs = Long.MAX_VALUE;
    private boolean everChecked = false;
    private long lastCheckMs;
    private long lastCheckSequence;
    private volatile long sendingUntilMs = 0L;

    /** Something the passes look at changed outside the outbox tables. Any thread. */
    void wake()
    {
        wakes.incrementAndGet();
    }

    /** One number that changes whenever the outbox tables are written or {@link #wake} is called. */
    long sequence(final long tableWrites)
    {
        return tableWrites + wakes.get();
    }

    /** Whether the passes read the database on this tick (wall clock, as their own timestamps). */
    boolean shouldPoll(final long nowMs, final long sequence)
    {
        if (!idle)
        {
            return true;
        }
        if ((sequence != idleSequence) || (nowMs >= idleUntilMs) || (nowMs - idleSinceMs >= SAFETY_SCAN_MS)
            || (nowMs < idleSinceMs))
        {
            idle = false;
            return true;
        }
        return false;
    }

    /** Whether the check runs now, on a tick that polls. */
    boolean shouldCheck(final long nowMs, final long sequence)
    {
        return !everChecked || (sequence != lastCheckSequence) || (nowMs - lastCheckMs >= BUSY_RECHECK_MS)
               || (nowMs < lastCheckMs);
    }

    /**
     * The result of a check.
     *
     * @param sequenceBefore {@link #sequence} taken before the check read anything
     * @param sequenceAfter  {@link #sequence} taken after it
     */
    void checked(final long nowMs, final long sequenceBefore, final long sequenceAfter, final Verdict verdict)
    {
        everChecked = true;
        lastCheckMs = nowMs;
        lastCheckSequence = sequenceBefore;
        sendingUntilMs = verdict.sendingUntilMs;
        // A write or a wake during the check: what it read may be old already, so the passes stay on.
        if (!verdict.pending && (sequenceBefore == sequenceAfter))
        {
            idle = true;
            idleSequence = sequenceBefore;
            idleSinceMs = nowMs;
            idleUntilMs = verdict.nextDueMs;
        }
    }

    /** A check failed: the passes stay on, and the next tick checks again. */
    void checkFailed()
    {
        everChecked = false;
    }

    boolean isIdle()
    {
        return idle;
    }

    /** Wall clock time until which a text or a file of ours is still on its way (P1 keeps full speed till then). */
    long sendingUntilMs()
    {
        return sendingUntilMs;
    }

    // ------------------------------------------------------------------ what the passes can act on

    /** An outgoing text not read yet: one row of Message, with whether its friend is online now. */
    static final class TextRow
    {
        final boolean friendOnline;
        final int msgVersion;
        final int sentPush;
        final long messageId;
        final long sentTimestampMs;
        final boolean hasV3Hash;

        TextRow(final boolean friendOnline, final int msgVersion, final int sentPush, final long messageId,
                final long sentTimestampMs, final boolean hasV3Hash)
        {
            this.friendOnline = friendOnline;
            this.msgVersion = msgVersion;
            this.sentPush = sentPush;
            this.messageId = messageId;
            this.sentTimestampMs = sentTimestampMs;
            this.hasV3Hash = hasV3Hash;
        }
    }

    /** An outgoing file the file pass may queue or start: one row of Message. */
    static final class FileRow
    {
        final boolean friendOnline;
        final boolean queued;
        final int sentPush;
        final long sentTimestampMs;

        FileRow(final boolean friendOnline, final boolean queued, final int sentPush, final long sentTimestampMs)
        {
            this.friendOnline = friendOnline;
            this.queued = queued;
            this.sentPush = sentPush;
            this.sentTimestampMs = sentTimestampMs;
        }
    }

    static final class Verdict
    {
        /** Some pass can act now. */
        final boolean pending;
        /** When one can act next with nothing written or woken (Long.MAX_VALUE: never). */
        final long nextDueMs;
        /** Wall clock time until which something of ours is still being sent. */
        final long sendingUntilMs;

        Verdict(final boolean pending, final long nextDueMs, final long sendingUntilMs)
        {
            this.pending = pending;
            this.nextDueMs = nextDueMs;
            this.sendingUntilMs = sendingUntilMs;
        }
    }

    /**
     * Whether a pass can act on these rows, read from the conditions of the passes themselves (TrifaToxService and
     * MessageDeliveryWatchdog).
     *
     * <ul>
     * <li>A text to a friend online now: the resends, the unsent texts and the watchdog send it.</li>
     * <li>A text never sent (message id -1) whose one push has not gone: the unsent pass wakes its friend.</li>
     * <li>A msgV3 text with push slots left: the push pass wakes its friend when the next slot falls due
     * (WAKE_SLOTS_MS[sent_push] after it was sent); that time is the verdict's next due.</li>
     * <li>A file not queued yet: the file pass queues it. A queued file: the pass starts it for a friend online,
     * and wakes a friend offline once.</li>
     * <li>{@code groupPending}: a group with another member has a text of ours waiting or not confirmed.</li>
     * </ul>
     * Anything else waits for its friend to come online, which wakes the gate.
     */
    static Verdict judge(final long nowMs, final boolean pushEnabled, final long[] wakeSlotsMs,
                         final List<TextRow> texts, final List<FileRow> files, final boolean groupPending)
    {
        boolean pending = groupPending;
        long nextDue = Long.MAX_VALUE;
        long sendingUntil = 0L;
        for (final TextRow t : texts)
        {
            if (t.friendOnline)
            {
                pending = true;
                sendingUntil = Math.max(sendingUntil, t.sentTimestampMs + SENDING_WINDOW_MS);
                continue;
            }
            if ((t.messageId == -1L) && (t.sentPush < 1))
            {
                pending = true;
                continue;
            }
            final int slot = Math.max(0, t.sentPush);
            if (pushEnabled && (t.msgVersion == 0) && t.hasV3Hash && (slot < wakeSlotsMs.length))
            {
                final long due = t.sentTimestampMs + wakeSlotsMs[slot];
                if (due <= nowMs)
                {
                    pending = true;
                }
                else
                {
                    nextDue = Math.min(nextDue, due);
                }
            }
        }
        for (final FileRow f : files)
        {
            if (!f.queued || f.friendOnline || (f.sentPush < 1))
            {
                pending = true;
            }
            if (f.friendOnline)
            {
                sendingUntil = Math.max(sendingUntil, f.sentTimestampMs + SENDING_WINDOW_MS);
            }
        }
        if (sendingUntil <= nowMs)
        {
            sendingUntil = 0L;
        }
        return new Verdict(pending, nextDue, sendingUntil);
    }
}
