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

#include "friendmessagedispatcher.h"
#include "src/core/msgv3.h"
#include "src/persistence/settings.h"
#include "src/model/status.h"

#include <QTimer>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <memory>

namespace {
/** Outgoing friend messages use the Tox core path for reliable cross-client delivery. */
ExtensionSet coreOnlyExtensions(ExtensionSet extensions)
{
    extensions[ExtensionType::messages] = false;
    return extensions;
}
}

FriendMessageDispatcher::FriendMessageDispatcher(Friend& f_, MessageProcessor processor_,
                                                 ICoreFriendMessageSender& messageSender_,
                                                 ICoreExtPacketAllocator& coreExtPacketAllocator_,
                                                 FriendMessageRetryPolicy retryPolicy_)
    : f(f_)
    , coreExtPacketAllocator(coreExtPacketAllocator_)
    , messageSender(messageSender_)
    , processor(std::move(processor_))
    , retryPolicy(retryPolicy_)
{
    connect(&f, &Friend::onlineOfflineChanged, this, &FriendMessageDispatcher::onFriendOnlineOfflineChanged);
}

/**
 * @see IMessageDispatcher::sendMessage
 */
std::pair<DispatchedMessageId, DispatchedMessageId>
FriendMessageDispatcher::sendMessage(bool isAction, const QString& content)
{
    auto parts = processor.processOutgoingMessage(isAction, content,
                                                  coreOnlyExtensions(f.getSupportedExtensions()));
    stampParts(parts);
    return dispatchParts(parts);
}

/**
 * @see IMessageDispatcher::sendExtendedMessage
 */
std::pair<DispatchedMessageId, DispatchedMessageId>
FriendMessageDispatcher::sendExtendedMessage(const QString& content, ExtensionSet extensions)
{
    auto parts = processor.processOutgoingMessage(false, content, coreOnlyExtensions(extensions));
    stampParts(parts);
    return dispatchParts(parts);
}

/**
 * @see IMessageDispatcher::sendAlbumCaption
 * @note KHANDAQ (30.11.2026): the caption keeps its tag as its id in its row, so that a resend
 * (resendMessage) goes with it again. One that no longer fits one message goes as words of their
 * own, each part with an id of its own.
 */
std::pair<DispatchedMessageId, DispatchedMessageId>
FriendMessageDispatcher::sendAlbumCaption(const QString& content, const QByteArray& captionId,
                                          const QByteArray& lastItemId)
{
    std::ignore = lastItemId;
    auto parts = processor.processOutgoingMessage(false, content,
                                                  coreOnlyExtensions(f.getSupportedExtensions()));
    stampParts(parts);
    if (parts.size() == 1 && captionId.size() == MsgV3::idLength) {
        parts.front().wireId = captionId;
    }
    return dispatchParts(parts);
}

/**
 * @see IMessageDispatcher::resendMessage
 * @note A message without an id, one queued before 0.2.57, goes again as it would have then: as a
 * plain text, never with an id that the next launch would not know.
 */
std::pair<DispatchedMessageId, DispatchedMessageId>
FriendMessageDispatcher::resendMessage(const Message& message)
{
    const ExtensionSet extensions =
        message.extensionSet.none() ? f.getSupportedExtensions() : message.extensionSet;
    auto parts = processor.processOutgoingMessage(message.isAction, message.content,
                                                  coreOnlyExtensions(extensions));
    if (parts.size() != 1) {
        // It no longer fits one message: its parts go as new messages.
        return IMessageDispatcher::resendMessage(message);
    }

    Message& part = parts.front();
    part.wireId = message.wireId;
    if (message.timestamp.isValid()) {
        part.timestamp = message.timestamp;
        lastSentMs = std::max(lastSentMs, message.timestamp.toMSecsSinceEpoch());
    } else {
        lastSentMs = MsgV3::sentMsAfter(lastSentMs, QDateTime::currentMSecsSinceEpoch());
        part.timestamp = QDateTime::fromMSecsSinceEpoch(lastSentMs);
    }
    return dispatchParts(parts);
}

/**
 * @brief KHANDAQ (0.2.57): gives every part a msgV3 id of its own and the time it goes with: the
 * first in a later second than the text before it (MsgV3::sentMsAfter), every further part a second
 * after the one before, as the phones stamp theirs (DirectTextStamps, MessageSplitter.PART_GAP_MS).
 * A read receipt marks every message up to the time of the one it names, so no two may share one.
 */
void FriendMessageDispatcher::stampParts(std::vector<Message>& parts)
{
    qint64 sentMs = MsgV3::sentMsAfter(lastSentMs, QDateTime::currentMSecsSinceEpoch());
    for (auto& part : parts) {
        part.wireId = MsgV3::newId();
        part.timestamp = QDateTime::fromMSecsSinceEpoch(sentMs);
        lastSentMs = sentMs;
        sentMs += MsgV3::partGapMs;
    }
}

std::pair<DispatchedMessageId, DispatchedMessageId>
FriendMessageDispatcher::dispatchParts(const std::vector<Message>& parts)
{
    const auto firstId = nextMessageId;
    auto lastId = nextMessageId;
    for (const auto& message : parts) {
        auto messageId = nextMessageId++;
        lastId = messageId;

        auto onOfflineMsgComplete = getCompletionFn(messageId);
        sendProcessedMessage(message, onOfflineMsgComplete, tagOf(messageId));

        emit messageSent(messageId, message);
    }
    return std::make_pair(firstId, lastId);
}

/**
 * @see IMessageDispatcher::cancelMessage
 * @note A message already handed to toxcore may still reach the friend; it is only no longer sent
 * again, and its receipt is ignored.
 */
bool FriendMessageDispatcher::cancelMessage(DispatchedMessageId id)
{
    const auto tag = tagOf(id);
    cancelledTags.insert(tag);
    offlineMsgEngine.removeMessage(tag);
    return true;
}

bool FriendMessageDispatcher::isWaiting(DispatchedMessageId id)
{
    return offlineMsgEngine.isUnsent(tagOf(id));
}

bool FriendMessageDispatcher::changeWaiting(DispatchedMessageId id, const QString& content)
{
    if (!offlineMsgEngine.isUnsent(tagOf(id))) {
        return false;
    }
    // The text of one message, as processOutgoingMessage would make it now.
    const auto parts = processor.processOutgoingMessage(
        false, content, coreOnlyExtensions(f.getSupportedExtensions()));
    return parts.size() == 1 && offlineMsgEngine.changeUnsent(tagOf(id), parts.front().content);
}

/**
 * @brief The tag of a message in the offline message engine: never 0, which the engine keeps for
 * untagged messages.
 */
uint64_t FriendMessageDispatcher::tagOf(DispatchedMessageId messageId)
{
    return static_cast<uint64_t>(messageId.get()) + 1;
}

/**
 * @brief Handles received message from toxcore
 * @param[in] isAction True if action message
 * @param[in] content Unprocessed toxcore message
 */
void FriendMessageDispatcher::onMessageReceived(bool isAction, const QString& content,
                                                const QByteArray& msgV3Id, quint32 msgV3Time)
{
    Message message = processor.processIncomingCoreMessage(isAction, content);
    message.wireId = msgV3Id;
    // KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): when it says it was sent.
    if (msgV3Time > 0) {
        message.sentAt = QDateTime::fromSecsSinceEpoch(static_cast<qint64>(msgV3Time));
    }
    emit messageReceived(f.getPublicKey(), message);
}

/**
 * @brief Handles received receipt from toxcore
 * @param[in] receipt receipt id
 */
void FriendMessageDispatcher::onReceiptReceived(ReceiptNum receipt)
{
    qDebug() << "FriendMessageDispatcher: core read receipt" << receipt.get()
             << "friend" << f.getPublicKey().toString();
    offlineMsgEngine.onReceiptReceived(receipt);
}

void FriendMessageDispatcher::onExtMessageReceived(const QString& content)
{
    auto message = processor.processIncomingExtMessage(content);
    emit messageReceived(f.getPublicKey(), message);
}

void FriendMessageDispatcher::onExtReceiptReceived(uint64_t receiptId)
{
    qDebug() << "FriendMessageDispatcher: extended read receipt" << receiptId
             << "friend" << f.getPublicKey().toString();
    offlineMsgEngine.onExtendedReceiptReceived(ExtendedReceiptNum(receiptId));
}

/**
 * @brief Handles status change for friend
 * @note Parameters just to fit slot api
 */
void FriendMessageDispatcher::onFriendOnlineOfflineChanged(const ToxPk& friendPk, bool isOnline)
{
    std::ignore = friendPk;
    if (isOnline && selfOnline) {
        resendWaiting();
    }
}

void FriendMessageDispatcher::setSelfOnline(bool online)
{
    const bool back = online && !selfOnline;
    selfOnline = online;
    if (back && Status::isOnline(f.getStatus())) {
        // The friend stayed online for toxcore while our node was away: no reconnect of theirs
        // sends what waited.
        resendWaiting();
    }
}

qint64 FriendMessageDispatcher::newestWaitingMs()
{
    return offlineMsgEngine.newestWaitingMs();
}

void FriendMessageDispatcher::setBeforeSend(std::function<void(const Message& message)> before)
{
    beforeSend = std::move(before);
}

bool FriendMessageDispatcher::reachable() const
{
    return selfOnline && Status::isOnline(f.getStatus());
}

void FriendMessageDispatcher::resendWaiting()
{
    auto messagesToResend = offlineMsgEngine.removeAllMessages();
    for (auto const& message : messagesToResend) {
        sendProcessedMessage(message.message, message.callback, message.tag);
    }
}


/**
 * @param attempt How many times this message was already sent again after a missing receipt while
 * the friend stayed online; a reconnect starts the count from zero.
 */
void FriendMessageDispatcher::sendProcessedMessage(Message const& message,
                                                   OfflineMsgEngine::CompletionFn onOfflineMsgComplete,
                                                   uint64_t tag, int attempt)
{
    if (cancelledTags.contains(tag)) {
        return;
    }

    if (!reachable()) {
        offlineMsgEngine.addUnsentMessage(message, onOfflineMsgComplete, tag);
        emit messageWaits();
        return;
    }

    Q_UNUSED(coreExtPacketAllocator);
    sendCoreProcessedMessage(message, onOfflineMsgComplete, tag, attempt);
}


void FriendMessageDispatcher::sendExtendedProcessedMessage(
    Message const& message, OfflineMsgEngine::CompletionFn onOfflineMsgComplete, uint64_t tag)
{
    assert(!message.isAction); // Actions not supported with extensions

    if ((f.getSupportedExtensions() & message.extensionSet) != message.extensionSet) {
        onOfflineMsgComplete(false);
        return;
    }

    const auto friendId = f.getId();
    auto packet = coreExtPacketAllocator.getPacket(friendId);

    const uint64_t rawReceipt = packet->addExtendedMessage(message.content);
    if (rawReceipt == UINT64_MAX) {
        offlineMsgEngine.addUnsentMessage(message, onOfflineMsgComplete, tag);
        return;
    }

    const ExtendedReceiptNum receipt(rawReceipt);
    const auto messageSent = packet->send();

    if (messageSent) {
        offlineMsgEngine.addSentExtendedMessage(receipt, message,
                                                wrapWithReceiptTimeout(message, onOfflineMsgComplete,
                                                                       "extended", receipt.get(),
                                                                       tag, 0, true),
                                                tag);
    } else {
        offlineMsgEngine.addUnsentMessage(message, onOfflineMsgComplete, tag);
    }
}

/**
 * @brief Sends a message again after its receipt did not come, or reports it as not sent once the
 * retries are used up. A message reported as not sent leaves the queue: sending it again is up to
 * the user.
 * @param attempt Number of the retry to schedule, starting from 1.
 */
void FriendMessageDispatcher::scheduleMessageRetry(Message const& message,
                                                   OfflineMsgEngine::CompletionFn onOfflineMsgComplete,
                                                   uint64_t tag, int attempt)
{
    if (attempt > retryPolicy.maxRetries) {
        qWarning() << "FriendMessageDispatcher: no receipt after" << retryPolicy.maxRetries
                   << "retries, reporting the message as not sent; friend"
                   << f.getPublicKey().toString();
        onOfflineMsgComplete(false);
        return;
    }

    const int shift = qBound(0, attempt - 1, 16);
    const qint64 delayMs = qMin(static_cast<qint64>(retryPolicy.retryBaseMs) << shift,
                                static_cast<qint64>(retryPolicy.retryMaxMs));
    QTimer::singleShot(static_cast<int>(delayMs), this,
                       [this, message, onOfflineMsgComplete, tag, attempt]() {
                           sendProcessedMessage(message, onOfflineMsgComplete, tag, attempt);
                       });
}

void FriendMessageDispatcher::sendCoreProcessedMessage(Message const& message,
                                                       OfflineMsgEngine::CompletionFn onOfflineMsgComplete,
                                                       uint64_t tag, int attempt)
{
    auto receipt = ReceiptNum();

    uint32_t friendId = f.getId();

    auto sendFn = message.isAction ? std::mem_fn(&ICoreFriendMessageSender::sendAction)
                                   : std::mem_fn(&ICoreFriendMessageSender::sendMessage);

    if (beforeSend) {
        beforeSend(message);
    }
    // The same id and time on every send of the message: a receipt that did not come, a reconnect
    // or a later launch sends it again as itself, and the friend keeps one copy.
    const auto messageSent =
        sendFn(messageSender, friendId, message.content, message.wireId,
               static_cast<quint32>(message.timestamp.toSecsSinceEpoch()), receipt);

    if (messageSent) {
        offlineMsgEngine.addSentCoreMessage(receipt, message,
                                            wrapWithReceiptTimeout(message, onOfflineMsgComplete,
                                                                   "core", receipt.get(), tag,
                                                                   attempt, false),
                                            tag);
    } else {
        offlineMsgEngine.addUnsentMessage(message, onOfflineMsgComplete, tag);
        emit messageWaits();
    }
}

/**
 * @brief Wraps the completion of a sent message so that it runs once, and starts the wait for the
 * receipt of this send.
 */
OfflineMsgEngine::CompletionFn FriendMessageDispatcher::wrapWithReceiptTimeout(
    Message const& message, OfflineMsgEngine::CompletionFn inner, const char* sendKind,
    uint64_t receiptId, uint64_t tag, int attempt, bool isExtended)
{
    const QString friendPk = f.getPublicKey().toString();
    auto finished = std::make_shared<std::atomic<bool>>(false);

    QTimer::singleShot(retryPolicy.receiptTimeoutMs, this,
                       [this, message, inner, finished, friendPk, sendKind, receiptId, tag, attempt,
                        isExtended]() {
                           if (finished->load() || cancelledTags.contains(tag)) {
                               return;
                           }

                           if (!reachable()) {
                               // The engine keeps waiting for this receipt; the reconnect sends
                               // the message again under a new receipt, with a wait of its own.
                               return;
                           }

                           const bool wasWaiting =
                               isExtended
                                   ? offlineMsgEngine.abandonExtendedMessage(
                                         ExtendedReceiptNum(receiptId))
                                   : offlineMsgEngine.abandonCoreMessage(ReceiptNum(receiptId));
                           if (!wasWaiting) {
                               // A reconnect already sent the message again, and that send is
                               // waited for on its own; retrying here would send it twice.
                               return;
                           }

                           qInfo() << "FriendMessageDispatcher: receipt timeout" << sendKind
                                   << "receipt" << receiptId << "friend" << friendPk << "attempt"
                                   << attempt;

                           scheduleMessageRetry(message, inner, tag, attempt + 1);
                       });

    return [inner, finished, friendPk, sendKind, receiptId](bool success) {
        if (finished->exchange(true)) {
            return;
        }

        if (success) {
            qDebug() << "FriendMessageDispatcher: delivery confirmed" << sendKind << "receipt"
                     << receiptId << "friend" << friendPk;
        }

        inner(success);
    };
}

OfflineMsgEngine::CompletionFn FriendMessageDispatcher::getCompletionFn(DispatchedMessageId messageId)
{
    return [this, messageId](bool success) {
        if (cancelledTags.contains(tagOf(messageId))) {
            return;
        }

        if (success) {
            emit messageComplete(messageId);
        } else {
            // Outgoing messages take the core path only, so the one way to fail after the offline
            // message engine took the message is a receipt that never came. The reason is not
            // read back from the history, so the existing generic value is stored.
            emit messageBroken(messageId, BrokenMessageReason::unknown);
        }
    };
}
