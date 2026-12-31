package com.zoffcc.applications.trifa;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;

import org.junit.rules.ExternalResource;
import org.junit.rules.TestRule;
import org.robolectric.shadows.AudioDeviceInfoBuilder;
import org.robolectric.shadows.SensorEventBuilder;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPowerManager;
import org.robolectric.shadows.ShadowSensor;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a phone for EarPlayback in Robolectric, as each test wants it: a
 * proximity sensor of 5 cm, the lock that turns the screen off near the ear, the earpiece and the loudspeaker, and
 * readings of the sensor sent by hand. Nothing of it is heard. What runs on the main thread runs as the test lets it
 * (idle, later); the ear's audio thread and the players' threads run on their own, and idle waits for them too.
 */
final class EarTestRig
{
    /** The thread where EarPlayback asks the audio for the earpiece and back. */
    static final String AUDIO_THREAD = "khandaq-ear-audio";
    /** The beginning of the name of each voice note's player's thread (ChatVoicePlaybackManager). */
    static final String PLAYER_THREADS = "khandaq-voice-player-";
    /**
     * How long a test waits for a thread of the ear or of a player, or for what such a thread does, before it
     * counts it as hung: a detector of a hang, not a measure of speed. Each wait ends as soon as what it waits for
     * is there. On a machine short of processor time (the tests' JVM below normal priority beside busy processes)
     * a thread may take seconds where a phone takes milliseconds.
     */
    static final long HANG_MS = 300_000L;
    private static final int ROUNDS = 1_000;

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

    /** The clock moves on, and what was due on the main thread runs, and what it set going (idle). */
    static void later(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
        idle();
    }

    /**
     * What is due on the main thread runs, then the ear's audio thread and the players' threads come to rest, then the
     * main thread runs what they told it, until neither has anything left for now. Without those threads it is the
     * main thread's idle alone.
     */
    static void idle()
    {
        final ShadowLooper main = shadowOf(Looper.getMainLooper());
        for (int round = 0; round < ROUNDS; round++)
        {
            main.idle();
            threadsAtRest();
            if (main.isIdle())
            {
                return;
            }
        }
        throw new AssertionError("the main thread and the threads of the audio did not come to rest");
    }

    /**
     * The ear's audio thread and the players' threads at rest: each waits for work, is held by EarAudioShadow, or has
     * ended; one that quits is waited for until it has ended.
     */
    static void threadsAtRest()
    {
        final long until = System.nanoTime() + HANG_MS * 1_000_000L;
        for (final HandlerThread thread : audioThreads())
        {
            while (!atRest(thread))
            {
                if (System.nanoTime() > until)
                {
                    throw new AssertionError(thread.getName() + " did not come to rest in " + HANG_MS + " ms");
                }
                try
                {
                    Thread.sleep(1L);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** The players' threads that live now, the oldest first. */
    static List<HandlerThread> playerThreads()
    {
        final List<HandlerThread> players = new ArrayList<>();
        for (final HandlerThread thread : audioThreads())
        {
            if (thread.getName().startsWith(PLAYER_THREADS) && thread.isAlive())
            {
                players.add(thread);
            }
        }
        return players;
    }

    private static List<HandlerThread> audioThreads()
    {
        final List<HandlerThread> found = new ArrayList<>();
        for (final Thread thread : Thread.getAllStackTraces().keySet())
        {
            if ((thread instanceof HandlerThread)
                && (thread.getName().equals(AUDIO_THREAD) || thread.getName().startsWith(PLAYER_THREADS)))
            {
                found.add((HandlerThread) thread);
            }
        }
        found.sort(Comparator.comparingLong(Thread::getId));
        return found;
    }

    private static boolean atRest(final HandlerThread thread)
    {
        if (!thread.isAlive())
        {
            return true;
        }
        final Looper looper = thread.getLooper();
        if (looper == null)
        {
            return true;
        }
        if (ReflectionHelpers.<Boolean>getField(looper.getQueue(), "mQuitting"))
        {
            return false;
        }
        return shadowOf(looper).isIdle() || (thread.getName().equals(AUDIO_THREAD) && EarAudioShadow.holding());
    }

    /** The clock moves on without running what is due: a player's place moves with it. */
    static void clock(final long ms)
    {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms));
    }

    /**
     * For each test: the app waits for a player's thread and for the ear's audio as long as HANG_MS, where a phone
     * waits half a second and a second, so that a machine short of processor time does not take the app's way for
     * a late thread in place of the one tested; after the test, whatever it did, the phone's waits again.
     */
    static TestRule patient()
    {
        return new ExternalResource()
        {
            @Override
            protected void before()
            {
                ChatVoicePlaybackManager.playerWaitMsForTests = HANG_MS;
                EarPlayback.audioWaitMsForTests = HANG_MS;
            }

            @Override
            protected void after()
            {
                ChatVoicePlaybackManager.playerWaitMsForTests = null;
                EarPlayback.audioWaitMsForTests = null;
            }
        };
    }

    /** After a class of the ear: the app waits as on a phone again, for the classes after it in the same JVM. */
    static void assertPhoneWaits()
    {
        assertNull("the wait for a player's thread", ChatVoicePlaybackManager.playerWaitMsForTests);
        assertNull("the wait for the ear's audio", EarPlayback.audioWaitMsForTests);
    }
}
