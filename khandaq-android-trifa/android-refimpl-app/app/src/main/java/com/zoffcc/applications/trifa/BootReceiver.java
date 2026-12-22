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
import android.util.Log;

import androidx.annotation.Nullable;

public class BootReceiver extends BroadcastReceiver
{
    private static final String TAG = "trifa.BootReceiver";

    @Override
    public void onReceive(Context context, Intent intent)
    {
        final ToxStart.Why why = why(intent);
        if (why == null)
        {
            return;
        }
        Log.i(TAG, "-- ON_BOOT -- :" + intent.getAction());
        // KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, sections 2 and 6, commit 8): Khandaq starts by itself
        // where the gate lets it, at once, here in onReceive: from the background Android lets a service into the
        // foreground only for a few seconds after these broadcasts. Where it does not, or the system refuses, the person
        // is asked to open Khandaq, or nothing. Android 8 and 9 no longer open a screen after a restart: Khandaq starts
        // by itself there too.
        try
        {
            final StartGate.Row row = StartGate.row(StartGate.read(context, why));
            Log.i(TAG, "after " + why + ": " + row);
            if (row == StartGate.Row.START && ToxStart.ask(context, why))
            {
                return;
            }
            StartNotice.show(context, row);
        }
        catch (Exception e)
        {
            Log.i(TAG, "-- ON_BOOT -- :EE01:" + e.getMessage());
        }
    }

    /**
     * Why Khandaq would start: after a restart or an update; null for any other intent. KHANDAQ (external audit:
     * exported receivers): both are protected broadcasts, so this guard is what keeps this component inert for the
     * explicit intents that reach it only because it is exported. It used to be `intent.getAction().equals(...)`, which
     * threw NullPointerException on an intent with no action at all, the cheapest way for any app on the device to put
     * a crash in this app's log. Constant first, so null cannot dereference.
     */
    @Nullable
    static ToxStart.Why why(@Nullable final Intent intent)
    {
        if (intent == null)
        {
            return null;
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()))
        {
            return ToxStart.Why.RESTART;
        }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))
        {
            return ToxStart.Why.UPDATE;
        }
        return null;
    }
}
