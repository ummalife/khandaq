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

#include "src/core/toxfile.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airmessagemarks.h"

#include <QByteArray>
#include <QHash>
#include <QRect>
#include <QRectF>
#include <QSizeF>
#include <QString>
#include <QStringList>
#include <QVector>

/**
 * KHANDAQ (30.11.2026, owner: "send a group of photos at once, as Telegram does"): several photos
 * and videos sent as one album, apart from any widget (DESIGN-media-albums.md). The album travels
 * in nothing but the 32-byte ids the sender already chooses: the Tox file id of a file to a person,
 * the id at [8..39] of the packets of a group file, the msgV3 id of the caption to a person. Each
 * is a tag (section 2.1) that names the album and the item's place in it. Nothing new goes on the
 * wire and nothing new is stored: the album is read from the stored ids whenever rows are read.
 *
 * The values every client agrees on are frozen in media_album_vectors.py at the repository root.
 */
namespace Air {
namespace Album {

/**
 * An album holds 2 to 20 items (section 6). KHANDAQ (task 14, 03.12.2026): 20, it was 10; the tag
 * reads, the grid lays out and a Send makes one album of as many as this, all one constant.
 */
constexpr int minCount = 2;
constexpr int maxCount = 20;
/** How long nothing of an album may move before it is drawn for the items that are here. */
constexpr qint64 quietMs = 90000;
/**
 * The caption fits one message (section 6): TOX_MSGV3_MAX_MESSAGE_LENGTH, 1372 less the 38 of
 * the trailer, in bytes of UTF-8, so that it never goes in parts with ids of their own.
 */
constexpr int captionMaxBytes = 1334;
/** The grid is laid out on a canvas this many units wide (section 4.1). */
constexpr int canvasWidth = 600;
/** The tag is the whole id: 32 bytes. */
constexpr int tagBytes = 32;
/** The album id in a tag. */
constexpr int albumIdBytes = 8;

/** What a tag says (section 2.1). */
struct Tag
{
    /** 8 bytes, never all zero. */
    QByteArray albumId;
    /** The item's place, 0 to count minus 1; -1 for the caption. */
    int index = 0;
    int count = 0;
    /** How many of the items are videos. */
    int videos = 0;
    /** The album has a caption (flags, bit 0). */
    bool hasCaption = false;

    bool isCaption() const;
    /** The same album, as its first item fixed it: count, videos and the flag. */
    bool sameShape(const Tag& other) const;
};

/** Where 32 bytes stand: the id of a file, or the msgV3 id of a text between two people. */
enum class Where
{
    File,
    Text,
};

/**
 * Whether id is a tag where it stands: "KQA", version 1, an album id that is not all zero, count 2
 * to 20, videos at most count, and an index below count for a file or 0xFF for a text. Anything
 * else is an ordinary id, a tag of another version too. tag, when given, takes what it says.
 */
bool readTag(const QByteArray& id, Where where, Tag* tag = nullptr);

/**
 * The 32 bytes of tag: an item at its index, or the caption (index -1). random16 is the last 16
 * bytes; empty: made random, anew for each call.
 */
QByteArray makeTag(const Tag& tag, const QByteArray& random16 = QByteArray());

/** 8 random bytes, never all zero: the id of a new album. */
QByteArray newAlbumId();

// ---- the grid (section 4.1) ----

/**
 * The cells of n items in index order on the canvas of 600 units, and its height there: rows of
 * two, then three, up to 10; rows of three, then four, from 11 (task 14). Empty for n outside 2 to
 * 20.
 */
QVector<QRect> gridCells(int n, int* canvasHeight = nullptr);

/** Where an edge at unit units stands at width: floor(units * width / 600 + 1/2). */
int edgeAt(int units, int width);

/**
 * The cells of n items drawn at width: each edge at edgeAt, then every side that touches another
 * cell inset by 1, for a gap of 2. mirrored: for a language written from the right. height, when
 * given, takes the height of the grid.
 */
QVector<QRect> drawnCells(int n, int width, bool mirrored, int* height = nullptr);

// ---- the shapes (section 4.3, task 14 part 2) ----

/** The shape of a cell's picture is held from 1:2 to 2:1, in thousandths of its height. */
constexpr int shapeMin = 500;
constexpr int shapeMax = 2000;
/** The cell alone in its row holds its shape to at least this: it is never taller than wide. */
constexpr int shapeOneMin = 1000;

/**
 * The shape q of a picture width by height as it shows, upright: 1000 * width / height, half up,
 * held to shapeMin to shapeMax; 0 for a picture of no size.
 */
int shapeOf(int width, int height);

/**
 * How many cells each row of n items holds, top to bottom: one row of two; one and two; rows of
 * two, then three, up to 10; rows of three, then four, from 11. Empty for n outside 2 to 20.
 */
QVector<int> rowsOf(int n);

/**
 * The cells of items with these shapes in index order on the canvas of 600 units, and its height
 * there (section 4.3): each row as high as its shapes make it fill the width. Empty for a number
 * outside 2 to 20 or a shape outside shapeMin to shapeMax.
 */
QVector<QRect> shapedCells(const QVector<int>& shapes, int* canvasHeight = nullptr);

/** As drawnCells, for the cells of items with these shapes (shapedCells). */
QVector<QRect> drawnShapedCells(const QVector<int>& shapes, int width, bool mirrored,
                                int* height = nullptr);

// ---- sending (section 2.5) ----

/**
 * The names the items go under: a later one that an earlier one has, without case, gets the first
 * free "_2", "_3" before its extension (after the last dot that is not the first character).
 */
QStringList distinctNames(const QStringList& names);

/** Whether caption fits one message: at most captionMaxBytes of UTF-8. */
bool captionFits(const QString& caption);

/** Whether a file of that name can be an item of an album: a photo or a video (fileKindOf). */
bool isMedia(const QString& fileName);

/** Whether files of these names go as one album: 2 to 20 of them, each a photo or a video. */
bool canGoAsAlbum(const QStringList& fileNames);

/** What a Send of an album takes with it (section 2.5). */
struct Plan
{
    Tag shape;
    /** The id each item goes with, in index order. */
    QVector<QByteArray> itemIds;
    /** The msgV3 id of the caption to a person; empty without a caption. */
    QByteArray captionId;
    /** The name each item goes under (distinctNames). */
    QStringList names;
};

/**
 * The album for files of these names in their order, with caption (trimmed; none when empty):
 * empty itemIds when they do not go as an album (canGoAsAlbum).
 */
Plan plan(const QStringList& fileNames, const QString& caption);

// ---- receiving (section 2.6) ----

/** A row of a chat, as assemble reads it. */
struct Row
{
    /** Its place in the log, which the results name it by. */
    qint64 n = 0;
    bool file = false;
    /** Who wrote it: the contact or ourselves, the member in a group (whom a relayed row names). */
    QString author;
    /** The id of a file; the msgV3 id of a text between two people; empty for none. */
    QByteArray id;
    /** Its time, in milliseconds since 1970. */
    qint64 timeMs = 0;
    /** A text that can be a group caption: not private, no place, no action, and with words. */
    bool plain = false;
    /** A file: the last time anything of it moved in this run, in ms since 1970; -1 for none. */
    qint64 movedMs = -1;
};

/** An album the transcript draws as one entry. */
struct Grid
{
    /** The row of its earliest item, by time then place: the entry that draws it. */
    qint64 anchor = 0;
    Tag shape;
    QString author;
    /** The row of each cell, in index order; -1 for an empty cell while the album still moves. */
    QVector<qint64> cells;
    /** The row of its caption; -1 for none. */
    qint64 caption = -1;
    /**
     * The rows of its items by index, -1 for one not here: what Reply, Delete and the reactions
     * of the album take (cells, once it is quiet, holds only what is here).
     */
    QVector<qint64> items;
    /** The rows that carry the id of an item again: hidden, and deleted with the album. */
    QVector<qint64> copies;
};

struct Assembly
{
    /** In the order of their anchors. */
    QVector<Grid> grids;
    /** The rows the grids draw instead of themselves: their other items, copies, captions. */
    QVector<qint64> hidden;
    /** When the next album that moves now turns quiet, in ms since 1970; -1 for none. */
    qint64 quietAtMs = -1;
};

/**
 * The albums among rows of one chat in the order of its log (section 2.6): items by index, the
 * first fixing count, videos and the flag; a copy of an item hidden; one that says otherwise, or
 * takes a held index, shown on its own; the caption to a person by its tag, whenever it comes;
 * the group caption as the first plain text of the author 0 to 5 s after item count minus 1, when
 * the flag says there is one; empty cells while anything of the album moved in the last 90 s; no
 * grid for one item alone. The same rules and values as media_album_vectors.py.
 */
Assembly assemble(bool personChat, qint64 nowMs, const QVector<Row>& rows);

/**
 * The reactions of an album (section 5.4): those of all its items and its caption together, one
 * count per emoji, a person counted once for each emoji.
 */
EntryMarks mergedMarks(const QVector<EntryMarks>& marks);

/**
 * The mark of an album of ours (section 5): Failed when an item failed, else the mark of the item
 * that got least far, so two checks only once every item has them; None for no items.
 */
EntryStatus mergedStatus(const QVector<EntryStatus>& statuses);

// ---- the progress of the whole album (section 1.2, task 14) ----

/** KHANDAQ (task 14, 03.12.2026): an item of an album as its progress counts it. */
struct ItemMove
{
    /** Its entry is here; false for a cell whose item has not come. */
    bool here = false;
    ToxFile::FileStatus status = ToxFile::INITIALIZING;
    qint64 size = 0;
    /** The bytes of it that went or came. */
    qint64 moved = 0;
};

/** KHANDAQ (task 14, 03.12.2026): what the progress of a whole album says (section 1.2). */
struct Progress
{
    enum class Says
    {
        /** Nothing moves and nothing of ours failed. */
        Nothing,
        /** Ours, while an item still goes: "Sending: whole of count, percent%". */
        Sending,
        /** Theirs, while an item comes: "Received: whole of count". */
        Received,
        /** Ours, once nothing goes and items failed: "Not sent: failed". */
        NotSent,
    };
    Says says = Says::Nothing;
    /** The items that went or came whole. */
    int whole = 0;
    int count = 0;
    /** Ours: the bytes that went of the bytes of all its items, in percent, rounded down. */
    int percent = 0;
    /** Ours: the items that broke or were cancelled. */
    int failed = 0;
};

/**
 * The progress of an album of count items (section 1.2): ours while an item waits or goes, with
 * the share of the bytes of them all; theirs while an item comes; ours that failed once nothing of
 * it goes, until its items are sent again or deleted.
 */
Progress progressOf(bool ours, int count, const QVector<ItemMove>& items);

/**
 * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the plates over the grid of an album and the
 * marks of its cells, as iOS and Android place them. The line of the album's progress (its bottom
 * start corner, its words in at most three fifths of the grid) and the time with its marks (its
 * bottom end corner, where no caption holds it) are plates over the grid. Nothing of a cell is
 * drawn under a plate: its bar and the length of its video hide while a plate stands over them.
 * The mark in the middle of a cell (the glyph of its state, a video's play mark) goes above the
 * plates under it, in the middle of the part of the cell above them, where it fits, and is hidden
 * where it does not; the cell still says its state to a screen reader and opens on a click. The
 * play mark is the largest of 36, 28 and 20 that clears the length and the plates, one size in a
 * row; where a cell is too small for both, the length gives way. Only the cells a plate stands
 * over change. In the coordinates of the grid, and of each cell for what is its own.
 */
struct PlateSizes
{
    /** The sides of the play mark, largest first. */
    qreal control = 36;
    qreal controlSmall = 28;
    qreal badge = 20;
    /** What a mark of 36 or 28 keeps from each edge of its cell. */
    qreal margin = 8;
    /** Between a mark and a plate, and around the length a play mark clears. */
    qreal gap = 2;
};

/** What a cell has over its picture, in its own coordinates. */
struct CellMarks
{
    /** The disc of the glyph of its state in the middle; empty for none. */
    QSizeF state;
    /** A video that is here, without a state: its play mark in the middle. */
    bool play = false;
    /** The plate of the length of its video at its top start corner; empty for none. */
    QRectF length;
    /** The bar of its transfer along its foot; empty for none. */
    QRectF bar;
};

/** Where the marks of a cell go, in its own coordinates. */
struct PlacedMarks
{
    /** Where its mark in the middle stands; empty when it has none or a plate hides it. */
    QRectF mark;
    /** It has a mark in the middle and a plate hides it. */
    bool markHidden = false;
    /** The side of its play mark; 0 for none. */
    qreal playSide = 0;
    bool lengthShown = false;
    bool barShown = false;
};

/** The plates of line and time (empty for none) that stand over cell, in its coordinates. */
QVector<QRectF> platesOver(const QRect& cell, const QRectF& line, const QRectF& time);
/**
 * Where a mark of that size stands in a cell of that size: in the middle; where a plate
 * stands over the middle, in the middle of the part of the cell above every plate under it. Empty
 * where it does not fit there.
 */
QRectF markFrame(const QSizeF& mark, const QSizeF& cell, const QVector<QRectF>& plates, qreal gap);
/**
 * The side of the play mark in a cell of that size: the largest of 36, 28 and 20 that keeps
 * inside the cell, stands above the plates, and clears the length (empty for none) with a gap.
 * A length that no side clears gives way to the largest.
 */
qreal markSide(const QSizeF& cell, const QRectF& length, const QVector<QRectF>& plates,
               const PlateSizes& sizes);
/** The marks of the cells under the line and the time, in index order. */
QVector<PlacedMarks> placeMarks(const QVector<QRect>& cells, const QRectF& line, const QRectF& time,
                                const QVector<CellMarks>& marks, const PlateSizes& sizes = {});

/**
 * One alert per album (section 5.5), apart from any widget: the first row of an album that comes
 * alerts, with the words of the album; its other rows, its caption among them, alert nobody and
 * count nothing. The same row again (its entry made, then written) answers as it did the first
 * time. An album is remembered for forgetMs after the last of its rows came.
 */
class AlertGate
{
public:
    static constexpr qint64 forgetMs = 30 * 60 * 1000;

    struct Verdict
    {
        /** Whether the row alerts, and counts as unread. */
        bool alerts = true;
        /** A row of an album: the alert says what the album holds (albumAlertText). */
        bool album = false;
        int count = 0;
        int videos = 0;
        /** The caption, when it came first (between two people): the line after the album's. */
        QString caption;
    };

    /** A file of author in chat (a contact, or a group) came with its id. */
    Verdict file(const QString& chat, const QString& author, const QByteArray& id, qint64 nowMs);
    /** A text of a person came with its msgV3 id: the caption of an album by its tag. */
    Verdict personText(const QString& chat, const QString& author, const QByteArray& wireId,
                       const QString& words, qint64 nowMs);
    /**
     * A text of author in a group, plain as Row::plain says: the caption of the album whose item
     * count minus 1 came 0 to captionWindowMs before, when its flag says it has one.
     */
    Verdict groupText(const QString& chat, const QString& author, bool plain, qint64 nowMs);

private:
    struct Seen
    {
        QString chat;
        QString author;
        Tag shape;
        /** The id of the row that alerted. */
        QByteArray alerted;
        qint64 lastMs = 0;
        /** When item count minus 1 came; -1 before. */
        qint64 lastItemMs = -1;
        bool captionTaken = false;
    };

    void forget(qint64 nowMs);
    static Verdict albumVerdict(const Seen& seen, bool alerts);

    QHash<QString, Seen> albums;
};

} // namespace Album
} // namespace Air
