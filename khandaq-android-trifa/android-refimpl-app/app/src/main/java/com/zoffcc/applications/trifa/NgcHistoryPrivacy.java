package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (11.12.2026, rule 38 of docs/DESIGN-history-new-members.md): the 130 minutes of history sync ({@code 01 02},
 * {@code 02 02}, {@code 01 03} outside a new member's session) are public groups only, both ways. This phone served
 * them in private groups on every path that serves by itself (the group connecting or opened, a reconnect, the network
 * back, a resync after a message or a file that did not get through); only the answer to {@code 01 01} and a member
 * who joins asked the privacy first.
 *
 * <p>KHANDAQ (12.12.2026, rule 38): the privacy is read only from a group whose shared state this device has (its name
 * is known, HelperGroup.group_synced). Before that toxcore holds its defaults, public among them, and it hands on a
 * member's {@code 01 01} as soon as the member shook hands with us, before the state comes in the answer to our sync
 * request: a group left with its history and let in again, joined again by its ID or with a password, or restored,
 * answered with its last 130 minutes, a private group's too.
 */
final class NgcHistoryPrivacy
{
    /** What toxcore's privacy reads as when it cannot be read: not public. */
    static final int UNREADABLE = -1;

    private NgcHistoryPrivacy()
    {
    }

    /** Whether a privacy state toxcore gave is public; an error (a negative value) is not. */
    static boolean isPublic(final int privacyState)
    {
        return privacyState == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value;
    }

    /**
     * The privacy of the group of this number as toxcore tells it, UNREADABLE when it cannot: also while toxcore has no
     * shared state of the group, whose public is then its default, not the group's.
     */
    static int stateOf(final long groupNumber)
    {
        if (groupNumber < 0)
        {
            return UNREADABLE;
        }
        try
        {
            final int state = MainActivity.tox_group_get_privacy_state(groupNumber);
            if (isPublic(state) && !HelperGroup.group_synced(groupNumber))
            {
                return UNREADABLE;
            }
            return state;
        }
        catch (Throwable e)
        {
            return UNREADABLE;
        }
    }

    /** Whether this phone may serve the 130 minutes in the group of this number: only a public one. */
    static boolean servesRecent(final long groupNumber)
    {
        return isPublic(stateOf(groupNumber));
    }

    /**
     * KHANDAQ (docs/NETWORK.md rule 74): whether the privacy of the group of this number reads as private, where its
     * long catch-up asks, serves and takes; one that cannot be read is not.
     */
    static boolean isPrivate(final long groupNumber)
    {
        return stateOf(groupNumber) == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    }

    /**
     * Whether a row of the 130 minutes ({@code 01 02}, {@code 02 02}, {@code 01 03}) is taken: in a public group, or
     * from the server of this phone's open session ({@code sessionRow}, rule 27), which serves a private group its
     * founder made Visible (rule 14).
     */
    static boolean takesRecent(final int privacyState, final boolean sessionRow)
    {
        return sessionRow || isPublic(privacyState);
    }

    /** {@link #takesRecent(int, boolean)} for the group of this number. */
    static boolean takesRecent(final long groupNumber, final boolean sessionRow)
    {
        return sessionRow || servesRecent(groupNumber);
    }
}
