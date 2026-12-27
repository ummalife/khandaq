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

#include "src/model/links/links.h"

#include <QByteArray>
#include <QImage>
#include <QString>
#include <QStringList>
#include <QVector>

#include <atomic>
#include <functional>

/**
 * KHANDAQ (parity CNT-03): a QR code read from a picture of the person's: a file, the clipboard or
 * the screen. What the codes of a picture give is the contract of tools/links/qr_vectors.json
 * (reference: qr_vectors_check.py; docs/LINKS.md §7); quirc reads the codes (third_party/quirc).
 *
 * A picture is untrusted input, and so is what its codes say: its size is checked before it is
 * decoded, the time given to it is limited, and nothing here sends, joins or adds; what was found
 * is shown, and the person presses.
 */
namespace Air {

/** A picture of more pixels is refused before it is decoded; a longer side is scaled down. */
constexpr qint64 qrMaxPixels = 40 * 1000 * 1000;
/**
 * What bounds one pass: for each of 64 grids quirc looks at up to a square of this side for an
 * alignment pattern. Made to do so for every grid, it took 1.4 s of a core of an Apple M1 Max here
 * and 4.7 s at 4096 (airqr_test).
 */
constexpr int qrMaxSide = 2560;
/** No file that is larger is opened: the header of a picture says little of what follows it. */
constexpr qint64 qrMaxFileBytes = 64 * 1024 * 1024;
/**
 * No further pass over a picture begins after it. A pass itself cannot be cut short: whoever waits
 * for a picture made to be slow stops waiting (AirQrButton).
 */
constexpr int qrPassesMs = 4000;

/** What a picture gave. */
struct QrOutcome
{
    enum class Kind
    {
        /** A link of ours: a person or a group (link). */
        Link,
        /** Nothing but a whole Tox ID (value, 76 hex digits). */
        Id,
        /** Nothing but a key (value, 64 hex digits): the form that is open says whose. */
        Key,
        /** One of our links, cut or changed on its way. */
        Damaged,
        /** One of our links, of a kind or version this client does not know. */
        Update,
        NotKhandaq,
        NoCode,
        /** The source holds no picture. */
        NoPicture,
        /** The file or the picture does not read. */
        Unreadable,
        TooLarge,
        /** Asked to stop: told to nobody (AirQrScan). */
        Cancelled,
    };

    QrOutcome() = default;
    explicit QrOutcome(Kind kind_);

    Kind kind = Kind::NoCode;
    Links::Link link;
    QString value;
    /**
     * KHANDAQ (APP-07, the camera): the link of ours as the code holds it (Link, and the first refused, Damaged or
     * Update), the word findLink took, for a form that reads links itself (Import appearance, whose kind a this
     * parser stops at). Empty for any other kind: what a code not ours says (a Wi-Fi password) is never kept.
     */
    QString text;

    /** Whether a code said something a form or a card takes. */
    bool found() const;
};

/** What the raw texts of the codes of one picture give, in the order they were found. */
QrOutcome readCodes(const QStringList& texts);

/**
 * The raw bytes of every code in a picture of Format_Grayscale8. Called off the main thread, and
 * for two pictures at once.
 */
using QrDecode = std::function<QVector<QByteArray>(const QImage& gray)>;
/** quirc: each call with a reader of its own, of which a picture has at most 64 codes. */
QrDecode qrDecode();

/**
 * The picture at path, upright and no larger than qrMaxSide, or a null one and why in refused. Only
 * the formats people keep pictures in are opened (PNG, JPEG, BMP, GIF, WebP), by what the file is
 * rather than by its name.
 */
QImage loadQrPicture(const QString& path, QrOutcome::Kind* refused);

/**
 * The picture of bytes such as a picture file holds, as the clipboard may hold them, by the rules
 * of loadQrPicture: the same formats, no more than qrMaxFileBytes, and its size read from its
 * header before it is decoded.
 */
QImage loadQrBytes(const QByteArray& bytes, QrOutcome::Kind* refused);

/**
 * The codes of picture: as it is, then inverted, then both at half the size, where a code on a
 * noisy photo reads better. The first pass whose codes say something ends it; the codes of all of
 * them are told of together otherwise. cancelled is asked before each pass, and none but the first
 * begins later than passesMs.
 */
QrOutcome readQr(const QImage& picture, const QrDecode& decode, const std::atomic<bool>& cancelled,
                 int passesMs = qrPassesMs);

} // namespace Air
