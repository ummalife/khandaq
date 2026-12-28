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

#include "ichatlog.h"
#include "imessagedispatcher.h"
#include "src/model/air/airmessagemarks.h"

#include <QList>
#include <QObject>

#include <functional>
#include <set>

struct SessionChatLogMetadata;
class FriendList;
class GroupList;

class SessionChatLog : public IChatLog
{
    Q_OBJECT
public:
    SessionChatLog(const ICoreIdHandler& coreIdHandler_, FriendList& friendList,
        GroupList& groupList);
    SessionChatLog(ChatLogIdx initialIdx, const ICoreIdHandler& coreIdHandler_,
        FriendList& friendList, GroupList& groupList);

    ~SessionChatLog();
    const ChatLogItem& at(ChatLogIdx idx) const override;
    SearchResult searchForward(SearchPos startPos, const QString& phrase,
                               const ParameterSearch& parameter) const override;
    SearchResult searchBackward(SearchPos startPos, const QString& phrase,
                                const ParameterSearch& parameter) const override;
    /**
     * KHANDAQ (30.11.2026, inbox #72): what a search looks for phrase with (searchForward,
     * searchBackward).
     */
    static QRegularExpression searchRegexp(const QString& phrase, FilterSearch filter);
    /**
     * KHANDAQ (30.11.2026, inbox #72): the match of regexp in the words the entry item shows that a
     * search meets first there, as searchForward and searchBackward look into each entry: forward,
     * the first after the numMatches-th; backward, the last before it, or the last for 0. Its
     * place in the log is the caller's (pos.logIdx); not found in an entry that is no message.
     */
    static SearchResult searchIn(const ChatLogItem& item, const QRegularExpression& regexp,
                                 size_t numMatches, bool forward);
    ChatLogIdx getFirstIdx() const override;
    ChatLogIdx getNextIdx() const override;
    std::vector<DateChatLogIdxPair> getDateIdxs(const QDate& startDate, size_t maxDates) const override;
    void addSystemMessage(const SystemMessage& message) override;
    bool isShown(ChatLogIdx idx) const override;
    bool isCancelled(ChatLogIdx idx) const override;
    /**
     * KHANDAQ (parity MSG-29): the id the dispatcher sent our message at idx with, while it has
     * not gone whole (onMessageComplete forgets it); false for none.
     */
    bool dispatchIdOf(ChatLogIdx idx, DispatchedMessageId* id) const;
    /**
     * KHANDAQ (parity MSG-03, X-9 3.1): our text at idx that never left shows content: nobody saw
     * the words it had, so it is not marked edited. False for none, or the same words.
     */
    bool changeOwnWaiting(ChatLogIdx idx, const QString& content);
    bool toggleOwnReaction(ChatLogIdx idx, const QString& emoji, QString* ownAfter) override;
    /** KHANDAQ (28.11.2026, inbox #10): the messages applyEffect deleted since the log was made. */
    QVector<Air::DeletedTarget> deletedTargets() const override;
    /**
     * KHANDAQ (beta feedback 2026-11-22): our own text at idx, by the profile's key, takes new
     * words, an action or not, edited at time (seconds since 1970), and shows "edited" as an edit
     * by someone else does; applyEffect takes none of ours. Saved Messages edits its notes so.
     * @return False, and nothing changes, for an index without a text of ours shown, or the same
     * words
     */
    bool editOwnMessage(ChatLogIdx idx, bool isAction, const QString& content, quint32 time);

    void hideItem(ChatLogIdx idx);
    /**
     * KHANDAQ (parity GRP-06): takes out every item but the files under way; nothing is signalled.
     * An item keeps its index, as one hideItem took out.
     */
    void hideAll();
    int systemMessageCount() const override;
    void removeSystemMessages() override;
    QVector<Air::Attachment> attachments(const Air::AttachmentPlace& place, int count,
                                         bool byTime, bool* failed = nullptr) const override;
    /** Leaves out an item as it is loaded, one the history keeps erased; nothing is signalled. */
    void markHidden(ChatLogIdx idx);
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): an item as it is loaded whose author nothing proved
     * yet (ChatLogItem::isAuthorUnconfirmed); nothing is signalled.
     */
    void markAuthorUnconfirmed(ChatLogIdx idx);

    /**
     * KHANDAQ (0.2.57): whether an entry shows this transfer now, while it waits, moves or is
     * offered; the Tox file id says which, whatever toxcore numbers it now.
     */
    bool isCurrentFile(const ToxFile& file) const;
    /**
     * KHANDAQ (0.2.57): the newest entry shown of the file with this Tox file id, in this
     * direction, in whatever state it is.
     * @param found Takes the file of the entry; may be null.
     * @return Whether there is one
     */
    bool findFileEntry(const QByteArray& fileId, ToxFile::FileDirection direction,
                       ToxFile* found) const;

    /** KHANDAQ (28.11.2026): what replyFile did. */
    enum class FileReplied
    {
        /** The entry shows the quote now. */
        Shown,
        /** The entry has a reply already: the first one stays. */
        Kept,
        /** No entry of that file of sender is shown. */
        Missing,
    };
    /**
     * KHANDAQ (28.11.2026): the newest entry shown of the file with this Tox file id that sender
     * sent us takes head, the reply it was sent as (ToxFile::replyHeader), and is updated
     * (itemUpdated). Never an entry of ours.
     */
    FileReplied replyFile(const ToxPk& sender, const QByteArray& fileId, const QString& head);

    /** What an edit, a deletion or a reaction did to the log (stage 3, item 10). */
    struct EffectResult
    {
        enum class Change
        {
            None,
            Edited,
            Deleted,
            Reacted,
        };
        Change change = Change::None;
        /**
         * KHANDAQ (task 19 B, 03.12.2026): an entry of the log is what the effect points at,
         * changed or not; false when the log holds none (ChatHistory::applyEffect looks in the
         * history).
         */
        bool matched = false;
        ChatLogIdx idx{0};
        /** Who wrote the item, and when. */
        ToxPk author;
        QDateTime timestamp;
        /** A text as it was before an edit or a deletion. */
        Message before{};
        /** A file as it was when it was deleted or got a reaction. */
        ToxFile file;
        /** The marks of the item after the change. */
        Air::EntryMarks marks;
        /**
         * KHANDAQ (0.2.64): someone else added a reaction to a message or a file of ours, under
         * either of our keys, and their emoji stands on it now and did not before. Never for one
         * taken back, the same one sent again, one on a message of someone else, or one of ours,
         * which applyEffect never takes; the window alerts on it (Widget::friendReactionAlert).
         */
        bool reactedToOwn = false;
    };

    /**
     * Applies an edit, a deletion or a reaction of sender to the item it points at, by the rules
     * Android keeps: only the author edits or deletes, and only what they wrote here; anyone in the
     * conversation reacts, once per person, to anything; an older edit than the one shown, or one
     * of ours coming back, changes nothing. Of two items that answer, the newer takes it.
     * @param selfKey Our key as the others here know it: the profile's key between two people, our
     * key in the group in a group, which a reaction on one of our messages names.
     * @param inGroup KHANDAQ (01.12.2026): a group's reaction (0x43) is ordered by the time it
     * carries (Air::EntryMarks::reactAt): one older than the newest of its sender changes nothing.
     */
    EffectResult applyEffect(const ToxPk& sender, const Air::MessageEffect& effect,
                             const ToxPk& selfKey, bool inGroup = false);
    /**
     * KHANDAQ (wave 1, 30.11.2026): deletes the message or the file at idx on this device, whoever
     * wrote it, as a deletion by its author does (applyEffect): Change::Deleted with the item as it
     * was, None for an item that is no message or file shown.
     */
    EffectResult removeEntry(ChatLogIdx idx);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): removeEntry of the newest entry of the file with this id
     * in this direction (findFileEntry); nothing when there is none.
     */
    EffectResult removeFileEntry(const QByteArray& fileId, ToxFile::FileDirection direction);
    bool deleteEntry(ChatLogIdx idx) override;

    void insertCompleteMessageAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName,
                                    const ChatLogMessage& message);
    void insertIncompleteMessageAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName,
                                      const ChatLogMessage& message, DispatchedMessageId dispatchId);
    void insertBrokenMessageAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName,
                                  const ChatLogMessage& message);
    void insertFileAtIdx(ChatLogIdx idx, const ToxPk& sender, QString senderName, const ChatLogFile& file);
    /**
     * KHANDAQ (task 14, desktop part 2, G6): a file that is here whole and moves no more, put at
     * the next index at once, as a note of Saved Messages keeps one. Returns its index.
     */
    ChatLogIdx appendFile(const ToxPk& sender, const ChatLogFile& file);
    /**
     * KHANDAQ (G6): the files of the log in the folder from are in the folder to now (both
     * absolute): each takes its path there, and is updated.
     */
    void retargetFiles(const QString& from, const QString& to);
    void insertSystemMessageAtIdx(ChatLogIdx idx, SystemMessage message);
    /**
     * Gives a message of ours that waited the id its group gave it once it went
     * (IMessageDispatcher::messageWireIdAssigned).
     * @return The message, or nullptr when the log does not hold it
     */
    const Message* onMessageWireIdAssigned(DispatchedMessageId id, const QByteArray& wireId);

    /**
     * KHANDAQ (0.2.63): a message a member relayed from the history of a group, under the name the
     * chat knows its author by; none when the group does not know them yet (Air::authorUnnamed).
     * KHANDAQ (K-01, 29.11.2026, inbox #72): authorUnconfirmed when nothing proved who wrote it
     * (ChatLogItem::isAuthorUnconfirmed).
     */
    void onRelayedMessageReceived(const ToxPk& sender, const QString& senderName,
                                  const Message& message, bool authorUnconfirmed = false);
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): the author's own copy of a relayed text came. The items
     * of sender with that id (Message::wireId) and these words whose author nothing proved take the
     * author's name; each one that does is updated (itemUpdated). Never matched by time.
     * @return How many items took it
     */
    int confirmAuthor(const ToxPk& sender, const QByteArray& wireId, const QString& content);
    /**
     * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the newest text of sender with
     * that id (Message::wireId) says it was written at sentAt (Message::sentAt, which shownTime
     * reads) when takes says so of it, and is updated (itemUpdated); it keeps its place and the
     * time it came. Never matched by time.
     * @return Whether a text took it
     */
    bool dateText(const ToxPk& sender, const QByteArray& wireId, const QDateTime& sentAt,
                  const std::function<bool(const Message&)>& takes);
    /**
     * KHANDAQ (30.11.2026): member got the text of ours with that id (Message::wireId), the newest
     * one shown: they count among its confirmers once (Air::countConfirmer), by the hash of their
     * key (Air::LocalStore::hashedKey). The first who does gives it its two checks, and the item
     * is updated (itemUpdated); the ones after change nothing that shows.
     * @param idx Where the text is, when member counted
     * @return Whether member counted: false for no such text, one counted already, or the
     * confirmers full
     */
    bool confirmOwnText(const ToxPk& member, const QByteArray& wireId, ChatLogIdx* idx = nullptr);
    /**
     * KHANDAQ (0.2.63): the items of sender kept without a name (Air::authorUnnamed) take name, once
     * the group knows them; each one that does is updated (itemUpdated).
     * @return How many items took it
     */
    int nameAuthor(const ToxPk& sender, const QString& name);
    /**
     * KHANDAQ (inbox #76, 29.11.2026): the texts and files of each author take the name nameNow
     * gives them, asked once for each author: the name they have now. An author it gives none
     * (Air::authorUnnamed) keeps the names their items show. Each item whose name changes is
     * updated (itemUpdated); one shown under "Author not confirmed" still names nobody.
     * @return How many items took a name
     */
    int renameAuthors(const std::function<QString(const ToxPk&)>& nameNow);

public slots:
    void onMessageReceived(const ToxPk& sender, const Message& message);
    void onMessageSent(DispatchedMessageId id, const Message& message);
    void onMessageComplete(DispatchedMessageId id);
    void onMessageBroken(DispatchedMessageId id, BrokenMessageReason reason);

    void onFileUpdated(const ToxPk& sender, const ToxFile& file);
    void onFileTransferRemotePausedUnpaused(const ToxPk& sender, const ToxFile& file, bool paused);
    void onFileTransferBrokenUnbroken(const ToxPk& sender, const ToxFile& file, bool broken);


private:
    QString resolveSenderNameFromSender(const ToxPk &sender);
    bool fileEntryIdx(const QByteArray& fileId, ToxFile::FileDirection direction,
                      ChatLogIdx* idx) const;


private:
    const ICoreIdHandler& coreIdHandler;

    ChatLogIdx nextIdx = ChatLogIdx(0);

    std::map<ChatLogIdx, ChatLogItem> items;
    /** Items taken out by hideItem: gone, like a cancelled message. */
    std::set<ChatLogIdx> hiddenItems;
    /** The messages applyEffect deleted, the newest Air::replyDeletedLimit of them. */
    QVector<Air::DeletedTarget> deletedMarks;
    /** A reply to the message author wrote at timestamp says it was deleted (deletedMarks). */
    void noteDeleted(const ToxPk& author, const QDateTime& timestamp);

    struct CurrentFileTransfer
    {
        ChatLogIdx idx;
        ToxFile file;
    };

    /**
     * Short list of active file transfers in given log. This is to make it
     * so we don't have to search through all files that have ever been transferred
     * in order to find our existing transfers
     */
    std::vector<CurrentFileTransfer> currentFileTransfers;

    /**
     * Maps DispatchedMessageIds back to ChatLogIdxs. Messages are removed when the message
     * is marked as completed
     */
    QMap<DispatchedMessageId, ChatLogIdx> outgoingMessages;
    FriendList& friendList;
    GroupList& groupList;
};
