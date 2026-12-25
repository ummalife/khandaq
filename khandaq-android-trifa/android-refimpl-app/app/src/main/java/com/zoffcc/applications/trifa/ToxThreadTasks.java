package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * KHANDAQ (wave 2, docs/NETWORK.md rule 20): the work other threads ask of the tox thread. toxcore here locks itself
 * (tox_options_default turns on experimental_thread_safety): a tox call takes its one lock, which tox_iterate holds
 * for its pass and lets go only around the callbacks it makes. What another thread asks for here runs on the tox
 * thread instead, between two of its tox_iterate calls ({@link #drain}): in order with what that thread does itself,
 * never inside a callback of its tox_iterate, and with no caller waiting for toxcore's lock. The tox thread owns this
 * queue while its tox instance lives ({@link #open} to {@link #close}). Nobody waits for it. Before the first owner,
 * work runs as it did before this queue: at once, on the caller's thread.
 *
 * <p>KHANDAQ (task 48, docs/NETWORK.md rules 20 and 64): once a session has ended, a pass is of a tox instance that is
 * gone or going, and it never runs in the session after it: from {@link #close} to the next {@link #open} it is dropped,
 * and so is a pass that an owner left queued when a Throwable out of its loop ended it before its close, at the next
 * {@link #open}. Each pass runs once or is dropped once, never both: its {@code onDropped} runs when it is dropped,
 * and only then ({@link #run(String, Runnable, Runnable)}).
 *
 * <p>No work runs on the UI thread (ANR): work asked for there goes to {@code offUi} first, which queues it for the
 * owner or, without one, runs it or drops it. Work asked for on one thread runs in that order, also across
 * {@link #open}; across {@link #close}, what was queued still runs on the owner, and later work is dropped.
 */
final class ToxThreadTasks
{
    private final BooleanSupplier onUiThread;
    private final Executor offUi;
    private final Runnable wake;
    private final BiConsumer<String, Throwable> failed;
    private final Consumer<String> dropped;
    private final ConcurrentLinkedQueue<Pass> queued = new ConcurrentLinkedQueue<>();
    /** The thread that drains the queue; null while none does. Set under this object's lock. */
    private volatile Thread owner;
    /** From {@link #close} to the next {@link #open}: a pass is dropped. Set and read under this object's lock. */
    private boolean closed;

    /** What becomes of a pass asked for. */
    private enum Offered
    {
        QUEUED,
        RUN_HERE,
        DROPPED
    }

    /** A pass queued for the owner, and what its drop does. */
    private static final class Pass
    {
        final String what;
        final Runnable work;
        final Runnable onDropped;

        Pass(final String what, final Runnable work, final Runnable onDropped)
        {
            this.what = what;
            this.work = work;
            this.onDropped = onDropped;
        }
    }

    /**
     * {@link #ToxThreadTasks(BooleanSupplier, Executor, Runnable, BiConsumer, Consumer)} with nobody to hear of a pass
     * that {@link #run(String, Runnable)} drops.
     */
    ToxThreadTasks(final BooleanSupplier onUiThread, final Executor offUi, final Runnable wake,
                   final BiConsumer<String, Throwable> failed)
    {
        this(onUiThread, offUi, wake, failed, what -> {
        });
    }

    /**
     * @param onUiThread whether the calling thread is the UI thread
     * @param offUi      takes the work asked for on the UI thread; runs one task at a time, in order
     * @param wake       wakes the owner should it sleep (battery saving); called for each task queued
     * @param failed     hears of work or a drop that threw on the owner or on offUi, by the name it was asked for
     *                   under; work that runs on its caller's thread throws there, as before
     * @param dropped    hears of a pass of {@link #run(String, Runnable)} dropped, by its name
     */
    ToxThreadTasks(final BooleanSupplier onUiThread, final Executor offUi, final Runnable wake,
                   final BiConsumer<String, Throwable> failed, final Consumer<String> dropped)
    {
        this.onUiThread = onUiThread;
        this.offUi = offUi;
        this.wake = wake;
        this.failed = failed;
        this.dropped = dropped;
    }

    /** {@link #run(String, Runnable, Runnable)}, a drop told to {@code dropped} by the name of the pass. */
    void run(final String what, final Runnable work)
    {
        run(what, work, () -> dropped.accept(what));
    }

    /**
     * Has {@code work} run on the owner: queued for it when asked for on another thread, at once on the owner itself.
     * Before the first owner it runs at once on the caller's thread, or on {@code offUi} when that is the UI thread.
     * Once a session has ended it does not run: {@code onDropped} runs instead, on the caller's thread or on
     * {@code offUi}, or on the next owner when its owner ended without its close; once, and never for work that ran.
     */
    void run(final String what, final Runnable work, final Runnable onDropped)
    {
        if (onUiThread.getAsBoolean())
        {
            offUi.execute(() -> {
                switch (offer(what, work, onDropped))
                {
                    case RUN_HERE:
                        runGuarded(what, work);
                        break;
                    case DROPPED:
                        runGuarded(what, onDropped);
                        break;
                    default:
                        break;
                }
            });
            return;
        }
        switch (offer(what, work, onDropped))
        {
            case RUN_HERE:
                work.run();
                break;
            case DROPPED:
                runGuarded(what, onDropped);
                break;
            default:
                break;
        }
    }

    /**
     * The calling thread owns the queue from now on: what other threads ask for waits for its {@link #drain}. A pass
     * that an owner before it left queued, ended without its close, is of that session: it is dropped here.
     */
    void open()
    {
        final List<Pass> left = new ArrayList<>();
        synchronized (this)
        {
            owner = Thread.currentThread();
            closed = false;
            for (Pass pass = queued.poll(); pass != null; pass = queued.poll())
            {
                left.add(pass);
            }
        }
        for (final Pass pass : left)
        {
            runGuarded(pass.what, pass.onDropped);
        }
    }

    /** On the owner, between two tox_iterate calls: runs what was queued, in order. Returns how many ran. */
    int drain()
    {
        return (owner == Thread.currentThread()) ? runQueued() : 0;
    }

    /**
     * On the owner, before its tox instance goes: the queue has no owner from now on, so work asked for later is
     * dropped until the next {@link #open}, and what was queued until now runs here. Returns how many ran.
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
            closed = true;
        }
        return runQueued();
    }

    /**
     * Queues work for the owner, or says what the caller does with it: runs it when the caller is the owner, when no
     * thread owned the queue yet, or when its owner ended without {@link #close} (a Throwable out of its loop) and
     * would never run it; drops it once a session has ended.
     */
    private Offered offer(final String what, final Runnable work, final Runnable onDropped)
    {
        synchronized (this)
        {
            if (closed)
            {
                return Offered.DROPPED;
            }
            final Thread loop = owner;
            if ((loop == null) || (loop == Thread.currentThread()) || !loop.isAlive())
            {
                return Offered.RUN_HERE;
            }
            queued.add(new Pass(what, work, onDropped));
        }
        wake.run();
        return Offered.QUEUED;
    }

    private int runQueued()
    {
        int ran = 0;
        for (Pass pass = queued.poll(); pass != null; pass = queued.poll())
        {
            runGuarded(pass.what, pass.work);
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
