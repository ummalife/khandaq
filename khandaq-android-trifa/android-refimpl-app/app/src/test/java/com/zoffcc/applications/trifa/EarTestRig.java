package com.zoffcc.applications.trifa;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;

import org.robolectric.shadows.AudioDeviceInfoBuilder;
import org.robolectric.shadows.SensorEventBuilder;
import org.robolectric.shadows.ShadowPowerManager;
import org.robolectric.shadows.ShadowSensor;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a phone for EarPlayback in Robolectric, as each test wants it: a
 * proximity sensor of 5 cm, the lock that turns the screen off near the ear, the earpiece and the loudspeaker, and
 * readings of the sensor sent by hand. Nothing of it is heard.
 */
final class EarTestRig
{
    final SensorManager sensors;
    final AudioManager audio;
    final PowerManager power;
    final Sensor proximity;
    final AudioDeviceInfo earpiece = device(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
    final AudioDeviceInfo speaker = device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);

    /** The whole phone: the sensor, the lock and the earpiece. */
    static EarTestRig phone(final Context context)
    {
        return new EarTestRig(context, true, true, true);
    }

    EarTestRig(final Context context, final boolean sensor, final boolean withEarpiece, final boolean lock)
    {
        // The application's services, which EarPlayback asks: a screen's own may be other objects here.
        final Context app = context.getApplicationContext();
        sensors = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        power = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        proximity = ShadowSensor.newInstance(Sensor.TYPE_PROXIMITY);
        shadowOf(proximity).setMaximumRange(5f);
        if (sensor)
        {
            shadowOf(sensors).addSensor(proximity);
        }
        shadowOf(power).setIsWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, lock);
        ShadowPowerManager.clearWakeLocks();
        final List<AudioDeviceInfo> outputs = new ArrayList<>();
        if (withEarpiece)
        {
            outputs.add(earpiece);
        }
        outputs.add(speaker);
        shadowOf(audio).setOutputDevices(outputs);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        {
            shadowOf(audio).setAvailableCommunicationDevices(new ArrayList<>(outputs));
        }
        audio.setMode(AudioManager.MODE_NORMAL);
    }

    static AudioDeviceInfo device(final int type)
    {
        return AudioDeviceInfoBuilder.newBuilder().setType(type).build();
    }

    /** What the sensor says now: 0 cm near, 5 cm (its whole range) far. */
    void reading(final boolean near)
    {
        shadowOf(sensors).sendSensorEventToListeners(
                SensorEventBuilder.newBuilder().setSensor(proximity).setValues(new float[]{near ? 0f : 5f})
                                  .setTimestamp(System.nanoTime()).build());
        idle();
    }

    /** The phone raised to the ear a moment after the sound started: far first, as in the hand, then near. */
    void raised()
    {
        reading(false);
        later(EarState.START_MS + 100L);
        reading(true);
    }

    /** Taken from the ear, and kept away long enough to count. */
    void lowered()
    {
        reading(false);
        later(EarState.FAR_MS);
    }

    boolean listened()
    {
        return !shadowOf(sensors).getListeners().isEmpty();
    }

    /** The screen lock of the ear, null when none was made. */
    static PowerManager.WakeLock lock()
    {
        return ShadowPowerManager.getLatestWakeLock();
    }

    static boolean screenOff()
    {
        final PowerManager.WakeLock lock = lock();
        return lock != null && lock.isHeld();
    }

    /** The clock moves on, and what was due on the main thread runs. */
    static void later(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** The clock moves on without running what is due: a player's place moves with it. */
    static void clock(final long ms)
    {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms));
    }
}
