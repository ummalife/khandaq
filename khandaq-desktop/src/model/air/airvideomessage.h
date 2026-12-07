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

#include "src/model/air/airmedia.h"

#include <QByteArray>
#include <QString>
#include <QVector>

/**
 * KHANDAQ (task 26, the owner 06.12.2026): video messages, the round "circles", apart from any widget
 * (docs/VIDEO-MESSAGES.md). A circle is an MP4 file sent as any file is; what makes it one travels in
 * the 32-byte file id its sender chooses (section 3), as the album tag does, so a client without
 * circles shows the file as the video it is.
 *
 * A port of tools/video-messages/video_messages.py, checked against every vector of
 * video_message_vectors.json. The desktop plays circles and does not record them (section 7): the
 * rules of a recording are here for the vectors, and nothing of the app calls them.
 */
namespace Air {
namespace VideoMessage {

// ---- the numbers of the contract ("limits"), in one place ----

/** A recording under a second is not sent; one stops at a minute. */
constexpr qint64 minMs = 1000;
constexpr qint64 maxMs = 60000;
/** The file: square, 480 by 480, 30 frames a second. */
constexpr int sidePx = 480;
constexpr int fps = 30;
/** H.264 at a target of 1000 kbit/s and a peak of 1200; AAC-LC at 64, one channel. */
constexpr int videoKbps = 1000;
constexpr int videoMaxKbps = 1200;
constexpr int audioKbps = 64;
/** 10 MiB: a larger file is an ordinary video. */
constexpr qint64 capBytes = 10485760;
/** An encode over the cap is made once more at this target. */
constexpr int retryVideoKbps = 600;
/** The side a tag may say, in pixels. */
constexpr int tagSideMin = 1;
constexpr int tagSideMax = 2160;

// ---- the tag (section 3) ----

/** The tag is the whole file id. */
constexpr int tagBytes = 32;
/** "KQV", then the version. */
constexpr char magic[] = {0x4B, 0x51, 0x56};
constexpr int version = 1;
/** Where the 20 random bytes start. */
constexpr int randomAt = 12;
constexpr int randomBytes = tagBytes - randomAt;

/** What an id says. */
struct Tag
{
    /** The id is a circle's; else an ordinary id, and the rest says nothing. */
    bool circle = false;
    qint64 durationMs = 0;
    int side = 0;
};

/**
 * The 32-byte id of a circle: "KQV", version 1, the length in milliseconds (4 bytes, big-endian),
 * the side in pixels (2 bytes, big-endian), flags 0, a byte 0, then random20. Empty for a length
 * that is not 1 s to 60 s, a side that is not 1 to 2160, or random bytes that are not 20.
 */
QByteArray writeTag(qint64 durationMs, int side, const QByteArray& random20);

/**
 * What an id says: a circle with its length and side when its first four bytes are "KQV" 01, the
 * length is 1 s to 60 s and the side 1 to 2160; else an ordinary id. Bytes 10 and 11 are passed
 * over; a later version of the tag is an ordinary id here.
 */
Tag readTag(const QByteArray& id);

// ---- what a client shows (section 3, "kinds") ----

/** The kind of a file by its name alone, as every client reads it today (Air::fileKindOf). */
FileKind kindOfName(const QString& name);

/** What a client shows for a file. */
struct Kind
{
    /** Circle when the file is one; else what its name says. */
    FileKind kind = FileKind::File;
    /** A circle's length, from its tag; -1 for anything else. */
    qint64 durationMs = -1;

    bool isCircle() const;
};

/**
 * A circle when its id reads as one (readTag), its name is a video's by kindOfName with the
 * extension "mp4" in any case, and its size is 1 byte to capBytes; else what its name says.
 */
Kind kindOf(const QString& name, qint64 size, const QByteArray& id);

/**
 * The name a circle is sent under: "circle_" and 8 lower-case hex digits of random4, ".mp4"; empty
 * for random bytes that are not 4.
 */
QString fileName(const QByteArray& random4);

// ---- a recording (section 1; the phones record, the vectors say it) ----

enum class AfterRecording
{
    /** Under a second: nothing is sent. */
    Drop,
    /** A held one. */
    Send,
    /** A locked one. */
    Preview,
};

/** What happens when a recording ends (the finger lifted, Stop, or the minute). */
AfterRecording afterRecording(qint64 elapsedMs, bool locked);
/** Whether a recording stops by itself: at the minute. */
bool stopsAt(qint64 elapsedMs);

/**
 * The bytes of a circle at a bit rate: (video + audio) kbit/s times the length, rounded up; a
 * minute at the target is 7,980,000 bytes, at the peak 9,480,000.
 */
qint64 budgetBytes(qint64 durationMs, int videoKbps_ = videoKbps, int audioKbps_ = audioKbps);

/** A length as it is shown and said: m:ss, the seconds rounded down but at least 0:01. */
QString lengthText(qint64 durationMs);

// ---- playback on the desktop (section 5) ----

/** The tile: 240 across in the conversation, 320 while it plays with sound. */
constexpr int tileSide = 240;
constexpr int grownSide = 320;
/** The ring of progress, in accent, and the unread dot, in accent, 8 across. */
constexpr int ringWidth = 3;
constexpr int dotSide = 8;
/** A reply quotes it as a small circle this wide. */
constexpr int quoteSide = 32;
/** How much of a circle stands on screen for it to autoplay: at least half. */
constexpr double autoplayShownShare = 0.5;

/** What the system and the window ask of autoplay. */
struct AutoplayConditions
{
    /** The system asks for reduced motion. */
    bool reducedMotion = false;
    /** A power saver is on (Low Power Mode on a Mac, Battery Saver on Windows). */
    bool powerSaver = false;
    /** The window of the conversation is the active one. */
    bool windowActive = true;
};

/**
 * Which circle autoplays, muted and looping: of the circles that are here, in the order of the log
 * (shownShares, how much of each stands on screen, 0 to 1), the one nearest the end of the log that
 * is at least half on screen; at most one. -1 for none: with reduced motion, a power saver, a
 * window that is not active, or none half on screen.
 */
int autoplayChoice(const QVector<double>& shownShares, const AutoplayConditions& conditions);

} // namespace VideoMessage
} // namespace Air
