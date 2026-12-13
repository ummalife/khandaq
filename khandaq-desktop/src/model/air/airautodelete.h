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
#include <QMetaType>
#include <QString>
#include <QVector>
#include <QtGlobal>

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): the rules of auto-delete as tools/auto-delete states them:
 * the periods and their names, the three packets, the timer of a chat with a person and how two
 * changes of it settle, our own timer in a group, the end of a message, which of two ends a device
 * keeps, the ends a member sends again to one who joins, the time left, and the default timer of a
 * chat that begins.
 *
 * Pure logic, apart from any widget, toxcore or database: test/model/airautodelete_test.cpp runs every
 * case of tools/auto-delete/auto_delete_vectors.json against it. Times are Unix milliseconds unless
 * named seconds; an end of 0 is none (the message never goes by a timer).
 */
namespace Air {
namespace AutoDelete {

constexpr qint64 minute = 60;
constexpr qint64 hour = 60 * minute;
constexpr qint64 day = 24 * hour;
constexpr qint64 week = 7 * day;
/** A month is 31 days (section 15): "1 month" never ends before the same day of the next month. */
constexpr qint64 month = 31 * day;
constexpr qint64 year = 365 * day;
constexpr qint64 minPeriod = minute;
constexpr qint64 maxPeriod = year;

/** A served message, or one whose end goes again, has more than this left (sections 6 and 8). */
constexpr qint64 serveMarginMs = 60000;
/** The changes of a chat with a person a device keeps, for the messages that come without an end. */
constexpr int keptChanges = 16;
/** The ends of our own messages of a group sent again to a member who joins: the newest 32 of 7 days. */
constexpr int resendMost = 32;
constexpr qint64 resendWindowMs = 7 * day * 1000;
/** A contact online this long after our change went, without an answer, does not support auto-delete. */
constexpr qint64 unconfirmedAfterMs = 60000;

/** Friend custom lossless packets (DESIGN-contact-ids.md, "Why 161"). */
constexpr int timerPacketId = 165;
constexpr int endPacketId = 166;
/** The NGC custom packet id under version 2 (DESIGN-ngc-signed-history-sync.md 5.1). */
constexpr int groupEndPacketId = 0x68;
constexpr int timerLength = 21;
constexpr int endLength = 49;
constexpr int groupEndLength = 85;
constexpr int anchorLength = 32;
constexpr int kindText = 1;
constexpr int kindFile = 2;

/** The first page of the choices, in order: Off, 1 hour, 1 day, 1 week, 1 month (section 1). */
QVector<qint64> offered();
/** Other period: 2, 3, 6 and 12 hours, 2 to 6 days, 2 and 3 weeks, 2 to 11 months, 1 year. */
QVector<qint64> other();

// Periods (section 1)

/** A period a packet may carry: whole minutes from 1 minute to 365 days. */
bool validPeriod(qint64 seconds);

enum class Unit
{
    Off,
    Minute,
    Hour,
    Day,
    Week,
    Month,
    Year,
};

/** off, minute, hour, day, week, month, year: the units of the vectors. */
QString unitKey(Unit unit);

/** A period's name: off, or a count of the largest unit that measures it exactly. */
struct Name
{
    Unit unit = Unit::Off;
    qint64 count = 0;
    bool operator==(const Name& other) const;
    bool operator!=(const Name& other) const;
};

Name name(qint64 seconds);
/** The time left, for the line under the menu (section 9): whole days, else hours, else minutes,
 * at least 1 minute. */
Name remaining(qint64 expiresMs, qint64 nowMs);

// Packets (section 4)

/** A packet 165 as read: the change it names, its changer seen from the side that reads it. */
struct TimerPacket
{
    qint64 period = 0;
    qint64 version = 0;
    qint64 atMs = 0;
    bool byReceiver = false;
    bool byDefault = false;
};

/** An end as a packet carries it (166, or 02 68 with its author). */
struct EndPacket
{
    int kind = 0;
    QByteArray anchor;
    /** The author's key in the group; empty for 166. */
    QByteArray author;
    qint64 sentSeconds = 0;
    qint64 period = 0;
};

QByteArray timerPacket(qint64 period, qint64 version, qint64 atMs, bool byReceiver, bool byDefault);
/** False, and nothing read, for a packet the contract drops. */
bool readTimer(const QByteArray& data, TimerPacket& read);
QByteArray endPacket(int kind, const QByteArray& anchor, qint64 sentSeconds, qint64 period);
bool readEnd(const QByteArray& data, EndPacket& read);
QByteArray groupEndPacket(int kind, const QByteArray& anchor, const QByteArray& author, qint64 sentSeconds,
                          qint64 period);
bool readGroupEnd(const QByteArray& data, EndPacket& read);
/** Whether an NGC custom packet is an end of a group (02 68) by its head, whatever its length: it
 * goes nowhere else. */
bool isGroupEnd(const char* data, size_t length);
/** A group text is named by its message id, big-endian, then 28 zero bytes (docs/PUSH_PREVIEWS.md). */
QByteArray textAnchor(quint32 messageId);

// Who may have a timer (section 2)

/** Whether the chat's info offers a timer: in a group, our own, to every member who may write. */
bool offersTimer(bool person, bool saved, bool community, bool contact, bool blocked, bool member,
                 bool observer);

// The timer of a chat with a person (section 5.1)

enum class Changer
{
    Nobody,
    Me,
    Them,
};

/** The timer a device holds for a chat with a person: the change it took last. */
struct Timer
{
    qint64 period = 0;
    qint64 version = 0;
    Changer changer = Changer::Nobody;
    qint64 atMs = 0;
    bool byDefault = false;
    bool on() const;
    bool operator==(const Timer& other) const;
    bool operator!=(const Timer& other) const;
};

/** The packet 165 this device sends for the timer it holds (on each connection, and as an answer). */
QByteArray timerPacket(const Timer& held);

/** The service lines (sections 5.1 and 5.2). */
enum class Line
{
    None,
    OurSet,
    OurOff,
    OurDefault,
    TheirSet,
    TheirOff,
    TheirDefault,
    OwnSet,
    OwnOff,
    OwnDefault,
};

/** ourSet, theirOff, ...: the keys of the vectors; empty for None. */
QString lineKey(Line line);
Line lineNamed(const QString& key);

/** Whether the contact holds what we hold: said yes, said no, or nothing said. */
enum class Confirmed
{
    Unsaid,
    Yes,
    No,
};

/** What taking a packet 165, or making a change, comes to. */
struct Outcome
{
    Timer held;
    Line line = Line::None;
    /** Whether this device sends the timer it holds now (an answer, or a change of ours). */
    bool sends = false;
    Confirmed confirmed = Confirmed::Unsaid;
};

Line lineOf(qint64 period, bool byDefault, bool ours);
/** One change: the same version, changer and time. */
bool sameChange(const Timer& a, const Timer& b);
/** Whether a change wins over the one held: the higher version; at one version the later time; at
 * one time the lower key of its changer. meKeyLower: our key is the lower of the two. */
bool wins(const Timer& candidate, const Timer& held, bool meKeyLower);
/** A change made on this device. */
Outcome set(const Timer& held, qint64 period, qint64 nowMs, bool byDefault);
/** A packet 165 from the contact. */
Outcome take(const Timer& held, const QByteArray& data, bool meKeyLower);

// Our own timer in a group (section 5.2)

/** The line of a change of our own timer in a group, on this device only; None when nothing changes. */
Line ownLine(qint64 heldPeriod, qint64 period, bool byDefault);

// When a message goes (section 6)

/** A change a device keeps, for the messages of a chat with a person that come without an end. */
struct Change
{
    qint64 version = 0;
    qint64 period = 0;
    qint64 atMs = 0;
    /** Who made it and whether a default did: what a backup says of it (section 8, rule 3). */
    Changer changer = Changer::Nobody;
    bool byDefault = false;
};

/** The period of a message without an end: of the change of the highest version made at or before
 * its time. */
qint64 periodAt(const QVector<Change>& changes, qint64 timeMs);
/** The changes kept after one more is taken: the newest keptChanges by version. */
QVector<Change> keep(const QVector<Change>& changes, const Change& taken);
/** The end of a message of a chat with a person (0: none). An end its packet carried counts from its
 * sending, never longer here than the period from its arrival; without one (end null), the kept
 * changes decide. */
qint64 personEnd(bool ours, qint64 timeMs, qint64 arrivedMs, const EndPacket* end,
                 const QVector<Change>& changes);
/** The end of a message of a group: only the one its author gave it (0: none, it never goes). */
qint64 groupEnd(bool ours, qint64 arrivedMs, const EndPacket* end);
/** Whether a device keeps a message: it has no end, or its end is still ahead. */
bool keeps(qint64 expiresMs, qint64 nowMs);
/** Whether a member serves a row of the group's history: more than 60 s left (section 8). */
bool serves(qint64 expiresMs, qint64 nowMs);

/** An end a device holds for a message, and whether its author sent it. */
struct HeldEnd
{
    bool firstHand = false;
    qint64 expiresMs = 0;
};

/** Which end of a message a device keeps: the author's first is final, a relayed one stands until
 * it comes. held null: none held yet. */
HeldEnd takeEnd(const HeldEnd* held, const HeldEnd& incoming);

/** One of our own messages of a group, for the ends sent again to a member who joins. */
struct Own
{
    QString id;
    qint64 sentSeconds = 0;
    qint64 expiresMs = 0;
};

/** The ends sent again to a member who joins: of the last 7 days, more than 60 s left, the newest
 * 32, oldest first. */
QVector<Own> resend(const QVector<Own>& own, qint64 nowMs);

// A chat that begins (section 10)

enum class Begins
{
    Contact,
    GroupCreated,
    GroupJoined,
    Saved,
    Existing,
};

/** The timer of a chat with a person that begins with the default; false when the default does not
 * apply. */
bool defaultTimer(Begins begins, qint64 defaultPeriod, qint64 nowMs, Timer& timer);
/** Our own period in a group that begins with the default; 0 when the default does not apply. */
qint64 defaultOwn(Begins begins, qint64 defaultPeriod);

} // namespace AutoDelete
} // namespace Air

Q_DECLARE_METATYPE(Air::AutoDelete::Line)
