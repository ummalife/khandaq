package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a chat's open): the main thread waits for a chat's
 * first look a moment at most (FirstRead): a look read in time is drawn before the first frame, one read later comes
 * once, when it is read, and none is lost or comes twice.
 */
public class FirstReadTest
{
    private static final String PANEL = "src/main/java/com/zoffcc/applications/trifa/AirChatPanel.java";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @After
    public void stop()
    {
        worker.shutdownNow();
    }

    @Test(timeout = 10_000L)
    public void a_look_read_in_time_is_taken_at_once_and_nothing_comes_later()
    {
        final FirstRead<String> first = FirstRead.start(worker, () -> "look");
        assertTrue(first.awaitInTime(5_000L, Runnable::run, late -> fail("came later: " + late)));
        assertEquals("look", first.value());
    }

    @Test(timeout = 10_000L)
    public void the_main_thread_waits_no_longer_than_it_asked_and_the_look_comes_when_it_is_read() throws Exception
    {
        final CountDownLatch database = new CountDownLatch(1);
        final FirstRead<String> first = FirstRead.start(worker, () -> {
            database.await(); // the lock held by a long write
            return "look";
        });
        final List<String> came = new CopyOnWriteArrayList<>();
        final AtomicInteger viaMain = new AtomicInteger();
        final CountDownLatch arrived = new CountDownLatch(1);
        final long t0 = System.nanoTime();
        assertFalse(first.awaitInTime(AirChatPanel.FIRST_LOOK_WAIT_MS, task -> {
            viaMain.incrementAndGet();
            task.run();
        }, look -> {
            came.add(look);
            arrived.countDown();
        }));
        final long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertTrue(waitedMs + " ms", waitedMs >= AirChatPanel.FIRST_LOOK_WAIT_MS - 5);
        assertTrue(waitedMs + " ms", waitedMs < 1_000L);
        assertTrue(came.isEmpty());

        database.countDown();
        assertTrue(arrived.await(5, TimeUnit.SECONDS));
        worker.shutdown();
        assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(List.of("look"), came);
        assertEquals(1, viaMain.get());
    }

    @Test(timeout = 10_000L)
    public void a_read_that_fails_gives_nothing_in_time_or_later() throws Exception
    {
        final FirstRead<String> failsAtOnce = FirstRead.start(worker, () -> {
            throw new IllegalStateException("half-read database");
        });
        assertTrue(failsAtOnce.awaitInTime(5_000L, Runnable::run, late -> fail("came later: " + late)));
        assertNull(failsAtOnce.value());

        final CountDownLatch database = new CountDownLatch(1);
        final FirstRead<String> failsLate = FirstRead.start(worker, () -> {
            database.await();
            throw new IllegalStateException("half-read database");
        });
        final List<String> came = new CopyOnWriteArrayList<>();
        final CountDownLatch arrived = new CountDownLatch(1);
        assertFalse(failsLate.awaitInTime(10L, Runnable::run, look -> {
            came.add(String.valueOf(look));
            arrived.countDown();
        }));
        database.countDown();
        assertTrue(arrived.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("null"), came);
    }

    /** A read that ends just as the wait does: its look is taken in time or comes later, once, never lost. */
    @Test(timeout = 60_000L)
    public void a_look_that_ends_with_the_wait_comes_once() throws Exception
    {
        for (int round = 0; round < 400; round++)
        {
            final int spinUs = round % 40 * 50;
            final FirstRead<Integer> first = FirstRead.start(worker, () -> {
                final long until = System.nanoTime() + TimeUnit.MICROSECONDS.toNanos(spinUs);
                while (System.nanoTime() < until)
                {
                    Thread.onSpinWait();
                }
                return spinUs;
            });
            final AtomicInteger late = new AtomicInteger();
            final CountDownLatch arrived = new CountDownLatch(1);
            final boolean inTime = first.awaitInTime(1L, Runnable::run, look -> {
                assertEquals(Integer.valueOf(spinUs), look);
                late.incrementAndGet();
                arrived.countDown();
            });
            if (inTime)
            {
                assertEquals(Integer.valueOf(spinUs), first.value());
            }
            else
            {
                assertTrue("round " + round, arrived.await(5, TimeUnit.SECONDS));
            }
            // Every task before has ended once the next one runs on the single worker.
            worker.submit(() -> null).get(5, TimeUnit.SECONDS);
            assertEquals("round " + round, inTime ? 0 : 1, late.get());
        }
    }

    @Test
    public void the_chat_reads_its_first_look_on_the_worker_and_waits_for_it_a_moment_only()
    {
        final String start = ChatPinsTest.bare(ChatPinsTest.body(BubbleTokens.read(PANEL), "void start()"));
        assertTrue(start.contains("finalFirstRead<Snapshot>look=readFirstLook(activity,publicKey,saved);"
                                  + "if(look.awaitInTime(FIRST_LOOK_WAIT_MS,MAIN::post,this::showFirstLook))"
                                  + "{showFirstLook(look.value());}else{bindHeaderOnly();}"));
        // The one read of the first look is the worker's.
        assertFalse(start, java.util.regex.Pattern.compile("(?<![\\w.])read\\(").matcher(start).find());
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(BubbleTokens.read(PANEL), "static FirstRead<Snapshot> "
                                                       + "readFirstLook(")).startsWith(
                "{returnFirstRead.start(worker()::post,()->{try{returnread(context,key,saved);}"));
        final String show = ChatPinsTest.bare(ChatPinsTest.body(BubbleTokens.read(PANEL),
                                                                "private void showFirstLook("));
        assertTrue(show.startsWith("{if(destroyed){return;}"));
        assertTrue(show.contains("if(first!=null){apply(first);}else{bindHeaderOnly();scheduleRead();}"));
        assertTrue(AirChatPanel.FIRST_LOOK_WAIT_MS <= 200L);
    }
}
