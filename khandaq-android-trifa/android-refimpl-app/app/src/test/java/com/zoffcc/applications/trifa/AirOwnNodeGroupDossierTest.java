package com.zoffcc.applications.trifa;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * KHANDAQ (UX-1, NET-01; head-and-field, "Our own node is off or connecting"): while our own node is offline,
 * connecting or behind a restricted network, nothing of the members' presence is known. toxcore counts a group
 * connected, and its members online, for a while after the network goes, so the dossier of a group said "9 members,
 * 4 online now" and drew its members online under "No network". The group is read with our node now (AirGroupPanel.read):
 * nobody in it is online, you neither, and the dossier says the state of our node in place of the count, heads its
 * members "Members", as every client does (docs/MEMBERS.md), and says in its note over them the words under the field
 * of the chat, as iOS does (AirGroupMembers.counts, AirGroupReach).
 * The rule of the words is played here with the app's strings; the reading needs toxcore and the screen an activity, so
 * AirOwnNodeGroupDossierWiringTest reads their wiring from the sources, as AirOwnNodeListTest reads the person's dossier.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirOwnNodeGroupDossierTest
{
    private static final long NOW = 1_800_000_000_000L;

    @Test
    public void the_dossier_says_our_node_in_place_of_the_count_and_of_who_gets_a_message_now()
    {
        final Context context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        final String[][] words = {
                {"OFFLINE", "No network", "Waits in transit: this phone has no network. It will go on its own"},
                {"CONNECTING", "Connecting", "Waits in transit: the app is connecting. It will go on its own"},
                {"RESTRICTED", "No connection through this internet",
                        "Waits in transit: the app is connecting. It will go on its own"}};
        for (final String[] one : words)
        {
            final AirModel.NetworkState own = AirModel.NetworkState.valueOf(one[0]);
            // As AirGroupPanel.read gives it: the group not connected while our node is not online.
            final AirGroupPanel.Snapshot group = snapshot(own, false, true);
            assertEquals(own.name(), one[1], AirGroupPanel.headerLine(context, group));
            assertEquals(own.name(), one[2], AirGroupDossierActivity.noteText(context, group));
            // Nobody gets a message now: the list is headed as the members, as on every client (docs/MEMBERS.md).
            assertEquals(own.name(), "Members", AirGroupDossierActivity.membersTitle(context, group, 4, true));
            for (final AirGroupModel.Member member : group.members)
            {
                assertFalse(own + ": " + member.name + " is online", member.online);
            }
        }

        // Our node online: the note says who gets a message now, as before.
        for (final AirModel.NetworkState own : Arrays.asList(AirModel.NetworkState.DIRECT, AirModel.NetworkState.RELAY,
                                                             null))
        {
            final AirGroupPanel.Snapshot group = snapshot(own, true, true);
            assertEquals(String.valueOf(own),
                         "Online now: 2 of 3, not counting you. The others get messages when they come online.",
                         AirGroupDossierActivity.noteText(context, group));
            assertEquals(String.valueOf(own), "Who gets a message now",
                         AirGroupDossierActivity.membersTitle(context, group, 4, true));
            // Whoever may not write sees the members, our node on or off.
            assertEquals(String.valueOf(own), "Members", AirGroupDossierActivity.membersTitle(context, group, 4, false));
        }
        // A group toxcore does not have connected says so with our node online.
        assertEquals("No connection to the group: messages wait on this device and go once it connects",
                     AirGroupDossierActivity.noteText(context, snapshot(AirModel.NetworkState.DIRECT, false, true)));
    }

    /**
     * A group of four as AirGroupPanel.read gives it: you, Ann and Bob online in toxcore's list, Cy not; three
     * recipients. {@code presenceKnown}: the group connected and our node online.
     */
    private static AirGroupPanel.Snapshot snapshot(final AirModel.NetworkState own, final boolean presenceKnown,
                                                   final boolean groupConnected)
    {
        final List<AirGroupModel.Member> live = new ArrayList<>();
        live.add(member("02", "Ann", true));
        live.add(member("03", "Bob", true));
        live.add(member("04", "Cy", false));
        final GroupMemberCounts counts = GroupMemberCounts.of(
                AirGroupModel.PRIVACY_PRIVATE, presenceKnown, NOW, member("01", "Me", true), live,
                Collections.<AirGroupModel.Member>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), 4L);
        return new AirGroupPanel.Snapshot("0123456789ABCDEF", "Neighbours", counts, AirGroupModel.ComposeRight.WRITE,
                                          own, groupConnected);
    }

    private static AirGroupModel.Member member(final String key, final String name, final boolean online)
    {
        return new AirGroupModel.Member(String.join("", Collections.nCopies(32, key)), name, AirGroupModel.ROLE_USER,
                                        online, 0L, "01".equals(key));
    }
}
