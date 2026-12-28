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
#include <QDate>
#include <QString>
#include <QVector>

#include <functional>

class QTimeZone;

/**
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md): the rules of the gallery of a chat, apart from any
 * widget: which tab a file message is in (section 3), which of them the gallery shows (section 2),
 * in which order and under which day (section 4), and where an item stands and what a tap on it
 * does (sections 5 and 6). Every case of tools/chat-gallery/chat_gallery_vectors.json is a test
 * (test_airchatgallery). A port of build_chat_gallery_vectors.py, the reference of the phones.
 */
namespace Air {
namespace ChatGallery {

// ---- section 3: the tab ----

/** The tabs, in their order from the start of the screen. */
enum class Tab
{
    Media,
    Files,
    Voice,
};

/** What an item is. */
enum class Kind
{
    Photo,
    Video,
    File,
    Voice,
    Circle,
};

/** The tab of a file message and what it is there. */
struct Placement
{
    Tab tab = Tab::Files;
    Kind kind = Kind::File;
};

/**
 * A circle by its tag, its name and its size (VideoMessage::kindOf), a voice note by its name
 * (isVoiceNote), a photo or a video by the letters of its name as the log reads it before its
 * bytes (LargeFiles::kindBeforeBytes), and anything else a file. A photo is one only where draws
 * says this computer draws its extension, asked in small letters and of a photo's name alone; the
 * log's own answer is LargeFiles::drawsPhoto, which reads the image formats of Qt on this computer.
 */
Placement tabOf(const QString& name, qint64 size, const QByteArray& fileId,
                const std::function<bool(const QString&)>& draws);

// ---- section 2: what is shown ----

/** A file message of the chat, with what may take it out of the gallery. */
struct Row
{
    qint64 id = 0;
    /** Whether its auto-delete ends it, and when: ms since 1970. */
    bool hasEnd = false;
    qint64 endMs = 0;
    /** Its author is a member hidden in the group. */
    bool hiddenMember = false;
    /** A file of ours in the In transit tray: it stands there, not in the log. */
    bool tray = false;
};

/** What the gallery shows of the rows of a chat. */
struct Shown
{
    /** Their ids, in the order given. */
    QVector<qint64> ids;
    /** The earliest end still to come among them: when the gallery takes the next one away. */
    bool hasNextEnd = false;
    qint64 nextEndMs = 0;
};

/**
 * The rows the gallery shows at nowMs: not past their end (an end at now is past), not a hidden
 * member's, not the tray's.
 */
Shown shownOf(const QVector<Row>& rows, qint64 nowMs);

// ---- section 4: the order and the days ----

/** An item of a tab, as the log stands it. */
struct Item
{
    qint64 id = 0;
    /** The time its entry shows, ms since 1970. */
    qint64 timeMs = 0;
    /** The album it is in (Album::Tag::albumId, never empty); empty: in none. */
    QByteArray album;
    /** Its place in its album. */
    int albumIndex = 0;
};

/** The mark the log puts over a day: the date with its year only when that is not this year. */
enum class DayMark
{
    Today,
    Yesterday,
    SameYear,
    OtherYear,
};

/** A day of a tab and its items. */
struct Section
{
    QDate day;
    DayMark mark = DayMark::Today;
    /** The newest first, an album's together in its order. */
    QVector<qint64> ids;
};

/**
 * The items of a tab in the log's order, the oldest first, as the gallery shows them: an album is
 * one unit at the place of its earliest row, its items in their order; the units go newest first,
 * each under the day zone gives the time of its first row; the days newest first, each once, with
 * the marks of the day of nowMs.
 */
QVector<Section> sectionsOf(const QVector<Item>& items, qint64 nowMs, const QTimeZone& zone);

// ---- sections 5 and 6: an item that is not here, and a tap ----

/** Where the bytes of a file are. */
enum class Transfer
{
    Done,
    Offered,
    Moving,
    WaitsConnection,
    Stopped,
    Declined,
    /** Of ours: its copy for sending is being made. */
    Preparing,
};

/** Where an item stands. */
enum class State
{
    Here,
    Preparing,
    Waiting,
    Coming,
    Stopped,
    /** A file held here and not shown yet (MED-11). */
    Unshown,
};

/** What a tap on an item does. */
enum class Tap
{
    /** The viewer. */
    View,
    /** As from the chat. */
    Open,
    /** In its row. */
    Play,
    /** Its message in the chat. */
    Message,
};

/** Version 2 of section 6, item 5: what a tap on an item that is not here does where it stands. */
enum class InPlace
{
    /** It is here. */
    None,
    Download,
    Show,
    Wait,
};

/** Where an item stands and what a tap on it does. */
struct Standing
{
    State state = State::Here;
    /** It carries the mark of its state: anything that is not here. */
    bool marked = false;
    Tap tap = Tap::Open;
    InPlace inPlace = InPlace::None;
};

/**
 * Ours is here once its copy for sending is made, whatever its sending does; theirs once all of
 * its bytes are here, and then still not shown while it is held unshown (MED-11). A file of theirs
 * never has a copy for sending made: Preparing is on its way for it. Anything not here, and a
 * circle, goes to its message.
 */
Standing standingOf(Kind kind, bool ours, Transfer transfer, bool unshown);

// ---- section 5: the tiles of a day ----

/** The columns of the tiles of a day. */
constexpr int tileColumns = 3;
/** The fewest tiles of the mosaic: the big one and the two beside it. */
constexpr int mosaicLeast = 3;

/**
 * Where a tile stands in the block of its day: its column from the start of the screen and its row
 * from the top, the columns it takes, and the corners of the block it rounds, the start ones at
 * the right in a language written right to left.
 */
struct Place
{
    /** The first tile of the mosaic: two columns wide and two rows high. */
    bool big = false;
    int column = 0;
    int row = 0;
    /** 2 for the big tile and a wide one, else 1. */
    int span = 1;
    /** A last tile that would leave one cell of its row empty: two columns wide, a row high. */
    bool wide = false;
    bool topStart = false;
    bool topEnd = false;
    bool bottomStart = false;
    bool bottomEnd = false;
};

/**
 * KHANDAQ (MED-29, level 2): the places of count tiles of a day. The newest day of three tiles or
 * more is the mosaic of the kit: its first tile two columns and two rows, the next two beside it,
 * then three to a row, and a last one that would leave one cell of its row empty two columns wide;
 * any other day, and a newest one of fewer, the grid of three to a row. A corner of the block is
 * rounded where a tile stands at it. A port of Android's ChatGalleryMosaic.places.
 */
QVector<Place> placesOf(int count, bool newest);

} // namespace ChatGallery
} // namespace Air
