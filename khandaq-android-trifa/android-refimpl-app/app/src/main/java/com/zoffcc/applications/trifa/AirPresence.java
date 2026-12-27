package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

/**
 * KHANDAQ (PRS-01, PRS-02, inbox #127, docs/DESIGN-online-badge.md sections 3 and 12): what shows of somebody's
 * presence: on which tile the online dot shows, whose presence is approximate, and the words for it.
 *
 * <p>The dot is a person's or a group member's, while they are online and our own node is. Never on a group, Khandaq
 * Community, Saved Messages, a request not answered yet or your own tile. Every list asks here: the chat list,
 * Contacts, Forward, the members of a group, Invite, New group and the list of "@".
 *
 * <p>Two notions are kept apart (section 12.6): the connection, as toxcore has it, which sending, files, calls and the
 * counts of a group go by, and what is shown. For somebody who asked not to be shown online, or whom we ask the same
 * (it is mutual), what is shown is approximate: no dot, the {@link Word} in place of "online" and of any time, a place
 * among the ones offline without a date. Pure Java, no Android runtime.
 */
final class AirPresence
{
    /** Whom or what a tile stands for. */
    enum Tile
    {
        PERSON,
        /** A member of a group, by their key there. */
        MEMBER,
        GROUP,
        SAVED,
        COMMUNITY,
        /** A contact who has not answered our request, or somebody who asks to become one. */
        REQUEST,
        OWN
    }

    static final long DAY_MS = 86_400_000L;
    static final long RECENTLY_MS = 3L * DAY_MS;
    static final long WEEK_MS = 7L * DAY_MS;
    /** The edge of "recent" in docs/MEMBERS.md: "Not seen for a long time" and {@link Word#LONG} say the same. */
    static final long MONTH_MS = GroupMemberCounts.RECENT_MS;

    /** The words of an approximate presence (section 12.7); the last millisecond of each belongs to it. */
    enum Word
    {
        /** Online now, or last seen up to three days ago; a date in the future too (a clock moved back). */
        RECENTLY(R.string.air_seen_recently),
        WEEK(R.string.air_seen_week),
        MONTH(R.string.air_seen_month),
        /** Longer ago, or no date. */
        LONG(R.string.air_seen_long_ago);

        @StringRes
        final int text;

        Word(@StringRes final int text)
        {
            this.text = text;
        }
    }

    private AirPresence()
    {
    }

    /**
     * {@code online}: the link to the person is up, straight or through a relay; the member is connected to the group,
     * and so are we. {@code ownNodeOnline}: with our own node off or connecting nothing of the others is known.
     * {@code approximate}: {@link #ofContact} or {@link #ofMember}.
     */
    static boolean dot(final Tile tile, final boolean online, final boolean ownNodeOnline, final boolean approximate)
    {
        return (tile == Tile.PERSON || tile == Tile.MEMBER) && online && ownNodeOnline && !approximate;
    }

    /**
     * Whether a contact's presence is approximate (section 12.6, rule 1): they ask, or we ask contacts, for it is
     * mutual.
     */
    static boolean ofContact(final OnlineSeenBy ours, final boolean asks)
    {
        return ofContact(ours, asks, false);
    }

    /**
     * As above, or {@code dateFromFile}: all this device has of them is the time the profile file of a restore or an
     * import kept, until their first link here (rule 3 of 12.9): what they asked since nobody here knows.
     */
    static boolean ofContact(final OnlineSeenBy ours, final boolean asks, final boolean dateFromFile)
    {
        return ours.asksContacts() || asks || dateFromFile;
    }

    /**
     * Whether a member's presence is approximate (rule 2). {@code contactAsks}: what the contact of ours behind the
     * member asks, null when none is known there. While the link with that contact is up ({@code contactOnline}) they
     * alone decide, so that one person is not online in the chat list and "last seen recently" in the group; while it
     * is not, either of the two is enough, or we.
     */
    static boolean ofMember(final OnlineSeenBy ours, final boolean asks, @Nullable final Boolean contactAsks,
                            final boolean contactOnline)
    {
        if (contactAsks != null && contactOnline)
        {
            return ofContact(ours, contactAsks);
        }
        return ours.asksMembers() || asks || (contactAsks != null && contactAsks);
    }

    /**
     * Whether a contact who is away is said to be online in a group where a member stands for them (inbox #81, rule 4):
     * neither the contact nor that member is approximate.
     */
    static boolean named(final OnlineSeenBy ours, final boolean contactAsks, final boolean memberAsks)
    {
        return !ofContact(ours, contactAsks) && !ofMember(ours, memberAsks, contactAsks, false);
    }

    /**
     * Whether what stands on the screen before an act with somebody (a line under their name or under the field, a
     * button, an item of a menu) reads as for somebody online (rule 8): nothing tells there that somebody approximate
     * is away. Once the person has acted, the truth is said as ever.
     */
    static boolean offeredAsOnline(final boolean online, final boolean approximate)
    {
        return online || approximate;
    }

    /** The words for somebody approximate: {@code seenMsAgo} since they were last seen, null for no date. */
    static Word word(final boolean online, @Nullable final Long seenMsAgo)
    {
        if (online)
        {
            return Word.RECENTLY;
        }
        if (seenMsAgo == null)
        {
            return Word.LONG;
        }
        if (seenMsAgo <= RECENTLY_MS)
        {
            return Word.RECENTLY;
        }
        if (seenMsAgo <= WEEK_MS)
        {
            return Word.WEEK;
        }
        return seenMsAgo <= MONTH_MS ? Word.MONTH : Word.LONG;
    }
}
