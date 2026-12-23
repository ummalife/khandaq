package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.PowerManager;
import android.util.Log;

import java.util.concurrent.TimeUnit;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

/**
 * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, section 8, commit 8): a partial wake lock while Khandaq starts
 * by itself, from the command to the service until Tox is online, {@link #HOLD_MS} at most. After a restart or an
 * update at night the screen is off, and the phone would sleep in the middle of the open of the profile or of the first
 * bootstrap. It goes when Tox is online, when the start brings no Tox, and by its own timeout. Any thread.
 */
final class StartWakeLock
{
    private static final String TAG = "trifa.StartWakeLock";
    /** How long a start by itself keeps the phone awake at most: a guess until the open of a large profile is measured. */
    static final long HOLD_MS = TimeUnit.MINUTES.toMillis(3L);

    /** The wake lock of the system. */
    interface Lock
    {
        void hold(@NonNull Context context, long ms);

        void release();
    }

    @VisibleForTesting
    static Lock lock = new SystemLock();
    private static boolean held = false;

    private StartWakeLock()
    {
    }

    /** A start by itself begins. */
    static synchronized void hold(@NonNull final Context context)
    {
        held = true;
        lock.hold(context, HOLD_MS);
    }

    /** Tox is online, or the start by itself brought no Tox: let go of the wake lock, if a start by itself holds it. */
    static synchronized void release()
    {
        if (!held)
        {
            return;
        }
        held = false;
        lock.release();
    }

    /** Whether a start by itself holds the wake lock. */
    static synchronized boolean held()
    {
        return held;
    }

    /** A partial wake lock of the app, taken for a time and let go by its timeout or by release. */
    static final class SystemLock implements Lock
    {
        private PowerManager.WakeLock wakeLock;

        @Override
        public void hold(@NonNull final Context context, final long ms)
        {
            try
            {
                if (wakeLock == null)
                {
                    final PowerManager pm = (PowerManager) context.getApplicationContext().getSystemService(
                            Context.POWER_SERVICE);
                    if (pm == null)
                    {
                        return;
                    }
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "khandaq:start_by_itself");
                    wakeLock.setReferenceCounted(false);
                }
                wakeLock.acquire(ms);
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "hold:EE:" + e.getMessage());
            }
        }

        @Override
        public void release()
        {
            try
            {
                if (wakeLock != null && wakeLock.isHeld())
                {
                    wakeLock.release();
                }
            }
            catch (RuntimeException e)
            {
                Log.i(TAG, "release:EE:" + e.getMessage());
            }
        }
    }
}
