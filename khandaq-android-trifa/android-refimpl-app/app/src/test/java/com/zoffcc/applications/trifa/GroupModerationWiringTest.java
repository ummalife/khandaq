package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): where the app hands a group's moderation to GroupModeration and asks
 * it: both packet paths after the hidden list and before the mute check (rule 22), the peer join and a member made
 * member (rules 24 and 28), the join of our own (rule 25), toxcore's removal of us (rules 39 and 42), the joins that a
 * ban refuses and the words they say (rule 40), the line gone with a join again, the entries and the line gone with
 * the group and with every group, never in a backup (rules 73 to 75), the chat of a group that removed us kept open
 * with its words in place of the field, and what the app does for it: the rows, the removal and the leave.
 */
public class GroupModerationWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String method(final String file, final String signature)
    {
        return bare(body(read(JAVA + file), signature));
    }

    @Test
    public void both_packet_paths_hand_the_moderation_on_after_the_hidden_list_and_before_the_mute_check()
    {
        final String list = "if(GroupHiddenList.isOurs(data,length)){"
                            + "GroupHiddenList.onPacket(group_number,peer_id,data,length);return;}";
        final String ours = "if(GroupModeration.isOurs(data,length)){"
                            + "GroupModeration.onPacket(group_number,peer_id,data,length);return;}";
        assertInOrder(method("MainActivity.java", "static void android_tox_callback_group_custom_packet_cb_method("),
                      "if(HelperGroup.is_group_leave_pending(group_number)){return;}", list, ours,
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))");
        assertInOrder(method("MainActivity.java",
                             "static void android_tox_callback_group_custom_private_packet_cb_method("),
                      "if(HelperGroup.is_group_leave_pending(group_number)){return;}", "if(res==peer_id){return;}",
                      list, ours, "if(is_group_muted_or_kicked_peer(group_number,peer_id))", "finallonghead");
        assertEquals("the two paths alone", 2,
                     count(bare(read(JAVA + "MainActivity.java")), "GroupModeration.onPacket("));
    }

    @Test
    public void the_joins_of_others_and_our_own_and_a_member_made_member()
    {
        assertInOrder(method("MainActivity.java", "static void android_tox_callback_group_peer_join_cb_method("),
                      "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "GroupHiddenList.onPeerJoined(group_number,peer_id);",
                      "GroupModeration.onPeerJoined(group_number,peer_id);");
        assertInOrder(method("MainActivity.java", "static void android_tox_callback_group_self_join_cb_method("),
                      "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "NewMemberHistoryClient.onPeersChanged(group_number);",
                      "GroupModeration.onSelfJoined(group_number);");
        assertInOrder(method("MainActivity.java", "static void android_tox_callback_group_moderation_cb_method("),
                      "if(target_role>=0){",
                      "update_group_messages_peer_role(group_identifier,group_peer_pubkey,target_role);",
                      "if((target_role==ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value)"
                      + "&&(target_peer_id!=tox_group_self_get_peer_id(group_number))){"
                      + "GroupModeration.onMadeMember(group_number,target_peer_id);}");
    }

    @Test
    public void a_removal_of_ourselves_is_taken_from_toxcores_event_before_anything_else_of_it()
    {
        assertInOrder(method("MainActivity.java", "static void android_tox_callback_group_moderation_cb_method("),
                      "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "if((source_peer_id==UINT32_MAX_JAVA)||(target_peer_id==UINT32_MAX_JAVA))",
                      "if((a_Tox_Group_Mod_Event==ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_KICK.value)"
                      + "&&(target_peer_id==tox_group_self_get_peer_id(group_number))){"
                      + "GroupModeration.onRemoved(group_number);}",
                      "group_peer_pubkey=tox_group_peer_get_public_key(group_number,target_peer_id);");
        // The leave keeps the chat open while the group is kept with its line, and the field says why.
        assertTrue(method("GroupListHolder.java", "static void leave_group(final String group_identifier)").contains(
                "&&GroupModeration.line(group_identifier)==null){group_message_list_activity.finish();}"));
        final String panel = bare(read(JAVA + "AirGroupPanel.java"));
        assertTrue(panel.contains("intleftWords=R.string.group_send_left_group;"));
        assertTrue(panel.contains(
                "snapshot.left=HelperGroup.is_group_we_left(groupId);snapshot.leftWords=GroupModeration.leftWords(groupId);"));
        assertTrue(panel.contains("finalStringheader=s.left?activity.getString(s.leftWords)"));
        assertTrue(panel.contains("setText(readOnlyText,activity.getString(s.leftWords));"));
        assertTrue(method("AirGroupPanel.java", "static String headerLine(").startsWith(
                "{if(s.left){returncontext.getString(s.leftWords);}"));
        assertTrue(panel.contains("GroupModeration.addListener(moderationListener);"));
        assertTrue(panel.contains("GroupModeration.removeListener(moderationListener);"));
    }

    @Test
    public void a_join_is_refused_while_a_ban_is_kept_and_says_its_line()
    {
        assertInOrder(method("MainActivity.java", "static String join_group_invite(long friend_number,"),
                      "finalStringincoming_chat_id=bytes_to_hex(Arrays.copyOfRange(invite_data,0,GROUP_ID_LENGTH))"
                      + ".toLowerCase();",
                      "if(GroupModeration.refusesJoin(incoming_chat_id)){", "returnnull;}",
                      "tox_group_invite_accept(");
        assertInOrder(method("HelperGroup.java", "@Nullable final java.util.function.BooleanSupplier still_wanted)"),
                      "finalStringnormalized_group_id=normalize_public_group_chat_id(group_id);",
                      "if(GroupModeration.refusesJoin(normalized_group_id)){if(still_wanted==null){"
                      + "say_join_failure(MainActivity.context_s.getString(R.string.air_group_moderation_banned),"
                      + "true,failures);}returnfalse;}",
                      "if(!wait_for_tox_ready(12000L))");
        assertTrue(bare(read(JAVA + "AirFragment.java")).contains(
                "AirToast.show(current,getString(GroupModeration.joinFailedWords(invite,"
                + "R.string.air_invite_join_failed)));"));
        assertTrue(method("AirGroupPasswordPrompt.java", "static void joinWithPassword(").contains(
                "AirToast.show(anchor,activity.getString(GroupModeration.joinFailedWords(invite,"
                + "R.string.air_invite_join_failed)));"));
        // In the group again, the line goes with the mark of a group that we left.
        assertTrue(method("HelperGroup.java", "static void clear_group_group_we_left(String group_identifier)")
                           .startsWith("{GroupModeration.joinedAgain(group_identifier);"));
    }

    @Test
    public void the_entries_go_with_a_group_deleted_and_with_every_group_and_never_into_a_backup()
    {
        assertInOrder(method("HelperGroup.java", "static void delete_group(final String group_identifier)"),
                      "GroupHiddenList.groupGone(group_identifier);", "GroupModeration.groupGone(group_identifier);");
        assertEquals(1, count(bare(read(JAVA + "HelperGroup.java")), "GroupModeration.groupGone("));
        // Leave and keep the history keeps them (rule 74).
        assertFalse(method("GroupListHolder.java", "static void leave_group(final String group_identifier)")
                            .contains("GroupModeration.groupGone"));
        assertInOrder(bare(read(JAVA + "HelperGeneric.java")), "GroupHiddenList.everythingGone();",
                      "GroupModeration.everythingGone();");
        final List<String> backup = Arrays.asList("AndroidBackupSource.java", "AndroidBackupImport.java",
                                                  "BackupContent.java", "BackupExport.java", "BackupV2.java",
                                                  "BackupHelper.java", "BackupSpill.java");
        for (final String file : backup)
        {
            final String source = read(JAVA + file);
            assertFalse(file, source.contains("GroupModeration"));
            assertFalse(file, source.contains(GroupModeration.PREFS_NAME));
        }
    }

    @Test
    public void what_the_app_does_for_the_moderation()
    {
        assertTrue(method("GroupModeration.java", "public void apply(").contains(
                "for(finalcom.zoffcc.applications.sorm.GroupMessagegm:GroupModerationRows.taken(groupId,entry,moment))"
                + "{HelperMessageDelete.deleteGroupMessageHere(gm);}"));
        assertEquals("{GroupListHolder.leave_group(groupId);}", method("GroupModeration.java", "public void leave("));
        assertInOrder(method("GroupModeration.java", "public boolean remove("),
                      "finalintresult=MainActivity.tox_group_mod_kick_peer(groupNumber,peerId);",
                      "if(result<0){returnfalse;}", "HelperGroup.forget_group_member_we_removed(groupId,key);");
        assertTrue(method("GroupModeration.java", "public int memberRole(").contains(
                "finalintrole=AirGroupPanel.roleOf(groupId,groupNumber,key,true);"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
