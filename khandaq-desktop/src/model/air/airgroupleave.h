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

#include <QByteArray>
#include <QHash>
#include <QList>
#include <QString>
#include <QVector>
#include <QtGlobal>

#include <cstddef>
#include <cstdint>

namespace Air {

// QA live F11: the leave notice. toxcore sends the same QUIT when a member leaves a group and when its
// app simply closes (tox_kill sends it for every group, with no part message), so Android dropped QA
// Windows from a group when its window closed, and iOS said it had left. A Khandaq client that leaves
// says so first: to the whole group, lossless, right before tox_group_leave, and never when the app
// closes, rejoins a group or disconnects from one. The standard NGC header and the next free Khandaq id
// (0x41-0x43 are the edits, deletes and reactions): magic(6) | 0x01 | 0x44, nothing after it.
// The same packet on Android (GroupPeerKeys) and on iOS (OCTSubmanagerGroupsImpl).
QByteArray groupLeaveNoticePacket();

// A later version may add bytes after the header; they are not read.
bool isGroupLeaveNotice(const uint8_t* data, size_t length);

// QA live F11: the members of each group that said they are leaving. Such a member is gone at
// once: over a TCP relay the QUIT that follows is often lost, and toxcore drops the member only
// when it times out, about a minute later. The member stays hidden while its notice waits for the
// exit (windowMs) and after that exit: toxcore keeps a member that exited once more for a while,
// unconfirmed and nameless. A notice that no exit follows lapses, and the member shows again if
// toxcore still has it. Android (GroupPeerKeys) and iOS (OCTSubmanagerGroupsImpl) keep the same
// rule.
// KHANDAQ (inbox #105, docs/MEMBERS.md): a member that is gone is one again when its key joins,
// when a live text comes from it liveTextAfterMs or more after it went, or when toxcore lists it,
// confirmed, and no exit is waited for. A join alone ended it: one this device missed left the
// member out of the list and the numbers for as long as the app ran.
class GroupLeaveNotices
{
public:
    static constexpr qint64 windowMs = 5 * 60 * 1000;
    // KHANDAQ (inbox #105): a removal leaves a moment in which toxcore still hands over what the
    // member sent.
    static constexpr qint64 liveTextAfterMs = 10 * 1000;

    // The member with this key, peer id now, said it is leaving.
    void note(int group, const QByteArray& publicKey, uint32_t peerId, qint64 nowMs);
    // KHANDAQ (inbox #50): we removed the member with this key. toxcore drops it at its next
    // iteration with no exit to call back (gc_kick_peer): it is gone at once, as after the exit a
    // notice waited for. KHANDAQ (inbox #105): for windowMs, well past that iteration, though
    // toxcore lists it.
    void removed(int group, const QByteArray& publicKey, qint64 nowMs);
    // The key joined the group: it is a member again.
    void joined(int group, const QByteArray& publicKey);
    // KHANDAQ (inbox #105): a live text, public or private, came from the key. True when it is a
    // member again.
    bool liveText(int group, const QByteArray& publicKey, qint64 nowMs);
    // A peer exited. True when it is the exit a notice waited for.
    bool exited(int group, uint32_t peerId, qint64 nowMs);
    bool hides(int group, const QByteArray& publicKey, qint64 nowMs) const;
    // KHANDAQ (inbox #105): toxcore lists the key, confirmed. True when it is hidden all the same;
    // else it is a member again.
    bool hidesListed(int group, const QByteArray& publicKey, qint64 nowMs);
    // Whether any member of the group is hidden or waited for: the peer list is filtered only then.
    bool hidesAny(int group) const;
    // We left the group, or it is gone.
    void forgetGroup(int group);

private:
    enum class State
    {
        // It said it is leaving: its exit is waited for.
        Waiting,
        Exited,
        // By us: no exit comes for it.
        Removed,
    };

    struct Notice
    {
        uint32_t peerId = 0;
        qint64 atMs = 0;
        State state = State::Waiting;
    };

    static bool inWindow(const Notice& notice, qint64 nowMs);

    QHash<int, QHash<QByteArray, Notice>> groups;
};

// QA live F11: our own leaves, which wait for their notice. toxcore deletes a group at the
// tox_iterate after tox_group_leave, and with it the connections that still carry the notice: the
// notice got one try, and over a TCP relay it was sometimes lost, so the members listed us until
// toxcore timed us out, about a minute later. So a group whose notice was queued for another member
// stays in toxcore for delayMs, and is left then; for the person it is gone at once, and nothing of
// it is shown meanwhile. The chat ids are kept with the profile until the save without the group:
// a leave that a crash cut short is finished at the next start.
class PendingGroupLeaves
{
public:
    // toxcore resends a lossless packet that was not acknowledged about 3, 5 and 9 seconds after
    // it was first sent (gcc_resend_packets in group_connection.c): the wait covers all three.
    static constexpr qint64 delayMs = 12 * 1000;

    struct Leave
    {
        int group = -1;
        QByteArray chatId;
        QByteArray partMessage;
        qint64 dueMs = 0;
    };

    // We leave the group with this number and chat id, delayMs after nowMs. A leave that was
    // pending for the same number or the same chat id is replaced.
    void record(int group, const QByteArray& chatId, const QByteArray& partMessage, qint64 nowMs);
    // The leaves that are due at nowMs, taken out, in the order they were recorded.
    QVector<Leave> takeDue(qint64 nowMs);
    // Every leave, taken out: the profile closes.
    QVector<Leave> takeAll();
    // The leave pending for this chat id, taken out: the group is joined again. False when none is.
    bool cancel(const QByteArray& chatId, Leave* cancelled = nullptr);
    bool containsGroup(int group) const;
    // The number of the group whose leave is pending with this chat id; -1 when none is.
    int groupOf(const QByteArray& chatId) const;
    QList<QByteArray> chatIds() const;

    // What the profile keeps: the chat ids in hex, one per line.
    static QString store(const QList<QByteArray>& chatIds);
    // The chat ids that store() wrote. A line that holds no chat id, or one seen before, is
    // skipped.
    static QList<QByteArray> parseStore(const QString& stored);

private:
    QVector<Leave> leaves;
};

/**
 * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8): what this device holds of a group as it is left,
 * deleted and joined again: whether we are a member, whether its row is in the chat list, and how many of
 * its messages stay here. A group left with its history stays in the list, read only (rule 2).
 */
struct GroupLeaveState
{
    bool member = true;
    bool row = true;
    int history = 0;

    bool operator==(const GroupLeaveState& other) const;
};

/** What happens to the group: Leave the group, Delete (rule 5), or a join again (rule 4). */
enum class GroupLeaveEvent
{
    Leave,
    Delete,
    JoinAgain,
};

/** The choice made in the question an event asks: Leave and keep the history, ... and delete it, Cancel. */
enum class GroupLeaveChoice
{
    Keep,
    Delete,
    Cancel,
};

/**
 * The question an event asks: "Leave %1?" with Leave and keep the history, Leave and delete the history
 * and Cancel (rule 1); "Delete %1?" with Delete and Cancel (rule 5); none for a join again.
 */
enum class GroupLeaveAsk
{
    None,
    Leave,
    Delete,
};

/** One step of section 8: the question asked, what the client does, and what stays. */
struct GroupLeaveStep
{
    GroupLeaveAsk ask = GroupLeaveAsk::None;
    /** The client leaves the group in toxcore now: the leave notice, then tox_group_leave. */
    bool leaves = false;
    /** The chat, its history and its files go from this device, as Delete takes them (rules 3 and 5). */
    bool deletes = false;
    GroupLeaveState after;
};

/**
 * The step an event takes the group through, with the choice made in its question (none is read for
 * a join again). Leave is asked only of a group we are in; Delete of a group we are in leaves it first;
 * a group joined again is the same chat while its row stayed, a new one with no history otherwise.
 */
GroupLeaveStep groupLeaveStep(const GroupLeaveState& before, GroupLeaveEvent event,
                              GroupLeaveChoice choice);

/** In place of the field: the field while we are a member, "You left this group." while the row stays. */
enum class GroupFieldShown
{
    Write,
    LeftBar,
    None,
};
GroupFieldShown groupFieldShown(const GroupLeaveState& state);

/** The last action of the group's dossier: Leave the group while we are a member, Delete once left. */
enum class GroupDossierEnd
{
    Leave,
    Delete,
    None,
};
GroupDossierEnd groupDossierEnd(const GroupLeaveState& state);

} // namespace Air
