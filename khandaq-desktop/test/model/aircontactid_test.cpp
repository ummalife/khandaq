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

#include "src/model/air/aircontactid.h"

#include "src/model/air/airgroupcontact.h"
#include "src/model/air/airlocalstore.h"

#include <QtTest/QtTest>

using namespace Air;

namespace {
/** A Tox address as toxcore makes it: key, antispam, and the XOR of their byte pairs. */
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

QByteArray keyOf(const QByteArray& address)
{
    return address.left(32);
}

QString hexOf(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

bool read(const QByteArray& packet, const QByteArray& contactKey, QByteArray* out = nullptr)
{
    QByteArray ignored;
    return readContactIdPacket(packet, contactKey, out ? out : &ignored);
}

bool routed(const QByteArray& packet)
{
    return isContactIdPacket(reinterpret_cast<const uint8_t*>(packet.constData()),
                             static_cast<size_t>(packet.size()));
}

const QString groupKey = QString(64, QLatin1Char('6'));
const QString memberKey = QString(64, QLatin1Char('8'));
const QByteArray nonce = QByteArray::fromHex("0123456789ABCDEF");
const QDateTime now = QDateTime::fromMSecsSinceEpoch(1800000000000);

LocalStore reloaded(const LocalStore& store)
{
    LocalStore copy;
    copy.load(store.save(), now);
    return copy;
}

LocalStore::ContactOffer waitingOffer()
{
    LocalStore::ContactOffer offer;
    offer.groupKey = groupKey;
    offer.memberKey = memberKey;
    offer.memberName = QStringLiteral("Maryam");
    offer.nonce = nonce;
    offer.date = now.toMSecsSinceEpoch();
    offer.waiting = true;
    return offer;
}
} // namespace

class TestAirContactId : public QObject
{
    Q_OBJECT
private slots:
    void packetIsLaidOutAsTheContractSays();
    void everyClientBuildsTheSameBytes();
    void noPacketForABrokenAddress();
    void readsBackWhatItBuilds();
    void dropsEachPacketTheContractDrops();
    void routesOnlyItsOwnId();
    void ourIdGoesOncePerConnection();
    void aContactsIdIsKeptUnderTheHashOfTheirKey();
    void aNewerIdReplacesTheOneKept();
    void theIdOfTheExchangeServesUntilOneIsKept();
    void theIdGoesWithTheContact();
    void anOfferWaitsUntilItGoes();
};

void TestAirContactId::packetIsLaidOutAsTheContractSays()
{
    const QByteArray packet = contactIdPacket(address());
    QCOMPARE(packet.size(), 42);
    QCOMPARE(packet.size(), static_cast<int>(contactIdPacketSize));
    QCOMPARE(static_cast<int>(static_cast<uint8_t>(packet.at(0))), 161);
    QCOMPARE(packet.at(1), 'K');
    QCOMPARE(packet.at(2), 'Q');
    QCOMPARE(packet.at(3), '\x01');
    QCOMPARE(packet.mid(4), address());
}

void TestAirContactId::everyClientBuildsTheSameBytes()
{
    // The vector of DESIGN-contact-ids.md §1: Android and iOS test against the same bytes.
    QCOMPARE(hexOf(address()),
             QStringLiteral("5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A"
                            "DEADBEEF6042"));
    QCOMPARE(hexOf(contactIdPacket(address())),
             QStringLiteral("A14B5101"
                            "5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A"
                            "DEADBEEF6042"));
}

void TestAirContactId::noPacketForABrokenAddress()
{
    QVERIFY(contactIdPacket(QByteArray()).isEmpty());
    QVERIFY(contactIdPacket(address().left(37)).isEmpty());
    QVERIFY(contactIdPacket(address() + '\0').isEmpty());
    QByteArray broken = address();
    broken[33] = static_cast<char>(broken.at(33) ^ 0x01);
    QVERIFY(contactIdPacket(broken).isEmpty());
}

void TestAirContactId::readsBackWhatItBuilds()
{
    QByteArray read_;
    QVERIFY(read(contactIdPacket(address()), keyOf(address()), &read_));
    QCOMPARE(read_, address());
    const QByteArray other = address('\x11', QByteArray::fromHex("00000001"));
    QVERIFY(read(contactIdPacket(other), keyOf(other), &read_));
    QCOMPARE(read_, other);
}

void TestAirContactId::dropsEachPacketTheContractDrops()
{
    const QByteArray packet = contactIdPacket(address());
    const QByteArray key = keyOf(address());
    QVERIFY(read(packet, key));

    // 1. a length of 41 or 43;
    QVERIFY(!read(packet.left(41), key));
    QVERIFY(!read(packet + '\0', key));
    QVERIFY(!read(QByteArray(), key));
    // 2. another magic or version, or another id;
    QByteArray changed = packet;
    changed[1] = 'k';
    QVERIFY(!read(changed, key));
    changed = packet;
    changed[2] = 'R';
    QVERIFY(!read(changed, key));
    changed = packet;
    changed[3] = '\x02';
    QVERIFY(!read(changed, key));
    changed = packet;
    changed[0] = static_cast<char>(162);
    QVERIFY(!read(changed, key));
    // 3. a check that does not hold, in the antispam or in the check itself;
    changed = packet;
    changed[4 + 33] = static_cast<char>(changed.at(4 + 33) ^ 0x01);
    QVERIFY(!read(changed, key));
    changed = packet;
    changed[41] = static_cast<char>(changed.at(41) ^ 0x80);
    QVERIFY(!read(changed, key));
    // 4. an ID whose key is not the sender's: a contact cannot hand us someone else's ID.
    const QByteArray stranger = address('\x33');
    QVERIFY(!read(contactIdPacket(stranger), key));
    QVERIFY(!read(packet, keyOf(stranger)));
    QVERIFY(!read(packet, key.left(31)));
    QVERIFY(!read(packet, QByteArray()));

    // Nothing is read from a packet that is dropped, and nothing without a place to read it to.
    QByteArray untouched = QByteArrayLiteral("kept");
    QVERIFY(!read(packet.left(41), key, &untouched));
    QCOMPARE(untouched, QByteArrayLiteral("kept"));
    QVERIFY(!readContactIdPacket(packet, key, nullptr));
}

void TestAirContactId::routesOnlyItsOwnId()
{
    QVERIFY(routed(contactIdPacket(address())));
    // Of any shape: Core drops a broken one rather than hand it to toxext.
    QVERIFY(routed(QByteArray(1, static_cast<char>(161))));
    QVERIFY(!routed(QByteArray(1, static_cast<char>(160))));
    QVERIFY(!routed(QByteArray(1, static_cast<char>(162))));
    QVERIFY(!routed(QByteArray(1, static_cast<char>(191))));
    QVERIFY(!routed(QByteArray()));
    QVERIFY(!isContactIdPacket(nullptr, 42));
}

void TestAirContactId::ourIdGoesOncePerConnection()
{
    ConnectionStarts starts;
    const QByteArray alice = keyOf(address('\x01'));
    const QByteArray bob = keyOf(address('\x02'));

    // NONE to TCP is a connection; TCP to UDP is the same one.
    QVERIFY(starts.changed(alice, true));
    QVERIFY(!starts.changed(alice, true));
    QVERIFY(!starts.changed(alice, true));
    // Another contact has a connection of their own.
    QVERIFY(starts.changed(bob, true));
    // Offline, then online: a new one.
    QVERIFY(!starts.changed(alice, false));
    QVERIFY(starts.changed(alice, true));
    QVERIFY(!starts.changed(bob, true));
    // Removed while connected: the same key added again starts a new one.
    starts.forget(bob);
    QVERIFY(starts.changed(bob, true));
    // A friend toxcore gave no key for is nobody to send to.
    QVERIFY(!starts.changed(QByteArray(), true));
}

void TestAirContactId::aContactsIdIsKeptUnderTheHashOfTheirKey()
{
    LocalStore store;
    const QString id = hexOf(address());
    const QString key = id.left(64);
    QVERIFY(store.contactAddress(key).isEmpty());

    QVERIFY(store.keepContactAddress(id));
    QCOMPARE(store.contactAddress(key), id);
    QCOMPARE(store.contactAddress(key.toLower()), id);
    // The same ID again changes nothing, in any case of its letters.
    QVERIFY(!store.keepContactAddress(id));
    QVERIFY(!store.keepContactAddress(id.toLower()));

    // Kept across a restart, and the record names nobody: neither the key nor the ID is in it.
    const QByteArray saved = store.save();
    QVERIFY(!saved.contains(key.toLatin1()));
    QVERIFY(!saved.contains(key.toLower().toLatin1()));
    QVERIFY(!saved.contains(id.toLatin1()));
    QCOMPARE(reloaded(store).contactAddress(key), id);

    // Only an ID whose check holds is kept: not a key, not 75 or 77 characters, not a broken one.
    LocalStore other;
    QVERIFY(!other.keepContactAddress(key));
    QVERIFY(!other.keepContactAddress(id.left(75)));
    QVERIFY(!other.keepContactAddress(id + QStringLiteral("0")));
    QString broken = id;
    broken[70] = broken.at(70) == QLatin1Char('0') ? QLatin1Char('1') : QLatin1Char('0');
    QVERIFY(!other.keepContactAddress(broken));
    QVERIFY(!other.keepContactAddress(QString()));
    QVERIFY(other.contactAddress(key).isEmpty());
    QVERIFY(other.contactAddress(QString()).isEmpty());

    // A tail edited into the record by hand comes back only as a whole ID whose check holds.
    QByteArray edited = saved;
    const QByteArray tail = id.mid(64).toLatin1();
    QVERIFY(edited.contains(tail));
    edited.replace(tail, QByteArrayLiteral("DEADBEEF0000"));
    LocalStore fromEdited;
    fromEdited.load(edited, now);
    QVERIFY(fromEdited.contactAddress(key).isEmpty());
}

void TestAirContactId::aNewerIdReplacesTheOneKept()
{
    LocalStore store;
    const QString first = hexOf(address());
    const QString newer = hexOf(address('\x5A', QByteArray::fromHex("12345678")));
    QVERIFY(store.keepContactAddress(first));
    QVERIFY(store.keepContactAddress(newer));
    QCOMPARE(store.contactAddress(first.left(64)), newer);
    QCOMPARE(reloaded(store).contactAddress(first.left(64)), newer);
    // Each contact keeps their own.
    const QString otherContact = hexOf(address('\x77'));
    QVERIFY(store.keepContactAddress(otherContact));
    QCOMPARE(store.contactAddress(first.left(64)), newer);
    QCOMPARE(store.contactAddress(otherContact.left(64)), otherContact);
}

void TestAirContactId::theIdOfTheExchangeServesUntilOneIsKept()
{
    LocalStore store;
    const QString exchanged = hexOf(address());
    LocalStore::MemberContact member;
    member.groupKey = groupKey;
    member.memberKey = memberKey;
    member.contactKey = exchanged.left(64);
    member.address = exchanged;
    member.memberName = QStringLiteral("Maryam");
    // KHANDAQ (SEC-08): a link, which its contact confirmed: the ID of a claim serves nobody.
    member.confirmed = true;
    QVERIFY(store.keepMemberContact(member));
    QCOMPARE(store.contactAddress(member.contactKey), exchanged);

    // The one their packet brings later is the one Copy puts.
    const QString sent = hexOf(address('\x5A', QByteArray::fromHex("0BADF00D")));
    QVERIFY(store.keepContactAddress(sent));
    QCOMPARE(store.contactAddress(member.contactKey), sent);
}

void TestAirContactId::theIdGoesWithTheContact()
{
    LocalStore store;
    const QString id = hexOf(address());
    QVERIFY(store.keepContactAddress(id));
    QVERIFY(store.forget(id.left(64)));
    QVERIFY(store.contactAddress(id.left(64)).isEmpty());
    QVERIFY(reloaded(store).contactAddress(id.left(64)).isEmpty());

    // The ID of the exchange goes too: the member a removed contact was met as stays, as on iOS and
    // Android, but without the ID.
    LocalStore::MemberContact member;
    member.groupKey = groupKey;
    member.memberKey = memberKey;
    member.contactKey = id.left(64);
    member.address = id;
    member.confirmed = true;
    QVERIFY(store.keepMemberContact(member));
    QVERIFY(store.keepContactAddress(id));
    QVERIFY(store.forget(id.left(64)));
    QVERIFY(store.contactAddress(id.left(64)).isEmpty());
    QVERIFY(reloaded(store).contactAddress(id.left(64)).isEmpty());
    QCOMPARE(store.memberContact(groupKey, memberKey).contactKey, member.contactKey);
    QVERIFY(store.memberContact(groupKey, memberKey).address.isEmpty());
}

void TestAirContactId::anOfferWaitsUntilItGoes()
{
    LocalStore store;
    const LocalStore::ContactOffer offer = waitingOffer();
    QVERIFY(store.keepContactOffer(offer, now));
    QCOMPARE(store.waitingOffer(groupKey, memberKey), offer);
    QCOMPARE(store.waitingOffer(groupKey.toLower(), memberKey.toLower()), offer);
    QVERIFY(store.waitingOffer(groupKey, QString(64, QLatin1Char('9'))).isNull());
    QVERIFY(store.waitingOffer(QString(64, QLatin1Char('7')), memberKey).isNull());
    // It waits across a restart.
    QCOMPARE(reloaded(store).waitingOffer(groupKey, memberKey), offer);

    // It has not gone, so nothing answers it, and it stays.
    QVERIFY(store.takeContactOffer(nonce, groupKey, memberKey).isNull());
    QVERIFY(store.takeContactOffer(nonce).isNull());
    QCOMPARE(store.waitingOffer(groupKey, memberKey), offer);

    // It went: an ordinary offer from when it went, which their accept takes.
    LocalStore::ContactOffer sent = offer;
    sent.waiting = false;
    sent.date = now.addDays(3).toMSecsSinceEpoch();
    QVERIFY(store.keepContactOffer(sent, now.addDays(3)));
    QVERIFY(store.waitingOffer(groupKey, memberKey).isNull());
    QCOMPARE(store.contactOffers().size(), 1);
    QCOMPARE(reloaded(store).contactOffers().value(0), sent);
    QCOMPARE(store.takeContactOffer(nonce, groupKey, memberKey), sent);

    // Thirty days from when it was made, then it goes unsent.
    QVERIFY(store.keepContactOffer(offer, now));
    QVERIFY(!store.pruneContactOffers(now.addDays(29)));
    QVERIFY(store.pruneContactOffers(now.addMSecs(contactOfferKeepMs + 1)));
    QVERIFY(store.waitingOffer(groupKey, memberKey).isNull());
    // A new offer to the member replaces the one that waits, and leaving the group drops it.
    QVERIFY(store.keepContactOffer(offer, now));
    LocalStore::ContactOffer again = offer;
    again.nonce = QByteArray::fromHex("2222222222222222");
    QVERIFY(store.keepContactOffer(again, now));
    QCOMPARE(store.contactOffers().size(), 1);
    QCOMPARE(store.waitingOffer(groupKey, memberKey).nonce, again.nonce);
    QVERIFY(store.forgetGroup(groupKey));
    QVERIFY(store.waitingOffer(groupKey, memberKey).isNull());
}

QTEST_GUILESS_MAIN(TestAirContactId)
#include "aircontactid_test.moc"
