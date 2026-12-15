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

#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/db/upgrades/dbupgrader.h"
#include "src/core/toxfile.h"

#include "dbutility/dbutility.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QDateTime>
#include <QString>
#include <QTemporaryFile>
#include <QtTest/QtTest>

#include <algorithm>
#include <array>
#include <memory>

namespace {
bool insertFileId(RawDatabase& db, int row, bool valid)
{
    QByteArray validResumeId(32, 1);
    QByteArray invalidResumeId;

    QByteArray resumeId;
    if (valid) {
        resumeId = validResumeId;
    } else {
        resumeId = invalidResumeId;
    }

    QVector<RawDatabase::Query> upgradeQueries;
    upgradeQueries += RawDatabase::Query(
        QString("INSERT INTO file_transfers "
        "    (id, message_type, sender_alias, "
        "    file_restart_id, file_name, file_path, "
        "    file_hash, file_size, direction, file_state) "
        "VALUES ( "
        "    %1, "
        "    'F', "
        "    1, "
        "    ?, "
        "    %2, "
        "    %3, "
        "    %4, "
        "    1, "
        "    1, "
        "    %5 "
        ");")
        .arg(row)
        .arg("\"fooname\"")
        .arg("\"foo/path\"")
        .arg("\"foohash\"")
        .arg(ToxFile::CANCELED)
        , {resumeId});
    return db.execNow(upgradeQueries);
}

class MockMessageBoxManager : public IMessageBoxManager
{
public:
    ~MockMessageBoxManager() override = default;
    void showInfo(const QString& title, const QString& msg) override {
        std::ignore = title;
        std::ignore = msg;
    }
    void showWarning(const QString& title, const QString& msg) override {
        std::ignore = title;
        std::ignore = msg;
    }
    void showError(const QString& title, const QString& msg) override {
        std::ignore = title;
        std::ignore = msg;
        ++errorsShown;
    }
    bool askQuestion(const QString& title, const QString& msg, bool defaultAns = false,
            bool warning = true, bool yesno = true) override {
        std::ignore = title;
        std::ignore = msg;
        std::ignore = warning;
        std::ignore = yesno;
        return defaultAns;
    }
    bool askQuestion(const QString& title, const QString& msg, const QString& button1,
            const QString& button2, bool defaultAns = false, bool warning = true) override {
        std::ignore = title;
        std::ignore = msg;
        std::ignore = button1;
        std::ignore = button2;
        std::ignore = warning;
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo& file) override {
        std::ignore = file;
    }
    int getErrorsShown() {
        return errorsShown;
    }
private:
    int errorsShown = 0;
};

} // namespace

class TestDbSchema : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void testCreation();
    void testIsNewDb();
    void testNewerDb();
    void test0to1();
    void test1to2();
    void test2to3();
    void test3to4();
    void test4to5();
    void test5to6();
    void test6to7();
    // test7to8 omitted, version only upgrade, versions are not verified in this
    // test8to9 omitted, data corruption correction upgrade with no schema change
    void test9to10();
    // test10to11 handled in dbTo11_test
    void test11to12();
    void test12to13();
    void test13to14();
    void test14to15();
    void test15to16();
    void aDatabaseOfSchema15IsUpgradedTo16();
    void test16to17();
    void test17to18();
    void aDatabaseOfSchema16IsUpgradedTo18();
    void test18to19();
    void test19to20();
    void test20to21();
    void test21to22();
    // test suite

private:
    std::unique_ptr<QTemporaryFile> testDatabaseFile;
};

void TestDbSchema::init()
{
    testDatabaseFile = std::unique_ptr<QTemporaryFile>(new QTemporaryFile());
    // fileName is only defined once the file is opened. Since RawDatabase
    // will be openening the file itself not using QFile, open and close it now.
    QVERIFY(testDatabaseFile->open());
    testDatabaseFile->close();
}

void TestDbSchema::cleanup()
{
    testDatabaseFile.reset();
}

void TestDbSchema::testCreation()
{
    QVector<RawDatabase::Query> queries;
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    const qint64 before = QDateTime::currentSecsSinceEpoch();
    QVERIFY(DbUpgrader::createCurrentSchema(*db));
    DbUtility::verifyDb(db, DbUtility::schema22);
    size_t entries = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master WHERE sql IS NOT NULL;",
                           [&](const QVector<QVariant>& row) { entries = row[0].toULongLong(); })));
    QCOMPARE(entries, DbUtility::schema22.size());
    // KHANDAQ (inbox #137, 04.12.2026): a new profile keeps first-hand marks from its first run.
    QVector<qint64> starts;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT started_at FROM first_hand_start;",
        [&](const QVector<QVariant>& row) { starts.append(row[0].toLongLong()); })));
    QCOMPARE(starts.size(), 1);
    QVERIFY(starts[0] >= before);
    QVERIFY(starts[0] <= QDateTime::currentSecsSinceEpoch());
}

void TestDbSchema::testIsNewDb()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    bool success = false;
    bool newDb = DbUpgrader::isNewDb(db, success);
    QVERIFY(success);
    QVERIFY(newDb == true);
    db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema0);
    newDb = DbUpgrader::isNewDb(db, success);
    QVERIFY(success);
    QVERIFY(newDb == false);
}

void TestDbSchema::testNewerDb()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema0);
    int futureSchemaVersion = 1000000;
    db->execNow(
        RawDatabase::Query(QStringLiteral("PRAGMA user_version = %1").arg(futureSchemaVersion)));
    MockMessageBoxManager messageBoxManager;
    bool success = DbUpgrader::dbSchemaUpgrade(db, messageBoxManager);
    QVERIFY(success == false);
    QVERIFY(messageBoxManager.getErrorsShown() == 1);
}

void TestDbSchema::test0to1()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema0);
    QVERIFY(DbUpgrader::dbSchema0to1(*db));
    DbUtility::verifyDb(db, DbUtility::schema1);
}

void TestDbSchema::test1to2()
{
    /*
    Due to a long standing bug, faux offline message have been able to become stuck
    going back years. Because of recent fixes to history loading, faux offline
    messages will correctly all be sent on connection, but this causes an issue of
    long stuck messages suddenly being delivered to a friend, out of context,
    creating a confusing interaction. To work around this, this upgrade moves any
    faux offline messages in a chat that are older than the last successfully
    delivered message, indicating they were stuck, to a new table,
    `broken_messages`, preventing them from ever being sent in the future.

    https://github.com/qTox/qTox/issues/5776
    */

    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema1);

    const QString myPk = "AC18841E56CCDEE16E93E10E6AB2765BE54277D67F1372921B5B418A6B330D3D";
    const QString friend1Pk = "FE34BC6D87B66E958C57BBF205F9B79B62BE0AB8A4EFC1F1BB9EC4D0D8FB0663";
    const QString friend2Pk = "2A1CBCE227549459C0C20F199DB86AD9BCC436D35BAA1825FFD4B9CA3290D200";

    QVector<RawDatabase::Query> queries;
    queries += QString("INSERT INTO peers (id, public_key) VALUES (%1, '%2')").arg(0).arg(myPk);
    queries += QString("INSERT INTO peers (id, public_key) VALUES (%1, '%2')").arg(1).arg(friend1Pk);
    queries += QString("INSERT INTO peers (id, public_key) VALUES (%1, '%2')").arg(2).arg(friend2Pk);

    // friend 1
    // first message in chat is pending - but the second is delivered. This message is "broken"
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (1, 1, 1, ?, 0)",
        {"first message in chat, pending and stuck"}};
    queries += {"INSERT INTO faux_offline_pending (id) VALUES ("
                                        "    last_insert_rowid()"
                                        ");"};
    // second message is delivered, causing the first to be considered broken
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (2, 2, 1, ?, 0)",
        {"second message in chat, delivered"}};

    // third message is pending - this is a normal pending message. It should be untouched.
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (3, 3, 1, ?, 0)",
        {"third message in chat, pending"}};
    queries += {"INSERT INTO faux_offline_pending (id) VALUES ("
                                        "    last_insert_rowid()"
                                        ");"};

    // friend 2
    // first message is delivered.
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (4, 4, 2, ?, 2)",
        {"first message by friend in chat, delivered"}};

    // second message is also delivered.
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (5, 5, 2, ?, 0)",
        {"first message by us in chat, delivered"}};

    // third message is pending, but not broken since there are no delivered messages after it.
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (6, 6, 2, ?, 0)",
        {"last message in chat, by us, pending"}};
    queries += {"INSERT INTO faux_offline_pending (id) VALUES ("
                                        "    last_insert_rowid()"
                                        ");"};

    QVERIFY(db->execNow(queries));
    QVERIFY(DbUpgrader::dbSchema1to2(*db));
    DbUtility::verifyDb(db, DbUtility::schema2);

    long brokenCount = -1;
    RawDatabase::Query brokenCountQuery = {"SELECT COUNT(*) FROM broken_messages;", [&](const QVector<QVariant>& row) {
        brokenCount = row[0].toLongLong();
    }};
    QVERIFY(db->execNow(brokenCountQuery));
    QVERIFY(brokenCount == 1); // only friend 1's first message is "broken"

    int fauxOfflineCount = -1;
    RawDatabase::Query fauxOfflineCountQuery = {"SELECT COUNT(*) FROM faux_offline_pending;", [&](const QVector<QVariant>& row) {
        fauxOfflineCount = row[0].toLongLong();
    }};
    QVERIFY(db->execNow(fauxOfflineCountQuery));
    // both friend 1's third message and friend 2's third message should still be pending.
    //The broken message should no longer be pending.
    QVERIFY(fauxOfflineCount == 2);

    int totalHisoryCount = -1;
    RawDatabase::Query totalHistoryCountQuery = {"SELECT COUNT(*) FROM history;", [&](const QVector<QVariant>& row) {
        totalHisoryCount = row[0].toLongLong();
    }};
    QVERIFY(db->execNow(totalHistoryCountQuery));
    QVERIFY(totalHisoryCount == 6); // all messages should still be in history.
}

void TestDbSchema::test2to3()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema2);

    // since we don't enforce foreign key contraints in the db, we can stick in IDs to other tables
    // to avoid generating proper entries for peers and aliases tables, since they aren't actually
    // relevant for the test.

    QVector<RawDatabase::Query> queries;
    // pending message, should be moved out
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (1, 1, 0, ?, 0)",
        {"/me "}};
    queries += {"INSERT INTO faux_offline_pending (id) VALUES ("
                                        "    last_insert_rowid()"
                                        ");"};

    // non pending message with the content "/me ". Maybe it was sent by a friend using a different client.
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (2, 2, 0, ?, 2)",
        {"/me "}};

    // non pending message sent by us
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (3, 3, 0, ?, 1)",
        {"a normal message"}};

    // pending normal message sent by us
    queries += RawDatabase::Query{
        "INSERT INTO history (id, timestamp, chat_id, message, sender_alias) VALUES (4, 3, 0, ?, 1)",
        {"a normal faux offline message"}};
    queries += {"INSERT INTO faux_offline_pending (id) VALUES ("
                                        "    last_insert_rowid()"
                                        ");"};
    QVERIFY(db->execNow(queries));
    QVERIFY(DbUpgrader::dbSchema2to3(*db));

    long brokenCount = -1;
    RawDatabase::Query brokenCountQuery = {"SELECT COUNT(*) FROM broken_messages;", [&](const QVector<QVariant>& row) {
        brokenCount = row[0].toLongLong();
    }};
    QVERIFY(db->execNow(brokenCountQuery));
    QVERIFY(brokenCount == 1);

    int fauxOfflineCount = -1;
    RawDatabase::Query fauxOfflineCountQuery = {"SELECT COUNT(*) FROM faux_offline_pending;", [&](const QVector<QVariant>& row) {
        fauxOfflineCount = row[0].toLongLong();
    }};
    QVERIFY(db->execNow(fauxOfflineCountQuery));
    QVERIFY(fauxOfflineCount == 1);

    int totalHisoryCount = -1;
    RawDatabase::Query totalHistoryCountQuery = {"SELECT COUNT(*) FROM history;", [&](const QVector<QVariant>& row) {
        totalHisoryCount = row[0].toLongLong();
    }};
    QVERIFY(db->execNow(totalHistoryCountQuery));
    QVERIFY(totalHisoryCount == 4);

    DbUtility::verifyDb(db, DbUtility::schema3);
}

void TestDbSchema::test3to4()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema3);
    QVERIFY(DbUpgrader::dbSchema3to4(*db));
    DbUtility::verifyDb(db, DbUtility::schema4);
}

void TestDbSchema::test4to5()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema4);
    QVERIFY(DbUpgrader::dbSchema4to5(*db));
    DbUtility::verifyDb(db, DbUtility::schema5);
}

void TestDbSchema::test5to6()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema5);
    QVERIFY(DbUpgrader::dbSchema5to6(*db));
    DbUtility::verifyDb(db, DbUtility::schema6);
}

void TestDbSchema::test6to7()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    // foreign_keys are enabled by History constructor and required for this upgrade to work on older sqlite versions
    db->execNow(
        "PRAGMA foreign_keys = ON;");
    createSchemaAtVersion(db, DbUtility::schema6);
    QVERIFY(DbUpgrader::dbSchema6to7(*db));
    DbUtility::verifyDb(db, DbUtility::schema7);
}

void TestDbSchema::test9to10()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema9);

    QVERIFY(insertFileId(*db, 1, true));
    QVERIFY(insertFileId(*db, 2, true));
    QVERIFY(insertFileId(*db, 3, false));
    QVERIFY(insertFileId(*db, 4, true));
    QVERIFY(insertFileId(*db, 5, false));
    QVERIFY(DbUpgrader::dbSchema9to10(*db));
    int numHealed = 0;
    int numUnchanged = 0;
    QVERIFY(db->execNow(RawDatabase::Query("SELECT file_restart_id from file_transfers;",
        [&](const QVector<QVariant>& row) {
        auto resumeId = row[0].toByteArray();
        if (resumeId == QByteArray(32, 0)) {
            ++numHealed;
        } else if (resumeId == QByteArray(32, 1)) {
            ++numUnchanged;
        } else {
            QFAIL("Invalid file_restart_id");
        }
        })));
    QVERIFY(numHealed == 2);
    QVERIFY(numUnchanged == 3);
    verifyDb(db, DbUtility::schema10);
}

/**
 * @brief Messages that wait in the history move to the outgoing queue, oldest first, linked to
 * their history rows; delivered and broken messages stay out of it.
 */
void TestDbSchema::test11to12()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema11);

    const QByteArray chat(32, 'c');
    const QByteArray author(32, 'a');
    QVector<RawDatabase::Query> setup;
    setup += RawDatabase::Query("INSERT INTO chats (id, uuid) VALUES (1, ?);", {chat});
    setup += RawDatabase::Query("INSERT INTO authors (id, public_key) VALUES (1, ?);", {author});
    setup += RawDatabase::Query("INSERT INTO aliases (id, owner, display_name) VALUES (1, 1, ?);",
                                {QByteArray("Amina")});
    const char* texts[] = {"delivered", "first waits", "broken", "second waits"};
    for (int i = 0; i < 4; ++i) {
        setup +=
            RawDatabase::Query(QStringLiteral("INSERT INTO history (id, message_type, timestamp, "
                                              "chat_id) VALUES (%1, 'T', %2, 1);")
                                   .arg(i + 1)
                                   .arg(1000 * (i + 1)));
        setup += RawDatabase::Query(QStringLiteral("INSERT INTO text_messages (id, message_type, "
                                                   "sender_alias, message) VALUES (%1, 'T', 1, ?);")
                                        .arg(i + 1),
                                    {QByteArray(texts[i])});
    }
    setup += RawDatabase::Query(
        "INSERT INTO faux_offline_pending (id, required_extensions) VALUES (2, 0);");
    setup += RawDatabase::Query("INSERT INTO broken_messages (id, reason) VALUES (3, 0);");
    setup += RawDatabase::Query(
        "INSERT INTO faux_offline_pending (id, required_extensions) VALUES (4, 0);");
    QVERIFY(db->execNow(setup));

    QVERIFY(DbUpgrader::dbSchema11to12(*db));
    verifyDb(db, DbUtility::schema12);

    QVector<QVector<QVariant>> rows;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT chat_uuid, timestamp, message, history_id, state FROM outbox ORDER BY id;",
        [&](const QVector<QVariant>& row) { rows << row; })));
    QCOMPARE(rows.size(), 2);
    QCOMPARE(rows[0][0].toByteArray(), chat);
    QCOMPARE(rows[0][1].toLongLong(), 2000);
    QCOMPARE(rows[0][2].toByteArray(), QByteArray("first waits"));
    QCOMPARE(rows[0][3].toLongLong(), 2);
    QCOMPARE(rows[0][4].toInt(), 0);
    QCOMPARE(rows[1][2].toByteArray(), QByteArray("second waits"));
    QCOMPARE(rows[1][3].toLongLong(), 4);

    // The history keeps its pending marks: only the queue is new.
    int pending = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM faux_offline_pending;",
                           [&](const QVector<QVariant>& row) { pending = row[0].toInt(); })));
    QCOMPARE(pending, 2);

    int version = 0;
    QVERIFY(db->execNow(RawDatabase::Query("PRAGMA user_version;", [&](const QVector<QVariant>& row) {
        version = row[0].toInt();
    })));
    QCOMPARE(version, 12);
}

/**
 * @brief KHANDAQ (0.2.57): a database of 0.2.56 gets the msgV3 ids. What it holds stays as it was,
 * without ids: a text and a message waiting in the queue. A text written after keeps its id.
 */
void TestDbSchema::test12to13()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema12);

    const QByteArray chat(32, 'c');
    QVector<RawDatabase::Query> setup;
    setup += RawDatabase::Query("INSERT INTO chats (id, uuid) VALUES (1, ?);", {chat});
    setup += RawDatabase::Query("INSERT INTO authors (id, public_key) VALUES (1, ?);",
                                {QByteArray(32, 'a')});
    setup += RawDatabase::Query("INSERT INTO aliases (id, owner, display_name) VALUES (1, 1, ?);",
                                {QByteArray("Amina")});
    setup += RawDatabase::Query(
        "INSERT INTO history (id, message_type, timestamp, chat_id) VALUES (1, 'T', 1000, 1);");
    setup += RawDatabase::Query("INSERT INTO text_messages (id, message_type, sender_alias, "
                                "message) VALUES (1, 'T', 1, ?);",
                                {QByteArray("from 0.2.56")});
    setup += RawDatabase::Query("INSERT INTO outbox (id, chat_uuid, timestamp, message, "
                                "required_extensions, history_id, state) "
                                "VALUES (1, ?, 1000, ?, 0, 1, 0);",
                                {chat, QByteArray("from 0.2.56")});
    QVERIFY(db->execNow(setup));

    QVERIFY(DbUpgrader::dbSchema12to13(*db));
    verifyDb(db, DbUtility::schema13);
    // verifyDb finds every entry of the database among those of the schema; the count says that
    // none of the schema is missing either.
    size_t entries = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master WHERE sql IS NOT NULL;",
                           [&](const QVector<QVariant>& row) { entries = row[0].toULongLong(); })));
    QCOMPARE(entries, DbUtility::schema13.size());

    QVector<QVector<QVariant>> rows;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT text_messages.message, text_messages.msgv3_id, outbox.message, outbox.msgv3_id "
        "FROM text_messages JOIN outbox ON outbox.history_id = text_messages.id;",
        [&](const QVector<QVariant>& row) { rows << row; })));
    QCOMPARE(rows.size(), 1);
    QCOMPARE(rows[0][0].toByteArray(), QByteArray("from 0.2.56"));
    QVERIFY(rows[0][1].isNull());
    QCOMPARE(rows[0][2].toByteArray(), QByteArray("from 0.2.56"));
    QVERIFY(rows[0][3].isNull());

    const QByteArray msgV3Id(32, 'i');
    QVector<RawDatabase::Query> later;
    later += RawDatabase::Query(
        "INSERT INTO history (id, message_type, timestamp, chat_id) VALUES (2, 'T', 2000, 1);");
    later += RawDatabase::Query("INSERT INTO text_messages (id, message_type, sender_alias, "
                                "message, msgv3_id) VALUES (2, 'T', 1, ?, ?);",
                                {QByteArray("from 0.2.57"), msgV3Id});
    QVERIFY(db->execNow(later));
    qint64 found = -1;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT id FROM text_messages WHERE msgv3_id = ?;", {msgV3Id},
                           [&](const QVector<QVariant>& row) { found = row[0].toLongLong(); })));
    QCOMPARE(found, qint64{2});

    int version = 0;
    QVERIFY(db->execNow(RawDatabase::Query("PRAGMA user_version;", [&](const QVector<QVariant>& row) {
        version = row[0].toInt();
    })));
    QCOMPARE(version, 13);
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): a database of 0.2.68 gets the table of the deletions
 * of groups, empty; what it holds stays as it was. A deletion is kept once.
 */
void TestDbSchema::test13to14()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema13);

    const QByteArray chat(32, 'c');
    QVector<RawDatabase::Query> setup;
    setup += RawDatabase::Query("INSERT INTO chats (id, uuid) VALUES (1, ?);", {chat});
    setup += RawDatabase::Query("INSERT INTO authors (id, public_key) VALUES (1, ?);",
                                {QByteArray(32, 'a')});
    setup += RawDatabase::Query("INSERT INTO aliases (id, owner, display_name) VALUES (1, 1, ?);",
                                {QByteArray("Amina")});
    setup += RawDatabase::Query(
        "INSERT INTO history (id, message_type, timestamp, chat_id) VALUES (1, 'T', 1000, 1);");
    setup += RawDatabase::Query("INSERT INTO text_messages (id, message_type, sender_alias, "
                                "message) VALUES (1, 'T', 1, ?);",
                                {QByteArray("from 0.2.68")});
    QVERIFY(db->execNow(setup));

    QVERIFY(DbUpgrader::dbSchema13to14(*db));
    verifyDb(db, DbUtility::schema14);
    size_t entries = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master WHERE sql IS NOT NULL;",
                           [&](const QVector<QVariant>& row) { entries = row[0].toULongLong(); })));
    QCOMPARE(entries, DbUtility::schema14.size());

    QByteArray kept;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT message FROM text_messages WHERE id = 1;",
                           [&](const QVector<QVariant>& row) { kept = row[0].toByteArray(); })));
    QCOMPARE(kept, QByteArray("from 0.2.68"));
    int deletions = -1;
    const auto countDeletions =
        RawDatabase::Query("SELECT COUNT(*) FROM deleted_messages;",
                           [&](const QVector<QVariant>& row) { deletions = row[0].toInt(); });
    QVERIFY(db->execNow(countDeletions));
    QCOMPARE(deletions, 0);

    const QByteArray author(32, 'a');
    const QByteArray textId("\x01\x02\x03\x04", 4);
    const auto deletion = RawDatabase::Query(
        "INSERT OR IGNORE INTO deleted_messages (chat_uuid, author, anchor, anchor_id, deleted_at) "
        "VALUES (?, ?, 0, ?, 5000);",
        {chat, author, textId});
    QVERIFY(db->execNow(deletion));
    QVERIFY(db->execNow(deletion));
    QVERIFY(db->execNow(countDeletions));
    QCOMPARE(deletions, 1);

    int version = 0;
    QVERIFY(db->execNow(RawDatabase::Query("PRAGMA user_version;", [&](const QVector<QVariant>& row) {
        version = row[0].toInt();
    })));
    QCOMPARE(version, 14);
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): a database of schema 14 learns when a saved message
 * was edited; the saved messages it holds stay as they were, never edited.
 */
void TestDbSchema::test14to15()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema14);
    QVERIFY(db->execNow(
        RawDatabase::Query("INSERT INTO notes (id, timestamp, message) VALUES (1, 1000, ?);",
                           {QByteArray("Buy dates")})));

    QVERIFY(DbUpgrader::dbSchema14to15(*db));
    verifyDb(db, DbUtility::schema15);
    size_t entries = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master WHERE sql IS NOT NULL;",
                           [&](const QVector<QVariant>& row) { entries = row[0].toULongLong(); })));
    QCOMPARE(entries, DbUtility::schema15.size());

    QByteArray kept;
    QVariant editedAt{0};
    QVERIFY(db->execNow(RawDatabase::Query("SELECT message, edited_at FROM notes WHERE id = 1;",
                                           [&](const QVector<QVariant>& row) {
                                               kept = row[0].toByteArray();
                                               editedAt = row[1];
                                           })));
    QCOMPARE(kept, QByteArray("Buy dates"));
    QVERIFY(editedAt.isNull());

    int version = 0;
    const auto readVersion = [&](const QVector<QVariant>& row) { version = row[0].toInt(); };
    QVERIFY(db->execNow(RawDatabase::Query("PRAGMA user_version;", readVersion)));
    QCOMPARE(version, 15);
}

namespace {
/** A database of schema 15 as 0.2.91 leaves it: a chat, a text in it and a saved message. */
void fillSchema15(RawDatabase& db)
{
    QVector<RawDatabase::Query> setup;
    setup +=
        RawDatabase::Query("INSERT INTO chats (id, uuid) VALUES (1, ?);", {QByteArray(32, 'c')});
    setup += RawDatabase::Query("INSERT INTO authors (id, public_key) VALUES (1, ?);",
                                {QByteArray(32, 'a')});
    setup += RawDatabase::Query("INSERT INTO aliases (id, owner, display_name) VALUES (1, 1, ?);",
                                {QByteArray("Amina")});
    setup += RawDatabase::Query(
        "INSERT INTO history (id, message_type, timestamp, chat_id) VALUES (1, 'T', 1000, 1);");
    setup += RawDatabase::Query("INSERT INTO text_messages (id, message_type, sender_alias, "
                                "message) VALUES (1, 'T', 1, ?);",
                                {QByteArray("from 0.2.91")});
    setup += RawDatabase::Query("INSERT INTO notes (id, timestamp, message) VALUES (1, 1000, ?);",
                                {QByteArray("Buy dates")});
    QVERIFY(db.execNow(setup));
}

/** What a database of schema 15 held, still there after the upgrade; nothing in the new tables. */
void verifyKeptFrom15(RawDatabase& db)
{
    QByteArray text;
    QVERIFY(db.execNow(
        RawDatabase::Query("SELECT message FROM text_messages WHERE id = 1;",
                           [&](const QVector<QVariant>& row) { text = row[0].toByteArray(); })));
    QCOMPARE(text, QByteArray("from 0.2.91"));
    QByteArray note;
    QVERIFY(db.execNow(
        RawDatabase::Query("SELECT message FROM notes WHERE id = 1;",
                           [&](const QVector<QVariant>& row) { note = row[0].toByteArray(); })));
    QCOMPARE(note, QByteArray("Buy dates"));
    for (const QString& table : {QStringLiteral("own_group_keys"), QStringLiteral("own_sent_texts"),
                                 QStringLiteral("own_sent_groups")}) {
        int rows = -1;
        QVERIFY(db.execNow(
            RawDatabase::Query(QStringLiteral("SELECT COUNT(*) FROM %1;").arg(table),
                               [&](const QVector<QVariant>& row) { rows = row[0].toInt(); })));
        QCOMPARE(rows, 0);
    }
}

int userVersion(RawDatabase& db)
{
    int version = 0;
    const auto readVersion = [&](const QVector<QVariant>& row) { version = row[0].toInt(); };
    if (!db.execNow(RawDatabase::Query("PRAGMA user_version;", readVersion))) {
        return -1;
    }
    return version;
}
} // namespace

/**
 * @brief KHANDAQ (inbox #74): a database of schema 15 gets the tables of our keys in the groups
 * and of the ledger of the texts we sent, empty; what it holds stays as it was. A text of a group
 * is in the ledger once, by its group and its id.
 */
void TestDbSchema::test15to16()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema15);
    fillSchema15(*db);

    QVERIFY(DbUpgrader::dbSchema15to16(*db));
    verifyDb(db, DbUtility::schema16);
    size_t entries = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master WHERE sql IS NOT NULL;",
                           [&](const QVector<QVariant>& row) { entries = row[0].toULongLong(); })));
    QCOMPARE(entries, DbUtility::schema16.size());
    verifyKeptFrom15(*db);

    const QByteArray chat(32, 'c');
    const auto entry = RawDatabase::Query(
        "INSERT OR IGNORE INTO own_sent_texts (chat_id, message_id, author, sha256, sent_at) "
        "VALUES (?, 168496141, ?, ?, 1795867200);",
        {chat, QByteArray(32, 'o'), QByteArray(32, 'h')});
    QVERIFY(db->execNow(entry));
    QVERIFY(db->execNow(entry));
    int rows = -1;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT COUNT(*) FROM own_sent_texts WHERE chat_id = ? AND message_id = 168496141;", {chat},
        [&](const QVector<QVariant>& row) { rows = row[0].toInt(); })));
    QCOMPARE(rows, 1);
    QCOMPARE(userVersion(*db), 16);
}

/**
 * @brief KHANDAQ (inbox #74): the database of 0.2.91 (schema 15) opened by this build goes through
 * the upgrade as History opens it, and lands at schema 16 with what it held. KHANDAQ (inbox #137,
 * 04.12.2026): and on to the current schema, 18.
 */
void TestDbSchema::aDatabaseOfSchema15IsUpgradedTo16()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema15);
    fillSchema15(*db);
    QVERIFY(db->execNow(RawDatabase::Query(QStringLiteral("PRAGMA user_version = 15;"))));

    MockMessageBoxManager messageBoxManager;
    QVERIFY(DbUpgrader::dbSchemaUpgrade(db, messageBoxManager));
    QCOMPARE(messageBoxManager.getErrorsShown(), 0);
    // KHANDAQ (task 19 B, 03.12.2026): and on to the schema the build has now.
    verifyDb(db, DbUtility::schema22);
    verifyKeptFrom15(*db);
    QCOMPARE(userVersion(*db), 22);
    // Opened again, nothing more to do.
    QVERIFY(DbUpgrader::dbSchemaUpgrade(db, messageBoxManager));
    QCOMPARE(userVersion(*db), 22);
}

/**
 * @brief KHANDAQ (task 19 B, 03.12.2026): a database of schema 16 gets the table of the marks of
 * the chat list, empty (docs/DESIGN-chatlist-badges.md §6: nothing is backfilled); what it holds
 * stays as it was. A mark is kept once by its chat, message, kind and key.
 */
void TestDbSchema::test16to17()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema16);
    fillSchema15(*db);

    QVERIFY(DbUpgrader::dbSchema16to17(*db));
    verifyDb(db, DbUtility::schema17);
    size_t entries = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master WHERE sql IS NOT NULL;",
                           [&](const QVector<QVariant>& row) { entries = row[0].toULongLong(); })));
    QCOMPARE(entries, DbUtility::schema17.size());
    verifyKeptFrom15(*db);
    int rows = -1;
    QVERIFY(db->execNow(RawDatabase::Query("SELECT COUNT(*) FROM chat_badges;",
                                           [&](const QVector<QVariant>& row) {
                                               rows = row[0].toInt();
                                           })));
    QCOMPARE(rows, 0);

    const auto mark = RawDatabase::Query(
        "INSERT OR REPLACE INTO chat_badges (chat_key, entry_key, kind, actor, emoji, message_ms) "
        "VALUES (?, ?, 1, ?, ?, 1795867200000);",
        {QByteArray("chat"), QByteArray("entry"), QByteArray("actor"), QByteArray("\xe2\x9d\xa4")});
    QVERIFY(db->execNow(mark));
    QVERIFY(db->execNow(mark));
    QVERIFY(db->execNow(RawDatabase::Query("SELECT COUNT(*) FROM chat_badges;",
                                           [&](const QVector<QVariant>& row) {
                                               rows = row[0].toInt();
                                           })));
    QCOMPARE(rows, 1);
    QCOMPARE(userVersion(*db), 17);
}

namespace {
/** KHANDAQ (inbox #137, 04.12.2026): the first-hand marks a database keeps. */
int firstHandMarks(RawDatabase& db)
{
    int rows = -1;
    if (!db.execNow(RawDatabase::Query("SELECT COUNT(*) FROM first_hand_marks;",
                                       [&](const QVector<QVariant>& row) {
                                           rows = row[0].toInt();
                                       }))) {
        return -1;
    }
    return rows;
}

/** KHANDAQ (inbox #137, 04.12.2026): when the first run that kept marks began; -1 for none. */
qint64 firstHandStart(RawDatabase& db)
{
    qint64 start = -1;
    int rows = 0;
    if (!db.execNow(RawDatabase::Query("SELECT started_at FROM first_hand_start;",
                                       [&](const QVector<QVariant>& row) {
                                           start = row[0].toLongLong();
                                           ++rows;
                                       }))
        || rows != 1) {
        return -1;
    }
    return start;
}
} // namespace

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): a database of schema 17 gets the first-hand marks and
 * the time from which it keeps them, now; what it holds stays as it was, and its rows keep no
 * mark, so none of them is ever served. A mark goes with its row when foreign keys are enforced,
 * as History enforces them.
 */
void TestDbSchema::test17to18()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema17);
    fillSchema15(*db);

    const qint64 before = QDateTime::currentSecsSinceEpoch();
    QVERIFY(DbUpgrader::dbSchema17to18(*db));
    verifyDb(db, DbUtility::schema18);
    size_t entries = 0;
    QVERIFY(db->execNow(
        RawDatabase::Query("SELECT COUNT(*) FROM sqlite_master WHERE sql IS NOT NULL;",
                           [&](const QVector<QVariant>& row) { entries = row[0].toULongLong(); })));
    QCOMPARE(entries, DbUtility::schema18.size());
    verifyKeptFrom15(*db);
    QCOMPARE(firstHandMarks(*db), 0);
    QVERIFY(firstHandStart(*db) >= before);
    QVERIFY(firstHandStart(*db) <= QDateTime::currentSecsSinceEpoch());
    QCOMPARE(userVersion(*db), 18);

    // A row kept from now on takes a mark, by its id; one of a row that is not there is refused.
    QVERIFY(db->execNow(RawDatabase::Query(QStringLiteral("PRAGMA foreign_keys = ON;"))));
    QVERIFY(db->execNow(RawDatabase::Query(
        "INSERT INTO first_hand_marks (id, own, message_id, author) VALUES (1, 0, ?, ?);",
        {QByteArray("\x01\x02\x03\x04", 4), QByteArray(32, 'a')})));
    QCOMPARE(firstHandMarks(*db), 1);
    QVERIFY(!db->execNow(RawDatabase::Query(
        "INSERT INTO first_hand_marks (id, own, message_id, author) VALUES (99, 1, ?, ?);",
        {QByteArray("\x01\x02\x03\x05", 4), QByteArray(32, 'o')})));
    QCOMPARE(firstHandMarks(*db), 1);
    // The one row of the start: a second is refused.
    QVERIFY(!db->execNow(RawDatabase::Query(
        "INSERT INTO first_hand_start (id, started_at) VALUES (2, 1);")));
    // The row goes, and its mark with it: a row put in later under its number has none.
    QVERIFY(db->execNow(RawDatabase::Query("DELETE FROM text_messages WHERE id = 1;")));
    QVERIFY(db->execNow(RawDatabase::Query("DELETE FROM history WHERE id = 1;")));
    QCOMPARE(firstHandMarks(*db), 0);
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): a database of schema 16 opened by this build goes
 * through the upgrade as History opens it, and lands at schema 18 with what it held, the table of
 * schema 17 too; the time from which it keeps marks is not written again at the next start.
 */
void TestDbSchema::aDatabaseOfSchema16IsUpgradedTo18()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema16);
    fillSchema15(*db);
    QVERIFY(db->execNow(RawDatabase::Query(QStringLiteral("PRAGMA user_version = 16;"))));

    MockMessageBoxManager messageBoxManager;
    QVERIFY(DbUpgrader::dbSchemaUpgrade(db, messageBoxManager));
    QCOMPARE(messageBoxManager.getErrorsShown(), 0);
    verifyDb(db, DbUtility::schema22);
    verifyKeptFrom15(*db);
    QCOMPARE(firstHandMarks(*db), 0);
    QCOMPARE(userVersion(*db), 22);
    // Opened again, nothing more to do: the start stays.
    QVERIFY(db->execNow(
        RawDatabase::Query("UPDATE first_hand_start SET started_at = 1795867200 WHERE id = 1;")));
    QVERIFY(DbUpgrader::dbSchemaUpgrade(db, messageBoxManager));
    QCOMPARE(userVersion(*db), 22);
    QCOMPARE(firstHandStart(*db), qint64{1795867200});
}

/**
 * @brief KHANDAQ (task 14, desktop part 2, G6): a database of schema 18 gets the columns of the
 * files of the saved messages; its notes keep their words, as texts, and a note of a file is kept
 * with them.
 */
void TestDbSchema::test18to19()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema18);
    fillSchema15(*db);

    QVERIFY(DbUpgrader::dbSchema18to19(*db));
    verifyDb(db, DbUtility::schema19);
    verifyKeptFrom15(*db);
    QCOMPARE(userVersion(*db), 19);
    bool textHasNoFile = false;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT file_path IS NULL FROM notes WHERE id = 1;",
        [&](const QVector<QVariant>& row) { textHasNoFile = row[0].toBool(); })));
    QVERIFY(textHasNoFile);
    QVERIFY(db->execNow(RawDatabase::Query(
        "INSERT INTO notes (id, timestamp, message, file_name, file_path, file_size, file_id) "
        "VALUES (2, 2000, ?, ?, ?, 4000, ?);",
        {QByteArray(""), QByteArray("garden.jpg"), QByteArray("garden.jpg"),
         QByteArray(32, 'g')})));
    qint64 size = -1;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT file_size FROM notes WHERE id = 2;",
        [&](const QVector<QVariant>& row) { size = row[0].toLongLong(); })));
    QCOMPARE(size, qint64{4000});
}

/**
 * @brief KHANDAQ (task 31, docs/AUTO-DELETE.md): a database of schema 19 gets the tables of
 * auto-delete; what it held stays, and a timer and an end are kept in them.
 */
void TestDbSchema::test19to20()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema19);
    fillSchema15(*db);

    QVERIFY(DbUpgrader::dbSchema19to20(*db));
    verifyDb(db, DbUtility::schema20);
    verifyKeptFrom15(*db);
    QCOMPARE(userVersion(*db), 20);
    QVERIFY(db->execNow(RawDatabase::Query(
        "INSERT INTO auto_delete_timer (chat, period, version, changer, at) "
        "VALUES ('AB', 604800, 1, 1, 1797156000000);")));
    QVERIFY(db->execNow(RawDatabase::Query(
        "INSERT INTO auto_delete_end (entry, chat, anchor, expires, final) "
        "VALUES ('AB/t/1', 'AB', ?, 1797760800000, 1);",
        {QByteArray(32, 'a')})));
    qint64 expires = 0;
    qint64 confirmed = -1;
    QVERIFY(db->execNow(QVector<RawDatabase::Query>{
        RawDatabase::Query("SELECT expires FROM auto_delete_end WHERE chat = 'AB';",
                           [&](const QVector<QVariant>& row) { expires = row[0].toLongLong(); }),
        RawDatabase::Query("SELECT confirmed FROM auto_delete_timer WHERE chat = 'AB';",
                           [&](const QVector<QVariant>& row) { confirmed = row[0].toLongLong(); })}));
    QCOMPARE(expires, qint64{1797760800000});
    // A timer stays confirmed until a change of ours waits for its answer.
    QCOMPARE(confirmed, qint64{1});
}

/**
 * @brief KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): a database of schema 20 gets the
 * column of when a text of a person says it was sent; what it held stays, without one, and a text
 * keeps one after.
 */
void TestDbSchema::test20to21()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema20);
    fillSchema15(*db);

    QVERIFY(DbUpgrader::dbSchema20to21(*db));
    verifyDb(db, DbUtility::schema21);
    verifyKeptFrom15(*db);
    QCOMPARE(userVersion(*db), 21);
    int kept = 0;
    int withoutTime = 0;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT sent_at FROM text_messages;", [&](const QVector<QVariant>& row) {
            ++kept;
            withoutTime += row[0].isNull() ? 1 : 0;
        })));
    QVERIFY(kept > 0);
    QCOMPARE(withoutTime, kept);
    QVERIFY(db->execNow(RawDatabase::Query("UPDATE text_messages SET sent_at = 1797261540000;")));
    qint64 sentAt = 0;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT sent_at FROM text_messages LIMIT 1;",
        [&](const QVector<QVariant>& row) { sentAt = row[0].toLongLong(); })));
    QCOMPARE(sentAt, qint64{1797261540000});
}

/**
 * @brief KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a database of schema 21 gets the column of
 * when a file of a member of a group says it was sent; the files it held stay, without one, and a
 * file keeps one after.
 */
void TestDbSchema::test21to22()
{
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{testDatabaseFile->fileName(), {}, {}}};
    createSchemaAtVersion(db, DbUtility::schema21);
    fillSchema15(*db);
    // And a file a member sent, kept before the column was there.
    QVERIFY(db->execNow(QVector<RawDatabase::Query>{
        RawDatabase::Query(
            "INSERT INTO history (id, message_type, timestamp, chat_id) VALUES (2, 'F', 2000, 1);"),
        RawDatabase::Query("INSERT INTO file_transfers (id, message_type, sender_alias, "
                           "file_restart_id, file_name, file_path, file_hash, file_size, direction, "
                           "file_state) VALUES (2, 'F', 1, ?, ?, ?, ?, 6, 1, 1);",
                           {QByteArray(32, 'f'), QByteArray("voice.opus"), QByteArray("voice.opus"),
                            QByteArray()})}));

    QVERIFY(DbUpgrader::dbSchema21to22(*db));
    verifyDb(db, DbUtility::schema22);
    verifyKeptFrom15(*db);
    QCOMPARE(userVersion(*db), 22);
    int kept = 0;
    int withoutTime = 0;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT sent_at FROM file_transfers;", [&](const QVector<QVariant>& row) {
            ++kept;
            withoutTime += row[0].isNull() ? 1 : 0;
        })));
    QVERIFY(kept > 0);
    QCOMPARE(withoutTime, kept);
    QVERIFY(db->execNow(RawDatabase::Query("UPDATE file_transfers SET sent_at = 1797327000000;")));
    qint64 sentAt = 0;
    QVERIFY(db->execNow(RawDatabase::Query(
        "SELECT sent_at FROM file_transfers LIMIT 1;",
        [&](const QVector<QVariant>& row) { sentAt = row[0].toLongLong(); })));
    QCOMPARE(sentAt, qint64{1797327000000});
}

QTEST_GUILESS_MAIN(TestDbSchema)
#include "dbschema_test.moc"
