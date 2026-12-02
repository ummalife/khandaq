package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (power, task 10, P1): only a group with trouble asks for the 20 ms loop, and only in the first minute of
 * that trouble; a public group that is simply active and full no longer does.
 */
public class FastGroupIterateTest
{
    private static final long T = 1_000_000L;
    private static final long W = FastGroupIterate.WINDOW_MS;

    private static void pass(final FastGroupIterate fast, final long now, final Object[]... groups)
    {
        fast.startPass();
        for (final Object[] g : groups)
        {
            fast.observe((String) g[0], (Boolean) g[1], (Long) g[2], (Boolean) g[3], (Boolean) g[4], now);
        }
        fast.endPass();
    }

    private static Object[] group(final String id, final boolean connected, final long peers, final boolean isPublic,
                                  final boolean degraded)
    {
        return new Object[]{id, connected, peers, isPublic, degraded};
    }

    @Test
    public void nothing_before_the_first_pass()
    {
        assertFalse(new FastGroupIterate().needsFast(T));
    }

    @Test
    public void a_public_group_connected_full_and_healthy_does_not_ask_for_it()
    {
        final FastGroupIterate fast = new FastGroupIterate();
        pass(fast, T, group("community", true, 40L, true, false));
        assertFalse(fast.needsFast(T));
        pass(fast, T + 10_000L, group("community", true, 40L, true, false));
        assertFalse(fast.needsFast(T + 10_000L));
        pass(fast, T + 20_000L, group("two of us", true, 2L, true, false));
        assertFalse("another member is not alone", fast.needsFast(T + 20_000L));
    }

    @Test
    public void a_private_group_with_members_does_not_ask_for_it_and_alone_neither()
    {
        final FastGroupIterate fast = new FastGroupIterate();
        pass(fast, T, group("family", true, 3L, false, false));
        assertFalse(fast.needsFast(T));
        pass(fast, T + 1_000L, group("family", true, 1L, false, false));
        assertFalse(fast.needsFast(T + 1_000L));
    }

    @Test
    public void trouble_asks_for_it_for_the_first_minute_only()
    {
        final Object[][] troubles = {
                group("connecting", false, 5L, true, false),
                group("private connecting", false, 3L, false, false),
                group("public alone", true, 1L, true, false),
                group("public empty", true, 0L, true, false),
                group("mesh degraded", true, 5L, true, true),
                group("private mesh degraded", true, 3L, false, true)};
        for (final Object[] trouble : troubles)
        {
            final FastGroupIterate fast = new FastGroupIterate();
            pass(fast, T, trouble);
            assertTrue((String) trouble[0], fast.needsFast(T));
            pass(fast, T + W - 1L, trouble);
            assertTrue((String) trouble[0], fast.needsFast(T + W - 1L));
            pass(fast, T + W, trouble);
            assertFalse((String) trouble[0], fast.needsFast(T + W));
            pass(fast, T + 100 * W, trouble);
            assertFalse((String) trouble[0], fast.needsFast(T + 100 * W));
        }
    }

    @Test
    public void a_change_of_its_state_starts_the_minute_again()
    {
        final FastGroupIterate fast = new FastGroupIterate();
        pass(fast, T, group("g", false, 1L, true, false));
        pass(fast, T + 2 * W, group("g", false, 1L, true, false));
        assertFalse(fast.needsFast(T + 2 * W));
        // connected, still alone: another trouble, another minute
        pass(fast, T + 3 * W, group("g", true, 1L, true, false));
        assertTrue(fast.needsFast(T + 3 * W));
        // members found: no trouble at once
        pass(fast, T + 3 * W + 1_000L, group("g", true, 4L, true, false));
        assertFalse(fast.needsFast(T + 3 * W + 1_000L));
        // alone again: a minute again
        pass(fast, T + 4 * W, group("g", true, 1L, true, false));
        assertTrue(fast.needsFast(T + 4 * W));
        pass(fast, T + 4 * W + 1_000L, group("g", true, 4L, true, false));
        // the mesh breaks: a minute again
        pass(fast, T + 5 * W, group("g", true, 4L, true, true));
        assertTrue(fast.needsFast(T + 5 * W));
        assertFalse(fast.needsFast(T + 6 * W));
    }

    @Test
    public void the_privacy_of_a_group_is_part_of_its_state()
    {
        final FastGroupIterate fast = new FastGroupIterate();
        pass(fast, T, group("g", false, 3L, false, false));
        pass(fast, T + 2 * W, group("g", false, 3L, true, false));
        assertTrue(fast.needsFast(T + 2 * W));
    }

    @Test
    public void any_group_in_its_minute_is_enough_and_the_latest_minute_counts()
    {
        final FastGroupIterate fast = new FastGroupIterate();
        pass(fast, T, group("a", false, 1L, true, false), group("b", true, 9L, true, false));
        pass(fast, T + W / 2, group("a", false, 1L, true, false), group("b", true, 9L, true, true));
        assertTrue(fast.needsFast(T + W));
        assertTrue(fast.needsFast(T + W + W / 2 - 1L));
        // in either order of the pass
        pass(fast, T + W - 1L, group("b", true, 9L, true, true), group("a", false, 1L, true, false));
        assertTrue(fast.needsFast(T + W + W / 2 - 1L));
        pass(fast, T + W + W / 2, group("a", false, 1L, true, false), group("b", true, 9L, true, true));
        assertFalse(fast.needsFast(T + W + W / 2));
    }

    @Test
    public void a_group_gone_from_the_pass_is_forgotten_and_comes_back_with_a_new_minute()
    {
        final FastGroupIterate fast = new FastGroupIterate();
        pass(fast, T, group("g", false, 1L, true, false));
        pass(fast, T + 1_000L);
        assertFalse("no groups: nothing to iterate fast for", fast.needsFast(T + 1_000L));
        pass(fast, T + 2 * W, group("g", false, 1L, true, false));
        assertTrue(fast.needsFast(T + 2 * W));
    }
}
