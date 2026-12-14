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

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"
#include "src/core/core.h"
#include "src/model/air/airgroupcontact.h"

#include <QSignalSpy>
#include <QtTest/QtTest>

#include <algorithm>

#include <tox/tox.h>

#include <cstdint>
#include <functional>
#include <limits>
#include <utility>
#include <vector>

// 0.2.56: toxcore takes a group text while it has confirmed nobody else in the group, and says it
// went. Core hands it over only while the group is not disconnected and has someone else in it
// (Air::groupTakesText); otherwise the text waits (GroupMessageDispatcher). The cores here are
// never started: their groups never find a member.
class TestCoreGroupText : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void aGroupJustMadeIsConnectedButTakesNoText();
    void aGroupConnectingWithNobodyTakesNoText();
    void aTextTooLongFailsWhetherTheGroupTakesTextsOrNot();
    void aGroupThatIsNotThereTakesNoText();
    void aTextRelayedFromTheHistoryIsToldOnce();
    void aRowOfTheHistoryNamesTheMemberWhoServedItFirst();
    void aCopyFromItsAuthorProvesARelayedTextWithoutShowingIt();
    void aPrivateMessageRelayedAsTheHistoryIsDropped();
    void aPrivateMessageGoesOnlyToAKeyInTheGroup();
    void aPrivateMessageOverItsLimitIsRefusedBeforeToxcore();
    void aContactPacketOfNoMemberIsDropped();
    void aContactPacketGoesOnlyToAMemberOnline();
    void aDeliveryReceiptIsToldWithTheKeyOfTheMemberWhoSentIt();
    void aTextRelayedUnderAKeyWeHadIsNoMembersText();
    void aTextRelayedUnderAKeyWeHadIsToldWithItsBytesOnce();
    void aReceiptFromAKeyWeHadCountsForNothing();
    void eachKeyAGroupGivesUsIsNotedOnce();
    void aStartTakesTheKeysTheHistoryKept();
    void aTextOfAnOpenServeTakesTheWindowOfItsSession();
    void theFirstRowOfAServeComingWithItsAnswerIsKept();
    void aPreviewLeavesTheIdOfItsPictureFree();
    void theHistoryOfAGroupThatIsNotPublicComesOnlyFromTheServerOfOurSession();
    void aPrivacyToxcoreCannotReadIsNotPublic();
    void aGroupThatNeverSyncedIsNotPublicForTheHistory();

private:
    ToxCorePtr makeCore(const QByteArray& savedata = QByteArray());

    MockSettings settings;
    MockBootstrapListGenerator nodes;
};

using SendResult = ICoreGroupMessageSender::SendResult;

namespace {
/**
 * KHANDAQ (0.2.63): a text of the history as a member relays it (0x02): the magic, the version,
 * 02, the id (0x0A0B0C0D unless said), the author, the time, a name of 25 bytes and the words.
 */
QByteArray syncText(const QByteArray& author, quint32 time, const QString& words,
                    char version = '\x01', quint32 id = 0x0A0B0C0D)
{
    QByteArray packet = QByteArray::fromHex("667788113435");
    packet.append(version);
    packet.append('\x02');
    for (int shift = 24; shift >= 0; shift -= 8) {
        packet.append(static_cast<char>((id >> shift) & 0xFF));
    }
    packet.append(author);
    for (int shift = 24; shift >= 0; shift -= 8) {
        packet.append(static_cast<char>((time >> shift) & 0xFF));
    }
    packet.append(QByteArray(25, '\0'));
    packet.append(words.toUtf8());
    return packet;
}

/** A Tox ID whose checksum holds: the key, the nospam, then the XOR of the byte pairs. */
QByteArray addressOf(const QByteArray& key)
{
    QByteArray address = key + QByteArray::fromHex("01020304");
    char check[2] = {0, 0};
    for (int i = 0; i < address.size(); ++i) {
        check[i % 2] = static_cast<char>(check[i % 2] ^ address.at(i));
    }
    address.append(check, 2);
    return address;
}

void handContact(Core& core, int group, uint32_t peer, const QByteArray& packet)
{
    core.handleGroupContactPacket(static_cast<uint32_t>(group), peer,
                                  reinterpret_cast<const uint8_t*>(packet.constData()),
                                  static_cast<size_t>(packet.size()));
}

/**
 * KHANDAQ (30.11.2026): a delivery receipt (0x04) from the member toxcore knows by member; by
 * nobody it knows when member is empty.
 */
void handReceipt(Core& core, int group, const QByteArray& packet, const ToxPk& member)
{
    core.handleGroupDeliveryReceipt(static_cast<uint32_t>(group), member,
                                    reinterpret_cast<const uint8_t*>(packet.constData()),
                                    static_cast<size_t>(packet.size()));
}

/** A packet of the history relayed by the member toxcore knows by relayer; by nobody it knows. */
void handText(Core& core, int group, const QByteArray& packet, const ToxPk& relayer = ToxPk())
{
    core.handleSyncedGroupText(static_cast<uint32_t>(group), relayer,
                               reinterpret_cast<const uint8_t*>(packet.constData()),
                               static_cast<size_t>(packet.size()));
}

/** The warnings given while call runs; the test's own handler gets them as well. */
QStringList warningsOf(const std::function<void()>& call)
{
    static QStringList* given = nullptr;
    static QtMessageHandler next = nullptr;
    QStringList warnings;
    given = &warnings;
    next = qInstallMessageHandler(
        [](QtMsgType type, const QMessageLogContext& context, const QString& text) {
            if (type == QtWarningMsg && given) {
                given->append(text);
            }
            if (next) {
                next(type, context, text);
            }
        });
    call();
    qInstallMessageHandler(next);
    given = nullptr;
    return warnings;
}
} // namespace

namespace {
/**
 * KHANDAQ (inbox #74): the group left and joined again by its chat id, as a leave and a join
 * through the dossier do: toxcore lets go of it first (Core::leavePendingGroupsNow), and gives us
 * a new key in it. The number of the group then.
 */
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

ToxCorePtr TestCoreGroupText::makeCore(const QByteArray& savedata)
{
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    return Core::makeToxCore(savedata, settings, nodes, &error);
}

void TestCoreGroupText::initTestCase()
{
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);
}

void TestCoreGroupText::aGroupJustMadeIsConnectedButTakesNoText()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Alone"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    // What toxcore says of it: connected, with its founder alone.
    QCOMPARE(core->getGroupConnection(group), 1);
    QCOMPARE(core->getGroupNumberPeers(group), uint32_t{1});
    QSignalSpy failed(core.get(), &Core::groupSentFailed);

    uint32_t wireId = 1;
    QCOMPARE(core->sendGroupMessage(group, QStringLiteral("Hello"), wireId), SendResult::NotReady);
    QCOMPARE(wireId, uint32_t{0});
    wireId = 1;
    QCOMPARE(core->sendGroupAction(group, QStringLiteral("waves"), wireId), SendResult::NotReady);
    QCOMPARE(wireId, uint32_t{0});
    // Nothing failed: the text waits.
    QCOMPARE(failed.count(), 0);
}

void TestCoreGroupText::aGroupConnectingWithNobodyTakesNoText()
{
    // The founder's group back from the save connects again; until a member reaches it, it takes
    // no text.
    ToxCorePtr founder = makeCore();
    QVERIFY(founder);
    const int founded =
        founder->createGroup(QStringLiteral("Back"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const QByteArray chatId =
        founder->getGroupPersistentId(static_cast<uint32_t>(founded)).getByteArray();
    const QByteArray save = founder->getToxSaveData();
    founder.reset();

    ToxCorePtr core = makeCore(save);
    QVERIFY(core);
    Tox_Err_Group_State_Queries error;
    const uint32_t loaded = tox_group_by_chat_id(
        core->getTox(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
    QCOMPARE(error, TOX_ERR_GROUP_STATE_QUERIES_OK);
    const int group = static_cast<int>(loaded);
    QCOMPARE(core->getGroupConnection(group), 0);
    QCOMPARE(core->getGroupNumberPeers(group), uint32_t{1});

    uint32_t wireId = 1;
    QCOMPARE(core->sendGroupMessage(group, QStringLiteral("Hello"), wireId), SendResult::NotReady);
    QCOMPARE(wireId, uint32_t{0});

    // A group joined by its ID that never synced: the same.
    ToxCorePtr joiner = makeCore();
    QVERIFY(joiner);
    const uint32_t joined = joiner->joinGroupByChatId(chatId);
    QVERIFY(joined != std::numeric_limits<uint32_t>::max());
    QCOMPARE(joiner->getGroupConnection(static_cast<int>(joined)), 0);
    QCOMPARE(joiner->sendGroupMessage(static_cast<int>(joined), QStringLiteral("Hi"), wireId),
             SendResult::NotReady);
}

void TestCoreGroupText::aTextTooLongFailsWhetherTheGroupTakesTextsOrNot()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Long"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    const QString tooLong(static_cast<int>(Core::getMaxGroupMessageSize()) + 1, QLatin1Char('a'));

    uint32_t wireId = 1;
    // It would not go later either, so it does not wait.
    QCOMPARE(core->sendGroupMessage(group, tooLong, wireId), SendResult::Failed);
    QCOMPARE(wireId, uint32_t{0});
}

void TestCoreGroupText::aGroupThatIsNotThereTakesNoText()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    uint32_t wireId = 1;
    QCOMPARE(core->sendGroupMessage(41, QStringLiteral("Hello"), wireId), SendResult::NotReady);
    QCOMPARE(wireId, uint32_t{0});
}

/**
 * KHANDAQ (0.2.63): a text a member relays from the history of a group is told once, with the
 * time its author wrote it: not again, not out of the window of time (and then it keeps out no
 * real one), not of version 2, not naming us, and not for a group that is not there.
 */
/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 1, version 2.1): before a row of the
 * history is told, the member whose serve brought it is, so that only that member's relayed end
 * names it.
 */
void TestCoreGroupText::aRowOfTheHistoryNamesTheMemberWhoServedItFirst()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("History"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QStringList told;
    connect(core.get(), &Core::groupServedRow,
            [&told](int, const ToxPk& author, uint32_t messageId, const QByteArray& fileId,
                    const ToxPk& server) {
                told.append(QStringLiteral("served %1 %2 %3 %4")
                                .arg(author.toString().left(4))
                                .arg(messageId, 8, 16, QLatin1Char('0'))
                                .arg(fileId.isEmpty() ? QStringLiteral("text")
                                                      : QStringLiteral("file"))
                                .arg(server.toString().left(4)));
            });
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&told](int, const ToxPk&, const QString& message) { told.append(message); });

    const QByteArray maryam(ToxPk::size, 'm');
    const ToxPk server(QByteArray(ToxPk::size, 's'));
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    handText(*core, group, syncText(maryam, now, QStringLiteral("Salam")), server);
    QCOMPARE(told, (QStringList{QStringLiteral("served 6D6D 0a0b0c0d text 7373"),
                                QStringLiteral("Salam")}));
    // A copy already told is no row: nobody is named for it.
    handText(*core, group, syncText(maryam, now, QStringLiteral("Salam")), server);
    QCOMPARE(told.size(), 2);
}

void TestCoreGroupText::aTextRelayedFromTheHistoryIsToldOnce()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("History"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    struct Told
    {
        int group;
        ToxPk author;
        QString text;
        uint32_t id;
        QDateTime sentAt;
    };
    std::vector<Told> told;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&told](int groupnumber, const ToxPk& author, const QString& message,
                    uint32_t messageId, const QDateTime& sentAt) {
                told.push_back({groupnumber, author, message, messageId, sentAt});
            });

    const QByteArray maryam(ToxPk::size, 'm');
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    handText(*core, group, syncText(maryam, now, QStringLiteral("Salam")));
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(told[0].group, group);
    QCOMPARE(told[0].author, ToxPk(maryam));
    QCOMPARE(told[0].text, QStringLiteral("Salam"));
    QCOMPARE(told[0].id, uint32_t{0x0A0B0C0D});
    // The milliseconds are the last three digits of the id (Air::syncedTextTimeMs).
    QCOMPARE(told[0].sentAt.toMSecsSinceEpoch(), qint64{now} * 1000 + 0x0A0B0C0D % 1000);

    handText(*core, group, syncText(maryam, now, QStringLiteral("Salam")));
    QCOMPARE(told.size(), size_t{1});

    handText(*core, group, syncText(maryam, now - 200 * 60 - 60, QStringLiteral("Later")));
    QCOMPARE(told.size(), size_t{1});
    handText(*core, group, syncText(maryam, now, QStringLiteral("Later")));
    QCOMPARE(told.size(), size_t{2});

    const QByteArray groupSelf = core->getGroupSelfPublicKey(group).getByteArray();
    const QByteArray profileSelf = core->getSelfPublicKey().getByteArray();
    handText(*core, group, syncText(maryam, now, QStringLiteral("Signed"), '\x02'));
    handText(*core, group, syncText(groupSelf, now, QStringLiteral("Ours")));
    handText(*core, group, syncText(profileSelf, now, QStringLiteral("Ours too")));
    handText(*core, group + 1, syncText(maryam, now, QStringLiteral("Nowhere")));
    QCOMPARE(told.size(), size_t{2});
}

/**
 * KHANDAQ (K-01, 29.11.2026, inbox #72): a text relayed by another member is told with its author
 * unproved, one relayed by its author with the author proved, as on Android (syncerIsAuthor). The
 * author's own copy of the first, live or relayed by them, proves it (groupSyncedTextProved): it is
 * told neither as a live text nor as a relayed one, so it shows once and alerts nobody. Matched by
 * author, id and words, never by time. KHANDAQ (K-01, 30.11.2026): the proof says whether the copy
 * came live, the only one confirmed to the author (GroupMessageDispatcher::onSyncedTextProved).
 */
void TestCoreGroupText::aCopyFromItsAuthorProvesARelayedTextWithoutShowingIt()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Proof"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    struct Told
    {
        ToxPk author;
        QString text;
        uint32_t id;
        bool authorProved;
    };
    std::vector<Told> relayed;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&relayed](int, const ToxPk& author, const QString& message, uint32_t messageId,
                       const QDateTime&, bool authorProved) {
                relayed.push_back({author, message, messageId, authorProved});
            });
    std::vector<Told> proved;
    std::vector<bool> provedLive;
    connect(core.get(), &Core::groupSyncedTextProved,
            [&proved, &provedLive, group](int groupnumber, const ToxPk& author,
                                          const QString& message, uint32_t messageId, bool cameLive) {
                QCOMPARE(groupnumber, group);
                proved.push_back({author, message, messageId, true});
                provedLive.push_back(cameLive);
            });
    std::vector<Told> live;
    connect(core.get(), &Core::groupMessageReceived,
            [&live](int, const ToxPk& author, const QString& message, bool, uint32_t messageId) {
                live.push_back({author, message, messageId, true});
            });
    const ToxPk maryam(QByteArray(ToxPk::size, 'm'));
    const ToxPk amina(QByteArray(ToxPk::size, 'a'));
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    const auto liveText = [&core, group](const ToxPk& author, const QString& words, uint32_t id) {
        core->handleGroupText(static_cast<uint32_t>(group), author, words, false, id);
    };

    // Amina relays a text that names Maryam: told, nothing proved.
    handText(*core, group, syncText(maryam.getByteArray(), now, QStringLiteral("Salam")), amina);
    QCOMPARE(relayed.size(), size_t{1});
    QCOMPARE(relayed[0].author, maryam);
    QVERIFY(!relayed[0].authorProved);
    // Another copy that does not come from Maryam proves nothing, and is not told again.
    handText(*core, group, syncText(maryam.getByteArray(), now, QStringLiteral("Salam")));
    QCOMPARE(relayed.size(), size_t{1});
    QVERIFY(proved.empty());
    // Maryam's own copy, live: the entry takes her name; no second one, no alert.
    liveText(maryam, QStringLiteral("Salam"), 0x0A0B0C0D);
    QCOMPARE(proved.size(), size_t{1});
    QCOMPARE(proved[0].author, maryam);
    QCOMPARE(proved[0].text, QStringLiteral("Salam"));
    QCOMPARE(proved[0].id, uint32_t{0x0A0B0C0D});
    QCOMPARE(provedLive, std::vector<bool>{true});
    QVERIFY(live.empty());
    // Once proved, a copy from anyone, from her too, does nothing.
    liveText(maryam, QStringLiteral("Salam"), 0x0A0B0C0D);
    handText(*core, group, syncText(maryam.getByteArray(), now, QStringLiteral("Salam")), maryam);
    QCOMPARE(proved.size(), size_t{1});
    QCOMPARE(relayed.size(), size_t{1});
    QVERIFY(live.empty());

    // Relayed by Maryam herself: told with her name; her live copy then adds nothing.
    handText(*core, group,
             syncText(maryam.getByteArray(), now, QStringLiteral("Her own"), '\x01', 0x0A0B0C0E),
             maryam);
    QCOMPARE(relayed.size(), size_t{2});
    QVERIFY(relayed[1].authorProved);
    liveText(maryam, QStringLiteral("Her own"), 0x0A0B0C0E);
    QVERIFY(live.empty());
    QCOMPARE(proved.size(), size_t{1});

    // Relayed by Amina, then by Maryam: her relayed copy proves it as well.
    const QByteArray twice =
        syncText(maryam.getByteArray(), now, QStringLiteral("Relayed twice"), '\x01', 0x0A0B0C0F);
    handText(*core, group, twice, amina);
    handText(*core, group, twice, maryam);
    QCOMPARE(relayed.size(), size_t{3});
    QVERIFY(!relayed[2].authorProved);
    QCOMPARE(proved.size(), size_t{2});
    QCOMPARE(proved[1].text, QStringLiteral("Relayed twice"));
    QCOMPARE(proved[1].id, uint32_t{0x0A0B0C0F});
    QCOMPARE(provedLive, (std::vector<bool>{true, false}));

    // By id and words: her live text with those words and another id, or that id and other words,
    // is a text of its own; so is Amina's with that id and those words.
    handText(*core, group,
             syncText(maryam.getByteArray(), now, QStringLiteral("Unproved"), '\x01', 0x0A0B0C10),
             amina);
    QCOMPARE(relayed.size(), size_t{4});
    liveText(maryam, QStringLiteral("Unproved"), 0x0A0B0C11);
    liveText(maryam, QStringLiteral("Unproved!"), 0x0A0B0C10);
    liveText(amina, QStringLiteral("Unproved"), 0x0A0B0C10);
    QCOMPARE(live.size(), size_t{3});
    QCOMPARE(proved.size(), size_t{2});
}

/**
 * KHANDAQ (29.11.2026, P0): a private message a member sent us, relayed to us as the history of the
 * group by a client that lost its private mark, is not told: shown, its Reply and Quote sent the
 * private words to every member. The same words from another member, and the member's other
 * words, are.
 */
void TestCoreGroupText::aPrivateMessageRelayedAsTheHistoryIsDropped()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Private"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    std::vector<std::pair<ToxPk, QString>> told;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&told](int, const ToxPk& author, const QString& message, uint32_t, const QDateTime&) {
                told.emplace_back(author, message);
            });
    const QByteArray chatId = core->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    const QByteArray maryam(ToxPk::size, 'm');
    const QByteArray amina(ToxPk::size, 'a');
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());

    core->notePrivateGroupText(chatId, ToxPk(maryam), QStringLiteral("Only for you"));
    handText(*core, group, syncText(maryam, now, QStringLiteral("Only for you")));
    QCOMPARE(told.size(), size_t{0});

    handText(*core, group, syncText(maryam, now, QStringLiteral("Salam")));
    handText(*core, group, syncText(amina, now, QStringLiteral("Only for you")));
    QCOMPARE(told.size(), size_t{2});
    QCOMPARE(told[0].first, ToxPk(maryam));
    QCOMPARE(told[0].second, QStringLiteral("Salam"));
    QCOMPARE(told[1].first, ToxPk(amina));
    QCOMPARE(told[1].second, QStringLiteral("Only for you"));

    // A chat id that is none keeps nothing.
    core->notePrivateGroupText(chatId.left(8), ToxPk(maryam), QStringLiteral("Later"));
    handText(*core, group, syncText(maryam, now, QStringLiteral("Later")));
    QCOMPARE(told.size(), size_t{3});
}

/**
 * KHANDAQ (29.11.2026, P0): a private message goes to the key it is written to, whose number Core
 * finds itself right before the send; to nobody when no member of the group has that key now.
 */
void TestCoreGroupText::aPrivateMessageGoesOnlyToAKeyInTheGroup()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Private"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    QVERIFY(!core->sendGroupPrivateMessage(group, ToxPk(QByteArray(ToxPk::size, 'm')),
                                           QStringLiteral("Only for you")));
    QVERIFY(!core->sendGroupPrivateMessage(group, ToxPk(), QStringLiteral("Only for you")));
    QVERIFY(!core->sendGroupPrivateMessage(group + 1, ToxPk(QByteArray(ToxPk::size, 'm')),
                                           QStringLiteral("Only for you")));
}

/**
 * KHANDAQ (30.11.2026): a private message holds 1371 bytes, one less than a group message. Every
 * released toxcore counts the byte of its type too when one arrives (handle_gc_private_message) and
 * refuses 1 + 1372: such a message is never taken, and its sender drops the member about a minute
 * later. Core refuses one over 1371 for its length, before it looks for the member; one of 1371
 * goes on to that, and finds nobody here (the cores are never started), so neither is sent.
 */
void TestCoreGroupText::aPrivateMessageOverItsLimitIsRefusedBeforeToxcore()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Private"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    const ToxPk member(QByteArray(ToxPk::size, 'm'));
    // Bytes of UTF-8, not letters: 685 Cyrillic letters and a full stop are 1371 bytes.
    const QString fits = QString(685, QChar(0x0436)) + QLatin1Char('.');
    const QString over = QString(686, QChar(0x0436));
    QCOMPARE(fits.toUtf8().size(), 1371);
    QCOMPARE(over.toUtf8().size(), 1372);

    bool sent = true;
    const QStringList fitting =
        warningsOf([&] { sent = core->sendGroupPrivateMessage(group, member, fits); });
    QVERIFY(!sent);
    // Its length let it on: Core looked for the member, who is not there.
    QVERIFY(fitting.join(QLatin1Char('\n'))
                .contains(QStringLiteral("the member is not in the group now")));

    sent = true;
    const QStringList refused =
        warningsOf([&] { sent = core->sendGroupPrivateMessage(group, member, over); });
    QVERIFY(!sent);
    // Refused for its length alone: no member was looked for.
    QCOMPARE(refused.size(), 1);
    QVERIFY(refused.first().contains(QStringLiteral("1372 bytes, over the limit of 1371")));

    // A message to the whole group still holds 1372 bytes: it waits for a member, not refused.
    uint32_t wireId = 1;
    QCOMPARE(core->sendGroupMessage(group, QString(1372, QLatin1Char('a')), wireId),
             SendResult::NotReady);
}

/**
 * KHANDAQ (26.11.2026): an offer or an accept of a member to contacts is told only when toxcore
 * names a member who sent it. Ours, one of a member who is not there, of a group that is not
 * there, or one not of 54 bytes is dropped. (A member who sends one needs a second node: the
 * cores here are never started.)
 */
void TestCoreGroupText::aContactPacketOfNoMemberIsDropped()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Contacts"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    QSignalSpy told(core.get(), &Core::groupContactPacketReceived);

    const QByteArray nonce = QByteArray::fromHex("0102030405060708");
    const QByteArray offer = Air::groupContactPacket(Air::GroupContactPacket::Kind::Offer,
                                                     addressOf(QByteArray(ToxPk::size, 'm')), nonce);
    const QByteArray accept = Air::groupContactPacket(
        Air::GroupContactPacket::Kind::Accept, addressOf(QByteArray(ToxPk::size, 'm')), nonce);
    QCOMPARE(offer.size(), 54);

    // Our own number in the group: a packet of ours is never news.
    const uint32_t self = core->getGroupSelfPeerId(group);
    handContact(*core, group, self, offer);
    handContact(*core, group, self, accept);
    // Nobody has these numbers, and no group that one.
    handContact(*core, group, 4242, offer);
    handContact(*core, group, 4242, accept);
    handContact(*core, group + 1, self, offer);
    // Not 54 bytes.
    handContact(*core, group, self, offer.left(53));
    handContact(*core, group, self, offer + '\0');
    QCOMPARE(told.count(), 0);
}

void TestCoreGroupText::aContactPacketGoesOnlyToAMemberOnline()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Contacts"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    const QByteArray nonce = QByteArray::fromHex("0102030405060708");
    using Result = Core::ContactPacketResult;
    // A key nobody has in the group: the member is not there, and nothing goes.
    QCOMPARE(core->sendGroupContactPacket(group, ToxPk(QByteArray(ToxPk::size, 'm')), false, nonce),
             Result::Offline);
    QCOMPARE(core->sendGroupContactPacket(group, ToxPk(QByteArray(ToxPk::size, 'm')), true, nonce),
             Result::Offline);
    // No key, or a nonce that is not 8 bytes, sends nothing either.
    QCOMPARE(core->sendGroupContactPacket(group, ToxPk(), false, nonce), Result::Failed);
    QCOMPARE(core->sendGroupContactPacket(group, core->getGroupSelfPublicKey(group), false,
                                          nonce.left(4)),
             Result::Failed);
}

/**
 * KHANDAQ (30.11.2026): a member tells us a text of ours came (a delivery receipt, 0x04): told
 * with the key toxcore knows the member by, which onGroupCustomPrivatePacket reads while the peer
 * number is still theirs, and the id. Nothing for a receipt of another shape, from a member
 * toxcore does not know, from either of our keys, or for a group that is not there.
 */
void TestCoreGroupText::aDeliveryReceiptIsToldWithTheKeyOfTheMemberWhoSentIt()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Receipts"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    struct Told
    {
        int group;
        ToxPk member;
        uint32_t id;
    };
    std::vector<Told> told;
    connect(core.get(), &Core::groupDeliveryReceiptReceived,
            [&told](int groupnumber, const ToxPk& member, uint32_t messageId) {
                told.push_back({groupnumber, member, messageId});
            });
    const ToxPk maryam(QByteArray(ToxPk::size, 'm'));
    const QByteArray receipt = QByteArray::fromHex("667788113435010401020304");

    handReceipt(*core, group, receipt, maryam);
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(told[0].group, group);
    QCOMPARE(told[0].member, maryam);
    QCOMPARE(told[0].id, uint32_t{0x01020304});

    handReceipt(*core, group, receipt + QByteArray(1, '\0'), maryam);
    handReceipt(*core, group, QByteArray::fromHex("667788113435010400000000"), maryam);
    handReceipt(*core, group, receipt, ToxPk());
    handReceipt(*core, group, receipt, core->getGroupSelfPublicKey(group));
    handReceipt(*core, group, receipt, core->getSelfPublicKey());
    handReceipt(*core, group + 1, receipt, maryam);
    QCOMPARE(told.size(), size_t{1});
}

/**
 * KHANDAQ (inbox #74): after a leave and a join again, NGC knows us by a new key, and the members
 * relay our old texts under the one we had. Such a text is never told as a member's text (it
 * showed under a stranger, "not in the group now"), relayed by anyone; nor is one under the key we
 * have now (B6). A text of another member is told as before (B5).
 */
void TestCoreGroupText::aTextRelayedUnderAKeyWeHadIsNoMembersText()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int founded = core->createGroup(QStringLiteral("Again"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const ToxPk oldKey = core->getGroupSelfPublicKey(founded);
    QVERIFY(!oldKey.isEmpty());
    const int group = joinedAgain(*core, founded);
    QVERIFY(group >= 0);
    const ToxPk newKey = core->getGroupSelfPublicKey(group);
    QVERIFY(!newKey.isEmpty());
    QVERIFY(newKey != oldKey);
    std::vector<std::pair<ToxPk, QString>> members;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&members](int, const ToxPk& author, const QString& message) {
                members.emplace_back(author, message);
            });

    const ToxPk maryam(QByteArray(ToxPk::size, 'm'));
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    // KHANDAQ (12.12.2026, rule 38): the group joined again has not synced here, so it is not
    // public: its history comes from the server of our session alone, Maryam's.
    core->openHistorySession(group, maryam, 61, static_cast<qint64>(now) - 3600);
    handText(*core, group, syncText(oldKey.getByteArray(), now, QStringLiteral("Test")), maryam);
    handText(*core, group,
             syncText(oldKey.getByteArray(), now, QStringLiteral("Forged"), '\x01', 0x0A0B0C0E));
    handText(*core, group,
             syncText(oldKey.getByteArray(), now, QStringLiteral("By itself"), '\x01', 0x0A0B0C0F),
             oldKey);
    handText(*core, group, syncText(newKey.getByteArray(), now, QStringLiteral("Now")), maryam);
    QVERIFY(members.empty());

    handText(*core, group,
             syncText(maryam.getByteArray(), now, QStringLiteral("Hers"), '\x01', 0x0A0B0C10),
             maryam);
    QCOMPARE(members.size(), size_t{1});
    QCOMPARE(members[0].first, maryam);
    QCOMPARE(members[0].second, QStringLiteral("Hers"));
}

/**
 * KHANDAQ (inbox #74): such a text is told as one under a key we had (groupSyncedOwnTextReceived)
 * with the bytes the packet carried, the id and the time it names, for the ledger of what we sent
 * to tell whether it is ours; once, whoever relays it again, and only within the window of time.
 */
void TestCoreGroupText::aTextRelayedUnderAKeyWeHadIsToldWithItsBytesOnce()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int founded = core->createGroup(QStringLiteral("Again"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const ToxPk oldKey = core->getGroupSelfPublicKey(founded);
    const int group = joinedAgain(*core, founded);
    QVERIFY(group >= 0);
    QCOMPARE(core->getGroupPreviousSelfKeys(group), QVector<ToxPk>{oldKey});
    QVERIFY(core->isGroupPreviousSelfKey(group, oldKey));
    QVERIFY(!core->isGroupPreviousSelfKey(group, core->getGroupSelfPublicKey(group)));
    QVERIFY(!core->isGroupPreviousSelfKey(group, ToxPk(QByteArray(ToxPk::size, 'm'))));
    QVERIFY(core->getGroupPreviousSelfKeys(group + 1).isEmpty());
    struct Told
    {
        int group;
        ToxPk author;
        QString text;
        QByteArray words;
        uint32_t id;
        QDateTime sentAt;
    };
    std::vector<Told> told;
    connect(core.get(), &Core::groupSyncedOwnTextReceived,
            [&told](int groupnumber, const ToxPk& author, const QString& message,
                    const QByteArray& words, uint32_t messageId, const QDateTime& sentAt) {
                told.push_back({groupnumber, author, message, words, messageId, sentAt});
            });

    const ToxPk maryam(QByteArray(ToxPk::size, 'm'));
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    // KHANDAQ (12.12.2026, rule 38): as above, from the server of our session alone.
    core->openHistorySession(group, maryam, 62, static_cast<qint64>(now) - 3600);
    const QString words = QStringLiteral("Test \U0001F600 \u0441\u043B\u043E\u0432\u043E");
    const QByteArray packet = syncText(oldKey.getByteArray(), now, words);
    handText(*core, group, packet, maryam);
    QCOMPARE(told.size(), size_t{1});
    QCOMPARE(told[0].group, group);
    QCOMPARE(told[0].author, oldKey);
    QCOMPARE(told[0].text, words);
    QCOMPARE(told[0].words, words.toUtf8());
    QCOMPARE(told[0].id, uint32_t{0x0A0B0C0D});
    QCOMPARE(told[0].sentAt.toMSecsSinceEpoch(), qint64{now} * 1000 + 0x0A0B0C0D % 1000);

    handText(*core, group, packet, maryam);
    handText(*core, group, packet, ToxPk(QByteArray(ToxPk::size, 'y')));
    handText(*core, group, packet);
    handText(*core, group,
             syncText(oldKey.getByteArray(), now - 200 * 60 - 60, QStringLiteral("Too old"), '\x01',
                      0x0A0B0C0E),
             maryam);
    QCOMPARE(told.size(), size_t{1});
    // Other words under the same id are another text: the ledger tells which is ours.
    handText(*core, group, syncText(oldKey.getByteArray(), now, QStringLiteral("Other")), maryam);
    QCOMPARE(told.size(), size_t{2});
    QCOMPARE(told[1].words, QByteArray("Other"));
}

/**
 * KHANDAQ (inbox #74): a delivery receipt from a key we had in the group is ours, as one from the
 * key we have now: nobody to show in "who got it". A member's is told as before.
 */
void TestCoreGroupText::aReceiptFromAKeyWeHadCountsForNothing()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int founded =
        core->createGroup(QStringLiteral("Receipts"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const ToxPk oldKey = core->getGroupSelfPublicKey(founded);
    const int group = joinedAgain(*core, founded);
    QVERIFY(group >= 0);
    std::vector<ToxPk> told;
    connect(core.get(), &Core::groupDeliveryReceiptReceived,
            [&told](int, const ToxPk& member, uint32_t) { told.push_back(member); });
    const QByteArray receipt = QByteArray::fromHex("667788113435010401020304");

    handReceipt(*core, group, receipt, oldKey);
    QVERIFY(told.empty());
    const ToxPk maryam(QByteArray(ToxPk::size, 'm'));
    handReceipt(*core, group, receipt, maryam);
    QCOMPARE(told, std::vector<ToxPk>{maryam});
}

/**
 * KHANDAQ (inbox #74, spec D1): the key toxcore gives us in a group is told once (ownGroupKeyNoted)
 * by the chat id of the group: at the create, the first of the group; at a join again, a new one;
 * at a join of a group founded elsewhere, the first of that group.
 */
void TestCoreGroupText::eachKeyAGroupGivesUsIsNotedOnce()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    struct Noted
    {
        QByteArray chatId;
        ToxPk key;
        bool first;
    };
    std::vector<Noted> noted;
    connect(core.get(), &Core::ownGroupKeyNoted,
            [&noted](const QByteArray& chatId, const ToxPk& key, bool firstOfGroup) {
                noted.push_back({chatId, key, firstOfGroup});
            });

    const int founded = core->createGroup(QStringLiteral("Keys"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const QByteArray chatId = core->getGroupPersistentId(founded).getByteArray();
    QCOMPARE(noted.size(), size_t{1});
    QCOMPARE(noted[0].chatId, chatId);
    QCOMPARE(noted[0].key, core->getGroupSelfPublicKey(founded));
    QVERIFY(noted[0].first);
    const ToxPk oldKey = noted[0].key;

    const int group = joinedAgain(*core, founded);
    QVERIFY(group >= 0);
    QCOMPARE(noted.size(), size_t{2});
    QCOMPARE(noted[1].chatId, chatId);
    QCOMPARE(noted[1].key, core->getGroupSelfPublicKey(group));
    QVERIFY(noted[1].key != oldKey);
    QVERIFY(!noted[1].first);
    // Joined while we are in it: the key we have, told already.
    core->joinGroupByChatId(chatId);
    QCOMPARE(noted.size(), size_t{2});

    ToxCorePtr founder = makeCore();
    QVERIFY(founder);
    const int elsewhere =
        founder->createGroup(QStringLiteral("Elsewhere"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(elsewhere >= 0);
    const QByteArray otherChatId = founder->getGroupPersistentId(elsewhere).getByteArray();
    const uint32_t joined = core->joinGroupByChatId(otherChatId);
    QVERIFY(joined != std::numeric_limits<uint32_t>::max());
    QCOMPARE(noted.size(), size_t{3});
    QCOMPARE(noted[2].chatId, otherChatId);
    QCOMPARE(noted[2].key, core->getGroupSelfPublicKey(static_cast<int>(joined)));
    QVERIFY(noted[2].first);
}

/**
 * KHANDAQ (inbox #74, spec D1): the keys the history kept come first, the oldest first; a start
 * joins the groups the profile keeps to join again before the history is read, and the keys
 * those joins gave are told back for the history to keep.
 */
void TestCoreGroupText::aStartTakesTheKeysTheHistoryKept()
{
    ToxCorePtr founder = makeCore();
    QVERIFY(founder);
    const int founded =
        founder->createGroup(QStringLiteral("Kept"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(founded >= 0);
    const QByteArray chatId = founder->getGroupPersistentId(founded).getByteArray();
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QVERIFY(core->joinGroupByChatId(chatId) != std::numeric_limits<uint32_t>::max());
    const QString stored = core->getUnsyncedGroupJoins();
    const QByteArray save = core->getToxSaveData();
    core.reset();

    ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    next->rejoinStoredGroups(stored);
    int group = -1;
    for (int number = 0; number < 4 && group < 0; ++number) {
        if (next->getGroupPersistentId(static_cast<uint32_t>(number)).getByteArray() == chatId) {
            group = number;
        }
    }
    QVERIFY(group >= 0);
    const ToxPk now = next->getGroupSelfPublicKey(group);
    QVERIFY(!now.isEmpty());
    const QByteArray older(ToxPk::size, 'o');
    const QByteArray old(ToxPk::size, 'p');
    QHash<QByteArray, QVector<QByteArray>> kept;
    kept.insert(chatId, {older, old});

    const QHash<QByteArray, QVector<QByteArray>> notKept = next->restoreOwnGroupKeys(kept);
    QCOMPARE(notKept.size(), 1);
    QCOMPARE(notKept.value(chatId), QVector<QByteArray>{now.getByteArray()});
    QCOMPARE(next->getGroupPreviousSelfKeys(group), (QVector<ToxPk>{ToxPk(older), ToxPk(old)}));
    QVERIFY(next->isGroupPreviousSelfKey(group, ToxPk(old)));
    QVERIFY(!next->isGroupPreviousSelfKey(group, now));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): while a serve of the history for new members is open, a text
 * its server relays is taken from the session's since - 300 s on, not only of the last 200
 * minutes, and counted for the session; from anyone else, or once the serve is over, today's
 * window holds (docs/DESIGN-history-new-members.md rule 27).
 */
void TestCoreGroupText::aTextOfAnOpenServeTakesTheWindowOfItsSession()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Serve"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QStringList told;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&told](int, const ToxPk&, const QString& message) { told.append(message); });
    QVector<quint32> taken;
    connect(core.get(), &Core::historySessionRowTaken,
            [&taken](int, quint32 session) { taken.append(session); });

    const QByteArray maryam(ToxPk::size, 'm');
    const ToxPk server(QByteArray(ToxPk::size, 's'));
    const ToxPk other(QByteArray(ToxPk::size, 'o'));
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    const quint32 threeDays = now - 3 * 24 * 3600;
    const qint64 since = static_cast<qint64>(now) - 7 * 24 * 3600;

    // No serve open: three days old is too old, as today.
    handText(*core, group, syncText(maryam, threeDays, QStringLiteral("Before"), '\x01', 1),
             server);
    QVERIFY(told.isEmpty());

    core->openHistorySession(group, server, 42, since);
    handText(*core, group, syncText(maryam, threeDays, QStringLiteral("Old"), '\x01', 2), server);
    QCOMPARE(told, QStringList{QStringLiteral("Old")});
    QCOMPARE(taken, QVector<quint32>{42});
    // From another member than the server: today's window.
    handText(*core, group, syncText(maryam, threeDays, QStringLiteral("Other"), '\x01', 3), other);
    // Before since - 300 s: dropped.
    handText(*core, group,
             syncText(maryam, static_cast<quint32>(since - 301), QStringLiteral("Earlier"),
                      '\x01', 4),
             server);
    QCOMPARE(told.size(), 1);
    // A text of now from the server counts for the session as well.
    handText(*core, group, syncText(maryam, now, QStringLiteral("Now"), '\x01', 5), server);
    QCOMPARE(told.size(), 2);
    QCOMPARE(taken.size(), 2);

    core->closeHistorySession(group, 42);
    handText(*core, group, syncText(maryam, threeDays, QStringLiteral("After"), '\x01', 6), server);
    QCOMPARE(told.size(), 2);
    QCOMPARE(taken.size(), 2);
}

/**
 * KHANDAQ (05.12.2026, live check of #713): the server sends its first row right after its answer
 * (02 61), and toxcore may hand both over in one iteration, before the service on the thread of
 * the window has read the answer and opened the serve. The node opens it itself as the answer to
 * the request it sent comes, so that row is the session's: one of three days ago, which only the
 * serve carries (it is past today's 200 minutes), is kept and counted. An answer that does not
 * serve opens nothing, and the service's own open keeps the session the node opened.
 */
void TestCoreGroupText::theFirstRowOfAServeComingWithItsAnswerIsKept()
{
    namespace NMH = Air::NewMemberHistory;
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Serve"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QStringList told;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&told](int, const ToxPk&, const QString& message) { told.append(message); });
    QVector<quint32> taken;
    connect(core.get(), &Core::historySessionRowTaken,
            [&taken](int, quint32 session) { taken.append(session); });

    const QByteArray maryam(ToxPk::size, 'm');
    const ToxPk server(QByteArray(ToxPk::size, 's'));
    const ToxPk busy(QByteArray(ToxPk::size, 'b'));
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    const quint32 threeDays = now - 3 * 24 * 3600;
    const qint64 since = static_cast<qint64>(now) - NMH::windowSeconds;
    QVERIFY(!Air::syncTimeAccepted(threeDays, now));

    // A member asked answers busy: the row it relays next is left to today's window.
    core->noteHistoryPacketSent(group, busy, NMH::request(76, since, 0, NMH::mostRows, 0));
    core->takeNewMemberHistoryPacket(group, busy, NMH::answer(76, NMH::verdictBusy, 0, 0, 0),
                                     false);
    handText(*core, group, syncText(maryam, threeDays, QStringLiteral("Busy"), '\x01', 1), busy);
    QVERIFY(told.isEmpty());

    // The next one serves: its answer and its first row in one iteration.
    core->noteHistoryPacketSent(group, server, NMH::request(77, since, 0, NMH::mostRows, 0));
    core->takeNewMemberHistoryPacket(
        group, server, NMH::answer(77, NMH::verdictServing, since, 2, 100), false);
    handText(*core, group, syncText(maryam, threeDays, QStringLiteral("Oldest"), '\x01', 2),
             server);
    QCOMPARE(told, QStringList{QStringLiteral("Oldest")});
    QCOMPARE(taken, QVector<quint32>{77});

    // The service reads the answer and opens the serve: the one open stays, the rows go on.
    core->openHistorySession(group, server, 77, since);
    handText(*core, group, syncText(maryam, threeDays + 60, QStringLiteral("Next"), '\x01', 3),
             server);
    QCOMPARE(told.size(), 2);
    QCOMPARE(taken, (QVector<quint32>{77, 77}));

    core->closeHistorySession(group, 77);
    handText(*core, group, syncText(maryam, threeDays, QStringLiteral("After"), '\x01', 4),
             server);
    QCOMPARE(told.size(), 2);
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): a file a serve put together goes on as a file of the history,
 * with the time on its row; a preview leaves the id of its picture free for the picture itself
 * (rule 31), a voice note takes its id as any file that came, and none is ours. KHANDAQ
 * (05.12.2026, K-01): it names its author only when the server of the serve is that author.
 */
void TestCoreGroupText::aPreviewLeavesTheIdOfItsPictureFree()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QVector<bool> relayed;
    QVector<QDateTime> times;
    QVector<bool> proved;
    connect(core.get(), &Core::groupFileReceived,
            [&relayed, &times, &proved](int, ToxPk, const QString&, const QByteArray&,
                                        const QDateTime& time, bool wasSynced, const QByteArray&,
                                        bool authorProved) {
                relayed.append(wasSynced);
                times.append(time);
                proved.append(authorProved);
            });
    const ToxPk author(QByteArray(ToxPk::size, 'a'));
    const QDateTime when = QDateTime::currentDateTime().addDays(-2);
    const QByteArray picture(32, '\x51');
    const QByteArray voice(32, '\x52');

    QVERIFY(core->deliverHistoryFile(group, author, QStringLiteral("a.jpg"), QByteArray(10, 'j'),
                                     when, picture, true));
    QVERIFY(core->deliverHistoryFile(group, author, QStringLiteral("a.jpg"), QByteArray(10, 'j'),
                                     when, picture, true));
    QVERIFY(core->deliverHistoryFile(group, author, QStringLiteral("v.file.m4a"),
                                     QByteArray(10, 'v'), when, voice, false));
    QVERIFY(!core->deliverHistoryFile(group, author, QStringLiteral("v.file.m4a"),
                                      QByteArray(10, 'v'), when, voice, false));
    // Nobody's, ours, or of no group: not taken.
    QVERIFY(!core->deliverHistoryFile(group, ToxPk(), QStringLiteral("x.jpg"), QByteArray(1, 'x'),
                                      when, QByteArray(32, '\x53'), true));
    QVERIFY(!core->deliverHistoryFile(group, core->getGroupSelfPublicKey(group),
                                      QStringLiteral("x.jpg"), QByteArray(1, 'x'), when,
                                      QByteArray(32, '\x54'), true));
    QVERIFY(!core->deliverHistoryFile(group + 1, author, QStringLiteral("x.jpg"),
                                      QByteArray(1, 'x'), when, QByteArray(32, '\x55'), true));
    QCOMPARE(relayed, (QVector<bool>{true, true, true}));
    // Each at the time on its row, where its entry stands (ToxFile::relayedTime).
    QCOMPARE(times, (QVector<QDateTime>{when, when, when}));
    // KHANDAQ (05.12.2026, K-01): no serve is open here, so nobody proved their author.
    QCOMPARE(proved, (QVector<bool>{false, false, false}));

    // The server of an open serve relays a file: it names its author only when it is that author.
    const ToxPk other(QByteArray(ToxPk::size, 'o'));
    core->openHistorySession(group, author, 43, QDateTime::currentSecsSinceEpoch() - 3600);
    QVERIFY(core->deliverHistoryFile(group, author, QStringLiteral("own.jpg"), QByteArray(10, 'k'),
                                     when, QByteArray(32, '\x56'), true));
    QVERIFY(core->deliverHistoryFile(group, other, QStringLiteral("hers.jpg"),
                                     QByteArray(10, 'h'), when, QByteArray(32, '\x57'), true));
    core->closeHistorySession(group, 43);
    QCOMPARE(proved, (QVector<bool>{false, false, false, true, false}));
}

/**
 * KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): the history of the last 130
 * minutes comes in a public group only. In a private group a text a member relays (01 02) is
 * dropped without a word, our own old key's too; only the server of the serve we opened, which
 * serves a private group its founder made Visible (rule 14), is heard, and only while the session
 * is open. The same texts in a public group are told.
 */
void TestCoreGroupText::theHistoryOfAGroupThatIsNotPublicComesOnlyFromTheServerOfOurSession()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int closed = core->createGroup(QStringLiteral("Family"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    const int open = core->createGroup(QStringLiteral("Open"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(closed >= 0);
    QVERIFY(open >= 0);
    QStringList told;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&told](int, const ToxPk&, const QString& message) { told.append(message); });
    const QByteArray maryam(ToxPk::size, 'm');
    const ToxPk relayer(QByteArray(ToxPk::size, 'r'));
    const ToxPk server(QByteArray(ToxPk::size, 's'));
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());

    handText(*core, closed, syncText(maryam, now, QStringLiteral("Private"), '\x01', 1), relayer);
    handText(*core, closed, syncText(maryam, now, QStringLiteral("Nobody"), '\x01', 2));
    QVERIFY(told.isEmpty());
    handText(*core, open, syncText(maryam, now, QStringLiteral("Public"), '\x01', 3), relayer);
    QCOMPARE(told, QStringList{QStringLiteral("Public")});

    // The serve of our session in the private group: its server is heard, nobody else.
    core->openHistorySession(closed, server, 51, static_cast<qint64>(now) - 3600);
    handText(*core, closed, syncText(maryam, now, QStringLiteral("Served"), '\x01', 4), server);
    handText(*core, closed, syncText(maryam, now, QStringLiteral("Another"), '\x01', 5), relayer);
    QCOMPARE(told, (QStringList{QStringLiteral("Public"), QStringLiteral("Served")}));
    core->closeHistorySession(closed, 51);
    handText(*core, closed, syncText(maryam, now, QStringLiteral("After"), '\x01', 6), server);
    QCOMPARE(told.size(), 2);
}

/**
 * KHANDAQ (11.12.2026, rule 38): a privacy toxcore cannot read, of a number it does not know,
 * counts as not public for the history (Core::historyGroupPublic), where the screens read it as
 * open (getGroupPrivacyState).
 */
void TestCoreGroupText::aPrivacyToxcoreCannotReadIsNotPublic()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int closed = core->createGroup(QStringLiteral("Family"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    const int open = core->createGroup(QStringLiteral("Open"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(closed >= 0);
    QVERIFY(open >= 0);
    const int unknown = std::max(closed, open) + 5;
    QVERIFY(core->historyGroupPublic(open));
    QVERIFY(!core->historyGroupPublic(closed));
    QVERIFY(!core->historyGroupPublic(unknown));
    QVERIFY(!core->isGroupPublic(unknown));
    QCOMPARE(core->getGroupPrivacyState(unknown), TOX_GROUP_PRIVACY_STATE_PUBLIC);
}

/**
 * KHANDAQ (12.12.2026, rule 38): before the group synced on this device toxcore reports its own
 * default privacy, public. That is none of the group's: the history is neither asked, served nor
 * taken then (Core::isGroupPublic, Core::historyGroupPublic). Before, a member who sent 01 01
 * right after the handshake, before the shared state came, was served the last 130 minutes of a
 * private group, and a text relayed then was taken.
 */
void TestCoreGroupText::aGroupThatNeverSyncedIsNotPublicForTheHistory()
{
    ToxCorePtr founder = makeCore();
    QVERIFY(founder);
    const int closed =
        founder->createGroup(QStringLiteral("Family"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(closed >= 0);
    const QByteArray chatId =
        founder->getGroupPersistentId(static_cast<uint32_t>(closed)).getByteArray();

    // A join by its ID that no member answered yet: the instance has no shared state.
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t joined = core->joinGroupByChatId(chatId);
    QVERIFY(joined != std::numeric_limits<uint32_t>::max());
    const int group = static_cast<int>(joined);
    QVERIFY(!core->groupSyncedHere(chatId));
    // The trap: toxcore says public.
    QCOMPARE(core->getGroupPrivacyState(group), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(!core->isGroupPublic(group));
    QVERIFY(!core->historyGroupPublic(group));

    QStringList told;
    connect(core.get(), &Core::groupSyncedMessageReceived,
            [&told](int, const ToxPk&, const QString& message) { told.append(message); });
    const quint32 now = static_cast<quint32>(QDateTime::currentSecsSinceEpoch());
    handText(*core, group,
             syncText(QByteArray(ToxPk::size, 'm'), now, QStringLiteral("Before the state"), '\x01',
                      1),
             ToxPk(QByteArray(ToxPk::size, 'r')));
    QVERIFY(told.isEmpty());

    // A group that synced reads its own privacy.
    const int open = core->createGroup(QStringLiteral("Open"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(open >= 0);
    QVERIFY(core->isGroupPublic(open));
    QVERIFY(!core->isGroupPublic(-1));
}

QTEST_GUILESS_MAIN(TestCoreGroupText)
#include "coregrouptext_test.moc"
