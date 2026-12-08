package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.util.function.Supplier;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 5): a partial wake lock while the bytes of a file move, to a person or
 * in a group, in or out. With the screen off the phone sleeps and the tox thread with it, so a file of 2 GB, which
 * takes an hour or more, stopped at its first sleep.
 *
 * <p>Each move holds it {@link #HOLD_MS} more, asked of the system at most once in {@link #REARM_MS}: the chunks of a
 * file come hundreds of times a second, and each ask is a call to the system. So it goes at most {@link #HOLD_MS}
 * after the last byte, by its own timeout: a transfer that stalls (its member away, the network gone) does not keep the
 * phone awake, and nothing has to find the end of each kind of transfer to release it. Any thread.
 */
final class TransferWakeLock
{
    private static final String TAG = "trifa.TransferWakeLock";
    /** How long a move keeps the phone awake. */
    static final long HOLD_MS = 20_000L;
    /** The system is asked again at most this often while the bytes move. */
    static final long REARM_MS = 5_000L;

    /** The wake lock of the system, held for a time. */
    interface Lock
    {
        void hold(long ms);
    }

    static final TransferWakeLock SHARED = new TransferWakeLock(new SystemLock(() -> MainActivity.context_s));

    private final Lock lock;
    private boolean asked;
    private long askedAtMs;

    TransferWakeLock(final Lock lock)
    {
        this.lock = lock;
    }

    /** Bytes of a file moved now. */
    static void moved()
    {
        SHARED.moved(SystemClock.elapsedRealtime());
    }

    /**
     * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, F14): whether bytes of a file moved in the last HOLD_MS: a
     * transfer is under way, and a switch of space, which ends the process, asks first.
     */
    static boolean movingNow()
    {
        return SHARED.movingAt(SystemClock.elapsedRealtime());
    }

    synchronized boolean movingAt(final long nowMs)
    {
        return asked && nowMs >= askedAtMs && nowMs - askedAtMs < HOLD_MS;
    }

    /** Bytes of a file moved at {@code nowMs} (elapsed real time); true when the system was asked. */
    synchronized boolean moved(final long nowMs)
    {
        if (asked && (nowMs >= askedAtMs) && (nowMs - askedAtMs < REARM_MS))
        {
            return false;
        }
        asked = true;
        askedAtMs = nowMs;
        lock.hold(HOLD_MS);
        return true;
    }

    /** A partial wake lock of the app, made at its first hold, taken once and let go by its timeout. */
    static final class SystemLock implements Lock
    {
        private final Supplier<Context> context;
        private PowerManager.WakeLock wakeLock;

        SystemLock(final Supplier<Context> context)
        {
            this.context = context;
        }

        @Override
        public void hold(final long ms)
        {
            try
            {
                if (wakeLock == null)
                {
                    final Context c = context.get();
                    final PowerManager pm = (c == null) ? null
                                            : (PowerManager) c.getApplicationContext().getSystemService(
                                                    Context.POWER_SERVICE);
                    if (pm == null)
                    {
                        return;
                    }
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "khandaq:file_transfer");
                    // One hold at a time, which a later one extends; its timeout lets it go.
                    wakeLock.setReferenceCounted(false);
                }
                wakeLock.acquire(ms);
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "hold:EE:" + e.getMessage());
            }
        }
    }
}
