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

#include "groupmessagedispatcher.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airwrittentime.h"
#include "src/model/names/namerules.h"

#include <QtCore>

#include <algorithm>

constexpr int GroupMessageDispatcher::joinGraceMs;
constexpr int GroupMessageDispatcher::joinGraceLimit;
constexpr int GroupMessageDispatcher::captionStillMs;
constexpr int GroupMessageDispatcher::captionLongestMs;

GroupMessageDispatcher::GroupMessageDispatcher(Group& g_, MessageProcessor processor_,
                                               ICoreIdHandler& idHandler_,
                                               ICoreGroupMessageSender& messageSender_, int graceMs,
                                               int stillMs, int longestMs, int settleQuietMs,
                                               int settleLongestMs)
    : group(g_)
    , processor(processor_)
    , idHandler(idHandler_)
    , messageSender(messageSender_)
    , captionLongest(longestMs)
    , nodeReturn(settleQuietMs, settleLongestMs)
{
    processor.enableMentions();
    clock.start();
    settleTimer.setSingleShot(true);
    connect(&settleTimer, &QTimer::timeout, this, &GroupMessageDispatcher::settleOrWait);
    // KHANDAQ (UX-1, 03.12.2026): the members toxcore confirms, as they come back after our node.
    connect(&group, &Group::numPeersChanged, this, &GroupMessageDispatcher::followMembers);
    graceTimer.setSingleShot(true);
    graceTimer.setInterval(graceMs);
    connect(&graceTimer, &QTimer::timeout, this, &GroupMessageDispatcher::sendWaiting);
    // KHANDAQ (inbox #44): nothing of ours moved for the still time: the captions go without
    // their file's offer.
    captionStillTimer.setSingleShot(true);
    captionStillTimer.setInterval(stillMs);
    connect(&captionStillTimer, &QTimer::timeout, this,
            [this] { releaseCaptions([](const HeldCaption&) { return true; }); });
    // A member who joins, the group that connects: what waits may go now. The texts give the
    // member the grace first, and each member who joins in it has it in full too, up to
    // joinGraceLimit graces in all. The first member who comes into a group we were alone in has
    // it from the texts written then too.
    someoneElse = group.getPeersCount() > 1;
    // Group::regeneratePeerList tells of the members who joined before it tells of the list.
    connect(&group, &Group::userJoined, this, [this] {
        // One who joins later than this would put the grace off past joinGraceLimit graces.
        const int putOffForMs = graceTimer.interval() * (joinGraceLimit - 1);
        if (graceTimer.isActive() && graceBegan.elapsed() < putOffForMs) {
            graceTimer.start();
        }
    });
    connect(&group, &Group::peerListRead, this, [this] {
        const bool came = !someoneElse && group.getPeersCount() > 1;
        someoneElse = group.getPeersCount() > 1;
        if ((came || !waiting.empty()) && !graceTimer.isActive()) {
            graceTimer.start();
            graceBegan.start();
        }
    });
}

std::pair<DispatchedMessageId, DispatchedMessageId>
GroupMessageDispatcher::sendMessage(bool isAction, QString const& content)
{
    return sendParts(isAction, content, QDateTime());
}

std::pair<DispatchedMessageId, DispatchedMessageId>
GroupMessageDispatcher::resendMessage(const Message& message)
{
    if (!message.extensionSet.none()) {
        return sendExtendedMessage(message.content, message.extensionSet);
    }
    // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a text that waited here over a
    // restart (ChatHistory::dispatchUnsentMessages) keeps when it was written, which its own row
    // says, and says it to the members once it goes. toxcore gives it an id of its own again.
    return sendParts(message.isAction, message.content, message.timestamp);
}

void GroupMessageDispatcher::setWallClock(std::function<qint64()> now)
{
    wallClock = std::move(now);
}

qint64 GroupMessageDispatcher::wallNowMs() const
{
    return wallClock ? wallClock() : QDateTime::currentMSecsSinceEpoch();
}

std::pair<DispatchedMessageId, DispatchedMessageId>
GroupMessageDispatcher::sendParts(bool isAction, const QString& content, const QDateTime& writtenAt)
{
    const auto firstMessageId = nextMessageId;
    auto lastMessageId = firstMessageId;

    // Nothing tells the texts that wait when toxcore takes them again but a change of the peer
    // list, so a new text tries them first, unless a member who just joined has the grace.
    if (!waiting.empty() && !graceTimer.isActive()) {
        sendWaiting();
    }

    using SendResult = ICoreGroupMessageSender::SendResult;
    for (auto message : processor.processOutgoingMessage(isAction, content, ExtensionSet())) {
        if (writtenAt.isValid()) {
            message.timestamp = writtenAt;
        }
        auto messageId = nextMessageId++;
        lastMessageId = messageId;
        // Behind a text that waits, the next one waits too: they go in the order written, as
        // the parts of a long text do. So does one written in the grace of a member who came.
        const SendResult result =
            waiting.empty() && !graceTimer.isActive() ? send(message) : SendResult::NotReady;

        // A group has no receipts: a text is complete once toxcore took it.
        //
        // NOTE: We could in theory keep track of our sent message and wait for
        // toxcore to send it back to us to indicate a completed message, but
        // this isn't necessarily the design of toxcore and associating the
        // received message back would be difficult.
        emit messageSent(messageId, message);
        switch (result) {
        case SendResult::Sent:
            emit messageComplete(messageId);
            emit textWentAtOnce(message);
            break;
        case SendResult::NotReady:
            waiting.push_back({messageId, message});
            emit textBeganToWait(message);
            break;
        case SendResult::Failed:
            emit messageBroken(messageId, BrokenMessageReason::unknown);
            break;
        }
    }

    return std::make_pair(firstMessageId, lastMessageId);
}

void GroupMessageDispatcher::setSelfOnline(bool online)
{
    nodeReturn.setOnline(online, clock.elapsed());
    if (!online) {
        settleTimer.stop();
        return;
    }
    followMembers();
    settleOrWait();
}

void GroupMessageDispatcher::followMembers()
{
    nodeReturn.setMembers(group.getPeersCount(), clock.elapsed());
    if (settleTimer.isActive()) {
        settleTimer.start(static_cast<int>(nodeReturn.leftMs(clock.elapsed())));
    }
}

void GroupMessageDispatcher::settleOrWait()
{
    const qint64 left = nodeReturn.leftMs(clock.elapsed());
    if (left < 0) {
        return;
    }
    if (left > 0) {
        settleTimer.start(static_cast<int>(left));
        return;
    }
    // A member who just joined keeps the grace, whose end sends them.
    if (!waiting.empty() && !graceTimer.isActive()) {
        sendWaiting();
    }
}

ICoreGroupMessageSender::SendResult GroupMessageDispatcher::send(Message& message)
{
    // KHANDAQ (UX-1, 03.12.2026): nothing goes while our own node is not online, or before the
    // members came back after it (settleOrWait sends then).
    if (!nodeReturn.settled(clock.elapsed())) {
        return ICoreGroupMessageSender::SendResult::NotReady;
    }
    const int groupId = static_cast<int>(group.getId());
    uint32_t wireId = 0;
    const ICoreGroupMessageSender::SendResult result =
        message.isAction ? messageSender.sendGroupAction(groupId, message.content, wireId)
                         : messageSender.sendGroupMessage(groupId, message.content, wireId);
    // What the members' reactions to it will point at.
    if (result == ICoreGroupMessageSender::SendResult::Sent && wireId != 0) {
        message.wireId = Air::groupWireId(wireId);
        // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 2): one toxcore took
        // more than 10 s after it was written, as a text that waited here, says when, right after
        // it, each part of a long text by its own id; the members date it so. Its words never
        // change, and the clients before this drop the packet.
        const qint64 writtenMs =
            message.timestamp.isValid() ? message.timestamp.toMSecsSinceEpoch() : 0;
        if (Air::WrittenTime::goes(writtenMs, wallNowMs())) {
            messageSender.sendGroupCustomPacket(groupId, Air::WrittenTime::packet(wireId, writtenMs));
        }
        // KHANDAQ (inbox #74): what proves it ours when, after a leave and a rejoin, a member
        // relays it back under the key it went under: its bytes as they went, the reply header
        // and the mentions in them.
        const Air::OwnSentText entry =
            Air::ownSentText(group.getPersistentId().getByteArray(), wireId,
                             messageSender.getGroupSelfPublicKey(groupId).getByteArray(),
                             message.content.toUtf8(), QDateTime::currentSecsSinceEpoch());
        if (entry.isValid()) {
            emit textWent(entry);
        }
        if (afterSend) {
            afterSend(message);
        }
    }
    return result;
}

void GroupMessageDispatcher::setAfterSend(std::function<void(const Message& message)> after)
{
    afterSend = std::move(after);
}

void GroupMessageDispatcher::sendWaiting()
{
    using SendResult = ICoreGroupMessageSender::SendResult;
    while (!waiting.empty()) {
        WaitingText text = waiting.front();
        const SendResult result = send(text.message);
        if (result == SendResult::NotReady) {
            return;
        }
        // Out of the queue before anyone hears of it.
        waiting.pop_front();
        if (result == SendResult::Failed) {
            // It will not go as it is; the ones behind it do not wait for it.
            emit messageBroken(text.id, BrokenMessageReason::unknown);
            continue;
        }
        if (!text.message.wireId.isEmpty()) {
            emit messageWireIdAssigned(text.id, text.message.wireId);
        }
        emit messageComplete(text.id);
    }
}

void GroupMessageDispatcher::dropWaiting(bool broken)
{
    graceTimer.stop();
    captionStillTimer.stop();
    // Out of the queue before anyone hears of it.
    std::deque<WaitingText> dropped;
    dropped.swap(waiting);
    std::deque<HeldCaption> droppedCaptions;
    droppedCaptions.swap(captions);
    if (!broken) {
        return;
    }
    for (const HeldCaption& caption : droppedCaptions) {
        for (const WaitingText& part : caption.parts) {
            emit messageBroken(part.id, BrokenMessageReason::unknown);
        }
    }
    for (const WaitingText& text : dropped) {
        emit messageBroken(text.id, BrokenMessageReason::unknown);
    }
}

bool GroupMessageDispatcher::cancelMessage(DispatchedMessageId id)
{
    const auto same = [id](const WaitingText& text) { return text.id == id; };
    const auto waits = std::find_if(waiting.begin(), waiting.end(), same);
    if (waits != waiting.end()) {
        waiting.erase(waits);
        return true;
    }
    for (auto caption = captions.begin(); caption != captions.end(); ++caption) {
        const auto part = std::find_if(caption->parts.begin(), caption->parts.end(), same);
        if (part == caption->parts.end()) {
            continue;
        }
        caption->parts.erase(part);
        if (caption->parts.empty()) {
            captions.erase(caption);
        }
        return true;
    }
    return false;
}

GroupMessageDispatcher::WaitingText* GroupMessageDispatcher::waitingText(DispatchedMessageId id)
{
    const auto same = [id](const WaitingText& text) { return text.id == id; };
    const auto waits = std::find_if(waiting.begin(), waiting.end(), same);
    if (waits != waiting.end()) {
        return &*waits;
    }
    for (HeldCaption& caption : captions) {
        const auto part = std::find_if(caption.parts.begin(), caption.parts.end(), same);
        if (part != caption.parts.end()) {
            return &*part;
        }
    }
    return nullptr;
}

bool GroupMessageDispatcher::isWaiting(DispatchedMessageId id)
{
    return waitingText(id) != nullptr;
}

bool GroupMessageDispatcher::changeWaiting(DispatchedMessageId id, const QString& content)
{
    WaitingText* const text = waitingText(id);
    if (!text) {
        return false;
    }
    // The text of one message of the group, as processOutgoingMessage would make it now.
    const auto parts = processor.processOutgoingMessage(text->message.isAction, content,
                                                       ExtensionSet());
    if (parts.size() != 1) {
        return false;
    }
    text->message.content = parts.front().content;
    return true;
}

std::pair<DispatchedMessageId, DispatchedMessageId>
GroupMessageDispatcher::sendCaption(bool isAction, const QString& content, const QByteArray& fileId)
{
    if (fileId.isEmpty()) {
        return sendMessage(isAction, content);
    }
    const auto firstMessageId = nextMessageId;
    auto lastMessageId = firstMessageId;
    HeldCaption caption;
    caption.fileId = fileId;
    caption.since.start();
    for (auto message : processor.processOutgoingMessage(isAction, content, ExtensionSet())) {
        const auto messageId = nextMessageId++;
        lastMessageId = messageId;
        // It stands under its photo at once, and waits as a text the group does not take now.
        emit messageSent(messageId, message);
        caption.parts.push_back({messageId, message});
    }
    if (!caption.parts.empty()) {
        captions.push_back(std::move(caption));
        captionStillTimer.start();
    }
    return std::make_pair(firstMessageId, lastMessageId);
}

void GroupMessageDispatcher::fileOffered(const QByteArray& fileId)
{
    releaseCaptions([&fileId](const HeldCaption& caption) { return caption.fileId == fileId; });
}

void GroupMessageDispatcher::fileEnded(const QByteArray& fileId)
{
    // A file that went with no BEGIN told, or failed: its caption goes on its own.
    fileOffered(fileId);
}

void GroupMessageDispatcher::filesMoved()
{
    if (captions.empty()) {
        return;
    }
    // The files before its own go: it waits on, up to the longest time.
    captionStillTimer.start();
    const qint64 longest = captionLongest;
    releaseCaptions(
        [longest](const HeldCaption& caption) { return caption.since.elapsed() >= longest; });
}

size_t GroupMessageDispatcher::heldCaptions() const
{
    return captions.size();
}

ToxPk GroupMessageDispatcher::groupSelfKey() const
{
    return messageSender.getGroupSelfPublicKey(static_cast<int>(group.getId()));
}

QDateTime GroupMessageDispatcher::nextEntryTime()
{
    return processor.nextEntryTime();
}

void GroupMessageDispatcher::releaseCaptions(
    const std::function<bool(const HeldCaption&)>& released)
{
    std::vector<WaitingText> parts;
    for (auto it = captions.begin(); it != captions.end();) {
        if (released(*it)) {
            parts.insert(parts.end(), it->parts.begin(), it->parts.end());
            it = captions.erase(it);
        } else {
            ++it;
        }
    }
    if (captions.empty()) {
        captionStillTimer.stop();
    }
    if (parts.empty()) {
        return;
    }
    // As a text written now: the texts that wait go first, unless a member who just joined has
    // the grace, and the caption waits behind them.
    if (!waiting.empty() && !graceTimer.isActive()) {
        sendWaiting();
    }
    using SendResult = ICoreGroupMessageSender::SendResult;
    for (WaitingText& part : parts) {
        const SendResult result =
            waiting.empty() && !graceTimer.isActive() ? send(part.message) : SendResult::NotReady;
        switch (result) {
        case SendResult::Sent:
            // Shown since it was written, without the id toxcore gave it now.
            if (!part.message.wireId.isEmpty()) {
                emit messageWireIdAssigned(part.id, part.message.wireId);
            }
            emit messageComplete(part.id);
            break;
        case SendResult::NotReady:
            waiting.push_back(part);
            break;
        case SendResult::Failed:
            emit messageBroken(part.id, BrokenMessageReason::unknown);
            break;
        }
    }
}

std::pair<DispatchedMessageId, DispatchedMessageId>
GroupMessageDispatcher::sendExtendedMessage(const QString& content, ExtensionSet extensions)
{
    std::ignore = extensions;
    // Stub this api to immediately fail
    auto messageId = nextMessageId++;
    auto messages = processor.processOutgoingMessage(false, content, ExtensionSet());
    emit messageSent(messageId, messages[0]);
    emit messageBroken(messageId, BrokenMessageReason::unsupportedExtensions);
    return {messageId, messageId};
}

/**
 * @brief Processes and dispatches received message from toxcore
 * @param[in] sender
 * @param[in] isAction True if is action
 * @param[in] content Message content
 * @param[in] wireId The id toxcore gave the message, which the edits, deletions and reactions of
 * its author and of the others point at; 0 for none
 */
void GroupMessageDispatcher::onMessageReceived(const ToxPk& sender, bool isAction,
                                               QString const& content, uint32_t wireId)
{
    bool isSelf = sender == idHandler.getSelfPublicKey();

    if (isSelf) {
        return;
    }

    // KHANDAQ (GRP-09, 10.12.2026): a member hidden here is kept as anyone, and confirmed as
    // anyone, so that nothing tells them (docs/DESIGN-group-mentions-hidden.md 3.3 rule 7); the
    // log does not show them (ChatHistory::isShown).
    Message message = processor.processIncomingCoreMessage(isAction, content);
    markMentionOfUs(message);
    if (wireId != 0) {
        message.wireId = Air::groupWireId(wireId);
        // Every message kept here is confirmed: none of ours.
        messageSender.sendGroupDeliveryReceipt(static_cast<int>(group.getId()), sender, wireId);
    }
    emit messageReceived(sender, message);
}

void GroupMessageDispatcher::onSyncedMessageReceived(const ToxPk& author, const QString& content,
                                                     uint32_t wireId, const QDateTime& sentAt,
                                                     bool authorProved)
{
    // Core drops a record that names us, or one without an id; as a live one, a hidden member's
    // is kept and confirmed (onMessageReceived).
    if (author == idHandler.getSelfPublicKey() || wireId == 0 || !sentAt.isValid()) {
        return;
    }

    Message message = processor.processIncomingCoreMessage(false, content);
    markMentionOfUs(message);
    message.timestamp = sentAt;
    message.wireId = Air::groupWireId(wireId);
    // KHANDAQ (K-01, 30.11.2026, inbox #72): as on the phones, no receipt for a copy nobody
    // proved: any words can come under the author's key and the id of a real text of theirs, and
    // the receipt would give that text two checks on the author's side.
    if (authorProved) {
        messageSender.sendGroupDeliveryReceipt(static_cast<int>(group.getId()), author, wireId);
    }
    emit messageSynced(author, message, authorProved);
}

void GroupMessageDispatcher::onSyncedTextProved(const ToxPk& author, uint32_t wireId, bool live)
{
    // KHANDAQ (K-01, 30.11.2026, inbox #72): Core proves a text once (Air::SyncedTextLedger), and
    // its relayed copy went without a receipt. The author's relayed copy gets none either, as
    // neither phone confirms a copy of a row it keeps already; the live one gets the receipt of
    // any live text (onMessageReceived), as iOS confirms every live text, kept or not.
    if (!live || wireId == 0 || author == idHandler.getSelfPublicKey()) {
        return;
    }
    messageSender.sendGroupDeliveryReceipt(static_cast<int>(group.getId()), author, wireId);
}

void GroupMessageDispatcher::onSyncedOwnTextReceived(const ToxPk& author, const QString& content,
                                                     const QByteArray& words, uint32_t wireId,
                                                     const QDateTime& sentAt)
{
    if (author.isEmpty() || wireId == 0 || !sentAt.isValid() || words.isEmpty()) {
        return;
    }
    Message message = processor.processIncomingCoreMessage(false, content);
    markMentionOfUs(message);
    message.timestamp = sentAt;
    message.wireId = Air::groupWireId(wireId);
    // No receipt: nobody holds the key it names any more, and the text is ours or nobody's.
    emit ownTextSynced(author, message, words, wireId);
}

void GroupMessageDispatcher::onDeliveryReceipt(const ToxPk& member, uint32_t wireId)
{
    // Core drops those of nobody and ours. KHANDAQ (GRP-09, 10.12.2026): a hidden member's count
    // as anyone's (docs/DESIGN-group-mentions-hidden.md 3.3 rule 7).
    if (member.isEmpty() || wireId == 0 || member == idHandler.getSelfPublicKey()) {
        return;
    }
    if (member == messageSender.getGroupSelfPublicKey(static_cast<int>(group.getId()))) {
        return;
    }
    emit messageConfirmed(member, Air::groupWireId(wireId));
}

void GroupMessageDispatcher::markMentionOfUs(Message& message) const
{
    const bool named = std::any_of(message.metadata.cbegin(), message.metadata.cend(),
                                   [](const MessageMetadata& metadata) {
                                       return metadata.type == MessageMetadataType::selfMention;
                                   });
    if (named) {
        return;
    }
    // KHANDAQ (26.11.2026): an @mention names us by the key the group knows us by, in the block
    // before the words (Air::readMentions). KHANDAQ (names, 30.11.2026, NAMES.md §4): and by the
    // handle our name in the group gives, as the transcript marks it (ChatWidget::lookOf).
    const ToxPk self = messageSender.getGroupSelfPublicKey(static_cast<int>(group.getId()));
    if (self.isEmpty()) {
        return;
    }
    Air::GroupMember us;
    us.publicKey = self.toString().toUpper();
    us.isSelf = true;
    us.handleName = Names::sanitizeIncomingName(group.getSelfName());
    us.name = us.handleName;
    if (!Air::knownMentions(Air::readMentions(message.content), {us}).isEmpty()) {
        message.metadata.push_back(
            {MessageMetadataType::selfMention, 0, static_cast<size_t>(message.content.size())});
    }
}
