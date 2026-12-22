package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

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
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md): where the app hands a group's hidden member list to GroupHiddenList
 * and asks it: both packet paths after the photo and before the mute check (rule 12), the peer join (rule 14), the
 * service lines of rule 23 and the line of rule 26, the state gone with its group (rule 28) and with a profile
 * imported over this one, never in a backup (rule 29); the list, its search and its note (rules 18 to 20), the
 * @mentions (rule 21), Add to contacts and the key typed or pasted (rule 22), and the switch (rule 25).
 */
public class GroupHiddenListWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String method(final String file, final String signature)
    {
        return bare(body(read(JAVA + file), signature));
    }

    @Test
    public void both_packet_paths_hand_the_state_on_after_the_photo_and_before_the_mute_check()
    {
        final String photo = "if(GroupPhotos.isOurs(data,length)){"
                             + "GroupPhotos.onPacket(group_number,peer_id,data,length);return;}";
        final String ours = "if(GroupHiddenList.isOurs(data,length)){"
                            + "GroupHiddenList.onPacket(group_number,peer_id,data,length);return;}";
        final String group = method("MainActivity.java",
                                    "static void android_tox_callback_group_custom_packet_cb_method(");
        assertInOrder(group, "if(HelperGroup.is_group_leave_pending(group_number)){return;}", photo, ours,
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))");
        final String member = method("MainActivity.java",
                                     "static void android_tox_callback_group_custom_private_packet_cb_method(");
        assertInOrder(member, "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "if(res==peer_id){return;}", photo, ours,
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))", "finallonghead");
        assertInOrder(method("MainActivity.java", "static void android_tox_callback_group_peer_join_cb_method("),
                      "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "OnlineAskSender.memberJoined(group_number,peer_id);",
                      "GroupHiddenList.onPeerJoined(group_number,peer_id);");
        assertEquals("the two paths alone", 2,
                     count(bare(read(JAVA + "MainActivity.java")), "GroupHiddenList.onPacket("));
    }

    @Test
    public void the_lines_naming_another_member_wait_for_the_list_and_ours_never_do()
    {
        final String hiddenFromUs = "if(!GroupHiddenList.writesPeerLines(group_identifier)){return;}";
        assertInOrder(method("HelperGroup.java", "static void notify_group_peer_joined("),
                      "if(!should_show_group_system_messages(group_identifier)){return;}", hiddenFromUs,
                      "formatGroupPeerJoinedMessage(group_number,peer_id)");
        assertInOrder(method("HelperGroup.java", "static void notify_group_peer_exit("),
                      "if(!should_show_group_system_messages(group_identifier)){return;}", hiddenFromUs,
                      "formatGroupPeerLeftMessage(group_number,group_identifier,peer_id,exit_type,exit_peer_pubkey)");
        assertInOrder(method("HelperGroup.java", "static void notify_group_peer_name_changed("),
                      "if(!should_show_group_system_messages(group_identifier)){return;}", hiddenFromUs,
                      "formatGroupPeerRenamedMessage(group_number,peer_id)");
        assertTrue(method("HelperGroup.java", "static void on_group_leave_notice(").contains(
                "finalStringleft_message=should_show_group_system_messages(group_identifier)"
                + "&&GroupHiddenList.writesPeerLines(group_identifier)?formatGroupPeerLeftMessage("));
        // A new role: about another member, the list decides; about ourselves, the line is written whatever it says.
        assertTrue(method("MainActivity.java", "static void android_tox_callback_group_moderation_cb_method(")
                           .contains("if(GroupHiddenList.writesRoleLine(group_identifier,target_peer_id=="
                                     + "tox_group_self_get_peer_id(group_number),target_role)){"
                                     + "add_system_message_to_group_chat(group_identifier,HelperGroup.group_role_line("
                                     + "group_number,target_peer_id,a_Tox_Group_Mod_Event));}"));
        // The lines of the photo and of the list itself are written whatever the list (rules 23 and 26).
        assertFalse(method("HelperGroup.java", "static void add_group_photo_line(").contains("GroupHiddenList"));
        assertFalse(method("HelperGroup.java", "static void add_group_hidden_list_line(").contains("GroupHiddenList"));
    }

    @Test
    public void a_change_of_the_list_says_its_line()
    {
        assertInOrder(method("HelperGroup.java", "static void add_group_hidden_list_line("),
                      "finallongpeer=peer_id>=0?peer_id:MainActivity.tox_group_self_get_peer_id(group_number);",
                      "add_system_message_to_group_chat(group_identifier,group_member_line(",
                      "hidden?GroupSystemLine.Kind.LIST_HIDDEN:GroupSystemLine.Kind.LIST_SHOWN");
        assertEquals(R.string.group_sys_peer_hid_list, GroupSystemLine.Kind.LIST_HIDDEN.words);
        assertEquals(R.string.group_sys_peer_showed_list, GroupSystemLine.Kind.LIST_SHOWN.words);
        assertTrue(method("GroupHiddenList.java", "public void line(").contains(
                "HelperGroup.add_group_hidden_list_line(groupId,groupNumber,peerId,hidden);"));
    }

    @Test
    public void the_state_goes_with_a_group_deleted_and_with_every_group_and_never_into_a_backup()
    {
        assertInOrder(method("HelperGroup.java", "static void delete_group(final String group_identifier)"),
                      "GroupPhotos.groupGone(group_identifier);", "GroupHiddenList.groupGone(group_identifier);");
        assertEquals(1, count(bare(read(JAVA + "HelperGroup.java")), "GroupHiddenList.groupGone("));
        // Leave and keep the history keeps it (rule 4).
        assertFalse(method("GroupListHolder.java", "static void leave_group(final String group_identifier)")
                            .contains("GroupHiddenList"));
        assertInOrder(bare(read(JAVA + "HelperGeneric.java")), "GroupPhotos.everythingGone();",
                      "GroupHiddenList.everythingGone();");
        final List<String> backup = Arrays.asList("AndroidBackupSource.java", "AndroidBackupImport.java",
                                                  "BackupContent.java", "BackupExport.java", "BackupV2.java",
                                                  "BackupHelper.java", "BackupSpill.java");
        for (final String file : backup)
        {
            final String source = read(JAVA + file);
            assertFalse(file, source.contains("GroupHiddenList"));
            assertFalse(file, source.contains(GroupHiddenList.PREFS_NAME));
        }
        // Nor in Android's own: its preferences stay out of every backup and transfer.
        final String rules = bare(read("src/main/res/xml/data_extraction_rules.xml"));
        assertEquals(2, count(rules, "<excludedomain=\"sharedpref\"/>"));
    }

    @Test
    public void the_screens_ask_the_list()
    {
        final String read = method("AirGroupPanel.java", "static Snapshot read(");
        assertInOrder(read, "finalbooleanlistHidden=GroupHiddenList.hiddenFrom(groupId,selfRole);",
                      "if(listHidden){", "roleOf(groupId,groupNum,display.pubkey,true)",
                      "managers.add(display.pubkey.trim().toUpperCase(java.util.Locale.ROOT));",
                      "snapshot.listHidden=listHidden;snapshot.managers=managers;snapshot.photo=photoOf(groupId);");
        // Members: the rows, the search and its threshold over what is shown; the numbers over every member.
        final String members = method("AirGroupDossierActivity.java", "private void showMembers(");
        assertInOrder(members, "finalList<AirGroupModel.Member>listed=listedMembers(s.group,members);",
                      "searchOffered=AirGroupModel.offersSearch(listed.size(),searchOffered);",
                      "listedMembers(s.group,AirGroupModel.filtered(s.group.counts.current,words))",
                      "listedMembers(s.group,AirGroupModel.filtered(s.group.counts.old,words))",
                      "othersHidden.setVisibility(listed.size()<members.size()?View.VISIBLE:View.GONE);");
        assertTrue(members.contains("members.size()"));
        final String dossier = bare(read(JAVA + "AirGroupDossierActivity.java"));
        assertTrue(dossier.contains("GroupHiddenList.addListener(hiddenListChanged);"));
        assertTrue(dossier.contains("GroupHiddenList.removeListener(hiddenListChanged);"));
        // The @mentions: of what they offer today, the founder, the moderators and the authors.
        assertTrue(method("GroupMentionInputController.java", "void showGroup(").contains(
                "managers=group.listHidden?group.managers:Collections.emptySet();"));
        assertInOrder(bare(read(JAVA + "GroupMentionInputController.java")),
                      "matchingMembers(all,handles,query,member->isOnline(now,member));",
                      "if(GroupHiddenList.hiddenFrom(groupId)){filtered=mentionable(filtered,managers,"
                      + "GroupHiddenList.authors(groupId));}");
        final String panel = bare(read(JAVA + "AirGroupPanel.java"));
        assertTrue(panel.contains("GroupHiddenList.addListener(hiddenListListener);"));
        assertTrue(panel.contains("GroupHiddenList.removeListener(hiddenListListener);"));
    }

    @Test
    public void add_to_contacts_and_the_key_of_a_member_the_list_hides()
    {
        assertTrue(method("AirGroupMemberChoices.java", "static List<Choice> sheet(").contains(
                "elseif(m.key&&!m.hiddenByList){choices.add(Choice.ADD_FRIEND);}"));
        // The menu itself, the overload with what runs after a change.
        assertInOrder(bare(body(read(JAVA + "GroupMemberActions.java"),
                                "final String display_name, @Nullable final Runnable after)")),
                      "member.hiddenByList=GroupHiddenList.hidesMember(group_id,group_num,self_role,peer_pubkey);",
                      "AirGroupMemberChoices.sheet(member)");
        final String page = bare(read(JAVA + "GroupPeerInfoActivity.java"));
        assertInOrder(page, "hiddenByList=!self&&GroupHiddenList.hidesMember(groupId,groupNum,selfRole,peerKey);",
                      "facts.hiddenByList=hiddenByList;");
        assertTrue(page.contains("keyNote.setText(s.facts.hiddenByList?R.string.air_group_member_key_note_alone"
                                 + ":R.string.air_group_member_key_note);"));
        // A key typed or pasted: the member it hides is not found, so no request through the group is offered.
        assertInOrder(method("GroupContactExchange.java", "static AirNewContactModel.GroupMember findMember("),
                      "if(GroupHiddenList.hidesMember(gid,group.getValue(),"
                      + "MainActivity.tox_group_self_get_role(group.getValue()),key)){continue;}",
                      "if(get_group_peernum_from_peer_pubkey(gid,key)>=0)", "for(finalStringgid:notThere)");
        // The role last known: toxcore's, else the one stored here.
        assertTrue(method("GroupHiddenList.java", "static boolean hidesMember(").contains(
                "AirGroupPanel.roleOf(groupId,groupNumber,memberKey,true)"));
    }

    @Test
    public void the_switch_stands_in_the_options_after_the_history()
    {
        final String info = bare(read(JAVA + "GroupInfoActivity.java"));
        assertInOrder(info, "buildHistory(s,options);", "buildHiddenList(s,options);", "buildTopicLock(s,options);");
        assertTrue(info.contains("GroupHiddenList.addListener(hiddenListChanged);"));
        assertTrue(info.contains("GroupHiddenList.removeListener(hiddenListChanged);"));
        final String build = method("GroupInfoActivity.java", "private void buildHiddenList(");
        assertInOrder(build, "if(!s.listEditable&&!s.listOff){return;}",
                      "hiddenListSwitch=row.withSwitch(s.listHidden,", "if(!s.listEditable){offRow(row,title);}",
                      "card.under(AirScreenKit.note(this,getString(R.string.air_hidden_list_note)));",
                      "R.string.air_hidden_list_offline");
        assertTrue(method("GroupInfoActivity.java", "private void setHiddenList(").contains(
                "GroupHiddenList.set(id,hidden)==GroupHiddenList.Result.DONE"));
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
