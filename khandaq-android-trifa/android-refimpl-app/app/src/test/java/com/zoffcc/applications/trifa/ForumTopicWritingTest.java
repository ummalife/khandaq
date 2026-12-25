package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;
import org.json.JSONObject;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.GroupWholeSendTest.repeat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 and rule 53, stage 3b): what a text of ours written for a topic
 * carries. A text from the field goes into the topic of the message its reply answers, else into the topic of the
 * place on screen; General, the feed and a group without topics write no block. The topic is read before the reply is
 * taken into the text, and it gives the room of each part (1348 bytes, docs/LONG-TEXTS.md 7.1), the room that decides
 * whether the mention block goes, and the block that opens every part (GroupWholeSend.sendText). A reply begun keeps
 * the topic of the message it answers. An edit of a text of a topic carries its block again, as 0x41 carries the whole
 * text, and its 24 bytes count against the 1300 of an edit.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicWritingTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String TOPIC = "91afa260d5159acd";
    private static final String OTHER = "0a1b2c3d4e5f6071";
    private static final String BLOCK = "[KQ|t|91afa260d5159acd]\n";

    @Test
    public void a_text_from_the_field_goes_into_the_topic_of_its_reply_else_into_that_of_its_place()
    {
        final String send = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                      "synchronized public void send_message_onclick(View view)"));
        assertInOrder(send, "finalStringtopic=forum_place.sendsInto(ChatReplyPreviewController.peekPending());",
                      "if(!AirGroupModel.headFits(MessageReplyHelper.encode(ChatReplyPreviewController.peekPending(),"
                      + "withMentions),normalized,topic)){withMentions=normalized;}",
                      "msg=ChatReplyPreviewController.composeOutgoingText(withMentions);",
                      "finalList<MessageSplitter.GroupCut>messages=AirGroupModel.textMessages(msg,topic);",
                      "GroupWholeSend.sendText(send_group_id,group_num,wire,messages,t,",
                      "own_group_text_row(send_group_id,self_pubkey,row_role,words,sent_timestamp,message_id_tox),"
                      + "topic);");
    }

    @Test
    public void a_reply_begun_keeps_the_topic_of_the_message_it_answers()
    {
        final String start = bare(body(read(JAVA + "ChatReplyPreviewController.java"),
                                       "static void startReplyToGroupMessage(final Context context, final GroupMessage "
                                       + "message)"));
        assertInOrder(start, "finalMessageReplyHelper.ReplyMetameta=newMessageReplyHelper.ReplyMeta();",
                      "meta.forumTopic=ForumTopicRules.isTopicId(message.forum_topic)?message.forum_topic:null;",
                      "show(context,meta,true);");
    }

    /**
     * Rule 53: a reply goes into the topic of the message it answers, wherever it is written, and one to a message of
     * General into General; a text with no reply, or with a quote of words alone, into the topic of its place, and
     * General, the feed and a group without topics into none.
     */
    @Test
    public void a_text_goes_into_the_topic_of_the_message_its_reply_answers_else_into_that_of_its_place()
    {
        final ForumTopicPlace topic = ForumTopicPlace.ofTopic(TOPIC);
        final ForumTopicPlace other = ForumTopicPlace.ofTopic(OTHER);
        assertNull(ForumTopicPlace.GROUP.sendsInto(null));
        assertNull(ForumTopicPlace.FEED.sendsInto(null));
        assertNull(ForumTopicPlace.GENERAL.sendsInto(null));
        assertEquals(TOPIC, topic.sendsInto(null));
        final MessageReplyHelper.ReplyMeta ofTheTopic = reply(7L, TOPIC);
        for (final ForumTopicPlace place : new ForumTopicPlace[]{ForumTopicPlace.FEED, ForumTopicPlace.GENERAL,
                                                                 topic, other})
        {
            assertEquals(place.kind.name(), TOPIC, place.sendsInto(ofTheTopic));
        }
        final MessageReplyHelper.ReplyMeta ofGeneral = reply(8L, null);
        for (final ForumTopicPlace place : new ForumTopicPlace[]{ForumTopicPlace.GROUP, ForumTopicPlace.FEED,
                                                                 ForumTopicPlace.GENERAL, topic})
        {
            assertNull(place.kind.name(), place.sendsInto(ofGeneral));
        }
        final MessageReplyHelper.ReplyMeta quote = reply(0L, null);
        assertEquals(TOPIC, topic.sendsInto(quote));
        assertNull(ForumTopicPlace.FEED.sendsInto(quote));
    }

    /**
     * 12.2 rule 3, docs/LONG-TEXTS.md 7.1: a part in a topic holds the 1348 bytes left after its block, cut as the
     * reference cuts a message of a topic; General cuts in 1372 as before. The head that decides whether the mention
     * block goes is held to the same room.
     */
    @Test
    public void a_part_in_a_topic_holds_1348_bytes_after_its_block()
    {
        assertEquals(AirGroupModel.COMPOSE_LIMIT_BYTES, AirGroupModel.roomAfter(null));
        assertEquals(AirGroupModel.COMPOSE_LIMIT_BYTES, AirGroupModel.roomAfter(""));
        assertEquals(1348, AirGroupModel.roomAfter(BLOCK));
        final String fits = repeat("a", 1348);
        assertEquals(1, AirGroupModel.textMessages(fits, TOPIC).get(0).parts.size());
        final String over = fits + "b";
        assertEquals(1, AirGroupModel.textMessages(over, null).get(0).parts.size());
        assertEquals(2, AirGroupModel.textMessages(over, TOPIC).get(0).parts.size());

        final String header = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n";
        final String text = header + repeat("\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ", 400);
        final int head = GroupWholeSend.headOf(text);
        assertEquals(header.length(), head);
        assertEquals(cuts(MessageSplitter.groupMessages(text, head, 1348)),
                     cuts(AirGroupModel.textMessages(text, TOPIC)));
        assertEquals(cuts(MessageSplitter.groupMessages(text, head, AirGroupModel.COMPOSE_LIMIT_BYTES)),
                     cuts(AirGroupModel.textMessages(text, null)));
        assertEquals(cuts(AirGroupModel.textMessages(text)), cuts(AirGroupModel.textMessages(text, null)));

        for (final int bytes : new int[]{1347, 1348, 1371})
        {
            final String wire = repeat("h", bytes) + "Yes";
            assertTrue(AirGroupModel.headFits(wire, "Yes"));
            assertTrue(AirGroupModel.headFits(wire, "Yes", null));
            assertEquals("a head of " + bytes + " bytes", bytes < 1348, AirGroupModel.headFits(wire, "Yes", TOPIC));
        }
    }

    /**
     * The draft keeps the topic of its reply (rule 47), and a reply to a message of General keeps none; a draft kept
     * before this version, or one whose value is no topic id, names none. The head of the reply on the wire is as
     * before: the block of each part says the topic.
     */
    @Test
    public void the_draft_keeps_the_topic_of_its_reply() throws Exception
    {
        final MessageReplyHelper.ReplyMeta begun = reply(7L, TOPIC);
        final String kept = ChatDraftHelper.encode_reply(begun);
        assertEquals(TOPIC, new JSONObject(kept).getString("topic"));
        assertEquals(TOPIC, ChatDraftHelper.decode_reply(kept).forumTopic);
        final MessageReplyHelper.ReplyMeta ofGeneral = reply(7L, null);
        final String keptOfGeneral = ChatDraftHelper.encode_reply(ofGeneral);
        assertFalse(keptOfGeneral, new JSONObject(keptOfGeneral).has("topic"));
        assertNull(ChatDraftHelper.decode_reply(keptOfGeneral).forumTopic);
        for (final String value : new String[]{"91AFA260D5159ACD", "0000000000000000", "91afa260d5159ac", "general"})
        {
            final JSONObject before = new JSONObject(kept);
            before.put("topic", value);
            assertNull(value, ChatDraftHelper.decode_reply(before.toString()).forumTopic);
        }
        assertEquals(MessageReplyHelper.encode(ofGeneral, "Yes"), MessageReplyHelper.encode(begun, "Yes"));
    }

    /** Rule 4: the block a text opens with, as the text holds it; rule 1: the block of a topic. */
    @Test
    public void the_block_a_text_opens_with_is_taken_as_the_text_holds_it()
    {
        assertEquals(BLOCK, ForumTopicRules.blockOf(BLOCK + "Salam"));
        assertEquals(BLOCK, ForumTopicRules.blockOf(BLOCK));
        assertEquals("[KQ|t|91afa260d5159acd]", ForumTopicRules.blockOf("[KQ|t|91afa260d5159acd]Salam"));
        assertEquals("", ForumTopicRules.blockOf("Salam"));
        assertEquals("", ForumTopicRules.blockOf(null));
        assertEquals("", ForumTopicRules.blockOf("[KQ|t|91AFA260D5159ACD]\nSalam"));
        assertEquals("", ForumTopicRules.blockOf("Salam\n" + BLOCK));
        assertEquals(BLOCK, ForumTopicRules.blockFor(TOPIC));
        assertEquals("", ForumTopicRules.blockFor(null));
    }

    /** A reply begun to a message of the group: its row's id and the topic it stands in. */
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

    /** The messages and the parts of a cut, as {start, end} in chars. */
    private static String cuts(final java.util.List<MessageSplitter.GroupCut> messages)
    {
        final StringBuilder out = new StringBuilder();
        for (final MessageSplitter.GroupCut message : messages)
        {
            out.append('[').append(message.start).append(", ").append(message.end).append(':');
            for (final int[] part : message.parts)
            {
                out.append(' ').append(java.util.Arrays.toString(part));
            }
            out.append(']');
        }
        return out.toString();
    }

    /** As stage 3a left it: the markup an edit keeps is all before the words, the block first. */
    @Test
    public void an_edit_of_a_text_of_a_topic_carries_its_block_again()
    {
        final GroupMessage plain = new GroupMessage();
        plain.text = BLOCK + "Is the lesson at five?";
        assertEquals(BLOCK + "At six", HelperMessageEdit.editedGroupText(plain, "At six"));
        final GroupMessage reply = new GroupMessage();
        final String header = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n";
        reply.text = BLOCK + header + "Is the lesson at five?";
        assertEquals("Is the lesson at five?", HelperMessageEdit.groupEditBody(reply.text));
        assertEquals(BLOCK + header + "At six", HelperMessageEdit.editedGroupText(reply, "At six"));
        assertEquals(HelperMessageEdit.MAX_EDIT_TEXT_BYTES,
                     AirUtf8Limit.nativeLength(HelperMessageEdit.editedGroupText(
                             plain, GroupWholeSendTest.repeat("a", HelperMessageEdit.MAX_EDIT_TEXT_BYTES - 24))));
    }
}
