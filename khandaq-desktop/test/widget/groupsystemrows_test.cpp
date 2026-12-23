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

#include "src/chatlog/chatline.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/content/airsystemline.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airsystemrow.h"
#include "src/model/group.h"
#include "src/model/message.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/model/systemmessage.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airaccessible.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/chatformheader.h"
#include "src/widget/contentlayout.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/croppinglabel.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QAccessible>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QGraphicsScene>
#include <QLabel>
#include <QMenu>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTextLayout>
#include <QTimer>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <algorithm>
#include <functional>
#include <memory>
#include <tuple>
#include <vector>

namespace {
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

/** The key of a member, as toxcore gives it, of 32 times this byte. */
ToxPk keyOf(char byte)
{
    return ToxPk(QByteArray(ToxPk::size, byte));
}

const ToxPk bilal = keyOf('\x22');
const ToxPk amina = keyOf('\x33');
const QString bilalName = QStringLiteral("Bilal Rahman");

/** A menu that opened: its actions as their texts, and where it stood. */
struct OpenedMenu
{
    QStringList texts;
    QPoint pos;
};

/**
 * The menu act opens, read and closed as soon as it shows; no texts when none opens within
 * waitMs. The menu runs a loop of its own, after the event that asked for it.
 */
OpenedMenu menuOpenedBy(const std::function<void()>& act, int waitMs = 2000)
{
    OpenedMenu opened;
    bool seen = false;
    QTimer poll;
    poll.setInterval(10);
    QObject::connect(&poll, &QTimer::timeout, [&opened, &seen] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu || seen) {
            return;
        }
        seen = true;
        for (const QAction* const action : menu->actions()) {
            opened.texts.append(action->isSeparator() ? QStringLiteral("-") : action->text());
        }
        opened.pos = menu->pos();
        menu->close();
    });
    poll.start();
    act();
    QElapsedTimer waited;
    waited.start();
    while (!seen && waited.elapsed() < waitMs) {
        QTest::qWait(10);
    }
    poll.stop();
    return opened;
}
} // namespace

/**
 * KHANDAQ (30.11.2026, owner task 9): the name of a member in a system row of a group opens the
 * menu their name over a message opens, by the key the row keeps; a row of before, and our own
 * name, open nothing.
 */
class TestGroupSystemRows : public QObject
{
    Q_OBJECT
public:
    explicit TestGroupSystemRows(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void aNameInARowOpensTheMenuItsNameOverAMessageOpens();
    void aRowOfBeforeAndOurOwnNameOpenNothing();
    void aRenameNamesTheMemberWhoRenamedByTheirKey();
    void bothNamesOfANewNameAreTheMembers();
    void aScreenReaderFindsTheNameAsALinkThatOpensTheMenu();
    void aNameThatOverridesTheDirectionTurnsNothingAfterIt();
    void markupInANameShowsCleaned();
    void aNameOfNothingShowsAndSaysTheLabelOfTheKey();
    void aNewLanguageKeepsTheNamesOpening();
    void theHeadOfAGroupHasNoStripOfWhoGetsItNow();
    void aNewNameShowsOnlyWhileGroupSystemMessagesAreOn();
    void theTickReadsTheMembersAgainOnlyOnceTheyChanged();
    void aHiddenConversationKeepsTheMembersAndReadsThemWhenItShows();
    void aMemberWhoLeavesWhileTheConversationIsHiddenIsGone();
    void anItemOfAMemberWhoIsGoneSaysSoAndDoesNothing();
    void aGroupWeLeftSaysSoInPlaceOfTheFieldAndTakesNothing();
    void aChangeOfTheMemberListIsALineWithTheOtherServiceLines();

private:
    /** The line of the row whose words are words, once the transcript shows it. */
    ChatLine::Ptr rowSaying(const QString& words) const;
    /** The row of words, as AirSystemLine. */
    AirSystemLine* systemLineOf(const ChatLine::Ptr& line) const;
    /** Where the name at position among the opening names of line stands, in the viewport. */
    QPoint nameCentre(const ChatLine::Ptr& line, int position) const;
    /**
     * A left click on the viewport, apart from any click before it, where at says once the
     * transcript stood still: a row just shown may still move.
     */
    void clickAt(const std::function<QPoint()>& at);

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
    int groupNumber = -1;
    std::unique_ptr<Group> group;
    std::unique_ptr<NotesDispatcher> dispatcher;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<GroupChatForm> form;
    ChatWidget* view = nullptr;
};

void TestGroupSystemRows::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    Q_INIT_RESOURCE(translations);
    settings.reset(new Settings(messages));
    settings->setUseEmoticons(false);
    settings->setShowGroupJoinLeaveMessages(true);
    smileys.reset(new SmileyPack(*settings));
    std::ignore = smileys->getEmoticons();
    documents.reset(new DocumentCache(*smileys, *settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the group");
    }
    groupNumber =
        core->createGroup(QStringLiteral("Reading circle"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(groupNumber >= 0);
    AirAccessible::install();
}

void TestGroupSystemRows::init()
{
    if (!core) {
        QSKIP("No core for the group");
    }
    group.reset(new Group(groupNumber,
                          core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                          QStringLiteral("Reading circle"), false, QStringLiteral("Me"), *core,
                          *core, friendList));
    dispatcher.reset(new NotesDispatcher(nullptr));
    log.reset(new SessionChatLog(*core, friendList, groupList));
    form.reset(new GroupChatForm(*core, group.get(), *log, *dispatcher, *settings, *documents,
                                 *smileys, style, messages, friendList, groupList));
    form->resize(720, 560);
    // GenericChatForm::show puts a form into the window's layout; the test shows it alone.
    form->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(form.get()));
    view = form->findChild<ChatWidget*>();
    QVERIFY(view);
}

void TestGroupSystemRows::cleanup()
{
    view = nullptr;
    form.reset();
    log.reset();
    dispatcher.reset();
    group.reset();
}

void TestGroupSystemRows::cleanupTestCase()
{
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

ChatLine::Ptr TestGroupSystemRows::rowSaying(const QString& words) const
{
    ChatLine::Ptr found;
    QElapsedTimer waited;
    waited.start();
    while (!found && waited.elapsed() < 5000) {
        for (const ChatLine::Ptr& line : view->spokenLines()) {
            const auto* const row = qobject_cast<const AirSystemLine*>(line->getContent(1));
            if (row && row->getText() == words) {
                found = line;
            }
        }
        if (!found) {
            QTest::qWait(20);
        }
    }
    return found;
}

AirSystemLine* TestGroupSystemRows::systemLineOf(const ChatLine::Ptr& line) const
{
    return line ? qobject_cast<AirSystemLine*>(line->getContent(1)) : nullptr;
}

QPoint TestGroupSystemRows::nameCentre(const ChatLine::Ptr& line, int position) const
{
    const std::vector<ChatWidget::SystemName> names = view->systemNames(*line);
    return position < static_cast<int>(names.size())
               ? names[static_cast<size_t>(position)].rect.center()
               : QPoint(-1, -1);
}

void TestGroupSystemRows::clickAt(const std::function<QPoint()>& at)
{
    // Not the second click of a double click, which selects a word instead.
    QTest::qWait(QApplication::doubleClickInterval() + 50);
    QTest::mouseClick(view->viewport(), Qt::LeftButton, Qt::NoModifier, at());
}

void TestGroupSystemRows::aNameInARowOpensTheMenuItsNameOverAMessageOpens()
{
    emit group->userJoined(bilal, bilalName);
    const ChatLine::Ptr joined = rowSaying(bilalName + QStringLiteral(" has joined the group"));
    QVERIFY(joined);
    AirSystemLine* const row = systemLineOf(joined);
    QVERIFY(row);
    QCOMPARE(row->names().size(), 1);
    QCOMPARE(row->names().at(0).key, bilal.toString());
    QVERIFY(row->opens(0));
    // The pointer is a hand over the name, and over the name only.
    const QRectF name = row->nameRect(0);
    QVERIFY(!name.isEmpty());
    QCOMPARE(row->openingNameAt(name.center()), 0);
    QCOMPARE(row->openingNameAt(QPointF(name.right() + 20, name.center().y())), -1);

    // Bilal writes: the name over his message opens his menu.
    Message words;
    words.content = QStringLiteral("Salam, who brings the water?");
    words.isAction = false;
    words.timestamp = QDateTime::currentDateTime();
    log->onMessageReceived(bilal, words);
    AirLabel* author = nullptr;
    QTRY_VERIFY_WITH_TIMEOUT(
        [&] {
            for (QGraphicsItem* const item : view->QGraphicsView::scene()->items()) {
                if (item->type() != ChatLineContent::ChatLineContentType || !item->isVisible()) {
                    continue;
                }
                auto* const label = qobject_cast<AirLabel*>(static_cast<ChatLineContent*>(item));
                if (label && label->opensMenu()) {
                    author = label;
                }
            }
            return author != nullptr;
        }(),
        5000);
    const OpenedMenu byAuthor = menuOpenedBy([&] {
        clickAt([&] {
            return view->mapFromScene(author->mapRectToScene(author->textRect()).center());
        });
    });
    QVERIFY(!byAuthor.texts.isEmpty());

    // The name in the row: the same member's menu, under the name, by the key the row keeps.
    QSignalSpy clicked(view, &ChatWidget::memberNameClicked);
    const OpenedMenu byRow = menuOpenedBy([&] { clickAt([&] { return nameCentre(joined, 0); }); });
    QCOMPARE(byRow.texts, byAuthor.texts);
    QCOMPARE(clicked.count(), 1);
    QCOMPARE(clicked.at(0).at(0).toString(), bilal.toString());
    QCOMPARE(clicked.at(0).at(1).toString(), bilalName);
    // Under the name, at its start edge, as the menu of an author's name opens.
    const QRect shown = view->systemNames(*joined).front().rect;
    const QPoint under = view->viewport()->mapToGlobal(shown.bottomLeft());
    QVERIFY((clicked.at(0).at(2).toPoint() - under).manhattanLength() <= 2);

    // The words beside the name open nothing.
    const auto beside = [&] {
        const QRectF line = joined->getContent(1)->sceneBoundingRect();
        return view->mapFromScene(
            QPointF(line.left() + row->nameRect(0).right() + 40, line.center().y()));
    };
    QVERIFY(menuOpenedBy([&] { clickAt(beside); }, 600).texts.isEmpty());
    QCOMPARE(clicked.count(), 1);
}

void TestGroupSystemRows::aRowOfBeforeAndOurOwnNameOpenNothing()
{
    // A row the history kept from before the keys: the name is plain words.
    SystemMessage before;
    before.messageType = SystemMessageType::userJoinedGroup;
    before.timestamp = QDateTime::currentDateTime();
    before.args = {bilalName};
    log->addSystemMessage(before);
    const ChatLine::Ptr old = rowSaying(bilalName + QStringLiteral(" has joined the group"));
    QVERIFY(old);
    AirSystemLine* const oldRow = systemLineOf(old);
    QCOMPARE(oldRow->names().size(), 1);
    QCOMPARE(oldRow->names().at(0).key, QString());
    QVERIFY(!oldRow->opens(0));
    QVERIFY(view->systemNames(*old).empty());
    QSignalSpy clicked(view, &ChatWidget::memberNameClicked);
    const auto oldName = [&] {
        return view->mapFromScene(oldRow->mapRectToScene(oldRow->nameRect(0)).center());
    };
    QVERIFY(menuOpenedBy([&] { clickAt(oldName); }, 600)
                .texts.isEmpty());
    QCOMPARE(clicked.count(), 0);

    // Our name, under our profile's key: nothing.
    group->setTitle(QStringLiteral("Me"), QStringLiteral("Our circle"), core->getSelfPublicKey());
    const ChatLine::Ptr ours = rowSaying(QStringLiteral("Me renamed the group to Our circle"));
    QVERIFY(ours);
    QCOMPARE(systemLineOf(ours)->names().at(0).key, core->getSelfPublicKey().toString());
    QVERIFY(!systemLineOf(ours)->opens(0));

    // A member's name opens until their key turns out to be ours in the group, now or before.
    emit group->userJoined(amina, QStringLiteral("Amina"));
    const ChatLine::Ptr joined = rowSaying(QStringLiteral("Amina has joined the group"));
    QVERIFY(joined);
    QVERIFY(systemLineOf(joined)->opens(0));
    view->setGroupSelfKey(amina);
    QVERIFY(!systemLineOf(joined)->opens(0));
    view->setGroupSelfKey(core->getGroupSelfPublicKey(groupNumber));
    QVERIFY(systemLineOf(joined)->opens(0));
    view->setGroupPreviousKeys({amina});
    QVERIFY(!systemLineOf(joined)->opens(0));
    QVERIFY(view->systemNames(*joined).empty());
    view->setGroupPreviousKeys({});
    QVERIFY(systemLineOf(joined)->opens(0));
}

void TestGroupSystemRows::aRenameNamesTheMemberWhoRenamedByTheirKey()
{
    group->setTitle(QStringLiteral("Amina"), QStringLiteral("Book club"), amina);
    const ChatLine::Ptr renamed = rowSaying(QStringLiteral("Amina renamed the group to Book club"));
    QVERIFY(renamed);
    AirSystemLine* const row = systemLineOf(renamed);
    // The title is no name: only Amina opens.
    QCOMPARE(row->names().size(), 1);
    QCOMPARE(row->names().at(0).name, QStringLiteral("Amina"));
    QCOMPARE(row->names().at(0).key, amina.toString());
    QVERIFY(row->opens(0));
    // An author whose key toxcore did not give: the name is words.
    group->setTitle(QStringLiteral("Yusuf"), QStringLiteral("Book club 2"), ToxPk());
    const ChatLine::Ptr unknown =
        rowSaying(QStringLiteral("Yusuf renamed the group to Book club 2"));
    QVERIFY(unknown);
    QCOMPARE(systemLineOf(unknown)->names().at(0).key, QString());
    QVERIFY(!systemLineOf(unknown)->opens(0));
}

void TestGroupSystemRows::bothNamesOfANewNameAreTheMembers()
{
    emit group->peerNameChanged(amina, QStringLiteral("Amina"), QStringLiteral("Amina Yusuf"));
    const ChatLine::Ptr renamed = rowSaying(QStringLiteral("Amina is now known as Amina Yusuf"));
    QVERIFY(renamed);
    AirSystemLine* const row = systemLineOf(renamed);
    QCOMPARE(row->names().size(), 2);
    QVERIFY(row->opens(0));
    QVERIFY(row->opens(1));
    const std::vector<ChatWidget::SystemName> names = view->systemNames(*renamed);
    QCOMPARE(names.size(), size_t{2});
    QCOMPARE(names[0].name, QStringLiteral("Amina"));
    QCOMPARE(names[1].name, QStringLiteral("Amina Yusuf"));
    QVERIFY(names[0].rect.right() < names[1].rect.left());
    QSignalSpy clicked(view, &ChatWidget::memberNameClicked);
    const OpenedMenu second = menuOpenedBy(
        [&] { clickAt([&] { return view->systemNames(*renamed).at(1).rect.center(); }); });
    QVERIFY(!second.texts.isEmpty());
    QCOMPARE(clicked.count(), 1);
    QCOMPARE(clicked.at(0).at(0).toString(), amina.toString());
    QCOMPARE(clicked.at(0).at(1).toString(), QStringLiteral("Amina Yusuf"));

    // A press on one name and a release on the other open nothing, nor a release beside them.
    for (const bool onOther : {true, false}) {
        const OpenedMenu across = menuOpenedBy(
            [&] {
                QTest::qWait(QApplication::doubleClickInterval() + 50);
                const std::vector<ChatWidget::SystemName> shown = view->systemNames(*renamed);
                const QPoint from = shown.at(0).rect.center();
                const QPoint to = onOther ? shown.at(1).rect.center()
                                          : QPoint(shown.at(1).rect.right() + 40, from.y());
                QTest::mousePress(view->viewport(), Qt::LeftButton, Qt::NoModifier, from);
                QTest::mouseRelease(view->viewport(), Qt::LeftButton, Qt::NoModifier, to);
            },
            600);
        QVERIFY(across.texts.isEmpty());
        QCOMPARE(clicked.count(), 1);
    }
}

void TestGroupSystemRows::aScreenReaderFindsTheNameAsALinkThatOpensTheMenu()
{
    emit group->userJoined(bilal, bilalName);
    SystemMessage before;
    before.messageType = SystemMessageType::userLeftGroup;
    before.timestamp = QDateTime::currentDateTime();
    before.args = {QStringLiteral("Yusuf")};
    log->addSystemMessage(before);
    const ChatLine::Ptr joined = rowSaying(bilalName + QStringLiteral(" has joined the group"));
    QVERIFY(joined);
    QVERIFY(rowSaying(QStringLiteral("Yusuf has left the group")));
    const QStringList said = AirAccessible::spokenTree(view);
    // The name in what it says is isolated, as in the row (docs/NAMES.md §6.2).
    QVERIFY2(said.contains(QStringLiteral("link\tOpen menu for ") + Air::systemRowName(bilalName)),
             qPrintable(said.join(QLatin1Char('\n'))));
    // A row of before has no link: its name is words of the row.
    QVERIFY(!said.contains(QStringLiteral("link\tOpen menu for ")
                           + Air::systemRowName(QStringLiteral("Yusuf"))));

    QAccessibleInterface* const transcript = QAccessible::queryAccessibleInterface(view->viewport());
    QVERIFY(transcript);
    QAccessibleInterface* link = nullptr;
    QAccessibleInterface* line = nullptr;
    for (int i = 0; i < transcript->childCount(); ++i) {
        QAccessibleInterface* const shown = transcript->child(i);
        if (shown && shown->childCount() > 0) {
            line = shown;
            link = shown->child(0);
        }
    }
    QVERIFY(link);
    QCOMPARE(link->role(), QAccessible::Link);
    QCOMPARE(link->parent(), line);
    QCOMPARE(line->indexOfChild(link), 0);
    QVERIFY(line->text(QAccessible::Name)
                .contains(bilalName + QStringLiteral(" has joined the group")));
    QVERIFY(link->rect().contains(view->viewport()->mapToGlobal(nameCentre(joined, 0))));
    QCOMPARE(line->childAt(link->rect().center().x(), link->rect().center().y()), link);
    QAccessibleActionInterface* const press = link->actionInterface();
    QVERIFY(press);
    QCOMPARE(press->actionNames(), QStringList{QAccessibleActionInterface::pressAction()});
    QSignalSpy clicked(view, &ChatWidget::memberNameClicked);
    const OpenedMenu opened = menuOpenedBy(
        [press] { press->doAction(QAccessibleActionInterface::pressAction()); });
    QVERIFY(!opened.texts.isEmpty());
    QCOMPARE(clicked.count(), 1);
    QCOMPARE(clicked.at(0).at(0).toString(), bilal.toString());
}

void TestGroupSystemRows::aNameThatOverridesTheDirectionTurnsNothingAfterIt()
{
    // The isolate holds on its own, as Qt lays it out: even an override that a name never closes
    // turns nothing after it, in a line of a left-to-right interface.
    const QString overriding = QChar(0x202E) + QStringLiteral("Bilal");
    const QString words = Air::isolated(overriding) + QStringLiteral(" has joined the group");
    QTextLayout layout(words, AirStyle::instance().font(AirTokens::TextRole::Caption));
    QTextOption option;
    option.setTextDirection(Qt::LeftToRight);
    layout.setTextOption(option);
    layout.beginLayout();
    QTextLine line = layout.createLine();
    line.setLineWidth(2000);
    layout.endLayout();
    const int after = overriding.size() + 2;
    qreal nameRight = 0;
    for (int position = 0; position <= after; ++position) {
        nameRight = std::max(nameRight, line.cursorToX(position));
    }
    // The words after the name stand after it, in their order: " has joined the group".
    QVERIFY(line.cursorToX(after) >= nameRight - 0.5);
    QVERIFY(line.cursorToX(after + 1) < line.cursorToX(after + 4));
    QVERIFY(line.cursorToX(words.size()) > line.cursorToX(after + 4));

    // And the override does not even come into the row (docs/NAMES.md §8): Bilal's name opens
    // his menu.
    emit group->userJoined(bilal, overriding);
    const ChatLine::Ptr shown = rowSaying(QStringLiteral("Bilal has joined the group"));
    QVERIFY(shown);
    QVERIFY(systemLineOf(shown)->opens(0));
    QVERIFY(!systemLineOf(shown)->getRow().text().contains(QChar(0x202E)));
}

/**
 * KHANDAQ (names, 01.12.2026): a name in a row shows as the rules clean it (docs/NAMES.md §5.1):
 * the letters of tags stay words, their marks go; nothing of it is markup or escaped.
 */
void TestGroupSystemRows::markupInANameShowsCleaned()
{
    const QString bold = QStringLiteral("b Bilal b");
    const QString script = QStringLiteral("script alert 1 script");
    emit group->userJoined(bilal, QStringLiteral("<b>Bilal</b>"));
    emit group->userLeft(amina, QStringLiteral("<script>alert(1)</script>"));
    const ChatLine::Ptr joined = rowSaying(bold + QStringLiteral(" has joined the group"));
    const ChatLine::Ptr left = rowSaying(script + QStringLiteral(" has left the group"));
    QVERIFY(joined);
    QVERIFY(left);
    QCOMPARE(systemLineOf(joined)->names().at(0).name, bold);
    QCOMPARE(systemLineOf(left)->names().at(0).name, script);
    QCOMPARE(systemLineOf(joined)->getRow().text(),
             QChar(Air::isolateOpen) + bold + QChar(Air::isolateClose)
                 + QStringLiteral(" has joined the group"));
    const QString spoken = AirAccessible::spokenTree(view).join(QLatin1Char('\n'));
    QVERIFY(spoken.contains(QStringLiteral("link\tOpen menu for ") + Air::isolated(bold)));
    QVERIFY(spoken.contains(QStringLiteral("link\tOpen menu for ") + Air::isolated(script)));
    QVERIFY(!spoken.contains(QLatin1Char('<')));
    // A copy takes the words as they show, without the marks of isolation.
    systemLineOf(joined)->selectionTripleClick(QPointF());
    QCOMPARE(systemLineOf(joined)->getSelectedText(), bold + QStringLiteral(" has joined the group"));
    systemLineOf(joined)->selectionCleared();

    // The name of the owner's audit, in "X is now known as Y": its %, the marks of its tags and
    // its override go, and the second name is not put into the first.
    emit group->peerNameChanged(amina, QStringLiteral("Eve%1<b>x</b>") + QChar(0x202E),
                                QStringLiteral("Y"));
    const ChatLine::Ptr renamed = rowSaying(QStringLiteral("Eve 1 b x b is now known as Y"));
    QVERIFY(renamed);
    QCOMPARE(systemLineOf(renamed)->names().size(), 2);
    QCOMPARE(systemLineOf(renamed)->names().at(0).name, QStringLiteral("Eve 1 b x b"));
    QCOMPARE(systemLineOf(renamed)->names().at(1).name, QStringLiteral("Y"));
}

/**
 * KHANDAQ (names, 01.12.2026): a member whose name cleans to nothing is named in a row by the
 * fallback label of the key the row keeps (docs/NAMES.md §5.2); the label opens their menu, and a
 * screen reader says it as the row shows it, isolated once.
 */
void TestGroupSystemRows::aNameOfNothingShowsAndSaysTheLabelOfTheKey()
{
    const QString label = QStringLiteral("Member #222222");
    emit group->userJoined(bilal, QChar(0x202E) + QString(QChar(0x200B)) + QStringLiteral("123"));
    const ChatLine::Ptr joined = rowSaying(label + QStringLiteral(" has joined the group"));
    QVERIFY(joined);
    QCOMPARE(systemLineOf(joined)->names().at(0).name, label);
    QVERIFY(systemLineOf(joined)->opens(0));
    const QStringList said = AirAccessible::spokenTree(view);
    QVERIFY2(said.contains(QStringLiteral("link\tOpen menu for ") + Air::isolated(label)),
             qPrintable(said.join(QLatin1Char('\n'))));
    // In the language of the row, as on the phones: the label of the key in Russian.
    Translator::translate(QStringLiteral("ru"));
    const ChatLine::Ptr russian =
        rowSaying(QStringLiteral("Участник #222222 вошёл(а) в группу"));
    Translator::translate(QStringLiteral("en"));
    QVERIFY(russian);
    QCOMPARE(russian, joined);
    QVERIFY(rowSaying(label + QStringLiteral(" has joined the group")));
}

void TestGroupSystemRows::aNewLanguageKeepsTheNamesOpening()
{
    emit group->userJoined(bilal, bilalName);
    QVERIFY(rowSaying(bilalName + QStringLiteral(" has joined the group")));
    Translator::translate(QStringLiteral("ar"));
    // Arabic puts the verb first: the name follows it, and still opens Bilal's menu.
    const ChatLine::Ptr arabic =
        rowSaying(QStringLiteral("انضم ") + bilalName + QStringLiteral(" إلى المجموعة"));
    Translator::translate(QStringLiteral("en"));
    QVERIFY(arabic);
    const ChatLine::Ptr english = rowSaying(bilalName + QStringLiteral(" has joined the group"));
    QVERIFY(english);
    QCOMPARE(english, arabic);
    QVERIFY(systemLineOf(english)->opens(0));
    QCOMPARE(systemLineOf(english)->names().at(0).key, bilal.toString());
}

/**
 * KHANDAQ (03.12.2026, owner task 17): the head of a group is its name and, under it, the line of
 * its members and how many of them are online. The strip of the tiles of who gets a message now is
 * gone, its words with it; who gets it is the dossier's (task 19A).
 */
void TestGroupSystemRows::theHeadOfAGroupHasNoStripOfWhoGetsItNow()
{
    // The head of a form is no child of it: it goes into the window with the form, as in the app.
    QWidget window;
    window.resize(720, 560);
    auto* const content = new ContentLayout(*settings, style, &window);
    // The form and its head leave the window before it goes, whatever fails: the fixture deletes
    // the form.
    struct LeaveWindow
    {
        ContentLayout* const content;
        ~LeaveWindow()
        {
            content->clear();
        }
    } leave{content};
    form->show(content);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    // The roster is read once the form is up (GroupChatForm::refreshMembers).
    QTest::qWait(50);
    auto* const head = window.findChild<ChatFormHeader*>();
    QVERIFY(head);
    QVERIFY(!window.findChild<QWidget*>(QStringLiteral("groupGetNow")));
    QStringList words;
    for (const QLabel* const label : window.findChildren<QLabel*>()) {
        words.append(label->text());
    }
    QVERIFY2(!words.contains(QStringLiteral("Get it now")),
             qPrintable(words.join(QLatin1Char('|'))));
    // The line under the name stays.
    QStringList lines;
    for (const CroppingLabel* const label : head->findChildren<CroppingLabel*>()) {
        if (label->objectName() != QLatin1String("nameLabel") && label->isVisible()
            && !label->text().isEmpty()) {
            lines.append(label->text());
        }
    }
    QVERIFY2(!lines.isEmpty(), "the head of the group has no line under its name");
}

/**
 * KHANDAQ (task 19A, 03.12.2026): a member's new name is a system message of the group, as their
 * coming and going are: the switch "Group system messages" (who joined, left or changed their
 * name) shows it or not.
 */
void TestGroupSystemRows::aNewNameShowsOnlyWhileGroupSystemMessagesAreOn()
{
    struct SwitchBack
    {
        Settings& settings;
        ~SwitchBack()
        {
            settings.setShowGroupJoinLeaveMessages(true);
        }
    } switchBack{*settings};
    const QString renamed = QStringLiteral("Amina is now known as Amina Yusuf");
    const auto rowsSaying = [this](const QString& words) {
        int rows = 0;
        for (const ChatLine::Ptr& line : view->spokenLines()) {
            const auto* const row = qobject_cast<const AirSystemLine*>(line->getContent(1));
            if (row && row->getText() == words) {
                ++rows;
            }
        }
        return rows;
    };

    settings->setShowGroupJoinLeaveMessages(false);
    emit group->peerNameChanged(amina, QStringLiteral("Amina"), QStringLiteral("Amina Yusuf"));
    // A row after it, once the switch is on again: when it shows, the transcript has caught up.
    settings->setShowGroupJoinLeaveMessages(true);
    emit group->userJoined(bilal, bilalName);
    QVERIFY(rowSaying(bilalName + QStringLiteral(" has joined the group")));
    QCOMPARE(rowsSaying(renamed), 0);

    emit group->peerNameChanged(amina, QStringLiteral("Amina"), QStringLiteral("Amina Yusuf"));
    QVERIFY(rowSaying(renamed));
    QCOMPARE(rowsSaying(renamed), 1);
}

/**
 * KHANDAQ (task 19A, 03.12.2026): presence has no signal, so the conversation of a group asks
 * every 2 s while it shows. It reads the members in full (four questions to the core for each of
 * them, the roster sorted, the head, the field and the dossier said again) only once one question
 * says something they show changed.
 */
void TestGroupSystemRows::theTickReadsTheMembersAgainOnlyOnceTheyChanged()
{
    QWidget window;
    window.resize(720, 560);
    auto* const content = new ContentLayout(*settings, style, &window);
    struct LeaveWindow
    {
        ContentLayout* const content;
        ~LeaveWindow()
        {
            content->clear();
        }
    } leave{content};
    struct PrivateAgain
    {
        Core& core;
        const int groupNumber;
        ~PrivateAgain()
        {
            core.setGroupPrivacyState(groupNumber, TOX_GROUP_PRIVACY_STATE_PRIVATE);
        }
    } privateAgain{*core, groupNumber};
    form->show(content);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    QTest::qWait(50);
    auto* const head = window.findChild<ChatFormHeader*>();
    QVERIFY(head);
    const auto lineUnderTheName = [head] {
        for (const CroppingLabel* const label : head->findChildren<CroppingLabel*>()) {
            if (label->objectName() != QLatin1String("nameLabel") && label->isVisible()
                && !label->text().isEmpty()) {
                return label->text();
            }
        }
        return QString();
    };
    const QString said = lineUnderTheName();
    QVERIFY(!said.isEmpty());

    // A mark only a full read of the members takes away; a tick and more pass, nothing changed.
    const QString mark = QStringLiteral("not read again");
    head->setSubtitle(mark);
    QTest::qWait(2600);
    QCOMPARE(lineUnderTheName(), mark);

    // The group's privacy, which toxcore tells no signal of for our own change: the next tick
    // reads the members again, and the line says the group as it is now.
    core->setGroupPrivacyState(groupNumber, TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QCOMPARE(core->getGroupPrivacyState(groupNumber), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QTRY_VERIFY_WITH_TIMEOUT(lineUnderTheName() != mark, 3000);
    QVERIFY(!lineUnderTheName().isEmpty());
}

/**
 * KHANDAQ (task 19A, PWR-02, 05.12.2026): a member who comes to a group whose conversation is
 * hidden is kept on this device from the group's list, and the conversation asks toxcore nothing
 * for its members until it shows; then it reads them whole. Every group's conversation, shown or
 * not, read every member again at each join and exit.
 */
void TestGroupSystemRows::aHiddenConversationKeepsTheMembersAndReadsThemWhenItShows()
{
    AirLocal local(*settings);
    form->setAir(&local, nullptr);
    QWidget window;
    window.resize(720, 560);
    auto* const content = new ContentLayout(*settings, style, &window);
    struct LeaveWindow
    {
        ContentLayout* const content;
        ~LeaveWindow()
        {
            content->clear();
        }
    } leave{content};
    form->show(content);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    QTest::qWait(50);
    auto* const head = window.findChild<ChatFormHeader*>();
    QVERIFY(head);
    const auto lineUnderTheName = [head] {
        for (const CroppingLabel* const label : head->findChildren<CroppingLabel*>()) {
            if (label->objectName() != QLatin1String("nameLabel") && !label->text().isEmpty()) {
                return label->text();
            }
        }
        return QString();
    };
    QVERIFY(!lineUnderTheName().isEmpty());

    // The conversation goes out of sight; a member comes to the group.
    window.hide();
    QTRY_VERIFY(!form->isVisible());
    const QString mark = QStringLiteral("not read again");
    head->setSubtitle(mark);
    const QString comer = QStringLiteral("%1").arg(0x5A11, 64, 16, QLatin1Char('0')).toUpper();
    group->peerJoined(77, ToxPk(QByteArray::fromHex(comer.toLatin1())));
    QTest::qWait(100);
    QCOMPARE(lineUnderTheName(), mark);
    bool kept = false;
    for (const Air::KnownMember& known : local.knownMembers(group->getPersistentId().toString())) {
        kept = kept || known.key == comer;
    }
    QVERIFY2(kept, "a member who came while the conversation was hidden was not kept");

    // It shows again: the members are read whole.
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    QTRY_VERIFY_WITH_TIMEOUT(lineUnderTheName() != mark, 3000);
    form->setAir(nullptr, nullptr);
}

/**
 * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 4): an item of a member's menu finds them
 * again by their key as it runs; when toxcore does not list them then, nothing is done and a toast says
 * "%1 is not in the group now". It said that the change failed, and Write privately opened a thread to
 * nobody.
 */
void TestGroupSystemRows::anItemOfAMemberWhoIsGoneSaysSoAndDoesNothing()
{
    auto* const dossier = form->findChild<AirGroupDossier*>();
    QVERIFY(dossier);
    Air::GroupMember gone;
    gone.publicKey = QString(64, QLatin1Char('7'));
    gone.name = QStringLiteral("Omar");
    gone.role = Air::GroupRole::Member;
    const QString notHere =
        AirStrings::text(AirStrings::Text::GroupMemberNotHere).arg(QStringLiteral("\u2068Omar\u2069"));
    const auto toastSays = [this](const QString& words) {
        for (const AirToast* const toast : form->window()->findChildren<AirToast*>()) {
            if (toast->text() == words) {
                return true;
            }
        }
        return false;
    };
    const auto anyDialog = [this] {
        for (const AirDialog* const dialog : form->window()->findChildren<AirDialog*>()) {
            if (dialog->isVisible()) {
                return true;
            }
        }
        return false;
    };
    emit dossier->writePrivatelyRequested(gone);
    QTRY_VERIFY(toastSays(notHere));
    QVERIFY2(!anyDialog(), "a change said it failed");
    qDeleteAll(form->window()->findChildren<AirToast*>());
    emit dossier->memberActionRequested(gone, Air::MemberAction::MakeObserver);
    QTRY_VERIFY(toastSays(notHere));
    QVERIFY2(!anyDialog(), "a change said it failed");
}

/**
 * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a group we left and kept the history of
 * says "You left this group." in place of the field and under its name, and takes no forward; a join
 * again gives the field back.
 */
void TestGroupSystemRows::aGroupWeLeftSaysSoInPlaceOfTheFieldAndTakesNothing()
{
    QWidget window;
    window.resize(720, 560);
    auto* const content = new ContentLayout(*settings, style, &window);
    struct LeaveWindow
    {
        ContentLayout* const content;
        ~LeaveWindow()
        {
            content->clear();
        }
    } leave{content};
    struct MemberAgain
    {
        Group& group;
        const int number;
        ~MemberAgain()
        {
            group.setToxGroupNum(number);
            group.setLeft(false);
        }
    } memberAgain{*group, groupNumber};
    form->show(content);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    const QString leftWords = AirStrings::text(AirStrings::Text::GroupLeftBar);
    const auto shownSaying = [&window](const QString& words) {
        int shown = 0;
        for (const QLabel* const label : window.findChildren<QLabel*>()) {
            shown += label->isVisible() && label->text() == words;
        }
        return shown;
    };
    QCOMPARE(shownSaying(leftWords), 0);
    // What the forward picker asks of every chat.
    const GenericChatForm* const chat = form.get();
    QVERIFY(chat->forwardRefusal(false) != leftWords);

    group->setLeft(true);
    QCOMPARE(group->getId(), static_cast<uint32_t>(Group::leftNumber));
    // In place of the field, and under its name.
    QTRY_COMPARE(shownSaying(leftWords), 2);
    QCOMPARE(chat->forwardRefusal(false), leftWords);

    group->setToxGroupNum(groupNumber);
    group->setLeft(false);
    QTRY_COMPARE(shownSaying(leftWords), 0);
}

/**
 * KHANDAQ (13.12.2026, docs/MEMBERS.md g1, DESIGN-group-invite-members.md section 3): a member who says
 * they are leaving while the conversation is out of sight is gone, from the members known here and from
 * the invite list, where a contact in them can be chosen again. The group read its peers a moment
 * after the notice, and the conversation kept the members it still had from it: the member came back
 * offline, and the invite list said the contact was in the group.
 */
void TestGroupSystemRows::aMemberWhoLeavesWhileTheConversationIsHiddenIsGone()
{
    AirLocal local(*settings);
    form->setAir(&local, nullptr);
    QWidget window;
    window.resize(720, 560);
    auto* const content = new ContentLayout(*settings, style, &window);
    struct LeaveWindow
    {
        ContentLayout* const content;
        ~LeaveWindow()
        {
            content->clear();
        }
    } leave{content};
    form->show(content);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    const QString groupKey = group->getPersistentId().toString();
    const QString member = QStringLiteral("%1").arg(0x5A12, 64, 16, QLatin1Char('0')).toUpper();
    const QString contact = QStringLiteral("%1").arg(0xC0C0, 64, 16, QLatin1Char('0')).toUpper();
    // The contact told us their key in the group (packet 162).
    local.keepContactGroupKey(groupKey, contact, member);
    const auto known = [&local, &groupKey, &member] {
        for (const Air::KnownMember& one : local.knownMembers(groupKey)) {
            if (one.key == member) {
                return true;
            }
        }
        return false;
    };

    // They join while the conversation is out of sight: kept, and in the group for the invite list.
    window.hide();
    QTRY_VERIFY(!form->isVisible());
    group->peerJoined(78, ToxPk(QByteArray::fromHex(member.toLatin1())));
    QTest::qWait(100);
    QVERIFY(known());
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    QTRY_VERIFY(form->isInGroup(ToxPk(QByteArray::fromHex(contact.toLatin1()))));

    // They say they are leaving while it is out of sight (Core::groupMemberLeft after the notice).
    window.hide();
    QTRY_VERIFY(!form->isVisible());
    emit core->groupMemberLeft(groupNumber, ToxPk(QByteArray::fromHex(member.toLatin1())));
    QTest::qWait(400);
    QVERIFY2(!known(), "a member who said they are leaving was kept again");
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    QTest::qWait(100);
    QVERIFY(!form->isInGroup(ToxPk(QByteArray::fromHex(contact.toLatin1()))));
    form->setAir(nullptr, nullptr);
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 26): a change of the member list is a
 * line of the conversation, shown or not with the other service lines of the group (SET-04): a
 * member's name opens their menu by their key, and our own change stands under the key the group
 * knows us by, which opens nothing.
 */
void TestGroupSystemRows::aChangeOfTheMemberListIsALineWithTheOtherServiceLines()
{
    struct SwitchBack
    {
        Settings& settings;
        ~SwitchBack()
        {
            settings.setShowGroupJoinLeaveMessages(true);
        }
    } switchBack{*settings};
    const QString hid = bilalName + QStringLiteral(" hid the member list");
    const QString showed = bilalName + QStringLiteral(" made the member list visible");
    const auto rowsSaying = [this](const QString& words) {
        int rows = 0;
        for (const ChatLine::Ptr& line : view->spokenLines()) {
            const AirSystemLine* const row = systemLineOf(line);
            if (row && row->getText() == words) {
                ++rows;
            }
        }
        return rows;
    };
    // The name the group knows them by.
    group->updateUsername(bilal, bilalName);
    QCOMPARE(group->resolveToxPk(bilal), bilalName);

    settings->setShowGroupJoinLeaveMessages(false);
    form->addMemberListLine(bilal, true);
    // A row after it, once the switch is on again: when it shows, the transcript has caught up.
    settings->setShowGroupJoinLeaveMessages(true);
    form->addMemberListLine(bilal, false);
    const ChatLine::Ptr shown = rowSaying(showed);
    QVERIFY(shown);
    QCOMPARE(rowsSaying(hid), 0);
    AirSystemLine* const row = systemLineOf(shown);
    QCOMPARE(row->names().size(), 1);
    QCOMPARE(row->names().at(0).name, bilalName);
    QCOMPARE(row->names().at(0).key, bilal.toString());
    QVERIFY(row->opens(0));

    // Ours: our name in the group, under the key it knows us by.
    const QString selfKey = core->getGroupSelfPublicKey(groupNumber).toString();
    form->addMemberListLine(ToxPk(), true);
    ChatLine::Ptr ours;
    QTRY_VERIFY([&] {
        for (const ChatLine::Ptr& line : view->spokenLines()) {
            const AirSystemLine* const one = systemLineOf(line);
            if (one && one->getText().endsWith(QStringLiteral(" hid the member list"))
                && one->names().size() == 1 && one->names().at(0).key == selfKey) {
                ours = line;
            }
        }
        return ours != nullptr;
    }());
    QVERIFY(!systemLineOf(ours)->names().at(0).name.trimmed().isEmpty());
    QVERIFY(!systemLineOf(ours)->opens(0));
}

int main(int argc, char* argv[])
{
    // The form needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // A Settings reads and writes the settings of the home folder: the test gets a home of its
    // own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    // The Plex faces, as the app has them: the line heights are theirs.
    AirStyle::installFonts();
    TestGroupSystemRows test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "groupsystemrows_test.moc"
