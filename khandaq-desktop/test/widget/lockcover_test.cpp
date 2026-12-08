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
#include "src/persistence/spaces.h"
#include "src/widget/air/airlockscreen.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/lockcover.h"
#include "test/widget/lockvaultkit.h"

#include <QAbstractButton>
#include <QAccessible>
#include <QAction>
#include <QApplication>
#include <QDialog>
#include <QLabel>
#include <QLineEdit>
#include <QMenu>
#include <QPointer>
#include <QPushButton>
#include <QShortcut>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QTimer>
#include <QVBoxLayout>
#include <QWindow>
#include <QtTest/QtTest>

#include <functional>
#include <memory>

/**
 * KHANDAQ (task 18, D2): the lock over the app. A window with a chat in it, other windows, menus, questions and
 * actions of the menus are locked and opened again: what is seen and read while locked, what takes input, what a
 * window that shows meanwhile does, and what comes back.
 */
namespace {
const QString mainPin = QStringLiteral("482915");
const QString spacePin = QStringLiteral("915372");

bool waitFor(QSignalSpy& spy, int ms = 5000)
{
    return spy.count() > 0 || spy.wait(ms);
}

/** Whether a window is on the screen, not only counted as shown. */
bool onScreen(const QWidget& top)
{
    return top.isVisible() && top.windowHandle() && top.windowHandle()->isVisible();
}

/** The widget a click at the middle of the window lands on. */
QWidget* atMiddle(QWidget* window)
{
    return window->childAt(window->rect().center());
}
} // namespace

class TestLockCover : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void withoutAVaultNothingLocks();
    void theLockCoversTheWindowAndAScreenReaderReadsOnlyIt();
    void keysMouseAndShortcutsReachOnlyTheLock();
    void aMenuOfTheTrayStillWorks();
    void otherWindowsHideAndComeBackAsTheyWere();
    void aWindowShownWhileLockedStaysOffTheScreen();
    void aMenuClosesAndAModalQuestionIsCancelled();
    void aQuestionAskedWhileLockedIsCancelled();
    void anOverlayShownWhileLockedStaysUnderTheLock();
    void guardedActionsWaitForTheLockToOpen();
    void openingGivesBackTheContentAndTheFocus();
    void goingWhileLockedTakesTheScreenAndLetsWindowsBack();
    void theEraseQuestionAskedOnceMoreTakesInputUnderTheCover();
    void whatWaitsForTheLockGoesOnceItOpens();
    void aCallOfTheChatIsAnsweredOverTheCover();
    void theSecondSpacesPinKeepsTheMainSpaceCovered();
    void withoutTheSwitchTheSecondPinIsAWrongOne();

private:
    std::unique_ptr<LockSession> makeSession(bool withVault = true);
    void open(LockCover& cover);

    std::unique_ptr<QTemporaryDir> folder;
    std::unique_ptr<QWidget> window;
    QLineEdit* edit = nullptr;
    QPushButton* button = nullptr;
    QLabel* chat = nullptr;
};

void TestLockCover::init()
{
    folder.reset(new QTemporaryDir);
    QVERIFY(folder->isValid());
    window.reset(new QWidget);
    window->resize(800, 700);
    auto* const content = new QWidget(window.get());
    content->setObjectName(QStringLiteral("content"));
    auto* const column = new QVBoxLayout(content);
    chat = new QLabel(QStringLiteral("Amina: see you at six"), content);
    edit = new QLineEdit(content);
    button = new QPushButton(QStringLiteral("Send"), content);
    column->addWidget(chat);
    column->addWidget(edit);
    column->addWidget(button);
    content->setGeometry(window->rect());
    window->show();
    QApplication::setActiveWindow(window.get());
    QVERIFY(QTest::qWaitForWindowActive(window.get()));
    edit->setFocus(Qt::OtherFocusReason);
}

void TestLockCover::cleanup()
{
    window.reset();
    folder.reset();
}

std::unique_ptr<LockSession> TestLockCover::makeSession(bool withVault)
{
    if (withVault) {
        LockVaultKit::makeVault(folder->path(), mainPin, LockVault::Format::Six);
    }
    return std::unique_ptr<LockSession>(
        new LockSession(folder->path(), LockStore(folder->path(), LockStore::Place(), false)));
}

void TestLockCover::open(LockCover& cover)
{
    QVERIFY(cover.screen());
    QSignalSpy unlocked(&cover, &LockCover::unlocked);
    QTest::keyClicks(cover.screen(), mainPin);
    QVERIFY(waitFor(unlocked));
    QCOMPARE(unlocked.first().at(0).toInt(), 0);
    QCOMPARE(unlocked.first().at(1).toBool(), false);
}

void TestLockCover::withoutAVaultNothingLocks()
{
    LockCover cover(*window);
    QVERIFY(!cover.lock(makeSession(false), AirLockScreen::PasswordCheck()));
    QVERIFY(!cover.lock(nullptr, AirLockScreen::PasswordCheck()));
    QVERIFY(!cover.locked());
    QVERIFY(!cover.screen());
    QVERIFY(chat->isVisible());
    QTest::keyClicks(edit, QStringLiteral("ok"));
    QCOMPARE(edit->text(), QStringLiteral("ok"));
}

void TestLockCover::theLockCoversTheWindowAndAScreenReaderReadsOnlyIt()
{
    AirDialog* const question = AirDialog::confirm(window.get(), QStringLiteral("Delete the chat with Amina?"),
                                                   QString(), QStringLiteral("Delete"), AirDialog::Verb::Danger, [] {});
    QVERIFY(question && question->isVisible());

    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    QVERIFY(cover.locked());
    AirLockScreen* const screen = cover.screen();
    QVERIFY(screen && screen->isVisible());
    QCOMPARE(screen->geometry(), window->rect());
    QVERIFY(screen->holds(atMiddle(window.get())));
    QVERIFY(!chat->isVisible());
    QVERIFY(!question->isVisible());

    QAccessibleInterface* const tree = QAccessible::queryAccessibleInterface(window.get());
    QVERIFY(tree);
    int readable = 0;
    for (int i = 0; i < tree->childCount(); ++i) {
        QAccessibleInterface* const child = tree->child(i);
        if (child && !child->state().invisible) {
            ++readable;
            QVERIFY2(screen->holds(child->object()), qPrintable(child->object()->objectName()));
        }
    }
    QCOMPARE(readable, 1);

    // Locking again changes nothing.
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    QCOMPARE(cover.screen(), screen);
    open(cover);
}

void TestLockCover::keysMouseAndShortcutsReachOnlyTheLock()
{
    int fired = 0;
    auto* const shortcut = new QShortcut(QKeySequence(Qt::Key_F7), window.get());
    connect(shortcut, &QShortcut::activated, this, [&fired] { ++fired; });
    QTest::keyClick(edit, Qt::Key_F7);
    QCOMPARE(fired, 1);
    QSignalSpy clicked(button, &QPushButton::clicked);

    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    // Sent straight to what is under the lock, as a stray focus or a grab would.
    QTest::keyClicks(edit, QStringLiteral("abc"));
    QCOMPARE(edit->text(), QString());
    QTest::mouseClick(button, Qt::LeftButton);
    QCOMPARE(clicked.count(), 0);
    QTest::keyClick(edit, Qt::Key_F7);
    QTest::keyClick(cover.screen(), Qt::Key_F7);
    QCOMPARE(fired, 1);

    open(cover);
    QTest::keyClick(edit, Qt::Key_F7);
    QCOMPARE(fired, 2);
    QTest::keyClicks(edit, QStringLiteral("abc"));
    QCOMPARE(edit->text(), QStringLiteral("abc"));
}

void TestLockCover::aMenuOfTheTrayStillWorks()
{
    // The tray's menu belongs to the main window, as Widget's does, and is a window of its own.
    QMenu tray(window.get());
    QAction* const show = tray.addAction(QStringLiteral("Show"));
    QSignalSpy triggered(show, &QAction::triggered);

    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    tray.popup(window->mapToGlobal(QPoint(40, 40)));
    QVERIFY(QTest::qWaitForWindowExposed(&tray));
    QVERIFY(onScreen(tray));
    QTest::mouseClick(&tray, Qt::LeftButton, Qt::NoModifier, tray.actionGeometry(show).center());
    QCOMPARE(triggered.count(), 1);
    QVERIFY(cover.locked());
    open(cover);
}

void TestLockCover::otherWindowsHideAndComeBackAsTheyWere()
{
    QWidget chatWindow;
    chatWindow.setWindowTitle(QStringLiteral("Amina"));
    chatWindow.show();
    QWidget closedMeanwhile;
    closedMeanwhile.show();
    QWidget neverShown;

    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    QVERIFY(!chatWindow.isVisible());
    QVERIFY(!closedMeanwhile.isVisible());
    QVERIFY(!neverShown.isVisible());
    QVERIFY(window->isVisible());
    closedMeanwhile.close();

    open(cover);
    QVERIFY(onScreen(chatWindow));
    QVERIFY(!chatWindow.testAttribute(Qt::WA_DontShowOnScreen));
    QVERIFY(!closedMeanwhile.isVisible());
    QVERIFY(!neverShown.isVisible());
    QVERIFY(onScreen(*window));
}

void TestLockCover::aWindowShownWhileLockedStaysOffTheScreen()
{
    QWidget chatWindow;
    chatWindow.show();

    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    // The app shows a window it had and makes a new one, as a notification or a call might.
    chatWindow.show();
    QWidget late;
    late.setWindowTitle(QStringLiteral("Amina"));
    late.show();
    QTest::qWait(50);
    QVERIFY(!onScreen(chatWindow));
    QVERIFY(!onScreen(late));
    QLineEdit field(&late);
    QTest::keyClicks(&field, QStringLiteral("abc"));
    QCOMPARE(field.text(), QString());

    open(cover);
    QVERIFY(onScreen(chatWindow));
    QVERIFY(onScreen(late));
    QVERIFY(!late.testAttribute(Qt::WA_DontShowOnScreen));
}

void TestLockCover::aMenuClosesAndAModalQuestionIsCancelled()
{
    QDialog question(window.get());
    question.setModal(true);
    QSignalSpy rejected(&question, &QDialog::rejected);
    question.show();

    QWidget tool(window.get(), Qt::Tool);
    tool.show();

    QMenu menu(window.get());
    menu.addAction(QStringLiteral("Delete the chat"));
    menu.popup(window->mapToGlobal(QPoint(40, 40)));
    QVERIFY(QTest::qWaitForWindowExposed(&menu));
    QCOMPARE(QApplication::activePopupWidget(), &menu);

    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    QVERIFY(!menu.isVisible());
    QVERIFY(!QApplication::activePopupWidget());
    QCOMPARE(rejected.count(), 1);
    QVERIFY(!question.isVisible());
    QVERIFY(!tool.isVisible());
    // The lock screen takes the keys: no question holds the window.
    QTest::keyClicks(cover.screen(), mainPin.left(2));
    QCOMPARE(cover.screen()->typedCount(), 2);
    QTest::keyClick(cover.screen(), Qt::Key_Escape);

    open(cover);
    // A cancelled question does not come back; a window does.
    QVERIFY(!question.isVisible());
    QVERIFY(onScreen(tool));
}

void TestLockCover::aQuestionAskedWhileLockedIsCancelled()
{
    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));

    QDialog question(window.get());
    QLineEdit field(&question);
    bool everOnScreen = false;
    // Were it left to wait, it would be answered OK after a while and the comparison below would fail.
    QTimer::singleShot(3000, &question, &QDialog::accept);
    QTimer::singleShot(0, &question, [&question, &everOnScreen] { everOnScreen = onScreen(question); });
    QCOMPARE(question.exec(), static_cast<int>(QDialog::Rejected));
    QVERIFY(!everOnScreen);
    QVERIFY(cover.locked());
    QTest::keyClicks(cover.screen(), mainPin.left(1));
    QCOMPARE(cover.screen()->typedCount(), 1);
    QTest::keyClick(cover.screen(), Qt::Key_Escape);
    open(cover);
    QVERIFY(!question.isVisible());
}

void TestLockCover::anOverlayShownWhileLockedStaysUnderTheLock()
{
    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    AirLockScreen* const screen = cover.screen();
    auto* const forgot = screen->findChild<QAbstractButton*>(QStringLiteral("lockForgot"));
    QVERIFY(forgot);
    forgot->click();
    QCOMPARE(screen->openDialogs().size(), 1);
    QWidget* const ownDialog = screen->openDialogs().first();
    QVERIFY(ownDialog->isVisible());

    // A notice of the app comes while locked: the lock and its dialog stay on top at once.
    AirDialog* const notice = AirDialog::notice(window.get(), QStringLiteral("Amina sent a file"),
                                                QStringLiteral("trip.pdf did not come in."));
    QVERIFY(notice);
    QVERIFY(screen->holds(atMiddle(window.get())));
    QTRY_VERIFY(!notice->isVisible());
    QVERIFY(ownDialog->isVisible());
    QVERIFY(screen->holds(atMiddle(window.get())));
    QVERIFY(window->focusWidget() && screen->holds(window->focusWidget()));
    QTest::keyClick(ownDialog, Qt::Key_Escape);
    QTRY_VERIFY(!ownDialog->isVisible());

    open(cover);
    // Shown by the app while locked, it is there once the lock opens.
    QVERIFY(notice->isVisible());
}

void TestLockCover::guardedActionsWaitForTheLockToOpen()
{
    QAction on(QStringLiteral("Online"), nullptr);
    QAction off(QStringLiteral("Log out"), nullptr);
    off.setEnabled(false);
    LockCover cover(*window);
    cover.guard(&on);
    cover.guard(&off);
    cover.guard(&on);

    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    QVERIFY(!on.isEnabled());
    QVERIFY(!off.isEnabled());
    // The app turns one on while locked: it stays off until the lock opens.
    off.setEnabled(true);
    QVERIFY(!off.isEnabled());
    QAction late(QStringLiteral("Preferences"), nullptr);
    cover.guard(&late);
    QVERIFY(!late.isEnabled());

    open(cover);
    QVERIFY(on.isEnabled());
    QVERIFY(off.isEnabled());
    QVERIFY(late.isEnabled());
}

void TestLockCover::openingGivesBackTheContentAndTheFocus()
{
    AirDialog* const question = AirDialog::confirm(window.get(), QStringLiteral("Delete the chat with Amina?"),
                                                   QString(), QStringLiteral("Delete"), AirDialog::Verb::Danger, [] {});
    QVERIFY(question);
    edit->setFocus(Qt::OtherFocusReason);
    QWidget* const focused = window->focusWidget();
    QVERIFY(focused);

    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    const QPointer<AirLockScreen> screen(cover.screen());
    open(cover);
    QVERIFY(!cover.locked());
    QVERIFY(!cover.screen());
    QVERIFY(chat->isVisible());
    QVERIFY(question->isVisible());
    QCOMPARE(window->focusWidget(), focused);
    QTRY_VERIFY(screen.isNull());

    // It locks again, with a new session.
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    QVERIFY(!chat->isVisible());
    open(cover);
    QVERIFY(chat->isVisible());
}

void TestLockCover::goingWhileLockedTakesTheScreenAndLetsWindowsBack()
{
    QWidget chatWindow;
    chatWindow.show();
    std::unique_ptr<LockCover> cover(new LockCover(*window));
    QVERIFY(cover->lock(makeSession(), AirLockScreen::PasswordCheck()));
    const QPointer<AirLockScreen> screen(cover->screen());
    QVERIFY(chatWindow.testAttribute(Qt::WA_DontShowOnScreen));

    // The app quits while locked: the screen goes with the cover, before the session it holds.
    cover.reset();
    QVERIFY(screen.isNull());
    QVERIFY(!chatWindow.testAttribute(Qt::WA_DontShowOnScreen));
    chatWindow.show();
    QVERIFY(onScreen(chatWindow));
}

/**
 * KHANDAQ (task 18, D10): Erase everything asks once more for a press without its hold, in a dialog of its own: under
 * the cover that one shows and takes the person's answer too, and nothing is erased by it.
 */
void TestLockCover::theEraseQuestionAskedOnceMoreTakesInputUnderTheCover()
{
    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    AirLockScreen* const screen = cover.screen();
    QSignalSpy erase(&cover, &LockCover::eraseDue);
    screen->findChild<QAbstractButton*>(QStringLiteral("lockForgot"))->click();
    QWidget* const forgot = screen->openDialogs().last();
    auto* const choice = forgot->findChild<QAbstractButton*>(QStringLiteral("dialogChoice0"));
    QVERIFY(choice);
    choice->click();
    const QPointer<QWidget> question(screen->openDialogs().last());
    QCOMPARE(question->objectName(), QStringLiteral("lockEraseQuestion"));
    question->findChild<QAbstractButton*>(QStringLiteral("dialogConfirm"))->click();
    QTest::qWait(50);
    const QPointer<QWidget> again(screen->openDialogs().last());
    QVERIFY(again);
    QCOMPARE(again->objectName(), QStringLiteral("dialogAgain"));
    QVERIFY(again->isVisible());
    QVERIFY(screen->holds(atMiddle(window.get())));
    auto* const no = again->findChild<QAbstractButton*>(QStringLiteral("dialogCancel"));
    QVERIFY(no);
    QTest::mouseClick(no, Qt::LeftButton);
    QTRY_VERIFY(!again || !again->isVisible());
    QCOMPARE(erase.count(), 0);
    QTest::keyClick(question.data(), Qt::Key_Escape);
    QTRY_VERIFY(!question || !question->isVisible());
    open(cover);
}

/**
 * KHANDAQ (task 18, D4; docs/DESIGN-spaces.md 9.2, 9.5): a notification clicked, a profile file handed over: open, at
 * once; locked, once the lock opens, after the window has what it held, in their order; only the newest of one name;
 * nothing of them when the cover goes while locked.
 */
void TestLockCover::whatWaitsForTheLockGoesOnceItOpens()
{
    QStringList ran;
    std::unique_ptr<LockCover> cover(new LockCover(*window));
    cover->whenOpen(QStringLiteral("notification"), [&ran] { ran.append(QStringLiteral("open at once")); });
    QCOMPARE(ran, QStringList{QStringLiteral("open at once")});
    ran.clear();

    QVERIFY(cover->lock(makeSession(), AirLockScreen::PasswordCheck()));
    connect(cover.get(), &LockCover::unlocked, this, [&ran, this] {
        ran.append(chat->isVisible() ? QStringLiteral("unlocked, shown") : QStringLiteral("unlocked, hidden"));
    });
    cover->whenOpen(QStringLiteral("notification"), [&ran] { ran.append(QStringLiteral("Amina's chat")); });
    cover->whenOpen(QStringLiteral("import"), [&ran] { ran.append(QStringLiteral("the profile file")); });
    cover->whenOpen(QStringLiteral("notification"), [&ran] { ran.append(QStringLiteral("work's chat")); });
    cover->whenOpen(QStringLiteral("nothing"), std::function<void()>());
    QVERIFY(ran.isEmpty());
    open(*cover);
    QCOMPARE(ran, (QStringList{QStringLiteral("unlocked, shown"), QStringLiteral("work's chat"),
                               QStringLiteral("the profile file")}));

    // Gone while locked: what waited goes with it.
    ran.clear();
    QVERIFY(cover->lock(makeSession(), AirLockScreen::PasswordCheck()));
    cover->whenOpen(QStringLiteral("notification"), [&ran] { ran.append(QStringLiteral("too late")); });
    cover.reset();
    QVERIFY(ran.isEmpty());
}

/**
 * KHANDAQ (task 18, D4b): a call that rings when the lock comes is carried by it, and its Answer, on the lock screen,
 * takes the click under the cover; the chat of the call stays hidden.
 */
void TestLockCover::aCallOfTheChatIsAnsweredOverTheCover()
{
    AirCallBand* const chatBand = new AirCallBand(window->findChild<QWidget*>(QStringLiteral("content")));
    QSignalSpy answered(chatBand, &AirCallBand::answerRequested);
    chatBand->setPhase(AirCallBand::Phase::Incoming, QStringLiteral("Amina"));
    LockCover cover(*window);
    cover.setCall(chatBand, true);
    QVERIFY(cover.lock(makeSession(), AirLockScreen::PasswordCheck()));
    QVERIFY(!chatBand->isVisible());
    auto* const answer = cover.screen()->findChild<QAbstractButton*>(QStringLiteral("lockCallAnswer"));
    QVERIFY(answer && answer->isVisible());
    QTest::mouseClick(answer, Qt::LeftButton);
    QCOMPARE(answered.count(), 1);
    QVERIFY(!chat->isVisible());
    QVERIFY(cover.locked());
    chatBand->setPhase(AirCallBand::Phase::None);
    open(cover);
}

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 3.3, 16 case 1): the second space's PIN at the lock: nothing of the main space
 * shows again, what waited for it (a notification's chat) is dropped, and the slot goes to the switch.
 */
void TestLockCover::theSecondSpacesPinKeepsTheMainSpaceCovered()
{
    Spaces::setEnabledForTest(true);
    LockVaultKit::makeVault(folder->path(), mainPin, LockVault::Format::Six);
    QCOMPARE(LockSetup::makeSecond(folder->path(), spacePin).change, LockSetup::Change::Written);
    QStringList ran;
    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(false), AirLockScreen::PasswordCheck()));
    cover.whenOpen(QStringLiteral("notification"), [&ran] { ran.append(QStringLiteral("the main space's chat")); });
    QSignalSpy unlocked(&cover, &LockCover::unlocked);
    QTest::keyClicks(cover.screen(), spacePin);
    QVERIFY(waitFor(unlocked));
    QCOMPARE(unlocked.first().at(0).toInt(), 1);
    QCOMPARE(unlocked.first().at(1).toBool(), false);
    QVERIFY(!chat->isVisible());
    QVERIFY(!edit->isVisible());
    QVERIFY(ran.isEmpty());
    const std::shared_ptr<LockVault::Opened> slot = cover.takeOpened();
    QVERIFY(slot);
    QCOMPARE(slot->slot, 1);
    QCOMPARE(int(slot->contents.kind), 2);
    QVERIFY(!cover.takeOpened());
    Spaces::setEnabledForTest(false);
}

/** KHANDAQ (task 18, D8): without the build switch the second slot opens nothing: its PIN is a wrong one. */
void TestLockCover::withoutTheSwitchTheSecondPinIsAWrongOne()
{
    QVERIFY(!Spaces::enabled());
    LockVaultKit::makeVault(folder->path(), mainPin, LockVault::Format::Six);
    QCOMPARE(LockSetup::makeSecond(folder->path(), spacePin).change, LockSetup::Change::Written);
    LockCover cover(*window);
    QVERIFY(cover.lock(makeSession(false), AirLockScreen::PasswordCheck()));
    QSignalSpy unlocked(&cover, &LockCover::unlocked);
    QTest::keyClicks(cover.screen(), spacePin);
    QVERIFY(!unlocked.wait(2000));
    QVERIFY(cover.locked());
    QVERIFY(!chat->isVisible());
    LockStore store(folder->path(), LockStore::Place(), false);
    QCOMPARE(store.load().tries.n, 1);
    open(cover);
    QVERIFY(chat->isVisible());
}

QTEST_MAIN(TestLockCover)
#include "lockcover_test.moc"
