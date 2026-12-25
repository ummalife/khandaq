package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): the field of the feed keeps its text and the reply
 * over it in the draft of one place, for each opening of the feed (ForumTopicFeedDraft): General's, or a topic's for a
 * reply to a message of it while the topic's draft is empty or holds what the field saved there. It saves so as the
 * screen goes; after a send the draft that held the text is cleared, and General's. A text of the feed that did not go
 * comes back by the same rule, its reply with it, and into the field only on a screen whose draft took it. Every other
 * place keeps its field in the draft of its own, as before.
 */
public class ForumTopicFeedDraftWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String screen()
    {
        return BubbleTokens.read(TRIFA + "GroupMessageListActivity.java");
    }

    @Test
    public void each_opening_of_the_feed_keeps_its_field_by_rule_58_as_the_screen_goes()
    {
        final String screen = screen();
        assertTrue(ChatPinsTest.bare(screen).contains("ForumTopicFeedDraftfeed_draft=null;"));
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onCreate(Bundle savedInstanceState)")),
                "MessageReplyHelper.ReplyMetadraft_reply=null;Stringopened_draft=null;",
                "draft_reply=kept.reply;opened_draft=kept.text;",
                "ChatReplyPreviewController.restoreReply(this,draft_reply);");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "private void take_late_draft("))
                           .endsWith("if(feed_draft!=null){feed_draft.took();}}"));
        final String keep = "if(feed_draft!=null){feed_draft.save(ml_new_group_message.getText().toString(),"
                            + "ChatReplyPreviewController.pendingReplyFor(ml_new_group_message));}else{"
                            + "ChatDraftHelper.save_group_draft(chat_id(),ml_new_group_message.getText().toString());"
                            + "ChatDraftHelper.save_group_reply(chat_id(),"
                            + "ChatReplyPreviewController.pendingReplyFor(ml_new_group_message));}";
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onPause()")).contains(keep));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onNewIntent(Intent intent)"))
                           .contains(keep));
    }

    /**
     * Rule 47: the feed's screen made again while the app runs goes on with its opening, its field holding the draft
     * that it saved into last, a topic's too (ForumTopicFeedRemakeTest); another place that an intent builds on the
     * screen, and a text shared to it, open anew.
     */
    @Test
    public void the_feed_made_again_while_the_app_runs_goes_on_with_its_opening()
    {
        final String screen = screen();
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onCreate(Bundle savedInstanceState)")),
                "finalForumTopicFeedDraftgoes_on=((forum_place.kind==ForumTopicPlace.Kind.FEED)"
                + "&&!restored_shared_text)?ForumTopicFeedDraft.goesOn(shown_group_id(),savedInstanceState):null;",
                "ChatDraftHelper.open_group((goes_on!=null)?goes_on.holds():chat_id(),this::take_late_draft);",
                "if(forum_place.kind==ForumTopicPlace.Kind.FEED){feed_draft=(goes_on!=null)?goes_on"
                + ":newForumTopicFeedDraft(shown_group_id(),opened_draft);}");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onSaveInstanceState(Bundle outState)"))
                           .contains("if(feed_draft!=null){feed_draft.keep(outState);}"));
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onNewIntent(Intent intent)")),
                "forum_place=new_place;", "feed_draft=null;", "recreate();");
    }

    @Test
    public void a_send_on_the_feed_empties_the_draft_that_held_its_text_and_generals()
    {
        final String signature = "synchronized public void send_message_onclick(";
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen(), signature)),
                "finalMessageReplyHelper.ReplyMetasend_reply=ChatReplyPreviewController.peekPending();"
                + "msg=ChatReplyPreviewController.composeOutgoingText(withMentions);",
                "finalStringsend_chat_id=chat_id();finalForumTopicFeedDraftsend_feed=feed_draft;",
                "HelperGeneric.clear_chat_input_field(ml_new_group_message);"
                + "if(feed_draft!=null){feed_draft.sent();}else{ChatDraftHelper.clear_group_draft(chat_id());}",
                "finish_group_text_send(send_group_id,send_chat_id,wire,unsent_start,stop.result,send_feed,"
                + "send_reply)");
    }

    @Test
    public void a_text_of_the_feed_that_did_not_go_comes_back_by_rule_58_with_its_reply()
    {
        final String screen = screen();
        assertTrue(ChatPinsTest.bare(screen).contains(
                "privatevoidfinish_group_text_send(finalStringsend_group_id,finalStringsend_chat_id,finalStringwire,"
                + "finalintunsent_start,finallongmessage_id,@NullablefinalForumTopicFeedDraftsend_feed,"
                + "@NullablefinalMessageReplyHelper.ReplyMetasend_reply)"));
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, "private void finish_group_text_send(")),
                "finalStringrestored=GroupMentionHelper.cleanForClipboard(wire.substring(unsent_start));"
                + "if(send_feed!=null){feed_text_back(send_feed,restored,send_reply);return;}",
                "finalGroupMessageListActivityfield_screen=groupActivityFrom(ml_new_group_message.getContext());",
                "ChatDraftHelper.save_group_draft(send_chat_id,restored);");
        final String back = ChatPinsTest.bare(ChatPinsTest.body(screen, "private static void feed_text_back("));
        assertTrue(back, back.startsWith(
                "{finalStringinto=feed.refused(text,reply);"
                + "finalGroupMessageListActivityfield_screen=groupActivityFrom(ml_new_group_message.getContext());"
                + "if((field_screen==null)||!into.equalsIgnoreCase(field_screen.chat_id())){return;}"
                + "ml_new_group_message.setText(text);"));
        ChatPinsTest.assertInOrder(
                back, "ml_new_group_message.setSelection(",
                "if(ForumTopicFeedDraft.answersTopic(reply)){ChatReplyPreviewController.restoreReply(field_screen,"
                + "reply);}",
                "if(field_screen.feed_draft!=null){field_screen.feed_draft.took();}");
        assertFalse(back, back.contains("ChatDraftHelper."));
    }

    /** Rule 58 as the feed's draft reads it: the draft of the topic empty, or holding the text it saved there last. */
    @Test
    public void the_feed_writes_into_the_draft_of_a_topic_only_while_it_is_empty_or_holds_its_own_text()
    {
        final String draft = ChatPinsTest.bare(BubbleTokens.read(TRIFA + "ForumTopicFeedDraft.java"));
        ChatPinsTest.assertInOrder(
                draft, "finalStringtopic=ForumTopicPlace.FEED.sendsInto(reply);",
                "finalStringofTopic=ForumTopicPlace.ofTopic(topic).chatId(group);",
                "finalStringheld=ChatDraftHelper.load_group_draft(ofTopic);",
                "return(TextUtils.isEmpty(held)||(ofTopic.equalsIgnoreCase(savedInto)&&held.equals(savedText)))"
                + "?ofTopic:general;");
    }
}
