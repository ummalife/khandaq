package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, 12.8 and 12.15): the place of a group a conversation shows. A group
 * without topics is the group as before, whatever its intent says; one with topics is its feed, General or a topic,
 * and a value this version does not read opens the feed, which leaves nothing out. Each place shows its own rows, and
 * keys what it keeps: General by the group's keys of before, a topic by its own, the feed by every topic.
 */
public class ForumTopicPlaceTest
{
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";

    private static GroupMessage row(final String topic)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.forum_topic = topic;
        return m;
    }

    @Test
    public void a_group_without_topics_is_the_group_as_before_whatever_the_intent_says()
    {
        for (final String value : new String[]{null, "", ForumTopicPlace.FEED_VALUE, ForumTopicRules.GENERAL, LESSONS})
        {
            assertSame(String.valueOf(value), ForumTopicPlace.GROUP, ForumTopicPlace.of(value, false));
        }
        assertNull(ForumTopicPlace.GROUP.extra());
    }

    @Test
    public void a_group_with_topics_opens_its_feed_general_or_a_topic_and_its_feed_for_a_value_it_does_not_read()
    {
        assertSame(ForumTopicPlace.FEED, ForumTopicPlace.of(null, true));
        assertSame(ForumTopicPlace.FEED, ForumTopicPlace.of(ForumTopicPlace.FEED_VALUE, true));
        assertSame(ForumTopicPlace.GENERAL, ForumTopicPlace.of(ForumTopicRules.GENERAL, true));
        final ForumTopicPlace lessons = ForumTopicPlace.of(LESSONS, true);
        assertEquals(ForumTopicPlace.Kind.TOPIC, lessons.kind);
        assertEquals(LESSONS, lessons.topic);
        // No topic's id: capitals, the zero id, too short; and a word of a later version.
        for (final String value : new String[]{"", "91AFA260D5159ACD", "0000000000000000", "91afa260d5159ac", "pinned"})
        {
            assertSame(value, ForumTopicPlace.FEED, ForumTopicPlace.of(value, true));
        }
    }

    @Test
    public void each_place_opens_again_from_the_value_it_gives()
    {
        for (final ForumTopicPlace place : new ForumTopicPlace[]{ForumTopicPlace.FEED, ForumTopicPlace.GENERAL,
                                                                  ForumTopicPlace.ofTopic(LESSONS)})
        {
            assertEquals(place.toString(), place, ForumTopicPlace.of(place.extra(), true));
        }
        assertEquals(ForumTopicPlace.ofTopic(LESSONS), ForumTopicPlace.ofTopic(LESSONS));
        assertEquals(ForumTopicPlace.ofTopic(LESSONS).hashCode(), ForumTopicPlace.ofTopic(LESSONS).hashCode());
        assertNotEquals(ForumTopicPlace.ofTopic(LESSONS), ForumTopicPlace.ofTopic(QUESTIONS));
        assertNotEquals(ForumTopicPlace.GENERAL, ForumTopicPlace.FEED);
        assertNotEquals(ForumTopicPlace.GROUP, ForumTopicPlace.FEED);
        // A value that is no topic's id names General where a topic is asked for (a message of General found).
        assertSame(ForumTopicPlace.GENERAL, ForumTopicPlace.ofTopic(null));
        assertSame(ForumTopicPlace.GENERAL, ForumTopicPlace.ofTopic("general"));
    }

    @Test
    public void each_place_shows_its_own_rows_in_their_order_and_the_group_and_its_feed_every_one()
    {
        final List<GroupMessage> rows = new ArrayList<>(Arrays.asList(row(null), row(LESSONS), row(QUESTIONS),
                                                                      row(null), row(LESSONS)));
        assertSame(rows, ForumTopicPlace.GROUP.shownOf(rows));
        assertSame(rows, ForumTopicPlace.FEED.shownOf(rows));
        assertEquals(Arrays.asList(rows.get(0), rows.get(3)), ForumTopicPlace.GENERAL.shownOf(rows));
        assertEquals(Arrays.asList(rows.get(1), rows.get(4)), ForumTopicPlace.ofTopic(LESSONS).shownOf(rows));
        assertEquals(Arrays.asList(rows.get(2)), ForumTopicPlace.ofTopic(QUESTIONS).shownOf(rows));
        assertNull(ForumTopicPlace.GENERAL.shownOf(null));
        rows.add(1, null);
        assertEquals(2, ForumTopicPlace.GENERAL.shownOf(rows).size());
        for (final String topic : new String[]{null, LESSONS, QUESTIONS})
        {
            assertTrue(ForumTopicPlace.GROUP.shows(topic));
            assertTrue(ForumTopicPlace.FEED.shows(topic));
        }
        assertTrue(ForumTopicPlace.GENERAL.shows(null));
        assertFalse(ForumTopicPlace.GENERAL.shows(LESSONS));
        assertTrue(ForumTopicPlace.ofTopic(LESSONS).shows(LESSONS));
        assertFalse(ForumTopicPlace.ofTopic(LESSONS).shows(null));
        assertFalse(ForumTopicPlace.ofTopic(LESSONS).shows(QUESTIONS));
        assertTrue(ForumTopicPlace.GROUP.showsEveryRow());
        assertTrue(ForumTopicPlace.FEED.showsEveryRow());
        assertFalse(ForumTopicPlace.GENERAL.showsEveryRow());
        assertFalse(ForumTopicPlace.ofTopic(LESSONS).showsEveryRow());
    }

    @Test
    public void general_keeps_the_keys_of_the_group_a_topic_its_own_and_the_feed_writes_as_general()
    {
        assertEquals(GROUP, ForumTopicPlace.GROUP.chatId(GROUP));
        assertEquals(GROUP, ForumTopicPlace.GROUP.viewId(GROUP));
        assertEquals(GROUP, ForumTopicPlace.GENERAL.chatId(GROUP));
        assertEquals(GROUP, ForumTopicPlace.GENERAL.viewId(GROUP));
        assertEquals(GROUP + "#" + LESSONS, ForumTopicPlace.ofTopic(LESSONS).chatId(GROUP));
        assertEquals(GROUP + "#" + LESSONS, ForumTopicPlace.ofTopic(LESSONS).viewId(GROUP));
        // The feed writes and pins as General, and is left at and marked as every topic together.
        assertEquals(GROUP, ForumTopicPlace.FEED.chatId(GROUP));
        assertEquals(GROUP + "#*", ForumTopicPlace.FEED.viewId(GROUP));
        // A row's place: its topic's, or the group's for General (its pins).
        assertEquals(GROUP + "#" + LESSONS, ForumTopicPlace.chatIdOfRow(row(LESSONS)));
        assertEquals(GROUP, ForumTopicPlace.chatIdOfRow(row(null)));
        assertEquals(GROUP, ForumTopicPlace.chatIdOfRow(row("NOT A TOPIC")));
    }

    @Test
    public void the_feed_alone_draws_the_titles_of_the_topics()
    {
        assertTrue(ForumTopicPlace.FEED.titles());
        assertFalse(ForumTopicPlace.GROUP.titles());
        assertFalse(ForumTopicPlace.GENERAL.titles());
        assertFalse(ForumTopicPlace.ofTopic(LESSONS).titles());
    }

    /**
     * A topic takes nothing written in it before this version writes its block (stage 3b): what was written in it went
     * to General. Every other place takes it as before, the feed as General; a value that is no topic's id is General.
     */
    @Test
    public void every_place_but_a_topic_takes_what_is_written_in_it()
    {
        assertTrue(ForumTopicPlace.GROUP.writes());
        assertTrue(ForumTopicPlace.FEED.writes());
        assertTrue(ForumTopicPlace.GENERAL.writes());
        assertFalse(ForumTopicPlace.ofTopic(LESSONS).writes());
        assertFalse(ForumTopicPlace.of(QUESTIONS, true).writes());
        assertTrue(ForumTopicPlace.of(QUESTIONS, false).writes());
        assertTrue(ForumTopicPlace.ofTopic(ForumTopicRules.NONE).writes());
        assertTrue(ForumTopicPlace.ofTopic(null).writes());
    }
}
