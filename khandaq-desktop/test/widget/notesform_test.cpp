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

// KHANDAQ (28.11.2026): the edit of a message in the field (SPEC 28.11, item 1), which every chat
// shares with Saved Messages since (GenericChatForm::startEdit), driven through a form of notes
// the way the window drives it: the field and the bar over it, Enter and Esc. KHANDAQ (28.11.2026,
// review): and through a form that edits and takes pasted pictures as the chats do. KHANDAQ
// (sounds, 29.11.2026): a Send says once that the person sent. KHANDAQ (inbox #81): the head and
// the line under the field of a person online in one of our groups, as the window holds them, and
// pictures of the tiles of a member who wears the photo of their contact. KHANDAQ (inbox #110):
// several pinned messages on the bar over the transcript.

#include "src/widget/form/notesform.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/core/khandaqlimits.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/names/namerules.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airsounds.h"
#include "src/model/group.h"
#include "src/model/message.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/model/systemmessage.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/chatlog/airbubbleitem.h"
#include "src/chatlog/chatline.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/airlabel.h"
#include "src/widget/air/airchatparts.h"
#include "src/persistence/emojirules.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/aircomposer.h"
#include "src/widget/air/airdossier.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airpinnedbar.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/chatformheader.h"
#include "src/widget/contentlayout.h"
#include "src/widget/style.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"
#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/air/airvoiceencoder.h"
#include "src/widget/air/airmediaparts.h"
#include "test/widget/openfiles.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoreidhandler.h"
#include "mock/mockcoresettings.h"
#include "mock/mockgroupquery.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QLabel>
#include <QPainter>
#include <QPixmap>
#include <QPushButton>
#include <QScreen>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTranslator>
#include <QWindow>
#include <QtTest/QtTest>

#include <cmath>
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

/**
 * Edits as a chat with a person or a group does, by the default saveEdit, and takes pasted
 * pictures as they do; what it would send it keeps instead.
 */
/**
 * What ChatForm::refreshHead says of a person with this reach whom these groups, in the order of
 * the list, show or not, while our own node is online: the line under the name and the line under
 * the field.
 */
void sayReach(ChatFormHeader& head, AirComposer& composer, const Air::Reach& reach,
              const QVector<Air::GroupSighting>& groups)
{
    const int seen = Air::groupSeenIn(reach, groups);
    const QString group = seen < 0 ? QString() : groups.at(seen).name;
    head.setPresence(AirStrings::presenceText(reach, false, group));
    const Air::ComposeHint hint = Air::ComposeHint::make(false, true);
    composer.setHint(AirStrings::composeHintText(hint), hint.dot);
    // Each layout between the labels and the window asks the next one up in an event of its own.
    for (int pass = 0; pass < 8; ++pass) {
        QCoreApplication::processEvents();
    }
}

/** A group of the list that shows the person, or not: connected, with their member online. */
Air::GroupSighting sighting(const QString& name, bool connected, bool memberOnline)
{
    Air::GroupSighting group;
    group.name = name;
    group.connected = connected;
    group.memberOnline = memberOnline;
    return group;
}

/** Whether some label under parent shows exactly this text. */
bool showsText(const QWidget* parent, const QString& text)
{
    for (const QLabel* const label : parent->findChildren<QLabel*>()) {
        if (label->text() == text && label->isVisibleTo(parent)) {
            return true;
        }
    }
    return false;
}

class EditingForm : public GenericChatForm
{
public:
    EditingForm(const Core& core_, const Chat* chat_, IChatLog& log_,
                IMessageDispatcher& dispatcher_, DocumentCache& documents, SmileyPack& smileys,
                Settings& settings_, Style& style_, IMessageBoxManager& messages_,
                FriendList& friends, GroupList& groups)
        : GenericChatForm(core_, chat_, log_, dispatcher_, documents, smileys, settings_, style_,
                          messages_, friends, groups)
    {
        takePastedImages();
    }

    /** What canEdit says: in a chat, its 48 hours or a deletion make it false. */
    bool editable = true;
    /** KHANDAQ (parity MSG-03): the text waits unsent: it changes in place, while inPlaceTakes. */
    bool waits = false;
    bool inPlaceTakes = true;
    /** KHANDAQ (parity MSG-03): the texts changeInPlace was handed, in turn. */
    QStringList changedInPlace;
    /** What canSendNow says: a group where nobody else is online says no. */
    bool sendsNow = true;
    /** The texts sendEdit was handed, in turn. */
    QStringList edits;
    /** The files sendPreparedFiles was handed, in turn. */
    QStringList files;
    /** KHANDAQ (inbox #44): where the log stood as each file was handed. */
    std::vector<ChatLogIdx> logAtFiles;
    /** KHANDAQ (inbox #44): the id of a file whose offer goes later, as a group's; none here. */
    QByteArray queuedFile;

    /**
     * KHANDAQ (sounds, 29.11.2026): files sent apart from a Send, as the paperclip's dialog and a
     * voice note send them.
     */
    void sendApart(const QStringList& paths)
    {
        sendPreparedFiles(paths);
    }
    /** KHANDAQ (K-01): a reply to the entry at idx starts, as its menu starts it. */
    bool replyTo(ChatLogIdx idx)
    {
        return startReply(idx);
    }

protected:
    bool canEdit(ChatLogIdx idx) const override
    {
        std::ignore = idx;
        return editable;
    }
    Air::EditWay editWayOf(ChatLogIdx idx) const override
    {
        std::ignore = idx;
        return !editable ? Air::EditWay::None
               : waits   ? Air::EditWay::InPlace
                         : Air::EditWay::Packet;
    }
    bool canSendNow() const override
    {
        return sendsNow;
    }
    bool changeInPlace(ChatLogIdx idx, const QString& raw) override
    {
        std::ignore = idx;
        if (!inPlaceTakes) {
            return false;
        }
        changedInPlace.append(raw);
        return true;
    }
    void sendEdit(ChatLogIdx idx, const QString& raw) override
    {
        std::ignore = idx;
        edits.append(raw);
    }
    void sendPreparedFiles(const QStringList& paths) override
    {
        files.append(paths);
        logAtFiles.push_back(chatLog.getNextIdx());
        captionFile = queuedFile;
        // KHANDAQ (sounds, 29.11.2026): they went, as the chats say (ChatForm::sendLocalFiles).
        personSent();
    }
    void onScreenshotClicked() override {}
    void onAttachClicked() override {}

public:
    /** KHANDAQ (task 24): the entries deleted for everyone, in turn. */
    std::vector<ChatLogIdx> deletedForEveryone;

protected:
    void deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone) override
    {
        if (everyone) {
            deletedForEveryone.insert(deletedForEveryone.end(), entries.begin(), entries.end());
        }
        GenericChatForm::deleteEntries(entries, everyone);
    }
};

/** KHANDAQ (inbox #44): notes that keep the files the words of a Send were sent after. */
class CaptionNotesDispatcher : public NotesDispatcher
{
public:
    CaptionNotesDispatcher()
        : NotesDispatcher(nullptr)
    {
    }

    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendCaption(bool isAction, const QString& content, const QByteArray& fileId) override
    {
        captionFiles.append(fileId);
        return NotesDispatcher::sendCaption(isAction, content, fileId);
    }

    /** The files sendCaption was handed, in turn. */
    QList<QByteArray> captionFiles;
};

/**
 * KHANDAQ (inbox #81): a column of the window with a conversation of its own in it, the head over
 * the form, as the window holds them (GenericChatForm::show).
 */
struct Column
{
    NotesChat chat;
    NotesDispatcher dispatcher{nullptr};
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<EditingForm> form;
    QWidget window;
    ContentLayout* content = nullptr;
    ChatFormHeader* head = nullptr;
    AirComposer* composer = nullptr;

    Column(Core& core, DocumentCache& documents, SmileyPack& smileys, Settings& settings,
           Style& style, IMessageBoxManager& messages, FriendList& friends, GroupList& groups,
           int width)
        : log{makeNotesLog(nullptr, dispatcher, core, friends, groups)}
        , form{new EditingForm(core, &chat, *log, dispatcher, documents, smileys, settings, style,
                               messages, friends, groups)}
    {
        window.resize(width, 480);
        content = new ContentLayout(settings, style, &window);
        form->show(content);
        window.show();
        head = window.findChild<ChatFormHeader*>();
        composer = form->findChild<AirComposer*>();
    }

    ~Column()
    {
        // The form and its head leave the window before it goes, and nobody else deletes the head.
        content->clear();
        delete head;
    }
};
} // namespace

namespace {
/** KHANDAQ (task 24): the entry at idx is part of the album whose first item is at first. */
bool chatLogAlbumAnchor(const ChatWidget& transcript, ChatLogIdx idx, ChatLogIdx first)
{
    const Air::Album::Grid* const album = transcript.albumOf(idx);
    return album && !album->items.isEmpty() && album->items.at(0) == static_cast<qint64>(first.get());
}

/** KHANDAQ (task 24): a line of the transcript draws an album whose time says "edited". */
bool albumSaysEdited(const ChatWidget& transcript)
{
    const QString edited = AirStrings::text(AirStrings::Text::MessageEdited);
    for (const ChatLine::Ptr& line : transcript.spokenLines()) {
        const auto* const time = line ? qobject_cast<const AirLabel*>(line->getContent(2)) : nullptr;
        if (time && time->getLead() == edited) {
            return true;
        }
    }
    return false;
}
} // namespace

/** KHANDAQ (13.12.2026): an output that plays nothing, for a note heard to its end. */
class QuietSink : public QObject, public IAudioSink
{
    Q_OBJECT
public:
    void playAudioBuffer(const int16_t*, int, unsigned, int) const override {}
    void playMono16Sound(const IAudioSink::Sound&, const QString&) override {}
    void startLoop() override {}
    void stopLoop() override {}
    operator bool() const override
    {
        return true;
    }

    SIGNAL_IMPL(QuietSink, finishedPlaying, void)
    SIGNAL_IMPL(QuietSink, invalidated, void)
};

class QuietAudio : public IAudioControl
{
public:
    ~QuietAudio() override;

    void setOutputVolume(qreal) override {}
    qreal maxOutputVolume() const override
    {
        return 1;
    }
    qreal minOutputVolume() const override
    {
        return 0;
    }
    qreal minInputGain() const override
    {
        return 0;
    }
    qreal maxInputGain() const override
    {
        return 0;
    }
    qreal inputGain() const override
    {
        return 0;
    }
    void setInputGain(qreal) override {}
    qreal minInputThreshold() const override
    {
        return 0;
    }
    qreal maxInputThreshold() const override
    {
        return 0;
    }
    qreal getInputThreshold() const override
    {
        return 0;
    }
    void setInputThreshold(qreal) override {}
    void reinitInput(const QString&) override {}
    bool reinitOutput(const QString&) override
    {
        return true;
    }
    bool isOutputReady() const override
    {
        return true;
    }
    QStringList outDeviceNames() override
    {
        return QStringList();
    }
    QStringList inDeviceNames() override
    {
        return QStringList();
    }
    std::unique_ptr<IAudioSink> makeSink() override
    {
        return std::unique_ptr<IAudioSink>(new QuietSink);
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>(new QuietSink);
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        return std::unique_ptr<IAudioSource>();
    }
};

QuietAudio::~QuietAudio() = default;

class TestNotesForm : public QObject
{
    Q_OBJECT
public:
    explicit TestNotesForm(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void enterSavesTheWordsAndGivesTheDraftBack();
    void aCaptionIsSavedAsAnEditAndEmptyItGoesForEveryone();
    void anEditedCaptionLetsNoRemovedEmojiThrough();
    void theMenuOfAnAlbumEditsItsCaption();
    void theMenuOfAPhotoEditsItsCaption();
    void aPhotoIsDeletedWithItsCaption();
    void selectStaysWhileTheForwardIsChosen();
    void aCaptionIsChosenWithItsPictureInSelect();
    void escCancelsAndGivesTheQuoteBack();
    void wordsOfNoneButSpacesKeepTheEditor();
    void aPastedPictureWaitsBehindTheEdit();
    void anEntryNoLongerOursToEditEndsTheEditUnsent();
    void anEntryThatEndsTakesItsReplyAndItsEditTheWordsStay();
    void twoEntriesOfOneMillisecondAreRepliedToApart();
    void theLatestTimeIsThatOfAnEntryLeft();
    void thePictureGoesBeforeItsWords();
    void aPictureOverTheFieldIsSavedBeforeItsCaption();
    void aSendSaysOnceThatItWent();
    void filesForwardedIntoSavedMessagesAreKeptAsCopies();
    void aForwardedFileIsKeptUnderTheNameItCameWith();
    void aForwardedFileIsKeptWithItsLineAndItsTag();
    void aSavedNoteJustHeardIsDeletedWithItsFile();
    void aLongSavedNoteIsDeletedAtOnceWhileItIsRead();
    void aReplyToAnEntryWhoseAuthorNothingProvedNamesNobody();
    void severalPinsTakeTurnsOnTheBar();
    void theMenuOfANoteRepliesAndReactsOnThisDevice();
    void aForwardKeptInSavedMessagesIsNeverEdited();
    void everyReactionIsOneThePickerOffers();
    void theReactionsTakeThePicturesOfThePack();
    void theHeadNamesTheGroupAPersonNotLinkedIsOnlineIn();
    void aShorterNameLeavesNoChevronBehindIt();
    void screenshotsOfAPersonOnlineInAGroup();
    void screenshotsOfAMemberWearingTheirContactsPhoto();
    void theHeadOfAPersonHasNoLinkMarkAndNoDay();
    void theBellOfTheHeadFollowsTheMute();
    void screenshotsOfPresence();

private:
    QString text(ChatLogIdx idx) const;
    QStringList menuRowsOf(ChatLogIdx entry);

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
    ChatTextEdit* field = nullptr;
    ChatQuotePreview* bar = nullptr;
    /** The form that edits as the chats do, on a log of its own. */
    NotesChat editChat;
    std::unique_ptr<CaptionNotesDispatcher> editDispatcher;
    std::unique_ptr<SessionChatLog> editLog;
    std::unique_ptr<EditingForm> editForm;
    ChatTextEdit* editField = nullptr;
    ChatQuotePreview* editBar = nullptr;
    QPushButton* editSend = nullptr;
    /** The picture that waits over its field. */
    QPushButton* picture = nullptr;
};

void TestNotesForm::initTestCase()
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
    // A core that is never started or told of a node: it stays off every network.
    core = Core::makeToxCore({}, coreSettings, noNodes);
    if (!core) {
        QSKIP("No core for the form");
    }
    // Notes without a database live until the test ends.
    dispatcher.reset(new NotesDispatcher(nullptr));
    log = makeNotesLog(nullptr, *dispatcher, *core, friendList, groupList);
    form.reset(new NotesForm(*core, chat, *log, *dispatcher, *documents, *smileys, *settings,
                             style, messages, friendList, groupList));
    form->resize(640, 480);
    // GenericChatForm::show puts a form into the window's layout; the test shows it alone.
    form->setVisible(true);
    field = form->findChild<ChatTextEdit*>();
    bar = form->findChild<ChatQuotePreview*>();
    QVERIFY(field);
    QVERIFY(bar);

    editDispatcher.reset(new CaptionNotesDispatcher());
    editLog = makeNotesLog(nullptr, *editDispatcher, *core, friendList, groupList);
    editForm.reset(new EditingForm(*core, &editChat, *editLog, *editDispatcher, *documents,
                                   *smileys, *settings, style, messages, friendList, groupList));
    editForm->resize(640, 480);
    editForm->setVisible(true);
    editField = editForm->findChild<ChatTextEdit*>();
    editBar = editForm->findChild<ChatQuotePreview*>();
    editSend = editForm->findChild<QPushButton*>(QStringLiteral("sendButton"));
    // The picture's button is the one of 100 by 100 (GenericChatForm::GenericChatForm).
    for (QPushButton* const button : editForm->findChildren<QPushButton*>()) {
        if (button->minimumSize() == QSize(100, 100) && button->maximumSize() == QSize(100, 100)) {
            QVERIFY(!picture);
            picture = button;
        }
    }
    QVERIFY(editField);
    QVERIFY(editBar);
    QVERIFY(editSend);
    QVERIFY(picture);
}

void TestNotesForm::cleanupTestCase()
{
    editForm.reset();
    editLog.reset();
    editDispatcher.reset();
    form.reset();
    log.reset();
    dispatcher.reset();
    core.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

QString TestNotesForm::text(ChatLogIdx idx) const
{
    return log->at(idx).getContentAsMessage().message.content;
}

/** The rows of the menu a right click on the entry opens, which is closed again; none without one. */
QStringList TestNotesForm::menuRowsOf(ChatLogIdx entry)
{
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    if (!transcript) {
        return {};
    }
    const QWidget* const viewport = transcript->viewport();
    QPoint point(-1, -1);
    for (int y = viewport->height() - 1; y >= 0 && point.y() < 0; y -= 4) {
        for (int x = 0; x < viewport->width(); x += 16) {
            ChatLogIdx at{0};
            if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), at) && at == entry) {
                point = QPoint(x, y);
                break;
            }
        }
    }
    if (point.y() < 0) {
        return {};
    }
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    QPointer<AirMessagePopup> menu = form->findChild<AirMessagePopup*>();
    QStringList rows;
    if (menu) {
        for (AirMessageMenuRow* const row : menu->actionRows()) {
            rows.append(row->text());
        }
        menu->close();
        QTest::qWait(50);
    }
    return rows;
}

/**
 * The field takes the words of the note under "Editing", and Save stands for Send; Enter saves
 * them with "edited", and the field takes back the draft it held.
 */
void TestNotesForm::enterSavesTheWordsAndGivesTheDraftBack()
{
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Buy dates"));
    const ChatLogIdx note{log->getNextIdx().get() - 1};
    field->setPlainText(QStringLiteral("a draft"));

    form->startEdit(note);
    QVERIFY(bar->isEdit());
    QVERIFY(bar->isVisible());
    QCOMPARE(bar->quoteText(), QStringLiteral("Buy dates"));
    QCOMPARE(field->toPlainText(), QStringLiteral("Buy dates"));

    field->setPlainText(QStringLiteral("Buy dates and milk"));
    QTest::keyClick(field, Qt::Key_Return);
    QCOMPARE(text(note), QStringLiteral("Buy dates and milk"));
    QVERIFY(log->at(note).getContentAsMessage().marks.edited);
    QVERIFY(!bar->isEdit());
    QVERIFY(!bar->isVisible());
    QCOMPARE(field->toPlainText(), QStringLiteral("a draft"));
    // Nothing went as a new note.
    QCOMPARE(log->getNextIdx().get(), note.get() + 1);

    // The same words leave the note as it was, and end the edit.
    form->startEdit(note);
    QTest::keyClick(field, Qt::Key_Return);
    QVERIFY(!bar->isEdit());
    QCOMPARE(text(note), QStringLiteral("Buy dates and milk"));
    QCOMPARE(field->toPlainText(), QStringLiteral("a draft"));
    field->clear();
}

/** Esc, or the cross of the bar, end the edit with nothing saved: the quote that waited is back. */
void TestNotesForm::escCancelsAndGivesTheQuoteBack()
{
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Call the school"));
    const ChatLogIdx note{log->getNextIdx().get() - 1};
    bar->setQuoteText(QStringLiteral("at nine"));
    field->setPlainText(QStringLiteral("then"));

    form->startEdit(note);
    QVERIFY(bar->isEdit());
    QVERIFY(!bar->hasQuote());
    field->setPlainText(QStringLiteral("Call the school at ten"));
    QTest::keyClick(field, Qt::Key_Escape);
    QCOMPARE(text(note), QStringLiteral("Call the school"));
    QVERIFY(!log->at(note).getContentAsMessage().marks.edited);
    QVERIFY(!bar->isEdit());
    QVERIFY(bar->hasQuote());
    QCOMPARE(bar->quoteText(), QStringLiteral("at nine"));
    QCOMPARE(field->toPlainText(), QStringLiteral("then"));

    // The cross of the bar does the same.
    form->startEdit(note);
    bar->clearQuote();
    QVERIFY(!bar->isEdit());
    QCOMPARE(bar->quoteText(), QStringLiteral("at nine"));
    QCOMPARE(field->toPlainText(), QStringLiteral("then"));
    bar->clearQuote();
    field->clear();
}

/** Enter on words of none but spaces keeps the editor with them, and the note as it was. */
void TestNotesForm::wordsOfNoneButSpacesKeepTheEditor()
{
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Pick up the parcel"));
    const ChatLogIdx note{log->getNextIdx().get() - 1};
    form->startEdit(note);
    field->setPlainText(QStringLiteral("  \n "));
    QTest::keyClick(field, Qt::Key_Return);
    QVERIFY(bar->isEdit());
    QCOMPARE(field->toPlainText(), QStringLiteral("  \n "));
    QCOMPARE(text(note), QStringLiteral("Pick up the parcel"));
    QTest::keyClick(field, Qt::Key_Escape);
    QVERIFY(!bar->isEdit());
    QVERIFY(field->toPlainText().isEmpty());
}

/**
 * KHANDAQ (task 24): a caption is edited as a text is (startCaptionEdit): Save sends its new words as
 * the edit of the caption. Saved empty it goes, as Delete takes a text of ours, for everyone (the
 * owner's decision D3, 06.12.2026: the other clients drop an empty edit), and only while it is still
 * ours to change; a text saved empty keeps its editor, as before.
 */
void TestNotesForm::aCaptionIsSavedAsAnEditAndEmptyItGoesForEveryone()
{
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("At the lake"));
    const ChatLogIdx caption{editLog->getNextIdx().get() - 1};
    editForm->edits.clear();
    editForm->deletedForEveryone.clear();
    editForm->editable = true;

    editForm->startCaptionEdit(caption);
    QVERIFY(editBar->isEdit());
    QCOMPARE(editField->toPlainText(), QStringLiteral("At the lake"));
    editField->setPlainText(QStringLiteral("At the river"));
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editForm->edits, QStringList{QStringLiteral("At the river")});
    QVERIFY(!editBar->isEdit());

    editForm->startCaptionEdit(caption);
    editField->setPlainText(QStringLiteral("  "));
    editSend->click();
    QCOMPARE(editForm->deletedForEveryone, std::vector<ChatLogIdx>{caption});
    QCOMPARE(editForm->edits.size(), 1);
    QVERIFY(!editBar->isEdit());

    // No longer ours to change (its 48 hours passed): nothing goes, and the edit ends.
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("On the bridge"));
    const ChatLogIdx late{editLog->getNextIdx().get() - 1};
    editForm->startCaptionEdit(late);
    editForm->editable = false;
    editField->setPlainText(QString());
    editSend->click();
    QCOMPARE(editForm->deletedForEveryone.size(), size_t{1});
    QVERIFY(!editBar->isEdit());
    editForm->editable = true;

    // A text saved empty keeps its editor, as before.
    editForm->startEdit(late);
    editField->setPlainText(QStringLiteral("  "));
    editSend->click();
    QVERIFY(editBar->isEdit());
    QCOMPARE(editForm->deletedForEveryone.size(), size_t{1});
    QTest::keyClick(editField, Qt::Key_Escape);
    QVERIFY(!editBar->isEdit());
    // The tests after this one count the edits from none.
    editForm->edits.clear();
    editForm->deletedForEveryone.clear();
}

/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): an edited caption lets no removed emoji through. The field
 * drops them, so a caption of removed emoji alone comes into it empty: saved so, it stays, and never
 * goes for everyone as a caption saved empty does; words left as they were but for them save nothing.
 * The same rule as iOS (GroupCaptionEditTests) and Android (CaptionEmojiTest).
 */
void TestNotesForm::anEditedCaptionLetsNoRemovedEmojiThrough()
{
    const QString rainbow = QStringLiteral("\U0001F3F3\uFE0F\u200D\U0001F308");
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("At the lake ") + rainbow);
    const ChatLogIdx caption{editLog->getNextIdx().get() - 1};
    std::ignore = editDispatcher->sendMessage(false, rainbow);
    const ChatLogIdx flagAlone{editLog->getNextIdx().get() - 1};
    editForm->edits.clear();
    editForm->deletedForEveryone.clear();
    editForm->editable = true;

    // Saved as it came into the field: no edit goes.
    editForm->startCaptionEdit(caption);
    QVERIFY(editBar->isEdit());
    QCOMPARE(editField->toPlainText(), QStringLiteral("At the lake "));
    editSend->click();
    QCOMPARE(editForm->edits, QStringList{});
    QVERIFY(!editBar->isEdit());

    // New words with the flag typed or pasted: they go without it.
    editForm->startCaptionEdit(caption);
    editField->setPlainText(QStringLiteral("At the river ") + rainbow);
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editForm->edits, QStringList{QStringLiteral("At the river ")});
    QVERIFY(!editBar->isEdit());

    // The flag alone: the field is empty, and saved so the caption stays for everyone.
    editForm->startCaptionEdit(flagAlone);
    QVERIFY(editBar->isEdit());
    QCOMPARE(editField->toPlainText(), QString());
    editSend->click();
    QCOMPARE(editForm->deletedForEveryone, std::vector<ChatLogIdx>{});
    QCOMPARE(editForm->edits.size(), 1);
    QVERIFY(!editBar->isEdit());
    editForm->edits.clear();
}

/**
 * KHANDAQ (task 24): the menu of an album of ours offers Edit, which edits the album's caption (the
 * album has one caption, DESIGN-media-albums.md 2.3), and the album says "edited" before its time.
 * It was dropped on purpose ("An album is not edited").
 */
void TestNotesForm::theMenuOfAnAlbumEditsItsCaption()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    QStringList paths;
    for (const QString& name : {QStringLiteral("gate.png"), QStringLiteral("pond.png")}) {
        QImage image(64, 48, QImage::Format_RGB32);
        image.fill(name.startsWith(QLatin1Char('g')) ? Qt::darkGreen : Qt::darkBlue);
        const QString path = dir.filePath(name);
        QVERIFY(image.save(path));
        paths.append(path);
    }
    const ChatLogIdx start = log->getNextIdx();
    Air::ForwardPiece album;
    album.kind = Air::ForwardPiece::Kind::Album;
    album.paths = paths;
    album.text = QStringLiteral("The garden");
    QVERIFY(form->takeForward({album}).went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 3));
    const ChatLogIdx caption(start.get() + 2);
    QCOMPARE(text(caption), QStringLiteral("The garden"));

    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    ChatLogIdx found{0};
    QTRY_VERIFY(transcript->captionOf(start, &found));
    QCOMPARE(found, caption);
    QTest::qWait(200);
    // A point of the album's bubble, as a right click would find it.
    QPoint point(-1, -1);
    const QWidget* const viewport = transcript->viewport();
    for (int y = 0; y < viewport->height() && point.y() < 0; y += 4) {
        for (int x = 0; x < viewport->width(); x += 16) {
            ChatLogIdx entry{0};
            if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), entry)
                && chatLogAlbumAnchor(*transcript, entry, start)) {
                point = QPoint(x, y);
                break;
            }
        }
    }
    QVERIFY2(point.y() >= 0, "the album has no bubble on the screen");
    // With KHANDAQ_CAPTION_SHOTS naming a folder, pictures for the eyes: the album, its menu, the caption edited.
    const QString shots = qEnvironmentVariable("KHANDAQ_CAPTION_SHOTS");
    const auto shoot = [&shots](QWidget* widget, const QString& name) {
        if (!shots.isEmpty() && widget) {
            QDir().mkpath(shots);
            widget->grab().save(QDir(shots).filePath(QStringLiteral("desktop-%1.png").arg(name)));
        }
    };
    shoot(form.get(), QStringLiteral("caption-1-album"));
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    QPointer<AirMessagePopup> menu = form->findChild<AirMessagePopup*>();
    QVERIFY(menu);
    QTest::qWait(100);
    shoot(menu.data(), QStringLiteral("caption-2-menu"));
    AirMessageMenuRow* edit = nullptr;
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        if (row->text() == AirStrings::text(AirStrings::Text::MessageEdit)) {
            edit = row;
        }
    }
    QVERIFY2(edit, "the menu of an album of ours has no Edit");
    edit->click();
    QTRY_VERIFY(!menu);
    QVERIFY(bar->isEdit());
    QCOMPARE(field->toPlainText(), QStringLiteral("The garden"));
    QTest::qWait(100);
    shoot(form.get(), QStringLiteral("caption-3-editing"));
    field->setPlainText(QStringLiteral("The orchard"));
    QTest::keyClick(field, Qt::Key_Return);
    QVERIFY(!bar->isEdit());
    QCOMPARE(text(caption), QStringLiteral("The orchard"));
    QTRY_VERIFY(albumSaysEdited(*transcript));
    QTest::qWait(200);
    shoot(form.get(), QStringLiteral("caption-4-edited"));
    dispatcher->setSavedFolder(QString());
}

/**
 * KHANDAQ (task 24): the menu of a photo of ours with a caption offers Edit, which edits the caption: a click on the
 * picture opened the menu of the file, which had none (only a click on the words of the caption did).
 */
void TestNotesForm::theMenuOfAPhotoEditsItsCaption()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    QImage image(120, 90, QImage::Format_RGB32);
    image.fill(Qt::darkCyan);
    const QString path = dir.filePath(QStringLiteral("lake.png"));
    QVERIFY(image.save(path));
    const ChatLogIdx start = log->getNextIdx();
    // One picture with words goes as a photo with its caption after it, once the photo is kept.
    Air::ForwardPiece photo;
    photo.kind = Air::ForwardPiece::Kind::Album;
    photo.paths = QStringList{path};
    photo.text = QStringLiteral("At the lake");
    QVERIFY(form->takeForward({photo}).went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 2));
    QCOMPARE(log->at(start).getContentType(), ChatLogItem::ContentType::fileTransfer);
    const ChatLogIdx caption(start.get() + 1);
    QCOMPARE(log->at(caption).getContentType(), ChatLogItem::ContentType::message);
    QCOMPARE(text(caption), QStringLiteral("At the lake"));

    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    ChatLogIdx found{0};
    QTRY_VERIFY(transcript->captionOf(start, &found));
    QCOMPARE(found, caption);
    QTest::qWait(200);
    // A point of the picture, as a right click would find it: of the file, not of its caption.
    QPoint point(-1, -1);
    const QWidget* const viewport = transcript->viewport();
    for (int y = 0; y < viewport->height() && point.y() < 0; y += 4) {
        for (int x = 0; x < viewport->width(); x += 16) {
            ChatLogIdx entry{0};
            if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), entry) && entry == start) {
                point = QPoint(x, y);
                break;
            }
        }
    }
    QVERIFY2(point.y() >= 0, "the photo has no bubble on the screen");
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    QPointer<AirMessagePopup> menu = form->findChild<AirMessagePopup*>();
    QVERIFY(menu);
    AirMessageMenuRow* edit = nullptr;
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        if (row->text() == AirStrings::text(AirStrings::Text::MessageEdit)) {
            edit = row;
        }
    }
    QVERIFY2(edit, "the menu of a photo of ours with a caption has no Edit");
    edit->click();
    QTRY_VERIFY(!menu);
    QVERIFY(bar->isEdit());
    QCOMPARE(field->toPlainText(), QStringLiteral("At the lake"));
    field->setPlainText(QStringLiteral("At the river"));
    QTest::keyClick(field, Qt::Key_Return);
    QVERIFY(!bar->isEdit());
    QCOMPARE(text(caption), QStringLiteral("At the river"));
    dispatcher->setSavedFolder(QString());
}

/**
 * KHANDAQ (14.12.2026, inbox #146, MESSAGE-MENU.md 2.2): Delete of a photo takes the caption drawn
 * under it, from the photo's menu and from Select, as an album takes its own: the caption stayed as
 * a note of its own. The question counts them as one message.
 */
void TestNotesForm::aPhotoIsDeletedWithItsCaption()
{
    Translator::translate(QStringLiteral("en"));
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    QImage image(120, 90, QImage::Format_RGB32);
    image.fill(Qt::darkCyan);
    const QString path = dir.filePath(QStringLiteral("lake.png"));
    QVERIFY(image.save(path));
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    const QWidget* const viewport = transcript->viewport();
    const auto pointOf = [&](ChatLogIdx wanted) {
        for (int y = 0; y < viewport->height(); y += 4) {
            for (int x = 0; x < viewport->width(); x += 16) {
                ChatLogIdx entry{0};
                if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), entry)
                    && entry == wanted) {
                    return QPoint(x, y);
                }
            }
        }
        return QPoint(-1, -1);
    };
    const auto clickRow = [&](const QString& words) {
        QPointer<AirMessagePopup> menu = form->findChild<AirMessagePopup*>();
        if (!menu) {
            return false;
        }
        for (AirMessageMenuRow* const row : menu->actionRows()) {
            if (row->text() == words) {
                row->click();
                return true;
            }
        }
        return false;
    };
    // The question's Delete for Me, once it shows: found without a click, as QTRY_VERIFY asks it again.
    const auto forMeButton = [&]() -> QAbstractButton* {
        const QString forMe = AirStrings::text(AirStrings::Text::MessageDeleteForMe);
        for (AirDialog* const dialog : form->window()->findChildren<AirDialog*>()) {
            if (!dialog->isVisible()) {
                continue;
            }
            for (QAbstractButton* const button : dialog->findChildren<QAbstractButton*>()) {
                if (button->isVisible() && button->text() == forMe) {
                    return button;
                }
            }
        }
        return nullptr;
    };

    for (const bool fromSelect : {false, true}) {
        const ChatLogIdx photo = log->getNextIdx();
        Air::ForwardPiece piece;
        piece.kind = Air::ForwardPiece::Kind::Album;
        piece.paths = QStringList{path};
        piece.text = fromSelect ? QStringLiteral("Chosen in Select") : QStringLiteral("At the lake");
        QVERIFY(form->takeForward({piece}).went);
        QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(photo.get() + 2));
        const ChatLogIdx caption(photo.get() + 1);
        ChatLogIdx found{0};
        QTRY_VERIFY(transcript->captionOf(photo, &found));
        QCOMPARE(found, caption);
        QTest::qWait(200);
        QPoint point(-1, -1);
        QTRY_VERIFY((point = pointOf(photo)).y() >= 0);
        QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
        QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
        QVERIFY(form->findChild<AirMessagePopup*>());
        if (fromSelect) {
            QVERIFY(clickRow(AirStrings::text(AirStrings::Text::MessageSelect)));
            AirSelectionBar* const selectionBar = form->findChild<AirSelectionBar*>();
            QVERIFY(selectionBar);
            QTRY_VERIFY(selectionBar->isVisible());
            emit selectionBar->deleteRequested();
        } else {
            QVERIFY(clickRow(AirStrings::text(AirStrings::Text::MessageDelete)));
        }
        QTRY_VERIFY(forMeButton());
        forMeButton()->click();
        QTRY_VERIFY(!dispatcher->hasNote(photo));
        QVERIFY2(!dispatcher->hasNote(caption), fromSelect ? "the caption stayed after Select" : "the caption stayed");
    }
    dispatcher->setSavedFolder(QString());
}

/**
 * KHANDAQ (14.12.2026, inbox #168, DESIGN-forward-multi.md 9): Forward of the Select bar leaves
 * the choice as it is while the chats are chosen: the window's picker left by Cancel or Esc gives
 * it back, and only Send ends it (forwardWent). Select ended as the picker opened.
 */
void TestNotesForm::selectStaysWhileTheForwardIsChosen()
{
    Translator::translate(QStringLiteral("en"));
    QTest::qWait(20);
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Forward me"));
    const ChatLogIdx first{log->getNextIdx().get() - 1};
    QTest::qWait(200);
    // The menu of the note, then Select in it: the note is chosen.
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    const QWidget* const viewport = transcript->viewport();
    QPoint point(-1, -1);
    for (int y = viewport->height() - 1; y >= 0 && point.y() < 0; y -= 4) {
        for (int x = 0; x < viewport->width(); x += 16) {
            ChatLogIdx at{0};
            if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), at) && at == first) {
                point = QPoint(x, y);
                break;
            }
        }
    }
    QVERIFY2(point.y() >= 0, "the note has no bubble on the screen");
    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
    QPointer<AirMessagePopup> menu = form->findChild<AirMessagePopup*>();
    QVERIFY(menu);
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        if (row->text() == AirStrings::text(AirStrings::Text::MessageSelect)) {
            row->click();
            break;
        }
    }
    AirSelectionBar* const selectionBar = form->findChild<AirSelectionBar*>();
    QVERIFY(selectionBar);
    QTRY_VERIFY(selectionBar->isVisible());

    QVector<int> asked;
    const QMetaObject::Connection asking = QObject::connect(
        form.get(), &GenericChatForm::forwardRequested, form.get(),
        [&asked](const QVector<Air::ForwardItem>& items, bool, const QString&) { asked.append(items.size()); });
    emit selectionBar->forwardRequested();
    QCOMPARE(asked, QVector<int>{1});
    QCoreApplication::processEvents();
    QVERIFY2(selectionBar->isVisible(), "Select ended as the picker opened");
    // Left without Send: the same choice goes again.
    emit selectionBar->forwardRequested();
    QCOMPARE(asked, (QVector<int>{1, 1}));
    // Send went: Select ends.
    form->forwardSent();
    QTRY_VERIFY(!selectionBar->isVisible());
    QObject::disconnect(asking);
}

/**
 * KHANDAQ (MSG-09, docs/MESSAGE-MENU.md 2.2): the words under a photo take no mark of their own in
 * Select: a click on them, in the transcript or beside them in the column of marks, chooses the
 * photo, here takes it away, and Select ends with it. They stood as a message of their own with a
 * mark of their own.
 */
void TestNotesForm::aCaptionIsChosenWithItsPictureInSelect()
{
    Translator::translate(QStringLiteral("en"));
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    QImage image(120, 90, QImage::Format_RGB32);
    image.fill(Qt::darkCyan);
    const QString path = dir.filePath(QStringLiteral("lake.png"));
    QVERIFY(image.save(path));
    const ChatLogIdx photo = log->getNextIdx();
    Air::ForwardPiece piece;
    piece.kind = Air::ForwardPiece::Kind::Album;
    piece.paths = QStringList{path};
    piece.text = QStringLiteral("At the lake");
    QVERIFY(form->takeForward({piece}).went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(photo.get() + 2));
    const ChatLogIdx caption(photo.get() + 1);
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    ChatLogIdx found{0};
    QTRY_VERIFY(transcript->captionOf(photo, &found));
    QCOMPARE(found, caption);
    QTest::qWait(200);
    AirSelectionBar* const selectionBar = form->findChild<AirSelectionBar*>();
    AirSelectionGutter* const gutter = form->findChild<AirSelectionGutter*>();
    QVERIFY(selectionBar);
    QVERIFY(gutter);
    const QWidget* const viewport = transcript->viewport();
    // A point of the entry, as a click would find it: a point of none would open the menu of the
    // chat, which runs a loop of its own.
    const auto pointOf = [transcript, viewport](ChatLogIdx wanted) {
        for (int y = 0; y < viewport->height(); y += 4) {
            for (int x = 0; x < viewport->width(); x += 16) {
                ChatLogIdx entry{0};
                if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), entry)
                    && entry == wanted) {
                    return QPoint(x, y);
                }
            }
        }
        return QPoint(-1, -1);
    };
    // Select of the photo's own menu.
    const auto selectThePhoto = [&]() {
        const QPoint point = pointOf(photo);
        if (point.y() < 0) {
            return false;
        }
        QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
        QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
        QPointer<AirMessagePopup> menu = form->findChild<AirMessagePopup*>();
        if (!menu) {
            return false;
        }
        for (AirMessageMenuRow* const row : menu->actionRows()) {
            if (row->text() == AirStrings::text(AirStrings::Text::MessageSelect)) {
                row->click();
                return true;
            }
        }
        return false;
    };

    QVERIFY(selectThePhoto());
    QTRY_VERIFY(selectionBar->isVisible());
    QTest::qWait(200);
    QPoint words = pointOf(caption);
    QVERIFY2(words.y() >= 0, "the words under the photo are not on the screen");
    // The words are tinted with the photo chosen, as one bubble.
    QRect wordsRow;
    for (const auto& entry : transcript->shownEntries()) {
        if (entry.first == caption) {
            wordsRow = entry.second;
        }
    }
    const QRectF wordsInScene =
        transcript->mapToScene(wordsRow).boundingRect().adjusted(-1.0, -1.0, 1.0, 1.0);
    const auto wordsHeld = [transcript, wordsInScene]() {
        for (QGraphicsItem* const item : transcript->QGraphicsView::scene()->items()) {
            const auto* const bubble = qgraphicsitem_cast<const AirBubbleItem*>(item);
            if (bubble && bubble->isVisible() && bubble->isHeld()
                && wordsInScene.contains(bubble->box())) {
                return true;
            }
        }
        return false;
    };
    QTRY_VERIFY2(wordsHeld(), "the words under the chosen photo were not tinted with it");
    QTest::mouseClick(transcript->viewport(), Qt::LeftButton, Qt::NoModifier, words);
    QTRY_VERIFY2(!selectionBar->isVisible(),
                 "a click on the words chose them as a message of their own");

    QVERIFY(selectThePhoto());
    QTRY_VERIFY(selectionBar->isVisible());
    QTest::qWait(200);
    words = pointOf(caption);
    QVERIFY(words.y() >= 0);
    const QPoint inForm = transcript->viewport()->mapTo(form.get(), words);
    const QPoint beside = gutter->mapFrom(form.get(), inForm);
    QTest::mouseClick(gutter, Qt::LeftButton, Qt::NoModifier,
                      QPoint(gutter->width() / 2, beside.y()));
    QTRY_VERIFY2(!selectionBar->isVisible(), "the words had a mark of their own");
    dispatcher->setSavedFolder(QString());
}

/**
 * KHANDAQ (28.11.2026, review): a picture pasted over the field waits behind an edit, out of sight:
 * Enter, Save and Esc are the edit's, and none of them sends the picture or puts it away; a
 * picture pasted while the edit is open waits the same way. Once the edit ends the picture is
 * back, and Enter sends it.
 */
void TestNotesForm::aPastedPictureWaitsBehindTheEdit()
{
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("Meet at five"));
    const ChatLogIdx entry{editLog->getNextIdx().get() - 1};
    QPixmap screenshot(8, 8);
    screenshot.fill(Qt::red);
    emit editField->pasteImage(screenshot);
    QVERIFY(picture->isVisible());

    // Enter saves the edit alone.
    editForm->startEdit(entry);
    QVERIFY(editBar->isEdit());
    QVERIFY(!picture->isVisible());
    editField->setPlainText(QStringLiteral("Meet at six"));
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editForm->edits, QStringList{QStringLiteral("Meet at six")});
    QVERIFY(editForm->files.isEmpty());
    QVERIFY(!editBar->isEdit());
    QVERIFY(picture->isVisible());

    // So does Save.
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("Meet at seven"));
    editSend->click();
    QCOMPARE(editForm->edits.size(), 2);
    QCOMPARE(editForm->edits.last(), QStringLiteral("Meet at seven"));
    QVERIFY(editForm->files.isEmpty());
    QVERIFY(!editBar->isEdit());
    QVERIFY(picture->isVisible());

    // Esc ends the edit and keeps the picture; words of none but spaces keep the editor, and the
    // picture behind it.
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("  "));
    QTest::keyClick(editField, Qt::Key_Return);
    QVERIFY(editBar->isEdit());
    QVERIFY(!picture->isVisible());
    QTest::keyClick(editField, Qt::Key_Escape);
    QVERIFY(!editBar->isEdit());
    QVERIFY(picture->isVisible());
    QCOMPARE(editForm->edits.size(), 2);
    QVERIFY(editForm->files.isEmpty());

    // One pasted while the edit is open waits behind it too.
    editForm->startEdit(entry);
    emit editField->pasteImage(screenshot);
    QVERIFY(!picture->isVisible());
    QTest::keyClick(editField, Qt::Key_Escape);
    QVERIFY(picture->isVisible());
    QVERIFY(editForm->files.isEmpty());

    // Without an edit, Enter sends it; Esc then has nothing to put away.
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editForm->files.size(), 1);
    QVERIFY(QFileInfo(editForm->files.first()).isFile());
    QVERIFY(!picture->isVisible());
    QTest::keyClick(editField, Qt::Key_Escape);
    QCOMPARE(editForm->files.size(), 1);
    editForm->edits.clear();
    editForm->files.clear();
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): an entry that goes at its end takes the bar of a reply being
 * written to it, and the words stay; an edit of it ends unsaved, and the field keeps the words being written after its
 * draft. The end of another entry changes neither.
 */
void TestNotesForm::anEntryThatEndsTakesItsReplyAndItsEditTheWordsStay()
{
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("Bring the books"));
    const ChatLogIdx first{editLog->getNextIdx().get() - 1};
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("See you at six"));
    const ChatLogIdx second{editLog->getNextIdx().get() - 1};

    QVERIFY(editForm->replyTo(first));
    editField->setPlainText(QStringLiteral("on my way"));
    editForm->autoDeleteGone(second);
    QVERIFY2(editBar->hasQuote() && editBar->isReply(), "the end of another entry took the bar");
    editForm->autoDeleteGone(first);
    QVERIFY(!editBar->hasQuote());
    QCOMPARE(editField->toPlainText(), QStringLiteral("on my way"));

    editForm->startEdit(second);
    editField->setPlainText(QStringLiteral("See you at seven"));
    editForm->autoDeleteGone(first);
    QVERIFY2(editBar->isEdit(), "the end of another entry ended the edit");
    editForm->autoDeleteGone(second);
    QVERIFY(!editBar->isEdit());
    QVERIFY(editForm->edits.isEmpty());
    QCOMPARE(editField->toPlainText(), QStringLiteral("on my way\nSee you at seven"));
    editField->clear();
}

/**
 * KHANDAQ (20.12.2026, the Linux check of 0.2.115): two entries written within one millisecond are
 * replied to apart: each is dated a millisecond of its own (Air::EntryStamps), so each has an id of
 * its own (ChatWidget::replyLocalId), and the end of the one leaves the reply to the other. They
 * had one id: anEntryThatEndsTakesItsReplyAndItsEditTheWordsStay failed whenever its two entries
 * were written in one millisecond.
 */
void TestNotesForm::twoEntriesOfOneMillisecondAreRepliedToApart()
{
    const qint64 frozen = QDateTime::currentMSecsSinceEpoch();
    editDispatcher->setClock([frozen] { return frozen; });
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("Bring the books"));
    const ChatLogIdx first{editLog->getNextIdx().get() - 1};
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("See you at six"));
    const ChatLogIdx second{editLog->getNextIdx().get() - 1};
    editDispatcher->setClock(nullptr);

    const ChatLogItem& firstEntry = editLog->at(first);
    const ChatLogItem& secondEntry = editLog->at(second);
    QCOMPARE(secondEntry.getTimestamp().toMSecsSinceEpoch(),
             firstEntry.getTimestamp().toMSecsSinceEpoch() + 1);
    QVERIFY(ChatWidget::replyLocalId(firstEntry) != ChatWidget::replyLocalId(secondEntry));

    for (const bool toFirst : {true, false}) {
        const ChatLogIdx answered = toFirst ? first : second;
        const ChatLogIdx other = toFirst ? second : first;
        QVERIFY(editForm->replyTo(answered));
        editForm->autoDeleteGone(other);
        QVERIFY2(editBar->hasQuote() && editBar->isReply(),
                 toFirst ? "the end of the second took the reply to the first"
                         : "the end of the first took the reply to the second");
        editForm->autoDeleteGone(answered);
        QVERIFY(!editBar->hasQuote());
    }
}

/**
 * KHANDAQ (28.11.2026, review): an entry that stopped being ours to edit while the field held it
 * (its 48 hours passed, or it was deleted) is asked again on Enter: nothing goes, the edit ends
 * with the draft back, and a toast says why.
 */
void TestNotesForm::anEntryNoLongerOursToEditEndsTheEditUnsent()
{
    std::ignore = editDispatcher->sendMessage(false, QStringLiteral("Call at nine"));
    const ChatLogIdx entry{editLog->getNextIdx().get() - 1};
    editField->setPlainText(QStringLiteral("a draft"));
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("Call at ten"));
    editForm->editable = false;
    QTest::keyClick(editField, Qt::Key_Return);
    QVERIFY(editForm->edits.isEmpty());
    QVERIFY(!editBar->isEdit());
    // KHANDAQ (parity MSG-03, X-9 3.2): the field keeps the words, to send as a new message.
    QCOMPARE(editField->toPlainText(), QStringLiteral("a draft\nCall at ten"));
    editField->setPlainText(QStringLiteral("a draft"));
    const QList<AirToast*> toasts = editForm->findChildren<AirToast*>();
    QVERIFY(!toasts.isEmpty());
    QCOMPARE(toasts.last()->text(), AirStrings::text(AirStrings::Text::EditFailed));

    // Still ours: the same words go.
    editForm->editable = true;
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("Call at ten"));
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editForm->edits, QStringList{QStringLiteral("Call at ten")});
    QCOMPARE(editField->toPlainText(), QStringLiteral("a draft"));
    editForm->edits.clear();

    // KHANDAQ (parity MSG-03, X-9 3.1): one that never left changes in place, no packet.
    editForm->waits = true;
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("Call at eleven"));
    QTest::keyClick(editField, Qt::Key_Return);
    QVERIFY(editForm->edits.isEmpty());
    QCOMPARE(editForm->changedInPlace, QStringList{QStringLiteral("Call at eleven")});
    QVERIFY(!editBar->isEdit());
    QCOMPARE(editField->toPlainText(), QStringLiteral("a draft"));
    // Nothing may go now (nobody else online in a group): the change in place is saved still, an
    // edit that is a packet waits in the field.
    editForm->sendsNow = false;
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("Call at half past eleven"));
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editForm->changedInPlace.last(), QStringLiteral("Call at half past eleven"));
    QVERIFY(!editBar->isEdit());
    editForm->waits = false;
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("Call at twelve"));
    QTest::keyClick(editField, Qt::Key_Return);
    QVERIFY(editForm->edits.isEmpty());
    QVERIFY(editBar->isEdit());
    QTest::keyClick(editField, Qt::Key_Escape);
    QVERIFY(!editBar->isEdit());
    QCOMPARE(editField->toPlainText(), QStringLiteral("a draft"));
    editForm->sendsNow = true;
    editForm->waits = true;
    editForm->changedInPlace.clear();
    // It left meanwhile: nothing goes, and the field keeps the words.
    editForm->inPlaceTakes = false;
    editForm->startEdit(entry);
    editField->setPlainText(QStringLiteral("Call at noon"));
    QTest::keyClick(editField, Qt::Key_Return);
    QVERIFY(editForm->edits.isEmpty());
    QVERIFY(editForm->changedInPlace.isEmpty());
    QCOMPARE(editField->toPlainText(), QStringLiteral("a draft\nCall at noon"));
    editForm->waits = false;
    editForm->inPlaceTakes = true;
    editForm->changedInPlace.clear();
    editField->clear();
}

/**
 * KHANDAQ (inbox #61): the time a conversation last moved, which a start of the app raises the
 * row of a person to (Widget::addFriend), is that of its newest entry left. One its author
 * deleted, or a message taken back, keeps its index but is gone for it, as for the list; a change
 * of a name never moved it.
 */
void TestNotesForm::theLatestTimeIsThatOfAnEntryLeft()
{
    SessionChatLog latestLog(*core, friendList, groupList);
    NotesChat latestChat;
    NotesDispatcher latestDispatcher(nullptr);
    EditingForm latestForm(*core, &latestChat, latestLog, latestDispatcher, *documents, *smileys,
                           *settings, style, messages, friendList, groupList);
    QVERIFY(!latestForm.getLatestTime().isValid());

    const ToxPk person{QByteArray(ToxPk::size, 'p')};
    const QDateTime first = QDateTime::fromMSecsSinceEpoch(1795867200000);
    Message message;
    message.content = QStringLiteral("Salam");
    message.timestamp = first;
    latestLog.onMessageReceived(person, message);
    message.content = QStringLiteral("Wrong chat");
    message.timestamp = first.addSecs(60);
    latestLog.onMessageReceived(person, message);
    const ChatLogIdx deleted{latestLog.getNextIdx().get() - 1};
    SystemMessage renamed;
    renamed.messageType = SystemMessageType::peerNameChanged;
    renamed.timestamp = first.addSecs(120);
    renamed.args = {QStringLiteral("Omar"), QStringLiteral("Umar"), QString(), QString()};
    latestLog.addSystemMessage(renamed);
    QCOMPARE(latestForm.getLatestTime(), first.addSecs(60));

    latestLog.hideItem(deleted);
    QCOMPARE(latestForm.getLatestTime(), first);
    latestLog.hideItem(latestLog.getFirstIdx());
    QVERIFY(!latestForm.getLatestTime().isValid());
}

/**
 * KHANDAQ (inbox #44): Enter sends as Send does: the picture that waits over the field goes first,
 * then the words, its caption, as the phones send them (Enter sent the words first). Words that
 * follow a file whose offer goes later wait for it (IMessageDispatcher::sendCaption); the words
 * of the next Send do not.
 */
void TestNotesForm::thePictureGoesBeforeItsWords()
{
    QPixmap screenshot(8, 8);
    screenshot.fill(Qt::red);
    editForm->files.clear();
    editForm->logAtFiles.clear();
    for (const bool byEnter : {true, false}) {
        emit editField->pasteImage(screenshot);
        QVERIFY(picture->isVisible());
        editField->setPlainText(QStringLiteral("Our trip"));
        const ChatLogIdx before = editLog->getNextIdx();
        if (byEnter) {
            QTest::keyClick(editField, Qt::Key_Return);
        } else {
            editSend->click();
        }
        QCOMPARE(editForm->files.size(), 1);
        // The picture was handed while the words were not in the log yet.
        QCOMPARE(editForm->logAtFiles.size(), size_t{1});
        QCOMPARE(editForm->logAtFiles.front().get(), before.get());
        QCOMPARE(editLog->getNextIdx().get(), before.get() + 1);
        QCOMPARE(editLog->at(before).getContentAsMessage().message.content,
                 QStringLiteral("Our trip"));
        QVERIFY(!picture->isVisible());
        QVERIFY(editField->toPlainText().isEmpty());
        QVERIFY(editDispatcher->captionFiles.isEmpty());
        editForm->files.clear();
        editForm->logAtFiles.clear();
    }

    editForm->queuedFile = QByteArrayLiteral("file-1");
    emit editField->pasteImage(screenshot);
    editField->setPlainText(QStringLiteral("Our trip"));
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editDispatcher->captionFiles, QList<QByteArray>{QByteArrayLiteral("file-1")});
    editField->setPlainText(QStringLiteral("And the sea"));
    QTest::keyClick(editField, Qt::Key_Return);
    QCOMPARE(editDispatcher->captionFiles.size(), 1);
    editForm->queuedFile.clear();
    editForm->files.clear();
    editForm->logAtFiles.clear();
    editDispatcher->captionFiles.clear();
}

/**
 * KHANDAQ (MED-07): a picture over the field of Saved Messages (pasted, a screenshot or of the camera) is kept before
 * the words of the same Send, which come after its copy and are its caption.
 */
void TestNotesForm::aPictureOverTheFieldIsSavedBeforeItsCaption()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    QPixmap shot(64, 48);
    shot.fill(Qt::darkCyan);
    const ChatLogIdx start = log->getNextIdx();
    emit field->pasteImage(shot);
    field->setPlainText(QStringLiteral("Our garden"));
    QTest::keyClick(field, Qt::Key_Return);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 2));
    QCOMPARE(log->at(start).getContentType(), ChatLogItem::ContentType::fileTransfer);
    QCOMPARE(text(ChatLogIdx(start.get() + 1)), QStringLiteral("Our garden"));
    QVERIFY(field->toPlainText().isEmpty());
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    ChatLogIdx found{0};
    QTRY_VERIFY(transcript->captionOf(start, &found));
    QCOMPARE(found, ChatLogIdx(start.get() + 1));
}

/**
 * KHANDAQ (task 14, desktop part 2, G6 of DESIGN-forward-multi.md): a forward with files and an
 * album is taken by Saved Messages, which keeps copies of them in its folder, one after another,
 * each a note once whole, an album as one under new ids with its caption after it; the files chosen
 * stay as they were. A file over the cap is refused at once, and nothing of it is kept.
 */
/**
 * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): a file forwarded here is kept under the
 * name it came with, never the one the chat it came from keeps it under on this computer: a group's
 * voice note whose name was taken is kept there as "voice_1A2B3C4D.file (1).m4a" and stays a voice
 * note here. A name that could step out of a folder gives the name on the disk.
 */
void TestNotesForm::aForwardedFileIsKeptUnderTheNameItCameWith()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    const QString kept = dir.filePath(QStringLiteral("voice_1A2B3C4D.file (1).m4a"));
    {
        QFile out(kept);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QCOMPARE(out.write(QByteArray(4000, 'v')), qint64{4000});
    }
    const ChatLogIdx start = log->getNextIdx();
    Air::ForwardPiece voice;
    voice.kind = Air::ForwardPiece::Kind::File;
    voice.paths = QStringList{kept};
    voice.names = QStringList{QStringLiteral("voice_1A2B3C4D.file.m4a")};
    QVERIFY(form->takeForward({voice}).went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 1));
    const ToxFile& file = log->at(start).getContentAsFile().file;
    QCOMPARE(file.fileName, QStringLiteral("voice_1A2B3C4D.file.m4a"));
    QVERIFY(Air::isVoiceNote(file.fileName));

    Air::ForwardPiece unsafe = voice;
    unsafe.names = QStringList{QStringLiteral("../voice_1A2B3C4D.file.m4a")};
    const QString other = dir.filePath(QStringLiteral("voice_00A1B2C3.file (1).m4a"));
    QVERIFY(QFile::copy(kept, other));
    unsafe.paths = QStringList{other};
    QVERIFY(form->takeForward({unsafe}).went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 2));
    QCOMPARE(log->at(ChatLogIdx(start.get() + 1)).getContentAsFile().file.fileName,
             QStringLiteral("voice_00A1B2C3.file (1).m4a"));
}

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file is kept in
 * Saved Messages with its line as the note after it, under the forward tag of a new forward id; an
 * album under tags of a new album that say it was forwarded, its line its caption.
 */
void TestNotesForm::aForwardedFileIsKeptWithItsLineAndItsTag()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    dispatcher->setSavedFolder(dir.filePath(QStringLiteral("me.saved")));
    const auto write = [&dir](const QString& name) {
        const QString path = dir.filePath(name);
        QFile out(path);
        const bool written = out.open(QIODevice::WriteOnly)
                             && out.write(QByteArray(3000, 'x')) == 3000;
        return written ? path : QString();
    };
    const QString voice = write(QStringLiteral("voice_1A2B3C4D.file.m4a"));
    const QString first = write(QStringLiteral("gate.jpg"));
    const QString second = write(QStringLiteral("pond.jpg"));
    QVERIFY(!voice.isEmpty() && !first.isEmpty() && !second.isEmpty());
    const QString amina = Air::forwardMark() + QStringLiteral("Forwarded from ")
                          + Names::isolate(QStringLiteral("Amina")) + Air::forwardDot()
                          + Names::isolate(QStringLiteral("Lessons"));

    const ChatLogIdx start = log->getNextIdx();
    Air::ForwardPiece file;
    file.kind = Air::ForwardPiece::Kind::File;
    file.paths = QStringList{voice};
    file.line = amina;
    Air::ForwardPiece album;
    album.kind = Air::ForwardPiece::Kind::Album;
    album.paths = QStringList{first, second};
    album.text = QStringLiteral("The garden");
    album.line = amina + QStringLiteral("\nThe garden");
    QVERIFY(form->takeForward({file, album}).went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 5));
    const auto at = [this, start](size_t n) -> const ChatLogItem& {
        return log->at(ChatLogIdx(start.get() + n));
    };
    const Air::FileLine::Tag tag =
        Air::FileLine::readTag(at(0).getContentAsFile().file.resumeFileId);
    QCOMPARE(tag.kind, Air::FileLine::Tag::Kind::Forward);
    QCOMPARE(tag.index, Air::FileLine::fileIndex);
    QCOMPARE(at(1).getContentAsMessage().message.content, amina);
    for (size_t n = 2; n < 4; ++n) {
        const QByteArray id = at(n).getContentAsFile().file.resumeFileId;
        QVERIFY(Air::FileLine::readTag(id).forwarded);
        QVERIFY(Air::Album::readTag(id, Air::Album::Where::File));
    }
    QCOMPARE(at(4).getContentAsMessage().message.content, album.line);
}

void TestNotesForm::filesForwardedIntoSavedMessagesAreKeptAsCopies()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString saved = dir.filePath(QStringLiteral("me.saved"));
    dispatcher->setSavedFolder(saved);
    const auto write = [&dir](const QString& name, const QByteArray& bytes) {
        const QString path = dir.filePath(name);
        QFile out(path);
        if (!out.open(QIODevice::WriteOnly) || out.write(bytes) != bytes.size()) {
            return QString();
        }
        return path;
    };
    const QByteArray planBytes(5000, 'p');
    const QString plan = write(QStringLiteral("plan.pdf"), planBytes);
    const QString first = write(QStringLiteral("gate.jpg"), QByteArray(3000, 'a'));
    const QString second = write(QStringLiteral("pond.jpg"), QByteArray(3000, 'b'));
    QVERIFY(!plan.isEmpty() && !first.isEmpty() && !second.isEmpty());

    const ChatLogIdx start = log->getNextIdx();
    Air::ForwardPiece file;
    file.kind = Air::ForwardPiece::Kind::File;
    file.paths = QStringList{plan};
    Air::ForwardPiece album;
    album.kind = Air::ForwardPiece::Kind::Album;
    album.paths = QStringList{first, second};
    album.text = QStringLiteral("The garden");
    const GenericChatForm::ForwardTaken taken = form->takeForward({file, album});
    QVERIFY(taken.went);
    QVERIFY2(taken.refusal.isEmpty(), qPrintable(taken.refusal));

    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 4));
    const auto fileAt = [this, start](size_t n) -> const ToxFile& {
        return log->at(ChatLogIdx(start.get() + n)).getContentAsFile().file;
    };
    for (size_t n = 0; n < 3; ++n) {
        QCOMPARE(log->at(ChatLogIdx(start.get() + n)).getContentType(),
                 ChatLogItem::ContentType::fileTransfer);
        QCOMPARE(fileAt(n).status, ToxFile::FINISHED);
        QVERIFY(fileAt(n).filePath.startsWith(saved + QLatin1Char('/')));
        QCOMPARE(fileAt(n).resumeFileId.size(), 32);
        QVERIFY(dispatcher->isFileNote(ChatLogIdx(start.get() + n)));
    }
    QFile copy(fileAt(0).filePath);
    QVERIFY(copy.open(QIODevice::ReadOnly));
    QCOMPARE(copy.readAll(), planBytes);
    QCOMPARE(fileAt(0).fileName, QStringLiteral("plan.pdf"));
    QVERIFY(!Air::Album::readTag(fileAt(0).resumeFileId, Air::Album::Where::File));
    // The album is one, under ids of its own, in its order, and its caption comes after it.
    QVERIFY(Air::Album::readTag(fileAt(1).resumeFileId, Air::Album::Where::File));
    QVERIFY(Air::Album::readTag(fileAt(2).resumeFileId, Air::Album::Where::File));
    QFile item(fileAt(2).filePath);
    QVERIFY(item.open(QIODevice::ReadOnly));
    QCOMPARE(item.readAll(), QByteArray(3000, 'b'));
    QCOMPARE(log->at(ChatLogIdx(start.get() + 3)).getContentAsMessage().message.content,
             QStringLiteral("The garden"));
    // What was chosen stays where it was.
    QVERIFY(QFileInfo::exists(plan) && QFileInfo::exists(first) && QFileInfo::exists(second));

    // Over the cap: refused at once, by its name, and nothing is kept.
    const QString big = dir.filePath(QStringLiteral("backup.zip"));
    {
        QFile out(big);
        QVERIFY(out.open(QIODevice::WriteOnly));
        // One byte over the cap, sparse: it takes no room on the disk.
        QVERIFY(out.resize(static_cast<qint64>(KHANDAQ_MAX_FILE_TRANSFER_BYTES) + 1));
    }
    Air::ForwardPiece tooLarge;
    tooLarge.kind = Air::ForwardPiece::Kind::File;
    tooLarge.paths = QStringList{big};
    const GenericChatForm::ForwardTaken refused = form->takeForward({tooLarge});
    QVERIFY(!refused.went);
    QVERIFY2(refused.refusal.contains(QStringLiteral("backup.zip")), qPrintable(refused.refusal));
    QCoreApplication::processEvents();
    QCOMPARE(log->getNextIdx(), ChatLogIdx(start.get() + 4));
    dispatcher->setSavedFolder(QString());
}

/**
 * KHANDAQ (13.12.2026): a voice note saved here and heard to its end, then deleted, goes with the
 * copy of its file. The player keeps a note heard ready to be heard again, its file open: the note
 * lets go of it before the copy is removed, as Windows removes no file that is open, and the copy
 * of a note just heard stayed on the disk there ("could not delete the copy of a saved file").
 */
void TestNotesForm::aSavedNoteJustHeardIsDeletedWithItsFile()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note: the system's player plays them");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString saved = dir.filePath(QStringLiteral("me.saved"));
    dispatcher->setSavedFolder(saved);
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> tone(48000 * 2);
    for (size_t index = 0; index < tone.size(); ++index) {
        const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
        tone[index] = static_cast<int16_t>(6000.0 * std::sin(phase));
    }
    const QString voice = dir.filePath(QStringLiteral("voice_0d15ea5e.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(tone, 48000, voice));

    const ChatLogIdx idx = log->getNextIdx();
    Air::ForwardPiece piece;
    piece.kind = Air::ForwardPiece::Kind::File;
    piece.paths = QStringList{voice};
    const GenericChatForm::ForwardTaken taken = form->takeForward({piece});
    QVERIFY(taken.went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(idx.get() + 1));
    QVERIFY(dispatcher->isFileNote(idx));
    const QString copy = log->at(idx).getContentAsFile().file.filePath;
    QVERIFY(copy.startsWith(saved + QLatin1Char('/')));

    QuietAudio audio;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);
    QSignalSpy ended(&player, &AirVoicePlayer::playedToEnd);
    player.toggle(copy);
    QTRY_COMPARE_WITH_TIMEOUT(ended.size(), 1, 10000);
    // Heard to its end, it stays ready to be heard again: its file open.
    QVERIFY(openHere(copy));

    QVERIFY(dispatcher->removeNote(idx));
    QVERIFY(!openHere(copy));
    QTRY_VERIFY(!QFileInfo::exists(copy));
    player.setAudio(nullptr);
    dispatcher->setSavedFolder(QString());
}

/**
 * KHANDAQ (13.12.2026): a long saved note deleted while it is read goes at once: the deletion
 * waited for the whole note to be decoded (about a second for 15 minutes) before it let go of the
 * file. The read is cancelled now, and the deletion takes 100 ms at most.
 */
void TestNotesForm::aLongSavedNoteIsDeletedAtOnceWhileItIsRead()
{
    if (!AirVoiceEncoder::canEncode() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This FFmpeg cannot write or read a note: the system's player plays them");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString saved = dir.filePath(QStringLiteral("me.saved"));
    dispatcher->setSavedFolder(saved);
    constexpr double pi = 3.14159265358979323846;
    std::vector<int16_t> tone(static_cast<size_t>(48000) * 14 * 60);
    for (size_t index = 0; index < tone.size(); ++index) {
        const double phase = 2.0 * pi * 440.0 * static_cast<double>(index) / 48000.0;
        tone[index] = static_cast<int16_t>(6000.0 * std::sin(phase));
    }
    const QString voice = dir.filePath(QStringLiteral("voice_10ab5e7e.file.m4a"));
    QVERIFY(AirVoiceEncoder::encode(tone, 48000, voice));
    // 100 ms at most, or a thirtieth of the whole read where it takes longer than 3 s (a machine
    // emulated and loaded): never the whole of it.
    QElapsedTimer whole;
    whole.start();
    AirVoiceDecoder::Pcm pcm;
    QVERIFY(AirVoiceDecoder::decode(voice, &pcm));
    const qint64 wholeMs = whole.elapsed();
    const qint64 boundMs = qMax<qint64>(100, wholeMs / 30);

    const ChatLogIdx idx = log->getNextIdx();
    Air::ForwardPiece piece;
    piece.kind = Air::ForwardPiece::Kind::File;
    piece.paths = QStringList{voice};
    QVERIFY(form->takeForward({piece}).went);
    QTRY_COMPARE(log->getNextIdx(), ChatLogIdx(idx.get() + 1));
    const QString copy = log->at(idx).getContentAsFile().file.filePath;
    QVERIFY(copy.startsWith(saved + QLatin1Char('/')));

    QuietAudio audio;
    AirVoicePlayer& player = AirVoicePlayer::instance();
    player.setAudio(&audio);
    player.toggle(copy);
    // Its read is under way: it holds the file (right after the play it may not yet).
    QTRY_VERIFY_WITH_TIMEOUT(openHere(copy), 20000);
    QElapsedTimer deleting;
    deleting.start();
    QVERIFY(dispatcher->removeNote(idx));
    const qint64 tookMs = deleting.elapsed();
    while (openHere(copy) && deleting.elapsed() < 2 * wholeMs) {
        QTest::qWait(5);
    }
    const qint64 letGoMs = deleting.elapsed();
    QVERIFY2(tookMs <= boundMs && letGoMs <= boundMs,
             qPrintable(QStringLiteral("deleted in %1 ms, let go at %2 ms, of %3")
                            .arg(tookMs)
                            .arg(letGoMs)
                            .arg(wholeMs)));
    QTRY_VERIFY(!QFileInfo::exists(copy));
    player.setAudio(nullptr);
    dispatcher->setSavedFolder(QString());
}

/**
 * KHANDAQ (sounds, 29.11.2026): a Send, by Enter or Send, says once that the person sent
 * (message_out of docs/SOUNDS.md, rule 2): the picture over the field with its words, or with its
 * caption that waits for the picture's offer, the words alone, the picture alone. Each Send says it
 * again, as files sent apart from one do; a Send of nothing says nothing.
 */
void TestNotesForm::aSendSaysOnceThatItWent()
{
    QPixmap screenshot(8, 8);
    screenshot.fill(Qt::blue);
    editForm->files.clear();
    editForm->logAtFiles.clear();
    editDispatcher->captionFiles.clear();
    QSignalSpy sent(editForm.get(), &GenericChatForm::sentByPerson);
    QVERIFY(sent.isValid());
    const auto pressSend = [this](bool byEnter) {
        if (byEnter) {
            QTest::keyClick(editField, Qt::Key_Return);
        } else {
            editSend->click();
        }
    };
    for (const bool byEnter : {true, false}) {
        emit editField->pasteImage(screenshot);
        editField->setPlainText(QStringLiteral("Our trip"));
        pressSend(byEnter);
        QCOMPARE(editForm->files.size(), 1);
        QCOMPARE(sent.count(), 1);

        editForm->queuedFile = QByteArrayLiteral("file-2");
        emit editField->pasteImage(screenshot);
        editField->setPlainText(QStringLiteral("And the sea"));
        pressSend(byEnter);
        editForm->queuedFile.clear();
        QCOMPARE(editForm->files.size(), 2);
        QCOMPARE(editDispatcher->captionFiles, QList<QByteArray>{QByteArrayLiteral("file-2")});
        QCOMPARE(sent.count(), 2);

        editField->setPlainText(QStringLiteral("Home again"));
        pressSend(byEnter);
        QCOMPARE(sent.count(), 3);
        emit editField->pasteImage(screenshot);
        pressSend(byEnter);
        QCOMPARE(editForm->files.size(), 3);
        QCOMPARE(sent.count(), 4);

        editForm->files.clear();
        editForm->logAtFiles.clear();
        editDispatcher->captionFiles.clear();
        sent.clear();
    }

    editForm->sendApart(QStringList{QStringLiteral("note.m4a")});
    QCOMPARE(sent.count(), 1);
    pressSend(true);
    QCOMPARE(sent.count(), 1);
    QCOMPARE(editForm->files.size(), 1);
    editForm->files.clear();
    editForm->logAtFiles.clear();
}

/**
 * KHANDAQ (K-01, 29.11.2026, inbox #72): a reply to an entry a member relayed whose author nothing
 * proved names nobody, over the field and in the head it sends, as on the phones; KHANDAQ
 * (02.12.2026, inbox #115) neither by a name nor by a key. Once the author's own copy proves it, a
 * reply names them.
 */
void TestNotesForm::aReplyToAnEntryWhoseAuthorNothingProvedNamesNobody()
{
    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    FriendList friends;
    GroupList groups;
    Group group(0, GroupId(QByteArray(GroupId::size, 'g')), QStringLiteral("Family"), false,
                QStringLiteral("me"), groupQuery, idHandler, friends);
    NotesDispatcher groupDispatcher(nullptr);
    SessionChatLog groupLog(*core, friends, groups);
    const ToxPk bilal(QByteArray(ToxPk::size, '\x22'));
    Message relayed;
    relayed.content = QStringLiteral("I bring the water");
    relayed.isAction = false;
    relayed.timestamp = QDateTime::currentDateTime().addSecs(-60);
    relayed.wireId = Air::groupWireId(0x0A0B0C0D);
    groupLog.onRelayedMessageReceived(bilal, QStringLiteral("Bilal Rahman"), relayed, true);
    const ChatLogIdx entry{groupLog.getNextIdx().get() - 1};
    EditingForm groupForm(*core, &group, groupLog, groupDispatcher, *documents, *smileys,
                          *settings, style, messages, friends, groups);
    groupForm.resize(640, 480);
    groupForm.setVisible(true);
    auto* const groupBar = groupForm.findChild<ChatQuotePreview*>();
    QVERIFY(groupBar);

    QVERIFY(groupForm.replyTo(entry));
    QVERIFY(groupBar->isReply());
    QCOMPARE(groupBar->replyAuthorName(), QString());
    QCOMPARE(groupBar->accessibleName(), QStringLiteral("Reply to a message"));
    QCOMPARE(groupBar->reply().authorName, QString());
    QCOMPARE(groupBar->reply().authorKey, QString());
    groupBar->clearQuote();

    QCOMPARE(groupLog.confirmAuthor(bilal, relayed.wireId, relayed.content), 1);
    QVERIFY(groupForm.replyTo(entry));
    QCOMPARE(groupBar->replyAuthorName(), QStringLiteral("Bilal Rahman"));
    QCOMPARE(groupBar->reply().authorName, QStringLiteral("Bilal Rahman"));
    QCOMPARE(groupBar->reply().authorKey, bilal.toString());
}

/**
 * KHANDAQ (inbox #110, 04.12.2026): several pins on the bar of a chat (design/DESIGN.md, "Pinned
 * messages"). It shows the latest and counts them; a click shows the message of its pin and moves
 * on to the pin before it, after the earliest to the latest; the cross unpins the pin it shows and
 * the bar shows the pin before it; a pin whose message is gone goes, and the count follows.
 */
/**
 * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.4, case m18): the menu of a note offers Reply,
 * Edit, Pin, Copy Text, Forward, Delete and Select, the reactions over them; our reaction stays on
 * this device, in its store under the note, and comes back to the note from there.
 */
void TestNotesForm::theMenuOfANoteRepliesAndReactsOnThisDevice()
{
    Translator::translate(QStringLiteral("en"));
    QTest::qWait(20);
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Pack the dates"));
    const ChatLogIdx note{log->getNextIdx().get() - 1};
    const QString saved = QStringLiteral("saved");
    AirLocal local(*settings);
    form->setPinStore(&local, saved);
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    QTest::qWait(200);
    const auto openMenu = [&]() -> QPointer<AirMessagePopup> {
        QPoint point(-1, -1);
        const QWidget* const viewport = transcript->viewport();
        for (int y = viewport->height() - 1; y >= 0 && point.y() < 0; y -= 4) {
            for (int x = 0; x < viewport->width(); x += 16) {
                ChatLogIdx entry{0};
                if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), entry)
                    && entry == note) {
                    point = QPoint(x, y);
                    break;
                }
            }
        }
        if (point.y() < 0) {
            return nullptr;
        }
        QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
        QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
        return form->findChild<AirMessagePopup*>();
    };
    QPointer<AirMessagePopup> menu = openMenu();
    QVERIFY2(menu, "the note has no menu");
    using AirText = AirStrings::Text;
    QStringList rows;
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        rows.append(row->text());
    }
    const QStringList expected{AirStrings::text(AirText::MessageReply),
                               AirStrings::text(AirText::MessageEdit),
                               AirStrings::text(AirText::MessagePin),
                               AirStrings::text(AirText::MessageCopyText),
                               AirStrings::text(AirText::MessageForward),
                               AirStrings::text(AirText::MessageDelete),
                               AirStrings::text(AirText::MessageSelect)};
    QCOMPARE(rows, expected);
    // The reactions stand over it: the first one is ours now.
    QAbstractButton* reaction = nullptr;
    for (QAbstractButton* const button : menu->findChildren<QAbstractButton*>()) {
        if (!qobject_cast<AirMessageMenuRow*>(button) && !reaction) {
            reaction = button;
        }
    }
    QVERIFY2(reaction, "no reactions over the menu of a note");
    const QString emoji = reaction->text();
    reaction->click();
    QTRY_VERIFY(!menu);
    const auto ownOn = [this](ChatLogIdx idx) {
        return log->at(idx).getContentAsMessage().marks.emojiOf(Air::ownReactionActor());
    };
    QCOMPARE(ownOn(note), emoji);
    const QString key =
        Air::textEntryKey(saved, core->getSelfPublicKey().toString(),
                          log->at(note).getTimestamp().toMSecsSinceEpoch());
    QCOMPARE(local.entryMarks(key).emojiOf(Air::ownReactionActor()), emoji);
    // As a form made again finds it: the store gives the note its reaction back.
    QVERIFY(log->toggleOwnReaction(note, emoji, nullptr));
    QVERIFY(ownOn(note).isEmpty());
    form->setPinStore(&local, saved);
    QCOMPARE(ownOn(note), emoji);

    // Reply quotes the note over the field.
    menu = openMenu();
    QVERIFY(menu);
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        if (row->text() == AirStrings::text(AirText::MessageReply)) {
            row->click();
            break;
        }
    }
    QTRY_VERIFY(!menu);
    QVERIFY(bar->isReply());
    QCOMPARE(bar->quoteText(), QStringLiteral("Pack the dates"));
    bar->clearQuote();
    form->setPinStore(nullptr, QString());
}

/**
 * KHANDAQ (14.12.2026, inbox #154, MESSAGE-TIME-AND-EDITS.md 3.1, 1): a forward kept in Saved
 * Messages is never edited: its menu has no Edit, though every note is ours to the rule. A note
 * that only has the mark of a forward further on is no forward and keeps its Edit.
 */
void TestNotesForm::aForwardKeptInSavedMessagesIsNeverEdited()
{
    Translator::translate(QStringLiteral("en"));
    QTest::qWait(20);
    const QString line = Air::forwardMark() + QStringLiteral("Forwarded from Amina\n");
    std::ignore = dispatcher->sendMessage(false, line + QStringLiteral("Buy dates"));
    const ChatLogIdx forward{log->getNextIdx().get() - 1};
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("See ") + line + QStringLiteral("the lesson"));
    const ChatLogIdx note{log->getNextIdx().get() - 1};
    QTest::qWait(200);
    const QString edit = AirStrings::text(AirStrings::Text::MessageEdit);

    const QStringList forwardRows = menuRowsOf(forward);
    QVERIFY2(!forwardRows.isEmpty(), "the forward has no menu");
    QVERIFY2(!forwardRows.contains(edit), qPrintable(forwardRows.join(QLatin1Char(','))));
    QVERIFY(forwardRows.contains(AirStrings::text(AirStrings::Text::MessageForward)));

    const QStringList noteRows = menuRowsOf(note);
    QVERIFY2(noteRows.contains(edit), qPrintable(noteRows.join(QLatin1Char(','))));
}

/**
 * KHANDAQ (parity MSG-07, DESIGN-emoji.md 5): the button at the end of the quick reactions opens
 * every emoji the picker of the field offers in the place of the reactions and the menu: nothing
 * removed, no living being while Hide emoji of living beings is on; one chosen there is the
 * reaction, as a quick one is.
 */
void TestNotesForm::everyReactionIsOneThePickerOffers()
{
    if (smileys->getEmoticons().isEmpty()) {
        QSKIP("Built without the pack of emoji (SMILEYS=DISABLED)");
    }
    Translator::translate(QStringLiteral("en"));
    QTest::qWait(20);
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Bring the lamp"));
    const ChatLogIdx note{log->getNextIdx().get() - 1};
    AirLocal local(*settings);
    form->setPinStore(&local, QStringLiteral("saved"));
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    QTest::qWait(200);
    // Opens the menu of the note and its list of every reaction; its emoji, as the list shows them.
    const auto openList = [&](QPointer<AirMessagePopup>* opened) -> QVector<QAbstractButton*> {
        const QWidget* const viewport = transcript->viewport();
        QPoint point(-1, -1);
        for (int y = viewport->height() - 1; y >= 0 && point.y() < 0; y -= 4) {
            for (int x = 0; x < viewport->width(); x += 16) {
                ChatLogIdx entry{0};
                if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), entry)
                    && entry == note) {
                    point = QPoint(x, y);
                    break;
                }
            }
        }
        QVector<QAbstractButton*> listed;
        if (point.y() < 0) {
            return listed;
        }
        QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point, viewport->mapToGlobal(point));
        QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
        *opened = form->findChild<AirMessagePopup*>();
        auto* const more = *opened ? (*opened)->findChild<QAbstractButton*>(
                                         QStringLiteral("reactionMore"))
                                   : nullptr;
        if (!more) {
            return listed;
        }
        more->click();
        QWidget* const list = (*opened)->findChild<QWidget*>(QStringLiteral("reactionList"));
        if (list) {
            for (QAbstractButton* const button : list->findChildren<QAbstractButton*>()) {
                listed.append(button);
            }
        }
        return listed;
    };

    settings->setHideLivingEmoji(false);
    QPointer<AirMessagePopup> menu;
    QVector<QAbstractButton*> listed = openList(&menu);
    QVERIFY2(menu, "the note has no menu");
    QVERIFY2(listed.size() > 100, "no list of every reaction");
    // In the place of the quick reactions and the actions: they hide.
    for (AirMessageMenuRow* const row : menu->actionRows()) {
        QVERIFY(!row->isVisible());
    }
    QStringList shown;
    for (QAbstractButton* const button : listed) {
        QVERIFY2(EmojiRules::offered(button->text(), false), qPrintable(button->text()));
        shown.append(button->text());
    }
    QVERIFY(shown.contains(QStringLiteral("\U0001F600")));
    QVERIFY(shown.contains(QStringLiteral("\U0001F3E0")));
    // One of the list is the reaction, and the menu closes.
    QAbstractButton* house = nullptr;
    for (QAbstractButton* const button : listed) {
        if (button->text() == QStringLiteral("\U0001F3E0")) {
            house = button;
        }
    }
    QVERIFY(house);
    house->click();
    QTRY_VERIFY(!menu);
    QCOMPARE(log->at(note).getContentAsMessage().marks.emojiOf(Air::ownReactionActor()),
             QStringLiteral("\U0001F3E0"));

    // With Hide emoji of living beings on, no face.
    settings->setHideLivingEmoji(true);
    listed = openList(&menu);
    QVERIFY(menu);
    QVERIFY(!listed.isEmpty());
    for (QAbstractButton* const button : listed) {
        QVERIFY2(EmojiRules::offered(button->text(), true), qPrintable(button->text()));
        QVERIFY(button->text() != QStringLiteral("\U0001F600"));
    }
    menu->close();
    QTRY_VERIFY(!menu);
    settings->setHideLivingEmoji(false);
    form->setPinStore(nullptr, QString());
}

/**
 * KHANDAQ (parity MSG-07): the seven reactions over the menu of a note and the list of every one
 * stand as the pictures of the pack, as the chips under messages do ("❤️" too, which the pack
 * knows without its selector); with the pack's pictures off in Settings, as the emoji font.
 */
void TestNotesForm::theReactionsTakeThePicturesOfThePack()
{
    if (smileys->getEmoticons().isEmpty()) {
        QSKIP("Built without the pack of emoji (SMILEYS=DISABLED)");
    }
    Translator::translate(QStringLiteral("en"));
    QTest::qWait(20);
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Bring the dates"));
    const ChatLogIdx note{log->getNextIdx().get() - 1};
    AirLocal local(*settings);
    form->setPinStore(&local, QStringLiteral("saved"));
    ChatWidget* const transcript = form->findChild<ChatWidget*>();
    QVERIFY(transcript);
    QTest::qWait(200);
    const auto openMenu = [&]() -> QPointer<AirMessagePopup> {
        const QWidget* const viewport = transcript->viewport();
        for (int y = viewport->height() - 1; y >= 0; y -= 4) {
            for (int x = 0; x < viewport->width(); x += 16) {
                ChatLogIdx entry{0};
                if (transcript->entryAtGlobalPos(viewport->mapToGlobal(QPoint(x, y)), entry)
                    && entry == note) {
                    const QPoint point(x, y);
                    QContextMenuEvent rightClick(QContextMenuEvent::Mouse, point,
                                                 viewport->mapToGlobal(point));
                    QCoreApplication::sendEvent(transcript->viewport(), &rightClick);
                    return form->findChild<AirMessagePopup*>();
                }
            }
        }
        return nullptr;
    };
    // The seven, as their buttons say them, and whether each stands as a picture.
    const auto seven = [](AirMessagePopup* menu) {
        QHash<QString, bool> pictured;
        const QStringList quick = Air::quickReactions(false);
        for (QAbstractButton* const button : menu->findChildren<QAbstractButton*>()) {
            if (quick.contains(button->text())) {
                pictured.insert(button->text(), !button->icon().isNull());
            }
        }
        return pictured;
    };

    settings->setHideLivingEmoji(false);
    settings->setUseEmoticons(true);
    QPointer<AirMessagePopup> menu = openMenu();
    QVERIFY2(menu, "the note has no menu");
    QHash<QString, bool> pictured = seven(menu);
    QCOMPARE(pictured.size(), Air::quickReactions(false).size());
    for (auto it = pictured.cbegin(); it != pictured.cend(); ++it) {
        QVERIFY2(it.value(), qPrintable(it.key()));
    }
    auto* const more = menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore"));
    QVERIFY(more);
    more->click();
    QWidget* const list = menu->findChild<QWidget*>(QStringLiteral("reactionList"));
    QVERIFY(list);
    const QList<QAbstractButton*> listed = list->findChildren<QAbstractButton*>();
    QVERIFY(!listed.isEmpty());
    for (QAbstractButton* const button : listed) {
        QVERIFY2(!button->icon().isNull(), qPrintable(button->text()));
    }
    menu->close();
    QTRY_VERIFY(!menu);

    // The pack's pictures off: the emoji font, as the chips.
    settings->setUseEmoticons(false);
    menu = openMenu();
    QVERIFY(menu);
    pictured = seven(menu);
    QVERIFY(!pictured.isEmpty());
    for (auto it = pictured.cbegin(); it != pictured.cend(); ++it) {
        QVERIFY2(!it.value(), qPrintable(it.key()));
    }
    menu->close();
    QTRY_VERIFY(!menu);
    settings->setUseEmoticons(true);
    form->setPinStore(nullptr, QString());
}

void TestNotesForm::severalPinsTakeTurnsOnTheBar()
{
    Translator::translate(QStringLiteral("en"));
    // Notes apart in time: a pin names the nearest message of its author.
    QVector<Air::PinnedMessage> made;
    for (const QString& words :
         {QStringLiteral("Dates"), QStringLiteral("Milk"), QStringLiteral("Bread")}) {
        QTest::qWait(20);
        std::ignore = dispatcher->sendMessage(false, words);
        const ChatLogItem& item = log->at(ChatLogIdx{log->getNextIdx().get() - 1});
        made.append(Air::PinnedMessage{item.getTimestamp().toMSecsSinceEpoch(),
                                       item.getSender().toString()});
    }
    // And the pin of a note deleted while the app was closed.
    const Air::PinnedMessage gone{made.last().timeMs + 3600 * 1000, made.last().authorKey};
    const QString saved = QStringLiteral("saved");
    AirLocal local(*settings);
    local.setPinnedMessages(saved, {made.at(0), gone, made.at(1), made.at(2)});
    form->setPinStore(&local, saved);
    AirPinnedBar* const pinBar = form->findChild<AirPinnedBar*>();
    QVERIFY(pinBar);
    QAbstractButton* const cross = pinBar->findChild<QAbstractButton*>();
    QVERIFY(cross);

    QVERIFY(pinBar->isVisible());
    QCOMPARE(local.pinnedMessages(saved),
             (QVector<Air::PinnedMessage>{made.at(0), made.at(1), made.at(2)}));
    QCOMPARE(pinBar->text(), QStringLiteral("Pinned Message 3 of 3"));
    QCOMPARE(pinBar->preview(), QStringLiteral("Bread"));

    pinBar->click();
    QCOMPARE(pinBar->text(), QStringLiteral("Pinned Message 2 of 3"));
    QCOMPARE(pinBar->preview(), QStringLiteral("Milk"));
    pinBar->click();
    QCOMPARE(pinBar->text(), QStringLiteral("Pinned Message 1 of 3"));
    QCOMPARE(pinBar->preview(), QStringLiteral("Dates"));
    pinBar->click();
    QCOMPARE(pinBar->text(), QStringLiteral("Pinned Message 3 of 3"));
    QCOMPARE(pinBar->preview(), QStringLiteral("Bread"));
    pinBar->click();
    QCOMPARE(pinBar->preview(), QStringLiteral("Milk"));
    // A click leaves the pins as they are.
    QCOMPARE(local.pinnedMessages(saved).size(), 3);

    // The cross unpins Milk; the bar shows the pin before it.
    cross->click();
    QCOMPARE(local.pinnedMessages(saved), (QVector<Air::PinnedMessage>{made.at(0), made.at(2)}));
    QCOMPARE(pinBar->text(), QStringLiteral("Pinned Message 1 of 2"));
    QCOMPARE(pinBar->preview(), QStringLiteral("Dates"));
    // The earliest unpinned: the latest, and the title of one.
    cross->click();
    QCOMPARE(local.pinnedMessages(saved), (QVector<Air::PinnedMessage>{made.at(2)}));
    QCOMPARE(pinBar->text(), QStringLiteral("Pinned Message"));
    QCOMPARE(pinBar->preview(), QStringLiteral("Bread"));
    // The bar goes with the last pin.
    cross->click();
    QVERIFY(local.pinnedMessages(saved).isEmpty());
    QVERIFY(!pinBar->isVisible());

    form->setPinStore(nullptr, QString());
}

/**
 * KHANDAQ (inbox #81): a person with no link of their own to us, online in one of our groups that
 * is connected. The head says the first such group in the order of the list; since task 19A the
 * line under the field says nothing of it. Seen in no group connected, or linked again, the head
 * says what it said before. The longest name toxcore takes for a group widens neither the head nor
 * the column.
 */
void TestNotesForm::theHeadNamesTheGroupAPersonNotLinkedIsOnlineIn()
{
    Column column(*core, *documents, *smileys, *settings, style, messages, friendList, groupList,
                  420);
    QVERIFY(QTest::qWaitForWindowExposed(&column.window));
    ChatFormHeader* const head = column.head;
    AirComposer* const composer = column.composer;
    QVERIFY(head);
    QVERIFY(composer);
    const QLabel* const hint = composer->findChild<QLabel*>(QStringLiteral("composerHint"));
    QVERIFY(hint);
    const QString person = QStringLiteral("Isa Windows");
    head->setName(person);
    head->setTile(person, Air::toneIndex(person), AirTile::Kind::Person);

    const Air::Reach away = Air::Reach::away(1500);
    // In the order of the list: Work shows nobody now, Family and Hall show them.
    const QVector<Air::GroupSighting> shown{sighting(QStringLiteral("Work"), true, false),
                                           sighting(QStringLiteral("Family"), true, true),
                                           sighting(QStringLiteral("Hall"), true, true)};
    sayReach(*head, *composer, away, shown);
    QVERIFY(showsText(head, QStringLiteral("online in \u00ab\u2068Family\u2069\u00bb")));
    QCOMPARE(hint->text(), QString());

    // No group that is connected shows them: as before.
    const QVector<Air::GroupSighting> nowhere{sighting(QStringLiteral("Work"), true, false),
                                             sighting(QStringLiteral("Hall"), false, true)};
    sayReach(*head, *composer, away, nowhere);
    QVERIFY(showsText(head, AirStrings::presenceText(away, false)));
    QCOMPARE(hint->text(), QString());

    // Linked: the head says so, whatever the groups show.
    const Air::Reach direct = Air::Reach::direct();
    sayReach(*head, *composer, direct, shown);
    QVERIFY(showsText(head, QStringLiteral("online")));
    QCOMPARE(hint->text(), QString());

    // 48 bytes, the longest name toxcore takes for a group: the line ends in an ellipsis, and its
    // tooltip has it whole.
    sayReach(*head, *composer, away, nowhere);
    const int narrowest = column.window.minimumSizeHint().width();
    const int width = column.window.width();
    const QString longName = QStringLiteral("Brothers of the Thursday study circle in Derbent");
    QCOMPARE(longName.toUtf8().size(), 48);
    sayReach(*head, *composer, away, {sighting(longName, true, true)});
    QCOMPARE(column.window.minimumSizeHint().width(), narrowest);
    QCOMPARE(column.window.width(), width);
    const QString whole = QStringLiteral("online in \u00ab\u2068%1\u2069\u00bb").arg(longName);
    bool elided = false;
    for (const QLabel* const label : head->findChildren<QLabel*>()) {
        if (label->isVisibleTo(head) && label->toolTip().contains(whole)) {
            elided = label->text() != whole
                     && label->text().startsWith(QStringLiteral("online in"));
        }
    }
    QVERIFY(elided);
}

/**
 * KHANDAQ (parity GRP-05, 02.12.2026): the chevron of the dossier stands right after the name and
 * out of its label. A group's name shorter than before, as when the group of a key we joined tells
 * its name, moves it; the screen keeps no chevron where it was. What the window shows is what it
 * draws afresh.
 */
void TestNotesForm::aShorterNameLeavesNoChevronBehindIt()
{
    Column column(*core, *documents, *smileys, *settings, style, messages, friendList, groupList,
                  640);
    QVERIFY(QTest::qWaitForWindowExposed(&column.window));
    ChatFormHeader* const head = column.head;
    QVERIFY(head);
    const QWidget* const title = head->findChild<QWidget*>(QStringLiteral("chatTitle"));
    QVERIFY(title);
    head->setDossierEnabled(true);
    head->setName(QStringLiteral("Group 8F2A41C07D3B9E61"));
    QTest::qWait(200);
    head->setName(QStringLiteral("QA group"));
    QTest::qWait(200);

    const QRect place(title->mapTo(&column.window, QPoint(0, 0)), title->size());
    // The QWindow's screen: QWidget::screen() needs Qt 5.14, newer than the Windows build's Qt.
    const QWindow* const handle = column.window.windowHandle();
    QVERIFY(handle);
    const QImage shown = handle->screen()
                             ->grabWindow(column.window.winId())
                             .toImage()
                             .convertToFormat(QImage::Format_RGB32);
    const QImage drawn = column.window.grab().toImage().convertToFormat(QImage::Format_RGB32);
    QCOMPARE(shown.size(), drawn.size());
    const qreal ratio = drawn.devicePixelRatio();
    const QRect pixels(place.topLeft() * ratio, place.size() * ratio);
    int differ = 0;
    for (int y = pixels.top(); y <= pixels.bottom(); ++y) {
        for (int x = pixels.left(); x <= pixels.right(); ++x) {
            differ += shown.pixel(x, y) != drawn.pixel(x, y);
        }
    }
    QCOMPARE(differ, 0);
}

/**
 * KHANDAQ (inbox #81): pictures of the head and the line under the field, into the folder that
 * KHANDAQ_MEMBER_CONTACT_SHOTS names, in English and, from the compiled translations in
 * KHANDAQ_MEMBER_CONTACT_QM, in Russian and Arabic: online in a group, in a group with the
 * longest name, a group that is not connected, and linked.
 */
void TestNotesForm::screenshotsOfAPersonOnlineInAGroup()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_MEMBER_CONTACT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_MEMBER_CONTACT_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    const QString translations = qEnvironmentVariable("KHANDAQ_MEMBER_CONTACT_QM");
    struct Words
    {
        QString language;
        QString person;
        QString group;
        /** At most 48 bytes, as toxcore takes them. */
        QString longGroup;
    };
    const QVector<Words> languages{
        {QStringLiteral("en"), QStringLiteral("Isa Windows"), QStringLiteral("Family"),
         QStringLiteral("Brothers of the Thursday study circle in Derbent")},
        // Isa Mansurov; Family; The Thursday circle, Derbent.
        {QStringLiteral("ru"),
         QStringLiteral("\u0418\u0441\u0430 \u041c\u0430\u043d\u0441\u0443\u0440\u043e\u0432"),
         QStringLiteral("\u0421\u0435\u043c\u044c\u044f"),
         QStringLiteral("\u041a\u0440\u0443\u0436\u043e\u043a "
                        "\u0447\u0435\u0442\u0432\u0435\u0440\u0433\u0430, "
                        "\u0414\u0435\u0440\u0431\u0435\u043d\u0442")},
        // Isa Mansur; The family; Brothers of the Thursday circle in Derbent.
        {QStringLiteral("ar"),
         QStringLiteral("\u0639\u064a\u0633\u0649 \u0645\u0646\u0635\u0648\u0631"),
         QStringLiteral("\u0627\u0644\u0639\u0627\u0626\u0644\u0629"),
         QStringLiteral("\u0625\u062e\u0648\u0629 \u062d\u0644\u0642\u0629 "
                        "\u0627\u0644\u062e\u0645\u064a\u0633 "
                        "\u0641\u064a \u062f\u0631\u0628\u0646\u062f")},
    };
    const Air::Reach away = Air::Reach::away(1500);
    for (const Words& words : languages) {
        QVERIFY2(words.longGroup.toUtf8().size() <= 48, qPrintable(words.language));
        const bool english = words.language == QLatin1String("en");
        if (!english && translations.isEmpty()) {
            continue;
        }
        QTranslator translator;
        if (!english) {
            QVERIFY2(translator.load(words.language, translations), qPrintable(words.language));
            QCoreApplication::installTranslator(&translator);
        }
        // The handlers retranslate, and the direction follows the language.
        Translator::translate(words.language);
        for (const int width : {420, 640}) {
            Column column(*core, *documents, *smileys, *settings, style, messages, friendList,
                          groupList, width);
            QVERIFY(QTest::qWaitForWindowExposed(&column.window));
            ChatFormHeader* const head = column.head;
            AirComposer* const composer = column.composer;
            QVERIFY(head);
            QVERIFY(composer);
            head->setName(words.person);
            head->setTile(words.person, Air::toneIndex(words.person), AirTile::Kind::Person);
            head->setMode(ChatFormHeader::Mode::AV);
            head->updateCallButtons(false, true, true);
            const auto save = [&](const QString& state) {
                const QString path = QDir(folder).filePath(
                    QStringLiteral("%1-%2-%3.png").arg(words.language).arg(width).arg(state));
                QVERIFY2(column.window.grab().save(path), qPrintable(path));
            };
            sayReach(*head, *composer, away,
                     {sighting(QStringLiteral("Work"), true, false),
                      sighting(words.group, true, true)});
            save(QStringLiteral("1-online-in-group"));
            sayReach(*head, *composer, away, {sighting(words.longGroup, true, true)});
            save(QStringLiteral("2-online-in-longest-group-name"));
            sayReach(*head, *composer, away, {sighting(words.group, false, true)});
            save(QStringLiteral("3-group-not-connected-waits"));
            sayReach(*head, *composer, Air::Reach::direct(),
                     {sighting(words.group, true, true)});
            save(QStringLiteral("4-linked"));
        }
        if (!english) {
            QCoreApplication::removeTranslator(&translator);
        }
        Translator::translate(QStringLiteral("en"));
    }
}

/**
 * KHANDAQ (inbox #81): pictures of a group's dossier, where the member we traded IDs with wears the
 * photo of their contact and the others their initials, into the folder and in the languages of
 * screenshotsOfAPersonOnlineInAGroup.
 */
void TestNotesForm::screenshotsOfAMemberWearingTheirContactsPhoto()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_MEMBER_CONTACT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_MEMBER_CONTACT_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    const QString translations = qEnvironmentVariable("KHANDAQ_MEMBER_CONTACT_QM");
    // A photo rather than a colour: a figure on a ground.
    QPixmap photo(128, 128);
    {
        QPainter painter(&photo);
        QLinearGradient ground(0, 0, 0, 128);
        ground.setColorAt(0, QColor(86, 140, 176));
        ground.setColorAt(1, QColor(34, 66, 96));
        painter.fillRect(photo.rect(), ground);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(QColor(232, 196, 166));
        painter.drawEllipse(QPointF(64, 54), 24, 28);
        painter.setBrush(QColor(52, 52, 60));
        painter.drawEllipse(QRectF(22, 88, 84, 80));
    }
    const auto person = [](int number, const QString& name, bool isSelf) {
        Air::GroupMember one;
        one.peerId = static_cast<quint32>(number);
        one.name = name;
        one.publicKey = QStringLiteral("%1").arg(number, 64, 16, QLatin1Char('0')).toUpper();
        one.online = true;
        one.isSelf = isSelf;
        return one;
    };
    const QVector<Air::GroupMember> members =
        Air::sortedRoster({person(1, QStringLiteral("Amina"), true),
                           person(2, QStringLiteral("Maryam"), false),
                           person(3, QStringLiteral("Yusuf"), false),
                           person(4, QStringLiteral("Zaynab"), false)});
    const QHash<QString, QPixmap> photos{{person(2, QString(), false).publicKey, photo}};
    const auto save = [&folder](QWidget& host, const QString& name) {
        const QString path = QDir(folder).filePath(name + QStringLiteral(".png"));
        QVERIFY2(host.grab().save(path), qPrintable(path));
    };
    for (const QString& language :
         {QStringLiteral("en"), QStringLiteral("ru"), QStringLiteral("ar")}) {
        const bool english = language == QLatin1String("en");
        if (!english && translations.isEmpty()) {
            continue;
        }
        QTranslator translator;
        if (!english) {
            QVERIFY2(translator.load(language, translations), qPrintable(language));
            QCoreApplication::installTranslator(&translator);
        }
        Translator::translate(language);
        {
            QWidget host;
            host.resize(1100, 640);
            auto* const dossier = new AirGroupDossier(&host);
            AirGroupInfo info;
            info.name = QStringLiteral("Family");
            info.groupKey = QString(64, QLatin1Char('6'));
            info.privacy = Air::GroupPrivacy::Open;
            info.members = members;
            info.reach = Air::GroupReach::make(members.size(), members.size(), 3, true);
            info.memberPhotos = photos;
            host.show();
            QVERIFY(QTest::qWaitForWindowExposed(&host));
            dossier->setInfo(info);
            dossier->open();
            // The fold opens, and the rows are laid out.
            QTest::qWait(600);
            save(host, language + QStringLiteral("-p1-dossier"));
        }
        if (!english) {
            QCoreApplication::removeTranslator(&translator);
        }
        Translator::translate(QStringLiteral("en"));
    }
}

/**
 * KHANDAQ (task 19A, 03.12.2026): the presence of a person is the line under their name, the only
 * one: no link mark before it, and no band of the last 24 hours under the head.
 */
void TestNotesForm::theHeadOfAPersonHasNoLinkMarkAndNoDay()
{
    Column column(*core, *documents, *smileys, *settings, style, messages, friendList, groupList,
                  640);
    QVERIFY(QTest::qWaitForWindowExposed(&column.window));
    ChatFormHeader* const head = column.head;
    QVERIFY(head);
    for (const QWidget* const part : head->findChildren<QWidget*>()) {
        QVERIFY2(!part->inherits("AirLinkMark"), "the head has a link mark");
        QVERIFY2(!part->inherits("AirDayStrip"), "the head has a day strip");
    }
}

/**
 * KHANDAQ (task 19A, 03.12.2026): the bell of the head shows whether the chat is muted: a bell
 * while it is heard, the bell struck through while muted, for good or for a time, which turns back
 * by itself once the time runs out.
 */
void TestNotesForm::theBellOfTheHeadFollowsTheMute()
{
    Column column(*core, *documents, *smileys, *settings, style, messages, friendList, groupList,
                  640);
    QVERIFY(QTest::qWaitForWindowExposed(&column.window));
    ChatFormHeader* const head = column.head;
    QVERIFY(head);
    AirLocal local(*settings);
    const ToxPk chatKey(QByteArray(ToxPk::size, '\x5a'));
    local.setMutedUntil(chatKey, 0);
    AirMuteMenu::attach(*head, AirMuteMenu::Chat{&local, chatKey});
    auto* const bell = head->findChild<QAbstractButton*>(QStringLiteral("chatNotifications"));
    QVERIFY(bell);
    QVERIFY(bell->isVisible());
    const auto drawn = [bell] { return bell->grab().toImage(); };
    const QImage heard = drawn();
    QVERIFY(!head->notificationsMuted());

    local.setMutedUntil(chatKey, Air::Sounds::mutedForever);
    const QImage muted = drawn();
    QVERIFY(head->notificationsMuted());
    QVERIFY2(muted != heard, "the bell looks the same muted and heard");
    local.setMutedUntil(chatKey, 0);
    QVERIFY(!head->notificationsMuted());
    QCOMPARE(drawn(), heard);
    // For a time: struck through until then, and a bell again once it ran out.
    local.setMutedUntil(chatKey, QDateTime::currentSecsSinceEpoch() + 2);
    QVERIFY(head->notificationsMuted());
    QCOMPARE(drawn(), muted);
    QTRY_COMPARE_WITH_TIMEOUT(drawn(), heard, 6000);
    QVERIFY(!head->notificationsMuted());
    local.setMutedUntil(chatKey, 0);
}

/**
 * KHANDAQ (task 19A): pictures of a person's chat online and offline, of a group's while someone
 * gets a message and while nobody else is online, and of a person's dossier, into the folder that
 * KHANDAQ_PRESENCE_SHOTS names, each name after KHANDAQ_PRESENCE_SHOTS_TAG.
 */
void TestNotesForm::screenshotsOfPresence()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_PRESENCE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_PRESENCE_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    const QString tag = qEnvironmentVariable("KHANDAQ_PRESENCE_SHOTS_TAG");
    // English with its plural forms: "128 members", not the "128 member(s)" of the source.
    QTranslator english;
    QVERIFY(english.load(QStringLiteral("en"), QStringLiteral(":translations/")));
    QCoreApplication::installTranslator(&english);
    struct Uninstall
    {
        QTranslator& translator;
        ~Uninstall()
        {
            QCoreApplication::removeTranslator(&translator);
        }
    } uninstall{english};
    const auto save = [&folder, &tag](QWidget& host, const QString& name) {
        const QString path = QDir(folder).filePath(
            (tag.isEmpty() ? name : tag + QLatin1Char('-') + name) + QStringLiteral(".png"));
        QVERIFY2(host.grab().save(path), qPrintable(path));
    };
    const auto settle = [] {
        // Each layout between the labels and the window asks the next one up in an event of its own.
        for (int pass = 0; pass < 8; ++pass) {
            QCoreApplication::processEvents();
        }
        QTest::qWait(400);
    };
    const QString person = QStringLiteral("Amina Yusuf");
    {
        Column column(*core, *documents, *smileys, *settings, style, messages, friendList,
                      groupList, 720);
        QVERIFY(QTest::qWaitForWindowExposed(&column.window));
        ChatFormHeader* const head = column.head;
        AirComposer* const composer = column.composer;
        QVERIFY(head);
        QVERIFY(composer);
        head->setName(person);
        head->setTile(person, Air::toneIndex(person), AirTile::Kind::Person);
        head->setMode(ChatFormHeader::Mode::AV);
        head->updateCallButtons(true, true, true);
        head->setNotificationsVisible(true);
        // As ChatForm::refreshHead says it while our own node is online.
        const auto say = [&](const Air::Reach& reach) {
            sayReach(*head, *composer, reach, {});
            settle();
        };
        say(Air::Reach::direct());
        save(column.window, QStringLiteral("person-online"));
        say(Air::Reach::away(25 * 60));
        save(column.window, QStringLiteral("person-offline"));
    }
    {
        Column column(*core, *documents, *smileys, *settings, style, messages, friendList,
                      groupList, 720);
        QVERIFY(QTest::qWaitForWindowExposed(&column.window));
        ChatFormHeader* const head = column.head;
        AirComposer* const composer = column.composer;
        QVERIFY(head);
        QVERIFY(composer);
        const QString group = QStringLiteral("Reading circle");
        head->setName(group);
        head->setTile(group, Air::toneIndex(group), AirTile::Kind::Group);
        head->setNotificationsVisible(true);
        const auto say = [&](const Air::GroupReach& reach) {
            head->setSubtitle(AirStrings::groupHeaderText(reach));
            const Air::GroupHint hint = Air::GroupHint::make(reach);
            composer->setHint(AirStrings::groupHintText(hint), hint.dot);
            composer->setSendBlocked(hint.sendWaits());
            settle();
        };
        say(Air::GroupReach::make(128, 128, 37, true));
        save(column.window, QStringLiteral("group-live"));
        say(Air::GroupReach::make(128, 128, 0, true));
        save(column.window, QStringLiteral("group-waiting"));
    }
    {
        QWidget host;
        host.resize(1100, 760);
        auto* const dossier = new AirDossier(&host);
        AirDossierInfo info;
        info.name = person;
        info.tone = Air::toneIndex(person);
        info.publicKey =
            QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
        info.link = Air::LinkState::Direct;
        info.locale = QLocale(QLocale::English);
        host.show();
        QVERIFY(QTest::qWaitForWindowExposed(&host));
        dossier->setInfo(info);
        dossier->open();
        // The fold opens, and the sections are laid out.
        QTest::qWait(700);
        save(host, QStringLiteral("dossier"));
    }
}

int main(int argc, char* argv[])
{
    // The form needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The form needs a Settings, which reads and writes the settings of the home folder: the test
    // gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestNotesForm test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "notesform_test.moc"
