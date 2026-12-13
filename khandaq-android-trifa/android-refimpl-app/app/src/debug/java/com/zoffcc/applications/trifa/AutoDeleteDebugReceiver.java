package com.zoffcc.applications.trifa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.khandaq.messenger.BuildConfig;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): debug builds only. Sets the auto-delete timer of a chat with a person from
 * adb, for the walks by hand before the row of the chat comes, and for periods the app does not offer (the wire takes
 * whole minutes):
 *
 * <pre>adb shell am broadcast -n com.khandaq.messenger/com.zoffcc.applications.trifa.AutoDeleteDebugReceiver \
 *     -a org.khandaq.qa.AUTO_DELETE --es pubkey KEY --el seconds 120</pre>
 *
 * The class and its receiver live in the debug source set alone: a release build has neither
 * (AutoDeleteDebugHookTest).
 */
public class AutoDeleteDebugReceiver extends BroadcastReceiver
{
    private static final String TAG = "trifa.AutoDeleteDebug";
    public static final String ACTION = "org.khandaq.qa.AUTO_DELETE";

    @Override
    public void onReceive(final Context context, final Intent intent)
    {
        if (!BuildConfig.DEBUG || intent == null || !ACTION.equals(intent.getAction()))
        {
            return;
        }
        final String pubkey = intent.getStringExtra("pubkey");
        final long seconds = intent.getLongExtra("seconds", -1L);
        if (pubkey == null || pubkey.length() != 64 || (seconds != 0 && !AutoDelete.validPeriod(seconds)))
        {
            Log.i(TAG, "refused: a person's key of 64 hexadecimal digits and 0 or a valid period are needed");
            return;
        }
        final PendingResult result = goAsync();
        new Thread(() -> {
            try
            {
                final AutoDelete.Outcome o = AutoDeleteFriend.change(pubkey.toUpperCase(java.util.Locale.ROOT),
                                                                     seconds, false);
                Log.i(TAG, "set " + seconds + " s: line=" + o.line + " sends=" + o.sends + " held=" + o.held);
            }
            finally
            {
                result.finish();
            }
        }, "kq-autodelete-debug").start();
    }
}
