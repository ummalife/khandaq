package com.zoffcc.applications.trifa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import org.khandaq.messenger.R;

import java.util.HashMap;
import java.util.Map;

/**
 * KHANDAQ (02.12.2026): one group of the app's own for its messages, requests and invitations. Android 16 gathers the
 * notifications of an app that stand outside a group, two are enough, and the one that joins loses its sound and its
 * vibration: the first message of a second chat came silent. A group with a summary is left as it is. The summary is
 * ours to take away with the last of the group, unless the person puts that one away: then the system does it. Before
 * Android 16 nothing is grouped, as it was.
 */
final class NotificationGroup
{
    private static final String TAG = "trifa.NotiGroup";

    static final String KEY = "khandaq_alerts";
    static final String SUMMARY_TAG = "khandaq_alerts_summary";
    static final int SUMMARY_ID = 20101;
    /** The system takes its time to list what was posted and to strike out what was taken away. */
    static final long SETTLE_MS = 1000L;

    private static final Object LOCK = new Object();
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    /** When the group last got a notification, and when others were taken away lately (elapsed time). */
    private static long posted_ms = -SETTLE_MS;
    private static final Map<String, Long> taken_ms = new HashMap<>();

    private NotificationGroup()
    {
    }

    private static boolean needed()
    {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA;
    }

    /** A builder on the channel, in the group unless the person made the channel one that never alerts. */
    static NotificationCompat.Builder builder(final Context context, final NotificationManager nm,
                                              final String channel_id)
    {
        final NotificationCompat.Builder b = new NotificationCompat.Builder(context, channel_id);
        final NotificationChannel channel = needed() ? nm.getNotificationChannel(channel_id) : null;
        if ((channel != null) && (channel.getImportance() >= NotificationManager.IMPORTANCE_DEFAULT))
        {
            b.setGroup(KEY);
            b.setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN);
        }
        return b;
    }

    /** Posts a notification and, after one of the group, the summary that the group stands under. */
    static void post(final Context context, final NotificationManager nm, @Nullable final String tag, final int id,
                     final Notification n)
    {
        synchronized (LOCK)
        {
            nm.notify(tag, id, n);
            if (!needed())
            {
                return;
            }
            taken_ms.remove(slot(tag, id));
            if (KEY.equals(n.getGroup()))
            {
                posted_ms = SystemClock.elapsedRealtime();
                nm.notify(SUMMARY_TAG, SUMMARY_ID, summary(context, n.getChannelId()));
            }
            else
            {
                // One of the group may have stood there.
                tidy(nm, true);
            }
        }
    }

    /** Takes a notification away, and with the last of the group the summary. */
    static void cancel(final NotificationManager nm, @Nullable final String tag, final int id)
    {
        synchronized (LOCK)
        {
            nm.cancel(tag, id);
            if (!needed())
            {
                return;
            }
            taken_ms.put(slot(tag, id), SystemClock.elapsedRealtime());
            tidy(nm, true);
        }
    }

    /** It is never shown alone and names nobody: the phone may show it where it hides what the others say. */
    private static Notification summary(final Context context, final String channel_id)
    {
        final Intent open = new Intent(context, StartMainActivityWrapper.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.setAction("com.zoffcc.applications.trifa.open_from_summary");
        open.putExtra("CLEAR_NEW_MESSAGE_NOTIFICATION", "1");
        final PendingIntent tap = PendingIntent.getActivity(context, SUMMARY_ID, open,
                                                            PendingIntent.FLAG_UPDATE_CURRENT |
                                                            PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(context, channel_id)
                .setSmallIcon(R.drawable.ic_stat_khandaq)
                .setContentTitle(context.getString(R.string.notification_app_title))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setGroup(KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setContentIntent(tap)
                .build();
    }

    /**
     * Takes the summary away when nothing of the group stands. With it the system would take whatever it finds in the
     * group, so nothing is done while something just posted may not be listed yet; then, and when something does stand,
     * one more look follows once the list has settled.
     */
    private static void tidy(final NotificationManager nm, final boolean look_again)
    {
        HANDLER.removeCallbacksAndMessages(null);
        final long now = SystemClock.elapsedRealtime();
        if (((now - posted_ms) >= SETTLE_MS) && !stands(nm, now))
        {
            nm.cancel(SUMMARY_TAG, SUMMARY_ID);
        }
        else if (look_again)
        {
            HANDLER.postDelayed(() -> {
                synchronized (LOCK)
                {
                    tidy(nm, false);
                }
            }, SETTLE_MS);
        }
    }

    /** Whether the phone shows a notification of the group, posted by this process or by an earlier one. */
    private static boolean stands(final NotificationManager nm, final long now)
    {
        taken_ms.values().removeIf(taken -> (now - taken) >= SETTLE_MS);
        try
        {
            for (final StatusBarNotification shown : nm.getActiveNotifications())
            {
                final Notification n = shown.getNotification();
                if (KEY.equals(n.getGroup()) && ((n.flags & Notification.FLAG_GROUP_SUMMARY) == 0)
                    && !taken_ms.containsKey(slot(shown.getTag(), shown.getId())))
                {
                    return true;
                }
            }
            return false;
        }
        catch (Exception e)
        {
            Log.i(TAG, "stands:EE:" + e.getMessage());
            return true;
        }
    }

    private static String slot(@Nullable final String tag, final int id)
    {
        return id + ":" + tag;
    }
}
