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

#include "src/model/air/airmemberproof.h"

#include "src/model/air/airlocalstore.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

using namespace Air;

namespace {
/** tools/group-contacts/member_proof_vectors.json (docs/DESIGN-group-member-proof.md). */
QJsonObject vectors()
{
    static const QJsonObject loaded = [] {
        QFile file(qEnvironmentVariable("KHANDAQ_MEMBER_PROOF_VECTORS",
                                        QStringLiteral(KHANDAQ_MEMBER_PROOF_VECTORS)));
        if (!file.open(QIODevice::ReadOnly)) {
            return QJsonObject();
        }
        return QJsonDocument::fromJson(file.readAll()).object();
    }();
    return loaded;
}

QJsonArray cases(const char* name)
{
    return vectors().value(QLatin1String(name)).toArray();
}

QByteArray hex(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}

/** A Tox address as toxcore makes it: key, nospam, and the XOR of their byte pairs. */
QString addressOf(char keyByte)
{
    QByteArray bytes(32, keyByte);
    bytes.append(QByteArray::fromHex("DEADBEEF"));
    char check[2] = {0, 0};
    for (int i = 0; i < bytes.size(); ++i) {
        check[i % 2] = static_cast<char>(check[i % 2] ^ bytes.at(i));
    }
    bytes.append(check, 2);
    return QString::fromLatin1(bytes.toHex().toUpper());
}

const QString groupKey = QString(64, QLatin1Char('6'));
const QString otherGroupKey = QString(64, QLatin1Char('7'));
const QString memberKey = QString(64, QLatin1Char('8'));
const QString otherMemberKey = QString(64, QLatin1Char('9'));
const QString contactAddress = addressOf('\x5A');
const QString contactKey = contactAddress.left(64);
const qint64 nowMs = 1800000000000;
const QDateTime now = QDateTime::fromMSecsSinceEpoch(nowMs);
constexpr qint64 day = 24LL * 60 * 60 * 1000;

LocalStore reloaded(const LocalStore& store)
{
    LocalStore copy;
    copy.load(store.save(), now);
    return copy;
}

LocalStore::MemberContact claimOf(const QString& member = memberKey, bool confirmed = false)
{
    LocalStore::MemberContact claim;
    claim.groupKey = groupKey;
    claim.memberKey = member;
    claim.contactKey = contactKey;
    claim.address = contactAddress;
    claim.memberName = QStringLiteral("Maryam");
    claim.confirmed = confirmed;
    claim.nonce = QByteArray::fromHex("0123456789ABCDEF");
    claim.since = nowMs;
    return claim;
}

QString source(const QString& path)
{
    QFile file(QStringLiteral(KHANDAQ_REPOSITORY "/") + path);
    return file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()).simplified() : QString();
}

/** The body of a function of a source file: from its head to the next head given, or to the end. */
QString between(const QString& text, const QString& head, const QString& next)
{
    const int start = text.indexOf(head);
    if (start < 0) {
        return QString();
    }
    const int end = text.indexOf(next, start + head.size());
    return end < 0 ? text.mid(start) : text.mid(start, end - start);
}
} // namespace

class TestAirMemberProof : public QObject
{
    Q_OBJECT
private slots:
    void theVectorsAreThere();
    void everySubjectIsTheSame();
    void everyPacketIsBuiltAndReadBack();
    void everyOtherPacketIsDropped();
    void everyQuestionIsAnsweredAsTheContractSays();
    void everyEventOfTheExchangeDoesWhatTheTableSays();
    void everyAnswerDoesWhatTheContractSays();
    void aQuestionGoesOnceAConnectionWhileOnline();
    void aDeniedClaimWaitsADay();
    void aLinkOffersSilentlyOnceOurKeyChanged();
    void onlyALinkKeptBeforeTheProofHasItsLine();
    void atMostThirtyAnswersAMinute();
    void aClaimIsNoLink();
    void aClaimBecomesALinkOnlyByItsContactsYes();
    void aClaimOfTheLinkedContactLeavesTheLink();
    void claimsAndLinksAreKeptApartOnDisk();
    void aMemberKeptBeforeTheProofIsAClaim();
    void claimsGoAfterThirtyDaysAndWithTheirContact();
    void aGroupLeftWithItsHistoryKeepsItsLinks();
    void aDenialIsKeptForTheQuietDay();
    void theWindowAsksTheRuleForEveryEventOfTheExchange();
    void theWindowAsksAndHearsTheContact();
    void coreAnswersOnlyAboutItself();
};

void TestAirMemberProof::theVectorsAreThere()
{
    QVERIFY2(!vectors().isEmpty(), "tools/group-contacts/member_proof_vectors.json");
    QCOMPARE(vectors().value(QStringLiteral("packetSize")).toInt(), static_cast<int>(MemberProof::packetSize));
    QCOMPARE(static_cast<qint64>(vectors().value(QStringLiteral("quietMs")).toDouble()), MemberProof::quietMs);
    QCOMPARE(static_cast<qint64>(vectors().value(QStringLiteral("answerWindowMs")).toDouble()),
             MemberProof::answerWindowMs);
    QCOMPARE(vectors().value(QStringLiteral("answerLimit")).toInt(), MemberProof::answerLimit);
    QCOMPARE(hex(vectors().value(QStringLiteral("prefixHex"))), QByteArray("KQ member proof 1"));
}

void TestAirMemberProof::everySubjectIsTheSame()
{
    const QJsonArray all = cases("hashes");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        QCOMPARE(MemberProof::subject(hex(one.value(QStringLiteral("chatId"))),
                                      hex(one.value(QStringLiteral("memberKey")))),
                 hex(one.value(QStringLiteral("subject"))));
    }
    QVERIFY(MemberProof::subject(QByteArray(31, '\x11'), QByteArray(32, '\x22')).isEmpty());
    QVERIFY(MemberProof::subject(QByteArray(32, '\x11'), QByteArray(33, '\x22')).isEmpty());
}

void TestAirMemberProof::everyPacketIsBuiltAndReadBack()
{
    const QJsonArray all = vectors().value(QStringLiteral("packets")).toObject().value(QStringLiteral("valid")).toArray();
    QCOMPARE(all.size(), 3);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        const auto why = static_cast<MemberProof::Why>(one.value(QStringLiteral("why")).toInt());
        const QByteArray subject = hex(one.value(QStringLiteral("subject")));
        QCOMPARE(MemberProof::packet(why, subject), hex(one.value(QStringLiteral("hex"))));
        MemberProof::Why read = MemberProof::Why::Question;
        QByteArray readSubject;
        QVERIFY(MemberProof::read(hex(one.value(QStringLiteral("hex"))), &read, &readSubject));
        QCOMPARE(read, why);
        QCOMPARE(readSubject, subject);
    }
    QVERIFY(MemberProof::packet(MemberProof::Why::Yes, QByteArray(31, '\x01')).isEmpty());
}

void TestAirMemberProof::everyOtherPacketIsDropped()
{
    const QJsonObject packets = vectors().value(QStringLiteral("packets")).toObject();
    const QJsonArray dropped = packets.value(QStringLiteral("invalid")).toArray();
    QVERIFY(dropped.size() >= 10);
    for (const QJsonArray& list : {dropped, packets.value(QStringLiteral("kept")).toArray()}) {
        for (const QJsonValue value : list) {
            const QJsonObject one = value.toObject();
            MemberProof::Why why = MemberProof::Why::No;
            QByteArray subject("untouched");
            QVERIFY2(!MemberProof::read(hex(one.value(QStringLiteral("hex"))), &why, &subject),
                     qPrintable(one.value(QStringLiteral("name")).toString()));
            QCOMPARE(why, MemberProof::Why::No);
            QCOMPARE(subject, QByteArray("untouched"));
        }
    }
}

void TestAirMemberProof::everyQuestionIsAnsweredAsTheContractSays()
{
    const QJsonArray all = cases("answers");
    QCOMPARE(all.size(), 8);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        QVector<MemberProof::HeldGroup> groups;
        for (const QJsonValue held : one.value(QStringLiteral("groups")).toArray()) {
            const QJsonObject group = held.toObject();
            MemberProof::HeldGroup kept;
            kept.chatId = hex(group.value(QStringLiteral("chatId")));
            kept.ownKeys.append(hex(group.value(QStringLiteral("selfKey"))));
            for (const QJsonValue former : group.value(QStringLiteral("formerKeys")).toArray()) {
                kept.ownKeys.append(hex(former));
            }
            groups.append(kept);
        }
        const QByteArray subject = hex(one.value(QStringLiteral("subject")));
        QCOMPARE(subject, MemberProof::subject(hex(one.value(QStringLiteral("chatId"))),
                                               hex(one.value(QStringLiteral("memberKey")))));
        QVERIFY2(MemberProof::answersYes(subject, groups)
                     == (one.value(QStringLiteral("expect")).toString() == QStringLiteral("yes")),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
    }
}

void TestAirMemberProof::everyEventOfTheExchangeDoesWhatTheTableSays()
{
    const QJsonArray all = cases("claims");
    QCOMPARE(all.size(), 13);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QString kind = one.value(QStringLiteral("event")).toString();
        MemberProof::Event event = MemberProof::Event::Offer;
        if (kind == QStringLiteral("cardAccept")) {
            event = MemberProof::Event::CardAccept;
        } else if (kind == QStringLiteral("accept")) {
            event = MemberProof::Event::Accept;
        } else if (kind == QStringLiteral("request")) {
            event = MemberProof::Event::Request;
        } else {
            QCOMPARE(kind, QStringLiteral("offer"));
        }
        const MemberProof::ClaimActions got = MemberProof::onClaim(
            event, one.value(QStringLiteral("contact")).toBool(), one.value(QStringLiteral("linked")).toBool(),
            one.value(QStringLiteral("offerMatches")).toBool(),
            one.value(QStringLiteral("claimWithoutId")).toBool());
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        const QVector<std::pair<const char*, bool>> fields = {
            {"card", got.card},           {"plainRequest", got.plainRequest},
            {"acceptNow", got.acceptNow}, {"request", got.request},
            {"addContact", got.addContact}, {"takeOffer", got.takeOffer},
            {"claim", got.claim},         {"acceptWaits", got.acceptWaits},
            {"madeByExchange", got.madeByExchange}, {"ask", got.ask},
            {"keepId", got.keepId},       {"fillId", got.fillId},
        };
        QCOMPARE(expect.size(), fields.size());
        for (const auto& field : fields) {
            QVERIFY2(expect.value(QLatin1String(field.first)).toBool() == field.second,
                     qPrintable(name + QStringLiteral(": ") + QLatin1String(field.first)));
        }
    }
}

void TestAirMemberProof::everyAnswerDoesWhatTheContractSays()
{
    const QJsonArray all = cases("answered");
    QCOMPARE(all.size(), 48);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const MemberProof::AnswerActions got = MemberProof::onAnswer(
            one.value(QStringLiteral("answer")).toString() == QStringLiteral("yes"),
            one.value(QStringLiteral("acceptWaits")).toBool(), one.value(QStringLiteral("memberOnline")).toBool(),
            one.value(QStringLiteral("madeByExchange")).toBool(), one.value(QStringLiteral("otherLinks")).toBool(),
            one.value(QStringLiteral("idKnown")).toBool());
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        const QVector<std::pair<const char*, bool>> fields = {
            {"link", got.link},          {"keepId", got.keepId},
            {"acceptNow", got.acceptNow}, {"acceptStillWaits", got.acceptStillWaits},
            {"drop", got.drop},          {"removeContact", got.removeContact},
            {"quiet", got.quiet},
        };
        QCOMPARE(expect.size(), fields.size());
        for (const auto& field : fields) {
            QVERIFY2(expect.value(QLatin1String(field.first)).toBool() == field.second,
                     qPrintable(name + QStringLiteral(": ") + QLatin1String(field.first)));
        }
    }
}

void TestAirMemberProof::aQuestionGoesOnceAConnectionWhileOnline()
{
    const QJsonArray all = cases("asking");
    QCOMPARE(all.size(), 8);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        QVERIFY2(MemberProof::mayAsk(one.value(QStringLiteral("online")).toBool(),
                                     one.value(QStringLiteral("askedThisConnection")).toBool(),
                                     one.value(QStringLiteral("linked")).toBool())
                     == one.value(QStringLiteral("expect")).toBool(),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
    }
}

void TestAirMemberProof::aDeniedClaimWaitsADay()
{
    const QJsonArray all = cases("arrival");
    QCOMPARE(all.size(), 6);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        const QJsonValue ago = one.value(QStringLiteral("deniedMsAgo"));
        QVERIFY2(MemberProof::keptOnArrival(ago.isNull() ? -1 : static_cast<qint64>(ago.toDouble()))
                     == one.value(QStringLiteral("expect")).toBool(),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
    }
}

/**
 * KHANDAQ (inbox #161, sections 6 and 8): every `shown` case: a claim kept before the proof has the
 * line on the member's own page; a link, a claim made since and no record have none.
 */
void TestAirMemberProof::onlyALinkKeptBeforeTheProofHasItsLine()
{
    const QJsonArray all = cases("shown");
    QCOMPARE(all.size(), 5);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        const bool exists = one.value(QStringLiteral("exists")).toBool();
        const bool confirmed = one.value(QStringLiteral("confirmed")).toBool();
        const auto since = static_cast<qint64>(one.value(QStringLiteral("sinceMs")).toDouble());
        QVERIFY2(MemberProof::keptLine(exists, confirmed, since)
                     == expect.value(QStringLiteral("keptLine")).toBool(),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
        QVERIFY2((exists && confirmed) == expect.value(QStringLiteral("contact")).toBool(),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
    }
}

void TestAirMemberProof::aLinkOffersSilentlyOnceOurKeyChanged()
{
    const QJsonArray all = cases("reoffers");
    QCOMPARE(all.size(), 5);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const MemberProof::Reoffer got =
            MemberProof::reoffer(one.value(QStringLiteral("linked")).toBool(), one.value(QStringLiteral("contact")).toBool(),
                                 one.value(QStringLiteral("keptSelfKey")).toString(),
                                 one.value(QStringLiteral("selfKeyNow")).toString());
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        QVERIFY2(got.goes == expect.value(QStringLiteral("reoffer")).toBool(), qPrintable(name));
        QVERIFY2(got.keptSelfKeyAfter == expect.value(QStringLiteral("keptSelfKeyAfter")).toString(),
                 qPrintable(name));
    }
}

void TestAirMemberProof::atMostThirtyAnswersAMinute()
{
    const QJsonArray all = cases("answering");
    QCOMPARE(all.size(), 3);
    for (const QJsonValue value : all) {
        const QJsonObject one = value.toObject();
        MemberProof::AnswerGate gate;
        const QJsonArray times = one.value(QStringLiteral("times")).toArray();
        const QJsonArray expect = one.value(QStringLiteral("expect")).toArray();
        QCOMPARE(times.size(), expect.size());
        for (int i = 0; i < times.size(); ++i) {
            QVERIFY2(gate.admit(contactKey, static_cast<qint64>(times.at(i).toDouble()))
                         == expect.at(i).toBool(),
                     qPrintable(one.value(QStringLiteral("name")).toString() + QStringLiteral(" #")
                                + QString::number(i)));
        }
        // Another contact has a window of their own.
        QVERIFY(gate.admit(memberKey, static_cast<qint64>(times.last().toDouble())));
    }
}

void TestAirMemberProof::aClaimIsNoLink()
{
    LocalStore store;
    QVERIFY(store.keepMemberContact(claimOf()));
    // Nothing that shows a member as the contact sees a claim.
    QVERIFY(store.memberContact(groupKey, memberKey).isNull());
    QVERIFY(store.memberOfContact(contactKey).isNull());
    QVERIFY(store.membersOfContact(contactKey).isEmpty());
    QVERIFY(store.linksOfGroup(groupKey).isEmpty());
    // The ID it names is only what the member said.
    QVERIFY(store.contactAddress(contactKey).isEmpty());
    // It is there as a claim of the contact, and names the new contact the exchange made.
    QCOMPARE(store.memberRecord(groupKey, memberKey), claimOf());
    QCOMPARE(store.claimsOfContact(contactKey.toLower()).size(), 1);
    QCOMPARE(store.memberRecordOfContact(contactKey).memberName, QStringLiteral("Maryam"));
    QCOMPARE(reloaded(store).memberRecord(groupKey, memberKey), claimOf());
    QVERIFY(reloaded(store).memberContact(groupKey, memberKey).isNull());
}

void TestAirMemberProof::aClaimBecomesALinkOnlyByItsContactsYes()
{
    LocalStore store;
    QVERIFY(store.keepMemberContact(claimOf()));
    const QString selfKey = QString(64, QLatin1Char('A'));
    // Another contact's yes, or one about another member, makes nothing.
    QVERIFY(!store.confirmClaim(groupKey, memberKey, QString(64, QLatin1Char('B')), selfKey));
    QVERIFY(!store.confirmClaim(groupKey, otherMemberKey, contactKey, selfKey));
    QVERIFY(store.memberContact(groupKey, memberKey).isNull());
    QVERIFY(store.confirmClaim(groupKey, memberKey, contactKey, selfKey.toLower()));
    const LocalStore::MemberContact link = store.memberContact(groupKey, memberKey);
    QVERIFY(link.confirmed);
    QCOMPARE(link.selfKey, selfKey);
    QCOMPARE(store.memberOfContact(contactKey).memberKey, memberKey);
    QCOMPARE(store.linksOfGroup(groupKey).size(), 1);
    QVERIFY(store.claimsOfContact(contactKey).isEmpty());
    QCOMPARE(store.contactAddress(contactKey), contactAddress);
    QCOMPARE(reloaded(store).memberContact(groupKey, memberKey), link);
    // A link is never dropped as a claim.
    QVERIFY(!store.dropClaim(groupKey, memberKey));
    QVERIFY(!store.confirmClaim(groupKey, memberKey, contactKey, selfKey));
    // GRP-21: the key of ours kept with it changes.
    const QString newSelf = QString(64, QLatin1Char('C'));
    QVERIFY(store.setLinkSelfKey(groupKey, memberKey, newSelf));
    QVERIFY(!store.setLinkSelfKey(groupKey, memberKey, newSelf));
    QCOMPARE(reloaded(store).memberContact(groupKey, memberKey).selfKey, newSelf);
}

void TestAirMemberProof::aClaimOfTheLinkedContactLeavesTheLink()
{
    LocalStore store;
    QVERIFY(store.keepMemberContact(claimOf(memberKey, true)));
    LocalStore::MemberContact again = claimOf();
    again.since = nowMs + 1000;
    store.keepMemberContact(again);
    QVERIFY(store.memberContact(groupKey, memberKey).confirmed);
    // A claim of another contact for that member replaces it: the newest claim stands.
    LocalStore::MemberContact other = claimOf();
    other.contactKey = addressOf('\x3C').left(64);
    other.address = addressOf('\x3C');
    QVERIFY(store.keepMemberContact(other));
    QVERIFY(store.memberContact(groupKey, memberKey).isNull());
    QCOMPARE(store.memberRecord(groupKey, memberKey).contactKey, other.contactKey);
    // The accept of a link waits, then goes.
    LocalStore waits;
    LocalStore::MemberContact link = claimOf(memberKey, true);
    link.acceptWaits = true;
    QVERIFY(waits.keepMemberContact(link));
    QVERIFY(reloaded(waits).memberContact(groupKey, memberKey).acceptWaits);
    QVERIFY(waits.setAcceptWaits(groupKey, memberKey, false));
    QVERIFY(!waits.setAcceptWaits(groupKey, memberKey, false));
    QVERIFY(!reloaded(waits).memberContact(groupKey, memberKey).acceptWaits);
}

void TestAirMemberProof::claimsAndLinksAreKeptApartOnDisk()
{
    LocalStore store;
    LocalStore::MemberContact claim = claimOf();
    claim.madeByExchange = true;
    claim.acceptWaits = true;
    QVERIFY(store.keepMemberContact(claim));
    QVERIFY(store.keepMemberContact(claimOf(otherMemberKey, true)));
    const QJsonObject root = QJsonDocument::fromJson(store.save()).object();
    // A desktop of before reads only memberContacts, and finds the link there and no claim.
    const QJsonArray links = root.value(QStringLiteral("memberContacts")).toArray();
    QCOMPARE(links.size(), 1);
    QCOMPARE(links.at(0).toObject().value(QStringLiteral("memberKey")).toString(), otherMemberKey);
    QVERIFY(links.at(0).toObject().value(QStringLiteral("confirmed")).toBool());
    const QJsonArray claims = root.value(QStringLiteral("memberClaims")).toArray();
    QCOMPARE(claims.size(), 1);
    QCOMPARE(claims.at(0).toObject().value(QStringLiteral("memberKey")).toString(), memberKey);
    QCOMPARE(reloaded(store).memberRecord(groupKey, memberKey), claim);
    QCOMPARE(reloaded(store).memberContact(groupKey, otherMemberKey), claimOf(otherMemberKey, true));
}

void TestAirMemberProof::aMemberKeptBeforeTheProofIsAClaim()
{
    // A store written before this contract: a member with no mark of a proof, as a desktop of
    // before kept every member of the exchange.
    LocalStore before;
    LocalStore::MemberContact old = claimOf(memberKey, true);
    old.nonce.clear();
    old.since = 0;
    QVERIFY(before.keepMemberContact(old));
    QJsonObject root = QJsonDocument::fromJson(before.save()).object();
    QJsonArray members = root.value(QStringLiteral("memberContacts")).toArray();
    QCOMPARE(members.size(), 1);
    QJsonObject member = members.at(0).toObject();
    QVERIFY(member.value(QStringLiteral("confirmed")).toBool());
    member.remove(QStringLiteral("confirmed"));
    members.replace(0, member);
    root.insert(QStringLiteral("memberContacts"), members);
    LocalStore store;
    store.load(QJsonDocument(root).toJson(QJsonDocument::Compact), now);
    QVERIFY(store.memberContact(groupKey, memberKey).isNull());
    QVERIFY(store.contactAddress(contactKey).isEmpty());
    const QVector<LocalStore::MemberContact> claims = store.claimsOfContact(contactKey);
    QCOMPARE(claims.size(), 1);
    QCOMPARE(claims.at(0).since, qint64(0));
    // It waits for its answer for good: no thirty days for it.
    QVERIFY(!store.pruneClaims(nowMs + 365 * day));
    QCOMPARE(store.claimsOfContact(contactKey).size(), 1);
    // Saved again, it is a claim on disk too.
    const QJsonObject saved = QJsonDocument::fromJson(store.save()).object();
    QVERIFY(saved.value(QStringLiteral("memberContacts")).toArray().isEmpty());
    QCOMPARE(saved.value(QStringLiteral("memberClaims")).toArray().size(), 1);
}

void TestAirMemberProof::claimsGoAfterThirtyDaysAndWithTheirContact()
{
    LocalStore store;
    QVERIFY(store.keepMemberContact(claimOf()));
    LocalStore::MemberContact link = claimOf(otherMemberKey, true);
    link.acceptWaits = true;
    QVERIFY(store.keepMemberContact(link));
    QVERIFY(!store.pruneClaims(nowMs + MemberProof::claimKeepMs - 1));
    QVERIFY(store.pruneClaims(nowMs + MemberProof::claimKeepMs));
    QVERIFY(store.claimsOfContact(contactKey).isEmpty());
    // The link stays, its accept waits no more.
    QVERIFY(!store.memberContact(groupKey, otherMemberKey).isNull());
    QVERIFY(!store.memberContact(groupKey, otherMemberKey).acceptWaits);
    // A removed contact takes their claims along; a link stays, without the ID.
    QVERIFY(store.keepMemberContact(claimOf()));
    QVERIFY(store.forget(contactKey));
    QVERIFY(store.claimsOfContact(contactKey).isEmpty());
    QVERIFY(store.memberRecord(groupKey, memberKey).isNull());
    QVERIFY(!store.memberContact(groupKey, otherMemberKey).isNull());
    QVERIFY(store.memberContact(groupKey, otherMemberKey).address.isEmpty());
    // So does a group deleted: its claims and its links go.
    QVERIFY(store.keepMemberContact(claimOf()));
    QVERIFY(store.forget(groupKey));
    QVERIFY(store.memberRecord(groupKey, memberKey).isNull());
    QVERIFY(store.memberRecord(groupKey, otherMemberKey).isNull());
}

/**
 * GRP-21 (section 7): a group left with its history keeps its links, each with our key in the group
 * at its proof, so that a join again offers our new key to the members we were linked with. Its
 * claims go; deleted, the group takes its links too.
 */
void TestAirMemberProof::aGroupLeftWithItsHistoryKeepsItsLinks()
{
    LocalStore store;
    LocalStore::MemberContact link = claimOf(otherMemberKey, true);
    link.selfKey = QString(64, QLatin1Char('A'));
    QVERIFY(store.keepMemberContact(link));
    QVERIFY(store.keepMemberContact(claimOf()));
    LocalStore::MemberContact elsewhere = claimOf(otherMemberKey, true);
    elsewhere.groupKey = otherGroupKey;
    QVERIFY(store.keepMemberContact(elsewhere));
    QVERIFY(store.forgetGroup(groupKey.toLower(), true));
    QVERIFY(store.memberRecord(groupKey, memberKey).isNull());
    QVERIFY(store.claimsOfContact(contactKey).isEmpty());
    QCOMPARE(store.memberContact(groupKey, otherMemberKey), link);
    QCOMPARE(store.linksOfGroup(groupKey).size(), 1);
    QCOMPARE(reloaded(store).memberContact(groupKey, otherMemberKey).selfKey, link.selfKey);
    // Left again with nothing more to forget, nothing changes.
    QVERIFY(!store.forgetGroup(groupKey, true));
    // Our key changed there once we joined again: the link is offered again from it.
    const MemberProof::Reoffer reoffer =
        MemberProof::reoffer(true, true, link.selfKey, QString(64, QLatin1Char('B')));
    QVERIFY(reoffer.goes);
    // Deleted, the group takes its links along; another group's stay.
    QVERIFY(store.forgetGroup(groupKey));
    QVERIFY(store.memberRecord(groupKey, otherMemberKey).isNull());
    QVERIFY(store.linksOfGroup(groupKey).isEmpty());
    QCOMPARE(store.memberContact(otherGroupKey, otherMemberKey), elsewhere);
}

void TestAirMemberProof::aDenialIsKeptForTheQuietDay()
{
    LocalStore store;
    QCOMPARE(store.memberDeniedMsAgo(groupKey, memberKey, contactKey, nowMs), qint64(-1));
    QVERIFY(store.noteMemberDenial(groupKey, memberKey, contactKey, nowMs));
    QCOMPARE(store.memberDeniedMsAgo(groupKey, memberKey, contactKey.toLower(), nowMs + 5), qint64(5));
    QCOMPARE(reloaded(store).memberDeniedMsAgo(groupKey, memberKey, contactKey, nowMs + day), day);
    QCOMPARE(store.memberDeniedMsAgo(groupKey, otherMemberKey, contactKey, nowMs), qint64(-1));
    QVERIFY(!store.noteMemberDenial(groupKey, memberKey, QStringLiteral("not a key"), nowMs));
    QVERIFY(store.forget(contactKey));
    QCOMPARE(store.memberDeniedMsAgo(groupKey, memberKey, contactKey, nowMs), qint64(-1));
}

void TestAirMemberProof::theWindowAsksTheRuleForEveryEventOfTheExchange()
{
    const QString widget = source(QStringLiteral("khandaq-desktop/src/widget/widget.cpp"));
    QVERIFY(!widget.isEmpty());
    const QString packet = between(widget, QStringLiteral("void Widget::onGroupContactPacket("),
                                   QStringLiteral("bool Widget::offerGroupContact("));
    QVERIFY(!packet.isEmpty());
    QVERIFY(packet.contains(QStringLiteral("Air::MemberProof::onClaim( Air::MemberProof::Event::Accept,")));
    QVERIFY(packet.contains(QStringLiteral("Air::MemberProof::onClaim( Air::MemberProof::Event::Offer,")));
    // No link from the ID of a packet, and no contact from an accept: a claim, or a link already.
    QVERIFY(!packet.contains(QStringLiteral("finishContactOffer(")));
    QVERIFY(!packet.contains(QStringLiteral("friendRequestAccepted")));
    QCOMPARE(packet.count(QStringLiteral("keepMemberClaim(claim)")), 2);
    QCOMPARE(packet.count(QStringLiteral("airLocal->keepContactAddress(")), 3);
    QCOMPARE(packet.count(QStringLiteral("if (actions.keepId) {")), 2);
    // The accept of a contact's offer goes only for a member linked already.
    const int acceptNow = packet.indexOf(QStringLiteral("if (actions.acceptNow) {"));
    const int sent = packet.indexOf(QStringLiteral("core->sendGroupContactPacket(groupnumber, member, true, nonce)"));
    QVERIFY(acceptNow >= 0 && sent > acceptNow);
    QCOMPARE(packet.count(QStringLiteral("core->sendGroupContactPacket(")), 1);

    const QString card = between(widget, QStringLiteral("void Widget::acceptGroupOffer("),
                                 QStringLiteral("void Widget::finishContactOffer("));
    QVERIFY(card.contains(QStringLiteral("Air::MemberProof::Event::CardAccept")));
    QVERIFY(card.contains(QStringLiteral("claim.madeByExchange = actions.madeByExchange;")));
    QVERIFY(!card.contains(QStringLiteral("airLocal->keepMemberContact(")));
    const QString request = between(widget, QStringLiteral("void Widget::finishContactOffer("),
                                    QStringLiteral("QString Widget::groupMemberNameNow("));
    QVERIFY(request.contains(QStringLiteral("Air::MemberProof::Event::Request, false, false, true, false")));
    QVERIFY(request.contains(QStringLiteral("keepMemberClaim(claim);")));
    QVERIFY(!request.contains(QStringLiteral("keepContactAddress")));
}

void TestAirMemberProof::theWindowAsksAndHearsTheContact()
{
    const QString widget = source(QStringLiteral("khandaq-desktop/src/widget/widget.cpp"));
    QVERIFY(widget.contains(QStringLiteral("connect(core, &Core::memberKeyAnswered, this, &Widget::onMemberKeyAnswered);")));
    QVERIFY(widget.contains(QStringLiteral("connect(core, &Core::ownGroupKeyNoted, this, &Widget::onOwnGroupKeyNoted);")));
    const QString status = between(widget, QStringLiteral("void Widget::onFriendStatusChanged("),
                                   QStringLiteral("void Widget::sendOutgoingInvites("));
    QVERIFY(status.contains(QStringLiteral("askMemberClaims(friendPk);")));
    QVERIFY(status.contains(QStringLiteral("memberQuestionsAsked.erase(it)")));
    const QString answered = between(widget, QStringLiteral("void Widget::onMemberKeyAnswered("),
                                     QStringLiteral("void Widget::sendWaitingAccepts("));
    // Only an answer about a claim of that very contact counts, and the rule says what follows.
    QVERIFY(answered.contains(QStringLiteral("airLocal->claimsOfContact(friendPk)")));
    QVERIFY(answered.contains(QStringLiteral("!= subject) { continue; }")));
    QVERIFY(answered.contains(QStringLiteral("Air::MemberProof::onAnswer(")));
    QVERIFY(answered.contains(QStringLiteral("if (actions.link) {")));
    QVERIFY(answered.contains(QStringLiteral("removeConfirmedFriend(friendPk);")));
    const QString keep = between(widget, QStringLiteral("bool Widget::keepMemberClaim("),
                                 QStringLiteral("void Widget::askMemberClaims("));
    QVERIFY(keep.contains(QStringLiteral("Air::MemberProof::keptOnArrival(")));
    QVERIFY(keep.contains(QStringLiteral("claim.confirmed = false;")));
    for (const char* hook : {"void Widget::onGroupPeerlistChanged(", "void Widget::onGroupPeerJoined("}) {
        const QString body = between(widget, QLatin1String(hook), QStringLiteral("void Widget::"));
        QVERIFY2(body.contains(QStringLiteral("sendWaitingAccepts(*g);")), hook);
    }
}

void TestAirMemberProof::coreAnswersOnlyAboutItself()
{
    const QString core = source(QStringLiteral("khandaq-desktop/src/core/core.cpp"));
    const QString handler = between(core, QStringLiteral("void Core::handleGroupKeyPacket("),
                                     QStringLiteral("void Core::"));
    QVERIFY(!handler.isEmpty());
    const int proof = handler.indexOf(QStringLiteral("Air::MemberProof::read("));
    const int older = handler.indexOf(QStringLiteral("Air::readGroupKeyPacket("));
    QVERIFY(proof >= 0 && older > proof);
    QVERIFY(handler.contains(QStringLiteral("answerMemberQuestion(friendId, friendPk, subject);")));
    QVERIFY(handler.contains(QStringLiteral("emit memberKeyAnswered(friendPk, subject, why == Air::MemberProof::Why::Yes);")));
    const QString answer = between(core, QStringLiteral("void Core::answerMemberQuestion("),
                                   QStringLiteral("bool Core::askMemberKey("));
    QVERIFY(answer.contains(QStringLiteral("memberProofAnswers.admit(friendPk.toString(), monotonicMs())")));
    QVERIFY(answer.contains(QStringLiteral("heldGroupNumbers()")));
    QVERIFY(answer.contains(QStringLiteral("ownGroupKeys.previous(group.chatId, current)")));
    QVERIFY(answer.contains(QStringLiteral("Air::MemberProof::answersYes(subject, held)")));
}

QTEST_GUILESS_MAIN(TestAirMemberProof)
#include "airmemberproof_test.moc"
