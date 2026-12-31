package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the ear on a device, with the system's own audio, power and display,
 * and the proximity sensor moved from outside: the test asks for a reading in its log ("KQEAR ask proximity 0.000 by
 * way of 0.100": first a reading of the same side, then the one asked, so that a reading already there comes again),
 * the walk of the emulator's window has the emulator's console set it, and the test waits for it with a listener of its
 * own. Near is 0, far is the sensor's own range. A voice note is silence the test writes in the app's cache, played by
 * the player a sent note's row has; a circle is made by the recorder's encoder from the made-up source of debug builds
 * (AirDemoCircles.make: no camera, no microphone, nobody's picture) and plays in a tile of its own. Both stand in the
 * app's first screen, which stands for the conversation: the test says it is shown (EarPlayback.chatShown), as the
 * conversations say it from their onResume (EarWiringTest). No profile is made, so the app never starts Tox, and UDP
 * and the local network are off before the app's first start; no permission is asked.
 *
 * <p>An emulator has no earpiece. The first test runs on it as it is: nothing changes there. The others run once the
 * walk gave it one for the window (its own audio policy with an earpiece added, mounted over it until the window
 * ends). What the system says at each step (dumpsys of audio, power, display, sensors, the activities and the audio
 * policy) goes into the app's files, kqear/, for the walk to take before the app goes; as the voice note goes to the
 * ear, the audio server's tracks too: the app's own and those of its players' sessions, with the processes that made
 * them, and no other app's.
 *
 * <p>Only what the app does fails a test. What is the phone's skips the test with the reason, in its result and in the
 * log (an assumption): a proximity sensor that gives the test's own listener no reading at all, an audio server that is
 * not there (the walk starts it again to give the phone its earpiece and to take it back), a phone that is not the one
 * a test is for, a video encoder of the system's that cannot take the recorder's pictures.
 */
@RunWith(AndroidJUnit4.class)
public class EarDeviceTest
{
    private static final String TAG = "KQEAR";
    /** How long a reading the test asked for may take to come: the walk reads the log and asks the console. */
    private static final long SENSOR_WAIT_MS = 20_000L;
    /** How long the audio server may take to be there again after the walk started it again. */
    private static final long AUDIO_SERVER_WAIT_MS = 10_000L;
    /** EarState.START_MS and more: a near after it counts. */
    private static final long AFTER_START_MS = 1_000L;
    /** Within this a change of the ear shows: the system's debounce of a far and a player made again included. */
    private static final long CHANGE_MS = 1_500L;
    /** The screen goes off or on within this. */
    private static final long SCREEN_MS = 3_000L;
    private static final int LONG_NOTE_MS = 60_000;
    private static final int SHORT_NOTE_MS = 8_000;
    private static final long CIRCLE_MS = 12_000L;
    /** A player's place moves at the pace of the clock: at least this share of the time it played. */
    private static final double PACE_MIN = 0.75;
    private static final Pattern NO_DIGIT_AFTER = Pattern.compile("\\D.*|");

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;

    @Nullable
    private Activity screen;
    @Nullable
    private LinearLayout column;
    @Nullable
    private String note;
    @Nullable
    private View listen;
    @Nullable
    private View pause;
    @Nullable
    private CircleTileView tile;
    @Nullable
    private File circle;
    @Nullable
    private HandlerThread readingThread;
    @Nullable
    private SensorEventListener readings;
    private float range = Float.NaN;
    private volatile float last = Float.NaN;
    @Nullable
    private Boolean speakerphoneToPutBack;
    /** The screen's stages from the moment the test watched it, with their times. */
    private final List<String> stages = Collections.synchronizedList(new ArrayList<>());
    private volatile long pausedAt = -1L;
    @Nullable
    private ActivityLifecycleCallback watcher;

    @BeforeClass
    public static void theNetworkOff()
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
    }

    @After
    public void asBefore()
    {
        // The phone away from the ear first, so that the screen is on for whatever comes next; a sensor that never gave
        // a reading is not waited for.
        if (!Float.isNaN(range))
        {
            say(range);
            if (!Float.isNaN(last))
            {
                waitFor(() -> Math.abs(last - range) < 0.01f, 5_000L);
            }
        }
        final Activity shown = screen;
        final String voice = note;
        onMain(() -> {
            if (voice != null)
            {
                ChatVoicePlaybackManager.stopAndForget(voice);
            }
            CirclePlayback.stopAll();
            if (shown != null)
            {
                EarPlayback.chatHidden(shown);
            }
            if ((column != null) && (column.getParent() instanceof ViewGroup))
            {
                ((ViewGroup) column.getParent()).removeView(column);
            }
            EarPlayback.forget();
            return null;
        });
        if (speakerphoneToPutBack != null)
        {
            audio().setSpeakerphoneOn(speakerphoneToPutBack);
        }
        if (watcher != null)
        {
            final ActivityLifecycleCallback w = watcher;
            onMain(() -> {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(w);
                return null;
            });
        }
        if (readings != null)
        {
            ((SensorManager) app.getSystemService(Context.SENSOR_SERVICE)).unregisterListener(readings);
        }
        if (readingThread != null)
        {
            readingThread.quitSafely();
        }
        if (voice != null)
        {
            //noinspection ResultOfMethodCallIgnored
            new File(voice).delete();
        }
        if (circle != null)
        {
            //noinspection ResultOfMethodCallIgnored
            circle.delete();
        }
    }

    /** P1: a phone without an earpiece; near and far change nothing, and the sensor is not even read. */
    @Test
    public void a_phone_without_an_earpiece_changes_nothing()
    {
        theAudioServerAnswers();
        needs(!hasEarpiece(), "this phone has an earpiece: this test is for one without");
        voiceInFront(LONG_NOTE_MS);
        far();
        play();
        SystemClock.sleep(AFTER_START_MS);
        assertEquals("without an earpiece the sensor is not read", EarState.Mode.OFF, mode());
        final Object player = voicePlayer();
        final int at = voicePlace();
        near();
        SystemClock.sleep(CHANGE_MS);
        snapshot("no-earpiece-near");
        assertTrue("near: it plays on", ChatVoicePlaybackManager.isPlaying());
        assertSame("near: the same player", player, voicePlayer());
        assertEquals("near: the normal mode", AudioManager.MODE_NORMAL, audio().getMode());
        assertFalse("near: no screen lock of the sensor", earLockHeld());
        assertEquals("near: the screen on", Display.STATE_ON, displayState());
        assertTrue("near: it went on from " + at, voicePlace() > at);
        far();
        SystemClock.sleep(CHANGE_MS);
        assertTrue("far: it plays on, nothing paused", ChatVoicePlaybackManager.isPlaying());
        assertSame("far: the same player", player, voicePlayer());
        log("P1 passed: no earpiece, nothing changed");
    }

    /** P2 to P6 and P9: a voice note at the ear and away from it, then on through the loudspeaker, then stopped. */
    @Test
    public void at_the_ear_a_voice_note_goes_on_through_the_earpiece_and_pauses_away_from_it()
    {
        earpieceThere();
        voiceInFront(LONG_NOTE_MS);
        far();
        play();
        SystemClock.sleep(AFTER_START_MS);
        // P3: on the loudspeaker, the sensor read.
        assertEquals("loud: the ear watches", EarState.Mode.WATCHING, mode());
        assertEquals("loud: the normal mode", AudioManager.MODE_NORMAL, audio().getMode());
        assertFalse("loud: no screen lock", earLockHeld());
        assertTrue("loud: the media's usage plays " + usages(), usages().contains(AudioAttributes.USAGE_MEDIA));
        paced("loud", this::voicePlace);
        snapshot("voice-loud");
        final boolean speakerphoneWas = audio().isSpeakerphoneOn();
        // P4: near.
        final Object player = voicePlayer();
        final int loudSession = sessionOf(player);
        final long t0 = SystemClock.uptimeMillis();
        final int p0 = voicePlace();
        near();
        assertTrue("near: at the ear within " + CHANGE_MS + " ms",
                   waitFor(() -> mode() == EarState.Mode.EAR, CHANGE_MS));
        assertTrue("near: the player made again", waitFor(() -> voicePlayer() != player, CHANGE_MS));
        // Which track of the audio server has which session, as the new player starts: a session of the app's that
        // another track already has (one of the system's kept over the audio server's start again, say) is told apart
        // from one of the app's own.
        final int earSession = sessionOf(voicePlayer());
        tracks("voice-near", loudSession, earSession);
        // The new player goes to the old one's place on its own (an asynchronous seek): it is there within a second,
        // where one that started again from the beginning would be seconds behind.
        final boolean there = waitFor(() -> voicePlace() >= p0 - 100, 1_000L);
        final int p1 = voicePlace();
        final long t1 = SystemClock.uptimeMillis();
        log("P4 the place before the ear " + p0 + " ms, after " + p1 + " ms, " + (t1 - t0) + " ms between;"
            + " the audio sessions: loud " + loudSession + ", at the ear " + earSession);
        assertTrue("near: from where it was, not from the start: " + p0 + " then " + p1, there);
        assertTrue("near: no skip: " + p0 + " then " + p1 + " in " + (t1 - t0) + " ms", p1 <= p0 + (t1 - t0) + 500);
        assertTrue("near: it plays on", ChatVoicePlaybackManager.isPlaying());
        assertTrue("near: the note plays with the voice call's usage " + usages(),
                   waitFor(() -> usages().contains(AudioAttributes.USAGE_VOICE_COMMUNICATION), CHANGE_MS));
        atTheEarAsTheSystemSays("voice");
        paced("ear", this::voicePlace);
        snapshot("voice-ear");
        theScreenStaysResumed("voice");
        // P5: far.
        far();
        assertTrue("far: it pauses within " + CHANGE_MS + " ms", waitFor(() -> !ChatVoicePlaybackManager.isPlaying(),
                                                                           CHANGE_MS));
        final int pausedPlace = voicePlace();
        SystemClock.sleep(1_000L);
        assertTrue("far: it stays where it paused, " + pausedPlace, Math.abs(voicePlace() - pausedPlace) <= 100);
        awayAsTheSystemSays("voice", speakerphoneWas);
        snapshot("voice-far");
        // P6: Listen again: from where it paused, through the loudspeaker.
        play();
        final int p4 = voicePlace();
        assertTrue("again: from where it paused, " + pausedPlace + " then " + p4,
                   p4 >= pausedPlace - 100 && p4 <= pausedPlace + 1_000);
        assertEquals("again: the normal mode", AudioManager.MODE_NORMAL, audio().getMode());
        assertTrue("again: the media's usage plays " + usages(),
                   waitFor(() -> usages().contains(AudioAttributes.USAGE_MEDIA), CHANGE_MS));
        assertFalse("again: not the voice call's " + usages(),
                    usages().contains(AudioAttributes.USAGE_VOICE_COMMUNICATION));
        assertEquals("again: the ear watches", EarState.Mode.WATCHING, mode());
        snapshot("voice-loud-again");
        // P9: Pause; the ear stops watching once nothing plays.
        onMain(() -> pause.performClick());
        assertTrue("stopped: the ear stops watching", waitFor(() -> mode() == EarState.Mode.OFF, 2_000L));
        assertEquals("stopped: the normal mode", AudioManager.MODE_NORMAL, audio().getMode());
        assertFalse("stopped: no screen lock", earLockHeld());
        snapshot("voice-stopped");
        log("P2-P6, P9 passed: a voice note at the ear");
    }

    /** P7: a note that ends at the ear lets the screen lock go, and the screen stays dark until the phone leaves it. */
    @Test
    public void a_voice_note_that_ends_at_the_ear_leaves_the_screen_dark_until_the_phone_leaves_it()
    {
        earpieceThere();
        voiceInFront(SHORT_NOTE_MS);
        far();
        play();
        SystemClock.sleep(AFTER_START_MS);
        near();
        assertTrue("near: at the ear", waitFor(() -> mode() == EarState.Mode.EAR, CHANGE_MS));
        assertTrue("near: the screen off", waitFor(() -> displayState() == Display.STATE_OFF, SCREEN_MS));
        assertTrue("the note comes to its end at the ear",
                   waitFor(() -> !ChatVoicePlaybackManager.isPlaying(), SHORT_NOTE_MS + 2_000L));
        // Its own end keeps the note the player's (at its start, for the next one to follow); an error of the
        // player's lets it go. The ear goes the same way after both: said, not checked.
        log("P7 the note ended " + (ChatVoicePlaybackManager.isActivePath(note) ? "by its own end" : "by an error"));
        assertTrue("the end: the ear goes", waitFor(() -> mode() == EarState.Mode.OFF, 2_000L));
        assertEquals("the end: the screen lock let go to wait for the far",
                     PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY, (int) onMain(() -> EarPlayback.lockLetGoWith));
        assertFalse("the end: no screen lock held", earLockHeld());
        normalModeBack("the end: the normal mode");
        SystemClock.sleep(1_500L);
        snapshot("ended-near");
        assertEquals("the end: the screen stays dark near the ear", Display.STATE_OFF, displayState());
        far();
        assertTrue("far: the screen on once the phone leaves the ear",
                   waitFor(() -> displayState() == Display.STATE_ON, SCREEN_MS));
        snapshot("ended-far");
        log("P7 passed: the screen dark until the far");
    }

    /** P8, before Android 12 only: the speakerphone on before the ear is on again after it. */
    @Test
    public void before_android_12_the_speakerphone_on_before_the_ear_is_on_after_it()
    {
        needs(Build.VERSION.SDK_INT < Build.VERSION_CODES.S,
              "before Android 12 only: from Android 12 the earpiece is a communication device of its own");
        earpieceThere();
        speakerphoneToPutBack = audio().isSpeakerphoneOn();
        audio().setSpeakerphoneOn(true);
        assertTrue("the speakerphone on before", audio().isSpeakerphoneOn());
        voiceInFront(LONG_NOTE_MS);
        far();
        play();
        SystemClock.sleep(AFTER_START_MS);
        near();
        assertTrue("near: at the ear", waitFor(() -> mode() == EarState.Mode.EAR, CHANGE_MS));
        waitFor(() -> !audio().isSpeakerphoneOn(), CHANGE_MS);
        assertFalse("near: the speakerphone off at the ear", audio().isSpeakerphoneOn());
        snapshot("speaker-ear");
        far();
        assertTrue("far: it pauses", waitFor(() -> !ChatVoicePlaybackManager.isPlaying(), CHANGE_MS));
        assertTrue("far: the speakerphone on again, as it was", waitFor(() -> audio().isSpeakerphoneOn(), 1_000L));
        normalModeBack("far: the normal mode");
        snapshot("speaker-far");
        log("P8 passed: the speakerphone as it was");
    }

    /** The circle with sound at the ear and away from it: the player's usage, not a player made again. */
    @Test
    public void at_the_ear_a_circle_goes_on_through_the_earpiece_and_pauses_away_from_it() throws Exception
    {
        earpieceThere();
        // Android 9's Codec2 encoders, where the system lists one first, take the pictures through an input surface
        // whose size the system does not set ("Unable to set BQ default buffer size to 0x0"): it stays 1 by 1, and
        // the encoder's process aborts on the odd width. The recorder asks for 480 by 480; the size is the system's.
        final String encoder = circleEncoder();
        needs(Build.VERSION.SDK_INT != Build.VERSION_CODES.P || !encoder.startsWith("c2."),
              "the system's video encoder " + encoder + " on Android 9 cannot take pictures through a surface: the"
              + " system leaves the surface 1 by 1, and the encoder stops on it");
        final Activity shown = front();
        final File dir = new File(app.getCacheDir(), "kq-ear");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        final CircleRecorder.Made made = AirDemoCircles.make(app, CIRCLE_MS, dir);
        assertNotNull("a circle made from the made-up source", made);
        circle = made.file;
        log("circle: " + made.durationMs + " ms, " + made.file.length() + " bytes");
        onMain(() -> {
            final CircleTileView made2 = new CircleTileView(shown);
            final CircleTileView.Binding b = new CircleTileView.Binding();
            b.group = false;
            b.rowId = 4_949L;
            b.ours = true;
            b.here = true;
            b.path = made.file.getAbsolutePath();
            b.durationMs = (int) made.durationMs;
            made2.bind(b);
            column().addView(made2, new LinearLayout.LayoutParams(made2.sidePx(), made2.sidePx()));
            tile = made2;
            return null;
        });
        shown();
        far();
        tapCircle();
        assertTrue("the circle plays with sound", waitFor(() -> onMain(CirclePlayback::soundPlays), 5_000L));
        SystemClock.sleep(AFTER_START_MS);
        assertEquals("loud: the ear watches", EarState.Mode.WATCHING, mode());
        assertEquals("loud: the media's usage", C.USAGE_MEDIA, (int) onMain(CirclePlayback::soundUsage));
        paced("circle loud", this::circlePlace);
        snapshot("circle-loud");
        final boolean speakerphoneWas = audio().isSpeakerphoneOn();
        final long c0 = circlePlace();
        near();
        assertTrue("near: at the ear", waitFor(() -> mode() == EarState.Mode.EAR, CHANGE_MS));
        final long c1 = circlePlace();
        log("circle: the place before the ear " + c0 + " ms, after " + c1 + " ms");
        assertTrue("near: the circle goes on from where it was, " + c0 + " then " + c1, c1 >= c0 - 200);
        waitFor(() -> onMain(CirclePlayback::soundUsage) == C.USAGE_VOICE_COMMUNICATION, CHANGE_MS);
        assertEquals("near: the voice call's usage", C.USAGE_VOICE_COMMUNICATION,
                     (int) onMain(CirclePlayback::soundUsage));
        assertTrue("near: the circle's sound plays with the voice call's usage " + usages(),
                   waitFor(() -> usages().contains(AudioAttributes.USAGE_VOICE_COMMUNICATION),
                           CHANGE_MS));
        atTheEarAsTheSystemSays("circle");
        paced("circle ear", this::circlePlace);
        snapshot("circle-ear");
        theScreenStaysResumed("circle");
        far();
        assertTrue("far: the circle pauses", waitFor(() -> !onMain(CirclePlayback::soundPlays), CHANGE_MS));
        final long pausedPlace = circlePlace();
        awayAsTheSystemSays("circle", speakerphoneWas);
        snapshot("circle-far");
        tapCircle();
        assertTrue("again: the circle plays with sound", waitFor(() -> onMain(CirclePlayback::soundPlays), 3_000L));
        final long c4 = circlePlace();
        assertTrue("again: from where it paused, " + pausedPlace + " then " + c4,
                   c4 >= pausedPlace - 200 && c4 <= pausedPlace + 1_500);
        assertEquals("again: the media's usage", C.USAGE_MEDIA, (int) onMain(CirclePlayback::soundUsage));
        assertEquals("again: the normal mode", AudioManager.MODE_NORMAL, audio().getMode());
        snapshot("circle-loud-again");
        log("circle passed: at the ear and away from it");
    }

    // ---- what the system says ----

    /** At the ear: the communication mode, the earpiece, the screen lock of the sensor, the screen off. */
    private void atTheEarAsTheSystemSays(@NonNull final String what)
    {
        waitFor(() -> audio().getMode() == AudioManager.MODE_IN_COMMUNICATION, CHANGE_MS);
        assertEquals(what + " near: the communication mode", AudioManager.MODE_IN_COMMUNICATION, audio().getMode());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        {
            final AudioDeviceInfo device = audio().getCommunicationDevice();
            assertNotNull(what + " near: a communication device", device);
            assertEquals(what + " near: the earpiece as the communication device",
                         AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, device.getType());
            log(what + " near, the app among the clients of the communication route: " + ourRouteClient());
        }
        else
        {
            assertFalse(what + " near: the speakerphone off", audio().isSpeakerphoneOn());
        }
        assertTrue(what + " near: the screen lock of the proximity sensor held", waitFor(EarDeviceTest::earLockHeld,
                                                                                       2_000L));
        assertTrue(what + " near: the screen off", waitFor(() -> displayState() == Display.STATE_OFF, SCREEN_MS));
        final PowerManager power = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        log(what + " near: interactive " + power.isInteractive());
    }

    /**
     * The main point of the window: the sensor turns the screen off, and the screen in front stays resumed. Were it
     * paused, a conversation would hear it as left (its onPause) and pause what plays at the ear.
     */
    private void theScreenStaysResumed(@NonNull final String what)
    {
        final Activity shown = screen;
        assertNotNull(shown);
        SystemClock.sleep(1_500L);
        final Stage stage = onMain(() -> ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(shown));
        log("P4 " + what + ": the screen's stage at the ear " + stage + ", its stages since the test watched it "
            + stages);
        assertEquals("P4 " + what + ": the screen stays resumed while the sensor turns the display off", Stage.RESUMED,
                     stage);
        assertEquals("P4 " + what + ": no pause of the screen at the ear " + stages, -1L, pausedAt);
    }

    /** Away from the ear: the normal mode, the earpiece or the speakerphone as they were, no lock, the screen on. */
    private void awayAsTheSystemSays(@NonNull final String what, final boolean speakerphoneWas)
    {
        assertTrue(what + " far: off the ear", waitFor(() -> mode() != EarState.Mode.EAR, CHANGE_MS));
        normalModeBack(what + " far: the normal mode");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        {
            log(what + " far, the app among the clients of the communication route: " + ourRouteClient());
            assertEquals(what + " far: the app no longer asks for a communication device", "none", ourRouteClient());
        }
        else
        {
            assertEquals(what + " far: the speakerphone as it was", speakerphoneWas, audio().isSpeakerphoneOn());
        }
        assertTrue(what + " far: the screen lock let go", waitFor(() -> !earLockHeld(), 2_000L));
        assertEquals(what + " far: let go without waiting for a far", 0, (int) onMain(() -> EarPlayback.lockLetGoWith));
        assertTrue(what + " far: the screen on", waitFor(() -> displayState() == Display.STATE_ON, SCREEN_MS));
    }

    /**
     * The normal mode back once the ear is left. The ear puts it back on its own audio thread, after a route asked
     * before it: the test waits for it, and its log says how long it took.
     */
    private static void normalModeBack(@NonNull final String what)
    {
        final long from = SystemClock.uptimeMillis();
        waitFor(() -> audio().getMode() == AudioManager.MODE_NORMAL, CHANGE_MS);
        log(what + " after " + (SystemClock.uptimeMillis() - from) + " ms");
        assertEquals(what, AudioManager.MODE_NORMAL, audio().getMode());
    }

    /** The player's place moves at the pace of the clock for two seconds. */
    private void paced(@NonNull final String what, @NonNull final Supplier<Number> place)
    {
        final long a = place.get().longValue();
        final long t = SystemClock.uptimeMillis();
        SystemClock.sleep(2_000L);
        final long moved = place.get().longValue() - a;
        final long took = SystemClock.uptimeMillis() - t;
        log(what + ": the place moved " + moved + " ms in " + took + " ms");
        assertTrue(what + ": it plays on at the pace of the clock, " + moved + " ms in " + took + " ms",
                   moved >= took * PACE_MIN && moved <= took + 600);
    }

    private static boolean hasEarpiece()
    {
        for (final AudioDeviceInfo device : audio().getDevices(AudioManager.GET_DEVICES_OUTPUTS))
        {
            if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            {
                return true;
            }
        }
        return false;
    }

    /** P2: the earpiece the walk gave the phone is there, as an output and, from Android 12, for communication. */
    private static void earpieceThere()
    {
        theAudioServerAnswers();
        final boolean output = hasEarpiece();
        boolean communication = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        {
            communication = false;
            for (final AudioDeviceInfo device : audio().getAvailableCommunicationDevices())
            {
                communication |= device.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;
            }
        }
        log("P2 an earpiece among the outputs " + output + ", among the communication devices " + communication);
        needs(output && communication, "P2: no earpiece on this phone: the steps of the ear cannot run");
    }

    /**
     * The audio server is there: its policy service is published. Were it not, a call of the audio's would wait for it
     * for good (the system's own client waits until it is published), so the list of the services is asked, which does
     * not wait.
     */
    private static void theAudioServerAnswers()
    {
        needs(waitFor(() -> shell("service check media.audio_policy").trim().endsWith(": found"), AUDIO_SERVER_WAIT_MS),
              "the audio server is not there (its policy service is not published in " + AUDIO_SERVER_WAIT_MS
              + " ms): the audio started again did not come back, and the app's sound cannot be checked");
    }

    /** What is the phone's and not the app's: without it the test cannot run here, and says why instead of failing. */
    private static void needs(final boolean there, @NonNull final String why)
    {
        if (!there)
        {
            log("skipped: " + why);
        }
        assumeTrue(why, there);
    }

    /** The screen lock of the sensor that the app holds, from the power service's list of held locks alone. */
    private static boolean earLockHeld()
    {
        boolean inList = false;
        for (final String line : shell("dumpsys power").split("\n"))
        {
            if (line.startsWith("Wake Locks: size="))
            {
                inList = true;
                continue;
            }
            if (inList && line.trim().isEmpty())
            {
                return false;
            }
            if (inList && line.contains("PROXIMITY_SCREEN_OFF_WAKE_LOCK") && line.contains("'khandaq:ear'"))
            {
                return true;
            }
        }
        return false;
    }

    /** The line of the audio service's clients of the communication route that is the app's, or "none". */
    @NonNull
    private static String ourRouteClient()
    {
        final String pid = Integer.toString(Process.myPid());
        boolean inList = false;
        for (final String line : shell("dumpsys audio").split("\n"))
        {
            if (line.contains("Communication route clients:"))
            {
                inList = true;
                continue;
            }
            if (inList && line.trim().isEmpty())
            {
                break;
            }
            if (inList)
            {
                final int at = line.indexOf("pid: " + pid);
                if (at >= 0 && NO_DIGIT_AFTER.matcher(line.substring(at + 5 + pid.length())).matches())
                {
                    return line.trim();
                }
            }
        }
        return "none";
    }

    @NonNull
    private static Set<Integer> usages()
    {
        final Set<Integer> found = new HashSet<>();
        for (final AudioPlaybackConfiguration c : audio().getActivePlaybackConfigurations())
        {
            found.add(c.getAudioAttributes().getUsage());
        }
        return found;
    }

    private static int displayState()
    {
        final DisplayManager displays = (DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE);
        return displays.getDisplay(Display.DEFAULT_DISPLAY).getState();
    }

    @NonNull
    private static AudioManager audio()
    {
        return (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
    }

    /** What the system says now, into the app's files (kqear/), for the walk to take. */
    private static void snapshot(@NonNull final String point)
    {
        final long now = System.currentTimeMillis();
        final String[][] dumps = {{"audio", "dumpsys audio"}, {"power", "dumpsys power"},
                                  {"display", "dumpsys display"}, {"sensors", "dumpsys sensorservice"},
                                  {"activities", "dumpsys activity activities"},
                                  {"policy", "dumpsys media.audio_policy"}};
        for (final String[] dump : dumps)
        {
            save(now, point, dump[0], shell(dump[1]));
        }
        log("snapshot " + point);
    }

    /**
     * The audio server's tracks now, as a snapshot goes, each with its session and the process that made it: only the
     * app's own and those of one of {@code sessions} (the app's players' sessions, whoever made the track), under the
     * lines of their threads and columns; no other app's.
     */
    private static void tracks(@NonNull final String point, final int... sessions)
    {
        final String self = Integer.toString(Process.myPid());
        final Set<String> ours = new HashSet<>();
        for (final int session : sessions)
        {
            if (session > 0)
            {
                ours.add(Integer.toString(session));
            }
        }
        final StringBuilder kept = new StringBuilder();
        for (final String line : shell("dumpsys media.audio_flinger").split("\n"))
        {
            final String[] words = line.trim().split("\\s+");
            boolean keep = line.trim().startsWith("Output thread") || line.trim().startsWith("Input thread")
                           || line.contains(" Client Session ");
            // A track's line: its id, yes or no for active, then the process that made it and its session.
            for (int i = 0; !keep && i + 2 < words.length; i++)
            {
                if ("yes".equals(words[i]) || "no".equals(words[i]))
                {
                    keep = self.equals(words[i + 1]) || ours.contains(words[i + 2]);
                    break;
                }
            }
            if (keep)
            {
                kept.append(line).append('\n');
            }
        }
        save(System.currentTimeMillis(), point, "tracks", kept.toString());
        log("tracks " + point + ": the app's process " + self + ", its sessions " + ours);
    }

    private static void save(final long now, @NonNull final String point, @NonNull final String name,
                             @NonNull final String text)
    {
        final File dir = new File(app.getFilesDir(), "kqear");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        // The wall clock first: the snapshots of all the tests of a window, one process each, in their order.
        final File file = new File(dir, String.format(Locale.ROOT, "%tH%<tM%<tS-%s-%s.txt", now, point, name));
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        catch (IOException e)
        {
            throw new AssertionError("the snapshot " + file.getName() + " not written: " + e, e);
        }
    }

    @NonNull
    private static String shell(@NonNull final String command)
    {
        final ParcelFileDescriptor out = ui.executeShellCommand(command);
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(out))
        {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            final byte[] buffer = new byte[16_384];
            int n;
            while ((n = in.read(buffer)) > 0)
            {
                bytes.write(buffer, 0, n);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("the shell's " + command + ": " + e, e);
        }
    }

    // ---- the sensor, moved by the walk ----

    /** The test's own listener of the proximity sensor: what the console set, as the phone reads it. */
    private void readTheSensor()
    {
        if (readings != null)
        {
            return;
        }
        final SensorManager sensors = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        final Sensor proximity = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        assertNotNull("a proximity sensor", proximity);
        range = proximity.getMaximumRange();
        log("the proximity sensor '" + proximity.getName() + "', its range " + range + ", wake-up "
            + proximity.isWakeUpSensor());
        final HandlerThread thread = new HandlerThread("kq-ear-sensor");
        thread.start();
        readingThread = thread;
        readings = new SensorEventListener()
        {
            @Override
            public void onSensorChanged(final SensorEvent event)
            {
                if (event.values != null && event.values.length > 0)
                {
                    last = event.values[0];
                    Log.i(TAG, "read proximity " + last);
                }
            }

            @Override
            public void onAccuracyChanged(final Sensor sensor, final int accuracy)
            {
            }
        };
        sensors.registerListener(readings, proximity, SensorManager.SENSOR_DELAY_NORMAL,
                                 new Handler(thread.getLooper()));
    }

    private void near()
    {
        ask(0f);
    }

    /** Far: the sensor's own range, which is never near (EarPlayback.near: closer than the range). */
    private void far()
    {
        readTheSensor();
        ask(range);
    }

    private void ask(final float value)
    {
        readTheSensor();
        say(value);
        final boolean came = waitFor(() -> Math.abs(last - value) < 0.01f, SENSOR_WAIT_MS);
        // The test's own listener, not the app's: no reading at all is the phone's sensor, a reading other than the one
        // asked is the walk's console.
        needs(came || !Float.isNaN(last), "the proximity sensor gave the test's own listener no reading at all in "
              + SENSOR_WAIT_MS + " ms: the values of the console (the walk sets them as the test asks) do not come to"
              + " this phone");
        assertTrue("the proximity " + value + " the test asked for came to the phone (the walk has the console set it);"
                   + " it reads " + last, came);
    }

    /**
     * The line the walk reads: the value asked, and one of the same side to set first (near: a tenth of the range;
     * far: twice the range), so that the phone reads the value asked again even when it is the one already set, and
     * the ear never sees the other side on the way.
     */
    private void say(final float value)
    {
        final float way = (value < range) ? range / 10f : range * 2f;
        Log.i(TAG, String.format(Locale.ROOT, "ask proximity %.3f by way of %.3f", value, way));
    }

    // ---- the screen, the note and the circle ----

    /** The app's first screen in front, watched: its stages are kept from now on. */
    @NonNull
    private Activity front()
    {
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(app.getPackageName());
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        final Activity found = steady();
        assertNotNull("a screen of the app that stays in front", found);
        screen = found;
        watcher = (activity, stage) -> {
            if (activity == found)
            {
                stages.add(stage + " at " + SystemClock.uptimeMillis());
                if (stage == Stage.PAUSED && pausedAt < 0L)
                {
                    pausedAt = SystemClock.uptimeMillis();
                }
            }
        };
        final ActivityLifecycleCallback w = watcher;
        onMain(() -> {
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(w);
            final LinearLayout made = new LinearLayout(found);
            made.setOrientation(LinearLayout.VERTICAL);
            found.addContentView(made, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                   Gravity.CENTER));
            column = made;
            return null;
        });
        return found;
    }

    @NonNull
    private LinearLayout column()
    {
        assertNotNull(column);
        return column;
    }

    /** The screen in front, a sent note's player in it with {@code ms} of silence, and the screen said shown. */
    private void voiceInFront(final int ms)
    {
        final Activity shown = front();
        note = silence("kq-ear-" + ms + ".wav", ms).getAbsolutePath();
        final String path = note;
        onMain(() -> {
            final View row = LayoutInflater.from(shown).inflate(R.layout.message_list_ft_outgoing, null, false);
            final View player = row.findViewById(R.id.ft_audio_player);
            ((ViewGroup) player.getParent()).removeView(player);
            player.setVisibility(View.VISIBLE);
            column().addView(player, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
            ((me.jagar.chatvoiceplayerlibrary.VoicePlayerView) player).setAudio(path);
            listen = player.findViewById(R.id.imgPlay);
            pause = player.findViewById(R.id.imgPause);
            return null;
        });
        settle();
        shown();
    }

    /** The screen in front stands for the conversation: it says it is shown, as a conversation's onResume says. */
    private void shown()
    {
        final Activity shown = screen;
        assertNotNull(shown);
        onMain(() -> {
            EarPlayback.chatShown(shown);
            return null;
        });
    }

    /** Listen, as a tap on it: the note plays. */
    private void play()
    {
        assertNotNull(listen);
        assertTrue("Listen takes the tap", onMain(() -> listen.performClick()));
        assertTrue("the note plays", waitFor(ChatVoicePlaybackManager::isPlaying, 5_000L));
    }

    private void tapCircle()
    {
        final CircleTileView t = tile;
        assertNotNull(t);
        onMain(() -> {
            CirclePlayback.tap(t);
            return null;
        });
    }

    private int voicePlace()
    {
        final String path = note;
        assertNotNull(path);
        return ChatVoicePlaybackManager.positionMs(path);
    }

    /** The voice notes' player itself, to tell one made again from the one before. */
    @Nullable
    private static Object voicePlayer()
    {
        try
        {
            final Field field = ChatVoicePlaybackManager.class.getDeclaredField("mp");
            field.setAccessible(true);
            synchronized (ChatVoicePlaybackManager.class)
            {
                return field.get(null);
            }
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("the voice notes' player: " + e, e);
        }
    }

    /** The audio session of a voice notes' player, -1 for none or one let go. */
    private static int sessionOf(@Nullable final Object player)
    {
        try
        {
            return (player instanceof MediaPlayer) ? ((MediaPlayer) player).getAudioSessionId() : -1;
        }
        catch (IllegalStateException e)
        {
            return -1;
        }
    }

    /** The encoder the circle recorder gets for its pictures: the system's first for AVC, as CircleEncoder asks. */
    @NonNull
    private static String circleEncoder() throws IOException
    {
        final MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try
        {
            return codec.getName();
        }
        finally
        {
            codec.release();
        }
    }

    /** The place of the circle that plays, on the player's own thread. */
    private long circlePlace()
    {
        return onMain(() -> {
            try
            {
                final Field field = CirclePlayback.class.getDeclaredField("player");
                field.setAccessible(true);
                final ExoPlayer player = (ExoPlayer) field.get(null);
                return (player == null) ? -1L : player.getCurrentPosition();
            }
            catch (ReflectiveOperationException e)
            {
                throw new AssertionError("the circle's player: " + e, e);
            }
        });
    }

    @NonNull
    private static EarState.Mode mode()
    {
        return onMain(EarPlayback::mode);
    }

    /**
     * A WAV of {@code ms} of silence, 48 kHz mono 16-bit, in the app's cache, as a sent note lies. 48 kHz as a voice
     * note's AAC plays: a buffer the system reads from a WAV is 32 KB, a third of a second at 48 kHz, where at 8 kHz it
     * held two seconds, and on Android 9 such a note ended with an error of its decoder's (a stall to its watchdog, it
     * seems) instead of its end.
     */
    @NonNull
    private static File silence(@NonNull final String name, final int ms)
    {
        final int rate = 48_000;
        final int data = (int) ((long) rate * ms / 1000L) * 2;
        final ByteBuffer wav = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + data)
           .put("WAVE".getBytes(StandardCharsets.US_ASCII));
        wav.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
           .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(data);
        final File file = new File(app.getCacheDir(), name);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(wav.array());
        }
        catch (IOException e)
        {
            throw new AssertionError("the note not written: " + e, e);
        }
        return file;
    }

    // ---- as the other device tests ----

    private static void settle()
    {
        instr.waitForIdleSync();
        SystemClock.sleep(500L);
        instr.waitForIdleSync();
    }

    private static void log(@NonNull final String line)
    {
        Log.i(TAG, "check " + line);
    }

    /**
     * A screen of the app that stays in front: the same one resumed for three seconds, never the start's trampoline
     * (StartMainActivityWrapper), which hands on to the next screen and goes.
     */
    @Nullable
    private static Activity steady()
    {
        Activity last = null;
        long since = 0L;
        final long end = SystemClock.uptimeMillis() + 60_000L;
        while (SystemClock.uptimeMillis() < end)
        {
            final Activity now = resumed();
            if ((now == null) || (now instanceof StartMainActivityWrapper))
            {
                last = null;
            }
            else if (now != last)
            {
                last = now;
                since = SystemClock.uptimeMillis();
            }
            else if (SystemClock.uptimeMillis() - since >= 3000L)
            {
                return now;
            }
            SystemClock.sleep(250L);
        }
        return null;
    }

    @Nullable
    private static Activity resumed()
    {
        return onMain(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                return a;
            }
            return null;
        });
    }

    /**
     * What {@code what} gives on the main thread. What fails there fails the test on its own thread: a failure on the
     * main thread would end the app's process, and the run with it.
     */
    private static <T> T onMain(@NonNull final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        instr.runOnMainSync(() -> {
            try
            {
                got.set(what.get());
            }
            catch (Throwable t)
            {
                thrown.set(t);
            }
        });
        if (thrown.get() != null)
        {
            throw new AssertionError("on the main thread: " + thrown.get(), thrown.get());
        }
        return got.get();
    }

    private static boolean waitFor(@NonNull final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(100L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
