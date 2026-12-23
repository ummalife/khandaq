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

#include "src/persistence/history.h"
#include "src/core/groupid.h"
#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airchatfiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/chathistory.h"
#include "src/model/systemmessage.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/settings.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDateTime>
#include <QDir>
#include <QTemporaryDir>
#include <QTemporaryFile>
#include <QtTest/QtTest>

#include <memory>

namespace {
const GroupId family{QByteArray(GroupId::size, 'g')};
const ToxPk maryam{QByteArray(ToxPk::size, 'm')};
const ToxPk self{QByteArray(ToxPk::size, 's')};
const QByteArray fileId{"0123456789abcdef0123456789abcdef"};
const QString filePath{QStringLiteral("/files/photo.jpg")};

/** KHANDAQ (inbox #137, 04.12.2026): our key in the group, which the marks of ours keep. */
const ToxPk groupSelf{QByteArray(ToxPk::size, 'k')};

/** KHANDAQ (inbox #137, 04.12.2026): a first-hand mark, ours or one that came live. */
History::FirstHandMark firstHand(bool own, const ToxPk& author, const QByteArray& messageId)
{
    History::FirstHandMark mark;
    mark.own = own;
    mark.author = author;
    mark.messageId = messageId;
    return mark;
}

/** KHANDAQ (inbox #137, 04.12.2026): the id a group gives a text, as Air::groupWireId holds it. */
QByteArray textId(char last)
{
    return QByteArray("\x0A\x0B\x0C", 3) + last;
}

/** KHANDAQ (inbox #137, 04.12.2026): how many first-hand marks the database keeps. */
int marksKept(RawDatabase& db)
{
    int rows = -1;
    db.execNow(RawDatabase::Query(QStringLiteral("SELECT COUNT(*) FROM first_hand_marks;"),
                                  [&rows](const QVector<QVariant>& row) {
                                      rows = row[0].toInt();
                                  }));
    return rows;
}

/** KHANDAQ (inbox #137, 04.12.2026): the words or the file name of each row, in order. */
QStringList contents(const QVector<History::FirstHandRow>& rows)
{
    QStringList out;
    for (const History::FirstHandRow& row : rows) {
        out << (row.file ? row.fileName : row.text);
    }
    return out;
}

class SilentMessageBoxes : public IMessageBoxManager
{
public:
    ~SilentMessageBoxes() override = default;
    void showInfo(const QString& title, const QString& msg) override
    {
        std::ignore = title;
        std::ignore = msg;
    }
    void showWarning(const QString& title, const QString& msg) override
    {
        std::ignore = title;
        std::ignore = msg;
    }
    void showError(const QString& title, const QString& msg) override
    {
        std::ignore = title;
        std::ignore = msg;
    }
    bool askQuestion(const QString& title, const QString& msg, bool defaultAns = false,
                     bool warning = true, bool yesno = true) override
    {
        std::ignore = title;
        std::ignore = msg;
        std::ignore = warning;
        std::ignore = yesno;
        return defaultAns;
    }
    bool askQuestion(const QString& title, const QString& msg, const QString& button1,
                     const QString& button2, bool defaultAns = false, bool warning = true) override
    {
        std::ignore = title;
        std::ignore = msg;
        std::ignore = button1;
        std::ignore = button2;
        std::ignore = warning;
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo& file) override
    {
        std::ignore = file;
    }
};
} // namespace

/**
 * The files of a group in the history, on a real database: what a later start reads of them.
 */
class TestHistory : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();
    void aGroupFileFromAMemberIsStoredAsReceived();
    void aGroupFileWeSendIsStoredAsSent();
    void aFileThatEndsBeforeItsRowIsInKeepsItsEnd();
    void textsBetweenTwoPeopleKeepTheirMsgV3Ids();
    void aTextOfAPersonKeepsWhenItSaysItWasSent();
    void aFileOfAMemberKeepsWhenItSaysItWasSentAndStandsWhereItCame();
    void theRowOfACallKeepsWhoCalledAfterARestart();
    void aReadReceiptFindsOnlyOurOwnMessage();
    void theNewestMessageOfThePersonIsWhatWeSaw();
    void anAcceptedFileOfThePersonIsKeptAsInterrupted();
    void aFileThatGoesOnAfterARestartEndsInItsRow();
    void aFileOfThePersonThatEndedCancelledIsRefusedAfterARestart();
    void anInterruptedFileKeepsWhatTellsItsPartAfterARestart();
    void anInterruptedFileKeepsThatThePersonChoseItsPlaceAfterARestart();
    void aLaterFileOfAPersonThatGoesToThePathIsKnown();
    void aFileOfOursKeepsWhatItWasWhenItWentAfterARestart();
    void aFileWeSentTheGroupIsFoundAfterARestart();
    void aFileAMemberSentTheGroupIsKnownByItsIdAfterARestart();
    void aRelayedGroupTextIsKnownByItsAuthorAndWords();
    void entriesKeptWithoutANameTakeTheNameTheGroupGivesTheirAuthor();
    void whereAnAuthorLastWroteIsKnownByTheirKey();
    void theAuthorsOfAChatAreThoseItKeepsATextOrAFileOf();
    void aDeletionInAGroupIsKeptAfterARestart();
    void anOldDeletionIsDroppedAtTheNextStart();
    void aDeletedMessageIsKeptForItsRepliesAfterARestart();
    void aChatKeepsItsNewestDeletedMessagesHoweverOld();
    void aFileNotLoadedIsErasedForItsSenderOnly();
    void anEndTellsWhatTheHistoryStillKeptOnce();
    void aCopyMadeToSendIsKeptByTheOtherMessagesOfItsPath();
    void theTextsOfAnAuthorThatHaveWordsComeNewestFirst();
    void theLedgerFindsWhatWeSentByItsGroupAndId();
    void theLedgerKeepsTheNewestTextsOfAGroup();
    void theLedgerKeepsTheGroupsWrittenToLast();
    void theLedgerAndOurKeysOutliveALeaveTheChatAndAnErase();
    void aGroupKeepsItsNewestKeysAfterARestart();
    void aFillLeavesWhatTheLedgerHasAndEndsWithTheKey();
    void ourTextsWithTheseWordsComeNewestFirst();
    void clearingAChatLeavesNothingOfItAndTheOthersAsTheyAre();
    void aFileThatEndsAfterItsChatWasClearedEndsNoOtherFile();
    void erasedSystemMessagesGoAtTheNextStart();
    void theFilesOfAChatComeNewestFirstAndOnce();
    void theRowsKeptFirstHandComeNewestCutOldestFirst();
    void aRowWithoutAMarkIsNeverServed();
    void aMarkGoesWithItsRowAndANumberGivenAgainHasNone();
    void ourTextsThatWaitedAreMarkedByTheirWordsAndTime();
    void theFirstRunThatKeptMarksIsKeptAndAnEraseStartsItAgain();
    void aGroupThatGoesTakesTheFilesTheAppHoldsForIt();
    void theWidgetTakesTheFilesOfAGroupItDeletes();
    void aContactThatGoesTakesWhatCameOfItsFiles();
    void theWidgetTakesTheFilesOfAContactItRemovesWithItsHistory();
    void whatShowsAFileThatGoesLetsGoOfItFirst();
    void theWidgetLetsEveryChatTakeItsFilesAndLetsGoOfThem();

private:
    /** The one file of the chat, as a later start reads it. */
    ToxFile storedFile(const ChatId& chat = family);
    /** A later start of the app: a history of its own on the same database. */
    void restart();
    /** Lets the history learn the row of what it put in (History::onFileInserted). */
    void letRowsIn();

    SilentMessageBoxes messageBoxes;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<QTemporaryFile> file;
    std::shared_ptr<RawDatabase> database;
    std::shared_ptr<History> history;
};

void TestHistory::initTestCase()
{
    // As Nexus does at start: the rows the database put in reach the history through a queue.
    qRegisterMetaType<RowId>("RowId");
    settings.reset(new Settings(messageBoxes));
    settings->setEnableLogging(true);
}

void TestHistory::init()
{
    file.reset(new QTemporaryFile());
    QVERIFY(file->open());
    file->close();
    database = std::make_shared<RawDatabase>(file->fileName(), QString(), QByteArray());
    history = std::make_shared<History>(database, *settings, messageBoxes);
    QVERIFY(history->isValid());
}

void TestHistory::cleanup()
{
    history.reset();
    database.reset();
    file.reset();
}

void TestHistory::cleanupTestCase()
{
    settings.reset();
}

ToxFile TestHistory::storedFile(const ChatId& chat)
{
    const auto messages = history->getMessagesForChat(chat, 0, 1);
    if (messages.size() != 1
        || messages.first().content.getType() != HistMessageContentType::file) {
        return ToxFile();
    }
    return messages.first().content.asFile();
}

void TestHistory::letRowsIn()
{
    history->sync();
    QCoreApplication::processEvents();
}

void TestHistory::restart()
{
    history->sync();
    history.reset();
    database = std::make_shared<RawDatabase>(file->fileName(), QString(), QByteArray());
    history = std::make_shared<History>(database, *settings, messageBoxes);
    QVERIFY(history->isValid());
}

/**
 * @brief 0.2.56: a file a member sent the group is stored as received, so that a later start shows
 * it as one that came, not as one of ours that did not go. Its sender is the member, never the
 * chat, which told the direction for a file from a person only.
 */
void TestHistory::aGroupFileFromAMemberIsStoredAsReceived()
{
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));

    QTRY_COMPARE(storedFile().status, ToxFile::FINISHED);
    QCOMPARE(storedFile().direction, ToxFile::RECEIVING);
    QCOMPARE(storedFile().fileName, QStringLiteral("photo.jpg"));
}

/**
 * @brief A file we send the group stays ours.
 */
void TestHistory::aGroupFileWeSendIsStoredAsSent()
{
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, self,
                               QDateTime::currentDateTime(), QStringLiteral("Me"),
                               ToxFile::SENDING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));

    QTRY_COMPARE(storedFile().status, ToxFile::FINISHED);
    QCOMPARE(storedFile().direction, ToxFile::SENDING);
}

/**
 * @brief 0.2.56: a group file that arrives whole ends at once (Widget::dispatchGroupFileToChatLog),
 * before the database has put its row in. The end waits for the row instead of being forgotten,
 * which left the file at the state a row begins with (cancelled) for every later start.
 */
void TestHistory::aFileThatEndsBeforeItsRowIsInKeepsItsEnd()
{
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));

    QTRY_COMPARE(storedFile().status, ToxFile::FINISHED);
    QCOMPARE(storedFile().filePath, filePath);
    QCOMPARE(storedFile().direction, ToxFile::RECEIVING);
}

/**
 * @brief KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): a text of a person keeps when
 * its trailer says it was sent (schema 21), and the moment it is shown by is that, never after it
 * came; one without, and ours, keep none and are shown by when they came or went.
 */
void TestHistory::aTextOfAPersonKeepsWhenItSaysItWasSent()
{
    const QDateTime written = QDateTime::fromMSecsSinceEpoch(1797261540000);
    const QDateTime came = written.addSecs(71 * 60);
    history->addNewMessage(maryam, QStringLiteral("Salam"), maryam, came, true, ExtensionSet(),
                           QStringLiteral("Maryam"), {}, QByteArray(32, '\x01'),
                           History::FirstHandMark(), written);
    history->addNewMessage(maryam, QStringLiteral("plain"), maryam, came.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    history->addNewMessage(maryam, QStringLiteral("Wa alaykum"), self, came.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Me"), {}, QByteArray(32, '\x02'));

    const auto messages = history->getMessagesForChat(maryam, 0, 3);
    QCOMPARE(messages.size(), 3);
    QCOMPARE(messages[0].sentAt, written);
    QCOMPARE(messages[0].timestamp, came);
    QVERIFY(!messages[1].sentAt.isValid());
    QVERIFY(!messages[2].sentAt.isValid());
    Message message;
    message.timestamp = messages[0].timestamp;
    message.sentAt = messages[0].sentAt;
    QCOMPARE(shownTime(message), written);
    message.sentAt = came.addSecs(600);
    QCOMPARE(shownTime(message), came);
}

/**
 * @brief KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a member of a group keeps when
 * its first packet says it was sent (schema 22) while its row stands at when it came: a later start
 * reads it back, its line in Attachments says it, a reply that names it by that time finds it among
 * the rows not loaded, and the history of the group passes it on with it. One without (an older
 * sender, a file kept before) keeps none and is shown by when it came; ours keeps none.
 */
void TestHistory::aFileOfAMemberKeepsWhenItSaysItWasSentAndStandsWhereItCame()
{
    const QDateTime sent = QDateTime::fromMSecsSinceEpoch(1797327000000);
    const QDateTime came = sent.addSecs(71 * 60);
    const QString maryamName = QStringLiteral("Maryam");
    history->addNewFileMessage(family, fileId, QStringLiteral("voice.opus"), filePath, 6, maryam,
                               came, maryamName, ToxFile::RECEIVING, ToxFile::Stamp(), false, sent);
    const QByteArray olderId{"fedcba9876543210fedcba9876543210"};
    history->addNewFileMessage(family, olderId, QStringLiteral("old.pdf"),
                               QStringLiteral("/files/old.pdf"), 9, maryam, came.addSecs(1),
                               maryamName, ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    history->markFirstHandFile(family, ToxFile::RECEIVING, firstHand(false, maryam, fileId));
    restart();

    const auto rows = history->getMessagesForChat(family, 0, 2);
    QCOMPARE(rows.size(), 2);
    QCOMPARE(rows[0].timestamp, came);
    const ToxFile voice = rows[0].content.asFile();
    QCOMPARE(voice.sentTime, sent);
    QCOMPARE(shownTime(ChatLogFile{rows[0].timestamp, voice, Air::EntryMarks()}), sent);
    QVERIFY(!rows[1].content.asFile().sentTime.isValid());
    QCOMPARE(shownTime(ChatLogFile{rows[1].timestamp, rows[1].content.asFile(), Air::EntryMarks()}),
             came.addSecs(1));

    // Its line in Attachments says when it was sent, and stands where it came.
    const QVector<Air::Attachment> lines =
        history->getAttachments(family, Air::AttachmentPlace(), 10, true);
    QCOMPARE(lines.size(), 2);
    QCOMPARE(lines.last().timeMs, came.toMSecsSinceEpoch());
    QCOMPARE(lines.last().shownMs, sent.toMSecsSinceEpoch());
    QCOMPARE(lines.first().shownMs, lines.first().timeMs);

    // The head of a reply names it by when it was sent: found there among the rows not loaded,
    // and not by when it came.
    const auto near = history->getEntriesForChatDated(family, sent.addSecs(-5), sent.addSecs(5), 2);
    QCOMPARE(near.size(), 1);
    QCOMPARE(near[0].fileId, fileId);
    QCOMPARE(near[0].fileSentAt, sent);
    QCOMPARE(near[0].timestamp, came);
    QVERIFY(history->getEntriesForChatDated(family, came.addSecs(-5), came.addSecs(-1), 2).isEmpty());

    // Passed on to a new member with when it was sent.
    const auto served = history->firstHandRows(family, came.addSecs(-1).toMSecsSinceEpoch(),
                                               came.addSecs(10).toMSecsSinceEpoch(), 0);
    QCOMPARE(served.size(), 1);
    QCOMPARE(served[0].timeMs, sent.toMSecsSinceEpoch());
}

/**
 * @brief KHANDAQ (0.2.57): a text between two people keeps the msgV3 id it went or came with
 * (schema 13); one without, from 0.2.56 or an old client, keeps none.
 */
void TestHistory::textsBetweenTwoPeopleKeepTheirMsgV3Ids()
{
    const QByteArray theirs(32, '\x01');
    const QByteArray ours(32, '\x02');
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewMessage(maryam, QStringLiteral("Salam"), maryam, start, true, ExtensionSet(),
                           QStringLiteral("Maryam"), {}, theirs);
    history->addNewMessage(maryam, QStringLiteral("plain"), maryam, start.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    history->addNewMessage(maryam, QStringLiteral("Wa alaykum"), self, start.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Me"), {}, ours);

    const auto messages = history->getMessagesForChat(maryam, 0, 3);
    QCOMPARE(messages.size(), 3);
    QCOMPARE(messages[0].msgV3Id, theirs);
    QVERIFY(messages[1].msgV3Id.isEmpty());
    QCOMPARE(messages[2].msgV3Id, ours);

    // A text that comes again is known by its author and id, in that chat only.
    QVERIFY(history->hasText(maryam, maryam, theirs));
    QVERIFY(!history->hasText(maryam, self, theirs));
    QVERIFY(!history->hasText(maryam, maryam, ours));
    QVERIFY(!history->hasText(maryam, maryam, QByteArray()));
    QVERIFY(!history->hasText(ToxPk(QByteArray(ToxPk::size, 'o')), maryam, theirs));
}

/**
 * @brief KHANDAQ (01.12.2026, #102): the rows of calls are read as they were written, who called an
 * answered one among them; one of a build before 0.2.99 does not say, as before.
 */
void TestHistory::theRowOfACallKeepsWhoCalledAfterARestart()
{
    const QString name = QStringLiteral("Maryam");
    const QString length = QStringLiteral("Call duration: 47s");
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    QVector<SystemMessage> rows;
    QVector<Air::Caller> callers;
    const auto add = [&](SystemMessageType type, const SystemMessage::Args& args,
                         Air::Caller caller) {
        SystemMessage row;
        row.messageType = type;
        row.timestamp = start.addSecs(rows.size());
        row.args = args;
        rows.append(row);
        callers.append(caller);
        history->addNewSystemMessage(maryam, row);
    };
    const SystemMessage::Args older = {name, length, QString(), QString()};
    add(SystemMessageType::callEnd, Air::answeredCallArgs(name, 47, length, Air::Caller::Us),
        Air::Caller::Us);
    add(SystemMessageType::unexpectedCallEnd,
        Air::answeredCallArgs(name, 47, length, Air::Caller::Them), Air::Caller::Them);
    add(SystemMessageType::callEnd, older, Air::Caller::Unknown);
    add(SystemMessageType::outgoingCall, Air::unansweredCallArgs(name), Air::Caller::Us);
    add(SystemMessageType::incomingCall, Air::unansweredCallArgs(name), Air::Caller::Them);
    restart();

    const auto messages = history->getMessagesForChat(maryam, 0, static_cast<size_t>(rows.size()));
    QCOMPARE(messages.size(), rows.size());
    for (int i = 0; i < rows.size(); ++i) {
        QCOMPARE(messages[i].content.getType(), HistMessageContentType::system);
        const SystemMessage& read = messages[i].content.asSystemMessage();
        QCOMPARE(read.messageType, rows.at(i).messageType);
        QCOMPARE(read.timestamp, rows.at(i).timestamp);
        QVERIFY(read.args == rows.at(i).args);
        Air::CallEntry entry;
        QVERIFY(Air::callEntryOf(read, &entry));
        QCOMPARE(entry.caller, callers.at(i));
    }
}

/**
 * @brief A read receipt names one of our texts by its id or one of our files by its file id: the
 * time it has in the conversation. One of theirs, or of another chat, names nothing.
 */
void TestHistory::aReadReceiptFindsOnlyOurOwnMessage()
{
    const QByteArray theirs(32, '\x01');
    const QByteArray ours(32, '\x02');
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000123);
    history->addNewMessage(maryam, QStringLiteral("Salam"), maryam, start, true, ExtensionSet(),
                           QStringLiteral("Maryam"), {}, theirs);
    history->addNewMessage(maryam, QStringLiteral("Wa alaykum"), self, start.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Me"), {}, ours);
    const QByteArray ourFile = QByteArray(32, 'F');
    history->addNewFileMessage(maryam, ourFile, QStringLiteral("plan.pdf"), filePath, 10, self,
                               start.addSecs(3), QStringLiteral("Me"), ToxFile::SENDING);
    history->addNewFileMessage(maryam, fileId, QStringLiteral("photo.jpg"), filePath, 10, maryam,
                               start.addSecs(4), QStringLiteral("Maryam"), ToxFile::RECEIVING);
    letRowsIn();

    Air::SeenAnchor anchor;
    anchor.anchor = Air::MessageEffect::Anchor::Text;
    anchor.id = ours;
    QCOMPARE(history->ownItemTime(maryam, self, anchor), start.addSecs(2).toMSecsSinceEpoch());
    anchor.id = theirs;
    QCOMPARE(history->ownItemTime(maryam, self, anchor), qint64{-1});
    anchor.id = QByteArray(32, '\x7F');
    QCOMPARE(history->ownItemTime(maryam, self, anchor), qint64{-1});
    anchor.id = ours;
    QCOMPARE(history->ownItemTime(ToxPk(QByteArray(ToxPk::size, 'o')), self, anchor), qint64{-1});

    anchor.anchor = Air::MessageEffect::Anchor::File;
    anchor.id = ourFile;
    QCOMPARE(history->ownItemTime(maryam, self, anchor), start.addSecs(3).toMSecsSinceEpoch());
    anchor.id = fileId;
    QCOMPARE(history->ownItemTime(maryam, self, anchor), qint64{-1});
    // A text id is no file id.
    anchor.id = ours;
    QCOMPARE(history->ownItemTime(maryam, self, anchor), qint64{-1});
}

/**
 * @brief What a read receipt we send names: the newest text of the person that has a msgV3 id, or
 * the newest file they sent, whichever came last; never ours, and never one they deleted.
 */
void TestHistory::theNewestMessageOfThePersonIsWhatWeSaw()
{
    QVERIFY(history->newestIncomingAnchor(maryam, self).isEmpty());

    const QByteArray first(32, '\x01');
    const QByteArray later(32, '\x03');
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewMessage(maryam, QStringLiteral("Salam"), maryam, start, true, ExtensionSet(),
                           QStringLiteral("Maryam"), {}, first);
    // From an old client: no id, so no receipt can name it.
    history->addNewMessage(maryam, QStringLiteral("plain"), maryam, start.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    history->addNewMessage(maryam, QStringLiteral("ours"), self, start.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Me"), {}, QByteArray(32, '\x02'));

    Air::SeenAnchor anchor = history->newestIncomingAnchor(maryam, self);
    QCOMPARE(anchor.anchor, Air::MessageEffect::Anchor::Text);
    QCOMPARE(anchor.id, first);
    QCOMPARE(anchor.timeMs, start.toMSecsSinceEpoch());

    history->addNewFileMessage(maryam, fileId, QStringLiteral("photo.jpg"), filePath, 10, maryam,
                               start.addSecs(3), QStringLiteral("Maryam"), ToxFile::RECEIVING);
    history->addNewFileMessage(maryam, QByteArray(32, 'F'), QStringLiteral("plan.pdf"), filePath,
                               10, self, start.addSecs(4), QStringLiteral("Me"), ToxFile::SENDING);
    letRowsIn();
    anchor = history->newestIncomingAnchor(maryam, self);
    QCOMPARE(anchor.anchor, Air::MessageEffect::Anchor::File);
    QCOMPARE(anchor.id, fileId);
    QCOMPARE(anchor.timeMs, start.addSecs(3).toMSecsSinceEpoch());

    history->addNewMessage(maryam, QStringLiteral("later"), maryam, start.addSecs(5), true,
                           ExtensionSet(), QStringLiteral("Maryam"), {}, later);
    QCOMPARE(history->newestIncomingAnchor(maryam, self).id, later);

    // Deleted by her: the one before it again.
    history->setMessageText(maryam, maryam, start.addSecs(5), QStringLiteral("later"), QString());
    QCOMPARE(history->newestIncomingAnchor(maryam, self).id, fileId);
    history->eraseFileEntry(maryam, fileId);
    QCOMPARE(history->newestIncomingAnchor(maryam, self).id, first);

    // Another chat has none of it.
    QVERIFY(history->newestIncomingAnchor(ToxPk(QByteArray(ToxPk::size, 'o')), self).isEmpty());
}

/**
 * @brief KHANDAQ (0.2.57): a file of the person, once accepted, is kept as interrupted with the
 * path it goes to, until its end writes the row again: a restart in the middle of it knows what
 * came.
 */
void TestHistory::anAcceptedFileOfThePersonIsKeptAsInterrupted()
{
    history->addNewFileMessage(maryam, fileId, QStringLiteral("video.mp4"), QString(), 5000, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    history->setFileUnderway(maryam, fileId, filePath);
    history->sync();
    QCOMPARE(storedFile(maryam).status, ToxFile::BROKEN);
    QCOMPARE(storedFile(maryam).filePath, filePath);
    QCOMPARE(storedFile(maryam).resumeFileId, fileId);

    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    history->sync();
    QCOMPARE(storedFile(maryam).status, ToxFile::FINISHED);

    // The same id in another chat is another file.
    const ToxPk other{QByteArray(ToxPk::size, 'o')};
    history->addNewFileMessage(other, fileId, QStringLiteral("video.mp4"), QString(), 5000, other,
                               QDateTime::currentDateTime(), QStringLiteral("Omar"),
                               ToxFile::RECEIVING);
    history->setFileUnderway(maryam, fileId, QStringLiteral("/files/elsewhere.mp4"));
    history->sync();
    QCOMPARE(storedFile(other).status, ToxFile::CANCELED);
    QCOMPARE(storedFile(other).filePath, QString());
}

/**
 * @brief KHANDAQ (0.2.57): after a restart, a file offered again with the id of its row goes on in
 * that row: its end writes it, and no row is added. Its hash may not be known.
 */
void TestHistory::aFileThatGoesOnAfterARestartEndsInItsRow()
{
    history->addNewFileMessage(maryam, fileId, QStringLiteral("video.mp4"), QString(), 5000, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    history->setFileUnderway(maryam, fileId, filePath);
    letRowsIn();
    restart();
    QCOMPARE(storedFile(maryam).status, ToxFile::BROKEN);

    // Without the row again, its end has nowhere to go.
    history->setFileFinished(fileId, true, filePath, QByteArray());
    history->sync();
    QCOMPARE(storedFile(maryam).status, ToxFile::BROKEN);

    restart();
    history->reopenFileMessage(maryam, fileId, ToxFile::SENDING);
    history->reopenFileMessage(maryam, fileId, ToxFile::RECEIVING);
    history->setFileFinished(fileId, true, filePath, QByteArray());
    history->sync();
    QCOMPARE(storedFile(maryam).status, ToxFile::FINISHED);
    QCOMPARE(storedFile(maryam).filePath, filePath);
    QCOMPARE(history->getNumMessagesForChat(maryam), size_t{1});
}

/**
 * @brief KHANDAQ (0.2.57): a file of the person whose row ended cancelled counts as one they
 * refused after a restart: the row does not say who stopped it, so an offer of it again waits for
 * their tap (ToxFile::refusedHere). One that was interrupted, and one of ours, are none.
 */
void TestHistory::aFileOfThePersonThatEndedCancelledIsRefusedAfterARestart()
{
    history->addNewFileMessage(maryam, fileId, QStringLiteral("video.mp4"), QString(), 5000, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    const ToxPk omar{QByteArray(ToxPk::size, 'o')};
    const QByteArray cutId{"fedcba9876543210fedcba9876543210"};
    history->addNewFileMessage(omar, cutId, QStringLiteral("talk.mkv"), QString(), 5000, omar,
                               QDateTime::currentDateTime(), QStringLiteral("Omar"),
                               ToxFile::RECEIVING);
    history->setFileUnderway(omar, cutId, filePath);
    const ToxPk yusuf{QByteArray(ToxPk::size, 'y')};
    const QByteArray oursId{"00112233445566778899aabbccddeeff"};
    history->addNewFileMessage(yusuf, oursId, QStringLiteral("notes.zip"), filePath, 5000, self,
                               QDateTime::currentDateTime(), QStringLiteral("Me"),
                               ToxFile::SENDING);
    letRowsIn();
    history->setFileFinished(fileId, false, QString(), QByteArray());
    history->setFileFinished(oursId, false, filePath, QByteArray());
    restart();

    QCOMPARE(storedFile(maryam).status, ToxFile::CANCELED);
    QVERIFY(storedFile(maryam).refusedHere);
    QCOMPARE(storedFile(omar).status, ToxFile::BROKEN);
    QVERIFY(!storedFile(omar).refusedHere);
    QCOMPARE(storedFile(yusuf).status, ToxFile::CANCELED);
    QVERIFY(!storedFile(yusuf).refusedHere);
}

/**
 * @brief KHANDAQ (0.2.57): an interrupted file of the person keeps what tells the part it left
 * (ToxFile::Stamp) for a later start, as it changes; once it ends, its hash takes that place and
 * nothing of it is read as a stamp.
 */
void TestHistory::anInterruptedFileKeepsWhatTellsItsPartAfterARestart()
{
    history->addNewFileMessage(maryam, fileId, QStringLiteral("video.mp4"), QString(), 5000, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    ToxFile::Stamp made;
    made.bornMs = 1700000000123;
    history->setFileUnderway(maryam, fileId, filePath, made);
    letRowsIn();
    restart();
    QCOMPARE(storedFile(maryam).status, ToxFile::BROKEN);
    QCOMPARE(storedFile(maryam).stamp, made);

    ToxFile::Stamp cut = made;
    cut.bytes = 2500;
    cut.modifiedMs = 1700000004567;
    history->setFileUnderway(maryam, fileId, filePath, cut);
    restart();
    QCOMPARE(storedFile(maryam).stamp, cut);

    history->reopenFileMessage(maryam, fileId, ToxFile::RECEIVING);
    history->setFileFinished(fileId, true, filePath, QByteArray(32, '\x5c'));
    restart();
    QCOMPARE(storedFile(maryam).status, ToxFile::FINISHED);
    QCOMPARE(storedFile(maryam).stamp, ToxFile::Stamp());
}

/**
 * @brief KHANDAQ (15.12.2026): an interrupted file the person put where they chose (Save as) keeps
 * that with what tells its part, after a restart too; one the app placed does not.
 */
void TestHistory::anInterruptedFileKeepsThatThePersonChoseItsPlaceAfterARestart()
{
    history->addNewFileMessage(maryam, fileId, QStringLiteral("video.mp4"), QString(), 5000, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    ToxFile::Stamp cut;
    cut.bornMs = 1700000000123;
    cut.bytes = 2500;
    cut.modifiedMs = 1700000004567;
    history->setFileUnderway(maryam, fileId, filePath, cut, true);
    letRowsIn();
    restart();
    QCOMPARE(storedFile(maryam).status, ToxFile::BROKEN);
    QCOMPARE(storedFile(maryam).stamp, cut);
    QVERIFY(storedFile(maryam).placeChosen);

    history->setFileUnderway(maryam, fileId, filePath, cut);
    restart();
    QCOMPARE(storedFile(maryam).stamp, cut);
    QVERIFY(!storedFile(maryam).placeChosen);
}

/**
 * @brief KHANDAQ (0.2.57): a file of a person that came after another goes to that one's path too:
 * what is there may be the later one. One that came before, one of ours, or another path is none.
 */
void TestHistory::aLaterFileOfAPersonThatGoesToThePathIsKnown()
{
    history->addNewFileMessage(maryam, fileId, QStringLiteral("photo.jpg"), QString(), 5000, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    history->setFileUnderway(maryam, fileId, filePath);
    const ToxPk omar{QByteArray(ToxPk::size, 'o')};
    const QByteArray laterId{"fedcba9876543210fedcba9876543210"};
    history->addNewFileMessage(omar, laterId, QStringLiteral("photo.jpg"), QString(), 7000, omar,
                               QDateTime::currentDateTime(), QStringLiteral("Omar"),
                               ToxFile::RECEIVING);
    history->setFileUnderway(omar, laterId, filePath);
    const ToxPk yusuf{QByteArray(ToxPk::size, 'y')};
    history->addNewFileMessage(yusuf, QByteArray("00112233445566778899aabbccddeeff"),
                               QStringLiteral("photo.jpg"), filePath, 9000, self,
                               QDateTime::currentDateTime(), QStringLiteral("Me"),
                               ToxFile::SENDING);
    letRowsIn();

    QVERIFY(history->laterFileGoesTo(maryam, fileId, filePath));
    QVERIFY(!history->laterFileGoesTo(omar, laterId, filePath));
    QVERIFY(!history->laterFileGoesTo(maryam, fileId, QStringLiteral("/files/other.jpg")));
    QVERIFY(!history->laterFileGoesTo(maryam, laterId, filePath));
}

/**
 * @brief KHANDAQ (0.2.57): a file of ours keeps what it was when it went (ToxFile::Stamp) in its
 * row, also once it stopped, so Send again after a restart knows whether it is still that file.
 */
void TestHistory::aFileOfOursKeepsWhatItWasWhenItWentAfterARestart()
{
    ToxFile::Stamp sent;
    sent.bornMs = 1700000000123;
    sent.bytes = 5000;
    sent.modifiedMs = 1700000000456;
    history->addNewFileMessage(maryam, fileId, QStringLiteral("notes.zip"), filePath, 5000, self,
                               QDateTime::currentDateTime(), QStringLiteral("Me"),
                               ToxFile::SENDING, sent);
    letRowsIn();
    QCOMPARE(storedFile(maryam).stamp, sent);

    history->setFileFinished(fileId, false, filePath, History::stampRecord(sent));
    restart();
    QCOMPARE(storedFile(maryam).status, ToxFile::CANCELED);
    QCOMPARE(storedFile(maryam).direction, ToxFile::SENDING);
    QCOMPARE(storedFile(maryam).stamp, sent);
}

/**
 * @brief KHANDAQ (0.2.60): a file we sent a group is found by its id after a restart, with where it
 * went from, its length and when it went: what answers a member that asks for chunks of it again.
 * Not a file of a member, not one of another chat, and not one we deleted.
 */
void TestHistory::aFileWeSentTheGroupIsFoundAfterARestart()
{
    const QDateTime sentAt = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewFileMessage(family, fileId, QStringLiteral("talk.mp4"), filePath, 5000, self,
                               sentAt, QStringLiteral("Me"), ToxFile::SENDING);
    const QByteArray theirs(32, 't');
    history->addNewFileMessage(family, theirs, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               sentAt, QStringLiteral("Maryam"), ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    restart();

    const History::SentFile sent = history->sentFile(family, fileId);
    QCOMPARE(sent.fileName, QStringLiteral("talk.mp4"));
    QCOMPARE(sent.filePath, filePath);
    QCOMPARE(sent.size, qint64{5000});
    QCOMPARE(sent.sentMs, sentAt.toMSecsSinceEpoch());

    QVERIFY(history->sentFile(family, theirs).filePath.isEmpty());
    QVERIFY(history->sentFile(GroupId(QByteArray(GroupId::size, 'o')), fileId).filePath.isEmpty());
    QVERIFY(history->sentFile(family, QByteArray(32, 'x')).filePath.isEmpty());

    history->eraseFileEntry(family, fileId);
    QVERIFY(history->sentFile(family, fileId).filePath.isEmpty());
    restart();
    QVERIFY(history->sentFile(family, fileId).filePath.isEmpty());
}

/**
 * @brief KHANDAQ (01.12.2026): a file a member sent the group is known by its sender and its id
 * after a restart, whatever became of it: one that came, one that did not, and one that waits for
 * Accept alike, so that a copy of its offer that comes again shows nothing again
 * (ChatHistory::keepsReceivedFile). Not a file of ours, nor one of another member or another chat.
 */
void TestHistory::aFileAMemberSentTheGroupIsKnownByItsIdAfterARestart()
{
    const QByteArray stopped(32, 'b');
    const QByteArray waiting(32, 'w');
    const QByteArray ours(32, 'o');
    QVERIFY(!history->hasReceivedFile(family, maryam, fileId));
    const QDateTime at = QDateTime::currentDateTime();
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               at, QStringLiteral("Maryam"), ToxFile::RECEIVING);
    history->addNewFileMessage(family, stopped, QStringLiteral("clip.mp4"), filePath, 5000, maryam,
                               at, QStringLiteral("Maryam"), ToxFile::RECEIVING);
    history->addNewFileMessage(family, waiting, QStringLiteral("scan.pdf"), filePath, 99, maryam,
                               at, QStringLiteral("Maryam"), ToxFile::RECEIVING);
    history->addNewFileMessage(family, ours, QStringLiteral("talk.m4a"), filePath, 77, self, at,
                               QStringLiteral("Me"), ToxFile::SENDING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    history->setFileFinished(stopped, false, filePath, QByteArray());
    restart();

    QVERIFY(history->hasReceivedFile(family, maryam, fileId));
    QVERIFY(history->hasReceivedFile(family, maryam, stopped));
    QVERIFY(history->hasReceivedFile(family, maryam, waiting));
    QVERIFY(!history->hasReceivedFile(family, self, ours));
    QVERIFY(!history->hasReceivedFile(family, ToxPk(QByteArray(ToxPk::size, 'y')), fileId));
    QVERIFY(!history->hasReceivedFile(GroupId(QByteArray(GroupId::size, 'o')), maryam, fileId));
    QVERIFY(!history->hasReceivedFile(family, maryam, QByteArray(32, 'x')));
    QVERIFY(!history->hasReceivedFile(family, ToxPk(), fileId));
}

/**
 * @brief KHANDAQ (0.2.63): a text a member relays from the history of a group is one kept already
 * when its author's same words are there since the time given, in that group, after a restart too
 */
void TestHistory::aRelayedGroupTextIsKnownByItsAuthorAndWords()
{
    const QString words = QStringLiteral("Salam \u00e9 \U0001F44D");
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewMessage(family, words, maryam, start, true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    history->addNewMessage(family, QStringLiteral("Wa alaykum"), self, start.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Me"));
    const qint64 since = start.toMSecsSinceEpoch() - 1000;

    QVERIFY(history->hasGroupText(family, maryam, words, since));
    QVERIFY(history->hasGroupText(family, maryam, words, start.toMSecsSinceEpoch()));
    QVERIFY(history->hasGroupText(family, self, QStringLiteral("Wa alaykum"), since));
    // Kept before that time, it is not looked at.
    QVERIFY(!history->hasGroupText(family, maryam, words, start.toMSecsSinceEpoch() + 1));
    // Other words, another author, another chat, or no words.
    QVERIFY(!history->hasGroupText(family, maryam, words.toLower(), since));
    QVERIFY(!history->hasGroupText(family, maryam, words + QStringLiteral("!"), since));
    QVERIFY(!history->hasGroupText(family, self, words, since));
    QVERIFY(!history->hasGroupText(GroupId{QByteArray(GroupId::size, 'h')}, maryam, words, since));
    QVERIFY(!history->hasGroupText(family, maryam, QString(), since));

    restart();
    QVERIFY(history->hasGroupText(family, maryam, words, since));
}

/**
 * @brief KHANDAQ (0.2.63): texts and files a member relayed before the group knew their author
 * were kept without a name (none, or the key); in that chat they take the name the group gives
 * the author later, after a restart too. Others keep theirs, and the history answers the name it
 * kept last for the author.
 */
void TestHistory::entriesKeptWithoutANameTakeTheNameTheGroupGivesTheirAuthor()
{
    const ToxPk author{QByteArray(ToxPk::size, 'r')};
    const GroupId elsewhere{QByteArray(GroupId::size, 'e')};
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewMessage(family, QStringLiteral("relayed"), author, start, true, ExtensionSet(),
                           QString());
    history->addNewMessage(family, QStringLiteral("relayed again"), author, start.addSecs(1), true,
                           ExtensionSet(), author.toString());
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, author,
                               start.addSecs(2), QString(), ToxFile::RECEIVING);
    history->addNewMessage(family, QStringLiteral("Salam"), maryam, start.addSecs(3), true,
                           ExtensionSet(), QString());
    history->addNewMessage(elsewhere, QStringLiteral("in another group"), author, start.addSecs(4),
                           true, ExtensionSet(), QString());
    letRowsIn();
    QCOMPARE(history->lastAuthorName(author), QString());

    // No name, or the key, names nobody.
    history->nameUnnamedEntries(family, author, QString());
    history->nameUnnamedEntries(family, author, author.toString());
    history->nameUnnamedEntries(family, author, QStringLiteral("Maryam B"));
    restart();

    const auto names = [this](const ChatId& chat) {
        QStringList kept;
        for (const auto& message : history->getMessagesForChat(chat, 0,
                                                               history->getNumMessagesForChat(chat))) {
            kept.append(message.dispName);
        }
        return kept;
    };
    QCOMPARE(names(family), (QStringList{QStringLiteral("Maryam B"), QStringLiteral("Maryam B"),
                                         QStringLiteral("Maryam B"), QString()}));
    QCOMPARE(names(elsewhere), QStringList{QString()});
    QCOMPARE(history->lastAuthorName(author), QStringLiteral("Maryam B"));
    QCOMPARE(history->lastAuthorName(maryam), QString());

    // Named once, they keep it; the other group's text takes the name given there.
    history->nameUnnamedEntries(family, author, QStringLiteral("Maryam C"));
    history->nameUnnamedEntries(elsewhere, author, QStringLiteral("Maryam E"));
    QCOMPARE(names(family).first(), QStringLiteral("Maryam B"));
    QCOMPARE(names(elsewhere), QStringList{QStringLiteral("Maryam E")});
}

/**
 * @brief KHANDAQ (29.11.2026): the chat where an author last wrote a text or sent a file, and the
 * name it was kept with: who the key of a member not in the group now is (DESIGN-contact-ids.md
 * §3), after a restart too.
 */
void TestHistory::whereAnAuthorLastWroteIsKnownByTheirKey()
{
    const ToxPk author{QByteArray(ToxPk::size, 'r')};
    const GroupId elsewhere{QByteArray(GroupId::size, 'e')};
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    QVERIFY(history->lastPlaceOf(author).chatUuid.isEmpty());
    QVERIFY(history->lastPlaceOf(ToxPk()).chatUuid.isEmpty());

    history->addNewMessage(family, QStringLiteral("Salam"), author, start, true, ExtensionSet(),
                           QStringLiteral("Maryam B"));
    history->addNewMessage(family, QStringLiteral("Wa alaikum"), maryam, start.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    letRowsIn();
    History::AuthorPlace place = history->lastPlaceOf(author);
    QCOMPARE(place.chatUuid, family.getByteArray());
    QCOMPARE(place.name, QStringLiteral("Maryam B"));

    // A file of theirs later, in another group: there they were last.
    history->addNewFileMessage(elsewhere, fileId, QStringLiteral("photo.jpg"), filePath, 1234, author,
                               start.addSecs(2), QStringLiteral("Maryam E"), ToxFile::RECEIVING);
    letRowsIn();
    place = history->lastPlaceOf(author);
    QCOMPARE(place.chatUuid, elsewhere.getByteArray());
    QCOMPARE(place.name, QStringLiteral("Maryam E"));

    // A text after the file is newer still; kept with their key as the name, it names nobody.
    history->addNewMessage(family, QStringLiteral("relayed"), author, start.addSecs(3), true,
                           ExtensionSet(), author.toString());
    letRowsIn();
    place = history->lastPlaceOf(author);
    QCOMPARE(place.chatUuid, family.getByteArray());
    QVERIFY(place.name.isEmpty());

    // Nobody else is them, and a later start knows the same.
    QVERIFY(history->lastPlaceOf(self).chatUuid.isEmpty());
    QCOMPARE(history->lastPlaceOf(maryam).name, QStringLiteral("Maryam"));
    restart();
    QCOMPARE(history->lastPlaceOf(author).chatUuid, family.getByteArray());
    QCOMPARE(history->lastPlaceOf(maryam).chatUuid, family.getByteArray());
}

/**
 * @brief KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): the authors of a chat are
 * the keys of everyone the history keeps a text or a file of in it, in upper hex and once each, of
 * that chat alone, after a restart too: whom a member of a group whose list is hidden from them may
 * mention.
 */
void TestHistory::theAuthorsOfAChatAreThoseItKeepsATextOrAFileOf()
{
    const ToxPk author{QByteArray(ToxPk::size, 'r')};
    const ToxPk sender{QByteArray(ToxPk::size, 'b')};
    const GroupId elsewhere{QByteArray(GroupId::size, 'e')};
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    QVERIFY(history->authorsOf(family).isEmpty());

    history->addNewMessage(family, QStringLiteral("Salam"), author, start, true, ExtensionSet(),
                           QStringLiteral("Maryam B"));
    history->addNewMessage(family, QStringLiteral("again"), author, start.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Maryam C"));
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, sender,
                               start.addSecs(2), QStringLiteral("Bilal"), ToxFile::RECEIVING);
    history->addNewMessage(elsewhere, QStringLiteral("there"), maryam, start.addSecs(3), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    letRowsIn();
    const QSet<QString> authors{author.toString(), sender.toString()};
    QCOMPARE(history->authorsOf(family), authors);
    for (const QString& key : history->authorsOf(family)) {
        QCOMPARE(key, key.toUpper());
    }
    QCOMPARE(history->authorsOf(elsewhere), QSet<QString>{maryam.toString()});
    restart();
    QCOMPARE(history->authorsOf(family), authors);
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): a member's deletion of a text or a file of theirs in a
 * group is kept by the chat, the author, what it points at and its id, after a restart too: a copy
 * a member relays later is known by it. It goes with the history of the chat, and with all of it.
 */
void TestHistory::aDeletionInAGroupIsKeptAfterARestart()
{
    using Anchor = Air::MessageEffect::Anchor;
    const QByteArray textId("\x00\x00\x01\x02", 4);
    QVERIFY(!history->isDeleted(family, maryam, Anchor::Text, textId));
    history->addDeletion(family, maryam, Anchor::Text, textId);
    history->addDeletion(family, maryam, Anchor::File, fileId);
    // Kept once.
    history->addDeletion(family, maryam, Anchor::Text, textId);
    QVERIFY(history->isDeleted(family, maryam, Anchor::Text, textId));
    QVERIFY(history->isDeleted(family, maryam, Anchor::File, fileId));

    // Another author, chat, kind or id is not that deletion.
    QVERIFY(!history->isDeleted(family, self, Anchor::Text, textId));
    const GroupId elsewhere{QByteArray(GroupId::size, 'h')};
    QVERIFY(!history->isDeleted(elsewhere, maryam, Anchor::Text, textId));
    QVERIFY(!history->isDeleted(family, maryam, Anchor::File, textId));
    QVERIFY(!history->isDeleted(family, maryam, Anchor::Text, QByteArray("\x00\x00\x01\x03", 4)));
    QVERIFY(!history->isDeleted(family, maryam, Anchor::Text, QByteArray()));

    restart();
    QVERIFY(history->isDeleted(family, maryam, Anchor::Text, textId));
    QVERIFY(history->isDeleted(family, maryam, Anchor::File, fileId));
    QVERIFY(!history->isDeleted(family, self, Anchor::Text, textId));

    // Leaving the group takes its history, and the deletions of the group with it.
    const GroupId other{QByteArray(GroupId::size, 'o')};
    history->addDeletion(other, maryam, Anchor::Text, textId);
    history->removeChatHistory(family);
    QVERIFY(!history->isDeleted(family, maryam, Anchor::Text, textId));
    QVERIFY(history->isDeleted(other, maryam, Anchor::Text, textId));
    restart();
    QVERIFY(!history->isDeleted(family, maryam, Anchor::File, fileId));
    QVERIFY(history->isDeleted(other, maryam, Anchor::Text, textId));

    history->eraseHistory();
    QVERIFY(!history->isDeleted(other, maryam, Anchor::Text, textId));
    restart();
    QVERIFY(!history->isDeleted(other, maryam, Anchor::Text, textId));
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): a deletion is kept for History::deletionKeepMs; an
 * older one is dropped at the next start, and a newer one stays.
 */
void TestHistory::anOldDeletionIsDroppedAtTheNextStart()
{
    using Anchor = Air::MessageEffect::Anchor;
    const QByteArray textId("\x00\x00\x01\x02", 4);
    history->addDeletion(family, maryam, Anchor::Text, textId);
    history->sync();
    history.reset();
    {
        RawDatabase db(file->fileName(), QString(), QByteArray());
        const qint64 old = QDateTime::currentMSecsSinceEpoch() - History::deletionKeepMs - 60000;
        QVERIFY(db.execNow(RawDatabase::Query(
            QStringLiteral("INSERT INTO deleted_messages (chat_uuid, author, anchor, anchor_id, "
                           "deleted_at) VALUES (?, ?, 1, ?, %1);")
                .arg(old),
            {family.getByteArray(), maryam.getByteArray(), fileId})));
    }
    auto db = std::make_shared<RawDatabase>(file->fileName(), QString(), QByteArray());
    history = std::make_shared<History>(db, *settings, messageBoxes);
    QVERIFY(history->isValid());

    QVERIFY(history->isDeleted(family, maryam, Anchor::Text, textId));
    QVERIFY(!history->isDeleted(family, maryam, Anchor::File, fileId));
}

/**
 * @brief KHANDAQ (28.11.2026, inbox #10): a deleted message is kept for the replies to it by its
 * chat, the tail of its author's key and its time, after a restart too, and goes with the history
 * of its chat. It is no deletion a relayed copy is known by (isDeleted).
 */
void TestHistory::aDeletedMessageIsKeptForItsRepliesAfterARestart()
{
    using Anchor = Air::MessageEffect::Anchor;
    const QDateTime sent = QDateTime::fromMSecsSinceEpoch(1795870000000LL);
    QVERIFY(history->deletedTargets(family).isEmpty());
    history->addDeletedTarget(family, maryam, sent);
    // Kept once; without an author or a time there is nothing a reply names.
    history->addDeletedTarget(family, maryam, sent);
    history->addDeletedTarget(family, ToxPk(), sent);
    history->addDeletedTarget(family, maryam, QDateTime());
    QVector<Air::DeletedTarget> kept = history->deletedTargets(family);
    QCOMPARE(kept.size(), 1);
    QCOMPARE(kept.at(0).authorTail, QStringLiteral("6D6D6D6D"));
    QCOMPARE(kept.at(0).timeMs, sent.toMSecsSinceEpoch());
    const GroupId elsewhere{QByteArray(GroupId::size, 'h')};
    QVERIFY(history->deletedTargets(elsewhere).isEmpty());
    const QByteArray digits = QByteArray::number(sent.toMSecsSinceEpoch());
    QVERIFY(!history->isDeleted(family, maryam, Anchor::Text, digits));

    restart();
    kept = history->deletedTargets(family);
    QCOMPARE(kept.size(), 1);
    QCOMPARE(kept.at(0).authorTail, QStringLiteral("6D6D6D6D"));
    QCOMPARE(kept.at(0).timeMs, sent.toMSecsSinceEpoch());
    QVERIFY(!history->isDeleted(family, maryam, Anchor::Text, digits));

    // Leaving the group takes them with its history; erasing the history takes them all.
    history->addDeletedTarget(elsewhere, self, sent.addSecs(60));
    history->removeChatHistory(family);
    QVERIFY(history->deletedTargets(family).isEmpty());
    QCOMPARE(history->deletedTargets(elsewhere).size(), 1);
    restart();
    QVERIFY(history->deletedTargets(family).isEmpty());
    QCOMPARE(history->deletedTargets(elsewhere).size(), 1);
    history->eraseHistory();
    QVERIFY(history->deletedTargets(elsewhere).isEmpty());
    restart();
    QVERIFY(history->deletedTargets(elsewhere).isEmpty());
}

/**
 * @brief KHANDAQ (28.11.2026, inbox #10): no age drops a deleted message kept for its replies, as
 * History::deletionKeepMs drops a deletion; a chat keeps the newest Air::replyDeletedLimit of
 * them, the oldest first.
 */
void TestHistory::aChatKeepsItsNewestDeletedMessagesHoweverOld()
{
    const qint64 first = 1795870000000LL;
    history->sync();
    history.reset();
    {
        RawDatabase db(file->fileName(), QString(), QByteArray());
        const qint64 old = QDateTime::currentMSecsSinceEpoch() - History::deletionKeepMs - 60000;
        QVERIFY(db.execNow(RawDatabase::Query(
            QStringLiteral("INSERT INTO deleted_messages (chat_uuid, author, anchor, anchor_id, "
                           "deleted_at) VALUES (?, ?, 2, ?, %1);")
                .arg(old),
            {family.getByteArray(), maryam.getByteArray(), QByteArray::number(first)})));
    }
    auto db = std::make_shared<RawDatabase>(file->fileName(), QString(), QByteArray());
    history = std::make_shared<History>(db, *settings, messageBoxes);
    QVERIFY(history->isValid());
    QVector<Air::DeletedTarget> kept = history->deletedTargets(family);
    QCOMPARE(kept.size(), 1);
    QCOMPARE(kept.at(0).timeMs, first);

    for (int i = 1; i <= Air::replyDeletedLimit; ++i) {
        history->addDeletedTarget(family, maryam, QDateTime::fromMSecsSinceEpoch(first + i));
    }
    kept = history->deletedTargets(family);
    QCOMPARE(kept.size(), Air::replyDeletedLimit);
    QCOMPARE(kept.at(0).timeMs, first + 1);
    QCOMPARE(kept.last().timeMs, first + Air::replyDeletedLimit);
    restart();
    kept = history->deletedTargets(family);
    QCOMPARE(kept.size(), Air::replyDeletedLimit);
    QCOMPARE(kept.at(0).timeMs, first + 1);
    QCOMPARE(kept.last().timeMs, first + Air::replyDeletedLimit);
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): a deletion of a file the conversation has not loaded
 * names who sent it, which nothing has checked: only a file of that sender is erased.
 */
void TestHistory::aFileNotLoadedIsErasedForItsSenderOnly()
{
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    QTRY_COMPARE(storedFile().filePath, filePath);

    history->eraseFileEntry(family, fileId, self);
    QCOMPARE(storedFile().fileName, QStringLiteral("photo.jpg"));
    QCOMPARE(storedFile().filePath, filePath);

    history->eraseFileEntry(family, fileId, maryam);
    QVERIFY(storedFile().fileName.isEmpty());
    QVERIFY(storedFile().filePath.isEmpty());
    restart();
    QVERIFY(storedFile().fileName.isEmpty());
    QVERIFY(storedFile().filePath.isEmpty());
}

/**
 * @brief KHANDAQ (task 31, the audit of MSG-34, 2i): an end that erases what the chat's log had
 * not loaded (ChatHistory::autoDeleteKept) tells whether the history still kept it: the text of its
 * author at its time, the file by its id with its name, in that chat; once erased, never again, so
 * that the unread count of the row loses the entry once.
 */
void TestHistory::anEndTellsWhatTheHistoryStillKeptOnce()
{
    const QDateTime sent = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewMessage(family, QStringLiteral("hello"), maryam, sent, true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               sent.addSecs(1), QStringLiteral("Maryam"), ToxFile::RECEIVING);
    letRowsIn();
    const GroupId elsewhere{QByteArray(GroupId::size, 'e')};
    QVERIFY(history->keepsTextAt(family, maryam, sent));
    QVERIFY(!history->keepsTextAt(family, maryam, sent.addMSecs(1)));
    QVERIFY(!history->keepsTextAt(family, self, sent));
    QVERIFY(!history->keepsTextAt(elsewhere, maryam, sent));
    QVERIFY(history->keepsFile(family, fileId));
    QVERIFY(!history->keepsFile(elsewhere, fileId));
    QVERIFY(!history->keepsFile(family, QByteArray()));

    Air::AutoDelete::End textEnd;
    textEnd.kind = Air::AutoDelete::kindText;
    textEnd.author = maryam.toString();
    textEnd.timeMs = sent.toMSecsSinceEpoch();
    QVERIFY(ChatHistory::autoDeleteKept(*history, family, textEnd));
    QVERIFY(!history->keepsTextAt(family, maryam, sent));
    QVERIFY(!ChatHistory::autoDeleteKept(*history, family, textEnd));
    // The file is still there: an end names one entry.
    QVERIFY(history->keepsFile(family, fileId));

    Air::AutoDelete::End fileEnd;
    fileEnd.kind = Air::AutoDelete::kindFile;
    fileEnd.author = maryam.toString();
    fileEnd.timeMs = sent.addSecs(1).toMSecsSinceEpoch();
    fileEnd.anchor = fileId;
    QVERIFY(ChatHistory::autoDeleteKept(*history, family, fileEnd));
    QVERIFY(!history->keepsFile(family, fileId));
    QVERIFY(!ChatHistory::autoDeleteKept(*history, family, fileEnd));
    restart();
    QVERIFY(!history->keepsTextAt(family, maryam, sent));
    QVERIFY(!history->keepsFile(family, fileId));
}

/**
 * @brief KHANDAQ (task 31, the audit of MSG-34, 2h): a copy the app made to send goes with the last
 * message that keeps it: a forward sent the same copy to two chats, and each asks whether the other
 * still keeps it, until that one is erased.
 */
void TestHistory::aCopyMadeToSendIsKeptByTheOtherMessagesOfItsPath()
{
    const QString copy = QStringLiteral("/data/profile/media/sent/photo_0a1b2c3d.jpg");
    const QByteArray otherId{"fedcba9876543210fedcba9876543210"};
    const GroupId elsewhere{QByteArray(GroupId::size, 'e')};
    const QDateTime sent = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), copy, 1234, self, sent,
                               QStringLiteral("Me"), ToxFile::SENDING);
    history->addNewFileMessage(elsewhere, otherId, QStringLiteral("photo.jpg"), copy, 1234, self,
                               sent.addSecs(1), QStringLiteral("Me"), ToxFile::SENDING);
    letRowsIn();
    QCOMPARE(history->sentFile(family, fileId).filePath, copy);
    QVERIFY(history->keepsFileElsewhere(copy, family, fileId));
    QVERIFY(history->keepsFileElsewhere(copy, elsewhere, otherId));
    QVERIFY(!history->keepsFileElsewhere(QString(), family, fileId));
    QVERIFY(!history->keepsFileElsewhere(QStringLiteral("/data/profile/media/sent/other.jpg"), family,
                                         fileId));

    history->eraseFileEntry(elsewhere, otherId);
    QVERIFY(!history->keepsFileElsewhere(copy, family, fileId));
    QVERIFY(history->keepsFileElsewhere(copy, elsewhere, otherId));
    history->eraseFileEntry(family, fileId);
    QVERIFY(!history->keepsFileElsewhere(copy, elsewhere, otherId));
}

/**
 * @brief KHANDAQ (beta feedback 2026-11-22): what a deletion of a text not loaded is looked for
 * among: the author's texts in the chat with words, as kept (an action with its prefix), the
 * newest first, as many as asked.
 */
void TestHistory::theTextsOfAnAuthorThatHaveWordsComeNewestFirst()
{
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1700000000000);
    history->addNewMessage(family, QStringLiteral("first"), maryam, start, true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    history->addNewMessage(family, QStringLiteral("/me waves"), maryam, start.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    history->addNewMessage(family, QStringLiteral("mine"), self, start.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Me"));
    const GroupId elsewhere{QByteArray(GroupId::size, 'h')};
    history->addNewMessage(elsewhere, QStringLiteral("elsewhere"), maryam, start.addSecs(3), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    history->addNewMessage(family, QStringLiteral("deleted"), maryam, start.addSecs(4), true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    history->setMessageText(family, maryam, start.addSecs(4), QStringLiteral("deleted"), QString());

    const QVector<History::KeptText> texts = history->textsOf(family, maryam, 10);
    QCOMPARE(texts.size(), 2);
    QCOMPARE(texts[0].time, start.addSecs(1));
    QCOMPARE(texts[0].text, QStringLiteral("/me waves"));
    QCOMPARE(texts[1].time, start);
    QCOMPARE(texts[1].text, QStringLiteral("first"));

    const QVector<History::KeptText> newest = history->textsOf(family, maryam, 1);
    QCOMPARE(newest.size(), 1);
    QCOMPARE(newest[0].text, QStringLiteral("/me waves"));
    QVERIFY(history->textsOf(family, maryam, 0).isEmpty());
    QVERIFY(history->textsOf(family, ToxPk(QByteArray(ToxPk::size, 'y')), 10).isEmpty());
}

namespace {
const QByteArray oldKey(ToxPk::size, 'o');
const QByteArray newKey(ToxPk::size, 'n');

/** The chat id of the n-th group: 32 bytes no other n gives. */
QByteArray groupNumbered(int n)
{
    QByteArray chatId(GroupId::size, 'q');
    chatId[0] = static_cast<char>(n & 0xFF);
    chatId[1] = static_cast<char>((n >> 8) & 0xFF);
    return chatId;
}

/** Our text with that id in the group, sent under oldKey. */
Air::OwnSentText sentText(const QByteArray& chatId, quint32 id, const QByteArray& words = "Salam")
{
    return Air::ownSentText(chatId, id, oldKey, words, 1795867200 + id);
}

bool inLedger(History& history, const QByteArray& chatId, quint32 id)
{
    Air::OwnSentText found;
    return history.ownSentText(chatId, id, &found);
}
} // namespace

/**
 * @brief KHANDAQ (inbox #74): an entry of the ledger is found by its group and its id, one row;
 * a text sent again with an id of one before takes its place.
 */
void TestHistory::theLedgerFindsWhatWeSentByItsGroupAndId()
{
    const QByteArray chatId = family.getByteArray();
    const Air::OwnSentText entry = sentText(chatId, 0x0A0B0C0D, "Salam");
    history->addOwnSentText(entry);
    // Nothing that is not an entry.
    history->addOwnSentText(Air::OwnSentText());

    Air::OwnSentText found;
    QVERIFY(history->ownSentText(chatId, 0x0A0B0C0D, &found));
    QCOMPARE(found, entry);
    QVERIFY(!history->ownSentText(chatId, 0x0A0B0C0E, &found));
    QVERIFY(!history->ownSentText(groupNumbered(1), 0x0A0B0C0D, &found));
    QVERIFY(!history->ownSentText(chatId, 0, &found));

    const Air::OwnSentText again = sentText(chatId, 0x0A0B0C0D, "Other words");
    history->addOwnSentText(again);
    QVERIFY(history->ownSentText(chatId, 0x0A0B0C0D, &found));
    QCOMPARE(found, again);

    restart();
    QVERIFY(history->ownSentText(chatId, 0x0A0B0C0D, &found));
    QCOMPARE(found, again);
}

/** @brief KHANDAQ (inbox #74, spec D2): the newest Air::ownSentTextsPerGroup of a group stay. */
void TestHistory::theLedgerKeepsTheNewestTextsOfAGroup()
{
    const QByteArray chatId = family.getByteArray();
    QVector<Air::OwnSentText> entries;
    for (quint32 id = 1; id <= static_cast<quint32>(Air::ownSentTextsPerGroup); ++id) {
        entries.append(sentText(chatId, id));
    }
    history->fillOwnSentTexts(chatId, entries, ToxPk(oldKey));
    const QByteArray other = groupNumbered(1);
    history->addOwnSentText(sentText(other, 1));
    QVERIFY(inLedger(*history, chatId, 1));
    QVERIFY(inLedger(*history, chatId, Air::ownSentTextsPerGroup));

    // One more: the oldest goes, and only it; another group keeps its own.
    history->addOwnSentText(sentText(chatId, 50000));
    QVERIFY(!inLedger(*history, chatId, 1));
    QVERIFY(inLedger(*history, chatId, 2));
    QVERIFY(inLedger(*history, chatId, Air::ownSentTextsPerGroup));
    QVERIFY(inLedger(*history, chatId, 50000));
    QVERIFY(inLedger(*history, other, 1));
    history->addOwnSentText(sentText(chatId, 50001));
    QVERIFY(!inLedger(*history, chatId, 2));
    QVERIFY(inLedger(*history, chatId, 3));
}

/**
 * @brief KHANDAQ (inbox #74, spec D2): at most Air::ownSentGroupsLimit groups have entries; a new
 * one past them drops the group written to least recently, with all its entries.
 */
void TestHistory::theLedgerKeepsTheGroupsWrittenToLast()
{
    for (int n = 0; n < Air::ownSentGroupsLimit; ++n) {
        history->addOwnSentText(sentText(groupNumbered(n), 1));
    }
    history->addOwnSentText(sentText(groupNumbered(0), 2));
    QVERIFY(inLedger(*history, groupNumbered(1), 1));

    // The first group was written to again: the second is the one written to least recently.
    history->addOwnSentText(sentText(groupNumbered(Air::ownSentGroupsLimit), 1));
    QVERIFY(inLedger(*history, groupNumbered(Air::ownSentGroupsLimit), 1));
    QVERIFY(!inLedger(*history, groupNumbered(1), 1));
    QVERIFY(inLedger(*history, groupNumbered(0), 1));
    QVERIFY(inLedger(*history, groupNumbered(0), 2));
    QVERIFY(inLedger(*history, groupNumbered(2), 1));

    restart();
    history->addOwnSentText(sentText(groupNumbered(Air::ownSentGroupsLimit + 1), 1));
    QVERIFY(!inLedger(*history, groupNumbered(2), 1));
    QVERIFY(inLedger(*history, groupNumbered(3), 1));
    QVERIFY(inLedger(*history, groupNumbered(Air::ownSentGroupsLimit + 1), 1));
}

/**
 * @brief KHANDAQ (inbox #74, spec D3): the ledger and our keys go with the profile only: a leave,
 * which takes the history of the group, a deletion of the chat and an erase of the history leave
 * them, after a restart too.
 */
void TestHistory::theLedgerAndOurKeysOutliveALeaveTheChatAndAnErase()
{
    const QByteArray chatId = family.getByteArray();
    history->addNewMessage(family, QStringLiteral("Salam"), self, QDateTime::currentDateTime(),
                           true, ExtensionSet(), QStringLiteral("Me"));
    history->addOwnSentText(sentText(chatId, 7));
    history->noteOwnGroupKey(chatId, ToxPk(oldKey));
    history->noteOwnGroupKey(chatId, ToxPk(newKey));

    history->removeChatHistory(family);
    QVERIFY(!history->historyExists(family));
    QVERIFY(inLedger(*history, chatId, 7));
    QCOMPARE(history->ownGroupKeys().value(chatId), (QVector<QByteArray>{oldKey, newKey}));

    history->eraseHistory();
    QVERIFY(inLedger(*history, chatId, 7));
    QCOMPARE(history->ownGroupKeys().value(chatId), (QVector<QByteArray>{oldKey, newKey}));

    restart();
    QVERIFY(inLedger(*history, chatId, 7));
    QCOMPARE(history->ownGroupKeys().value(chatId), (QVector<QByteArray>{oldKey, newKey}));
}

/** @brief KHANDAQ (inbox #74, spec D1): the newest Air::ownGroupKeysLimit keys of a group stay. */
void TestHistory::aGroupKeepsItsNewestKeysAfterARestart()
{
    const QByteArray chatId = family.getByteArray();
    const QByteArray other = groupNumbered(1);
    QVector<QByteArray> keys;
    for (int n = 0; n < Air::ownGroupKeysLimit + 3; ++n) {
        QByteArray key(ToxPk::size, 'k');
        key[0] = static_cast<char>(n);
        keys.append(key);
        history->noteOwnGroupKey(chatId, ToxPk(key));
    }
    // Once each; nothing that is not a chat id and a key.
    history->noteOwnGroupKey(chatId, ToxPk(keys.last()));
    history->noteOwnGroupKey(other, ToxPk(oldKey));
    history->noteOwnGroupKey(QByteArray(3, 'x'), ToxPk(oldKey));
    history->noteOwnGroupKey(chatId, ToxPk());

    restart();
    const QHash<QByteArray, QVector<QByteArray>> kept = history->ownGroupKeys();
    QCOMPARE(kept.size(), 2);
    QCOMPARE(kept.value(chatId), keys.mid(3));
    QCOMPARE(kept.value(other), QVector<QByteArray>{oldKey});
}

/**
 * @brief KHANDAQ (inbox #74): the ledger filled from the history keeps an entry it has already,
 * and keeps the key of ours last; a fill of nothing keeps the key all the same.
 */
void TestHistory::aFillLeavesWhatTheLedgerHasAndEndsWithTheKey()
{
    const QByteArray chatId = family.getByteArray();
    const Air::OwnSentText live = sentText(chatId, 1, "Live");
    history->addOwnSentText(live);
    history->fillOwnSentTexts(chatId,
                              {sentText(chatId, 1, "From the history"), sentText(chatId, 2),
                               sentText(groupNumbered(1), 3), Air::OwnSentText()},
                              ToxPk(newKey));
    Air::OwnSentText found;
    QVERIFY(history->ownSentText(chatId, 1, &found));
    QCOMPARE(found, live);
    QVERIFY(inLedger(*history, chatId, 2));
    // Another group's entry is not this group's to fill.
    QVERIFY(!inLedger(*history, groupNumbered(1), 3));
    QCOMPARE(history->ownGroupKeys().value(chatId), QVector<QByteArray>{newKey});

    history->fillOwnSentTexts(groupNumbered(2), {}, ToxPk(oldKey));
    QCOMPARE(history->ownGroupKeys().value(groupNumbered(2)), QVector<QByteArray>{oldKey});
}

/**
 * @brief KHANDAQ (inbox #74): when our texts with these words were written, the newest first:
 * not another author's, another chat's, or other words.
 */
void TestHistory::ourTextsWithTheseWordsComeNewestFirst()
{
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1795867200000);
    const QString words = QStringLiteral("Salam");
    history->addNewMessage(family, words, self, start, true, ExtensionSet(), QStringLiteral("Me"));
    history->addNewMessage(family, words, maryam, start.addSecs(1), true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    history->addNewMessage(family, QStringLiteral("Salam!"), self, start.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Me"));
    const GroupId elsewhere{QByteArray(GroupId::size, 'h')};
    history->addNewMessage(elsewhere, words, self, start.addSecs(3), true, ExtensionSet(),
                           QStringLiteral("Me"));
    history->addNewMessage(family, words, self, start.addSecs(4), true, ExtensionSet(),
                           QStringLiteral("Me"));

    QCOMPARE(history->groupTextTimes(family, self, words, 10),
             (QVector<QDateTime>{start.addSecs(4), start}));
    QCOMPARE(history->groupTextTimes(family, self, words, 1), QVector<QDateTime>{start.addSecs(4)});
    QVERIFY(history->groupTextTimes(family, self, words, 0).isEmpty());
    QVERIFY(history->groupTextTimes(family, self, QString(), 10).isEmpty());
    QVERIFY(history->groupTextTimes(family, self, QStringLiteral("Other"), 10).isEmpty());
}

/**
 * @brief KHANDAQ (parity GRP-06): a cleared chat has no row left, nor its words in the file of the
 * database; the chat itself and its deletions stay, and so do the other chats.
 */
void TestHistory::clearingAChatLeavesNothingOfItAndTheOthersAsTheyAre()
{
    using Anchor = Air::MessageEffect::Anchor;
    const GroupId other{QByteArray(GroupId::size, 'o')};
    const QByteArray secret("WordsThatMustNotStayInTheFile");
    const QByteArray textId("\x00\x00\x01\x02", 4);
    const QDateTime now = QDateTime::currentDateTime();
    for (int i = 0; i < 40; ++i) {
        history->addNewMessage(family, QString::fromUtf8(secret) + QString::number(i), maryam,
                               now.addSecs(i), i % 2 == 0, ExtensionSet(),
                               QStringLiteral("Maryam"));
    }
    history->addNewFileMessage(family, fileId, QStringLiteral("WordsThatMustNotStayInTheFile.jpg"),
                               filePath, 1234, maryam, now, QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    SystemMessage joined;
    joined.messageType = SystemMessageType::userJoinedGroup;
    joined.timestamp = now;
    joined.args = {{QString::fromUtf8(secret), QString(), QString(), QString()}};
    history->addNewSystemMessage(family, joined);
    history->addDeletion(family, maryam, Anchor::Text, textId);
    history->addNewMessage(other, QStringLiteral("Stays"), maryam, now, true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    letRowsIn();
    QCOMPARE(history->getNumMessagesForChat(family), size_t{42});
    QCOMPARE(history->anchorsSince(family, 0).size(), 41);
    QCOMPARE(history->anchorsSince(family, now.addSecs(20).toMSecsSinceEpoch()).size(), 20);
    const auto secureDelete = [this] {
        int value = -1;
        database->execNow(RawDatabase::Query(QStringLiteral("PRAGMA secure_delete;"),
                                             [&value](const QVector<QVariant>& row) {
                                                 value = row[0].toInt();
                                             }));
        return value;
    };
    const int before = secureDelete();
    QVERIFY(before >= 0);

    QVERIFY(history->clearChatMessages(family));
    // Overwritten for the clearing alone: what is deleted later is deleted as before.
    QCOMPARE(secureDelete(), before);
    QCOMPARE(history->getNumMessagesForChat(family), size_t{0});
    QVERIFY(history->getUndeliveredMessagesForChat(family).isEmpty());
    QVERIFY(history->isDeleted(family, maryam, Anchor::Text, textId));
    QCOMPARE(history->getNumMessagesForChat(other), size_t{1});
    const auto kept = history->getMessagesForChat(other, 0, 1);
    QCOMPARE(kept.first().content.asMessage(), QStringLiteral("Stays"));
    QCOMPARE(kept.first().dispName, QStringLiteral("Maryam"));

    restart();
    QCOMPARE(history->getNumMessagesForChat(family), size_t{0});
    QVERIFY(history->isDeleted(family, maryam, Anchor::Text, textId));
    history->sync();
    QFile raw(file->fileName());
    QVERIFY(raw.open(QIODevice::ReadOnly));
    const QByteArray bytes = raw.readAll();
    QVERIFY(bytes.contains("Stays"));
    QVERIFY(!bytes.contains(secret));

    // It goes on.
    history->addNewMessage(family, QStringLiteral("Again"), maryam, now, true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    QCOMPARE(history->getNumMessagesForChat(family), size_t{1});
}

/**
 * @brief KHANDAQ (parity GRP-06): the rows cleared give their numbers back, and a file under way
 * then ends with no row: it does not end the file that took the number of its row.
 */
void TestHistory::aFileThatEndsAfterItsChatWasClearedEndsNoOtherFile()
{
    const QByteArray secondId{"fedcba9876543210fedcba9876543210"};
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    letRowsIn();
    QVERIFY(history->clearChatMessages(family));
    history->addNewFileMessage(family, secondId, QStringLiteral("other.jpg"),
                               QStringLiteral("/files/other.jpg"), 99, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    history->sync();
    QCOMPARE(storedFile().fileName, QStringLiteral("other.jpg"));
    QCOMPARE(storedFile().filePath, QStringLiteral("/files/other.jpg"));
    QVERIFY(storedFile().status != ToxFile::FINISHED);
    history->setFileFinished(secondId, true, QStringLiteral("/files/other.jpg"),
                             QByteArray("hash"));
    QTRY_COMPARE(storedFile().status, ToxFile::FINISHED);

    // Offered again, the first one has a row of its own, which its end ends.
    QVERIFY(history->clearChatMessages(family));
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               QDateTime::currentDateTime(), QStringLiteral("Maryam"),
                               ToxFile::RECEIVING);
    letRowsIn();
    QVERIFY(storedFile().status != ToxFile::FINISHED);
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    QTRY_COMPARE(storedFile().status, ToxFile::FINISHED);
}

/**
 * @brief KHANDAQ (parity GRP-06): the conversation counts its entries by the rows of the history,
 * so the rows of the system messages erased stay until the next start, with nothing in them.
 */
void TestHistory::erasedSystemMessagesGoAtTheNextStart()
{
    const GroupId other{QByteArray(GroupId::size, 'o')};
    const QDateTime now = QDateTime::currentDateTime();
    SystemMessage left;
    left.messageType = SystemMessageType::userLeftGroup;
    left.timestamp = now;
    left.args = {{QStringLiteral("Maryam"), QString(), QString(), QString()}};
    history->addNewSystemMessage(family, left);
    history->addNewMessage(family, QStringLiteral("Between"), maryam, now, true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    history->addNewSystemMessage(family, left);
    history->addNewSystemMessage(other, left);
    QCOMPARE(history->countSystemMessages(family), 2);

    history->eraseSystemMessages(family);
    QCOMPARE(history->countSystemMessages(family), 0);
    QCOMPARE(history->countSystemMessages(other), 1);
    QCOMPARE(history->getNumMessagesForChat(family), size_t{3});
    const auto erased = history->getMessagesForChat(family, 0, 1);
    QVERIFY(static_cast<int>(erased.first().content.asSystemMessage().messageType) < 0);
    QVERIFY(erased.first().content.asSystemMessage().args[0].isEmpty());
    // One that comes later stays.
    history->addNewSystemMessage(family, left);
    QCOMPARE(history->countSystemMessages(family), 1);

    restart();
    QCOMPARE(history->getNumMessagesForChat(family), size_t{2});
    QCOMPARE(history->countSystemMessages(family), 1);
    QCOMPARE(history->countSystemMessages(other), 1);
    const auto rows = history->getMessagesForChat(family, 0, 2);
    QCOMPARE(rows.first().content.asMessage(), QStringLiteral("Between"));
    QCOMPARE(rows.last().content.asSystemMessage().args[0], QStringLiteral("Maryam"));
}

/**
 * @brief KHANDAQ (parity MSG-14): the files of one chat, the newest first, by how they came or by
 * their time, a page at a time: none twice, though another comes in between. One deleted is none;
 * of theirs only a whole one has a path, of ours any.
 */
void TestHistory::theFilesOfAChatComeNewestFirstAndOnce()
{
    const QDateTime day = QDateTime::fromMSecsSinceEpoch(1764583200000);
    const auto add = [this](const ChatId& chat, int number, const QDateTime& time,
                            ToxFile::FileDirection direction) {
        const QString name = QStringLiteral("file%1.pdf").arg(number);
        const bool ours = direction == ToxFile::SENDING;
        history->addNewFileMessage(chat, fileId.left(31) + char('0' + number), name,
                                   QStringLiteral("/files/") + name, 100 + number,
                                   ours ? self : maryam, time, QStringLiteral("Name"), direction);
    };
    // The third came late: a member relayed it.
    add(family, 1, day, ToxFile::RECEIVING);
    add(family, 2, day.addSecs(200), ToxFile::SENDING);
    add(family, 3, day.addSecs(100), ToxFile::RECEIVING);
    add(family, 4, day.addSecs(200), ToxFile::RECEIVING);
    add(family, 5, day.addSecs(300), ToxFile::RECEIVING);
    add(maryam, 6, day.addSecs(400), ToxFile::RECEIVING);
    history->addNewMessage(family, QStringLiteral("words"), maryam, day.addSecs(400), true,
                           ExtensionSet(), QStringLiteral("Name"));
    letRowsIn();
    history->setFileFinished(fileId.left(31) + '1', true, QStringLiteral("/files/file1.pdf"),
                             QByteArray("hash"));
    history->eraseFileEntry(family, fileId.left(31) + '5');
    history->sync();

    const auto names = [](const QVector<Air::Attachment>& attachments) {
        QStringList all;
        for (const Air::Attachment& one : attachments) {
            all.append(one.name.mid(4, 1));
        }
        return all.join(QString());
    };
    const Air::AttachmentPlace newest;
    QCOMPARE(names(history->getAttachments(family, newest, 10, false)), QStringLiteral("4321"));
    QCOMPARE(names(history->getAttachments(family, newest, 10, true)), QStringLiteral("4231"));
    QCOMPARE(names(history->getAttachments(maryam, newest, 10, false)), QStringLiteral("6"));
    QVERIFY(history->getAttachments(family, newest, 0, true).isEmpty());

    for (const bool byTime : {false, true}) {
        const QVector<Air::Attachment> first = history->getAttachments(family, newest, 2, byTime);
        QCOMPARE(first.size(), 2);
        // One more comes before the second page is asked for.
        add(family, byTime ? 8 : 7, day.addSecs(byTime ? 600 : 500), ToxFile::RECEIVING);
        letRowsIn();
        const QVector<Air::Attachment> second =
            history->getAttachments(family, Air::AttachmentPlace(first.last()), 2, byTime);
        QCOMPARE(names(first) + names(second),
                 byTime ? QStringLiteral("7423") : QStringLiteral("4321"));
    }

    const QVector<Air::Attachment> all = history->getAttachments(family, newest, 10, false);
    QCOMPARE(names(all), QStringLiteral("874321"));
    QCOMPARE(all.last().path, QStringLiteral("/files/file1.pdf"));
    QCOMPARE(all.last().size, qint64(101));
    QCOMPARE(all.last().timeMs, day.toMSecsSinceEpoch());
    QCOMPARE(all.last().author, maryam.toString());
    QVERIFY(!all.last().ours);
    // The second is ours, which did not go; the third did not come whole.
    QCOMPARE(all.at(4).path, QStringLiteral("/files/file2.pdf"));
    QVERIFY(all.at(4).ours);
    QVERIFY(all.at(3).path.isEmpty());

    QVERIFY(history->clearChatMessages(family));
    QVERIFY(history->getAttachments(family, newest, 10, false).isEmpty());
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): what a serve of the history of a group reads
 * (docs/DESIGN-history-new-members.md rules 10 to 12): the rows marked first-hand of the window,
 * the start included and the end not, the newest of them as many as asked, the oldest first by
 * their time and then by the order they were kept. Not a row still waiting to go, nor one that is
 * broken, a file not finished, a system message or a row of another chat; after a restart the
 * same.
 */
void TestHistory::theRowsKeptFirstHandComeNewestCutOldestFirst()
{
    const GroupId other{QByteArray(GroupId::size, 'o')};
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1795867200000);
    const qint64 from = start.toMSecsSinceEpoch();
    const qint64 until = start.addSecs(10).toMSecsSinceEpoch();
    const QString maryamName = QStringLiteral("Maryam");
    const auto live = [&](const QString& words, const QDateTime& time, char id) {
        history->addNewMessage(family, words, maryam, time, true, ExtensionSet(), maryamName, {},
                               QByteArray(), firstHand(false, maryam, textId(id)));
    };
    live(QStringLiteral("Before"), start.addMSecs(-1), '\x01');
    live(QStringLiteral("First"), start, '\x02');
    live(QStringLiteral("Same time, kept later"), start, '\x03');
    // Relayed by a member (history sync): no mark.
    history->addNewMessage(family, QStringLiteral("Relayed"), maryam, start.addSecs(1), true,
                           ExtensionSet(), maryamName);
    history->addNewMessage(family, QStringLiteral("Ours"), self, start.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Me"), {}, QByteArray(),
                           firstHand(true, groupSelf, textId('\x04')));
    RowId waiting{-1};
    history->addNewMessage(family, QStringLiteral("Ours, waiting"), self, start.addSecs(3), false,
                           ExtensionSet(), QStringLiteral("Me"),
                           [&waiting](RowId id) { waiting = id; }, QByteArray(),
                           firstHand(true, groupSelf, textId('\x05')));
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               start.addSecs(4), maryamName, ToxFile::RECEIVING);
    const QByteArray comingId{"fedcba9876543210fedcba9876543210"};
    history->addNewFileMessage(family, comingId, QStringLiteral("coming.pdf"),
                               QStringLiteral("/files/coming.pdf"), 99, maryam, start.addSecs(5),
                               maryamName, ToxFile::RECEIVING);
    SystemMessage joined;
    joined.messageType = SystemMessageType::userJoinedGroup;
    joined.timestamp = start.addSecs(6);
    joined.args = {{maryamName, QString(), QString(), QString()}};
    history->addNewSystemMessage(family, joined);
    history->addNewMessage(other, QStringLiteral("Elsewhere"), maryam, start.addSecs(1), true,
                           ExtensionSet(), maryamName, {}, QByteArray(),
                           firstHand(false, maryam, textId('\x06')));
    live(QStringLiteral("At the end"), start.addSecs(10), '\x07');
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    history->markFirstHandFile(family, ToxFile::RECEIVING, firstHand(false, maryam, fileId));
    history->markFirstHandFile(family, ToxFile::RECEIVING, firstHand(false, maryam, comingId));
    // A file kept is not marked in the other direction.
    history->markFirstHandFile(family, ToxFile::SENDING, firstHand(true, groupSelf, fileId));
    history->sync();
    QCOMPARE(marksKept(*database), 9);

    QVector<History::FirstHandRow> rows = history->firstHandRows(family, from, until, 0);
    QCOMPARE(contents(rows), (QStringList{QStringLiteral("First"),
                                          QStringLiteral("Same time, kept later"),
                                          QStringLiteral("Ours"), QStringLiteral("photo.jpg")}));
    QCOMPARE(rows[0].timeMs, from);
    QVERIFY(!rows[0].own);
    QVERIFY(!rows[0].file);
    QCOMPARE(rows[0].author, maryam);
    QCOMPARE(rows[0].authorName, maryamName);
    QCOMPARE(rows[0].messageId, textId('\x02'));
    QVERIFY(rows[0].id.get() < rows[1].id.get());
    QVERIFY(rows[2].own);
    QCOMPARE(rows[2].author, groupSelf);
    QCOMPARE(rows[2].authorName, QStringLiteral("Me"));
    QCOMPARE(rows[2].messageId, textId('\x04'));
    QVERIFY(rows[3].file);
    QVERIFY(!rows[3].own);
    QCOMPARE(rows[3].author, maryam);
    QCOMPARE(rows[3].messageId, fileId);
    QCOMPARE(rows[3].filePath, filePath);
    QCOMPARE(rows[3].fileSize, qint64{1234});
    QVERIFY(rows[3].text.isEmpty());

    // Ours that waited goes: now it is served.
    QVERIFY(waiting.get() != -1);
    history->markAsDelivered(waiting);
    rows = history->firstHandRows(family, from, until, 0);
    QCOMPARE(contents(rows), (QStringList{QStringLiteral("First"),
                                          QStringLiteral("Same time, kept later"),
                                          QStringLiteral("Ours"), QStringLiteral("Ours, waiting"),
                                          QStringLiteral("photo.jpg")}));
    // The newest so many, the oldest first; all for none.
    QCOMPARE(contents(history->firstHandRows(family, from, until, 2)),
             (QStringList{QStringLiteral("Ours, waiting"), QStringLiteral("photo.jpg")}));
    QCOMPARE(contents(history->firstHandRows(family, from, until, 4)).first(),
             QStringLiteral("Same time, kept later"));
    QCOMPARE(history->firstHandRows(family, from, until, -1).size(), 5);
    QCOMPARE(history->firstHandRows(family, from - 1, until + 1, 0).size(), 7);
    QVERIFY(history->firstHandRows(family, until, from, 0).isEmpty());
    // One broken is not served.
    history->markAsBroken(waiting, BrokenMessageReason::unknown);
    QCOMPARE(history->firstHandRows(family, from, until, 0).size(), 4);

    restart();
    QCOMPARE(contents(history->firstHandRows(family, from, until, 0)),
             (QStringList{QStringLiteral("First"), QStringLiteral("Same time, kept later"),
                          QStringLiteral("Ours"), QStringLiteral("photo.jpg")}));
    QCOMPARE(contents(history->firstHandRows(other, from, until, 0)),
             QStringList{QStringLiteral("Elsewhere")});
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): a row kept before the marks, or relayed, has none and is
 * never served (audit F-6); a mark that is not valid, or of a row that is not there or of another
 * kind, is not kept. A row whose author's deletion is kept is not served, though its words are
 * still here (a text the conversation had not loaded).
 */
void TestHistory::aRowWithoutAMarkIsNeverServed()
{
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1795867200000);
    const qint64 from = start.toMSecsSinceEpoch();
    const qint64 until = start.addSecs(60).toMSecsSinceEpoch();
    history->addNewMessage(family, QStringLiteral("Kept before"), maryam, start, true,
                           ExtensionSet(), QStringLiteral("Maryam"));
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               start.addSecs(1), QStringLiteral("Maryam"), ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    history->sync();
    const auto kept = history->getMessagesForChat(family, 0, 2);
    QCOMPARE(kept.size(), 2);
    const RowId textRow = kept[0].id;
    const RowId fileRow = kept[1].id;
    QVERIFY(history->firstHandRows(family, from, until, 0).isEmpty());

    // Marks that are not valid: no author, an id of zeros, an id of neither size.
    history->markFirstHand(textRow, firstHand(false, ToxPk(), textId('\x01')));
    history->markFirstHand(textRow, firstHand(false, maryam, QByteArray(4, '\0')));
    history->markFirstHand(textRow, firstHand(false, maryam, QByteArray("\x01\x02\x03", 3)));
    // A mark of a text on a file, of a file on a text, of a row that is not there.
    history->markFirstHand(fileRow, firstHand(false, maryam, textId('\x01')));
    history->markFirstHand(textRow, firstHand(false, maryam, fileId));
    history->markFirstHand(RowId{fileRow.get() + 100}, firstHand(false, maryam, textId('\x01')));
    history->addNewMessage(family, QStringLiteral("Not valid"), maryam, start.addSecs(2), true,
                           ExtensionSet(), QStringLiteral("Maryam"), {}, QByteArray(),
                           firstHand(false, maryam, QByteArray()));
    QCOMPARE(marksKept(*database), 0);
    QVERIFY(history->firstHandRows(family, from, until, 0).isEmpty());

    history->markFirstHand(textRow, firstHand(false, maryam, textId('\x01')));
    history->markFirstHand(fileRow, firstHand(false, maryam, fileId));
    QCOMPARE(contents(history->firstHandRows(family, from, until, 0)),
             (QStringList{QStringLiteral("Kept before"), QStringLiteral("photo.jpg")}));
    // The mark is replaced, not doubled.
    history->markFirstHand(textRow, firstHand(false, maryam, textId('\x02')));
    QCOMPARE(marksKept(*database), 2);

    // Deleted by its author, by the id the mark keeps; a deletion of another id or author hides
    // nothing.
    using Anchor = Air::MessageEffect::Anchor;
    history->addDeletion(family, maryam, Anchor::Text, textId('\x01'));
    history->addDeletion(family, self, Anchor::Text, textId('\x02'));
    history->addDeletion(family, maryam, Anchor::Text, fileId);
    QCOMPARE(history->firstHandRows(family, from, until, 0).size(), 2);
    history->addDeletion(family, maryam, Anchor::Text, textId('\x02'));
    QCOMPARE(contents(history->firstHandRows(family, from, until, 0)),
             QStringList{QStringLiteral("photo.jpg")});
    history->addDeletion(family, maryam, Anchor::File, fileId);
    QVERIFY(history->firstHandRows(family, from, until, 0).isEmpty());
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): a mark goes with its row wherever the history erases
 * it or takes it out: a text or a file deleted, a chat cleared, the history of a chat removed, the
 * whole history erased. A row put in later under a number the database gives again has none.
 */
void TestHistory::aMarkGoesWithItsRowAndANumberGivenAgainHasNone()
{
    const GroupId other{QByteArray(GroupId::size, 'o')};
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1795867200000);
    const qint64 from = start.toMSecsSinceEpoch();
    const qint64 until = start.addSecs(60).toMSecsSinceEpoch();
    const auto live = [&](const ChatId& chat, const QString& words, int second, char id) {
        history->addNewMessage(chat, words, maryam, start.addSecs(second), true, ExtensionSet(),
                               QStringLiteral("Maryam"), {}, QByteArray(),
                               firstHand(false, maryam, textId(id)));
    };
    // The other chat first: the numbers of the rows of family are the newest.
    live(other, QStringLiteral("Elsewhere"), 0, '\x01');
    live(family, QStringLiteral("Deleted later"), 1, '\x02');
    live(family, QStringLiteral("Stays"), 2, '\x03');
    history->addNewFileMessage(family, fileId, QStringLiteral("photo.jpg"), filePath, 1234, maryam,
                               start.addSecs(3), QStringLiteral("Maryam"), ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(fileId, true, filePath, QByteArray("hash"));
    history->markFirstHandFile(family, ToxFile::RECEIVING, firstHand(false, maryam, fileId));
    QCOMPARE(marksKept(*database), 4);
    QCOMPARE(history->firstHandRows(family, from, until, 0).size(), 3);

    // A text its author deleted, and a file.
    history->setMessageText(family, maryam, start.addSecs(1), QStringLiteral("Deleted later"),
                            QString());
    history->eraseFileEntry(family, fileId, maryam);
    QCOMPARE(contents(history->firstHandRows(family, from, until, 0)),
             QStringList{QStringLiteral("Stays")});
    QCOMPARE(marksKept(*database), 2);
    // An edit keeps it.
    history->setMessageText(family, maryam, start.addSecs(2), QStringLiteral("Stays"),
                            QStringLiteral("Stays, edited"));
    QCOMPARE(contents(history->firstHandRows(family, from, until, 0)),
             QStringList{QStringLiteral("Stays, edited")});

    // The chat cleared: its marks go, the other chat's stay; its rows' numbers are given again.
    const auto before = history->getMessagesForChat(family, 0, 3);
    QCOMPARE(before.size(), 3);
    const auto firstNumber = before.first().id.get();
    QVERIFY(history->clearChatMessages(family));
    QCOMPARE(marksKept(*database), 1);
    RowId again{-1};
    history->addNewMessage(family, QStringLiteral("Relayed after"), maryam, start.addSecs(4), true,
                           ExtensionSet(), QStringLiteral("Maryam"), [&again](RowId id) {
                               again = id;
                           });
    history->sync();
    QCOMPARE(again.get(), firstNumber);
    QVERIFY(history->firstHandRows(family, from, until, 0).isEmpty());
    QCOMPARE(history->firstHandRows(other, from, until, 0).size(), 1);

    // The history of a chat removed.
    history->removeChatHistory(other);
    QCOMPARE(marksKept(*database), 0);
    QVERIFY(history->firstHandRows(other, from, until, 0).isEmpty());

    // The whole history erased.
    live(family, QStringLiteral("Before the erase"), 5, '\x04');
    history->sync();
    QCOMPARE(marksKept(*database), 1);
    history->eraseHistory();
    QCOMPARE(marksKept(*database), 0);
    QVERIFY(history->firstHandRows(family, from, until, 0).isEmpty());
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): a text of ours that waited takes its mark once it went,
 * by its words and its time: the newest such text without one, each once; another author's, or
 * other words, none.
 */
void TestHistory::ourTextsThatWaitedAreMarkedByTheirWordsAndTime()
{
    const QDateTime start = QDateTime::fromMSecsSinceEpoch(1795867200000);
    const qint64 from = start.toMSecsSinceEpoch();
    const qint64 until = start.addSecs(60).toMSecsSinceEpoch();
    for (int i = 0; i < 2; ++i) {
        history->addNewMessage(family, QStringLiteral("Salam"), self, start, false, ExtensionSet(),
                               QStringLiteral("Me"));
    }
    history->addNewMessage(family, QStringLiteral("Salam"), maryam, start, true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    history->markFirstHandText(family, self, start, QStringLiteral("Other words"),
                               firstHand(true, groupSelf, textId('\x01')));
    history->markFirstHandText(family, self, start.addMSecs(1), QStringLiteral("Salam"),
                               firstHand(true, groupSelf, textId('\x01')));
    history->markFirstHandText(family, ToxPk(QByteArray(ToxPk::size, 'y')), start,
                               QStringLiteral("Salam"),
                               firstHand(true, groupSelf, textId('\x01')));
    // Of a file: not a text's.
    history->markFirstHandText(family, self, start, QStringLiteral("Salam"),
                               firstHand(true, groupSelf, fileId));
    QCOMPARE(marksKept(*database), 0);

    history->markFirstHandText(family, self, start, QStringLiteral("Salam"),
                               firstHand(true, groupSelf, textId('\x01')));
    history->markFirstHandText(family, self, start, QStringLiteral("Salam"),
                               firstHand(true, groupSelf, textId('\x02')));
    history->markFirstHandText(family, self, start, QStringLiteral("Salam"),
                               firstHand(true, groupSelf, textId('\x03')));
    QCOMPARE(marksKept(*database), 2);
    for (const History::HistMessage& message : history->getMessagesForChat(family, 0, 3)) {
        history->markAsDelivered(message.id);
    }
    const QVector<History::FirstHandRow> rows = history->firstHandRows(family, from, until, 0);
    QCOMPARE(rows.size(), 2);
    // The newer first took the first id.
    QCOMPARE(rows[0].messageId, textId('\x02'));
    QCOMPARE(rows[1].messageId, textId('\x01'));
    for (const History::FirstHandRow& row : rows) {
        QVERIFY(row.own);
        QCOMPARE(row.author, groupSelf);
        QCOMPARE(row.text, QStringLiteral("Salam"));
    }
}

/**
 * @brief KHANDAQ (inbox #137, 04.12.2026): the time from which the history keeps first-hand marks
 * is written once, with the schema, and kept after a restart; an erase of the whole history
 * starts it again, as nothing from before is left (rule 21).
 */
void TestHistory::theFirstRunThatKeptMarksIsKeptAndAnEraseStartsItAgain()
{
    const qint64 since = history->firstHandSince();
    QVERIFY(since > 0);
    QVERIFY(since <= QDateTime::currentSecsSinceEpoch());
    QVERIFY(database->execNow(RawDatabase::Query(
        QStringLiteral("UPDATE first_hand_start SET started_at = 1795867200 WHERE id = 1;"))));
    restart();
    QCOMPARE(history->firstHandSince(), qint64{1795867200});

    const qint64 before = QDateTime::currentSecsSinceEpoch();
    history->eraseHistory();
    QVERIFY(history->firstHandSince() >= before);
    QVERIFY(history->firstHandSince() <= QDateTime::currentSecsSinceEpoch());
    restart();
    QVERIFY(history->firstHandSince() >= before);
}

/**
 * KHANDAQ (16.12.2026, docs/GROUP-SETTINGS.md section 8, rule 5): a group deleted takes from the
 * disk what the app holds for it, by the rule of the files of a message that ends
 * (docs/AUTO-DELETE.md section 7, rule 2): a file that came, still where the app left it as it left
 * it, and a copy the app made to send one. A file the person changed, one whose place they chose,
 * one whose row keeps no stamp, their own original, a copy another chat still goes to and a file
 * of another chat stay; nothing goes while the history still holds the group.
 */
void TestHistory::aGroupThatGoesTakesTheFilesTheAppHoldsForIt()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString mediaRoot = dir.path() + QStringLiteral("/media/");
    const QString sent = Air::MediaClean::sentFolder(mediaRoot) + QStringLiteral("/");
    QVERIFY(QDir().mkpath(sent));
    QVERIFY(QDir().mkpath(dir.filePath(QStringLiteral("Downloads"))));
    QVERIFY(QDir().mkpath(dir.filePath(QStringLiteral("Desktop"))));
    const QString came = dir.filePath(QStringLiteral("Downloads/came.jpg"));
    const QString changed = dir.filePath(QStringLiteral("Downloads/changed.jpg"));
    const QString chosen = dir.filePath(QStringLiteral("Downloads/chosen.jpg"));
    const QString unstamped = dir.filePath(QStringLiteral("Downloads/unstamped.jpg"));
    const QString copy = sent + QStringLiteral("photo_1.jpg");
    const QString shared = sent + QStringLiteral("photo_2.jpg");
    const QString original = dir.filePath(QStringLiteral("Desktop/notes.pdf"));
    const QString theirs = dir.filePath(QStringLiteral("Downloads/maryam.jpg"));
    const QStringList all{came, changed, chosen, unstamped, copy, shared, original, theirs};
    for (const QString& path : all) {
        QFile made(path);
        QVERIFY(made.open(QIODevice::WriteOnly));
        QCOMPARE(made.write("fifteen bytes.."), qint64(15));
    }
    const QDateTime day = QDateTime::fromMSecsSinceEpoch(1764583200000);
    int number = 0;
    const auto add = [&](const ChatId& chat, const QString& path, ToxFile::FileDirection direction) {
        ++number;
        const QByteArray id = fileId.left(31) + char('0' + number);
        history->addNewFileMessage(chat, id, QFileInfo(path).fileName(), path, 15,
                                   direction == ToxFile::SENDING ? self : maryam,
                                   day.addSecs(number), QStringLiteral("Name"), direction);
        return id;
    };
    const QByteArray cameId = add(family, came, ToxFile::RECEIVING);
    const QByteArray changedId = add(family, changed, ToxFile::RECEIVING);
    const QByteArray chosenId = add(family, chosen, ToxFile::RECEIVING);
    const QByteArray unstampedId = add(family, unstamped, ToxFile::RECEIVING);
    add(family, copy, ToxFile::SENDING);
    add(family, shared, ToxFile::SENDING);
    add(family, original, ToxFile::SENDING);
    // The copy forwarded to Maryam too, and a file of hers.
    add(maryam, shared, ToxFile::SENDING);
    const QByteArray theirsId = add(maryam, theirs, ToxFile::RECEIVING);
    letRowsIn();
    // As ChatHistory keeps a file of a group that came whole: what it was then.
    for (const auto& kept : {std::make_pair(cameId, came), std::make_pair(changedId, changed),
                             std::make_pair(theirsId, theirs)}) {
        history->setFileFinished(kept.first, true, kept.second,
                                 History::stampRecord(Air::fileStampAt(kept.second)));
    }
    history->setFileUnderway(family, chosenId, chosen, Air::fileStampAt(chosen), true);
    history->setFileFinished(unstampedId, true, unstamped, QByteArray("hash"));
    history->sync();
    {
        // The person wrote into one since.
        QFile written(changed);
        QVERIFY(written.open(QIODevice::Append));
        QCOMPARE(written.write("!"), qint64(1));
    }

    const QVector<History::ChatFile> files = history->chatFiles(family);
    QCOMPARE(files.size(), 7);
    QVERIFY(Air::ChatFiles::removeGone(*history, family, files, mediaRoot).isEmpty());
    for (const QString& path : all) {
        QVERIFY2(QFile::exists(path), qPrintable(path));
    }

    history->removeChatHistory(family);
    QStringList removed = Air::ChatFiles::removeGone(*history, family, files, mediaRoot);
    removed.sort();
    QCOMPARE(removed, QStringList({came, copy}));
    for (const QString& path : all) {
        QCOMPARE(QFile::exists(path), path != came && path != copy);
    }
}

/**
 * KHANDAQ (16.12.2026): the widget reads the files of a group it deletes while their rows are
 * there, stops those under way while the group has its number, and takes from the disk what goes
 * once the chat went (Air::ChatFiles::removeGone).
 */
void TestHistory::theWidgetTakesTheFilesOfAGroupItDeletes()
{
    QFile widget(QStringLiteral(KHANDAQ_REPOSITORY "/khandaq-desktop/src/widget/widget.cpp"));
    QVERIFY(widget.open(QIODevice::ReadOnly));
    const QString source = QString::fromUtf8(widget.readAll()).simplified();
    const int start = source.indexOf(QStringLiteral("void Widget::deleteGroup(const GroupId& groupId) {"));
    QVERIFY(start >= 0);
    const int end = source.indexOf(QStringLiteral("void Widget::keepLeftGroup("), start);
    QVERIFY(end > start);
    const QString deletes = source.mid(start, end - start);
    int at = -1;
    for (const char* const step :
         {"files = history->chatFiles(groupId);", "history->removeChatHistory(groupId);",
          "core->dropGroupFileArrivals(static_cast<int>(g->getId()));",
          "if (file.direction == ToxFile::SENDING) { core->cancelGroupFileSend(file.fileId); }",
          "discardGroup(g, false, true);",
          "Air::ChatFiles::removeGone(*history, groupId, files,"}) {
        const int found = deletes.indexOf(QLatin1String(step));
        QVERIFY2(found > at, step);
        at = found;
    }
}

/**
 * KHANDAQ (16.12.2026): Remove of a contact with its history takes from the disk by the same rule a
 * file of theirs that came whole, and what came of one that did not: the part its transfer wrote,
 * as it left it, also where they chose. A file whose place they chose, a part changed since and a
 * file whose row keeps no stamp (one that came before) stay.
 */
void TestHistory::aContactThatGoesTakesWhatCameOfItsFiles()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString mediaRoot = dir.path() + QStringLiteral("/media/");
    QVERIFY(QDir().mkpath(dir.filePath(QStringLiteral("Downloads"))));
    const QString came = dir.filePath(QStringLiteral("Downloads/came.jpg"));
    const QString chosen = dir.filePath(QStringLiteral("Downloads/chosen.jpg"));
    const QString older = dir.filePath(QStringLiteral("Downloads/older.jpg"));
    const QString part = Air::partFilePath(dir.filePath(QStringLiteral("Downloads/film.mkv")));
    const QString chosenPart = Air::partFilePath(dir.filePath(QStringLiteral("Downloads/talk.mkv")));
    const QString otherPart = Air::partFilePath(dir.filePath(QStringLiteral("Downloads/song.mp3")));
    const QStringList all{came, chosen, older, part, chosenPart, otherPart};
    for (const QString& path : all) {
        QFile made(path);
        QVERIFY(made.open(QIODevice::WriteOnly));
        QCOMPARE(made.write("fifteen bytes.."), qint64(15));
    }
    const QDateTime day = QDateTime::fromMSecsSinceEpoch(1764583200000);
    QVector<QByteArray> ids;
    for (const QString& path : all) {
        const QByteArray id = fileId.left(31) + char('0' + ids.size());
        history->addNewFileMessage(maryam, id, QFileInfo(path).fileName(), path, 15, maryam,
                                   day.addSecs(ids.size()), QStringLiteral("Maryam"),
                                   ToxFile::RECEIVING);
        ids.append(id);
    }
    letRowsIn();
    // As ChatHistory keeps a file of a person: whole, what it was then; under way, what its part was.
    history->setFileFinished(ids[0], true, came, History::stampRecord(Air::fileStampAt(came)));
    history->setFileFinished(ids[1], true, chosen,
                             History::stampRecord(Air::fileStampAt(chosen), true));
    history->setFileFinished(ids[2], true, older, QByteArray(32, 'h'));
    history->setFileUnderway(maryam, ids[3], part, Air::fileStampAt(part), false);
    history->setFileUnderway(maryam, ids[4], chosenPart, Air::fileStampAt(chosenPart), true);
    // A part other than the one its transfer left there.
    ToxFile::Stamp left = Air::fileStampAt(otherPart);
    left.bytes = 7;
    history->setFileUnderway(maryam, ids[5], otherPart, left, false);
    history->sync();

    const QVector<History::ChatFile> files = history->chatFiles(maryam);
    QCOMPARE(files.size(), all.size());
    QVERIFY(Air::ChatFiles::removeGone(*history, maryam, files, mediaRoot).isEmpty());

    history->removeChatHistory(maryam);
    QStringList removed = Air::ChatFiles::removeGone(*history, maryam, files, mediaRoot);
    removed.sort();
    QStringList expected{came, part, chosenPart};
    expected.sort();
    QCOMPARE(removed, expected);
    for (const QString& path : all) {
        QCOMPARE(QFile::exists(path), !expected.contains(path));
    }
}

/**
 * KHANDAQ (16.12.2026): Remove of a contact, in the menu and in the dossier, reads the files of the
 * conversation while their rows are there, and takes from the disk what goes once the contact went
 * with its transfers.
 */
void TestHistory::theWidgetTakesTheFilesOfAContactItRemovesWithItsHistory()
{
    QFile widget(QStringLiteral(KHANDAQ_REPOSITORY "/khandaq-desktop/src/widget/widget.cpp"));
    QVERIFY(widget.open(QIODevice::ReadOnly));
    const QString source = QString::fromUtf8(widget.readAll()).simplified();
    const auto body = [&source](const char* head) {
        const int start = source.indexOf(QLatin1String(head));
        const int end = source.indexOf(QStringLiteral("void Widget::"), start + 1);
        return start < 0 || end < 0 ? QString() : source.mid(start, end - start);
    };
    const QString takes = body("void Widget::forgetAndDropFriend(Friend* f, bool removeHistory) {");
    QVERIFY(!takes.isEmpty());
    int at = -1;
    for (const char* const step :
         {"if (removeHistory && history) { files = history->chatFiles(gone); }",
          "forgetFriend(*f, removeHistory);", "dropFriend(f, false);",
          "Air::ChatFiles::removeGone(*history, gone, files,"}) {
        const int found = takes.indexOf(QLatin1String(step));
        QVERIFY2(found > at, step);
        at = found;
    }
    QVERIFY(body("void Widget::removeFriend(Friend* f, bool fake) {")
                .contains(QStringLiteral("forgetAndDropFriend(f, ask.removeHistory());")));
    QVERIFY(body("void Widget::removeConfirmedFriend(const ToxPk& friendPk) {")
                .contains(QStringLiteral("forgetAndDropFriend(f, true);")));
    QCOMPARE(source.count(QStringLiteral("forgetFriend(*f,")), 1);
}

/**
 * KHANDAQ (17.12.2026, docs/AUTO-DELETE.md section 7, rule 6): what shows or plays a file that goes
 * lets go of it right before it goes, and of no file that stays.
 */
void TestHistory::whatShowsAFileThatGoesLetsGoOfItFirst()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString came = dir.filePath(QStringLiteral("came.jpg"));
    const QString kept = dir.filePath(QStringLiteral("kept.jpg"));
    for (const QString& path : {came, kept}) {
        QFile made(path);
        QVERIFY(made.open(QIODevice::WriteOnly));
        QCOMPARE(made.write("fifteen bytes.."), qint64(15));
    }
    const QDateTime day = QDateTime::fromMSecsSinceEpoch(1764583200000);
    const QByteArray cameId = fileId.left(31) + 'a';
    const QByteArray keptId = fileId.left(31) + 'b';
    history->addNewFileMessage(family, cameId, QStringLiteral("came.jpg"), came, 15, maryam, day,
                               QStringLiteral("Maryam"), ToxFile::RECEIVING);
    history->addNewFileMessage(family, keptId, QStringLiteral("kept.jpg"), kept, 15, maryam,
                               day.addSecs(1), QStringLiteral("Maryam"), ToxFile::RECEIVING);
    letRowsIn();
    history->setFileFinished(cameId, true, came, History::stampRecord(Air::fileStampAt(came)));
    history->setFileFinished(keptId, true, kept, QByteArray("hash"));
    history->sync();
    const QVector<History::ChatFile> files = history->chatFiles(family);
    history->removeChatHistory(family);

    QStringList letGo;
    const QStringList removed = Air::ChatFiles::removeGone(
        *history, family, files, dir.path() + QStringLiteral("/media/"),
        [&letGo](const QString& path) {
            if (QFile::exists(path)) {
                letGo.append(path);
            }
        });
    QCOMPARE(removed, QStringList{came});
    QCOMPARE(letGo, QStringList{came});
    QVERIFY(!QFile::exists(came));
    QVERIFY(QFile::exists(kept));
}

/**
 * KHANDAQ (17.12.2026): every chat log of a person and of a group knows where the app keeps its
 * copies and what lets go of a file (ChatHistory::setFilesGo), so Clear history and Delete of a
 * person's chat take its files; a group deleted and a contact removed let go of theirs first.
 */
void TestHistory::theWidgetLetsEveryChatTakeItsFilesAndLetsGoOfThem()
{
    QFile widget(QStringLiteral(KHANDAQ_REPOSITORY "/khandaq-desktop/src/widget/widget.cpp"));
    QVERIFY(widget.open(QIODevice::ReadOnly));
    const QString source = QString::fromUtf8(widget.readAll()).simplified();
    const auto body = [&source](const char* head) {
        const int start = source.indexOf(QLatin1String(head));
        const int end = source.indexOf(QStringLiteral("void Widget::"), start + 1);
        return start < 0 || end < 0 ? QString() : source.mid(start, end - start);
    };
    const QString tells = QStringLiteral(
        "chatHistory->setFilesGo(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()), letGoOfFile);");
    QVERIFY(body("void Widget::addFriend(uint32_t friendId, const ToxPk& friendPk) {").contains(tells));
    QVERIFY(body("Group* Widget::createGroup(uint32_t groupnumber, const GroupId& groupId, "
                 "const QString* leftName) {")
                .contains(tells));
    for (const char* const taken : {"Air::ChatFiles::removeGone(*history, groupId, files, "
                                    "Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()), letGoOfFile);",
                                    "Air::ChatFiles::removeGone(*history, gone, files, "
                                    "Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()), letGoOfFile);"}) {
        QVERIFY2(source.contains(QLatin1String(taken)), taken);
    }
}

int main(int argc, char* argv[])
{
    // The settings need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // Settings reads and creates its folder under the home folder: a scratch one, not the user's.
    QTemporaryDir home;
    if (!home.isValid()) {
        return 1;
    }
    qputenv("HOME", home.path().toLocal8Bit());
    QApplication app(argc, argv);
    TestHistory test;
    return QTest::qExec(&test, argc, argv);
}

#include "history_test.moc"
