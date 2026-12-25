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

// KHANDAQ (task 51, GRP-33): a group's moderation on the desktop (docs/GROUP-MODERATION.md) over
// a toxcore that is faked: what is taken and kept, what a deletion or a purge takes from the rows,
// what goes to a peer that joins and to a banned one, the asks of a joiner and the answers of a
// manager, a manager's action, our own device removed or banned, and what goes with a deleted
// group. The rules themselves run against their vectors in test_airgroupmoderation.

#include "src/model/groupmoderationservice.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airlocalstore.h"

#include <QDateTime>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#include <memory>

namespace GM = Air::GroupModeration;

namespace {
constexpr int groupNumber = 4;
constexpr qint64 now = 1766361600;

QByteArray chatIdOf(char byte)
{
    return QByteArray(32, byte);
}

QByteArray rawKey(char byte)
{
    return QByteArray(ToxPk::size, byte);
}

ToxPk keyOf(char byte)
{
    return ToxPk(rawKey(byte));
}

/** Our own key in the group, and the members toxcore lists in it. */
const char self = '\x01';
const char founder = '\x0F';
const char moderator = '\x0D';
const char otherModerator = '\x0C';
const char memberA = '\x0A';
const char memberB = '\x0B';
const char observer = '\x0E';
/** Keys toxcore does not list: one kept here as a moderator, one with no role kept. */
const char keptModerator = '\x21';
const char notKept = '\x22';

class FakeNet : public ICoreGroupModeration
{
public:
    struct Sent
    {
        ToxPk to;
        QByteArray packet;
        bool toGroup = false;
    };

    FakeNet()
    {
        list(founder, GM::Role::Founder);
        list(moderator, GM::Role::Moderator);
        list(otherModerator, GM::Role::Moderator);
        list(memberA, GM::Role::Member);
        list(memberB, GM::Role::Member);
        list(observer, GM::Role::Observer);
    }

    void list(char byte, GM::Role role)
    {
        roles.insert(keyOf(byte).toString(), role);
    }

    QByteArray moderationGroupChatId(int group) const override
    {
        return group == groupNumber ? chatId : QByteArray();
    }
    int moderationGroupNumber(const QByteArray& id) const override
    {
        return !chatId.isEmpty() && id == chatId ? groupNumber : -1;
    }
    bool moderationConnected(int) const override
    {
        return connected;
    }
    GM::Role moderationSelfRole(int) const override
    {
        return selfRole;
    }
    ToxPk moderationSelfKey(int) const override
    {
        return keyOf(self);
    }
    bool moderationListed(int, const ToxPk& member) const override
    {
        return roles.contains(member.toString());
    }
    GM::Role moderationPeerRole(int, const ToxPk& member) const override
    {
        return roles.value(member.toString(), GM::Role::None);
    }
    bool sendModerationPacket(int, const ToxPk& member, const QByteArray& packet) override
    {
        if (!roles.contains(member.toString())) {
            return false;
        }
        Sent one;
        one.to = member;
        one.packet = packet;
        sent.append(one);
        return true;
    }
    bool sendModerationPacketToGroup(int, const QByteArray& packet) override
    {
        if (!connected) {
            return false;
        }
        Sent one;
        one.packet = packet;
        one.toGroup = true;
        sent.append(one);
        return true;
    }
    bool removeModeratedMember(int, const ToxPk& member) override
    {
        if (roles.remove(member.toString()) == 0) {
            return false;
        }
        removed.append(member);
        return true;
    }

    QByteArray chatId = chatIdOf('\x5A');
    bool connected = true;
    GM::Role selfRole = GM::Role::Member;
    /** The members toxcore lists, by key, with their roles. */
    QHash<QString, GM::Role> roles;
    QVector<Sent> sent;
    QVector<ToxPk> removed;
};

struct RowsTaken
{
    QByteArray chatId;
    GM::Entry entry;
    bool moment = false;
};

struct Leaving
{
    QByteArray chatId;
    GM::Line line = GM::Line::None;
};

GM::Store storeOf(const QVector<GM::Entry>& entries)
{
    GM::Store held;
    for (const GM::Entry& entry : entries) {
        held.offer(entry);
    }
    return held;
}

QByteArray stateOf(const GM::Store& held)
{
    return GM::statePacket(GM::stateKindState, held.count(), held.digest());
}

QByteArray askOf(const GM::Store& held)
{
    return GM::statePacket(GM::stateKindAsk, held.count(), held.digest());
}

/** A state that no store holds: count and digest made up. */
QByteArray madeUpState(int count)
{
    return GM::statePacket(GM::stateKindState, count, QByteArray(32, static_cast<char>(count)));
}
} // namespace

class TestGroupModerationService : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void anEntryFromAManagerIsTakenKeptAndTold();
    void anEntryIsPassedOverAsRule14SaysAndAPacketThatDoesNotReadIsDropped();
    void aBanOfOurKeyLeavesTheGroupWithTheLineOfABan();
    void ourRemovalLeavesTheGroupWithTheLineOfARemoval();
    void aManagerSendsTheStateToAPeerThatJoinsLater();
    void aManagerRemovesABannedPeerThatJoins();
    void aJoinerAsksTheManagersWhoseStatesDifferOneAtATime();
    void aManagerAnswersAnAskWithAllItHoldsWithinItsPace();
    void aManagerActsHoldsAndSendsAtOnce();
    void anActionIsRefusedWholeWhenItMayNotBeDone();
    void theBannedOfAnActionAreRemovedWhileListed();
    void aDeletedGroupForgetsItsEntriesAndItsAsks();
    void theEntriesAreKeptWithTheStoreAndWhatDoesNotReadIsPassedOver();
    void whatComesLiveFromABannedMemberIsNotTaken();

private:
    /** A packet from that member, with the role toxcore gives them now. */
    void hand(char sender, const QByteArray& packet);
    GroupModerationService::Result act(const GroupModerationService::Action& action);
    /** Keeps a member who is not listed now as one known in the group with that role. */
    void keep(char byte, Air::GroupRole role);

    std::unique_ptr<Air::LocalStore> store;
    std::unique_ptr<FakeNet> net;
    std::unique_ptr<GroupModerationService> service;
    qint64 wallSeconds = now;
    qint64 monotonicMs = 0;
    /** What the draw gives: 0, or its bound (true). */
    bool drawsTheBound = false;
    int saves = 0;
    int changes = 0;
    QVector<RowsTaken> taken;
    QVector<Leaving> leaves;
};

void TestGroupModerationService::init()
{
    store.reset(new Air::LocalStore);
    net.reset(new FakeNet);
    wallSeconds = now;
    monotonicMs = 0;
    drawsTheBound = false;
    saves = 0;
    changes = 0;
    taken.clear();
    leaves.clear();
    service.reset(new GroupModerationService(*net, *store, [this] { ++saves; }));
    // A second of the contract lasts 10 ms here: the state goes 50 ms after a join, an ask waits
    // 100 ms, the founder removes a banned peer 30 ms after it joins.
    GroupModerationService::Timing timing;
    timing.secondMs = 10;
    service->setTiming(timing);
    service->setClocks([this] { return wallSeconds; }, [this] { return monotonicMs; });
    service->setDraw([this](qint64 bound) { return drawsTheBound ? bound : 0; });
    connect(service.get(), &GroupModerationService::changed, this,
            [this](const QByteArray& chatId) {
                QCOMPARE(chatId, net->chatId);
                ++changes;
            });
    connect(service.get(), &GroupModerationService::rowsTaken, this,
            [this](const QByteArray& chatId, const GM::Entry& entry, bool moment) {
                RowsTaken one;
                one.chatId = chatId;
                one.entry = entry;
                one.moment = moment;
                taken.append(one);
            });
    connect(service.get(), &GroupModerationService::leaving, this,
            [this](const QByteArray& chatId, GM::Line line) {
                Leaving one;
                one.chatId = chatId;
                one.line = line;
                leaves.append(one);
            });
}

void TestGroupModerationService::hand(char sender, const QByteArray& packet)
{
    const ToxPk key = keyOf(sender);
    service->onPacket(groupNumber, key, net->roles.value(key.toString(), GM::Role::None), packet);
}

GroupModerationService::Result TestGroupModerationService::act(
    const GroupModerationService::Action& action)
{
    return service->act(net->chatId, action);
}

void TestGroupModerationService::keep(char byte, Air::GroupRole role)
{
    Air::KnownMember known;
    known.key = keyOf(byte).toString();
    known.name = QStringLiteral("Kept");
    known.role = role;
    QVector<Air::KnownMember> listed;
    listed.append(known);
    store->rememberMembers(QString::fromLatin1(net->chatId.toHex()).toUpper(), listed,
                           keyOf(self).toString(), now * 1000);
}

void TestGroupModerationService::anEntryFromAManagerIsTakenKeptAndTold()
{
    const GM::Entry ban = GM::Entry::ban(rawKey(memberA), now - 10);
    const GM::Entry deletion = GM::Entry::deletionOfText(rawKey(memberB), now - 5, 0x01020304);
    hand(founder, GM::entriesPacket(GM::flagChange, {ban, deletion}));
    QVERIFY(service->banned(net->chatId, keyOf(memberA)));
    QCOMPARE(service->heldCount(net->chatId), 2);
    QCOMPARE(store->groupModerationHeld(net->chatId).count(), 2);
    QCOMPARE(saves, 1);
    QCOMPARE(changes, 1);
    // The deletion takes its row at the moment of the action (bit 0); a ban takes none (rule 32).
    QCOMPARE(taken.size(), 1);
    QCOMPARE(taken.at(0).chatId, net->chatId);
    QVERIFY(taken.at(0).entry == deletion);
    QVERIFY(taken.at(0).moment);

    // The same entries again change nothing.
    hand(founder, GM::entriesPacket(GM::flagChange, {ban, deletion}));
    QCOMPARE(saves, 1);
    QCOMPARE(changes, 1);
    QCOMPARE(taken.size(), 1);

    // The entries of an answer take their rows by their time (rule 31): not at the moment.
    const GM::Entry purge = GM::Entry::purge(rawKey(memberB), now - 1);
    hand(moderator, GM::entriesPacket(GM::flagLast, {purge}));
    QCOMPARE(service->heldCount(net->chatId), 3);
    QCOMPARE(taken.size(), 2);
    QVERIFY(taken.at(1).entry == purge);
    QVERIFY(!taken.at(1).moment);
    // A member passes nothing on (rule 15), and nobody here left.
    QVERIFY(net->sent.isEmpty());
    QVERIFY(net->removed.isEmpty());
    QVERIFY(leaves.isEmpty());
}

void TestGroupModerationService::anEntryIsPassedOverAsRule14SaysAndAPacketThatDoesNotReadIsDropped()
{
    keep(keptModerator, Air::GroupRole::Moderator);
    // A moderator's packet: each entry that fails is passed over, the others are taken.
    const QVector<GM::Entry> entries = {
        GM::Entry::ban(rawKey(moderator), now),          // the sender's own key
        GM::Entry::ban(rawKey(founder), now),            // the founder
        GM::Entry::ban(rawKey(otherModerator), now),     // a moderator listed
        GM::Entry::ban(rawKey(keptModerator), now),      // a moderator kept here
        GM::Entry::ban(rawKey(memberB), now + 301),      // from the future, past 300 s
        GM::Entry::ban(rawKey(memberA), now),            // taken
        GM::Entry::ban(rawKey(notKept), now),            // not listed, none kept: a member
    };
    hand(moderator, GM::entriesPacket(GM::flagChange, entries));
    QVERIFY(service->banned(net->chatId, keyOf(memberA)));
    QVERIFY(service->banned(net->chatId, keyOf(notKept)));
    QCOMPARE(service->heldCount(net->chatId), 2);
    QCOMPARE(saves, 1);
    QCOMPARE(changes, 1);

    // The founder may ban a moderator, listed or kept.
    hand(founder, GM::entriesPacket(GM::flagChange, {GM::Entry::ban(rawKey(otherModerator), now),
                                                     GM::Entry::ban(rawKey(keptModerator), now)}));
    QCOMPARE(service->heldCount(net->chatId), 4);
    QCOMPARE(changes, 2);

    // Nothing from a member, an observer, a peer whose role toxcore does not know yet, or for
    // a group that toxcore does not hold.
    const QByteArray more =
        GM::entriesPacket(GM::flagChange, {GM::Entry::ban(rawKey(memberB), now)});
    hand(memberA, more);
    hand(observer, more);
    service->onPacket(groupNumber, keyOf(memberB), GM::Role::None, more);
    service->onPacket(groupNumber + 1, keyOf(founder), GM::Role::Founder, more);
    // Nor from a packet that does not read: one entry more than its count says, a count over 18.
    QByteArray longer = more;
    longer.append(GM::Entry::ban(rawKey(memberB), now).bytes());
    hand(founder, longer);
    QByteArray tooMany = more;
    tooMany[9] = 19;
    hand(founder, tooMany);
    QCOMPARE(service->heldCount(net->chatId), 4);
    QVERIFY(!service->banned(net->chatId, keyOf(memberB)));
    QCOMPARE(changes, 2);
    QCOMPARE(saves, 2);
}

void TestGroupModerationService::aBanOfOurKeyLeavesTheGroupWithTheLineOfABan()
{
    // A moderator bans us, a member: we leave, and the ban is held as any other (rule 34).
    hand(moderator, GM::entriesPacket(GM::flagChange, {GM::Entry::ban(rawKey(self), now)}));
    QCOMPARE(leaves.size(), 1);
    QCOMPARE(leaves.at(0).chatId, net->chatId);
    QVERIFY(leaves.at(0).line == GM::Line::Banned);
    QVERIFY(service->banned(net->chatId, keyOf(self)));

    // A moderator's ban of us, a moderator, is passed over: we stay.
    net->selfRole = GM::Role::Moderator;
    hand(moderator, GM::entriesPacket(GM::flagChange, {GM::Entry::unban(rawKey(self), now + 1)}));
    hand(moderator, GM::entriesPacket(GM::flagChange, {GM::Entry::ban(rawKey(self), now + 2)}));
    QCOMPARE(leaves.size(), 1);
    // The founder's is not.
    hand(founder, GM::entriesPacket(GM::flagChange, {GM::Entry::ban(rawKey(self), now + 3)}));
    QCOMPARE(leaves.size(), 2);
    QVERIFY(leaves.at(1).line == GM::Line::Banned);
    // An unban of our key or a ban of another's is no leave.
    net->selfRole = GM::Role::Member;
    hand(founder, GM::entriesPacket(GM::flagChange, {GM::Entry::unban(rawKey(self), now + 4),
                                                     GM::Entry::ban(rawKey(memberA), now)}));
    QCOMPARE(leaves.size(), 2);
    QVERIFY(net->removed.isEmpty());
}

void TestGroupModerationService::ourRemovalLeavesTheGroupWithTheLineOfARemoval()
{
    service->onRemoved(groupNumber);
    QCOMPARE(leaves.size(), 1);
    QCOMPARE(leaves.at(0).chatId, net->chatId);
    QVERIFY(leaves.at(0).line == GM::Line::Removed);
    // A group that toxcore does not hold: nothing.
    service->onRemoved(groupNumber + 1);
    QCOMPARE(leaves.size(), 1);
    QVERIFY(net->sent.isEmpty());
    QCOMPARE(changes, 0);
}

void TestGroupModerationService::aManagerSendsTheStateToAPeerThatJoinsLater()
{
    net->selfRole = GM::Role::Founder;
    const GM::Store held = storeOf({GM::Entry::ban(rawKey(memberB), now - 100)});
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    service->onPeerJoined(groupNumber, keyOf(memberA));
    // Not at once: 5 to 11 s after the join (rule 24), private.
    QVERIFY(net->sent.isEmpty());
    QTRY_COMPARE(net->sent.size(), 1);
    QCOMPARE(net->sent.at(0).to, keyOf(memberA));
    QVERIFY(!net->sent.at(0).toGroup);
    QCOMPARE(net->sent.at(0).packet, stateOf(held));

    // None to an observer, nor to a peer whose role toxcore does not know yet.
    net->sent.clear();
    net->list('\x23', GM::Role::None);
    service->onPeerJoined(groupNumber, keyOf(observer));
    service->onPeerJoined(groupNumber, keyOf('\x23'));
    QTest::qWait(150);
    QVERIFY(net->sent.isEmpty());
    // An observer made a member counts as a peer that joins.
    net->list(observer, GM::Role::Member);
    service->onMadeMember(groupNumber, keyOf(observer));
    QTRY_COMPARE(net->sent.size(), 1);
    QCOMPARE(net->sent.at(0).to, keyOf(observer));

    // Gone before the state goes, or we are no manager then: nothing.
    net->sent.clear();
    service->onPeerJoined(groupNumber, keyOf(memberA));
    net->roles.remove(keyOf(memberA).toString());
    QTest::qWait(150);
    QVERIFY(net->sent.isEmpty());
    net->list(memberA, GM::Role::Member);
    service->onPeerJoined(groupNumber, keyOf(memberA));
    net->selfRole = GM::Role::Member;
    QTest::qWait(150);
    QVERIFY(net->sent.isEmpty());
    // A member sends none, nor a manager that holds nothing.
    service->onPeerJoined(groupNumber, keyOf(memberA));
    net->selfRole = GM::Role::Founder;
    QVERIFY(store->forgetGroupModeration(net->chatId));
    service->onPeerJoined(groupNumber, keyOf(memberA));
    QTest::qWait(150);
    QVERIFY(net->sent.isEmpty());
}

void TestGroupModerationService::aManagerRemovesABannedPeerThatJoins()
{
    net->selfRole = GM::Role::Founder;
    const GM::Entry ban = GM::Entry::ban(rawKey(memberA), now - 100);
    GM::Store held = storeOf({ban});
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    service->onPeerJoined(groupNumber, keyOf(memberA));
    // The ban at once, private, with no flag (rule 28).
    QCOMPARE(net->sent.size(), 1);
    QCOMPARE(net->sent.at(0).to, keyOf(memberA));
    QCOMPARE(net->sent.at(0).packet, GM::entriesPacket(0, {ban}));
    QVERIFY(net->removed.isEmpty());
    // The founder removes them 3 s after the join, the ban sent again right before; gone, they
    // get no state.
    QTRY_COMPARE(net->removed.size(), 1);
    QCOMPARE(net->removed.at(0), keyOf(memberA));
    QCOMPARE(net->sent.size(), 2);
    QCOMPARE(net->sent.at(1).packet, GM::entriesPacket(0, {ban}));
    QTest::qWait(150);
    QCOMPARE(net->sent.size(), 2);

    // A moderator removes them 5 to 9 s after the join.
    net->selfRole = GM::Role::Moderator;
    drawsTheBound = true;
    net->list(memberA, GM::Role::Member);
    service->onPeerJoined(groupNumber, keyOf(memberA));
    QCOMPARE(net->removed.size(), 1);
    QTRY_COMPARE(net->removed.size(), 2);
    // A banned key whose role is moderator is not removed at a join.
    held.offer(GM::Entry::ban(rawKey(otherModerator), now - 50));
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    service->onPeerJoined(groupNumber, keyOf(otherModerator));
    // Nor one whose ban an unban lifted before the removal.
    net->list(memberA, GM::Role::Member);
    service->onPeerJoined(groupNumber, keyOf(memberA));
    held.offer(GM::Entry::unban(rawKey(memberA), now));
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    QTest::qWait(250);
    QCOMPARE(net->removed.size(), 2);
    // A member removes nobody.
    net->selfRole = GM::Role::Member;
    held.offer(GM::Entry::ban(rawKey(memberB), now + 1));
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    service->onPeerJoined(groupNumber, keyOf(memberB));
    QTest::qWait(250);
    QCOMPARE(net->removed.size(), 2);
}

void TestGroupModerationService::aJoinerAsksTheManagersWhoseStatesDifferOneAtATime()
{
    service->onSelfJoined(groupNumber);
    const GM::Store theirs = storeOf({GM::Entry::ban(rawKey(memberA), now - 100)});
    // The founder's state differs from ours: we ask it, private, with our own state.
    hand(founder, stateOf(theirs));
    QCOMPARE(net->sent.size(), 1);
    QCOMPARE(net->sent.at(0).to, keyOf(founder));
    QVERIFY(!net->sent.at(0).toGroup);
    QCOMPARE(net->sent.at(0).packet, askOf(GM::Store()));
    // A moderator's that differs too waits for the founder's answer.
    hand(moderator, stateOf(theirs));
    QCOMPARE(net->sent.size(), 1);
    // The answer, its last packet with bit 1: we hold what the moderator holds, and ask no more.
    hand(founder, GM::entriesPacket(GM::flagLast, theirs.entries()));
    QCOMPARE(service->heldCount(net->chatId), 1);
    QTest::qWait(150);
    QCOMPARE(net->sent.size(), 1);
    // A state equal to ours, or a member's: nothing.
    hand(moderator, stateOf(theirs));
    hand(memberA, madeUpState(7));
    QCOMPARE(net->sent.size(), 1);

    // An ask waits 10 s for its answer, then the next manager is asked; three asks at most for a
    // join of our own.
    hand(founder, madeUpState(9));
    QCOMPARE(net->sent.size(), 2);
    hand(moderator, madeUpState(8));
    QCOMPARE(net->sent.size(), 2);
    QTRY_COMPARE(net->sent.size(), 3);
    QCOMPARE(net->sent.at(2).to, keyOf(moderator));
    QCOMPARE(net->sent.at(2).packet, askOf(theirs));
    hand(founder, madeUpState(10));
    QTest::qWait(250);
    QCOMPARE(net->sent.size(), 3);
    // Our join again: three asks more.
    service->onSelfJoined(groupNumber);
    hand(founder, madeUpState(10));
    QCOMPARE(net->sent.size(), 4);

    // An observer never asks (rule 26): toxcore drops what it sends.
    net->selfRole = GM::Role::Observer;
    service->onSelfJoined(groupNumber);
    hand(founder, madeUpState(11));
    QTest::qWait(150);
    QCOMPARE(net->sent.size(), 4);
}

void TestGroupModerationService::aManagerAnswersAnAskWithAllItHoldsWithinItsPace()
{
    net->selfRole = GM::Role::Moderator;
    GM::Store held;
    for (quint32 id = 1; id <= 20; ++id) {
        held.offer(GM::Entry::deletionOfText(rawKey(memberA), now - 100 + id, id));
    }
    held.offer(GM::Entry::ban(rawKey(memberB), now - 50));
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    // Every entry held, in ascending order of its bytes, 18 to a packet, the last with bit 1.
    const QVector<QByteArray> answer = GM::answerPackets(held.entries());
    QCOMPARE(answer.size(), 2);
    hand(memberA, askOf(GM::Store()));
    QCOMPARE(net->sent.size(), 2);
    QCOMPARE(net->sent.at(0).to, keyOf(memberA));
    QVERIFY(!net->sent.at(0).toGroup);
    QCOMPARE(net->sent.at(0).packet, answer.at(0));
    QCOMPARE(net->sent.at(1).packet, answer.at(1));

    // One ask of a peer in any 60 s.
    monotonicMs = 59999;
    hand(memberA, askOf(GM::Store()));
    QCOMPARE(net->sent.size(), 2);
    monotonicMs = 60000;
    hand(memberA, askOf(GM::Store()));
    QCOMPARE(net->sent.size(), 4);
    // None of an ask that holds what we hold, and it does not count.
    hand(memberB, askOf(held));
    QCOMPARE(net->sent.size(), 4);
    // Ten asks of the group in any 60 s: the eleventh is dropped.
    for (char peer = '\x30'; peer <= '\x39'; ++peer) {
        net->list(peer, GM::Role::Member);
        hand(peer, askOf(GM::Store()));
    }
    QCOMPARE(net->sent.size(), 4 + 9 * 2);
    QCOMPARE(net->sent.last().to, keyOf('\x38'));

    // A member answers none.
    monotonicMs = 200000;
    net->selfRole = GM::Role::Member;
    hand('\x30', askOf(GM::Store()));
    QCOMPARE(net->sent.size(), 22);
    // With none held, one packet with no entry and bit 1.
    net->selfRole = GM::Role::Founder;
    QVERIFY(store->forgetGroupModeration(net->chatId));
    hand('\x31', GM::statePacket(GM::stateKindAsk, 3, QByteArray(32, '\x03')));
    QCOMPARE(net->sent.size(), 23);
    QCOMPARE(net->sent.last().packet, GM::entriesPacket(GM::flagLast, {}));
}

void TestGroupModerationService::aManagerActsHoldsAndSendsAtOnce()
{
    net->selfRole = GM::Role::Founder;
    GroupModerationService::Action action;
    action.deleteText(keyOf(memberA), 0x11223344).ban(keyOf(memberA));
    QCOMPARE(act(action), GroupModerationService::Result::Done);
    QVERIFY(service->banned(net->chatId, keyOf(memberA)));
    QCOMPARE(saves, 1);
    QCOMPARE(changes, 1);
    // At once to the group with bit 0, in the order of the action (rule 23).
    const GM::Entry deletion = GM::Entry::deletionOfText(rawKey(memberA), now, 0x11223344);
    const GM::Entry ban = GM::Entry::ban(rawKey(memberA), now);
    QCOMPARE(net->sent.size(), 1);
    QVERIFY(net->sent.at(0).toGroup);
    QCOMPARE(net->sent.at(0).packet, GM::entriesPacket(GM::flagChange, {deletion, ban}));
    // The deletion takes its row here at once; the removal is a step of its own.
    QCOMPARE(taken.size(), 1);
    QVERIFY(taken.at(0).entry == deletion);
    QVERIFY(taken.at(0).moment);
    QVERIFY(net->removed.isEmpty());

    // An unban on a clock behind the ban is still newer than it (rule 13).
    wallSeconds = now - 600;
    QCOMPARE(act(GroupModerationService::Action().unban(keyOf(memberA))),
             GroupModerationService::Result::Done);
    QVERIFY(!service->banned(net->chatId, keyOf(memberA)));
    QCOMPARE(net->sent.size(), 2);
    QCOMPARE(net->sent.at(1).packet,
             GM::entriesPacket(GM::flagChange, {GM::Entry::unban(rawKey(memberA), now + 1)}));

    // Twenty deletions go in two packets, 18 and 2, and Delete all from takes its rows at once.
    GroupModerationService::Action many;
    for (quint32 id = 1; id <= 20; ++id) {
        many.deleteText(keyOf(memberB), id);
    }
    many.purge(keyOf(memberB));
    QCOMPARE(act(many), GroupModerationService::Result::Done);
    QCOMPARE(net->sent.size(), 4);
    QCOMPARE(net->sent.at(2).packet.size(), GM::entriesHeadSize + 18 * GM::entrySize);
    QCOMPARE(net->sent.at(3).packet.size(), GM::entriesHeadSize + 3 * GM::entrySize);
    QCOMPARE(taken.size(), 22);
    QCOMPARE(taken.last().entry.kind(), GM::kindPurge);
    QVERIFY(taken.last().moment);
    QCOMPARE(service->heldCount(net->chatId), 23);
    QCOMPARE(changes, 3);
}

void TestGroupModerationService::anActionIsRefusedWholeWhenItMayNotBeDone()
{
    using Action = GroupModerationService::Action;
    using Result = GroupModerationService::Result;
    net->selfRole = GM::Role::Founder;
    // Not connected (rule 3): nothing is kept to go later.
    net->connected = false;
    QCOMPARE(act(Action().ban(keyOf(memberA))), Result::NotConnected);
    net->connected = true;
    // Neither founder nor moderator.
    net->selfRole = GM::Role::Member;
    QCOMPARE(act(Action().ban(keyOf(memberA))), Result::NotAllowed);
    // A moderator moderates neither a moderator, listed or kept, nor the founder; nobody
    // moderates themselves (rule 1). One such key stops the whole action.
    net->selfRole = GM::Role::Moderator;
    keep(keptModerator, Air::GroupRole::Moderator);
    QCOMPARE(act(Action().ban(keyOf(otherModerator))), Result::NotAllowed);
    QCOMPARE(act(Action().ban(keyOf(keptModerator))), Result::NotAllowed);
    QCOMPARE(act(Action().ban(keyOf(founder))), Result::NotAllowed);
    QCOMPARE(act(Action().ban(keyOf(self))), Result::NotAllowed);
    QCOMPARE(act(Action().ban(keyOf(memberA)).ban(keyOf(otherModerator))), Result::NotAllowed);
    // Nothing to do, a group that toxcore does not hold, no member.
    QCOMPARE(act(Action()), Result::NotAllowed);
    QCOMPARE(service->act(chatIdOf('\x01'), Action().ban(keyOf(memberA))), Result::NotAllowed);
    QCOMPARE(act(Action().ban(ToxPk())), Result::NotAllowed);
    // An entry that would not read: a text of id 0, a file whose id is not 32 bytes, or zeros.
    QCOMPARE(act(Action().ban(keyOf(memberA)).deleteText(keyOf(memberA), 0)), Result::Failed);
    QCOMPARE(act(Action().deleteFile(keyOf(memberA), QByteArray(31, '\x05'))), Result::Failed);
    QCOMPARE(act(Action().deleteFile(keyOf(memberA), QByteArray(32, '\0'))), Result::Failed);
    QCOMPARE(service->heldCount(net->chatId), 0);
    QVERIFY(net->sent.isEmpty());
    QCOMPARE(saves, 0);
    QCOMPARE(changes, 0);
    QVERIFY(taken.isEmpty());
    // A moderator moderates a member, listed or not, and an observer; the founder a moderator.
    QCOMPARE(act(Action().ban(keyOf(memberA)).ban(keyOf(notKept)).ban(keyOf(observer))),
             Result::Done);
    net->selfRole = GM::Role::Founder;
    QCOMPARE(act(Action().ban(keyOf(otherModerator)).ban(keyOf(keptModerator))), Result::Done);
    QCOMPARE(service->heldCount(net->chatId), 5);
}

void TestGroupModerationService::theBannedOfAnActionAreRemovedWhileListed()
{
    using Action = GroupModerationService::Action;
    net->selfRole = GM::Role::Founder;
    Action action;
    action.ban(keyOf(memberA)).ban(keyOf(notKept)).purge(keyOf(memberB));
    QCOMPARE(act(action), GroupModerationService::Result::Done);
    QVERIFY(net->removed.isEmpty());
    // The one listed of the bans: neither a key toxcore does not list nor one only purged.
    service->removeTheBanned(net->chatId, action);
    QCOMPARE(net->removed.size(), 1);
    QCOMPARE(net->removed.at(0), keyOf(memberA));
    // The founder's ban of a moderator removes them: toxcore makes them a member first.
    const Action moderatorBanned = Action().ban(keyOf(otherModerator));
    QCOMPARE(act(moderatorBanned), GroupModerationService::Result::Done);
    service->removeTheBanned(net->chatId, moderatorBanned);
    QCOMPARE(net->removed.size(), 2);
    QCOMPARE(net->removed.at(1), keyOf(otherModerator));
    // A ban lifted meanwhile removes nobody.
    net->list(memberA, GM::Role::Member);
    QCOMPARE(act(Action().unban(keyOf(memberA))), GroupModerationService::Result::Done);
    service->removeTheBanned(net->chatId, action);
    QCOMPARE(net->removed.size(), 2);
}

void TestGroupModerationService::aDeletedGroupForgetsItsEntriesAndItsAsks()
{
    hand(founder, GM::entriesPacket(GM::flagChange, {GM::Entry::ban(rawKey(memberA), now)}));
    QCOMPARE(service->heldCount(net->chatId), 1);
    const int told = changes;
    service->onDeleted(net->chatId);
    QCOMPARE(service->heldCount(net->chatId), 0);
    QCOMPARE(store->groupModerationHeld(net->chatId).count(), 0);
    QCOMPARE(changes, told + 1);
    // Nothing more to forget.
    service->onDeleted(net->chatId);
    QCOMPARE(changes, told + 1);

    // An ask that waits goes nowhere once the group is deleted, nor does the next.
    service->onSelfJoined(groupNumber);
    hand(founder, madeUpState(5));
    QCOMPARE(net->sent.size(), 1);
    hand(moderator, madeUpState(6));
    service->onDeleted(net->chatId);
    QTest::qWait(250);
    QCOMPARE(net->sent.size(), 1);
}

void TestGroupModerationService::theEntriesAreKeptWithTheStoreAndWhatDoesNotReadIsPassedOver()
{
    const GM::Entry ban = GM::Entry::ban(rawKey(memberA), now - 10);
    const GM::Store held =
        storeOf({ban, GM::Entry::deletionOfFile(rawKey(memberB), now - 5, QByteArray(32, '\x44'))});
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    // The store writes them and reads them back; another group holds none.
    Air::LocalStore again;
    again.load(store->save(), QDateTime::fromSecsSinceEpoch(now));
    QCOMPARE(again.groupModerationHeld(net->chatId).entries(), held.entries());
    QCOMPARE(again.groupModerationHeld(chatIdOf('\x01')).count(), 0);
    // Khandaq Community holds them too (rule 4); a chat id not of 32 bytes none.
    QVERIFY(again.holdGroupModeration(Air::Community::chatId(), held));
    QCOMPARE(again.groupModerationHeld(Air::Community::chatId()).count(), 2);
    QVERIFY(!again.holdGroupModeration(QByteArray(31, '\x01'), held));
    QCOMPARE(again.groupModerationHeld(QByteArray(31, '\x01')).count(), 0);
    // An empty store forgets them.
    QVERIFY(again.holdGroupModeration(net->chatId, GM::Store()));
    QCOMPARE(again.groupModerationHeld(net->chatId).count(), 0);
    QVERIFY(!again.forgetGroupModeration(net->chatId));
    QVERIFY(again.forgetGroupModeration(Air::Community::chatId()));
    QVERIFY(!again.forgetGroupModeration(Air::Community::chatId()));

    // Read back, an entry that does not read and a tail shorter than an entry are passed over.
    QByteArray bytes = ban.bytes();
    QByteArray otherKind = GM::Entry::ban(rawKey(memberB), now - 3).bytes();
    otherKind[0] = '\x09';
    bytes.append(otherKind);
    bytes.append(QByteArray(10, '\x01'));
    QJsonObject root = QJsonDocument::fromJson(store->save()).object();
    QJsonObject kept;
    kept.insert(Air::LocalStore::hashedKey(QString::fromLatin1(net->chatId.toHex())),
                QString::fromLatin1(bytes.toBase64()));
    root.insert(QStringLiteral("moderation"), kept);
    Air::LocalStore written;
    written.load(QJsonDocument(root).toJson(), QDateTime::fromSecsSinceEpoch(now));
    const GM::Store read = written.groupModerationHeld(net->chatId);
    QCOMPARE(read.count(), 1);
    QVERIFY(read.banned(keyOf(memberA).toString()));
}

void TestGroupModerationService::whatComesLiveFromABannedMemberIsNotTaken()
{
    using What = GM::What;
    const GM::Store held = storeOf({GM::Entry::ban(rawKey(memberA), now - 100),
                                    GM::Entry::deletionOfText(rawKey(memberB), now - 50, 7),
                                    GM::Entry::purge(rawKey(observer), now + 100)});
    QVERIFY(store->holdGroupModeration(net->chatId, held));
    const QByteArray none;
    // A banned member: no message, file, edit or reaction; their own delete is taken (rule 32).
    QVERIFY(!service->admitsLive(net->chatId, keyOf(memberA), What::Message, GM::anchorText,
                                 GM::textAnchor(5)));
    QVERIFY(!service->admitsLive(net->chatId, keyOf(memberA), What::File, GM::anchorFile,
                                 QByteArray(32, '\x05')));
    QVERIFY(!service->admitsLive(net->chatId, keyOf(memberA), What::Edit, GM::anchorNone, none));
    QVERIFY(
        !service->admitsLive(net->chatId, keyOf(memberA), What::Reaction, GM::anchorNone, none));
    QVERIFY(service->admitsLive(net->chatId, keyOf(memberA), What::Delete, GM::anchorText,
                                GM::textAnchor(5)));
    // A text that a deletion names; the other texts of its author are taken (rule 36).
    QVERIFY(!service->admitsLive(net->chatId, keyOf(memberB), What::Message, GM::anchorText,
                                 GM::textAnchor(7)));
    QVERIFY(service->admitsLive(net->chatId, keyOf(memberB), What::Message, GM::anchorText,
                                GM::textAnchor(8)));
    // A purge whose at is not before now keeps out what its author sends now.
    QVERIFY(!service->admitsLive(net->chatId, keyOf(observer), What::Message, GM::anchorText,
                                 GM::textAnchor(1)));
    // Another member's, and another group's.
    QVERIFY(service->admitsLive(net->chatId, keyOf(moderator), What::Message, GM::anchorText,
                                GM::textAnchor(5)));
    QVERIFY(service->admitsLive(chatIdOf('\x01'), keyOf(memberA), What::Message, GM::anchorText,
                                GM::textAnchor(5)));
}

QTEST_GUILESS_MAIN(TestGroupModerationService)
#include "groupmoderationservice_test.moc"
