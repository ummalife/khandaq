package com.zoffcc.applications.trifa;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * KHANDAQ (wave 2, docs/NETWORK.md rule 20): the work other threads ask of the tox thread. toxcore here locks itself
 * (tox_options_default turns on experimental_thread_safety): a tox call takes its one lock, which tox_iterate holds
 * for its pass and lets go only around the callbacks it makes. What another thread asks for here runs on the tox
 * thread instead, between two of its tox_iterate calls ({@link #drain}): in order with what that thread does itself,
 * never inside a callback of its tox_iterate, and with no caller waiting for toxcore's lock. The tox thread owns this
 * queue while its tox instance lives ({@link #open} to {@link #close}). Nobody waits for it. Without an owner, work
 * runs as it did before this queue: at once, on the caller's thread.
 *
 * <p>No work runs on the UI thread (ANR): work asked for there goes to {@code offUi} first, which queues it for the
 * owner or, without one, runs it. Work asked for on one thread runs in that order, also across {@link #open}; across
 * {@link #close}, what was queued may still run on the owner while later work runs on its caller's thread.
 */
final class ToxThreadTasks
{
    private final BooleanSupplier onUiThread;
    private final Executor offUi;
    private final Runnable wake;
    private final BiConsumer<String, Throwable> failed;
    private final ConcurrentLinkedQueue<Runnable> queued = new ConcurrentLinkedQueue<>();
    /** The thread that drains the queue; null while none does. Set under this object's lock. */
    private volatile Thread owner;

    /**
     * @param onUiThread whether the calling thread is the UI thread
     * @param offUi      takes the work asked for on the UI thread; runs one task at a time, in order
     * @param wake       wakes the owner should it sleep (battery saving); called for each task queued
     * @param failed     hears of work that threw on the owner or on offUi, by the name it was asked for under; work
     *                   that runs on its caller's thread throws there, as before
     */
    ToxThreadTasks(final BooleanSupplier onUiThread, final Executor offUi, final Runnable wake,
                   final BiConsumer<String, Throwable> failed)
    {
        this.onUiThread = onUiThread;
        this.offUi = offUi;
        this.wake = wake;
        this.failed = failed;
    }

    /**
     * Has {@code work} run on the owner: queued for it when asked for on another thread, at once on the owner itself.
     * Without an owner it runs at once on the caller's thread, or on {@code offUi} when that is the UI thread.
     */
    void run(final String what, final Runnable work)
    {
        if (onUiThread.getAsBoolean())
        {
            offUi.execute(() -> {
                if (!offer(what, work))
                {
                    runGuarded(what, work);
                }
            });
            return;
        }
        if (!offer(what, work))
        {
            work.run();
        }
    }

    /** The calling thread owns the queue from now on: what other threads ask for waits for its {@link #drain}. */
    synchronized void open()
    {
        owner = Thread.currentThread();
    }

    /** On the owner, between two tox_iterate calls: runs what was queued, in order. Returns how many ran. */
    int drain()
    {
        return (owner == Thread.currentThread()) ? runQueued() : 0;
    }

    /**
     * On the owner, before its tox instance goes: the queue has no owner from now on, so work asked for later runs on
     * its caller's thread, and what was queued until now runs here. Returns how many ran.
     */
    int close()
    {
        synchronized (this)
        {
            if (owner != Thread.currentThread())
            {
                return 0;
            }
            owner = null;
        }
        return runQueued();
    }

    /**
     * Queues work for the owner. False when the caller runs it: the caller is the owner, no thread owns the queue, or
     * its owner ended without {@link #close} (a Throwable out of its loop) and would never run it.
     */
    private boolean offer(final String what, final Runnable work)
    {
        synchronized (this)
        {
            final Thread loop = owner;
            if ((loop == null) || (loop == Thread.currentThread()) || !loop.isAlive())
            {
                return false;
            }
            queued.add(() -> runGuarded(what, work));
        }
        wake.run();
        return true;
    }

    private int runQueued()
    {
        int ran = 0;
        for (Runnable task = queued.poll(); task != null; task = queued.poll())
        {
            task.run();
            ran++;
        }
        return ran;
    }

    private void runGuarded(final String what, final Runnable work)
    {
        try
        {
            work.run();
        }
        catch (Throwable t)
        {
            failed.accept(what, t);
        }
    }
}
