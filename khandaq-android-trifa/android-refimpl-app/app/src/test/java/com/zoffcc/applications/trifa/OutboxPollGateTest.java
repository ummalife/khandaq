package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (power, task 10, P3): the outbox passes read the database only while one of them can act.
 */
public class OutboxPollGateTest
{
    private static final long T = 1_800_000_000_000L;
    private static final List<OutboxPollGate.TextRow> NO_TEXTS = Collections.emptyList();
    private static final List<OutboxPollGate.FileRow> NO_FILES = Collections.emptyList();
    private static final OutboxPollGate.Verdict NOTHING = new OutboxPollGate.Verdict(false, Long.MAX_VALUE, 0L);
    private static final OutboxPollGate.Verdict SOMETHING = new OutboxPollGate.Verdict(true, Long.MAX_VALUE, 0L);

    // ------------------------------------------------------------------ the gate

    @Test
    public void it_polls_and_checks_until_a_check_found_nothing()
    {
        final OutboxPollGate gate = new OutboxPollGate();
        assertTrue(gate.shouldPoll(T, 5L));
        assertTrue(gate.shouldCheck(T, 5L));
        gate.checked(T, 5L, 5L, NOTHING);
        assertTrue(gate.isIdle());
        for (long now = T; now < T + OutboxPollGate.SAFETY_SCAN_MS; now += 5_000L)
        {
            assertFalse("tick at +" + (now - T), gate.shouldPoll(now, 5L));
        }
    }

    @Test
    public void a_write_of_the_outbox_tables_brings_the_passes_back_and_the_next_check_runs()
    {
        final OutboxPollGate gate = idle(5L);
        assertTrue(gate.shouldPoll(T + 1_000L, 6L));
        assertFalse(gate.isIdle());
        // busy until a check says otherwise, whatever the sequence does
        assertTrue(gate.shouldPoll(T + 2_000L, 6L));
        assertTrue(gate.shouldCheck(T + 2_000L, 6L));
        gate.checked(T + 2_000L, 6L, 6L, NOTHING);
        assertFalse(gate.shouldPoll(T + 3_000L, 6L));
    }

    @Test
    public void a_wake_changes_the_sequence_as_a_write_does()
    {
        final OutboxPollGate gate = new OutboxPollGate();
        final long before = gate.sequence(40L);
        gate.checked(T, before, before, NOTHING);
        assertFalse(gate.shouldPoll(T + 1_000L, gate.sequence(40L)));
        gate.wake();
        assertTrue(gate.shouldPoll(T + 2_000L, gate.sequence(40L)));
    }

    @Test
    public void a_due_time_brings_them_back_on_time()
    {
        final OutboxPollGate gate = new OutboxPollGate();
        gate.checked(T, 5L, 5L, new OutboxPollGate.Verdict(false, T + 45_000L, 0L));
        assertFalse(gate.shouldPoll(T + 44_999L, 5L));
        assertTrue(gate.shouldPoll(T + 45_000L, 5L));
    }

    @Test
    public void idle_passes_look_once_in_the_safety_interval_anyway()
    {
        final OutboxPollGate gate = idle(5L);
        assertFalse(gate.shouldPoll(T + OutboxPollGate.SAFETY_SCAN_MS - 1L, 5L));
        assertTrue(gate.shouldPoll(T + OutboxPollGate.SAFETY_SCAN_MS, 5L));
    }

    @Test
    public void a_clock_set_back_brings_them_back()
    {
        final OutboxPollGate gate = idle(5L);
        assertTrue(gate.shouldPoll(T - 60_000L, 5L));
    }

    @Test
    public void something_pending_keeps_them_on_and_the_check_waits_for_a_change_or_a_minute()
    {
        final OutboxPollGate gate = new OutboxPollGate();
        gate.checked(T, 5L, 5L, SOMETHING);
        assertFalse(gate.isIdle());
        assertTrue(gate.shouldPoll(T + 1_000L, 5L));
        assertFalse(gate.shouldCheck(T + 1_000L, 5L));
        assertFalse(gate.shouldCheck(T + OutboxPollGate.BUSY_RECHECK_MS - 1L, 5L));
        assertTrue(gate.shouldCheck(T + OutboxPollGate.BUSY_RECHECK_MS, 5L));
        assertTrue(gate.shouldCheck(T + 1_000L, 6L));
        assertTrue(gate.shouldCheck(T - 1_000L, 5L));
    }

    @Test
    public void a_write_during_the_check_keeps_them_on_and_checks_again_at_once()
    {
        final OutboxPollGate gate = new OutboxPollGate();
        gate.checked(T, 5L, 6L, NOTHING);
        assertFalse(gate.isIdle());
        assertTrue(gate.shouldPoll(T + 1_000L, 6L));
        assertTrue(gate.shouldCheck(T + 1_000L, 6L));
    }

    @Test
    public void a_failed_check_keeps_them_on_and_is_made_again()
    {
        final OutboxPollGate gate = new OutboxPollGate();
        gate.checked(T, 5L, 5L, SOMETHING);
        assertFalse(gate.shouldCheck(T + 1_000L, 5L));
        gate.checkFailed();
        assertTrue(gate.shouldPoll(T + 1_000L, 5L));
        assertTrue(gate.shouldCheck(T + 1_000L, 5L));
    }

    @Test
    public void what_is_still_being_sent_is_told_to_the_loop()
    {
        final OutboxPollGate gate = new OutboxPollGate();
        assertEquals(0L, gate.sendingUntilMs());
        gate.checked(T, 5L, 5L, new OutboxPollGate.Verdict(true, Long.MAX_VALUE, T + 90_000L));
        assertEquals(T + 90_000L, gate.sendingUntilMs());
        gate.checked(T + 100_000L, 6L, 6L, NOTHING);
        assertEquals(0L, gate.sendingUntilMs());
    }

    // ------------------------------------------------------------------ what the passes can act on

    @Test
    public void nothing_waiting_is_nothing_to_do()
    {
        final OutboxPollGate.Verdict v = OutboxPollGate.judge(T, NO_TEXTS, NO_FILES, false);
        assertFalse(v.pending);
        assertEquals(Long.MAX_VALUE, v.nextDueMs);
        assertEquals(0L, v.sendingUntilMs);
    }

    @Test
    public void a_text_to_a_friend_online_is_sent_by_the_resends_and_counts_as_being_sent_for_two_minutes()
    {
        final OutboxPollGate.Verdict fresh = judge(text(true, T - 1_000L));
        assertTrue(fresh.pending);
        assertEquals(T - 1_000L + OutboxPollGate.SENDING_WINDOW_MS, fresh.sendingUntilMs);
        final OutboxPollGate.Verdict old = judge(text(true, T - 3_600_000L));
        assertTrue(old.pending);
        assertEquals(0L, old.sendingUntilMs);
    }

    @Test
    public void a_text_to_a_friend_away_is_no_pass_s_work_and_has_no_due_time()
    {
        // KHANDAQ (NOT-03, docs/WAKE.md): its wakes are WakeService's, on their own clock, whether it went or not
        for (final long sent : new long[]{T - 1_000L, T - 20_000L, T - 3_600_000L, T - 86_400_000L})
        {
            final OutboxPollGate.Verdict v = judge(text(false, sent));
            assertFalse(v.pending);
            assertEquals(Long.MAX_VALUE, v.nextDueMs);
            assertEquals(0L, v.sendingUntilMs);
        }
    }

    @Test
    public void files_not_queued_yet_are_queued_and_queued_ones_go_or_wake_their_friend_once()
    {
        assertTrue(judgeFiles(new OutboxPollGate.FileRow(false, false, 1, T)).pending);
        final OutboxPollGate.Verdict online = judgeFiles(new OutboxPollGate.FileRow(true, true, 1, T - 1_000L));
        assertTrue(online.pending);
        assertEquals(T - 1_000L + OutboxPollGate.SENDING_WINDOW_MS, online.sendingUntilMs);
        assertTrue(judgeFiles(new OutboxPollGate.FileRow(false, true, 0, T)).pending);
        final OutboxPollGate.Verdict away = judgeFiles(new OutboxPollGate.FileRow(false, true, 1, T));
        assertFalse(away.pending);
        assertEquals(0L, away.sendingUntilMs);
    }

    @Test
    public void group_work_the_watchdog_can_do_is_pending()
    {
        assertTrue(OutboxPollGate.judge(T, NO_TEXTS, NO_FILES, true).pending);
    }

    // ------------------------------------------------------------------ helpers

    private static OutboxPollGate idle(final long sequence)
    {
        final OutboxPollGate gate = new OutboxPollGate();
        gate.checked(T, sequence, sequence, NOTHING);
        assertTrue(gate.isIdle());
        return gate;
    }

    private static OutboxPollGate.TextRow text(final boolean online, final long sent)
    {
        return new OutboxPollGate.TextRow(online, sent);
    }

    private static OutboxPollGate.Verdict judge(final OutboxPollGate.TextRow row)
    {
        return OutboxPollGate.judge(T, Collections.singletonList(row), NO_FILES, false);
    }

    private static OutboxPollGate.Verdict judgeFiles(final OutboxPollGate.FileRow row)
    {
        return OutboxPollGate.judge(T, NO_TEXTS, Collections.singletonList(row), false);
    }
}
