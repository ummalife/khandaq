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
#include "src/chatlog/chatlinecontent.h"
#include "src/chatlog/chatlinecontentproxy.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airalbumgrid.h"
#include "src/chatlog/content/airlabel.h"
#include "src/chatlog/content/text.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/group.h"
#include "src/model/message.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/airpinnedbar.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/form/groupchatform.h"
#include "src/widget/form/notesform.h"
#include "src/widget/style.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"

#include <QApplication>
#include <QContextMenuEvent>
#include <QDesktopServices>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QImage>
#include <QMouseEvent>
#include <QPointer>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QUrl>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <memory>
#include <tuple>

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

/** The viewers of pictures there are now. */
int viewers()
{
    int count = 0;
    for (QWidget* const window : QApplication::topLevelWidgets()) {
        count += qobject_cast<ImageViewerWidget*>(window) && window->isVisible() ? 1 : 0;
    }
    return count;
}

/** The first content of line of the type Part: the notes. */
template <typename Part>
Part* partOf(const ChatLine& line)
{
    for (int column = 0; line.getContent(column); ++column) {
        if (auto* const part = qobject_cast<Part*>(line.getContent(column))) {
            return part;
        }
    }
    return nullptr;
}
} // namespace

/** Takes the links of the scheme of the test that a click opens, in place of the browser. */
class LinkCatcher : public QObject
{
    Q_OBJECT
public:
    QList<QUrl> opened;

public slots:
    void open(const QUrl& url)
    {
        opened.append(url);
    }
};

/**
 * KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md sections 2.7 and 8): a double click on a message
 * of a chat on a computer, on the path the window takes: on its words or its time it puts the
 * reaction Settings > Chats > Double-click reaction names, a thumbs up at first, and chooses no
 * word, and a second takes it back, through the function a pick in the bar of the menu calls; with
 * Off it chooses the word as before. On a link, a chip and a picture it does what their clicks do
 * and puts nothing, a picture opening once; nothing goes on while messages are chosen, nor on a
 * line that takes no reaction, which chooses the word as before. Saved Messages and a group: the
 * reaction packet of a person and of a group goes to a core that is never online here, so the
 * test does not count packets (the vectors' toggle and takes cases hold the rule).
 */
class TestQuickReactionClick : public QObject
{
    Q_OBJECT
public:
    explicit TestQuickReactionClick(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanupTestCase();

    void aDoubleClickOnTheWordsPutsAThumbsUpAndASecondTakesItBack();
    void aDoubleClickOnTheTimeOfANoteReactsAsOnItsWords();
    void theReactionPutIsTheOneTheSettingNames();
    void withOffADoubleClickChoosesTheWordAsBefore();
    void aDoubleClickOnALinkOrAChipPutsNothing();
    void aDoubleClickOnAPictureOpensItOnceAndPutsNothing();
    void nothingIsPutWhileNotesAreChosen();
    void inAGroupATextOfAMemberTakesItAndOursInTransitChoosesTheWord();

private:
    /** A note of these words, once the transcript shows it. */
    ChatLogIdx note(const QString& words);
    /** The line of entry in view, once it shows; null if it does not. */
    ChatLine::Ptr lineOf(ChatWidget& view, ChatLogIdx entry) const;
    /** The point of the viewport in the middle of the part of line at column. */
    QPoint middleOf(ChatWidget& view, const ChatLine::Ptr& line, int column) const;
    /** Ours on entry of log; empty for none. */
    static QString ownOn(const SessionChatLog& log, ChatLogIdx entry);
    void sendMouse(ChatWidget& view, QEvent::Type type, const QPoint& at) const;
    /** A press and a release, then the press of a double click and its release, as a hand makes them. */
    void doubleClick(ChatWidget& view, const QPoint& at) const;
    void click(ChatWidget& view, const QPoint& at) const;
    /** Waits until a click after it is none of a double click before it. */
    void pause() const;
    /** What the setting keeps, through its property (the rows of Settings write it). */
    void keep(const QString& kept);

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
    NotesChat chat;
    std::unique_ptr<NotesDispatcher> dispatcher;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<NotesForm> form;
    std::unique_ptr<AirLocal> local;
    ChatWidget* transcript = nullptr;
    int groupNumber = -1;
};

void TestQuickReactionClick::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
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
    if (!core) {
        QSKIP("No core for the forms");
    }
    groupNumber = core->createGroup(QStringLiteral("Lessons"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(groupNumber >= 0);
    // Notes without a database live until the test ends; a reaction of a note is kept on this device.
    dispatcher.reset(new NotesDispatcher(nullptr));
    log = makeNotesLog(nullptr, *dispatcher, *core, friendList, groupList);
    form.reset(new NotesForm(*core, chat, *log, *dispatcher, *documents, *smileys, *settings,
                             style, messages, friendList, groupList));
    local.reset(new AirLocal(*settings));
    form->setPinStore(local.get(), QStringLiteral("saved"));
    form->resize(640, 560);
    // GenericChatForm::show puts a form into the window's layout; the test shows it alone.
    form->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(form.get()));
    transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    Translator::translate(QStringLiteral("en"));
}

void TestQuickReactionClick::init()
{
    if (!form) {
        QSKIP("No form");
    }
    keep(QString());
    settings->setHideLivingEmoji(false);
    pause();
}

void TestQuickReactionClick::cleanupTestCase()
{
    while (viewers() > 0) {
        for (QWidget* const window : QApplication::topLevelWidgets()) {
            if (qobject_cast<ImageViewerWidget*>(window) && window->isVisible()) {
                delete window;
                break;
            }
        }
    }
    if (form) {
        form->setPinStore(nullptr, QString());
    }
    form.reset();
    local.reset();
    log.reset();
    dispatcher.reset();
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

ChatLogIdx TestQuickReactionClick::note(const QString& words)
{
    std::ignore = dispatcher->sendMessage(false, words);
    const ChatLogIdx made{log->getNextIdx().get() - 1};
    QElapsedTimer waited;
    waited.start();
    while (!lineOf(*transcript, made) && waited.elapsed() < 5000) {
        QTest::qWait(20);
    }
    // The transcript lays its lines out on a timer: they stand still first.
    QTest::qWait(200);
    return made;
}

ChatLine::Ptr TestQuickReactionClick::lineOf(ChatWidget& view, ChatLogIdx entry) const
{
    for (const ChatLine::Ptr& line : view.spokenLines()) {
        const ChatLineContent* const body = line ? line->getContent(1) : nullptr;
        if (!body) {
            continue;
        }
        const QPoint at = view.mapFromScene(body->sceneBoundingRect().center());
        ChatLogIdx found{0};
        if (view.viewport()->rect().contains(at)
            && view.entryAtGlobalPos(view.viewport()->mapToGlobal(at), found) && found == entry) {
            return line;
        }
    }
    return ChatLine::Ptr();
}

QPoint TestQuickReactionClick::middleOf(ChatWidget& view, const ChatLine::Ptr& line, int column) const
{
    const ChatLineContent* const part = line ? line->getContent(column) : nullptr;
    return part ? view.mapFromScene(part->sceneBoundingRect().center()) : QPoint(-1, -1);
}

QString TestQuickReactionClick::ownOn(const SessionChatLog& log, ChatLogIdx entry)
{
    const ChatLogItem& item = log.at(entry);
    if (item.getContentType() == ChatLogItem::ContentType::message) {
        return item.getContentAsMessage().marks.emojiOf(Air::ownReactionActor());
    }
    if (item.getContentType() == ChatLogItem::ContentType::fileTransfer) {
        return item.getContentAsFile().marks.emojiOf(Air::ownReactionActor());
    }
    return QString();
}

void TestQuickReactionClick::sendMouse(ChatWidget& view, QEvent::Type type, const QPoint& at) const
{
    const Qt::MouseButtons held =
        type == QEvent::MouseButtonRelease ? Qt::MouseButtons() : Qt::MouseButtons(Qt::LeftButton);
    QMouseEvent event(type, at, view.viewport()->mapToGlobal(at), Qt::LeftButton, held, Qt::NoModifier);
    QCoreApplication::sendEvent(view.viewport(), &event);
}

void TestQuickReactionClick::doubleClick(ChatWidget& view, const QPoint& at) const
{
    sendMouse(view, QEvent::MouseButtonPress, at);
    sendMouse(view, QEvent::MouseButtonRelease, at);
    sendMouse(view, QEvent::MouseButtonDblClick, at);
    sendMouse(view, QEvent::MouseButtonRelease, at);
}

void TestQuickReactionClick::click(ChatWidget& view, const QPoint& at) const
{
    sendMouse(view, QEvent::MouseButtonPress, at);
    sendMouse(view, QEvent::MouseButtonRelease, at);
}

void TestQuickReactionClick::pause() const
{
    QTest::qWait(QApplication::doubleClickInterval() + 50);
}

void TestQuickReactionClick::keep(const QString& kept)
{
    settings->setProperty("doubleTapReaction", kept);
}

void TestQuickReactionClick::aDoubleClickOnTheWordsPutsAThumbsUpAndASecondTakesItBack()
{
    const QString thumbsUp = QStringLiteral("\U0001F44D");
    const ChatLogIdx lamp = note(QStringLiteral("Lamp"));
    const QPoint words = middleOf(*transcript, lineOf(*transcript, lamp), 1);
    QVERIFY(transcript->viewport()->rect().contains(words));

    doubleClick(*transcript, words);
    QTRY_COMPARE(ownOn(*log, lamp), thumbsUp);
    QVERIFY2(!transcript->hasTextToBeCopied(), "the double click chose the word as well");
    // The click after it chooses no paragraph: the double click took the place of a word chosen.
    click(*transcript, words);
    QVERIFY(!transcript->hasTextToBeCopied());
    QCOMPARE(ownOn(*log, lamp), thumbsUp);

    pause();
    doubleClick(*transcript, words);
    QTRY_VERIFY(ownOn(*log, lamp).isEmpty());
    QVERIFY(!transcript->hasTextToBeCopied());
}

void TestQuickReactionClick::aDoubleClickOnTheTimeOfANoteReactsAsOnItsWords()
{
    const ChatLogIdx bread = note(QStringLiteral("Bread"));
    // The time, and the mark of ours, stand in the third part of an entry.
    const QPoint time = middleOf(*transcript, lineOf(*transcript, bread), 2);
    QVERIFY(transcript->viewport()->rect().contains(time));
    doubleClick(*transcript, time);
    QTRY_COMPARE(ownOn(*log, bread), QStringLiteral("\U0001F44D"));
    QVERIFY(!transcript->hasTextToBeCopied());
}

/**
 * The emoji the setting keeps; one Hide emoji of living beings hides now puts a thumbs up, and
 * comes back once it is off: what is kept is not rewritten.
 */
void TestQuickReactionClick::theReactionPutIsTheOneTheSettingNames()
{
    const QString heart = QStringLiteral("\u2764\uFE0F");
    const QString laughing = QStringLiteral("\U0001F602");
    const ChatLogIdx dates = note(QStringLiteral("Dates"));
    const QPoint words = middleOf(*transcript, lineOf(*transcript, dates), 1);
    QVERIFY(transcript->viewport()->rect().contains(words));

    keep(heart);
    doubleClick(*transcript, words);
    QTRY_COMPARE(ownOn(*log, dates), heart);
    pause();
    doubleClick(*transcript, words);
    QTRY_VERIFY(ownOn(*log, dates).isEmpty());

    keep(laughing);
    settings->setHideLivingEmoji(true);
    pause();
    doubleClick(*transcript, words);
    QTRY_COMPARE(ownOn(*log, dates), QStringLiteral("\U0001F44D"));
    pause();
    doubleClick(*transcript, words);
    QTRY_VERIFY(ownOn(*log, dates).isEmpty());

    settings->setHideLivingEmoji(false);
    QCOMPARE(settings->property("doubleTapReaction").toString(), laughing);
    pause();
    doubleClick(*transcript, words);
    QTRY_COMPARE(ownOn(*log, dates), laughing);
}

void TestQuickReactionClick::withOffADoubleClickChoosesTheWordAsBefore()
{
    keep(QStringLiteral("off"));
    const ChatLogIdx figs = note(QStringLiteral("Figs"));
    const QPoint words = middleOf(*transcript, lineOf(*transcript, figs), 1);
    QVERIFY(transcript->viewport()->rect().contains(words));
    doubleClick(*transcript, words);
    QTRY_VERIFY(transcript->hasTextToBeCopied());
    QCOMPARE(transcript->getSelectedText(), QStringLiteral("Figs"));
    QTest::qWait(100);
    QVERIFY(ownOn(*log, figs).isEmpty());
    click(*transcript, QPoint(2, 2));
}

void TestQuickReactionClick::aDoubleClickOnALinkOrAChipPutsNothing()
{
    LinkCatcher links;
    QDesktopServices::setUrlHandler(QStringLiteral("https"), &links, "open");
    const ChatLogIdx linked = note(QStringLiteral("Lamp https://example.org/lamp"));
    const ChatLine::Ptr line = lineOf(*transcript, linked);
    QVERIFY(line);
    const auto* const text = qobject_cast<const Text*>(line->getContent(1));
    QVERIFY(text);
    QPoint onLink(-1, -1);
    const QRectF box = text->sceneBoundingRect();
    for (qreal y = box.top() + 1; y < box.bottom() && onLink.y() < 0; y += 2) {
        for (qreal x = box.left() + 1; x < box.right(); x += 2) {
            if (!text->anchorAt(QPointF(x, y)).isEmpty()) {
                onLink = transcript->mapFromScene(QPointF(x + 4, y));
                break;
            }
        }
    }
    QVERIFY(transcript->viewport()->rect().contains(onLink));
    doubleClick(*transcript, onLink);
    QTRY_VERIFY(!links.opened.isEmpty());
    QCOMPARE(links.opened.first(), QUrl(QStringLiteral("https://example.org/lamp")));
    QTest::qWait(100);
    QVERIFY(ownOn(*log, linked).isEmpty());
    QDesktopServices::unsetUrlHandler(QStringLiteral("https"));

    // A chip of ours, on a note of a heart.
    const QString heart = QStringLiteral("\u2764\uFE0F");
    const ChatLogIdx oil = note(QStringLiteral("Oil"));
    QString own;
    QVERIFY(log->toggleOwnReaction(oil, heart, &own));
    QTest::qWait(300);
    const ChatLine::Ptr chipped = lineOf(*transcript, oil);
    QVERIFY(chipped);
    const auto* const notes = partOf<AirEntryNotes>(*chipped);
    QVERIFY(notes);
    QTRY_VERIFY(!notes->plates().isEmpty());
    const QPoint onChip = transcript->mapFromScene(notes->mapToScene(notes->plates().first().center()));
    QVERIFY(transcript->viewport()->rect().contains(onChip));
    pause();
    doubleClick(*transcript, onChip);
    QTest::qWait(200);
    QCOMPARE(ownOn(*log, oil), heart);
}

void TestQuickReactionClick::aDoubleClickOnAPictureOpensItOnceAndPutsNothing()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    QImage image(160, 120, QImage::Format_RGB32);
    image.fill(Qt::darkCyan);
    const QString path = dir.filePath(QStringLiteral("lake.png"));
    QVERIFY(image.save(path));
    const ChatLogIdx photo = log->getNextIdx();
    Air::ForwardPiece piece;
    piece.kind = Air::ForwardPiece::Kind::Album;
    piece.paths = QStringList{path};
    QVERIFY(form->takeForward({piece}).went);
    QTRY_VERIFY(log->getNextIdx().get() > photo.get());
    // The picture of the note, as the transcript shows it: an album of one, or a file's picture.
    QPoint onPicture(-1, -1);
    QElapsedTimer waited;
    waited.start();
    while (onPicture.y() < 0 && waited.elapsed() < 10000) {
        QTest::qWait(50);
        const ChatLine::Ptr line = lineOf(*transcript, photo);
        const auto* const proxy = line ? qobject_cast<ChatLineContentProxy*>(line->getContent(1)) : nullptr;
        QWidget* const shown = proxy ? proxy->getWidget() : nullptr;
        if (!shown || !shown->graphicsProxyWidget()) {
            continue;
        }
        QWidget* box = shown->findChild<QWidget*>(QStringLiteral("filePreview"));
        if (!box && qobject_cast<AirAlbumGrid*>(shown)) {
            box = shown;
        }
        if (box && box->isVisible()) {
            const QPointF inShown(box->mapTo(shown, box->rect().center()));
            onPicture = transcript->mapFromScene(shown->graphicsProxyWidget()->mapToScene(inShown));
        }
    }
    QVERIFY(transcript->viewport()->rect().contains(onPicture));
    QTest::qWait(300);
    QCOMPARE(viewers(), 0);

    doubleClick(*transcript, onPicture);
    QTRY_COMPARE(viewers(), 1);
    QTest::qWait(QApplication::doubleClickInterval() + 100);
    QCOMPARE(viewers(), 1);
    QVERIFY(ownOn(*log, photo).isEmpty());
    for (QWidget* const window : QApplication::topLevelWidgets()) {
        if (qobject_cast<ImageViewerWidget*>(window) && window->isVisible()) {
            window->close();
        }
    }
    QTRY_COMPARE(viewers(), 0);
    dispatcher->setSavedFolder(QString());
}

void TestQuickReactionClick::nothingIsPutWhileNotesAreChosen()
{
    const ChatLogIdx salt = note(QStringLiteral("Salt"));
    const ChatLogIdx honey = note(QStringLiteral("Honey"));
    const QPoint onSalt = middleOf(*transcript, lineOf(*transcript, salt), 1);
    const QPoint onHoney = middleOf(*transcript, lineOf(*transcript, honey), 1);
    QVERIFY(transcript->viewport()->rect().contains(onSalt));
    QVERIFY(transcript->viewport()->rect().contains(onHoney));
    // Select from the menu of a note.
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, onSalt, transcript->viewport()->mapToGlobal(onSalt));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    QPointer<AirMessagePopup> menu = form->findChild<AirMessagePopup*>();
    QVERIFY(menu);
    bool chosen = false;
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        if (row->text() == AirStrings::text(AirStrings::Text::MessageSelect)) {
            row->click();
            chosen = true;
            break;
        }
    }
    QVERIFY(chosen);
    AirSelectionBar* const selectionBar = form->findChild<AirSelectionBar*>();
    QVERIFY(selectionBar);
    QTRY_VERIFY(selectionBar->isVisible());

    pause();
    doubleClick(*transcript, onHoney);
    QTest::qWait(200);
    QVERIFY(ownOn(*log, honey).isEmpty());
    QVERIFY(ownOn(*log, salt).isEmpty());
    emit selectionBar->cancelRequested();
    QTRY_VERIFY(!selectionBar->isVisible());
}

/**
 * A group: a text of a member with its id takes the reaction; ours still in transit has no id yet,
 * takes none, and a double click on it chooses the word as before.
 */
void TestQuickReactionClick::inAGroupATextOfAMemberTakesItAndOursInTransitChoosesTheWord()
{
    std::unique_ptr<Group> group(new Group(groupNumber,
                                           core->getGroupPersistentId(static_cast<uint32_t>(groupNumber)),
                                           QStringLiteral("Lessons"), false, QStringLiteral("Me"), *core,
                                           *core, friendList));
    NotesDispatcher none(nullptr);
    std::unique_ptr<SessionChatLog> groupLog(new SessionChatLog(*core, friendList, groupList));
    std::unique_ptr<GroupChatForm> groupForm(new GroupChatForm(*core, group.get(), *groupLog, none, *settings,
                                                               *documents, *smileys, style, messages,
                                                               friendList, groupList));
    groupForm->resize(640, 560);
    groupForm->setVisible(true);
    QVERIFY(QTest::qWaitForWindowExposed(groupForm.get()));
    ChatWidget* const view = groupForm->findChild<ChatWidget*>();
    QVERIFY(view);

    Message theirs;
    theirs.isAction = false;
    theirs.content = QStringLiteral("Grapes");
    theirs.timestamp = QDateTime::currentDateTime().addSecs(-60);
    theirs.wireId = QByteArray::fromHex("0000000b");
    const ChatLogIdx grapes = groupLog->getNextIdx();
    groupLog->onMessageReceived(keyOf('\x33'), theirs);
    Message ours;
    ours.isAction = false;
    ours.content = QStringLiteral("Olives");
    ours.timestamp = QDateTime::currentDateTime();
    const ChatLogIdx olives = groupLog->getNextIdx();
    groupLog->onMessageReceived(core->getSelfPublicKey(), ours);
    QElapsedTimer waited;
    waited.start();
    while ((!lineOf(*view, grapes) || !lineOf(*view, olives)) && waited.elapsed() < 5000) {
        QTest::qWait(20);
    }
    QTest::qWait(200);
    const QPoint onGrapes = middleOf(*view, lineOf(*view, grapes), 1);
    QVERIFY(view->viewport()->rect().contains(onGrapes));

    doubleClick(*view, onGrapes);
    QTRY_COMPARE(ownOn(*groupLog, grapes), QStringLiteral("\U0001F44D"));
    QVERIFY(!view->hasTextToBeCopied());

    pause();
    // Our chip under Grapes moves Olives down: its point is taken once the lines stand still.
    const QPoint onOlives = middleOf(*view, lineOf(*view, olives), 1);
    QVERIFY(view->viewport()->rect().contains(onOlives));
    doubleClick(*view, onOlives);
    QTRY_VERIFY(view->hasTextToBeCopied());
    QCOMPARE(view->getSelectedText(), QStringLiteral("Olives"));
    QVERIFY(ownOn(*groupLog, olives).isEmpty());

    groupForm.reset();
    groupLog.reset();
    group.reset();
}

int main(int argc, char* argv[])
{
    // The forms need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // A Settings reads and writes the settings of the home folder: the test gets a home of its own,
    // which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestQuickReactionClick test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "quickreactionclick_test.moc"
