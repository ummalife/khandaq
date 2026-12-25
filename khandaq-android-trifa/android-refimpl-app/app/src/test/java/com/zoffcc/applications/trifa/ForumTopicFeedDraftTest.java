package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): the field of the feed keeps its text and the reply
 * over it in the draft of exactly one place, for each opening of the feed: General's, the feed's own, or, for a reply
 * to a message of a topic T, T's while the draft of T is empty or holds the text this field saved there last; else
 * General's, the reply with it. A save into another place moves the text whole. What was typed in T stays.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicFeedDraftTest
{
    private static final String GROUP = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a10016";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String RULES = "0123456789abcdef";
    private static final String GENERAL = GROUP;
    private static final String OF_LESSONS = GROUP + ForumTopicPlace.SEPARATOR + LESSONS;
    private static final String OF_RULES = GROUP + ForumTopicPlace.SEPARATOR + RULES;

    private OrmaDatabase before;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        TrifaToxService.orma = new InMemoryOrma();
    }

    @After
    public void close() throws Exception
    {
        final CountDownLatch done = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(done::countDown);
        assertTrue(done.await(20, TimeUnit.SECONDS));
        TrifaToxService.orma = before;
    }

    /**
     * Rule 57: a reply on the feed to a message of a topic is kept by the topic, the reply with it; more typed goes on
     * into it; another address moves the text whole, the draft that held it cleared.
     */
    @Test
    public void a_reply_on_the_feed_to_a_message_of_a_topic_is_kept_by_the_topic_and_moves_whole()
    {
        ChatDraftHelper.save_group_draft(GENERAL, "See you");
        final ForumTopicFeedDraft feed = new ForumTopicFeedDraft(GROUP, "See you");
        feed.save("See you at", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "See you at", LESSONS);
        assertDraft(GENERAL, null, null);
        feed.save("See you at five", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "See you at five", LESSONS);
        // A reply to a message of another topic.
        feed.save("See you at five", reply(9L, RULES));
        assertDraft(OF_RULES, "See you at five", RULES);
        assertDraft(OF_LESSONS, null, null);
        // The reply cancelled.
        feed.save("See you at five", null);
        assertDraft(GENERAL, "See you at five", null);
        assertDraft(OF_RULES, null, null);
        // A reply to a message of General, and a quote of words alone, are General's.
        feed.save("Yes", reply(8L, null));
        assertDraft(GENERAL, "Yes", "");
        feed.save("Yes", reply(0L, LESSONS));
        assertEquals("Yes", ChatDraftHelper.load_group_draft(GENERAL));
        assertNull(ChatDraftHelper.load_group_draft(OF_LESSONS));
        assertEquals(GENERAL, feed.into(null));
        assertFalse(ForumTopicFeedDraft.answersTopic(null));
        assertFalse(ForumTopicFeedDraft.answersTopic(reply(8L, null)));
        assertFalse(ForumTopicFeedDraft.answersTopic(reply(0L, LESSONS)));
        assertTrue(ForumTopicFeedDraft.answersTopic(reply(7L, LESSONS)));
    }

    /**
     * Rule 58: a draft of T with a text of its own stays; the feed keeps its reply to T in General's draft, the reply
     * with it, whose send still goes to T by its block, on the feed and on General's own screen (rule 59).
     */
    @Test
    public void what_was_typed_in_a_topic_stays_and_the_feed_keeps_its_reply_in_generals_draft()
    {
        ChatDraftHelper.save_group_draft(OF_LESSONS, "Mine");
        final ForumTopicFeedDraft feed = new ForumTopicFeedDraft(GROUP, null);
        feed.save("Yours", reply(7L, LESSONS));
        assertDraft(GENERAL, "Yours", LESSONS);
        assertEquals("Mine", ChatDraftHelper.load_group_draft(OF_LESSONS));
        final MessageReplyHelper.ReplyMeta kept = ChatDraftHelper.load_group_reply(GENERAL);
        assertEquals(LESSONS, ForumTopicPlace.FEED.sendsInto(kept));
        assertEquals(LESSONS, ForumTopicPlace.GENERAL.sendsInto(kept));
        // The text of T sent from T's screen: the field writes into T's draft again, and the text moves whole.
        ChatDraftHelper.clear_group_draft(OF_LESSONS);
        feed.save("Yours", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "Yours", LESSONS);
        assertDraft(GENERAL, null, null);
    }

    /** Rule 58: a new opening of the feed starts from General's draft; a draft of T saved by the feed is T's own. */
    @Test
    public void a_draft_of_a_topic_the_feed_saved_in_an_opening_before_is_the_topics_own()
    {
        new ForumTopicFeedDraft(GROUP, null).save("First", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "First", LESSONS);
        final ForumTopicFeedDraft again = new ForumTopicFeedDraft(GROUP, null);
        assertEquals(GENERAL, again.into(reply(7L, LESSONS)));
        // The same words in the draft of General, which the field holds, are not the field's in the topic.
        assertEquals(GENERAL, new ForumTopicFeedDraft(GROUP, "First").into(reply(7L, LESSONS)));
        again.save("Second", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "First", LESSONS);
        assertDraft(GENERAL, "Second", LESSONS);
        // A draft of General read late comes into the empty field: it holds that one.
        ChatDraftHelper.save_group_draft(GENERAL, "Late");
        ChatDraftHelper.save_group_reply(GENERAL, null);
        final ForumTopicFeedDraft late = new ForumTopicFeedDraft(GROUP, null);
        late.took();
        ChatDraftHelper.clear_group_draft(OF_LESSONS);
        late.save("Late", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "Late", LESSONS);
        assertDraft(GENERAL, null, null);
        // One the field did not take, its own words typed first, is not the field's text: it stays.
        ChatDraftHelper.save_group_draft(GENERAL, "Unread");
        ChatDraftHelper.clear_group_draft(OF_LESSONS);
        new ForumTopicFeedDraft(GROUP, null).save("Typed", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "Typed", LESSONS);
        assertEquals("Unread", ChatDraftHelper.load_group_draft(GENERAL));
    }

    /** Rule 58: a text typed in T over what the feed saved there is T's own since: it stays, and the feed's moves. */
    @Test
    public void a_text_typed_in_the_topic_over_what_the_feed_saved_there_stays()
    {
        final ForumTopicFeedDraft feed = new ForumTopicFeedDraft(GROUP, null);
        feed.save("Ours", reply(7L, LESSONS));
        assertDraft(OF_LESSONS, "Ours", LESSONS);
        ChatDraftHelper.save_group_draft(OF_LESSONS, "Theirs");
        feed.save("Ours again", reply(7L, LESSONS));
        assertEquals("Theirs", ChatDraftHelper.load_group_draft(OF_LESSONS));
        assertDraft(GENERAL, "Ours again", LESSONS);
    }

    /** Rule 57: after a send the draft that held the text is cleared, and General's; a text of T's own stays. */
    @Test
    public void a_send_on_the_feed_empties_the_draft_that_held_its_text_and_generals()
    {
        final ForumTopicFeedDraft feed = new ForumTopicFeedDraft(GROUP, null);
        feed.save("Half of it", reply(7L, LESSONS));
        feed.sent();
        assertDraft(OF_LESSONS, null, null);
        assertDraft(GENERAL, null, null);
        ChatDraftHelper.save_group_draft(OF_LESSONS, "Mine");
        feed.save("Whole", reply(7L, LESSONS));
        assertDraft(GENERAL, "Whole", LESSONS);
        feed.sent();
        assertDraft(GENERAL, null, null);
        assertEquals("Mine", ChatDraftHelper.load_group_draft(OF_LESSONS));
        // The empty field after it saves into General.
        feed.save("", null);
        assertEquals("Mine", ChatDraftHelper.load_group_draft(OF_LESSONS));
    }

    /**
     * Rules 47 and 58: a reply of the feed to a message of T that did not go comes back to T's draft with its reply,
     * or, with a text of T's own there, to General's with its reply, and the text of T stays; any other text of the
     * feed to General's, as before, its reply untouched.
     */
    @Test
    public void a_reply_of_the_feed_that_did_not_go_comes_back_by_rule_58()
    {
        final ForumTopicFeedDraft feed = new ForumTopicFeedDraft(GROUP, null);
        feed.sent();
        assertEquals(OF_LESSONS, feed.refused("Back", reply(7L, LESSONS)));
        assertDraft(OF_LESSONS, "Back", LESSONS);
        ChatDraftHelper.save_group_draft(OF_LESSONS, "Mine");
        assertEquals(GENERAL, feed.refused("Again", reply(7L, LESSONS)));
        assertDraft(GENERAL, "Again", LESSONS);
        assertEquals("Mine", ChatDraftHelper.load_group_draft(OF_LESSONS));
        ChatDraftHelper.clear_group_draft(GENERAL);
        ChatDraftHelper.save_group_reply(GENERAL, reply(8L, null));
        assertEquals(GENERAL, feed.refused("Plain", null));
        assertDraft(GENERAL, "Plain", "");
    }

    /** The text of {@code chat}'s draft and the topic of its reply: "" for a reply to General, null for none. */
    private static void assertDraft(final String chat, final String text, final String topic)
    {
        assertEquals(chat, text, ChatDraftHelper.load_group_draft(chat));
        final MessageReplyHelper.ReplyMeta reply = ChatDraftHelper.load_group_reply(chat);
        if (topic == null)
        {
            assertNull(chat, reply);
        }
        else
        {
            assertEquals(chat, topic, (reply == null) ? null : ((reply.forumTopic == null) ? "" : reply.forumTopic));
        }
    }

    private static MessageReplyHelper.ReplyMeta reply(final long rowId, final String topic)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = rowId;
        meta.forumTopic = topic;
        meta.senderPubkeyTail = "ABCDEF12";
        meta.sortTimestampMs = 1_731_370_000_000L;
        meta.senderName = "Amina";
        meta.previewText = "the time of the meeting";
        return meta;
    }
}
