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

#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/core/corefile.h"
#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airstart.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/message.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/model/status.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/persistence/smileypack.h"
#include "src/video/camerasource.h"
#include "src/widget/air/airsource.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/chatformheader.h"
#include "src/widget/contentdialogmanager.h"
#include "src/widget/contentlayout.h"
#include "src/widget/form/chatform.h"
#include "src/widget/style.h"
#include "src/widget/tool/chattextedit.h"
#include "src/widget/tool/imessageboxmanager.h"


#include <QApplication>
#include <QDir>
#include <QFile>
#include <QLabel>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 28): "typing" between two people on the desktop, both ways. Our field of the chat
 * with a person says that we type while it holds words, and that we stopped when it empties, a
 * message goes, the chat closes or 4 s after the last change, and never for an edit of a sent
 * message; with Show that I'm typing off it says nothing. What the person says of their typing
 * shows in the line under their name in the title, and in the list while they are linked to us;
 * their mark goes when they leave.
 *
 * The person of the chat has a friend number toxcore does not know, so every tox_self_set_typing
 * the form asks for is refused and comes back as Core::failedToSetTyping with its value: the test
 * hears each one, in order. The profile and its core never start: nothing goes to any network.
 */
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

/** The dispatcher of the test's chat, which keeps the ids each line of a forwarded file went with (inbox #171). */
class LineDispatcher : public NotesDispatcher
{
public:
    using NotesDispatcher::NotesDispatcher;

    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendAlbumCaption(const QString& content, const QByteArray& captionId, const QByteArray& lastItemId) override
    {
        lines.append({captionId, lastItemId});
        return NotesDispatcher::sendAlbumCaption(content, captionId, lastItemId);
    }

    /** The tag of each line and the id of its file, in order. */
    QVector<QPair<QByteArray, QByteArray>> lines;
};

/** The chat with the person, whose Forward of a file with its line the test calls (inbox #171). */
class LineForm : public ChatForm
{
public:
    using ChatForm::ChatForm;
    using ChatForm::sendForwardedWithLine;
};

/** A friend number toxcore of the test never gave anyone. */
constexpr uint32_t personNumber = 7;
const ToxPk personKey(QByteArray::fromHex(
    "6A1F0B33E1D3C4B5A69788796A5B4C3D2E1F00112233445566778899AABBCCDD"));
/** Typing ends 4 s after the last change of the field, as on iOS; this is well past it. */
constexpr int pastTheTimerMs = 5500;

/**
 * KHANDAQ (inbox #256): a photo of author and its caption a second after it, at first and after it
 * in into, as the history keeps them.
 */
void putPhotoWithWords(SessionChatLog& into, size_t first, const ToxPk& author,
                       const QString& sender, bool ours, const QDateTime& when,
                       const QString& words)
{
    ToxFile photo(1, 0, QStringLiteral("photo_0a1b2c3d.jpg"), QString(), 64000,
                  ours ? ToxFile::SENDING : ToxFile::RECEIVING);
    photo.resumeFileId = QByteArray(32, '\x31');
    photo.status = ToxFile::INITIALIZING;
    into.insertFileAtIdx(ChatLogIdx(first), author, sender,
                         ChatLogFile{when, photo, Air::EntryMarks()});
    Message caption;
    caption.isAction = false;
    caption.content = words;
    caption.timestamp = when.addSecs(1);
    caption.wireId = QByteArray(32, '\x32');
    into.insertCompleteMessageAtIdx(ChatLogIdx(first + 1), author, sender,
                                    ChatLogMessage{MessageState::complete, caption,
                                                   Air::EntryMarks(), QStringList()});
}

/** KHANDAQ (inbox #256): a log that counts how often its entries before windowStart are read. */
class CountingLog : public SessionChatLog
{
public:
    using SessionChatLog::SessionChatLog;

    const ChatLogItem& at(ChatLogIdx idx) const override
    {
        if (idx < windowStart) {
            ++below;
        }
        return SessionChatLog::at(idx);
    }

    ChatLogIdx windowStart = ChatLogIdx(0);
    mutable int below = 0;
};
} // namespace

class TestChatTyping : public QObject
{
    Q_OBJECT
public:
    explicit TestChatTyping(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();

    void typingGoesWithTheFirstWordAndStopsWhenTheFieldEmpties();
    void typingLastsWhileThePersonGoesOnTyping();
    void typingStopsAWhileAfterTheLastChange();
    void aMessageSentStopsTyping();
    void anotherChatOpenedStopsTypingAtOnce();
    void anEditOfASentMessageIsNoTyping();
    void withTheSwitchOffNothingGoes();
    void theTitleSaysTypingWhileTheyTypeAndAreOnline();
    void theTitleSaysTypingWhenTheChatOpensWhileTheyType();
    void theListSaysTypingOnlyWhileTheyAreLinkedToUs();
    void theRowSaysWhenTheLastTextWasSent();
    void theRowOfAGroupSaysWhenTheLastFileOfAMemberWasSent();
    void theWordsOfAPictureWaitForItsOffer();
    void theWordsOfAPictureWaitForItsEntry();
    void theLineOfAForwardedPictureWaitsForItsEntry();
    void theRowShowsTheWordsOfTheLastTextOnOneLine();
    void aTextWithNoWordsSaysMessage();
    void aCaptionWithNoWordsSaysWhatItsAlbumHolds();
    void aDraftWithNoWordsIsNone();
    void aRowWithNoMessageToShowSaysNoTime();
    void aRequestStillWaitingSaysNoTime();
    void theRowOfAPictureSaysWhatItIsAndItsCaption();
    void aDraftOrTypingOverAPictureHasNoGlyph();
    void aRowWhoseGlyphChangedIsAnotherRow();
    void theRowReadsNoMessageBeforeItsWindow();

private:
    /** The row of the chat entryId as source gives it; an empty one when there is none. */
    static Air::Entry rowOf(AirSource& source, const QString& entryId);
    /** What the form asked toxcore to send, in order: true for typing, false for stopped. */
    QList<bool> sent() const;
    ChatTextEdit* field() const;
    /** The line under the name in the title says this. */
    bool titleSays(const QString& words) const;
    /** What the title shows, for a failure to say. */
    QString titleWords() const;
    void personComesOnline();
    /** The form takes the column as Widget gives it to an open chat. */
    void openChat();
    /** Another chat takes the column: Widget clears it, which hides this form. */
    void openAnotherChat();

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    std::unique_ptr<SmileyPack> smileys;
    std::unique_ptr<DocumentCache> documents;
    std::unique_ptr<CameraSource> camera;
    std::unique_ptr<Profile> profile;
    std::unique_ptr<FriendList> friendList;
    GroupList groupList;
    std::unique_ptr<ContentDialogManager> dialogs;
    std::unique_ptr<SessionChatLog> log;
    std::unique_ptr<NotesDispatcher> dispatcher;
    std::unique_ptr<ChatForm> form;
    /** The window's column: the head of the open chat above it, the chat in it. */
    std::unique_ptr<QWidget> column;
    ContentLayout* columnLayout = nullptr;
    std::unique_ptr<QSignalSpy> asked;
    Friend* person = nullptr;
};

void TestChatTyping::initTestCase()
{
    // A profile is made where the settings of the Khandaq of this computer are: the test runs only
    // when that folder lies in the home of the test, so that no real profile is ever touched.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    // As Nexus does: the core tells of a file's offer across threads.
    qRegisterMetaType<ToxFile>("ToxFile");
    settings.reset(new Settings(messages));
    smileys.reset(new SmileyPack(*settings));
    documents.reset(new DocumentCache(*smileys, *settings));
    camera.reset(new CameraSource(*settings));
    AirStyle::instance().follow(*settings, style, nullptr);
    Air::OpenFailure failure;
    profile.reset(Profile::createProfile(QStringLiteral("khandaq-test-typing"), QString(),
                                         *settings, nullptr, *camera, messages, &failure));
    QVERIFY(profile);
}

void TestChatTyping::init()
{
    if (!profile) {
        QSKIP("No profile");
    }
    settings->setTypingNotification(true);
    friendList.reset(new FriendList());
    person = friendList->addFriend(personNumber, personKey, *settings);
    person->setName(QStringLiteral("Amina"));
    dialogs.reset(new ContentDialogManager(*friendList));
    log.reset(new SessionChatLog(profile->getCore(), *friendList, groupList));
    dispatcher.reset(new LineDispatcher(nullptr));
    form.reset(new LineForm(*profile, person, *log, *dispatcher, *documents, *smileys, *camera,
                            *settings, style, messages, *dialogs, *friendList, groupList));
    column.reset(new QWidget());
    columnLayout = new ContentLayout(*settings, style, column.get());
    column->resize(720, 600);
    openChat();
    column->show();
    QVERIFY(QTest::qWaitForWindowExposed(column.get()));
    asked.reset(new QSignalSpy(&profile->getCore(), &Core::failedToSetTyping));
}

void TestChatTyping::cleanup()
{
    asked.reset();
    ChatFormHeader* const head = column ? column->findChild<ChatFormHeader*>() : nullptr;
    if (columnLayout) {
        columnLayout->clear();
    }
    // The head is no child of the form: whoever showed it deletes it.
    delete head;
    form.reset();
    column.reset();
    columnLayout = nullptr;
    dispatcher.reset();
    log.reset();
    dialogs.reset();
    if (friendList) {
        friendList->clear();
    }
    friendList.reset();
    person = nullptr;
}

void TestChatTyping::cleanupTestCase()
{
    profile.reset();
    camera.reset();
    documents.reset();
    smileys.reset();
    settings.reset();
}

QList<bool> TestChatTyping::sent() const
{
    QList<bool> values;
    for (const QList<QVariant>& call : *asked) {
        values.append(call.first().toBool());
    }
    return values;
}

ChatTextEdit* TestChatTyping::field() const
{
    return form->findChild<ChatTextEdit*>();
}

bool TestChatTyping::titleSays(const QString& words) const
{
    const ChatFormHeader* const head = column->findChild<ChatFormHeader*>();
    if (!head) {
        return false;
    }
    for (const QLabel* const label : head->findChildren<QLabel*>()) {
        if (label->text() == words && label->isVisibleTo(head)) {
            return true;
        }
    }
    return false;
}

QString TestChatTyping::titleWords() const
{
    QStringList shown;
    const ChatFormHeader* const head = column->findChild<ChatFormHeader*>();
    for (const QLabel* const label : head ? head->findChildren<QLabel*>() : QList<QLabel*>()) {
        if (label->isVisibleTo(head) && !label->text().isEmpty()) {
            shown.append(label->text());
        }
    }
    return shown.join(QStringLiteral(" | "));
}

void TestChatTyping::openChat()
{
    form->show(columnLayout);
}

void TestChatTyping::openAnotherChat()
{
    columnLayout->clear();
}

Air::Entry TestChatTyping::rowOf(AirSource& source, const QString& entryId)
{
    for (const Air::Entry& entry : source.entries()) {
        if (entry.id == entryId) {
            return entry;
        }
    }
    return Air::Entry();
}

void TestChatTyping::personComesOnline()
{
    person->setStatus(Status::Status::Online);
    // What Widget's timer does a second later: the extensions of the person are known.
    person->onNegotiationComplete();
    QVERIFY(Status::isOnline(person->getStatus()));
}

void TestChatTyping::typingGoesWithTheFirstWordAndStopsWhenTheFieldEmpties()
{
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    // Spaces alone are no words yet.
    QTest::keyClicks(edit, QStringLiteral("  "));
    QCOMPARE(sent(), QList<bool>{});
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    QCOMPARE(sent(), QList<bool>{true});
    QTest::keyClicks(edit, QStringLiteral(" aleykum"));
    QCOMPARE(sent(), QList<bool>{true});
    edit->clear();
    QCOMPARE(sent(), (QList<bool>{true, false}));
    // Nothing more: the timer of the words that went is stopped too.
    QTest::qWait(pastTheTimerMs);
    QCOMPARE(sent(), (QList<bool>{true, false}));
}

void TestChatTyping::typingLastsWhileThePersonGoesOnTyping()
{
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    // A letter every 0.8 s for 6.4 s, longer than the 4 s of the timer: "typing" never drops in
    // between (it used to stop 3 s after the first letter and come back at the next one).
    const QString words = QStringLiteral("Salam!!!");
    for (const QChar letter : words) {
        QTest::keyClicks(edit, QString(letter));
        QTest::qWait(800);
    }
    QCOMPARE(sent(), QList<bool>{true});
}

void TestChatTyping::typingStopsAWhileAfterTheLastChange()
{
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    QCOMPARE(sent(), QList<bool>{true});
    QTest::qWait(3000);
    QTest::keyClicks(edit, QStringLiteral("!"));
    // 3 s after the last letter, 6 s after the first: still typing.
    QTest::qWait(3000);
    QCOMPARE(sent(), QList<bool>{true});
    // The words stay in the field, the person stopped: the timer says so.
    QTRY_COMPARE_WITH_TIMEOUT(sent(), (QList<bool>{true, false}), pastTheTimerMs);
    QCOMPARE(edit->toPlainText(), QStringLiteral("Salam!"));
    // A letter more starts it again.
    QTest::keyClicks(edit, QStringLiteral("!"));
    QCOMPARE(sent(), (QList<bool>{true, false, true}));
}

void TestChatTyping::aMessageSentStopsTyping()
{
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    QCOMPARE(sent(), QList<bool>{true});
    QTest::keyClick(edit, Qt::Key_Return);
    QCOMPARE(edit->toPlainText(), QString());
    QCOMPARE(sent(), (QList<bool>{true, false}));
}

void TestChatTyping::anotherChatOpenedStopsTypingAtOnce()
{
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    QCOMPARE(sent(), QList<bool>{true});
    // Another chat takes the place of this one: it hides, its words stay as a draft.
    openAnotherChat();
    QCOMPARE(sent(), (QList<bool>{true, false}));
    QCOMPARE(edit->toPlainText(), QStringLiteral("Salam"));
    QTest::qWait(pastTheTimerMs);
    QCOMPARE(sent(), (QList<bool>{true, false}));
}

void TestChatTyping::anEditOfASentMessageIsNoTyping()
{
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    Message message;
    message.isAction = false;
    message.content = QStringLiteral("See you at six");
    message.timestamp = QDateTime::currentDateTime();
    log->onMessageReceived(personKey, message);
    const ChatLogIdx idx(log->getNextIdx().get() - 1);
    // The words of the message come into the field to be edited, and more are typed: no typing.
    form->startEdit(idx);
    QCOMPARE(edit->toPlainText(), QStringLiteral("See you at six"));
    QTest::keyClicks(edit, QStringLiteral(" tonight"));
    QCOMPARE(sent(), QList<bool>{});
    // Esc ends the edit, and the field is empty again.
    QTest::keyClick(edit, Qt::Key_Escape);
    QCOMPARE(edit->toPlainText(), QString());
    QTest::qWait(pastTheTimerMs);
    QCOMPARE(sent(), QList<bool>{});

    // Typing, then an edit: the typing stops at once.
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    QCOMPARE(sent(), QList<bool>{true});
    form->startEdit(idx);
    QCOMPARE(sent(), (QList<bool>{true, false}));
    QTest::keyClicks(edit, QStringLiteral("!"));
    QCOMPARE(sent(), (QList<bool>{true, false}));
}

void TestChatTyping::withTheSwitchOffNothingGoes()
{
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    settings->setTypingNotification(false);
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    edit->clear();
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    openAnotherChat();
    QTest::qWait(pastTheTimerMs);
    QCOMPARE(sent(), QList<bool>{});

    // Switched off while typing: the stop goes with the next change, the start never again.
    openChat();
    edit->clear();
    settings->setTypingNotification(true);
    QTest::keyClicks(edit, QStringLiteral("Salam"));
    QCOMPARE(sent(), QList<bool>{true});
    settings->setTypingNotification(false);
    QTest::keyClicks(edit, QStringLiteral("!"));
    QCOMPARE(sent(), (QList<bool>{true, false}));
    QTest::keyClicks(edit, QStringLiteral("!"));
    QTest::qWait(pastTheTimerMs);
    QCOMPARE(sent(), (QList<bool>{true, false}));
}

void TestChatTyping::theTitleSaysTypingWhileTheyTypeAndAreOnline()
{
    Core& core = profile->getCore();
    personComesOnline();
    QTRY_VERIFY2(titleSays(QStringLiteral("online")), qPrintable(titleWords()));
    emit core.friendTypingChanged(personNumber, true);
    QTRY_VERIFY2(titleSays(QStringLiteral("typing")), qPrintable(titleWords()));
    emit core.friendTypingChanged(personNumber, false);
    QTRY_VERIFY2(titleSays(QStringLiteral("online")), qPrintable(titleWords()));
    // Someone else's typing is not theirs.
    emit core.friendTypingChanged(personNumber + 1, true);
    QTRY_VERIFY2(titleSays(QStringLiteral("online")), qPrintable(titleWords()));
    // They leave while typing: toxcore tells no end of it, and the title says no more of it.
    emit core.friendTypingChanged(personNumber, true);
    QTRY_VERIFY2(titleSays(QStringLiteral("typing")), qPrintable(titleWords()));
    person->setStatus(Status::Status::Offline);
    QTRY_VERIFY2(!titleSays(QStringLiteral("typing")), qPrintable(titleWords()));
}

/**
 * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the row of a person says the moment the
 * bubble of its last text shows, when its trailer says it was sent, never later than it came; a
 * tester saw 15:19 in the chat and 16:30 in the list. The row keeps its place by when it came.
 */
void TestChatTyping::theRowSaysWhenTheLastTextWasSent()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    const QDateTime came(QDate::currentDate(), QTime(16, 30));
    const QDateTime written(QDate::currentDate(), QTime(15, 19));
    Message message;
    message.content = QStringLiteral("Salam");
    message.timestamp = came;
    message.sentAt = written;
    chatLog->onMessageReceived(personKey, message);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    Air::Entry row;
    for (const Air::Entry& entry : source.entries()) {
        if (entry.id == AirSource::friendEntryId(personKey)) {
            row = entry;
        }
    }
    const QString code = settings->getTranslation();
    const QLocale locale = code.isEmpty() ? QLocale::system() : QLocale(code);
    QCOMPARE(row.timeText, AirStrings::messageTimeText(written.time(), locale));
    QVERIFY(row.timeText != AirStrings::messageTimeText(came.time(), locale));
    QVERIFY(row.activity >= came.toMSecsSinceEpoch());
}

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the row of a group whose last message is a voice
 * note of a member says when its packet says it was sent, as its bubble does, never later than it
 * came; the row keeps its place by when it came.
 */
void TestChatTyping::theRowOfAGroupSaysWhenTheLastFileOfAMemberWasSent()
{
    Core& core = profile->getCore();
    // A log of one entry, which the file fills.
    auto chatLog = std::make_shared<SessionChatLog>(ChatLogIdx(1), core, *friendList, groupList);
    const QDateTime came(QDate::currentDate(), QTime(16, 30));
    const QDateTime sent(QDate::currentDate(), QTime(15, 19));
    ToxFile voice(1, 0, QStringLiteral("voice.opus"), QString(), 6, ToxFile::RECEIVING);
    voice.resumeFileId = QByteArray(32, '\x31');
    voice.status = ToxFile::INITIALIZING;
    voice.sentTime = sent;
    chatLog->insertFileAtIdx(ChatLogIdx(0), personKey, QStringLiteral("Maryam"),
                             ChatLogFile{came, voice, Air::EntryMarks()});
    const GroupId groupId(QByteArray(GroupId::size, 'g'));
    Group* const group = groupList.addGroup(core, 7, groupId, QStringLiteral("Family"), false,
                                            QStringLiteral("me"), *friendList);
    QVERIFY(group);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchGroup(*group, chatLog);
    Air::Entry row;
    for (const Air::Entry& entry : source.entries()) {
        if (entry.id == AirSource::groupEntryId(groupId)) {
            row = entry;
        }
    }
    const QString code = settings->getTranslation();
    const QLocale locale = code.isEmpty() ? QLocale::system() : QLocale(code);
    QCOMPARE(row.timeText, AirStrings::messageTimeText(sent.time(), locale));
    QVERIFY(row.timeText != AirStrings::messageTimeText(came.time(), locale));
    QVERIFY(row.activity >= came.toMSecsSinceEpoch());
    groupList.removeGroup(groupId, true);
}

void TestChatTyping::theTitleSaysTypingWhenTheChatOpensWhileTheyType()
{
    Core& core = profile->getCore();
    openAnotherChat();
    personComesOnline();
    emit core.friendTypingChanged(personNumber, true);
    openChat();
    QVERIFY(QTest::qWaitForWindowExposed(column.get()));
    QTRY_VERIFY2(titleSays(QStringLiteral("typing")), qPrintable(titleWords()));
}

void TestChatTyping::theListSaysTypingOnlyWhileTheyAreLinkedToUs()
{
    Core& core = profile->getCore();
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, nullptr);
    const auto row = [&source]() -> Air::Entry {
        for (const Air::Entry& entry : source.entries()) {
            if (entry.id == AirSource::friendEntryId(personKey)) {
                return entry;
            }
        }
        return Air::Entry();
    };
    emit core.selfLinkChanged(Air::toxConnectionUdp);
    emit core.friendLinkChanged(personNumber, Air::toxConnectionUdp);
    QVERIFY(row().reach.isLive());
    QVERIFY(row().previewStyle != Air::PreviewStyle::Typing);

    source.setTyping(personKey, true);
    QCOMPARE(row().previewStyle, Air::PreviewStyle::Typing);
    QCOMPARE(row().preview, QStringLiteral("typing"));
    source.setTyping(personKey, false);
    QVERIFY(row().previewStyle != Air::PreviewStyle::Typing);

    // Through a relay it is the same.
    emit core.friendLinkChanged(personNumber, Air::toxConnectionTcp);
    source.setTyping(personKey, true);
    QCOMPARE(row().previewStyle, Air::PreviewStyle::Typing);

    // They leave while typing: no end of typing comes, and the row says no more of it, nor when
    // they come back (toxcore then gives their state again).
    emit core.friendLinkChanged(personNumber, Air::toxConnectionNone);
    QVERIFY(!row().reach.isLive());
    QVERIFY(row().previewStyle != Air::PreviewStyle::Typing);
    QVERIFY(row().preview != QStringLiteral("typing"));
    emit core.friendLinkChanged(personNumber, Air::toxConnectionUdp);
    QVERIFY(row().reach.isLive());
    QVERIFY(row().previewStyle != Air::PreviewStyle::Typing);
    // Nor while our own node is off, when nobody's presence is known.
    source.setTyping(personKey, true);
    QCOMPARE(row().previewStyle, Air::PreviewStyle::Typing);
    emit core.selfLinkChanged(Air::toxConnectionNone);
    if (!Air::nodeOnline(source.networkState())) {
        QVERIFY(row().previewStyle != Air::PreviewStyle::Typing);
    }
}

int main(int argc, char* argv[])
{
    // The form needs a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The profile and its settings go to a home of the test's own (CFFIXED_USER_HOME for the
    // folders macOS gives), which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestChatTyping test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

/**
 * KHANDAQ (MED-07): the words of a Send that took the picture waiting over the field (of the camera, pasted, a
 * screenshot) wait for its offer, so that they come after its entry and are its caption; here the core has no such
 * friend, the offer fails, and the words go after it.
 */
void TestChatTyping::theWordsOfAPictureWaitForItsOffer()
{
    personComesOnline();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("photo_0a1b2c3d.jpg"));
    QImage picture(64, 48, QImage::Format_RGB32);
    picture.fill(Qt::darkCyan);
    QVERIFY(picture.save(path, "JPG"));
    QVERIFY(QMetaObject::invokeMethod(form.get(), "previewShot", Q_ARG(QString, path), Q_ARG(QImage, picture)));
    QStringList went;
    const QMetaObject::Connection listening =
        connect(dispatcher.get(), &IMessageDispatcher::messageSent, this,
                [&went](DispatchedMessageId, const Message& message) { went.append(message.content); });
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    edit->setPlainText(QStringLiteral("Our garden"));
    QTest::keyClick(edit, Qt::Key_Return);
    QCOMPARE(edit->toPlainText(), QString());
    // Held for the offer, told on the thread that sent it, after this Send.
    QVERIFY(went.isEmpty());
    QTRY_COMPARE(went, QStringList{QStringLiteral("Our garden")});
    // Words of their own go at once.
    edit->setPlainText(QStringLiteral("And the sea"));
    QTest::keyClick(edit, Qt::Key_Return);
    QCOMPARE(went, (QStringList{QStringLiteral("Our garden"), QStringLiteral("And the sea")}));
    disconnect(listening);
}

/**
 * KHANDAQ (MED-07): once the offer of the picture went, its words wait for its entry in the log, which the window puts
 * in behind the reading of other offers (Widget::dispatchFile); the entry of another file lets them go no sooner.
 */
void TestChatTyping::theWordsOfAPictureWaitForItsEntry()
{
    personComesOnline();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("photo_4e5f6a7b.jpg"));
    QImage picture(64, 48, QImage::Format_RGB32);
    picture.fill(Qt::darkCyan);
    QVERIFY(picture.save(path, "JPG"));
    QVERIFY(QMetaObject::invokeMethod(form.get(), "previewShot", Q_ARG(QString, path), Q_ARG(QImage, picture)));
    QStringList went;
    const QMetaObject::Connection listening =
        connect(dispatcher.get(), &IMessageDispatcher::messageSent, this,
                [&went](DispatchedMessageId, const Message& message) { went.append(message.content); });
    ChatTextEdit* const edit = field();
    QVERIFY(edit);
    edit->setPlainText(QStringLiteral("Our garden"));
    QTest::keyClick(edit, Qt::Key_Return);
    // The core of the test knows no such friend and has told the form of a failed offer: that is put away, and the
    // offer goes as it does with a person who is there.
    QCoreApplication::removePostedEvents(form.get(), QEvent::MetaCall);
    CoreFile* const coreFile = profile->getCore().getCoreFile();
    ToxFile offered(0, personNumber, QFileInfo(path).fileName(), path, static_cast<uint64_t>(QFileInfo(path).size()),
                    ToxFile::SENDING);
    offered.resumeFileId = QByteArray(32, '\x4e');
    emit coreFile->fileSendStarted(offered);
    QTest::qWait(200);
    QVERIFY(went.isEmpty());
    // Another file's entry.
    ToxFile other(1, personNumber, QStringLiteral("notes.txt"), dir.filePath(QStringLiteral("notes.txt")), 5,
                  ToxFile::SENDING);
    other.resumeFileId = QByteArray(32, '\x6f');
    const ToxPk self = profile->getCore().getSelfPublicKey();
    log->onFileUpdated(self, other);
    QTest::qWait(200);
    QVERIFY(went.isEmpty());
    // Its own entry: the words go after it.
    log->onFileUpdated(self, offered);
    QTRY_COMPARE(went, QStringList{QStringLiteral("Our garden")});
    disconnect(listening);
}

/**
 * KHANDAQ (inbox #171, the pass by hand of 15.12.2026): the line of a forwarded picture goes after the picture's
 * entry, as the words of a Send that took it do (MED-07), so that it stands under the picture as its caption, here and
 * on the person's device: it went before the file's offer and stood over the picture, a text of its own.
 */
void TestChatTyping::theLineOfAForwardedPictureWaitsForItsEntry()
{
    personComesOnline();
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("photo_5a6b7c8d.jpg"));
    QImage picture(64, 48, QImage::Format_RGB32);
    picture.fill(Qt::darkCyan);
    QVERIFY(picture.save(path, "JPG"));
    QStringList went;
    const QMetaObject::Connection listening =
        connect(dispatcher.get(), &IMessageDispatcher::messageSent, this,
                [&went](DispatchedMessageId, const Message& message) { went.append(message.content); });
    const QString line = Air::forwardMark() + QStringLiteral("Forwarded from Bilal\nThe sea at dawn");
    static_cast<LineForm*>(form.get())->sendForwardedWithLine({path}, line, false);
    // The core of the test knows no such friend and has told the form of a failed offer: that is put away, and the
    // offer goes as it does with a person who is there.
    QCoreApplication::removePostedEvents(form.get(), QEvent::MetaCall);
    QTest::qWait(200);
    QVERIFY2(went.isEmpty(), "the line went before the offer of its file");
    CoreFile* const coreFile = profile->getCore().getCoreFile();
    ToxFile offered(0, personNumber, QFileInfo(path).fileName(), path, static_cast<uint64_t>(QFileInfo(path).size()),
                    ToxFile::SENDING);
    offered.resumeFileId = Air::FileLine::makeTag(QByteArray::fromHex("0102030405060708"), Air::FileLine::fileIndex);
    emit coreFile->fileSendStarted(offered);
    QTest::qWait(200);
    QVERIFY2(went.isEmpty(), "the line went before the entry of its file");
    log->onFileUpdated(profile->getCore().getSelfPublicKey(), offered);
    QTRY_COMPARE(went, QStringList{line});
    // Under the tag of the line, the forward id of the file the form sent.
    const QVector<QPair<QByteArray, QByteArray>>& lines = static_cast<LineDispatcher*>(dispatcher.get())->lines;
    QCOMPARE(lines.size(), 1);
    QVERIFY(Air::FileLine::isLineTag(lines.first().first));
    QVERIFY(Air::FileLine::saysALineFollows(lines.first().second));
    QCOMPARE(Air::FileLine::readTag(lines.first().first).forwardId,
             Air::FileLine::readTag(lines.first().second).forwardId);
    disconnect(listening);
}

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1, 2 and 4): the row of a person shows the words of
 * the last text on one line, without what is no word at its ends: blanks of Braille before them, a
 * Hangul filler and a zero width space after them; CR LF is one space.
 */
void TestChatTyping::theRowShowsTheWordsOfTheLastTextOnOneLine()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    Message message;
    message.content = QStringLiteral("\u2800\u2800 See you\r\nat one\u3164\u200B");
    message.timestamp = QDateTime::currentDateTime();
    chatLog->onMessageReceived(personKey, message);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    const Air::Entry row = rowOf(source, AirSource::friendEntryId(personKey));
    QCOMPARE(row.preview, QStringLiteral("See you at one"));
    QCOMPARE(row.previewStyle, Air::PreviewStyle::Message);
}

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 3): a text with no words says "Message", with the
 * time of that text, in the row of a person and after the name of a member in the row of a group.
 * A Hangul filler drew nothing there, beside its time and its unread count.
 */
void TestChatTyping::aTextWithNoWordsSaysMessage()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    Message message;
    message.content = QStringLiteral("\u3164");
    message.timestamp = QDateTime::currentDateTime();
    chatLog->onMessageReceived(personKey, message);
    const QDateTime came(QDate::currentDate(), QTime(16, 30));
    const ToxPk memberKey(QByteArray(ToxPk::size, '\x4d'));
    auto groupLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    Message ofMember;
    ofMember.content = QStringLiteral("\u2800\u200B");
    ofMember.timestamp = came;
    groupLog->onRelayedMessageReceived(memberKey, QStringLiteral("Guest"), ofMember);
    const GroupId groupId(QByteArray(GroupId::size, 'h'));
    Group* const group = groupList.addGroup(core, 8, groupId, QStringLiteral("Family"), false,
                                            QStringLiteral("me"), *friendList);
    QVERIFY(group);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    source.watchGroup(*group, groupLog);
    const Air::Entry row = rowOf(source, AirSource::friendEntryId(personKey));
    const Air::Entry groupRow = rowOf(source, AirSource::groupEntryId(groupId));
    groupList.removeGroup(groupId, true);
    QCOMPARE(row.preview, QStringLiteral("Message"));
    QCOMPARE(row.previewStyle, Air::PreviewStyle::Message);
    QVERIFY(!row.timeText.isEmpty());
    QCOMPARE(groupRow.preview,
             AirStrings::groupRowWords(QStringLiteral("Message"), QStringLiteral("Guest"),
                                       memberKey.toString()));
    const QString code = settings->getTranslation();
    const QLocale locale = code.isEmpty() ? QLocale::system() : QLocale(code);
    QCOMPARE(groupRow.timeText, AirStrings::messageTimeText(came.time(), locale));
}

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 3): the caption of an album between two people with
 * no words says what the album holds, as its items do; a caption with words shows them.
 */
void TestChatTyping::aCaptionWithNoWordsSaysWhatItsAlbumHolds()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    Air::Album::Tag album;
    album.albumId = QByteArray::fromHex("0102030405060708");
    album.index = -1;
    album.count = 3;
    album.videos = 1;
    album.hasCaption = true;
    Message caption;
    caption.content = QStringLiteral("\u3164");
    caption.timestamp = QDateTime::currentDateTime();
    caption.wireId = Air::Album::makeTag(album);
    QVERIFY(Air::Album::readTag(caption.wireId, Air::Album::Where::Text));
    chatLog->onMessageReceived(personKey, caption);
    QCOMPARE(rowOf(source, AirSource::friendEntryId(personKey)).preview, AirStrings::albumText(3, 1));
    album.albumId = QByteArray::fromHex("1112131415161718");
    caption.content = QStringLiteral("The sea at dawn\n");
    caption.wireId = Air::Album::makeTag(album);
    chatLog->onMessageReceived(personKey, caption);
    QCOMPARE(rowOf(source, AirSource::friendEntryId(personKey)).preview,
             QStringLiteral("The sea at dawn"));
}

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): a draft with no words is none, as an empty one:
 * the line shows the last message. A draft with words shows them without what is no word at their
 * ends. A draft of a Hangul filler said "Draft:" and nothing more.
 */
void TestChatTyping::aDraftWithNoWordsIsNone()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    Message message;
    message.content = QStringLiteral("Salam");
    message.timestamp = QDateTime::currentDateTime();
    chatLog->onMessageReceived(personKey, message);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    const QString id = AirSource::friendEntryId(personKey);
    source.setDraft(id, QStringLiteral("\u3164 \u2800\n"));
    const Air::Entry none = rowOf(source, id);
    source.setDraft(id, QStringLiteral(" \u3164Hi\u2800 "));
    const Air::Entry draft = rowOf(source, id);
    source.setDraft(id, QString());
    QCOMPARE(none.preview, QStringLiteral("Salam"));
    QCOMPARE(none.previewStyle, Air::PreviewStyle::Message);
    QCOMPARE(draft.preview, QStringLiteral("Draft: Hi"));
    QCOMPARE(draft.previewStyle, Air::PreviewStyle::Draft);
}

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 7 and 8): when the only message of a person who
 * answered our request goes, the line says "no messages yet", as a hint, and the row says no time;
 * it keeps its place by when the chat was last active. It said that time, over no message.
 */
void TestChatTyping::aRowWithNoMessageToShowSaysNoTime()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    Message message;
    message.content = QStringLiteral("Salam");
    message.timestamp = QDateTime::currentDateTime().addSecs(-60);
    chatLog->onMessageReceived(personKey, message);
    const QDateTime kept = settings->getFriendActivity(personKey);
    const QDateTime chatted = QDateTime::currentDateTime().addSecs(-30);
    settings->setFriendActivity(personKey, chatted);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    // They answered: toxcore has seen them online. Never seen, they read as our request waiting.
    emit core.friendLastSeenChanged(personNumber, QDateTime::currentDateTime().addSecs(-60));
    const QString id = AirSource::friendEntryId(personKey);
    const Air::Entry before = rowOf(source, id);
    chatLog->hideItem(chatLog->getFirstIdx());
    const Air::Entry after = rowOf(source, id);
    settings->setFriendActivity(personKey, kept);
    QCOMPARE(before.preview, QStringLiteral("Salam"));
    QVERIFY(!before.timeText.isEmpty());
    QVERIFY(after.reach.kind != Air::Reach::Kind::Pending);
    QCOMPARE(after.preview, QStringLiteral("no messages yet"));
    QCOMPARE(after.previewStyle, Air::PreviewStyle::Hint);
    QCOMPARE(after.timeText, QString());
    QVERIFY(after.activity >= chatted.toMSecsSinceEpoch());
}

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 7 and 8): the row of our request still waiting for
 * an answer says "request sent", as a hint, and no time, as its line shows no message; it keeps its
 * place by when the chat was last active. It said that time.
 */
void TestChatTyping::aRequestStillWaitingSaysNoTime()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(core, *friendList, groupList);
    const QDateTime kept = settings->getFriendActivity(personKey);
    const QDateTime requested = QDateTime::currentDateTime().addSecs(-30);
    settings->setFriendActivity(personKey, requested);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    const Air::Entry row = rowOf(source, AirSource::friendEntryId(personKey));
    settings->setFriendActivity(personKey, kept);
    QVERIFY(row.reach.kind == Air::Reach::Kind::Pending);
    QCOMPARE(row.preview, QStringLiteral("request sent"));
    QCOMPARE(row.previewStyle, Air::PreviewStyle::Hint);
    QCOMPARE(row.timeText, QString());
    QVERIFY(row.activity >= requested.toMSecsSinceEpoch());
}

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rules 9, 10 and 12): the row of a person, of a group
 * and of Saved Messages whose last message is the caption of a photo: the glyph of a photo before
 * the words, after the name of the member in a group, and for a screen reader what it is before
 * them, as a label and what it labels.
 */
void TestChatTyping::theRowOfAPictureSaysWhatItIsAndItsCaption()
{
    Core& core = profile->getCore();
    const QDateTime when = QDateTime::currentDateTime().addSecs(-60);
    const QString words = QStringLiteral("The sea this morning");
    const QString spoken = QStringLiteral("Photo: ") + words;
    auto personLog = std::make_shared<SessionChatLog>(ChatLogIdx(2), core, *friendList, groupList);
    putPhotoWithWords(*personLog, 0, personKey, person->getDisplayedName(), false, when, words);
    const ToxPk memberKey(QByteArray(ToxPk::size, '\x4e'));
    auto groupLog = std::make_shared<SessionChatLog>(ChatLogIdx(2), core, *friendList, groupList);
    putPhotoWithWords(*groupLog, 0, memberKey, QStringLiteral("Guest"), false, when, words);
    auto notesLog = std::make_shared<SessionChatLog>(ChatLogIdx(2), core, *friendList, groupList);
    putPhotoWithWords(*notesLog, 0, core.getSelfPublicKey(), QStringLiteral("Desk"), true, when,
                      QStringLiteral("Text"));
    const GroupId groupId(QByteArray(GroupId::size, 'i'));
    Group* const group = groupList.addGroup(core, 9, groupId, QStringLiteral("Family"), false,
                                            QStringLiteral("Desk"), *friendList);
    QVERIFY(group);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, personLog);
    source.watchGroup(*group, groupLog);
    source.watchNotes(*notesLog);
    const Air::Entry personRow = rowOf(source, AirSource::friendEntryId(personKey));
    const Air::Entry groupRow = rowOf(source, AirSource::groupEntryId(groupId));
    const Air::Entry savedRow = rowOf(source, AirSource::savedEntryId());
    groupList.removeGroup(groupId, true);

    QCOMPARE(personRow.previewStyle, Air::PreviewStyle::Message);
    QCOMPARE(personRow.previewGlyph, QStringLiteral("image"));
    QCOMPARE(personRow.preview, words);
    QCOMPARE(personRow.glyphAt, 0);
    QCOMPARE(personRow.previewSpoken, spoken);
    QVERIFY2(AirStrings::spokenRow(personRow).contains(spoken),
             qPrintable(AirStrings::spokenRow(personRow)));
    const QString named =
        AirStrings::groupRowWords(words, QStringLiteral("Guest"), memberKey.toString());
    QCOMPARE(groupRow.previewGlyph, QStringLiteral("image"));
    QCOMPARE(groupRow.preview, named);
    QCOMPARE(groupRow.glyphAt, named.size() - words.size());
    QCOMPARE(groupRow.previewSpoken,
             AirStrings::groupRowWords(spoken, QStringLiteral("Guest"), memberKey.toString()));
    QCOMPARE(savedRow.previewGlyph, QStringLiteral("image"));
    QCOMPARE(savedRow.preview, QStringLiteral("Text"));
    QCOMPARE(savedRow.previewSpoken, QStringLiteral("Photo: Text"));
}

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): a draft over a photo and its caption, and the
 * person typing, have no glyph and are heard as they read.
 */
void TestChatTyping::aDraftOrTypingOverAPictureHasNoGlyph()
{
    Core& core = profile->getCore();
    auto chatLog = std::make_shared<SessionChatLog>(ChatLogIdx(2), core, *friendList, groupList);
    putPhotoWithWords(*chatLog, 0, personKey, person->getDisplayedName(), false,
                      QDateTime::currentDateTime().addSecs(-60),
                      QStringLiteral("The sea this morning"));
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    const QString id = AirSource::friendEntryId(personKey);
    source.setDraft(id, QStringLiteral("Hi"));
    const Air::Entry draft = rowOf(source, id);
    source.setDraft(id, QString());
    emit core.selfLinkChanged(Air::toxConnectionUdp);
    emit core.friendLinkChanged(personNumber, Air::toxConnectionUdp);
    source.setTyping(personKey, true);
    const Air::Entry typing = rowOf(source, id);
    source.setTyping(personKey, false);
    QCOMPARE(draft.previewStyle, Air::PreviewStyle::Draft);
    QCOMPARE(draft.previewGlyph, QString());
    QCOMPARE(draft.previewSpoken, QString());
    QCOMPARE(typing.previewStyle, Air::PreviewStyle::Typing);
    QCOMPARE(typing.previewGlyph, QString());
    QCOMPARE(typing.previewSpoken, QString());
}

/**
 * KHANDAQ (inbox #256): a row whose glyph, the place of its glyph or what is heard of it changed is
 * another row, which the list draws and tells anew.
 */
void TestChatTyping::aRowWhoseGlyphChangedIsAnotherRow()
{
    Air::Entry row;
    row.id = AirSource::friendEntryId(personKey);
    row.preview = QStringLiteral("The sea this morning");
    Air::Entry glyph = row;
    glyph.previewGlyph = QStringLiteral("image");
    Air::Entry place = glyph;
    place.glyphAt = 3;
    Air::Entry heard = glyph;
    heard.previewSpoken = QStringLiteral("Photo: The sea this morning");
    QVERIFY(row == Air::Entry(row));
    QVERIFY(!(row == glyph));
    QVERIFY(!(glyph == place));
    QVERIFY(!(glyph == heard));
}

/**
 * KHANDAQ (inbox #256): the row of a long chat whose last message is an item of an album reads only
 * the messages the history keeps in memory, the last 100 (AirSource), never one before them, which
 * would be read from the disk.
 */
void TestChatTyping::theRowReadsNoMessageBeforeItsWindow()
{
    Core& core = profile->getCore();
    const size_t count = 150;
    const size_t window = 100;
    auto chatLog = std::make_shared<CountingLog>(ChatLogIdx(count), core, *friendList, groupList);
    const QDateTime when = QDateTime::currentDateTime().addSecs(-3600);
    // Albums of two photos, one after another.
    for (size_t place = 0; place < count; ++place) {
        Air::Album::Tag tag;
        tag.albumId = QByteArray(Air::Album::albumIdBytes, static_cast<char>(1 + place / 2));
        tag.index = static_cast<int>(place % 2);
        tag.count = 2;
        ToxFile photo(static_cast<uint32_t>(place), 0, QStringLiteral("photo_%1.jpg").arg(place),
                      QString(), 64000, ToxFile::RECEIVING);
        photo.resumeFileId = Air::Album::makeTag(tag);
        photo.status = ToxFile::INITIALIZING;
        chatLog->insertFileAtIdx(ChatLogIdx(place), personKey, person->getDisplayedName(),
                                 ChatLogFile{when.addSecs(static_cast<qint64>(place)), photo,
                                             Air::EntryMarks()});
    }
    chatLog->windowStart = ChatLogIdx(count - window);
    AirSource source(core, *profile, *settings, *friendList, groupList);
    source.watchFriend(*person, chatLog);
    const Air::Entry row = rowOf(source, AirSource::friendEntryId(personKey));
    QCOMPARE(row.preview, AirStrings::albumText(2, 0));
    QCOMPARE(chatLog->below, 0);
}

#include "chattyping_test.moc"
