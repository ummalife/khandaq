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

#include "src/core/icoregrouphiddenlist.h"
#include "src/core/toxpk.h"
#include "src/model/air/airgrouphiddenlist.h"

#include <QByteArray>
#include <QElapsedTimer>
#include <QHash>
#include <QObject>

#include <functional>
#include <memory>

namespace Air {
class LocalStore;
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md): a group's member list hidden from its
 * ordinary members, on the thread of the window, over what toxcore gives (ICoreGroupHiddenList) and
 * the local store:
 * - it takes a state 02 6D from a founder or a moderator and keeps it (rules 6 to 9, 27);
 * - as a founder or a moderator, it sends the state it holds to a member who joins, at once and
 *   again 5 to 11 s later (rule 14), and a change of ours to the whole group, at most one in 30 s
 *   (rules 13 and 15);
 * - it tells the screens when the state of a group changed, and the line of rule 26.
 * The rules themselves are Air::GroupHiddenList's. Logs name a group by its local number alone
 * (rule 31).
 */
class GroupHiddenListService : public QObject
{
    Q_OBJECT
public:
    /** The store changed: it is written a moment later (AirLocal::groupHiddenListChanged). */
    using StoreChanged = std::function<void()>;
    /** A clock: seconds since 1970 for setAt, a monotonic one in milliseconds for the pace. */
    using Clock = std::function<qint64()>;

    /** The times of the contract, shorter in the tests. */
    struct Timing
    {
        /** The second send to a member who joins: so long after the first, and up to so much more. */
        int joinLeastMs = Air::GroupHiddenList::joinDelayMs;
        int joinSpreadMs = Air::GroupHiddenList::joinJitterMs;
        /** A change that waits looks at the clock at most this long apart; 0: once, when it is due. */
        int paceCheckMs = 0;
    };

    /** What a change of the switch came to. */
    enum class Change
    {
        /** Held here, and sent to the group now or at the end of its 30 s (rule 15). */
        Done,
        /** The list says so already: nothing changes, nothing goes. */
        Same,
        /** Not ours to change: no group, Khandaq Community, or neither founder nor moderator now. */
        NotAllowed,
        /** The group is not connected on this device (rule 2): nothing is kept to go later. */
        NotConnected,
    };

    GroupHiddenListService(ICoreGroupHiddenList& net, Air::LocalStore& store,
                           StoreChanged storeChanged, QObject* parent = nullptr);
    ~GroupHiddenListService() override;
    GroupHiddenListService(const GroupHiddenListService&) = delete;
    GroupHiddenListService& operator=(const GroupHiddenListService&) = delete;

    void setTiming(const Timing& timing);
    /** The tests' clocks in place of the system's; a null one keeps the system's. */
    void setClocks(Clock wallSeconds, Clock monotonicMs);

    /**
     * Rule 13: a founder or a moderator hid the list (hidden) or showed it. Held at once, the line
     * of rule 26 told with no member (ours), the screens told, and the state sent to the group with
     * bit 0, now or when the 30 s of the last one that went end (rule 15).
     */
    Change change(const QByteArray& chatId, bool hidden);

public slots:
    /** Core::groupHiddenListPacket: a 02 6D from a member, to the group or to us alone. */
    void onPacket(int group, const ToxPk& member, const QByteArray& packet, bool fromManager);
    /** Core::groupPeerCameOnline: a member joined, or came back online (rule 14). */
    void onPeerCameOnline(int group, const ToxPk& member);
    /**
     * Rule 28: the group was deleted from this device, or left with its history deleted: its state
     * goes, and a change of ours that waits goes nowhere. Leave and keep the history keeps it.
     */
    void onDeleted(const QByteArray& chatId);

signals:
    /** The state held for the group changed: what its screens show follows it (rules 17 to 25). */
    void changed(const QByteArray& chatId);
    /**
     * Rule 26: a line for the group's log, that member (its key in the group; none for our own
     * change) hid the list (hidden) or made it visible.
     */
    void lineTaken(const QByteArray& chatId, const ToxPk& member, bool hidden);

private:
    /** The pace of our changes of one group, and the timer of the one that waits. */
    struct Pace;

    void sendChange(int group, const Air::GroupHiddenList::State& state);
    /** The change of ours that waited goes now, if it is still ours and still the one held. */
    void sendDue(const QByteArray& chatId);
    void scheduleDue(const QByteArray& chatId);
    void saved();
    quint64 nowSeconds() const;
    qint64 nowMs() const;
    int joinDelayMs() const;

    ICoreGroupHiddenList& net;
    Air::LocalStore& store;
    StoreChanged storeChanged;
    Timing timing;
    Clock wallClock;
    Clock monotonicClock;
    QElapsedTimer monotonic;
    QHash<QByteArray, std::shared_ptr<Pace>> paces;
};
