package com.zoffcc.applications.trifa;

import java.util.function.LongSupplier;

/**
 * KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md section 2; PWR-01): when the gallery of a chat reads. It reads
 * all its items as it starts and when something tells of a change: a message that came, changed or went, the state
 * of a file, a member hidden or shown, the end of an auto-delete. Changes that come together make one read, and one
 * read at most comes in {@link #GAP_MS} on changes. Nothing changes, nothing is read: no read comes by the clock. Only
 * while an item is prepared or comes is its progress read every {@link #PROGRESS_MS}, that item alone; a state that
 * changed there reads all again. Main thread only; the timer and the clock are given, so a test drives them.
 */
final class ChatGalleryPace
{
    /** Posts and takes back the steps of the pace (a Handler of the main thread). */
    interface Timer
    {
        void post(Runnable step, long delayMs);

        void cancel(Runnable step);
    }

    /** The reads themselves, each on the worker; each answers through the pace. */
    interface Reads
    {
        /** Reads every item; answers with {@link #allRead} or {@link #allFailed}. */
        void readAll();

        /** Reads the progress of the items under way; answers with {@link #progressRead}. */
        void readProgress();
    }

    /** Changes that come within this time of each other make one read. */
    static final long SETTLE_MS = 300L;
    /** At most one read on changes in this time: a busy chat or a busy network costs one read in it. */
    static final long GAP_MS = 2_000L;
    /** How often the progress of an item under way is read again. */
    static final long PROGRESS_MS = 2_000L;
    /** After the end of an auto-delete, so that the read finds it past. */
    static final long AFTER_END_MS = 50L;

    private final Timer timer;
    private final Reads reads;
    private final LongSupplier clock;
    private final Runnable all = this::readAllNow;
    private final Runnable progress = this::readProgressNow;
    /** The next end of an auto-delete: what ends then leaves the gallery. */
    private final Runnable ending = this::changed;

    private boolean started = false;
    /** A read of all is posted and has not started. */
    private boolean pending = false;
    /** A read of all runs on the worker. */
    private boolean reading = false;
    /** A change came while a read of all ran: one more follows it. */
    private boolean again = false;
    /** A read of the progress runs on the worker. */
    private boolean progressing = false;
    private long lastReadAt = 0L;
    private boolean readOnce = false;

    ChatGalleryPace(final Timer timer, final Reads reads, final LongSupplier clock)
    {
        this.timer = timer;
        this.reads = reads;
        this.clock = clock;
    }

    /** The screen started: it reads now, as what changed while it was away was told to nobody. */
    void start()
    {
        started = true;
        readAllNow();
    }

    /** The screen stopped: nothing more is read until it starts again; a read under way is let finish. */
    void stop()
    {
        started = false;
        pending = false;
        again = false;
        timer.cancel(all);
        timer.cancel(progress);
        timer.cancel(ending);
    }

    /** Something of the chat may have changed: one read follows, settled and kept apart from the last one. */
    void changed()
    {
        if (!started)
        {
            return;
        }
        if (reading)
        {
            again = true;
            return;
        }
        if (pending)
        {
            return;
        }
        pending = true;
        final long sinceLast = readOnce ? clock.getAsLong() - lastReadAt : GAP_MS;
        timer.post(all, Math.max(SETTLE_MS, GAP_MS - sinceLast));
    }

    /** Retry, after a read that failed: at once. */
    void retry()
    {
        if (started && !reading)
        {
            timer.cancel(all);
            readAllNow();
        }
    }

    /**
     * A read of all answered: the progress of an item under way is read again soon, and all is read again at
     * {@code nextEndMs}, the next end of an auto-delete (0 for none).
     */
    void allRead(final boolean underWay, final long nextEndMs)
    {
        reading = false;
        timer.cancel(progress);
        timer.cancel(ending);
        if (!started)
        {
            return;
        }
        if (again)
        {
            again = false;
            changed();
        }
        if (nextEndMs > 0L)
        {
            timer.post(ending, Math.max(0L, nextEndMs - clock.getAsLong()) + AFTER_END_MS);
        }
        if (underWay)
        {
            timer.post(progress, PROGRESS_MS);
        }
    }

    /** A read of all failed: the screen says so with Retry; a change that came meanwhile reads again. */
    void allFailed()
    {
        reading = false;
        if (started && again)
        {
            again = false;
            changed();
        }
    }

    /**
     * A read of the progress answered: {@code stateChanged} when an item under way is here now, stopped or gone,
     * which reads all again; else its progress is read again while one is still under way.
     */
    void progressRead(final boolean stateChanged, final boolean underWay)
    {
        progressing = false;
        if (!started)
        {
            return;
        }
        if (stateChanged)
        {
            changed();
        }
        else if (underWay && !reading && !pending)
        {
            timer.post(progress, PROGRESS_MS);
        }
    }

    private void readAllNow()
    {
        if (!started)
        {
            return;
        }
        if (reading)
        {
            again = true;
            return;
        }
        pending = false;
        reading = true;
        readOnce = true;
        lastReadAt = clock.getAsLong();
        timer.cancel(progress);
        reads.readAll();
    }

    private void readProgressNow()
    {
        if (!started || reading || pending || progressing)
        {
            return;
        }
        progressing = true;
        reads.readProgress();
    }
}
