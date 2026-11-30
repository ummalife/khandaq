package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 30.11): moving within a voice note, an audio file and a video, in plain numbers (MediaSeek): the
 * place a point on the bar stands for, held within the length, TalkBack's step of 5 s, what letting go of a dragged
 * bar does to the playback, where a start goes on from, and what the label says. The lengths are those of the test
 * files (2 s, 3 min, 1 h).
 */
public class MediaSeekTest
{
    private static final float EPSILON = 1e-4f;
    private static final int SHORT_MS = 2_000;
    private static final int SONG_MS = 180_000;
    private static final int HOUR_MS = 3_600_000;

    @Test
    public void a_point_on_the_bar_is_its_part_of_the_length()
    {
        for (final int length : new int[]{SHORT_MS, SONG_MS, HOUR_MS})
        {
            assertEquals(0, MediaSeek.positionAt(0f, length));
            assertEquals(length / 4, MediaSeek.positionAt(0.25f, length));
            assertEquals(length / 2, MediaSeek.positionAt(0.5f, length));
            assertEquals(length, MediaSeek.positionAt(1f, length));
            // and back: the knob stands where the place is
            assertEquals(0.75f, MediaSeek.fraction(MediaSeek.positionAt(0.75f, length), length), EPSILON);
        }
        // a long file keeps its precision to the millisecond
        assertEquals(2_700_000, MediaSeek.positionAt(0.75f, HOUR_MS));
        assertEquals(0.5f, MediaSeek.fraction(3_600_000L, 7_200_000L), EPSILON);
    }

    @Test
    public void a_point_outside_the_bar_is_held_at_its_ends()
    {
        assertEquals(0, MediaSeek.positionAt(-0.2f, SONG_MS));
        assertEquals(SONG_MS, MediaSeek.positionAt(1.7f, SONG_MS));
        assertEquals(0, MediaSeek.positionAt(Float.NaN, SONG_MS));
        assertEquals(0f, MediaSeek.fraction(-5, SONG_MS), 0f);
        assertEquals(1f, MediaSeek.fraction(SONG_MS + 1_500, SONG_MS), 0f);
        // a file whose length is not known has nothing played and no place to point at
        assertEquals(0f, MediaSeek.fraction(4_000, 0), 0f);
        assertEquals(0f, MediaSeek.fraction(4_000, -1), 0f);
        assertEquals(0, MediaSeek.positionAt(0.5f, 0));
    }

    @Test
    public void a_place_is_held_within_zero_and_the_length()
    {
        assertEquals(0, MediaSeek.clamp(-300, SHORT_MS));
        assertEquals(1_500, MediaSeek.clamp(1_500, SHORT_MS));
        assertEquals(SHORT_MS, MediaSeek.clamp(99_999, SHORT_MS));
        assertEquals(HOUR_MS, MediaSeek.clamp(Long.MAX_VALUE, HOUR_MS));
        // with the length not known yet only the start holds it
        assertEquals(42_000, MediaSeek.clamp(42_000, 0));
        assertEquals(0, MediaSeek.clamp(-1, -1));
        assertEquals(Integer.MAX_VALUE, MediaSeek.clamp(Long.MAX_VALUE, 0));
    }

    @Test
    public void talkback_and_the_arrow_keys_step_five_seconds_within_the_length()
    {
        assertEquals(5_000, MediaSeek.STEP_MS);
        assertEquals(17_000, MediaSeek.step(12_000, 60_000, true));
        assertEquals(7_000, MediaSeek.step(12_000, 60_000, false));
        assertEquals(0, MediaSeek.step(2_000, 60_000, false));
        assertEquals(60_000, MediaSeek.step(58_000, 60_000, true));
        assertEquals(SHORT_MS, MediaSeek.step(0, SHORT_MS, true));
        assertEquals(HOUR_MS, MediaSeek.step(HOUR_MS - 1_000, HOUR_MS, true));
        assertEquals(2_000, MediaSeek.step(2_000, 0, true));
    }

    @Test
    public void letting_go_plays_on_what_was_playing_and_leaves_the_rest_waiting_there()
    {
        // it played to its end while the bar was held: it plays again from there
        assertTrue(MediaSeek.resumes(true, false));
        // it plays: it goes on from there by itself
        assertFalse(MediaSeek.resumes(true, true));
        // it was paused or not started: it stays paused there
        assertFalse(MediaSeek.resumes(false, false));
        assertFalse(MediaSeek.resumes(false, true));
    }

    @Test
    public void a_drag_on_a_paused_file_leaves_it_paused()
    {
        final MediaSeek.Scrub scrub = new MediaSeek.Scrub();
        scrub.take(false);
        assertTrue(scrub.held());
        assertFalse(scrub.release(false));
        assertFalse(scrub.held());
        // a tap, TalkBack or a key: no hold, still paused
        assertFalse(scrub.release(false));
    }

    @Test
    public void a_drag_on_a_file_that_plays_goes_on_and_one_that_ended_meanwhile_plays_again()
    {
        final MediaSeek.Scrub scrub = new MediaSeek.Scrub();
        scrub.take(true);
        assertFalse("it plays on by itself", scrub.release(true));

        scrub.take(true);
        assertTrue("it came to its end under the finger", scrub.release(false));

        // the next touch starts afresh: what played then does not count now
        assertFalse(scrub.release(false));
    }

    @Test
    public void while_the_bar_is_held_it_is_the_fingers_and_a_drop_forgets_it()
    {
        final MediaSeek.Scrub scrub = new MediaSeek.Scrub();
        assertFalse(scrub.held());
        scrub.take(true);
        assertTrue("the player's ticks keep off the place and the label meanwhile", scrub.held());
        scrub.drop();
        assertFalse(scrub.held());
        assertFalse("a dropped drag does not start the file later", scrub.release(false));
    }

    @Test
    public void a_start_goes_on_from_the_place_however_close_to_the_end()
    {
        // KHANDAQ (owner, 30.11): a 2 s file put at 1.5 s before it ever played starts there, not over
        assertEquals(1_500, MediaSeek.startAt(1_500, SHORT_MS));
        assertEquals(SHORT_MS - MediaSeek.AT_END_MS - 1, MediaSeek.startAt(SHORT_MS - MediaSeek.AT_END_MS - 1, SHORT_MS));
        assertEquals(170_000, MediaSeek.startAt(170_000, SONG_MS));
        assertEquals(HOUR_MS - 1_000, MediaSeek.startAt(HOUR_MS - 1_000, HOUR_MS));
        // nothing to go on from
        assertEquals(0, MediaSeek.startAt(0, SONG_MS));
        assertEquals(0, MediaSeek.startAt(-20, SONG_MS));
        // the length not known yet: the place stays
        assertEquals(42_000, MediaSeek.startAt(42_000, -1));
    }

    @Test
    public void a_place_the_bubble_shows_as_reset_starts_from_the_beginning()
    {
        for (final int length : new int[]{SHORT_MS, SONG_MS, HOUR_MS})
        {
            assertTrue(MediaSeek.atEnd(length - MediaSeek.AT_END_MS, length));
            assertTrue(MediaSeek.atEnd(length, length));
            assertFalse(MediaSeek.atEnd(length - MediaSeek.AT_END_MS - 1, length));
            assertEquals(0, MediaSeek.startAt(length - MediaSeek.AT_END_MS, length));
            assertEquals(0, MediaSeek.startAt(length, length));
            assertEquals(0, MediaSeek.startAt(length + 5_000, length));
        }
        assertFalse(MediaSeek.atEnd(0, SHORT_MS));
        assertFalse(MediaSeek.atEnd(1_900, 0));
    }

    @Test
    public void the_label_says_minutes_and_seconds_and_hours_from_an_hour_on()
    {
        final Locale before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try
        {
            assertEquals("0:00", MediaSeek.time(0));
            assertEquals("0:02", MediaSeek.time(SHORT_MS));
            assertEquals("0:42", MediaSeek.time(42_999));
            assertEquals("3:00", MediaSeek.time(SONG_MS));
            assertEquals("3:15", MediaSeek.time(195_000));
            assertEquals("59:59", MediaSeek.time(HOUR_MS - 1));
            assertEquals("1:00:00", MediaSeek.time(HOUR_MS));
            assertEquals("25:00:01", MediaSeek.time(90_001_000L));
            assertEquals("0:00", MediaSeek.time(-5_000));
        }
        finally
        {
            Locale.setDefault(before);
        }
    }

    @Test
    public void a_length_not_known_yet_is_dashes_not_zero()
    {
        assertEquals("--:--", MediaSeek.UNKNOWN_TIME);
        assertEquals(MediaSeek.UNKNOWN_TIME, MediaSeek.length(0));
        assertEquals(MediaSeek.UNKNOWN_TIME, MediaSeek.length(-1));
        assertEquals(MediaSeek.time(SONG_MS), MediaSeek.length(SONG_MS));
    }
}
