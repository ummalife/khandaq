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

#include "airownsent.h"

#include <QCryptographicHash>

namespace Air {

namespace {
// A chat id (TOX_GROUP_CHAT_ID_SIZE) and a key in a group (TOX_GROUP_PEER_PUBLIC_KEY_SIZE).
constexpr int idLength = 32;
constexpr int hashLength = 32;
} // namespace

bool isGroupIdBytes(const QByteArray& bytes)
{
    return bytes.size() == idLength && bytes.count('\0') != idLength;
}

bool OwnSentText::isValid() const
{
    return isGroupIdBytes(chatId) && messageId != 0 && isGroupIdBytes(author)
           && sha256.size() == hashLength;
}

bool OwnSentText::operator==(const OwnSentText& other) const
{
    return chatId == other.chatId && messageId == other.messageId && author == other.author
           && sha256 == other.sha256 && sentSecs == other.sentSecs;
}

quint32 groupMessageIdOf(const QByteArray& wireId)
{
    constexpr int messageIdLength = 4;
    if (wireId.size() != messageIdLength) {
        return 0;
    }
    quint32 messageId = 0;
    for (const char byte : wireId) {
        messageId = (messageId << 8) | static_cast<quint8>(byte);
    }
    return messageId;
}

QByteArray ownSentHash(const QByteArray& utf8)
{
    return QCryptographicHash::hash(utf8, QCryptographicHash::Sha256);
}

OwnSentText ownSentText(const QByteArray& chatId, quint32 messageId, const QByteArray& author,
                        const QByteArray& utf8, qint64 sentSecs)
{
    OwnSentText entry;
    if (!isGroupIdBytes(chatId) || messageId == 0 || !isGroupIdBytes(author) || utf8.isEmpty()) {
        return entry;
    }
    entry.chatId = chatId;
    entry.messageId = messageId;
    entry.author = author;
    entry.sha256 = ownSentHash(utf8);
    entry.sentSecs = sentSecs < 0 ? 0 : sentSecs;
    return entry;
}

qint64 ownSentTimeMs(const OwnSentText& entry)
{
    return entry.sentSecs * 1000 + entry.messageId % 1000;
}

RelayedText classifyRelayedText(bool relayed, bool previousOwnKey, const OwnSentText* entry,
                                const QByteArray& chatId, quint32 messageId,
                                const QByteArray& author, const QByteArray& utf8)
{
    if (!relayed || !previousOwnKey) {
        return RelayedText::NotOurs;
    }
    if (entry == nullptr || !entry->isValid() || entry->chatId != chatId
        || entry->messageId != messageId || entry->author != author) {
        return RelayedText::Unproved;
    }
    return !utf8.isEmpty() && ownSentHash(utf8) == entry->sha256 ? RelayedText::Ours
                                                                 : RelayedText::Unproved;
}

OwnGroupKeys::Noted OwnGroupKeys::note(const QByteArray& chatId, const QByteArray& key)
{
    if (!isGroupIdBytes(chatId) || !isGroupIdBytes(key)) {
        return Noted::Nothing;
    }
    QVector<QByteArray>& ofGroup = keys[chatId];
    if (ofGroup.contains(key)) {
        return Noted::Nothing;
    }
    const bool first = ofGroup.isEmpty();
    ofGroup.append(key);
    while (ofGroup.size() > ownGroupKeysLimit) {
        ofGroup.removeFirst();
    }
    return first ? Noted::FirstOfGroup : Noted::Key;
}

QHash<QByteArray, QVector<QByteArray>>
OwnGroupKeys::restore(const QHash<QByteArray, QVector<QByteArray>>& kept)
{
    QHash<QByteArray, QVector<QByteArray>> notKept;
    for (auto group = keys.constBegin(); group != keys.constEnd(); ++group) {
        const QVector<QByteArray> keptKeys = kept.value(group.key());
        for (const QByteArray& key : group.value()) {
            if (!keptKeys.contains(key)) {
                notKept[group.key()].append(key);
            }
        }
    }
    for (auto group = kept.constBegin(); group != kept.constEnd(); ++group) {
        if (!isGroupIdBytes(group.key())) {
            continue;
        }
        // What the history kept is older than what this run noted already.
        QVector<QByteArray> merged;
        for (const QByteArray& key : group.value()) {
            if (isGroupIdBytes(key) && !merged.contains(key)) {
                merged.append(key);
            }
        }
        for (const QByteArray& key : keys.value(group.key())) {
            if (!merged.contains(key)) {
                merged.append(key);
            }
        }
        while (merged.size() > ownGroupKeysLimit) {
            merged.removeFirst();
        }
        if (!merged.isEmpty()) {
            keys.insert(group.key(), merged);
        }
    }
    return notKept;
}

bool OwnGroupKeys::isOwn(const QByteArray& chatId, const QByteArray& key) const
{
    return isGroupIdBytes(key) && keys.value(chatId).contains(key);
}

bool OwnGroupKeys::isPrevious(const QByteArray& chatId, const QByteArray& key,
                              const QByteArray& current) const
{
    return key != current && isOwn(chatId, key);
}

QVector<QByteArray> OwnGroupKeys::previous(const QByteArray& chatId,
                                           const QByteArray& current) const
{
    QVector<QByteArray> before = keys.value(chatId);
    before.removeAll(current);
    return before;
}

} // namespace Air
