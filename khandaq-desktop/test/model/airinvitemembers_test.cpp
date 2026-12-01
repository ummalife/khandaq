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

#include "src/model/air/airinvitemembers.h"

#include "src/model/air/airgroup.h"
#include "src/model/air/airlocalstore.h"

#include <QtTest/QtTest>

using namespace Air;

namespace {
const QByteArray chatId(32, '\x11');
const QByteArray theirKey(32, '\x22');
const QByteArray ourKey(32, '\x33');
const QByteArray otherChatId(32, '\x44');
const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);

QString hexOf(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

/** Our key in the group of chatId, the only group we are in. */
QByteArray ourKeyIn(const QByteArray& asked)
{
    return asked == chatId ? ourKey : QByteArray();
}

bool read(const QByteArray& packet, GroupKeyTold* out = nullptr)
{
    GroupKeyTold ignored;
    return readGroupKeyPacket(packet, ourKeyIn, out ? out : &ignored);
}

bool routed(const QByteArray& packet)
{
    return isGroupKeyPacket(reinterpret_cast<const uint8_t*>(packet.constData()),
                            static_cast<size_t>(packet.size()));
}

LocalStore reloaded(const LocalStore& store)
{
    LocalStore copy;
    copy.load(store.save(), now);
    return copy;
}

InviteCandidate candidateFor(const QString& contactKey, const RosterMembers& listed,
                             const QString& keptKey)
{
    InviteCandidate candidate;
    candidate.friendId = 3;
    candidate.publicKey = contactKey;
    candidate.name = QStringLiteral("Bilal");
    candidate.online = true;
    candidate.alreadyMember = listed.hasContact(contactKey, keptKey);
    return candidate;
}
} // namespace

class TestAirInviteMembers : public QObject
{
    Q_OBJECT
private slots:
    void packetIsLaidOutAsTheContractSays();
    void everyClientBuildsTheSameBytes();
    void noPacketForAnIdOrKeyNotOf32Bytes();
    void readsBackWhatItBuilds();
    void dropsEachPacketTheContractDrops();
    void asksForOurKeyOnlyOnceTheShapeHolds();
    void routesOnlyItsOwnId();
    void ourKeyGoesOncePerContactAndGroupInAMinute();
    void aContactWhoseKeptKeyIsListedCannotBeChosen();
    void aContactTheExchangeFoundAmongTheListedCannotBeChosen();
    void theRosterHoldsTheMembersKnownHereOfflineToo();
    void theKeyIsKeptInPlaceOfAnEarlierOne();
    void theKeysGoWithTheContactAndWithTheGroup();
};

void TestAirInviteMembers::packetIsLaidOutAsTheContractSays()
{
    const QByteArray packet = groupKeyPacket(GroupKeyReason::Joined, chatId, theirKey);
    QCOMPARE(packet.size(), 69);
    QCOMPARE(packet.size(), static_cast<int>(groupKeyPacketSize));
    QCOMPARE(static_cast<int>(static_cast<uint8_t>(packet.at(0))), 162);
    QCOMPARE(packet.at(1), 'K');
    QCOMPARE(packet.at(2), 'Q');
    QCOMPARE(packet.at(3), '\x01');
    QCOMPARE(packet.at(4), '\x01');
    QCOMPARE(packet.mid(5, 32), chatId);
    QCOMPARE(packet.mid(37), theirKey);
    QCOMPARE(groupKeyPacket(GroupKeyReason::AlreadyMember, chatId, theirKey).at(4), '\x02');
}

void TestAirInviteMembers::everyClientBuildsTheSameBytes()
{
    // The vector of DESIGN-group-invite-members.md §2: Android and iOS test against the same bytes.
    const QByteArray packet = groupKeyPacket(GroupKeyReason::AlreadyMember, chatId, theirKey);
    QCOMPARE(hexOf(packet),
             QStringLiteral("A24B510102"
                            "1111111111111111111111111111111111111111111111111111111111111111"
                            "2222222222222222222222222222222222222222222222222222222222222222"));
    // Byte for byte.
    QCOMPARE(packet.size(), 69);
    const QByteArray head = QByteArray::fromHex("A24B510102");
    for (int at = 0; at < packet.size(); ++at) {
        const char expected = at < head.size() ? head.at(at) : at < 37 ? '\x11' : '\x22';
        QVERIFY2(packet.at(at) == expected, qPrintable(QStringLiteral("byte %1").arg(at)));
    }
    GroupKeyTold told;
    QVERIFY(read(packet, &told));
    QCOMPARE(told.why, GroupKeyReason::AlreadyMember);
    QCOMPARE(told.chatId, chatId);
    QCOMPARE(told.memberKey, theirKey);
}

void TestAirInviteMembers::noPacketForAnIdOrKeyNotOf32Bytes()
{
    QVERIFY(groupKeyPacket(GroupKeyReason::Joined, QByteArray(), theirKey).isEmpty());
    QVERIFY(groupKeyPacket(GroupKeyReason::Joined, chatId.left(31), theirKey).isEmpty());
    QVERIFY(groupKeyPacket(GroupKeyReason::Joined, chatId, theirKey + '\0').isEmpty());
    QVERIFY(groupKeyPacket(GroupKeyReason::Joined, chatId, QByteArray()).isEmpty());
}

void TestAirInviteMembers::readsBackWhatItBuilds()
{
    GroupKeyTold told;
    QVERIFY(read(groupKeyPacket(GroupKeyReason::Joined, chatId, theirKey), &told));
    QCOMPARE(told.why, GroupKeyReason::Joined);
    QCOMPARE(told.chatId, chatId);
    QCOMPARE(told.memberKey, theirKey);
    const QByteArray another(32, '\x5A');
    QVERIFY(read(groupKeyPacket(GroupKeyReason::AlreadyMember, chatId, another), &told));
    QCOMPARE(told.why, GroupKeyReason::AlreadyMember);
    QCOMPARE(told.memberKey, another);
}

void TestAirInviteMembers::dropsEachPacketTheContractDrops()
{
    const QByteArray packet = groupKeyPacket(GroupKeyReason::AlreadyMember, chatId, theirKey);
    QVERIFY(read(packet));

    // 1. a length of 68 or 70;
    QVERIFY(!read(packet.left(68)));
    QVERIFY(!read(packet + '\x22'));
    QVERIFY(!read(QByteArray()));
    // 2. another magic, version 02, or another id;
    QByteArray changed = packet;
    changed[1] = 'k';
    QVERIFY(!read(changed));
    changed = packet;
    changed[2] = 'R';
    QVERIFY(!read(changed));
    changed = packet;
    changed[3] = '\x02';
    QVERIFY(!read(changed));
    changed = packet;
    changed[0] = static_cast<char>(161);
    QVERIFY(!read(changed));
    // 3. why 00 or 03;
    changed = packet;
    changed[4] = '\x00';
    QVERIFY(!read(changed));
    changed[4] = '\x03';
    QVERIFY(!read(changed));
    // 4. a group we are not in;
    QVERIFY(!read(groupKeyPacket(GroupKeyReason::Joined, otherChatId, theirKey)));
    // 5. our own key in that group.
    QVERIFY(!read(groupKeyPacket(GroupKeyReason::Joined, chatId, ourKey)));

    // Nothing is read from a packet that is dropped, and nothing without a place to read it to.
    GroupKeyTold untouched;
    untouched.memberKey = QByteArrayLiteral("kept");
    QVERIFY(!read(packet.left(68), &untouched));
    QVERIFY(!read(groupKeyPacket(GroupKeyReason::Joined, chatId, ourKey), &untouched));
    QCOMPARE(untouched.memberKey, QByteArrayLiteral("kept"));
    QVERIFY(untouched.chatId.isEmpty());
    QVERIFY(!readGroupKeyPacket(packet, ourKeyIn, nullptr));
    QVERIFY(!readGroupKeyPacket(packet, nullptr, &untouched));
}

void TestAirInviteMembers::asksForOurKeyOnlyOnceTheShapeHolds()
{
    int asked = 0;
    const auto counted = [&asked](const QByteArray& asking) {
        ++asked;
        return ourKeyIn(asking);
    };
    GroupKeyTold told;
    const QByteArray packet = groupKeyPacket(GroupKeyReason::Joined, chatId, theirKey);
    QByteArray badWhy = packet;
    badWhy[4] = '\x03';
    QByteArray badVersion = packet;
    badVersion[3] = '\x02';
    QVERIFY(!readGroupKeyPacket(packet.left(68), counted, &told));
    QVERIFY(!readGroupKeyPacket(badVersion, counted, &told));
    QVERIFY(!readGroupKeyPacket(badWhy, counted, &told));
    QCOMPARE(asked, 0);
    QVERIFY(readGroupKeyPacket(packet, counted, &told));
    QCOMPARE(asked, 1);
}

void TestAirInviteMembers::routesOnlyItsOwnId()
{
    QVERIFY(routed(groupKeyPacket(GroupKeyReason::Joined, chatId, theirKey)));
    // Of any shape: Core drops a broken one rather than hand it to toxext.
    QVERIFY(routed(QByteArray(1, static_cast<char>(162))));
    QVERIFY(!routed(QByteArray(1, static_cast<char>(161))));
    QVERIFY(!routed(QByteArray(1, static_cast<char>(172))));
    QVERIFY(!routed(QByteArray()));
    QVERIFY(!isGroupKeyPacket(nullptr, 69));
}

void TestAirInviteMembers::ourKeyGoesOncePerContactAndGroupInAMinute()
{
    ContactGroupTimes sent(groupKeyRepeatMs);
    const QByteArray contact(32, '\x01');
    const QByteArray another(32, '\x02');
    QVERIFY(!sent.within(contact, chatId, 1000));
    sent.note(contact, chatId, 1000);
    QVERIFY(sent.within(contact, chatId, 1000));
    QVERIFY(sent.within(contact, chatId, 1000 + 59999));
    QVERIFY(!sent.within(contact, chatId, 1000 + 60000));
    // Another contact, or another group, is a pair of its own.
    QVERIFY(!sent.within(another, chatId, 1000));
    QVERIFY(!sent.within(contact, otherChatId, 1000));
    // Noted again, the minute starts again.
    sent.note(contact, chatId, 30000);
    QVERIFY(sent.within(contact, chatId, 1000 + 60000));
    // What is a minute old goes as the next pair is noted: asked as of its own time, it is gone.
    sent.note(another, otherChatId, 30000 + 60000);
    QVERIFY(!sent.within(contact, chatId, 30000));
    QVERIFY(sent.within(another, otherChatId, 30000 + 60000));

    // The notice of why 02 comes within two minutes of our invitation.
    ContactGroupTimes invited(groupKeyNoticeMs);
    invited.note(contact, chatId, 0);
    QVERIFY(invited.within(contact, chatId, 119999));
    QVERIFY(!invited.within(contact, chatId, 120000));
}

/** The test of the list the contract asks for (DESIGN-group-invite-members.md §6). */
void TestAirInviteMembers::aContactWhoseKeptKeyIsListedCannotBeChosen()
{
    const QString contact = QString(64, QLatin1Char('C'));
    const QString kept = hexOf(theirKey);
    RosterMembers listed;
    listed.memberKeys = {kept, QString(64, QLatin1Char('9'))};
    QVERIFY(listed.hasContact(contact, kept));
    const InviteCandidate inGroup = candidateFor(contact, listed, kept);
    QVERIFY(inGroup.alreadyMember);
    QVERIFY(!inGroup.canInvite());

    // They left, or were removed: the key is not listed, and they can be invited again.
    listed.memberKeys.remove(kept);
    QVERIFY(!listed.hasContact(contact, kept));
    const InviteCandidate gone = candidateFor(contact, listed, kept);
    QVERIFY(!gone.alreadyMember);
    QVERIFY(gone.canInvite());
    QVERIFY(!(gone == inGroup));
    // Without a key kept, nobody is in the group.
    QVERIFY(!listed.hasContact(contact, QString()));

    // The rows that can be chosen come first.
    InviteCandidate other = candidateFor(QString(64, QLatin1Char('D')), listed, QString());
    other.name = QStringLiteral("Zaid");
    other.friendId = 4;
    const QVector<InviteCandidate> arranged = arrangedInvites({inGroup, other}, QString());
    QCOMPARE(arranged.size(), 2);
    QCOMPARE(arranged.at(0).name, QStringLiteral("Zaid"));
    QVERIFY(arranged.at(1).alreadyMember);
}

void TestAirInviteMembers::aContactTheExchangeFoundAmongTheListedCannotBeChosen()
{
    const QString contact = QString(64, QLatin1Char('C'));
    RosterMembers listed;
    listed.memberKeys = {QString(64, QLatin1Char('9'))};
    listed.contactKeys = {contact};
    QVERIFY(listed.hasContact(contact, QString()));
    QVERIFY(!candidateFor(contact, listed, QString()).canInvite());
    QVERIFY(!listed.hasContact(QString(64, QLatin1Char('D')), QString()));
    QVERIFY(!listed.hasContact(QString(), QString()));
}

void TestAirInviteMembers::theRosterHoldsTheMembersKnownHereOfflineToo()
{
    // §3: a member the client lists, online or offline, including one this device knew that
    // toxcore does not list now (inbox #50).
    const QString selfKey = QString(64, QLatin1Char('A'));
    const QString onlineKey = QString(64, QLatin1Char('B'));
    const QString knownKey = QString(64, QLatin1Char('E'));
    GroupMember self;
    self.isSelf = true;
    self.publicKey = selfKey;
    GroupMember online;
    online.publicKey = onlineKey;
    online.online = true;
    KnownMember known;
    known.key = knownKey;
    // Nor does it matter how long ago they were seen (inbox #105).
    const QVector<GroupMember> members =
        withKnownMembers({self, online}, {known}, selfKey, groupRecentMs);
    QCOMPARE(members.size(), 3);
    QVERIFY(members.last().old);
    QVERIFY(!members.last().listed);

    const QString contact = QString(64, QLatin1Char('C'));
    const RosterMembers roster = rosterMembers(members, [&](const QString& memberKey) {
        return memberKey == onlineKey ? contact : QString();
    });
    QCOMPARE(roster.memberKeys, (QSet<QString>{onlineKey, knownKey}));
    QCOMPARE(roster.contactKeys, QSet<QString>{contact});
    // A contact whose kept key is the offline member's is in the group; our own key is nobody's.
    const QString another = QString(64, QLatin1Char('D'));
    QVERIFY(roster.hasContact(another, knownKey));
    QVERIFY(!roster.hasContact(another, selfKey));
    QVERIFY(roster.hasContact(contact, QString()));
    // Without the exchange only the kept keys tell.
    QCOMPARE(rosterMembers(members, nullptr).contactKeys, QSet<QString>{});
}

void TestAirInviteMembers::theKeyIsKeptInPlaceOfAnEarlierOne()
{
    LocalStore store;
    const QString group = hexOf(chatId);
    const QString contact = QString(64, QLatin1Char('C'));
    const QString key = hexOf(theirKey);
    QVERIFY(store.contactGroupKey(group, contact).isEmpty());
    QVERIFY(store.keepContactGroupKey(group, contact, key));
    QCOMPARE(store.contactGroupKey(group, contact), key);
    // The same key again changes nothing; keys in lower case are the same keys.
    QVERIFY(!store.keepContactGroupKey(group, contact, key));
    QVERIFY(!store.keepContactGroupKey(group.toLower(), contact.toLower(), key.toLower()));
    QCOMPARE(reloaded(store).contactGroupKey(group, contact), key);

    // A newer key takes the place of the old one; another pair is kept beside it.
    const QString newer = QString(64, QLatin1Char('5'));
    QVERIFY(store.keepContactGroupKey(group, contact, newer));
    QCOMPARE(store.contactGroupKey(group, contact), newer);
    const QString otherGroup = hexOf(otherChatId);
    QVERIFY(store.keepContactGroupKey(otherGroup, contact, key));
    const LocalStore copy = reloaded(store);
    QCOMPARE(copy.contactGroupKey(group, contact), newer);
    QCOMPARE(copy.contactGroupKey(otherGroup, contact), key);

    // Only keys are kept.
    QVERIFY(!store.keepContactGroupKey(group.left(63), contact, key));
    QVERIFY(!store.keepContactGroupKey(group, QStringLiteral("Bilal"), key));
    QVERIFY(!store.keepContactGroupKey(group, contact, QString()));
    QCOMPARE(store.contactGroupKey(group, contact), newer);
}

void TestAirInviteMembers::theKeysGoWithTheContactAndWithTheGroup()
{
    LocalStore store;
    const QString group = hexOf(chatId);
    const QString otherGroup = hexOf(otherChatId);
    const QString contact = QString(64, QLatin1Char('C'));
    const QString another = QString(64, QLatin1Char('D'));
    const QString key = hexOf(theirKey);
    QVERIFY(store.keepContactGroupKey(group, contact, key));
    QVERIFY(store.keepContactGroupKey(otherGroup, contact, key));
    QVERIFY(store.keepContactGroupKey(group, another, QString(64, QLatin1Char('7'))));

    // Removing the contact removes theirs.
    QVERIFY(store.forget(contact));
    QVERIFY(store.contactGroupKey(group, contact).isEmpty());
    QVERIFY(store.contactGroupKey(otherGroup, contact).isEmpty());
    QVERIFY(!store.contactGroupKey(group, another).isEmpty());

    // Leaving or deleting the group removes the group's.
    QVERIFY(store.keepContactGroupKey(otherGroup, another, key));
    QVERIFY(store.forgetGroup(group));
    QVERIFY(store.contactGroupKey(group, another).isEmpty());
    QCOMPARE(store.contactGroupKey(otherGroup, another), key);
    QCOMPARE(reloaded(store).contactGroupKey(otherGroup, another), key);
    QVERIFY(reloaded(store).contactGroupKey(group, another).isEmpty());
}

QTEST_GUILESS_MAIN(TestAirInviteMembers)
#include "airinvitemembers_test.moc"
