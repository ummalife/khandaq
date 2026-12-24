package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md sections 2, 9 and 10.2): where the screens meet a group's moderation,
 * pinned on the sources: a manager's Delete opens the sheet in place of today's question; the sheet's boxes, Continue
 * and Cancel, and the mail of Report written before anything goes; Ban, Unban and the founder's items on the member's
 * sheet and page; the row Banned in the group's settings and its list; the founder's packets where a friend's packet
 * 162 is read, and its word gone with a group left and with the last session. No screen makes a moderation on its own
 * thread: they all go through GroupModerationSheet's worker.
 */
public class GroupModerationScreensTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_managers_delete_opens_the_sheet_in_place_of_todays_question()
    {
        final String scope = bare(body(read(JAVA + "ToolbarActionMode.java"),
                                       "private void showDeleteScopeForGroup("));
        assertInOrder(scope, "if(GroupModerationSheet.open(context,chosen,rows_chosen,end,cancelled)){return;}",
                      "finalint[]choices=HelperMessageDelete.groupDeleteChoices(");
    }

    @Test
    public void the_sheet_shows_its_boxes_in_their_order_with_continue_in_the_danger_colour_and_cancel()
    {
        final String open = bare(body(read(JAVA + "GroupModerationSheet.java"), "static boolean open("));
        assertInOrder(open, "finalOfferoffer=offer(GroupModeration.here(",
                      "AirSheet.create(context,",
                      "R.string.air_group_moderation_more_actions",
                      "R.string.chat_report_action",
                      "R.string.air_group_moderation_delete_all_from",
                      "R.string.air_group_moderation_ban_who",
                      "R.string.air_group_make_observer",
                      "sheet.verbThen(context.getString(R.string.air_group_moderation_continue),true,",
                      "sheet.cancel(cancelled);",
                      "sheet.dialog.setOnCancelListener(d->cancelled.run());");
        // Make observer goes off and grey while Ban is on (rule 7).
        assertTrue(open.contains("ticks.setBan(checked);"));
        // The mail of Report has the message as it was: written at Continue, before anything is deleted (rule 7).
        final String go = bare(body(read(JAVA + "GroupModerationSheet.java"), "private static void go("));
        assertInOrder(go, "HelperMessageReport.groupReportMail(context,offer.chosen)", "proceed(context,offer,ticks,");
    }

    @Test
    public void report_writes_its_mail_apart_from_opening_it()
    {
        final String report = read(JAVA + "HelperMessageReport.java");
        assertTrue(bare(body(report, "static void reportSelectedGroupMessage("))
                           .contains("openMail(context,groupReportMail(context,m));"));
        assertTrue(bare(body(report, "static Intent groupReportMail(")).contains("returnmail;"));
        assertTrue(bare(body(report, "static void openMail(")).contains("context.startActivity(mail);"));
    }

    @Test
    public void the_members_sheet_and_page_read_the_ban_and_the_founders_word_and_run_their_items()
    {
        final String facts = "member.connected=here!=null&&here.connected;"
                             + "member.banned=GroupModeration.banned(group_id,peer_pubkey);"
                             + "member.founderWord=GroupFounderWord.stands(group_id);";
        final String actions = bare(read(JAVA + "GroupMemberActions.java"));
        assertTrue(actions.contains("finalGroupModeration.Herehere=GroupModeration.here(group_id);" + facts));
        assertTrue(actions.contains("if(choice==AirGroupMemberChoices.Choice.KICK||choice==AirGroupMemberChoices"
                                    + ".Choice.BAN){row.danger();}"));
        assertTrue(actions.contains("caseBAN:confirmBan(context,group_id,peer_pubkey,display_name,after);break;"
                                    + "caseUNBAN:confirmUnban(context,group_id,peer_pubkey,display_name,after);break;"
                                    + "caseFOUNDER_MAKE_MODERATOR:caseFOUNDER_MAKE_MEMBER:"
                                    + "askFounder(context,choice,group_id,peer_pubkey,display_name,after);break;"));
        final String source = read(JAVA + "GroupMemberActions.java");
        final String ban = bare(body(source, "private static void confirmBan("));
        assertInOrder(ban, "AirQuestion.ask(context,context.getString(R.string.air_group_moderation_ban_question,"
                           + "NameRules.isolate(display_name)),"
                           + "context.getString(R.string.air_group_moderation_ban_message),"
                           + "context.getString(R.string.air_group_moderation_ban),true,",
                      "GroupModerationSheet.moderateThen(group_id,newGroupModeration.Action().ban(peer_pubkey),");
        final String unban = bare(body(source, "private static void confirmUnban("));
        assertInOrder(unban, "AirQuestion.ask(context,context.getString(R.string.air_group_moderation_unban_question,"
                             + "NameRules.isolate(display_name)),null,"
                             + "context.getString(R.string.air_group_moderation_unban),false,",
                      "GroupModerationSheet.moderateThen(group_id,newGroupModeration.Action().unban(peer_pubkey),");
        // The founder's items are asked once, as a change of role is, then of the founder's contact (rule 52).
        final String founder = bare(body(source, "private static void askFounder("));
        assertInOrder(founder, "askChange(context,display_name,action,()->GroupFounderWord.ask(group_id,peer_pubkey,"
                               + "role,");

        final String page = bare(read(JAVA + "GroupPeerInfoActivity.java"));
        assertTrue(page.contains("finalGroupModeration.Herehere=GroupModeration.here(groupId);"
                                 + facts.replace("member.", "facts.").replace("group_id", "groupId")
                                        .replace("peer_pubkey", "peerKey")));
        assertTrue(page.contains("elseif(choice==AirGroupMemberChoices.Choice.BAN||choice==AirGroupMemberChoices"
                                 + ".Choice.UNBAN||AirGroupMemberChoices.founderRole(choice)!=AirGroupModel"
                                 + ".ROLE_UNKNOWN){if(choice==AirGroupMemberChoices.Choice.BAN){row.danger();}"));
    }

    @Test
    public void the_groups_settings_show_banned_to_a_manager_and_open_its_list()
    {
        final String settings = bare(read(JAVA + "GroupInfoActivity.java"));
        assertTrue(settings.contains("buildTopicLock(s,options);buildBans(s,options);options.addTo(this,column);"));
        assertTrue(settings.contains("&&bans==other.bans"));
        assertTrue(settings.contains("GroupModerationRules.banListRow(s.selfRole,GroupModeration.bans(groupId)"
                                     + ".size())"));
        assertTrue(settings.contains("GroupModeration.addListener(moderationChanged);"));
        assertTrue(settings.contains("GroupModeration.removeListener(moderationChanged);"));
        final String bans = bare(body(read(JAVA + "GroupInfoActivity.java"), "private void buildBans("));
        assertInOrder(bans, "if(s.bans<=0){return;}",
                      "newAirSettingRow(this,getString(R.string.air_group_moderation_banned_list),true);",
                      "row.setValue(AirUi.countText(this,s.bans));",
                      "AirGroupBansActivity.open(this,groupId)");

        assertTrue(bare(read("src/main/AndroidManifest.xml")).contains(
                "<activityandroid:name=\"com.zoffcc.applications.trifa.AirGroupBansActivity\"android:configChanges="
                + "\"screenSize|locale|touchscreen|navigation|orientation|keyboard|keyboardHidden\"android:exported="
                + "\"false\"android:theme=\"@style/AppTheme\"/>"));
        final String list = bare(read(JAVA + "AirGroupBansActivity.java"));
        assertTrue(list.contains("returnR.string.air_group_moderation_banned_list;"));
        assertTrue(list.contains("R.string.air_group_moderation_no_one_banned"));
        assertTrue(list.contains("GroupModerationSheet.moderateThen(groupId,newGroupModeration.Action().unban("));
        assertTrue(list.contains("GroupModeration.addListener(this);"));
        assertTrue(list.contains("GroupModeration.removeListener(this);"));
    }

    @Test
    public void a_friends_packet_162_goes_to_member_proof_then_to_the_founders_word_then_to_the_invitations()
    {
        final String dispatch = bare(body(read(JAVA + "GroupInviteMembers.java"),
                                          "static void onPacket(final long friendNumber, @Nullable final byte[] "));
        assertInOrder(dispatch, "if(GroupMemberProof.onPacket(friendNumber,data,length)){return;}",
                      "if(GroupFounderWord.onPacket(friendNumber,data,length)){return;}",
                      "onPacket(GROUPS,friendNumber,data,length,");
    }

    @Test
    public void the_founders_word_goes_with_a_group_left_and_with_the_last_session()
    {
        final String leave = bare(body(read(JAVA + "HelperGroup.java"),
                                       "static void leave_group_with_notice(final long group_num, final String "));
        assertInOrder(leave, "clear_pending_friend_assisted_join(tox_group_by_groupnum__wrapper(group_num));",
                      "GroupFounderWord.groupGone(tox_group_by_groupnum__wrapper(group_num));",
                      "GroupPeerKeys.leaveNoticePacket();");
        // Before the line of the members' contacts, which AirMemberContactsWiringTest pins right before the session.
        assertInOrder(bare(read(JAVA + "TrifaToxService.java")), "GroupFounderWord.forgetAll();",
                      "AirMemberContacts.forgetAll();tox_session_number.incrementAndGet();");
    }

    /**
     * Only the sheet's worker makes a moderation of the screens and the removal of its ban (rule 8, step 3): never
     * their main thread.
     */
    @Test
    public void no_screen_makes_a_moderation_but_through_the_sheets_worker()
    {
        assertEquals(Collections.singletonList("GroupModerationSheet.java"), callers("GroupModeration.moderate("));
        assertEquals(Collections.singletonList("GroupModerationSheet.java"),
                     callers("GroupModeration.removeTheBanned("));
        final String sheet = bare(read(JAVA + "GroupModerationSheet.java"));
        assertEquals(1, sheet.split("GroupModeration\\.moderate\\(", -1).length - 1);
        assertTrue(sheet.contains("WORK.execute(()->{finalGroupModeration.Resultresult=GroupModeration.moderate("));
        assertTrue(onTheWorker(sheet, "GroupModeration.moderate("));
        assertTrue(onTheWorker(sheet, "GroupModeration.removeTheBanned("));
        assertFalse(bare(read(JAVA + "GroupMemberActions.java")).contains("GroupModeration.moderate("));
    }

    /**
     * Rule 8 in its order on the screen: the sheet hands ours to today's task of Delete for everyone with what follows
     * them, the removal of the ban on the worker; the task runs it on the main thread once each of them was deleted
     * here and went or could not, past what it says, and at once when it could not start.
     */
    @Test
    public void ours_of_the_sheet_go_by_todays_task_and_what_follows_waits_for_its_end()
    {
        final String sheet = read(JAVA + "GroupModerationSheet.java");
        final String proceed = bare(body(sheet, "static void proceed("));
        assertInOrder(proceed, "moderateThen(offer.groupId,action,false,result->{",
                      "finalRunnableremoval=()->removeThen(offer.groupId,action,"
                      + "()->rest(context,offer,ticks,name,steps));",
                      "if(offer.own.isEmpty()){removal.run();}else{steps.deleteOwn(offer.own,removal);}");
        assertTrue(bare(sheet).contains(
                "WORK.execute(()->{GroupModeration.removeTheBanned(groupId,action);MAIN.post(then);});"));
        assertTrue(bare(body(sheet, "private static void go(")).contains(
                "HelperConference.delete_selected_group_messages(context,true,\"deletingMessages...\",true,then);"));

        final String start = bare(body(read(JAVA + "HelperConference.java"), "@Nullable final Runnable after)"));
        assertInOrder(start, "dialog_text,for_everyone,after).execute();", "catch(Exceptione){",
                      "if(after!=null){after.run();}");
        final String task = body(read(JAVA + "MainActivity.java"),
                                 "static class delete_selected_group_messages_asynchtask");
        assertTrue(bare(task).contains("this(c,progressDialog2,update_group_message_list,dialog_text,for_everyone,"
                                       + "null);"));
        assertTrue(bare(task).contains("this.for_everyone=for_everyone;this.after=after;"));
        // Each row's failure is its own: the task goes on to the next one, then to its end.
        assertInOrder(bare(body(task, "protected String doInBackground(Void... voids)")),
                      "HelperMessageDelete.sendOwnGroupDelete(m_to_delete);", "catch(Exceptionignored){}",
                      "catch(Exceptione2){", "returnnull;");
        assertInOrder(bare(body(task, "protected void onPostExecute(String result)")),
                      "selected_group_messages.clear();", "catch(Exceptione4){",
                      "if(after!=null){try{after.run();}catch(Exceptione5){");
    }

    /** The app's files other than GroupModeration.java that make {@code call}. */
    private static List<String> callers(final String call)
    {
        final List<String> callers = new ArrayList<>();
        final File[] files = folder().listFiles();
        assertTrue(files != null && files.length > 100);
        for (final File f : files)
        {
            if (f.getName().endsWith(".java") && !f.getName().equals("GroupModeration.java")
                && bare(read(JAVA + f.getName())).contains(call))
            {
                callers.add(f.getName());
            }
        }
        Collections.sort(callers);
        return callers;
    }

    /** Whether {@code code} makes {@code call} and each of them inside a task handed to the worker. */
    private static boolean onTheWorker(final String code, final String call)
    {
        final String task = "WORK.execute(()->{";
        int at = code.indexOf(call);
        if (at < 0)
        {
            return false;
        }
        while (at >= 0)
        {
            final int start = code.lastIndexOf(task, at);
            if (start < 0)
            {
                return false;
            }
            int depth = 0;
            for (int i = start + task.length() - 1; i < at; i++)
            {
                if (code.charAt(i) == '{')
                {
                    depth++;
                }
                else if (code.charAt(i) == '}' && --depth == 0)
                {
                    // The task closed before the call.
                    return false;
                }
            }
            at = code.indexOf(call, at + call.length());
        }
        return true;
    }

    private static File folder()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA);
            if (f.isDirectory())
            {
                return f;
            }
        }
        throw new AssertionError(JAVA + " not found");
    }
}
