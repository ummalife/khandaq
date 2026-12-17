package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Calendar;
import java.util.TimeZone;

import static com.zoffcc.applications.trifa.AirConversationModel.RunKey;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the place of a bubble in its run (design/DESIGN.md, "Bubbles: the conversation on every
 * client", Shape): which corners are round and which inner, and how far it stands below the one above it. One pure
 * function answers it for every row; the corners are by start and end, so a right-to-left screen mirrors them
 * (AirBubbleDrawableTest).
 */
public class AirBubbleRunTest
{
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    private static final int ROUND = 16;
    private static final int INNER = 6;
    /** Redesign v2: the author's bottom corner of the last bubble of a run, and the gaps 4 and 10. */
    private static final int TAIL = 4;
    private static final int TIGHT = 4;
    private static final int APART = 10;
    private static final AirBubbleRun.Sizes SIZES = new AirBubbleRun.Sizes(ROUND, INNER, TAIL, TIGHT, APART);
    private static final long NOON = utc(2026, 12, 1, 12, 0);
    private static final long MINUTE = 60_000L;

    private static long utc(final int year, final int month, final int day, final int hour, final int minute)
    {
        final Calendar calendar = Calendar.getInstance(UTC);
        calendar.clear();
        calendar.set(year, month - 1, day, hour, minute, 0);
        return calendar.getTimeInMillis();
    }

    private static RunKey theirs(final long ms)
    {
        return new RunKey("AMINA", ms, true);
    }

    private static RunKey ours(final long ms)
    {
        return new RunKey("", ms, true);
    }

    /** What stands as a run of one. */
    private static RunKey alone(final String author, final long ms)
    {
        return new RunKey(author, ms, false);
    }

    private static AirBubbleRun.Answer of(final RunKey previous, final RunKey entry, final RunKey next,
                                          final boolean ours)
    {
        return AirBubbleRun.of(previous, false, entry, false, next, ours, UTC, SIZES);
    }

    private static void corners(final AirBubbleRun.Answer answer, final int topStart, final int topEnd,
                                final int bottomEnd, final int bottomStart)
    {
        assertEquals("top start", topStart, answer.topStart);
        assertEquals("top end", topEnd, answer.topEnd);
        assertEquals("bottom end", bottomEnd, answer.bottomEnd);
        assertEquals("bottom start", bottomStart, answer.bottomStart);
    }

    // ---- the four places, on both sides ----

    @Test
    public void a_bubble_on_its_own_is_round_but_at_the_bottom_corner_of_its_authors_side()
    {
        for (final boolean ours : new boolean[]{false, true})
        {
            final AirBubbleRun.Answer answer = of(null, ours ? ours(NOON) : theirs(NOON), null, ours);
            corners(answer, ROUND, ROUND, ours ? TAIL : ROUND, ours ? ROUND : TAIL);
            assertFalse(answer.joinsAbove);
            assertFalse(answer.joinsBelow);
            assertEquals(APART, answer.gapAbove);
        }
    }

    @Test
    public void the_first_of_a_run_of_theirs_turns_the_bottom_corner_of_the_start_side()
    {
        final AirBubbleRun.Answer answer = of(null, theirs(NOON), theirs(NOON + MINUTE), false);
        corners(answer, ROUND, ROUND, ROUND, INNER);
        assertFalse(answer.joinsAbove);
        assertTrue(answer.joinsBelow);
        assertEquals(APART, answer.gapAbove);
    }

    @Test
    public void the_middle_of_a_run_of_theirs_turns_both_corners_of_the_start_side()
    {
        final AirBubbleRun.Answer answer = of(theirs(NOON), theirs(NOON + MINUTE), theirs(NOON + 2 * MINUTE), false);
        corners(answer, INNER, ROUND, ROUND, INNER);
        assertTrue(answer.joinsAbove);
        assertTrue(answer.joinsBelow);
        assertEquals(TIGHT, answer.gapAbove);
    }

    @Test
    public void the_last_of_a_run_of_theirs_turns_the_top_corner_of_the_start_side_and_ends_in_the_tail_corner()
    {
        final AirBubbleRun.Answer answer = of(theirs(NOON), theirs(NOON + MINUTE), null, false);
        corners(answer, INNER, ROUND, ROUND, TAIL);
        assertTrue(answer.joinsAbove);
        assertFalse(answer.joinsBelow);
        assertEquals(TIGHT, answer.gapAbove);
    }

    @Test
    public void ours_turn_the_corners_of_the_end_side()
    {
        corners(of(null, ours(NOON), ours(NOON + MINUTE), true), ROUND, ROUND, INNER, ROUND);
        corners(of(ours(NOON), ours(NOON + MINUTE), ours(NOON + 2 * MINUTE), true), ROUND, INNER, INNER, ROUND);
        corners(of(ours(NOON), ours(NOON + MINUTE), null, true), ROUND, INNER, TAIL, ROUND);
    }

    // ---- what ends a run ----

    @Test
    public void another_author_ends_a_run()
    {
        // Theirs, ours, theirs: three runs of one.
        corners(of(theirs(NOON), ours(NOON + MINUTE), theirs(NOON + 2 * MINUTE), true), ROUND, ROUND, TAIL, ROUND);
        final RunKey other = new RunKey("BILAL", NOON + MINUTE, true);
        corners(of(theirs(NOON), other, theirs(NOON + 2 * MINUTE), false), ROUND, ROUND, ROUND, TAIL);
        assertEquals(APART, of(theirs(NOON), other, null, false).gapAbove);
    }

    @Test
    public void five_minutes_end_a_run_and_less_do_not()
    {
        assertTrue(of(theirs(NOON), theirs(NOON + 5 * MINUTE - 1L), null, false).joinsAbove);
        assertFalse(of(theirs(NOON), theirs(NOON + 5 * MINUTE), null, false).joinsAbove);
        assertTrue(of(null, theirs(NOON), theirs(NOON + 5 * MINUTE - 1L), false).joinsBelow);
        assertFalse(of(null, theirs(NOON), theirs(NOON + 5 * MINUTE), false).joinsBelow);
        // From each to the next: a run may be as long as it likes.
        final AirBubbleRun.Answer late = of(theirs(NOON + 4 * MINUTE), theirs(NOON + 8 * MINUTE),
                                            theirs(NOON + 12 * MINUTE), false);
        assertTrue(late.joinsAbove);
        assertTrue(late.joinsBelow);
    }

    @Test
    public void a_day_ends_a_run()
    {
        final RunKey late = theirs(utc(2026, 12, 1, 23, 59));
        final RunKey early = theirs(utc(2026, 12, 2, 0, 1));
        assertFalse(of(late, early, null, false).joinsAbove);
        assertFalse(of(null, late, early, false).joinsBelow);
        assertEquals(APART, of(late, early, null, false).gapAbove);
    }

    @Test
    public void the_unread_mark_ends_a_run_on_both_its_sides()
    {
        final AirBubbleRun.Answer under = AirBubbleRun.of(theirs(NOON), true, theirs(NOON + MINUTE), false,
                                                          theirs(NOON + 2 * MINUTE), false, UTC, SIZES);
        corners(under, ROUND, ROUND, ROUND, INNER);
        assertFalse(under.joinsAbove);
        assertEquals(APART, under.gapAbove);
        final AirBubbleRun.Answer over = AirBubbleRun.of(theirs(NOON), false, theirs(NOON + MINUTE), true,
                                                         theirs(NOON + 2 * MINUTE), false, UTC, SIZES);
        corners(over, INNER, ROUND, ROUND, TAIL);
        assertFalse(over.joinsBelow);
    }

    @Test
    public void a_service_line_ends_a_run_and_stands_apart_from_it()
    {
        final RunKey line = RunKey.line(NOON + MINUTE);
        assertFalse(of(theirs(NOON), line, theirs(NOON + 2 * MINUTE), false).joinsAbove);
        assertFalse(of(null, theirs(NOON), line, false).joinsBelow);
        assertFalse(of(line, theirs(NOON + 2 * MINUTE), null, false).joinsAbove);
        assertEquals(APART, of(theirs(NOON), line, null, false).gapAbove);
        assertEquals(APART, of(line, theirs(NOON + 2 * MINUTE), null, false).gapAbove);
    }

    @Test
    public void service_lines_one_after_another_stand_close_and_each_is_a_round_plate_of_its_own()
    {
        final AirBubbleRun.Answer second = of(RunKey.line(NOON), RunKey.line(NOON + MINUTE), null, false);
        corners(second, ROUND, ROUND, ROUND, ROUND);
        assertFalse(second.joinsAbove);
        assertEquals(TIGHT, second.gapAbove);
        // Whatever the time between them, but not over a day or the unread mark.
        assertEquals(TIGHT, of(RunKey.line(NOON), RunKey.line(NOON + 60 * MINUTE), null, false).gapAbove);
        assertEquals(APART, of(RunKey.line(utc(2026, 12, 1, 23, 59)), RunKey.line(utc(2026, 12, 2, 0, 1)), null,
                               false).gapAbove);
        assertEquals(APART, AirBubbleRun.of(RunKey.line(NOON), true, RunKey.line(NOON + MINUTE), false, null, false,
                                            UTC, SIZES).gapAbove);
    }

    // ---- what stands as a run of one ----

    @Test
    public void a_private_message_an_unconfirmed_author_and_a_large_emoji_are_runs_of_one()
    {
        final AirBubbleRun.Answer answer = of(theirs(NOON), alone("AMINA", NOON + MINUTE), theirs(NOON + 2 * MINUTE),
                                              false);
        corners(answer, ROUND, ROUND, ROUND, TAIL);
        assertEquals(APART, answer.gapAbove);
        // Nor does one after another join, and their neighbours close their own runs.
        assertFalse(of(alone("AMINA", NOON), alone("AMINA", NOON + MINUTE), null, false).joinsAbove);
        assertFalse(of(null, theirs(NOON), alone("AMINA", NOON + MINUTE), false).joinsBelow);
        assertFalse(of(alone("AMINA", NOON), theirs(NOON + MINUTE), null, false).joinsAbove);
    }

    // ---- an entry that shows more than one message ----

    @Test
    public void the_five_minutes_count_from_the_last_message_an_entry_shows()
    {
        // An album whose last photo, or a photo whose caption, came a minute after its first.
        final RunKey album = theirs(NOON).until(NOON + MINUTE);
        assertTrue(of(album, theirs(NOON + 5 * MINUTE), null, false).joinsAbove);
        assertFalse(of(album, theirs(NOON + 6 * MINUTE), null, false).joinsAbove);
        assertTrue(of(null, album, theirs(NOON + 5 * MINUTE), false).joinsBelow);
        // Its own place goes by its first.
        assertTrue(of(theirs(NOON - 4 * MINUTE), album, null, false).joinsAbove);
        assertFalse(of(theirs(NOON - 5 * MINUTE), album, null, false).joinsAbove);
    }
}
