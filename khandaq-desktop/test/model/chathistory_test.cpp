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

#include "src/model/chathistory.h"
#include "src/chatlog/chatalbums.h"
#include "src/chatlog/chatsearchstepper.h"
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/displayorder.h"
#include "src/core/core.h"
#include "src/core/groupid.h"
#include "src/core/icoregroupmessagesender.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airattachments.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airwrittentime.h"
#include "src/model/chatbadgebook.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/groupmessagedispatcher.h"
#include "src/model/message.h"
#include "src/model/owngroupledger.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/history.h"
#include "src/model/air/airresumelog.h"
#include "src/model/air/airvideomessage.h"
#include "src/persistence/settings.h"
#include "src/widget/tool/imessageboxmanager.h"

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoreidhandler.h"
#include "mock/mockcoresettings.h"
#include "mock/mockgroupquery.h"

#include <QApplication>
#include <QDateTime>
#include <QDir>
#include <QElapsedTimer>
#include <QHash>
#include <QSet>
#include <QTemporaryDir>
#include <QTemporaryFile>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <QHash>
#include <QSet>

#include <algorithm>
#include <memory>
#include <set>
#include <utility>
#include <vector>

namespace {
const GroupId family{QByteArray(GroupId::size, 'g')};
const ToxPk maryam{QByteArray(ToxPk::size, 'm')};
const ToxPk yusuf{QByteArray(ToxPk::size, 'y')};
/** Our key in the group, as Core::getGroupSelfPublicKey gives it. */
const ToxPk groupSelf{QByteArray(ToxPk::size, 's')};
/** KHANDAQ (inbox #74): the key a group gave us before a leave, and the one after a join again. */
const ToxPk oldSelf{QByteArray(ToxPk::size, 'o')};
const ToxPk newSelf{QByteArray(ToxPk::size, 'n')};
const QByteArray fileId{"0123456789abcdef0123456789abcdef"};

using Anchor = Air::MessageEffect::Anchor;
using Change = SessionChatLog::EffectResult::Change;

/** The head of a reply to Amina's "See you at five" of the shared vectors (SPEC 28.11, item 2). */
QString replyHeadTo(const QString& name)
{
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("A1B2C3D4");
    meta.timeMs = 1795867200000;
    meta.authorName = name;
    meta.words = QStringLiteral("See you at five");
    return Air::replyHead(meta);
}

/** A reply of a file (0x45 or 191), as Air::readGroupFileReplyPacket reads it. */
Air::FileReply fileReplyOf(const QByteArray& id, const QString& head)
{
    Air::FileReply reply;
    reply.fileId = id;
    reply.head = head;
    return reply;
}

/**
 * A file of the group as it is offered, before anything of it came or went; number tells it from
 * the other transfers, as toxcore numbers them.
 */
ToxFile offeredFile(uint32_t number, const QByteArray& id, const QString& name,
                    ToxFile::FileDirection direction)
{
    ToxFile file(number, 0, name, QStringLiteral("/files/") + name, 1234, direction);
    file.resumeFileId = id;
    file.status = ToxFile::INITIALIZING;
    return file;
}

/** KHANDAQ (30.11.2026): the id a group gave a text, as a delivery receipt names it. */
uint32_t wireNumber(const QByteArray& wireId)
{
    uint32_t number = 0;
    for (const char byte : wireId) {
        number = (number << 8) | static_cast<uint8_t>(byte);
    }
    return number;
}

/** A deletion by its author (packet 0x42), as Air::readGroupPacket reads it. */
Air::MessageEffect deletionOf(Anchor anchor, const QByteArray& anchorId)
{
    Air::MessageEffect effect;
    effect.kind = Air::MessageEffect::Kind::Delete;
    effect.anchor = anchor;
    effect.anchorId = anchorId;
    return effect;
}

/**
 * KHANDAQ (01.12.2026): a member's reaction (packet 0x43) to the text of author with that id, sent
 * at time, as Air::readGroupPacket reads it; an empty effect when it reads none.
 */
Air::MessageEffect groupReactionOf(const ToxPk& author, quint32 messageId, const QString& emoji,
                                   bool add, quint32 time)
{
    Air::MessageEffect effect;
    if (!Air::readGroupPacket(Air::groupReactionPacket(Anchor::Text, Air::groupWireId(messageId),
                                                       author.getByteArray(), time, emoji, add),
                              &effect)) {
        return Air::MessageEffect();
    }
    return effect;
}

/** What AirLocal keeps between the starts of the app, in memory for every start of a test. */
class MemoryEntryStore : public Air::EntryMarksStore
{
public:
    Air::EntryMarks entryMarks(const QString& key) const override
    {
        return marks.value(key);
    }
    void setEntryMarks(const QString& key, const Air::EntryMarks& kept) override
    {
        if (kept.isEmpty()) {
            marks.remove(key);
        } else {
            marks.insert(key, kept);
        }
    }
    QByteArray wireId(const QString& key) const override
    {
        return wires.value(key);
    }
    void setWireId(const QString& key, const QByteArray& id) override
    {
        if (id.isEmpty()) {
            wires.remove(key);
        } else {
            wires.insert(key, id);
        }
    }
    /** KHANDAQ (K-01): AirLocal keeps the newest ids only (wireLimit): all of them go. */
    void forgetWireIds()
    {
        wires.clear();
    }
    bool isRelayed(const QString& key) const override
    {
        return relayed.contains(key);
    }
    void markRelayed(const QString& key) override
    {
        relayed.insert(key);
    }
    Air::PrivateEntry privateEntry(const QString& key) const override
    {
        return privates.value(key);
    }
    void markPrivateEntry(const QString& key, const Air::PrivateEntry& entry) override
    {
        privates.insert(key, entry);
    }
    QString fileReply(const QString& key) const override
    {
        return fileReplies.value(key);
    }
    void setFileReply(const QString& key, const QString& head) override
    {
        if (head.isEmpty()) {
            fileReplies.remove(key);
        } else {
            fileReplies.insert(key, head);
        }
    }
    QString knownMemberName(const QString& groupKey, const QString& memberKey) const override
    {
        return knownNames.value(groupKey + QLatin1Char('/') + memberKey.toUpper());
    }
    QStringList confirmers(const QString& key) const override
    {
        return confirmed.value(key);
    }
    void setConfirmers(const QString& key, const QStringList& members) override
    {
        if (members.isEmpty()) {
            confirmed.remove(key);
        } else {
            confirmed.insert(key, members);
        }
    }
    /** KHANDAQ (inbox #76): the group listed the member last under name (Air::LocalStore). */
    void knowMember(const QString& groupKey, const QString& memberKey, const QString& name)
    {
        knownNames.insert(groupKey + QLatin1Char('/') + memberKey.toUpper(), name);
    }
    /** KHANDAQ (inbox #76): the members known here left. */
    void forgetMembers()
    {
        knownNames.clear();
    }

private:
    QHash<QString, Air::EntryMarks> marks;
    QHash<QString, QByteArray> wires;
    QSet<QString> relayed;
    QHash<QString, Air::PrivateEntry> privates;
    QHash<QString, QString> fileReplies;
    QHash<QString, QString> knownNames;
    QHash<QString, QStringList> confirmed;
};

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

/** A group that takes every text at once, and counts what went to it; the receipts go nowhere. */
class TakingGroupSender : public ICoreGroupMessageSender
{
public:
    SendResult sendGroupAction(int groupId, const QString& message, uint32_t& wireId) override
    {
        return sendGroupMessage(groupId, message, wireId);
    }
    SendResult sendGroupMessage(int groupId, const QString& message, uint32_t& wireId) override
    {
        std::ignore = groupId;
        // KHANDAQ (inbox #137): a group that takes nothing now, as one not connected yet.
        if (!takes) {
            wireId = 0;
            return SendResult::NotReady;
        }
        sent.append(message);
        wireId = ++lastWireId;
        return SendResult::Sent;
    }
    void sendGroupDeliveryReceipt(int groupId, const ToxPk& author, uint32_t messageId) override
    {
        std::ignore = groupId;
        std::ignore = author;
        std::ignore = messageId;
        ++receipts;
    }
    ToxPk getGroupSelfPublicKey(int groupId) const override
    {
        std::ignore = groupId;
        return selfKeyInGroup;
    }
    /** KHANDAQ (MSG-35): a packet to the whole group, kept. */
    bool sendGroupCustomPacket(int groupId, const QByteArray& packet) override
    {
        std::ignore = groupId;
        packets.append(packet);
        return true;
    }

    /** The texts the group was given, and how many receipts went to it. */
    QStringList sent;
    /** KHANDAQ (MSG-35): the packets the group was given. */
    QList<QByteArray> packets;
    int receipts = 0;
    /** KHANDAQ (inbox #74): the key the group knows us by; none unless a test gives one. */
    ToxPk selfKeyInGroup;
    /** KHANDAQ (inbox #137): whether the group takes the texts now; it does unless a test says. */
    bool takes = true;

private:
    uint32_t lastWireId = 0;
};

/** Hands every message on and hears nothing back: each waits, as for a person who is away. */
class WaitingDispatcher : public IMessageDispatcher
{
public:
    std::pair<DispatchedMessageId, DispatchedMessageId> sendMessage(bool isAction,
                                                                    const QString& content) override
    {
        Message message;
        message.isAction = isAction;
        message.content = content;
        return send(message);
    }
    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendExtendedMessage(const QString& content, ExtensionSet extensions) override
    {
        Message message;
        message.content = content;
        message.extensionSet = extensions;
        return send(message);
    }
    bool cancelMessage(DispatchedMessageId id) override
    {
        cancelled.append(id);
        return true;
    }
    /** KHANDAQ (parity MSG-03): every message waits unsent here until a test says it went. */
    bool isWaiting(DispatchedMessageId id) override
    {
        return went.count(id) == 0;
    }
    bool changeWaiting(DispatchedMessageId id, const QString& content) override
    {
        if (!isWaiting(id)) {
            return false;
        }
        changed.insert(id, content);
        return true;
    }

    /** What the log took back from this dispatcher, in order. */
    QVector<DispatchedMessageId> cancelled;
    /** KHANDAQ (parity MSG-03): the messages that went, and the words those that wait have now. */
    std::set<DispatchedMessageId> went;
    QMap<DispatchedMessageId, QString> changed;

private:
    std::pair<DispatchedMessageId, DispatchedMessageId> send(Message message)
    {
        message.timestamp = QDateTime::currentDateTime();
        const DispatchedMessageId id = nextId++;
        emit messageSent(id, message);
        return {id, id};
    }

    DispatchedMessageId nextId{0};
};

} // namespace

/**
 * KHANDAQ (group notify parity, 2026-11-20): what the conversation of a group tells the window of
 * the texts a member relays from its history, on a real database. One that joins the conversation
 * is told once (ChatHistory::syncedMessageAdded), and the window counts it as unread; one the
 * history keeps already, live or relayed in an earlier run, joins nothing and is not told.
 * KHANDAQ (beta feedback 2026-11-22): nor does one its author deleted.
 */
class TestChatHistory : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanup();
    void cleanupTestCase();
    void aRelayedTextIsToldOnceItJoinsTheConversation();
    void aRelayedTextTheHistoryKeepsIsNotToldAgain();
    void aRelayedTextNamesNobodyUntilItsAuthorsCopyAfterARestartToo();
    void aCopyFromItsAuthorInThisRunNamesTheEntryOnceAndTellsNothing();
    void aMemberIsNamedOnEachEntryByTheNameTheyHaveNow();
    void aMemberIsKnownNowAsListedKeptOrInTheHistory();
    void aCopyOfADeletedTextIsNotShownAgain();
    void aDeletionOfMessagesNotLoadedErasesThemInTheHistory();
    void aDeletedMessageIsKeptForTheRepliesToItAfterARestart();
    void aQuoteFindsAMessageTheConversationHasNotLoaded();
    void aQuoteAmongThousandsLoadsNothing();
    void aQuoteOfCommonWordsAsksTheHistoryLittle();
    void aPrivateMessageNeverGoesToTheGroup();
    void aFileReplyGoesToTheFileOfItsSenderAndStays();
    void aFileReplyBeforeItsFileWaitsForIt();
    void aFileOfAMemberStandsWhereItsOfferCame();
    void aFileOfAMemberIsShownByWhenItWasSentAndStandsWhereItCame();
    void aTextThatWaitedIsShownByWhenItWasWrittenAndStandsWhereItCame();
    void aPacketBeforeItsTextDatesItWhenItComesWithinAMinute();
    void onlyItsAuthorsFirstPacketForThatTextDatesIt();
    void aRowRelayedFromTheHistoryKeepsItsRecordsTime();
    void ourTextAStartSendsAgainSaysWhenItWasWritten();
    void theItemsOfAMembersAlbumAreOneEntryInTheirOrder();
    void ourFileSentAsAReplyKeepsIt();
    void aFileWithTheIdOfOursKeepsItsOwnReply();
    void aReplyKeptByTheFirstBuildsStillReads();
    void anEditOfOursKeepsTheQuoteAndStaysEdited();
    void aPlaceKeepsItsWordsLiveRelayedAndAfterARestart();
    void anEntryThatGoesTellsItsTime();
    void aMemberConfirmsOurTextOnceAfterARestartToo();
    void aConversationWithoutItsHistoryKeepsNoConfirmer();
    void ourTextRelayedBackAfterALeaveIsOursSentAndSilent();
    void ourTextKeptHereIsShownOnceUnderAKeyWeHad();
    void aTextUnderAKeyWeHadThatTheLedgerDoesNotHoldNamesNobody();
    void theLedgerTakesOurTextsFromTheHistoryOnce();
    void theKeysWeHadComeBackAtTheNextStart();
    void aRelayedTextStandsAtItsTimeAfterARestart();
    void aReactionThatComesAgainChangesNothingAfterARestartToo();
    void aReactionToOurTextNotLoadedIsToldAndKeptInAGroup();
    void aReactionToAMessageNotLoadedIsKeptBetweenTwoPeople();
    void aGroupKeepsTheMarksOfOurKeyUntilTheyAreSeen();
    void theMarksOfTheChatListComeBackAfterARestart();
    void aRelayedCopyOfAnEditedTextChangesNothingAfterARestart();
    void aClearedConversationIsEmptyAndGoesOn();
    void aPersonsHistoryClearsWithWhatWaitsForThem();
    void deleteTakesBackATextThatWaitsAndItNeverGoes();
    void aTextThatNeverLeftChangesInPlace();
    void whatAMemberCouldRelayStaysCleared();
    void aFileUnderWayStaysWhenTheConversationIsCleared();
    void aFileOfAMemberUnderWayAtTheCloseSaysSoAfterARestart();
    void ourGroupFileThatDidNotGoWholeWaitsAgainAfterARestart();
    void ourCircleQueuedForAGroupStillWaitsAfterARestart();
    void ourVoiceNoteQueuedForAGroupStillWaitsAfterARestart();
    void theSystemMessagesGoAndTheLaterOnesStay();
    void itsFilesAreThoseOfItsHistoryLoadedOrNot();
    void whatCameLiveAndOursAreFirstHandWhatWasRelayedIsNot();
    void aFileThatCameStandsAfterTheTextsBeforeIt();
    void aFileOfTheGroupKeepsWhatItWasWhenItEnded();
    void ourTextAStartSendsAgainIsFirstHandOnceItGoes();
    void aFileOfTheHistoryStandsAtItsOwnTime();
    void ourOldFileOfferedAgainMovesItsEntry();
    void aFileAnotherMemberRelayedNamesNobodyAfterARestartToo();
    void aPlaceFiveThousandBackIsFoundWithoutLoadingTheHistory();
    void theFileOfAnEntryAtItsEndIsLetGoBeforeItGoes();
    void theSearchLooksThroughTheHistoryNotLoaded();
    void theSearchStepsALateFileOfAMemberWhereItCame();
    void aSearchOfTwentyThousandLooksOffTheMainThread();
    void aPlaceThePersonChoseStaysWithAnInterruptedFileAfterARestart();
    void aFileOfAPersonKeepsWhatItWasWhenItCameWhole();
    void clearHistoryTakesTheFilesThatGoWithIt();

private:
    /** The conversation of the group as a start of the app makes it, on the same database. */
    void open();

    SilentMessageBoxes messageBoxes;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<QTemporaryFile> file;
    std::shared_ptr<RawDatabase> database;
    std::shared_ptr<History> history;
    FriendList friendList;
    GroupList groupList;
    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    TakingGroupSender groupSender;
    MemoryEntryStore entryStore;
    std::unique_ptr<MessageProcessor::SharedParams> processorParams;
    std::unique_ptr<Group> group;
    std::unique_ptr<GroupMessageDispatcher> dispatcher;
    std::unique_ptr<ChatHistory> chatHistory;
    /** The relayed texts the conversation told of, in order. */
    std::vector<std::pair<ToxPk, Message>> told;
};

void TestChatHistory::initTestCase()
{
    // As Nexus does at start: the rows the database put in reach the history through a queue.
    qRegisterMetaType<RowId>("RowId");
    // KHANDAQ (inbox #74): and the keys Core notes reach OwnGroupLedger through one.
    qRegisterMetaType<ToxPk>("ToxPk");
    settings.reset(new Settings(messageBoxes));
    settings->setEnableLogging(true);
    processorParams.reset(
        new MessageProcessor::SharedParams(tox_max_message_length(), 10 * 1024 * 1024));
}

void TestChatHistory::init()
{
    file.reset(new QTemporaryFile());
    QVERIFY(file->open());
    file->close();
    database = std::make_shared<RawDatabase>(file->fileName(), QString(), QByteArray());
    history = std::make_shared<History>(database, *settings, messageBoxes);
    QVERIFY(history->isValid());
    group.reset(new Group(0, family, QStringLiteral("Family"), false, QStringLiteral("me"),
                          groupQuery, idHandler, friendList));
    groupSender.selfKeyInGroup = ToxPk();
    groupSender.takes = true;
    groupSender.packets.clear();
    // KHANDAQ (inbox #74): kept, whatever a test that turned it off left.
    settings->setEnableLogging(true);
    open();
}

void TestChatHistory::cleanup()
{
    // As Widget::removeGroup: what the history still has queued runs before the conversation goes.
    if (history) {
        history->sync();
    }
    chatHistory.reset();
    dispatcher.reset();
    group.reset();
    history.reset();
    database.reset();
    file.reset();
}

void TestChatHistory::cleanupTestCase()
{
    settings.reset();
}

void TestChatHistory::open()
{
    // As Widget::removeGroup: what the history still has queued runs before the conversation goes,
    // and the conversation, which holds the dispatcher by reference, goes before the dispatcher.
    history->sync();
    chatHistory.reset();
    dispatcher.reset(new GroupMessageDispatcher(*group, MessageProcessor(*processorParams),
                                                idHandler, groupSender));
    chatHistory.reset(new ChatHistory(*group, history.get(), idHandler, *settings, *dispatcher,
                                      friendList, groupList, &entryStore));
    told.clear();
    connect(chatHistory.get(), &ChatHistory::syncedMessageAdded, this,
            [this](const ToxPk& author, const Message& message) {
                // Told once it is in the conversation, which the row of the group reads.
                const ChatLogItem& newest = chatHistory->at(chatHistory->getNextIdx() - 1);
                QVERIFY(newest.getContentType() == ChatLogItem::ContentType::message);
                QCOMPARE(newest.getContentAsMessage().message.content, message.content);
                told.emplace_back(author, message);
            });
}

void TestChatHistory::aRelayedTextIsToldOnceItJoinsTheConversation()
{
    const QDateTime written = QDateTime::currentDateTime().addSecs(-10 * 60);
    const size_t before = chatHistory->getNextIdx().get();
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Salam"), 0x0A0B0C0D, written);
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(told[0].first, maryam);
    QCOMPARE(told[0].second.content, QStringLiteral("Salam"));
    QCOMPARE(told[0].second.timestamp, written);
    QCOMPARE(chatHistory->getNextIdx().get(), before + 1);

    // Ours never comes back as theirs: the dispatcher drops it, and nothing is told.
    dispatcher->onSyncedMessageReceived(idHandler.getSelfPublicKey(), QStringLiteral("Ours"),
                                        0x0A0B0C0E, written);
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(chatHistory->getNextIdx().get(), before + 1);
}

void TestChatHistory::aRelayedTextTheHistoryKeepsIsNotToldAgain()
{
    // A text that came live, then a member relays it: the history keeps it already.
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Live words"), 7);
    history->sync();
    const size_t afterLive = chatHistory->getNextIdx().get();
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Live words"), 7,
                                        QDateTime::currentDateTime().addSecs(-1));
    QVERIFY(told.empty());
    QCOMPARE(chatHistory->getNextIdx().get(), afterLive);

    // A relayed text told in one run is not told again in the next.
    const QDateTime written = QDateTime::currentDateTime().addSecs(-20 * 60);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Relayed"), 8, written);
    QCOMPARE(told.size(), size_t{1});
    open();
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Relayed"), 8, written);
    QVERIFY(told.empty());

    // Other words of theirs are news.
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Relayed too"), 9, written.addSecs(1));
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(told[0].second.content, QStringLiteral("Relayed too"));
}

/**
 * KHANDAQ (K-01, 29.11.2026, inbox #72): a text another member relayed is kept under "Author not
 * confirmed", one its author relayed under the author; so after a restart too, by the mark the
 * history keeps, which also keeps the id the group gave it when the entry store let it go. A copy
 * the author relays after the restart proves the entry: it takes the name, for good, and nothing
 * shows or is told. Matched by author, id and words. KHANDAQ (K-01, 30.11.2026): only the copies
 * the author relayed are confirmed to her, the one that proves the entry after the restart once.
 */
void TestChatHistory::aRelayedTextNamesNobodyUntilItsAuthorsCopyAfterARestartToo()
{
    const int receipts = groupSender.receipts;
    const QDateTime written = QDateTime::currentDateTime().addSecs(-10 * 60);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Salam"), 0x0A0B0C0D, written);
    const ChatLogIdx salam{chatHistory->getNextIdx().get() - 1};
    QVERIFY(chatHistory->at(salam).isAuthorUnconfirmed());
    QCOMPARE(groupSender.receipts, receipts);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Her own"), 0x0A0B0C0E,
                                        written.addSecs(1), true);
    const ChatLogIdx own{chatHistory->getNextIdx().get() - 1};
    QVERIFY(!chatHistory->at(own).isAuthorUnconfirmed());
    QCOMPARE(told.size(), size_t{2});
    QCOMPARE(groupSender.receipts, receipts + 1);

    history->sync();
    entryStore.forgetWireIds();
    open();
    QVERIFY(chatHistory->at(salam).isAuthorUnconfirmed());
    QCOMPARE(chatHistory->at(salam).getContentAsMessage().message.wireId,
             Air::groupWireId(0x0A0B0C0D));
    QVERIFY(!chatHistory->at(own).isAuthorUnconfirmed());
    const size_t count = chatHistory->getNextIdx().get();

    // Another member's copy after the restart proves nothing and shows nothing; nor does a copy of
    // hers with other words or another id, or one of another author.
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Salam"), 0x0A0B0C0D, written);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Salam!"), 0x0A0B0C0D, written,
                                        true);
    QCOMPARE(chatHistory->confirmRelayedAuthor(maryam, Air::groupWireId(0x0A0B0C0F),
                                               QStringLiteral("Salam")),
             0);
    QCOMPARE(chatHistory->confirmRelayedAuthor(yusuf, Air::groupWireId(0x0A0B0C0D),
                                               QStringLiteral("Salam")),
             0);
    QVERIFY(chatHistory->at(salam).isAuthorUnconfirmed());
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(told[0].second.content, QStringLiteral("Salam!"));
    told.clear();
    const size_t withOtherWords = chatHistory->getNextIdx().get();
    QCOMPARE(withOtherWords, count + 1);
    // The words she relayed are a text of hers, confirmed; another member's copy is not.
    QCOMPARE(groupSender.receipts, receipts + 2);

    // Her own copy, relayed by her after the restart: the entry takes her name, nothing else; the
    // dispatcher confirms it, once, and the history's proof sends nothing more.
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Salam"), 0x0A0B0C0D, written,
                                        true);
    QVERIFY(!chatHistory->at(salam).isAuthorUnconfirmed());
    QVERIFY(told.empty());
    QCOMPARE(chatHistory->getNextIdx().get(), withOtherWords);
    QCOMPARE(groupSender.receipts, receipts + 3);

    // And keeps it.
    open();
    QVERIFY(!chatHistory->at(salam).isAuthorUnconfirmed());
    QVERIFY(!chatHistory->at(own).isAuthorUnconfirmed());
}

/**
 * KHANDAQ (K-01, 29.11.2026, inbox #72): in the run it came in, the author's own copy of a relayed
 * text (Core::groupSyncedTextProved) names its entry once, updates it, and adds and tells nothing:
 * the entry counted as unread once, and alerts nobody. It stays named after a restart.
 */
void TestChatHistory::aCopyFromItsAuthorInThisRunNamesTheEntryOnceAndTellsNothing()
{
    const QDateTime written = QDateTime::currentDateTime().addSecs(-5 * 60);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Salam"), 0x0A0B0C0D, written);
    const ChatLogIdx salam{chatHistory->getNextIdx().get() - 1};
    QVERIFY(chatHistory->at(salam).isAuthorUnconfirmed());
    told.clear();
    std::vector<ChatLogIdx> updated;
    connect(chatHistory.get(), &IChatLog::itemUpdated, this,
            [&updated](ChatLogIdx idx) { updated.push_back(idx); });

    QCOMPARE(chatHistory->confirmRelayedAuthor(maryam, Air::groupWireId(0x0A0B0C0D),
                                               QStringLiteral("Salam")),
             1);
    QVERIFY(!chatHistory->at(salam).isAuthorUnconfirmed());
    QCOMPARE(updated, std::vector<ChatLogIdx>{salam});
    QVERIFY(told.empty());
    QCOMPARE(chatHistory->getNextIdx().get(), salam.get() + 1);
    QCOMPARE(chatHistory->confirmRelayedAuthor(maryam, Air::groupWireId(0x0A0B0C0D),
                                               QStringLiteral("Salam")),
             0);

    open();
    QVERIFY(!chatHistory->at(salam).isAuthorUnconfirmed());
}

/**
 * KHANDAQ (inbox #76, 29.11.2026): a member who renames themselves is named so on each entry of
 * theirs: on those shown, the moment they do, texts and files, and on those of the history after a
 * restart. One who goes keeps the name shown; after a restart, while toxcore does not list them,
 * the name the group listed them with last (the members known here, #365); once nothing here knows
 * them, each entry keeps the name it was kept with. An entry whose author nothing proved names
 * nobody still.
 */
void TestChatHistory::aMemberIsNamedOnEachEntryByTheNameTheyHaveNow()
{
    // toxcore lists her under a link at first.
    group->updateUsername(maryam, QStringLiteral("t.me/maryam"));
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Salam"), 7);
    const ChatLogIdx salam{chatHistory->getNextIdx().get() - 1};
    // KHANDAQ (names, 30.11.2026): cleaned, as every name (NAMES.md §5).
    QCOMPARE(chatHistory->at(salam).getDisplayName(), QStringLiteral("t me maryam"));
    // Yusuf keeps the app's own name: the members show him by the end of his key.
    group->updateUsername(yusuf, QStringLiteral("Khandaq"));
    const QString yusufLabel = QStringLiteral("Member #") + yusuf.toString().right(6).toUpper();
    QCOMPARE(group->resolveToxPk(yusuf), yusufLabel);
    dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Wa alaikum"), 9);
    const ChatLogIdx his{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(his).getDisplayName(), yusufLabel);
    chatHistory->onFileUpdated(maryam, offeredFile(2, fileId, QStringLiteral("photo.jpg"),
                                                   ToxFile::RECEIVING));
    const ChatLogIdx photo{chatHistory->getNextIdx().get() - 1};
    QVERIFY(chatHistory->at(photo).getContentType() == ChatLogItem::ContentType::fileTransfer);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Relayed"), 0x0A0B0C0D,
                                        QDateTime::currentDateTime().addSecs(-60));
    const ChatLogIdx relayed{chatHistory->getNextIdx().get() - 1};
    QVERIFY(chatHistory->at(relayed).isAuthorUnconfirmed());
    std::vector<ChatLogIdx> updated;
    // The entries the conversation paints again; open() makes a new one, watched again.
    const auto watchUpdates = [this, &updated]() {
        connect(chatHistory.get(), &IChatLog::itemUpdated, this,
                [&updated](ChatLogIdx idx) { updated.push_back(idx); });
    };
    watchUpdates();

    // She renames herself while the conversation is open: what it shows takes the name at once.
    group->updateUsername(maryam, QStringLiteral("Maryam"));
    for (const ChatLogIdx idx : {salam, photo}) {
        QCOMPARE(chatHistory->at(idx).getDisplayName(), QStringLiteral("Maryam"));
        QVERIFY(std::find(updated.begin(), updated.end(), idx) != updated.end());
    }
    // Yusuf's entry, whose name stays, is not painted again.
    QCOMPARE(chatHistory->at(his).getDisplayName(), yusufLabel);
    QVERIFY(std::find(updated.begin(), updated.end(), his) == updated.end());
    QVERIFY(chatHistory->at(relayed).isAuthorUnconfirmed());
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Again"), 8);
    const ChatLogIdx again{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(again).getDisplayName(), QStringLiteral("Maryam"));

    // After a restart, the entries kept under the link take it too.
    open();
    watchUpdates();
    for (const ChatLogIdx idx : {salam, photo, again}) {
        QCOMPARE(chatHistory->at(idx).getDisplayName(), QStringLiteral("Maryam"));
    }
    QVERIFY(chatHistory->at(relayed).isAuthorUnconfirmed());

    // She goes offline before the members known here took her new name
    // (GroupChatForm::refreshMembers keeps them later): what is shown keeps the newer one.
    entryStore.knowMember(family.toString(), maryam.toString(), QStringLiteral("t.me/maryam"));
    updated.clear();
    group->regeneratePeerList();
    QVERIFY(group->resolveToxPk(maryam).isEmpty());
    QCOMPARE(chatHistory->at(salam).getDisplayName(), QStringLiteral("Maryam"));
    QVERIFY(updated.empty());

    // The group listed her last as "Maryam B.", which the members known here keep, though she
    // wrote nothing under it; and Yusuf under the app's own name. After a restart, while toxcore
    // lists neither, their entries are named so, as the members show them: hers kept under the
    // link too, and a text relayed of her now, which names nobody still.
    entryStore.knowMember(family.toString(), maryam.toString(), QStringLiteral("Maryam B."));
    entryStore.knowMember(family.toString(), yusuf.toString(), QStringLiteral("Khandaq"));
    open();
    for (const ChatLogIdx idx : {salam, photo, again}) {
        QCOMPARE(chatHistory->at(idx).getDisplayName(), QStringLiteral("Maryam B"));
    }
    QCOMPARE(chatHistory->at(his).getDisplayName(), yusufLabel);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Relayed later"), 0x0A0B0C0E,
                                        QDateTime::currentDateTime().addSecs(-30));
    const ChatLogIdx later{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(later).getDisplayName(), QStringLiteral("Maryam B"));
    QVERIFY(chatHistory->at(later).isAuthorUnconfirmed());

    // Nothing here knows her any more: after a restart each entry keeps the name it was kept with.
    entryStore.forgetMembers();
    open();
    QCOMPARE(chatHistory->at(salam).getDisplayName(), QStringLiteral("t me maryam"));
    QCOMPARE(chatHistory->at(photo).getDisplayName(), QStringLiteral("t me maryam"));
    QCOMPARE(chatHistory->at(again).getDisplayName(), QStringLiteral("Maryam"));
}

/**
 * KHANDAQ (CNT-11, inbox #141): the name a member is known by in the group now, which a request
 * they sent before toxcore had their name takes: the one the group lists, else the one it listed
 * them by last, else, with the history, the one their texts were kept with.
 */
void TestChatHistory::aMemberIsKnownNowAsListedKeptOrInTheHistory()
{
    const ToxPk amina{QByteArray(ToxPk::size, 'a')};
    QVERIFY(chatHistory->memberNameNow(amina, true).isEmpty());

    // Listed, she writes.
    group->updateUsername(amina, QStringLiteral("Amina"));
    QCOMPARE(chatHistory->memberNameNow(amina, false), QStringLiteral("Amina"));
    dispatcher->onMessageReceived(amina, false, QStringLiteral("Salam"), 41);
    history->sync();

    // No longer listed, nor kept: only the history names her.
    group->regeneratePeerList();
    QVERIFY(group->resolveToxPk(amina).isEmpty());
    QVERIFY(chatHistory->memberNameNow(amina, false).isEmpty());
    QCOMPARE(chatHistory->memberNameNow(amina, true), QStringLiteral("Amina"));

    // As the group listed her last.
    entryStore.knowMember(family.toString(), amina.toString(), QStringLiteral("Amina K."));
    QCOMPARE(chatHistory->memberNameNow(amina, false), QStringLiteral("Amina K"));
    QCOMPARE(chatHistory->memberNameNow(amina, true), QStringLiteral("Amina K"));

    // Listed again, by a new name.
    group->updateUsername(amina, QStringLiteral("Amina H"));
    QCOMPARE(chatHistory->memberNameNow(amina, false), QStringLiteral("Amina H"));
    entryStore.forgetMembers();
}

/**
 * KHANDAQ (beta feedback 2026-11-22): a member who missed a deletion relays the message again from
 * the history of the group, and after a restart the history has no words of it to know it by. The
 * deletion is kept: neither that copy nor a live one joins the conversation, and nothing is told.
 * The author's other texts, and one of another member with the same id, still come.
 */
void TestChatHistory::aCopyOfADeletedTextIsNotShownAgain()
{
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Deleted words"), 21);
    history->sync();
    const size_t count = chatHistory->getNextIdx().get();
    const ChatLogIdx deleted{count - 1};
    const SessionChatLog::EffectResult result =
        chatHistory->applyEffect(maryam, deletionOf(Anchor::Text, Air::groupWireId(21)), groupSelf);
    QVERIFY(result.change == Change::Deleted);
    QVERIFY(!chatHistory->isShown(deleted));
    QVERIFY(chatHistory->isDeleted(maryam, Anchor::Text, Air::groupWireId(21)));

    open();
    QVERIFY(!chatHistory->isShown(deleted));
    const QDateTime written = QDateTime::currentDateTime().addSecs(-60);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Deleted words"), 21, written);
    QVERIFY(told.empty());
    QCOMPARE(chatHistory->getNextIdx().get(), count);
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Deleted words"), 21);
    QCOMPARE(chatHistory->getNextIdx().get(), count);

    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Kept words"), 22,
                                        written.addSecs(1));
    QCOMPARE(told.size(), size_t{1});
    dispatcher->onSyncedMessageReceived(yusuf, QStringLiteral("Deleted words"), 21,
                                        written.addSecs(2));
    QCOMPARE(told.size(), size_t{2});
    QCOMPARE(chatHistory->getNextIdx().get(), count + 2);

    // A deletion of ours, or one that names no message, is not kept.
    const Air::MessageEffect ours = deletionOf(Anchor::Text, Air::groupWireId(23));
    std::ignore = chatHistory->applyEffect(groupSelf, ours, groupSelf);
    QVERIFY(!chatHistory->isDeleted(groupSelf, Anchor::Text, Air::groupWireId(23)));
    const Air::MessageEffect onItsWay = deletionOf(Anchor::Text, Air::groupWireId(0));
    std::ignore = chatHistory->applyEffect(maryam, onItsWay, groupSelf);
    QVERIFY(!chatHistory->isDeleted(maryam, Anchor::Text, Air::groupWireId(0)));
}

/**
 * KHANDAQ (beta feedback 2026-11-22): a start of the app loads the last 100 entries of the group.
 * A deletion of an older text or file of the author erases it in the history all the same, and it
 * stays erased after a restart; one by another member erases nothing of theirs.
 */
void TestChatHistory::aDeletionOfMessagesNotLoadedErasesThemInTheHistory()
{
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Old words"), 31);
    ToxFile photo(1, 0, QStringLiteral("photo.jpg"), QStringLiteral("/files/photo.jpg"), 1234,
                  ToxFile::RECEIVING);
    photo.resumeFileId = fileId;
    photo.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(maryam, photo);
    photo.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, photo);
    for (uint32_t id = 100; id < 220; ++id) {
        dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Later %1").arg(id), id);
    }
    history->sync();
    QCoreApplication::processEvents();
    const ChatLogIdx oldText{0};
    const ChatLogIdx oldFile{1};
    const Air::MessageEffect textDeleted = deletionOf(Anchor::Text, Air::groupWireId(31));
    const Air::MessageEffect fileDeleted = deletionOf(Anchor::File, fileId);

    // Another member's deletion of them: not loaded, and not theirs.
    open();
    QVERIFY(chatHistory->applyEffect(yusuf, textDeleted, groupSelf).change == Change::None);
    QVERIFY(chatHistory->applyEffect(yusuf, fileDeleted, groupSelf).change == Change::None);
    QCOMPARE(chatHistory->at(oldText).getContentAsMessage().message.content,
             QStringLiteral("Old words"));
    QVERIFY(chatHistory->isShown(oldText));
    QCOMPARE(chatHistory->at(oldFile).getContentAsFile().file.fileName,
             QStringLiteral("photo.jpg"));
    QVERIFY(chatHistory->isShown(oldFile));

    // Hers, not loaded either.
    open();
    QVERIFY(chatHistory->applyEffect(maryam, textDeleted, groupSelf).change == Change::None);
    QVERIFY(chatHistory->applyEffect(maryam, fileDeleted, groupSelf).change == Change::None);
    QVERIFY(chatHistory->at(oldText).getContentType() == ChatLogItem::ContentType::message);
    QVERIFY(!chatHistory->isShown(oldText));
    QVERIFY(!chatHistory->isShown(oldFile));
    QVERIFY(chatHistory->isDeleted(maryam, Anchor::File, fileId));

    open();
    std::ignore = chatHistory->at(oldText);
    QVERIFY(!chatHistory->isShown(oldText));
    QVERIFY(!chatHistory->isShown(oldFile));
    QVERIFY(chatHistory->isShown(ChatLogIdx{2}));
}

/**
 * KHANDAQ (28.11.2026, inbox #10): a deletion by its author keeps what the head of a reply names
 * the message by, its author and its time, for the replies to it, after a restart too, and says
 * so; so does one of a text the conversation has not loaded, which the history erases.
 */
void TestChatHistory::aDeletedMessageIsKeptForTheRepliesToItAfterARestart()
{
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Old words"), 41);
    for (uint32_t id = 100; id < 220; ++id) {
        dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Later %1").arg(id), id);
    }
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Deleted words"), 42);
    history->sync();
    const ChatLogIdx oldText{0};
    const ChatLogIdx newText{chatHistory->getNextIdx() - 1};
    const qint64 oldTime = chatHistory->at(oldText).getTimestamp().toMSecsSinceEpoch();
    const qint64 newTime = chatHistory->at(newText).getTimestamp().toMSecsSinceEpoch();
    const QString tail = Air::keyTail(maryam.toString());
    const auto keeps = [this, &tail](qint64 timeMs) {
        const QVector<Air::DeletedTarget> kept = chatHistory->deletedTargets();
        return std::any_of(kept.begin(), kept.end(), [&](const Air::DeletedTarget& target) {
            return target.authorTail == tail && target.timeMs == timeMs;
        });
    };

    open();
    QSignalSpy toldLoaded(chatHistory.get(), &IChatLog::targetDeleted);
    QVERIFY(chatHistory->applyEffect(maryam, deletionOf(Anchor::Text, Air::groupWireId(42)),
                                     groupSelf)
                .change
            == Change::Deleted);
    QCOMPARE(toldLoaded.count(), 1);
    QVERIFY(keeps(newTime));
    QVERIFY(!keeps(oldTime));

    // The first of hers is not loaded: erased in the history, and kept all the same.
    QVERIFY(chatHistory->applyEffect(maryam, deletionOf(Anchor::Text, Air::groupWireId(41)),
                                     groupSelf)
                .change
            == Change::None);
    QCOMPARE(toldLoaded.count(), 2);
    QVERIFY(keeps(oldTime));

    open();
    QVERIFY(keeps(newTime));
    QVERIFY(keeps(oldTime));
    QCOMPARE(history->deletedTargets(family).size(), 2);
}

/**
 * KHANDAQ (28.11.2026, owner item 2): the quote of a reply leads to the message it names among
 * those the conversation has not loaded (ChatWidget::replyTargetIdx): the history is read as far
 * back as a quote may name a message.
 */
void TestChatHistory::aQuoteFindsAMessageTheConversationHasNotLoaded()
{
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Old words"), 51);
    for (uint32_t id = 100; id < 220; ++id) {
        dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Later %1").arg(id), id);
    }
    history->sync();
    const ChatLogIdx oldText{0};
    const qint64 oldTime = chatHistory->at(oldText).getTimestamp().toMSecsSinceEpoch();

    open();
    // As another member's phone quotes it: its own id, her key tail and its time there.
    Air::ReplyMeta meta;
    meta.localId = 77;
    meta.authorKey = maryam.toString();
    meta.timeMs = oldTime + 1500;
    meta.authorName = QStringLiteral("Maryam");
    meta.words = QStringLiteral("Old words");
    dispatcher->onMessageReceived(yusuf, false, Air::replyHead(meta) + QStringLiteral("Indeed"),
                                  300);
    const ChatLogIdx reply{chatHistory->getNextIdx() - 1};
    Air::ReplyMeta head;
    QVERIFY(ChatWidget::replyHeadOf(chatHistory->at(reply), &head));
    ChatLogIdx found{reply};
    QVERIFY(ChatWidget::replyTargetIdx(*chatHistory, ChatWidget::Kind::Group, reply, head,
                                       idHandler.getSelfPublicKey(), groupSelf, &found));
    QCOMPARE(found, oldText);
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the file of an entry at its end, theirs or ours, is named
 * with its path to what lets go of it before anything of it goes (Widget: the players of voice notes and circles);
 * another file, a file not here and a text name nothing.
 */
void TestChatHistory::theFileOfAnEntryAtItsEndIsLetGoBeforeItGoes()
{
    const QByteArray theirs{"00112233445566778899aabbccddeeff"};
    const QByteArray ours{"ffeeddccbbaa99887766554433221100"};
    chatHistory->onFileUpdated(maryam, offeredFile(1, theirs, QStringLiteral("note.m4a"), ToxFile::RECEIVING));
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(),
                               offeredFile(2, ours, QStringLiteral("circle.mp4"), ToxFile::SENDING));
    QStringList named;
    const auto letGo = [&named](const QString& path) { named.append(path); };

    Air::AutoDelete::End end;
    end.kind = Air::AutoDelete::kindFile;
    end.anchor = theirs;
    chatHistory->autoDeleteLetGo(end, letGo);
    QCOMPARE(named, QStringList{QStringLiteral("/files/note.m4a")});

    named.clear();
    end.anchor = ours;
    chatHistory->autoDeleteLetGo(end, letGo);
    QCOMPARE(named, QStringList{QStringLiteral("/files/circle.mp4")});

    named.clear();
    end.anchor = QByteArray{"0000000000000000ffffffffffffffff"};
    chatHistory->autoDeleteLetGo(end, letGo);
    QVERIFY2(named.isEmpty(), "a file not here was named");

    end.kind = Air::AutoDelete::kindText;
    end.anchor = theirs;
    chatHistory->autoDeleteLetGo(end, letGo);
    QVERIFY2(named.isEmpty(), "a text was named");
}

/**
 * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md sections 2 and 4): the search of a conversation looks
 * through the whole of it, the history it has not loaded too (ChatHistory::searchSource, read off
 * the main thread), and loads nothing for it: a text by the words its entry shows (an action
 * without its prefix), a file by its name, never one its author deleted nor one of a member hidden
 * here. The counter counts them all; a step to one not loaded brings up its index, and the history
 * comes down to it then. A message that comes while the search is open is counted, the steps
 * standing where they stood.
 */
void TestChatHistory::theSearchLooksThroughTheHistoryNotLoaded()
{
    const ChatId& chatId = group->getPersistentId();
    const ToxPk bilal{QByteArray(ToxPk::size, 'b')};
    constexpr qint64 step = 60LL * 1000;
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - 400 * step;
    const auto at = [start](int i) { return QDateTime::fromMSecsSinceEpoch(start + i * step); };
    for (int i = 0; i < 300; ++i) {
        const ToxPk& author = i == 40 || i == 270 ? bilal : i % 2 == 0 ? maryam : yusuf;
        const QString name = i == 40 || i == 270 ? QStringLiteral("Bilal")
                             : i % 2 == 0        ? QStringLiteral("Maryam")
                                                 : QStringLiteral("Yusuf");
        QString words = QStringLiteral("Line %1").arg(i);
        if (i == 10 || i == 260) {
            const QString fileName = i == 10 ? QStringLiteral("Needle plan.pdf") : QStringLiteral("needle.png");
            history->addNewFileMessage(chatId, QByteArray(32, static_cast<char>('a' + i % 20)), fileName,
                                       QStringLiteral("/files/") + fileName, 10, author, at(i), name,
                                       ToxFile::RECEIVING);
            continue;
        }
        switch (i) {
        case 20:
            words = QStringLiteral("An old NEEDLE");
            break;
        case 30:
            words = QStringLiteral("A needle its author deleted");
            break;
        case 40:
        case 270:
            words = QStringLiteral("A needle of a member hidden here");
            break;
        case 50:
            words = QStringLiteral("/me threads a needle");
            break;
        case 250:
            words = QStringLiteral("A new needle");
            break;
        default:
            break;
        }
        history->addNewMessage(chatId, words, author, at(i), true, ExtensionSet(), name);
    }
    history->eraseTextAt(chatId, maryam, at(30));
    // Shown again whatever this test comes to: the settings serve the tests after it.
    struct ShownAgain
    {
        Settings& kept;
        ~ShownAgain()
        {
            kept.setHiddenMembers({});
        }
    } shownAgain{*settings};
    settings->setHiddenMembers({bilal.toString()});
    open();
    QCOMPARE(chatHistory->firstHeldIdx(), ChatLogIdx(200));

    // Not one of the 200 rows it has not loaded is loaded: the erased and the hidden are not there.
    const IChatLog::SearchSource source = chatHistory->searchSource();
    QCOMPARE(source.held, ChatLogIdx(200));
    QVERIFY(source.unheld);
    const QVector<Air::ChatSearch::Entry> unheld = source.unheld({});
    QCOMPARE(chatHistory->firstHeldIdx(), ChatLogIdx(200));
    QCOMPARE(unheld.size(), 198);
    QStringList words;
    for (const Air::ChatSearch::Entry& entry : unheld) {
        QVERIFY(!entry.held);
        words.append(entry.words);
    }
    QCOMPARE(words.at(10), QStringLiteral("Needle plan.pdf"));
    QVERIFY(words.contains(QStringLiteral("threads a needle")));
    QVERIFY(!words.contains(QStringLiteral("A needle its author deleted")));
    QVERIFY(!words.contains(QStringLiteral("A needle of a member hidden here")));
    QCOMPARE(chatHistory->searchEntries(ChatLogIdx(200), chatHistory->getNextIdx()).size(), 99);

    // As the transcript of a group has it (ChatWidget).
    ChatSearchStepper stepper(*chatHistory, true);
    connect(chatHistory.get(), &IChatLog::itemUpdated, &stepper, &ChatSearchStepper::entryChanged);
    std::vector<ChatLogIdx> broughtUp;
    connect(&stepper, &ChatSearchStepper::bringUp, this,
            [&broughtUp](ChatLogIdx idx) { broughtUp.push_back(idx); });
    stepper.start(QStringLiteral(" NEEDLE "));
    QVERIFY(stepper.steps().looking);
    QTRY_VERIFY(!stepper.steps().looking);
    QCOMPARE(stepper.shownQuery(), QStringLiteral(" NEEDLE "));
    // needle.png, A new needle, threads a needle, An old NEEDLE, Needle plan.pdf.
    QCOMPARE(stepper.steps().count, 5);
    QCOMPARE(stepper.steps().current, 0);
    QCOMPARE(broughtUp, std::vector<ChatLogIdx>{ChatLogIdx(260)});
    QCOMPARE(chatHistory->firstHeldIdx(), ChatLogIdx(200));

    const std::vector<size_t> older{250, 50, 20, 10};
    for (const size_t idx : older) {
        stepper.stepOlder();
        QCOMPARE(broughtUp.back(), ChatLogIdx(idx));
    }
    QCOMPARE(stepper.steps().current, 4);
    QVERIFY(!stepper.steps().canGoOlder());
    // What the steps stand at is the entry of the conversation, once the history comes down to it.
    QCOMPARE(chatHistory->at(ChatLogIdx(10)).getContentAsFile().file.fileName,
             QStringLiteral("Needle plan.pdf"));
    QCOMPARE(chatHistory->at(ChatLogIdx(50)).getContentAsMessage().message.content,
             QStringLiteral("threads a needle"));
    // Up at the oldest stands still.
    stepper.stepOlder();
    QCOMPARE(broughtUp.size(), size_t{5});
    QCOMPARE(stepper.steps().current, 4);
    stepper.stepNewer();
    QCOMPARE(broughtUp.back(), ChatLogIdx(20));
    QCOMPARE(stepper.steps().current, 3);

    // A message that comes is counted; the steps stay at the one they stood at, and nothing moves.
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Another needle"), 77);
    QTRY_COMPARE(stepper.steps().count, 6);
    QCOMPARE(stepper.steps().current, 4);
    QCOMPARE(broughtUp.size(), size_t{6});
    ChatLogIdx standing{0};
    QVERIFY(stepper.standsAt(&standing));
    QCOMPARE(standing, ChatLogIdx(20));
}

/**
 * KHANDAQ (GRP-24, inbox #141, docs/CHAT-SEARCH.md section 4): a file of a member that came late, saying it was sent
 * long before, stands in the steps of the search where it came, as the transcript stands it, never where the time it
 * says puts it: in the history not loaded (History::getEntriesAmongFirst) and among the entries held alike.
 */
void TestChatHistory::theSearchStepsALateFileOfAMemberWhereItCame()
{
    const ChatId& chatId = group->getPersistentId();
    constexpr qint64 step = 60LL * 1000;
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - 400 * step;
    const auto at = [start](int i) { return QDateTime::fromMSecsSinceEpoch(start + i * step); };
    for (int i = 0; i < 300; ++i) {
        const ToxPk& author = i % 2 == 0 ? maryam : yusuf;
        const QString name = i % 2 == 0 ? QStringLiteral("Maryam") : QStringLiteral("Yusuf");
        if (i == 60 || i == 280) {
            // Came at i, saying it was sent fifty minutes before: before the needle of 20, of 250.
            const QString fileName = QStringLiteral("needle %1.pdf").arg(i);
            history->addNewFileMessage(chatId, QByteArray(32, static_cast<char>('a' + i % 20)),
                                       fileName, QStringLiteral("/files/") + fileName, 10, author,
                                       at(i), name, ToxFile::RECEIVING, ToxFile::Stamp(), false,
                                       at(i - 50));
            continue;
        }
        const QString words = i == 20 || i == 250 ? QStringLiteral("A needle %1").arg(i)
                                                  : QStringLiteral("Line %1").arg(i);
        history->addNewMessage(chatId, words, author, at(i), true, ExtensionSet(), name);
    }
    open();
    QCOMPARE(chatHistory->firstHeldIdx(), ChatLogIdx(200));

    ChatSearchStepper stepper(*chatHistory, true);
    std::vector<ChatLogIdx> broughtUp;
    connect(&stepper, &ChatSearchStepper::bringUp, this,
            [&broughtUp](ChatLogIdx idx) { broughtUp.push_back(idx); });
    stepper.start(QStringLiteral("needle"));
    QTRY_VERIFY(!stepper.steps().looking);
    QCOMPARE(stepper.steps().count, 4);
    for (int i = 0; i < 3; ++i) {
        stepper.stepOlder();
    }
    // By when they came: by the times they say, the file of 280 would come after 250, and the
    // one of 60 after 20.
    QCOMPARE(broughtUp, (std::vector<ChatLogIdx>{ChatLogIdx(280), ChatLogIdx(250), ChatLogIdx(60),
                                                 ChatLogIdx(20)}));
}

/**
 * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): a conversation of twenty thousand messages is looked
 * through off the main thread: a look asks the main thread only for the hundred it holds, the history is read and
 * folded once, and the next query reads nothing again. The times are said, as iOS's are; nothing is loaded.
 */
void TestChatHistory::aSearchOfTwentyThousandLooksOffTheMainThread()
{
    const ChatId& chatId = group->getPersistentId();
    constexpr int count = 20000;
    constexpr qint64 step = 1000;
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - (count + 1) * step;
    for (int i = 0; i < count; ++i) {
        // Texts of 40 to 200 letters, one in a thousand with the needle.
        const QString words = (i % 1000 == 500 ? QStringLiteral("A needle in line %1. ") : QStringLiteral("Line %1. "))
                                  .arg(i)
                              + QStringLiteral("Words of the day, ").repeated(1 + i % 9);
        history->addNewMessage(chatId, words, i % 2 == 0 ? maryam : yusuf, QDateTime::fromMSecsSinceEpoch(start + i * step),
                               true, ExtensionSet(), i % 2 == 0 ? QStringLiteral("Maryam") : QStringLiteral("Yusuf"));
    }
    open();
    const ChatLogIdx held = chatHistory->firstHeldIdx();
    QCOMPARE(held, ChatLogIdx(count - 100));

    ChatSearchStepper stepper(*chatHistory, true);
    QElapsedTimer onMain;
    QElapsedTimer whole;
    stepper.start(QStringLiteral("NEEDLE"));
    onMain.start();
    whole.start();
    stepper.lookNow();
    const qint64 firstOnMain = onMain.elapsed();
    QTRY_VERIFY_WITH_TIMEOUT(!stepper.steps().looking, 60000);
    const qint64 first = whole.elapsed();
    QCOMPARE(stepper.steps().count, count / 1000);
    QCOMPARE(stepper.steps().current, 0);

    stepper.start(QStringLiteral("line 1999"));
    onMain.restart();
    whole.restart();
    stepper.lookNow();
    const qint64 nextOnMain = onMain.elapsed();
    QTRY_VERIFY_WITH_TIMEOUT(!stepper.steps().looking, 60000);
    const qint64 next = whole.elapsed();
    // Line 1999 and the 1999x of line 19990 to 19999.
    QCOMPARE(stepper.steps().count, 11);
    QCOMPARE(chatHistory->firstHeldIdx(), held);
    qInfo().noquote() << QStringLiteral("%1 messages: the first look %2 ms (%3 ms on the main thread), the next %4 ms "
                                        "(%5 ms on the main thread)")
                             .arg(count)
                             .arg(first)
                             .arg(firstOnMain)
                             .arg(next)
                             .arg(nextOnMain);
    QVERIFY2(firstOnMain < 250 && nextOnMain < 250, "the main thread waited for the history");
}

/**
 * KHANDAQ (inbox #123): a chat of ten thousand messages left five thousand back opens there: the
 * entry is found by its time, and the conversation loads nothing for it. Two messages of the same
 * time give the one at the index kept, else the first of them, every time; one that went gives its
 * place to the one before it.
 */
void TestChatHistory::aPlaceFiveThousandBackIsFoundWithoutLoadingTheHistory()
{
    const ChatId& chatId = group->getPersistentId();
    constexpr int count = 10000;
    constexpr int back = 5000;
    constexpr int twin = 3000;
    // A minute apart: the ten thousand span a week. The twin of entry 3000 has its very time.
    constexpr qint64 step = 60LL * 1000;
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - (count + 1) * step;
    const auto timeOf = [start](int i) { return start + i * step; };
    for (int i = 0; i < count; ++i) {
        history->addNewMessage(chatId, QStringLiteral("Line %1").arg(i), i % 2 == 0 ? maryam : yusuf,
                               QDateTime::fromMSecsSinceEpoch(timeOf(i > twin ? i - 1 : i)), true,
                               ExtensionSet(), i % 2 == 0 ? QStringLiteral("Maryam") : QStringLiteral("Yusuf"));
    }
    open();
    const ChatLogIdx held = chatHistory->firstHeldIdx();
    QCOMPARE(held.get(), static_cast<size_t>(count - 100));

    Air::Resume::Place kept;
    kept.atEnd = false;
    kept.offset = -12;
    const int target = count - back;
    kept.anchor = QString::number(target);
    kept.time = timeOf(target - 1);
    ChatLogIdx idx(0);
    QVERIFY(Air::Resume::findEntry(*chatHistory, kept, &idx));
    QCOMPARE(idx.get(), static_cast<size_t>(target));
    QCOMPARE(chatHistory->firstHeldIdx(), held);
    // Its index moved (a message before it was deleted): its time still finds it.
    kept.anchor = QString::number(target - 3);
    QVERIFY(Air::Resume::findEntry(*chatHistory, kept, &idx));
    QCOMPARE(idx.get(), static_cast<size_t>(target));

    // Entries 3000 and 3001 have the same time: the index kept tells them apart; another, the first.
    kept.time = timeOf(twin);
    kept.anchor = QString::number(twin + 1);
    QVERIFY(Air::Resume::findEntry(*chatHistory, kept, &idx));
    QCOMPARE(idx.get(), static_cast<size_t>(twin + 1));
    kept.anchor = QString::number(twin);
    QVERIFY(Air::Resume::findEntry(*chatHistory, kept, &idx));
    QCOMPARE(idx.get(), static_cast<size_t>(twin));
    for (int again = 0; again < 3; ++again) {
        kept.anchor = QString::number(count + 7);
        QVERIFY(Air::Resume::findEntry(*chatHistory, kept, &idx));
        QCOMPARE(idx.get(), static_cast<size_t>(twin));
    }

    // A time no message has (the one kept went): the newest before it, at once.
    kept.anchor = QString::number(target);
    kept.time = timeOf(target - 1) + step / 2;
    QVERIFY(Air::Resume::findEntry(*chatHistory, kept, &idx));
    QCOMPARE(idx.get(), static_cast<size_t>(target));
    // Nothing within a month before it: the place goes.
    kept.time = start - 40LL * 24 * 60 * step;
    QVERIFY(!Air::Resume::findEntry(*chatHistory, kept, &idx));
    QCOMPARE(chatHistory->firstHeldIdx(), held);
}

/**
 * KHANDAQ (29.11.2026, review): a quote of words a thousand messages of the days round it say,
 * none of them at its time, asks the history a few things, not a count for each of them: the
 * index of the one found alone is counted.
 */
void TestChatHistory::aQuoteOfCommonWordsAsksTheHistoryLittle()
{
    const ChatId& chatId = group->getPersistentId();
    constexpr int count = 2000;
    constexpr int target = 600;
    // Ten minutes apart: the two thousand of them span a fortnight.
    constexpr qint64 step = 10LL * 60 * 1000;
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - count * step;
    for (int i = 0; i < count; ++i) {
        // Every other one says "ok"; the quoted one is hers, the others his.
        const bool hers = i == target;
        history->addNewMessage(chatId,
                               i % 2 == 0 ? QStringLiteral("ok") : QStringLiteral("Line %1").arg(i),
                               hers ? maryam : yusuf,
                               QDateTime::fromMSecsSinceEpoch(start + i * step), true,
                               ExtensionSet(),
                               hers ? QStringLiteral("Maryam") : QStringLiteral("Yusuf"));
    }
    open();
    QCOMPARE(chatHistory->firstHeldIdx().get(), static_cast<size_t>(count - 100));

    // Her phone dates it a minute off: no message of the chat is within five seconds of it.
    Air::ReplyMeta meta;
    meta.localId = 77;
    meta.authorKey = maryam.toString();
    meta.timeMs = start + target * step + 60 * 1000;
    meta.authorName = QStringLiteral("Maryam");
    meta.words = QStringLiteral("ok");
    dispatcher->onMessageReceived(yusuf, false, Air::replyHead(meta) + QStringLiteral("Good"),
                                  300);
    const ChatLogIdx reply{chatHistory->getNextIdx() - 1};
    Air::ReplyMeta head;
    QVERIFY(ChatWidget::replyHeadOf(chatHistory->at(reply), &head));
    const ToxPk self = idHandler.getSelfPublicKey();

    QVERIFY(database);
    // What the history still has queued, the reply among it, runs first.
    history->sync();
    const quint64 before = database->statementsRun();
    ChatLogIdx found{reply};
    QVERIFY(ChatWidget::replyTargetIdx(*chatHistory, ChatWidget::Kind::Group, reply, head, self,
                                       groupSelf, &found));
    QCOMPARE(found.get(), static_cast<size_t>(target));
    // The newest time among those not held, the entries of the five seconds, those of the
    // fortnight, and the index of hers.
    const quint64 asked = database->statementsRun() - before;
    QVERIFY2(asked <= 4, qPrintable(QStringLiteral("%1 statements").arg(asked)));
    QCOMPARE(chatHistory->firstHeldIdx().get(), static_cast<size_t>(count - 100));
}

/**
 * KHANDAQ (29.11.2026, review): a click on a quote of a message of weeks before, among thousands
 * the conversation does not hold, finds it by its time and loads none of them; one that names no
 * message loads nothing either, nor does a look whether it was deleted. A message its author
 * deleted is none. The times are told beside what loading them all takes.
 */
void TestChatHistory::aQuoteAmongThousandsLoadsNothing()
{
    const ChatId& chatId = group->getPersistentId();
    constexpr int count = 5000;
    constexpr int target = 1500;
    constexpr qint64 step = 30LL * 24 * 60 * 60 * 1000 / count;
    const qint64 start = QDateTime::currentMSecsSinceEpoch() - count * step;
    const qint64 quotedMs = start + target * step;
    // A message of hers a second after it she deleted: the history keeps its row without words,
    // and its mark.
    const QDateTime deletedAt = QDateTime::fromMSecsSinceEpoch(quotedMs + 1000);
    for (int i = 0; i < count; ++i) {
        const bool hers = i % 2 == 0;
        history->addNewMessage(
            chatId, i == target ? QStringLiteral("Old words") : QStringLiteral("Line %1").arg(i),
            hers ? maryam : yusuf, QDateTime::fromMSecsSinceEpoch(start + i * step), true,
            ExtensionSet(), hers ? QStringLiteral("Maryam") : QStringLiteral("Yusuf"));
        if (i == target) {
            history->addNewMessage(chatId, QString(), maryam, deletedAt, true, ExtensionSet(),
                                   QStringLiteral("Maryam"));
        }
    }
    history->addDeletedTarget(chatId, maryam, deletedAt);
    open();
    // The conversation holds its last hundred entries (ChatHistory::ChatHistory), not the
    // thousands before them.
    const ChatLogIdx held = chatHistory->firstHeldIdx();
    QCOMPARE(held.get(), static_cast<size_t>(count + 1 - 100));

    Air::ReplyMeta meta;
    meta.localId = 77;
    meta.authorKey = maryam.toString();
    meta.timeMs = quotedMs + 1500;
    meta.authorName = QStringLiteral("Maryam");
    meta.words = QStringLiteral("Old words");
    dispatcher->onMessageReceived(yusuf, false, Air::replyHead(meta) + QStringLiteral("Indeed"),
                                  300);
    const ChatLogIdx reply{chatHistory->getNextIdx() - 1};
    Air::ReplyMeta head;
    QVERIFY(ChatWidget::replyHeadOf(chatHistory->at(reply), &head));
    const ToxPk self = idHandler.getSelfPublicKey();

    QElapsedTimer clock;
    clock.start();
    QVERIFY(!ChatWidget::replyTargetDeleted(*chatHistory, reply, head, self, groupSelf));
    ChatLogIdx found{reply};
    QVERIFY(ChatWidget::replyTargetIdx(*chatHistory, ChatWidget::Kind::Group, reply, head, self,
                                       groupSelf, &found));
    const qint64 foundMs = clock.elapsed();
    QCOMPARE(found.get(), static_cast<size_t>(target));
    QCOMPARE(chatHistory->firstHeldIdx().get(), held.get());

    // A quote of the deleted one says so, and finds no message of no words: her nearest message.
    head.words = QStringLiteral("Other words");
    head.timeMs = deletedAt.toMSecsSinceEpoch();
    QVERIFY(ChatWidget::replyTargetDeleted(*chatHistory, reply, head, self, groupSelf));
    QVERIFY(ChatWidget::replyTargetIdx(*chatHistory, ChatWidget::Kind::Group, reply, head, self,
                                       groupSelf, &found));
    QCOMPARE(found.get(), static_cast<size_t>(target));
    // A quote that names no message of the chat, at a time nobody wrote.
    head.localId = 5;
    head.timeMs = start + 4000 * step + step / 2;
    clock.restart();
    QVERIFY(!ChatWidget::replyTargetIdx(*chatHistory, ChatWidget::Kind::Group, reply, head, self,
                                        groupSelf, &found));
    const qint64 missedMs = clock.elapsed();
    QCOMPARE(chatHistory->firstHeldIdx().get(), held.get());

    // What the click read before: every entry from 14 days before the quoted time on.
    clock.restart();
    QCOMPARE(chatHistory->at(ChatLogIdx(0)).getContentAsMessage().message.content,
             QStringLiteral("Line 0"));
    const qint64 loadedMs = clock.elapsed();
    qInfo("Among %d entries not held: found in %lld ms, none in %lld ms; loading them took %lld ms",
          count, static_cast<long long>(foundMs), static_cast<long long>(missedMs),
          static_cast<long long>(loadedMs));
    QCOMPARE(chatHistory->firstHeldIdx().get(), static_cast<size_t>(0));
    QCOMPARE(chatHistory->at(ChatLogIdx(target)).getContentAsMessage().message.content,
             QStringLiteral("Old words"));
}

/**
 * KHANDAQ (26.11.2026): a private message with a member stands in the feed of the group, to its
 * sender and its recipient alone (DESIGN-group-contacts-private-mentions.md, part 2). It is kept
 * delivered with its mark, and nothing of it goes to the group: no text, no receipt, not when the
 * conversation opens again either (a text kept undelivered would be sent to the group then). This
 * client serves no history of a group at all (Core, "a history-sync CONSUMER only").
 */
void TestChatHistory::aPrivateMessageNeverGoesToTheGroup()
{
    groupSender.sent.clear();
    groupSender.receipts = 0;
    const size_t before = chatHistory->getNextIdx().get();
    const QDateTime theirs = QDateTime::currentDateTime().addSecs(-60);
    const QDateTime ours = theirs.addSecs(30);
    Air::PrivateEntry received;
    received.peerKey = maryam.toString();
    received.peerName = QStringLiteral("Maryam");
    Air::PrivateEntry written = received;
    written.ours = true;

    chatHistory->addPrivateEntry(maryam, QStringLiteral("Only for you"), theirs, received);
    chatHistory->addPrivateEntry(idHandler.getSelfPublicKey(), QStringLiteral("Only for Maryam"),
                                 ours, written);
    history->sync();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 2);
    const ChatLogItem& first = chatHistory->at(ChatLogIdx(before));
    QCOMPARE(first.getContentAsMessage().message.content, QStringLiteral("Only for you"));
    QCOMPARE(first.getSender(), maryam);
    const ChatLogItem& second = chatHistory->at(ChatLogIdx(before + 1));
    QCOMPARE(second.getSender(), idHandler.getSelfPublicKey());
    QCOMPARE(second.getContentAsMessage().state, MessageState::complete);

    const QString chatKey = family.toString();
    QCOMPARE(entryStore.privateEntry(
                 Air::textEntryKey(chatKey, maryam.toString(), theirs.toMSecsSinceEpoch())),
             received);
    QCOMPARE(entryStore.privateEntry(Air::textEntryKey(chatKey,
                                                       idHandler.getSelfPublicKey().toString(),
                                                       ours.toMSecsSinceEpoch())),
             written);
    // Nothing was told as a text relayed from the group either.
    QVERIFY(told.empty());

    // The conversation opens again, from the database: both are there, still apart, and nothing
    // goes.
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 2);
    QCOMPARE(chatHistory->privateEntry(ChatLogIdx(before)), received);
    QCOMPARE(chatHistory->privateEntry(ChatLogIdx(before + 1)), written);
    QVERIFY(groupSender.sent.isEmpty());
    QCOMPARE(groupSender.receipts, 0);

    // A text to the group goes as before, and alone, and is no private entry.
    dispatcher->sendMessage(false, QStringLiteral("To everyone"));
    QCOMPARE(groupSender.sent, QStringList{QStringLiteral("To everyone")});
    QVERIFY(chatHistory->privateEntry(ChatLogIdx(before + 2)).isNull());
}

/**
 * KHANDAQ (28.11.2026): a file a member sent as a reply (0x45 after its BEGIN, SPEC 28.11, item 2):
 * its entry takes the head of the reply, which the entry store keeps, so it is drawn with the
 * quote after a restart too. The reply goes to the file of the member it came from only, and an
 * entry that has a reply keeps it.
 */
void TestChatHistory::aFileReplyGoesToTheFileOfItsSenderAndStays()
{
    ToxFile voice = offeredFile(1, fileId, QStringLiteral("voice.ogg"), ToxFile::RECEIVING);
    chatHistory->onFileUpdated(maryam, voice);
    voice.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, voice);
    history->sync();
    const ChatLogIdx entry{chatHistory->getNextIdx().get() - 1};
    QVERIFY(chatHistory->at(entry).getContentType() == ChatLogItem::ContentType::fileTransfer);
    QVERIFY(chatHistory->at(entry).getContentAsFile().file.replyHeader.isEmpty());

    // Another member's reply names no file of theirs: her entry takes nothing.
    const QString head = replyHeadTo(QStringLiteral("Amina"));
    QVERIFY(!chatHistory->applyFileReply(yusuf, fileReplyOf(fileId, head)));
    QVERIFY(chatHistory->at(entry).getContentAsFile().file.replyHeader.isEmpty());

    QSignalSpy updated(chatHistory.get(), &IChatLog::itemUpdated);
    QVERIFY(chatHistory->applyFileReply(maryam, fileReplyOf(fileId, head)));
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);
    QCOMPARE(updated.count(), 1);
    QCOMPARE(updated.at(0).at(0).value<ChatLogIdx>(), entry);
    const QString key = Air::fileReplyKey(family.toString(), fileId, maryam.toString());
    QCOMPARE(entryStore.fileReply(key), head);

    // One reply to a file: a second one changes nothing.
    QVERIFY(!chatHistory->applyFileReply(maryam, fileReplyOf(fileId, replyHeadTo(QStringLiteral("Yusuf")))));
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);
    QCOMPARE(entryStore.fileReply(key), head);

    // A start of the app draws it with the quote.
    open();
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.fileName, QStringLiteral("voice.ogg"));
}

/**
 * KHANDAQ (28.11.2026): a reply that comes before the entry of its file waits for it (SPEC 28.11,
 * item 2: up to two minutes, Air::FileReplyWaits), and goes to that member's file only.
 */
void TestChatHistory::aFileReplyBeforeItsFileWaitsForIt()
{
    // Two replies wait for a file of that id: hers, and one that names it as his.
    const QString head = replyHeadTo(QStringLiteral("Amina"));
    QVERIFY(!chatHistory->applyFileReply(yusuf, fileReplyOf(fileId, replyHeadTo(QStringLiteral("Yusuf")))));
    QVERIFY(!chatHistory->applyFileReply(maryam, fileReplyOf(fileId, head)));

    // A file of another id takes neither.
    const QByteArray otherId{"fedcba9876543210fedcba9876543210"};
    chatHistory->onFileUpdated(yusuf, offeredFile(1, otherId, QStringLiteral("his.pdf"),
                                                  ToxFile::RECEIVING));
    const ChatLogIdx his{chatHistory->getNextIdx().get() - 1};
    QVERIFY(chatHistory->at(his).getContentAsFile().file.replyHeader.isEmpty());

    // Hers takes hers.
    chatHistory->onFileUpdated(maryam, offeredFile(2, fileId, QStringLiteral("photo.jpg"),
                                                   ToxFile::RECEIVING));
    const ChatLogIdx hers{chatHistory->getNextIdx().get() - 1};
    QVERIFY(hers != his);
    QCOMPARE(chatHistory->at(hers).getContentAsFile().file.fileName, QStringLiteral("photo.jpg"));
    QCOMPARE(chatHistory->at(hers).getContentAsFile().file.replyHeader, head);
    QCOMPARE(entryStore.fileReply(Air::fileReplyKey(family.toString(), fileId, maryam.toString())),
             head);
    QVERIFY(chatHistory->at(his).getContentAsFile().file.replyHeader.isEmpty());

    // Ours takes none: its reply is the one we sent it as.
    const QByteArray ours{"0123456789ABCDEF0123456789ABCDEF"};
    QVERIFY(!chatHistory->applyFileReply(idHandler.getSelfPublicKey(), fileReplyOf(ours, head)));
    QVERIFY(!chatHistory->applyFileReply(maryam, fileReplyOf(ours, head)));
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(),
                               offeredFile(3, ours, QStringLiteral("ours.pdf"), ToxFile::SENDING));
    QVERIFY(chatHistory->at(ChatLogIdx(chatHistory->getNextIdx().get() - 1))
                .getContentAsFile()
                .file.replyHeader.isEmpty());
}

/**
 * KHANDAQ (30.11.2026, DESIGN-media-albums.md §0.3.1): Widget makes the entry of a member's file
 * as its offer comes (Widget::startGroupFileEntry) and ends it once the file is written
 * (Widget::groupFileWritten), after what came meanwhile. The caption the apps send right after a
 * photo's offer stands after the photo and is its caption, the end of the file makes no entry or
 * history row of its own, and the history keeps that order after a restart. Before, the entry
 * was made once the file was written, and the caption stood above the photo, on its own.
 */
void TestChatHistory::aFileOfAMemberStandsWhereItsOfferCame()
{
    const size_t before = chatHistory->getNextIdx().get();
    // The offer: the entry, under way, its bytes all here until it is written.
    ToxFile offered(7, 0, QStringLiteral("photo.jpg"), QString(), 1234, ToxFile::RECEIVING);
    offered.resumeFileId = fileId;
    offered.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(maryam, offered);
    offered.status = ToxFile::TRANSMITTING;
    offered.progress.addSample(offered.progress.getFileSize(), QTime::currentTime());
    chatHistory->onFileUpdated(maryam, offered);

    // Her caption, while the photo is written.
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Our new house"), 11);

    // Written: its entry is made again and ends, as Widget::dispatchGroupFileToChatLog does.
    ToxFile written(7, 0, QStringLiteral("photo.jpg"), QString(), 1234, ToxFile::RECEIVING);
    written.resumeFileId = fileId;
    written.setFilePath(QStringLiteral("/files/photo.jpg"));
    written.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(maryam, written);
    written.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, written);

    for (const bool restarted : {false, true}) {
        if (restarted) {
            // The row of the file goes in on the thread of the database, and History ends it once
            // told so (History::onFileInserted), as the app's event loop does at once.
            history->sync();
            QCoreApplication::processEvents();
            open();
        }
        QCOMPARE(chatHistory->getNextIdx().get(), before + 2);
        const ChatLogItem& photo = chatHistory->at(ChatLogIdx(before));
        QVERIFY(photo.getContentType() == ChatLogItem::ContentType::fileTransfer);
        const ToxFile& shown = photo.getContentAsFile().file;
        QCOMPARE(shown.status, ToxFile::FINISHED);
        QCOMPARE(shown.filePath, QStringLiteral("/files/photo.jpg"));
        const ChatLogItem& caption = chatHistory->at(ChatLogIdx(before + 1));
        QVERIFY(caption.getContentType() == ChatLogItem::ContentType::message);
        const QString words = caption.getContentAsMessage().message.content;
        QCOMPARE(words, QStringLiteral("Our new house"));
        QVERIFY(Air::isCaption(Air::RunKey(maryam.toString(), photo.getTimestamp(), false),
                               shown.fileName,
                               Air::RunKey(maryam.toString(), caption.getTimestamp()), words));
    }
}

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a member whose BEGIN says it was sent
 * 71 minutes before it came (Widget::startGroupFileEntry gives that time) stands where it came and
 * is shown by when it was sent: through the updates of its transfer, which carry no time, once it
 * is written, and after a restart from its row (file_transfers.sent_at).
 */
void TestChatHistory::aFileOfAMemberIsShownByWhenItWasSentAndStandsWhereItCame()
{
    const size_t before = chatHistory->getNextIdx().get();
    const QDateTime sent =
        QDateTime::fromSecsSinceEpoch(QDateTime::currentSecsSinceEpoch() - 71 * 60);
    const qint64 cameFrom = QDateTime::currentMSecsSinceEpoch();
    ToxFile offered(8, 0, QStringLiteral("voice.opus"), QString(), 1234, ToxFile::RECEIVING);
    offered.resumeFileId = fileId;
    offered.status = ToxFile::INITIALIZING;
    offered.sentTime = sent;
    chatHistory->onFileUpdated(maryam, offered);
    // Its bytes come: an update of the transfer that says no time.
    ToxFile coming(8, 0, QStringLiteral("voice.opus"), QString(), 1234, ToxFile::RECEIVING);
    coming.resumeFileId = fileId;
    coming.status = ToxFile::TRANSMITTING;
    coming.progress.addSample(coming.progress.getFileSize(), QTime::currentTime());
    chatHistory->onFileUpdated(maryam, coming);
    ToxFile written(8, 0, QStringLiteral("voice.opus"), QString(), 1234, ToxFile::RECEIVING);
    written.resumeFileId = fileId;
    written.setFilePath(QStringLiteral("/files/voice.opus"));
    written.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(maryam, written);
    written.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, written);

    for (const bool restarted : {false, true}) {
        if (restarted) {
            history->sync();
            QCoreApplication::processEvents();
            open();
        }
        QCOMPARE(chatHistory->getNextIdx().get(), before + 1);
        const ChatLogItem& voice = chatHistory->at(ChatLogIdx(before));
        QVERIFY(voice.getContentType() == ChatLogItem::ContentType::fileTransfer);
        QVERIFY2(voice.getTimestamp().toMSecsSinceEpoch() >= cameFrom,
                 restarted ? "after a restart" : "in this run");
        QCOMPARE(voice.getContentAsFile().file.sentTime, sent);
        QCOMPARE(shownTime(voice.getContentAsFile()), sent);
    }
}

namespace {
/** KHANDAQ (MSG-35): the packet 02 69 of the text with id written at writtenMs, as a member reads it. */
Air::WrittenTime::Written writtenPacket(quint32 id, qint64 writtenMs)
{
    Air::WrittenTime::Written read;
    std::ignore = Air::WrittenTime::read(Air::WrittenTime::packet(id, writtenMs), &read);
    return read;
}
} // namespace

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a text of a member that waited on
 * their device came live 3 minutes after it was written, and its author's packet 02 69 right after
 * it: it is shown by when it was written and stands where it came, in this run and after a
 * restart (text_messages.sent_at). A new member is served it with that time (rule 6); its row
 * keeps the time it came, which names its entry.
 */
void TestChatHistory::aTextThatWaitedIsShownByWhenItWasWrittenAndStandsWhereItCame()
{
    const size_t before = chatHistory->getNextIdx().get();
    const qint64 cameFrom = QDateTime::currentMSecsSinceEpoch();
    const QDateTime written = QDateTime::fromMSecsSinceEpoch(cameFrom - 3 * 60 * 1000);
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Written at 21:33"), 0x0A1B2C3D);
    dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Came after it"), 0x0A1B2C3E);
    QSignalSpy updated(chatHistory.get(), &IChatLog::itemUpdated);
    chatHistory->takeWrittenTime(maryam, writtenPacket(0x0A1B2C3D, written.toMSecsSinceEpoch()),
                                 QDateTime::currentMSecsSinceEpoch());
    QCOMPARE(updated.count(), 1);
    QCOMPARE(updated.at(0).at(0).value<ChatLogIdx>(), ChatLogIdx(before));
    QCOMPARE(chatHistory->writtenTimesWaiting(QDateTime::currentMSecsSinceEpoch()), 0);

    for (const bool restarted : {false, true}) {
        if (restarted) {
            history->sync();
            QCoreApplication::processEvents();
            open();
        }
        const char* const when = restarted ? "after a restart" : "in this run";
        QCOMPARE(chatHistory->getNextIdx().get(), before + 2);
        const Message& text = chatHistory->at(ChatLogIdx(before)).getContentAsMessage().message;
        QCOMPARE(text.content, QStringLiteral("Written at 21:33"));
        QVERIFY2(text.timestamp.toMSecsSinceEpoch() >= cameFrom, when);
        QVERIFY2(text.sentAt == written, when);
        QVERIFY2(shownTime(text) == written, when);
        // The text that came after it stays after it, dated by when it came.
        const Message& next = chatHistory->at(ChatLogIdx(before + 1)).getContentAsMessage().message;
        QCOMPARE(next.content, QStringLiteral("Came after it"));
        QVERIFY2(!next.sentAt.isValid(), when);
        QVERIFY2(shownTime(next) == next.timestamp, when);
    }

    history->sync();
    const QVector<History::FirstHandRow> rows =
        history->firstHandRows(family, cameFrom - 3600 * 1000, cameFrom + 3600 * 1000, 0);
    QCOMPARE(rows.size(), 2);
    QCOMPARE(rows[0].text, QStringLiteral("Written at 21:33"));
    QVERIFY(rows[0].timeMs >= cameFrom);
    QCOMPARE(rows[0].shownMs, written.toMSecsSinceEpoch());
    QCOMPARE(rows[1].text, QStringLiteral("Came after it"));
    QCOMPARE(rows[1].shownMs, rows[1].timeMs);
}

/**
 * KHANDAQ (MSG-35, rule 3): a packet that came before its text waits for it: the text that comes
 * within the minute is dated by it from the start, its row too. One whose text did not come within
 * the minute is gone: the text comes dated by when it came, and nothing waits any more.
 */
void TestChatHistory::aPacketBeforeItsTextDatesItWhenItComesWithinAMinute()
{
    const size_t before = chatHistory->getNextIdx().get();
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    const QDateTime written = QDateTime::fromMSecsSinceEpoch(now - 5 * 60 * 1000);
    chatHistory->takeWrittenTime(maryam, writtenPacket(0x0A1B2C3D, written.toMSecsSinceEpoch()),
                                 now);
    QCOMPARE(chatHistory->writtenTimesWaiting(now), 1);
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Packet first"), 0x0A1B2C3D);
    QCOMPARE(chatHistory->writtenTimesWaiting(now), 0);

    // A packet that came 61 s ago whose text never came: gone, and its text dated by its arrival.
    chatHistory->takeWrittenTime(yusuf, writtenPacket(0x0A1B2C3E, written.toMSecsSinceEpoch()),
                                 now - Air::WrittenTime::holdMs - 1000);
    dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Too late"), 0x0A1B2C3E);
    QCOMPARE(chatHistory->writtenTimesWaiting(QDateTime::currentMSecsSinceEpoch()), 0);

    for (const bool restarted : {false, true}) {
        if (restarted) {
            history->sync();
            QCoreApplication::processEvents();
            open();
        }
        const char* const when = restarted ? "after a restart" : "in this run";
        const Message& first = chatHistory->at(ChatLogIdx(before)).getContentAsMessage().message;
        QCOMPARE(first.content, QStringLiteral("Packet first"));
        QVERIFY2(first.timestamp.toMSecsSinceEpoch() >= now, when);
        QVERIFY2(shownTime(first) == written, when);
        const Message& late = chatHistory->at(ChatLogIdx(before + 1)).getContentAsMessage().message;
        QCOMPARE(late.content, QStringLiteral("Too late"));
        QVERIFY2(!late.sentAt.isValid(), when);
        QVERIFY2(shownTime(late) == late.timestamp, when);
    }
}

/**
 * KHANDAQ (MSG-35, rules 3 to 5): first hand only, and once: another member's packet for her text,
 * her packet for another text, a time more than 30 days back, and a second packet of hers change
 * nothing; a time after it came is taken, and the text is still dated by when it came.
 */
void TestChatHistory::onlyItsAuthorsFirstPacketForThatTextDatesIt()
{
    const size_t before = chatHistory->getNextIdx().get();
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Hers"), 0x0A1B2C3D);
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Her clock runs ahead"), 0x0A1B2C3F);
    const ChatLogIdx hers{before};
    const ChatLogIdx ahead{before + 1};
    const qint64 came = chatHistory->at(hers).getContentAsMessage().message.timestamp.toMSecsSinceEpoch();
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    const qint64 day = 24LL * 60 * 60 * 1000;

    QSignalSpy updated(chatHistory.get(), &IChatLog::itemUpdated);
    chatHistory->takeWrittenTime(yusuf, writtenPacket(0x0A1B2C3D, came - 60000), now);
    chatHistory->takeWrittenTime(maryam, writtenPacket(0x0A1B2C3E, came - 60000), now);
    chatHistory->takeWrittenTime(maryam, writtenPacket(0x0A1B2C3D, came - 31 * day), now);
    QCOMPARE(updated.count(), 0);
    QVERIFY(!chatHistory->at(hers).getContentAsMessage().message.sentAt.isValid());

    const QDateTime written = QDateTime::fromMSecsSinceEpoch(came - 29 * day);
    chatHistory->takeWrittenTime(maryam, writtenPacket(0x0A1B2C3D, written.toMSecsSinceEpoch()), now);
    chatHistory->takeWrittenTime(maryam, writtenPacket(0x0A1B2C3D, came - 60000), now);
    QCOMPARE(updated.count(), 1);
    QCOMPARE(chatHistory->at(hers).getContentAsMessage().message.sentAt, written);

    const Message& aheadText = chatHistory->at(ahead).getContentAsMessage().message;
    chatHistory->takeWrittenTime(maryam,
                                 writtenPacket(0x0A1B2C3F, aheadText.timestamp.toMSecsSinceEpoch() + 60000),
                                 now);
    QCOMPARE(updated.count(), 2);
    QCOMPARE(shownTime(chatHistory->at(ahead).getContentAsMessage().message),
             chatHistory->at(ahead).getContentAsMessage().message.timestamp);

    history->sync();
    QCoreApplication::processEvents();
    open();
    QCOMPARE(chatHistory->at(hers).getContentAsMessage().message.sentAt, written);
    QCOMPARE(shownTime(chatHistory->at(hers).getContentAsMessage().message), written);
}

/**
 * KHANDAQ (MSG-35, rule 4): a text relayed from the history of the group says its record's time,
 * and keeps it: its author's packet for it changes nothing, and waits a minute for a text that
 * never comes live.
 */
void TestChatHistory::aRowRelayedFromTheHistoryKeepsItsRecordsTime()
{
    const size_t before = chatHistory->getNextIdx().get();
    const QDateTime record = QDateTime::fromSecsSinceEpoch(QDateTime::currentSecsSinceEpoch() - 600);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Relayed"), 0x0A1B2C3D, record, true);
    QCOMPARE(chatHistory->getNextIdx().get(), before + 1);
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    chatHistory->takeWrittenTime(maryam, writtenPacket(0x0A1B2C3D, record.toMSecsSinceEpoch() - 60000),
                                 now);
    const Message& relayed = chatHistory->at(ChatLogIdx(before)).getContentAsMessage().message;
    QCOMPARE(relayed.timestamp, record);
    QVERIFY(!relayed.sentAt.isValid());
    QCOMPARE(shownTime(relayed), record);
    QCOMPARE(chatHistory->writtenTimesWaiting(now), 1);
    QCOMPARE(chatHistory->writtenTimesWaiting(now + Air::WrittenTime::holdMs + 1), 0);
}

/**
 * KHANDAQ (MSG-35, rule 2): a text of ours that waited when the app quit goes at the next start
 * with the time it was written, its row's: once toxcore takes it, more than 10 s later, its packet
 * says that time, right after it.
 */
void TestChatHistory::ourTextAStartSendsAgainSaysWhenItWasWritten()
{
    groupSender.takes = false;
    dispatcher->sendMessage(false, QStringLiteral("Written offline"));
    const QDateTime written =
        chatHistory->at(ChatLogIdx(chatHistory->getNextIdx().get() - 1)).getContentAsMessage().message.timestamp;
    QVERIFY(written.isValid());
    history->sync();
    QVERIFY(groupSender.packets.isEmpty());

    // The next start, more than 10 s later as its clock goes, in a group that takes texts.
    chatHistory.reset();
    dispatcher.reset(new GroupMessageDispatcher(*group, MessageProcessor(*processorParams),
                                                idHandler, groupSender));
    groupSender.takes = true;
    dispatcher->setWallClock([] {
        return QDateTime::currentMSecsSinceEpoch() + Air::WrittenTime::waitMs + 1;
    });
    chatHistory.reset(new ChatHistory(*group, history.get(), idHandler, *settings, *dispatcher,
                                      friendList, groupList, &entryStore));
    QCOMPARE(groupSender.sent.last(), QStringLiteral("Written offline"));
    QCOMPARE(groupSender.packets.size(), 1);
    Air::WrittenTime::Written read;
    QVERIFY(Air::WrittenTime::read(groupSender.packets.first(), &read));
    QCOMPARE(read.writtenMs, written.toMSecsSinceEpoch());
    QCOMPARE(read.wireId.size(), 4);
}

/**
 * KHANDAQ (30.11.2026, DESIGN-media-albums.md 2.6, 4.2): the items of a member's album, each made
 * at its offer (Widget::startGroupFileEntry) in whatever order they come, and the caption after
 * the last, then written, are one entry: the grid of the earliest of them, its items by index and
 * its caption; the same after a restart.
 */
void TestChatHistory::theItemsOfAMembersAlbumAreOneEntryInTheirOrder()
{
    const size_t before = chatHistory->getNextIdx().get();
    Air::Album::Tag shape;
    shape.albumId = QByteArray(Air::Album::albumIdBytes, '\x31');
    shape.count = 3;
    shape.hasCaption = true;
    const auto fileOf = [&shape](int index) {
        Air::Album::Tag tag = shape;
        tag.index = index;
        ToxFile item(static_cast<uint32_t>(21 + index), 0,
                     QStringLiteral("house %1.jpg").arg(index), QString(), 1234,
                     ToxFile::RECEIVING);
        item.resumeFileId = Air::Album::makeTag(tag, QByteArray(16, static_cast<char>(index + 1)));
        return item;
    };
    // The second item first; each entry at its offer, its bytes all here until it is written.
    for (const int index : {1, 0, 2}) {
        ToxFile offered = fileOf(index);
        offered.status = ToxFile::INITIALIZING;
        chatHistory->onFileUpdated(maryam, offered);
        offered.status = ToxFile::TRANSMITTING;
        offered.progress.addSample(offered.progress.getFileSize(), QTime::currentTime());
        chatHistory->onFileUpdated(maryam, offered);
    }
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Our new house"), 12);
    for (const int index : {1, 0, 2}) {
        ToxFile written = fileOf(index);
        written.setFilePath(QStringLiteral("/files/house %1.jpg").arg(index));
        written.status = ToxFile::INITIALIZING;
        chatHistory->onFileUpdated(maryam, written);
        written.status = ToxFile::FINISHED;
        chatHistory->onFileUpdated(maryam, written);
    }

    for (const bool restarted : {false, true}) {
        if (restarted) {
            history->sync();
            QCoreApplication::processEvents();
            open();
        }
        QCOMPARE(chatHistory->getNextIdx().get(), before + 4);
        std::vector<ChatLogIdx> entries;
        for (size_t idx = before; idx < before + 4; ++idx) {
            entries.emplace_back(idx);
        }
        ChatAlbums albums(*chatHistory, false);
        albums.refresh(entries, QDateTime::currentMSecsSinceEpoch() + Air::Album::quietMs + 1);
        const Air::Album::Grid* const grid = albums.gridAt(ChatLogIdx(before));
        QVERIFY2(grid, restarted ? "after a restart" : "live");
        QCOMPARE(grid->items.size(), 3);
        for (int index = 0; index < 3; ++index) {
            const ChatLogIdx at(static_cast<size_t>(grid->items.at(index)));
            const ToxFile& shown = chatHistory->at(at).getContentAsFile().file;
            QCOMPARE(shown.fileName, QStringLiteral("house %1.jpg").arg(index));
            QCOMPARE(shown.status, ToxFile::FINISHED);
        }
        QVERIFY(grid->copies.isEmpty());
        QCOMPARE(grid->caption, static_cast<qint64>(before + 3));
        QCOMPARE(chatHistory->at(ChatLogIdx(before + 3)).getContentAsMessage().message.content,
                 QStringLiteral("Our new house"));
        for (size_t idx = before + 1; idx < before + 4; ++idx) {
            QVERIFY(albums.hides(ChatLogIdx(idx)));
            QCOMPARE(albums.anchorOf(ChatLogIdx(idx)), ChatLogIdx(before));
        }
    }
}

/**
 * KHANDAQ (28.11.2026): a file of ours sent with the reply bar open (SPEC 28.11, item 2) keeps the
 * head of the reply on its entry from its first update, through the updates of its transfer, which
 * carry none, and after a restart. A member's reply naming it is not ours to take.
 */
void TestChatHistory::ourFileSentAsAReplyKeepsIt()
{
    const QString head = replyHeadTo(QStringLiteral("Amina"));
    ToxFile photo = offeredFile(1, fileId, QStringLiteral("photo.jpg"), ToxFile::SENDING);
    photo.replyHeader = head;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), photo);
    const ChatLogIdx entry{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);
    QCOMPARE(entryStore.fileReply(Air::fileReplyKey(family.toString(), fileId, QString())), head);

    QVERIFY(!chatHistory->applyFileReply(maryam, fileReplyOf(fileId, replyHeadTo(QStringLiteral("Yusuf")))));
    photo.replyHeader.clear();
    photo.status = ToxFile::TRANSMITTING;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), photo);
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);
    photo.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), photo);
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);

    history->sync();
    open();
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);
}

/**
 * KHANDAQ (28.11.2026, review): a member who offers a file with the id of ours, and then a reply
 * for it (0x45), gives that reply to her file alone: ours keeps the reply it was sent as, live and
 * after a restart, and hers keeps hers.
 */
void TestChatHistory::aFileWithTheIdOfOursKeepsItsOwnReply()
{
    const QByteArray reusedId{"0f1e2d3c4b5a69780f1e2d3c4b5a6978"};
    const QString ourHead = replyHeadTo(QStringLiteral("Amina"));
    const QString herHead = replyHeadTo(QStringLiteral("Yusuf"));
    ToxFile photo = offeredFile(1, reusedId, QStringLiteral("photo.jpg"), ToxFile::SENDING);
    photo.replyHeader = ourHead;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), photo);
    const ChatLogIdx ours{chatHistory->getNextIdx().get() - 1};

    chatHistory->onFileUpdated(maryam, offeredFile(2, reusedId, QStringLiteral("her.pdf"),
                                                   ToxFile::RECEIVING));
    const ChatLogIdx hers{chatHistory->getNextIdx().get() - 1};
    QVERIFY(hers != ours);
    QVERIFY(chatHistory->applyFileReply(maryam, fileReplyOf(reusedId, herHead)));
    QCOMPARE(chatHistory->at(hers).getContentAsFile().file.replyHeader, herHead);
    QCOMPARE(chatHistory->at(ours).getContentAsFile().file.replyHeader, ourHead);
    const QString chat = family.toString();
    QCOMPARE(entryStore.fileReply(Air::fileReplyKey(chat, reusedId, QString())), ourHead);
    QCOMPARE(entryStore.fileReply(Air::fileReplyKey(chat, reusedId, maryam.toString())), herHead);

    history->sync();
    open();
    QCOMPARE(chatHistory->at(ours).getContentAsFile().file.fileName, QStringLiteral("photo.jpg"));
    QCOMPARE(chatHistory->at(ours).getContentAsFile().file.replyHeader, ourHead);
    QCOMPARE(chatHistory->at(hers).getContentAsFile().file.fileName, QStringLiteral("her.pdf"));
    QCOMPARE(chatHistory->at(hers).getContentAsFile().file.replyHeader, herHead);
}

/**
 * KHANDAQ (28.11.2026, review): a reply the first builds of 28.11.2026 kept under the file's id
 * alone (Air::fileEntryKey) is still drawn after a restart.
 */
void TestChatHistory::aReplyKeptByTheFirstBuildsStillReads()
{
    const QByteArray keptId{"a1b2c3d4e5f60718a1b2c3d4e5f60718"};
    const QString head = replyHeadTo(QStringLiteral("Amina"));
    chatHistory->onFileUpdated(maryam, offeredFile(1, keptId, QStringLiteral("voice.ogg"),
                                                   ToxFile::RECEIVING));
    const ChatLogIdx entry{chatHistory->getNextIdx().get() - 1};
    entryStore.setFileReply(Air::fileEntryKey(family.toString(), keptId), head);
    QVERIFY(chatHistory->at(entry).getContentAsFile().file.replyHeader.isEmpty());

    history->sync();
    open();
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.fileName, QStringLiteral("voice.ogg"));
    QCOMPARE(chatHistory->at(entry).getContentAsFile().file.replyHeader, head);
}

/**
 * KHANDAQ (28.11.2026): an edit of a reply of ours (SPEC 28.11, item 1) changes its words and
 * keeps its quote, the history and the entry store keep both and "edited", and a restart shows
 * them. A member's edit that keeps the head of her reply is drawn the same way. Only a text of
 * ours, changed, is edited.
 */
void TestChatHistory::anEditOfOursKeepsTheQuoteAndStaysEdited()
{
    const QString head = replyHeadTo(QStringLiteral("Amina"));
    dispatcher->sendMessage(false, head + QStringLiteral("Five is fine"));
    history->sync();
    const ChatLogIdx ours{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(ours).getContentAsMessage().state, MessageState::complete);
    const QByteArray wireId = chatHistory->at(ours).getContentAsMessage().message.wireId;
    QCOMPARE(wireId.size(), 4);

    const QString raw = head + QStringLiteral("Six is better");
    QVERIFY(chatHistory->editOwnText(ours, raw, 1795867300));
    const ChatLogMessage& edited = chatHistory->at(ours).getContentAsMessage();
    QCOMPARE(edited.message.content, raw);
    QVERIFY(edited.marks.edited);
    const Air::MessageText read = Air::readMessageText(edited.message.content);
    QVERIFY(read.reply);
    QCOMPARE(read.replyName, QStringLiteral("Amina"));
    QCOMPARE(read.body, QStringLiteral("Six is better"));
    // The same text again is no edit; a member's text is not ours to edit.
    QVERIFY(!chatHistory->editOwnText(ours, raw, 1795867301));
    dispatcher->onMessageReceived(maryam, false, head + QStringLiteral("Her words"), 52);
    const ChatLogIdx hers{chatHistory->getNextIdx().get() - 1};
    QVERIFY(!chatHistory->editOwnText(hers, QStringLiteral("Not hers"), 1795867302));

    // Her edit keeps the head of her reply.
    Air::MessageEffect herEdit;
    herEdit.kind = Air::MessageEffect::Kind::Edit;
    herEdit.anchor = Anchor::Text;
    herEdit.anchorId = Air::groupWireId(52);
    herEdit.time = 1795867303;
    herEdit.text = head + QStringLiteral("Her new words");
    QVERIFY(chatHistory->applyEffect(maryam, herEdit, groupSelf).change == Change::Edited);
    QCOMPARE(Air::readMessageText(chatHistory->at(hers).getContentAsMessage().message.content).body,
             QStringLiteral("Her new words"));

    history->sync();
    open();
    const ChatLogMessage& reopened = chatHistory->at(ours).getContentAsMessage();
    QCOMPARE(reopened.message.content, raw);
    QVERIFY(reopened.marks.edited);
    QCOMPARE(reopened.message.wireId, wireId);
    const ChatLogMessage& hersReopened = chatHistory->at(hers).getContentAsMessage();
    QCOMPARE(hersReopened.message.content, head + QStringLiteral("Her new words"));
    QVERIFY(hersReopened.marks.edited);
    QVERIFY(Air::readMessageText(hersReopened.message.content).reply);
}

/**
 * KHANDAQ (owner, 28.11.2026 17:35): the places two members shared in a group reach the transcript
 * with the words they came as, live and relayed from the history of the group, after a restart
 * too: ChatWidget draws those words as a card (TestAirLocationCard::twoPlacesSentInAGroupAreCards).
 */
void TestChatHistory::aPlaceKeepsItsWordsLiveRelayedAndAfterARestart()
{
    const QString tester = QStringLiteral("khandaq-location:39.23726,-123.15003");
    const QString shakh = QStringLiteral("khandaq-location:42.97042,47.52074");
    dispatcher->onMessageReceived(maryam, false, tester, 61);
    const ChatLogIdx live{chatHistory->getNextIdx().get() - 1};
    dispatcher->onSyncedMessageReceived(yusuf, shakh, 62, QDateTime::currentDateTime().addSecs(-60));
    QCOMPARE(told.size(), size_t{1});
    const ChatLogIdx relayed{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(live).getContentAsMessage().message.content, tester);
    QCOMPARE(chatHistory->at(relayed).getContentAsMessage().message.content, shakh);
    QVERIFY(!chatHistory->at(live).getContentAsMessage().message.isAction);
    QVERIFY(!chatHistory->at(relayed).getContentAsMessage().message.isAction);

    // The history gives them back in an order of its own: each is looked for by its author.
    history->sync();
    open();
    QStringList kept;
    for (ChatLogIdx idx = chatHistory->getFirstIdx(); idx < chatHistory->getNextIdx(); ++idx) {
        const ChatLogItem& item = chatHistory->at(idx);
        if (item.getContentType() == ChatLogItem::ContentType::message) {
            kept.append(item.getSender().toString() + QLatin1Char(' ')
                        + item.getContentAsMessage().message.content);
        }
    }
    QVERIFY(kept.contains(maryam.toString() + QLatin1Char(' ') + tester));
    QVERIFY(kept.contains(yusuf.toString() + QLatin1Char(' ') + shakh));
}

/**
 * KHANDAQ (inbox #61): an entry that leaves the conversation tells its time, which the row of a
 * person goes back from (Widget::settleFriendActivity): one its author deleted, and between two
 * people a message we took back before it went. An edit takes nothing away.
 */
void TestChatHistory::anEntryThatGoesTellsItsTime()
{
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Wrong group"), 71);
    const ChatLogIdx deleted{chatHistory->getNextIdx().get() - 1};
    const QDateTime written = chatHistory->at(deleted).getTimestamp();
    QVERIFY(written.isValid());
    QSignalSpy gone(chatHistory.get(), &ChatHistory::entryGone);

    Air::MessageEffect edit;
    edit.kind = Air::MessageEffect::Kind::Edit;
    edit.anchor = Anchor::Text;
    edit.anchorId = Air::groupWireId(71);
    edit.time = 1795867400;
    edit.text = QStringLiteral("Wrong group, sorry");
    QVERIFY(chatHistory->applyEffect(maryam, edit, groupSelf).change == Change::Edited);
    QCOMPARE(gone.count(), 0);

    const Air::MessageEffect deletion = deletionOf(Anchor::Text, Air::groupWireId(71));
    QVERIFY(chatHistory->applyEffect(maryam, deletion, groupSelf).change == Change::Deleted);
    QCOMPARE(gone.count(), 1);
    QCOMPARE(gone.at(0).at(0).toDateTime(), written);
    // Deleted already: nothing more goes.
    QVERIFY(chatHistory->applyEffect(maryam, deletion, groupSelf).change == Change::None);
    QCOMPARE(gone.count(), 1);

    Friend person(0, maryam);
    WaitingDispatcher waiting;
    ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting, friendList,
                              groupList, &entryStore);
    std::ignore = waiting.sendMessage(false, QStringLiteral("Taken back"));
    const QVector<ChatHistory::QueuedMessage> queued = personHistory.queuedMessages();
    QCOMPARE(queued.size(), 1);
    QVERIFY(queued.first().timestamp.isValid());
    QSignalSpy personGone(&personHistory, &ChatHistory::entryGone);
    personHistory.cancelQueuedMessage(queued.first().outboxId);
    QCOMPARE(personGone.count(), 1);
    QCOMPARE(personGone.at(0).at(0).toDateTime(), queued.first().timestamp);
    QVERIFY(personHistory.isCancelled(ChatLogIdx{personHistory.getNextIdx().get() - 1}));
    // As cleanup does for the group: what the history still has queued runs before the
    // conversation goes.
    history->sync();
}

/**
 * KHANDAQ (30.11.2026): a member's delivery receipt (IMessageDispatcher::messageConfirmed) counts
 * on our own text with that id, once for each member and at most Air::groupConfirmersKept, and
 * the text is updated once, with the first, which gives it its two checks. Who confirmed it stays
 * after a restart, kept in the entry store under the text's key by the hashes of their keys, and a
 * member counts once then too. Nothing counts on a text of someone else, live or relayed from the
 * history, or for an id no text of ours has.
 */
void TestChatHistory::aMemberConfirmsOurTextOnceAfterARestartToo()
{
    dispatcher->sendMessage(false, QStringLiteral("Salam to all"));
    history->sync();
    const ChatLogIdx ours{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(ours).getSender(), idHandler.getSelfPublicKey());
    const QByteArray wireId = chatHistory->at(ours).getContentAsMessage().message.wireId;
    QCOMPARE(wireId.size(), 4);
    const uint32_t id = wireNumber(wireId);
    QVERIFY(id != 0);
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Wa alaykum salam"), id + 100);
    const ChatLogIdx hers{chatHistory->getNextIdx().get() - 1};
    dispatcher->onSyncedMessageReceived(yusuf, QStringLiteral("Relayed"), id + 101,
                                        QDateTime::currentDateTime().addSecs(-60), true);
    const ChatLogIdx relayed{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->at(relayed).getSender(), yusuf);
    history->sync();
    const auto confirmersAt = [this](ChatLogIdx idx) {
        return chatHistory->at(idx).getContentAsMessage().confirmers;
    };
    QVERIFY(confirmersAt(ours).isEmpty());

    QSignalSpy updated(chatHistory.get(), &IChatLog::itemUpdated);
    // Her text, the relayed one, and an id nobody here has: nothing.
    dispatcher->onDeliveryReceipt(yusuf, id + 100);
    dispatcher->onDeliveryReceipt(maryam, id + 101);
    dispatcher->onDeliveryReceipt(maryam, id + 102);
    QVERIFY(confirmersAt(hers).isEmpty());
    QVERIFY(confirmersAt(relayed).isEmpty());
    QVERIFY(confirmersAt(ours).isEmpty());
    QCOMPARE(updated.count(), 0);

    // Maryam's: counted once, and the entry shows it.
    const QString maryamHash = Air::LocalStore::hashedKey(maryam.toString());
    const QString yusufHash = Air::LocalStore::hashedKey(yusuf.toString());
    dispatcher->onDeliveryReceipt(maryam, id);
    QCOMPARE(confirmersAt(ours), QStringList{maryamHash});
    QCOMPARE(updated.count(), 1);
    QCOMPARE(updated.at(0).at(0).value<ChatLogIdx>(), ours);
    dispatcher->onDeliveryReceipt(maryam, id);
    QCOMPARE(confirmersAt(ours), QStringList{maryamHash});
    // Yusuf's counts too; the mark stays two checks, so nothing is drawn again.
    dispatcher->onDeliveryReceipt(yusuf, id);
    QCOMPARE(confirmersAt(ours), (QStringList{maryamHash, yusufHash}));
    QCOMPARE(updated.count(), 1);
    const QString key = Air::textEntryKey(family.toString(),
                                          idHandler.getSelfPublicKey().toString(),
                                          chatHistory->at(ours).getTimestamp().toMSecsSinceEpoch());
    QCOMPARE(entryStore.confirmers(key), (QStringList{maryamHash, yusufHash}));

    // After a restart: both, and Maryam still once; three at most.
    history->sync();
    open();
    QCOMPARE(chatHistory->at(ours).getContentAsMessage().message.wireId, wireId);
    QCOMPARE(confirmersAt(ours), (QStringList{maryamHash, yusufHash}));
    QVERIFY(confirmersAt(hers).isEmpty());
    dispatcher->onDeliveryReceipt(maryam, id);
    QCOMPARE(confirmersAt(ours).size(), 2);
    const ToxPk amina{QByteArray(ToxPk::size, 'a')};
    const ToxPk bilal{QByteArray(ToxPk::size, 'b')};
    dispatcher->onDeliveryReceipt(amina, id);
    dispatcher->onDeliveryReceipt(bilal, id);
    QCOMPARE(confirmersAt(ours),
             (QStringList{maryamHash, yusufHash, Air::LocalStore::hashedKey(amina.toString())}));
    QCOMPARE(entryStore.confirmers(key), confirmersAt(ours));
}

/**
 * KHANDAQ (30.11.2026): a conversation of a group that keeps no history counts a member's receipt
 * while it is open, and keeps nothing of it, as it keeps neither our reactions nor the ids of
 * the texts.
 */
void TestChatHistory::aConversationWithoutItsHistoryKeepsNoConfirmer()
{
    GroupMessageDispatcher unkeptDispatcher(*group, MessageProcessor(*processorParams), idHandler,
                                            groupSender);
    ChatHistory unkept(*group, nullptr, idHandler, *settings, unkeptDispatcher, friendList,
                       groupList, &entryStore);
    unkeptDispatcher.sendMessage(false, QStringLiteral("Kept nowhere"));
    const ChatLogIdx ours{unkept.getNextIdx().get() - 1};
    const ChatLogItem& item = unkept.at(ours);
    QCOMPARE(item.getSender(), idHandler.getSelfPublicKey());
    const QByteArray wireId = item.getContentAsMessage().message.wireId;
    QCOMPARE(wireId.size(), 4);

    unkeptDispatcher.onDeliveryReceipt(maryam, wireNumber(wireId));
    QCOMPARE(unkept.at(ours).getContentAsMessage().confirmers,
             QStringList{Air::LocalStore::hashedKey(maryam.toString())});
    const QString key = Air::textEntryKey(family.toString(),
                                          idHandler.getSelfPublicKey().toString(),
                                          item.getTimestamp().toMSecsSinceEpoch());
    QVERIFY(entryStore.confirmers(key).isEmpty());
}

/**
 * KHANDAQ (inbox #74, spec B2, D3): after a leave, which takes the history of the group with it,
 * and a join again, a member relays our text back under the key we had: the ledger of what we
 * sent, which the leave left, proves it ours. One entry on our side, "You", at the time the ledger
 * has, sent: never handed to the group again, after a restart either, neither told (unread, an
 * alert) nor confirmed to anyone. Relayed again, it is not shown twice.
 */
void TestChatHistory::ourTextRelayedBackAfterALeaveIsOursSentAndSilent()
{
    groupSender.selfKeyInGroup = oldSelf;
    const QString words = replyHeadTo(QStringLiteral("Amina")) + QStringLiteral("Test");
    dispatcher->sendMessage(false, words);
    const ChatLogIdx sent{chatHistory->getNextIdx().get() - 1};
    const QByteArray wireId = chatHistory->at(sent).getContentAsMessage().message.wireId;
    QCOMPARE(wireId.size(), 4);
    const uint32_t id = wireNumber(wireId);
    history->sync();
    Air::OwnSentText entry;
    QVERIFY(history->ownSentText(family.getByteArray(), id, &entry));
    QCOMPARE(entry.author, oldSelf.getByteArray());
    QCOMPARE(entry.sha256, Air::ownSentHash(words.toUtf8()));
    const QDateTime sentAt = QDateTime::fromMSecsSinceEpoch(Air::ownSentTimeMs(entry));

    // The leave and the join again: no history of the group here, and a new key.
    history->removeChatHistory(family);
    entryStore.forgetWireIds();
    groupSender.selfKeyInGroup = newSelf;
    open();
    const int sentBefore = groupSender.sent.size();
    const int receiptsBefore = groupSender.receipts;
    const size_t start = chatHistory->getNextIdx().get();
    // The time in the packet is what the member writes there.
    const QDateTime relayedAt = sentAt.addSecs(-90);
    dispatcher->onSyncedOwnTextReceived(oldSelf, words, words.toUtf8(), id, relayedAt);
    QCOMPARE(chatHistory->getNextIdx().get(), start + 1);
    const ChatLogIdx ours{start};
    QCOMPARE(chatHistory->at(ours).getSender(), idHandler.getSelfPublicKey());
    QVERIFY(!chatHistory->at(ours).isAuthorUnconfirmed());
    QVERIFY(chatHistory->at(ours).getContentAsMessage().state == MessageState::complete);
    QCOMPARE(chatHistory->at(ours).getContentAsMessage().message.content, words);
    QCOMPARE(chatHistory->at(ours).getContentAsMessage().message.wireId, wireId);
    QCOMPARE(chatHistory->at(ours).getTimestamp(), sentAt);
    QVERIFY(told.empty());
    QCOMPARE(groupSender.sent.size(), sentBefore);
    QCOMPARE(groupSender.receipts, receiptsBefore);

    // After a restart: ours and sent, and nothing goes. Relayed again: nothing new.
    history->sync();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), start + 1);
    QCOMPARE(chatHistory->at(ours).getSender(), idHandler.getSelfPublicKey());
    QVERIFY(chatHistory->at(ours).getContentAsMessage().state == MessageState::complete);
    QCOMPARE(chatHistory->at(ours).getTimestamp(), sentAt);
    QCOMPARE(groupSender.sent.size(), sentBefore);
    dispatcher->onSyncedOwnTextReceived(oldSelf, words, words.toUtf8(), id, relayedAt);
    QCOMPARE(chatHistory->getNextIdx().get(), start + 1);
    QVERIFY(told.empty());
    QCOMPARE(groupSender.sent.size(), sentBefore);
}

/**
 * KHANDAQ (inbox #74, spec B1, B2): our text the history keeps stays ours when the group gives us
 * a new key, and its copy relayed back under the key we had shows nothing more: by the id the
 * group gave it, or, once the entry store let the id go, by its time.
 */
void TestChatHistory::ourTextKeptHereIsShownOnceUnderAKeyWeHad()
{
    groupSender.selfKeyInGroup = oldSelf;
    dispatcher->sendMessage(false, QStringLiteral("Kept words"));
    const ChatLogIdx sent{chatHistory->getNextIdx().get() - 1};
    const uint32_t id = wireNumber(chatHistory->at(sent).getContentAsMessage().message.wireId);
    QVERIFY(id != 0);
    history->sync();

    groupSender.selfKeyInGroup = newSelf;
    open();
    const size_t count = chatHistory->getNextIdx().get();
    QCOMPARE(chatHistory->at(sent).getSender(), idHandler.getSelfPublicKey());
    const QDateTime relayedAt = chatHistory->at(sent).getTimestamp();
    dispatcher->onSyncedOwnTextReceived(oldSelf, QStringLiteral("Kept words"),
                                        QByteArrayLiteral("Kept words"), id, relayedAt);
    QCOMPARE(chatHistory->getNextIdx().get(), count);

    history->sync();
    entryStore.forgetWireIds();
    open();
    dispatcher->onSyncedOwnTextReceived(oldSelf, QStringLiteral("Kept words"),
                                        QByteArrayLiteral("Kept words"), id, relayedAt);
    QCOMPARE(chatHistory->getNextIdx().get(), count);
    QCOMPARE(chatHistory->at(sent).getSender(), idHandler.getSelfPublicKey());
    QVERIFY(told.empty());
}

/**
 * KHANDAQ (inbox #74, spec B3): a text under a key we had that the ledger does not hold is
 * nobody's: under "Author not confirmed", as K-01 keeps a text whose author nothing proves, never
 * ours. No entry at all (one sent before this build), other words under the id of ours, or our
 * words under another key we had. Relayed, it alerts nobody (Air::groupEntryNotifies).
 */
void TestChatHistory::aTextUnderAKeyWeHadThatTheLedgerDoesNotHoldNamesNobody()
{
    groupSender.selfKeyInGroup = oldSelf;
    dispatcher->sendMessage(false, QStringLiteral("Salam"));
    const ChatLogIdx sent{chatHistory->getNextIdx().get() - 1};
    const uint32_t id = wireNumber(chatHistory->at(sent).getContentAsMessage().message.wireId);
    history->sync();
    history->removeChatHistory(family);
    groupSender.selfKeyInGroup = newSelf;
    open();
    const int sentBefore = groupSender.sent.size();
    const size_t start = chatHistory->getNextIdx().get();
    const QDateTime written = QDateTime::currentDateTime().addSecs(-10 * 60);
    const ToxPk olderSelf{QByteArray(ToxPk::size, 'p')};

    dispatcher->onSyncedOwnTextReceived(oldSelf, QStringLiteral("Before the ledger"),
                                        QByteArrayLiteral("Before the ledger"), 0x7F000001,
                                        written);
    dispatcher->onSyncedOwnTextReceived(oldSelf, QStringLiteral("Salam!"),
                                        QByteArrayLiteral("Salam!"), id, written.addSecs(1));
    dispatcher->onSyncedOwnTextReceived(olderSelf, QStringLiteral("Salam"),
                                        QByteArrayLiteral("Salam"), id, written.addSecs(2));
    QCOMPARE(chatHistory->getNextIdx().get(), start + 3);
    for (size_t at = start; at < start + 3; ++at) {
        const ChatLogItem& item = chatHistory->at(ChatLogIdx{at});
        QVERIFY(item.getSender() != idHandler.getSelfPublicKey());
        QVERIFY(item.isAuthorUnconfirmed());
    }
    QCOMPARE(chatHistory->at(ChatLogIdx{start}).getSender(), oldSelf);
    QCOMPARE(chatHistory->at(ChatLogIdx{start + 2}).getSender(), olderSelf);
    // Told as relayed texts are, which count unread and never sound (Widget::alertGroupText).
    QCOMPARE(told.size(), size_t{3});
    QCOMPARE(groupSender.sent.size(), sentBefore);

    // After a restart: still nobody's.
    history->sync();
    open();
    QVERIFY(chatHistory->at(ChatLogIdx{start}).isAuthorUnconfirmed());
    QVERIFY(chatHistory->at(ChatLogIdx{start + 1}).isAuthorUnconfirmed());
    QCOMPARE(groupSender.sent.size(), sentBefore);
}

namespace {
/** KHANDAQ (inbox #74): a core of a profile of its own that is never started: nothing goes out. */
ToxCorePtr offlineCore(MockSettings& coreSettings, MockBootstrapListGenerator& noNodes)
{
    coreSettings.setProxyAddr(QString());
    coreSettings.setProxyPort(0);
    coreSettings.setProxyType(MockSettings::ProxyType::ptNone);
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    return Core::makeToxCore(QByteArray(), coreSettings, noNodes, &error);
}

/** The group left and joined again by its chat id: toxcore gives us a new key in it. */
int joinedAgain(Core& core, int group)
{
    const QByteArray chatId =
        core.getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    int joined = -1;
    const QMetaObject::Connection connection = QObject::connect(
        &core, &Core::groupJoined, [&joined](int number, GroupId) { joined = number; });
    core.removeGroup(group);
    core.joinGroupByChatId(chatId);
    core.leavePendingGroupsNow();
    QObject::disconnect(connection);
    return joined;
}
} // namespace

/**
 * KHANDAQ (inbox #74, spec D1, D2): from the first key a group gives us with this build
 * (OwnGroupLedger), the texts of ours the history keeps from before go into the ledger once, under
 * that key, by the ids the entry store keeps: not one without an id, a private message, or
 * another member's text; an action as it went, without its prefix. The key is kept with them, and
 * a later key fills nothing again.
 */
void TestChatHistory::theLedgerTakesOurTextsFromTheHistoryOnce()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = offlineCore(coreSettings, noNodes);
    QVERIFY(core);
    OwnGroupLedger ledger(*core, history.get(), *settings, &entryStore);
    const int founded = core->createGroup(QStringLiteral("Kept"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const ToxPk key = core->getGroupSelfPublicKey(founded);
    const GroupId kept = core->getGroupPersistentId(static_cast<uint32_t>(founded));
    const QByteArray chatId = kept.getByteArray();
    const ToxPk me = core->getSelfPublicKey();
    const QDateTime start = QDateTime::currentDateTime().addDays(-1);
    const auto keep = [&](const QString& text, const ToxPk& author, int second, uint32_t id) {
        const QDateTime time = start.addSecs(second);
        history->addNewMessage(kept, text, author, time, true, ExtensionSet(),
                               QStringLiteral("Me"));
        if (id != 0) {
            entryStore.setWireId(Air::textEntryKey(kept.toString(), author.toString(),
                                                   time.toMSecsSinceEpoch()),
                                 Air::groupWireId(id));
        }
        return Air::textEntryKey(kept.toString(), author.toString(), time.toMSecsSinceEpoch());
    };
    keep(QStringLiteral("Salam"), me, 0, 0x01020304);
    keep(QStringLiteral("/me waves"), me, 1, 0x01020305);
    keep(QStringLiteral("No id"), me, 2, 0);
    Air::PrivateEntry toMaryam;
    toMaryam.peerKey = maryam.toString();
    toMaryam.peerName = QStringLiteral("Maryam");
    toMaryam.ours = true;
    entryStore.markPrivateEntry(keep(QStringLiteral("Private"), me, 3, 0x01020306), toMaryam);
    keep(QStringLiteral("Hers"), maryam, 4, 0x01020307);

    // The key noted at the create reaches the ledger through the queue.
    QTRY_VERIFY_WITH_TIMEOUT(history->ownGroupKeys().contains(chatId), 5000);
    QCOMPARE(history->ownGroupKeys().value(chatId), QVector<QByteArray>{key.getByteArray()});
    Air::OwnSentText entry;
    QVERIFY(history->ownSentText(chatId, 0x01020304, &entry));
    QCOMPARE(entry, Air::ownSentText(chatId, 0x01020304, key.getByteArray(),
                                     QByteArrayLiteral("Salam"), start.toSecsSinceEpoch()));
    QVERIFY(history->ownSentText(chatId, 0x01020305, &entry));
    QCOMPARE(entry.sha256, Air::ownSentHash(QByteArrayLiteral("waves")));
    QVERIFY(!history->ownSentText(chatId, 0x01020306, &entry));
    QVERIFY(!history->ownSentText(chatId, 0x01020307, &entry));

    // The join again gives another key: kept, and nothing more is taken from the history.
    keep(QStringLiteral("Later"), me, 5, 0x01020308);
    const int rejoined = joinedAgain(*core, founded);
    QVERIFY(rejoined >= 0);
    const ToxPk newKey = core->getGroupSelfPublicKey(rejoined);
    QTRY_COMPARE_WITH_TIMEOUT(history->ownGroupKeys().value(chatId).size(), 2, 5000);
    QCOMPARE(history->ownGroupKeys().value(chatId),
             (QVector<QByteArray>{key.getByteArray(), newKey.getByteArray()}));
    QVERIFY(!history->ownSentText(chatId, 0x01020308, &entry));
}

/**
 * KHANDAQ (inbox #74, spec D1): at the next start Core takes the keys the history kept, and a key
 * noted before the ledger listened (a join of a group the profile keeps to join again) is kept
 * then. While no history is kept, nothing is.
 */
void TestChatHistory::theKeysWeHadComeBackAtTheNextStart()
{
    MockSettings coreSettings;
    MockBootstrapListGenerator noNodes;
    const ToxCorePtr core = offlineCore(coreSettings, noNodes);
    QVERIFY(core);
    // Noted before anybody listens, as at the start.
    const int founded = core->createGroup(QStringLiteral("Kept"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const ToxPk now = core->getGroupSelfPublicKey(founded);
    const QByteArray chatId =
        core->getGroupPersistentId(static_cast<uint32_t>(founded)).getByteArray();
    history->noteOwnGroupKey(chatId, oldSelf);
    QVERIFY(core->getGroupPreviousSelfKeys(founded).isEmpty());

    OwnGroupLedger ledger(*core, history.get(), *settings, &entryStore);
    QCOMPARE(core->getGroupPreviousSelfKeys(founded), QVector<ToxPk>{oldSelf});
    QVERIFY(core->isGroupPreviousSelfKey(founded, oldSelf));
    QCOMPARE(history->ownGroupKeys().value(chatId),
             (QVector<QByteArray>{oldSelf.getByteArray(), now.getByteArray()}));

    // No history kept: no key either.
    MockSettings otherSettings;
    const ToxCorePtr other = offlineCore(otherSettings, noNodes);
    QVERIFY(other);
    settings->setEnableLogging(false);
    {
        OwnGroupLedger unkept(*other, history.get(), *settings, &entryStore);
        const int elsewhere =
            other->createGroup(QStringLiteral("Unkept"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
        QVERIFY(elsewhere >= 0);
        QCoreApplication::processEvents();
        settings->setEnableLogging(true);
        QVERIFY(!history->ownGroupKeys().contains(
            other->getGroupPersistentId(static_cast<uint32_t>(elsewhere)).getByteArray()));
    }
}

/**
 * KHANDAQ (30.11.2026, inbox #72, K-01 rule f): a text relayed after newer ones stands by its row
 * in the history after them; the transcript of the group shows it at its time, after a restart
 * too.
 * The newest time of the rows the conversation does not hold is read in the history, which loads
 * none of them; the order loads only the rows it reaches back to.
 */
void TestChatHistory::aRelayedTextStandsAtItsTimeAfterARestart()
{
    const QDateTime start = QDateTime::currentDateTime().addSecs(-180 * 60);
    const size_t rows = 250;
    for (size_t i = 0; i < rows; ++i) {
        dispatcher->onSyncedMessageReceived(i % 2 == 0 ? maryam : yusuf,
                                            QStringLiteral("Row %1").arg(i),
                                            static_cast<uint32_t>(0x1000 + i),
                                            start.addSecs(60 * static_cast<qint64>(i)));
    }
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Late"), 0x2000,
                                        start.addSecs(60 * 20 + 30));
    const ChatLogIdx late{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(late.get(), rows);
    const auto timeOf = [this](size_t idx) {
        return chatHistory->at(ChatLogIdx(idx)).getTimestamp().toMSecsSinceEpoch();
    };
    const qint64 newest = timeOf(rows - 1);
    const qint64 lateMs = timeOf(late.get());
    const qint64 before = timeOf(20);
    QVERIFY(lateMs < timeOf(21));
    QVERIFY(lateMs > before);

    history->sync();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), rows + 1);
    const size_t heldAtStart = chatHistory->firstHeldIdx().get();
    QVERIFY(heldAtStart > 21);
    QCOMPARE(chatHistory->newestTimeIn(ChatLogIdx(0), late + 1), newest);
    QCOMPARE(chatHistory->newestTimeIn(ChatLogIdx(0), ChatLogIdx(21)), before);
    QCOMPARE(chatHistory->firstHeldIdx().get(), heldAtStart);

    DisplayOrder order(*chatHistory, true);
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(rows - 1));
    QVERIFY(!order.placed(late));
    QVERIFY(chatHistory->firstHeldIdx().get()
            >= std::min(heldAtStart, rows - 2 * DisplayOrder::readAhead));
    // Held in part, the history still tells of the rest.
    QCOMPARE(chatHistory->newestTimeIn(ChatLogIdx(0), late + 1), newest);
    QCOMPARE(order.posOf(late), DisplayPos(21));
    QCOMPARE(order.idxAt(DisplayPos(20)), ChatLogIdx(20));
    QCOMPARE(order.idxAt(DisplayPos(22)), ChatLogIdx(21));
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(rows - 1));
    for (size_t pos = 0; pos <= rows; ++pos) {
        const ChatLogIdx expected = pos < 21 ? ChatLogIdx(pos)
                                    : pos == 21 ? late
                                                : ChatLogIdx(pos - 1);
        QCOMPARE(order.idxAt(DisplayPos(pos)), expected);
    }
}

/**
 * KHANDAQ (01.12.2026): toxcore may hand a member's reaction (0x43) over again, after newer ones of
 * theirs and after a restart. The newest of each member wins by the time the packet carries: a
 * copy changes nothing, so a reaction taken back does not come back and one changed does not go
 * back, in this run and after a restart (the entry store keeps the times with the marks).
 */
void TestChatHistory::aReactionThatComesAgainChangesNothingAfterARestartToo()
{
    dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Salam"), 61);
    const ChatLogIdx salam{chatHistory->getNextIdx().get() - 1};
    const quint32 sent = 1795867300;
    const QString hers = Air::LocalStore::hashedKey(maryam.toString());
    const auto shown = [this, salam, &hers] {
        return chatHistory->at(salam).getContentAsMessage().marks.emojiOf(hers);
    };
    const auto react = [this](const QString& emoji, bool add, quint32 time) {
        return chatHistory->applyEffect(maryam, groupReactionOf(yusuf, 61, emoji, add, time),
                                        groupSelf)
            .change;
    };
    QVERIFY(react(QStringLiteral("👍"), true, sent) == Change::Reacted);
    QVERIFY(react(QStringLiteral("❤️"), true, sent + 5) == Change::Reacted);
    QCOMPARE(shown(), QStringLiteral("❤️"));
    // The copy of her first changes nothing.
    QVERIFY(react(QStringLiteral("👍"), true, sent) == Change::None);
    QCOMPARE(shown(), QStringLiteral("❤️"));
    QVERIFY(react(QStringLiteral("*"), false, sent + 9) == Change::Reacted);
    QVERIFY(shown().isEmpty());
    QVERIFY(react(QStringLiteral("❤️"), true, sent + 5) == Change::None);
    QVERIFY(shown().isEmpty());

    // Nor after a restart.
    open();
    QVERIFY(shown().isEmpty());
    QVERIFY(react(QStringLiteral("👍"), true, sent) == Change::None);
    QVERIFY(react(QStringLiteral("❤️"), true, sent + 5) == Change::None);
    QVERIFY(shown().isEmpty());
    // A newer one of hers is news.
    QVERIFY(react(QStringLiteral("🔥"), true, sent + 20) == Change::Reacted);
    QCOMPARE(shown(), QStringLiteral("🔥"));
    open();
    QCOMPARE(shown(), QStringLiteral("🔥"));
}

/**
 * KHANDAQ (task 19 B, 03.12.2026): a start of the app loads the newest 100 entries of the group. A
 * member's reaction to an older text is kept with the marks of that text all the same, and one to
 * ours is told (EffectResult::reactedToOwn) once; the entry shows it once the conversation loads
 * it, after a restart too. Ours is found by the id the entry store keeps for it, or by the ledger
 * of what we sent once the store keeps the ids of newer texts only. A reaction that names another
 * author, an id nobody has, or one of ours coming back changes nothing.
 */
void TestChatHistory::aReactionToOurTextNotLoadedIsToldAndKeptInAGroup()
{
    groupSender.selfKeyInGroup = groupSelf;
    dispatcher->sendMessage(false, QStringLiteral("Our old words"));
    history->sync();
    const ChatLogIdx ours{chatHistory->getNextIdx().get() - 1};
    const uint32_t id = wireNumber(chatHistory->at(ours).getContentAsMessage().message.wireId);
    QVERIFY(id != 0);
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Her old words"), 31);
    const ChatLogIdx hers{chatHistory->getNextIdx().get() - 1};
    for (uint32_t later = 100; later < 220; ++later) {
        dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Later %1").arg(later), later);
    }
    history->sync();
    QCoreApplication::processEvents();
    const quint32 sent = 1795867300;
    const QString heart = QStringLiteral("❤️");
    const QString thumbs = QStringLiteral("👍");
    const QString fire = QStringLiteral("🔥");
    const QString hersHash = Air::LocalStore::hashedKey(maryam.toString());
    const QString hisHash = Air::LocalStore::hashedKey(yusuf.toString());
    const auto apply = [this](const ToxPk& sender, const Air::MessageEffect& effect) {
        return chatHistory->applyEffect(sender, effect, groupSelf);
    };

    open();
    SessionChatLog::EffectResult result =
        apply(maryam, groupReactionOf(groupSelf, id, heart, true, sent));
    QVERIFY(result.change == Change::Reacted);
    QVERIFY(result.reactedToOwn);
    QVERIFY(result.author == idHandler.getSelfPublicKey());
    QCOMPARE(result.before.content, QStringLiteral("Our old words"));
    QCOMPARE(result.marks.emojiOf(hersHash), heart);
    // The same again, and an older one of hers: no news.
    result = apply(maryam, groupReactionOf(groupSelf, id, heart, true, sent));
    QVERIFY(result.change == Change::None);
    QVERIFY(!result.reactedToOwn);
    QVERIFY(apply(maryam, groupReactionOf(groupSelf, id, thumbs, true, sent - 5)).change
            == Change::None);
    // Yusuf's on her text: kept, and none of ours.
    result = apply(yusuf, groupReactionOf(maryam, 31, thumbs, true, sent));
    QVERIFY(result.change == Change::Reacted);
    QVERIFY(!result.reactedToOwn);
    QCOMPARE(result.before.content, QStringLiteral("Her old words"));
    // Her text under another author, an id nobody has, one of ours coming back: nothing.
    QVERIFY(apply(yusuf, groupReactionOf(yusuf, 31, fire, true, sent)).change == Change::None);
    QVERIFY(apply(yusuf, groupReactionOf(groupSelf, id + 5000, fire, true, sent)).change
            == Change::None);
    QVERIFY(apply(groupSelf, groupReactionOf(maryam, 31, fire, true, sent)).change
            == Change::None);

    // Loaded, the entries show them.
    QCOMPARE(chatHistory->at(ours).getContentAsMessage().marks.emojiOf(hersHash), heart);
    QCOMPARE(chatHistory->at(hers).getContentAsMessage().marks.emojiOf(hisHash), thumbs);
    QVERIFY(chatHistory->at(hers).getContentAsMessage().marks.emojiOf(hersHash).isEmpty());

    // The entry store keeps the ids of the newest texts only: the ledger finds ours.
    entryStore.forgetWireIds();
    open();
    result = apply(yusuf, groupReactionOf(groupSelf, id, fire, true, sent));
    QVERIFY(result.change == Change::Reacted);
    QVERIFY(result.reactedToOwn);
    QCOMPARE(result.before.content, QStringLiteral("Our old words"));
    QVERIFY(apply(yusuf, groupReactionOf(groupSelf, id, fire, true, sent)).change == Change::None);
    open();
    const Air::EntryMarks marks = chatHistory->at(ours).getContentAsMessage().marks;
    QCOMPARE(marks.emojiOf(hersHash), heart);
    QCOMPARE(marks.emojiOf(hisHash), fire);
}

/**
 * KHANDAQ (task 19 B, 03.12.2026): what the conversation of a group tells the book of the chat list
 * (docs/DESIGN-chatlist-badges.md §2). A text that lists our key in the group in its mention block,
 * or replies to a message of ours, is an unread mention, live or relayed from the history of the
 * group; one that says our name alone is none, and so is ours. A member's reaction to our text is
 * new once, changed it is the new emoji; seen, it goes, taken back changes nothing, given again it
 * is new again. An edit that takes our key out, and a deletion, take the mention; an edit that puts
 * it into an unread text makes one.
 */
void TestChatHistory::aGroupKeepsTheMarksOfOurKeyUntilTheyAreSeen()
{
    groupSender.selfKeyInGroup = groupSelf;
    ChatBadgeBook book(history.get());
    chatHistory->setBadgeBook(
        &book, [] { return groupSelf; },
        [](qint64 timeMs) {
            std::ignore = timeMs;
            return true;
        });
    const QString chatKey = group->getPersistentId().toString();
    Air::Mention us;
    us.key = groupSelf.toString();
    us.handle = QStringLiteral("isa");
    Air::Mention him;
    him.key = yusuf.toString();
    him.handle = QStringLiteral("yusuf");
    const auto keyOf = [&chatKey](const ToxPk& author, const QDateTime& time) {
        return Air::textEntryKey(chatKey, author.toString(), time.toMSecsSinceEpoch());
    };
    const auto newest = [this]() -> const ChatLogItem& {
        return chatHistory->at(chatHistory->getNextIdx() - 1);
    };

    dispatcher->onMessageReceived(maryam, false,
                                  Air::mentionBlock({him, us}) + QStringLiteral("@yusuf @isa look"),
                                  300);
    const QString hers = keyOf(maryam, newest().getTimestamp());
    dispatcher->onMessageReceived(yusuf, false, QStringLiteral("@isa by name alone"), 301);
    const QString byName = keyOf(yusuf, newest().getTimestamp());
    // An entry is known by its author and its time to the millisecond: the next one of the same
    // author comes later.
    QTest::qSleep(2);
    Air::ReplyMeta head;
    head.localId = 3;
    head.authorKey = groupSelf.toString();
    head.timeMs = QDateTime::currentMSecsSinceEpoch() - 60000;
    head.authorName = QStringLiteral("Isa");
    head.words = QStringLiteral("Earlier words");
    dispatcher->onMessageReceived(yusuf, false, Air::replyHead(head) + QStringLiteral("Agreed"),
                                  302);
    const QDateTime written = QDateTime::currentDateTime().addSecs(-600);
    dispatcher->onSyncedMessageReceived(
        yusuf, Air::mentionBlock({us}) + QStringLiteral("@isa from before"), 0x0A0B0C0D, written);
    QCOMPARE(book.summary(chatKey).mentions, 3);
    QVERIFY(book.holdsMention(chatKey, hers));
    QVERIFY(!book.holds(chatKey, byName));
    // The first in the log leads: the relayed one, written before the others.
    QCOMPARE(book.summary(chatKey).mentionTarget, keyOf(yusuf, written));
    // The same relayed again joins nothing; ours with our key is none.
    dispatcher->onSyncedMessageReceived(
        yusuf, Air::mentionBlock({us}) + QStringLiteral("@isa from before"), 0x0A0B0C0D, written);
    dispatcher->sendMessage(false, Air::mentionBlock({us}) + QStringLiteral("@isa a note"));
    QCOMPARE(book.summary(chatKey).mentions, 3);

    // An edit that takes our key out takes the mention; one that puts it in makes one.
    const auto editOf = [](quint32 id, const QString& text) {
        Air::MessageEffect effect;
        if (!Air::readGroupPacket(Air::groupEditPacket(Air::groupWireId(id), 1795867300, text),
                                  &effect)) {
            return Air::MessageEffect();
        }
        return effect;
    };
    QVERIFY(chatHistory->applyEffect(maryam, editOf(300, QStringLiteral("look")), groupSelf).change
            == Change::Edited);
    QVERIFY(!book.holds(chatKey, hers));
    QVERIFY(chatHistory
                ->applyEffect(yusuf,
                              editOf(301, Air::mentionBlock({us}) + QStringLiteral("@isa now")),
                              groupSelf)
                .change
            == Change::Edited);
    QVERIFY(book.holdsMention(chatKey, byName));
    // A deletion takes it.
    QVERIFY(chatHistory->applyEffect(yusuf, deletionOf(Anchor::Text, Air::groupWireId(301)),
                                     groupSelf)
                .change
            == Change::Deleted);
    QVERIFY(!book.holds(chatKey, byName));
    QCOMPARE(book.summary(chatKey).mentions, 2);

    // Reactions to our text.
    dispatcher->sendMessage(false, QStringLiteral("Our words"));
    const ChatLogItem& ourItem = newest();
    const QString ours = keyOf(idHandler.getSelfPublicKey(), ourItem.getTimestamp());
    const uint32_t id = wireNumber(ourItem.getContentAsMessage().message.wireId);
    QVERIFY(id != 0);
    const quint32 sent = 1795867300;
    const auto react = [&](const ToxPk& who, const ToxPk& author, quint32 messageId,
                           const QString& emoji, bool add, quint32 time) {
        return chatHistory
            ->applyEffect(who, groupReactionOf(author, messageId, emoji, add, time), groupSelf)
            .change;
    };
    QVERIFY(react(maryam, groupSelf, id, QStringLiteral("❤️"), true, sent) == Change::Reacted);
    QCOMPARE(book.summary(chatKey).reactions, 1);
    QCOMPARE(book.summary(chatKey).emoji, QStringLiteral("❤️"));
    QCOMPARE(book.summary(chatKey).reactionTarget, ours);
    // Again, and a member's on a text of hers: nothing new.
    std::ignore = react(maryam, groupSelf, id, QStringLiteral("❤️"), true, sent + 1);
    QVERIFY(react(yusuf, maryam, 300, QStringLiteral("👍"), true, sent) == Change::Reacted);
    QCOMPARE(book.summary(chatKey).reactions, 1);
    QCOMPARE(book.summary(chatKey).emoji, QStringLiteral("❤️"));
    // Changed: one new reaction, the new emoji.
    QVERIFY(react(maryam, groupSelf, id, QStringLiteral("👍"), true, sent + 2) == Change::Reacted);
    QCOMPARE(book.summary(chatKey).reactions, 1);
    QCOMPARE(book.summary(chatKey).emoji, QStringLiteral("👍"));
    // Seen, it goes; taken back then, nothing changes; given again, it is new again.
    book.seen(chatKey, {ours});
    QCOMPARE(book.summary(chatKey).reactions, 0);
    QVERIFY(react(maryam, groupSelf, id, QStringLiteral("👍"), false, sent + 3) == Change::Reacted);
    QCOMPARE(book.summary(chatKey).reactions, 0);
    QVERIFY(react(maryam, groupSelf, id, QStringLiteral("🔥"), true, sent + 4) == Change::Reacted);
    QCOMPARE(book.summary(chatKey).reactions, 1);
    QCOMPARE(book.summary(chatKey).emoji, QStringLiteral("🔥"));
    // Taken back before it was seen, it goes.
    QVERIFY(react(maryam, groupSelf, id, QStringLiteral("🔥"), false, sent + 5) == Change::Reacted);
    QCOMPARE(book.summary(chatKey).reactions, 0);
    // The history cleared takes every mark.
    QVERIFY(react(yusuf, groupSelf, id, QStringLiteral("😂"), true, sent + 6) == Change::Reacted);
    QVERIFY(!book.summary(chatKey).isEmpty());
    QVERIFY(chatHistory->clearHistory());
    QVERIFY(book.summary(chatKey).isEmpty());
}

/**
 * KHANDAQ (task 19 B, 03.12.2026): the book writes each change into the history, and a start reads
 * it back as it was: the marks in the order they came, a changed one as the newest, what was seen
 * or cleared gone (docs/DESIGN-chatlist-badges.md §6). A large group, 500 unread mentions among
 * 10 000 messages, is read back in one query.
 */
void TestChatHistory::theMarksOfTheChatListComeBackAfterARestart()
{
    const QString chat = QStringLiteral("CHAT");
    const QString other = QStringLiteral("OTHER");
    {
        ChatBadgeBook first(history.get());
        first.setReaction(chat, QStringLiteral("e1"), 1000, QStringLiteral("a"),
                          QStringLiteral("❤️"));
        first.addMention(chat, QStringLiteral("e2"), 2000, QStringLiteral("b"));
        first.setReaction(chat, QStringLiteral("e3"), 3000, QStringLiteral("a"),
                          QStringLiteral("👍"));
        first.setReaction(chat, QStringLiteral("e0"), 500, QStringLiteral("c"),
                          QStringLiteral("😂"));
        first.setReaction(chat, QStringLiteral("e3"), 3000, QStringLiteral("a"),
                          QStringLiteral("🔥"));
        first.seen(chat, {QStringLiteral("e1")});
        first.addMention(other, QStringLiteral("x"), 5, QStringLiteral("c"));
        first.clear(other);
        history->sync();

        ChatBadgeBook second(history.get());
        QCOMPARE(second.marks(chat), first.marks(chat));
        QVERIFY(second.summary(chat) == first.summary(chat));
        QCOMPARE(second.summary(chat).reactions, 2);
        QCOMPARE(second.summary(chat).emoji, QStringLiteral("🔥"));
        QCOMPARE(second.summary(chat).reactionTarget, QStringLiteral("e0"));
        QCOMPARE(second.summary(chat).mentions, 1);
        QVERIFY(second.summary(other).isEmpty());
        second.clear(chat);
        history->sync();
    }

    ChatBadgeBook large(history.get());
    for (int message = 0; message < 10000; ++message) {
        if (message % 20 == 7) {
            large.addMention(chat, QStringLiteral("m%1").arg(message), 1000LL * message,
                             QStringLiteral("a"));
        }
    }
    history->sync();
    QElapsedTimer took;
    took.start();
    ChatBadgeBook again(history.get());
    const qint64 reading = took.elapsed();
    QCOMPARE(again.summary(chat).mentions, 500);
    QCOMPARE(again.summary(chat).mentionTarget, QStringLiteral("m7"));
    QVERIFY2(reading < 2000, qPrintable(QStringLiteral("%1 ms to read them back").arg(reading)));
}

/**
 * KHANDAQ (task 19 B, 03.12.2026): the same between two people, where a text is known by its msgV3
 * id and a file by its id: a reaction to an older text or file, ours or theirs, is kept, one to
 * ours is told once, and the entries show them after a restart. One to an id the chat does not
 * keep, or one of ours coming back, changes nothing.
 */
void TestChatHistory::aReactionToAMessageNotLoadedIsKeptBetweenTwoPeople()
{
    Friend person(0, maryam);
    const ChatId& chatId = person.getPersistentId();
    const ToxPk self = idHandler.getSelfPublicKey();
    const QByteArray ourText(32, 'T');
    const QByteArray herText(32, 'H');
    const QByteArray ourFile(32, 'F');
    const QDateTime start = QDateTime::currentDateTime().addSecs(-3600);
    history->addNewMessage(chatId, QStringLiteral("Our old words"), self, start, true,
                           ExtensionSet(), QStringLiteral("Me"), {}, ourText);
    history->addNewMessage(chatId, QStringLiteral("Her old words"), maryam, start.addSecs(1), true,
                           ExtensionSet(), QStringLiteral("Maryam"), {}, herText);
    history->addNewFileMessage(chatId, ourFile, QStringLiteral("plan.pdf"),
                               QStringLiteral("/files/plan.pdf"), 10, self, start.addSecs(2),
                               QStringLiteral("Me"), ToxFile::SENDING);
    for (int later = 0; later < 120; ++later) {
        history->addNewMessage(chatId, QStringLiteral("Later %1").arg(later), maryam,
                               start.addSecs(10 + later), true, ExtensionSet(),
                               QStringLiteral("Maryam"));
    }
    history->sync();
    QCoreApplication::processEvents();
    const QString heart = QStringLiteral("❤️");
    const QString thumbs = QStringLiteral("👍");
    const QString hersHash = Air::LocalStore::hashedKey(maryam.toString());
    const auto reactionOf = [](Anchor anchor, const QByteArray& anchorId, const QString& emoji) {
        Air::MessageEffect effect;
        if (!Air::readFriendPacket(
                Air::friendReactionPacket(anchor, anchorId, 1795867300, emoji, true), &effect)) {
            return Air::MessageEffect();
        }
        return effect;
    };
    WaitingDispatcher waiting;
    std::unique_ptr<ChatHistory> personHistory;
    const auto restart = [&] {
        history->sync();
        personHistory.reset(new ChatHistory(person, history.get(), idHandler, *settings, waiting,
                                            friendList, groupList, &entryStore));
    };

    restart();
    SessionChatLog::EffectResult result =
        personHistory->applyEffect(maryam, reactionOf(Anchor::Text, ourText, heart), self);
    QVERIFY(result.change == Change::Reacted);
    QVERIFY(result.reactedToOwn);
    QVERIFY(result.author == self);
    QCOMPARE(result.before.content, QStringLiteral("Our old words"));
    const auto reactAgain = [&] {
        return personHistory->applyEffect(maryam, reactionOf(Anchor::Text, ourText, heart), self)
            .change;
    };
    QVERIFY(reactAgain() == Change::None);
    result = personHistory->applyEffect(maryam, reactionOf(Anchor::File, ourFile, thumbs), self);
    QVERIFY(result.change == Change::Reacted);
    QVERIFY(result.reactedToOwn);
    QCOMPARE(result.file.fileName, QStringLiteral("plan.pdf"));
    result = personHistory->applyEffect(maryam, reactionOf(Anchor::Text, herText, thumbs), self);
    QVERIFY(result.change == Change::Reacted);
    QVERIFY(!result.reactedToOwn);
    QVERIFY(result.author == maryam);
    QVERIFY(personHistory->applyEffect(maryam, reactionOf(Anchor::Text, QByteArray(32, 'X'), heart),
                                       self)
                .change
            == Change::None);
    QVERIFY(personHistory->applyEffect(self, reactionOf(Anchor::Text, herText, heart), self).change
            == Change::None);

    // After a restart: kept, and the same again is no news.
    restart();
    QVERIFY(reactAgain() == Change::None);
    QCOMPARE(personHistory->at(ChatLogIdx{0}).getContentAsMessage().marks.emojiOf(hersHash), heart);
    QCOMPARE(personHistory->at(ChatLogIdx{1}).getContentAsMessage().marks.emojiOf(hersHash),
             thumbs);
    QCOMPARE(personHistory->at(ChatLogIdx{2}).getContentAsFile().marks.emojiOf(hersHash), thumbs);
    personHistory.reset();
    history->sync();
}

/**
 * KHANDAQ (01.12.2026): a member relays from the history of the group a text the conversation keeps
 * under its author and id, after a restart, when Core knows no copy of it (Air::SyncedTextLedger).
 * Its words are the old ones its author edited since: it makes no second entry, leaves the edit
 * as it is and is not told, relayed by another member or by its author; so for a text kept under
 * "Author not confirmed" that its author edited too. Another text of theirs is news.
 */
void TestChatHistory::aRelayedCopyOfAnEditedTextChangesNothingAfterARestart()
{
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("See you at five"), 81);
    const ChatLogIdx live{chatHistory->getNextIdx().get() - 1};
    const QDateTime liveAt = chatHistory->at(live).getTimestamp();
    const QDateTime relayedAt = QDateTime::currentDateTime().addSecs(-10 * 60);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("At the mosque"), 82, relayedAt);
    const ChatLogIdx relayed{chatHistory->getNextIdx().get() - 1};
    QVERIFY(chatHistory->at(relayed).isAuthorUnconfirmed());
    const auto editOf = [](quint32 messageId, const QString& words) {
        Air::MessageEffect edit;
        edit.kind = Air::MessageEffect::Kind::Edit;
        edit.anchor = Anchor::Text;
        edit.anchorId = Air::groupWireId(messageId);
        edit.time = 1795867400;
        edit.text = words;
        return edit;
    };
    const auto edited = [this](const Air::MessageEffect& edit) {
        return chatHistory->applyEffect(maryam, edit, groupSelf).change == Change::Edited;
    };
    QVERIFY(edited(editOf(81, QStringLiteral("See you at six"))));
    QVERIFY(edited(editOf(82, QStringLiteral("At home"))));
    const size_t count = chatHistory->getNextIdx().get();

    open();
    told.clear();
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("See you at five"), 81, liveAt);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("See you at five"), 81, liveAt,
                                        true);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("At the mosque"), 82, relayedAt);
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("At the mosque"), 82, relayedAt,
                                        true);
    QVERIFY(told.empty());
    QCOMPARE(chatHistory->getNextIdx().get(), count);
    QCOMPARE(chatHistory->at(live).getContentAsMessage().message.content,
             QStringLiteral("See you at six"));
    QCOMPARE(chatHistory->at(relayed).getContentAsMessage().message.content,
             QStringLiteral("At home"));
    QVERIFY(chatHistory->at(live).getContentAsMessage().marks.edited);

    // Another text of hers is news.
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Salam"), 83, relayedAt.addSecs(1));
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(chatHistory->getNextIdx().get(), count + 1);
}

/**
 * KHANDAQ (parity GRP-06): nothing of a cleared conversation is shown, found or kept, with entries
 * the conversation had not loaded too; what comes after it is, here and after a restart.
 */
void TestChatHistory::aClearedConversationIsEmptyAndGoesOn()
{
    const QDateTime start = QDateTime::currentDateTime().addDays(-3);
    for (int i = 0; i < 150; ++i) {
        history->addNewMessage(family, QStringLiteral("Before %1").arg(i), maryam,
                               start.addSecs(i * 60), true, ExtensionSet(),
                               QStringLiteral("Maryam"));
    }
    open();
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Just now"), 41);
    QCOMPARE(chatHistory->getFirstIdx(), ChatLogIdx(0));
    QCOMPARE(chatHistory->getNextIdx(), ChatLogIdx(151));
    QVERIFY(chatHistory->firstHeldIdx() > ChatLogIdx(0));

    QSignalSpy cleared(chatHistory.get(), &IChatLog::cleared);
    QVERIFY(chatHistory->clearHistory());
    QCOMPARE(cleared.count(), 1);
    QCOMPARE(chatHistory->getFirstIdx(), ChatLogIdx(151));
    QCOMPARE(chatHistory->getNextIdx(), ChatLogIdx(151));
    for (ChatLogIdx idx = chatHistory->firstHeldIdx(); idx < ChatLogIdx(151); ++idx) {
        // A line the view still has asks for its entry, which says that it is gone.
        QVERIFY(!chatHistory->isShown(idx));
        std::ignore = chatHistory->at(idx);
    }
    QCOMPARE(history->getNumMessagesForChat(family), size_t{0});
    QVERIFY(chatHistory->getDateIdxs(start.date(), 10).empty());
    int dated = 0;
    chatHistory->entriesDated(0, QDateTime::currentMSecsSinceEpoch() + 1000,
                              [](const ChatLogItem&) { return true; },
                              [&dated](const IChatLog::DatedPlace&, const ChatLogItem&) {
                                  ++dated;
                              });
    QCOMPARE(dated, 0);
    const SearchResult none = chatHistory->searchBackward(SearchPos{chatHistory->getNextIdx(), 0},
                                                          QStringLiteral("Before"),
                                                          ParameterSearch());
    QVERIFY(!none.found);

    // It goes on, under the indexes after those that went.
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("After"), 42);
    dispatcher->sendMessage(false, QStringLiteral("Ours after"));
    QCOMPARE(chatHistory->getNextIdx(), ChatLogIdx(153));
    QCOMPARE(chatHistory->at(ChatLogIdx(151)).getContentAsMessage().message.content,
             QStringLiteral("After"));
    QVERIFY(chatHistory->isShown(ChatLogIdx(151)));
    history->sync();
    QCOMPARE(history->getNumMessagesForChat(family), size_t{2});
    const auto dates = chatHistory->getDateIdxs(QDate::currentDate(), 10);
    QCOMPARE(dates.size(), size_t{1});
    QCOMPARE(dates.front().idx, ChatLogIdx(151));
    chatHistory->entriesDated(0, QDateTime::currentMSecsSinceEpoch() + 1000,
                              [](const ChatLogItem&) { return true; },
                              [&dated](const IChatLog::DatedPlace& place, const ChatLogItem&) {
                                  ++dated;
                                  QVERIFY(place.row < 0);
                              });
    QCOMPARE(dated, 2);
    // Twice.
    QVERIFY(chatHistory->clearHistory());
    QCOMPARE(chatHistory->getFirstIdx(), ChatLogIdx(153));
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("And again"), 43);

    open();
    QCOMPARE(chatHistory->getFirstIdx(), ChatLogIdx(0));
    QCOMPARE(chatHistory->getNextIdx(), ChatLogIdx(1));
    QCOMPARE(chatHistory->at(ChatLogIdx(0)).getContentAsMessage().message.content,
             QStringLiteral("And again"));
}

/**
 * KHANDAQ (task 19C, CNT-12): Clear history in the dossier of a person clears the conversation as a
 * group's is cleared, nothing waiting or with messages that still wait for the person. Those go
 * with it, unsent: from the queue, from the dispatcher and from the next start. Their queue rows go
 * too and are not kept as cancelled, which at the next start would remove the history rows of
 * their numbers: by then those may be messages written after the clear.
 */
void TestChatHistory::aPersonsHistoryClearsWithWhatWaitsForThem()
{
    Friend person(0, maryam);
    const ChatId& chatId = person.getPersistentId();
    const auto said = [this, &chatId](const QString& text) {
        history->addNewMessage(chatId, text, maryam, QDateTime::currentDateTime(), true,
                               ExtensionSet(), QStringLiteral("Maryam"));
    };
    {
        WaitingDispatcher waiting;
        ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting,
                                  friendList, groupList, &entryStore);
        said(QStringLiteral("Between us"));
        history->sync();
        QSignalSpy cleared(&personHistory, &IChatLog::cleared);
        QSignalSpy queue(&personHistory, &ChatHistory::queueChanged);
        QVERIFY(personHistory.clearHistory());
        QCOMPARE(cleared.count(), 1);
        QCOMPARE(queue.count(), 0);
        QVERIFY(waiting.cancelled.isEmpty());
        history->sync();
        QCOMPARE(history->getNumMessagesForChat(chatId), size_t{0});
    }
    {
        WaitingDispatcher waiting;
        ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting,
                                  friendList, groupList, &entryStore);
        said(QStringLiteral("Between us"));
        std::ignore = waiting.sendMessage(false, QStringLiteral("Not yet"));
        std::ignore = waiting.sendMessage(false, QStringLiteral("Nor this"));
        QCOMPARE(personHistory.queuedMessages().size(), 2);
        history->sync();
        QCOMPARE(history->getNumMessagesForChat(chatId), size_t{3});
        QSignalSpy cleared(&personHistory, &IChatLog::cleared);
        QSignalSpy queue(&personHistory, &ChatHistory::queueChanged);
        QVERIFY(personHistory.clearHistory());
        QCOMPARE(cleared.count(), 1);
        QCOMPARE(queue.count(), 1);
        QVERIFY(personHistory.queuedMessages().isEmpty());
        QCOMPARE(waiting.cancelled.size(), 2);
        QCOMPARE(personHistory.getFirstIdx(), personHistory.getNextIdx());
        history->sync();
        QCOMPARE(history->getNumMessagesForChat(chatId), size_t{0});
        QVERIFY(history->getOutbox()->entriesForChat(chatId).isEmpty());
    }
    {
        // Written after the clear, under the numbers the rows that went had: kept at the next
        // start, when the queue is opened again.
        WaitingDispatcher waiting;
        ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting,
                                  friendList, groupList, &entryStore);
        said(QStringLiteral("After"));
        std::ignore = waiting.sendMessage(false, QStringLiteral("Ours after"));
        std::ignore = waiting.sendMessage(false, QStringLiteral("And again"));
        history->sync();
        QCOMPARE(history->getNumMessagesForChat(chatId), size_t{3});
        Outbox nextStart(database);
        QCOMPARE(history->getNumMessagesForChat(chatId), size_t{3});
        QCOMPARE(nextStart.entriesForChat(chatId).size(), 2);
    }
    history->sync();
}

/**
 * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.2): Delete of a text of ours still on its way.
 * To a person, one the queue holds leaves the conversation and the queue, and the dispatcher lets
 * go of it, as Cancel in the tray does. In a group, one that waits for the group goes no more,
 * not when the group takes texts again and not at the next start either. One that went is no text
 * to take back.
 */
void TestChatHistory::deleteTakesBackATextThatWaitsAndItNeverGoes()
{
    Friend person(0, maryam);
    const ChatId& personId = person.getPersistentId();
    {
        WaitingDispatcher waiting;
        ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting,
                                  friendList, groupList, &entryStore);
        std::ignore = waiting.sendMessage(false, QStringLiteral("Not yet"));
        std::ignore = waiting.sendMessage(false, QStringLiteral("Stays"));
        const ChatLogIdx first(personHistory.getNextIdx().get() - 2);
        QCOMPARE(personHistory.queuedMessages().size(), 2);
        QSignalSpy queue(&personHistory, &ChatHistory::queueChanged);
        QVERIFY(personHistory.takeBackQueued(first));
        QCOMPARE(queue.count(), 1);
        QVERIFY(!personHistory.isShown(first));
        QCOMPARE(personHistory.queuedMessages().size(), 1);
        QCOMPARE(personHistory.queuedMessages().first().text, QStringLiteral("Stays"));
        QCOMPARE(waiting.cancelled.size(), 1);
        // Gone already: nothing to take back twice.
        QVERIFY(!personHistory.takeBackQueued(first));
        QCOMPARE(waiting.cancelled.size(), 1);
        history->sync();
        QCOMPARE(history->getOutbox()->entriesForChat(personId).size(), 1);
    }

    // In a group that takes no text now, ours waits.
    groupSender.takes = false;
    groupSender.sent.clear();
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Waits for the group"));
    const ChatLogIdx waits(chatHistory->getNextIdx().get() - 1);
    QCOMPARE(chatHistory->at(waits).getContentAsMessage().state, MessageState::pending);
    QVERIFY(chatHistory->takeBackQueued(waits));
    QVERIFY(!chatHistory->takeBackQueued(waits));
    QVERIFY(chatHistory->deleteEntry(waits));
    // The group takes texts again: the next one goes, alone.
    groupSender.takes = true;
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Goes"));
    QCOMPARE(groupSender.sent, QStringList{QStringLiteral("Goes")});
    // One that went is not taken back.
    QVERIFY(!chatHistory->takeBackQueued(ChatLogIdx(chatHistory->getNextIdx().get() - 1)));
    // Nor does the next start send it.
    history->sync();
    QVERIFY(history->getUndeliveredMessagesForChat(group->getPersistentId()).isEmpty());
    open();
    QCOMPARE(groupSender.sent, QStringList{QStringLiteral("Goes")});
}

/**
 * KHANDAQ (parity MSG-03, X-9 3.1): a text of ours that never left changes in place, in one step:
 * what goes, the entry (no mark "edited"), the queue of a person and its row for the next start,
 * the history. One that left, or one kept from an earlier run, is not changed.
 */
void TestChatHistory::aTextThatNeverLeftChangesInPlace()
{
    Friend person(0, maryam);
    const ChatId& personId = person.getPersistentId();
    {
        WaitingDispatcher waiting;
        ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting,
                                  friendList, groupList, &entryStore);
        const auto sent = waiting.sendMessage(false, QStringLiteral("Meet at five"));
        const ChatLogIdx text(personHistory.getNextIdx().get() - 1);
        QVERIFY(personHistory.waitsUnsent(text));
        QSignalSpy queue(&personHistory, &ChatHistory::queueChanged);
        QVERIFY(personHistory.changeQueued(text, QStringLiteral("Meet at six")));
        QCOMPARE(waiting.changed.value(sent.first), QStringLiteral("Meet at six"));
        QCOMPARE(queue.count(), 1);
        const ChatLogMessage& entry = personHistory.at(text).getContentAsMessage();
        QCOMPARE(entry.message.content, QStringLiteral("Meet at six"));
        QVERIFY(!entry.marks.edited);
        QCOMPARE(personHistory.queuedMessages().first().text, QStringLiteral("Meet at six"));
        // It went: no more in place.
        waiting.went.insert(sent.first);
        QVERIFY(!personHistory.waitsUnsent(text));
        QVERIFY(!personHistory.changeQueued(text, QStringLiteral("Meet at seven")));
        QCOMPARE(personHistory.at(text).getContentAsMessage().message.content,
                 QStringLiteral("Meet at six"));
        history->sync();
    }
    {
        // The next start sends the new words, and the text kept from then counts as left.
        WaitingDispatcher waiting;
        ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting,
                                  friendList, groupList, &entryStore);
        const QVector<ChatHistory::QueuedMessage> queued = personHistory.queuedMessages();
        QCOMPARE(queued.size(), 1);
        QCOMPARE(queued.first().text, QStringLiteral("Meet at six"));
        ChatLogIdx kept{0};
        QVERIFY(personHistory.queuedIdx(queued.first().outboxId, &kept));
        QVERIFY(!personHistory.waitsUnsent(kept));
        QVERIFY(!personHistory.changeQueued(kept, QStringLiteral("Meet at seven")));
        history->sync();
        QCOMPARE(history->getOutbox()->entriesForChat(personId).first().message,
                 QStringLiteral("Meet at six"));
    }

    // In a group that takes no text now, ours waits, and goes with its new words.
    groupSender.takes = false;
    groupSender.sent.clear();
    std::ignore = dispatcher->sendMessage(false, QStringLiteral("Bring the books"));
    const ChatLogIdx waits(chatHistory->getNextIdx().get() - 1);
    QVERIFY(chatHistory->waitsUnsent(waits));
    QVERIFY(chatHistory->changeQueued(waits, QStringLiteral("Bring the maps")));
    QVERIFY(!chatHistory->at(waits).getContentAsMessage().marks.edited);
    groupSender.takes = true;
    group->regeneratePeerList();
    QTRY_COMPARE(groupSender.sent, QStringList{QStringLiteral("Bring the maps")});
    QVERIFY(!chatHistory->waitsUnsent(waits));
    QVERIFY(!chatHistory->changeQueued(waits, QStringLiteral("Bring the pens")));
    history->sync();
    open();
    bool found = false;
    for (ChatLogIdx at = chatHistory->getFirstIdx(); at < chatHistory->getNextIdx(); at = at + 1) {
        const ChatLogItem& item = chatHistory->at(at);
        found = found || (item.getContentType() == ChatLogItem::ContentType::message
                          && item.getContentAsMessage().message.content
                                 == QStringLiteral("Bring the maps"));
    }
    QVERIFY(found);
}

/**
 * KHANDAQ (parity GRP-06): the members relay the last hours of a group to whoever asks: a text or a
 * file cleared here, theirs or ours, comes back neither in this run nor after a restart. One that
 * was no part of the history is news.
 */
void TestChatHistory::whatAMemberCouldRelayStaysCleared()
{
    groupSender.selfKeyInGroup = oldSelf;
    const QDateTime written = QDateTime::currentDateTime().addSecs(-60);
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Live"), 51);
    dispatcher->onSyncedMessageReceived(yusuf, QStringLiteral("Relayed"), 52, written);
    dispatcher->sendMessage(false, QStringLiteral("Ours"));
    const ChatLogIdx sent{chatHistory->getNextIdx().get() - 1};
    const uint32_t ours = wireNumber(chatHistory->at(sent).getContentAsMessage().message.wireId);
    QVERIFY(ours != 0);
    chatHistory->onFileUpdated(maryam, offeredFile(5, fileId, QStringLiteral("photo.jpg"),
                                                   ToxFile::RECEIVING));
    history->sync();
    // One of days ago, which nobody relays any more, is not kept as deleted.
    history->addNewMessage(family, QStringLiteral("Old"), maryam,
                           QDateTime::currentDateTime().addDays(-2), true, ExtensionSet(),
                           QStringLiteral("Maryam"));
    entryStore.setWireId(Air::textEntryKey(family.toString(), maryam.toString(),
                                           QDateTime::currentDateTime().addDays(-2)
                                               .toMSecsSinceEpoch()),
                         Air::groupWireId(53));

    QVERIFY(chatHistory->clearHistory());
    QVERIFY(chatHistory->isDeleted(maryam, Anchor::Text, Air::groupWireId(51)));
    QVERIFY(chatHistory->isDeleted(yusuf, Anchor::Text, Air::groupWireId(52)));
    QVERIFY(chatHistory->isDeleted(maryam, Anchor::File, fileId));
    QVERIFY(!chatHistory->isDeleted(maryam, Anchor::Text, Air::groupWireId(53)));
    // As AirLocal forgets them with the history.
    entryStore.forgetWireIds();
    groupSender.selfKeyInGroup = newSelf;
    for (int run = 0; run < 2; ++run) {
        const ChatLogIdx before = chatHistory->getNextIdx();
        told.clear();
        dispatcher->onMessageReceived(maryam, false, QStringLiteral("Live"), 51);
        dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Live"), 51, written);
        dispatcher->onSyncedMessageReceived(yusuf, QStringLiteral("Relayed"), 52, written);
        dispatcher->onSyncedOwnTextReceived(oldSelf, QStringLiteral("Ours"),
                                            QByteArrayLiteral("Ours"), ours, written);
        QCOMPARE(chatHistory->getNextIdx(), before);
        QVERIFY(told.empty());
        open();
    }
    dispatcher->onSyncedMessageReceived(yusuf, QStringLiteral("News"), 54, written);
    QCOMPARE(told.size(), size_t{1});
}

/** KHANDAQ (parity GRP-06): a file under way goes on where it stands; a restart has none of it. */
void TestChatHistory::aFileUnderWayStaysWhenTheConversationIsCleared()
{
    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Words"), 61);
    ToxFile moving = offeredFile(7, fileId, QStringLiteral("photo.jpg"), ToxFile::RECEIVING);
    chatHistory->onFileUpdated(maryam, moving);
    moving.status = ToxFile::TRANSMITTING;
    chatHistory->onFileUpdated(maryam, moving);
    const ChatLogIdx fileIdx{chatHistory->getNextIdx().get() - 1};
    history->sync();

    QVERIFY(chatHistory->clearHistory());
    QVERIFY(chatHistory->isShown(fileIdx));
    QVERIFY(!chatHistory->isShown(fileIdx - 1));
    QVERIFY(chatHistory->getFirstIdx() > fileIdx);
    moving.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, moving);
    QCOMPARE(chatHistory->at(fileIdx).getContentAsFile().file.status, ToxFile::FINISHED);
    history->sync();
    QCOMPARE(history->getNumMessagesForChat(family), size_t{0});
    open();
    QCOMPARE(chatHistory->getNextIdx(), ChatLogIdx(0));
}

/**
 * KHANDAQ (MED-20, docs/LARGE-FILES.md section 11.2): a file of a member that was coming when the
 * app was closed is read after the start as one that stopped then, and nothing else is: neither
 * one that came, one that waits for a tap, one that stopped in that run, nor a file of ours. The
 * mark of an author nothing proved stays on its row.
 */
void TestChatHistory::aFileOfAMemberUnderWayAtTheCloseSaysSoAfterARestart()
{
    const size_t before = chatHistory->getNextIdx().get();
    ToxFile coming = offeredFile(1, QByteArray(32, 'a'), QStringLiteral("coming.mp4"),
                                 ToxFile::RECEIVING);
    ToxFile relayed = offeredFile(2, QByteArray(32, 'b'), QStringLiteral("relayed.jpg"),
                                  ToxFile::RECEIVING);
    relayed.relayed = true;
    relayed.authorUnconfirmed = true;
    ToxFile came = offeredFile(3, QByteArray(32, 'c'), QStringLiteral("came.jpg"),
                               ToxFile::RECEIVING);
    ToxFile waits = offeredFile(4, QByteArray(32, 'd'), QStringLiteral("waits.pdf"),
                                ToxFile::RECEIVING);
    ToxFile stopped = offeredFile(5, QByteArray(32, 'e'), QStringLiteral("stopped.pdf"),
                                  ToxFile::RECEIVING);
    ToxFile ours = offeredFile(6, QByteArray(32, 'f'), QStringLiteral("ours.pdf"),
                               ToxFile::SENDING);
    for (ToxFile* const each : {&coming, &relayed, &came, &waits, &stopped, &ours}) {
        const ToxPk& sender = each == &ours ? idHandler.getSelfPublicKey() : maryam;
        chatHistory->onFileUpdated(sender, *each);
        if (each == &waits) {
            continue;
        }
        each->status = ToxFile::TRANSMITTING;
        each->progress.addSample(each->progress.getFileSize() / 2, QTime::currentTime());
        chatHistory->onFileUpdated(sender, *each);
        // Its next pass writes nothing more.
        chatHistory->onFileUpdated(sender, *each);
    }
    came.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, came);
    // One that stopped in this run (Widget::stopGroupFileArrival) is kept as not come.
    stopped.status = ToxFile::BROKEN;
    chatHistory->onFileUpdated(maryam, stopped);
    ours.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), ours);

    // The app closes with coming and relayed under way, and starts again.
    history->sync();
    QCoreApplication::processEvents();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 6);
    const auto shown = [this, before](size_t offset) -> const ToxFile& {
        return chatHistory->at(ChatLogIdx(before + offset)).getContentAsFile().file;
    };
    QCOMPARE(shown(0).fileName, QStringLiteral("coming.mp4"));
    QCOMPARE(shown(0).status, ToxFile::BROKEN);
    QVERIFY(shown(0).stoppedAtClose);
    QCOMPARE(shown(1).status, ToxFile::BROKEN);
    QVERIFY(shown(1).stoppedAtClose);
    QVERIFY(shown(1).authorUnconfirmed);
    QCOMPARE(shown(2).status, ToxFile::FINISHED);
    QVERIFY(!shown(2).stoppedAtClose);
    // KHANDAQ (MED-17, 11.12.2026): one that waited for a tap still waits for it, and its entry
    // says nothing of a stop; it read CANCELED, as a row of a file starts, which said "You stopped
    // the download".
    QCOMPARE(shown(3).status, ToxFile::INITIALIZING);
    QVERIFY(!shown(3).stoppedAtClose);
    QVERIFY(!shown(3).refusedHere);
    {
        Air::FileFacts facts;
        facts.status = shown(3).status;
        facts.incoming = true;
        facts.group = true;
        facts.size = static_cast<qint64>(shown(3).progress.getFileSize());
        const Air::FileEntryState state = Air::fileEntryState(facts);
        QCOMPARE(state.note, Air::FileNote::None);
        QCOMPARE(state.actions,
                 (QVector<Air::FileAction>{Air::FileAction::Accept, Air::FileAction::Decline}));
    }
    QCOMPARE(shown(4).status, ToxFile::CANCELED);
    QVERIFY(!shown(4).stoppedAtClose);
    QCOMPARE(shown(5).status, ToxFile::FINISHED);
    QVERIFY(!shown(5).stoppedAtClose);

    // Download again: it comes in that entry and its end writes the row again.
    ToxFile again = shown(0);
    again.continued = true;
    again.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(maryam, again);
    again.continued = false;
    again.status = ToxFile::TRANSMITTING;
    chatHistory->onFileUpdated(maryam, again);
    again.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, again);
    history->sync();
    QCoreApplication::processEvents();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 6);
    QCOMPARE(shown(0).status, ToxFile::FINISHED);
    QVERIFY(!shown(0).stoppedAtClose);
}

/**
 * KHANDAQ (docs/LARGE-FILES.md section 5, 13.12.2026): a file of ours in a group that did not go
 * whole, one that waited in transit for our node and one under way at the close, is still ours to
 * send after a start: its row reads as one that waits, not "Not sent", and the history lists it to
 * go again (Widget::resumeWaitingGroupFiles), as the phones keep theirs. One that went whole, one
 * we cancelled and one that failed are not. One that failed and was sent again in its entry is ours
 * to send again until it ends. Gone in its entry, its end writes the row as for any file.
 */
void TestChatHistory::ourGroupFileThatDidNotGoWholeWaitsAgainAfterARestart()
{
    const ChatId& chatId = group->getPersistentId();
    const ToxPk self = idHandler.getSelfPublicKey();
    const size_t before = chatHistory->getNextIdx().get();
    ToxFile waits =
        offeredFile(1, QByteArray(32, '\x61'), QStringLiteral("waits.pdf"), ToxFile::SENDING);
    ToxFile underway =
        offeredFile(2, QByteArray(32, '\x62'), QStringLiteral("underway.mp4"), ToxFile::SENDING);
    ToxFile went =
        offeredFile(3, QByteArray(32, '\x63'), QStringLiteral("went.jpg"), ToxFile::SENDING);
    ToxFile cancelled =
        offeredFile(4, QByteArray(32, '\x64'), QStringLiteral("cancelled.pdf"), ToxFile::SENDING);
    ToxFile failed =
        offeredFile(5, QByteArray(32, '\x65'), QStringLiteral("failed.pdf"), ToxFile::SENDING);
    for (ToxFile* const each : {&waits, &underway, &went, &cancelled, &failed}) {
        chatHistory->onFileUpdated(self, *each);
    }
    // It waits for our node (Widget::onGroupFileSendWaiting), and the other goes.
    waits.status = ToxFile::PAUSED;
    chatHistory->onFileUpdated(self, waits);
    underway.status = ToxFile::TRANSMITTING;
    underway.progress.addSample(underway.progress.getFileSize() / 2, QTime::currentTime());
    chatHistory->onFileUpdated(self, underway);
    went.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(self, went);
    cancelled.status = ToxFile::CANCELED;
    chatHistory->onFileUpdated(self, cancelled);
    failed.status = ToxFile::BROKEN;
    chatHistory->onFileUpdated(self, failed);

    // The app closes and starts again.
    history->sync();
    QCoreApplication::processEvents();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 5);
    const auto shown = [this, before](size_t offset) -> const ToxFile& {
        return chatHistory->at(ChatLogIdx(before + offset)).getContentAsFile().file;
    };
    QCOMPARE(shown(0).status, ToxFile::PAUSED);
    QCOMPARE(shown(1).status, ToxFile::PAUSED);
    QCOMPARE(shown(2).status, ToxFile::FINISHED);
    QCOMPARE(shown(3).status, ToxFile::CANCELED);
    QCOMPARE(shown(4).status, ToxFile::CANCELED);
    {
        // Its entry says that it waits in transit while our node connects, with Cancel.
        Air::FileFacts facts;
        facts.status = shown(0).status;
        facts.incoming = false;
        facts.group = true;
        facts.network = Air::NetworkState::Connecting;
        facts.size = static_cast<qint64>(shown(0).progress.getFileSize());
        const Air::FileEntryState state = Air::fileEntryState(facts);
        QCOMPARE(state.note, Air::FileNote::WaitsOwnNode);
        QCOMPARE(state.actions, (QVector<Air::FileAction>{Air::FileAction::Cancel}));
    }
    const QVector<History::SentFile> waiting = history->waitingSentFiles(chatId);
    QCOMPARE(waiting.size(), 2);
    QCOMPARE(waiting.at(0).fileId, waits.resumeFileId);
    QCOMPARE(waiting.at(0).fileName, QStringLiteral("waits.pdf"));
    QCOMPARE(waiting.at(0).filePath, QStringLiteral("/files/waits.pdf"));
    QCOMPARE(waiting.at(0).size, qint64{1234});
    QVERIFY(waiting.at(0).sentMs > 0);
    QCOMPARE(waiting.at(1).fileId, underway.resumeFileId);

    // The one that waited goes in its entry, whole; the one that failed is sent again in its entry
    // (Send again) and the app closes before it went.
    ToxFile again = shown(0);
    again.continued = true;
    again.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(self, again);
    again.continued = false;
    again.status = ToxFile::TRANSMITTING;
    chatHistory->onFileUpdated(self, again);
    again.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(self, again);
    ToxFile sentAgain = shown(4);
    sentAgain.continued = true;
    sentAgain.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(self, sentAgain);
    history->sync();
    QCoreApplication::processEvents();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 5);
    QCOMPARE(shown(0).status, ToxFile::FINISHED);
    QCOMPARE(shown(4).status, ToxFile::PAUSED);
    QVector<QByteArray> ids;
    for (const History::SentFile& one : history->waitingSentFiles(chatId)) {
        ids.append(one.fileId);
    }
    QCOMPARE(ids, (QVector<QByteArray>{underway.resumeFileId, failed.resumeFileId}));
}

/**
 * KHANDAQ (MED-19, 13.12.2026): a circle of ours into a group where nobody could get it yet waits
 * in the group's queue (GroupChatForm::canSendRecordingNow), and still waits after a start: its row
 * reads as one that waits, under its tag and its name, still a circle, and the history lists it to
 * go again under that tag (Widget::resumeWaitingGroupFiles, Core::queueWaitingGroupFile), as iOS
 * keeps its circle since task 30. One that went whole is not listed.
 */
void TestChatHistory::ourCircleQueuedForAGroupStillWaitsAfterARestart()
{
    const ChatId& chatId = group->getPersistentId();
    const ToxPk self = idHandler.getSelfPublicKey();
    const size_t before = chatHistory->getNextIdx().get();
    const QByteArray tag = Air::VideoMessage::writeTag(
        2000, Air::VideoMessage::sidePx, QByteArray(Air::VideoMessage::randomBytes, '\x5e'));
    const QByteArray wentTag = Air::VideoMessage::writeTag(
        3000, Air::VideoMessage::sidePx, QByteArray(Air::VideoMessage::randomBytes, '\x5f'));
    QCOMPARE(tag.size(), 32);
    ToxFile circle =
        offeredFile(1, tag, QStringLiteral("circle_0a0b0c0d.mp4"), ToxFile::SENDING);
    ToxFile went =
        offeredFile(2, wentTag, QStringLiteral("circle_1a1b1c1d.mp4"), ToxFile::SENDING);
    chatHistory->onFileUpdated(self, circle);
    chatHistory->onFileUpdated(self, went);
    // Nobody in the group to send it to (Widget::onGroupFileSendWaiting); the other went.
    circle.status = ToxFile::PAUSED;
    chatHistory->onFileUpdated(self, circle);
    went.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(self, went);

    // The app closes and starts again.
    history->sync();
    QCoreApplication::processEvents();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 2);
    const ToxFile& shown = chatHistory->at(ChatLogIdx(before)).getContentAsFile().file;
    QCOMPARE(shown.status, ToxFile::PAUSED);
    QCOMPARE(shown.direction, ToxFile::SENDING);
    QCOMPARE(shown.resumeFileId, tag);
    QCOMPARE(shown.fileName, QStringLiteral("circle_0a0b0c0d.mp4"));
    QVERIFY(Air::VideoMessage::kindOf(shown.fileName,
                                      static_cast<qint64>(shown.progress.getFileSize()),
                                      shown.resumeFileId)
                .isCircle());
    QCOMPARE(chatHistory->at(ChatLogIdx(before + 1)).getContentAsFile().file.status,
             ToxFile::FINISHED);
    const QVector<History::SentFile> waiting = history->waitingSentFiles(chatId);
    QCOMPARE(waiting.size(), 1);
    QCOMPARE(waiting.at(0).fileId, tag);
    QCOMPARE(waiting.at(0).fileName, QStringLiteral("circle_0a0b0c0d.mp4"));
    QCOMPARE(waiting.at(0).filePath, QStringLiteral("/files/circle_0a0b0c0d.mp4"));
    QCOMPARE(waiting.at(0).size, qint64{1234});
}

/**
 * KHANDAQ (MED-19, 14.12.2026): a voice note of ours into a group where nobody would get it yet
 * goes into the group's queue too (GroupChatForm::canSendRecordingNow) and still waits after a
 * start, under its id, a voice note by its name, as the one the history lists to go again
 * (Widget::resumeWaitingGroupFiles).
 */
void TestChatHistory::ourVoiceNoteQueuedForAGroupStillWaitsAfterARestart()
{
    const ChatId& chatId = group->getPersistentId();
    const ToxPk self = idHandler.getSelfPublicKey();
    const size_t before = chatHistory->getNextIdx().get();
    const QByteArray id(32, '\x6a');
    const QString name = QStringLiteral("voice_0A0B0C0D.file.m4a");
    QVERIFY(Air::isVoiceNote(name));
    ToxFile note = offeredFile(3, id, name, ToxFile::SENDING);
    chatHistory->onFileUpdated(self, note);
    note.status = ToxFile::PAUSED;
    chatHistory->onFileUpdated(self, note);

    history->sync();
    QCoreApplication::processEvents();
    open();
    QCOMPARE(chatHistory->getNextIdx().get(), before + 1);
    const ToxFile& shown = chatHistory->at(ChatLogIdx(before)).getContentAsFile().file;
    QCOMPARE(shown.status, ToxFile::PAUSED);
    QCOMPARE(shown.direction, ToxFile::SENDING);
    QCOMPARE(shown.resumeFileId, id);
    QCOMPARE(shown.fileName, name);
    QVERIFY(Air::isVoiceNote(shown.fileName));
    const QVector<History::SentFile> waiting = history->waitingSentFiles(chatId);
    QCOMPARE(waiting.size(), 1);
    QCOMPARE(waiting.at(0).fileId, id);
    QCOMPARE(waiting.at(0).fileName, name);
    QCOMPARE(waiting.at(0).filePath, QStringLiteral("/files/") + name);
}

/** KHANDAQ (parity GRP-06): also those the conversation has not loaded. */
void TestChatHistory::theSystemMessagesGoAndTheLaterOnesStay()
{
    SystemMessage joined;
    joined.messageType = SystemMessageType::userJoinedGroup;
    joined.timestamp = QDateTime::currentDateTime().addDays(-1);
    joined.args = {{QStringLiteral("Maryam"), QString(), QString(), QString()}};
    history->addNewSystemMessage(family, joined);
    for (int i = 0; i < 120; ++i) {
        history->addNewMessage(family, QStringLiteral("Text %1").arg(i), maryam,
                               joined.timestamp.addSecs(i), true, ExtensionSet(),
                               QStringLiteral("Maryam"));
    }
    open();
    chatHistory->addSystemMessage(joined);
    const ChatLogIdx shown{chatHistory->getNextIdx().get() - 1};
    QCOMPARE(chatHistory->systemMessageCount(), 2);
    QSignalSpy updates(chatHistory.get(), &IChatLog::itemUpdated);
    chatHistory->removeSystemMessages();
    QCOMPARE(chatHistory->systemMessageCount(), 0);
    QCOMPARE(updates.count(), 1);
    QVERIFY(!chatHistory->isShown(shown));
    QVERIFY(chatHistory->isShown(shown - 1));
    // Loaded now, the first one is not shown either, and the indexes are as they were.
    std::ignore = chatHistory->at(ChatLogIdx(0));
    QVERIFY(!chatHistory->isShown(ChatLogIdx(0)));
    QCOMPARE(chatHistory->at(ChatLogIdx(1)).getContentAsMessage().message.content,
             QStringLiteral("Text 0"));
    chatHistory->addSystemMessage(joined);
    QCOMPARE(chatHistory->systemMessageCount(), 1);

    history->sync();
    chatHistory.reset();
    history.reset();
    history = std::make_shared<History>(database, *settings, messageBoxes);
    open();
    QCOMPARE(chatHistory->getNextIdx(), ChatLogIdx(121));
    QCOMPARE(chatHistory->systemMessageCount(), 1);
    QVERIFY(chatHistory->at(ChatLogIdx(120)).getContentType()
            == ChatLogItem::ContentType::systemMessage);
    QVERIFY(chatHistory->isShown(ChatLogIdx(120)));
}

/** KHANDAQ (parity MSG-14): the files of a conversation are those of its history, loaded or not. */
void TestChatHistory::itsFilesAreThoseOfItsHistoryLoadedOrNot()
{
    ToxFile photo(1, 0, QStringLiteral("photo.jpg"), QStringLiteral("/files/photo.jpg"), 1234,
                  ToxFile::RECEIVING);
    photo.resumeFileId = fileId;
    photo.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(maryam, photo);
    photo.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, photo);
    for (uint32_t id = 100; id < 220; ++id) {
        dispatcher->onMessageReceived(yusuf, false, QStringLiteral("Later %1").arg(id), id);
    }
    history->sync();
    QCoreApplication::processEvents();

    // A start of the app loads the latest texts alone; the photo before them comes all the same.
    open();
    const QVector<Air::Attachment> files =
        chatHistory->attachments(Air::AttachmentPlace(), 10, true);
    QCOMPARE(files.size(), 1);
    QCOMPARE(files.first().name, QStringLiteral("photo.jpg"));
    QCOMPARE(files.first().path, QStringLiteral("/files/photo.jpg"));
}

namespace {
/** KHANDAQ (inbox #137, 04.12.2026): the words or the file name of each row, in order. */
QStringList firstHandContents(const QVector<History::FirstHandRow>& rows)
{
    QStringList out;
    for (const History::FirstHandRow& row : rows) {
        out << (row.file ? row.fileName : row.text);
    }
    return out;
}
} // namespace

/**
 * KHANDAQ (15.12.2026): a file of the group that came whole, and ours that went whole, keep what
 * they were then (History::FirstHandRow::fileStamp), which a serve of the history checks before it
 * gives a new member the file.
 */
void TestChatHistory::aFileOfTheGroupKeepsWhatItWasWhenItEnded()
{
    groupSender.selfKeyInGroup = groupSelf;
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QDateTime now = QDateTime::currentDateTime();
    const qint64 from = now.addSecs(-3600).toMSecsSinceEpoch();
    const qint64 until = now.addSecs(3600).toMSecsSinceEpoch();
    const QString theirsPath = dir.filePath(QStringLiteral("photo.jpg"));
    const QString oursPath = dir.filePath(QStringLiteral("plan.pdf"));
    for (const QString& path : {theirsPath, oursPath}) {
        QFile out(path);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QCOMPARE(out.write(QByteArray(1234, 'k')), qint64{1234});
    }
    ToxFile theirs = offeredFile(1, QByteArray(32, 'p'), QStringLiteral("photo.jpg"),
                                 ToxFile::RECEIVING);
    theirs.setFilePath(theirsPath);
    chatHistory->onFileUpdated(maryam, theirs);
    theirs.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, theirs);
    ToxFile ours = offeredFile(2, QByteArray(32, 'u'), QStringLiteral("plan.pdf"),
                               ToxFile::SENDING);
    ours.setFilePath(oursPath);
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), ours);
    ours.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), ours);
    history->sync();
    QCoreApplication::processEvents();

    QTRY_COMPARE_WITH_TIMEOUT(history->firstHandRows(family, from, until, 0).size(), 2, 5000);
    int stamped = 0;
    for (const History::FirstHandRow& row : history->firstHandRows(family, from, until, 0)) {
        const QString path = row.messageId == QByteArray(32, 'p') ? theirsPath : oursPath;
        QCOMPARE(row.filePath, path);
        QVERIFY(row.fileStamp == Air::fileStampAt(path));
        QCOMPARE(row.fileStamp.bytes, qint64{1234});
        QVERIFY(row.fileStamp.modifiedMs >= 0);
        ++stamped;
    }
    QCOMPARE(stamped, 2);
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): what the history keeps first-hand for a serve of the group
 * (docs/DESIGN-history-new-members.md rule 37): a text that came live, under its author and the id
 * the group gave it; ours that toxcore took at once, and a caption that waited for its file once
 * it went, under the key the group knows us by; a file that came whole live, and ours that went
 * whole. Not a text a member relayed, nor its author's relayed copy, a file relayed or one that
 * stopped, a private message, nor anything of a chat with a person. After a restart the same.
 */
void TestChatHistory::whatCameLiveAndOursAreFirstHandWhatWasRelayedIsNot()
{
    groupSender.selfKeyInGroup = groupSelf;
    const QDateTime now = QDateTime::currentDateTime();
    const qint64 from = now.addSecs(-3600).toMSecsSinceEpoch();
    const qint64 until = now.addSecs(3600).toMSecsSinceEpoch();

    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Live words"), 0x01020304);
    dispatcher->onSyncedMessageReceived(yusuf, QStringLiteral("Relayed"), 0x01020305,
                                        now.addSecs(-60));
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Her relayed copy"), 0x01020306,
                                        now.addSecs(-50), true);
    Air::PrivateEntry received;
    received.peerKey = maryam.toString();
    received.peerName = QStringLiteral("Maryam");
    chatHistory->addPrivateEntry(maryam, QStringLiteral("Only for you"), now.addSecs(-40),
                                 received);
    dispatcher->sendMessage(false, QStringLiteral("Ours at once"));
    const ChatLogIdx oursAtOnce{chatHistory->getNextIdx().get() - 1};
    const QByteArray captionFileId(32, 'c');
    dispatcher->sendCaption(false, QStringLiteral("Caption"), captionFileId);
    const ChatLogIdx caption{chatHistory->getNextIdx().get() - 1};
    history->sync();
    // The caption waits for the offer of its file: it is not ours first-hand yet.
    QCOMPARE(firstHandContents(history->firstHandRows(family, from, until, 0)),
             (QStringList{QStringLiteral("Live words"), QStringLiteral("Ours at once")}));
    dispatcher->fileOffered(captionFileId);

    ToxFile photo = offeredFile(1, QByteArray(32, 'p'), QStringLiteral("photo.jpg"),
                                ToxFile::RECEIVING);
    ToxFile relayed = offeredFile(2, QByteArray(32, 'r'), QStringLiteral("relayed.jpg"),
                                  ToxFile::RECEIVING);
    relayed.relayed = true;
    ToxFile stopped = offeredFile(3, QByteArray(32, 'x'), QStringLiteral("stopped.pdf"),
                                  ToxFile::RECEIVING);
    for (ToxFile* const theirs : {&photo, &relayed, &stopped}) {
        const ToxPk& sender = theirs == &relayed ? yusuf : maryam;
        chatHistory->onFileUpdated(sender, *theirs);
        theirs->status = theirs == &stopped ? ToxFile::CANCELED : ToxFile::FINISHED;
        chatHistory->onFileUpdated(sender, *theirs);
    }
    ToxFile ours = offeredFile(4, QByteArray(32, 'u'), QStringLiteral("ours.pdf"),
                               ToxFile::SENDING);
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), ours);
    ours.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), ours);
    history->sync();
    QCoreApplication::processEvents();

    const QStringList expected{QStringLiteral("Live words"), QStringLiteral("Ours at once"),
                               QStringLiteral("Caption"), QStringLiteral("photo.jpg"),
                               QStringLiteral("ours.pdf")};
    QTRY_COMPARE_WITH_TIMEOUT(firstHandContents(history->firstHandRows(family, from, until, 0)),
                              expected, 5000);
    const QVector<History::FirstHandRow> rows = history->firstHandRows(family, from, until, 0);
    QVERIFY(!rows[0].own);
    QCOMPARE(rows[0].author, maryam);
    QCOMPARE(rows[0].messageId, Air::groupWireId(0x01020304));
    QVERIFY(rows[1].own);
    QCOMPARE(rows[1].author, groupSelf);
    QCOMPARE(rows[1].messageId, chatHistory->at(oursAtOnce).getContentAsMessage().message.wireId);
    QCOMPARE(rows[1].messageId.size(), 4);
    QVERIFY(rows[2].own);
    QCOMPARE(rows[2].author, groupSelf);
    QCOMPARE(rows[2].messageId, chatHistory->at(caption).getContentAsMessage().message.wireId);
    QCOMPARE(rows[2].messageId.size(), 4);
    QVERIFY(!rows[3].own);
    QCOMPARE(rows[3].author, maryam);
    QCOMPARE(rows[3].messageId, QByteArray(32, 'p'));
    QVERIFY(rows[4].own);
    QCOMPARE(rows[4].author, groupSelf);
    QCOMPARE(rows[4].messageId, QByteArray(32, 'u'));

    // Between two people nothing is kept first-hand, theirs or ours.
    Friend person(0, maryam);
    WaitingDispatcher waiting;
    ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting, friendList,
                              groupList, &entryStore);
    Message theirs;
    theirs.content = QStringLiteral("Between two people");
    theirs.timestamp = now;
    theirs.wireId = QByteArray(32, '\x07');
    emit waiting.messageReceived(maryam, theirs);
    std::ignore = waiting.sendMessage(false, QStringLiteral("Ours to her"));
    history->sync();
    QVERIFY(history->firstHandRows(maryam, from, until, 0).isEmpty());

    open();
    QCOMPARE(firstHandContents(history->firstHandRows(family, from, until, 0)), expected);
}

/**
 * KHANDAQ (27.12.2026): a file of a member stands after the texts that came before it, in the
 * transcript of the group, which goes by time (DisplayOrder), in what the history serves
 * first-hand and after a restart: it is dated as the texts are, by the next stamp of the chat,
 * not by the clock the stamps run ahead of. A file of ours keeps the time its packets say (GRP-24).
 */
void TestChatHistory::aFileThatCameStandsAfterTheTextsBeforeIt()
{
    groupSender.selfKeyInGroup = groupSelf;
    const ToxPk member{QByteArray(ToxPk::size, 'w')};
    // Stamps run ahead of the clock after entries made within one millisecond; ten minutes ahead
    // here, so that no pause of the computer brings the clock past them.
    history->sync();
    chatHistory.reset();
    MessageProcessor processor(*processorParams);
    processor.setClock([] { return QDateTime::currentMSecsSinceEpoch() + 10 * 60 * 1000; });
    dispatcher.reset(new GroupMessageDispatcher(*group, std::move(processor), idHandler,
                                                groupSender));
    chatHistory.reset(new ChatHistory(*group, history.get(), idHandler, *settings, *dispatcher,
                                      friendList, groupList, &entryStore));
    const QDateTime now = QDateTime::currentDateTime();
    const qint64 from = now.addSecs(-3600).toMSecsSinceEpoch();
    const qint64 until = now.addSecs(3600).toMSecsSinceEpoch();

    const ChatLogIdx theirText = chatHistory->getNextIdx();
    dispatcher->onMessageReceived(member, false, QStringLiteral("Live words"), 0x01020304);
    const ChatLogIdx ourText = chatHistory->getNextIdx();
    dispatcher->sendMessage(false, QStringLiteral("Ours at once"));
    const ChatLogIdx theirFile = chatHistory->getNextIdx();
    ToxFile photo = offeredFile(1, QByteArray(32, 'p'), QStringLiteral("photo.jpg"),
                                ToxFile::RECEIVING);
    chatHistory->onFileUpdated(member, photo);
    photo.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(member, photo);
    // Ours, whose packets say a time a few seconds after the file before it.
    const ChatLogIdx ourFile = chatHistory->getNextIdx();
    ToxFile ours = offeredFile(2, QByteArray(32, 'u'), QStringLiteral("ours.pdf"),
                               ToxFile::SENDING);
    ours.sentTime = chatHistory->at(theirFile).getTimestamp().addSecs(5);
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), ours);
    ours.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(idHandler.getSelfPublicKey(), ours);
    history->sync();
    QCoreApplication::processEvents();

    const QStringList asTheyCame{QStringLiteral("Live words"), QStringLiteral("Ours at once"),
                                 QStringLiteral("photo.jpg"), QStringLiteral("ours.pdf")};
    for (const bool restarted : {false, true}) {
        if (restarted) {
            QTRY_COMPARE_WITH_TIMEOUT(
                firstHandContents(history->firstHandRows(family, from, until, 0)), asTheyCame,
                5000);
            open();
        }
        const char* const when = restarted ? "after a restart" : "in this run";
        DisplayOrder order(*chatHistory, true);
        QVERIFY2(order.standsBefore(theirText, theirFile), when);
        QVERIFY2(order.standsBefore(ourText, theirFile), when);
        QVERIFY2(order.standsBefore(theirFile, ourFile), when);
        QCOMPARE(chatHistory->at(ourFile).getTimestamp(), ours.sentTime);
    }
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): a text of ours that waited when the app quit is sent again at
 * the next start (ChatHistory::dispatchUnsentMessages); once the group takes it, its row is ours
 * first-hand under the id the group gave it, and not before.
 */
void TestChatHistory::ourTextAStartSendsAgainIsFirstHandOnceItGoes()
{
    groupSender.selfKeyInGroup = groupSelf;
    const QDateTime now = QDateTime::currentDateTime();
    const qint64 from = now.addSecs(-3600).toMSecsSinceEpoch();
    const qint64 until = now.addSecs(3600).toMSecsSinceEpoch();
    groupSender.takes = false;
    dispatcher->sendMessage(false, QStringLiteral("Written offline"));
    history->sync();
    open();
    history->sync();
    QVERIFY(history->firstHandRows(family, from, until, 0).isEmpty());

    groupSender.takes = true;
    // The next text sends the one that waits first.
    dispatcher->sendMessage(false, QStringLiteral("Next"));
    history->sync();
    const QVector<History::FirstHandRow> rows = history->firstHandRows(family, from, until, 0);
    QCOMPARE(firstHandContents(rows),
             (QStringList{QStringLiteral("Written offline"), QStringLiteral("Next")}));
    for (const History::FirstHandRow& row : rows) {
        QVERIFY(row.own);
        QCOMPARE(row.author, groupSelf);
        QCOMPARE(row.messageId.size(), 4);
    }
    QVERIFY(rows[0].messageId != rows[1].messageId);
    QCOMPARE(QStringList(groupSender.sent.mid(groupSender.sent.size() - 2)),
             (QStringList{QStringLiteral("Written offline"), QStringLiteral("Next")}));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): a new member gets up to 7 days, texts and files oldest first,
 * after the live texts that came since they joined. A file of the history (01 03, a preview, a
 * voice note) stands at the time on its row, as Widget gives it (ToxFile::relayedTime): its entry
 * and its row in the history stand between the texts of before and after it, in this run and
 * after a restart, as on Android and iOS. Before, it took the time it came, and stood after the
 * texts of the 7 days, among the live ones. A file that came live takes the time it came.
 */
void TestChatHistory::aFileOfTheHistoryStandsAtItsOwnTime()
{
    const qint64 nowSecs = QDateTime::currentSecsSinceEpoch();
    const qint64 day = 24 * 60 * 60;
    const QDateTime fourDays = QDateTime::fromSecsSinceEpoch(nowSecs - 4 * day);
    const QDateTime threeDays = QDateTime::fromSecsSinceEpoch(nowSecs - 3 * day);
    const QDateTime twoDays = QDateTime::fromSecsSinceEpoch(nowSecs - 2 * day);
    const size_t before = chatHistory->getNextIdx().get();

    dispatcher->onMessageReceived(maryam, false, QStringLiteral("Welcome"), 0x0301);
    const ChatLogIdx live{before};
    dispatcher->onSyncedMessageReceived(yusuf, QStringLiteral("Four days ago"), 0x0302, fourDays);
    const ChatLogIdx older{before + 1};
    // As Widget makes the entry of a relayed file whole (startGroupFileEntry), then ends it once
    // it is written (dispatchGroupFileToChatLog).
    ToxFile relayed(9, 0, QStringLiteral("notes.pdf"), QString(), 2048, ToxFile::RECEIVING);
    relayed.resumeFileId = QByteArray(32, 'h');
    relayed.relayed = true;
    relayed.relayedTime = threeDays;
    relayed.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(yusuf, relayed);
    relayed.status = ToxFile::TRANSMITTING;
    relayed.progress.addSample(relayed.progress.getFileSize(), QTime::currentTime());
    chatHistory->onFileUpdated(yusuf, relayed);
    const ChatLogIdx fileEntry{before + 2};
    dispatcher->onSyncedMessageReceived(maryam, QStringLiteral("Two days ago"), 0x0303, twoDays);
    const ChatLogIdx newer{before + 3};
    relayed.setFilePath(QStringLiteral("/files/notes.pdf"));
    relayed.status = ToxFile::INITIALIZING;
    chatHistory->onFileUpdated(yusuf, relayed);
    relayed.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(yusuf, relayed);
    // And a file that came live after them, at the time it came.
    ToxFile theirs = offeredFile(10, QByteArray(32, 'l'), QStringLiteral("live.pdf"),
                                 ToxFile::RECEIVING);
    chatHistory->onFileUpdated(maryam, theirs);
    theirs.status = ToxFile::FINISHED;
    chatHistory->onFileUpdated(maryam, theirs);
    const ChatLogIdx liveFile{before + 4};

    for (const bool restarted : {false, true}) {
        if (restarted) {
            history->sync();
            QCoreApplication::processEvents();
            open();
            const QList<History::HistMessage> rows =
                history->getMessagesForChat(family, fileEntry.get(), fileEntry.get() + 1);
            QCOMPARE(rows.size(), 1);
            QCOMPARE(rows.first().timestamp, threeDays);
        }
        QCOMPARE(chatHistory->getNextIdx().get(), before + 5);
        const ChatLogItem& shown = chatHistory->at(fileEntry);
        QVERIFY(shown.getContentType() == ChatLogItem::ContentType::fileTransfer);
        QCOMPARE(shown.getContentAsFile().file.fileName, QStringLiteral("notes.pdf"));
        QCOMPARE(shown.getTimestamp(), threeDays);
        QVERIFY(chatHistory->at(liveFile).getTimestamp().secsTo(QDateTime::currentDateTime())
                < 60);

        DisplayOrder order(*chatHistory, true);
        QCOMPARE(order.idxAt(order.end() - 1), liveFile);
        QCOMPARE(order.idxAt(order.end() - 2), live);
        QCOMPARE(order.idxAt(order.end() - 3), newer);
        QCOMPARE(order.idxAt(order.end() - 4), fileEntry);
        QCOMPARE(order.idxAt(order.end() - 5), older);
        QVERIFY(order.standsBefore(older, fileEntry));
        QVERIFY(order.standsBefore(fileEntry, newer));
    }
}

/**
 * KHANDAQ (inbox #106, task 14): our file a person asks for again goes under its id into the entry
 * of it (ChatHistory::holdsSentFileEntry), also one older than the hundred entries a start loads:
 * no entry is added, and the history keeps one row of it.
 */
void TestChatHistory::ourOldFileOfferedAgainMovesItsEntry()
{
    const ChatId& chatId = group->getPersistentId();
    const QByteArray videoId(32, '\x5a');
    const ToxPk self = idHandler.getSelfPublicKey();
    ToxFile video = offeredFile(1, videoId, QStringLiteral("video.mp4"), ToxFile::SENDING);
    chatHistory->onFileUpdated(self, video);
    video.status = ToxFile::CANCELED;
    chatHistory->onFileUpdated(self, video);
    history->sync();
    QCoreApplication::processEvents();
    const History::SentFile sent = history->sentFile(chatId, videoId);
    QVERIFY(sent.sentMs >= 0);
    for (int i = 0; i < 150; ++i) {
        history->addNewMessage(chatId, QStringLiteral("Later %1").arg(i), maryam,
                               QDateTime::fromMSecsSinceEpoch(sent.sentMs + 1000 + i), true,
                               ExtensionSet(), QStringLiteral("Maryam"));
    }
    open();
    const ChatLogIdx next = chatHistory->getNextIdx();
    QVERIFY(!chatHistory->findFileEntry(videoId, ToxFile::SENDING, nullptr));
    // A file the history has no entry of is not there to move.
    QVERIFY(!chatHistory->holdsSentFileEntry(QByteArray(32, '\x5b'), sent.sentMs));
    QVERIFY(chatHistory->holdsSentFileEntry(videoId, sent.sentMs));
    ToxFile shown;
    QVERIFY(chatHistory->findFileEntry(videoId, ToxFile::SENDING, &shown));
    QCOMPARE(shown.fileName, QStringLiteral("video.mp4"));
    QCOMPARE(chatHistory->getNextIdx(), next);

    // Offered again as CoreFile::sendFile does under its id: its entry moves, none is added.
    ToxFile again = offeredFile(3, videoId, QStringLiteral("video.mp4"), ToxFile::SENDING);
    again.continued = true;
    chatHistory->onFileUpdated(self, again);
    QCOMPARE(chatHistory->getNextIdx(), next);
    history->sync();
    QCOMPARE(history->getNumMessagesForChat(chatId), next.get());
}

/**
 * KHANDAQ (05.12.2026, K-01): a file of the history that another member than its author relayed
 * (ToxFile::authorUnconfirmed, which Widget sets from Core's authorProved) shows under "Author not
 * confirmed", as a relayed text does and as on iOS: the record of a file carries no signature, and
 * the member who relays it puts any key on it. Its row keeps that through its end and a restart. A
 * file its author relayed, and one that came live, name the author. Before, every relayed file
 * showed under the name of the key it carried.
 */
void TestChatHistory::aFileAnotherMemberRelayedNamesNobodyAfterARestartToo()
{
    const size_t before = chatHistory->getNextIdx().get();
    const QDateTime past = QDateTime::fromSecsSinceEpoch(QDateTime::currentSecsSinceEpoch() - 600);
    // As Widget makes the entry of a file that came whole (startGroupFileEntry), then ends it once
    // written (dispatchGroupFileToChatLog).
    const auto comeWhole = [this](ToxFile came, const ToxPk& sender) {
        chatHistory->onFileUpdated(sender, came);
        came.status = ToxFile::TRANSMITTING;
        came.progress.addSample(came.progress.getFileSize(), QTime::currentTime());
        chatHistory->onFileUpdated(sender, came);
        came.setFilePath(QStringLiteral("/files/") + came.fileName);
        came.status = ToxFile::INITIALIZING;
        chatHistory->onFileUpdated(sender, came);
        came.status = ToxFile::FINISHED;
        chatHistory->onFileUpdated(sender, came);
    };
    ToxFile byAnother = offeredFile(21, QByteArray(32, 'a'), QStringLiteral("claimed.jpg"),
                                    ToxFile::RECEIVING);
    byAnother.relayed = true;
    byAnother.relayedTime = past;
    byAnother.authorUnconfirmed = true;
    comeWhole(byAnother, maryam);
    ToxFile byItsAuthor = offeredFile(22, QByteArray(32, 'b'), QStringLiteral("hers.jpg"),
                                      ToxFile::RECEIVING);
    byItsAuthor.relayed = true;
    byItsAuthor.relayedTime = past.addSecs(1);
    comeWhole(byItsAuthor, maryam);
    comeWhole(offeredFile(23, QByteArray(32, 'c'), QStringLiteral("live.jpg"), ToxFile::RECEIVING),
              maryam);
    // One that broke on its way names nobody either, as it stopped.
    ToxFile stopped = offeredFile(24, QByteArray(32, 'd'), QStringLiteral("stopped.jpg"),
                                  ToxFile::RECEIVING);
    stopped.relayed = true;
    stopped.relayedTime = past.addSecs(2);
    stopped.authorUnconfirmed = true;
    chatHistory->onFileUpdated(yusuf, stopped);
    stopped.status = ToxFile::BROKEN;
    chatHistory->onFileUpdated(yusuf, stopped);

    const auto named = [this](size_t idx) {
        const ChatLogItem& item = chatHistory->at(ChatLogIdx(idx));
        return item.getContentType() == ChatLogItem::ContentType::fileTransfer
               && !item.isAuthorUnconfirmed();
    };
    for (const bool restarted : {false, true}) {
        if (restarted) {
            history->sync();
            QCoreApplication::processEvents();
            open();
        }
        QCOMPARE(chatHistory->getNextIdx().get(), before + 4);
        QCOMPARE(chatHistory->at(ChatLogIdx(before)).getContentAsFile().file.fileName,
                 QStringLiteral("claimed.jpg"));
        QVERIFY(chatHistory->at(ChatLogIdx(before)).isAuthorUnconfirmed());
        QVERIFY(named(before + 1));
        QVERIFY(named(before + 2));
        QVERIFY(chatHistory->at(ChatLogIdx(before + 3)).isAuthorUnconfirmed());
        // The transcript read by time sees the same (IChatLog::entriesDated).
        QStringList unconfirmed;
        chatHistory->entriesDated(
            past.addSecs(-60).toMSecsSinceEpoch(), QDateTime::currentMSecsSinceEpoch() + 60000,
            [](const ChatLogItem& item) {
                return item.getContentType() == ChatLogItem::ContentType::fileTransfer;
            },
            [&unconfirmed](const IChatLog::DatedPlace&, const ChatLogItem& item) {
                if (item.isAuthorUnconfirmed()) {
                    unconfirmed << item.getContentAsFile().file.fileName;
                }
            });
        QCOMPARE(unconfirmed, (QStringList{QStringLiteral("claimed.jpg"),
                                           QStringLiteral("stopped.jpg")}));
    }
}

/**
 * KHANDAQ (15.12.2026): a file of a person put where the person chose (Save as) keeps that in its
 * row while it is interrupted: the conversation opened at the next start finds its entry so, which
 * an offer of it again goes on with (Air::OfferFacts::placeChosen). One the app placed does not.
 */
void TestChatHistory::aPlaceThePersonChoseStaysWithAnInterruptedFileAfterARestart()
{
    Friend person(0, maryam);
    WaitingDispatcher waiting;
    const QByteArray chosenId(32, 'c');
    const QByteArray placedId(32, 'a');
    {
        ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting, friendList,
                                  groupList, &entryStore);
        for (const QByteArray& id : {chosenId, placedId}) {
            const bool chosen = id == chosenId;
            const QString name = chosen ? QStringLiteral("film.mkv") : QStringLiteral("song.mp3");
            ToxFile offer = offeredFile(chosen ? 1 : 2, id, name, ToxFile::RECEIVING);
            personHistory.onFileUpdated(maryam, offer);
            offer.placeChosen = chosen;
            offer.status = ToxFile::TRANSMITTING;
            personHistory.onFileUpdated(maryam, offer);
            offer.status = ToxFile::BROKEN;
            personHistory.onFileUpdated(maryam, offer);
        }
        history->sync();
        QCoreApplication::processEvents();
    }
    ChatHistory reopened(person, history.get(), idHandler, *settings, waiting, friendList,
                         groupList, &entryStore);
    ToxFile shown;
    QVERIFY(reopened.findFileEntry(chosenId, ToxFile::RECEIVING, &shown));
    QCOMPARE(shown.status, ToxFile::BROKEN);
    QVERIFY(shown.placeChosen);
    QVERIFY(reopened.findFileEntry(placedId, ToxFile::RECEIVING, &shown));
    QCOMPARE(shown.status, ToxFile::BROKEN);
    QVERIFY(!shown.placeChosen);
}

/**
 * KHANDAQ (16.12.2026): a file of a person that came whole keeps what it was then, with whether
 * they chose its place, which Remove of the contact with its history goes by
 * (Air::ChatFiles::goesWithChat).
 */
void TestChatHistory::aFileOfAPersonKeepsWhatItWasWhenItCameWhole()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    Friend person(0, maryam);
    WaitingDispatcher waiting;
    ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting, friendList,
                              groupList, &entryStore);
    const QByteArray chosenId(32, 'c');
    const QByteArray placedId(32, 'a');
    for (const QByteArray& id : {chosenId, placedId}) {
        const bool chosen = id == chosenId;
        const QString name = chosen ? QStringLiteral("film.mkv") : QStringLiteral("song.mp3");
        {
            QFile out(dir.filePath(name));
            QVERIFY(out.open(QIODevice::WriteOnly));
            QCOMPARE(out.write(QByteArray(1234, 'k')), qint64{1234});
        }
        ToxFile offer = offeredFile(chosen ? 1 : 2, id, name, ToxFile::RECEIVING);
        offer.setFilePath(dir.filePath(name));
        personHistory.onFileUpdated(maryam, offer);
        offer.placeChosen = chosen;
        offer.status = ToxFile::TRANSMITTING;
        personHistory.onFileUpdated(maryam, offer);
        offer.status = ToxFile::FINISHED;
        personHistory.onFileUpdated(maryam, offer);
    }
    history->sync();
    QCoreApplication::processEvents();

    const QVector<History::ChatFile> files = history->chatFiles(maryam);
    QCOMPARE(files.size(), 2);
    for (const History::ChatFile& kept : files) {
        const bool chosen = kept.fileId == chosenId;
        QCOMPARE(kept.filePath,
                 dir.filePath(chosen ? QStringLiteral("film.mkv") : QStringLiteral("song.mp3")));
        QVERIFY(kept.stamp == Air::fileStampAt(kept.filePath));
        QCOMPARE(kept.stamp.bytes, qint64{1234});
        QCOMPARE(kept.placeChosen, chosen);
    }
}

/**
 * KHANDAQ (17.12.2026, CNT-12, GRP-06): Clear history takes from the disk the files of the
 * conversation that go with it (Air::ChatFiles::goesWithChat), of a person and of a group, each
 * right after what shows or plays it let go of it. A file still coming stays with its transfer,
 * and so does our own original.
 */
void TestChatHistory::clearHistoryTakesTheFilesThatGoWithIt()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString mediaRoot = dir.path() + QStringLiteral("/media/");
    const QString sent = Air::MediaClean::sentFolder(mediaRoot) + QStringLiteral("/");
    QVERIFY(QDir().mkpath(sent));
    const QString came = dir.filePath(QStringLiteral("came.jpg"));
    const QString coming = Air::partFilePath(dir.filePath(QStringLiteral("coming.mkv")));
    const QString copy = sent + QStringLiteral("photo_1.jpg");
    const QString original = dir.filePath(QStringLiteral("notes.pdf"));
    const QString theirs = dir.filePath(QStringLiteral("group.jpg"));
    const QStringList all{came, coming, copy, original, theirs};
    for (const QString& path : all) {
        QFile out(path);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QCOMPARE(out.write(QByteArray(1234, 'k')), qint64{1234});
    }
    QStringList letGo;
    const auto recordLetGo = [&letGo](const QString& path) {
        if (QFile::exists(path)) {
            letGo.append(path);
        }
    };
    const auto pass = [](ChatHistory& log, const ToxPk& sender, ToxFile offer, const QString& path,
                         ToxFile::FileStatus last) {
        offer.setFilePath(path);
        log.onFileUpdated(sender, offer);
        offer.stamp = Air::fileStampAt(path);
        offer.status = ToxFile::TRANSMITTING;
        log.onFileUpdated(sender, offer);
        if (last != ToxFile::TRANSMITTING) {
            offer.status = last;
            log.onFileUpdated(sender, offer);
        }
    };
    const ToxPk self = idHandler.getSelfPublicKey();
    Friend person(0, maryam);
    WaitingDispatcher waiting;
    ChatHistory personHistory(person, history.get(), idHandler, *settings, waiting, friendList,
                              groupList, &entryStore);
    personHistory.setFilesGo(mediaRoot, recordLetGo);
    pass(personHistory, maryam, offeredFile(1, QByteArray(32, 'c'), QStringLiteral("came.jpg"),
                                            ToxFile::RECEIVING),
         came, ToxFile::FINISHED);
    pass(personHistory, maryam, offeredFile(2, QByteArray(32, 'g'), QStringLiteral("coming.mkv"),
                                            ToxFile::RECEIVING),
         coming, ToxFile::TRANSMITTING);
    pass(personHistory, self, offeredFile(3, QByteArray(32, 'o'), QStringLiteral("photo_1.jpg"),
                                          ToxFile::SENDING),
         copy, ToxFile::FINISHED);
    pass(personHistory, self, offeredFile(4, QByteArray(32, 'n'), QStringLiteral("notes.pdf"),
                                          ToxFile::SENDING),
         original, ToxFile::FINISHED);
    chatHistory->setFilesGo(mediaRoot, recordLetGo);
    pass(*chatHistory, maryam, offeredFile(5, QByteArray(32, 't'), QStringLiteral("group.jpg"),
                                           ToxFile::RECEIVING),
         theirs, ToxFile::FINISHED);
    history->sync();
    QCoreApplication::processEvents();
    QCOMPARE(history->chatFiles(maryam).size(), 4);
    QCOMPARE(history->chatFiles(family).size(), 1);

    QVERIFY(personHistory.clearHistory());
    QVERIFY(chatHistory->clearHistory());
    QStringList expected{came, copy, theirs};
    QCOMPARE(letGo, expected);
    for (const QString& path : all) {
        QCOMPARE(QFile::exists(path), !expected.contains(path));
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
    TestChatHistory test;
    return QTest::qExec(&test, argc, argv);
}

#include "chathistory_test.moc"
