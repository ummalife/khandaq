package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #47): the caption of a batch of files is written with the batch, waiting to go, and held from the
 * group's flush until its file's offer releases it; that send wakes the members away, once.
 */
public class GroupCaptionHoldTest
{
    private static final long AT = 1_795_000_000_001L;

    @Test
    public void a_held_row_is_held_by_its_group_and_its_date()
    {
        final String group = "a1b2c3d4e5f60001";
        assertFalse(GroupCaptionHold.holds(group, AT));
        GroupCaptionHold.hold(group, AT);
        assertTrue(GroupCaptionHold.holds(group, AT));
        // The group id comes in either case.
        assertTrue(GroupCaptionHold.holds(group.toUpperCase(java.util.Locale.ROOT), AT));
        // Another row of the group, and the same date in another group, go as usual.
        assertFalse(GroupCaptionHold.holds(group, AT + 1));
        assertFalse(GroupCaptionHold.holds("a1b2c3d4e5f60009", AT));
        GroupCaptionHold.release(group, AT);
    }

    @Test
    public void a_released_row_goes_and_its_send_wakes_once()
    {
        final String group = "a1b2c3d4e5f60002";
        GroupCaptionHold.hold(group, AT);
        GroupCaptionHold.hold(group, AT + 1);
        assertFalse(GroupCaptionHold.takeWake(group, AT));
        GroupCaptionHold.release(group, AT);
        assertFalse(GroupCaptionHold.holds(group, AT));
        assertTrue(GroupCaptionHold.holds(group, AT + 1));
        assertTrue(GroupCaptionHold.takeWake(group, AT));
        // Sent again (it had to wait once more), it wakes nobody.
        assertFalse(GroupCaptionHold.takeWake(group, AT));
        GroupCaptionHold.release(group.toUpperCase(java.util.Locale.ROOT), AT + 1);
        assertFalse(GroupCaptionHold.holds(group, AT + 1));
        assertTrue(GroupCaptionHold.takeWake(group, AT + 1));
    }

    @Test
    public void a_waiting_text_that_was_never_held_wakes_nobody()
    {
        final String group = "a1b2c3d4e5f60003";
        GroupCaptionHold.release(group, AT);
        assertFalse(GroupCaptionHold.takeWake(group, AT));
        assertFalse(GroupCaptionHold.holds(group, AT));
    }

    @Test
    public void a_row_not_written_is_forgotten()
    {
        final String group = "a1b2c3d4e5f60004";
        GroupCaptionHold.hold(group, AT);
        GroupCaptionHold.drop(group, AT);
        assertFalse(GroupCaptionHold.holds(group, AT));
        GroupCaptionHold.release(group, AT);
        assertFalse(GroupCaptionHold.takeWake(group, AT));
    }

    @Test
    public void without_a_group_nothing_is_held()
    {
        GroupCaptionHold.hold(null, AT);
        assertFalse(GroupCaptionHold.holds(null, AT));
        GroupCaptionHold.release(null, AT);
        GroupCaptionHold.drop(null, AT);
        assertFalse(GroupCaptionHold.takeWake(null, AT));
    }
}
