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

#include "src/persistence/locksession.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/lockstore.h"
#include "src/persistence/lockvault.h"
#include "src/widget/air/airlockflow.h"
#include "src/widget/air/airlockscreen.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"

#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QLabel>
#include <QLineEdit>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 7.2, 11, 13.3): the questions of the lock driven as a person would,
 * with the vault read back as the lock screen reads it: set with its recovery key once, refused when weak or
 * mistyped, changed after the PIN in force, which counts as a try of the lock, a new format and a new key, taken
 * off, and set again after it opened without the PIN.
 */
namespace {
using namespace LockVault;
using AirStrings::Text;

const QString firstPin = QStringLiteral("482915");
const QString secondPin = QStringLiteral("730264");

QByteArray vaultIn(const QString& folder)
{
    QFile file(QDir(folder).filePath(LockSession::vaultFile));
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

bool opens(const QString& folder, const QString& typed)
{
    QByteArray pepper;
    Header header;
    if (readHeader(vaultIn(folder), header) && header.binding == Binding::Windows) {
        windowsPepper(QDir(folder).filePath(LockSession::pepperFile), pepper);
    }
    Opened opened;
    return unlock(vaultIn(folder), typed, opened, pepper);
}

bool recoveryOpens(const QString& folder, const QByteArray& key)
{
    Opened opened;
    return unlockWithRecovery(vaultIn(folder), key, opened);
}

/** The dialog on top of window, the newest that shows. */
AirDialog* topDialog(QWidget* window)
{
    const QList<AirDialog*> dialogs = window->findChildren<AirDialog*>();
    for (int i = dialogs.size() - 1; i >= 0; --i) {
        if (dialogs.at(i)->isVisible()) {
            return dialogs.at(i);
        }
    }
    return nullptr;
}

/** Waits for a dialog that holds a child named name, at most 10 s. */
AirDialog* waitForDialogWith(QWidget* window, const QString& name)
{
    QElapsedTimer waited;
    waited.start();
    while (waited.elapsed() < 10000) {
        AirDialog* const dialog = topDialog(window);
        if (dialog && dialog->findChild<QWidget*>(name)) {
            return dialog;
        }
        QTest::qWait(20);
    }
    return nullptr;
}

/** The text of the notice on top, at most 10 s. */
QString waitForNotice(QWidget* window, const QString& title)
{
    QElapsedTimer waited;
    waited.start();
    while (waited.elapsed() < 10000) {
        AirDialog* const dialog = topDialog(window);
        if (dialog && dialog->accessibleName() == title) {
            return dialog->accessibleDescription();
        }
        QTest::qWait(20);
    }
    return QString();
}

void type(AirDialog* dialog, const QString& name, const QString& text)
{
    auto* const field = dialog->findChild<AirSecretField*>(name);
    QVERIFY2(field, qPrintable(name));
    field->edit()->setText(text);
}

/** What the recovery key dialog shows, read back as the lock screen reads a typed key. */
QByteArray shownKey(AirDialog* dialog)
{
    auto* const text = dialog->findChild<QLabel*>(QStringLiteral("lockRecoveryKeyText"));
    QByteArray key;
    if (text) {
        readRecovery(text->text(), key);
    }
    return key;
}
} // namespace

class TestAirLockFlow : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void turningOnSetsALockAndShowsItsKeyOnce();
    void aWeakOrMistypedPinSetsNothing();
    void aQuestionClosedSetsNothing();
    void aKeyNotKeptIsSaidInOneSentence();
    void changingThePinAsksTheOneInForceAndKeepsTheKey();
    void aWrongPinInForceCountsAndSaysTheLockWords();
    void anotherFormatTakesANewKey();
    void aNewRecoveryKeyReplacesTheOld();
    void turningOffTakesTheVault();
    void openedWithoutThePinANewOneIsSet();
    void theWordsOfFormatsAndIntervals();

private:
    AirLockFlow::Place place();
    /** Runs a flow and waits for its end. */
    bool finished(int ms = 15000);

    std::unique_ptr<QTemporaryDir> folder;
    QString path;
    std::unique_ptr<QWidget> window;
    int ends = 0;
    bool changed = false;
    AirLockFlow::Done done;
};

void TestAirLockFlow::init()
{
    folder.reset(new QTemporaryDir);
    QVERIFY(folder->isValid());
    path = folder->path();
    window.reset(new QWidget);
    window->resize(800, 700);
    window->show();
    ends = 0;
    changed = false;
    done = [this](bool result) {
        ++ends;
        changed = result;
    };
}

void TestAirLockFlow::cleanup()
{
    window.reset();
    folder.reset();
}

AirLockFlow::Place TestAirLockFlow::place()
{
    AirLockFlow::Place where;
    where.folder = path;
    const QString kept = path;
    // Kept out of the system's credential store, as the tests of the lock screen are.
    where.makeSession = [kept](QObject* parent) {
        return new LockSession(kept, LockStore(kept, LockStore::Place(), false), parent);
    };
    return where;
}

bool TestAirLockFlow::finished(int ms)
{
    QElapsedTimer waited;
    waited.start();
    while (ends == 0 && waited.elapsed() < ms) {
        QTest::qWait(20);
    }
    return ends == 1;
}

void TestAirLockFlow::turningOnSetsALockAndShowsItsKeyOnce()
{
    AirLockFlow::turnOn(window.get(), place(), done);
    AirDialog* const ask = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(ask);
    type(ask, QStringLiteral("lockNewField"), firstPin);
    type(ask, QStringLiteral("lockAgainField"), firstPin);
    ask->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    const QByteArray key = shownKey(shown);
    QCOMPARE(key.size(), recoveryKeySize);
    QCOMPARE(ends, 0);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(LockSession::exists(path));
    QVERIFY(opens(path, firstPin));
    QVERIFY(recoveryOpens(path, key));
    LockVault::Format format = LockVault::Format::Password;
    QVERIFY(LockSession::exists(path, &format));
    QCOMPARE(static_cast<int>(format), static_cast<int>(LockVault::Format::Six));
}

void TestAirLockFlow::aWeakOrMistypedPinSetsNothing()
{
    AirLockFlow::turnOn(window.get(), place(), done);
    AirDialog* ask = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(ask);
    type(ask, QStringLiteral("lockNewField"), QStringLiteral("123456"));
    type(ask, QStringLiteral("lockAgainField"), QStringLiteral("123456"));
    ask->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockTurnOnTitle)), AirStrings::text(Text::LockCannotUse));
    QVERIFY(!LockSession::exists(path));
    topDialog(window.get())->accept();

    ends = 0;
    AirLockFlow::turnOn(window.get(), place(), done);
    ask = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(ask);
    type(ask, QStringLiteral("lockNewField"), firstPin);
    type(ask, QStringLiteral("lockAgainField"), secondPin);
    ask->accept();
    QVERIFY(finished());
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockTurnOnTitle)), AirStrings::text(Text::LockNoMatch));
    QVERIFY(!LockSession::exists(path));
}

void TestAirLockFlow::aQuestionClosedSetsNothing()
{
    AirLockFlow::turnOn(window.get(), place(), done);
    AirDialog* const ask = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(ask);
    type(ask, QStringLiteral("lockNewField"), firstPin);
    QTest::keyClick(ask, Qt::Key_Escape);
    QVERIFY(finished());
    QVERIFY(!changed);
    QVERIFY(!LockSession::exists(path));
}

void TestAirLockFlow::aKeyNotKeptIsSaidInOneSentence()
{
    AirLockFlow::showRecoveryKey(window.get(), randomBytes(recoveryKeySize), [this] { done(false); });
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    QTest::keyClick(shown, Qt::Key_Escape);
    QVERIFY(finished());
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockRecoveryDeclinedTitle)),
             AirStrings::text(Text::LockRecoveryDeclined));
}

void TestAirLockFlow::changingThePinAsksTheOneInForceAndKeepsTheKey()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    AirLockFlow::changePin(window.get(), place(), done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), secondPin);
    type(next, QStringLiteral("lockAgainField"), secondPin);
    next->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(!opens(path, firstPin));
    QVERIFY(opens(path, secondPin));
    QVERIFY(recoveryOpens(path, made.recoveryKey));
}

void TestAirLockFlow::aWrongPinInForceCountsAndSaysTheLockWords()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const QByteArray before = vaultIn(path);
    AirLockFlow::changePin(window.get(), place(), done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), secondPin);
    current->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockFailedTitle)),
             AirLockScreen::wrongWords(false, -1));
    QCOMPARE(vaultIn(path), before);
    // The one counter of the lock took it.
    LockStore store(path, LockStore::Place(), false);
    QCOMPARE(store.load().tries.n, 1);
}

void TestAirLockFlow::anotherFormatTakesANewKey()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    AirLockFlow::changeFormat(window.get(), place(), Format::Password, done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), QStringLiteral("a lock password"));
    type(next, QStringLiteral("lockAgainField"), QStringLiteral("a lock password"));
    next->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    const QByteArray key = shownKey(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(opens(path, QStringLiteral("a lock password")));
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    QVERIFY(recoveryOpens(path, key));
}

void TestAirLockFlow::aNewRecoveryKeyReplacesTheOld()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    AirLockFlow::newRecoveryKey(window.get(), place(), done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    const QByteArray key = shownKey(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    QVERIFY(recoveryOpens(path, key));
    QVERIFY(opens(path, firstPin));
}

void TestAirLockFlow::turningOffTakesTheVault()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    AirLockFlow::turnOff(window.get(), place(), done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(!LockSession::exists(path));
}

void TestAirLockFlow::openedWithoutThePinANewOneIsSet()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    AirLockFlow::setAfterForgot(window.get(), place(), done);
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    // No PIN in force is asked: the lock opened without it.
    QVERIFY(!next->findChild<QWidget*>(QStringLiteral("lockCurrentField")));
    type(next, QStringLiteral("lockNewField"), secondPin);
    type(next, QStringLiteral("lockAgainField"), secondPin);
    next->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    const QByteArray key = shownKey(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(!opens(path, firstPin));
    QVERIFY(opens(path, secondPin));
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    QVERIFY(recoveryOpens(path, key));
}

void TestAirLockFlow::theWordsOfFormatsAndIntervals()
{
    QCOMPARE(AirLockFlow::intervalName(0), AirStrings::text(Text::LockAfterNow));
    QCOMPARE(AirLockFlow::intervalName(300), AirStrings::appDigits(AirStrings::text(Text::LockAfterMinutesFew).arg(5)));
    QCOMPARE(AirLockFlow::intervalName(3600), AirStrings::appDigits(AirStrings::text(Text::LockAfterHour).arg(1)));
    QCOMPARE(AirLockFlow::formatName(Format::Password), AirStrings::text(Text::LockFormatPassword));
    QCOMPARE(AirLockFlow::formatName(Format::Four), AirStrings::appDigits(AirStrings::text(Text::LockFormatFour).arg(4)));
    // KHANDAQ (task 18, D10): what Erase everything says goes.
    QCOMPARE(AirLockFlow::eraseWords({}), AirStrings::text(Text::LockEraseNone));
    QCOMPARE(AirLockFlow::eraseWords({QStringLiteral("Amina")}),
             AirStrings::text(Text::LockEraseOne).arg(QStringLiteral("Amina")));
    const QString many = AirLockFlow::eraseWords({QStringLiteral("Amina"), QStringLiteral("work")});
    QVERIFY(many.contains(QStringLiteral("Amina")));
    QVERIFY(many.contains(QStringLiteral("work")));
    QVERIFY(many.contains(AirStrings::appDigits(QStringLiteral("2"))));
}

QTEST_MAIN(TestAirLockFlow)
#include "airlockflow_test.moc"
