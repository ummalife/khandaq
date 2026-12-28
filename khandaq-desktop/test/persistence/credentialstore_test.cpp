/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/persistence/credentialstore.h"
#include "src/persistence/credentialstoreguard.h"

#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QMap>
#include <QStringList>
#include <QtTest/QtTest>

/**
 * KHANDAQ (27.12.2026): the tests never reach the password store of the computer they run on. The
 * system here is the test's own (CredentialStore::setSystemForTests), so that not even a red run
 * asks the computer's.
 */
namespace {
const QString profile = QStringLiteral("khandaq-test-credential");

/** A system of the test's own: it counts what it is asked and says yes to all of it. */
struct CountingSystem
{
    int saves = 0;
    int loads = 0;
    int removes = 0;
    CredentialStore::System standIn;

    CountingSystem()
    {
        standIn.save = [this](const QString&, const QString&) {
            ++saves;
            return true;
        };
        standIn.load = [this](const QString&, QString& password) {
            ++loads;
            password = QStringLiteral("from the system");
            return true;
        };
        standIn.remove = [this](const QString&) {
            ++removes;
            return true;
        };
    }

    int calls() const
    {
        return saves + loads + removes;
    }
};

const QString storeSource = QStringLiteral("src/persistence/credentialstore.cpp");

/**
 * The C++ files of the code of the app (src/, util/, audio/) in the tree the build took, by their
 * path in it, with their text; one that does not open is named in unread.
 */
QMap<QString, QByteArray> appSources(const QDir& tree, QStringList& unread)
{
    QMap<QString, QByteArray> sources;
    for (const QString& folder :
         {QStringLiteral("src"), QStringLiteral("util"), QStringLiteral("audio")}) {
        QDirIterator files(tree.filePath(folder),
                           {QStringLiteral("*.cpp"), QStringLiteral("*.h"), QStringLiteral("*.mm")},
                           QDir::Files, QDirIterator::Subdirectories);
        while (files.hasNext()) {
            QFile file(files.next());
            const QString relative = tree.relativeFilePath(file.fileName());
            if (file.open(QIODevice::ReadOnly)) {
                sources.insert(relative, file.readAll());
            } else {
                unread.append(relative);
            }
        }
    }
    return sources;
}
} // namespace

class TestCredentialStore : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanup();
    void everyTestTurnsTheGuardOnBeforeItStarts();
    void underTheGuardNoSystemIsAsked();
    void withoutTheGuardTheSystemIsAskedAsBefore();
    void noFileOfTheAppTurnsTheGuardOnOrStandsInForTheSystem();
    void noFileOfTheAppButTheStoreAsksTheSystemsPasswordStore();

private:
    bool guardAtStart = false;
};

void TestCredentialStore::initTestCase()
{
    guardAtStart = CredentialStoreGuard::refusesSystem();
}

void TestCredentialStore::cleanup()
{
    CredentialStore::setSystemForTests(nullptr);
    CredentialStoreGuard::refuseSystem(guardAtStart);
}

/**
 * The code every test of ctest is built with (test/common/systemstoreguard.cpp) turns the guard on
 * before main, so no test of any part of the app reaches the computer's store.
 */
void TestCredentialStore::everyTestTurnsTheGuardOnBeforeItStarts()
{
    QVERIFY(guardAtStart);
}

/** Under the guard the store asks no system, its own or a test's, and keeps nothing. */
void TestCredentialStore::underTheGuardNoSystemIsAsked()
{
    CountingSystem counting;
    CredentialStore::setSystemForTests(&counting.standIn);
    CredentialStoreGuard::refuseSystem(true);
    QString password = QStringLiteral("untouched");
    const bool saved = CredentialStore::save(profile, QStringLiteral("secret"));
    const bool loaded = CredentialStore::load(profile, password);
    const bool removed = CredentialStore::remove(profile);
    QCOMPARE(counting.calls(), 0);
    QVERIFY(!saved);
    QVERIFY(!loaded);
    QCOMPARE(password, QStringLiteral("untouched"));
    QVERIFY(!removed);
}

/** Without the guard, as in the app, each of the three asks the system once, as before. */
void TestCredentialStore::withoutTheGuardTheSystemIsAskedAsBefore()
{
    CountingSystem counting;
    CredentialStore::setSystemForTests(&counting.standIn);
    CredentialStoreGuard::refuseSystem(false);
    QString password;
    const bool saved = CredentialStore::save(profile, QStringLiteral("secret"));
    const bool loaded = CredentialStore::load(profile, password);
    const bool removed = CredentialStore::remove(profile);
    QCOMPARE(counting.calls(), 3);
    QCOMPARE(counting.saves, 1);
    QCOMPARE(counting.loads, 1);
    QCOMPARE(counting.removes, 1);
    QVERIFY(saved);
    QVERIFY(loaded);
    QCOMPARE(password, QStringLiteral("from the system"));
    QVERIFY(removed);
}

/**
 * Only the tests turn the guard on or stand in for the system: no file of the app calls
 * refuseSystem or setSystemForTests, but the store's own and, for the seam of the same name of the
 * camera and the screen, those of MediaAccess. The guard starts off, as the app has it.
 */
void TestCredentialStore::noFileOfTheAppTurnsTheGuardOnOrStandsInForTheSystem()
{
    // As in test_paths: the sources are read where the build took them. Tests run elsewhere have
    // none to read and are skipped, with the reason; a folder there that is not the tree of the app
    // fails.
    const QDir tree(QStringLiteral(KHANDAQ_SOURCE));
    if (!tree.exists()) {
        QSKIP(qPrintable(
            QStringLiteral("No sources at %1, where the build took them").arg(tree.path())));
    }
    QStringList unread;
    const QMap<QString, QByteArray> sources = appSources(tree, unread);
    QVERIFY2(unread.isEmpty(), qPrintable(unread.join(QStringLiteral(", "))));
    QVERIFY2(sources.contains(storeSource),
             qPrintable(QStringLiteral("%1 is not the tree of the app").arg(tree.path())));
    QVERIFY2(sources.size() > 100, qPrintable(QString::number(sources.size())));
    QVERIFY(sources.value(storeSource).contains("std::atomic<bool> systemRefused{false};"));

    const QStringList storeOwn{storeSource, QStringLiteral("src/persistence/credentialstore.h"),
                               QStringLiteral("src/persistence/credentialstoreguard.h")};
    const QStringList mediaAccessOwn{QStringLiteral("src/platform/mediaaccess.cpp"),
                                     QStringLiteral("src/platform/mediaaccess.h")};
    QStringList calling;
    for (auto source = sources.cbegin(); source != sources.cend(); ++source) {
        if (storeOwn.contains(source.key())) {
            continue;
        }
        if (source.value().contains("refuseSystem(")
            || (source.value().contains("setSystemForTests(")
                && !mediaAccessOwn.contains(source.key()))) {
            calling.append(source.key());
        }
    }
    QVERIFY2(calling.isEmpty(), qPrintable(calling.join(QStringLiteral(", "))));
}

/**
 * The guard holds for every way to the system's password store: no file of the app but the store
 * asks the keychain of macOS or the credentials of Windows.
 */
void TestCredentialStore::noFileOfTheAppButTheStoreAsksTheSystemsPasswordStore()
{
    const QDir tree(QStringLiteral(KHANDAQ_SOURCE));
    if (!tree.exists()) {
        QSKIP(qPrintable(
            QStringLiteral("No sources at %1, where the build took them").arg(tree.path())));
    }
    QStringList unread;
    const QMap<QString, QByteArray> sources = appSources(tree, unread);
    QVERIFY2(unread.isEmpty(), qPrintable(unread.join(QStringLiteral(", "))));
    QVERIFY2(sources.contains(storeSource),
             qPrintable(QStringLiteral("%1 is not the tree of the app").arg(tree.path())));
    QVERIFY2(sources.size() > 100, qPrintable(QString::number(sources.size())));

    const QList<QByteArray> systemCalls{"SecKeychain",   "SecItemAdd",    "SecItemCopyMatching",
                                        "SecItemUpdate", "SecItemDelete", "CredWrite",
                                        "CredRead",      "CredDelete",    "CredEnumerate"};
    // The names are those the store itself calls, not names nobody writes.
    QVERIFY(sources.value(storeSource).contains("SecKeychainAddGenericPassword"));
    QVERIFY(sources.value(storeSource).contains("CredWriteW"));
    QStringList asking;
    for (auto source = sources.cbegin(); source != sources.cend(); ++source) {
        if (source.key() == storeSource) {
            continue;
        }
        for (const QByteArray& call : systemCalls) {
            if (source.value().contains(call)) {
                asking.append(source.key() + QStringLiteral(": ") + QString::fromLatin1(call));
            }
        }
    }
    QVERIFY2(asking.isEmpty(), qPrintable(asking.join(QStringLiteral(", "))));
}

QTEST_GUILESS_MAIN(TestCredentialStore)
#include "credentialstore_test.moc"
