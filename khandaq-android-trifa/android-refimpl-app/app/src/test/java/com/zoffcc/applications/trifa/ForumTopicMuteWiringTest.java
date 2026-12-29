package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 66 and 67): where the mute of a topic is wired, read from
 * the source (comments left out), since the paths that notify call toxcore and the database. It holds back every
 * message of the topic as the group's mute holds back the group's: a text live, through which a mention of us gets
 * as through the group's, and from the history, where none does; a file, each way it comes, but one whose caption
 * mentions us, which gets through as such a text does (GRP-37, docs/LARGE-FILES.md section 11.4);
 * a reaction where the message it is on stands. Each is asked before the rate of the history, so that what it holds
 * back spends none of it. The list of topics reads itself again when a mute it shows ends.
 */
public class ForumTopicMuteWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_mute_of_a_topic_holds_back_every_message_of_the_topic_as_the_groups_does()
    {
        final String helper = bare(read(JAVA + "HelperGroup.java"));
        final String live = body(helper, "staticvoidandroid_tox_callback_group_message_cb_method_wrapper(");
        assertInOrder(live, "finalbooleanself_mentioned=GroupMentionHelper.isSelfMentioned(message_,group_id);",
                      "if(m.forum_topic_taken){do_notification=false;}",
                      "if(ForumTopicNotify.holdsBack(group_id,m.forum_topic,self_mentioned)){do_notification=false;}",
                      "finalbooleannotifies_now=is_private_message||GroupWholeReceive.text(group_id,new_msg_id,"
                      + "peer_pubkey,message_,do_notification,");
        final String synced = body(helper, "staticbooleangroup_message_add_from_sync(");
        assertInOrder(synced, "if(m.forum_topic_taken){do_notification=false;}",
                      "if(ForumTopicNotify.holdsBack(group_identifier,m.forum_topic,false)){do_notification=false;}",
                      "NgcHistorySyncBudget.allowNotification(sync_budget,");
        assertInOrder(body(helper, "staticvoidnotify_incoming_group_file("),
                      "if(mentionsUs?!should_notify_incoming_group_file_mention(groupId,m.tox_group_peer_pubkey,"
                      + "groupDb):!should_notify_incoming_group_file(groupId,m.tox_group_peer_pubkey,groupDb))"
                      + "{return;}",
                      "if(ForumTopicNotify.holdsBack(groupId,m.forum_topic,mentionsUs)){return;}",
                      "change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.chatIdOfRow(m),");
        assertInOrder(body(helper, "staticvoidhandle_incoming_group_file_complete("),
                      "&&AutoDeleteGroup.fileTold(group_id,row_id)){",
                      "if(!ForumTopicNotify.holdsBack(group_id,m.forum_topic,mentionsUs)){change_msg_notification("
                      + "NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.chatIdOfRow(m),groupname,");
        assertInOrder(body(helper, "staticvoidhandle_incoming_group_file(longgroup_number,"),
                      "if(ForumTopicNotify.holdsBack(group_id,m.forum_topic,false)){do_notification=false;}",
                      "if(do_notification&&AutoDeleteGroup.fileTold(group_id,new_msg_id))");
        assertInOrder(body(helper, "privatestaticbooleangroup_file_add_from_sync("),
                      "if(!AutoDeleteGroup.fileTold(group_id,new_msg_id)){do_notification=false;}",
                      "if(ForumTopicNotify.holdsBack(group_id,m.forum_topic,false)){do_notification=false;}",
                      "NgcHistorySyncBudget.allowNotification(sync_budget,");
        assertEquals(6, count(helper, "ForumTopicNotify.holdsBack("));
        final String reaction = body(bare(read(JAVA + "HelperMessageReaction.java")),
                                     "privatestaticvoidnotifyGroupReaction(");
        assertInOrder(reaction, "if(ChatMute.isMutedNow(group_temp.muted_until)){return;}",
                      "if(ForumTopicNotify.holdsBack(groupIdentifier,gm.forum_topic,false)){return;}",
                      "HelperMsgNotification.change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,");
    }

    @Test
    public void the_list_of_topics_reads_itself_again_when_a_mute_it_shows_ends()
    {
        assertInOrder(body(bare(read(JAVA + "ForumTopicListActivity.java")), "privatevoidread()"),
                      "read=ForumTopicScreens.readList(context,group,groupTitle(group));", "show(answer);",
                      "pace.allRead(false,answer.nextMuteEndMs);");
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }
}
