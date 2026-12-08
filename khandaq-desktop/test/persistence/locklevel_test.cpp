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

#include "src/persistence/locklevel.h"
#include "src/persistence/lockvault.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QMap>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 5.1, 5.4, 5.6): the file of a profile at level 2 and the moves to
 * level 2 and back, on a credential store of the test's own that records every step.
 */
namespace {
using namespace LockVault;

const QString profile = QStringLiteral("Amina");
const QString password = QStringLiteral("correct horse 7");

SecretKey keyOf(char fill)
{
    return SecretKey::fromBytes(QByteArray(keySize, fill));
}

/** A credential store in memory that writes down, in order, what was done and whether the file was there. */
struct Store
{
    QMap<QString, QString> copies;
    QStringList steps;
    bool saveFails = false;
    bool loadGivesOther = false;
    bool removeFails = false;

    LockLevel::CopyStore of(const QString& folder)
    {
        LockLevel::CopyStore store;
        store.supported = true;
        store.load = [this, folder](const QString& name, QString& value) {
            steps.append(QStringLiteral("load file=%1").arg(LockLevel::isOn(folder, name)));
            if (!copies.contains(name)) {
                return false;
            }
            value = loadGivesOther ? QStringLiteral("other") : copies.value(name);
            return true;
        };
        store.save = [this, folder](const QString& name, const QString& value) {
            steps.append(QStringLiteral("save file=%1").arg(LockLevel::isOn(folder, name)));
            if (saveFails) {
                return false;
            }
            copies.insert(name, value);
            return true;
        };
        store.remove = [this, folder](const QString& name) {
            steps.append(QStringLiteral("remove file=%1").arg(LockLevel::isOn(folder, name)));
            if (removeFails) {
                return false;
            }
            copies.remove(name);
            return true;
        };
        return store;
    }
};
} // namespace

class TestLockLevel : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void theFileOpensWithItsSkOnly();
    void theFileIsTheKeyBinOfTheContract();
    void aDamagedOrLargeFileOpensNothing();
    void theFileIsWrittenWholeForThisUserOnly();
    void turningOnWritesAndReadsBackBeforeTheCopyGoes();
    void aCopyThatStaysKeepsLevelOne();
    void aPasswordThatDoesNotReadBackKeepsLevelOne();
    void turningOffWritesAndChecksTheCopyBeforeTheFileGoes();
    void aCopyNotReadBackKeepsLevelTwo();
    void withoutLoggingInByItselfNoCopyComesBack();
    void aFileThatDoesNotOpenGoesWithoutACopy();
    void noCopyIsAllowedAtLevelTwo();
    void theFileMovesAndGoesWithTheProfile();
    void theProfilesAtLevelTwoAreListed();

private:
    std::unique_ptr<QTemporaryDir> dir;
    QString folder;
};

void TestLockLevel::init()
{
    QVERIFY(ready());
    dir.reset(new QTemporaryDir);
    QVERIFY(dir->isValid());
    folder = dir->path();
}

void TestLockLevel::theFileOpensWithItsSkOnly()
{
    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    QVERIFY(LockLevel::isOn(folder, profile));
    QString read;
    QVERIFY(LockLevel::read(folder, profile, keyOf(1), read));
    QCOMPARE(read, password);
    QString other;
    QVERIFY(!LockLevel::read(folder, profile, keyOf(2), other));
    QVERIFY(other.isEmpty());
    QVERIFY(!LockLevel::read(folder, QStringLiteral("Bilal"), keyOf(1), other));
}

void TestLockLevel::theFileIsTheKeyBinOfTheContract()
{
    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    QFile file(LockLevel::pathOf(folder, profile));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QByteArray bytes = file.readAll();
    // KHQSKEY1, a nonce of 24 bytes, the password and its tag of 16: the key.bin of DESIGN-spaces.md 5.4.
    QVERIFY(bytes.startsWith("KHQSKEY1"));
    QCOMPARE(bytes.size(), 8 + nonceSize + password.toUtf8().size() + 16);
    QVERIFY(!bytes.contains(password.toUtf8()));
    QByteArray secret;
    QVERIFY(openProfileSecret(keyOf(1), QByteArray(spaceIdSize, '\0'), bytes, secret));
    QCOMPARE(QString::fromUtf8(secret), password);
    // Its name is the profile's with the ending of the kind, beside the profile's files.
    QCOMPARE(QFileInfo(file).fileName(), profile + QStringLiteral(".lockkey"));
}

void TestLockLevel::aDamagedOrLargeFileOpensNothing()
{
    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    const QString path = LockLevel::pathOf(folder, profile);
    QFile file(path);
    QVERIFY(file.open(QIODevice::ReadWrite));
    QByteArray bytes = file.readAll();
    bytes[bytes.size() - 1] = static_cast<char>(bytes.at(bytes.size() - 1) ^ 1);
    QVERIFY(file.seek(0));
    QCOMPARE(file.write(bytes), static_cast<qint64>(bytes.size()));
    file.close();
    QString read;
    QVERIFY(!LockLevel::read(folder, profile, keyOf(1), read));

    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    QVERIFY(file.open(QIODevice::Append));
    QVERIFY(file.write(QByteArray(LockLevel::maxFileSize, 'x')) > 0);
    file.close();
    QVERIFY(!LockLevel::read(folder, profile, keyOf(1), read));
    QVERIFY(read.isEmpty());

    // A sealed file over the size the kind takes is not read, though it would open: nothing reads past the cap.
    const QByteArray large = sealProfileSecret(keyOf(1), QByteArray(spaceIdSize, '\0'), randomBytes(nonceSize),
                                               QByteArray(LockLevel::maxFileSize, 'p'));
    QVERIFY(large.size() > LockLevel::maxFileSize);
    QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Truncate));
    QCOMPARE(file.write(large), static_cast<qint64>(large.size()));
    file.close();
    QVERIFY(!LockLevel::read(folder, profile, keyOf(1), read));
    QVERIFY(read.isEmpty());
}

void TestLockLevel::theFileIsWrittenWholeForThisUserOnly()
{
    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    QVERIFY(LockLevel::write(folder, profile, keyOf(3), password));
    // The second write replaced the first whole: no temporary file is left beside it.
    QCOMPARE(QDir(folder).entryList(QDir::Files), QStringList{profile + QStringLiteral(".lockkey")});
    QString read;
    QVERIFY(LockLevel::read(folder, profile, keyOf(3), read));
#ifndef Q_OS_WIN
    const QFile::Permissions permissions = QFileInfo(LockLevel::pathOf(folder, profile)).permissions();
    QVERIFY(permissions & QFileDevice::ReadOwner);
    QVERIFY(!(permissions & (QFileDevice::ReadGroup | QFileDevice::ReadOther)));
#endif
    QVERIFY(!LockLevel::write(folder, profile, keyOf(1), QString()));
}

void TestLockLevel::turningOnWritesAndReadsBackBeforeTheCopyGoes()
{
    Store store;
    store.copies.insert(profile, password);
    QVERIFY(LockLevel::turnOn(folder, profile, keyOf(1), password, store.of(folder)));
    QCOMPARE(store.steps, QStringList{QStringLiteral("remove file=1")});
    QVERIFY(!store.copies.contains(profile));
    QString read;
    QVERIFY(LockLevel::read(folder, profile, keyOf(1), read));
    QCOMPARE(read, password);
}

void TestLockLevel::aCopyThatStaysKeepsLevelOne()
{
    Store store;
    store.copies.insert(profile, password);
    store.removeFails = true;
    QVERIFY(!LockLevel::turnOn(folder, profile, keyOf(1), password, store.of(folder)));
    QVERIFY(!LockLevel::isOn(folder, profile));
    QVERIFY(store.copies.contains(profile));
}

void TestLockLevel::aPasswordThatDoesNotReadBackKeepsLevelOne()
{
    // A text UTF-8 cannot carry (a lone surrogate) is written as U+FFFD and reads back other: the copy stays, no file.
    Store store;
    const QString broken = QStringLiteral("abc") + QChar(0xD800) + QStringLiteral("def");
    store.copies.insert(profile, broken);
    QVERIFY(!LockLevel::turnOn(folder, profile, keyOf(1), broken, store.of(folder)));
    QVERIFY(!LockLevel::isOn(folder, profile));
    QVERIFY(store.copies.contains(profile));
    QVERIFY(store.steps.isEmpty());
}

void TestLockLevel::turningOffWritesAndChecksTheCopyBeforeTheFileGoes()
{
    Store store;
    QVERIFY(LockLevel::turnOn(folder, profile, keyOf(1), password, store.of(folder)));
    store.steps.clear();
    QVERIFY(LockLevel::turnOff(folder, profile, keyOf(1), true, store.of(folder)));
    QCOMPARE(store.steps, (QStringList{QStringLiteral("save file=1"), QStringLiteral("load file=1")}));
    QCOMPARE(store.copies.value(profile), password);
    QVERIFY(!LockLevel::isOn(folder, profile));
}

void TestLockLevel::aCopyNotReadBackKeepsLevelTwo()
{
    Store store;
    QVERIFY(LockLevel::turnOn(folder, profile, keyOf(1), password, store.of(folder)));
    store.loadGivesOther = true;
    QVERIFY(!LockLevel::turnOff(folder, profile, keyOf(1), true, store.of(folder)));
    QVERIFY(LockLevel::isOn(folder, profile));
    // The copy that came half way went again: at level 2 there is none.
    QVERIFY(!store.copies.contains(profile));
    store.loadGivesOther = false;
    store.saveFails = true;
    QVERIFY(!LockLevel::turnOff(folder, profile, keyOf(1), true, store.of(folder)));
    QVERIFY(LockLevel::isOn(folder, profile));
}

void TestLockLevel::withoutLoggingInByItselfNoCopyComesBack()
{
    Store store;
    QVERIFY(LockLevel::turnOn(folder, profile, keyOf(1), password, store.of(folder)));
    store.steps.clear();
    QVERIFY(LockLevel::turnOff(folder, profile, keyOf(1), false, store.of(folder)));
    QVERIFY(store.steps.isEmpty());
    QVERIFY(store.copies.isEmpty());
    QVERIFY(!LockLevel::isOn(folder, profile));
}

void TestLockLevel::aFileThatDoesNotOpenGoesWithoutACopy()
{
    Store store;
    QVERIFY(LockLevel::turnOn(folder, profile, keyOf(1), password, store.of(folder)));
    store.steps.clear();
    // Sealed under an SK the vault no longer holds: nothing to write back, and the password still opens the profile.
    QVERIFY(LockLevel::turnOff(folder, profile, keyOf(2), true, store.of(folder)));
    QVERIFY(store.steps.isEmpty());
    QVERIFY(!LockLevel::isOn(folder, profile));
}

void TestLockLevel::noCopyIsAllowedAtLevelTwo()
{
    QVERIFY(LockLevel::copyAllowed(folder, profile));
    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    QVERIFY(!LockLevel::copyAllowed(folder, profile));
    QVERIFY(LockLevel::copyAllowed(folder, QStringLiteral("Bilal")));
}

void TestLockLevel::theFileMovesAndGoesWithTheProfile()
{
    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    QVERIFY(LockLevel::rename(folder, profile, QStringLiteral("Amina 2")));
    QVERIFY(!LockLevel::isOn(folder, profile));
    QString read;
    QVERIFY(LockLevel::read(folder, QStringLiteral("Amina 2"), keyOf(1), read));
    QCOMPARE(read, password);
    QVERIFY(LockLevel::rename(folder, QStringLiteral("Bilal"), QStringLiteral("Bilal 2")));
    QVERIFY(LockLevel::remove(folder, QStringLiteral("Amina 2")));
    QVERIFY(!LockLevel::isOn(folder, QStringLiteral("Amina 2")));
    QVERIFY(LockLevel::remove(folder, QStringLiteral("Amina 2")));
}

void TestLockLevel::theProfilesAtLevelTwoAreListed()
{
    QVERIFY(LockLevel::profiles(folder).isEmpty());
    QVERIFY(LockLevel::write(folder, QStringLiteral("Bilal"), keyOf(1), password));
    QVERIFY(LockLevel::write(folder, profile, keyOf(1), password));
    QFile other(QDir(folder).filePath(QStringLiteral("Amina.tox")));
    QVERIFY(other.open(QIODevice::WriteOnly));
    other.close();
    QCOMPARE(LockLevel::profiles(folder), (QStringList{profile, QStringLiteral("Bilal")}));
}

QTEST_GUILESS_MAIN(TestLockLevel)
#include "locklevel_test.moc"
