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

// KHANDAQ (task 46, GRP-31): a group's member list hidden from its ordinary members on the desktop
// (docs/GROUP-HIDDEN-LIST.md) over a toxcore that is faked: what is taken and kept, what goes to a
// member who joins, how a change of ours goes to the group, and what goes with a deleted group. The
// rules themselves run against their vectors in test_airgrouphiddenlist.

#include "src/model/grouphiddenlistservice.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/airlocalstore.h"

#include <QDateTime>
#include <QtTest/QtTest>

#include <memory>

namespace Hidden = Air::GroupHiddenList;

namespace {
constexpr int groupNumber = 4;
constexpr qint64 now = 1766361600;

QByteArray chatIdOf(char byte)
{
    return QByteArray(32, byte);
}

ToxPk memberOf(char byte)
{
    return ToxPk(QByteArray(ToxPk::size, byte));
}

Hidden::State stateOf(quint64 setAt, bool hidden)
{
    Hidden::State state;
    state.setAt = setAt;
    state.hidden = hidden;
    return state;
}

class FakeNet : public ICoreGroupHiddenList
{
public:
    struct SentPacket
    {
        ToxPk to;
        QByteArray packet;
        bool toGroup = false;
    };

    QByteArray hiddenListGroupChatId(int group) const override
    {
        return group == groupNumber ? chatId : QByteArray();
    }
    int hiddenListGroupNumber(const QByteArray& id) const override
    {
        return !chatId.isEmpty() && id == chatId ? groupNumber : -1;
    }
    bool hiddenListSelfManages(int) const override
    {
        ++roleAsks;
        return manages;
    }
    bool hiddenListConnected(int) const override
    {
        return connected;
    }
    bool sendHiddenListPacket(int, const ToxPk& member, const QByteArray& packet) override
    {
        if (gone.contains(member.toString())) {
            return false;
        }
        SentPacket one;
        one.to = member;
        one.packet = packet;
        sent.append(one);
        return true;
    }
    bool sendHiddenListPacketToGroup(int, const QByteArray& packet) override
    {
        if (!connected) {
            return false;
        }
        SentPacket one;
        one.packet = packet;
        one.toGroup = true;
        sent.append(one);
        return true;
    }

    QByteArray chatId = chatIdOf('\x5A');
    bool manages = true;
    /** How many times our role was asked: at a join, and again at its second send. */
    mutable int roleAsks = 0;
    bool connected = true;
    QSet<QString> gone;
    QVector<SentPacket> sent;
};

struct Line
{
    QByteArray chatId;
    ToxPk member;
    bool hidden = false;
};
} // namespace

class TestGroupHiddenListService : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void aStateIsTakenFromAManagerAndKeptWithItsLine();
    void aStateOfAnOrdinaryMemberOrAnOlderOneChangesNothing();
    void khandaqCommunityTakesNothingAndOffersNothing();
    void aManagerSendsItsStateToAMemberWhoJoinsNowAndAgainLater();
    void anOrdinaryMemberSendsNothingAtAJoin();
    void theSecondSendFollowsTheStateHeldThenAndOurRoleThen();
    void ourChangeIsHeldToldAndSentToTheGroupAtOnce();
    void onlyAManagerOfAConnectedGroupChanges();
    void changesWithin30SecondsWaitAndTheLastOneGoesAlone();
    void aNewerStateFromAnotherManagerDropsOurWaitingChange();
    void aDeletedGroupForgetsItsState();
    void theStateIsKeptWithTheStoreAndNotForAnotherGroup();

private:
    void hand(const QByteArray& packet, bool fromManager, char member = '\x31');

    std::unique_ptr<Air::LocalStore> store;
    std::unique_ptr<FakeNet> net;
    std::unique_ptr<GroupHiddenListService> service;
    qint64 wallSeconds = now;
    qint64 monotonicMs = 0;
    int saves = 0;
    int changes = 0;
    QVector<Line> lines;
};

void TestGroupHiddenListService::init()
{
    store.reset(new Air::LocalStore);
    net.reset(new FakeNet);
    wallSeconds = now;
    monotonicMs = 0;
    saves = 0;
    changes = 0;
    lines.clear();
    service.reset(new GroupHiddenListService(*net, *store, [this] { ++saves; }));
    GroupHiddenListService::Timing timing;
    timing.joinLeastMs = 20;
    timing.joinSpreadMs = 0;
    timing.paceCheckMs = 5;
    service->setTiming(timing);
    service->setClocks([this] { return wallSeconds; }, [this] { return monotonicMs; });
    connect(service.get(), &GroupHiddenListService::changed, this,
            [this](const QByteArray& chatId) {
                QCOMPARE(chatId, net->chatId);
                ++changes;
            });
    connect(service.get(), &GroupHiddenListService::lineTaken, this,
            [this](const QByteArray& chatId, const ToxPk& member, bool hidden) {
                Line line;
                line.chatId = chatId;
                line.member = member;
                line.hidden = hidden;
                lines.append(line);
            });
}

void TestGroupHiddenListService::hand(const QByteArray& packet, bool fromManager, char member)
{
    service->onPacket(groupNumber, memberOf(member), packet, fromManager);
}

void TestGroupHiddenListService::aStateIsTakenFromAManagerAndKeptWithItsLine()
{
    // A change hides the list: held, saved, told, with the line of its sender.
    hand(Hidden::packet(stateOf(now - 10, true), true), true);
    QVERIFY(store->groupHiddenListHeld(net->chatId) == stateOf(now - 10, true));
    QCOMPARE(saves, 1);
    QCOMPARE(changes, 1);
    QCOMPARE(lines.size(), 1);
    QCOMPARE(lines.at(0).member, memberOf('\x31'));
    QVERIFY(lines.at(0).hidden);

    // A state that catches a member up adds no line (rule 26), and nothing goes from an ordinary
    // member's device (rule 9).
    hand(Hidden::packet(stateOf(now - 5, false), false), true, '\x32');
    QVERIFY(store->groupHiddenListHeld(net->chatId) == stateOf(now - 5, false));
    QCOMPARE(changes, 2);
    QCOMPARE(lines.size(), 1);

    // A change that shows it again names who did.
    hand(Hidden::packet(stateOf(now, true), true), true, '\x33');
    hand(Hidden::packet(stateOf(now + 1, false), true), true, '\x33');
    QCOMPARE(lines.size(), 3);
    QVERIFY(!lines.at(2).hidden);
    QCOMPARE(lines.at(2).member, memberOf('\x33'));
    QVERIFY(net->sent.isEmpty());
}

void TestGroupHiddenListService::aStateOfAnOrdinaryMemberOrAnOlderOneChangesNothing()
{
    hand(Hidden::packet(stateOf(now - 10, true), true), false);
    QVERIFY(store->groupHiddenListHeld(net->chatId).isEmpty());
    hand(Hidden::packet(stateOf(now - 10, true), true), true);
    const int saved = saves;
    // Older, the same, from the future past 300 s, of another length, from an unknown group.
    hand(Hidden::packet(stateOf(now - 20, false), true), true);
    hand(Hidden::packet(stateOf(now - 10, true), true), true);
    hand(Hidden::packet(stateOf(now + 301, false), true), true);
    hand(Hidden::packet(stateOf(now, false), true).left(17), true);
    service->onPacket(groupNumber + 1, memberOf('\x31'), Hidden::packet(stateOf(now, false), true),
                      true);
    QVERIFY(store->groupHiddenListHeld(net->chatId) == stateOf(now - 10, true));
    QCOMPARE(saves, saved);
    QCOMPARE(changes, 1);
    QCOMPARE(lines.size(), 1);
    // At one second, the one that hides wins (rule 6).
    hand(Hidden::packet(stateOf(now - 10, false), true), true);
    QVERIFY(store->groupHiddenListHeld(net->chatId) == stateOf(now - 10, true));
}

void TestGroupHiddenListService::khandaqCommunityTakesNothingAndOffersNothing()
{
    net->chatId = Air::Community::chatId();
    hand(Hidden::packet(stateOf(now, true), true), true);
    QVERIFY(store->groupHiddenListHeld(net->chatId).isEmpty());
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::NotAllowed);
    service->onPeerCameOnline(groupNumber, memberOf('\x31'));
    QTest::qWait(60);
    QVERIFY(net->sent.isEmpty());
    QCOMPARE(changes, 0);
}

void TestGroupHiddenListService::aManagerSendsItsStateToAMemberWhoJoinsNowAndAgainLater()
{
    QVERIFY(store->holdGroupHiddenList(net->chatId, stateOf(now - 100, true)));
    service->onPeerCameOnline(groupNumber, memberOf('\x41'));
    // At once, privately, without bit 0.
    QCOMPARE(net->sent.size(), 1);
    QCOMPARE(net->sent.at(0).to, memberOf('\x41'));
    QVERIFY(!net->sent.at(0).toGroup);
    QCOMPARE(net->sent.at(0).packet, Hidden::packet(stateOf(now - 100, true), false));
    // And again later.
    QTRY_COMPARE(net->sent.size(), 2);
    QCOMPARE(net->sent.at(1).packet, Hidden::packet(stateOf(now - 100, true), false));

    // The shown state goes too: a member who holds an older hidden one learns it.
    net->sent.clear();
    QVERIFY(store->holdGroupHiddenList(net->chatId, stateOf(now - 50, false)));
    service->onPeerCameOnline(groupNumber, memberOf('\x42'));
    QCOMPARE(net->sent.size(), 1);
    QCOMPARE(net->sent.at(0).packet, Hidden::packet(stateOf(now - 50, false), false));
    QTRY_COMPARE(net->sent.size(), 2);
}

void TestGroupHiddenListService::anOrdinaryMemberSendsNothingAtAJoin()
{
    // A group whose state this device never held says nothing.
    service->onPeerCameOnline(groupNumber, memberOf('\x41'));
    QVERIFY(store->holdGroupHiddenList(net->chatId, stateOf(now - 100, true)));
    net->manages = false;
    service->onPeerCameOnline(groupNumber, memberOf('\x41'));
    service->onPeerCameOnline(groupNumber + 1, memberOf('\x41'));
    QTest::qWait(60);
    QVERIFY(net->sent.isEmpty());
}

void TestGroupHiddenListService::theSecondSendFollowsTheStateHeldThenAndOurRoleThen()
{
    // The second send comes 90 ms after the first here, later than in the other tests, as it can
    // on a busy machine.
    GroupHiddenListService::Timing timing;
    timing.joinLeastMs = 90;
    timing.joinSpreadMs = 0;
    timing.paceCheckMs = 5;
    service->setTiming(timing);
    QVERIFY(store->holdGroupHiddenList(net->chatId, stateOf(now - 100, true)));
    service->onPeerCameOnline(groupNumber, memberOf('\x41'));
    QCOMPARE(net->sent.size(), 1);
    // A newer state came meanwhile: the second send carries it.
    QVERIFY(store->holdGroupHiddenList(net->chatId, stateOf(now - 10, false)));
    QTRY_COMPARE(net->sent.size(), 2);
    QCOMPARE(net->sent.at(1).packet, Hidden::packet(stateOf(now - 10, false), false));

    // Made a member meanwhile: nothing more goes; nor to a member who left. Each time the test
    // waits until the second send asked our role, however late its timer is handled.
    net->sent.clear();
    service->onPeerCameOnline(groupNumber, memberOf('\x42'));
    net->manages = false;
    const int asked = net->roleAsks;
    QTRY_COMPARE(net->roleAsks, asked + 1);
    QCOMPARE(net->sent.size(), 1);
    net->manages = true;
    net->sent.clear();
    service->onPeerCameOnline(groupNumber, memberOf('\x43'));
    net->gone.insert(memberOf('\x43').toString());
    const int askedAgain = net->roleAsks;
    QTRY_COMPARE(net->roleAsks, askedAgain + 1);
    QCOMPARE(net->sent.size(), 1);
}

void TestGroupHiddenListService::ourChangeIsHeldToldAndSentToTheGroupAtOnce()
{
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::Done);
    QVERIFY(store->groupHiddenListHeld(net->chatId) == stateOf(now, true));
    QCOMPARE(saves, 1);
    QCOMPARE(changes, 1);
    // Our own line, with no member: the window names us.
    QCOMPARE(lines.size(), 1);
    QVERIFY(lines.at(0).member.isEmpty());
    QVERIFY(lines.at(0).hidden);
    QCOMPARE(net->sent.size(), 1);
    QVERIFY(net->sent.at(0).toGroup);
    QCOMPARE(net->sent.at(0).packet, Hidden::packet(stateOf(now, true), true));
    // What the list says already changes nothing.
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::Same);
    QCOMPARE(net->sent.size(), 1);
    QCOMPARE(lines.size(), 1);
}

void TestGroupHiddenListService::onlyAManagerOfAConnectedGroupChanges()
{
    net->manages = false;
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::NotAllowed);
    net->manages = true;
    net->connected = false;
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::NotConnected);
    QCOMPARE(service->change(chatIdOf('\x01'), true), GroupHiddenListService::Change::NotAllowed);
    // Nothing is kept to go later (rule 2).
    QVERIFY(store->groupHiddenListHeld(net->chatId).isEmpty());
    QVERIFY(net->sent.isEmpty());
    QVERIFY(lines.isEmpty());
    // Shown with nothing held is what the list says already.
    net->connected = true;
    QCOMPARE(service->change(net->chatId, false), GroupHiddenListService::Change::Same);
}

void TestGroupHiddenListService::changesWithin30SecondsWaitAndTheLastOneGoesAlone()
{
    // The vectors' "three-within-30-last-goes": 0 hidden, 10 shown, 20 hidden.
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::Done);
    wallSeconds = now + 10;
    monotonicMs = 10000;
    QCOMPARE(service->change(net->chatId, false), GroupHiddenListService::Change::Done);
    wallSeconds = now + 20;
    monotonicMs = 20000;
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::Done);
    // Each is held at once, with its line, and only the first went.
    QVERIFY(store->groupHiddenListHeld(net->chatId) == stateOf(now + 20, true));
    QCOMPARE(lines.size(), 3);
    QCOMPARE(net->sent.size(), 1);
    // The 30 s end: the last one goes, alone.
    monotonicMs = 30000;
    QTRY_COMPARE(net->sent.size(), 2);
    QCOMPARE(net->sent.at(1).packet, Hidden::packet(stateOf(now + 20, true), true));
    QTest::qWait(60);
    QCOMPARE(net->sent.size(), 2);
}

void TestGroupHiddenListService::aNewerStateFromAnotherManagerDropsOurWaitingChange()
{
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::Done);
    monotonicMs = 5000;
    wallSeconds = now + 5;
    QCOMPARE(service->change(net->chatId, false), GroupHiddenListService::Change::Done);
    // Another moderator hid it later: theirs stands, ours waits no more.
    hand(Hidden::packet(stateOf(now + 8, true), true), true);
    QVERIFY(store->groupHiddenListHeld(net->chatId) == stateOf(now + 8, true));
    monotonicMs = 30000;
    QTest::qWait(60);
    QCOMPARE(net->sent.size(), 1);
}

void TestGroupHiddenListService::aDeletedGroupForgetsItsState()
{
    hand(Hidden::packet(stateOf(now - 10, true), true), true);
    const int told = changes;
    service->onDeleted(net->chatId);
    QVERIFY(store->groupHiddenListHeld(net->chatId).isEmpty());
    QCOMPARE(changes, told + 1);
    // Nothing more to forget.
    service->onDeleted(net->chatId);
    QCOMPARE(changes, told + 1);

    // A change of ours that waits goes nowhere once the group is deleted.
    QCOMPARE(service->change(net->chatId, true), GroupHiddenListService::Change::Done);
    monotonicMs = 1000;
    QCOMPARE(service->change(net->chatId, false), GroupHiddenListService::Change::Done);
    service->onDeleted(net->chatId);
    monotonicMs = 30000;
    QTest::qWait(60);
    QCOMPARE(net->sent.size(), 1);
}

void TestGroupHiddenListService::theStateIsKeptWithTheStoreAndNotForAnotherGroup()
{
    hand(Hidden::packet(stateOf(now - 10, true), true), true);
    // The store writes it and reads it back (rule 27); another group holds none.
    Air::LocalStore again;
    again.load(store->save(), QDateTime::fromSecsSinceEpoch(now));
    QVERIFY(again.groupHiddenListHeld(net->chatId) == stateOf(now - 10, true));
    QVERIFY(again.groupHiddenListHeld(chatIdOf('\x01')).isEmpty());
    // Khandaq Community never holds one, nor an id of another length.
    QVERIFY(!again.holdGroupHiddenList(Air::Community::chatId(), stateOf(now, true)));
    QVERIFY(!again.holdGroupHiddenList(QByteArray(31, '\x01'), stateOf(now, true)));
    QVERIFY(!again.holdGroupHiddenList(net->chatId, Hidden::State()));
    // The same state is no change.
    QVERIFY(!again.holdGroupHiddenList(net->chatId, stateOf(now - 10, true)));
    QVERIFY(again.forgetGroupHiddenList(net->chatId));
    QVERIFY(!again.forgetGroupHiddenList(net->chatId));
}

QTEST_GUILESS_MAIN(TestGroupHiddenListService)
#include "grouphiddenlistservice_test.moc"
