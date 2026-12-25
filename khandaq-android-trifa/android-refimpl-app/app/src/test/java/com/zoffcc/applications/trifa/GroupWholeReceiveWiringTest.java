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
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): where the live path of the wholes is wired, read from the source.
 * A map (02 6E) is read after the check of the observers, right after the live signature (02 51), from the member
 * toxcore names, and never as a private packet: a map goes to the group. A text goes to the receiver of its group
 * right after it is stored, by its row as each branch stored it, and notifies as before only when it says so; a
 * private message never goes. The maps end with the session, right before the texts held back as notices of large
 * files go back. The app's wire is a clock that counts the sleep, a pass of the tox thread after the delay, and the
 * notification of a text as the receive path gives it.
 */
public class GroupWholeReceiveWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void aMapIsReadAfterTheObserversRightAfterTheLiveSignatureAndNeverAsAPrivatePacket()
    {
        final String main = read(JAVA + "MainActivity.java");
        final String live = bare(body(main, "static void android_tox_callback_group_custom_packet_cb_method("));
        assertInOrder(live, "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "if(GroupLiveSignature.isLiveSignature(data,length)){GroupLiveSignature.onPacket(group_number,"
                      + "peer_id,data,length);return;}if(GroupWholeMap.isWholeMap(data,length)){GroupWholeReceive"
                      + ".onPacket(group_number,peer_id,data,length);return;}",
                      "if(GroupFileSignature.isFileSignature(data,length))");
        assertFalse(bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method("))
                            .contains("GroupWholeReceive"));
        assertEquals(1, count(bare(main), "GroupWholeReceive."));
        // From the member toxcore names as its sender, and our own key in the group.
        assertTrue(bare(body(read(JAVA + "GroupWholeReceive.java"), "static void onPacket(")).contains(
                "map(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),HelperGroup"
                + ".tox_group_peer_get_public_key__wrapper(groupNumber,peerId),HelperGroup.resolve_group_self_pubkey("
                + "groupNumber),data,length);"));
    }

    @Test
    public void aTextGoesToTheReceiverOfItsGroupRightAfterItIsStoredAndNotifiesNowOnlyWhenItSays()
    {
        final String helper = read(JAVA + "HelperGroup.java");
        final String live = bare(body(helper, "static void android_tox_callback_group_message_cb_method_wrapper("));
        assertInOrder(live, "if(!is_private_message&&AutoDeleteGroup.refuses(m))",
                      "longnew_msg_id;if(group_message_list_activity!=null){if(group_message_list_activity"
                      + ".get_current_group_id().equalsIgnoreCase(group_id.toLowerCase())){new_msg_id=HelperGroup"
                      + ".insert_into_group_message_db(m,true);}else{new_msg_id=HelperGroup"
                      + ".insert_into_group_message_db(m,false);}}else{new_msg_id=HelperGroup"
                      + ".insert_into_group_message_db(m,false);",
                      "finalbooleannotifies_now=is_private_message||GroupWholeReceive.text(group_id,new_msg_id,"
                      + "peer_pubkey,message_,do_notification,groupname,m.forum_topic,m.sent_timestamp,message_id);"
                      + "ensure_group_peer_recorded(group_id,group_number,peer_pubkey,m.tox_group_peername);",
                      "if(do_notification&&notifies_now){");
        assertEquals(1, count(live, "GroupWholeReceive."));
        assertEquals(1, count(bare(helper), "GroupWholeReceive."));
    }

    @Test
    public void theMapsEndWithTheSessionRightBeforeTheHeldNoticesOfLargeFilesGoBack()
    {
        final String service = bare(read(JAVA + "TrifaToxService.java"));
        assertEquals(1, count(service, "GroupWholeReceive.sessionEnds();HelperGroup.release_held_large_file_notices();"
                                       + "tox_thread_tasks.close();"));
        assertEquals(1, count(service, "GroupWholeReceive."));
    }

    @Test
    public void theAppsWireIsAClockThatCountsTheSleepAPassOfTheToxThreadAndTheNotificationOfAText()
    {
        final String receive = bare(read(JAVA + "GroupWholeReceive.java"));
        assertTrue(receive.contains("publiclongnow(){returnSystemClock.elapsedRealtime();}"));
        assertTrue(receive.contains("finalRunnablepass=()->TrifaToxService.tox_thread_tasks.run(\"ngc_whole_maps\","
                                    + "onToxThread,dropped);if(!handler.postDelayed(pass,delayMs)){dropped.run();}"));
        // As the receive path notifies a text of its own (HelperGroup), with the words it is given.
        assertInOrder(receive, "Stringshown=GroupMentionHelper.notificationPreviewText(words);",
                      "if(GroupMentionHelper.isSelfMentioned(words,groupId)){shown=context_s.getString(R.string"
                      + ".group_mention_notification_prefix)+shown;}",
                      "finalPushPreviewSeen.Eventevent=PushPreviewSeen.forGroupText(first.messageId,first.peerKey,"
                      + "PushPreviewSender.previewText(first.text),first.text);",
                      "change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,ForumTopicPlace.ofTopic(first"
                      + ".topic).chatId(groupId),first.title,shown,first.sentAt,first.peerKey,event);");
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
