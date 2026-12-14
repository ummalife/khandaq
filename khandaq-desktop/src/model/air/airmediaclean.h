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

#include "src/model/air/airmessagemenu.h"

#include <QByteArray>
#include <QHash>
#include <QString>
#include <QStringList>
#include <QVector>

/**
 * KHANDAQ (MED-25, 10.12.2026): what a photo or a video sent as media keeps (docs/MEDIA-METADATA.md): its picture,
 * which way up it is and its colours; never the place, the device, the owner or the dates. The port of
 * tools/media-metadata/build_media_metadata_vectors.py (kind_of, tiff_orientation, strip_jpeg, strip_png, strip_gif,
 * strip_webp, strip_bmff, is_clean), tested against every case of media_metadata_vectors.json, and the copy a send
 * takes: cleaned, or encoded anew from its pixels where it cannot be (section 6), under a name of its own (section 7).
 * Version 2 (MED-26, 12.12.2026): a HEIF or an AVIF keeps only the picture it shows (section 3.5.1, heif_parts), and a
 * WebM, Matroska or AVI video is no media (section 6).
 * Nothing here logs a path, a name or a byte of a file.
 */
namespace Air {
namespace MediaClean {

/** What a file is by its first bytes, never by its name (section 2). */
enum class Kind
{
    Jpeg,
    Png,
    Gif,
    Webp,
    Bmff,
    Other,
};

/** The kind of a file from its first bytes (at least 12 of them, when the file has them). */
Kind kindOf(const QByteArray& head);
/** The name the vectors give a kind: "jpeg", "png", "gif", "webp", "bmff" or "other". */
QString kindName(Kind kind);

/**
 * The orientation the first directory of a TIFF (the body of an Exif) says: 1 to 8, and 1 for anything else (no tag,
 * another type or count, a value out of range, a structure that cannot be read).
 */
int tiffOrientation(const QByteArray& tiff);
/** The TIFF a client writes for an orientation other than 1: big-endian, one directory, one entry. */
QByteArray orientationTiff(int orientation);
/** The orientation a JPEG's first Exif or a PNG's first eXIf says; 1 for any other file. */
int orientationOf(const QByteArray& data);

/**
 * The file as it may go as media (section 3), in out; false, with out untouched, when its structure cannot be walked
 * or its kind is other (section 6).
 */
bool strip(const QByteArray& data, QByteArray* out);
/** Clean means that cleaning changes nothing (section 5). */
bool isClean(const QByteArray& data);

/**
 * The items of the picture of a HEIF or an AVIF as the cleaner reads them (section 3.5.1, heif_parts), each list in
 * ascending order: kept (the picture shown), metadata (Exif, XMP, any mime or uri item) and dropped (every other
 * item); and, read from the same bytes, the items whose infe says hidden and the references as "type from>to,to".
 */
struct HeifParts
{
    QList<quint64> kept;
    QList<quint64> metadata;
    QList<quint64> dropped;
    QList<quint64> hidden;
    QStringList references;
};
/** The HeifParts of the first top-level meta of data; false when it has none or it cannot be read. */
bool heifParts(const QByteArray& data, HeifParts* parts);

/**
 * The file at path cleaned where it is: an MP4, a QuickTime file, a HEIF or an AVIF in place (its length and every
 * offset kept, a few bytes written), any other kind written again. False, with the file as it was, when it cannot be
 * cleaned. For a file of the app's own (a circle).
 */
bool cleanFile(const QString& path);

/** Where the copies of media for sending are kept, under the media root of the space (Spaces::mediaRoot). */
QString sentFolder(const QString& mediaRoot);
/**
 * KHANDAQ (task 31, the audit of MSG-34, 2h): whether path is a copy the app made to send, a file
 * right in sentFolder or in the folder of the pictures pasted, taken from the screen or from the
 * camera (mediaRoot + "images"), by their clean paths. A file the person chose elsewhere is not.
 */
bool isAppCopy(const QString& path, const QString& mediaRoot);

/**
 * The stem and the extension of a media item by its bytes, after its cleaning (section 7, media_name): "photo" with
 * jpg, png, gif or webp; a HEIF or an AVIF photo (a top-level meta of the handler pict) "photo" with avif (major brand
 * avif or avis) or heic; a video (a track of the handler vide) "video" with mov (major brand qt or no ftyp), 3gp (a
 * major brand starting 3g) or mp4. False for sound alone (no media: it keeps its name), a kind of section 6 and a file
 * whose boxes cannot be walked.
 */
bool mediaStem(const QByteArray& data, QString* stem, QString* extension);
/** A media name: stem, "_", eight random lower case hexadecimal digits, ".", extension (section 7). */
QString mediaName(const QString& stem, const QString& extension);

/**
 * A picture the app made (a pasted picture, a picture of the screen), cleaned (section 4) and written into folder
 * (made when missing) under its media name; its path, empty when it cannot be cleaned or written.
 */
QString writeCleaned(const QString& folder, const QByteArray& bytes);

/** What prepare made of a photo or a video. */
struct Prepared
{
    enum class Outcome
    {
        /** Cleaned, or encoded anew from its pixels and cleaned: path is its copy for sending. */
        Cleaned,
        /**
         * It cannot be read, is empty or is over the cap of a file: nothing is copied, path is the source, and the
         * checks of the send refuse it in the words they have for any file. Or it is sound alone in an ISO file: no
         * media, it goes as it is under its own name (section 7).
         */
        Untouched,
        /**
         * It cannot be prepared: it is not sent as media (the send offers it as a file); path is empty. A video in
         * WebM, Matroska or AVI is so (section 6, version 2).
         */
        Refused,
    };
    Outcome outcome = Outcome::Refused;
    QString path;
};

/**
 * The copy of the photo or the video at source that a send takes, in folder (made when missing): cleaned by its kind
 * (section 3); a picture whose structure cannot be walked, or of another kind the system decodes (BMP, TIFF, a HEIC
 * on a system that reads one), encoded anew upright from its pixels as a JPEG, a PNG when it has transparency, and
 * cleaned (sections 4 and 6); anything else refused, a WebM, Matroska or AVI video among it (version 2). A file that
 * cannot be read, is empty or is over the cap of a file, or an ISO file of sound alone (no media, section 7), is left
 * as it is (Untouched). The copy is named by its bytes (mediaStem). The source is never changed.
 * Off the main thread: it reads and writes the whole file.
 */
Prepared prepare(const QString& source, const QString& folder);

/** Whether a file of that name is sent as media when it is forwarded or chosen as a photo or a video. */
bool isMediaName(const QString& fileName);

/**
 * KHANDAQ (MED-25, section 1): the files of a forward that are media, each once, in their order: a file whose name is
 * a photo's or a video's and every file of an album.
 */
QStringList forwardMedia(const QVector<ForwardItem>& items);
/**
 * The items of a forward with each media file replaced by its copy for sending (prepared: source to copy); an item
 * one of whose files has no copy goes without it (an album keeps its other items, a file goes away), and those files
 * are added to refused, in their order.
 */
QVector<ForwardItem> forwardPrepared(const QVector<ForwardItem>& items,
                                     const QHash<QString, QString>& prepared, QStringList* refused);

} // namespace MediaClean
} // namespace Air
