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

#include "src/core/icoregroupmoderation.h"
#include "src/core/toxpk.h"
#include "src/model/air/airgroupmoderation.h"

#include <QByteArray>
#include <QElapsedTimer>
#include <QHash>
#include <QObject>
#include <QVector>

#include <functional>
#include <memory>

namespace Air {
class LocalStore;
}

/**
 * KHANDAQ (task 51, GRP-33, docs/GROUP-MODERATION.md): a group's moderation on this device, on the
 * thread of the window, over what toxcore gives (ICoreGroupModeration) and the local store:
 * - it takes the entries of a 02 6F from a founder or a moderator and keeps them (rules 12 to 16
 *   and 73), and tells what a deletion or a purge takes from the rows here (rules 30, 31 and 34);
 * - as a manager it sends the state to a peer that joins and removes a banned one (rules 24 and
 *   28), and answers an ask within its pace (rule 27); as a joiner it asks the managers whose
 *   states differ, one at a time (rule 25);
 * - a manager's action here is held at once and goes to the group with bit 0 (rules 8, 13, 23
 *   and 43);
 * - our own device, removed by toxcore or banned by a manager, leaves the group (rules 39 to 41).
 * The rules themselves are Air::GroupModeration's. Logs name a group by its local number and say
 * how many entries came or went, never a key or a name (rule 77).
 */
class GroupModerationService : public QObject
{
    Q_OBJECT
public:
    /** The store changed: it is written a moment later (AirLocal::groupModerationChanged). */
    using StoreChanged = std::function<void()>;
    /** A clock: seconds since 1970 for an entry's at, a monotonic one in ms for the answers. */
    using Clock = std::function<qint64()>;
    /** A random draw from 0 to bound, both included, in ms. */
    using Draw = std::function<qint64(qint64 bound)>;

    /** The times of the contract, shorter in the tests. */
    struct Timing
    {
        /**
         * How long one second of the delays of rules 24, 25 and 28 lasts here, in ms: the state
         * 5 to 11 s after a join, an ask's 10 s, a banned peer's removal 3 s or 5 to 9 s after it.
         */
        int secondMs = 1000;
    };

    /** What an action made here came to. */
    enum class Result
    {
        /** Its entries are held here and went to the group (rule 23). */
        Done,
        /**
         * Not a founder or moderator of the group now, a member whom rule 1 keeps from us, our own
         * key, no member, nothing to do, or a group that toxcore does not hold (rules 1 and 3).
         */
        NotAllowed,
        /** The group is not connected on this device (rule 3): nothing is kept to go later. */
        NotConnected,
        /** An entry would not read (rule 18): a text of id 0, a file whose id is not 32 bytes. */
        Failed,
    };

    /**
     * What a manager does at once (rules 8, 10 and 43), in the order its entries go: the deletion
     * of each message chosen, Delete all from, Ban, or Unban.
     */
    class Action
    {
    public:
        /** The deletion of a member's text by its id, the u32 of its 01 42 (rule 18). */
        Action& deleteText(const ToxPk& author, quint32 textId);
        /** The deletion of a member's file by its 32-byte id (rule 18). */
        Action& deleteFile(const ToxPk& author, const QByteArray& fileId);
        /** Delete all from: every message of the group that the member sent up to now (rule 31). */
        Action& purge(const ToxPk& author);
        Action& ban(const ToxPk& author);
        Action& unban(const ToxPk& author);
        bool isEmpty() const;

    private:
        friend class GroupModerationService;

        /** One entry of the action, before its at, which the writer sets (rule 13). */
        struct Wanted
        {
            quint8 kind = 0;
            ToxPk key;
            quint8 anchorKind = 0;
            QByteArray anchor;
        };
        QVector<Wanted> wanted;
    };

    GroupModerationService(ICoreGroupModeration& net, Air::LocalStore& store,
                           StoreChanged storeChanged, QObject* parent = nullptr);
    ~GroupModerationService() override;
    GroupModerationService(const GroupModerationService&) = delete;
    GroupModerationService& operator=(const GroupModerationService&) = delete;

    void setTiming(const Timing& timing);
    /** The tests' clocks in place of the system's; a null one keeps the system's. */
    void setClocks(Clock wallSeconds, Clock monotonicMs);
    /** The tests' draw in place of the system's; a null one keeps the system's. */
    void setDraw(Draw draw);

    /**
     * A manager's action here (rules 1, 3, 8, 13, 23 and 43): each entry gets its at after what is
     * held for its key, is held at once and goes to the group with bit 0, 18 to a packet; then the
     * screens are told, and what its deletions and its purge take from the rows here. Nothing of
     * it is done unless it is done whole. The removal of a member it bans is a step of its own
     * (removeTheBanned).
     */
    Result act(const QByteArray& chatId, const Action& action);
    /**
     * Rule 8, step 3, once the entries of an action went and ours after them by 01 42, whether
     * those went or not: the member of each ban of the action is removed while the ban is held
     * and toxcore lists them. toxcore makes a moderator that the founder bans a member first.
     */
    void removeTheBanned(const QByteArray& chatId, const Action& action);

    /** Whether the key is banned here (rule 11). */
    bool banned(const QByteArray& chatId, const ToxPk& key) const;
    /** The bans held, the newest first, of two at one second the smaller key first (rule 44). */
    QVector<Air::GroupModeration::Entry> bans(const QByteArray& chatId) const;
    /** How many entries are held for the group (rule 19). */
    int heldCount(const QByteArray& chatId) const;
    /**
     * Rules 32 and 36 for what comes live from author now: a message, a file, an edit, a
     * reaction or their own delete; a text by its anchor of kind 01, a file by its anchor of kind
     * 02, an edit or a reaction with none. While the author is banned here none of it is taken but
     * their own delete. True for a group with nothing held.
     */
    bool admitsLive(const QByteArray& chatId, const ToxPk& author, Air::GroupModeration::What what,
                    quint8 anchorKind, const QByteArray& anchor) const;

    /**
     * Core::groupModerationPacket: a 02 6F or a 02 70 from a member, to the group or to us alone
     * (rule 22), with the sender's role as toxcore gave it at the packet's moment (rules 14 and
     * 21).
     */
    void onPacket(int group, const ToxPk& sender, Air::GroupModeration::Role senderRole,
                  const QByteArray& packet);
    /** toxcore's join of another peer (rules 24 and 28). */
    void onPeerJoined(int group, const ToxPk& member);
    /** A manager made the peer a member, from observer or from moderator: a join (rule 24). */
    void onMadeMember(int group, const ToxPk& member);
    /** toxcore's join of our own: three asks again (rule 25). */
    void onSelfJoined(int group);
    /** toxcore removed us, by its moderation event of a kick of our own peer (rules 39 and 42). */
    void onRemoved(int group);
    /**
     * Rule 74: the group was deleted from this device, or left with its history deleted: its
     * entries go, and an ask that waits goes nowhere. Leave and keep the history keeps them.
     */
    void onDeleted(const QByteArray& chatId);

signals:
    /** The entries held for the group changed: the ban list and the menus follow them. */
    void changed(const QByteArray& chatId);
    /**
     * A deletion or a purge taken, ours or a manager's: what it takes from the rows here (rules
     * 30, 31 and 34). moment: taken at the moment of the action, ours or with bit 0 (rule 31).
     */
    void rowsTaken(const QByteArray& chatId, const Air::GroupModeration::Entry& entry, bool moment);
    /**
     * Our own device leaves the group (rules 39 to 41): toxcore removed us, or a ban of our key
     * was taken. The window leaves it in toxcore and keeps it, with its history, as a group that
     * we left with the line.
     */
    void leaving(const QByteArray& chatId, Air::GroupModeration::Line line);

private:
    /**
     * What this device asks and answers in one group: the asks of its join, the timer of the one
     * that waits, and the pace of its answers (rules 25 and 27).
     */
    struct Exchange;

    std::shared_ptr<Exchange> exchangeOf(const QByteArray& chatId);
    /**
     * Rule 1: our own role for our key; else toxcore's while it lists the member, else the one
     * this device kept for the key (docs/MEMBERS.md), else member.
     */
    Air::GroupModeration::Role roleOf(int group, const QByteArray& chatId, const ToxPk& key) const;
    void takeEntries(int group, const QByteArray& chatId, const ToxPk& sender,
                     Air::GroupModeration::Role senderRole, const QByteArray& packet);
    void takeState(int group, const QByteArray& chatId, const ToxPk& sender,
                   Air::GroupModeration::Role senderRole, const QByteArray& packet);
    /** Rule 25: the next manager whose state differs from what is held now, once none waits. */
    void askNext(int group, const QByteArray& chatId);
    /** The 10 s of the ask that waits ran out: the next one is asked. */
    void askWaitEnded(const QByteArray& chatId);
    /** The last packet of an answer came from senderKey: the next one is asked. */
    void answerEnded(int group, const QByteArray& chatId, const QString& senderKey);
    /** A peer joined, or was made a member (join false), as toxcore gave it (rules 24 and 28). */
    void joined(int group, const ToxPk& member, bool join);
    /** Rule 28: the ban held for the member, private, with no flag. */
    void sendBan(int group, const QByteArray& chatId, const ToxPk& member);
    void removeBanned(const QByteArray& chatId, const ToxPk& member);
    void sendState(const QByteArray& chatId, const ToxPk& member);
    void hold(const QByteArray& chatId, const Air::GroupModeration::Store& held);
    void saved();
    quint64 nowSeconds() const;
    qint64 nowMs() const;
    /** A delay of the contract in its own ms, as this device's ms. */
    int scaled(qint64 contractMs) const;
    qint64 draw(qint64 bound) const;

    ICoreGroupModeration& net;
    Air::LocalStore& store;
    StoreChanged storeChanged;
    Timing timing;
    Clock wallClock;
    Clock monotonicClock;
    Draw drawn;
    QElapsedTimer monotonic;
    QHash<QByteArray, std::shared_ptr<Exchange>> exchanges;
};
