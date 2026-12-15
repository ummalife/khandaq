/*
    Copyright © 2022 by The qTox Project Contributors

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

#include "dbupgrader.h"
#include "src/core/chatid.h"
#include "src/core/toxpk.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/db/upgrades/dbto11.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QDateTime>
#include <QDebug>
#include <QString>
#include <QTranslator>

namespace {
constexpr int SCHEMA_VERSION = 22;

/**
 * @brief The tables of schema 12.
 *
 * outbox holds every one of our messages that has not reached the person yet, apart from the
 * history: the queue survives with the history switched off, and a message the delivery gave up
 * on keeps its text for "Retry". history_id links the row to the same message in the history when
 * the history was on; it turns NULL when that history is erased. state: 0 waits, 1 failed,
 * 2 cancelled (its history row is removed at the next start, when no chat log holds its index).
 *
 * notes holds the saved messages ("Favorites"): they stay on this device and go nowhere.
 */
QVector<RawDatabase::Query> outboxAndNotesSchema()
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(
        QStringLiteral("CREATE TABLE outbox (id INTEGER PRIMARY KEY, "
                       "chat_uuid BLOB NOT NULL, "
                       "timestamp INTEGER NOT NULL, "
                       "message BLOB NOT NULL, "
                       "required_extensions INTEGER NOT NULL DEFAULT 0, "
                       "history_id INTEGER UNIQUE, "
                       "state INTEGER NOT NULL DEFAULT 0, "
                       "FOREIGN KEY (history_id) REFERENCES history(id) ON DELETE SET NULL);"));
    queries +=
        RawDatabase::Query(QStringLiteral("CREATE INDEX outbox_chat_idx on outbox (chat_uuid);"));
    queries += RawDatabase::Query(QStringLiteral("CREATE TABLE notes (id INTEGER PRIMARY KEY, "
                                                 "timestamp INTEGER NOT NULL, "
                                                 "message BLOB NOT NULL);"));
    return queries;
}

/**
 * @brief KHANDAQ (0.2.57): what schema 13 adds to schema 12, for a new database and an upgrade
 * alike, so that both keep the same SQL.
 *
 * msgv3_id is the 32-byte msgV3 id of a text between two people (src/core/msgv3.h): of every text
 * in the history, ours and theirs, and of every message waiting in the queue, which may have no
 * history row. It stays NULL for a group text, and for every text from before. The index finds a
 * text by its id: the one a read receipt names, or one that came again.
 *
 * KHANDAQ (K-01, 29.11.2026, inbox #72): a group text a member relayed whose author nothing proved
 * keeps there the 8 bytes of Air::unconfirmedAuthorStamp, "K01U" and the id the group gave it,
 * until the author's own copy clears it (History::confirmGroupTextAuthor). No schema changes: every
 * query of msgV3 ids is for a chat with a person, and no msgV3 id is 8 bytes long.
 */
QVector<RawDatabase::Query> msgV3Schema()
{
    QVector<RawDatabase::Query> queries;
    queries +=
        RawDatabase::Query(QStringLiteral("ALTER TABLE text_messages ADD COLUMN msgv3_id BLOB;"));
    queries += RawDatabase::Query(QStringLiteral("ALTER TABLE outbox ADD COLUMN msgv3_id BLOB;"));
    queries += RawDatabase::Query(
        QStringLiteral("CREATE INDEX text_messages_msgv3_idx ON text_messages (msgv3_id) "
                       "WHERE msgv3_id IS NOT NULL;"));
    return queries;
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): what schema 14 adds to schema 13, for a new database
 * and an upgrade alike.
 *
 * deleted_messages keeps every deletion a member of a group made of a text or a file of theirs
 * (packet 0x42): the chat, the author's key in the group, what it points at (anchor 0, a text by
 * the 4-byte id the group gave it; anchor 1, a file by its 32-byte id), and when it came, by our
 * clock, in milliseconds since 1970. A member who missed the deletion relays the message again
 * from the history of the group, after a restart too, and the history no longer has its words to
 * know it by; a deletion of a message that is not here yet is kept as well. The UNIQUE constraint
 * gives the index a lookup uses.
 */
QVector<RawDatabase::Query> deletedMessagesSchema()
{
    QVector<RawDatabase::Query> queries;
    queries +=
        RawDatabase::Query(QStringLiteral("CREATE TABLE deleted_messages (id INTEGER PRIMARY KEY, "
                                          "chat_uuid BLOB NOT NULL, "
                                          "author BLOB NOT NULL, "
                                          "anchor INTEGER NOT NULL, "
                                          "anchor_id BLOB NOT NULL, "
                                          "deleted_at INTEGER NOT NULL, "
                                          "UNIQUE (chat_uuid, anchor, anchor_id, author));"));
    return queries;
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): what schema 15 adds to schema 14, for a new database
 * and an upgrade alike.
 *
 * edited_at is when a saved message (notes) was last edited, in milliseconds since 1970 as its
 * timestamp is; NULL for one never edited. The message shows "edited" under it then, after a
 * restart as well.
 */
QVector<RawDatabase::Query> notesEditedSchema()
{
    QVector<RawDatabase::Query> queries;
    queries +=
        RawDatabase::Query(QStringLiteral("ALTER TABLE notes ADD COLUMN edited_at INTEGER;"));
    return queries;
}

/**
 * @brief KHANDAQ (inbox #74): what schema 16 adds to schema 15, for a new database and an upgrade
 * alike: three tables of their own, nothing else of the database touched.
 *
 * NGC gives us a new key pair at every join of a group, and after a leave and a rejoin the members
 * hand our old texts back under the key we had then. Only what this profile keeps of its own
 * proves them ours (Air::classifyRelayedText):
 * - own_group_keys, the keys we have had in each group, by its chat id (Air::OwnGroupKeys), the
 *   newest Air::ownGroupKeysLimit of a group;
 * - own_sent_texts, the ledger of the texts we sent: one row per text toxcore took, by the chat id
 *   and the id toxcore gave it (the UNIQUE constraint gives the index a lookup uses), with our key
 *   then, the SHA-256 of its bytes as they went and when, in seconds since 1970; never its words.
 *   The newest Air::ownSentTextsPerGroup of a group (own_sent_texts_order finds the oldest);
 * - own_sent_groups, when each group with entries was last written to, by the id of its newest
 *   entry: past Air::ownSentGroupsLimit, the one written to least recently goes.
 * None of them refers to a chat: a leave, a deletion of the chat and an erase of the history leave
 * them, and they go with the profile.
 */
QVector<RawDatabase::Query> ownSentSchema()
{
    QVector<RawDatabase::Query> queries;
    queries +=
        RawDatabase::Query(QStringLiteral("CREATE TABLE own_group_keys (id INTEGER PRIMARY KEY, "
                                          "chat_id BLOB NOT NULL, "
                                          "public_key BLOB NOT NULL, "
                                          "UNIQUE (chat_id, public_key));"));
    queries +=
        RawDatabase::Query(QStringLiteral("CREATE TABLE own_sent_texts (id INTEGER PRIMARY KEY, "
                                          "chat_id BLOB NOT NULL, "
                                          "message_id INTEGER NOT NULL, "
                                          "author BLOB NOT NULL, "
                                          "sha256 BLOB NOT NULL, "
                                          "sent_at INTEGER NOT NULL, "
                                          "UNIQUE (chat_id, message_id));"));
    queries += RawDatabase::Query(
        QStringLiteral("CREATE INDEX own_sent_texts_order ON own_sent_texts (chat_id, id);"));
    queries += RawDatabase::Query(QStringLiteral("CREATE TABLE own_sent_groups (chat_id BLOB "
                                                 "PRIMARY KEY, "
                                                 "last_entry INTEGER NOT NULL);"));
    return queries;
}

/**
 * @brief KHANDAQ (task 19 B, 03.12.2026): what schema 17 adds to schema 16, for a new database and
 * an upgrade alike: chat_badges, the new reactions to our messages and the unread mentions of us
 * (docs/DESIGN-chatlist-badges.md §6), one row per mark, by the key of its chat, the key its
 * message's marks are kept under (Air::textEntryKey, Air::fileEntryKey), its kind and the hashed
 * key of who brought it (the UNIQUE constraint gives the index a change uses), with the emoji of a
 * reaction and the time of the message. It refers to no other table; nothing else is touched.
 */
QVector<RawDatabase::Query> chatBadgesSchema()
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(QStringLiteral("CREATE TABLE chat_badges (id INTEGER PRIMARY KEY, "
                                                 "chat_key BLOB NOT NULL, "
                                                 "entry_key BLOB NOT NULL, "
                                                 "kind INTEGER NOT NULL, "
                                                 "actor BLOB NOT NULL, "
                                                 "emoji BLOB NOT NULL, "
                                                 "message_ms INTEGER NOT NULL, "
                                                 "UNIQUE (chat_key, entry_key, kind, actor));"));
    return queries;
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): what schema 18 adds to schema 17, for a new database
 * and an upgrade alike: two tables of their own, nothing else of the database touched.
 *
 * A member serves the history of a group to a member who joins (docs/DESIGN-history-new-members.md)
 * and to one who asks for the last 130 minutes with the rows it got first-hand only (rule 10, audit
 * F-6): live from their author's peer, or its own once toxcore took them. Before this schema the
 * history kept no mark of how a row came, so (rule 37):
 * - first_hand_marks keeps one for each row of a group kept first-hand from now on, by the id of
 *   its row in history: own, 1 for ours and 0 for one that came live from its author's peer; the
 *   id the group gave it, message_id, the 4 bytes of a text (Air::groupWireId) or the 32 of the
 *   msgId of a file; and the author's key in the group, for ours the key we had there then. A row
 *   a member relayed (history sync), a private message, a row of a chat with a person and every
 *   row kept before keep none, and none of them is ever served. A mark goes with its row (History
 *   removes it wherever it removes or erases the row), and the foreign key takes it with the row as
 *   well while foreign keys are enforced: a number SQLite gives again never inherits one. A rebuild
 *   of history has to keep the marks.
 * - first_hand_start, one row: when the first run that kept marks began, in seconds since 1970,
 *   written as the schema is made or upgraded; what the coverFrom of a serve counts from (rule
 *   21). An erase of the whole history writes it again.
 */
QVector<RawDatabase::Query> firstHandSchema()
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(
        QStringLiteral("CREATE TABLE first_hand_marks (id INTEGER PRIMARY KEY, "
                       "own INTEGER NOT NULL, "
                       "message_id BLOB NOT NULL, "
                       "author BLOB NOT NULL, "
                       "FOREIGN KEY (id) REFERENCES history(id) ON DELETE CASCADE);"));
    queries += RawDatabase::Query(
        QStringLiteral("CREATE TABLE first_hand_start (id INTEGER PRIMARY KEY CHECK (id = 1), "
                       "started_at INTEGER NOT NULL);"));
    queries += RawDatabase::Query(
        QStringLiteral("INSERT INTO first_hand_start (id, started_at) VALUES (1, %1);")
            .arg(QDateTime::currentSecsSinceEpoch()));
    return queries;
}

/**
 * @brief KHANDAQ (task 14, desktop part 2, G6): what schema 19 adds to schema 18, for a new
 * database and an upgrade alike: the files of the saved messages (notes), nothing else of the
 * database touched.
 *
 * A note that keeps a file has its name, the name of the copy Saved Messages keeps of it in the
 * profile's folder of saved files (Profile::savedFilesFolder, which moves with the profile), its
 * size in bytes and its id, 32 bytes, the tag of an item of an album (DESIGN-media-albums.md) or a
 * random one; its message is empty. A text note has none of them, NULL.
 */
QVector<RawDatabase::Query> notesFilesSchema()
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(QStringLiteral("ALTER TABLE notes ADD COLUMN file_name BLOB;"));
    queries += RawDatabase::Query(QStringLiteral("ALTER TABLE notes ADD COLUMN file_path BLOB;"));
    queries +=
        RawDatabase::Query(QStringLiteral("ALTER TABLE notes ADD COLUMN file_size INTEGER;"));
    queries += RawDatabase::Query(QStringLiteral("ALTER TABLE notes ADD COLUMN file_id BLOB;"));
    return queries;
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): schema 20, the tables of auto-delete. auto_delete_timer
 * holds the timer of a chat with a person (section 5.1: the change taken last, who made it, whether
 * the contact confirmed our change, when it last went to them) with the last 16 changes taken, as
 * "version:period:at" separated by spaces, and our own period in a group (own_period, section 5.2);
 * a chat is the hexadecimal key of the person or the group. auto_delete_end holds the end of each
 * message that has one, by the key the marks of an entry are kept by (Air::textEntryKey,
 * Air::fileEntryKey), with what names the entry (its kind, author and time) and the anchor it has
 * on the wire (a msgV3 id, a file id), so an end that comes later finds it, whether the end is
 * final (its author's, section 6 rule 1), and of a file of theirs the place, length and last change
 * it had when it came whole, so that only a file still as the app left it goes (section 7, rule 2),
 * and of a message of a group the sending (seconds) and the period its end came with, which a
 * member serving the row relays as they came (section 8, rule 1). The tables of messages do not
 * change.
 */
QVector<RawDatabase::Query> autoDeleteSchema()
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(QStringLiteral(
        "CREATE TABLE auto_delete_timer (chat TEXT PRIMARY KEY NOT NULL, "
        "period INTEGER NOT NULL DEFAULT 0, version INTEGER NOT NULL DEFAULT 0, "
        "changer INTEGER NOT NULL DEFAULT 0, at INTEGER NOT NULL DEFAULT 0, "
        "by_default INTEGER NOT NULL DEFAULT 0, confirmed INTEGER NOT NULL DEFAULT 1, "
        "sent_at INTEGER NOT NULL DEFAULT 0, changes TEXT NOT NULL DEFAULT '', "
        "own_period INTEGER NOT NULL DEFAULT 0);"));
    queries += RawDatabase::Query(QStringLiteral(
        "CREATE TABLE auto_delete_end (entry TEXT PRIMARY KEY NOT NULL, chat TEXT NOT NULL, "
        "kind INTEGER NOT NULL DEFAULT 1, author TEXT NOT NULL DEFAULT '', "
        "time INTEGER NOT NULL DEFAULT 0, anchor BLOB, expires INTEGER NOT NULL, "
        "final INTEGER NOT NULL DEFAULT 0, path BLOB, bytes INTEGER NOT NULL DEFAULT -1, "
        "modified INTEGER NOT NULL DEFAULT -1, sent INTEGER NOT NULL DEFAULT 0, "
        "period INTEGER NOT NULL DEFAULT 0);"));
    queries += RawDatabase::Query(
        QStringLiteral("CREATE INDEX auto_delete_end_expires ON auto_delete_end (expires);"));
    queries += RawDatabase::Query(
        QStringLiteral("CREATE INDEX auto_delete_end_anchor ON auto_delete_end (chat, anchor);"));
    return queries;
}

/**
 * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): schema 21 keeps the moment a text of a person says
 * it was sent, the time of its msgV3 trailer in ms since 1970, which the time the text is shown by is never later than.
 * NULL for every other text, and for those kept before.
 */
QVector<RawDatabase::Query> sentAtSchema()
{
    return {RawDatabase::Query(QStringLiteral("ALTER TABLE text_messages ADD COLUMN sent_at INTEGER;"))};
}

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): schema 22 keeps the moment a file of a member of a group says it was
 * sent, the created of its first packet in ms since 1970, never later than the file came: its entry shows it while the
 * row stands at its timestamp, when it came. NULL for every other file, and for those kept before.
 */
QVector<RawDatabase::Query> fileSentAtSchema()
{
    return {RawDatabase::Query(QStringLiteral("ALTER TABLE file_transfers ADD COLUMN sent_at INTEGER;"))};
}

std::vector<DbUpgrader::BadEntry> getInvalidPeers(RawDatabase& db)
{
    std::vector<DbUpgrader::BadEntry> badPeerIds;
    db.execNow(
        RawDatabase::Query("SELECT id, public_key FROM peers WHERE LENGTH(public_key) != 64",
                           [&](const QVector<QVariant>& row) {
                               badPeerIds.emplace_back(DbUpgrader::BadEntry{row[0].toInt(), row[1].toString()});
                           }));
    return badPeerIds;
}

RowId getValidPeerRow(RawDatabase& db, const ChatId& chatId)
{
    bool validPeerExists{false};
    RowId validPeerRow;
    db.execNow(RawDatabase::Query(QStringLiteral("SELECT id FROM peers WHERE CAST(public_key AS BLOB)=?;"),
        // Note: The conversion to string then back to binary is intentional to
        // ensure we're using the binary presentation of the upper case ASCII
        // representation of the binary key, since we want to find the uppercase
        // entry or insert it ourselves. This is needed for the dbTo11 upgrade.
                                    {chatId.toString().toUtf8()},
                                  [&](const QVector<QVariant>& row) {
                                      validPeerRow = RowId{row[0].toLongLong()};
                                      validPeerExists = true;
                                  }));
    if (validPeerExists) {
        return validPeerRow;
    }

    db.execNow(RawDatabase::Query(("SELECT id FROM peers ORDER BY id DESC LIMIT 1;"),
                                  [&](const QVector<QVariant>& row) {
                                      int64_t maxPeerId = row[0].toInt();
                                      validPeerRow = RowId{maxPeerId + 1};
                                  }));
    db.execNow(
        RawDatabase::Query(QStringLiteral("INSERT INTO peers (id, public_key) VALUES (%1, '%2');")
                               .arg(validPeerRow.get())
                               .arg(chatId.toString())));
    return validPeerRow;
}

struct DuplicateAlias
{
    DuplicateAlias(RowId goodAliasRow_, std::vector<RowId> badAliasRows_)
        : goodAliasRow{goodAliasRow_}
        , badAliasRows{badAliasRows_}
    {}
    DuplicateAlias(){};
    RowId goodAliasRow{-1};
    std::vector<RowId> badAliasRows;
};

DuplicateAlias getDuplicateAliasRows(RawDatabase& db, RowId goodPeerRow, RowId badPeerRow)
{
    std::vector<RowId> badAliasRows;
    RowId goodAliasRow;
    bool hasGoodEntry{false};
    db.execNow(RawDatabase::Query(
        QStringLiteral("SELECT good.id, bad.id FROM aliases good INNER JOIN aliases bad ON "
                       "good.display_name=bad.display_name WHERE good.owner=%1 AND bad.owner=%2;")
            .arg(goodPeerRow.get())
            .arg(badPeerRow.get()),
        [&](const QVector<QVariant>& row) {
            hasGoodEntry = true;
            goodAliasRow = RowId{row[0].toInt()};
            badAliasRows.emplace_back(RowId{row[1].toLongLong()});
        }));

    if (hasGoodEntry) {
        return {goodAliasRow, badAliasRows};
    } else {
        return {};
    }
}

void mergeAndDeleteAlias(QVector<RawDatabase::Query>& upgradeQueries, RowId goodAlias,
                         std::vector<RowId> badAliases)
{
    for (const auto badAliasId : badAliases) {
        upgradeQueries += RawDatabase::Query(
            QStringLiteral("UPDATE text_messages SET sender_alias = %1 WHERE sender_alias = %2;")
                .arg(goodAlias.get())
                .arg(badAliasId.get()));
        upgradeQueries += RawDatabase::Query(
            QStringLiteral("UPDATE file_transfers SET sender_alias = %1 WHERE sender_alias = %2;")
                .arg(goodAlias.get())
                .arg(badAliasId.get()));
        upgradeQueries += RawDatabase::Query(
            QStringLiteral("DELETE FROM aliases WHERE id = %1;").arg(badAliasId.get()));
    }
}

void mergeAndDeletePeer(QVector<RawDatabase::Query>& upgradeQueries, RowId goodPeerId, RowId badPeerId)
{
    upgradeQueries +=
        RawDatabase::Query(QStringLiteral("UPDATE aliases SET owner = %1 WHERE owner = %2")
                               .arg(goodPeerId.get())
                               .arg(badPeerId.get()));
    upgradeQueries +=
        RawDatabase::Query(QStringLiteral("UPDATE history SET chat_id = %1 WHERE chat_id = %2;")
                               .arg(goodPeerId.get())
                               .arg(badPeerId.get()));
    upgradeQueries +=
        RawDatabase::Query(QStringLiteral("DELETE FROM peers WHERE id = %1").arg(badPeerId.get()));
}

void addForeignKeyToAlias(QVector<RawDatabase::Query>& queries)
{
    queries += RawDatabase::Query(
        QStringLiteral("CREATE TABLE aliases_new (id INTEGER PRIMARY KEY, owner INTEGER, "
                       "display_name BLOB NOT NULL, UNIQUE(owner, display_name), "
                       "FOREIGN KEY (owner) REFERENCES peers(id));"));
    queries +=
        RawDatabase::Query(QStringLiteral("INSERT INTO aliases_new (id, owner, display_name) "
                                          "SELECT id, owner, display_name "
                                          "FROM aliases;"));
    queries += RawDatabase::Query(QStringLiteral("DROP TABLE aliases;"));
    queries += RawDatabase::Query(QStringLiteral("ALTER TABLE aliases_new RENAME TO aliases;"));
}

void addForeignKeyToHistory(QVector<RawDatabase::Query>& queries)
{
    queries +=
        RawDatabase::Query(QStringLiteral("CREATE TABLE history_new "
                                          "(id INTEGER PRIMARY KEY, "
                                          "timestamp INTEGER NOT NULL, "
                                          "chat_id INTEGER NOT NULL, "
                                          "sender_alias INTEGER NOT NULL, "
                                          "message BLOB NOT NULL, "
                                          "file_id INTEGER, "
                                          "FOREIGN KEY (file_id) REFERENCES file_transfers(id), "
                                          "FOREIGN KEY (chat_id) REFERENCES peers(id), "
                                          "FOREIGN KEY (sender_alias) REFERENCES aliases(id));"));
    queries += RawDatabase::Query(QStringLiteral(
        "INSERT INTO history_new (id, timestamp, chat_id, sender_alias, message, file_id) "
        "SELECT id, timestamp, chat_id, sender_alias, message, file_id "
        "FROM history;"));
    queries += RawDatabase::Query(QStringLiteral("DROP TABLE history;"));
    queries += RawDatabase::Query(QStringLiteral("ALTER TABLE history_new RENAME TO history;"));
}

void addForeignKeyToFauxOfflinePending(QVector<RawDatabase::Query>& queries)
{
    queries += RawDatabase::Query(
        QStringLiteral("CREATE TABLE new_faux_offline_pending (id INTEGER PRIMARY KEY, "
                       "FOREIGN KEY (id) REFERENCES history(id));"));
    queries += RawDatabase::Query(QStringLiteral("INSERT INTO new_faux_offline_pending (id) "
                                                 "SELECT id "
                                                 "FROM faux_offline_pending;"));
    queries += RawDatabase::Query(QStringLiteral("DROP TABLE faux_offline_pending;"));
    queries += RawDatabase::Query(
        QStringLiteral("ALTER TABLE new_faux_offline_pending RENAME TO faux_offline_pending;"));
}

void addForeignKeyToBrokenMessages(QVector<RawDatabase::Query>& queries)
{
    queries += RawDatabase::Query(
        QStringLiteral("CREATE TABLE new_broken_messages (id INTEGER PRIMARY KEY, "
                       "FOREIGN KEY (id) REFERENCES history(id));"));
    queries += RawDatabase::Query(QStringLiteral("INSERT INTO new_broken_messages (id) "
                                                 "SELECT id "
                                                 "FROM broken_messages;"));
    queries += RawDatabase::Query(QStringLiteral("DROP TABLE broken_messages;"));
    queries += RawDatabase::Query(
        QStringLiteral("ALTER TABLE new_broken_messages RENAME TO broken_messages;"));
}
} // namespace

/**
 * @brief Upgrade the db schema
 * @note On future alterations of the database all you have to do is bump the SCHEMA_VERSION
 * variable and add another case to the switch statement below. Make sure to fall through on each case.
 */
bool DbUpgrader::dbSchemaUpgrade(std::shared_ptr<RawDatabase>& db, IMessageBoxManager& messageBoxManager)
{
    // If we're a new dB we can just make a new one and call it a day
    bool success = false;
    const bool newDb = isNewDb(db, success);
    if (!success) {
        qCritical() << "Failed to create current db schema";
        return false;
    }

    if (newDb) {
        if (!createCurrentSchema(*db)) {
            qCritical() << "Failed to create current db schema";
            return false;
        }
        qDebug() << "Database created at schema version" << SCHEMA_VERSION;
        return true;
    }

    // Otherwise we have to do upgrades from our current version to the latest version

    int64_t databaseSchemaVersion;

    if (!db->execNow(RawDatabase::Query("PRAGMA user_version", [&](const QVector<QVariant>& row) {
            databaseSchemaVersion = row[0].toLongLong();
        }))) {
        qCritical() << "History failed to read user_version";
        return false;
    }

    if (databaseSchemaVersion > SCHEMA_VERSION) {
        messageBoxManager.showError(QObject::tr("Failed to load chat history"),
            QObject::tr("Database version (%1) is newer than we currently support (%2). Please upgrade Khandaq.")
            .arg(databaseSchemaVersion).arg(SCHEMA_VERSION));
        qWarning().nospace() << "Database version (" << databaseSchemaVersion
                             << ") is newer than we currently support (" << SCHEMA_VERSION
                             << "). Please upgrade Khandaq";
        // We don't know what future versions have done, we have to disable db access until we re-upgrade
        return false;
    } else if (databaseSchemaVersion == SCHEMA_VERSION) {
        // No work to do
        return true;
    }

    using DbSchemaUpgradeFn = bool (*)(RawDatabase&);
    std::vector<DbSchemaUpgradeFn> upgradeFns = {dbSchema0to1,           dbSchema1to2,
                                                 dbSchema2to3,           dbSchema3to4,
                                                 dbSchema4to5,           dbSchema5to6,
                                                 dbSchema6to7,           dbSchema7to8,
                                                 dbSchema8to9,           dbSchema9to10,
                                                 DbTo11::dbSchema10to11, dbSchema11to12,
                                                 dbSchema12to13,         dbSchema13to14,
                                                 dbSchema14to15,         dbSchema15to16,
                                                 dbSchema16to17,         dbSchema17to18,
                                                 dbSchema18to19,         dbSchema19to20,
                                                 dbSchema20to21,         dbSchema21to22};

    assert(databaseSchemaVersion < static_cast<int>(upgradeFns.size()));
    assert(upgradeFns.size() == SCHEMA_VERSION);

    for (int64_t i = databaseSchemaVersion; i < static_cast<int>(upgradeFns.size()); ++i) {
        auto const newDbVersion = i + 1;
        if (!upgradeFns[i](*db)) {
            qCritical() << "Failed to upgrade db to schema version " << newDbVersion << " aborting";
            return false;
        }
        qDebug() << "Database upgraded incrementally to schema version " << newDbVersion;
    }

    qInfo() << "Database upgrade finished (databaseSchemaVersion" << databaseSchemaVersion << "->"
            << SCHEMA_VERSION << ")";
    return true;
}

bool DbUpgrader::createCurrentSchema(RawDatabase& db)
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(QStringLiteral(
        "CREATE TABLE authors (id INTEGER PRIMARY KEY, "
        "public_key BLOB NOT NULL UNIQUE);"
        "CREATE TABLE chats (id INTEGER PRIMARY KEY, "
        "uuid BLOB NOT NULL UNIQUE);"
        "CREATE TABLE aliases (id INTEGER PRIMARY KEY, "
        "owner INTEGER, "
        "display_name BLOB NOT NULL, "
        "UNIQUE(owner, display_name), "
        "FOREIGN KEY (owner) REFERENCES authors(id));"
        "CREATE TABLE history "
        "(id INTEGER PRIMARY KEY, "
        "message_type CHAR(1) NOT NULL DEFAULT 'T' CHECK (message_type in ('T','F','S')), "
        "timestamp INTEGER NOT NULL, "
        "chat_id INTEGER NOT NULL, "
        // Message subtypes want to reference the following as a foreign key. Foreign keys must be
        // guaranteed to be unique. Since an ID is already unique, id + message type is also unique
        "UNIQUE (id, message_type), "
        "FOREIGN KEY (chat_id) REFERENCES chats(id)); "
        "CREATE TABLE text_messages "
        "(id INTEGER PRIMARY KEY, "
        "message_type CHAR(1) NOT NULL CHECK (message_type = 'T'), "
        "sender_alias INTEGER NOT NULL, "
        // even though technically a message can be null for file transfer, we've opted
        // to just insert an empty string when there's no content, this moderately simplifies
        // implementation as currently our database doesn't have support for optional fields.
        // We would either have to insert "?" or "null" based on if message exists and then
        // ensure that our blob vector always has the right number of fields. Better to just
        // leave this as NOT NULL for now.
        "message BLOB NOT NULL, "
        "FOREIGN KEY (id, message_type) REFERENCES history(id, message_type), "
        "FOREIGN KEY (sender_alias) REFERENCES aliases(id)); "
        "CREATE TABLE file_transfers "
        "(id INTEGER PRIMARY KEY, "
        "message_type CHAR(1) NOT NULL CHECK (message_type = 'F'), "
        "sender_alias INTEGER NOT NULL, "
        "file_restart_id BLOB NOT NULL, "
        "file_name BLOB NOT NULL, "
        "file_path BLOB NOT NULL, "
        "file_hash BLOB NOT NULL, "
        "file_size INTEGER NOT NULL, "
        "direction INTEGER NOT NULL, "
        "file_state INTEGER NOT NULL, "
        "FOREIGN KEY (id, message_type) REFERENCES history(id, message_type), "
        "FOREIGN KEY (sender_alias) REFERENCES aliases(id)); "
        "CREATE TABLE system_messages "
        "(id INTEGER PRIMARY KEY, "
        "message_type CHAR(1) NOT NULL CHECK (message_type = 'S'), "
        "system_message_type INTEGER NOT NULL, "
        "arg1 BLOB, "
        "arg2 BLOB, "
        "arg3 BLOB, "
        "arg4 BLOB, "
        "FOREIGN KEY (id, message_type) REFERENCES history(id, message_type)); "
        "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY, "
        "required_extensions INTEGER NOT NULL DEFAULT 0, "
        "FOREIGN KEY (id) REFERENCES history(id));"
        "CREATE TABLE broken_messages (id INTEGER PRIMARY KEY, "
        "reason INTEGER NOT NULL DEFAULT 0, "
        "FOREIGN KEY (id) REFERENCES history(id));"));
    // sqlite doesn't support including the index as part of the CREATE TABLE statement, so add a second query
    queries += RawDatabase::Query(
        "CREATE INDEX chat_id_idx on history (chat_id);");
    queries += outboxAndNotesSchema();
    queries += msgV3Schema();
    queries += deletedMessagesSchema();
    queries += notesEditedSchema();
    queries += ownSentSchema();
    queries += chatBadgesSchema();
    queries += firstHandSchema();
    queries += notesFilesSchema();
    queries += autoDeleteSchema();
    queries += sentAtSchema();
    queries += fileSentAtSchema();
    queries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = %1;").arg(SCHEMA_VERSION));
    return db.execNow(queries);
}

bool DbUpgrader::isNewDb(std::shared_ptr<RawDatabase>& db, bool& success)
{
    bool newDb;
    if (!db->execNow(RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master;",
                                        [&](const QVector<QVariant>& row) {
                                            newDb = row[0].toLongLong() == 0;
                                        }))) {
        db.reset();
        success = false;
        return false;
    }
    success = true;
    return newDb;
}

bool DbUpgrader::dbSchema0to1(RawDatabase& db)
{
    QVector<RawDatabase::Query> queries;
    queries += RawDatabase::Query(QStringLiteral("CREATE TABLE file_transfers "
                                                 "(id INTEGER PRIMARY KEY, "
                                                 "chat_id INTEGER NOT NULL, "
                                                 "file_restart_id BLOB NOT NULL, "
                                                 "file_name BLOB NOT NULL, "
                                                 "file_path BLOB NOT NULL, "
                                                 "file_hash BLOB NOT NULL, "
                                                 "file_size INTEGER NOT NULL, "
                                                 "direction INTEGER NOT NULL, "
                                                 "file_state INTEGER NOT NULL);"));
    queries += RawDatabase::Query(QStringLiteral("ALTER TABLE history ADD file_id INTEGER;"));
    queries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 1;"));
    return db.execNow(queries);
}

bool DbUpgrader::dbSchema1to2(RawDatabase& db)
{
    // Any faux_offline_pending message, in a chat that has newer delivered
    // message is decided to be broken. It must be moved from
    // faux_offline_pending to broken_messages

    // the last non-pending message in each chat
    QString lastDeliveredQuery =
        QString("SELECT chat_id, MAX(history.id) FROM "
                "history JOIN peers chat ON chat_id = chat.id "
                "LEFT JOIN faux_offline_pending ON history.id = faux_offline_pending.id "
                "WHERE faux_offline_pending.id IS NULL "
                "GROUP BY chat_id;");

    QVector<RawDatabase::Query> upgradeQueries;
    upgradeQueries += RawDatabase::Query(QStringLiteral("CREATE TABLE broken_messages "
                                                        "(id INTEGER PRIMARY KEY);"));

    auto rowCallback = [&upgradeQueries](const QVector<QVariant>& row) {
        auto chatId = row[0].toLongLong();
        auto lastDeliveredHistoryId = row[1].toLongLong();

        upgradeQueries += QString("INSERT INTO broken_messages "
                                  "SELECT faux_offline_pending.id FROM "
                                  "history JOIN faux_offline_pending "
                                  "ON faux_offline_pending.id = history.id "
                                  "WHERE history.chat_id=%1 "
                                  "AND history.id < %2;")
                              .arg(chatId)
                              .arg(lastDeliveredHistoryId);
    };
    // note this doesn't modify the db, just generate new queries, so is safe
    // to run outside of our upgrade transaction
    if (!db.execNow({lastDeliveredQuery, rowCallback})) {
        return false;
    }

    upgradeQueries += QString("DELETE FROM faux_offline_pending "
                              "WHERE id in ("
                              "SELECT id FROM broken_messages);");

    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 2;"));

    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema2to3(RawDatabase& db)
{
    // Any faux_offline_pending message with the content "/me " are action
    // messages that qTox previously let a user enter, but that will cause an
    // action type message to be sent to toxcore, with 0 length, which will
    // always fail. They must be be moved from faux_offline_pending to broken_messages
    // to avoid qTox from erroring trying to send them on every connect

    const QString emptyActionMessageString = "/me ";

    QVector<RawDatabase::Query> upgradeQueries;
    upgradeQueries += RawDatabase::Query{QString("INSERT INTO broken_messages "
                                                 "SELECT faux_offline_pending.id FROM "
                                                 "history JOIN faux_offline_pending "
                                                 "ON faux_offline_pending.id = history.id "
                                                 "WHERE history.message = ?;"),
                                         {emptyActionMessageString.toUtf8()}};

    upgradeQueries += QString("DELETE FROM faux_offline_pending "
                              "WHERE id in ("
                              "SELECT id FROM broken_messages);");

    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 3;"));

    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema3to4(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries;
    upgradeQueries += RawDatabase::Query{QString("CREATE INDEX chat_id_idx on history (chat_id);")};

    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 4;"));

    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema4to5(RawDatabase& db)
{
    // add foreign key contrains to database tables. sqlite doesn't support advanced alter table
    // commands, so instead we need to copy data to new tables with the foreign key contraints:
    // http://www.sqlitetutorial.net/sqlite-alter-table/
    QVector<RawDatabase::Query> upgradeQueries;
    addForeignKeyToAlias(upgradeQueries);
    addForeignKeyToHistory(upgradeQueries);
    addForeignKeyToFauxOfflinePending(upgradeQueries);
    addForeignKeyToBrokenMessages(upgradeQueries);
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 5;"));
    auto transactionPass = db.execNow(upgradeQueries);
    if (transactionPass) {
        db.execNow("VACUUM;"); // after copying all the tables and deleting the old ones, our db file is half empty.
    }
    return transactionPass;
}

bool DbUpgrader::dbSchema5to6(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries;

    upgradeQueries += RawDatabase::Query{QString("ALTER TABLE faux_offline_pending "
                                                 "ADD COLUMN required_extensions INTEGER NOT NULL "
                                                 "DEFAULT 0;")};

    upgradeQueries += RawDatabase::Query{QString("ALTER TABLE broken_messages "
                                                 "ADD COLUMN reason INTEGER NOT NULL "
                                                 "DEFAULT 0;")};

    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 6;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema6to7(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries;

    // Cannot add UNIQUE(id, message_type) to history table without creating a new one. Create a new history table
    upgradeQueries += RawDatabase::Query(
        "CREATE TABLE history_new (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL DEFAULT "
        "'T' CHECK (message_type in ('T','F','S')), timestamp INTEGER NOT NULL, chat_id INTEGER "
        "NOT NULL, UNIQUE (id, message_type), FOREIGN KEY (chat_id) REFERENCES peers(id))");

    // Create new text_messages table. We will split messages out of history and insert them into this new table
    upgradeQueries += RawDatabase::Query(
        "CREATE TABLE text_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL CHECK "
        "(message_type = 'T'), sender_alias INTEGER NOT NULL, message BLOB NOT NULL, FOREIGN KEY "
        "(id, message_type) REFERENCES history_new(id, message_type), FOREIGN KEY (sender_alias) "
        "REFERENCES aliases(id))");

    // Cannot add a FOREIGN KEY to the file_transfers table without creating a new one. Create a new file_transfers table
    upgradeQueries += RawDatabase::Query(
        "CREATE TABLE file_transfers_new (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL "
        "CHECK (message_type = 'F'), sender_alias INTEGER NOT NULL, file_restart_id BLOB NOT NULL, "
        "file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size "
        "INTEGER NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL, FOREIGN KEY "
        "(id, message_type) REFERENCES history_new(id, message_type), FOREIGN KEY (sender_alias) "
        "REFERENCES aliases(id))");

    upgradeQueries +=
        RawDatabase::Query("INSERT INTO history_new SELECT id, 'T' AS message_type, timestamp, "
                           "chat_id FROM history WHERE history.file_id IS NULL");

    upgradeQueries +=
        RawDatabase::Query("INSERT INTO text_messages SELECT id, 'T' AS message_type, "
                           "sender_alias, message FROM history WHERE history.file_id IS NULL");

    upgradeQueries +=
        RawDatabase::Query("INSERT INTO history_new SELECT id, 'F' AS message_type, timestamp, "
                           "chat_id FROM history WHERE history.file_id IS NOT NULL");

    upgradeQueries += RawDatabase::Query(
        "INSERT INTO file_transfers_new (id, message_type, sender_alias, file_restart_id, "
        "file_name, file_path, file_hash, file_size, direction, file_state) SELECT history.id, 'F' "
        "as message_type, history.sender_alias, file_transfers.file_restart_id, "
        "file_transfers.file_name, file_transfers.file_path, file_transfers.file_hash, "
        "file_transfers.file_size, file_transfers.direction, file_transfers.file_state FROM "
        "history INNER JOIN file_transfers on history.file_id = file_transfers.id WHERE "
        "history.file_id IS NOT NULL");

    upgradeQueries += RawDatabase::Query(
        "CREATE TABLE system_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL CHECK "
        "(message_type = 'S'), system_message_type INTEGER NOT NULL, arg1 BLOB, arg2 BLOB, arg3 "
        "BLOB, arg4 BLOB, "
        "FOREIGN KEY (id, message_type) REFERENCES history_new(id, message_type))");

    // faux_offline_pending needs to be re-created to reference the new history table
    upgradeQueries += RawDatabase::Query(
        "CREATE TABLE faux_offline_pending_new (id INTEGER PRIMARY KEY, required_extensions "
        "INTEGER NOT NULL DEFAULT 0, FOREIGN KEY (id) REFERENCES history_new(id))");
    upgradeQueries += RawDatabase::Query("INSERT INTO faux_offline_pending_new SELECT id, "
                                         "required_extensions FROM faux_offline_pending");
    upgradeQueries += RawDatabase::Query("DROP TABLE faux_offline_pending");
    upgradeQueries +=
        RawDatabase::Query("ALTER TABLE faux_offline_pending_new RENAME TO faux_offline_pending");

    // broken_messages needs to be re-created to reference the new history table
    upgradeQueries += RawDatabase::Query(
        "CREATE TABLE broken_messages_new (id INTEGER PRIMARY KEY, reason INTEGER NOT NULL DEFAULT "
        "0, FOREIGN KEY (id) REFERENCES history_new(id))");
    upgradeQueries += RawDatabase::Query(
        "INSERT INTO broken_messages_new SELECT id, reason FROM broken_messages");
    upgradeQueries += RawDatabase::Query("DROP TABLE broken_messages");
    upgradeQueries +=
        RawDatabase::Query("ALTER TABLE broken_messages_new RENAME TO broken_messages");

    // Everything referencing old history should now be gone
    upgradeQueries += RawDatabase::Query("DROP TABLE history");
    upgradeQueries += RawDatabase::Query("ALTER TABLE history_new RENAME TO history");

    // Drop file transfers late since history depends on it
    upgradeQueries += RawDatabase::Query("DROP TABLE file_transfers");
    upgradeQueries += RawDatabase::Query("ALTER TABLE file_transfers_new RENAME TO file_transfers");

    upgradeQueries += RawDatabase::Query("CREATE INDEX chat_id_idx on history (chat_id);");

    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 7;"));

    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema7to8(RawDatabase& db)
{
    // Dummy upgrade. This upgrade does not change the schema, however on
    // version 7 if qtox saw a system message it would assert and crash. This
    // upgrade ensures that old versions of qtox do not try to load the new
    // database

    QVector<RawDatabase::Query> upgradeQueries;
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 8;"));

    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema8to9(RawDatabase& db)
{
    // not technically a schema update, but still a database version update based on healing invalid user data
    // we added ourself in the peers table by ToxId isntead of ToxPk. Heal this over-length entry.
    QVector<RawDatabase::Query> upgradeQueries;
    const auto badPeers = getInvalidPeers(db);
    mergeDuplicatePeers(upgradeQueries, db, badPeers);
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 9;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema9to10(RawDatabase& db)
{
    // not technically a schema update, but still a database version update based on healing invalid user data.
    // We inserted some empty resume_file_id's due to #6553. Heal the under-length entries.
    // The resume file ID isn't actually used for loaded files at this time, so we can heal it to an arbitrary
    // value of full length.
    constexpr int resumeFileIdLengthNow = 32;
    QByteArray dummyResumeId(resumeFileIdLengthNow, 0);
    QVector<RawDatabase::Query> upgradeQueries;
    upgradeQueries += RawDatabase::Query(QStringLiteral("UPDATE file_transfers SET file_restart_id = ? WHERE LENGTH(file_restart_id) != 32;"),
        {dummyResumeId});
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 10;"));
    return db.execNow(upgradeQueries);
}

/**
 * @brief Adds the outgoing queue and the saved messages, and moves the messages that wait in the
 * history (faux_offline_pending) into the queue, oldest first, still linked to their history rows.
 * The history tables stay as they are.
 */
bool DbUpgrader::dbSchema11to12(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = outboxAndNotesSchema();
    upgradeQueries += RawDatabase::Query(
        QStringLiteral("INSERT INTO outbox (chat_uuid, timestamp, message, required_extensions, "
                       "history_id, state) "
                       "SELECT chats.uuid, history.timestamp, text_messages.message, "
                       "faux_offline_pending.required_extensions, history.id, 0 "
                       "FROM faux_offline_pending "
                       "JOIN history ON history.id = faux_offline_pending.id "
                       "JOIN text_messages ON text_messages.id = history.id "
                       "JOIN chats ON chats.id = history.chat_id "
                       "ORDER BY history.id;"));
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 12;"));
    return db.execNow(upgradeQueries);
}

/**
 * @brief KHANDAQ (0.2.57): adds the msgV3 ids (msgV3Schema). The texts already there keep none.
 */
bool DbUpgrader::dbSchema12to13(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = msgV3Schema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 13;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema13to14(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = deletedMessagesSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 14;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema14to15(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = notesEditedSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 15;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema15to16(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = ownSentSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 16;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema16to17(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = chatBadgesSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 17;"));
    return db.execNow(upgradeQueries);
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): adds the first-hand marks (firstHandSchema), from now.
 * The rows already there keep none, and are never served.
 */
bool DbUpgrader::dbSchema17to18(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = firstHandSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 18;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema18to19(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = notesFilesSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 19;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema19to20(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = autoDeleteSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 20;"));
    return db.execNow(upgradeQueries);
}

/**
 * @brief KHANDAQ (inbox #198): adds the moment a text of a person says it was sent (sentAtSchema). The
 * texts already there keep none, and are shown by when they came, as before.
 */
bool DbUpgrader::dbSchema20to21(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = sentAtSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 21;"));
    return db.execNow(upgradeQueries);
}

bool DbUpgrader::dbSchema21to22(RawDatabase& db)
{
    QVector<RawDatabase::Query> upgradeQueries = fileSentAtSchema();
    upgradeQueries += RawDatabase::Query(QStringLiteral("PRAGMA user_version = 22;"));
    return db.execNow(upgradeQueries);
}

void DbUpgrader::mergeDuplicatePeers(QVector<RawDatabase::Query>& upgradeQueries, RawDatabase& db,
                         std::vector<BadEntry> badPeers)
{
    for (const auto& badPeer : badPeers) {
        const RowId goodPeerId = getValidPeerRow(db, ToxPk{badPeer.toxId.left(64)});
        const auto aliasDuplicates = getDuplicateAliasRows(db, goodPeerId, badPeer.row);
        mergeAndDeleteAlias(upgradeQueries, aliasDuplicates.goodAliasRow, aliasDuplicates.badAliasRows);
        mergeAndDeletePeer(upgradeQueries, goodPeerId, badPeer.row);
    }
}
