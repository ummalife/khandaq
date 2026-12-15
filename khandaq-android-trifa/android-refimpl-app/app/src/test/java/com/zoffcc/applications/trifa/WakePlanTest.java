package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.WakePlan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 3): what of WakePlan the vectors do not reach, as WakeVectorsTest answers every
 * wake at once: a wake in flight (W8), a wake outside the plan (a file, a reaction, a group, a call), and the edge of
 * 180 days (W3).
 */
public class WakePlanTest
{
    private static final long T0 = 1_765_700_000_000L;

    private static WakePlan waiting(final String... keys)
    {
        final WakePlan plan = new WakePlan();
        plan.setNodeOnline(true);
        for (final String key : keys)
        {
            plan.setAddress(key, T0, false);
            plan.setWaitingSince(key, T0);
        }
        return plan;
    }

    @Test
    public void a_contact_whose_wake_is_in_flight_is_due_for_nothing_more_until_its_answer()
    {
        final WakePlan plan = waiting("A", "B");
        assertEquals("A", plan.nextDueAt(T0));
        assertEquals("B", plan.nextDueAt(T0));
        assertNull("both in flight", plan.nextDueAt(T0));
        assertNull("still in flight at the next slot", plan.nextDueAt(T0 + 3 * WakePlan.MINUTE));
        assertEquals("nothing is due before an answer", -1L, plan.nextCheckAfter(T0));
        plan.answer("A", WakePlan.Meaning.THROUGH, T0 + 1000);
        assertEquals("a check at its 45 s slot, which W5 then uses without a wake", T0 + 45 * WakePlan.SECOND,
                     plan.nextCheckAfter(T0 + 1000));
        assertNull(plan.nextDueAt(T0 + 45 * WakePlan.SECOND));
        assertEquals("its 2 min slot", T0 + 2 * WakePlan.MINUTE, plan.nextCheckAfter(T0 + 45 * WakePlan.SECOND));
    }

    @Test
    public void a_wake_outside_the_plan_waits_for_its_answer_and_moves_no_slot()
    {
        final WakePlan plan = waiting("A");
        // A file's wake goes first, a text waiting since the same moment.
        assertTrue(plan.mayWakeOutsideThePlan("A", T0));
        plan.beginWakeOutsideThePlan("A");
        assertFalse("one in flight at a time (W8)", plan.mayWakeOutsideThePlan("A", T0));
        assertNull("the text waits for the file's answer (W8)", plan.nextDueAt(T0));
        plan.answer("A", WakePlan.Meaning.USED, T0);
        assertTrue(plan.mayWakeOutsideThePlan("A", T0));
        assertEquals("the text's slot at once is still its own", "A", plan.nextDueAt(T0));
    }

    @Test
    public void an_answer_outside_the_plan_leaves_the_slots_of_a_text_where_they_were()
    {
        final WakePlan plan = waiting("A");
        assertEquals("A", plan.nextDueAt(T0));
        plan.answer("A", WakePlan.Meaning.THROUGH, T0);
        assertEquals("A", plan.nextDueAt(T0 + 45 * WakePlan.SECOND));
        plan.answer("A", WakePlan.Meaning.USED, T0 + 45 * WakePlan.SECOND);
        assertEquals("A", plan.nextDueAt(T0 + 2 * WakePlan.MINUTE));
        plan.answer("A", WakePlan.Meaning.USED, T0 + 2 * WakePlan.MINUTE);
        // A file's wake at 3 min, answered: the text's next slot is still 5 min, not one of those before it.
        plan.beginWakeOutsideThePlan("A");
        plan.answer("A", WakePlan.Meaning.USED, T0 + 3 * WakePlan.MINUTE);
        assertNull(plan.nextDueAt(T0 + 3 * WakePlan.MINUTE));
        assertEquals(T0 + 5 * WakePlan.MINUTE, plan.nextCheckAfter(T0 + 3 * WakePlan.MINUTE));
    }

    @Test
    public void a_wake_outside_the_plan_answered_404_429_or_401_holds_the_plan_too()
    {
        final WakePlan plan = waiting();
        plan.setAddress("A", T0, false);
        plan.setAddress("B", T0, false);
        plan.beginWakeOutsideThePlan("A");
        plan.answer("A", WakePlan.Meaning.DEAD, T0);
        assertTrue(plan.isDead("A"));
        assertFalse(plan.mayWakeOutsideThePlan("A", T0));
        assertFalse(plan.canWake("A", T0));

        plan.beginWakeOutsideThePlan("B");
        plan.answer("B", WakePlan.Meaning.ADDRESS_BACKOFF, T0);
        assertFalse("429: 1 min", plan.mayWakeOutsideThePlan("B", T0 + 59_999));
        assertTrue(plan.mayWakeOutsideThePlan("B", T0 + WakePlan.MINUTE));

        plan.beginWakeOutsideThePlan("B");
        plan.answer("B", WakePlan.Meaning.PROFILE_BACKOFF, T0 + WakePlan.MINUTE);
        plan.setAddress("C", T0, false);
        assertFalse("401: the whole profile waits", plan.mayWakeOutsideThePlan("C", T0 + WakePlan.MINUTE + 1));
    }

    @Test
    public void an_address_is_used_for_180_days_and_not_a_moment_more()
    {
        final WakePlan plan = waiting();
        plan.setAddress("A", T0, false);
        assertTrue(plan.canWake("A", T0 + 180 * WakePlan.DAY - 1));
        assertFalse(plan.canWake("A", T0 + 180 * WakePlan.DAY));
        plan.addressCameAt("A", T0 + 180 * WakePlan.DAY);
        assertTrue("a new packet 181 makes it young again", plan.canWake("A", T0 + 180 * WakePlan.DAY));
        assertFalse(plan.canWake("nobody", T0));
    }

    @Test
    public void a_restart_forgets_what_was_in_flight_and_waits_for_our_node()
    {
        final WakePlan plan = waiting("A");
        assertEquals("A", plan.nextDueAt(T0));
        plan.restart();
        assertFalse(plan.nodeOnline());
        assertNull("our node is offline after a start", plan.nextDueAt(T0 + 1000));
        plan.setNodeOnline(true);
        assertEquals("nothing in flight any more (W9)", "A", plan.nextDueAt(T0 + 1000));
    }
}
