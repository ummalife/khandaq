package com.zoffcc.applications.trifa;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.khandaq.messenger.KhandaqPush;
import org.khandaq.messenger.R;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

/**
 * KHANDAQ (SYS-03; docs/DESIGN-start-without-screen.md 3 and 9): asks a person to open Khandaq after an update and after
 * a restart of the phone, where Khandaq cannot start by itself (StartGate) or its start by itself brought no Tox
 * (ToxStart): without this nobody knew that no message and no call came in any more. It is silent, names nobody and
 * goes at the first screen of ours, the PIN's too.
 */
final class StartNotice
{
    private static final String TAG = "trifa.StartNotice";
    static final String NOTIFICATION_TAG = "khandaq_open_again";
    static final int NOTIFICATION_ID = 1;
    private static final int REQUEST_OPEN = 20102;

    /** Whether one may stand, of this process or of one before it; main thread only. */
    private static boolean mayStand = true;

    private StartNotice()
    {
    }

    /** The person is asked to open Khandaq when {@code row} asks (StartGate.Row.asks). */
    static void show(@NonNull final Context context, @NonNull final StartGate.Row row)
    {
        try
        {
            Log.i(TAG, "not started since a restart or an update: " + row);
            final NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (!row.asks || (nm == null) || !WakePush.notificationsWanted(context))
            {
                return;
            }
            final Intent open = new Intent(context, StartMainActivityWrapper.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            final PendingIntent tap = PendingIntent.getActivity(context, REQUEST_OPEN, open,
                                                                PendingIntent.FLAG_UPDATE_CURRENT |
                                                                PendingIntent.FLAG_IMMUTABLE);
            final String text = context.getString(R.string.notification_open_to_receive);
            // The channel of "A contact is trying to reach you" (WakePush); the service's own is one many people hide.
            final NotificationCompat.Builder b = NotificationGroup.builder(context, nm,
                                                                           KhandaqPush.FCM_WAKE_CHANNEL_ID);
            b.setSmallIcon(R.drawable.ic_stat_khandaq);
            b.setContentTitle(context.getString(R.string.notification_app_title));
            b.setContentText(text);
            // Whole where one line cuts it.
            b.setStyle(new NotificationCompat.BigTextStyle().bigText(text));
            b.setSilent(true);
            b.setAutoCancel(true);
            b.setContentIntent(tap);
            NotificationGroup.post(context, nm, NOTIFICATION_TAG, NOTIFICATION_ID, b.build());
            mayStand = true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "show:EE:" + e.getMessage());
        }
    }

    /** A screen of ours is open. */
    static void opened(@NonNull final Context context)
    {
        if (!mayStand)
        {
            return;
        }
        mayStand = false;
        try
        {
            final NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm != null)
            {
                NotificationGroup.cancel(nm, NOTIFICATION_TAG, NOTIFICATION_ID);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "opened:EE:" + e.getMessage());
        }
    }
}
