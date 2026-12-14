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
#include "src/persistence/lockstore.h"
#include "src/persistence/lockvault.h"
#include "src/persistence/spaces.h"
#include "test/widget/lockvaultkit.h"

#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QSignalSpy>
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
/** KHANDAQ (task 18, D8): the PIN of the second space, and another. */
const QString spacePin = QStringLiteral("915372");
const QString otherSpacePin = QStringLiteral("640813");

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

/** KHANDAQ (task 18, D8): the slot typed opens, and the space it holds. */
int slotOf(const QString& folder, const QString& typed, Opened& opened)
{
    return opens(folder, typed, opened) ? opened.slot : -1;
}

int slotOf(const QString& folder, const QString& typed)
{
    Opened opened;
    return slotOf(folder, typed, opened);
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
    void aSecondSpaceOpensWithItsPinAndItsRecoveryKey();
    void aSecondPinThatIsWeakOrTheMainOneMakesNothing();
    void aNewSecondSpaceErasesTheOneBefore();
    void eachPinChangeKeepsTheOtherSpace();
    void aPinOfTheOtherSpaceIsRefused();
    void eachNewRecoveryKeyKeepsTheOtherSpace();
    void deletingTheSecondSpaceKeepsTheMainOne();
    void aNewFormatOrNoLockErasesTheSecondSpace();
    void aLockOpenedWithoutThePinKeepsTheOtherSpace();
    void aSlotOfTheWrongKindChangesNothing();
    void aKeyWindowsDoesNotGiveChecksNothingAndCountsNothing();
    void aLockMadeAnewTakesANewKeyWhenTheOldOneDoesNotOpen();
    void aWaitInForceIsSaidBeforeTheBindingsSilence();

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

void TestLockSetup::aSecondSpaceOpensWithItsPinAndItsRecoveryKey()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const QByteArray mainSlot = slotBytes(path, 0);
    const QByteArray mainRecovery = slotBytes(path, 2);
    const LockSetup::Second made = LockSetup::makeSecond(path, spacePin);
    QCOMPARE(made.change, LockSetup::Change::Written);
    QCOMPARE(made.id.size(), Spaces::idSize);
    QCOMPARE(made.recoveryKey.size(), recoveryKeySize);
    QCOMPARE(vaultIn(path).size(), vaultSize);

    // Its PIN opens its slot: the second space, always at level 2, by its id.
    Opened opened;
    QCOMPARE(slotOf(path, spacePin, opened), 1);
    QCOMPARE(int(opened.contents.kind), 2);
    QCOMPARE(int(opened.contents.level), 2);
    QCOMPARE(opened.contents.spaceId, made.id);
    // Its key.bin opens with that SK, and holds its profile's secret.
    QString secret;
    QVERIFY(Spaces::readSecret(path, made.id, opened.contents.sk, secret));
    QVERIFY(!secret.isEmpty());
    QCOMPARE(Spaces::ids(path), QStringList{Spaces::idText(made.id)});
    // Its recovery key opens its recovery slot, the same space.
    Opened recovered;
    QVERIFY(recoveryOpens(path, made.recoveryKey, recovered));
    QCOMPARE(recovered.slot, 1);
    QCOMPARE(recovered.contents.spaceId, made.id);
    QCOMPARE(recovered.contents.sk.toByteArray(), opened.contents.sk.toByteArray());
    // The main space's slots are as they were.
    QCOMPARE(slotOf(path, firstPin), 0);
    QCOMPARE(slotBytes(path, 0), mainSlot);
    QCOMPARE(slotBytes(path, 2), mainRecovery);
}

void TestLockSetup::aSecondPinThatIsWeakOrTheMainOneMakesNothing()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const QByteArray before = vaultIn(path);
    QCOMPARE(LockSetup::makeSecond(path, QStringLiteral("123456")).change, LockSetup::Change::Refused);
    QCOMPARE(LockSetup::makeSecond(path, QStringLiteral("12345")).change, LockSetup::Change::Refused);
    QCOMPARE(LockSetup::makeSecond(path, firstPin).change, LockSetup::Change::Refused);
    QCOMPARE(vaultIn(path), before);
    QVERIFY(!Spaces::present(path));
    // Without a lock there is nothing to make it in.
    QTemporaryDir empty;
    QCOMPARE(LockSetup::makeSecond(empty.path(), spacePin).change, LockSetup::Change::Failed);
    QVERIFY(!Spaces::present(empty.path()));
}

void TestLockSetup::aNewSecondSpaceErasesTheOneBefore()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const LockSetup::Second first = LockSetup::makeSecond(path, spacePin);
    QCOMPARE(first.change, LockSetup::Change::Written);
    QFile file(Spaces::folderOf(path, first.id) + QStringLiteral("space.tox"));
    QVERIFY(file.open(QIODevice::WriteOnly));
    file.write("its chats");
    file.close();

    const LockSetup::Second second = LockSetup::makeSecond(path, otherSpacePin);
    QCOMPARE(second.change, LockSetup::Change::Written);
    QVERIFY(second.id != first.id);
    // The earlier space: its PIN and recovery key open nothing, and its folder is gone.
    QCOMPARE(slotOf(path, spacePin), -1);
    QVERIFY(!recoveryOpens(path, first.recoveryKey));
    QCOMPARE(Spaces::ids(path), QStringList{Spaces::idText(second.id)});
    Opened opened;
    QCOMPARE(slotOf(path, otherSpacePin, opened), 1);
    QCOMPARE(opened.contents.spaceId, second.id);
    QCOMPARE(slotOf(path, firstPin), 0);
}

void TestLockSetup::eachPinChangeKeepsTheOtherSpace()
{
    const LockSetup::Result lock = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(lock.written);
    const LockSetup::Second made = LockSetup::makeSecond(path, spacePin);
    QCOMPARE(made.change, LockSetup::Change::Written);
    const QByteArray spaceSlot = slotBytes(path, 1);
    const QByteArray spaceRecovery = slotBytes(path, 3);

    // The main space's PIN changes: the second space's slots stay as they were.
    Opened main;
    QCOMPARE(slotOf(path, firstPin, main), 0);
    QCOMPARE(LockSetup::changePinOf(path, main, secondPin), LockSetup::Change::Written);
    QCOMPARE(slotOf(path, secondPin), 0);
    QCOMPARE(slotOf(path, firstPin), -1);
    QCOMPARE(slotOf(path, spacePin), 1);
    QCOMPARE(slotBytes(path, 1), spaceSlot);
    QCOMPARE(slotBytes(path, 3), spaceRecovery);
    QVERIFY(recoveryOpens(path, lock.recoveryKey));

    // The second space's PIN changes: the main space's slots stay, and its key.bin still opens with its SK.
    const QByteArray mainSlot = slotBytes(path, 0);
    const QByteArray mainRecovery = slotBytes(path, 2);
    Opened space;
    QCOMPARE(slotOf(path, spacePin, space), 1);
    QCOMPARE(LockSetup::changePinOf(path, space, otherSpacePin), LockSetup::Change::Written);
    Opened again;
    QCOMPARE(slotOf(path, otherSpacePin, again), 1);
    QCOMPARE(again.contents.spaceId, made.id);
    QCOMPARE(again.contents.sk.toByteArray(), space.contents.sk.toByteArray());
    QCOMPARE(slotOf(path, spacePin), -1);
    QCOMPARE(slotBytes(path, 0), mainSlot);
    QCOMPARE(slotBytes(path, 2), mainRecovery);
    QVERIFY(recoveryOpens(path, made.recoveryKey));
}

void TestLockSetup::aPinOfTheOtherSpaceIsRefused()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QCOMPARE(LockSetup::makeSecond(path, spacePin).change, LockSetup::Change::Written);
    const QByteArray before = vaultIn(path);
    Opened main;
    QCOMPARE(slotOf(path, firstPin, main), 0);
    QCOMPARE(LockSetup::changePinOf(path, main, spacePin), LockSetup::Change::Refused);
    Opened space;
    QCOMPARE(slotOf(path, spacePin, space), 1);
    QCOMPARE(LockSetup::changePinOf(path, space, firstPin), LockSetup::Change::Refused);
    QCOMPARE(LockSetup::changePinOf(path, space, QStringLiteral("111111")), LockSetup::Change::Refused);
    QVERIFY(!LockSetup::changePin(path, main, spacePin));
    QCOMPARE(vaultIn(path), before);
}

void TestLockSetup::eachNewRecoveryKeyKeepsTheOtherSpace()
{
    const LockSetup::Result lock = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(lock.written);
    const LockSetup::Second made = LockSetup::makeSecond(path, spacePin);
    QCOMPARE(made.change, LockSetup::Change::Written);

    Opened space;
    QCOMPARE(slotOf(path, spacePin, space), 1);
    const LockSetup::Result renewed = LockSetup::newRecoveryKey(path, space);
    QVERIFY(renewed.written);
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    Opened recovered;
    QVERIFY(recoveryOpens(path, renewed.recoveryKey, recovered));
    QCOMPARE(recovered.slot, 1);
    QVERIFY(recoveryOpens(path, lock.recoveryKey));

    Opened main;
    QCOMPARE(slotOf(path, firstPin, main), 0);
    const LockSetup::Result mainRenewed = LockSetup::newRecoveryKey(path, main);
    QVERIFY(mainRenewed.written);
    QVERIFY(!recoveryOpens(path, lock.recoveryKey));
    QVERIFY(recoveryOpens(path, renewed.recoveryKey));
    QCOMPARE(slotOf(path, spacePin), 1);
}

void TestLockSetup::deletingTheSecondSpaceKeepsTheMainOne()
{
    const LockSetup::Result lock = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(lock.written);
    const LockSetup::Second made = LockSetup::makeSecond(path, spacePin);
    QCOMPARE(made.change, LockSetup::Change::Written);
    const QByteArray mainSlot = slotBytes(path, 0);
    const QByteArray spaceSlot = slotBytes(path, 1);
    QVERIFY(LockSetup::removeSecond(path));
    QCOMPARE(vaultIn(path).size(), vaultSize);
    QCOMPARE(slotOf(path, spacePin), -1);
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    QVERIFY(slotBytes(path, 1) != spaceSlot);
    QVERIFY(!Spaces::present(path));
    QCOMPARE(slotOf(path, firstPin), 0);
    QCOMPARE(slotBytes(path, 0), mainSlot);
    QVERIFY(recoveryOpens(path, lock.recoveryKey));
    // And once gone, a change of the main PIN draws the second slots anew again.
    Opened main;
    QCOMPARE(slotOf(path, firstPin, main), 0);
    const QByteArray empty = slotBytes(path, 1);
    QVERIFY(LockSetup::changePin(path, main, secondPin));
    QVERIFY(slotBytes(path, 1) != empty);
}

void TestLockSetup::aNewFormatOrNoLockErasesTheSecondSpace()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QCOMPARE(LockSetup::makeSecond(path, spacePin).change, LockSetup::Change::Written);
    Opened main;
    QCOMPARE(slotOf(path, firstPin, main), 0);
    QVERIFY(LockSetup::changeFormat(path, main, QStringLiteral("7302"), Format::Four).written);
    QVERIFY(!Spaces::present(path));
    QCOMPARE(slotOf(path, QStringLiteral("7302")), 0);

    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QCOMPARE(LockSetup::makeSecond(path, spacePin).change, LockSetup::Change::Written);
    QVERIFY(Spaces::present(path));
    QVERIFY(LockSetup::remove(path));
    QVERIFY(!Spaces::present(path));

    // A lock made anew finds none either.
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QCOMPARE(LockSetup::makeSecond(path, spacePin).change, LockSetup::Change::Written);
    QVERIFY(LockSetup::make(path, secondPin, Format::Six).written);
    QVERIFY(!Spaces::present(path));
    QCOMPARE(slotOf(path, spacePin), -1);
}

void TestLockSetup::aLockOpenedWithoutThePinKeepsTheOtherSpace()
{
    const LockSetup::Result lock = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(lock.written);
    const LockSetup::Second made = LockSetup::makeSecond(path, spacePin);
    QCOMPARE(made.change, LockSetup::Change::Written);

    // The main space's recovery key: a new main PIN and key, the second space kept.
    Opened main;
    QVERIFY(recoveryOpens(path, lock.recoveryKey, main));
    LockSetup::Change change = LockSetup::Change::Failed;
    const LockSetup::Result mainAgain = LockSetup::renew(path, secondPin, 0, main.contents, &change);
    QCOMPARE(change, LockSetup::Change::Written);
    QVERIFY(mainAgain.written);
    Opened mainNow;
    QCOMPARE(slotOf(path, secondPin, mainNow), 0);
    QCOMPARE(mainNow.contents.sk.toByteArray(), main.contents.sk.toByteArray());
    QVERIFY(!recoveryOpens(path, lock.recoveryKey));
    QVERIFY(recoveryOpens(path, mainAgain.recoveryKey));
    QCOMPARE(slotOf(path, spacePin), 1);
    QVERIFY(recoveryOpens(path, made.recoveryKey));

    // The second space's recovery key: a new PIN and key for it, the main space kept.
    Opened space;
    QVERIFY(recoveryOpens(path, made.recoveryKey, space));
    QCOMPARE(space.slot, 1);
    const LockSetup::Result spaceAgain = LockSetup::renew(path, otherSpacePin, 1, space.contents, &change);
    QCOMPARE(change, LockSetup::Change::Written);
    Opened spaceNow;
    QCOMPARE(slotOf(path, otherSpacePin, spaceNow), 1);
    QCOMPARE(spaceNow.contents.sk.toByteArray(), space.contents.sk.toByteArray());
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    QVERIFY(recoveryOpens(path, spaceAgain.recoveryKey));
    QCOMPARE(slotOf(path, secondPin), 0);
    QVERIFY(recoveryOpens(path, mainAgain.recoveryKey));
    // A new PIN that opens the other slot is refused, and nothing is written.
    const QByteArray before = vaultIn(path);
    QVERIFY(!LockSetup::renew(path, secondPin, 1, space.contents, &change).written);
    QCOMPARE(change, LockSetup::Change::Refused);
    QCOMPARE(vaultIn(path), before);
}

void TestLockSetup::aSlotOfTheWrongKindChangesNothing()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QCOMPARE(LockSetup::makeSecond(path, spacePin).change, LockSetup::Change::Written);
    const QByteArray before = vaultIn(path);
    // The second space's slot cannot change the format or stand for the main one.
    Opened space;
    QCOMPARE(slotOf(path, spacePin, space), 1);
    QVERIFY(!LockSetup::changeFormat(path, space, QStringLiteral("7302"), Format::Four).written);
    space.slot = 0;
    QCOMPARE(LockSetup::changePinOf(path, space, secondPin), LockSetup::Change::Failed);
    QVERIFY(!LockSetup::newRecoveryKey(path, space).written);
    QCOMPARE(vaultIn(path), before);
}

/**
 * KHANDAQ (DESIGN-spaces.md 5.5): a vault bound by Windows whose pepper is not there, or is there but does not open
 * (DPAPI on another computer, another account, after a password reset; here a file of bytes no DPAPI gave): nothing
 * was checked, so no wrong PIN and no try counted; no pepper is made beside the vault; the recovery key still opens.
 */
void TestLockSetup::aKeyWindowsDoesNotGiveChecksNothingAndCountsNothing()
{
    const QByteArray pepper = randomBytes(32);
    const QByteArray recovery = LockVaultKit::makeVault(path, firstPin, Format::Six, Binding::Windows, pepper);
    const QString pepperPath = QDir(path).filePath(LockSession::pepperFile);
    const LockStore store(path, LockStore::Place(), false);
    for (const bool garbage : {false, true}) {
        const QByteArray notAPepper = randomBytes(262);
        if (garbage) {
            QFile file(pepperPath);
            QVERIFY(file.open(QIODevice::WriteOnly));
            file.write(notAPepper);
        }
        LockSession session(path, store);
        QSignalSpy unbound(&session, &LockSession::unbound);
        QSignalSpy wrong(&session, &LockSession::wrong);
        QSignalSpy opened(&session, &LockSession::opened);
        QElapsedTimer asked;
        asked.start();
        session.attemptPin(firstPin);
        QVERIFY(session.busy());
        QVERIFY(unbound.wait(5000));
        // As long as any answer, so the time says nothing either.
        QVERIFY(asked.elapsed() >= LockSession::minimumAnswerMs - 20);
        QVERIFY(!session.busy());
        QCOMPARE(wrong.count(), 0);
        QCOMPARE(opened.count(), 0);
        session.attemptPin(secondPin);
        QVERIFY(unbound.wait(5000));
        QCOMPARE(wrong.count(), 0);
        QCOMPARE(session.store().load().tries.n, 0);
        // No pepper is made beside a vault there is, and one there is not written over.
        QCOMPARE(QFileInfo::exists(pepperPath), garbage);
        if (garbage) {
            QFile file(pepperPath);
            QVERIFY(file.open(QIODevice::ReadOnly));
            QCOMPARE(file.readAll(), notAPepper);
        }
        QVERIFY(session.attemptRecovery(recoveryText(recovery)));
        QVERIFY(opened.wait(5000));
        QCOMPARE(opened.first().at(1).toBool(), true);
    }
}

/**
 * KHANDAQ (DESIGN-spaces.md 5.5, 11): Windows: a lock whose pepper DPAPI does not give back opens with the recovery
 * key, and the PIN set then (a vault made anew) takes a new pepper, which opens it; on the other systems a vault
 * made here has no binding.
 */
void TestLockSetup::aLockMadeAnewTakesANewKeyWhenTheOldOneDoesNotOpen()
{
#ifndef Q_OS_WIN
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QVERIFY(!QFileInfo::exists(QDir(path).filePath(LockSession::pepperFile)));
    QSKIP("Only Windows binds a vault, with DPAPI");
#else
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    const QString pepperPath = QDir(path).filePath(LockSession::pepperFile);
    QVERIFY(QFileInfo::exists(pepperPath));
    const QByteArray notAPepper = randomBytes(262);
    {
        QFile file(pepperPath);
        QVERIFY(file.open(QIODevice::WriteOnly));
        file.write(notAPepper);
    }
    const LockStore store(path, LockStore::Place(), false);
    {
        LockSession session(path, store);
        QSignalSpy unbound(&session, &LockSession::unbound);
        session.attemptPin(firstPin);
        QVERIFY(unbound.wait(5000));
        QSignalSpy opened(&session, &LockSession::opened);
        QVERIFY(session.attemptRecovery(recoveryText(made.recoveryKey)));
        QVERIFY(opened.wait(5000));
        Opened byKey;
        QVERIFY(session.takeOpened(byKey));
        // The PIN set after the recovery key: the lock made anew (renew, without a second space), with a new pepper.
        QVERIFY(LockSetup::renew(path, secondPin, 0, byKey.contents).written);
    }
    QFile file(pepperPath);
    QVERIFY(file.open(QIODevice::ReadOnly));
    QVERIFY(file.readAll() != notAPepper);
    LockSession session(path, store);
    QSignalSpy opened(&session, &LockSession::opened);
    session.attemptPin(secondPin);
    QVERIFY(opened.wait(5000));
    QCOMPARE(opened.first().at(0).toInt(), 0);
#endif
}

/**
 * KHANDAQ (DESIGN-spaces.md 5.5, 6): a wait the lock is in is said first, as for any try, and the binding's silence
 * after it; neither counts. Five wrong PINs under a vault that binds nothing start the wait; the vault then bound by
 * Windows, its pepper not there.
 */
void TestLockSetup::aWaitInForceIsSaidBeforeTheBindingsSilence()
{
    LockVaultKit::makeVault(path, firstPin, Format::Six);
    const LockStore store(path, LockStore::Place(), false);
    {
        LockSession session(path, store);
        QSignalSpy wrong(&session, &LockSession::wrong);
        for (int i = 0; i < 5; ++i) {
            session.attemptPin(QStringLiteral("73026%1").arg(i));
            QVERIFY(wrong.wait(5000));
        }
        QVERIFY(wrong.last().at(1).toLongLong() > 0);
    }
    LockVaultKit::makeVault(path, firstPin, Format::Six, Binding::Windows, randomBytes(32));
    LockSession session(path, store);
    QSignalSpy refused(&session, &LockSession::refused);
    QSignalSpy unbound(&session, &LockSession::unbound);
    session.attemptPin(firstPin);
    QVERIFY(refused.wait(5000));
    QVERIFY(refused.first().at(0).toLongLong() > 0);
    QCOMPARE(unbound.count(), 0);
    QCOMPARE(session.store().load().tries.n, 5);
}

QTEST_GUILESS_MAIN(TestLockSetup)
#include "locksetup_test.moc"
