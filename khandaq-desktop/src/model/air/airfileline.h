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

#include "airforward.h"

#include <QByteArray>
#include <QHash>
#include <QString>
#include <QVector>

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171; the cases are tools/forwards
 * "tags", "lines" and "files"): a forwarded file, photo, video, voice note, circle or album says
 * whom it came from, as a forwarded text does. Its line is a text right after it, the header a
 * forward of a text of its row writes and the caption of a picture or an album, tied to the file
 * by the id the file goes with: a single file goes with the forward tag ("KQF", version 1, a
 * forward id, index 00), and its line to a person is the msgV3 text whose id is the same tag with
 * index FF; an album sets flags bit 1 of its tag, its caption its line; a circle sets flags bit 0
 * of its tag, whose bytes 12 to 19 are its forward id. In a group, where a text goes with no id of
 * the sender's, the line is the first text of the file's author, not private and not a place,
 * dated 0 to 5 s after it that opens with header lines, only for a file that says one follows.
 */
namespace Air {
namespace FileLine {

/** A tag is the whole id: 32 bytes. */
constexpr int tagBytes = 32;
/** The forward id in a forward tag, and in a circle forwarded. */
constexpr int forwardIdBytes = 8;
/** The index of the file in its forward tag. */
constexpr int fileIndex = 0x00;
/** The index of its line. */
constexpr int lineIndex = 0xFF;
/** How far after its file the line of a group's file may be dated (the caption's 5 s). */
constexpr qint64 lineMs = 5000;

/** What an id says of a forward. */
struct Tag
{
    enum class Kind
    {
        None,
        Forward,
        Album,
        Circle,
    };

    Kind kind = Kind::None;
    /** The forward id of a forward tag or of a circle forwarded; empty for none. */
    QByteArray forwardId;
    /** The index of a forward tag or of an album tag; -1 for none. */
    int index = -1;
    /** Whether the file says a line follows. */
    bool forwarded = false;
};

/** What id, the id a file or a text travels with, says of a forward. */
Tag readTag(const QByteArray& id);

/** A new forward id: 8 random bytes, never all zero. */
QByteArray newForwardId();

/**
 * The forward tag of the file (fileIndex) or of its line (lineIndex): "KQF", version 1, the forward
 * id, the index, flags 0, then random18 (made random when empty). Empty for a forward id that is
 * not 8 bytes or is all zero, or another index.
 */
QByteArray makeTag(const QByteArray& forwardId, int index,
                   const QByteArray& random18 = QByteArray());

/** Whether a file that goes with fileId says its line follows. */
bool saysALineFollows(const QByteArray& fileId);

/** Whether textId, the msgV3 id of a text, is the forward tag of a line. */
bool isLineTag(const QByteArray& textId);

/**
 * Whether the text that goes with textId is, to a person, the line of the file that goes with
 * fileId: the forward tag of a line with the forward id of the file (a single file's or a
 * circle's).
 */
bool isLineOfPersonFile(const QByteArray& fileId, const QByteArray& textId);

/**
 * Whether a text of a group is the line of the file before it, as far as the two say: the file says
 * one follows, the text is dated 0 to lineMs after the file and opens with header lines.
 */
bool isLineOfGroupFile(const QByteArray& fileId, qint64 fileMs, qint64 textMs, const QString& text);

/** The circle tag tag forwarded: flags bit 0 set, forwardId as its bytes 12 to 19; tag else. */
QByteArray forwardedCircle(const QByteArray& tag, const QByteArray& forwardId);

/**
 * The album tag tag forwarded: flags bit 1 set, and bit 0, its caption being its line; tag
 * else.
 */
QByteArray forwardedAlbum(const QByteArray& tag);

/** The words of the line text after its header lines; text as it is for one that is no line. */
QString lineWords(const QString& text);

// ---- the rows of a chat ----

/** A row of a chat as the line of a file is looked for among them. */
struct Row
{
    bool file = false;
    /** Its author: whoever, as the chat tells them apart. */
    QString author;
    /** When it is dated here; a member's file when its offer came. */
    qint64 ms = 0;
    /** The id it travels with; empty for none. */
    QByteArray id;
    /** The words of a text. */
    QString text;
    /** A private message of a group, or a place: never a line. */
    bool aside = false;
};

/**
 * The index in rows of the text that is the line of the file at at, -1 for none: to a person the
 * text of its author whose id is the forward tag of its line, wherever it stands; in a group the
 * first text of its author after it, not aside, when it is dated 0 to lineMs after the file and
 * opens with header lines.
 */
int lineOf(const QVector<Row>& rows, int at, bool group);

/** The same for every row at once, in one pass each way: the index of its line, -1 for none. */
QVector<int> linesOf(const QVector<Row>& rows, bool group);

// ---- the alerts (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Notifications) ----

/** A file whose alert takes its line with it: a single file's forward tag, a circle forwarded. */
bool alertsWithItsLine(const QByteArray& fileId);

/**
 * KHANDAQ (15.12.2026, the cases are tools/forwards "alerts"): a forwarded file and its line alert
 * once, as an album and its caption do (Air::Album::AlertGate): of the two, joined by the rule of
 * the line, the first to come alerts and the other alerts nobody, the first alert staying as it
 * is. An album's line is its caption, which the album's gate takes. The same row again (its entry
 * made, then written) answers as it did the first time. A pair is remembered for forgetMs after
 * the last of the two came.
 */
class AlertGate
{
public:
    static constexpr qint64 forgetMs = 30 * 60 * 1000;

    /** A file of a person came with its id: whether it alerts. */
    bool personFile(const QString& chat, const QString& author, const QByteArray& fileId,
                    qint64 nowMs);
    /** A text of a person came with its msgV3 id: whether it alerts. */
    bool personText(const QString& chat, const QString& author, const QByteArray& textId,
                    qint64 nowMs);
    /**
     * A file of a group came, its entry made at its offer: its author's next text may be its line.
     */
    void groupFile(const QString& chat, const QString& author, const QByteArray& fileId,
                   qint64 nowMs);
    /**
     * A text of a group came: whether it alerts. Not when it is the line of its author's file:
     * their first text after it, not aside (a private message or a place, passed over), 0 to
     * lineMs after the file, that opens with header lines.
     */
    bool groupText(const QString& chat, const QString& author, bool aside, const QString& text,
                   qint64 nowMs);

private:
    struct Pair
    {
        /** The id of the row that came first, which alerted. */
        QByteArray first;
        qint64 lastMs = 0;
    };

    struct Waiting
    {
        QByteArray fileId;
        qint64 ms = 0;
    };

    void forget(qint64 nowMs);
    bool pairAlerts(const QString& chat, const QString& author, const QByteArray& forwardId,
                    const QByteArray& id, qint64 nowMs);

    QHash<QString, Pair> pairs;
    QHash<QString, Waiting> waiting;
};

} // namespace FileLine
} // namespace Air
