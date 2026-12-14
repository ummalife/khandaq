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

#include "src/model/air/airgroupcontact.h"

#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmessagemarks.h"

#include <QtTest/QtTest>

#include <tuple>

using namespace Air;

namespace {
const QByteArray magic = QByteArray::fromHex("667788113435");
const QByteArray nonce = QByteArray::fromHex("0123456789ABCDEF");

/** A Tox address as toxcore makes it: key, nospam, and the XOR of their byte pairs. */
QByteArray address(char keyByte = '\x5A', const QByteArray& nospam = QByteArray::fromHex("DEADBEEF"))
{
    QByteArray bytes(32, keyByte);
    bytes.append(nospam);
    char check[2] = {0, 0};
    for (int i = 0; i < bytes.size(); ++i) {
        check[i % 2] = static_cast<char>(check[i % 2] ^ bytes.at(i));
    }
    bytes.append(check, 2);
    return bytes;
}

bool read(const QByteArray& packet, GroupContactPacket* out = nullptr)
{
    GroupContactPacket ignored;
    return readGroupContactPacket(reinterpret_cast<const uint8_t*>(packet.constData()),
                                  static_cast<size_t>(packet.size()), out ? out : &ignored);
}

QString hexOf(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

const QString groupKey = QString(64, QLatin1Char('6'));
const QString otherGroupKey = QString(64, QLatin1Char('7'));
const QString memberKey = QString(64, QLatin1Char('8'));
const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);

LocalStore::WaitingRequest groupOffer(const QByteArray& from = address())
{
    LocalStore::WaitingRequest offer;
    offer.address = hexOf(from);
    offer.groupKey = groupKey;
    offer.groupName = QStringLiteral("Family");
    offer.memberKey = memberKey;
    offer.memberName = QStringLiteral("Maryam");
    offer.nonce = nonce;
    return offer;
}

LocalStore reloaded(const LocalStore& store)
{
    LocalStore copy;
    copy.load(store.save(), now);
    return copy;
}

bool routed(const QByteArray& packet)
{
    return isGroupContactPacket(reinterpret_cast<const uint8_t*>(packet.constData()),
                                static_cast<size_t>(packet.size()));
}
} // namespace

class TestAirGroupContact : public QObject
{
    Q_OBJECT
private slots:
    void offerIsLaidOutAsTheDesignSays();
    void acceptCarriesItsOwnId();
    void noPacketForABrokenAddressOrNonce();
    void readsBackWhatItBuilds();
    void dropsAnyOtherLength();
    void dropsABrokenChecksum();
    void dropsAnotherMagicVersionOrId();
    void routesOnlyItsOwnIds();
    void nonceIsEightFreshBytes();
    void markerOpensTheRequest();
    void readsTheMarkerBack();
    void plainRequestHasNoMarker();
    void gateTakesOneOfferAMinute();
    void gateKeepsMembersApart();
    void aRequestOfAMemberTakesTheNameKnownLater();
    void offerOfAMemberWaitsAsARequest();
    void offerOfAMemberIsCheckedAsItComes();
    void aDeclinedOfferThatComesAgainWaitsForNothingAfterARestartToo();
    void anAcceptedOfferThatComesAgainWaitsForNothingOnceTheContactIsRemoved();
    void ownOffersWaitForTheirAccept();
    void anOfferIsTakenOnceAndOnlyByItsMember();
    void anOfferOfAHiddenMemberOrABlockedKeyIsNotTakenTheirAcceptOfOursIs();
    void anAcceptOfOurOfferFromAHiddenMemberTakesIt();
    void theWidgetAsksTheRuleBeforeAnOfferOrAnAccept();
    void membersBehindContactsAreKept();
    void theContactBehindAMemberIsLookedUpOnceAndStaysAfterARemoval();
    void privateEntriesAreMarkedOnThisDevice();
    void privateEntriesStayWhileTheirHistoryMay();
    void aClearedGroupForgetsItsEntriesAndKeepsItsMembers();
    void everyClientBuildsAndReadsTheSameBytes();
};

void TestAirGroupContact::offerIsLaidOutAsTheDesignSays()
{
    const QByteArray packet = groupContactPacket(GroupContactPacket::Kind::Offer, address(), nonce);
    QCOMPARE(packet.size(), 54);
    QCOMPARE(packet.left(6), magic);
    QCOMPARE(packet.at(6), '\x01');
    QCOMPARE(packet.at(7), '\x61');
    QCOMPARE(packet.mid(8, 38), address());
    QCOMPARE(packet.mid(46), nonce);
}

void TestAirGroupContact::acceptCarriesItsOwnId()
{
    const QByteArray packet = groupContactPacket(GroupContactPacket::Kind::Accept, address(), nonce);
    QCOMPARE(packet.size(), 54);
    QCOMPARE(packet.at(7), '\x62');
}

void TestAirGroupContact::noPacketForABrokenAddressOrNonce()
{
    QByteArray broken = address();
    broken[37] = static_cast<char>(broken.at(37) ^ 0x01);
    QVERIFY(groupContactPacket(GroupContactPacket::Kind::Offer, broken, nonce).isEmpty());
    QVERIFY(groupContactPacket(GroupContactPacket::Kind::Offer, address().left(32), nonce).isEmpty());
    QVERIFY(groupContactPacket(GroupContactPacket::Kind::Offer, address(), nonce.left(7)).isEmpty());
}

void TestAirGroupContact::readsBackWhatItBuilds()
{
    GroupContactPacket packet;
    QVERIFY(read(groupContactPacket(GroupContactPacket::Kind::Offer, address('\x11'), nonce), &packet));
    QVERIFY(packet.kind == GroupContactPacket::Kind::Offer);
    QCOMPARE(packet.address, address('\x11'));
    QCOMPARE(packet.nonce, nonce);

    QVERIFY(read(groupContactPacket(GroupContactPacket::Kind::Accept, address('\x22'), nonce), &packet));
    QVERIFY(packet.kind == GroupContactPacket::Kind::Accept);
    QCOMPARE(packet.address, address('\x22'));
}

void TestAirGroupContact::dropsAnyOtherLength()
{
    const QByteArray packet = groupContactPacket(GroupContactPacket::Kind::Offer, address(), nonce);
    QVERIFY(!read(packet.left(53)));
    QVERIFY(!read(packet + QByteArray(1, '\0')));
    QVERIFY(!read(packet.left(8)));
    QVERIFY(!read(QByteArray()));
}

void TestAirGroupContact::dropsABrokenChecksum()
{
    QByteArray packet = groupContactPacket(GroupContactPacket::Kind::Offer, address(), nonce);
    packet[8 + 36] = static_cast<char>(packet.at(8 + 36) ^ 0x40);
    QVERIFY(!read(packet));
    // A changed nospam no longer matches the checksum either.
    packet = groupContactPacket(GroupContactPacket::Kind::Offer, address(), nonce);
    packet[8 + 33] = static_cast<char>(packet.at(8 + 33) ^ 0x01);
    QVERIFY(!read(packet));
}

void TestAirGroupContact::dropsAnotherMagicVersionOrId()
{
    const QByteArray packet = groupContactPacket(GroupContactPacket::Kind::Offer, address(), nonce);
    QByteArray changed = packet;
    changed[0] = '\x67';
    QVERIFY(!read(changed));
    changed = packet;
    changed[6] = '\x02';
    QVERIFY(!read(changed));
    // 41 and 42 are the edit and the deletion of a message.
    for (const char id : {'\x41', '\x42', '\x60', '\x63'}) {
        changed = packet;
        changed[7] = id;
        QVERIFY(!read(changed));
    }
}

void TestAirGroupContact::routesOnlyItsOwnIds()
{
    const QByteArray packet = groupContactPacket(GroupContactPacket::Kind::Offer, address(), nonce);
    QVERIFY(routed(packet));
    QVERIFY(routed(packet.left(8)));
    QVERIFY(routed(packet + QByteArray(4, '\0')));
    QVERIFY(!routed(packet.left(7)));
    QByteArray other = packet;
    other[7] = '\x02';
    QVERIFY(!routed(other));
    other[7] = '\x41';
    QVERIFY(!routed(other));
}

void TestAirGroupContact::nonceIsEightFreshBytes()
{
    const QByteArray first = newContactOfferNonce();
    const QByteArray second = newContactOfferNonce();
    QCOMPARE(first.size(), 8);
    QCOMPARE(second.size(), 8);
    QVERIFY(first != second);
}

void TestAirGroupContact::markerOpensTheRequest()
{
    QCOMPARE(contactRequestMarker(nonce), QStringLiteral("[KQ|c|0123456789abcdef]"));
    QCOMPARE(contactRequestMessage(nonce, QStringLiteral("I accepted your request")),
             QStringLiteral("[KQ|c|0123456789abcdef]\nI accepted your request"));
}

void TestAirGroupContact::readsTheMarkerBack()
{
    QByteArray readNonce;
    QString words;
    QVERIFY(readContactRequestMarker(
        QStringLiteral("[KQ|c|0123456789abcdef]\nI accepted your request from the group"), &readNonce,
        &words));
    QCOMPARE(readNonce, nonce);
    QCOMPARE(words, QStringLiteral("I accepted your request from the group"));

    QVERIFY(readContactRequestMarker(QStringLiteral("[KQ|c|0123456789ABCDEF]"), &readNonce, &words));
    QCOMPARE(readNonce, nonce);
    QCOMPARE(words, QString());
}

void TestAirGroupContact::plainRequestHasNoMarker()
{
    QByteArray readNonce;
    QString words;
    const QString plain = QStringLiteral("Hi, add me");
    QVERIFY(!readContactRequestMarker(plain, &readNonce, &words));
    QCOMPARE(words, plain);
    for (const char* text : {"[KQ|c|0123456789abcde]\nshort", "[KQ|c|0123456789abcdeg]\nnot hex",
                             "[KQ|c|0123456789abcdef0]\nlong", "[KQ|m|0123456789abcdef]\nother"}) {
        QVERIFY2(!readContactRequestMarker(QString::fromLatin1(text), &readNonce, &words), text);
        QCOMPARE(words, QString::fromLatin1(text));
    }
}

void TestAirGroupContact::gateTakesOneOfferAMinute()
{
    ContactOfferGate gate;
    QVERIFY(gate.admit(QStringLiteral("g:A"), 1000));
    QVERIFY(!gate.admit(QStringLiteral("g:A"), 1000 + 59999));
    QVERIFY(gate.admit(QStringLiteral("g:A"), 1000 + 60000));
    // A refused offer does not start the gap again; a taken one does.
    QVERIFY(!gate.admit(QStringLiteral("g:A"), 1000 + 60000 + 30000));
    QVERIFY(gate.admit(QStringLiteral("g:A"), 1000 + 120000));
}

void TestAirGroupContact::gateKeepsMembersApart()
{
    ContactOfferGate gate;
    QVERIFY(gate.admit(QStringLiteral("g:A"), 0));
    QVERIFY(gate.admit(QStringLiteral("g:B"), 1));
    QVERIFY(gate.admit(QStringLiteral("h:A"), 2));
    QVERIFY(!gate.admit(QStringLiteral("g:B"), 3));
}

/**
 * KHANDAQ (CNT-11, inbox #141): a member who asked from a group is named by the name they had there
 * when they asked, else by the one known for their key in the group now, else by the label of their
 * key, as on iOS. A label kept for none, a name of spaces or of the app's own name is no name.
 */
void TestAirGroupContact::aRequestOfAMemberTakesTheNameKnownLater()
{
    const QString label = QStringLiteral("Member #888888");
    const struct
    {
        // cppcheck-suppress uninitMemberVarNoCtor
        const char* kept;
        const char* known;
        const char* expect;
    } cases[] = {
        {"Maryam", "Maryam B.", "Maryam"},
        {"", "Maryam", "Maryam"},
        {"Member #888888", "Maryam", "Maryam"},
        {"   ", "Maryam", "Maryam"},
        {"Khandaq", "Yusuf", "Yusuf"},
        {"", "", "Member #888888"},
        {"", "Member #888888", "Member #888888"},
        {"", "  ", "Member #888888"},
        {"Maryam #888888", "Yusuf", "Maryam #888888"},
        {"", "t.me/maryam", "t me maryam"},
    };
    for (const auto& one : cases) {
        const QString kept = QString::fromUtf8(one.kept);
        const QString known = QString::fromUtf8(one.known);
        QCOMPARE(requesterName(kept, known, memberKey), QString::fromUtf8(one.expect));
    }
    QCOMPARE(requesterName(QString(), QString(), memberKey), label);
}

void TestAirGroupContact::offerOfAMemberWaitsAsARequest()
{
    LocalStore store;
    QVERIFY(store.addGroupRequest(groupOffer(), now));
    // The same offer again is not news; a new one from the key takes its place.
    QVERIFY(!store.addGroupRequest(groupOffer(), now));
    LocalStore::WaitingRequest again = groupOffer();
    again.nonce = QByteArray::fromHex("1111111111111111");
    QVERIFY(store.addGroupRequest(again, now.addSecs(5)));
    QCOMPARE(store.requests().size(), 1);

    const LocalStore::WaitingRequest kept = reloaded(store).request(hexOf(address()).left(64));
    QVERIFY(kept.fromGroup());
    QCOMPARE(kept.publicKey, hexOf(address()).left(64));
    QCOMPARE(kept.address, hexOf(address()));
    QCOMPARE(kept.groupKey, groupKey);
    QCOMPARE(kept.groupName, QStringLiteral("Family"));
    QCOMPARE(kept.memberKey, memberKey);
    QCOMPARE(kept.memberName, QStringLiteral("Maryam"));
    QCOMPARE(kept.nonce, again.nonce);
    QCOMPARE(kept.date, now.addSecs(5).toMSecsSinceEpoch());
    // A Tox request from the key takes the place of the offer.
    QVERIFY(store.addRequest(kept.publicKey, QStringLiteral("Hi"), now.addSecs(9)));
    QVERIFY(!store.request(kept.publicKey).fromGroup());
}

void TestAirGroupContact::offerOfAMemberIsCheckedAsItComes()
{
    LocalStore store;
    LocalStore::WaitingRequest offer = groupOffer();
    offer.address = hexOf(address()).left(74) + QStringLiteral("00");
    QVERIFY(!store.addGroupRequest(offer, now));
    offer = groupOffer();
    offer.memberKey = QStringLiteral("not a key");
    QVERIFY(!store.addGroupRequest(offer, now));
    offer = groupOffer();
    offer.nonce = nonce.left(4);
    QVERIFY(!store.addGroupRequest(offer, now));
    QVERIFY(store.block(hexOf(address()).left(64)));
    QVERIFY(!store.addGroupRequest(groupOffer(), now));
    QVERIFY(store.requests().isEmpty());
}

/**
 * KHANDAQ (01.12.2026): toxcore may hand an offer (0x61) over again, later, after a restart too.
 * One declined here stays declined, by its nonce from that member in that group: its copy waits
 * for no answer, alerts nobody (Widget::onGroupContactPacket) and is not kept. A new offer of the
 * member waits as before. At most answeredOfferLimit offers are kept so, the oldest going first.
 */
void TestAirGroupContact::aDeclinedOfferThatComesAgainWaitsForNothingAfterARestartToo()
{
    const QString key = hexOf(address()).left(64);
    LocalStore store;
    QVERIFY(store.addGroupRequest(groupOffer(), now));
    QVERIFY(store.declineRequest(key));
    QVERIFY(!store.hasRequest(key));
    QVERIFY(!store.declineRequest(key));
    QVERIFY(!store.addGroupRequest(groupOffer(), now.addSecs(60)));
    LocalStore later = reloaded(store);
    QVERIFY(!later.addGroupRequest(groupOffer(), now.addSecs(3600)));
    QVERIFY(later.requests().isEmpty());

    // A new offer of hers waits, and its copy does not take its place.
    LocalStore::WaitingRequest again = groupOffer();
    again.nonce = QByteArray::fromHex("1111111111111111");
    QVERIFY(later.addGroupRequest(again, now.addSecs(3700)));
    QVERIFY(!later.addGroupRequest(groupOffer(), now.addSecs(3800)));
    QCOMPARE(later.request(key).nonce, again.nonce);

    // The oldest of those answered go first.
    const auto nonceOf = [](int number) {
        QByteArray bytes(8, '\x5A');
        bytes[6] = static_cast<char>((number >> 8) & 0xFF);
        bytes[7] = static_cast<char>(number & 0xFF);
        return bytes;
    };
    LocalStore many;
    for (int i = 0; i <= LocalStore::answeredOfferLimit; ++i) {
        LocalStore::WaitingRequest offer = groupOffer();
        offer.nonce = nonceOf(i);
        QVERIFY(many.addGroupRequest(offer, now));
        QVERIFY(many.declineRequest(key));
    }
    LocalStore manyLater = reloaded(many);
    LocalStore::WaitingRequest newest = groupOffer();
    newest.nonce = nonceOf(LocalStore::answeredOfferLimit);
    QVERIFY(!manyLater.addGroupRequest(newest, now));
    LocalStore::WaitingRequest oldest = groupOffer();
    oldest.nonce = nonceOf(0);
    QVERIFY(manyLater.addGroupRequest(oldest, now));
}

/**
 * KHANDAQ (01.12.2026): a copy of an offer accepted here waits for nothing either: it shows no
 * request, also once the contact made by it is removed (a member who is still a contact gets the
 * accept again, Widget::onGroupContactPacket). A new offer of the member waits as before.
 */
void TestAirGroupContact::anAcceptedOfferThatComesAgainWaitsForNothingOnceTheContactIsRemoved()
{
    const QString key = hexOf(address()).left(64);
    LocalStore store;
    QVERIFY(store.addGroupRequest(groupOffer(), now));
    QVERIFY(store.acceptRequest(key));
    QVERIFY(store.forget(key));
    QVERIFY(!store.addGroupRequest(groupOffer(), now.addSecs(60)));
    LocalStore later = reloaded(store);
    QVERIFY(!later.addGroupRequest(groupOffer(), now.addSecs(3600)));
    QVERIFY(later.requests().isEmpty());
    LocalStore::WaitingRequest again = groupOffer();
    again.nonce = QByteArray::fromHex("2222222222222222");
    QVERIFY(later.addGroupRequest(again, now.addSecs(3700)));
}

void TestAirGroupContact::ownOffersWaitForTheirAccept()
{
    LocalStore store;
    LocalStore::ContactOffer offer;
    offer.groupKey = groupKey.toLower();
    offer.memberKey = memberKey;
    offer.memberName = QStringLiteral("Maryam");
    offer.nonce = nonce;
    offer.date = now.toMSecsSinceEpoch();
    QVERIFY(store.keepContactOffer(offer, now));
    QCOMPARE(store.contactOffer(nonce).groupKey, groupKey);
    QVERIFY(store.contactOffer(QByteArray::fromHex("0000000000000000")).isNull());

    // A new offer to the same member takes the place of the old one.
    LocalStore::ContactOffer newer = offer;
    newer.nonce = QByteArray::fromHex("2222222222222222");
    newer.date += 1000;
    QVERIFY(store.keepContactOffer(newer, now));
    QVERIFY(store.contactOffer(nonce).isNull());
    QCOMPARE(reloaded(store).contactOffers().size(), 1);
    QCOMPARE(reloaded(store).contactOffer(newer.nonce).memberName, QStringLiteral("Maryam"));

    // Thirty days, then it goes; the group left takes it too.
    QVERIFY(!store.pruneContactOffers(now.addDays(29)));
    QVERIFY(store.pruneContactOffers(now.addDays(31)));
    QVERIFY(store.contactOffers().isEmpty());
    QVERIFY(store.keepContactOffer(newer, now));
    QVERIFY(store.forgetGroup(groupKey));
    QVERIFY(store.contactOffers().isEmpty());
    // An offer too old, or with a broken nonce, is not kept.
    QVERIFY(!store.keepContactOffer(offer, now.addDays(31)));
    offer.nonce = nonce.left(7);
    QVERIFY(!store.keepContactOffer(offer, now));
    QVERIFY(store.takeContactOffer(QByteArray()).isNull());
}

void TestAirGroupContact::anOfferIsTakenOnceAndOnlyByItsMember()
{
    LocalStore store;
    LocalStore::ContactOffer offer;
    offer.groupKey = groupKey;
    offer.memberKey = memberKey;
    offer.memberName = QStringLiteral("Maryam");
    offer.nonce = nonce;
    offer.date = now.toMSecsSinceEpoch();
    QVERIFY(store.keepContactOffer(offer, now));

    // An accept with the nonce from another member, or over another group, counts for nothing and
    // leaves the offer to its member.
    const QString otherKey = QString(64, QLatin1Char('C'));
    QVERIFY(store.takeContactOffer(nonce, groupKey, otherKey).isNull());
    QVERIFY(store.takeContactOffer(nonce, otherKey, memberKey).isNull());
    QVERIFY(store.takeContactOffer(QByteArray::fromHex("2222222222222222"), groupKey, memberKey)
                .isNull());
    QVERIFY(!store.contactOffer(nonce).isNull());

    // The member's own accept takes it, in any case of the keys; the request with the marker that
    // comes second finds nothing to accept.
    const LocalStore::ContactOffer taken =
        store.takeContactOffer(nonce, groupKey.toLower(), memberKey.toLower());
    QCOMPARE(taken.memberName, QStringLiteral("Maryam"));
    QVERIFY(store.takeContactOffer(nonce).isNull());
    QVERIFY(reloaded(store).contactOffers().isEmpty());

    // The request may come first: then it takes the offer by its nonce alone, and the accept finds
    // nothing.
    QVERIFY(store.keepContactOffer(offer, now));
    QCOMPARE(store.takeContactOffer(nonce).memberKey, memberKey);
    QVERIFY(store.takeContactOffer(nonce, groupKey, memberKey).isNull());
}

/**
 * KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 7): an offer of a member hidden
 * here is not taken, as one of a blocked key; their accept of an offer we made is, from anyone,
 * since the offer was ours (decision of 13.12).
 */
void TestAirGroupContact::anOfferOfAHiddenMemberOrABlockedKeyIsNotTakenTheirAcceptOfOursIs()
{
    using Kind = GroupContactPacket::Kind;
    QVERIFY(takesGroupContactPacket(Kind::Offer, false, false));
    QVERIFY2(!takesGroupContactPacket(Kind::Offer, false, true),
             "an offer of a hidden member was taken");
    QVERIFY2(!takesGroupContactPacket(Kind::Offer, true, false),
             "an offer of a blocked key was taken");
    QVERIFY(!takesGroupContactPacket(Kind::Offer, true, true));
    QVERIFY(takesGroupContactPacket(Kind::Accept, false, false));
    QVERIFY2(takesGroupContactPacket(Kind::Accept, false, true),
             "the accept of our own offer from a hidden member was dropped");
    QVERIFY(takesGroupContactPacket(Kind::Accept, true, false));
    QVERIFY(takesGroupContactPacket(Kind::Accept, true, true));
}

/**
 * The accept of a member hidden here comes through the rule to the offer we sent them, and takes
 * it as anyone's accept does (Widget::onGroupContactPacket, then LocalStore::takeContactOffer).
 */
void TestAirGroupContact::anAcceptOfOurOfferFromAHiddenMemberTakesIt()
{
    LocalStore store;
    LocalStore::ContactOffer offer;
    offer.groupKey = groupKey;
    offer.memberKey = memberKey;
    offer.memberName = QStringLiteral("Maryam");
    offer.nonce = nonce;
    offer.date = now.toMSecsSinceEpoch();
    QVERIFY(store.keepContactOffer(offer, now));

    GroupContactPacket accept;
    QVERIFY(read(groupContactPacket(GroupContactPacket::Kind::Accept, address(), nonce), &accept));
    QCOMPARE(accept.kind, GroupContactPacket::Kind::Accept);
    QVERIFY(takesGroupContactPacket(accept.kind, false, true));
    QCOMPARE(store.takeContactOffer(accept.nonce, groupKey, memberKey).memberName,
             QStringLiteral("Maryam"));
    QVERIFY(store.contactOffer(nonce).isNull());
}

/**
 * The widget asks the rule with the sender's block and the member's hide before it reads an offer
 * or an accept, and asks the list of hidden members nowhere else in the exchange: an offer of a
 * hidden member is never kept, and their accept of ours still finishes it.
 */
void TestAirGroupContact::theWidgetAsksTheRuleBeforeAnOfferOrAnAccept()
{
    QFile file(QStringLiteral(KHANDAQ_REPOSITORY "/khandaq-desktop/src/widget/widget.cpp"));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QString source = QString::fromUtf8(file.readAll()).simplified();
    const int start = source.indexOf(QStringLiteral("void Widget::onGroupContactPacket("));
    QVERIFY(start >= 0);
    const int end = source.indexOf(QStringLiteral("bool Widget::offerGroupContact("), start);
    QVERIFY(end > start);
    const QString handler = source.mid(start, end - start);
    const int rule = handler.indexOf(QStringLiteral(
        "if (!Air::takesGroupContactPacket(accept ? Air::GroupContactPacket::Kind::Accept "
        ": Air::GroupContactPacket::Kind::Offer, airLocal->isBlocked(contactPk), "
        "hidesMember(member))) { return; }"));
    QVERIFY2(rule >= 0, "the handler does not ask the rule");
    const int accepts = handler.indexOf(QStringLiteral("if (accept) {"));
    QVERIFY(accepts > rule);
    QCOMPARE(handler.count(QStringLiteral("hidesMember(")), 1);
    QCOMPARE(handler.count(QStringLiteral("isBlocked(")), 1);
}

void TestAirGroupContact::membersBehindContactsAreKept()
{
    LocalStore store;
    LocalStore::MemberContact member;
    member.groupKey = groupKey;
    member.memberKey = memberKey;
    member.contactKey = hexOf(address()).left(64);
    member.memberName = QStringLiteral("Maryam");
    // KHANDAQ (SEC-08): links, which their contacts confirmed (airmemberproof_test has the claims).
    member.confirmed = true;
    QVERIFY(store.keepMemberContact(member));
    QVERIFY(!store.keepMemberContact(member));
    // The whole ID that comes later fills the member kept without it.
    member.address = hexOf(address());
    QVERIFY(store.keepMemberContact(member));
    LocalStore::MemberContact keyOnly = member;
    keyOnly.address.clear();
    keyOnly.memberName.clear();
    QVERIFY(!store.keepMemberContact(keyOnly));
    QCOMPARE(store.memberContact(groupKey, memberKey).address, hexOf(address()));
    QCOMPARE(reloaded(store).memberContact(groupKey, memberKey), member);
    QCOMPARE(reloaded(store).memberOfContact(member.contactKey).memberName, QStringLiteral("Maryam"));
    QVERIFY(store.memberContact(otherGroupKey, memberKey).isNull());

    // Inbox #81: met as a member of a second group too, the contact has both members, the newest
    // first; a key that is no contact has none.
    LocalStore::MemberContact second = member;
    second.groupKey = otherGroupKey;
    QVERIFY(store.keepMemberContact(second));
    const QVector<LocalStore::MemberContact> both =
        reloaded(store).membersOfContact(member.contactKey.toLower());
    QCOMPARE(both.size(), 2);
    QCOMPARE(both.at(0).groupKey, otherGroupKey);
    QCOMPARE(both.at(1).groupKey, groupKey);
    QVERIFY(store.membersOfContact(memberKey).isEmpty());

    // An address of another key, or a broken one, is not kept.
    LocalStore::MemberContact wrong = member;
    wrong.address = hexOf(address(''));
    QVERIFY(!store.keepMemberContact(wrong));
    wrong.address = hexOf(address()).left(75) + QStringLiteral("0");
    QVERIFY(!store.keepMemberContact(wrong));

    // A removed contact keeps the members they were met as, as on iOS and Android, for the same key
    // added again; their whole ID goes with them, and the next exchange brings it back.
    QVERIFY(store.forget(member.contactKey));
    LocalStore::MemberContact kept = member;
    kept.address.clear();
    QCOMPARE(store.memberContact(groupKey, memberKey), kept);
    QCOMPARE(reloaded(store).memberContact(groupKey, memberKey), kept);
    QCOMPARE(reloaded(store).membersOfContact(member.contactKey).size(), 2);
    QVERIFY(store.contactAddress(member.contactKey).isEmpty());
    QVERIFY(!store.forget(member.contactKey));
    QVERIFY(store.keepMemberContact(member));
    QCOMPARE(store.contactAddress(member.contactKey), member.address);

    // A left group takes its members along.
    QVERIFY(store.forgetGroup(groupKey));
    QVERIFY(store.memberContact(groupKey, memberKey).isNull());
    QVERIFY(store.forgetGroup(otherGroupKey));
    QVERIFY(store.memberOfContact(member.contactKey).isNull());
}

/**
 * Inbox #81: a group screen shows the photo of the contact behind a member, so it looks each
 * member up once, not at every redraw of a big group. A member we traded no IDs with has no
 * contact; the member whose contact is removed keeps the link, which the screen shows only while
 * that key is a contact.
 */
void TestAirGroupContact::theContactBehindAMemberIsLookedUpOnceAndStaysAfterARemoval()
{
    LocalStore store;
    LocalStore::MemberContact traded;
    traded.groupKey = groupKey;
    traded.memberKey = memberKey;
    traded.contactKey = hexOf(address()).left(64);
    traded.memberName = QStringLiteral("Maryam");
    traded.confirmed = true;
    QVERIFY(store.keepMemberContact(traded));
    const QString stranger = QString(64, QLatin1Char('9'));
    int asked = 0;
    const MemberContactCache::Find find = [&store, &asked](const QString& member) {
        ++asked;
        return store.memberContact(groupKey, member).contactKey;
    };

    MemberContactCache cache;
    QCOMPARE(cache.contactOf(memberKey, find), traded.contactKey);
    QVERIFY(cache.contactOf(stranger, find).isEmpty());
    QCOMPARE(asked, 2);
    // Drawn again, nobody is looked up again.
    QCOMPARE(cache.contactOf(memberKey, find), traded.contactKey);
    QVERIFY(cache.contactOf(stranger, find).isEmpty());
    QCOMPARE(asked, 2);
    QVERIFY(cache.keeps(traded.contactKey));
    QVERIFY(!cache.keeps(stranger));

    // The contact is removed: the member stays theirs, as on iOS and Android. The screen asks at
    // each draw whether that key is a contact now (GroupChatForm::memberPhotos), so the member
    // shows as a member only, and as the contact again once the same key is added back. Told of a
    // change to a contact it keeps, the screen looks the member up again and finds the same link.
    QVERIFY(!store.forget(traded.contactKey));
    QVERIFY(cache.keeps(traded.contactKey));
    cache.clear();
    QCOMPARE(cache.contactOf(memberKey, find), traded.contactKey);
    QCOMPARE(asked, 3);
    QVERIFY(cache.keeps(traded.contactKey));

    // Traded again, nothing new is kept; an exchange clears the cache all the same
    // (memberContactsChanged).
    QVERIFY(!store.keepMemberContact(traded));
    cache.clear();
    QCOMPARE(cache.contactOf(memberKey, find), traded.contactKey);
    QCOMPARE(asked, 4);

    // The members of a big group come and go: past its limit the cache starts again.
    for (int member = 0; member < 5000; ++member) {
        std::ignore = cache.contactOf(QString::number(member), find);
    }
    QCOMPARE(asked, 5004);
    QCOMPARE(cache.contactOf(QStringLiteral("0"), find), QString());
    QCOMPARE(asked, 5005);
    QCOMPARE(cache.contactOf(QString::number(4999), find), QString());
    QCOMPARE(asked, 5005);
}

void TestAirGroupContact::privateEntriesAreMarkedOnThisDevice()
{
    LocalStore store;
    const QString entry = textEntryKey(groupKey, memberKey, 1700000000123);
    PrivateEntry mark;
    mark.peerKey = memberKey.toLower();
    mark.peerName = QStringLiteral("Maryam");
    mark.ours = true;
    QVERIFY(store.markPrivateEntry(entry, mark));
    QVERIFY(!store.markPrivateEntry(entry, mark));
    QVERIFY(store.privateEntry(textEntryKey(groupKey, memberKey, 1700000000124)).isNull());
    const PrivateEntry kept = reloaded(store).privateEntry(entry);
    QCOMPARE(kept.peerKey, memberKey);
    QCOMPARE(kept.peerName, QStringLiteral("Maryam"));
    QVERIFY(kept.ours);
    QVERIFY(!store.markPrivateEntry(QStringLiteral("not an entry"), mark));
    mark.peerKey = QStringLiteral("short");
    QVERIFY(!store.markPrivateEntry(entry, mark));

    // The history of the group removed takes its marks along; an erased history takes them all.
    mark.peerKey = memberKey;
    const QString elsewhere = textEntryKey(otherGroupKey, memberKey, 1700000000123);
    QVERIFY(store.markPrivateEntry(elsewhere, mark));
    QVERIFY(store.forgetPrivateEntries(groupKey.toLower()));
    QVERIFY(!store.forgetPrivateEntries(groupKey));
    QVERIFY(!store.forgetPrivateEntries(QStringLiteral("not a key")));
    QVERIFY(store.privateEntry(entry).isNull());
    QVERIFY(!store.privateEntry(elsewhere).isNull());
    QVERIFY(store.forgetEntries());
    QVERIFY(store.privateEntry(elsewhere).isNull());
}

/**
 * KHANDAQ (29.11.2026, P0): an entry of a group's history without its private mark is shown as a
 * message of the group, and its Reply and Quote went to every member. "Quit group" keeps the
 * history unless asked to remove it, and dropped the marks (forgetGroup): joined again, the group
 * showed the private messages as its own. Nor does a limit drop one: past 4096, the oldest went.
 */
void TestAirGroupContact::privateEntriesStayWhileTheirHistoryMay()
{
    LocalStore store;
    PrivateEntry mark;
    mark.peerKey = memberKey;
    mark.peerName = QStringLiteral("Maryam");
    const QString first = textEntryKey(groupKey, memberKey, 1700000000000);
    QVERIFY(store.markPrivateEntry(first, mark));
    for (qint64 i = 1; i <= 5000; ++i) {
        QVERIFY(store.markPrivateEntry(textEntryKey(groupKey, memberKey, 1700000000000 + i), mark));
    }
    QVERIFY(!store.privateEntry(first).isNull());
    QVERIFY(!reloaded(store).privateEntry(first).isNull());

    // The group left, its history kept: the marks stay, in a later launch too.
    store.forgetGroup(groupKey);
    QVERIFY(!store.privateEntry(first).isNull());
    const LocalStore later = reloaded(store);
    QCOMPARE(later.privateEntry(first).peerKey, memberKey);
    QVERIFY(!later.privateEntry(textEntryKey(groupKey, memberKey, 1700000005000)).isNull());
}

void TestAirGroupContact::everyClientBuildsAndReadsTheSameBytes()
{
    // KHANDAQ (26.11.2026): the same offer, accept and contact request are in the tests of Android
    // (GroupContactPacketsTest) and iOS (GroupContactsMentionsTests): what one client sends, the others read.
    const QByteArray sharedAddress = QByteArray::fromHex(
        "3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C0A0B0C0D0606");
    const QByteArray offer = QByteArray::fromHex("6677881134350161") + sharedAddress + nonce;
    const QByteArray accept = QByteArray::fromHex("6677881134350162") + sharedAddress + nonce;
    QCOMPARE(sharedAddress, address('\x3C', QByteArray::fromHex("0A0B0C0D")));
    QCOMPARE(groupContactPacket(GroupContactPacket::Kind::Offer, sharedAddress, nonce), offer);
    QCOMPARE(groupContactPacket(GroupContactPacket::Kind::Accept, sharedAddress, nonce), accept);

    GroupContactPacket packet;
    QVERIFY(read(offer, &packet));
    QVERIFY(packet.kind == GroupContactPacket::Kind::Offer);
    QCOMPARE(packet.address, sharedAddress);
    QCOMPARE(packet.nonce, nonce);
    QVERIFY(read(accept, &packet));
    QVERIFY(packet.kind == GroupContactPacket::Kind::Accept);
    QCOMPARE(packet.nonce, nonce);

    const QString words = QStringLiteral("I accepted your request from the group «QA 2611»");
    const QString request = QStringLiteral("[KQ|c|0123456789abcdef]\n") + words;
    QCOMPARE(contactRequestMessage(nonce, words), request);
    QByteArray readNonce;
    QString readWords;
    QVERIFY(readContactRequestMarker(request, &readNonce, &readWords));
    QCOMPARE(readNonce, nonce);
    QCOMPARE(readWords, words);
}

/**
 * KHANDAQ (parity GRP-06): the history of a group cleared here takes along what is kept of its
 * entries and the private messages with its members; its members and the other chats
 * stay.
 */
void TestAirGroupContact::aClearedGroupForgetsItsEntriesAndKeepsItsMembers()
{
    LocalStore store;
    const qint64 at = 1700000000123;
    const QString text = textEntryKey(groupKey, memberKey, at);
    const QString elsewhere = textEntryKey(otherGroupKey, memberKey, at);
    PrivateEntry mark;
    mark.peerKey = memberKey;
    EntryMarks marks;
    marks.edited = true;
    LocalStore::PrivateLine line;
    line.groupKey = groupKey;
    line.peerKey = memberKey;
    line.text = QStringLiteral("Between us");
    line.date = at;
    QVERIFY(store.addPrivateLine(line));
    line.groupKey = otherGroupKey;
    QVERIFY(store.addPrivateLine(line));
    for (const QString& entry : {text, elsewhere}) {
        QVERIFY(store.setEntryMarks(entry, marks));
        QVERIFY(store.setWireId(entry, QByteArray("\x01\x02\x03\x04", 4)));
        QVERIFY(store.markPrivateEntry(entry, mark));
        QVERIFY(store.markRelayed(entry));
        QVERIFY(store.setConfirmers(entry, {LocalStore::hashedKey(memberKey)}));
    }
    const QString pinned = QStringLiteral("c:") + groupKey;
    QVERIFY(store.pinMessage(pinned, PinnedMessage(at, memberKey)));
    KnownMember member;
    member.key = memberKey;
    member.name = QStringLiteral("Maryam");
    QVERIFY(store.rememberMembers(groupKey, {member}, QStringList(), at));

    QVERIFY(!store.forgetGroupHistory(QStringLiteral("not a key")));
    QVERIFY(store.forgetGroupHistory(groupKey.toLower()));
    QVERIFY(!store.forgetGroupHistory(groupKey));
    const LocalStore later = reloaded(store);
    QVERIFY(later.privateLines(groupKey, memberKey).isEmpty());
    QVERIFY(!later.entryMarks(text).edited);
    QVERIFY(later.wireId(text).isEmpty());
    QVERIFY(later.privateEntry(text).isNull());
    QVERIFY(!later.isRelayed(text));
    QVERIFY(later.confirmers(text).isEmpty());
    QVERIFY(!later.pinnedMessage(pinned).isPinned());
    QCOMPARE(later.knownMemberName(groupKey, memberKey), QStringLiteral("Maryam"));

    QCOMPARE(later.privateLines(otherGroupKey, memberKey).size(), 1);
    QVERIFY(later.entryMarks(elsewhere).edited);
    QVERIFY(!later.wireId(elsewhere).isEmpty());
    QVERIFY(!later.privateEntry(elsewhere).isNull());
    QVERIFY(later.isRelayed(elsewhere));
    QCOMPARE(later.confirmers(elsewhere).size(), 1);
}

QTEST_GUILESS_MAIN(TestAirGroupContact)
#include "airgroupcontact_test.moc"
