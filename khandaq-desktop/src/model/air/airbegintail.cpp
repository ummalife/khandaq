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

#include "airbegintail.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airvideoframe.h"

#include <QBuffer>
#include <QHash>
#include <QImageReader>
#include <QMutex>
#include <QMutexLocker>
#include <QtEndian>

#include <algorithm>
#include <deque>

namespace Air {
namespace BeginTail {

namespace {
const QByteArray fileMagic = QByteArrayLiteral("\x66\x77\x88\x11\x34\x35");
const QByteArray tailMagic = QByteArrayLiteral("KQM");
const QByteArray circleMagic = QByteArrayLiteral("KQV\x01");
constexpr quint8 tailVersion = 0x01;
constexpr quint8 kindPhoto = 0x01;
constexpr quint8 kindVideo = 0x02;
constexpr int nameField = 255;
/** The qualities a poster is tried at, best first. */
constexpr int qualities[] = {80, 70, 60, 50, 40, 30};

quint16 readU16(const QByteArray& data, int at)
{
    return qFromBigEndian<quint16>(reinterpret_cast<const uchar*>(data.constData() + at));
}

quint32 readU32(const QByteArray& data, int at)
{
    return qFromBigEndian<quint32>(reinterpret_cast<const uchar*>(data.constData() + at));
}

/**
 * The length in ms and the side of a circle's file id (docs/VIDEO-MESSAGES.md section 3); invalid
 * otherwise.
 */
bool circleTag(const QByteArray& fileId, qint64* lengthMs, int* side)
{
    if (fileId.size() != 32 || !fileId.startsWith(circleMagic)) {
        return false;
    }
    const quint32 length = readU32(fileId, 4);
    const quint16 sideRead = readU16(fileId, 8);
    if (length < 1000 || length > 60000 || sideRead < 1 || sideRead > 2160) {
        return false;
    }
    *lengthMs = length;
    *side = sideRead;
    return true;
}

struct Store
{
    QMutex lock;
    QHash<QByteArray, Tail> theirs;
    /** Who began each of theirs (Kept::keep). */
    QHash<QByteArray, QByteArray> from;
    QHash<QByteArray, QByteArray> ours;
    std::deque<QByteArray> order;

    void trim()
    {
        while (static_cast<int>(order.size()) > Kept::limit) {
            theirs.remove(order.front());
            from.remove(order.front());
            ours.remove(order.front());
            order.pop_front();
        }
    }

    void noted(const QByteArray& fileId)
    {
        const auto at = std::find(order.begin(), order.end(), fileId);
        if (at != order.end()) {
            order.erase(at);
        }
        order.push_back(fileId);
        trim();
    }
};

Store& store()
{
    static Store kept;
    return kept;
}
} // namespace

QByteArray write(LargeFiles::TheirKind kind, const QSize& shape, qint64 durationMs,
                 const QByteArray& poster)
{
    if (kind == LargeFiles::TheirKind::File || poster.size() > posterMaxBytes || durationMs < 0
        || durationMs > 0xFFFFFFFFLL || (kind == LargeFiles::TheirKind::Photo && durationMs != 0)) {
        return QByteArray();
    }
    const int width = shape.isValid() ? shape.width() : 0;
    const int height = shape.isValid() ? shape.height() : 0;
    if ((width == 0) != (height == 0) || width < 0 || height < 0 || width > 0xFFFF
        || height > 0xFFFF) {
        return QByteArray();
    }
    QByteArray out(header, '\0');
    out.replace(0, 3, tailMagic);
    out[3] = static_cast<char>(tailVersion);
    out[4] = static_cast<char>(kind == LargeFiles::TheirKind::Photo ? kindPhoto : kindVideo);
    uchar* const p = reinterpret_cast<uchar*>(out.data());
    qToBigEndian(static_cast<quint16>(width), p + 5);
    qToBigEndian(static_cast<quint16>(height), p + 7);
    qToBigEndian(static_cast<quint32>(durationMs), p + 9);
    qToBigEndian(static_cast<quint16>(poster.size()), p + 13);
    return out + poster;
}

Tail read(const QByteArray& begin)
{
    Tail tail;
    if (begin.size() <= beginV1Length || !begin.startsWith(fileMagic)
        || static_cast<quint8>(begin.at(6)) != 0x01 || static_cast<quint8>(begin.at(7)) != 0x12) {
        return tail;
    }
    const QByteArray bytes = begin.mid(beginV1Length);
    if (bytes.size() < header || !bytes.startsWith(tailMagic)
        || static_cast<quint8>(bytes.at(3)) != tailVersion) {
        return tail;
    }
    const quint8 kind = static_cast<quint8>(bytes.at(4));
    if (kind != kindPhoto && kind != kindVideo) {
        return tail;
    }
    const int width = readU16(bytes, 5);
    const int height = readU16(bytes, 7);
    const quint32 durationMs = readU32(bytes, 9);
    const int posterLength = readU16(bytes, 13);
    if ((width == 0) != (height == 0) || (kind == kindPhoto && durationMs != 0)) {
        return tail;
    }
    if (posterLength > posterMaxBytes || header + posterLength > bytes.size()) {
        return tail;
    }
    tail.valid = true;
    tail.kind = kind == kindPhoto ? LargeFiles::TheirKind::Photo : LargeFiles::TheirKind::Video;
    tail.shape = width > 0 ? QSize(width, height) : QSize();
    tail.durationMs = durationMs;
    const QByteArray poster = bytes.mid(header, posterLength);
    if (!poster.isEmpty() && posterDrawn(poster)) {
        tail.poster = poster;
    }
    return tail;
}

Tail of(const QByteArray& begin)
{
    const Tail tail = read(begin);
    if (!tail.valid) {
        return tail;
    }
    const QByteArray nameBytes = begin.mid(44, nameField);
    const int end = nameBytes.indexOf('\0');
    const QString name = QString::fromUtf8(end < 0 ? nameBytes : nameBytes.left(end));
    if (tail.kind != LargeFiles::kindBeforeBytes(name)) {
        return Tail();
    }
    qint64 lengthMs = 0;
    int side = 0;
    if (name.endsWith(QLatin1String(".mp4"), Qt::CaseInsensitive)
        && circleTag(begin.mid(8, 32), &lengthMs, &side)
        && (tail.durationMs != lengthMs || tail.shape != QSize(side, side))) {
        return Tail();
    }
    return tail;
}

QSize jpegSides(const QByteArray& data)
{
    int i = 2;
    while (i + 9 <= data.size()) {
        if (static_cast<quint8>(data.at(i)) != 0xFF) {
            return QSize();
        }
        const quint8 marker = static_cast<quint8>(data.at(i + 1));
        const int length = readU16(data, i + 2);
        if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2) {
            return QSize(readU16(data, i + 7), readU16(data, i + 5));
        }
        if (marker == 0xDA) {
            return QSize();
        }
        i += 2 + length;
    }
    return QSize();
}

bool posterDrawn(const QByteArray& data)
{
    const QStringList markers = Photo::jpegMarkers(data);
    if (markers.isEmpty() || markers.last() != QLatin1String("EOI") || !Photo::jpegIsClean(data)) {
        return false;
    }
    const QSize sides = jpegSides(data);
    return sides.width() >= 1 && sides.height() >= 1 && sides.width() <= posterMaxSide
           && sides.height() <= posterMaxSide;
}

QByteArray posterOf(const QImage& picture)
{
    if (picture.isNull()) {
        return QByteArray();
    }
    const QImage small = std::max(picture.width(), picture.height()) > posterMaxSide
                             ? picture.scaled(posterMaxSide, posterMaxSide, Qt::KeepAspectRatio,
                                              Qt::SmoothTransformation)
                             : picture;
    for (const int quality : qualities) {
        const QByteArray bytes = Photo::jpeg(small, quality);
        if (!bytes.isEmpty() && bytes.size() <= posterMaxBytes && posterDrawn(bytes)) {
            return bytes;
        }
    }
    return QByteArray();
}

QImage posterPicture(const QByteArray& poster)
{
    if (!posterDrawn(poster)) {
        return QImage();
    }
    QByteArray bytes = poster;
    QBuffer buffer(&bytes);
    if (!buffer.open(QIODevice::ReadOnly)) {
        return QImage();
    }
    QImageReader reader(&buffer, QByteArrayLiteral("jpg"));
    const QSize size = reader.size();
    if (!size.isValid() || size.width() > posterMaxSide || size.height() > posterMaxSide) {
        return QImage();
    }
    reader.setAutoTransform(false);
    return reader.read();
}

QByteArray ofFile(const QString& path, const QString& name)
{
    const LargeFiles::TheirKind kind = LargeFiles::kindBeforeBytes(name);
    if (kind == LargeFiles::TheirKind::Photo) {
        QImageReader reader(path);
        reader.setAutoTransform(true);
        QSize shape = reader.size();
        if (!shape.isValid()) {
            return QByteArray();
        }
        if (reader.transformation().testFlag(QImageIOHandler::TransformationRotate90)) {
            shape.transpose();
        }
        const QImage picture = Photo::decode(path, posterMaxSide);
        return write(kind, shape, 0, posterOf(picture));
    }
    if (kind == LargeFiles::TheirKind::Video) {
        const QSize most(posterMaxSide, posterMaxSide);
        const AirVideoFrame::Picture first = AirVideoFrame::canRead()
                                                 ? AirVideoFrame::firstPicture(path, most)
                                                 : AirVideoFrame::Picture();
        const qint64 lengthMs = std::max<qint64>(0, videoLengthMs(path));
        const QSize shape = first.shape.isValid() ? first.shape : QSize();
        return write(kind, shape, lengthMs, posterOf(first.image));
    }
    return QByteArray();
}

namespace Kept {
void keep(const QByteArray& fileId, const Tail& tail, const QByteArray& from)
{
    if (fileId.size() != 32) {
        return;
    }
    Store& kept = store();
    QMutexLocker locker(&kept.lock);
    const auto began = kept.from.constFind(fileId);
    if (began != kept.from.constEnd() && began.value() != from) {
        return;
    }
    kept.from.insert(fileId, from);
    if (tail.valid) {
        kept.theirs.insert(fileId, tail);
    }
    kept.noted(fileId);
}

Tail of(const QByteArray& fileId)
{
    Store& kept = store();
    QMutexLocker locker(&kept.lock);
    return kept.theirs.value(fileId);
}

void keepOurs(const QByteArray& fileId, const QByteArray& tailBytes)
{
    if (fileId.size() != 32 || tailBytes.isEmpty()) {
        return;
    }
    Store& kept = store();
    QMutexLocker locker(&kept.lock);
    kept.ours.insert(fileId, tailBytes);
    kept.noted(fileId);
}

QByteArray ours(const QByteArray& fileId)
{
    Store& kept = store();
    QMutexLocker locker(&kept.lock);
    return kept.ours.value(fileId);
}

void clear()
{
    Store& kept = store();
    QMutexLocker locker(&kept.lock);
    kept.theirs.clear();
    kept.from.clear();
    kept.ours.clear();
    kept.order.clear();
}
} // namespace Kept

} // namespace BeginTail
} // namespace Air
