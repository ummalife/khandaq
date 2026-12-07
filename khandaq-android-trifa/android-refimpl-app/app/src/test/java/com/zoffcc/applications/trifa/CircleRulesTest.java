package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 26): the rules of circles on Android that are not the reference's own (docs/VIDEO-MESSAGES.md sections
 * 1, 2 and 5): the square cut upright and never mirrored, the cap and its one retry, the tag's length, what follows the
 * end of a recording, and which circle plays: one at a time, the one nearest the end of the log while at least half on
 * screen, none with reduced motion, in Battery Saver or while one plays with sound, and only a play with sound to the
 * end takes the unread dot away.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CircleRulesTest
{
    private static final float EPS = 1e-4f;

    // ---- the square cut (CircleGeometry) ----

    private static void assertPoint(final String what, final float[] m, final float u, final float v, final float x,
                                    final float y)
    {
        final float[] p = CircleGeometry.apply(m, u, v);
        assertEquals(what + " x", x, p[0], EPS);
        assertEquals(what + " y", y, p[1], EPS);
    }

    @Test
    public void the_centre_of_the_square_is_the_centre_of_the_picture_at_every_turn()
    {
        for (final int turn : new int[]{0, 90, 180, 270, -90, 450})
        {
            assertPoint("turn " + turn, CircleGeometry.squareUpright(640, 480, turn), 0.5f, 0.5f, 0.5f, 0.5f);
        }
    }

    @Test
    public void a_buffer_that_turns_90_degrees_gives_its_upright_centre_square()
    {
        // 640 by 480 turning 90 clockwise stands 480 by 640: the square is all its width and the middle 3/4 of it.
        final float[] m = CircleGeometry.squareUpright(640, 480, 90);
        // The square's top left (u 0, v 1) is the upright picture's (0, 0.875), which before the turn is the
        // buffer's (0.125, 0): its bottom left, as CircleTestSource draws it (buffer x = upright y).
        assertPoint("top left", m, 0f, 1f, 0.125f, 0f);
        assertPoint("top right", m, 1f, 1f, 0.125f, 1f);
        assertPoint("bottom left", m, 0f, 0f, 0.875f, 0f);
        assertPoint("bottom right", m, 1f, 0f, 0.875f, 1f);
    }

    @Test
    public void the_other_turns_and_no_turn()
    {
        // No turn: the centre square of a landscape buffer, its middle 3/4 across, not mirrored (left stays left).
        final float[] none = CircleGeometry.squareUpright(640, 480, 0);
        assertPoint("0 top left", none, 0f, 1f, 0.125f, 1f);
        assertPoint("0 bottom right", none, 1f, 0f, 0.875f, 0f);
        // Half a turn: upside down.
        final float[] half = CircleGeometry.squareUpright(640, 480, 180);
        assertPoint("180 top left", half, 0f, 1f, 0.875f, 0f);
        // 270: the other way round from 90.
        final float[] back = CircleGeometry.squareUpright(640, 480, 270);
        assertPoint("270 top left", back, 0f, 1f, 0.875f, 1f);
        assertPoint("270 bottom right", back, 1f, 0f, 0.125f, 0f);
    }

    @Test
    public void the_file_is_never_mirrored()
    {
        // A mirror would turn the orientation of the square's corners: their order around it is kept at every turn.
        for (final int turn : new int[]{0, 90, 180, 270})
        {
            final float[] m = CircleGeometry.squareUpright(640, 480, turn);
            final float[] a = CircleGeometry.apply(m, 0f, 0f);
            final float[] b = CircleGeometry.apply(m, 1f, 0f);
            final float[] c = CircleGeometry.apply(m, 0f, 1f);
            final float cross = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
            assertTrue("turn " + turn + " keeps its hand", cross > 0f);
        }
    }

    @Test
    public void a_square_buffer_is_cut_whole_and_the_product_is_the_composition()
    {
        final float[] square = CircleGeometry.squareUpright(480, 480, 0);
        assertPoint("whole", square, 0f, 1f, 0f, 1f);
        final float[] flip = new float[16];
        flip[0] = 1f;
        flip[5] = -1f;
        flip[10] = 1f;
        flip[13] = 1f;
        flip[15] = 1f;
        final float[] both = CircleGeometry.multiply(flip, CircleGeometry.squareUpright(640, 480, 90));
        final float[] inner = CircleGeometry.apply(CircleGeometry.squareUpright(640, 480, 90), 0f, 1f);
        final float[] outer = CircleGeometry.apply(flip, inner[0], inner[1]);
        assertPoint("composed", both, 0f, 1f, outer[0], outer[1]);
        assertPoint("identity", CircleGeometry.identity(), 0.3f, 0.7f, 0.3f, 0.7f);
    }

    // ---- the end of a recording and the file (CircleRecorder) ----

    @Test
    public void a_locked_recording_waits_for_send_and_a_held_one_goes()
    {
        assertEquals(CircleRecorder.Then.SEND, CircleRecorder.then(VideoMessages.After.SEND, true));
        assertEquals(CircleRecorder.Then.SEND, CircleRecorder.then(VideoMessages.After.SEND, false));
        assertEquals(CircleRecorder.Then.PREVIEW, CircleRecorder.then(VideoMessages.After.PREVIEW, true));
        // Nothing goes without Send: with its conversation gone a locked one is deleted, never sent.
        assertEquals(CircleRecorder.Then.FORGET, CircleRecorder.then(VideoMessages.After.PREVIEW, false));
        assertEquals(CircleRecorder.Then.FORGET, CircleRecorder.then(VideoMessages.After.DROP, true));
        // The minute: a held one goes at once, a locked one to its preview.
        assertEquals(CircleRecorder.Then.SEND,
                     CircleRecorder.then(VideoMessages.afterRecording(VideoMessages.MAX_MS, false), true));
        assertEquals(CircleRecorder.Then.PREVIEW,
                     CircleRecorder.then(VideoMessages.afterRecording(VideoMessages.MAX_MS, true), true));
        assertTrue(VideoMessages.stopsAt(VideoMessages.MAX_MS));
        assertFalse(VideoMessages.stopsAt(VideoMessages.MAX_MS - 1));
        // Under a second nothing goes, held or locked.
        assertEquals(CircleRecorder.Then.FORGET,
                     CircleRecorder.then(VideoMessages.afterRecording(999L, true), true));
        assertEquals(CircleRecorder.Then.FORGET,
                     CircleRecorder.then(VideoMessages.afterRecording(999L, false), true));
    }

    @Test
    public void over_the_cap_it_is_made_once_more_and_then_not_sent()
    {
        assertEquals(CircleRecorder.CapStep.KEEP, CircleRecorder.capStep(1L, false));
        assertEquals(CircleRecorder.CapStep.KEEP, CircleRecorder.capStep(VideoMessages.CAP_BYTES, false));
        assertEquals(CircleRecorder.CapStep.KEEP, CircleRecorder.capStep(VideoMessages.CAP_BYTES, true));
        assertEquals(CircleRecorder.CapStep.RETRY, CircleRecorder.capStep(VideoMessages.CAP_BYTES + 1L, false));
        assertEquals(CircleRecorder.CapStep.FAIL, CircleRecorder.capStep(VideoMessages.CAP_BYTES + 1L, true));
        assertEquals(CircleRecorder.CapStep.FAIL, CircleRecorder.capStep(0L, false));
    }

    @Test
    public void the_tag_says_the_files_own_length_within_its_bounds()
    {
        assertEquals(12_480L, CircleRecorder.tagLength(12_480L, 12_533L));
        // The container said nothing: the encoder's count.
        assertEquals(12_533L, CircleRecorder.tagLength(-1L, 12_533L));
        // A little short of a second by the container's count is a second; a lot short is nothing.
        assertEquals(VideoMessages.MIN_MS, CircleRecorder.tagLength(960L, 1_010L));
        assertEquals(-1L, CircleRecorder.tagLength(850L, 850L));
        // Never over a minute.
        assertEquals(VideoMessages.MAX_MS, CircleRecorder.tagLength(60_040L, 60_040L));
    }

    @Test
    public void the_running_time_counts_from_0_00()
    {
        assertEquals("0:00", CircleOverlay.timerText(0L));
        assertEquals("0:00", CircleOverlay.timerText(999L));
        assertEquals("0:01", CircleOverlay.timerText(1_000L));
        assertEquals("0:59", CircleOverlay.timerText(59_999L));
        assertEquals("1:00", CircleOverlay.timerText(60_000L));
    }

    @Test
    public void the_live_circle_is_as_large_as_fits_and_at_most_320_across()
    {
        // A phone of 411 dp: 320.
        assertEquals(320, CircleOverlay.liveSide(411, 700, 1f));
        // Narrow: what fits beside the margins and the ring.
        assertEquals(360 - 2 * (24 + 4 + 3), CircleOverlay.liveSide(360, 700, 1f));
        // At 3 px a dp: 960 px.
        assertEquals(960, CircleOverlay.liveSide(1233, 2100, 3f));
    }

    // ---- which circle plays (CirclePlayback) ----

    private static CirclePlayback.Candidate c(final float shown, final int bottom, final boolean here)
    {
        return new CirclePlayback.Candidate(shown, bottom, here);
    }

    @Test
    public void one_circle_autoplays_the_one_nearest_the_end_of_the_log()
    {
        final List<CirclePlayback.Candidate> on = Arrays.asList(c(1f, 300, true), c(1f, 900, true), c(1f, 600, true));
        assertEquals(1, CirclePlayback.autoplay(on, false, false, false));
    }

    @Test
    public void only_one_at_least_half_on_screen_and_here()
    {
        // The nearest the end is cut to 49 %: the next one plays.
        assertEquals(0, CirclePlayback.autoplay(Arrays.asList(c(0.5f, 300, true), c(0.49f, 900, true)), false, false,
                                                false));
        // One not here yet never plays.
        assertEquals(0, CirclePlayback.autoplay(Arrays.asList(c(1f, 300, true), c(1f, 900, false)), false, false,
                                                false));
        assertEquals(-1, CirclePlayback.autoplay(Collections.singletonList(c(0.2f, 300, true)), false, false, false));
        assertEquals(-1, CirclePlayback.autoplay(new ArrayList<>(), false, false, false));
    }

    @Test
    public void none_with_reduced_motion_in_battery_saver_or_while_one_plays_with_sound()
    {
        final List<CirclePlayback.Candidate> on = Collections.singletonList(c(1f, 300, true));
        assertEquals(0, CirclePlayback.autoplay(on, false, false, false));
        assertEquals(-1, CirclePlayback.autoplay(on, true, false, false));
        assertEquals(-1, CirclePlayback.autoplay(on, false, true, false));
        assertEquals(-1, CirclePlayback.autoplay(on, false, false, true));
    }

    @Test
    public void playing_with_sound_goes_on_while_half_of_it_is_on_screen()
    {
        assertTrue(CirclePlayback.keepsSound(1f));
        assertTrue(CirclePlayback.keepsSound(0.5f));
        assertFalse(CirclePlayback.keepsSound(0.49f));
        assertFalse(CirclePlayback.keepsSound(0f));
    }

    @Test
    public void only_a_play_with_sound_to_its_end_takes_the_dot_away()
    {
        assertTrue(CirclePlayback.clearsDot(true, true));
        assertFalse("a muted autoplay never does", CirclePlayback.clearsDot(false, true));
        assertFalse("a play stopped before its end does not", CirclePlayback.clearsDot(true, false));
        assertFalse(CirclePlayback.clearsDot(false, false));
    }
}
