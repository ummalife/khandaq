package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupPeerDB;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Counted;
import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Tox;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48; X-3, docs/GROUP-SETTINGS.md section 7, rules 2, 4 and 5): what needs a member in the group (Write
 * privately, a change of role, Remove, the founder's items) is offered, on their page and in their sheet, and goes on
 * once chosen, only while toxcore lists them: the member is among the peers toxcore lists by their key, as the rows of
 * the members read it. toxcore also has peers it has not confirmed yet, a member back in the group before their info
 * came, or one it dropped and has again at once at another number: its lookup by key finds them, its list does not
 * have them, and it refuses them a change of role as peers it does not have (gc_set_peer_role, -2).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class GroupMemberListedTest
{
    /** What a founder is offered of a member: Write privately is the page's field (GroupPeerInfoActivity.writesHere). */
    private static final List<AirGroupMemberChoices.Choice> IN_THE_GROUP = Arrays.asList(
            AirGroupMemberChoices.Choice.MAKE_MODERATOR, AirGroupMemberChoices.Choice.MAKE_OBSERVER,
            AirGroupMemberChoices.Choice.KICK);

    private final boolean started = TrifaToxService.is_tox_started;
    private final int selfConnection = TRIFAGlobals.global_self_connection_status;

    @Before
    public void setUp()
    {
        // Our own node is online, so what toxcore says of the members' presence counts (AirGroupPanel).
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_self_connection_status = selfConnection;
        TrifaToxService.is_tox_started = started;
        TrifaToxService.orma = null;
        Tox.COUNTED = null;
        Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_members_page_offers_what_needs_them_in_the_group_only_while_toxcore_lists_them() throws Exception
    {
        final Counted db = new Counted();
        final String group = GroupMemberPageLinkTest.group(db);
        Tox.SELF_ROLE = AirGroupModel.ROLE_FOUNDER;
        final String key = GroupPresenceCostTest.key(9);
        final AirGroupMemberChoices.Member listed = facts(GroupMemberPageLinkTest.read(group, key));
        assertTrue(GroupPeerInfoActivity.writesHere(listed));
        assertTrue(AirGroupMemberChoices.screen(listed).containsAll(IN_THE_GROUP));

        // toxcore drops them, still listed, and has them again at once at another number, not confirmed.
        Tox.dropping(9L);
        Tox.unconfirmed(90L, key);
        assertEquals(90L, MainActivity.tox_group_peer_by_public_key(Tox.group, key));
        assertEquals(HelperGroup.GROUP_PEER_NOT_LISTED, HelperGroup.group_peer_number_listed(Tox.group, key));
        final AirGroupMemberChoices.Member again = facts(GroupMemberPageLinkTest.read(group, key));
        assertFalse(GroupPeerInfoActivity.writesHere(again));
        assertNothingInTheGroup(AirGroupMemberChoices.screen(again));
    }

    @Test
    public void the_page_of_a_member_back_in_the_group_and_not_confirmed_yet_offers_only_what_their_key_allows()
            throws Exception
    {
        final Counted db = new Counted();
        final String group = GroupMemberPageLinkTest.group(db);
        Tox.SELF_ROLE = AirGroupModel.ROLE_FOUNDER;
        // A member of a row this device keeps, a member by its stored role, back in the group and not confirmed yet.
        final String away = GroupPresenceCostTest.key(71);
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = away;
        row.peer_name = "Yusuf";
        row.Tox_Group_Role = AirGroupModel.ROLE_USER;
        row.last_update_timestamp = System.currentTimeMillis() - 3_600_000L;
        row.first_join_timestamp = System.currentTimeMillis() - 86_400_000L;
        db.insertIntoGroupPeerDB(row);
        GroupPeerSnapshot.changed();
        Tox.unconfirmed(71L, away);
        final AirGroupMemberChoices.Member back = facts(GroupMemberPageLinkTest.read(group, away));
        assertEquals(AirGroupModel.ROLE_USER, back.role);
        assertFalse(GroupPeerInfoActivity.writesHere(back));
        assertNothingInTheGroup(AirGroupMemberChoices.screen(back));
        // What their key allows stays (rule 2).
        assertTrue(AirGroupMemberChoices.screen(back).contains(AirGroupMemberChoices.Choice.MUTE));
    }

    @Test
    public void an_item_that_needs_the_member_in_the_group_says_they_are_not_while_toxcore_has_not_confirmed_them()
    {
        final Counted db = new Counted();
        final String group = GroupMemberPageLinkTest.group(db);
        final Context context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
        final String listed = GroupPresenceCostTest.key(9);
        final String away = GroupPresenceCostTest.key(71);
        Tox.unconfirmed(71L, away);
        final String notHere = context.getString(R.string.air_group_member_not_here_format, NameRules.isolate("Yusuf"));
        for (final AirGroupMemberChoices.Choice choice : IN_THE_GROUP)
        {
            assertTrue(choice.name(), AirGroupMemberChoices.needsListed(choice));
        }
        for (final AirGroupMemberChoices.Choice choice : AirGroupMemberChoices.Choice.values())
        {
            assertNull(choice.name(), GroupMemberActions.notHereNow(context, choice, group, listed, "Yusuf"));
            // A ban, a mute and the others need no member in the group (rule 2; GROUP-MODERATION.md rule 43).
            assertEquals(choice.name(), AirGroupMemberChoices.needsListed(choice) ? notHere : null,
                         GroupMemberActions.notHereNow(context, choice, group, away, "Yusuf"));
        }
    }

    @Test
    public void a_change_of_role_of_a_member_toxcore_has_not_confirmed_fails_as_toxcore_fails_it_without_asking_it()
    {
        final Counted db = new Counted();
        final String group = GroupMemberPageLinkTest.group(db);
        Tox.SELF_ROLE = AirGroupModel.ROLE_FOUNDER;
        final String away = GroupPresenceCostTest.key(71);
        Tox.unconfirmed(71L, away);
        // toxcore refuses such a peer a change of role as one it does not have (gc_set_peer_role: -2, PEER_NOT_FOUND).
        final String refused = AirErrorCode.toxResult(AirErrorCode.Call.GROUP_SET_ROLE,
                                                      MainActivity.tox_group_mod_set_role(Tox.group, 71L,
                                                                                          AirGroupModel.ROLE_OBSERVER));
        assertEquals(AirErrorCode.tox(AirErrorCode.Call.GROUP_SET_ROLE, AirErrorCode.TOX_PEER_NOT_FOUND), refused);
        // The change fails with that code here, and toxcore is not asked.
        Tox.COUNTED = Thread.currentThread();
        assertEquals(refused, GroupMemberActions.setRole(group, away, AirGroupModel.ROLE_OBSERVER));
        assertNull(Tox.BY_NAME.get("tox_group_mod_set_role"));
    }

    private static AirGroupMemberChoices.Member facts(final Object page) throws Exception
    {
        return (AirGroupMemberChoices.Member) GroupMemberPageLinkTest.field(page, "facts");
    }

    private static void assertNothingInTheGroup(final List<AirGroupMemberChoices.Choice> offered)
    {
        for (final AirGroupMemberChoices.Choice choice : offered)
        {
            assertFalse(choice.name(), AirGroupMemberChoices.needsListed(choice));
        }
    }
}
