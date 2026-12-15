/*
    Copyright © 2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "chatlogitem.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/names/namerules.h"

#include <cassert>

QDateTime shownTime(const ChatLogFile& file)
{
    if (file.file.direction != ToxFile::RECEIVING || !file.file.sentTime.isValid()
        || !file.timestamp.isValid()) {
        return file.timestamp;
    }
    const qint64 sentMs = file.file.sentTime.toMSecsSinceEpoch();
    return QDateTime::fromMSecsSinceEpoch(
        Air::shownTimeMs(false, sentMs, file.timestamp.toMSecsSinceEpoch()));
}

QDateTime datedTime(const ChatLogItem& item)
{
    return item.getContentType() == ChatLogItem::ContentType::fileTransfer
               ? shownTime(item.getContentAsFile())
               : item.getTimestamp();
}

namespace {

/**
 * Helper template to get the correct deleter function for our type erased unique_ptr
 */
template <typename T>
struct ChatLogItemDeleter
{
    static void doDelete(void* ptr)
    {
        delete static_cast<T*>(ptr);
    }
};
} // namespace

ChatLogItem::ChatLogItem(ToxPk sender_, const QString& displayName_, ChatLogFile file_)
    : ChatLogItem(std::move(sender_), displayName_, ContentType::fileTransfer,
                  ContentPtr(new ChatLogFile(std::move(file_)),
                             ChatLogItemDeleter<ChatLogFile>::doDelete))
{}

ChatLogItem::ChatLogItem(ToxPk sender_, const QString& displayName_, ChatLogMessage message_)
    : ChatLogItem(sender_, displayName_, ContentType::message,
                  ContentPtr(new ChatLogMessage(std::move(message_)),
                             ChatLogItemDeleter<ChatLogMessage>::doDelete))
{}

ChatLogItem::ChatLogItem(SystemMessage systemMessage)
    : contentType(ContentType::systemMessage)
    , content(new SystemMessage(std::move(systemMessage)), ChatLogItemDeleter<SystemMessage>::doDelete)
{}

ChatLogItem::ChatLogItem(ToxPk sender_, const QString& displayName_, ContentType contentType_, ContentPtr content_)
    : sender(std::move(sender_))
    , displayName(shownAuthorName(displayName_))
    , contentType(contentType_)
    , content(std::move(content_))
{}

QString ChatLogItem::shownAuthorName(const QString& name) const
{
    // KHANDAQ (names, 30.11.2026): whoever gives the name (the history, as any older version
    // kept it, or the list of a group), every view of the item shows it cleaned (NAMES.md §5.3).
    return Names::keptName(name, sender.isEmpty() ? QString() : sender.toString(),
                           Names::Role::Member);
}

const ToxPk& ChatLogItem::getSender() const
{
    return sender;
}

ChatLogItem::ContentType ChatLogItem::getContentType() const
{
    return contentType;
}

ChatLogFile& ChatLogItem::getContentAsFile()
{
    assert(contentType == ContentType::fileTransfer);
    return *static_cast<ChatLogFile*>(content.get());
}

const ChatLogFile& ChatLogItem::getContentAsFile() const
{
    assert(contentType == ContentType::fileTransfer);
    return *static_cast<ChatLogFile*>(content.get());
}

ChatLogMessage& ChatLogItem::getContentAsMessage()
{
    assert(contentType == ContentType::message);
    return *static_cast<ChatLogMessage*>(content.get());
}

const ChatLogMessage& ChatLogItem::getContentAsMessage() const
{
    assert(contentType == ContentType::message);
    return *static_cast<ChatLogMessage*>(content.get());
}

SystemMessage& ChatLogItem::getContentAsSystemMessage()
{
    assert(contentType == ContentType::systemMessage);
    return *static_cast<SystemMessage*>(content.get());
}

const SystemMessage& ChatLogItem::getContentAsSystemMessage() const
{
    assert(contentType == ContentType::systemMessage);
    return *static_cast<SystemMessage*>(content.get());
}


QDateTime ChatLogItem::getTimestamp() const
{
    switch (contentType) {
    case ChatLogItem::ContentType::message: {
        const auto& message = getContentAsMessage();
        return message.message.timestamp;
    }
    case ChatLogItem::ContentType::fileTransfer: {
        const auto& file = getContentAsFile();
        return file.timestamp;
    }
    case ChatLogItem::ContentType::systemMessage: {
        const auto& systemMessage = getContentAsSystemMessage();
        return systemMessage.timestamp;
    }
    }

    assert(false);
    return QDateTime();
}

void ChatLogItem::setDisplayName(QString name)
{
    displayName = shownAuthorName(name);
}

bool ChatLogItem::isAuthorUnconfirmed() const
{
    return authorUnconfirmed;
}

void ChatLogItem::setAuthorUnconfirmed(bool unconfirmed)
{
    authorUnconfirmed = unconfirmed;
}

const QString& ChatLogItem::getDisplayName() const
{
    return displayName;
}
