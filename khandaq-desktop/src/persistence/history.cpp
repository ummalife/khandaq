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

#include <QDebug>
#include <QtEndian>
#include <algorithm>
#include <cassert>

#include "history.h"
#include "profile.h"
#include "settings.h"
#include "db/upgrades/dbupgrader.h"
#include "db/rawdatabase.h"
#include "src/core/toxpk.h"
#include "src/core/chatid.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airhistorysync.h"

namespace {
MessageState getMessageState(bool isPending, bool isBroken)
{
    assert(!(isPending && isBroken));
    MessageState messageState;

    if (isPending) {
        messageState = MessageState::pending;
    } else if (isBroken) {
        messageState = MessageState::broken;
    } else {
        messageState = MessageState::complete;
    }
    return messageState;
}

void addAuthorIdSubQuery(QString& queryString, QVector<QByteArray>& boundParams, const ToxPk& authorPk)
{
    boundParams.append(authorPk.getByteArray());
    queryString += "(SELECT id FROM authors WHERE public_key = ?)";
}

void addChatIdSubQuery(QString& queryString, QVector<QByteArray>& boundParams, const ChatId& chatId)
{
    boundParams.append(chatId.getByteArray());
    queryString += "(SELECT id FROM chats WHERE uuid = ?)";
}

/** KHANDAQ (beta feedback 2026-11-22): what a deletion points at, as deleted_messages keeps it. */
int anchorValue(Air::MessageEffect::Anchor anchor)
{
    return anchor == Air::MessageEffect::Anchor::File ? 1 : 0;
}

/**
 * KHANDAQ (28.11.2026, inbox #10): the anchor of a row of deleted_messages that keeps a deleted
 * message for the replies to it (History::addDeletedTarget), its time in ms as the decimal digits
 * of anchor_id. No deletion points at it (anchorValue), so isDeleted never meets one.
 */
constexpr int deletedTargetAnchor = 2;

/**
 * KHANDAQ (parity GRP-06): the system_message_type of a system message erased by the person
 * (History::eraseSystemMessages), which SystemMessageType has no value for.
 */
constexpr int erasedSystemMessage = -1;

/** A deletion of a chat as History holds it: the author's key, what it points at and its id. */
QByteArray deletionKey(const QByteArray& author, int anchor, const QByteArray& anchorId)
{
    QByteArray key = author;
    key.append(static_cast<char>(anchor));
    key.append(anchorId);
    return key;
}

/**
 * KHANDAQ (0.2.57): the stamp of a file that has not ended (ToxFile::Stamp) is kept where an ended
 * one keeps its hash, which nothing reads back: a mark and three 64-bit numbers, so it is never
 * taken for a hash (32 bytes) nor for the empty one a row begins with.
 */
const QByteArray stampMark{"KST1"};
/** KHANDAQ (15.12.2026): the mark of the stamp of a file the person put where they chose. */
const QByteArray placeChosenStampMark{"KSP1"};
constexpr int stampRecordSize = 4 + 3 * 8;

ToxFile::Stamp stampOfRecord(const QByteArray& record)
{
    ToxFile::Stamp stamp;
    if (record.size() != stampRecordSize
        || !(record.startsWith(stampMark) || record.startsWith(placeChosenStampMark))) {
        return stamp;
    }
    const char* const values = record.constData() + stampMark.size();
    stamp.bornMs = qFromBigEndian<qint64>(values);
    stamp.bytes = qFromBigEndian<qint64>(values + 8);
    stamp.modifiedMs = qFromBigEndian<qint64>(values + 16);
    return stamp;
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): the ids a first-hand mark keeps (History::FirstHandMark): the
 * 4 bytes the group gave a text (Air::groupWireId), the 32 of the msgId of a file.
 */
constexpr int firstHandTextIdSize = 4;
constexpr int firstHandFileIdSize = 32;

/**
 * KHANDAQ (inbox #137, 04.12.2026): keeps mark (History::FirstHandMark) for the row whose id rowSql
 * gives, an SQL expression over what tail selects from (FROM ... WHERE ..., or nothing for a
 * value); a mark the row had is replaced. The id of the mark and the author's key are bound first,
 * then tailParams.
 */
RawDatabase::Query generateFirstHandMark(const History::FirstHandMark& mark, const QString& rowSql,
                                         const QString& tail,
                                         const QVector<QByteArray>& tailParams)
{
    QVector<QByteArray> boundParams{mark.messageId, mark.author.getByteArray()};
    boundParams += tailParams;
    return RawDatabase::Query(
        QStringLiteral("INSERT OR REPLACE INTO first_hand_marks (id, own, message_id, author) "
                       "SELECT %1, %2, ?, ? %3;")
            .arg(rowSql, QString::number(mark.own ? 1 : 0), tail),
        boundParams);
}

RawDatabase::Query generateEnsurePkInChats(ChatId const& id)
{
    return RawDatabase::Query{QStringLiteral("INSERT OR IGNORE INTO chats (uuid) "
                                "VALUES (?)"), {id.getByteArray()}};
}

RawDatabase::Query generateEnsurePkInAuthors(ToxPk const& pk)
{
    return RawDatabase::Query{QStringLiteral("INSERT OR IGNORE INTO authors (public_key) "
                                "VALUES (?)"), {pk.getByteArray()}};
}

RawDatabase::Query generateUpdateAlias(ToxPk const& pk, QString const& dispName)
{
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
            "INSERT OR IGNORE INTO aliases (owner, display_name) VALUES (");
    addAuthorIdSubQuery(queryString, boundParams, pk);
    queryString += ", ?);";
    boundParams += dispName.toUtf8();
    return RawDatabase::Query{queryString, boundParams};
}

RawDatabase::Query generateHistoryTableInsertion(char type, const QDateTime& time, const ChatId& chatId)
{
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("INSERT INTO history (message_type, timestamp, chat_id) "
                                      "VALUES ('%1', %2, ")
                                      .arg(type)
                                      .arg(time.toMSecsSinceEpoch());
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += ");";
    return RawDatabase::Query(queryString, boundParams);
}

/**
 * @brief Generate query to insert new message in database
 * @param ChatId Chat ID to save.
 * @param message Message to save.
 * @param sender Sender to save.
 * @param time Time of message sending.
 * @param isDelivered True if message was already delivered.
 * @param dispName Name, which should be displayed.
 * @param insertIdCallback Function, called after query execution.
 */
QVector<RawDatabase::Query>
generateNewTextMessageQueries(const ChatId& chatId, const QString& message, const ToxPk& sender,
                              const QDateTime& time, bool isDelivered, ExtensionSet extensionSet,
                              QString dispName, std::function<void(RowId)> insertIdCallback,
                              const QByteArray& msgV3Id,
                              const History::FirstHandMark& firstHand,
                              const QDateTime& sentAt = QDateTime())
{
    QVector<RawDatabase::Query> queries;

    queries += generateEnsurePkInChats(chatId);
    queries += generateEnsurePkInAuthors(sender);
    queries += generateUpdateAlias(sender, dispName);
    queries += generateHistoryTableInsertion('T', time, chatId);

    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
                "INSERT INTO text_messages (id, message_type, sender_alias, message, msgv3_id, sent_at) "
                "VALUES ( "
                "    last_insert_rowid(), "
                "    'T', "
                "    (SELECT id FROM aliases WHERE owner=");
    addAuthorIdSubQuery(queryString, boundParams, sender);
    queryString += " and display_name=?";
    boundParams += dispName.toUtf8();
    queryString += "), ?";
    boundParams += message.toUtf8();
    // KHANDAQ (0.2.57): NULL for a text without an id; a bound empty blob would not be NULL.
    if (msgV3Id.isEmpty()) {
        queryString += ", NULL";
    } else {
        queryString += ", ?";
        boundParams += msgV3Id;
    }
    // KHANDAQ (inbox #198): when a text of a person says it was sent, in ms; NULL for every other.
    queryString += sentAt.isValid() ? QStringLiteral(", %1").arg(sentAt.toMSecsSinceEpoch())
                                    : QStringLiteral(", NULL");
    queryString += ");";
    queries += RawDatabase::Query(queryString, boundParams, insertIdCallback);

    if (!isDelivered) {
        queries += RawDatabase::Query{
            QString("INSERT INTO faux_offline_pending (id, required_extensions) VALUES ("
                    "    last_insert_rowid(), %1"
                    ");")
                .arg(extensionSet.to_ulong())};
    }

    // KHANDAQ (inbox #137, 04.12.2026): last_insert_rowid() names the row just put in still: a
    // row of faux_offline_pending above takes its id.
    if (firstHand.isValid() && firstHand.isText()) {
        queries += generateFirstHandMark(firstHand, QStringLiteral("last_insert_rowid()"),
                                         QString(), {});
    }

    return queries;
}

QVector<RawDatabase::Query> generateNewSystemMessageQueries(const ChatId& chatId,
                                                            const SystemMessage& systemMessage)
{
    QVector<RawDatabase::Query> queries;

    queries += generateEnsurePkInChats(chatId);
    queries += generateHistoryTableInsertion('S', systemMessage.timestamp, chatId);

    QVector<QByteArray> blobs;
    std::transform(systemMessage.args.begin(), systemMessage.args.end(), std::back_inserter(blobs),
                   [](const QString& s) { return s.toUtf8(); });

    queries += RawDatabase::Query(QString("INSERT INTO system_messages (id, message_type, "
                                          "system_message_type, arg1, arg2, arg3, arg4)"
                                          "VALUES (last_insert_rowid(), 'S', %1, ?, ?, ?, ?)")
                                      .arg(static_cast<int>(systemMessage.messageType)),
                                  blobs);

    return queries;
}
} // namespace

/**
 * @class History
 * @brief Interacts with the profile database to save the chat history.
 *
 * @var QHash<QString, int64_t> History::peers
 * @brief Maps friend public keys to unique IDs by index.
 * Caches mappings to speed up message saving.
 */

FileDbInsertionData::FileDbInsertionData()
{
    static int id = qRegisterMetaType<FileDbInsertionData>();
    (void)id;
}

/**
 * @brief Prepares the database to work with the history.
 * @param db This database will be prepared for use with the history.
 */
History::History(std::shared_ptr<RawDatabase> db_, Settings& settings_, IMessageBoxManager& messageBoxManager)
    : db(db_)
    , settings(settings_)
{
    if (!isValid()) {
        qWarning() << "Database not open, init failed";
        return;
    }

    // foreign key support is not enabled by default, so needs to be enabled on every connection
    // support was added in sqlite 3.6.19, which is qTox's minimum supported version
    db->execNow(
        "PRAGMA foreign_keys = ON;");

    const auto upgradeSucceeded = DbUpgrader::dbSchemaUpgrade(db, messageBoxManager);

    // dbSchemaUpgrade may have put us in an invalid state
    if (!upgradeSucceeded) {
        db.reset();
        return;
    }

    dropErasedSystemMessages();

    outbox.reset(new Outbox(db));
    autoDeleteBook.reset(new AutoDeleteBook(db));
    savedNotes.reset(new SavedNotes(db));

    connect(this, &History::fileInserted, this, &History::onFileInserted);
}

History::~History()
{
    if (!isValid()) {
        return;
    }

    // We could have execLater requests pending with a lambda attached,
    // so clear the pending transactions first
    db->sync();
}

/**
 * @brief Checks if the database was opened successfully
 * @return True if database if opened, false otherwise.
 */
bool History::isValid()
{
    return db && db->isOpen();
}

/**
 * @brief Waits until every query still queued has run, with the callback it carries.
 *
 * A chat log (ChatHistory) hands such callbacks to addNewMessage; they run on the database thread
 * and use the chat log. Call this before a chat log goes while the history stays.
 */
void History::sync()
{
    if (!isValid()) {
        return;
    }

    db->sync();
}

/**
 * @brief Checks if a chat has history
 * @param chatId
 * @return True if it does, false otherwise.
 */
bool History::historyExists(const ChatId& chatId)
{
    if (historyAccessBlocked()) {
        return false;
    }

    return !getMessagesForChat(chatId, 0, 1).empty();
}

/**
 * @brief Erases all the chat history from the database.
 */
void History::eraseHistory()
{
    if (!isValid()) {
        return;
    }

    deletions.clear();
    deletedTargetMarks.clear();
    deletionsLoaded = true;
    // KHANDAQ (inbox #137, 04.12.2026): the first-hand marks go with their rows, and the record of
    // what came first-hand is whole from now on only (firstHandSince).
    db->execNow(QStringLiteral("INSERT OR REPLACE INTO first_hand_start (id, started_at) "
                               "VALUES (1, %1);")
                    .arg(QDateTime::currentSecsSinceEpoch()));
    db->execNow("DELETE FROM first_hand_marks;"
                "DELETE FROM deleted_messages;"
                "DELETE FROM faux_offline_pending;"
                "DELETE FROM broken_messages;"
                "DELETE FROM text_messages;"
                "DELETE FROM file_transfers;"
                "DELETE FROM system_messages;"
                "DELETE FROM history;"
                "DELETE FROM chats;"
                "DELETE FROM aliases;"
                "DELETE FROM authors;"
                "VACUUM;");
}

/**
 * @brief The rows of the messages, the files and the system messages of one chat, for an erase.
 */
QVector<RawDatabase::Query> History::generateRemoveMessages(const ChatId& chatId)
{
    QVector<RawDatabase::Query> queries;
    QVector<QByteArray> boundParams;
    // KHANDAQ (inbox #137, 04.12.2026): a first-hand mark goes with its row: a row put in later
    // under the same number has none.
    QString queryString = QStringLiteral(
        "DELETE FROM first_hand_marks WHERE id IN (SELECT id FROM history WHERE chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(")");
    queries += {queryString, boundParams};
    boundParams.clear();

    queryString = QStringLiteral(
        "DELETE FROM faux_offline_pending "
        "WHERE faux_offline_pending.id IN ( "
        "    SELECT faux_offline_pending.id FROM faux_offline_pending "
        "    LEFT JOIN history ON faux_offline_pending.id = history.id "
        "    WHERE chat_id=");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(")");
    queries += {queryString, boundParams};
    boundParams.clear();

    queryString = QStringLiteral(
        "DELETE FROM broken_messages "
        "WHERE broken_messages.id IN ( "
        "    SELECT broken_messages.id FROM broken_messages "
        "    LEFT JOIN history ON broken_messages.id = history.id "
        "    WHERE chat_id=");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(")");
    queries += {queryString, boundParams};
    boundParams.clear();

    queryString = QStringLiteral(
        "DELETE FROM text_messages "
        "WHERE id IN ("
        "   SELECT id from history "
        "   WHERE message_type = 'T' AND chat_id=");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(")");
    queries += {queryString, boundParams};
    boundParams.clear();

    queryString = QStringLiteral(
        "DELETE FROM file_transfers "
        "WHERE id IN ( "
        "    SELECT id from history "
        "    WHERE message_type = 'F' AND chat_id=");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(")");
    queries += {queryString, boundParams};
    boundParams.clear();

    queryString = QStringLiteral(
        "DELETE FROM system_messages "
        "WHERE id IN ( "
        "   SELECT id from history "
        "   WHERE message_type = 'S' AND chat_id=");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(")");
    queries += {queryString, boundParams};
    boundParams.clear();

    queryString = QStringLiteral(
        "DELETE FROM history WHERE chat_id=");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queries += {queryString, boundParams};
    boundParams.clear();

    return queries;
}

/**
 * @brief The authors and their names that no message or file is left of.
 */
QVector<RawDatabase::Query> History::generateRemoveUnusedAuthors()
{
    QVector<RawDatabase::Query> queries;

    queries += RawDatabase::Query{QStringLiteral(
        "DELETE FROM aliases WHERE id NOT IN ( "
        "   SELECT DISTINCT sender_alias FROM text_messages "
        "   UNION "
        "   SELECT DISTINCT sender_alias FROM file_transfers)")};

    queries += RawDatabase::Query{QStringLiteral(
        "DELETE FROM authors WHERE id NOT IN ( "
        "   SELECT DISTINCT owner FROM aliases)")};

    return queries;
}

/**
 * @brief Erases the chat history of one chat.
 * @param chatId Chat ID to erase.
 */
void History::removeChatHistory(const ChatId& chatId)
{
    if (!isValid()) {
        return;
    }

    QVector<RawDatabase::Query> queries = generateRemoveMessages(chatId);

    queries +=
        RawDatabase::Query(QStringLiteral("DELETE FROM deleted_messages WHERE chat_uuid = ?;"),
                           {chatId.getByteArray()});
    deletions.remove(chatId.getByteArray());
    deletedTargetMarks.remove(chatId.getByteArray());

    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
        "DELETE FROM chats WHERE id=");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queries += {queryString, boundParams};

    queries += generateRemoveUnusedAuthors();

    if (!db->execNow(queries)) {
        qWarning() << "Failed to remove friend's history";
    } else {
        db->execNow(RawDatabase::Query{QStringLiteral("VACUUM")});
    }
}

bool History::clearChatMessages(const ChatId& chatId)
{
    if (!isValid()) {
        return false;
    }

    // A file under way ends with no row: an end that came for the one it had would be written into
    // a row of a later message, which takes the numbers that are free again.
    QVector<QByteArray> boundParams;
    QString queryString =
        QStringLiteral("SELECT file_transfers.file_restart_id FROM file_transfers "
                       "JOIN history ON history.id = file_transfers.id "
                       "WHERE history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(";");
    QVector<QByteArray> fileIds;
    db->execNow({queryString, boundParams, [&fileIds](const QVector<QVariant>& row) {
                     fileIds.append(row[0].toByteArray());
                 }});

    int secureDelete = 0;
    db->execNow(RawDatabase::Query(QStringLiteral("PRAGMA secure_delete;"),
                                   [&secureDelete](const QVector<QVariant>& row) {
                                       secureDelete = row[0].toInt();
                                   }));
    db->execNow(QStringLiteral("PRAGMA secure_delete = ON;"));
    const bool cleared =
        db->execNow(generateRemoveMessages(chatId) + generateRemoveUnusedAuthors());
    db->execNow(QStringLiteral("PRAGMA secure_delete = %1;")
                    .arg(secureDelete == 2 ? QStringLiteral("FAST")
                                           : QString::number(secureDelete)));
    if (!cleared) {
        qWarning() << "Failed to clear the history of a chat";
        return false;
    }
    for (const QByteArray& fileId : fileIds) {
        fileInfos.remove(fileId);
        clearedFiles.insert(fileId);
    }
    return true;
}

QVector<History::KeptAnchor> History::anchorsSince(const ChatId& chatId, qint64 sinceMs)
{
    QVector<KeptAnchor> anchors;
    if (historyAccessBlocked()) {
        return anchors;
    }
    QVector<QByteArray> boundParams;
    QString queryString =
        QStringLiteral("SELECT authors.public_key, history.timestamp, "
                       "file_transfers.file_restart_id, text_messages.msgv3_id FROM history "
                       "LEFT JOIN text_messages ON text_messages.id = history.id "
                       "LEFT JOIN file_transfers ON file_transfers.id = history.id "
                       "JOIN aliases ON aliases.id = "
                       "COALESCE(text_messages.sender_alias, file_transfers.sender_alias) "
                       "JOIN authors ON authors.id = aliases.owner "
                       "WHERE history.timestamp >= %1 AND history.chat_id = ")
            .arg(sinceMs > 0 ? sinceMs : qint64{0});
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY history.id;");
    db->execNow({queryString, boundParams, [&anchors](const QVector<QVariant>& row) {
                     KeptAnchor anchor;
                     anchor.author = ToxPk(row[0].toByteArray());
                     anchor.time = QDateTime::fromMSecsSinceEpoch(row[1].toLongLong());
                     anchor.fileId = row[2].toByteArray();
                     anchor.stamp = row[3].toByteArray();
                     anchors.append(anchor);
                 }});
    return anchors;
}

int History::countSystemMessages(const ChatId& chatId)
{
    if (historyAccessBlocked()) {
        return 0;
    }
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("SELECT COUNT(*) FROM system_messages "
                                         "JOIN history ON history.id = system_messages.id "
                                         "WHERE system_messages.system_message_type != %1 "
                                         "AND history.chat_id = ")
                              .arg(erasedSystemMessage);
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(";");
    int count = 0;
    db->execNow({queryString, boundParams,
                 [&count](const QVector<QVariant>& row) { count = row[0].toInt(); }});
    return count;
}

void History::eraseSystemMessages(const ChatId& chatId)
{
    if (!isValid()) {
        return;
    }
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("UPDATE system_messages SET system_message_type = %1, "
                                         "arg1 = NULL, arg2 = NULL, arg3 = NULL, arg4 = NULL "
                                         "WHERE id IN (SELECT id FROM history "
                                         "WHERE message_type = 'S' AND chat_id = ")
                              .arg(erasedSystemMessage);
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(");");
    db->execNow(RawDatabase::Query(queryString, boundParams));
}

/**
 * @brief KHANDAQ (parity GRP-06): the rows eraseSystemMessages left, before any conversation counts
 * its entries by them.
 */
void History::dropErasedSystemMessages()
{
    bool any = false;
    db->execNow(RawDatabase::Query(
        QStringLiteral("SELECT 1 FROM system_messages WHERE system_message_type = %1 LIMIT 1;")
            .arg(erasedSystemMessage),
        [&any](const QVector<QVariant>&) { any = true; }));
    if (!any) {
        return;
    }
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(
        QStringLiteral("DELETE FROM system_messages WHERE system_message_type = %1;")
            .arg(erasedSystemMessage));
    queries += RawDatabase::Query(
        QStringLiteral("DELETE FROM history WHERE message_type = 'S' "
                       "AND id NOT IN (SELECT id FROM system_messages);"));
    if (!db->execNow(queries)) {
        qWarning() << "Failed to drop the system messages erased before";
    }
}

void History::onFileInserted(RowId dbId, QByteArray fileId)
{
    if (clearedFiles.contains(fileId)) {
        return;
    }
    auto& fileInfo = fileInfos[fileId];
    if (fileInfo.finished) {
        const QString filePath = erasedFiles.contains(fileId) ? QString() : fileInfo.filePath;
        db->execLater(generateFileFinished(dbId, fileInfo.success, filePath, fileInfo.fileHash));
        fileInfos.remove(fileId);
    } else {
        fileInfo.finished = false;
        fileInfo.fileId = dbId;
    }
}

QVector<RawDatabase::Query>
History::generateNewFileTransferQueries(const ChatId& chatId, const ToxPk& sender,
                                        const QDateTime& time, const QString& dispName,
                                        const FileDbInsertionData& insertionData)
{
    QVector<RawDatabase::Query> queries;

    queries += generateEnsurePkInChats(chatId);
    queries += generateEnsurePkInAuthors(sender);
    queries += generateUpdateAlias(sender, dispName);
    queries += generateHistoryTableInsertion('F', time, chatId);

    std::weak_ptr<History> weakThis = shared_from_this();
    auto fileId = insertionData.fileId;

    QString queryString;
    queryString += QStringLiteral(
                               "INSERT INTO file_transfers "
                               "    (id, message_type, sender_alias, "
                               "    file_restart_id, file_name, file_path, "
                               "    file_hash, file_size, direction, file_state, sent_at) "
                               "VALUES ( "
                               "    last_insert_rowid(), "
                               "    'F', "
                               "    (SELECT id FROM aliases WHERE owner=");
    QVector<QByteArray> boundParams;
    addAuthorIdSubQuery(queryString, boundParams, sender);
    queryString +=  " AND display_name=?";
    boundParams += dispName.toUtf8();
    queryString += "), ?";
    boundParams += insertionData.fileId;
    queryString += ", ?";
    boundParams += insertionData.fileName.toUtf8();
    queryString += ", ?";
    boundParams += insertionData.filePath.toUtf8();
    queryString += ", ?";
    boundParams += insertionData.authorUnconfirmed          ? unconfirmedFileRecord()
                   : insertionData.stamp == ToxFile::Stamp() ? QByteArray()
                                                             : stampRecord(insertionData.stamp);
    // KHANDAQ (GRP-24, schema 22): when a file of a member says it was sent; NULL for none.
    queryString += QStringLiteral(", %1, %2, %3, NULLIF(%4, 0));")
                        .arg(insertionData.size)
                        .arg(insertionData.direction)
                        .arg(ToxFile::CANCELED)
                        .arg(std::max<qint64>(0, insertionData.sentAtMs));
    queries += RawDatabase::Query(queryString, boundParams,
                           [weakThis, fileId](RowId id) {
                               auto pThis = weakThis.lock();
                               if (pThis)
                                   emit pThis->fileInserted(id, fileId);
                           });
    return queries;
}

RawDatabase::Query History::generateFileFinished(RowId id, bool success, const QString& filePath,
                                                 const QByteArray& fileHash)
{
    auto file_state = success ? ToxFile::FINISHED : ToxFile::CANCELED;
    if (filePath.length()) {
        return RawDatabase::Query(QStringLiteral("UPDATE file_transfers "
                                                 "SET file_state = %1, file_path = ?, file_hash = ?"
                                                 "WHERE id = %2")
                                      .arg(file_state)
                                      .arg(id.get()),
                                  {filePath.toUtf8(), fileHash});
    } else {
        return RawDatabase::Query(QStringLiteral("UPDATE file_transfers "
                                                 "SET file_state = %1 "
                                                 "WHERE id = %2")
                                      .arg(file_state)
                                      .arg(id.get()));
    }
}

QByteArray History::unconfirmedFileRecord()
{
    return Air::unconfirmedAuthorStamp(QByteArray());
}

QVector<RawDatabase::Query> History::restoredTextQueries(const ChatId& chatId, const QString& message,
                                                         const ToxPk& sender, const QDateTime& time,
                                                         const QString& dispName,
                                                         const QByteArray& msgV3Id, bool failed,
                                                         const QDateTime& sentAt)
{
    QVector<RawDatabase::Query> queries = generateNewTextMessageQueries(
        chatId, message, sender, time, true, ExtensionSet(), dispName, {}, msgV3Id, FirstHandMark(), sentAt);
    if (failed) {
        // As markAsBroken: the row's id is the one just put in.
        queries += RawDatabase::Query(QStringLiteral("INSERT INTO broken_messages (id, reason) "
                                                     "VALUES (last_insert_rowid(), %1);")
                                          .arg(static_cast<int>(BrokenMessageReason::unknown)));
    }
    return queries;
}

QVector<RawDatabase::Query>
History::restoredFileQueries(const ChatId& chatId, const QByteArray& fileId, const QString& fileName,
                             const QString& filePath, qint64 size, const ToxPk& sender,
                             const QDateTime& time, const QString& dispName,
                             ToxFile::FileDirection direction, ToxFile::FileStatus state,
                             const QByteArray& fileHash, const QDateTime& sentAt)
{
    QVector<RawDatabase::Query> queries;
    queries += generateEnsurePkInChats(chatId);
    queries += generateEnsurePkInAuthors(sender);
    queries += generateUpdateAlias(sender, dispName);
    queries += generateHistoryTableInsertion('F', time, chatId);
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
        "INSERT INTO file_transfers (id, message_type, sender_alias, file_restart_id, file_name, "
        "file_path, file_hash, file_size, direction, file_state, sent_at) "
        "VALUES (last_insert_rowid(), 'F', (SELECT id FROM aliases WHERE owner=");
    addAuthorIdSubQuery(queryString, boundParams, sender);
    // KHANDAQ (GRP-24, schema 22): when a file of a member says it was sent; NULL for none.
    queryString += QStringLiteral(" AND display_name=?), ?, ?, ?, ?, %1, %2, %3, NULLIF(%4, 0));")
                       .arg(size)
                       .arg(static_cast<int>(direction))
                       .arg(static_cast<int>(state))
                       .arg(sentAt.isValid() ? std::max<qint64>(0, sentAt.toMSecsSinceEpoch()) : 0);
    boundParams += dispName.toUtf8();
    boundParams += fileId;
    boundParams += fileName.toUtf8();
    boundParams += filePath.toUtf8();
    boundParams += fileHash;
    queries += RawDatabase::Query(queryString, boundParams);
    return queries;
}

QVector<RawDatabase::Query> History::restoredSystemQueries(const ChatId& chatId,
                                                           const SystemMessage& systemMessage)
{
    return generateNewSystemMessageQueries(chatId, systemMessage);
}

QByteArray History::stampRecord(const ToxFile::Stamp& stamp, bool placeChosen)
{
    QByteArray record = placeChosen ? placeChosenStampMark : stampMark;
    for (const qint64 value : {stamp.bornMs, stamp.bytes, stamp.modifiedMs}) {
        char bytes[8];
        qToBigEndian<qint64>(value, bytes);
        record.append(bytes, sizeof(bytes));
    }
    return record;
}

void History::addNewFileMessage(const ChatId& chatId, const QByteArray& fileId,
                                const QString& fileName, const QString& filePath, int64_t size,
                                const ToxPk& sender, const QDateTime& time, QString const& dispName,
                                ToxFile::FileDirection direction, const ToxFile::Stamp& stamp,
                                bool authorUnconfirmed, const QDateTime& sentAt)
{
    if (historyAccessBlocked()) {
        return;
    }

    // This is an incredibly far from an optimal way of implementing this,
    // but given the frequency that people are going to be initiating a file
    // transfer we can probably live with it.

    // Since both inserting an alias for a user and inserting a file transfer
    // will generate new ids, there is no good way to inject both new ids into the
    // history query without refactoring our RawDatabase::Query and processor loops.

    // What we will do instead is chain callbacks to try to get reasonable behavior.
    // We can call the generateNewMessageQueries() fn to insert a message with an empty
    // message in it, and get the id with the callbck. Once we have the id we can ammend
    // the data to have our newly inserted file_id as well

    std::weak_ptr<History> weakThis = shared_from_this();
    FileDbInsertionData insertionData;
    insertionData.fileId = fileId;
    insertionData.fileName = fileName;
    insertionData.filePath = filePath;
    insertionData.size = size;
    insertionData.direction = direction;
    insertionData.stamp = stamp;
    insertionData.authorUnconfirmed = authorUnconfirmed;
    insertionData.sentAtMs = sentAt.isValid() ? sentAt.toMSecsSinceEpoch() : 0;
    clearedFiles.remove(fileId);

    auto queries = generateNewFileTransferQueries(chatId, sender, time, dispName, insertionData);

    db->execLater(queries);
}

void History::addNewSystemMessage(const ChatId& chatId, const SystemMessage& systemMessage)
{
    if (historyAccessBlocked())
        return;

    const auto queries = generateNewSystemMessageQueries(chatId, systemMessage);

    db->execLater(queries);
}

/**
 * @brief Saves a chat message in the database.
 * @param chatId Chat ID to save.
 * @param message Message to save.
 * @param sender Sender to save.
 * @param time Time of message sending.
 * @param isDelivered True if message was already delivered.
 * @param dispName Name, which should be displayed.
 * @param insertIdCallback Function, called after query execution.
 */
void History::addNewMessage(const ChatId& chatId, const QString& message, const ToxPk& sender,
                            const QDateTime& time, bool isDelivered, ExtensionSet extensionSet,
                            QString dispName, const std::function<void(RowId)>& insertIdCallback,
                            const QByteArray& msgV3Id, const FirstHandMark& firstHand,
                            const QDateTime& sentAt)
{
    if (historyAccessBlocked()) {
        return;
    }

    db->execLater(generateNewTextMessageQueries(chatId, message, sender, time, isDelivered,
                                                extensionSet, dispName, insertIdCallback, msgV3Id,
                                                firstHand, sentAt));
}

void History::setFileFinished(const QByteArray& fileId, bool success, const QString& filePath,
                              const QByteArray& fileHash)
{
    if (historyAccessBlocked()) {
        return;
    }

    // KHANDAQ (parity GRP-06): its row went with the history.
    if (clearedFiles.contains(fileId)) {
        return;
    }
    auto& fileInfo = fileInfos[fileId];
    // A file its sender deleted keeps its place erased (eraseFileEntry).
    const QString shownPath = erasedFiles.contains(fileId) ? QString() : filePath;
    if (fileInfo.fileId.get() == -1) {
        // Its row is not in yet, as for a group file that arrives whole: onFileInserted ends it.
        fileInfo.finished = true;
        fileInfo.success = success;
        fileInfo.filePath = shownPath;
        fileInfo.fileHash = fileHash;
        return;
    }

    db->execLater(generateFileFinished(fileInfo.fileId, success, shownPath, fileHash));
    fileInfos.remove(fileId);
}

/**
 * @brief Saves one of our messages that has not reached the person yet: its history row, marked as
 * pending, and its row in the outgoing queue, in one transaction.
 * @param outboxId The id reserved for it with Outbox::reserveId().
 */
void History::addNewOutgoingMessage(const ChatId& chatId, const QString& message,
                                    const ToxPk& sender, const QDateTime& time,
                                    ExtensionSet extensions, const QString& dispName,
                                    qint64 outboxId, const QByteArray& msgV3Id)
{
    if (historyAccessBlocked()) {
        return;
    }

    auto queries = generateNewTextMessageQueries(chatId, message, sender, time, false, extensions,
                                                 dispName, {}, msgV3Id, FirstHandMark());
    queries += Outbox::linkedInsertQuery(outboxId, chatId, message, time, extensions, msgV3Id);
    db->execLater(queries);
}

/**
 * @brief The outgoing queue, kept whether the history is on or off.
 * @return Null when the database could not be opened.
 */
Outbox* History::getOutbox()
{
    return isValid() ? outbox.get() : nullptr;
}

AutoDeleteBook* History::getAutoDeleteBook()
{
    return isValid() ? autoDeleteBook.get() : nullptr;
}

/**
 * @brief The saved messages, kept whether the history is on or off.
 * @return Null when the database could not be opened.
 */
SavedNotes* History::getSavedNotes()
{
    return isValid() ? savedNotes.get() : nullptr;
}

size_t History::getNumMessagesForChat(const ChatId& chatId)
{
    if (historyAccessBlocked()) {
        return 0;
    }

    return getNumMessagesForChatBeforeDate(chatId, QDateTime());
}

size_t History::getNumMessagesForChatBeforeDate(const ChatId& chatId, const QDateTime& date)
{
    if (historyAccessBlocked()) {
        return 0;
    }

    QString queryText = QString("SELECT COUNT(history.id) "
                                "FROM history "
                                "JOIN chats ON chat_id = chats.id "
                                "WHERE chats.uuid = ?");

    if (date.isNull()) {
        queryText += ";";
    } else {
        queryText += QString(" AND timestamp < %1;").arg(date.toMSecsSinceEpoch());
    }

    size_t numMessages = 0;
    auto rowCallback = [&numMessages](const QVector<QVariant>& row) {
        numMessages = row[0].toLongLong();
    };

    db->execNow({queryText, {chatId.getByteArray()}, rowCallback});

    return numMessages;
}

QList<History::HistMessage> History::getMessagesForChat(const ChatId& chatId, size_t firstIdx,
                                                          size_t lastIdx)
{
    if (historyAccessBlocked()) {
        return {};
    }

    QList<HistMessage> messages;

    auto rowCallback = [&chatId, &messages](const QVector<QVariant>& row) {
        // If the select statement is changed please update these constants
        constexpr auto messageOffset = 6;
        constexpr auto fileOffset = 7;
        constexpr auto senderOffset = 13;
        constexpr auto systemOffset = 15;
        constexpr auto msgV3Offset = 20;
        constexpr auto fileHashOffset = 21;
        constexpr auto sentAtOffset = 22;
        constexpr auto fileSentAtOffset = 23;

        auto it = row.begin();

        const auto id = RowId{(*it++).toLongLong()};
        const auto messageType = (*it++).toString();
        const auto timestamp = QDateTime::fromMSecsSinceEpoch((*it++).toLongLong());
        const auto isPending = !(*it++).isNull();
        // If NULL this should just reutrn 0 which is an empty extension set, good enough for now
        const auto requiredExtensions = ExtensionSet((*it++).toLongLong());
        const auto isBroken = !(*it++).isNull();
        const auto messageState = getMessageState(isPending, isBroken);

        // Intentionally arrange query so message types are at the end so we don't have to think
        // about the iterator jumping around after handling the different types.
        assert(messageType.size() == 1);
        switch (messageType[0].toLatin1()) {
        case 'T': {
            it = std::next(row.begin(), messageOffset);
            // An empty text reads as null: a message its author deleted (setMessageText), which
            // the conversation leaves out.
            const auto messageContent = (*it++).toString();
            it = std::next(row.begin(), senderOffset);
            const auto senderKey = ToxPk{(*it++).toByteArray()};
            const auto senderName = QString::fromUtf8((*it++).toByteArray().replace('\0', ""));
            HistMessage text(id, messageState, requiredExtensions, timestamp, chatId.clone(),
                             senderName, senderKey, messageContent);
            text.msgV3Id = row[msgV3Offset].toByteArray();
            // KHANDAQ (inbox #198): when it says it was sent; a text kept before schema 21 has none.
            if (!row[sentAtOffset].isNull()) {
                text.sentAt = QDateTime::fromMSecsSinceEpoch(row[sentAtOffset].toLongLong());
            }
            messages += text;
            break;
        }
        case 'F': {
            it = std::next(row.begin(), fileOffset);
            assert(!it->isNull());
            const auto fileKind = TOX_FILE_KIND_DATA;
            const auto resumeFileId = (*it++).toByteArray();
            const auto fileName = (*it++).toString();
            const auto filePath = (*it++).toString();
            const auto filesize = (*it++).toLongLong();
            const auto direction = static_cast<ToxFile::FileDirection>((*it++).toLongLong());
            const auto status = static_cast<ToxFile::FileStatus>((*it++).toLongLong());

            ToxFile file(0, 0, fileName, filePath, filesize, direction);
            file.fileKind = fileKind;
            file.resumeFileId = resumeFileId;
            file.status = status;
            // KHANDAQ (0.2.57): a row keeps no word of who stopped a file of theirs: one that ended
            // cancelled counts as refused here, so an offer of it again waits for the person after
            // a restart too (ToxFile::refusedHere). One its sender stopped waits all the same.
            file.refusedHere = direction == ToxFile::RECEIVING && status == ToxFile::CANCELED;
            file.stamp = stampOfRecord(row[fileHashOffset].toByteArray());
            // KHANDAQ (15.12.2026): the person chose where it goes (ToxFile::placeChosen).
            const QByteArray record = row[fileHashOffset].toByteArray();
            file.placeChosen =
                record.size() == stampRecordSize && record.startsWith(placeChosenStampMark);
            // KHANDAQ (05.12.2026, K-01): another member relayed it, nothing proved its author.
            file.authorUnconfirmed = row[fileHashOffset].toByteArray() == unconfirmedFileRecord();
            // KHANDAQ (GRP-24, schema 22): when a file of a member says it was sent; a file kept
            // before has none.
            if (!row[fileSentAtOffset].isNull()) {
                file.sentTime = QDateTime::fromMSecsSinceEpoch(row[fileSentAtOffset].toLongLong());
            }

            it = std::next(row.begin(), senderOffset);
            const auto senderKey = ToxPk{(*it++).toByteArray()};
            const auto senderName = QString::fromUtf8((*it++).toByteArray().replace('\0', ""));
            messages += HistMessage(id, messageState, timestamp, chatId.clone(), senderName,
                                    senderKey, file);
            break;
        }
        default:
        case 'S':
            it = std::next(row.begin(), systemOffset);
            assert(!it->isNull());
            SystemMessage systemMessage;
            systemMessage.messageType = static_cast<SystemMessageType>((*it++).toLongLong());
            systemMessage.timestamp = timestamp;

            auto argEnd = std::next(it, systemMessage.args.size());
            std::transform(it, argEnd, systemMessage.args.begin(), [](const QVariant& arg) {
                return QString::fromUtf8(arg.toByteArray().replace('\0', ""));
            });
            it = argEnd;

            messages += HistMessage(id, timestamp, chatId.clone(), systemMessage);
            break;
        }
    };

    // Don't forget to update the rowCallback if you change the selected columns!
    QString queryString =
        QStringLiteral(
            "SELECT history.id, history.message_type, history.timestamp, faux_offline_pending.id, "
            "    faux_offline_pending.required_extensions, broken_messages.id, text_messages.message, "
            "    file_restart_id, file_name, file_path, file_size, file_transfers.direction, "
            "    file_state, authors.public_key as sender_key, aliases.display_name, "
            "    system_messages.system_message_type, system_messages.arg1, system_messages.arg2, "
            "    system_messages.arg3, system_messages.arg4, text_messages.msgv3_id, "
            "    file_transfers.file_hash, text_messages.sent_at, file_transfers.sent_at "
            "FROM history "
            "LEFT JOIN text_messages ON history.id = text_messages.id "
            "LEFT JOIN file_transfers ON history.id = file_transfers.id "
            "LEFT JOIN system_messages ON system_messages.id == history.id "
            "LEFT JOIN aliases ON text_messages.sender_alias = aliases.id OR "
            "file_transfers.sender_alias = aliases.id "
            "LEFT JOIN authors ON aliases.owner = authors.id "
            "LEFT JOIN faux_offline_pending ON faux_offline_pending.id = history.id "
            "LEFT JOIN broken_messages ON broken_messages.id = history.id "
            "WHERE history.chat_id = ");
    QVector<QByteArray> boundParams;
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(
            " LIMIT %1 OFFSET %2;")
            .arg(lastIdx - firstIdx)
            .arg(firstIdx);
    db->execNow({queryString, boundParams, rowCallback});

    return messages;
}

QList<History::HistMessage> History::getUndeliveredMessagesForChat(const ChatId& chatId)
{
    if (historyAccessBlocked()) {
        return {};
    }

    QList<History::HistMessage> ret;
    auto rowCallback = [&chatId, &ret](const QVector<QVariant>& row) {
        auto it = row.begin();
        // dispName and message could have null bytes, QString::fromUtf8
        // truncates on null bytes so we strip them
        auto id = RowId{(*it++).toLongLong()};
        auto timestamp = QDateTime::fromMSecsSinceEpoch((*it++).toLongLong());
        auto isPending = !(*it++).isNull();
        auto extensionSet = ExtensionSet((*it++).toLongLong());
        auto isBroken = !(*it++).isNull();
        auto messageContent = (*it++).toString();
        auto senderKey = ToxPk{(*it++).toByteArray()};
        auto displayName = QString::fromUtf8((*it++).toByteArray().replace('\0', ""));

        MessageState messageState = getMessageState(isPending, isBroken);

        ret += {id,          messageState, extensionSet,  timestamp, chatId.clone(),
                displayName, senderKey,    messageContent};
    };

    QString queryString =
        QStringLiteral(
            "SELECT history.id, history.timestamp, faux_offline_pending.id, "
            "    faux_offline_pending.required_extensions, broken_messages.id, text_messages.message, "
            "    authors.public_key as sender_key, aliases.display_name "
            "FROM history "
            "JOIN text_messages ON history.id = text_messages.id "
            "JOIN aliases ON text_messages.sender_alias = aliases.id "
            "JOIN authors ON aliases.owner = authors.id "
            "JOIN faux_offline_pending ON faux_offline_pending.id = history.id "
            "LEFT JOIN broken_messages ON broken_messages.id = history.id "
            "WHERE history.chat_id = ");
    QVector<QByteArray> boundParams;
    addChatIdSubQuery(queryString, boundParams, chatId);
    // In the order they were written: they are sent again in it.
    queryString += QStringLiteral(" AND history.message_type = 'T' ORDER BY history.id;");
    db->execNow({queryString, boundParams, rowCallback});

    return ret;
}

/**
 * @brief Search phrase in chat messages
 * @param chatId Chat ID
 * @param from a date message where need to start a search
 * @param phrase what need to find
 * @param parameter for search
 * @return date of the message where the phrase was found
 */
QDateTime History::getDateWhereFindPhrase(const ChatId& chatId, const QDateTime& from,
                                          QString phrase, const ParameterSearch& parameter)
{
    if (historyAccessBlocked()) {
        return QDateTime();
    }

    QDateTime result;
    auto rowCallback = [&result](const QVector<QVariant>& row) {
        result = QDateTime::fromMSecsSinceEpoch(row[0].toLongLong());
    };

    phrase.replace("'", "''");

    QString message;

    switch (parameter.filter) {
    case FilterSearch::Register:
        message = QStringLiteral("text_messages.message LIKE '%%1%'").arg(phrase);
        break;
    case FilterSearch::WordsOnly:
        message = QStringLiteral("text_messages.message REGEXP '%1'")
                      .arg(SearchExtraFunctions::generateFilterWordsOnly(phrase).toLower());
        break;
    case FilterSearch::RegisterAndWordsOnly:
        message = QStringLiteral("REGEXPSENSITIVE(text_messages.message, '%1')")
                      .arg(SearchExtraFunctions::generateFilterWordsOnly(phrase));
        break;
    case FilterSearch::Regular:
        message = QStringLiteral("text_messages.message REGEXP '%1'").arg(phrase);
        break;
    case FilterSearch::RegisterAndRegular:
        message = QStringLiteral("REGEXPSENSITIVE(text_messages.message '%1')").arg(phrase);
        break;
    default:
        message = QStringLiteral("LOWER(text_messages.message) LIKE '%%1%'").arg(phrase.toLower());
        break;
    }

    QDateTime date = from;

    if (!date.isValid()) {
        date = QDateTime::currentDateTime();
    }

    if (parameter.period == PeriodSearch::AfterDate || parameter.period == PeriodSearch::BeforeDate) {

#if (QT_VERSION >= QT_VERSION_CHECK(5, 15, 0))
        date = parameter.date.startOfDay();
#else
        date = QDateTime(parameter.date);
#endif
    }

    QString period;
    switch (parameter.period) {
    case PeriodSearch::WithTheFirst:
        period = QStringLiteral("ORDER BY timestamp ASC LIMIT 1;");
        break;
    case PeriodSearch::AfterDate:
        period = QStringLiteral("AND timestamp > '%1' ORDER BY timestamp ASC LIMIT 1;")
                     .arg(date.toMSecsSinceEpoch());
        break;
    case PeriodSearch::BeforeDate:
        period = QStringLiteral("AND timestamp < '%1' ORDER BY timestamp DESC LIMIT 1;")
                     .arg(date.toMSecsSinceEpoch());
        break;
    default:
        period = QStringLiteral("AND timestamp < '%1' ORDER BY timestamp DESC LIMIT 1;")
                     .arg(date.toMSecsSinceEpoch());
        break;
    }

    auto query = RawDatabase::Query(
        QStringLiteral("SELECT timestamp "
                       "FROM history "
                       "JOIN chats ON chat_id = chats.id "
                       "JOIN text_messages ON history.id = text_messages.id "
                       "WHERE chats.uuid = ? "
                       "AND %1 "
                       "%2")
            .arg(message)
            .arg(period),
            {chatId.getByteArray()},
            rowCallback);

    db->execNow(query);

    return result;
}

/**
 * @brief Gets date boundaries in conversation with friendPk. History doesn't model conversation indexes,
 * but we can count messages between us and friendPk to effectively give us an index. This function
 * returns how many messages have happened between us <-> friendPk each time the date changes
 * @param[in] chatId ChatId of conversation to retrieve
 * @param[in] from Start date to look from
 * @param[in] maxNum Maximum number of date boundaries to retrieve
 * @note This API may seem a little strange, why not use QDate from and QDate to? The intent is to
 * have an API that can be used to get the first item after a date (for search) and to get a list
 * of date changes (for loadHistory). We could write two separate queries but the query is fairly
 * intricate compared to our other ones so reducing duplication of it is preferable.
 */
QList<History::DateIdx> History::getNumMessagesForChatBeforeDateBoundaries(const ChatId& chatId,
                                                                             const QDate& from,
                                                                             size_t maxNum)
{
    if (historyAccessBlocked()) {
        return {};
    }

    QList<DateIdx> dateIdxs;
    auto rowCallback = [&dateIdxs](const QVector<QVariant>& row) {
        DateIdx dateIdx;
        dateIdx.numMessagesIn = row[0].toLongLong();
        dateIdx.date =
            QDateTime::fromMSecsSinceEpoch(row[1].toLongLong() * 24 * 60 * 60 * 1000).date();
        dateIdxs.append(dateIdx);
    };

    // No guarantee that this is the most efficient way to do this...
    // We want to count messages that happened for a friend before a
    // certain date. We do this by re-joining our table a second time
    // but this time with the only filter being that our id is less than
    // the ID of the corresponding row in the table that is grouped by day
    auto countMessagesForFriend =
        QStringLiteral("SELECT COUNT(*) - 1 " // Count - 1 corresponds to 0 indexed message id for friend
                "FROM history countHistory "            // Import unfiltered table as countHistory
                "JOIN chats ON chat_id = chats.id " // link chat_id to chat.id
                "WHERE chats.uuid = ?"          // filter this conversation
                "AND countHistory.id <= history.id"); // and filter that our unfiltered table history id only has elements up to history.id

    auto limitString = (maxNum) ? QString("LIMIT %1").arg(maxNum) : QString("");

    auto query = RawDatabase::Query(QStringLiteral(
                        "SELECT (%1), (timestamp / 1000 / 60 / 60 / 24) AS day "
                               "FROM history "
                               "JOIN chats ON chat_id = chats.id "
                               "WHERE chats.uuid = ? "
                               "AND timestamp >= %2 "
                               "GROUP by day "
                               "%3;")
                           .arg(countMessagesForFriend)
#if (QT_VERSION >= QT_VERSION_CHECK(5, 15, 0))
                           .arg(QDateTime(from.startOfDay()).toMSecsSinceEpoch())
#else
                           .arg(QDateTime(from).toMSecsSinceEpoch())
#endif
                           .arg(limitString),
                           {chatId.getByteArray(), chatId.getByteArray()},
                           rowCallback);

    db->execNow(query);

    return dateIdxs;
}

QList<History::DatedEntry> History::getEntriesForChatDated(const ChatId& chatId,
                                                           const QDateTime& from,
                                                           const QDateTime& to, size_t count)
{
    // KHANDAQ (GRP-24): a file of a member by the moment it is shown at, when it says it was sent,
    // never later than it came (ChatLogFile's shownTime): the head of a reply names it so. The
    // rows stay in their order, by when they came (entriesAmongFirst), as the search reads them.
    return entriesAmongFirst(chatId, count,
                             QStringLiteral("AND (CASE WHEN file_transfers.sent_at > 0 "
                                            "AND file_transfers.sent_at < history.timestamp "
                                            "THEN file_transfers.sent_at ELSE history.timestamp END) "
                                            "BETWEEN %1 AND %2 ")
                                 .arg(from.toMSecsSinceEpoch())
                                 .arg(to.toMSecsSinceEpoch()));
}

QList<History::DatedEntry> History::getEntriesAmongFirst(const ChatId& chatId, size_t count)
{
    return entriesAmongFirst(chatId, count, QString());
}

QList<History::DatedEntry> History::entriesAmongFirst(const ChatId& chatId, size_t count,
                                                      const QString& timeClause)
{
    if (historyAccessBlocked() || count == 0) {
        return {};
    }

    QList<DatedEntry> entries;
    auto rowCallback = [&entries](const QVector<QVariant>& row) {
        DatedEntry entry;
        entry.id = RowId{row[0].toLongLong()};
        entry.file = row[1].toString() == QStringLiteral("F");
        entry.timestamp = QDateTime::fromMSecsSinceEpoch(row[2].toLongLong());
        entry.text = row[3].toString();
        entry.fileName = row[4].toString();
        entry.filePath = row[5].toString();
        entry.direction = static_cast<ToxFile::FileDirection>(row[6].toLongLong());
        entry.sender = ToxPk{row[7].toByteArray()};
        entry.dispName = QString::fromUtf8(row[8].toByteArray().replace('\0', ""));
        entry.fileId = row[9].toByteArray();
        entry.msgV3Id = row[10].toByteArray();
        entry.fileAuthorUnconfirmed =
            entry.file && row[11].toByteArray() == unconfirmedFileRecord();
        // KHANDAQ (GRP-24, schema 22): a file of a member when it says it was sent.
        if (entry.file && !row[12].isNull()) {
            entry.fileSentAt = QDateTime::fromMSecsSinceEpoch(row[12].toLongLong());
        }
        entries += entry;
    };

    // The rows up to the one at count - 1, by their order in the chat (getMessagesForChat).
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
        "SELECT history.id, history.message_type, history.timestamp, text_messages.message, "
        "    file_name, file_path, file_transfers.direction, authors.public_key, "
        "    aliases.display_name, file_restart_id, text_messages.msgv3_id, "
        "    file_transfers.file_hash, file_transfers.sent_at "
        "FROM history "
        "LEFT JOIN text_messages ON history.id = text_messages.id "
        "LEFT JOIN file_transfers ON history.id = file_transfers.id "
        "LEFT JOIN aliases ON text_messages.sender_alias = aliases.id OR "
        "file_transfers.sender_alias = aliases.id "
        "LEFT JOIN authors ON aliases.owner = authors.id "
        "WHERE history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND history.message_type IN ('T', 'F') ") + timeClause
                   + QStringLiteral("AND history.id <= (SELECT id FROM history WHERE chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString +=
        QStringLiteral(" ORDER BY id LIMIT 1 OFFSET %1) ORDER BY history.id;").arg(count - 1);
    db->execNow({queryString, boundParams, rowCallback});

    return entries;
}

QVector<Air::Attachment> History::getAttachments(const ChatId& chatId,
                                                 const Air::AttachmentPlace& place, int count,
                                                 bool byTime, bool* failed)
{
    if (historyAccessBlocked() || count <= 0) {
        return {};
    }

    QVector<Air::Attachment> attachments;
    auto rowCallback = [&attachments](const QVector<QVariant>& row) {
        const auto nameOf = [](const QVariant& value) {
            return QString::fromUtf8(value.toByteArray().replace('\0', ""));
        };
        ToxFile file(0, 0, nameOf(row[2]), nameOf(row[3]), row[4].toULongLong(),
                     static_cast<ToxFile::FileDirection>(row[5].toLongLong()));
        file.status = static_cast<ToxFile::FileStatus>(row[6].toLongLong());
        // KHANDAQ (GRP-24, schema 22): when a file of a member says it was sent, which its line
        // says.
        if (!row[8].isNull()) {
            file.sentTime = QDateTime::fromMSecsSinceEpoch(row[8].toLongLong());
        }
        // KHANDAQ (MED-29): its id (a circle, an album, its entry) and its refusal here, as the
        // log reads them (getMessagesForChat).
        file.resumeFileId = row[9].toByteArray();
        file.refusedHere = file.direction == ToxFile::RECEIVING && file.status == ToxFile::CANCELED;
        attachments.append(Air::attachmentOf(row[0].toLongLong(), row[1].toLongLong(),
                                             ToxPk{row[7].toByteArray()}.toString(), file,
                                             nameOf(row[10])));
    };

    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
        "SELECT history.id, history.timestamp, file_transfers.file_name, "
        "    file_transfers.file_path, file_transfers.file_size, file_transfers.direction, "
        "    file_transfers.file_state, authors.public_key, file_transfers.sent_at, "
        "    file_transfers.file_restart_id, aliases.display_name "
        "FROM history "
        "JOIN file_transfers ON file_transfers.id = history.id "
        "JOIN aliases ON aliases.id = file_transfers.sender_alias "
        "JOIN authors ON authors.id = aliases.owner "
        "WHERE history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    // An erased file keeps its row without a name (eraseFileEntry).
    queryString += QStringLiteral(" AND length(file_transfers.file_name) > 0 ");
    if (byTime) {
        queryString += QStringLiteral("AND (history.timestamp < %1 "
                                      "OR (history.timestamp = %1 AND history.id < %2)) "
                                      "ORDER BY history.timestamp DESC, history.id DESC LIMIT %3;")
                           .arg(place.timeMs)
                           .arg(place.order)
                           .arg(count);
    } else {
        queryString += QStringLiteral("AND history.id < %1 ORDER BY history.id DESC LIMIT %2;")
                           .arg(place.order)
                           .arg(count);
    }
    if (!db->execNow({queryString, boundParams, rowCallback})) {
        qWarning() << "The files of a chat could not be read";
        if (failed) {
            *failed = true;
        }
        return {};
    }

    return attachments;
}

size_t History::getIndexInChat(const ChatId& chatId, RowId id)
{
    if (historyAccessBlocked()) {
        return 0;
    }

    size_t index = 0;
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("SELECT COUNT(id) FROM history WHERE chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND id < %1;").arg(id.get());
    db->execNow({queryString, boundParams, [&index](const QVector<QVariant>& row) {
                     index = static_cast<size_t>(row[0].toLongLong());
                 }});
    return index;
}

qint64 History::getNewestTimeAmongFirst(const ChatId& chatId, size_t count)
{
    if (historyAccessBlocked() || count == 0) {
        return 0;
    }

    qint64 newest = 0;
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("SELECT MAX(timestamp) FROM "
                                         "(SELECT timestamp FROM history WHERE chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY id LIMIT %1);").arg(count);
    db->execNow({queryString, boundParams,
                 [&newest](const QVector<QVariant>& row) { newest = row[0].toLongLong(); }});
    return newest;
}

/**
 * @brief Marks a message as delivered.
 * Removing message from the faux-offline pending messages list.
 *
 * @param id Message ID.
 */
void History::markAsDelivered(RowId messageId)
{
    if (historyAccessBlocked()) {
        return;
    }

    db->execLater(QString("DELETE FROM faux_offline_pending WHERE id=%1;").arg(messageId.get()));
}

/**
* @brief Determines if history access should be blocked
* @return True if history should not be accessed
*/
bool History::historyAccessBlocked()
{
    if (!settings.getEnableLogging()) {
        assert(false);
        qCritical() << "Blocked history access while history is disabled";
        return true;
    }

    if (!isValid()) {
        return true;
    }

    return false;
}

void History::setMessageText(const ChatId& chatId, const ToxPk& author, const QDateTime& time,
                             const QString& current, const QString& text)
{
    if (historyAccessBlocked()) {
        return;
    }

    QVector<QByteArray> boundParams;
    boundParams += text.toUtf8();
    QString queryString = QStringLiteral("UPDATE text_messages SET message = ? WHERE id = ("
                                         "SELECT history.id FROM history "
                                         "JOIN text_messages ON text_messages.id = history.id "
                                         "JOIN aliases ON text_messages.sender_alias = aliases.id "
                                         "WHERE history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(" AND history.timestamp = %1 AND text_messages.message = ? "
                                  "ORDER BY history.id DESC LIMIT 1);")
                       .arg(time.toMSecsSinceEpoch());
    boundParams += current.toUtf8();
    QVector<RawDatabase::Query> queries{RawDatabase::Query(queryString, boundParams)};
    // KHANDAQ (inbox #137, 04.12.2026): a text erased is served to nobody: its first-hand mark
    // goes, as those of the texts of the chat erased before.
    if (text.isEmpty()) {
        boundParams.clear();
        queryString = QStringLiteral(
            "DELETE FROM first_hand_marks WHERE id IN (SELECT text_messages.id FROM text_messages "
            "JOIN history ON history.id = text_messages.id "
            "WHERE LENGTH(text_messages.message) = 0 AND history.chat_id = ");
        addChatIdSubQuery(queryString, boundParams, chatId);
        queryString += QStringLiteral(");");
        queries += RawDatabase::Query(queryString, boundParams);
    }
    db->execLater(queries);
}

void History::setGroupTextWritten(const ChatId& chatId, const ToxPk& author,
                                  const QByteArray& messageId, qint64 writtenMs)
{
    if (historyAccessBlocked() || author.isEmpty() || messageId.size() != 4 || writtenMs <= 0) {
        return;
    }
    // The newest text of the chat its author's peer handed over live with that id: only such a
    // row keeps a first-hand mark of theirs (ChatHistory::liveMark), a relayed one none.
    QVector<QByteArray> boundParams{author.getByteArray(), messageId};
    QString queryString =
        QStringLiteral("UPDATE text_messages SET sent_at = %1 WHERE id = ("
                       "SELECT history.id FROM history "
                       "JOIN text_messages ON text_messages.id = history.id "
                       "JOIN first_hand_marks ON first_hand_marks.id = history.id "
                       "WHERE first_hand_marks.own = 0 AND first_hand_marks.author = ? "
                       "AND first_hand_marks.message_id = ? AND text_messages.sent_at IS NULL "
                       "AND history.message_type = 'T' AND history.chat_id = ")
            .arg(writtenMs);
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY history.id DESC LIMIT 1);");
    db->execLater(RawDatabase::Query(queryString, boundParams));
}

void History::reopenFileMessage(const ChatId& chatId, const QByteArray& fileId,
                                ToxFile::FileDirection direction)
{
    // A row this run inserted and that has not ended is still known to it.
    if (historyAccessBlocked() || fileInfos.contains(fileId) || erasedFiles.contains(fileId)) {
        return;
    }
    QVector<QByteArray> boundParams{fileId};
    QString queryString = QStringLiteral("SELECT file_transfers.id FROM file_transfers "
                                         "JOIN history ON history.id = file_transfers.id "
                                         "WHERE file_transfers.file_restart_id = ? "
                                         "AND file_transfers.direction = %1 AND history.chat_id = ")
                              .arg(static_cast<int>(direction));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY file_transfers.id DESC LIMIT 1;");
    RowId found{-1};
    db->execNow({queryString, boundParams,
                 [&found](const QVector<QVariant>& row) { found = RowId{row[0].toLongLong()}; }});
    if (found.get() != -1) {
        fileInfos[fileId].fileId = found;
    }
}

void History::setFileUnderway(const ChatId& chatId, const QByteArray& fileId,
                              const QString& filePath, const ToxFile::Stamp& stamp,
                              bool placeChosen)
{
    if (historyAccessBlocked() || erasedFiles.contains(fileId)) {
        return;
    }
    // By the id rather than the row: the row of a new file may not be in yet, and the queue of the
    // database runs this after the insert.
    QVector<QByteArray> boundParams{filePath.toUtf8(), stampRecord(stamp, placeChosen), fileId};
    QString queryString =
        QStringLiteral("UPDATE file_transfers SET file_state = %1, file_path = ?, file_hash = ? "
                       "WHERE id = (SELECT max(file_transfers.id) FROM file_transfers "
                       "JOIN history ON history.id = file_transfers.id "
                       "WHERE file_transfers.file_restart_id = ? "
                       "AND file_transfers.direction = %2 AND history.chat_id = ")
            .arg(static_cast<int>(ToxFile::BROKEN))
            .arg(static_cast<int>(ToxFile::RECEIVING));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(");");
    db->execLater(RawDatabase::Query(queryString, boundParams));
}

void History::setGroupFileState(const ChatId& chatId, const QByteArray& fileId,
                                ToxFile::FileStatus state, ToxFile::FileDirection direction)
{
    if (historyAccessBlocked() || erasedFiles.contains(fileId)) {
        return;
    }
    // By the id rather than the row, as setFileUnderway: the queue runs this after the insert.
    QVector<QByteArray> boundParams{fileId};
    QString queryString =
        QStringLiteral("UPDATE file_transfers SET file_state = %1 "
                       "WHERE id = (SELECT max(file_transfers.id) FROM file_transfers "
                       "JOIN history ON history.id = file_transfers.id "
                       "WHERE file_transfers.file_restart_id = ? "
                       "AND file_transfers.direction = %2 AND history.chat_id = ")
            .arg(static_cast<int>(state))
            .arg(static_cast<int>(direction));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(");");
    db->execLater(RawDatabase::Query(queryString, boundParams));
}

QVector<History::SentFile> History::waitingSentFiles(const ChatId& chatId)
{
    QVector<SentFile> waiting;
    if (historyAccessBlocked()) {
        return waiting;
    }
    QVector<QByteArray> boundParams;
    QString queryString =
        QStringLiteral("SELECT file_transfers.file_restart_id, file_transfers.file_name, "
                       "file_transfers.file_path, file_transfers.file_size, history.timestamp "
                       "FROM file_transfers JOIN history ON history.id = file_transfers.id "
                       "WHERE file_transfers.direction = %1 AND file_transfers.file_state = %2 "
                       "AND history.chat_id = ")
            .arg(static_cast<int>(ToxFile::SENDING))
            .arg(static_cast<int>(ToxFile::PAUSED));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY file_transfers.id;");
    db->execNow({queryString, boundParams, [&waiting](const QVector<QVariant>& row) {
                     SentFile sent;
                     sent.fileId = row[0].toByteArray();
                     sent.fileName = QString::fromUtf8(row[1].toByteArray().replace('\0', ""));
                     sent.filePath = QString::fromUtf8(row[2].toByteArray().replace('\0', ""));
                     sent.size = row[3].toLongLong();
                     sent.sentMs = row[4].toLongLong();
                     waiting.append(sent);
                 }});
    // One its sender deleted, or whose conversation was cleared, in this run is not there to go.
    waiting.erase(std::remove_if(waiting.begin(), waiting.end(),
                                 [this](const SentFile& sent) {
                                     return sent.fileId.isEmpty()
                                            || erasedFiles.contains(sent.fileId)
                                            || clearedFiles.contains(sent.fileId);
                                 }),
                  waiting.end());
    return waiting;
}

bool History::laterFileGoesTo(const ChatId& chatId, const QByteArray& fileId,
                              const QString& filePath)
{
    if (historyAccessBlocked() || filePath.isEmpty()) {
        return false;
    }
    QVector<QByteArray> boundParams{filePath.toUtf8(), fileId};
    QString queryString =
        QStringLiteral("SELECT 1 FROM file_transfers WHERE direction = %1 AND file_path = ? "
                       "AND id > (SELECT max(file_transfers.id) FROM file_transfers "
                       "JOIN history ON history.id = file_transfers.id "
                       "WHERE file_transfers.file_restart_id = ? "
                       "AND file_transfers.direction = %1 AND history.chat_id = ")
            .arg(static_cast<int>(ToxFile::RECEIVING));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(") LIMIT 1;");
    bool found = false;
    db->execNow({queryString, boundParams, [&found](const QVector<QVariant>&) { found = true; }});
    return found;
}

History::SentFile History::sentFile(const ChatId& chatId, const QByteArray& fileId)
{
    SentFile sent;
    if (historyAccessBlocked() || fileId.isEmpty() || erasedFiles.contains(fileId)) {
        return sent;
    }
    QVector<QByteArray> boundParams{fileId};
    QString queryString =
        QStringLiteral("SELECT file_transfers.file_name, file_transfers.file_path, "
                       "file_transfers.file_size, history.timestamp FROM file_transfers "
                       "JOIN history ON history.id = file_transfers.id "
                       "WHERE file_transfers.file_restart_id = ? "
                       "AND file_transfers.direction = %1 AND history.chat_id = ")
            .arg(static_cast<int>(ToxFile::SENDING));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY file_transfers.id DESC LIMIT 1;");
    db->execNow({queryString, boundParams, [&sent](const QVector<QVariant>& row) {
                     sent.fileName = QString::fromUtf8(row[0].toByteArray().replace('\0', ""));
                     sent.filePath = QString::fromUtf8(row[1].toByteArray().replace('\0', ""));
                     sent.size = row[2].toLongLong();
                     sent.sentMs = row[3].toLongLong();
                 }});
    return sent;
}

bool History::keepsFileElsewhere(const QString& filePath, const ChatId& chatId,
                                 const QByteArray& fileId)
{
    if (historyAccessBlocked() || filePath.isEmpty()) {
        return false;
    }
    QVector<QByteArray> boundParams{filePath.toUtf8(), fileId};
    QString queryString = QStringLiteral("SELECT 1 FROM file_transfers "
                                         "JOIN history ON history.id = file_transfers.id "
                                         "WHERE file_transfers.file_path = ? "
                                         "AND length(file_transfers.file_name) > 0 "
                                         "AND NOT (file_transfers.file_restart_id = ? "
                                         "AND history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(") LIMIT 1;");
    bool found = false;
    db->execNow({queryString, boundParams, [&found](const QVector<QVariant>&) { found = true; }});
    return found;
}

QVector<History::ChatFile> History::chatFiles(const ChatId& chatId)
{
    QVector<ChatFile> files;
    if (historyAccessBlocked()) {
        return files;
    }
    QVector<QByteArray> boundParams;
    QString queryString =
        QStringLiteral("SELECT file_transfers.file_restart_id, file_transfers.direction, "
                       "file_transfers.file_path, file_transfers.file_hash FROM file_transfers "
                       "JOIN history ON history.id = file_transfers.id WHERE history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(";");
    db->execNow({queryString, boundParams, [&files](const QVector<QVariant>& row) {
                     ChatFile file;
                     file.fileId = row[0].toByteArray();
                     file.direction = static_cast<ToxFile::FileDirection>(row[1].toInt());
                     file.filePath = QString::fromUtf8(row[2].toByteArray().replace('\0', ""));
                     const QByteArray record = row[3].toByteArray();
                     file.stamp = stampOfRecord(record);
                     file.placeChosen = record.size() == stampRecordSize
                                        && record.startsWith(placeChosenStampMark);
                     files.append(file);
                 }});
    return files;
}

bool History::hasReceivedFile(const ChatId& chatId, const ToxPk& author, const QByteArray& fileId)
{
    if (historyAccessBlocked() || author.isEmpty() || fileId.isEmpty()) {
        return false;
    }
    QVector<QByteArray> boundParams{fileId};
    QString queryString = QStringLiteral("SELECT 1 FROM file_transfers "
                                         "JOIN history ON history.id = file_transfers.id "
                                         "WHERE file_transfers.file_restart_id = ? "
                                         "AND file_transfers.direction = %1 AND history.chat_id = ")
                              .arg(static_cast<int>(ToxFile::RECEIVING));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND file_transfers.sender_alias IN "
                                  "(SELECT id FROM aliases WHERE owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(") LIMIT 1;");
    bool found = false;
    db->execNow({queryString, boundParams, [&found](const QVector<QVariant>&) { found = true; }});
    return found;
}

ToxPk History::receivedFileSender(const ChatId& chatId, const QByteArray& fileId)
{
    if (historyAccessBlocked() || fileId.isEmpty()) {
        return ToxPk();
    }
    QVector<QByteArray> boundParams{fileId};
    QString queryString = QStringLiteral("SELECT authors.public_key FROM file_transfers "
                                         "JOIN history ON history.id = file_transfers.id "
                                         "JOIN aliases ON aliases.id = file_transfers.sender_alias "
                                         "JOIN authors ON authors.id = aliases.owner "
                                         "WHERE file_transfers.file_restart_id = ? "
                                         "AND file_transfers.direction = %1 AND history.chat_id = ")
                              .arg(static_cast<int>(ToxFile::RECEIVING));
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY file_transfers.id DESC LIMIT 1;");
    QByteArray key;
    db->execNow({queryString, boundParams,
                 [&key](const QVector<QVariant>& row) { key = row.at(0).toByteArray(); }});
    return key.size() == ToxPk::size ? ToxPk(key) : ToxPk();
}

void History::eraseFileEntry(const ChatId& chatId, const QByteArray& fileId, const ToxPk& author)
{
    if (historyAccessBlocked()) {
        return;
    }

    if (author.isEmpty()) {
        erasedFiles.insert(fileId);
    }
    QVector<QByteArray> boundParams;
    boundParams += QByteArray();
    boundParams += QByteArray();
    boundParams += fileId;
    QString queryString = QStringLiteral("UPDATE file_transfers SET file_name = ?, file_path = ? "
                                         "WHERE file_restart_id = ? AND id IN "
                                         "(SELECT id FROM history WHERE chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(")");
    if (!author.isEmpty()) {
        queryString +=
            QStringLiteral(" AND sender_alias IN (SELECT id FROM aliases WHERE owner = ");
        addAuthorIdSubQuery(queryString, boundParams, author);
        queryString += QStringLiteral(")");
    }
    queryString += QStringLiteral(";");
    QVector<RawDatabase::Query> queries{RawDatabase::Query(queryString, boundParams)};
    // KHANDAQ (inbox #137, 04.12.2026): a file erased is served to nobody: the first-hand marks of
    // the files of the chat with this id whose names went, go.
    boundParams = {fileId};
    queryString = QStringLiteral(
        "DELETE FROM first_hand_marks WHERE id IN (SELECT file_transfers.id FROM file_transfers "
        "JOIN history ON history.id = file_transfers.id "
        "WHERE file_transfers.file_restart_id = ? AND LENGTH(file_transfers.file_name) = 0 "
        "AND history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(");");
    queries += RawDatabase::Query(queryString, boundParams);
    db->execLater(queries);
}

QVector<History::AnchoredItem> History::anchoredSince(const ChatId& chatId, qint64 sinceMs)
{
    QVector<AnchoredItem> items;
    if (historyAccessBlocked()) {
        return items;
    }
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
        "SELECT authors.public_key, history.timestamp, text_messages.msgv3_id, "
        "file_transfers.file_restart_id, text_messages.id IS NOT NULL FROM history "
        "LEFT JOIN text_messages ON text_messages.id = history.id "
        "LEFT JOIN file_transfers ON file_transfers.id = history.id "
        "JOIN aliases ON aliases.id = "
        "COALESCE(text_messages.sender_alias, file_transfers.sender_alias) "
        "JOIN authors ON authors.id = aliases.owner "
        "WHERE history.timestamp >= %1 "
        "AND ((text_messages.id IS NOT NULL AND length(text_messages.message) > 0) "
        "OR (file_transfers.id IS NOT NULL AND length(file_transfers.file_name) > 0)) "
        "AND history.chat_id = ")
                              .arg(sinceMs > 0 ? sinceMs : qint64{0});
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" ORDER BY history.id;");
    db->execNow({queryString, boundParams, [&items](const QVector<QVariant>& row) {
                     AnchoredItem item;
                     item.author = ToxPk(row[0].toByteArray());
                     item.timeMs = row[1].toLongLong();
                     const bool text = row[4].toBool();
                     item.kind = text ? 1 : 2;
                     item.anchor = text ? row[2].toByteArray() : row[3].toByteArray();
                     items.append(item);
                 }});
    return items;
}

void History::eraseTextAt(const ChatId& chatId, const ToxPk& author, const QDateTime& time)
{
    if (historyAccessBlocked()) {
        return;
    }
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("UPDATE text_messages SET message = X'' WHERE id IN ("
                                         "SELECT history.id FROM history "
                                         "JOIN text_messages ON text_messages.id = history.id "
                                         "JOIN aliases ON text_messages.sender_alias = aliases.id "
                                         "WHERE history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(" AND history.timestamp = %1);").arg(time.toMSecsSinceEpoch());
    QVector<RawDatabase::Query> queries{RawDatabase::Query(queryString, boundParams)};
    boundParams.clear();
    queryString = QStringLiteral(
        "DELETE FROM first_hand_marks WHERE id IN (SELECT text_messages.id FROM text_messages "
        "JOIN history ON history.id = text_messages.id "
        "WHERE LENGTH(text_messages.message) = 0 AND history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(");");
    queries += RawDatabase::Query(queryString, boundParams);
    db->execLater(queries);
}

bool History::keepsTextAt(const ChatId& chatId, const ToxPk& author, const QDateTime& time)
{
    if (historyAccessBlocked()) {
        return false;
    }
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("SELECT COUNT(*) FROM history "
                                         "JOIN text_messages ON text_messages.id = history.id "
                                         "JOIN aliases ON text_messages.sender_alias = aliases.id "
                                         "WHERE length(text_messages.message) > 0 "
                                         "AND history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(" AND history.timestamp = %1;").arg(time.toMSecsSinceEpoch());
    qint64 count = 0;
    db->execNow({queryString, boundParams,
                 [&count](const QVector<QVariant>& row) { count = row[0].toLongLong(); }});
    return count > 0;
}

bool History::keepsFile(const ChatId& chatId, const QByteArray& fileId)
{
    if (historyAccessBlocked() || fileId.isEmpty()) {
        return false;
    }
    QVector<QByteArray> boundParams{fileId};
    QString queryString = QStringLiteral("SELECT COUNT(*) FROM history "
                                         "JOIN file_transfers ON file_transfers.id = history.id "
                                         "WHERE file_transfers.file_restart_id = ? "
                                         "AND length(file_transfers.file_name) > 0 "
                                         "AND history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(";");
    qint64 count = 0;
    db->execNow({queryString, boundParams,
                 [&count](const QVector<QVariant>& row) { count = row[0].toLongLong(); }});
    return count > 0;
}

constexpr qint64 History::deletionKeepMs;

void History::addDeletion(const ChatId& chatId, const ToxPk& author,
                          Air::MessageEffect::Anchor anchor, const QByteArray& anchorId)
{
    if (historyAccessBlocked() || author.isEmpty() || anchorId.isEmpty()) {
        return;
    }
    loadDeletions();
    const int kind = anchorValue(anchor);
    QSet<QByteArray>& kept = deletions[chatId.getByteArray()];
    const QByteArray key = deletionKey(author.getByteArray(), kind, anchorId);
    if (kept.contains(key)) {
        return;
    }
    kept.insert(key);
    db->execLater(RawDatabase::Query(
        QStringLiteral(
            "INSERT OR IGNORE INTO deleted_messages "
            "(chat_uuid, author, anchor, anchor_id, deleted_at) VALUES (?, ?, %1, ?, %2);")
            .arg(kind)
            .arg(QDateTime::currentMSecsSinceEpoch()),
        {chatId.getByteArray(), author.getByteArray(), anchorId}));
}

void History::addDeletedTarget(const ChatId& chatId, const ToxPk& author, const QDateTime& time)
{
    const qint64 timeMs = time.isValid() ? time.toMSecsSinceEpoch() : 0;
    if (historyAccessBlocked() || author.isEmpty() || timeMs <= 0) {
        return;
    }
    loadDeletions();
    QVector<Air::DeletedTarget>& kept = deletedTargetMarks[chatId.getByteArray()];
    Air::DeletedTarget target;
    target.authorTail = Air::keyTail(author.toString());
    target.timeMs = timeMs;
    for (const Air::DeletedTarget& known : kept) {
        if (known.timeMs == target.timeMs && known.authorTail == target.authorTail) {
            return;
        }
    }
    kept.append(target);
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(
        QStringLiteral(
            "INSERT OR IGNORE INTO deleted_messages "
            "(chat_uuid, author, anchor, anchor_id, deleted_at) VALUES (?, ?, %1, ?, %2);")
            .arg(deletedTargetAnchor)
            .arg(QDateTime::currentMSecsSinceEpoch()),
        {chatId.getByteArray(), author.getByteArray(), QByteArray::number(timeMs)});
    if (kept.size() > Air::replyDeletedLimit) {
        // The oldest go first, as on the phones: a reply to one of them shows its quote again.
        kept.erase(kept.begin(), kept.end() - Air::replyDeletedLimit);
        queries += RawDatabase::Query(
            QStringLiteral("DELETE FROM deleted_messages WHERE chat_uuid = ? AND anchor = %1 "
                           "AND id NOT IN (SELECT id FROM deleted_messages WHERE chat_uuid = ? "
                           "AND anchor = %1 ORDER BY id DESC LIMIT %2);")
                .arg(deletedTargetAnchor)
                .arg(Air::replyDeletedLimit),
            {chatId.getByteArray(), chatId.getByteArray()});
    }
    db->execLater(queries);
}

QVector<Air::DeletedTarget> History::deletedTargets(const ChatId& chatId)
{
    if (historyAccessBlocked()) {
        return {};
    }
    loadDeletions();
    return deletedTargetMarks.value(chatId.getByteArray());
}

bool History::isDeleted(const ChatId& chatId, const ToxPk& author,
                        Air::MessageEffect::Anchor anchor, const QByteArray& anchorId)
{
    if (historyAccessBlocked() || author.isEmpty() || anchorId.isEmpty()) {
        return false;
    }
    loadDeletions();
    const auto kept = deletions.constFind(chatId.getByteArray());
    return kept != deletions.constEnd()
           && kept->contains(deletionKey(author.getByteArray(), anchorValue(anchor), anchorId));
}

void History::loadDeletions()
{
    if (deletionsLoaded) {
        return;
    }
    deletionsLoaded = true;
    QVector<RawDatabase::Query> queries;
    // A deleted message kept for its replies stays however old it is (addDeletedTarget).
    queries += RawDatabase::Query(
        QStringLiteral("DELETE FROM deleted_messages WHERE anchor != %1 AND deleted_at < %2;")
            .arg(deletedTargetAnchor)
            .arg(QDateTime::currentMSecsSinceEpoch() - deletionKeepMs));
    queries += RawDatabase::Query(
        QStringLiteral(
            "SELECT chat_uuid, author, anchor, anchor_id FROM deleted_messages ORDER BY id;"),
        [this](const QVector<QVariant>& row) {
            const int anchor = row[2].toInt();
            if (anchor != deletedTargetAnchor) {
                deletions[row[0].toByteArray()].insert(
                    deletionKey(row[1].toByteArray(), anchor, row[3].toByteArray()));
                return;
            }
            Air::DeletedTarget target;
            target.authorTail = Air::keyTail(ToxPk(row[1].toByteArray()).toString());
            target.timeMs = row[3].toByteArray().toLongLong();
            if (target.timeMs > 0) {
                deletedTargetMarks[row[0].toByteArray()].append(target);
            }
        });
    if (!db->execNow(queries)) {
        qWarning() << "Failed to read the deletions kept in the history";
    }
}

QVector<History::KeptText> History::textsOf(const ChatId& chatId, const ToxPk& author, int limit,
                                            qint64 sinceMs, qint64 untilMs)
{
    QVector<KeptText> texts;
    if (historyAccessBlocked() || limit <= 0) {
        return texts;
    }
    QVector<QByteArray> boundParams;
    QString queryString =
        QStringLiteral("SELECT history.timestamp, text_messages.message, text_messages.msgv3_id "
                       "FROM history "
                       "JOIN text_messages ON text_messages.id = history.id "
                       "JOIN aliases ON aliases.id = text_messages.sender_alias "
                       "WHERE length(text_messages.message) > 0 "
                       "AND history.timestamp >= %1 AND history.chat_id = ")
            .arg(sinceMs > 0 ? sinceMs : qint64{0});
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    if (untilMs >= 0) {
        queryString += QStringLiteral(" AND history.timestamp <= %1").arg(untilMs);
    }
    queryString += QStringLiteral(" ORDER BY history.id DESC LIMIT %1;").arg(limit);
    // Read as getMessagesForChat reads them, so that setMessageText finds the words again.
    db->execNow({queryString, boundParams, [&texts](const QVector<QVariant>& row) {
                     texts.append(KeptText{QDateTime::fromMSecsSinceEpoch(row[0].toLongLong()),
                                           row[1].toString(), row[2].toByteArray()});
                 }});
    return texts;
}

qint64 History::ownItemTime(const ChatId& chatId, const ToxPk& self, const Air::SeenAnchor& anchor)
{
    return keptItem(chatId, self, anchor, ToxFile::SENDING).timeMs;
}

History::KeptItem History::keptItem(const ChatId& chatId, const ToxPk& author,
                                    const Air::SeenAnchor& anchor, ToxFile::FileDirection direction)
{
    KeptItem item;
    if (historyAccessBlocked() || anchor.isEmpty()) {
        return item;
    }

    QVector<QByteArray> boundParams{anchor.id};
    QString queryString;
    if (anchor.anchor == Air::MessageEffect::Anchor::File) {
        queryString = QStringLiteral("SELECT history.timestamp, file_transfers.file_name "
                                     "FROM file_transfers "
                                     "JOIN history ON history.id = file_transfers.id "
                                     "WHERE file_transfers.file_restart_id = ? "
                                     "AND file_transfers.direction = %1 AND history.chat_id = ")
                          .arg(static_cast<int>(direction));
        addChatIdSubQuery(queryString, boundParams, chatId);
    } else {
        queryString = QStringLiteral("SELECT history.timestamp, text_messages.message "
                                     "FROM text_messages "
                                     "JOIN history ON history.id = text_messages.id "
                                     "JOIN aliases ON aliases.id = text_messages.sender_alias "
                                     "WHERE text_messages.msgv3_id = ? AND history.chat_id = ");
        addChatIdSubQuery(queryString, boundParams, chatId);
        queryString += QStringLiteral(" AND aliases.owner = ");
        addAuthorIdSubQuery(queryString, boundParams, author);
    }
    queryString += QStringLiteral(" ORDER BY history.id DESC LIMIT 1;");

    db->execNow({queryString, boundParams, [&item](const QVector<QVariant>& row) {
                     item.timeMs = row[0].toLongLong();
                     item.words = row[1].toString();
                 }});
    return item;
}

Air::SeenAnchor History::newestIncomingAnchor(const ChatId& chatId, const ToxPk& self)
{
    if (historyAccessBlocked()) {
        return {};
    }

    // A text keeps no words once its author deleted it, a file neither name nor place
    // (setMessageText, eraseFileEntry): the person cannot have seen those.
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral(
        "SELECT history.timestamp, text_messages.msgv3_id, file_transfers.file_restart_id "
        "FROM history "
        "LEFT JOIN text_messages ON text_messages.id = history.id "
        "LEFT JOIN file_transfers ON file_transfers.id = history.id "
        "LEFT JOIN aliases ON aliases.id = text_messages.sender_alias "
        "WHERE history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString +=
        QStringLiteral(" AND ((text_messages.msgv3_id IS NOT NULL "
                       "AND length(text_messages.message) > 0 AND aliases.owner IS NOT ");
    addAuthorIdSubQuery(queryString, boundParams, self);
    queryString += QStringLiteral(") OR (file_transfers.direction = %1 "
                                  "AND length(file_transfers.file_name) > 0)) "
                                  "ORDER BY history.id DESC LIMIT 1;")
                       .arg(static_cast<int>(ToxFile::RECEIVING));

    Air::SeenAnchor anchor;
    db->execNow({queryString, boundParams, [&anchor](const QVector<QVariant>& row) {
                     anchor.timeMs = row[0].toLongLong();
                     if (row[1].isNull()) {
                         anchor.anchor = Air::MessageEffect::Anchor::File;
                         anchor.id = row[2].toByteArray();
                     } else {
                         anchor.anchor = Air::MessageEffect::Anchor::Text;
                         anchor.id = row[1].toByteArray();
                     }
                 }});
    return anchor;
}

bool History::hasText(const ChatId& chatId, const ToxPk& author, const QByteArray& msgV3Id)
{
    if (historyAccessBlocked() || msgV3Id.isEmpty()) {
        return false;
    }

    QVector<QByteArray> boundParams{msgV3Id};
    QString queryString = QStringLiteral("SELECT COUNT(*) FROM text_messages "
                                         "JOIN history ON history.id = text_messages.id "
                                         "JOIN aliases ON aliases.id = text_messages.sender_alias "
                                         "WHERE text_messages.msgv3_id = ? AND history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(";");

    qint64 count = 0;
    db->execNow({queryString, boundParams,
                 [&count](const QVector<QVariant>& row) { count = row[0].toLongLong(); }});
    return count > 0;
}

bool History::hasGroupText(const ChatId& chatId, const ToxPk& author, const QString& text,
                           qint64 sinceMs)
{
    if (historyAccessBlocked() || text.isEmpty()) {
        return false;
    }

    // The words as generateNewTextMessageQueries writes them: a blob, which no text equals.
    QVector<QByteArray> boundParams{text.toUtf8()};
    QString queryString = QStringLiteral("SELECT 1 FROM text_messages "
                                         "JOIN history ON history.id = text_messages.id "
                                         "JOIN aliases ON aliases.id = text_messages.sender_alias "
                                         "WHERE text_messages.message = ? "
                                         "AND history.timestamp >= %1 AND history.chat_id = ")
                              .arg(sinceMs);
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(" LIMIT 1;");

    bool found = false;
    db->execNow(
        {queryString, boundParams, [&found](const QVector<QVariant>&) { found = true; }});
    return found;
}

void History::confirmGroupTextAuthor(const ChatId& chatId, const ToxPk& author,
                                     const QByteArray& stamp, const QString& text)
{
    if (historyAccessBlocked() || stamp.isEmpty() || text.isEmpty()) {
        return;
    }

    // The stamp and the words as generateNewTextMessageQueries writes them: blobs.
    QVector<QByteArray> boundParams{stamp, text.toUtf8()};
    QString queryString = QStringLiteral("UPDATE text_messages SET msgv3_id = NULL "
                                         "WHERE msgv3_id = ? AND message = ? AND sender_alias IN "
                                         "(SELECT id FROM aliases WHERE owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(") AND id IN (SELECT id FROM history WHERE chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(");");
    db->execLater(RawDatabase::Query(queryString, boundParams));
}

namespace {
/** KHANDAQ (inbox #74): the newest Air::ownGroupKeysLimit keys of the group stay. */
RawDatabase::Query pruneOwnGroupKeys(const QByteArray& chatId)
{
    return RawDatabase::Query(
        QStringLiteral("DELETE FROM own_group_keys WHERE chat_id = ? AND id <= (SELECT id FROM "
                       "own_group_keys WHERE chat_id = ? ORDER BY id DESC LIMIT 1 OFFSET %1);")
            .arg(Air::ownGroupKeysLimit),
        {chatId, chatId});
}

/**
 * KHANDAQ (inbox #74): after entries of the group were written, the newest
 * Air::ownSentTextsPerGroup of it stay, the group counts as the one written to last, and past
 * Air::ownSentGroupsLimit groups those written to least recently go, their entries first.
 */
QVector<RawDatabase::Query> boundOwnSentTexts(const QByteArray& chatId)
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(
        QStringLiteral("DELETE FROM own_sent_texts WHERE chat_id = ? AND id <= (SELECT id FROM "
                       "own_sent_texts WHERE chat_id = ? ORDER BY id DESC LIMIT 1 OFFSET %1);")
            .arg(Air::ownSentTextsPerGroup),
        {chatId, chatId});
    queries += RawDatabase::Query(
        QStringLiteral("INSERT OR REPLACE INTO own_sent_groups (chat_id, last_entry) SELECT ?, "
                       "(SELECT MAX(id) FROM own_sent_texts WHERE chat_id = ?) WHERE EXISTS "
                       "(SELECT 1 FROM own_sent_texts WHERE chat_id = ?);"),
        {chatId, chatId, chatId});
    const QString leastRecent =
        QStringLiteral("SELECT chat_id FROM own_sent_groups ORDER BY last_entry ASC LIMIT "
                       "max(0, (SELECT COUNT(*) FROM own_sent_groups) - %1)")
            .arg(Air::ownSentGroupsLimit);
    queries += RawDatabase::Query(
        QStringLiteral("DELETE FROM own_sent_texts WHERE chat_id IN (%1);").arg(leastRecent));
    queries += RawDatabase::Query(
        QStringLiteral("DELETE FROM own_sent_groups WHERE chat_id IN (%1);").arg(leastRecent));
    return queries;
}

/** KHANDAQ (inbox #74): an entry of the ledger, as a row of own_sent_texts. */
RawDatabase::Query ownSentRow(const Air::OwnSentText& entry, const QString& conflict)
{
    return RawDatabase::Query(
        QStringLiteral("INSERT OR %1 INTO own_sent_texts (chat_id, message_id, author, sha256, "
                       "sent_at) VALUES (?, %2, ?, ?, %3);")
            .arg(conflict)
            .arg(entry.messageId)
            .arg(entry.sentSecs),
        {entry.chatId, entry.author, entry.sha256});
}
} // namespace

void History::noteOwnGroupKey(const QByteArray& chatId, const ToxPk& key)
{
    if (historyAccessBlocked() || !Air::isGroupIdBytes(chatId)
        || !Air::isGroupIdBytes(key.getByteArray())) {
        return;
    }
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(
        QStringLiteral("INSERT OR IGNORE INTO own_group_keys (chat_id, public_key) VALUES (?, ?);"),
        {chatId, key.getByteArray()});
    queries += pruneOwnGroupKeys(chatId);
    db->execLater(queries);
}

QHash<QByteArray, QVector<QByteArray>> History::ownGroupKeys()
{
    QHash<QByteArray, QVector<QByteArray>> keys;
    if (historyAccessBlocked()) {
        return keys;
    }
    db->execNow(RawDatabase::Query(
        QStringLiteral("SELECT chat_id, public_key FROM own_group_keys ORDER BY id;"),
        [&keys](const QVector<QVariant>& row) {
            keys[row[0].toByteArray()].append(row[1].toByteArray());
        }));
    return keys;
}

QVector<History::KeptBadge> History::badgeMarks()
{
    QVector<KeptBadge> kept;
    if (historyAccessBlocked()) {
        return kept;
    }
    db->execNow(RawDatabase::Query(
        QStringLiteral("SELECT chat_key, entry_key, kind, actor, emoji, message_ms "
                       "FROM chat_badges ORDER BY id;"),
        [&kept](const QVector<QVariant>& row) {
            const int kind = row[2].toInt();
            if (kind != static_cast<int>(Air::BadgeKind::Reaction)
                && kind != static_cast<int>(Air::BadgeKind::Mention)) {
                return;
            }
            KeptBadge badge;
            badge.chatKey = QString::fromUtf8(row[0].toByteArray());
            badge.mark.kind = static_cast<Air::BadgeKind>(kind);
            badge.mark.entryKey = QString::fromUtf8(row[1].toByteArray());
            badge.mark.actor = QString::fromUtf8(row[3].toByteArray());
            badge.mark.emoji = QString::fromUtf8(row[4].toByteArray());
            badge.mark.messageMs = row[5].toLongLong();
            kept.append(badge);
        }));
    return kept;
}

void History::writeBadgeMarks(const QString& chatKey, const QVector<Air::BadgeMark>& gone,
                              const QVector<Air::BadgeMark>& added)
{
    if (historyAccessBlocked() || chatKey.isEmpty() || (gone.isEmpty() && added.isEmpty())) {
        return;
    }
    const QByteArray chat = chatKey.toUtf8();
    QVector<RawDatabase::Query> queries;
    for (const Air::BadgeMark& mark : gone) {
        queries += RawDatabase::Query(
            QStringLiteral("DELETE FROM chat_badges WHERE chat_key = ? AND entry_key = ? "
                           "AND kind = %1 AND actor = ?;")
                .arg(static_cast<int>(mark.kind)),
            {chat, mark.entryKey.toUtf8(), mark.actor.toUtf8()});
    }
    for (const Air::BadgeMark& mark : added) {
        queries += RawDatabase::Query(
            QStringLiteral("INSERT OR REPLACE INTO chat_badges "
                           "(chat_key, entry_key, kind, actor, emoji, message_ms) "
                           "VALUES (?, ?, %1, ?, ?, %2);")
                .arg(static_cast<int>(mark.kind))
                .arg(mark.messageMs),
            {chat, mark.entryKey.toUtf8(), mark.actor.toUtf8(), mark.emoji.toUtf8()});
    }
    db->execLater(queries);
}

void History::addOwnSentText(const Air::OwnSentText& entry)
{
    if (historyAccessBlocked() || !entry.isValid()) {
        return;
    }
    QVector<RawDatabase::Query> queries;
    queries += ownSentRow(entry, QStringLiteral("REPLACE"));
    queries += boundOwnSentTexts(entry.chatId);
    db->execLater(queries);
}

void History::fillOwnSentTexts(const QByteArray& chatId, const QVector<Air::OwnSentText>& entries,
                               const ToxPk& key)
{
    if (historyAccessBlocked() || !Air::isGroupIdBytes(chatId)
        || !Air::isGroupIdBytes(key.getByteArray())) {
        return;
    }
    QVector<RawDatabase::Query> queries;
    for (const Air::OwnSentText& entry : entries) {
        if (entry.isValid() && entry.chatId == chatId) {
            queries += ownSentRow(entry, QStringLiteral("IGNORE"));
        }
    }
    if (!queries.isEmpty()) {
        queries += boundOwnSentTexts(chatId);
    }
    // Last: the key tells that the group was filled (OwnGroupLedger).
    queries += RawDatabase::Query(
        QStringLiteral("INSERT OR IGNORE INTO own_group_keys (chat_id, public_key) VALUES (?, ?);"),
        {chatId, key.getByteArray()});
    queries += pruneOwnGroupKeys(chatId);
    db->execLater(queries);
}

bool History::ownSentText(const QByteArray& chatId, quint32 messageId, Air::OwnSentText* entry)
{
    if (historyAccessBlocked() || messageId == 0 || entry == nullptr) {
        return false;
    }
    bool found = false;
    db->execNow(RawDatabase::Query(
        QStringLiteral("SELECT author, sha256, sent_at FROM own_sent_texts WHERE chat_id = ? AND "
                       "message_id = %1 LIMIT 1;")
            .arg(messageId),
        {chatId}, [&](const QVector<QVariant>& row) {
            entry->chatId = chatId;
            entry->messageId = messageId;
            entry->author = row[0].toByteArray();
            entry->sha256 = row[1].toByteArray();
            entry->sentSecs = row[2].toLongLong();
            found = true;
        }));
    return found;
}

QVector<QDateTime> History::groupTextTimes(const ChatId& chatId, const ToxPk& author,
                                           const QString& text, int limit)
{
    QVector<QDateTime> times;
    if (historyAccessBlocked() || text.isEmpty() || limit <= 0) {
        return times;
    }
    // The words as generateNewTextMessageQueries writes them: a blob, which no text equals.
    QVector<QByteArray> boundParams{text.toUtf8()};
    QString queryString = QStringLiteral("SELECT history.timestamp FROM text_messages "
                                         "JOIN history ON history.id = text_messages.id "
                                         "JOIN aliases ON aliases.id = text_messages.sender_alias "
                                         "WHERE text_messages.message = ? AND history.chat_id = ");
    addChatIdSubQuery(queryString, boundParams, chatId);
    queryString += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    queryString += QStringLiteral(" ORDER BY history.id DESC LIMIT %1;").arg(limit);
    db->execNow({queryString, boundParams, [&times](const QVector<QVariant>& row) {
                     times.append(QDateTime::fromMSecsSinceEpoch(row[0].toLongLong()));
                 }});
    return times;
}

bool History::FirstHandMark::isValid() const
{
    const bool sized =
        messageId.size() == firstHandTextIdSize || messageId.size() == firstHandFileIdSize;
    return !author.isEmpty() && sized && messageId.count('\0') != messageId.size();
}

bool History::FirstHandMark::isText() const
{
    return messageId.size() == firstHandTextIdSize;
}

void History::markFirstHand(RowId rowId, const FirstHandMark& mark)
{
    if (historyAccessBlocked() || !mark.isValid()) {
        return;
    }
    // Only a row that is there, of the kind of the mark: none is left without its row.
    const QString tail = QStringLiteral("FROM history WHERE id = %1 AND message_type = '%2'")
                             .arg(rowId.get())
                             .arg(mark.isText() ? QStringLiteral("T") : QStringLiteral("F"));
    db->execLater(generateFirstHandMark(mark, QStringLiteral("id"), tail, {}));
}

void History::markFirstHandText(const ChatId& chatId, const ToxPk& sender, const QDateTime& time,
                                const QString& text, const FirstHandMark& mark)
{
    if (historyAccessBlocked() || !mark.isValid() || !mark.isText() || text.isEmpty()) {
        return;
    }
    QVector<QByteArray> boundParams;
    QString tail = QStringLiteral("FROM history "
                                  "JOIN text_messages ON text_messages.id = history.id "
                                  "JOIN aliases ON text_messages.sender_alias = aliases.id "
                                  "WHERE history.chat_id = ");
    addChatIdSubQuery(tail, boundParams, chatId);
    tail += QStringLiteral(" AND aliases.owner = ");
    addAuthorIdSubQuery(tail, boundParams, sender);
    // The words as generateNewTextMessageQueries writes them: a blob, which no text equals.
    tail += QStringLiteral(" AND history.timestamp = %1 AND text_messages.message = ? "
                           "AND NOT EXISTS (SELECT 1 FROM first_hand_marks "
                           "WHERE first_hand_marks.id = history.id) "
                           "ORDER BY history.id DESC LIMIT 1")
                .arg(time.toMSecsSinceEpoch());
    boundParams += text.toUtf8();
    db->execLater(generateFirstHandMark(mark, QStringLiteral("history.id"), tail, boundParams));
}

void History::markFirstHandFile(const ChatId& chatId, ToxFile::FileDirection direction,
                                const FirstHandMark& mark)
{
    if (historyAccessBlocked() || !mark.isValid() || mark.isText()) {
        return;
    }
    QVector<QByteArray> boundParams{mark.messageId};
    QString tail = QStringLiteral("FROM file_transfers "
                                  "JOIN history ON history.id = file_transfers.id "
                                  "WHERE file_transfers.file_restart_id = ? "
                                  "AND file_transfers.direction = %1 "
                                  "AND LENGTH(file_transfers.file_name) > 0 "
                                  "AND history.chat_id = ")
                       .arg(static_cast<int>(direction));
    addChatIdSubQuery(tail, boundParams, chatId);
    // Not max(): a chat without that file selects no row, rather than one whose id is NULL, which
    // a mark would take for a new number.
    tail += QStringLiteral(" ORDER BY file_transfers.id DESC LIMIT 1");
    db->execLater(
        generateFirstHandMark(mark, QStringLiteral("file_transfers.id"), tail, boundParams));
}

QVector<History::FirstHandRow> History::firstHandRows(const ChatId& chatId, qint64 fromMs,
                                                      qint64 untilMs, int newestCount)
{
    QVector<FirstHandRow> rows;
    // Nothing is served while the history is not kept; asked then, it has nothing, without the
    // assert of historyAccessBlocked.
    if (!isValid() || !settings.getEnableLogging() || untilMs <= fromMs) {
        return rows;
    }
    QVector<QByteArray> boundParams;
    QString queryString =
        QStringLiteral(
            "SELECT history.id, history.timestamp, history.message_type, first_hand_marks.own, "
            "first_hand_marks.message_id, first_hand_marks.author, aliases.display_name, "
            "text_messages.message, file_transfers.file_name, file_transfers.file_path, "
            "file_transfers.file_size, file_transfers.sent_at, file_transfers.file_hash, text_messages.sent_at "
            "FROM first_hand_marks "
            "JOIN history ON history.id = first_hand_marks.id "
            "LEFT JOIN text_messages ON text_messages.id = history.id "
            "LEFT JOIN file_transfers ON file_transfers.id = history.id "
            "JOIN aliases ON aliases.id = "
            "COALESCE(text_messages.sender_alias, file_transfers.sender_alias) "
            "WHERE history.timestamp >= %1 AND history.timestamp < %2 "
            "AND ((history.message_type = 'T' AND LENGTH(text_messages.message) > 0) "
            "OR (history.message_type = 'F' AND file_transfers.file_state = %3 "
            "AND LENGTH(file_transfers.file_name) > 0 "
            "AND LENGTH(file_transfers.file_path) > 0)) "
            "AND NOT EXISTS (SELECT 1 FROM faux_offline_pending "
            "WHERE faux_offline_pending.id = history.id) "
            "AND NOT EXISTS (SELECT 1 FROM broken_messages "
            "WHERE broken_messages.id = history.id) "
            "AND history.chat_id = ")
            .arg(fromMs)
            .arg(untilMs)
            .arg(static_cast<int>(ToxFile::FINISHED));
    addChatIdSubQuery(queryString, boundParams, chatId);
    // A deletion by its author kept (addDeletion), found by the id the mark keeps: one of a row
    // whose words or file nothing erased here, as of a text the conversation had not loaded.
    queryString +=
        QStringLiteral(
            " AND NOT EXISTS (SELECT 1 FROM deleted_messages "
            "WHERE deleted_messages.chat_uuid = ? "
            "AND deleted_messages.anchor = "
            "(CASE history.message_type WHEN 'F' THEN %1 ELSE %2 END) "
            "AND deleted_messages.anchor_id = first_hand_marks.message_id "
            "AND deleted_messages.author = first_hand_marks.author) "
            "ORDER BY history.timestamp DESC, history.id DESC LIMIT %3;")
            .arg(anchorValue(Air::MessageEffect::Anchor::File))
            .arg(anchorValue(Air::MessageEffect::Anchor::Text))
            .arg(newestCount > 0 ? newestCount : -1);
    boundParams += chatId.getByteArray();
    db->execNow({queryString, boundParams, [&rows](const QVector<QVariant>& row) {
                     FirstHandRow kept;
                     kept.id = RowId{row[0].toLongLong()};
                     kept.timeMs = row[1].toLongLong();
                     kept.file = row[2].toString() == QStringLiteral("F");
                     kept.own = row[3].toLongLong() != 0;
                     kept.messageId = row[4].toByteArray();
                     kept.author = ToxPk(row[5].toByteArray());
                     kept.authorName = QString::fromUtf8(row[6].toByteArray().replace('\0', ""));
                     if (kept.file) {
                         kept.fileName = QString::fromUtf8(row[8].toByteArray().replace('\0', ""));
                         kept.filePath = QString::fromUtf8(row[9].toByteArray().replace('\0', ""));
                         kept.fileSize = row[10].toLongLong();
                         kept.fileStamp = stampOfRecord(row[12].toByteArray());
                         // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file passed on
                         // carries the moment it is dated by: when it said it was sent.
                         const qint64 said = row[11].isNull() ? 0 : row[11].toLongLong();
                         if (said > 0 && said < kept.timeMs) {
                             kept.timeMs = said;
                         }
                         kept.shownMs = kept.timeMs;
                     } else {
                         kept.text = QString::fromUtf8(row[7].toByteArray());
                         // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 6):
                         // a member's text that waited goes on with when it was written.
                         const qint64 written = row[13].isNull() ? 0 : row[13].toLongLong();
                         kept.shownMs = written > 0 && written < kept.timeMs ? written : kept.timeMs;
                     }
                     rows.append(kept);
                 }});
    // Read the newest first, for the cut; given the oldest first.
    std::reverse(rows.begin(), rows.end());
    return rows;
}

qint64 History::firstHandSince()
{
    qint64 since = 0;
    if (!isValid()) {
        return since;
    }
    db->execNow(RawDatabase::Query(
        QStringLiteral("SELECT started_at FROM first_hand_start WHERE id = 1;"),
        [&since](const QVector<QVariant>& row) { since = row[0].toLongLong(); }));
    return since;
}

QString History::lastAuthorName(const ToxPk& author)
{
    if (historyAccessBlocked()) {
        return QString();
    }

    // The newest name first; a name kept as the key is none (Air::authorUnnamed).
    QVector<QByteArray> boundParams;
    QString queryString = QStringLiteral("SELECT display_name FROM aliases WHERE owner = ");
    addAuthorIdSubQuery(queryString, boundParams, author);
    // The names are kept as blobs, which only a blob equals: the key in both cases it is written in.
    queryString += QStringLiteral(" AND length(display_name) > 0 AND display_name NOT IN (?, ?) "
                                  "ORDER BY id DESC LIMIT 1;");
    boundParams.append(author.toString().toUpper().toUtf8());
    boundParams.append(author.toString().toLower().toUtf8());

    QString name;
    db->execNow({queryString, boundParams, [&name](const QVector<QVariant>& row) {
                     name = QString::fromUtf8(row[0].toByteArray());
                 }});
    // KHANDAQ (names, 30.11.2026): nor is a label kept for none, or a name that shows nothing.
    return Air::authorUnnamed(name, author.toString()) ? QString() : name;
}

History::AuthorPlace History::lastPlaceOf(const ToxPk& author)
{
    AuthorPlace place;
    if (historyAccessBlocked() || author.isEmpty()) {
        return place;
    }

    // The texts and the files, each newest first: no index leads from an alias to its messages,
    // so each query walks back from the newest message to the author's last one.
    const QStringList kinds{QStringLiteral("text_messages"), QStringLiteral("file_transfers")};
    qint64 newest = -1;
    for (const QString& kind : kinds) {
        QVector<QByteArray> boundParams;
        QString queryString =
            QStringLiteral("SELECT history.id, chats.uuid, aliases.display_name FROM %1 "
                           "JOIN history ON history.id = %1.id "
                           "JOIN chats ON chats.id = history.chat_id "
                           "JOIN aliases ON aliases.id = %1.sender_alias "
                           "WHERE aliases.owner = ")
                .arg(kind);
        addAuthorIdSubQuery(queryString, boundParams, author);
        queryString += QStringLiteral(" ORDER BY history.id DESC LIMIT 1;");
        db->execNow({queryString, boundParams, [&](const QVector<QVariant>& row) {
                         const qint64 id = row[0].toLongLong();
                         if (id <= newest) {
                             return;
                         }
                         newest = id;
                         place.chatUuid = row[1].toByteArray();
                         const QString name = QString::fromUtf8(row[2].toByteArray());
                         place.name = Air::authorUnnamed(name, author.toString()) ? QString() : name;
                     }});
    }
    return place;
}

QSet<QString> History::authorsOf(const ChatId& chatId)
{
    QSet<QString> authors;
    if (historyAccessBlocked()) {
        return authors;
    }

    const QStringList kinds{QStringLiteral("text_messages"), QStringLiteral("file_transfers")};
    for (const QString& kind : kinds) {
        QVector<QByteArray> boundParams;
        QString queryString =
            QStringLiteral("SELECT DISTINCT authors.public_key FROM %1 "
                           "JOIN history ON history.id = %1.id "
                           "JOIN aliases ON aliases.id = %1.sender_alias "
                           "JOIN authors ON authors.id = aliases.owner "
                           "WHERE history.chat_id = ")
                .arg(kind);
        addChatIdSubQuery(queryString, boundParams, chatId);
        queryString += QStringLiteral(";");
        db->execNow({queryString, boundParams, [&](const QVector<QVariant>& row) {
                         const QByteArray key = row[0].toByteArray();
                         if (key.size() == ToxPk::size) {
                             authors.insert(ToxPk(key).toString());
                         }
                     }});
    }
    return authors;
}

void History::nameUnnamedEntries(const ChatId& chatId, const ToxPk& author, const QString& name)
{
    // KHANDAQ (names, 30.11.2026): a label for none names nobody (Air::authorUnnamed).
    if (Air::authorUnnamed(name, author.toString()) || historyAccessBlocked()) {
        return;
    }

    // The aliases of the author with no name in them: an empty one, or the key, which a member who
    // set no name is kept with (FriendList::decideNickname). Most authors have none: nothing to do.
    QVector<QByteArray> findParams;
    QString findQuery = QStringLiteral("SELECT id FROM aliases WHERE owner = ");
    addAuthorIdSubQuery(findQuery, findParams, author);
    findQuery += QStringLiteral(" AND (length(display_name) = 0 OR display_name IN (?, ?));");
    findParams.append(author.toString().toUpper().toUtf8());
    findParams.append(author.toString().toLower().toUtf8());
    QStringList unnamed;
    db->execNow({findQuery, findParams, [&unnamed](const QVector<QVariant>& row) {
                     unnamed.append(QString::number(row[0].toLongLong()));
                 }});
    if (unnamed.isEmpty()) {
        return;
    }

    QVector<RawDatabase::Query> queries;
    queries += generateUpdateAlias(author, name);
    for (const QString& table : {QStringLiteral("text_messages"), QStringLiteral("file_transfers")}) {
        QVector<QByteArray> boundParams;
        QString queryString =
            QStringLiteral("UPDATE %1 SET sender_alias = (SELECT id FROM aliases WHERE owner = ")
                .arg(table);
        addAuthorIdSubQuery(queryString, boundParams, author);
        queryString += QStringLiteral(" AND display_name = ?) ");
        boundParams.append(name.toUtf8());
        // The ids are numbers the database gave: nothing of the author's own goes in here.
        queryString += QStringLiteral("WHERE sender_alias IN (%1) AND id IN "
                                      "(SELECT id FROM history WHERE chat_id = ")
                           .arg(unnamed.join(QLatin1Char(',')));
        addChatIdSubQuery(queryString, boundParams, chatId);
        queryString += QStringLiteral(");");
        queries += RawDatabase::Query{queryString, boundParams};
    }
    db->execLater(queries);
}

void History::markAsBroken(RowId messageId, BrokenMessageReason reason)
{
    if (!isValid()) {
        return;
    }

    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(QString("DELETE FROM faux_offline_pending WHERE id=%1;").arg(messageId.get()));
    queries += RawDatabase::Query(QString("INSERT INTO broken_messages (id, reason) "
                                          "VALUES (%1, %2);")
                                          .arg(messageId.get())
                                          .arg(static_cast<int64_t>(reason)));

    db->execLater(queries);
}
