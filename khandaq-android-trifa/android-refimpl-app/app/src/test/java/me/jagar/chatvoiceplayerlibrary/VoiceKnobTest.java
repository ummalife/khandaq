package me.jagar.chatvoiceplayerlibrary;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (29.11): the knob on a voice note's wave, as in WhatsApp, in plain numbers (VoiceKnob): the place it stands
 * for, held at the ends of the note, its path stretched over the wave, the time stretched by the speed between the
 * player's ticks, how it grows under the finger, when a touch takes it, TalkBack's steps and what letting it go does.
 */
public class VoiceKnobTest
{
    private static final float EPSILON = 1e-4f;
    private static final float WIDTH = 200f;
    private static final float INSET = 9f;
    private static final int LENGTH_MS = 10_000;

    @Test
    public void the_played_part_is_the_place_in_the_length()
    {
        assertEquals(0f, VoiceKnob.fraction(0, LENGTH_MS), 0f);
        assertEquals(0.25f, VoiceKnob.fraction(2_500, LENGTH_MS), EPSILON);
        assertEquals(1f, VoiceKnob.fraction(LENGTH_MS, LENGTH_MS), 0f);
        // a long note keeps its precision
        assertEquals(0.5f, VoiceKnob.fraction(3_600_000L, 7_200_000L), EPSILON);
    }

    @Test
    public void a_place_outside_the_note_is_held_at_its_ends()
    {
        assertEquals(0f, VoiceKnob.fraction(-5, LENGTH_MS), 0f);
        assertEquals(1f, VoiceKnob.fraction(LENGTH_MS + 1_500, LENGTH_MS), 0f);
        // a note whose length is not known shows nothing played
        assertEquals(0f, VoiceKnob.fraction(4_000, 0), 0f);
        assertEquals(0f, VoiceKnob.fraction(4_000, -1), 0f);
    }

    @Test
    public void the_knob_runs_between_the_insets_so_it_shows_whole()
    {
        assertEquals(INSET, VoiceKnob.centreX(0f, WIDTH, INSET), EPSILON);
        assertEquals(WIDTH - INSET, VoiceKnob.centreX(1f, WIDTH, INSET), EPSILON);
        assertEquals(WIDTH / 2f, VoiceKnob.centreX(0.5f, WIDTH, INSET), EPSILON);
        assertEquals(INSET, VoiceKnob.centreX(-0.3f, WIDTH, INSET), EPSILON);
        assertEquals(WIDTH - INSET, VoiceKnob.centreX(1.7f, WIDTH, INSET), EPSILON);
    }

    @Test
    public void a_wider_or_narrower_wave_stretches_the_path_and_keeps_the_place()
    {
        for (final float width : new float[]{120f, 200f, 333f})
        {
            for (final float fraction : new float[]{0.1f, 0.25f, 0.6f, 0.9f})
            {
                final float x = VoiceKnob.centreX(fraction, width, INSET);
                assertEquals(width + " " + fraction, fraction, (x - INSET) / (width - 2f * INSET), EPSILON);
                assertEquals(width + " " + fraction, Math.round(fraction * LENGTH_MS),
                             VoiceKnob.positionAt(x, width, INSET, LENGTH_MS));
            }
        }
    }

    @Test
    public void a_wave_narrower_than_the_knob_holds_it_in_the_middle()
    {
        assertEquals(5f, VoiceKnob.centreX(0f, 10f, INSET), EPSILON);
        assertEquals(5f, VoiceKnob.centreX(1f, 10f, INSET), EPSILON);
        assertEquals(0, VoiceKnob.positionAt(5f, 10f, INSET, LENGTH_MS));
        assertEquals(0f, VoiceKnob.centreX(0.5f, 0f, INSET), EPSILON);
    }

    @Test
    public void the_finger_points_at_a_place_held_at_the_ends()
    {
        assertEquals(0, VoiceKnob.positionAt(INSET, WIDTH, INSET, LENGTH_MS));
        assertEquals(LENGTH_MS / 2, VoiceKnob.positionAt(WIDTH / 2f, WIDTH, INSET, LENGTH_MS));
        assertEquals(LENGTH_MS, VoiceKnob.positionAt(WIDTH - INSET, WIDTH, INSET, LENGTH_MS));
        // past either end of the path, and off the wave
        assertEquals(0, VoiceKnob.positionAt(2f, WIDTH, INSET, LENGTH_MS));
        assertEquals(0, VoiceKnob.positionAt(-80f, WIDTH, INSET, LENGTH_MS));
        assertEquals(LENGTH_MS, VoiceKnob.positionAt(WIDTH - 1f, WIDTH, INSET, LENGTH_MS));
        assertEquals(LENGTH_MS, VoiceKnob.positionAt(WIDTH + 300f, WIDTH, INSET, LENGTH_MS));
        // a note whose length is not known has no place to point at
        assertEquals(0, VoiceKnob.positionAt(WIDTH / 2f, WIDTH, INSET, 0));
    }

    @Test
    public void between_ticks_the_knob_moves_on_by_the_time_stretched_at_the_speed()
    {
        assertEquals(1_200L, VoiceKnob.playedAt(1_000, 5_000, 5_200, 1f, LENGTH_MS, true));
        assertEquals(1_300L, VoiceKnob.playedAt(1_000, 5_000, 5_200, 1.5f, LENGTH_MS, true));
        assertEquals(1_400L, VoiceKnob.playedAt(1_000, 5_000, 5_200, 2f, LENGTH_MS, true));
        // at the tick itself, and with a clock that went back, it is where the tick said
        assertEquals(1_000L, VoiceKnob.playedAt(1_000, 5_000, 5_000, 1.5f, LENGTH_MS, true));
        assertEquals(1_000L, VoiceKnob.playedAt(1_000, 5_000, 4_000, 1.5f, LENGTH_MS, true));
    }

    @Test
    public void a_note_at_rest_stays_and_a_late_tick_is_waited_for_short_of_the_end()
    {
        assertEquals(1_000L, VoiceKnob.playedAt(1_000, 5_000, 9_000, 1f, LENGTH_MS, false));
        // the next tick is late: the knob goes on for AHEAD_MS of it, no further
        assertEquals(1_000L + VoiceKnob.AHEAD_MS, VoiceKnob.playedAt(1_000, 5_000, 60_000, 1f, LENGTH_MS, true));
        assertEquals(1_000L + 2 * VoiceKnob.AHEAD_MS, VoiceKnob.playedAt(1_000, 5_000, 60_000, 2f, LENGTH_MS, true));
        // and never past the end
        assertEquals(LENGTH_MS, VoiceKnob.playedAt(9_900, 5_000, 5_400, 1f, LENGTH_MS, true));
        assertEquals(0L, VoiceKnob.playedAt(-300, 5_000, 5_000, 1f, LENGTH_MS, false));
    }

    // ---- inbox #82 ----

    @Test
    public void the_knob_of_a_note_that_plays_on_waits_for_a_player_behind_it_by_what_it_can_run_ahead()
    {
        assertEquals(VoiceKnob.AHEAD_MS + VoiceKnob.SLACK_MS, VoiceKnob.trailMs(1f));
        assertEquals(2 * VoiceKnob.AHEAD_MS + VoiceKnob.SLACK_MS, VoiceKnob.trailMs(2f));
        // slower than 1x it still waits as long as at 1x
        assertEquals(VoiceKnob.trailMs(1f), VoiceKnob.trailMs(0.5f));

        assertTrue(VoiceKnob.waits(2_400, 2_150, true, true, 1f));
        assertTrue(VoiceKnob.waits(2_400, 2_400 - VoiceKnob.trailMs(1f), true, true, 1f));
        assertTrue(VoiceKnob.waits(4_800, 3_300, true, true, 2f));
        // further behind: the note went back
        assertFalse(VoiceKnob.waits(2_400, 2_399 - VoiceKnob.trailMs(1f), true, true, 1f));
        assertFalse(VoiceKnob.waits(4_800, 3_300, true, true, 1f));
        // at the knob or ahead of it, the knob goes there
        assertFalse(VoiceKnob.waits(2_400, 2_400, true, true, 1f));
        assertFalse(VoiceKnob.waits(2_400, 2_900, true, true, 1f));
        // a note that stops shows where it stopped; one that starts, where it starts
        assertFalse(VoiceKnob.waits(2_400, 2_150, true, false, 1f));
        assertFalse(VoiceKnob.waits(2_400, 2_150, false, true, 1f));
    }

    @Test
    public void right_after_a_seek_of_a_note_that_plays_the_players_old_place_is_told_from_the_new_one()
    {
        // put on from 2 s to 7.5 s: 2 s is old, 7.5 s and on by the time since is the note there
        assertTrue(VoiceKnob.oldPlace(2_050, 7_500, 0, 1f, true, true));
        assertFalse(VoiceKnob.oldPlace(7_500, 7_500, 0, 1f, true, true));
        assertFalse(VoiceKnob.oldPlace(7_500 - VoiceKnob.SLACK_MS, 7_500, 0, 1f, true, true));
        assertTrue(VoiceKnob.oldPlace(7_499 - VoiceKnob.SLACK_MS, 7_500, 0, 1f, true, true));
        assertFalse(VoiceKnob.oldPlace(7_900, 7_500, 400, 1f, true, true));
        assertFalse(VoiceKnob.oldPlace(8_300, 7_500, 400, 2f, true, true));
        // put back from 8 s to 2.5 s: 8 s is old
        assertTrue(VoiceKnob.oldPlace(8_100, 2_500, 100, 1.5f, true, true));
        assertTrue(VoiceKnob.oldPlace(2_500 + 150 + VoiceKnob.SLACK_MS + 1, 2_500, 100, 1.5f, true, true));
        assertFalse(VoiceKnob.oldPlace(2_500 + 150 + VoiceKnob.SLACK_MS, 2_500, 100, 1.5f, true, true));
    }

    @Test
    public void no_place_is_old_for_a_note_that_stops_or_starts_nor_once_the_moment_is_over()
    {
        assertFalse(VoiceKnob.oldPlace(0, 7_500, 100, 1f, true, false));
        assertFalse(VoiceKnob.oldPlace(0, 7_500, 100, 1f, false, true));
        assertFalse(VoiceKnob.oldPlace(0, 7_500, 100, 1f, false, false));
        assertTrue(VoiceKnob.oldPlace(3_600, 7_500, VoiceKnob.SEEK_GUARD_MS, 1f, true, true));
        assertFalse(VoiceKnob.oldPlace(3_600, 7_500, VoiceKnob.SEEK_GUARD_MS + 1, 1f, true, true));
        // a clock that went back says nothing of the seek
        assertFalse(VoiceKnob.oldPlace(3_600, 7_500, -5, 1f, true, true));
    }

    @Test
    public void a_touch_takes_the_knob_within_a_finger_of_it()
    {
        final float half = VoiceKnob.TARGET_DP / 2f;
        assertTrue(VoiceKnob.onKnob(100f, 100f, half));
        assertTrue(VoiceKnob.onKnob(100f + half, 100f, half));
        assertTrue(VoiceKnob.onKnob(100f - half, 100f, half));
        assertFalse(VoiceKnob.onKnob(100f + half + 0.5f, 100f, half));
        assertFalse(VoiceKnob.onKnob(100f - half - 0.5f, 100f, half));
        assertEquals(48f, VoiceKnob.TARGET_DP, 0f);
    }

    @Test
    public void a_sideways_move_takes_the_knob_an_upright_one_does_not()
    {
        final float slop = 4f;
        assertTrue(VoiceKnob.grabs(4f, 0f, slop));
        assertTrue(VoiceKnob.grabs(-4f, 1f, slop));
        assertTrue(VoiceKnob.grabs(6f, 6f, slop));
        assertFalse(VoiceKnob.grabs(3.9f, 0f, slop));
        assertFalse(VoiceKnob.grabs(5f, 7f, slop));
        assertFalse(VoiceKnob.grabs(0f, -9f, slop));
        // ahead of the list's scroll and the row's swipe, which wait for the whole touch slop
        assertTrue(VoiceKnob.GRAB_SLOP_PART > 0f && VoiceKnob.GRAB_SLOP_PART < 1f);
    }

    @Test
    public void the_knob_grows_from_12_to_18_dp_under_the_finger_and_back()
    {
        assertEquals(12f, VoiceKnob.diameterDp(0f), 0f);
        assertEquals(18f, VoiceKnob.diameterDp(1f), 0f);
        assertEquals(15f, VoiceKnob.diameterDp(0.5f), EPSILON);
        assertEquals(18f, VoiceKnob.diameterDp(3f), 0f);
        assertEquals(12f, VoiceKnob.diameterDp(-1f), 0f);

        final long since = 1_000L;
        assertEquals(0f, VoiceKnob.growth(0f, 1f, since, since), 0f);
        assertEquals(0.5f, VoiceKnob.growth(0f, 1f, since, since + VoiceKnob.GROW_MS / 2), EPSILON);
        // there exactly, so the view stops drawing frames for it
        assertEquals(1f, VoiceKnob.growth(0f, 1f, since, since + VoiceKnob.GROW_MS), 0f);
        assertEquals(1f, VoiceKnob.growth(0.37f, 1f, since, since + 10 * VoiceKnob.GROW_MS), 0f);
        assertEquals(0f, VoiceKnob.growth(0.63f, 0f, since, since + VoiceKnob.GROW_MS), 0f);
        assertEquals(0.5f, VoiceKnob.growth(1f, 0f, since, since + VoiceKnob.GROW_MS / 2), EPSILON);
    }

    @Test
    public void talkback_steps_five_seconds_within_the_note()
    {
        assertEquals(5_000, VoiceKnob.STEP_MS);
        assertEquals(17_000, VoiceKnob.step(12_000, 60_000, true));
        assertEquals(7_000, VoiceKnob.step(12_000, 60_000, false));
        assertEquals(0, VoiceKnob.step(2_000, 60_000, false));
        assertEquals(60_000, VoiceKnob.step(58_000, 60_000, true));
        assertEquals(2_000, VoiceKnob.step(2_000, 0, true));
    }

    @Test
    public void letting_go_plays_on_what_was_playing_and_leaves_the_rest_waiting_there()
    {
        // it played to its end while the knob was held: it plays again from the knob
        assertTrue(VoiceKnob.resumes(true, false));
        // it plays: it goes on from the knob by itself
        assertFalse(VoiceKnob.resumes(true, true));
        // it was paused or not started: it waits at the knob
        assertFalse(VoiceKnob.resumes(false, false));
        assertFalse(VoiceKnob.resumes(false, true));
    }
}
