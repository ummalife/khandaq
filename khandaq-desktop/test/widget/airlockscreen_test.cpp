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

#include "src/model/air/airmedia.h"
#include "src/persistence/locksession.h"
#include "src/persistence/lockstore.h"
#include "src/persistence/lockvault.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airlockscreen.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "test/widget/lockvaultkit.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QKeyEvent>
#include <QLabel>
#include <QLineEdit>
#include <QPointer>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <algorithm>
#include <atomic>
#include <cmath>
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
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&, bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/** The contrast ratio of two colours, as WCAG 2 counts it: 1 for the same colour, 21 for black on white. */
double contrastOf(const QColor& one, const QColor& other)
{
    const auto luminance = [](const QColor& colour) {
        const auto channel = [](int value) {
            const double c = value / 255.0;
            return c <= 0.03928 ? c / 12.92 : std::pow((c + 0.055) / 1.055, 2.4);
        };
        return 0.2126 * channel(colour.red()) + 0.7152 * channel(colour.green()) + 0.0722 * channel(colour.blue());
    };
    const double a = luminance(one);
    const double b = luminance(other);
    return (std::max(a, b) + 0.05) / (std::min(a, b) + 0.05);
}

/**
 * The colour a label of the screen is drawn in on the picture of the screen: of its pixels, the one that stands out
 * most from the lock ground (taken at the corner of the screen), the core of a letter.
 */
QColor drawnInk(const QImage& shot, const QWidget* screen, const QWidget* label, const QColor& ground)
{
    const QRect area = QRect(label->mapTo(screen, QPoint(0, 0)), label->size()).intersected(shot.rect());
    QColor drawn = ground;
    double most = 1.0;
    for (int y = area.top(); y <= area.bottom(); ++y) {
        for (int x = area.left(); x <= area.right(); ++x) {
            const QColor pixel = shot.pixelColor(x, y);
            const double contrast = contrastOf(pixel, ground);
            if (contrast > most) {
                most = contrast;
                drawn = pixel;
            }
        }
    }
    return drawn;
}

bool nearly(const QColor& one, const QColor& other)
{
    return std::abs(one.red() - other.red()) <= 24 && std::abs(one.green() - other.green()) <= 24
           && std::abs(one.blue() - other.blue()) <= 24;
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
    void eraseEverythingNamesTheProfilesAndActsOnlyOnceHeld();
    void aCallRingsOverTheLockAndItsButtonsActOnTheChat();
    void theWordsKeepTheLocksColoursInEveryTheme();

private:
    LockSession* makeSession(Format format = Format::Six, const QString& pin = mainPin);

    std::unique_ptr<QTemporaryDir> folder;
    QByteArray recovery;
    std::unique_ptr<QWidget> window;
    std::unique_ptr<LockSession> session;
    // The settings and style AirStyle follows once a test made them, kept until the end: it keeps a hold of them.
    QuietMessages messages;
    std::unique_ptr<Settings> themeSettings;
    std::unique_ptr<Style> themeStyle;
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
    recovery = LockVaultKit::makeVault(folder->path(), pin, format);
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
    // Without a profile password: the recovery key, and Erase everything, which is always offered (11).
    auto* const onlyChoice = forgot->findChild<AirButton*>(QStringLiteral("dialogChoice0"));
    QVERIFY(onlyChoice);
    QCOMPARE(onlyChoice->text(), AirStrings::text(AirStrings::Text::LockEraseEverything));
    QVERIFY(!forgot->findChild<AirButton*>(QStringLiteral("dialogChoice1")));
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
    // Opened without the PIN: a new one is to be set (11).
    QVERIFY(unlocked.first().at(1).toBool());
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

/**
 * KHANDAQ (task 18, D10; docs/DESIGN-spaces.md 11): Erase everything from Forgot PIN names the profiles of the
 * computer and says it cannot be undone; a short press and a press without the hold erase nothing; the question
 * asked once more for such a press is the lock's own; held for 3 seconds, the erase is due.
 */
void TestAirLockScreen::eraseEverythingNamesTheProfilesAndActsOnlyOnceHeld()
{
    LockSession* const lockSession = makeSession();
    QFile profile(QDir(folder->path()).filePath(QStringLiteral("Amina.tox")));
    QVERIFY(profile.open(QIODevice::WriteOnly));
    profile.close();
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QSignalSpy erase(&screen, &AirLockScreen::eraseDue);
    screen.findChild<AirButton*>(QStringLiteral("lockForgot"))->click();
    AirDialog* const forgot = topDialog(window.get());
    QVERIFY(forgot);
    auto* const choice = forgot->findChild<AirButton*>(QStringLiteral("dialogChoice0"));
    QVERIFY(choice);
    choice->click();
    const QPointer<AirDialog> question(topDialog(window.get()));
    QVERIFY(question);
    QCOMPARE(question->objectName(), QStringLiteral("lockEraseQuestion"));
    QVERIFY(question->accessibleDescription().startsWith(
        AirStrings::text(AirStrings::Text::LockEraseOne).arg(QStringLiteral("Amina"))));
    QVERIFY(screen.holds(question.data()));
    auto* const verb = question->findChild<AirButton*>(QStringLiteral("dialogConfirm"));
    QVERIFY(verb);

    // A press let go after a second: nothing.
    QTest::mousePress(verb, Qt::LeftButton);
    QTest::qWait(1000);
    QTest::mouseRelease(verb, Qt::LeftButton);
    QCOMPARE(erase.count(), 0);
    // A press without the hold, as a screen reader's: asked once more, in a dialog the lock keeps; No erases nothing.
    verb->click();
    AirDialog* const again = topDialog(window.get());
    QVERIFY(again && again != question.data());
    QCOMPARE(again->objectName(), QStringLiteral("dialogAgain"));
    QVERIFY(screen.holds(again));
    auto* const no = again->findChild<AirButton*>(QStringLiteral("dialogCancel"));
    QVERIFY(no);
    no->click();
    QCOMPARE(erase.count(), 0);
    QVERIFY(question);

    // Held to the end: due, once, and the question is gone (with its button: nothing is let go on it).
    QTest::mousePress(verb, Qt::LeftButton);
    QTRY_COMPARE_WITH_TIMEOUT(erase.count(), 1, 8000);
    QTRY_VERIFY(!question || !question->isVisible());
    QTest::qWait(100);
    QCOMPARE(erase.count(), 1);
}

/**
 * KHANDAQ (task 18, D4b; docs/DESIGN-spaces.md 9.4): the call of a chat over the lock: its name at the level, what it
 * is at, its buttons pressing those of the chat's band (a voice answer), in the lock's colours; gone with the call.
 */
void TestAirLockScreen::aCallRingsOverTheLockAndItsButtonsActOnTheChat()
{
    LockSession* const lockSession = makeSession();
    AirLockScreen screen(window.get(), *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    std::unique_ptr<AirCallBand> chat(new AirCallBand);
    QSignalSpy answered(chat.get(), &AirCallBand::answerRequested);
    QSignalSpy declined(chat.get(), &AirCallBand::declineRequested);
    QSignalSpy ended(chat.get(), &AirCallBand::endRequested);
    QSignalSpy microphone(chat.get(), &AirCallBand::microphoneToggled);
    screen.showCall(chat.get(), true);
    QWidget* const strip = screen.findChild<QWidget*>(QStringLiteral("lockCall"));
    QVERIFY(strip);
    QVERIFY(!strip->isVisible());

    chat->setPhase(AirCallBand::Phase::Incoming, QStringLiteral("Amina"), true);
    QVERIFY(strip->isVisible());
    auto* const caller = strip->findChild<QLabel*>(QStringLiteral("lockCallCaller"));
    auto* const state = strip->findChild<QLabel*>(QStringLiteral("lockCallState"));
    QVERIFY(caller && state);
    QVERIFY(caller->isVisible());
    QVERIFY(caller->text().contains(QStringLiteral("Amina")));
    QCOMPARE(state->text(), AirStrings::text(AirStrings::Text::CallIncoming));
    // In the lock's colours, whatever the profile's theme.
    QCOMPARE(state->palette().color(QPalette::WindowText),
             QColor::fromRgba(AirTokens::darkColors[static_cast<int>(AirTokens::Color::Ink)]));
    auto* const answer = strip->findChild<QAbstractButton*>(QStringLiteral("lockCallAnswer"));
    auto* const end = strip->findChild<QAbstractButton*>(QStringLiteral("lockCallEnd"));
    QVERIFY(answer && end);
    QVERIFY(answer->isVisible());
    QVERIFY(!end->isVisible());
    QTest::mouseClick(answer, Qt::LeftButton);
    QCOMPARE(answered.count(), 1);
    QCOMPARE(answered.first().at(0).toBool(), false);
    QCOMPARE(declined.count(), 0);

    chat->setPhase(AirCallBand::Phase::Active, QStringLiteral("Amina"));
    chat->setSeconds(65);
    Air::CallEntry entry;
    entry.seconds = 65;
    QCOMPARE(state->text(), AirStrings::callEntryText(entry));
    auto* const mute = strip->findChild<QAbstractButton*>(QStringLiteral("lockCallMicrophone"));
    QVERIFY(mute && mute->isVisible());
    QTest::mouseClick(mute, Qt::LeftButton);
    QCOMPARE(microphone.count(), 1);
    QVERIFY(end->isVisible());
    QTest::mouseClick(end, Qt::LeftButton);
    QCOMPARE(ended.count(), 1);
    chat->setPhase(AirCallBand::Phase::None);
    QVERIFY(!strip->isVisible());

    // At a level without names, nobody is named, to a screen reader either.
    screen.showCall(chat.get(), false);
    chat->setPhase(AirCallBand::Phase::Incoming, QStringLiteral("Amina"));
    QVERIFY(strip->isVisible());
    QVERIFY(!caller->isVisible());
    QVERIFY(!strip->accessibleName().contains(QStringLiteral("Amina")));
    // The chat goes: its call goes from the lock.
    chat.reset();
    QVERIFY(!strip->isVisible());
}

/**
 * The words of the lock in its own colours, in every theme of the app on each side and in the person's own colours,
 * under the window's style sheet as the main window keeps it (Widget::reloadTheme: at each theme every sheet under the
 * window is cleared, the window's is read again, and the Air widgets put theirs back): that sheet gives every label the
 * theme's ink, which on a light side is the lock ground's own colour, and the wordmark, the prompt and Wrong PIN were
 * not seen there; Forgot PIN took a dark side's words on ink, dark on the dark ground. The themes are those of
 * tokens.json (AirTokens::themeIds), so a new one is held to it too.
 */
void TestAirLockScreen::theWordsKeepTheLocksColoursInEveryTheme()
{
    const QString home = QDir::cleanPath(QDir::homePath());
    if (!QDir::cleanPath(Paths().getSettingsDirPath()).startsWith(home + QLatin1Char('/'))
        || !QStandardPaths::isTestModeEnabled()) {
        QSKIP("The settings would not stay in the test's home");
    }
    themeSettings.reset(new Settings(messages));
    themeStyle.reset(new Style);
    Settings& settings = *themeSettings;
    Style& style = *themeStyle;
    QWidget* const over = window.get();
    int reloads = 0;
    const auto reload = [over, &style, &settings, &reloads] {
        ++reloads;
        over->setStyleSheet(QString());
        for (QWidget* const widget : over->findChildren<QWidget*>()) {
            widget->setStyleSheet(QString());
        }
        over->setStyleSheet(style.getStylesheet(QStringLiteral("window/general.css"), settings));
        AirStyle::instance().refresh();
    };
    connect(&style, &Style::themeReload, over, reload);
    AirStyle::instance().follow(settings, style, nullptr);

    LockSession* const lockSession = makeSession();
    AirLockScreen screen(over, *lockSession, AirLockScreen::PasswordCheck());
    screen.open();
    QSignalSpy wrong(lockSession, &LockSession::wrong);
    QTest::keyClicks(&screen, QStringLiteral("730264"));
    QVERIFY(waitFor(wrong));
    QVERIFY(!screen.statusText().isEmpty());
    reload();
    QVERIFY(over->styleSheet().contains(QStringLiteral("QLabel")));

    const QColor ink = QColor::fromRgba(AirTokens::darkColors[static_cast<int>(AirTokens::Color::Ink)]);
    const QColor danger = QColor::fromRgba(AirTokens::darkColors[static_cast<int>(AirTokens::Color::Danger)]);
    // Forgot PIN: the words on ink of a toast, the lock ground being ink on both sides.
    const QColor link = QColor::fromRgba(AirTokens::lightColors[static_cast<int>(AirTokens::Color::OnInk)]);
    const std::pair<const char*, QColor> words[] = {
        {"lockWordmark", ink}, {"lockPrompt", ink}, {"lockStatus", danger}, {"lockForgot", link}};
    QStringList unseen;
    int looks = 0;
    const auto look = [&](const QString& name) {
        QCoreApplication::processEvents();
        ++looks;
        const QImage shot = screen.grab().toImage();
        const QColor ground = shot.pixelColor(0, 0);
        for (const auto& word : words) {
            const auto* const label = screen.findChild<QWidget*>(QLatin1String(word.first));
            const auto* const text = qobject_cast<const QLabel*>(label);
            const auto* const button = qobject_cast<const QAbstractButton*>(label);
            const QString said = text ? text->text() : button ? button->text() : QString();
            if (!label || !label->isVisible() || said.isEmpty()) {
                unseen << QStringLiteral("%1: no %2").arg(name, QLatin1String(word.first));
                continue;
            }
            const QColor drawn = drawnInk(shot, &screen, label, ground);
            const double contrast = contrastOf(drawn, ground);
            if (contrast < 4.5 || !nearly(drawn, word.second)) {
                unseen << QStringLiteral("%1: %2 drawn %3 on %4 (contrast %5), its colour %6")
                              .arg(name, QLatin1String(word.first), drawn.name(), ground.name())
                              .arg(contrast, 0, 'f', 2)
                              .arg(word.second.name());
            }
        }
    };
    const std::pair<const char*, std::pair<Settings::ThemeMode, bool>> sides[] = {
        {"light", {Settings::ThemeMode::Light, false}},
        {"dark", {Settings::ThemeMode::Dark, false}},
        {"black", {Settings::ThemeMode::Dark, true}}};
    for (const auto& side : sides) {
        settings.setThemeMode(side.second.first);
        settings.setBlackBackground(side.second.second);
        for (int index = 0; index < AirTokens::themeCount; ++index) {
            const QString theme = QLatin1String(AirTokens::themeIds[index]);
            settings.setAppearanceTheme(theme);
            look(QStringLiteral("%1 %2").arg(theme, QLatin1String(side.first)));
        }
        // The person's colours (design/DESIGN.md, "Your colours"): a ground as dark as the lock's on the light side.
        AppearanceDocument::Colours colours;
        colours.base = QStringLiteral("sand");
        colours.light.insert(QStringLiteral("ground"), QStringLiteral("#0f1218"));
        colours.light.insert(QStringLiteral("accent"), QStringLiteral("#7a3cc2"));
        colours.dark.insert(QStringLiteral("ground"), QStringLiteral("#20242c"));
        colours.dark.insert(QStringLiteral("bubble-own"), QStringLiteral("#2c5b4f"));
        settings.applyAppearanceColours(colours);
        QVERIFY(AirStyle::instance().paletteCustom());
        look(QStringLiteral("custom %1").arg(QLatin1String(side.first)));
    }
    QCOMPARE(looks, 3 * (AirTokens::themeCount + 1));
    QVERIFY2(reloads > AirTokens::themeCount, qPrintable(QString::number(reloads)));
    QVERIFY2(unseen.isEmpty(), qPrintable(QStringLiteral("%1 of %2 words unseen; ").arg(unseen.size()).arg(4 * looks)
                                          + unseen.join(QStringLiteral("; "))));

    // The palette as the other tests found it: Air, as the system has it.
    settings.setAppearanceTheme(QStringLiteral("air"));
    settings.setBlackBackground(false);
    settings.setThemeMode(Settings::ThemeMode::System);
    QCoreApplication::processEvents();
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The settings of the theme test go to a home of the test's own (CFFIXED_USER_HOME for the folders macOS gives).
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestAirLockScreen test;
    return QTest::qExec(&test, argc, argv);
}

#include "airlockscreen_test.moc"
