package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (power, task 10, P2): group maintenance once a second, and on the next tick after a group event, instead of
 * on every tox_iterate.
 */
public class MaintenanceScheduleTest
{
    @Test
    public void the_first_tick_runs_the_pass_even_right_after_boot()
    {
        assertTrue(new MaintenanceSchedule(1_000L).due(5_000L));
        // elapsedRealtime can be below one interval in the first second after boot
        final MaintenanceSchedule early = new MaintenanceSchedule(1_000L);
        assertTrue(early.due(300L));
        assertFalse(early.due(600L));
    }

    @Test
    public void ticks_inside_the_interval_do_not_run_it_and_the_first_one_after_does()
    {
        final MaintenanceSchedule schedule = new MaintenanceSchedule(1_000L);
        assertTrue(schedule.due(10_000L));
        for (long now = 10_020L; now < 11_000L; now += 20L)
        {
            assertFalse("tick at " + now, schedule.due(now));
        }
        assertTrue(schedule.due(11_000L));
        assertFalse(schedule.due(11_020L));
    }

    @Test
    public void a_request_runs_it_on_the_next_tick_once()
    {
        final MaintenanceSchedule schedule = new MaintenanceSchedule(1_000L);
        assertTrue(schedule.due(10_000L));
        schedule.request();
        assertTrue(schedule.due(10_020L));
        assertFalse(schedule.due(10_040L));
        // and the interval counts from that run
        assertFalse(schedule.due(10_900L));
        assertTrue(schedule.due(11_020L));
    }

    @Test
    public void a_request_made_while_a_pass_runs_is_not_lost()
    {
        final MaintenanceSchedule schedule = new MaintenanceSchedule(1_000L);
        schedule.due(10_000L);
        schedule.request();
        assertTrue(schedule.due(10_020L));
        // the pass that just started looked at the groups already; this one came after
        schedule.request();
        assertTrue(schedule.due(10_040L));
    }

    @Test
    public void a_clock_that_went_back_runs_the_pass_rather_than_stopping_it()
    {
        final MaintenanceSchedule schedule = new MaintenanceSchedule(1_000L);
        assertTrue(schedule.due(50_000L));
        assertTrue(schedule.due(1_000L));
        assertFalse(schedule.due(1_500L));
    }
}
