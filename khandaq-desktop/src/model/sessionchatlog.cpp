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

#include "sessionchatlog.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmodel.h"

#include <QDebug>
#include <QtGlobal>

#include <algorithm>
#include <mutex>

namespace {

/**
 * lower_bound needs two way comparisons. This adaptor allows us to compare
 * between a Message and QDateTime in both directions
 */
struct MessageDateAdaptor
{
    static const QDateTime invalidDateTime;
    MessageDateAdaptor(const std::pair<const ChatLogIdx, ChatLogItem>& item)
        : timestamp(item.second.getContentType() == ChatLogItem::ContentType::message
                        ? item.second.getContentAsMessage().message.timestamp
                        : invalidDateTime)
    {}

    MessageDateAdaptor(const QDateTime& timestamp_)
        : timestamp(timestamp_)
    {}

    const QDateTime& timestamp;
};

const QDateTime MessageDateAdaptor::invalidDateTime;

/**
 * @brief The search types all can be represented as some regular expression. This function
 *   takes the input phrase and filter and generates the appropriate regular expression
 * @return Regular expression which finds the input
 */
QRegularExpression getRegexpForPhrase(const QString& phrase, FilterSearch filter)
{
    constexpr auto regexFlags = QRegularExpression::UseUnicodePropertiesOption;
    constexpr auto caseInsensitiveFlags = QRegularExpression::CaseInsensitiveOption;

    switch (filter) {
    case FilterSearch::Register:
        return QRegularExpression(QRegularExpression::escape(phrase), regexFlags);
    case FilterSearch::WordsOnly:
        return QRegularExpression(SearchExtraFunctions::generateFilterWordsOnly(phrase),
                                  caseInsensitiveFlags);
    case FilterSearch::RegisterAndWordsOnly:
        return QRegularExpression(SearchExtraFunctions::generateFilterWordsOnly(phrase), regexFlags);
    case FilterSearch::RegisterAndRegular:
        return QRegularExpression(phrase, regexFlags);
    case FilterSearch::Regular:
        return QRegularExpression(phrase, caseInsensitiveFlags);
    default:
        return QRegularExpression(QRegularExpression::escape(phrase), caseInsensitiveFlags);
    }
}

/**
 * @return True if the given status indicates no future updates will come in
 */
bool toxFileIsComplete(ToxFile::FileStatus status)
{
    switch (status) {
    case ToxFile::INITIALIZING:
    case ToxFile::PAUSED:
    case ToxFile::TRANSMITTING:
        return false;
    case ToxFile::BROKEN:
    case ToxFile::CANCELED:
    case ToxFile::FINISHED:
    default:
        return true;
    }
}

std::map<ChatLogIdx, ChatLogItem>::const_iterator
firstItemAfterDate(QDate date, const std::map<ChatLogIdx, ChatLogItem>& items)
{
#if (QT_VERSION >= QT_VERSION_CHECK(5, 15, 0))
    return std::lower_bound(items.begin(), items.end(), date.startOfDay(),
#else
    return std::lower_bound(items.begin(), items.end(), QDateTime(date),
#endif
                            [](const MessageDateAdaptor& a, MessageDateAdaptor const& b) {
                                return a.timestamp.date() < b.timestamp.date();
                            });
}

/**
 * KHANDAQ (0.2.57): one transfer, whatever toxcore numbers it now. One that waits for its friend,
 * or is offered again, has a number of its own each time; its Tox file id stays.
 */
bool sameTransfer(const ToxFile& shown, const ToxFile& file)
{
    if (!shown.resumeFileId.isEmpty() && shown.resumeFileId == file.resumeFileId) {
        return shown.direction == file.direction;
    }
    return shown == file;
}

QString resolveToxPk(FriendList& friendList, GroupList& groupList, const ToxPk& pk)
{
    Friend* f = friendList.findFriend(pk);
    if (f) {
        return f->getDisplayedName();
    }

    for (Group* it : groupList.getAllGroups()) {
        QString res = it->resolveToxPk(pk);
        if (!res.isEmpty()) {
            return res;
        }
    }

    return pk.toString();
}
} // namespace

SessionChatLog::SessionChatLog(const ICoreIdHandler& coreIdHandler_, FriendList& friendList_,
    GroupList& groupList_)
    : coreIdHandler(coreIdHandler_)
    , friendList{friendList_}
    , groupList{groupList_}
{}

/**
 * @brief Alternate constructor that allows for an initial index to be set
 */
SessionChatLog::SessionChatLog(ChatLogIdx initialIdx, const ICoreIdHandler& coreIdHandler_,
    FriendList& friendList_, GroupList& groupList_)
    : coreIdHandler(coreIdHandler_)
    , nextIdx(initialIdx)
    , friendList{friendList_}
    , groupList{groupList_}
{}

SessionChatLog::~SessionChatLog() = default;

QString SessionChatLog::resolveSenderNameFromSender(const ToxPk& sender)
{
    bool isSelf = sender == coreIdHandler.getSelfPublicKey();
    QString myNickName = coreIdHandler.getUsername().isEmpty() ? sender.toString() : coreIdHandler.getUsername();

    return isSelf ? myNickName : resolveToxPk(friendList, groupList, sender);
}

const ChatLogItem& SessionChatLog::at(ChatLogIdx idx) const
{
    auto item = items.find(idx);
    if (item == items.end()) {
        std::terminate();
    }

    return item->second;
}

QRegularExpression SessionChatLog::searchRegexp(const QString& phrase, FilterSearch filter)
{
    return getRegexpForPhrase(phrase, filter);
}

SearchResult SessionChatLog::searchIn(const ChatLogItem& item, const QRegularExpression& regexp,
                                      size_t numMatches, bool forward)
{
    SearchResult res;
    res.found = false;
    if (item.getContentType() != ChatLogItem::ContentType::message) {
        return res;
    }

    // The words the entry shows: a reply without its quote, a mention without its markup.
    const QString shown = Air::entryWords(item.getContentAsMessage().message.content);
    auto match = regexp.globalMatch(shown, 0);

    if (forward) {
        auto matchesSoFar = 0;
        QRegularExpressionMatch lastMatch;
        while (match.isValid() && matchesSoFar <= static_cast<int>(numMatches) && match.hasNext()) {
            lastMatch = match.next();
            matchesSoFar++;
        }

        if (matchesSoFar > static_cast<int>(numMatches)) {
            res.found = true;
            res.pos.numMatches = matchesSoFar;
            res.start = lastMatch.capturedStart();
            res.len = lastMatch.capturedLength();
        }
        return res;
    }

    auto numMatchesBeforePos = 0;
    QRegularExpressionMatch lastMatch;
    while (match.isValid() && match.hasNext()) {
        auto currentMatch = match.next();
        if (numMatches == 0 || static_cast<int>(numMatches) > numMatchesBeforePos) {
            lastMatch = currentMatch;
            numMatchesBeforePos++;
        }
    }

    if ((numMatchesBeforePos < static_cast<int>(numMatches) || numMatches == 0)
        && numMatchesBeforePos > 0) {
        res.found = true;
        res.pos.numMatches = numMatchesBeforePos;
        res.start = lastMatch.capturedStart();
        res.len = lastMatch.capturedLength();
    }
    return res;
}

SearchResult SessionChatLog::searchForward(SearchPos startPos, const QString& phrase,
                                           const ParameterSearch& parameter) const
{
    if (startPos.logIdx >= getNextIdx()) {
        SearchResult res;
        res.found = false;
        return res;
    }

    auto currentPos = startPos;

    auto regexp = getRegexpForPhrase(phrase, parameter.filter);

    for (auto it = items.find(currentPos.logIdx); it != items.end(); ++it) {
        const auto& key = it->first;
        const auto& item = it->second;

        if (item.getContentType() != ChatLogItem::ContentType::message || hiddenItems.count(key) != 0) {
            continue;
        }

        // KHANDAQ (30.11.2026, inbox #72): as a group's transcript looks into each entry.
        SearchResult res = searchIn(item, regexp, currentPos.numMatches, true);
        if (res.found) {
            res.pos.logIdx = key;
            return res;
        }

        // After the first iteration we force this to 0 to search the whole
        // message
        currentPos.numMatches = 0;
    }

    // We should have returned from the above loop if we had found anything
    SearchResult ret;
    ret.found = false;
    return ret;
}

SearchResult SessionChatLog::searchBackward(SearchPos startPos, const QString& phrase,
                                            const ParameterSearch& parameter) const
{
    auto currentPos = startPos;
    auto regexp = getRegexpForPhrase(phrase, parameter.filter);
    auto startIt = items.find(currentPos.logIdx);

    // If we don't have it we'll start at the end
    if (startIt == items.end()) {
        if (items.empty()) {
            SearchResult ret;
            ret.found = false;
            return ret;
        }
        startIt = std::prev(items.end());
        startPos.numMatches = 0;
    }

    // Off by 1 due to reverse_iterator api
    auto rStartIt = std::reverse_iterator<decltype(startIt)>(std::next(startIt));
    auto rEnd = std::reverse_iterator<decltype(startIt)>(items.begin());

    for (auto it = rStartIt; it != rEnd; ++it) {
        const auto& key = it->first;
        const auto& item = it->second;

        if (item.getContentType() != ChatLogItem::ContentType::message || hiddenItems.count(key) != 0) {
            continue;
        }

        SearchResult res = searchIn(item, regexp, currentPos.numMatches, false);
        if (res.found) {
            res.pos.logIdx = key;
            return res;
        }

        // After the first iteration we force this to 0 to search the whole
        // message
        currentPos.numMatches = 0;
    }

    // We should have returned from the above loop if we had found anything
    SearchResult ret;
    ret.found = false;
    return ret;
}

ChatLogIdx SessionChatLog::getFirstIdx() const
{
    if (items.empty()) {
        return nextIdx;
    }

    return items.begin()->first;
}

ChatLogIdx SessionChatLog::getNextIdx() const
{
    return nextIdx;
}

std::vector<IChatLog::DateChatLogIdxPair> SessionChatLog::getDateIdxs(const QDate& startDate,
                                                                      size_t maxDates) const
{
    std::vector<DateChatLogIdxPair> ret;
    auto dateIt = startDate;

    while (true) {
        auto it = firstItemAfterDate(dateIt, items);

        if (it == items.end()) {
            break;
        }

        DateChatLogIdxPair pair;
        pair.date = dateIt;
        pair.idx = it->first;

        ret.push_back(std::move(pair));

        dateIt = dateIt.addDays(1);
        if (startDate.daysTo(dateIt) > static_cast<long>(maxDates) && maxDates != 0) {
            break;
        }
    }

    return ret;
}

/**
 * @brief Takes an item out of the log for good: it keeps its index, so the indexes after it do
 * not move, but it is neither shown nor found any more
 * @param[in] idx index of an item of this log
 */
void SessionChatLog::hideItem(ChatLogIdx idx)
{
    if (items.find(idx) == items.end() || !hiddenItems.insert(idx).second) {
        return;
    }
    emit itemUpdated(idx);
}

void SessionChatLog::hideAll()
{
    std::set<ChatLogIdx> underway;
    for (const CurrentFileTransfer& transfer : currentFileTransfers) {
        underway.insert(transfer.idx);
    }
    for (const auto& item : items) {
        if (underway.count(item.first) == 0) {
            hiddenItems.insert(item.first);
        }
    }
}

int SessionChatLog::systemMessageCount() const
{
    return static_cast<int>(
        std::count_if(items.begin(), items.end(),
                      [this](const std::map<ChatLogIdx, ChatLogItem>::value_type& item) {
                          return item.second.getContentType()
                                     == ChatLogItem::ContentType::systemMessage
                                 && hiddenItems.count(item.first) == 0;
                      }));
}

QVector<Air::Attachment> SessionChatLog::attachments(const Air::AttachmentPlace& place, int count,
                                                     bool byTime, bool* failed) const
{
    // What this run holds is never unread.
    std::ignore = failed;
    QVector<Air::Attachment> found;
    for (const auto& item : items) {
        if (item.second.getContentType() != ChatLogItem::ContentType::fileTransfer
            || hiddenItems.count(item.first) != 0) {
            continue;
        }
        const Air::Attachment one =
            Air::attachmentOf(static_cast<qint64>(item.first.get()),
                              timeMsOf(item.second.getTimestamp()),
                              item.second.getSender().toString(),
                              item.second.getContentAsFile().file,
                              item.second.getDisplayName());
        if (Air::standsBefore(one, place, byTime)) {
            found.append(one);
        }
    }
    std::sort(found.begin(), found.end(),
              [byTime](const Air::Attachment& a, const Air::Attachment& b) {
                  return Air::standsBefore(b, Air::AttachmentPlace(a), byTime);
              });
    return found.mid(0, std::max(count, 0));
}

void SessionChatLog::removeSystemMessages()
{
    std::vector<ChatLogIdx> system;
    for (const auto& item : items) {
        if (item.second.getContentType() == ChatLogItem::ContentType::systemMessage) {
            system.push_back(item.first);
        }
    }
    for (const ChatLogIdx idx : system) {
        hideItem(idx);
    }
}

void SessionChatLog::markHidden(ChatLogIdx idx)
{
    hiddenItems.insert(idx);
}

void SessionChatLog::markAuthorUnconfirmed(ChatLogIdx idx)
{
    const auto it = items.find(idx);
    if (it != items.end()) {
        it->second.setAuthorUnconfirmed(true);
    }
}

SessionChatLog::EffectResult SessionChatLog::applyEffect(const ToxPk& sender,
                                                         const Air::MessageEffect& effect,
                                                         const ToxPk& selfKey, bool inGroup)
{
    using Anchor = Air::MessageEffect::Anchor;
    using Change = EffectResult::Change;
    using Kind = Air::MessageEffect::Kind;

    EffectResult result;
    const ToxPk ownKey = coreIdHandler.getSelfPublicKey();
    // One of ours coming back: this device made it, or nobody did. Only a text has words to edit,
    // and a packet that names no message points at none of those that have no id here.
    if (sender == ownKey || sender == selfKey || effect.anchorId.isEmpty()
        || (effect.kind == Kind::Edit && effect.anchor != Anchor::Text)) {
        return result;
    }

    for (auto it = items.rbegin(); it != items.rend(); ++it) {
        if (hiddenItems.count(it->first) != 0) {
            continue;
        }
        ChatLogItem& item = it->second;
        const ToxPk author = item.getSender();
        if (effect.kind != Kind::Reaction) {
            // Only its author changes or deletes what they wrote.
            if (author != sender) {
                continue;
            }
        } else if (!effect.author.isEmpty()
                   && effect.author != (author == ownKey ? selfKey : author).getByteArray()) {
            // A reaction in a group names whose message it is.
            continue;
        }
        if (effect.anchor == Anchor::Text) {
            if (item.getContentType() != ChatLogItem::ContentType::message
                || item.getContentAsMessage().message.wireId != effect.anchorId) {
                continue;
            }
        } else if (item.getContentType() != ChatLogItem::ContentType::fileTransfer
                   || item.getContentAsFile().file.resumeFileId != effect.anchorId) {
            continue;
        }

        result.matched = true;
        result.idx = it->first;
        result.author = author;
        result.timestamp = item.getTimestamp();
        Air::EntryMarks* marks = nullptr;
        if (effect.anchor == Anchor::Text) {
            ChatLogMessage& message = item.getContentAsMessage();
            result.before = message.message;
            marks = &message.marks;
        } else {
            ChatLogFile& file = item.getContentAsFile();
            result.file = file.file;
            marks = &file.marks;
        }

        switch (effect.kind) {
        case Kind::Edit: {
            Message& message = item.getContentAsMessage().message;
            if (!marks->acceptsEdit(effect.time, effect.text, message.content)) {
                return result;
            }
            message.content = effect.text;
            marks->edited = true;
            marks->editedAt = effect.time;
            result.change = Change::Edited;
            break;
        }
        case Kind::Delete:
            hiddenItems.insert(it->first);
            result.change = Change::Deleted;
            break;
        case Kind::Reaction: {
            const QString actor = Air::LocalStore::hashedKey(sender.toString());
            const QString emojiBefore = marks->emojiOf(actor);
            // KHANDAQ (01.12.2026): in a group the newest of each member by the time its packet
            // carries wins, after a restart too (the times are kept with the marks); a copy, or
            // an older one, changes nothing.
            const bool changed = inGroup
                                     ? marks->reactAt(actor, effect.emoji, effect.add, effect.time)
                                     : marks->react(actor, effect.emoji, effect.add);
            if (!changed) {
                return result;
            }
            result.change = Change::Reacted;
            // KHANDAQ (0.2.64): only an emoji that is the actor's now and was not before is news.
            // The same one sent again still changes the marks when others reacted after it (it
            // goes to the end of its row), and one that a full row leaves out only took the old
            // one away.
            result.reactedToOwn = effect.add && emojiBefore != effect.emoji
                                  && marks->emojiOf(actor) == effect.emoji && !author.isEmpty()
                                  && (author == ownKey || author == selfKey);
            break;
        }
        }
        result.marks = *marks;
        emit itemUpdated(it->first);
        if (result.change == Change::Deleted) {
            noteDeleted(author, result.timestamp);
        }
        return result;
    }
    return result;
}

SessionChatLog::EffectResult SessionChatLog::removeEntry(ChatLogIdx idx)
{
    EffectResult result;
    const auto it = items.find(idx);
    if (it == items.end() || hiddenItems.count(idx) != 0) {
        return result;
    }
    ChatLogItem& item = it->second;
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        result.before = item.getContentAsMessage().message;
        break;
    case ChatLogItem::ContentType::fileTransfer:
        result.file = item.getContentAsFile().file;
        break;
    case ChatLogItem::ContentType::systemMessage:
        return result;
    }
    result.change = EffectResult::Change::Deleted;
    result.idx = idx;
    result.author = item.getSender();
    result.timestamp = item.getTimestamp();
    hiddenItems.insert(idx);
    emit itemUpdated(idx);
    noteDeleted(result.author, result.timestamp);
    return result;
}

bool SessionChatLog::deleteEntry(ChatLogIdx idx)
{
    return removeEntry(idx).change == EffectResult::Change::Deleted;
}

void SessionChatLog::noteDeleted(const ToxPk& author, const QDateTime& timestamp)
{
    // KHANDAQ (28.11.2026, inbox #10): a reply to it says it was deleted.
    Air::DeletedTarget target;
    target.authorTail = Air::keyTail(author.toString());
    target.timeMs = timestamp.toMSecsSinceEpoch();
    deletedMarks.append(target);
    if (deletedMarks.size() > Air::replyDeletedLimit) {
        deletedMarks.removeFirst();
    }
    emit targetDeleted();
}

QVector<Air::DeletedTarget> SessionChatLog::deletedTargets() const
{
    return deletedMarks;
}

bool SessionChatLog::isShown(ChatLogIdx idx) const
{
    return hiddenItems.count(idx) == 0;
}

bool SessionChatLog::isCancelled(ChatLogIdx idx) const
{
    return hiddenItems.count(idx) != 0;
}

bool SessionChatLog::dispatchIdOf(ChatLogIdx idx, DispatchedMessageId* id) const
{
    for (auto it = outgoingMessages.constBegin(); it != outgoingMessages.constEnd(); ++it) {
        if (it.value() == idx) {
            *id = it.key();
            return true;
        }
    }
    return false;
}

bool SessionChatLog::changeOwnWaiting(ChatLogIdx idx, const QString& content)
{
    const auto it = items.find(idx);
    if (it == items.end() || hiddenItems.count(idx) != 0
        || it->second.getContentType() != ChatLogItem::ContentType::message
        || it->second.getSender() != coreIdHandler.getSelfPublicKey()) {
        return false;
    }
    ChatLogMessage& entry = it->second.getContentAsMessage();
    if (entry.message.content == content) {
        return false;
    }
    entry.message.content = content;
    emit itemUpdated(idx);
    return true;
}

bool SessionChatLog::toggleOwnReaction(ChatLogIdx idx, const QString& emoji, QString* ownAfter)
{
    // Our reaction never comes back through applyEffect, which drops what our keys did.
    const auto it = items.find(idx);
    if (it == items.end() || hiddenItems.count(idx) != 0 || emoji.isEmpty()) {
        return false;
    }
    ChatLogItem& item = it->second;
    Air::EntryMarks* marks = nullptr;
    if (item.getContentType() == ChatLogItem::ContentType::message) {
        marks = &item.getContentAsMessage().marks;
    } else if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        marks = &item.getContentAsFile().marks;
    } else {
        return false;
    }
    const QString own = Air::ownReactionActor();
    if (!marks->react(own, emoji, marks->emojiOf(own) != emoji)) {
        return false;
    }
    if (ownAfter) {
        // What the entry keeps, which is what goes: a new emoji past EntryMarks::maxEmoji is not.
        *ownAfter = marks->emojiOf(own);
    }
    emit itemUpdated(idx);
    return true;
}

bool SessionChatLog::editOwnMessage(ChatLogIdx idx, bool isAction, const QString& content,
                                    quint32 time)
{
    const auto it = items.find(idx);
    if (it == items.end() || hiddenItems.count(idx) != 0
        || it->second.getContentType() != ChatLogItem::ContentType::message
        || it->second.getSender() != coreIdHandler.getSelfPublicKey()) {
        return false;
    }
    ChatLogMessage& entry = it->second.getContentAsMessage();
    if (entry.message.content == content && entry.message.isAction == isAction) {
        return false;
    }
    entry.message.content = content;
    entry.message.isAction = isAction;
    entry.marks.edited = true;
    entry.marks.editedAt = time;
    emit itemUpdated(idx);
    return true;
}

void SessionChatLog::addSystemMessage(const SystemMessage& message)
{
    auto messageIdx = nextIdx++;

    items.emplace(messageIdx, ChatLogItem(message));

    emit itemUpdated(messageIdx);
}

void SessionChatLog::insertCompleteMessageAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName,
                                                const ChatLogMessage& message)
{
    auto item = ChatLogItem(sender, senderName, message);

    assert(message.state == MessageState::complete);

    items.emplace(idx, std::move(item));
}

void SessionChatLog::insertIncompleteMessageAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName,
                                                  const ChatLogMessage& message,
                                                  DispatchedMessageId dispatchId)
{
    auto item = ChatLogItem(sender, senderName, message);

    assert(message.state == MessageState::pending);

    items.emplace(idx, std::move(item));
    outgoingMessages.insert(dispatchId, idx);
}

void SessionChatLog::insertBrokenMessageAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName,
                                              const ChatLogMessage& message)
{
    auto item = ChatLogItem(sender, senderName, message);

    assert(message.state == MessageState::broken);

    items.emplace(idx, std::move(item));
}

void SessionChatLog::insertFileAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName, const ChatLogFile& file)
{
    auto item = ChatLogItem(sender, senderName, file);
    // KHANDAQ (05.12.2026, K-01): a file another member relayed names nobody (History keeps it so).
    item.setAuthorUnconfirmed(file.file.authorUnconfirmed);

    items.emplace(idx, std::move(item));
}

ChatLogIdx SessionChatLog::appendFile(const ToxPk& sender, const ChatLogFile& file)
{
    const ChatLogIdx idx = nextIdx++;
    items.emplace(idx, ChatLogItem(sender, resolveSenderNameFromSender(sender), file));
    emit itemUpdated(idx);
    return idx;
}

void SessionChatLog::retargetFiles(const QString& from, const QString& to)
{
    const QString prefix = from + QLatin1Char('/');
    std::vector<ChatLogIdx> moved;
    for (auto& item : items) {
        if (item.second.getContentType() != ChatLogItem::ContentType::fileTransfer) {
            continue;
        }
        ToxFile& file = item.second.getContentAsFile().file;
        if (file.filePath.startsWith(prefix)) {
            file.filePath = to + QLatin1Char('/') + file.filePath.mid(prefix.size());
            moved.push_back(item.first);
        }
    }
    for (const ChatLogIdx idx : moved) {
        emit itemUpdated(idx);
    }
}

void SessionChatLog::insertSystemMessageAtIdx(ChatLogIdx idx, SystemMessage message)
{
    auto item = ChatLogItem(std::move(message));

    items.emplace(idx, std::move(item));
}

/**
 * @brief Inserts message data into the chatlog buffer
 * @note Owner of SessionChatLog is in charge of attaching this to the appropriate IMessageDispatcher
 */
void SessionChatLog::onMessageReceived(const ToxPk& sender, const Message& message)
{
    onRelayedMessageReceived(sender, resolveSenderNameFromSender(sender), message);
}

void SessionChatLog::onRelayedMessageReceived(const ToxPk& sender, const QString& senderName,
                                              const Message& message, bool authorUnconfirmed)
{
    auto messageIdx = nextIdx++;

    ChatLogMessage chatLogMessage;
    chatLogMessage.state = MessageState::complete;
    chatLogMessage.message = message;
    ChatLogItem item(sender, senderName, chatLogMessage);
    item.setAuthorUnconfirmed(authorUnconfirmed);
    items.emplace(messageIdx, std::move(item));

    emit itemUpdated(messageIdx);
}

bool SessionChatLog::confirmOwnText(const ToxPk& member, const QByteArray& wireId, ChatLogIdx* idx)
{
    if (member.isEmpty() || wireId.isEmpty()) {
        return false;
    }
    const ToxPk self = coreIdHandler.getSelfPublicKey();
    // The newest first: a member confirms a text as it comes to them.
    for (auto it = items.rbegin(); it != items.rend(); ++it) {
        ChatLogItem& item = it->second;
        if (hiddenItems.count(it->first) != 0 || item.getSender() != self
            || item.getContentType() != ChatLogItem::ContentType::message) {
            continue;
        }
        ChatLogMessage& text = item.getContentAsMessage();
        if (text.message.wireId != wireId) {
            continue;
        }
        const bool first = text.confirmers.isEmpty();
        if (!Air::countConfirmer(&text.confirmers,
                                 Air::LocalStore::hashedKey(member.toString()))) {
            return false;
        }
        if (idx) {
            *idx = it->first;
        }
        if (first) {
            emit itemUpdated(it->first);
        }
        return true;
    }
    return false;
}

int SessionChatLog::confirmAuthor(const ToxPk& sender, const QByteArray& wireId,
                                  const QString& content)
{
    if (wireId.isEmpty()) {
        return 0;
    }
    int confirmed = 0;
    for (auto it = items.begin(); it != items.end(); ++it) {
        ChatLogItem& item = it->second;
        if (!item.isAuthorUnconfirmed() || item.getSender() != sender
            || item.getContentType() != ChatLogItem::ContentType::message) {
            continue;
        }
        const Message& message = item.getContentAsMessage().message;
        if (message.wireId != wireId || message.content != content) {
            continue;
        }
        item.setAuthorUnconfirmed(false);
        ++confirmed;
        emit itemUpdated(it->first);
    }
    return confirmed;
}

bool SessionChatLog::dateText(const ToxPk& sender, const QByteArray& wireId,
                              const QDateTime& sentAt,
                              const std::function<bool(const Message&)>& takes)
{
    if (wireId.isEmpty() || !sentAt.isValid() || !takes) {
        return false;
    }
    for (auto it = items.rbegin(); it != items.rend(); ++it) {
        ChatLogItem& item = it->second;
        if (item.getSender() != sender
            || item.getContentType() != ChatLogItem::ContentType::message) {
            continue;
        }
        ChatLogMessage& entry = item.getContentAsMessage();
        if (entry.message.wireId != wireId) {
            continue;
        }
        if (!takes(entry.message)) {
            return false;
        }
        entry.message.sentAt = sentAt;
        emit itemUpdated(it->first);
        return true;
    }
    return false;
}

int SessionChatLog::nameAuthor(const ToxPk& sender, const QString& name)
{
    const QString key = sender.toString();
    if (Air::authorUnnamed(name, key)) {
        return 0;
    }
    int named = 0;
    for (auto it = items.begin(); it != items.end(); ++it) {
        ChatLogItem& item = it->second;
        if (item.getSender() != sender || !Air::authorUnnamed(item.getDisplayName(), key)) {
            continue;
        }
        item.setDisplayName(name);
        ++named;
        emit itemUpdated(it->first);
    }
    return named;
}

int SessionChatLog::renameAuthors(const std::function<QString(const ToxPk&)>& nameNow)
{
    QHash<ToxPk, QString> names;
    int renamed = 0;
    for (auto it = items.begin(); it != items.end(); ++it) {
        ChatLogItem& item = it->second;
        if (item.getContentType() == ChatLogItem::ContentType::systemMessage) {
            continue;
        }
        const ToxPk& sender = item.getSender();
        auto known = names.constFind(sender);
        if (known == names.constEnd()) {
            known = names.insert(sender, nameNow(sender));
        }
        const QString& name = known.value();
        if (Air::authorUnnamed(name, sender.toString()) || item.getDisplayName() == name) {
            continue;
        }
        item.setDisplayName(name);
        ++renamed;
        emit itemUpdated(it->first);
    }
    return renamed;
}

/**
 * @brief Inserts message data into the chatlog buffer
 * @note Owner of SessionChatLog is in charge of attaching this to the appropriate IMessageDispatcher
 */
void SessionChatLog::onMessageSent(DispatchedMessageId id, const Message& message)
{
    auto messageIdx = nextIdx++;

    ChatLogMessage chatLogMessage;
    chatLogMessage.state = MessageState::pending;
    chatLogMessage.message = message;
    const ToxPk selfPk = coreIdHandler.getSelfPublicKey();
    const QString selfName = resolveSenderNameFromSender(selfPk);
    items.emplace(messageIdx, ChatLogItem(selfPk, selfName, chatLogMessage));

    outgoingMessages.insert(id, messageIdx);

    emit itemUpdated(messageIdx);
}

/**
 * @brief Marks the associated message as complete and notifies any listeners
 * @note Owner of SessionChatLog is in charge of attaching this to the appropriate IMessageDispatcher
 */
void SessionChatLog::onMessageComplete(DispatchedMessageId id)
{
    auto chatLogIdxIt = outgoingMessages.find(id);

    if (chatLogIdxIt == outgoingMessages.end()) {
        qWarning() << "Failed to find outgoing message";
        return;
    }

    const auto& chatLogIdx = *chatLogIdxIt;
    auto messageIt = items.find(chatLogIdx);

    if (messageIt == items.end()) {
        qWarning() << "Failed to look up message in chat log";
        return;
    }

    messageIt->second.getContentAsMessage().state = MessageState::complete;

    emit itemUpdated(messageIt->first);
}

const Message* SessionChatLog::onMessageWireIdAssigned(DispatchedMessageId id,
                                                       const QByteArray& wireId)
{
    const auto chatLogIdxIt = outgoingMessages.find(id);
    if (chatLogIdxIt == outgoingMessages.end()) {
        return nullptr;
    }
    const auto messageIt = items.find(*chatLogIdxIt);
    if (messageIt == items.end()
        || messageIt->second.getContentType() != ChatLogItem::ContentType::message) {
        return nullptr;
    }
    Message& message = messageIt->second.getContentAsMessage().message;
    message.wireId = wireId;
    return &message;
}

void SessionChatLog::onMessageBroken(DispatchedMessageId id, BrokenMessageReason reason)
{
    std::ignore = reason;
    auto chatLogIdxIt = outgoingMessages.find(id);

    if (chatLogIdxIt == outgoingMessages.end()) {
        qWarning() << "Failed to find outgoing message";
        return;
    }

    const auto& chatLogIdx = *chatLogIdxIt;
    auto messageIt = items.find(chatLogIdx);

    if (messageIt == items.end()) {
        qWarning() << "Failed to look up message in chat log";
        return;
    }

    // NOTE: Reason for broken message not currently shown in UI, but it could be
    messageIt->second.getContentAsMessage().state = MessageState::broken;

    emit itemUpdated(messageIt->first);
}

bool SessionChatLog::isCurrentFile(const ToxFile& file) const
{
    return std::any_of(currentFileTransfers.begin(), currentFileTransfers.end(),
                       [&](const CurrentFileTransfer& transfer) {
                           return sameTransfer(transfer.file, file);
                       });
}

SessionChatLog::FileReplied SessionChatLog::replyFile(const ToxPk& sender,
                                                     const QByteArray& fileId,
                                                     const QString& head)
{
    if (fileId.isEmpty() || head.isEmpty() || sender == coreIdHandler.getSelfPublicKey()) {
        return FileReplied::Missing;
    }
    for (auto it = items.rbegin(); it != items.rend(); ++it) {
        if (it->second.getContentType() != ChatLogItem::ContentType::fileTransfer
            || hiddenItems.count(it->first) != 0 || it->second.getSender() != sender) {
            continue;
        }
        ToxFile& shown = it->second.getContentAsFile().file;
        if (shown.resumeFileId != fileId || shown.direction != ToxFile::RECEIVING) {
            continue;
        }
        if (!shown.replyHeader.isEmpty()) {
            return FileReplied::Kept;
        }
        shown.replyHeader = head;
        for (CurrentFileTransfer& transfer : currentFileTransfers) {
            if (transfer.idx == it->first) {
                transfer.file.replyHeader = head;
            }
        }
        emit itemUpdated(it->first);
        return FileReplied::Shown;
    }
    return FileReplied::Missing;
}

bool SessionChatLog::findFileEntry(const QByteArray& fileId, ToxFile::FileDirection direction,
                                   ToxFile* found) const
{
    ChatLogIdx idx;
    if (!fileEntryIdx(fileId, direction, &idx)) {
        return false;
    }
    if (found) {
        *found = items.at(idx).getContentAsFile().file;
    }
    return true;
}

SessionChatLog::EffectResult SessionChatLog::removeFileEntry(const QByteArray& fileId,
                                                             ToxFile::FileDirection direction)
{
    ChatLogIdx idx;
    if (!fileEntryIdx(fileId, direction, &idx)) {
        return EffectResult();
    }
    return removeEntry(idx);
}

bool SessionChatLog::fileEntryIdx(const QByteArray& fileId, ToxFile::FileDirection direction,
                                  ChatLogIdx* idx) const
{
    if (fileId.isEmpty()) {
        return false;
    }
    for (auto it = items.rbegin(); it != items.rend(); ++it) {
        if (it->second.getContentType() != ChatLogItem::ContentType::fileTransfer
            || hiddenItems.count(it->first) != 0) {
            continue;
        }
        const ToxFile& shown = it->second.getContentAsFile().file;
        if (shown.resumeFileId == fileId && shown.direction == direction) {
            *idx = it->first;
            return true;
        }
    }
    return false;
}

/**
 * @brief Updates file state in the chatlog
 * @note The files need to be pre-filtered for the current chat since we do no validation
 * @note This should be attached to any CoreFile signal that fits the signature
 */
void SessionChatLog::onFileUpdated(const ToxPk& sender, const ToxFile& file)
{
    auto fileIt = std::find_if(currentFileTransfers.begin(), currentFileTransfers.end(),
                               [&](const CurrentFileTransfer& transfer) {
                                   return sameTransfer(transfer.file, file);
                               });
    // KHANDAQ (28.11.2026): the reply a file was sent as stays on its entry through the updates
    // of its transfer, which carry none for a file of someone else (replyFile gave it). KHANDAQ
    // (GRP-24): and so does the time it was sent, which its entry is dated by.
    const auto takeFile = [&file](ToxFile& shown) {
        const QString replyHeader = shown.replyHeader;
        const QDateTime sentTime = shown.sentTime;
        shown = file;
        if (shown.replyHeader.isEmpty()) {
            shown.replyHeader = replyHeader;
        }
        if (!shown.sentTime.isValid()) {
            shown.sentTime = sentTime;
        }
    };

    ChatLogIdx messageIdx;
    // KHANDAQ (0.2.57): a file that goes on in an entry of before, which ended, makes no new one:
    // that entry moves again. ChatHistory keeps its history row for it the same way.
    if (fileIt == currentFileTransfers.end() && file.status == ToxFile::INITIALIZING
        && file.continued && fileEntryIdx(file.resumeFileId, file.direction, &messageIdx)) {
        CurrentFileTransfer currentTransfer;
        currentTransfer.idx = messageIdx;
        takeFile(items.at(messageIdx).getContentAsFile().file);
        currentTransfer.file = items.at(messageIdx).getContentAsFile().file;
        currentFileTransfers.push_back(currentTransfer);
    } else if (fileIt == currentFileTransfers.end() && file.status == ToxFile::INITIALIZING) {
        assert(file.status == ToxFile::INITIALIZING);
        CurrentFileTransfer currentTransfer;
        currentTransfer.file = file;
        currentTransfer.idx = nextIdx++;
        currentFileTransfers.push_back(currentTransfer);

        // KHANDAQ (inbox #137, 04.12.2026): a relayed file stands at the time on its row, among
        // the texts of then (DisplayOrder), as ChatHistory keeps its row.
        const auto chatLogFile = ChatLogFile{file.entryTime(), file, {}};
        ChatLogItem item(sender, resolveSenderNameFromSender(sender), chatLogFile);
        // KHANDAQ (05.12.2026, K-01): one another member relayed says "Author not confirmed".
        item.setAuthorUnconfirmed(file.authorUnconfirmed);
        items.emplace(currentTransfer.idx, std::move(item));
        messageIdx = currentTransfer.idx;
    } else if (fileIt != currentFileTransfers.end()) {
        messageIdx = fileIt->idx;
        takeFile(items.at(messageIdx).getContentAsFile().file);
        fileIt->file = items.at(messageIdx).getContentAsFile().file;
    } else {
        // This may be a file unbroken message that we don't handle ATM
        return;
    }

    if (toxFileIsComplete(file.status)) {
        currentFileTransfers.erase(fileIt);
    }

    emit itemUpdated(messageIdx);
}

void SessionChatLog::onFileTransferRemotePausedUnpaused(const ToxPk& sender, const ToxFile& file,
                                                        bool /*paused*/)
{
    onFileUpdated(sender, file);
}

void SessionChatLog::onFileTransferBrokenUnbroken(const ToxPk& sender, const ToxFile& file,
                                                  bool /*broken*/)
{
    onFileUpdated(sender, file);
}
