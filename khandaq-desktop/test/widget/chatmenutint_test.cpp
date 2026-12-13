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

// KHANDAQ (01.12.2026, inbox #102): while the menu of a message is open the message stands in the
// selected tint (ChatWidget::tintForMenu): its bubble, the whole album for a part of one, under its
// words; one message at a time, until the menu closes, whatever closes it. So does the bubble of
// every message chosen in Select (ChatWidget::showChoice), where the whole row is the message.

#include "src/chatlog/airbubbleitem.h"
#include "src/chatlog/chatline.h"
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airalbumgrid.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/friend.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/airpinnedbar.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/form/notesform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QClipboard>
#include <QContextMenuEvent>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QGraphicsProxyWidget>
#include <QGraphicsScene>
#include <QHash>
#include <QImage>
#include <QMouseEvent>
#include <QPointer>
#include <QScrollBar>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QVBoxLayout>
#include <QtTest/QtTest>

#include <algorithm>
#include <functional>
#include <memory>
#include <tuple>
#include <utility>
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

Message textAt(const QString& content, qint64 timeMs, const QByteArray& wireId)
{
    Message message;
    message.content = content;
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    message.wireId = wireId;
    return message;
}

/** The first words of the message at i of the chat open makes. */
QString headOf(int i)
{
    return QStringLiteral("Words of entry %1.").arg(i);
}

/** The id the message at i goes on the wire with. */
QByteArray wireIdOf(int i)
{
    return QByteArray::number(i).rightJustified(32, '0');
}

ChatLogIdx idxAt(int i)
{
    return ChatLogIdx(static_cast<size_t>(i));
}

/** What the lines of view stand on, as shown in its scene (AirBubbleItem). */
QVector<const AirBubbleItem*> bubblesOf(const ChatWidget& view)
{
    QVector<const AirBubbleItem*> bubbles;
    // ChatWidget has a scene of its own, which hides the one of the view.
    for (QGraphicsItem* const item : view.QGraphicsView::scene()->items()) {
        const auto* const bubble = qgraphicsitem_cast<const AirBubbleItem*>(item);
        if (bubble && bubble->isVisible()) {
            bubbles.append(bubble);
        }
    }
    return bubbles;
}

/** Those held in the selected fill (ChatLine::setMenuTint). */
QVector<const AirBubbleItem*> tintsOf(const ChatWidget& view)
{
    QVector<const AirBubbleItem*> tints;
    for (const AirBubbleItem* const bubble : bubblesOf(view)) {
        if (bubble->isHeld()) {
            tints.append(bubble);
        }
    }
    return tints;
}

/** Whether bubble is of line. */
bool isOf(const AirBubbleItem& bubble, const ChatLine::Ptr& line)
{
    return line
           && line->sceneBoundingRect().adjusted(-0.5, -0.5, 0.5, 0.5).contains(bubble.box());
}

/** Whether what line stands on is held in the selected fill, and nothing of another line is. */
bool onlyTinted(const ChatWidget& view, const ChatLine::Ptr& line)
{
    const QVector<const AirBubbleItem*> tints = tintsOf(view);
    return !tints.isEmpty()
           && std::all_of(tints.cbegin(), tints.cend(),
                          [&line](const AirBubbleItem* tint) { return isOf(*tint, line); });
}

/** Whether what line stands on is held in the selected fill. */
bool isTinted(const ChatWidget& view, const ChatLine::Ptr& line)
{
    const QVector<const AirBubbleItem*> tints = tintsOf(view);
    return std::any_of(tints.cbegin(), tints.cend(),
                       [&line](const AirBubbleItem* tint) { return isOf(*tint, line); });
}

/** The bubble of line, under its words; null for none drawn. */
const AirBubbleItem* bubbleOf(const ChatWidget& view, const ChatLine::Ptr& line)
{
    const AirBubbleItem* lowest = nullptr;
    for (const AirBubbleItem* const bubble : bubblesOf(view)) {
        if (isOf(*bubble, line) && (!lowest || bubble->zValue() < lowest->zValue())) {
            lowest = bubble;
        }
    }
    return lowest;
}

/** Where the bubble of line stands in view; empty for none drawn. */
QRect bubbleRectOf(const ChatWidget& view, const ChatLine::Ptr& line)
{
    const AirBubbleItem* const bubble = bubbleOf(view, line);
    return bubble ? view.mapFromScene(bubble->box()).boundingRect() : QRect();
}

/** The colour the bubble of line draws with now; none for none drawn. */
QColor fillOf(const ChatWidget& view, const ChatLine::Ptr& line)
{
    const AirBubbleItem* const bubble = bubbleOf(view, line);
    return bubble ? bubble->fill() : QColor();
}

/** How far the light of line has come, 0 to 1; 0 while it has none. */
qreal lightOf(const ChatWidget& view, const ChatLine::Ptr& line)
{
    qreal level = 0.0;
    for (const AirBubbleItem* const bubble : bubblesOf(view)) {
        if (isOf(*bubble, line)) {
            level = qMax(level, bubble->light());
        }
    }
    return level;
}

/** Whether a message is on its way to its place in view (ChatWidget::arrive). */
bool moves(const ChatWidget& view)
{
    const QList<QGraphicsItem*> items = view.QGraphicsView::scene()->items();
    return std::any_of(items.cbegin(), items.cend(), [](const QGraphicsItem* item) {
        return item->opacity() < 1 || !item->transform().isIdentity();
    });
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

/** The pixel of a picture at a point of the widget it shows. */
QColor pixelAt(const QImage& picture, const QPoint& point)
{
    return QColor(picture.pixel(point * picture.devicePixelRatio()));
}

/** The corners of a bubble, inside its radii of 16, clear of its words by its padding. */
std::vector<QPoint> cornersOf(const QRect& bubble)
{
    const QRect inner = bubble.adjusted(6, 6, -7, -7);
    return {inner.topLeft(), inner.topRight(), inner.bottomLeft(), inner.bottomRight()};
}

/** The very corners of a bubble, outside its radii: the ground shows there. */
std::vector<QPoint> outsideOf(const QRect& bubble)
{
    const QRect inner = bubble.adjusted(0, 0, -1, -1);
    return {inner.topLeft(), inner.topRight(), inner.bottomLeft(), inner.bottomRight()};
}

/**
 * Whether menu is there and open. Its pointer is read once, as in closeMenu: GCC's
 * -Wnull-dereference (an error in the strict Windows build) cannot tell that a QPointer which is
 * not null stays so for a second read.
 */
bool isOpen(const QPointer<AirMessagePopup>& menu)
{
    const AirMessagePopup* const popup = menu.data();
    return popup && popup->isVisible();
}

/** Closes menu, when it is there. */
void closeMenu(const QPointer<AirMessagePopup>& menu)
{
    AirMessagePopup* const popup = menu.data();
    if (popup) {
        popup->close();
    }
}
} // namespace

class TestChatMenuTint : public QObject
{
    Q_OBJECT
public:
    explicit TestChatMenuTint(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void cleanup();

    void theBubbleOfAnOpenMenuTakesTheSelectedFill();
    void theTintGoesHoweverTheMenuCloses();
    void theTintIsGoneBeforeTheActionRuns();
    void anotherMenuMovesTheTint();
    void aMessageThatGoesTakesItsMenuAlong();
    void aMenuOnAnyPartTintsTheWholeAlbum();
    void aMenuOfABubbleThatIsAllPictureDarkensIt();
    void aSelectionTheTintWouldHideStaysWithoutIt();
    void theLightOfAJumpGivesWayToTheTint();
    void aThemeSwitchPaintsTheTintAgain();
    void theLogStandsOnTheGroundOfAConversation();
    void theTintKeepsToItsMessageAsTheLinesMove();
    void linesDrawnAnewKeepTheTintToItsMessage();
    void aChatLeftOrClearedClosesItsMenu();
    void aTranscriptThatGoesFirstLeavesTheMenuBe();
    void aRightClickAndTheMenuKeyTintTheMessageUnderThem();
    void aPointIsOfAMessageAtItsBubbleOnly();
    void theBubblesOfChosenMessagesStandInTheSelectedFill();
    void linesDrawnAnewAreAsChosenAsTheirMessages();
    void aClickAnywhereInARowChoosesItsMessageInSelect();
    void copyLinkWearsTheIconOfALink();
    void copyLinkOfACaptionCopiesTheLinkPressed();
    void screenshots();

private:
    /** A chat with a person of count messages, theirs and ours by turns; the third is long. */
    void open(int count);
    /** Waits until the view lays its lines out no more, on a timer, and each is in its place. */
    void settle();
    /** The line of the message at i of the chat open makes; null for none drawn. */
    ChatLine::Ptr lineAt(int i) const;
    /** An album of three photos comes, with words under it or none; its parts, the words last. */
    std::vector<ChatLogIdx> receiveAlbum(bool withWords);
    /** The line that draws an album; null for none. */
    ChatLine::Ptr albumLine() const;
    /** Where the lines of the view stand in it, in their order. */
    std::vector<QRect> places() const;
    /** Opens a menu of one action, run, as the menu of the message at idx. */
    QPointer<AirMessagePopup> openMenu(ChatLogIdx idx,
                                       const std::function<void()>& run = std::function<void()>());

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

void TestChatMenuTint::initTestCase()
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

void TestChatMenuTint::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

void TestChatMenuTint::cleanup()
{
    view = nullptr;
    host.reset();
    log.reset();
    if (settings) {
        settings->setThemeMode(Settings::ThemeMode::Light);
    }
}

void TestChatMenuTint::open(int count)
{
    view = nullptr;
    host.reset();
    log.reset(new SessionChatLog(*core, friendList, groupList));
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - (count + 10) * 60000LL;
    for (int i = 0; i < count; ++i) {
        QString words = headOf(i);
        if (i == 2) {
            words += QStringLiteral(" It goes on for some lines.").repeated(8);
        }
        const Message message = textAt(words, start + i * 60000LL, wireIdOf(i));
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
                          host.get(), ChatWidget::Kind::Person);
    layout->addWidget(view);
    host->resize(560, 640);
    host->show();
    QVERIFY(QTest::qWaitForWindowExposed(host.get()));
    settle();
    QVERIFY(lineAt(count - 1));
    QVERIFY(tintsOf(*view).isEmpty());
}

void TestChatMenuTint::settle()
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
        const bool steady = scene == lastScene && value == lastValue && !moves(*view);
        steadyFor = steady ? steadyFor + 1 : 0;
        lastScene = scene;
        lastValue = value;
    }
    QVERIFY2(steadyFor >= 3, "The transcript kept laying its lines out");
}

ChatLine::Ptr TestChatMenuTint::lineAt(int i) const
{
    return lineSaying(*view, headOf(i));
}

std::vector<ChatLogIdx> TestChatMenuTint::receiveAlbum(bool withWords)
{
    std::vector<ChatLogIdx> parts;
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x41');
    tag.count = 3;
    tag.hasCaption = withWords;
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        ToxFile photo(static_cast<uint32_t>(30 + index), 0,
                      QStringLiteral("sea %1.jpg").arg(index), QString(), 64000,
                      ToxFile::RECEIVING);
        photo.resumeFileId = Air::Album::makeTag(tag);
        parts.push_back(log->getNextIdx());
        log->onFileUpdated(person, photo);
    }
    if (withWords) {
        tag.index = -1;
        parts.push_back(log->getNextIdx());
        log->onMessageReceived(person,
                               textAt(QStringLiteral("At the sea"),
                                      QDateTime::currentMSecsSinceEpoch(),
                                      Air::Album::makeTag(tag)));
    }
    return parts;
}

ChatLine::Ptr TestChatMenuTint::albumLine() const
{
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        // The grid stands in the second part of its entry, as a file does (renderAlbum).
        const auto* const proxy =
            line ? qobject_cast<ChatLineContentProxy*>(line->getContent(1)) : nullptr;
        if (proxy && qobject_cast<AirAlbumGrid*>(proxy->getWidget())) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

std::vector<QRect> TestChatMenuTint::places() const
{
    std::vector<QRect> places_;
    for (const ChatLine::Ptr& line : view->spokenLines()) {
        places_.push_back(view->viewportRectOf(*line));
    }
    return places_;
}

QPointer<AirMessagePopup> TestChatMenuTint::openMenu(ChatLogIdx idx,
                                                     const std::function<void()>& run)
{
    auto* const menu = new AirMessagePopup(host.get());
    QVector<AirMessagePopup::Action> actions;
    actions.append(AirMessagePopup::Action(QStringLiteral("copy"), 0, QStringLiteral("Action"),
                                           false, false, run));
    menu->setActions(actions);
    menu->popup(host->mapToGlobal(QPoint(40, 40)));
    view->tintForMenu(idx, menu);
    return QPointer<AirMessagePopup>(menu);
}

/**
 * The bubble of the message, in its own shape, stands in the selected colour of its side while its
 * menu is open, one line or several, its words over it; no other bubble does, the ground stays as
 * it is, and nothing moves for it.
 */
void TestChatMenuTint::theBubbleOfAnOpenMenuTakesTheSelectedFill()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const AirStyle& air = AirStyle::instance();
    const QColor ground = air.color(AirTokens::Color::Bg);
    // Theirs of one line, theirs of several, ours; with the one under it, of the other side.
    for (const int i : {4, 2, 3}) {
        const bool own = i % 2 != 0;
        const QColor rest = air.color(own ? AirTokens::Color::BubbleOwn
                                          : AirTokens::Color::BubbleOther);
        const QColor selected = air.color(own ? AirTokens::Color::BubbleOwnSelected
                                              : AirTokens::Color::BubbleOtherSelected);
        const QColor restBelow = air.color(own ? AirTokens::Color::BubbleOther
                                               : AirTokens::Color::BubbleOwn);
        QVERIFY(selected.name() != rest.name() && selected.name() != ground.name());
        const ChatLine::Ptr line = lineAt(i);
        const ChatLine::Ptr below = lineAt(i + 1);
        QVERIFY(line && below);
        const QRect bubble = bubbleRectOf(*view, line);
        const QRect next = bubbleRectOf(*view, below);
        QVERIFY(!bubble.isEmpty() && !next.isEmpty());
        for (const QPoint& corner : cornersOf(bubble)) {
            QVERIFY(view->viewport()->rect().contains(corner));
        }
        const QRectF sceneBefore = view->sceneRect();
        const int valueBefore = view->verticalScrollBar()->value();
        const std::vector<QRect> placesBefore = places();

        const QPointer<AirMessagePopup> menu = openMenu(idxAt(i));
        QVERIFY(isOpen(menu));
        QVERIFY(onlyTinted(*view, line));
        QCOMPARE(tintsOf(*view).size(), 1);
        // It comes in the tap time.
        QTRY_COMPARE(fillOf(*view, line), selected);
        const QImage shown = view->viewport()->grab().toImage();
        for (const QPoint& corner : cornersOf(bubble)) {
            QCOMPARE(pixelAt(shown, corner).name(), selected.name());
        }
        for (const QPoint& corner : outsideOf(bubble)) {
            QCOMPARE(pixelAt(shown, corner).name(), ground.name());
        }
        for (const QPoint& corner : cornersOf(next)) {
            QCOMPARE(pixelAt(shown, corner).name(), restBelow.name());
        }
        bool wordsShow = false;
        const QRectF words = line->getContent(1)->sceneBoundingRect();
        const QRect box = view->mapFromScene(words).boundingRect().intersected(
            view->viewport()->rect());
        for (int y = box.top(); y <= box.bottom() && !wordsShow; ++y) {
            for (int x = box.left(); x <= box.right() && !wordsShow; ++x) {
                wordsShow = qGray(pixelAt(shown, QPoint(x, y)).rgb()) < 128;
            }
        }
        QVERIFY2(wordsShow, "The words do not show over the tint");

        // Nothing moved.
        QCOMPARE(view->sceneRect(), sceneBefore);
        QCOMPARE(view->verticalScrollBar()->value(), valueBefore);
        QVERIFY(places() == placesBefore);

        closeMenu(menu);
        QVERIFY(tintsOf(*view).isEmpty());
        QTRY_COMPARE(fillOf(*view, line), rest);
        const QImage after = view->viewport()->grab().toImage();
        for (const QPoint& corner : cornersOf(bubble)) {
            QCOMPARE(pixelAt(after, corner).name(), rest.name());
        }
        QTRY_VERIFY(!menu);
    }
}

/** Escape, a click outside, and the menu gone by itself, by the system or with its parent. */
void TestChatMenuTint::theTintGoesHoweverTheMenuCloses()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    using Way = std::pair<QString, std::function<void(AirMessagePopup*)>>;
    const std::vector<Way> ways{
        Way(QStringLiteral("Escape"),
            [](AirMessagePopup* menu) { QTest::keyClick(menu, Qt::Key_Escape); }),
        Way(QStringLiteral("a click outside"),
            [](AirMessagePopup* menu) {
                const QPoint outside(-20, -20);
                QMouseEvent press(QEvent::MouseButtonPress, outside, menu->mapToGlobal(outside),
                                  Qt::LeftButton, Qt::LeftButton, Qt::NoModifier);
                QCoreApplication::sendEvent(menu, &press);
            }),
        Way(QStringLiteral("closed"), [](AirMessagePopup* menu) { menu->close(); }),
        Way(QStringLiteral("hidden"), [](AirMessagePopup* menu) { menu->hide(); }),
        Way(QStringLiteral("deleted"), [](AirMessagePopup* menu) { delete menu; }),
    };
    for (const Way& way : ways) {
        const QPointer<AirMessagePopup> menu = openMenu(idxAt(3));
        QVERIFY2(isOpen(menu), qPrintable(way.first));
        QVERIFY2(onlyTinted(*view, lineAt(3)), qPrintable(way.first));
        way.second(menu.data());
        QTRY_VERIFY2(tintsOf(*view).isEmpty(), qPrintable(way.first));
        QTRY_VERIFY2(!isOpen(menu), qPrintable(way.first));
        delete menu.data();
        // A layout after it brings none back.
        host->resize(host->width() - 10, host->height());
        settle();
        QVERIFY2(tintsOf(*view).isEmpty(), qPrintable(way.first));
    }
}

/** An action runs once its menu is gone, and the tint with it. */
void TestChatMenuTint::theTintIsGoneBeforeTheActionRuns()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    bool ran = false;
    bool tintedAsItRan = true;
    const QPointer<AirMessagePopup> menu = openMenu(idxAt(3), [this, &ran, &tintedAsItRan] {
        ran = true;
        tintedAsItRan = !tintsOf(*view).isEmpty();
        // As Delete does.
        log->deleteEntry(idxAt(3));
    });
    QVERIFY(onlyTinted(*view, lineAt(3)));
    const AirMessagePopup* const popup = menu.data();
    QVERIFY(popup);
    const QVector<AirMessageMenuRow*> rows = popup->actionRows();
    QCOMPARE(rows.size(), 1);
    rows.first()->click();
    QTRY_VERIFY(ran);
    QVERIFY(!tintedAsItRan);
    QTRY_VERIFY(!menu);
    QVERIFY(!lineAt(3));
    QVERIFY(tintsOf(*view).isEmpty());
}

/** One message at a time; a menu whose place another one took takes no tint away as it goes. */
void TestChatMenuTint::anotherMenuMovesTheTint()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const QPointer<AirMessagePopup> first = openMenu(idxAt(1));
    QVERIFY(onlyTinted(*view, lineAt(1)));
    const QPointer<AirMessagePopup> second = openMenu(idxAt(4));
    QVERIFY(onlyTinted(*view, lineAt(4)));
    closeMenu(first);
    QVERIFY(onlyTinted(*view, lineAt(4)));
    QTRY_VERIFY(!first);
    QVERIFY(onlyTinted(*view, lineAt(4)));
    closeMenu(second);
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_VERIFY(!second);

    // A menu that is not open tints nothing.
    AirMessagePopup notOpen(host.get());
    view->tintForMenu(idxAt(1), &notOpen);
    QVERIFY(tintsOf(*view).isEmpty());
    view->tintForMenu(idxAt(1), nullptr);
    QVERIFY(tintsOf(*view).isEmpty());
}

/**
 * A message deleted here, or retracted by its author, while its menu is open takes the menu along:
 * nothing is tinted in its place. Another message that goes leaves the menu and the tint be.
 */
void TestChatMenuTint::aMessageThatGoesTakesItsMenuAlong()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    QPointer<AirMessagePopup> menu = openMenu(idxAt(1));
    QVERIFY(log->deleteEntry(idxAt(0)));
    settle();
    QVERIFY(isOpen(menu));
    QVERIFY(onlyTinted(*view, lineAt(1)));

    QVERIFY(log->deleteEntry(idxAt(1)));
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_VERIFY(!menu);
    settle();
    QVERIFY(!lineAt(1));
    QVERIFY(tintsOf(*view).isEmpty());

    menu = openMenu(idxAt(4));
    QVERIFY(onlyTinted(*view, lineAt(4)));
    Air::MessageEffect retraction;
    retraction.kind = Air::MessageEffect::Kind::Delete;
    retraction.anchor = Air::MessageEffect::Anchor::Text;
    retraction.anchorId = wireIdOf(4);
    QVERIFY(log->applyEffect(person, retraction, core->getSelfPublicKey()).change
            == SessionChatLog::EffectResult::Change::Deleted);
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_VERIFY(!menu);
    settle();
    QVERIFY(!lineAt(4));
    QVERIFY(tintsOf(*view).isEmpty());
}

/** One line draws an album with its caption: it is tinted whole, whatever part the menu is of. */
void TestChatMenuTint::aMenuOnAnyPartTintsTheWholeAlbum()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(3);
    if (QTest::currentTestFailed()) {
        return;
    }
    const std::vector<ChatLogIdx> parts = receiveAlbum(true);
    QTRY_VERIFY(view->albumGridAt(parts.front()) != nullptr);
    settle();
    const ChatLine::Ptr album = albumLine();
    QVERIFY(album);
    for (const ChatLogIdx part : parts) {
        const QPointer<AirMessagePopup> menu = openMenu(part);
        QVERIFY(onlyTinted(*view, album));
        QVERIFY(album->bubbleRect().adjusted(-0.5, -0.5, 0.5, 0.5).contains(
            album->getContent(1)->sceneBoundingRect()));
        closeMenu(menu);
        QVERIFY(tintsOf(*view).isEmpty());
        QTRY_VERIFY(!menu);
        // KHANDAQ (#102): and a jump to any part of it lights it whole.
        view->showEntry(part);
        QTRY_VERIFY(lightOf(*view, album) > 0);
    }
    QPointer<AirMessagePopup> menu = openMenu(idxAt(1));
    QVERIFY(onlyTinted(*view, lineAt(1)));
    closeMenu(menu);
    QTRY_VERIFY(!menu);

    // The photo whose line draws it goes: so does the menu, and what is left has no tint.
    menu = openMenu(parts.front());
    QVERIFY(onlyTinted(*view, album));
    QVERIFY(log->deleteEntry(parts.front()));
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_VERIFY(!menu);
    settle();
    QVERIFY(tintsOf(*view).isEmpty());
}

/**
 * A bubble that is all picture, as an album without words, takes the scrim over its picture and in
 * its own shape; one with words under it has none.
 */
void TestChatMenuTint::aMenuOfABubbleThatIsAllPictureDarkensIt()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(2);
    if (QTest::currentTestFailed()) {
        return;
    }
    const AirStyle& air = AirStyle::instance();
    const QColor ground = air.color(AirTokens::Color::Bg);
    const std::vector<ChatLogIdx> parts = receiveAlbum(false);
    QTRY_VERIFY(view->albumGridAt(parts.front()) != nullptr);
    settle();
    const ChatLine::Ptr album = albumLine();
    QVERIFY(album);
    const AirBubbleItem* const veil = album->veilItem();
    if (!veil) {
        QFAIL("Nothing would cover the picture");
    }
    QCOMPARE(veil->box(), album->bubbleRect());
    QCOMPARE(veil->fill().alpha(), 0);
    const QRect bubble = bubbleRectOf(*view, album);
    // In the first photo of the grid.
    const QPoint inPhoto = bubble.topLeft() + QPoint(bubble.width() / 8, bubble.height() / 8);
    QVERIFY(view->viewport()->rect().contains(bubble));
    const QImage before = view->viewport()->grab().toImage();

    const QPointer<AirMessagePopup> menu = openMenu(parts.front());
    QVERIFY(onlyTinted(*view, album));
    QTRY_COMPARE(veil->fill(), air.color(AirTokens::Color::Scrim));
    const QImage shown = view->viewport()->grab().toImage();
    QVERIFY(qGray(pixelAt(shown, inPhoto).rgb()) < qGray(pixelAt(before, inPhoto).rgb()));
    for (const QPoint& corner : outsideOf(bubble)) {
        QCOMPARE(pixelAt(shown, corner).name(), ground.name());
    }
    closeMenu(menu);
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_COMPARE(veil->fill().alpha(), 0);
    const QImage after = view->viewport()->grab().toImage();
    QCOMPARE(pixelAt(after, inPhoto).name(), pixelAt(before, inPhoto).name());
    QTRY_VERIFY(!menu);

    // The light of a jump darkens it the same way.
    view->showEntry(parts.front());
    QTRY_COMPARE(veil->fill(), air.color(AirTokens::Color::Scrim));

    // A bubble of words only has nothing over them, nor has one with words under its pictures.
    const ChatLine::Ptr words = lineAt(1);
    QVERIFY(words);
    QVERIFY(!words->veilItem());
    open(2);
    if (QTest::currentTestFailed()) {
        return;
    }
    const std::vector<ChatLogIdx> captioned = receiveAlbum(true);
    QTRY_VERIFY(view->albumGridAt(captioned.front()) != nullptr);
    settle();
    const ChatLine::Ptr withWords = albumLine();
    QVERIFY(withWords);
    QVERIFY(!withWords->veilItem());
}

/**
 * Words selected as the focus draws them would go under the tint: their bubble has none. Once the
 * menu has the focus they are drawn lighter, and both show.
 */
void TestChatMenuTint::aSelectionTheTintWouldHideStaysWithoutIt()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr line = lineAt(4);
    QVERIFY(line);
    ChatLineContent* const words = line->getContent(1);
    QVERIFY(!words->menuTintHidesSelection());
    words->selectionDoubleClick(words->sceneBoundingRect().topLeft() + QPointF(4, 8));
    const QString selectedWords = words->getSelectedText();
    QVERIFY(!selectedWords.isEmpty());

    words->selectionFocusChanged(true);
    QPointer<AirMessagePopup> menu = openMenu(idxAt(4));
    QVERIFY(isOpen(menu));
    QVERIFY(tintsOf(*view).isEmpty());
    closeMenu(menu);
    QTRY_VERIFY(!menu);

    // The words of another message leave the tint of this one be.
    menu = openMenu(idxAt(2));
    QVERIFY(onlyTinted(*view, lineAt(2)));
    closeMenu(menu);
    QTRY_VERIFY(!menu);

    words->selectionFocusChanged(false);
    menu = openMenu(idxAt(4));
    QVERIFY(onlyTinted(*view, line));
    QCOMPARE(words->getSelectedText(), selectedWords);
    closeMenu(menu);
    QTRY_VERIFY(!menu);

    words->selectionFocusChanged(true);
    words->selectionCleared();
    menu = openMenu(idxAt(4));
    QVERIFY(onlyTinted(*view, line));
    closeMenu(menu);
}

/**
 * The menu of the message a jump led to ends its light; a light elsewhere goes on, and one that
 * starts while the menu is open goes with the tint, the bubble in one fill.
 */
void TestChatMenuTint::theLightOfAJumpGivesWayToTheTint()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr line = lineAt(3);
    const ChatLine::Ptr other = lineAt(5);
    QVERIFY(line && other);
    view->showEntry(idxAt(3));
    QTRY_VERIFY(lightOf(*view, line) > 0);
    QPointer<AirMessagePopup> menu = openMenu(idxAt(3));
    QVERIFY(onlyTinted(*view, line));
    QCOMPARE(lightOf(*view, line), 0.0);
    QTest::qWait(150);
    QCOMPARE(lightOf(*view, line), 0.0);

    view->showEntry(idxAt(3));
    QTRY_VERIFY(lightOf(*view, line) > 0);
    QVERIFY(onlyTinted(*view, line));
    closeMenu(menu);
    QVERIFY(tintsOf(*view).isEmpty());
    QVERIFY(lightOf(*view, line) > 0);
    QTRY_VERIFY(!menu);

    view->showEntry(idxAt(5));
    QTRY_VERIFY(lightOf(*view, other) > 0);
    menu = openMenu(idxAt(3));
    QVERIFY(onlyTinted(*view, line));
    QVERIFY(lightOf(*view, other) > 0);
    QTRY_VERIFY_WITH_TIMEOUT(lightOf(*view, other) <= 0, 2 * ChatWidget::lightMs + 1000);
    QVERIFY(onlyTinted(*view, line));
    closeMenu(menu);
}

/** The tint takes the colour of the theme the interface turns to while the menu is open. */
void TestChatMenuTint::aThemeSwitchPaintsTheTintAgain()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const QPointer<AirMessagePopup> menu = openMenu(idxAt(3));
    QVERIFY(onlyTinted(*view, lineAt(3)));
    // Ours.
    const QColor light = AirStyle::instance().color(AirTokens::Color::BubbleOwnSelected);
    QTRY_COMPARE(fillOf(*view, lineAt(3)), light);
    settings->setThemeMode(Settings::ThemeMode::Dark);
    QVERIFY(AirStyle::instance().isDark());
    const QColor dark = AirStyle::instance().color(AirTokens::Color::BubbleOwnSelected);
    QVERIFY(dark != light);
    QVERIFY(onlyTinted(*view, lineAt(3)));
    QCOMPARE(fillOf(*view, lineAt(3)), dark);
    QVERIFY(isOpen(menu));
    closeMenu(menu);
    QVERIFY(tintsOf(*view).isEmpty());
}

/**
 * KHANDAQ (task 16, stage 2b, part 3): the log stands on chat-ground, the ground of a conversation a theme or Your
 * colours set, not on the ground of the window: High contrast has a ground of its own.
 */
void TestChatMenuTint::theLogStandsOnTheGroundOfAConversation()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const AirStyle& air = AirStyle::instance();
    QCOMPARE(view->backgroundBrush().color(), air.color(AirTokens::Color::ChatGround));
    // Air again whatever happens below, so the next test finds the theme it expects.
    struct AirAgain
    {
        Settings& held;
        ~AirAgain()
        {
            held.setAppearanceTheme(QStringLiteral("air"));
        }
    } airAgain{*settings};
    settings->setAppearanceTheme(QStringLiteral("contrast"));
    QVERIFY(air.color(AirTokens::Color::ChatGround) != air.color(AirTokens::Color::Bg));
    QCOMPARE(view->backgroundBrush().color(), air.color(AirTokens::Color::ChatGround));
    AppearanceDocument::Colours colours;
    colours.base = QStringLiteral("air");
    colours.light.insert(QStringLiteral("ground"), QStringLiteral("#f6eef0"));
    colours.dark.insert(QStringLiteral("ground"), QStringLiteral("#1b1214"));
    settings->applyAppearanceColours(colours);
    QCOMPARE(view->backgroundBrush().color().name(),
             air.isDark() ? QStringLiteral("#1b1214") : QStringLiteral("#f6eef0"));
    settings->setAppearanceTheme(QStringLiteral("air"));
    QCOMPARE(view->backgroundBrush().color(), air.color(AirTokens::Color::Bg));
}

/** A window that narrows, and a message that comes, move the bubble: the tint goes with it. */
void TestChatMenuTint::theTintKeepsToItsMessageAsTheLinesMove()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const ChatLine::Ptr line = lineAt(4);
    const QPointer<AirMessagePopup> menu = openMenu(idxAt(4));
    QVERIFY(onlyTinted(*view, line));
    const QRectF before = line->sceneBoundingRect();
    host->resize(380, 640);
    settle();
    QVERIFY(line->sceneBoundingRect().width() < before.width());
    // The long message over it takes more lines.
    QVERIFY(line->sceneBoundingRect().top() > before.top());
    QVERIFY(onlyTinted(*view, line));

    log->onMessageReceived(person, textAt(QStringLiteral("The newest words."),
                                          QDateTime::currentMSecsSinceEpoch(), QByteArray()));
    settle();
    QVERIFY(lineSaying(*view, QStringLiteral("The newest words.")));
    QVERIFY(lineAt(4) == line);
    QVERIFY(onlyTinted(*view, line));
    closeMenu(menu);
    QVERIFY(tintsOf(*view).isEmpty());
}

/**
 * The lines drawn are those of a while: the line of the message goes as they move, and the tint
 * with it, to no other message; drawn again with the menu still open, it has it again.
 */
void TestChatMenuTint::linesDrawnAnewKeepTheTintToItsMessage()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(400);
    if (QTest::currentTestFailed()) {
        return;
    }
    const std::weak_ptr<ChatLine> drawnFirst = lineAt(399);
    const QPointer<AirMessagePopup> menu = openMenu(idxAt(399));
    QVERIFY(onlyTinted(*view, lineAt(399)));

    // Far up, by one jump and another: the lines at the end are drawn no more.
    for (const int i : {200, 20}) {
        view->jumpToIdx(idxAt(i));
        QTRY_VERIFY(lineAt(i));
        settle();
    }
    QVERIFY(!lineAt(399));
    QVERIFY(tintsOf(*view).isEmpty());
    QVERIFY(isOpen(menu));

    view->jumpToIdx(idxAt(399));
    QTRY_VERIFY(lineAt(399));
    settle();
    QVERIFY(drawnFirst.lock() != lineAt(399));
    QVERIFY(onlyTinted(*view, lineAt(399)));
    closeMenu(menu);
    QVERIFY(tintsOf(*view).isEmpty());
}

/** Another chat takes the place of this one, or its view is cleared, with a menu open. */
void TestChatMenuTint::aChatLeftOrClearedClosesItsMenu()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    QPointer<AirMessagePopup> menu = openMenu(idxAt(3));
    QVERIFY(onlyTinted(*view, lineAt(3)));
    view->hide();
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_VERIFY(!menu);
    view->show();
    settle();
    QVERIFY(lineAt(3));
    QVERIFY(tintsOf(*view).isEmpty());

    menu = openMenu(idxAt(3));
    QVERIFY(onlyTinted(*view, lineAt(3)));
    view->clear();
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_VERIFY(!menu);
    QVERIFY(tintsOf(*view).isEmpty());

    // With the chat itself its menu goes too.
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    menu = openMenu(idxAt(3));
    QVERIFY(onlyTinted(*view, lineAt(3)));
    view = nullptr;
    host.reset();
    QVERIFY(!menu);
}

/** A menu that outlives the transcript closes without it. */
void TestChatMenuTint::aTranscriptThatGoesFirstLeavesTheMenuBe()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    auto* const popup = new AirMessagePopup(nullptr);
    const QPointer<AirMessagePopup> menu(popup);
    QVector<AirMessagePopup::Action> actions;
    actions.append(AirMessagePopup::Action(QStringLiteral("copy"), 0, QStringLiteral("Action"),
                                           false, false, std::function<void()>()));
    popup->setActions(actions);
    popup->popup(QPoint(40, 40));
    view->tintForMenu(idxAt(3), popup);
    QVERIFY(onlyTinted(*view, lineAt(3)));
    view = nullptr;
    host.reset();
    QVERIFY(isOpen(menu));
    closeMenu(menu);
    QTRY_VERIFY(!menu);
}

/**
 * The menu of a message as its chat opens it (GenericChatForm::showMessageMenu), in Saved Messages:
 * by a right click and by the menu key, until it closes or the note goes.
 */
void TestChatMenuTint::aRightClickAndTheMenuKeyTintTheMessageUnderThem()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    NotesChat chat;
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<SessionChatLog> notes =
        makeNotesLog(nullptr, dispatcher, *core, friendList, groupList);
    for (int i = 0; i < 4; ++i) {
        std::ignore = dispatcher.sendMessage(false, headOf(i));
    }
    NotesForm form(*core, chat, *notes, dispatcher, *documents, *smileys, *settings, style,
                   messages, friendList, groupList);
    form.resize(640, 480);
    // GenericChatForm::show puts a form into the window's layout; the test shows it alone.
    form.setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(&form));
    ChatWidget* const transcript = form.findChild<ChatWidget*>();
    QVERIFY(transcript);
    QTRY_VERIFY(lineSaying(*transcript, headOf(3)));
    QTest::qWait(200);

    const auto lineOf = [transcript](int i) { return lineSaying(*transcript, headOf(i)); };
    // Where the bubble of the note at i stands; a point of no message would open the menu of the
    // chat, which runs a loop of its own.
    const auto pointOf = [transcript, &lineOf](int i) -> QPoint {
        const QRect bubble = bubbleRectOf(*transcript, lineOf(i));
        const QPoint point = bubble.isEmpty() ? QPoint(-1, -1) : bubble.center();
        ChatLogIdx entry{0};
        return transcript->entryAtGlobalPos(transcript->mapToGlobal(point), entry)
                       && entry == idxAt(i)
                   ? point
                   : QPoint(-1, -1);
    };
    const auto menuOf = [&form] {
        return QPointer<AirMessagePopup>(form.findChild<AirMessagePopup*>());
    };

    QPoint point = pointOf(1);
    QVERIFY(point.y() >= 0);
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point,
                                 transcript->viewport()->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    QPointer<AirMessagePopup> menu = menuOf();
    QVERIFY(isOpen(menu));
    QVERIFY(onlyTinted(*transcript, lineOf(1)));
    QTest::keyClick(menu.data(), Qt::Key_Escape);
    QTRY_VERIFY(!menu);
    QVERIFY(tintsOf(*transcript).isEmpty());

    // The menu key (Shift+F10) goes to the widget with the focus. It points at no bubble: the
    // message is that of the row.
    point = pointOf(2);
    QVERIFY(point.y() >= 0);
    point.setX(1);
    ChatLogIdx none{0};
    QVERIFY(!transcript->entryAtGlobalPos(transcript->mapToGlobal(point), none));
    QContextMenuEvent menuKey(QContextMenuEvent::Keyboard, point, transcript->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript, &menuKey);
    menu = menuOf();
    QVERIFY(isOpen(menu));
    QVERIFY(onlyTinted(*transcript, lineOf(2)));

    QVERIFY(dispatcher.removeNote(idxAt(2)));
    QVERIFY(tintsOf(*transcript).isEmpty());
    QTRY_VERIFY(!menu);
    QVERIFY(!lineOf(2));
}

/**
 * Outside Select the ground beside a bubble is of no message; while messages are chosen the whole
 * row is.
 */
void TestChatMenuTint::aPointIsOfAMessageAtItsBubbleOnly()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const auto entryAt = [this](const QPoint& point) {
        ChatLogIdx idx{0};
        return view->entryAtGlobalPos(view->mapToGlobal(point), idx) ? static_cast<int>(idx.get())
                                                                     : -1;
    };
    // Theirs at the start edge, ours at the end edge.
    for (const int i : {3, 4}) {
        const QRect bubble = bubbleRectOf(*view, lineAt(i));
        QVERIFY(!bubble.isEmpty());
        const int edge = i % 2 != 0 ? 1 : view->viewport()->width() - 2;
        const QPoint beside(edge, bubble.center().y());
        QVERIFY(!bubble.contains(beside));
        QCOMPARE(entryAt(bubble.center()), i);
        QCOMPARE(entryAt(QPoint(bubble.left() + 1, bubble.center().y())), i);
        QCOMPARE(entryAt(beside), -1);
        view->showChoice(true, {idxAt(0)});
        QCOMPARE(entryAt(bubble.center()), i);
        QCOMPARE(entryAt(beside), i);
        view->showChoice(false, {});
        QCOMPARE(entryAt(beside), -1);
        QCOMPARE(entryAt(bubble.center()), i);
    }
}

/**
 * In Select the bubbles of the chosen messages stand in the selected fill of their side, the row
 * beside them has no ground; a menu that closes over one leaves it as chosen as it was.
 */
void TestChatMenuTint::theBubblesOfChosenMessagesStandInTheSelectedFill()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(6);
    if (QTest::currentTestFailed()) {
        return;
    }
    const AirStyle& air = AirStyle::instance();
    view->showChoice(true, {idxAt(1), idxAt(4)});
    QCOMPARE(tintsOf(*view).size(), 2);
    QVERIFY(isTinted(*view, lineAt(1)) && isTinted(*view, lineAt(4)));
    QTRY_COMPARE(fillOf(*view, lineAt(1)), air.color(AirTokens::Color::BubbleOwnSelected));
    QTRY_COMPARE(fillOf(*view, lineAt(4)), air.color(AirTokens::Color::BubbleOtherSelected));
    QCOMPARE(fillOf(*view, lineAt(3)), air.color(AirTokens::Color::BubbleOwn));
    const QImage shown = view->viewport()->grab().toImage();
    for (const int i : {1, 4}) {
        const QRect bubble = bubbleRectOf(*view, lineAt(i));
        const int edge = i % 2 != 0 ? 1 : view->viewport()->width() - 2;
        QCOMPARE(pixelAt(shown, QPoint(edge, bubble.center().y())).name(),
                 air.color(AirTokens::Color::Bg).name());
    }

    QPointer<AirMessagePopup> menu = openMenu(idxAt(1));
    QVERIFY(isTinted(*view, lineAt(1)));
    closeMenu(menu);
    QTRY_VERIFY(!menu);
    QCOMPARE(tintsOf(*view).size(), 2);
    QVERIFY(isTinted(*view, lineAt(1)));
    menu = openMenu(idxAt(3));
    QCOMPARE(tintsOf(*view).size(), 3);
    closeMenu(menu);
    QTRY_VERIFY(!menu);
    QCOMPARE(tintsOf(*view).size(), 2);

    view->showChoice(true, {idxAt(4)});
    QVERIFY(onlyTinted(*view, lineAt(4)));
    QTRY_COMPARE(fillOf(*view, lineAt(1)), air.color(AirTokens::Color::BubbleOwn));
    view->showChoice(false, {});
    QVERIFY(tintsOf(*view).isEmpty());
    QTRY_COMPARE(fillOf(*view, lineAt(4)), air.color(AirTokens::Color::BubbleOther));
}

/** The lines drawn are those of a while: one drawn anew is as chosen as its message is. */
void TestChatMenuTint::linesDrawnAnewAreAsChosenAsTheirMessages()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    open(400);
    if (QTest::currentTestFailed()) {
        return;
    }
    const std::weak_ptr<ChatLine> drawnFirst = lineAt(399);
    view->showChoice(true, {idxAt(399), idxAt(20)});
    QVERIFY(onlyTinted(*view, lineAt(399)));
    for (const int i : {200, 20}) {
        view->jumpToIdx(idxAt(i));
        QTRY_VERIFY(lineAt(i));
        settle();
    }
    QVERIFY(!lineAt(399));
    QVERIFY(onlyTinted(*view, lineAt(20)));
    view->jumpToIdx(idxAt(399));
    QTRY_VERIFY(lineAt(399));
    settle();
    QVERIFY(drawnFirst.lock() != lineAt(399));
    QVERIFY(isTinted(*view, lineAt(399)));
    QCOMPARE(fillOf(*view, lineAt(399)),
             AirStyle::instance().color(AirTokens::Color::BubbleOwnSelected));
}

/**
 * Select as a chat starts it, from the menu of a message: then a click anywhere in a row, beside
 * its bubble too, chooses its message or takes it away, and the last one taken away ends it.
 */
void TestChatMenuTint::aClickAnywhereInARowChoosesItsMessageInSelect()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    NotesChat chat;
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<SessionChatLog> notes =
        makeNotesLog(nullptr, dispatcher, *core, friendList, groupList);
    for (int i = 0; i < 4; ++i) {
        std::ignore = dispatcher.sendMessage(false, headOf(i));
    }
    NotesForm form(*core, chat, *notes, dispatcher, *documents, *smileys, *settings, style,
                   messages, friendList, groupList);
    form.resize(640, 480);
    form.setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(&form));
    ChatWidget* const transcript = form.findChild<ChatWidget*>();
    AirSelectionGutter* const gutter = form.findChild<AirSelectionGutter*>();
    QVERIFY(transcript);
    QVERIFY(gutter);
    QTRY_VERIFY(lineSaying(*transcript, headOf(3)));
    QTest::qWait(200);
    const auto lineOf = [transcript](int i) { return lineSaying(*transcript, headOf(i)); };

    const QPoint point = bubbleRectOf(*transcript, lineOf(1)).center();
    ChatLogIdx entry{0};
    // A point of no message would open the menu of the chat, which runs a loop of its own.
    QVERIFY(transcript->entryAtGlobalPos(transcript->mapToGlobal(point), entry));
    QCOMPARE(entry.get(), idxAt(1).get());
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point,
                                 transcript->viewport()->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    const AirMessagePopup* const menu = form.findChild<AirMessagePopup*>();
    QVERIFY(menu);
    AirMessageMenuRow* select = nullptr;
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        if (row->text() == AirStrings::text(AirStrings::Text::MessageSelect)) {
            select = row;
        }
    }
    QVERIFY(select);
    select->click();
    QTRY_VERIFY(gutter->isVisible());
    QTRY_VERIFY(onlyTinted(*transcript, lineOf(1)));
    // The marks beside the messages narrow the log.
    QTest::qWait(200);

    // Ours stand at the end edge: the start edge of a row is beside its bubble.
    const auto clickRowOf = [transcript, &lineOf](int i) {
        const QRect bubble = bubbleRectOf(*transcript, lineOf(i));
        const QPoint beside(2, bubble.center().y());
        if (!bubble.isEmpty() && !bubble.contains(beside)) {
            QTest::mouseClick(transcript->viewport(), Qt::LeftButton, Qt::NoModifier, beside);
        }
    };
    clickRowOf(2);
    QCOMPARE(tintsOf(*transcript).size(), 2);
    QVERIFY(isTinted(*transcript, lineOf(1)) && isTinted(*transcript, lineOf(2)));
    clickRowOf(1);
    QVERIFY(onlyTinted(*transcript, lineOf(2)));
    clickRowOf(2);
    QVERIFY(tintsOf(*transcript).isEmpty());
    QVERIFY(!gutter->isVisible());
}

/**
 * KHANDAQ (parity MSG-06): in the menu of a message with a link, Copy Link wears the icon of a link,
 * as on Android (ic_msg_action_link), and Copy Text the icon of copying.
 */
void TestChatMenuTint::copyLinkWearsTheIconOfALink()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    NotesChat chat;
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<SessionChatLog> notes =
        makeNotesLog(nullptr, dispatcher, *core, friendList, groupList);
    std::ignore = dispatcher.sendMessage(false, headOf(0) + QStringLiteral(" https://example.com/a"));
    NotesForm form(*core, chat, *notes, dispatcher, *documents, *smileys, *settings, style,
                   messages, friendList, groupList);
    form.resize(640, 480);
    form.setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(&form));
    ChatWidget* const transcript = form.findChild<ChatWidget*>();
    QVERIFY(transcript);
    QTRY_VERIFY(lineSaying(*transcript, headOf(0)));
    QTest::qWait(200);

    const QRect bubble = bubbleRectOf(*transcript, lineSaying(*transcript, headOf(0)));
    const QPoint point(bubble.left() + 24, bubble.center().y());
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point,
                                 transcript->viewport()->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    const QPointer<AirMessagePopup> menu = form.findChild<AirMessagePopup*>();
    QVERIFY(menu);
    QHash<QString, QString> icons;
    for (const AirMessageMenuRow* const row : menu->actionRows()) {
        icons.insert(row->text(), row->iconOfSet());
    }
    QCOMPARE(icons.value(AirStrings::text(AirStrings::Text::MessageCopyLink)), QStringLiteral("link"));
    QCOMPARE(icons.value(AirStrings::text(AirStrings::Text::MessageCopyText)), QStringLiteral("copy"));
    menu->dismiss();
    QTRY_VERIFY(!menu);
}

/**
 * KHANDAQ (MSG-17, 13.12.2026; docs/LINKS.md section 16): a right click on a link of an album's
 * caption opens the album's menu with that link, which Copy Link copies, as on a message. Before,
 * the menu of an album was told of no link pressed and Copy Link copied the first link of its
 * caption, whichever was under the pointer.
 */
void TestChatMenuTint::copyLinkOfACaptionCopiesTheLinkPressed()
{
    if (!core) {
        QSKIP("No home of the test's own, or no core, for a transcript");
    }
    NotesChat chat;
    NotesDispatcher dispatcher(nullptr);
    const std::unique_ptr<SessionChatLog> notes =
        makeNotesLog(nullptr, dispatcher, *core, friendList, groupList);
    const QString first = QStringLiteral("https://example.com/page");
    const QString second = QStringLiteral("https://example.org/a_(b)");
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, '\x42');
    tag.count = 2;
    tag.hasCaption = true;
    const ChatLogIdx album = notes->getNextIdx();
    for (int index = 0; index < tag.count; ++index) {
        tag.index = index;
        ToxFile photo(static_cast<uint32_t>(40 + index), 0,
                      QStringLiteral("harbour %1.jpg").arg(index), QString(), 64000,
                      ToxFile::RECEIVING);
        photo.resumeFileId = Air::Album::makeTag(tag);
        notes->onFileUpdated(person, photo);
    }
    tag.index = -1;
    const QString caption = QStringLiteral("look %1: and %2, then").arg(first, second);
    notes->onMessageReceived(
        person, textAt(caption, QDateTime::currentMSecsSinceEpoch(), Air::Album::makeTag(tag)));
    NotesForm form(*core, chat, *notes, dispatcher, *documents, *smileys, *settings, style,
                   messages, friendList, groupList);
    form.resize(640, 640);
    form.setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(&form));
    ChatWidget* const transcript = form.findChild<ChatWidget*>();
    QVERIFY(transcript);
    QTRY_VERIFY(transcript->albumGridAt(album) != nullptr);
    QTest::qWait(200);
    AirAlbumGrid* const grid = transcript->albumGridAt(album);
    QWidget* const words = grid->findChild<QWidget*>(QStringLiteral("albumCaption"));
    QVERIFY(words);
    QVERIFY(grid->graphicsProxyWidget());

    for (const QString& link : {first, second}) {
        // A point of the caption over the link, as the grid tells its links.
        QPoint inGrid(-1, -1);
        for (int y = 2; y < words->height() && inGrid.x() < 0; y += 4) {
            for (int x = 2; x < words->width() && inGrid.x() < 0; x += 3) {
                const QPoint point = words->mapTo(grid, QPoint(x, y));
                if (grid->linkAt(point) == link) {
                    inGrid = point;
                }
            }
        }
        QVERIFY2(inGrid.x() >= 0, qPrintable(link));
        const QPoint point =
            transcript->mapFromScene(grid->graphicsProxyWidget()->mapToScene(QPointF(inGrid)));
        QGuiApplication::clipboard()->clear();
        QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point,
                                     transcript->viewport()->mapToGlobal(point));
        QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
        const QPointer<AirMessagePopup> menu = form.findChild<AirMessagePopup*>();
        QVERIFY2(menu, qPrintable(link));
        AirMessageMenuRow* copy = nullptr;
        for (AirMessageMenuRow* const row : menu->actionRows()) {
            if (row->text() == AirStrings::text(AirStrings::Text::MessageCopyLink)) {
                copy = row;
            }
        }
        QVERIFY2(copy, qPrintable(link));
        copy->click();
        QTRY_COMPARE(QGuiApplication::clipboard()->text(), link);
        if (menu) {
            menu->dismiss();
        }
        QTRY_VERIFY(!form.findChild<AirMessagePopup*>());
    }
}

/**
 * The message under its menu, which is a window of its own and not in the picture, in both themes;
 * drawn into the folder KHANDAQ_TRANSCRIPT_SHOTS names.
 */
void TestChatMenuTint::screenshots()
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
        settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
        open(6);
        if (QTest::currentTestFailed()) {
            return;
        }
        const QPointer<AirMessagePopup> menu = openMenu(idxAt(2));
        QVERIFY(onlyTinted(*view, lineAt(2)));
        const QString name = QStringLiteral("menu-tint-%1.png")
                                 .arg(dark ? QStringLiteral("dark") : QStringLiteral("light"));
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
    TestChatMenuTint test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "chatmenutint_test.moc"
