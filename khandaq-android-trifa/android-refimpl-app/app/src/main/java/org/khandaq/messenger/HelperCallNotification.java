package org.khandaq.messenger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;

import com.zoffcc.applications.trifa.CallingActivity;
import com.zoffcc.applications.trifa.StartMainActivityWrapper;

/** Heads-up / full-screen incoming call alert when the app is in background. */
public final class HelperCallNotification {
    private static final String TAG = "KhandaqCallNoti";
    public static final int INCOMING_CALL_NOTIFICATION_ID = 886681;
    public static final String ACTION_DECLINE = "org.khandaq.messenger.DECLINE_INCOMING_CALL";
    /** Set on the CallingActivity intent when launched from the notification's "Accept" action. */
    public static final String EXTRA_ACCEPT_NOW = "khandaq_accept_now";

    private HelperCallNotification() {}

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                KhandaqPush.INCOMING_CALL_CHANNEL_ID,
                context.getString(R.string.notification_channel_incoming_call),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(context.getString(R.string.notification_channel_incoming_call_desc));
        channel.enableVibration(true);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        Uri ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        channel.setSound(ringtone, attrs);
        nm.createNotificationChannel(channel);
    }

    public static void show(Context context, String callerName, boolean videoCall) {
        ensureChannel(context);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        if (asCall(Build.VERSION.SDK_INT) && post(nm, context, callerName, videoCall, true)) {
            return;
        }
        if (post(nm, context, callerName, videoCall, false)) {
            return;
        }
        try {
            Intent fallback = new Intent(context, StartMainActivityWrapper.class);
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(fallback);
        } catch (Exception e) {
            Log.w(TAG, "fallback start failed: " + e.getMessage());
        }
    }

    private static boolean post(NotificationManager nm, Context context, String callerName, boolean videoCall,
                                boolean asCall) {
        try {
            // KHANDAQ (task 18, A10): in the second space private on the lock screen, under its own tag (9.2, 9.4).
            nm.notify(com.zoffcc.applications.trifa.SpaceNotifications.tag(null), INCOMING_CALL_NOTIFICATION_ID,
                      com.zoffcc.applications.trifa.SpaceNotifications.forSpace(
                              context, notification(context, callerName, videoCall, asCall), true));
            Log.i(TAG, "incoming call notification shown");
            return true;
        } catch (Exception e) {
            Log.w(TAG, "notify failed: " + e.getMessage());
            return false;
        }
    }

    /**
     * KHANDAQ (02.12.2026): whether the system knows the form of a call (Android 12). Android 16 gathers the
     * notifications of an app that stand outside a group, and the one that joins loses its sound, its vibration and the
     * full screen: beside an unread message a call came silent and left the screen dark. A call in its own form is left
     * alone.
     */
    static boolean asCall(int sdk) {
        return sdk >= Build.VERSION_CODES.S;
    }

    static Notification notification(Context context, String callerName, boolean videoCall, boolean asCall) {
        String title = context.getString(R.string.notification_incoming_call_title);
        String caller = (callerName != null && !callerName.isEmpty())
                ? callerName
                : context.getString(R.string.notification_incoming_call_unknown);
        String video = videoCall ? " · " + context.getString(R.string.notification_incoming_call_video) : "";

        Intent callIntent = new Intent(context, CallingActivity.class);
        callIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent fullScreenPendingIntent = PendingIntent.getActivity(
                context, 0, callIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent declineIntent = new Intent(context, IncomingCallReceiver.class);
        declineIntent.setAction(ACTION_DECLINE);
        PendingIntent declinePendingIntent = PendingIntent.getBroadcast(
                context, 1, declineIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        // KHANDAQ (answerability fix): an "Accept" action so the callee can answer straight from the
        // heads-up notification even when the full-screen call screen didn't front (USE_FULL_SCREEN_INTENT
        // not granted on Android 14+). Opens CallingActivity flagged to auto-answer.
        Intent acceptIntent = new Intent(context, CallingActivity.class);
        acceptIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        acceptIntent.putExtra(EXTRA_ACCEPT_NOW, true);
        PendingIntent acceptPendingIntent = PendingIntent.getActivity(
                context, 2, acceptIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean useFullScreen = true;
        if (Build.VERSION.SDK_INT >= 34) {
            NotificationManager nmCheck = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nmCheck != null && !nmCheck.canUseFullScreenIntent()) {
                useFullScreen = false;
                Log.w(TAG, "USE_FULL_SCREEN_INTENT not granted — enable in app notification settings");
            }
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, KhandaqPush.INCOMING_CALL_CHANNEL_ID)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setContentIntent(fullScreenPendingIntent);

        if (asCall) {
            // The call form is refused without a full screen. Where the person has not allowed one, the system takes
            // it out and keeps the notification over the screen instead.
            Person person = new Person.Builder().setName(caller).build();
            builder.setSmallIcon(R.drawable.ic_stat_khandaq)
                    .setContentTitle(caller)
                    .setContentText(title + video)
                    .setStyle(NotificationCompat.CallStyle
                            .forIncomingCall(person, declinePendingIntent, acceptPendingIntent)
                            .setIsVideo(videoCall))
                    .setFullScreenIntent(fullScreenPendingIntent, true);
        } else {
            builder.setSmallIcon(R.drawable.ic_stat_khandaq)
                    .setContentTitle(title)
                    .setContentText(caller + video)
                    .addAction(0, context.getString(R.string.notification_incoming_call_accept), acceptPendingIntent)
                    .addAction(0, context.getString(R.string.notification_incoming_call_decline),
                               declinePendingIntent);
            if (useFullScreen) {
                builder.setFullScreenIntent(fullScreenPendingIntent, true);
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return builder.build();
    }

    public static void cancel(Context context) {
        if (context == null) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(com.zoffcc.applications.trifa.SpaceNotifications.tag(null), INCOMING_CALL_NOTIFICATION_ID);
            }
        } catch (Exception ignored) {
        }
    }
}
