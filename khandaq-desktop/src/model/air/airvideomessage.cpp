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

#include "airvideomessage.h"

#include <QtGlobal>

namespace Air {
namespace VideoMessage {

namespace {
constexpr int versionAt = 3;
constexpr int durationAt = 4;
constexpr int sideAt = 8;

quint8 byteAt(const QByteArray& bytes, int at)
{
    return static_cast<quint8>(bytes.at(at));
}

/** count bytes at at, big-endian. */
qint64 bigEndian(const QByteArray& bytes, int at, int count)
{
    qint64 value = 0;
    for (int i = 0; i < count; ++i) {
        value = (value << 8) | byteAt(bytes, at + i);
    }
    return value;
}

void putBigEndian(QByteArray* bytes, int at, int count, qint64 value)
{
    for (int i = count - 1; i >= 0; --i) {
        (*bytes)[at + i] = static_cast<char>(value & 0xFF);
        value >>= 8;
    }
}

bool lengthAllowed(qint64 durationMs)
{
    return durationMs >= minMs && durationMs <= maxMs;
}

bool sideAllowed(qint64 side)
{
    return side >= tagSideMin && side <= tagSideMax;
}
} // namespace

QByteArray writeTag(qint64 durationMs, int side, const QByteArray& random20)
{
    if (!lengthAllowed(durationMs) || !sideAllowed(side) || random20.size() != randomBytes) {
        return QByteArray();
    }
    QByteArray tag(tagBytes, '\0');
    for (int i = 0; i < versionAt; ++i) {
        tag[i] = magic[i];
    }
    tag[versionAt] = static_cast<char>(version);
    putBigEndian(&tag, durationAt, 4, durationMs);
    putBigEndian(&tag, sideAt, 2, side);
    // Bytes 10 (flags) and 11 stay 0 when written.
    tag.replace(randomAt, randomBytes, random20);
    return tag;
}

Tag readTag(const QByteArray& id)
{
    Tag tag;
    if (id.size() != tagBytes) {
        return tag;
    }
    for (int i = 0; i < versionAt; ++i) {
        if (id.at(i) != magic[i]) {
            return tag;
        }
    }
    if (byteAt(id, versionAt) != version) {
        return tag;
    }
    const qint64 duration = bigEndian(id, durationAt, 4);
    const qint64 side = bigEndian(id, sideAt, 2);
    if (!lengthAllowed(duration) || !sideAllowed(side)) {
        return tag;
    }
    tag.circle = true;
    tag.durationMs = duration;
    tag.side = static_cast<int>(side);
    return tag;
}

FileKind kindOfName(const QString& name)
{
    return fileKindOf(name);
}

bool Kind::isCircle() const
{
    return kind == FileKind::Circle;
}

Kind kindOf(const QString& name, qint64 size, const QByteArray& id)
{
    Kind result;
    result.kind = kindOfName(name);
    const Tag tag = readTag(id);
    const int dot = name.lastIndexOf(QLatin1Char('.'));
    const bool mp4 = result.kind == FileKind::Video
                     && name.mid(dot + 1).compare(QLatin1String("mp4"), Qt::CaseInsensitive) == 0;
    if (tag.circle && mp4 && size > 0 && size <= capBytes) {
        result.kind = FileKind::Circle;
        result.durationMs = tag.durationMs;
    }
    return result;
}

QString fileName(const QByteArray& random4)
{
    if (random4.size() != 4) {
        return QString();
    }
    return QStringLiteral("circle_%1.mp4").arg(QString::fromLatin1(random4.toHex()));
}

AfterRecording afterRecording(qint64 elapsedMs, bool locked)
{
    if (elapsedMs < minMs) {
        return AfterRecording::Drop;
    }
    return locked ? AfterRecording::Preview : AfterRecording::Send;
}

bool stopsAt(qint64 elapsedMs)
{
    return elapsedMs >= maxMs;
}

qint64 budgetBytes(qint64 durationMs, int videoKbps_, int audioKbps_)
{
    const qint64 bits = static_cast<qint64>(videoKbps_ + audioKbps_) * 1000 * durationMs;
    // Rounded up: bits / 8000 bytes a millisecond's worth.
    return (bits + 7999) / 8000;
}

QString lengthText(qint64 durationMs)
{
    const qint64 seconds = qMax<qint64>(1, durationMs / 1000);
    return QStringLiteral("%1:%2").arg(seconds / 60).arg(seconds % 60, 2, 10, QLatin1Char('0'));
}

int autoplayChoice(const QVector<double>& shownShares, const AutoplayConditions& conditions)
{
    if (conditions.reducedMotion || conditions.powerSaver || !conditions.windowActive) {
        return -1;
    }
    // The one nearest the end of the log first.
    for (int i = shownShares.size() - 1; i >= 0; --i) {
        if (shownShares.at(i) >= autoplayShownShare) {
            return i;
        }
    }
    return -1;
}

} // namespace VideoMessage
} // namespace Air
