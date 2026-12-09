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
#include <QJsonArray>
#include <QJsonObject>
#include <QSize>
#include <QString>

/**
 * KHANDAQ (task 16, stage 5): export and import of the appearance (design/DESIGN.md, "Export and import, in
 * detail"; kind "a" of docs/LINKS.md). The port of tools/appearance/exchange.py on the limits gen-design-tokens.py
 * writes into AirTokens::Exchange, tested against every vector of tools/appearance/exchange_vectors.json.
 *
 * A look is what travels: the portable keys of the appearance document as the device reads them (mode, theme,
 * black, custom, background, density where the document holds it, type), never the per-chat map. It is held as the
 * JSON object of the reference, so a look compares with a vector as it is.
 *
 * Everything read here is untrusted input: a file is capped in size before anything of it is decoded, the nesting
 * of a file or a link before any parser runs, and the JSON is read by a strict reader of its own with the semantics
 * of the reference's json.loads (the last of two equal keys wins, a whole number and a fraction differ, NaN and
 * Infinity refused), which no platform parser has. Then known keys only, each of its type and in its range of
 * tokens.json, a name this version does not have read as made by a newer one. Nothing here logs: a refusal says only
 * its code and the step (detail).
 */
namespace Air {
namespace Exchange {

/** The format of a file and of the appearance document. */
constexpr char format[] = "khandaq-appearance";
constexpr int version = 1;
/** The kind of a link (docs/LINKS.md §2.1) and the version of it this client reads and writes. */
constexpr char linkKind[] = "a";
constexpr int linkVersion = 1;
/** The suffix of a file, without its dot. */
constexpr char fileSuffix[] = "khandaq-appearance";

/** A refusal's code (a file and the look of a link). */
constexpr char tooLarge[] = "too_large";
constexpr char notAppearance[] = "not_appearance";
constexpr char damaged[] = "damaged";
constexpr char newer[] = "newer";
constexpr char photo[] = "photo";

using Look = QJsonObject;

/**
 * A number of a compact look (exchange.number_text): the double with four decimals, then its trailing zeros and its
 * point taken off; "-0" is "0".
 */
QString numberText(double value);
/**
 * The compact JSON of a value (exchange.compact_json): no spaces, numbers by numberText, strings as Python's
 * json.dumps writes them with ensure_ascii; the keys of an object in the order of the look (format, version, mode,
 * theme, black, custom, background, density, type, then those within them), which a QJsonObject does not keep.
 */
QByteArray compactJson(const QJsonValue& value);

/**
 * The look a device exports from its stored document (exchange.look_of): a photo wallpaper as {"kind", "dim",
 * "blur"} when the person includes the photo, else {"kind": "photo"}; type.interface only where the document holds
 * it (the phones).
 */
Look lookOf(const QJsonObject& document, bool includePhoto);
/**
 * A file (exchange.file_bytes): the format, the version, the look and, when given, the picture in standard padded
 * base64; readable JSON, two spaces an indent, ASCII.
 */
QByteArray fileBytes(const Look& look, const QByteArray& picture = QByteArray());
/** The link of a look (exchange.link_of): the web form of kind "a" version 1, its one field base64url. */
QString linkOf(const Look& look);
/** Whether a link is offered as a QR code: at most AirTokens::Exchange::linkQrMaxChars characters. */
bool qrOffered(const QString& link);
/** The name of an exported file: appearance-YYYY-MM-DD.khandaq-appearance, the date of the export. */
QString fileName(const QDate& date);

/** What reading a file or a link gives. */
struct Read
{
    bool ok = false;
    /** When not ok: too_large, not_appearance, damaged, newer or photo; for a link also a code of docs/LINKS.md. */
    QString code;
    /** The step that refused it: for tests and the log, never the screen. */
    QString detail;
    Look look;
    /** The picture of a photo wallpaper that travelled in a file: the JPEG as it came, to be encoded again. */
    QByteArray picture;
};

/**
 * A file read for the preview (exchange.read_file), in the reference's order of checks: the size before anything is
 * decoded, the nesting before anything is parsed, strict UTF-8 without a byte order mark, JSON, the format, the
 * version, the picture, the look.
 */
Read readFile(const QByteArray& data);
/**
 * A file at path: its size from the file system, then at most AirTokens::Exchange::fileMaxBytes and one byte read in
 * bounded chunks, so a file above the cap is refused without being read whole. One that does not open is damaged.
 */
Read readFile(const QString& path);
/**
 * A link read for the preview (exchange.read_link): the envelope and its check by docs/LINKS.md, then kind "a"
 * version 1: one field, canonical unpadded base64url of at most AirTokens::Exchange::linkPayloadMaxBytes, strict
 * UTF-8 JSON, the look. A person's or a group's link is not_appearance; a refusal of the envelope keeps its code.
 */
Read readLink(const QString& text);
/**
 * Whether text is a link of kind "a" that the envelope of docs/LINKS.md takes as far as its check: the parser of
 * the links stops at it as unsupported_kind, and the router gives it to the import preview.
 */
bool isAppearanceLink(const QString& text);

/**
 * What the link's error screen says of a link of an appearance that is refused (docs/LINKS.md §4.1, design/DESIGN.md
 * "Export and import, in detail"): "damaged" for a damaged look, "update" for a newer one, else the message of the
 * envelope's code.
 */
QString linkMessageOf(const QString& code);

/** The width and height a JPEG's first frame header gives (exchange.jpeg_size); an invalid size for none. */
QSize jpegSize(const QByteArray& data);

/**
 * What Apply writes (exchange.apply_look): document with the look's portable keys in place of its own; kept as they
 * were: "chats", every key this version does not know, density and type.interface where the look leaves them out,
 * and the wallpaper of every chat where the look's photo did not travel. A photo that did travel is written under
 * photoId with samples (two #rrggbb); false, and nothing written, when it has no id.
 */
bool applyLook(const QJsonObject& document, const Look& look, const QString& photoId,
               const QJsonArray& samples, QJsonObject* written);

/**
 * The look as the desktop applies it (design/DESIGN.md, "Sync between devices"): without type.interface, since the
 * interface size of the computer stays in khandaq.ini and out of the document.
 */
Look withoutInterface(const Look& look);
/** Whether a look's wallpaper is a photo that did not travel: the device keeps its own. */
bool photoKept(const Look& look);
/** Whether a look's wallpaper is a photo that travelled with its picture. */
bool photoTravelled(const Look& look);

} // namespace Exchange
} // namespace Air
