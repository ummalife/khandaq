package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, W4): the members of a group on a screen of their own, as the kit's Members: the dossier's row
 * Members opens it; its bar says the counts under the title and has Invite and Group settings; its body is the members
 * as the dossier had them, their search from 20 and their note under the rows. A Leave from the group settings above
 * comes back through the dossier to the conversation.
 */
public class GroupMembersScreenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String dossier()
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"));
    }

    @Test
    public void the_dossier_has_a_row_that_opens_members()
    {
        final String s = dossier();
        assertTrue(s.contains("finalAirSettingRowmembers=newAirSettingRow(this,getString(R.string.air_group_members),true)"
                              + ".icon(R.drawable.kq_ic_users);"));
        assertTrue(s.contains("members.setOnClickListener(v->openMembers(this,groupId,false));"));
        assertTrue(s.contains("membersRow.setValue(AppDigits.integerFormat(AirUi.locale(this))"
                              + ".format(s.group.members.size()));"));
        // The rows of the members are no longer built on the dossier.
        final String build = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                                                 "private void build(final State s)"));
        assertTrue(build.startsWith("{column.removeAllViews();if(membersOnly){buildMembers();return;}"));
        assertFalse(build.contains("newAirMemberRows("));
    }

    @Test
    public void members_is_the_dossier_opened_for_them_with_its_bar()
    {
        final String s = dossier();
        assertTrue(s.contains("intent.putExtra(EXTRA_MEMBERS,true);"));
        assertTrue(s.contains("returngetIntent().getBooleanExtra(EXTRA_MEMBERS,false)?R.string.air_group_members"
                              + ":R.string.air_group_dossier_title;"));
        // Group settings at the very end, Invite before it (the first one added stands at the end).
        final String bar = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                                               "private void barOfMembers()"));
        assertTrue(bar.indexOf("addBarIcon(R.drawable.kq_ic_settings,R.string.air_group_settings,this::openSettings,"
                               + "R.id.air_members_settings);")
                   < bar.indexOf("invite=addBarIcon(R.drawable.kq_ic_user_plus,R.string.air_group_invite,this::invite,"
                                 + "R.id.air_members_invite);"));
        // The counts under the title, as the conversation's header says them.
        final String screen = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                                                  "private void showMembersScreen(final State s)"));
        // Who is online in the bar's online on a person's bars (task 56), in the theme's without.
        assertTrue(screen.contains("finalCharSequenceline=AirGroupPanel.liveHeaderLine(this,s.group,"
                                   + "AirBars.colour(this,AirBars.LIVE,R.color.kq_live));"));
        final String panel = ChatPinsTest.read(JAVA + "AirGroupPanel.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "static CharSequence liveHeaderLine(final Context "
                                                              + "context, final Snapshot s)"))
                               .equals("{returnliveHeaderLine(context,s,AirUi.color(context,R.color.kq_live));}"));
        final String live = ChatPinsTest.bare(ChatPinsTest.body(panel, "static CharSequence liveHeaderLine(final "
                                                                       + "Context context, final Snapshot s, "
                                                                       + "@ColorInt final int live)"));
        assertTrue(live.contains("finalStringheader=headerLine(context,s);"));
        assertTrue(live.contains("if(s.left||!AirConversationModel.nodeOnline(s.ownNode)){returnheader;}"));
        assertTrue(live.contains("returnliveCounts(s.reach.header(),membersText(context,s.reach),header,live);"));
        assertTrue(screen.contains("setBarSubtitle(line);"));
        assertTrue(screen.contains("invite.setVisibility(s.left?View.GONE:View.VISIBLE);"));
        assertTrue(screen.endsWith("showMembers();}"));
        final String base = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirScreenActivity.java"));
        assertTrue(base.contains("toolbar.setSubtitleTextAppearance(this,R.style.TextAppearance_KQ_Caption);"));
        // On a person's bars the bar's second ink (task 56, AirBarsTest).
        assertTrue(base.contains("toolbar.setSubtitleTextColor(AirBars.colour(this,AirBars.INK_2,R.color.kq_ink_2));"));
    }

    @Test
    public void the_members_are_the_search_the_rows_and_their_note_under_them()
    {
        final String build = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                                                 "private void buildMembers()"));
        // "The other members are hidden" right under the rows (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 18).
        assertTrue(build.contains("AirScreenKit.addSection(column,null,null,inviteNote,search,members,"
                                  + "othersHidden,membersHeading,membersNote,memberActionNote);"));
        assertTrue(build.contains("members.addView(currentRows.plate,AirScreenKit.matchWidth());"));
        assertTrue(build.contains("membersHeading=AirScreenKit.note(this,\"\");"));
        final String members = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                                                   "private void showMembers()"));
        assertTrue(members.contains("membersHeading.setVisibility(heading.equals(getString(R.string.air_group_members))"
                                    + "?View.GONE:View.VISIBLE);"));
    }

    @Test
    public void a_leave_above_closes_the_dossier_and_the_conversation()
    {
        final String s = dossier();
        assertTrue(s.contains("if((requestCode==REQUEST_CODE||requestCode==GroupInfoActivity.REQUEST_CODE)"
                              + "&&resultCode==RESULT_OK&&data!=null&&ACTION_LEFT.equals(data.getStringExtra(EXTRA_ACTION)))"
                              + "{finishWith(ACTION_LEFT);return;}"));
        final String settings = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                                                    "private void openSettings()"));
        assertTrue(settings.contains("if(membersOnly&&getIntent().getBooleanExtra(EXTRA_FROM_SETTINGS,false))"
                                     + "{finish();return;}"));
        assertTrue(settings.contains("startActivityForResult(intent,GroupInfoActivity.REQUEST_CODE,null);"));
    }
}
