package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, PWR-02): an open group with nothing happening costs a few calls a tick, not a read of every
 * member. The conversation's header ticked every 5 s (2 s while joining) and the group dossier polled every 3 s, and
 * each tick read the whole group: at 1000 members, 290 online, about 17 600 calls into toxcore and 50 000 queries a
 * minute with the chat open, 47 000 and 133 000 with the dossier too. A tick now looks first (AirGroupPanel.Look) and
 * reads whole only when the look changed, once every 30 s, or when asked. Counted with the toxcore and the database of
 * GroupPresenceCostTest.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupPresenceCostTest.Tox.class})
public class GroupHeaderTickCostTest
{
    /** Calls into toxcore a tick that sees no change may make: the group's number and five states. */
    private static final long JNI_PER_LOOK = 8L;
    private static final long START_MS = 1_764_700_000_000L;

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        GroupPresenceCostTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void an_idle_minute_of_a_group_of_128_reads_it_whole_twice_at_most()
    {
        idleMinute(128, 37);
    }

    @Test
    public void an_idle_minute_of_a_group_of_1000_reads_it_whole_twice_at_most()
    {
        idleMinute(1000, 290);
    }

    @Test
    public void a_tick_reads_whole_when_a_member_comes_when_asked_and_every_thirty_seconds()
    {
        final GroupPresenceCostTest.CountingOrma db = new GroupPresenceCostTest.CountingOrma();
        final String group = GroupPresenceCostTest.syntheticGroup(db, 128, 37);
        final AirGroupPanel.Look look = new AirGroupPanel.Look();
        assertNotNull("the first tick reads whole", AirGroupPanel.readIfChanged(look, group, false, START_MS));
        assertNull(AirGroupPanel.readIfChanged(look, group, false, START_MS + 5_000L));
        // Asked for: a member came or went, a change of ours, the screen back in front.
        assertNotNull(AirGroupPanel.readIfChanged(look, group, true, START_MS + 6_000L));
        assertNull(AirGroupPanel.readIfChanged(look, group, false, START_MS + 11_000L));
        // A member toxcore lists now: the count changed.
        GroupPresenceCostTest.Tox.member(38, GroupPresenceCostTest.key(38), "Member 38");
        assertNotNull(AirGroupPanel.readIfChanged(look, group, false, START_MS + 16_000L));
        assertNull(AirGroupPanel.readIfChanged(look, group, false, START_MS + 21_000L));
        // The words that age: whole again once 30 s passed since the last whole read.
        assertNull(AirGroupPanel.readIfChanged(look, group, false, START_MS + 16_000L + AirGroupPanel.Look.WHOLE_EVERY_MS - 1L));
        assertNotNull(AirGroupPanel.readIfChanged(look, group, false, START_MS + 16_000L + AirGroupPanel.Look.WHOLE_EVERY_MS));
        // A clock set back is no reason to stay still.
        assertNotNull(AirGroupPanel.readIfChanged(look, group, false, START_MS));
        // Another group on the same screen is read whole.
        final String other = GroupPresenceCostTest.syntheticGroup(db, 12, 3);
        assertNotNull(AirGroupPanel.readIfChanged(look, other, false, START_MS + 1_000L));
    }

    /**
     * A minute of the conversation's header ticking every 5 s and of the dossier polling every 3 s, each with a Look
     * of its own, after the whole read the screen opened with.
     */
    private static void idleMinute(final int members, final int online)
    {
        final GroupPresenceCostTest.CountingOrma db = new GroupPresenceCostTest.CountingOrma();
        final String group = GroupPresenceCostTest.syntheticGroup(db, members, online);
        final AirGroupPanel.Look header = new AirGroupPanel.Look();
        final AirGroupPanel.Look dossier = new AirGroupPanel.Look();
        assertNotNull(AirGroupPanel.readIfChanged(header, group, true, START_MS));
        assertNotNull(AirGroupPanel.readIfChanged(dossier, group, true, START_MS));

        final int[] whole = new int[2];
        final long[] chat = GroupPresenceCostTest.cost(() -> {
            for (int tick = 1; tick <= 12; tick++)
            {
                if (AirGroupPanel.readIfChanged(header, group, false, START_MS + tick * 5_000L) != null)
                {
                    whole[0]++;
                }
            }
        }, db, 1);
        final long[] both = GroupPresenceCostTest.cost(() -> {
            for (int poll = 1; poll <= 20; poll++)
            {
                if (AirGroupPanel.readIfChanged(dossier, group, false, START_MS + poll * 3_000L) != null)
                {
                    whole[1]++;
                }
            }
        }, db, 1);
        System.out.println(String.format(Locale.ROOT,
                                         "T19A android members=%d step=idle minute, chat open (12 ticks) jni=%d db=%d "
                                         + "whole=%d AFTER", members, chat[1], chat[2], whole[0]));
        System.out.println(String.format(Locale.ROOT,
                                         "T19A android members=%d step=idle minute, dossier open (+20 polls) jni=%d "
                                         + "db=%d whole=%d AFTER", members, chat[1] + both[1], chat[2] + both[2],
                                         whole[0] + whole[1]));

        // A whole read each at 30 s and at 60 s, the rest looks.
        assertEquals(2, whole[0]);
        assertEquals(2, whole[1]);
        final long[] read = GroupPresenceCostTest.cost(() -> AirGroupPanel.read(group), db, 1);
        assertTrue("chat jni " + chat[1], chat[1] <= 12 * JNI_PER_LOOK + 2 * read[1]);
        assertTrue("chat db " + chat[2], chat[2] <= 2 * read[2]);
        assertTrue("dossier jni " + both[1], both[1] <= 20 * JNI_PER_LOOK + 2 * read[1]);
        assertTrue("dossier db " + both[2], both[2] <= 2 * read[2]);
    }
}
