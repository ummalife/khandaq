package com.zoffcc.applications.trifa;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Resetter;
import org.robolectric.shadows.ShadowAudioManager;
import org.robolectric.shadows.ShadowPowerManager;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): Robolectric's AudioManager that also tells what it was asked and on
 * which thread, as "mode 0 on main", "device 1 on khandaq-ear-audio" or "clear on main", in the order it was done; and
 * that can hold one call that comes off the main thread until the test lets it go, as a phone's audio takes a fifth of
 * a second for the normal mode. A call it should hold that comes on the main thread is done at once and told as done
 * there, so that a test of the main thread fails instead of waiting. Its CountedLock counts how often a screen lock
 * was taken.
 */
@Implements(AudioManager.class)
public class EarAudioShadow extends ShadowAudioManager
{
    /** A call is held at most this long, so that a test that forgets it still ends: a detector of a hang. */
    private static final long HOLD_MS = EarTestRig.HANG_MS;
    private static final Object LOCK = new Object();
    private static final List<String> calls = new ArrayList<>();
    private static String toHold;
    private static boolean caught;
    private static boolean holding;
    private static boolean letGo;
    private static int locksTaken;
    /** Counted at each reset: a release asked before it does not let go of a call held after it. */
    private static int resets;
    private static String toRunBefore;
    private static Runnable runBefore;

    @Implementation
    @Override
    protected void setMode(final int mode)
    {
        final String call = "mode " + mode;
        runIfAsked(call);
        waitIfHeld(call);
        super.setMode(mode);
        done(call);
    }

    @Implementation(minSdk = Build.VERSION_CODES.S)
    @Override
    protected boolean setCommunicationDevice(final AudioDeviceInfo device)
    {
        final String call = "device " + device.getType();
        runIfAsked(call);
        waitIfHeld(call);
        final boolean set = super.setCommunicationDevice(device);
        done(call);
        return set;
    }

    @Implementation(minSdk = Build.VERSION_CODES.S)
    @Override
    protected void clearCommunicationDevice()
    {
        runIfAsked("clear");
        waitIfHeld("clear");
        super.clearCommunicationDevice();
        done("clear");
    }

    @Implementation
    @Override
    protected void setSpeakerphoneOn(final boolean on)
    {
        final String call = "speakerphone " + on;
        runIfAsked(call);
        waitIfHeld(call);
        super.setSpeakerphoneOn(on);
        done(call);
    }

    /** The next {@code call} off the main thread waits until {@link #release()}: "mode 0", "clear", "device 1". */
    static void hold(final String call)
    {
        synchronized (LOCK)
        {
            toHold = call;
            caught = false;
            letGo = false;
        }
    }

    /** Before the next {@code call} off the main thread, {@code what} runs there, once. */
    static void before(final String call, final Runnable what)
    {
        synchronized (LOCK)
        {
            toRunBefore = call;
            runBefore = what;
        }
    }

    /**
     * A held call waits now, and was not let go: once let go, its thread goes on with the call and is not at rest,
     * though it may not have run yet.
     */
    static boolean holding()
    {
        synchronized (LOCK)
        {
            return holding && !letGo;
        }
    }

    /** The call to hold came, off the main thread, and was held. */
    static boolean caught()
    {
        synchronized (LOCK)
        {
            return caught;
        }
    }

    /** The held call goes on, and nothing more is held. */
    static void release()
    {
        synchronized (LOCK)
        {
            toHold = null;
            letGo = true;
            LOCK.notifyAll();
        }
    }

    /**
     * {@link #release()} from a thread of its own, {@code ms} after the call to hold was held (or let go): the main
     * thread may be waiting meanwhile. The audio's thread may come to that call late on a busy machine, so the
     * time is counted from there, not from now; nothing is let go after a reset.
     */
    static Thread releaseIn(final long ms)
    {
        final int asked;
        synchronized (LOCK)
        {
            asked = resets;
        }
        final Thread later = new Thread(() -> {
            try
            {
                synchronized (LOCK)
                {
                    final long until = System.nanoTime() + HOLD_MS * 1_000_000L;
                    while (!caught && !letGo && resets == asked)
                    {
                        final long left = until - System.nanoTime();
                        if (left <= 0L)
                        {
                            break;
                        }
                        LOCK.wait(Math.max(1L, left / 1_000_000L));
                    }
                }
                Thread.sleep(ms);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            synchronized (LOCK)
            {
                if (resets == asked)
                {
                    release();
                }
            }
        }, "kq-test-release");
        later.start();
        return later;
    }

    /**
     * {@link #release()} from a thread of its own once the call to hold was held and {@code waiter} waits for the
     * audio inside EarPlayback.awaitAudio, so that the wait is there to be seen whatever the machine's speed; after
     * HOLD_MS without both it lets go all the same, and the test's checks tell. Nothing is let go after a reset.
     */
    static Thread releaseOnceAwaited(final Thread waiter)
    {
        final int asked;
        synchronized (LOCK)
        {
            asked = resets;
        }
        final Thread later = new Thread(() -> {
            final long until = System.nanoTime() + HOLD_MS * 1_000_000L;
            while (System.nanoTime() < until)
            {
                synchronized (LOCK)
                {
                    if (resets != asked || ((caught || letGo) && awaitsAudio(waiter)))
                    {
                        break;
                    }
                }
                try
                {
                    Thread.sleep(1L);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            synchronized (LOCK)
            {
                if (resets == asked)
                {
                    release();
                }
            }
        }, "kq-test-release");
        later.start();
        return later;
    }

    /** {@code thread} waits inside EarPlayback.awaitAudio now. */
    private static boolean awaitsAudio(final Thread thread)
    {
        if (thread.getState() != Thread.State.TIMED_WAITING)
        {
            return false;
        }
        for (final StackTraceElement frame : thread.getStackTrace())
        {
            if (frame.getClassName().equals(EarPlayback.class.getName()) && frame.getMethodName().equals("awaitAudio"))
            {
                return true;
            }
        }
        return false;
    }

    /** What was done, in order. */
    static List<String> calls()
    {
        synchronized (LOCK)
        {
            return new ArrayList<>(calls);
        }
    }

    static void forgetCalls()
    {
        synchronized (LOCK)
        {
            calls.clear();
        }
    }

    @Resetter
    public static void reset()
    {
        release();
        synchronized (LOCK)
        {
            calls.clear();
            caught = false;
            letGo = false;
            locksTaken = 0;
            toRunBefore = null;
            runBefore = null;
            resets++;
            LOCK.notifyAll();
        }
    }

    private static String where()
    {
        return (Looper.myLooper() == Looper.getMainLooper()) ? "main" : Thread.currentThread().getName();
    }

    private static void runIfAsked(final String call)
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            return;
        }
        final Runnable what;
        synchronized (LOCK)
        {
            if (!call.equals(toRunBefore))
            {
                return;
            }
            what = runBefore;
            toRunBefore = null;
            runBefore = null;
        }
        what.run();
    }

    private static void waitIfHeld(final String call)
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            return;
        }
        synchronized (LOCK)
        {
            if (!call.equals(toHold) || caught)
            {
                return;
            }
            caught = true;
            holding = true;
            LOCK.notifyAll();
            final long until = System.nanoTime() + HOLD_MS * 1_000_000L;
            try
            {
                while (!letGo)
                {
                    final long left = until - System.nanoTime();
                    if (left <= 0L)
                    {
                        break;
                    }
                    LOCK.wait(Math.max(1L, left / 1_000_000L));
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            finally
            {
                holding = false;
            }
        }
    }

    private static void done(final String call)
    {
        synchronized (LOCK)
        {
            calls.add(call + " on " + where());
        }
    }

    /** Robolectric's wake lock that also counts how often it was taken: the ear's screen lock taken once, or more. */
    @Implements(PowerManager.WakeLock.class)
    public static class CountedLock extends ShadowPowerManager.ShadowWakeLock
    {
        @Implementation
        @Override
        protected void acquire()
        {
            synchronized (LOCK)
            {
                locksTaken++;
            }
            super.acquire();
        }

        /** How often a screen lock was taken since reset. */
        static int taken()
        {
            synchronized (LOCK)
            {
                return locksTaken;
            }
        }
    }
}
