package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 43 and 52): where the items of a group's moderation stand on the
 * member's sheet and page (AirGroupMemberChoices): the founder's Make moderator and Make member first among the
 * changes of role, before the ones that toxcore lets us make ourselves; Ban, or Unban in its place, right after Remove
 * from the group, and last when Remove is not offered. A ban needs no peer number; the founder's items do.
 */
public class GroupModerationMenuTest
{
    private static final List<AirGroupMemberChoices.Choice> FIRST = Arrays.asList(
            AirGroupMemberChoices.Choice.PRIVATE_MESSAGE, AirGroupMemberChoices.Choice.ADD_FRIEND,
            AirGroupMemberChoices.Choice.MUTE, AirGroupMemberChoices.Choice.HIDE, AirGroupMemberChoices.Choice.DETAILS);

    @Test
    public void the_founders_items_come_first_among_the_changes_of_role_and_ban_right_after_remove()
    {
        // A moderator with the founder's word, on a member: Make moderator of the founder, then Make observer.
        final AirGroupMemberChoices.Member member = member(AirGroupModel.ROLE_MODERATOR, AirGroupModel.ROLE_USER);
        member.founderWord = true;
        assertEquals(with(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MODERATOR,
                          AirGroupMemberChoices.Choice.MAKE_OBSERVER, AirGroupMemberChoices.Choice.KICK,
                          AirGroupMemberChoices.Choice.BAN), AirGroupMemberChoices.sheet(member));

        // On an observer: Make moderator of the founder, then Make member.
        final AirGroupMemberChoices.Member observer = member(AirGroupModel.ROLE_MODERATOR,
                                                             AirGroupModel.ROLE_OBSERVER);
        observer.founderWord = true;
        assertEquals(with(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MODERATOR, AirGroupMemberChoices.Choice.MAKE_USER,
                          AirGroupMemberChoices.Choice.KICK, AirGroupMemberChoices.Choice.BAN),
                     AirGroupMemberChoices.sheet(observer));

        // On a moderator: Make member of the founder alone; a moderator neither removes nor bans another.
        final AirGroupMemberChoices.Member moderator = member(AirGroupModel.ROLE_MODERATOR,
                                                              AirGroupModel.ROLE_MODERATOR);
        moderator.founderWord = true;
        assertEquals(with(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MEMBER), AirGroupMemberChoices.sheet(moderator));

        // Without the word, the changes of role of today.
        member.founderWord = false;
        assertEquals(with(AirGroupMemberChoices.Choice.MAKE_OBSERVER, AirGroupMemberChoices.Choice.KICK,
                          AirGroupMemberChoices.Choice.BAN), AirGroupMemberChoices.sheet(member));

        // The founder on a moderator: its own changes of role, Remove, then Ban.
        final AirGroupMemberChoices.Member byFounder = member(AirGroupModel.ROLE_FOUNDER, AirGroupModel.ROLE_MODERATOR);
        byFounder.founderWord = true;
        assertEquals(with(AirGroupMemberChoices.Choice.MAKE_USER, AirGroupMemberChoices.Choice.MAKE_OBSERVER,
                          AirGroupMemberChoices.Choice.KICK, AirGroupMemberChoices.Choice.BAN),
                     AirGroupMemberChoices.sheet(byFounder));
    }

    @Test
    public void ban_needs_no_peer_number_and_unban_takes_its_place()
    {
        // Not listed now: no change of role, no Remove, and Ban last; their role is the one kept, else member.
        final AirGroupMemberChoices.Member away = member(AirGroupModel.ROLE_MODERATOR, AirGroupModel.ROLE_UNKNOWN);
        away.listed = false;
        away.founderWord = true;
        assertEquals(Arrays.asList(AirGroupMemberChoices.Choice.ADD_FRIEND, AirGroupMemberChoices.Choice.MUTE,
                                   AirGroupMemberChoices.Choice.HIDE, AirGroupMemberChoices.Choice.DETAILS,
                                   AirGroupMemberChoices.Choice.BAN), AirGroupMemberChoices.sheet(away));
        away.banned = true;
        assertEquals(AirGroupMemberChoices.Choice.UNBAN, last(AirGroupMemberChoices.sheet(away)));
        assertFalse(AirGroupMemberChoices.sheet(away).contains(AirGroupMemberChoices.Choice.BAN));
        // Kept as a moderator: not for a moderator.
        away.role = AirGroupModel.ROLE_MODERATOR;
        assertFalse(AirGroupMemberChoices.sheet(away).contains(AirGroupMemberChoices.Choice.UNBAN));

        // Not while the group is not connected, nor for a member who is not a manager.
        final AirGroupMemberChoices.Member offline = member(AirGroupModel.ROLE_FOUNDER, AirGroupModel.ROLE_USER);
        offline.connected = false;
        assertFalse(AirGroupMemberChoices.sheet(offline).contains(AirGroupMemberChoices.Choice.BAN));
        final AirGroupMemberChoices.Member plain = member(AirGroupModel.ROLE_USER, AirGroupModel.ROLE_USER);
        plain.founderWord = true;
        assertEquals(FIRST, AirGroupMemberChoices.sheet(plain));

        // The page offers them as the sheet does.
        final AirGroupMemberChoices.Member page = member(AirGroupModel.ROLE_MODERATOR, AirGroupModel.ROLE_USER);
        page.founderWord = true;
        assertTrue(AirGroupMemberChoices.screen(page).contains(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MODERATOR));
        assertEquals(AirGroupMemberChoices.Choice.BAN, last(AirGroupMemberChoices.screen(page)));
    }

    @Test
    public void the_founders_items_need_the_member_in_the_group_and_a_ban_does_not()
    {
        assertTrue(AirGroupMemberChoices.needsListed(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MODERATOR));
        assertTrue(AirGroupMemberChoices.needsListed(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MEMBER));
        assertFalse(AirGroupMemberChoices.needsListed(AirGroupMemberChoices.Choice.BAN));
        assertFalse(AirGroupMemberChoices.needsListed(AirGroupMemberChoices.Choice.UNBAN));
        // They are no change of role that toxcore makes here, nor a removal.
        for (final AirGroupMemberChoices.Choice c : Arrays.asList(AirGroupMemberChoices.Choice.BAN,
                                                                  AirGroupMemberChoices.Choice.UNBAN,
                                                                  AirGroupMemberChoices.Choice.FOUNDER_MAKE_MODERATOR,
                                                                  AirGroupMemberChoices.Choice.FOUNDER_MAKE_MEMBER))
        {
            assertNull(c.name(), AirGroupMemberChoices.action(c));
        }
        // What the founder is asked to give.
        assertEquals(AirGroupModel.ROLE_MODERATOR,
                     AirGroupMemberChoices.founderRole(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MODERATOR));
        assertEquals(AirGroupModel.ROLE_USER,
                     AirGroupMemberChoices.founderRole(AirGroupMemberChoices.Choice.FOUNDER_MAKE_MEMBER));
        assertEquals(AirGroupModel.ROLE_UNKNOWN, AirGroupMemberChoices.founderRole(AirGroupMemberChoices.Choice.BAN));
    }

    /** A member toxcore lists, not a contact, in a connected group. */
    private static AirGroupMemberChoices.Member member(final int ourRole, final int theirRole)
    {
        final AirGroupMemberChoices.Member m = new AirGroupMemberChoices.Member();
        m.listed = true;
        m.connected = true;
        m.selfRole = ourRole;
        m.role = theirRole;
        return m;
    }

    private static List<AirGroupMemberChoices.Choice> with(final AirGroupMemberChoices.Choice... tail)
    {
        final List<AirGroupMemberChoices.Choice> all = new ArrayList<>(FIRST);
        all.addAll(Arrays.asList(tail));
        return all;
    }

    private static AirGroupMemberChoices.Choice last(final List<AirGroupMemberChoices.Choice> choices)
    {
        return choices.get(choices.size() - 1);
    }
}
