/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "toxpk.h"

#include "src/model/air/airgroupmoderation.h"

#include <QByteArray>

/**
 * KHANDAQ (task 51, GRP-33, docs/GROUP-MODERATION.md): what a group's moderation
 * (GroupModerationService) asks of toxcore, as Core gives it: the groups by number and chat id,
 * whether a group is connected, our role and key, a member's role while toxcore lists them, the
 * packets 02 6F and 02 70 to a member or to the whole group, and the removal of a member. Every
 * call takes the lock of the node itself, so it may come from the thread of the window; a member
 * is named by the key toxcore gives it in the group, never by a peer number, which toxcore reuses.
 * The tests fake it.
 */
class ICoreGroupModeration
{
public:
    ICoreGroupModeration() = default;
    virtual ~ICoreGroupModeration();
    ICoreGroupModeration(const ICoreGroupModeration&) = default;
    ICoreGroupModeration& operator=(const ICoreGroupModeration&) = default;
    ICoreGroupModeration(ICoreGroupModeration&&) = default;
    ICoreGroupModeration& operator=(ICoreGroupModeration&&) = default;

    /** The 32-byte chat id of the group with that number; empty when there is none. */
    virtual QByteArray moderationGroupChatId(int group) const = 0;
    /** The number of the group with that chat id; -1 when toxcore holds none (one we left too). */
    virtual int moderationGroupNumber(const QByteArray& chatId) const = 0;
    /** Whether the group is connected on this device now (rule 3). */
    virtual bool moderationConnected(int group) const = 0;
    /** Our role in the group as toxcore gives it now; None when it gives none. */
    virtual Air::GroupModeration::Role moderationSelfRole(int group) const = 0;
    /** Our key in the group; empty when toxcore gives none. */
    virtual ToxPk moderationSelfKey(int group) const = 0;
    /** Whether toxcore lists the member in the group now. */
    virtual bool moderationListed(int group, const ToxPk& member) const = 0;
    /**
     * The member's role as toxcore gives it now; None for one it does not list, or lists before it
     * knows their role.
     */
    virtual Air::GroupModeration::Role moderationPeerRole(int group, const ToxPk& member) const = 0;
    /** A private lossless packet to the member listed now; false when toxcore did not take it. */
    virtual bool sendModerationPacket(int group, const ToxPk& member, const QByteArray& packet) = 0;
    /** A lossless packet to the whole group; false when toxcore did not take it. */
    virtual bool sendModerationPacketToGroup(int group, const QByteArray& packet) = 0;
    /**
     * toxcore's removal of the member listed now (tox_group_mod_kick_peer, rules 8 and 28); false
     * when it is not listed or toxcore refused it.
     */
    virtual bool removeModeratedMember(int group, const ToxPk& member) = 0;
};
