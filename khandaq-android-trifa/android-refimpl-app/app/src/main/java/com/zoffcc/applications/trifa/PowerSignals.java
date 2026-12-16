package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.preference.PreferenceManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.zoffcc.applications.sorm.OrmaDatabase;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_MIN_NORMAL_ITERATE_DELTA_MS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_incoming_ft_ts;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_outgoung_ft_ts;

/**
 * KHANDAQ (power, task 10, P1): what the economy mode of the tox loop (IteratePacer) learns from Android, and the
 * sleep between two tox_iterate calls that it cuts short (IterateSleeper).
 */
final class PowerSignals
{
    /** The owner's switch, on by default: a long press on Refresh in the network log turns it off and on. */
    static final String PREF_ECONOMY_LOOP = "power_economy_loop";

    static final IteratePacer pacer = new IteratePacer();
    static final IterateSleeper sleeper = new IterateSleeper();

    /** Our screens that are started; main thread only. */
    private static int started = 0;
    /** Of them, the ones that are not the chat list (MainActivity): a chat, a call, any other; main thread only. */
    private static int startedBesidesTheList = 0;
    /** Whether the chat list was alone on the screen at the last change; main thread only. */
    private static boolean onlyTheList = false;
    /** The Message table's write count at the last tick; tox thread only. */
    private static long seen_direct_message_writes = -1L;

    private PowerSignals()
    {
    }

    /** From MainApplication: the switch, the screen and our screens. */
    static void register(@NonNull final Application app)
    {
        try
        {
            pacer.setEnabled(PreferenceManager.getDefaultSharedPreferences(app).getBoolean(PREF_ECONOMY_LOOP, true));
            final PowerManager power = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (power != null)
            {
                pacer.setScreenOn(power.isInteractive(), SystemClock.elapsedRealtime());
            }
            final IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            ContextCompat.registerReceiver(app, new BroadcastReceiver()
            {
                @Override
                public void onReceive(final Context context, final Intent intent)
                {
                    final boolean on = Intent.ACTION_SCREEN_ON.equals(intent.getAction());
                    pacer.setScreenOn(on, SystemClock.elapsedRealtime());
                    if (on)
                    {
                        sleeper.wake();
                    }
                }
            }, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        }
        catch (Exception e)
        {
            // Without these signals the pacer stays as it starts: screen on, app in the background.
            HelperGeneric.logI("PowerSignals", "register:EE:" + e.getMessage());
        }
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityStarted(@NonNull final Activity a)
            {
                if (!isTheList(a))
                {
                    startedBesidesTheList++;
                }
                if (started++ == 0)
                {
                    pacer.setUiVisible(true, SystemClock.elapsedRealtime());
                    sleeper.wake();
                }
                onlyTheListChanged();
            }

            @Override
            public void onActivityStopped(@NonNull final Activity a)
            {
                if (!isTheList(a))
                {
                    startedBesidesTheList = Math.max(0, startedBesidesTheList - 1);
                }
                started = Math.max(0, started - 1);
                if (started == 0)
                {
                    pacer.setUiVisible(false, SystemClock.elapsedRealtime());
                }
                onlyTheListChanged();
            }

            @Override
            public void onActivityCreated(@NonNull final Activity a, @Nullable final Bundle b)
            {
            }

            @Override
            public void onActivityResumed(@NonNull final Activity a)
            {
            }

            @Override
            public void onActivityPaused(@NonNull final Activity a)
            {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull final Activity a, @NonNull final Bundle b)
            {
            }

            @Override
            public void onActivityDestroyed(@NonNull final Activity a)
            {
            }
        });
    }

    /** The chat list: the main screen (MainActivity with AirFragment); every chat opens in a screen of its own. */
    static boolean isTheList(@NonNull final Activity a)
    {
        return a instanceof MainActivity;
    }

    /**
     * KHANDAQ (PWR-01, inbox #87): the chat list alone on the screen may take the economy pace; a chat or any other
     * screen of ours that opens ends it at once. Main thread only.
     */
    private static void onlyTheListChanged()
    {
        final boolean only = (started > 0) && (startedBesidesTheList == 0);
        pacer.setOnlyTheList(only, SystemClock.elapsedRealtime());
        if (onlyTheList && !only)
        {
            sleeper.wake();
        }
        onlyTheList = only;
    }

    /** An event that wants the tox loop at full speed now. Any thread. */
    static void wake(@NonNull final IteratePacer.Wake why)
    {
        pacer.wake(why, SystemClock.elapsedRealtime());
        sleeper.wake();
    }

    /** The owner's switch: flips it, keeps it, and says what it is now. */
    static boolean toggle_economy_loop(@NonNull final Context context)
    {
        final boolean on = !pacer.isEnabled();
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(PREF_ECONOMY_LOOP, on).apply();
        pacer.setEnabled(on);
        sleeper.wake();
        NetworkDiagnosticsLog.log("power", "economy_loop=" + (on ? "on" : "off"));
        return on;
    }

    /** The sleep before the next tox_iterate. Tox thread only. */
    static long iterate_sleep_ms()
    {
        final long now = System.currentTimeMillis();
        final IteratePacer.Facts f = new IteratePacer.Facts();
        f.groupAudio = Callstate.audio_group_active || Callstate.audio_ngc_group_active;
        f.callActive = (Callstate.state != 0) || f.groupAudio;
        f.fastGroups = HelperGroup.needs_fast_group_iterate();
        f.sinceOutgoingFileMs = since(global_last_activity_outgoung_ft_ts, now);
        f.sinceIncomingFileMs = since(global_last_activity_incoming_ft_ts, now);
        f.sinceGroupFileSentMs = since(NgcGroupFileTransfer.lastPacketSentAtMs(), now);
        f.sending = now < TrifaToxService.outbox_gate.sendingUntilMs();
        final long writes = OrmaDatabase.direct_message_writes.get();
        f.messagesWritten = writes != seen_direct_message_writes;
        seen_direct_message_writes = writes;
        f.toxIntervalMs = Math.max(TOX_MIN_NORMAL_ITERATE_DELTA_MS, MainActivity.tox_iteration_interval());
        return pacer.sleepMs(f, SystemClock.elapsedRealtime());
    }

    /** Milliseconds since a timestamp of the file transfers, -1 when there is none; a clock set back counts as now. */
    static long since(final long timestampMs, final long nowMs)
    {
        return (timestampMs > -1L) ? Math.max(0L, nowMs - timestampMs) : -1L;
    }

    /** For the network log. */
    static String describe()
    {
        return pacer.describe() + " outbox_idle=" + TrifaToxService.outbox_gate.isIdle();
    }
}
