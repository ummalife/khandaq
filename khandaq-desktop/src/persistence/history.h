/*
    Copyright © 2015-2019 by The qTox Project Contributors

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

#include <QDateTime>
#include <QHash>
#include <QPointer>
#include <QSet>
#include <QVector>

#include <cassert>
#include <cstdint>
#include <memory>
#include <tox/toxencryptsave.h>

#include "src/core/extension.h"
#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/model/air/airattachments.h"
#include "src/model/air/airchatbadges.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airownsent.h"
#include "src/model/air/airreplytarget.h"
#include "src/model/brokenmessagereason.h"
#include "src/model/systemmessage.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/autodeletebook.h"
#include "src/persistence/outbox.h"
#include "src/widget/searchtypes.h"

class Profile;
class HistoryKeeper;
class Settings;
class ChatId;
class IMessageBoxManager;

enum class HistMessageContentType
{
    message,
    file,
    system,
};

class HistMessageContent
{
public:
    HistMessageContent(QString message)
        : data(std::make_shared<QString>(std::move(message)))
        , type(HistMessageContentType::message)
    {}

    HistMessageContent(ToxFile file)
        : data(std::make_shared<ToxFile>(std::move(file)))
        , type(HistMessageContentType::file)
    {}

    HistMessageContent(SystemMessage systemMessage)
        : data(std::make_shared<SystemMessage>(std::move(systemMessage)))
        , type(HistMessageContentType::system)
    {}

    HistMessageContentType getType() const
    {
        return type;
    }

    QString& asMessage()
    {
        assert(type == HistMessageContentType::message);
        return *static_cast<QString*>(data.get());
    }

    ToxFile& asFile()
    {
        assert(type == HistMessageContentType::file);
        return *static_cast<ToxFile*>(data.get());
    }

    SystemMessage& asSystemMessage()
    {
        assert(type == HistMessageContentType::system);
        return *static_cast<SystemMessage*>(data.get());
    }

    const QString& asMessage() const
    {
        assert(type == HistMessageContentType::message);
        return *static_cast<QString*>(data.get());
    }

    const ToxFile& asFile() const
    {
        assert(type == HistMessageContentType::file);
        return *static_cast<ToxFile*>(data.get());
    }

    const SystemMessage& asSystemMessage() const
    {
        assert(type == HistMessageContentType::system);
        return *static_cast<SystemMessage*>(data.get());
    }

private:
    // Not really shared but shared_ptr has support for shared_ptr<void>
    std::shared_ptr<void> data;
    HistMessageContentType type;
};

struct FileDbInsertionData
{
    FileDbInsertionData();

    RowId historyId;
    QByteArray fileId;
    QString fileName;
    QString filePath;
    int64_t size;
    int direction;
    /** KHANDAQ (0.2.57): of a file of ours, what it was when it went (ToxFile::Stamp). */
    ToxFile::Stamp stamp;
    /** KHANDAQ (05.12.2026, K-01): ToxFile::authorUnconfirmed (History::unconfirmedFileRecord). */
    bool authorUnconfirmed = false;
    /**
     * KHANDAQ (GRP-24, schema 22): of a file of a member of a group, when it says it was sent, in
     * ms (ToxFile::sentTime): file_transfers.sent_at; 0 for none.
     */
    qint64 sentAtMs = 0;
};
Q_DECLARE_METATYPE(FileDbInsertionData)

enum class MessageState
{
    complete,
    pending,
    broken
};

class History : public QObject, public std::enable_shared_from_this<History>
{
    Q_OBJECT
public:
    struct HistMessage
    {
        HistMessage(RowId id_, MessageState state_, ExtensionSet extensionSet_, QDateTime timestamp_, std::unique_ptr<ChatId> chat_, QString dispName_,
                    ToxPk sender_, QString message)
            : chat{std::move(chat_)}
            , sender{sender_}
            , dispName{dispName_}
            , timestamp{timestamp_}
            , id{id_}
            , state{state_}
            , extensionSet(extensionSet_)
            , content(std::move(message))
        {}

        HistMessage(RowId id_, MessageState state_, QDateTime timestamp_, std::unique_ptr<ChatId> chat_, QString dispName_,
                    ToxPk sender_, ToxFile file)
            : chat{std::move(chat_)}
            , sender{sender_}
            , dispName{dispName_}
            , timestamp{timestamp_}
            , id{id_}
            , state{state_}
            , content(std::move(file))
        {}

        HistMessage(RowId id_, QDateTime timestamp_, std::unique_ptr<ChatId> chat_, SystemMessage systemMessage)
            : chat{std::move(chat_)}
            , timestamp{timestamp_}
            , id{id_}
            , state(MessageState::complete)
            , content(std::move(systemMessage))
        {}

        HistMessage(const History::HistMessage& other)
            : chat{other.chat->clone()}
            , sender{other.sender}
            , dispName{other.dispName}
            , timestamp{other.timestamp}
            , id{other.id}
            , state{other.state}
            , extensionSet{other.extensionSet}
            , content{other.content}
            , msgV3Id{other.msgV3Id}
            , sentAt{other.sentAt}
        {}

        HistMessage& operator=(const HistMessage& other)
        {
            chat = other.chat->clone();
            sender = other.sender;
            dispName = other.dispName;
            timestamp = other.timestamp;
            id = other.id;
            state = other.state;
            extensionSet = other.extensionSet;
            content = other.content;
            msgV3Id = other.msgV3Id;
            sentAt = other.sentAt;
            return *this;
        }

        std::unique_ptr<ChatId> chat;
        ToxPk sender;
        QString dispName;
        QDateTime timestamp;
        RowId id;
        MessageState state;
        ExtensionSet extensionSet;
        HistMessageContent content;
        /** KHANDAQ (0.2.57): the msgV3 id of a text between two people; empty for any other. */
        QByteArray msgV3Id;
        /** KHANDAQ (inbox #198): when a text of a person says it was sent; invalid for any other. */
        QDateTime sentAt;
    };

    struct DateIdx
    {
        QDate date;
        size_t numMessagesIn;
    };

    /**
     * KHANDAQ (29.11.2026, owner item 2): a text or a file of a chat as the quote of a reply names
     * it (getEntriesForChatDated): its author, its time and its words or file.
     */
    struct DatedEntry
    {
        RowId id{0};
        QDateTime timestamp;
        ToxPk sender;
        QString dispName;
        /** A file, by fileName, filePath and direction; else a text, by text. */
        bool file = false;
        QString text;
        QString fileName;
        QString filePath;
        ToxFile::FileDirection direction = ToxFile::RECEIVING;
        /** KHANDAQ (02.12.2026, inbox #115): the id of a file; it may name its album. */
        QByteArray fileId;
        /** The msgV3 id of a text, or what a text of a group keeps there (HistMessage). */
        QByteArray msgV3Id;
        /** KHANDAQ (05.12.2026, K-01): of a file, ToxFile::authorUnconfirmed. */
        bool fileAuthorUnconfirmed = false;
        /** KHANDAQ (GRP-24): of a file of a member, when it says it was sent; invalid for none. */
        QDateTime fileSentAt;
    };

    /**
     * KHANDAQ (inbox #137, 04.12.2026): how a text or a file of a group came, kept with its row
     * from schema 18 on (docs/DESIGN-history-new-members.md rule 37): live from its author's peer,
     * or ours once toxcore took it. Only such rows are served to a member who asks (rule 10, audit
     * F-6). A row a member relayed (history sync), a private message, a row of a chat with a
     * person and every row kept before keep no mark.
     */
    struct FirstHandMark
    {
        // Not a default member initializer: one of a nested class is not there yet for the
        // default argument of addNewMessage, in the definition of History.
        FirstHandMark()
            : own(false)
        {}

        /** Ours; else it came live from its author's peer. */
        bool own;
        /** The author's key in the group; for ours, the key we had there when it went. */
        ToxPk author;
        /** The id the group gave a text, 4 bytes (Air::groupWireId), or a file's msgId, 32. */
        QByteArray messageId;

        /** An author, and an id of a text or of a file that is not all zeros. */
        bool isValid() const;
        /** Whether it is the mark of a text (an id of 4 bytes); of a file otherwise. */
        bool isText() const;
    };

    /**
     * KHANDAQ (inbox #137, 04.12.2026): a row of a group kept first-hand, as firstHandRows reads
     * it for a serve.
     */
    struct FirstHandRow
    {
        RowId id{0};
        /** The time on the row, in milliseconds since 1970. */
        qint64 timeMs = 0;
        /** The author's key in the group, as the mark keeps it (FirstHandMark::author). */
        ToxPk author;
        /** The name the row was kept with: for ours, the name we had then. */
        QString authorName;
        /** Ours; else it came live from its author's peer. */
        bool own = false;
        /** A file; a text otherwise. */
        bool file = false;
        /** The id the group gave a text (4 bytes) or the msgId of a file (32). */
        QByteArray messageId;
        /** Of a text: its words as kept, an action with its prefix (ChatForm::ACTION_PREFIX). */
        QString text;
        /** Of a file: its name, where it is on this device and its size in bytes. */
        QString fileName;
        QString filePath;
        qint64 fileSize = 0;
        /**
         * KHANDAQ (15.12.2026): of a file, what it was when it came whole or went (its end,
         * setFileFinished); unknown (-1) for one kept before that.
         */
        ToxFile::Stamp fileStamp;
        /**
         * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 6): the moment the row
         * is served with, the one it is dated by here: a member's text that said when it was
         * written (02 69, text_messages.sent_at) by that time, never later than timeMs; timeMs
         * otherwise. timeMs stays the time on the row, which names its entry.
         */
        qint64 shownMs = 0;
    };

public:
    History(std::shared_ptr<RawDatabase> db, Settings& settings, IMessageBoxManager& messageBoxManager);
    ~History();

    bool isValid();
    void sync();

    bool historyExists(const ChatId& chatId);

    void eraseHistory();
    void removeChatHistory(const ChatId& chatId);
    /**
     * KHANDAQ (parity GRP-06): erases the messages, the files and the system messages of one chat,
     * which goes on: what its members deleted stays known (addDeletion), so that no copy of it
     * comes back. The place they had in the database is written over (secure_delete). A file under
     * way goes on and ends with no row here; the files on the disk stay.
     * @return False when the database refused: then all of it is there still
     */
    bool clearChatMessages(const ChatId& chatId);
    /** KHANDAQ (parity GRP-06): a text or a file as a copy of it would come (anchorsSince). */
    struct KeptAnchor
    {
        ToxPk author;
        QDateTime time;
        /** Of a file, its id; empty for a text. */
        QByteArray fileId;
        /** Of a text, what msgv3_id keeps: the mark of an author nothing proved, in a group. */
        QByteArray stamp;
    };
    /** KHANDAQ (parity GRP-06): those of the chat dated from sinceMs on, ours and the others'. */
    QVector<KeptAnchor> anchorsSince(const ChatId& chatId, qint64 sinceMs);
    /** KHANDAQ (parity GRP-06): the system messages of the chat that eraseSystemMessages left. */
    int countSystemMessages(const ChatId& chatId);
    /**
     * KHANDAQ (parity GRP-06): the system messages of the chat go: what they say is erased now,
     * and their rows, which the conversation counts its entries by, at the next start.
     */
    void eraseSystemMessages(const ChatId& chatId);
    /**
     * msgV3Id: KHANDAQ (0.2.57) the id of a text between two people (Message::wireId), or empty.
     * firstHand: KHANDAQ (inbox #137, 04.12.2026) the mark of a text of a group that came live or
     * that went (FirstHandMark), kept with the row in the transaction that puts it in; none for
     * one that is not valid.
     */
    /**
     * KHANDAQ (inbox #198): sentAt, when a text of a person says it was sent (Message::sentAt);
     * invalid for every other text.
     */
    void addNewMessage(const ChatId& chatId, const QString& message, const ToxPk& sender,
                       const QDateTime& time, bool isDelivered, ExtensionSet extensions,
                       QString dispName, const std::function<void(RowId)>& insertIdCallback = {},
                       const QByteArray& msgV3Id = QByteArray(),
                       const FirstHandMark& firstHand = FirstHandMark(),
                       const QDateTime& sentAt = QDateTime());
    void addNewOutgoingMessage(const ChatId& chatId, const QString& message, const ToxPk& sender,
                               const QDateTime& time, ExtensionSet extensions, const QString& dispName,
                               qint64 outboxId, const QByteArray& msgV3Id = QByteArray());
    Outbox* getOutbox();
    /** KHANDAQ (task 31): the timers and the ends of auto-delete; null without a history. */
    AutoDeleteBook* getAutoDeleteBook();
    SavedNotes* getSavedNotes();

    /**
     * direction: whether we send the file or receive it. The sender alone does not tell: in a
     * group it is a member, never the chat.
     */
    void addNewFileMessage(const ChatId& chatId, const QByteArray& fileId,
                           const QString& fileName, const QString& filePath, int64_t size,
                           const ToxPk& sender, const QDateTime& time, QString const& dispName,
                           ToxFile::FileDirection direction,
                           const ToxFile::Stamp& stamp = ToxFile::Stamp(),
                           bool authorUnconfirmed = false, const QDateTime& sentAt = QDateTime());
    /**
     * KHANDAQ (05.12.2026, K-01): what the row of a file of a group that another member relayed
     * keeps in its file_hash, from its insert (addNewFileMessage with authorUnconfirmed) and
     * through its end (setFileFinished): "K01U", as the msgv3_id of a relayed text keeps
     * (Air::unconfirmedAuthorStamp). Such a file came whole in memory, so no hash of it is lost;
     * a row read back with it gives ToxFile::authorUnconfirmed.
     */
    static QByteArray unconfirmedFileRecord();
    /**
     * KHANDAQ (0.2.57): what a row keeps of a stamp (ToxFile::Stamp) where an ended file keeps its
     * hash, which nothing reads back: a file of ours that stopped keeps what it was when it went,
     * for Send again after a restart. KHANDAQ (15.12.2026): placeChosen, of a file the person put
     * where they chose, under a mark of its own.
     */
    static QByteArray stampRecord(const ToxFile::Stamp& stamp, bool placeChosen = false);
    /**
     * KHANDAQ (PRF-02): the queries a restore of a backup writes a row of a chat with into a new
     * database (src/persistence/profilebackuprestore.cpp), as the rows of addNewMessage,
     * addNewFileMessage and addNewSystemMessage are written, to be run together in one transaction.
     * A text never waits to be sent again: one that had not reached them is failed (failed), the
     * mark of Send again, and every other is delivered. No first-hand mark: a restored row of a
     * group is never served to its new members.
     */
    static QVector<RawDatabase::Query> restoredTextQueries(const ChatId& chatId, const QString& message,
                                                           const ToxPk& sender, const QDateTime& time,
                                                           const QString& dispName,
                                                           const QByteArray& msgV3Id, bool failed,
                                                           const QDateTime& sentAt = QDateTime());
    /**
     * A file in its end state: state FINISHED with its path and hash, or CANCELED (not here).
     * sentAt: KHANDAQ (GRP-24), of a file of a member of a group, when it said it was sent (the
     * line's sentAt, docs/PROFILE-BACKUP.md 4.7); invalid for none.
     */
    static QVector<RawDatabase::Query>
    restoredFileQueries(const ChatId& chatId, const QByteArray& fileId, const QString& fileName,
                        const QString& filePath, qint64 size, const ToxPk& sender, const QDateTime& time,
                        const QString& dispName, ToxFile::FileDirection direction,
                        ToxFile::FileStatus state, const QByteArray& fileHash,
                        const QDateTime& sentAt = QDateTime());
    static QVector<RawDatabase::Query> restoredSystemQueries(const ChatId& chatId,
                                                             const SystemMessage& systemMessage);

    void addNewSystemMessage(const ChatId& chatId, const SystemMessage& systemMessage);

    void setFileFinished(const QByteArray& fileId, bool success, const QString& filePath, const QByteArray& fileHash);
    /**
     * KHANDAQ (0.2.57): a file offered again with the id of its row goes on in that row, the
     * newest of the chat in that direction: its end writes that row, as for a new one.
     */
    void reopenFileMessage(const ChatId& chatId, const QByteArray& fileId,
                           ToxFile::FileDirection direction);
    /**
     * KHANDAQ (0.2.57): the row of an incoming file that was accepted says interrupted (BROKEN),
     * with the path it goes to and what tells that file (stamp, kept where an ended file keeps its
     * hash), until its end writes it again: after a restart, what came of it is known, and an offer
     * of it goes on from there. KHANDAQ (15.12.2026): with whether the person chose that place
     * (placeChosen, ToxFile::placeChosen), read back with the row.
     */
    void setFileUnderway(const ChatId& chatId, const QByteArray& fileId, const QString& filePath,
                         const ToxFile::Stamp& stamp = ToxFile::Stamp(), bool placeChosen = false);
    /**
     * KHANDAQ (MED-20, docs/LARGE-FILES.md section 11.2): the row of a file of a member says how
     * far it got until its end writes it again (setFileFinished). BROKEN while it comes: read after
     * a start, it was under way when the app was closed (ToxFile::stoppedAtClose). KHANDAQ (MED-17,
     * 11.12.2026): INITIALIZING from its entry on, while it waits for a tap: read after a start, it
     * still waits for one; a row starts as CANCELED (generateNewFileTransferQueries), which said
     * "You stopped the download" of a file nobody stopped. Its path and its hash stay as they
     * are: nothing of it is kept across a start, and the hash keeps the mark of an author nothing
     * proved. KHANDAQ (LARGE-FILES section 5, 13.12.2026): with direction SENDING, a file of ours
     * the same way: PAUSED from its entry on, until it went whole, was cancelled or failed: read
     * after a start, it is ours to send still (waitingSentFiles), where a row of ours that started
     * as CANCELED said "Not sent" of a file that had promised to go on its own.
     */
    void setGroupFileState(const ChatId& chatId, const QByteArray& fileId,
                           ToxFile::FileStatus state,
                           ToxFile::FileDirection direction = ToxFile::RECEIVING);
    /**
     * KHANDAQ (0.2.57): whether a file of a person that came after the newest one of chatId with
     * fileId, in any chat, goes to filePath too.
     */
    bool laterFileGoesTo(const ChatId& chatId, const QByteArray& fileId, const QString& filePath);
    /** KHANDAQ (0.2.60): a file we sent a chat, as the history keeps it (sentFile). */
    struct SentFile
    {
        QString fileName;
        /** Empty when the chat keeps no such file, or its sender deleted it (eraseFileEntry). */
        QString filePath;
        qint64 size = -1;
        /** When it went, in ms since the epoch. */
        qint64 sentMs = -1;
        /** Its id (waitingSentFiles; sentFile knows it already). */
        QByteArray fileId;
    };
    /**
     * KHANDAQ (0.2.60): the newest file we sent chatId with fileId: what answers a member of a
     * group that asks for chunks of it again once the app no longer holds it (a restart).
     */
    SentFile sentFile(const ChatId& chatId, const QByteArray& fileId);
    /**
     * KHANDAQ (task 31, the audit of MSG-34, 2h): whether a file of the history other than the one
     * of chatId with fileId, of any chat, still goes to filePath (not erased): a copy the app made
     * to send (Air::MediaClean::isAppCopy) is shared by the chats a forward went to, and goes with
     * the last of them.
     */
    bool keepsFileElsewhere(const QString& filePath, const ChatId& chatId, const QByteArray& fileId);
    /** KHANDAQ (16.12.2026, docs/GROUP-SETTINGS.md section 8, rule 5): a file of a chat (chatFiles). */
    struct ChatFile
    {
        QByteArray fileId;
        ToxFile::FileDirection direction = ToxFile::RECEIVING;
        /** Where it is on this device; empty while it has no place yet. */
        QString filePath;
        /** What it was when it came whole or went (ToxFile::Stamp); -1 for what its row does not keep. */
        ToxFile::Stamp stamp;
        /** The person chose where it goes (ToxFile::placeChosen): it is theirs. */
        bool placeChosen = false;
    };
    /**
     * KHANDAQ (16.12.2026, docs/GROUP-SETTINGS.md section 8, rule 5): every file of chatId, erased for
     * its sender or not: what stops and what goes from the disk with the chat (Air::ChatFiles).
     */
    QVector<ChatFile> chatFiles(const ChatId& chatId);
    /**
     * KHANDAQ (LARGE-FILES section 5, 13.12.2026): the files we sent chatId, a group, that a run
     * before this one did not send whole and nobody cancelled (setGroupFileState, PAUSED), oldest
     * first: they go again, as on the phones (Widget::resumeWaitingGroupFiles).
     */
    QVector<SentFile> waitingSentFiles(const ChatId& chatId);
    size_t getNumMessagesForChat(const ChatId& chatId);
    size_t getNumMessagesForChatBeforeDate(const ChatId& chatId, const QDateTime& date);
    QList<HistMessage> getMessagesForChat(const ChatId& chatId, size_t firstIdx, size_t lastIdx);
    QList<HistMessage> getUndeliveredMessagesForChat(const ChatId& chatId);
    QDateTime getDateWhereFindPhrase(const ChatId& chatId, const QDateTime& from, QString phrase,
                                     const ParameterSearch& parameter);
    QList<DateIdx> getNumMessagesForChatBeforeDateBoundaries(const ChatId& chatId,
                                                               const QDate& from, size_t maxNum);
    /**
     * KHANDAQ (29.11.2026, owner item 2): the texts and files among the first count messages of
     * the chat (getMessagesForChat) dated from from to to, both included, in their order: one
     * query by the time, which gives no row of another time.
     */
    QList<DatedEntry> getEntriesForChatDated(const ChatId& chatId, const QDateTime& from,
                                             const QDateTime& to, size_t count);
    /**
     * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): the texts and files among the first
     * count messages of the chat (getMessagesForChat), whatever their time, in their order; any
     * thread may ask (RawDatabase::execNow), as the search of a conversation does off the main one.
     */
    QList<DatedEntry> getEntriesAmongFirst(const ChatId& chatId, size_t count);
    /**
     * KHANDAQ (parity MSG-14): the files of the chat before place, count at most, the newest first
     * (Air::standsBefore); one its sender deleted, or the person did, is none. KHANDAQ (MED-29):
     * failed, when given, is set when the database could not be read.
     */
    QVector<Air::Attachment> getAttachments(const ChatId& chatId, const Air::AttachmentPlace& place,
                                            int count, bool byTime, bool* failed = nullptr);
    /** KHANDAQ (29.11.2026, owner item 2): where the row stands among the messages of the chat. */
    size_t getIndexInChat(const ChatId& chatId, RowId id);
    /**
     * KHANDAQ (29.11.2026, owner item 2): the newest time among the first count messages of the
     * chat, in ms since 1970; 0 for none.
     */
    qint64 getNewestTimeAmongFirst(const ChatId& chatId, size_t count);

    void markAsDelivered(RowId messageId);
    void markAsBroken(RowId messageId, BrokenMessageReason reason);

    /**
     * Gives a message new words, for an edit by its author (stage 3, item 10). The message is the
     * last one in the conversation with that author, time and present words; there is no column
     * for the ids the network gives messages. Empty words erase the message, for one its author
     * deleted: the conversation leaves an empty message out.
     */
    void setMessageText(const ChatId& chatId, const ToxPk& author, const QDateTime& time,
                        const QString& current, const QString& text);
    /**
     * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the text of a group that came
     * live from author with the id the group gave it (its first-hand mark, 4 bytes) says from now
     * on when it was written (text_messages.sent_at, in ms), its packet 02 69 said; one that says a
     * time already keeps it. The row keeps its time, and its place by it.
     */
    void setGroupTextWritten(const ChatId& chatId, const ToxPk& author, const QByteArray& messageId,
                             qint64 writtenMs);
    /**
     * KHANDAQ (01.12.2026): whether the chat keeps an entry of the file with this Tox file id that
     * author sent here, whatever became of it: finished, stopped, cancelled or waiting for Accept.
     */
    bool hasReceivedFile(const ChatId& chatId, const ToxPk& author, const QByteArray& fileId);
    /**
     * KHANDAQ (inbox #106, task 14): who sent the file of a group with this Tox file id, by its
     * latest entry here; an empty key when none is kept.
     */
    ToxPk receivedFileSender(const ChatId& chatId, const QByteArray& fileId);
    /**
     * Erases the name and the place of a file its sender deleted (stage 3, item 10): the
     * conversation leaves a file without either out. A transfer that ends later keeps them erased.
     *
     * KHANDAQ (beta feedback 2026-11-22): with an author, only a file author sent is erased: one
     * the conversation has not loaded, whose sender nothing has checked. No transfer of it is under
     * way, so none is guarded either.
     */
    void eraseFileEntry(const ChatId& chatId, const QByteArray& fileId,
                        const ToxPk& author = ToxPk());

    /**
     * KHANDAQ (beta feedback 2026-11-22): a member deleted a text or a file of theirs in the group
     * (packet 0x42): the text by the id the group gave it (Air::groupWireId), the file by its id.
     * Kept between launches (schema 14), whether the conversation holds the message or not: a
     * copy that comes later, relayed from the history of the group by a member who missed the
     * deletion, is not shown again (isDeleted). Kept for deletionKeepMs.
     */
    void addDeletion(const ChatId& chatId, const ToxPk& author, Air::MessageEffect::Anchor anchor,
                     const QByteArray& anchorId);
    /** Whether author deleted that text or file of the chat (addDeletion). */
    bool isDeleted(const ChatId& chatId, const ToxPk& author, Air::MessageEffect::Anchor anchor,
                   const QByteArray& anchorId);
    /**
     * How long a deletion is kept: a member relays the messages of the last 130 minutes only, and
     * a relayed one is taken within 200 minutes of its time (Air::syncTimeAccepted); the rest is
     * room for clocks that are wrong.
     */
    static constexpr qint64 deletionKeepMs = 30LL * 24 * 60 * 60 * 1000;
    /**
     * KHANDAQ (28.11.2026, inbox #10): a message of author at time was deleted in the chat. A
     * reply carries the words it quotes, so a reply to it would still show them: what the head of
     * a reply names a message by (the author and the time, Air::ReplyMeta) is kept between
     * launches with the deletions, the newest Air::replyDeletedLimit of the chat, however old,
     * and a reply that names it says the message was deleted (Air::replyTargetDeleted).
     */
    void addDeletedTarget(const ChatId& chatId, const ToxPk& author, const QDateTime& time);
    /** The messages of the chat addDeletedTarget kept, the oldest first. */
    QVector<Air::DeletedTarget> deletedTargets(const ChatId& chatId);
    /** KHANDAQ (task 31, docs/AUTO-DELETE.md): a message of the history, as auto-delete names it. */
    struct AnchoredItem
    {
        qint64 timeMs = 0;
        ToxPk author;
        /** Air::AutoDelete::kindText or kindFile. */
        int kind = 0;
        /** A text's msgv3_id, a file's id; empty for a text without one. */
        QByteArray anchor;
    };
    /**
     * KHANDAQ (task 31): the texts and the files of the chat still here (not erased) at or after a
     * time, oldest first: what a change of the timer judges again (section 6, rule 6).
     */
    QVector<AnchoredItem> anchoredSince(const ChatId& chatId, qint64 sinceMs);
    /**
     * KHANDAQ (task 31): the texts of the author at that time in the chat lose their words, as
     * setMessageText with empty words does, whatever they say: a message at its end goes (section 7).
     */
    void eraseTextAt(const ChatId& chatId, const ToxPk& author, const QDateTime& time);
    /**
     * KHANDAQ (task 31, the audit of MSG-34, 2i): whether the chat still keeps, not erased, the
     * text of the author at that time, or the file of that id with its name: what an end erases
     * from the history alone (ChatHistory::autoDeleteKept) asks it first, so that the unread
     * count of the row loses an entry once.
     */
    bool keepsTextAt(const ChatId& chatId, const ToxPk& author, const QDateTime& time);
    bool keepsFile(const ChatId& chatId, const QByteArray& fileId);
    /** KHANDAQ (beta feedback 2026-11-22): a text of the history as it is kept. */
    struct KeptText
    {
        QDateTime time;
        /** Its words; an action with its prefix. */
        QString text;
        /**
         * KHANDAQ (01.12.2026): its msgv3_id, which a group's text keeps only as the mark of an
         * author nothing proved (Air::unconfirmedAuthorStamp); empty otherwise.
         */
        QByteArray stamp;
    };
    /**
     * KHANDAQ (beta feedback 2026-11-22): author's texts in the chat that still have words, the
     * newest first, at most limit: those a deletion of a text the conversation has not loaded is
     * looked for among (ChatHistory::applyEffect). KHANDAQ (01.12.2026): only those kept at
     * sinceMs (milliseconds since 1970) or later, for a sinceMs above 0. KHANDAQ (task 19 B): and
     * at untilMs or earlier, for an untilMs of 0 or more.
     */
    QVector<KeptText> textsOf(const ChatId& chatId, const ToxPk& author, int limit,
                              qint64 sinceMs = 0, qint64 untilMs = -1);
    /** KHANDAQ (task 19 B, 03.12.2026): a text or a file of the history found by its id. */
    struct KeptItem
    {
        /** When it was kept, in ms since 1970; -1 when the chat keeps none. */
        qint64 timeMs = -1;
        /** The words of a text, the name of a file. */
        QString words;
    };
    /**
     * KHANDAQ (task 19 B, 03.12.2026): the newest text of author in the chat with that msgV3 id,
     * or the newest file of the chat with that Tox file id that went the way of direction:
     * what a reaction between two people points at when the conversation has not loaded it.
     */
    KeptItem keptItem(const ChatId& chatId, const ToxPk& author, const Air::SeenAnchor& anchor,
                      ToxFile::FileDirection direction);

    /**
     * KHANDAQ (0.2.57): read receipts. The time, by our clock, of the newest of our own messages
     * in the chat that a read receipt names: a text by its msgV3 id, a file we sent by its Tox file
     * id. -1 when the chat keeps none.
     */
    qint64 ownItemTime(const ChatId& chatId, const ToxPk& self, const Air::SeenAnchor& anchor);
    /**
     * The newest message of the other person in the chat that a read receipt can name: a text
     * with a msgV3 id, or a file they sent; neither one deleted by them. Empty when there is none.
     */
    Air::SeenAnchor newestIncomingAnchor(const ChatId& chatId, const ToxPk& self);
    /** Whether author's text with this msgV3 id is in the chat already: one that came again. */
    bool hasText(const ChatId& chatId, const ToxPk& author, const QByteArray& msgV3Id);
    /**
     * KHANDAQ (0.2.63): whether author's text with these words was kept in the chat since sinceMs
     * (milliseconds since 1970): a text a member relays from the history of a group that came
     * here before, live or relayed. The history keeps no id of a group's text, so the words stand
     * for it: the same words of the author twice in that while are taken for one.
     */
    bool hasGroupText(const ChatId& chatId, const ToxPk& author, const QString& text,
                      qint64 sinceMs);
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): the author's own copy of a relayed text came: author's
     * texts in the chat with these words that were kept with stamp in msgv3_id (an unproved author,
     * Air::unconfirmedAuthorStamp, which holds the id the group gave the text) keep it no more.
     * Matched by author, id and words, never by time.
     */
    void confirmGroupTextAuthor(const ChatId& chatId, const ToxPk& author, const QByteArray& stamp,
                                const QString& text);
    /**
     * KHANDAQ (0.2.63): the name the history last kept for author, empty when it kept none
     * (Air::authorUnnamed): what a text a member relays from the history of a group shows while
     * the group does not know its author. A member has a key of their own in each group, so the
     * names kept for it are their names in that group.
     */
    QString lastAuthorName(const ToxPk& author);
    /** KHANDAQ (29.11.2026): where an author last wrote a text or sent a file (lastPlaceOf). */
    struct AuthorPlace
    {
        /** The uuid of the chat; empty when the history keeps nothing of the author. */
        QByteArray chatUuid;
        /** The name that text or file was kept with; empty for none (Air::authorUnnamed). */
        QString name;
    };
    /**
     * KHANDAQ (29.11.2026): the chat of author's newest text or file, and the name it was kept
     * with. A member's key is theirs in one group only, so for a member this is their group
     * (DESIGN-contact-ids.md §3): who the key of a member offline now is.
     */
    AuthorPlace lastPlaceOf(const ToxPk& author);
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): the keys, in upper hex, of
     * everyone whose text or file the history keeps in the chat of chatId: in a group, whom its
     * members see in its log already, and so may mention while its list is hidden from them.
     */
    QSet<QString> authorsOf(const ChatId& chatId);
    /**
     * KHANDAQ (0.2.63): author's texts and files in the chat that were kept without a name
     * (Air::authorUnnamed) take name: those a member relayed from the history of a group before the
     * group knew their author. The others keep the name they were kept with.
     */
    void nameUnnamedEntries(const ChatId& chatId, const ToxPk& author, const QString& name);

    /**
     * KHANDAQ (inbox #74): a key toxcore gave us in the group of chatId (Core::ownGroupKeyNoted),
     * kept with the profile (schema 16) through a leave, a deletion of the chat and an erase of
     * the history: the newest Air::ownGroupKeysLimit of a group. Written off this thread.
     */
    void noteOwnGroupKey(const QByteArray& chatId, const ToxPk& key);
    /** KHANDAQ (inbox #74): the keys noteOwnGroupKey kept, by chat id, the oldest first. */
    QHash<QByteArray, QVector<QByteArray>> ownGroupKeys();
    /** KHANDAQ (task 19 B, 03.12.2026): a mark of a chat as the history keeps it (schema 17). */
    struct KeptBadge
    {
        /** The key of the chat (ChatId::toString), as its entries are keyed. */
        QString chatKey;
        Air::BadgeMark mark;
    };
    /**
     * KHANDAQ (task 19 B, 03.12.2026): the new reactions and unread mentions of every chat
     * (DESIGN-chatlist-badges.md §6), in the order they were written, the oldest first: one query
     * at the start, over a table of their own.
     */
    QVector<KeptBadge> badgeMarks();
    /**
     * KHANDAQ (task 19 B, 03.12.2026): what changed in the marks of the chat of chatKey, gone
     * first, then added (a mark of the same message, kind and key replaced): one transaction, off
     * this thread, one indexed row each. The table refers to no chat: clearHistory, a leave and
     * a deletion of the chat take theirs through here.
     */
    void writeBadgeMarks(const QString& chatKey, const QVector<Air::BadgeMark>& gone,
                         const QVector<Air::BadgeMark>& added);
    /**
     * KHANDAQ (inbox #74): an entry of the ledger of the texts we sent (Air::OwnSentText), in place
     * of the one of the group with its message id, if any. The newest Air::ownSentTextsPerGroup of
     * a group are kept, in Air::ownSentGroupsLimit groups: past it, the group written to least
     * recently goes. A few small rows, written off this thread; nothing is rewritten whole.
     */
    void addOwnSentText(const Air::OwnSentText& entry);
    /**
     * KHANDAQ (inbox #74): the ledger of a group filled once from what the history keeps of our
     * texts (OwnGroupLedger): the entries, the oldest first, those of an id the ledger has already
     * left out; then key, as a key of ours in the group, which tells that it was filled. One
     * transaction, off this thread: a stop midway fills it again at the next start.
     */
    void fillOwnSentTexts(const QByteArray& chatId, const QVector<Air::OwnSentText>& entries,
                          const ToxPk& key);
    /**
     * KHANDAQ (inbox #74): the ledger's entry for the text of the group with that message id, one
     * row found by its index; false when the ledger has none.
     */
    bool ownSentText(const QByteArray& chatId, quint32 messageId, Air::OwnSentText* entry);
    /**
     * KHANDAQ (inbox #74): when author's texts in the chat with these words were written, the
     * newest first, at most limit: where a text of ours a member relays is looked for by the id
     * the group gave it (ChatHistory::onOwnTextSynced). The words as hasGroupText compares them.
     */
    QVector<QDateTime> groupTextTimes(const ChatId& chatId, const ToxPk& author,
                                      const QString& text, int limit);

    /**
     * KHANDAQ (inbox #137, 04.12.2026): the row rowId, a text for the mark of a text and a file
     * for that of a file, keeps mark in place of the one it had (FirstHandMark). Nothing for a row
     * that is not there, or a mark that is not valid. Written off this thread.
     */
    void markFirstHand(RowId rowId, const FirstHandMark& mark);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the newest text of sender in the chat at time with these
     * words (as setMessageText finds a text) that has no mark yet takes mark: one of ours whose id
     * came after its row was put in, a text that waited (GroupMessageDispatcher). The queue of the
     * database runs it after that insert.
     */
    void markFirstHandText(const ChatId& chatId, const ToxPk& sender, const QDateTime& time,
                           const QString& text, const FirstHandMark& mark);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the newest file of the chat with the id of mark
     * (FirstHandMark::messageId) in that direction, its name not erased (eraseFileEntry), takes
     * mark. By the id rather than the row: the row of a new file may not be in yet, and the queue
     * of the database runs this after its insert.
     */
    void markFirstHandFile(const ChatId& chatId, ToxFile::FileDirection direction,
                           const FirstHandMark& mark);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the rows of the chat kept first-hand (FirstHandMark) dated
     * from fromMs (included) to untilMs (excluded), in milliseconds since 1970: the newest
     * newestCount of them, all for a count of 0 or less, the oldest first, by their time and then
     * by the order they were kept (rules 10 to 12). Never a row deleted (its words or its file
     * erased, or its author's deletion kept, addDeletion), broken, still waiting to go
     * (faux_offline_pending), a system message, nor a file not finished or without its place on
     * this device. Every file counts against newestCount, one the serve cannot send too. None while
     * the history is not kept.
     */
    QVector<FirstHandRow> firstHandRows(const ChatId& chatId, qint64 fromMs, qint64 untilMs,
                                        int newestCount);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): when the first run that kept first-hand marks began
     * (schema 18), or when the whole history was erased since (eraseHistory), in seconds since
     * 1970: the coverFrom of a serve is never earlier (rule 21). 0 without a database.
     */
    qint64 firstHandSince();

signals:
    void fileInserted(RowId dbId, QByteArray fileId);

private slots:
    void onFileInserted(RowId dbId, QByteArray fileId);

private:
    QVector<RawDatabase::Query>
    generateNewFileTransferQueries(const ChatId& chatId, const ToxPk& sender, const QDateTime& time,
                                   const QString& dispName, const FileDbInsertionData& insertionData);
    bool historyAccessBlocked();
    /**
     * KHANDAQ (inbox #114): the texts and files among the first count messages of the chat, in
     * their order, of the time timeClause asks ("AND history.timestamp ..."; empty for any).
     */
    QList<DatedEntry> entriesAmongFirst(const ChatId& chatId, size_t count,
                                        const QString& timeClause);
    static QVector<RawDatabase::Query> generateRemoveMessages(const ChatId& chatId);
    static QVector<RawDatabase::Query> generateRemoveUnusedAuthors();
    void dropErasedSystemMessages();
    static RawDatabase::Query generateFileFinished(RowId fileId, bool success,
                                                   const QString& filePath, const QByteArray& fileHash);
    /**
     * KHANDAQ (beta feedback 2026-11-22): reads the deletions of every chat once, on first use,
     * dropping those older than deletionKeepMs: a lookup then asks the database nothing.
     * KHANDAQ (28.11.2026, inbox #10): and the deleted messages kept for their replies
     * (addDeletedTarget), which no age drops.
     */
    void loadDeletions();

    std::shared_ptr<RawDatabase> db;


    struct FileInfo
    {
        bool finished = false;
        bool success = false;
        QString filePath;
        QByteArray fileHash;
        RowId fileId{-1};
    };

    // This needs to be a shared pointer to avoid callback lifetime issues
    QHash<QByteArray, FileInfo> fileInfos;
    /** Files their senders deleted while this run knew them: an end of the transfer writes no path. */
    QSet<QByteArray> erasedFiles;
    /** KHANDAQ (parity GRP-06): files whose rows went (clearChatMessages): no end is written. */
    QSet<QByteArray> clearedFiles;
    /** The deletions kept (addDeletion), by the uuid of their chat; read on first use. */
    QHash<QByteArray, QSet<QByteArray>> deletions;
    /** The deleted messages kept for their replies (addDeletedTarget), by the uuid of a chat. */
    QHash<QByteArray, QVector<Air::DeletedTarget>> deletedTargetMarks;
    bool deletionsLoaded = false;
    Settings& settings;
    std::unique_ptr<Outbox> outbox;
    std::unique_ptr<AutoDeleteBook> autoDeleteBook;
    std::unique_ptr<SavedNotes> savedNotes;
};
