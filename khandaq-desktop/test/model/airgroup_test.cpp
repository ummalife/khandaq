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

#include "src/model/air/aircommunity.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/model/names/namerules.h"
#include "src/model/systemmessage.h"
#include "src/persistence/emojishown.h"
#include "src/widget/air/airstrings.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSet>
#include <QTranslator>
#include <QtTest/QtTest>

#include <limits>
#include <memory>

#ifndef KHANDAQ_MEMBER_VECTORS
#error "KHANDAQ_MEMBER_VECTORS names tools/members/member_vectors.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_GROUP_SETTINGS_V2_VECTORS
#error "KHANDAQ_GROUP_SETTINGS_V2_VECTORS names tools/groups/group_settings_v2_vectors.json (cmake/Testing.cmake)"
#endif

/**
 * The group screens as plain values (E13 to E15), with the vectors of
 * khandaq-ios/AntidoteTests/AirGroupModelTests.swift where the desktop has the same data: the order
 * of the members, who gets a message now and what the header and the hint say about it, who may
 * write, what the founder and a moderator may change, the invitation list, the name of a new
 * group, the length counter, the group key, the private messages kept on this device and the
 * members known on it. KHANDAQ (inbox #105): and how many are in a group, against the cases the
 * clients share, read where the repository keeps them (tools/members/member_vectors.json).
 */
class TestAirGroup : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void init();
    void cleanup();

    void membersGoByRoleThenOnlineThenName();
    void searchByNameIgnoresCaseAndMarks();
    void authorOfAnEntryIsFoundByTheirKey();
    void memberRowSaysTheRoleAndThePresence();
    void membersSayNoPresenceWhileOurNodeIsNotOnline();
    void whatWaitedGoesOnceTheMembersStopComingBack();
    void aMemberWhoLeftAndCameBackIsNoMemberWhoCame();
    void toneFollowsTheGroupKeyWhenKnown();
    void headerAndHintCountTheMembersAndTheOnesOnline();
    void everyoneOnlineNobodyOnlineAloneAndNotConnected();
    void whatGoesIntoTheQueueSaysItWaitsWhereSendWaits();
    void countsNeverContradictEachOther();
    void theHeaderCountsAndTheFieldSaysOnlyWhatHoldsAMessage();
    void aMemberIsRecentForAsLongAsTheRuleSays();
    void countsOfTheClients_data();
    void countsOfTheClients();
    void testClientsAreInNoListAndNoNumber_data();
    void testClientsAreInNoListAndNoNumber();
    void aTestClientIsKnownByItsName();
    void anOpenGroupSaysWhoIsOnlineAndNoTotal();
    void aTextGoesOnlyOnceTheGroupConfirmedSomeoneElse();
    void aMemberIsReachableDirectlyOrThroughARelayOfTheGroups();
    void observersAndTheVoiceStateDecideWhoWrites();
    void yourRoleSaysYouWriteOnlyWhereYouMay();
    void onlyWhoMaySetTheTopicRenamesTheGroup();
    void founderAndModeratorsChangeRolesWithinTheirRights();
    void everyChangeIsAskedInOneSentenceAndToldOnceDone();
    void theMemberMenuIsWhatTheMenuVectorsSay();
    void aListHiddenFromUsOffersNoAddForAnOrdinaryMember();
    void invitationListPutsThoseOnlineFirst();
    void sentInvitationsAreCounted();
    void invitationsForOfflineContactsWaitOnThisDevice();
    void privacyIsSaidWithItsConsequence();
    void nameIsOneLineAndFitsInFortyEightBytes();
    void aGroupHasOneNameThatChangesLater();
    void counterShowsTheLastTenthOfAGroupMessage();
    void aPrivateMessageHoldsOneByteLessThanAGroupMessage();
    void groupKeyIsCleanedLikeAnIdOfItsOwnLength();
    void theKeyFieldTakesAGroupsLinkAndNoPersonsId();
    void hexPastAKeyAndShortOfAnIdIsNoKey();
    void hexPastAPersonsIdIsNoKeyAndNoId();
    void theKeyFieldReadsATextAsBothPhonesDo_data();
    void theKeyFieldReadsATextAsBothPhonesDo();
    void aGroupsLinkGoesByTheNameItShows();
    void privateMessagesStayOnThisDeviceUntilTheGroupIsLeft();
    void aPrivateMessageThatWaitsIsKeptUntilItGoes();
    void aPrivateMessageGoneAtItsEndLeavesItsConversation();
    void membersKnownFromBeforeAreShownOfflineAfterAStart();
    void membersKnownInAGroupStayOnThisDeviceUntilTheyOrYouLeave();
    void aKnownMemberIsNamedByTheirKeyInTheirGroupOnly();
    void noKeyWeHadInTheGroupIsOneOfItsMembers();
    void historyForNewMembersHoldsTheFoundersSettingOfEachGroup();
    void historyForNewMembersKeepsTheJoinAndItsAttempt();
    void historyForNewMembersCountsTheServesOfADay();
    void historyForNewMembersMarksPreviewsUntilTheirPicturesCome();

private:
    void use(const QString& language);
    static void checkMembersCase(const QJsonObject& item);
    static Air::GroupMember member(quint32 peerId, const QString& name, Air::GroupRole role,
                                   bool online = false, bool isSelf = false,
                                   const QString& key = QString());
    static Air::InviteCandidate candidate(int friendId, const QString& name, bool online);
    static QStringList names(const QVector<Air::GroupMember>& members);

    std::unique_ptr<QTranslator> translator;
};

namespace {
const QString groupKey =
    QStringLiteral("8F2A41C07D3B9E6152A4F0C8B7D3E9A1C2F4B6D8E0A1C3E5F7B9D1F3A5C7E9B1");
const QString peerKey =
    QStringLiteral("1B3D5F7A9C1E3B5D7F9A1C3E5B7D9F1A3C5E7B9D1F3A5C7E9B1D3F5A7C9E1B3D");
const QString otherPeerKey =
    QStringLiteral("2C4E6A8B0D2F4A6C8E0B2D4F6A8C0E2B4D6F8A0C2E4B6D8F0A2C4E6B8D0F2A4C");

/** A key of 64 hexadecimal characters of its own for each number. */
QString numberedKey(int number)
{
    return QStringLiteral("%1").arg(number, 64, 16, QLatin1Char('0')).toUpper();
}

Air::KnownMember knownMember(const QString& key, const QString& name, Air::GroupRole role,
                             qint64 seenMs = 0)
{
    Air::KnownMember member;
    member.key = key;
    member.name = name;
    member.role = role;
    member.seenMs = seenMs;
    return member;
}

/** The members a group lists now: "Member <number>" from first to last, with numberedKey. */
QVector<Air::KnownMember> numberedMembers(int first, int last)
{
    QVector<Air::KnownMember> members;
    for (int number = first; number <= last; ++number) {
        members.append(knownMember(numberedKey(number), QStringLiteral("Member %1").arg(number),
                                   Air::GroupRole::Member));
    }
    return members;
}

QSet<QString> keysOf(const QVector<Air::KnownMember>& members)
{
    QSet<QString> keys;
    for (const Air::KnownMember& member : members) {
        keys.insert(member.key);
    }
    return keys;
}

QJsonObject memberVectors()
{
    QFile file(QStringLiteral(KHANDAQ_MEMBER_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/** KHANDAQ (GRP-11): the cases of tools/groups/group_settings_v2_vectors.json of one kind. */
QJsonArray settingsV2Cases(const QString& kind)
{
    QFile file(QStringLiteral(KHANDAQ_GROUP_SETTINGS_V2_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonArray();
    }
    return QJsonDocument::fromJson(file.readAll())
        .object()
        .value(QStringLiteral("cases"))
        .toObject()
        .value(kind)
        .toArray();
}

QString wordIn(const QJsonObject& object, const QString& name)
{
    return object.value(name).toString();
}

int numberIn(const QJsonObject& object, const QString& name)
{
    return object.value(name).toInt();
}

qint64 timeIn(const QJsonObject& object, const QString& name)
{
    return static_cast<qint64>(object.value(name).toDouble());
}

QString keyIn(const QJsonObject& object)
{
    return wordIn(object, QStringLiteral("key")).toUpper();
}

QStringList keysIn(const QJsonObject& object, const QString& name)
{
    QStringList keys;
    for (const QJsonValue& value : object.value(name).toArray()) {
        keys.append(value.toString().toUpper());
    }
    return keys;
}

Air::GroupRole roleIn(const QJsonObject& object)
{
    const QString word = wordIn(object, QStringLiteral("role"));
    return word == QStringLiteral("founder")     ? Air::GroupRole::Founder
           : word == QStringLiteral("moderator") ? Air::GroupRole::Moderator
           : word == QStringLiteral("observer")  ? Air::GroupRole::Observer
                                                 : Air::GroupRole::Member;
}

Air::GroupPrivacy privacyIn(const QJsonObject& object)
{
    const QString word = wordIn(object, QStringLiteral("privacy"));
    return word == QStringLiteral("private")  ? Air::GroupPrivacy::InviteOnly
           : word == QStringLiteral("public") ? Air::GroupPrivacy::Open
                                              : Air::GroupPrivacy::Unknown;
}

/** What the header says of the numbers of a case, in English. */
QString headerSaying(const QJsonObject& header)
{
    const QString kind = wordIn(header, QStringLiteral("kind"));
    const int count = numberIn(header, QStringLiteral("members"));
    const QString online = QString::number(numberIn(header, QStringLiteral("online")));
    const QString members = count == 1 ? QStringLiteral("1 member")
                                       : QString::number(count) + QStringLiteral(" members");
    if (kind == QStringLiteral("offline")) {
        return QStringLiteral("not connected to the group");
    }
    if (kind == QStringLiteral("only_you")) {
        return QStringLiteral("only you online");
    }
    if (kind == QStringLiteral("online")) {
        return online + QStringLiteral(" online");
    }
    if (kind == QStringLiteral("members_offline")) {
        return members + QStringLiteral(", not connected to the group");
    }
    if (kind == QStringLiteral("members_only_you")) {
        return members + QStringLiteral(", only you online");
    }
    return kind == QStringLiteral("members_online")
               ? members + QStringLiteral(", ") + online + QStringLiteral(" online")
               : kind;
}

/** What the line under the field says of the numbers of a case, in English. */
QString hintSaying(const QJsonObject& hint)
{
    const QString kind = wordIn(hint, QStringLiteral("kind"));
    if (kind == QStringLiteral("offline")) {
        return QStringLiteral("No connection to the group: you can send once it connects");
    }
    if (kind == QStringLiteral("alone")) {
        return QStringLiteral(
            "Only you are in the group so far: invite people from the group dossier");
    }
    if (kind == QStringLiteral("nobody")) {
        return QStringLiteral("Nobody else is online: you can send once someone comes online");
    }
    // KHANDAQ (task 19A, 03.12.2026): someone gets it now: nothing under the field.
    const QStringList live{QStringLiteral("one_other"), QStringLiteral("all"),
                           QStringLiteral("open"), QStringLiteral("some")};
    return live.contains(kind) ? QString() : kind;
}
} // namespace

/**
 * One case of the members, as GroupChatForm::refreshMembers puts it together (countsOfTheClients). KHANDAQ
 * (GRP-11, docs/MEMBERS.md v2): with the names, a member who is a test client is left out as a gone key
 * is, out of toxcore's count too; the cases of version 1 have none.
 */
void TestAirGroup::checkMembersCase(const QJsonObject& item)
{
    const qint64 now = timeIn(item, QStringLiteral("now"));
    const bool connected = item.value(QStringLiteral("connected")).toBool();
    const QJsonObject self = item.value(QStringLiteral("self")).toObject();
    const QJsonArray live = item.value(QStringLiteral("live")).toArray();
    const QStringList gone = keysIn(item, QStringLiteral("gone"));
    // As Core::getGroupPreviousSelfKeys has them (OwnGroupKeys::previous): never our key now.
    QStringList previous = keysIn(item, QStringLiteral("ownPrevious"));
    previous.removeAll(keyIn(self));

    // KHANDAQ (GRP-11): the names toxcore lists, and the ones kept, say who is a test client.
    QVector<Air::KnownMember> listedNames;
    for (const QJsonValue& value : live) {
        const QJsonObject one = value.toObject();
        if (keyIn(one) != keyIn(self)) {
            listedNames.append(knownMember(keyIn(one), wordIn(one, QStringLiteral("name")), roleIn(one), 0));
        }
    }
    QVector<Air::KnownMember> keptNames;
    for (const QJsonValue& value : item.value(QStringLiteral("known")).toArray()) {
        const QJsonObject one = value.toObject();
        keptNames.append(knownMember(wordIn(one, QStringLiteral("key")), wordIn(one, QStringLiteral("name")),
                                     roleIn(one), 0));
    }
    QSet<QString> contacts;
    for (const QString& contact : keysIn(item, QStringLiteral("contacts"))) {
        contacts.insert(contact);
    }
    const QSet<QString> testKeys = Air::testClientKeys(keyIn(self), listedNames, keptNames, contacts);

    QVector<Air::GroupMember> roster{member(0, wordIn(self, QStringLiteral("name")), roleIn(self),
                                            true, true, keyIn(self))};
    int leftOut = 0;
    for (const QJsonValue& value : live) {
        const QJsonObject one = value.toObject();
        if (gone.contains(keyIn(one)) || previous.contains(keyIn(one))
            || (keyIn(one) != keyIn(self) && testKeys.contains(keyIn(one).toUpper()))) {
            ++leftOut;
            continue;
        }
        if (keyIn(one) == keyIn(self)) {
            // toxcore lists us too: we are the first row already, as the form takes us once.
            continue;
        }
        roster.append(member(static_cast<quint32>(roster.size()),
                             wordIn(one, QStringLiteral("name")), roleIn(one),
                             one.value(QStringLiteral("online")).toBool(), false, keyIn(one)));
    }
    QVector<Air::KnownMember> known;
    for (const QJsonValue& value : item.value(QStringLiteral("known")).toArray()) {
        const QJsonObject one = value.toObject();
        if (!gone.contains(keyIn(one))) {
            known.append(knownMember(wordIn(one, QStringLiteral("key")),
                                     wordIn(one, QStringLiteral("name")), roleIn(one),
                                     timeIn(one, QStringLiteral("lastSeen"))));
        }
    }
    roster = Air::withKnownMembers(roster, known, previous + QStringList{keyIn(self)}, now);
    for (Air::GroupMember& one : roster) {
        one.online = connected && one.online;
    }
    const QVector<Air::GroupMember> members =
        Air::withoutTestClients(Air::sortedRoster(roster), testKeys);
    int online = 0;
    QStringList listed;
    QStringList current;
    QStringList old;
    for (const Air::GroupMember& one : members) {
        online += one.online && !one.isSelf;
        listed.append(one.publicKey);
        (one.old ? old : current).append(one.publicKey);
    }
    const int peerCount = item.contains(QStringLiteral("peerCount"))
                              ? numberIn(item, QStringLiteral("peerCount"))
                              : 1 + live.size();
    const Air::GroupReach reach =
        Air::GroupReach::make(peerCount - leftOut, current.size(), online, connected,
                              privacyIn(item), !old.isEmpty());
    const Air::GroupHint hint = Air::GroupHint::make(reach);

    const QJsonObject expect = item.value(QStringLiteral("expect")).toObject();
    QCOMPARE(AirStrings::groupHeaderText(reach),
             headerSaying(expect.value(QStringLiteral("header")).toObject()));
    const QJsonObject line = expect.value(QStringLiteral("hint")).toObject();
    QCOMPARE(AirStrings::groupHintText(hint), hintSaying(line));
    // Send waits while nobody would get the message, as before the rule.
    const QStringList waits{QStringLiteral("offline"), QStringLiteral("alone"),
                            QStringLiteral("nobody")};
    QCOMPARE(hint.sendWaits(), waits.contains(wordIn(line, QStringLiteral("kind"))));

    const QJsonObject heading = expect.value(QStringLiteral("heading")).toObject();
    const QString rows = QStringLiteral("Members this device has seen: ")
                         + QString::number(numberIn(heading, QStringLiteral("count")));
    const bool seen = wordIn(heading, QStringLiteral("kind")) == QStringLiteral("seen");
    QCOMPARE(AirStrings::groupMembersTitle(reach, members.size(), true),
             seen ? rows : QStringLiteral("Who gets a message now"));
    QCOMPARE(AirStrings::groupMembersTitle(reach, members.size(), false),
             seen ? rows : QStringLiteral("Members"));

    const QJsonObject note = expect.value(QStringLiteral("note")).toObject();
    const QString noteKind = wordIn(note, QStringLiteral("kind"));
    QString count = QString::number(numberIn(note, QStringLiteral("online")));
    if (noteKind == QStringLiteral("online_of")) {
        count += QStringLiteral(" of ") + QString::number(numberIn(note, QStringLiteral("of")));
    }
    QCOMPARE(AirStrings::groupMembersNote(reach),
             noteKind == QStringLiteral("hint")
                 ? hintSaying(line)
                 : QStringLiteral("Online now: ") + count
                       + QStringLiteral(", not counting you. The others get messages when they "
                                        "come online."));

    if (expect.contains(QStringLiteral("testClients"))) {
        QStringList found = testKeys.values();
        found.sort();
        QCOMPARE(found, keysIn(expect, QStringLiteral("testClients")));
    }
    QCOMPARE(current, keysIn(expect, QStringLiteral("current")));
    QCOMPARE(old, keysIn(expect, QStringLiteral("old")));
    // The old ones come last.
    QCOMPARE(listed, current + old);
}

void TestAirGroup::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirGroup::init()
{
    use(QStringLiteral("en"));
}

void TestAirGroup::cleanup()
{
    if (translator) {
        QCoreApplication::removeTranslator(translator.get());
        translator.reset();
    }
}

void TestAirGroup::use(const QString& language)
{
    cleanup();
    translator.reset(new QTranslator);
    QVERIFY2(translator->load(language, QStringLiteral(":translations/")), qPrintable(language));
    QCoreApplication::installTranslator(translator.get());
}

Air::GroupMember TestAirGroup::member(quint32 peerId, const QString& name, Air::GroupRole role,
                                      bool online, bool isSelf, const QString& key)
{
    Air::GroupMember result;
    result.peerId = peerId;
    result.name = name;
    result.role = role;
    result.online = online;
    result.isSelf = isSelf;
    result.publicKey = key;
    return result;
}

Air::InviteCandidate TestAirGroup::candidate(int friendId, const QString& name, bool online)
{
    Air::InviteCandidate result;
    result.friendId = friendId;
    result.name = name;
    result.online = online;
    result.publicKey = QString::number(friendId) + name;
    return result;
}

QStringList TestAirGroup::names(const QVector<Air::GroupMember>& members)
{
    QStringList result;
    for (const Air::GroupMember& one : members) {
        result.append(one.name);
    }
    return result;
}

void TestAirGroup::membersGoByRoleThenOnlineThenName()
{
    using Air::GroupRole;
    const QVector<Air::GroupMember> members = {
        member(1, QStringLiteral("Yusuf"), GroupRole::Member),
        member(2, QStringLiteral("Ibrahim"), GroupRole::Observer, true),
        member(3, QStringLiteral("Bilal"), GroupRole::Member, true),
        member(4, QStringLiteral("Amina"), GroupRole::Moderator),
        member(5, QStringLiteral("Samir"), GroupRole::Founder, true, true),
        member(6, QStringLiteral("Zaynab"), GroupRole::Member),
        member(7, QStringLiteral("Hamza"), GroupRole::Member),
        member(8, QStringLiteral("Aisha"), GroupRole::Member, true),
    };
    // The offline go by when they were last seen (countsOfTheClients), and of one date by name.
    QCOMPARE(names(Air::sortedRoster(members)),
             QStringList({"Samir", "Amina", "Aisha", "Bilal", "Hamza", "Yusuf", "Zaynab", "Ibrahim"}));
    // You are never offered to yourself.
    QCOMPARE(names(Air::askable(members, false)), QStringList({"Amina"}));
    QVERIFY(Air::askable(members, true).isEmpty());

    QVector<Air::GroupMember> founderElsewhere = members;
    founderElsewhere.append(member(9, QStringLiteral("Imam Khalid"), GroupRole::Founder));
    // An observer can ask the founder too; the one online now comes first.
    QCOMPARE(names(Air::askable(founderElsewhere, false)), QStringList({"Imam Khalid", "Amina"}));
    QCOMPARE(names(Air::askable(founderElsewhere, true)), QStringList({"Imam Khalid"}));
    founderElsewhere[3].online = true;
    QCOMPARE(names(Air::askable(founderElsewhere, false)), QStringList({"Amina", "Imam Khalid"}));

    // The same name twice keeps both, in the order of their peer numbers.
    const QVector<Air::GroupMember> twins = {member(12, QStringLiteral("Omar"), GroupRole::Member),
                                             member(11, QStringLiteral("Omar"), GroupRole::Member)};
    const QVector<Air::GroupMember> sortedTwins = Air::sortedRoster(twins);
    QCOMPARE(sortedTwins.at(0).peerId, 11u);
    QCOMPARE(sortedTwins.at(1).peerId, 12u);
}

/**
 * KHANDAQ (0.2.58): a click on the name over an entry finds its author among the members by the
 * key the entry carries, whatever the case of its hex digits; a key nobody has now finds nobody.
 */
void TestAirGroup::authorOfAnEntryIsFoundByTheirKey()
{
    const QString otherKey = QString(peerKey).replace(QLatin1Char('1'), QLatin1Char('2'));
    const QVector<Air::GroupMember> members{
        member(0, QStringLiteral("Amina"), Air::GroupRole::Founder, true, true, groupKey),
        member(4, QStringLiteral("Yusuf"), Air::GroupRole::Member, true, false, peerKey),
        member(9, QStringLiteral("Mariam"), Air::GroupRole::Moderator, false, false, QString())};

    Air::GroupMember found;
    QVERIFY(Air::memberWithKey(members, peerKey.toLower(), &found));
    QCOMPARE(found.name, QStringLiteral("Yusuf"));
    QCOMPARE(found.peerId, 4u);
    QVERIFY(!found.isSelf);
    // Our own key finds us: the caller opens no menu on it.
    QVERIFY(Air::memberWithKey(members, groupKey, &found));
    QVERIFY(found.isSelf);
    // Someone who left, and an entry without a key, find nobody; a member without a key is never
    // taken for them.
    found = Air::GroupMember{};
    QVERIFY(!Air::memberWithKey(members, otherKey, &found));
    QVERIFY(!Air::memberWithKey(members, QString(), &found));
    QVERIFY(found.name.isEmpty());
}

void TestAirGroup::searchByNameIgnoresCaseAndMarks()
{
    using Air::GroupRole;
    const QVector<Air::GroupMember> members = {member(1, QStringLiteral("Zaynab Alieva"),
                                                      GroupRole::Member),
                                               member(2, QStringLiteral("Ibrahim Gasanov"),
                                                      GroupRole::Member),
                                               member(3, QStringLiteral("Zoë"), GroupRole::Member)};
    QCOMPARE(Air::filteredRoster(members, QStringLiteral("  ")).size(), 3);
    QCOMPARE(names(Air::filteredRoster(members, QStringLiteral("alieva"))),
             QStringList({"Zaynab Alieva"}));
    QCOMPARE(names(Air::filteredRoster(members, QStringLiteral("zoe"))), QStringList({"Zoë"}));
    QVERIFY(Air::filteredRoster(members, QStringLiteral("Omar")).isEmpty());
    QCOMPARE(Air::groupSearchFrom, 20);
}

void TestAirGroup::memberRowSaysTheRoleAndThePresence()
{
    using Air::GroupRole;
    QCOMPARE(AirStrings::groupMemberStatusText(
                 member(1, QStringLiteral("Amina"), GroupRole::Moderator, true)),
             QStringLiteral("moderator, online"));
    QCOMPARE(AirStrings::groupMemberStatusText(member(2, QStringLiteral("Hamza"), GroupRole::Member)),
             QStringLiteral("member, offline"));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupMemberStatusText(
                 member(1, QStringLiteral("Амина"), GroupRole::Founder, true)),
             QStringLiteral("основатель, в сети"));
    QCOMPARE(AirStrings::groupMemberStatusText(member(2, QStringLiteral("Хамза"), GroupRole::Member)),
             QStringLiteral("участник, не в сети"));
}

/**
 * KHANDAQ (UX-1, 03.12.2026, head-and-field, "Our own node is off or connecting"): toxcore counts
 * the members online for a while after the network goes. While our own node is not online nobody
 * but us is online, the members stand by role and name, and a row says the role alone.
 */
void TestAirGroup::membersSayNoPresenceWhileOurNodeIsNotOnline()
{
    using Air::GroupRole;
    const QVector<Air::GroupMember> roster{
        member(1, QStringLiteral("Zaid"), GroupRole::Member, true),
        member(2, QStringLiteral("Amina"), GroupRole::Member),
        member(3, QStringLiteral("You"), GroupRole::Moderator, true, true),
        member(4, QStringLiteral("Bilal"), GroupRole::Founder, true),
    };
    QCOMPARE(Air::membersWhileOwnNode(roster, true), roster);
    const QVector<Air::GroupMember> unknown = Air::membersWhileOwnNode(roster, false);
    QCOMPARE(unknown.size(), roster.size());
    for (const Air::GroupMember& one : unknown) {
        QCOMPARE(one.online, one.isSelf);
    }
    QCOMPARE(names(Air::sortedRoster(unknown)),
             (QStringList{"Bilal", "You", "Amina", "Zaid"}));

    QCOMPARE(AirStrings::groupMemberStatusText(unknown.at(0), false), QStringLiteral("member"));
    QCOMPARE(AirStrings::groupMemberStatusText(roster.at(3), false), QStringLiteral("founder"));
    QCOMPARE(AirStrings::groupMemberStatusText(roster.at(3)), QStringLiteral("founder, online"));
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupMemberStatusText(roster.at(3), false), QStringLiteral("основатель"));
}

/**
 * KHANDAQ (UX-1, 03.12.2026, #109): toxcore sends a group packet only to the members it confirms
 * at that moment, and they come back one by one after our own node does. What waited goes once
 * their count has not grown for 3 s, or 15 s after the node came back; a member who comes after
 * that holds nothing back, and one who goes is no member who came.
 */
void TestAirGroup::whatWaitedGoesOnceTheMembersStopComingBack()
{
    QCOMPARE(Air::NodeReturn::quietMs, qint64{3000});
    QCOMPARE(Air::NodeReturn::longestMs, qint64{15000});

    Air::NodeReturn node;
    // Online until told otherwise.
    QVERIFY(node.isOnline());
    QVERIFY(node.settled(0));
    node.setOnline(false, 1000);
    QVERIFY(!node.isOnline());
    QVERIFY(!node.settled(1000));
    QCOMPARE(node.leftMs(100000), qint64{-1});
    node.setMembers(5, 2000);
    QVERIFY(!node.settled(60000));

    // Back at 10 s: three quiet seconds, the first count telling of those already there.
    node.setOnline(true, 10000);
    QCOMPARE(node.leftMs(10000), qint64{3000});
    node.setMembers(2, 10000);
    QVERIFY(!node.settled(12999));
    // One more at 12 s, and one fewer at 14 s: only the one who came puts it off.
    node.setMembers(3, 12000);
    QCOMPARE(node.leftMs(12000), qint64{3000});
    node.setMembers(2, 14000);
    QCOMPARE(node.leftMs(14000), qint64{1000});
    QVERIFY(!node.settled(14999));
    QVERIFY(node.settled(15000));
    QCOMPARE(node.leftMs(15000), qint64{0});
    // Settled: a member who comes now holds nothing back.
    node.setMembers(3, 15500);
    QVERIFY(node.settled(15500));
    // The same state again changes nothing.
    node.setOnline(true, 16000);
    QVERIFY(node.settled(16000));

    // A stream of members after the next return: 15 s at the most.
    node.setOnline(false, 20000);
    node.setOnline(true, 30000);
    for (int i = 1; i <= 7; ++i) {
        node.setMembers(i, 30000 + i * 2000);
        QVERIFY(!node.settled(30000 + i * 2000));
    }
    QCOMPARE(node.leftMs(44000), qint64{1000});
    QVERIFY(!node.settled(44999));
    QVERIFY(node.settled(45000));

    // The times the tests of the dispatchers take.
    Air::NodeReturn quick(40, 200);
    quick.setOnline(false, 0);
    quick.setOnline(true, 100);
    QCOMPARE(quick.leftMs(100), qint64{40});
    QVERIFY(quick.settled(140));
}

/**
 * KHANDAQ (UX-1, 03.12.2026, head-and-field, "Our own node is off or connecting"): a member who left
 * after our own node came back, and came back again, is no member who came. The count is set
 * against the most it was since the node came back, as on iOS and Android (GroupResendSettle), not
 * against the count told last: a member whose link flickers would put the queue off to 15 s.
 */
void TestAirGroup::aMemberWhoLeftAndCameBackIsNoMemberWhoCame()
{
    Air::NodeReturn node;
    node.setOnline(false, 0);
    node.setOnline(true, 10000);
    node.setMembers(3, 10000);
    // One leaves at 11 s and is back at 12 s: three quiet seconds from 10 s all the same.
    node.setMembers(2, 11000);
    node.setMembers(3, 12000);
    QCOMPARE(node.leftMs(12000), qint64{1000});
    QVERIFY(!node.settled(12999));
    QVERIFY(node.settled(13000));

    // One more than the most is a member who came, though one left before.
    node.setOnline(false, 20000);
    node.setOnline(true, 30000);
    node.setMembers(3, 30000);
    node.setMembers(1, 31000);
    node.setMembers(3, 32000);
    QCOMPARE(node.leftMs(32000), qint64{1000});
    node.setMembers(4, 32500);
    QCOMPARE(node.leftMs(32500), qint64{3000});
    QVERIFY(!node.settled(35499));
    QVERIFY(node.settled(35500));

    // The most goes with our node: after the next return the first count is growth again.
    node.setOnline(false, 40000);
    node.setOnline(true, 50000);
    node.setMembers(2, 51000);
    QCOMPARE(node.leftMs(51000), qint64{3000});
}

void TestAirGroup::toneFollowsTheGroupKeyWhenKnown()
{
    QCOMPARE(member(1, QStringLiteral("Amina"), Air::GroupRole::Member, false, false,
                    QStringLiteral("ABC"))
                 .toneKey(),
             QStringLiteral("ABC"));
    QCOMPARE(member(1, QStringLiteral("Amina"), Air::GroupRole::Member).toneKey(),
             QStringLiteral("Amina"));
}

void TestAirGroup::headerAndHintCountTheMembersAndTheOnesOnline()
{
    // The plan's group: 9 members with you, 4 others online. A message is for the 8 others.
    const Air::GroupReach reach = Air::GroupReach::make(9, 9, 4, true);
    QCOMPARE(reach.total, 9);
    QCOMPARE(reach.recipients(), 8);
    QCOMPARE(AirStrings::groupHeaderText(reach), QStringLiteral("9 members, 4 online"));
    // KHANDAQ (task 19A, 03.12.2026): who gets it now is the dossier's; the field says nothing.
    const Air::GroupHint hint = Air::GroupHint::make(reach);
    QCOMPARE(hint.kind, Air::GroupHint::Kind::Some);
    QCOMPARE(hint.dot, Air::ComposeHint::Dot::None);
    QCOMPARE(AirStrings::groupHintText(hint), QString());
    QCOMPARE(AirStrings::groupMembersNote(reach),
             QStringLiteral("Online now: 4 of 8, not counting you. The others get messages when "
                            "they come online."));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupHeaderText(reach), QStringLiteral("9 участников, 4 в сети"));
    QCOMPARE(AirStrings::groupHintText(hint), QString());
    const Air::GroupReach large = Air::GroupReach::make(31, 31, 21, true);
    QCOMPARE(AirStrings::groupHeaderText(large), QStringLiteral("31 участник, 21 в сети"));
    QCOMPARE(AirStrings::groupHeaderText(Air::GroupReach::make(3, 3, 1, true)),
             QStringLiteral("3 участника, 1 в сети"));
}

/**
 * KHANDAQ (MED-19, 14.12.2026): while what shows goes into the group's queue now (a recording with
 * its Send, the question of files), the line under the field says that it waits, as its entry will,
 * where it said that Send waits for the group or for someone online; alone, our own node away, or
 * someone online, it says what it says for a text.
 */
void TestAirGroup::whatGoesIntoTheQueueSaysItWaitsWhereSendWaits()
{
    const QString waits = QStringLiteral("Waits for someone in the group to come online");
    QCOMPARE(AirStrings::text(AirStrings::Text::FileWaitsMembers), waits);
    const Air::GroupReach nobody = Air::GroupReach::make(9, 9, 0, true);
    const Air::GroupReach offline = Air::GroupReach::make(9, 9, 4, false);
    for (const Air::GroupReach& reach : {nobody, offline}) {
        const Air::GroupHint hint = Air::GroupHint::make(reach);
        QVERIFY(hint.sendWaits());
        QVERIFY(AirStrings::groupHintText(hint, false) != waits);
        QCOMPARE(AirStrings::groupHintText(hint, false), AirStrings::groupHintText(hint));
        QCOMPARE(AirStrings::groupHintText(hint, true), waits);
    }
    const Air::GroupReach alone = Air::GroupReach::make(1, 1, 0, true);
    const Air::GroupReach all = Air::GroupReach::make(5, 5, 4, true);
    for (const Air::GroupHint& hint :
         {Air::GroupHint::make(alone), Air::GroupHint::make(all),
          Air::GroupHint::make(offline, Air::NetworkState::Connecting),
          Air::GroupHint::make(offline, Air::NetworkState::Offline)}) {
        QCOMPARE(AirStrings::groupHintText(hint, true), AirStrings::groupHintText(hint));
    }
}

void TestAirGroup::everyoneOnlineNobodyOnlineAloneAndNotConnected()
{
    using Kind = Air::GroupHint::Kind;
    const Air::GroupReach all = Air::GroupReach::make(5, 5, 4, true);
    QCOMPARE(Air::GroupHint::make(all).kind, Kind::All);
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(all)), QString());
    const Air::GroupReach pair = Air::GroupReach::make(2, 2, 1, true);
    QCOMPARE(Air::GroupHint::make(pair).kind, Kind::OneOther);
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(pair)), QString());

    // NGC keeps no history and the desktop neither keeps group messages for later nor serves them
    // to members who come online (the phones do): with nobody to get it, Send waits and says so,
    // and no amber dot claims something is on its way.
    const Air::GroupReach nobody = Air::GroupReach::make(9, 9, 0, true);
    QCOMPARE(AirStrings::groupHeaderText(nobody), QStringLiteral("9 members, only you online"));
    QCOMPARE(Air::GroupHint::make(nobody).dot, Air::ComposeHint::Dot::None);
    QVERIFY(Air::GroupHint::make(nobody).sendWaits());
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(nobody)),
             QStringLiteral("Nobody else is online: you can send once someone comes online"));

    const Air::GroupReach alone = Air::GroupReach::make(1, 1, 0, true);
    QCOMPARE(AirStrings::groupHeaderText(alone), QStringLiteral("1 member, only you online"));
    QCOMPARE(Air::GroupHint::make(alone).dot, Air::ComposeHint::Dot::None);
    QVERIFY(Air::GroupHint::make(alone).sendWaits());
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(alone)),
             QStringLiteral(
                 "Only you are in the group so far: invite people from the group dossier"));

    // Nobody gets anything while the group is not connected.
    const Air::GroupReach offline = Air::GroupReach::make(9, 9, 4, false);
    QCOMPARE(offline.online, 0);
    QCOMPARE(AirStrings::groupHeaderText(offline),
             QStringLiteral("9 members, not connected to the group"));
    QCOMPARE(Air::GroupHint::make(offline).kind, Kind::Offline);
    QCOMPARE(Air::GroupHint::make(offline).dot, Air::ComposeHint::Dot::None);
    QVERIFY(Air::GroupHint::make(offline).sendWaits());
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(offline)),
             QStringLiteral("No connection to the group: you can send once it connects"));
    // Without a connection to the group, the line says when our own node is the reason.
    // KHANDAQ (UX-1, 03.12.2026): and what is sent then waits in transit, with the dot of waiting,
    // as in a person's chat: Send lets it go into the wait (GroupMessageDispatcher::setSelfOnline).
    const Air::GroupHint selfConnecting = Air::GroupHint::make(offline, Air::NetworkState::Connecting);
    QCOMPARE(selfConnecting.kind, Kind::SelfConnecting);
    QCOMPARE(selfConnecting.dot, Air::ComposeHint::Dot::Transit);
    QVERIFY(!selfConnecting.sendWaits());
    QCOMPARE(AirStrings::groupHintText(selfConnecting),
             QStringLiteral("Waits in transit: the app is connecting. It will go on its own"));
    // KHANDAQ (28.11.2026, C5): on a restricted network the app keeps connecting, more slowly.
    const Air::GroupHint selfRestricted =
        Air::GroupHint::make(offline, Air::NetworkState::Restricted);
    QCOMPARE(selfRestricted.kind, Kind::SelfConnecting);
    QVERIFY(!selfRestricted.sendWaits());
    const Air::GroupHint selfOffline = Air::GroupHint::make(offline, Air::NetworkState::Offline);
    QCOMPARE(selfOffline.kind, Kind::SelfOffline);
    QCOMPARE(selfOffline.dot, Air::ComposeHint::Dot::Transit);
    QVERIFY(!selfOffline.sendWaits());
    QCOMPARE(AirStrings::groupHintText(selfOffline),
             QStringLiteral("Waits in transit: this computer has no network. "
                            "It will go on its own"));
    QCOMPARE(Air::GroupHint::make(offline, Air::NetworkState::Relay).kind, Kind::Offline);
    // KHANDAQ (UX-1, 02.12.2026): our own node first. toxcore counts a group connected, and its
    // members online, for a while after the network goes: the line said "All 6 get it now" and
    // Send let a message go that reached nobody. While our node is online, the group's words.
    QCOMPARE(Air::GroupHint::make(all, Air::NetworkState::Offline).kind, Kind::SelfOffline);
    QCOMPARE(Air::GroupHint::make(all, Air::NetworkState::Connecting).kind, Kind::SelfConnecting);
    QCOMPARE(Air::GroupHint::make(all, Air::NetworkState::Restricted).kind, Kind::SelfConnecting);
    QCOMPARE(Air::GroupHint::make(all, Air::NetworkState::Offline).dot,
             Air::ComposeHint::Dot::Transit);
    QVERIFY(!Air::GroupHint::make(all, Air::NetworkState::Offline).sendWaits());
    QVERIFY(!Air::GroupHint::make(all, Air::NetworkState::Connecting).sendWaits());
    const Air::GroupHint allOffline = Air::GroupHint::make(all, Air::NetworkState::Offline);
    QCOMPARE(AirStrings::groupHintText(allOffline),
             QStringLiteral("Waits in transit: this computer has no network. "
                            "It will go on its own"));
    // The words of a person's chat, in every language.
    QCOMPARE(AirStrings::groupHintText(allOffline),
             AirStrings::composeHintText(
                 Air::ComposeHint::make(false, true, Air::NetworkState::Offline)));
    QCOMPARE(Air::GroupHint::make(all, Air::NetworkState::Relay).kind, Kind::All);
    QCOMPARE(Air::GroupHint::make(all, Air::NetworkState::Direct).kind, Kind::All);
    // Someone gets it now: Send goes.
    QVERIFY(!Air::GroupHint::make(all).sendWaits());
    QVERIFY(!Air::GroupHint::make(pair).sendWaits());
    QVERIFY(!Air::GroupHint::make(Air::GroupReach::make(9, 9, 4, true)).sendWaits());

    use(QStringLiteral("ru"));
    // 21 takes the form of one in Russian; it is still not "the other member".
    const Air::GroupReach twentyOne = Air::GroupReach::make(22, 22, 21, true);
    QCOMPARE(Air::GroupHint::make(twentyOne).kind, Kind::All);
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(twentyOne)), QString());
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(pair)), QString());
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(nobody)),
             QStringLiteral(
                 "Больше никого нет в сети: отправить получится, когда кто-нибудь появится"));
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(offline)),
             QStringLiteral("Нет связи с группой: отправить получится, когда связь появится"));
    // KHANDAQ (UX-1, 03.12.2026): what is sent waits in transit, in the words of a person's chat.
    QCOMPARE(AirStrings::groupHintText(selfConnecting),
             AirStrings::text(AirStrings::Text::ComposeHintSelfConnecting));
    QCOMPARE(AirStrings::groupHintText(selfOffline),
             AirStrings::text(AirStrings::Text::ComposeHintSelfOffline));
    QVERIFY(AirStrings::groupHintText(selfOffline)
                .startsWith(QStringLiteral("Подождёт в пути")));
}

void TestAirGroup::countsNeverContradictEachOther()
{
    // The roster arrived before the peer count did: the known members count.
    QCOMPARE(Air::GroupReach::make(0, 4, 2, true).total, 4);
    // Never fewer than you.
    QCOMPARE(Air::GroupReach::make(0, 0, 0, true).total, 1);
    // More online than there are others is capped, so "5 of 3" cannot happen.
    const Air::GroupReach capped = Air::GroupReach::make(4, 4, 9, true);
    QCOMPARE(capped.online, 3);
    QCOMPARE(Air::GroupHint::make(capped).kind, Air::GroupHint::Kind::All);
    QCOMPARE(AirStrings::groupMembersNote(capped),
             QStringLiteral("Online now: 3 of 3, not counting you. The others get messages when "
                            "they come online."));
    QCOMPARE(Air::GroupReach::make(4, 4, -2, true).online, 0);
}

/**
 * KHANDAQ (task 19A, 03.12.2026): the line under a group's name says how many members it has and
 * how many of them are online, with no "now": "128 members, 37 online". Under the field only what
 * holds a message back: no connection to the group, nobody else in it, nobody else online. Who gets
 * a message now is the dossier's to say; the kinds stay, and so does whether Send waits.
 */
void TestAirGroup::theHeaderCountsAndTheFieldSaysOnlyWhatHoldsAMessage()
{
    using Air::GroupPrivacy;
    const Air::GroupReach busy = Air::GroupReach::make(128, 128, 37, true);
    const Air::GroupReach nobody = Air::GroupReach::make(128, 128, 0, true);
    const Air::GroupReach openNobody =
        Air::GroupReach::make(60, 120, 0, true, GroupPrivacy::Open, true);
    QCOMPARE(AirStrings::groupHeaderText(busy), QStringLiteral("128 members, 37 online"));
    QCOMPARE(AirStrings::groupHeaderText(nobody), QStringLiteral("128 members, only you online"));
    QCOMPARE(AirStrings::groupHeaderText(openNobody), QStringLiteral("only you online"));
    QCOMPARE(AirStrings::groupHeaderText(Air::GroupReach::make(128, 128, 37, false)),
             QStringLiteral("128 members, not connected to the group"));
    QCOMPARE(AirStrings::groupHeaderText(
                 Air::GroupReach::make(60, 120, 52, true, GroupPrivacy::Open, true)),
             QStringLiteral("52 online"));

    // Someone gets it now: nothing under the field, and Send goes.
    using Kind = Air::GroupHint::Kind;
    const QVector<QPair<Air::GroupReach, Kind>> live{
        {busy, Kind::Some},
        {Air::GroupReach::make(9, 9, 8, true), Kind::All},
        {Air::GroupReach::make(2, 2, 1, true), Kind::OneOther},
        {Air::GroupReach::make(60, 120, 52, true, GroupPrivacy::Open, true), Kind::Open}};
    for (const auto& reach : live) {
        const Air::GroupHint hint = Air::GroupHint::make(reach.first);
        QCOMPARE(hint.kind, reach.second);
        QVERIFY(!hint.sendWaits());
        QVERIFY2(AirStrings::groupHintText(hint).isEmpty(),
                 qPrintable(AirStrings::groupHintText(hint)));
    }
    // What holds a message back says so, and Send waits.
    const Air::GroupReach alone = Air::GroupReach::make(1, 1, 0, true);
    const Air::GroupReach offline = Air::GroupReach::make(128, 128, 37, false);
    const QVector<QPair<Air::GroupReach, QString>> waiting{
        {nobody, QStringLiteral("Nobody else is online: you can send once someone comes online")},
        {alone,
         QStringLiteral("Only you are in the group so far: invite people from the group dossier")},
        {offline, QStringLiteral("No connection to the group: you can send once it connects")}};
    for (const auto& reach : waiting) {
        const Air::GroupHint hint = Air::GroupHint::make(reach.first);
        QVERIFY(hint.sendWaits());
        QCOMPARE(AirStrings::groupHintText(hint), reach.second);
    }
    // Our own node not online: it waits in transit, as in a person's chat.
    QCOMPARE(AirStrings::groupHintText(Air::GroupHint::make(busy, Air::NetworkState::Offline)),
             QStringLiteral("Waits in transit: this computer has no network. It will go on its own"));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupHeaderText(busy),
             QStringLiteral("128 \u0443\u0447\u0430\u0441\u0442\u043d\u0438\u043a\u043e\u0432, "
                            "37 \u0432 \u0441\u0435\u0442\u0438"));
    QCOMPARE(AirStrings::groupHeaderText(nobody),
             QStringLiteral("128 \u0443\u0447\u0430\u0441\u0442\u043d\u0438\u043a\u043e\u0432, "
                            "\u0432 \u0441\u0435\u0442\u0438 \u0442\u043e\u043b\u044c\u043a\u043e "
                            "\u0432\u044b"));
    QVERIFY(AirStrings::groupHintText(Air::GroupHint::make(busy)).isEmpty());
    // Neither "now" in Arabic nor in Chinese.
    use(QStringLiteral("ar"));
    for (const Air::GroupReach& reach : {busy, nobody, openNobody}) {
        const QString header = AirStrings::groupHeaderText(reach);
        QVERIFY2(!header.contains(QStringLiteral("\u0627\u0644\u0622\u0646")), qPrintable(header));
    }
    use(QStringLiteral("zh_CN"));
    for (const Air::GroupReach& reach : {busy, nobody, openNobody}) {
        const QString header = AirStrings::groupHeaderText(reach);
        QVERIFY2(!header.contains(QStringLiteral("\u5f53\u524d")), qPrintable(header));
    }
}

void TestAirGroup::aMemberIsRecentForAsLongAsTheRuleSays()
{
    const QJsonObject doc = memberVectors();
    QVERIFY2(!doc.value(QStringLiteral("cases")).toArray().isEmpty(),
             "tools/members/member_vectors.json was not read: " KHANDAQ_MEMBER_VECTORS);
    QCOMPARE(Air::groupRecentMs, timeIn(doc, QStringLiteral("recentMs")));
}

void TestAirGroup::countsOfTheClients_data()
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : memberVectors().value(QStringLiteral("cases")).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(qPrintable(wordIn(item, QStringLiteral("name")))) << item;
    }
}

/**
 * KHANDAQ (inbox #105, docs/MEMBERS.md): what the header, the hint, the heading and the note of a
 * group say, and the list of its members in order, put together as GroupChatForm::refreshMembers
 * does: the keys that are gone, which Core lists and counts no more, and those that were ours are
 * no members, whatever toxcore lists.
 */
void TestAirGroup::countsOfTheClients()
{
    QFETCH(QJsonObject, item);
    checkMembersCase(item);
}

void TestAirGroup::testClientsAreInNoListAndNoNumber_data()
{
    QTest::addColumn<QJsonObject>("item");
    const QJsonArray cases = settingsV2Cases(QStringLiteral("members"));
    QCOMPARE(cases.size(), 11);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        QTest::newRow(qPrintable(wordIn(item, QStringLiteral("name")))) << item;
    }
}

/**
 * KHANDAQ (GRP-11, docs/MEMBERS.md v2): the 11 `members` cases of version 2: test clients among the
 * members are in no part of the list and in no number, the others counted as before.
 */
void TestAirGroup::testClientsAreInNoListAndNoNumber()
{
    QFETCH(QJsonObject, item);
    checkMembersCase(item);
}

/** KHANDAQ (GRP-11, GROUP-SETTINGS.md section 7, rule 6): the 19 `bot` cases of the name rule. */
void TestAirGroup::aTestClientIsKnownByItsName()
{
    const QJsonArray cases = settingsV2Cases(QStringLiteral("bot"));
    QCOMPARE(cases.size(), 19);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        QVERIFY2(Air::isAutomatedTestName(wordIn(item, QStringLiteral("text")))
                     == item.value(QStringLiteral("expect")).toBool(),
                 qPrintable(wordIn(item, QStringLiteral("name"))));
    }
}

/**
 * KHANDAQ (inbox #105): of a group that is not known to be by invitation only, who is online and
 * how many rows the list has, all this device has seen; no total, nor "of N", however many there
 * are. Our own node is the reason of no connection there too.
 */
void TestAirGroup::anOpenGroupSaysWhoIsOnlineAndNoTotal()
{
    using Kind = Air::GroupHint::Kind;
    const auto open = [](int online, bool connected) {
        return Air::GroupReach::make(60, 120, online, connected, Air::GroupPrivacy::Open, true);
    };
    const Air::GroupReach busy = open(52, true);
    const Air::GroupHint hint = Air::GroupHint::make(busy);
    QCOMPARE(AirStrings::groupHeaderText(busy), QStringLiteral("52 online"));
    QCOMPARE(hint.kind, Kind::Open);
    QCOMPARE(hint.dot, Air::ComposeHint::Dot::None);
    QVERIFY(!hint.sendWaits());
    QCOMPARE(AirStrings::groupHintText(hint), QString());
    const Air::GroupReach one = open(1, true);
    QCOMPARE(AirStrings::groupHeaderText(one), QStringLiteral("1 online"));
    QCOMPARE(AirStrings::groupMembersNote(one),
             AirStrings::text(AirStrings::Text::GroupWhoGetsNowOpenNote).arg(1));

    const Air::GroupReach nobody = open(0, true);
    QCOMPARE(AirStrings::groupHeaderText(nobody), QStringLiteral("only you online"));
    QCOMPARE(Air::GroupHint::make(nobody).kind, Kind::Nobody);
    QCOMPARE(Air::GroupHint::make(nobody).dot, Air::ComposeHint::Dot::None);
    const Air::GroupReach offline = open(52, false);
    QCOMPARE(AirStrings::groupHeaderText(offline), QStringLiteral("not connected to the group"));
    QCOMPARE(Air::GroupHint::make(offline).kind, Kind::Offline);
    QCOMPARE(Air::GroupHint::make(offline, Air::NetworkState::Connecting).kind,
             Kind::SelfConnecting);
    QCOMPARE(Air::GroupHint::make(offline, Air::NetworkState::Offline).kind, Kind::SelfOffline);
    // The same numbers by invitation only, and whether anybody is old: each is a change to show. A
    // privacy not known yet is open.
    using Air::GroupPrivacy;
    QVERIFY(!(busy == Air::GroupReach::make(60, 120, 52, true, GroupPrivacy::InviteOnly, true)));
    QVERIFY(!(busy == Air::GroupReach::make(60, 120, 52, true, GroupPrivacy::Open, false)));
    QVERIFY(busy == Air::GroupReach::make(60, 120, 52, true, GroupPrivacy::Unknown, true));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupHeaderText(busy), QStringLiteral("52 в сети"));
    QCOMPARE(AirStrings::groupHeaderText(nobody), QStringLiteral("в сети только вы"));
    QCOMPARE(AirStrings::groupHeaderText(offline), QStringLiteral("нет связи с группой"));
    QCOMPARE(AirStrings::groupHintText(hint), QString());
    QCOMPARE(AirStrings::groupMembersTitle(busy, 194, true),
             QStringLiteral("Участники, которых видело это устройство: 194"));
    QCOMPARE(AirStrings::groupMembersNote(busy),
             QStringLiteral("В сети сейчас 52, не считая вас. Остальные получат сообщения, когда "
                            "появятся."));
    QCOMPARE(AirStrings::text(AirStrings::Text::GroupMembersOld),
             QStringLiteral("Давно не были в сети"));
}

/**
 * 0.2.56: toxcore's connection (-1 disconnected, 0 connecting, 1 connected) and its peer count,
 * which counts you too: a text goes to a group that is not disconnected and confirmed someone else,
 * one still connecting too (a founder's group back from the save, which its members reach), never
 * to one with you alone (a group just made, or every member timed out), nor when the count failed
 * (UINT32_MAX).
 */
void TestAirGroup::aTextGoesOnlyOnceTheGroupConfirmedSomeoneElse()
{
    QVERIFY(Air::groupTakesText(1, 2));
    QVERIFY(Air::groupTakesText(1, 50));
    QVERIFY(Air::groupTakesText(0, 2));
    QVERIFY(!Air::groupTakesText(1, 1));
    QVERIFY(!Air::groupTakesText(1, 0));
    QVERIFY(!Air::groupTakesText(1, std::numeric_limits<quint32>::max()));
    QVERIFY(!Air::groupTakesText(0, std::numeric_limits<quint32>::max()));
    QVERIFY(!Air::groupTakesText(0, 1));
    QVERIFY(!Air::groupTakesText(-1, 2));
}

/**
 * 0.2.56: the page counts a member online only while toxcore has a path to them: direct (UDP), or
 * through a relay of the groups. toxcore says TCP for every other member it lists, as for two
 * members who never reached each other: the page said "2 online" and "all 2 get it at once" to one
 * of them while neither got the other's texts.
 */
void TestAirGroup::aMemberIsReachableDirectlyOrThroughARelayOfTheGroups()
{
    // TOX_CONNECTION_NONE, TOX_CONNECTION_TCP and TOX_CONNECTION_UDP.
    constexpr int none = 0;
    constexpr int tcp = 1;
    constexpr int udp = 2;
    QVERIFY(Air::groupPeerReachable(udp, 0));
    QVERIFY(Air::groupPeerReachable(udp, 3));
    QVERIFY(Air::groupPeerReachable(tcp, 1));
    QVERIFY(!Air::groupPeerReachable(tcp, 0));
    QVERIFY(!Air::groupPeerReachable(none, 3));
    // KHANDAQ (GRP-02, rule 5): what the member's own page says under Link.
    QCOMPARE(Air::memberLinkOf(udp, 0), Air::MemberLink::Direct);
    QCOMPARE(Air::memberLinkOf(tcp, 2), Air::MemberLink::Relay);
    QCOMPARE(Air::memberLinkOf(tcp, 0), Air::MemberLink::None);
    QCOMPARE(Air::memberLinkOf(none, 2), Air::MemberLink::None);

    // What the head and the line under the field say then: one of the two others online.
    const Air::GroupReach reach = Air::GroupReach::make(3, 3, 1, true);
    QCOMPARE(Air::GroupHint::make(reach).kind, Air::GroupHint::Kind::Some);
}

void TestAirGroup::observersAndTheVoiceStateDecideWhoWrites()
{
    using Air::ComposeRight;
    using Air::GroupRole;
    using Air::GroupVoice;
    for (const GroupVoice voice : {GroupVoice::All, GroupVoice::Moderators, GroupVoice::Founder}) {
        QCOMPARE(Air::composeRight(GroupRole::Observer, voice), ComposeRight::Observer);
    }
    QCOMPARE(Air::composeRight(GroupRole::Member, GroupVoice::All), ComposeRight::Write);
    QCOMPARE(Air::composeRight(GroupRole::Member, GroupVoice::Moderators),
             ComposeRight::ModeratorsOnly);
    QCOMPARE(Air::composeRight(GroupRole::Moderator, GroupVoice::Moderators), ComposeRight::Write);
    QCOMPARE(Air::composeRight(GroupRole::Founder, GroupVoice::Moderators), ComposeRight::Write);
    QCOMPARE(Air::composeRight(GroupRole::Moderator, GroupVoice::Founder), ComposeRight::FounderOnly);
    QCOMPARE(Air::composeRight(GroupRole::Founder, GroupVoice::Founder), ComposeRight::Write);

    QVERIFY(AirStrings::groupReadOnlyText(ComposeRight::Write).isEmpty());
    QVERIFY(AirStrings::groupAskText(ComposeRight::Write).isEmpty());
    QCOMPARE(AirStrings::groupReadOnlyText(ComposeRight::Observer),
             QStringLiteral(
                 "Read only. You are an observer: a moderator can give you the right to write."));
    QCOMPARE(AirStrings::groupAskText(ComposeRight::Observer),
             QStringLiteral("Write to a moderator"));
    QCOMPARE(AirStrings::groupAskText(ComposeRight::ModeratorsOnly),
             QStringLiteral("Write to a moderator"));
    QCOMPARE(AirStrings::groupAskText(ComposeRight::FounderOnly),
             QStringLiteral("Write to the founder"));

    // toxcore refuses an observer's private messages and drops them on the other side, so the
    // button waits for an observer even with moderators online; otherwise only for nobody to ask.
    const QString observerWaits = QStringLiteral(
        "An observer cannot write here, not even privately: ask a moderator outside the group.");
    QCOMPARE(AirStrings::groupAskUnavailableText(ComposeRight::Observer, false), observerWaits);
    QCOMPARE(AirStrings::groupAskUnavailableText(ComposeRight::Observer, true), observerWaits);
    QVERIFY(AirStrings::groupAskUnavailableText(ComposeRight::ModeratorsOnly, false).isEmpty());
    QCOMPARE(AirStrings::groupAskUnavailableText(ComposeRight::ModeratorsOnly, true),
             QStringLiteral("No moderator of this group is known yet"));
    QCOMPARE(AirStrings::groupAskUnavailableText(ComposeRight::FounderOnly, true),
             QStringLiteral("No moderator of this group is known yet"));
    QVERIFY(AirStrings::groupAskUnavailableText(ComposeRight::Write, true).isEmpty());

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupReadOnlyText(ComposeRight::Observer),
             QStringLiteral("Только чтение. Вы наблюдатель: право писать может дать модератор."));
    QCOMPARE(AirStrings::groupAskText(ComposeRight::Observer),
             QStringLiteral("Написать модератору"));
    QCOMPARE(
        AirStrings::groupAskUnavailableText(ComposeRight::Observer, false),
        QStringLiteral(
            "Наблюдатель не может писать здесь, даже лично: попросите модератора вне группы."));
}

/**
 * KHANDAQ (parity GRP-05): the words of your role agree with who may write (design/DESIGN.md,
 * "Your role"). A member writes where every member may; elsewhere the role says who does, in the
 * words of the bar that stands in place of the field. The founder, a moderator and an observer keep
 * their words whoever writes.
 */
void TestAirGroup::yourRoleSaysYouWriteOnlyWhereYouMay()
{
    using Air::ComposeRight;
    using Air::GroupRole;
    using Air::GroupVoice;
    const QString writes =
        QStringLiteral("You are a member. You write in the group; the founder and the moderators "
                       "manage it.");
    QCOMPARE(AirStrings::groupRoleExplanation(GroupRole::Member, GroupVoice::All), writes);
    QCOMPARE(AirStrings::groupRoleExplanation(GroupRole::Member, GroupVoice::Moderators),
             QStringLiteral("Read only. Here only the moderators and the founder write."));
    QCOMPARE(AirStrings::groupRoleExplanation(GroupRole::Member, GroupVoice::Founder),
             QStringLiteral("Read only. Here only the founder writes."));
    for (const GroupRole role :
         {GroupRole::Founder, GroupRole::Moderator, GroupRole::Member, GroupRole::Observer}) {
        for (const GroupVoice voice :
             {GroupVoice::All, GroupVoice::Moderators, GroupVoice::Founder}) {
            const QString said = AirStrings::groupRoleExplanation(role, voice);
            // Whoever is told they write may write, and a member who may not is told why.
            QVERIFY(!said.contains(QStringLiteral("You write"))
                    || Air::composeRight(role, voice) == ComposeRight::Write);
            if (role == GroupRole::Member && Air::composeRight(role, voice) != ComposeRight::Write) {
                QCOMPARE(said, AirStrings::groupReadOnlyText(Air::composeRight(role, voice)));
            }
            if (role != GroupRole::Member) {
                QCOMPARE(said, AirStrings::groupRoleExplanation(role, GroupVoice::All));
            }
        }
    }

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupRoleExplanation(GroupRole::Member, GroupVoice::Moderators),
             QStringLiteral("Только чтение. Здесь пишут только модераторы и основатель."));
    use(QStringLiteral("ar"));
    QCOMPARE(AirStrings::groupRoleExplanation(GroupRole::Member, GroupVoice::Moderators),
             QStringLiteral("قراءة فقط. يكتب هنا المشرفون والمؤسس فقط."));
}

/**
 * KHANDAQ (inbox #13, 27.11): a rename sets the topic, which toxcore lets an observer never set,
 * and only the founder and the moderators while the topic lock is on, as it is in a new group.
 * Where toxcore refuses it all the same, the error says the name was not changed.
 */
void TestAirGroup::onlyWhoMaySetTheTopicRenamesTheGroup()
{
    using Air::GroupRole;
    for (const bool locked : {true, false}) {
        QVERIFY(Air::canRenameGroup(GroupRole::Founder, locked));
        QVERIFY(Air::canRenameGroup(GroupRole::Moderator, locked));
        QVERIFY(!Air::canRenameGroup(GroupRole::Observer, locked));
    }
    QVERIFY(!Air::canRenameGroup(GroupRole::Member, true));
    QVERIFY(Air::canRenameGroup(GroupRole::Member, false));

    using AirStrings::Text;
    QCOMPARE(AirStrings::text(Text::ErrorGroupRenameTitle),
             QStringLiteral("Couldn't change the name"));
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::text(Text::ErrorGroupRenameTitle),
             QStringLiteral("Не удалось сменить название"));
    use(QStringLiteral("ar"));
    QCOMPARE(AirStrings::text(Text::ErrorGroupRenameTitle), QStringLiteral("تعذّر تغيير الاسم"));
    use(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::text(Text::ErrorGroupRenameTitle), QStringLiteral("无法更改名称"));
}

void TestAirGroup::founderAndModeratorsChangeRolesWithinTheirRights()
{
    using Air::GroupRole;
    using Air::MemberAction;
    const QVector<GroupRole> roles = {GroupRole::Founder, GroupRole::Moderator, GroupRole::Member,
                                      GroupRole::Observer};
    for (const GroupRole target : roles) {
        for (const GroupRole role : roles) {
            QVERIFY2(!Air::canSetRole(role, target, GroupRole::Member), "a member manages nothing");
            QVERIFY2(!Air::canSetRole(role, target, GroupRole::Observer),
                     "an observer manages nothing");
            QVERIFY2(!Air::canSetRole(GroupRole::Founder, target, GroupRole::Founder),
                     "nobody is made founder");
            QVERIFY2(!Air::canSetRole(role, GroupRole::Founder, GroupRole::Founder),
                     "the founder's role stays");
        }
        QVERIFY(!Air::canRemove(target, GroupRole::Member));
        QVERIFY(!Air::canRemove(target, GroupRole::Observer));
    }
    QCOMPARE(Air::roleRank(GroupRole::Founder), 0);
    QCOMPARE(Air::roleRank(GroupRole::Observer), 3);

    using Actions = QVector<MemberAction>;
    QCOMPARE(Air::memberActions(GroupRole::Member, GroupRole::Founder),
             Actions({MemberAction::MakeModerator, MemberAction::MakeObserver, MemberAction::Remove}));
    QCOMPARE(Air::memberActions(GroupRole::Moderator, GroupRole::Founder),
             Actions({MemberAction::MakeMember, MemberAction::MakeObserver, MemberAction::Remove}));
    QCOMPARE(Air::memberActions(GroupRole::Observer, GroupRole::Founder),
             Actions({MemberAction::MakeModerator, MemberAction::MakeMember, MemberAction::Remove}));
    QVERIFY(Air::memberActions(GroupRole::Founder, GroupRole::Founder).isEmpty());

    QCOMPARE(Air::memberActions(GroupRole::Member, GroupRole::Moderator),
             Actions({MemberAction::MakeObserver, MemberAction::Remove}));
    QCOMPARE(Air::memberActions(GroupRole::Observer, GroupRole::Moderator),
             Actions({MemberAction::MakeMember, MemberAction::Remove}));
    QVERIFY2(Air::memberActions(GroupRole::Moderator, GroupRole::Moderator).isEmpty(),
             "moderators do not manage each other");
    QVERIFY(Air::memberActions(GroupRole::Founder, GroupRole::Moderator).isEmpty());
    QVERIFY(Air::memberActions(GroupRole::Member, GroupRole::Member).isEmpty());

    GroupRole role = GroupRole::Member;
    QVERIFY(Air::actionRole(MemberAction::MakeObserver, &role));
    QCOMPARE(role, GroupRole::Observer);
    QVERIFY(!Air::actionRole(MemberAction::Remove, &role));
}

namespace {
Air::GroupRole roleOfCase(const QString& word)
{
    using Air::GroupRole;
    if (word == QLatin1String("founder")) {
        return GroupRole::Founder;
    }
    if (word == QLatin1String("moderator")) {
        return GroupRole::Moderator;
    }
    return word == QLatin1String("observer") ? GroupRole::Observer : GroupRole::Member;
}

QString itemWord(Air::MemberItem item)
{
    switch (item) {
    case Air::MemberItem::Write:
        return QStringLiteral("write");
    case Air::MemberItem::Open:
        return QStringLiteral("open");
    case Air::MemberItem::Add:
        return QStringLiteral("add");
    case Air::MemberItem::CopyId:
        return QStringLiteral("copyId");
    case Air::MemberItem::Mute:
        return QStringLiteral("mute");
    case Air::MemberItem::Unmute:
        return QStringLiteral("unmute");
    case Air::MemberItem::Hide:
        return QStringLiteral("hide");
    case Air::MemberItem::Show:
        return QStringLiteral("show");
    case Air::MemberItem::Details:
        return QStringLiteral("details");
    case Air::MemberItem::BotInfo:
        return QStringLiteral("botInfo");
    case Air::MemberItem::MakeModerator:
        return QStringLiteral("makeModerator");
    case Air::MemberItem::MakeMember:
        return QStringLiteral("makeMember");
    case Air::MemberItem::MakeObserver:
        return QStringLiteral("makeObserver");
    case Air::MemberItem::Remove:
        return QStringLiteral("remove");
    }
    return QString();
}

/** What a `menu` case of version 2 of the vectors says of the member. */
Air::MemberFacts memberOfCase(const QJsonObject& fields)
{
    Air::MemberFacts member;
    member.self = fields.value(QStringLiteral("self")).toBool();
    member.groupLeft = fields.value(QStringLiteral("groupLeft")).toBool();
    member.listed = fields.value(QStringLiteral("listed")).toBool();
    member.key = fields.value(QStringLiteral("key")).toBool();
    member.contact = fields.value(QStringLiteral("contact")).toBool();
    member.id = fields.value(QStringLiteral("id")).toBool();
    member.muted = fields.value(QStringLiteral("muted")).toBool();
    member.hidden = fields.value(QStringLiteral("hidden")).toBool();
    member.name = fields.value(QStringLiteral("name")).toString();
    member.role = roleOfCase(fields.value(QStringLiteral("role")).toString());
    member.selfRole = roleOfCase(fields.value(QStringLiteral("selfRole")).toString());
    return member;
}
} // namespace

/**
 * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 2): every `menu` case of version 2 of the
 * vectors, the items and their order; the actions of rule 3 are the role items.
 */
void TestAirGroup::theMemberMenuIsWhatTheMenuVectorsSay()
{
    const QJsonArray cases = settingsV2Cases(QStringLiteral("menu"));
    QVERIFY(cases.size() >= 21);
    for (const QJsonValue value : cases) {
        const QJsonObject one = value.toObject();
        const Air::MemberFacts member = memberOfCase(one.value(QStringLiteral("member")).toObject());
        QStringList said;
        for (const Air::MemberItem item : Air::memberItems(member)) {
            said.append(itemWord(item));
        }
        QStringList expected;
        for (const QJsonValue word : one.value(QStringLiteral("expect")).toArray()) {
            expected.append(word.toString());
        }
        const QString name = one.value(QStringLiteral("name")).toString();
        QVERIFY2(said == expected, qPrintable(name + QStringLiteral(": ") + said.join(QLatin1Char(','))));
        // KHANDAQ (GRP-02, rule 5): the member's own page shows their key while they are not a
        // contact.
        const QJsonObject page = one.value(QStringLiteral("page")).toObject();
        QVERIFY2(page.contains(QStringLiteral("keyBox")), qPrintable(name));
        QVERIFY2(Air::memberPageShowsKey(member) == page.value(QStringLiteral("keyBox")).toBool(),
                 qPrintable(name));
    }
    Air::MemberAction action = Air::MemberAction::MakeMember;
    QVERIFY(Air::memberItemAction(Air::MemberItem::Remove, &action));
    QCOMPARE(action, Air::MemberAction::Remove);
    QVERIFY(Air::memberItemAction(Air::MemberItem::MakeModerator, &action));
    QCOMPARE(action, Air::MemberAction::MakeModerator);
    QVERIFY(!Air::memberItemAction(Air::MemberItem::Details, &action));
}

/**
 * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): every `menu` case again, the list
 * hidden from us: the same items in the same order, but Add to contacts for a member who is neither
 * the founder nor a moderator; a contact keeps Open the conversation, and the page its key.
 */
void TestAirGroup::aListHiddenFromUsOffersNoAddForAnOrdinaryMember()
{
    const QJsonArray cases = settingsV2Cases(QStringLiteral("menu"));
    QVERIFY(cases.size() >= 21);
    int dropped = 0;
    int kept = 0;
    for (const QJsonValue value : cases) {
        const QJsonObject one = value.toObject();
        Air::MemberFacts member = memberOfCase(one.value(QStringLiteral("member")).toObject());
        QVERIFY(!member.listHidden);
        QVector<Air::MemberItem> expected = Air::memberItems(member);
        const bool showsKey = Air::memberPageShowsKey(member);
        member.listHidden = true;
        const bool manager = member.role == Air::GroupRole::Founder
                             || member.role == Air::GroupRole::Moderator;
        if (manager) {
            kept += expected.count(Air::MemberItem::Add);
        } else {
            dropped += expected.removeAll(Air::MemberItem::Add);
        }
        const QString name = one.value(QStringLiteral("name")).toString();
        QVERIFY2(Air::memberItems(member) == expected, qPrintable(name));
        QVERIFY2(Air::memberPageShowsKey(member) == showsKey, qPrintable(name));
    }
    // The vectors have both: an ordinary member who loses Add, a manager who keeps it.
    QVERIFY(dropped > 0);
    QVERIFY(kept > 0);
}


void TestAirGroup::everyChangeIsAskedInOneSentenceAndToldOnceDone()
{
    using Air::MemberAction;
    // KHANDAQ (names, 30.11.2026): the name isolated, the sentence keeps its order (NAMES.md §6.2).
    const QString amina = Names::isolate(QStringLiteral("Amina"));
    const QString omar = Names::isolate(QStringLiteral("Omar"));
    QCOMPARE(AirStrings::memberActionTitle(MemberAction::MakeModerator, QStringLiteral("Amina")),
             QStringLiteral("Make ") + amina + QStringLiteral(" a moderator?"));
    QCOMPARE(AirStrings::memberActionMessage(MemberAction::MakeModerator),
             QStringLiteral("A moderator makes members observers and back and can remove them."));
    QCOMPARE(AirStrings::memberActionDone(MemberAction::MakeModerator, QStringLiteral("Amina")),
             amina + QStringLiteral(" is a moderator now"));
    QCOMPARE(AirStrings::memberActionTitle(MemberAction::Remove, QStringLiteral("Omar")),
             QStringLiteral("Remove ") + omar + QStringLiteral(" from the group?"));
    QCOMPARE(AirStrings::memberActionDone(MemberAction::Remove, QStringLiteral("Omar")),
             omar + QStringLiteral(" is no longer in the group"));

    use(QStringLiteral("ru"));
    // The name stays as it is written, so it opens the question instead of taking a case ending.
    QCOMPARE(AirStrings::memberActionTitle(MemberAction::MakeObserver, QStringLiteral("Амина")),
             Names::isolate(QStringLiteral("Амина"))
                 + QStringLiteral(": сделать наблюдателем?"));
    QCOMPARE(AirStrings::memberActionDone(MemberAction::MakeMember, QStringLiteral("Омар")),
             Names::isolate(QStringLiteral("Омар")) + QStringLiteral(" теперь участник"));
    QCOMPARE(AirStrings::groupRoleExplanation(Air::GroupRole::Observer, Air::GroupVoice::All),
             QStringLiteral(
                 "Вы наблюдатель: читаете группу, но писать не можете. Право писать может "
                 "дать модератор."));
}

void TestAirGroup::invitationListPutsThoseOnlineFirst()
{
    const QVector<Air::InviteCandidate> candidates = {
        candidate(1, QStringLiteral("Yusuf"), false), candidate(2, QStringLiteral("Bilal"), true),
        candidate(3, QStringLiteral("Amina"), true),  candidate(4, QStringLiteral("Timur"), true),
        candidate(5, QStringLiteral("Aisha"), false), candidate(-1, QStringLiteral("Zaid"), true),
    };
    QStringList order;
    for (const Air::InviteCandidate& one : Air::arrangedInvites(candidates, QString())) {
        order.append(one.name);
    }
    QCOMPARE(order, QStringList({"Amina", "Bilal", "Timur", "Aisha", "Yusuf", "Zaid"}));
    const QVector<Air::InviteCandidate> found =
        Air::arrangedInvites(candidates, QStringLiteral("AMI"));
    QCOMPARE(found.size(), 1);
    QCOMPARE(found.first().name, QStringLiteral("Amina"));

    QVERIFY(candidate(3, QStringLiteral("Amina"), true).canInvite());
    // KHANDAQ (0.2.60): the invitation of a contact offline waits for them on this device.
    QVERIFY2(candidate(1, QStringLiteral("Yusuf"), false).canInvite(),
             "a contact offline is invited too");
    QVERIFY2(!candidate(-1, QStringLiteral("Zaid"), true).canInvite(),
             "no friend number, nothing to send it over");
}

void TestAirGroup::sentInvitationsAreCounted()
{
    using AirStrings::Text;
    QCOMPARE(AirStrings::text(Text::InviteSent, 1), QStringLiteral("Invitation sent"));
    QCOMPARE(AirStrings::text(Text::InviteSent, 3), QStringLiteral("3 invitations sent"));
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::text(Text::InviteSent, 1), QStringLiteral("Отправлено 1 приглашение"));
    QCOMPARE(AirStrings::text(Text::InviteSent, 3), QStringLiteral("Отправлено 3 приглашения"));
    QCOMPARE(AirStrings::text(Text::InviteSent, 5), QStringLiteral("Отправлено 5 приглашений"));
    QCOMPARE(AirStrings::text(Text::InviteLater, 1),
             QStringLiteral("1 приглашение уйдёт при появлении в сети"));
    QCOMPARE(AirStrings::text(Text::InviteLater, 21),
             QStringLiteral("21 приглашение уйдёт при появлении в сети"));
    QCOMPARE(AirStrings::text(Text::InviteLater, 2),
             QStringLiteral("2 приглашения уйдут при появлении в сети"));
    QCOMPARE(AirStrings::text(Text::InviteWhenOnline),
             QStringLiteral("получит приглашение, когда появится"));
    use(QStringLiteral("en"));
    QCOMPARE(AirStrings::text(Text::InviteLater, 1),
             QStringLiteral("Invitation will go once the contact is online"));
    QCOMPARE(AirStrings::text(Text::InviteLater, 2),
             QStringLiteral("2 invitations will go once the contacts are online"));
}

void TestAirGroup::invitationsForOfflineContactsWaitOnThisDevice()
{
    using Air::LocalStore;
    const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);
    const auto friendKey = [](int index) {
        return QStringLiteral("%1").arg(index, 64, 16, QLatin1Char('0')).toUpper();
    };
    LocalStore store;
    QVERIFY2(!store.save().contains("outgoingInvites"), "a store without any writes no field");

    // Kept once, whatever the case of the keys; keys that are not keys are not kept.
    QVERIFY(store.keepOutgoingInvite(peerKey.toLower(), groupKey.toLower(), now, now));
    QVERIFY(!store.keepOutgoingInvite(peerKey, groupKey, now.addSecs(60), now.addSecs(60)));
    QVERIFY(!store.keepOutgoingInvite(QStringLiteral("1B3D"), groupKey, now, now));
    QVERIFY(!store.keepOutgoingInvite(peerKey, QString(), now, now));
    QVERIFY(store.keepOutgoingInvite(otherPeerKey, groupKey, now.addSecs(60), now.addSecs(60)));
    QCOMPARE(store.outgoingInvites().size(), 2);
    QCOMPARE(store.outgoingInvites().first().friendKey, peerKey);
    QCOMPARE(store.outgoingInvites().first().groupKey, groupKey);
    QCOMPARE(store.outgoingInvites().first().date, now.toMSecsSinceEpoch());

    // Kept with the profile; one asked for more than thirty days before the start goes.
    LocalStore reloaded;
    reloaded.load(store.save(), now.addDays(10));
    QVERIFY(reloaded.outgoingInvites() == store.outgoingInvites());
    LocalStore late;
    late.load(store.save(), now.addDays(31));
    QVERIFY(late.outgoingInvites().isEmpty());
    // And while the app runs.
    LocalStore running;
    running.load(store.save(), now);
    QVERIFY(!running.pruneOutgoingInvites(now.addDays(29)));
    QVERIFY(running.pruneOutgoingInvites(now.addDays(30).addSecs(30)));
    QCOMPARE(running.outgoingInvites().size(), 1);
    QCOMPARE(running.outgoingInvites().first().friendKey, otherPeerKey);

    // Sent: it goes, once.
    QVERIFY(reloaded.dropOutgoingInvite(otherPeerKey.toLower(), groupKey));
    QVERIFY(!reloaded.dropOutgoingInvite(otherPeerKey, groupKey));
    QCOMPARE(reloaded.outgoingInvites().size(), 1);

    // A contact removed takes theirs along; a group left takes its own.
    LocalStore forgetting;
    forgetting.load(store.save(), now);
    QVERIFY(forgetting.forget(peerKey));
    QCOMPARE(forgetting.outgoingInvites().size(), 1);
    QCOMPARE(forgetting.outgoingInvites().first().friendKey, otherPeerKey);
    QVERIFY(forgetting.forgetGroup(groupKey));
    QVERIFY(forgetting.outgoingInvites().isEmpty());
    QVERIFY(!forgetting.save().contains("outgoingInvites"));

    // At most outgoingInviteLimit; the oldest make room.
    LocalStore many;
    for (int index = 0; index < LocalStore::outgoingInviteLimit + 3; ++index) {
        QVERIFY(many.keepOutgoingInvite(friendKey(index), groupKey, now, now));
    }
    QCOMPARE(many.outgoingInvites().size(), LocalStore::outgoingInviteLimit);
    QCOMPARE(many.outgoingInvites().first().friendKey, friendKey(3));
}

void TestAirGroup::privacyIsSaidWithItsConsequence()
{
    QCOMPARE(AirStrings::groupPrivacyText(Air::GroupPrivacy::InviteOnly),
             QStringLiteral("By invitation only"));
    QCOMPARE(AirStrings::groupPrivacyNote(Air::GroupPrivacy::Open),
             QStringLiteral("Anyone who has the group key can join, no invitation needed."));
    // A group by invitation only cannot be joined with its key, and says so.
    QCOMPARE(AirStrings::groupPrivacyNote(Air::GroupPrivacy::InviteOnly),
             QStringLiteral("Only people invited by a member can join. "
                            "The group key alone does not let anyone in."));
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::groupPrivacyText(Air::GroupPrivacy::InviteOnly),
             QStringLiteral("Только по приглашению"));
    QCOMPARE(AirStrings::groupPrivacyNote(Air::GroupPrivacy::InviteOnly),
             QStringLiteral("Войти можно только по приглашению кого-то из участников. "
                            "Одного ключа группы для этого мало."));
}

void TestAirGroup::nameIsOneLineAndFitsInFortyEightBytes()
{
    QCOMPARE(Air::cleanGroupName(QStringLiteral("  Book\nclub \r\n2026 ")),
             QStringLiteral("Book club 2026"));
    QCOMPARE(Air::groupNameOverflow(QString(48, QLatin1Char('a'))), 0);
    QCOMPARE(Air::groupNameOverflow(QString(50, QLatin1Char('a'))), 2);
    // Cyrillic takes two bytes a letter: 25 letters are 50 bytes.
    QCOMPARE(Air::groupNameOverflow(QString(25, QChar(0x0436))), 2);
    QCOMPARE(Air::groupNameOverflow(QString(24, QChar(0x0436))), 0);
    // Trimmed before it is counted.
    QCOMPARE(Air::groupNameOverflow(QStringLiteral("  ") + QString(48, QLatin1Char('a'))
                                    + QStringLiteral("  ")),
             0);
    QCOMPARE(Air::groupNameLimitBytes, 48);
}

/**
 * KHANDAQ (inbox #13, 27.11): a group has one name, which Rename in its dossier changes later. The
 * note under the name of a new group speaks of no topic beside it, and the transcript says that the
 * group was renamed, in the four languages of the app.
 */
void TestAirGroup::aGroupHasOneNameThatChangesLater()
{
    using AirStrings::Text;
    // The line GroupChatForm::onTitleChanged writes.
    const auto renamed = [](const QString& member, const QString& name) -> QString {
        SystemMessage line;
        line.messageType = SystemMessageType::titleChanged;
        line.args[0] = member;
        line.args[1] = name;
        return line.toString();
    };

    QCOMPARE(AirStrings::text(Text::NewGroupNameNote),
             QStringLiteral("Everyone you invite sees it. You can change it later in the group "
                            "dossier."));
    QCOMPARE(renamed(QStringLiteral("Amina"), QStringLiteral("Reading circle")),
             QStringLiteral("Amina renamed the group to Reading circle"));
    // A "%1" or a "%2" in a name is part of the name.
    QCOMPARE(renamed(QStringLiteral("Amina %2"), QStringLiteral("Book club %1")),
             QStringLiteral("Amina %2 renamed the group to Book club %1"));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::text(Text::NewGroupNameNote),
             QStringLiteral(
                 "Его увидят все приглашённые. Потом его можно поменять в досье группы."));
    QCOMPARE(renamed(QStringLiteral("Amina"), QStringLiteral("Книжный клуб")),
             QStringLiteral("Amina переименовал(а) группу: Книжный клуб"));

    use(QStringLiteral("ar"));
    QCOMPARE(AirStrings::text(Text::NewGroupNameNote),
             QStringLiteral("سيراه كل من تدعوهم. يمكنك تغييره لاحقًا من ملف المجموعة."));
    QCOMPARE(renamed(QStringLiteral("Amina"), QStringLiteral("Reading circle")),
             QStringLiteral("Amina غيّر اسم المجموعة إلى Reading circle"));

    use(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::text(Text::NewGroupNameNote),
             QStringLiteral("你邀请的每个人都会看到它。之后可以在群组资料中更改。"));
    QCOMPARE(renamed(QStringLiteral("Amina"), QStringLiteral("Reading circle")),
             QStringLiteral("Amina 将群组名称改为 Reading circle"));
}

void TestAirGroup::counterShowsTheLastTenthOfAGroupMessage()
{
    QCOMPARE(Air::groupMessageLimitBytes, 1372);
    QVERIFY(!Air::composeRoom(0, Air::groupMessageLimitBytes).shown);
    QVERIFY(!Air::composeRoom(1234, Air::groupMessageLimitBytes).shown);
    QVERIFY(Air::composeRoom(1235, Air::groupMessageLimitBytes).shown);
    QCOMPARE(Air::composeRoom(1235, Air::groupMessageLimitBytes).left, 137);
    QCOMPARE(Air::composeRoom(1372, Air::groupMessageLimitBytes).left, 0);
    // Over the limit: toxcore would refuse it, so Send waits and the counter says by how much.
    QCOMPARE(Air::composeRoom(1400, Air::groupMessageLimitBytes).left, -28);
    QCOMPARE(AirStrings::groupCounterText(-28),
             QStringLiteral("28 bytes over the limit of a group message"));
    QCOMPARE(AirStrings::groupCounterText(-1),
             QStringLiteral("1 byte over the limit of a group message"));
}

/**
 * KHANDAQ (30.11.2026): every released toxcore counts the byte of the type of a private message
 * when one arrives, and refuses 1 + 1372 (handle_gc_private_message). A private message to a
 * member holds 1371 bytes; a message to the group still holds 1372.
 */
void TestAirGroup::aPrivateMessageHoldsOneByteLessThanAGroupMessage()
{
    QCOMPARE(Air::groupPrivateMessageLimitBytes, 1371);
    QCOMPARE(Air::groupMessageLimitBytes, 1372);
    QCOMPARE(Air::composeRoom(1371, Air::groupPrivateMessageLimitBytes).left, 0);
    QCOMPARE(Air::composeRoom(1372, Air::groupPrivateMessageLimitBytes).left, -1);
    QVERIFY(Air::composeRoom(1372, Air::groupPrivateMessageLimitBytes).shown);
    // Its counter shows the last tenth of it, as the group's does of 1372.
    QVERIFY(!Air::composeRoom(1233, Air::groupPrivateMessageLimitBytes).shown);
    QVERIFY(Air::composeRoom(1234, Air::groupPrivateMessageLimitBytes).shown);
    QCOMPARE(Air::composeRoom(1234, Air::groupPrivateMessageLimitBytes).left, 137);
    // The same 1372 bytes go to the whole group in one message.
    QCOMPARE(Air::composeRoom(1372, Air::groupMessageLimitBytes).left, 0);
}

void TestAirGroup::groupKeyIsCleanedLikeAnIdOfItsOwnLength()
{
    // As pasted from the dossier, the QR code or a message: case, spaces, the prefix of the code.
    QCOMPARE(Air::cleanHex(groupKey.toLower(), Air::toxKeyHexLength), groupKey);
    QCOMPARE(Air::cleanHex(Air::keyLines(groupKey), Air::toxKeyHexLength), groupKey);
    QCOMPARE(Air::cleanHex(QStringLiteral("khandaq:group:") + groupKey.toLower(), Air::toxKeyHexLength),
             groupKey);
    QCOMPARE(Air::cleanHex(QStringLiteral("the key: ") + groupKey + QStringLiteral(", join us"),
                           Air::toxKeyHexLength),
             groupKey);
    // Never longer than a key, and a part of one stays a part.
    QCOMPARE(Air::cleanHex(groupKey + QStringLiteral("ABCD"), Air::toxKeyHexLength), groupKey);
    QCOMPARE(Air::cleanHex(groupKey.left(10), Air::toxKeyHexLength), groupKey.left(10));

    // The key field groups it by four, like the ID field, and stops at 64.
    const Air::IdFieldState typed =
        Air::IdFieldState::regroup(groupKey.left(9).toLower(), 9, Air::toxKeyHexLength);
    QCOMPARE(typed.text, groupKey.left(4) + QLatin1Char(' ') + groupKey.mid(4, 4) + QLatin1Char(' ')
                             + groupKey.mid(8, 1));
    QCOMPARE(typed.caret, typed.text.size());
    const Air::IdFieldState whole =
        Air::IdFieldState::regroup(groupKey + QStringLiteral("FFFF"), 68, Air::toxKeyHexLength);
    QCOMPARE(whole.text, Air::keyGroups(groupKey).join(QLatin1Char(' ')));
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): what the key field of Join a group takes from a text:
 * the key of a group's link of today, the web or the app form, alone or in its invitation, and a
 * key or the start of one, in groups or lines, in lower case, after the prefix of a group's legacy
 * link. A person's whole ID gives none, bare, grouped, after tox: or in their link, nor does a
 * link of ours that does not open, though its body holds a key: the field keeps such a text as it
 * came and says why (the phones' AirGroupKeyVerdict).
 */
void TestAirGroup::theKeyFieldTakesAGroupsLinkAndNoPersonsId()
{
    using Refusal = Air::GroupKeyText::Refusal;
    // A person's whole ID with a correct check (test/model/airmodel_test.cpp).
    const QString person = QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F4795")
                           + QStringLiteral("9FE3E0E21B4B0ACDADE51855D34D34D37CB5");
    // The links tools/links/link_vectors_check.py builds, with "Study circle" and with no name.
    const QString web = QStringLiteral("https://khandaq.org/g#1.") + groupKey
                        + QStringLiteral(".U3R1ZHkgY2lyY2xl.65C8CF");
    const QStringList keys{web,
                           QStringLiteral("khandaq://g/1.") + groupKey + QStringLiteral(".AF2188"),
                           QStringLiteral("Join «Study circle» on Khandaq: ") + web,
                           groupKey.toLower(),
                           Air::keyLines(groupKey),
                           QStringLiteral("khandaq:group:") + groupKey.toLower(),
                           // The legacy link of a group's QR code, its key in groups of four.
                           QStringLiteral("khandaq:group:") + Air::groupedHex(groupKey),
                           QStringLiteral("khandaq://group/") + Air::groupedHex(groupKey)};
    for (const QString& text : keys) {
        const Air::GroupKeyText read = Air::GroupKeyText::of(text);
        QCOMPARE(read.hex, groupKey);
        QVERIFY2(read.refusal == Refusal::None, qPrintable(text));
        QVERIFY(!read.refused());
    }
    QCOMPARE(Air::GroupKeyText::of(groupKey.left(10)).hex, groupKey.left(10));
    QVERIFY(!Air::GroupKeyText::of(groupKey.left(10)).refused());
    QVERIFY(Air::GroupKeyText::of(QString()).hex.isEmpty());
    QVERIFY(!Air::GroupKeyText::of(QString()).refused());

    const QStringList people{
        QStringLiteral("https://khandaq.org/u#1.") + person + QStringLiteral(".6F5E43"),
        QStringLiteral("khandaq://u/1.") + person + QStringLiteral(".6F5E43"),
        QStringLiteral("tox:") + person,
        person,
        person.toLower(),
        Air::groupedHex(person),
        QStringLiteral("khandaq:group:") + Air::groupedHex(person)};
    for (const QString& text : people) {
        const Air::GroupKeyText read = Air::GroupKeyText::of(text);
        QVERIFY2(read.hex.isEmpty(), qPrintable(text));
        QVERIFY2(read.refusal == Refusal::Person, qPrintable(text));
        QVERIFY(read.refused());
    }

    // Damaged, cut short, of a newer version, too long after tox:, a person's damaged.
    const QStringList notOpening{
        QStringLiteral("https://khandaq.org/g#1.") + groupKey + QStringLiteral(".AF2180"),
        QStringLiteral("https://khandaq.org/g#1.") + groupKey,
        QStringLiteral("https://khandaq.org/g#2.") + groupKey + QStringLiteral(".8AFC12"),
        QStringLiteral("tox:") + groupKey + QStringLiteral("ABCD"),
        QStringLiteral("https://khandaq.org/u#1.") + person + QStringLiteral(".6F5E44")};
    for (const QString& text : notOpening) {
        const Air::GroupKeyText read = Air::GroupKeyText::of(text);
        QVERIFY2(read.hex.isEmpty(), qPrintable(text));
        QVERIFY2(read.refusal == Refusal::Link, qPrintable(text));
        QVERIFY(read.refused());
    }
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): hex past a key's 64 characters and short of a
 * person's 76 is no key, as Android reads it (AirGroupKeyVerdict NOT_KEY), and not its first 64,
 * which the field took once: bare, in groups of four, after the legacy prefix, in a sentence.
 */
void TestAirGroup::hexPastAKeyAndShortOfAnIdIsNoKey()
{
    using Refusal = Air::GroupKeyText::Refusal;
    const QString more = groupKey + peerKey;
    for (const int length : {65, 70, 75}) {
        const QString hex = more.left(length);
        const QStringList texts{hex, hex.toLower(), Air::groupedHex(hex),
                                QStringLiteral("khandaq:group:") + Air::groupedHex(hex),
                                QStringLiteral("the key: ") + hex + QStringLiteral(", join us")};
        for (const QString& text : texts) {
            const Air::GroupKeyText read = Air::GroupKeyText::of(text);
            QVERIFY2(read.hex.isEmpty(), qPrintable(text));
            QVERIFY2(read.refused(), qPrintable(text));
            QVERIFY2(read.refusal != Refusal::Person, qPrintable(text));
        }
    }
    // The key itself and a person's whole ID read as they did.
    QCOMPARE(Air::GroupKeyText::of(more.left(64)).hex, groupKey);
    QVERIFY(Air::GroupKeyText::of(more.left(76)).refusal == Refusal::Person);
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): hex past a person's 76 characters is neither a key
 * nor an ID, as Android reads it (AirGroupKeyVerdict NOT_KEY): two keys or two IDs pasted
 * together, an ID with more after it. Only a run of 76 is a person's.
 */
void TestAirGroup::hexPastAPersonsIdIsNoKeyAndNoId()
{
    using Refusal = Air::GroupKeyText::Refusal;
    const QString more = groupKey + peerKey + otherPeerKey;
    for (const int length : {77, 80, 128, 152}) {
        const QString hex = more.left(length);
        const QStringList texts{hex, Air::groupedHex(hex),
                                QStringLiteral("khandaq:group:") + Air::groupedHex(hex),
                                QStringLiteral("my ID: ") + hex};
        for (const QString& text : texts) {
            const Air::GroupKeyText read = Air::GroupKeyText::of(text);
            QVERIFY2(read.hex.isEmpty(), qPrintable(text));
            QVERIFY2(read.refused(), qPrintable(text));
            QVERIFY2(read.refusal != Refusal::Person, qPrintable(text));
        }
    }
}

namespace {
/** The keys of the phones' tests: Android's AirGroupKeyVerdictTest, iOS's AirGroupModelTests. */
const QString androidKey = QStringLiteral("0123456789ABCDEF").repeated(4);
const QString iosKey = QStringLiteral("5D0A7C3E9B1F4A6C8E2D0B5F7A9C1E3D")
                       + QStringLiteral("5B7F9A1C3E5D7B9F1A3C5E7D9B1F3A5C");
/** The group of their links (build-g-name and build-g of tools/links) and a person's link. */
const QString vectorGroup = QStringLiteral("C28CE59C13D3BCD9F8A398F570803A46")
                            + QStringLiteral("F74901571C7F832AA3CF31101CFE6604");
const QString vectorWeb = QStringLiteral("https://khandaq.org/g#1.") + vectorGroup
                          + QStringLiteral(".0KHQtdC80YzRjw.D9A2F0");
const QString vectorPersonLink =
    QStringLiteral("https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D")
    + QStringLiteral("1ED4D1B5AA60E6A3035293080BADF00DB16A.AE7226");
/** A person's whole ID with a correct check (airmodel_test.cpp), and that ID with a wrong one. */
const QString personId = QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F4795")
                         + QStringLiteral("9FE3E0E21B4B0ACDADE51855D34D34D37CB5");
const QString personIdWrongCheck = personId.left(75) + QLatin1Char('6');

/** Hex typed full width, as a Chinese or Japanese keyboard gives it: U+FF10 for 0, U+FF21 for A. */
QString fullWidth(const QString& hex, bool lower = false)
{
    QString wide;
    for (const QChar c : hex) {
        const bool digit = c >= QLatin1Char('0') && c <= QLatin1Char('9');
        const int first = digit ? 0xFF10 : (lower ? 0xFF41 : 0xFF21);
        const int offset = c.unicode() - (digit ? '0' : 'A');
        wide.append(QChar(static_cast<char16_t>(first + offset)));
    }
    return wide;
}

QString inserted(const QString& hex, int at, char16_t character)
{
    return hex.left(at) + QChar(character) + hex.mid(at);
}

void keyRow(const char* tag, const QString& text, const QString& hex,
            Air::GroupKeyText::Refusal refusal = Air::GroupKeyText::Refusal::None)
{
    QTest::newRow(tag) << text << hex << static_cast<int>(refusal);
}
} // namespace

void TestAirGroup::theKeyFieldReadsATextAsBothPhonesDo_data()
{
    using Refusal = Air::GroupKeyText::Refusal;
    QTest::addColumn<QString>("text");
    // The key, or the start of one, the field takes; none when it refuses the text.
    QTest::addColumn<QString>("hex");
    QTest::addColumn<int>("refusal");
    const QString none;
    const QString web = QStringLiteral("https://khandaq.org/g#1.") + vectorGroup;
    const QString app = QStringLiteral("khandaq://g/1.") + vectorGroup;
    const QString invitation =
        QStringLiteral("Join «Семья» on Khandaq: ") + vectorWeb + QLatin1Char('\n');
    const QString otherSite = QStringLiteral("https://example.org/g#1.") + vectorGroup;
    QString androidGrouped;
    for (int i = 0; i < androidKey.size(); i += 4) {
        androidGrouped += androidKey.mid(i, 4) + QChar(i % 16 == 12 ? u'\n' : u' ');
    }

    // Android's AirGroupKeyVerdictTest, every input as it stands. A group already on this device
    // opens in the view (airgroupviews_test): here its key is read.
    keyRow("android: empty", QStringLiteral(""), none);
    keyRow("android: null", QString(), none);
    keyRow("android: spaces and a line break", QStringLiteral("   \n"), none);
    keyRow("android: the start of a key", QStringLiteral("0123 4567 89ab"),
           QStringLiteral("0123456789AB"));
    keyRow("android: a person's 76", androidKey + QStringLiteral("0123456789AB"), none,
           Refusal::Person);
    keyRow("android: XYZ", QStringLiteral("XYZ"), none, Refusal::NotKey);
    keyRow("android: 66", androidKey + QStringLiteral("00"), none, Refusal::NotKey);
    keyRow("android: lower case", androidKey.toLower(), androidKey);
    keyRow("android: a group already here", androidKey, androidKey);
    keyRow("android: 0123", QStringLiteral("0123"), QStringLiteral("0123"));
    keyRow("android: groups and lines", androidGrouped, androidKey);
    keyRow("android: khandaq:group:", QStringLiteral("khandaq:group:") + androidKey, androidKey);
    keyRow("android: KHANDAQ://GROUP/", QStringLiteral("KHANDAQ://GROUP/") + androidKey,
           androidKey);
    keyRow("android: full width", fullWidth(androidKey), androidKey);
    keyRow("android: web, named", vectorWeb, vectorGroup);
    keyRow("android: web", web + QStringLiteral(".6ABFC3"), vectorGroup);
    keyRow("android: app", app + QStringLiteral(".0KHQtdC80YzRjw.D9A2F0"), vectorGroup);
    keyRow("android: invitation", invitation, vectorGroup);
    keyRow("android: web of a group already here", vectorWeb, vectorGroup);
    keyRow("android: a person's link", vectorPersonLink, none, Refusal::Person);
    keyRow("android: damaged", web + QStringLiteral(".6ABFC4"), none, Refusal::Link);
    keyRow("android: another site", otherSite + QStringLiteral(".6ABFC3"), none, Refusal::NotKey);

    // iOS's AirGroupModelTests, testJoinKeyFieldSaysWhatItHolds and
    // testJoinKeyFieldReadsAGroupsLinkOfTodayAsItsKey, every input as it stands.
    keyRow("ios: empty", QStringLiteral(""), none);
    keyRow("ios: a space, a line break, a space", QStringLiteral(" \n "), none);
    keyRow("ios: 40 of 64", iosKey.left(40), iosKey.left(40));
    keyRow("ios: in lines, lower case", Air::keyLines(iosKey).toLower(), iosKey);
    keyRow("ios: khandaq://group/", QStringLiteral("khandaq://group/") + iosKey, iosKey);
    keyRow("ios: KHANDAQ:GROUP:", QStringLiteral("KHANDAQ:GROUP:") + iosKey, iosKey);
    keyRow("ios: full width", fullWidth(iosKey), iosKey);
    keyRow("ios: a person's 76", iosKey + QStringLiteral("0123456789AB"), none, Refusal::Person);
    keyRow("ios: 65", iosKey + QStringLiteral("0"), none, Refusal::NotKey);
    keyRow("ios: Hiking club", QStringLiteral("Hiking club"), none, Refusal::NotKey);
    keyRow("ios: 63 and an Arabic-Indic three", iosKey.left(63) + QStringLiteral("\u0663"), none,
           Refusal::NotKey);
    keyRow("ios: a group already here", iosKey, iosKey);
    keyRow("ios: web, named", vectorWeb, vectorGroup);
    keyRow("ios: web", web + QStringLiteral(".6ABFC3"), vectorGroup);
    keyRow("ios: app", app + QStringLiteral(".0KHQtdC80YzRjw.D9A2F0"), vectorGroup);
    keyRow("ios: invitation", invitation, vectorGroup);
    keyRow("ios: web of a group already here", vectorWeb, vectorGroup);
    keyRow("ios: a person's link", vectorPersonLink, none, Refusal::Person);
    keyRow("ios: damaged", web + QStringLiteral(".6ABFC4"), none, Refusal::Link);
    keyRow("ios: another site", otherSite + QStringLiteral(".6ABFC3"), none, Refusal::NotKey);

    // Texts the desktop read otherwise, each by the branch of AirGroupKeyVerdict.of on both phones
    // it takes (AirGroupKeyVerdict.java, AirGroupModel.swift, their lines). More than hex, no link
    // of a group of today and none of a person: no key (java 99 and 110, swift 1455 and 1464).
    // Before, the key or the ID standing in such a text was taken.
    keyRow("desktop: a key in a sentence",
           QStringLiteral("the key: ") + groupKey + QStringLiteral(", join us"), none,
           Refusal::NotKey);
    keyRow("desktop: a key in groups in a sentence",
           QStringLiteral("the key: ") + Air::groupedHex(groupKey) + QStringLiteral(", join us"),
           none, Refusal::NotKey);
    keyRow("desktop: a key and a full stop", groupKey + QLatin1Char('.'), none, Refusal::NotKey);
    keyRow("desktop: an ID in a sentence", QStringLiteral("my ID: ") + personId, none,
           Refusal::NotKey);
    keyRow("desktop: an ID in groups in a sentence",
           QStringLiteral("my ID: ") + Air::groupedHex(personId), none, Refusal::NotKey);
    // An invisible character is no space and no hex (java 61, swift 1403): no key, as above.
    keyRow("desktop: a zero-width non-joiner in a key", inserted(groupKey, 32, u'\u200C'), none,
           Refusal::NotKey);
    keyRow("desktop: a zero-width joiner in a key", inserted(groupKey, 32, u'\u200D'), none,
           Refusal::NotKey);
    keyRow("desktop: a word joiner in a key", inserted(groupKey, 32, u'\u2060'), none,
           Refusal::NotKey);
    keyRow("desktop: a byte order mark in a key", inserted(groupKey, 32, u'\uFEFF'), none,
           Refusal::NotKey);
    keyRow("desktop: a soft hyphen in a key", inserted(groupKey, 32, u'\u00AD'), none,
           Refusal::NotKey);
    keyRow("desktop: a byte order mark before a key", inserted(groupKey, 0, u'\uFEFF'), none,
           Refusal::NotKey);
    // Only the two prefixes of a group's legacy link come off (java 20 and 69, swift 1398 and
    // 1405); after another the text holds no link of a group of today (java 103, swift 1458) and
    // none of a person (java 109, swift 1461): no key, as above.
    keyRow("desktop: tox: and a key", QStringLiteral("tox:") + groupKey, none, Refusal::NotKey);
    keyRow("desktop: TOX:// and a key", QStringLiteral("TOX://") + groupKey, none,
           Refusal::NotKey);
    keyRow("desktop: khandaq: and a key", QStringLiteral("khandaq:") + groupKey, none,
           Refusal::NotKey);
    keyRow("desktop: KHANDAQ:// and a key", QStringLiteral("KHANDAQ://") + groupKey, none,
           Refusal::NotKey);
    keyRow("desktop: tox-id: and a key", QStringLiteral("tox-id:") + groupKey, none,
           Refusal::NotKey);
    keyRow("desktop: toxid: and a key", QStringLiteral("toxid:") + groupKey, none,
           Refusal::NotKey);
    keyRow("desktop: tox-id: and an ID", QStringLiteral("tox-id:") + personId, none,
           Refusal::NotKey);
    keyRow("desktop: toxid: and an ID", QStringLiteral("toxid:") + personId, none,
           Refusal::NotKey);
    keyRow("desktop: khandaq: and an ID", QStringLiteral("khandaq:") + personId, none,
           Refusal::NotKey);
    // A person's link is a person's wherever it stands (java 109, swift 1461), and a damaged one is
    // no key (java 110, swift 1464): as before.
    keyRow("desktop: tox: and an ID in a sentence",
           QStringLiteral("my id tox:") + personId + QStringLiteral(" thanks"), none,
           Refusal::Person);
    keyRow("desktop: TOX:// and an ID", QStringLiteral("TOX://") + personId, none,
           Refusal::Person);
    keyRow("desktop: tox: and an ID of a wrong check", QStringLiteral("tox:") + personIdWrongCheck,
           none, Refusal::Link);
    // Full-width letters and digits are the ordinary ones (java 56, swift 1404), and spaces of
    // every kind come off (java 61, swift 1403): a whole key (java 124, swift 1475) or the start
    // of one (java 116, swift 1469). Before, the full-width ones gave nothing.
    keyRow("desktop: full width in lower case", fullWidth(groupKey, true), groupKey);
    keyRow("desktop: full width in groups of ideographic spaces",
           Air::keyGroups(fullWidth(groupKey)).join(QChar(0x3000)), groupKey);
    keyRow("desktop: the start of a key in full width", fullWidth(groupKey.left(9)),
           groupKey.left(9));
    keyRow("desktop: groups of no-break spaces", Air::keyGroups(groupKey).join(QChar(0x00A0)),
           groupKey);
    keyRow("desktop: groups of narrow no-break spaces",
           Air::keyGroups(groupKey).join(QChar(0x202F)), groupKey);
    keyRow("desktop: groups of tabs", Air::keyGroups(groupKey).join(QLatin1Char('\t')), groupKey);
    keyRow("desktop: lines of CR LF",
           Air::keyLines(groupKey).replace(QLatin1Char('\n'), QLatin1String("\r\n")), groupKey);
    keyRow("desktop: groups of line separators", Air::keyGroups(groupKey).join(QChar(0x2028)),
           groupKey);
    keyRow("desktop: groups of paragraph separators",
           Air::keyGroups(groupKey).join(QChar(0x2029)), groupKey);
    // Letters past F typed: no key (java 99 and 110, swift 1455 and 1464); before, the field kept
    // the hex letters among them.
    keyRow("desktop: xyz", QStringLiteral("xyz"), none, Refusal::NotKey);
    keyRow("desktop: x after the start of a key",
           Air::groupedHex(groupKey.left(8)) + QLatin1Char('x'), none, Refusal::NotKey);
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): the key field of Join a group reads a text as both
 * phones do, by the branches of their AirGroupKeyVerdict.of in its order, one function for all:
 * every input and verdict of Android's AirGroupKeyVerdictTest and iOS's AirGroupModelTests, and the
 * texts the desktop read otherwise, each with the branch of the phones it takes. The phones'
 * NOT_KEY is NotKey here, or Link for a link of ours that does not open, with the same line.
 */
void TestAirGroup::theKeyFieldReadsATextAsBothPhonesDo()
{
    QFETCH(QString, text);
    QFETCH(QString, hex);
    QFETCH(int, refusal);
    const Air::GroupKeyText read = Air::GroupKeyText::of(text);
    QCOMPARE(read.hex, hex);
    QCOMPARE(static_cast<int>(read.refusal), refusal);
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 5): the name the link of a group carries, as Android
 * names it (HelperGroup.get_effective_group_title): its topic, display-safe and without the emoji
 * the app hides; else its name, cleaned the same; else the name this device kept, all a group we
 * left has; else none. A text with nothing left to show, such an emoji or invisible points alone,
 * names nothing. Khandaq Community goes by its own name, whatever its topic says.
 */
void TestAirGroup::aGroupsLinkGoesByTheNameItShows()
{
    const QByteArray chatId = QByteArray::fromHex(groupKey.toLatin1());
    const QString circle = QStringLiteral("Study circle");
    const QString kept = QStringLiteral("Kept here");
    QCOMPARE(Air::groupLinkName(chatId, QStringLiteral("Reading"), circle, kept),
             QStringLiteral("Reading"));
    QCOMPARE(Air::groupLinkName(chatId, QString(), circle, kept), circle);
    QCOMPARE(Air::groupLinkName(chatId, QString(), QString(), kept), kept);
    QCOMPARE(Air::groupLinkName(chatId, QString(), QString(), QString()), QString());
    // Display-safe: no bidi control, one space between words, no space at the ends.
    QCOMPARE(
        Air::groupLinkName(chatId, QStringLiteral("  Study\u202E   circle \n"), QString(), kept),
        circle);
    QCOMPARE(Air::groupLinkName(chatId, QStringLiteral("Study \U0001F37A circle"), QString(), kept),
             circle);

    const QStringList nothing{QStringLiteral("\U0001F37A"), QStringLiteral("\u200D"),
                              QStringLiteral("\u200B"), QStringLiteral(" \u2060 \uFE0F "),
                              QStringLiteral("\U0001F37A\u200D\U0001F37A"), QStringLiteral("   ")};
    for (const QString& empty : nothing) {
        QCOMPARE(Air::groupShownText(empty), QString());
        QCOMPARE(Air::groupLinkName(chatId, empty, circle, kept), circle);
        QCOMPARE(Air::groupLinkName(chatId, empty, empty, kept), kept);
        QCOMPARE(Air::groupLinkName(chatId, empty, empty, empty), QString());
    }

    // The emoji of living beings, while Settings hides them.
    const bool hiding = EmojiShown::hidesLivingBeings();
    EmojiShown::setHidesLivingBeings(false);
    QCOMPARE(Air::groupLinkName(chatId, QStringLiteral("\U0001F602"), circle, kept),
             QStringLiteral("\U0001F602"));
    EmojiShown::setHidesLivingBeings(true);
    QCOMPARE(Air::groupLinkName(chatId, QStringLiteral("\U0001F602"), circle, kept), circle);
    EmojiShown::setHidesLivingBeings(hiding);

    const QByteArray community = Air::Community::chatId();
    QCOMPARE(
        Air::groupLinkName(community, QStringLiteral("Official Khandaq community"), circle, kept),
        QString::fromLatin1(Air::Community::name));
    QCOMPARE(Air::groupLinkName(community, QString(), QString(), QString()),
             QString::fromLatin1(Air::Community::name));
}

/**
 * KHANDAQ (UX-1, 03.12.2026, #110): a private message of ours sent while our own node is not
 * online waits on this device, after a restart too, and goes in the order written; one that went
 * waits no more. Only ours wait, and a build before this one reads the line as any other.
 */
/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7): a private message that ends goes from the
 * conversation with the member too: that member's line, ours or theirs, with its text, the one
 * written nearest to it; without its text, only one written within 5 s.
 */
void TestAirGroup::aPrivateMessageGoneAtItsEndLeavesItsConversation()
{
    using Air::LocalStore;
    const qint64 now = 1800000000000;
    LocalStore store;
    LocalStore::PrivateLine line;
    line.groupKey = groupKey;
    line.peerKey = peerKey;
    line.ours = true;
    line.text = QStringLiteral("Same words");
    line.date = now;
    QVERIFY(store.addPrivateLine(line));
    line.date = now + 600000;
    QVERIFY(store.addPrivateLine(line));
    LocalStore::PrivateLine theirs = line;
    theirs.ours = false;
    theirs.date = now + 1000;
    QVERIFY(store.addPrivateLine(theirs));
    LocalStore::PrivateLine other = line;
    other.peerKey = otherPeerKey;
    QVERIFY(store.addPrivateLine(other));

    // Of that member and side, the same words: the one written nearest goes.
    QVERIFY(store.removePrivateLine(groupKey.toLower(), peerKey, true, line.text, now + 599000));
    QVector<LocalStore::PrivateLine> left = store.privateLines(groupKey, peerKey);
    QCOMPARE(left.size(), 2);
    QCOMPARE(left.at(0).date, now);
    QVERIFY(left.at(0).ours);
    QVERIFY(!left.at(1).ours);
    // Other words, or nothing near without them: nothing goes.
    QVERIFY(!store.removePrivateLine(groupKey, peerKey, true, QStringLiteral("Other words"), now));
    QVERIFY(!store.removePrivateLine(groupKey, peerKey, false, QString(), now + 7000));
    QVERIFY(store.removePrivateLine(groupKey, peerKey, false, QString(), now + 4000));
    QCOMPARE(store.privateLines(groupKey, peerKey).size(), 1);
    QCOMPARE(store.privateLines(groupKey, otherPeerKey).size(), 1);
}

void TestAirGroup::aPrivateMessageThatWaitsIsKeptUntilItGoes()
{
    using Air::LocalStore;
    const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);
    LocalStore store;
    LocalStore::PrivateLine first;
    first.groupKey = groupKey.toLower();
    first.peerKey = peerKey;
    first.ours = true;
    first.text = QStringLiteral("Salam, shall we meet after Asr?");
    first.date = now.toMSecsSinceEpoch();
    first.waiting = true;
    QVERIFY(store.addPrivateLine(first));
    LocalStore::PrivateLine second = first;
    second.peerKey = otherPeerKey;
    second.text = QStringLiteral("And you?");
    second.date += 1000;
    QVERIFY(store.addPrivateLine(second));
    LocalStore::PrivateLine theirs = first;
    theirs.ours = false;
    theirs.text = QStringLiteral("Theirs never waits");
    theirs.date += 2000;
    QVERIFY(store.addPrivateLine(theirs));
    LocalStore::PrivateLine went = first;
    went.waiting = false;
    went.text = QStringLiteral("Went at once");
    went.date += 3000;
    QVERIFY(store.addPrivateLine(went));

    LocalStore reloaded;
    reloaded.load(store.save(), now);
    QVector<LocalStore::PrivateLine> waiting = reloaded.waitingPrivateLines(groupKey);
    QCOMPARE(waiting.size(), 2);
    QCOMPARE(waiting.at(0).text, first.text);
    QCOMPARE(waiting.at(0).groupKey, groupKey);
    QCOMPARE(waiting.at(1).text, second.text);
    QVERIFY(reloaded.waitingPrivateLines(otherPeerKey).isEmpty());
    const QVector<LocalStore::PrivateLine> lines = reloaded.privateLines(groupKey, peerKey);
    QCOMPARE(lines.size(), 3);
    QVERIFY(lines.at(0).waiting);
    QVERIFY(!lines.at(1).waiting);
    QVERIFY(!lines.at(2).waiting);
    // Written only on the lines that wait.
    QCOMPARE(store.save().count("\"waiting\""), 2);

    QVERIFY(reloaded.privateLineWent(waiting.at(0)));
    QVERIFY(!reloaded.privateLineWent(waiting.at(0)));
    waiting = reloaded.waitingPrivateLines(groupKey);
    QCOMPARE(waiting.size(), 1);
    QCOMPARE(waiting.at(0).text, second.text);
    LocalStore again;
    again.load(reloaded.save(), now);
    QCOMPARE(again.waitingPrivateLines(groupKey).size(), 1);
    QVERIFY(!again.privateLines(groupKey, peerKey).at(0).waiting);
    // Leaving the group takes them along.
    QVERIFY(again.forgetGroup(groupKey));
    QVERIFY(again.waitingPrivateLines(groupKey).isEmpty());
}

void TestAirGroup::privateMessagesStayOnThisDeviceUntilTheGroupIsLeft()
{
    using Air::LocalStore;
    const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);
    LocalStore store;
    LocalStore::PrivateLine line;
    line.groupKey = groupKey.toLower();
    line.peerKey = peerKey;
    line.ours = true;
    line.text = QStringLiteral("Assalamu alaikum, may I write in the group?");
    line.date = now.toMSecsSinceEpoch();
    QVERIFY(store.addPrivateLine(line));
    line.ours = false;
    line.text = QStringLiteral("Wa alaikum assalam, you can now.");
    line.date += 60000;
    QVERIFY(store.addPrivateLine(line));
    LocalStore::PrivateLine other = line;
    other.peerKey = otherPeerKey;
    other.text = QStringLiteral("Another member");
    QVERIFY(store.addPrivateLine(other));

    // Keys that are not keys, and an empty text, are not kept.
    LocalStore::PrivateLine bad = line;
    bad.peerKey = QStringLiteral("1B3D");
    QVERIFY(!store.addPrivateLine(bad));
    bad = line;
    bad.text.clear();
    QVERIFY(!store.addPrivateLine(bad));

    // Kept with the profile: the order, the side and the words come back in the next session.
    LocalStore reloaded;
    reloaded.load(store.save(), now);
    const QVector<LocalStore::PrivateLine> lines = reloaded.privateLines(groupKey, peerKey);
    QCOMPARE(lines.size(), 2);
    QCOMPARE(lines.at(0).groupKey, groupKey);
    QVERIFY(lines.at(0).ours);
    QVERIFY(!lines.at(1).ours);
    QCOMPARE(lines.at(1).text, QStringLiteral("Wa alaikum assalam, you can now."));
    QCOMPARE(reloaded.privateLines(groupKey, otherPeerKey).size(), 1);

    // Each conversation keeps its last privateLimit messages, the oldest go first.
    for (int index = 0; index < LocalStore::privateLimit + 5; ++index) {
        LocalStore::PrivateLine many = line;
        many.text = QString::number(index);
        QVERIFY(reloaded.addPrivateLine(many));
    }
    const QVector<LocalStore::PrivateLine> kept = reloaded.privateLines(groupKey, peerKey);
    QCOMPARE(kept.size(), LocalStore::privateLimit);
    QCOMPARE(kept.first().text, QStringLiteral("5"));
    QCOMPARE(reloaded.privateLines(groupKey, otherPeerKey).size(), 1);

    // Leaving the group takes its private messages and its mute along.
    QVERIFY(reloaded.setMuted(true, groupKey));
    QVERIFY(reloaded.isMuted(groupKey));
    QVERIFY(reloaded.forgetGroup(groupKey));
    QVERIFY(reloaded.privateLines(groupKey, peerKey).isEmpty());
    QVERIFY(reloaded.privateLines(groupKey, otherPeerKey).isEmpty());
    QVERIFY(!reloaded.isMuted(groupKey));
    QVERIFY(!reloaded.forgetGroup(groupKey));
}

/**
 * KHANDAQ (inbox #50, parity with iOS 29.11, GroupKnownMembersTests): after a start toxcore lists
 * only the members who reconnected, and a group of 19 read 7. The members this device knew come
 * back from Air::LocalStore: offline, under the name they had last, else the start of their key,
 * not counted online, and asked nothing until they reconnect. You count once, and a member listed
 * again, on another peer number, is not added twice.
 */
void TestAirGroup::membersKnownFromBeforeAreShownOfflineAfterAStart()
{
    using Air::GroupRole;
    const QString selfKey(64, QLatin1Char('A'));
    const QString bilal(64, QLatin1Char('B'));
    const QString chen(64, QLatin1Char('C'));
    const QString dana(64, QLatin1Char('D'));
    const QString unnamed(64, QLatin1Char('E'));
    // The app starts again: toxcore lists Bilal, who reconnected first, and you, before it lists
    // you, without a key (GroupChatForm::refreshMembers).
    QVector<Air::GroupMember> listed{
        member(std::numeric_limits<quint32>::max(), QStringLiteral("Amina"), GroupRole::Founder,
               true, true),
        member(4, QStringLiteral("Bilal"), GroupRole::Member, true, false, bilal)};
    // An older desktop may have kept you.
    const qint64 now = 1800000000000;
    const QVector<Air::KnownMember> known{
        knownMember(bilal, QStringLiteral("Bilal"), GroupRole::Member, now - 1000),
        knownMember(chen, QStringLiteral("Chen"), GroupRole::Member, now - 1000),
        knownMember(dana.toLower(), QStringLiteral("Dana"), GroupRole::Moderator, now - 1000),
        knownMember(selfKey, QStringLiteral("Amina"), GroupRole::Founder, now - 1000),
        knownMember(unnamed, QString(), GroupRole::Member, now - 1000)};

    const QVector<Air::GroupMember> members =
        Air::sortedRoster(Air::withKnownMembers(listed, known, selfKey, now));
    QCOMPARE(names(members), QStringList({QStringLiteral("Amina"), QStringLiteral("Dana"),
                                          QStringLiteral("Bilal"), QStringLiteral("Chen"),
                                          Air::unnamedAuthorName(unnamed)}));
    QCOMPARE(members.at(2).peerId, 4u);
    QVERIFY(members.at(2).listed);
    for (const int index : {1, 3, 4}) {
        const Air::GroupMember& offline = members.at(index);
        QVERIFY2(!offline.listed, qPrintable(offline.name));
        QVERIFY2(!offline.online, qPrintable(offline.name));
        QVERIFY2(!offline.isSelf, qPrintable(offline.name));
        QCOMPARE(offline.peerId, std::numeric_limits<quint32>::max());
    }
    QCOMPARE(members.at(1).publicKey, dana);
    QCOMPARE(members.at(1).role, GroupRole::Moderator);
    // The header: five members, one of them online.
    int online = 0;
    for (const Air::GroupMember& one : members) {
        online += one.online && !one.isSelf;
    }
    const Air::GroupReach reach = Air::GroupReach::make(2, members.size(), online, true);
    QCOMPARE(reach.total, 5);
    QCOMPARE(reach.online, 1);
    // Dana, a moderator offline since the start, is not offered for a private message.
    QVERIFY(Air::askable(members, false).isEmpty());

    // Dana reconnects, on a peer number of her own: online, and still once.
    listed.append(member(7, QStringLiteral("Dana"), GroupRole::Moderator, true, false, dana));
    const QVector<Air::GroupMember> again =
        Air::sortedRoster(Air::withKnownMembers(listed, known, selfKey, now));
    QCOMPARE(names(again), names(members));
    QCOMPARE(again.at(1).peerId, 7u);
    QVERIFY(again.at(1).listed);
    QVERIFY(again.at(1).online);
    QCOMPARE(names(Air::askable(again, false)), QStringList({QStringLiteral("Dana")}));
}

/**
 * KHANDAQ (inbox #50, parity with iOS 29.11): Air::LocalStore keeps the members of a group by
 * key, with the profile. A new name and role come from the member listed now, you never; a member
 * who left goes, and every member with the group you left. At most knownMemberLimit for a group,
 * the members listed now first and then the ones seen last, and knownMemberTotalLimit in all.
 */
void TestAirGroup::membersKnownInAGroupStayOnThisDeviceUntilTheyOrYouLeave()
{
    using Air::GroupRole;
    using Air::KnownMember;
    using Air::LocalStore;
    const qint64 start = 1800000000000;
    const QString selfKey(64, QLatin1Char('A'));
    const QString bilal(64, QLatin1Char('B'));
    const QString chen(64, QLatin1Char('C'));

    LocalStore store;
    QVERIFY(store.knownMembers(groupKey).isEmpty());
    // You, and a key that is not one, are not kept.
    QVERIFY(store.rememberMembers(
        groupKey.toLower(),
        {knownMember(bilal.toLower(), QStringLiteral("Bilal"), GroupRole::Member),
         knownMember(chen, QStringLiteral("Chen"), GroupRole::Moderator),
         knownMember(selfKey, QStringLiteral("Amina"), GroupRole::Founder),
         knownMember(QStringLiteral("1B3D"), QStringLiteral("Not a key"), GroupRole::Member)},
        selfKey, start));
    QVector<KnownMember> kept = store.knownMembers(groupKey);
    QCOMPARE(kept.size(), 2);
    QCOMPARE(kept.at(0).key, bilal);
    QCOMPARE(kept.at(0).name, QStringLiteral("Bilal"));
    QCOMPARE(kept.at(0).seenMs, start);
    QCOMPARE(kept.at(1).role, GroupRole::Moderator);

    // Listed again a minute later: nothing to write.
    QVERIFY(!store.rememberMembers(
        groupKey,
        {knownMember(bilal, QStringLiteral("Bilal"), GroupRole::Member),
         knownMember(chen, QStringLiteral("Chen"), GroupRole::Moderator)},
        selfKey, start + 60000));
    // A new name and role from the member listed now; an empty name keeps the one they had.
    QVERIFY(store.rememberMembers(
        groupKey,
        {knownMember(bilal, QStringLiteral("Bilal Z"), GroupRole::Moderator),
         knownMember(chen, QString(), GroupRole::Moderator)},
        selfKey, start + 120000));
    kept = store.knownMembers(groupKey);
    QCOMPARE(kept.at(0).name, QStringLiteral("Bilal Z"));
    QCOMPARE(kept.at(0).role, GroupRole::Moderator);
    QCOMPARE(kept.at(1).name, QStringLiteral("Chen"));
    // Written as seen anew only a knownSeenStepMs later. KHANDAQ (inbox #105): while the app runs
    // the time itself is known; a member not listed any more was there until now, and stays as
    // seen then.
    const auto written = [&](int index) {
        LocalStore copy;
        copy.load(store.save(), QDateTime::fromMSecsSinceEpoch(start));
        return copy.knownMembers(groupKey).at(index).seenMs;
    };
    QCOMPARE(kept.at(0).seenMs, start + 120000);
    QCOMPARE(written(0), start);
    const QVector<KnownMember> onlyChen{
        knownMember(chen, QStringLiteral("Chen"), GroupRole::Moderator)};
    QVERIFY(!store.rememberMembers(groupKey, onlyChen, selfKey, start + 180000));
    QVERIFY(store.rememberMembers(groupKey, onlyChen, selfKey,
                                  start + LocalStore::knownSeenStepMs));
    kept = store.knownMembers(groupKey);
    QCOMPARE(kept.size(), 2);
    QCOMPARE(kept.at(0).seenMs, start + 180000);
    QCOMPARE(kept.at(1).seenMs, start + LocalStore::knownSeenStepMs);
    QCOMPARE(written(0), start);
    QCOMPARE(written(1), start + LocalStore::knownSeenStepMs);

    // You, kept while your key in the group was not known yet, go once it is.
    QVERIFY(store.rememberMembers(
        groupKey, {knownMember(selfKey, QStringLiteral("Amina"), GroupRole::Founder)}, QString(),
        start + LocalStore::knownSeenStepMs));
    QCOMPARE(store.knownMembers(groupKey).size(), 3);
    QVERIFY(store.rememberMembers(groupKey, {}, selfKey, start + LocalStore::knownSeenStepMs));
    QCOMPARE(keysOf(store.knownMembers(groupKey)), (QSet<QString>{bilal, chen}));

    // With the profile: the order, the names, the roles and when they were seen, as written, come
    // back, and another group has none of them.
    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::fromMSecsSinceEpoch(start));
    kept = store.knownMembers(groupKey);
    kept[0].seenMs = start;
    QVERIFY(reloaded.knownMembers(groupKey) == kept);
    QVERIFY(reloaded.knownMembers(otherPeerKey).isEmpty());
    // KHANDAQ (inbox #105): one kept with no date was never seen.
    QJsonObject root = QJsonDocument::fromJson(store.save()).object();
    QJsonObject groups = root.value(QStringLiteral("knownMembers")).toObject();
    QCOMPARE(groups.size(), 1);
    const QString group = groups.constBegin().key();
    QJsonArray members = groups.value(group).toArray();
    QJsonObject undated = members.first().toObject();
    undated.remove(QStringLiteral("seen"));
    members.replace(0, undated);
    groups.insert(group, members);
    root.insert(QStringLiteral("knownMembers"), groups);
    LocalStore withoutDate;
    withoutDate.load(QJsonDocument(root).toJson(), QDateTime::fromMSecsSinceEpoch(start));
    QCOMPARE(withoutDate.knownMembers(groupKey).at(0).key, bilal);
    QCOMPARE(withoutDate.knownMembers(groupKey).at(0).seenMs, Q_INT64_C(0));

    // A member who left goes, once; the group you left takes the others along.
    QVERIFY(reloaded.forgetMember(groupKey, chen.toLower()));
    QVERIFY(!reloaded.forgetMember(groupKey, chen));
    QCOMPARE(keysOf(reloaded.knownMembers(groupKey)), (QSet<QString>{bilal}));
    QVERIFY(reloaded.forgetGroup(groupKey));
    QVERIFY(reloaded.knownMembers(groupKey).isEmpty());
    QVERIFY(!reloaded.forgetGroup(groupKey));

    // knownMemberLimit for a group: a group of 150 keeps them all.
    LocalStore crowded;
    QVERIFY(crowded.rememberMembers(groupKey, numberedMembers(1, 1), selfKey, start));
    QVERIFY(crowded.rememberMembers(groupKey, numberedMembers(2, 150), selfKey, start + 1000));
    QCOMPARE(crowded.knownMembers(groupKey).size(), 150);
    QVERIFY(crowded.rememberMembers(groupKey, numberedMembers(151, LocalStore::knownMemberLimit),
                                    selfKey, start + 2000));
    QCOMPARE(crowded.knownMembers(groupKey).size(), LocalStore::knownMemberLimit);
    // One more comes while the others are offline: the one seen longest ago makes room.
    QVERIFY(crowded.rememberMembers(groupKey,
                                    numberedMembers(LocalStore::knownMemberLimit + 1,
                                                    LocalStore::knownMemberLimit + 1),
                                    selfKey, start + 3000));
    const QSet<QString> keys = keysOf(crowded.knownMembers(groupKey));
    QCOMPARE(keys.size(), LocalStore::knownMemberLimit);
    QVERIFY(!keys.contains(numberedKey(1)));
    QVERIFY(keys.contains(keysOf(numberedMembers(2, LocalStore::knownMemberLimit + 1))));
    // A group whose founder let more in at once than that: the members kept stay, and nothing is
    // written for those who do not fit.
    QVERIFY(!crowded.rememberMembers(groupKey,
                                     numberedMembers(1, LocalStore::knownMemberLimit + 100),
                                     selfKey, start + 4000));
    QCOMPARE(keysOf(crowded.knownMembers(groupKey)), keys);

    // knownMemberTotalLimit in all: the member over it makes room in another group, where the one
    // seen longest ago goes.
    LocalStore many;
    constexpr int full = LocalStore::knownMemberTotalLimit / LocalStore::knownMemberLimit;
    constexpr int rest = LocalStore::knownMemberTotalLimit - full * LocalStore::knownMemberLimit;
    for (int index = 0; index < full; ++index) {
        QVERIFY(many.rememberMembers(numberedKey(1000 + index),
                                     numberedMembers(1, LocalStore::knownMemberLimit), selfKey,
                                     start + index));
    }
    const QString last = numberedKey(1000 + full);
    QVERIFY(many.rememberMembers(last, numberedMembers(1, rest), selfKey, start + full));
    const auto total = [](const LocalStore& one) {
        int count = 0;
        for (int index = 0; index <= full; ++index) {
            count += one.knownMembers(numberedKey(1000 + index)).size();
        }
        return count;
    };
    QCOMPARE(total(many), LocalStore::knownMemberTotalLimit);
    QVERIFY(many.rememberMembers(last, numberedMembers(1, rest + 1), selfKey, start + full + 1));
    QCOMPARE(total(many), LocalStore::knownMemberTotalLimit);
    QCOMPARE(many.knownMembers(last).size(), rest + 1);
    QCOMPARE(many.knownMembers(numberedKey(1000)).size(), LocalStore::knownMemberLimit - 1);
    QCOMPARE(many.knownMembers(numberedKey(1001)).size(), LocalStore::knownMemberLimit);
    LocalStore manyReloaded;
    manyReloaded.load(many.save(), QDateTime::fromMSecsSinceEpoch(start));
    QCOMPARE(total(manyReloaded), LocalStore::knownMemberTotalLimit);
}

/**
 * KHANDAQ (inbox #76, 29.11.2026): the name a member known in a group gave themselves when it
 * listed them last is found by their key, in either case, and in that group only
 * (Air::LocalStore::knownMemberName): what their entries show while toxcore lists them not. None
 * for a member who gave none, nor once they left.
 */
void TestAirGroup::aKnownMemberIsNamedByTheirKeyInTheirGroupOnly()
{
    using Air::GroupRole;
    using Air::LocalStore;
    const qint64 start = 1800000000000;
    const QString selfKey(64, QLatin1Char('A'));
    const QString bilal(64, QLatin1Char('B'));
    const QString chen(64, QLatin1Char('C'));

    LocalStore store;
    QVERIFY(store.knownMemberName(groupKey, bilal).isEmpty());
    QVERIFY(store.rememberMembers(
        groupKey,
        {knownMember(bilal, QStringLiteral("t.me/bilal"), GroupRole::Member),
         knownMember(chen, QString(), GroupRole::Member)},
        selfKey, start));
    // He renames himself: the group lists him so.
    QVERIFY(store.rememberMembers(
        groupKey, {knownMember(bilal, QStringLiteral("Bilal Rahman"), GroupRole::Member)},
        selfKey, start + 1000));
    QCOMPARE(store.knownMemberName(groupKey, bilal), QStringLiteral("Bilal Rahman"));
    QCOMPARE(store.knownMemberName(groupKey.toLower(), bilal.toLower()),
             QStringLiteral("Bilal Rahman"));
    QVERIFY(store.knownMemberName(otherPeerKey, bilal).isEmpty());
    QVERIFY(store.knownMemberName(groupKey, chen).isEmpty());
    QVERIFY(store.knownMemberName(groupKey, selfKey).isEmpty());

    QVERIFY(store.forgetMember(groupKey, bilal));
    QVERIFY(store.knownMemberName(groupKey, bilal).isEmpty());
}

/**
 * KHANDAQ (inbox #74, spec B4): NGC gives us a new key at every join of a group, and the members
 * keep the one we had until they forget it. None of our keys is a member: not in the roster, not
 * among those kept as "not in the group now" (who may be offered for a mention), and one kept
 * before this build goes.
 */
void TestAirGroup::noKeyWeHadInTheGroupIsOneOfItsMembers()
{
    using Air::GroupRole;
    const qint64 start = 1800000000000;
    const QString nowKey(64, QLatin1Char('A'));
    const QString oldKey(64, QLatin1Char('B'));
    const QString olderKey(64, QLatin1Char('C'));
    const QString dana(64, QLatin1Char('D'));
    const QStringList ownKeys{nowKey, oldKey, olderKey.toLower()};

    // The members listed now: you under the key you have, and a member who still lists the key
    // you had, as toxcore lists a peer it has not heard leave.
    const QVector<Air::KnownMember> listed{
        knownMember(nowKey, QStringLiteral("Amina"), GroupRole::Founder),
        knownMember(oldKey, QStringLiteral("Amina"), GroupRole::Member),
        knownMember(dana, QStringLiteral("Dana"), GroupRole::Member)};
    Air::LocalStore store;
    // A build before this one kept the key you had, as a member it saw.
    QVERIFY(store.rememberMembers(groupKey,
                                  {knownMember(olderKey, QStringLiteral("H"), GroupRole::Member)},
                                  nowKey, start));
    QCOMPARE(keysOf(store.knownMembers(groupKey)), QSet<QString>{olderKey});
    QVERIFY(store.rememberMembers(groupKey, listed, ownKeys, start + 1000));
    QCOMPARE(keysOf(store.knownMembers(groupKey)), QSet<QString>{dana});
    // Nothing more to write the next time.
    QVERIFY(!store.rememberMembers(groupKey, listed, ownKeys, start + 2000));

    QVector<Air::GroupMember> roster{
        member(0, QStringLiteral("Amina"), GroupRole::Founder, true, true, nowKey),
        member(3, QStringLiteral("Dana"), GroupRole::Member, true, false, dana)};
    const QVector<Air::KnownMember> known{
        knownMember(oldKey, QStringLiteral("Amina"), GroupRole::Member),
        knownMember(olderKey, QStringLiteral("H"), GroupRole::Member),
        knownMember(dana, QStringLiteral("Dana"), GroupRole::Member)};
    const QVector<Air::GroupMember> members = Air::withKnownMembers(roster, known, ownKeys, start);
    QCOMPARE(names(members), QStringList({QStringLiteral("Amina"), QStringLiteral("Dana")}));
    // With the key you have alone, as before: the keys you had show as members gone.
    QCOMPARE(Air::withKnownMembers(roster, known, nowKey, start).size(), 4);
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): History for new members, the setting a member holds of each
 * group (docs/DESIGN-history-new-members.md, section 1): unknown until the founder is heard, then
 * the last value taken; the founder's own choice is its value too; Khandaq Community is Visible
 * whatever comes, and takes nothing. Across a launch, in a store an older desktop reads; a store
 * of before has none, and a value that is no setting is none. The group left takes it along.
 */
void TestAirGroup::historyForNewMembersHoldsTheFoundersSettingOfEachGroup()
{
    namespace NMH = Air::NewMemberHistory;
    using Air::LocalStore;
    const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);
    const QByteArray chatId = QByteArray::fromHex(groupKey.toLatin1());
    const QByteArray otherChatId = QByteArray::fromHex(otherPeerKey.toLatin1());
    const QByteArray community = Air::Community::chatId();

    LocalStore store;
    QCOMPARE(store.newMemberHistoryHeld(chatId), NMH::settingUnknown);
    QCOMPARE(store.newMemberHistoryOwn(chatId), NMH::settingUnknown);
    QCOMPARE(store.newMemberHistoryHeld(community), NMH::settingVisible);
    QVERIFY(!store.save().contains("newMemberHistory"));

    QVERIFY(store.holdNewMemberHistory(chatId, NMH::settingVisible));
    QVERIFY(!store.holdNewMemberHistory(chatId, NMH::settingVisible));
    QVERIFY(!store.holdNewMemberHistory(chatId, NMH::settingUnknown));
    QVERIFY(!store.holdNewMemberHistory(chatId, 2));
    QCOMPARE(store.newMemberHistoryHeld(chatId), NMH::settingVisible);
    QCOMPARE(store.newMemberHistoryHeld(otherChatId), NMH::settingUnknown);
    // Heard is not chosen: a member who never chose here tells nobody (rule 6).
    QCOMPARE(store.newMemberHistoryOwn(chatId), NMH::settingUnknown);
    QVERIFY(store.holdNewMemberHistory(chatId, NMH::settingHidden));
    QCOMPARE(store.newMemberHistoryHeld(chatId), NMH::settingHidden);

    // The founder's choice is held too; the same choice again changes nothing.
    QVERIFY(store.chooseNewMemberHistory(otherChatId, true));
    QVERIFY(!store.chooseNewMemberHistory(otherChatId, true));
    QCOMPARE(store.newMemberHistoryOwn(otherChatId), NMH::settingVisible);
    QCOMPARE(store.newMemberHistoryHeld(otherChatId), NMH::settingVisible);

    // Khandaq Community: Visible without any packet, and nothing kept for it (rule 4).
    QVERIFY(!store.holdNewMemberHistory(community, NMH::settingHidden));
    QVERIFY(!store.chooseNewMemberHistory(community, false));
    QCOMPARE(store.newMemberHistoryHeld(community), NMH::settingVisible);
    QCOMPARE(store.newMemberHistoryOwn(community), NMH::settingUnknown);
    // Nor for what is no chat id.
    QVERIFY(!store.holdNewMemberHistory(chatId.left(31), NMH::settingVisible));
    QVERIFY(!store.chooseNewMemberHistory(QByteArray(), true));

    // With the profile, in a store of the same version: an older desktop skips the field.
    const QByteArray saved = store.save();
    QCOMPARE(QJsonDocument::fromJson(saved).object().value(QStringLiteral("version")).toInt(), 1);
    QVERIFY(!saved.contains(groupKey.toLatin1()) && !saved.contains(groupKey.toLower().toLatin1()));
    LocalStore reloaded;
    reloaded.load(saved, now);
    QCOMPARE(reloaded.newMemberHistoryHeld(chatId), NMH::settingHidden);
    QCOMPARE(reloaded.newMemberHistoryOwn(chatId), NMH::settingUnknown);
    QCOMPARE(reloaded.newMemberHistoryOwn(otherChatId), NMH::settingVisible);

    // A store of before reads as before; a value that is no setting is none.
    LocalStore before;
    before.load(QByteArrayLiteral("{\"version\":1,\"contacts\":{}}"), now);
    QCOMPARE(before.newMemberHistoryHeld(chatId), NMH::settingUnknown);
    QJsonObject root = QJsonDocument::fromJson(saved).object();
    QJsonObject history = root.value(QStringLiteral("newMemberHistory")).toObject();
    QJsonObject groups = history.value(QStringLiteral("groups")).toObject();
    const QString hash = LocalStore::hashedKey(groupKey);
    QJsonObject kept = groups.value(hash).toObject();
    kept.insert(QStringLiteral("held"), 7);
    groups.insert(hash, kept);
    groups.insert(QStringLiteral("not a hash"), kept);
    history.insert(QStringLiteral("groups"), groups);
    root.insert(QStringLiteral("newMemberHistory"), history);
    LocalStore damaged;
    damaged.load(QJsonDocument(root).toJson(), now);
    QCOMPARE(damaged.newMemberHistoryHeld(chatId), NMH::settingUnknown);
    QCOMPARE(damaged.newMemberHistoryOwn(otherChatId), NMH::settingVisible);

    // Leaving the group: what it held goes with it, and a join again starts unknown (rule 6).
    QVERIFY(reloaded.forgetGroup(groupKey.toLower()));
    QCOMPARE(reloaded.newMemberHistoryHeld(chatId), NMH::settingUnknown);
    QCOMPARE(reloaded.newMemberHistoryOwn(otherChatId), NMH::settingVisible);
    QVERIFY(reloaded.forgetNewMemberHistory(otherChatId));
    QVERIFY(!reloaded.forgetNewMemberHistory(otherChatId));
    QVERIFY(!reloaded.save().contains("newMemberHistory"));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): a device that joins a group it did not hold is a new member: it
 * keeps when it joined (rule 21) and its attempt waits from then (rules 8 and 20). An attempt over
 * waits no more and is not made again for that join; a join again starts one anew; a group made
 * here has none. Across a launch; a group left takes it along.
 */
void TestAirGroup::historyForNewMembersKeepsTheJoinAndItsAttempt()
{
    using Air::LocalStore;
    const qint64 start = 1800000000000;
    const QByteArray chatId = QByteArray::fromHex(groupKey.toLatin1());
    const QByteArray made = QByteArray::fromHex(otherPeerKey.toLatin1());

    LocalStore store;
    QCOMPARE(store.newMemberHistoryJoinedAt(chatId), Q_INT64_C(0));
    QCOMPARE(store.newMemberHistoryAttemptSince(chatId), Q_INT64_C(0));
    QVERIFY(!store.newMemberHistoryAttemptOver(chatId));

    QVERIFY(store.newMemberHistoryJoined(chatId, start));
    QVERIFY(!store.newMemberHistoryJoined(chatId, start));
    QCOMPARE(store.newMemberHistoryJoinedAt(chatId), start);
    QCOMPARE(store.newMemberHistoryAttemptSince(chatId), start);
    QVERIFY(!store.isNewMemberHistoryAttemptOver(chatId));
    QVERIFY(store.newMemberHistoryJoined(made, start, false));
    QCOMPARE(store.newMemberHistoryJoinedAt(made), start);
    QCOMPARE(store.newMemberHistoryAttemptSince(made), Q_INT64_C(0));
    QVERIFY(!store.newMemberHistoryJoined(QByteArray(16, 'x'), start));

    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::fromMSecsSinceEpoch(start + 60000));
    QCOMPARE(reloaded.newMemberHistoryJoinedAt(chatId), start);
    QCOMPARE(reloaded.newMemberHistoryAttemptSince(chatId), start);
    QCOMPARE(reloaded.newMemberHistoryJoinedAt(made), start);

    // Over: it waits no more, the join stays, and so it does across a launch.
    QVERIFY(reloaded.newMemberHistoryAttemptOver(chatId));
    QVERIFY(!reloaded.newMemberHistoryAttemptOver(chatId));
    QVERIFY(!reloaded.newMemberHistoryAttemptOver(made));
    QCOMPARE(reloaded.newMemberHistoryAttemptSince(chatId), Q_INT64_C(0));
    QVERIFY(reloaded.isNewMemberHistoryAttemptOver(chatId));
    QCOMPARE(reloaded.newMemberHistoryJoinedAt(chatId), start);
    LocalStore again;
    again.load(reloaded.save(), QDateTime::fromMSecsSinceEpoch(start + 120000));
    QCOMPARE(again.newMemberHistoryAttemptSince(chatId), Q_INT64_C(0));
    QVERIFY(again.isNewMemberHistoryAttemptOver(chatId));

    // A join again is new again (rule 8): a new attempt, from its own time.
    const qint64 later = start + 3600000;
    QVERIFY(again.newMemberHistoryJoined(chatId, later));
    QCOMPARE(again.newMemberHistoryAttemptSince(chatId), later);
    QVERIFY(!again.isNewMemberHistoryAttemptOver(chatId));
    QVERIFY(again.forgetGroup(groupKey));
    QCOMPARE(again.newMemberHistoryJoinedAt(chatId), Q_INT64_C(0));
    QCOMPARE(again.newMemberHistoryAttemptSince(chatId), Q_INT64_C(0));
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): what a member keeps of its serves (rule 22): how many began in
 * the last hour and day, of all groups together, and whom it served in which group in the last
 * day, by their key in either case. What is older than a day goes, as does a time far ahead of
 * the clock; across a launch, counted at the time of the launch.
 */
void TestAirGroup::historyForNewMembersCountsTheServesOfADay()
{
    using Air::LocalStore;
    const qint64 hour = 3600000;
    const qint64 start = 1800000000000;
    const QByteArray chatId = QByteArray::fromHex(groupKey.toLatin1());
    const QByteArray otherChatId = QByteArray::fromHex(otherPeerKey.toLatin1());

    LocalStore store;
    QCOMPARE(store.newMemberHistoryServesWithin(start, hour), 0);
    QVERIFY(!store.newMemberHistoryServedToday(chatId, peerKey, start));
    QVERIFY(store.newMemberHistoryServed(chatId, peerKey.toLower(), start));
    QVERIFY(store.newMemberHistoryServed(otherChatId, otherPeerKey, start + 10 * 60000));
    QVERIFY(!store.newMemberHistoryServed(chatId, QStringLiteral("1B3D"), start));
    QVERIFY(!store.newMemberHistoryServed(QByteArray(), peerKey, start));
    QCOMPARE(store.newMemberHistoryServesWithin(start + 30 * 60000, hour), 2);
    QCOMPARE(store.newMemberHistoryServesWithin(start + 65 * 60000, hour), 1);
    QCOMPARE(store.newMemberHistoryServesWithin(start + 65 * 60000, 24 * hour), 2);
    // The same member, in the group they were served in only.
    QVERIFY(store.newMemberHistoryServedToday(chatId, peerKey, start + 23 * hour));
    QVERIFY(!store.newMemberHistoryServedToday(otherChatId, peerKey, start + hour));
    QVERIFY(!store.newMemberHistoryServedToday(chatId, otherPeerKey, start + hour));
    QVERIFY(!store.newMemberHistoryServedToday(chatId, peerKey, start + 24 * hour));
    // A clock set back by hours: a serve "from the future" is none.
    QVERIFY(!store.newMemberHistoryServedToday(chatId, peerKey, start - 2 * hour));
    QCOMPARE(store.newMemberHistoryServesWithin(start - 2 * hour, 24 * hour), 0);

    // Across a launch: the member is no key in the store, only its hash.
    const QByteArray saved = store.save();
    QVERIFY(!saved.contains(peerKey.toLatin1()) && !saved.contains(peerKey.toLower().toLatin1()));
    LocalStore reloaded;
    reloaded.load(saved, QDateTime::fromMSecsSinceEpoch(start + hour));
    QCOMPARE(reloaded.newMemberHistoryServesWithin(start + hour, 24 * hour), 2);
    QVERIFY(reloaded.newMemberHistoryServedToday(chatId, peerKey, start + hour));
    // A day later what was kept is gone from the store itself.
    LocalStore late;
    late.load(saved, QDateTime::fromMSecsSinceEpoch(start + 25 * hour));
    QCOMPARE(late.newMemberHistoryServesWithin(start + 25 * hour, 24 * hour), 0);
    QVERIFY(!late.save().contains("newMemberHistory"));

    // Bounded: the newest newMemberServeLimit serves and newMemberServedLimit members of a group.
    LocalStore busy;
    for (int index = 0; index < LocalStore::newMemberServeLimit + 10; ++index) {
        QVERIFY(busy.newMemberHistoryServed(chatId, numberedKey(index + 1), start + index));
    }
    const qint64 end = start + LocalStore::newMemberServeLimit + 10;
    QCOMPARE(busy.newMemberHistoryServesWithin(end, hour), LocalStore::newMemberServeLimit);
    const QString newest = numberedKey(LocalStore::newMemberServeLimit + 10);
    QVERIFY(!busy.newMemberHistoryServedToday(chatId, numberedKey(1), end));
    QVERIFY(busy.newMemberHistoryServedToday(chatId, newest, end));
    // Leaving the group forgets whom it served there; the serves of the device stay.
    QVERIFY(busy.forgetGroup(groupKey));
    QVERIFY(!busy.newMemberHistoryServedToday(chatId, newest, end));
    QCOMPARE(busy.newMemberHistoryServesWithin(end, hour), LocalStore::newMemberServeLimit);
}

/**
 * KHANDAQ (inbox #137, 04.12.2026): a picture a new member got as a preview is marked by its group
 * and its 32-byte id (rule 31) until its full picture comes; in its group only, across a launch, at
 * most newMemberPreviewLimit in a group, the oldest going. A history cleared, erased or a group
 * left takes the marks along.
 */
void TestAirGroup::historyForNewMembersMarksPreviewsUntilTheirPicturesCome()
{
    using Air::LocalStore;
    const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);
    const QByteArray chatId = QByteArray::fromHex(groupKey.toLatin1());
    const QByteArray otherChatId = QByteArray::fromHex(otherPeerKey.toLatin1());
    const QByteArray picture(32, '\x51');
    const QByteArray another(32, '\x52');

    LocalStore store;
    QVERIFY(!store.isNewMemberHistoryPreview(chatId, picture));
    QVERIFY(store.markNewMemberHistoryPreview(chatId, picture));
    QVERIFY(!store.markNewMemberHistoryPreview(chatId, picture));
    QVERIFY(!store.markNewMemberHistoryPreview(chatId, picture.left(31)));
    QVERIFY(!store.markNewMemberHistoryPreview(QByteArray(), another));
    QVERIFY(store.isNewMemberHistoryPreview(chatId, picture));
    QVERIFY(!store.isNewMemberHistoryPreview(chatId, another));
    QVERIFY(!store.isNewMemberHistoryPreview(otherChatId, picture));
    QVERIFY(store.markNewMemberHistoryPreview(chatId, another));

    LocalStore reloaded;
    reloaded.load(store.save(), now);
    QVERIFY(reloaded.isNewMemberHistoryPreview(chatId, picture));
    QVERIFY(reloaded.isNewMemberHistoryPreview(chatId, another));
    // The full picture came: its mark goes, once.
    QVERIFY(reloaded.unmarkNewMemberHistoryPreview(chatId, picture));
    QVERIFY(!reloaded.unmarkNewMemberHistoryPreview(chatId, picture));
    QVERIFY(!reloaded.isNewMemberHistoryPreview(chatId, picture));
    QVERIFY(reloaded.isNewMemberHistoryPreview(chatId, another));

    // The history of the group cleared here: the rows the marks marked are gone, and so are they;
    // what else is kept of the group stays.
    QVERIFY(reloaded.holdNewMemberHistory(chatId, Air::NewMemberHistory::settingVisible));
    QVERIFY(reloaded.forgetGroupHistory(groupKey));
    QVERIFY(!reloaded.isNewMemberHistoryPreview(chatId, another));
    QCOMPARE(reloaded.newMemberHistoryHeld(chatId), Air::NewMemberHistory::settingVisible);
    QVERIFY(reloaded.markNewMemberHistoryPreview(otherChatId, picture));
    QVERIFY(reloaded.forgetEntries());
    QVERIFY(!reloaded.isNewMemberHistoryPreview(otherChatId, picture));
    QVERIFY(reloaded.markNewMemberHistoryPreview(chatId, picture));
    QVERIFY(reloaded.forgetGroup(groupKey));
    QVERIFY(!reloaded.isNewMemberHistoryPreview(chatId, picture));

    // As many as a new member takes rows in a group: the oldest go.
    LocalStore many;
    const auto idOf = [](int index) {
        QByteArray id(32, '\0');
        id[0] = static_cast<char>(index & 0xff);
        id[1] = static_cast<char>((index >> 8) & 0xff);
        return id;
    };
    for (int index = 0; index <= LocalStore::newMemberPreviewLimit; ++index) {
        QVERIFY(many.markNewMemberHistoryPreview(chatId, idOf(index)));
    }
    QVERIFY(!many.isNewMemberHistoryPreview(chatId, idOf(0)));
    QVERIFY(many.isNewMemberHistoryPreview(chatId, idOf(1)));
    QVERIFY(many.isNewMemberHistoryPreview(chatId, idOf(LocalStore::newMemberPreviewLimit)));
    LocalStore manyReloaded;
    manyReloaded.load(many.save(), now);
    QVERIFY(manyReloaded.isNewMemberHistoryPreview(chatId, idOf(1)));
    QVERIFY(manyReloaded.isNewMemberHistoryPreview(chatId,
                                                   idOf(LocalStore::newMemberPreviewLimit)));
}

QTEST_GUILESS_MAIN(TestAirGroup)
#include "airgroup_test.moc"
