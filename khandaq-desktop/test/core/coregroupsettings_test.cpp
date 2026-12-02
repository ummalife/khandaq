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
#include "src/model/air/airgroupsettings.h"

#include <QSignalSpy>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <cstdint>
#include <limits>

// KHANDAQ (parity GRP-05): the settings of a group the founder changes (docs/GROUP-SETTINGS.md), on
// cores that are never started: what toxcore takes, keeps in the save, and refuses. What a member
// learns of them, and a join with a password, need two nodes: test_core.
class TestCoreGroupSettings : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theFounderSetsThePassword();
    void theFounderSetsTheMemberLimit();
    void theFounderSetsWhoWritesAndWhoRenames();
    void theSettingsAreInTheSave();
    void nobodyElseSetsThem();
    void aGroupToxcoreDoesNotHaveHasNone();

private:
    ToxCorePtr makeCore(const QByteArray& savedata = QByteArray());
    // A group of this core's own; -1 when toxcore made none.
    static int found(Core& core);

    MockSettings settings;
    MockBootstrapListGenerator nodes;
};

ToxCorePtr TestCoreGroupSettings::makeCore(const QByteArray& savedata)
{
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    return Core::makeToxCore(savedata, settings, nodes, &error);
}

int TestCoreGroupSettings::found(Core& core)
{
    return core.createGroup(QStringLiteral("Settings"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
}

void TestCoreGroupSettings::initTestCase()
{
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);
}

void TestCoreGroupSettings::theFounderSetsThePassword()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = found(*core);
    QVERIFY(group >= 0);
    QCOMPARE(core->getGroupPassword(group), QString());
    QSignalSpy saves(core.get(), &Core::saveRequest);

    // As it is joined with: without the spaces around it.
    QVERIFY(core->setGroupPassword(group, QStringLiteral("  two words ")));
    QCOMPARE(core->getGroupPassword(group), QStringLiteral("two words"));
    QCOMPARE(saves.count(), 1);

    // 32 bytes fit; one more is refused, and the password stays what it was.
    const QString longest(Air::groupPasswordLimitBytes, QLatin1Char('x'));
    QVERIFY(core->setGroupPassword(group, longest));
    QCOMPARE(saves.count(), 2);
    QVERIFY(!core->setGroupPassword(group, longest + QLatin1Char('y')));
    QVERIFY(!core->setGroupPassword(group, QString(17, QChar(0x043F))));
    QCOMPARE(core->getGroupPassword(group), longest);
    QCOMPARE(saves.count(), 2);

    // An empty one takes it off, and so does one of spaces alone.
    QVERIFY(core->setGroupPassword(group, QString()));
    QCOMPARE(core->getGroupPassword(group), QString());
    QVERIFY(core->setGroupPassword(group, QStringLiteral("again")));
    QVERIFY(core->setGroupPassword(group, QStringLiteral("   ")));
    QCOMPARE(core->getGroupPassword(group), QString());
    QCOMPARE(saves.count(), 5);
}

void TestCoreGroupSettings::theFounderSetsTheMemberLimit()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = found(*core);
    QVERIFY(group >= 0);
    QVERIFY(core->getGroupPeerLimit(group) >= 1);
    QSignalSpy saves(core.get(), &Core::saveRequest);

    for (const int limit : {20, 1, Air::groupPeerLimitMax}) {
        QVERIFY(core->setGroupPeerLimit(group, limit));
        QCOMPARE(core->getGroupPeerLimit(group), limit);
    }
    QCOMPARE(saves.count(), 3);
    // toxcore takes 0, and lets nobody in then; 65536 would come round to it.
    for (const int limit : {0, -1, Air::groupPeerLimitMax + 1}) {
        QVERIFY(!core->setGroupPeerLimit(group, limit));
        QCOMPARE(core->getGroupPeerLimit(group), Air::groupPeerLimitMax);
    }
    QCOMPARE(saves.count(), 3);
}

void TestCoreGroupSettings::theFounderSetsWhoWritesAndWhoRenames()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = found(*core);
    QVERIFY(group >= 0);
    QSignalSpy saves(core.get(), &Core::saveRequest);

    for (const Tox_Group_Voice_State state :
         {TOX_GROUP_VOICE_STATE_MODERATOR, TOX_GROUP_VOICE_STATE_FOUNDER,
          TOX_GROUP_VOICE_STATE_ALL}) {
        QVERIFY(core->setGroupVoiceState(group, state));
        QVERIFY(core->getGroupVoiceState(group) == state);
    }
    for (const Tox_Group_Topic_Lock lock :
         {TOX_GROUP_TOPIC_LOCK_DISABLED, TOX_GROUP_TOPIC_LOCK_ENABLED}) {
        QVERIFY(core->setGroupTopicLock(group, lock));
        QVERIFY(core->getGroupTopicLock(group) == lock);
    }
    QCOMPARE(saves.count(), 5);
}

void TestCoreGroupSettings::theSettingsAreInTheSave()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = found(*core);
    QVERIFY(group >= 0);
    QVERIFY(core->setGroupPassword(group, QStringLiteral("secret")));
    QVERIFY(core->setGroupPeerLimit(group, 7));
    QVERIFY(core->setGroupVoiceState(group, TOX_GROUP_VOICE_STATE_MODERATOR));
    QVERIFY(core->setGroupTopicLock(group, TOX_GROUP_TOPIC_LOCK_DISABLED));
    const QByteArray chatId =
        core->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    const QByteArray save = core->getToxSaveData();
    core.reset();

    const ToxCorePtr next = makeCore(save);
    QVERIFY(next);
    Tox_Err_Group_State_Queries error;
    const uint32_t number = tox_group_by_chat_id(
        next->getTox(), reinterpret_cast<const uint8_t*>(chatId.constData()), &error);
    QVERIFY(error == TOX_ERR_GROUP_STATE_QUERIES_OK);
    QCOMPARE(next->getGroupPassword(static_cast<int>(number)), QStringLiteral("secret"));
    QCOMPARE(next->getGroupPeerLimit(static_cast<int>(number)), 7);
    QVERIFY(next->getGroupVoiceState(static_cast<int>(number)) == TOX_GROUP_VOICE_STATE_MODERATOR);
    QVERIFY(next->getGroupTopicLock(static_cast<int>(number)) == TOX_GROUP_TOPIC_LOCK_DISABLED);
}

void TestCoreGroupSettings::nobodyElseSetsThem()
{
    // A group of another node joined by its ID: we are a member in it.
    ToxCorePtr founder = makeCore();
    QVERIFY(founder);
    const int founded = found(*founder);
    QVERIFY(founded >= 0);
    const QByteArray chatId =
        founder->getGroupPersistentId(static_cast<uint32_t>(founded)).getByteArray();
    founder.reset();
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const uint32_t number = core->joinGroupByChatId(chatId);
    QVERIFY(number != std::numeric_limits<uint32_t>::max());
    const int group = static_cast<int>(number);
    const int limit = core->getGroupPeerLimit(group);
    const bool lockedBefore = core->getGroupTopicLock(group) == TOX_GROUP_TOPIC_LOCK_ENABLED;
    const Tox_Group_Voice_State voiceBefore = core->getGroupVoiceState(group);
    QSignalSpy saves(core.get(), &Core::saveRequest);

    QVERIFY(!core->setGroupPassword(group, QStringLiteral("mine")));
    QVERIFY(!core->setGroupPeerLimit(group, limit == 5 ? 6 : 5));
    QVERIFY(!core->setGroupVoiceState(group, voiceBefore == TOX_GROUP_VOICE_STATE_FOUNDER
                                                 ? TOX_GROUP_VOICE_STATE_ALL
                                                 : TOX_GROUP_VOICE_STATE_FOUNDER));
    QVERIFY(!core->setGroupTopicLock(group, lockedBefore ? TOX_GROUP_TOPIC_LOCK_DISABLED
                                                         : TOX_GROUP_TOPIC_LOCK_ENABLED));
    QCOMPARE(core->getGroupPassword(group), QString());
    QCOMPARE(core->getGroupPeerLimit(group), limit);
    QVERIFY(core->getGroupVoiceState(group) == voiceBefore);
    QCOMPARE(saves.count(), 0);
}

void TestCoreGroupSettings::aGroupToxcoreDoesNotHaveHasNone()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int unknown = 99;
    QCOMPARE(core->getGroupPassword(unknown), QString());
    QCOMPARE(core->getGroupPeerLimit(unknown), 0);
    QVERIFY(!core->setGroupPassword(unknown, QStringLiteral("secret")));
    QVERIFY(!core->setGroupPeerLimit(unknown, 5));
    QVERIFY(!core->groupTakesPassword(QByteArray()));
    QVERIFY(!core->groupTakesPassword(QByteArray(TOX_GROUP_CHAT_ID_SIZE, 'x')));
}

QTEST_GUILESS_MAIN(TestCoreGroupSettings)
#include "coregroupsettings_test.moc"
