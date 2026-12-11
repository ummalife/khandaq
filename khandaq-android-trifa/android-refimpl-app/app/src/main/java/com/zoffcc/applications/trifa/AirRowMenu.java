package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (X-1, CNT-12, 12.12.2026): the menu of a row of the chat list, docs/MESSAGE-MENU.md section 5: its items in
 * their one order for each kind of row, checked against the `row` cases of tools/message-menu (AirRowMenuTest). Pure:
 * the rows (FriendListHolder, GroupListHolder, AirFragment for Saved Messages) ask it with what they know and show
 * the items of their XML menu it names, which stand in this same order (ChatRowMenuOrderTest).
 */
final class AirRowMenu
{
    /** The kinds of a row (section 5.1). */
    enum Kind
    {
        /** A conversation with a person. */
        PERSON,
        /** A contact with no conversation yet. */
        CONTACT,
        GROUP,
        /** Khandaq Community: a group the product pins. */
        COMMUNITY,
        SAVED
    }

    /** The items, top to bottom; Mute notifications is ChatMuteMenu's submenu at its place. */
    enum Item
    {
        PIN,
        UNPIN,
        MUTE,
        FAVORITE,
        UNFAVORITE,
        WALLPAPER,
        INFO,
        SELECT,
        INVITE_TO_GROUP,
        COPY_GROUP_ID,
        RENAME,
        LEAVE_GROUP,
        DELETE,
        REMOVE_CONTACT;

        /** What cannot be taken back: last, after a separator, in the danger colour (section 5.1). */
        boolean destructive()
        {
            return this == LEAVE_GROUP || this == DELETE || this == REMOVE_CONTACT;
        }
    }

    /** What a row knows of its chat. */
    static final class Facts
    {
        final Kind kind;
        final boolean pinned;
        final boolean favorite;
        /** A group: we are still a member (not left on this device). */
        final boolean joined;
        /** A group: our role may change its name. */
        final boolean renames;
        /** A group: it shares its key (open to anyone with it, not by invitation only). */
        final boolean sharesKey;

        Facts(final Kind kind, final boolean pinned, final boolean favorite, final boolean joined,
              final boolean renames, final boolean sharesKey)
        {
            this.kind = kind;
            this.pinned = pinned;
            this.favorite = favorite;
            this.joined = joined;
            this.renames = renames;
            this.sharesKey = sharesKey;
        }

        static Facts person(final boolean pinned, final boolean favorite)
        {
            return new Facts(Kind.PERSON, pinned, favorite, true, false, false);
        }

        static Facts contact()
        {
            return new Facts(Kind.CONTACT, false, false, true, false, false);
        }

        static Facts saved(final boolean pinned)
        {
            return new Facts(Kind.SAVED, pinned, false, true, false, false);
        }

        static Facts group(final boolean community, final boolean pinned, final boolean favorite, final boolean joined,
                           final boolean renames, final boolean sharesKey)
        {
            return new Facts(community ? Kind.COMMUNITY : Kind.GROUP, pinned, favorite, joined, renames, sharesKey);
        }
    }

    private AirRowMenu()
    {
    }

    /** The items of the row's menu, top to bottom (MESSAGE-MENU.md 5.1; the desktop's own items of 5.3 left out). */
    static List<Item> items(final Facts facts)
    {
        final List<Item> items = new ArrayList<>();
        final Kind kind = facts.kind;
        if (kind == Kind.CONTACT)
        {
            items.add(Item.INVITE_TO_GROUP);
            items.add(Item.RENAME);
            items.add(Item.REMOVE_CONTACT);
            return items;
        }
        // Khandaq Community is pinned by the product: no Pin, no Unpin.
        if (kind != Kind.COMMUNITY)
        {
            items.add(facts.pinned ? Item.UNPIN : Item.PIN);
        }
        if (kind == Kind.SAVED)
        {
            items.add(Item.SELECT);
            items.add(Item.DELETE);
            return items;
        }
        final boolean group = kind == Kind.GROUP || kind == Kind.COMMUNITY;
        final boolean present = !group || facts.joined;
        if (present)
        {
            items.add(Item.MUTE);
        }
        items.add(facts.favorite ? Item.UNFAVORITE : Item.FAVORITE);
        if (present)
        {
            items.add(Item.WALLPAPER);
        }
        items.add(Item.INFO);
        items.add(Item.SELECT);
        if (kind == Kind.PERSON)
        {
            items.add(Item.INVITE_TO_GROUP);
        }
        // The key of a group that is not by invitation only (main, 10.12.2026: the phones as the desktop).
        if (group && present && facts.sharesKey)
        {
            items.add(Item.COPY_GROUP_ID);
        }
        if (kind == Kind.PERSON || (kind == Kind.GROUP && present && facts.renames))
        {
            items.add(Item.RENAME);
        }
        if (group && present)
        {
            items.add(Item.LEAVE_GROUP);
        }
        items.add(Item.DELETE);
        if (kind == Kind.PERSON)
        {
            items.add(Item.REMOVE_CONTACT);
        }
        return items;
    }
}
