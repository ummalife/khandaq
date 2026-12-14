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

#include "src/core/icorefriendmessagesender.h"
#include "src/model/friend.h"
#include "src/model/imessagedispatcher.h"
#include "src/model/message.h"
#include "src/persistence/offlinemsgengine.h"

#include <QObject>
#include <QSet>
#include <QString>

#include <cstdint>
#include <functional>

/**
 * @brief How long a sent message waits for its delivery receipt, and how many times it is sent
 * again while the friend stays online, before it is reported as not sent.
 */
struct FriendMessageRetryPolicy
{
    int receiptTimeoutMs = 20000;
    int maxRetries = 5;
    int retryBaseMs = 2000;
    int retryMaxMs = 30000;
};

class FriendMessageDispatcher : public IMessageDispatcher
{
    Q_OBJECT
public:
    FriendMessageDispatcher(Friend& f, MessageProcessor processor,
                            ICoreFriendMessageSender& messageSender, ICoreExtPacketAllocator& coreExt,
                            FriendMessageRetryPolicy retryPolicy = FriendMessageRetryPolicy());

    std::pair<DispatchedMessageId, DispatchedMessageId> sendMessage(bool isAction,
                                                                    const QString& content) override;

    std::pair<DispatchedMessageId, DispatchedMessageId> sendExtendedMessage(const QString& content, ExtensionSet extensions) override;
    bool cancelMessage(DispatchedMessageId id) override;
    /** KHANDAQ (parity MSG-03): it waits unsent while the friend or our own node is offline. */
    bool isWaiting(DispatchedMessageId id) override;
    bool changeWaiting(DispatchedMessageId id, const QString& content) override;
    std::pair<DispatchedMessageId, DispatchedMessageId> resendMessage(const Message& message) override;
    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendAlbumCaption(const QString& content, const QByteArray& captionId,
                     const QByteArray& lastItemId) override;
    /**
     * msgV3Id: the id the text came with (Core::friendMessageReceived), or empty. KHANDAQ (inbox
     * #198): msgV3Time, the time its trailer says it was sent, in seconds since 1970; 0 for none.
     */
    void onMessageReceived(bool isAction, const QString& content,
                           const QByteArray& msgV3Id = QByteArray(), quint32 msgV3Time = 0);
    void onReceiptReceived(ReceiptNum receipt);
    void onExtMessageReceived(const QString& content);
    void onExtReceiptReceived(uint64_t receiptId);
    /**
     * KHANDAQ (UX-1, 03.12.2026): our own node is online or not, as toxcore says
     * (tox_self_get_connection_status, Core::connected and Core::disconnected); online until said
     * otherwise. While it is not, a message waits on this device as one to a friend who is
     * offline does: toxcore counts the friend online for up to 32 s after the network goes
     * (FRIEND_CONNECTION_TIMEOUT), and took it for nobody. Once the node is back with the friend
     * online, what waits goes, in order.
     */
    void setSelfOnline(bool online);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 2): what goes to the person right before
     * each send of a text, on the same connection: the end of a text written under the timer.
     */
    void setBeforeSend(std::function<void(const Message& message)> before);
    /**
     * KHANDAQ (NOT-03, docs/WAKE.md W1): the time of the newest message of ours that waits for the
     * person, unsent or without its receipt (ms since 1970), 0 when none does.
     */
    qint64 newestWaitingMs();

signals:
    /** KHANDAQ (NOT-03): a message of ours began to wait for the person (or for our own node). */
    void messageWaits();

private slots:
    void onFriendOnlineOfflineChanged(const ToxPk& friendPk, bool isOnline);

private:
    std::function<void(const Message& message)> beforeSend;
    void sendProcessedMessage(Message const& message,
                              OfflineMsgEngine::CompletionFn onOfflineMsgComplete, uint64_t tag,
                              int attempt = 0);
    void sendExtendedProcessedMessage(Message const& message,
                                      OfflineMsgEngine::CompletionFn onOfflineMsgComplete,
                                      uint64_t tag);
    void sendCoreProcessedMessage(Message const& message,
                                  OfflineMsgEngine::CompletionFn onOfflineMsgComplete, uint64_t tag,
                                  int attempt);
    void scheduleMessageRetry(Message const& message,
                              OfflineMsgEngine::CompletionFn onOfflineMsgComplete, uint64_t tag,
                              int attempt);
    OfflineMsgEngine::CompletionFn getCompletionFn(DispatchedMessageId messageId);
    OfflineMsgEngine::CompletionFn wrapWithReceiptTimeout(Message const& message,
                                                          OfflineMsgEngine::CompletionFn inner,
                                                          const char* sendKind, uint64_t receiptId,
                                                          uint64_t tag, int attempt, bool isExtended);
    static uint64_t tagOf(DispatchedMessageId messageId);
    /** Whether a message goes now: our own node and the friend are online. */
    bool reachable() const;
    /** Sends again what waits, unsent or without its receipt, as at a reconnect. */
    void resendWaiting();
    void stampParts(std::vector<Message>& parts);
    std::pair<DispatchedMessageId, DispatchedMessageId> dispatchParts(const std::vector<Message>& parts);

    Friend& f;
    ICoreExtPacketAllocator& coreExtPacketAllocator;
    DispatchedMessageId nextMessageId = DispatchedMessageId(0);

    ICoreFriendMessageSender& messageSender;
    OfflineMsgEngine offlineMsgEngine;
    MessageProcessor processor;
    FriendMessageRetryPolicy retryPolicy;
    /** Engine tags of the messages taken back with cancelMessage(). */
    QSet<quint64> cancelledTags;
    /** KHANDAQ (UX-1, 03.12.2026): whether our own node is online (setSelfOnline). */
    bool selfOnline = true;
    /**
     * KHANDAQ (0.2.57): the time the last text went with, in milliseconds since 1970, for the next
     * (MsgV3::sentMsAfter); 0 before the first. Kept for this launch only, as the phones keep theirs.
     */
    qint64 lastSentMs = 0;
};
