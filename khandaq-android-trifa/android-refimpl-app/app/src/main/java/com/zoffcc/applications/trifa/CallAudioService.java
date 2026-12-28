/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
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

import org.khandaq.messenger.R;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.widget.RemoteViews;

import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.nativeaudio.NativeAudio;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import static com.zoffcc.applications.trifa.CallingActivity.stop_active_call;
import static com.zoffcc.applications.trifa.CallingActivity.trifa_is_MicrophoneMute;
import static com.zoffcc.applications.trifa.HelperFriend.main_get_friend;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.drawableToBitmap;
import static com.zoffcc.applications.trifa.HelperGeneric.get_vfs_image_filename_friend_avatar;
import static com.zoffcc.applications.trifa.HelperGeneric.put_vfs_image_on_imageview_real_remoteviews;
import static com.zoffcc.applications.trifa.MainActivity.audio_manager_s;
import static com.zoffcc.applications.trifa.MainActivity.toxav_call_control;
import static com.zoffcc.applications.trifa.TrifaToxService.wakeup_tox_thread;

public class CallAudioService extends Service
{
    /** KHANDAQ (task 18, A8): the second space's preferences and folders, while this process runs it (Spaces.wrap). */
    @Override
    protected void attachBaseContext(final android.content.Context base)
    {
        super.attachBaseContext(Spaces.wrap(base));
    }

    static final String TAG = "trifa.GAService";
    static int ONGOING_CALL_AUDIO_NOTIFICATION_ID = 886614;
    public static final String ACTION_MUTE = "com.zoffcc.applications.trifa.ACTION_MUTE";
    public static final String ACTION_STOP = "com.zoffcc.applications.trifa.ACTION_STOP";
    public static final int ACTION_MUTE_ID = 112128;
    public static final int ACTION_STOP_ID = 112129;
    static boolean running = false;
    static Thread GAThread = null;
    static NotificationManager nm3 = null;
    static CallAudioService ga_service = null;
    static int activity_state = 0;
    static notification_and_builder noti_and_builder = null;
    static RemoteViews views = null;
    static RemoteViews bigViews = null;
    static RemoteViews status_bar_album_art = null;
    static Context context_gas_static = null;
    static long chronometer_base = 0;
    static long chronometer_base2 = 0;

    static final int GAS_PAUSED = 0;
    static final int GAS_PLAYING = 1;
    static int global_gas_status = 0;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId)
    {
        Log.i(TAG, "onStartCommand");

        try
        {
            // update the notification text
            // KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.4): the app's name for the person where the level keeps them to
            // the call (SpaceCalls.ongoingHidesPerson): in the main space, where it is public on the device's lock
            // screen, a call that came in at No sender name and at Off; in the second space any call at those levels.
            final String person = SpaceCalls.ongoingHidesPerson(this, HelperCall.callCameIn())
                                  ? getString(R.string.notification_app_title) : "" + Callstate.friend_alias_name;
            views.setTextViewText(R.id.status_bar_artist_name, person); // bold
            bigViews.setTextViewText(R.id.status_bar_artist_name, person); // bold
            noti_and_builder.n = noti_and_builder.b.build();
            nm3.notify(ONGOING_CALL_AUDIO_NOTIFICATION_ID, noti_and_builder.n);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        return START_NOT_STICKY;
    }

    /**
     * KHANDAQ (calls, 27.11): the types the service of a call runs as. With the microphone among them, Android 11 and
     * later go on giving the call the microphone when the app goes to the background (the power button, another
     * app); as a special use service only, the call recorded silence there and the other side stopped hearing you.
     * The microphone type needs the microphone permission (Android 14 refuses the service without it), so without
     * it the service stays what it was.
     */
    @SuppressLint("InlinedApi") // sdk is the version of the phone
    static int foregroundServiceTypes(final int sdk, final boolean microphoneGranted)
    {
        int type = 0;
        if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        }
        if ((sdk >= Build.VERSION_CODES.R) && microphoneGranted)
        {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        return type;
    }

    @Override
    public void onCreate()
    {
        Log.i(TAG, "onCreate");
        // serivce is created ---
        super.onCreate();

        ga_service = this;

        global_gas_status = GAS_PLAYING;

        context_gas_static = this;

        nm3 = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        noti_and_builder = buildNotification(global_gas_status);
        final int types = foregroundServiceTypes(Build.VERSION.SDK_INT, HelperCall.hasMicrophonePermission(this));
        final int typesWithoutMicrophone = foregroundServiceTypes(Build.VERSION.SDK_INT, false);
        try
        {
            ServiceCompat.startForeground(this, ONGOING_CALL_AUDIO_NOTIFICATION_ID, noti_and_builder.n, types);
        }
        catch (RuntimeException e)
        {
            if (types == typesWithoutMicrophone)
            {
                throw e;
            }
            // KHANDAQ (calls, 27.11): Android 14 refuses the microphone type when the app may not take the
            // microphone at this moment; the call goes on with the service it had before.
            Log.i(TAG, "onCreate:startForeground:microphone type refused:" + e);
            ServiceCompat.startForeground(this, ONGOING_CALL_AUDIO_NOTIFICATION_ID, noti_and_builder.n,
                                          typesWithoutMicrophone);
        }

        Log.i(TAG, "onCreate:thread:1");

        running = true;
        GAThread = new Thread()
        {
            @Override
            public void run()
            {
                Log.i(TAG, "GAThread:starting");
                activity_state = 1;
                wakeup_tox_thread();

                try
                {
                    this.setName("t_va_call_play");
                    android.os.Process.setThreadPriority(Thread.MAX_PRIORITY);
                    // android.os.Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    Log.i(TAG, "Videocall_audio_play_thread_service:starting ...");
                    running = true;
                    // KHANDAQ (calls, 30.11): every 10 ms, everything the JNI ring holds goes on to the native
                    // playout, 10 ms at a time; the speaker pulls from there at its own pace, and plays silence
                    // itself when nothing has come. This thread used to set the speaker's clock: one player buffer
                    // per round, 40 ms of zeros sent in when it was 1 ms late, the whole buffer lost when early.
                    final CallAudioPump.Source source = ms -> MainActivity.jni_iterate_videocall_audio(
                            0, ms, NativeAudio.channel_count, NativeAudio.sampling_rate, 0);

                    while (running)
                    {
                        final long d1 = SystemClock.uptimeMillis();
                        CallAudioPump.drain(source);
                        final int delta = (int) (SystemClock.uptimeMillis() - d1);
                        Thread.sleep(Math.max(1, CallAudioPump.CHUNK_MS - delta));
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                Log.i(TAG, "GAThread:finished");
                activity_state = 0;
            }
        };

        Log.i(TAG, "onCreate:thread:2");
        GAThread.start();
        Log.i(TAG, "onCreate:thread:3");
    }

    @Override
    public boolean onUnbind(Intent intent)
    {
        Log.i(TAG, "onUnbind");
        noti_and_builder.n.flags = Notification.FLAG_ONGOING_EVENT;

        return super.onUnbind(intent);
    }

    @Override
    public void unbindService(ServiceConnection conn)
    {
        Log.i(TAG, "unbindService");
        super.unbindService(conn);
    }

    @Override
    public void onDestroy()
    {
        Log.i(TAG, "onDestroy");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent)
    {
        Log.i(TAG, "onBind");
        return null;
    }

    static class notification_and_builder
    {
        Notification n;
        NotificationCompat.Builder b;
    }

    private notification_and_builder buildNotification(int playbackStatus)
    {
        notification_and_builder nb = new notification_and_builder();

        views = new RemoteViews(getPackageName(), R.layout.gas_status_bar);
        bigViews = new RemoteViews(getPackageName(), R.layout.gas_status_bar_expanded);

        views.setChronometer(R.id.status_bar_chrono1, SystemClock.elapsedRealtime(), null, true);
        bigViews.setChronometer(R.id.status_bar_chrono2, SystemClock.elapsedRealtime(), null, true);

        chronometer_base = 0;
        chronometer_base2 = SystemClock.elapsedRealtime();

        Drawable d_mute = new IconicsDrawable(this).icon(GoogleMaterial.Icon.gmd_mic).backgroundColor(
                Color.TRANSPARENT).sizeDp(50);

        Drawable d_stop = new IconicsDrawable(this).icon(GoogleMaterial.Icon.gmd_stop).backgroundColor(
                Color.TRANSPARENT).sizeDp(50);

        try
        {
            views.setImageViewBitmap(R.id.status_bar_play, drawableToBitmap(d_mute));
            bigViews.setImageViewBitmap(R.id.status_bar_play, drawableToBitmap(d_mute));
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            views.setImageViewBitmap(R.id.status_bar_stop, drawableToBitmap(d_stop));
            bigViews.setImageViewBitmap(R.id.status_bar_stop, drawableToBitmap(d_stop));
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }


        // *************
        // *************
        // *************
        Intent stopIntent = new Intent(this, ButtonReceiver.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent playPendingIntent = PendingIntent.getBroadcast(this, ACTION_STOP_ID, stopIntent,
                                                                     PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.status_bar_stop, playPendingIntent);
        bigViews.setOnClickPendingIntent(R.id.status_bar_stop, playPendingIntent);
        // *************
        // *************
        // *************
        Intent pauseIntent = new Intent(this, ButtonReceiver.class);
        pauseIntent.setAction(ACTION_MUTE);
        PendingIntent pausePendingIntent = PendingIntent.getBroadcast(this, ACTION_MUTE_ID, pauseIntent,
                                                                      PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.status_bar_play, pausePendingIntent);
        bigViews.setOnClickPendingIntent(R.id.status_bar_play, pausePendingIntent);
        // *************
        // *************
        // *************

        views.setTextViewText(R.id.status_bar_artist_name, "...");
        bigViews.setTextViewText(R.id.status_bar_artist_name, "...");

        // KHANDAQ (testers' ideas, 0.2.67): the words in the four languages and without "Tox". TalkBack names the two
        // buttons by what they do in a call, the microphone and End, not by the pause and stop of the shared layout.
        final String call_title = getString(R.string.notification_call_title);
        views.setTextViewText(R.id.status_bar_track_name, call_title); // bold
        bigViews.setTextViewText(R.id.status_bar_track_name, call_title); // bold
        for (final RemoteViews shown : new RemoteViews[]{views, bigViews})
        {
            shown.setContentDescription(R.id.status_bar_play, getString(R.string.air_call_mic));
            shown.setContentDescription(R.id.status_bar_stop, getString(R.string.air_call_end));
        }

        NotificationCompat.Builder b;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
        {
            b = new NotificationCompat.Builder(this, CallingActivity.channelId);
        }
        else
        {
            b = new NotificationCompat.Builder(this);
        }

        b.setContentTitle("...");
        b.setShowWhen(false);
        b.setStyle(new androidx.media.app.NotificationCompat.MediaStyle());
        // KHANDAQ (task 56, APP-15): the app's mark in the accent, as a message's notification (HelperMsgNotification).
        b.setColor(AirUi.color(this, R.color.kq_accent));
        b.setSmallIcon(R.drawable.ic_stat_khandaq); // KHANDAQ: monochrome silhouette, not the square launcher icon
        b.setLargeIcon((Bitmap) null);
        b.setContentText(getString(R.string.notification_call_text));
        b.setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
        // KHANDAQ (SEC-05, A4; docs/DESIGN-spaces.md 9.2): in the second space private on the device's lock screen,
        // "Khandaq", "Call in progress" there, on the call's own channel.
        SpaceNotifications.underWay(this, b, R.string.notification_call_text);
        b.setAutoCancel(false);
        b.setOngoing(true);
        b.setLocalOnly(true);
        b.setCustomContentView(views);
        b.setCustomBigContentView(bigViews);

        Intent notificationIntent = new Intent(this, CallingActivity.class);
        notificationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE);

        b.setContentIntent(pendingIntent);

        Notification n = b.build();
        nb.b = b;
        nb.n = n;

        try
        {
            final Drawable d1 = new IconicsDrawable(this).icon(GoogleMaterial.Icon.gmd_face).color(
                    getResources().getColor(R.color.colorPrimaryDark)).sizeDp(200);

            views.setImageViewBitmap(R.id.status_bar_album_art, drawableToBitmap(d1));
            bigViews.setImageViewBitmap(R.id.status_bar_album_art, drawableToBitmap(d1));

            String fname = get_vfs_image_filename_friend_avatar(
                    tox_friend_by_public_key__wrapper(Callstate.friend_pubkey));

            // KHANDAQ (SEC-05, A4; docs/DESIGN-spaces.md 9.4): no photo where the notification names nobody, the face
            // above stays.
            if ((fname != null) && !SpaceCalls.ongoingHidesPerson(this, HelperCall.callCameIn()))
            {
                put_vfs_image_on_imageview_real_remoteviews(this, n, ONGOING_CALL_AUDIO_NOTIFICATION_ID,
                                                            R.id.status_bar_album_art, views, d1, fname, false, true,
                                                            main_get_friend(tox_friend_by_public_key__wrapper(
                                                                    Callstate.friend_pubkey)));
                put_vfs_image_on_imageview_real_remoteviews(this, n, ONGOING_CALL_AUDIO_NOTIFICATION_ID,
                                                            R.id.status_bar_album_art, bigViews, d1, fname, false, true,
                                                            main_get_friend(tox_friend_by_public_key__wrapper(
                                                                    Callstate.friend_pubkey)));
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "EEE:" + e.getMessage());
        }

        return nb;
    }

    private static void removeNotification()
    {
        try
        {
            nm3.cancel(ONGOING_CALL_AUDIO_NOTIFICATION_ID);
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
    }

    public static void stop_me(boolean cancel_toxav_call)
    {
        running = false;
        try
        {
            if (GAThread != null)
            {
                // KHANDAQ (ANR, 2026-08-26): stop_me() takes the same path, a join with a time limit.
                GAThread.join(HelperGeneric.AUDIO_THREAD_JOIN_TIMEOUT_MS);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            ga_service.stopForeground(true);
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }

        try
        {
            ga_service.stopSelf();
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }

        ga_service = null;

        removeNotification();

        if (cancel_toxav_call)
        {
            try
            {
                toxav_call_control(tox_friend_by_public_key__wrapper(Callstate.friend_pubkey),
                                   ToxVars.TOXAV_CALL_CONTROL.TOXAV_CALL_CONTROL_CANCEL.value);
            }
            catch (Exception e2)
            {
                e2.printStackTrace();
            }
        }

        try
        {
            stop_active_call();
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }
    }

    static void do_mute()
    {
        try
        {
            // update the notification
            noti_and_builder.n = noti_and_builder.b.build();

            Drawable d_mute = new IconicsDrawable(context_gas_static).icon(
                    GoogleMaterial.Icon.gmd_mic_off).backgroundColor(Color.TRANSPARENT).sizeDp(50);

            try
            {
                if (trifa_is_MicrophoneMute)
                {
                    audio_manager_s.setMicrophoneMute(false);
                    trifa_is_MicrophoneMute = false;
                    d_mute = new IconicsDrawable(context_gas_static).icon(GoogleMaterial.Icon.gmd_mic).backgroundColor(
                            Color.TRANSPARENT).sizeDp(50);

                }
                else
                {
                    audio_manager_s.setMicrophoneMute(true);
                    trifa_is_MicrophoneMute = true;
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
                Log.i(TAG, "setMicrophoneMute:002:EE:" + e.getMessage());
            }

            try
            {
                // KHANDAQ (redesign, stage 3b): the Microphone switch on the call screen follows the mute
                // of this notification: its glyph, its fill and "on" or "off" to TalkBack.
                CallingActivity.show_mic_switch_from_outside();
            }
            catch (Exception e)
            {
                e.printStackTrace();
                Log.i(TAG, "setMicrophoneMute:003:EE:" + e.getMessage());
            }

            try
            {
                views.setImageViewBitmap(R.id.status_bar_play, drawableToBitmap(d_mute));
                bigViews.setImageViewBitmap(R.id.status_bar_play, drawableToBitmap(d_mute));
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }

            nm3.notify(ONGOING_CALL_AUDIO_NOTIFICATION_ID, noti_and_builder.n);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    public static class ButtonReceiver extends BroadcastReceiver
    {
        @Override
        public void onReceive(Context context, Intent intent)
        {
            try
            {
                if (intent.getAction().equals(ACTION_STOP))
                {
                    stop_me(true);
                }
                else if (intent.getAction().equals(ACTION_MUTE))
                {
                    do_mute();
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
    }
}
