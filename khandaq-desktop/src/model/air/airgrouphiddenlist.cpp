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

#include "airgrouphiddenlist.h"

#include <QSet>

#include <algorithm>

namespace Air {
namespace GroupHiddenList {

namespace {
// The packet head: the magic, the version and the packet id; then the fields of section 3.
constexpr int headSize = magicSize + 2;
constexpr int flagsAt = headSize;
constexpr int setAtAt = flagsAt + 1;
constexpr int hiddenAt = setAtAt + 8;
static_assert(hiddenAt + 1 == stateSize, "02 6D: the head, flags, setAt and hidden");
static_assert(sizeof(magic) == static_cast<size_t>(magicSize), "magicSize counts magic");

quint8 byteAt(const QByteArray& packet, int at)
{
    return static_cast<quint8>(packet.at(at));
}

Read dropped(Reason reason)
{
    Read out;
    out.reason = reason;
    return out;
}

Taken outcome(Outcome kind, Reason reason, const State& held, Line line)
{
    Taken out;
    out.outcome = kind;
    out.reason = reason;
    out.held = held;
    out.line = line;
    return out;
}
} // namespace

QString reasonName(Reason reason)
{
    switch (reason) {
    case Reason::NotThisPacket:
        return QStringLiteral("notThisPacket");
    case Reason::Length:
        return QStringLiteral("length");
    case Reason::Time:
        return QStringLiteral("time");
    case Reason::Hidden:
        return QStringLiteral("hidden");
    case Reason::Role:
        return QStringLiteral("role");
    case Reason::Community:
        return QStringLiteral("community");
    case Reason::Future:
        return QStringLiteral("future");
    case Reason::None:
        break;
    }
    return QString();
}

bool State::isEmpty() const
{
    return setAt == 0;
}

bool State::operator==(const State& other) const
{
    return setAt == other.setAt && hidden == other.hidden;
}

bool State::operator!=(const State& other) const
{
    return !(*this == other);
}

bool isOurs(const QByteArray& packet)
{
    if (packet.size() < headSize) {
        return false;
    }
    for (int i = 0; i < magicSize; ++i) {
        if (byteAt(packet, i) != magic[i]) {
            return false;
        }
    }
    return byteAt(packet, magicSize) == version && byteAt(packet, magicSize + 1) == pktState;
}

QByteArray packetOf(quint8 flags, quint64 setAt, quint8 hidden)
{
    QByteArray out;
    out.reserve(stateSize);
    for (const quint8 byte : magic) {
        out.append(static_cast<char>(byte));
    }
    out.append(static_cast<char>(version));
    out.append(static_cast<char>(pktState));
    out.append(static_cast<char>(flags));
    for (int shift = 56; shift >= 0; shift -= 8) {
        out.append(static_cast<char>((setAt >> shift) & 0xFF));
    }
    out.append(static_cast<char>(hidden));
    return out;
}

QByteArray packet(const State& state, bool change)
{
    return packetOf(change ? flagChange : 0, state.setAt, state.hidden ? 1 : 0);
}

Read read(const QByteArray& packet)
{
    if (!isOurs(packet)) {
        return dropped(Reason::NotThisPacket);
    }
    if (packet.size() != stateSize) {
        return dropped(Reason::Length);
    }
    quint64 setAt = 0;
    for (int i = 0; i < 8; ++i) {
        setAt = (setAt << 8) | byteAt(packet, setAtAt + i);
    }
    const quint8 hidden = byteAt(packet, hiddenAt);
    if (setAt == 0) {
        return dropped(Reason::Time);
    }
    if (hidden > 1) {
        return dropped(Reason::Hidden);
    }
    Read out;
    out.ok = true;
    out.state.setAt = setAt;
    out.state.hidden = hidden == 1;
    out.change = (byteAt(packet, flagsAt) & flagChange) != 0;
    return out;
}

int compare(const State& a, const State& b)
{
    if (a.setAt != b.setAt) {
        return a.setAt > b.setAt ? 1 : -1;
    }
    if (a.hidden == b.hidden) {
        return 0;
    }
    return a.hidden ? 1 : -1;
}

Taken take(const State& held, const QByteArray& packet, bool fromManager, bool community,
           quint64 nowS)
{
    if (community) {
        return outcome(Outcome::Dropped, Reason::Community, held, Line::None);
    }
    const Read got = read(packet);
    if (!got.ok) {
        return outcome(Outcome::Dropped, got.reason, held, Line::None);
    }
    if (!fromManager) {
        return outcome(Outcome::Dropped, Reason::Role, held, Line::None);
    }
    // Unsigned, as the reference: a time with its top bit set is far ahead, never before 1970.
    if (got.state.setAt > nowS + clockSlackSeconds) {
        return outcome(Outcome::Dropped, Reason::Future, held, Line::None);
    }
    const int order = held.isEmpty() ? 1 : compare(got.state, held);
    if (order > 0) {
        return outcome(Outcome::Newer, Reason::None, got.state,
                       lineOf(got.change, held, got.state));
    }
    return outcome(order == 0 ? Outcome::Same : Outcome::Older, Reason::None, held, Line::None);
}

Line lineOf(bool change, const State& before, const State& after)
{
    const bool wasHidden = !before.isEmpty() && before.hidden;
    if (!change || after.hidden == wasHidden) {
        return Line::None;
    }
    return after.hidden ? Line::Hid : Line::Showed;
}

QString lineKey(Line line)
{
    switch (line) {
    case Line::Hid:
        return QStringLiteral("hid");
    case Line::Showed:
        return QStringLiteral("showed");
    case Line::None:
        break;
    }
    return QString();
}

Line lineNamed(const QString& key)
{
    if (key == lineKey(Line::Hid)) {
        return Line::Hid;
    }
    if (key == lineKey(Line::Showed)) {
        return Line::Showed;
    }
    return Line::None;
}

quint64 setAtFor(const State& held, quint64 nowS)
{
    if (held.isEmpty()) {
        return nowS;
    }
    return std::max(nowS, held.setAt + 1);
}

bool sendsAtJoin(bool community, bool weManage, const State& held)
{
    return !community && weManage && !held.isEmpty();
}

bool hiddenFrom(bool community, bool weManage, const State& held)
{
    return !community && !held.isEmpty() && held.hidden && !weManage;
}

bool showsRow(bool hiddenView, bool manager, bool you)
{
    return !hiddenView || you || manager;
}

bool mentionable(bool hiddenView, bool manager, bool author)
{
    return !hiddenView || author || manager;
}

bool offersContact(bool hiddenView, bool manager)
{
    return !hiddenView || manager;
}

bool writesPeerLines(bool hiddenView)
{
    return !hiddenView;
}

bool writesRoleLine(bool hiddenView, GroupRole newRole)
{
    return !hiddenView || newRole == GroupRole::Moderator;
}

bool switchOffered(bool community, bool weManage)
{
    return !community && weManage;
}

bool isManager(GroupRole role)
{
    return role == GroupRole::Founder || role == GroupRole::Moderator;
}

bool isMemberKey(const QString& key)
{
    if (key.size() != 64) {
        return false;
    }
    for (const QChar c : key) {
        // ASCII ranges, not a test of digits: those of other scripts (U+0663) are no hex.
        const ushort u = c.unicode();
        if (!((u >= '0' && u <= '9') || (u >= 'a' && u <= 'f') || (u >= 'A' && u <= 'F'))) {
            return false;
        }
    }
    return true;
}

QVector<GroupMember> shownMembers(const QVector<GroupMember>& members, bool hiddenView)
{
    if (!hiddenView) {
        return members;
    }
    QVector<GroupMember> shown;
    for (const GroupMember& member : members) {
        if (showsRow(hiddenView, isManager(member.role), member.isSelf)) {
            shown.append(member);
        }
    }
    return shown;
}

bool ChangePace::change(qint64 nowMs, const State& state)
{
    if (!sentOnce || nowMs - sentAtMs >= changeMs || nowMs < sentAtMs) {
        sentOnce = true;
        sentAtMs = nowMs;
        waitingAny = false;
        waiting = State();
        return true;
    }
    waitingAny = true;
    waiting = state;
    return false;
}

qint64 ChangePace::dueAtMs() const
{
    return waitingAny ? sentAtMs + changeMs : -1;
}

bool ChangePace::takeDue(qint64 nowMs, State* due)
{
    if (!waitingAny || nowMs < sentAtMs + changeMs) {
        return false;
    }
    if (due) {
        *due = waiting;
    }
    waitingAny = false;
    waiting = State();
    sentAtMs += changeMs;
    return true;
}

void ChangePace::drop()
{
    waitingAny = false;
    waiting = State();
}

bool ChangePace::waits() const
{
    return waitingAny;
}

View view(bool community, bool weManage, const State& held, bool connected, const QString& you,
          const QVector<Row>& rows, const QStringList& authors)
{
    View out;
    out.hidden = hiddenFrom(community, weManage, held);
    const QString own = you.toUpper();
    QSet<QString> wrote;
    for (const QString& author : authors) {
        wrote.insert(author.toUpper());
    }
    for (const Row& row : rows) {
        const QString key = row.key.toUpper();
        const bool isYou = key == own;
        if (showsRow(out.hidden, row.manager, isYou)) {
            out.list.append(key);
            out.oldHeading = out.oldHeading || row.old;
        }
        if (isYou) {
            continue;
        }
        if (mentionable(out.hidden, row.manager, wrote.contains(key))) {
            out.mentions.append(key);
        }
        if (offersContact(out.hidden, row.manager)) {
            out.contactsOffer.append(key);
        }
    }
    out.othersLine = out.list.size() < rows.size();
    out.mentions.sort();
    out.contactsOffer.sort();
    out.peerLines = writesPeerLines(out.hidden);
    for (const GroupRole role : {GroupRole::Moderator, GroupRole::Member, GroupRole::Observer}) {
        if (writesRoleLine(out.hidden, role)) {
            out.roleLines.append(role);
        }
    }
    out.ownLines = true;
    out.namedAuthors = wrote.values();
    out.namedAuthors.sort();
    out.controlOffered = switchOffered(community, weManage);
    out.controlOn = out.controlOffered && !held.isEmpty() && held.hidden;
    out.controlEnabled = out.controlOffered && connected;
    return out;
}

} // namespace GroupHiddenList
} // namespace Air
