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

#include "src/model/air/airnewmemberhistory.h"
#include "toxpk.h"

#include <QByteArray>
#include <QDateTime>
#include <QString>
#include <QVector>

/**
 * KHANDAQ (inbox #137, 04.12.2026): what the history for new members (NewMemberHistoryService,
 * docs/DESIGN-history-new-members.md) asks of toxcore, as Core gives it: the groups by number and
 * chat id, their members, and the private packets of the serve. Every call takes the lock of the
 * node itself, so it may come from the thread of the window; a member is named by the key toxcore
 * gives it in the group, never by a peer number, which toxcore reuses. The tests fake it.
 */
class ICoreNewMemberHistory
{
public:
    /** What became of a packet handed to toxcore. */
    enum class Sent
    {
        /** toxcore took it. */
        Ok,
        /** toxcore refused it now (its queue is full, rule 23): it may take it a moment later. */
        Refused,
        /** The member or the group is gone: nothing will take it. */
        Gone,
    };

    ICoreNewMemberHistory() = default;
    virtual ~ICoreNewMemberHistory();
    ICoreNewMemberHistory(const ICoreNewMemberHistory&) = default;
    ICoreNewMemberHistory& operator=(const ICoreNewMemberHistory&) = default;
    ICoreNewMemberHistory(ICoreNewMemberHistory&&) = default;
    ICoreNewMemberHistory& operator=(ICoreNewMemberHistory&&) = default;

    /** The 32-byte chat id of the group with that number; empty when there is none. */
    virtual QByteArray historyGroupChatId(int group) const = 0;
    /** The number of the group with that chat id; -1 when this device holds none. */
    virtual int historyGroupNumber(const QByteArray& chatId) const = 0;
    /** Whether the group is public (toxcore's privacy state). */
    virtual bool historyGroupPublic(int group) const = 0;
    /** Whether toxcore gives us the role of founder in the group now. */
    virtual bool historySelfFounder(int group) const = 0;
    /** Whether toxcore gives us the role of observer, which sends no custom packet (rule 15). */
    virtual bool historySelfObserver(int group) const = 0;
    /**
     * The members toxcore lists in the group now, each with its key in the group (hex), whether it
     * is an observer, online, and one of our keys, the ones we had there before too (rule 15).
     */
    virtual QVector<Air::NewMemberHistory::Peer> historyPeers(int group) const = 0;
    /** Whether toxcore reaches the member over a TCP relay, which slows the parts of a voice note. */
    virtual bool historyPeerOverRelay(int group, const ToxPk& member) const = 0;
    /** A private lossless custom packet to the member. */
    virtual Sent sendHistoryPacket(int group, const ToxPk& member, const QByteArray& packet) = 0;
    /** A lossless custom packet to the whole group (the setting, 02 66). */
    virtual Sent sendHistoryPacketToGroup(int group, const QByteArray& packet) = 0;
    /**
     * A serve opens (rule 27): until closeHistorySession, the rows of the history (01 02, 01 03)
     * this member sends into the group are taken from since - 300 s to now + 300 s, not 200
     * minutes, and outside the budget of a run, up to the session's own 500 rows and 8 MiB; each
     * row taken is told (Core::historySessionRowTaken). One session a group. KHANDAQ
     * (05.12.2026): Core opens it itself as the answer to the request it sent comes, before the
     * rows after it; this call then keeps the session open under that server and id as it is,
     * with what it took.
     */
    virtual void openHistorySession(int group, const ToxPk& server, quint32 session,
                                    qint64 since) = 0;
    virtual void closeHistorySession(int group, quint32 session) = 0;
    /**
     * A file of the serve that the service put together (a preview, 02 62, or a voice note, 02 63
     * and 02 64): it goes on as a file of the history relayed by the server of the session, under
     * its author and its id, as a 0x03 would. A preview leaves its id free, so that the full
     * picture that comes later under it is taken (rule 31). False when the group is gone, the
     * author is one of our keys or nobody, or a file with that id came already.
     */
    virtual bool deliverHistoryFile(int group, const ToxPk& author, const QString& fileName,
                                    const QByteArray& data, const QDateTime& time,
                                    const QByteArray& fileId, bool preview) = 0;
};
