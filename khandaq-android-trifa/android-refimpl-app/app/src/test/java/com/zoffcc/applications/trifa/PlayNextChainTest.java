package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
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
import org.robolectric.shadows.ShadowAudioManager;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.util.DataSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 29, docs/PLAY-NEXT.md): the next voice note or circle starts by itself, with the app's own players
 * (ChatVoicePlaybackManager on Robolectric's MediaPlayer, which plays nothing out loud; CirclePlayback) and a log of the
 * test in place of the conversation on the screen (PlayNextChain.Log): played to the end of its file, the next one
 * below plays, passing over a text and an audio file; a pause, a seek by hand to the end, a conversation left, a search
 * or a call end the chain; a circle next waits to be on screen; bytes coming by themselves are waited for, at most
 * 30 s, and a tap ends the wait; a circle heard with sound to its end starts the voice note after it; the log follows
 * the next one only when the one that ended was seen; the screen reader hears "Next voice message", under a lock once
 * it goes and only while the next one still plays (KHANDAQ SEC-01, docs/DESIGN-spaces.md 7.1).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PlayNextChainTest
{
    private static final int NOTE_MS = 2_000;
    /** A voice note longer than the life of a toast, which words held under a lock outlive (SEC-01). */
    private static final int LONG_NOTE_MS = 4 * 60_000;

    private final List<String> files = new ArrayList<>();
    private FakeLog log;

    /** The app waits for the threads of the ear and of the players as long as the tests do. */
    @Rule
    public final TestRule patient = EarTestRig.patient();

    /** The conversation of the test: rows in the log's order, each with its path. */
    static final class FakeLog implements PlayNextChain.Log
    {
        final List<PlayNext.Row> rows = new ArrayList<>();
        final List<String> paths = new ArrayList<>();
        boolean shown = true;
        boolean filtered = false;
        boolean group = false;
        RecyclerView list = null;

        FakeLog add(final PlayNext.Kind kind, final PlayNext.Bytes bytes, @Nullable final String path)
        {
            rows.add(new PlayNext.Row(100L + rows.size(), kind, true, bytes, false, false));
            paths.add(path);
            return this;
        }

        void setBytes(final int index, final PlayNext.Bytes bytes)
        {
            final PlayNext.Row r = rows.get(index);
            rows.set(index, new PlayNext.Row(r.id, r.kind, r.ours, bytes, r.hidden, r.deleted));
        }

        @Override
        public boolean shown()
        {
            return shown;
        }

        @Override
        public boolean filtered()
        {
            return filtered;
        }

        @Override
        public boolean group()
        {
            return group;
        }

        @Override
        public int count()
        {
            return rows.size();
        }

        @Override
        public long idAt(final int index)
        {
            return rows.get(index).id;
        }

        @Override
        public PlayNext.Row rowAt(final int index)
        {
            return rows.get(index);
        }

        @Nullable
        @Override
        public String pathAt(final int index)
        {
            return paths.get(index);
        }

        @Nullable
        @Override
        public RecyclerView list()
        {
            return list;
        }
    }

    @Before
    public void aConversation()
    {
        log = new FakeLog();
        PlayNextChain.logForTests = log;
        PlayNextChain.announcedForTests = null;
        CirclePlayback.reducedMotionForTests = true;
        CirclePlayback.powerSaverForTests = false;
        Callstate.state = 0;
        PlaybackFocus.remember(ApplicationProvider.getApplicationContext());
    }

    @After
    public void nothingPlays()
    {
        PlayNextChain.cancel();
        CirclePlayback.stopAll();
        for (final String path : files)
        {
            ChatVoicePlaybackManager.stopAndForget(path);
        }
        ChatVoicePlaybackManager.releaseAll();
        idle();
        PlaybackFocus.release();
        PlaybackFocus.remember(null);
        PlayNextChain.logForTests = null;
        PlayNextChain.wordsForTests = null;
        CirclePlayback.reducedMotionForTests = null;
        CirclePlayback.powerSaverForTests = null;
        VoicePlaybackSpeed.current = VoicePlaybackSpeed.NORMAL;
        Callstate.state = 0;
        ToastGate.HELD.clear();
        ToastGate.lockScreens = 0;
    }

    @AfterClass
    public static void theAppWaitsAsOnAPhoneAgain()
    {
        EarTestRig.assertPhoneWaits();
    }

    @Test
    public void played_to_its_end_the_next_voice_note_below_plays_passing_over_a_text_and_an_audio_file()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a)
           .add(PlayNext.Kind.TEXT, PlayNext.Bytes.HERE, null)
           .add(PlayNext.Kind.AUDIO, PlayNext.Bytes.HERE, note("song.mp3"))
           .add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        VoicePlaybackSpeed.current = 1.5f;
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue("the next voice note plays", ChatVoicePlaybackManager.isActivePath(b));
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals("at the voice notes' speed", 1.5f, VoicePlaybackSpeed.current, 0f);
        assertEquals(1.5f, PlayNext.speedOf(PlayNext.Kind.VOICE, VoicePlaybackSpeed.current), 0f);
        // and after the last one nothing more plays
        playOn(NOTE_MS + 100);
        assertTrue(ChatVoicePlaybackManager.isActivePath(b));
        assertFalse("the last one: nothing after it", ChatVoicePlaybackManager.isPlaying());
    }

    @Test
    public void an_audio_file_played_to_its_end_opens_no_chain()
    {
        final String song = note("song.mp3");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.AUDIO, PlayNext.Bytes.HERE, song).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        personPlays(song);
        playOn(NOTE_MS + 100);
        assertFalse(ChatVoicePlaybackManager.isActivePath(b));
    }

    @Test
    public void the_audio_focus_is_held_through_the_chain_and_given_up_after_the_last_one()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        final ShadowAudioManager audio = shadowOf((AudioManager) ApplicationProvider.getApplicationContext()
                                                                                   .getSystemService(Context.AUDIO_SERVICE));
        personPlays(a);
        assertTrue(PlaybackFocus.holds());
        assertEquals("transient: another app's music comes back after", AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                     audio.getLastAudioFocusRequest().audioFocusRequest.getFocusGain());
        playOn(NOTE_MS + 100);
        assertTrue(ChatVoicePlaybackManager.isActivePath(b));
        assertTrue("kept between the two", PlaybackFocus.holds());
        assertEquals(null, audio.getLastAbandonedAudioFocusRequest());
        playOn(NOTE_MS + 500);
        assertFalse("the chain ended: the focus goes", PlaybackFocus.holds());
        assertTrue(audio.getLastAbandonedAudioFocusRequest() != null);
    }

    @Test
    public void a_loss_of_the_focus_or_the_headphones_going_out_pause_it_and_end_the_chain_a_duck_does_not()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        personPlays(a);
        playOn(300);
        PlaybackFocus.CHANGE.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK);
        idle();
        assertTrue("a short duck is no loss", ChatVoicePlaybackManager.isPlaying());
        PlaybackFocus.CHANGE.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        idle();
        assertFalse("another sound took the audio: it pauses", ChatVoicePlaybackManager.isPlaying());
        assertFalse(PlaybackFocus.holds());
        // played on to its end by a tap: a new chain from it
        personPlays(a);
        playOn(300);
        ApplicationProvider.getApplicationContext().sendBroadcast(new Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        idle();
        assertFalse("the headphones went out: it pauses", ChatVoicePlaybackManager.isPlaying());
        playOn(NOTE_MS * 2);
        assertFalse(ChatVoicePlaybackManager.isActivePath(b));
    }

    @Test
    public void a_pause_ends_the_chain()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        personPlays(a);
        playOn(500);
        assertTrue(PlaybackFocus.holds());
        ChatVoicePlaybackManager.pause();
        playOn(NOTE_MS * 2);
        assertFalse(ChatVoicePlaybackManager.isActivePath(b));
        assertFalse(ChatVoicePlaybackManager.isPlaying());
        assertFalse("paused: the audio focus goes", PlaybackFocus.holds());
    }

    @Test
    public void a_seek_by_hand_to_the_end_is_the_hands_end_and_one_that_left_a_second_is_its_own()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        personPlays(a);
        playOn(300);
        ChatVoicePlaybackManager.seekTo(a, NOTE_MS - 100);
        playOn(NOTE_MS);
        assertFalse("the hand's end", ChatVoicePlaybackManager.isActivePath(b));

        personPlays(a);
        playOn(300);
        ChatVoicePlaybackManager.seekTo(a, NOTE_MS - 1_000);
        playOn(1_100);
        assertTrue("a second left: it played to its own end", ChatVoicePlaybackManager.isActivePath(b));
    }

    @Test
    public void a_conversation_left_a_search_or_a_call_end_the_chain()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        log.shown = false;
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertFalse("ended off the screen", ChatVoicePlaybackManager.isActivePath(b));

        log.shown = true;
        log.filtered = true;
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertFalse("a search holds the log", ChatVoicePlaybackManager.isActivePath(b));

        log.filtered = false;
        Callstate.state = 1;
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertFalse("a call", ChatVoicePlaybackManager.isActivePath(b));
    }

    @Test
    public void a_conversation_left_on_the_way_ends_the_chain_though_the_note_played_on_behind_it()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
        personPlays(a);
        playOn(300);
        // The conversation's screen goes (MessageListActivity.onPause) and comes back while the note plays on.
        CirclePlayback.stopAll();
        assertTrue("a voice note plays on behind, as before", ChatVoicePlaybackManager.isPlaying());
        playOn(NOTE_MS);
        assertFalse(ChatVoicePlaybackManager.isActivePath(b));
        // started again by a tap with the conversation open: a new chain
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue(ChatVoicePlaybackManager.isActivePath(b));
    }

    @Test
    public void a_voice_note_is_a_name_that_ends_in_file_m4a()
    {
        assertTrue(PlayNextChain.voiceName("voice_E4954286.file.m4a"));
        assertTrue(PlayNextChain.voiceName("/data/user/0/x/files/voice_1_2.file.m4a"));
        assertFalse("contains is not enough", PlayNextChain.voiceName("voice.file.m4a.zip"));
        assertFalse("an audio file", PlayNextChain.voiceName("recitation.m4a"));
        assertFalse(PlayNextChain.voiceName("song.mp3"));
        assertFalse(PlayNextChain.voiceName(null));
    }

    @Test
    public void a_circle_next_waits_to_be_on_screen_and_a_tap_or_leaving_forgets_it()
    {
        final String a = note("a.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.CIRCLE, PlayNext.Bytes.HERE, null);
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue("the circle plays once at least half of it is on screen", CirclePlayback.waitsForNext());
        CirclePlayback.stopAll();
        assertFalse("leaving the conversation forgets it", CirclePlayback.waitsForNext());

        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue(CirclePlayback.waitsForNext());
        // its time to come on screen is up: the chain ends at it
        playOn((int) PlayNextChain.CIRCLE_SHOW_MS + 100);
        assertFalse(CirclePlayback.waitsForNext());
    }

    @Test
    public void bytes_that_come_by_themselves_are_waited_for_and_play_once_whole()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.COMING, b);
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue(PlayNextChain.waiting());
        assertFalse(ChatVoicePlaybackManager.isActivePath(b));
        playOn(3_000);
        assertTrue("the chain goes on: the audio focus is kept while it waits", PlaybackFocus.holds());
        log.setBytes(1, PlayNext.Bytes.HERE);
        playOn(600);
        assertFalse(PlayNextChain.waiting());
        assertTrue("whole after 3 s: it plays", ChatVoicePlaybackManager.isActivePath(b));
        assertTrue(ChatVoicePlaybackManager.isPlaying());
    }

    @Test
    public void the_wait_ends_after_30_s_on_a_stop_or_on_a_tap()
    {
        final String a = note("a.file.m4a");
        final String b = note("b.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.VOICE, PlayNext.Bytes.COMING, b);
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue(PlayNextChain.waiting());
        playOn((int) PlayNext.WAIT_MS + 600);
        assertFalse("30 s at most", PlayNextChain.waiting());
        log.setBytes(1, PlayNext.Bytes.HERE);
        playOn(600);
        assertFalse(ChatVoicePlaybackManager.isActivePath(b));

        log.setBytes(1, PlayNext.Bytes.COMING);
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue(PlayNextChain.waiting());
        log.setBytes(1, PlayNext.Bytes.STOPPED);
        playOn(600);
        assertFalse("the download stopped", PlayNextChain.waiting());

        log.setBytes(1, PlayNext.Bytes.COMING);
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertTrue(PlayNextChain.waiting());
        ChatVoiceSessionHelper.onVoicePlaybackStarting();
        assertFalse("a tap on another one", PlayNextChain.waiting());
    }

    @Test
    public void a_next_one_waiting_for_a_tap_ends_the_chain_and_nothing_is_fetched()
    {
        final String a = note("a.file.m4a");
        final String c = note("c.file.m4a");
        log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.CIRCLE, PlayNext.Bytes.TAP, null)
           .add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, c);
        personPlays(a);
        playOn(NOTE_MS + 100);
        assertFalse(PlayNextChain.waiting());
        assertFalse(CirclePlayback.waitsForNext());
        assertFalse(ChatVoicePlaybackManager.isActivePath(c));
    }

    @Test
    public void a_circle_heard_with_sound_to_its_end_starts_the_voice_note_after_it_a_muted_one_never()
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        try
        {
            final Activity activity = screen.get();
            final CircleTileView tile = new CircleTileView(activity);
            final CircleTileView.Binding bind = new CircleTileView.Binding();
            bind.group = false;
            bind.ours = true;
            bind.here = true;
            bind.durationMs = 3_000;
            final String b = note("b.file.m4a");
            log.add(PlayNext.Kind.CIRCLE, PlayNext.Bytes.HERE, null).add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b);
            bind.rowId = log.idAt(0);
            tile.bind(bind);
            activity.setContentView(tile, new ViewGroup.LayoutParams(200, 200));
            idle();

            CirclePlayback.ended(tile, false);
            idle();
            assertFalse("a muted autoplay never starts the next one", ChatVoicePlaybackManager.isActivePath(b));

            CirclePlayback.ended(tile, true);
            idle();
            assertTrue(ChatVoicePlaybackManager.isActivePath(b));
            assertTrue(ChatVoicePlaybackManager.isPlaying());
        }
        finally
        {
            screen.pause().stop().destroy();
        }
    }

    @Test
    public void the_log_follows_the_next_one_only_when_the_one_that_ended_was_seen_and_the_reader_hears_it()
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        try
        {
            final Activity activity = screen.get();
            PlayNextChain.wordsForTests = new GroupRelayedHistoryTest.AppStrings(activity);
            final RecyclerView list = rows(activity, 12);
            log.list = list;
            final String a = note("a.file.m4a");
            final String b = note("b.file.m4a");
            final String c = note("c.file.m4a");
            for (int i = 0; i < 12; i++)
            {
                final boolean voice = (i == 4) || (i == 9) || (i == 11);
                final String path = (i == 4) ? a : (i == 9) ? b : (i == 11) ? c : null;
                log.add(voice ? PlayNext.Kind.VOICE : PlayNext.Kind.TEXT, PlayNext.Bytes.HERE, path);
            }
            final LinearLayoutManager lm = (LinearLayoutManager) list.getLayoutManager();
            assertEquals(0, lm.findFirstVisibleItemPosition());
            assertTrue(lm.findLastVisibleItemPosition() < 9);

            // The one that ended (row 4) was seen: the log moves the least that shows the next one (row 9).
            personPlays(a);
            playOn(NOTE_MS + 100);
            assertTrue(ChatVoicePlaybackManager.isActivePath(b));
            assertTrue("row 9 in view, not " + lm.findLastCompletelyVisibleItemPosition(),
                       lm.findLastCompletelyVisibleItemPosition() >= 9);
            assertEquals("Next voice message", PlayNextChain.announcedForTests);

            // The person reads above meanwhile: row 9 out of view; the next one (row 11) plays where it stands.
            list.scrollToPosition(0);
            idle();
            assertTrue(lm.findLastVisibleItemPosition() < 9);
            playOn(NOTE_MS + 100);
            assertTrue(ChatVoicePlaybackManager.isActivePath(c));
            assertEquals("the log stays", 0, lm.findFirstVisibleItemPosition());
        }
        finally
        {
            screen.pause().stop().destroy();
        }
    }

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1, docs/SPOKEN.md section 6; iOS SpokenGate.later): under a lock the
     * reader hears nothing of the next one; its words wait for the lock to go and are said then once, only while it
     * still plays.
     */
    @Test
    public void under_a_lock_the_reader_hears_the_next_one_once_the_lock_goes_only_while_it_still_plays()
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        try
        {
            final Activity activity = screen.get();
            PlayNextChain.wordsForTests = new GroupRelayedHistoryTest.AppStrings(activity);
            log.list = rows(activity, 6);
            final String a = note("a.file.m4a");
            final String b = note("b.file.m4a");
            final String c = note("c.file.m4a");
            log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a)
               .add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b)
               .add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, c);

            // A page of a lock is up: the next one plays, and its words wait.
            ToastGate.lockScreens = 1;
            personPlays(a);
            playOn(NOTE_MS + 100);
            assertTrue(ChatVoicePlaybackManager.isActivePath(b));
            assertTrue(ChatVoicePlaybackManager.isPlaying());
            assertNull("nothing said under the lock", PlayNextChain.announcedForTests);
            assertEquals(1, ToastGate.HELD.size());

            // The lock goes while it plays: said once, as the screen is back.
            ToastGate.lockScreens = 0;
            ToastGate.release(activity);
            idle();
            assertEquals("Next voice message", PlayNextChain.announcedForTests);
            assertTrue(ToastGate.HELD.isEmpty());

            // Under a lock again the next one starts and is paused before the lock goes: nothing is said.
            PlayNextChain.announcedForTests = null;
            ToastGate.lockScreens = 1;
            playOn(NOTE_MS + 100);
            assertTrue(ChatVoicePlaybackManager.isActivePath(c));
            assertEquals(1, ToastGate.HELD.size());
            ChatVoicePlaybackManager.pause();
            ToastGate.lockScreens = 0;
            ToastGate.release(activity);
            idle();
            assertNull("it plays no more", PlayNextChain.announcedForTests);
        }
        finally
        {
            screen.pause().stop().destroy();
        }
    }

    /**
     * KHANDAQ (SEC-01): a circle next, under a lock, is heard once the lock goes while it still waits to come on
     * screen; once its time is up and the chain ended at it, nothing is said.
     */
    @Test
    public void under_a_lock_a_circle_next_is_heard_once_the_lock_goes_only_while_it_still_waits_to_play()
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        try
        {
            final Activity activity = screen.get();
            PlayNextChain.wordsForTests = new GroupRelayedHistoryTest.AppStrings(activity);
            log.list = rows(activity, 6);
            final String a = note("a.file.m4a");
            log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a).add(PlayNext.Kind.CIRCLE, PlayNext.Bytes.HERE, null);

            ToastGate.lockScreens = 1;
            personPlays(a);
            playOn(NOTE_MS + 100);
            assertTrue(CirclePlayback.waitsForNext());
            assertNull("nothing said under the lock", PlayNextChain.announcedForTests);
            ToastGate.lockScreens = 0;
            ToastGate.release(activity);
            idle();
            assertEquals("Next video message", PlayNextChain.announcedForTests);

            PlayNextChain.announcedForTests = null;
            ToastGate.lockScreens = 1;
            personPlays(a);
            playOn(NOTE_MS + 100);
            assertTrue(CirclePlayback.waitsForNext());
            playOn((int) PlayNextChain.CIRCLE_SHOW_MS + 100);
            assertFalse("its time to come on screen is up", CirclePlayback.waitsForNext());
            ToastGate.lockScreens = 0;
            ToastGate.release(activity);
            idle();
            assertNull("it neither plays nor waits", PlayNextChain.announcedForTests);
        }
        finally
        {
            screen.pause().stop().destroy();
        }
    }

    /**
     * KHANDAQ (SEC-01): the words of the next one held under a lock stay to the point for minutes, past the life of a
     * toast, while it plays; and they go unsaid once its list is off the screen.
     */
    @Test
    public void under_a_lock_the_words_of_a_long_next_one_wait_minutes_and_go_with_its_list_off_the_screen()
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        try
        {
            final Activity activity = screen.get();
            PlayNextChain.wordsForTests = new GroupRelayedHistoryTest.AppStrings(activity);
            final RecyclerView list = rows(activity, 6);
            log.list = list;
            final String a = note("a.file.m4a");
            final String b = note("b.file.m4a", LONG_NOTE_MS);
            final String c = note("c.file.m4a", LONG_NOTE_MS);
            log.add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, a)
               .add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, b)
               .add(PlayNext.Kind.VOICE, PlayNext.Bytes.HERE, c);

            // Three minutes under a lock, the next one still playing: its words come as the lock goes.
            ToastGate.lockScreens = 1;
            personPlays(a);
            playOn(NOTE_MS + 100);
            assertTrue(ChatVoicePlaybackManager.isActivePath(b));
            assertNull("nothing said under the lock", PlayNextChain.announcedForTests);
            playOn(3 * 60_000);
            assertTrue(ChatVoicePlaybackManager.isActivePath(b));
            assertTrue(ChatVoicePlaybackManager.isPlaying());
            ToastGate.lockScreens = 0;
            ToastGate.release(activity);
            idle();
            assertEquals("Next voice message", PlayNextChain.announcedForTests);

            // The one after it starts under a lock, and its list goes off the screen before the lock goes.
            PlayNextChain.announcedForTests = null;
            ToastGate.lockScreens = 1;
            playOn(LONG_NOTE_MS - 3 * 60_000);
            assertTrue(ChatVoicePlaybackManager.isActivePath(c));
            assertTrue(ChatVoicePlaybackManager.isPlaying());
            assertEquals(1, ToastGate.HELD.size());
            list.setVisibility(View.GONE);
            ToastGate.lockScreens = 0;
            ToastGate.release(activity);
            idle();
            assertNull("its list is off the screen", PlayNextChain.announcedForTests);
        }
        finally
        {
            screen.pause().stop().destroy();
        }
    }

    // ---- helpers ----

    /** A list of {@code n} rows 100 high in a box 600 high: rows 0 to 5 on screen. */
    private static RecyclerView rows(final Activity activity, final int n)
    {
        final FrameLayout box = new FrameLayout(activity);
        final RecyclerView list = new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>()
        {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int type)
            {
                final View row = new View(parent.getContext());
                row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 100));
                return new RecyclerView.ViewHolder(row)
                {
                };
            }

            @Override
            public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
            {
            }

            @Override
            public int getItemCount()
            {
                return n;
            }
        });
        box.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 600));
        activity.setContentView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                ViewGroup.LayoutParams.MATCH_PARENT));
        idle();
        return list;
    }

    /** A tap on Play of the note: as the bubbles do it. */
    private static void personPlays(final String path)
    {
        ChatVoiceSessionHelper.onVoicePlaybackStarting();
        ChatVoicePlaybackManager.play(path, false);
        idle();
    }

    private static void playOn(final int ms)
    {
        final int step = 100;
        for (int done = 0; done < ms; done += step)
        {
            ShadowSystemClock.advanceBy(Duration.ofMillis(step));
            idle();
        }
    }

    private String note(final String name)
    {
        return note(name, NOTE_MS);
    }

    private String note(final String name, final int ms)
    {
        // a path of its own for each test: the player keeps places and lengths for the whole run
        final String path = "/kq-test/" + System.nanoTime() + "/" + name;
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(path), new ShadowMediaPlayer.MediaInfo(ms, 0));
        files.add(path);
        return path;
    }

    private static void idle()
    {
        EarTestRig.idle();
    }
}
