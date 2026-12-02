package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** KHANDAQ (power, task 10, P1): a wake cuts the tox thread's sleep short, and is never lost. */
public class IterateSleeperTest
{
    private static long sleptMs(final IterateSleeper sleeper, final long ms) throws InterruptedException
    {
        final long start = System.nanoTime();
        sleeper.sleep(ms);
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    @Test
    public void it_sleeps_the_time_asked_when_nothing_wakes_it() throws InterruptedException
    {
        assertTrue(sleptMs(new IterateSleeper(), 120L) >= 110L);
    }

    @Test
    public void a_wake_during_the_sleep_cuts_it_short() throws Exception
    {
        final IterateSleeper sleeper = new IterateSleeper();
        final CountDownLatch done = new CountDownLatch(1);
        final long[] slept = new long[1];
        final Thread tox = new Thread(() -> {
            try
            {
                slept[0] = sleptMs(sleeper, 10_000L);
            }
            catch (InterruptedException ignored)
            {
                slept[0] = -1L;
            }
            done.countDown();
        });
        tox.start();
        Thread.sleep(100L);
        sleeper.wake();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(String.valueOf(slept[0]), (slept[0] >= 0L) && (slept[0] < 5_000L));
    }

    @Test
    public void a_wake_before_the_sleep_cuts_the_next_one_and_only_that_one() throws InterruptedException
    {
        final IterateSleeper sleeper = new IterateSleeper();
        sleeper.wake();
        assertTrue(sleptMs(sleeper, 10_000L) < 1_000L);
        assertTrue(sleptMs(sleeper, 120L) >= 110L);
    }

    @Test
    public void no_sleep_for_nothing() throws InterruptedException
    {
        assertTrue(sleptMs(new IterateSleeper(), 0L) < 1_000L);
    }

    @Test
    public void an_interrupt_ends_it_as_thread_sleep_did() throws Exception
    {
        final IterateSleeper sleeper = new IterateSleeper();
        final CountDownLatch done = new CountDownLatch(1);
        final boolean[] interrupted = new boolean[1];
        final Thread tox = new Thread(() -> {
            try
            {
                sleeper.sleep(10_000L);
            }
            catch (InterruptedException e)
            {
                interrupted[0] = true;
            }
            done.countDown();
        });
        tox.start();
        Thread.sleep(100L);
        tox.interrupt();
        if (!done.await(5, TimeUnit.SECONDS))
        {
            fail("the interrupt did not end the sleep");
        }
        assertTrue(interrupted[0]);
    }
}
