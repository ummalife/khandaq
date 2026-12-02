package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (power, task 10, P1): the tox thread's sleep between two tox_iterate calls, which another thread can cut
 * short. With the economy mode's sleeps (IteratePacer.ECO_MS), a push, a network change or the screen coming
 * on must not wait out the rest of one. A wake that comes while the thread is not sleeping cuts the next sleep, so
 * none is lost; a spurious wake-up only makes one sleep shorter.
 */
final class IterateSleeper
{
    private boolean woken = false;

    /** Sleeps up to {@code ms}, less when {@link #wake} is called. The thread's interrupt ends it as Thread.sleep did. */
    synchronized void sleep(final long ms) throws InterruptedException
    {
        if (!woken && (ms > 0L))
        {
            wait(ms);
        }
        woken = false;
    }

    /** Ends the current sleep, or the next one. Any thread. */
    synchronized void wake()
    {
        woken = true;
        notifyAll();
    }
}
