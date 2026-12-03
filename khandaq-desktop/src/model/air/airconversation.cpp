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

#include "airconversation.h"

#include "src/model/names/namerules.h"

#include <QTime>
#include <QTimeZone>

#include <algorithm>

namespace Air {

namespace {
constexpr qint64 daySeconds = 86400;
constexpr qint64 weekSeconds = 7 * daySeconds;
constexpr int dayHours = 24;
/** A run of best hours this long or longer says nothing the strip does not. */
constexpr int bestHoursMaxLength = 20;

/** time, in the time zone of like. */
QDateTime inZoneOf(const QDateTime& time, const QDateTime& like)
{
    switch (like.timeSpec()) {
    case Qt::TimeZone:
        return time.toTimeZone(like.timeZone());
    case Qt::OffsetFromUTC:
        return time.toOffsetFromUtc(like.offsetFromUtc());
    case Qt::UTC:
    case Qt::LocalTime:
        break;
    }
    return time.toTimeSpec(like.timeSpec());
}

/** The clock time hour:00 of date, in the time zone of like. */
QDateTime atHour(const QDate& date, int hour, const QDateTime& like)
{
    const QTime time(hour, 0);
    switch (like.timeSpec()) {
    case Qt::TimeZone:
        return QDateTime(date, time, like.timeZone());
    case Qt::OffsetFromUTC:
        return QDateTime(date, time, Qt::OffsetFromUTC, like.offsetFromUtc());
    case Qt::UTC:
    case Qt::LocalTime:
        break;
    }
    return QDateTime(date, time, like.timeSpec());
}

QDateTime fromSeconds(qint64 seconds, const QDateTime& like)
{
    return inZoneOf(QDateTime::fromSecsSinceEpoch(seconds, Qt::UTC), like);
}
} // namespace

EntryStatus outgoingTextStatus(bool isSaved, bool isDelivered, bool handedOver, bool personOnline)
{
    if (isSaved) {
        return EntryStatus::None;
    }
    if (isDelivered) {
        return EntryStatus::Delivered;
    }
    if (!personOnline) {
        return EntryStatus::Transit;
    }
    return handedOver ? EntryStatus::Sent : EntryStatus::Sending;
}

EntryStatus directTextStatus(bool isSaved, bool isDelivered, bool gaveUp, bool handedOver,
                             bool personOnline)
{
    if (isSaved) {
        return EntryStatus::None;
    }
    if (isDelivered) {
        return EntryStatus::Delivered;
    }
    if (gaveUp) {
        return EntryStatus::Failed;
    }
    return outgoingTextStatus(false, false, handedOver, personOnline);
}

EntryStatus groupTextStatus(bool waits, bool gaveUp, bool isPrivate, int confirmations)
{
    if (gaveUp) {
        return EntryStatus::Failed;
    }
    if (waits) {
        return EntryStatus::Transit;
    }
    return !isPrivate && confirmations > 0 ? EntryStatus::Delivered : EntryStatus::Sent;
}

EntryStatus seenStatus(EntryStatus status, bool seen)
{
    return seen && (status == EntryStatus::Sent || status == EntryStatus::Delivered) ? EntryStatus::Seen
                                                                                     : status;
}

QString statusIconName(EntryStatus status)
{
    switch (status) {
    case EntryStatus::Transit:
    case EntryStatus::Sending:
        return QStringLiteral("clock");
    case EntryStatus::Sent:
        return QStringLiteral("check");
    case EntryStatus::Delivered:
    case EntryStatus::Seen:
        return QStringLiteral("check-double");
    case EntryStatus::Failed:
        return QStringLiteral("alert");
    case EntryStatus::None:
        break;
    }
    return QString{};
}

Delivery rowDelivery(EntryStatus status)
{
    switch (status) {
    case EntryStatus::Seen:
        return Delivery::Seen;
    case EntryStatus::Delivered:
        return Delivery::Delivered;
    case EntryStatus::Sent:
        return Delivery::Sent;
    case EntryStatus::Failed:
        return Delivery::Failed;
    case EntryStatus::Transit:
    case EntryStatus::Sending:
        return Delivery::Transit;
    case EntryStatus::None:
        break;
    }
    return Delivery::None;
}

bool startsRun(const RunKey& entry, const RunKey* previous)
{
    if (!previous) {
        return true;
    }
    if (previous->author != entry.author) {
        return true;
    }
    if (inZoneOf(previous->date, entry.date).date() != entry.date.date()) {
        return true;
    }
    return previous->date.secsTo(entry.date) >= runGapSeconds;
}

QString shortName(const QString& name)
{
    const QString trimmed = name.trimmed();
    // KHANDAQ (names, 30.11.2026): a fallback label or a name told apart by its key suffix
    // ("Member #A1B2C3", "Isa #A1B2C3") is whole or nothing: "#" never occurs in a name.
    if (trimmed.contains(QLatin1Char('#'))) {
        return trimmed;
    }
    int end = 0;
    while (end < trimmed.size() && !trimmed.at(end).isSpace()) {
        ++end;
    }
    return trimmed.left(end);
}

QString hintName(const QString& name)
{
    return name.trimmed();
}

QString authorName(const QString& name, bool personChat)
{
    return personChat ? shortName(name) : name.trimmed();
}

bool authorUnnamed(const QString& name, const QString& key)
{
    // KHANDAQ (names, 30.11.2026): no name is also one that cleans to nothing, a placeholder, a
    // label older versions kept for none, or the fallback label (NAMES.md §5.2).
    return Names::keptNameIsNone(name, key);
}

QString unnamedAuthorName(const QString& key)
{
    return Names::fallbackLabel(key, Names::Role::Member);
}

DayMarkKind dayMarkKind(const QDate& date, const QDate& today)
{
    if (date == today) {
        return DayMarkKind::Today;
    }
    if (date == today.addDays(-1)) {
        return DayMarkKind::Yesterday;
    }
    return DayMarkKind::Date;
}

LinkState linkState(const Reach& reach)
{
    switch (reach.kind) {
    case Reach::Kind::Direct:
        return LinkState::Direct;
    case Reach::Kind::Relay:
        return LinkState::Relay;
    case Reach::Kind::Away:
    case Reach::Kind::Pending:
    case Reach::Kind::Connecting:
    case Reach::Kind::Group:
    case Reach::Kind::Local:
    case Reach::Kind::Unknown:
        break;
    }
    return LinkState::None;
}

int groupSeenIn(const Reach& reach, const QVector<GroupSighting>& groups)
{
    if (reach.isLive()) {
        return -1;
    }
    for (int i = 0; i < groups.size(); ++i) {
        if (groups.at(i).connected && groups.at(i).memberOnline) {
            return i;
        }
    }
    return -1;
}

ComposeHint ComposeHint::make(bool isSaved, bool contactExists, const Reach& reach,
                              NetworkState self, bool inGroup)
{
    ComposeHint hint;
    if (isSaved) {
        hint.kind = Kind::Saved;
    } else if (!contactExists) {
        hint.kind = Kind::Empty;
    } else if (self == NetworkState::Connecting || self == NetworkState::Restricted
               || self == NetworkState::Offline) {
        // A restricted network: the app keeps connecting, more slowly (C5).
        hint.kind = self == NetworkState::Offline ? Kind::SelfOffline : Kind::SelfConnecting;
        hint.dot = Dot::Transit;
    } else if (reach.isLive()) {
        hint.kind = Kind::Live;
        hint.dot = Dot::Live;
    } else {
        hint.kind = inGroup ? Kind::WaitLink : Kind::Wait;
        hint.dot = Dot::Transit;
    }
    return hint;
}

bool ComposeHint::operator==(const ComposeHint& other) const
{
    return kind == other.kind && dot == other.dot;
}

bool ComposeRoom::operator==(const ComposeRoom& other) const
{
    return shown == other.shown && left == other.left;
}

ComposeRoom composeRoom(int byteCount, int limitBytes)
{
    ComposeRoom room;
    room.left = limitBytes - byteCount;
    room.shown = static_cast<double>(room.left) < static_cast<double>(limitBytes) * 0.1;
    return room;
}

int utf8Length(const QString& text)
{
    int bytes = 0;
    const int size = text.size();
    for (int i = 0; i < size; ++i) {
        const ushort unit = text.at(i).unicode();
        if (unit < 0x80) {
            bytes += 1;
        } else if (unit < 0x800) {
            bytes += 2;
        } else if (!QChar::isSurrogate(unit)) {
            bytes += 3;
        } else if (QChar::isHighSurrogate(unit) && i + 1 < size && text.at(i + 1).isLowSurrogate()) {
            bytes += 4;
            ++i;
        } else {
            // A lone surrogate: toUtf8() puts a question mark in its place.
            bytes += 1;
        }
    }
    return bytes;
}

QStringList keyGroups(const QString& key, int size)
{
    QString characters;
    characters.reserve(key.size());
    for (const QChar character : key.toUpper()) {
        if (!character.isSpace()) {
            characters.append(character);
        }
    }
    QStringList groups;
    if (size <= 0 || characters.isEmpty()) {
        return groups;
    }
    for (int start = 0; start < characters.size(); start += size) {
        groups.append(characters.mid(start, size));
    }
    return groups;
}

QString keyLines(const QString& key, int perLine)
{
    const QStringList groups = keyGroups(key);
    if (perLine <= 0) {
        return groups.join(QLatin1Char(' '));
    }
    QStringList lines;
    for (int start = 0; start < groups.size(); start += perLine) {
        lines.append(groups.mid(start, perLine).join(QLatin1Char(' ')));
    }
    return lines.join(QLatin1Char('\n'));
}

bool DayStrip::hasMarks() const
{
    return online.contains(true);
}

QVector<QPair<int, int>> DayStrip::ranges() const
{
    QVector<QPair<int, int>> result;
    int start = -1;
    for (int hour = 0; hour <= dayHours; ++hour) {
        const bool isOn = hour < online.size() && online.at(hour);
        if (isOn && start < 0) {
            start = hour;
        } else if (!isOn && start >= 0) {
            result.append(qMakePair(start, hour));
            start = -1;
        }
    }
    return result;
}

DayStrip DayStrip::make(const QSet<qint64>& hourStarts, const QDateTime& now)
{
    DayStrip strip;
    strip.nowHour = now.time().hour();
    strip.online = QVector<bool>(dayHours, false);
    const QDate today = now.date();
    for (int hour = 0; hour < dayHours; ++hour) {
        const QDate day = hour <= strip.nowHour ? today : today.addDays(-1);
        const QDateTime start = atHour(day, hour, now);
        // A clock hour skipped by a daylight saving change has no start of its own.
        if (start.time().hour() != hour) {
            continue;
        }
        strip.online[hour] = hourStarts.contains(start.toSecsSinceEpoch());
    }
    return strip;
}

bool DayStrip::operator==(const DayStrip& other) const
{
    return online == other.online && nowHour == other.nowHour;
}

bool bestHours(const QSet<qint64>& hourStarts, const QDateTime& now, int* from, int* to)
{
    const qint64 weekAgo = now.toSecsSinceEpoch() - weekSeconds;
    QVector<QSet<qint64>> daysPerHour(dayHours);
    QSet<qint64> allDays;
    for (const qint64 start : hourStarts) {
        if (start < weekAgo) {
            continue;
        }
        const QDateTime time = fromSeconds(start, now);
        const qint64 day = atHour(time.date(), 0, now).toSecsSinceEpoch();
        daysPerHour[time.time().hour()].insert(day);
        allDays.insert(day);
    }
    if (allDays.size() < 2) {
        return false;
    }

    int top = 0;
    for (const QSet<qint64>& days : daysPerHour) {
        top = std::max(top, days.size());
    }
    if (top < 2) {
        return false;
    }

    int bestFrom = -1;
    int bestLength = 0;
    int start = -1;
    for (int hour = 0; hour <= dayHours; ++hour) {
        const bool isTop = hour < dayHours && daysPerHour.at(hour).size() == top;
        if (isTop && start < 0) {
            start = hour;
        } else if (!isTop && start >= 0) {
            if (hour - start > bestLength) {
                bestFrom = start;
                bestLength = hour - start;
            }
            start = -1;
        }
    }
    if (bestFrom < 0 || bestLength >= bestHoursMaxLength) {
        return false;
    }
    if (from) {
        *from = bestFrom;
    }
    if (to) {
        *to = bestFrom + bestLength;
    }
    return true;
}

DayHint dayHint(bool hasBest, const DayStrip& strip)
{
    if (hasBest) {
        return DayHint::Best;
    }
    return strip.hasMarks() ? DayHint::Ranges : DayHint::Empty;
}

qint64 hourStart(const QDateTime& time)
{
    return atHour(time.date(), time.time().hour(), time).toSecsSinceEpoch();
}

TrayDetail trayDetail(bool personLive, bool hasPush)
{
    if (personLive) {
        return TrayDetail::Live;
    }
    return hasPush ? TrayDetail::Push : TrayDetail::Plain;
}

QVector<qint64> leftTray(const QVector<qint64>& before, const QSet<qint64>& now)
{
    QVector<qint64> left;
    for (const qint64 id : before) {
        if (!now.contains(id)) {
            left.append(id);
        }
    }
    return left;
}

} // namespace Air
