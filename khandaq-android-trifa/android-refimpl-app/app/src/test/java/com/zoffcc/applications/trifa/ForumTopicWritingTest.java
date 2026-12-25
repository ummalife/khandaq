package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;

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
