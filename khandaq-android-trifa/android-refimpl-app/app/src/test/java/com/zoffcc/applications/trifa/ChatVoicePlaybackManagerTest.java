package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.util.DataSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (owner, 30.11): the one player of voice notes and audio files (ChatVoicePlaybackManager) moved within a
 * file: on a paused file and on one that plays, before the file ever played, and past its ends; and a change of speed,
 * which keeps the place. The player is Robolectric's MediaPlayer, which plays nothing out loud; the lengths are those
 * of the test files (2 s, 3 min, 1 h).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatVoicePlaybackManagerTest
{
    private static final int SHORT_MS = 2_000;
    private static final int SONG_MS = 180_000;
    private static final int HOUR_MS = 3_600_000;

    private final List<String> files = new ArrayList<>();

    @After
    public void forget()
    {
        for (final String path : files)
        {
            ChatVoicePlaybackManager.stopAndForget(path);
        }
        ChatVoicePlaybackManager.releaseAll();
        idle();
        VoicePlaybackSpeed.current = VoicePlaybackSpeed.NORMAL;
    }

    @Test
    public void a_seek_on_a_paused_file_leaves_it_paused_at_the_new_place()
    {
        final String song = file("song.mp3", SONG_MS);
        ChatVoicePlaybackManager.play(song, false);
        idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3));
        ChatVoicePlaybackManager.pause();
        assertFalse(ChatVoicePlaybackManager.isPlaying());

        ChatVoicePlaybackManager.seekTo(song, 120_000);
        idle();
        assertFalse("it stays paused", ChatVoicePlaybackManager.isPlaying());
        assertEquals(120_000, ChatVoicePlaybackManager.positionMs(song));
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2));
        idle();
        assertEquals(120_000, ChatVoicePlaybackManager.positionMs(song));

        // Play goes on from the new place
        ChatVoicePlaybackManager.play(song, false);
        idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(120_000, ChatVoicePlaybackManager.positionMs(song));
    }

    @Test
    public void a_seek_on_a_file_that_plays_goes_on_playing_from_there()
    {
        final String hour = file("hour.ogg", HOUR_MS);
        ChatVoicePlaybackManager.play(hour, false);
        idle();
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10));
        ChatVoicePlaybackManager.seekTo(hour, HOUR_MS - 60_000);
        idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(HOUR_MS - 60_000, ChatVoicePlaybackManager.positionMs(hour));
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1));
        assertEquals(HOUR_MS - 59_000, ChatVoicePlaybackManager.positionMs(hour));
    }

    @Test
    public void a_file_put_near_its_end_before_it_ever_played_starts_there()
    {
        // it used to start over within its last second: a 2 s file put at 1.5 s began at 0 and the knob went back
        final String shortFile = file("short.m4a", SHORT_MS);
        ChatVoicePlaybackManager.seekTo(shortFile, 1_500);
        assertFalse(ChatVoicePlaybackManager.isActivePath(shortFile));
        assertEquals("the place is kept for the file", 1_500, ChatVoicePlaybackManager.positionMs(shortFile));

        ChatVoicePlaybackManager.play(shortFile, false);
        idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(1_500, ChatVoicePlaybackManager.positionMs(shortFile));
    }

    @Test
    public void a_file_paused_where_the_bubble_shows_it_reset_starts_over()
    {
        final String song = file("song.wav", SONG_MS);
        ChatVoicePlaybackManager.seekTo(song, SONG_MS - 300);
        ChatVoicePlaybackManager.play(song, false);
        idle();
        assertEquals(0, ChatVoicePlaybackManager.positionMs(song));
    }

    @Test
    public void a_place_past_the_ends_of_a_file_is_held_at_them()
    {
        final String song = file("song.m4a", SONG_MS);
        // the bubble reads the length as it shows the file
        assertEquals(SONG_MS, ChatVoicePlaybackManager.durationMs(song, false));
        ChatVoicePlaybackManager.seekTo(song, 400_000);
        assertEquals(SONG_MS, ChatVoicePlaybackManager.positionMs(song));
        ChatVoicePlaybackManager.seekTo(song, -50);
        assertEquals(0, ChatVoicePlaybackManager.positionMs(song));
    }

    @Test
    public void a_change_of_speed_keeps_the_place_and_plays_on()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        VoicePlaybackSpeed.current = VoicePlaybackSpeed.NORMAL;
        final String song = file("song.mp3", SONG_MS);
        ChatVoicePlaybackManager.play(song, false);
        idle();
        ShadowSystemClock.advanceBy(Duration.ofSeconds(42));
        final int at = ChatVoicePlaybackManager.positionMs(song);
        assertEquals(42_000, at);

        // 1x to 1.25x to 1.5x to 2x and back: the player is neither reset nor sought, the file plays on from there
        for (final float speed : new float[]{1.25f, 1.5f, 2f, 1f})
        {
            assertEquals(speed, ChatVoicePlaybackManager.cycleSpeed(context), 0f);
            idle();
            assertTrue(ChatVoicePlaybackManager.isPlaying());
            assertTrue(ChatVoicePlaybackManager.isActivePath(song));
            assertEquals(speed + "x", at, ChatVoicePlaybackManager.positionMs(song));
        }

        // on a paused file the new speed waits for the next start, which it does not make itself
        ChatVoicePlaybackManager.pause();
        assertEquals(1.25f, ChatVoicePlaybackManager.cycleSpeed(context), 0f);
        idle();
        assertFalse(ChatVoicePlaybackManager.isPlaying());
        assertEquals(at, ChatVoicePlaybackManager.positionMs(song));
        ChatVoicePlaybackManager.play(song, false);
        idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        assertEquals(at, ChatVoicePlaybackManager.positionMs(song));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private String file(final String name, final int durationMs)
    {
        // a path of its own for each test: the player keeps places and lengths for the whole run
        final String path = "/kq-test/" + System.nanoTime() + "/" + name;
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(path), new ShadowMediaPlayer.MediaInfo(durationMs, 0));
        files.add(path);
        return path;
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }
}
