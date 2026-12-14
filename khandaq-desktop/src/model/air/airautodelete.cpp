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

#include "airautodelete.h"

#include <QRandomGenerator>

#include <algorithm>
#include <cstring>

namespace {
constexpr char magic1 = 'K';
constexpr char magic2 = 'Q';
constexpr char personVersion = 1;
constexpr char groupVersion = 2;
constexpr unsigned char ngcMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr int flagByReceiver = 0x01;
constexpr int flagDefault = 0x02;

void putU32(QByteArray& out, quint32 value)
{
    for (int shift = 24; shift >= 0; shift -= 8) {
        out.append(static_cast<char>((value >> shift) & 0xFF));
    }
}

void putU64(QByteArray& out, quint64 value)
{
    for (int shift = 56; shift >= 0; shift -= 8) {
        out.append(static_cast<char>((value >> shift) & 0xFF));
    }
}

quint64 getBig(const QByteArray& data, int at, int bytes)
{
    quint64 value = 0;
    for (int i = 0; i < bytes; ++i) {
        value = (value << 8) | static_cast<quint8>(data.at(at + i));
    }
    return value;
}

bool isZero(const QByteArray& data, int at, int count)
{
    for (int i = at; i < at + count; ++i) {
        if (data.at(i) != 0) {
            return false;
        }
    }
    return true;
}

/** The anchor as 32 bytes: a shorter one padded with zeros, a longer one cut. */
QByteArray anchor32(const QByteArray& anchor)
{
    QByteArray made = anchor.left(Air::AutoDelete::anchorLength);
    made.append(QByteArray(Air::AutoDelete::anchorLength - made.size(), '\0'));
    return made;
}
} // namespace

namespace Air {
namespace AutoDelete {

QVector<qint64> offered()
{
    return {0, hour, day, week, month};
}

QVector<qint64> other()
{
    return {2 * hour,  3 * hour,  6 * hour,  12 * hour, 2 * day,   3 * day,   4 * day,   5 * day,
            6 * day,   2 * week,  3 * week,  2 * month, 3 * month, 4 * month, 5 * month, 6 * month,
            7 * month, 8 * month, 9 * month, 10 * month, 11 * month, year};
}

bool validPeriod(qint64 seconds)
{
    return seconds >= minPeriod && seconds <= maxPeriod && seconds % minute == 0;
}

QString unitKey(Unit unit)
{
    switch (unit) {
    case Unit::Off:
        return QStringLiteral("off");
    case Unit::Minute:
        return QStringLiteral("minute");
    case Unit::Hour:
        return QStringLiteral("hour");
    case Unit::Day:
        return QStringLiteral("day");
    case Unit::Week:
        return QStringLiteral("week");
    case Unit::Month:
        return QStringLiteral("month");
    case Unit::Year:
        return QStringLiteral("year");
    }
    return {};
}

bool Name::operator==(const Name& other) const
{
    return unit == other.unit && count == other.count;
}

bool Name::operator!=(const Name& other) const
{
    return !(*this == other);
}

Name name(qint64 seconds)
{
    Name made;
    if (seconds == 0) {
        return made;
    }
    if (seconds % day == 0) {
        const qint64 days = seconds / day;
        if (days == 365) {
            made.unit = Unit::Year;
            made.count = 1;
        } else if (days % 31 == 0) {
            made.unit = Unit::Month;
            made.count = days / 31;
        } else if (days % 7 == 0) {
            made.unit = Unit::Week;
            made.count = days / 7;
        } else {
            made.unit = Unit::Day;
            made.count = days;
        }
        return made;
    }
    if (seconds % hour == 0) {
        made.unit = Unit::Hour;
        made.count = seconds / hour;
        return made;
    }
    made.unit = Unit::Minute;
    made.count = seconds / minute;
    return made;
}

Name remaining(qint64 expiresMs, qint64 nowMs)
{
    const qint64 left = (expiresMs - nowMs) / 1000;
    Name made;
    if (left >= day) {
        made.unit = Unit::Day;
        made.count = left / day;
    } else if (left >= hour) {
        made.unit = Unit::Hour;
        made.count = left / hour;
    } else {
        made.unit = Unit::Minute;
        made.count = std::max<qint64>(1, left / minute);
    }
    return made;
}

QByteArray timerPacket(qint64 period, qint64 version, qint64 atMs, bool byReceiver, bool byDefault)
{
    QByteArray made;
    made.reserve(timerLength);
    made.append(static_cast<char>(timerPacketId));
    made.append(magic1);
    made.append(magic2);
    made.append(personVersion);
    putU32(made, static_cast<quint32>(period));
    putU32(made, static_cast<quint32>(version));
    putU64(made, static_cast<quint64>(atMs));
    made.append(static_cast<char>((byReceiver ? flagByReceiver : 0) | (byDefault ? flagDefault : 0)));
    return made;
}

bool readTimer(const QByteArray& data, TimerPacket& read)
{
    if (data.size() != timerLength || static_cast<quint8>(data.at(0)) != timerPacketId
        || data.at(1) != magic1 || data.at(2) != magic2 || data.at(3) != personVersion) {
        return false;
    }
    const qint64 period = static_cast<qint64>(getBig(data, 4, 4));
    const qint64 version = static_cast<qint64>(getBig(data, 8, 4));
    const qint64 atMs = static_cast<qint64>(getBig(data, 12, 8));
    const int flags = static_cast<quint8>(data.at(20));
    if ((period != 0 && !validPeriod(period)) || version == 0 || atMs == 0) {
        return false;
    }
    read.period = period;
    read.version = version;
    read.atMs = atMs;
    read.byReceiver = (flags & flagByReceiver) != 0;
    read.byDefault = (flags & flagDefault) != 0;
    return true;
}

QByteArray endPacket(int kind, const QByteArray& anchor, qint64 sentSeconds, qint64 period)
{
    QByteArray made;
    made.reserve(endLength);
    made.append(static_cast<char>(endPacketId));
    made.append(magic1);
    made.append(magic2);
    made.append(personVersion);
    made.append(static_cast<char>(kind));
    made.append(anchor32(anchor));
    putU64(made, static_cast<quint64>(sentSeconds));
    putU32(made, static_cast<quint32>(period));
    return made;
}

bool readEnd(const QByteArray& data, EndPacket& read)
{
    if (data.size() != endLength || static_cast<quint8>(data.at(0)) != endPacketId
        || data.at(1) != magic1 || data.at(2) != magic2 || data.at(3) != personVersion) {
        return false;
    }
    const int kind = static_cast<quint8>(data.at(4));
    const int at = 5 + anchorLength;
    const qint64 sent = static_cast<qint64>(getBig(data, at, 8));
    const qint64 period = static_cast<qint64>(getBig(data, at + 8, 4));
    if ((kind != kindText && kind != kindFile) || isZero(data, 5, anchorLength) || sent <= 0
        || !validPeriod(period)) {
        return false;
    }
    read.kind = kind;
    read.anchor = data.mid(5, anchorLength);
    read.author.clear();
    read.sentSeconds = sent;
    read.period = period;
    return true;
}

QByteArray groupEndPacket(int kind, const QByteArray& anchor, const QByteArray& author, qint64 sentSeconds,
                          qint64 period)
{
    QByteArray made;
    made.reserve(groupEndLength);
    made.append(reinterpret_cast<const char*>(ngcMagic), sizeof(ngcMagic));
    made.append(groupVersion);
    made.append(static_cast<char>(groupEndPacketId));
    made.append(static_cast<char>(kind));
    made.append(anchor32(anchor));
    made.append(anchor32(author));
    putU64(made, static_cast<quint64>(sentSeconds));
    putU32(made, static_cast<quint32>(period));
    return made;
}

bool isGroupEnd(const char* data, size_t length)
{
    return length >= sizeof(ngcMagic) + 2 && std::memcmp(data, ngcMagic, sizeof(ngcMagic)) == 0
           && data[6] == groupVersion && static_cast<quint8>(data[7]) == groupEndPacketId;
}

bool readGroupEnd(const QByteArray& data, EndPacket& read)
{
    if (data.size() != groupEndLength
        || data.left(static_cast<int>(sizeof(ngcMagic)))
               != QByteArray(reinterpret_cast<const char*>(ngcMagic), sizeof(ngcMagic))
        || data.at(6) != groupVersion || static_cast<quint8>(data.at(7)) != groupEndPacketId) {
        return false;
    }
    const int kind = static_cast<quint8>(data.at(8));
    const int anchorAt = 9;
    const int authorAt = anchorAt + anchorLength;
    const int at = authorAt + anchorLength;
    const qint64 sent = static_cast<qint64>(getBig(data, at, 8));
    const qint64 period = static_cast<qint64>(getBig(data, at + 8, 4));
    if ((kind != kindText && kind != kindFile && kind != kindPrivate) || isZero(data, authorAt, anchorLength)
        || sent <= 0 || !validPeriod(period) || isZero(data, anchorAt, anchorLength)) {
        return false;
    }
    // A text's anchor, of the group or private: its id, then 28 zero bytes.
    if ((kind == kindText || kind == kindPrivate) && !isZero(data, anchorAt + 4, anchorLength - 4)) {
        return false;
    }
    read.kind = kind;
    read.anchor = data.mid(anchorAt, anchorLength);
    read.author = data.mid(authorAt, anchorLength);
    read.sentSeconds = sent;
    read.period = period;
    return true;
}

QByteArray textAnchor(quint32 messageId)
{
    QByteArray made;
    putU32(made, messageId);
    return anchor32(made);
}

QByteArray privateAnchor()
{
    quint32 id = 0;
    while (id == 0) {
        id = QRandomGenerator::system()->generate();
    }
    return textAnchor(id);
}

PrivateBind bindPrivate(const QVector<PrivateText>& texts, const QByteArray& anchor, qint64 arrivedMs,
                        bool privately, bool firstHand)
{
    PrivateBind bind;
    if (!privately || !firstHand) {
        return bind;
    }
    for (int i = 0; i < texts.size(); ++i) {
        if (texts.at(i).anchor == anchor) {
            bind.binds = i;
            return bind;
        }
    }
    for (int i = 0; i < texts.size(); ++i) {
        const PrivateText& text = texts.at(i);
        if (text.anchor.isEmpty() && arrivedMs - privateBindMs <= text.arrivedMs && text.arrivedMs <= arrivedMs
            && (bind.binds < 0 || text.arrivedMs >= texts.at(bind.binds).arrivedMs)) {
            bind.binds = i;
        }
    }
    bind.takesAnchor = bind.binds >= 0;
    return bind;
}

bool offersTimer(bool person, bool saved, bool community, bool contact, bool blocked, bool member,
                 bool observer)
{
    if (saved || community) {
        return false;
    }
    if (person) {
        return contact && !blocked;
    }
    return member && !observer;
}

bool Timer::on() const
{
    return period > 0;
}

bool Timer::operator==(const Timer& other) const
{
    return period == other.period && version == other.version && changer == other.changer
           && atMs == other.atMs && byDefault == other.byDefault;
}

bool Timer::operator!=(const Timer& other) const
{
    return !(*this == other);
}

QByteArray timerPacket(const Timer& held)
{
    return timerPacket(held.period, held.version, held.atMs, held.changer == Changer::Them, held.byDefault);
}

QString lineKey(Line line)
{
    switch (line) {
    case Line::None:
        break;
    case Line::OurSet:
        return QStringLiteral("ourSet");
    case Line::OurOff:
        return QStringLiteral("ourOff");
    case Line::OurDefault:
        return QStringLiteral("ourDefault");
    case Line::TheirSet:
        return QStringLiteral("theirSet");
    case Line::TheirOff:
        return QStringLiteral("theirOff");
    case Line::TheirDefault:
        return QStringLiteral("theirDefault");
    case Line::OwnSet:
        return QStringLiteral("ownSet");
    case Line::OwnOff:
        return QStringLiteral("ownOff");
    case Line::OwnDefault:
        return QStringLiteral("ownDefault");
    }
    return {};
}

Line lineNamed(const QString& key)
{
    for (const Line line : {Line::OurSet, Line::OurOff, Line::OurDefault, Line::TheirSet, Line::TheirOff,
                            Line::TheirDefault, Line::OwnSet, Line::OwnOff, Line::OwnDefault}) {
        if (lineKey(line) == key) {
            return line;
        }
    }
    return Line::None;
}

Line lineOf(qint64 period, bool byDefault, bool ours)
{
    if (ours) {
        return period == 0 ? Line::OurOff : (byDefault ? Line::OurDefault : Line::OurSet);
    }
    return period == 0 ? Line::TheirOff : (byDefault ? Line::TheirDefault : Line::TheirSet);
}

bool sameChange(const Timer& a, const Timer& b)
{
    return a.version == b.version && a.changer == b.changer && a.atMs == b.atMs;
}

bool wins(const Timer& candidate, const Timer& held, bool meKeyLower)
{
    if (held.version == 0) {
        return true;
    }
    if (candidate.version != held.version) {
        return candidate.version > held.version;
    }
    if (candidate.atMs != held.atMs) {
        return candidate.atMs > held.atMs;
    }
    return candidate.changer != held.changer && ((candidate.changer == Changer::Me) == meKeyLower);
}

Outcome set(const Timer& held, qint64 period, qint64 nowMs, bool byDefault)
{
    Outcome outcome;
    outcome.held = held;
    if ((held.version == 0 && period == 0) || (held.version > 0 && period == held.period)) {
        return outcome;
    }
    Timer made;
    made.period = period;
    made.version = held.version + 1;
    made.changer = Changer::Me;
    made.atMs = nowMs;
    made.byDefault = byDefault;
    outcome.held = made;
    outcome.line = lineOf(period, byDefault, true);
    outcome.sends = true;
    outcome.confirmed = Confirmed::No;
    return outcome;
}

Outcome take(const Timer& held, const QByteArray& data, bool meKeyLower)
{
    Outcome outcome;
    outcome.held = held;
    TimerPacket read;
    if (!readTimer(data, read)) {
        return outcome;
    }
    Timer candidate;
    candidate.period = read.period;
    candidate.version = read.version;
    candidate.changer = read.byReceiver ? Changer::Me : Changer::Them;
    candidate.atMs = read.atMs;
    candidate.byDefault = read.byDefault;
    if (sameChange(candidate, held)) {
        // The same change with another period is dropped; with the same period it confirms.
        if (candidate.period == held.period) {
            outcome.confirmed = Confirmed::Yes;
        }
        return outcome;
    }
    if (wins(candidate, held, meKeyLower)) {
        outcome.held = candidate;
        outcome.line = lineOf(candidate.period, candidate.byDefault, candidate.changer == Changer::Me);
        outcome.sends = true;
        outcome.confirmed = Confirmed::Yes;
        return outcome;
    }
    outcome.sends = true;
    outcome.confirmed = Confirmed::No;
    return outcome;
}

Line ownLine(qint64 heldPeriod, qint64 period, bool byDefault)
{
    if (period == heldPeriod) {
        return Line::None;
    }
    return period == 0 ? Line::OwnOff : (byDefault ? Line::OwnDefault : Line::OwnSet);
}

qint64 periodAt(const QVector<Change>& changes, qint64 timeMs)
{
    const Change* best = nullptr;
    for (const Change& change : changes) {
        if (change.atMs <= timeMs && (!best || change.version > best->version)) {
            best = &change;
        }
    }
    return best ? best->period : 0;
}

QVector<Change> keep(const QVector<Change>& changes, const Change& taken)
{
    QVector<Change> all = changes;
    all.append(taken);
    std::stable_sort(all.begin(), all.end(), [](const Change& a, const Change& b) {
        return a.version != b.version ? a.version < b.version : a.atMs < b.atMs;
    });
    return all.mid(std::max(0, all.size() - keptChanges));
}

qint64 personEnd(bool ours, qint64 timeMs, qint64 arrivedMs, const EndPacket* end,
                 const QVector<Change>& changes)
{
    if (end) {
        const qint64 from = ours ? end->sentSeconds * 1000 : std::min(end->sentSeconds * 1000, arrivedMs);
        return from + end->period * 1000;
    }
    const qint64 period = periodAt(changes, timeMs);
    if (period == 0) {
        return 0;
    }
    return (ours ? timeMs : std::min(timeMs, arrivedMs)) + period * 1000;
}

qint64 groupEnd(bool ours, qint64 arrivedMs, const EndPacket* end)
{
    if (!end) {
        return 0;
    }
    const qint64 from = ours ? end->sentSeconds * 1000 : std::min(end->sentSeconds * 1000, arrivedMs);
    return from + end->period * 1000;
}

bool keeps(qint64 expiresMs, qint64 nowMs)
{
    return expiresMs == 0 || expiresMs > nowMs;
}

bool serves(qint64 expiresMs, qint64 nowMs)
{
    return expiresMs == 0 || expiresMs - nowMs > serveMarginMs;
}

HeldEnd takeEnd(const HeldEnd* held, const HeldEnd& incoming)
{
    if (!held) {
        return incoming;
    }
    if (!held->firstHand && incoming.firstHand) {
        return incoming;
    }
    return *held;
}

bool takesGroupEnd(const QString& senderKey, const QString& authorKey, bool privately,
                   qint64 arrivedMs, const QString& servedByKey, qint64 storedMs)
{
    if (senderKey.isEmpty() || authorKey.isEmpty()) {
        return false;
    }
    if (senderKey.compare(authorKey, Qt::CaseInsensitive) == 0) {
        return true;
    }
    if (!privately || servedByKey.isEmpty()
        || servedByKey.compare(senderKey, Qt::CaseInsensitive) != 0) {
        return false;
    }
    return qAbs(arrivedMs - storedMs) <= relayWindowMs;
}

QVector<Own> resend(const QVector<Own>& own, qint64 nowMs)
{
    QVector<Own> alive;
    for (const Own& message : own) {
        if (!message.isPrivate && message.sentSeconds * 1000 >= nowMs - resendWindowMs
            && message.expiresMs - nowMs > serveMarginMs) {
            alive.append(message);
        }
    }
    std::stable_sort(alive.begin(), alive.end(), [](const Own& a, const Own& b) {
        return a.sentSeconds != b.sentSeconds ? a.sentSeconds < b.sentSeconds : a.id < b.id;
    });
    return alive.mid(std::max(0, alive.size() - resendMost));
}

bool defaultTimer(Begins begins, qint64 defaultPeriod, qint64 nowMs, Timer& timer)
{
    if (defaultPeriod == 0 || begins != Begins::Contact) {
        return false;
    }
    timer = Timer{};
    timer.period = defaultPeriod;
    timer.version = 1;
    timer.changer = Changer::Me;
    timer.atMs = nowMs;
    timer.byDefault = true;
    return true;
}

qint64 defaultOwn(Begins begins, qint64 defaultPeriod)
{
    if (begins == Begins::GroupCreated || begins == Begins::GroupJoined) {
        return defaultPeriod;
    }
    return 0;
}

} // namespace AutoDelete
} // namespace Air
