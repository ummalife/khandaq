package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

import static com.zoffcc.applications.trifa.AirConversationModel.RunKey;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): which rows of a log are the neighbours of a bubble. A row the log leaves out, or folds
 * into the row before it (an album behind its anchor, the caption of a photo), is none; it only carries on the time of
 * the row that shows it, and the unread mark over it stands over the next row that shows.
 */
public class AirBubblesTest
{
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
    private static final AirBubbleRun.Sizes SIZES = new AirBubbleRun.Sizes(16, 6, 16, 2, 8);
    private static final long NOON = 1_796_126_400_000L;
    private static final long MINUTE = 60_000L;

    /** A log of rows in memory. */
    private static final class Log extends AirBubbles.Rows
    {
        private final List<RunKey> keys = new ArrayList<>();
        private final List<Boolean> standing = new ArrayList<>();

        Log row(final String author, final long ms)
        {
            return row(new RunKey(author, ms, true), true);
        }

        Log folded(final String author, final long ms)
        {
            return row(new RunKey(author, ms, true), false);
        }

        Log row(final RunKey key, final boolean stands)
        {
            keys.add(key);
            standing.add(stands);
            return this;
        }

        @Override
        int count()
        {
            return keys.size();
        }

        /** The id of a row is its place and 100. */
        @Override
        long id(final int at)
        {
            return 100L + at;
        }

        @Override
        boolean stands(final int at)
        {
            return standing.get(at);
        }

        @Override
        RunKey key(final int at)
        {
            return keys.get(at);
        }
    }

    private static AirBubbleRun.Answer answer(final Log log, final int position, final long mark)
    {
        return AirBubbles.answer(log, position, log.key(position), log.key(position).author.isEmpty(), mark, UTC, SIZES);
    }

    private static AirBubbleRun.Answer answer(final Log log, final int position)
    {
        return answer(log, position, AirUnreadMark.NONE);
    }

    @Test
    public void the_neighbours_are_the_rows_the_log_shows()
    {
        final Log log = new Log().row("AMINA", NOON).row("AMINA", NOON + MINUTE).row("", NOON + 2 * MINUTE);
        assertFalse(answer(log, 0).joinsAbove);
        assertTrue(answer(log, 0).joinsBelow);
        assertTrue(answer(log, 1).joinsAbove);
        assertFalse(answer(log, 1).joinsBelow);
        assertFalse(answer(log, 2).joinsAbove);
    }

    @Test
    public void a_row_the_log_leaves_out_is_passed_over()
    {
        // Connection noise of a group between two messages of one member.
        final Log log = new Log().row("AMINA", NOON).row(RunKey.line(NOON + 1000L), false)
                                 .row("AMINA", NOON + MINUTE);
        assertTrue(answer(log, 0).joinsBelow);
        assertTrue(answer(log, 2).joinsAbove);
        assertEquals(2, answer(log, 2).gapAbove);
        // A line that shows ends the run.
        final Log shown = new Log().row("AMINA", NOON).row(RunKey.line(NOON + 1000L), true)
                                   .row("AMINA", NOON + MINUTE);
        assertFalse(answer(shown, 0).joinsBelow);
        assertFalse(answer(shown, 2).joinsAbove);
    }

    @Test
    public void the_rows_behind_an_album_or_a_photo_carry_on_its_time()
    {
        // A photo, its caption a minute later, and a text four and a half minutes after the caption.
        final Log log = new Log().row("AMINA", NOON).folded("AMINA", NOON + MINUTE)
                                 .row("AMINA", NOON + 5 * MINUTE + 30_000L);
        assertTrue(answer(log, 0).joinsBelow);
        assertTrue(answer(log, 2).joinsAbove);
        // Five minutes after the caption: a run of its own.
        final Log late = new Log().row("AMINA", NOON).folded("AMINA", NOON + MINUTE).row("AMINA", NOON + 6 * MINUTE);
        assertFalse(answer(late, 0).joinsBelow);
        assertFalse(answer(late, 2).joinsAbove);
        // Of several photos the last one.
        final Log album = new Log().row("", NOON).folded("", NOON + MINUTE).folded("", NOON + 3 * MINUTE)
                                   .row("", NOON + 7 * MINUTE);
        assertTrue(answer(album, 0).joinsBelow);
        assertTrue(answer(album, 3).joinsAbove);
    }

    @Test
    public void a_folded_row_of_somebody_else_carries_on_nothing()
    {
        final Log log = new Log().row("AMINA", NOON).row(RunKey.line(NOON + 4 * MINUTE), false)
                                 .row("AMINA", NOON + 6 * MINUTE);
        assertFalse(answer(log, 0).joinsBelow);
        assertFalse(answer(log, 2).joinsAbove);
    }

    @Test
    public void the_unread_mark_stands_over_its_row_and_ends_the_run_there()
    {
        final Log log = new Log().row("AMINA", NOON).row("AMINA", NOON + MINUTE).row("AMINA", NOON + 2 * MINUTE);
        assertFalse(answer(log, 0, 101L).joinsBelow);
        assertFalse(answer(log, 1, 101L).joinsAbove);
        assertEquals(8, answer(log, 1, 101L).gapAbove);
        assertTrue(answer(log, 1, 101L).joinsBelow);
        assertTrue(answer(log, 2, 101L).joinsAbove);
        // Over a row that does not show it stands over the next one that does.
        final Log hidden = new Log().row("AMINA", NOON).row(RunKey.line(NOON + 1000L), false)
                                    .row("AMINA", NOON + MINUTE);
        assertFalse(answer(hidden, 0, 101L).joinsBelow);
        assertFalse(answer(hidden, 2, 101L).joinsAbove);
    }

    @Test
    public void a_neighbour_is_not_looked_for_past_twenty_hidden_rows()
    {
        final Log near = new Log().row("AMINA", NOON);
        for (int i = 0; i < AirBubbles.LOOK - 1; i++)
        {
            near.row(RunKey.line(NOON + 1000L), false);
        }
        near.row("AMINA", NOON + MINUTE);
        assertTrue(answer(near, near.count() - 1).joinsAbove);
        assertTrue(answer(near, 0).joinsBelow);
        final Log far = new Log().row("AMINA", NOON);
        for (int i = 0; i < AirBubbles.LOOK; i++)
        {
            far.row(RunKey.line(NOON + 1000L), false);
        }
        far.row("AMINA", NOON + MINUTE);
        assertFalse(answer(far, far.count() - 1).joinsAbove);
        assertFalse(answer(far, 0).joinsBelow);
    }
}
