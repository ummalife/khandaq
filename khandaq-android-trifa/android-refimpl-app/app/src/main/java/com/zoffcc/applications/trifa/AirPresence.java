package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (PRS-01, inbox #127, docs/DESIGN-online-badge.md section 3): on which tile the online dot shows: a person's or
 * a group member's, while they are online and our own node is. Never on a group, Khandaq Community, Saved Messages, a
 * request not answered yet or your own tile. Every list asks here: the chat list, Contacts, Forward, the members of a
 * group, Invite, New group and the list of "@". Pure Java, no Android runtime.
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

    private AirPresence()
    {
    }

    /**
     * {@code online}: the link to the person is up, straight or through a relay; the member is connected to the group,
     * and so are we. {@code ownNodeOnline}: with our own node off or connecting nothing of the others is known.
     */
    static boolean dot(final Tile tile, final boolean online, final boolean ownNodeOnline)
    {
        return (tile == Tile.PERSON || tile == Tile.MEMBER) && online && ownNodeOnline;
    }
}
