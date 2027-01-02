package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.3 to 12.7 and 12.10), over the app's sources: where the list of the
 * topics comes and goes. The packet 02 71 is read by either path, before the photos and so before the mute check
 * (rules 22 to 27); a peer that joins and a member made member are told the topics (rule 29), by the group id toxcore
 * gave the callback, so that a group without topics pays for neither; a join of our own starts the asks again (rule
 * 30); each row of a group takes its event as it is stored, and a row of the history that comes to name its author
 * reads it again (rule 9); an edit that names an event is dropped (rule 11); leaving or deleting a group forgets its
 * topics, and a profile imported over this one every topic (rule 21); a push preview of ours says the topic it stands
 * in (rule 37), and the receiver titles the topic of one by the rule the vectors check (rule 40).
 */
public class ForumTopicListWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String main()
    {
        return BubbleTokens.read(TRIFA + "MainActivity.java");
    }

    @Test
    public void a_packet_02_71_is_read_before_the_photos_whichever_way_it_comes()
    {
        for (final String callback : new String[]{
                "static void android_tox_callback_group_custom_packet_cb_method(long group_number, long peer_id,",
                "static void android_tox_callback_group_custom_private_packet_cb_method(long group_number,"})
        {
            final String body = ChatPinsTest.body(main(), callback);
            ChatPinsTest.assertInOrder(body, "if (ForumTopics.isOurs(data, length))",
                                       "ForumTopics.onPacket(group_number, peer_id, data, length);", "return;",
                                       "if (GroupPhotos.isOurs(data, length))");
        }
    }

    @Test
    public void a_peer_that_joins_is_told_the_topics_by_the_group_id_the_callback_has()
    {
        final String join = ChatPinsTest.body(main(), "static void android_tox_callback_group_peer_join_cb_method(");
        ChatPinsTest.assertInOrder(join,
                                   "final String temp_group_identifier = tox_group_by_groupnum__wrapper(group_number);",
                                   "ForumTopics.onPeerJoined(group_number, peer_id, temp_group_identifier);");
    }

    @Test
    public void a_member_made_member_joins_too_with_no_call_of_toxcore_before_the_check_in_memory()
    {
        final String moderation = ChatPinsTest.body(main(),
                                                    "static void android_tox_callback_group_moderation_cb_method(");
        // Task 48: the role the event says, and nothing else, before ForumTopics looks in memory for the group's topics.
        assertTrue(moderation, Pattern.compile(
                "if \\(target_role == ToxVars\\.Tox_Group_Role\\.TOX_GROUP_ROLE_USER\\.value\\)\\s*\\{\\s*"
                + "ForumTopics\\.onMadeMember\\(group_number, target_peer_id, group_identifier\\);\\s*}")
                .matcher(moderation).find());
        ChatPinsTest.assertInOrder(moderation, "if (target_role >= 0)", "ForumTopics.onMadeMember(",
                                   "update_group_in_groupmessagelist(group_identifier);");
    }

    @Test
    public void a_join_of_our_own_starts_the_asks_again()
    {
        final String self = ChatPinsTest.body(main(), "static void android_tox_callback_group_self_join_cb_method(");
        ChatPinsTest.assertInOrder(self, "CommunityAutoJoin.onGroupConnected(group_identifier);",
                                   "ForumTopics.onSelfJoined(group_identifier);");
    }

    @Test
    public void each_row_of_a_group_takes_its_event_as_it_is_stored_and_a_row_named_later_reads_it_again()
    {
        final String helper = BubbleTokens.read(TRIFA + "HelperGroup.java");
        final String insert = ChatPinsTest.body(helper,
                                                "static long insert_into_group_message_db(final GroupMessage m,");
        ChatPinsTest.assertInOrder(insert, "ForumTopicPlaces.beforeInsert(m);", "ForumTopics.beforeInsert(m);",
                                   "orma.insertIntoGroupMessage(m)");
        final String named = ChatPinsTest.body(helper,
                                               "static boolean attribute_synced_text_row(final GroupMessage row)");
        ChatPinsTest.assertInOrder(named,
                                   "row.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS",
                                   "ForumTopics.onRowNamed(row);", "return true;");
    }

    @Test
    public void an_edit_that_names_an_event_is_dropped()
    {
        final String edit = ChatPinsTest.body(BubbleTokens.read(TRIFA + "HelperMessageEdit.java"),
                                              "static void handleIncomingGroupEdit(final long group_number,");
        ChatPinsTest.assertInOrder(edit, "if (gm == null || gm.direction != 0 || gm.private_message != 0)",
                                   "if (ForumTopicRules.readEvent(gm.text).event != null)", "return;",
                                   "orma.updateGroupMessage().idEq(gm.id)");
    }

    @Test
    public void leaving_or_deleting_a_group_forgets_its_topics_and_an_import_every_topic()
    {
        final String helper = BubbleTokens.read(TRIFA + "HelperGroup.java");
        assertTrue(ChatPinsTest.body(helper, "static void leave_group_with_notice(final long group_num,")
                           .contains("ForumTopics.groupLeft("));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(helper, "static void delete_group(final String group_identifier)"),
                                   "GroupHiddenList.groupGone(group_identifier);",
                                   "ForumTopics.groupLeft(group_identifier);");
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): at the start after the import (ImportSwap).
        final String swap = BubbleTokens.read(TRIFA + "ImportSwap.java");
        ChatPinsTest.assertInOrder(swap, "GroupFileTailBook.everythingGone();", "ForumTopics.everythingGone();");
        assertEquals(1, swap.split("ForumTopics\\.everythingGone\\(\\);", -1).length - 1);
    }

    @Test
    public void a_push_preview_of_ours_says_the_topic_it_stands_in()
    {
        final String sender = BubbleTokens.read(TRIFA + "PushPreviewSender.java");
        for (final String wake : new String[]{"static void wakeForGroupText(final long groupNumber,",
                                              "static void wakeForWaitingGroupText(final String groupIdentifier,",
                                              "static void wakeForGroupFile(final GroupMessage g,"})
        {
            final String body = ChatPinsTest.body(sender, wake);
            ChatPinsTest.assertInOrder(body, "final PushPreviewPayload payload =", ".inForumTopic(",
                                       "wakeGroupMembers(");
        }
    }

    @Test
    public void the_receiver_titles_the_topic_of_a_push_preview_by_the_rule_of_the_vectors()
    {
        final String receiver = ChatPinsTest.body(BubbleTokens.read(TRIFA + "PushPreviewReceiver.java"),
                                                  "private static String placeTitle(final Context context,");
        assertTrue(receiver.contains("ForumTopicNotify.previewPlaceTitle("));
        final String notify = ChatPinsTest.body(BubbleTokens.read(TRIFA + "ForumTopicNotify.java"),
                                                "static String previewPlaceTitle(final Context context,");
        assertTrue("the title of a topic is ForumTopicListRules.receiverTopic's",
                   notify.contains("ForumTopicListRules.receiverTopic("));
    }
}
