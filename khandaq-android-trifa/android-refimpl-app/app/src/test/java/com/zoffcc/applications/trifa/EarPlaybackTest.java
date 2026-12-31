package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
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
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a voice note heard with the phone at the ear, with the app's player
 * and Robolectric's phone (EarTestRig): the communication mode, the earpiece and the screen lock at the ear, the note
 * made again for the voice call stream at the same place and playing on; taken from the ear it pauses and everything
 * goes back, Android 11's speakerphone included; headphones, a phone without the sensor, the earpiece or the lock, and
 * a chat that is not on the screen change nothing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class EarPlaybackTest
{
    private static final int NOTE_MS = 180_000;

    private final List<String> files = new ArrayList<>();
    private final List<MediaPlayer> made = new ArrayList<>();
    private ActivityController<Activity> screen;
    private Activity chat;
    private Context app;

    /** The app waits for the threads of the ear and of the players as long as the tests do. */
    @Rule
    public final TestRule patient = EarTestRig.patient();

    @Before
    public void aChat()
    {
        app = ApplicationProvider.getApplicationContext();
        EarPlayback.forget();
        PlaybackFocus.remember(app);
        ShadowMediaPlayer.setCreateListener((player, shadow) -> made.add(player));
        screen = Robolectric.buildActivity(Activity.class).setup();
        chat = screen.get();
    }

    @After
    public void nothingPlays()
    {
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
    }

    @AfterClass
    public static void theAppWaitsAsOnAPhoneAgain()
    {
        EarTestRig.assertPhoneWaits();
    }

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

    @Test
    public void at_the_ear_the_mode_the_earpiece_and_the_screen_lock_are_set()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        playing();
        assertEquals(EarState.Mode.WATCHING, EarPlayback.mode());
        assertFalse("not before the ear", EarTestRig.screenOff());

        phone.raised();

        assertEquals(EarState.Mode.EAR, EarPlayback.mode());
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, phone.audio.getMode());
        assertNotNull(phone.audio.getCommunicationDevice());
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, phone.audio.getCommunicationDevice().getType());
        assertTrue("the screen goes off near the ear", EarTestRig.screenOff());
        assertEquals("khandaq:ear", shadowOf(EarTestRig.lock()).getTag());
        assertTrue(EarPlayback.atTheEar());
        assertTrue("a new message's sound keeps quiet at the ear, as in a call", KhandaqSounds.inCall(app));
    }

    @Test
    public void near_is_closer_than_5_cm_or_than_the_whole_range()
    {
        assertTrue(EarPlayback.near(0f, 5f));
        assertTrue(EarPlayback.near(4.9f, 5f));
        assertFalse(EarPlayback.near(5f, 5f));
        assertTrue("a sensor of 8 cm, 4 cm away", EarPlayback.near(4f, 8f));
        assertFalse("a sensor of 8 cm, 5 cm away", EarPlayback.near(5f, 8f));
        assertTrue("a sensor that says only 0 or 1", EarPlayback.near(0f, 1f));
        assertFalse(EarPlayback.near(1f, 1f));
        assertFalse("no reading", EarPlayback.near(-1f, 5f));
    }

    @Test
    public void the_outputs_outside_the_phone()
    {
        for (final int type : new int[]{AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                                        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
                                        AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEADSET,
                                        AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HDMI,
                                        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_DOCK})
        {
            assertTrue("type " + type, EarPlayback.outside(type));
        }
        for (final int type : new int[]{AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                                        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE, AudioDeviceInfo.TYPE_TELEPHONY,
                                        AudioDeviceInfo.TYPE_REMOTE_SUBMIX, AudioDeviceInfo.TYPE_UNKNOWN})
        {
            assertFalse("type " + type, EarPlayback.outside(type));
        }
    }

    @Test
    public void the_next_voice_note_at_the_ear_starts_in_the_earpiece()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        playing();
        phone.raised();
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());

        // The next one of a chain, or another tapped at the ear.
        final String next = file("voice_5E6F7A8B.file.m4a");
        ChatVoicePlaybackManager.play(next, false);
        EarTestRig.idle();

        assertTrue(ChatVoicePlaybackManager.isActivePath(next));
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(AudioManager.STREAM_VOICE_CALL, shadowOf(newest()).getTheAudioStreamType());
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());
        assertTrue(EarTestRig.screenOff());
    }

    @Test
    public void the_voice_note_goes_on_from_the_same_place_in_the_ear()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        final String note = playing();
        final int at = ChatVoicePlaybackManager.positionMs(note);
        final MediaPlayer before = newest();
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(before).getTheAudioStreamType());

        phone.raised();

        final MediaPlayer after = newest();
        assertNotSame("a player made for the earpiece", before, after);
        assertEquals(AudioManager.STREAM_VOICE_CALL, shadowOf(after).getTheAudioStreamType());
        assertTrue("it plays on", ChatVoicePlaybackManager.isPlaying());
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
        final int there = ChatVoicePlaybackManager.positionMs(note);
        assertTrue("from where it was (" + at + "), not from its start: " + there,
                   there >= at && there <= at + EarState.START_MS + 200);
        assertEquals("the old player is let go", ShadowMediaPlayer.State.END, shadowOf(before).getState());
        EarTestRig.clock(1_000L);
        assertEquals("and goes on from there", there + 1_000, ChatVoicePlaybackManager.positionMs(note));
    }

    @Test
    public void away_pauses_and_puts_the_mode_the_device_and_the_screen_back()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        final String note = playing();
        phone.raised();
        assertTrue(EarTestRig.screenOff());

        phone.lowered();

        assertEquals(EarState.Mode.OFF, EarPlayback.mode());
        assertFalse("it pauses: a private message never turns loud", ChatVoicePlaybackManager.isPlaying());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull("the earpiece is no longer asked for", phone.audio.getCommunicationDevice());
        assertFalse(EarTestRig.screenOff());
        assertEquals("the phone is away: the screen at once", 0, EarPlayback.lockLetGoWith);
        assertFalse(phone.listened());
        assertFalse("the sounds of new messages as before", KhandaqSounds.inCall(app));
        final int at = ChatVoicePlaybackManager.positionMs(note);

        // Play goes on through the loudspeaker, from where it paused.
        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
        assertEquals(at, ChatVoicePlaybackManager.positionMs(note));
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
    }

    @Test
    public void headphones_change_nothing()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        shadowOf(phone.audio).addOutputDevice(EarTestRig.device(AudioDeviceInfo.TYPE_WIRED_HEADPHONES), false);
        playing();

        phone.raised();

        assertEquals(EarState.Mode.WATCHING, EarPlayback.mode());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertTrue(EarTestRig.lock() == null);
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
    }

    @Test
    public void bluetooth_that_comes_at_the_ear_takes_the_sound_without_a_pause()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        final String note = playing();
        phone.raised();
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());

        shadowOf(phone.audio).addOutputDevice(EarTestRig.device(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP), true);
        EarTestRig.idle();

        assertEquals(EarState.Mode.WATCHING, EarPlayback.mode());
        assertTrue("no pause: it goes on in the headphones", ChatVoicePlaybackManager.isPlaying());
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull(phone.audio.getCommunicationDevice());
        assertFalse(EarTestRig.screenOff());
        assertEquals("still at the ear: the screen waits for the phone to leave it",
                     PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY, EarPlayback.lockLetGoWith);
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
    }

    @Test
    @Config(sdk = 30)
    public void on_android_11_the_speakerphone_switch_is_put_back()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        phone.audio.setSpeakerphoneOn(true);
        playing();

        phone.raised();

        assertEquals(EarState.Mode.EAR, EarPlayback.mode());
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, phone.audio.getMode());
        assertFalse("the earpiece, not the loudspeaker", phone.audio.isSpeakerphoneOn());
        assertEquals(AudioManager.STREAM_VOICE_CALL, shadowOf(newest()).getTheAudioStreamType());

        phone.lowered();

        assertTrue("as it was before the ear", phone.audio.isSpeakerphoneOn());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertFalse(ChatVoicePlaybackManager.isPlaying());
    }

    @Test
    public void without_earpiece_sensor_or_screen_lock_nothing_changes()
    {
        new EarTestRig(app, false, true, true);
        playing();
        assertEquals("no sensor", EarState.Mode.OFF, EarPlayback.mode());
        EarPlayback.forget();
        ChatVoicePlaybackManager.pause();

        new EarTestRig(app, true, false, true);
        playing();
        assertEquals("no earpiece", EarState.Mode.OFF, EarPlayback.mode());
        EarPlayback.forget();
        ChatVoicePlaybackManager.pause();

        final EarTestRig noLock = new EarTestRig(app, true, true, false);
        playing();
        assertEquals("no screen lock", EarState.Mode.OFF, EarPlayback.mode());
        noLock.raised();
        assertEquals(AudioManager.MODE_NORMAL, noLock.audio.getMode());
        assertFalse(noLock.listened());
    }

    @Test
    public void the_sensor_is_listened_to_only_while_sound_plays_in_a_chat()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        EarPlayback.chatShown(chat);
        assertFalse("a chat, nothing plays", phone.listened());

        final String note = playing();
        assertTrue(phone.listened());

        ChatVoicePlaybackManager.pause();
        EarTestRig.later(400L);
        assertFalse("paused, the focus let go", phone.listened());

        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        assertTrue(phone.listened());
        EarPlayback.chatHidden(chat);
        assertFalse("the chat went; the note plays on behind it", phone.listened());
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        phone.raised();
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());

        EarPlayback.chatShown(chat);
        assertTrue("any chat on the screen again", phone.listened());
    }

    @Test
    public void the_end_at_the_ear_puts_the_route_back_and_the_screen_waits_for_far()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        playing();
        phone.raised();
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());

        // It stops, and nothing follows it: the focus goes after its settle.
        ChatVoicePlaybackManager.pause();
        EarTestRig.later(400L);

        assertEquals(EarState.Mode.OFF, EarPlayback.mode());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull(phone.audio.getCommunicationDevice());
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
        assertFalse(EarTestRig.screenOff());
        assertEquals("still at the ear: the screen stays off until the phone leaves it",
                     PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY, EarPlayback.lockLetGoWith);
        assertFalse(phone.listened());
    }

    @Test
    public void leaving_the_chat_at_the_ear_pauses_and_puts_everything_back()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        final String note = playing();
        phone.raised();
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());

        // The power key at the ear, or another screen over the chat.
        EarPlayback.chatHidden(chat);

        assertEquals(EarState.Mode.OFF, EarPlayback.mode());
        assertFalse("it pauses", ChatVoicePlaybackManager.isPlaying());
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
        assertFalse(EarTestRig.screenOff());
        assertEquals("still at the ear: the screen waits for the phone to leave it",
                     PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY, EarPlayback.lockLetGoWith);
        assertFalse(phone.listened());

        // The audio is put back on its own thread, and the note made again for the media after it.
        EarTestRig.idle();
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull(phone.audio.getCommunicationDevice());
        assertEquals(AudioManager.STREAM_MUSIC, shadowOf(newest()).getTheAudioStreamType());
        assertFalse(ChatVoicePlaybackManager.isPlaying());
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
    }

    @Test
    public void a_call_or_a_recording_keeps_the_speaker()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        final String note = playing();
        // Another app's call holds the communication mode.
        phone.audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        phone.raised();
        assertEquals(EarState.Mode.WATCHING, EarPlayback.mode());
        assertTrue(EarTestRig.lock() == null);
        phone.audio.setMode(AudioManager.MODE_NORMAL);

        phone.lowered();
        phone.raised();
        assertEquals(EarState.Mode.EAR, EarPlayback.mode());

        ChatVoiceSessionHelper.onVoiceRecordingStarting();

        assertEquals("the ear goes at once, before the recording sets up its audio", EarState.Mode.OFF,
                     EarPlayback.mode());
        assertEquals(AudioManager.MODE_NORMAL, phone.audio.getMode());
        assertNull(phone.audio.getCommunicationDevice());
        assertFalse(ChatVoicePlaybackManager.isPlaying());
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
    }

    // ------------------------------------------------------------------------------------------------ helpers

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
}
