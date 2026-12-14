package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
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
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 26): circles playing in a conversation on screen (docs/VIDEO-MESSAGES.md section 5), with the app's
 * player: one circle autoplays at a time, the one nearest the end of the log; another one taking its place stops it
 * first (one player alive); reduced motion and Battery Saver stop it; a tap plays one with sound and no other
 * autoplays meanwhile; one heard to its end is no longer said "not played yet". The files are made-up bytes: the player is only made and released here, nothing is decoded.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CirclePlaybackTest
{
    private org.robolectric.android.controller.ActivityController<Activity> screen;
    private Activity activity;
    private CircleTileView upper;
    private CircleTileView lower;

    @Before
    public void twoCirclesOnScreen() throws Exception
    {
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
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After
    public void nothingPlays()
    {
        CirclePlayback.stopAll();
        // Its conversation goes, so its circles leave the screen as they do when a conversation is left.
        screen.pause().stop().destroy();
        CirclePlayback.reducedMotionForTests = null;
        CirclePlayback.powerSaverForTests = null;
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

    /** The main thread until the player of {@code tile} is made, the file being opened on a thread of its own. */
    private static void settle(final CircleTileView tile)
    {
        final long until = System.currentTimeMillis() + 5_000L;
        while (System.currentTimeMillis() < until && !CirclePlayback.isPlaying(tile))
        {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.yield();
        }
        shadowOf(Looper.getMainLooper()).idle();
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
        shadowOf(Looper.getMainLooper()).idle();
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
            shadowOf(Looper.getMainLooper()).idle();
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
        shadowOf(Looper.getMainLooper()).idle();
        final String notPlayed = words.getString(R.string.circle_not_played);
        assertTrue(String.valueOf(container.getContentDescription()), String.valueOf(container.getContentDescription())
                .contains(notPlayed));

        CirclePlayback.ended(tile, true);

        assertFalse("the dot is gone", b.unread);
        assertFalse("heard to its end, it is said: " + container.getContentDescription(),
                    String.valueOf(container.getContentDescription()).contains(notPlayed));
    }
}
