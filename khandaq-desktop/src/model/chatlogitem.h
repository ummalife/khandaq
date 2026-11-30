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

#pragma once

#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/message.h"
#include "src/model/systemmessage.h"
#include "src/persistence/history.h"

#include <memory>

struct ChatLogMessage
{
    MessageState state;
    Message message;
    /** What happened to it after it came: an edit by its author, the reactions on it. */
    Air::EntryMarks marks;
    /**
     * KHANDAQ (30.11.2026): our text in a group: the members who confirmed it (delivery receipts,
     * Air::countConfirmer), by the hashes of their keys. One gives it its two checks.
     */
    QStringList confirmers;
};

struct ChatLogFile
{
    QDateTime timestamp;
    ToxFile file;
    /** The reactions on it. */
    Air::EntryMarks marks;
};

class ChatLogItem
{
private:
    using ContentPtr = std::unique_ptr<void, void (*)(void*)>;

public:
    enum class ContentType
    {
        message,
        fileTransfer,
        systemMessage,
    };

    ChatLogItem(ToxPk sender_, const QString& displayName_, ChatLogFile file_);
    ChatLogItem(ToxPk sender_, const QString& displayName_, ChatLogMessage message_);
    ChatLogItem(SystemMessage message);
    const ToxPk& getSender() const;
    ContentType getContentType() const;
    ChatLogFile& getContentAsFile();
    const ChatLogFile& getContentAsFile() const;
    ChatLogMessage& getContentAsMessage();
    const ChatLogMessage& getContentAsMessage() const;
    SystemMessage& getContentAsSystemMessage();
    const SystemMessage& getContentAsSystemMessage() const;
    QDateTime getTimestamp() const;
    void setDisplayName(QString name);
    const QString& getDisplayName() const;
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): nothing proved who wrote this message: a member
     * relayed it from the history of the group, and its author sent no copy of it. It shows
     * "Author not confirmed" in place of their name, tone and menu, and a reply to it names nobody.
     */
    bool isAuthorUnconfirmed() const;
    void setAuthorUnconfirmed(bool unconfirmed);

private:
    ChatLogItem(ToxPk sender, const QString &displayName_, ContentType contentType, ContentPtr content);
    QString shownAuthorName(const QString& name) const;

    ToxPk sender;
    QString displayName;
    ContentType contentType;

    ContentPtr content;
    bool authorUnconfirmed = false;
};
