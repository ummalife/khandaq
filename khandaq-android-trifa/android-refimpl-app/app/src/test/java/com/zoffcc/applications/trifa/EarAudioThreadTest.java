package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Looper;
import android.os.PowerManager;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestRule;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): what the ear asks of the audio goes on a thread of its own, in the
 * order it was asked, and the main thread does not wait for it. The audio of the test (EarAudioShadow) holds one call
 * as a phone's takes a fifth of a second for the normal mode: away from the ear the note has paused at once, a near
 * meanwhile goes after it, headphones take the note once the audio is back, a far before the route is done leaves
 * nothing at the ear, a recording and a call of the app's own wait for the audio before they set up theirs, a call
 * that starts while the route is under way keeps its mode and device, and the audio's thread does not wait for itself.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = {EarAudioShadow.class, EarAudioShadow.CountedLock.class})
public class EarAudioThreadTest
{
    private static final int NOTE_MS = 180_000;
    private static final String AUDIO = EarTestRig.AUDIO_THREAD;
    private static final String NORMAL = "mode " + AudioManager.MODE_NORMAL;
    private static final String COMMUNICATION = "mode " + AudioManager.MODE_IN_COMMUNICATION;
    private static final String EARPIECE = "device " + AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;

    private final List<String> files = new ArrayList<>();
    private final List<MediaPlayer> made = new CopyOnWriteArrayList<>();
    private ActivityController<Activity> screen;
    private Activity chat;
    private Context app;
    private EarTestRig phone;
    private AudioManager callAudioBefore;
    private boolean speakerBefore;

    /** The app waits for the threads of the ear and of the players as long as the tests do. */
    @Rule
    public final TestRule patient = EarTestRig.patient();

    @Before
    public void aChat()
    {
        app = ApplicationProvider.getApplicationContext();
        EarAudioShadow.reset();
        EarPlayback.forget();
        ChatVoicePlaybackManager.releaseAll();
        EarTestRig.idle();
        PlaybackFocus.remember(app);
        ShadowMediaPlayer.setCreateListener((player, shadow) -> made.add(player));
        screen = Robolectric.buildActivity(Activity.class).setup();
        chat = screen.get();
        phone = EarTestRig.phone(app);
        callAudioBefore = MainActivity.audio_manager_s;
        speakerBefore = Callstate.audio_speaker;
        noCall();
    }

    @After
    public void nothingPlays()
    {
        // Nothing may stay held: what follows waits for the audio.
        EarAudioShadow.release();
        EarPlayback.forget();
        for (final String path : files)
        {
            ChatVoicePlaybackManager.stopAndForget(path);
        }
        ChatVoicePlaybackManager.releaseAll();
        PlaybackFocus.release();
        EarTestRig.idle();
        ShadowMediaPlayer.setCreateListener(null);
        PlaybackFocus.remember(null);
        VoicePlaybackSpeed.current = VoicePlaybackSpeed.NORMAL;
        screen.pause().stop().destroy();
        noCall();
        Callstate.audio_speaker = speakerBefore;
        MainActivity.audio_manager_s = callAudioBefore;
        EarAudioShadow.reset();
    }

    @AfterClass
    public static void theAppWaitsAsOnAPhoneAgain()
    {
        EarTestRig.assertPhoneWaits();
    }

    @Test
    public void away_returns_while_the_mode_waits()
    {
        final String note = atTheEar();
        EarAudioShadow.forgetCalls();
        EarAudioShadow.hold(NORMAL);

        phone.lowered();

        assertTrue("the normal mode waits for the audio", EarAudioShadow.holding());
        assertEquals(EarState.Mode.OFF, EarPlayback.mode());
        assertFalse("it paused at once", ChatVoicePlaybackManager.isPlaying());
        assertFalse("the screen at once", EarTestRig.screenOff());
        assertEquals("the earpiece let go on the audio's thread, and nothing of the audio on the main thread",
                     List.of("clear on " + AUDIO), EarAudioShadow.calls());
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, phone.audio.getMode());

        EarAudioShadow.release();
        EarTestRig.idle();

        assertEquals(List.of("clear on " + AUDIO, NORMAL + " on " + AUDIO), EarAudioShadow.calls());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull(phone.audio.getCommunicationDevice());
        assertEquals("the note made again for the media once the audio is back", AudioManager.STREAM_MUSIC,
                     shadowOf(newest()).getTheAudioStreamType());
        assertFalse(ChatVoicePlaybackManager.isPlaying());
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
    }

    @Test
    public void a_near_while_the_unroute_waits_goes_after_it()
    {
        final String note = playing();
        EarAudioShadow.forgetCalls();
        EarAudioShadow.hold(COMMUNICATION);
        phone.raised();
        assertTrue("the route waits for the audio", EarAudioShadow.holding());

        // Away before the audio is there: the unroute waits behind the route. During an unroute the mode is still the
        // one of the ear, a call for KhandaqSounds.inCall, so a near then is not taken; one while it waits is.
        phone.lowered();
        assertEquals(EarState.Mode.OFF, EarPlayback.mode());
        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        phone.raised();
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());
        assertTrue("still the first route", EarAudioShadow.holding());
        assertFalse(EarPlayback.atTheEar());

        // The three asks done on the audio's thread, then what each told the main thread, one at a time: the first two
        // change nothing, the last brings the ear once, and it stays.
        EarAudioShadow.release();
        EarTestRig.threadsAtRest();
        final ShadowLooper main = shadowOf(Looper.getMainLooper());
        final List<String> seen = new ArrayList<>();
        while (!main.isIdle())
        {
            main.runOneTask();
            seen.add(earNow());
        }
        EarTestRig.idle();
        final String before = "not at the ear, players 1, locks 0";
        final String after = "at the ear, players 2, locks 1";
        assertTrue(seen.toString(), seen.indexOf(after) >= 2);
        for (int i = 0; i < seen.size(); i++)
        {
            assertEquals(seen.toString(), (i < seen.indexOf(after)) ? before : after, seen.get(i));
        }
        assertEquals(after, earNow());

        assertEquals("the route, the unroute and the route again, in the order asked, each on the audio's thread",
                     List.of(COMMUNICATION + " on " + AUDIO, EARPIECE + " on " + AUDIO, "clear on " + AUDIO,
                             NORMAL + " on " + AUDIO, COMMUNICATION + " on " + AUDIO, EARPIECE + " on " + AUDIO),
                     EarAudioShadow.calls());
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());
        assertTrue(EarPlayback.atTheEar());
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, phone.audio.getMode());
        assertNotNull(phone.audio.getCommunicationDevice());
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, phone.audio.getCommunicationDevice().getType());
        assertEquals("one player made for the earpiece, by the last route", 2, made.size());
        assertEquals("the screen lock taken once", 1, EarAudioShadow.CountedLock.taken());
        assertEquals(AudioManager.STREAM_VOICE_CALL, shadowOf(newest()).getTheAudioStreamType());
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertTrue(EarTestRig.screenOff());
    }

    @Test
    public void bluetooth_at_the_ear_the_note_goes_on_after_the_unroute()
    {
        final String note = atTheEar();
        final int at = ChatVoicePlaybackManager.positionMs(note);
        EarAudioShadow.hold(NORMAL);

        shadowOf(phone.audio).addOutputDevice(EarTestRig.device(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP), true);
        EarTestRig.idle();

        assertTrue("the normal mode waits for the audio", EarAudioShadow.holding());
        assertEquals(EarState.Mode.WATCHING, EarPlayback.mode());
        assertTrue("no pause", ChatVoicePlaybackManager.isPlaying());
        assertEquals("still made for the earpiece while the audio is not back", AudioManager.STREAM_VOICE_CALL,
                     shadowOf(newest()).getTheAudioStreamType());
        assertFalse(EarTestRig.screenOff());
        assertEquals("the screen waits for the phone to leave the ear",
                     PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY, EarPlayback.lockLetGoWith);

        EarAudioShadow.release();
        EarTestRig.idle();

        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
        assertTrue("it plays on in the headphones", ChatVoicePlaybackManager.isPlaying());
        assertEquals("from where it was", at, ChatVoicePlaybackManager.positionMs(note));
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull(phone.audio.getCommunicationDevice());
    }

    @Test
    public void a_far_before_the_route_is_done_leaves_nothing_at_the_ear()
    {
        playing();
        EarAudioShadow.forgetCalls();
        EarAudioShadow.hold(COMMUNICATION);

        phone.raised();
        assertTrue("the route waits for the audio", EarAudioShadow.holding());
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());
        assertFalse("nothing at the ear before the audio is there", EarPlayback.atTheEar());
        phone.lowered();
        assertEquals(EarState.Mode.OFF, EarPlayback.mode());
        assertFalse(ChatVoicePlaybackManager.isPlaying());

        EarAudioShadow.release();
        EarTestRig.idle();

        assertEquals("the route and then the unroute, both asked",
                     List.of(COMMUNICATION + " on " + AUDIO, EARPIECE + " on " + AUDIO, "clear on " + AUDIO,
                             NORMAL + " on " + AUDIO), EarAudioShadow.calls());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull(phone.audio.getCommunicationDevice());
        assertTrue("the screen lock never taken", EarTestRig.lock() == null);
        assertFalse(EarPlayback.atTheEar());
        assertEquals("no player made for the earpiece", 1, made.size());
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
    }

    @Test
    public void an_ear_the_audio_refuses_keeps_the_speaker()
    {
        shadowOf(phone.audio).lockCommunicationDevice(true);
        playing();

        phone.raised();

        assertEquals(EarState.Mode.WATCHING, EarPlayback.mode());
        assertFalse(EarPlayback.atTheEar());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertTrue(EarTestRig.lock() == null);
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
        phone.reading(true);
        assertEquals("a near again without a far between is nothing", EarState.Mode.WATCHING, EarPlayback.mode());
    }

    @Test
    public void a_recording_at_the_ear_starts_once_the_mode_is_back()
    {
        final String note = atTheEar();
        EarAudioShadow.hold(NORMAL);
        // The normal mode goes on once the recording waits for it, however long the machine takes to get there.
        final Thread letGo = EarAudioShadow.releaseOnceAwaited(Thread.currentThread());

        ChatVoiceSessionHelper.onVoiceRecordingStarting();

        assertTrue("the normal mode was held on the audio's thread", EarAudioShadow.caught());
        assertFalse(EarAudioShadow.holding());
        assertEquals("the normal mode before the recording sets up its audio", AudioManager.MODE_NORMAL,
                     phone.audio.getMode());
        assertEquals("it waited for the audio until it was done",
                     List.of("a recording waited for the audio of the ear"), waits("a recording"));
        join(letGo);
        EarTestRig.idle();
        assertEquals(EarState.Mode.OFF, EarPlayback.mode());
        assertFalse(ChatVoicePlaybackManager.isPlaying());
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
        assertNull(phone.audio.getCommunicationDevice());
    }

    @Test
    public void a_call_during_the_unroute_keeps_its_mode()
    {
        atTheEar();
        MainActivity.audio_manager_s = phone.audio;
        EarAudioShadow.forgetCalls();
        EarAudioShadow.hold(NORMAL);
        phone.lowered();
        assertTrue("the normal mode waits for the audio", EarAudioShadow.holding());

        // A call of the app's own starts and sets its mode while the audio is not back.
        final Thread letGo = EarAudioShadow.releaseIn(200L);
        Callstate.state = 1;
        HelperGeneric.set_calling_audio_mode();
        join(letGo);
        EarTestRig.idle();

        assertEquals("the ear's normal mode first, the call's after it",
                     List.of("clear on " + AUDIO, NORMAL + " on " + AUDIO, COMMUNICATION + " on main"),
                     EarAudioShadow.calls());
        assertEquals("the call's mode", AudioManager.MODE_IN_COMMUNICATION, phone.audio.getMode());
    }

    @Test
    public void a_call_to_the_earpiece_during_the_unroute_keeps_its_device()
    {
        atTheEar();
        MainActivity.audio_manager_s = phone.audio;
        EarAudioShadow.forgetCalls();
        EarAudioShadow.hold("clear");
        phone.lowered();
        assertTrue("the earpiece let go waits for the audio", EarAudioShadow.holding());

        final Thread letGo = EarAudioShadow.releaseIn(200L);
        Callstate.state = 1;
        try
        {
            HelperGeneric.set_audio_to_ear(phone.audio);
        }
        catch (UnsatisfiedLinkError recordingPreset)
        {
            // The call's recording preset is native, and comes after what this test reads.
        }
        join(letGo);
        EarTestRig.idle();

        assertEquals("the ear's unroute first, the call's earpiece and mode after it",
                     List.of("clear on " + AUDIO, NORMAL + " on " + AUDIO, EARPIECE + " on main",
                             COMMUNICATION + " on main"), EarAudioShadow.calls());
        assertNotNull("the call's earpiece stays", phone.audio.getCommunicationDevice());
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, phone.audio.getCommunicationDevice().getType());
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, phone.audio.getMode());
    }

    @Test
    public void a_call_that_starts_while_the_route_waits_keeps_its_mode_and_device()
    {
        playing();
        MainActivity.audio_manager_s = phone.audio;
        EarAudioShadow.forgetCalls();
        EarAudioShadow.hold(COMMUNICATION);
        phone.raised();
        assertTrue("the route waits for the audio", EarAudioShadow.holding());
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());

        final Thread letGo = EarAudioShadow.releaseIn(200L);
        Callstate.state = 1;
        HelperGeneric.set_calling_audio_mode();
        join(letGo);
        EarTestRig.idle();

        assertEquals("the route as it was asked, then the call's mode, and nothing after it",
                     List.of(COMMUNICATION + " on " + AUDIO, EARPIECE + " on " + AUDIO, COMMUNICATION + " on main"),
                     EarAudioShadow.calls());
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, phone.audio.getMode());
        assertNotNull(phone.audio.getCommunicationDevice());
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, phone.audio.getCommunicationDevice().getType());
        assertFalse("the ear does not come in a call", EarPlayback.atTheEar());
        assertEquals(EarState.Mode.WATCHING, EarPlayback.mode());
        assertTrue("the screen lock is not taken", EarTestRig.lock() == null);
        assertEquals("the note stays with the media", AudioManager.STREAM_MUSIC,
                     shadowOf(newest()).getTheAudioStreamType());
        assertEquals(1, made.size());
    }

    @Test
    public void an_await_on_the_ear_thread_returns_at_once()
    {
        playing();
        final AtomicLong tookMs = new AtomicLong(-1L);
        final AtomicLong askedOn = new AtomicLong(-1L);
        EarAudioShadow.before(COMMUNICATION, () -> {
            askedOn.set(Thread.currentThread().getId());
            final long from = System.nanoTime();
            EarPlayback.awaitAudio("the test");
            tookMs.set((System.nanoTime() - from) / 1_000_000L);
        });

        phone.raised();

        assertTrue("asked on the audio's thread", askedOn.get() >= 0L
                                                  && askedOn.get() != Looper.getMainLooper().getThread().getId());
        assertTrue("it came back", tookMs.get() >= 0L);
        assertEquals("it went on at once (" + tookMs.get() + " ms): no wait in the log", List.of(),
                     waits("the test"));
        assertTrue(EarPlayback.atTheEar());
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** A voice note of 3 minutes plays in the chat on the screen, 10 seconds in. */
    private String playing()
    {
        EarPlayback.chatShown(chat);
        final String note = file("voice_1A2B3C4D.file.m4a");
        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        EarTestRig.clock(10_000L);
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        return note;
    }

    /** The note plays at the ear: the earpiece, the voice call stream and the screen off. */
    private String atTheEar()
    {
        final String note = playing();
        phone.raised();
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());
        assertTrue(EarPlayback.atTheEar());
        assertEquals(AudioManager.STREAM_VOICE_CALL, shadowOf(newest()).getTheAudioStreamType());
        assertTrue(EarTestRig.screenOff());
        return note;
    }

    private String file(final String name)
    {
        final String path = "/kq-test/" + System.nanoTime() + "/" + name;
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(path), new ShadowMediaPlayer.MediaInfo(NOTE_MS, 0));
        files.add(path);
        return path;
    }

    private MediaPlayer newest()
    {
        assertFalse("no player made", made.isEmpty());
        return made.get(made.size() - 1);
    }

    /** Where the sound is, how many players were made and how often the screen lock was taken. */
    private String earNow()
    {
        return (EarPlayback.atTheEar() ? "at the ear" : "not at the ear") + ", players " + made.size() + ", locks "
               + EarAudioShadow.CountedLock.taken();
    }

    private static void noCall()
    {
        Callstate.state = 0;
        Callstate.audio_group_active = false;
        Callstate.audio_ngc_group_active = false;
    }

    /** The lines of EarPlayback.awaitAudio for {@code what}, without their milliseconds. */
    private static List<String> waits(final String what)
    {
        final List<String> found = new ArrayList<>();
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag("trifa.EarPlayback"))
        {
            if (item.msg.startsWith(what + " waited "))
            {
                found.add(item.msg.replaceAll(" waited [0-9]+ ms ", " waited "));
            }
        }
        return found;
    }

    private static void join(final Thread thread)
    {
        try
        {
            thread.join(EarTestRig.HANG_MS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
        assertFalse(thread.getName() + " ended", thread.isAlive());
    }
}
