package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 12.6, rule 2): whether what shows of a group member's presence
 * is
 * approximate, and what is open of a group when that may have changed (rule 6).
 *
 * <p>Three things decide (AirPresence.ofMember): what the member asked in the group and what we ask of members
 * (OnlineAsks), and the contact of ours the member is, by the exchange of IDs (AirMemberContacts), who alone decides
 * while they are connected to us. All of it is asked of memory and of toxcore, never of the database: rows and menus
 * ask
 * on the main thread.
 */
final class AirMemberPresence
{
    /** Whether the link with this contact is up. A unit test, which has no toxcore, answers instead. */
    interface Links
    {
        boolean up(String contactKey);
    }

    static volatile Links LINKS = contactKey -> {
        final long friendNumber = HelperFriend.tox_friend_by_public_key__wrapper(contactKey);
        return friendNumber >= 0 && MainActivity.tox_friend_get_connection_status(friendNumber)
                                    != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    };

    private AirMemberPresence()
    {
    }

    /** Whether the presence of this member of this group shows approximately. Never for our own key: nobody asks it. */
    static boolean approximate(@Nullable final String groupId, @Nullable final String memberKey)
    {
        if (!mayBe())
        {
            return false;
        }
        final String contact = AirMemberContacts.contactOf(groupId, memberKey);
        return AirPresence.ofMember(OnlineAsks.setting(), OnlineAsks.memberAsks(groupId, memberKey),
                                    contact == null ? null : Boolean.valueOf(OnlineAsks.contactAsks(contact)),
                                    contact != null && LINKS.up(contact));
    }

    /** The same on a thread that may read the database: the contact behind the member is known at the first ask. */
    static boolean approximateRead(@Nullable final String groupId, @Nullable final String memberKey)
    {
        if (mayBe())
        {
            AirMemberContacts.readNow(groupId);
        }
        return approximate(groupId, memberKey);
    }

    /** False while nobody of this profile asks and we ask nobody, as a rule: no member is looked at then. */
    private static boolean mayBe()
    {
        return OnlineAsks.setting().asksMembers() || OnlineAsks.anybodyAsks();
    }

    /**
     * A contact asks something else, or their link came up or went: the groups open now where a member stands for them
     * say it at once.
     */
    static void contactChanged(@Nullable final String contactKey)
    {
        for (final String groupId : AirMemberContacts.groupsOf(contactKey))
        {
            changed(groupId);
        }
    }

    /** {@link #contactChanged} for a link, which tells something of a member only while somebody asks. */
    static void contactLinkChanged(@Nullable final String contactKey)
    {
        if (mayBe())
        {
            contactChanged(contactKey);
        }
    }

    /**
     * What shows of a member of this group changed, or, for null, of anybody: the header, the list of "@" and the files
     * of the open conversation, the dossier with its members and the page of a member read it again. Safe on any
     * thread.
     */
    static void changed(@Nullable final String groupId)
    {
        final GroupMessageListActivity chat = MainActivity.group_message_list_activity;
        if (chat != null && (groupId == null || groupId.equalsIgnoreCase(chat.get_current_group_id())))
        {
            chat.member_presence_changed();
        }
        AirGroupDossierActivity.presenceShownChanged(groupId);
        GroupPeerInfoActivity.presenceShownChanged(groupId);
    }
}
