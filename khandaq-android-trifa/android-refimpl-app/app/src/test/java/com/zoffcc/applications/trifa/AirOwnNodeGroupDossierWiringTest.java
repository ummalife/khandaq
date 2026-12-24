package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (UX-1, NET-01): the wiring of a group's dossier with our own node, read from the sources: AirGroupPanel.read
 * reads the group with our node, and the dossier says its state (AirOwnNodeGroupDossierTest plays the words). Plain
 * JUnit on the sources, so that it runs on the code before the change too.
 */
public class AirOwnNodeGroupDossierWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_group_is_read_with_our_node_and_its_dossier_says_it()
    {
        final String panel = ChatPinsTest.read(JAVA + "AirGroupPanel.java");
        final String read = ChatPinsTest.bare(ChatPinsTest.body(panel, "static Snapshot read(final String groupId)"));
        final int own = read.indexOf("finalAirModel.NetworkStateownNode=AirNetworkActivity.stateNow();");
        final int known = read.indexOf("finalbooleanpresenceKnown=connected&&AirConversationModel.nodeOnline(ownNode);");
        assertTrue(own > 0);
        assertTrue(known > own);
        // The presence of the group, its members and you go by our node; its privacy and roles by toxcore's word.
        assertTrue(read.contains("GroupMemberCounts.of(AirGroupModel.privacyToShow(toxPrivacy,connected,"
                                 + "HelperGroup.stored_group_privacy(groupId)),presenceKnown,"));
        // KHANDAQ (GRP-10): the snapshot also carries the line of 9.4 (AirGroupPanel.waitingInviter).
        assertTrue(read.contains("finalSnapshotsnapshot=newSnapshot(groupId,title,counts,right,ownNode,connected);"));
        // The poll of an open dossier reads the group again when our node changes (task 19A, PWR-02).
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "static String quickLook("))
                              .contains("newStringBuilder().append(AirNetworkActivity.stateNow())"));
        // KHANDAQ (GRP-19): a group left says so first (GroupSettingsMenuVectorsTest), KHANDAQ (GRP-33) in the
        // words of why we are out of it (GroupModerationWiringTest).
        assertEquals("{if(s.left){returncontext.getString(s.leftWords);}"
                     + "returnAirConversationModel.nodeOnline(s.ownNode)?headerText(context,s.reach)"
                     + ":context.getString(AirNetworkActivity.titleOf(s.ownNode));}",
                     ChatPinsTest.bare(ChatPinsTest.body(panel, "static String headerLine(")));

        final String dossier = ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java");
        final String show = ChatPinsTest.bare(ChatPinsTest.body(dossier, "private void show(final State s)"));
        assertTrue(show.contains("counts.setText(AirGroupPanel.headerLine(this,s.group));"));
        assertFalse(show.contains("headerText("));
        final String members = ChatPinsTest.bare(ChatPinsTest.body(dossier, "private void showMembers()"));
        assertTrue(members.contains("note=noteText(this,s.group);"));
        // KHANDAQ (redesign v2, W4): on Members, under the rows, as the kit's note.
        assertTrue(members.contains("finalStringheading=membersTitle(this,s.group,members.size(),writes);"
                                    + "setText(membersHeading,heading);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(dossier, "static String membersTitle(")).contains(
                "context.getString(writes&&AirConversationModel.nodeOnline(group.ownNode)"
                + "?R.string.air_group_who_gets_now:R.string.air_group_members);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(dossier, "private static State read(final String groupId)"))
                              .contains("AirGroupModel.privacyToShow(toxPrivacy,group.groupConnected,storedPrivacy,unsynced);"));
        final String note = ChatPinsTest.bare(ChatPinsTest.body(dossier, "static String noteText("));
        assertTrue(note.startsWith("{finalAirConversationModel.ComposeHintownNode="
                                   + "AirConversationModel.ComposeHint.ownNode(group.ownNode);"
                                   + "if(ownNode!=null){returncontext.getString(AirChatPanel.ownNodeText(ownNode));}"));
    }
}
