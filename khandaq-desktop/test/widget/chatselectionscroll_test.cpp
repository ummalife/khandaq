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

// KHANDAQ (power, 01.12.2026): a selection dragged past the top or the bottom edge scrolls the
// transcript, and the timer that scrolls it runs only then: neither in a conversation nobody
// selects in, nor after the button went up outside the window, nor once the conversation was
// hidden.

#include "src/chatlog/chatwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QMouseEvent>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTimer>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <memory>
#include <tuple>

namespace {
ToxPk keyOf(uint8_t fill)
{
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), fill);
    return ToxPk(bytes);
}

/** Shows no dialog: a Settings needs someone to report to, and the test has nobody to ask. */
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
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};
} // namespace

class TestChatSelectionScroll : public QObject
{
    Q_OBJECT
public:
    explicit TestChatSelectionScroll(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void cleanup();

    void noTimerRunsWhileNothingIsSelected();
    void pastTheTopItScrollsUp();
    void pastTheBottomItScrollsDown();
    void backInsideItStops();
    void theButtonGoingUpOutsideEndsIt();
    void aReleaseNobodyHeardOfEndsIt();
    void hiddenInTheMiddleOfASelectionItStops();

private:
    /** A conversation longer than its view. */
    void open();
    void settle();
    void sendMouse(QEvent::Type type, const QPoint& at);
    /** Presses in the middle of the view and drags to where. */
    void dragTo(const QPoint& where);
    /** The timers of the view that run 30 times a second. */
    int scrollTimersRunning() const;
    QPoint middle() const;

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    ToxCorePtr core;
    FriendList friendList;
    GroupList groupList;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<QWidget> host;
    ChatWidget* view = nullptr;
    const ToxPk person = keyOf(0x22);
};

void TestChatSelectionScroll::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        return;
    }
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    Friend* const maryam = friendList.addFriend(0, person, *settings);
    QVERIFY(maryam);
    maryam->setName(QStringLiteral("Maryam"));
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
}

void TestChatSelectionScroll::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatSelectionScroll::cleanup()
{
    view = nullptr;
    host.reset();
    log.reset();
}

void TestChatSelectionScroll::open()
{
    if (!core) {
        QSKIP("No home of the test's own for a transcript");
    }
    log.reset(new SessionChatLog(*core, friendList, groupList));
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - 3600000LL;
    for (int i = 0; i < 60; ++i) {
        Message message;
        message.content = QStringLiteral("Words of entry %1.").arg(i);
        message.isAction = false;
        message.timestamp = QDateTime::fromMSecsSinceEpoch(start + i * 1000LL);
        log->onMessageReceived(person, message);
    }
    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), ChatWidget::Kind::Person);
    layout->addWidget(view);
    host->resize(560, 400);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    QScrollBar* const bar = view->verticalScrollBar();
    QVERIFY2(bar->maximum() - bar->minimum() > 200, "The transcript is no longer than its view");
    bar->setValue((bar->maximum() + bar->minimum()) / 2);
    settle();
}

void TestChatSelectionScroll::settle()
{
    QElapsedTimer waited;
    waited.start();
    QRectF lastScene;
    int lastValue = -1;
    int steadyFor = 0;
    while (steadyFor < 3 && waited.elapsed() < 10000) {
        QTest::qWait(50);
        const QRectF scene = view->sceneRect();
        const int value = view->verticalScrollBar()->value();
        steadyFor = scene == lastScene && value == lastValue ? steadyFor + 1 : 0;
        lastScene = scene;
        lastValue = value;
    }
    QVERIFY2(steadyFor >= 3, "The transcript kept laying its lines out");
}

void TestChatSelectionScroll::sendMouse(QEvent::Type type, const QPoint& at)
{
    const Qt::MouseButton button = type == QEvent::MouseMove ? Qt::NoButton : Qt::LeftButton;
    const Qt::MouseButtons buttons =
        type == QEvent::MouseButtonRelease ? Qt::MouseButtons() : Qt::MouseButtons(Qt::LeftButton);
    QMouseEvent event(type, at, view->viewport()->mapToGlobal(at), button, buttons, Qt::NoModifier);
    QCoreApplication::sendEvent(view->viewport(), &event);
}

void TestChatSelectionScroll::dragTo(const QPoint& where)
{
    sendMouse(QEvent::MouseButtonPress, middle());
    sendMouse(QEvent::MouseMove, where);
}

int TestChatSelectionScroll::scrollTimersRunning() const
{
    int running = 0;
    for (const QTimer* const timer :
         view->findChildren<QTimer*>(QString(), Qt::FindDirectChildrenOnly)) {
        running += timer->isActive() && timer->interval() == 1000 / 30 ? 1 : 0;
    }
    return running;
}

QPoint TestChatSelectionScroll::middle() const
{
    return QPoint(view->width() / 2, view->height() / 2);
}

void TestChatSelectionScroll::noTimerRunsWhileNothingIsSelected()
{
    open();
    if (QTest::currentTestFailed() || !view) {
        return;
    }
    QCOMPARE(scrollTimersRunning(), 0);
    // A selection inside the view needs none either.
    dragTo(middle() + QPoint(QApplication::startDragDistance() + 20, 0));
    QCOMPARE(scrollTimersRunning(), 0);
    sendMouse(QEvent::MouseButtonRelease, middle());
    QCOMPARE(scrollTimersRunning(), 0);
}

void TestChatSelectionScroll::pastTheTopItScrollsUp()
{
    open();
    if (QTest::currentTestFailed() || !view) {
        return;
    }
    const int before = view->verticalScrollBar()->value();
    dragTo(QPoint(view->width() / 2, -10));
    QCOMPARE(scrollTimersRunning(), 1);
    QTRY_VERIFY(view->verticalScrollBar()->value() <= before - 30);
    sendMouse(QEvent::MouseButtonRelease, QPoint(view->width() / 2, -10));
}

void TestChatSelectionScroll::pastTheBottomItScrollsDown()
{
    open();
    if (QTest::currentTestFailed() || !view) {
        return;
    }
    const int before = view->verticalScrollBar()->value();
    dragTo(QPoint(view->width() / 2, view->height() + 10));
    QCOMPARE(scrollTimersRunning(), 1);
    QTRY_VERIFY(view->verticalScrollBar()->value() >= before + 30);
    sendMouse(QEvent::MouseButtonRelease, QPoint(view->width() / 2, view->height() + 10));
}

void TestChatSelectionScroll::backInsideItStops()
{
    open();
    if (QTest::currentTestFailed() || !view) {
        return;
    }
    dragTo(QPoint(view->width() / 2, view->height() + 10));
    QCOMPARE(scrollTimersRunning(), 1);
    sendMouse(QEvent::MouseMove, middle());
    QCOMPARE(scrollTimersRunning(), 0);
    const int stopped = view->verticalScrollBar()->value();
    QTest::qWait(200);
    QCOMPARE(view->verticalScrollBar()->value(), stopped);
    // Out again, it goes on.
    sendMouse(QEvent::MouseMove, QPoint(view->width() / 2, -10));
    QCOMPARE(scrollTimersRunning(), 1);
    QTRY_VERIFY(view->verticalScrollBar()->value() < stopped);
    sendMouse(QEvent::MouseButtonRelease, middle());
}

void TestChatSelectionScroll::theButtonGoingUpOutsideEndsIt()
{
    open();
    if (QTest::currentTestFailed() || !view) {
        return;
    }
    const QPoint outside(view->width() / 2, view->height() + 200);
    dragTo(outside);
    QCOMPARE(scrollTimersRunning(), 1);
    sendMouse(QEvent::MouseButtonRelease, outside);
    QCOMPARE(scrollTimersRunning(), 0);
    const int stopped = view->verticalScrollBar()->value();
    QTest::qWait(200);
    QCOMPARE(view->verticalScrollBar()->value(), stopped);
    QVERIFY(view->hasTextToBeCopied());
}

void TestChatSelectionScroll::aReleaseNobodyHeardOfEndsIt()
{
    open();
    if (QTest::currentTestFailed() || !view) {
        return;
    }
    dragTo(QPoint(view->width() / 2, -10));
    QCOMPARE(scrollTimersRunning(), 1);
    // The pointer is back with no button held: another window took the release.
    const QPoint at = middle();
    QMouseEvent hover(QEvent::MouseMove, at, view->viewport()->mapToGlobal(at), Qt::NoButton,
                      Qt::NoButton, Qt::NoModifier);
    QCoreApplication::sendEvent(view->viewport(), &hover);
    QCOMPARE(scrollTimersRunning(), 0);
}

void TestChatSelectionScroll::hiddenInTheMiddleOfASelectionItStops()
{
    open();
    if (QTest::currentTestFailed() || !view) {
        return;
    }
    dragTo(QPoint(view->width() / 2, -10));
    QCOMPARE(scrollTimersRunning(), 1);
    host->hide();
    QCOMPARE(scrollTimersRunning(), 0);
    // Shown again, the next drag scrolls as the first did.
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    QCOMPARE(scrollTimersRunning(), 0);
    dragTo(QPoint(view->width() / 2, view->height() + 10));
    QCOMPARE(scrollTimersRunning(), 1);
    sendMouse(QEvent::MouseButtonRelease, middle());
    QCOMPARE(scrollTimersRunning(), 0);
}

int main(int argc, char* argv[])
{
    // The transcript needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The transcript needs a Settings, which reads and writes the settings of the home folder: the
    // test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestChatSelectionScroll test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatselectionscroll_test.moc"
