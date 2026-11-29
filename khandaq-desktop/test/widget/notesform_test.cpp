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
// (sounds, 29.11.2026): a Send says once that the person sent.

#include "src/widget/form/notesform.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/group.h"
#include "src/model/message.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/model/systemmessage.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/chatquotepreview.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoreidhandler.h"
#include "mock/mockcoresettings.h"
#include "mock/mockgroupquery.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QPixmap>
#include <QPushButton>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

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
} // namespace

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
    void escCancelsAndGivesTheQuoteBack();
    void wordsOfNoneButSpacesKeepTheEditor();
    void aPastedPictureWaitsBehindTheEdit();
    void anEntryNoLongerOursToEditEndsTheEditUnsent();
    void theLatestTimeIsThatOfAnEntryLeft();
    void thePictureGoesBeforeItsWords();
    void aSendSaysOnceThatItWent();
    void aReplyToAnEntryWhoseAuthorNothingProvedNamesNobody();

private:
    QString text(ChatLogIdx idx) const;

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
    QCOMPARE(editField->toPlainText(), QStringLiteral("a draft"));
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
 * proved names nobody, over the field and in the head it sends, as on the phones; the key stays,
 * as it only finds the quoted message. Once the author's own copy proves it, a reply names them.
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
    QCOMPARE(groupBar->replyAuthorName(), QStringLiteral("Unknown"));
    QCOMPARE(groupBar->reply().authorName, QStringLiteral("Unknown"));
    QCOMPARE(groupBar->reply().authorKey, bilal.toString());
    groupBar->clearQuote();

    QCOMPARE(groupLog.confirmAuthor(bilal, relayed.wireId, relayed.content), 1);
    QVERIFY(groupForm.replyTo(entry));
    QCOMPARE(groupBar->replyAuthorName(), QStringLiteral("Bilal Rahman"));
    QCOMPARE(groupBar->reply().authorName, QStringLiteral("Bilal Rahman"));
    QCOMPARE(groupBar->reply().authorKey, bilal.toString());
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
