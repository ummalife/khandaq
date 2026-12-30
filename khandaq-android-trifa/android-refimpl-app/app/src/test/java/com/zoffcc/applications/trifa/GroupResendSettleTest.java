package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (UX-1, NET-01): when what waits for a group may go as far as our own node goes. Not while it is not online;
 * once it is back, when the count of the group's confirmed peers has not grown for 3 seconds, and 15 seconds after it
 * came back at the most. The cases of iOS (OwnNodeSendTests) and of the desktop (Air::NodeReturn).
 */
public class GroupResendSettleTest
{
    private static final String GROUP = "7c7c";
    private static final long BACK = 1_000_000L;

    @Test
    public void nothing_goes_while_our_node_is_not_online_and_a_start_online_settles_nothing()
    {
        final GroupResendSettle settle = new GroupResendSettle();
        // Seen online first (a start of the app with our node online): nothing to wait for.
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 3, BACK));
        assertEquals(GroupResendSettle.NODE_NOT_ONLINE, settle.waitMs(GROUP, false, 3, BACK + 1));
        assertEquals(GroupResendSettle.NODE_NOT_ONLINE, settle.waitMs(GROUP, false, -1, BACK + 2));

        final GroupResendSettle fresh = new GroupResendSettle();
        assertEquals(GroupResendSettle.NODE_NOT_ONLINE, fresh.waitMs(GROUP, false, 3, BACK));
    }

    @Test
    public void once_back_the_queue_goes_when_the_count_has_not_grown_for_three_seconds()
    {
        final GroupResendSettle settle = backAt(BACK);
        // The first look counts as growth: a look about three times in the quiet time.
        assertEquals(1_000L, settle.waitMs(GROUP, true, 2, BACK + 100));
        // While a look is set, no other.
        assertEquals(GroupResendSettle.LOOK_SET, settle.waitMs(GROUP, true, 2, BACK + 200));
        settle.looked(GROUP);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 2, BACK + 1_100));
        settle.looked(GROUP);
        // A member more: the quiet time starts again.
        assertEquals(1_000L, settle.waitMs(GROUP, true, 3, BACK + 2_100));
        settle.looked(GROUP);
        // A member gone and back is no growth.
        assertEquals(1_000L, settle.waitMs(GROUP, true, 2, BACK + 3_100));
        settle.looked(GROUP);
        // The last look comes as the quiet time ends.
        assertEquals(100L, settle.waitMs(GROUP, true, 3, BACK + 5_000));
        settle.looked(GROUP);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 3, BACK + 5_100));
        // Gone once, it goes until our node comes back the next time, whoever comes after.
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 9, BACK + 5_200));
    }

    @Test
    public void a_group_first_looked_at_late_still_waits_the_quiet_time_from_then()
    {
        // Its peers confirm from when our node came back; how many there were at the first look is not known before.
        final GroupResendSettle settle = backAt(BACK);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 4, BACK + 5_000));
        settle.looked(GROUP);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 4, BACK + 7_000));
        settle.looked(GROUP);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 4, BACK + 8_000));
    }

    @Test
    public void fifteen_seconds_after_our_node_came_back_the_queue_goes_whoever_still_confirms()
    {
        final GroupResendSettle settle = backAt(BACK);
        long peers = 2;
        for (long at = BACK + 100; at < BACK + GroupResendSettle.LIMIT_MS; at += 1_000L)
        {
            final long wait = settle.waitMs(GROUP, true, peers++, at);
            assertEquals("at " + (at - BACK), Math.min(1_000L, BACK + GroupResendSettle.LIMIT_MS - at), wait);
            settle.looked(GROUP);
        }
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, peers + 1, BACK + GroupResendSettle.LIMIT_MS));
    }

    @Test
    public void every_return_of_our_node_waits_again_and_each_group_waits_for_its_own_peers()
    {
        final GroupResendSettle settle = backAt(BACK);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 4, BACK));
        assertEquals(1_000L, settle.waitMs("other", true, 2, BACK + 2_000));
        settle.looked(GROUP);
        settle.looked("other");
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 4, BACK + 3_000));
        assertEquals(1_000L, settle.waitMs("other", true, 2, BACK + 3_000));
        settle.looked("other");

        // Our node goes and comes back: both wait again from the first look.
        settle.observe(false, BACK + 20_000);
        settle.observe(true, BACK + 30_000);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 4, BACK + 30_000));
        settle.looked(GROUP);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 4, BACK + 33_000));

        // The same state again changes nothing: our node online twice is no return.
        settle.observe(true, BACK + 40_000);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 4, BACK + 40_000));
    }

    @Test
    public void a_group_toxcore_does_not_have_goes_as_far_as_our_node_goes()
    {
        final GroupResendSettle settle = backAt(BACK);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, -1, BACK + 100));
        assertEquals(GroupResendSettle.GOES, settle.waitMs(null, true, 3, BACK + 100));
        // The shortest look, for a quiet time a test makes short.
        final GroupResendSettle quick = new GroupResendSettle(90L, 15_000L);
        quick.observe(false, 0L);
        quick.observe(true, 1L);
        assertEquals(GroupResendSettle.LOOK_MIN_MS, quick.waitMs(GROUP, true, 3, 1L));
    }

    @Test
    public void a_group_of_us_alone_when_our_node_came_back_waits_from_its_first_member_on()
    {
        // Every member gone from toxcore's count while our node was away (the stand of 30 December: Tox blocked for
        // 3 minutes): the count of us alone is no count. Its looks are those of the flush and of the tick; a text
        // cannot go to nobody (the alone rule holds it until a member joins).
        final GroupResendSettle settle = backAt(BACK);
        settle.waitMs(GROUP, true, 1, BACK + 100);
        settle.looked(GROUP);
        settle.waitMs(GROUP, true, 1, BACK + 3_500);
        settle.looked(GROUP);
        // The first member back is growth: the others come back within the quiet time and each puts it off, so the
        // queue goes to all of them, not to the first alone.
        assertEquals(1_000L, settle.waitMs(GROUP, true, 2, BACK + 4_500));
        settle.looked(GROUP);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 4, BACK + 4_700));
        settle.looked(GROUP);
        assertEquals(100L, settle.waitMs(GROUP, true, 4, BACK + 7_600));
        settle.looked(GROUP);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 4, BACK + 7_700));
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 9, BACK + 7_800));
    }

    @Test
    public void the_fifteen_seconds_of_a_group_of_us_alone_run_from_its_first_member()
    {
        // Ours alone at the first look; the members come back 20 seconds after our node, one a second.
        final GroupResendSettle settle = backAt(BACK);
        settle.waitMs(GROUP, true, 1, BACK + 100);
        settle.looked(GROUP);
        final long first = BACK + 20_000L;
        long peers = 2;
        for (long at = first; at < first + GroupResendSettle.LIMIT_MS; at += 1_000L)
        {
            final long wait = settle.waitMs(GROUP, true, peers++, at);
            assertEquals("at " + (at - BACK), Math.min(1_000L, first + GroupResendSettle.LIMIT_MS - at), wait);
            settle.looked(GROUP);
        }
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, peers + 1, first + GroupResendSettle.LIMIT_MS));
    }

    @Test
    public void a_count_of_us_alone_keeps_nothing_and_a_member_gone_again_puts_nothing_off()
    {
        final GroupResendSettle settle = backAt(BACK);
        // Ours alone: as far as our node goes the queue may go, and no look is set; the alone rule holds it, and the
        // member who joins flushes it.
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 1, BACK + 100));
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 1, BACK + 200));
        assertEquals(1_000L, settle.waitMs(GROUP, true, 2, BACK + 1_000));
        settle.looked(GROUP);
        // That member gone again and back: no growth, and the quiet time runs on from the first count with it.
        assertEquals(1_000L, settle.waitMs(GROUP, true, 1, BACK + 2_000));
        settle.looked(GROUP);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 2, BACK + 3_000));
        settle.looked(GROUP);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 2, BACK + 4_000));
    }

    @Test
    public void a_group_seen_alone_before_our_node_went_again_waits_from_its_next_return()
    {
        // Ours alone, then our node away and back again before any member came: that return begins the group's wait
        // as any group's, its 15 seconds too.
        final GroupResendSettle settle = backAt(BACK);
        settle.waitMs(GROUP, true, 1, BACK + 100);
        settle.looked(GROUP);
        settle.observe(false, BACK + 1_000);
        settle.observe(true, BACK + 2_000);
        assertEquals(1_000L, settle.waitMs(GROUP, true, 3, BACK + 15_000));
        settle.looked(GROUP);
        assertEquals(GroupResendSettle.GOES, settle.waitMs(GROUP, true, 3, BACK + 17_000));
    }

    /** Our node seen offline, then back at {@code at}. */
    private static GroupResendSettle backAt(final long at)
    {
        final GroupResendSettle settle = new GroupResendSettle();
        settle.observe(false, at - 5_000L);
        settle.observe(true, at);
        return settle;
    }
}
