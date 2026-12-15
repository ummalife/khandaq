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

// KHANDAQ (30.11.2026, inbox #72, K-01 rule f): a row a member relays from the history of a group
// comes after the live ones that came since, with the time it was sent: the transcript of the
// group shows it at that time, as iOS and Android do (ChatWidget, DisplayOrder), with its day mark
// and the runs of authors round it, the view kept on what it showed, "Unread messages" where it
// was, the search and a quote finding it there, and the pages of the history coming in that order
// whole. A chat with one person shows its entries as they came, whatever their time.
// KHANDAQ (01.12.2026, inbox #104): and where the transcript stands as its window is back on the
// screen (ChatWidget::markAbsence): the letters are those of tools/absence/absence_vectors.json.

#include "src/chatlog/chatline.h"
#include "src/chatlog/chatselection.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airmodel.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QExposeEvent>
#include <QFile>
#include <QHash>
#include <QRegularExpression>
#include <QScrollBar>
#include <QShowEvent>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QWheelEvent>
#include <QWindow>
#include <QtTest/QtTest>

#include <algorithm>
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

Message textAt(const QString& content, qint64 timeMs)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    return message;
}

constexpr qint64 minute = 60000LL;
constexpr qint64 hour = 60 * minute;

/** "Entry 12." or "Relayed 3.": the name a line goes by in the order it shows. */
const QRegularExpression nameOfLine(QStringLiteral("(Entry|Relayed) \\d+\\."));
} // namespace

class TestChatDisplayOrder : public QObject
{
    Q_OBJECT
public:
    explicit TestChatDisplayOrder(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void init();
    void cleanup();

    void aRelayedRowStandsAtItsTimeAndTheFootStaysAtTheFoot();
    void itsDayMarkAndTheRunsOfAuthorsStandRoundIt();
    void theViewKeepsWhatItShowsWhenItComesAbove();
    void unreadMessagesStaysOverTheFirstUnread();
    void absenceA_theWindowIsBackAtTheFirstThatCame_data();
    void absenceA_theWindowIsBackAtTheFirstThatCame();
    void absenceA_whatFitsInTheViewStandsAtItsFoot();
    void absenceB_thePersonWhoReadsFurtherUpStaysThere();
    void absenceC_aWindowOnlyInactiveDoesNotMove();
    void absenceD_oursFromAnotherDeviceMakeNoLine();
    void absenceF_theSecondAbsenceTakesTheLine();
    void absenceF_theViewStaysAsTheLineGoesFromAboveIt();
    void absenceG_whatWeSendTakesTheViewToTheEnd();
    void absenceH_nothingCame();
    void absenceI_aSearchOrAJumpKeepsTheView_data();
    void absenceI_aSearchOrAJumpKeepsTheView();
    void absenceJ_aChatOpenedFromTheListIsNoAbsence();
    void absenceK_backTwiceWithNothingBetween();
    void absenceL_aRowDatedBeforeItCarriesNoLine();
    void absenceM_onlyRowsDatedBeforeItMakeNoLine();
    void absenceN_whatWasMissedTakesTheLineAsItComes();
    void absenceN_theLineOfTheReturnStaysInView();
    void absenceP_thePersonAtWorkSeesItAsItComes_data();
    void absenceP_thePersonAtWorkSeesItAsItComes();
    void absenceP_theFirstTouchEndsTheRest_data();
    void absenceP_theFirstTouchEndsTheRest();
    void aWindowShownMinimizedIsNotBackYet();
    void leaving_theAppHiddenAndSeenAgain_data();
    void leaving_theAppHiddenAndSeenAgain();
    void leaving_coveredAndMinimizedIsOneAbsence_data();
    void leaving_coveredAndMinimizedIsOneAbsence();
    void leaving_aChatHiddenInACoveredWindowIsNoAbsence();
    void leaving_onlyTheWindowTheChatIsInCounts();
    void leaving_aCoveredWindowIsShownWhereItHidesNothing();
    void aSelectionTakesTheEntriesInTheOrderShown();
    void theEntriesShownAndTheChoiceGoAsTheyStand();
    void theSearchGoesUpAndDownTheTranscriptAsShown();
    void theSearchFindsARowThatWaitsForItsPlace();
    void theSearchFindsAnEntryNotReadYet();
    void aQuoteLeadsToARelayedRowAtItsPlace();
    void thePagesComeInTheirOrderWholeAfterARestart();
    void aChatWithOnePersonKeepsTheOrderItCameIn();
    void anEntryMissedKeepsNoneAfterItAway_data();
    void anEntryMissedKeepsNoneAfterItAway();

private:
    /** Words said live by maryam and yusuf by turns, a minute apart from yesterday at nine. */
    void fill(int count);
    ChatLogIdx said(const ToxPk& sender, const QString& words, qint64 timeMs);
    ChatLogIdx relayed(const ToxPk& sender, const QString& words, qint64 timeMs);
    /** count entries said live now, by maryam and yusuf by turns: "Entry first." and on. */
    void comes(int first, int count);
    /** "Unread messages", when its entry is drawn. */
    ChatLine::Ptr unreadLine() const;
    /** The first entry the view shows, whole or in part. */
    ChatLine::Ptr firstInView() const;
    /** words as a reply to the entry at idx, under the head the clients write. */
    QString answerTo(ChatLogIdx idx, const QString& words) const;
    void turnTheWheel(int delta);
    /** The window system tells window that it is seen, or no more. */
    void tells(const QWidget& window, bool seen);
    static qint64 timeOf(int i);
    /** The transcript of log, at its foot. */
    void open(ChatWidget::Kind kind = ChatWidget::Kind::Group);
    void settle();
    ChatLine::Ptr lineSaying(const QString& words) const;
    /** What the lines shown say, in their order: "day", "unread", or the name of an entry. */
    std::vector<QString> shown() const;
    /** The names of the entries shown, in their order. */
    std::vector<QString> shownEntries() const;
    /** The names of every entry of the log, by its time, then its index. */
    std::vector<QString> byTime() const;
    /** Whether the entries shown follow one another in byTime(), none left out between them. */
    bool showsASliceOfTheOrder() const;
    /** Whether every day shown has its mark over its first entry, and only there. */
    bool marksEachDayOnce() const;
    /** The position of what is shown under name in shown(); -1 for none. */
    int placeOf(const QString& name) const;
    /** The entry whose line stands at the top of the view. */
    QString atTheTop() const;
    /**
     * KHANDAQ (inbox #114): the search looked for what it was given, once the typing rested
     * (ChatSearchStepper), and the transcript is still.
     */
    void searched();
    /** KHANDAQ (inbox #114): the entry the search stands at; empty for none. */
    QString found() const;
    /** KHANDAQ (inbox #114): whether the line of the entry under name stands in the middle of the view. */
    bool inTheMiddle(const QString& name) const;
    void scrollTo(int value);
    /** A drag from the empty end of the line from to that of the line to. */
    void dragAcross(const ChatLine& from, const ChatLine& to);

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
    /** The day of the time of each entry by its name. */
    QHash<QString, QDate> days;
    const ToxPk maryam = keyOf(0x22);
    const ToxPk yusuf = keyOf(0x33);
    const ToxPk bilal = keyOf(0x44);
};

void TestChatDisplayOrder::initTestCase()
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
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
}

void TestChatDisplayOrder::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatDisplayOrder::init()
{
    days.clear();
    if (core) {
        log.reset(new SessionChatLog(*core, friendList, groupList));
    }
}

void TestChatDisplayOrder::cleanup()
{
    view = nullptr;
    host.reset();
    log.reset();
}

qint64 TestChatDisplayOrder::timeOf(int i)
{
    // QDate::startOfDay() came with Qt 5.14; the Windows build has Qt 5.12.
    const QDate yesterday = QDate::currentDate().addDays(-1);
    return QDateTime(yesterday, QTime(0, 0)).toMSecsSinceEpoch() + 9 * hour + i * minute;
}

void TestChatDisplayOrder::fill(int count)
{
    for (int i = 0; i < count; ++i) {
        said(i % 2 == 0 ? maryam : yusuf, QStringLiteral("Entry %1.").arg(i), timeOf(i));
    }
}

ChatLogIdx TestChatDisplayOrder::said(const ToxPk& sender, const QString& words, qint64 timeMs)
{
    const ChatLogIdx idx = log->getNextIdx();
    days.insert(nameOfLine.match(words).captured(0), QDateTime::fromMSecsSinceEpoch(timeMs).date());
    log->onMessageReceived(sender, textAt(words, timeMs));
    return idx;
}

ChatLogIdx TestChatDisplayOrder::relayed(const ToxPk& sender, const QString& words, qint64 timeMs)
{
    const ChatLogIdx idx = log->getNextIdx();
    days.insert(nameOfLine.match(words).captured(0), QDateTime::fromMSecsSinceEpoch(timeMs).date());
    log->onRelayedMessageReceived(sender, QStringLiteral("Bilal"), textAt(words, timeMs));
    return idx;
}

void TestChatDisplayOrder::comes(int first, int count)
{
    for (int i = first; i < first + count; ++i) {
        said(i % 2 == 0 ? maryam : yusuf, QStringLiteral("Entry %1.").arg(i),
             QDateTime::currentMSecsSinceEpoch());
    }
}

ChatLine::Ptr TestChatDisplayOrder::unreadLine() const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        if (line->getLayout() == ChatLine::Layout::AirUnread) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

ChatLine::Ptr TestChatDisplayOrder::firstInView() const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        if (line->getLayout() == ChatLine::Layout::AirEntry
            && view->viewportRectOf(*line).bottom() > 0) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

QString TestChatDisplayOrder::answerTo(ChatLogIdx idx, const QString& words) const
{
    const ChatLogItem& item = log->at(idx);
    Air::ReplyMeta head;
    head.authorKey = item.getSender().toString();
    head.timeMs = item.getTimestamp().toMSecsSinceEpoch();
    head.authorName = QStringLiteral("Maryam");
    head.words = QStringLiteral("Quoted words.");
    return Air::replyHead(head) + words;
}

void TestChatDisplayOrder::turnTheWheel(int delta)
{
    const QPoint point = view->viewport()->rect().center();
    QWheelEvent turn(point, view->viewport()->mapToGlobal(point), QPoint(), QPoint(0, delta),
                     Qt::NoButton, Qt::NoModifier, Qt::NoScrollPhase, false);
    QCoreApplication::sendEvent(view->viewport(), &turn);
}

void TestChatDisplayOrder::tells(const QWidget& window, bool seen)
{
    QWindow* const handle = window.windowHandle();
    QVERIFY(handle);
    QExposeEvent expose(seen ? QRegion(window.rect()) : QRegion());
    QCoreApplication::sendEvent(handle, &expose);
}

void TestChatDisplayOrder::open(ChatWidget::Kind kind)
{
    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), kind);
    layout->addWidget(view);
    host->resize(560, 480);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    QVERIFY(view->verticalScrollBar()->maximum() > 0);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatDisplayOrder::settle()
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

ChatLine::Ptr TestChatDisplayOrder::lineSaying(const QString& words) const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        // The words of an entry stand in its second part, under its author (createMessage).
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (body && line->getLayout() == ChatLine::Layout::AirEntry
            && body->getSpokenText().contains(words)) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

std::vector<QString> TestChatDisplayOrder::shown() const
{
    std::vector<QString> names;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        if (line->getLayout() == ChatLine::Layout::AirDay) {
            names.push_back(QStringLiteral("day"));
            continue;
        }
        if (line->getLayout() == ChatLine::Layout::AirUnread) {
            names.push_back(QStringLiteral("unread"));
            continue;
        }
        const ChatLineContent* const body = line->getContent(1);
        names.push_back(body ? nameOfLine.match(body->getSpokenText()).captured(0) : QString());
    }
    return names;
}

std::vector<QString> TestChatDisplayOrder::shownEntries() const
{
    std::vector<QString> names = shown();
    names.erase(std::remove_if(names.begin(), names.end(),
                               [](const QString& name) {
                                   return name == QStringLiteral("day")
                                          || name == QStringLiteral("unread");
                               }),
                names.end());
    return names;
}

std::vector<QString> TestChatDisplayOrder::byTime() const
{
    struct Row
    {
        qint64 timeMs;
        size_t idx;
        QString name;
    };
    std::vector<Row> rows;
    for (ChatLogIdx i = log->getFirstIdx(); i < log->getNextIdx(); ++i) {
        const ChatLogItem& item = log->at(i);
        const QString& words = item.getContentAsMessage().message.content;
        rows.push_back(Row{item.getTimestamp().toMSecsSinceEpoch(), i.get(),
                           nameOfLine.match(words).captured(0)});
    }
    std::sort(rows.begin(), rows.end(), [](const Row& a, const Row& b) {
        return a.timeMs != b.timeMs ? a.timeMs < b.timeMs : a.idx < b.idx;
    });
    std::vector<QString> names;
    for (const Row& row : rows) {
        names.push_back(row.name);
    }
    return names;
}

bool TestChatDisplayOrder::showsASliceOfTheOrder() const
{
    const std::vector<QString> drawn = shownEntries();
    const std::vector<QString> order = byTime();
    if (drawn.empty()) {
        return false;
    }
    const auto start = std::find(order.begin(), order.end(), drawn.front());
    if (start == order.end() || static_cast<size_t>(order.end() - start) < drawn.size()) {
        return false;
    }
    return std::equal(drawn.begin(), drawn.end(), start);
}

bool TestChatDisplayOrder::marksEachDayOnce() const
{
    const std::vector<QString> names = shown();
    QDate day;
    bool marked = false;
    for (const QString& name : names) {
        if (name == QStringLiteral("unread")) {
            continue;
        }
        if (name == QStringLiteral("day")) {
            if (marked) {
                return false;
            }
            marked = true;
            continue;
        }
        const QDate of = days.value(name);
        const bool newDay = !day.isValid() || of != day;
        if (newDay != marked) {
            return false;
        }
        day = of;
        marked = false;
    }
    return !marked;
}

int TestChatDisplayOrder::placeOf(const QString& name) const
{
    const std::vector<QString> names = shown();
    const auto found = std::find(names.begin(), names.end(), name);
    return found == names.end() ? -1 : static_cast<int>(found - names.begin());
}

QString TestChatDisplayOrder::atTheTop() const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        if (qAbs(view->viewportRectOf(*line).top()) <= 1) {
            const ChatLineContent* const body = line->getContent(1);
            return body ? nameOfLine.match(body->getSpokenText()).captured(0) : QString();
        }
    }
    return QString();
}

void TestChatDisplayOrder::searched()
{
    QTRY_VERIFY_WITH_TIMEOUT(!view->searchSteps().looking, 5000);
    settle();
}

QString TestChatDisplayOrder::found() const
{
    ChatLogIdx idx{0};
    if (!view->searchStandsAt(&idx)) {
        return QString();
    }
    const ChatLogItem& item = log->at(idx);
    return item.getContentType() == ChatLogItem::ContentType::message
               ? nameOfLine.match(item.getContentAsMessage().message.content).captured(0)
               : QString();
}

bool TestChatDisplayOrder::inTheMiddle(const QString& name) const
{
    const ChatLine::Ptr line = lineSaying(name);
    if (!line) {
        return false;
    }
    const QRect at = view->viewportRectOf(*line);
    const int middle = view->viewport()->height() / 2;
    return at.top() <= middle + at.height() && at.bottom() >= middle - at.height();
}

void TestChatDisplayOrder::scrollTo(int value)
{
    view->verticalScrollBar()->setValue(value);
    settle();
}

void TestChatDisplayOrder::dragAcross(const ChatLine& from, const ChatLine& to)
{
    const int x = view->viewport()->width() - 4;
    const QPoint start(x, view->viewportRectOf(from).center().y());
    const QPoint end(x, view->viewportRectOf(to).center().y());
    QVERIFY(view->viewport()->rect().contains(start) && view->viewport()->rect().contains(end));
    QTest::mousePress(view->viewport(), Qt::LeftButton, Qt::NoModifier, start);
    const int step = start.y() < end.y() ? 1 : -1;
    for (const QPoint& point :
         {start + QPoint(0, step * (QApplication::startDragDistance() + 1)), end}) {
        QMouseEvent move(QEvent::MouseMove, point, view->viewport()->mapToGlobal(point),
                         Qt::NoButton, Qt::LeftButton, Qt::NoModifier);
        QCoreApplication::sendEvent(view->viewport(), &move);
    }
    QTest::mouseRelease(view->viewport(), Qt::LeftButton, Qt::NoModifier, end);
}

/**
 * A row relayed after the live ones stands between the entries of its time; the view that rested
 * at its foot rests there still.
 */
void TestChatDisplayOrder::aRelayedRowStandsAtItsTimeAndTheFootStaysAtTheFoot()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(120);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    relayed(bilal, QStringLiteral("Relayed 1."), timeOf(110) + 30000);
    settle();
    const int relayedAt = placeOf(QStringLiteral("Relayed 1."));
    QVERIFY(relayedAt > 0);
    QCOMPARE(placeOf(QStringLiteral("Entry 110.")), relayedAt - 1);
    QCOMPARE(placeOf(QStringLiteral("Entry 111.")), relayedAt + 1);
    const ChatLine::Ptr before = lineSaying(QStringLiteral("Entry 110."));
    const ChatLine::Ptr line = lineSaying(QStringLiteral("Relayed 1."));
    const ChatLine::Ptr after = lineSaying(QStringLiteral("Entry 111."));
    QVERIFY(before && line && after);
    QVERIFY(before->sceneBoundingRect().bottom() <= line->sceneBoundingRect().top());
    QVERIFY(line->sceneBoundingRect().bottom() <= after->sceneBoundingRect().top());
    QVERIFY(showsASliceOfTheOrder());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
    // The newest live entry is still the last.
    QCOMPARE(shownEntries().back(), QStringLiteral("Entry 119."));
}

/**
 * Relayed from the evening before, after the morning's: it stands under the mark of its day, in
 * the run of its author there, and the morning keeps its mark.
 */
void TestChatDisplayOrder::itsDayMarkAndTheRunsOfAuthorsStandRoundIt()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    const qint64 evening = timeOf(0) - 13 * hour; // the day before yesterday, at eight
    for (int i = 0; i < 10; ++i) {
        said(i % 2 == 0 ? yusuf : maryam, QStringLiteral("Entry %1.").arg(i), evening + i * minute);
    }
    for (int i = 10; i < 30; ++i) {
        said(i % 2 == 0 ? maryam : yusuf, QStringLiteral("Entry %1.").arg(i), timeOf(i));
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    // Entry 9. is maryam's, at 20:09: hers a minute later is of its run; yusuf's after it is not.
    relayed(maryam, QStringLiteral("Relayed 1."), evening + 10 * minute);
    relayed(yusuf, QStringLiteral("Relayed 2."), evening + 11 * minute);
    settle();
    const std::vector<QString> names = shown();
    const std::vector<QString> expected{QStringLiteral("Entry 8."),  QStringLiteral("Entry 9."),
                                        QStringLiteral("Relayed 1."), QStringLiteral("Relayed 2."),
                                        QStringLiteral("day"),       QStringLiteral("Entry 10.")};
    const int from = placeOf(QStringLiteral("Entry 8."));
    QVERIFY(from >= 0);
    QVERIFY(names.size() >= static_cast<size_t>(from) + expected.size());
    QVERIFY(std::equal(expected.begin(), expected.end(), names.begin() + from));
    QVERIFY(marksEachDayOnce());
    QVERIFY(showsASliceOfTheOrder());
    const ChatLine::Ptr hers = lineSaying(QStringLiteral("Relayed 1."));
    const ChatLine::Ptr his = lineSaying(QStringLiteral("Relayed 2."));
    const ChatLine::Ptr morning = lineSaying(QStringLiteral("Entry 10."));
    QVERIFY(hers && his && morning);
    QVERIFY(!hers->isAuthorShown());
    QVERIFY(his->isAuthorShown());
    QVERIFY(morning->isAuthorShown());
}

/**
 * Relayed above the lines in view: what the view shows stays where it was, to the pixel.
 */
void TestChatDisplayOrder::theViewKeepsWhatItShowsWhenItComesAbove()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(120);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr held = lineSaying(QStringLiteral("Entry 70."));
    QVERIFY(held);
    // Its top 7 px above the top of the view.
    scrollTo(qRound(held->sceneBoundingRect().top()) + 7);
    const QRect heldBefore = view->viewportRectOf(*held);
    QCOMPARE(heldBefore.top(), -7);
    const int valueBefore = view->verticalScrollBar()->value();
    QVERIFY(valueBefore < view->verticalScrollBar()->maximum());

    relayed(bilal, QStringLiteral("Relayed 1."), timeOf(25) + 20000);
    settle();
    QCOMPARE(placeOf(QStringLiteral("Relayed 1.")), placeOf(QStringLiteral("Entry 25.")) + 1);
    QCOMPARE(view->viewportRectOf(*held), heldBefore);
    QVERIFY(view->verticalScrollBar()->value() > valueBefore);

    // Below the view, nothing in it moves.
    relayed(bilal, QStringLiteral("Relayed 2."), timeOf(100) + 20000);
    settle();
    QCOMPARE(placeOf(QStringLiteral("Relayed 2.")), placeOf(QStringLiteral("Entry 100.")) + 1);
    QCOMPARE(view->viewportRectOf(*held), heldBefore);
    QVERIFY(showsASliceOfTheOrder());
}

/**
 * "Unread messages" over the first of the unread; a row relayed from before them comes above it,
 * is not counted, and the view stays on the line.
 */
void TestChatDisplayOrder::unreadMessagesStaysOverTheFirstUnread()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(120);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    view->markUnread(60, QDateTime::fromMSecsSinceEpoch(timeOf(60)));
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    const auto markLine = [this]() {
        for (const ChatLine::Ptr& line : view->spokenLines()) {
            if (line->getLayout() == ChatLine::Layout::AirUnread) {
                return line;
            }
        }
        return ChatLine::Ptr();
    };
    const ChatLine::Ptr mark = markLine();
    QVERIFY(mark);
    QCOMPARE(view->viewportRectOf(*mark).top(), AirTokens::Space::s8);

    relayed(bilal, QStringLiteral("Relayed 1."), timeOf(40) + 20000);
    settle();
    QCOMPARE(placeOf(QStringLiteral("Relayed 1.")), placeOf(QStringLiteral("Entry 40.")) + 1);
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    QCOMPARE(markLine(), mark);
    QCOMPARE(view->viewportRectOf(*mark).top(), AirTokens::Space::s8);

    // Counted again with a row relayed from among the unread, a second before the first of them:
    // the line stands over it, the first of them shown.
    relayed(bilal, QStringLiteral("Relayed 2."), timeOf(60) - 1000);
    settle();
    QCOMPARE(placeOf(QStringLiteral("Relayed 2.")), placeOf(QStringLiteral("Entry 59.")) + 1);
    view->markUnread(61, QDateTime::fromMSecsSinceEpoch(timeOf(60)));
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Relayed 2.")) - 1);
    const ChatLine::Ptr again = markLine();
    QVERIFY(again);
    QCOMPARE(view->viewportRectOf(*again).top(), AirTokens::Space::s8);
}

void TestChatDisplayOrder::absenceA_theWindowIsBackAtTheFirstThatCame_data()
{
    QTest::addColumn<bool>("minimized");
    QTest::addColumn<bool>("hidden");
    QTest::newRow("minimized") << true << false;
    QTest::newRow("in the tray") << false << true;
    QTest::newRow("minimized into the tray") << true << true;
}

/** At the end as the window went: the view starts at the line, over the first that came. */
void TestChatDisplayOrder::absenceA_theWindowIsBackAtTheFirstThatCame()
{
    QFETCH(bool, minimized);
    QFETCH(bool, hidden);
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    if (minimized) {
        host->showMinimized();
    }
    if (hidden) {
        host->hide();
    }
    comes(60, 40);
    settle();
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());

    if (minimized) {
        host->showNormal();
    } else {
        host->show();
    }
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);
    QCOMPARE(view->viewportRectOf(*mark).top(), AirTokens::Space::s8);
}

void TestChatDisplayOrder::absenceA_whatFitsInTheViewStandsAtItsFoot()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    comes(60, 3);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);
    QVERIFY(view->viewportRectOf(*mark).top() > AirTokens::Space::s8);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

/** The line stands below, out of the view, which keeps what it showed to the pixel. */
void TestChatDisplayOrder::absenceB_thePersonWhoReadsFurtherUpStaysThere()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(120);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr held = lineSaying(QStringLiteral("Entry 70."));
    QVERIFY(held);
    scrollTo(qRound(held->sceneBoundingRect().top()) + 7);
    const QRect heldBefore = view->viewportRectOf(*held);
    QCOMPARE(heldBefore.top(), -7);

    host->showMinimized();
    comes(120, 3);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 120.")) - 1);
    QCOMPARE(view->viewportRectOf(*held), heldBefore);

    // Away again: the line that stood goes to the first of what came since, the view stays.
    host->showMinimized();
    comes(123, 2);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 123.")) - 1);
    QCOMPARE(view->viewportRectOf(*held), heldBefore);
}

/** Shown all along, behind another window: what came was there to be seen. */
void TestChatDisplayOrder::absenceC_aWindowOnlyInactiveDoesNotMove()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QEvent deactivated(QEvent::WindowDeactivate);
    QCoreApplication::sendEvent(host.get(), &deactivated);
    comes(60, 3);
    settle();
    QEvent activated(QEvent::WindowActivate);
    QCoreApplication::sendEvent(host.get(), &activated);
    settle();
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatDisplayOrder::absenceD_oursFromAnotherDeviceMakeNoLine()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    relayed(core->getSelfPublicKey(), QStringLiteral("Relayed 1."),
            QDateTime::currentMSecsSinceEpoch());
    settle();
    host->showNormal();
    settle();
    QVERIFY(placeOf(QStringLiteral("Relayed 1.")) > 0);
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatDisplayOrder::absenceF_theSecondAbsenceTakesTheLine()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    comes(60, 1);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);

    host->showMinimized();
    comes(61, 2);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 61.")) - 1);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

/** Read on from the line but not to the end: the line goes, and the lines under it close up. */
void TestChatDisplayOrder::absenceF_theViewStaysAsTheLineGoesFromAboveIt()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    comes(60, 40);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    const ChatLine::Ptr held = lineSaying(QStringLiteral("Entry 75."));
    QVERIFY(held);
    scrollTo(qRound(held->sceneBoundingRect().top()) + 7);
    const QRect heldBefore = view->viewportRectOf(*held);
    QCOMPARE(heldBefore.top(), -7);

    host->showMinimized();
    comes(100, 2);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 100.")) - 1);
    QCOMPARE(view->viewportRectOf(*held), heldBefore);
}

/** The line stays while the conversation is open, as after a chat opened from the list. */
void TestChatDisplayOrder::absenceG_whatWeSendTakesTheViewToTheEnd()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    comes(60, 40);
    settle();
    host->showNormal();
    settle();
    QVERIFY(view->verticalScrollBar()->value() < view->verticalScrollBar()->maximum());

    said(core->getSelfPublicKey(), QStringLiteral("Entry 100."),
         QDateTime::currentMSecsSinceEpoch());
    settle();
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
}

void TestChatDisplayOrder::absenceH_nothingCame()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(120);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    settle();
    host->showNormal();
    settle();
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());

    const ChatLine::Ptr held = lineSaying(QStringLiteral("Entry 70."));
    QVERIFY(held);
    scrollTo(qRound(held->sceneBoundingRect().top()) + 7);
    host->showMinimized();
    settle();
    host->showNormal();
    settle();
    QVERIFY(!unreadLine());
    QCOMPARE(view->viewportRectOf(*held).top(), -7);
}

void TestChatDisplayOrder::absenceI_aSearchOrAJumpKeepsTheView_data()
{
    QTest::addColumn<bool>("search");
    QTest::newRow("a search") << true;
    QTest::newRow("a jump and its light") << false;
}

/** Either took the view off the end of the log: the line stands below, the view stays. */
void TestChatDisplayOrder::absenceI_aSearchOrAJumpKeepsTheView()
{
    QFETCH(bool, search);
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(120);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    if (search) {
        view->startSearch(QStringLiteral("Entry 70."), ParameterSearch());
        searched();
        QCOMPARE(found(), QStringLiteral("Entry 70."));
    } else {
        view->showEntry(ChatLogIdx(70));
    }
    settle();
    const ChatLine::Ptr held = lineSaying(QStringLiteral("Entry 70."));
    QVERIFY(held);
    const QRect heldBefore = view->viewportRectOf(*held);
    QVERIFY(view->viewport()->rect().intersects(heldBefore));

    host->showMinimized();
    comes(120, 3);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 120.")) - 1);
    QCOMPARE(view->viewportRectOf(*held), heldBefore);
}

/** Left for another chat, also while the window is away: the list's count decides as it opens. */
void TestChatDisplayOrder::absenceJ_aChatOpenedFromTheListIsNoAbsence()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    view->hide();
    comes(60, 3);
    host->showNormal();
    view->show();
    settle();
    QVERIFY(!unreadLine());

    view->markUnread(2, QDateTime());
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 61.")) - 1);
}

void TestChatDisplayOrder::absenceK_backTwiceWithNothingBetween()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(120);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    comes(120, 3);
    settle();
    host->showNormal();
    settle();
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);

    const ChatLine::Ptr held = lineSaying(QStringLiteral("Entry 70."));
    QVERIFY(held);
    scrollTo(qRound(held->sceneBoundingRect().top()) + 7);
    host->showMinimized();
    settle();
    host->showNormal();
    settle();
    QCOMPARE(unreadLine(), mark);
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 120.")) - 1);
    QCOMPARE(view->viewportRectOf(*held).top(), -7);
}

void TestChatDisplayOrder::absenceL_aRowDatedBeforeItCarriesNoLine()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    relayed(bilal, QStringLiteral("Relayed 1."), timeOf(50) + 20000);
    comes(60, 1);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("Relayed 1.")), placeOf(QStringLiteral("Entry 50.")) + 1);
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatDisplayOrder::absenceM_onlyRowsDatedBeforeItMakeNoLine()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    relayed(bilal, QStringLiteral("Relayed 1."), timeOf(50) + 20000);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("Relayed 1.")), placeOf(QStringLiteral("Entry 50.")) + 1);
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

/** The core of these tests is offline: what was missed may come once the window is back. */
void TestChatDisplayOrder::absenceN_whatWasMissedTakesTheLineAsItComes()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QVERIFY(core->cutOff());
    host->showMinimized();
    settle();
    host->showNormal();
    settle();
    QVERIFY(!unreadLine());

    comes(60, 1);
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());

    // One after another, they take the line up to the top of the view and no further.
    comes(61, 40);
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);
    QCOMPARE(view->viewportRectOf(*mark).top(), AirTokens::Space::s8);
}

void TestChatDisplayOrder::absenceN_theLineOfTheReturnStaysInView()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    comes(60, 2);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());

    comes(62, 40);
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);
    QCOMPARE(view->viewportRectOf(*mark).top(), AirTokens::Space::s8);
}

void TestChatDisplayOrder::absenceP_thePersonAtWorkSeesItAsItComes_data()
{
    QTest::addColumn<QString>("work");
    QTest::newRow("scrolled") << QStringLiteral("scrolled");
    QTest::newRow("pressed a row") << QStringLiteral("pressed");
    QTest::newRow("typed") << QStringLiteral("typed");
    QTest::newRow("sent") << QStringLiteral("sent");
}

void TestChatDisplayOrder::absenceP_thePersonAtWorkSeesItAsItComes()
{
    QFETCH(QString, work);
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    settle();
    host->showNormal();
    settle();
    if (work == QStringLiteral("scrolled")) {
        view->verticalScrollBar()->triggerAction(QAbstractSlider::SliderToMaximum);
    } else if (work == QStringLiteral("pressed")) {
        QTest::mouseClick(view->viewport(), Qt::LeftButton, Qt::NoModifier,
                          QPoint(view->viewport()->width() - 4, 4));
    } else if (work == QStringLiteral("typed")) {
        // As the form tells it when its field changes.
        view->noteTouch();
    } else {
        said(core->getSelfPublicKey(), QStringLiteral("Entry 60."),
             QDateTime::currentMSecsSinceEpoch());
    }
    comes(61, 2);
    settle();
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatDisplayOrder::absenceP_theFirstTouchEndsTheRest_data()
{
    QTest::addColumn<QString>("touch");
    QTest::addColumn<bool>("atTheFoot");
    const auto add = [](const char* touch, bool atTheFoot) {
        QTest::newRow(touch) << QString::fromLatin1(touch) << atTheFoot;
    };
    add("the wheel up", false);
    add("the wheel down", true);
    add("a key that scrolls", false);
    add("the bar held", true);
    add("a drag of the bar", false);
    add("a press in the log", true);
    add("typing", true);
    add("a search", false);
    add("a search near the end", true);
    add("a search that finds nothing", true);
    add("a quote", false);
    add("a quote near the end", true);
    add("a date", true);
}

/**
 * The foot in view and the line above it, the view rests at the line: what comes next takes the
 * line to the top, and a smaller window starts at it. After a touch the view goes as it does
 * without a line: it stays at the foot it shows, or where the person took it.
 */
void TestChatDisplayOrder::absenceP_theFirstTouchEndsTheRest()
{
    QFETCH(QString, touch);
    QFETCH(bool, atTheFoot);
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QScrollBar* const bar = view->verticalScrollBar();
    host->showMinimized();
    comes(60, 1);
    const bool nearTheEnd = touch == QStringLiteral("a quote near the end");
    const ChatLogIdx quoted(nearTheEnd ? size_t{60} : size_t{20});
    const ChatLogIdx reply = said(yusuf, answerTo(quoted, QStringLiteral("Entry 61.")),
                                  QDateTime::currentMSecsSinceEpoch());
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);
    QVERIFY(view->viewportRectOf(*mark).top() > AirTokens::Space::s8);
    QCOMPARE(bar->value(), bar->maximum());

    if (touch == QStringLiteral("the wheel up")) {
        turnTheWheel(120);
    } else if (touch == QStringLiteral("the wheel down")) {
        turnTheWheel(-120);
    } else if (touch == QStringLiteral("a key that scrolls")) {
        QTest::keyClick(view, Qt::Key_PageUp);
    } else if (touch == QStringLiteral("the bar held")) {
        bar->setSliderDown(true);
    } else if (touch == QStringLiteral("a drag of the bar")) {
        // What the bar does for the press, a move and the release of the mouse on its handle.
        bar->setSliderDown(true);
        bar->setSliderPosition(bar->sliderPosition() - 150);
        bar->setSliderDown(false);
    } else if (touch == QStringLiteral("a press in the log")) {
        QTest::mouseClick(view->viewport(), Qt::LeftButton, Qt::NoModifier,
                          QPoint(view->viewport()->width() - 4, 4));
    } else if (touch == QStringLiteral("typing")) {
        // As the form tells it when its field changes.
        view->noteTouch();
    } else if (touch == QStringLiteral("a search")) {
        view->startSearch(QStringLiteral("Entry 30."), ParameterSearch());
        searched();
    } else if (touch == QStringLiteral("a search near the end")) {
        view->startSearch(QStringLiteral("Entry 60."), ParameterSearch());
        searched();
    } else if (touch == QStringLiteral("a search that finds nothing")) {
        view->startSearch(QStringLiteral("Nobody said this."), ParameterSearch());
        searched();
    } else if (touch == QStringLiteral("a date")) {
        view->jumpToDate(QDate::currentDate());
    } else {
        view->followQuote(reply);
    }
    settle();
    QCOMPARE(bar->value() == bar->maximum(), atTheFoot);
    const ChatLine::Ptr held = firstInView();
    QVERIFY(held);
    const int heldTop = view->viewportRectOf(*held).top();

    const auto staysThere = [&]() {
        return atTheFoot ? bar->value() == bar->maximum()
                         : view->viewportRectOf(*held).top() == heldTop;
    };
    host->resize(560, 140);
    settle();
    QVERIFY(staysThere());
    host->resize(560, 480);
    settle();
    QVERIFY(staysThere());
    comes(62, 40);
    settle();
    QVERIFY(staysThere());
    QCOMPARE(unreadLine(), mark);
    QVERIFY(view->viewportRectOf(*mark).top() != AirTokens::Space::s8);
    bar->setSliderDown(false);
}

/** Widget::forceShow() hides and shows a window that may still be minimized. */
void TestChatDisplayOrder::aWindowShownMinimizedIsNotBackYet()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->showMinimized();
    QVERIFY(host->isMinimized());
    comes(60, 1);
    settle();
    QShowEvent shownMinimized;
    QCoreApplication::sendEvent(view, &shownMinimized);
    settle();
    QVERIFY(!unreadLine());

    comes(61, 1);
    settle();
    host->showNormal();
    settle();
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
}

void TestChatDisplayOrder::leaving_theAppHiddenAndSeenAgain_data()
{
    QTest::addColumn<int>("count");
    QTest::newRow("messages came") << 40;
    QTest::newRow("nothing came") << 0;
}

/** As macOS hides an app (Cmd+H): the widgets stay shown, the window is told that it is not. */
void TestChatDisplayOrder::leaving_theAppHiddenAndSeenAgain()
{
    QFETCH(int, count);
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    view->followExposure(true);
    tells(*host, false);
    comes(60, count);
    settle();
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());

    tells(*host, true);
    settle();
    const ChatLine::Ptr mark = unreadLine();
    if (count == 0) {
        QVERIFY(!mark);
        QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
        return;
    }
    QVERIFY(mark);
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    QCOMPARE(view->viewportRectOf(*mark).top(), AirTokens::Space::s8);
}

void TestChatDisplayOrder::leaving_coveredAndMinimizedIsOneAbsence_data()
{
    QTest::addColumn<bool>("coveredFirst");
    QTest::newRow("covered, then minimized") << true;
    QTest::newRow("minimized, then covered") << false;
}

/** macOS tells a window that is minimized both, in either order: the line is that of the first. */
void TestChatDisplayOrder::leaving_coveredAndMinimizedIsOneAbsence()
{
    QFETCH(bool, coveredFirst);
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    view->followExposure(true);
    if (coveredFirst) {
        tells(*host, false);
        comes(60, 1);
        host->showMinimized();
    } else {
        host->showMinimized();
        comes(60, 1);
        view->noteExposure(false);
    }
    comes(61, 2);
    settle();
    QVERIFY(!unreadLine());

    host->showNormal();
    settle();
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
    tells(*host, true);
    settle();
    QCOMPARE(unreadLine(), mark);
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 60.")) - 1);
}

void TestChatDisplayOrder::leaving_aChatHiddenInACoveredWindowIsNoAbsence()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    view->followExposure(true);
    view->hide();
    tells(*host, false);
    view->noteExposure(false);
    comes(60, 3);
    view->noteExposure(true);
    tells(*host, true);
    view->show();
    settle();
    QVERIFY(placeOf(QStringLiteral("Entry 60.")) > 0);
    QVERIFY(!unreadLine());
}

/** A conversation that moved into a window of its own hears no more of the one it was in. */
void TestChatDisplayOrder::leaving_onlyTheWindowTheChatIsInCounts()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    view->followExposure(true);
    QWidget other;
    auto* const layout = new QVBoxLayout(&other);
    layout->setContentsMargins(0, 0, 0, 0);
    other.resize(560, 480);
    other.show();
    QVERIFY(QTest::qWaitForWindowExposed(&other));
    layout->addWidget(view);
    view->show();
    settle();

    tells(*host, false);
    comes(60, 1);
    tells(*host, true);
    settle();
    QVERIFY(placeOf(QStringLiteral("Entry 60.")) > 0);
    QVERIFY(!unreadLine());

    tells(other, false);
    comes(61, 40);
    tells(other, true);
    settle();
    const ChatLine::Ptr mark = unreadLine();
    QVERIFY(mark);
    QCOMPARE(placeOf(QStringLiteral("unread")), placeOf(QStringLiteral("Entry 61.")) - 1);
    QCOMPARE(view->viewportRectOf(*mark).top(), AirTokens::Space::s8);
}

/** Windows and X11 hide what is in a window that goes off the screen: nothing else counts there. */
void TestChatDisplayOrder::leaving_aCoveredWindowIsShownWhereItHidesNothing()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    if (QGuiApplication::platformName() == QLatin1String("cocoa")) {
        QSKIP("A window covered here counts as off the screen");
    }
    fill(60);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    tells(*host, false);
    comes(60, 3);
    tells(*host, true);
    settle();
    QVERIFY(placeOf(QStringLiteral("Entry 60.")) > 0);
    QVERIFY(!unreadLine());
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

/** A selection of all copies the words in the order they stand. */
void TestChatDisplayOrder::aSelectionTakesTheEntriesInTheOrderShown()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(30);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLogIdx row = relayed(bilal, QStringLiteral("Relayed 1."), timeOf(10) + 20000);
    settle();
    view->selectAll();
    const QString copied = view->getSelectedText();
    const int before = copied.indexOf(QStringLiteral("Entry 10."));
    const int relayedAt = copied.indexOf(QStringLiteral("Relayed 1."));
    const int after = copied.indexOf(QStringLiteral("Entry 11."));
    QVERIFY(before >= 0);
    QVERIFY(relayedAt > before);
    QVERIFY(after > relayedAt);
    QVERIFY(copied.indexOf(QStringLiteral("Entry 29.")) > after);
    view->clearSelection();

    // A drag from the empty end of one line to that of another takes the lines between.
    const ChatLine::Ptr from = lineSaying(QStringLiteral("Entry 10."));
    const ChatLine::Ptr to = lineSaying(QStringLiteral("Entry 12."));
    QVERIFY(from && to);
    scrollTo(qRound(from->sceneBoundingRect().top()) - 20);
    dragAcross(*from, *to);
    ChatLogIdx first{0};
    ChatLogIdx last{0};
    QVERIFY(view->selectedRange(first, last));
    QCOMPARE(first, ChatLogIdx(10));
    QCOMPARE(last, ChatLogIdx(12));
    const QString dragged = view->getSelectedText();
    const int tenAt = dragged.indexOf(QStringLiteral("Entry 10."));
    const int rowAt = dragged.indexOf(QStringLiteral("Relayed 1."));
    const int elevenAt = dragged.indexOf(QStringLiteral("Entry 11."));
    QVERIFY(tenAt >= 0);
    QVERIFY(rowAt > tenAt);
    QVERIFY(elevenAt > rowAt);
    QVERIFY(dragged.indexOf(QStringLiteral("Entry 12.")) > elevenAt);
    // Every entry between, as they stand, for a quote of them (GenericChatForm::quoteSelectedText).
    std::vector<ChatLogIdx> chosen;
    QVERIFY(view->selectedEntries(&chosen));
    const std::vector<ChatLogIdx> chosenOrder{ChatLogIdx(10), row, ChatLogIdx(11), ChatLogIdx(12)};
    QCOMPARE(chosen, chosenOrder);
    view->clearSelection();

    // From the relayed one, of the greatest index, down: it is the first of them all the same.
    const ChatLine::Ptr line = lineSaying(QStringLiteral("Relayed 1."));
    QVERIFY(line);
    dragAcross(*line, *to);
    QVERIFY(view->selectedRange(first, last));
    QCOMPARE(first, row);
    QCOMPARE(last, ChatLogIdx(12));
    QVERIFY(view->selectedEntries(&chosen));
    QCOMPARE(chosen, (std::vector<ChatLogIdx>{row, ChatLogIdx(11), ChatLogIdx(12)}));
    view->clearSelection();
}

/**
 * The entries the view shows (ChatWidget::shownEntries, for the marks of chosen messages) and the
 * messages chosen (ChatSelection, for Forward, Delete and Copy) go as they stand: the relayed row
 * between the entries of its time, not after them all.
 */
void TestChatDisplayOrder::theEntriesShownAndTheChoiceGoAsTheyStand()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(30);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLogIdx row = relayed(bilal, QStringLiteral("Relayed 1."), timeOf(10) + 20000);
    settle();
    const ChatLine::Ptr ten = lineSaying(QStringLiteral("Entry 10."));
    QVERIFY(ten);
    scrollTo(qRound(ten->sceneBoundingRect().top()) - 20);

    const std::vector<std::pair<ChatLogIdx, QRect>> seen = view->shownEntries();
    QVERIFY(seen.size() >= 3);
    std::vector<ChatLogIdx> seenIdx;
    for (size_t k = 0; k < seen.size(); ++k) {
        seenIdx.push_back(seen[k].first);
        if (k > 0) {
            QVERIFY(seen[k - 1].second.top() < seen[k].second.top());
        }
    }
    const auto at = std::find(seenIdx.begin(), seenIdx.end(), row);
    QVERIFY(at != seenIdx.end() && at != seenIdx.begin() && std::next(at) != seenIdx.end());
    QCOMPARE(*std::prev(at), ChatLogIdx(10));
    QCOMPARE(*std::next(at), ChatLogIdx(11));

    QVERIFY(view->standsBefore(ChatLogIdx(10), row));
    QVERIFY(view->standsBefore(row, ChatLogIdx(11)));
    QVERIFY(!view->standsBefore(ChatLogIdx(29), row));
    ChatSelection selection;
    selection.start(ChatLogIdx(12));
    selection.toggle(row);
    selection.toggle(ChatLogIdx(10));
    selection.toggle(ChatLogIdx(11));
    const auto asShown = selection.inOrder([this](ChatLogIdx idx, ChatLogIdx other) {
        return view->standsBefore(idx, other);
    });
    const std::vector<ChatLogIdx> expected{ChatLogIdx(10), row, ChatLogIdx(11), ChatLogIdx(12)};
    QVERIFY(asShown == expected);
}

/**
 * Up from the end: the needles as they stand, the relayed one between, each in the middle of the
 * view; then down again. KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): a message a step, the
 * newest first, standing still at either end, and the counter over them all.
 */
void TestChatDisplayOrder::theSearchGoesUpAndDownTheTranscriptAsShown()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    for (int i = 0; i < 120; ++i) {
        const QString words = i == 30 || i == 70 ? QStringLiteral("Entry %1. A needle here.")
                                                 : QStringLiteral("Entry %1.");
        said(i % 2 == 0 ? maryam : yusuf, words.arg(i), timeOf(i));
    }
    relayed(bilal, QStringLiteral("Relayed 1. A needle here."), timeOf(50) + 20000);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QSignalSpy notFound(view, &ChatWidget::messageNotFoundShow);
    const QString phrase = QStringLiteral("needle");
    const ParameterSearch parameter;
    view->startSearch(phrase, parameter);
    searched();
    QCOMPARE(view->searchSteps().count, 3);
    QCOMPARE(found(), QStringLiteral("Entry 70."));
    QVERIFY(inTheMiddle(QStringLiteral("Entry 70.")));
    view->onSearchUp(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Relayed 1."));
    QVERIFY(inTheMiddle(QStringLiteral("Relayed 1.")));
    view->onSearchUp(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Entry 30."));
    QVERIFY(inTheMiddle(QStringLiteral("Entry 30.")));
    QCOMPARE(view->searchSteps().current, 2);
    // Up at the oldest stands still.
    view->onSearchUp(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Entry 30."));
    QCOMPARE(view->searchSteps().current, 2);

    view->onSearchDown(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Relayed 1."));
    view->onSearchDown(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Entry 70."));
    view->onSearchDown(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Entry 70."));
    QCOMPARE(view->searchSteps().current, 0);
    QCOMPARE(notFound.count(), 0);
}

/**
 * A row relayed from long before the lines drawn waits for its place (DisplayOrder::waiting): the
 * search up finds it there all the same, and down again from it.
 */
void TestChatDisplayOrder::theSearchFindsARowThatWaitsForItsPlace()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    for (int i = 0; i < 400; ++i) {
        const QString words =
            i == 350 ? QStringLiteral("Entry %1. A needle here.") : QStringLiteral("Entry %1.");
        said(i % 2 == 0 ? maryam : yusuf, words.arg(i), timeOf(i));
    }
    relayed(bilal, QStringLiteral("Relayed 1. A needle here."), timeOf(40) + 20000);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString phrase = QStringLiteral("needle");
    const ParameterSearch parameter;
    view->startSearch(phrase, parameter);
    searched();
    QCOMPARE(found(), QStringLiteral("Entry 350."));
    view->onSearchUp(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Relayed 1."));
    QVERIFY(inTheMiddle(QStringLiteral("Relayed 1.")));
    QCOMPARE(placeOf(QStringLiteral("Relayed 1.")), placeOf(QStringLiteral("Entry 40.")) + 1);
    QVERIFY(!view->searchSteps().canGoOlder());
    view->onSearchDown(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Entry 350."));
    QVERIFY(inTheMiddle(QStringLiteral("Entry 350.")));
}

/** Up past the entries the order has read, to one the log has before them. */
void TestChatDisplayOrder::theSearchFindsAnEntryNotReadYet()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    for (int i = 0; i < 400; ++i) {
        const QString words = i == 70 || i == 350 ? QStringLiteral("Entry %1. A needle here.")
                                                  : QStringLiteral("Entry %1.");
        said(i % 2 == 0 ? maryam : yusuf, words.arg(i), timeOf(i));
    }
    relayed(bilal, QStringLiteral("Relayed 1."), timeOf(200) + 20000);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString phrase = QStringLiteral("needle");
    const ParameterSearch parameter;
    view->startSearch(phrase, parameter);
    searched();
    QCOMPARE(found(), QStringLiteral("Entry 350."));
    QCOMPARE(view->searchSteps().count, 2);
    view->onSearchUp(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Entry 70."));
    QVERIFY(inTheMiddle(QStringLiteral("Entry 70.")));
    view->onSearchUp(phrase, parameter);
    settle();
    QCOMPARE(found(), QStringLiteral("Entry 70."));
}

/**
 * Relayed from long before the lines drawn, it is not drawn at the foot; a quote of it (showEntry)
 * draws it where it stands, in the middle of the view.
 */
void TestChatDisplayOrder::aQuoteLeadsToARelayedRowAtItsPlace()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(400);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLogIdx row = relayed(bilal, QStringLiteral("Relayed 1."), timeOf(150) + 20000);
    settle();
    QCOMPARE(placeOf(QStringLiteral("Relayed 1.")), -1);
    QCOMPARE(shownEntries().back(), QStringLiteral("Entry 399."));
    QVERIFY(showsASliceOfTheOrder());

    view->showEntry(row);
    QTRY_VERIFY(lineSaying(QStringLiteral("Relayed 1.")));
    settle();
    const int relayedAt = placeOf(QStringLiteral("Relayed 1."));
    QCOMPARE(placeOf(QStringLiteral("Entry 150.")), relayedAt - 1);
    QCOMPARE(placeOf(QStringLiteral("Entry 151.")), relayedAt + 1);
    const ChatLine::Ptr line = lineSaying(QStringLiteral("Relayed 1."));
    QVERIFY(line);
    const QRect shownAt = view->viewportRectOf(*line);
    QVERIFY(qAbs(shownAt.center().y() - view->viewport()->height() / 2) <= 2);
    QVERIFY(showsASliceOfTheOrder());
    QVERIFY(marksEachDayOnce());

    // To the end of the chat (GenericChatForm::goToCurrentDate): its newest entry, not the row of
    // the greatest index.
    view->jumpToIdx(log->getNextIdx());
    settle();
    const ChatLine::Ptr newest = lineSaying(QStringLiteral("Entry 399."));
    QVERIFY(newest);
    QVERIFY(view->viewport()->rect().intersects(view->viewportRectOf(*newest)));
    QVERIFY(showsASliceOfTheOrder());
}

/**
 * Rows relayed long ago stand in the history by their row after the newer ones: a transcript
 * opened after a restart shows them at their time; the pages before and after come whole, none
 * twice, each day under its mark, up to the first entry, one relayed from before all the others,
 * and back down to the last. 401 entries: the top of the lines drawn comes to the second place
 * of all on the way up.
 */
void TestChatDisplayOrder::thePagesComeInTheirOrderWholeAfterARestart()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    // Over twelve days, 37 minutes apart, from twelve days ago.
    const qint64 start =
        QDateTime(QDate::currentDate().addDays(-12), QTime(0, 0)).toMSecsSinceEpoch() + 7 * hour;
    const auto at = [start](int i) { return start + i * 37 * minute; };
    for (int i = 0; i < 396; ++i) {
        said(i % 3 == 0 ? maryam : (i % 3 == 1 ? yusuf : bilal), QStringLiteral("Entry %1.").arg(i),
             at(i));
    }
    relayed(bilal, QStringLiteral("Relayed 1."), at(150) + 5 * minute);
    relayed(maryam, QStringLiteral("Relayed 2."), at(380) + 5 * minute);
    relayed(yusuf, QStringLiteral("Relayed 3."), at(10) + 5 * minute);
    relayed(yusuf, QStringLiteral("Relayed 4."), at(394) + 5 * minute);
    relayed(maryam, QStringLiteral("Relayed 5."), at(0) - hour);
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const std::vector<QString> order = byTime();
    QCOMPARE(order.front(), QStringLiteral("Relayed 5."));
    QVERIFY(showsASliceOfTheOrder());
    QVERIFY(marksEachDayOnce());
    QCOMPARE(shownEntries().back(), order.back());
    QCOMPARE(placeOf(QStringLiteral("Relayed 4.")), placeOf(QStringLiteral("Entry 394.")) + 1);

    // Up the pages to the first entry, a page (ChatWidget::windowChunkSize) of places in the order
    // at a time from the top drawn, whatever the rows there.
    const auto placeInOrder = [&order](const QString& name) {
        return static_cast<int>(std::find(order.begin(), order.end(), name) - order.begin());
    };
    for (int page = 0; page < 12 && shownEntries().front() != order.front(); ++page) {
        const QString top = shownEntries().front();
        scrollTo(view->verticalScrollBar()->minimum());
        QVERIFY2(shownEntries().front() != top, "The page before did not come");
        QCOMPARE(placeInOrder(shownEntries().front()), std::max(0, placeInOrder(top) - 100));
        QVERIFY(showsASliceOfTheOrder());
        QVERIFY(marksEachDayOnce());
    }
    QCOMPARE(shownEntries().front(), order.front());
    QCOMPARE(placeOf(QStringLiteral("Relayed 3.")), placeOf(QStringLiteral("Entry 10.")) + 1);

    // And down to the last.
    for (int page = 0; page < 12 && shownEntries().back() != order.back(); ++page) {
        const QString bottom = shownEntries().back();
        scrollTo(view->verticalScrollBar()->maximum());
        QVERIFY2(shownEntries().back() != bottom, "The page after did not come");
        QVERIFY(showsASliceOfTheOrder());
        QVERIFY(marksEachDayOnce());
        // The window keeps 300 entries drawn (ChatWidget::maxWindowSize), one fewer at the end of
        // the chat: the lines that went at the top are those before it, no more.
        const std::vector<QString> drawn = shownEntries();
        QVERIFY2(drawn.size() == 300 || (drawn.back() == order.back() && drawn.size() == 299),
                 qPrintable(QStringLiteral("%1 entries drawn").arg(drawn.size())));
    }
    QCOMPARE(shownEntries().back(), order.back());
}

/**
 * With one person the entries stand as they came: one sent again with its old time (the outbox)
 * stands at the end.
 */
void TestChatDisplayOrder::aChatWithOnePersonKeepsTheOrderItCameIn()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(30);
    said(maryam, QStringLiteral("Relayed 1."), timeOf(10) + 20000);
    open(ChatWidget::Kind::Person);
    if (QTest::currentTestFailed()) {
        return;
    }
    said(maryam, QStringLiteral("Relayed 2."), timeOf(12) + 20000);
    settle();
    const std::vector<QString> names = shownEntries();
    QCOMPARE(names.size(), size_t{32});
    for (int i = 0; i < 30; ++i) {
        QCOMPARE(names[static_cast<size_t>(i)], QStringLiteral("Entry %1.").arg(i));
    }
    QCOMPARE(names[30], QStringLiteral("Relayed 1."));
    QCOMPARE(names[31], QStringLiteral("Relayed 2."));
}

void TestChatDisplayOrder::anEntryMissedKeepsNoneAfterItAway_data()
{
    QTest::addColumn<bool>("person");
    QTest::newRow("a chat with one person") << true;
    QTest::newRow("a group") << false;
}

/**
 * Inbox #67: an entry the view did not draw as it came keeps none of those after it away. They were
 * drawn only after a line drawn just before them, so one missed entry left every later one out of
 * the view, ours too, until the chat was cleared. Now what comes after the lines drawn, while they
 * reach the end of the chat, is drawn with whatever the view missed before it.
 */
void TestChatDisplayOrder::anEntryMissedKeepsNoneAfterItAway()
{
    QFETCH(bool, person);
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill(30);
    open(person ? ChatWidget::Kind::Person : ChatWidget::Kind::Group);
    if (QTest::currentTestFailed()) {
        return;
    }
    const auto showsAllUpTo = [this](int last) {
        const std::vector<QString> names = shownEntries();
        QCOMPARE(names.size(), static_cast<size_t>(last + 1));
        for (int i = 0; i <= last; ++i) {
            QCOMPARE(names[static_cast<size_t>(i)], QStringLiteral("Entry %1.").arg(i));
        }
    };
    {
        // The log takes an entry and tells the view nothing of it.
        const QSignalBlocker quiet(log.get());
        comes(30, 1);
    }
    comes(31, 3);
    settle();
    showsAllUpTo(33);
    if (QTest::currentTestFailed()) {
        return;
    }
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());

    // What we send after another miss shows too, at the foot.
    {
        const QSignalBlocker quiet(log.get());
        comes(34, 1);
    }
    said(core->getSelfPublicKey(), QStringLiteral("Entry 35."),
         QDateTime::currentMSecsSinceEpoch());
    settle();
    showsAllUpTo(35);
    if (QTest::currentTestFailed()) {
        return;
    }
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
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
    TestChatDisplayOrder test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatdisplayorder_test.moc"
