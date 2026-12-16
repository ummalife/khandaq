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

// KHANDAQ (01.12.2026, #102): how a message comes (design/DESIGN.md, "Bubbles: the conversation on
// every client", Motion): theirs rises a little and fades in, ours comes out of the field and the
// log moves up with it; only what comes while the end of an open conversation is in view. The
// places and the scroll bar are right at once, what moves is drawn only. On a computer that asks
// for less motion everything fades and nothing moves.

#include "src/chatlog/airbubble.h"
#include "src/chatlog/airtileitem.h"
#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QGraphicsScene>
#include <QImage>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QVariantAnimation>
#include <QtTest/QtTest>

#include <algorithm>
#include <iterator>
#include <memory>
#include <tuple>
#include <vector>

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

Message textAt(const QString& content, const QDateTime& time)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = time;
    return message;
}

/** The line view draws for the message with these words; null for none drawn. */
ChatLine::Ptr lineSaying(const ChatWidget& view, const QString& words)
{
    for (const ChatLine::Ptr& line : view.spokenLines()) {
        // The words of an entry stand in its second part, under its author (createMessage).
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (body && body->getSpokenText().contains(words)) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

/** How much lower than its place the body of line is drawn now. */
qreal lowerOf(const ChatLine::Ptr& line)
{
    const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
    return body ? body->transform().dy() : -1.0;
}

/** How much of the body of line shows now. */
qreal shownOf(const ChatLine::Ptr& line)
{
    const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
    return body ? body->opacity() : -1.0;
}

/** Whether anything of view is drawn other than in its place and whole. */
bool moves(const ChatWidget& view)
{
    // ChatWidget has a scene of its own, which hides the one of the view.
    const QList<QGraphicsItem*> items = view.QGraphicsView::scene()->items();
    return std::any_of(items.cbegin(), items.cend(), [](const QGraphicsItem* item) {
        return item->opacity() < 1 || !item->transform().isIdentity();
    });
}

/** How much lower than its place line starts in view, whose foot the field is under. */
qreal riseIn(const ChatWidget& view, const ChatLine::Ptr& line, bool own)
{
    if (!line || AirStyle::instance().reducedMotion()) {
        return 0.0;
    }
    const qreal foot = view.mapToScene(QPoint(0, view.viewport()->height())).y();
    const QRectF place = line->sceneBoundingRect();
    return AirBubble::riseOf(own, place.height(), foot - place.bottom());
}

/** A length that is drawn by whole pixels. */
qreal drawn(qreal length)
{
    return qRound(length);
}
} // namespace

class TestChatArrival : public QObject
{
    Q_OBJECT
public:
    explicit TestChatArrival(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void cleanup();

    void theirsRisesAndFadesIn();
    void oursComesOutOfTheFieldAndTheLogMovesUpWithIt();
    void aFileOfOursComesTheSameWay();
    void severalAtOnceComeToTheirPlaces();
    void theTileOfARunIsInItsPlaceAtOnce();
    void theHistoryAndWhatNobodyWroteStand();
    void nothingMovesAwayFromTheEnd();
    void nothingMovesInAConversationNobodySees();
    void aSelectionKeepsTheLogStill();
    void aViewThatLeavesTheEndShowsItInItsPlace();
    void aConversationLeftOrClearedEndsTheMotion();
    void aTextOfAMemberThatWaitedSaysWhenItWasWrittenOnceDrawn();

private:
    /** A chat of count messages, theirs and ours by turns, a second apart, the last one a while. */
    void open(int count, ChatWidget::Kind kind = ChatWidget::Kind::Person);
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();
    void received(const QString& words);
    void sent(const QString& words);
    /** Whether the line of words goes on to its place without turning back, and gets there. */
    bool arrivesSteadily(const ChatLine::Ptr& line);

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
    size_t nextDispatch = 0;
};

void TestChatArrival::initTestCase()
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
    // The light theme, whatever the computer's is.
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    QVERIFY(!AirStyle::instance().isDark());
    Friend* const maryam = friendList.addFriend(0, person, *settings);
    QVERIFY(maryam);
    maryam->setName(QStringLiteral("Maryam"));
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
}

void TestChatArrival::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatArrival::cleanup()
{
    view = nullptr;
    host.reset();
    log.reset();
}

void TestChatArrival::open(int count, ChatWidget::Kind kind)
{
    view = nullptr;
    host.reset();
    log.reset(new SessionChatLog(*core, friendList, groupList));
    const QDateTime start = QDateTime::currentDateTime().addSecs(-count - 1);
    for (int i = 0; i < count; ++i) {
        const Message message =
            textAt(QStringLiteral("Words of entry %1.").arg(i), start.addSecs(i));
        if (i % 2 == 0) {
            log->onMessageReceived(person, message);
        } else {
            const DispatchedMessageId id(nextDispatch++);
            log->onMessageSent(id, message);
            log->onMessageComplete(id);
        }
    }
    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), kind);
    layout->addWidget(view);
    host->resize(560, 640);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    // The first frame and the history stand.
    QVERIFY(!moves(*view));
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatArrival::settle()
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

void TestChatArrival::received(const QString& words)
{
    log->onMessageReceived(person, textAt(words, QDateTime::currentDateTime()));
}

void TestChatArrival::sent(const QString& words)
{
    log->onMessageSent(DispatchedMessageId(nextDispatch++),
                       textAt(words, QDateTime::currentDateTime()));
}

bool TestChatArrival::arrivesSteadily(const ChatLine::Ptr& line)
{
    QElapsedTimer waited;
    waited.start();
    qreal lower = lowerOf(line);
    qreal shown = shownOf(line);
    while (moves(*view) && waited.elapsed() < 5000) {
        QTest::qWait(10);
        if (lowerOf(line) > lower || shownOf(line) < shown) {
            return false;
        }
        lower = lowerOf(line);
        shown = shownOf(line);
    }
    return !moves(*view) && qFuzzyIsNull(lower) && qFuzzyCompare(shown, 1.0);
}

/** 8 lower at first and not to be seen; its bubble with its words, and nothing else of the log. */
void TestChatArrival::theirsRisesAndFadesIn()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    const AirStyle& air = AirStyle::instance();
    const QString words = QStringLiteral("It comes.");
    const ChatLine::Ptr above = lineSaying(*view, QStringLiteral("Words of entry 39."));
    QVERIFY(above);
    received(words);
    const ChatLine::Ptr line = lineSaying(*view, words);
    QVERIFY(line);
    QCOMPARE(lowerOf(line), air.reducedMotion() ? 0.0 : 8.0);
    QCOMPARE(shownOf(line), 0.0);
    QCOMPARE(lowerOf(above), 0.0);
    QCOMPARE(shownOf(above), 1.0);
    const QList<QGraphicsItem*> items = view->QGraphicsView::scene()->items(line->bubbleRect());
    // Nothing at its place shows yet: the scene finds no item that is drawn not at all.
    QVERIFY(items.isEmpty());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());

    const auto motions =
        view->findChildren<QVariantAnimation*>(QString(), Qt::FindDirectChildrenOnly);
    QCOMPARE(motions.size(), 1);
    QCOMPARE(motions.first()->duration(), air.duration(AirTokens::Motion::state));
    QVERIFY(arrivesSteadily(line));
    QVERIFY(!view->QGraphicsView::scene()->items(line->bubbleRect()).isEmpty());
}

/**
 * It starts lower by its height and the gap to the field, at most 64, under the foot of the log;
 * the log stands where it was and moves up with it. The bar is at the end at once.
 */
void TestChatArrival::oursComesOutOfTheFieldAndTheLogMovesUpWithIt()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    const AirStyle& air = AirStyle::instance();
    QScrollBar* const bar = view->verticalScrollBar();
    QVERIFY(bar->maximum() > bar->minimum());
    const int before = bar->value();
    const QRect upper(0, 0, view->viewport()->width(), view->viewport()->height() / 2);
    const QImage upperBefore = view->viewport()->grab(upper).toImage();
    const ChatLine::Ptr above = lineSaying(*view, QStringLiteral("Words of entry 39."));
    QVERIFY(above);

    const QString words = QStringLiteral("Out of the field.");
    sent(words);
    const ChatLine::Ptr line = lineSaying(*view, words);
    QVERIFY(line);
    QCOMPARE(bar->value(), bar->maximum());
    const int scrolled = bar->value() - before;
    QVERIFY(scrolled > 0);
    const qreal rise = riseIn(*view, line, true);
    const qreal logRise = AirBubble::logRiseOf(true, scrolled, rise);
    QCOMPARE(lowerOf(line), drawn(rise));
    QCOMPARE(shownOf(line), 0.0);
    QCOMPARE(lowerOf(above), drawn(logRise));
    QCOMPARE(shownOf(above), 1.0);
    if (!air.reducedMotion()) {
        // One line of words is lower than 64 with its gap: it starts right under the foot.
        const QRectF place = line->sceneBoundingRect();
        const qreal foot = view->mapToScene(QPoint(0, view->viewport()->height())).y();
        QCOMPARE(place.top() + rise, foot);
        // And the log where it was, the lines over the view among it. A day that began right now
        // has its mark between the two.
        if (scrolled <= rise) {
            QCOMPARE(view->viewport()->grab(upper).toImage(), upperBefore);
        }
    }
    const auto motions =
        view->findChildren<QVariantAnimation*>(QString(), Qt::FindDirectChildrenOnly);
    QCOMPARE(motions.size(), 1);
    QCOMPARE(motions.first()->duration(), air.duration(AirTokens::Motion::layout));
    QVERIFY(arrivesSteadily(line));
    QCOMPARE(lowerOf(above), 0.0);
    QCOMPARE(bar->value(), bar->maximum());

    // A long one does not start lower than 64, and the log not lower than it.
    sent(QStringLiteral("Many words. ").repeated(60));
    const ChatLine::Ptr tall = lineSaying(*view, QStringLiteral("Many words. Many words."));
    QVERIFY(tall);
    QCOMPARE(lowerOf(tall), air.reducedMotion() ? 0.0 : 64.0);
    QCOMPARE(lowerOf(line), air.reducedMotion() ? 0.0 : 64.0);
    QVERIFY(arrivesSteadily(tall));
}

/** A widget in the log (ChatLineContentProxy) comes as words do. */
void TestChatArrival::aFileOfOursComesTheSameWay()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    const ToxFile plan(7, 0, QStringLiteral("plan.pdf"), QString(), 64000, ToxFile::SENDING);
    const ChatLogIdx idx = log->getNextIdx();
    log->onFileUpdated(core->getSelfPublicKey(), plan);
    QVERIFY(log->getNextIdx() > idx);
    const std::vector<ChatLine::Ptr> lines = view->spokenLines();
    QVERIFY(!lines.empty());
    const ChatLine::Ptr line = lines.back();
    QVERIFY(line);
    QCOMPARE(lowerOf(line), drawn(riseIn(*view, line, true)));
    QCOMPARE(shownOf(line), 0.0);
    QTRY_VERIFY(!moves(*view));
    QCOMPARE(lowerOf(line), 0.0);
    QCOMPARE(shownOf(line), 1.0);
}

/** Each moves from where it starts, with the log for ours under it, to its own place. */
void TestChatArrival::severalAtOnceComeToTheirPlaces()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    const bool still = AirStyle::instance().reducedMotion();
    sent(QStringLiteral("The first of ours."));
    const ChatLine::Ptr first = lineSaying(*view, QStringLiteral("The first of ours."));
    QVERIFY(first);
    const qreal firstRise = lowerOf(first);
    sent(QStringLiteral("The second of ours."));
    received(QStringLiteral("One of theirs."));
    const ChatLine::Ptr second = lineSaying(*view, QStringLiteral("The second of ours."));
    const ChatLine::Ptr theirs = lineSaying(*view, QStringLiteral("One of theirs."));
    QVERIFY(second);
    QVERIFY(theirs);
    if (!still) {
        // The log the second moves up with it holds the first, on a way of its own.
        QVERIFY(lowerOf(first) > firstRise);
        QVERIFY(lowerOf(second) > 0);
    }
    QCOMPARE(lowerOf(theirs), still ? 0.0 : 8.0);
    QCOMPARE(shownOf(theirs), 0.0);
    QTRY_VERIFY(!moves(*view));
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

/** The tile goes to the new last bubble of a run in the same frame; the first brings its own. */
void TestChatArrival::theTileOfARunIsInItsPlaceAtOnce()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40, ChatWidget::Kind::Group);
    if (QTest::currentTestFailed()) {
        return;
    }
    received(QStringLiteral("The first of a run."));
    const ChatLine::Ptr first = lineSaying(*view, QStringLiteral("The first of a run."));
    QVERIFY(first);
    const AirTileItem* const firstTile = first->tileItem();
    if (!firstTile) {
        QFAIL("The last bubble of a run has no tile");
    }
    QCOMPARE(firstTile->opacity(), 0.0);
    QCOMPARE(firstTile->transform().dy(), lowerOf(first));

    received(QStringLiteral("The second of it."));
    const ChatLine::Ptr second = lineSaying(*view, QStringLiteral("The second of it."));
    QVERIFY(second);
    QVERIFY(!first->tileItem());
    const AirTileItem* const tile = second->tileItem();
    if (!tile) {
        QFAIL("The tile did not go to the new last bubble");
    }
    QCOMPARE(tile->opacity(), 1.0);
    QVERIFY(tile->transform().isIdentity());
    QCOMPARE(shownOf(second), 0.0);
    QTRY_VERIFY(!moves(*view));
}

/** A row of the past a member relays, a line nobody wrote, and a page of older messages. */
void TestChatArrival::theHistoryAndWhatNobodyWroteStand()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(150);
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString old = QStringLiteral("Of an hour ago.");
    log->onMessageReceived(person, textAt(old, QDateTime::currentDateTime().addSecs(-3600)));
    QVERIFY(lineSaying(*view, old));
    QVERIFY(!moves(*view));

    SystemMessage call;
    call.messageType = SystemMessageType::incomingCall;
    call.timestamp = QDateTime::currentDateTime();
    call.args = {QStringLiteral("Maryam")};
    log->addSystemMessage(call);
    SystemMessage joined;
    joined.messageType = SystemMessageType::userJoinedGroup;
    joined.timestamp = QDateTime::currentDateTime();
    joined.args = {QStringLiteral("Bilal Rahman")};
    log->addSystemMessage(joined);
    QVERIFY(lineSaying(*view, QStringLiteral("Bilal Rahman")));
    // The call is a message and comes as one; the line nobody wrote is there at once.
    QCOMPARE(shownOf(lineSaying(*view, QStringLiteral("Bilal Rahman"))), 1.0);
    QTRY_VERIFY(!moves(*view));

    // The oldest entries are not drawn yet: a scroll to the top draws them.
    QVERIFY(!lineSaying(*view, QStringLiteral("Words of entry 1.")));
    QElapsedTimer waited;
    waited.start();
    while (!lineSaying(*view, QStringLiteral("Words of entry 1.")) && waited.elapsed() < 10000) {
        view->verticalScrollBar()->setValue(view->verticalScrollBar()->minimum());
        QTest::qWait(20);
        QVERIFY(!moves(*view));
    }
    QVERIFY(lineSaying(*view, QStringLiteral("Words of entry 1.")));
}

/** What comes while the person reads further up, and ours, which brings the end into view. */
void TestChatArrival::nothingMovesAwayFromTheEnd()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    QScrollBar* const bar = view->verticalScrollBar();
    bar->setValue(bar->minimum());
    settle();
    const int value = bar->value();
    QVERIFY(value < bar->maximum());
    received(QStringLiteral("Not seen yet."));
    QVERIFY(lineSaying(*view, QStringLiteral("Not seen yet.")));
    QVERIFY(!moves(*view));
    QCOMPARE(bar->value(), value);
    sent(QStringLiteral("Ours brings the end."));
    QVERIFY(lineSaying(*view, QStringLiteral("Ours brings the end.")));
    QVERIFY(!moves(*view));
    QCOMPARE(bar->value(), bar->maximum());
}

void TestChatArrival::nothingMovesInAConversationNobodySees()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(10);
    if (QTest::currentTestFailed()) {
        return;
    }
    host->hide();
    received(QStringLiteral("While it is closed."));
    sent(QStringLiteral("From a notification."));
    QVERIFY(lineSaying(*view, QStringLiteral("While it is closed.")));
    QVERIFY(lineSaying(*view, QStringLiteral("From a notification.")));
    QVERIFY(!moves(*view));
}

void TestChatArrival::aSelectionKeepsTheLogStill()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(10);
    if (QTest::currentTestFailed()) {
        return;
    }
    view->selectAll();
    received(QStringLiteral("Beside the selection."));
    QVERIFY(lineSaying(*view, QStringLiteral("Beside the selection.")));
    QVERIFY(!moves(*view));
}

/** A scroll of the person's own, a jump to a quote or a search finds the lines where they are. */
void TestChatArrival::aViewThatLeavesTheEndShowsItInItsPlace()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    sent(QStringLiteral("On its way."));
    QVERIFY(moves(*view));
    QScrollBar* const bar = view->verticalScrollBar();
    bar->setValue(bar->value() - 200);
    QVERIFY(!moves(*view));
    QCOMPARE(bar->value(), bar->maximum() - 200);
    QTest::qWait(AirTokens::Motion::layout + 50);
    QVERIFY(!moves(*view));
}

void TestChatArrival::aConversationLeftOrClearedEndsTheMotion()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(40);
    if (QTest::currentTestFailed()) {
        return;
    }
    sent(QStringLiteral("On its way."));
    QVERIFY(moves(*view));
    host->hide();
    QVERIFY(!moves(*view));
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    sent(QStringLiteral("And this one."));
    QVERIFY(moves(*view));
    view->clear();
    QVERIFY(!moves(*view));
    QTest::qWait(AirTokens::Motion::layout + 50);
    // It goes with its messages on their way.
    sent(QStringLiteral("After the clear."));
    QVERIFY(moves(*view));
    view = nullptr;
    host.reset();
    QTest::qWait(AirTokens::Motion::layout + 50);
}

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the packet 02 69 of a text that
 * waited comes after the text, so its bubble is drawn with the time it came; the time it was
 * written reaches that bubble at once, not only once the conversation is drawn again.
 */
void TestChatArrival::aTextOfAMemberThatWaitedSaysWhenItWasWrittenOnceDrawn()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(4, ChatWidget::Kind::Group);
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString words = QStringLiteral("Written with no network.");
    const QDateTime came = QDateTime::currentDateTime();
    Message text = textAt(words, came);
    text.wireId = Air::groupWireId(0x6dea6848);
    log->onMessageReceived(person, text);
    settle();
    const ChatLine::Ptr line = lineSaying(*view, words);
    QVERIFY(line);
    auto* const time = qobject_cast<AirLabel*>(line->getContent(2));
    QVERIFY(time);
    const auto shown = [](const QDateTime& at) {
        return AirStrings::messageTimeText(at.toLocalTime().time(), Translator::locale());
    };
    QCOMPARE(time->getText(), shown(came));

    const QDateTime written = came.addSecs(-7 * 60);
    QVERIFY(log->dateText(person, text.wireId, written, [](const Message&) { return true; }));
    settle();
    // The same bubble, not one drawn again.
    QCOMPARE(lineSaying(*view, words), line);
    QCOMPARE(time->getText(), shown(written));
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
    TestChatArrival test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatarrival_test.moc"
