package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #137): where the history for new members is wired into the app (docs/DESIGN-history-new-members.md):
 * the packets before the size check, the founder's setting, the peers, the window of a session in both history paths
 * and what a row of a session does not do, the joins, the founder's control and its words in the four languages.
 */
public class NewMemberHistoryWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    // KHANDAQ (redesign v2, W4): History for new members is a switch; Visible and Hidden went with its choices.
    private static final String[] WORDS = {"air_gs_history_title",
                                           "air_gs_history_visible_note", "air_gs_history_hidden_note_public",
                                           "air_gs_history_hidden_note_private", "air_history_preview_only"};

    private static String java(final String name)
    {
        return read(JAVA + name);
    }

    @Test
    public void the_packets_of_new_members_go_before_the_size_check_of_the_private_callback()
    {
        final String cb = bare(body(java("MainActivity.java"),
                                    "static void android_tox_callback_group_custom_private_packet_cb_method("));
        assertInOrder(cb, "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "if(NewMemberHistory.isOurs(data,length)){NewMemberHistoryClient.route(group_number,peer_id,data,"
                      + "length);return;}",
                      "if(routeNgcChunkedFileTransferPacket(", "TOX_MAX_NGC_FILE_AND_HEADER_SIZE");
        final String route = bare(body(java("NewMemberHistoryClient.java"), "static void route("));
        assertTrue(route.contains("caseNewMemberHistory.PKT_REQUEST:NewMemberHistoryServer.onRequest("));
        assertTrue(route.contains("caseNewMemberHistory.PKT_SETTING:NewMemberHistorySetting.onPacket("));
    }

    @Test
    public void the_founders_setting_said_to_the_group_is_read_from_the_group_callback()
    {
        final String cb = bare(body(java("MainActivity.java"),
                                    "static void android_tox_callback_group_custom_packet_cb_method("));
        assertTrue(cb.contains("if(NewMemberHistory.is(data,length,NewMemberHistory.PKT_SETTING)){"
                               + "NewMemberHistorySetting.onPacket(group_number,peer_id,data,length);return;}"));
    }

    @Test
    public void the_peers_coming_and_going_drive_the_founder_and_the_attempt()
    {
        final String main = java("MainActivity.java");
        final String join = bare(body(main, "static void android_tox_callback_group_peer_join_cb_method("));
        assertTrue(join.contains("NewMemberHistorySetting.onPeerJoined(group_number,peer_id);"));
        assertTrue(join.contains("NewMemberHistoryClient.onPeersChanged(group_number);"));
        final String self = bare(body(main, "static void android_tox_callback_group_self_join_cb_method("));
        assertTrue(self.contains("NewMemberHistoryClient.onPeersChanged(group_number);"));
        final String exit = bare(body(main, "static void android_tox_callback_group_peer_exit_cb_method("));
        assertInOrder(exit, "finalStringexit_peer_pubkey=",
                      "NewMemberHistoryClient.onPeerLeft(group_number,exit_peer_pubkey);");
    }

    @Test
    public void both_history_paths_take_the_window_of_a_session_before_the_200_minutes()
    {
        final String helper = java("HelperGroup.java");
        for (final String path : new String[]{"static void handle_incoming_sync_group_message(",
                                              "static void handle_incoming_sync_group_file("})
        {
            final String b = bare(body(helper, path));
            assertInOrder(b, "finalintnew_member_window=NewMemberHistoryClient.accept(group_identifier,syncer_pubkey,"
                             + "timestamp);",
                          "if(new_member_window==NewMemberHistory.ACCEPT_DROP){return;}",
                          "if(new_member_row){}elseif(timestamp>((System.currentTimeMillis()/1000)+(60*5)))",
                          "(60*200)");
        }
    }

    @Test
    public void a_text_of_a_session_steers_no_gap_sends_no_receipt_and_is_stored_quiet_and_counted()
    {
        final String b = bare(body(java("HelperGroup.java"), "static void handle_incoming_sync_group_message("));
        // KHANDAQ (docs/NETWORK.md C6 rule 38): nor a row of the long catch-up.
        assertTrue(b.contains("elseif(!new_member_row&&!catch_up_row){check_group_message_sequence_gap("
                              + "group_number,message_seq_number);}"));
        assertTrue(b.contains("message_id_tox,sync_type_for_row,peer_name,new_member_row);"));
        assertTrue(b.contains("if(stored&&new_member_row){NewMemberHistoryClient.rowStored(group_identifier,"
                              + "syncer_pubkey,timestamp,text_byte_buf.length);}"));
        assertTrue(b.contains("if(!new_member_row&&GroupTextReceipts.forHistoryCopy(stored,"));
    }

    @Test
    public void a_row_of_a_session_is_read_quiet_and_outside_the_budget_of_the_run()
    {
        final String helper = java("HelperGroup.java");
        final Matcher m = Pattern.compile("static boolean group_message_add_from_sync\\([^)]*new_member_row\\)")
                .matcher(helper);
        assertTrue(m.find());
        final String add = bare(body(helper.substring(m.start()), "static boolean group_message_add_from_sync("));
        assertTrue(add.contains("if(!new_member_row&&!NgcHistorySyncBudget.fits(sync_budget,synced_text_bytes))"));
        assertTrue(add.contains("if(new_member_row){do_notification=false;do_badge_update=false;}"));
        assertTrue(add.contains("m.read=new_member_row;"));
        assertTrue(add.contains("if(!new_member_row){NgcHistorySyncBudget.recordAccepted(sync_budget,"
                                + "synced_text_bytes);}"));
        final String file = bare(body(helper, "private static boolean group_file_add_from_sync("));
        assertTrue(file.contains("if(!new_member_row&&!NgcHistorySyncBudget.fits(sync_budget,synced_file_bytes))"));
        assertTrue(file.contains("if(new_member_row){do_notification=false;do_badge_update=false;}"));
        assertTrue(file.contains("m.read=new_member_row;"));
    }

    @Test
    public void a_new_member_is_one_that_did_not_hold_the_group_and_a_group_made_here_asks_nobody()
    {
        final String helper = java("HelperGroup.java");
        assertInOrder(bare(body(helper, "static boolean finish_public_group_join(")),
                      "finalbooleannew_member=!NewMemberHistoryClient.heldHere(resolved_group_identifier);",
                      "add_group_wrapper(", "NewMemberHistoryClient.onJoined(resolved_group_identifier,new_member);");
        // The second create_new_group_id, the one that makes the group (the first hands over to it).
        final int create = helper.indexOf("static String create_new_group_id(",
                                          helper.indexOf("static String create_new_group_id(") + 1);
        assertTrue(create > 0);
        assertTrue(bare(body(helper.substring(create), "static String create_new_group_id("))
                           .contains("NewMemberHistoryClient.onJoined(group_identifier,false);"));
        assertInOrder(bare(body(java("MainActivity.java"), "static String join_group_invite(")),
                      "finalbooleannew_member=!NewMemberHistoryClient.heldHere(group_identifier);",
                      "HelperGroup.clear_group_group_we_left(group_identifier);", "HelperGroup.add_group_wrapper(",
                      "NewMemberHistoryClient.onJoined(group_identifier,new_member);");
        assertTrue(bare(body(java("GroupListHolder.java"), "static void leave_group("))
                           .contains("NewMemberHistoryClient.onLeft(group_identifier);"));
        assertInOrder(bare(body(helper, "static long insert_into_group_message_db(")),
                      "NewMemberHistoryClient.beforeInsert(m);", "orma.insertIntoGroupMessage(m);");
    }

    @Test
    public void the_control_is_the_founders_and_never_community_s()
    {
        final String info = java("GroupInfoActivity.java");
        assertTrue(bare(body(info, "private void buildHistory(")).startsWith(
                "{if(!NewMemberHistorySetting.offered(groupId,s.founder())){return;}"));
        assertTrue(bare(body(java("NewMemberHistorySetting.java"), "static boolean offered("))
                           .contains("returnfounder&&!NewMemberHistory.isCommunity(groupId);"));
    }

    @Test
    public void the_words_are_there_in_the_four_languages_without_long_dashes()
    {
        for (final String locale : LOCALES)
        {
            final String xml = read(RES + locale + "/strings_s5_f3.xml");
            for (final String word : WORDS)
            {
                final Matcher m = Pattern.compile("<string name=\"" + word + "\">([^<]*)</string>").matcher(xml);
                assertTrue(locale + " " + word, m.find());
                final String text = m.group(1);
                assertFalse(locale + " " + word + " has a long dash", text.contains("—"));
                if (word.equals("air_gs_history_visible_note"))
                {
                    assertTrue(locale, text.contains("%1$d") && text.contains("%2$d"));
                }
                else
                {
                    assertEquals(locale + " " + word, -1, text.indexOf('%'));
                }
            }
        }
    }
}
