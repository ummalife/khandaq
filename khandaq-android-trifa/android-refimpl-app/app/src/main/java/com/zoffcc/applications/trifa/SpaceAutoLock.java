package com.zoffcc.applications.trifa;

import android.app.AlarmManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, 13.1): the second space's interval. Its lock ends its process, so it
 * is counted from the moment the app leaves the screen (the screen turning off is such a moment), by an alarm of the
 * running clock that counts sleep, and the space closes when it rings, whether or not the person comes back;
 * "immediately" closes it at once. Coming back first cancels it. Nothing happens in the main space.
 */
final class SpaceAutoLock
{
    private static final String TAG = "kq-space-autolock";
    @Nullable
    private static AlarmManager.OnAlarmListener pending = null;
    /** The application's context the alarm was set with. */
    @Nullable
    private static Context alarmContext = null;

    private SpaceAutoLock()
    {
    }

    /** The app left the screen: the second space closes after delayMs of running time, at once for 0. */
    static synchronized void left(@NonNull final Context app, final long delayMs)
    {
        if (!Spaces.secondLive())
        {
            return;
        }
        cancel(app);
        if (delayMs <= 0)
        {
            SpaceKeeper.close(app, false);
            return;
        }
        final AlarmManager alarms = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null)
        {
            return;
        }
        final AlarmManager.OnAlarmListener ring = () -> SpaceKeeper.close(app, false);
        pending = ring;
        alarmContext = app;
        final long at = SystemClock.elapsedRealtime() + delayMs;
        try
        {
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, TAG, ring, new Handler(Looper.getMainLooper()));
        }
        catch (SecurityException e)
        {
            // Exact alarms refused to this app: the system's nearest, and the check when a screen comes back.
            alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, TAG, ring, new Handler(Looper.getMainLooper()));
        }
    }

    /** A screen of the app came back: the interval waits for the next leaving. */
    static synchronized void back()
    {
        if (pending == null || alarmContext == null)
        {
            return;
        }
        cancel(alarmContext);
    }

    private static void cancel(@NonNull final Context app)
    {
        final AlarmManager alarms = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarms != null && pending != null)
        {
            alarms.cancel(pending);
        }
        pending = null;
    }
}
