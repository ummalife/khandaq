package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (wave 2, docs/NETWORK.md rule 20): the tox calls of a bootstrap pass run on the thread that calls
 * tox_iterate. A pass asked for on another thread (the reconnect backoff and a network change on the main thread, a
 * group's kickstart, nudge or join on threads of their own) ran there, beside the tox_iterate of the tox thread: it
 * waited for toxcore's lock, and could come in while a callback of that tox_iterate had let it go. Through
 * ToxThreadTasks it waits for the tox thread instead; before the first tox session it runs as before. KHANDAQ (task
 * 48): once a session has ended a pass is dropped, and so is one its tox thread left queued when its loop died, at the
 * next open; each pass runs once or is dropped once, never both.
 */
public class ToxThreadTasksTest
{
    private static final long WAIT_S = 10;
    private static final String JAVA = "com/zoffcc/applications/trifa/";

    /** Each wake asked for, each failure heard of and each drop of run(what, work), by the name of its task. */
    private static final class Probe
    {
        final AtomicInteger wakes = new AtomicInteger();
        final List<String> failures = Collections.synchronizedList(new ArrayList<>());
        final List<String> dropped = Collections.synchronizedList(new ArrayList<>());
    }

    private static ToxThreadTasks tasks(final Probe probe)
    {
        return tasks(probe, () -> false, r -> fail("only work from the UI thread goes to offUi"));
    }

    private static ToxThreadTasks tasks(final Probe probe, final BooleanSupplier onUiThread,
                                        final Executor offUi)
    {
        return new ToxThreadTasks(onUiThread, offUi, probe.wakes::incrementAndGet,
                                  (what, t) -> probe.failures.add(what + ":" + t.getMessage()), probe.dropped::add);
    }

    /** A tox thread as TrifaToxService runs one: it owns the queue, iterates and drains until stopped, then closes. */
    private static final class ToxLoop extends Thread
    {
        private final ToxThreadTasks tasks;
        private final CountDownLatch opened = new CountDownLatch(1);
        /** True while the stand-in for tox_iterate runs. */
        final AtomicBoolean iterating = new AtomicBoolean();
        final AtomicInteger ranAtClose = new AtomicInteger(-1);
        volatile boolean stop;

        ToxLoop(final ToxThreadTasks tasks)
        {
            super("tox_iterate()");
            this.tasks = tasks;
        }

        @Override
        public void run()
        {
            tasks.open();
            opened.countDown();
            while (!stop)
            {
                iterating.set(true);
                final long until = System.nanoTime() + TimeUnit.MICROSECONDS.toNanos(200);
                while (System.nanoTime() < until)
                {
                    Thread.yield();
                }
                iterating.set(false);
                tasks.drain();
            }
            ranAtClose.set(tasks.close());
        }

        ToxLoop begin() throws InterruptedException
        {
            start();
            assertTrue(opened.await(WAIT_S, TimeUnit.SECONDS));
            return this;
        }

        void end() throws InterruptedException
        {
            stop = true;
            join(TimeUnit.SECONDS.toMillis(WAIT_S));
            assertFalse(isAlive());
        }
    }

    private static void awaitCount(final AtomicInteger count, final int expected) throws InterruptedException
    {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_S);
        while (count.get() < expected && System.nanoTime() < deadline)
        {
            Thread.sleep(1L);
        }
        assertEquals(expected, count.get());
    }

    @Test
    public void before_a_session_work_runs_at_once_on_the_caller_and_throws_there() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        final AtomicReference<Thread> ranOn = new AtomicReference<>();
        final AtomicInteger dropped = new AtomicInteger();
        tasks.run("pass", () -> ranOn.set(Thread.currentThread()), dropped::incrementAndGet);
        assertSame("run at once, before run() returned", Thread.currentThread(), ranOn.get());
        assertEquals(0, tasks.drain());
        assertEquals(0, probe.wakes.get());
        assertEquals("nothing dropped before the first session", 0, dropped.get());

        try
        {
            tasks.run("pass", () -> {
                throw new IllegalStateException("boom");
            });
            fail("as before the queue, the caller's own pass throws to the caller");
        }
        catch (IllegalStateException expected)
        {
            assertEquals("boom", expected.getMessage());
        }
        assertTrue(probe.failures.isEmpty());
        assertTrue(probe.dropped.isEmpty());
    }

    @Test
    public void work_from_other_threads_runs_on_the_tox_thread_only_and_never_beside_its_iterate() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        final ToxLoop loop = new ToxLoop(tasks).begin();
        final AtomicInteger ran = new AtomicInteger();
        final AtomicInteger elsewhere = new AtomicInteger();
        final AtomicInteger besideIterate = new AtomicInteger();
        final int threads = 8;
        final int perThread = 200;
        final CountDownLatch go = new CountDownLatch(1);
        final List<Thread> askers = new ArrayList<>();
        for (int t = 0; t < threads; t++)
        {
            final Thread asker = new Thread(() -> {
                try
                {
                    assertTrue(go.await(WAIT_S, TimeUnit.SECONDS));
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    return;
                }
                for (int i = 0; i < perThread; i++)
                {
                    tasks.run("pass", () -> {
                        if (Thread.currentThread() != loop)
                        {
                            elsewhere.incrementAndGet();
                        }
                        if (loop.iterating.get())
                        {
                            besideIterate.incrementAndGet();
                        }
                        ran.incrementAndGet();
                    });
                }
            });
            askers.add(asker);
            asker.start();
        }
        go.countDown();
        for (final Thread asker : askers)
        {
            asker.join(TimeUnit.SECONDS.toMillis(WAIT_S));
            assertFalse(asker.isAlive());
        }
        awaitCount(ran, threads * perThread);
        loop.end();

        assertEquals("every pass ran on the tox thread", 0, elsewhere.get());
        assertEquals("none of them beside its tox_iterate", 0, besideIterate.get());
        assertEquals("each one queued woke the tox thread", threads * perThread, probe.wakes.get());
        assertEquals(0, loop.ranAtClose.get());
        assertTrue(probe.failures.isEmpty());
    }

    @Test
    public void work_asked_for_on_one_thread_runs_in_that_order() throws Exception
    {
        final ToxThreadTasks tasks = tasks(new Probe());
        final ToxLoop loop = new ToxLoop(tasks).begin();
        final List<Integer> order = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger ran = new AtomicInteger();
        final int count = 2000;
        for (int i = 0; i < count; i++)
        {
            final int n = i;
            tasks.run("pass", () -> {
                order.add(n);
                ran.incrementAndGet();
            });
        }
        awaitCount(ran, count);
        loop.end();
        for (int i = 0; i < count; i++)
        {
            assertEquals(Integer.valueOf(i), order.get(i));
        }
    }

    @Test
    public void work_asked_for_on_the_ui_thread_never_runs_there_and_keeps_its_order_across_open() throws Exception
    {
        final Probe probe = new Probe();
        final ExecutorService offUi = Executors.newSingleThreadExecutor();
        final AtomicReference<Thread> ui = new AtomicReference<>();
        final ToxThreadTasks tasks = tasks(probe, () -> Thread.currentThread() == ui.get(), offUi);
        final AtomicReference<ToxLoop> loop = new AtomicReference<>();
        final List<Integer> order = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger onUi = new AtomicInteger();
        final AtomicInteger onTox = new AtomicInteger();
        final AtomicInteger ran = new AtomicInteger();
        final int count = 400;
        final Thread uiThread = new Thread(() -> {
            for (int i = 0; i < count; i++)
            {
                if (i == count / 2)
                {
                    // The tox session starts while the UI thread asks: the rest goes to the tox thread.
                    try
                    {
                        loop.set(new ToxLoop(tasks).begin());
                    }
                    catch (InterruptedException e)
                    {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                final int n = i;
                tasks.run("pass", () -> {
                    if (Thread.currentThread() == ui.get())
                    {
                        onUi.incrementAndGet();
                    }
                    if (Thread.currentThread() == loop.get())
                    {
                        onTox.incrementAndGet();
                    }
                    order.add(n);
                    ran.incrementAndGet();
                });
            }
        }, "main");
        ui.set(uiThread);
        uiThread.start();
        uiThread.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(uiThread.isAlive());
        awaitCount(ran, count);
        loop.get().end();
        offUi.shutdown();
        assertTrue(offUi.awaitTermination(WAIT_S, TimeUnit.SECONDS));

        assertEquals("never on the UI thread (ANR)", 0, onUi.get());
        assertTrue("once the session started, on the tox thread", onTox.get() >= count / 2);
        for (int i = 0; i < count; i++)
        {
            assertEquals(Integer.valueOf(i), order.get(i));
        }
        assertTrue(probe.failures.isEmpty());
    }

    @Test
    public void without_a_session_work_from_the_ui_thread_runs_on_off_ui_and_is_named_when_it_throws()
            throws Exception
    {
        final Probe probe = new Probe();
        final ExecutorService offUi = Executors.newSingleThreadExecutor();
        final AtomicReference<Thread> offUiThread = new AtomicReference<>();
        final ToxThreadTasks tasks = tasks(probe, () -> true, offUi);
        final CountDownLatch done = new CountDownLatch(2);
        tasks.run("bootstrap_me:bg", () -> {
            offUiThread.set(Thread.currentThread());
            done.countDown();
        });
        tasks.run("bootstrap_fast_set:bg", () -> {
            done.countDown();
            throw new IllegalStateException("boom");
        });
        assertTrue(done.await(WAIT_S, TimeUnit.SECONDS));
        offUi.shutdown();
        assertTrue(offUi.awaitTermination(WAIT_S, TimeUnit.SECONDS));
        assertTrue(offUiThread.get() != null && offUiThread.get() != Thread.currentThread());
        assertEquals(Collections.singletonList("bootstrap_fast_set:bg:boom"), probe.failures);
        assertEquals(0, probe.wakes.get());
    }

    @Test
    public void on_the_tox_thread_work_runs_at_once_and_wakes_nobody() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        final AtomicBoolean inline = new AtomicBoolean();
        final AtomicInteger order = new AtomicInteger();
        final AtomicInteger startupAt = new AtomicInteger();
        final AtomicInteger afterAt = new AtomicInteger();
        final Thread tox = new Thread(() -> {
            tasks.open();
            // The startup pass, the battery wake and the restricted-network pass ask on the tox thread itself.
            tasks.run("bootstrap_me:bg", () -> startupAt.set(order.incrementAndGet()));
            afterAt.set(order.incrementAndGet());
            // A pass asked for from a callback of tox_iterate, or from a pass the queue runs.
            tasks.run("outer", () -> tasks.run("inner", () -> inline.set(true)));
            tasks.close();
        });
        tox.start();
        tox.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(tox.isAlive());
        assertEquals("before the thread went on", 1, startupAt.get());
        assertEquals(2, afterAt.get());
        assertTrue(inline.get());
        assertEquals(0, probe.wakes.get());
    }

    @Test
    public void close_runs_what_is_queued_on_the_tox_thread_and_drops_later_work() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        final CountDownLatch opened = new CountDownLatch(1);
        final CountDownLatch closing = new CountDownLatch(1);
        final AtomicInteger ranAtClose = new AtomicInteger();
        final Thread tox = new Thread(() -> {
            tasks.open();
            opened.countDown();
            try
            {
                // Its loop has stopped: the flush of the group leaves, then the close.
                assertTrue(closing.await(WAIT_S, TimeUnit.SECONDS));
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            ranAtClose.set(tasks.close());
        }, "tox_iterate()");
        tox.start();
        assertTrue(opened.await(WAIT_S, TimeUnit.SECONDS));

        final List<Thread> ranOn = Collections.synchronizedList(new ArrayList<>());
        final List<Thread> droppedOn = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 3; i++)
        {
            tasks.run("pass", () -> ranOn.add(Thread.currentThread()), () -> droppedOn.add(Thread.currentThread()));
        }
        assertTrue("nothing runs before the tox thread gets to it", ranOn.isEmpty());
        closing.countDown();
        tox.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(tox.isAlive());
        assertEquals(3, ranAtClose.get());
        assertEquals(Arrays.asList(tox, tox, tox), new ArrayList<>(ranOn));
        assertTrue("a pass queued before the close ran: never dropped", droppedOn.isEmpty());

        // The session has ended: a pass does not run, now or in the next session; its drop runs once, on its caller.
        tasks.run("pass", () -> ranOn.add(Thread.currentThread()), () -> droppedOn.add(Thread.currentThread()));
        assertEquals(3, ranOn.size());
        assertEquals(Collections.singletonList(Thread.currentThread()), new ArrayList<>(droppedOn));
        tasks.run("bootstrap_me:bg", () -> ranOn.add(Thread.currentThread()));
        assertEquals(3, ranOn.size());
        assertEquals("run(what, work) names its drop", Collections.singletonList("bootstrap_me:bg"), probe.dropped);
        // A drop that throws is named, as a pass that throws on the tox thread is; it does not throw to its caller.
        tasks.run("drop", () -> ranOn.add(Thread.currentThread()), () -> {
            throw new IllegalStateException("boom");
        });
        assertEquals(Collections.singletonList("drop:boom"), probe.failures);
        assertEquals(0, tasks.drain());
        // The next session: nothing of the session before runs in it, and its own passes run on its tox thread.
        final ToxLoop next = new ToxLoop(tasks).begin();
        final List<Thread> ranInNext = Collections.synchronizedList(new ArrayList<>());
        tasks.run("pass", () -> ranInNext.add(Thread.currentThread()), () -> droppedOn.add(Thread.currentThread()));
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_S);
        while (ranInNext.isEmpty() && System.nanoTime() < deadline)
        {
            Thread.sleep(1L);
        }
        next.end();
        assertEquals(Collections.singletonList(next), new ArrayList<>(ranInNext));
        assertEquals(3, ranOn.size());
        assertEquals(1, droppedOn.size());
        assertEquals(4, probe.wakes.get());
        assertEquals(1, probe.failures.size());
    }

    @Test
    public void each_pass_runs_once_or_is_dropped_once_when_the_loop_stops() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        final ToxLoop loop = new ToxLoop(tasks).begin();
        final int threads = 8;
        final int perThread = 400;
        final AtomicIntegerArray runs = new AtomicIntegerArray(threads * perThread);
        final AtomicIntegerArray drops = new AtomicIntegerArray(threads * perThread);
        final AtomicInteger onTox = new AtomicInteger();
        final AtomicInteger droppedOnCaller = new AtomicInteger();
        final CountDownLatch halfAsked = new CountDownLatch(threads);
        final CountDownLatch stopped = new CountDownLatch(1);
        final List<Thread> askers = new ArrayList<>();
        for (int t = 0; t < threads; t++)
        {
            final int first = t * perThread;
            final Thread asker = new Thread(() -> {
                for (int i = 0; i < perThread; i++)
                {
                    if (i == perThread / 2)
                    {
                        halfAsked.countDown();
                    }
                    if (i == perThread * 3 / 4)
                    {
                        // The last quarter only once the loop has closed: those are dropped, on this thread.
                        try
                        {
                            assertTrue(stopped.await(WAIT_S, TimeUnit.SECONDS));
                        }
                        catch (InterruptedException e)
                        {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    final int id = first + i;
                    final Thread asking = Thread.currentThread();
                    tasks.run("pass", () -> {
                        runs.incrementAndGet(id);
                        if (Thread.currentThread() == loop)
                        {
                            onTox.incrementAndGet();
                        }
                    }, () -> {
                        drops.incrementAndGet(id);
                        if (Thread.currentThread() == asking)
                        {
                            droppedOnCaller.incrementAndGet();
                        }
                    });
                }
            });
            askers.add(asker);
            asker.start();
        }
        // The loop stops while the second quarter is still being asked for.
        assertTrue(halfAsked.await(WAIT_S, TimeUnit.SECONDS));
        loop.end();
        stopped.countDown();
        for (final Thread asker : askers)
        {
            asker.join(TimeUnit.SECONDS.toMillis(WAIT_S));
            assertFalse(asker.isAlive());
        }

        int ran = 0;
        int dropped = 0;
        for (int id = 0; id < runs.length(); id++)
        {
            assertEquals("pass " + id + " ran or was dropped, once, never both", 1, runs.get(id) + drops.get(id));
            ran += runs.get(id);
            dropped += drops.get(id);
        }
        assertEquals("each ran on the tox thread", ran, onTox.get());
        assertEquals("each dropped on its caller", dropped, droppedOnCaller.get());
        assertTrue(ran >= threads * perThread / 2);
        assertTrue(dropped >= threads * perThread / 4);
        assertTrue(probe.failures.isEmpty());
    }

    @Test
    public void a_task_that_throws_is_named_and_the_ones_after_it_still_run() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        final CountDownLatch opened = new CountDownLatch(1);
        final CountDownLatch asked = new CountDownLatch(1);
        final AtomicInteger drained = new AtomicInteger();
        final List<String> ran = Collections.synchronizedList(new ArrayList<>());
        final Thread tox = new Thread(() -> {
            tasks.open();
            opened.countDown();
            try
            {
                assertTrue(asked.await(WAIT_S, TimeUnit.SECONDS));
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            drained.set(tasks.drain());
            tasks.close();
        });
        tox.start();
        assertTrue(opened.await(WAIT_S, TimeUnit.SECONDS));
        tasks.run("first", () -> ran.add("first"));
        tasks.run("bootstrap_me:bg", () -> {
            throw new IllegalStateException("boom");
        });
        tasks.run("third", () -> ran.add("third"));
        asked.countDown();
        tox.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(tox.isAlive());
        assertEquals(3, drained.get());
        assertEquals(Arrays.asList("first", "third"), new ArrayList<>(ran));
        assertEquals(Collections.singletonList("bootstrap_me:bg:boom"), probe.failures);
    }

    @Test
    public void only_the_tox_thread_drains_or_closes() throws Exception
    {
        final ToxThreadTasks tasks = tasks(new Probe());
        final CountDownLatch opened = new CountDownLatch(1);
        final CountDownLatch checked = new CountDownLatch(1);
        final AtomicReference<Thread> ranOn = new AtomicReference<>();
        final Thread tox = new Thread(() -> {
            tasks.open();
            opened.countDown();
            try
            {
                assertTrue(checked.await(WAIT_S, TimeUnit.SECONDS));
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            tasks.close();
        });
        tox.start();
        assertTrue(opened.await(WAIT_S, TimeUnit.SECONDS));
        tasks.run("pass", () -> ranOn.set(Thread.currentThread()));
        assertEquals(0, tasks.drain());
        assertEquals(0, tasks.close());
        assertNull(ranOn.get());
        checked.countDown();
        tox.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(tox.isAlive());
        assertSame(tox, ranOn.get());
    }

    @Test
    public void a_tox_thread_that_ended_without_close_leaves_new_work_to_its_caller() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        // A Throwable out of the loop ends the thread before its close.
        final Thread tox = new Thread(tasks::open);
        tox.start();
        tox.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(tox.isAlive());
        final AtomicReference<Thread> ranOn = new AtomicReference<>();
        tasks.run("pass", () -> ranOn.set(Thread.currentThread()));
        assertSame(Thread.currentThread(), ranOn.get());
        assertEquals(0, probe.wakes.get());
    }

    @Test
    public void a_pass_its_tox_thread_left_queued_when_its_loop_died_is_dropped_at_the_next_open() throws Exception
    {
        final Probe probe = new Probe();
        final ToxThreadTasks tasks = tasks(probe);
        final CountDownLatch opened = new CountDownLatch(1);
        final CountDownLatch asked = new CountDownLatch(1);
        // A Throwable out of its loop ends the thread before its next drain and its close.
        final Thread dying = new Thread(() -> {
            tasks.open();
            opened.countDown();
            try
            {
                assertTrue(asked.await(WAIT_S, TimeUnit.SECONDS));
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }, "tox_iterate()");
        dying.start();
        assertTrue(opened.await(WAIT_S, TimeUnit.SECONDS));
        final List<Thread> ranOn = Collections.synchronizedList(new ArrayList<>());
        final List<Thread> droppedOn = Collections.synchronizedList(new ArrayList<>());
        tasks.run("pass", () -> ranOn.add(Thread.currentThread()), () -> droppedOn.add(Thread.currentThread()));
        asked.countDown();
        dying.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(dying.isAlive());
        assertTrue("left in the queue", ranOn.isEmpty() && droppedOn.isEmpty());

        // The next session: the pass of the one before is dropped on its tox thread, at its open, and never runs.
        final ToxLoop next = new ToxLoop(tasks).begin();
        tasks.run("pass", () -> ranOn.add(Thread.currentThread()), () -> droppedOn.add(Thread.currentThread()));
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_S);
        while (ranOn.isEmpty() && System.nanoTime() < deadline)
        {
            Thread.sleep(1L);
        }
        next.end();
        assertEquals(Collections.singletonList(next), new ArrayList<>(droppedOn));
        assertEquals("only the pass of this session ran, on its tox thread", Collections.singletonList(next),
                     new ArrayList<>(ranOn));
        assertTrue(probe.failures.isEmpty());
    }

    @Test
    public void once_a_session_has_ended_work_from_the_ui_thread_is_dropped_on_off_ui() throws Exception
    {
        final Probe probe = new Probe();
        final ExecutorService offUi = Executors.newSingleThreadExecutor();
        final AtomicReference<Thread> ui = new AtomicReference<>();
        final ToxThreadTasks tasks = tasks(probe, () -> Thread.currentThread() == ui.get(), offUi);
        new ToxLoop(tasks).begin().end();
        final AtomicInteger ran = new AtomicInteger();
        final List<Thread> droppedOn = Collections.synchronizedList(new ArrayList<>());
        final Thread uiThread = new Thread(() -> {
            tasks.run("pass", ran::incrementAndGet, () -> droppedOn.add(Thread.currentThread()));
            tasks.run("bootstrap_me:bg", ran::incrementAndGet);
            tasks.run("drop", ran::incrementAndGet, () -> {
                throw new IllegalStateException("boom");
            });
        }, "main");
        ui.set(uiThread);
        uiThread.start();
        uiThread.join(TimeUnit.SECONDS.toMillis(WAIT_S));
        assertFalse(uiThread.isAlive());
        offUi.shutdown();
        assertTrue(offUi.awaitTermination(WAIT_S, TimeUnit.SECONDS));
        assertEquals(0, ran.get());
        assertEquals("once, never on the UI thread (ANR)", 1, droppedOn.size());
        assertTrue(droppedOn.get(0) != uiThread && droppedOn.get(0) != Thread.currentThread());
        assertEquals(Collections.singletonList("bootstrap_me:bg"), probe.dropped);
        assertEquals(Collections.singletonList("drop:boom"), probe.failures);
        assertEquals(0, probe.wakes.get());
    }

    // ---------------------------------------------------------------------------------------------
    // the service
    // ---------------------------------------------------------------------------------------------

    @Test
    public void the_service_hands_every_pass_to_the_tox_thread() throws IOException
    {
        final String service = bare(AntispamOnRequestTest.code(source("TrifaToxService.java")));
        // Both ways in: no executor and no main-thread check of their own any more.
        assertEquals("{tox_thread_tasks.run(\"bootstrap_me:bg\",()->bootstrap_me__run(force));}",
                     body(service, "staticvoidbootstrap_me(booleanforce)"));
        assertEquals("{tox_thread_tasks.run(\"bootstrap_fast_set:bg\",()->{synchronized(bootstrapListsLock)"
                     + "{bootstrap_pass(true);}});}", body(service, "staticvoidbootstrap_fast_set()"));
        assertTrue(service.contains("staticfinalToxThreadTaskstox_thread_tasks=newToxThreadTasks("
                                    + "()->Looper.myLooper()==Looper.getMainLooper(),bootstrap_executor,"
                                    + "TrifaToxService::wakeup_tox_thread,"));
        // KHANDAQ (task 48): a pass dropped once the session has ended goes to the log by its name.
        assertTrue(service.contains("(what,t)->HelperGeneric.logI(TAG,what+\":EE:\"+t.getMessage()),"
                                    + "what->HelperGeneric.logI(TAG,what+\":dropped,itstoxsessionhasended\"));"));
        // bootstrap_executor takes the main thread's passes only through the queue.
        assertEquals(2, count(service, "bootstrap_executor"));
        assertEquals(1, count(service, "Looper.getMainLooper()"));
        // A pass is made in two places only, and its natives are called nowhere else.
        assertEquals(3, count(service, "bootstrap_pass("));
        assertTrue(body(service, "staticvoidbootstrap_me__real_locked()").contains("bootstrap_pass(false);"));
        final String pass = body(service, "privatestaticvoidbootstrap_pass(finalbooleanfast_only_asked)");
        for (final String call : new String[]{"MainActivity.tox_get_all_tcp_relays()", "bootstrap_single_wrapper(",
                                              "HelperGeneric.add_tcp_relay_single_wrapper("})
        {
            assertEquals(call, 1, count(pass, call));
        }
        final Pattern natives = Pattern.compile("\\b(?:add_tcp_relay_single_wrapper|bootstrap_single_wrapper)\\s*\\(");
        assertEquals(Collections.singletonMap("TrifaToxService.java", 2), callsIn(natives, "HelperGeneric.java"));

        // The tox thread owns the queue from the start of its session, through its last tox_iterate (the flush of the
        // group leaves), to right before its tox instance goes.
        final int open = service.indexOf("tox_thread_tasks.open();is_tox_started=true;");
        final int startupPass = service.indexOf("bootstrap_me(true);", open);
        final int loop = service.indexOf("while(!stop_me){", open);
        final int drain = service.indexOf("tox_iterate_unless_held();HelperGroup.run_pending_group_leaves();"
                                          + "HelperGroup.maintain_all_groups();}catch(Throwablet)"
                                          + "{t.printStackTrace();}tox_thread_tasks.drain();"
                                          + "ConnectionHealthMonitor.tick();", loop);
        final int flush = service.indexOf("HelperGroup.flush_pending_group_leaves();", drain);
        // KHANDAQ (task 48): the texts still held back go back to the receive path right before the close, after the
        // last tox_iterate.
        final int close = service.indexOf("HelperGroup.release_held_large_file_notices();tox_thread_tasks.close();"
                                          + "try{MainActivity.tox_kill();}", flush);
        assertTrue(open > 0 && open < startupPass && startupPass < loop && loop < drain && drain < flush
                   && flush < close);
        assertEquals(1, count(service, "tox_thread_tasks.open();"));
        assertEquals(1, count(service, "tox_thread_tasks.drain();"));
        assertEquals(1, count(service, "tox_thread_tasks.close();"));
        assertEquals(1, count(service, "HelperGroup.release_held_large_file_notices();"));
    }

    @Test
    public void only_the_tox_thread_iterates() throws IOException
    {
        // Three in the tox thread of the service (startup, battery wake, its loop) and one in the flush of the group
        // leaves, which the tox thread makes once its loop has stopped, with the queue still its own.
        // KHANDAQ (NET-02): through the gate that does not turn toxcore's loop while the network is held, which alone
        // calls the native one.
        final Map<String, Integer> expected = new TreeMap<>();
        expected.put("HelperGroup.java", 1);
        expected.put("TrifaToxService.java", 3);
        assertEquals(expected, callsIn(Pattern.compile("\\btox_iterate_unless_held\\s*\\(\\s*\\)\\s*;"), null));
        assertEquals(Collections.singletonMap("TrifaToxService.java", 1),
                     callsIn(Pattern.compile("\\btox_iterate\\s*\\(\\s*\\)\\s*;"), "MainActivity.java"));
        final String helper = bare(AntispamOnRequestTest.code(source("HelperGroup.java")));
        assertTrue(body(helper, "staticvoidflush_pending_group_leaves()").contains(
                "TrifaToxService.tox_iterate_unless_held();"));
        assertEquals(Collections.singletonMap("TrifaToxService.java", 1),
                     callsIn(Pattern.compile("\\bflush_pending_group_leaves\\s*\\(\\s*\\)\\s*;"), null));
    }

    /** How often {@code what} stands in {@code text}. */
    static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }

    /** Per main source, comments left out, how often {@code call} matches; {@code declaring} holds the declaration. */
    static Map<String, Integer> callsIn(final Pattern call, final String declaring) throws IOException
    {
        File dir = null;
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final File candidate = new File(root, JAVA);
            if (candidate.isDirectory())
            {
                dir = candidate;
                break;
            }
        }
        assertTrue("sources found from " + new File("").getAbsolutePath(), dir != null);
        final File[] files = dir.listFiles();
        assertTrue(files != null && files.length > 0);
        final Map<String, Integer> found = new TreeMap<>();
        for (final File file : files)
        {
            if (!file.isFile() || !(file.getName().endsWith(".java") || file.getName().endsWith(".kt")))
            {
                continue;
            }
            final String code = AntispamOnRequestTest.code(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            int n = 0;
            final Matcher m = call.matcher(code);
            while (m.find())
            {
                final int line = code.lastIndexOf('\n', m.start()) + 1;
                final String head = code.substring(line, m.start());
                // The declaration is not a call.
                if (file.getName().equals(declaring) && (head.contains(" native ") || head.contains(" int ")))
                {
                    continue;
                }
                n++;
            }
            if (n > 0)
            {
                found.put(file.getName(), n);
            }
        }
        return found;
    }
}
