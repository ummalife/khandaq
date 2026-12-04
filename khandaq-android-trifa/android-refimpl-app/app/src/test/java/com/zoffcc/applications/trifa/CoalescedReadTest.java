package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, PWR-02): a group's header is read once more after a read in flight, however many members came or
 * went meanwhile; a whole read asked for while a tick's waits is not lost.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CoalescedReadTest
{
    /** Runs what it was given only when the test says so. */
    private static final class Steps implements java.util.concurrent.Executor
    {
        final ArrayDeque<Runnable> queued = new ArrayDeque<>();

        @Override
        public void execute(final Runnable command)
        {
            queued.add(command);
        }

        void runAll()
        {
            while (!queued.isEmpty())
            {
                queued.poll().run();
            }
        }
    }

    @Test
    public void a_storm_of_asks_while_one_waits_is_one_read_more()
    {
        final Steps steps = new Steps();
        final List<Boolean> reads = new ArrayList<>();
        final CoalescedRead header = new CoalescedRead(reads::add, steps);
        header.request(true);
        for (int member = 0; member < 1000; member++)
        {
            header.request(true);
        }
        assertEquals(1, steps.queued.size());
        steps.runAll();
        assertEquals(Arrays.asList(true, true), reads);

        // Done: the next ask reads again.
        header.request(true);
        steps.runAll();
        assertEquals(3, reads.size());
    }

    @Test
    public void a_whole_read_asked_behind_a_tick_is_whole()
    {
        final Steps steps = new Steps();
        final List<Boolean> reads = new ArrayList<>();
        final CoalescedRead header = new CoalescedRead(reads::add, steps);
        header.request(false);
        header.request(false);
        header.request(true);
        header.request(false);
        steps.runAll();
        assertEquals(Arrays.asList(false, true), reads);

        reads.clear();
        header.request(false);
        header.request(false);
        steps.runAll();
        assertEquals(Arrays.asList(false, false), reads);
    }

    @Test
    public void a_read_that_fails_does_not_stop_the_next()
    {
        final Steps steps = new Steps();
        final AtomicInteger reads = new AtomicInteger();
        final CoalescedRead header = new CoalescedRead(whole -> {
            reads.incrementAndGet();
            throw new IllegalStateException("toxcore is gone");
        }, steps);
        header.request(true);
        header.request(true);
        steps.runAll();
        assertEquals(2, reads.get());
        header.request(true);
        steps.runAll();
        assertEquals(3, reads.get());
    }

    @Test
    public void on_its_own_thread_asks_from_many_threads_end_in_few_reads() throws Exception
    {
        final AtomicInteger reads = new AtomicInteger();
        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final List<Boolean> wholes = Collections.synchronizedList(new ArrayList<>());
        final CoalescedRead header = new CoalescedRead(whole -> {
            wholes.add(whole);
            if (reads.incrementAndGet() == 1)
            {
                firstStarted.countDown();
                try
                {
                    release.await(5, TimeUnit.SECONDS);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                }
            }
        });
        header.request(false);
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS));
        final Thread[] callers = new Thread[8];
        for (int i = 0; i < callers.length; i++)
        {
            final boolean whole = i == 3;
            callers[i] = new Thread(() -> {
                for (int k = 0; k < 100; k++)
                {
                    header.request(whole);
                }
            });
            callers[i].start();
        }
        for (final Thread caller : callers)
        {
            caller.join(5_000L);
        }
        release.countDown();
        final long end = System.currentTimeMillis() + 5_000L;
        while (wholes.size() < 2 && System.currentTimeMillis() < end)
        {
            Thread.sleep(10L);
        }
        Thread.sleep(50L);
        assertEquals(2, reads.get());
        assertEquals(Arrays.asList(false, true), wholes);
    }
}
