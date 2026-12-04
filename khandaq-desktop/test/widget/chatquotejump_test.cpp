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

// KHANDAQ (28.11.2026, owner item 2 and inbox #46): a click on the quote over a reply finds the
// message it quotes, as the phones find it (Air::findReplyTarget), brings it to the middle of the
// transcript and lights it; a quote of a message the chat does not hold says so. KHANDAQ
// (28.11.2026, inbox #10): the quote of a message deleted here says so and leads nowhere.

#include "src/chatlog/airbubbleitem.h"
#include "src/chatlog/chatline.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/icoreidhandler.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airreplytarget.h"
#include "src/model/friend.h"
#include "src/model/sessionchatlog.h"
#include "src/model/systemmessage.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airaccessible.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QAbstractButton>
#include <QAccessible>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QGraphicsScene>
#include <QMouseEvent>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTranslator>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <algorithm>
#include <memory>
#include <tuple>

namespace {
ToxPk keyOf(uint8_t fill)
{
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), fill);
    return ToxPk(bytes);
}

/** Our key in the logs that need no core. */
class SelfIds : public ICoreIdHandler
{
public:
    ToxId getSelfId() const override
    {
        std::terminate();
        return ToxId();
    }
    ToxPk getSelfPublicKey() const override
    {
        return keyOf(0x05);
    }
    QString getUsername() const override
    {
        return QStringLiteral("Isa");
    }
};

/**
 * KHANDAQ (29.11.2026, review): a log of the session that counts the looks whether the message a
 * quote names was deleted here: the deleted ones and the entries dated near it.
 */
class CountingChatLog : public SessionChatLog
{
public:
    using SessionChatLog::SessionChatLog;

    QVector<Air::DeletedTarget> deletedTargets() const override
    {
        ++looks;
        QVector<Air::DeletedTarget> targets = SessionChatLog::deletedTargets();
        targets += alsoDeleted;
        return targets;
    }
    void entriesDated(qint64 fromMs, qint64 toMs, const EntryFilter& keep,
                      const EntryTaker& take) const override
    {
        ++looks;
        SessionChatLog::entriesDated(fromMs, toMs, keep, take);
    }

    mutable int looks = 0;
    /** The marks of deletions it tells of as a history does, of messages it does not hold. */
    QVector<Air::DeletedTarget> alsoDeleted;
};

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

Message textAt(const QString& content, qint64 timeMs, const QByteArray& wireId)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    message.wireId = wireId;
    return message;
}

/** The head of a reply as the clients write it (Air::replyHead). */
QString headOf(qint64 localId, const QString& authorKey, qint64 timeMs, const QString& words)
{
    Air::ReplyMeta meta;
    meta.localId = localId;
    meta.authorKey = authorKey;
    meta.timeMs = timeMs;
    meta.authorName = QStringLiteral("Maryam");
    meta.words = words;
    return Air::replyHead(meta);
}

QString tail(const ToxPk& key)
{
    return Air::keyTail(key.toString());
}

/** The quote over line (AirQuote); null for a line without one. */
AirQuote* quoteIn(const ChatLine& line)
{
    for (int column = 0;; ++column) {
        ChatLineContent* const part = line.getContent(column);
        if (!part) {
            return nullptr;
        }
        if (auto* const quote = qobject_cast<AirQuote*>(part)) {
            return quote;
        }
    }
}

/** The bubbles lit in the scene line stands in (ChatLine::setLight). */
QVector<const AirBubbleItem*> lightsBy(const ChatLine& line)
{
    QVector<const AirBubbleItem*> lights;
    const ChatLineContent* const first = line.getContent(0);
    const QGraphicsScene* const scene = first ? first->scene() : nullptr;
    if (!scene) {
        return lights;
    }
    for (QGraphicsItem* const item : scene->items()) {
        const auto* const bubble = qgraphicsitem_cast<const AirBubbleItem*>(item);
        if (bubble && bubble->light() > 0) {
            lights.append(bubble);
        }
    }
    return lights;
}

/** The bubble of line while it is lit; null while it is not. */
const AirBubbleItem* lightOver(const ChatLine& line)
{
    const QRectF row = line.sceneBoundingRect().adjusted(-0.5, -0.5, 0.5, 0.5);
    for (const AirBubbleItem* const light : lightsBy(line)) {
        if (row.contains(light->box())) {
            return light;
        }
    }
    return nullptr;
}

/** How far the light of line has come, 0 to 1; 0 while it has none. */
qreal lightOf(const ChatLine::Ptr& line)
{
    const AirBubbleItem* const light = line ? lightOver(*line) : nullptr;
    return light ? light->light() : 0.0;
}

/** The colour the bubble of line draws with while it is lit; none while it is not. */
QColor litFillOf(const ChatLine::Ptr& line)
{
    const AirBubbleItem* const light = line ? lightOver(*line) : nullptr;
    return light ? light->fill() : QColor();
}

// KHANDAQ (29.11.2026, review): two months back and more, so that its 30 days after it are past
// too: a head dated past tomorrow names no message (Air::readReplyHead).
constexpr qint64 t0 = 1790000000000LL;
constexpr qint64 hour = 3600000LL;

using Kind = ChatWidget::Kind;
} // namespace

class TestChatQuoteJump : public QObject
{
    Q_OBJECT
public:
    explicit TestChatQuoteJump(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void init();
    void cleanup();

    // What the head of a reply names, read off the entries.
    void theRowsOfAChatWithOnePersonNameTheirAuthors();
    void theRowsOfAGroupNameUsByTheKeyOfTheGroup();
    void aQuoteOverTheirReplyFindsOurMessageWithAPerson();
    void aQuoteOverAMembersReplyFindsOurMessageInAGroup();
    void aQuoteOfAMessageDeletedHereSaysSo();
    void aReplyWithoutItsFooterFindsItsMessage();
    void aHeadWithoutATimeNamesNothingHere();
    void anOldMessageRelayedAfterNewOnesIsFound();
    void aLiveMessageRelayedAfterItsDayIsNotDeleted();
    void theLightComesStaysAndGoesOrStandsStill();

    // The transcript.
    void aClickOnTheQuoteBringsItsMessageToTheMiddleAndLightsIt();
    void aMessageNotDrawnIsDrawnFirstAndTheNewestStays();
    void theBarAtTheTopDrawsTheEntriesBeforeAndTheNewestStays();
    void aQuoteOfAMessageNotInTheChatSaysSo();
    void aDragAcrossTheQuoteSelectsAndGoesNowhere();
    void thePointerIsAHandOverAQuoteThatLeads();
    void aScreenReaderGoesToTheQuotedMessage();
    void aQuoteOfAMessageDeletedInTheChatTurnsAndLeadsNowhere();
    void aDeletedQuoteIsLookedUpOnceForItsLine();
    void aDeletionOfAMessageNotHeldLooksAgain();
    void aQuoteThatNamesNoTimeLeadsNowhere();

    // The way back from the message a quote led to (ChatWidget::goBack).
    void theRoundButtonGoesBackToTheReplyThenToTheEnd();
    void jumpsOneAfterAnotherComeBackInTurn();
    void aReplyAtTheFootComesBackAndTheWayBackIsDone();
    void theWayBackIsForgottenAtTheEndOnASendAndInAnotherChat();
    void aLongChatGoesBackAndDownThroughLinesNotDrawn();
    void aScreenReaderFindsTheRoundButtonAfterTheLines();
    void aJumpThatStaysAtTheEndLeavesNoWayBack();
    void theRoundButtonCoversNoEntryAtTheEnd();
    void aReplyDeletedOnTheWayBackLeavesTheWayToTheEnd();
    void theRoundButtonIsNamedInRussian();

    // KHANDAQ (inbox #123): where a chat opens again, and the button down.
    void aChatLeftAboveItsEndOpensThereAgain();
    void aPlaceWhoseMessageWentOpensAtTheOneBefore();
    void theRoundButtonGoesDownAndCountsTheNewMessagesBelow();

    // A transcript cleared of its entries (inbox #66).
    void aClearedTranscriptStaysClearedAsItsViewChangesHeight();
    void theBarAtTheTopOfAClearedTranscriptDrawsNothingFromBefore();
    void noUnreadMarkReachesBackOverTheClear();
    void aJumpToAnEntryClearedAwayBringsTheHistoryBack();
    void screenshots();

private:
    ChatLogIdx received(SessionChatLog& chat, const ToxPk& sender, const QString& text,
                        qint64 timeMs, const QByteArray& wireId = QByteArray());
    ChatLogIdx sent(SessionChatLog& chat, const QString& text, qint64 timeMs);
    /** The time of the entry at i of the chat open makes: yesterday from nine, a minute apart. */
    static qint64 timeOf(int i);
    /** The transcript of a chat with a person, its last 100 entries drawn, at its foot. */
    void open(Qt::LayoutDirection direction = Qt::LeftToRight);
    /** The transcript of log, its last 100 entries drawn, at its foot: "The newest words.". */
    void showLog(Qt::LayoutDirection direction);
    /**
     * What Clear displayed messages does to the transcript open made (GenericChatForm::
     * clearChatArea): the view goes empty and the log tells of it.
     */
    void clearAsTheMenuDoes();
    /** Whether the view draws an entry of those before the clear of clearAsTheMenuDoes. */
    bool drawsAnyClearedEntry() const;
    /** The round button over the foot of the view that goes back from a quote. */
    QAbstractButton* trailButton() const;
    /** Waits until the view lays its lines out no more: it does so on a timer. */
    void settle();
    /** The line the view draws for the entry with these words of its own, not of its quote. */
    ChatLine::Ptr lineSaying(const QString& words) const;
    /** Where the quote over line stands, in the coordinates of the viewport. */
    QPoint quotePoint(const ChatLine& line) const;
    /** Clicks the middle of the quote over line, in view. */
    void clickQuote(const ChatLine::Ptr& line);
    /** Whether line stands in the middle of the view. */
    bool centred(const ChatLine::Ptr& line) const;
    /** How many bubbles are lit. */
    int litBubbles() const;
    AirToast* toast() const;
    void moveTo(const QPoint& point, Qt::MouseButtons buttons);

    const QString home;
    SelfIds selfIds;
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
    /** The log open makes, as it counts. */
    CountingChatLog* counted = nullptr;
    std::unique_ptr<QWidget> host;
    ChatWidget* view = nullptr;
    const ToxPk person = keyOf(0x22);
    uint32_t nextDispatch = 0;
    /** When clickQuote last clicked; invalid before its first click of a test. */
    QElapsedTimer lastClick;
};

void TestChatQuoteJump::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test. The rows need none of it.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        return;
    }
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    // The light theme, whatever the computer's is: the ground of the transcript and its ink, which
    // the pictures show.
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    QVERIFY(!AirStyle::instance().isDark());
    // The person of the chat, by name.
    Friend* const maryam = friendList.addFriend(0, person, *settings);
    QVERIFY(maryam);
    maryam->setName(QStringLiteral("Maryam"));
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
}

void TestChatQuoteJump::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatQuoteJump::init()
{
    nextDispatch = 0;
    lastClick.invalidate();
}

void TestChatQuoteJump::cleanup()
{
    view = nullptr;
    host.reset();
    counted = nullptr;
    log.reset();
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
}

ChatLogIdx TestChatQuoteJump::received(SessionChatLog& chat, const ToxPk& sender,
                                       const QString& text, qint64 timeMs,
                                       const QByteArray& wireId)
{
    const ChatLogIdx idx = chat.getNextIdx();
    chat.onMessageReceived(sender, textAt(text, timeMs, wireId));
    return idx;
}

ChatLogIdx TestChatQuoteJump::sent(SessionChatLog& chat, const QString& text, qint64 timeMs)
{
    const ChatLogIdx idx = chat.getNextIdx();
    const DispatchedMessageId id(nextDispatch++);
    chat.onMessageSent(id, textAt(text, timeMs, QByteArray()));
    chat.onMessageComplete(id);
    return idx;
}

qint64 TestChatQuoteJump::timeOf(int i)
{
    // QDate::startOfDay() came with Qt 5.14; the Windows build has Qt 5.12.
    const QDate yesterday = QDate::currentDate().addDays(-1);
    return QDateTime(yesterday, QTime(0, 0)).toMSecsSinceEpoch() + 9 * hour + i * 60000LL;
}

/**
 * 110 entries, the person's and ours by turns, then ours to the person's 14th (not drawn at first)
 * and 60th, the person's to a message the chat does not hold, ours to the person's 100th, and the
 * newest words.
 */
/** KHANDAQ (inbox #123): left above its end, the transcript keeps where it was; made again, it opens there. */
void TestChatQuoteJump::aChatLeftAboveItsEndOpensThereAgain()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    // Shared with the keeper: the view outlives this function, and hides as it goes.
    const auto kept = std::make_shared<Air::Resume::Place>();
    const auto keeper = [this, kept] {
        view->setPlaceKeeper([kept] { return *kept; },
                             [kept](const Air::Resume::Place& place) { *kept = place; });
    };
    keeper();
    QScrollBar* const bar = view->verticalScrollBar();
    bar->setValue(bar->maximum() / 2 + 7);
    settle();
    const Air::Resume::Place left = view->readingPlace();
    QVERIFY(!left.atEnd);
    QVERIFY(left.time > 0);

    // Another chat opens: the transcript is hidden, and its place is kept as it stood.
    host->hide();
    QCOMPARE(kept->anchor, left.anchor);
    QCOMPARE(kept->offset, left.offset);

    // The form is made again, as after a restart: it opens at the end, then at the place.
    showLog(Qt::LeftToRight);
    keeper();
    QVERIFY(view->restoreReadingPlace());
    settle();
    const Air::Resume::Place again = view->readingPlace();
    QCOMPARE(again.anchor, left.anchor);
    QVERIFY2(qAbs(again.offset - left.offset) <= 1.0,
             qPrintable(QStringLiteral("%1 against %2").arg(again.offset).arg(left.offset)));
    // Above the end, the button down shows.
    QTRY_VERIFY(trailButton()->isVisible());

    // At the end, nothing is kept: the chat opens at the end, as it does with no place.
    view->verticalScrollBar()->triggerAction(QAbstractSlider::SliderToMaximum);
    settle();
    host->hide();
    QVERIFY(kept->atEnd);
    showLog(Qt::LeftToRight);
    keeper();
    QVERIFY(!view->restoreReadingPlace());
}

/** KHANDAQ (inbox #123): the anchor deleted since, the place goes to the message before it, at the same offset. */
void TestChatQuoteJump::aPlaceWhoseMessageWentOpensAtTheOneBefore()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    // The 41st entry kept, at an offset of -12; no entry has its time any more, the one before stays.
    // Shared with the keeper: the view outlives this function, and hides as it goes.
    const auto kept = std::make_shared<Air::Resume::Place>();
    kept->atEnd = false;
    kept->anchor = QStringLiteral("41");
    kept->offset = -12;
    kept->time = timeOf(41) + 1;
    view->setPlaceKeeper([kept] { return *kept; },
                         [kept](const Air::Resume::Place& place) { *kept = place; });
    QVERIFY(view->restoreReadingPlace());
    settle();
    const Air::Resume::Place at = view->readingPlace();
    QCOMPARE(at.anchor, QStringLiteral("41"));
    QVERIFY2(qAbs(at.offset + 12) <= 1.0, qPrintable(QString::number(at.offset)));

    // Nothing at its time or the month before it: the place goes, and the chat stays at its end. Set
    // once the form is made again: the one before keeps its place as it goes.
    showLog(Qt::LeftToRight);
    kept->atEnd = false;
    kept->anchor = QStringLiteral("41");
    kept->offset = -12;
    kept->time = timeOf(0) - 365LL * 24 * hour;
    view->setPlaceKeeper([kept] { return *kept; },
                         [kept](const Air::Resume::Place& place) { *kept = place; });
    QVERIFY(!view->restoreReadingPlace());
    QVERIFY(kept->atEnd);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

/** KHANDAQ (inbox #123): the round button shows above the end, counts the new messages below, and goes down. */
void TestChatQuoteJump::theRoundButtonGoesDownAndCountsTheNewMessagesBelow()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QAbstractButton* const down = trailButton();
    QVERIFY(down);
    QScrollBar* const bar = view->verticalScrollBar();
    QVERIFY(!down->isVisible());
    bar->setValue(bar->maximum() / 2);
    settle();
    QVERIFY(down->isVisible());
    QCOMPARE(view->newBelowCount(), 0);
    QCOMPARE(down->accessibleName(), AirStrings::latestSpoken(0));

    // Two messages of the person and one of ours come while the end is not in view.
    received(*log, person, QStringLiteral("Are you there?"), timeOf(120), QByteArray(32, 'a'));
    received(*log, person, QStringLiteral("Hello?"), timeOf(121), QByteArray(32, 'b'));
    settle();
    QCOMPARE(view->newBelowCount(), 2);
    QCOMPARE(down->accessibleName(), AirStrings::latestSpoken(2));

    down->click();
    QTRY_COMPARE(bar->value(), bar->maximum());
    settle();
    QVERIFY(!down->isVisible());
    QCOMPARE(view->newBelowCount(), 0);
}

void TestChatQuoteJump::open(Qt::LayoutDirection direction)
{
    const bool rightToLeft = direction == Qt::RightToLeft;
    // The transcript takes the direction of the interface as it is made. KHANDAQ (29.11.2026,
    // review): one open before goes first, before the log it shows (cleanup).
    view = nullptr;
    host.reset();
    QGuiApplication::setLayoutDirection(direction);
    counted = new CountingChatLog(*core, friendList, groupList);
    log.reset(counted);
    for (int i = 0; i < 110; ++i) {
        QString words = QStringLiteral("Words of entry %1.").arg(i);
        if (i == 14) {
            words = QStringLiteral("The meeting moved to six.");
        } else if (i == 60) {
            words = rightToLeft ? QStringLiteral("أحضر الملف الأزرق.")
                                : QStringLiteral("Bring the blue folder.");
        } else if (i == 100) {
            words = QStringLiteral("A typo here.");
        }
        if (i % 2 == 0) {
            received(*log, person, words, timeOf(i), QByteArray(32, static_cast<char>(i + 1)));
        } else {
            sent(*log, words, timeOf(i));
        }
    }
    const QString personKey = person.toString();
    const auto quoteOf = [this, &personKey](int i) {
        const ChatLogItem& item = log->at(ChatLogIdx(static_cast<size_t>(i)));
        return headOf(ChatWidget::replyLocalId(item), personKey, timeOf(i),
                      Air::readMessageText(item.getContentAsMessage().message.content).body);
    };
    sent(*log, quoteOf(14) + QStringLiteral("Fine by me."), timeOf(110));
    sent(*log, quoteOf(60) + (rightToLeft ? QStringLiteral("سأفعل.") : QStringLiteral("I will.")),
         timeOf(111));
    received(*log, person,
             headOf(907, core->getSelfPublicKey().toString(), timeOf(0) - 30 * 24 * hour,
                    QStringLiteral("Nothing like this was said."))
                 + QStringLiteral("Do you remember?"),
             timeOf(112), QByteArray(32, 'r'));
    sent(*log, quoteOf(100) + QStringLiteral("What typo?"), timeOf(113));
    sent(*log, QStringLiteral("The newest words."), timeOf(114));
    showLog(direction);
}

void TestChatQuoteJump::showLog(Qt::LayoutDirection direction)
{
    host.reset(new QWidget());
    host->setLayoutDirection(direction);
    auto* const layout = new QVBoxLayout(host.get());
    layout->setContentsMargins(0, 0, 0, 0);
    view = new ChatWidget(*log, *core, *documents, *smileys, *settings, style, messages,
                          host.get(), ChatWidget::Kind::Person);
    layout->addWidget(view);
    host->resize(560, 480);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    QVERIFY(lineSaying(QStringLiteral("The newest words.")));
    QVERIFY(view->verticalScrollBar()->maximum() > 0);
    QCOMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
}

void TestChatQuoteJump::settle()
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

ChatLine::Ptr TestChatQuoteJump::lineSaying(const QString& words) const
{
    if (!view) {
        return ChatLine::Ptr();
    }
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        // The words of an entry stand in its second part, under its author (createMessage).
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (body && body->getSpokenText().contains(words)) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

QPoint TestChatQuoteJump::quotePoint(const ChatLine& line) const
{
    const AirQuote* const quote = quoteIn(line);
    return quote ? view->mapFromScene(quote->sceneBoundingRect().center()) : QPoint();
}

void TestChatQuoteJump::clickQuote(const ChatLine::Ptr& line)
{
    QVERIFY(line);
    QVERIFY(quoteIn(*line));
    // A click of its own, not the second or the third of a double or a triple click, which
    // selects (ChatWidget::handleMultiClickEvent).
    const int interval = QApplication::doubleClickInterval();
    if (lastClick.isValid() && lastClick.elapsed() <= interval) {
        QTest::qWait(interval - static_cast<int>(lastClick.elapsed()) + 50);
    }
    if (!view->viewport()->rect().contains(quotePoint(*line))) {
        view->scrollToLine(line);
        settle();
    }
    const QPoint point = quotePoint(*line);
    QVERIFY(view->viewport()->rect().contains(point));
    QTest::mouseClick(view->viewport(), Qt::LeftButton, Qt::NoModifier, point);
    lastClick.start();
}

bool TestChatQuoteJump::centred(const ChatLine::Ptr& line) const
{
    if (!line) {
        return false;
    }
    const QRect shown = view->viewportRectOf(*line);
    return qAbs(shown.center().y() - view->viewport()->height() / 2) <= 2;
}

int TestChatQuoteJump::litBubbles() const
{
    const std::vector<ChatLine::Ptr> lines = view->spokenLines();
    return lines.empty() || !lines.front() ? 0 : lightsBy(*lines.front()).size();
}

AirToast* TestChatQuoteJump::toast() const
{
    return host ? host->findChild<AirToast*>() : nullptr;
}

QAbstractButton* TestChatQuoteJump::trailButton() const
{
    return view ? view->findChild<QAbstractButton*>(QStringLiteral("replyTrail")) : nullptr;
}

void TestChatQuoteJump::moveTo(const QPoint& point, Qt::MouseButtons buttons)
{
    QMouseEvent move(QEvent::MouseMove, point, view->viewport()->mapToGlobal(point), Qt::NoButton,
                     buttons, Qt::NoModifier);
    QCoreApplication::sendEvent(view->viewport(), &move);
}

/**
 * Android's case of the rows of a chat with one person: what came in is the person's, what we sent
 * ours; a reply's words are its own, as a quote of it carries them; a file is quoted by a label
 * and has none. Every row has the id a reply written here names it by.
 */
void TestChatQuoteJump::theRowsOfAChatWithOnePersonNameTheirAuthors()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ChatLogIdx in = received(chat, person, QStringLiteral("hi"), t0);
    const ChatLogIdx out = sent(chat, QStringLiteral("hi"), t0);
    const Air::ReplyRow inRow = ChatWidget::replyRowOf(chat.at(in), self, ToxPk());
    const Air::ReplyRow outRow = ChatWidget::replyRowOf(chat.at(out), self, ToxPk());
    QCOMPARE(inRow.authorTail, tail(person));
    QCOMPARE(outRow.authorTail, tail(self));
    QCOMPARE(inRow.sentMs, t0);
    QCOMPARE(inRow.words, QStringLiteral("hi"));
    QCOMPARE(inRow.localId, ChatWidget::replyLocalId(chat.at(in)));
    QVERIFY(inRow.localId > 0);
    QVERIFY(inRow.localId != outRow.localId);

    const ChatLogIdx reply =
        sent(chat,
             headOf(9, person.toString(), t0, QStringLiteral("the question"))
                 + QStringLiteral("the answer"),
             t0 + 1000);
    QCOMPARE(ChatWidget::replyRowOf(chat.at(reply), self, ToxPk()).words,
             QStringLiteral("the answer"));

    ToxFile photo(1, 0, QStringLiteral("photo.jpg"), QString(), 2048, ToxFile::RECEIVING);
    photo.status = ToxFile::INITIALIZING;
    const ChatLogIdx file = chat.getNextIdx();
    chat.onFileUpdated(person, photo);
    const Air::ReplyRow fileRow = ChatWidget::replyRowOf(chat.at(file), self, ToxPk());
    QVERIFY(fileRow.words.isEmpty());
    QCOMPARE(fileRow.authorTail, tail(person));
    QCOMPARE(fileRow.localId, ChatWidget::replyLocalId(chat.at(file)));
    QVERIFY(fileRow.localId > 0);

    // A line nobody wrote is no message.
    SystemMessage news;
    news.messageType = SystemMessageType::incomingCall;
    news.timestamp = QDateTime::fromMSecsSinceEpoch(t0);
    news.args = Air::unansweredCallArgs(QStringLiteral("Maryam"));
    const ChatLogIdx call = chat.getNextIdx();
    chat.addSystemMessage(news);
    const Air::ReplyRow none = ChatWidget::replyRowOf(chat.at(call), self, ToxPk());
    QCOMPARE(none.localId, qint64{0});
    QCOMPARE(none.sentMs, qint64{0});
    QVERIFY(none.authorTail.isEmpty());
    QCOMPARE(ChatWidget::replyLocalId(chat.at(call)), qint64{0});
}

/**
 * Android's case of the rows of a group: the words without the block of mentions, the member's key
 * in the group; ours, under the key of our profile (live) or of the group (relayed), carry the key
 * a reply here names us by: the group's.
 */
void TestChatQuoteJump::theRowsOfAGroupNameUsByTheKeyOfTheGroup()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ToxPk groupSelf = keyOf(0x33);
    const ToxPk peerX = keyOf(0x44);
    const ToxPk peerY = keyOf(0x55);

    Air::Mention sam;
    sam.key = peerY.toString();
    sam.handle = QStringLiteral("sam");
    const QString mentioned = Air::mentionBlock({sam}) + QStringLiteral("@sam look at this");
    QVERIFY(mentioned.startsWith(QStringLiteral("[KQ|m|")));
    const ChatLogIdx theirs = received(chat, peerX, mentioned, t0);
    const ChatLogIdx live = sent(chat, QStringLiteral("hi"), t0);
    const ChatLogIdx relayed = received(chat, groupSelf, QStringLiteral("hi again"), t0);

    const Air::ReplyRow theirRow = ChatWidget::replyRowOf(chat.at(theirs), self, groupSelf);
    QCOMPARE(theirRow.words, QStringLiteral("@sam look at this"));
    QCOMPARE(theirRow.authorTail, tail(peerX));
    QCOMPARE(ChatWidget::replyRowOf(chat.at(live), self, groupSelf).authorTail, tail(groupSelf));
    QCOMPARE(ChatWidget::replyRowOf(chat.at(relayed), self, groupSelf).authorTail,
             tail(groupSelf));
    // Before the group tells its key for us, ours carry the key of our profile.
    QCOMPARE(ChatWidget::replyRowOf(chat.at(live), self, ToxPk()).authorTail, tail(self));
}

/**
 * Android's first case on the desktop: the person's phone answers our question, naming us by the
 * tail of our key, its own id and the time the question came there. Every entry here carries the
 * person's key or ours, and ours is found. A reply written here names their message by its id.
 */
void TestChatQuoteJump::aQuoteOverTheirReplyFindsOurMessageWithAPerson()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    sent(chat, QStringLiteral("good morning"), t0);
    const ChatLogIdx morning = received(chat, person, QStringLiteral("morning!"), t0 + 1200);
    const ChatLogIdx question = sent(chat, QStringLiteral("are you coming today?"), t0 + 60000);
    received(chat, person, QStringLiteral("yes, at five"), t0 + 90300);
    const ChatLogIdx reply = received(
        chat, person,
        headOf(907, self.toString(), t0 + 60700, QStringLiteral("are you coming today?"))
            + QStringLiteral("yes"),
        t0 + 91000);

    Air::ReplyMeta head;
    QVERIFY(ChatWidget::replyHeadOf(chat.at(reply), &head));
    QCOMPARE(head.authorKey, tail(self));
    ChatLogIdx found{0};
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Person, reply, head, self, ToxPk(), &found));
    QCOMPARE(found, question);

    // Ours to theirs: its id names it, though the time is some seconds off.
    const ChatLogIdx ours =
        sent(chat,
             headOf(ChatWidget::replyLocalId(chat.at(morning)), person.toString(), t0 + 1200,
                    QStringLiteral("morning!"))
                 + QStringLiteral("so early"),
             t0 + 92000);
    QVERIFY(ChatWidget::replyHeadOf(chat.at(ours), &head));
    head.timeMs += 4000;
    head.words = QStringLiteral("a photo");
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Person, ours, head, self, ToxPk(), &found));
    QCOMPARE(found, morning);

    // A head that names nothing here finds nothing.
    head.localId = 5;
    head.timeMs = t0 + 30 * 24 * hour;
    QVERIFY(!ChatWidget::replyTargetIdx(chat, Kind::Person, ours, head, self, ToxPk(), &found));

    // The reply is never its own message.
    const ChatLogIdx alone = sent(chat, QStringLiteral("a note to self"), t0 + 2 * hour);
    Air::ReplyMeta itself;
    itself.localId = ChatWidget::replyLocalId(chat.at(alone));
    itself.authorKey = tail(self);
    itself.timeMs = t0 + 2 * hour;
    itself.words = QStringLiteral("a note to self");
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Person, ours, itself, self, ToxPk(), &found));
    QCOMPARE(found, alone);
    QVERIFY(!ChatWidget::replyTargetIdx(chat, Kind::Person, alone, itself, self, ToxPk(), &found));
}

/**
 * In a group our message carries the key of our profile when it went from here and the group's
 * when a member relayed it: a member's reply names it by the group's, and it is found either way.
 */
void TestChatQuoteJump::aQuoteOverAMembersReplyFindsOurMessageInAGroup()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ToxPk groupSelf = keyOf(0x33);
    const ToxPk peerX = keyOf(0x44);
    const ToxPk peerY = keyOf(0x55);
    const ChatLogIdx ours = sent(chat, QStringLiteral("the meeting moved to six"), t0);
    received(chat, peerX, QStringLiteral("ok"), t0 + 400);
    const ChatLogIdx relayed =
        received(chat, groupSelf, QStringLiteral("see you there"), t0 + hour);
    received(chat, peerX, QStringLiteral("fine"), t0 + hour + 800);
    const ChatLogIdx toOurs =
        received(chat, peerY,
                 headOf(3, groupSelf.toString(), t0 + 400, QStringLiteral("Photo"))
                     + QStringLiteral("good"),
                 t0 + 2 * hour);
    const ChatLogIdx toRelayed =
        received(chat, peerY,
                 headOf(4, groupSelf.toString(), t0 + 3 * hour, QStringLiteral("see you there"))
                     + QStringLiteral("where?"),
                 t0 + 3 * hour + 5000);

    Air::ReplyMeta head;
    ChatLogIdx found{0};
    // Our message outranks someone else's of the very time the head names.
    QVERIFY(ChatWidget::replyHeadOf(chat.at(toOurs), &head));
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Group, toOurs, head, self, groupSelf, &found));
    QCOMPARE(found, ours);
    // Dated hours apart, its words still name it.
    QVERIFY(ChatWidget::replyHeadOf(chat.at(toRelayed), &head));
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Group, toRelayed, head, self, groupSelf,
                                       &found));
    QCOMPARE(found, relayed);
}

/**
 * The author deleted a message (packet 0x42): a quote of it says so, by the tail and the time the
 * log kept of it. A quote of the message after it, of another member or of another time does not.
 */
void TestChatQuoteJump::aQuoteOfAMessageDeletedHereSaysSo()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ToxPk groupSelf = keyOf(0x33);
    const ToxPk peerX = keyOf(0x44);
    const ToxPk peerY = keyOf(0x55);
    const QByteArray typoId = QByteArray::fromHex("00000007");
    const ChatLogIdx typo = received(chat, peerX, QStringLiteral("typo"), t0, typoId);
    const ChatLogIdx kept = received(chat, peerX, QStringLiteral("see you at five"), t0 + 3000,
                                     QByteArray::fromHex("00000008"));
    received(chat, peerY, QStringLiteral("and me"), t0 + 200, QByteArray::fromHex("00000009"));
    const ChatLogIdx toTypo = received(
        chat, peerY,
        headOf(5, peerX.toString(), t0 + 200, QStringLiteral("typo")) + QStringLiteral("what?"),
        t0 + 10000);
    const ChatLogIdx toKept = received(
        chat, peerY,
        headOf(6, peerX.toString(), t0 + 3000, QStringLiteral("see you at five"))
            + QStringLiteral("ok"),
        t0 + 11000);
    const ChatLogIdx toPeerY = received(
        chat, peerX,
        headOf(7, peerY.toString(), t0 + 200, QStringLiteral("and me")) + QStringLiteral("good"),
        t0 + 12000);

    Air::ReplyMeta head;
    ChatLogIdx found{0};
    QVERIFY(ChatWidget::replyHeadOf(chat.at(toTypo), &head));
    QVERIFY(!ChatWidget::replyTargetDeleted(chat, toTypo, head, self, groupSelf));
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Group, toTypo, head, self, groupSelf, &found));
    QCOMPARE(found, typo);

    Air::MessageEffect deletion;
    deletion.kind = Air::MessageEffect::Kind::Delete;
    deletion.anchor = Air::MessageEffect::Anchor::Text;
    deletion.anchorId = typoId;
    QCOMPARE(chat.applyEffect(peerX, deletion, groupSelf).change,
             SessionChatLog::EffectResult::Change::Deleted);
    QVERIFY(ChatWidget::replyTargetDeleted(chat, toTypo, head, self, groupSelf));

    QVERIFY(ChatWidget::replyHeadOf(chat.at(toKept), &head));
    QVERIFY(!ChatWidget::replyTargetDeleted(chat, toKept, head, self, groupSelf));
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Group, toKept, head, self, groupSelf, &found));
    QCOMPARE(found, kept);
    QVERIFY(ChatWidget::replyHeadOf(chat.at(toPeerY), &head));
    QVERIFY(!ChatWidget::replyTargetDeleted(chat, toPeerY, head, self, groupSelf));
    head.authorKey = tail(peerX);
    head.timeMs = t0 - hour;
    QVERIFY(!ChatWidget::replyTargetDeleted(chat, toPeerY, head, self, groupSelf));
}

/**
 * KHANDAQ (29.11.2026, #146): a reply that came without the footer, from a build that leaves it
 * out, shows its quote with a hand (the first line after the header): a click finds the message.
 */
void TestChatQuoteJump::aReplyWithoutItsFooterFindsItsMessage()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ChatLogIdx five = received(chat, person, QStringLiteral("see you at five"), t0);
    received(chat, person, QStringLiteral("or six"), t0 + 2000);
    const QString header = QStringLiteral("[KQ|0|%1|%2|Maryam]\n")
                               .arg(tail(person))
                               .arg(t0 + 300);
    const ChatLogIdx reply =
        sent(chat, header + QStringLiteral("see you at five\nfive is fine"), t0 + 60000);
    QVERIFY(Air::readMessageText(chat.at(reply).getContentAsMessage().message.content).reply);

    Air::ReplyMeta head;
    QVERIFY(ChatWidget::replyHeadOf(chat.at(reply), &head));
    QCOMPARE(head.words, QStringLiteral("see you at five"));
    ChatLogIdx found{0};
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Person, reply, head, self, ToxPk(), &found));
    QCOMPARE(found, five);
}

/**
 * KHANDAQ (29.11.2026, review): a head without a time names no entry here, not by an id either: a
 * reply written here names the entry by its id and its time, and the id of another device names
 * none. Nothing is read for it.
 */
void TestChatQuoteJump::aHeadWithoutATimeNamesNothingHere()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ChatLogIdx five = received(chat, person, QStringLiteral("see you at five"), t0);
    const ChatLogIdx reply = sent(chat, QStringLiteral("ok"), t0 + 60000);
    Air::ReplyMeta head;
    head.localId = ChatWidget::replyLocalId(chat.at(five));
    head.authorKey = tail(person);
    head.timeMs = 0;
    head.words = QStringLiteral("see you at five");
    ChatLogIdx found{reply};
    QVERIFY(!ChatWidget::replyTargetIdx(chat, Kind::Person, reply, head, self, ToxPk(), &found));
    QCOMPARE(found, reply);
}

/**
 * KHANDAQ (29.11.2026, review): a member relays an old message after the new ones, and the dates of
 * a log out of their order read no start of a while (IChatLog::getDateIdxs): the entries are read
 * by their own time, and the message is found.
 */
void TestChatQuoteJump::anOldMessageRelayedAfterNewOnesIsFound()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ToxPk peerX = keyOf(0x44);
    const qint64 day = 24 * hour;
    const ChatLogIdx quoted =
        received(chat, peerX, QStringLiteral("the keys are with Musa"), t0 + 20 * day);
    received(chat, peerX, QStringLiteral("from the old chat"), t0 + 2 * day);
    received(chat, peerX, QStringLiteral("and this one"), t0 + 3 * day);
    const ChatLogIdx reply = received(
        chat, person,
        headOf(5, peerX.toString(), t0 + 20 * day + 900, QStringLiteral("the keys are with Musa"))
            + QStringLiteral("thanks"),
        t0 + 21 * day);
    Air::ReplyMeta head;
    QVERIFY(ChatWidget::replyHeadOf(chat.at(reply), &head));
    ChatLogIdx found{0};
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Group, reply, head, self, ToxPk(), &found));
    QCOMPARE(found, quoted);
}

/**
 * KHANDAQ (29.11.2026, review): she deleted one of two messages of a moment, and a member relays
 * the other after the next day's entries: a quote of the one still here does not say it was
 * deleted.
 */
void TestChatQuoteJump::aLiveMessageRelayedAfterItsDayIsNotDeleted()
{
    SessionChatLog chat(selfIds, friendList, groupList);
    const ToxPk self = selfIds.getSelfPublicKey();
    const ToxPk groupSelf = keyOf(0x33);
    const ToxPk peerX = keyOf(0x44);
    const ToxPk peerY = keyOf(0x55);
    const qint64 day = 24 * hour;
    const QByteArray typoId = QByteArray::fromHex("00000007");
    received(chat, peerX, QStringLiteral("typo"), t0, typoId);
    received(chat, peerY, QStringLiteral("good morning"), t0 + day);
    received(chat, peerY, QStringLiteral("anyone?"), t0 + day + 1000);
    const ChatLogIdx kept = received(chat, peerX, QStringLiteral("see you at five"), t0 + 2000,
                                     QByteArray::fromHex("00000008"));
    const ChatLogIdx reply = received(
        chat, peerY,
        headOf(5, peerX.toString(), t0 + 1500, QStringLiteral("see you at five"))
            + QStringLiteral("ok"),
        t0 + day + 5000);
    Air::MessageEffect deletion;
    deletion.kind = Air::MessageEffect::Kind::Delete;
    deletion.anchor = Air::MessageEffect::Anchor::Text;
    deletion.anchorId = typoId;
    QCOMPARE(chat.applyEffect(peerX, deletion, groupSelf).change,
             SessionChatLog::EffectResult::Change::Deleted);

    Air::ReplyMeta head;
    QVERIFY(ChatWidget::replyHeadOf(chat.at(reply), &head));
    QVERIFY(!ChatWidget::replyTargetDeleted(chat, reply, head, self, groupSelf));
    ChatLogIdx found{0};
    QVERIFY(ChatWidget::replyTargetIdx(chat, Kind::Group, reply, head, self, groupSelf, &found));
    QCOMPARE(found, kept);
    // A quote of the deleted one still says so.
    head.words = QStringLiteral("typo");
    head.timeMs = t0 + 200;
    QVERIFY(ChatWidget::replyTargetDeleted(chat, reply, head, self, groupSelf));
}

/**
 * The light comes up over the first third of its while, stays and goes over the last third; with
 * less motion it stands still the whole while. It is gone after it.
 */
void TestChatQuoteJump::theLightComesStaysAndGoesOrStandsStill()
{
    const int third = ChatWidget::lightMs / 3;
    QCOMPARE(ChatWidget::lightLevelAt(0, false), 0.0);
    QVERIFY(ChatWidget::lightLevelAt(third / 2, false) > 0.0);
    QVERIFY(ChatWidget::lightLevelAt(third / 2, false) < 1.0);
    QVERIFY(ChatWidget::lightLevelAt(third / 4, false)
            < ChatWidget::lightLevelAt(third / 2, false));
    QCOMPARE(ChatWidget::lightLevelAt(third, false), 1.0);
    QCOMPARE(ChatWidget::lightLevelAt(ChatWidget::lightMs / 2, false), 1.0);
    QCOMPARE(ChatWidget::lightLevelAt(2 * third, false), 1.0);
    QVERIFY(ChatWidget::lightLevelAt(2 * third + third / 2, false) < 1.0);
    QVERIFY(ChatWidget::lightLevelAt(ChatWidget::lightMs - 10, false) < 0.15);
    QCOMPARE(ChatWidget::lightLevelAt(ChatWidget::lightMs, false), 0.0);
    QCOMPARE(ChatWidget::lightLevelAt(-1, false), 0.0);
    for (const int elapsed : {0, 1, third / 2, ChatWidget::lightMs / 2, ChatWidget::lightMs - 1}) {
        QCOMPARE(ChatWidget::lightLevelAt(elapsed, true), 1.0);
    }
    QCOMPARE(ChatWidget::lightLevelAt(ChatWidget::lightMs, true), 0.0);
}

/** A message drawn: the click brings it to the middle, and its bubble lights up and goes back. */
void TestChatQuoteJump::aClickOnTheQuoteBringsItsMessageToTheMiddleAndLightsIt()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("I will."));
    const ChatLine::Ptr target = lineSaying(QStringLiteral("Bring the blue folder."));
    QVERIFY(reply);
    QVERIFY(target);
    QVERIFY(view->quoteLeads(*reply));
    QVERIFY(!view->quoteLeads(*target));
    QVERIFY(!centred(target));

    clickQuote(reply);
    QTRY_VERIFY(lightOf(target) > 0);
    QVERIFY(centred(target));
    QCOMPARE(litBubbles(), 1);
    QTRY_VERIFY_WITH_TIMEOUT(lightOf(target) >= 1.0, ChatWidget::lightMs);

    // The bubble itself takes the selected fill of its side, in its shape: nothing over the row.
    const QColor lit = litFillOf(target);
    const AirStyle& air = AirStyle::instance();
    QVERIFY(lit == air.color(AirTokens::Color::BubbleOtherSelected)
            || lit == air.color(AirTokens::Color::BubbleOwnSelected));

    QTRY_VERIFY_WITH_TIMEOUT(lightOf(target) <= 0.0, ChatWidget::lightMs + 1000);
    QCOMPARE(litBubbles(), 0);
    QVERIFY(centred(target));
    QVERIFY(!toast());
}

/**
 * The 14th is older than the 100 entries drawn: the entries round it are drawn first, then it comes
 * to the middle and is lit. The entries drawn before stay, the newest among them.
 */
void TestChatQuoteJump::aMessageNotDrawnIsDrawnFirstAndTheNewestStays()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString targetWords = QStringLiteral("The meeting moved to six.");
    QVERIFY(!lineSaying(targetWords));
    QVERIFY(!lineSaying(QStringLiteral("Words of entry 0.")));
    clickQuote(lineSaying(QStringLiteral("Fine by me.")));
    QTRY_VERIFY(lightOf(lineSaying(targetWords)) > 0);
    QVERIFY(centred(lineSaying(targetWords)));
    QVERIFY(lineSaying(QStringLiteral("Words of entry 0.")));
    for (int i = 15; i < 110; ++i) {
        if (i != 60 && i != 100) {
            const QString words = QStringLiteral("Words of entry %1.").arg(i);
            QVERIFY2(lineSaying(words), qPrintable(words));
        }
    }
    const QStringList replies{QStringLiteral("Fine by me."), QStringLiteral("I will."),
                              QStringLiteral("Do you remember?"), QStringLiteral("What typo?"),
                              QStringLiteral("The newest words.")};
    for (const QString& words : replies) {
        QVERIFY2(lineSaying(words), qPrintable(words));
    }
    QVERIFY(!toast());
}

/**
 * The bar at the top draws the entries before those drawn (onScrollValueChanged), as the jump to
 * the 14th does: the newest entry stays drawn too.
 */
void TestChatQuoteJump::theBarAtTheTopDrawsTheEntriesBeforeAndTheNewestStays()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QVERIFY(!lineSaying(QStringLiteral("Words of entry 0.")));
    view->verticalScrollBar()->setValue(view->verticalScrollBar()->minimum());
    QTRY_VERIFY(lineSaying(QStringLiteral("Words of entry 0.")));
    settle();
    QVERIFY(lineSaying(QStringLiteral("Words of entry 1.")));
    QVERIFY(lineSaying(QStringLiteral("What typo?")));
    QVERIFY(lineSaying(QStringLiteral("The newest words.")));
}

/** A quote that names no message of the chat says so, and nothing moves. */
void TestChatQuoteJump::aQuoteOfAMessageNotInTheChatSaysSo()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("Do you remember?"));
    QVERIFY(reply);
    QVERIFY(view->quoteLeads(*reply));
    const int before = view->verticalScrollBar()->value();
    clickQuote(reply);
    QTRY_VERIFY(toast());
    const AirToast* const shown = toast();
    QVERIFY(shown);
    QCOMPARE(shown->text(), AirStrings::text(AirStrings::Text::ReplyTargetMissing));
    QCOMPARE(shown->text(), QStringLiteral("The quoted message is not in this chat"));
    QCOMPARE(view->verticalScrollBar()->value(), before);
    QCOMPARE(litBubbles(), 0);
}

/**
 * A press on the quote that drags selects, as anywhere in the words: it goes nowhere, whether it
 * ends on the quote or past it.
 */
void TestChatQuoteJump::aDragAcrossTheQuoteSelectsAndGoesNowhere()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("I will."));
    QVERIFY(reply);
    const AirQuote* const quote = quoteIn(*reply);
    QVERIFY(quote);
    const QRect plate = view->mapFromScene(quote->sceneBoundingRect()).boundingRect();
    QVERIFY(view->viewport()->rect().contains(plate));
    const int drag = QApplication::startDragDistance();
    const QPoint from(plate.left() + plate.width() / 4, plate.center().y());
    const QPoint across(plate.right() - plate.width() / 4, plate.center().y());
    QVERIFY(across.x() - from.x() > 2 * drag);
    const QPoint past = from + QPoint(0, plate.height() + 3 * drag);
    const int before = view->verticalScrollBar()->value();
    for (const QPoint& to : {across, past}) {
        QTest::mousePress(view->viewport(), Qt::LeftButton, Qt::NoModifier, from);
        moveTo(from + QPoint(drag + 1, 0), Qt::LeftButton);
        moveTo(to, Qt::LeftButton);
        QVERIFY(view->hasTextToBeCopied());
        QTest::mouseRelease(view->viewport(), Qt::LeftButton, Qt::NoModifier, to);
        QTest::qWait(200);
        QCOMPARE(litBubbles(), 0);
        QVERIFY(!toast());
        QCOMPARE(view->verticalScrollBar()->value(), before);
        // Not a double click.
        QTest::qWait(QApplication::doubleClickInterval());
    }

    // A press and a release on it, without a drag between them, go.
    QTest::mouseClick(view->viewport(), Qt::LeftButton, Qt::NoModifier, from);
    QTRY_COMPARE(litBubbles(), 1);
}

/** A hand over a quote that leads somewhere, and only over it. */
void TestChatQuoteJump::thePointerIsAHandOverAQuoteThatLeads()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("I will."));
    QVERIFY(reply);
    const AirQuote* const quote = quoteIn(*reply);
    QVERIFY(quote);
    moveTo(quotePoint(*reply), Qt::NoButton);
    QVERIFY(quote->hasCursor());
    QCOMPARE(quote->cursor().shape(), Qt::PointingHandCursor);
    QCOMPARE(view->viewport()->cursor().shape(), Qt::PointingHandCursor);

    const QRectF plate = quote->sceneBoundingRect();
    moveTo(view->mapFromScene(QPointF(plate.center().x(), plate.bottom() + 6)), Qt::NoButton);
    QVERIFY(!quote->hasCursor());
    QVERIFY(view->viewport()->cursor().shape() != Qt::PointingHandCursor);
}

/** A screen reader offers to go where the quote goes, by the name of a press, and goes there. */
void TestChatQuoteJump::aScreenReaderGoesToTheQuotedMessage()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QAccessibleInterface* const transcript =
        QAccessible::queryAccessibleInterface(view->viewport());
    QVERIFY(transcript);
    QAccessibleInterface* reply = nullptr;
    QAccessibleInterface* plain = nullptr;
    for (int i = 0; i < transcript->childCount(); ++i) {
        QAccessibleInterface* const line = transcript->child(i);
        const QString spoken = line ? line->text(QAccessible::Name) : QString();
        if (spoken.contains(QStringLiteral("I will."))) {
            reply = line;
        } else if (spoken.contains(QStringLiteral("The newest words."))) {
            plain = line;
        }
    }
    QVERIFY(reply);
    QVERIFY(plain);
    QVERIFY(!plain->actionInterface());
    QAccessibleActionInterface* const action = reply->actionInterface();
    QVERIFY(action);
    const QString press = QAccessibleActionInterface::pressAction();
    QCOMPARE(action->actionNames(), QStringList{press});
    QCOMPARE(action->localizedActionName(press), QStringLiteral("Go to the quoted message"));
    QCOMPARE(action->localizedActionDescription(press),
             AirStrings::text(AirStrings::Text::ReplyGoToQuoted));
    QVERIFY(action->localizedActionName(QAccessibleActionInterface::toggleAction()).isEmpty());

    const ChatLine::Ptr target = lineSaying(QStringLiteral("Bring the blue folder."));
    QVERIFY(target);
    QVERIFY(!centred(target));
    action->doAction(press);
    QTRY_VERIFY(lightOf(target) > 0);
    QVERIFY(centred(target));
}

/**
 * The person deletes their 100th: the quote of it, drawn already, says "Deleted message" in place
 * of its words at once and leads nowhere, as does the quote of a transcript drawn after. Other
 * quotes still lead.
 */
void TestChatQuoteJump::aQuoteOfAMessageDeletedInTheChatTurnsAndLeadsNowhere()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("What typo?"));
    QVERIFY(reply);
    const AirQuote* const quote = quoteIn(*reply);
    QVERIFY(quote);
    QVERIFY(quote->leads());
    QVERIFY(reply->spokenText().contains(QStringLiteral("A typo here.")));
    QVERIFY(!reply->spokenText().contains(QStringLiteral("Deleted message")));

    Air::MessageEffect deletion;
    deletion.kind = Air::MessageEffect::Kind::Delete;
    deletion.anchor = Air::MessageEffect::Anchor::Text;
    deletion.anchorId = QByteArray(32, static_cast<char>(101));
    QCOMPARE(log->applyEffect(person, deletion, core->getSelfPublicKey()).change,
             SessionChatLog::EffectResult::Change::Deleted);
    QVERIFY(quote->isDeleted());
    QVERIFY(!quote->leads());
    QVERIFY(!view->quoteLeads(*reply));
    QVERIFY(reply->spokenText().contains(QStringLiteral("Deleted message")));
    QVERIFY(!reply->spokenText().contains(QStringLiteral("A typo here.")));
    const ChatLine::Ptr other = lineSaying(QStringLiteral("I will."));
    QVERIFY(other);
    QVERIFY(view->quoteLeads(*other));
    settle();

    const int before = view->verticalScrollBar()->value();
    const QPoint point = quotePoint(*reply);
    QVERIFY(view->viewport()->rect().contains(point));
    moveTo(point, Qt::NoButton);
    QVERIFY(!quote->hasCursor());
    QTest::mouseClick(view->viewport(), Qt::LeftButton, Qt::NoModifier, point);
    QTest::qWait(200);
    QVERIFY(!toast());
    QCOMPARE(litBubbles(), 0);
    QCOMPARE(view->verticalScrollBar()->value(), before);
    QVERIFY(!view->followQuoteOf(reply));

    ChatWidget later(*log, *core, *documents, *smileys, *settings, style, messages, nullptr,
                     ChatWidget::Kind::Person);
    bool drawn = false;
    for (const ChatLine::Ptr& line : later.spokenLines()) {
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (body && body->getSpokenText().contains(QStringLiteral("What typo?"))) {
            const AirQuote* const laterQuote = quoteIn(*line);
            QVERIFY(laterQuote);
            QVERIFY(laterQuote->isDeleted());
            drawn = true;
        }
    }
    QVERIFY(drawn);
}

/**
 * KHANDAQ (29.11.2026, owner): as in Telegram, the round button over the foot of the view goes
 * back to the reply a click on its quote left, in the middle and lit as the message was, then
 * to the end of the chat, and goes. A short view keeps the reply clear of the foot.
 */
void TestChatQuoteJump::theRoundButtonGoesBackToTheReplyThenToTheEnd()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->resize(560, 240);
    settle();
    QAbstractButton* const back = trailButton();
    QVERIFY(back);
    QVERIFY(!back->isVisible());
    QVERIFY(view->replyTrail().empty());

    const ChatLine::Ptr reply = lineSaying(QStringLiteral("I will."));
    const ChatLine::Ptr target = lineSaying(QStringLiteral("Bring the blue folder."));
    clickQuote(reply);
    QTRY_VERIFY(lightOf(target) > 0);
    QVERIFY(centred(target));
    QCOMPARE(view->replyTrail().size(), static_cast<size_t>(1));
    QCOMPARE(view->replyTrail().front().get(), static_cast<size_t>(111));
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("Back to the reply"));
    QCOMPARE(back->toolTip(), back->accessibleName());
    // At the end corner of the view, over its foot.
    const QRect area = view->viewport()->rect();
    QCOMPARE(back->size(), QSize(AirTokens::Size::control, AirTokens::Size::control));
    QCOMPARE(back->geometry().bottom(), area.bottom() - AirTokens::Space::s16);
    QCOMPARE(back->geometry().right(), area.right() - AirTokens::Space::s16);

    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_VERIFY(lightOf(reply) > 0);
    QVERIFY(centred(reply));
    QVERIFY(view->replyTrail().empty());
    // Short of the end, it goes there now.
    QVERIFY(view->verticalScrollBar()->value() < view->verticalScrollBar()->maximum());
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("To the latest messages"));

    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_COMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
    QVERIFY(lineSaying(QStringLiteral("The newest words.")));
    QVERIFY(!back->isVisible());
    QVERIFY(!toast());
}

/**
 * Each click on a quote leaves its reply on the way back, the same reply twice once: the button
 * goes back to the latest first.
 */
void TestChatQuoteJump::jumpsOneAfterAnotherComeBackInTurn()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->resize(560, 240);
    settle();
    QAbstractButton* const back = trailButton();
    QVERIFY(back);
    const ChatLine::Ptr first = lineSaying(QStringLiteral("I will."));
    const ChatLine::Ptr folder = lineSaying(QStringLiteral("Bring the blue folder."));
    clickQuote(first);
    QTRY_VERIFY(centred(folder));
    clickQuote(first);
    QTRY_VERIFY(centred(folder));
    QCOMPARE(view->replyTrail().size(), static_cast<size_t>(1));
    const ChatLine::Ptr second = lineSaying(QStringLiteral("What typo?"));
    const ChatLine::Ptr typo = lineSaying(QStringLiteral("A typo here."));
    clickQuote(second);
    QTRY_VERIFY(centred(typo));
    QCOMPARE(view->replyTrail().size(), static_cast<size_t>(2));
    QCOMPARE(view->replyTrail().at(0).get(), static_cast<size_t>(111));
    QCOMPARE(view->replyTrail().at(1).get(), static_cast<size_t>(113));

    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_VERIFY(lightOf(second) > 0);
    // In view from top to bottom; near the foot it cannot come to the middle.
    const QRect shown = view->viewportRectOf(*second);
    QVERIFY2(shown.top() >= 0 && shown.bottom() < view->viewport()->height(),
             qPrintable(QStringLiteral("%1..%2 of %3")
                            .arg(shown.top())
                            .arg(shown.bottom())
                            .arg(view->viewport()->height())));
    QCOMPARE(view->replyTrail().size(), static_cast<size_t>(1));
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("Back to the reply"));

    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_VERIFY(lightOf(first) > 0);
    QVERIFY(centred(first));
    QVERIFY(view->replyTrail().empty());
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("To the latest messages"));
}

/**
 * A reply that comes back to the foot of the chat leaves nothing to go back to and nowhere further
 * down: the button goes.
 */
void TestChatQuoteJump::aReplyAtTheFootComesBackAndTheWayBackIsDone()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QAbstractButton* const back = trailButton();
    QVERIFY(back);
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("What typo?"));
    clickQuote(reply);
    QTRY_VERIFY(centred(lineSaying(QStringLiteral("A typo here."))));
    QVERIFY(back->isVisible());
    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_VERIFY(lightOf(reply) > 0);
    QTRY_COMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
    QVERIFY(view->replyTrail().empty());
    QVERIFY(!back->isVisible());
}

/**
 * The way back is forgotten when the person scrolls to the end of the chat, not short of it; when
 * a message is sent from here; and when another chat opens. KHANDAQ (inbox #123): this one back
 * above its end, the button goes down to the latest messages, no more to the reply.
 */
void TestChatQuoteJump::theWayBackIsForgottenAtTheEndOnASendAndInAnotherChat()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    QAbstractButton* const back = trailButton();
    QVERIFY(back);
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("I will."));
    const ChatLine::Ptr folder = lineSaying(QStringLiteral("Bring the blue folder."));
    QScrollBar* const bar = view->verticalScrollBar();

    clickQuote(reply);
    QTRY_VERIFY(centred(folder));
    bar->triggerAction(QAbstractSlider::SliderSingleStepAdd);
    QVERIFY(bar->value() < bar->maximum());
    QCOMPARE(view->replyTrail().size(), static_cast<size_t>(1));
    QVERIFY(back->isVisible());
    // The lines move under it; it stays at the foot.
    QCOMPARE(back->geometry().bottom(), view->viewport()->rect().bottom() - AirTokens::Space::s16);
    bar->triggerAction(QAbstractSlider::SliderToMaximum);
    QVERIFY(view->replyTrail().empty());
    QVERIFY(!back->isVisible());

    clickQuote(reply);
    QTRY_VERIFY(centred(folder));
    QVERIFY(back->isVisible());
    sent(*log, QStringLiteral("Sent from here."), timeOf(115));
    QVERIFY(view->replyTrail().empty());
    QVERIFY(!back->isVisible());
    QTRY_VERIFY(lineSaying(QStringLiteral("Sent from here.")));

    clickQuote(reply);
    QTRY_VERIFY(centred(folder));
    QVERIFY(back->isVisible());
    view->hide();
    QVERIFY(view->replyTrail().empty());
    view->show();
    QTRY_VERIFY(view->isVisible());
    QVERIFY(view->replyTrail().empty());
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("To the latest messages"));
}

/**
 * 400 entries, our reply in the middle to a message far up: the jump to it draws the entries round
 * it, and not the newest. KHANDAQ (29.11.2026, review): a press of the round button while they are
 * drawn is none: the view goes on to the message, and the way back stays. The foot of the lines
 * drawn is not the end of the chat: a scroll to it keeps the way back, and the button, back at the
 * reply, draws the newest entries before it goes to the end.
 */
void TestChatQuoteJump::aLongChatGoesBackAndDownThroughLinesNotDrawn()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    log.reset(new SessionChatLog(*core, friendList, groupList));
    const QString keys = QStringLiteral("The keys are with Musa.");
    for (int i = 0; i < 400; ++i) {
        if (i == 200) {
            const ChatLogItem& quoted = log->at(ChatLogIdx(20));
            sent(*log,
                 headOf(ChatWidget::replyLocalId(quoted), person.toString(), timeOf(20), keys)
                     + QStringLiteral("Thanks."),
                 timeOf(i));
            continue;
        }
        const QString words = i == 20    ? keys
                              : i == 399 ? QStringLiteral("The newest words.")
                                         : QStringLiteral("Words of entry %1.").arg(i);
        if (i % 2 == 0) {
            received(*log, person, words, timeOf(i));
        } else {
            sent(*log, words, timeOf(i));
        }
    }
    showLog(Qt::LeftToRight);
    if (QTest::currentTestFailed()) {
        return;
    }
    QAbstractButton* const back = trailButton();
    QVERIFY(back);
    QScrollBar* const bar = view->verticalScrollBar();
    const QString thanks = QStringLiteral("Thanks.");
    const QString newest = QStringLiteral("The newest words.");
    QVERIFY(!lineSaying(thanks));

    // Back at the reply, then down: the newest entries are drawn first. KHANDAQ (inbox #123): above
    // the end, the button goes down to the latest messages until a quote opens a way back.
    view->showEntry(ChatLogIdx(200));
    QTRY_VERIFY(centred(lineSaying(thanks)));
    settle();
    QVERIFY(view->replyTrail().empty());
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("To the latest messages"));
    // As a screen reader follows it: at once, so the press comes while the lines are drawn.
    QVERIFY(view->followQuoteOf(lineSaying(thanks)));
    QVERIFY(!centred(lineSaying(keys)));
    QVERIFY(back->isVisible());
    back->click();
    QTRY_VERIFY(centred(lineSaying(keys)));
    settle();
    QVERIFY(centred(lineSaying(keys)));
    QVERIFY(!lineSaying(newest));
    QCOMPARE(view->replyTrail().size(), static_cast<size_t>(1));
    QCOMPARE(back->accessibleName(), QStringLiteral("Back to the reply"));
    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_VERIFY(centred(lineSaying(thanks)));
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("To the latest messages"));
    QVERIFY(!lineSaying(newest));
    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_VERIFY(lineSaying(newest));
    settle();
    QCOMPARE(bar->value(), bar->maximum());
    QVERIFY(!back->isVisible());

    // The person's own way down: the foot of the lines drawn keeps the way back, the end of the
    // chat forgets it.
    view->showEntry(ChatLogIdx(200));
    QTRY_VERIFY(centred(lineSaying(thanks)));
    settle();
    clickQuote(lineSaying(thanks));
    QTRY_VERIFY(centred(lineSaying(keys)));
    settle();
    QVERIFY(!lineSaying(newest));
    bar->triggerAction(QAbstractSlider::SliderToMaximum);
    QCOMPARE(view->replyTrail().size(), static_cast<size_t>(1));
    QVERIFY(back->isVisible());
    for (int i = 0; i < 10 && !view->replyTrail().empty(); ++i) {
        settle();
        bar->triggerAction(QAbstractSlider::SliderToMaximum);
    }
    QVERIFY(lineSaying(newest));
    QVERIFY(view->replyTrail().empty());
    QVERIFY(!back->isVisible());
}

/**
 * KHANDAQ (29.11.2026, review): whether the quote of a reply names a message deleted here is
 * looked up once for its line, not at each drawing of it: the look reads the history. A deletion
 * looks again, as does a message dated by the quoted one, which a group relays: then the quote is
 * of a message here again.
 */
void TestChatQuoteJump::aDeletedQuoteIsLookedUpOnceForItsLine()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("What typo?"));
    QVERIFY(reply);
    const AirQuote* const quote = quoteIn(*reply);
    QVERIFY(quote);
    QVERIFY(counted);
    Air::MessageEffect deletion;
    deletion.kind = Air::MessageEffect::Kind::Delete;
    deletion.anchor = Air::MessageEffect::Anchor::Text;
    deletion.anchorId = QByteArray(32, static_cast<char>(101));
    const int before = counted->looks;
    QCOMPARE(log->applyEffect(person, deletion, core->getSelfPublicKey()).change,
             SessionChatLog::EffectResult::Change::Deleted);
    QVERIFY(quote->isDeleted());
    QVERIFY(counted->looks > before);

    // Its line drawn again, as a mark of it or its place in the window changes, asks nothing.
    const ChatLogIdx typo{113};
    const int looked = counted->looks;
    for (int i = 0; i < 3; ++i) {
        emit log->itemUpdated(typo);
    }
    QCOMPARE(counted->looks, looked);
    QVERIFY(quote->isDeleted());

    // The person's message with its words, dated a second after it, as a group relays one.
    received(*log, person, QStringLiteral("A typo here."), timeOf(100) + 1000,
             QByteArray(32, 'z'));
    emit log->itemUpdated(typo);
    QVERIFY(counted->looks > looked);
    QVERIFY(!quote->isDeleted());
}

/**
 * KHANDAQ (29.11.2026, review): a deletion the log tells of with no entry of it changed, as a
 * history tells of one of a message the conversation does not hold, looks again at every quote
 * drawn.
 */
void TestChatQuoteJump::aDeletionOfAMessageNotHeldLooksAgain()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("What typo?"));
    QVERIFY(reply);
    const AirQuote* const quote = quoteIn(*reply);
    QVERIFY(quote);
    QVERIFY(counted);
    QVERIFY(!quote->isDeleted());
    // Gone from what the conversation reads with no word of it, its mark told of at once.
    log->markHidden(ChatLogIdx(100));
    Air::DeletedTarget target;
    target.authorTail = Air::keyTail(person.toString());
    target.timeMs = timeOf(100);
    counted->alsoDeleted.append(target);
    emit log->targetDeleted();
    QVERIFY(quote->isDeleted());
}

/**
 * KHANDAQ (29.11.2026, review): the quote of an older reply ("----"), or of a head of time 0,
 * names no message here: it shows its words, but leads nowhere, with no hand over it and no word
 * that its message was not found.
 */
void TestChatQuoteJump::aQuoteThatNamesNoTimeLeadsNowhere()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString quoted = QStringLiteral("Words of entry 61.");
    received(*log, person, QStringLiteral("----\n%1\n----\nAn old reply.").arg(quoted),
             timeOf(115), QByteArray(32, 'o'));
    received(*log, person,
             headOf(5, core->getSelfPublicKey().toString(), 0, quoted) + QStringLiteral("No time."),
             timeOf(116), QByteArray(32, 't'));
    settle();
    for (const QString& words : {QStringLiteral("An old reply."), QStringLiteral("No time.")}) {
        const ChatLine::Ptr reply = lineSaying(words);
        QVERIFY(reply);
        const AirQuote* const quote = quoteIn(*reply);
        QVERIFY(quote);
        QVERIFY(reply->spokenText().contains(quoted));
        QVERIFY(!quote->leads());
        QVERIFY(!view->quoteLeads(*reply));
        QVERIFY(!view->followQuoteOf(reply));
        const QPoint point = quotePoint(*reply);
        QVERIFY(view->viewport()->rect().contains(point));
        moveTo(point, Qt::NoButton);
        QVERIFY(!quote->hasCursor());
        const int before = view->verticalScrollBar()->value();
        clickQuote(reply);
        QTest::qWait(200);
        QVERIFY(!toast());
        QCOMPARE(litBubbles(), 0);
        QCOMPARE(view->verticalScrollBar()->value(), before);
        QVERIFY(view->replyTrail().empty());
    }
    // One that names its message by its time leads, as before.
    const ChatLine::Ptr named = lineSaying(QStringLiteral("What typo?"));
    QVERIFY(named);
    QVERIFY(view->quoteLeads(*named));
}

/**
 * A screen reader finds the round button after the lines of the transcript while it shows, by its
 * name, and presses it: back to the reply, then down to the end.
 */
void TestChatQuoteJump::aScreenReaderFindsTheRoundButtonAfterTheLines()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    host->resize(560, 240);
    settle();
    const QString backSaid = QStringLiteral("button\tBack to the reply");
    const QString downSaid = QStringLiteral("button\tTo the latest messages");
    QStringList said = AirAccessible::spokenTree(view);
    QVERIFY(!said.contains(backSaid));
    QVERIFY(!said.contains(downSaid));

    QAccessibleInterface* const transcript =
        QAccessible::queryAccessibleInterface(view->viewport());
    QVERIFY(transcript);
    QAccessibleInterface* reply = nullptr;
    for (int i = 0; i < transcript->childCount(); ++i) {
        QAccessibleInterface* const line = transcript->child(i);
        if (line && line->text(QAccessible::Name).contains(QStringLiteral("I will."))) {
            reply = line;
        }
    }
    QVERIFY(reply);
    QAccessibleActionInterface* const go = reply->actionInterface();
    QVERIFY(go);
    const ChatLine::Ptr folder = lineSaying(QStringLiteral("Bring the blue folder."));
    QVERIFY(folder);
    go->doAction(QAccessibleActionInterface::pressAction());
    QTRY_VERIFY(lightOf(folder) > 0);

    said = AirAccessible::spokenTree(view);
    QVERIFY(said.contains(backSaid));
    QVERIFY(!said.contains(downSaid));
    // The last of the transcript's children, and the transcript is its parent; it is what stands
    // under its middle.
    const int count = transcript->childCount();
    QAccessibleInterface* const button = transcript->child(count - 1);
    QVERIFY(button);
    QCOMPARE(button->role(), QAccessible::Button);
    QCOMPARE(button->text(QAccessible::Name), QStringLiteral("Back to the reply"));
    QCOMPARE(button->parent(), transcript);
    QCOMPARE(transcript->indexOfChild(button), count - 1);
    const QPoint middle = button->rect().center();
    QCOMPARE(transcript->childAt(middle.x(), middle.y()), button);
    QAccessibleActionInterface* const press = button->actionInterface();
    QVERIFY(press);
    QVERIFY(press->actionNames().contains(QAccessibleActionInterface::pressAction()));

    const ChatLine::Ptr mine = lineSaying(QStringLiteral("I will."));
    QVERIFY(mine);
    press->doAction(QAccessibleActionInterface::pressAction());
    QTRY_VERIFY(lightOf(mine) > 0);
    said = AirAccessible::spokenTree(view);
    QVERIFY(!said.contains(backSaid));
    QVERIFY(said.contains(downSaid));

    press->doAction(QAccessibleActionInterface::pressAction());
    QTRY_COMPARE(view->verticalScrollBar()->value(), view->verticalScrollBar()->maximum());
    QAbstractButton* const round = trailButton();
    QVERIFY(round);
    QTRY_VERIFY(!round->isVisible());
    said = AirAccessible::spokenTree(view);
    QVERIFY(!said.contains(backSaid));
    QVERIFY(!said.contains(downSaid));
    QCOMPARE(transcript->indexOfChild(button), -1);
}

/**
 * KHANDAQ (29.11.2026, review): a quote whose message the view shows without leaving the end of
 * the chat lights it there and leaves no way back: there is nothing to come back to.
 */
void TestChatQuoteJump::aJumpThatStaysAtTheEndLeavesNoWayBack()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLogItem& newest = log->at(ChatLogIdx(114));
    sent(*log,
         headOf(ChatWidget::replyLocalId(newest), core->getSelfPublicKey().toString(),
                timeOf(114), QStringLiteral("The newest words."))
             + QStringLiteral("Right below."),
         timeOf(115));
    settle();
    QScrollBar* const bar = view->verticalScrollBar();
    QCOMPARE(bar->value(), bar->maximum());
    const ChatLine::Ptr reply = lineSaying(QStringLiteral("Right below."));
    const ChatLine::Ptr target = lineSaying(QStringLiteral("The newest words."));
    QVERIFY(target);
    clickQuote(reply);
    QTRY_VERIFY(lightOf(target) > 0);
    QCOMPARE(bar->value(), bar->maximum());
    QVERIFY(view->replyTrail().empty());
    QAbstractButton* const back = trailButton();
    QVERIFY(back);
    QVERIFY(!back->isVisible());
}

/**
 * KHANDAQ (29.11.2026, review): while the round button shows, the transcript ends its height
 * lower, so at the end the last entry, its time and marks with it, stands above the button, in a
 * window narrow enough for the button to cover them, either way of writing. The room goes with
 * the button.
 */
void TestChatQuoteJump::theRoundButtonCoversNoEntryAtTheEnd()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    for (const bool rightToLeft : {false, true}) {
        open(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        if (QTest::currentTestFailed()) {
            return;
        }
        host->resize(360, 240);
        settle();
        QAbstractButton* const back = trailButton();
        QVERIFY(back);
        const ChatLine::Ptr reply =
            lineSaying(rightToLeft ? QStringLiteral("سأفعل.") : QStringLiteral("I will."));
        clickQuote(reply);
        // KHANDAQ (inbox #123): the button shows whenever the end is not in view, so it tells no more
        // that the jump is done: the way back and the view at rest do.
        QTRY_VERIFY(!view->replyTrail().empty());
        settle();
        QVERIFY(back->isVisible());
        // To the end by the view, not the person, so the way back stays open.
        QScrollBar* const bar = view->verticalScrollBar();
        bar->setValue(bar->maximum());
        settle();
        QVERIFY(back->isVisible());
        const ChatLine::Ptr newest = lineSaying(QStringLiteral("The newest words."));
        QVERIFY(newest);
        const QRect shown = view->viewportRectOf(*newest);
        QVERIFY2(shown.top() >= 0 && shown.bottom() < back->geometry().top(),
                 qPrintable(QStringLiteral("%1..%2 over the button at %3")
                                .arg(shown.top())
                                .arg(shown.bottom())
                                .arg(back->geometry().top())));

        // The person's own way to the end ends the way back, and the room goes with the button.
        bar->triggerAction(QAbstractSlider::SliderToMaximum);
        QVERIFY(!back->isVisible());
        QCOMPARE(bar->value(), bar->maximum());
        QCOMPARE(view->viewportRectOf(*newest).bottom() - shown.bottom(),
                 back->sizeHint().height() + AirTokens::Space::s16);
    }
}

/**
 * KHANDAQ (29.11.2026, review): a reply on the way back deleted, the round button is named for
 * where it goes now, the end of the chat, and goes there; back at the end by the view, the way
 * back is done.
 */
void TestChatQuoteJump::aReplyDeletedOnTheWayBackLeavesTheWayToTheEnd()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    const QString selfKey = core->getSelfPublicKey().toString();
    const QString first = QStringLiteral("Words of entry 61.");
    const QString second = QStringLiteral("Words of entry 63.");
    received(*log, person,
             headOf(ChatWidget::replyLocalId(log->at(ChatLogIdx(61))), selfKey, timeOf(61), first)
                 + QStringLiteral("Noted."),
             timeOf(115), QByteArray(32, 'n'));
    received(*log, person,
             headOf(ChatWidget::replyLocalId(log->at(ChatLogIdx(63))), selfKey, timeOf(63), second)
                 + QStringLiteral("Noted too."),
             timeOf(116), QByteArray(32, 'm'));
    settle();
    QAbstractButton* const back = trailButton();
    QVERIFY(back);
    QScrollBar* const bar = view->verticalScrollBar();
    const auto deleteTheReply = [this](char wire) {
        Air::MessageEffect deletion;
        deletion.kind = Air::MessageEffect::Kind::Delete;
        deletion.anchor = Air::MessageEffect::Anchor::Text;
        deletion.anchorId = QByteArray(32, wire);
        return log->applyEffect(person, deletion, core->getSelfPublicKey()).change
               == SessionChatLog::EffectResult::Change::Deleted;
    };

    // Pressed, it goes to the end.
    clickQuote(lineSaying(QStringLiteral("Noted.")));
    QTRY_VERIFY(centred(lineSaying(first)));
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("Back to the reply"));
    QVERIFY(deleteTheReply('n'));
    QVERIFY(back->isVisible());
    QCOMPARE(back->accessibleName(), QStringLiteral("To the latest messages"));
    settle();
    QTest::mouseClick(back, Qt::LeftButton);
    QTRY_VERIFY(!back->isVisible());
    settle();
    QCOMPARE(bar->value(), bar->maximum());
    QVERIFY(view->replyTrail().empty());

    // The view at the end by itself, the way back is done.
    clickQuote(lineSaying(QStringLiteral("Noted too.")));
    QTRY_VERIFY(centred(lineSaying(second)));
    QVERIFY(deleteTheReply('m'));
    QCOMPARE(back->accessibleName(), QStringLiteral("To the latest messages"));
    settle();
    bar->setValue(bar->maximum());
    QTRY_VERIFY(!back->isVisible());
    QVERIFY(view->replyTrail().empty());
}

/** What the round button is called in Russian, as the owner named it. */
void TestChatQuoteJump::theRoundButtonIsNamedInRussian()
{
    Q_INIT_RESOURCE(translations);
    QTranslator russian;
    QVERIFY(russian.load(QStringLiteral("ru"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&russian);
    const QString back = AirStrings::text(AirStrings::Text::ReplyTrailBack);
    const QString latest = AirStrings::text(AirStrings::Text::ReplyTrailLatest);
    QCoreApplication::removeTranslator(&russian);
    QCOMPARE(back, QStringLiteral("Назад к ответу"));
    QCOMPARE(latest, QStringLiteral("К последним сообщениям"));
}

void TestChatQuoteJump::clearAsTheMenuDoes()
{
    view->clear();
    SystemMessage cleared;
    cleared.messageType = SystemMessageType::cleared;
    cleared.timestamp = QDateTime::fromMSecsSinceEpoch(timeOf(115));
    log->addSystemMessage(cleared);
    settle();
    QVERIFY(!drawsAnyClearedEntry());
}

bool TestChatQuoteJump::drawsAnyClearedEntry() const
{
    const QStringList words{QStringLiteral("Words of entry 0."),
                            QStringLiteral("Words of entry 59."),
                            QStringLiteral("Words of entry 108."),
                            QStringLiteral("Words of entry 109."),
                            QStringLiteral("Fine by me."),
                            QStringLiteral("Do you remember?"),
                            QStringLiteral("What typo?"),
                            QStringLiteral("The newest words.")};
    return std::any_of(words.begin(), words.end(),
                       [this](const QString& entry) { return bool(lineSaying(entry)); });
}

/**
 * KHANDAQ (29.11.2026, inbox #66): what Clear displayed messages cleared away stays away as the
 * view changes height, which brings its bar to the top by itself: when the person comes online
 * the tray of their waiting messages goes, and their messages come.
 */
void TestChatQuoteJump::aClearedTranscriptStaysClearedAsItsViewChangesHeight()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    clearAsTheMenuDoes();
    if (QTest::currentTestFailed()) {
        return;
    }
    for (int i = 0; i < 8; ++i) {
        received(*log, person, QStringLiteral("After the clear %1.").arg(i), timeOf(116 + i));
    }
    settle();
    QCOMPARE(view->verticalScrollBar()->maximum(), 0);
    // Lower than its lines, the bar off the top; then as high as before, the bar at the top.
    host->resize(560, 160);
    settle();
    QVERIFY(view->verticalScrollBar()->maximum() > 0);
    QVERIFY(view->verticalScrollBar()->value() > 0);
    host->resize(560, 480);
    settle();
    view->setPersonOnline(false);
    view->setPersonOnline(true);
    received(*log, person, QStringLiteral("I am online again."), timeOf(124));
    settle();
    QVERIFY(lineSaying(QStringLiteral("After the clear 0.")));
    QVERIFY(lineSaying(QStringLiteral("I am online again.")));
    QVERIFY(!drawsAnyClearedEntry());
}

/** KHANDAQ (29.11.2026, inbox #66): the bar at the top draws what came after the clear only. */
void TestChatQuoteJump::theBarAtTheTopOfAClearedTranscriptDrawsNothingFromBefore()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    clearAsTheMenuDoes();
    if (QTest::currentTestFailed()) {
        return;
    }
    for (int i = 0; i < 30; ++i) {
        received(*log, person, QStringLiteral("After the clear %1.").arg(i), timeOf(116 + i));
    }
    settle();
    QVERIFY(view->verticalScrollBar()->maximum() > 0);
    view->verticalScrollBar()->setValue(view->verticalScrollBar()->minimum());
    settle();
    QVERIFY(lineSaying(QStringLiteral("After the clear 0.")));
    QVERIFY(lineSaying(QStringLiteral("After the clear 29.")));
    QVERIFY(!drawsAnyClearedEntry());
}

/**
 * KHANDAQ (29.11.2026, inbox #66): "Unread messages" that would stand over an entry cleared away
 * does not draw the entries before the clear again.
 */
void TestChatQuoteJump::noUnreadMarkReachesBackOverTheClear()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    clearAsTheMenuDoes();
    if (QTest::currentTestFailed()) {
        return;
    }
    received(*log, person, QStringLiteral("One more word."), timeOf(116));
    settle();
    // Three of theirs unread: the newest, then "Do you remember?" and the 108th, cleared away.
    view->markUnread(3, QDateTime());
    settle();
    QVERIFY(lineSaying(QStringLiteral("One more word.")));
    QVERIFY(!drawsAnyClearedEntry());
}

/**
 * KHANDAQ (29.11.2026, inbox #66): a jump to an entry cleared away (a search, a date, a quote)
 * draws it and the history around it again.
 */
void TestChatQuoteJump::aJumpToAnEntryClearedAwayBringsTheHistoryBack()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open();
    if (QTest::currentTestFailed()) {
        return;
    }
    clearAsTheMenuDoes();
    if (QTest::currentTestFailed()) {
        return;
    }
    view->jumpToIdx(ChatLogIdx(14));
    QTRY_VERIFY(lineSaying(QStringLiteral("The meeting moved to six.")));
    settle();
    QVERIFY(lineSaying(QStringLiteral("Words of entry 15.")));
    QVERIFY(drawsAnyClearedEntry());
}

/**
 * The message a click on the quote brought to the middle, at the height of its light, left to right
 * and right to left; drawn into the folder KHANDAQ_TRANSCRIPT_SHOTS names.
 */
void TestChatQuoteJump::screenshots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TRANSCRIPT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TRANSCRIPT_SHOTS names no folder for the pictures");
    }
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    QVERIFY(QDir().mkpath(folder));
    for (const bool rightToLeft : {false, true}) {
        open(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
        if (QTest::currentTestFailed()) {
            return;
        }
        clickQuote(lineSaying(rightToLeft ? QStringLiteral("سأفعل.") : QStringLiteral("I will.")));
        const QString targetWords = rightToLeft ? QStringLiteral("أحضر الملف الأزرق.")
                                                : QStringLiteral("Bring the blue folder.");
        const ChatLine::Ptr target = lineSaying(targetWords);
        QVERIFY(target);
        QTRY_VERIFY_WITH_TIMEOUT(lightOf(target) >= 1.0, ChatWidget::lightMs);
        const QString name = QStringLiteral("quote-light-%1-light.png")
                                 .arg(rightToLeft ? QStringLiteral("rtl") : QStringLiteral("ltr"));
        const QString path = QDir(folder).filePath(name);
        QVERIFY2(host->grab().toImage().save(path), qPrintable(path));
        cleanup();
    }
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
    TestChatQuoteJump test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatquotejump_test.moc"
