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

#include "airmediaclean.h"

#include "src/core/khandaqlimits.h"
#include "src/model/air/airalbum.h"

#include <QBuffer>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QImageReader>
#include <QImageWriter>
#include <QMap>
#include <QRandomGenerator>
#include <QSaveFile>
#include <QPair>
#include <QSet>

#include <algorithm>
#include <cstring>
#include <limits>

namespace Air {
namespace MediaClean {

namespace {

/** A picture of a walkable kind is read whole up to this size; a larger one is encoded anew from its pixels. */
constexpr qint64 mostInMemory = 256LL * 1024 * 1024;
/** The most a box of the movie or a picture's meta may hold to be read (an index of hours of video is a few MB). */
constexpr qint64 mostLoadedBox = 128LL * 1024 * 1024;
/** The guard of every decode of a picture on the desktop: at most 64 megapixels and 16384 on a side. */
constexpr qint64 mostPixels = 64LL * 1000 * 1000;
constexpr int mostSide = 16384;
/** The quality of a JPEG encoded anew from the pixels of a picture that could not be cleaned as it is. */
constexpr int reencodedQuality = 92;
/** The bytes of a file read to tell its kind and the brands of an ISO base media file. */
constexpr qint64 headBytes = 256;
/** How many random names are tried before a copy gives up. */
constexpr int nameTries = 16;

constexpr quint32 tagOrientation = 0x0112;

const uchar* bytesOf(const QByteArray& data)
{
    return reinterpret_cast<const uchar*>(data.constData());
}

/** Big-endian or little-endian integers of a buffer at an offset the caller checked. */
quint32 read16(const uchar* p, bool little)
{
    return little ? (static_cast<quint32>(p[0]) | static_cast<quint32>(p[1]) << 8)
                  : (static_cast<quint32>(p[0]) << 8 | static_cast<quint32>(p[1]));
}

quint32 read32(const uchar* p, bool little)
{
    return little ? (static_cast<quint32>(p[0]) | static_cast<quint32>(p[1]) << 8
                     | static_cast<quint32>(p[2]) << 16 | static_cast<quint32>(p[3]) << 24)
                  : (static_cast<quint32>(p[0]) << 24 | static_cast<quint32>(p[1]) << 16
                     | static_cast<quint32>(p[2]) << 8 | static_cast<quint32>(p[3]));
}

void put16(QByteArray* out, quint32 value)
{
    out->append(static_cast<char>((value >> 8) & 0xFF));
    out->append(static_cast<char>(value & 0xFF));
}

void put32(QByteArray* out, quint32 value)
{
    put16(out, value >> 16);
    put16(out, value & 0xFFFF);
}

void put32Little(QByteArray* out, quint32 value)
{
    for (int shift = 0; shift < 32; shift += 8) {
        out->append(static_cast<char>((value >> shift) & 0xFF));
    }
}

/** Whether data holds prefix at at. */
bool holdsAt(const QByteArray& data, qint64 at, const char* prefix, int length)
{
    return at >= 0 && length <= data.size() && at <= data.size() - length
           && std::memcmp(data.constData() + at, prefix, static_cast<size_t>(length)) == 0;
}

/** The CRC-32 of a PNG chunk (ISO 3309, as zlib.crc32). */
quint32 crc32Of(const QByteArray& data)
{
    static const QVector<quint32> table = [] {
        QVector<quint32> made(256);
        for (quint32 n = 0; n < 256; ++n) {
            quint32 c = n;
            for (int k = 0; k < 8; ++k) {
                c = (c & 1) ? 0xEDB88320u ^ (c >> 1) : c >> 1;
            }
            made[static_cast<int>(n)] = c;
        }
        return made;
    }();
    quint32 crc = 0xFFFFFFFFu;
    for (const char byte : data) {
        crc = table.at(static_cast<int>((crc ^ static_cast<uchar>(byte)) & 0xFF)) ^ (crc >> 8);
    }
    return crc ^ 0xFFFFFFFFu;
}

// ---- JPEG (section 3.1) ----------------------------------------------------------------------------------------

constexpr int markerSoi = 0xD8;
constexpr int markerEoi = 0xD9;
constexpr int markerSos = 0xDA;

const char exifId[] = "Exif\0\0";
constexpr int exifIdLength = 6;
const char jfifId[] = "JFIF\0";
constexpr int jfifIdLength = 5;

struct Segment
{
    int marker;
    qint64 start;
    qint64 end;
};

bool isSof(int marker)
{
    return marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
}

bool isRestart(int marker)
{
    return marker >= 0xD0 && marker <= 0xD7;
}

/**
 * The segments of the first picture, SOI to EOI, each from the 0xFF of its marker to its end, a scan to the end of
 * its entropy-coded data (jpeg_frame); false when the file is not a whole JPEG with a frame and a scan.
 */
bool jpegFrame(const QByteArray& data, QVector<Segment>* out)
{
    const qint64 n = data.size();
    const uchar* const d = bytesOf(data);
    if (n < 4 || d[0] != 0xFF || d[1] != markerSoi) {
        return false;
    }
    out->append({markerSoi, 0, 2});
    qint64 i = 2;
    bool frame = false;
    bool scan = false;
    while (true) {
        if (i >= n || d[i] != 0xFF) {
            return false;
        }
        while (i + 1 < n && d[i + 1] == 0xFF) {
            ++i;
        }
        if (i + 1 >= n) {
            return false;
        }
        const int marker = d[i + 1];
        if (marker == markerEoi) {
            if (!(frame && scan)) {
                return false;
            }
            out->append({markerEoi, i, i + 2});
            return true;
        }
        if (marker == 0x00 || marker == 0x01 || marker == markerSoi || isRestart(marker)) {
            return false;
        }
        if (i + 4 > n) {
            return false;
        }
        const qint64 length = read16(d + i + 2, false);
        const qint64 end = i + 2 + length;
        if (length < 2 || end > n) {
            return false;
        }
        if (marker == markerSos) {
            scan = true;
            qint64 j = end;
            while (true) {
                if (j + 1 >= n) {
                    return false;
                }
                if (d[j] == 0xFF && !(d[j + 1] == 0x00 || isRestart(d[j + 1]))) {
                    break;
                }
                j += d[j] == 0xFF ? 2 : 1;
            }
            out->append({markerSos, i, j});
            i = j;
            continue;
        }
        if (isSof(marker)) {
            frame = true;
        }
        out->append({marker, i, end});
        i = end;
    }
}

/** Whether a segment's payload (after its marker and length) starts with prefix. */
bool payloadStarts(const QByteArray& data, const Segment& segment, const char* prefix, int length)
{
    return segment.end - segment.start - 4 >= length && holdsAt(data, segment.start + 4, prefix, length);
}

bool isExif(const QByteArray& data, const Segment& segment)
{
    return segment.marker == 0xE1 && payloadStarts(data, segment, exifId, exifIdLength);
}

bool isJfif(const QByteArray& data, const Segment& segment)
{
    return segment.marker == 0xE0 && payloadStarts(data, segment, jfifId, jfifIdLength);
}

/** The APPn segments that stay as they are: the ICC profile and Adobe (JPEG_KEPT_APPS). */
bool isKeptApp(const QByteArray& data, const Segment& segment)
{
    return (segment.marker == 0xE2 && payloadStarts(data, segment, "ICC_PROFILE\0", 12))
           || (segment.marker == 0xEE && payloadStarts(data, segment, "Adobe", 5));
}

bool isMetadataMarker(int marker)
{
    return (marker >= 0xE0 && marker <= 0xEF) || marker == 0xFE;
}

/**
 * The JFIF APP0 as it goes (jfif_kept): as it is without a thumbnail, its first 12 payload bytes and two zero sides
 * with one, nothing when it is too short to be a JFIF.
 */
QByteArray jfifKept(const QByteArray& data, const Segment& segment)
{
    const QByteArray payload = data.mid(static_cast<int>(segment.start + 4),
                                        static_cast<int>(segment.end - segment.start - 4));
    if (payload.size() < 14) {
        return QByteArray();
    }
    const QByteArray plain = payload.left(12) + QByteArray(2, '\0');
    if (payload == plain) {
        return data.mid(static_cast<int>(segment.start), static_cast<int>(segment.end - segment.start));
    }
    QByteArray out("\xFF\xE0", 2);
    put16(&out, static_cast<quint32>(2 + plain.size()));
    return out + plain;
}

QByteArray jpegExifSegment(int orientation)
{
    const QByteArray body = QByteArray(exifId, exifIdLength) + orientationTiff(orientation);
    QByteArray out("\xFF\xE1", 2);
    put16(&out, static_cast<quint32>(2 + body.size()));
    return out + body;
}

bool stripJpeg(const QByteArray& data, QByteArray* out)
{
    QVector<Segment> segments;
    if (!jpegFrame(data, &segments)) {
        return false;
    }
    int orientation = 0;
    bool jfifSeen = false;
    QByteArray jfif;
    QByteArray rest;
    for (int k = 1; k < segments.size(); ++k) {
        const Segment& segment = segments.at(k);
        if (orientation == 0 && isExif(data, segment)) {
            const qint64 at = segment.start + 4 + exifIdLength;
            orientation = tiffOrientation(
                data.mid(static_cast<int>(at), static_cast<int>(segment.end - at)));
        }
        if (isJfif(data, segment)) {
            if (!jfifSeen) {
                jfifSeen = true;
                jfif = jfifKept(data, segment);
            }
            continue;
        }
        if (!isMetadataMarker(segment.marker) || isKeptApp(data, segment)) {
            rest.append(data.constData() + segment.start, static_cast<int>(segment.end - segment.start));
        }
    }
    QByteArray made("\xFF\xD8", 2);
    made += jfif;
    if (orientation > 1) {
        made += jpegExifSegment(orientation);
    }
    made += rest;
    *out = made;
    return true;
}

// ---- PNG (section 3.2) -----------------------------------------------------------------------------------------

const char pngSignature[] = "\x89PNG\r\n\x1a\n";
constexpr int pngSignatureLength = 8;

struct Chunk
{
    QByteArray type;
    qint64 start;
    qint64 end;
};

bool isLetters(const QByteArray& type)
{
    for (const char c : type) {
        if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
            return false;
        }
    }
    return !type.isEmpty();
}

/** The chunks of a PNG, IHDR first to IEND (png_chunks); false when it is not whole. */
bool pngChunks(const QByteArray& data, QVector<Chunk>* out)
{
    if (!holdsAt(data, 0, pngSignature, pngSignatureLength)) {
        return false;
    }
    const qint64 n = data.size();
    qint64 i = pngSignatureLength;
    while (true) {
        if (i + 12 > n) {
            return false;
        }
        const qint64 length = read32(bytesOf(data) + i, false);
        const QByteArray type = data.mid(static_cast<int>(i + 4), 4);
        const qint64 end = i + 12 + length;
        if (end > n || !isLetters(type)) {
            return false;
        }
        if (out->isEmpty() && type != "IHDR") {
            return false;
        }
        out->append({type, i, end});
        if (type == "IEND") {
            return true;
        }
        i = end;
    }
}

/** What draws the picture (PNG_KEPT). */
bool isKeptChunk(const QByteArray& type)
{
    static const QSet<QByteArray> kept = {"IHDR", "PLTE", "IDAT", "IEND", "tRNS", "cHRM", "gAMA", "iCCP",
                                          "sBIT", "sRGB", "cICP", "mDCV", "cLLI", "mDCv", "cLLi", "bKGD",
                                          "pHYs", "sPLT", "hIST", "acTL", "fcTL", "fdAT"};
    return kept.contains(type);
}

QByteArray pngChunk(const QByteArray& type, const QByteArray& body)
{
    QByteArray out;
    put32(&out, static_cast<quint32>(body.size()));
    out += type + body;
    put32(&out, crc32Of(type + body));
    return out;
}

bool stripPng(const QByteArray& data, QByteArray* out)
{
    QVector<Chunk> chunks;
    if (!pngChunks(data, &chunks)) {
        return false;
    }
    int orientation = 0;
    QVector<QByteArray> kept;
    for (const Chunk& chunk : chunks) {
        if (orientation == 0 && chunk.type == "eXIf") {
            orientation = tiffOrientation(
                data.mid(static_cast<int>(chunk.start + 8), static_cast<int>(chunk.end - chunk.start - 12)));
        }
        if (isKeptChunk(chunk.type)) {
            kept.append(data.mid(static_cast<int>(chunk.start), static_cast<int>(chunk.end - chunk.start)));
        }
    }
    QByteArray made(pngSignature, pngSignatureLength);
    made += kept.at(0);
    if (orientation > 1) {
        made += pngChunk("eXIf", orientationTiff(orientation));
    }
    for (int k = 1; k < kept.size(); ++k) {
        made += kept.at(k);
    }
    *out = made;
    return true;
}

// ---- GIF (section 3.3) -----------------------------------------------------------------------------------------

bool stripGif(const QByteArray& data, QByteArray* out)
{
    const qint64 n = data.size();
    const uchar* const d = bytesOf(data);
    if (n < 13 || !(holdsAt(data, 0, "GIF87a", 6) || holdsAt(data, 0, "GIF89a", 6))) {
        return false;
    }
    const auto colours = [](uchar flags) -> qint64 {
        return (flags & 0x80) ? 3 * (static_cast<qint64>(2) << (flags & 7)) : 0;
    };
    // The end of a run of data sub-blocks that starts at j, or -1 when it runs past the end.
    const auto blocks = [d, n](qint64 j) -> qint64 {
        while (true) {
            if (j >= n) {
                return -1;
            }
            const qint64 size = d[j];
            j += 1 + size;
            if (size == 0) {
                return j;
            }
        }
    };
    static const QVector<QByteArray> keptApplications = {"NETSCAPE2.0", "ANIMEXTS1.0", "ICCRGBG1012"};
    qint64 i = 13 + colours(d[10]);
    if (i > n) {
        return false;
    }
    QByteArray made = data.left(static_cast<int>(i));
    while (true) {
        if (i >= n) {
            return false;
        }
        const uchar block = d[i];
        if (block == 0x3B) {
            made.append('\x3b');
            *out = made;
            return true;
        }
        qint64 j = 0;
        if (block == 0x2C) {
            if (i + 11 > n) {
                return false;
            }
            j = blocks(i + 10 + colours(d[i + 9]) + 1);
            if (j < 0) {
                return false;
            }
            made.append(data.constData() + i, static_cast<int>(j - i));
        } else if (block == 0x21) {
            if (i + 2 > n) {
                return false;
            }
            const uchar label = d[i + 1];
            j = blocks(i + 2);
            if (j < 0) {
                return false;
            }
            const bool application = label == 0xFF && d[i + 2] == 11;
            const QByteArray name = application ? data.mid(static_cast<int>(i + 3), 11) : QByteArray();
            if (label == 0xF9 || label == 0x01 || (application && keptApplications.contains(name))) {
                made.append(data.constData() + i, static_cast<int>(j - i));
            }
        } else {
            return false;
        }
        i = j;
    }
}

// ---- WebP (section 3.4) ----------------------------------------------------------------------------------------

bool stripWebp(const QByteArray& data, QByteArray* out)
{
    if (data.size() < 12 || !holdsAt(data, 0, "RIFF", 4) || !holdsAt(data, 8, "WEBP", 4)) {
        return false;
    }
    const qint64 end = 8 + static_cast<qint64>(read32(bytesOf(data) + 4, true));
    if (end > data.size() || end < 12) {
        return false;
    }
    static const QVector<QByteArray> kept = {"VP8 ", "VP8L", "VP8X", "ANIM", "ANMF", "ALPH", "ICCP"};
    QByteArray body("WEBP");
    qint64 i = 12;
    while (i < end) {
        if (i + 8 > end) {
            return false;
        }
        const qint64 size = read32(bytesOf(data) + i + 4, true);
        const qint64 j = i + 8 + size + (size & 1);
        if (j > end) {
            return false;
        }
        const QByteArray fourcc = data.mid(static_cast<int>(i), 4);
        if (kept.contains(fourcc)) {
            QByteArray chunk = data.mid(static_cast<int>(i), static_cast<int>(j - i));
            if (fourcc == "VP8X" && size >= 1) {
                // The flags of EXIF (0x08) and XMP (0x04).
                chunk[8] = static_cast<char>(static_cast<uchar>(chunk.at(8)) & ~0x0Cu & 0xFFu);
            }
            body += chunk;
        }
        i = j;
    }
    QByteArray made("RIFF");
    put32Little(&made, static_cast<quint32>(body.size()));
    *out = made + body;
    return true;
}

// ---- MP4, QuickTime, 3GP, HEIF and AVIF (section 3.5) -----------------------------------------------------------

/** A change to the bytes of a file: bytes written at at, or zeros of that count. */
struct Patch
{
    qint64 at;
    QByteArray bytes;
    qint64 zeros;
};

/** The bytes of a whole file, in memory or on a device, read in parts. */
class Reader
{
public:
    explicit Reader(const QByteArray& data)
        : memory(&data)
        , device(nullptr)
        , total(data.size())
    {
    }
    explicit Reader(QIODevice& file)
        : memory(nullptr)
        , device(&file)
        , total(file.size())
    {
    }
    qint64 size() const
    {
        return total;
    }
    /** count bytes from at; false when they are not all there or too many to hold. */
    bool read(qint64 at, qint64 count, QByteArray* out) const
    {
        if (at < 0 || count < 0 || at > total || count > total - at || count > mostLoadedBox) {
            return false;
        }
        if (device) {
            if (!device->seek(at)) {
                return false;
            }
            *out = device->read(count);
            return out->size() == count;
        }
        if (memory) {
            *out = memory->mid(static_cast<int>(at), static_cast<int>(count));
            return true;
        }
        return false;
    }

private:
    const QByteArray* memory;
    QIODevice* device;
    qint64 total;
};

/** A part of a file held in memory, read at offsets of the file; a read outside it marks it bad. */
class View
{
public:
    View(const QByteArray& data_, qint64 base_)
        : data(data_)
        , base(base_)
        , end(base_ + data_.size())
    {
    }
    bool has(qint64 at, qint64 count) const
    {
        return at >= base && count >= 0 && at <= end && count <= end - at;
    }
    quint32 u8(qint64 at) const
    {
        return has(at, 1) ? bytesOf(data)[at - base] : fail();
    }
    quint32 u16(qint64 at) const
    {
        return has(at, 2) ? read16(bytesOf(data) + (at - base), false) : fail();
    }
    quint32 u32(qint64 at) const
    {
        return has(at, 4) ? read32(bytesOf(data) + (at - base), false) : fail();
    }
    quint64 u64(qint64 at) const
    {
        return static_cast<quint64>(u32(at)) << 32 | u32(at + 4);
    }
    /** An unsigned integer of size bytes (0, 1, 2, 4 or 8); 0 for size 0. */
    quint64 number(qint64 at, int size) const
    {
        switch (size) {
        case 0:
            return 0;
        case 1:
            return u8(at);
        case 2:
            return u16(at);
        case 4:
            return u32(at);
        default:
            return u64(at);
        }
    }
    QByteArray fourcc(qint64 at) const
    {
        if (!has(at, 4)) {
            fail();
            return QByteArray();
        }
        return data.mid(static_cast<int>(at - base), 4);
    }

    const QByteArray& data;
    const qint64 base;
    const qint64 end;
    mutable bool bad = false;

private:
    quint32 fail() const
    {
        bad = true;
        return 0;
    }
};

struct Box
{
    QByteArray type;
    qint64 start = 0;
    /** The header, a uuid's 16 bytes counted. */
    qint64 header = 0;
    /** The size and the type, without a uuid's 16 bytes. */
    qint64 basic = 0;
    qint64 end = 0;
};

/** The box whose header the view holds at i, within end (bmff_boxes); false when it goes past end. */
bool boxAt(const View& view, qint64 i, qint64 end, Box* box)
{
    if (end - i < 8) {
        return false;
    }
    quint64 size = view.u32(i);
    const QByteArray type = view.fourcc(i + 4);
    qint64 basic = 8;
    if (size == 1) {
        if (end - i < 16) {
            return false;
        }
        size = view.u64(i + 8);
        basic = 16;
    } else if (size == 0) {
        size = static_cast<quint64>(end - i);
    }
    const qint64 header = basic + (type == "uuid" ? 16 : 0);
    if (view.bad || size < static_cast<quint64>(header) || size > static_cast<quint64>(end - i)) {
        return false;
    }
    box->type = type;
    box->start = i;
    box->header = header;
    box->basic = basic;
    box->end = i + static_cast<qint64>(size);
    return true;
}

/** The boxes from start to end of a view (bmff_boxes). */
bool boxesIn(const View& view, qint64 start, qint64 end, QVector<Box>* out)
{
    for (qint64 i = start; i < end;) {
        Box box;
        if (!boxAt(view, i, end, &box)) {
            return false;
        }
        out->append(box);
        i = box.end;
    }
    return true;
}

/** The boxes at the top of a file, read header by header. */
bool topBoxes(const Reader& reader, QVector<Box>* out)
{
    const qint64 end = reader.size();
    for (qint64 i = 0; i < end;) {
        QByteArray head;
        if (!reader.read(i, std::min<qint64>(16, end - i), &head)) {
            return false;
        }
        const View view(head, i);
        Box box;
        if (!boxAt(view, i, end, &box)) {
            return false;
        }
        out->append(box);
        i = box.end;
    }
    return true;
}

/** The first child of parent of type, its children read from first (child); present false when there is none. */
bool childOf(const View& view, const Box& parent, qint64 first, const char* type, Box* found, bool* present)
{
    QVector<Box> children;
    if (!boxesIn(view, first, parent.end, &children)) {
        return false;
    }
    for (const Box& box : children) {
        if (box.type == type) {
            *found = box;
            *present = true;
            return true;
        }
    }
    *present = false;
    return true;
}

bool childOf(const View& view, const Box& parent, const char* type, Box* found, bool* present)
{
    return childOf(view, parent, parent.start + parent.header, type, found, present);
}

/**
 * An ISO meta is a full box (version and flags before its children); a QuickTime one is not: its first child's type
 * stands where an ISO meta has the type of its hdlr (is_full_meta).
 */
bool isFullMeta(const View& view, const Box& box)
{
    const qint64 at = box.start + box.header;
    return at + 8 <= box.end && view.fourcc(at + 4) != "hdlr";
}

/** The handler of a track (its mdia's hdlr) or of a meta (its own hdlr); empty for none (handler_of). */
bool handlerOf(const View& view, const Box& box, QByteArray* handler)
{
    handler->clear();
    Box holder = box;
    if (box.type == "trak") {
        bool present = false;
        if (!childOf(view, box, "mdia", &holder, &present)) {
            return false;
        }
        if (!present) {
            return true;
        }
    }
    const qint64 start =
        holder.start + holder.header + (holder.type == "meta" && isFullMeta(view, holder) ? 4 : 0);
    QVector<Box> children;
    if (!boxesIn(view, start, holder.end, &children)) {
        return false;
    }
    for (const Box& child : children) {
        if (child.type == "hdlr") {
            *handler = view.fourcc(child.start + child.header + 8);
            return !view.bad;
        }
    }
    return !view.bad;
}

/** A byte range of the file [first, last). */
struct Range
{
    quint64 first;
    quint64 last;
};

/** What a walk of the boxes found to change. */
struct Walk
{
    QVector<Patch> patches;
    /** The samples of the tracks that go, to become zeros. */
    QVector<Range> dropped;
};

/** A box becomes free space of the same length: its type "free", everything after its size zero (blank). */
void blank(const Box& box, Walk* walk)
{
    walk->patches.append({box.start + 4, QByteArray("free"), 0});
    walk->patches.append({box.start + box.basic, QByteArray(), box.end - box.start - box.basic});
}

/** The creation and modification times of mvhd, tkhd or mdhd become 0 (zero_times). */
bool zeroTimes(const View& view, const Box& box, Walk* walk)
{
    const qint64 at = box.start + box.header;
    const qint64 span = view.u8(at) == 1 ? 16 : 8;
    if (view.bad || at + 4 + span > box.end) {
        return false;
    }
    walk->patches.append({at + 4, QByteArray(), span});
    return true;
}

/** A range of samples after the last one taken, joined to it when they touch. */
void addRange(QVector<Range>* ranges, quint64 first, quint64 last)
{
    if (!ranges->isEmpty() && ranges->last().last == first && first != last) {
        ranges->last().last = last;
        return;
    }
    ranges->append({first, last});
}

/** Every sample a track's sample table names in the file (sample_ranges), joined where they touch. */
bool sampleRanges(const View& view, const Box& stbl, QVector<Range>* ranges)
{
    Box sizes;
    bool present = false;
    if (!childOf(view, stbl, "stsz", &sizes, &present)) {
        return false;
    }
    if (!present && !childOf(view, stbl, "stz2", &sizes, &present)) {
        return false;
    }
    if (!present) {
        return false;
    }
    qint64 at = sizes.start + sizes.header;
    quint64 fixed = 0;
    quint64 count = 0;
    int bits = 32;
    if (sizes.type == "stsz") {
        fixed = view.u32(at + 4);
        count = view.u32(at + 8);
        if (!fixed && !view.has(at + 12, static_cast<qint64>(count) * 4)) {
            return false;
        }
    } else {
        bits = static_cast<int>(view.u8(at + 7));
        count = view.u32(at + 8);
        if (bits != 16 && bits != 8 && bits != 4) {
            return false;
        }
        if (!view.has(at + 12, static_cast<qint64>((count * static_cast<quint64>(bits) + 7) / 8))) {
            return false;
        }
    }
    if (view.bad) {
        return false;
    }
    if (count == 0) {
        return true;
    }
    const qint64 table = at + 12;
    const auto sizeOf = [&view, table, fixed, bits](quint64 k) -> quint64 {
        if (fixed) {
            return fixed;
        }
        const qint64 index = static_cast<qint64>(k);
        switch (bits) {
        case 32:
            return view.u32(table + 4 * index);
        case 16:
            return view.u16(table + 2 * index);
        case 8:
            return view.u8(table + index);
        default:
            return (view.u8(table + index / 2) >> (index % 2 == 0 ? 4 : 0)) & 15;
        }
    };

    Box offsetsBox;
    Box runsBox;
    bool offsetsPresent = false;
    bool runsPresent = false;
    if (!childOf(view, stbl, "stco", &offsetsBox, &offsetsPresent)
        || (!offsetsPresent && !childOf(view, stbl, "co64", &offsetsBox, &offsetsPresent))
        || !childOf(view, stbl, "stsc", &runsBox, &runsPresent)) {
        return false;
    }
    if (!offsetsPresent || !runsPresent) {
        return false;
    }
    at = offsetsBox.start + offsetsBox.header;
    const bool wide = offsetsBox.type == "co64";
    const qint64 chunks = view.u32(at + 4);
    const qint64 width = wide ? 8 : 4;
    if (!view.has(at + 8, chunks * width)) {
        return false;
    }
    const qint64 offsetsAt = at + 8;
    at = runsBox.start + runsBox.header;
    const qint64 runCount = view.u32(at + 4);
    if (view.bad || !view.has(at + 8, runCount * 12)) {
        return false;
    }
    QVector<quint64> runFirst;
    QVector<quint64> runSamples;
    for (qint64 k = 0; k < runCount; ++k) {
        runFirst.append(view.u32(at + 8 + 12 * k));
        runSamples.append(view.u32(at + 12 + 12 * k));
    }
    // The run of a chunk is the last one in the list whose first chunk is at most its index: with the runs in their
    // order (as every writer writes them) it moves forward with the index, else each chunk looks through all of them.
    const bool ordered = std::is_sorted(runFirst.begin(), runFirst.end());
    if (!ordered && chunks * runCount > 100LL * 1000 * 1000) {
        return false;
    }
    quint64 sample = 0;
    int run = -1;
    for (qint64 index = 1; index <= chunks; ++index) {
        quint64 offset = wide ? view.u64(offsetsAt + 8 * (index - 1)) : view.u32(offsetsAt + 4 * (index - 1));
        quint64 perChunk = 0;
        if (ordered) {
            while (run + 1 < runFirst.size() && runFirst.at(run + 1) <= static_cast<quint64>(index)) {
                ++run;
            }
            perChunk = run >= 0 ? runSamples.at(run) : 0;
        } else {
            for (int k = 0; k < runFirst.size(); ++k) {
                if (runFirst.at(k) <= static_cast<quint64>(index)) {
                    perChunk = runSamples.at(k);
                }
            }
        }
        if (fixed) {
            const quint64 take = std::min(perChunk, count - sample);
            if (take > 0) {
                if (take > (std::numeric_limits<quint64>::max() - offset) / fixed) {
                    return false;
                }
                addRange(ranges, offset, offset + take * fixed);
                sample += take;
            }
        } else {
            for (quint64 k = 0; k < perChunk && sample < count; ++k) {
                const quint64 size = sizeOf(sample);
                if (size > std::numeric_limits<quint64>::max() - offset) {
                    return false;
                }
                addRange(ranges, offset, offset + size);
                offset += size;
                ++sample;
            }
        }
        if (view.bad) {
            return false;
        }
    }
    return sample == count && !view.bad;
}

const QVector<QByteArray>& movieContainers()
{
    static const QVector<QByteArray> containers = {"trak", "mdia", "minf", "stbl", "edts",
                                                   "dinf", "mvex", "moof", "traf"};
    return containers;
}

/**
 * Within the movie (or a fragment): udta, meta and uuid blanked, the times of mvhd, tkhd and mdhd zeroed, a track
 * that is not a picture or a sound blanked with its samples to be zeroed (clean_movie_box). A picture is a track of
 * the handler vide or pict (the pictures of an image sequence such as an animated AVIF, version 2).
 */
bool cleanMovieBox(const View& view, const Box& box, Walk* walk)
{
    QVector<Box> children;
    if (!boxesIn(view, box.start + box.header, box.end, &children)) {
        return false;
    }
    for (const Box& found : children) {
        if (found.type == "udta" || found.type == "meta" || found.type == "uuid") {
            blank(found, walk);
        } else if (found.type == "mvhd" || found.type == "tkhd" || found.type == "mdhd") {
            if (!zeroTimes(view, found, walk)) {
                return false;
            }
        } else if (found.type == "trak") {
            QByteArray handler;
            if (!handlerOf(view, found, &handler)) {
                return false;
            }
            if (handler == "vide" || handler == "soun" || handler == "pict") {
                if (!cleanMovieBox(view, found, walk)) {
                    return false;
                }
                continue;
            }
            Box mdia;
            Box minf;
            Box stbl;
            bool present = false;
            if (!childOf(view, found, "mdia", &mdia, &present)) {
                return false;
            }
            if (present && !childOf(view, mdia, "minf", &minf, &present)) {
                return false;
            }
            if (present && !childOf(view, minf, "stbl", &stbl, &present)) {
                return false;
            }
            if (present && !sampleRanges(view, stbl, &walk->dropped)) {
                return false;
            }
            blank(found, walk);
        } else if (movieContainers().contains(found.type)) {
            if (!cleanMovieBox(view, found, walk)) {
                return false;
            }
        }
    }
    return !view.bad;
}

/** Where an item of a picture lies (an entry of iloc). */
struct ItemPlace
{
    quint64 method = 0;
    quint64 reference = 0;
    quint64 base = 0;
    QVector<QPair<quint64, quint64>> extents;
};

/** The 18 bytes an emptied Exif item starts with: a TIFF header offset of 0 and a TIFF with an empty directory. */
QByteArray emptyExifItem()
{
    return QByteArray("\x00\x00\x00\x00MM\x00\x2a\x00\x00\x00\x08\x00\x00\x00\x00\x00\x00", 18);
}

/** A reference between items (iref): its box, the item it is from and the items it is to. */
struct ItemReference
{
    Box box;
    quint64 from = 0;
    QVector<quint64> to;
};

/**
 * What cleanHeif reads in a picture's meta (heif_layout, section 3.5.1): the type and the infe of each item (iinf), its
 * place (iloc), the primary item (pitm), the references between items (iref), the properties (ipco) and which an item
 * has (ipma), the entity groups (grpl) and the item data box (idat).
 */
struct HeifLayout
{
    QMap<quint64, QByteArray> types;
    /** Where the body (version, flags) of each item's infe starts. */
    QMap<quint64, qint64> infes;
    QMap<quint64, ItemPlace> places;
    bool hasPrimary = false;
    quint64 primary = 0;
    QVector<ItemReference> references;
    bool hasIpco = false;
    /** The boxes of ipco, in order: property index k is properties[k - 1]; 0 is none. */
    QVector<Box> properties;
    QMap<quint64, QVector<int>> associations;
    /** The entity groups (grpl) and the entities each names. */
    QVector<QPair<Box, QVector<quint64>>> groups;
    bool hasIdat = false;
    Box idat;
};

/** Whether a field that ends at upTo lies within its box (need). */
bool within(const Box& box, qint64 upTo)
{
    return upTo <= box.end;
}

/** The HeifLayout of a picture's meta (a full box); false when one of its boxes cannot be walked (heif_layout). */
bool heifLayout(const View& view, const Box& meta, HeifLayout* layout)
{
    QVector<Box> children;
    if (!boxesIn(view, meta.start + meta.header + 4, meta.end, &children)) {
        return false;
    }
    for (const Box& box : children) {
        const qint64 at = box.start + box.header;
        if ((box.type == "pitm" || box.type == "iref" || box.type == "iinf") && !within(box, at + 4)) {
            // A full box: its version and flags.
            return false;
        }
        if (box.type == "pitm" && !layout->hasPrimary) {
            const int size = view.u8(at) == 0 ? 2 : 4;
            if (!within(box, at + 4 + size)) {
                return false;
            }
            layout->primary = view.number(at + 4, size);
            layout->hasPrimary = true;
        } else if (box.type == "idat" && !layout->hasIdat) {
            layout->idat = box;
            layout->hasIdat = true;
        } else if (box.type == "iref") {
            const int size = view.u8(at) == 0 ? 2 : 4;
            QVector<Box> references;
            if (!boxesIn(view, at + 4, box.end, &references)) {
                return false;
            }
            for (const Box& reference : references) {
                const qint64 p = reference.start + reference.header;
                if (!within(reference, p + size + 2)) {
                    return false;
                }
                const qint64 count = view.u16(p + size);
                if (!within(reference, p + size + 2 + count * size)) {
                    return false;
                }
                ItemReference made;
                made.box = reference;
                made.from = view.number(p, size);
                for (qint64 k = 0; k < count; ++k) {
                    made.to.append(view.number(p + size + 2 + k * size, size));
                }
                layout->references.append(made);
            }
        } else if (box.type == "iprp") {
            QVector<Box> parts;
            if (!boxesIn(view, at, box.end, &parts)) {
                return false;
            }
            for (const Box& part : parts) {
                const qint64 body = part.start + part.header;
                if (part.type == "ipco" && !layout->hasIpco) {
                    layout->hasIpco = true;
                    if (!boxesIn(view, body, part.end, &layout->properties)) {
                        return false;
                    }
                } else if (part.type == "ipma") {
                    if (!within(part, body + 8)) {
                        return false;
                    }
                    const int size = view.u8(body) < 1 ? 2 : 4;
                    const bool wide = (view.u8(body + 3) & 1) != 0;
                    const quint64 entries = view.u32(body + 4);
                    qint64 p = body + 8;
                    for (quint64 e = 0; e < entries && !view.bad; ++e) {
                        if (!within(part, p + size + 1)) {
                            return false;
                        }
                        const quint64 item = view.number(p, size);
                        const qint64 count = view.u8(p + size);
                        p += size + 1;
                        if (!within(part, p + count * (wide ? 2 : 1))) {
                            return false;
                        }
                        QVector<int>& indices = layout->associations[item];
                        for (qint64 k = 0; k < count; ++k) {
                            indices.append(wide ? static_cast<int>(view.u16(p) & 0x7FFF)
                                                : static_cast<int>(view.u8(p) & 0x7F));
                            p += wide ? 2 : 1;
                        }
                    }
                }
            }
        } else if (box.type == "grpl") {
            QVector<Box> groups;
            if (!boxesIn(view, at, box.end, &groups)) {
                return false;
            }
            for (const Box& group : groups) {
                if (group.type == "free" || group.type == "skip") {
                    continue;
                }
                const qint64 p = group.start + group.header;
                if (!within(group, p + 12)) {
                    return false;
                }
                const qint64 count = view.u32(p + 8);
                if (!within(group, p + 12 + 4 * count)) {
                    return false;
                }
                QVector<quint64> entities;
                for (qint64 k = 0; k < count; ++k) {
                    entities.append(view.u32(p + 12 + 4 * k));
                }
                layout->groups.append(qMakePair(group, entities));
            }
        } else if (box.type == "iinf") {
            const quint32 version = view.u8(at);
            QVector<Box> entries;
            if (view.bad || !boxesIn(view, at + 4 + (version == 0 ? 2 : 4), box.end, &entries)) {
                return false;
            }
            for (const Box& infe : entries) {
                const qint64 p = infe.start + infe.header;
                if (!within(infe, p + 6)) {
                    return false;
                }
                const quint32 v = view.u8(p);
                quint64 item = 0;
                if (v >= 2) {
                    item = v == 2 ? view.u16(p + 4) : view.u32(p + 4);
                    const qint64 typeAt = v == 2 ? p + 8 : p + 10;
                    if (!within(infe, typeAt + 4)) {
                        return false;
                    }
                    layout->types.insert(item, view.fourcc(typeAt));
                } else {
                    item = view.u16(p + 4);
                    layout->types.insert(item, QByteArray("mime"));
                }
                layout->infes.insert(item, p);
            }
        } else if (box.type == "iloc") {
            if (!within(box, at + 6)) {
                return false;
            }
            const quint32 version = view.u8(at);
            const int offsetSize = static_cast<int>(view.u8(at + 4) >> 4);
            const int lengthSize = static_cast<int>(view.u8(at + 4) & 15);
            const int baseSize = static_cast<int>(view.u8(at + 5) >> 4);
            const bool indexed = version == 1 || version == 2;
            const int indexSize = indexed ? static_cast<int>(view.u8(at + 5) & 15) : 0;
            for (const int size : {offsetSize, lengthSize, baseSize, indexSize}) {
                if (size != 0 && size != 4 && size != 8) {
                    return false;
                }
            }
            qint64 p = at + 6;
            bool past = false;
            const auto take = [&view, &p, &box, &past](int size) -> quint64 {
                if (p + size > box.end) {
                    past = true;
                    return 0;
                }
                const quint64 value = view.number(p, size);
                p += size;
                return value;
            };
            const int countSize = version < 2 ? 2 : 4;
            const quint64 items = take(countSize);
            for (quint64 k = 0; k < items && !past && !view.bad; ++k) {
                ItemPlace place;
                const quint64 item = take(countSize);
                place.method = indexed ? (take(2) & 15) : 0;
                place.reference = take(2);
                place.base = take(baseSize);
                const quint64 extents = take(2);
                for (quint64 e = 0; e < extents && !past && !view.bad; ++e) {
                    take(indexSize);
                    const quint64 offset = take(offsetSize);
                    const quint64 length = take(lengthSize);
                    place.extents.append(qMakePair(offset, length));
                }
                layout->places.insert(item, place);
            }
            if (past) {
                return false;
            }
        }
        if (view.bad) {
            return false;
        }
    }
    for (const QVector<int>& indices : layout->associations) {
        for (const int index : indices) {
            if (index > layout->properties.size()) {
                // An association names a property past ipco.
                return false;
            }
        }
    }
    return !view.bad;
}

/** The type of the auxC property of an item (its URN up to its NUL); false when it has none (heif_type_of_auxiliary). */
bool auxiliaryTypeOf(const View& view, const HeifLayout& layout, quint64 item, QByteArray* type)
{
    for (const int index : layout.associations.value(item)) {
        if (index == 0) {
            continue;
        }
        const Box& property = layout.properties.at(index - 1);
        if (property.type == "auxC") {
            type->clear();
            for (qint64 k = property.start + property.header + 4; k < property.end; ++k) {
                const quint32 b = view.u8(k);
                if (b == 0) {
                    break;
                }
                type->append(static_cast<char>(b));
            }
            return true;
        }
    }
    return false;
}

/** The items of a picture that are its metadata: Exif, XMP and any other mime or uri item. */
bool isMetadataItem(const QByteArray& type)
{
    return type == "Exif" || type == "mime" || type == "uri ";
}

/** The auxiliary pictures that stay, by the type of their auxC: the transparency of the picture. */
bool isTransparency(const QByteArray& type)
{
    return type == "urn:mpeg:mpegB:cicp:systems:auxiliary:alpha" || type == "urn:mpeg:hevc:2015:auxid:1";
}

/**
 * The items of the picture shown (heif_kept, section 3.5.1): the primary item, every item an item of the set takes as
 * an input (dimg: the tiles of a grid, the inputs of an overlay or a tone map), and every auxiliary picture of an item
 * of the set (auxl) that is its transparency, until the set grows no more. False without a primary item that is a
 * picture.
 */
bool heifKept(const View& view, const HeifLayout& layout, QSet<quint64>* kept)
{
    if (!layout.hasPrimary || !layout.types.contains(layout.primary)
        || isMetadataItem(layout.types.value(layout.primary))) {
        return false;
    }
    kept->insert(layout.primary);
    for (bool grown = true; grown;) {
        grown = false;
        for (const ItemReference& reference : layout.references) {
            if (reference.box.type == "dimg" && kept->contains(reference.from)) {
                for (const quint64 to : reference.to) {
                    if (!kept->contains(to)) {
                        kept->insert(to);
                        grown = true;
                    }
                }
            } else if (reference.box.type == "auxl" && !kept->contains(reference.from)) {
                bool ofKept = false;
                for (const quint64 to : reference.to) {
                    ofKept = ofKept || kept->contains(to);
                }
                QByteArray type;
                if (ofKept && auxiliaryTypeOf(view, layout, reference.from, &type) && isTransparency(type)) {
                    kept->insert(reference.from);
                    grown = true;
                }
            }
        }
    }
    return !view.bad;
}

/**
 * The bytes of an item in the file (heif_ranges); false when they are not all in it: in another file, built from
 * another item (construction method 2), or of an extent of no length (to the end) or past its place.
 */
bool heifRanges(const HeifLayout& layout, quint64 item, qint64 fileSize, QVector<Range>* ranges)
{
    const ItemPlace place = layout.places.value(item);
    if (place.reference != 0 || place.method > 1 || (place.method == 1 && !layout.hasIdat)) {
        return false;
    }
    const quint64 low = place.method == 0 ? 0 : static_cast<quint64>(layout.idat.start + layout.idat.header);
    const quint64 high = place.method == 0 ? static_cast<quint64>(fileSize) : static_cast<quint64>(layout.idat.end);
    for (const QPair<quint64, quint64>& extent : place.extents) {
        if (place.base > high || extent.first > high || extent.second == 0) {
            return false;
        }
        const quint64 begin = low + place.base + extent.first;
        if (begin > high || extent.second > high - begin) {
            return false;
        }
        ranges->append({begin, begin + extent.second});
    }
    return true;
}

/** The three sets of section 3.5.1 (heif_parts): kept, metadata and dropped. */
bool heifSets(const View& view, const HeifLayout& layout, QSet<quint64>* kept, QSet<quint64>* metadata,
              QSet<quint64>* dropped)
{
    if (!heifKept(view, layout, kept)) {
        return false;
    }
    for (auto it = layout.types.constBegin(); it != layout.types.constEnd(); ++it) {
        if (isMetadataItem(it.value())) {
            metadata->insert(it.key());
        } else if (!kept->contains(it.key())) {
            dropped->insert(it.key());
        }
    }
    kept->subtract(*metadata);
    return true;
}

/** The byte at at as the patches made so far leave it, the last one that covers it counting; first, the byte before. */
quint32 byteAfter(const QVector<Patch>& patches, qint64 at, quint32 first)
{
    quint32 value = first;
    for (const Patch& patch : patches) {
        const qint64 count = patch.bytes.isEmpty() ? patch.zeros : patch.bytes.size();
        if (patch.at <= at && at - patch.at < count) {
            value = patch.bytes.isEmpty() ? 0 : static_cast<uchar>(patch.bytes.at(static_cast<int>(at - patch.at)));
        }
    }
    return value;
}

/**
 * A HEIF or AVIF picture cleaned in place (clean_heif, section 3.5.1), in this order: (1) the bytes of every metadata
 * item and every dropped item emptied where iloc places them: an Exif item takes emptyExifItem and zeros, any other
 * zeros; every item with a place must be in this file, and no byte emptied may be a byte of a kept item; (2) every
 * dropped item hidden (bit 0 of the flags of its infe); (3) every reference from a dropped item (iref) takes the type
 * free; (4) every entity group (grpl) that names a dropped item becomes free space; (5) the text of every description
 * property (udes) becomes zeros: every byte after its version and flags. The picture, its tiles, its transparency, its
 * turn (irot, imir), its colour (colr) and every other property stay.
 */
bool cleanHeif(const View& view, const Box& meta, qint64 fileSize, Walk* walk)
{
    HeifLayout layout;
    QSet<quint64> kept;
    QSet<quint64> metadata;
    QSet<quint64> dropped;
    if (!heifLayout(view, meta, &layout) || !heifSets(view, layout, &kept, &metadata, &dropped)) {
        return false;
    }
    QMap<quint64, QVector<Range>> places;
    for (auto it = layout.places.constBegin(); it != layout.places.constEnd(); ++it) {
        if (!heifRanges(layout, it.key(), fileSize, &places[it.key()])) {
            return false;
        }
    }
    QVector<Range> keptRanges;
    for (const quint64 item : kept) {
        keptRanges += places.value(item);
    }
    QList<quint64> emptied = (metadata + dropped).values();
    std::sort(emptied.begin(), emptied.end());
    for (const quint64 item : emptied) {
        if (!places.contains(item)) {
            // An item to empty with no place.
            return false;
        }
        const QVector<Range> ranges = places.value(item);
        quint64 total = 0;
        for (const Range& range : ranges) {
            for (const Range& other : keptRanges) {
                if (range.first < other.last && other.first < range.last) {
                    // A byte to empty is a byte of the picture.
                    return false;
                }
            }
            total += range.last - range.first;
        }
        const QByteArray head = layout.types.value(item) == "Exif"
                                        && total >= static_cast<quint64>(emptyExifItem().size())
                                    ? emptyExifItem()
                                    : QByteArray();
        quint64 written = 0;
        for (const Range& range : ranges) {
            quint64 at = range.first;
            while (written < static_cast<quint64>(head.size()) && at < range.last) {
                const quint64 part = std::min(range.last - at, static_cast<quint64>(head.size()) - written);
                walk->patches.append({static_cast<qint64>(at),
                                      head.mid(static_cast<int>(written), static_cast<int>(part)), 0});
                written += part;
                at += part;
            }
            if (at < range.last) {
                walk->patches.append({static_cast<qint64>(at), QByteArray(), static_cast<qint64>(range.last - at)});
                written += range.last - at;
            }
        }
    }
    QList<quint64> hidden = dropped.values();
    std::sort(hidden.begin(), hidden.end());
    for (const quint64 item : hidden) {
        const qint64 at = layout.infes.value(item) + 3;
        const quint32 flags = byteAfter(walk->patches, at, view.u8(at));
        walk->patches.append({at, QByteArray(1, static_cast<char>(flags | 1)), 0});
    }
    for (const ItemReference& reference : layout.references) {
        if (dropped.contains(reference.from)) {
            walk->patches.append({reference.box.start + 4, QByteArray("free"), 0});
        }
    }
    for (const auto& group : layout.groups) {
        for (const quint64 entity : group.second) {
            if (dropped.contains(entity)) {
                blank(group.first, walk);
                break;
            }
        }
    }
    for (const Box& property : layout.properties) {
        const qint64 body = property.start + property.header + 4;
        if (property.type == "udes" && property.end > body) {
            walk->patches.append({body, QByteArray(), property.end - body});
        }
    }
    return !view.bad;
}

/** The changes that clean an ISO base media file in place (strip_bmff); false when it cannot be cleaned. */
bool bmffPatches(const Reader& reader, QVector<Patch>* patches)
{
    QVector<Box> top;
    if (!topBoxes(reader, &top)) {
        return false;
    }
    Walk walk;
    bool fragmented = false;
    for (const Box& box : top) {
        const bool movie = box.type == "moov" || box.type == "moof";
        fragmented = fragmented || box.type == "moof";
        // mpvd: the video of a motion photo in a HEIF or an AVIF (Google's Motion Photo format), which goes as the
        // video after a JPEG's EOI goes (version 2).
        if (box.type == "udta" || box.type == "uuid" || box.type == "prft" || box.type == "mpvd") {
            blank(box, &walk);
            continue;
        }
        if (!movie && box.type != "meta") {
            continue;
        }
        QByteArray held;
        if (!reader.read(box.start, box.end - box.start, &held)) {
            return false;
        }
        const View view(held, box.start);
        if (movie) {
            if (!cleanMovieBox(view, box, &walk)) {
                return false;
            }
            continue;
        }
        QByteArray handler;
        if (!handlerOf(view, box, &handler)) {
            return false;
        }
        if (handler == "pict" && isFullMeta(view, box)) {
            if (!cleanHeif(view, box, reader.size(), &walk)) {
                return false;
            }
        } else {
            blank(box, &walk);
        }
        if (view.bad) {
            return false;
        }
    }
    if (!walk.dropped.isEmpty() && fragmented) {
        return false;
    }
    for (const Range& range : walk.dropped) {
        bool inside = false;
        for (const Box& box : top) {
            if (box.type == "mdat" && static_cast<quint64>(box.start + box.header) <= range.first
                && range.first <= range.last && range.last <= static_cast<quint64>(box.end)) {
                inside = true;
                break;
            }
        }
        if (!inside) {
            return false;
        }
        if (range.last > range.first) {
            walk.patches.append(
                {static_cast<qint64>(range.first), QByteArray(), static_cast<qint64>(range.last - range.first)});
        }
    }
    *patches = walk.patches;
    return true;
}

bool applyPatches(const QVector<Patch>& patches, QByteArray* data)
{
    for (const Patch& patch : patches) {
        const qint64 count = patch.bytes.isEmpty() ? patch.zeros : patch.bytes.size();
        if (patch.at < 0 || count < 0 || patch.at > data->size() || count > data->size() - patch.at) {
            return false;
        }
        char* const at = data->data() + patch.at;
        if (patch.bytes.isEmpty()) {
            std::memset(at, 0, static_cast<size_t>(count));
        } else {
            std::memcpy(at, patch.bytes.constData(), static_cast<size_t>(count));
        }
    }
    return true;
}

bool applyPatches(const QVector<Patch>& patches, QFile* file)
{
    static const QByteArray zeros(64 * 1024, '\0');
    const qint64 size = file->size();
    for (const Patch& patch : patches) {
        const qint64 count = patch.bytes.isEmpty() ? patch.zeros : patch.bytes.size();
        if (patch.at < 0 || count < 0 || patch.at > size || count > size - patch.at || !file->seek(patch.at)) {
            return false;
        }
        if (!patch.bytes.isEmpty()) {
            if (file->write(patch.bytes) != patch.bytes.size()) {
                return false;
            }
            continue;
        }
        for (qint64 left = count; left > 0;) {
            const qint64 part = std::min<qint64>(left, zeros.size());
            if (file->write(zeros.constData(), part) != part) {
                return false;
            }
            left -= part;
        }
    }
    return file->flush();
}

bool stripBmff(const QByteArray& data, QByteArray* out)
{
    QVector<Patch> patches;
    QByteArray made = data;
    if (!bmffPatches(Reader(data), &patches) || !applyPatches(patches, &made)) {
        return false;
    }
    *out = made;
    return true;
}

// ---- the copy a send takes (sections 4, 6 and 7) ------------------------------------------------------------------

/** What a file of kind bmff shows (holds): a picture, a video, or neither (sound alone). */
enum class Shows
{
    Nothing,
    Picture,
    Video,
};

/**
 * What a file of kind bmff shows (holds), by its structure: a picture when a top-level meta, a full box, has the handler
 * pict (a HEIF or an AVIF photo), else a video when a track of its movie has the handler vide; and the major brand of
 * its first ftyp at the top (major_brand), empty without one. False when its boxes cannot be walked.
 */
bool showsOf(const Reader& reader, Shows* shows, QByteArray* brand)
{
    QVector<Box> top;
    if (!topBoxes(reader, &top)) {
        return false;
    }
    *shows = Shows::Nothing;
    brand->clear();
    for (const Box& box : top) {
        if (box.type == "ftyp") {
            const qint64 at = box.start + box.header;
            if (!reader.read(at, std::min<qint64>(4, box.end - at), brand)) {
                return false;
            }
            break;
        }
    }
    for (const Box& box : top) {
        if (box.type != "meta") {
            continue;
        }
        QByteArray held;
        if (!reader.read(box.start, box.end - box.start, &held)) {
            return false;
        }
        const View view(held, box.start);
        if (!isFullMeta(view, box)) {
            continue;
        }
        QByteArray handler;
        if (!handlerOf(view, box, &handler)) {
            return false;
        }
        if (handler == "pict") {
            *shows = Shows::Picture;
            return true;
        }
    }
    for (const Box& box : top) {
        if (box.type != "moov") {
            continue;
        }
        QByteArray held;
        if (!reader.read(box.start, box.end - box.start, &held)) {
            return false;
        }
        const View view(held, box.start);
        QVector<Box> children;
        if (!boxesIn(view, box.start + box.header, box.end, &children)) {
            return false;
        }
        for (const Box& track : children) {
            if (track.type != "trak") {
                continue;
            }
            QByteArray handler;
            if (!handlerOf(view, track, &handler)) {
                return false;
            }
            if (handler == "vide") {
                *shows = Shows::Video;
                return true;
            }
        }
    }
    return true;
}

/**
 * The stem and the extension of a media item by its bytes (media_name, section 7): photo_ with jpg, png, gif or webp; a
 * file of kind bmff that shows a picture photo_ with avif (major brand avif or avis) or heic; one that shows a video
 * video_ with mov (major brand qt or no ftyp), 3gp (a major brand starting 3g) or mp4. False for sound alone, a kind of
 * section 6 and a file whose boxes cannot be walked.
 */
bool stemOf(const Reader& reader, const QByteArray& head, QString* stem, QString* extension)
{
    switch (kindOf(head)) {
    case Kind::Jpeg:
        *stem = QStringLiteral("photo");
        *extension = QStringLiteral("jpg");
        return true;
    case Kind::Png:
        *stem = QStringLiteral("photo");
        *extension = QStringLiteral("png");
        return true;
    case Kind::Gif:
        *stem = QStringLiteral("photo");
        *extension = QStringLiteral("gif");
        return true;
    case Kind::Webp:
        *stem = QStringLiteral("photo");
        *extension = QStringLiteral("webp");
        return true;
    case Kind::Bmff:
        break;
    case Kind::Other:
        return false;
    }
    Shows shows = Shows::Nothing;
    QByteArray brand;
    if (!showsOf(reader, &shows, &brand)) {
        return false;
    }
    if (shows == Shows::Picture) {
        *stem = QStringLiteral("photo");
        *extension = brand == "avif" || brand == "avis" ? QStringLiteral("avif") : QStringLiteral("heic");
        return true;
    }
    if (shows == Shows::Video) {
        *stem = QStringLiteral("video");
        *extension = brand.isEmpty() || brand == "qt  "
                         ? QStringLiteral("mov")
                         : (brand.startsWith("3g") ? QStringLiteral("3gp") : QStringLiteral("mp4"));
        return true;
    }
    return false;
}

QString randomHex()
{
    return QStringLiteral("%1").arg(QRandomGenerator::system()->generate(), 8, 16, QLatin1Char('0'));
}

/** A path in folder that names no file yet, of a media name of stem and extension (section 7). */
QString freePath(const QString& folder, const QString& stem, const QString& extension)
{
    const QDir dir(folder);
    for (int k = 0; k < nameTries; ++k) {
        const QString path = dir.filePath(mediaName(stem, extension));
        if (!QFileInfo::exists(path)) {
            return path;
        }
    }
    return QString();
}

/** bytes written into a new file of folder under their media name; its path, empty when it could not be written. */
QString writeNew(const QString& folder, const QByteArray& bytes)
{
    QString stem;
    QString extension;
    if (!stemOf(Reader(bytes), bytes.left(static_cast<int>(headBytes)), &stem, &extension)) {
        return QString();
    }
    const QString path = freePath(folder, stem, extension);
    if (path.isEmpty()) {
        return QString();
    }
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size() || !file.commit()) {
        return QString();
    }
    return path;
}

/**
 * The picture at source encoded anew from its pixels, upright, as a JPEG (a PNG when it has transparency), and
 * cleaned (sections 4 and 6): what an encoder writes of the text of a picture goes with the rest.
 */
QString reencoded(const QString& source, const QString& folder)
{
    QImageReader reader(source);
    // Its kind by its bytes, never by its name (section 2).
    reader.setDecideFormatFromContent(true);
    reader.setAutoTransform(true);
    const QSize dims = reader.size();
    if (dims.isValid()
        && (static_cast<qint64>(dims.width()) * dims.height() > mostPixels || dims.width() > mostSide
            || dims.height() > mostSide)) {
        return QString();
    }
    const QImage image = reader.read();
    if (image.isNull()) {
        return QString();
    }
    const bool transparent = image.hasAlphaChannel();
    QByteArray encoded;
    QBuffer buffer(&encoded);
    if (!buffer.open(QIODevice::WriteOnly)) {
        return QString();
    }
    QImageWriter writer(&buffer, transparent ? QByteArrayLiteral("png") : QByteArrayLiteral("jpeg"));
    if (!transparent) {
        writer.setQuality(reencodedQuality);
    }
    if (!writer.write(image)) {
        return QString();
    }
    buffer.close();
    QByteArray cleaned;
    if (!strip(encoded, &cleaned)) {
        return QString();
    }
    return writeNew(folder, cleaned);
}

/**
 * source copied into folder and cleaned in place by patches, then named by the bytes of the copy (section 7); empty
 * when it failed or the copy is no media.
 */
QString copiedAndPatched(const QString& source, const QString& folder, const QVector<Patch>& patches)
{
    const QString part = QDir(folder).filePath(QStringLiteral(".part-") + randomHex());
    if (QFileInfo::exists(part)) {
        return QString();
    }
    if (!QFile::copy(source, part)) {
        QFile::remove(part);
        return QString();
    }
    QFile copy(part);
    // A copy keeps the permissions of its source, which may not let it be written.
    copy.setPermissions(copy.permissions() | QFileDevice::WriteOwner | QFileDevice::ReadOwner);
    bool made = copy.open(QIODevice::ReadWrite) && applyPatches(patches, &copy);
    QString stem;
    QString extension;
    made = made && copy.seek(0) && stemOf(Reader(copy), copy.peek(headBytes), &stem, &extension);
    copy.close();
    const QString path = made ? freePath(folder, stem, extension) : QString();
    if (path.isEmpty() || !QFile::rename(part, path)) {
        QFile::remove(part);
        return QString();
    }
    return path;
}

} // namespace

Kind kindOf(const QByteArray& head)
{
    if (holdsAt(head, 0, "\xFF\xD8\xFF", 3)) {
        return Kind::Jpeg;
    }
    if (holdsAt(head, 0, pngSignature, pngSignatureLength)) {
        return Kind::Png;
    }
    if (holdsAt(head, 0, "GIF87a", 6) || holdsAt(head, 0, "GIF89a", 6)) {
        return Kind::Gif;
    }
    if (holdsAt(head, 0, "RIFF", 4) && holdsAt(head, 8, "WEBP", 4)) {
        return Kind::Webp;
    }
    if (head.size() >= 8) {
        for (const char* first : {"ftyp", "moov", "mdat", "wide", "free", "skip"}) {
            if (holdsAt(head, 4, first, 4)) {
                return Kind::Bmff;
            }
        }
    }
    return Kind::Other;
}

QString kindName(Kind kind)
{
    switch (kind) {
    case Kind::Jpeg:
        return QStringLiteral("jpeg");
    case Kind::Png:
        return QStringLiteral("png");
    case Kind::Gif:
        return QStringLiteral("gif");
    case Kind::Webp:
        return QStringLiteral("webp");
    case Kind::Bmff:
        return QStringLiteral("bmff");
    case Kind::Other:
        break;
    }
    return QStringLiteral("other");
}

int tiffOrientation(const QByteArray& tiff)
{
    const qint64 n = tiff.size();
    if (n < 8) {
        return 1;
    }
    bool little = false;
    if (holdsAt(tiff, 0, "II", 2)) {
        little = true;
    } else if (!holdsAt(tiff, 0, "MM", 2)) {
        return 1;
    }
    const uchar* const d = bytesOf(tiff);
    if (read16(d + 2, little) != 42) {
        return 1;
    }
    const qint64 ifd = read32(d + 4, little);
    if (ifd < 8 || ifd + 2 > n) {
        return 1;
    }
    const qint64 count = read16(d + ifd, little);
    for (qint64 k = 0; k < count; ++k) {
        const qint64 entry = ifd + 2 + 12 * k;
        if (entry + 12 > n) {
            return 1;
        }
        if (read16(d + entry, little) == tagOrientation) {
            if (read16(d + entry + 2, little) != 3 || read32(d + entry + 4, little) != 1) {
                return 1;
            }
            const int value = static_cast<int>(read16(d + entry + 8, little));
            return value >= 1 && value <= 8 ? value : 1;
        }
    }
    return 1;
}

QByteArray orientationTiff(int orientation)
{
    QByteArray out("MM\x00\x2a", 4);
    put32(&out, 8);
    put16(&out, 1);
    put16(&out, tagOrientation);
    put16(&out, 3);
    put32(&out, 1);
    put16(&out, static_cast<quint32>(orientation));
    put16(&out, 0);
    put32(&out, 0);
    return out;
}

int orientationOf(const QByteArray& data)
{
    const Kind kind = kindOf(data);
    if (kind == Kind::Jpeg) {
        QVector<Segment> segments;
        if (!jpegFrame(data, &segments)) {
            return 1;
        }
        for (const Segment& segment : segments) {
            if (isExif(data, segment)) {
                const qint64 at = segment.start + 4 + exifIdLength;
                return tiffOrientation(data.mid(static_cast<int>(at), static_cast<int>(segment.end - at)));
            }
        }
        return 1;
    }
    if (kind == Kind::Png) {
        QVector<Chunk> chunks;
        if (!pngChunks(data, &chunks)) {
            return 1;
        }
        for (const Chunk& chunk : chunks) {
            if (chunk.type == "eXIf") {
                return tiffOrientation(
                    data.mid(static_cast<int>(chunk.start + 8), static_cast<int>(chunk.end - chunk.start - 12)));
            }
        }
    }
    return 1;
}

bool strip(const QByteArray& data, QByteArray* out)
{
    switch (kindOf(data)) {
    case Kind::Jpeg:
        return stripJpeg(data, out);
    case Kind::Png:
        return stripPng(data, out);
    case Kind::Gif:
        return stripGif(data, out);
    case Kind::Webp:
        return stripWebp(data, out);
    case Kind::Bmff:
        return stripBmff(data, out);
    case Kind::Other:
        break;
    }
    return false;
}

bool isClean(const QByteArray& data)
{
    QByteArray cleaned;
    return strip(data, &cleaned) && cleaned == data;
}

bool heifParts(const QByteArray& data, HeifParts* parts)
{
    const Reader reader(data);
    QVector<Box> top;
    if (!topBoxes(reader, &top)) {
        return false;
    }
    for (const Box& box : top) {
        if (box.type != "meta") {
            continue;
        }
        const View view(data, 0);
        HeifLayout layout;
        QSet<quint64> kept;
        QSet<quint64> metadata;
        QSet<quint64> dropped;
        if (!heifLayout(view, box, &layout) || !heifSets(view, layout, &kept, &metadata, &dropped)) {
            return false;
        }
        const auto sorted = [](const QSet<quint64>& items) {
            QList<quint64> out = items.values();
            std::sort(out.begin(), out.end());
            return out;
        };
        parts->kept = sorted(kept);
        parts->metadata = sorted(metadata);
        parts->dropped = sorted(dropped);
        parts->hidden.clear();
        for (auto it = layout.infes.constBegin(); it != layout.infes.constEnd(); ++it) {
            if (view.u8(it.value() + 3) & 1) {
                parts->hidden.append(it.key());
            }
        }
        parts->references.clear();
        for (const ItemReference& reference : layout.references) {
            QStringList to;
            for (const quint64 item : reference.to) {
                to.append(QString::number(item));
            }
            parts->references.append(QString::fromLatin1(reference.box.type) + QLatin1Char(' ')
                                      + QString::number(reference.from) + QLatin1Char('>')
                                      + to.join(QLatin1Char(',')));
        }
        return !view.bad;
    }
    return false;
}

bool cleanFile(const QString& path)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly) || file.isSequential()) {
        return false;
    }
    const QByteArray head = file.peek(headBytes);
    const Kind kind = kindOf(head);
    if (kind == Kind::Other) {
        return false;
    }
    if (kind == Kind::Bmff) {
        QVector<Patch> patches;
        if (!bmffPatches(Reader(file), &patches)) {
            return false;
        }
        file.close();
        QFile writable(path);
        return writable.open(QIODevice::ReadWrite) && applyPatches(patches, &writable);
    }
    if (file.size() > mostInMemory) {
        return false;
    }
    const QByteArray data = file.readAll();
    file.close();
    QByteArray cleaned;
    if (!strip(data, &cleaned)) {
        return false;
    }
    if (cleaned == data) {
        return true;
    }
    QSaveFile out(path);
    return out.open(QIODevice::WriteOnly) && out.write(cleaned) == cleaned.size() && out.commit();
}

QString sentFolder(const QString& mediaRoot)
{
    return mediaRoot + QStringLiteral("sent");
}

bool isAppCopy(const QString& path, const QString& mediaRoot)
{
    if (path.isEmpty() || mediaRoot.isEmpty()) {
        return false;
    }
    const QString folder = QFileInfo(QDir::cleanPath(path)).absolutePath();
    return folder == QDir::cleanPath(sentFolder(mediaRoot))
           || folder == QDir::cleanPath(mediaRoot + QStringLiteral("images"));
}

QString mediaName(const QString& stem, const QString& extension)
{
    return stem + QLatin1Char('_') + randomHex() + QLatin1Char('.') + extension;
}

bool mediaStem(const QByteArray& data, QString* stem, QString* extension)
{
    return stemOf(Reader(data), data.left(static_cast<int>(headBytes)), stem, extension);
}

QString writeCleaned(const QString& folder, const QByteArray& bytes)
{
    QByteArray cleaned;
    if (!strip(bytes, &cleaned) || !QDir().mkpath(folder)) {
        return QString();
    }
    return writeNew(folder, cleaned);
}

Prepared prepare(const QString& source, const QString& folder)
{
    Prepared refused;
    Prepared untouched;
    untouched.outcome = Prepared::Outcome::Untouched;
    untouched.path = source;
    QFile file(source);
    // What cannot be read, an empty file and one over the cap of a file go no further than the checks of the send,
    // which say why, as for any file: nothing is copied for them.
    if (!file.open(QIODevice::ReadOnly) || file.isSequential() || file.size() <= 0
        || static_cast<quint64>(file.size()) > KHANDAQ_MAX_FILE_TRANSFER_BYTES) {
        return untouched;
    }
    if (!QDir().mkpath(folder)) {
        return refused;
    }
    const QByteArray head = file.peek(headBytes);
    const Kind kind = kindOf(head);
    Prepared made;
    made.outcome = Prepared::Outcome::Cleaned;
    if (kind == Kind::Bmff) {
        QVector<Patch> patches;
        Shows shows = Shows::Nothing;
        QByteArray brand;
        const bool walked = showsOf(Reader(file), &shows, &brand);
        if (walked && shows == Shows::Nothing) {
            // Sound alone (a voice note, a song) is no photo or video: it is not media and goes as it is (section 7).
            return untouched;
        }
        if (walked && bmffPatches(Reader(file), &patches)) {
            file.close();
            made.path = copiedAndPatched(source, folder, patches);
            return made.path.isEmpty() ? refused : made;
        }
        file.close();
        // A video that cannot be cleaned in place would be written again by the system's muxer, which the desktop
        // does not link (section 6): it is not sent as media. A picture the system decodes is encoded anew.
        made.path = reencoded(source, folder);
        return made.path.isEmpty() ? refused : made;
    }
    if (kind != Kind::Other && file.size() <= mostInMemory) {
        const QByteArray data = file.readAll();
        QByteArray cleaned;
        if (data.size() == file.size() && strip(data, &cleaned)) {
            file.close();
            made.path = writeNew(folder, cleaned);
            return made.path.isEmpty() ? refused : made;
        }
    }
    file.close();
    // A picture of another kind the system decodes is encoded anew. A video of kind other (WebM, Matroska, AVI) is no
    // media (section 6, version 2): no client cleans one in place or writes it again without a new library; it does
    // not decode as a picture, so it is refused and the send offers it as a file, which goes byte for byte.
    made.path = reencoded(source, folder);
    return made.path.isEmpty() ? refused : made;
}

bool isMediaName(const QString& fileName)
{
    return Album::isMedia(fileName);
}

QStringList forwardMedia(const QVector<ForwardItem>& items)
{
    QStringList media;
    const auto add = [&media](const QString& path) {
        if (!path.isEmpty() && !media.contains(path)) {
            media.append(path);
        }
    };
    for (const ForwardItem& item : items) {
        if (!item.albumPaths.isEmpty()) {
            for (const QString& path : item.albumPaths) {
                add(path);
            }
        } else if (!item.filePath.isEmpty() && isMediaName(QFileInfo(item.filePath).fileName())) {
            add(item.filePath);
        }
    }
    return media;
}

QVector<ForwardItem> forwardPrepared(const QVector<ForwardItem>& items,
                                     const QHash<QString, QString>& prepared, QStringList* refused)
{
    QVector<ForwardItem> going;
    for (ForwardItem item : items) {
        if (!item.albumPaths.isEmpty()) {
            QStringList paths;
            for (const QString& path : item.albumPaths) {
                if (prepared.contains(path)) {
                    paths.append(prepared.value(path));
                } else if (!refused->contains(path)) {
                    refused->append(path);
                }
            }
            if (paths.isEmpty()) {
                continue;
            }
            item.albumPaths = paths;
        } else if (!item.filePath.isEmpty() && isMediaName(QFileInfo(item.filePath).fileName())) {
            if (!prepared.contains(item.filePath)) {
                if (!refused->contains(item.filePath)) {
                    refused->append(item.filePath);
                }
                continue;
            }
            const QString copy = prepared.value(item.filePath);
            // KHANDAQ (15.12.2026): a copy cleaned for the forward goes under the name it was
            // written under; a file that goes as it is keeps the name it came with.
            if (copy != item.filePath) {
                item.fileName.clear();
            }
            item.filePath = copy;
        }
        going.append(item);
    }
    return going;
}

} // namespace MediaClean
} // namespace Air
