package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 4): the block a text of a topic opens with is no part of the
 * words a caption or the line of a forwarded file stands for (ForwardLineUi.captionWords and wordsOf), which a reply
 * names a picture by (GroupMessagelistAdapter.replyRow, ReplyTargetMatcher). Before, the line of a forwarded picture in
 * a topic kept the block and the header of its forward in its words, and a caption in a topic its block.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class ForwardLineUiTopicTest
{
    private static final String TOPIC = "a1b2c3d4e5f60718";
    private static final String MARK = "↪ ";

    @Test
    public void a_caption_in_a_topic_stands_for_its_words_without_the_block()
    {
        final String caption = ForumTopicRules.writeBlock(TOPIC, "Our trip");
        assertEquals("Our trip", ForwardLineUi.captionWords(caption));
        assertEquals("Our trip", ForwardLineUi.wordsOf(caption));
    }

    @Test
    public void the_line_of_a_forwarded_file_in_a_topic_stands_for_its_words_without_its_header()
    {
        final String header = MARK + NameRules.isolate("Bilal");
        assertEquals("Our trip", ForwardLineUi.captionWords(ForumTopicRules.writeBlock(TOPIC, header + "\nOur trip")));
        // A line with no words names nothing.
        assertEquals("", ForwardLineUi.captionWords(ForumTopicRules.writeBlock(TOPIC, header)));
        assertNull(ForwardLineUi.wordsOf(ForumTopicRules.writeBlock(TOPIC, header)));
    }

    @Test
    public void a_caption_and_a_line_with_no_block_read_as_before()
    {
        final String header = MARK + NameRules.isolate("Bilal");
        assertEquals("Our trip", ForwardLineUi.captionWords("Our trip"));
        assertEquals("Our trip", ForwardLineUi.captionWords(header + "\nOur trip"));
        assertEquals("", ForwardLineUi.captionWords(header));
        assertNull(ForwardLineUi.wordsOf(header));
        assertNull(ForwardLineUi.captionWords(null));
        assertNull(ForwardLineUi.wordsOf(null));
        // What only looks like a block is read whole (rule 4): an id of 0s, or one of 15 digits.
        final String zero = "[KQ|t|0000000000000000]\nOur trip";
        assertEquals(zero, ForwardLineUi.captionWords(zero));
        final String shorter = "[KQ|t|a1b2c3d4e5f6071]\nOur trip";
        assertEquals(shorter, ForwardLineUi.captionWords(shorter));
    }
}
