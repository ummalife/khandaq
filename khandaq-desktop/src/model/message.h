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

#include "src/core/coreext.h"
#include "src/core/extension.h"

#include <QByteArray>
#include <QDateTime>
#include <QRegularExpression>
#include <QString>

#include <functional>
#include <vector>

class Friend;
class CoreExt;

// NOTE: This could be extended in the future to handle all text processing (see
// ChatMessage::createChatMessage)
enum class MessageMetadataType
{
    selfMention,
};

// May need to be extended in the future to have a more varianty type (imagine
// if we wanted to add message replies and shoved a reply id in here)
struct MessageMetadata
{
    MessageMetadataType type;
    // Indicates start position within a Message::content
    size_t start;
    // Indicates end position within a Message::content
    size_t end;
};

struct Message
{
    bool isAction;
    QString content;
    QDateTime timestamp;
    ExtensionSet extensionSet;
    std::vector<MessageMetadata> metadata;
    /**
     * What the edits, deletions and reactions of the message point at (stage 3, item 10). In a
     * group: the id toxcore gave it, 4 bytes big-endian, which the history does not keep (the entry
     * store does). KHANDAQ (0.2.57) between two people: the 32-byte msgV3 id of a text
     * (src/core/msgv3.h), which read receipts point at too; the history keeps it. Empty for any
     * other message, and for a text that came, or was queued, without one.
     */
    QByteArray wireId;
    /**
     * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): when a text of a person says
     * it was sent, the time of its msgV3 trailer, which the history keeps (text_messages.sent_at);
     * invalid for any other message, ours too.
     */
    QDateTime sentAt;
};

namespace Air {
/**
 * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): the one moment a message is
 * dated by: ours when we sent it (sentMs); another's when it says it was sent (sentMs), never later
 * than it came here (arrivedMs); when it came, for one that says no such time. 0 or less for a
 * time not known.
 */
qint64 shownTimeMs(bool ours, qint64 sentMs, qint64 arrivedMs);

/**
 * KHANDAQ (20.12.2026, the Linux check of 0.2.115): the times the new entries of one chat are dated
 * by, each a millisecond of its own. ChatWidget::replyLocalId names an entry by its sender and its
 * time, so two texts dated within one millisecond had one id, and the end of the one took the reply
 * to the other. next gives nowMs, or the millisecond after the last stamp while that one is not
 * earlier than nowMs; a last stamp a second or more ahead of nowMs (a clock set back) is let go, as
 * MsgV3::sentMsAfter lets one go. Not for use from two threads at once.
 */
class EntryStamps
{
public:
    qint64 next(qint64 nowMs);
    /** next of the clock setClock gave, else of the system's, as a date. */
    QDateTime nextNow();
    /** The clock nextNow reads, for the tests; an empty one is the system's. */
    void setClock(std::function<qint64()> now);

private:
    qint64 last = 0;
    std::function<qint64()> clock;
};
} // namespace Air

/**
 * KHANDAQ (inbox #198): the moment of message wherever it is shown (its bubble, the row of the
 * list of chats) and in the head of a reply to it: when a text of a person says it was sent
 * (sentAt), never later than its timestamp, when it came; its timestamp for every other message.
 */
QDateTime shownTime(const Message& message);


class MessageProcessor
{

public:
    /**
     * Parameters needed by all message processors. Used to reduce duplication
     * of expensive data looked at by all message processors
     */
    class SharedParams
    {

    public:
        SharedParams(uint64_t maxCoreMessageSize_, uint64_t maxExtendedMessageSize_)
            : maxCoreMessageSize(maxCoreMessageSize_)
            , maxExtendedMessageSize(maxExtendedMessageSize_)
        {}

        QRegularExpression getNameMention() const
        {
            return nameMention;
        }
        QRegularExpression getSanitizedNameMention() const
        {
            return sanitizedNameMention;
        }
        QRegularExpression getPublicKeyMention() const
        {
            return pubKeyMention;
        }
        void onUserNameSet(const QString& username);
        void setPublicKey(const QString& pk);

        uint64_t getMaxCoreMessageSize() const
        {
            return maxCoreMessageSize;
        }

        uint64_t getMaxExtendedMessageSize() const
        {
            return maxExtendedMessageSize;
        }

    private:
        uint64_t maxCoreMessageSize;
        uint64_t maxExtendedMessageSize;
        QRegularExpression nameMention;
        QRegularExpression sanitizedNameMention;
        QRegularExpression pubKeyMention;
    };

    MessageProcessor(const SharedParams& sharedParams_);

    std::vector<Message> processOutgoingMessage(bool isAction, const QString& content, ExtensionSet extensions);
    Message processIncomingCoreMessage(bool isAction, const QString& message);
    Message processIncomingExtMessage(const QString& content);
    /**
     * KHANDAQ (27.12.2026): the date of a new entry of this chat that is no message, a file: the
     * next stamp, as a message takes it (EntryStamps).
     */
    QDateTime nextEntryTime();
    /**
     * KHANDAQ (27.12.2026): the clock the dates of the entries of this chat read (EntryStamps),
     * for the tests; an empty one is the system's.
     */
    void setClock(std::function<qint64()> now);

    /**
     * @brief Enables mention detection in the processor
     */
    inline void enableMentions()
    {
        detectingMentions = true;
    }

    /**
     * @brief Disables mention detection in the processor
     */
    inline void disableMentions()
    {
        detectingMentions = false;
    }

private:
    bool detectingMentions = false;
    const SharedParams& sharedParams;
    /** KHANDAQ (20.12.2026): the dates of the texts of this chat, ours and those that came. */
    Air::EntryStamps stamps;
};
