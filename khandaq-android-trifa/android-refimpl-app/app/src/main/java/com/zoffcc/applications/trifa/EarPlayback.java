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
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;

import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
 * lock: nothing changes. What is asked of the audio (the mode, the device, the speakerphone) goes on a thread of its
 * own, one ask after the other in the order asked, and the main thread does not wait for it: to the ear, the players
 * and the screen follow once the audio is there; back, the screen goes at once and the players once the audio is back.
 * A recording or a call of the app's own sets up its audio after what the ear asked (awaitAudio). The rest on the main
 * thread.
 */
final class EarPlayback
{
    private static final String TAG = "trifa.EarPlayback";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** KHANDAQ (task 49): the thread that asks the audio for the earpiece and back, one ask after another. */
    private static final String AUDIO_THREAD = "khandaq-ear-audio";
    /** A recording or a call of the app's own waits at most this long for what the ear asked of the audio. */
    private static final long AUDIO_WAIT_MS = 1_000L;
    /** The tests' own wait in place of AUDIO_WAIT_MS, null for the phone's, as ChatVoicePlaybackManager's. */
    @VisibleForTesting
    static volatile Long audioWaitMsForTests = null;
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
    /** The audio's thread, made at the first ask; it lives with the app. */
    @Nullable
    private static volatile Handler audioAsks;
    /** The asks of the audio not done yet. */
    private static final AtomicInteger asking = new AtomicInteger();
    /** Counted on the main thread at each ask: only the last one's answer counts there. */
    private static int ticket;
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
        // KHANDAQ (task 49): the recording sets up its audio once the ear's normal mode is back.
        awaitAudio("a recording");
    }

    /**
     * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): what the ear asked of the audio is done before a recording or a
     * call of the app's own sets up its own, at most AUDIO_WAIT_MS, with a line in the log when it waited. Only the
     * audio's thread is waited for, not what it then tells the main thread, which may be the one that waits; on the
     * audio's thread itself nothing is waited for.
     */
    static void awaitAudio(@NonNull final String what)
    {
        final Handler audio = audioAsks;
        if (audio == null || asking.get() == 0 || Looper.myLooper() == audio.getLooper())
        {
            return;
        }
        final CountDownLatch done = new CountDownLatch(1);
        final long from = System.nanoTime();
        if (!audio.post(done::countDown))
        {
            return;
        }
        boolean in = false;
        final Long forTests = audioWaitMsForTests;
        try
        {
            in = done.await((forTests != null) ? forTests : AUDIO_WAIT_MS, TimeUnit.MILLISECONDS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
        Log.i(TAG, what + " waited " + ((System.nanoTime() - from) / 1_000_000L) + " ms for the audio of the ear"
                   + (in ? "" : ", and goes on"));
    }

    /** An ask of the audio, after the ones before it, on the audio's thread; here when that thread cannot take it. */
    private static void onAudio(@NonNull final Runnable ask)
    {
        asking.incrementAndGet();
        final Runnable counted = () -> {
            try
            {
                ask.run();
            }
            finally
            {
                asking.decrementAndGet();
            }
        };
        if (!audioThread().post(counted))
        {
            counted.run();
        }
    }

    @NonNull
    private static synchronized Handler audioThread()
    {
        Handler audio = audioAsks;
        if (audio == null)
        {
            final HandlerThread thread = new HandlerThread(AUDIO_THREAD);
            thread.start();
            audio = new Handler(thread.getLooper());
            audioAsks = audio;
        }
        return audio;
    }

    /** Everything back and forgotten: the tests start from nothing. */
    @VisibleForTesting
    static void forget()
    {
        // As a chat that goes: at the ear what plays pauses and the sound goes back; the sensor is let go.
        state.chatShown(false);
        state.sound(false);
        PHONE.listen(false);
        // What was asked of the audio is done, and what it tells the main thread later no longer counts.
        awaitAudio("forget");
        ticket++;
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
        /** The audio went to the earpiece by this app's request, which it takes back (on the audio's thread). */
        private boolean routed;
        /** Before Android 12: whether the speakerphone was on before the ear (on the audio's thread). */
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
            if (audio == null)
            {
                return false;
            }
            // KHANDAQ (task 49): the route on the audio's thread, after an unroute asked before it; the players and the
            // screen once it is done.
            final int asked = ++ticket;
            onAudio(() -> {
                final boolean done = route(audio);
                MAIN.post(() -> routeDone(asked, audio, done));
            });
            return true;
        }

        /**
         * The route is done, or could not be, and this is the last ask: the players for the earpiece and the screen
         * off. Not when the audio refused it, or when a call of the app's own came meanwhile: that call keeps the mode
         * and the device it found, and its end puts them back.
         */
        private void routeDone(final int asked, @NonNull final AudioManager audio, final boolean done)
        {
            if (asked != ticket)
            {
                return;
            }
            if (!done || KhandaqSounds.ourCall())
            {
                state.earRefused();
                playersFollow();
                return;
            }
            ear = true;
            if (!ChatVoicePlaybackManager.routeChanged())
            {
                // The voice note could not be made for the earpiece: everything stays as it was.
                ear = false;
                unrouteAfter(audio);
                state.earRefused();
                return;
            }
            CirclePlayback.routeChanged();
            screenOff();
        }

        @Override
        public void fromEar(final boolean screenWaitsForFar)
        {
            ear = false;
            // KHANDAQ (task 49): the unroute on the audio's thread, after a route asked before it; the players once it
            // is done, the screen at once.
            final AudioManager audio = audio();
            if (audio != null)
            {
                unrouteAfter(audio);
            }
            else
            {
                ++ticket;
                playersFollow();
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

        private void unrouteAfter(@NonNull final AudioManager audio)
        {
            final int asked = ++ticket;
            onAudio(() -> {
                unroute(audio);
                MAIN.post(() -> unrouteDone(asked));
            });
        }

        /** The unroute is done: the players for the media, when this is the last ask. */
        private void unrouteDone(final int asked)
        {
            if (asked == ticket)
            {
                playersFollow();
            }
        }

        /** The players made for where the sound is now; nothing when they already are. */
        private void playersFollow()
        {
            ChatVoicePlaybackManager.routeChanged();
            CirclePlayback.routeChanged();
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
