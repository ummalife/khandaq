/*
    Copyright © 2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/core/core.h"
#include "src/core/icoregroupmessagesender.h"
#include "src/model/group.h"
#include "src/model/groupmessagedispatcher.h"
#include "src/model/message.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airownsent.h"
#include "src/model/air/airwrittentime.h"
#include "src/persistence/settings.h"
#include "src/friendlist.h"
#include "util/interface.h"

#include "mock/mockcoreidhandler.h"
#include "mock/mockgroupquery.h"

#include <QElapsedTimer>
#include <QObject>
#include <QtTest/QtTest>

#include <algorithm>
#include <set>
#include <deque>
#include <vector>


class MockGroupMessageSender : public ICoreGroupMessageSender
{
public:
    SendResult sendGroupAction(int groupId, const QString& action, uint32_t& wireId) override;

    SendResult sendGroupMessage(int groupId, const QString& message, uint32_t& wireId) override;

    void sendGroupDeliveryReceipt(int groupId, const ToxPk& author, uint32_t messageId) override;

    /** KHANDAQ (MSG-35): a packet to the group, kept with how many texts went before it. */
    bool sendGroupCustomPacket(int groupId, const QByteArray& packet) override
    {
        std::ignore = groupId;
        packets.emplace_back(sentTexts.size(), packet);
        return true;
    }

    ToxPk getGroupSelfPublicKey(int groupId) const override
    {
        std::ignore = groupId;
        return groupSelf;
    }

    struct Receipt
    {
        int groupId;
        ToxPk author;
        uint32_t messageId;
    };

    size_t numSentActions = 0;
    size_t numSentMessages = 0;
    /** The texts handed to toxcore, in the order they went. */
    std::vector<QString> sentTexts;
    std::vector<Receipt> receipts;
    /** KHANDAQ (MSG-35): the packets to the group, each with the count of texts that went before. */
    std::vector<std::pair<size_t, QByteArray>> packets;
    /** The id toxcore gives the next message, as tox_group_send_message hands it back. */
    uint32_t nextWireId = 0x0A0B0C0D;
    /** Whether the group takes a text now, as Core asks toxcore (Air::groupTakesText). */
    bool ready = true;
    /** Texts that cannot go as they are, as one too long: Core refuses them ready or not. */
    QStringList refused;
    /** KHANDAQ (30.11.2026): the key the group knows us by (Core::getGroupSelfPublicKey). */
    ToxPk groupSelf;

private:
    SendResult take(const QString& text, uint32_t& wireId);
};

ICoreGroupMessageSender::SendResult MockGroupMessageSender::take(const QString& text,
                                                                 uint32_t& wireId)
{
    wireId = 0;
    if (refused.contains(text)) {
        return SendResult::Failed;
    }
    if (!ready) {
        return SendResult::NotReady;
    }
    wireId = nextWireId++;
    return SendResult::Sent;
}

void MockGroupMessageSender::sendGroupDeliveryReceipt(int groupId, const ToxPk& author,
                                                      uint32_t messageId)
{
    receipts.push_back({groupId, author, messageId});
}

ICoreGroupMessageSender::SendResult
MockGroupMessageSender::sendGroupAction(int groupId, const QString& action, uint32_t& wireId)
{
    std::ignore = groupId;
    const SendResult result = take(action, wireId);
    if (result == SendResult::Sent) {
        numSentActions++;
    }
    return result;
}

ICoreGroupMessageSender::SendResult
MockGroupMessageSender::sendGroupMessage(int groupId, const QString& message, uint32_t& wireId)
{
    std::ignore = groupId;
    const SendResult result = take(message, wireId);
    if (result == SendResult::Sent) {
        numSentMessages++;
        sentTexts.push_back(message);
    }
    return result;
}

class TestGroupMessageDispatcher : public QObject
{
    Q_OBJECT

public:
    TestGroupMessageDispatcher();

private slots:
    void init();
    void testSignals();
    void testMessageSending();
    void aTextWaitsWhileNobodyElseIsInTheGroup();
    void aTextSaysWhenItGoesAtOnceOrBeginsToWait();
    void aMentionOfUsNeedsTheHandleOurNameGives();
    void testSelfReceive();
    void messagesCarryTheIdsToxcoreGaveThem();
    void aShownMessageIsConfirmedToItsAuthor();
    void aRelayedTextKeepsItsTimeAndAlertsNobody();
    void aRelayedTextIsConfirmedOnlyWhenItsAuthorRelayedIt();
    void aLiveCopyThatProvesARelayedTextIsConfirmedOnce();
    void aMemberConfirmsOurTextWhateverThisProfileHides();
    void aLongTextGoesInPartsWithinTheGroupLimit();
    void whatWaitedGoesInOrderAGraceAfterAMemberJoins();
    void whatWaitedGoesOnceTheGroupConnects();
    void aNewTextGoesBehindTheOnesThatWait();
    void aTextThatCannotGoDoesNotHoldTheOthers();
    void aTextTakenBackGoesNoMore();
    void aTextThatWaitsGoesWithTheWordsItWasChangedTo();
    void theWaitingPartsOfALongTextGoInOrder();
    void aTextRightAfterTheFirstMemberCameWaitsForTheGrace();
    void whatWaitsGoesNoMoreOnceTheGroupGoes();
    void whatWaitsFailsWhenTheGroupIsLeft();
    void aMemberWhoJoinsInTheGraceHasItInFull();
    void aStreamOfJoinsDoesNotHoldWhatWaitsForGood();
    void aTextWaitsWhileOurNodeIsNotOnline();
    void whatWaitedGoesOnceTheMembersStopComingBack();
    void aStreamOfMembersHoldsWhatWaitedNoLongerThanTheLongestTime();
    void aCaptionWaitsForTheOfferOfItsFile();
    void otherTextsDoNotWaitForACaption();
    void aCaptionGoesWhenItsFileEndsWithoutAnOffer();
    void aCaptionGoesAloneOnceNothingMoves();
    void aCaptionWaitsNoLongerThanTheLongestTime();
    void aCaptionTheGroupDoesNotTakeWaitsInTurn();
    void aHeldCaptionFailsWhenTheGroupIsLeft();
    void eachPartThatGoesIsKeptForTheLedgerAsItWent();
    void aTextThatWaitsIsKeptForTheLedgerOnceItGoes();
    void aTextRelayedUnderAKeyWeHadIsToldForTheLedgerToTell();
    void aTextThatWaitedMoreThanTenSecondsSaysWhenItWasWritten();
    void aTextThatWentWithinTenSecondsSaysNothingMore();
    void aTextKeptFromAnEarlierStartGoesWithTheTimeItWasWritten();
    void aCaptionThatWaitedForItsFileSaysWhenItWasWritten();

    void onMessageSent(DispatchedMessageId id, Message message)
    {
        auto it = outgoingMessages.find(id);
        QVERIFY(it == outgoingMessages.end());
        outgoingMessages.emplace(id);
        sentMessages.push_back(std::move(message));
    }

    void onMessageComplete(DispatchedMessageId id)
    {
        auto it = outgoingMessages.find(id);
        QVERIFY(it != outgoingMessages.end());
        outgoingMessages.erase(it);
    }

    void onMessageReceived(const ToxPk& sender, Message message)
    {
        std::ignore = sender;
        receivedMessages.push_back(std::move(message));
    }

private:
    // All unique_ptrs to make construction/init() easier to manage
    std::unique_ptr<MockGroupQuery> groupQuery;
    std::unique_ptr<MockCoreIdHandler> coreIdHandler;
    std::unique_ptr<Group> g;
    std::unique_ptr<MockGroupMessageSender> messageSender;
    std::unique_ptr<MessageProcessor::SharedParams> sharedProcessorParams;
    std::unique_ptr<MessageProcessor> messageProcessor;
    std::unique_ptr<GroupMessageDispatcher> groupMessageDispatcher;
    std::set<DispatchedMessageId> outgoingMessages;
    std::deque<Message> sentMessages;
    std::deque<Message> receivedMessages;
    std::unique_ptr<FriendList> friendList;
    /** The messages that failed, and the ids the ones that waited went with, as told. */
    std::vector<DispatchedMessageId> brokenMessages;
    std::vector<std::pair<DispatchedMessageId, QByteArray>> assignedWireIds;
};

namespace {
// The grace of the tests: short, so that they do not wait two seconds each.
constexpr int testGraceMs = 50;
constexpr int waitMs = 5000;

std::vector<QString> texts(std::initializer_list<const char*> list)
{
    std::vector<QString> result;
    for (const char* text : list) {
        result.push_back(QString::fromUtf8(text));
    }
    return result;
}

/** What the members did meanwhile: the peer list read again, with one other member in it. */
void memberJoins(MockGroupQuery& query, Group& group, MockGroupMessageSender& sender)
{
    sender.ready = true;
    query.setAsFunctionalGroup();
    group.regeneratePeerList();
}
} // namespace

TestGroupMessageDispatcher::TestGroupMessageDispatcher() {}

/**
 * @brief Test initialization. Resets all members to initial state
 */
void TestGroupMessageDispatcher::init()
{
    friendList = std::unique_ptr<FriendList>(new FriendList());
    groupQuery = std::unique_ptr<MockGroupQuery>(new MockGroupQuery());
    coreIdHandler = std::unique_ptr<MockCoreIdHandler>(new MockCoreIdHandler());
    g = std::unique_ptr<Group>(
        new Group(0, GroupId(), "TestGroup", false, "me", *groupQuery, *coreIdHandler,
            *friendList));
    messageSender = std::unique_ptr<MockGroupMessageSender>(new MockGroupMessageSender());
    sharedProcessorParams =
        std::unique_ptr<MessageProcessor::SharedParams>(new MessageProcessor::SharedParams(tox_max_message_length(), 10 * 1024 * 1024));
    messageProcessor = std::unique_ptr<MessageProcessor>(new MessageProcessor(*sharedProcessorParams));
    groupMessageDispatcher = std::unique_ptr<GroupMessageDispatcher>(
        new GroupMessageDispatcher(*g, *messageProcessor, *coreIdHandler, *messageSender,
                                   testGraceMs));

    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageSent, this,
            &TestGroupMessageDispatcher::onMessageSent);
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageComplete, this,
            &TestGroupMessageDispatcher::onMessageComplete);
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageReceived, this,
            &TestGroupMessageDispatcher::onMessageReceived);
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageBroken, this,
            [this](DispatchedMessageId id, BrokenMessageReason reason) {
                std::ignore = reason;
                brokenMessages.push_back(id);
            });
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageWireIdAssigned, this,
            [this](DispatchedMessageId id, const QByteArray& wireId) {
                assignedWireIds.emplace_back(id, wireId);
            });

    outgoingMessages = std::set<DispatchedMessageId>();
    sentMessages = std::deque<Message>();
    receivedMessages = std::deque<Message>();
    brokenMessages.clear();
    assignedWireIds.clear();
}

/**
 * @brief Tests that the signals emitted by the dispatcher are all emitted at the correct times
 */
void TestGroupMessageDispatcher::testSignals()
{
    groupMessageDispatcher->sendMessage(false, "test");

    // For groups we pair our sent and completed signals since we have no receiver reports
    QVERIFY(outgoingMessages.size() == 0);
    QVERIFY(!sentMessages.empty());
    QVERIFY(sentMessages.front().isAction == false);
    QVERIFY(sentMessages.front().content == "test");

    // If signals are emitted correctly we should have one message in our received message buffer
    QVERIFY(receivedMessages.empty());
    groupMessageDispatcher->onMessageReceived(ToxPk(), false, "test2");

    QVERIFY(!receivedMessages.empty());
    QVERIFY(receivedMessages.front().isAction == false);
    QVERIFY(receivedMessages.front().content == "test2");
}

/**
 * @brief Tests that sent messages actually go through to core
 */
void TestGroupMessageDispatcher::testMessageSending()
{
    groupMessageDispatcher->sendMessage(false, "Test");

    QVERIFY(messageSender->numSentMessages == 1);
    QVERIFY(messageSender->numSentActions == 0);

    groupMessageDispatcher->sendMessage(true, "Test");

    QVERIFY(messageSender->numSentMessages == 1);
    QVERIFY(messageSender->numSentActions == 1);
}

/**
 * @brief 0.2.56: alone in the group, toxcore takes a text for nobody and says it went. Core does
 * not hand it over then, and the text waits: shown, neither complete nor failed, and it does not
 * go by itself while nothing changes in the group.
 */
void TestGroupMessageDispatcher::aTextWaitsWhileNobodyElseIsInTheGroup()
{
    QCOMPARE(GroupMessageDispatcher::joinGraceMs, 2000);
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    messageSender->ready = false;

    groupMessageDispatcher->sendMessage(false, "Test");
    groupMessageDispatcher->sendMessage(true, "Test");

    QVERIFY(messageSender->numSentMessages == 0);
    QVERIFY(messageSender->numSentActions == 0);
    QCOMPARE(sentMessages.size(), size_t{2});
    QCOMPARE(outgoingMessages.size(), size_t{2});
    QVERIFY(brokenMessages.empty());

    // The core becomes ready, but nothing says so: the texts wait for a change of the peer list
    // or the next text.
    messageSender->ready = true;
    QTest::qWait(testGraceMs * 4);
    QVERIFY(messageSender->numSentMessages == 0);
    QCOMPARE(outgoingMessages.size(), size_t{2});
}

/**
 * @brief Tests that we do not emit any signals if we receive a message from ourself. Toxcore will send us back messages we sent
 */
/**
 * KHANDAQ (names, 30.11.2026, NAMES.md §4): a block names us only by the key the group knows us by
 * and the handle our name in it gives ("me"), in any case or with digits of the key; another
 * handle, a key cut short or a handle no name gives marks nothing.
 */
void TestGroupMessageDispatcher::aMentionOfUsNeedsTheHandleOurNameGives()
{
    messageSender->groupSelf = ToxPk(QByteArray(ToxPk::size, '\x5A'));
    const QString self = messageSender->groupSelf.toString();
    const ToxPk author(QByteArray(ToxPk::size, '\x11'));
    const auto said = [this, &author](const QString& pair) {
        groupMessageDispatcher->onMessageReceived(
            author, false, QStringLiteral("[KQ|m|") + pair + QStringLiteral("][KQ/m]\n@me look"));
    };
    said(self + QStringLiteral(":me"));
    said(self.toLower() + QStringLiteral(":ME"));
    said(self + QStringLiteral(":me_5A5A"));
    said(self + QStringLiteral(":Admin"));
    said(self.left(8) + QStringLiteral(":me"));
    said(self + QStringLiteral(":<me>"));
    QCOMPARE(receivedMessages.size(), size_t{6});
    const auto mentionsUs = [](const Message& message) {
        return std::any_of(message.metadata.cbegin(), message.metadata.cend(),
                           [](const MessageMetadata& metadata) {
                               return metadata.type == MessageMetadataType::selfMention;
                           });
    };
    QVERIFY(mentionsUs(receivedMessages[0]));
    QVERIFY(mentionsUs(receivedMessages[1]));
    QVERIFY(mentionsUs(receivedMessages[2]));
    QVERIFY(!mentionsUs(receivedMessages[3]));
    QVERIFY(!mentionsUs(receivedMessages[4]));
    QVERIFY(!mentionsUs(receivedMessages[5]));
}

void TestGroupMessageDispatcher::testSelfReceive()
{
    uint8_t selfId[ToxPk::size] = {0};
    groupMessageDispatcher->onMessageReceived(ToxPk(selfId), false, "Test");
    QVERIFY(receivedMessages.size() == 0);

    uint8_t id[ToxPk::size] = {1};
    groupMessageDispatcher->onMessageReceived(ToxPk(id), false, "Test");
    QVERIFY(receivedMessages.size() == 1);
}

/**
 * @brief The edits, deletions and reactions of a group point at the id toxcore gave a message
 * (stage 3, item 10): a sent message keeps the id tox_group_send_message handed back, a received
 * one the id of the callback, both as the packets carry them, four bytes big-endian.
 */
void TestGroupMessageDispatcher::messagesCarryTheIdsToxcoreGaveThem()
{
    groupMessageDispatcher->sendMessage(false, "Ours");
    QCOMPARE(sentMessages.size(), size_t{1});
    QCOMPARE(sentMessages.front().wireId, QByteArray::fromHex("0a0b0c0d"));

    uint8_t id[ToxPk::size] = {1};
    groupMessageDispatcher->onMessageReceived(ToxPk(id), false, "Theirs", 0xDEADBEEF);
    QCOMPARE(receivedMessages.size(), size_t{1});
    QCOMPARE(receivedMessages.front().wireId, QByteArray::fromHex("deadbeef"));

    // Without an id, nothing points at the message.
    groupMessageDispatcher->onMessageReceived(ToxPk(id), false, "No id");
    QVERIFY(receivedMessages.back().wireId.isEmpty());

    // Alone in the group nothing is sent, so nothing has an id either, until it goes.
    messageSender->ready = false;
    const auto alone = groupMessageDispatcher->sendMessage(false, "Alone");
    QVERIFY(sentMessages.back().wireId.isEmpty());
    memberJoins(*groupQuery, *g, *messageSender);
    QTRY_COMPARE_WITH_TIMEOUT(assignedWireIds.size(), size_t{1}, waitMs);
    QCOMPARE(assignedWireIds[0].first, alone.first);
    QCOMPARE(assignedWireIds[0].second, QByteArray::fromHex("0a0b0c0e"));
}

/**
 * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "Group message wakes"): a text that goes as it is written says so with the id
 * toxcore gave it, and one that has to wait says it begins to wait; when it finally goes it says nothing, since it
 * woke the members away as it began to wait.
 */
void TestGroupMessageDispatcher::aTextSaysWhenItGoesAtOnceOrBeginsToWait()
{
    std::vector<QByteArray> wentAtOnce;
    std::vector<QString> beganToWait;
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::textWentAtOnce, this,
            [&wentAtOnce](const Message& message) { wentAtOnce.push_back(message.wireId); });
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::textBeganToWait, this,
            [&beganToWait](const Message& message) { beganToWait.push_back(message.content); });
    groupMessageDispatcher->sendMessage(false, "Now");
    QCOMPARE(wentAtOnce.size(), size_t{1});
    QCOMPARE(wentAtOnce[0], QByteArray::fromHex("0a0b0c0d"));
    QVERIFY(beganToWait.empty());

    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "Later");
    QCOMPARE(beganToWait, std::vector<QString>{QStringLiteral("Later")});
    memberJoins(*groupQuery, *g, *messageSender);
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts.size(), size_t{2}, waitMs);
    QCOMPARE(wentAtOnce.size(), size_t{1});
    QCOMPARE(beganToWait.size(), size_t{1});
}

/**
 * @brief A received message that is shown goes back to its author as a delivery receipt with the
 * id toxcore gave it, as the Android and iOS clients confirm it. Nothing is confirmed for a message
 * of our own, or one without an id: there is nothing the author could match. KHANDAQ (GRP-09,
 * 10.12.2026): a member hidden here is kept and confirmed as anyone: the dispatcher knows no list.
 */
void TestGroupMessageDispatcher::aShownMessageIsConfirmedToItsAuthor()
{
    uint8_t id[ToxPk::size] = {1};
    const ToxPk author(id);
    groupMessageDispatcher->onMessageReceived(author, false, "Theirs", 0xDEADBEEF);
    groupMessageDispatcher->onMessageReceived(author, true, "An action", 0x01020304);
    QCOMPARE(messageSender->receipts.size(), size_t{2});
    QCOMPARE(messageSender->receipts[0].groupId, static_cast<int>(g->getId()));
    QCOMPARE(messageSender->receipts[0].author, author);
    QCOMPARE(messageSender->receipts[0].messageId, uint32_t{0xDEADBEEF});
    QCOMPARE(messageSender->receipts[1].messageId, uint32_t{0x01020304});

    groupMessageDispatcher->onMessageReceived(author, false, "No id");
    QCOMPARE(messageSender->receipts.size(), size_t{2});

    uint8_t selfId[ToxPk::size] = {0};
    groupMessageDispatcher->onMessageReceived(ToxPk(selfId), false, "Ours", 0x0BADF00D);
    QCOMPARE(messageSender->receipts.size(), size_t{2});

    groupMessageDispatcher->onMessageReceived(author, false, "Hidden here", 0x0BADF00E);
    QCOMPARE(messageSender->receipts.size(), size_t{3});
    QCOMPARE(messageSender->receipts[2].messageId, uint32_t{0x0BADF00E});
    QCOMPARE(receivedMessages.size(), size_t{4});
}

/**
 * @brief KHANDAQ (0.2.63): a text a member relays from the history of the group comes as
 * messageSynced, never messageReceived (nothing that alerts listens there), with the time it was
 * written and the id it had, and its author, who relayed it (K-01), is told it arrived. One that
 * names us or has no id or time is neither shown nor confirmed; one of a member hidden here is
 * both (GRP-09).
 */
void TestGroupMessageDispatcher::aRelayedTextKeepsItsTimeAndAlertsNobody()
{
    std::vector<std::pair<ToxPk, Message>> synced;
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageSynced, this,
            [&synced](const ToxPk& sender, const Message& message) {
                synced.emplace_back(sender, message);
            });
    uint8_t id[ToxPk::size] = {1};
    const ToxPk author(id);
    const QDateTime written = QDateTime::fromMSecsSinceEpoch(1700000000123);
    groupMessageDispatcher->onSyncedMessageReceived(author, QStringLiteral("Relayed"), 0xDEADBEEF,
                                                    written, true);
    QVERIFY(receivedMessages.empty());
    QCOMPARE(synced.size(), size_t{1});
    QCOMPARE(synced[0].first, author);
    QCOMPARE(synced[0].second.content, QStringLiteral("Relayed"));
    QVERIFY(!synced[0].second.isAction);
    QCOMPARE(synced[0].second.timestamp, written);
    QCOMPARE(synced[0].second.wireId, QByteArray::fromHex("deadbeef"));
    QCOMPARE(messageSender->receipts.size(), size_t{1});
    QCOMPARE(messageSender->receipts[0].groupId, static_cast<int>(g->getId()));
    QCOMPARE(messageSender->receipts[0].author, author);
    QCOMPARE(messageSender->receipts[0].messageId, uint32_t{0xDEADBEEF});

    uint8_t selfId[ToxPk::size] = {0};
    groupMessageDispatcher->onSyncedMessageReceived(ToxPk(selfId), QStringLiteral("Ours"), 7,
                                                    written, true);
    groupMessageDispatcher->onSyncedMessageReceived(author, QStringLiteral("No id"), 0, written, true);
    groupMessageDispatcher->onSyncedMessageReceived(author, QStringLiteral("No time"), 8,
                                                    QDateTime(), true);
    QCOMPARE(synced.size(), size_t{1});
    QCOMPARE(messageSender->receipts.size(), size_t{1});
    // KHANDAQ (GRP-09): kept and confirmed whatever this profile hides.
    groupMessageDispatcher->onSyncedMessageReceived(author, QStringLiteral("Hidden here"), 9,
                                                    written, true);
    QCOMPARE(synced.size(), size_t{2});
    QCOMPARE(messageSender->receipts.size(), size_t{2});
    QVERIFY(receivedMessages.empty());
}

/**
 * @brief KHANDAQ (K-01, 30.11.2026, inbox #72): a text another member relayed is shown, with its
 * author not confirmed, and confirmed to nobody, as on the phones: any words can come under the
 * author's key and the id of a real text of theirs, and the receipt would give that text two
 * checks on the author's side. One the author relayed is confirmed to them, and a live one is as
 * before.
 */
void TestGroupMessageDispatcher::aRelayedTextIsConfirmedOnlyWhenItsAuthorRelayedIt()
{
    std::vector<bool> proved;
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageSynced, this,
            [&proved](const ToxPk&, const Message&, bool authorProved) {
                proved.push_back(authorProved);
            });
    const ToxPk author(QByteArray(ToxPk::size, 'm'));
    const QDateTime written = QDateTime::fromMSecsSinceEpoch(1700000000123);

    groupMessageDispatcher->onSyncedMessageReceived(author, QStringLiteral("Forged"), 0x0A0B0C0D,
                                                    written, false);
    QCOMPARE(proved, std::vector<bool>{false});
    QVERIFY(messageSender->receipts.empty());

    groupMessageDispatcher->onSyncedMessageReceived(author, QStringLiteral("Her own"), 0x0A0B0C0E,
                                                    written, true);
    QCOMPARE(proved, (std::vector<bool>{false, true}));
    QCOMPARE(messageSender->receipts.size(), size_t{1});
    QCOMPARE(messageSender->receipts[0].groupId, static_cast<int>(g->getId()));
    QCOMPARE(messageSender->receipts[0].author, author);
    QCOMPARE(messageSender->receipts[0].messageId, uint32_t{0x0A0B0C0E});

    groupMessageDispatcher->onMessageReceived(author, false, QStringLiteral("Live"), 0x0A0B0C0F);
    QCOMPARE(messageSender->receipts.size(), size_t{2});
    QCOMPARE(messageSender->receipts[1].author, author);
    QCOMPARE(messageSender->receipts[1].messageId, uint32_t{0x0A0B0C0F});
}

/**
 * @brief KHANDAQ (K-01, 30.11.2026, inbox #72): the author's own copy of a text relayed unproved
 * proves it (Core::groupSyncedTextProved, once per text). A live copy is confirmed to the author,
 * once, as iOS confirms every live text, kept or not; a copy the author relayed is not, as neither
 * phone confirms a copy of a row it keeps. None goes to us or for no id, one goes to a member
 * hidden here (GRP-09), and nothing is shown again.
 */
void TestGroupMessageDispatcher::aLiveCopyThatProvesARelayedTextIsConfirmedOnce()
{
    size_t synced = 0;
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageSynced, this,
            [&synced](const ToxPk&, const Message&) { ++synced; });
    const ToxPk author(QByteArray(ToxPk::size, 'm'));
    groupMessageDispatcher->onSyncedMessageReceived(author, QStringLiteral("Salam"), 0x0A0B0C0D,
                                                    QDateTime::fromMSecsSinceEpoch(1700000000123));
    QCOMPARE(synced, size_t{1});
    QVERIFY(messageSender->receipts.empty());

    groupMessageDispatcher->onSyncedTextProved(author, 0x0A0B0C0D, false);
    QVERIFY(messageSender->receipts.empty());
    groupMessageDispatcher->onSyncedTextProved(author, 0x0A0B0C0D, true);
    QCOMPARE(messageSender->receipts.size(), size_t{1});
    QCOMPARE(messageSender->receipts[0].groupId, static_cast<int>(g->getId()));
    QCOMPARE(messageSender->receipts[0].author, author);
    QCOMPARE(messageSender->receipts[0].messageId, uint32_t{0x0A0B0C0D});

    groupMessageDispatcher->onSyncedTextProved(author, 0, true);
    groupMessageDispatcher->onSyncedTextProved(coreIdHandler->getSelfPublicKey(), 0x0A0B0C0E, true);
    QCOMPARE(messageSender->receipts.size(), size_t{1});
    // KHANDAQ (GRP-09): whatever this profile hides.
    groupMessageDispatcher->onSyncedTextProved(author, 0x0A0B0C0F, true);
    QCOMPARE(messageSender->receipts.size(), size_t{2});
    QCOMPARE(synced, size_t{1});
    QVERIFY(receivedMessages.empty());
}

/**
 * @brief KHANDAQ (30.11.2026): a member's delivery receipt (Core::groupDeliveryReceiptReceived) is
 * told as messageConfirmed, with the id as the texts carry it (Air::groupWireId). Not one from
 * either of our keys, from nobody, or naming no text. KHANDAQ (GRP-09, 10.12.2026): a member hidden
 * here confirms as anyone (docs/DESIGN-group-mentions-hidden.md 3.3 rule 7).
 */
void TestGroupMessageDispatcher::aMemberConfirmsOurTextWhateverThisProfileHides()
{
    std::vector<std::pair<ToxPk, QByteArray>> confirmed;
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageConfirmed, this,
            [&confirmed](const ToxPk& member, const QByteArray& wireId) {
                confirmed.emplace_back(member, wireId);
            });
    uint8_t id[ToxPk::size] = {1};
    const ToxPk member(id);
    groupMessageDispatcher->onDeliveryReceipt(member, 0x0A0B0C0D);
    QCOMPARE(confirmed.size(), size_t{1});
    QCOMPARE(confirmed[0].first, member);
    QCOMPARE(confirmed[0].second, QByteArray::fromHex("0a0b0c0d"));

    messageSender->groupSelf = ToxPk(QByteArray(ToxPk::size, 's'));
    groupMessageDispatcher->onDeliveryReceipt(coreIdHandler->getSelfPublicKey(), 0x0A0B0C0E);
    groupMessageDispatcher->onDeliveryReceipt(messageSender->groupSelf, 0x0A0B0C0E);
    groupMessageDispatcher->onDeliveryReceipt(ToxPk(), 0x0A0B0C0E);
    groupMessageDispatcher->onDeliveryReceipt(member, 0);
    QCOMPARE(confirmed.size(), size_t{1});

    groupMessageDispatcher->onDeliveryReceipt(member, 0x0A0B0C0E);
    QCOMPARE(confirmed.size(), size_t{2});
    // Nothing went back to anyone for a receipt.
    QVERIFY(messageSender->receipts.empty());
}

/**
 * @brief KHANDAQ (0.2.56): the field of a group no longer stops a text longer than one group
 * message; the dispatcher sends it in parts. Each part fits toxcore's group limit in UTF-8 bytes,
 * none cuts a character in two, and together they are the text, in order. A text without spaces
 * or line breaks is cut at the limit itself, so two- and four-byte characters meet the cut.
 */
void TestGroupMessageDispatcher::aLongTextGoesInPartsWithinTheGroupLimit()
{
    // The parameters Widget gives every group (groupMessageProcessorParams).
    MessageProcessor::SharedParams groupParams(Core::getMaxGroupMessageSize(), 10 * 1024 * 1024);
    MessageProcessor groupProcessor(groupParams);
    GroupMessageDispatcher dispatcher(*g, groupProcessor, *coreIdHandler, *messageSender);
    const int limit = static_cast<int>(Core::getMaxGroupMessageSize());
    QCOMPARE(limit, TOX_GROUP_MAX_MESSAGE_LENGTH);

    QString words;
    for (int i = 0; i < 400; ++i) {
        words += QStringLiteral("Слово %1 word \U0001F600\n").arg(i);
    }
    // One ASCII byte in front shifts every later character off the even byte boundaries.
    QString solid = QStringLiteral("a");
    for (int i = 0; i < 1500; ++i) {
        solid += (i % 3 == 0) ? QStringLiteral("\U0001F468\u200D\u2695\uFE0F")
                              : QStringLiteral("жё");
    }

    for (const QString& text : {words, solid}) {
        messageSender->sentTexts.clear();
        const auto ids = dispatcher.sendMessage(false, text);

        const std::vector<QString>& parts = messageSender->sentTexts;
        QVERIFY(parts.size() > 1);
        QCOMPARE(static_cast<size_t>(ids.second.get() - ids.first.get() + 1), parts.size());
        QString joined;
        for (const QString& part : parts) {
            const QByteArray bytes = part.toUtf8();
            QVERIFY(!bytes.isEmpty());
            QVERIFY(bytes.size() <= limit);
            // A cut inside a character would not come back from UTF-8 as the same text.
            QCOMPARE(QString::fromUtf8(bytes), part);
            QVERIFY(!part.contains(QChar::ReplacementCharacter));
            QVERIFY(!part.at(part.size() - 1).isHighSurrogate());
            QVERIFY(!part.at(0).isLowSurrogate());
            joined += part;
        }
        QCOMPARE(joined, text);
    }
}

/**
 * @brief 0.2.56: the texts that waited go once a member is there, in the order they were written,
 * a grace after the member joined: toxcore drops a text from a peer it has no info for, and ours
 * reaches the member a moment after they are confirmed here. Each gets the id toxcore gave it then.
 */
void TestGroupMessageDispatcher::whatWaitedGoesInOrderAGraceAfterAMemberJoins()
{
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    messageSender->ready = false;
    const auto first = groupMessageDispatcher->sendMessage(false, "First");
    const auto second = groupMessageDispatcher->sendMessage(false, "Second");

    memberJoins(*groupQuery, *g, *messageSender);
    // Not at once: the member has the grace first.
    QVERIFY(messageSender->sentTexts.empty());
    QCOMPARE(outgoingMessages.size(), size_t{2});

    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts.size(), size_t{2}, waitMs);
    QCOMPARE(messageSender->sentTexts, texts({"First", "Second"}));
    QVERIFY(outgoingMessages.empty());
    QCOMPARE(assignedWireIds.size(), size_t{2});
    QCOMPARE(assignedWireIds[0].first, first.first);
    QCOMPARE(assignedWireIds[0].second, QByteArray::fromHex("0a0b0c0d"));
    QCOMPARE(assignedWireIds[1].first, second.first);
    QCOMPARE(assignedWireIds[1].second, QByteArray::fromHex("0a0b0c0e"));
    // Shown without an id, as nothing pointed at them before they went.
    QVERIFY(sentMessages[0].wireId.isEmpty());
    QVERIFY(sentMessages[1].wireId.isEmpty());
}

/**
 * @brief The group that connects reads its peer list again with nobody new in it (the members it
 * had confirmed while it was connecting): what waited goes then too.
 */
void TestGroupMessageDispatcher::whatWaitedGoesOnceTheGroupConnects()
{
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "Hello");
    QCOMPARE(outgoingMessages.size(), size_t{1});

    messageSender->ready = true;
    g->regeneratePeerList();
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Hello"}), waitMs);
    QVERIFY(outgoingMessages.empty());
}

/**
 * @brief A text written while others wait goes behind them: it tries them first and goes after
 * them, or waits behind them; while a member who just joined has the grace, it waits for it too.
 */
void TestGroupMessageDispatcher::aNewTextGoesBehindTheOnesThatWait()
{
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "A");
    messageSender->ready = true;
    groupMessageDispatcher->sendMessage(false, "B");
    QCOMPARE(messageSender->sentTexts, texts({"A", "B"}));
    QVERIFY(outgoingMessages.empty());

    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "C");
    groupMessageDispatcher->sendMessage(false, "D");
    QCOMPARE(outgoingMessages.size(), size_t{2});

    memberJoins(*groupQuery, *g, *messageSender);
    groupMessageDispatcher->sendMessage(false, "E");
    QCOMPARE(messageSender->sentTexts, texts({"A", "B"}));
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"A", "B", "C", "D", "E"}), waitMs);
    QVERIFY(outgoingMessages.empty());
}

/**
 * @brief A text that cannot go as it is (too long) fails, waiting or not; the ones behind it go.
 */
void TestGroupMessageDispatcher::aTextThatCannotGoDoesNotHoldTheOthers()
{
    messageSender->refused = QStringList{QStringLiteral("Too long"), QStringLiteral("Refused")};
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "Before");
    const auto tooLong = groupMessageDispatcher->sendMessage(false, "Too long");
    groupMessageDispatcher->sendMessage(false, "After");
    QVERIFY(brokenMessages.empty());

    memberJoins(*groupQuery, *g, *messageSender);
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Before", "After"}), waitMs);
    QCOMPARE(brokenMessages, std::vector<DispatchedMessageId>{tooLong.first});
    QCOMPARE(outgoingMessages, std::set<DispatchedMessageId>{tooLong.first});

    // Ready, it fails at once and does not wait.
    const auto refused = groupMessageDispatcher->sendMessage(false, "Refused");
    groupMessageDispatcher->sendMessage(false, "Fine");
    QCOMPARE(brokenMessages.size(), size_t{2});
    QCOMPARE(brokenMessages[1], refused.first);
    QCOMPARE(messageSender->sentTexts, texts({"Before", "After", "Fine"}));
}

/**
 * @brief KHANDAQ (parity MSG-29): Delete takes back a text of ours that waits for the group, or a
 * caption that waits for its file: it goes no more, and nothing is said of it (the history keeps
 * it as never sent). One that went is not taken back.
 */
void TestGroupMessageDispatcher::aTextTakenBackGoesNoMore()
{
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "Keep");
    const auto takenBack = groupMessageDispatcher->sendMessage(false, "Take back");
    groupMessageDispatcher->sendMessage(false, "Also keep");
    const QByteArray file = QByteArrayLiteral("file-1");
    const auto caption = groupMessageDispatcher->sendCaption(false, "Our trip", file);
    QCOMPARE(groupMessageDispatcher->heldCaptions(), size_t{1});

    QVERIFY(groupMessageDispatcher->cancelMessage(takenBack.first));
    QVERIFY(!groupMessageDispatcher->cancelMessage(takenBack.first));
    QVERIFY(groupMessageDispatcher->cancelMessage(caption.first));
    QCOMPARE(groupMessageDispatcher->heldCaptions(), size_t{0});
    QVERIFY(brokenMessages.empty());

    messageSender->ready = true;
    g->regeneratePeerList();
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Keep", "Also keep"}), waitMs);
    groupMessageDispatcher->fileOffered(file);
    QCOMPARE(messageSender->sentTexts, texts({"Keep", "Also keep"}));
    // Gone: nothing to take back.
    const auto went = groupMessageDispatcher->sendMessage(false, "Went");
    QCOMPARE(messageSender->sentTexts, texts({"Keep", "Also keep", "Went"}));
    QVERIFY(!groupMessageDispatcher->cancelMessage(went.first));
    QVERIFY(brokenMessages.empty());
}

/**
 * @brief KHANDAQ (parity MSG-03, X-9 3.1): a text of ours that waits for the group, or a caption
 * that waits for its file, changes in place and goes with its new words; one that went does not.
 */
void TestGroupMessageDispatcher::aTextThatWaitsGoesWithTheWordsItWasChangedTo()
{
    messageSender->ready = false;
    const auto text = groupMessageDispatcher->sendMessage(false, "Bring the books");
    const QByteArray file = QByteArrayLiteral("file-1");
    const auto caption = groupMessageDispatcher->sendCaption(false, "Our trip", file);
    QVERIFY(groupMessageDispatcher->isWaiting(text.first));
    QVERIFY(groupMessageDispatcher->isWaiting(caption.first));
    QVERIFY(groupMessageDispatcher->changeWaiting(text.first, QStringLiteral("Bring the maps")));
    QVERIFY(groupMessageDispatcher->changeWaiting(caption.first, QStringLiteral("Our walk")));

    messageSender->ready = true;
    g->regeneratePeerList();
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Bring the maps"}), waitMs);
    groupMessageDispatcher->fileOffered(file);
    QCOMPARE(messageSender->sentTexts, texts({"Bring the maps", "Our walk"}));
    QVERIFY(!groupMessageDispatcher->isWaiting(text.first));
    QVERIFY(!groupMessageDispatcher->changeWaiting(text.first, QStringLiteral("Bring the pens")));
}

/**
 * @brief The parts of a long text that waits go in the order of the text.
 */
void TestGroupMessageDispatcher::theWaitingPartsOfALongTextGoInOrder()
{
    MessageProcessor::SharedParams groupParams(Core::getMaxGroupMessageSize(), 10 * 1024 * 1024);
    MessageProcessor groupProcessor(groupParams);
    GroupMessageDispatcher dispatcher(*g, groupProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs);
    QString text;
    for (int i = 0; i < 400; ++i) {
        text += QStringLiteral("Part of the text %1, ").arg(i);
    }
    messageSender->ready = false;
    const auto ids = dispatcher.sendMessage(false, text);
    QVERIFY(ids.second.get() > ids.first.get());
    QVERIFY(messageSender->sentTexts.empty());

    memberJoins(*groupQuery, *g, *messageSender);
    const size_t parts = static_cast<size_t>(ids.second.get() - ids.first.get() + 1);
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts.size(), parts, waitMs);
    QString joined;
    for (const QString& part : messageSender->sentTexts) {
        joined += part;
    }
    QCOMPARE(joined, text);
}

/**
 * @brief The first member who comes into a group we were alone in has the grace from the texts
 * written then too, though none waited; once the group has someone else, a text goes at once.
 */
void TestGroupMessageDispatcher::aTextRightAfterTheFirstMemberCameWaitsForTheGrace()
{
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    memberJoins(*groupQuery, *g, *messageSender);

    groupMessageDispatcher->sendMessage(false, "Hi");
    QVERIFY(messageSender->sentTexts.empty());
    QCOMPARE(outgoingMessages.size(), size_t{1});
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Hi"}), waitMs);
    QVERIFY(outgoingMessages.empty());

    // The peer list read again with the member still in it: no grace.
    g->regeneratePeerList();
    groupMessageDispatcher->sendMessage(false, "Again");
    QCOMPARE(messageSender->sentTexts, texts({"Hi", "Again"}));
}

/**
 * @brief 0.2.56: the group goes from the window while its texts wait, in the grace of a member who
 * joined (Widget::discardGroup, as the app closes): nothing of them goes after, neither at the end
 * of the grace nor with a later text, and none fails: they stay pending for the next start.
 */
void TestGroupMessageDispatcher::whatWaitsGoesNoMoreOnceTheGroupGoes()
{
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "First");
    groupMessageDispatcher->sendMessage(false, "Second");
    memberJoins(*groupQuery, *g, *messageSender);

    groupMessageDispatcher->dropWaiting(false);
    QTest::qWait(testGraceMs * 4);
    QVERIFY(messageSender->sentTexts.empty());
    QVERIFY(brokenMessages.empty());
    QCOMPARE(outgoingMessages.size(), size_t{2});

    groupMessageDispatcher->sendMessage(false, "Third");
    QCOMPARE(messageSender->sentTexts, texts({"Third"}));
}

/**
 * @brief A group left or deleted while its texts wait takes them along: each fails, and the history
 * keeps none of them pending for a later start or join of the group to send.
 */
void TestGroupMessageDispatcher::whatWaitsFailsWhenTheGroupIsLeft()
{
    messageSender->ready = false;
    const auto first = groupMessageDispatcher->sendMessage(false, "First");
    const auto second = groupMessageDispatcher->sendMessage(true, "Second");
    QCOMPARE(outgoingMessages.size(), size_t{2});

    groupMessageDispatcher->dropWaiting(true);
    QCOMPARE(brokenMessages, (std::vector<DispatchedMessageId>{first.first, second.first}));
    memberJoins(*groupQuery, *g, *messageSender);
    QTest::qWait(testGraceMs * 4);
    QVERIFY(messageSender->sentTexts.empty());
    QCOMPARE(messageSender->numSentActions, size_t{0});
}

/**
 * @brief 0.2.56: a member who joins in the grace of another has it in full too: what waits reaches
 * them a grace after they joined, not as the grace of the first one ends.
 */
void TestGroupMessageDispatcher::aMemberWhoJoinsInTheGraceHasItInFull()
{
    // Long enough for the second member to join in it on a busy machine.
    constexpr int graceMs = 300;
    GroupMessageDispatcher dispatcher(*g, *messageProcessor, *coreIdHandler, *messageSender,
                                      graceMs);
    QElapsedTimer sinceSecond;
    sinceSecond.start();
    qint64 wentAfterSecondMs = -1;
    connect(&dispatcher, &GroupMessageDispatcher::messageComplete, this,
            [&sinceSecond, &wentAfterSecondMs] { wentAfterSecondMs = sinceSecond.elapsed(); });
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    messageSender->ready = false;
    dispatcher.sendMessage(false, "Hello");

    memberJoins(*groupQuery, *g, *messageSender);
    QTest::qWait(graceMs / 3);
    QVERIFY(messageSender->sentTexts.empty());
    groupQuery->setOthers(2);
    g->regeneratePeerList();
    sinceSecond.start();

    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Hello"}), waitMs);
    // A coarse QTimer may fire up to 5 % early.
    QVERIFY2(wentAfterSecondMs >= graceMs * 9 / 10, qPrintable(QString::number(wentAfterSecondMs)));
}

/**
 * @brief Members who keep joining put what waits off a few graces at most (joinGraceLimit).
 */
void TestGroupMessageDispatcher::aStreamOfJoinsDoesNotHoldWhatWaitsForGood()
{
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "Hello");
    memberJoins(*groupQuery, *g, *messageSender);

    QElapsedTimer since;
    since.start();
    for (uint32_t others = 2; messageSender->sentTexts.empty() && since.elapsed() < waitMs;
         ++others) {
        QTest::qWait(testGraceMs / 2);
        groupQuery->setOthers(others);
        g->regeneratePeerList();
    }
    QCOMPARE(messageSender->sentTexts, texts({"Hello"}));
    QVERIFY(outgoingMessages.empty());
}

/**
 * @brief KHANDAQ (UX-1, 03.12.2026): toxcore counts the group connected, and its members confirmed,
 * for up to 58 s after our own node lost the network, and takes a text for nobody. While the node
 * is not online every text waits here, shown and pending, and a member who joins sends nothing;
 * once it is back they go in order, when the members stopped coming.
 */
void TestGroupMessageDispatcher::aTextWaitsWhileOurNodeIsNotOnline()
{
    constexpr int quietMs = 150;
    GroupMessageDispatcher dispatcher(*g, *messageProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs,
                                      GroupMessageDispatcher::captionStillMs,
                                      GroupMessageDispatcher::captionLongestMs, quietMs, 60 * 1000);
    int shown = 0;
    int complete = 0;
    connect(&dispatcher, &GroupMessageDispatcher::messageSent, this, [&shown] { ++shown; });
    connect(&dispatcher, &GroupMessageDispatcher::messageComplete, this,
            [&complete] { ++complete; });
    QVERIFY(messageSender->ready);

    dispatcher.setSelfOnline(false);
    dispatcher.sendMessage(false, "Salam");
    dispatcher.sendMessage(true, "waves");
    QVERIFY(messageSender->sentTexts.empty());
    QCOMPARE(shown, 2);
    QCOMPARE(complete, 0);
    memberJoins(*groupQuery, *g, *messageSender);
    groupQuery->setOthers(3);
    g->regeneratePeerList();
    QTest::qWait(testGraceMs * 4);
    QVERIFY(messageSender->sentTexts.empty());
    dispatcher.sendMessage(false, "Again");
    QVERIFY(messageSender->sentTexts.empty());
    QCOMPARE(messageSender->numSentActions, size_t{0});

    QElapsedTimer back;
    back.start();
    qint64 wentMs = -1;
    connect(&dispatcher, &GroupMessageDispatcher::messageComplete, this,
            [&back, &wentMs] { wentMs = back.elapsed(); });
    dispatcher.setSelfOnline(true);
    QVERIFY(messageSender->sentTexts.empty());
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Salam", "Again"}), waitMs);
    QCOMPARE(messageSender->numSentActions, size_t{1});
    QCOMPARE(complete, 3);
    // A coarse QTimer may fire up to 5 % early.
    QVERIFY2(wentMs >= quietMs * 9 / 10, qPrintable(QString::number(wentMs)));

    // Settled: a text goes at once again.
    dispatcher.sendMessage(false, "Now");
    QCOMPARE(messageSender->sentTexts.back(), QStringLiteral("Now"));
}

/**
 * @brief KHANDAQ (UX-1, 03.12.2026, #109): a member who comes back after our own node puts what
 * waited off by the quiet time from when they came: toxcore sends it to the members it confirmed
 * by then only.
 */
void TestGroupMessageDispatcher::whatWaitedGoesOnceTheMembersStopComingBack()
{
    constexpr int quietMs = 300;
    GroupMessageDispatcher dispatcher(*g, *messageProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs,
                                      GroupMessageDispatcher::captionStillMs,
                                      GroupMessageDispatcher::captionLongestMs, quietMs, 60 * 1000);
    dispatcher.setSelfOnline(false);
    dispatcher.sendMessage(false, "Hello");
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();

    QElapsedTimer sinceLast;
    qint64 wentMs = -1;
    connect(&dispatcher, &GroupMessageDispatcher::messageComplete, this,
            [&sinceLast, &wentMs] { wentMs = sinceLast.elapsed(); });
    dispatcher.setSelfOnline(true);
    QTest::qWait(quietMs / 3);
    memberJoins(*groupQuery, *g, *messageSender);
    QTest::qWait(quietMs / 3);
    groupQuery->setOthers(2);
    g->regeneratePeerList();
    sinceLast.start();
    QVERIFY(messageSender->sentTexts.empty());

    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Hello"}), waitMs);
    QVERIFY2(wentMs >= quietMs * 9 / 10, qPrintable(QString::number(wentMs)));
}

/**
 * @brief KHANDAQ (UX-1, 03.12.2026, #109): members who keep coming back hold what waited no longer
 * than the longest time after our own node came back.
 */
void TestGroupMessageDispatcher::aStreamOfMembersHoldsWhatWaitedNoLongerThanTheLongestTime()
{
    constexpr int quietMs = 400;
    constexpr int longestMs = 1000;
    GroupMessageDispatcher dispatcher(*g, *messageProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs,
                                      GroupMessageDispatcher::captionStillMs,
                                      GroupMessageDispatcher::captionLongestMs, quietMs, longestMs);
    dispatcher.setSelfOnline(false);
    dispatcher.sendMessage(false, "Hello");

    QElapsedTimer back;
    back.start();
    qint64 wentMs = -1;
    connect(&dispatcher, &GroupMessageDispatcher::messageComplete, this,
            [&back, &wentMs] { wentMs = back.elapsed(); });
    dispatcher.setSelfOnline(true);
    // One more member each quarter of the quiet time: never quiet for long enough.
    for (uint32_t others = 2; messageSender->sentTexts.empty() && back.elapsed() < waitMs;
         ++others) {
        groupQuery->setOthers(others);
        g->regeneratePeerList();
        QTest::qWait(quietMs / 4);
    }
    QCOMPARE(messageSender->sentTexts, texts({"Hello"}));
    QVERIFY2(wentMs >= longestMs * 9 / 10, qPrintable(QString::number(wentMs)));
}

/**
 * @brief KHANDAQ (inbox #44, #47): the words sent with a file whose BEGIN goes later, from the loop
 * of the node, are shown at once and go once that BEGIN went: a member takes a text that comes
 * right after a photo for its caption.
 */
void TestGroupMessageDispatcher::aCaptionWaitsForTheOfferOfItsFile()
{
    const QByteArray file = QByteArrayLiteral("file-1");
    const auto caption = groupMessageDispatcher->sendCaption(false, "Our trip", file);
    // Shown, and waiting: nothing went.
    QCOMPARE(sentMessages.size(), size_t{1});
    QCOMPARE(sentMessages.front().content, QStringLiteral("Our trip"));
    QCOMPARE(outgoingMessages.size(), size_t{1});
    QVERIFY(messageSender->sentTexts.empty());
    QCOMPARE(groupMessageDispatcher->heldCaptions(), size_t{1});

    // The BEGIN of another file does not let it go.
    groupMessageDispatcher->fileOffered(QByteArrayLiteral("file-0"));
    QVERIFY(messageSender->sentTexts.empty());

    groupMessageDispatcher->fileOffered(file);
    QCOMPARE(messageSender->sentTexts, texts({"Our trip"}));
    QVERIFY(outgoingMessages.empty());
    QCOMPARE(groupMessageDispatcher->heldCaptions(), size_t{0});
    // It was shown without the id toxcore gave it as it went.
    QCOMPARE(assignedWireIds.size(), size_t{1});
    QCOMPARE(assignedWireIds.front().first, caption.first);
    QVERIFY(brokenMessages.empty());

    // It goes once.
    groupMessageDispatcher->fileOffered(file);
    groupMessageDispatcher->fileEnded(file);
    QCOMPARE(messageSender->sentTexts.size(), size_t{1});
}

/**
 * @brief KHANDAQ (inbox #44, #47): a text written while a caption waits goes at once, as on the
 * phones; words sent with no file to wait for go as any text does.
 */
void TestGroupMessageDispatcher::otherTextsDoNotWaitForACaption()
{
    groupMessageDispatcher->sendCaption(false, "Our trip", QByteArrayLiteral("file-1"));
    groupMessageDispatcher->sendMessage(false, "Later words");
    QCOMPARE(messageSender->sentTexts, texts({"Later words"}));
    groupMessageDispatcher->fileOffered(QByteArrayLiteral("file-1"));
    QCOMPARE(messageSender->sentTexts, texts({"Later words", "Our trip"}));

    groupMessageDispatcher->sendCaption(false, "No file", QByteArray());
    QCOMPARE(messageSender->sentTexts, texts({"Later words", "Our trip", "No file"}));
    QCOMPARE(groupMessageDispatcher->heldCaptions(), size_t{0});
    QVERIFY(outgoingMessages.empty());
}

/**
 * @brief KHANDAQ (inbox #44): a file that went whole, or failed, before its BEGIN was told lets its
 * caption go.
 */
void TestGroupMessageDispatcher::aCaptionGoesWhenItsFileEndsWithoutAnOffer()
{
    groupMessageDispatcher->sendCaption(false, "Our trip", QByteArrayLiteral("file-1"));
    groupMessageDispatcher->fileEnded(QByteArrayLiteral("file-1"));
    QCOMPARE(messageSender->sentTexts, texts({"Our trip"}));
    QVERIFY(outgoingMessages.empty());
    QVERIFY(brokenMessages.empty());
}

/**
 * @brief KHANDAQ (inbox #44): while none of our files of the group moves (they wait for a member,
 * or stopped), a caption waits for the still time and then goes alone; a file that moves makes it
 * wait the still time again.
 */
void TestGroupMessageDispatcher::aCaptionGoesAloneOnceNothingMoves()
{
    // Long enough for a busy machine to tell of a move within it.
    constexpr int stillMs = 400;
    GroupMessageDispatcher dispatcher(*g, *messageProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs, stillMs, 60 * 1000);
    QElapsedTimer sinceMoved;
    qint64 wentAfterMovedMs = -1;
    connect(&dispatcher, &GroupMessageDispatcher::messageComplete, this,
            [&sinceMoved, &wentAfterMovedMs] { wentAfterMovedMs = sinceMoved.elapsed(); });
    dispatcher.sendCaption(false, "Our trip", QByteArrayLiteral("file-1"));
    QTest::qWait(stillMs / 3);
    QVERIFY(messageSender->sentTexts.empty());

    dispatcher.filesMoved();
    sinceMoved.start();
    QVERIFY(messageSender->sentTexts.empty());
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts, texts({"Our trip"}), waitMs);
    // A coarse timer may run out up to 5 % early.
    QVERIFY(wentAfterMovedMs >= stillMs * 9 / 10);
    QCOMPARE(dispatcher.heldCaptions(), size_t{0});
}

/**
 * @brief KHANDAQ (inbox #44): files that keep moving keep a caption waiting for its own file, up to
 * the longest time.
 */
void TestGroupMessageDispatcher::aCaptionWaitsNoLongerThanTheLongestTime()
{
    constexpr int longestMs = 1000;
    GroupMessageDispatcher dispatcher(*g, *messageProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs, 60 * 1000, longestMs);
    dispatcher.sendCaption(false, "Our trip", QByteArrayLiteral("file-1"));
    dispatcher.filesMoved();
    QVERIFY(messageSender->sentTexts.empty());

    QTest::qWait(longestMs + longestMs / 10);
    QVERIFY(messageSender->sentTexts.empty());
    dispatcher.filesMoved();
    QCOMPARE(messageSender->sentTexts, texts({"Our trip"}));
    QCOMPARE(dispatcher.heldCaptions(), size_t{0});
}

/**
 * @brief KHANDAQ (inbox #44): a caption let go while the group takes no text waits as one written
 * then: behind the texts that wait, in turn.
 */
void TestGroupMessageDispatcher::aCaptionTheGroupDoesNotTakeWaitsInTurn()
{
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "First");
    groupMessageDispatcher->sendCaption(false, "Our trip", QByteArrayLiteral("file-1"));
    groupMessageDispatcher->fileOffered(QByteArrayLiteral("file-1"));
    QVERIFY(messageSender->sentTexts.empty());
    QCOMPARE(groupMessageDispatcher->heldCaptions(), size_t{0});
    QCOMPARE(outgoingMessages.size(), size_t{2});

    memberJoins(*groupQuery, *g, *messageSender);
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts.size(), size_t{2}, waitMs);
    QCOMPARE(messageSender->sentTexts, texts({"First", "Our trip"}));
    QVERIFY(outgoingMessages.empty());
    QVERIFY(brokenMessages.empty());
}

/**
 * @brief KHANDAQ (inbox #44): a caption that waits for its file fails with the texts that wait when
 * the group is left.
 */
void TestGroupMessageDispatcher::aHeldCaptionFailsWhenTheGroupIsLeft()
{
    const auto caption =
        groupMessageDispatcher->sendCaption(false, "Our trip", QByteArrayLiteral("file-1"));
    groupMessageDispatcher->dropWaiting(true);
    QCOMPARE(brokenMessages, (std::vector<DispatchedMessageId>{caption.first}));
    QCOMPARE(groupMessageDispatcher->heldCaptions(), size_t{0});
    groupMessageDispatcher->fileOffered(QByteArrayLiteral("file-1"));
    QVERIFY(messageSender->sentTexts.empty());
}

/**
 * KHANDAQ (inbox #74, spec D2): each text toxcore takes is told for the ledger of what we sent
 * (textWent), each part of a long one on its own: the chat id of the group, the id toxcore gave
 * it, the key the group knows us by and the SHA-256 of the bytes as they went, the head of a reply
 * and the mentions in them; when, in seconds. Not without that key or a chat id.
 */
void TestGroupMessageDispatcher::eachPartThatGoesIsKeptForTheLedgerAsItWent()
{
    const GroupId chatId{QByteArray(GroupId::size, 'g')};
    Group family(1, chatId, QStringLiteral("Family"), false, QStringLiteral("me"), *groupQuery,
                 *coreIdHandler, *friendList);
    MessageProcessor::SharedParams groupParams(Core::getMaxGroupMessageSize(), 10 * 1024 * 1024);
    MessageProcessor groupProcessor(groupParams);
    GroupMessageDispatcher dispatcher(family, groupProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs);
    messageSender->groupSelf = ToxPk(QByteArray(ToxPk::size, 's'));
    std::vector<Air::OwnSentText> went;
    connect(&dispatcher, &GroupMessageDispatcher::textWent, this,
            [&went](const Air::OwnSentText& entry) { went.push_back(entry); });

    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QString(64, QLatin1Char('A'));
    meta.timeMs = 1795867200000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("See you at five");
    const QString head = Air::replyHead(meta);
    QString text = head + QStringLiteral("@Maryam ");
    for (int i = 0; i < 300; ++i) {
        text += QStringLiteral("Word %1 \u0441\u043B\u043E\u0432\u043E \U0001F600\n").arg(i);
    }
    const qint64 start = QDateTime::currentSecsSinceEpoch();
    const uint32_t firstId = messageSender->nextWireId;
    dispatcher.sendMessage(false, text);
    // A copy: the texts sent below come after them.
    const std::vector<QString> parts = messageSender->sentTexts;
    QVERIFY(parts.size() > 1);
    QVERIFY(parts[0].startsWith(head));
    QCOMPARE(went.size(), parts.size());
    for (size_t i = 0; i < parts.size(); ++i) {
        const Air::OwnSentText& entry = went[i];
        QCOMPARE(entry.chatId, chatId.getByteArray());
        QCOMPARE(entry.messageId, static_cast<quint32>(firstId + i));
        QCOMPARE(entry.author, messageSender->groupSelf.getByteArray());
        QCOMPARE(entry.sha256, Air::ownSentHash(parts[i].toUtf8()));
        QVERIFY(entry.sentSecs >= start);
        QVERIFY(entry.sentSecs <= QDateTime::currentSecsSinceEpoch());
    }
    // The words alone are not what went.
    QVERIFY(went[0].sha256 != Air::ownSentHash(parts[0].mid(head.size()).toUtf8()));

    // An action goes as its words (Core::sendGroupAction).
    dispatcher.sendMessage(true, QStringLiteral("waves"));
    QCOMPARE(went.size(), parts.size() + 1);
    QCOMPARE(went.back().sha256, Air::ownSentHash(QByteArrayLiteral("waves")));

    // Nothing without the key the group knows us by, or without a chat id.
    messageSender->groupSelf = ToxPk();
    dispatcher.sendMessage(false, QStringLiteral("No key yet"));
    messageSender->groupSelf = ToxPk(QByteArray(ToxPk::size, 's'));
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::textWent, this,
            [&went](const Air::OwnSentText& entry) { went.push_back(entry); });
    groupMessageDispatcher->sendMessage(false, QStringLiteral("No chat id"));
    QCOMPARE(went.size(), parts.size() + 1);
}

/**
 * KHANDAQ (inbox #74, spec D2): a text that waits is told for the ledger when it goes, with the id
 * toxcore gave it then; one that never goes, never.
 */
void TestGroupMessageDispatcher::aTextThatWaitsIsKeptForTheLedgerOnceItGoes()
{
    const GroupId chatId{QByteArray(GroupId::size, 'g')};
    Group family(1, chatId, QStringLiteral("Family"), false, QStringLiteral("me"), *groupQuery,
                 *coreIdHandler, *friendList);
    GroupMessageDispatcher dispatcher(family, *messageProcessor, *coreIdHandler, *messageSender,
                                      testGraceMs);
    messageSender->groupSelf = ToxPk(QByteArray(ToxPk::size, 's'));
    std::vector<Air::OwnSentText> went;
    connect(&dispatcher, &GroupMessageDispatcher::textWent, this,
            [&went](const Air::OwnSentText& entry) { went.push_back(entry); });

    messageSender->ready = false;
    dispatcher.sendMessage(false, QStringLiteral("Waits"));
    QVERIFY(went.empty());
    messageSender->refused = QStringList{QStringLiteral("Refused")};
    dispatcher.sendMessage(false, QStringLiteral("Refused"));
    QVERIFY(went.empty());

    const uint32_t id = messageSender->nextWireId;
    messageSender->ready = true;
    family.regeneratePeerList();
    QTRY_COMPARE_WITH_TIMEOUT(went.size(), size_t{1}, waitMs);
    QCOMPARE(went[0].messageId, id);
    QCOMPARE(went[0].sha256, Air::ownSentHash(QByteArrayLiteral("Waits")));
    QCOMPARE(messageSender->sentTexts, texts({"Waits"}));
}

/**
 * KHANDAQ (inbox #74): a text relayed under a key we had in the group is told as ownTextSynced
 * with the words it came with, the id and the time it names, for the ledger to tell whether it is
 * ours (ChatHistory). Never as a member's text, never alerting, and no receipt goes: nobody holds
 * that key any more. One with no author,
 * id, time or words is nothing.
 */
void TestGroupMessageDispatcher::aTextRelayedUnderAKeyWeHadIsToldForTheLedgerToTell()
{
    struct Told
    {
        ToxPk author;
        Message message;
        QByteArray words;
        uint32_t id;
    };
    std::vector<Told> ours;
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::ownTextSynced, this,
            [&ours](const ToxPk& author, const Message& message, const QByteArray& words,
                    uint32_t messageId) { ours.push_back({author, message, words, messageId}); });
    size_t synced = 0;
    connect(groupMessageDispatcher.get(), &GroupMessageDispatcher::messageSynced, this,
            [&synced](const ToxPk&, const Message&) { ++synced; });
    const ToxPk oldKey(QByteArray(ToxPk::size, 'o'));
    const QDateTime written = QDateTime::fromMSecsSinceEpoch(1795867200123);
    const QByteArray words = QByteArrayLiteral("Salam");

    groupMessageDispatcher->onSyncedOwnTextReceived(oldKey, QStringLiteral("Salam"), words,
                                                    0xDEADBEEF, written);
    QCOMPARE(ours.size(), size_t{1});
    QCOMPARE(ours[0].author, oldKey);
    QCOMPARE(ours[0].message.content, QStringLiteral("Salam"));
    QVERIFY(!ours[0].message.isAction);
    QCOMPARE(ours[0].message.timestamp, written);
    QCOMPARE(ours[0].message.wireId, QByteArray::fromHex("deadbeef"));
    QCOMPARE(ours[0].words, words);
    QCOMPARE(ours[0].id, uint32_t{0xDEADBEEF});

    groupMessageDispatcher->onSyncedOwnTextReceived(oldKey, QStringLiteral("Salam"), words, 7,
                                                    written);
    QCOMPARE(ours.size(), size_t{2});

    groupMessageDispatcher->onSyncedOwnTextReceived(ToxPk(), QStringLiteral("Salam"), words, 8,
                                                    written);
    groupMessageDispatcher->onSyncedOwnTextReceived(oldKey, QStringLiteral("Salam"), words, 0,
                                                    written);
    groupMessageDispatcher->onSyncedOwnTextReceived(oldKey, QStringLiteral("Salam"), words, 9,
                                                    QDateTime());
    groupMessageDispatcher->onSyncedOwnTextReceived(oldKey, QStringLiteral("Salam"), QByteArray(),
                                                    10, written);
    QCOMPARE(ours.size(), size_t{2});
    QCOMPARE(synced, size_t{0});
    QVERIFY(receivedMessages.empty());
    QVERIFY(messageSender->receipts.empty());
}

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 2): two texts written while
 * nobody else was in the group go when a member came, more than 10 s later: each says when it was
 * written (02 69) right after it, by the id toxcore gave it; the words go as they were written.
 */
void TestGroupMessageDispatcher::aTextThatWaitedMoreThanTenSecondsSaysWhenItWasWritten()
{
    qint64 later = 0;
    groupMessageDispatcher->setWallClock(
        [&later] { return QDateTime::currentMSecsSinceEpoch() + later; });
    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "First");
    groupMessageDispatcher->sendMessage(false, "Second");
    QCOMPARE(sentMessages.size(), size_t{2});
    QVERIFY(messageSender->packets.empty());

    later = Air::WrittenTime::waitMs + 1;
    memberJoins(*groupQuery, *g, *messageSender);
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts.size(), size_t{2}, waitMs);
    QCOMPARE(messageSender->sentTexts, texts({"First", "Second"}));
    QCOMPARE(messageSender->packets.size(), size_t{2});
    QCOMPARE(messageSender->packets[0].first, size_t{1});
    QCOMPARE(messageSender->packets[0].second,
             Air::WrittenTime::packet(0x0A0B0C0D, sentMessages[0].timestamp.toMSecsSinceEpoch()));
    QCOMPARE(messageSender->packets[1].first, size_t{2});
    QCOMPARE(messageSender->packets[1].second,
             Air::WrittenTime::packet(0x0A0B0C0E, sentMessages[1].timestamp.toMSecsSinceEpoch()));
}

/**
 * KHANDAQ (MSG-35, rule 2): a text that goes at once, or within 10 s of its writing (the grace of a
 * member who came), says nothing more: the network carries nothing for it.
 */
void TestGroupMessageDispatcher::aTextThatWentWithinTenSecondsSaysNothingMore()
{
    qint64 later = 0;
    groupMessageDispatcher->setWallClock(
        [&later] { return QDateTime::currentMSecsSinceEpoch() + later; });
    groupMessageDispatcher->sendMessage(false, "At once");
    QCOMPARE(messageSender->sentTexts, texts({"At once"}));

    groupQuery->setAsEmptyGroup();
    g->regeneratePeerList();
    messageSender->ready = false;
    groupMessageDispatcher->sendMessage(false, "Waited");
    // A second short of the 10 s, as far as the clock of the test goes.
    later = Air::WrittenTime::waitMs - 1000;
    memberJoins(*groupQuery, *g, *messageSender);
    QTRY_COMPARE_WITH_TIMEOUT(messageSender->sentTexts.size(), size_t{2}, waitMs);
    QVERIFY(messageSender->packets.empty());
}

/**
 * KHANDAQ (MSG-35): a text of ours kept pending over a restart (ChatHistory::dispatchUnsentMessages)
 * goes with the time it was written, its row's, and says it once it goes; one with no time goes as
 * a text written now.
 */
void TestGroupMessageDispatcher::aTextKeptFromAnEarlierStartGoesWithTheTimeItWasWritten()
{
    const QDateTime written =
        QDateTime::fromMSecsSinceEpoch(QDateTime::currentMSecsSinceEpoch() - 3600 * 1000);
    const Message kept{false, QStringLiteral("Salam"), written, ExtensionSet(), {}, QByteArray(),
                       QDateTime()};
    const auto ids = groupMessageDispatcher->resendMessage(kept);
    QCOMPARE(ids.first, ids.second);
    QCOMPARE(messageSender->sentTexts, texts({"Salam"}));
    QCOMPARE(sentMessages.size(), size_t{1});
    QCOMPARE(sentMessages[0].timestamp, written);
    QVERIFY(outgoingMessages.empty());
    QCOMPARE(messageSender->packets.size(), size_t{1});
    QCOMPARE(messageSender->packets[0].first, size_t{1});
    QCOMPARE(messageSender->packets[0].second,
             Air::WrittenTime::packet(0x0A0B0C0D, written.toMSecsSinceEpoch()));

    const qint64 before = QDateTime::currentMSecsSinceEpoch();
    const Message timeless{false, QStringLiteral("Again"), QDateTime(), ExtensionSet(), {},
                           QByteArray(), QDateTime()};
    groupMessageDispatcher->resendMessage(timeless);
    QCOMPARE(messageSender->sentTexts, texts({"Salam", "Again"}));
    QVERIFY(sentMessages[1].timestamp.toMSecsSinceEpoch() >= before);
    QCOMPARE(messageSender->packets.size(), size_t{1});
}

/**
 * KHANDAQ (MSG-35, rule 2): the caption of a file that waited for the offer of its file more than
 * 10 s says when it was written too, right after it.
 */
void TestGroupMessageDispatcher::aCaptionThatWaitedForItsFileSaysWhenItWasWritten()
{
    qint64 later = 0;
    groupMessageDispatcher->setWallClock(
        [&later] { return QDateTime::currentMSecsSinceEpoch() + later; });
    const QByteArray file = QByteArrayLiteral("file-1");
    groupMessageDispatcher->sendCaption(false, "Our trip", file);
    QVERIFY(messageSender->sentTexts.empty());

    later = 60 * 1000;
    groupMessageDispatcher->fileOffered(file);
    QCOMPARE(messageSender->sentTexts, texts({"Our trip"}));
    QCOMPARE(messageSender->packets.size(), size_t{1});
    QCOMPARE(messageSender->packets[0].first, size_t{1});
    QCOMPARE(messageSender->packets[0].second,
             Air::WrittenTime::packet(0x0A0B0C0D, sentMessages[0].timestamp.toMSecsSinceEpoch()));
}

// Cannot be guiless due to a settings instance in GroupMessageDispatcher
QTEST_GUILESS_MAIN(TestGroupMessageDispatcher)
#include "groupmessagedispatcher_test.moc"
