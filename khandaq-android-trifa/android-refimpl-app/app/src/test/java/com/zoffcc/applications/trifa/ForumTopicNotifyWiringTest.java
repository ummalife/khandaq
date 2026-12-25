package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 61 to 65): where the notification of each place is wired,
 * read from the source (comments left out), since the paths that notify call toxcore and the database. Every message
 * of a group notifies under the key of the place its row stands in: a text, live or from the history, a file, each
 * way it comes, a reaction where its message stands, a whole where its first part stands. An event taken notifies
 * nothing, live or from the history; our own wakes nobody by push. The notification of a place is the place's own,
 * its marks, its rate, its tap and its tag; its sound, its member's name, its photo, its channel and whether its chat
 * is on screen are its group's, and its title names the place after the group. Opening a place takes its own
 * notification away, the feed every place's; a message deleted unread takes away its place's. The band of a place
 * opens the place, and Khandaq Community keeps its logo in a topic too.
 */
public class ForumTopicNotifyWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_notification_of_a_place_is_its_own_and_its_chat_is_the_group()
    {
        final String notifications = bare(read(JAVA + "HelperMsgNotification.java"));
        final String show = body(notifications, "staticvoidshow_msg_notification(finalStringnf_title,"
                                                + "finalStringnf_text,finalStringnf_key,finallongsent_at_ms,"
                                                + "@NullablefinalStringgroup_peer_key,@NullablefinalPushPreviewSeen"
                                                + ".Eventevent)");
        assertInOrder(show, "finalStringchat_key=ForumTopicNotify.chatOf(nf_key);",
                      "finalStringplace_title=ForumTopicNotify.placeTitle(context_s,nf_key);",
                      "held_marks=active_push_preview_marks((NotificationManager)context_s.getSystemService("
                      + "Context.NOTIFICATION_SERVICE),nf_key);",
                      "band_content=AirBand.forMessage(context_s,nf_key,nf_title,nf_text,group_peer_key,event);",
                      "member_name=HelperGroup.tox_group_peer_get_name__wrapper(chat_key,group_peer_key);",
                      "finalStringchat_sound=ChatMuteStore.readSound(chat_key);",
                      "finalbooleanchat_on_screen=is_viewing_chat(chat_key);",
                      "switch(AirBand.messageOutcome(chat_key,sent_at_ms))",
                      "if(already_alerted&&(active_push_preview_marks(nm,nf_key)==null))",
                      "finalStringrl_key=(nf_key!=null&&nf_key.length()>1)?nf_key:\"__default__\";",
                      "PendingIntentpendingIntent=open_chat_pending_intent(context_s,nf_key);",
                      "message_channel_id(context_s,nm,PREF__notification_sound,vibrate_now,chat_key,nf_title,"
                      + "chat_sound)",
                      "finalStringsenderLabel=names?ForumTopicNotify.titled(resolve_sender_label(nf_title,chat_key),"
                      + "place_title):null;",
                      "get_friend_notification_large_icon(context_s,chat_key);",
                      "post_msg_notification(context_s,nm,nf_key,notification3);");
        for (final String group : new String[]{"tox_group_peer_get_name__wrapper(nf_key", "readSound(nf_key)",
                                               "is_viewing_chat(nf_key)", "messageOutcome(nf_key",
                                               "vibrate_now,nf_key", "resolve_sender_label(nf_title,nf_key)",
                                               "large_icon(context_s,nf_key)"})
        {
            assertFalse(group, show.contains(group));
        }
    }

    @Test
    public void every_message_of_a_group_notifies_under_the_key_of_its_place()
    {
        final String helper = bare(read(JAVA + "HelperGroup.java"));
        // A text live and from the history, a file each way it comes: four ways (handle_incoming_group_file_begin and
        // the record of a file through notify_incoming_group_file, handle_incoming_group_file_complete,
        // handle_incoming_group_file, group_file_add_from_sync).
        assertEquals(6, count(helper, "change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,"
                                      + "ForumTopicPlace.chatIdOfRow(m),"));
        assertEquals(0, count(helper, "change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,m.group_identifier"));
        assertTrue(body(helper, "staticvoidnotify_incoming_group_file(").contains(
                "change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.chatIdOfRow(m),"
                + "(groupDb!=null)?groupDb.name:null,"));

        final String reaction = bare(read(JAVA + "HelperMessageReaction.java"));
        // KHANDAQ (SEC-05, A1): who reacted goes as the member, named at Normal only (NotifyLevelToxPathTest).
        assertTrue(body(reaction, "privatestaticvoidnotifyGroupReaction(").contains(
                "HelperMsgNotification.change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,"
                + "ForumTopicPlace.chatIdOfRow(gm),groupname,body,0L,senderPubkey,"
                + "PushPreviewSeen.forReaction(anchorHex,emoji));"));

        final String receive = bare(read(JAVA + "GroupWholeReceive.java"));
        assertTrue(receive.contains("change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace"
                                    + ".ofTopic(first.topic).chatId(groupId),first.title,shown,first.sentAt,"
                                    + "first.peerKey,event);"));
    }

    @Test
    public void an_event_taken_notifies_nothing_live_or_from_the_history_and_a_whole_hears_its_topic()
    {
        final String helper = bare(read(JAVA + "HelperGroup.java"));
        final String live = body(helper, "staticvoidandroid_tox_callback_group_message_cb_method_wrapper(");
        assertInOrder(live, "else{new_msg_id=HelperGroup.insert_into_group_message_db(m,false);",
                      "if(m.forum_topic_taken){do_notification=false;}",
                      "finalbooleannotifies_now=is_private_message||GroupWholeReceive.text(group_id,new_msg_id,"
                      + "peer_pubkey,message_,do_notification,groupname,m.forum_topic,m.sent_timestamp,message_id);",
                      "change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.chatIdOfRow(m),"
                      + "groupname,notificationText,m.sent_timestamp,peer_pubkey,event);");
        final String synced = body(helper, "staticbooleangroup_message_add_from_sync(");
        assertInOrder(synced, "if(new_msg_id==-1){returnfalse;}", "if(m.forum_topic_taken){do_notification=false;}",
                      "NgcHistorySyncBudget.allowNotification(sync_budget,",
                      "change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.chatIdOfRow(m),"
                      + "groupname,m.text,");
        assertEquals(2, count(helper, "if(m.forum_topic_taken){do_notification=false;}"));
    }

    @Test
    public void our_own_event_wakes_nobody_whether_it_goes_or_waits()
    {
        final String sender = bare(read(JAVA + "PushPreviewSender.java"));
        assertTrue(body(sender, "staticvoidwakeForGroupText(").startsWith(
                "{if(!wakesForText(text)||!PushPreviewPeers.usable()||(groupIdentifier==null)"
                + "||!HelperFriend.is_group_text_send_success(messageId)){return;}"));
        assertTrue(body(sender, "staticvoidwakeForWaitingGroupText(").startsWith(
                "{if(!wakesForText(text)||!PushPreviewPeers.usable()||(groupIdentifier==null)){return;}"));
    }

    @Test
    public void opening_a_place_takes_its_notification_away_and_a_message_deleted_unread_its_places()
    {
        final String activity = bare(read(JAVA + "GroupMessageListActivity.java"));
        final String resume = body(activity, "protectedvoidonResume()");
        assertInOrder(resume, "if(group_id.equals(\"-1\")){group_id=group_id_prev;",
                      "HelperMsgNotification.remove_place_notification(group_id,forum_place);",
                      "MainActivity.group_message_list_activity=this;");
        assertFalse(activity.contains("change_msg_notification(NOTIFICATION_EDIT_ACTION_REMOVE.value,group_id,"));

        final String deletes = bare(read(JAVA + "HelperMessageDelete.java"));
        assertTrue(body(deletes, "privatestaticvoiddropFilesAndNotification(finalGroupMessagegm)").contains(
                "if(gm.direction==0&&gm.is_new){HelperMsgNotification.change_msg_notification(TRIFAGlobals"
                + ".NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_REMOVE.value,ForumTopicPlace.chatIdOfRow(gm),"
                + "null,null);}"));
    }

    @Test
    public void the_band_of_a_place_opens_the_place_and_community_keeps_its_logo()
    {
        final String band = bare(read(JAVA + "AirBand.java"));
        assertTrue(body(band, "privatestaticvoidopen(finalActivityhost,finalContentcontent)").contains(
                "caseGROUP:if(!ForumTopicNotify.openPlace(host,content.chatKey)){GroupListHolder.open_group_chat(host,"
                + "ForumTopicNotify.chatOf(content.chatKey));}break;"));
        final String view = bare(read(JAVA + "AirBandView.java"));
        assertTrue(view.contains("elseif(content.opens==AirBand.Content.Opens.GROUP&&KhandaqCommunity.isCommunity("
                                 + "ForumTopicNotify.chatOf(content.chatKey)))"));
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
