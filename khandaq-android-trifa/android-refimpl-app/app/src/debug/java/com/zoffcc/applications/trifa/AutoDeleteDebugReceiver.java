package com.zoffcc.applications.trifa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.khandaq.messenger.BuildConfig;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): debug builds only. Sets the auto-delete timer of a chat with a person, or
 * our own timer in a group, from adb, for the walks by hand with periods the app does not offer (the wire takes whole
 * minutes):
 *
 * <pre>adb shell am broadcast -n com.khandaq.messenger/com.zoffcc.applications.trifa.AutoDeleteDebugReceiver \
 *     -a org.khandaq.qa.AUTO_DELETE --es pubkey KEY --el seconds 120
 * adb shell am broadcast ... -a org.khandaq.qa.AUTO_DELETE --es group GROUP_ID --el seconds 120</pre>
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
        final String group = intent.getStringExtra("group");
        final long seconds = intent.getLongExtra("seconds", -1L);
        final String chat = pubkey != null ? pubkey : group;
        if (chat == null || chat.length() != 64 || (pubkey != null && group != null)
            || (seconds != 0 && !AutoDelete.validPeriod(seconds)))
        {
            Log.i(TAG, "refused: a person's key or a group's id of 64 hexadecimal digits, and 0 or a valid period");
            return;
        }
        final PendingResult result = goAsync();
        new Thread(() -> {
            try
            {
                if (group != null)
                {
                    final String line = AutoDeleteGroup.setOwn(group.toLowerCase(java.util.Locale.ROOT), seconds,
                                                               false);
                    Log.i(TAG, "group: own " + seconds + " s: line=" + line);
                    return;
                }
                final AutoDelete.Outcome o = AutoDeleteFriend.change(pubkey.toUpperCase(java.util.Locale.ROOT),
                                                                     seconds, false);
                Log.i(TAG, "set " + seconds + " s: line=" + o.line + " sends=" + o.sends + " held=" + o.held);
            }
            catch (AutoDeleteBook.NotRead e)
            {
                // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a timer that does not read is not changed.
                Log.i(TAG, "refused: the timer did not read");
            }
            finally
            {
                result.finish();
            }
        }, "kq-autodelete-debug").start();
    }
}
