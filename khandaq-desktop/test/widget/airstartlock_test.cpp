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
#include "src/persistence/lockstore.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/lockvault.h"
#include "src/persistence/spaces.h"
#include "src/widget/air/airlockscreen.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartlock.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airwidgets.h"
#include "test/widget/lockvaultkit.h"

#include <QDir>
#include <QFile>
#include <QLineEdit>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 5.6, 11): the lock of a start, before a profile at level 2 opens, on a
 * vault made here with a light Argon2id: the PIN and the recovery key open the profile's .lockkey and give its
 * password, the profile's password opens it as it is, a .lockkey that does not open leads back to that password, and
 * Erase everything begins only where it began.
 */
namespace {
using namespace LockVault;

const QString mainPin = QStringLiteral("482915");
const QString spacePin = QStringLiteral("915372");
const QString profileName = QStringLiteral("Amina");
const QString profilePassword = QStringLiteral("the password 1");

bool waitFor(QSignalSpy& spy, int ms = 5000)
{
    return spy.count() > 0 || spy.wait(ms);
}

AirDialog* topDialog(QWidget* over)
{
    const QList<AirDialog*> dialogs = over->findChildren<AirDialog*>();
    for (int i = dialogs.size() - 1; i >= 0; --i) {
        if (dialogs.at(i)->isVisible()) {
            return dialogs.at(i);
        }
    }
    return nullptr;
}

QByteArray vaultIn(const QString& folder)
{
    QFile file(QDir(folder).filePath(LockSession::vaultFile));
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}
} // namespace

class TestAirStartLock : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void theRightPinGivesThePasswordOfTheFile();
    void aWrongPinOpensNothing();
    void aFileThatDoesNotOpenLeadsToTheProfilePassword();
    void aRecoveryKeyGivesThePasswordAndKeepsItsSlot();
    void theProfilePasswordOpensTheProfileAsItIs();
    void eraseEverythingEndsTheLockOnlyOnceBegun();
    void theSecondSpacesPinOpensItInsteadOfTheProfile();

private:
    /** The start lock of the profile, on a vault with mainPin; its .lockkey sealed under the vault's SK. */
    AirStartLock* makeLock(bool fileUnderTheVaultsSk = true);
    void typePin(const QString& pin);

    std::unique_ptr<QTemporaryDir> folder;
    QByteArray recovery;
    SecretKey sk;
    std::unique_ptr<AirStartLock> lock;
};

void TestAirStartLock::init()
{
    folder.reset(new QTemporaryDir);
    QVERIFY(folder->isValid());
}

void TestAirStartLock::cleanup()
{
    lock.reset();
    folder.reset();
}

AirStartLock* TestAirStartLock::makeLock(bool fileUnderTheVaultsSk)
{
    recovery = LockVaultKit::makeVault(folder->path(), mainPin, Format::Six);
    // KHANDAQ (task 18, D8): and a second space behind spacePin.
    if (LockSetup::makeSecond(folder->path(), spacePin).change != LockSetup::Change::Written) {
        return nullptr;
    }
    Opened opened;
    if (!unlockWithRecovery(vaultIn(folder->path()), recovery, opened)) {
        return nullptr;
    }
    sk = SecretKey::fromBytes(opened.contents.sk.toByteArray());
    const SecretKey other = SecretKey::fromBytes(randomBytes(keySize));
    if (!LockLevel::write(folder->path(), profileName, fileUnderTheVaultsSk ? sk : other, profilePassword)) {
        return nullptr;
    }
    std::unique_ptr<LockSession> session(
        new LockSession(folder->path(), LockStore(folder->path(), LockStore::Place(), false)));
    lock.reset(new AirStartLock(folder->path(), profileName, std::move(session),
                                [](const QString& typed) { return typed == profilePassword; }));
    lock->show();
    QTest::qWait(50);
    return lock.get();
}

void TestAirStartLock::typePin(const QString& pin)
{
    QTest::keyClicks(lock->screen(), pin);
}

void TestAirStartLock::theRightPinGivesThePasswordOfTheFile()
{
    QVERIFY(makeLock());
    QSignalSpy finished(lock.get(), &QDialog::finished);
    typePin(mainPin);
    QVERIFY(waitFor(finished));
    QCOMPARE(lock->outcome().kind, AirStartLock::Outcome::Kind::Opened);
    QCOMPARE(lock->outcome().password, profilePassword);
    QVERIFY(!lock->outcome().withoutPin);
    QVERIFY(!lock->outcome().slot);
}

void TestAirStartLock::aWrongPinOpensNothing()
{
    QVERIFY(makeLock());
    QSignalSpy finished(lock.get(), &QDialog::finished);
    typePin(QStringLiteral("730264"));
    QVERIFY(!finished.wait(1500));
    QVERIFY(lock->isVisible());
    QCOMPARE(lock->outcome().kind, AirStartLock::Outcome::Kind::Closed);
    QVERIFY(lock->outcome().password.isEmpty());
}

void TestAirStartLock::aFileThatDoesNotOpenLeadsToTheProfilePassword()
{
    QVERIFY(makeLock(false));
    QSignalSpy finished(lock.get(), &QDialog::finished);
    typePin(mainPin);
    QVERIFY(waitFor(finished));
    // No lock out: the sign-in window asks for the password, and the main window does not ask for the PIN again.
    QCOMPARE(lock->outcome().kind, AirStartLock::Outcome::Kind::KeyFailed);
    QVERIFY(lock->outcome().password.isEmpty());
}

void TestAirStartLock::aRecoveryKeyGivesThePasswordAndKeepsItsSlot()
{
    QVERIFY(makeLock());
    QSignalSpy finished(lock.get(), &QDialog::finished);
    lock->screen()->findChild<AirButton*>(QStringLiteral("lockForgot"))->click();
    AirDialog* const forgot = topDialog(lock.get());
    QVERIFY(forgot);
    forgot->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    AirDialog* const asked = topDialog(lock.get());
    QVERIFY(asked);
    asked->findChild<QLineEdit*>(QStringLiteral("lockRecoveryField"))->setText(recoveryText(recovery));
    asked->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    QVERIFY(waitFor(finished));
    QCOMPARE(lock->outcome().kind, AirStartLock::Outcome::Kind::Opened);
    QCOMPARE(lock->outcome().password, profilePassword);
    QVERIFY(lock->outcome().withoutPin);
    // The slot the key opened, for the new PIN to keep its SK and with it the profile's .lockkey.
    QVERIFY(lock->outcome().slot);
    QCOMPARE(lock->outcome().slot->contents.sk.toByteArray(), sk.toByteArray());
}

void TestAirStartLock::theProfilePasswordOpensTheProfileAsItIs()
{
    QVERIFY(makeLock(false));
    QSignalSpy finished(lock.get(), &QDialog::finished);
    lock->screen()->findChild<AirButton*>(QStringLiteral("lockForgot"))->click();
    AirDialog* const forgot = topDialog(lock.get());
    QVERIFY(forgot);
    auto* const choice = forgot->findChild<AirButton*>(QStringLiteral("dialogChoice0"));
    QVERIFY(choice);
    choice->click();
    AirDialog* const asked = topDialog(lock.get());
    QVERIFY(asked);
    asked->findChild<AirSecretField*>(QStringLiteral("lockProfilePasswordField"))->edit()->setText(profilePassword);
    asked->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    QVERIFY(waitFor(finished));
    // Whatever the .lockkey holds: the password typed opened the profile's file.
    QCOMPARE(lock->outcome().kind, AirStartLock::Outcome::Kind::Opened);
    QCOMPARE(lock->outcome().password, profilePassword);
    QVERIFY(lock->outcome().withoutPin);
    QVERIFY(!lock->outcome().slot);
}

void TestAirStartLock::eraseEverythingEndsTheLockOnlyOnceBegun()
{
    QVERIFY(makeLock());
    QSignalSpy finished(lock.get(), &QDialog::finished);
    int asked = 0;
    lock->beginErase = [&asked] {
        ++asked;
        return false;
    };
    emit lock->screen()->eraseDue();
    QCOMPARE(asked, 1);
    QVERIFY(lock->isVisible());
    QCOMPARE(finished.count(), 0);
    lock->beginErase = [&asked] {
        ++asked;
        return true;
    };
    emit lock->screen()->eraseDue();
    QVERIFY(waitFor(finished));
    QCOMPARE(lock->outcome().kind, AirStartLock::Outcome::Kind::Erase);
    QVERIFY(lock->outcome().password.isEmpty());
}

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 3.3): at the start lock the second space's PIN opens the second space, not the
 * profile of the start, whose .lockkey is not read; without the build switch it is a wrong PIN.
 */
void TestAirStartLock::theSecondSpacesPinOpensItInsteadOfTheProfile()
{
    QVERIFY(makeLock());
    typePin(spacePin);
    QTest::qWait(1500);
    QVERIFY(lock->isVisible());
    QCOMPARE(lock->outcome().kind, AirStartLock::Outcome::Kind::Closed);
    lock.reset();

    Spaces::setEnabledForTest(true);
    QVERIFY(makeLock());
    typePin(spacePin);
    QTRY_VERIFY_WITH_TIMEOUT(!lock->isVisible(), 5000);
    const AirStartLock::Outcome& outcome = lock->outcome();
    QCOMPARE(outcome.kind, AirStartLock::Outcome::Kind::Space);
    QVERIFY(outcome.password.isEmpty());
    QVERIFY(!outcome.withoutPin);
    QVERIFY(outcome.slot);
    QCOMPARE(outcome.slot->slot, 1);
    QCOMPARE(int(outcome.slot->contents.kind), 2);
    Spaces::setEnabledForTest(false);
}

QTEST_MAIN(TestAirStartLock)
#include "airstartlock_test.moc"
