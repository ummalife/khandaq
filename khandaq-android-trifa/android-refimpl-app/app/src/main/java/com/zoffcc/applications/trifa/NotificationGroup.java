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

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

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
    /** The list of the phone follows what the app does with a delay: it is looked at again after this time. */
    static final long SETTLE_MS = 1000L;
    /** For this long what this process did itself counts for more than that list. */
    static final long TRUST_MS = 10_000L;

    private static final Object LOCK = new Object();
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    /** What this process put into the group and the phone was not seen to list yet, with the elapsed time. */
    private static final Map<String, Long> posted_ms = new HashMap<>();
    /** What this process took out of the group, with the elapsed time: the phone may still list it. */
    private static final Map<String, Long> taken_ms = new HashMap<>();

    private NotificationGroup()
    {
    }

    private static boolean needed()
    {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA;
    }

    /** At the start of the app: a process may have ended after it took the last one away and before the summary. */
    static void start(final Context context)
    {
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (needed() && (nm != null))
        {
            HANDLER.postDelayed(() -> look(nm), SETTLE_MS);
        }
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
            // KHANDAQ (task 18, A10): in the second space under its own tag, private, on a channel of its own (9.2).
            final boolean space = SpaceNotifications.applies();
            nm.notify(SpaceNotifications.tag(tag), id, SpaceNotifications.forSpace(context, n, false));
            if (!needed() || space)
            {
                return;
            }
            final String slot = slot(tag, id);
            if (KEY.equals(n.getGroup()))
            {
                taken_ms.remove(slot);
                posted_ms.put(slot, SystemClock.elapsedRealtime());
                nm.notify(SUMMARY_TAG, SUMMARY_ID, summary(context, n.getChannelId()));
            }
            else
            {
                // One of the group may have stood there.
                taken(nm, slot);
            }
        }
    }

    /** Takes a notification away, and with the last of the group the summary. */
    static void cancel(final NotificationManager nm, @Nullable final String tag, final int id)
    {
        synchronized (LOCK)
        {
            nm.cancel(SpaceNotifications.tag(tag), id);
            if (needed())
            {
                taken(nm, slot(tag, id));
            }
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
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setGroup(KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setContentIntent(tap)
                .build();
    }

    private static void taken(final NotificationManager nm, final String slot)
    {
        posted_ms.remove(slot);
        taken_ms.put(slot, SystemClock.elapsedRealtime());
        tidy(nm);
    }

    private static void look(final NotificationManager nm)
    {
        synchronized (LOCK)
        {
            tidy(nm);
        }
    }

    /**
     * Takes the summary away when nothing of the group stands. With it the system would take whatever it finds in the
     * group, so what this process has just posted stands though the phone does not list it yet, and what it has just
     * taken away does not though the phone lists it still. As long as the list is behind, it is looked at again: what
     * the person put away may be in it too.
     */
    private static void tidy(final NotificationManager nm)
    {
        HANDLER.removeCallbacksAndMessages(null);
        final Set<String> listed;
        try
        {
            listed = listed(nm);
        }
        catch (Exception e)
        {
            Log.i(TAG, "tidy:EE:" + e.getMessage());
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        posted_ms.keySet().removeAll(listed);
        posted_ms.values().removeIf(posted -> (now - posted) >= TRUST_MS);
        taken_ms.values().removeIf(taken -> (now - taken) >= TRUST_MS);
        if (posted_ms.isEmpty() && taken_ms.keySet().containsAll(listed))
        {
            nm.cancel(SUMMARY_TAG, SUMMARY_ID);
        }
        else if (!posted_ms.isEmpty() || !Collections.disjoint(listed, taken_ms.keySet()))
        {
            HANDLER.postDelayed(() -> look(nm), SETTLE_MS);
        }
    }

    /** What the phone lists of the group, without the summary: posted by this process or by an earlier one. */
    private static Set<String> listed(final NotificationManager nm)
    {
        final Set<String> slots = new HashSet<>();
        for (final StatusBarNotification shown : nm.getActiveNotifications())
        {
            final Notification n = shown.getNotification();
            if (KEY.equals(n.getGroup()) && ((n.flags & Notification.FLAG_GROUP_SUMMARY) == 0))
            {
                slots.add(slot(shown.getTag(), shown.getId()));
            }
        }
        return slots;
    }

    private static String slot(@Nullable final String tag, final int id)
    {
        return id + ":" + tag;
    }
}
