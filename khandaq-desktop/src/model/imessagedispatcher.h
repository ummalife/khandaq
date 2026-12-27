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

#include "src/model/friend.h"
#include "src/model/message.h"
#include "src/model/brokenmessagereason.h"
#include "src/model/air/airownsent.h"

#include <QObject>
#include <QString>

#include <cstdint>
#include <tuple>

using DispatchedMessageId = NamedType<size_t, struct SentMessageIdTag, Orderable, Incrementable>;
Q_DECLARE_METATYPE(DispatchedMessageId)

class IMessageDispatcher : public QObject
{
    Q_OBJECT
public:
    virtual ~IMessageDispatcher() = default;

    /**
     * @brief Sends message to associated chat
     * @param[in] isAction True if is action message
     * @param[in] content Message content
     * @return Pair of first and last dispatched message IDs
     */
    virtual std::pair<DispatchedMessageId, DispatchedMessageId>
    sendMessage(bool isAction, const QString& content) = 0;

    /**
     * @brief Sends message to associated chat ensuring that extensions are available
     * @param[in] content Message content
     * @param[in] extensions extensions required for given message
     * @return Pair of first and last dispatched message IDs
     * @note If the provided extensions are not supported the message will be flagged
     *       as broken
     */
    virtual std::pair<DispatchedMessageId, DispatchedMessageId>
    sendExtendedMessage(const QString& content, ExtensionSet extensions) = 0;

    /**
     * @brief KHANDAQ (inbox #44, #47): sends the words of a Send that took files, their caption,
     * after the offer of the last of them, fileId, which goes later. By default at once, as
     * sendMessage: only a group sends the offer of a file later (GroupMessageDispatcher).
     * @param[in] isAction True if is action message
     * @param[in] content Message content
     * @param[in] fileId The id of the file the words go after, in its packets
     * @return Pair of first and last dispatched message IDs
     */
    virtual std::pair<DispatchedMessageId, DispatchedMessageId>
    sendCaption(bool isAction, const QString& content, const QByteArray& fileId)
    {
        std::ignore = fileId;
        return sendMessage(isAction, content);
    }

    /**
     * @brief KHANDAQ (30.11.2026): the caption of an album (DESIGN-media-albums.md 2.3, 2.5). To a
     * person it goes as a text whose msgV3 id is captionId, the caption's tag; in a group, which
     * gives a text no id of its sender, after the offer of its last item, lastItemId, as
     * sendCaption sends the words after a file.
     * @param[in] content The caption, which fits one message (Air::Album::captionFits)
     * @param[in] captionId The 32 bytes of the caption's tag
     * @param[in] lastItemId The id of the album's item count minus 1, in its packets
     * @return Pair of first and last dispatched message IDs
     */
    virtual std::pair<DispatchedMessageId, DispatchedMessageId>
    sendAlbumCaption(const QString& content, const QByteArray& captionId,
                     const QByteArray& lastItemId)
    {
        std::ignore = captionId;
        return sendCaption(false, content, lastItemId);
    }

    /**
     * @brief Takes back a message that has not been delivered yet: it is not sent again, and
     * neither messageComplete nor messageBroken is emitted for it.
     * @param[in] id Id of a message this dispatcher sent
     * @return False if this dispatcher keeps no queue to take messages back from
     */
    virtual bool cancelMessage(DispatchedMessageId id)
    {
        std::ignore = id;
        return false;
    }

    /**
     * @brief KHANDAQ (parity MSG-03, X-9 3.1): whether a message this dispatcher sent waits here
     * and was never handed to the network. False by default.
     */
    virtual bool isWaiting(DispatchedMessageId id)
    {
        std::ignore = id;
        return false;
    }

    /**
     * @brief KHANDAQ (parity MSG-03): a message that waits (isWaiting) goes with content, the
     * whole text it is to carry, instead of its own: nothing of it went, so nothing more goes.
     * False, and nothing changes, for one that does not wait or would no longer go as one message.
     */
    virtual bool changeWaiting(DispatchedMessageId id, const QString& content)
    {
        std::ignore = id;
        std::ignore = content;
        return false;
    }

    /**
     * @brief KHANDAQ (0.2.57): sends one of our messages again, a message kept in the queue from an
     * earlier launch or one sent again by hand, as the same message: with the id it had
     * (Message::wireId) and, when Message::timestamp is valid, the time it had. By default it goes
     * as a new message, for a dispatcher that gives its messages no ids.
     * @param[in] message The message as it was sent: its words, without the action prefix
     * @return Pair of first and last dispatched message IDs
     */
    virtual std::pair<DispatchedMessageId, DispatchedMessageId> resendMessage(const Message& message)
    {
        return message.extensionSet.none()
                   ? sendMessage(message.isAction, message.content)
                   : sendExtendedMessage(message.content, message.extensionSet);
    }

    /**
     * @brief KHANDAQ (inbox #137, 04.12.2026): the key the group knows us by now, which the history
     * keeps with our own texts and files there as their author's (History::FirstHandMark). Empty
     * by default: a person's chat, or a key nothing knows.
     */
    virtual ToxPk groupSelfKey() const
    {
        return ToxPk();
    }

    /**
     * @brief KHANDAQ (27.12.2026): the time a new entry of a file takes, one that came
     * (ChatHistory::onFileUpdated) or one of ours that goes now (GroupChatForm): the next stamp of
     * the chat, as a message takes it, so that it stands after every entry made before it. Now by
     * default, for a chat that stands its entries as they came, not by their time.
     */
    virtual QDateTime nextEntryTime()
    {
        return QDateTime::currentDateTime();
    }

signals:
    /**
     * @brief Emitted when a message is received and processed
     */
    void messageReceived(const ToxPk& sender, const Message& message);

    /**
     * @brief KHANDAQ (0.2.63): a message of the history of a group that a member relayed instead
     * of its author, processed, with the time it was written. Nothing vouches for the author it
     * names (K-01), so it alerts nobody: nothing that alerts listens here.
     * KHANDAQ (K-01, 29.11.2026, inbox #72): authorProved when the author relayed it themselves
     * (Air::relayProvesAuthor); otherwise it shows "Author not confirmed".
     */
    void messageSynced(const ToxPk& sender, const Message& message, bool authorProved);

    /**
     * @brief KHANDAQ (inbox #74): a text a member relayed from the history of a group under a key
     * we had in it before the one we have now (Core::groupSyncedOwnTextReceived), processed, with
     * the time it names: ours when the ledger of what we sent proves it, nobody's otherwise
     * (ChatHistory::onOwnTextSynced). words: its bytes as the packet carried them; messageId: the
     * id the group gave it. Nothing that alerts listens here.
     */
    void ownTextSynced(const ToxPk& author, const Message& message, const QByteArray& words,
                       uint32_t messageId);

    /**
     * @brief KHANDAQ (inbox #74): toxcore took a text of ours, each part of a long one on its own:
     * what the ledger of the texts we sent keeps of it (Air::OwnSentText).
     */
    void textWent(const Air::OwnSentText& entry);

    /**
     * @brief Emitted when a message is processed and sent
     * @param id message id for completion
     * @param message sent message
     */
    void messageSent(DispatchedMessageId id, const Message& message);

    /**
     * @brief Emitted when a receiver report is received from the associated chat
     * @param id Id of message that is completed
     */
    void messageComplete(DispatchedMessageId id);

    void messageBroken(DispatchedMessageId id, BrokenMessageReason reason);

    /**
     * @brief Emitted when a message that waited goes, with the id its chat gave it then, right
     * before it completes: what the others' edits, deletions and reactions of it point at
     * @param id Id of the message (messageSent, which had no wireId for it)
     * @param wireId The id, as Message::wireId holds it
     */
    void messageWireIdAssigned(DispatchedMessageId id, const QByteArray& wireId);

    /**
     * @brief KHANDAQ (30.11.2026): a member of a group got a text with this id: a delivery
     * receipt (GroupMessageDispatcher::onDeliveryReceipt). It counts on one of ours only
     * @param member The key the group knows the member by
     * @param wireId The id, as Message::wireId holds it
     */
    void messageConfirmed(const ToxPk& member, const QByteArray& wireId);
};
