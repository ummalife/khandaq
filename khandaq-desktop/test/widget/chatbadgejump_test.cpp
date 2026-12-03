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

// KHANDAQ (task 19 B, 03.12.2026): the transcript and the marks of the chat list
// (docs/DESIGN-chatlist-badges.md): an entry with a mark that stands seen on the screen leaves the
// book (§1), and the round buttons over the foot go to the first unread mention and the first
// message with new reactions, count down, offer Mark all as read and hide in Select (§5); a chat
// opened with nothing unread stands at its first mark (§4).

#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/chatbadgebook.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/model/air/airmodel.h"
#include "src/widget/air/airlistview.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QAbstractButton>
#include <QAction>
#include <QApplication>
#include <QContextMenuEvent>
#include <QDir>
#include <QElapsedTimer>
#include <QMenu>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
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

Message textAt(const QString& content, qint64 timeMs)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    return message;
}

const QString chatKey = QStringLiteral("CHAT");
constexpr qint64 t0 = 1790000000000LL;

} // namespace

class TestChatBadgeJump : public QObject
{
    Q_OBJECT
public:
    explicit TestChatBadgeJump(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void cleanup();
    void anEntrySeenOnTheScreenLeavesTheBookAndOneAboveStays();
    void aConversationNotInFrontSeesNothing();
    void theButtonsGoToTheFirstOfTheirKindAndCountDown();
    void theReactionButtonStandsOverTheAtButtonAndBothHideInSelect();
    void markAllReadTakesItsKindAlone();
    void aChatOpenedWithNothingUnreadStandsAtItsFirstMention();
    void aMarkWhoseMessageIsGoneLeavesTheButton();
    void screenshots();
    void rowScreenshots();

private:
    /** 110 entries, the person's and ours by turns, a minute apart; the transcript at its foot. */
    void open(Qt::LayoutDirection direction = Qt::LeftToRight);
    /** The key of the entry at i in the book (ChatBadgeBook::entryKeyOf). */
    QString keyAt(int i) const;
    static qint64 timeOf(int i);
    ChatLine::Ptr lineOf(int i) const;
    bool centred(int i) const;
    void reactTo(int i, const QString& emoji);
    void mention(int i);
    QAbstractButton* button(Air::BadgeKind kind) const;
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();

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
    std::unique_ptr<ChatBadgeBook> book;
    const ToxPk person = keyOf(0x22);
    uint32_t nextDispatch = 0;
};

void TestChatBadgeJump::initTestCase()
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

void TestChatBadgeJump::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatBadgeJump::cleanup()
{
    view = nullptr;
    host.reset();
    book.reset();
    log.reset();
    nextDispatch = 0;
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

qint64 TestChatBadgeJump::timeOf(int i)
{
    return t0 + i * 60000LL;
}

void TestChatBadgeJump::open(Qt::LayoutDirection direction)
{
    view = nullptr;
    host.reset();
    QGuiApplication::setLayoutDirection(direction);
    log.reset(new SessionChatLog(*core, friendList, groupList));
    for (int i = 0; i < 110; ++i) {
        const QString words = QStringLiteral("Words of entry %1.").arg(i);
        if (i % 2 == 0) {
            log->onMessageReceived(person, textAt(words, timeOf(i)));
        } else {
            const DispatchedMessageId id(nextDispatch++);
            log->onMessageSent(id, textAt(words, timeOf(i)));
            log->onMessageComplete(id);
        }
    }
    // In memory: the book of a profile without its history.
    book.reset(new ChatBadgeBook(nullptr));
    host.reset(new QWidget());
    host->setLayoutDirection(direction);
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), ChatWidget::Kind::Person);
    layout->addWidget(view);
    view->setBadges(book.get(), chatKey);
    host->resize(560, 480);
    host->show();
    QApplication::setActiveWindow(host.get());
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

QString TestChatBadgeJump::keyAt(int i) const
{
    return ChatBadgeBook::entryKeyOf(chatKey, log->at(ChatLogIdx(static_cast<size_t>(i))));
}

ChatLine::Ptr TestChatBadgeJump::lineOf(int i) const
{
    const QString words = QStringLiteral("Words of entry %1.").arg(i);
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (body && body->getSpokenText().contains(words)) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

bool TestChatBadgeJump::centred(int i) const
{
    const ChatLine::Ptr line = lineOf(i);
    if (!line) {
        return false;
    }
    const QRect shown = view->viewportRectOf(*line);
    return qAbs(shown.center().y() - view->viewport()->height() / 2) <= 2;
}

void TestChatBadgeJump::reactTo(int i, const QString& emoji)
{
    book->setReaction(chatKey, keyAt(i), timeOf(i), QStringLiteral("maryam"), emoji);
}

void TestChatBadgeJump::mention(int i)
{
    book->addMention(chatKey, keyAt(i), timeOf(i), QStringLiteral("maryam"));
}

QAbstractButton* TestChatBadgeJump::button(Air::BadgeKind kind) const
{
    return view ? view->badgeButton(kind) : nullptr;
}

void TestChatBadgeJump::settle()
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

/**
 * §1, §8: the newest message of ours, on the screen at the foot, takes its reaction off within
 * the delay; one at the top of the chat, not on the screen, keeps its own.
 */
void TestChatBadgeJump::anEntrySeenOnTheScreenLeavesTheBookAndOneAboveStays()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    reactTo(109, QStringLiteral("❤️"));
    reactTo(1, QStringLiteral("👍"));
    QCOMPARE(book->summary(chatKey).reactions, 2);
    QTRY_VERIFY_WITH_TIMEOUT(!book->holds(chatKey, keyAt(109)), 3 * ChatWidget::badgeSeenDelayMs);
    QTest::qWait(2 * ChatWidget::badgeSeenDelayMs);
    QVERIFY(book->holds(chatKey, keyAt(1)));
    QCOMPARE(book->summary(chatKey).reactions, 1);
    QCOMPARE(book->summary(chatKey).emoji, QStringLiteral("👍"));
}

/** §1: a window not in front sees nothing; once it is, what stands on the screen is seen. */
void TestChatBadgeJump::aConversationNotInFrontSeesNothing()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QWidget other;
    other.resize(200, 200);
    other.show();
    QApplication::setActiveWindow(&other);
    QTRY_VERIFY(!host->isActiveWindow());
    reactTo(109, QStringLiteral("❤️"));
    QTest::qWait(3 * ChatWidget::badgeSeenDelayMs);
    QVERIFY(book->holds(chatKey, keyAt(109)));
    // In front but covered whole, as macOS tells it (noteExposure), it stays too.
    view->noteExposure(false);
    QApplication::setActiveWindow(host.get());
    QTRY_VERIFY(host->isActiveWindow());
    QTest::qWait(3 * ChatWidget::badgeSeenDelayMs);
    QVERIFY(book->holds(chatKey, keyAt(109)));
    view->noteExposure(true);
    QTRY_VERIFY_WITH_TIMEOUT(!book->holds(chatKey, keyAt(109)), 3 * ChatWidget::badgeSeenDelayMs);
}

/**
 * §5: the @ button goes to the first unread mention in the log, which is then seen and leaves the
 * count; the next press goes to the next one, and the button goes with the last.
 */
void TestChatBadgeJump::theButtonsGoToTheFirstOfTheirKindAndCountDown()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    // Newest first, as a sync may bring them: the first in the log leads all the same.
    mention(40);
    mention(10);
    QAbstractButton* const at = button(Air::BadgeKind::Mention);
    QVERIFY(at);
    QTRY_VERIFY(at->isVisible());
    QCOMPARE(at->accessibleName(), QStringLiteral("Next mention, 2"));
    at->click();
    QTRY_VERIFY(centred(10));
    QTRY_VERIFY_WITH_TIMEOUT(!book->holdsMention(chatKey, keyAt(10)),
                             3 * ChatWidget::badgeSeenDelayMs);
    QCOMPARE(at->accessibleName(), QStringLiteral("Next mention, 1"));
    QVERIFY(book->holdsMention(chatKey, keyAt(40)));
    at->click();
    QTRY_VERIFY(centred(40));
    QTRY_VERIFY_WITH_TIMEOUT(!at->isVisible(), 3 * ChatWidget::badgeSeenDelayMs);
    QVERIFY(book->summary(chatKey).isEmpty());
}

/** §5: the reaction button over the @, both at the end corner; in Select neither shows. */
void TestChatBadgeJump::theReactionButtonStandsOverTheAtButtonAndBothHideInSelect()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        open(direction);
        if (QTest::currentTestFailed()) {
            return;
        }
        mention(10);
        reactTo(21, QStringLiteral("😂"));
        QAbstractButton* const at = button(Air::BadgeKind::Mention);
        QAbstractButton* const reaction = button(Air::BadgeKind::Reaction);
        QTRY_VERIFY(at->isVisible() && reaction->isVisible());
        QVERIFY(reaction->geometry().bottom() < at->geometry().top());
        // The view stood at its end and stays there, its newest entry above them.
        QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
        QVERIFY(view->verticalScrollBar()->maximum() > 0);
        const QRect area = view->viewport()->rect();
        if (direction == Qt::LeftToRight) {
            QVERIFY(at->geometry().center().x() > area.center().x());
        } else {
            QVERIFY(at->geometry().center().x() < area.center().x());
        }
        QVERIFY(at->geometry().bottom() <= area.bottom());
        QCOMPARE(reaction->accessibleName(), QStringLiteral("Next reaction, 1"));

        view->showChoice(true, {});
        QVERIFY(!at->isVisible() && !reaction->isVisible());
        view->showChoice(false, {});
        QVERIFY(at->isVisible() && reaction->isVisible());
        cleanup();
    }
}

/** §5, decision D4: Mark all as read in the menu of a button takes that kind, and only it. */
void TestChatBadgeJump::markAllReadTakesItsKindAlone()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    mention(10);
    reactTo(21, QStringLiteral("😂"));
    reactTo(31, QStringLiteral("👍"));
    QAbstractButton* const reaction = button(Air::BadgeKind::Reaction);
    QTRY_VERIFY(reaction->isVisible());
    QContextMenuEvent menuEvent(QContextMenuEvent::Mouse, reaction->rect().center(),
                                reaction->mapToGlobal(reaction->rect().center()));
    QApplication::sendEvent(reaction, &menuEvent);
    QMenu* const menu = view->findChild<QMenu*>(QStringLiteral("badgeMenu"));
    QVERIFY(menu);
    QCOMPARE(menu->actions().size(), 1);
    QCOMPARE(menu->actions().first()->text(), QStringLiteral("Mark all as read"));
    menu->actions().first()->trigger();
    menu->close();
    QCOMPARE(book->summary(chatKey).reactions, 0);
    QCOMPARE(book->summary(chatKey).mentions, 1);
    QTRY_VERIFY(!reaction->isVisible());
    QVERIFY(button(Air::BadgeKind::Mention)->isVisible());
}

/** §4: with nothing unread, the chat stands at its first unread mention, before any reaction. */
void TestChatBadgeJump::aChatOpenedWithNothingUnreadStandsAtItsFirstMention()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    reactTo(5, QStringLiteral("❤️"));
    mention(30);
    QVERIFY(view->showFirstBadge());
    QTRY_VERIFY(centred(30));
    QTRY_VERIFY_WITH_TIMEOUT(!book->holdsMention(chatKey, keyAt(30)),
                             3 * ChatWidget::badgeSeenDelayMs);
    QVERIFY(view->showFirstBadge());
    QTRY_VERIFY(centred(5));
}

/** A mark of a message the log no longer has goes as the button is pressed, and the button too. */
void TestChatBadgeJump::aMarkWhoseMessageIsGoneLeavesTheButton()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    book->addMention(chatKey, QStringLiteral("NOWHERE"), timeOf(3) + 7, QStringLiteral("maryam"));
    QAbstractButton* const at = button(Air::BadgeKind::Mention);
    QTRY_VERIFY(at->isVisible());
    at->click();
    QVERIFY(book->summary(chatKey).isEmpty());
    QTRY_VERIFY(!at->isVisible());
}

/**
 * The two buttons over the foot of the transcript, in both themes and both directions; drawn into
 * the folder KHANDAQ_TRANSCRIPT_SHOTS names.
 */
void TestChatBadgeJump::screenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TRANSCRIPT_SHOTS names no folder for the pictures");
    }
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    QVERIFY(QDir().mkpath(folder));
    for (const bool dark : {false, true}) {
        for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            open(direction);
            if (QTest::currentTestFailed()) {
                return;
            }
            mention(10);
            mention(12);
            reactTo(21, QStringLiteral("😂"));
            QTRY_VERIFY(button(Air::BadgeKind::Reaction)->isVisible());
            settle();
            const QString name =
                QStringLiteral("chatlist-badges-buttons-%1-%2.png")
                    .arg(direction == Qt::RightToLeft ? QStringLiteral("rtl")
                                                      : QStringLiteral("ltr"))
                    .arg(dark ? QStringLiteral("dark") : QStringLiteral("light"));
            const QString path = QDir(folder).filePath(name);
            QVERIFY2(host->grab().toImage().save(path), qPrintable(path));
            cleanup();
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
}

/**
 * The rows of the chat list with the marks (§3), and as the list drew the same chats before them,
 * when a new reaction showed nothing and the pin stood beside an unread mention; in both themes and
 * both directions, into the folder KHANDAQ_TRANSCRIPT_SHOTS names.
 */
void TestChatBadgeJump::rowScreenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TRANSCRIPT_SHOTS names no folder for the pictures");
    }
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    QVERIFY(QDir().mkpath(folder));
    const auto row = [](const QString& id, const QString& title, const QString& preview,
                        qint64 activity) {
        Air::Entry entry;
        entry.id = id;
        entry.title = title;
        entry.preview = preview;
        entry.reach = Air::Reach::direct();
        entry.activity = activity;
        entry.timeText = QStringLiteral("12:05");
        entry.tone = static_cast<int>(activity % 6);
        return entry;
    };
    for (const bool after : {false, true}) {
        for (const bool dark : {false, true}) {
            for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
                settings->setThemeMode(dark ? Settings::ThemeMode::Dark
                                            : Settings::ThemeMode::Light);
                const bool rightToLeft = direction == Qt::RightToLeft;
                Air::Entry reacted = row(QStringLiteral("f:1"), rightToLeft
                                                                    ? QStringLiteral("مريم")
                                                                    : QStringLiteral("Maryam"),
                                         QStringLiteral("See you at six"), 9000);
                Air::Entry mentioned =
                    row(QStringLiteral("g:2"), QStringLiteral("Book club"),
                        QStringLiteral("Yusuf: @Isa what do you think?"), 8000);
                mentioned.kind = Air::EntryKind::Group;
                mentioned.unreadCount = 12;
                mentioned.mentioned = true;
                Air::Entry both = row(QStringLiteral("g:3"), QStringLiteral("Family"),
                                      QStringLiteral("Amina: Thank you!"), 7000);
                both.kind = Air::EntryKind::Group;
                both.unreadCount = 140;
                both.mentioned = true;
                both.transitCount = 1;
                Air::Entry pinned = row(QStringLiteral("f:4"), QStringLiteral("Omar Haddad"),
                                        QStringLiteral("Fine"), 6000);
                pinned.pinned = true;
                pinned.pinIndex = 0;
                Air::Entry quiet = row(QStringLiteral("f:5"), QStringLiteral("Aisha"),
                                       QStringLiteral("Good night"), 5000);
                quiet.pinned = true;
                quiet.pinIndex = 1;
                if (after) {
                    reacted.reactionCount = 1;
                    reacted.reactionEmoji = QStringLiteral("❤️");
                    mentioned.mentionCount = 1;
                    both.mentionCount = 3;
                    both.reactionCount = 2;
                    both.reactionEmoji = QStringLiteral("😂");
                    pinned.reactionCount = 1;
                    pinned.reactionEmoji = QStringLiteral("👍");
                }
                AirListView list;
                list.setLayoutDirection(direction);
                list.resize(360, 420);
                list.setSnapshot(Air::build({reacted, mentioned, both, pinned, quiet}, {}, {},
                                            Air::Filter::All, QString()),
                                 QString());
                list.show();
                QVERIFY(QTest::qWaitForWindowExposed(&list));
                QTest::qWait(1500);
                const QString name =
                    QStringLiteral("chatlist-badges-rows-%1-%2-%3.png")
                        .arg(after ? QStringLiteral("after") : QStringLiteral("before"))
                        .arg(rightToLeft ? QStringLiteral("rtl") : QStringLiteral("ltr"))
                        .arg(dark ? QStringLiteral("dark") : QStringLiteral("light"));
                const QString path = QDir(folder).filePath(name);
                QVERIFY2(list.grab().toImage().save(path), qPrintable(path));
            }
        }
    }
    settings->setThemeMode(Settings::ThemeMode::Light);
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
    TestChatBadgeJump test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatbadgejump_test.moc"
