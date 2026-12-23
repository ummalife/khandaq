package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;

import java.lang.ref.WeakReference;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a voice note, an audio file of a chat or a circle with sound, heard
 * with the phone at the ear, goes on through the earpiece from where it was and the screen goes off; taken from the
 * ear, it pauses. What decides is EarState; here is the phone it asks.
 * <p>
 * The sensor is listened to only while a chat (a person's or a group's) is on the screen and something plays with sound
 * (from PlaybackFocus.take to its release). To the ear: the communication mode of the audio, the earpiece as its device
 * (Android 12 on; before it, the speakerphone off, its earlier state kept), the voice note's player made again for the
 * voice call stream at the same place and speed (ChatVoicePlaybackManager.routeChanged), the circle's player told the
 * voice usage (CirclePlayback.routeChanged), and the lock that turns the screen off near the ear. Back: the players
 * again for the media, the device or the speakerphone as it was, the normal mode, which takes back only this app's
 * request (a call of the phone keeps its own), and the lock let go, with the screen waiting for the phone to leave the
 * ear unless it did already. The volumes are left as they are: at the ear the volume of a call is heard, and the keys
 * move it. A call, ours or the phone's, any output outside the phone, a phone without the sensor, the earpiece or the
 * lock: nothing changes. Everything on the main thread.
 */
final class EarPlayback
{
    private static final String TAG = "trifa.EarPlayback";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** The system's own measure: near is closer than this, or than the sensor's range when it is shorter. */
    private static final float NEAR_CM = 5f;

    @Nullable
    private static Context app;
    @Nullable
    private static WeakReference<Activity> shownChat;
    /** The sound is at the ear: what the players read as they are made. */
    private static volatile boolean ear;
    private static final AndroidPhone PHONE = new AndroidPhone();
    private static EarState state = new EarState(PHONE);
    /** How the screen lock was let go last: RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY or 0; -1 for not yet (the tests). */
    @VisibleForTesting
    static int lockLetGoWith = -1;

    private EarPlayback()
    {
    }

    /** The sound is at the ear: a player made now is made for the earpiece. */
    static boolean atTheEar()
    {
        return ear;
    }

    /** A chat with a person or a group is on the screen (its onResume). */
    static void chatShown(@NonNull final Activity chat)
    {
        onMain(() -> {
            app = chat.getApplicationContext();
            shownChat = new WeakReference<>(chat);
            state.chatShown(true);
        });
    }

    /** It left the screen (its onPause): at the ear, what plays pauses. Another chat shown since keeps the watch. */
    static void chatHidden(@NonNull final Activity chat)
    {
        onMain(() -> {
            final Activity shown = (shownChat == null) ? null : shownChat.get();
            if (shown != chat)
            {
                return;
            }
            shownChat = null;
            state.chatShown(false);
        });
    }

    /** From PlaybackFocus.take: a voice note or a circle plays with sound. */
    static void soundStarts()
    {
        onMain(() -> state.sound(true));
    }

    /** From PlaybackFocus.release: nothing plays with sound any more and no chain goes on. */
    static void soundStops()
    {
        onMain(() -> state.sound(false));
    }

    /** From ChatVoiceSessionHelper.onVoiceRecordingStarting, after it paused what played. */
    static void recordingStarts()
    {
        onMain(state::recordingStarts);
    }

    /** Everything back and forgotten: the tests start from nothing. */
    @VisibleForTesting
    static void forget()
    {
        // As a chat that goes: at the ear what plays pauses and the sound goes back; the sensor is let go.
        state.chatShown(false);
        state.sound(false);
        PHONE.listen(false);
        PHONE.lock = null;
        shownChat = null;
        app = null;
        ear = false;
        lockLetGoWith = -1;
        state = new EarState(PHONE);
    }

    @VisibleForTesting
    static EarState.Mode mode()
    {
        return state.mode();
    }

    private static void onMain(final Runnable r)
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            r.run();
        }
        else
        {
            MAIN.post(r);
        }
    }

    /** Near as the system takes it for its own screen in a call: closer than 5 cm, or than the sensor's range. */
    static boolean near(final float distance, final float maximumRange)
    {
        return distance >= 0f && distance < Math.min(maximumRange, NEAR_CM);
    }

    /**
     * An output outside the phone, which takes the sound from the earpiece: a phone older than a type never reports
     * it, so these types are only compared with what the phone says (lint's InlinedApi passes a constant compared).
     */
    static boolean outside(final int type)
    {
        switch (type)
        {
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_DOCK:
            case AudioDeviceInfo.TYPE_DOCK_ANALOG:
            case AudioDeviceInfo.TYPE_AUX_LINE:
            case AudioDeviceInfo.TYPE_IP:
            case AudioDeviceInfo.TYPE_BUS:
            case AudioDeviceInfo.TYPE_HEARING_AID:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_BLE_BROADCAST:
            case AudioDeviceInfo.TYPE_MULTICHANNEL_GROUP:
                return true;
            default:
                return false;
        }
    }

    @Nullable
    private static AudioManager audio()
    {
        final Context c = app;
        return (c == null) ? null : (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    @Nullable
    private static AudioDeviceInfo earpiece(final AudioManager audio)
    {
        for (final AudioDeviceInfo device : audio.getAvailableCommunicationDevices())
        {
            if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            {
                return device;
            }
        }
        return null;
    }

    private static boolean hasEarpiece(final AudioManager audio)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        {
            return earpiece(audio) != null;
        }
        for (final AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
        {
            if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            {
                return true;
            }
        }
        return false;
    }

    /** The phone as EarState sees it. */
    private static final class AndroidPhone implements EarState.Phone
    {
        @Nullable
        private Sensor sensor;
        @Nullable
        private PowerManager.WakeLock lock;
        /** The audio went to the earpiece by this app's request, which it takes back. */
        private boolean routed;
        /** Before Android 12: whether the speakerphone was on before the ear. */
        private boolean speakerphoneWas;

        private final SensorEventListener readings = new SensorEventListener()
        {
            @Override
            public void onSensorChanged(final SensorEvent event)
            {
                final Sensor listened = sensor;
                if (listened == null || event.values == null || event.values.length == 0)
                {
                    return;
                }
                state.reading(near(event.values[0], listened.getMaximumRange()));
            }

            @Override
            public void onAccuracyChanged(final Sensor changed, final int accuracy)
            {
            }
        };

        private final AudioDeviceCallback outputs = new AudioDeviceCallback()
        {
            @Override
            public void onAudioDevicesAdded(final AudioDeviceInfo[] added)
            {
                state.outputsChanged();
            }

            @Override
            public void onAudioDevicesRemoved(final AudioDeviceInfo[] removed)
            {
                state.outputsChanged();
            }
        };

        @Override
        public long now()
        {
            return SystemClock.uptimeMillis();
        }

        @Override
        public boolean capable()
        {
            final Context c = app;
            if (c == null)
            {
                return false;
            }
            try
            {
                final SensorManager sensors = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
                final PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                final AudioManager audio = audio();
                return sensors != null && sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null && power != null
                       && power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) && audio != null
                       && hasEarpiece(audio);
            }
            catch (Exception e)
            {
                Log.i(TAG, "capable: " + e.getMessage());
                return false;
            }
        }

        @Override
        public boolean outsideOutput()
        {
            final AudioManager audio = audio();
            if (audio == null)
            {
                return false;
            }
            for (final AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
            {
                if (outside(device.getType()))
                {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean busy()
        {
            final Context c = app;
            return c == null || KhandaqSounds.inCall(c);
        }

        @Override
        public void listen(final boolean on)
        {
            final Context c = app;
            final SensorManager sensors =
                    (c == null) ? null : (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
            final AudioManager audio = audio();
            if (on)
            {
                if (sensor != null || sensors == null || audio == null)
                {
                    return;
                }
                final Sensor proximity = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY);
                if (proximity == null)
                {
                    return;
                }
                sensor = proximity;
                audio.registerAudioDeviceCallback(outputs, MAIN);
                sensors.registerListener(readings, proximity, SensorManager.SENSOR_DELAY_NORMAL, MAIN);
                return;
            }
            if (sensor == null)
            {
                return;
            }
            sensor = null;
            if (sensors != null)
            {
                sensors.unregisterListener(readings);
            }
            if (audio != null)
            {
                audio.unregisterAudioDeviceCallback(outputs);
            }
        }

        @Override
        public boolean toEar()
        {
            final AudioManager audio = audio();
            if (audio == null || !route(audio))
            {
                return false;
            }
            ear = true;
            if (!ChatVoicePlaybackManager.routeChanged())
            {
                // The voice note could not be made for the earpiece: everything stays as it was.
                ear = false;
                unroute(audio);
                return false;
            }
            CirclePlayback.routeChanged();
            screenOff();
            return true;
        }

        @Override
        public void fromEar(final boolean screenWaitsForFar)
        {
            ear = false;
            ChatVoicePlaybackManager.routeChanged();
            CirclePlayback.routeChanged();
            final AudioManager audio = audio();
            if (audio != null)
            {
                unroute(audio);
            }
            final PowerManager.WakeLock held = lock;
            if (held != null && held.isHeld())
            {
                lockLetGoWith = screenWaitsForFar ? PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY : 0;
                held.release(lockLetGoWith);
            }
        }

        @Override
        public void pauseAll()
        {
            PlaybackFocus.lost();
        }

        @Override
        public void later(final Runnable task, final long delayMs)
        {
            MAIN.postDelayed(task, delayMs);
        }

        @Override
        public void cancel(final Runnable task)
        {
            MAIN.removeCallbacks(task);
        }

        /** The audio to the earpiece: the communication mode and, from Android 12, the earpiece as its device. */
        private boolean route(final AudioManager audio)
        {
            try
            {
                audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                {
                    final AudioDeviceInfo earpiece = earpiece(audio);
                    if (earpiece == null || !audio.setCommunicationDevice(earpiece))
                    {
                        audio.setMode(AudioManager.MODE_NORMAL);
                        return false;
                    }
                }
                else
                {
                    speakerphoneWas = audio.isSpeakerphoneOn();
                    audio.setSpeakerphoneOn(false);
                }
                routed = true;
                return true;
            }
            catch (Exception e)
            {
                Log.i(TAG, "route: " + e.getMessage());
                try
                {
                    audio.setMode(AudioManager.MODE_NORMAL);
                }
                catch (Exception ignored)
                {
                }
                return false;
            }
        }

        /** This app's request taken back: the device or the speakerphone as it was, then the normal mode. */
        private void unroute(final AudioManager audio)
        {
            if (!routed)
            {
                return;
            }
            routed = false;
            try
            {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                {
                    audio.clearCommunicationDevice();
                }
                else
                {
                    audio.setSpeakerphoneOn(speakerphoneWas);
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "unroute: " + e.getMessage());
            }
            try
            {
                audio.setMode(AudioManager.MODE_NORMAL);
            }
            catch (Exception e)
            {
                Log.i(TAG, "unroute: mode " + e.getMessage());
            }
        }

        private void screenOff()
        {
            final Context c = app;
            if (c == null)
            {
                return;
            }
            try
            {
                if (lock == null)
                {
                    final PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                    if (power == null)
                    {
                        return;
                    }
                    lock = power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "khandaq:ear");
                    lock.setReferenceCounted(false);
                }
                if (!lock.isHeld())
                {
                    lock.acquire();
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "screenOff: " + e.getMessage());
            }
        }
    }
}
