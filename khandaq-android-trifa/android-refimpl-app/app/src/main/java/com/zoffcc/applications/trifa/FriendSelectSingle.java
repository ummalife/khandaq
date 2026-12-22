/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2021 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;

public class FriendSelectSingle
{
    /** KHANDAQ (QA 02.10): the local "Favorites" (Saved Messages) chat as a share target. */
    static final int TYPE_FAVORITES = 3;

    String name;
    String pubkey;
    int type;
    /**
     * KHANDAQ (29.11.2026, inbox #70): inviting to a group, this contact is in it already (GroupInviteMembers): the
     * row is read, not chosen.
     */
    boolean already_member = false;
    /**
     * KHANDAQ (ANR, 17.12.2026): what a contact's row shows, read with the list (its FriendList row) and by the list's
     * reader (its relay), not by the row's bind on the main thread (FriendSelectSingleAdapter.getView).
     */
    int connection_real = 0;
    int connection = 0;
    String push_url = null;
    /** Its relay, null for none or before the list's reader has read it. */
    Relay relay = null;
    /**
     * KHANDAQ (PRS-01, PRS-02, docs/DESIGN-online-badge.md): the presence as the list was read, by the rule of the chat
     * list's rows; what changes while the list is open comes with AirContactReach. Its photo, null for the initials.
     */
    AirModel.Reach reach = AirModel.Reach.AWAY_LONG_AGO;
    ChatBubbleUiHelper.AvatarMeta photo = null;

    /** KHANDAQ (ANR, 17.12.2026): a contact's relay, as the list's reader found it. */
    static final class Relay
    {
        final String key;
        /** The relay's connection, null when the relay is not a friend of ours. */
        final Integer connection_real;

        Relay(final String key, final Integer connection_real)
        {
            this.key = key;
            this.connection_real = connection_real;
        }
    }

    public FriendSelectSingle(String name, String pubkey, int type)
    {
        this.name = name;
        this.pubkey = pubkey;
        this.type = type; // 0 -> friend, 2 -> ngc group, 3 -> Favorites (TYPE_FAVORITES)
    }

    public FriendSelectSingle(String name, String pubkey)
    {
        this.name = name;
        this.pubkey = pubkey;
        this.type = 0; // 0 -> friend, 2 -> ngc group
    }

    /** KHANDAQ (ANR, 17.12.2026): the row of a contact takes what it shows from their row as the list read it. */
    FriendSelectSingle as_read(final FriendList f)
    {
        connection_real = f.TOX_CONNECTION_real;
        connection = f.TOX_CONNECTION;
        push_url = f.push_url;
        reach = AirRepository.friendReachRead(f);
        photo = ChatBubbleUiHelper.peer_avatar_meta(f);
        return this;
    }

    public String getName()
    {
        return name;
    }
    public int getType()
    {
        return type;
    }
    public String getPK()
    {
        return pubkey;
    }
}
