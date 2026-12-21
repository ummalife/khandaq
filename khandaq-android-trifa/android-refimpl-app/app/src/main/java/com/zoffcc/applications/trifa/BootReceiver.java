/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 - 2020 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.preference.PreferenceManager;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver
{
    private static final String TAG = "trifa.BootReceiver";

    /** Whether the system lets Khandaq open itself after the phone restarts: Android 8 and 9 only. */
    static boolean opensAfterRestart(final int sdk)
    {
        return sdk < Build.VERSION_CODES.Q;
    }

    @Override
    public void onReceive(Context context, Intent intent)
    {
        // KHANDAQ (external audit: exported receivers): BOOT_COMPLETED is a protected broadcast, so
        // the guard below is what keeps this component inert for the explicit intents that reach it
        // only because it is exported. It used to be `intent.getAction().equals(...)`, which threw
        // NullPointerException on an intent with no action at all — the cheapest way for any app on
        // the device to put a crash in this app's log. Constant first, so null cannot dereference.
        if (intent != null && "android.intent.action.BOOT_COMPLETED".equals(intent.getAction()))
        {
            Log.i(TAG, "-- ON_BOOT -- :" + intent.getAction());

            try
            {
                SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
                boolean start_on_boot = settings.getBoolean("start_on_boot", false);

                // KHANDAQ (task 19C, SYS-03): Android 10 and later let no app open a screen from the background
                // (https://developer.android.com/guide/components/activities/background-starts), so Settings shows
                // the switch only below it, and a choice kept from an older Android is not tried there.
                if (start_on_boot && opensAfterRestart(Build.VERSION.SDK_INT))
                {
                    Log.i(TAG, "-- ON_BOOT -- :starting trifa ...");
                    Intent i = new Intent(context, StartMainActivityWrapper.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(i);
                    Log.i(TAG, "-- ON_BOOT -- :activity started");
                    return;
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "-- ON_BOOT -- :EE01:" + e.getMessage());
            }
            StartNotice.show(context);
        }
        else if (intent != null && Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))
        {
            // KHANDAQ (SYS-03): an update, which Google Play brings at night, ended the process and its Tox. A protected
            // broadcast too.
            StartNotice.show(context);
        }
    }
}
