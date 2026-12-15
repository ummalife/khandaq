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

// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md): the search of a conversation on the desktop, its bar and its transcript
// wired as a chat form wires them (GenericChatForm): the conversation stays whole; a step goes from one message found
// to the next, the newest first, standing still at either end; the counter "%1 of %2" counts every message found and
// Nothing found says there is none; a file is found by its name, a line of the service never; the places of the query
// stand out in every message drawn that it finds; white space alone looks for nothing; what comes while the search is
// open is counted; the desktop's own options find by its own rule; closing the bar ends the search.

#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatsearchstepper.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/text.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/searchform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QLabel>
#include <QLineEdit>
#include <QPushButton>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <algorithm>
#include <memory>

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
    bool askQuestion(const QString&, const QString&, const QString&, const QString&, bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

constexpr qint64 minute = 60000LL;
} // namespace

class TestChatSearch : public QObject
{
    Q_OBJECT
public:
    explicit TestChatSearch(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void init();
    void cleanup();

    void aStepIsAMessageTheNewestFirst();
    void nothingFoundAndNothingTyped();
    void whatComesWhileItIsOpenIsCounted();
    void theDesktopsOwnOptionsFindByItsOwnRule();
    void theFirstStepGoesWhereTheDesktopsPeriodSays();
    void closingTheBarEndsTheSearch();

private:
    /** Entries 0 to 119 a minute apart; needles in 30 (twice), 70, a file at 90 and a line of the service at 100. */
    void fill();
    void open(ChatWidget::Kind kind = ChatWidget::Kind::Person);
    void settle();
    /** What the person types into the field of the bar. */
    void type(const QString& words);
    /** Waits until the query is looked for, and the transcript is still. */
    void looked();
    void press(const char* button);
    QString counter() const;
    bool counterShown() const;
    /** The entry the search stands at; -1 for none. */
    int standsAt() const;
    /** The words of the entry at idx as drawn: its text, or null. */
    Text* wordsOf(int idx) const;
    /** The places that stand out in the words of the entry at idx, as drawn; none when it is not drawn. */
    QVector<QPair<int, int>> placesIn(int idx) const;
    /** How many of the lines drawn have places of the search standing out. */
    int linesMarked() const;
    /** Whether the line of the entry at idx stands in the middle of the view. */
    bool inTheMiddle(int idx) const;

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
    SearchForm* bar = nullptr;
    ChatWidget* view = nullptr;
    const ToxPk maryam = keyOf(0x22);
    const ToxPk yusuf = keyOf(0x33);
};

void TestChatSearch::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made only when that file
    // lies in the home of the test.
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

void TestChatSearch::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatSearch::init()
{
    if (core) {
        log.reset(new SessionChatLog(*core, friendList, groupList));
    }
}

void TestChatSearch::cleanup()
{
    view = nullptr;
    bar = nullptr;
    host.reset();
    log.reset();
}

void TestChatSearch::fill()
{
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - 200 * minute;
    for (int i = 0; i < 120; ++i) {
        const qint64 timeMs = start + i * minute;
        if (i == 90) {
            ToxFile file(1, 0, QStringLiteral("needle-notes.txt"), home + QStringLiteral("/needle-notes.txt"), 10,
                         ToxFile::RECEIVING);
            file.resumeFileId = QByteArray(32, 'n');
            file.status = ToxFile::INITIALIZING;
            log->onFileUpdated(maryam, file);
            continue;
        }
        if (i == 100) {
            // "A needle man is now known as Bilal": a line of the service, never found.
            SystemMessage line;
            line.messageType = SystemMessageType::peerNameChanged;
            line.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
            line.args = {QStringLiteral("A needle man"), QStringLiteral("Bilal"), QString(), QString()};
            log->addSystemMessage(line);
            continue;
        }
        Message message;
        message.isAction = false;
        message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
        message.content = i == 30   ? QStringLiteral("Entry 30. A needle and a NEEDLE.")
                          : i == 70 ? QStringLiteral("Entry 70. One needle.")
                                    : QStringLiteral("Entry %1.").arg(i);
        log->onMessageReceived(i % 2 == 0 ? maryam : yusuf, message);
    }
}

void TestChatSearch::open(ChatWidget::Kind kind)
{
    host.reset(new QWidget());
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    bar = new SearchForm(*settings, style, host.get());
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages, host.get(), kind);
    layout->addWidget(bar);
    layout->addWidget(view);
    // As GenericChatForm wires them.
    connect(bar, &SearchForm::searchInBegin, view, &ChatWidget::startSearch);
    connect(bar, &SearchForm::searchUp, view, &ChatWidget::onSearchUp);
    connect(bar, &SearchForm::searchDown, view, &ChatWidget::onSearchDown);
    connect(bar, &SearchForm::visibleChanged, view, [this] {
        if (bar->isHidden()) {
            view->removeSearchPhrase();
        }
    });
    connect(view, &ChatWidget::messageNotFoundShow, bar, &SearchForm::showMessageNotFound);
    connect(view, &ChatWidget::searchStepsChanged, bar, [this] { bar->showSteps(view->searchSteps()); });
    host->resize(560, 520);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatSearch::settle()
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

void TestChatSearch::type(const QString& words)
{
    auto* const field = bar->findChild<QLineEdit*>();
    QVERIFY(field);
    field->setText(words);
}

void TestChatSearch::looked()
{
    QTRY_VERIFY_WITH_TIMEOUT(!view->searchSteps().looking, 5000);
    settle();
}

void TestChatSearch::press(const char* button)
{
    auto* const pressed = bar->findChild<QPushButton*>(QString::fromLatin1(button));
    QVERIFY(pressed);
    QVERIFY(pressed->isEnabled());
    QTest::mouseClick(pressed, Qt::LeftButton);
    settle();
}

QString TestChatSearch::counter() const
{
    const auto* const label = bar->findChild<QLabel*>(QStringLiteral("searchCounter"));
    return label && label->isVisibleTo(host.get()) ? label->text() : QString();
}

bool TestChatSearch::counterShown() const
{
    const auto* const label = bar->findChild<QLabel*>(QStringLiteral("searchCounter"));
    return label && label->isVisibleTo(host.get());
}

int TestChatSearch::standsAt() const
{
    ChatLogIdx idx{0};
    return view->searchStandsAt(&idx) ? static_cast<int>(idx.get()) : -1;
}

Text* TestChatSearch::wordsOf(int idx) const
{
    const ChatLogItem& item = log->at(ChatLogIdx(static_cast<size_t>(idx)));
    if (item.getContentType() != ChatLogItem::ContentType::message) {
        return nullptr;
    }
    const QString words = item.getContentAsMessage().message.content;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        auto* const text = line ? qobject_cast<Text*>(line->getContent(1)) : nullptr;
        if (text && text->getText() == words) {
            return text;
        }
    }
    return nullptr;
}

QVector<QPair<int, int>> TestChatSearch::placesIn(int idx) const
{
    const Text* const text = wordsOf(idx);
    return text ? text->searchPlaces() : QVector<QPair<int, int>>();
}

int TestChatSearch::linesMarked() const
{
    int marked = 0;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        const auto* const text = line ? qobject_cast<Text*>(line->getContent(1)) : nullptr;
        if (text && !text->searchPlaces().isEmpty()) {
            ++marked;
        }
    }
    return marked;
}

bool TestChatSearch::inTheMiddle(int idx) const
{
    const Text* const text = wordsOf(idx);
    if (!text) {
        return false;
    }
    const QPointF middle = text->mapToScene(text->boundingRect().center());
    const int y = view->mapFromScene(middle).y();
    return std::abs(y - view->viewport()->height() / 2) < view->viewport()->height() / 4;
}

/**
 * Up from the newest: the file by its name, the message of one needle, the message of two in one step with both
 * standing out; up stands still at the oldest, down comes back and stands still at the newest. Each brought to the
 * middle, the conversation whole; the line of the service never.
 */
void TestChatSearch::aStepIsAMessageTheNewestFirst()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill();
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const auto counterOf = [](int place, int count) { return AirStrings::chatSearchCounterText(place, count); };
    type(QStringLiteral("Needle"));
    // Nothing is said while the typing rests and the conversation is looked through.
    QVERIFY(view->searchSteps().looking);
    QVERIFY(!counterShown());
    looked();
    QCOMPARE(view->searchSteps().count, 3);
    QCOMPARE(counter(), counterOf(1, 3));
    QCOMPARE(standsAt(), 90);
    // Every entry of the conversation is still there, the found ones and the rest.
    QVERIFY(view->spokenLines().size() > 40);

    press("searchUpButton");
    QCOMPARE(counter(), counterOf(2, 3));
    QCOMPARE(standsAt(), 70);
    QVERIFY(inTheMiddle(70));
    QCOMPARE(placesIn(70), (QVector<QPair<int, int>>{{14, 6}}));

    press("searchUpButton");
    QCOMPARE(counter(), counterOf(3, 3));
    QCOMPARE(standsAt(), 30);
    QVERIFY(inTheMiddle(30));
    // One step for the message, both of its places standing out.
    QCOMPARE(placesIn(30), (QVector<QPair<int, int>>{{12, 6}, {25, 6}}));
    auto* const up = bar->findChild<QPushButton*>(QStringLiteral("searchUpButton"));
    QVERIFY(up && !up->isEnabled());
    // Enter, as up, at the oldest: it stands still.
    QTest::keyClick(bar->findChild<QLineEdit*>(), Qt::Key_Return);
    settle();
    QCOMPARE(counter(), counterOf(3, 3));
    QCOMPARE(standsAt(), 30);

    press("searchDownButton");
    QCOMPARE(counter(), counterOf(2, 3));
    QCOMPARE(standsAt(), 70);
    press("searchDownButton");
    QCOMPARE(counter(), counterOf(1, 3));
    QCOMPARE(standsAt(), 90);
    auto* const down = bar->findChild<QPushButton*>(QStringLiteral("searchDownButton"));
    QVERIFY(down && !down->isEnabled());
}

/** Nothing found says so in place of the counter; white space alone, or nothing, says nothing and marks nothing. */
void TestChatSearch::nothingFoundAndNothingTyped()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill();
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const int valueBefore = view->verticalScrollBar()->value();
    type(QStringLiteral("zzqxj"));
    looked();
    QCOMPARE(counter(), AirStrings::text(AirStrings::Text::EmptyNoMatchTitle));
    QCOMPARE(standsAt(), -1);
    QVERIFY(!bar->findChild<QPushButton*>(QStringLiteral("searchUpButton"))->isEnabled());
    QVERIFY(!bar->findChild<QPushButton*>(QStringLiteral("searchDownButton"))->isEnabled());
    QCOMPARE(view->verticalScrollBar()->value(), valueBefore);

    // The service line says "A needle man ..." and no message does: Nothing found.
    type(QStringLiteral("needle man"));
    looked();
    QCOMPARE(counter(), AirStrings::text(AirStrings::Text::EmptyNoMatchTitle));

    type(QStringLiteral("ENTRY 11"));
    looked();
    QCOMPARE(standsAt(), 119);
    QVERIFY(linesMarked() > 0);
    // Unicode's white space alone, a no-break and an ideographic space among it: nothing at all.
    type(QStringLiteral("  　 "));
    QVERIFY(!view->searchSteps().hasQuery);
    QTest::qWait(ChatSearchStepper::typingRestMs * 2);
    settle();
    QVERIFY(!counterShown());
    QCOMPARE(standsAt(), -1);
    QCOMPARE(linesMarked(), 0);
}

/** A message that comes while the search is open is counted and stands out; the steps stay where they stood. */
void TestChatSearch::whatComesWhileItIsOpenIsCounted()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill();
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    type(QStringLiteral("needle"));
    looked();
    press("searchUpButton");
    QCOMPARE(standsAt(), 70);
    Message message;
    message.isAction = false;
    message.timestamp = QDateTime::currentDateTime();
    message.content = QStringLiteral("A needle just now.");
    log->onMessageReceived(yusuf, message);
    QTRY_COMPARE_WITH_TIMEOUT(view->searchSteps().count, 4, 5000);
    settle();
    QCOMPARE(counter(), AirStrings::chatSearchCounterText(3, 4));
    QCOMPARE(standsAt(), 70);
}

/** With the case matched, the desktop finds by its own rule: the match stands out, and no counter is said. */
void TestChatSearch::theDesktopsOwnOptionsFindByItsOwnRule()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill();
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    ParameterSearch matchCase;
    matchCase.filter = FilterSearch::Register;
    view->startSearch(QStringLiteral("NEEDLE"), matchCase);
    settle();
    QVERIFY(!view->searchSteps().hasQuery);
    QVERIFY(!counterShown());
    // Only the capitals of entry 30, its second place.
    QCOMPARE(placesIn(30), (QVector<QPair<int, int>>{{25, 6}}));
    QCOMPARE(linesMarked(), 1);
}

/**
 * The desktop's own period (its settings, not the contract's) says where the first step goes: the oldest from the first,
 * the oldest on the date or after it, the newest before it; the newest when none is after the date, the oldest when
 * none is before it. The steps and the counter go as ever from there.
 */
void TestChatSearch::theFirstStepGoesWhereTheDesktopsPeriodSays()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill();
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const auto firstStep = [this](PeriodSearch period, const QDate& date) {
        ParameterSearch parameter;
        parameter.period = period;
        parameter.date = date;
        view->startSearch(QStringLiteral("needle"), parameter);
        looked();
        return standsAt();
    };
    const QDate today = QDate::currentDate();
    QCOMPARE(firstStep(PeriodSearch::WithTheFirst, QDate()), 30);
    QCOMPARE(counter(), AirStrings::chatSearchCounterText(3, 3));
    QCOMPARE(firstStep(PeriodSearch::WithTheEnd, QDate()), 90);
    QCOMPARE(firstStep(PeriodSearch::AfterDate, today.addDays(-1)), 30);
    QCOMPARE(firstStep(PeriodSearch::AfterDate, today.addDays(1)), 90);
    QCOMPARE(firstStep(PeriodSearch::BeforeDate, today.addDays(1)), 90);
    QCOMPARE(firstStep(PeriodSearch::BeforeDate, QDate(2000, 1, 1)), 30);
    // Down from the oldest, as from any step.
    view->onSearchDown(QStringLiteral("needle"), ParameterSearch());
    settle();
    QCOMPARE(standsAt(), 70);
    QCOMPARE(counter(), AirStrings::chatSearchCounterText(2, 3));
}

/** The bar closed: nothing stands out any more, and nothing is looked for. */
void TestChatSearch::closingTheBarEndsTheSearch()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    fill();
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    bar->show();
    type(QStringLiteral("needle"));
    looked();
    QVERIFY(linesMarked() > 0);
    press("searchHideButton");
    QVERIFY(bar->isHidden());
    QVERIFY(!view->searchSteps().hasQuery);
    QCOMPARE(standsAt(), -1);
    QCOMPARE(linesMarked(), 0);
    // A message that comes now is looked through by nothing.
    Message message;
    message.isAction = false;
    message.timestamp = QDateTime::currentDateTime();
    message.content = QStringLiteral("A needle after it closed.");
    log->onMessageReceived(yusuf, message);
    QTest::qWait(ChatSearchStepper::typingRestMs * 2);
    settle();
    QCOMPARE(linesMarked(), 0);
}

int main(int argc, char* argv[])
{
    // The transcript needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The transcript needs a Settings, which reads and writes the settings of the home folder: the test gets a home of
    // its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestChatSearch test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatsearch_test.moc"
