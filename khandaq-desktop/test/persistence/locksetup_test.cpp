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
#include "src/persistence/locksession.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/lockvault.h"

#include <QDir>
#include <QFile>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 5.4, 7.2, 11, 13.3): setting the lock, changing its PIN, its format
 * and its recovery key, and taking it off, read back through the vault as the lock screen reads it.
 */
namespace {
using namespace LockVault;

const QString firstPin = QStringLiteral("482915");
const QString secondPin = QStringLiteral("730264");

QByteArray vaultIn(const QString& folder)
{
    QFile file(QDir(folder).filePath(LockSession::vaultFile));
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

/** The pepper of a Windows vault, as the session reads it; empty elsewhere. */
QByteArray pepperIn(const QString& folder)
{
    QByteArray pepper;
    Header header;
    if (readHeader(vaultIn(folder), header) && header.binding == Binding::Windows) {
        windowsPepper(QDir(folder).filePath(LockSession::pepperFile), pepper);
    }
    return pepper;
}

bool opens(const QString& folder, const QString& typed, Opened& opened)
{
    return unlock(vaultIn(folder), typed, opened, pepperIn(folder));
}

bool opens(const QString& folder, const QString& typed)
{
    Opened opened;
    return opens(folder, typed, opened);
}

bool recoveryOpens(const QString& folder, const QByteArray& key, Opened& opened)
{
    return unlockWithRecovery(vaultIn(folder), key, opened);
}

bool recoveryOpens(const QString& folder, const QByteArray& key)
{
    Opened opened;
    return recoveryOpens(folder, key, opened);
}

QByteArray slotBytes(const QString& folder, int place)
{
    return vaultIn(folder).mid(headerSize + place * slotSize, slotSize);
}
} // namespace

class TestLockSetup : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void weakAndMalformedPinsAreRefused();
    void aNewLockOpensWithItsPinAndItsRecoveryKey();
    void aNewLockIsBoundAsThisComputerBindsAndHoldsTheMainSpace();
    void aWeakPinWritesNothing();
    void changingThePinKeepsTheRecoveryKeyAndTheSk();
    void anotherFormatTakesANewRecoveryKey();
    void aNewRecoveryKeyReplacesTheOldOne();
    void everyWriteDrawsTheEmptySlotsAnew();
    void aSlotNotTheMainOneChangesNothing();
    void takingTheLockOffTakesTheVaultAndItsBinding();
    void takingTheLockOffTakesThePasswordsSealedUnderIt();
    void aLockMadeAnewKeepsTheSkItIsGiven();

private:
    std::unique_ptr<QTemporaryDir> folder;
    QString path;
};

void TestLockSetup::init()
{
    folder.reset(new QTemporaryDir);
    QVERIFY(folder->isValid());
    path = folder->path();
    QVERIFY(ready());
}

void TestLockSetup::weakAndMalformedPinsAreRefused()
{
    QVERIFY(LockSetup::acceptable(firstPin, Format::Six));
    QVERIFY(LockSetup::acceptable(QStringLiteral("4829"), Format::Four));
    QVERIFY(!LockSetup::acceptable(QStringLiteral("123456"), Format::Six));
    QVERIFY(!LockSetup::acceptable(QStringLiteral("000000"), Format::Six));
    QVERIFY(!LockSetup::acceptable(QStringLiteral("1234"), Format::Four));
    QVERIFY(!LockSetup::acceptable(QStringLiteral("4829"), Format::Six));
    QVERIFY(!LockSetup::acceptable(QStringLiteral("48291a"), Format::Six));
    // The digits of 5.2 are digits.
    QVERIFY(LockSetup::acceptable(QString::fromUtf8("٤٨٢٩١٥"), Format::Six));
    QVERIFY(LockSetup::acceptable(QStringLiteral("a long password"), Format::Password));
    QVERIFY(!LockSetup::acceptable(QString(), Format::Password));
}

void TestLockSetup::aNewLockOpensWithItsPinAndItsRecoveryKey()
{
    QVERIFY(!LockSession::exists(path));
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    QCOMPARE(made.recoveryKey.size(), recoveryKeySize);
    QVERIFY(LockSession::exists(path));
    QCOMPARE(vaultIn(path).size(), vaultSize);
    Opened byPin;
    QVERIFY(opens(path, firstPin, byPin));
    QCOMPARE(byPin.slot, 0);
    QVERIFY(!opens(path, secondPin));
    Opened byKey;
    QVERIFY(recoveryOpens(path, made.recoveryKey, byKey));
    QCOMPARE(byKey.slot, 0);
    QCOMPARE(byKey.contents.sk.toByteArray(), byPin.contents.sk.toByteArray());
    QVERIFY(!recoveryOpens(path, randomBytes(recoveryKeySize)));
}

void TestLockSetup::aNewLockIsBoundAsThisComputerBindsAndHoldsTheMainSpace()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    Header header;
    QVERIFY(readHeader(vaultIn(path), header));
    QCOMPARE(static_cast<int>(header.binding), static_cast<int>(localBinding()));
    QCOMPARE(static_cast<int>(header.format), static_cast<int>(Format::Six));
    QCOMPARE(header.passes, defaultPasses);
    QCOMPARE(header.memoryKib, defaultMemoryKib);
    Opened opened;
    QVERIFY(opens(path, firstPin, opened));
    QCOMPARE(static_cast<int>(opened.contents.kind), 1);
    QCOMPARE(static_cast<int>(opened.contents.level), 1);
    QCOMPARE(opened.contents.spaceId, QByteArray(spaceIdSize, '\0'));
}

void TestLockSetup::aWeakPinWritesNothing()
{
    const LockSetup::Result made = LockSetup::make(path, QStringLiteral("111111"), Format::Six);
    QVERIFY(!made.written);
    QVERIFY(made.recoveryKey.isEmpty());
    QVERIFY(!LockSession::exists(path));
}

void TestLockSetup::changingThePinKeepsTheRecoveryKeyAndTheSk()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    Opened opened;
    QVERIFY(opens(path, firstPin, opened));
    const QByteArray sk = opened.contents.sk.toByteArray();
    QVERIFY(!LockSetup::changePin(path, opened, QStringLiteral("123456")));
    QVERIFY(!LockSetup::changePin(path, opened, QStringLiteral("7302")));
    QVERIFY(LockSetup::changePin(path, opened, secondPin));
    QVERIFY(!opens(path, firstPin));
    Opened again;
    QVERIFY(opens(path, secondPin, again));
    QCOMPARE(again.contents.sk.toByteArray(), sk);
    QVERIFY(recoveryOpens(path, made.recoveryKey));
}

void TestLockSetup::anotherFormatTakesANewRecoveryKey()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    Opened opened;
    QVERIFY(opens(path, firstPin, opened));
    const QByteArray sk = opened.contents.sk.toByteArray();
    QVERIFY(!LockSetup::changeFormat(path, opened, QStringLiteral("1234"), Format::Four).written);
    const LockSetup::Result changed =
        LockSetup::changeFormat(path, opened, QStringLiteral("the new password"), Format::Password);
    QVERIFY(changed.written);
    QCOMPARE(changed.recoveryKey.size(), recoveryKeySize);
    Header header;
    QVERIFY(readHeader(vaultIn(path), header));
    QCOMPARE(static_cast<int>(header.format), static_cast<int>(Format::Password));
    Opened byPassword;
    QVERIFY(opens(path, QStringLiteral("the new password"), byPassword));
    QCOMPARE(byPassword.contents.sk.toByteArray(), sk);
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    QVERIFY(recoveryOpens(path, changed.recoveryKey));
}

void TestLockSetup::aNewRecoveryKeyReplacesTheOldOne()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    Opened opened;
    QVERIFY(opens(path, firstPin, opened));
    const LockSetup::Result renewed = LockSetup::newRecoveryKey(path, opened);
    QVERIFY(renewed.written);
    QVERIFY(renewed.recoveryKey != made.recoveryKey);
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    Opened byKey;
    QVERIFY(recoveryOpens(path, renewed.recoveryKey, byKey));
    QCOMPARE(byKey.contents.sk.toByteArray(), opened.contents.sk.toByteArray());
    QVERIFY(opens(path, firstPin));
}

void TestLockSetup::everyWriteDrawsTheEmptySlotsAnew()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const QByteArray second = slotBytes(path, 1);
    const QByteArray secondRecovery = slotBytes(path, 3);
    const QByteArray recovery = slotBytes(path, 2);
    Opened opened;
    QVERIFY(opens(path, firstPin, opened));
    QVERIFY(LockSetup::changePin(path, opened, secondPin));
    QCOMPARE(vaultIn(path).size(), vaultSize);
    QVERIFY(slotBytes(path, 1) != second);
    QVERIFY(slotBytes(path, 3) != secondRecovery);
    // The recovery slot is kept as it was: its key still opens it.
    QCOMPARE(slotBytes(path, 2), recovery);
}

void TestLockSetup::aSlotNotTheMainOneChangesNothing()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const QByteArray before = vaultIn(path);
    Opened other;
    QVERIFY(opens(path, firstPin, other));
    other.slot = 1;
    QVERIFY(!LockSetup::changePin(path, other, secondPin));
    QVERIFY(!LockSetup::newRecoveryKey(path, other).written);
    QVERIFY(!LockSetup::changeFormat(path, other, QStringLiteral("7302"), Format::Four).written);
    QCOMPARE(vaultIn(path), before);
}

void TestLockSetup::takingTheLockOffTakesTheVaultAndItsBinding()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QVERIFY(LockSetup::remove(path));
    QVERIFY(!LockSession::exists(path));
    QVERIFY(!QFile::exists(QDir(path).filePath(LockSession::vaultFile)));
    QVERIFY(!QFile::exists(QDir(path).filePath(LockSession::pepperFile)));
    // Nothing to take off: that is no failure.
    QVERIFY(LockSetup::remove(path));
}

void TestLockSetup::takingTheLockOffTakesThePasswordsSealedUnderIt()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    Opened opened;
    QVERIFY(opens(path, firstPin, opened));
    QVERIFY(LockLevel::write(path, QStringLiteral("Amina"), opened.contents.sk, QStringLiteral("the password 1")));
    QVERIFY(LockLevel::write(path, QStringLiteral("work"), opened.contents.sk, QStringLiteral("the password 2")));
    QVERIFY(LockSetup::remove(path));
    // KHANDAQ (task 18, D6): nothing opens them without the vault; each profile opens with its password again.
    QVERIFY(LockLevel::profiles(path).isEmpty());
}

void TestLockSetup::aLockMadeAnewKeepsTheSkItIsGiven()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    Opened first;
    QVERIFY(opens(path, firstPin, first));
    const LockSetup::Result again = LockSetup::make(path, secondPin, Format::Six, &first.contents.sk);
    QVERIFY(again.written);
    QVERIFY(!again.recoveryKey.isEmpty());
    Opened second;
    QVERIFY(opens(path, secondPin, second));
    QCOMPARE(second.contents.sk.toByteArray(), first.contents.sk.toByteArray());
    QVERIFY(!opens(path, firstPin));
    // Without one, a new SK, as before.
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    Opened third;
    QVERIFY(opens(path, firstPin, third));
    QVERIFY(third.contents.sk.toByteArray() != first.contents.sk.toByteArray());
}

QTEST_GUILESS_MAIN(TestLockSetup)
#include "locksetup_test.moc"
