package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.media3.common.C;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestRule;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 26): circles playing in a conversation on screen (docs/VIDEO-MESSAGES.md section 5), with the app's
 * player: one circle autoplays at a time, the one nearest the end of the log; another one taking its place stops it
 * first (one player alive); reduced motion and Battery Saver stop it; a tap plays one with sound and no other
 * autoplays meanwhile; one heard to its end is no longer said "not played yet". The files are made-up bytes: the player is only made and released here, nothing is decoded.
 * KHANDAQ (APP-10, 15.12.2026): the ring of a circle with sound steps once a frame for as long as it plays, so frames
 * come here only as the clock moves (BubbleRows.framesOnTheClock), or the main thread would never be idle; and as a
 * layout asked for holds the main thread's messages back until its frame, the tests wait in frames.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CirclePlaybackTest
{
    private org.robolectric.android.controller.ActivityController<Activity> screen;
    private Activity activity;
    private CircleTileView upper;
    private CircleTileView lower;

    /** The app waits for the threads of the ear and of the players as long as the tests do. */
    @Rule
    public final TestRule patient = EarTestRig.patient();

    @Before
    public void twoCirclesOnScreen() throws Exception
    {
        BubbleRows.framesOnTheClock();
        CirclePlayback.stopAll();
        CirclePlayback.reducedMotionForTests = false;
        CirclePlayback.powerSaverForTests = false;
        screen = Robolectric.buildActivity(Activity.class).setup();
        activity = screen.get();
        final LinearLayout log = new LinearLayout(activity);
        log.setOrientation(LinearLayout.VERTICAL);
        upper = tile(1L);
        lower = tile(2L);
        log.addView(upper, new LinearLayout.LayoutParams(200, 200));
        log.addView(lower, new LinearLayout.LayoutParams(200, 200));
        activity.setContentView(log, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                ViewGroup.LayoutParams.MATCH_PARENT));
        // The first frame lays the log out and puts the circles on screen.
        BubbleRows.frames(1);
    }

    @After
    public void nothingPlays()
    {
        EarPlayback.forget();
        CirclePlayback.stopAll();
        // Its conversation goes, so its circles leave the screen as they do when a conversation is left.
        screen.pause().stop().destroy();
        CirclePlayback.reducedMotionForTests = null;
        CirclePlayback.powerSaverForTests = null;
        CirclePlayback.playheadForTests = null;
    }

    @AfterClass
    public static void theAppWaitsAsOnAPhoneAgain()
    {
        EarTestRig.assertPhoneWaits();
    }

    private CircleTileView tile(final long row) throws Exception
    {
        final File file = new File(activity.getCacheDir(), "circle_test_" + row + ".mp4");
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(new byte[64]);
        }
        final CircleTileView t = new CircleTileView(activity);
        final CircleTileView.Binding b = new CircleTileView.Binding();
        b.group = true;
        b.rowId = row;
        b.here = true;
        b.durationMs = 5_000;
        // Its first picture is a drawing of Glide, which needs the app's resources: the path comes after the bind,
        // for the player alone.
        t.bind(b);
        b.path = file.getAbsolutePath();
        return t;
    }

    /**
     * Frames until the player of {@code tile} is made, the file being opened on a thread of its own: at most
     * EarTestRig.HANG_MS, a detector of a hang.
     */
    private static void settle(final CircleTileView tile)
    {
        final long until = System.currentTimeMillis() + EarTestRig.HANG_MS;
        while (System.currentTimeMillis() < until && !CirclePlayback.isPlaying(tile))
        {
            BubbleRows.frames(1);
            try
            {
                Thread.sleep(2L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return;
            }
        }
        BubbleRows.frames(1);
    }

    @Test
    public void one_autoplays_the_one_nearest_the_end_and_its_place_taken_stops_it_first()
    {
        CirclePlayback.update();
        settle(lower);
        assertTrue("the one nearest the end, not " + (CirclePlayback.isPlaying(upper) ? "the upper one" : "none"),
                   CirclePlayback.isPlaying(lower));
        assertFalse(CirclePlayback.isPlaying(upper));
        assertEquals("one player", 1, CirclePlayback.livePlayers);
        // The lower one goes off screen: the upper one plays, and the lower one's player went first.
        lower.setVisibility(View.GONE);
        BubbleRows.frames(1);
        CirclePlayback.update();
        settle(upper);
        assertTrue(CirclePlayback.isPlaying(upper));
        assertEquals("never two at a time", 1, CirclePlayback.livePlayers);
    }

    @Test
    public void reduced_motion_and_battery_saver_stop_the_autoplay()
    {
        CirclePlayback.update();
        settle(lower);
        assertEquals(1, CirclePlayback.livePlayers);
        CirclePlayback.reducedMotionForTests = true;
        CirclePlayback.update();
        assertEquals(0, CirclePlayback.livePlayers);
        CirclePlayback.reducedMotionForTests = false;
        CirclePlayback.powerSaverForTests = true;
        CirclePlayback.update();
        assertEquals(0, CirclePlayback.livePlayers);
    }

    @Test
    public void a_tap_plays_one_with_sound_and_none_autoplays_meanwhile()
    {
        CirclePlayback.update();
        settle(lower);
        CirclePlayback.tap(upper);
        settle(upper);
        assertTrue(CirclePlayback.isSounding(upper));
        assertEquals("the autoplay stopped first", 1, CirclePlayback.livePlayers);
        CirclePlayback.update();
        assertTrue("it goes on while on screen", CirclePlayback.isSounding(upper));
        assertFalse(CirclePlayback.isPlaying(lower));
        assertEquals(1, CirclePlayback.livePlayers);
        // Played with sound, it grows to 280 (at once here: the test's motion is the framework's).
        assertTrue(upper.sidePx() >= 200);
    }

    /**
     * KHANDAQ (APP-10, 15.12.2026): the ring of a circle that plays with sound moves on every frame of the screen, the
     * player's position read once a frame, where a timer of 100 ms stepped it 10 times a second (a step in 6 frames of
     * 60 Hz, in 12 of 120 Hz). Paused, the frame after the pause is the last that reads it; played on, once a frame
     * again; stopped, no frame reads it and its ring is at rest. A minute long, it fills well short of its end here.
     */
    @Test
    public void the_ring_of_a_circle_with_sound_moves_on_every_frame_its_player_read_once_a_frame()
    {
        final long[] from = {0L};
        final int[] reads = {0};
        CirclePlayback.playheadForTests = new CirclePlayback.Playhead()
        {
            @Override
            public long durationMs()
            {
                return 60_000L;
            }

            @Override
            public long positionMs()
            {
                reads[0]++;
                return SystemClock.uptimeMillis() - from[0];
            }
        };
        from[0] = SystemClock.uptimeMillis();
        CirclePlayback.tap(upper);
        settle(upper);
        assertTrue(CirclePlayback.soundPlays());
        everyFrame(reads, 12);

        CirclePlayback.tap(upper);
        assertFalse("paused", CirclePlayback.soundPlays());
        BubbleRows.frames(1);
        final int atThePause = reads[0];
        BubbleRows.frames(12);
        assertEquals("nothing read while it is paused", atThePause, reads[0]);

        CirclePlayback.tap(upper);
        assertTrue("played on", CirclePlayback.soundPlays());
        everyFrame(reads, 6);

        CirclePlayback.stopAll();
        final int atTheStop = reads[0];
        BubbleRows.frames(12);
        assertEquals("nothing read once it stopped", atTheStop, reads[0]);
        assertEquals("its ring at rest", 0f, upper.ringShare(), 0f);
    }

    /** {@code count} frames, each reading the player once and moving the ring of the upper circle on. */
    private void everyFrame(final int[] reads, final int count)
    {
        for (int i = 0; i < count; i++)
        {
            final int read = reads[0];
            final float share = upper.ringShare();
            BubbleRows.frames(1);
            assertEquals("the player read once in frame " + i, read + 1, reads[0]);
            assertTrue("the ring moved on in frame " + i + ": " + share + " to " + upper.ringShare(),
                       upper.ringShare() > share);
        }
    }

    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md): a voice note that starts stops a circle that plays with sound, one sound at
     * a time, as a circle's tap pauses a voice note.
     */
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the message of a circle that plays with sound goes at its
     * end: the circle stops at once, before the list takes its tile out, and no player is left for it; the end of
     * another message leaves it playing, and a chain that waited to play the one that went next waits no more.
     */
    @Test
    public void a_circle_whose_message_ends_stops_at_once_and_nothing_waits_for_it()
    {
        CirclePlayback.tap(upper);
        settle(upper);
        assertTrue(CirclePlayback.isSounding(upper));

        CirclePlayback.messageGone(true, 2L);
        CirclePlayback.messageGone(false, 1L);
        assertTrue("the end of another message stopped it", CirclePlayback.isSounding(upper));

        CirclePlayback.messageGone(true, 1L);
        assertFalse(CirclePlayback.isPlaying(upper));
        assertEquals("a player was left for the circle that went", 0, CirclePlayback.livePlayers);

        CirclePlayback.playWhenShown(true, 2L, 5_000L);
        assertTrue(CirclePlayback.waitsForNext());
        CirclePlayback.messageGone(true, 2L);
        assertFalse("the chain waits for a circle that went", CirclePlayback.waitsForNext());
    }

    @Test
    public void a_voice_note_that_starts_stops_a_circle_with_sound()
    {
        CirclePlayback.tap(upper);
        settle(upper);
        assertTrue(CirclePlayback.isSounding(upper));
        final String note = "/kq-test/" + System.nanoTime() + "/a.file.m4a";
        org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
                org.robolectric.shadows.util.DataSource.toDataSource(note),
                new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(2_000, 0));
        try
        {
            ChatVoicePlaybackManager.play(note, false);
            BubbleRows.frames(1);
            assertTrue(ChatVoicePlaybackManager.isPlaying());
            assertFalse("the circle stopped", CirclePlayback.isSounding(upper));
        }
        finally
        {
            ChatVoicePlaybackManager.stopAndForget(note);
            ChatVoicePlaybackManager.releaseAll();
        }
    }

    /**
     * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a circle that plays with sound, the phone raised to the ear in
     * its chat, takes the voice call's usage where it is, with the same player, and plays on; another one played at the
     * ear starts with it; taken from the ear, the one that plays pauses and takes the media's usage back.
     */
    @Test
    public void a_circle_with_sound_at_the_ear_takes_the_voice_usage_and_gives_it_back()
    {
        final EarTestRig phone = EarTestRig.phone(activity);
        EarPlayback.chatShown(activity);
        CirclePlayback.tap(upper);
        settle(upper);
        assertTrue(CirclePlayback.soundPlays());
        assertEquals(C.USAGE_MEDIA, CirclePlayback.soundUsage());

        phone.raised();

        assertTrue(EarPlayback.atTheEar());
        assertEquals(C.USAGE_VOICE_COMMUNICATION, CirclePlayback.soundUsage());
        assertTrue("it plays on", CirclePlayback.soundPlays());
        assertEquals("with the same player", 1, CirclePlayback.livePlayers);

        // Another circle played at the ear starts there.
        CirclePlayback.tap(lower);
        settle(lower);
        assertTrue(CirclePlayback.isSounding(lower));
        assertTrue(EarPlayback.atTheEar());
        assertEquals(C.USAGE_VOICE_COMMUNICATION, CirclePlayback.soundUsage());

        phone.lowered();

        assertFalse(EarPlayback.atTheEar());
        assertFalse("it pauses", CirclePlayback.soundPlays());
        assertTrue("paused, not stopped", CirclePlayback.isSounding(lower));
        assertEquals(C.USAGE_MEDIA, CirclePlayback.soundUsage());
    }

    /**
     * KHANDAQ (12.12.2026, docs/VIDEO-MESSAGES.md section 5): a voice note's recording that starts pauses a circle
     * that plays with sound where it stands, as a second tap pauses it (iOS PlayNext.recordingStarts), and the next
     * tap plays it on from there with the same player; it played on into the recording, which heard it.
     */
    @Test
    public void a_voice_recording_pauses_a_circle_with_sound_where_it_stands_and_a_tap_plays_it_on() throws Exception
    {
        CirclePlayback.tap(upper);
        settle(upper);
        assertTrue(CirclePlayback.soundPlays());

        ChatVoiceSessionHelper.onVoiceRecordingStarting();

        assertFalse("the recording paused it", CirclePlayback.soundPlays());
        assertTrue("paused, not stopped: its player and its place stay", CirclePlayback.isSounding(upper));
        assertTrue(paused());
        assertEquals(1, CirclePlayback.livePlayers);
        // On again at once, not opened anew from the start.
        CirclePlayback.tap(upper);
        assertTrue("the next tap plays it on", CirclePlayback.soundPlays());
        assertEquals(1, CirclePlayback.livePlayers);
    }

    /** A muted autoplay makes no sound for the microphone to hear: a recording leaves it playing (section 5). */
    @Test
    public void a_recording_leaves_a_muted_autoplay_playing() throws Exception
    {
        CirclePlayback.update();
        settle(lower);
        assertTrue(CirclePlayback.isPlaying(lower));

        ChatVoiceSessionHelper.onVoiceRecordingStarting();

        assertTrue(CirclePlayback.isPlaying(lower));
        assertFalse("it goes on", paused());
    }

    private static boolean paused() throws Exception
    {
        final java.lang.reflect.Field field = CirclePlayback.class.getDeclaredField("paused");
        field.setAccessible(true);
        return field.getBoolean(null);
    }

    /**
     * KHANDAQ (task 26, 08.12.2026, the hand pass across the clients): a circle of theirs heard to its end with its
     * conversation open lost its dot at once, but TalkBack still said "not played yet" until the conversation was
     * opened again: its entry is said anew as its dot goes.
     */
    @Test
    public void a_circle_heard_to_its_end_is_no_longer_said_not_played_yet()
    {
        final FrameLayout container = new FrameLayout(activity);
        activity.setContentView(container, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                      ViewGroup.LayoutParams.MATCH_PARENT));
        final CircleTileView tile = new CircleTileView(activity);
        container.addView(tile, new FrameLayout.LayoutParams(200, 200));
        final CircleTileView.Binding b = new CircleTileView.Binding();
        b.group = false;
        b.rowId = 7L;
        b.here = true;
        b.durationMs = 3_000;
        b.unread = true;
        tile.bind(b);
        final VideoMessages.Shown circle = new VideoMessages.Shown(VideoMessages.Kind.CIRCLE, 3_000);
        // What its entry says (CircleEntry.draw ends with it; the tile's drawings need resources the tests lack), with
        // the app's words read from its sources.
        final android.content.Context words = new GroupRelayedHistoryTest.AppStrings(activity);
        CircleEntry.describe(words, container, container, tile, circle, b, AirConversationModel.EntryStatus.NONE, null,
                             false, null);
        EarTestRig.idle();
        final String notPlayed = words.getString(R.string.circle_not_played);
        assertTrue(String.valueOf(container.getContentDescription()), String.valueOf(container.getContentDescription())
                .contains(notPlayed));

        CirclePlayback.ended(tile, true);

        assertFalse("the dot is gone", b.unread);
        assertFalse("heard to its end, it is said: " + container.getContentDescription(),
                    String.valueOf(container.getContentDescription()).contains(notPlayed));
    }
}
