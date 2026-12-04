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

#include "airmessagemarks.h"

#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmodel.h"

#include <QCryptographicHash>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>

namespace Air {

namespace {
// Between two people: the packet id, 'K', 'Q' and the version, then the anchor and the time.
constexpr uint8_t friendEditId = 186;
constexpr uint8_t friendDeleteId = 187;
constexpr uint8_t friendReactionId = 188;
constexpr uint8_t kqVersion = 1;
constexpr int kqHeader = 4;
constexpr int anchorLength = 32;
constexpr int timeLength = 4;
// 186 and 187: the header, the 32-byte anchor and the time; a file delete adds its anchor type.
constexpr int friendBase = kqHeader + anchorLength + timeLength;
// 188: the header, the anchor type, the anchor, the time, the action and the emoji length.
constexpr int friendReactionBase = kqHeader + 1 + anchorLength + timeLength + 2;
// 189 (0.2.57): the header, the anchor type, the anchor and the time, and nothing after them.
constexpr uint8_t friendSeenId = 189;
constexpr int friendSeenLength = kqHeader + 1 + anchorLength + timeLength;

// In a group: the NGC magic, the version and the packet id.
const uint8_t ngcMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr uint8_t ngcVersion = 1;
constexpr int ngcHeader = 8;
constexpr uint8_t groupEditId = 0x41;
constexpr uint8_t groupDeleteId = 0x42;
constexpr uint8_t groupReactionId = 0x43;
constexpr int messageIdLength = 4;
// 0x41 and the text form of 0x42: the header, the message id and the time.
constexpr int groupBase = ngcHeader + messageIdLength + timeLength;
// The file form of 0x42: the header, the anchor type, the 32-byte anchor and the time.
constexpr int groupFileDelete = ngcHeader + 1 + anchorLength + timeLength;
// 0x43: the header, the anchor type, the anchor, the author, the time, the action, the length.
constexpr int groupReactionBase = ngcHeader + 1 + anchorLength + anchorLength + timeLength + 2;

constexpr uint8_t anchorText = 1;
constexpr uint8_t anchorFile = 2;
constexpr int maxEditBytes = editTextLimitBytes;
// KHANDAQ (28.11.2026): a file sent as a reply. 191: the header, the anchor type, the file id and
// the time, then the head of the reply; 0x45: the same after the NGC header.
constexpr uint8_t friendFileReplyId = 191;
constexpr uint8_t groupFileReplyId = 0x45;
constexpr int fileReplyFields = 1 + anchorLength + timeLength;
// KHANDAQ (28.11.2026, review, SPEC 28.11 item 2): what the head of a file's reply ends with, and
// nothing after it, on all three clients: the footer of Air::replyHead and its line feed.
const QString fileReplyEnd = QStringLiteral("[KQ/end]\n");
constexpr int maxEmojiBytes = 16;
// KHANDAQ (0.2.63): the emoji of a reaction taken back, as Android sends it.
constexpr char removedEmoji = '*';

quint32 bigEndian(const uint8_t* bytes)
{
    return (static_cast<quint32>(bytes[0]) << 24) | (static_cast<quint32>(bytes[1]) << 16)
           | (static_cast<quint32>(bytes[2]) << 8) | static_cast<quint32>(bytes[3]);
}

const uint8_t* bytesOf(const QByteArray& packet)
{
    return reinterpret_cast<const uint8_t*>(packet.constData());
}

QString utf8(const uint8_t* bytes, int length)
{
    return QString::fromUtf8(reinterpret_cast<const char*>(bytes), length);
}

/** toxcore's id 0 is what Android stores for a message still on its way: it names nothing. */
bool isNamedMessage(const QByteArray& wireId)
{
    return wireId.count('\0') != wireId.size();
}

/** KHANDAQ (0.2.63): a key of zeros names nobody. */
bool isZeroKey(const QByteArray& key)
{
    return key.count('\0') == key.size();
}

/**
 * An emoji a person may add: readable, on one line, without what would turn the line around it.
 * The joiner and the variation selectors of emoji sequences are kept.
 */
bool isReadableEmoji(const QString& emoji)
{
    if (emoji.trimmed().isEmpty()) {
        return false;
    }
    for (const QChar character : emoji) {
        const ushort code = character.unicode();
        const bool bidiControl = (code >= 0x202A && code <= 0x202E)
                                 || (code >= 0x2066 && code <= 0x2069) || code == 0x200E
                                 || code == 0x200F;
        const QChar::Category category = character.category();
        if (character == QChar::ReplacementCharacter || bidiControl || category == QChar::Other_Control
            || category == QChar::Separator_Line || category == QChar::Separator_Paragraph) {
            return false;
        }
    }
    return true;
}

/** The reaction part shared by 188 and 0x43: action and emoji, at the offsets of each. */
bool readReaction(const uint8_t* bytes, int length, int actionAt, MessageEffect* effect)
{
    const uint8_t action = bytes[actionAt];
    const int emojiLength = bytes[actionAt + 1];
    if (action > 1 || emojiLength < 1 || emojiLength > maxEmojiBytes
        || length != actionAt + 2 + emojiLength) {
        return false;
    }
    effect->kind = MessageEffect::Kind::Reaction;
    effect->add = action == 1;
    effect->emoji = utf8(bytes + actionAt + 2, emojiLength);
    return !effect->add || isReadableEmoji(effect->emoji);
}

/**
 * KHANDAQ (0.2.63): the reaction part of 188 and 0x43 as readReaction takes it: the action, the
 * length of the emoji and the emoji, "*" for one taken back. False, and nothing appended, for an
 * emoji readReaction would drop.
 */
bool appendReaction(QByteArray* packet, const QString& emoji, bool add)
{
    const QByteArray bytes = add ? emoji.toUtf8() : QByteArray(1, removedEmoji);
    if (bytes.isEmpty() || bytes.size() > maxEmojiBytes || (add && !isReadableEmoji(emoji))) {
        return false;
    }
    packet->append(static_cast<char>(add ? 1 : 0));
    packet->append(static_cast<char>(bytes.size()));
    packet->append(bytes);
    return true;
}

QString digest(const QString& text)
{
    const QByteArray hash = QCryptographicHash::hash(text.toUtf8(), QCryptographicHash::Sha256);
    return QString::fromLatin1(hash.left(16).toHex());
}

/** The words of an edit as both packets carry them: 1 to maxEditBytes bytes, not blank. */
QByteArray editWords(const QString& text)
{
    const QByteArray words = text.toUtf8();
    if (words.isEmpty() || words.size() > maxEditBytes || text.trimmed().isEmpty()) {
        return QByteArray();
    }
    return words;
}

/** What 191 and 0x45 carry after their headers; empty for a reply either would drop. */
QByteArray fileReplyBody(const FileReply& reply)
{
    if (reply.fileId.size() != anchorLength || !isFileReplyHead(reply.head)) {
        return QByteArray();
    }
    QByteArray body;
    body.reserve(fileReplyFields + maxEditBytes);
    body.append(static_cast<char>(anchorFile));
    body.append(reply.fileId);
    // The same four big-endian bytes as a group's message id.
    body.append(groupWireId(reply.time));
    body.append(reply.head.toUtf8());
    return body;
}

/** Reads what follows the header of 191 or 0x45, from at: a head that ends it (isFileReplyHead). */
bool readFileReplyBody(const QByteArray& packet, int at, FileReply* reply)
{
    const int headBytes = packet.size() - at - fileReplyFields;
    const uint8_t* const bytes = bytesOf(packet);
    if (headBytes < 1 || headBytes > maxEditBytes || bytes[at] != anchorFile) {
        return false;
    }
    const QString head = utf8(bytes + at + fileReplyFields, headBytes);
    if (!isFileReplyHead(head)) {
        return false;
    }
    FileReply read;
    read.fileId = packet.mid(at + 1, anchorLength);
    read.time = bigEndian(bytes + at + 1 + anchorLength);
    read.head = head;
    *reply = read;
    return true;
}
} // namespace

constexpr int EntryMarks::maxEmoji;
constexpr int EntryMarks::maxActors;
constexpr int EntryMarks::maxReactionTimes;

bool readFriendPacket(const QByteArray& packet, MessageEffect* effect)
{
    const int length = packet.size();
    if (length < friendBase) {
        return false;
    }
    const uint8_t* const bytes = bytesOf(packet);
    if (bytes[1] != 'K' || bytes[2] != 'Q' || bytes[3] != kqVersion) {
        return false;
    }

    MessageEffect read;
    switch (bytes[0]) {
    case friendEditId: {
        const int textLength = length - friendBase;
        if (textLength < 1 || textLength > maxEditBytes) {
            return false;
        }
        read.kind = MessageEffect::Kind::Edit;
        read.anchor = MessageEffect::Anchor::Text;
        read.anchorId = packet.mid(kqHeader, anchorLength);
        read.time = bigEndian(bytes + kqHeader + anchorLength);
        read.text = utf8(bytes + friendBase, textLength);
        break;
    }
    case friendDeleteId:
        read.kind = MessageEffect::Kind::Delete;
        if (length == friendBase) {
            read.anchor = MessageEffect::Anchor::Text;
            read.anchorId = packet.mid(kqHeader, anchorLength);
            read.time = bigEndian(bytes + kqHeader + anchorLength);
        } else if (length == friendBase + 1 && bytes[kqHeader] == anchorFile) {
            read.anchor = MessageEffect::Anchor::File;
            read.anchorId = packet.mid(kqHeader + 1, anchorLength);
            read.time = bigEndian(bytes + kqHeader + 1 + anchorLength);
        } else {
            return false;
        }
        break;
    case friendReactionId: {
        if (length <= friendReactionBase) {
            return false;
        }
        const uint8_t type = bytes[kqHeader];
        if (type != anchorText && type != anchorFile) {
            return false;
        }
        read.anchor = type == anchorText ? MessageEffect::Anchor::Text : MessageEffect::Anchor::File;
        read.anchorId = packet.mid(kqHeader + 1, anchorLength);
        read.time = bigEndian(bytes + kqHeader + 1 + anchorLength);
        if (!readReaction(bytes, length, friendReactionBase - 2, &read)) {
            return false;
        }
        break;
    }
    default:
        return false;
    }

    if (read.kind == MessageEffect::Kind::Edit && read.text.trimmed().isEmpty()) {
        return false;
    }
    *effect = read;
    return true;
}

bool readGroupPacket(const QByteArray& packet, MessageEffect* effect)
{
    const int length = packet.size();
    if (length < groupBase) {
        return false;
    }
    const uint8_t* const bytes = bytesOf(packet);
    if (std::memcmp(bytes, ngcMagic, sizeof(ngcMagic)) != 0 || bytes[6] != ngcVersion) {
        return false;
    }

    MessageEffect read;
    switch (bytes[7]) {
    case groupEditId: {
        const int textLength = length - groupBase;
        if (textLength < 1 || textLength > maxEditBytes) {
            return false;
        }
        read.kind = MessageEffect::Kind::Edit;
        read.anchor = MessageEffect::Anchor::Text;
        read.anchorId = packet.mid(ngcHeader, messageIdLength);
        read.time = bigEndian(bytes + ngcHeader + messageIdLength);
        read.text = utf8(bytes + groupBase, textLength);
        break;
    }
    case groupDeleteId:
        read.kind = MessageEffect::Kind::Delete;
        if (length == groupBase) {
            read.anchor = MessageEffect::Anchor::Text;
            read.anchorId = packet.mid(ngcHeader, messageIdLength);
            read.time = bigEndian(bytes + ngcHeader + messageIdLength);
        } else if (length == groupFileDelete && bytes[ngcHeader] == anchorFile) {
            read.anchor = MessageEffect::Anchor::File;
            read.anchorId = packet.mid(ngcHeader + 1, anchorLength);
            read.time = bigEndian(bytes + ngcHeader + 1 + anchorLength);
        } else {
            return false;
        }
        break;
    case groupReactionId: {
        if (length <= groupReactionBase) {
            return false;
        }
        const uint8_t type = bytes[ngcHeader];
        if (type != anchorText && type != anchorFile) {
            return false;
        }
        // A text is anchored on its 4-byte id, padded with zeros to the 32 bytes of the field.
        read.anchor = type == anchorText ? MessageEffect::Anchor::Text : MessageEffect::Anchor::File;
        read.anchorId = packet.mid(ngcHeader + 1, type == anchorText ? messageIdLength : anchorLength);
        read.author = packet.mid(ngcHeader + 1 + anchorLength, anchorLength);
        // KHANDAQ (0.2.63): iOS names nobody as the author of a file (32 zero bytes,
        // OCTSubmanagerGroupsImpl), and a file is known by its 32-byte id alone. A text keeps the
        // author it names, zeros too: its 4-byte id is told apart only by whose message it is.
        if (type == anchorFile && isZeroKey(read.author)) {
            read.author.clear();
        }
        read.time = bigEndian(bytes + ngcHeader + 1 + 2 * anchorLength);
        if (!readReaction(bytes, length, groupReactionBase - 2, &read)) {
            return false;
        }
        break;
    }
    default:
        return false;
    }

    if (read.anchor == MessageEffect::Anchor::Text && !isNamedMessage(read.anchorId)) {
        return false;
    }
    if (read.kind == MessageEffect::Kind::Edit && read.text.trimmed().isEmpty()) {
        return false;
    }
    *effect = read;
    return true;
}

bool isFriendMarkPacket(const uint8_t* data, size_t length)
{
    return length > 0 && data[0] >= friendEditId && data[0] <= friendReactionId;
}

bool isGroupMarkPacket(const uint8_t* data, size_t length)
{
    return length >= static_cast<size_t>(ngcHeader)
           && std::memcmp(data, ngcMagic, sizeof(ngcMagic)) == 0 && data[6] == ngcVersion
           && data[7] >= groupEditId && data[7] <= groupReactionId;
}

QByteArray groupWireId(quint32 messageId)
{
    QByteArray bytes(messageIdLength, '\0');
    bytes[0] = static_cast<char>((messageId >> 24) & 0xFF);
    bytes[1] = static_cast<char>((messageId >> 16) & 0xFF);
    bytes[2] = static_cast<char>((messageId >> 8) & 0xFF);
    bytes[3] = static_cast<char>(messageId & 0xFF);
    return bytes;
}

QByteArray friendEditPacket(const QByteArray& msgV3Id, quint32 time, const QString& text)
{
    const QByteArray words = editWords(text);
    if (msgV3Id.size() != anchorLength || words.isEmpty()) {
        return QByteArray();
    }
    QByteArray packet;
    packet.reserve(friendBase + words.size());
    packet.append(static_cast<char>(friendEditId));
    packet.append('K');
    packet.append('Q');
    packet.append(static_cast<char>(kqVersion));
    packet.append(msgV3Id);
    // The same four big-endian bytes as a group's message id.
    packet.append(groupWireId(time));
    packet.append(words);
    return packet;
}

QByteArray groupEditPacket(const QByteArray& messageId, quint32 time, const QString& text)
{
    const QByteArray words = editWords(text);
    if (messageId.size() != messageIdLength || !isNamedMessage(messageId) || words.isEmpty()) {
        return QByteArray();
    }
    QByteArray packet(reinterpret_cast<const char*>(ngcMagic), static_cast<int>(sizeof(ngcMagic)));
    packet.reserve(groupBase + words.size());
    packet.append(static_cast<char>(ngcVersion));
    packet.append(static_cast<char>(groupEditId));
    packet.append(messageId);
    packet.append(groupWireId(time));
    packet.append(words);
    return packet;
}

QByteArray friendDeletePacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                              quint32 time)
{
    if (anchorId.size() != anchorLength) {
        return QByteArray();
    }
    QByteArray packet;
    packet.reserve(friendBase + 1);
    packet.append(static_cast<char>(friendDeleteId));
    packet.append('K');
    packet.append('Q');
    packet.append(static_cast<char>(kqVersion));
    if (anchor == MessageEffect::Anchor::File) {
        packet.append(static_cast<char>(anchorFile));
    }
    packet.append(anchorId);
    packet.append(groupWireId(time));
    return packet;
}

QByteArray groupDeletePacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                             quint32 time)
{
    const bool text = anchor == MessageEffect::Anchor::Text;
    if (anchorId.size() != (text ? messageIdLength : anchorLength)
        || (text && !isNamedMessage(anchorId))) {
        return QByteArray();
    }
    QByteArray packet(reinterpret_cast<const char*>(ngcMagic), static_cast<int>(sizeof(ngcMagic)));
    packet.reserve(groupFileDelete);
    packet.append(static_cast<char>(ngcVersion));
    packet.append(static_cast<char>(groupDeleteId));
    if (!text) {
        packet.append(static_cast<char>(anchorFile));
    }
    packet.append(anchorId);
    packet.append(groupWireId(time));
    return packet;
}

int editRetryMs(double uniform)
{
    const double share = std::min(1.0, std::max(0.0, uniform));
    return static_cast<int>(std::lround(editRetryBaseMs * (0.8 + 0.4 * share)));
}

bool isFileReplyHead(const QString& head)
{
    const int bytes = head.toUtf8().size();
    if (bytes < 1 || bytes > maxEditBytes) {
        return false;
    }
    // KHANDAQ (28.11.2026, review): exactly the head: it ends with its footer and one line feed,
    // with no other line break, no space and no line after them (replyHeadLength takes the first
    // footer, and the line feed after it when there is one).
    return head.endsWith(fileReplyEnd) && replyHeadLength(head) == head.size();
}

QByteArray friendFileReplyPacket(const FileReply& reply)
{
    const QByteArray body = fileReplyBody(reply);
    if (body.isEmpty()) {
        return QByteArray();
    }
    QByteArray packet;
    packet.reserve(kqHeader + body.size());
    packet.append(static_cast<char>(friendFileReplyId));
    packet.append('K');
    packet.append('Q');
    packet.append(static_cast<char>(kqVersion));
    packet.append(body);
    return packet;
}

QByteArray groupFileReplyPacket(const FileReply& reply)
{
    const QByteArray body = fileReplyBody(reply);
    if (body.isEmpty()) {
        return QByteArray();
    }
    QByteArray packet(reinterpret_cast<const char*>(ngcMagic), static_cast<int>(sizeof(ngcMagic)));
    packet.reserve(ngcHeader + body.size());
    packet.append(static_cast<char>(ngcVersion));
    packet.append(static_cast<char>(groupFileReplyId));
    packet.append(body);
    return packet;
}

bool readFriendFileReplyPacket(const QByteArray& packet, FileReply* reply)
{
    if (packet.size() <= kqHeader + fileReplyFields) {
        return false;
    }
    const uint8_t* const bytes = bytesOf(packet);
    if (bytes[0] != friendFileReplyId || bytes[1] != 'K' || bytes[2] != 'Q'
        || bytes[3] != kqVersion) {
        return false;
    }
    return readFileReplyBody(packet, kqHeader, reply);
}

bool readGroupFileReplyPacket(const QByteArray& packet, FileReply* reply)
{
    if (packet.size() <= ngcHeader + fileReplyFields) {
        return false;
    }
    const uint8_t* const bytes = bytesOf(packet);
    if (std::memcmp(bytes, ngcMagic, sizeof(ngcMagic)) != 0 || bytes[6] != ngcVersion
        || bytes[7] != groupFileReplyId) {
        return false;
    }
    return readFileReplyBody(packet, ngcHeader, reply);
}

bool isFriendFileReplyPacket(const uint8_t* data, size_t length)
{
    return length > 0 && data[0] == friendFileReplyId;
}

bool isGroupFileReplyPacket(const uint8_t* data, size_t length)
{
    return length >= static_cast<size_t>(ngcHeader)
           && std::memcmp(data, ngcMagic, sizeof(ngcMagic)) == 0 && data[6] == ngcVersion
           && data[7] == groupFileReplyId;
}

constexpr qint64 FileReplyWaits::keepMs;
constexpr int FileReplyWaits::limit;

void FileReplyWaits::prune(qint64 nowMs)
{
    waits.erase(std::remove_if(waits.begin(), waits.end(),
                               [nowMs](const Wait& wait) {
                                   return nowMs - wait.since >= keepMs || nowMs < wait.since;
                               }),
                waits.end());
}

void FileReplyWaits::keep(const QByteArray& sender, const QByteArray& fileId, const QString& head,
                          qint64 nowMs)
{
    prune(nowMs);
    if (fileId.isEmpty() || head.isEmpty()) {
        return;
    }
    // The file offered again sends its reply again: the newer one waits from now.
    waits.erase(std::remove_if(waits.begin(), waits.end(),
                               [&sender, &fileId](const Wait& wait) {
                                   return wait.sender == sender && wait.fileId == fileId;
                               }),
                waits.end());
    while (waits.size() >= limit) {
        waits.removeFirst();
    }
    Wait wait;
    wait.sender = sender;
    wait.fileId = fileId;
    wait.head = head;
    wait.since = nowMs;
    waits.append(wait);
}

QString FileReplyWaits::take(const QByteArray& sender, const QByteArray& fileId, qint64 nowMs)
{
    prune(nowMs);
    for (int i = 0; i < waits.size(); ++i) {
        if (waits.at(i).sender == sender && waits.at(i).fileId == fileId) {
            const QString head = waits.at(i).head;
            waits.remove(i);
            return head;
        }
    }
    return QString();
}

int FileReplyWaits::size(qint64 nowMs)
{
    prune(nowMs);
    return waits.size();
}

QStringList quickReactions()
{
    // U+2764 U+FE0F, U+1F44D, U+1F44E, U+1F602, U+1F62E, U+1F622, U+1F525.
    return {QString::fromUtf8("\xE2\x9D\xA4\xEF\xB8\x8F"), QString::fromUtf8("\xF0\x9F\x91\x8D"),
            QString::fromUtf8("\xF0\x9F\x91\x8E"),         QString::fromUtf8("\xF0\x9F\x98\x82"),
            QString::fromUtf8("\xF0\x9F\x98\xAE"),         QString::fromUtf8("\xF0\x9F\x98\xA2"),
            QString::fromUtf8("\xF0\x9F\x94\xA5")};
}

bool isLivingQuickReaction(const QString& emoji)
{
    // U+1F602, U+1F62E, U+1F622, as HelperMessageReaction.LIVING_QUICK_REACTIONS.
    return emoji == QString::fromUtf8("\xF0\x9F\x98\x82")
           || emoji == QString::fromUtf8("\xF0\x9F\x98\xAE")
           || emoji == QString::fromUtf8("\xF0\x9F\x98\xA2");
}

QStringList quickReactions(bool hideLivingBeings)
{
    QStringList kept = quickReactions();
    if (hideLivingBeings) {
        kept.erase(std::remove_if(kept.begin(), kept.end(), isLivingQuickReaction), kept.end());
    }
    return kept;
}

QString ownReactionActor()
{
    return QStringLiteral("-OWN-");
}

QByteArray friendReactionPacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                                quint32 time, const QString& emoji, bool add)
{
    if (anchorId.size() != anchorLength) {
        return QByteArray();
    }
    QByteArray packet;
    packet.reserve(friendReactionBase + maxEmojiBytes);
    packet.append(static_cast<char>(friendReactionId));
    packet.append('K');
    packet.append('Q');
    packet.append(static_cast<char>(kqVersion));
    packet.append(
        static_cast<char>(anchor == MessageEffect::Anchor::Text ? anchorText : anchorFile));
    packet.append(anchorId);
    // The same four big-endian bytes as a group's message id.
    packet.append(groupWireId(time));
    if (!appendReaction(&packet, emoji, add)) {
        return QByteArray();
    }
    return packet;
}

QByteArray groupReactionPacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                               const QByteArray& author, quint32 time, const QString& emoji,
                               bool add)
{
    const bool text = anchor == MessageEffect::Anchor::Text;
    if (anchorId.size() != (text ? messageIdLength : anchorLength) || author.size() != anchorLength
        || isZeroKey(author) || (text && !isNamedMessage(anchorId))) {
        return QByteArray();
    }
    QByteArray packet(reinterpret_cast<const char*>(ngcMagic), static_cast<int>(sizeof(ngcMagic)));
    packet.reserve(groupReactionBase + maxEmojiBytes);
    packet.append(static_cast<char>(ngcVersion));
    packet.append(static_cast<char>(groupReactionId));
    packet.append(static_cast<char>(text ? anchorText : anchorFile));
    // A text's 4-byte id is padded with zeros to the 32 bytes of the field.
    packet.append(anchorId);
    packet.append(QByteArray(anchorLength - anchorId.size(), '\0'));
    packet.append(author);
    packet.append(groupWireId(time));
    if (!appendReaction(&packet, emoji, add)) {
        return QByteArray();
    }
    return packet;
}

quint32 nextReactionTime(quint32 sentBefore, quint32 now)
{
    // A time past the last second a packet can carry is not one: now goes then.
    if (sentBefore < now || sentBefore == std::numeric_limits<quint32>::max()) {
        return now;
    }
    return sentBefore + 1;
}

QByteArray seenPacket(const SeenReceipt& receipt)
{
    if (receipt.anchorId.size() != anchorLength) {
        return QByteArray();
    }
    QByteArray packet;
    packet.reserve(friendSeenLength);
    packet.append(static_cast<char>(friendSeenId));
    packet.append('K');
    packet.append('Q');
    packet.append(static_cast<char>(kqVersion));
    packet.append(
        static_cast<char>(receipt.anchor == MessageEffect::Anchor::Text ? anchorText : anchorFile));
    packet.append(receipt.anchorId);
    // The same four big-endian bytes as a group's message id.
    packet.append(groupWireId(receipt.time));
    return packet;
}

bool readSeenPacket(const QByteArray& packet, SeenReceipt* receipt)
{
    if (packet.size() != friendSeenLength) {
        return false;
    }
    const uint8_t* const bytes = bytesOf(packet);
    if (bytes[0] != friendSeenId || bytes[1] != 'K' || bytes[2] != 'Q' || bytes[3] != kqVersion) {
        return false;
    }
    const uint8_t type = bytes[kqHeader];
    if (type != anchorText && type != anchorFile) {
        return false;
    }
    SeenReceipt read;
    read.anchor = type == anchorText ? MessageEffect::Anchor::Text : MessageEffect::Anchor::File;
    read.anchorId = packet.mid(kqHeader + 1, anchorLength);
    read.time = bigEndian(bytes + kqHeader + 1 + anchorLength);
    *receipt = read;
    return true;
}

bool isSeenPacket(const uint8_t* data, size_t length)
{
    return length > 0 && data[0] == friendSeenId;
}

bool Reaction::operator==(const Reaction& other) const
{
    return emoji == other.emoji && actors == other.actors;
}

bool EntryMarks::isEmpty() const
{
    return !edited && reactions.isEmpty() && reactedAt.isEmpty();
}

bool EntryMarks::operator==(const EntryMarks& other) const
{
    return edited == other.edited && editedAt == other.editedAt && reactions == other.reactions
           && reactedAt == other.reactedAt;
}

bool EntryMarks::operator!=(const EntryMarks& other) const
{
    return !(*this == other);
}

bool EntryMarks::react(const QString& actor, const QString& emoji, bool add)
{
    // The actor's previous reaction goes first, wherever it was.
    QVector<Reaction> next;
    next.reserve(reactions.size() + 1);
    for (const Reaction& reaction : reactions) {
        Reaction kept{reaction.emoji, {}};
        for (const QString& who : reaction.actors) {
            if (who != actor) {
                kept.actors.append(who);
            }
        }
        if (!kept.actors.isEmpty()) {
            next.append(kept);
        }
    }

    if (add) {
        auto target = std::find_if(next.begin(), next.end(), [&emoji](const Reaction& reaction) {
            return reaction.emoji == emoji;
        });
        if (target == next.end()) {
            if (next.size() < maxEmoji) {
                next.append(Reaction{emoji, {actor}});
            }
        } else if (target->actors.size() < maxActors) {
            target->actors.append(actor);
        }
    }

    if (next == reactions) {
        return false;
    }
    reactions = next;
    return true;
}

bool EntryMarks::reactAt(const QString& actor, const QString& emoji, bool add, quint32 time)
{
    if (time == 0) {
        return react(actor, emoji, add);
    }
    // KHANDAQ (01.12.2026): the packet carries the state, not the change, and toxcore may hand
    // it over again later, after newer ones and after a restart: an older one changes nothing,
    // nor does a copy of the newest, its second and its state. Another state in the second of the
    // newest goes as it came: a build before 01.12.2026 sends two quick taps in one second, which
    // a build since never does (nextReactionTime).
    const auto kept = reactedAt.constFind(actor);
    const bool known = kept != reactedAt.constEnd();
    const quint32 keptTime = known ? kept.value() : 0;
    if (known && time < keptTime) {
        return false;
    }
    const bool sameSecond = known && time == keptTime;
    if (sameSecond && emojiOf(actor) == (add ? emoji : QString())) {
        return false;
    }
    const bool shown = react(actor, emoji, add);
    if (sameSecond) {
        return shown;
    }
    reactedAt.insert(actor, time);
    // Bounded: of the others, the oldest time of an actor with no reaction now goes first, then
    // the oldest of all. One comes in at a time, so one goes.
    if (reactedAt.size() > maxReactionTimes) {
        auto oldest = reactedAt.end();
        auto oldestShown = reactedAt.end();
        for (auto it = reactedAt.begin(); it != reactedAt.end(); ++it) {
            if (it.key() == actor) {
                continue;
            }
            auto& slot = emojiOf(it.key()).isEmpty() ? oldest : oldestShown;
            if (slot == reactedAt.end() || it.value() < slot.value()) {
                slot = it;
            }
        }
        reactedAt.erase(oldest != reactedAt.end() ? oldest : oldestShown);
    }
    return true;
}

QString EntryMarks::emojiOf(const QString& actor) const
{
    for (const Reaction& reaction : reactions) {
        if (reaction.actors.contains(actor)) {
            return reaction.emoji;
        }
    }
    return QString();
}

bool EntryMarks::acceptsEdit(quint32 time, const QString& newText, const QString& shownText) const
{
    if (!edited) {
        return true;
    }
    if (time < editedAt) {
        return false;
    }
    return !(time == editedAt && newText == shownText);
}

QString EntryMarks::reactionsText() const
{
    QStringList parts;
    for (const Reaction& reaction : reactions) {
        parts.append(reaction.actors.size() > 1
                         ? reaction.emoji + QLatin1Char(' ') + QString::number(reaction.actors.size())
                         : reaction.emoji);
    }
    return parts.join(QStringLiteral("  "));
}

QString entryKeyPrefix(const QString& chatKey)
{
    return LocalStore::hashedKey(chatKey) + QLatin1Char('/');
}

QString textEntryKey(const QString& chatKey, const QString& authorKey, qint64 timeMs)
{
    return entryKeyPrefix(chatKey)
           + digest(QStringLiteral("T|%1|%2|%3")
                        .arg(chatKey.toUpper(), authorKey.toUpper(), QString::number(timeMs)));
}

QString fileEntryKey(const QString& chatKey, const QByteArray& fileId)
{
    return entryKeyPrefix(chatKey)
           + digest(QStringLiteral("F|%1|%2").arg(chatKey.toUpper(),
                                                  QString::fromLatin1(fileId.toHex().toUpper())));
}

QString fileReplyKey(const QString& chatKey, const QByteArray& fileId, const QString& authorKey)
{
    return entryKeyPrefix(chatKey)
           + digest(QStringLiteral("R|%1|%2|%3")
                        .arg(chatKey.toUpper(), authorKey.toUpper(),
                             QString::fromLatin1(fileId.toHex().toUpper())));
}

QString keptFileReply(const EntryMarksStore& store, const QString& chatKey,
                      const QByteArray& fileId, const QString& authorKey)
{
    const QString head = store.fileReply(fileReplyKey(chatKey, fileId, authorKey));
    return head.isEmpty() ? store.fileReply(fileEntryKey(chatKey, fileId)) : head;
}

bool PrivateEntry::isNull() const
{
    return peerKey.isEmpty();
}

bool PrivateEntry::operator==(const PrivateEntry& other) const
{
    return peerKey == other.peerKey && peerName == other.peerName && ours == other.ours;
}

bool countConfirmer(QStringList* confirmers, const QString& member)
{
    if (member.isEmpty() || confirmers->size() >= groupConfirmersKept
        || confirmers->contains(member)) {
        return false;
    }
    confirmers->append(member);
    return true;
}

EntryMarksStore::~EntryMarksStore() = default;

} // namespace Air
