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
#include <QImage>
#include <QPoint>
#include <QRect>
#include <QSize>
#include <QString>

/**
 * KHANDAQ (parity MED-02, 10.12.2026): crop and rotate a photo before it is sent, as the phones do it on their send
 * screens (Android's uCrop, iOS's TOCropViewController). The picture the editor works on is the photo as read for it
 * (Air::Photo::upright: turned upright by its EXIF orientation, nothing but pixels, in the photo's own colours). An
 * edit is how many quarter turns it takes to the left, then the frame of the crop in the pixels of the picture so
 * turned. What goes is a new JPEG of the edit with its pixels and the photo's colour profile (an RGB ICC profile, so a
 * Display P3 photo keeps its colours), and nothing else: no EXIF (so no orientation, place or camera), no comment; a
 * photo left as it was goes as it went before, its own file. Nothing here logs.
 */
namespace Air {
namespace PhotoEdit {

/** The longer side of an edited photo at most, as Android's crop writes one (withMaxResultSize 2560). */
constexpr int longestSide = 2560;
/** The quality of its JPEG, as Android's crop and iOS's send encode a photo (90). */
constexpr int quality = 90;
/** The longer side a photo is read at for an edit: twice the result, so a crop of a quarter keeps its detail. */
constexpr int readLongest = 2 * longestSide;
/** The least side of the frame, in pixels of the picture (less on a smaller picture: its own side). */
constexpr int leastSide = 32;

/** The proportions the frame may be held to; Free holds it to none. */
enum class Ratio
{
    Free,
    /** The picture's own, as it is turned. */
    Original,
    Square,
    FourThree,
    ThreeFour,
    SixteenNine,
    NineSixteen,
};

/** Width over height of ratio for a picture of size (Original: the picture's own); 0 for Free. */
double valueOf(Ratio ratio, const QSize& picture);
/** The ratio a frame of ratio has once turned a quarter: 4:3 is 3:4 then; the others stay. */
Ratio turnedRatio(Ratio ratio);

struct Edit
{
    /** Quarter turns to the left, 0 to 3. */
    int turns = 0;
    /** The frame in the pixels of the turned picture; null for the whole picture. */
    QRect crop;
    /** The proportions the frame is held to. */
    Ratio ratio = Ratio::Free;

    bool operator==(const Edit& other) const;
    bool operator!=(const Edit& other) const;
};

/** The size of a picture of size after turns quarter turns: an odd number swaps its sides. */
QSize turnedSize(const QSize& size, int turns);
/** rect of a picture of size, once the picture is turned a quarter to the left: its top edge is its left one then. */
QRect turnedLeft(const QRect& rect, const QSize& size);
/** The frame of edit on the picture of upright size: its crop, or the whole turned picture for none. */
QRect frameOf(const Edit& edit, const QSize& upright);
/** Whether edit changes nothing of a picture of upright size: no turn, the frame the whole picture. */
bool changesNothing(const Edit& edit, const QSize& upright);

/** Edit turned once more a quarter to the left: the frame turns with the picture, and so does its ratio. */
Edit turned(const Edit& edit, const QSize& upright);
/**
 * Edit held to ratio: the largest frame of it on the turned picture, centred where the frame was and kept on the
 * picture. Free lets the frame be as it is.
 */
Edit withRatio(const Edit& edit, Ratio ratio, const QSize& upright);

/** What a press of the frame takes hold of. */
enum class Grip
{
    None,
    /** Inside the frame: the frame moves. */
    Inside,
    Left,
    Top,
    Right,
    Bottom,
    TopLeft,
    TopRight,
    BottomLeft,
    BottomRight,
};

/**
 * The frame once grip was moved by delta (pixels of the picture) on a picture of bounds: inside moves it whole; an
 * edge or a corner moves those edges, the opposite ones staying, never under leastSide nor off the picture. A ratio
 * (not 0) holds: a corner leads by the side that moved further, an edge keeps the middle of the other two.
 */
QRect dragged(const QRect& frame, Grip grip, const QPoint& delta, const QSize& bounds, double ratio);
/** The frame moved by delta, kept on the picture (the arrow keys). */
QRect moved(const QRect& frame, const QPoint& delta, const QSize& bounds);
/**
 * The frame grown or shrunk by delta at its right and bottom edges (the arrow keys with Alt); with a ratio, its
 * bottom right corner follows the side that changed.
 */
QRect resized(const QRect& frame, const QPoint& delta, const QSize& bounds, double ratio);
/** How far an arrow key moves the frame of a picture of size: a hundredth of its shorter side, at least 1. */
int keyStep(const QSize& size);

/** The picture of edit: upright turned and cut to the frame. */
QImage applied(const QImage& upright, const Edit& edit);
/**
 * applied, its longer side at most longestSide (never enlarged), as a JPEG of quality with nothing but its pixels and
 * icc, the photo's colour profile (withIcc), when there is one.
 */
QByteArray encoded(const QImage& upright, const Edit& edit, const QByteArray& icc = QByteArray());

/** The most bytes of a colour profile that is carried; a larger one is not. */
constexpr int iccMostBytes = 4 * 1024 * 1024;
/**
 * The colour profile of the photo at path: of a JPEG its APP2 ICC_PROFILE segments put together in their order, of a
 * PNG its iCCP chunk inflated. Empty when it has none, one that is not whole, larger than iccMostBytes, or of another
 * colour space than RGB (a JPEG of ours holds RGB).
 */
QByteArray iccOf(const QString& path);
/** The same of a JPEG or a PNG held in memory. */
QByteArray iccOfData(const QByteArray& data);
/** jpeg with icc in APP2 ICC_PROFILE segments right after its start and its APP0; jpeg itself for no icc. */
QByteArray withIcc(const QByteArray& jpeg, const QByteArray& icc);

/** The step that failed, all a failure says. */
enum class Step
{
    None,
    Open,
    TooLarge,
    Decode,
    Encode,
    Write,
};

/**
 * Whether the file at path is a photo the editor takes, by its name: a JPEG or a PNG, the photos the dialog before
 * files go shows as pictures, but a GIF, which would stop moving.
 */
bool editable(const QString& path);
/**
 * The photo at path as the editor works on it (Air::Photo::upright at longest, readLongest unless said: Draw and write
 * reads it at longestSide, as Android's does): in its own colours, with icc its colour profile, when it has one that
 * is carried; else turned to sRGB, icc empty. Null on failure, step saying.
 */
QImage read(const QString& path, Step* step = nullptr, QByteArray* icc = nullptr, int longest = readLongest);
/**
 * Writes encoded(upright, edit, icc) into a folder of its own made under folder, named as the photo at original is
 * with ".jpg", so the edit goes under the photo's own name; its path, empty on failure (nothing left behind).
 */
QString write(const QImage& upright, const Edit& edit, const QString& folder, const QString& original,
              Step* step = nullptr, const QByteArray& icc = QByteArray());
/** Removes a file write made, and its folder; whether it is gone. */
bool discard(const QString& written);

} // namespace PhotoEdit
} // namespace Air
