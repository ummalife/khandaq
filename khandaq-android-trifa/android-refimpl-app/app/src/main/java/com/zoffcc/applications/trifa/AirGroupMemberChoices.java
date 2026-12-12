package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (redesign, stage 5): what can be done with one member of a group, as plain values, so the
 * sheet from a member's row and the member's own screen offer the same things by the same rules
 * (AirGroupModel). The roles given here are the ones the group screens show (AirGroupModel.shownRole):
 * another member's is none while the group is not connected, and then nothing changes a role or
 * removes anyone.
 *
 * <p>KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7): the items, their order and their conditions are the contract's,
 * the {@code menu} cases of tools/groups/group_settings_v2_vectors.json. toxcore lists a member, with a peer number,
 * only while they are in the group now; the dossier also shows the members this device has seen, who have none then:
 * what needs one (a private message, a change of role, a removal) is not offered for them, what their key allows is.
 */
final class AirGroupMemberChoices
{
    enum Choice
    {
        PRIVATE_MESSAGE,
        OPEN_CHAT,
        ADD_FRIEND,
        COPY_ID,
        MUTE,
        UNMUTE,
        /** KHANDAQ (parity GRP-09): Hide their messages, on this device only. */
        HIDE,
        /** KHANDAQ (parity GRP-09): Show their messages, on a member hidden here. */
        SHOW,
        KICK,
        MAKE_MODERATOR,
        MAKE_USER,
        MAKE_OBSERVER,
        /** The member's own screen: their key in full and how this phone reaches them. */
        DETAILS,
        /** What an automated test client in a public group is. */
        BOT_INFO
    }

    /** What the menu of a member reads of them (GROUP-SETTINGS.md section 7, the fields of a {@code menu} case). */
    static final class Member
    {
        /** Our own row, or a key this device had in the group before (a join again). */
        boolean self;
        /** A row of a group we left (section 8). */
        boolean groupLeft;
        /** toxcore lists the member now: they have a peer number. */
        boolean listed;
        /** Their key in the group is known. */
        boolean key = true;
        /** The member is a contact (GroupContactExchange.contactOfMember). */
        boolean contact;
        /** An ID of theirs is known (GroupContactExchange.idOfMember). */
        boolean id;
        boolean muted;
        boolean hidden;
        /** Their name is one of an automated test client (HelperGroup.is_automated_test_name, rule 6). */
        boolean botName;
        /** Their role and ours, as the group screens show them; ROLE_UNKNOWN while not known. */
        int role = AirGroupModel.ROLE_UNKNOWN;
        int selfRole = AirGroupModel.ROLE_UNKNOWN;
    }

    private AirGroupMemberChoices()
    {
    }

    /**
     * The sheet of a member, rule 2 of section 7, in its order: Write privately while toxcore lists them and we are no
     * observer (toxcore refuses an observer's private message); Open the conversation for a contact, else Add to
     * contacts; Copy ID for a contact whose ID is known; the mute, then Hide or Show their messages (GRP-09) and Key
     * and link, by their key, listed or not; What is this bot? for a test client who is not a contact; then, while
     * toxcore lists them, the changes of role our role allows and Remove from the group last, in the danger colour.
     * Our own row and the rows of a group we left offer nothing, and a menu with no item does not open.
     * <p>
     * KHANDAQ (26.11.2026): a member's key is theirs in this group only and adds no contact, so Copy ID is
     * there only when they are a contact whose whole ID is known (the two of them traded IDs through the
     * group, GroupContactExchange); their key in the group stays on their own screen.
     */
    static List<Choice> sheet(final Member m)
    {
        final List<Choice> choices = new ArrayList<>();
        if (m.self || m.groupLeft)
        {
            return choices;
        }
        if (m.listed && m.selfRole != AirGroupModel.ROLE_OBSERVER)
        {
            choices.add(Choice.PRIVATE_MESSAGE);
        }
        if (m.contact)
        {
            choices.add(Choice.OPEN_CHAT);
        }
        else if (m.key)
        {
            choices.add(Choice.ADD_FRIEND);
        }
        if (m.contact && m.id)
        {
            choices.add(Choice.COPY_ID);
        }
        if (m.key)
        {
            choices.add(m.muted ? Choice.UNMUTE : Choice.MUTE);
            choices.add(m.hidden ? Choice.SHOW : Choice.HIDE);
            choices.add(Choice.DETAILS);
        }
        if (m.botName && !m.contact)
        {
            choices.add(Choice.BOT_INFO);
        }
        if (m.listed)
        {
            final List<AirGroupModel.MemberAction> allowed = AirGroupModel.MemberAction.available(m.role, m.selfRole);
            for (final AirGroupModel.MemberAction action : allowed)
            {
                if (action != AirGroupModel.MemberAction.KICK)
                {
                    choices.add(of(action));
                }
            }
            if (allowed.contains(AirGroupModel.MemberAction.KICK))
            {
                choices.add(Choice.KICK);
            }
        }
        return choices;
    }

    /**
     * The rows of the member's own screen, under the private message: the direct chat or adding them,
     * muting them in this group (a switch, so {@link Choice#MUTE} whatever its state), and, while toxcore lists them,
     * the changes of role and removing them last, in the danger colour (section 7, rule 5). Your own screen has none.
     */
    static List<Choice> screen(final boolean self, final boolean friend, final boolean listed, final int target,
                               final int actor)
    {
        return screen(self, friend, listed, false, target, actor);
    }

    /**
     * {@link #screen(boolean, boolean, boolean, int, int)}, and What is this bot? after the mute for a test client who
     * is not a contact (docs/GROUP-SETTINGS.md section 7, rule 5: the page offers the items of rule 2 but Key and link,
     * in their order; a test client is out of the dossier's list, so their name in the chat leads here).
     */
    static List<Choice> screen(final boolean self, final boolean friend, final boolean listed, final boolean botName,
                               final int target, final int actor)
    {
        final List<Choice> choices = new ArrayList<>();
        if (self)
        {
            return choices;
        }
        choices.add(friend ? Choice.OPEN_CHAT : Choice.ADD_FRIEND);
        choices.add(Choice.MUTE);
        if (botName && !friend)
        {
            choices.add(Choice.BOT_INFO);
        }
        if (!listed)
        {
            return choices;
        }
        // available() keeps the order of the menu: the changes of role, then removing.
        for (final AirGroupModel.MemberAction action : AirGroupModel.MemberAction.available(target, actor))
        {
            choices.add(of(action));
        }
        return choices;
    }

    /** Whether the choice needs the member listed by toxcore when it runs (section 7, rule 4). */
    static boolean needsListed(final Choice choice)
    {
        return choice == Choice.PRIVATE_MESSAGE || action(choice) != null;
    }

    /** The choice that stands for a change of role or a removal. */
    static Choice of(final AirGroupModel.MemberAction action)
    {
        switch (action)
        {
            case MAKE_MODERATOR:
                return Choice.MAKE_MODERATOR;
            case MAKE_USER:
                return Choice.MAKE_USER;
            case MAKE_OBSERVER:
                return Choice.MAKE_OBSERVER;
            case KICK:
            default:
                return Choice.KICK;
        }
    }

    /** The change of role or the removal behind a choice; null for every other choice. */
    static AirGroupModel.MemberAction action(final Choice choice)
    {
        switch (choice)
        {
            case MAKE_MODERATOR:
                return AirGroupModel.MemberAction.MAKE_MODERATOR;
            case MAKE_USER:
                return AirGroupModel.MemberAction.MAKE_USER;
            case MAKE_OBSERVER:
                return AirGroupModel.MemberAction.MAKE_OBSERVER;
            case KICK:
                return AirGroupModel.MemberAction.KICK;
            default:
                return null;
        }
    }
}
