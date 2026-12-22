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

#include "src/model/air/airgroup.h"

#include <QByteArray>
#include <QString>
#include <QStringList>
#include <QVector>
#include <QtGlobal>

namespace Air {

/**
 * KHANDAQ (task 46, GRP-31, 23.12.2026): a group's member list hidden from its ordinary members,
 * the one rule of every Khandaq client (docs/GROUP-HIDDEN-LIST.md; its cases,
 * tools/groups/hidden_list_vectors.json, are run by test_airgrouphiddenlist). A port of Android's
 * GroupHiddenListRules and iOS's OCTGroupHiddenList.
 *
 * Pure: the packet 02 6D (section 3), which state is taken (section 2), what goes to a member who
 * joins (section 4), the pace of a setter's changes (rule 15) and what the screens show (sections 5
 * and 6). What toxcore, the store and the clock say comes in from the caller.
 */
namespace GroupHiddenList {

/** The NGC custom packets of Khandaq start so (DESIGN-ngc-signed-history-sync.md). */
constexpr quint8 magic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr int magicSize = 6;
constexpr quint8 version = 0x02;
constexpr quint8 pktState = 0x6D;
/** magic | 02 | 6D | flags u8 | setAt u64 big-endian | hidden u8. */
constexpr int stateSize = 18;
/** Bit 0 of flags: a change, which its setter sends to the whole group (rule 10). */
constexpr quint8 flagChange = 0x01;
/** A state set further ahead of our clock than this is dropped (rule 8). */
constexpr quint64 clockSlackSeconds = 300;
/** The second send to a member who joins: so long after the first, and up to so much more (rule 14). */
constexpr int joinDelayMs = 5000;
constexpr int joinJitterMs = 6000;
/** A setter sends at most one change of a group to it in this time (rule 15). */
constexpr qint64 changeMs = 30000;

/** Why a packet or a state is dropped, as the vectors name it (reasonName). */
enum class Reason
{
    None,
    NotThisPacket,
    Length,
    Time,
    Hidden,
    Role,
    Community,
    Future,
};

/** The name of the vectors: "notThisPacket", "length", ...; empty for None. */
QString reasonName(Reason reason);

/**
 * One group's state (rule 5): when it was set, in seconds since 1970, and whether the list is
 * hidden. setAt 0 is no state, as no packet of 0 is read (rule 11): a group that never heard one.
 */
struct State
{
    quint64 setAt = 0;
    bool hidden = false;

    /** No state is held (setAt 0): the list is shown. */
    bool isEmpty() const;
    bool operator==(const State& other) const;
    bool operator!=(const State& other) const;
};

/** What a 02 6D says; ok false when a receiver drops it (rule 11), with why. */
struct Read
{
    bool ok = false;
    Reason reason = Reason::None;
    State state;
    /** Bit 0 of its flags; the other bits are read past. */
    bool change = false;
};

/** Of two states, which one stands (rule 6). */
enum class Outcome
{
    Newer,
    Same,
    Older,
    Dropped,
};

/** The line of rule 26 a state taken adds to the group's log. */
enum class Line
{
    None,
    Hid,
    Showed,
};

/** What a member holds after a 02 6D (rules 6, 8 and 9). */
struct Taken
{
    Outcome outcome = Outcome::Dropped;
    /** Why it was dropped; None for the other outcomes. */
    Reason reason = Reason::None;
    /** The state held after it: the one taken, or the one held before (empty for none). */
    State held;
    Line line = Line::None;
};

/** Whether the packet is a 02 6D, whatever its length past its head: its readers name their ids. */
bool isOurs(const QByteArray& packet);
/** A 02 6D of these fields, as the vectors build one. */
QByteArray packetOf(quint8 flags, quint64 setAt, quint8 hidden);
/** The 02 6D of a state: with bit 0 to the whole group at a change (rule 12), without it privately. */
QByteArray packet(const State& state, bool change);
/** Reads a 02 6D (rule 11): one of any length but 18, with setAt 0 or hidden over 1, is dropped. */
Read read(const QByteArray& packet);
/** 1 when a is newer than b, -1 when it is older, 0 for the same (rule 6: at one second, hidden wins). */
int compare(const State& a, const State& b);
/**
 * What a member holds after a 02 6D from a peer whose role toxcore gives now (rule 8): nothing in
 * Khandaq Community, nothing that is not read, nothing but from a founder or a moderator
 * (fromManager; a role not known is neither), nothing set past nowS + 300 s (compared unsigned),
 * and only a state newer than the one held. A state taken with bit 0 that changes what is shown
 * adds its line (rule 26).
 */
Taken take(const State& held, const QByteArray& packet, bool fromManager, bool community,
           quint64 nowS);
/** Rule 26: the line of a state taken over before (empty: shown), only with bit 0. */
Line lineOf(bool change, const State& before, const State& after);
/** The words of a line in the log and the vectors: "hid", "showed"; empty for None. */
QString lineKey(Line line);
/** The line of those words; None for any other. */
Line lineNamed(const QString& key);
/** Rule 7: what a setter writes, max(now, held + 1); now when nothing is held. */
quint64 setAtFor(const State& held, quint64 nowS);
/**
 * Rule 14: whether we send the state we hold to a member who joins, at once and again later: a
 * founder or a moderator now (weManage), never in Khandaq Community, holding a state.
 */
bool sendsAtJoin(bool community, bool weManage, const State& held);
/**
 * Rule 17: whether the list is hidden from us: an ordinary member (not a founder or a moderator
 * now; a group we left counts as one), holding a state that says hidden, never in Khandaq
 * Community.
 */
bool hiddenFrom(bool community, bool weManage, const State& held);
/** Rule 18: whether the list shows a row: all of them unless hidden from us; then you and the managers. */
bool showsRow(bool hiddenView, bool manager, bool you);
/** Rule 21: whether the list of @mentions offers a member: the managers and the authors the log keeps. */
bool mentionable(bool hiddenView, bool manager, bool author);
/** Rule 22: whether Add to contacts, or any other way to ask a member, is offered: the managers alone. */
bool offersContact(bool hiddenView, bool manager);
/** Rule 23: whether the lines of another member's join, exit and change of name are written. */
bool writesPeerLines(bool hiddenView);
/** Rule 23: whether the line of another member's new role is written: "is now a moderator" always. */
bool writesRoleLine(bool hiddenView, GroupRole newRole);
/** Rule 25: whether the switch is offered: to a founder or a moderator, never in Khandaq Community. */
bool switchOffered(bool community, bool weManage);
/** A founder or a moderator. */
bool isManager(GroupRole role);
/**
 * Rule 22: whether key has the form of a member's key, 64 ASCII hexadecimal digits in either case.
 * Any other, the empty one too, is nobody's: the list hides nobody by it. One of that form whose
 * role nothing knows is an ordinary member's.
 */
bool isMemberKey(const QString& key);

/**
 * Rule 18 on the rows of a list (Air::sortedRoster): those it shows while the list is hidden from
 * us, in their order: you, the founder and the moderators by the role the list knows each by; all
 * of them otherwise.
 */
QVector<GroupMember> shownMembers(const QVector<GroupMember>& members, bool hiddenView);

/**
 * Rule 15: when a setter's changes of one group go to it. The first goes at once; one made within
 * 30 s of the last that went waits for the end of those 30 s, and only the last of those waiting
 * goes then. Times are a monotonic clock's, in milliseconds.
 */
class ChangePace
{
public:
    /** A change made at nowMs: true when it goes now; false when it waits (it is the one waiting). */
    bool change(qint64 nowMs, const State& state);
    /** When the change waiting goes; -1 when none waits. */
    qint64 dueAtMs() const;
    /** The change waiting, once its time came at nowMs: it goes, and the next 30 s count from then. */
    bool takeDue(qint64 nowMs, State* due);
    /** Nothing waits any more. */
    void drop();
    bool waits() const;

private:
    bool sentOnce = false;
    qint64 sentAtMs = 0;
    bool waitingAny = false;
    State waiting;
};

/** A row of a list for view: its key in the group, whether a founder or a moderator, whether old. */
struct Row
{
    QString key;
    bool manager = false;
    bool old = false;
};

/** What the screens show by our role and the state held (sections 5 and 6), as the vectors say it. */
struct View
{
    bool hidden = false;
    /** The keys of the rows the list shows, upper case, in their order. */
    QStringList list;
    /** Whether the heading "Not seen for a long time" stands: an old row is shown. */
    bool oldHeading = false;
    /** Whether "The other members are hidden" stands under the rows: a row is left out. */
    bool othersLine = false;
    /** The keys @mentions offer, you left out, sorted. */
    QStringList mentions;
    /** The keys whose page and menu may offer Add to contacts, sorted. */
    QStringList contactsOffer;
    bool peerLines = true;
    /** The new roles of another member whose line is written, in the order moderator, member, observer. */
    QVector<GroupRole> roleLines;
    bool ownLines = true;
    /** Every author named in the log, sorted: their messages keep their names (rule 24). */
    QStringList namedAuthors;
    bool controlOffered = false;
    bool controlOn = false;
    bool controlEnabled = false;
};

View view(bool community, bool weManage, const State& held, bool connected, const QString& you,
          const QVector<Row>& rows, const QStringList& authors);

} // namespace GroupHiddenList
} // namespace Air
