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

#include <QByteArray>

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md): what a group's member list hidden from its
 * ordinary members (GroupHiddenListService) asks of toxcore, as Core gives it: the groups by number
 * and chat id, our role, whether a group is connected, and the packet 02 6D to a member or to the
 * whole group. Every call takes the lock of the node itself, so it may come from the thread of the
 * window; a member is named by the key toxcore gives it in the group, never by a peer number, which
 * toxcore reuses. The tests fake it.
 */
class ICoreGroupHiddenList
{
public:
    ICoreGroupHiddenList() = default;
    virtual ~ICoreGroupHiddenList();
    ICoreGroupHiddenList(const ICoreGroupHiddenList&) = default;
    ICoreGroupHiddenList& operator=(const ICoreGroupHiddenList&) = default;
    ICoreGroupHiddenList(ICoreGroupHiddenList&&) = default;
    ICoreGroupHiddenList& operator=(ICoreGroupHiddenList&&) = default;

    /** The 32-byte chat id of the group with that number; empty when there is none. */
    virtual QByteArray hiddenListGroupChatId(int group) const = 0;
    /** The number of the group with that chat id; -1 when toxcore holds none (one we left too). */
    virtual int hiddenListGroupNumber(const QByteArray& chatId) const = 0;
    /** Whether toxcore gives us the role of founder or moderator in the group now (rule 17). */
    virtual bool hiddenListSelfManages(int group) const = 0;
    /**
     * Whether a change can go now (rule 2): the group is connected or connects, as the other
     * settings of a group take a change (Core::getGroupConnection).
     */
    virtual bool hiddenListConnected(int group) const = 0;
    /** A private lossless 02 6D to the member (rule 14); false when toxcore did not take it. */
    virtual bool sendHiddenListPacket(int group, const ToxPk& member, const QByteArray& packet) = 0;
    /** A lossless 02 6D to the whole group (rule 12); false when toxcore did not take it. */
    virtual bool sendHiddenListPacketToGroup(int group, const QByteArray& packet) = 0;
};
