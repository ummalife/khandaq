package com.zoffcc.applications.trifa;

import android.util.Log;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (task 19A, PWR-02): a read asked for many times while one runs is done once more after it, not once per
 * ask: one read in flight and at most one waiting. A group's header was read on a new thread for every member who came
 * or went, so a group coming online read itself once per member, each read O(members). An ask for a whole read is
 * never lost to a tick's: the waiting read is whole when any ask behind it was.
 */
final class CoalescedRead
{
    private static final String TAG = "trifa.CoalescedRead";

    /** What runs the reads: whole asks for a read of everything, a tick's ask may stop at a cheap look. */
    interface Reader
    {
        void read(boolean whole);
    }

    /** One background thread for the screens that read this way; only one of them is open at a time. */
    private static final ExecutorService READS = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-coalesced-read");
        thread.setDaemon(true);
        return thread;
    });

    private final Object lock = new Object();
    private final Reader reader;
    private final Executor executor;
    /** A read runs or is handed to the executor. */
    private boolean running = false;
    /** Asked again while it ran: one more read follows. */
    private boolean waiting = false;
    private boolean waitingWhole = false;

    CoalescedRead(final Reader reader)
    {
        this(reader, READS);
    }

    CoalescedRead(final Reader reader, final Executor executor)
    {
        this.reader = reader;
        this.executor = executor;
    }

    /** Asks for a read; returns at once. */
    void request(final boolean whole)
    {
        synchronized (lock)
        {
            if (running)
            {
                waiting = true;
                waitingWhole |= whole;
                return;
            }
            running = true;
        }
        try
        {
            executor.execute(() -> drain(whole));
        }
        catch (RuntimeException e)
        {
            // Never left marked as running with nothing to run it.
            synchronized (lock)
            {
                running = false;
                waiting = false;
                waitingWhole = false;
            }
            Log.i(TAG, "request:EE:" + e.getMessage());
        }
    }

    private void drain(final boolean firstWhole)
    {
        boolean whole = firstWhole;
        while (true)
        {
            try
            {
                reader.read(whole);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "read:EE:" + e.getMessage());
            }
            synchronized (lock)
            {
                if (!waiting)
                {
                    running = false;
                    return;
                }
                waiting = false;
                whole = waitingWhole;
                waitingWhole = false;
            }
        }
    }
}
