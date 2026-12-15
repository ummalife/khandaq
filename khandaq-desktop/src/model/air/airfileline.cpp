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

#include "airfileline.h"

#include <QHash>
#include <QRandomGenerator>

namespace {
constexpr char forwardMagic[] = {0x4B, 0x51, 0x46};
constexpr char albumMagic[] = {0x4B, 0x51, 0x41};
constexpr char circleMagic[] = {0x4B, 0x51, 0x56};
constexpr int version = 1;
constexpr int versionAt = 3;
constexpr int forwardIdAt = 4;
constexpr int indexAt = 12;
constexpr int flagsAt = 13;
constexpr int forwardRandomAt = 14;
constexpr int albumCountAt = 13;
constexpr int albumVideosAt = 14;
constexpr int albumFlagsAt = 15;
constexpr int albumCaptionFlag = 0x01;
constexpr int albumForwardedFlag = 0x02;
constexpr int circleFlagsAt = 10;
constexpr int circleForwardedFlag = 0x01;
constexpr int circleForwardIdAt = 12;

int byteAt(const QByteArray& bytes, int at)
{
    return static_cast<unsigned char>(bytes.at(at));
}

bool opensWith(const QByteArray& id, const char (&magic)[3])
{
    return id.size() == Air::FileLine::tagBytes && id.at(0) == magic[0] && id.at(1) == magic[1]
           && id.at(2) == magic[2] && byteAt(id, versionAt) == version;
}

bool allZero(const QByteArray& bytes)
{
    return bytes == QByteArray(bytes.size(), '\0');
}

QByteArray randomBytesOf(int size)
{
    QByteArray bytes(size, '\0');
    for (int i = 0; i < size; ++i) {
        bytes[i] = static_cast<char>(QRandomGenerator::system()->bounded(256));
    }
    return bytes;
}

qint64 bigEndian(const QByteArray& bytes, int at, int size)
{
    qint64 value = 0;
    for (int i = 0; i < size; ++i) {
        value = (value << 8) | byteAt(bytes, at + i);
    }
    return value;
}
} // namespace

namespace Air {
namespace FileLine {

Tag readTag(const QByteArray& id)
{
    Tag tag;
    if (opensWith(id, forwardMagic)) {
        const QByteArray forwardId = id.mid(forwardIdAt, forwardIdBytes);
        const int index = byteAt(id, indexAt);
        if (allZero(forwardId) || (index != fileIndex && index != lineIndex)) {
            return tag;
        }
        tag.kind = Tag::Kind::Forward;
        tag.forwardId = forwardId;
        tag.index = index;
        tag.forwarded = true;
        return tag;
    }
    if (opensWith(id, albumMagic)) {
        const int index = byteAt(id, indexAt);
        const int count = byteAt(id, albumCountAt);
        const int videos = byteAt(id, albumVideosAt);
        if (allZero(id.mid(forwardIdAt, forwardIdBytes)) || count < 2 || count > 20
            || videos > count || !(index < count || index == lineIndex)) {
            return tag;
        }
        tag.kind = Tag::Kind::Album;
        tag.index = index;
        tag.forwarded = (byteAt(id, albumFlagsAt) & albumForwardedFlag) != 0;
        return tag;
    }
    if (opensWith(id, circleMagic)) {
        const qint64 duration = bigEndian(id, 4, 4);
        const qint64 side = bigEndian(id, 8, 2);
        if (duration < 1000 || duration > 60000 || side < 1 || side > 2160) {
            return tag;
        }
        tag.kind = Tag::Kind::Circle;
        tag.forwarded = (byteAt(id, circleFlagsAt) & circleForwardedFlag) != 0;
        if (tag.forwarded) {
            tag.forwardId = id.mid(circleForwardIdAt, forwardIdBytes);
        }
        return tag;
    }
    return tag;
}

QByteArray newForwardId()
{
    QByteArray id;
    do {
        id = randomBytesOf(forwardIdBytes);
    } while (allZero(id));
    return id;
}

QByteArray makeTag(const QByteArray& forwardId, int index, const QByteArray& random18)
{
    if (forwardId.size() != forwardIdBytes || allZero(forwardId)
        || (index != fileIndex && index != lineIndex)) {
        return QByteArray();
    }
    const int randomBytes = tagBytes - forwardRandomAt;
    QByteArray tag(forwardMagic, 3);
    tag.append(static_cast<char>(version));
    tag.append(forwardId);
    tag.append(static_cast<char>(index));
    tag.append('\0');
    Q_ASSERT(tag.size() == forwardRandomAt && flagsAt == forwardRandomAt - 1);
    tag.append(random18.size() == randomBytes ? random18 : randomBytesOf(randomBytes));
    return tag;
}

bool saysALineFollows(const QByteArray& fileId)
{
    const Tag tag = readTag(fileId);
    return tag.forwarded && !(tag.kind == Tag::Kind::Forward && tag.index != fileIndex);
}

bool isLineTag(const QByteArray& textId)
{
    const Tag tag = readTag(textId);
    return tag.kind == Tag::Kind::Forward && tag.index == lineIndex;
}

bool isLineOfPersonFile(const QByteArray& fileId, const QByteArray& textId)
{
    const Tag file = readTag(fileId);
    const Tag text = readTag(textId);
    return file.forwarded && !file.forwardId.isEmpty() && text.kind == Tag::Kind::Forward
           && text.index == lineIndex && file.forwardId == text.forwardId;
}

bool isLineOfGroupFile(const QByteArray& fileId, qint64 fileMs, qint64 textMs, const QString& text)
{
    if (!saysALineFollows(fileId)) {
        return false;
    }
    const qint64 after = textMs - fileMs;
    return after >= 0 && after <= lineMs && !forwardLineHeaders(text).said.isEmpty();
}

QByteArray forwardedCircle(const QByteArray& tag, const QByteArray& forwardId)
{
    if (!opensWith(tag, circleMagic) || forwardId.size() != forwardIdBytes) {
        return tag;
    }
    QByteArray forwarded = tag;
    forwarded[circleFlagsAt] = static_cast<char>(byteAt(tag, circleFlagsAt) | circleForwardedFlag);
    forwarded.replace(circleForwardIdAt, forwardIdBytes, forwardId);
    return forwarded;
}

QByteArray forwardedAlbum(const QByteArray& tag)
{
    if (!opensWith(tag, albumMagic)) {
        return tag;
    }
    QByteArray forwarded = tag;
    forwarded[albumFlagsAt] = static_cast<char>(byteAt(tag, albumFlagsAt) | albumForwardedFlag
                                                | albumCaptionFlag);
    return forwarded;
}

QString lineWords(const QString& text)
{
    const ForwardHeaders headers = forwardLineHeaders(text);
    return headers.said.isEmpty() ? text : text.mid(headers.bodyStart);
}

int lineOf(const QVector<Row>& rows, int at, bool group)
{
    if (at < 0 || at >= rows.size() || !rows.at(at).file || !saysALineFollows(rows.at(at).id)) {
        return -1;
    }
    const Row& file = rows.at(at);
    if (!group) {
        for (int i = 0; i < rows.size(); ++i) {
            const Row& row = rows.at(i);
            if (!row.file && row.author == file.author && isLineOfPersonFile(file.id, row.id)) {
                return i;
            }
        }
        return -1;
    }
    for (int i = at + 1; i < rows.size(); ++i) {
        const Row& row = rows.at(i);
        if (row.file || row.author != file.author || row.aside) {
            continue;
        }
        return isLineOfGroupFile(file.id, file.ms, row.ms, row.text) ? i : -1;
    }
    return -1;
}

QVector<int> linesOf(const QVector<Row>& rows, bool group)
{
    QVector<int> out(rows.size(), -1);
    if (!group) {
        // The first line of each forward of each author, then the file of each finds its own.
        QHash<QString, int> first;
        for (int i = 0; i < rows.size(); ++i) {
            const Row& row = rows.at(i);
            if (row.file || !isLineTag(row.id)) {
                continue;
            }
            const QString key = row.author + QLatin1Char('\n')
                                + QString::fromLatin1(readTag(row.id).forwardId.toHex());
            if (!first.contains(key)) {
                first.insert(key, i);
            }
        }
        for (int i = 0; i < rows.size(); ++i) {
            const Row& row = rows.at(i);
            if (!row.file || !saysALineFollows(row.id)) {
                continue;
            }
            const QByteArray forwardId = readTag(row.id).forwardId;
            if (!forwardId.isEmpty()) {
                out[i] = first.value(
                    row.author + QLatin1Char('\n') + QString::fromLatin1(forwardId.toHex()), -1);
            }
        }
        return out;
    }
    // From the end: the next text of each author that may be a line, for each file before it.
    QHash<QString, int> next;
    for (int i = rows.size() - 1; i >= 0; --i) {
        const Row& row = rows.at(i);
        if (!row.file) {
            if (!row.aside) {
                next.insert(row.author, i);
            }
            continue;
        }
        const int text = next.value(row.author, -1);
        if (text >= 0 && isLineOfGroupFile(row.id, row.ms, rows.at(text).ms, rows.at(text).text)) {
            out[i] = text;
        }
    }
    return out;
}

bool alertsWithItsLine(const QByteArray& fileId)
{
    const Tag tag = readTag(fileId);
    return (tag.kind == Tag::Kind::Forward && tag.index == fileIndex)
           || (tag.kind == Tag::Kind::Circle && tag.forwarded && !tag.forwardId.isEmpty());
}

void AlertGate::forget(qint64 nowMs)
{
    for (auto it = pairs.begin(); it != pairs.end();) {
        const qint64 apart = nowMs - it->lastMs;
        if (apart < 0 || apart > forgetMs) {
            it = pairs.erase(it);
        } else {
            ++it;
        }
    }
    // A file waits for its line only lineMs (isLineOfGroupFile); it is let go with the pairs.
    for (auto it = waiting.begin(); it != waiting.end();) {
        const qint64 apart = nowMs - it->ms;
        if (apart < 0 || apart > forgetMs) {
            it = waiting.erase(it);
        } else {
            ++it;
        }
    }
}

bool AlertGate::pairAlerts(const QString& chat, const QString& author, const QByteArray& forwardId,
                           const QByteArray& id, qint64 nowMs)
{
    forget(nowMs);
    const QString key = chat.toLower() + QLatin1Char('|') + author.toLower() + QLatin1Char('|')
                        + QString::fromLatin1(forwardId.toHex());
    Pair& pair = pairs[key];
    if (pair.first.isEmpty()) {
        pair.first = id;
    }
    pair.lastMs = nowMs;
    return pair.first == id;
}

bool AlertGate::personFile(const QString& chat, const QString& author, const QByteArray& fileId,
                           qint64 nowMs)
{
    if (!alertsWithItsLine(fileId)) {
        return true;
    }
    return pairAlerts(chat, author, readTag(fileId).forwardId, fileId, nowMs);
}

bool AlertGate::personText(const QString& chat, const QString& author, const QByteArray& textId,
                           qint64 nowMs)
{
    if (!isLineTag(textId)) {
        return true;
    }
    return pairAlerts(chat, author, readTag(textId).forwardId, textId, nowMs);
}

void AlertGate::groupFile(const QString& chat, const QString& author, const QByteArray& fileId,
                          qint64 nowMs)
{
    forget(nowMs);
    if (alertsWithItsLine(fileId)) {
        Waiting file;
        file.fileId = fileId;
        file.ms = nowMs;
        waiting.insert(chat.toLower() + QLatin1Char('|') + author.toLower(), file);
    }
}

bool AlertGate::groupText(const QString& chat, const QString& author, bool aside,
                          const QString& text, qint64 nowMs)
{
    forget(nowMs);
    if (aside) {
        return true;
    }
    const QString key = chat.toLower() + QLatin1Char('|') + author.toLower();
    if (!waiting.contains(key)) {
        return true;
    }
    const Waiting file = waiting.take(key);
    return !isLineOfGroupFile(file.fileId, file.ms, nowMs, text);
}

} // namespace FileLine
} // namespace Air
