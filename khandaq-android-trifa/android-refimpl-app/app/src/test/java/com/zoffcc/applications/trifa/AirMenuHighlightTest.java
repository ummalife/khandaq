package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #102): the rows that stand in the selected tint while the menu of their message is up
 * (AirMenuHighlight): a message's own row or all the rows of its album, one message at a time, and the rows that look
 * different after each change, which are the ones drawn again.
 */
public class AirMenuHighlightTest
{
    private final AirMenuHighlight highlight = new AirMenuHighlight();

    @Test
    public void a_message_lights_its_own_row()
    {
        assertEquals(ids(7L), AirMenuHighlight.rowsOf(7L, null));
        assertEquals(ids(7L), AirMenuHighlight.rowsOf(7L, Collections.emptyList()));
        // A group's placeholder of a file that is coming has an id below zero.
        assertEquals(ids(-7L), AirMenuHighlight.rowsOf(-7L, null));
    }

    @Test
    public void an_album_lights_all_of_its_rows_whichever_was_held_down()
    {
        // Four photos and the caption.
        final List<Long> album = Arrays.asList(11L, 12L, 13L, 14L, 15L);
        assertEquals(ids(11L, 12L, 13L, 14L, 15L), AirMenuHighlight.rowsOf(11L, album));
        assertEquals(ids(11L, 12L, 13L, 14L, 15L), AirMenuHighlight.rowsOf(13L, album));
        // The message held down is lit in any case.
        assertEquals(ids(10L, 11L, 12L), AirMenuHighlight.rowsOf(10L, Arrays.asList(11L, 12L)));
    }

    @Test
    public void the_menus_message_is_lit_and_no_other()
    {
        assertFalse(highlight.covers(7L));
        assertEquals(ids(7L), highlight.show(AirMenuHighlight.rowsOf(7L, null)));
        assertTrue(highlight.covers(7L));
        assertFalse(highlight.covers(6L));
        assertFalse(highlight.covers(8L));
        // What a row that is no message asks with (MediaAlbumUi.idOf).
        assertFalse(highlight.covers(-1L));
    }

    @Test
    public void the_next_menu_takes_the_tint_from_the_last_one()
    {
        highlight.show(AirMenuHighlight.rowsOf(7L, null));
        assertEquals("both are drawn again", ids(7L, 9L), highlight.show(AirMenuHighlight.rowsOf(9L, null)));
        assertFalse(highlight.covers(7L));
        assertTrue(highlight.covers(9L));

        assertEquals(ids(9L, 11L, 12L), highlight.show(AirMenuHighlight.rowsOf(11L, Arrays.asList(11L, 12L))));
        assertFalse(highlight.covers(9L));
        assertTrue(highlight.covers(11L));
        assertTrue(highlight.covers(12L));

        assertEquals(ids(9L, 11L, 12L), highlight.show(AirMenuHighlight.rowsOf(9L, null)));
        assertTrue(highlight.covers(9L));
        assertFalse(highlight.covers(11L));
        assertFalse(highlight.covers(12L));
    }

    @Test
    public void the_menu_gone_leaves_no_row_in_the_tint()
    {
        highlight.show(AirMenuHighlight.rowsOf(11L, Arrays.asList(11L, 12L)));
        assertEquals(ids(11L, 12L), highlight.clear());
        assertFalse(highlight.covers(11L));
        assertFalse(highlight.covers(12L));

        // Again, and with no menu before: nothing to draw.
        assertEquals(ids(), highlight.clear());
        assertEquals(ids(), new AirMenuHighlight().clear());

        // The next menu lights its own and nothing of the last one.
        assertEquals(ids(12L), highlight.show(AirMenuHighlight.rowsOf(12L, null)));
        assertFalse(highlight.covers(11L));
    }

    @Test
    public void a_log_that_changes_under_the_menu_draws_again_only_what_looks_different()
    {
        highlight.show(AirMenuHighlight.rowsOf(11L, Arrays.asList(11L, 12L)));
        assertEquals("the same rows", ids(), highlight.show(AirMenuHighlight.rowsOf(11L, Arrays.asList(11L, 12L))));
        assertEquals("one more photo came", ids(13L),
                     highlight.show(AirMenuHighlight.rowsOf(11L, Arrays.asList(11L, 12L, 13L))));
        assertEquals("one was taken back", ids(12L),
                     highlight.show(AirMenuHighlight.rowsOf(11L, Arrays.asList(11L, 13L))));
        assertTrue(highlight.covers(11L));
        assertFalse(highlight.covers(12L));
        assertTrue(highlight.covers(13L));
        assertEquals(ids(11L, 13L), highlight.clear());
    }

    @Test
    public void what_is_handed_in_and_out_does_not_reach_the_rows_lit()
    {
        final List<Long> rows = new ArrayList<>(Arrays.asList(11L, 12L));
        final Set<Long> changed = highlight.show(rows);
        rows.remove(12L);
        rows.add(13L);
        changed.clear();
        assertTrue(highlight.covers(11L));
        assertTrue(highlight.covers(12L));
        assertFalse(highlight.covers(13L));
    }

    private static Set<Long> ids(final Long... ids)
    {
        return new HashSet<>(Arrays.asList(ids));
    }
}
