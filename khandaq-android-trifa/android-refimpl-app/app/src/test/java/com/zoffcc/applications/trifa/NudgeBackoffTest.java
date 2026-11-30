package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (power, task 10, P4): a public group alone in the background bootstraps less and less often, up to once in
 * 10 minutes; while someone looks it stays every 20 s.
 */
public class NudgeBackoffTest
{
    /** The middle of the jitter: the base wait itself. */
    private static final double MID = 0.5;

    @Test
    public void quiet_nudges_double_the_wait_up_to_ten_minutes()
    {
        final NudgeBackoff backoff = new NudgeBackoff();
        final long[] expected = {20_000L, 40_000L, 80_000L, 160_000L, 320_000L, 600_000L, 600_000L, 600_000L};
        for (int i = 0; i < expected.length; i++)
        {
            assertEquals("nudge " + i, expected[i], backoff.afterNudge(false, MID));
        }
        for (int i = 0; i < 100; i++)
        {
            assertEquals(NudgeBackoff.MAX_MS, backoff.afterNudge(false, MID));
        }
    }

    @Test
    public void while_someone_looks_it_stays_at_the_base_and_the_next_quiet_one_starts_over()
    {
        final NudgeBackoff backoff = new NudgeBackoff();
        backoff.afterNudge(false, MID);
        backoff.afterNudge(false, MID);
        backoff.afterNudge(false, MID);
        assertEquals(NudgeBackoff.BASE_MS, backoff.afterNudge(true, MID));
        assertEquals(NudgeBackoff.BASE_MS, backoff.afterNudge(true, MID));
        assertEquals(NudgeBackoff.BASE_MS, backoff.afterNudge(false, MID));
        assertEquals(2 * NudgeBackoff.BASE_MS, backoff.afterNudge(false, MID));
    }

    @Test
    public void a_reset_starts_over()
    {
        final NudgeBackoff backoff = new NudgeBackoff();
        for (int i = 0; i < 6; i++)
        {
            backoff.afterNudge(false, MID);
        }
        backoff.reset();
        assertEquals(NudgeBackoff.BASE_MS, backoff.afterNudge(false, MID));
        assertEquals(2 * NudgeBackoff.BASE_MS, backoff.afterNudge(false, MID));
    }

    @Test
    public void every_wait_has_the_jitter_of_rule_four()
    {
        final NudgeBackoff backoff = new NudgeBackoff();
        assertEquals(Math.round(NudgeBackoff.BASE_MS * 0.7), backoff.afterNudge(true, 0.0));
        assertEquals(Math.round(NudgeBackoff.BASE_MS * 1.3), backoff.afterNudge(true, 1.0));
        for (int i = 0; i < 10; i++)
        {
            backoff.afterNudge(false, MID);
        }
        final long low = backoff.afterNudge(false, 0.0);
        final long high = backoff.afterNudge(false, 1.0);
        assertEquals(Math.round(NudgeBackoff.MAX_MS * 0.7), low);
        assertEquals(Math.round(NudgeBackoff.MAX_MS * 1.3), high);
        assertTrue(high <= 13L * 60_000L);
    }
}
