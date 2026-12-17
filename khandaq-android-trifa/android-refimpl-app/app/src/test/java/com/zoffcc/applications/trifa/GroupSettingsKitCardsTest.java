package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, W4, the kit's groupSettings): the group settings in the kit's cards and order: the group's card
 * (it opens Members) with Invite; your name and the group's name on one card, each a label over its value; the options
 * on one card, what each means under it; Notifications as a switch; the timer of your own messages; Leave the group.
 * Every change still lands as it is made, so there is no Save at the foot (kit-only).
 */
public class GroupSettingsKitCardsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String settings()
    {
        return ChatPinsTest.read(JAVA + "GroupInfoActivity.java");
    }

    private static String body(final String signature)
    {
        return ChatPinsTest.bare(ChatPinsTest.body(settings(), signature));
    }

    @Test
    public void the_cards_stand_in_the_kits_order()
    {
        ChatPinsTest.assertInOrder(body("private void build(final State s)"),
                                   "buildGroupCard(s);", "buildPhoto(s);", "buildNames(s);",
                                   "finalCardoptions=newCard();", "buildJoin(s,options);", "buildWrite(s,options);",
                                   "buildPasswordAndLimit(s,options);", "buildHistory(s,options);",
                                   "buildTopicLock(s,options);", "options.addTo(this,column);",
                                   "buildNotifications(s);", "buildAutoDelete(s);", "buildLeave(s);");
        // One plate of the rows, then what stands under it.
        final String card = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "GroupInfoActivity.java"));
        assertTrue(card.contains("parts.add(AirScreenKit.plateOf(context,rows.toArray(newView[0])));"
                                 + "}parts.addAll(under);AirScreenKit.addSection(column,null,null,"
                                 + "parts.toArray(newView[0]));"));
    }

    @Test
    public void the_group_card_opens_members_and_invites()
    {
        final String card = body("private void buildGroupCard(final State s)");
        assertTrue(card.contains("row.addView(AirScreenKit.rowChevron(this));row.setOnClickListener(v->openMembers());"));
        assertTrue(card.contains("invite=newAirSettingRow(this,getString(R.string.air_group_invite),true)"
                                 + ".icon(R.drawable.kq_ic_user_plus);"));
        assertTrue(card.contains("if(!s.left){"));
        assertTrue(card.contains("AirScreenKit.addSection(column,null,null,AirScreenKit.plateOf(this,row,invite),"
                                 + "inviteNote);"));
        final String show = body("private void showGroupCard(final State s)");
        assertTrue(show.contains("finalCharSequenceline=AirGroupPanel.liveHeaderLine(this,group);"));
        assertTrue(show.contains("AirGroupPhoto.showOnTile(this,groupTile,groupId,group.title,s.photo);"));
        // Members opened this screen: back to them, not a second Members.
        assertTrue(body("private void openMembers()").contains(
                "if(getIntent().getBooleanExtra(EXTRA_FROM_MEMBERS,false)){finish();return;}"
                + "AirGroupDossierActivity.openMembers(this,groupId,true);"));
        assertTrue(body("private void invite()").contains("GroupInvite.start(this,groupId,s.group.members,worker(),main,"));
        assertTrue(ChatPinsTest.bare(settings()).contains(
                "GroupInvite.picked(requestCode,resultCode,data,groupId,worker(),main,this::sayAtInvite,"));
        // The dossier invites the same way.
        final String dossier = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"));
        assertTrue(dossier.contains("GroupInvite.start(this,groupId,s.group.members,worker(),main,"));
        assertFalse(dossier.contains("anyoneToInvite("));
    }

    @Test
    public void the_names_are_one_card_of_labels_over_values()
    {
        final String names = body("private void buildNames(final State s)");
        assertTrue(names.contains("newAirSettingRow(this,nameTitle,s.live).labelOver(shownName);"));
        assertTrue(names.contains("newAirSettingRow(this,topicTitle,topicOpens).labelOver(topicValue);"));
        assertTrue(names.contains("AirScreenKit.addSection(column,null,getString(R.string.air_gs_self_name_note)+\"\"+"
                                  + "getString(note),AirScreenKit.plateOf(this,name,topic));"));
        final String row = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirSettingRow.java"));
        assertTrue(row.contains("TextViewCompat.setTextAppearance(title,R.style.TextAppearance_KQ_Caption);"
                                + "title.setTextColor(AirUi.color(getContext(),R.color.kq_ink_2));"
                                + "TextViewCompat.setTextAppearance(detail,R.style.TextAppearance_KQ_Body);"
                                + "detail.setTextColor(AirUi.color(getContext(),R.color.kq_ink));returndetail(valueText);"));
    }

    @Test
    public void notifications_is_a_switch_on_or_muted_for_good()
    {
        final String build = body("private void buildNotifications(final State s)");
        assertTrue(build.startsWith("{if(s.left){return;}"));
        assertTrue(build.contains("row.withSwitch(!ChatMute.isMutedNow(s.mutedUntil),(button,checked)->"
                                  + "setNotifications(checked));"));
        final String set = body("private void setNotifications(final boolean on)");
        assertTrue(set.contains("finallongmutedUntil=on?0L:ChatMute.FOREVER;"));
        assertTrue(set.contains("ChatMuteStore.setAsync(ChatMuteStore.Kind.GROUP,id,mutedUntil,"));
        final String show = body("private void showNotifications(final long mutedUntil)");
        assertTrue(show.contains("notificationsRow.detail(muted&&!ChatMute.isForever(mutedUntil)"
                                 + "?ChatMuteMenu.stateText(this,mutedUntil,ChatSound.DEFAULT,now):null);"));
        assertTrue(show.contains("getString(muted?R.string.air_group_muted_note:R.string.air_group_unmuted_note)"));
        // Read off the main thread with the rest.
        assertTrue(body("private static State read(final String groupId, final boolean ensure)").contains(
                "ask(\"muted\",()->ChatMuteStore.read(ChatMuteStore.Kind.GROUP,groupId));"));
    }

    @Test
    public void leave_asks_as_the_dossier_and_closes_the_group_down_to_the_list()
    {
        final String build = body("private void buildLeave(final State s)");
        assertTrue(build.contains("if(GroupLeaveSteps.dossierEnd(GroupLeaveSteps.State.listed(s.left))"
                                  + "!=GroupLeaveSteps.DossierEnd.LEAVE){return;}"));
        assertTrue(build.contains("leave.setTextColor(AirUi.color(this,R.color.kq_danger));"));
        assertTrue(build.contains("AirScreenKit.addSection(column,null,getString(R.string.air_group_leave_note),leave);"));
        assertTrue(body("private void askLeave()").contains(
                "GroupListHolder.ask_leave(this,groupId,title,s.privacy==PRIVACY_PRIVATE,()->{"
                + "AirRepository.requestRefresh();finishLeft();});"));
        assertTrue(body("private void finishLeft()").contains(
                "setResult(RESULT_OK,newIntent().putExtra(AirGroupDossierActivity.EXTRA_ACTION,"
                + "AirGroupDossierActivity.ACTION_LEFT)"));
        // A Leave from Members above comes down the same way.
        assertTrue(ChatPinsTest.bare(settings()).contains(
                "if(requestCode==AirGroupDossierActivity.REQUEST_CODE&&resultCode==RESULT_OK&&data!=null"
                + "&&AirGroupDossierActivity.ACTION_LEFT.equals(data.getStringExtra(AirGroupDossierActivity.EXTRA_ACTION)))"
                + "{finishLeft();return;}"));
    }
}
