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
#include "src/persistence/lockstore.h"
#include "src/persistence/lockvault.h"
#include "src/widget/air/airlockscreen.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airwidgets.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QKeyEvent>
#include <QLineEdit>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <atomic>
#include <memory>

/**
 * KHANDAQ (task 18, D2): the lock screen over a window, on a vault made here with a light Argon2id (t = 1,
 * 1 MiB) so that an attempt takes milliseconds: the keys, the answers and their time, the waits, the keypad from
 * right to left, what a screen reader hears, and the two ways out of a forgotten PIN.
 */
namespace {
using namespace LockVault;

const QString mainPin = QStringLiteral("482915");
const QString profilePasswordText = QStringLiteral("the password 1");

/** A vault in folder: the main space behind pin (format 6, or a password), and its recovery key. */
QByteArray makeVault(const QString& folder, const QString& pin, Format format)
{
    Header header;
    header.passes = 1;
    header.memoryKib = 1024;
    header.salt = randomBytes(saltSize);
    header.format = format;
    const QByteArray head = headerBytes(header);

    QByteArray input;
    normalizeInput(pin, format, input);
    SecretKey x;
    argon2id(input, header.salt, header.passes, header.memoryKib, x);
    SecretKey y;
    bind(x, Binding::None, QByteArray(), y);

    SlotContents contents;
    contents.kind = 1;
    contents.level = 1;
    contents.spaceId = QByteArray(spaceIdSize, '\0');
    contents.sk = SecretKey::fromBytes(randomBytes(keySize));
    const QByteArray unlockSlot = sealSlot(head, SlotKind::Unlock, 0, unlockKey(y, 0), randomBytes(nonceSize), contents);

    const QByteArray recovery = randomBytes(recoveryKeySize);
    SlotContents again;
    again.kind = 1;
    again.level = 1;
    again.spaceId = QByteArray(spaceIdSize, '\0');
    again.sk = SecretKey::fromBytes(contents.sk.toByteArray());
    const QByteArray recoverySlot =
        sealSlot(head, SlotKind::Recovery, 0, recoverySlotKey(recovery, 0), randomBytes(nonceSize), again);

    QFile file(QDir(folder).filePath(LockSession::vaultFile));
    file.open(QIODevice::WriteOnly);
    file.write(buildVault(head, unlockSlot, randomBytes(slotSize), recoverySlot, randomBytes(slotSize)));
    return recovery;
}

/** Waits for the first of the signals of spy, at most ms. */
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
} // namespace

class TestAirLockScreen : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void theRightPinOpensTheMainSpaceNoSoonerThan600ms();
    void aWrongPinSaysTheSameWordsAndClears();
    void theFifthWrongPinStartsAWaitThatTakesNoKeys();
    void digitsOfEveryBlockBackspaceAndEscape();
    void theKeypadKeepsItsOrderFromRightToLeft();
    void aScreenReaderHearsHowManyDigitsAndNoSpace();
    void aRecoveryKeyOpensFromForgotPin();
    void theProfilePasswordOpensFromForgotPinAndAWrongOneCounts();
    void aPasswordIsTypedInItsFieldAndSentWithEnter();

private:
    LockSession* makeSession(Format format = Format::Six, const QString& pin = mainPin);

    std::unique_ptr<QTemporaryDir> folder;
    QByteArray recovery;
    std::unique_ptr<QWidget> window;
    std::unique_ptr<LockSession> session;
};

void TestAirLockScreen::init()
{
    folder.reset(new QTemporaryDir);
    QVERIFY(folder->isValid());
    window.reset(new QWidget);
    window->resize(800, 700);
    window->show();
}

void TestAirLockScreen::cleanup()
{
    session.reset();
    window.reset();
    folder.reset();
}

LockSession* TestAirLockScreen::makeSession(Format format, const QString& pin)
{
    recovery = makeVault(folder->path(), pin, format);
    session.reset(new LockSession(folder->path(), LockStore(folder->path(), LockStore::Place(), false)));
    return session.get();
}

void TestAirLockScreen::theRightPinOpensTheMainSpaceNoSoonerThan600ms()
{
    LockSession* const lockSession = makeSession();
    QVERIFY(lockSession->available());
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QCOMPARE(screen.geometry(), window->rect());
    QSignalSpy unlocked(&screen, &AirLockScreen::unlocked);
    QTest::keyClicks(&screen, mainPin.left(5));
    QElapsedTimer sinceLastKey;
    QTest::keyClicks(&screen, mainPin.right(1));
    sinceLastKey.start();
    QVERIFY(waitFor(unlocked));
    QVERIFY2(sinceLastKey.elapsed() >= LockSession::minimumAnswerMs - 20, qPrintable(QString::number(sinceLastKey.elapsed())));
    QCOMPARE(unlocked.first().at(0).toInt(), 0);
    QCOMPARE(unlocked.first().at(1).toBool(), false);
    QCOMPARE(screen.typedCount(), 0);
}

void TestAirLockScreen::aWrongPinSaysTheSameWordsAndClears()
{
    LockSession* const lockSession = makeSession();
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QSignalSpy wrong(lockSession, &LockSession::wrong);
    QElapsedTimer sinceLastKey;
    QTest::keyClicks(&screen, QStringLiteral("730264"));
    sinceLastKey.start();
    QVERIFY(waitFor(wrong));
    QVERIFY(sinceLastKey.elapsed() >= LockSession::minimumAnswerMs - 20);
    const QString first = screen.statusText();
    QVERIFY(!first.isEmpty());
    QCOMPARE(screen.typedCount(), 0);
    QVERIFY(screen.takesInput());

    QTest::keyClicks(&screen, QStringLiteral("590317"));
    QVERIFY(wrong.wait(5000));
    QCOMPARE(screen.statusText(), first);
    QCOMPARE(lockSession->store().load().tries.n, 2);

    // The right PIN after them opens and sets the count back to 0.
    QSignalSpy unlocked(&screen, &AirLockScreen::unlocked);
    QTest::keyClicks(&screen, mainPin);
    QVERIFY(waitFor(unlocked));
    QCOMPARE(lockSession->store().load().tries.n, 0);
}

void TestAirLockScreen::theFifthWrongPinStartsAWaitThatTakesNoKeys()
{
    LockSession* const lockSession = makeSession();
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QSignalSpy wrong(lockSession, &LockSession::wrong);
    for (int i = 0; i < 5; ++i) {
        QTest::keyClicks(&screen, QStringLiteral("73026%1").arg(i));
        QVERIFY(wrong.wait(5000));
    }
    QCOMPARE(wrong.last().at(1).toLongLong(), qint64(30));
    QVERIFY(!screen.takesInput());
    QVERIFY(screen.statusText().contains(QStringLiteral("0:30")) || screen.statusText().contains(QStringLiteral("0:29")));
    QTest::keyClicks(&screen, QStringLiteral("12"));
    QCOMPARE(screen.typedCount(), 0);
    // A screen shown again during the wait says it at once.
    AirLockScreen again(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    again.open();
    QVERIFY(!again.takesInput());

    // Even the right PIN, sent past the screen during the wait, is refused unread and counts for nothing.
    QSignalSpy refused(lockSession, &LockSession::refused);
    QSignalSpy opened(lockSession, &LockSession::opened);
    lockSession->attemptPin(mainPin);
    QVERIFY(waitFor(refused));
    QCOMPARE(opened.count(), 0);
    QCOMPARE(lockSession->store().load().tries.n, 5);
    // Nothing typed is read during a wait: the check of an attempt is not even run.
    const std::shared_ptr<std::atomic<bool>> read = std::make_shared<std::atomic<bool>>(false);
    refused.clear();
    lockSession->attemptPassword([read] {
        read->store(true);
        return true;
    });
    QVERIFY(waitFor(refused));
    QVERIFY(!read->load());
}

void TestAirLockScreen::digitsOfEveryBlockBackspaceAndEscape()
{
    LockSession* const lockSession = makeSession();
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    // QTest types ASCII only: the digits of the other blocks come as the key events a keyboard of them sends.
    for (const QChar ch : {QChar(0x0664), QChar(0x06f8), QChar(0xff12)}) {
        QKeyEvent press(QEvent::KeyPress, 0, Qt::NoModifier, QString(ch));
        QApplication::sendEvent(&screen, &press);
    }
    QCOMPARE(screen.typedCount(), 3);
    QTest::keyClicks(&screen, QStringLiteral("a "));
    QCOMPARE(screen.typedCount(), 3);
    QTest::keyClick(&screen, Qt::Key_Backspace);
    QCOMPARE(screen.typedCount(), 2);
    QTest::keyClick(&screen, Qt::Key_Escape);
    QCOMPARE(screen.typedCount(), 0);
    // The keypad as well.
    auto* const four = screen.findChild<QAbstractButton*>(QStringLiteral("lockKey4"));
    QVERIFY(four);
    four->click();
    QCOMPARE(screen.typedCount(), 1);
    screen.findChild<QAbstractButton*>(QStringLiteral("lockKeyErase"))->click();
    QCOMPARE(screen.typedCount(), 0);
}

void TestAirLockScreen::theKeypadKeepsItsOrderFromRightToLeft()
{
    LockSession* const lockSession = makeSession();
    window->setLayoutDirection(Qt::RightToLeft);
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QApplication::processEvents();
    auto* const one = screen.findChild<QAbstractButton*>(QStringLiteral("lockKey1"));
    auto* const three = screen.findChild<QAbstractButton*>(QStringLiteral("lockKey3"));
    QVERIFY(one && three);
    QVERIFY(one->mapTo(&screen, QPoint()).x() < three->mapTo(&screen, QPoint()).x());
}

void TestAirLockScreen::aScreenReaderHearsHowManyDigitsAndNoSpace()
{
    LockSession* const lockSession = makeSession();
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QTest::keyClicks(&screen, QStringLiteral("48"));
    QWidget* cells = nullptr;
    for (QWidget* const child : screen.findChildren<QWidget*>()) {
        if (child->accessibleDescription().contains(QStringLiteral("entered"))) {
            cells = child;
        }
    }
    QVERIFY(cells);
    QCOMPARE(cells->accessibleDescription(), QStringLiteral("2 of 6 entered"));
    for (QWidget* const child : screen.findChildren<QWidget*>()) {
        const QString spoken = child->accessibleName() + child->accessibleDescription();
        QVERIFY2(!spoken.contains(QStringLiteral("space"), Qt::CaseInsensitive), qPrintable(spoken));
    }
}

void TestAirLockScreen::aRecoveryKeyOpensFromForgotPin()
{
    LockSession* const lockSession = makeSession();
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QSignalSpy unlocked(&screen, &AirLockScreen::unlocked);
    screen.findChild<AirButton*>(QStringLiteral("lockForgot"))->click();
    AirDialog* const forgot = topDialog(window.get());
    QVERIFY(forgot);
    // Without a profile password only the recovery key is offered.
    QVERIFY(!forgot->findChild<AirButton*>(QStringLiteral("dialogChoice0")));
    forgot->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    AirDialog* const asked = topDialog(window.get());
    QVERIFY(asked);
    auto* const field = asked->findChild<QLineEdit*>(QStringLiteral("lockRecoveryField"));
    QVERIFY(field);
    // Text that is no recovery key counts nothing and says so.
    field->setText(QStringLiteral("not a key"));
    asked->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    QVERIFY(lockSession->waitLeft() == 0);
    QVERIFY(!lockSession->busy());
    AirDialog* const notice = topDialog(window.get());
    QVERIFY(notice);
    notice->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();

    screen.findChild<AirButton*>(QStringLiteral("lockForgot"))->click();
    topDialog(window.get())->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    AirDialog* const second = topDialog(window.get());
    second->findChild<QLineEdit*>(QStringLiteral("lockRecoveryField"))->setText(recoveryText(recovery).toLower());
    second->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    QVERIFY(waitFor(unlocked));
    QCOMPARE(unlocked.first().at(0).toInt(), 0);
    QCOMPARE(unlocked.first().at(1).toBool(), true);
}

void TestAirLockScreen::theProfilePasswordOpensFromForgotPinAndAWrongOneCounts()
{
    LockSession* const lockSession = makeSession();
    AirLockScreen screen(window.get(), *lockSession,
                         [](const QString& typed) { return typed == profilePasswordText; });
    screen.open();
    QSignalSpy unlocked(&screen, &AirLockScreen::unlocked);
    QSignalSpy wrong(lockSession, &LockSession::wrong);

    const auto usePassword = [this, &screen](const QString& typed) {
        screen.findChild<AirButton*>(QStringLiteral("lockForgot"))->click();
        AirDialog* const forgot = topDialog(window.get());
        QVERIFY(forgot);
        auto* const choice = forgot->findChild<AirButton*>(QStringLiteral("dialogChoice0"));
        QVERIFY(choice);
        choice->click();
        AirDialog* const asked = topDialog(window.get());
        QVERIFY(asked);
        auto* const field = asked->findChild<AirSecretField*>(QStringLiteral("lockProfilePasswordField"));
        QVERIFY(field);
        field->edit()->setText(typed);
        asked->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    };
    usePassword(QStringLiteral("not it 2"));
    QVERIFY(waitFor(wrong));
    QCOMPARE(unlocked.count(), 0);
    // A wrong password is a wrong try on the one counter.
    QCOMPARE(lockSession->store().load().tries.n, 1);
    usePassword(profilePasswordText);
    QVERIFY(waitFor(unlocked));
    QCOMPARE(unlocked.first().at(0).toInt(), 0);
}

void TestAirLockScreen::aPasswordIsTypedInItsFieldAndSentWithEnter()
{
    const QString password = QStringLiteral("correct horse 9");
    LockSession* const lockSession = makeSession(Format::Password, password);
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QVERIFY(!screen.findChild<QAbstractButton*>(QStringLiteral("lockKey1")));
    auto* const field = screen.findChild<AirSecretField*>();
    QVERIFY(field);
    QSignalSpy unlocked(&screen, &AirLockScreen::unlocked);
    field->edit()->setText(password);
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QVERIFY(waitFor(unlocked));
    QVERIFY(field->text().isEmpty());
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirLockScreen test;
    return QTest::qExec(&test, argc, argv);
}

#include "airlockscreen_test.moc"
