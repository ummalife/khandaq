package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a chat's open): a first value read on a worker,
 * which the main thread waits for a moment at most. Read in time, the screen draws it before its first frame, as when
 * the main thread read it itself; read later (the database's lock held by a long write, a large history), the screen
 * draws without it and gets it once it is read. The main thread never waits longer than it asked, whatever the
 * database does.
 */
final class FirstRead<T>
{
    private static final int PENDING = 0;
    private static final int IN_TIME = 1;
    private static final int GAVE_UP = 2;

    private final CountDownLatch read = new CountDownLatch(1);
    private final AtomicInteger state = new AtomicInteger(PENDING);
    private volatile T value = null;
    private volatile Executor lateOn = null;
    private volatile Consumer<T> late = null;

    private FirstRead()
    {
    }

    /** Starts the read on {@code worker}; a read that throws gives null. */
    static <T> FirstRead<T> start(final Executor worker, final Callable<T> reader)
    {
        final FirstRead<T> first = new FirstRead<>();
        worker.execute(() -> first.ran(reader));
        return first;
    }

    private void ran(final Callable<T> reader)
    {
        T result = null;
        try
        {
            result = reader.call();
        }
        catch (Throwable e)
        {
            // null: the caller reads again its usual way
        }
        value = result;
        if (!state.compareAndSet(PENDING, IN_TIME))
        {
            // The waiter gave up before: the value goes where it said.
            final T lateValue = result;
            lateOn.execute(() -> late.accept(lateValue));
        }
        read.countDown();
    }

    /**
     * Waits for the read {@code waitMs} at most. True when it ended in time: its value is {@link #value()}. Else
     * false, and {@code late} gets the value on {@code lateOn} once it is read, once.
     */
    boolean awaitInTime(final long waitMs, final Executor lateOn, final Consumer<T> late)
    {
        // Set before the waiter can give up, so the read that ends after it sees them.
        this.lateOn = lateOn;
        this.late = late;
        try
        {
            if (read.await(waitMs, TimeUnit.MILLISECONDS))
            {
                return true;
            }
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
        // The read may have ended between the wait and here: then it is in time all the same.
        return !state.compareAndSet(PENDING, GAVE_UP);
    }

    /** The value read in time; null when the read gave none. */
    @Nullable
    T value()
    {
        return value;
    }
}
