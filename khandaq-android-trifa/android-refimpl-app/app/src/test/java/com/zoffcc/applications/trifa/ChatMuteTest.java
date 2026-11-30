package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds v2, 30.11): muted_until (docs/SOUNDS.md, rule 11) on the pure functions that read and set it, the
 * decision of SoundPolicy with it, and the marks Khandaq Community keeps of it.
 */
public class ChatMuteTest
{
    private static final long NOW = 1_800_000_000L;

    @Test
    public void zero_is_not_muted_at_any_time()
    {
        assertFalse(ChatMute.isMuted(0L, NOW));
        assertFalse(ChatMute.isMuted(0L, 0L));
        assertFalse(ChatMute.isForever(0L));
    }

    @Test
    public void a_time_mutes_until_it_comes_and_from_then_on_the_chat_is_heard_again()
    {
        final long until = NOW + 3600L;
        assertTrue(ChatMute.isMuted(until, NOW));
        assertTrue(ChatMute.isMuted(until, until - 1L));
        assertFalse(ChatMute.isMuted(until, until));
        assertFalse(ChatMute.isMuted(until, until + 1L));
        assertFalse(ChatMute.isForever(until));
    }

    @Test
    public void forever_and_above_mute_at_any_time()
    {
        assertEquals(2147483647L, ChatMute.FOREVER);
        for (final long until : new long[]{ChatMute.FOREVER, ChatMute.FOREVER + 1L, Long.MAX_VALUE})
        {
            assertTrue(ChatMute.isForever(until));
            assertTrue(ChatMute.isMuted(until, NOW));
            assertTrue(ChatMute.isMuted(until, ChatMute.FOREVER + 10L));
            assertTrue(ChatMute.isMuted(until, 0L));
        }
        assertFalse(ChatMute.isForever(ChatMute.FOREVER - 1L));
    }

    @Test
    public void the_fixed_times_are_now_plus_their_seconds()
    {
        assertArrayEquals(new long[]{3600L, 28800L, 43200L, 86400L, 259200L}, ChatMute.FOR_SECONDS);
        assertEquals(NOW + 3600L, ChatMute.forTime(3600L, NOW));
        assertEquals(NOW + 28800L, ChatMute.forTime(28800L, NOW));
        assertEquals(NOW + 43200L, ChatMute.forTime(43200L, NOW));
        assertEquals(NOW + 86400L, ChatMute.forTime(86400L, NOW));
        assertEquals(NOW + 259200L, ChatMute.forTime(259200L, NOW));
        assertEquals(ChatMute.FOR_SECONDS.length, ChatMuteMenu.FOR_WORDS.length);
    }

    @Test
    public void a_picked_time_not_later_than_now_is_refused_and_one_more_than_a_year_ahead_is_forever()
    {
        assertEquals(ChatMute.REFUSED, ChatMute.picked(NOW, NOW));
        assertEquals(ChatMute.REFUSED, ChatMute.picked(NOW - 60L, NOW));
        assertEquals(NOW + 1L, ChatMute.picked(NOW + 1L, NOW));
        assertEquals(NOW + 365L * 86400L, ChatMute.picked(NOW + 365L * 86400L, NOW));
        assertEquals(ChatMute.FOREVER, ChatMute.picked(NOW + 365L * 86400L + 1L, NOW));
    }

    @Test
    public void a_mention_breaks_a_mute_for_a_time_and_for_good_but_not_in_community()
    {
        for (final long until : new long[]{NOW + 60L, ChatMute.FOREVER})
        {
            assertTrue(ChatMute.holdsBack(until, NOW, false, false));
            assertFalse(ChatMute.holdsBack(until, NOW, true, false));
            assertTrue(ChatMute.holdsBack(until, NOW, true, true));
            assertTrue(ChatMute.holdsBack(until, NOW, false, true));
        }
        assertFalse(ChatMute.holdsBack(0L, NOW, false, true));
        assertFalse(ChatMute.holdsBack(NOW, NOW, false, false));
    }

    @Test
    public void screens_look_again_at_the_earliest_time_still_ahead()
    {
        assertEquals(NOW + 60L, ChatMute.nextChange(NOW, Arrays.asList(NOW + 3600L, 0L, NOW + 60L, ChatMute.FOREVER,
                                                                      NOW - 5L, NOW, null)));
        assertEquals(0L, ChatMute.nextChange(NOW, Arrays.asList(0L, ChatMute.FOREVER, NOW - 1L, NOW)));
        assertEquals(0L, ChatMute.nextChange(NOW, Collections.<Long>emptyList()));
    }

    // ---- the decision of version 2 ----

    private static SoundPolicy.Decision arrived(final SoundPolicy.Facts facts)
    {
        return SoundPolicy.decision(SoundPolicy.Event.MESSAGE_ARRIVED, facts.nowSec(NOW).nowMs(600_000L));
    }

    @Test
    public void a_chat_muted_now_holds_back_the_notification_its_sound_its_vibration_and_message_in()
    {
        final SoundPolicy.Decision open = arrived(new SoundPolicy.Facts().systemNotification(true));
        assertTrue(open.show);
        assertEquals(SoundPolicy.Sound.NOTIFICATION, open.sound);
        assertTrue(open.vibrates);
        for (final long until : new long[]{NOW + 1L, NOW + 3600L, ChatMute.FOREVER, ChatMute.FOREVER + 7L})
        {
            final SoundPolicy.Decision held = arrived(new SoundPolicy.Facts().systemNotification(true)
                                                                             .mutedUntil(until));
            assertFalse(held.show);
            assertEquals(SoundPolicy.Sound.NONE, held.sound);
            assertNull(held.file);
            assertFalse(held.vibrates);
            assertEquals(SoundPolicy.Sound.NONE, arrived(new SoundPolicy.Facts().chatOnScreen(true)
                                                                               .appInForeground(true)
                                                                               .mutedUntil(until)).sound);
        }
    }

    @Test
    public void when_the_time_comes_the_chat_shows_again_with_nothing_else_changed()
    {
        for (final long until : new long[]{0L, NOW, NOW - 1L})
        {
            final SoundPolicy.Decision shown = arrived(new SoundPolicy.Facts().systemNotification(true)
                                                                              .mutedUntil(until));
            assertTrue(shown.show);
            assertEquals(SoundPolicy.Sound.NOTIFICATION, shown.sound);
            assertTrue(shown.vibrates);
            assertEquals(SoundPolicy.Sound.MESSAGE_IN, arrived(new SoundPolicy.Facts().chatOnScreen(true)
                                                                                     .appInForeground(true)
                                                                                     .mutedUntil(until)).sound);
        }
    }

    @Test
    public void a_mention_of_us_is_told_in_a_muted_group_but_not_in_community()
    {
        final SoundPolicy.Decision mention = arrived(new SoundPolicy.Facts().systemNotification(true)
                                                                            .mutedUntil(ChatMute.FOREVER)
                                                                            .mentionsUs(true));
        assertTrue(mention.show);
        assertEquals(SoundPolicy.Sound.NOTIFICATION, mention.sound);
        final SoundPolicy.Decision community = arrived(new SoundPolicy.Facts().systemNotification(true)
                                                                              .mutedUntil(NOW + 60L)
                                                                              .mentionsUs(true).community(true));
        assertFalse(community.show);
        assertEquals(SoundPolicy.Sound.NONE, community.sound);
    }

    @Test
    public void a_muted_chat_does_not_move_the_burst_clock()
    {
        // KhandaqSounds.arrived moves the clock only for a chat arrival; a muted chat's decision is none.
        for (final long until : new long[]{NOW + 60L, ChatMute.FOREVER})
        {
            final SoundPolicy.Sound held = SoundPolicy.decide(
                    SoundPolicy.Event.MESSAGE_ARRIVED,
                    new SoundPolicy.Facts().systemNotification(true).mutedUntil(until).nowSec(NOW).nowMs(600_000L));
            assertEquals(SoundPolicy.Sound.NONE, held);
            assertFalse(held.isChatArrival());
        }
        assertTrue(SoundPolicy.decide(SoundPolicy.Event.MESSAGE_ARRIVED,
                                      new SoundPolicy.Facts().systemNotification(true).mutedUntil(NOW).nowSec(NOW)
                                                             .nowMs(600_000L)).isChatArrival());
    }

    // ---- Khandaq Community's marks ----

    @Test
    public void community_keeps_forever_as_the_mark_every_version_reads_and_a_time_as_its_number()
    {
        assertEquals("true", CommunityAutoJoin.markOfMutedUntil(ChatMute.FOREVER));
        assertEquals("true", CommunityAutoJoin.markOfMutedUntil(ChatMute.FOREVER + 3L));
        assertEquals(Long.toString(NOW + 60L), CommunityAutoJoin.markOfMutedUntil(NOW + 60L));
        assertNull(CommunityAutoJoin.markOfMutedUntil(0L));
        assertNull(CommunityAutoJoin.markOfMutedUntil(-5L));
        assertEquals(ChatMute.FOREVER, CommunityAutoJoin.keptMutedUntilOf("true"));
        assertEquals(NOW + 60L, CommunityAutoJoin.keptMutedUntilOf(Long.toString(NOW + 60L)));
        assertEquals(0L, CommunityAutoJoin.keptMutedUntilOf(null));
        assertEquals(0L, CommunityAutoJoin.keptMutedUntilOf("yes"));
        assertEquals(0L, CommunityAutoJoin.keptMutedUntilOf("-3"));
    }
}
