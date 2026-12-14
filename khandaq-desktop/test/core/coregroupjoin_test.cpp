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
#include "src/model/air/airgroupleave.h"
#include "src/model/air/airgroupsettings.h"
#include "src/model/groupinvite.h"

#include <QMutex>
#include <QSignalSpy>
#include <QStringList>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <cstdint>
#include <limits>

namespace {
/** The number of the instance toxcore holds of the group, synced or not, or UINT32_MAX. */
uint32_t numberOf(const Core& core, const QByteArray& chatId)
{
    Tox_Err_Group_State_Queries error;
    const uint32_t number = tox_group_by_chat_id(
        core.getTox(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
    return error == TOX_ERR_GROUP_STATE_QUERIES_OK ? number : std::numeric_limits<uint32_t>::max();
}

bool hasGroup(const Core& core, const QByteArray& chatId)
{
    return numberOf(core, chatId) != std::numeric_limits<uint32_t>::max();
}

QByteArray chatIdOf(const Core& core, int group)
{
    return core.getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
}
} // namespace

// 0.2.56: a group joined by its ID, on cores that are never started unless a test says so: such a
// group never finds a member, and so never syncs. toxcore saves a group only once it synced, so
// the profile keeps the chat ids of those joins, and the next start joins them again. An
// invitation into such a group replaces it; one into a group that synced opens that group.
class TestCoreGroupJoin : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void aGroupJoinedByItsIdIsKeptUntilItSyncs();
    void theNextStartJoinsItAgain();
    void aKeptJoinThatToxcoreLoadedIsForgotten();
    void aGroupLeftBeforeItSyncsIsForgotten();
    void theGroupsLoadWithTheOnesJoinedAgain();
    void aGroupLoadedAtAStartIsNotOneCreatedHere();
    void anInvitationFromAnInviterAwayKeepsAGroupThatNeverSynced();
    void anInvitationWeAskedForLeavesNoGroupTheJoinKeeps();
    void anInvitationIntoAGroupWeLeaveThatToxcoreRefusesIsSaid();
    void aGroupBegunForAnInvitationFromAnInviterAwayIsLeft();
    void anInvitationIntoAGroupThatSyncedOpensIt();
    void aJoinKeepsItsPasswordUntilTheGroupIsLeft();
    void theNextStartJoinsItAgainWithItsPassword();
    void anotherPasswordJoinsAGroupThatNeverSyncedAgain();
    void aPasswordTooLongJoinsNothing();
    void aPasswordDoesNotReplaceAGroupWeAreIn();
    void aRefusalForThePasswordDropsTheOneHeld();
    void aJoinAfterEnterPasswordWaitsAgainAfterAStart();
    void aGroupLeftWhileItsJoinWaitsKeepsNothing();
    void theSamePasswordEnteredAfterARefusalJoinsAgain();

private:
    ToxCorePtr makeCore(const QByteArray& savedata = QByteArray());
    // The chat id of a group that another node founded.
    QByteArray foundGroup();
    /** KHANDAQ (GRP-10): the members refuse the group for our password, as toxcore tells it. */
    static void refuseForPassword(Core& core, uint32_t number);

    MockSettings settings;
    MockBootstrapListGenerator nodes;
};

ToxCorePtr TestCoreGroupJoin::makeCore(const QByteArray& savedata)
{
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    return Core::makeToxCore(savedata, settings, nodes, &error);
}

QByteArray TestCoreGroupJoin::foundGroup()
{
    const ToxCorePtr founder = makeCore();
    if (!founder) {
        return QByteArray();
    }
    const int group = founder->createGroup(QStringLiteral("Join"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    return group < 0 ? QByteArray() : chatIdOf(*founder, group);
}

void TestCoreGroupJoin::initTestCase()
{
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);
}

void TestCoreGroupJoin::aGroupJoinedByItsIdIsKeptUntilItSyncs()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QSignalSpy kept(core.get(), &Core::unsyncedGroupJoinsChanged);

    QVERIFY(core->joinGroupByChatId(chatId) != std::numeric_limits<uint32_t>::max());

    const QString stored = Air::PendingGroupLeaves::store({chatId});
    QCOMPARE(kept.count(), 1);
    QCOMPARE(kept.at(0).at(0).toString(), stored);
    QCOMPARE(core->getUnsyncedGroupJoins(), stored);
    // Joining it again keeps it once.
    QVERIFY(core->joinGroupByChatId(chatId) != std::numeric_limits<uint32_t>::max());
    QCOMPARE(kept.count(), 1);
    QCOMPARE(core->getUnsyncedGroupJoins(), stored);

    // toxcore does not save it: without the profile, the next start has no such group.
    const ToxCorePtr next = makeCore(core->getToxSaveData());
    QVERIFY(next);
    QVERIFY(!hasGroup(*next, chatId));
}

void TestCoreGroupJoin::theNextStartJoinsItAgain()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QVERIFY(core->joinGroupByChatId(chatId) != std::numeric_limits<uint32_t>::max());
    const QString stored = core->getUnsyncedGroupJoins();
    const QByteArray save = core->getToxSaveData();
    core.reset();

    ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    QSignalSpy kept(next.get(), &Core::unsyncedGroupJoinsChanged);
    next->rejoinStoredGroups(stored);

    // Joined again, and kept until it syncs: nothing changed for the profile.
    QVERIFY(hasGroup(*next, chatId));
    QCOMPARE(next->getUnsyncedGroupJoins(), stored);
    QCOMPARE(kept.count(), 0);
    // Nothing kept, nothing to join.
    const ToxCorePtr fresh = makeCore();
    QVERIFY(fresh);
    QSignalSpy freshKept(fresh.get(), &Core::unsyncedGroupJoinsChanged);
    fresh->rejoinStoredGroups(QString());
    QCOMPARE(freshKept.count(), 0);
    QCOMPARE(fresh->getUnsyncedGroupJoins(), QString());
}

void TestCoreGroupJoin::aKeptJoinThatToxcoreLoadedIsForgotten()
{
    // A group in the save synced before the app closed: toxcore loads it, and it is not joined
    // again. Here the node founded it, which syncs it at once.
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Synced"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QByteArray chatId = chatIdOf(*core, group);
    const QByteArray save = core->getToxSaveData();
    core.reset();

    ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    QVERIFY(hasGroup(*next, chatId));
    QSignalSpy kept(next.get(), &Core::unsyncedGroupJoinsChanged);
    next->rejoinStoredGroups(Air::PendingGroupLeaves::store({chatId}));

    QCOMPARE(kept.count(), 1);
    QCOMPARE(kept.at(0).at(0).toString(), QString());
    QCOMPARE(next->getUnsyncedGroupJoins(), QString());
}

void TestCoreGroupJoin::aGroupLeftBeforeItSyncsIsForgotten()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t number = core->joinGroupByChatId(chatId);
    QVERIFY(number != std::numeric_limits<uint32_t>::max());
    QSignalSpy kept(core.get(), &Core::unsyncedGroupJoinsChanged);

    core->removeGroup(static_cast<int>(number));

    // The next start does not join it again.
    QCOMPARE(kept.count(), 1);
    QCOMPARE(kept.at(0).at(0).toString(), QString());
    QCOMPARE(core->getUnsyncedGroupJoins(), QString());
}

void TestCoreGroupJoin::theGroupsLoadWithTheOnesJoinedAgain()
{
    // toxcore lists only the groups it saves (tox_group_get_grouplist): the loop of the node shows
    // the one joined again as well, at its start. Its thread tells them, so the names it gives are
    // kept under a lock until it stops.
    QMutex shownLock;
    QList<QByteArray> shown;
    QStringList titles;
    const QByteArray joinedId = foundGroup();
    QCOMPARE(joinedId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int founded = core->createGroup(QStringLiteral("Own"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(founded >= 0);
    const QByteArray foundedId = chatIdOf(*core, founded);
    QVERIFY(core->joinGroupByChatId(joinedId) != std::numeric_limits<uint32_t>::max());
    const QString stored = core->getUnsyncedGroupJoins();
    const QByteArray save = core->getToxSaveData();
    core.reset();

    ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    next->rejoinStoredGroups(stored);
    // GroupId is not registered for a queued connection in this test.
    connect(next.get(), &Core::emptyGroupCreated, this,
            [&](uint32_t, const GroupId& groupId, const QString& title) {
                const QMutexLocker locker{&shownLock};
                shown.append(groupId.getByteArray());
                titles.append(title);
            },
            Qt::DirectConnection);
    const auto shownCount = [&] {
        const QMutexLocker locker{&shownLock};
        return shown.size();
    };

    next->start();

    QTRY_COMPARE_WITH_TIMEOUT(shownCount(), 2, 5000);
    next.reset();
    QVERIFY(shown.contains(foundedId));
    QVERIFY(shown.contains(joinedId));
    // A group that did not sync has no name yet: it shows with the start of its key.
    QVERIFY(!titles.contains(QString()));
}

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10 rule 2): a group created here is said so once;
 * the same group loaded at the next start is told as held (emptyGroupCreated) and never as created
 * here, so the default timer does not come back to it at each start.
 */
void TestCoreGroupJoin::aGroupLoadedAtAStartIsNotOneCreatedHere()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QSignalSpy created(core.get(), &Core::groupCreatedHere);
    const int founded = core->createGroup(QStringLiteral("Own"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(founded >= 0);
    QCOMPARE(created.count(), 1);
    QCOMPARE(created.first().first().toInt(), founded);
    const QByteArray foundedId = chatIdOf(*core, founded);
    const QByteArray save = core->getToxSaveData();
    core.reset();

    ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    QMutex lock;
    QList<QByteArray> shown;
    int createdAgain = 0;
    // GroupId is not registered for a queued connection in this test.
    connect(next.get(), &Core::emptyGroupCreated, this,
            [&](uint32_t, const GroupId& groupId, const QString&) {
                const QMutexLocker locker{&lock};
                shown.append(groupId.getByteArray());
            },
            Qt::DirectConnection);
    connect(next.get(), &Core::groupCreatedHere, this,
            [&](int) {
                const QMutexLocker locker{&lock};
                ++createdAgain;
            },
            Qt::DirectConnection);
    next->start();
    QTRY_COMPARE_WITH_TIMEOUT(([&] {
                                  const QMutexLocker locker{&lock};
                                  return shown.size();
                              }()),
                              1, 5000);
    next.reset();
    QVERIFY(shown.contains(foundedId));
    QCOMPARE(createdAgain, 0);
}

/**
 * An invitation kept with the profile from before the join would replace the group (toxcore would
 * take it beside the group it has), but toxcore refuses an invitation while its inviter is away or
 * is no friend: the group would go for nothing, its row with it. It stays, and the invitation is
 * refused at once, its card kept for another try. The replacement, by an inviter who is online,
 * is in test_core.
 */
void TestCoreGroupJoin::anInvitationFromAnInviterAwayKeepsAGroupThatNeverSynced()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t stuck = core->joinGroupByChatId(chatId);
    QVERIFY(stuck != std::numeric_limits<uint32_t>::max());
    const QString kept = core->getUnsyncedGroupJoins();
    QVector<int> joined;
    connect(core.get(), &Core::groupJoined, this, [&joined](int number) { joined.append(number); });
    QSignalSpy failed(core.get(), &Core::groupInviteAcceptFailed);

    // From nobody among the friends, then from a friend, who is away: these cores are not started.
    const GroupInvite invite(0, chatId + QByteArray(32, '\0'), QStringLiteral("Join"));
    QCOMPARE(core->joinGroupchat(invite), std::numeric_limits<uint32_t>::max());
    core->acceptFriendRequest(makeCore()->getSelfPublicKey());
    QCOMPARE(core->joinGroupchat(invite), std::numeric_limits<uint32_t>::max());

    core->leavePendingGroupsNow();
    QCOMPARE(numberOf(*core, chatId), stuck);
    QCOMPARE(failed.count(), 0);
    QVERIFY(joined.isEmpty());
    QCOMPARE(core->getUnsyncedGroupJoins(), kept);
}

/**
 * KHANDAQ (inbox #105): the invitation we asked our friends for when we joined the group by its ID
 * goes through the same join, with no card. The join alone leaves the group, or keeps it: it was
 * left before the join as well, and went even when the join kept it.
 */
void TestCoreGroupJoin::anInvitationWeAskedForLeavesNoGroupTheJoinKeeps()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    // A friend, who is away: these cores are not started.
    core->acceptFriendRequest(makeCore()->getSelfPublicKey());
    const uint32_t stuck = core->joinGroupByChatId(chatId);
    QVERIFY(stuck != std::numeric_limits<uint32_t>::max());
    const QString kept = core->getUnsyncedGroupJoins();
    int cards = 0;
    connect(core.get(), &Core::groupInviteReceived, this, [&cards] { ++cards; });

    const QByteArray data = chatId + QByteArray(32, '\0');
    const QByteArray name("Join");
    Core::onGroupInvite(core->getTox(), 0, reinterpret_cast<const uint8_t*>(data.constData()),
                        static_cast<size_t>(data.size()),
                        reinterpret_cast<const uint8_t*>(name.constData()),
                        static_cast<size_t>(name.size()), core.get());
    QCOMPARE(cards, 0);

    // At its next turn toxcore lets go of the groups that were left: the other alone.
    const int other = core->createGroup(QStringLiteral("Other"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(other >= 0);
    core->removeGroup(other);
    core->leavePendingGroupsNow();
    QCOMPARE(static_cast<int>(tox_group_get_number_groups(core->getTox())), 0);
    QCOMPARE(numberOf(*core, chatId), stuck);
    QCOMPARE(core->getUnsyncedGroupJoins(), kept);
}

void TestCoreGroupJoin::anInvitationIntoAGroupWeLeaveThatToxcoreRefusesIsSaid()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Left"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QByteArray chatId = chatIdOf(*core, group);
    // Nobody else is in it: it is left at once, and toxcore lets go of it at its next turn.
    core->removeGroup(group);
    QSignalSpy failed(core.get(), &Core::groupInviteAcceptFailed);

    const GroupInvite invite(0, chatId + QByteArray(32, '\0'), QStringLiteral("Left"));
    QCOMPARE(core->joinGroupchat(invite), static_cast<uint32_t>(group));
    QCOMPARE(failed.count(), 0);
    core->leavePendingGroupsNow();
    QVERIFY(!hasGroup(*core, chatId));
    QCOMPARE(failed.count(), 1);
    QCOMPARE(failed.at(0).at(0).toByteArray(), chatId);
}

void TestCoreGroupJoin::aGroupBegunForAnInvitationFromAnInviterAwayIsLeft()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    // A friend, who is away: these cores are not started.
    core->acceptFriendRequest(makeCore()->getSelfPublicKey());

    // toxcore cannot tell the inviter, refuses the invitation, and keeps the group it began.
    const GroupInvite invite(0, chatId + QByteArray(32, '\0'), QStringLiteral("Join"));
    QCOMPARE(core->joinGroupchat(invite), std::numeric_limits<uint32_t>::max());
    core->leavePendingGroupsNow();
    QVERIFY(!hasGroup(*core, chatId));
    QCOMPARE(static_cast<int>(tox_group_get_number_groups(core->getTox())), 0);
}

void TestCoreGroupJoin::anInvitationIntoAGroupThatSyncedOpensIt()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Synced"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QByteArray chatId = chatIdOf(*core, group);
    QVector<int> joined;
    connect(core.get(), &Core::groupJoined, this, [&joined](int number) { joined.append(number); });

    // It holds our place in the group: it stays, and opens as a join by its ID does.
    const GroupInvite invite(0, chatId + QByteArray(32, '\0'), QStringLiteral("Synced"));
    QCOMPARE(core->joinGroupchat(invite), static_cast<uint32_t>(group));
    QCOMPARE(joined, QVector<int>{group});
    core->leavePendingGroupsNow();
    QVERIFY(hasGroup(*core, chatId));
    QCOMPARE(chatIdOf(*core, group), chatId);
    QCOMPARE(static_cast<int>(tox_group_get_number_groups(core->getTox())), 1);
}

/** KHANDAQ (parity GRP-05): the key we have in the group: each join makes another. */
static QByteArray selfKeyIn(const Core& core, uint32_t group)
{
    return core.getGroupSelfPublicKey(static_cast<int>(group)).getByteArray();
}

void TestCoreGroupJoin::aJoinKeepsItsPasswordUntilTheGroupIsLeft()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QSignalSpy kept(core.get(), &Core::unsyncedGroupPasswordsChanged);

    const uint32_t number = core->joinGroupByChatId(chatId, QStringLiteral(" secret "));
    QVERIFY(number != std::numeric_limits<uint32_t>::max());

    // toxcore joins with it, and the profile keeps it: without the spaces around it.
    QCOMPARE(core->getGroupPassword(static_cast<int>(number)), QStringLiteral("secret"));
    const QString stored = Air::GroupPasswords::store({{chatId, QByteArray("secret")}});
    QCOMPARE(kept.count(), 1);
    QCOMPARE(kept.at(0).at(0).toString(), stored);
    QCOMPARE(core->getUnsyncedGroupPasswords(), stored);

    core->removeGroup(static_cast<int>(number));
    QCOMPARE(kept.count(), 2);
    QCOMPARE(kept.at(1).at(0).toString(), QString());
    QCOMPARE(core->getUnsyncedGroupPasswords(), QString());
}

void TestCoreGroupJoin::theNextStartJoinsItAgainWithItsPassword()
{
    const QByteArray chatId = foundGroup();
    const QByteArray open = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    QCOMPARE(open.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QVERIFY(core->joinGroupByChatId(chatId, QStringLiteral("secret"))
            != std::numeric_limits<uint32_t>::max());
    QVERIFY(core->joinGroupByChatId(open) != std::numeric_limits<uint32_t>::max());
    const QString joins = core->getUnsyncedGroupJoins();
    const QString passwords = core->getUnsyncedGroupPasswords();
    const QByteArray save = core->getToxSaveData();
    core.reset();

    ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    QSignalSpy kept(next.get(), &Core::unsyncedGroupPasswordsChanged);
    next->rejoinStoredGroups(joins, passwords);
    QCOMPARE(next->getGroupPassword(static_cast<int>(numberOf(*next, chatId))),
             QStringLiteral("secret"));
    QCOMPARE(next->getGroupPassword(static_cast<int>(numberOf(*next, open))), QString());
    QCOMPARE(next->getUnsyncedGroupPasswords(), passwords);
    QCOMPARE(kept.count(), 0);

    // A password of a group that is not joined again is kept no more.
    ToxCorePtr other = makeCore();
    QVERIFY(other);
    QSignalSpy otherKept(other.get(), &Core::unsyncedGroupPasswordsChanged);
    other->rejoinStoredGroups(QString(), passwords);
    QCOMPARE(otherKept.count(), 1);
    QCOMPARE(otherKept.at(0).at(0).toString(), QString());
}

void TestCoreGroupJoin::anotherPasswordJoinsAGroupThatNeverSyncedAgain()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t first = core->joinGroupByChatId(chatId);
    QVERIFY(first != std::numeric_limits<uint32_t>::max());
    const QByteArray firstKey = selfKeyIn(*core, first);
    const QString joins = core->getUnsyncedGroupJoins();
    QVector<int> joined;
    connect(core.get(), &Core::groupJoined, this, [&joined](int number) { joined.append(number); });
    QSignalSpy failed(core.get(), &Core::groupRejoinFailed);

    // The same password, and none, join nothing again.
    QCOMPARE(core->joinGroupByChatId(chatId), first);
    core->leavePendingGroupsNow();
    QCOMPARE(selfKeyIn(*core, numberOf(*core, chatId)), firstKey);

    // Another one does, at the next turn of toxcore: it takes a password only as a join begins.
    joined.clear();
    QCOMPARE(core->joinGroupByChatId(chatId, QStringLiteral("secret")), first);
    QVERIFY(joined.isEmpty());
    core->leavePendingGroupsNow();
    const uint32_t second = numberOf(*core, chatId);
    QVERIFY(second != std::numeric_limits<uint32_t>::max());
    QCOMPARE(joined, QVector<int>{static_cast<int>(second)});
    QVERIFY(selfKeyIn(*core, second) != firstKey);
    QCOMPARE(core->getGroupPassword(static_cast<int>(second)), QStringLiteral("secret"));
    QCOMPARE(core->getUnsyncedGroupJoins(), joins);
    QCOMPARE(core->getUnsyncedGroupPasswords(),
             Air::GroupPasswords::store({{chatId, QByteArray("secret")}}));
    QCOMPARE(failed.count(), 0);

    // And again with that one: nothing to do.
    const QByteArray secondKey = selfKeyIn(*core, second);
    QCOMPARE(core->joinGroupByChatId(chatId, QStringLiteral("secret ")), second);
    core->leavePendingGroupsNow();
    QCOMPARE(selfKeyIn(*core, numberOf(*core, chatId)), secondKey);
}

void TestCoreGroupJoin::aPasswordTooLongJoinsNothing()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QCOMPARE(core->joinGroupByChatId(chatId, QString(Air::groupPasswordLimitBytes + 1,
                                                     QLatin1Char('x'))),
             std::numeric_limits<uint32_t>::max());
    QVERIFY(!hasGroup(*core, chatId));
    QCOMPARE(core->getUnsyncedGroupJoins(), QString());
    const QString longest(Air::groupPasswordLimitBytes, QLatin1Char('x'));
    const uint32_t number = core->joinGroupByChatId(chatId, longest);
    QVERIFY(number != std::numeric_limits<uint32_t>::max());
    const QByteArray key = selfKeyIn(*core, number);

    // Nor does one too long let go of the join we have.
    QSignalSpy failed(core.get(), &Core::groupRejoinFailed);
    QCOMPARE(core->joinGroupByChatId(chatId, longest + QLatin1Char('y')),
             std::numeric_limits<uint32_t>::max());
    core->leavePendingGroupsNow();
    QCOMPARE(failed.count(), 0);
    QCOMPARE(selfKeyIn(*core, numberOf(*core, chatId)), key);
    QCOMPARE(core->getUnsyncedGroupPasswords(),
             Air::GroupPasswords::store({{chatId, longest.toUtf8()}}));
}

void TestCoreGroupJoin::aPasswordDoesNotReplaceAGroupWeAreIn()
{
    // A group we are in that is only offline has nothing to be joined again for: a new join would
    // come as a new member, without our role.
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Ours"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QByteArray chatId = chatIdOf(*core, group);
    QCOMPARE(core->joinGroupByChatId(chatId, QStringLiteral("secret")),
             static_cast<uint32_t>(group));
    core->leavePendingGroupsNow();
    QCOMPARE(numberOf(*core, chatId), static_cast<uint32_t>(group));
    QVERIFY(core->getGroupSelfRole(group) == TOX_GROUP_ROLE_FOUNDER);
    QCOMPARE(core->getUnsyncedGroupPasswords(), QString());
    // KHANDAQ (GRP-10): its shared state is here; a join by its ID that found nobody has none.
    QVERIFY(core->groupSyncedHere(chatId));
    const QByteArray other = foundGroup();
    QVERIFY(core->joinGroupByChatId(other) != std::numeric_limits<uint32_t>::max());
    QVERIFY(!core->groupSyncedHere(other));
}

void TestCoreGroupJoin::refuseForPassword(Core& core, uint32_t number)
{
    const QMutexLocker locker{&core.getCoreLoopLock()};
    Core::onGroupJoinFail(core.getTox(), number, TOX_GROUP_JOIN_FAIL_INVALID_PASSWORD, &core);
}

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 2, rule 6, and section 4, rule 9.2): a password
 * the members refused is kept no more; a refusal for another reason keeps it.
 */
void TestCoreGroupJoin::aRefusalForThePasswordDropsTheOneHeld()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t number = core->joinGroupByChatId(chatId, QStringLiteral("wrong"));
    QVERIFY(number != std::numeric_limits<uint32_t>::max());
    QSignalSpy kept(core.get(), &Core::unsyncedGroupPasswordsChanged);
    {
        const QMutexLocker locker{&core->getCoreLoopLock()};
        Core::onGroupJoinFail(core->getTox(), number, TOX_GROUP_JOIN_FAIL_PEER_LIMIT, core.get());
    }
    QCOMPARE(kept.count(), 0);
    QCOMPARE(core->getUnsyncedGroupPasswords(),
             Air::GroupPasswords::store({{chatId, QByteArray("wrong")}}));
    refuseForPassword(*core, number);
    QCOMPARE(kept.count(), 1);
    QCOMPARE(kept.at(0).at(0).toString(), QString());
    QCOMPARE(core->getUnsyncedGroupPasswords(), QString());
    // The join itself is kept: the next start asks again (rule 2).
    QVERIFY(!core->getUnsyncedGroupJoins().isEmpty());
    QVERIFY(core->groupTakesPassword(chatId));
}

/**
 * KHANDAQ (GRP-10, rules 9.3 to 9.6): Enter password after a refusal joins the group by its ID with
 * the password, and that join waits for an invitation; the profile keeps it, and the next start
 * joins again with the password and waits again. An invitation into the group is then the answer
 * the join waits for: no card. Another profile that did not join keeps nothing of it.
 */
void TestCoreGroupJoin::aJoinAfterEnterPasswordWaitsAgainAfterAStart()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t first = core->joinGroupByChatId(chatId);
    QVERIFY(first != std::numeric_limits<uint32_t>::max());
    QVERIFY(!core->groupJoinWaits(chatId));
    refuseForPassword(*core, first);
    QSignalSpy waiting(core.get(), &Core::waitingGroupJoinsChanged);

    QCOMPARE(core->joinGroupByChatId(chatId, QStringLiteral("secret")), first);
    core->leavePendingGroupsNow();
    QString inviterKey = QStringLiteral("unset");
    QVERIFY(core->groupJoinWaits(chatId, &inviterKey));
    // Joined by its ID from the start, the line names no contact: it asks a member.
    QCOMPARE(inviterKey, QString());
    const QString stored = Air::WaitingGroupJoins::store({{chatId, QString()}});
    QCOMPARE(core->getWaitingGroupJoins(), stored);
    QCOMPARE(waiting.count(), 1);
    QCOMPARE(waiting.at(0).at(0).toString(), stored);
    const QString joins = core->getUnsyncedGroupJoins();
    const QString passwords = core->getUnsyncedGroupPasswords();
    QCOMPARE(passwords, Air::GroupPasswords::store({{chatId, QByteArray("secret")}}));
    const QByteArray save = core->getToxSaveData();
    core.reset();

    ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    QSignalSpy nextWaiting(next.get(), &Core::waitingGroupJoinsChanged);
    next->rejoinStoredGroups(joins, passwords, stored);
    QVERIFY(next->groupJoinWaits(chatId));
    QCOMPARE(next->getWaitingGroupJoins(), stored);
    QCOMPARE(nextWaiting.count(), 0);
    QCOMPARE(next->getGroupPassword(static_cast<int>(numberOf(*next, chatId))),
             QStringLiteral("secret"));
    int cards = 0;
    connect(next.get(), &Core::groupInviteReceived, this, [&cards] { ++cards; });
    const QByteArray data = chatId + QByteArray(32, '\0');
    const QByteArray name("Join");
    Core::onGroupInvite(next->getTox(), 0, reinterpret_cast<const uint8_t*>(data.constData()),
                        static_cast<size_t>(data.size()),
                        reinterpret_cast<const uint8_t*>(name.constData()),
                        static_cast<size_t>(name.size()), next.get());
    QCOMPARE(cards, 0);

    ToxCorePtr other = makeCore();
    QVERIFY(other);
    QSignalSpy otherWaiting(other.get(), &Core::waitingGroupJoinsChanged);
    other->rejoinStoredGroups(QString(), passwords, stored);
    QVERIFY(!other->groupJoinWaits(chatId));
    QCOMPARE(otherWaiting.count(), 1);
    QCOMPARE(otherWaiting.at(0).at(0).toString(), QString());
}

/** KHANDAQ (GRP-10, rule 9.6, the case i12): a group left while its join waits keeps nothing. */
void TestCoreGroupJoin::aGroupLeftWhileItsJoinWaitsKeepsNothing()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t first = core->joinGroupByChatId(chatId);
    QVERIFY(first != std::numeric_limits<uint32_t>::max());
    refuseForPassword(*core, first);
    QVERIFY(core->joinGroupByChatId(chatId, QStringLiteral("secret"))
            != std::numeric_limits<uint32_t>::max());
    core->leavePendingGroupsNow();
    QVERIFY(core->groupJoinWaits(chatId));

    core->removeGroup(static_cast<int>(numberOf(*core, chatId)));
    QVERIFY(!core->groupJoinWaits(chatId));
    QCOMPARE(core->getWaitingGroupJoins(), QString());
    QCOMPARE(core->getUnsyncedGroupPasswords(), QString());
    QCOMPARE(core->getUnsyncedGroupJoins(), QString());
}

/**
 * KHANDAQ (GRP-10, rule 9.3): Enter password after a refusal joins the group by its ID again with
 * what was typed, the password it was refused for too: the person asks for it again. Without a
 * refusal the same password joins nothing again (parity GRP-05).
 */
void TestCoreGroupJoin::theSamePasswordEnteredAfterARefusalJoinsAgain()
{
    const QByteArray chatId = foundGroup();
    QCOMPARE(chatId.size(), TOX_GROUP_CHAT_ID_SIZE);
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t first = core->joinGroupByChatId(chatId, QStringLiteral("secret"));
    QVERIFY(first != std::numeric_limits<uint32_t>::max());
    const QByteArray firstKey = selfKeyIn(*core, first);
    QCOMPARE(core->joinGroupByChatId(chatId, QStringLiteral("secret")), first);
    core->leavePendingGroupsNow();
    QCOMPARE(selfKeyIn(*core, numberOf(*core, chatId)), firstKey);

    refuseForPassword(*core, first);
    QCOMPARE(core->joinGroupByChatId(chatId, QStringLiteral("secret")), first);
    core->leavePendingGroupsNow();
    const uint32_t second = numberOf(*core, chatId);
    QVERIFY(second != std::numeric_limits<uint32_t>::max());
    QVERIFY(selfKeyIn(*core, second) != firstKey);
    QCOMPARE(core->getGroupPassword(static_cast<int>(second)), QStringLiteral("secret"));
    QVERIFY(core->groupJoinWaits(chatId));
}

QTEST_GUILESS_MAIN(TestCoreGroupJoin)
#include "coregroupjoin_test.moc"
