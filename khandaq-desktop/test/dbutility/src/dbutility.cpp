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

#include "dbutility/dbutility.h"
#include "src/persistence/db/rawdatabase.h"

#include <QTest>

#include <array>
#include <algorithm>
#include <vector>

const std::array<QString,11> DbUtility::testFileList =
    {"testCreation.db", "testIsNewDbTrue.db", "testIsNewDbFalse.db",
     "test0to1.db",     "test1to2.db",        "test2to3.db",
     "test3to4.db",     "test4to5.db",        "test5to6.db",
     "test6to7.db",     "test9to10.db"};

// db schemas can be select with "SELECT name, sql FROM sqlite_master;" on the database.
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema0 {
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB NOT NULL, UNIQUE(owner, display_name))"},
    {"faux_offline_pending", "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY)"},
    {"history", "CREATE TABLE history (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, sender_alias INTEGER NOT NULL, message BLOB NOT NULL)"},
    {"peers", "CREATE TABLE peers (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL UNIQUE)"}
};

// added file transfer history
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema1 {
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB NOT NULL, UNIQUE(owner, display_name))"},
    {"faux_offline_pending", "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY)"},
    {"file_transfers", "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL, file_restart_id BLOB NOT NULL, file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size INTEGER NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL)"},
    {"history", "CREATE TABLE history (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, sender_alias INTEGER NOT NULL, message BLOB NOT NULL, file_id INTEGER)"},
    {"peers", "CREATE TABLE peers (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL UNIQUE)"}
};

// move stuck faux offline messages do a table of "broken" messages
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema2 {
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB NOT NULL, UNIQUE(owner, display_name))"},
    {"faux_offline_pending", "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY)"},
    {"file_transfers", "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL, file_restart_id BLOB NOT NULL, file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size INTEGER NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL)"},
    {"history", "CREATE TABLE history (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, sender_alias INTEGER NOT NULL, message BLOB NOT NULL, file_id INTEGER)"},
    {"peers", "CREATE TABLE peers (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL UNIQUE)"},
    {"broken_messages", "CREATE TABLE broken_messages (id INTEGER PRIMARY KEY)"}
};

// move stuck 0-length action messages to the existing "broken_messages" table. Not a real schema upgrade.
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema3 = DbUtility::schema2;

// create index in history table on chat_id to improve query speed. Not a real schema upgrade.
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema4 {
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB NOT NULL, UNIQUE(owner, display_name))"},
    {"faux_offline_pending", "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY)"},
    {"file_transfers", "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL, file_restart_id BLOB NOT NULL, file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size INTEGER NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL)"},
    {"history", "CREATE TABLE history (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, sender_alias INTEGER NOT NULL, message BLOB NOT NULL, file_id INTEGER)"},
    {"peers", "CREATE TABLE peers (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL UNIQUE)"},
    {"broken_messages", "CREATE TABLE broken_messages (id INTEGER PRIMARY KEY)"},
    {"chat_id_idx", "CREATE INDEX chat_id_idx on history (chat_id)"}
};

// added foreign keys
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema5 {
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB NOT NULL, UNIQUE(owner, display_name), FOREIGN KEY (owner) REFERENCES peers(id))"},
    {"faux_offline_pending", "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY, FOREIGN KEY (id) REFERENCES history(id))"},
    {"file_transfers", "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL, file_restart_id BLOB NOT NULL, file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size INTEGER NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL)"},
    {"history", "CREATE TABLE history (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, sender_alias INTEGER NOT NULL, message BLOB NOT NULL, file_id INTEGER, FOREIGN KEY (file_id) REFERENCES file_transfers(id), FOREIGN KEY (chat_id) REFERENCES peers(id), FOREIGN KEY (sender_alias) REFERENCES aliases(id))"},
    {"peers", "CREATE TABLE peers (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL UNIQUE)"},
    {"broken_messages", "CREATE TABLE broken_messages (id INTEGER PRIMARY KEY, FOREIGN KEY (id) REFERENCES history(id))"},
    {"chat_id_idx", "CREATE INDEX chat_id_idx on history (chat_id)"}
};

// added toxext extensions
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema6 {
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB NOT NULL, UNIQUE(owner, display_name), FOREIGN KEY (owner) REFERENCES peers(id))"},
    {"faux_offline_pending", "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY, required_extensions INTEGER NOT NULL DEFAULT 0, FOREIGN KEY (id) REFERENCES history(id))"},
    {"file_transfers", "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL, file_restart_id BLOB NOT NULL, file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size INTEGER NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL)"},
    {"history", "CREATE TABLE history (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, sender_alias INTEGER NOT NULL, message BLOB NOT NULL, file_id INTEGER, FOREIGN KEY (file_id) REFERENCES file_transfers(id), FOREIGN KEY (chat_id) REFERENCES peers(id), FOREIGN KEY (sender_alias) REFERENCES aliases(id))"},
    {"peers", "CREATE TABLE peers (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL UNIQUE)"},
    {"broken_messages", "CREATE TABLE broken_messages (id INTEGER PRIMARY KEY, reason INTEGER NOT NULL DEFAULT 0, FOREIGN KEY (id) REFERENCES history(id))"},
    {"chat_id_idx", "CREATE INDEX chat_id_idx on history (chat_id)"}
};

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema7 {
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB "
                "NOT NULL, UNIQUE(owner, display_name), FOREIGN KEY (owner) REFERENCES peers(id))"},
    {"faux_offline_pending",
     "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY, required_extensions INTEGER NOT "
     "NULL DEFAULT 0, FOREIGN KEY (id) REFERENCES history(id))"},
    {"file_transfers",
     "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL CHECK "
     "(message_type = 'F'), sender_alias INTEGER NOT NULL, file_restart_id BLOB NOT NULL, "
     "file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size INTEGER "
     "NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL, FOREIGN KEY (id, "
     "message_type) REFERENCES history(id, message_type), FOREIGN KEY (sender_alias) REFERENCES "
     "aliases(id))"},
    {"history",
     "CREATE TABLE history (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL DEFAULT 'T' "
     "CHECK (message_type in ('T','F','S')), timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, "
     "UNIQUE (id, message_type), FOREIGN KEY (chat_id) REFERENCES peers(id))"},
    {"text_messages", "CREATE TABLE text_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) "
                      "NOT NULL CHECK (message_type = 'T'), sender_alias INTEGER NOT NULL, message "
                      "BLOB NOT NULL, FOREIGN KEY (id, message_type) REFERENCES history(id, "
                      "message_type), FOREIGN KEY (sender_alias) REFERENCES aliases(id))"},
    {"peers", "CREATE TABLE peers (id INTEGER PRIMARY KEY, public_key TEXT NOT NULL UNIQUE)"},
    {"broken_messages", "CREATE TABLE broken_messages (id INTEGER PRIMARY KEY, reason INTEGER NOT "
                        "NULL DEFAULT 0, FOREIGN KEY (id) REFERENCES history(id))"},
    {"system_messages",
     "CREATE TABLE system_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL CHECK "
     "(message_type = 'S'), system_message_type INTEGER NOT NULL, arg1 BLOB, arg2 BLOB, arg3 BLOB, arg4 BLOB, "
     "FOREIGN KEY (id, message_type) REFERENCES history(id, message_type))"},
    {"chat_id_idx", "CREATE INDEX chat_id_idx on history (chat_id)"}};

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema9 = DbUtility::schema7;
const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema10 = DbUtility::schema9;

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema11{
    {"aliases", "CREATE TABLE aliases (id INTEGER PRIMARY KEY, owner INTEGER, display_name BLOB "
                "NOT NULL, UNIQUE(owner, display_name), FOREIGN KEY (owner) REFERENCES authors(id))"},
    {"faux_offline_pending",
     "CREATE TABLE faux_offline_pending (id INTEGER PRIMARY KEY, required_extensions INTEGER NOT "
     "NULL DEFAULT 0, FOREIGN KEY (id) REFERENCES history(id))"},
    {"file_transfers",
     "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL CHECK "
     "(message_type = 'F'), sender_alias INTEGER NOT NULL, file_restart_id BLOB NOT NULL, "
     "file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, file_size INTEGER "
     "NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL, FOREIGN KEY (id, "
     "message_type) REFERENCES history(id, message_type), FOREIGN KEY (sender_alias) REFERENCES "
     "aliases(id))"},
    {"history",
     "CREATE TABLE history (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL DEFAULT 'T' "
     "CHECK (message_type in ('T','F','S')), timestamp INTEGER NOT NULL, chat_id INTEGER NOT NULL, "
     "UNIQUE (id, message_type), FOREIGN KEY (chat_id) REFERENCES chats(id))"},
    {"text_messages", "CREATE TABLE text_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) "
                      "NOT NULL CHECK (message_type = 'T'), sender_alias INTEGER NOT NULL, message "
                      "BLOB NOT NULL, FOREIGN KEY (id, message_type) REFERENCES history(id, "
                      "message_type), FOREIGN KEY (sender_alias) REFERENCES aliases(id))"},
    {"chats", "CREATE TABLE chats (id INTEGER PRIMARY KEY, uuid BLOB NOT NULL UNIQUE)"},
    {"authors", "CREATE TABLE authors (id INTEGER PRIMARY KEY, public_key BLOB NOT NULL UNIQUE)"},
    {"broken_messages", "CREATE TABLE broken_messages (id INTEGER PRIMARY KEY, reason INTEGER NOT "
                        "NULL DEFAULT 0, FOREIGN KEY (id) REFERENCES history(id))"},
    {"system_messages",
     "CREATE TABLE system_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL CHECK "
     "(message_type = 'S'), system_message_type INTEGER NOT NULL, arg1 BLOB, arg2 BLOB, arg3 BLOB, arg4 BLOB, "
     "FOREIGN KEY (id, message_type) REFERENCES history(id, message_type))"},
    {"chat_id_idx", "CREATE INDEX chat_id_idx on history (chat_id)"}};

namespace {
std::vector<DbUtility::SqliteMasterEntry>
withOutboxAndNotes(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    schema.push_back(
        {"outbox",
         "CREATE TABLE outbox (id INTEGER PRIMARY KEY, chat_uuid BLOB NOT NULL, timestamp "
         "INTEGER NOT NULL, message BLOB NOT NULL, required_extensions INTEGER NOT NULL "
         "DEFAULT 0, history_id INTEGER UNIQUE, state INTEGER NOT NULL DEFAULT 0, FOREIGN "
         "KEY (history_id) REFERENCES history(id) ON DELETE SET NULL)"});
    schema.push_back({"outbox_chat_idx", "CREATE INDEX outbox_chat_idx on outbox (chat_uuid)"});
    schema.push_back({"notes", "CREATE TABLE notes (id INTEGER PRIMARY KEY, timestamp INTEGER NOT "
                               "NULL, message BLOB NOT NULL)"});
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema12 =
    withOutboxAndNotes(DbUtility::schema11);

namespace {
/**
 * KHANDAQ (0.2.57): the msgV3 ids of schema 13, as ALTER TABLE ADD COLUMN writes them into the SQL
 * of a table: after its last column, before its constraints.
 */
std::vector<DbUtility::SqliteMasterEntry> withMsgV3Ids(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    for (auto& entry : schema) {
        if (entry.name == QStringLiteral("text_messages")) {
            entry.sql = QStringLiteral(
                "CREATE TABLE text_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL "
                "CHECK (message_type = 'T'), sender_alias INTEGER NOT NULL, message BLOB NOT NULL, "
                "msgv3_id BLOB, FOREIGN KEY (id, message_type) REFERENCES history(id, "
                "message_type), FOREIGN KEY (sender_alias) REFERENCES aliases(id))");
        } else if (entry.name == QStringLiteral("outbox")) {
            entry.sql = QStringLiteral(
                "CREATE TABLE outbox (id INTEGER PRIMARY KEY, chat_uuid BLOB NOT NULL, timestamp "
                "INTEGER NOT NULL, message BLOB NOT NULL, required_extensions INTEGER NOT NULL "
                "DEFAULT 0, history_id INTEGER UNIQUE, state INTEGER NOT NULL DEFAULT 0, msgv3_id "
                "BLOB, FOREIGN KEY (history_id) REFERENCES history(id) ON DELETE SET NULL)");
        }
    }
    schema.push_back({"text_messages_msgv3_idx",
                      "CREATE INDEX text_messages_msgv3_idx ON text_messages (msgv3_id) WHERE "
                      "msgv3_id IS NOT NULL"});
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema13 =
    withMsgV3Ids(DbUtility::schema12);

namespace {
/** KHANDAQ (beta feedback 2026-11-22): the deletions of groups kept by schema 14. */
std::vector<DbUtility::SqliteMasterEntry>
withDeletedMessages(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    schema.push_back(
        {"deleted_messages",
         "CREATE TABLE deleted_messages (id INTEGER PRIMARY KEY, chat_uuid BLOB NOT NULL, author "
         "BLOB NOT NULL, anchor INTEGER NOT NULL, anchor_id BLOB NOT NULL, deleted_at INTEGER NOT "
         "NULL, UNIQUE (chat_uuid, anchor, anchor_id, author))"});
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema14 =
    withDeletedMessages(DbUtility::schema13);

namespace {
/**
 * KHANDAQ (beta feedback 2026-11-22): when a saved message was edited, kept by schema 15, as ALTER
 * TABLE ADD COLUMN writes it into the SQL of the table.
 */
std::vector<DbUtility::SqliteMasterEntry>
withNotesEdited(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    for (auto& entry : schema) {
        if (entry.name == QStringLiteral("notes")) {
            entry.sql =
                QStringLiteral("CREATE TABLE notes (id INTEGER PRIMARY KEY, timestamp "
                               "INTEGER NOT NULL, message BLOB NOT NULL, edited_at INTEGER)");
        }
    }
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema15 =
    withNotesEdited(DbUtility::schema14);

namespace {
/**
 * KHANDAQ (inbox #74): the keys we have had in each group and the ledger of the texts we sent,
 * kept by schema 16 in tables of their own.
 */
std::vector<DbUtility::SqliteMasterEntry>
withOwnSentTexts(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    schema.push_back({"own_group_keys",
                      "CREATE TABLE own_group_keys (id INTEGER PRIMARY KEY, chat_id BLOB NOT NULL, "
                      "public_key BLOB NOT NULL, UNIQUE (chat_id, public_key))"});
    schema.push_back({"own_sent_texts",
                      "CREATE TABLE own_sent_texts (id INTEGER PRIMARY KEY, chat_id BLOB NOT NULL, "
                      "message_id INTEGER NOT NULL, author BLOB NOT NULL, sha256 BLOB NOT NULL, "
                      "sent_at INTEGER NOT NULL, UNIQUE (chat_id, message_id))"});
    schema.push_back({"own_sent_texts_order",
                      "CREATE INDEX own_sent_texts_order ON own_sent_texts (chat_id, id)"});
    schema.push_back({"own_sent_groups", "CREATE TABLE own_sent_groups (chat_id BLOB PRIMARY KEY, "
                                         "last_entry INTEGER NOT NULL)"});
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema16 =
    withOwnSentTexts(DbUtility::schema15);

namespace {
/**
 * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions of us,
 * kept by schema 17 in a table of their own (docs/DESIGN-chatlist-badges.md §6).
 */
std::vector<DbUtility::SqliteMasterEntry>
withChatBadges(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    schema.push_back({"chat_badges",
                      "CREATE TABLE chat_badges (id INTEGER PRIMARY KEY, chat_key BLOB NOT NULL, "
                      "entry_key BLOB NOT NULL, kind INTEGER NOT NULL, actor BLOB NOT NULL, "
                      "emoji BLOB NOT NULL, message_ms INTEGER NOT NULL, "
                      "UNIQUE (chat_key, entry_key, kind, actor))"});
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema17 =
    withChatBadges(DbUtility::schema16);

namespace {
/**
 * KHANDAQ (inbox #137, 04.12.2026): the first-hand marks of the rows of groups and when the first
 * run that kept them began, kept by schema 18 in tables of their own.
 */
std::vector<DbUtility::SqliteMasterEntry>
withFirstHandMarks(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    schema.push_back({"first_hand_marks",
                      "CREATE TABLE first_hand_marks (id INTEGER PRIMARY KEY, own INTEGER NOT "
                      "NULL, message_id BLOB NOT NULL, author BLOB NOT NULL, FOREIGN KEY (id) "
                      "REFERENCES history(id) ON DELETE CASCADE)"});
    schema.push_back({"first_hand_start",
                      "CREATE TABLE first_hand_start (id INTEGER PRIMARY KEY CHECK (id = 1), "
                      "started_at INTEGER NOT NULL)"});
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema18 =
    withFirstHandMarks(DbUtility::schema17);

namespace {
/**
 * KHANDAQ (task 14, desktop part 2, G6): the files of the saved messages, kept by schema 19 in the
 * notes, as ALTER TABLE ADD COLUMN writes them into the SQL of the table.
 */
std::vector<DbUtility::SqliteMasterEntry>
withNotesFiles(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    for (auto& entry : schema) {
        if (entry.name == QStringLiteral("notes")) {
            entry.sql = QStringLiteral(
                "CREATE TABLE notes (id INTEGER PRIMARY KEY, timestamp INTEGER NOT NULL, message "
                "BLOB NOT NULL, edited_at INTEGER, file_name BLOB, file_path BLOB, file_size "
                "INTEGER, file_id BLOB)");
        }
    }
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema19 =
    withNotesFiles(DbUtility::schema18);

namespace {
/** KHANDAQ (task 31, docs/AUTO-DELETE.md): the timers and the ends of auto-delete, schema 20. */
std::vector<DbUtility::SqliteMasterEntry>
withAutoDelete(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    schema.push_back({"auto_delete_timer",
                      "CREATE TABLE auto_delete_timer (chat TEXT PRIMARY KEY NOT NULL, period INTEGER "
                      "NOT NULL DEFAULT 0, version INTEGER NOT NULL DEFAULT 0, changer INTEGER NOT NULL "
                      "DEFAULT 0, at INTEGER NOT NULL DEFAULT 0, by_default INTEGER NOT NULL DEFAULT 0, "
                      "confirmed INTEGER NOT NULL DEFAULT 1, sent_at INTEGER NOT NULL DEFAULT 0, "
                      "changes TEXT NOT NULL DEFAULT '', own_period INTEGER NOT NULL DEFAULT 0)"});
    schema.push_back({"auto_delete_end",
                      "CREATE TABLE auto_delete_end (entry TEXT PRIMARY KEY NOT NULL, chat TEXT NOT "
                      "NULL, kind INTEGER NOT NULL DEFAULT 1, author TEXT NOT NULL DEFAULT '', time "
                      "INTEGER NOT NULL DEFAULT 0, anchor BLOB, expires INTEGER NOT NULL, final INTEGER "
                      "NOT NULL DEFAULT 0, path BLOB, bytes INTEGER NOT NULL DEFAULT -1, modified "
                      "INTEGER NOT NULL DEFAULT -1, sent INTEGER NOT NULL DEFAULT 0, period INTEGER NOT "
                      "NULL DEFAULT 0)"});
    schema.push_back({"auto_delete_end_expires",
                      "CREATE INDEX auto_delete_end_expires ON auto_delete_end (expires)"});
    schema.push_back({"auto_delete_end_anchor",
                      "CREATE INDEX auto_delete_end_anchor ON auto_delete_end (chat, anchor)"});
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema20 =
    withAutoDelete(DbUtility::schema19);

namespace {
/**
 * KHANDAQ (inbox #198): when a text of a person says it was sent, schema 21, as ALTER TABLE ADD
 * COLUMN writes it into the SQL of the table: after its last column, before its constraints.
 */
std::vector<DbUtility::SqliteMasterEntry> withSentAt(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    for (auto& entry : schema) {
        if (entry.name == QStringLiteral("text_messages")) {
            entry.sql = QStringLiteral(
                "CREATE TABLE text_messages (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL "
                "CHECK (message_type = 'T'), sender_alias INTEGER NOT NULL, message BLOB NOT NULL, "
                "msgv3_id BLOB, sent_at INTEGER, FOREIGN KEY (id, message_type) REFERENCES "
                "history(id, message_type), FOREIGN KEY (sender_alias) REFERENCES aliases(id))");
        }
    }
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema21 = withSentAt(DbUtility::schema20);

namespace {
/**
 * KHANDAQ (GRP-24): when a file of a member of a group says it was sent, schema 22, as ALTER TABLE
 * ADD COLUMN writes it into the SQL of the table: after its last column, before its constraints.
 */
std::vector<DbUtility::SqliteMasterEntry> withFileSentAt(std::vector<DbUtility::SqliteMasterEntry> schema)
{
    for (auto& entry : schema) {
        if (entry.name == QStringLiteral("file_transfers")) {
            entry.sql = QStringLiteral(
                "CREATE TABLE file_transfers (id INTEGER PRIMARY KEY, message_type CHAR(1) NOT NULL "
                "CHECK (message_type = 'F'), sender_alias INTEGER NOT NULL, file_restart_id BLOB NOT "
                "NULL, file_name BLOB NOT NULL, file_path BLOB NOT NULL, file_hash BLOB NOT NULL, "
                "file_size INTEGER NOT NULL, direction INTEGER NOT NULL, file_state INTEGER NOT NULL, "
                "sent_at INTEGER, FOREIGN KEY (id, message_type) REFERENCES history(id, message_type), "
                "FOREIGN KEY (sender_alias) REFERENCES aliases(id))");
        }
    }
    return schema;
}
} // namespace

const std::vector<DbUtility::SqliteMasterEntry> DbUtility::schema22 =
    withFileSentAt(DbUtility::schema21);

void DbUtility::createSchemaAtVersion(std::shared_ptr<RawDatabase> db, const std::vector<DbUtility::SqliteMasterEntry>& schema)
{
    QVector<RawDatabase::Query> queries;
    for (auto const& entry : schema) {
        queries += entry.sql;
    }
    QVERIFY(db->execNow(queries));
}

bool DbUtility::SqliteMasterEntry::operator==(const DbUtility::SqliteMasterEntry& rhs) const
{
    return name == rhs.name &&
        sql == rhs.sql;
}

void DbUtility::verifyDb(std::shared_ptr<RawDatabase> db, const std::vector<DbUtility::SqliteMasterEntry>& expectedSql)
{
    QVERIFY(db->execNow(RawDatabase::Query(QStringLiteral(
        "SELECT name, sql FROM sqlite_master;"),
        [&](const QVector<QVariant>& row) {
            const QString tableName = row[0].toString();
            if (row[1].isNull()) {
                // implicit indexes are automatically created for primary key constraints and unique constraints
                // so their existence is already covered by the table creation SQL
                return;
            }
            QString tableSql = row[1].toString();
            // table and column names can be quoted. UPDATE TEABLE automatically quotes the new names, but this
            // has no functional impact on the schema. Strip quotes for comparison so that our created schema
            // matches schema made from UPDATE TABLEs.
            const QString unquotedTableSql = tableSql.remove("\"");
            SqliteMasterEntry entry{tableName, unquotedTableSql};
            QVERIFY(std::find(expectedSql.begin(), expectedSql.end(), entry) != expectedSql.end());
        })));
}
