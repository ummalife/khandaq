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

#include "airwrittentime.h"

#include <algorithm>
#include <cstring>
#include <limits>

namespace {
constexpr char version = 2;
constexpr unsigned char ngcMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr int headLength = static_cast<int>(sizeof(ngcMagic)) + 2;
constexpr int idLength = 4;

void putBig(QByteArray& out, quint64 value, int bytes)
{
    for (int shift = (bytes - 1) * 8; shift >= 0; shift -= 8) {
        out.append(static_cast<char>((value >> shift) & 0xFF));
    }
}

quint64 getBig(const QByteArray& data, int at, int bytes)
{
    quint64 value = 0;
    for (int i = 0; i < bytes; ++i) {
        value = (value << 8) | static_cast<quint8>(data.at(at + i));
    }
    return value;
}

bool isZero(const QByteArray& data, int at, int count)
{
    for (int i = at; i < at + count; ++i) {
        if (data.at(i) != 0) {
            return false;
        }
    }
    return true;
}
} // namespace

namespace Air {
namespace WrittenTime {

QByteArray packet(quint32 messageId, qint64 writtenMs)
{
    QByteArray made;
    made.reserve(length);
    made.append(reinterpret_cast<const char*>(ngcMagic), sizeof(ngcMagic));
    made.append(version);
    made.append(static_cast<char>(packetId));
    putBig(made, messageId, idLength);
    made.append(QByteArray(anchorLength - idLength, '\0'));
    putBig(made, static_cast<quint64>(writtenMs), 8);
    return made;
}

bool isWritten(const char* data, size_t size)
{
    return data != nullptr && size >= static_cast<size_t>(headLength)
           && std::memcmp(data, ngcMagic, sizeof(ngcMagic)) == 0 && data[6] == version
           && static_cast<quint8>(data[7]) == packetId;
}

bool read(const QByteArray& data, Written* read)
{
    if (data.size() != length || !isWritten(data.constData(), static_cast<size_t>(data.size()))) {
        return false;
    }
    const int anchorAt = headLength;
    // A text's anchor: its id, then 28 zero bytes; never all zeros.
    if (isZero(data, anchorAt, anchorLength)
        || !isZero(data, anchorAt + idLength, anchorLength - idLength)) {
        return false;
    }
    const quint64 written = getBig(data, anchorAt + anchorLength, 8);
    // 0 says nothing; a time past the range of qint64 is no time of this world.
    if (written == 0 || written > static_cast<quint64>(std::numeric_limits<qint64>::max())) {
        return false;
    }
    if (read) {
        read->wireId = data.mid(anchorAt, idLength);
        read->writtenMs = static_cast<qint64>(written);
    }
    return true;
}

bool goes(qint64 writtenMs, qint64 wentMs)
{
    return writtenMs > 0 && wentMs - writtenMs > waitMs;
}

bool takes(const Text& text, const QString& fromKey, const Written& written)
{
    return !fromKey.isEmpty() && fromKey.compare(text.authorKey, Qt::CaseInsensitive) == 0
           && written.wireId.size() == idLength && written.wireId == text.wireId
           && written.writtenMs > 0 && text.sentMs <= 0
           && text.arrivedMs - written.writtenMs <= oldestMs;
}

void Waiting::hold(const QString& fromKey, const Written& written, qint64 nowMs)
{
    forget(nowMs);
    if (fromKey.isEmpty() || written.wireId.size() != idLength) {
        return;
    }
    while (held.size() >= static_cast<size_t>(heldMost)) {
        held.pop_front();
    }
    Held one;
    one.fromKey = fromKey;
    one.written = written;
    one.heldAtMs = nowMs;
    held.push_back(one);
}

bool Waiting::take(const QString& authorKey, const QByteArray& wireId, qint64 nowMs,
                   Written* found)
{
    forget(nowMs);
    const auto same = [&authorKey, &wireId](const Held& one) {
        return one.written.wireId == wireId
               && one.fromKey.compare(authorKey, Qt::CaseInsensitive) == 0;
    };
    const auto it = std::find_if(held.begin(), held.end(), same);
    if (it == held.end()) {
        return false;
    }
    if (found) {
        *found = it->written;
    }
    held.erase(it);
    return true;
}

int Waiting::count(qint64 nowMs)
{
    forget(nowMs);
    return static_cast<int>(held.size());
}

void Waiting::forget(qint64 nowMs)
{
    while (!held.empty() && nowMs - held.front().heldAtMs > holdMs) {
        held.pop_front();
    }
}

} // namespace WrittenTime
} // namespace Air
