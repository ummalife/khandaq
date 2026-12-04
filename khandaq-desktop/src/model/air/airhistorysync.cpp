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

#include "airhistorysync.h"

#include <QCryptographicHash>

#include <cstring>
#include <iterator>

namespace Air {

namespace {
const uint8_t ngcMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr uint8_t historyVersion = 0x01;
constexpr uint8_t historyRequestId = 0x01;
constexpr uint8_t syncTextId = 0x02;
constexpr uint8_t syncFileId = 0x03;
constexpr uint8_t deliveryReceiptId = 0x04;
constexpr int ngcHeader = 8;
// 0x04: the header, then the id of the text that came.
constexpr int deliveryReceiptLength = ngcHeader + 4;
// 0x02: the header, the message id, the author, the time and the name, then the words.
constexpr int idAt = ngcHeader;
constexpr int authorAt = idAt + 4;
constexpr int keyLength = 32;
constexpr int timeAt = authorAt + keyLength;
constexpr int nameLength = 25;
constexpr int fileNameLength = 255;
constexpr int syncTextHeader = timeAt + 4 + nameLength;
// The longest words the senders put in, and the receivers take (the 0x03 files have theirs).
constexpr int maxSyncTextBytes = 37000;
constexpr qint64 acceptedPastSecs = 200 * 60;
constexpr qint64 acceptedFutureSecs = 5 * 60;
// Above so many members asked, those that may be asked again are forgotten.
constexpr int pacedKept = 4096;

quint32 bigEndian(const uint8_t* bytes)
{
    return (static_cast<quint32>(bytes[0]) << 24) | (static_cast<quint32>(bytes[1]) << 16)
           | (static_cast<quint32>(bytes[2]) << 8) | static_cast<quint32>(bytes[3]);
}

QByteArray bigEndianBytes(quint32 value)
{
    QByteArray bytes(4, '\0');
    bytes[0] = static_cast<char>((value >> 24) & 0xFF);
    bytes[1] = static_cast<char>((value >> 16) & 0xFF);
    bytes[2] = static_cast<char>((value >> 8) & 0xFF);
    bytes[3] = static_cast<char>(value & 0xFF);
    return bytes;
}

/**
 * A name in a field of fixed width: its UTF-8 cut to the width at a character's boundary, so that
 * no half of a character goes, and zeros after it.
 */
QByteArray paddedName(const QString& name, int width)
{
    QByteArray bytes = name.toUtf8();
    if (bytes.size() > width) {
        int cut = width;
        // A continuation byte (10xxxxxx) at the cut belongs to the character before it.
        while (cut > 0 && (static_cast<uint8_t>(bytes.at(cut)) & 0xC0) == 0x80) {
            --cut;
        }
        bytes.truncate(cut);
    }
    bytes.append(QByteArray(width - bytes.size(), '\0'));
    return bytes;
}
} // namespace

bool isSyncTextPacket(const uint8_t* data, size_t length)
{
    return length >= static_cast<size_t>(ngcHeader)
           && std::memcmp(data, ngcMagic, sizeof(ngcMagic)) == 0 && data[6] == historyVersion
           && data[7] == syncTextId;
}

bool readSyncText(const QByteArray& packet, SyncedText* text)
{
    const int length = packet.size();
    const uint8_t* const bytes = reinterpret_cast<const uint8_t*>(packet.constData());
    if (length <= syncTextHeader || length > syncTextHeader + maxSyncTextBytes
        || !isSyncTextPacket(bytes, static_cast<size_t>(length))) {
        return false;
    }
    SyncedText read;
    read.messageId = bigEndian(bytes + idAt);
    read.author = packet.mid(authorAt, keyLength);
    read.time = bigEndian(bytes + timeAt);
    // The name at timeAt + 4 is not read: who wrote it is told by the key, and the name it shows
    // by the members of the group as this device knows them.
    read.words = packet.mid(syncTextHeader);
    read.text = QString::fromUtf8(read.words.constData(), read.words.size());
    if (read.messageId == 0 || read.author.count('\0') == keyLength || read.text.isEmpty()) {
        return false;
    }
    *text = read;
    return true;
}

bool isDeliveryReceiptPacket(const uint8_t* data, size_t length)
{
    return length >= static_cast<size_t>(ngcHeader)
           && std::memcmp(data, ngcMagic, sizeof(ngcMagic)) == 0 && data[6] == historyVersion
           && data[7] == deliveryReceiptId;
}

bool readDeliveryReceipt(const QByteArray& packet, quint32* messageId)
{
    const uint8_t* const bytes = reinterpret_cast<const uint8_t*>(packet.constData());
    if (packet.size() != deliveryReceiptLength
        || !isDeliveryReceiptPacket(bytes, static_cast<size_t>(packet.size()))) {
        return false;
    }
    const quint32 read = bigEndian(bytes + ngcHeader);
    if (read == 0) {
        return false;
    }
    *messageId = read;
    return true;
}

bool syncTimeAccepted(quint32 time, qint64 nowSecs)
{
    const qint64 at = static_cast<qint64>(time);
    return at >= nowSecs - acceptedPastSecs && at <= nowSecs + acceptedFutureSecs;
}

qint64 syncedTextTimeMs(const SyncedText& text)
{
    return static_cast<qint64>(text.time) * 1000 + static_cast<qint64>(text.messageId % 1000);
}

bool groupEntryNotifies(bool relayed, bool mentionsUs, bool alwaysNotify)
{
    return !relayed && (mentionsUs || alwaysNotify);
}

bool isHistoryRequestPacket(const uint8_t* data, size_t length)
{
    return length == static_cast<size_t>(ngcHeader)
           && std::memcmp(data, ngcMagic, sizeof(ngcMagic)) == 0 && data[6] == historyVersion
           && data[7] == historyRequestId;
}

QByteArray syncTextPacket(quint32 messageId, const QByteArray& author, quint32 time,
                          const QString& name, const QString& text)
{
    const QByteArray words = text.toUtf8();
    if (messageId == 0 || author.size() != keyLength || author.count('\0') == keyLength
        || words.isEmpty() || words.size() > maxSyncTextBytes) {
        return QByteArray();
    }
    QByteArray packet(reinterpret_cast<const char*>(ngcMagic), static_cast<int>(sizeof(ngcMagic)));
    packet.append(static_cast<char>(historyVersion));
    packet.append(static_cast<char>(syncTextId));
    packet.append(bigEndianBytes(messageId));
    packet.append(author);
    packet.append(bigEndianBytes(time));
    packet.append(paddedName(name, nameLength));
    packet.append(words);
    return packet;
}

QByteArray syncFilePacket(const QByteArray& fileId, const QByteArray& author, quint32 time,
                          const QString& name, const QString& fileName, const QByteArray& data)
{
    if (fileId.size() != keyLength || author.size() != keyLength || data.isEmpty()
        || data.size() > syncFileMaxBytes || fileName.isEmpty()) {
        return QByteArray();
    }
    QByteArray packet(reinterpret_cast<const char*>(ngcMagic), static_cast<int>(sizeof(ngcMagic)));
    packet.append(static_cast<char>(historyVersion));
    packet.append(static_cast<char>(syncFileId));
    packet.append(fileId);
    packet.append(author);
    packet.append(bigEndianBytes(time));
    packet.append(paddedName(name, nameLength));
    packet.append(paddedName(fileName, fileNameLength));
    packet.append(data);
    return packet;
}

QByteArray historyRequestPacket()
{
    QByteArray packet(reinterpret_cast<const char*>(ngcMagic), static_cast<int>(sizeof(ngcMagic)));
    packet.append(static_cast<char>(historyVersion));
    packet.append(static_cast<char>(historyRequestId));
    return packet;
}

bool relayProvesAuthor(const QByteArray& relayer, const QByteArray& author)
{
    return !relayer.isEmpty() && relayer == author;
}

namespace {
const char unconfirmedTag[] = "K01U";
constexpr int unconfirmedTagLength = static_cast<int>(sizeof(unconfirmedTag)) - 1;
} // namespace

QByteArray unconfirmedAuthorStamp(const QByteArray& wireId)
{
    return QByteArray(unconfirmedTag, unconfirmedTagLength) + wireId;
}

bool readUnconfirmedAuthorStamp(const QByteArray& stamp, QByteArray* wireId)
{
    if (!stamp.startsWith(QByteArray(unconfirmedTag, unconfirmedTagLength))) {
        return false;
    }
    *wireId = stamp.mid(unconfirmedTagLength);
    return true;
}

constexpr int SyncedTextLedger::limit;

SyncedTextLedger::Copy SyncedTextLedger::take(const QByteArray& groupChatId,
                                              const QByteArray& author, quint32 messageId,
                                              const QString& text, bool fromAuthor)
{
    const QByteArray key =
        groupChatId + author + bigEndianBytes(messageId)
        + QCryptographicHash::hash(text.toUtf8(), QCryptographicHash::Sha256).left(16);
    const auto known = proved.find(key);
    if (known != proved.end()) {
        if (!fromAuthor || known.value()) {
            return Copy::Again;
        }
        known.value() = true;
        return Copy::Proves;
    }
    proved.insert(key, fromAuthor);
    order.append(key);
    while (order.size() > limit) {
        proved.remove(order.takeFirst());
    }
    return Copy::New;
}

constexpr int PrivateTextLedger::limit;

namespace {
QByteArray privateTextKey(const QByteArray& groupChatId, const QByteArray& author,
                          const QString& text)
{
    return groupChatId + author
           + QCryptographicHash::hash(text.toUtf8(), QCryptographicHash::Sha256).left(16);
}
} // namespace

void PrivateTextLedger::note(const QByteArray& groupChatId, const QByteArray& author,
                             const QString& text)
{
    if (groupChatId.isEmpty() || author.isEmpty() || text.isEmpty()) {
        return;
    }
    const QByteArray key = privateTextKey(groupChatId, author, text);
    if (keys.contains(key)) {
        return;
    }
    keys.insert(key);
    order.append(key);
    while (order.size() > limit) {
        keys.remove(order.takeFirst());
    }
}

bool PrivateTextLedger::knows(const QByteArray& groupChatId, const QByteArray& author,
                              const QString& text) const
{
    return !groupChatId.isEmpty() && !author.isEmpty() && !text.isEmpty()
           && keys.contains(privateTextKey(groupChatId, author, text));
}

constexpr int SyncedTextBudget::maxTexts;
constexpr qint64 SyncedTextBudget::maxBytes;

bool SyncedTextBudget::take(const QByteArray& groupChatId, int textBytes)
{
    Spent& group = spent[groupChatId];
    if (textBytes < 0 || group.texts >= maxTexts || group.bytes + textBytes > maxBytes) {
        ++group.refused;
        return false;
    }
    ++group.texts;
    group.bytes += textBytes;
    return true;
}

int SyncedTextBudget::refused(const QByteArray& groupChatId) const
{
    return spent.value(groupChatId).refused;
}

constexpr int HistoryRequestPace::minDelayMs;
constexpr int HistoryRequestPace::maxDelayMs;
constexpr qint64 HistoryRequestPace::gapMs;

bool HistoryRequestPace::mayAsk(const QByteArray& groupChatId, const QByteArray& peerKey,
                                qint64 nowMs) const
{
    const auto it = lastAsked.constFind(groupChatId + peerKey);
    return it == lastAsked.constEnd() || nowMs - it.value() >= gapMs;
}

void HistoryRequestPace::asked(const QByteArray& groupChatId, const QByteArray& peerKey,
                               qint64 nowMs)
{
    if (lastAsked.size() >= pacedKept) {
        for (auto it = lastAsked.begin(); it != lastAsked.end();) {
            it = nowMs - it.value() >= gapMs ? lastAsked.erase(it) : std::next(it);
        }
    }
    lastAsked.insert(groupChatId + peerKey, nowMs);
}

} // namespace Air
