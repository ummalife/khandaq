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
    /** A call is held at most this long, so that a test that forgets it still ends. */
    private static final long HOLD_MS = 10_000L;
    private static final Object LOCK = new Object();
    private static final List<String> calls = new ArrayList<>();
    private static String toHold;
    private static boolean caught;
    private static boolean holding;
    private static boolean letGo;
    private static int locksTaken;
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

    /** A held call waits now. */
    static boolean holding()
    {
        synchronized (LOCK)
        {
            return holding;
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

    /** {@link #release()} from a thread of its own after {@code ms}: the main thread may be waiting meanwhile. */
    static Thread releaseIn(final long ms)
    {
        final Thread later = new Thread(() -> {
            try
            {
                Thread.sleep(ms);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            release();
        }, "kq-test-release");
        later.start();
        return later;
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
