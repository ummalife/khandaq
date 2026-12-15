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
#include <QString>
#include <QtGlobal>

#include <cstddef>
#include <deque>

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, version 6): a text of a group that
 * waited on its author's device, while the group took no text, says when it was written. Its words
 * never change: its author sends the packet 02 69 right after it, to the group, lossless, when
 * toxcore took it more than 10 s after it was written; a member dates the text by that time, never
 * later than it came, and keeps it where it came. A client before this drops the packet and dates
 * the text by when it came, as before.
 *
 *     magic(6) 66 77 88 11 34 35 | 02 | 69 | anchor(32): message id(4) + 28 zero bytes | written u64
 *
 * Pure logic, apart from any widget, toxcore or database: test/model/airwrittentime_test.cpp runs
 * the `written` cases of tools/message-time-edit/time_edit_vectors.json against it. Times are Unix
 * milliseconds.
 */
namespace Air {
namespace WrittenTime {

/** The NGC custom packet id under version 2 (DESIGN-ngc-signed-history-sync.md 5.1). */
constexpr int packetId = 0x69;
constexpr int length = 48;
constexpr int anchorLength = 32;
/** A text of ours that went more than this after it was written says when (rule 2). */
constexpr qint64 waitMs = 10000;
/** A packet that came before its text waits for it this long (rule 3). */
constexpr qint64 holdMs = 60000;
/** The packets of a group that wait for their texts at most, the oldest going first. */
constexpr int heldMost = 64;
/** A time more than this before the text came is not believed (rule 5). */
constexpr qint64 oldestMs = 30LL * 24 * 60 * 60 * 1000;

/** What a reader takes of a packet. */
struct Written
{
    /** The id toxcore gave the text, 4 bytes, big-endian, as Air::groupWireId gives it. */
    QByteArray wireId;
    qint64 writtenMs = 0;
};

/** The packet of the text toxcore gave messageId, written at writtenMs. */
QByteArray packet(quint32 messageId, qint64 writtenMs);
/** Whether a packet of a group is a written time (02 69), of the right length or not. */
bool isWritten(const char* data, size_t length);
/** The packet as a reader takes it; false to drop it without a word (rules 1 and 5). */
bool read(const QByteArray& data, Written* read);

/** Whether a text of ours says when it was written: toxcore took it more than 10 s after (rule 2). */
bool goes(qint64 writtenMs, qint64 wentMs);

/** What the receiver knows of a member's text of the group. */
struct Text
{
    /** Its author's key in the group, hex. */
    QString authorKey;
    /** The id toxcore gave it, 4 bytes. */
    QByteArray wireId;
    /** When it came here. */
    qint64 arrivedMs = 0;
    /** The time it says of its own (a record of the history), 0 for none. */
    qint64 sentMs = 0;
};

/**
 * Whether a member's text takes the time of a packet that came from fromKey (rules 3 to 5): only
 * from the text's own author, for its id, by a text that says no time of its own (a record of the
 * history keeps its record's, and a second packet changes nothing), never a time more than 30 days
 * before it came. One written after it came is taken: the text is still dated by when it came
 * (Air::shownTimeMs).
 */
bool takes(const Text& text, const QString& fromKey, const Written& written);

/**
 * The packets of a group that came before their text: each waits for it 60 s, at most 64 of them,
 * and is then forgotten (rule 3).
 */
class Waiting
{
public:
    /** A packet from fromKey whose text has not come. */
    void hold(const QString& fromKey, const Written& written, qint64 nowMs);
    /**
     * A text of authorKey with that id came: the packet of its author that waits for it, if any,
     * leaves the queue into found.
     */
    bool take(const QString& authorKey, const QByteArray& wireId, qint64 nowMs, Written* found);
    /** How many packets wait, once those older than 60 s at nowMs are gone. */
    int count(qint64 nowMs);

private:
    struct Held
    {
        QString fromKey;
        Written written;
        qint64 heldAtMs = 0;
    };
    void forget(qint64 nowMs);
    std::deque<Held> held;
};

} // namespace WrittenTime
} // namespace Air
