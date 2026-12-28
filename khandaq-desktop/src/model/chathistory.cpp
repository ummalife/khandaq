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

#include "chathistory.h"
#include "src/model/names/namerules.h"
#include "src/persistence/settings.h"
#include "src/persistence/emojishown.h"
#include "src/core/chatid.h"
#include "src/friendlist.h"
#include "src/model/air/airchatfiles.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airownsent.h"
#include "src/model/chatbadgebook.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/widget/form/chatform.h"

#include <QDateTime>

#include <algorithm>

namespace {
/** A text of a group is named on the wire by the 4-byte id the group gave it. */
constexpr int groupTextIdLength = 4;

/** KHANDAQ (MSG-35): a member's text of a group by its author and the id the group gave it. */
QByteArray liveTextKey(const ToxPk& author, const QByteArray& wireId)
{
    return author.getByteArray() + wireId;
}

/** KHANDAQ (MSG-35): what Air::WrittenTime::takes reads of a member's text kept as message. */
Air::WrittenTime::Text writtenText(const ToxPk& author, const Message& message)
{
    Air::WrittenTime::Text text;
    text.authorKey = author.toString();
    text.wireId = message.wireId;
    text.arrivedMs = message.timestamp.isValid() ? message.timestamp.toMSecsSinceEpoch() : 0;
    text.sentMs = message.sentAt.isValid() ? message.sentAt.toMSecsSinceEpoch() : 0;
    return text;
}

/**
 * @brief Determines if the given idx needs to be loaded from history
 * @param[in] idx index to check
 * @param[in] sessionChatLog SessionChatLog containing currently loaded items
 * @return True if load is needed
 */
bool needsLoadFromHistory(ChatLogIdx idx, const SessionChatLog& sessionChatLog)
{
    return idx < sessionChatLog.getFirstIdx();
}

/**
 * @brief Finds the first item in sessionChatLog that contains a message
 * @param[in] sessionChatLog
 * @return index of first message
 */
ChatLogIdx findFirstMessage(const SessionChatLog& sessionChatLog)
{
    auto it = sessionChatLog.getFirstIdx();
    while (it < sessionChatLog.getNextIdx()) {
        if (sessionChatLog.at(it).getContentType() == ChatLogItem::ContentType::message) {
            return it;
        }
        it++;
    }
    return ChatLogIdx(-1);
}

/**
 * @brief Handles presence of aciton prefix in content
 * @param[in/out] content
 * @return True if was an action
 */
bool handleActionPrefix(QString& content)
{
    // Unfortunately due to legacy reasons we have to continue
    // inserting and parsing for ACTION_PREFIX in our messages even
    // though we have the ability to something more intelligent now
    // that we aren't owned by chatform logic
    auto isAction = content.startsWith(ChatForm::ACTION_PREFIX, Qt::CaseInsensitive);
    if (isAction) {
        content.remove(0, ChatForm::ACTION_PREFIX.size());
    }

    return isAction;
}

/** A text as the history keeps it: an action with its prefix. */
QString storedText(const Message& message)
{
    return message.isAction ? ChatForm::ACTION_PREFIX + message.content : message.content;
}

/**
 * KHANDAQ (05.12.2026, K-01): a file of a group that another member than its author relayed
 * (ToxFile::authorUnconfirmed): its row keeps that it names nobody (History::unconfirmedFileRecord).
 */
bool unconfirmedFile(const ToxFile& file)
{
    return file.direction == ToxFile::RECEIVING && file.authorUnconfirmed;
}

/**
 * KHANDAQ (29.11.2026, owner item 2): an entry of the history as the conversation would load it
 * (loadHistoryIntoSessionChatLog), for ChatHistory::entriesDated: its author, its time and its
 * words or file. KHANDAQ (02.12.2026, inbox #115): and whether nobody confirmed its author, and
 * the id that puts it in an album.
 */
ChatLogItem datedItem(const History::DatedEntry& dated, bool friendChat)
{
    // KHANDAQ (names, 30.11.2026): an author with no name, as the conversation shows them.
    const QString name =
        Names::keptName(dated.dispName, dated.sender.toString(),
                        friendChat ? Names::Role::Contact : Names::Role::Member);
    if (dated.file) {
        ToxFile file(0, 0, dated.fileName, dated.filePath, 0, dated.direction);
        file.resumeFileId = dated.fileId;
        file.authorUnconfirmed = !friendChat && dated.fileAuthorUnconfirmed;
        // KHANDAQ (GRP-24): when a file of a member says it was sent, which a reply names it by.
        file.sentTime = dated.fileSentAt;
        ChatLogItem item(dated.sender, name, ChatLogFile{dated.timestamp, file, Air::EntryMarks()});
        // KHANDAQ (05.12.2026, K-01): another member relayed it: it names nobody, as it is shown.
        item.setAuthorUnconfirmed(file.authorUnconfirmed);
        return item;
    }
    QString content = dated.text;
    const bool isAction = handleActionPrefix(content);
    const Message message{isAction, content, dated.timestamp, {}, {},
                          friendChat ? dated.msgV3Id : QByteArray(), QDateTime()};
    ChatLogItem item(dated.sender, name,
                     ChatLogMessage{MessageState::complete, message, Air::EntryMarks(), {}});
    QByteArray wireId;
    item.setAuthorUnconfirmed(!friendChat
                              && Air::readUnconfirmedAuthorStamp(dated.msgV3Id, &wireId));
    return item;
}
} // namespace

ChatHistory::ChatHistory(Chat& chat_, History* history_, const ICoreIdHandler& coreIdHandler_,
                         const Settings& settings_, IMessageDispatcher& messageDispatcher,
                         FriendList& friendList_, GroupList& groupList,
                         Air::EntryMarksStore* entryStore_)
    : chat(chat_)
    , history(history_)
    , settings(settings_)
    , coreIdHandler(coreIdHandler_)
    , friendList(friendList_)
    , sessionChatLog(getInitialChatLogIdx(), coreIdHandler_, friendList_, groupList)
    , dispatcher(messageDispatcher)
    , outbox(qobject_cast<Friend*>(&chat_) && history_ ? history_->getOutbox() : nullptr)
    , entryStore(entryStore_)
    , friendChat(qobject_cast<Friend*>(&chat_) != nullptr)
{
    connect(&messageDispatcher, &IMessageDispatcher::messageComplete, this,
            &ChatHistory::onMessageComplete);
    connect(&messageDispatcher, &IMessageDispatcher::messageReceived, this,
            &ChatHistory::onMessageReceived);
    connect(&messageDispatcher, &IMessageDispatcher::messageSynced, this,
            &ChatHistory::onMessageSynced);
    // KHANDAQ (inbox #74): our own texts, as they go and as the members relay them back.
    connect(&messageDispatcher, &IMessageDispatcher::ownTextSynced, this,
            &ChatHistory::onOwnTextSynced);
    connect(&messageDispatcher, &IMessageDispatcher::textWent, this, &ChatHistory::onTextWent);
    connect(&messageDispatcher, &IMessageDispatcher::messageBroken, this,
            &ChatHistory::onMessageBroken);
    connect(&messageDispatcher, &IMessageDispatcher::messageWireIdAssigned, this,
            &ChatHistory::onMessageWireIdAssigned);
    connect(&messageDispatcher, &IMessageDispatcher::messageConfirmed, this,
            &ChatHistory::onMessageConfirmed);
    // KHANDAQ (0.2.63): a member relays the texts and files of others from the history of a group,
    // whose authors may join after them, or name themselves later; each change of the members
    // names the entries the group knows the author of by now.
    if (auto* const group = qobject_cast<Group*>(&chat_)) {
        // Every read: entries loaded since the last one may wait for a name the group has.
        connect(group, &Group::peerListRead, this, &ChatHistory::nameUnnamedAuthors);
        connect(group, &Group::numPeersChanged, this, &ChatHistory::nameUnnamedAuthors);
        connect(group, &Group::shownNamesChanged, this, &ChatHistory::nameUnnamedAuthors);
        // KHANDAQ (inbox #76, 29.11.2026): and every entry shown takes the name its author has now,
        // with the end of the key it shows now (inbox #138).
        connect(group, &Group::peerListRefreshed, this, &ChatHistory::showCurrentAuthorNames);
        connect(group, &Group::numPeersChanged, this, &ChatHistory::showCurrentAuthorNames);
        connect(group, &Group::shownNamesChanged, this, &ChatHistory::showCurrentAuthorNames);
        // KHANDAQ (GRP-09, 10.12.2026): the members hidden here are kept and not shown.
        readHiddenMembers(settings.getHiddenMembers());
        connect(&settings, &Settings::hiddenMembersChanged, this,
                &ChatHistory::readHiddenMembers);
    }

    // Defer messageSent callback until we finish firing off all our unsent messages.
    // If it was connected all our unsent messages would be re-added ot history again
    if (outbox) {
        dispatchQueue(messageDispatcher);
    } else if (canUseHistory()) {
        dispatchUnsentMessages(messageDispatcher);
    }

    // Now that we've fired off our unsent messages we can connect the message
    connect(&messageDispatcher, &IMessageDispatcher::messageSent, this, &ChatHistory::onMessageSent);

    // NOTE: this has to be done _after_ sending all sent messages since initial
    // state of the message has to be marked according to our dispatch state
    constexpr auto defaultNumMessagesToLoad = 100;
    auto firstChatLogIdx = sessionChatLog.getFirstIdx().get() < defaultNumMessagesToLoad
                               ? ChatLogIdx(0)
                               : sessionChatLog.getFirstIdx() - defaultNumMessagesToLoad;

    if (canUseHistory()) {
        loadHistoryIntoSessionChatLog(firstChatLogIdx);
    }

    // We don't manage any of the item updates ourselves, we just forward along
    // the underlying sessionChatLog's updates
    connect(&sessionChatLog, &IChatLog::itemUpdated, this, &IChatLog::itemUpdated);
    connect(&sessionChatLog, &IChatLog::targetDeleted, this, &IChatLog::targetDeleted);
}

const ChatLogItem& ChatHistory::at(ChatLogIdx idx) const
{
    if (canUseHistory()) {
        ensureIdxInSessionChatLog(idx);
    }

    return sessionChatLog.at(idx);
}

SearchResult ChatHistory::searchForward(SearchPos startIdx, const QString& phrase,
                                        const ParameterSearch& parameter) const
{
    if (startIdx.logIdx >= getNextIdx()) {
        SearchResult res;
        res.found = false;
        return res;
    }

    if (canUseHistory()) {
        ensureIdxInSessionChatLog(startIdx.logIdx);
    }

    return sessionChatLog.searchForward(startIdx, phrase, parameter);
}

SearchResult ChatHistory::searchBackward(SearchPos startIdx, const QString& phrase,
                                         const ParameterSearch& parameter) const
{
    auto res = sessionChatLog.searchBackward(startIdx, phrase, parameter);

    // KHANDAQ (parity GRP-06): since a clear every entry is held.
    if (res.found || !canUseHistory() || historyBase > ChatLogIdx(0)) {
        return res;
    }

    auto earliestMessage = findFirstMessage(sessionChatLog);

    auto earliestMessageDate =
        (earliestMessage == ChatLogIdx(-1))
            ? QDateTime::currentDateTime()
            : sessionChatLog.at(earliestMessage).getContentAsMessage().message.timestamp;

    // Roundabout way of getting the first idx but I don't want to have to
    // deal with re-implementing so we'll just piece what we want together...
    //
    // If the double disk access is real bad we can optimize this by adding
    // another function to history
    auto dateWherePhraseFound =
        history->getDateWhereFindPhrase(chat.getPersistentId(), earliestMessageDate, phrase,
                                        parameter);

    auto loadIdx = history->getNumMessagesForChatBeforeDate(chat.getPersistentId(), dateWherePhraseFound);
    loadHistoryIntoSessionChatLog(ChatLogIdx(loadIdx));

    // Reset search pos to the message we just loaded to avoid a double search
    startIdx.logIdx = ChatLogIdx(loadIdx);
    startIdx.numMatches = 0;
    return sessionChatLog.searchBackward(startIdx, phrase, parameter);
}

ChatLogIdx ChatHistory::getFirstIdx() const
{
    if (canUseHistory()) {
        return historyBase;
    } else {
        return std::max(historyBase, sessionChatLog.getFirstIdx());
    }
}

ChatLogIdx ChatHistory::getNextIdx() const
{
    return sessionChatLog.getNextIdx();
}

std::vector<IChatLog::DateChatLogIdxPair> ChatHistory::getDateIdxs(const QDate& startDate,
                                                                   size_t maxDates) const
{
    if (canUseHistory()) {
        auto counts = history->getNumMessagesForChatBeforeDateBoundaries(chat.getPersistentId(),
                                                                           startDate, maxDates);

        std::vector<IChatLog::DateChatLogIdxPair> ret;
        std::transform(counts.begin(), counts.end(), std::back_inserter(ret),
                       [&](const History::DateIdx& historyDateIdx) {
                           DateChatLogIdxPair pair;
                           pair.date = historyDateIdx.date;
                           pair.idx.get() = historyBase.get() + historyDateIdx.numMessagesIn;
                           return pair;
                       });

        // Do not re-search in the session chat log. If we have history the query to the history should have been sufficient
        return ret;
    } else {
        return sessionChatLog.getDateIdxs(startDate, maxDates);
    }
}

void ChatHistory::addSystemMessage(const SystemMessage& message)
{
    if (canUseHistory()) {
        history->addNewSystemMessage(chat.getPersistentId(), message);
    }
    if (systemCount >= 0) {
        ++systemCount;
    }

    sessionChatLog.addSystemMessage(message);
}


void ChatHistory::markOursWaiting(const ToxFile& file)
{
    // KHANDAQ (LARGE-FILES section 5, 13.12.2026): a file of ours in a group is ours to send in its
    // row until it went whole, was cancelled or failed (their ends write the row again): read
    // after a start, it goes again, as on the phones (Widget::resumeWaitingGroupFiles). A row
    // starts as CANCELED, which said after a start "Not sent" of a file that waited to go on its
    // own.
    if (!friendChat && file.direction == ToxFile::SENDING && !file.resumeFileId.isEmpty()) {
        history->setGroupFileState(chat.getPersistentId(), file.resumeFileId, ToxFile::PAUSED,
                                   ToxFile::SENDING);
    }
}

void ChatHistory::onFileUpdated(const ToxPk& sender, const ToxFile& file)
{
    // KHANDAQ (27.12.2026): a file whose entry is made now is dated as a text is, by the next stamp
    // of the chat (IMessageDispatcher::nextEntryTime), not by the clock: the stamps of the texts
    // just before it may run ahead of the clock, and it would stand before them. Its row and its
    // entry take that one time (ToxFile::entryTime); a start of a transfer shown already takes a
    // stamp too and keeps the time of its entry.
    if (file.status != ToxFile::INITIALIZING) {
        takeFileUpdate(sender, file);
        return;
    }
    ToxFile entered = file;
    entered.enteredTime = dispatcher.nextEntryTime();
    takeFileUpdate(sender, entered);
}

void ChatHistory::takeFileUpdate(const ToxPk& sender, const ToxFile& file)
{
    if (canUseHistory()) {
        switch (file.status) {
        case ToxFile::INITIALIZING: {
            // KHANDAQ (0.2.57): an entry that shows the transfer already (one that waits for its
            // friend, or was offered again) keeps its row, and a file that goes on in an entry of
            // before has that row again; the session log makes no new entry for either.
            if (sessionChatLog.isCurrentFile(file)) {
                break;
            }
            if (file.continued
                && sessionChatLog.findFileEntry(file.resumeFileId, file.direction, nullptr)) {
                history->reopenFileMessage(chat.getPersistentId(), file.resumeFileId,
                                           file.direction);
                markOursWaiting(file);
                break;
            }
            auto selfPk = coreIdHandler.getSelfPublicKey();
            QString username(selfPk == sender ? coreIdHandler.getUsername() : chat.getDisplayedName(sender));

            // Note: There is some implcit coupling between history and the current
            // chat log. Both rely on generating a new id based on the state of
            // initializing. If this is changed in the session chat log we'll end up
            // with a different order when loading from history
            // KHANDAQ (inbox #137, 04.12.2026): a relayed file at the time on its row, as the
            // session log makes its entry (ToxFile::entryTime).
            // KHANDAQ (05.12.2026, K-01): and one another member relayed keeps that it names nobody.
            // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a member keeps when it
            // says it was sent, while its row stands at when it came; ours stands at that time.
            history->addNewFileMessage(chat.getPersistentId(), file.resumeFileId, file.fileName,
                                       file.filePath, file.progress.getFileSize(), sender,
                                       file.entryTime(), username, file.direction, file.stamp,
                                       unconfirmedFile(file),
                                       file.direction == ToxFile::RECEIVING ? file.sentTime
                                                                            : QDateTime());
            // KHANDAQ (MED-17, 11.12.2026): a file of a member waits in its row until it comes or
            // ends: a row starts as CANCELED, and one that waited for a tap read after a start as
            // stopped here ("You stopped the download").
            if (!friendChat && file.direction == ToxFile::RECEIVING) {
                history->setGroupFileState(chat.getPersistentId(), file.resumeFileId,
                                           ToxFile::INITIALIZING);
            }
            // KHANDAQ (28.11.2026): a file of ours sent as a reply keeps it, as its row its name.
            if (file.direction == ToxFile::SENDING) {
                keepFileReply(file.resumeFileId, ToxPk(), file.replyHeader);
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6): its end, if it has one, is kept;
            // of ours, from the time of the offer its end went before (CoreFile::setBeforeOffer).
            if (autoDelete) {
                const qint64 timeMs = friendChat && file.direction == ToxFile::SENDING
                                              && file.offeredAtMs > 0
                                          ? file.offeredAtMs
                                          : file.entryTime().toMSecsSinceEpoch();
                autoDelete->stored(autoDeleteOf(sender, Air::AutoDelete::kindFile, timeMs,
                                                QDateTime::currentMSecsSinceEpoch(),
                                                file.resumeFileId));
            }
            markOursWaiting(file);
            break;
        }
        case ToxFile::PAUSED:
        case ToxFile::TRANSMITTING: {
            // KHANDAQ (0.2.57): a file of the person, once accepted, is in its row as interrupted,
            // with the path it goes to and what tells that file (ToxFile::Stamp), as they change:
            // what came of it stays there for an offer of it later, after a restart too. Its end
            // writes the row again.
            const QPair<QString, ToxFile::Stamp> underway{file.filePath, file.stamp};
            if (friendChat && file.direction == ToxFile::RECEIVING
                && underwayFiles.value(file.resumeFileId) != underway) {
                underwayFiles.insert(file.resumeFileId, underway);
                // KHANDAQ (15.12.2026): with whether the person chose its place (Save as).
                history->setFileUnderway(chat.getPersistentId(), file.resumeFileId,
                                         file.filePath, file.stamp, file.placeChosen);
            }
            // KHANDAQ (MED-20, docs/LARGE-FILES.md section 11.2): a file of a member, once it
            // comes, is in its row as interrupted, once, until its end writes the row again:
            // nothing of it is kept across a start, so after one its entry says that the download
            // stopped when Khandaq was closed.
            if (!friendChat && file.direction == ToxFile::RECEIVING
                && !file.resumeFileId.isEmpty() && !underwayFiles.contains(file.resumeFileId)) {
                underwayFiles.insert(file.resumeFileId, underway);
                history->setGroupFileState(chat.getPersistentId(), file.resumeFileId,
                                           ToxFile::BROKEN);
            }
            break;
        }
        case ToxFile::BROKEN:
            // KHANDAQ (0.2.57): between two people an interrupted file keeps its row as it is, so
            // an offer of it later goes on with what came.
            underwayFiles.remove(file.resumeFileId);
            if (friendChat) {
                break;
            }
            history->setFileFinished(file.resumeFileId, false, file.filePath,
                                     unconfirmedFile(file) ? History::unconfirmedFileRecord()
                                     : file.hashGenerator  ? file.hashGenerator->result()
                                                           : QByteArray());
            break;
        case ToxFile::CANCELED:
        case ToxFile::FINISHED: {
            underwayFiles.remove(file.resumeFileId);
            const bool isSuccess = file.status == ToxFile::FINISHED;
            // The hash is not known for a transfer that went on from the middle of the file.
            QByteArray kept = file.hashGenerator ? file.hashGenerator->result() : QByteArray();
            if (!isSuccess && friendChat && file.direction == ToxFile::SENDING) {
                // KHANDAQ (0.2.57): a file of ours that stopped keeps what it was when it went
                // instead, so Send again after a restart knows whether it is still that file.
                kept = History::stampRecord(file.stamp);
            }
            // KHANDAQ (15.12.2026): a file of a group that came whole, or went, keeps what it was
            // then: a serve of the history gives a new member that file and no other
            // (NewMemberHistoryService).
            if (isSuccess && !friendChat && !file.filePath.isEmpty()) {
                kept = History::stampRecord(Air::fileStampAt(file.filePath));
            }
            // KHANDAQ (16.12.2026): a file of a person that came whole keeps so what it was then, with
            // whether they chose its place: Remove of the contact with its history takes it only
            // while it is still so (Air::ChatFiles::goesWithChat).
            if (isSuccess && friendChat && file.direction == ToxFile::RECEIVING
                && !file.filePath.isEmpty()) {
                kept = History::stampRecord(Air::fileStampAt(file.filePath), file.placeChosen);
            }
            // KHANDAQ (05.12.2026, K-01): a file another member relayed keeps that mark there.
            if (unconfirmedFile(file)) {
                kept = History::unconfirmedFileRecord();
            }
            history->setFileFinished(file.resumeFileId, isSuccess, file.filePath, kept);
            // KHANDAQ (inbox #137, 04.12.2026): a file of the group that came whole live from its
            // author's peer, or one of ours that went whole, is first-hand; one a member relayed
            // (history sync, ToxFile::relayed) is not.
            if (isSuccess && file.direction == ToxFile::SENDING) {
                history->markFirstHandFile(chat.getPersistentId(), ToxFile::SENDING,
                                           ownMark(file.resumeFileId));
            } else if (isSuccess && !file.relayed && sender != coreIdHandler.getSelfPublicKey()) {
                history->markFirstHandFile(chat.getPersistentId(), ToxFile::RECEIVING,
                                           liveMark(sender, file.resumeFileId));
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7, rule 2): a file of theirs that came
            // whole, where the app left it, to take at its end only while it is still so; of a
            // person or a group. One the person put where they chose (Save as) is theirs.
            if (autoDelete && isSuccess && file.direction == ToxFile::RECEIVING && !file.filePath.isEmpty()
                && !file.placeChosen) {
                const ToxFile::Stamp stamp = Air::fileStampAt(file.filePath);
                autoDelete->fileKept(autoDeleteOf(sender, Air::AutoDelete::kindFile, 0, 0, file.resumeFileId).entry,
                                     file.filePath, stamp.bytes, stamp.modifiedMs);
            }
            break;
        }
        default:
            break;
        }
    }

    sessionChatLog.onFileUpdated(sender, file);

    // KHANDAQ (28.11.2026): a reply that came before the entry of its file goes to it now.
    if (file.direction == ToxFile::RECEIVING && !file.resumeFileId.isEmpty()) {
        Air::FileReply waited;
        waited.fileId = file.resumeFileId;
        waited.head = fileReplyWaits.take(sender.getByteArray(), file.resumeFileId,
                                          QDateTime::currentMSecsSinceEpoch());
        if (!waited.head.isEmpty()) {
            applyFileReply(sender, waited);
        }
    }
}

bool ChatHistory::applyFileReply(const ToxPk& sender, const Air::FileReply& reply)
{
    if (sender.isEmpty() || reply.fileId.isEmpty() || reply.head.isEmpty()) {
        return false;
    }
    switch (sessionChatLog.replyFile(sender, reply.fileId, reply.head)) {
    case SessionChatLog::FileReplied::Shown:
        keepFileReply(reply.fileId, sender, reply.head);
        return true;
    case SessionChatLog::FileReplied::Kept:
        return false;
    case SessionChatLog::FileReplied::Missing:
        break;
    }
    // Ours never takes one: its reply is the one we sent it as.
    if (sender == coreIdHandler.getSelfPublicKey()) {
        return false;
    }
    fileReplyWaits.keep(sender.getByteArray(), reply.fileId, reply.head,
                        QDateTime::currentMSecsSinceEpoch());
    return false;
}

void ChatHistory::keepFileReply(const QByteArray& fileId, const ToxPk& author, const QString& head)
{
    if (entryStore && !fileId.isEmpty() && !head.isEmpty()) {
        entryStore->setFileReply(Air::fileReplyKey(chatKey(), fileId, authorKeyOf(author)), head);
    }
}

QString ChatHistory::authorKeyOf(const ToxPk& author)
{
    return author.isEmpty() ? QString() : author.toString();
}

bool ChatHistory::editOwnText(ChatLogIdx idx, const QString& raw, quint32 time)
{
    if (idx < getFirstIdx() || idx >= getNextIdx() || raw.trimmed().isEmpty()) {
        return false;
    }
    ensureIdxInSessionChatLog(idx);
    const ChatLogItem& item = sessionChatLog.at(idx);
    if (item.getContentType() != ChatLogItem::ContentType::message) {
        return false;
    }
    const Message before = item.getContentAsMessage().message;
    if (!sessionChatLog.editOwnMessage(idx, before.isAction, raw, time)) {
        return false;
    }
    if (!canUseHistory()) {
        return true;
    }
    // As an edit by someone else is kept (applyEffect): the words in the history, the mark in the
    // entry store, under the time and the author the entry is known by.
    Message after = before;
    after.content = raw;
    history->setMessageText(chat.getPersistentId(), item.getSender(), item.getTimestamp(),
                            storedText(before), storedText(after));
    if (entryStore) {
        entryStore->setEntryMarks(Air::textEntryKey(chatKey(), item.getSender().toString(),
                                                    item.getTimestamp().toMSecsSinceEpoch()),
                                  sessionChatLog.at(idx).getContentAsMessage().marks);
    }
    return true;
}

void ChatHistory::onFileTransferRemotePausedUnpaused(const ToxPk& sender, const ToxFile& file,
                                                     bool paused)
{
    sessionChatLog.onFileTransferRemotePausedUnpaused(sender, file, paused);
}

void ChatHistory::onFileTransferBrokenUnbroken(const ToxPk& sender, const ToxFile& file, bool broken)
{
    sessionChatLog.onFileTransferBrokenUnbroken(sender, file, broken);
}

void ChatHistory::onMessageReceived(const ToxPk& sender, const Message& came)
{
    // KHANDAQ (beta feedback 2026-11-22): a text of a group its author deleted before it came.
    if (isDeleted(sender, Air::MessageEffect::Anchor::Text, came.wireId)) {
        qDebug() << "A text of a group came after its author deleted it; dropped";
        return;
    }
    Message message = came;
    // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a member's text that came live
    // takes the packet 02 69 of its author that came before it, if one waits, and a later one
    // (takeWrittenTime).
    if (!friendChat && message.wireId.size() == groupTextIdLength) {
        const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
        Air::WrittenTime::Written written;
        if (writtenWaiting.take(sender.toString(), message.wireId, nowMs, &written)
            && Air::WrittenTime::takes(writtenText(sender, message), sender.toString(), written)) {
            message.sentAt = QDateTime::fromMSecsSinceEpoch(written.writtenMs);
        }
        liveTexts.push_back(liveTextKey(sender, message.wireId));
        while (liveTexts.size() > liveTextsKept) {
            liveTexts.pop_front();
        }
    }
    if (canUseHistory()) {
        auto& chatId = chat.getPersistentId();
        auto displayName = chat.getDisplayedName(sender);
        auto content = message.content;
        if (message.isAction) {
            content = ChatForm::ACTION_PREFIX + content;
        }

        // KHANDAQ (inbox #137, 04.12.2026): a text of the group toxcore hands over live came from
        // its author's peer: first-hand, with its row (a relayed one comes to onMessageSynced).
        // KHANDAQ (inbox #198): a text of a person keeps when it says it was sent.
        history->addNewMessage(chatId, content, sender, message.timestamp, true,
                               message.extensionSet, displayName, {}, msgV3IdOf(message),
                               liveMark(sender, message.wireId), message.sentAt);
        keepWireId(sender, message);
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6): its end, if it has one, is kept.
    if (autoDelete) {
        autoDelete->stored(autoDeleteOf(sender, Air::AutoDelete::kindText,
                                        message.timestamp.toMSecsSinceEpoch(),
                                        QDateTime::currentMSecsSinceEpoch(), message.wireId));
    }

    // KHANDAQ (inbox #76, 29.11.2026): a member's entry is named as their others are, by the name
    // they have in this group now; the session log names one nothing here knows.
    const QString authorName = currentAuthorName(sender);
    noteMention(sender, message);
    if (Air::authorUnnamed(authorName, sender.toString())) {
        sessionChatLog.onMessageReceived(sender, message);
        return;
    }
    sessionChatLog.onRelayedMessageReceived(sender, authorName, message);
}

void ChatHistory::onMessageSynced(const ToxPk& sender, const Message& message, bool authorProved)
{
    // KHANDAQ (beta feedback 2026-11-22): a member who missed its deletion relays it again, after
    // a restart too, and the history keeps no words of it to know it by below.
    if (isDeleted(sender, Air::MessageEffect::Anchor::Text, message.wireId)) {
        qDebug() << "A text relayed from the history of a group was deleted by its author; dropped";
        return;
    }
    // Core drops a copy of what came in this session (Air::SyncedTextLedger). The history knows
    // a group's text by its author and words only: it keeps no id of it.
    const QString content = storedText(message);
    if (canUseHistory()) {
        const ChatId& chatId = chat.getPersistentId();
        const qint64 since = QDateTime::currentMSecsSinceEpoch() - Air::syncedTextKnownMs;
        if (history->hasGroupText(chatId, sender, content, since)) {
            qDebug() << "A text relayed from the history of a group is kept here already";
            // KHANDAQ (K-01, 29.11.2026, inbox #72): after a restart Core knows no copy of it, and
            // the author's own one proves the entry kept under "Author not confirmed".
            if (authorProved) {
                confirmRelayedAuthor(sender, message.wireId, content);
            }
            return;
        }
    }
    // KHANDAQ (01.12.2026): one with words the history does not keep (above), of a text it keeps
    // under its author and id, live, proved or edited since (an edit changes the words kept), is
    // not taken again: old words never come back beside an edit, no second entry is made, and
    // nothing is told or counted as unread. Core knows no copy of it after a restart
    // (Air::SyncedTextLedger), and toxcore may hand it over again.
    if (canUseHistory()
        && holdsGroupText(sender, message.wireId,
                          QDateTime::currentMSecsSinceEpoch() - Air::syncedTextKnownMs)) {
        qDebug() << "A text relayed from the history of a group is kept here under its id already";
        return;
    }
    // The member who relays it is often not its author, and the author may join after them.
    const QString authorName = relayedAuthorName(sender);
    if (canUseHistory()) {
        // KHANDAQ (K-01, 29.11.2026, inbox #72): an author nothing proved is kept so, with the id
        // the group gave the text, in the column a group's text leaves empty otherwise.
        history->addNewMessage(chat.getPersistentId(), content, sender, message.timestamp, true,
                               message.extensionSet, authorName, {},
                               authorProved ? msgV3IdOf(message)
                                            : Air::unconfirmedAuthorStamp(message.wireId));
        keepWireId(sender, message);
    }
    if (Air::authorUnnamed(authorName, sender.toString())) {
        unnamedAuthors.insert(sender);
    }
    // Nothing vouches for the author it names: a Report on it names nobody, later too.
    if (entryStore) {
        entryStore->markRelayed(Air::textEntryKey(chatKey(), sender.toString(),
                                                  message.timestamp.toMSecsSinceEpoch()));
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8): a row of the history keeps the end its
    // author's or its server's packet brought before it.
    if (autoDelete) {
        autoDelete->stored(autoDeleteOf(sender, Air::AutoDelete::kindText,
                                        message.timestamp.toMSecsSinceEpoch(),
                                        QDateTime::currentMSecsSinceEpoch(), message.wireId));
    }
    noteMention(sender, message);
    sessionChatLog.onRelayedMessageReceived(sender, authorName, message, !authorProved);
    emit syncedMessageAdded(sender, message);
}

void ChatHistory::onOwnTextSynced(const ToxPk& author, const Message& message,
                                  const QByteArray& words, uint32_t messageId)
{
    if (friendChat) {
        return;
    }
    // KHANDAQ (parity GRP-06): one of a history cleared here (keepCleared) stays cleared.
    if (isDeleted(coreIdHandler.getSelfPublicKey(), Air::MessageEffect::Anchor::Text,
                  message.wireId)) {
        qDebug() << "A text of ours relayed in a group was cleared here; dropped";
        return;
    }
    const QByteArray chatId = chat.getPersistentId().getByteArray();
    Air::OwnSentText entry;
    const bool inLedger = canUseHistory() && history->ownSentText(chatId, messageId, &entry);
    // Core tells of a text relayed under a key we had in this group before only.
    const Air::RelayedText verdict =
        Air::classifyRelayedText(true, true, inLedger ? &entry : nullptr, chatId, messageId,
                                 author.getByteArray(), words);
    if (verdict != Air::RelayedText::Ours) {
        // KHANDAQ (K-01): anybody may put the key we had on any words; nothing proves them ours.
        // KHANDAQ (GRP-09): one under the key of a member hidden here is kept, and not shown.
        qDebug() << "A text relayed under a key we had in the group is not in our ledger; its"
                 << "author is not confirmed";
        onMessageSynced(author, message, false);
        return;
    }
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    Message ours = message;
    ours.timestamp = QDateTime::fromMSecsSinceEpoch(Air::ownSentTimeMs(entry));
    if (keepsOwnCopy(self, ours)) {
        qDebug() << "A text of ours relayed under a key we had in the group is kept here already";
        return;
    }
    qDebug() << "A text of ours came back under a key we had in the group";
    // Sent long ago: delivered, so that no start sends it again, and never handed to the
    // dispatcher; ours, so that it is neither unread nor alerting (syncedMessageAdded).
    history->addNewMessage(chat.getPersistentId(), storedText(ours), self, ours.timestamp, true,
                           ours.extensionSet, coreIdHandler.getUsername(), {}, QByteArray());
    keepWireId(self, ours);
    sessionChatLog.onMessageReceived(self, ours);
}

void ChatHistory::onTextWent(const Air::OwnSentText& entry)
{
    if (!friendChat && canUseHistory()) {
        history->addOwnSentText(entry);
    }
}

bool ChatHistory::keepsOwnCopy(const ToxPk& self, const Message& message) const
{
    // Our copies of the same words, a few at most: the same words of ours under many ids are few.
    constexpr int copiesLooked = 16;
    const QVector<QDateTime> times =
        history->groupTextTimes(chat.getPersistentId(), self, storedText(message), copiesLooked);
    const qint64 messageMs = message.timestamp.toMSecsSinceEpoch();
    for (const QDateTime& time : times) {
        const QByteArray wireId =
            entryStore ? entryStore->wireId(Air::textEntryKey(chatKey(), self.toString(),
                                                              time.toMSecsSinceEpoch()))
                       : QByteArray();
        if (wireId == message.wireId) {
            return true;
        }
        if (wireId.isEmpty()
            && qAbs(time.toMSecsSinceEpoch() - messageMs) <= Air::syncedTextKnownMs) {
            return true;
        }
    }
    return false;
}

int ChatHistory::confirmRelayedAuthor(const ToxPk& author, const QByteArray& wireId,
                                      const QString& text)
{
    if (friendChat || author.isEmpty() || wireId.isEmpty()) {
        return 0;
    }
    if (canUseHistory()) {
        history->confirmGroupTextAuthor(chat.getPersistentId(), author,
                                        Air::unconfirmedAuthorStamp(wireId), text);
    }
    return sessionChatLog.confirmAuthor(author, wireId, text);
}

void ChatHistory::addPrivateEntry(const ToxPk& author, const QString& text, const QDateTime& time,
                                  const Air::PrivateEntry& entry)
{
    if (author.isEmpty() || text.isEmpty() || !time.isValid() || entry.isNull()) {
        return;
    }
    if (entryStore) {
        entryStore->markPrivateEntry(
            Air::textEntryKey(chatKey(), author.toString(), time.toMSecsSinceEpoch()), entry);
    }
    Message message;
    message.content = text;
    message.isAction = handleActionPrefix(message.content);
    message.timestamp = time;
    const QString name = author == coreIdHandler.getSelfPublicKey()
                             ? coreIdHandler.getUsername()
                             : chat.getDisplayedName(author);
    if (canUseHistory()) {
        history->addNewMessage(chat.getPersistentId(), storedText(message), author, time, true,
                               message.extensionSet, name);
    }
    sessionChatLog.onRelayedMessageReceived(author, name, message);
}

Air::PrivateEntry ChatHistory::privateEntry(ChatLogIdx idx) const
{
    if (friendChat || !entryStore || idx < getFirstIdx() || idx >= getNextIdx()) {
        return Air::PrivateEntry();
    }
    return privateEntryOf(at(idx));
}

Air::PrivateEntry ChatHistory::privateEntryOf(const ChatLogItem& item) const
{
    if (friendChat || !entryStore
        || item.getContentType() != ChatLogItem::ContentType::message) {
        return Air::PrivateEntry();
    }
    return entryStore->privateEntry(Air::textEntryKey(chatKey(), item.getSender().toString(),
                                                      item.getTimestamp().toMSecsSinceEpoch()));
}

QString ChatHistory::currentAuthorName(const ToxPk& author) const
{
    if (friendChat || author.isEmpty() || author == coreIdHandler.getSelfPublicKey()) {
        return QString();
    }
    const QString key = author.toString();
    const QString listed = chat.getDisplayedName(author);
    if (!Air::authorUnnamed(listed, key)) {
        return listed;
    }
    const QString known = entryStore ? entryStore->knownMemberName(chatKey(), key) : QString();
    if (Air::authorUnnamed(known, key)) {
        return QString();
    }
    // As the members show one known from before (GroupChatForm::refreshMembers).
    return friendList.decideNickname(author, known);
}

QString ChatHistory::relayedAuthorName(const ToxPk& author) const
{
    const QString known = currentAuthorName(author);
    if (!Air::authorUnnamed(known, author.toString()) || !canUseHistory()) {
        return known;
    }
    return history->lastAuthorName(author);
}

QString ChatHistory::loadedAuthorName(const ToxPk& author, const QString& keptName,
                                      QHash<ToxPk, QString>& namesNow) const
{
    // Our own entries are signed "You" whatever name they were kept with.
    if (author == coreIdHandler.getSelfPublicKey()) {
        return keptName;
    }
    if (friendChat) {
        // KHANDAQ (names, 30.11.2026): the contact with no name shows as the contacts list shows
        // them, "Contact #A1B2C3" (the item cleans every other name, ChatLogItem).
        return Names::keptName(keptName, author.toString(), Names::Role::Contact);
    }
    if (Air::authorUnnamed(keptName, author.toString())) {
        // Remembered even when the group names them now: nameUnnamedAuthors then names the rows
        // of the history too, at the next change of the members.
        unnamedAuthors.insert(author);
    }
    // KHANDAQ (inbox #76, 29.11.2026): an entry kept under an older name shows the one they have
    // now, asked once for each author of the entries loaded together; one nothing here knows any
    // more keeps the name it was kept with.
    auto now = namesNow.constFind(author);
    if (now == namesNow.constEnd()) {
        now = namesNow.insert(author, currentAuthorName(author));
    }
    return Air::authorUnnamed(now.value(), author.toString()) ? keptName : now.value();
}

void ChatHistory::showCurrentAuthorNames()
{
    if (friendChat) {
        return;
    }
    // The names toxcore lists now, not those of the members known here: those are kept later
    // (GroupChatForm::refreshMembers), and one who left keeps the name shown, which is newer.
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    const int renamed = sessionChatLog.renameAuthors([this, &self](const ToxPk& author) {
        return author == self ? QString() : chat.getDisplayedName(author);
    });
    if (renamed > 0) {
        qDebug() << "Entries that took the name their author has now:" << renamed;
    }
}

void ChatHistory::nameUnnamedAuthors()
{
    for (auto it = unnamedAuthors.begin(); it != unnamedAuthors.end();) {
        const ToxPk author = *it;
        const QString name = chat.getDisplayedName(author);
        if (Air::authorUnnamed(name, author.toString())) {
            ++it;
            continue;
        }
        const int named = sessionChatLog.nameAuthor(author, name);
        if (canUseHistory()) {
            history->nameUnnamedEntries(chat.getPersistentId(), author, name);
        }
        qDebug() << "Entries of" << author.toString().left(8) << "kept without a name took it:"
                 << named << "in this session";
        it = unnamedAuthors.erase(it);
    }
}

void ChatHistory::onMessageSent(DispatchedMessageId id, const Message& message)
{
    if (outbox) {
        queueSentMessage(id, message);
        return;
    }

    if (canUseHistory()) {
        auto selfPk = coreIdHandler.getSelfPublicKey();
        auto& chatId = chat.getPersistentId();

        auto content = message.content;
        if (message.isAction) {
            content = ChatForm::ACTION_PREFIX + content;
        }

        auto username = coreIdHandler.getUsername();

        auto onInsertion = [this, id](RowId historyId) { handleDispatchedMessage(id, historyId); };

        // KHANDAQ (inbox #137, 04.12.2026): a text of the group toxcore took at once, with the id
        // it gave it, is ours first-hand, with its row; one that waits is marked once it goes
        // (onMessageWireIdAssigned).
        history->addNewMessage(chatId, content, selfPk, message.timestamp, false,
                               message.extensionSet, username, onInsertion, msgV3IdOf(message),
                               ownMark(message.wireId));
        keepWireId(selfPk, message);
    }
    keepOwnEnd(message);

    sessionChatLog.onMessageSent(id, message);
}

void ChatHistory::onMessageComplete(DispatchedMessageId id)
{
    if (outbox) {
        const int at = queueIndexOf(id);
        if (at >= 0) {
            outbox->remove(queue[at].message.outboxId);
            queue.remove(at);
            emit queueChanged();
        }
    } else if (canUseHistory()) {
        completeMessage(id);
    }

    sessionChatLog.onMessageComplete(id);
}

void ChatHistory::onMessageBroken(DispatchedMessageId id, BrokenMessageReason reason)
{
    redispatchedRows.remove(id);
    bool queued = false;
    if (outbox) {
        // Marked before the log reports the change, so the conversation moves the message from
        // the log to the failed row in one step.
        const int at = queueIndexOf(id);
        if (at >= 0) {
            outbox->markFailed(queue[at].message.outboxId);
            queue[at].message.failed = true;
            queue[at].dispatched = false;
            queued = true;
        }
    } else if (canUseHistory()) {
        breakMessage(id, reason);
    }

    sessionChatLog.onMessageBroken(id, reason);

    if (queued) {
        emit queueChanged();
    }
}

void ChatHistory::onMessageWireIdAssigned(DispatchedMessageId id, const QByteArray& wireId)
{
    // A message that waited went: the reactions to it find it by the id it went with, now and
    // after the next start. One the log has not loaded keeps none.
    const Message* const message = sessionChatLog.onMessageWireIdAssigned(id, wireId);
    if (message && canUseHistory()) {
        keepWireId(coreIdHandler.getSelfPublicKey(), *message);
    }
    // KHANDAQ (inbox #137, 04.12.2026): a text of ours that waited is ours first-hand once it went:
    // the row a start sent again (dispatchUnsentMessages), or the row of the words shown, which
    // the queue of the database put in before.
    const auto restarted = redispatchedRows.find(id);
    const RowId restartedRow = restarted != redispatchedRows.end() ? *restarted : RowId{-1};
    if (restarted != redispatchedRows.end()) {
        redispatchedRows.erase(restarted);
    }
    const History::FirstHandMark mark = ownMark(wireId);
    if (!mark.isValid() || !canUseHistory()) {
        return;
    }
    if (restartedRow.get() != -1) {
        history->markFirstHand(restartedRow, mark);
    } else if (message) {
        history->markFirstHandText(chat.getPersistentId(), coreIdHandler.getSelfPublicKey(),
                                   message->timestamp, storedText(*message), mark);
    }
}

void ChatHistory::onMessageConfirmed(const ToxPk& member, const QByteArray& wireId)
{
    ChatLogIdx idx{0};
    if (!sessionChatLog.confirmOwnText(member, wireId, &idx) || !entryStore || !canUseHistory()) {
        return;
    }
    const ChatLogItem& item = sessionChatLog.at(idx);
    entryStore->setConfirmers(Air::textEntryKey(chatKey(), item.getSender().toString(),
                                                item.getTimestamp().toMSecsSinceEpoch()),
                              item.getContentAsMessage().confirmers);
}

bool ChatHistory::isShown(ChatLogIdx idx) const
{
    // Cancelled here, or deleted by its author, or of a member hidden here.
    if (cancelledIdx.contains(idx.get()) || !sessionChatLog.isShown(idx) || hidesEntry(idx)) {
        return false;
    }

    for (const auto& entry : queue) {
        if (entry.hasIdx && entry.idx == idx.get()) {
            return !entry.message.failed;
        }
    }
    return true;
}

bool ChatHistory::isCancelled(ChatLogIdx idx) const
{
    // KHANDAQ (GRP-09): a hidden member's entry is gone for the row, the search and the saved log
    // too, while it is hidden.
    return cancelledIdx.contains(idx.get()) || sessionChatLog.isCancelled(idx) || hidesEntry(idx);
}

bool ChatHistory::hidesAuthor(const ToxPk& author) const
{
    return !friendChat && !author.isEmpty() && hiddenAuthors.contains(author);
}

bool ChatHistory::hidesEntry(ChatLogIdx idx) const
{
    if (friendChat || hiddenAuthors.isEmpty() || idx < getFirstIdx() || idx >= getNextIdx()) {
        return false;
    }
    const ChatLogItem& item = at(idx);
    // Their joins, leaves and names make the lines of the group as before (3.3 rule 7).
    return item.getContentType() != ChatLogItem::ContentType::systemMessage
           && hidesAuthor(item.getSender());
}

Air::EntryMarks ChatHistory::shownMarks(const Air::EntryMarks& marks) const
{
    if (hiddenActors.isEmpty() || marks.reactions.isEmpty()) {
        return marks;
    }
    Air::EntryMarks shown = marks;
    shown.reactions.clear();
    for (const Air::Reaction& reaction : marks.reactions) {
        Air::Reaction kept = reaction;
        kept.actors.clear();
        for (const QString& actor : reaction.actors) {
            if (!hiddenActors.contains(actor)) {
                kept.actors.append(actor);
            }
        }
        if (!kept.actors.isEmpty()) {
            shown.reactions.append(kept);
        }
    }
    return shown;
}

void ChatHistory::readHiddenMembers(const QStringList& keys)
{
    if (friendChat) {
        return;
    }
    QSet<ToxPk> authors;
    QSet<QString> actors;
    for (const QString& key : keys) {
        // An entry of the old free-text list that is no key hides nobody.
        if (!Air::LocalStore::isPublicKey(key)) {
            continue;
        }
        authors.insert(ToxPk(key));
        actors.insert(Air::LocalStore::hashedKey(key));
    }
    if (authors == hiddenAuthors) {
        return;
    }
    hiddenAuthors = authors;
    hiddenActors = actors;
    // Section 3.4: everything of theirs comes back at once, in its place; and goes so.
    emit shownChanged();
}

bool ChatHistory::countedUnread(ChatLogIdx gone, int unread) const
{
    if (unread <= 0 || gone < getFirstIdx() || gone >= getNextIdx()) {
        return false;
    }
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    // In a group, ours are under the key of the profile or the one the group knows us by.
    const QStringList ours = friendChat ? QStringList() : ourBadgeKeys();
    int left = unread;
    for (size_t index = getNextIdx().get(); index-- > getFirstIdx().get() && left > 0;) {
        const ChatLogIdx idx(index);
        // The entry that went counts still; the others gone before count no more.
        const bool cancelled = cancelledIdx.contains(index) || sessionChatLog.isCancelled(idx);
        if (cancelled && idx != gone) {
            continue;
        }
        const ChatLogItem& item = at(idx);
        if (item.getContentType() == ChatLogItem::ContentType::systemMessage
            || item.getSender() == self || ours.contains(item.getSender().toString())
            || (!friendChat && idx != gone && hidesAuthor(item.getSender()))) {
            continue;
        }
        if (idx == gone) {
            return true;
        }
        --left;
    }
    return false;
}

int ChatHistory::unreadOf(const ToxPk& member, int unread) const
{
    if (friendChat || member.isEmpty() || unread <= 0) {
        return 0;
    }
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    const QStringList ours = ourBadgeKeys();
    // The entries the count stands for are the newest that counted; a few more are read for
    // those between them that counted nothing.
    const size_t first = getFirstIdx().get();
    const size_t readAtMost = static_cast<size_t>(unread) * 2 + 64;
    size_t read = 0;
    int left = unread;
    int theirs = 0;
    for (size_t index = getNextIdx().get(); index-- > first && left > 0 && read < readAtMost;) {
        ++read;
        const ChatLogIdx idx(index);
        if (cancelledIdx.contains(index) || sessionChatLog.isCancelled(idx)) {
            continue;
        }
        const ChatLogItem& item = at(idx);
        const ToxPk sender = item.getSender();
        if (item.getContentType() == ChatLogItem::ContentType::systemMessage || sender == self
            || ours.contains(sender.toString()) || (sender != member && hidesAuthor(sender))) {
            continue;
        }
        if (item.getContentType() == ChatLogItem::ContentType::fileTransfer
            && item.getContentAsFile().file.relayed) {
            continue;
        }
        --left;
        if (sender == member) {
            ++theirs;
        }
    }
    return theirs;
}

bool ChatHistory::toggleOwnReaction(ChatLogIdx idx, const QString& emoji, QString* ownAfter)
{
    if (!isShown(idx) || !sessionChatLog.toggleOwnReaction(idx, emoji, ownAfter)) {
        return false;
    }
    if (!entryStore || !canUseHistory()) {
        return true;
    }
    // Under the key applyEffect keeps the reactions of the others under.
    const ChatLogItem& item = sessionChatLog.at(idx);
    if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        const ChatLogFile& file = item.getContentAsFile();
        entryStore->setEntryMarks(Air::fileEntryKey(chatKey(), file.file.resumeFileId), file.marks);
    } else {
        entryStore->setEntryMarks(Air::textEntryKey(chatKey(), item.getSender().toString(),
                                                    item.getTimestamp().toMSecsSinceEpoch()),
                                  item.getContentAsMessage().marks);
    }
    return true;
}

SessionChatLog::EffectResult ChatHistory::applyEffect(const ToxPk& sender,
                                                      const Air::MessageEffect& effect,
                                                      const ToxPk& selfKey)
{
    using Change = SessionChatLog::EffectResult::Change;
    SessionChatLog::EffectResult result =
        sessionChatLog.applyEffect(sender, effect, selfKey, !friendChat);
    // KHANDAQ (task 19 B, 03.12.2026): a reaction to a message the conversation has not loaded
    // (it loads the newest 100 at the start) is kept with the marks of that message, which the
    // history finds; it was dropped, and with it the reaction to an older message of ours.
    if (effect.kind == Air::MessageEffect::Kind::Reaction && !result.matched) {
        result = reactUnloaded(sender, effect, selfKey);
    }
    if (result.change == Change::Deleted) {
        emit entryGone(result.timestamp);
    }
    noteEffect(sender, effect, result, selfKey);
    // KHANDAQ (beta feedback 2026-11-22): a member who missed a deletion relays the message again
    // from the history of the group, after a restart too: the deletion is kept for that copy, and
    // one of a message not loaded here erases it in the history. Ours never comes back as theirs,
    // and a text id of zeros is a message still on its way (SessionChatLog::applyEffect).
    if (effect.kind == Air::MessageEffect::Kind::Delete && !friendChat && canUseHistory()
        && sender != coreIdHandler.getSelfPublicKey() && sender != selfKey
        && effect.anchorId.count('\0') != effect.anchorId.size()) {
        history->addDeletion(chat.getPersistentId(), sender, effect.anchor, effect.anchorId);
        if (result.change == Change::None) {
            eraseUnloaded(sender, effect);
        }
    }
    if (result.change == Change::None || !canUseHistory()) {
        return result;
    }

    const ChatId& chatId = chat.getPersistentId();
    const bool isFile = effect.anchor == Air::MessageEffect::Anchor::File;
    const QString key = isFile ? Air::fileEntryKey(chatKey(), result.file.resumeFileId)
                               : Air::textEntryKey(chatKey(), result.author.toString(),
                                                   result.timestamp.toMSecsSinceEpoch());
    switch (result.change) {
    case Change::Edited: {
        Message after = result.before;
        after.content = effect.text;
        history->setMessageText(chatId, result.author, result.timestamp, storedText(result.before),
                                storedText(after));
        break;
    }
    case Change::Deleted:
        keepDeletion(result, isFile);
        return result;
    case Change::Reacted:
    case Change::None:
        break;
    }
    if (entryStore) {
        entryStore->setEntryMarks(key, result.marks);
    }
    return result;
}

void ChatHistory::keepDeletion(const SessionChatLog::EffectResult& result, bool isFile)
{
    const ChatId& chatId = chat.getPersistentId();
    if (isFile) {
        history->eraseFileEntry(chatId, result.file.resumeFileId);
    } else {
        history->setMessageText(chatId, result.author, result.timestamp, storedText(result.before),
                                QString());
    }
    // KHANDAQ (28.11.2026, inbox #10): a reply to it says it was deleted, after a restart too.
    history->addDeletedTarget(chatId, result.author, result.timestamp);
    if (entryStore) {
        const QString key = isFile ? Air::fileEntryKey(chatKey(), result.file.resumeFileId)
                                   : Air::textEntryKey(chatKey(), result.author.toString(),
                                                       result.timestamp.toMSecsSinceEpoch());
        entryStore->setEntryMarks(key, Air::EntryMarks());
        if (!isFile) {
            entryStore->setWireId(key, QByteArray());
        }
    }
}

bool ChatHistory::deleteEntry(ChatLogIdx idx)
{
    using Change = SessionChatLog::EffectResult::Change;
    const bool isFile = idx >= sessionChatLog.getFirstIdx() && idx < sessionChatLog.getNextIdx()
                        && sessionChatLog.at(idx).getContentType()
                               == ChatLogItem::ContentType::fileTransfer;
    const SessionChatLog::EffectResult result = sessionChatLog.removeEntry(idx);
    if (result.change != Change::Deleted) {
        return false;
    }
    emit entryGone(result.timestamp);
    if (badgeBook) {
        badgeBook->drop(chatKey(), isFile ? Air::fileEntryKey(chatKey(), result.file.resumeFileId)
                                          : Air::textEntryKey(chatKey(), result.author.toString(),
                                                              result.timestamp.toMSecsSinceEpoch()));
    }
    if (!canUseHistory()) {
        return true;
    }
    // In a group a member who missed it relays it again from the history of the group: someone
    // else's message deleted here stays deleted (History::addDeletion), as one its author deleted.
    const QByteArray anchorId = isFile ? result.file.resumeFileId : result.before.wireId;
    if (!friendChat && result.author != coreIdHandler.getSelfPublicKey() && !anchorId.isEmpty()
        && anchorId.count('\0') != anchorId.size()) {
        history->addDeletion(chat.getPersistentId(), result.author,
                             isFile ? Air::MessageEffect::Anchor::File
                                    : Air::MessageEffect::Anchor::Text,
                             anchorId);
    }
    keepDeletion(result, isFile);
    return true;
}

void ChatHistory::dropPreview(const QByteArray& fileId, const ToxPk& author)
{
    const SessionChatLog::EffectResult result =
        sessionChatLog.removeFileEntry(fileId, ToxFile::RECEIVING);
    if (result.change == SessionChatLog::EffectResult::Change::Deleted) {
        emit entryGone(result.timestamp);
    }
    if (canUseHistory()) {
        history->eraseFileEntry(chat.getPersistentId(), fileId, author);
    }
}

bool ChatHistory::clearHistory()
{
    QVector<History::KeptAnchor> anchors;
    // Only the members of a group relay its last hours: a person sends nothing back.
    if (!friendChat && canUseHistory()) {
        anchors = history->anchorsSince(chat.getPersistentId(),
                                        QDateTime::currentMSecsSinceEpoch() - clearedKeepMs);
    }
    // KHANDAQ (17.12.2026): the files of the conversation, read while their rows are there, go with
    // it (setFilesGo); one still coming or going stays with its transfer.
    QVector<History::ChatFile> files;
    if (!filesMediaRoot.isEmpty() && canUseHistory()) {
        for (const History::ChatFile& file : history->chatFiles(chat.getPersistentId())) {
            ToxFile shown;
            const bool underway = sessionChatLog.findFileEntry(file.fileId, file.direction, &shown)
                                  && shown.status != ToxFile::BROKEN
                                  && shown.status != ToxFile::CANCELED
                                  && shown.status != ToxFile::FINISHED;
            if (!underway) {
                files.append(file);
            }
        }
    }
    // Also while nothing is kept any more: what was kept before goes.
    if (history && !history->clearChatMessages(chat.getPersistentId())) {
        return false;
    }
    // KHANDAQ (task 19C, CNT-12): between two people what still waits for them goes too: the
    // dispatcher lets go of it, as Cancel in the tray has it. Its queue rows go now and are not
    // kept as cancelled: the history rows they name went just now, and by the next start their
    // numbers may be a new message's (Outbox::purgeCancelled).
    if (friendChat) {
        const QVector<QueueEntry> waiting = queue;
        queue.clear();
        for (const QueueEntry& entry : waiting) {
            if (entry.dispatched) {
                dispatcher.cancelMessage(entry.dispatchId);
            }
        }
        if (outbox) {
            outbox->removeChat(chat.getPersistentId());
        }
        queuedHistoryRows.clear();
        if (!waiting.isEmpty()) {
            emit queueChanged();
        }
    }
    keepCleared(anchors);
    // The rows these named went; the callbacks of the ones queued before ran by now.
    dispatchedMessageRowIdMap.clear();
    redispatchedRows.clear();
    unnamedAuthors.clear();
    systemCount = 0;
    sessionChatLog.hideAll();
    historyBase = sessionChatLog.getNextIdx();
    unheldNewestMs = 0;
    if (badgeBook) {
        badgeBook->clear(chatKey());
    }
    if (!files.isEmpty()) {
        Air::ChatFiles::removeGone(*history, chat.getPersistentId(), files, filesMediaRoot, fileLetGo);
    }
    emit cleared();
    return true;
}

void ChatHistory::keepCleared(const QVector<History::KeptAnchor>& anchors)
{
    const ChatId& chatId = chat.getPersistentId();
    for (const History::KeptAnchor& kept : anchors) {
        if (!kept.fileId.isEmpty()) {
            history->addDeletion(chatId, kept.author, Air::MessageEffect::Anchor::File,
                                 kept.fileId);
            continue;
        }
        // The id the group gave the text: the entry store keeps it, or the mark of its author.
        QByteArray wireId =
            entryStore ? entryStore->wireId(Air::textEntryKey(chatKey(), kept.author.toString(),
                                                              kept.time.toMSecsSinceEpoch()))
                       : QByteArray();
        if (wireId.isEmpty()) {
            Air::readUnconfirmedAuthorStamp(kept.stamp, &wireId);
        }
        if (wireId.count('\0') != wireId.size()) {
            history->addDeletion(chatId, kept.author, Air::MessageEffect::Anchor::Text, wireId);
        }
    }
}

int ChatHistory::systemMessageCount() const
{
    if (!canUseHistory()) {
        return sessionChatLog.systemMessageCount();
    }
    if (systemCount < 0) {
        systemCount = history->countSystemMessages(chat.getPersistentId());
    }
    return systemCount;
}

void ChatHistory::removeSystemMessages()
{
    if (history) {
        history->eraseSystemMessages(chat.getPersistentId());
    }
    systemCount = 0;
    sessionChatLog.removeSystemMessages();
}

QVector<Air::Attachment> ChatHistory::attachments(const Air::AttachmentPlace& place, int count,
                                                  bool byTime, bool* failed) const
{
    bool broke = false;
    const auto read = [this, byTime, &broke](const Air::AttachmentPlace& from, int most) {
        if (!canUseHistory()) {
            return sessionChatLog.attachments(from, most, byTime, &broke);
        }
        QVector<Air::Attachment> page =
            history->getAttachments(chat.getPersistentId(), from, most, byTime, &broke);
        // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5): a file of theirs under way stands as
        // its entry shows it: its row says only how it started and how it ended.
        for (Air::Attachment& file : page) {
            ToxFile live;
            if (!file.ours && file.transfer != Air::ChatGallery::Transfer::Done
                && sessionChatLog.findFileEntry(file.fileId, ToxFile::RECEIVING, &live)) {
                const QString name = file.authorName;
                file = Air::attachmentOf(file.order, file.timeMs, file.author, live, name);
            }
        }
        return page;
    };
    if (friendChat || hiddenAuthors.isEmpty() || count <= 0) {
        const QVector<Air::Attachment> page = read(place, count);
        if (broke && failed) {
            *failed = true;
        }
        return broke ? QVector<Air::Attachment>() : page;
    }
    // KHANDAQ (GRP-09, 10.12.2026): the files of a member hidden here are kept and not listed;
    // the page reads on past them, so that a short page still means the end.
    QVector<Air::Attachment> kept;
    Air::AttachmentPlace from = place;
    for (;;) {
        const QVector<Air::Attachment> page = read(from, count);
        if (broke) {
            if (failed) {
                *failed = true;
            }
            return {};
        }
        for (const Air::Attachment& file : page) {
            if (!Air::LocalStore::isPublicKey(file.author.toUpper())
                || !hidesAuthor(ToxPk(file.author.toUpper()))) {
                kept.append(file);
                if (kept.size() == count) {
                    return kept;
                }
            }
        }
        if (page.size() < count) {
            return kept;
        }
        from = Air::AttachmentPlace(page.last());
    }
}

QVector<Air::DeletedTarget> ChatHistory::deletedTargets() const
{
    QVector<Air::DeletedTarget> targets;
    if (canUseHistory()) {
        targets = history->deletedTargets(chat.getPersistentId());
    }
    // The session log tells of a deletion before the history keeps it (applyEffect), so a mark of
    // this run may be in both: the nearest decides, and twice is the same as once.
    const QVector<Air::DeletedTarget> ofThisRun = sessionChatLog.deletedTargets();
    if (!ofThisRun.isEmpty()) {
        targets += ofThisRun;
    }
    return targets;
}

void ChatHistory::entriesDated(qint64 fromMs, qint64 toMs, const EntryFilter& keep,
                               const EntryTaker& take) const
{
    if (!canUseHistory()) {
        IChatLog::entriesDated(fromMs, toMs, keep, take);
        return;
    }
    const ChatLogIdx held = std::max(historyBase, sessionChatLog.getFirstIdx());
    const ChatId& chatId = chat.getPersistentId();
    if (held > historyBase && unheldNewestMs < 0) {
        unheldNewestMs = history->getNewestTimeAmongFirst(chatId, held.get());
    }
    if (held > historyBase && fromMs <= unheldNewestMs) {
        const QList<History::DatedEntry> unheld =
            history->getEntriesForChatDated(chatId, QDateTime::fromMSecsSinceEpoch(fromMs),
                                            QDateTime::fromMSecsSinceEpoch(toMs), held.get());
        for (const History::DatedEntry& dated : unheld) {
            // Deleted by its author (loadHistoryIntoSessionChatLog), taken back here, or failed:
            // the conversation would not show it.
            const bool erased = dated.file ? dated.fileName.isEmpty() && dated.filePath.isEmpty()
                                           : dated.text.isEmpty();
            if (erased || !rowShown(dated.id)) {
                continue;
            }
            const ChatLogItem item = datedItem(dated, friendChat);
            // KHANDAQ (GRP-09): nor an entry of a member hidden here.
            if (!hidesAuthor(item.getSender()) && keep(item)) {
                // KHANDAQ (29.11.2026, review): by its row: its index costs a count of the
                // history, which idxOf makes for the one a search settles on.
                take(DatedPlace(held, dated.id.get(), !privateEntryOf(item).isNull()), item);
            }
        }
    }
    // Those held, as the conversation shows them.
    entriesDatedIn(held, getNextIdx(), fromMs, toMs, keep, take);
}

ChatLogIdx ChatHistory::idxOf(const DatedPlace& place) const
{
    if (place.row < 0 || !canUseHistory()) {
        return place.idx;
    }
    return historyBase + history->getIndexInChat(chat.getPersistentId(), RowId{place.row});
}

qint64 ChatHistory::newestTimeIn(ChatLogIdx first, ChatLogIdx end) const
{
    const ChatLogIdx held = std::max(historyBase, sessionChatLog.getFirstIdx());
    // The history counts its rows from the first of the chat: a start past it is held already
    // (the transcript asks from the first entry, or from a clear, which came after what it held).
    if (!canUseHistory() || first != historyBase || held <= first || end <= first) {
        return IChatLog::newestTimeIn(first, end);
    }
    const ChatLogIdx unheldEnd = std::min(end, held);
    qint64 newest = history->getNewestTimeAmongFirst(chat.getPersistentId(), unheldEnd.get());
    if (end > held) {
        newest = std::max(newest, IChatLog::newestTimeIn(held, end));
    }
    return newest;
}

IChatLog::SearchSource ChatHistory::searchSource() const
{
    SearchSource source{std::max(historyBase, sessionChatLog.getFirstIdx()), {}};
    // KHANDAQ (parity GRP-06): since a clear every entry is held.
    if (!canUseHistory() || source.held <= historyBase) {
        return source;
    }
    // What rowShown and hidesAuthor ask, copied for the thread that reads: the rows taken back
    // here or failed, and the members hidden here.
    QSet<int64_t> rowsNotShown = cancelledHistoryRows;
    for (const QueueEntry& entry : queue) {
        if (entry.message.failed && entry.historyId.get() >= 0) {
            rowsNotShown.insert(entry.historyId.get());
        }
    }
    const QSet<ToxPk> hidden = friendChat ? QSet<ToxPk>() : hiddenAuthors;
    History* const keeper = history;
    const ChatIdPtr chatId(chat.getPersistentId().clone());
    const size_t count = source.held.get();
    source.unheld = [keeper, chatId, count, rowsNotShown,
                     hidden](const std::function<bool()>& cancelled) {
        QVector<Air::ChatSearch::Entry> entries;
        const QList<History::DatedEntry> rows = keeper->getEntriesAmongFirst(*chatId, count);
        entries.reserve(rows.size());
        int read = 0;
        for (const History::DatedEntry& row : rows) {
            if (++read % 256 == 0 && cancelled && cancelled()) {
                break;
            }
            // As entriesDated gives them: not one deleted by its author (as the conversation loads
            // it), taken back here, failed, or of a member hidden here (GRP-09).
            const bool erased = row.file ? row.fileName.isEmpty() && row.filePath.isEmpty()
                                         : row.text.isEmpty();
            if (erased || rowsNotShown.contains(row.id.get())
                || (!row.sender.isEmpty() && hidden.contains(row.sender))) {
                continue;
            }
            Air::ChatSearch::Entry entry;
            entry.timeMs = timeMsOf(row.timestamp);
            entry.order = row.id.get();
            entry.held = false;
            if (row.file) {
                entry.words = row.fileName;
            } else {
                // A text as the conversation loads it (datedItem), an action without its prefix.
                QString content = row.text;
                handleActionPrefix(content);
                entry.words = Air::entryWords(content);
            }
            entries.append(entry);
        }
        return entries;
    };
    return source;
}

ChatLogIdx ChatHistory::firstHeldIdx() const
{
    return sessionChatLog.getFirstIdx();
}

bool ChatHistory::rowShown(RowId historyId) const
{
    if (cancelledHistoryRows.contains(historyId.get())) {
        return false;
    }
    for (const auto& entry : queue) {
        if (entry.historyId == historyId) {
            return !entry.message.failed;
        }
    }
    return true;
}

bool ChatHistory::isDeleted(const ToxPk& author, Air::MessageEffect::Anchor anchor,
                            const QByteArray& anchorId) const
{
    return !friendChat && canUseHistory()
           && history->isDeleted(chat.getPersistentId(), author, anchor, anchorId);
}

bool ChatHistory::keepsReceivedFile(const ToxPk& sender, const QByteArray& fileId) const
{
    return !friendChat && canUseHistory() && !sender.isEmpty() && !fileId.isEmpty()
           && history->hasReceivedFile(chat.getPersistentId(), sender, fileId);
}

ToxPk ChatHistory::receivedFileSender(const QByteArray& fileId) const
{
    if (friendChat || !canUseHistory() || fileId.isEmpty()) {
        return ToxPk();
    }
    return history->receivedFileSender(chat.getPersistentId(), fileId);
}

QString ChatHistory::memberNameNow(const ToxPk& member, bool withHistory) const
{
    return withHistory ? relayedAuthorName(member) : currentAuthorName(member);
}

void ChatHistory::takeWrittenTime(const ToxPk& sender, const Air::WrittenTime::Written& written,
                                  qint64 nowMs)
{
    if (friendChat || sender.isEmpty() || written.wireId.size() != groupTextIdLength) {
        return;
    }
    const QByteArray key = liveTextKey(sender, written.wireId);
    if (std::find(liveTexts.cbegin(), liveTexts.cend(), key) == liveTexts.cend()) {
        // Its text has not come: it waits for it 60 s (onMessageReceived). A text relayed from the
        // history came no other way, and keeps its record's time.
        writtenWaiting.hold(sender.toString(), written, nowMs);
        return;
    }
    const QString from = sender.toString();
    const auto takes = [&sender, &from, &written](const Message& message) {
        return Air::WrittenTime::takes(writtenText(sender, message), from, written);
    };
    if (!sessionChatLog.dateText(sender, written.wireId,
                                 QDateTime::fromMSecsSinceEpoch(written.writtenMs), takes)) {
        return;
    }
    if (canUseHistory()) {
        history->setGroupTextWritten(chat.getPersistentId(), sender, written.wireId,
                                     written.writtenMs);
    }
}

int ChatHistory::writtenTimesWaiting(qint64 nowMs)
{
    return writtenWaiting.count(nowMs);
}

bool ChatHistory::holdsGroupText(const ToxPk& author, const QByteArray& wireId,
                                 qint64 sinceMs) const
{
    if (friendChat || !canUseHistory() || wireId.isEmpty()) {
        return false;
    }
    // The entry store keeps the id of the last texts of the groups (LocalStore::wireLimit), and
    // the mark of an author nothing proved keeps it too.
    const QVector<History::KeptText> texts =
        history->textsOf(chat.getPersistentId(), author, Air::LocalStore::wireLimit, sinceMs);
    for (const History::KeptText& kept : texts) {
        const QString key =
            Air::textEntryKey(chatKey(), author.toString(), kept.time.toMSecsSinceEpoch());
        QByteArray stampedWireId;
        const bool unconfirmed = Air::readUnconfirmedAuthorStamp(kept.stamp, &stampedWireId);
        const QByteArray keptWireId = entryStore ? entryStore->wireId(key) : QByteArray();
        if ((keptWireId.isEmpty() ? stampedWireId : keptWireId) != wireId) {
            continue;
        }
        if (!unconfirmed || (entryStore && entryStore->entryMarks(key).edited)) {
            return true;
        }
    }
    return false;
}

void ChatHistory::eraseUnloaded(const ToxPk& author, const Air::MessageEffect& effect)
{
    const ChatId& chatId = chat.getPersistentId();
    if (effect.anchor == Air::MessageEffect::Anchor::File) {
        // Only a file the author sent: nothing here checked who sent this one.
        history->eraseFileEntry(chatId, effect.anchorId, author);
        if (badgeBook) {
            badgeBook->drop(chatKey(), Air::fileEntryKey(chatKey(), effect.anchorId));
        }
        return;
    }
    // The history keeps no id of a group's text; the entry store keeps those of the last texts of
    // the groups (LocalStore::wireLimit), so a text with one is among its author's last ones.
    if (!entryStore) {
        return;
    }
    const QVector<History::KeptText> texts =
        history->textsOf(chatId, author, Air::LocalStore::wireLimit);
    for (const History::KeptText& kept : texts) {
        const QString key =
            Air::textEntryKey(chatKey(), author.toString(), kept.time.toMSecsSinceEpoch());
        if (entryStore->wireId(key) != effect.anchorId) {
            continue;
        }
        history->setMessageText(chatId, author, kept.time, kept.text, QString());
        entryStore->setEntryMarks(key, Air::EntryMarks());
        entryStore->setWireId(key, QByteArray());
        history->addDeletedTarget(chatId, author, kept.time);
        if (badgeBook) {
            badgeBook->drop(chatKey(), key);
        }
        qDebug() << "A deletion in a group erased a text the conversation has not loaded";
        emit targetDeleted();
        return;
    }
}

SessionChatLog::EffectResult ChatHistory::reactUnloaded(const ToxPk& sender,
                                                        const Air::MessageEffect& effect,
                                                        const ToxPk& selfKey) const
{
    using Anchor = Air::MessageEffect::Anchor;
    SessionChatLog::EffectResult result;
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    // One of ours coming back changes nothing, as in the log (SessionChatLog::applyEffect).
    if (!canUseHistory() || entryStore == nullptr || effect.anchorId.isEmpty() || sender == self
        || sender == selfKey) {
        return result;
    }
    const UnloadedEntry entry = findUnloaded(sender, effect, selfKey);
    if (entry.timeMs < 0) {
        return result;
    }
    const bool isFile = effect.anchor == Anchor::File;
    const QString key =
        isFile ? Air::fileEntryKey(chatKey(), effect.anchorId)
               : Air::textEntryKey(chatKey(), entry.author.toString(), entry.timeMs);
    Air::EntryMarks marks = entryStore->entryMarks(key);
    const QString actor = Air::LocalStore::hashedKey(sender.toString());
    const QString emojiBefore = marks.emojiOf(actor);
    const bool changed = friendChat ? marks.react(actor, effect.emoji, effect.add)
                                    : marks.reactAt(actor, effect.emoji, effect.add, effect.time);
    result.matched = true;
    if (!changed) {
        return result;
    }
    result.change = SessionChatLog::EffectResult::Change::Reacted;
    result.author = entry.author;
    result.timestamp = QDateTime::fromMSecsSinceEpoch(entry.timeMs);
    result.marks = marks;
    if (isFile) {
        result.file.resumeFileId = effect.anchorId;
        result.file.fileName = entry.words;
    } else {
        result.before.content = entry.words;
        result.before.timestamp = result.timestamp;
        result.before.wireId = effect.anchorId;
    }
    result.reactedToOwn = entry.ours && effect.add && emojiBefore != effect.emoji
                          && marks.emojiOf(actor) == effect.emoji;
    qDebug() << "A reaction to a message the conversation has not loaded is kept with its marks";
    return result;
}

ChatHistory::UnloadedEntry ChatHistory::findUnloaded(const ToxPk& sender,
                                                     const Air::MessageEffect& effect,
                                                     const ToxPk& selfKey) const
{
    using Anchor = Air::MessageEffect::Anchor;
    UnloadedEntry entry;
    const ChatId& chatId = chat.getPersistentId();
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    // A group names whose message it is by their key in the group (readGroupPacket); a packet
    // between two people names nobody.
    const ToxPk named = effect.author.size() == ToxPk::size ? ToxPk(effect.author) : ToxPk();
    Air::SeenAnchor anchor;
    anchor.anchor = effect.anchor;
    anchor.id = effect.anchorId;
    if (friendChat || effect.anchor == Anchor::File) {
        // Between two people a text is known by its msgV3 id; a file anywhere by its Tox file id.
        // Ours went the way of SENDING, theirs came the way of RECEIVING.
        // A text or a file its sender deleted keeps no words, nor name (keepDeletion): none.
        History::KeptItem kept = history->keptItem(chatId, self, anchor, ToxFile::SENDING);
        entry.ours = kept.timeMs >= 0;
        entry.author = self;
        // A group names ours by the key we have in it now, as the log matches it.
        if (entry.ours && !friendChat && effect.author != selfKey.getByteArray()) {
            return UnloadedEntry();
        }
        if (!entry.ours) {
            entry.author = friendChat ? sender : named;
            kept = entry.author.isEmpty()
                       ? History::KeptItem()
                       : history->keptItem(chatId, entry.author, anchor, ToxFile::RECEIVING);
        }
        if (!kept.words.isEmpty()) {
            entry.timeMs = kept.timeMs;
            entry.words = kept.words;
        }
        return entry;
    }

    // A text of a group: the history keeps no id of it. The entry store keeps the ids of the last
    // texts of the groups (LocalStore::wireLimit), as eraseUnloaded looks them up; for one of ours
    // the ledger of what we sent (History::ownSentText) keeps the id with the time it went and a
    // hash of its words, for the newest Air::ownSentTextsPerGroup of the group.
    const bool ours = !selfKey.isEmpty() && effect.author == selfKey.getByteArray();
    const ToxPk author = ours ? self : named;
    if (author.isEmpty()) {
        return entry;
    }
    entry.author = author;
    entry.ours = ours;
    const QVector<History::KeptText> texts =
        history->textsOf(chatId, author, Air::LocalStore::wireLimit);
    for (const History::KeptText& kept : texts) {
        const qint64 timeMs = kept.time.toMSecsSinceEpoch();
        if (entryStore->wireId(Air::textEntryKey(chatKey(), author.toString(), timeMs))
            == effect.anchorId) {
            entry.timeMs = timeMs;
            entry.words = kept.text;
            return entry;
        }
    }
    Air::OwnSentText sent;
    if (!ours
        || !history->ownSentText(chatId.getByteArray(), Air::groupMessageIdOf(effect.anchorId),
                                 &sent)
        || sent.author != effect.author) {
        return entry;
    }
    // The text was kept as Send was pressed, at most when it went (a text waits while the group
    // is not connected): the newest of ours kept until the end of that second with the words that
    // went, an action without its prefix (OwnGroupLedger::fill).
    constexpr int textsLooked = 64;
    const QVector<History::KeptText> before =
        history->textsOf(chatId, self, textsLooked, 0, sent.sentSecs * 1000 + 999);
    for (const History::KeptText& kept : before) {
        QString words = kept.text;
        if (words.startsWith(ChatForm::ACTION_PREFIX, Qt::CaseInsensitive)) {
            words.remove(0, ChatForm::ACTION_PREFIX.size());
        }
        if (Air::ownSentHash(words.toUtf8()) == sent.sha256) {
            entry.timeMs = kept.time.toMSecsSinceEpoch();
            entry.words = kept.text;
            return entry;
        }
    }
    return entry;
}

void ChatHistory::setBadgeBook(ChatBadgeBook* book, std::function<ToxPk()> groupSelfKey,
                               std::function<bool(qint64)> unseenAt)
{
    badgeBook = book;
    badgeSelfKey = std::move(groupSelfKey);
    badgeUnseenAt = std::move(unseenAt);
}

QStringList ChatHistory::ourBadgeKeys() const
{
    const ToxPk key = badgeSelfKey ? badgeSelfKey() : ToxPk();
    return key.isEmpty() ? QStringList() : QStringList{key.toString()};
}

void ChatHistory::noteMention(const ToxPk& author, const Message& message)
{
    if (!badgeBook || friendChat) {
        return;
    }
    const QStringList ours = ourBadgeKeys();
    Air::MentionFacts facts;
    facts.group = true;
    facts.ours = author == coreIdHandler.getSelfPublicKey() || ours.contains(author.toString());
    // KHANDAQ (GRP-09): a hidden member's text is kept and makes no mark (3.3 rule 2). A private
    // message does not come this way (addPrivateEntry).
    facts.authorBlocked = hidesAuthor(author);
    facts.keyListed = Air::keyListed(message.content, ours);
    facts.repliesToUs = Air::repliesToUs(message.content, ours);
    if (!Air::mentionsUs(facts)) {
        return;
    }
    const qint64 timeMs = message.timestamp.toMSecsSinceEpoch();
    badgeBook->addMention(chatKey(), Air::textEntryKey(chatKey(), author.toString(), timeMs),
                         timeMs, Air::LocalStore::hashedKey(author.toString()));
}

void ChatHistory::noteEffect(const ToxPk& sender, const Air::MessageEffect& effect,
                             const SessionChatLog::EffectResult& result, const ToxPk& selfKey)
{
    using Change = SessionChatLog::EffectResult::Change;
    if (!badgeBook || result.change == Change::None) {
        return;
    }
    const bool isFile = effect.anchor == Air::MessageEffect::Anchor::File;
    const QString key =
        isFile ? Air::fileEntryKey(chatKey(), result.file.resumeFileId)
               : Air::textEntryKey(chatKey(), result.author.toString(),
                                   result.timestamp.toMSecsSinceEpoch());
    switch (result.change) {
    case Change::Deleted:
        badgeBook->drop(chatKey(), key);
        return;
    case Change::Reacted: {
        // KHANDAQ (GRP-09): a reaction of a member hidden here is kept and makes no mark (3.3
        // rules 2 and 4); those they made before went as they were hidden (ChatBadgeBook::dropActor).
        if (hidesAuthor(sender)) {
            return;
        }
        const bool fromUs = sender == coreIdHandler.getSelfPublicKey()
                            || (!selfKey.isEmpty() && sender == selfKey);
        const QString actor = Air::LocalStore::hashedKey(sender.toString());
        const QString emoji = result.marks.emojiOf(actor);
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): an emoji the rules hide is no mark of the list.
        if (result.reactedToOwn && Air::reactionCounts(true, fromUs, false) && EmojiShown::offered(emoji)) {
            // An emoji of theirs that is new on a message of ours (r1, r6, r15).
            badgeBook->setReaction(chatKey(), key, result.timestamp.toMSecsSinceEpoch(), actor,
                                   emoji);
        } else if (emoji.isEmpty()) {
            // Taken back: the new one goes, if it was not seen yet (r5, r7).
            badgeBook->setReaction(chatKey(), key, result.timestamp.toMSecsSinceEpoch(), actor,
                                   QString());
        }
        // The same emoji again (a copy, a resend, a newer time of a group packet) is no new one
        // (r8).
        return;
    }
    case Change::Edited: {
        if (friendChat) {
            return;
        }
        const QStringList ours = ourBadgeKeys();
        Air::MentionFacts facts;
        facts.group = true;
        facts.ours = result.author == coreIdHandler.getSelfPublicKey()
                     || ours.contains(result.author.toString());
        facts.authorBlocked = hidesAuthor(result.author);
        facts.keyListed = Air::keyListed(effect.text, ours);
        facts.repliesToUs = Air::repliesToUs(effect.text, ours);
        const qint64 timeMs = result.timestamp.toMSecsSinceEpoch();
        const bool unseen = badgeUnseenAt && badgeUnseenAt(timeMs);
        switch (Air::mentionAfterEdit(badgeBook->holdsMention(chatKey(), key), unseen,
                                      Air::mentionsUs(facts))) {
        case Air::MentionEdit::Add:
            badgeBook->addMention(chatKey(), key, timeMs,
                                  Air::LocalStore::hashedKey(result.author.toString()));
            break;
        case Air::MentionEdit::Drop:
            badgeBook->dropMention(chatKey(), key);
            break;
        case Air::MentionEdit::None:
            break;
        }
        return;
    }
    case Change::None:
        return;
    }
}

QString ChatHistory::chatKey() const
{
    return chat.getPersistentId().toString();
}

void ChatHistory::keepWireId(const ToxPk& author, const Message& message)
{
    // Between two people the history keeps the msgV3 id itself (msgV3IdOf).
    if (!entryStore || message.wireId.isEmpty() || friendChat) {
        return;
    }
    entryStore->setWireId(Air::textEntryKey(chatKey(), author.toString(),
                                            message.timestamp.toMSecsSinceEpoch()),
                          message.wireId);
}

History::FirstHandMark ChatHistory::liveMark(const ToxPk& author,
                                             const QByteArray& messageId) const
{
    History::FirstHandMark mark;
    if (!friendChat) {
        mark.author = author;
        mark.messageId = messageId;
    }
    return mark;
}

History::FirstHandMark ChatHistory::ownMark(const QByteArray& messageId) const
{
    History::FirstHandMark mark;
    // No key asked of toxcore for a text that has no id yet.
    if (!friendChat && !messageId.isEmpty()) {
        mark.own = true;
        mark.author = dispatcher.groupSelfKey();
        mark.messageId = messageId;
    }
    return mark;
}

QByteArray ChatHistory::msgV3IdOf(const Message& message) const
{
    return friendChat ? message.wireId : QByteArray();
}

qint64 ChatHistory::ownItemTime(const Air::SeenAnchor& anchor) const
{
    if (!friendChat || anchor.isEmpty()) {
        return -1;
    }
    // The log first, as the conversation shows it: it took a file a moment after its history row
    // (onFileUpdated). An older message, or one of an earlier launch, is in the history alone.
    const ToxPk selfPk = coreIdHandler.getSelfPublicKey();
    const qint64 shown = loggedItemTime(selfPk, anchor);
    if (shown >= 0 || !canUseHistory()) {
        return shown;
    }
    return history->ownItemTime(chat.getPersistentId(), selfPk, anchor);
}

qint64 ChatHistory::loggedItemTime(const ToxPk& selfPk, const Air::SeenAnchor& anchor) const
{
    const bool isFile = anchor.anchor == Air::MessageEffect::Anchor::File;
    for (auto idx = sessionChatLog.getNextIdx(); idx > sessionChatLog.getFirstIdx();) {
        idx = idx - 1;
        const ChatLogItem& item = sessionChatLog.at(idx);
        if (isFile && item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
            const ChatLogFile& file = item.getContentAsFile();
            if (file.file.direction == ToxFile::SENDING && file.file.resumeFileId == anchor.id) {
                return file.timestamp.toMSecsSinceEpoch();
            }
        } else if (!isFile && item.getContentType() == ChatLogItem::ContentType::message
                   && item.getSender() == selfPk
                   && item.getContentAsMessage().message.wireId == anchor.id) {
            return item.getContentAsMessage().message.timestamp.toMSecsSinceEpoch();
        }
    }
    return -1;
}

Air::SeenAnchor ChatHistory::newestIncomingAnchor() const
{
    if (!friendChat) {
        return {};
    }
    const ToxPk selfPk = coreIdHandler.getSelfPublicKey();
    if (canUseHistory()) {
        return history->newestIncomingAnchor(chat.getPersistentId(), selfPk);
    }

    // Without the history, this launch's messages are all there is.
    for (auto idx = sessionChatLog.getNextIdx(); idx > sessionChatLog.getFirstIdx();) {
        idx = idx - 1;
        if (!sessionChatLog.isShown(idx)) {
            continue;
        }
        const ChatLogItem& item = sessionChatLog.at(idx);
        Air::SeenAnchor anchor;
        if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
            const ChatLogFile& file = item.getContentAsFile();
            if (file.file.direction == ToxFile::RECEIVING) {
                anchor.anchor = Air::MessageEffect::Anchor::File;
                anchor.id = file.file.resumeFileId;
                anchor.timeMs = file.timestamp.toMSecsSinceEpoch();
            }
        } else if (item.getContentType() == ChatLogItem::ContentType::message
                   && item.getSender() != selfPk) {
            const Message& message = item.getContentAsMessage().message;
            anchor.id = message.wireId;
            anchor.timeMs = message.timestamp.toMSecsSinceEpoch();
        }
        if (!anchor.isEmpty()) {
            return anchor;
        }
    }
    return {};
}

bool ChatHistory::findFileEntry(const QByteArray& fileId, ToxFile::FileDirection direction,
                                ToxFile* found) const
{
    return sessionChatLog.findFileEntry(fileId, direction, found);
}

void ChatHistory::autoDeleteLetGo(const Air::AutoDelete::End& end,
                                  const std::function<void(const QString&)>& letGo) const
{
    if (end.kind != Air::AutoDelete::kindFile || !letGo) {
        return;
    }
    QString named;
    for (const ToxFile::FileDirection direction : {ToxFile::SENDING, ToxFile::RECEIVING}) {
        ToxFile file;
        if (!sessionChatLog.findFileEntry(end.anchor, direction, &file) || file.filePath.isEmpty()
            || file.filePath == named) {
            continue;
        }
        named = file.filePath;
        letGo(file.filePath);
    }
}

bool ChatHistory::holdsSentFileEntry(const QByteArray& fileId, qint64 sentMs) const
{
    if (sessionChatLog.findFileEntry(fileId, ToxFile::SENDING, nullptr)) {
        return true;
    }
    if (!canUseHistory() || sentMs < 0) {
        return false;
    }
    const size_t before = history->getNumMessagesForChatBeforeDate(
        chat.getPersistentId(), QDateTime::fromMSecsSinceEpoch(sentMs));
    ensureIdxInSessionChatLog(ChatLogIdx(before));
    return sessionChatLog.findFileEntry(fileId, ToxFile::SENDING, nullptr);
}

bool ChatHistory::laterFileGoesTo(const ToxFile& file) const
{
    return canUseHistory()
           && history->laterFileGoesTo(chat.getPersistentId(), file.resumeFileId, file.filePath);
}

void ChatHistory::setAutoDelete(Air::AutoDelete::People* people)
{
    autoDelete = people;
}

void ChatHistory::setFilesGo(const QString& mediaRoot, std::function<void(const QString&)> letGo)
{
    filesMediaRoot = mediaRoot;
    fileLetGo = std::move(letGo);
}

Air::AutoDelete::Message ChatHistory::autoDeleteOf(const ToxPk& author, int kind, qint64 timeMs,
                                                   qint64 arrivedMs, const QByteArray& anchor) const
{
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    if (friendChat) {
        Air::AutoDelete::Message made = autoDeleteMessage(chatKey(), self, author, kind, timeMs, anchor);
        made.arrivedMs = made.ours ? timeMs : arrivedMs;
        return made;
    }
    Air::AutoDelete::Message made;
    made.chat = Air::AutoDelete::People::groupChat(chatKey());
    made.kind = kind;
    made.author = author.toString();
    // Ours under the key of the profile, as the log keeps them, or one the group knew us by.
    made.ours = author == self || ourBadgeKeys().contains(author.toString());
    made.timeMs = timeMs;
    made.arrivedMs = made.ours ? timeMs : arrivedMs;
    // A text of a group is named on the wire by its 4-byte id, then 28 zero bytes.
    made.anchor = kind == Air::AutoDelete::kindText && anchor.size() == groupTextIdLength
                      ? anchor + QByteArray(Air::AutoDelete::anchorLength - groupTextIdLength, '\0')
                      : anchor;
    made.entry = kind == Air::AutoDelete::kindFile ? Air::fileEntryKey(chatKey(), anchor)
                                                   : Air::textEntryKey(chatKey(), author.toString(), timeMs);
    return made;
}

bool ChatHistory::autoDeleteFindInGroup(const ToxPk& author, int kind, const QByteArray& anchor,
                                        Air::AutoDelete::Message& found) const
{
    if (friendChat || anchor.size() != Air::AutoDelete::anchorLength) {
        return false;
    }
    const bool file = kind == Air::AutoDelete::kindFile;
    // A text by its id, the first 4 bytes of the anchor.
    const QByteArray id = file ? anchor : anchor.left(groupTextIdLength);
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    for (auto idx = sessionChatLog.getNextIdx(); idx > sessionChatLog.getFirstIdx();) {
        idx = idx - 1;
        const ChatLogItem& item = sessionChatLog.at(idx);
        if (item.getSender() != author) {
            continue;
        }
        const bool matches =
            file ? item.getContentType() == ChatLogItem::ContentType::fileTransfer
                       && item.getContentAsFile().file.resumeFileId == id
                 : item.getContentType() == ChatLogItem::ContentType::message
                       && item.getContentAsMessage().message.wireId == id;
        if (matches) {
            found = autoDeleteOf(author, kind, item.getTimestamp().toMSecsSinceEpoch(), now, id);
            return true;
        }
    }
    if (canUseHistory()) {
        Air::SeenAnchor named;
        named.anchor = file ? Air::MessageEffect::Anchor::File : Air::MessageEffect::Anchor::Text;
        named.id = id;
        const History::KeptItem item =
            history->keptItem(chat.getPersistentId(), author, named, ToxFile::RECEIVING);
        if (item.timeMs > 0) {
            found = autoDeleteOf(author, kind, item.timeMs, now, id);
            return true;
        }
    }
    return false;
}

Air::AutoDelete::Message ChatHistory::autoDeleteMessage(const QString& chatKey, const ToxPk& self,
                                                        const ToxPk& author, int kind, qint64 timeMs,
                                                        const QByteArray& anchor)
{
    Air::AutoDelete::Message made;
    made.chat = chatKey.toUpper();
    made.kind = kind;
    made.author = author.toString();
    made.ours = author == self;
    made.timeMs = timeMs;
    made.arrivedMs = timeMs;
    made.anchor = anchor;
    made.entry = kind == Air::AutoDelete::kindFile
                     ? Air::fileEntryKey(chatKey, anchor)
                     : Air::textEntryKey(chatKey, author.toString(), timeMs);
    return made;
}

void ChatHistory::keepOwnEnd(const Message& message)
{
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 2): a text of ours written under the
    // timer carries its end from its stamp.
    if (autoDelete) {
        const qint64 timeMs = message.timestamp.toMSecsSinceEpoch();
        autoDelete->stored(autoDeleteOf(coreIdHandler.getSelfPublicKey(), Air::AutoDelete::kindText,
                                        timeMs, timeMs, message.wireId));
    }
}

bool ChatHistory::autoDeleteFind(int kind, const QByteArray& anchor,
                                 Air::AutoDelete::Message& found) const
{
    if (!friendChat || anchor.isEmpty()) {
        return false;
    }
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    const ToxPk person(chat.getPersistentId().getByteArray());
    const bool file = kind == Air::AutoDelete::kindFile;
    if (canUseHistory()) {
        Air::SeenAnchor named;
        named.anchor = file ? Air::MessageEffect::Anchor::File : Air::MessageEffect::Anchor::Text;
        named.id = anchor;
        for (const ToxPk& author : {person, self}) {
            const History::KeptItem item =
                history->keptItem(chat.getPersistentId(), author, named,
                                  author == self ? ToxFile::SENDING : ToxFile::RECEIVING);
            if (item.timeMs > 0) {
                found = autoDeleteMessage(chatKey(), self, author, kind, item.timeMs, anchor);
                return true;
            }
        }
        return false;
    }
    for (auto idx = sessionChatLog.getNextIdx(); idx > sessionChatLog.getFirstIdx();) {
        idx = idx - 1;
        const ChatLogItem& item = sessionChatLog.at(idx);
        const bool matches =
            file ? item.getContentType() == ChatLogItem::ContentType::fileTransfer
                       && item.getContentAsFile().file.resumeFileId == anchor
                 : item.getContentType() == ChatLogItem::ContentType::message
                       && item.getContentAsMessage().message.wireId == anchor;
        if (matches) {
            found = autoDeleteMessage(chatKey(), self, item.getSender(), kind,
                                      item.getTimestamp().toMSecsSinceEpoch(), anchor);
            return true;
        }
    }
    return false;
}

QVector<Air::AutoDelete::Message> ChatHistory::autoDeleteSince(qint64 fromMs) const
{
    QVector<Air::AutoDelete::Message> found;
    if (!friendChat) {
        return found;
    }
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    if (canUseHistory()) {
        for (const History::AnchoredItem& item : history->anchoredSince(chat.getPersistentId(), fromMs)) {
            found.append(autoDeleteMessage(chatKey(), self, item.author, item.kind, item.timeMs,
                                           item.anchor));
        }
        return found;
    }
    for (auto idx = sessionChatLog.getFirstIdx(); idx < sessionChatLog.getNextIdx(); ++idx) {
        const ChatLogItem& item = sessionChatLog.at(idx);
        const qint64 timeMs = item.getTimestamp().toMSecsSinceEpoch();
        if (timeMs < fromMs) {
            continue;
        }
        if (item.getContentType() == ChatLogItem::ContentType::message) {
            found.append(autoDeleteMessage(chatKey(), self, item.getSender(), Air::AutoDelete::kindText,
                                           timeMs, item.getContentAsMessage().message.wireId));
        } else if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
            found.append(autoDeleteMessage(chatKey(), self, item.getSender(), Air::AutoDelete::kindFile,
                                           timeMs, item.getContentAsFile().file.resumeFileId));
        }
    }
    return found;
}

bool ChatHistory::autoDeleteEntry(const Air::AutoDelete::End& end, ChatLogIdx* gone, Message* removed,
                                  bool* keptGone)
{
    const bool file = end.kind == Air::AutoDelete::kindFile;
    const ToxPk author(end.author);
    for (auto idx = sessionChatLog.getNextIdx(); idx > sessionChatLog.getFirstIdx();) {
        idx = idx - 1;
        const ChatLogItem& item = sessionChatLog.at(idx);
        const bool matches =
            file ? item.getContentType() == ChatLogItem::ContentType::fileTransfer
                       && item.getContentAsFile().file.resumeFileId == end.anchor
                 : item.getContentType() == ChatLogItem::ContentType::message
                       && item.getSender() == author
                       && item.getTimestamp().toMSecsSinceEpoch() == end.timeMs;
        if (!matches) {
            continue;
        }
        // One of ours that waits leaves the queue and never goes (section 7, rule 8): the outbox of a
        // person, the texts a group does not take now.
        if (!file && author == coreIdHandler.getSelfPublicKey() && (queueEntryAt(idx) || waitsUnsent(idx))) {
            takeBackQueued(idx);
        }
        if (removed && !file) {
            *removed = item.getContentAsMessage().message;
        }
        deleteEntry(idx);
        if (gone) {
            *gone = idx;
        }
        return true;
    }
    // Not loaded in this run: from the history alone.
    if (canUseHistory()) {
        const bool kept = autoDeleteKept(*history, chat.getPersistentId(), end);
        if (keptGone) {
            *keptGone = kept;
        }
    }
    return false;
}

bool ChatHistory::autoDeleteKept(History& history, const ChatId& chatId, const Air::AutoDelete::End& end)
{
    const ToxPk author(end.author);
    const QDateTime time = QDateTime::fromMSecsSinceEpoch(end.timeMs);
    bool kept = false;
    if (end.kind == Air::AutoDelete::kindFile) {
        kept = history.keepsFile(chatId, end.anchor);
        history.eraseFileEntry(chatId, end.anchor);
    } else {
        kept = history.keepsTextAt(chatId, author, time);
        history.eraseTextAt(chatId, author, time);
    }
    // A reply that quotes it says "Deleted message" (section 7, rule 5).
    history.addDeletedTarget(chatId, author, time);
    return kept;
}

bool ChatHistory::hasIncomingText(const ToxPk& sender, const QByteArray& msgV3Id) const
{
    if (!friendChat || msgV3Id.isEmpty()) {
        return false;
    }
    if (canUseHistory()) {
        return history->hasText(chat.getPersistentId(), sender, msgV3Id);
    }
    for (auto idx = sessionChatLog.getNextIdx(); idx > sessionChatLog.getFirstIdx();) {
        idx = idx - 1;
        const ChatLogItem& item = sessionChatLog.at(idx);
        if (item.getSender() == sender && item.getContentType() == ChatLogItem::ContentType::message
            && item.getContentAsMessage().message.wireId == msgV3Id) {
            return true;
        }
    }
    return false;
}

QVector<ChatHistory::QueuedMessage> ChatHistory::queuedMessages() const
{
    QVector<QueuedMessage> result;
    result.reserve(queue.size());
    for (const auto& entry : queue) {
        result << entry.message;
    }
    return result;
}

/**
 * @brief Takes a waiting or failed message back. The dispatcher forgets it, the queue drops it, and
 * its history row, if any, goes at the next start: removing it now would move the indexes of the
 * rows after it.
 * @param[in] outboxId Id of a message of queuedMessages()
 */
void ChatHistory::cancelQueuedMessage(qint64 outboxId)
{
    if (!outbox) {
        return;
    }

    const auto it = std::find_if(queue.begin(), queue.end(), [outboxId](const QueueEntry& entry) {
        return entry.message.outboxId == outboxId;
    });
    if (it == queue.end()) {
        return;
    }

    const QueueEntry entry = *it;
    queue.erase(it);

    if (entry.dispatched) {
        dispatcher.cancelMessage(entry.dispatchId);
    }
    outbox->cancel(outboxId);

    if (entry.historyId.get() >= 0) {
        cancelledHistoryRows.insert(entry.historyId.get());
    }
    if (entry.hasIdx) {
        cancelledIdx.insert(entry.idx);
        emit itemUpdated(ChatLogIdx(entry.idx));
    }
    emit entryGone(entry.message.timestamp);
    emit queueChanged();
}

bool ChatHistory::takeBackQueued(ChatLogIdx idx)
{
    if (outbox) {
        for (const QueueEntry& entry : queue) {
            if (entry.hasIdx && entry.idx == idx.get() && !entry.message.failed) {
                cancelQueuedMessage(entry.message.outboxId);
                return true;
            }
        }
        return false;
    }
    DispatchedMessageId id{0};
    if (friendChat || !sessionChatLog.dispatchIdOf(idx, &id) || !dispatcher.cancelMessage(id)) {
        return false;
    }
    // The dispatcher says nothing of it any more: as one that failed, its history row is not sent
    // at the next start.
    onMessageBroken(id, BrokenMessageReason::unknown);
    return true;
}

const ChatHistory::QueueEntry* ChatHistory::queueEntryAt(ChatLogIdx idx) const
{
    for (const QueueEntry& entry : queue) {
        if (entry.hasIdx && entry.idx == idx.get() && !entry.message.failed) {
            return &entry;
        }
    }
    return nullptr;
}

bool ChatHistory::waitingDispatchId(ChatLogIdx idx, DispatchedMessageId* id) const
{
    if (outbox) {
        const QueueEntry* const entry = queueEntryAt(idx);
        if (!entry || !entry->dispatched || entry->restored) {
            return false;
        }
        *id = entry->dispatchId;
        return true;
    }
    return !friendChat && sessionChatLog.dispatchIdOf(idx, id);
}

bool ChatHistory::waitsUnsent(ChatLogIdx idx) const
{
    DispatchedMessageId id{0};
    return waitingDispatchId(idx, &id) && dispatcher.isWaiting(id);
}

QSet<QString> ChatHistory::authorKeys() const
{
    return canUseHistory() ? history->authorsOf(chat.getPersistentId()) : QSet<QString>();
}

bool ChatHistory::changeQueued(ChatLogIdx idx, const QString& raw)
{
    DispatchedMessageId id{0};
    if (raw.trimmed().isEmpty() || !waitingDispatchId(idx, &id) || !isShown(idx)
        || sessionChatLog.at(idx).getContentType() != ChatLogItem::ContentType::message) {
        return false;
    }
    const ChatLogItem& item = sessionChatLog.at(idx);
    const Message before = item.getContentAsMessage().message;
    // What would go first: once the dispatcher holds the new words, nothing sends the old ones.
    if (!dispatcher.changeWaiting(id, raw)) {
        return false;
    }
    sessionChatLog.changeOwnWaiting(idx, raw);
    Message after = before;
    after.content = raw;
    for (QueueEntry& entry : queue) {
        if (entry.hasIdx && entry.idx == idx.get()) {
            entry.message.text = raw;
            outbox->setMessage(entry.message.outboxId, storedText(after));
            emit queueChanged();
            break;
        }
    }
    if (canUseHistory()) {
        history->setMessageText(chat.getPersistentId(), item.getSender(), item.getTimestamp(),
                                storedText(before), storedText(after));
    }
    return true;
}

bool ChatHistory::queuedIdx(qint64 outboxId, ChatLogIdx* idx) const
{
    for (const QueueEntry& entry : queue) {
        if (entry.message.outboxId == outboxId && entry.hasIdx) {
            *idx = ChatLogIdx(entry.idx);
            return true;
        }
    }
    return false;
}

/**
 * @brief Puts a message that just left the dispatcher in the queue: with the history on, its
 * history row and its queue row are written together.
 */
void ChatHistory::queueSentMessage(DispatchedMessageId id, const Message& message)
{
    auto content = message.content;
    if (message.isAction) {
        content = ChatForm::ACTION_PREFIX + content;
    }

    QueueEntry entry;
    if (canUseHistory()) {
        entry.message.outboxId = outbox->reserveId();
        history->addNewOutgoingMessage(chat.getPersistentId(), content,
                                       coreIdHandler.getSelfPublicKey(), message.timestamp,
                                       message.extensionSet, coreIdHandler.getUsername(),
                                       entry.message.outboxId, message.wireId);
    } else {
        entry.message.outboxId = outbox->add(chat.getPersistentId(), content, message.timestamp,
                                             message.extensionSet, message.wireId);
    }
    keepOwnEnd(message);
    entry.message.text = message.content;
    entry.message.isAction = message.isAction;
    entry.message.timestamp = message.timestamp;
    entry.message.msgV3Id = message.wireId;
    entry.dispatched = true;
    entry.dispatchId = id;
    entry.hasIdx = true;
    entry.idx = sessionChatLog.getNextIdx().get();

    sessionChatLog.onMessageSent(id, message);
    queue.append(entry);
    emit queueChanged();
}

int ChatHistory::queueIndexOf(DispatchedMessageId id) const
{
    for (int i = 0; i < queue.size(); ++i) {
        if (queue[i].dispatched && queue[i].dispatchId == id) {
            return i;
        }
    }
    return -1;
}

/**
 * @brief Gives the queued or cancelled message of a history row its index, once the row is loaded.
 */
void ChatHistory::noteLoadedQueueRow(RowId historyId, ChatLogIdx idx) const
{
    if (cancelledHistoryRows.contains(historyId.get())) {
        cancelledIdx.insert(idx.get());
    }

    for (auto& entry : queue) {
        if (entry.historyId == historyId) {
            entry.hasIdx = true;
            entry.idx = idx.get();
        }
    }
}

/**
 * @brief Sends the queue of this friend again, oldest first, as it was left last time. With the
 * history on, a message that has a history row is shown when that row is loaded; any other is
 * added to the end of the log.
 * @param[in] messageDispatcher
 */
void ChatHistory::dispatchQueue(IMessageDispatcher& messageDispatcher)
{
    const bool withHistory = canUseHistory();
    for (const auto& stored : outbox->entriesForChat(chat.getPersistentId())) {
        QueueEntry entry;
        entry.message.outboxId = stored.id;
        entry.message.text = stored.message;
        entry.message.isAction = handleActionPrefix(entry.message.text);
        entry.message.timestamp = stored.timestamp;
        entry.message.failed = stored.failed;
        entry.message.msgV3Id = stored.msgV3Id;
        entry.historyId = stored.historyId;

        if (!stored.failed) {
            // As in dispatchUnsentMessages: one stored message is one dispatched message, and in
            // the odd case it splits further, the last part stands for it. KHANDAQ (0.2.57): it
            // goes as the same message, with the msgV3 id and the time it went with before.
            const Message kept{entry.message.isAction,
                               entry.message.text,
                               stored.timestamp,
                               stored.extensionSet,
                               {},
                               stored.msgV3Id,
                               QDateTime()};
            entry.dispatchId = messageDispatcher.resendMessage(kept).second;
            entry.dispatched = true;
            entry.restored = true;

            if (withHistory && stored.historyId.get() >= 0) {
                queuedHistoryRows.insert(stored.historyId, entry.dispatchId);
            } else {
                entry.hasIdx = true;
                entry.idx = sessionChatLog.getNextIdx().get();
                sessionChatLog.onMessageSent(entry.dispatchId, kept);
            }
        }
        queue.append(entry);
    }
}

/**
 * @brief Forces the given index and all future indexes to be in the chatlog
 * @param[in] idx
 * @note Marked const since this doesn't change _external_ state of the class. We
     still have all the same items at all the same indexes, we've just stuckem
     in ram
 */
void ChatHistory::ensureIdxInSessionChatLog(ChatLogIdx idx) const
{
    if (needsLoadFromHistory(idx, sessionChatLog)) {
        loadHistoryIntoSessionChatLog(idx);
    }
}
/**
 * @brief Unconditionally loads the given index and all future messages that
 * are not in the session chat log into the session chat log
 * @param[in] idx
 * @note Marked const since this doesn't change _external_ state of the class. We
   still have all the same items at all the same indexes, we've just stuckem
   in ram
 * @note no end idx as we always load from start -> latest. In the future we
 * could have a less contiguous history
 */
void ChatHistory::loadHistoryIntoSessionChatLog(ChatLogIdx start) const
{
    // KHANDAQ (parity GRP-06): since a clear the history has no row of an entry that is not held.
    if (historyBase > ChatLogIdx(0) || !needsLoadFromHistory(start, sessionChatLog)) {
        return;
    }

    auto end = sessionChatLog.getFirstIdx();

    // We know that both history and us have a start index of 0 so the type
    // conversion should be safe
    assert(getFirstIdx() == ChatLogIdx(0));
    auto messages = history->getMessagesForChat(chat.getPersistentId(), start.get(), end.get());

    assert(messages.size() == static_cast<int>(end.get() - start.get()));
    ChatLogIdx nextIdx = start;
    // KHANDAQ (inbox #76, 29.11.2026): the name each author has now, for the entries loaded here.
    QHash<ToxPk, QString> namesNow;

    for (const auto& message : messages) {
        // Note that message.id is _not_ a valid conversion here since it is a
        // global id not a per-chat id like the ChatLogIdx
        auto currentIdx = nextIdx++;
        // KHANDAQ (0.2.63): an entry a member relayed before the group knew its author was kept
        // without a name; the group may know them by now.
        const QString senderName = loadedAuthorName(message.sender, message.dispName, namesNow);
        switch (message.content.getType()) {
        case HistMessageContentType::file: {
            const auto date = message.timestamp;
            auto file = message.content.asFile();
            // KHANDAQ (0.2.57): the friend a file of the history goes to again (Send again); the
            // history keeps no number, and 0 was another friend.
            const Friend* const person = qobject_cast<const Friend*>(&chat);
            if (person) {
                file.friendId = person->getId();
            }
            // KHANDAQ (MED-20): a file of a member still interrupted in its row came no further
            // than the close of the app (History::setGroupFileState).
            file.stoppedAtClose = !friendChat && file.direction == ToxFile::RECEIVING
                                  && file.status == ToxFile::BROKEN;
            const QString fileKey = Air::fileEntryKey(chatKey(), file.resumeFileId);
            const Air::EntryMarks marks =
                entryStore ? entryStore->entryMarks(fileKey) : Air::EntryMarks();
            // KHANDAQ (28.11.2026): the reply it was sent as, which the history row has no place
            // for: ours, or theirs (review: a file of theirs with the id of ours takes nothing of
            // ours).
            if (entryStore) {
                const ToxPk author = file.direction == ToxFile::SENDING ? ToxPk() : message.sender;
                file.replyHeader = Air::keptFileReply(*entryStore, chatKey(), file.resumeFileId,
                                                      authorKeyOf(author));
            }
            const auto chatLogFile = ChatLogFile{date, file, marks};
            sessionChatLog.insertFileAtIdx(currentIdx, message.sender, senderName, chatLogFile);
            // Its sender deleted it: the history keeps neither its name nor its place.
            if (file.fileName.isEmpty() && file.filePath.isEmpty()) {
                sessionChatLog.markHidden(currentIdx);
            }
            break;
        }
        case HistMessageContentType::message: {
            auto messageContent = message.content.asMessage();

            auto isAction = handleActionPrefix(messageContent);

            // It's okay to skip the message processor here. The processor is
            // meant to convert between boundaries of our internal
            // representation. We already had to go through the processor before
            // we hit IMessageDispatcher's signals which history listens for.
            // Items added to history have already been sent so we know they already
            // reflect what was sent/received.
            // The marks of the entry and the id a group gave it live in the entry store (item 10).
            const QString entryKey = Air::textEntryKey(chatKey(), message.sender.toString(),
                                                       message.timestamp.toMSecsSinceEpoch());
            // KHANDAQ (0.2.57): between two people the history keeps the msgV3 id itself.
            QByteArray wireId = friendChat   ? message.msgV3Id
                                : entryStore ? entryStore->wireId(entryKey)
                                             : QByteArray();
            // KHANDAQ (K-01, 29.11.2026, inbox #72): a relayed text whose author nothing proved
            // keeps the id the group gave it with that mark, which the entry store may have let go.
            QByteArray stampedWireId;
            const bool authorUnconfirmed =
                !friendChat && Air::readUnconfirmedAuthorStamp(message.msgV3Id, &stampedWireId);
            if (authorUnconfirmed && wireId.isEmpty()) {
                wireId = stampedWireId;
            }
            const Air::EntryMarks marks =
                entryStore ? entryStore->entryMarks(entryKey) : Air::EntryMarks();
            // KHANDAQ (inbox #198): when a text of a person said it was sent, kept with it.
            auto processedMessage = Message{isAction, messageContent, message.timestamp, {}, {},
                                            wireId,   message.sentAt};
            // KHANDAQ (30.11.2026): the members who confirmed it, a text of ours in a group.
            const QStringList confirmers =
                entryStore ? entryStore->confirmers(entryKey) : QStringList();

            auto chatLogMessage =
                ChatLogMessage{message.state, processedMessage, marks, confirmers};
            // Its author deleted it: the history keeps no words.
            if (messageContent.isEmpty()) {
                sessionChatLog.markHidden(currentIdx);
            }

            if (outbox) {
                noteLoadedQueueRow(message.id, currentIdx);
                if (message.state == MessageState::pending) {
                    const auto queued = queuedHistoryRows.find(message.id);
                    if (queued != queuedHistoryRows.end()) {
                        sessionChatLog.insertIncompleteMessageAtIdx(currentIdx, message.sender,
                                                                    senderName,
                                                                    chatLogMessage, queued.value());
                    } else {
                        // Nothing will ever complete a pending row the queue does not hold.
                        sessionChatLog.insertBrokenMessageAtIdx(currentIdx, message.sender,
                                                                senderName, chatLogMessage);
                    }
                    break;
                }
            }

            auto dispatchedMessageIt =
                std::find_if(dispatchedMessageRowIdMap.begin(), dispatchedMessageRowIdMap.end(),
                             [&](RowId dispatchedId) { return dispatchedId == message.id; });

            assert(outbox
                   || (message.state != MessageState::pending
                       && dispatchedMessageIt == dispatchedMessageRowIdMap.end())
                   || (message.state == MessageState::pending
                       && dispatchedMessageIt != dispatchedMessageRowIdMap.end()));

            switch (message.state) {
                case MessageState::complete:
                    sessionChatLog.insertCompleteMessageAtIdx(currentIdx, message.sender, senderName,
                                                              chatLogMessage);
                    if (authorUnconfirmed) {
                        sessionChatLog.markAuthorUnconfirmed(currentIdx);
                    }
                    break;
                case MessageState::pending:
                    sessionChatLog.insertIncompleteMessageAtIdx(currentIdx, message.sender, senderName,
                                                                chatLogMessage, dispatchedMessageIt.key());
                    break;
                case MessageState::broken:
                    sessionChatLog.insertBrokenMessageAtIdx(currentIdx, message.sender, senderName,
                                                            chatLogMessage);
                    break;
            }
            break;
        }
        case HistMessageContentType::system: {
            const auto& systemMessage = message.content.asSystemMessage();
            sessionChatLog.insertSystemMessageAtIdx(currentIdx, systemMessage);
            // KHANDAQ (parity GRP-06): erased by the person (History::eraseSystemMessages).
            if (static_cast<int>(systemMessage.messageType) < 0) {
                sessionChatLog.markHidden(currentIdx);
            }
            break;
        }
        }
    }

    assert(nextIdx == end);
}

/**
 * @brief Sends any unsent messages in history to the underlying message dispatcher
 * @param[in] messageDispatcher
 */
void ChatHistory::dispatchUnsentMessages(IMessageDispatcher& messageDispatcher)
{
    auto unsentMessages = history->getUndeliveredMessagesForChat(chat.getPersistentId());

    auto requiredExtensions = std::accumulate(
        unsentMessages.begin(), unsentMessages.end(),
        ExtensionSet(), [] (const ExtensionSet& a, const History::HistMessage& b) {
            return a | b.extensionSet;
        });

    for (auto& message : unsentMessages) {
        // We should only store messages as unsent, if this changes in the
        // future we need to extend this logic
        assert(message.content.getType() == HistMessageContentType::message);

        auto messageContent = message.content.asMessage();
        auto isAction = handleActionPrefix(messageContent);

        // NOTE: timestamp will be generated in messageDispatcher but we haven't
        // hooked up our history callback so it will not be shown in our chatlog
        // with the new timestamp. This is intentional as everywhere else we use
        // attempted send time (which is whenever the it was initially inserted
        // into history
        // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a text of a group goes
        // with the time it was written, its row's, which the members hear of once it goes.
        const Message kept{isAction, messageContent, message.timestamp, ExtensionSet(), {},
                           QByteArray(), QDateTime()};
        const auto dispatched = requiredExtensions.none()
            // We should only send a single message, but in the odd case where we end
            // up having to split more than when we added the message to history we'll
            // just associate the last dispatched id with the history message
            ? (friendChat ? messageDispatcher.sendMessage(isAction, messageContent)
                          : messageDispatcher.resendMessage(kept))
            : messageDispatcher.sendExtendedMessage(messageContent, requiredExtensions);
        const auto dispatchId = dispatched.second;

        // KHANDAQ (inbox #137, 04.12.2026): a text of a group that waits is ours first-hand once
        // it goes (onMessageWireIdAssigned), by this row; one sent in parts keeps no mark, as no
        // id of the group names the whole of it. One that went or broke at once is not told
        // here, and keeps none either. No callback of the database reads the two sets yet: this
        // conversation put in no row so far.
        if (!friendChat && dispatched.first == dispatched.second
            && !completedMessages.contains(dispatchId) && !brokenMessages.contains(dispatchId)) {
            redispatchedRows.insert(dispatchId, message.id);
        }

        handleDispatchedMessage(dispatchId, message.id);

        // We don't add the messages to the underlying chatlog since
        // 1. We don't even know the ChatLogIdx of this message
        // 2. We only want to display the latest N messages on boot by default,
        //    even if there are more than N messages that haven't been sent
    }
}

void ChatHistory::handleDispatchedMessage(DispatchedMessageId dispatchId, RowId historyId)
{
    auto completedMessageIt = completedMessages.find(dispatchId);
    auto brokenMessageIt = brokenMessages.find(dispatchId);

    const auto isCompleted = completedMessageIt != completedMessages.end();
    const auto isBroken = brokenMessageIt != brokenMessages.end();
    assert(!(isCompleted && isBroken));

    if (isCompleted) {
        history->markAsDelivered(historyId);
        completedMessages.erase(completedMessageIt);
    } else if (isBroken) {
        history->markAsBroken(historyId, brokenMessageIt.value());
        brokenMessages.erase(brokenMessageIt);
    } else {
        dispatchedMessageRowIdMap.insert(dispatchId, historyId);
    }
}

void ChatHistory::completeMessage(DispatchedMessageId id)
{
    auto dispatchedMessageIt = dispatchedMessageRowIdMap.find(id);

    if (dispatchedMessageIt == dispatchedMessageRowIdMap.end()) {
        completedMessages.insert(id);
    } else {
        history->markAsDelivered(*dispatchedMessageIt);
        dispatchedMessageRowIdMap.erase(dispatchedMessageIt);
    }
}

void ChatHistory::breakMessage(DispatchedMessageId id, BrokenMessageReason reason)
{
    auto dispatchedMessageIt = dispatchedMessageRowIdMap.find(id);

    if (dispatchedMessageIt == dispatchedMessageRowIdMap.end()) {
        brokenMessages.insert(id, reason);
    } else {
        history->markAsBroken(*dispatchedMessageIt, reason);
        dispatchedMessageRowIdMap.erase(dispatchedMessageIt);
    }
}

bool ChatHistory::canUseHistory() const
{
    return history && settings.getEnableLogging();
}

/**
 * @brief Gets the initial chat log index for a sessionChatLog with 0 items loaded from history.
 * Needed to keep history indexes in sync with chat log indexes
 * @param[in] history
 * @param[in] f
 * @return Initial chat log index
 */
ChatLogIdx ChatHistory::getInitialChatLogIdx() const
{
    if (canUseHistory()) {
        return ChatLogIdx(history->getNumMessagesForChat(chat.getPersistentId()));
    }
    return ChatLogIdx(0);
}
