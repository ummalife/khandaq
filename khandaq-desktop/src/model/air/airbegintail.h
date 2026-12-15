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

#include "src/model/air/airlargefiles.h"

#include <QByteArray>
#include <QImage>
#include <QSize>
#include <QString>
#include <QStringList>

/**
 * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what a group file of v1 in chunks says
 * of itself in the tail of its BEGIN before its bytes come: its kind, the shape of the original,
 * the length of a video and a small poster. Old clients read nothing after the 315 bytes of a
 * BEGIN, so they get the file as before. The reference is
 * tools/large-files/build_large_file_vectors.py (write_tail, read_tail, tail_for, poster_drawn).
 */
namespace Air {
namespace BeginTail {

/** The bytes of a BEGIN of v1 before its tail. */
constexpr int beginV1Length = 315;
/** The bytes of a tail before its poster. */
constexpr int header = 15;
constexpr int posterMaxBytes = 12288;
constexpr int posterMaxSide = 160;

/** What a tail says; valid false: it says nothing here (no tail, or one ignored whole). */
struct Tail
{
    bool valid = false;
    LargeFiles::TheirKind kind = LargeFiles::TheirKind::File;
    /** The original as it is shown, upright; invalid when not known. */
    QSize shape;
    /** The length of a video; 0 when not known, and for a photo. */
    qint64 durationMs = 0;
    /** A JPEG that passed posterDrawn; empty when there is none, or it was dropped. */
    QByteArray poster;
};

/**
 * The tail of a BEGIN of v1; empty when it cannot be written (a file, a poster over the cap, a
 * photo with a length, one side without the other).
 */
QByteArray write(LargeFiles::TheirKind kind, const QSize& shape, qint64 durationMs,
                 const QByteArray& poster);

/** What the tail of a group BEGIN says (read_tail), the name and the id not looked at. */
Tail read(const QByteArray& begin);

/**
 * The tail a receiver uses (tail_for): read, kept only when its kind is that of the file's name
 * and, for a circle's id on an .mp4, when it says the circle's length and side; else not valid, the
 * whole tail ignored.
 */
Tail of(const QByteArray& begin);

/** Width and height of the first SOF0, SOF1 or SOF2 of a JPEG; invalid without one. */
QSize jpegSides(const QByteArray& data);

/**
 * Whether a poster may go to a decoder: its markers only those of a photo of stage 3, ending with
 * EOI, then its sides 1 to posterMaxSide each. Checked before any decoder sees it.
 */
bool posterDrawn(const QByteArray& data);

/**
 * The poster of a picture: scaled to fit posterMaxSide, a JPEG with nothing but its pixels at the
 * first quality that brings it within posterMaxBytes; empty when none does.
 */
QByteArray posterOf(const QImage& picture);

/**
 * The poster decoded for drawing, after posterDrawn and with the decoder held to posterMaxSide;
 * null otherwise.
 */
QImage posterPicture(const QByteArray& poster);

/**
 * The tail of a file of ours at path named name: a photo from the photo itself, a video from its
 * first picture and its length; empty for a file, or one that cannot be read at all. Reads the
 * file: never on the main thread.
 */
QByteArray ofFile(const QString& path, const QString& name);

/**
 * The tails of the files of groups this run heard of or sends, by file id: the core keeps a file's
 * tail as its BEGIN comes or goes, the entry reads it to draw the file before its bytes. Safe
 * across threads; the oldest go past limit.
 */
namespace Kept {
constexpr int limit = 512;
/**
 * KHANDAQ (15.12.2026): from names who began the file (its group and its member, as the core puts
 * them): the first to begin a file id keeps it, and a tail from anyone else under that id is not
 * kept. One without a tail keeps the id all the same.
 */
void keep(const QByteArray& fileId, const Tail& tail, const QByteArray& from = QByteArray());
Tail of(const QByteArray& fileId);
/** The bytes of the tail of one of ours, as its BEGIN carries them; empty for none. */
void keepOurs(const QByteArray& fileId, const QByteArray& tailBytes);
QByteArray ours(const QByteArray& fileId);
void clear();
} // namespace Kept

} // namespace BeginTail
} // namespace Air
