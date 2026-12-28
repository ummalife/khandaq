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
#include "sessionchatlog.h"
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airwrittentime.h"
#include "src/model/brokenmessagereason.h"
#include "src/persistence/history.h"

#include <QHash>
#include <QPair>
#include <QSet>
#include <QStringList>

#include <deque>
#include <functional>

class ChatBadgeBook;
class Settings;
class FriendList;
class GroupList;

class ChatHistory : public IChatLog
{
    Q_OBJECT
public:
    /** One of our messages that has not reached the person yet. */
    struct QueuedMessage
    {
        qint64 outboxId = -1;
        /** The text, without the action prefix. */
        QString text;
        bool isAction = false;
        QDateTime timestamp;
        /** The delivery gave up on it: it waits for "Retry" instead of the person. */
        bool failed = false;
        /** KHANDAQ (0.2.57): the msgV3 id it went with, which "Retry" sends it with again. */
        QByteArray msgV3Id;
    };

    /**
     * @param entryStore_ Keeps the edits and reactions shown on entries and the ids a group gave
     * its messages between launches (stage 3, item 10), and the members a group listed; without
     * it they last until the app quits.
     */
    ChatHistory(Chat& chat_, History* history_, const ICoreIdHandler& coreIdHandler_,
                const Settings& settings_, IMessageDispatcher& messageDispatcher,
                FriendList& friendList_, GroupList& groupList,
                Air::EntryMarksStore* entryStore_ = nullptr);
    const ChatLogItem& at(ChatLogIdx idx) const override;
    SearchResult searchForward(SearchPos startIdx, const QString& phrase,
                               const ParameterSearch& parameter) const override;
    SearchResult searchBackward(SearchPos startIdx, const QString& phrase,
                                const ParameterSearch& parameter) const override;
    ChatLogIdx getFirstIdx() const override;
    ChatLogIdx getNextIdx() const override;
    std::vector<DateChatLogIdxPair> getDateIdxs(const QDate& startDate, size_t maxDates) const override;
    void addSystemMessage(const SystemMessage& message) override;
    /** KHANDAQ (GRP-09): an entry of a member hidden here is kept, and not shown (hidesEntry). */
    bool isShown(ChatLogIdx idx) const override;
    bool isCancelled(ChatLogIdx idx) const override;
    /** KHANDAQ (GRP-09, 10.12.2026): without the reactions of the members hidden here. */
    Air::EntryMarks shownMarks(const Air::EntryMarks& marks) const override;
    /**
     * KHANDAQ (GRP-09, 10.12.2026): whether the message or the file at idx is of a member this
     * profile hides in a group (Settings::getHiddenMembers): it is kept with what comes to it
     * (edits, deletions, reactions), and the log, its search, its files, the row of the chat and
     * its counts leave it out (docs/DESIGN-group-mentions-hidden.md 3.3 rule 1).
     */
    bool hidesEntry(ChatLogIdx idx) const;
    /**
     * KHANDAQ (GRP-09, 10.12.2026): how many of the unread entries of a group, the newest unread
     * of them, are of member: what hiding them takes back from the count (3.3 rule 2). Our own,
     * the lines of the system, relayed files and the entries of the other members hidden here
     * counted nothing; the count of the row says how many there are.
     */
    int unreadOf(const ToxPk& member, int unread) const;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7, rule 4): whether the entry at gone, which
     * its author deleted or whose end came, is one of the newest unread entries of the others the
     * count of the chat stands for (in a group, not of a member hidden here).
     */
    bool countedUnread(ChatLogIdx gone, int unread) const;
    /**
     * KHANDAQ (28.11.2026, inbox #10): those the history keeps (History::addDeletedTarget) and
     * those of this run, a deletion of a text not loaded among them.
     */
    QVector<Air::DeletedTarget> deletedTargets() const override;
    /**
     * KHANDAQ (29.11.2026, owner item 2): those the conversation does not hold yet from the
     * history, by their time (History::getEntriesForChatDated), as it would load them: their
     * author, their time and their words or file. The history is not read for a while after the
     * newest of them.
     */
    void entriesDated(qint64 fromMs, qint64 toMs, const EntryFilter& keep,
                      const EntryTaker& take) const override;
    /** KHANDAQ (29.11.2026, review): one not held is counted for in the history. */
    ChatLogIdx idxOf(const DatedPlace& place) const override;
    /**
     * KHANDAQ (30.11.2026, inbox #72): the entries not held yet are read in the history
     * (History::getNewestTimeAmongFirst), which loads none of them.
     */
    qint64 newestTimeIn(ChatLogIdx first, ChatLogIdx end) const override;
    /**
     * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): those the conversation does not hold
     * yet are read from the history (History::getEntriesAmongFirst) off the main thread, as
     * entriesDated would give them: not one deleted by its author, taken back here, failed or of a
     * member hidden here; nothing is loaded.
     */
    SearchSource searchSource() const override;
    /**
     * KHANDAQ (29.11.2026, owner item 2): the first entry the conversation holds; at() loads those
     * before it from the history, entriesDated reads them without.
     */
    ChatLogIdx firstHeldIdx() const;
    /** KHANDAQ (0.2.63): and keeps our reaction in the entry store, as the others' are kept. */
    bool toggleOwnReaction(ChatLogIdx idx, const QString& emoji, QString* ownAfter) override;
    /**
     * KHANDAQ (28.11.2026): the history keeps the new words, as it keeps an edit by someone else
     * (applyEffect), and the entry store the mark "edited", after a restart too.
     */
    bool editOwnText(ChatLogIdx idx, const QString& raw, quint32 time) override;

    /** The messages to one person that have not reached them, oldest first; none for a group. */
    QVector<QueuedMessage> queuedMessages() const;
    /** Takes a waiting or failed message back: it is not sent again and leaves the conversation. */
    void cancelQueuedMessage(qint64 outboxId);
    /**
     * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.2): Delete of our text at idx that is still
     * on its way. To a person, one the queue holds is taken back as cancelQueuedMessage takes it:
     * it leaves the conversation at once. In a group, one that waits for the group goes no more
     * and the history keeps it as never sent; its entry stays for deleteEntry. False, and
     * nothing changes, for one that went or waits nowhere.
     */
    bool takeBackQueued(ChatLogIdx idx);
    /**
     * KHANDAQ (parity MSG-03, X-9 3.1): whether our text at idx waits where it was written and was
     * never handed to the network in this run (IMessageDispatcher::isWaiting). One the queue kept
     * from an earlier run may have left then: it counts as left.
     */
    bool waitsUnsent(ChatLogIdx idx) const;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): the keys, in upper hex, of the
     * authors of a text or file the history keeps in this chat (History::authorsOf); none without
     * a history.
     */
    QSet<QString> authorKeys() const;
    /**
     * KHANDAQ (parity MSG-03): our text at idx that waitsUnsent goes with raw instead, in one step
     * before anything may send it: what the dispatcher holds, the entry (no mark "edited"), the
     * queue of a person and its row, and the history. False, and nothing changes, otherwise.
     */
    bool changeQueued(ChatLogIdx idx, const QString& raw);
    /** KHANDAQ (parity MSG-03): where the queue of a person shows its message outboxId. */
    bool queuedIdx(qint64 outboxId, ChatLogIdx* idx) const;

    /**
     * Applies an edit, a deletion or a reaction of sender (SessionChatLog::applyEffect) and keeps
     * it: the new words or the erased message in the history, the marks in the entry store.
     *
     * KHANDAQ (beta feedback 2026-11-22): in a group a deletion is kept as well, whatever the
     * conversation holds of it (History::addDeletion), and one of a message the conversation has
     * not loaded erases it in the history: a text by the id the entry store keeps for it, among
     * the last texts of its author, a file by its id, if the author sent it.
     */
    /**
     * KHANDAQ (wave 1, 30.11.2026): deletes the message or the file at idx on this device
     * (SessionChatLog::removeEntry) and keeps it so, as applyEffect keeps a deletion by its author.
     */
    bool deleteEntry(ChatLogIdx idx) override;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the preview of a picture of the history for new members
     * goes, its full picture under the same id having come (rule 31): from the log and from the
     * history, without a deletion kept for its author, whose file it is.
     */
    void dropPreview(const QByteArray& fileId, const ToxPk& author);
    /**
     * KHANDAQ (parity GRP-06): the history of the conversation goes from this device: its entries
     * here (cleared), and its rows in the history (History::clearChatMessages), after a restart
     * too. In a group the members relay its last hours to whoever asks: what they could bring back,
     * of theirs and of ours, stays deleted (keepCleared). The texts that wait to be sent go as
     * well; the dispatcher has to let go of them first (GroupMessageDispatcher::dropWaiting).
     * KHANDAQ (task 19C, CNT-12): between two people the same, and what waits for them in the
     * queue (Outbox) goes as well, unsent; nothing is sent to them.
     */
    bool clearHistory() override;
    int systemMessageCount() const override;
    void removeSystemMessages() override;
    /**
     * Of the history, while it keeps the conversation: those not loaded too. KHANDAQ (MED-29): a
     * file of theirs under way as its entry shows it, which its row says only at its start and end.
     */
    QVector<Air::Attachment> attachments(const Air::AttachmentPlace& place, int count,
                                         bool byTime, bool* failed = nullptr) const override;
    SessionChatLog::EffectResult applyEffect(const ToxPk& sender, const Air::MessageEffect& effect,
                                             const ToxPk& selfKey);
    /**
     * KHANDAQ (beta feedback 2026-11-22): whether author deleted that text or file of this group
     * (History::addDeletion): a copy of it that comes again, live or relayed, is not shown. False
     * between two people and without the history.
     */
    bool isDeleted(const ToxPk& author, Air::MessageEffect::Anchor anchor,
                   const QByteArray& anchorId) const;
    /**
     * KHANDAQ (01.12.2026): whether the history keeps an entry of the file with this Tox file id
     * that sender sent to this group, whatever became of it (History::hasReceivedFile): a copy of
     * its offer that toxcore hands over again, after a restart too, shows nothing again, and a
     * finished, cancelled or declined one does not start over (Widget::startGroupFileEntry). False
     * between two people and without the history.
     */
    bool keepsReceivedFile(const ToxPk& sender, const QByteArray& fileId) const;
    /**
     * KHANDAQ (inbox #106, task 14): who sent the file of this group with this Tox file id, as the
     * history keeps it (History::receivedFileSender); empty between two people and without it.
     */
    ToxPk receivedFileSender(const QByteArray& fileId) const;
    /**
     * KHANDAQ (CNT-11, inbox #141): the name the member with this key is known by in this group
     * now: listed, or kept from when the group listed them last (currentAuthorName), and with
     * withHistory, else as its history last kept them (relayedAuthorName), which asks the
     * database. Empty when nothing here names them, for ourselves and between two people.
     */
    QString memberNameNow(const ToxPk& member, bool withHistory) const;
    /**
     * KHANDAQ (inbox #106, task 14): whether our file with this Tox file id, which went at sentMs,
     * has its entry in the session log, loaded from the history up to it when it is older than what
     * was read: an offer of it again (CoreFile::sendFile under its id) then moves that entry
     * instead of making a new one. False without the history when it is not there.
     */
    bool holdsSentFileEntry(const QByteArray& fileId, qint64 sentMs) const;
    /**
     * KHANDAQ (28.11.2026): the reply a file of sender was sent as (packet 191 or 0x45, SPEC 28.11
     * item 2): their entry of that file shows it as a quote, and the entry store keeps it. One
     * whose entry is not shown yet waits for it a while (Air::FileReplyWaits); an entry of ours,
     * or one that has its reply already, takes none.
     * @return Whether an entry took it now
     */
    bool applyFileReply(const ToxPk& sender, const Air::FileReply& reply);

    /**
     * KHANDAQ (0.2.57): read receipts between two people. The time, by our clock, of our own
     * message that a read receipt names; -1 when this conversation has none.
     */
    qint64 ownItemTime(const Air::SeenAnchor& anchor) const;
    /**
     * The newest message of the person that a read receipt can name
     * (History::newestIncomingAnchor); empty when there is none.
     */
    Air::SeenAnchor newestIncomingAnchor() const;
    /** Whether the person's text with this msgV3 id is here already: it came again. */
    bool hasIncomingText(const ToxPk& sender, const QByteArray& msgV3Id) const;
    /**
     * KHANDAQ (26.11.2026): a private message with a member of the group, which the feed shows
     * among the others (DESIGN-group-contacts-private-mentions.md, part 2): ours to them, author
     * our own key, or theirs to us, author their key. Its mark (Air::PrivateEntry) is kept before
     * it shows, and it is kept delivered and never handed to the dispatcher: it never goes to the
     * group, no receipt goes for it, and this client serves no history of a group (Core).
     */
    void addPrivateEntry(const ToxPk& author, const QString& text, const QDateTime& time,
                         const Air::PrivateEntry& entry);
    /** KHANDAQ (26.11.2026): by the mark addPrivateEntry kept, for a text of a group. */
    Air::PrivateEntry privateEntry(ChatLogIdx idx) const override;
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): the author's own copy of a text a member relayed
     * came (Core::groupSyncedTextProved): author's entries with the id the group gave it
     * (Air::groupWireId) and these words, kept under "Author not confirmed", take the author's
     * name, here and in the history. Matched by author, id and words, never by time; nothing is
     * added and nothing is told (syncedMessageAdded).
     * @return How many entries of the conversation took it
     */
    int confirmRelayedAuthor(const ToxPk& author, const QByteArray& wireId, const QString& text);
    /**
     * KHANDAQ (0.2.57): the newest entry loaded of the file with this Tox file id, in this
     * direction (SessionChatLog::findFileEntry): what an offer of it goes on with.
     */
    bool findFileEntry(const QByteArray& fileId, ToxFile::FileDirection direction,
                       ToxFile* found) const;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the file of the entry at its end, ours or theirs, is
     * named to letGo with its path before anything of it goes, so that the players let go of it (its voice note or
     * audio file, its circle) and nothing plays after them; Windows removes no file that is open. Nothing for a text,
     * an entry not loaded, or a file with no path here.
     */
    void autoDeleteLetGo(const Air::AutoDelete::End& end, const std::function<void(const QString&)>& letGo) const;
    /**
     * KHANDAQ (0.2.57): whether a file of a person that came after this one of theirs goes to its
     * path too (History::laterFileGoesTo): what is there may be that one.
     */
    bool laterFileGoesTo(const ToxFile& file) const;
    /**
     * KHANDAQ (task 19 B, 03.12.2026): where the new reactions to our messages and the unread
     * mentions of us in this chat are kept (docs/DESIGN-chatlist-badges.md): groupSelfKey gives
     * the key a group knows us by now, which a mention or the head of a reply names us by;
     * unseenAt whether a message of that time (ms) still counts as unread here, for an edit that
     * names us (Air::mentionAfterEdit). Null: nothing is kept.
     */
    void setBadgeBook(ChatBadgeBook* book, std::function<ToxPk()> groupSelfKey,
                      std::function<bool(qint64)> unseenAt);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md): the auto-delete of a chat with a person or of a
     * group (never Khandaq Community, which the window leaves without); null: none. The ends of
     * the messages kept from now on are kept with it.
     */
    void setAutoDelete(Air::AutoDelete::People* people);
    /**
     * KHANDAQ (17.12.2026, CNT-12, GRP-06): Clear history takes from the disk the files of the
     * conversation that go with it (Air::ChatFiles::goesWithChat), by mediaRoot, where the app keeps
     * its copies (Spaces::mediaRoot); letGo, for one right before it goes, as a group deleted has it.
     * Not told: its files stay.
     */
    void setFilesGo(const QString& mediaRoot, std::function<void(const QString&)> letGo);
    /**
     * KHANDAQ (task 31): a message of this chat as auto-delete names it: of a group under the key
     * "G:" and its id (People::groupChat), a text by its id followed by 28 zero bytes
     * (Air::AutoDelete::textAnchor); ours when author is our key here. arrivedMs: when it came.
     */
    Air::AutoDelete::Message autoDeleteOf(const ToxPk& author, int kind, qint64 timeMs, qint64 arrivedMs,
                                          const QByteArray& anchor) const;
    /** KHANDAQ (task 31): of a group, the message of that author named so on the wire, here. */
    bool autoDeleteFindInGroup(const ToxPk& author, int kind, const QByteArray& anchor,
                               Air::AutoDelete::Message& found) const;
    /** KHANDAQ (task 31): a message of this chat named so on the wire, here (People::Hooks::find). */
    bool autoDeleteFind(int kind, const QByteArray& anchor, Air::AutoDelete::Message& found) const;
    /** KHANDAQ (task 31): the messages of this chat here at or after a time (People::Hooks::since). */
    QVector<Air::AutoDelete::Message> autoDeleteSince(qint64 fromMs) const;
    /**
     * KHANDAQ (task 31, section 7): the entry at its end goes from this device as a delete for
     * everyone goes here; one of ours that waits leaves the queue and never goes.
     */
    /**
     * True when the entry was in the log of this run, at gone; false when only the history held it.
     * removed: the text that went, for its private conversation (kind 3). keptGone: whether the
     * history alone held it, not erased, and it went from there (autoDeleteKept).
     */
    bool autoDeleteEntry(const Air::AutoDelete::End& end, ChatLogIdx* gone = nullptr,
                         Message* removed = nullptr, bool* keptGone = nullptr);
    /**
     * KHANDAQ (task 31): the same from the history alone, for a chat this run did not load. True
     * when the history still kept the entry, not erased (the audit of MSG-34, 2i: the unread count
     * of its row loses it once).
     */
    static bool autoDeleteKept(History& history, const ChatId& chatId, const Air::AutoDelete::End& end);
    /** KHANDAQ (task 31): the message as auto-delete names it. */
    static Air::AutoDelete::Message autoDeleteMessage(const QString& chatKey, const ToxPk& self,
                                                      const ToxPk& author, int kind, qint64 timeMs,
                                                      const QByteArray& anchor);

    /**
     * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): sender's packet 02 69 came to
     * the group (Core::groupWrittenTimeReceived): the text of sender that came live with its id
     * (Air::WrittenTime::takes) is dated by when it was written from now on, never later than it
     * came, and stays where it came: its entry (Message::sentAt) and its row
     * (History::setGroupTextWritten). One whose text has not come waits for it
     * (Air::WrittenTime::Waiting, onMessageReceived); a relayed row of the history keeps its
     * record's time. Never in a chat with a person.
     */
    void takeWrittenTime(const ToxPk& sender, const Air::WrittenTime::Written& written,
                         qint64 nowMs);
    /** KHANDAQ (MSG-35): how many packets 02 69 wait for their texts here at nowMs. */
    int writtenTimesWaiting(qint64 nowMs);

signals:
    /** A message joined the queue, left it, or failed. */
    void queueChanged();
    /**
     * KHANDAQ (group notify parity, 2026-11-20): a text a member relayed from the history of the
     * group joined the conversation (onMessageSynced); one the history kept already does not. The
     * window counts it as unread as it counts a live one, with no sound and no notification
     * (Widget::createGroup).
     */
    void syncedMessageAdded(const ToxPk& sender, const Message& message);
    /**
     * KHANDAQ (inbox #61): an entry left the conversation, its time is that of the entry: its
     * author deleted it (applyEffect), or we took a message back before it went
     * (cancelQueuedMessage). The row of a person goes back to the newest entry left
     * (Widget::settleFriendActivity).
     */
    void entryGone(const QDateTime& time);

public slots:
    void onFileUpdated(const ToxPk& sender, const ToxFile& file);
    void onFileTransferRemotePausedUnpaused(const ToxPk& sender, const ToxFile& file, bool paused);
    void onFileTransferBrokenUnbroken(const ToxPk& sender, const ToxFile& file, bool broken);


private slots:
    void onMessageReceived(const ToxPk& sender, const Message& message);
    /**
     * KHANDAQ (0.2.63): a text a member relayed from the history of the group
     * (IMessageDispatcher::messageSynced): kept under its own time and marked relayed, unless the
     * history has the author's words from that while already.
     * KHANDAQ (K-01, 29.11.2026, inbox #72): kept under "Author not confirmed" unless authorProved;
     * one the history has already, relayed by its author, proves the entry (confirmRelayedAuthor).
     */
    void onMessageSynced(const ToxPk& sender, const Message& message, bool authorProved);
    /**
     * KHANDAQ (inbox #74): a text a member relayed under a key we had in the group before the one
     * we have now (IMessageDispatcher::ownTextSynced). Ours when the ledger of what we sent holds
     * this id of the group under that key, with the hash of these very bytes
     * (Air::classifyRelayedText): one entry on our side, "You", at the time the ledger has, sent,
     * never queued or sent again, neither unread nor alerting; nothing when the history keeps our
     * copy of it already. Nobody's otherwise: as onMessageSynced keeps a text whose author
     * nothing proves, under "Author not confirmed"; one under the key of a member hidden here is
     * kept and not shown (GRP-09).
     */
    void onOwnTextSynced(const ToxPk& author, const Message& message, const QByteArray& words,
                         uint32_t messageId);
    /**
     * KHANDAQ (inbox #74): toxcore took a text of ours (IMessageDispatcher::textWent): the ledger
     * keeps it, while the history is kept.
     */
    void onTextWent(const Air::OwnSentText& entry);
    void onMessageSent(DispatchedMessageId id, const Message& message);
    void onMessageComplete(DispatchedMessageId id);
    void onMessageBroken(DispatchedMessageId id, BrokenMessageReason reason);
    void onMessageWireIdAssigned(DispatchedMessageId id, const QByteArray& wireId);
    /**
     * KHANDAQ (30.11.2026): a member of the group got the text with that id
     * (IMessageDispatcher::messageConfirmed): one of ours shown counts them once
     * (SessionChatLog::confirmOwnText), and the entry store keeps who did under the text's key
     * while the conversation keeps its history, so it shows its two checks after a restart too.
     */
    void onMessageConfirmed(const ToxPk& member, const QByteArray& wireId);
    /**
     * KHANDAQ (0.2.63): the authors of entries kept without a name (Air::authorUnnamed) that the
     * group knows by now: their entries take the name, here and in the history.
     */
    void nameUnnamedAuthors();
    /**
     * KHANDAQ (inbox #76, 29.11.2026): the entries shown take the name toxcore lists their author
     * with now, at each change of the members: one renamed or back keeps no older name on any
     * entry of theirs. An author it does not list keeps the names shown.
     */
    void showCurrentAuthorNames();
    /**
     * KHANDAQ (GRP-09, 10.12.2026): the members hidden in the profile now (hidesEntry,
     * shownMarks); a change shows or hides their entries at once (shownChanged).
     */
    void readHiddenMembers(const QStringList& keys);

private:
    /** KHANDAQ (GRP-09): an author of a group this profile hides; never in a chat of a person. */
    bool hidesAuthor(const ToxPk& author) const;
    /**
     * KHANDAQ (LARGE-FILES section 5, 13.12.2026): a file of ours in a group stays ours to send in
     * its row until it ends (History::setGroupFileState, PAUSED); nothing for a person.
     */
    void markOursWaiting(const ToxFile& file);
    /** KHANDAQ (27.12.2026): onFileUpdated, of a file dated already (ToxFile::enteredTime). */
    void takeFileUpdate(const ToxPk& sender, const ToxFile& file);
    void ensureIdxInSessionChatLog(ChatLogIdx idx) const;
    void loadHistoryIntoSessionChatLog(ChatLogIdx start) const;
    void dispatchUnsentMessages(IMessageDispatcher& messageDispatcher);
    void handleDispatchedMessage(DispatchedMessageId dispatchId, RowId historyId);
    void completeMessage(DispatchedMessageId id);
    void breakMessage(DispatchedMessageId id, BrokenMessageReason reason);
    bool canUseHistory() const;
    /** KHANDAQ (task 31): keeps the end of a text of ours, if it has one. */
    void keepOwnEnd(const Message& message);
    ChatLogIdx getInitialChatLogIdx() const;
    /** The key of this conversation, under which its entries keep their marks. */
    QString chatKey() const;
    /** Keeps the id a group gave a message of ours or of a member, when the history keeps it. */
    void keepWireId(const ToxPk& author, const Message& message);
    /**
     * KHANDAQ (beta feedback 2026-11-22): erases in the history the message of this group that a
     * deletion by author points at, which the conversation has not loaded (applyEffect).
     */
    void eraseUnloaded(const ToxPk& author, const Air::MessageEffect& effect);
    /** KHANDAQ (task 19 B, 03.12.2026): a message of the history that the log has not loaded. */
    struct UnloadedEntry
    {
        /** Its author as the history keeps them: our own key for ours. */
        ToxPk author;
        /** Its time, in ms since 1970; -1 when the history keeps no such message. */
        qint64 timeMs = -1;
        /** The words of a text, the name of a file. */
        QString words;
        /** Whether it is ours. */
        bool ours = false;
    };
    /**
     * KHANDAQ (task 19 B, 03.12.2026): applies a reaction of sender to a message the conversation
     * has not loaded to the marks the entry store keeps for it (findUnloaded), as the log applies
     * one to an entry it holds; applyEffect keeps them.
     */
    SessionChatLog::EffectResult reactUnloaded(const ToxPk& sender,
                                               const Air::MessageEffect& effect,
                                               const ToxPk& selfKey) const;
    /**
     * KHANDAQ (task 19 B, 03.12.2026): the message a reaction points at in the history: between
     * two people a text by its msgV3 id, anywhere a file by its id, ours or theirs; in a group a
     * text by the id the entry store keeps for it, or one of ours by the ledger of what we sent.
     */
    UnloadedEntry findUnloaded(const ToxPk& sender, const Air::MessageEffect& effect,
                               const ToxPk& selfKey) const;
    /** KHANDAQ (task 19 B, 03.12.2026): our keys a mention or a reply names us by in this group. */
    QStringList ourBadgeKeys() const;
    /**
     * KHANDAQ (task 19 B, 03.12.2026): a text of a member that joined the conversation, live or
     * relayed: an unread mention of us when it names our key (Air::mentionsUs).
     */
    void noteMention(const ToxPk& author, const Message& message);
    /** KHANDAQ (task 19 B, 03.12.2026): what an applied effect does to the marks of the chat. */
    void noteEffect(const ToxPk& sender, const Air::MessageEffect& effect,
                    const SessionChatLog::EffectResult& result, const ToxPk& selfKey);
    /**
     * KHANDAQ (01.12.2026): whether the history keeps a text of author with the id the group gave
     * it (wireId), kept since sinceMs, that a copy relayed from the history of the group must not
     * add to: one that came live or its author proved, or one its author edited. A text kept
     * under "Author not confirmed" and never edited is none: K-01 keeps the words relayed under
     * one id apart until the author proves some.
     */
    bool holdsGroupText(const ToxPk& author, const QByteArray& wireId, qint64 sinceMs) const;
    /**
     * KHANDAQ (wave 1, 30.11.2026): the history forgets a message or a file the session log
     * deleted (result): the history erases it, a reply to it says it was deleted after a restart
     * too, and the entry store drops its marks and its id.
     */
    void keepDeletion(const SessionChatLog::EffectResult& result, bool isFile);
    /**
     * KHANDAQ (parity GRP-06): how long ago a text or a file of a group may be that a member could
     * relay after its history is cleared: those taken then (Air::syncedTextKnownMs), and some room.
     */
    static constexpr qint64 clearedKeepMs = Air::syncedTextKnownMs + 5 * 60 * 1000;
    /** KHANDAQ (parity GRP-06): each of them is kept deleted (History::addDeletion). */
    void keepCleared(const QVector<History::KeptAnchor>& anchors);
    /** KHANDAQ (0.2.57): the msgV3 id the history keeps for a message: one between two people. */
    QByteArray msgV3IdOf(const Message& message) const;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the first-hand mark (History::FirstHandMark) of a text or
     * a file of this group that came live from author's peer, under the id the group gave it
     * (messageId); one that is not valid between two people, or for no author or no id.
     */
    History::FirstHandMark liveMark(const ToxPk& author, const QByteArray& messageId) const;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): that of a text or a file of ours in this group, under the
     * key the group knows us by now (IMessageDispatcher::groupSelfKey); one that is not valid
     * between two people, or for no key or no id.
     */
    History::FirstHandMark ownMark(const QByteArray& messageId) const;
    /**
     * KHANDAQ (inbox #74): whether the history keeps our copy of a text of ours, by the id the
     * group gave it (Message::wireId) among our texts with its words. One whose id the entry
     * store no longer keeps (LocalStore::wireLimit) is taken for it when it was written within
     * Air::syncedTextKnownMs of message's time.
     */
    bool keepsOwnCopy(const ToxPk& self, const Message& message) const;
    /**
     * KHANDAQ (28.11.2026): the entry store keeps the reply a file was sent as, by its id and
     * whose file it is (Air::fileReplyKey): author is who sent it, an empty key for ours.
     */
    void keepFileReply(const QByteArray& fileId, const ToxPk& author, const QString& head);
    /** The key Air::fileReplyKey makes for the file of author, an empty key for ours. */
    static QString authorKeyOf(const ToxPk& author);
    /** The time of our message a read receipt names, among those the log holds; -1 for none. */
    qint64 loggedItemTime(const ToxPk& selfPk, const Air::SeenAnchor& anchor) const;
    /**
     * KHANDAQ (inbox #76, 29.11.2026): the name author has in the group now, as its members show
     * them: the one toxcore lists them with, else the one they had when the group listed them
     * last (Air::EntryMarksStore::knownMemberName, GroupChatForm::refreshMembers). Empty for
     * ourselves, in a conversation between two people, and for a member nothing here knows.
     */
    QString currentAuthorName(const ToxPk& author) const;
    /**
     * KHANDAQ (0.2.63): the name of the author of a text relayed from the history of the group: the
     * one they have now (currentAuthorName), else as the history last kept them; none when nothing
     * knows them.
     */
    QString relayedAuthorName(const ToxPk& author) const;
    /**
     * KHANDAQ (0.2.63): the name an entry loaded from the history is shown under: the author's
     * name now (currentAuthorName, inbox #76), else the one it was kept with; an author kept
     * without one is remembered for nameUnnamedAuthors.
     * @param namesNow The names their authors have now, asked once for the entries loaded together
     */
    QString loadedAuthorName(const ToxPk& author, const QString& keptName,
                             QHash<ToxPk, QString>& namesNow) const;

    struct QueueEntry
    {
        QueuedMessage message;
        /** False for a failed message: the dispatcher no longer holds it. */
        bool dispatched = false;
        DispatchedMessageId dispatchId{0};
        /** The same message in the history, or -1. */
        RowId historyId{-1};
        /** Whether the message has an index in this log yet, and which. */
        bool hasIdx = false;
        size_t idx = 0;
        /** KHANDAQ (parity MSG-03): kept from an earlier run, when it may have left. */
        bool restored = false;
    };
    /** KHANDAQ (parity MSG-03): the entry of the queue at idx, not failed; null for none. */
    const QueueEntry* queueEntryAt(ChatLogIdx idx) const;
    /** KHANDAQ (parity MSG-03): the id the dispatcher sent our text at idx with, while it waits. */
    bool waitingDispatchId(ChatLogIdx idx, DispatchedMessageId* id) const;

    void dispatchQueue(IMessageDispatcher& messageDispatcher);
    void queueSentMessage(DispatchedMessageId id, const Message& message);
    int queueIndexOf(DispatchedMessageId id) const;
    void noteLoadedQueueRow(RowId historyId, ChatLogIdx idx) const;
    /**
     * KHANDAQ (29.11.2026, owner item 2): whether the conversation would show the message of this
     * history row it does not hold yet, as isShown does once it does: not one taken back here, nor
     * one the delivery gave up on.
     */
    bool rowShown(RowId historyId) const;
    /** KHANDAQ (02.12.2026, inbox #115): privateEntry, of an entry held or not. */
    Air::PrivateEntry privateEntryOf(const ChatLogItem& item) const;

    Chat& chat;
    History* history;
    const Settings& settings;
    const ICoreIdHandler& coreIdHandler;
    /** KHANDAQ (inbox #76): names a member known from before as the members do. */
    FriendList& friendList;
    mutable SessionChatLog sessionChatLog;

    // If a message completes before it's inserted into history it will end up
    // in this set
    QSet<DispatchedMessageId> completedMessages;
    // If a message breaks before it's inserted into history it will end up
    // in this set
    QMap<DispatchedMessageId, BrokenMessageReason> brokenMessages;

    // If a message is inserted into history before it gets a completion
    // callback it will end up in this map
    QMap<DispatchedMessageId, RowId> dispatchedMessageRowIdMap;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the texts of a group a start sent again that wait, by the
     * row each has (dispatchUnsentMessages): the id the group gives one when it goes marks that
     * row first-hand (onMessageWireIdAssigned). Only on this thread.
     */
    QMap<DispatchedMessageId, RowId> redispatchedRows;

    IMessageDispatcher& dispatcher;
    // The outgoing queue of a friend chat; null for a group, or without a database. A chat with a
    // queue keeps its history rows in step through it, instead of the maps above.
    Outbox* outbox = nullptr;
    // Indexes of queued messages are only known once the history row is loaded, hence mutable.
    mutable QVector<QueueEntry> queue;
    // Queued messages whose history rows are not loaded yet, by row: the dispatch id to show them with
    QMap<RowId, DispatchedMessageId> queuedHistoryRows;
    QSet<int64_t> cancelledHistoryRows;
    mutable QSet<size_t> cancelledIdx;
    /**
     * KHANDAQ (29.11.2026, owner item 2): the newest time among the entries the conversation does
     * not hold (entriesDated), read once, as they only grow fewer; -1 until it is.
     */
    mutable qint64 unheldNewestMs = -1;
    /**
     * KHANDAQ (parity GRP-06): the index of the first entry since the history was cleared, 0
     * before: the one the first row of the chat has from then on. All are held: none is loaded.
     */
    ChatLogIdx historyBase{0};
    /** KHANDAQ (parity GRP-06): systemMessageCount, read once; -1 until it is. */
    mutable int systemCount = -1;
    Air::EntryMarksStore* entryStore = nullptr;
    /** KHANDAQ (task 19 B, 03.12.2026): setBadgeBook. */
    ChatBadgeBook* badgeBook = nullptr;
    Air::AutoDelete::People* autoDelete = nullptr;
    /** KHANDAQ (17.12.2026): setFilesGo. */
    QString filesMediaRoot;
    std::function<void(const QString&)> fileLetGo;
    std::function<ToxPk()> badgeSelfKey;
    std::function<bool(qint64)> badgeUnseenAt;
    /** A conversation between two people, not a group. */
    bool friendChat = false;
    /** KHANDAQ (GRP-09): readHiddenMembers, by key and as the reactions keep their actors. */
    QSet<ToxPk> hiddenAuthors;
    QSet<QString> hiddenActors;
    /**
     * KHANDAQ (0.2.63): authors of entries here kept without a name, which the group may come to
     * know (nameUnnamedAuthors). Filled by the loading of the history too, hence mutable.
     */
    mutable QSet<ToxPk> unnamedAuthors;
    /**
     * KHANDAQ (0.2.57): files of the person accepted in this run, whose row says so already, with
     * the path and the stamp it has.
     */
    QHash<QByteArray, QPair<QString, ToxFile::Stamp>> underwayFiles;
    /** KHANDAQ (28.11.2026): the replies of files whose entries were not shown yet. */
    Air::FileReplyWaits fileReplyWaits;
    /** KHANDAQ (MSG-35): the packets 02 69 that came before their texts (takeWrittenTime). */
    Air::WrittenTime::Waiting writtenWaiting;
    /**
     * KHANDAQ (MSG-35): the texts of the members that came live in this run, the newest last, by
     * author and id (liveTextKey): only they take a packet 02 69 after they came; a relayed row of
     * the history keeps its record's time. The newest liveTextsKept only: a packet follows its text.
     */
    std::deque<QByteArray> liveTexts;
    static constexpr size_t liveTextsKept = 256;
};
