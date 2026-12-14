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
#include "src/widget/air/airlockflow.h"
#include "src/widget/air/airlockscreen.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"
#include "test/widget/lockvaultkit.h"

#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QLabel>
#include <QLineEdit>
#include <QMap>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <tox/tox.h>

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
/** KHANDAQ (task 18, D8): the second space's PIN. */
const QString spacePin = QStringLiteral("915372");

/** KHANDAQ (task 18, D8): a plain profile file made by toxcore without network, and its ID. */
QByteArray makeSave(QString* id)
{
    Tox_Options* const options = tox_options_new(nullptr);
    tox_options_set_udp_enabled(options, false);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_ipv6_enabled(options, false);
    Tox* const tox = tox_new(options, nullptr);
    tox_options_free(options);
    if (tox == nullptr) {
        return QByteArray();
    }
    QByteArray address(TOX_ADDRESS_SIZE, '\0');
    tox_self_get_address(tox, reinterpret_cast<uint8_t*>(address.data()));
    *id = QString::fromLatin1(address.toHex()).toUpper();
    QByteArray data(static_cast<int>(tox_get_savedata_size(tox)), '\0');
    tox_get_savedata(tox, reinterpret_cast<uint8_t*>(data.data()));
    tox_kill(tox);
    return data;
}

/** KHANDAQ (task 18, D8): the slot typed opens, -1 for none. */
int slotOf(const QString& folder, const QString& typed)
{
    QFile file(QDir(folder).filePath(LockSession::vaultFile));
    Opened opened;
    return file.open(QIODevice::ReadOnly) && unlock(file.readAll(), typed, opened) ? opened.slot : -1;
}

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

/** The SK the main slot holds, opened with typed; a key of zeros when it does not open. */
SecretKey skOf(const QString& folder, const QString& typed)
{
    QByteArray pepper;
    Header header;
    if (readHeader(vaultIn(folder), header) && header.binding == Binding::Windows) {
        windowsPepper(QDir(folder).filePath(LockSession::pepperFile), pepper);
    }
    Opened opened;
    if (!unlock(vaultIn(folder), typed, opened, pepper)) {
        return SecretKey::fromBytes(QByteArray(keySize, '\0'));
    }
    return SecretKey::fromBytes(opened.contents.sk.toByteArray());
}

/** KHANDAQ (task 18, D6): the copies of a credential store of the test's own. */
using Copies = std::shared_ptr<QMap<QString, QString>>;

LockLevel::CopyStore storeOf(const Copies& copies)
{
    LockLevel::CopyStore store;
    store.supported = true;
    store.load = [copies](const QString& name, QString& value) {
        if (!copies->contains(name)) {
            return false;
        }
        value = copies->value(name);
        return true;
    };
    store.save = [copies](const QString& name, const QString& value) {
        copies->insert(name, value);
        return true;
    };
    store.remove = [copies](const QString& name) {
        copies->remove(name);
        return true;
    };
    return store;
}

const QString profileName = QStringLiteral("Amina");
const QString profilePassword = QStringLiteral("the password 1");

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
    void aKeyWindowsDoesNotGiveIsNoWrongPinInForce();
    void anotherFormatTakesANewKey();
    void aMistypedPasswordIsSaidInThePasswordsWords();
    void aNewRecoveryKeyReplacesTheOld();
    void theWordsOfANewKeyPresumeNoKey();
    void turningOffTakesTheVault();
    void openedWithoutThePinANewOneIsSet();
    void theWordsOfFormatsAndIntervals();
    void levelTwoTakesThePinInForceAndThePasswordThenTheCopyGoes();
    void aWrongProfilePasswordOrPinSealsNothing();
    void levelOneWritesTheCopyBackThenTheFileGoes();
    void turningTheLockOffAtLevelTwoAsksForLevelOneFirst();
    void aNewPinAfterARecoveryKeyKeepsTheSkAndEveryFile();
    void aNewPinAfterTheProfilePasswordSealsThisProfileAgain();
    void aSecondSpaceIsMadeAfterThePinInForceAndShowsItsKeyOnce();
    void aSecondPinThatIsTheMainOneMakesNoSpace();
    void theSecondSpaceIsOnlyOfferedWithTheSwitch();
    void thePinOfTheOtherSpaceIsSaidAsAWrongOne();
    void deletingTheSpaceAsksItsPinOnceMore();
    void aChangeThatErasesTheSecondSpaceSaysSo();
    void aNewPinAfterTheSecondSpacesRecoveryKeyKeepsBoth();
    void anImportedProfileIsRefusedWhenItIsTheOpenOne();

private:
    AirLockFlow::Place place();
    /** KHANDAQ (task 18, D6): place with the profile of the tests, its password checked, on copies. */
    AirLockFlow::Place placeWithProfile(const Copies& copies);
    /** Level 2 turned on through its questions. */
    bool turnLevelTwoOn(const Copies& copies);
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

AirLockFlow::Place TestAirLockFlow::placeWithProfile(const Copies& copies)
{
    AirLockFlow::Place where = place();
    where.profile.name = profileName;
    where.profile.passwordOpens = [](const QString& typed) { return typed == profilePassword; };
    where.profile.autoLogin = true;
    where.profile.store = storeOf(copies);
    return where;
}

bool TestAirLockFlow::turnLevelTwoOn(const Copies& copies)
{
    ends = 0;
    AirLockFlow::levelTwoOn(window.get(), placeWithProfile(copies), done);
    AirDialog* const asked = waitForDialogWith(window.get(), QStringLiteral("lockLevelTwoPasswordField"));
    if (!asked || asked->accessibleName() != AirStrings::text(Text::LockLevelTwoQuestion)) {
        return false;
    }
    asked->findChild<AirSecretField*>(QStringLiteral("lockCurrentField"))->edit()->setText(firstPin);
    asked->findChild<AirSecretField*>(QStringLiteral("lockLevelTwoPasswordField"))->edit()->setText(profilePassword);
    asked->accept();
    return finished() && changed;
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
    // KHANDAQ (K5, X-2; docs/DESIGN-spaces.md 13.2): Android's words, the title of a new lock and the two that differ.
    QCOMPARE(waitForNotice(window.get(), QStringLiteral("Set a PIN")), QStringLiteral("The PINs do not match. Set it again."));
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
    // KHANDAQ (K5, X-2; docs/DESIGN-spaces.md 7.3): the words of the lock screen, "Wrong PIN.", nothing more.
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockFailedTitle)), QStringLiteral("Wrong PIN."));
    QCOMPARE(AirLockScreen::wrongWords(false, -1), QStringLiteral("Wrong PIN."));
    QCOMPARE(AirLockScreen::wrongWords(true, -1), QStringLiteral("Wrong password."));
    QCOMPARE(vaultIn(path), before);
    // The one counter of the lock took it.
    LockStore store(path, LockStore::Place(), false);
    QCOMPARE(store.load().tries.n, 1);
}

/**
 * KHANDAQ (DESIGN-spaces.md 5.5): the PIN in force asked for a change, under a vault bound by Windows whose pepper is
 * not given back: the words of the lock for it, not "Wrong PIN.", nothing counted, nothing written.
 */
void TestAirLockFlow::aKeyWindowsDoesNotGiveIsNoWrongPinInForce()
{
    LockVaultKit::makeVault(path, firstPin, Format::Six, LockVault::Binding::Windows, LockVault::randomBytes(32));
    const QByteArray before = vaultIn(path);
    AirLockFlow::changePin(window.get(), place(), done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockFailedTitle)),
             AirStrings::text(Text::LockUnbound));
    QCOMPARE(vaultIn(path), before);
    LockStore store(path, LockStore::Place(), false);
    QCOMPARE(store.load().tries.n, 0);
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

/**
 * KHANDAQ (K5, X-2; docs/DESIGN-spaces.md 13.2): setting a lock that takes a password says "password" where a PIN says
 * "PIN": the field that repeats it and the words when the two differ, Android's set.
 */
void TestAirLockFlow::aMistypedPasswordIsSaidInThePasswordsWords()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    AirLockFlow::changeFormat(window.get(), place(), Format::Password, done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    auto* const currentField = current->findChild<AirSecretField*>(QStringLiteral("lockCurrentField"));
    QVERIFY(currentField);
    QCOMPARE(currentField->edit()->placeholderText(), QStringLiteral("Enter the current PIN"));
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    auto* const again = next->findChild<AirSecretField*>(QStringLiteral("lockAgainField"));
    QVERIFY(again);
    QCOMPARE(again->edit()->placeholderText(), QStringLiteral("Repeat the password"));
    type(next, QStringLiteral("lockNewField"), QStringLiteral("a lock password"));
    type(next, QStringLiteral("lockAgainField"), QStringLiteral("another lock password"));
    next->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    const QString title =
        AirStrings::text(Text::LockFormatTitle).arg(AirLockFlow::formatName(Format::Password));
    QCOMPARE(waitForNotice(window.get(), title), QStringLiteral("The passwords do not match. Set it again."));
    QVERIFY(opens(path, firstPin));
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
    AirLockFlow::setAfterForgot(window.get(), place(), AirLockFlow::Kept(), done);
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

void TestAirLockFlow::theWordsOfANewKeyPresumeNoKey()
{
    // KHANDAQ (follow-ups 09.12; docs/DESIGN-spaces.md 11, 14): the words under New recovery key and before another
    // format are those of Android and iOS, where a lock made from the PIN of a build before the vault has no recovery
    // key: they say what a new key does to any earlier one, never that the person has one.
    for (const Text words : {Text::LockNewRecoveryDetail, Text::LockFormatMessage}) {
        const QString said = AirStrings::text(words);
        QVERIFY2(!said.contains(QStringLiteral("you have now")), qPrintable(said));
        QVERIFY2(said.contains(QStringLiteral("any earlier key"), Qt::CaseInsensitive), qPrintable(said));
    }
}

void TestAirLockFlow::theWordsOfFormatsAndIntervals()
{
    // KHANDAQ (K5, X-2; docs/DESIGN-spaces.md 13.1, 13.2): Lock timeout in the phones' words, every interval.
    QCOMPARE(AirLockFlow::intervalName(0), QStringLiteral("Immediately"));
    QCOMPARE(AirLockFlow::intervalName(60), QStringLiteral("After 1 minute"));
    QCOMPARE(AirLockFlow::intervalName(300), QStringLiteral("After 5 minutes"));
    QCOMPARE(AirLockFlow::intervalName(900), QStringLiteral("After 15 minutes"));
    QCOMPARE(AirLockFlow::intervalName(1800), QStringLiteral("After 30 minutes"));
    QCOMPARE(AirLockFlow::intervalName(3600), QStringLiteral("After 1 hour"));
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

void TestAirLockFlow::levelTwoTakesThePinInForceAndThePasswordThenTheCopyGoes()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const Copies copies = std::make_shared<QMap<QString, QString>>();
    copies->insert(profileName, profilePassword);
    QVERIFY(!AirLockFlow::levelTwoIsOn(placeWithProfile(copies)));
    QVERIFY(turnLevelTwoOn(copies));
    QVERIFY(AirLockFlow::levelTwoIsOn(placeWithProfile(copies)));
    // The password under the SK of the main slot, and no copy of it left.
    QString sealed;
    QVERIFY(LockLevel::read(path, profileName, skOf(path, firstPin), sealed));
    QCOMPARE(sealed, profilePassword);
    QVERIFY(!copies->contains(profileName));
}

void TestAirLockFlow::aWrongProfilePasswordOrPinSealsNothing()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const Copies copies = std::make_shared<QMap<QString, QString>>();
    copies->insert(profileName, profilePassword);
    AirLockFlow::levelTwoOn(window.get(), placeWithProfile(copies), done);
    AirDialog* asked = waitForDialogWith(window.get(), QStringLiteral("lockLevelTwoPasswordField"));
    QVERIFY(asked);
    type(asked, QStringLiteral("lockCurrentField"), firstPin);
    type(asked, QStringLiteral("lockLevelTwoPasswordField"), QStringLiteral("not it 2"));
    asked->accept();
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockFailedTitle)),
             AirStrings::text(Text::LockWrongPassword));
    QVERIFY(finished());
    QVERIFY(!changed);
    QVERIFY(!LockLevel::isOn(path, profileName));
    QCOMPARE(copies->value(profileName), profilePassword);
    topDialog(window.get())->accept();

    ends = 0;
    AirLockFlow::levelTwoOn(window.get(), placeWithProfile(copies), done);
    asked = waitForDialogWith(window.get(), QStringLiteral("lockLevelTwoPasswordField"));
    QVERIFY(asked);
    type(asked, QStringLiteral("lockCurrentField"), secondPin);
    type(asked, QStringLiteral("lockLevelTwoPasswordField"), profilePassword);
    asked->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    QVERIFY(!LockLevel::isOn(path, profileName));
    QCOMPARE(copies->value(profileName), profilePassword);
}

void TestAirLockFlow::levelOneWritesTheCopyBackThenTheFileGoes()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const Copies copies = std::make_shared<QMap<QString, QString>>();
    QVERIFY(turnLevelTwoOn(copies));
    ends = 0;
    AirLockFlow::levelTwoOff(window.get(), placeWithProfile(copies), done);
    AirDialog* const asked = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(asked);
    QVERIFY(!asked->findChild<QWidget*>(QStringLiteral("lockLevelTwoPasswordField")));
    type(asked, QStringLiteral("lockCurrentField"), firstPin);
    asked->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(!LockLevel::isOn(path, profileName));
    // It logs in by itself: the copy is back, as at level 1.
    QCOMPARE(copies->value(profileName), profilePassword);
    QVERIFY(LockSession::exists(path));
}

void TestAirLockFlow::turningTheLockOffAtLevelTwoAsksForLevelOneFirst()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const Copies copies = std::make_shared<QMap<QString, QString>>();
    QVERIFY(turnLevelTwoOn(copies));
    ends = 0;
    AirLockFlow::turnOff(window.get(), placeWithProfile(copies), done);
    AirDialog* const asked = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(asked);
    QCOMPARE(asked->accessibleName(), AirStrings::text(Text::LockLevelTwoFirstQuestion));
    type(asked, QStringLiteral("lockCurrentField"), firstPin);
    asked->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    // Level 1 first; the lock stays until it is turned off again.
    QVERIFY(!LockLevel::isOn(path, profileName));
    QVERIFY(LockSession::exists(path));
    ends = 0;
    AirLockFlow::turnOff(window.get(), placeWithProfile(copies), done);
    AirDialog* const again = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(again);
    QCOMPARE(again->accessibleName(), AirStrings::text(Text::LockTurnOffTitle));
    type(again, QStringLiteral("lockCurrentField"), firstPin);
    again->accept();
    QVERIFY(finished());
    QVERIFY(!LockSession::exists(path));
}

void TestAirLockFlow::aNewPinAfterARecoveryKeyKeepsTheSkAndEveryFile()
{
    const LockSetup::Result made = LockSetup::make(path, firstPin, Format::Six);
    QVERIFY(made.written);
    const Copies copies = std::make_shared<QMap<QString, QString>>();
    QVERIFY(turnLevelTwoOn(copies));
    QVERIFY(LockLevel::write(path, QStringLiteral("Bilal"), skOf(path, firstPin), QStringLiteral("other 3")));
    AirLockFlow::Kept kept;
    kept.slot = std::make_shared<Opened>();
    QVERIFY(unlockWithRecovery(vaultIn(path), made.recoveryKey, *kept.slot));
    ends = 0;
    AirLockFlow::setAfterForgot(window.get(), placeWithProfile(copies), kept, done);
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), secondPin);
    type(next, QStringLiteral("lockAgainField"), secondPin);
    next->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QVERIFY(opens(path, secondPin));
    QVERIFY(!recoveryOpens(path, made.recoveryKey));
    // The SK the key opened is the new lock's: every .lockkey still opens.
    QString sealed;
    QVERIFY(LockLevel::read(path, profileName, skOf(path, secondPin), sealed));
    QCOMPARE(sealed, profilePassword);
    QVERIFY(LockLevel::read(path, QStringLiteral("Bilal"), skOf(path, secondPin), sealed));
    QCOMPARE(sealed, QStringLiteral("other 3"));
}

void TestAirLockFlow::aNewPinAfterTheProfilePasswordSealsThisProfileAgain()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const Copies copies = std::make_shared<QMap<QString, QString>>();
    QVERIFY(turnLevelTwoOn(copies));
    QVERIFY(LockLevel::write(path, QStringLiteral("Bilal"), skOf(path, firstPin), QStringLiteral("other 3")));
    AirLockFlow::Kept kept;
    kept.password = std::make_shared<QString>(profilePassword);
    ends = 0;
    AirLockFlow::setAfterForgot(window.get(), placeWithProfile(copies), kept, done);
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), secondPin);
    type(next, QStringLiteral("lockAgainField"), secondPin);
    next->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    // A new SK: this profile's password sealed again under it; the other profile's file, which nothing opens now,
    // gone (that profile opens with its password).
    QString sealed;
    QVERIFY(LockLevel::read(path, profileName, skOf(path, secondPin), sealed));
    QCOMPARE(sealed, profilePassword);
    QVERIFY(!LockLevel::isOn(path, QStringLiteral("Bilal")));
    QVERIFY(kept.password->isEmpty());
}

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 13.3, F11): Create a second space says what it erases with the PIN in force,
 * then takes a new PIN twice, makes the space and shows its recovery key once.
 */
void TestAirLockFlow::aSecondSpaceIsMadeAfterThePinInForceAndShowsItsKeyOnce()
{
    Spaces::setEnabledForTest(true);
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    AirLockFlow::createSpace(window.get(), place(), false, QString(), {}, done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    QCOMPARE(current->accessibleName(), AirStrings::text(Text::LockSpaceCreateTitle));
    QVERIFY(current->accessibleDescription().contains(AirStrings::text(Text::LockSpaceErases)));
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), spacePin);
    type(next, QStringLiteral("lockAgainField"), spacePin);
    next->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    const QByteArray key = shownKey(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QCOMPARE(slotOf(path, spacePin), 1);
    QCOMPARE(slotOf(path, firstPin), 0);
    Opened recovered;
    QVERIFY(unlockWithRecovery(vaultIn(path), key, recovered));
    QCOMPARE(recovered.slot, 1);
    QCOMPARE(Spaces::ids(path), QStringList{Spaces::idText(recovered.contents.spaceId)});
    Spaces::setEnabledForTest(false);
}

void TestAirLockFlow::aSecondPinThatIsTheMainOneMakesNoSpace()
{
    Spaces::setEnabledForTest(true);
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const QByteArray before = vaultIn(path);
    AirLockFlow::createSpace(window.get(), place(), false, QString(), {}, done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), firstPin);
    type(next, QStringLiteral("lockAgainField"), firstPin);
    next->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    // The same words as a weak PIN (7.2).
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockSpaceCreateTitle)),
             AirStrings::text(Text::LockCannotUse));
    QCOMPARE(vaultIn(path), before);
    QVERIFY(!Spaces::present(path));
    Spaces::setEnabledForTest(false);
}

void TestAirLockFlow::theSecondSpaceIsOnlyOfferedWithTheSwitch()
{
    QVERIFY(!Spaces::enabled());
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    AirLockFlow::createSpace(window.get(), place(), false, QString(), {}, done);
    QVERIFY(finished(500));
    QVERIFY(!changed);
    QVERIFY(!topDialog(window.get()));
    QVERIFY(AirLockFlow::spaceEraseWords().isEmpty());
}

/**
 * KHANDAQ (task 18, D8): what changes the lock of one space asks for its own PIN; the other space's PIN is said as a
 * wrong one there, in the main space as in the second, and changes nothing.
 */
void TestAirLockFlow::thePinOfTheOtherSpaceIsSaidAsAWrongOne()
{
    Spaces::setEnabledForTest(true);
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QCOMPARE(LockSetup::makeSecond(path, spacePin).change, LockSetup::Change::Written);
    const QByteArray before = vaultIn(path);
    for (const int slot : {0, 1}) {
        ends = 0;
        AirLockFlow::Place where = place();
        where.slot = slot;
        AirLockFlow::changePin(window.get(), where, done);
        AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
        QVERIFY(current);
        type(current, QStringLiteral("lockCurrentField"), slot == 0 ? spacePin : firstPin);
        current->accept();
        QVERIFY(finished());
        QVERIFY(!changed);
        QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockFailedTitle)),
                 AirLockScreen::wrongWords(false, -1));
        topDialog(window.get())->accept();
        QCOMPARE(vaultIn(path), before);
    }
    // In the second space, its own PIN changes its own slot only; a new one that is the main one is refused.
    ends = 0;
    AirLockFlow::Place space = place();
    space.slot = 1;
    AirLockFlow::changePin(window.get(), space, done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    type(current, QStringLiteral("lockCurrentField"), spacePin);
    current->accept();
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), firstPin);
    type(next, QStringLiteral("lockAgainField"), firstPin);
    next->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::LockChangePin)), AirStrings::text(Text::LockCannotUse));
    QCOMPARE(vaultIn(path), before);
    Spaces::setEnabledForTest(false);
}

void TestAirLockFlow::deletingTheSpaceAsksItsPinOnceMore()
{
    Spaces::setEnabledForTest(true);
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QCOMPARE(LockSetup::makeSecond(path, spacePin).change, LockSetup::Change::Written);
    AirLockFlow::Place space = place();
    space.slot = 1;
    int confirmed = 0;
    // The main space's PIN does not delete it.
    AirLockFlow::deleteSpace(window.get(), space, [&confirmed] { ++confirmed; }, done);
    AirDialog* const asked = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(asked);
    QCOMPARE(asked->accessibleName(), AirStrings::text(Text::LockSpaceDelete));
    type(asked, QStringLiteral("lockCurrentField"), firstPin);
    asked->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    QCOMPARE(confirmed, 0);
    topDialog(window.get())->accept();
    // Its own does; the deletion itself is the switch's, once the space is closed.
    ends = 0;
    AirLockFlow::deleteSpace(window.get(), space, [&confirmed] { ++confirmed; }, done);
    AirDialog* const again = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(again);
    type(again, QStringLiteral("lockCurrentField"), spacePin);
    again->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QCOMPARE(confirmed, 1);
    QCOMPARE(slotOf(path, spacePin), 1);
    // Not from the main space.
    ends = 0;
    AirLockFlow::deleteSpace(window.get(), place(), [&confirmed] { ++confirmed; }, done);
    QVERIFY(finished(500));
    QVERIFY(!changed);
    QCOMPARE(confirmed, 1);
    Spaces::setEnabledForTest(false);
}

void TestAirLockFlow::aChangeThatErasesTheSecondSpaceSaysSo()
{
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    // Without the switch, the words of before.
    AirLockFlow::turnOff(window.get(), place(), done);
    AirDialog* const plain = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(plain);
    QCOMPARE(plain->accessibleDescription(), AirStrings::text(Text::LockTurnOffMessage));
    plain->cancel();
    QVERIFY(finished());
    // With it, every time, whether a second space is there or not.
    Spaces::setEnabledForTest(true);
    for (const bool format : {false, true}) {
        ends = 0;
        if (format) {
            AirLockFlow::changeFormat(window.get(), place(), Format::Four, done);
        } else {
            AirLockFlow::turnOff(window.get(), place(), done);
        }
        AirDialog* const asked = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
        QVERIFY(asked);
        QVERIFY(asked->accessibleDescription().endsWith(AirStrings::text(Text::LockSpaceErases)));
        asked->cancel();
        QVERIFY(finished());
    }
    Spaces::setEnabledForTest(false);
}

void TestAirLockFlow::aNewPinAfterTheSecondSpacesRecoveryKeyKeepsBoth()
{
    Spaces::setEnabledForTest(true);
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    const LockSetup::Second made = LockSetup::makeSecond(path, spacePin);
    QCOMPARE(made.change, LockSetup::Change::Written);
    AirLockFlow::Kept kept;
    kept.slot = std::make_shared<Opened>();
    QVERIFY(unlockWithRecovery(vaultIn(path), made.recoveryKey, *kept.slot));
    QCOMPARE(kept.slot->slot, 1);
    AirLockFlow::Place space = place();
    space.slot = 1;
    AirLockFlow::setAfterForgot(window.get(), space, kept, done);
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), secondPin);
    type(next, QStringLiteral("lockAgainField"), secondPin);
    next->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    const QByteArray key = shownKey(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QCOMPARE(slotOf(path, secondPin), 1);
    QCOMPARE(slotOf(path, spacePin), -1);
    QCOMPARE(slotOf(path, firstPin), 0);
    Opened recovered;
    QVERIFY(unlockWithRecovery(vaultIn(path), key, recovered));
    QCOMPARE(recovered.slot, 1);
    QCOMPARE(recovered.contents.spaceId, made.id);
    Spaces::setEnabledForTest(false);
}

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 3.1): Import, the profile file of the second space: one that holds the ID of
 * the profile open now is refused and nothing is made; another becomes the second space, its save under the space's
 * secret in its folder, the file outside left as it was.
 */
void TestAirLockFlow::anImportedProfileIsRefusedWhenItIsTheOpenOne()
{
    Spaces::setEnabledForTest(true);
    QVERIFY(LockSetup::make(path, firstPin, Format::Six).written);
    QString id;
    const QByteArray save = makeSave(&id);
    QVERIFY(!save.isEmpty());
    QTemporaryDir outside;
    const QString file = QDir(outside.path()).filePath(QStringLiteral("profile.tox"));
    QFile out(file);
    QVERIFY(out.open(QIODevice::WriteOnly));
    out.write(save);
    out.close();
    const auto pick = [file](QWidget*) { return file; };
    const QByteArray before = vaultIn(path);

    // Its own ID: refused, in its words, after the PIN in force; nothing written.
    AirLockFlow::createSpace(window.get(), place(), true, id.toLower(), pick, done);
    AirDialog* const current = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(current);
    QCOMPARE(current->accessibleName(), AirStrings::text(Text::LockSpaceImportTitle));
    type(current, QStringLiteral("lockCurrentField"), firstPin);
    current->accept();
    QVERIFY(finished());
    QVERIFY(!changed);
    QCOMPARE(waitForNotice(window.get(), AirStrings::text(Text::SettingsImportFailedTitle)),
             AirStrings::text(Text::LockSpaceImportOwn));
    topDialog(window.get())->accept();
    QCOMPARE(vaultIn(path), before);
    QVERIFY(!Spaces::present(path));

    // Another profile is open: the file becomes the second space.
    ends = 0;
    AirLockFlow::createSpace(window.get(), place(), true, QString(76, QLatin1Char('0')), pick, done);
    AirDialog* const again = waitForDialogWith(window.get(), QStringLiteral("lockCurrentField"));
    QVERIFY(again);
    type(again, QStringLiteral("lockCurrentField"), firstPin);
    again->accept();
    AirDialog* const next = waitForDialogWith(window.get(), QStringLiteral("lockNewField"));
    QVERIFY(next);
    type(next, QStringLiteral("lockNewField"), spacePin);
    type(next, QStringLiteral("lockAgainField"), spacePin);
    next->accept();
    AirDialog* const shown = waitForDialogWith(window.get(), QStringLiteral("lockRecoveryKeyText"));
    QVERIFY(shown);
    shown->accept();
    QVERIFY(finished());
    QVERIFY(changed);
    QCOMPARE(slotOf(path, spacePin), 1);
    const QStringList ids = Spaces::ids(path);
    QCOMPARE(ids.size(), 1);
    QByteArray spaceId;
    QVERIFY(Spaces::idOf(ids.first(), spaceId));
    QFile kept(Spaces::folderOf(path, spaceId) + QStringLiteral("space.tox"));
    QVERIFY(kept.open(QIODevice::ReadOnly));
    const QByteArray sealed = kept.readAll();
    // Encrypted under the space's secret, not the plain file it came from.
    QVERIFY(sealed.startsWith("toxEsave"));
    QVERIFY(sealed != save);
    QFile still(file);
    QVERIFY(still.open(QIODevice::ReadOnly));
    QCOMPARE(still.readAll(), save);
    Spaces::setEnabledForTest(false);
}

QTEST_MAIN(TestAirLockFlow)
#include "airlockflow_test.moc"
