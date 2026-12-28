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

#include "src/model/air/airpushpreview.h"

#include <QMessageAuthenticationCode>
#include <QRegularExpression>
#include <QTest>

using namespace Air::PushPreview;

/**
 * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "Test vectors"): the desktop's previews against the cases of the contract, which
 * Android (PushPreviewCryptoTest) and iOS (PushPreviewTests) check too: the same key, plaintext, nonce, preview and
 * event id byte for byte, the group presence hash and its packets, the group text event key.
 */
class TestAirPushPreview : public QObject
{
    Q_OBJECT
private slots:
    void theVectorKeyIsWhatThePhonesDerive();
    void packet19001GivesItsKeyAndNothingElseDoes();
    void thePlaintextIsSerialisedAsTheContractShowsIt();
    void sealingTheVectorWithItsNonceGivesTheVectorPreview();
    void theVectorPreviewOpensOnlyWithItsKeyAndUntouched();
    void eachPreviewHasAFreshNonce();
    void theEventIdIsTheVector();
    void thePresenceHashAndBothHashPacketsAreTheVectors();
    void aMalformedHashPacketSaysNothing();
    void theGroupEventKeysAreTheVectors();
    void aReactionCarriesItsFieldsAndRoundTrips();
    void aFileSaysItsKindAndOnlyAPlainFileItsName();
    void aLongTextIsShortenedToFitAWholeCharacterAtATime();
    void aLongGroupTextCutsItsTextAndKeepsTheNamesWhole();
    void theSendersNameIsNeverCutAndWhatStillDoesNotFitIsNotMade();
    void quotesBackslashesAndControlsAreEscapedAsPythonDoes();
    void aPreviewTooLongForTheRelayIsNotMade();
    void aGroupReactionCarriesTheGroup();
    void aCallSaysWhoCallsAndWhenNothingElse();
    void theWakeOfAWaitShowsTheNewestThing();
    void aPacketOfSomeoneWhoIsNotAFriendChangesNothing();
    void aFriendsPacketReplacesWhatTheirPhoneGaveBefore();
    void onlyTheOneClaimantOfAHashIsWoken();
    void aGroupMessageWakesEachAwayContactWhoAloneClaimsAMemberAway();
};

namespace {
const QByteArray master = QByteArray::fromHex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f");
const QByteArray contact = QByteArray::fromHex("7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334");
const QByteArray key = QByteArray::fromHex("76437c9f9a1e86d7731ab94a0b7329c55129122bd40e4f05c71c22a7b3d88e75");
const QByteArray keyPacket =
    QByteArray::fromHex("BE010176437C9F9A1E86D7731AB94A0B7329C55129122BD40E4F05C71C22A7B3D88E75");
const QByteArray nonce = QByteArray::fromHex("000102030405060708090a0b");
const QString hashAB = QStringLiteral("AB").repeated(32);
const QByteArray plaintext = QStringLiteral("{\"v\":1,\"k\":\"text\",\"b\":\"Привет 👋\",\"n\":\"Isa\",\"ts\":1763571600,"
                                            "\"h\":\"t:%1\"}")
                                 .arg(hashAB)
                                 .toUtf8();
const QString preview = QStringLiteral(
    "AQABAgMEBQYHCAkKC0cuZhE-761wu62F31CwYSNfERS9di10rfHn1Jnd2SQOJlEMElxEyACoX6lIA3nRn3Sl9GcJwRsv9OPSe7vzhOealnmCAJTD3uSj"
    "8rkONYeGSckX8WD6qi-WbLXRv9rUwHr2UexIOPXc-ua7_kVhtnjMbOHSMf4h1pSNZa27AUhSAv9ipJnIDtdsoVdBinsLSmml2n6AJdWU5TGF3hQ");
const QString pid = QStringLiteral("f7c7d2c8db7e2f187cad5b14889dfd07");
const QByteArray chatId = QByteArray::fromHex("0102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F20");
const QByteArray peerKey = QByteArray::fromHex("A1A2A3A4A5A6A7A8A9AAABACADAEAFB0B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0");
const QByteArray presence = QByteArray::fromHex("9f033743ff83e9574563245fe61fac74");
} // namespace

void TestAirPushPreview::theVectorKeyIsWhatThePhonesDerive()
{
    // The phone's side (docs/PUSH_PREVIEWS.md "Keys"), which the desktop never does: it only takes K. The vector holds.
    const QByteArray derived = QMessageAuthenticationCode::hash(QByteArray("khandaq push preview key v1") + contact,
                                                                master, QCryptographicHash::Sha256);
    QCOMPARE(derived, key);
}

void TestAirPushPreview::packet19001GivesItsKeyAndNothingElseDoes()
{
    QCOMPARE(keyFromPacket(keyPacket), key);
    QVERIFY(keyFromPacket(keyPacket.left(keyPacketBytes - 1)).isEmpty());
    QVERIFY(keyFromPacket(keyPacket + QByteArray(1, '\0')).isEmpty());
    QByteArray otherSubtype = keyPacket;
    otherSubtype[1] = 0x02;
    QVERIFY(keyFromPacket(otherSubtype).isEmpty());
    QByteArray otherVersion = keyPacket;
    otherVersion[2] = 0x02;
    QVERIFY(keyFromPacket(otherVersion).isEmpty());
    QByteArray otherId = keyPacket;
    otherId[0] = static_cast<char>(181);
    QVERIFY(keyFromPacket(otherId).isEmpty());
}

void TestAirPushPreview::thePlaintextIsSerialisedAsTheContractShowsIt()
{
    Payload payload = Payload::text(QStringLiteral("Привет 👋"), hashAB, QStringLiteral("Isa"), 1763571600);
    QCOMPARE(payload.serialize(), plaintext);
    QCOMPARE(payload.toJson(), plaintext);
}

void TestAirPushPreview::sealingTheVectorWithItsNonceGivesTheVectorPreview()
{
    QCOMPARE(seal(key, plaintext, nonce), preview);
    QVERIFY(seal(key.left(31), plaintext, nonce).isEmpty());
    QVERIFY(seal(key, plaintext, nonce.left(11)).isEmpty());
}

void TestAirPushPreview::theVectorPreviewOpensOnlyWithItsKeyAndUntouched()
{
    QCOMPARE(open(key, preview), plaintext);
    QByteArray otherKey = key;
    otherKey[0] = static_cast<char>(otherKey.at(0) ^ 1);
    QVERIFY(open(otherKey, preview).isEmpty());
    QString altered = preview;
    altered[40] = altered.at(40) == QLatin1Char('A') ? QLatin1Char('B') : QLatin1Char('A');
    QVERIFY(open(key, altered).isEmpty());
    QVERIFY(open(key, preview + QStringLiteral("=")).isEmpty());
}

void TestAirPushPreview::eachPreviewHasAFreshNonce()
{
    const QString first = seal(key, plaintext);
    const QString second = seal(key, plaintext);
    QVERIFY(!first.isEmpty());
    QVERIFY(first != second);
    QCOMPARE(open(key, first), plaintext);
    QCOMPARE(open(key, second), plaintext);
}

void TestAirPushPreview::theEventIdIsTheVector()
{
    QCOMPARE(eventId(key, QStringLiteral("t:") + hashAB), pid);
    QVERIFY(eventId(key, QString()).isEmpty());
    QVERIFY(eventId(key.left(31), QStringLiteral("t:") + hashAB).isEmpty());
    const QString random = randomEventId();
    QCOMPARE(random.size(), eventIdChars);
    QVERIFY(QRegularExpression(QStringLiteral("^[0-9a-f]{32}$")).match(random).hasMatch());
    QVERIFY(random != randomEventId());
}

void TestAirPushPreview::thePresenceHashAndBothHashPacketsAreTheVectors()
{
    QCOMPARE(presenceHash(chatId, peerKey), presence);
    QVERIFY(presenceHash(chatId.left(31), peerKey).isEmpty());
    QVERIFY(presenceHash(chatId, peerKey.left(31)).isEmpty());

    QVector<QByteArray> hashes;
    QVERIFY(hashesFromPacket(QByteArray::fromHex("BE0201019F033743FF83E9574563245FE61FAC74"), subtypePresence,
                             &hashes));
    QCOMPARE(hashes, QVector<QByteArray>{presence});
    QVERIFY(hashesFromPacket(QByteArray::fromHex("BE0301019F033743FF83E9574563245FE61FAC74"), subtypeGroupWake,
                             &hashes));
    QCOMPARE(hashes, QVector<QByteArray>{presence});
    // The same hash twice is kept once; an empty set is a set.
    QVERIFY(hashesFromPacket(QByteArray::fromHex("BE030102") + presence + presence, subtypeGroupWake, &hashes));
    QCOMPARE(hashes, QVector<QByteArray>{presence});
    QVERIFY(hashesFromPacket(QByteArray::fromHex("BE030100"), subtypeGroupWake, &hashes));
    QVERIFY(hashes.isEmpty());
}

void TestAirPushPreview::aMalformedHashPacketSaysNothing()
{
    QVector<QByteArray> hashes{presence};
    const QByteArray good = QByteArray::fromHex("BE0301019F033743FF83E9574563245FE61FAC74");
    QVERIFY(!hashesFromPacket(good, subtypePresence, &hashes));
    QVERIFY(!hashesFromPacket(good.left(good.size() - 1), subtypeGroupWake, &hashes));
    QVERIFY(!hashesFromPacket(good + QByteArray(1, '\0'), subtypeGroupWake, &hashes));
    QByteArray otherVersion = good;
    otherVersion[2] = 0x02;
    QVERIFY(!hashesFromPacket(otherVersion, subtypeGroupWake, &hashes));
    QByteArray tooMany = QByteArray::fromHex("BE030141");
    for (int i = 0; i < 65; ++i) {
        tooMany += presence;
    }
    QVERIFY(!hashesFromPacket(tooMany, subtypeGroupWake, &hashes));
    QVERIFY(!hashesFromPacket(QByteArray::fromHex("BE0301"), subtypeGroupWake, &hashes));
    QCOMPARE(hashes, QVector<QByteArray>{presence});
}

void TestAirPushPreview::theGroupEventKeysAreTheVectors()
{
    QCOMPARE(groupTextEventKey(0x0000ABCD, QString::fromLatin1(peerKey.toHex())),
             QStringLiteral("gt:0000ABCD:A1A2A3A4A5A6A7A8A9AAABACADAEAFB0B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0"));
    QVERIFY(groupTextEventKey(1, QStringLiteral("A1")).isEmpty());
    QCOMPARE(groupFileEventKey(hashAB.toLower()), QStringLiteral("gf:") + hashAB);
    QCOMPARE(textEventKey(hashAB.toLower()), QStringLiteral("t:") + hashAB);
    QVERIFY(textEventKey(QStringLiteral("AB")).isEmpty());
    QCOMPARE(fileEventKey(hashAB), QStringLiteral("f:") + hashAB);
    QCOMPARE(reactionEventKey(QStringLiteral("0a0b"), QStringLiteral("👍")), QStringLiteral("r:0A0B:👍"));
    QVERIFY(reactionEventKey(QStringLiteral("0x0b"), QStringLiteral("👍")).isEmpty());

    // A group text and a text that waits: g, gid, and h or gp, in the contract's order.
    const QString chat = QString::fromLatin1(chatId.toHex());
    const QString peer = QString::fromLatin1(peerKey.toHex());
    QCOMPARE(Payload::groupText(QStringLiteral("hi"), 0x0000ABCD, peer, QStringLiteral("Team"), chat,
                                QStringLiteral("Isa"), 1763571600)
                 .serialize(),
             QStringLiteral("{\"v\":1,\"k\":\"text\",\"b\":\"hi\",\"n\":\"Isa\",\"g\":\"Team\",\"gid\":\"%1\","
                            "\"ts\":1763571600,\"h\":\"gt:0000ABCD:%2\"}")
                 .arg(chat.toUpper(), peer.toUpper())
                 .toUtf8());
    QCOMPARE(Payload::waitingGroupText(QStringLiteral("hi"), peer, QStringLiteral("Team"), chat, QStringLiteral("Isa"),
                                       1763571600)
                 .serialize(),
             QStringLiteral("{\"v\":1,\"k\":\"text\",\"b\":\"hi\",\"n\":\"Isa\",\"g\":\"Team\",\"gid\":\"%1\","
                            "\"gp\":\"%2\",\"ts\":1763571600}")
                 .arg(chat.toUpper(), peer.toUpper())
                 .toUtf8());
}

void TestAirPushPreview::aReactionCarriesItsFieldsAndRoundTrips()
{
    Payload reaction = Payload::reaction(QStringLiteral("👍"), QStringLiteral("text"),
                                         QStringLiteral("x").repeated(100), QStringLiteral("0a0b"),
                                         QStringLiteral("Isa"), 1763571600);
    const QByteArray json = reaction.toJson();
    QCOMPARE(json, QStringLiteral("{\"v\":1,\"k\":\"reaction\",\"b\":\"%1\",\"rk\":\"text\",\"e\":\"👍\",\"n\":\"Isa\","
                                  "\"ts\":1763571600,\"h\":\"r:0A0B:👍\"}")
                       .arg(QStringLiteral("x").repeated(reactedTextCharacters))
                       .toUtf8());
    QCOMPARE(open(key, seal(key, json)), json);
    // On a photo no text goes; an unknown kind goes as none.
    QCOMPARE(Payload::reaction(QStringLiteral("👍"), QStringLiteral("photo"), QStringLiteral("x"), QStringLiteral("0a"),
                               QString(), 1)
                 .serialize(),
             QByteArray("{\"v\":1,\"k\":\"reaction\",\"rk\":\"photo\",\"e\":\"\xF0\x9F\x91\x8D\",\"ts\":1,\"h\":\"r:0A:"
                        "\xF0\x9F\x91\x8D\"}"));
    QVERIFY(Payload::reaction(QStringLiteral("👍"), QStringLiteral("sticker"), QString(), QStringLiteral("0a"),
                              QString(), 1)
                .reactedKind.isNull());
}

void TestAirPushPreview::aFileSaysItsKindAndOnlyAPlainFileItsName()
{
    QCOMPARE(fileKind(QStringLiteral("note.file.m4a")), QStringLiteral("voice"));
    QCOMPARE(fileKind(QStringLiteral("clip.MOV")), QStringLiteral("video"));
    // KHANDAQ (MED-29): "or the platform reports a video type": 3gpp is one on the phones.
    QCOMPARE(fileKind(QStringLiteral("old.3gpp")), QStringLiteral("video"));
    QCOMPARE(fileKind(QStringLiteral("shot.avif")), QStringLiteral("photo"));
    QCOMPARE(fileKind(QStringLiteral("report.pdf")), QStringLiteral("file"));
    QCOMPARE(fileKind(QStringLiteral(".file.m4a")), QStringLiteral("file"));
    QCOMPARE(Payload::file(QStringLiteral("report.pdf"), hashAB, QStringLiteral("Isa"), 5).serialize(),
             QStringLiteral("{\"v\":1,\"k\":\"file\",\"b\":\"report.pdf\",\"n\":\"Isa\",\"ts\":5,\"h\":\"f:%1\"}")
                 .arg(hashAB)
                 .toUtf8());
    QCOMPARE(Payload::file(QStringLiteral("shot.jpg"), QString(), QStringLiteral("Isa"), 5).serialize(),
             QByteArray("{\"v\":1,\"k\":\"photo\",\"n\":\"Isa\",\"ts\":5}"));
}

void TestAirPushPreview::aLongTextIsShortenedToFitAWholeCharacterAtATime()
{
    // b is the first 140 characters, whole: an e with seven accents is one character of 15 bytes, so 140 of them
    // (2100 bytes) are shortened again to fit 900, still a whole character at a time.
    const QString heavy = QStringLiteral("e") + QString(7, QChar(0x0301));
    Payload text = Payload::text(heavy.repeated(200), hashAB, QStringLiteral("Isa"), 1);
    QCOMPARE(text.body, heavy.repeated(textCharacters));
    const QByteArray json = text.toJson();
    QVERIFY(!json.isEmpty());
    QVERIFY(json.size() <= maxPlaintextBytes);
    QVERIFY(text.body.size() % heavy.size() == 0);
    QVERIFY(text.body.size() < heavy.size() * textCharacters);
    QVERIFY(Payload::text(QStringLiteral("x"), hashAB, QStringLiteral("Isa"), 1).serialize().size() + 15
            + text.body.toUtf8().size() > maxPlaintextBytes);
    // A pair of surrogates is one character too.
    const QString wave = QStringLiteral("👋");
    QCOMPARE(Payload::text(wave.repeated(200), QString(), QString(), 1).body, wave.repeated(textCharacters));
    QCOMPARE(firstCharacters(heavy + QStringLiteral("ab"), 2), heavy + QStringLiteral("a"));
    QVERIFY(firstCharacters(QString(), 3).isNull());
}

void TestAirPushPreview::aLongGroupTextCutsItsTextAndKeepsTheNamesWhole()
{
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "Test vectors", a group's text): 1155 bytes; b cut to
    // 76 characters: 899 bytes; n and g whole. Android (PushPreviewPayloadTest) and iOS
    // (PushPreviewTests) build it too.
    const QString a = QStringLiteral("\U0001D49C");
    Payload group = Payload::groupText(a.repeated(140), 0xABCD, QStringLiteral("A1").repeated(32),
                                       a.repeated(48), QString::fromLatin1(chatId.toHex()),
                                       a.repeated(48), 1763571600);
    QCOMPARE(group.serialize().size(), 1155);
    const QByteArray json = group.toJson();
    QCOMPARE(json.size(), 899);
    QCOMPARE(group.body, a.repeated(76));
    QCOMPARE(group.senderName, a.repeated(48));
    QCOMPARE(group.groupName, a.repeated(48));
}

void TestAirPushPreview::theSendersNameIsNeverCutAndWhatStillDoesNotFitIsNotMade()
{
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "Over 900 bytes"): b is cut, then g; n is never cut,
    // and a preview that still does not fit is not made. An e with seven accents is one character
    // of 15 bytes.
    const QString heavy = QStringLiteral("e") + QString(7, QChar(0x0301));
    const QString a = QStringLiteral("\U0001D49C");
    const QString words = QStringLiteral("x").repeated(140);
    const QString peer = QStringLiteral("A1").repeated(32);
    const QString chat = QString::fromLatin1(chatId.toHex());
    // The text goes and the group's name is cut; the sender's name stays whole.
    Payload fits =
        Payload::groupText(words, 0xABCD, peer, a.repeated(48), chat, heavy.repeated(44), 1763571600);
    QCOMPARE(fits.serialize().size(), 1203);
    QCOMPARE(fits.toJson().size(), 900);
    QVERIFY(fits.body.isNull());
    QCOMPARE(fits.groupName, a.repeated(9));
    QCOMPARE(fits.senderName, heavy.repeated(44));
    // Without the text and the group's name it is still 917 bytes: no preview, the name whole.
    Payload big = Payload::groupText(words, 0xABCD, peer, QStringLiteral("Team"), chat,
                                     heavy.repeated(48), 1763571600);
    QCOMPARE(big.serialize().size(), 1075);
    QCOMPARE(big.toJson(), QByteArray());
    QCOMPARE(big.senderName, heavy.repeated(48));
}

void TestAirPushPreview::quotesBackslashesAndControlsAreEscapedAsPythonDoes()
{
    // json.dumps({"b": ...}, ensure_ascii=False, separators=(",", ":")) for the same text.
    const QString body = QStringLiteral("a\"b\\c\nd\re\tf\bg\fh") + QChar(0x01) + QChar(0x1f) + QStringLiteral("é/")
                         + QChar(0xD800) + QStringLiteral("z");
    const QByteArray json = Payload::text(body, QString(), QString(), 0).serialize();
    QCOMPARE(json, QByteArray("{\"v\":1,\"k\":\"text\",\"b\":\"a\\\"b\\\\c\\nd\\re\\tf\\bg\\fh\\u0001\\u001f"
                              "\xC3\xA9/\xEF\xBF\xBDz\",\"ts\":0}"));
}

void TestAirPushPreview::aPreviewTooLongForTheRelayIsNotMade()
{
    // 1400 characters of base64url carry 1050 bytes: 1 + 12 + 16 of them are not the plaintext.
    QVERIFY(!seal(key, QByteArray(1050 - 29, 'x'), nonce).isEmpty());
    QVERIFY(seal(key, QByteArray(1050 - 29 + 1, 'x'), nonce).isEmpty());
}

void TestAirPushPreview::aGroupReactionCarriesTheGroup()
{
    const QString chat = QString::fromLatin1(chatId.toHex());
    QCOMPARE(Payload::groupReaction(QStringLiteral("👍"), QStringLiteral("text"), QStringLiteral("hi"),
                                    QStringLiteral("0000abcd") + QString(56, QLatin1Char('0')), QStringLiteral("Team"),
                                    chat, QStringLiteral("Isa"), 1)
                 .serialize(),
             QStringLiteral("{\"v\":1,\"k\":\"reaction\",\"b\":\"hi\",\"rk\":\"text\",\"e\":\"👍\",\"n\":\"Isa\","
                            "\"g\":\"Team\",\"gid\":\"%1\",\"ts\":1,\"h\":\"r:0000ABCD%2:👍\"}")
                 .arg(chat.toUpper(), QString(56, QLatin1Char('0')))
                 .toUtf8());
}

void TestAirPushPreview::aCallSaysWhoCallsAndWhenNothingElse()
{
    // KHANDAQ (NOT-03, docs/WAKE.md W10; docs/PUSH_PREVIEWS.md, A call): the bytes the phones read.
    QCOMPARE(Payload::call(QStringLiteral("Isa"), 1763571600).serialize(),
             QByteArray("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":1763571600}"));
    QCOMPARE(Payload::call(QString(), 1763571600).toJson(),
             QByteArray("{\"v\":1,\"k\":\"call\",\"ts\":1763571600}"));
    // Sealed as every preview, so the phones open it with K.
    Payload call = Payload::call(QStringLiteral("Isa"), 1763571600);
    const QString sealed = seal(key, call.toJson());
    QCOMPARE(open(key, sealed), call.serialize());
}

void TestAirPushPreview::theWakeOfAWaitShowsTheNewestThing()
{
    // KHANDAQ (NOT-03, WAKE.md W1 and W10): a text, or Wait and call once it began after the text.
    QCOMPARE(newestShows(0, 0), Shows::Nothing);
    QCOMPARE(newestShows(1000, 0), Shows::Text);
    QCOMPARE(newestShows(0, 1000), Shows::Call);
    QCOMPARE(newestShows(2000, 1000), Shows::Text);
    QCOMPARE(newestShows(1000, 1000), Shows::Text);
    QCOMPARE(newestShows(1000, 1001), Shows::Call);
}

void TestAirPushPreview::aPacketOfSomeoneWhoIsNotAFriendChangesNothing()
{
    // A member of one of our groups who is no friend, or anyone else: no key and no groups of theirs are kept.
    const QByteArray presencePacket = QByteArray::fromHex("BE0201019F033743FF83E9574563245FE61FAC74");
    const QByteArray wakePacket = QByteArray::fromHex("BE0301019F033743FF83E9574563245FE61FAC74");
    FriendKept kept;
    QVERIFY(!take(keyPacket, false, &kept));
    QVERIFY(!take(presencePacket, false, &kept));
    QVERIFY(!take(wakePacket, false, &kept));
    QVERIFY(kept.key.isEmpty());
    QVERIFY(kept.presence.isEmpty());
    QVERIFY(kept.groupWake.isEmpty());
    // Nor does what a friend's phone gave change when someone else sends other bytes in its place.
    FriendKept friends{key, {presence}, {presence}};
    QByteArray otherKey = keyPacket;
    otherKey[3] = static_cast<char>(otherKey.at(3) ^ 1);
    QVERIFY(!take(otherKey, false, &friends));
    QVERIFY(!take(QByteArray::fromHex("BE020100"), false, &friends));
    QVERIFY(!take(QByteArray::fromHex("BE030100"), false, &friends));
    QCOMPARE(friends.key, key);
    QCOMPARE(friends.presence, QVector<QByteArray>{presence});
    QCOMPARE(friends.groupWake, QVector<QByteArray>{presence});
}

void TestAirPushPreview::aFriendsPacketReplacesWhatTheirPhoneGaveBefore()
{
    FriendKept kept;
    QVERIFY(take(keyPacket, true, &kept));
    QCOMPARE(kept.key, key);
    // The same key again, as their phone sends it each time it comes online, changes nothing.
    QVERIFY(!take(keyPacket, true, &kept));
    QVERIFY(take(QByteArray::fromHex("BE0301019F033743FF83E9574563245FE61FAC74"), true, &kept));
    QCOMPARE(kept.groupWake, QVector<QByteArray>{presence});
    QVERIFY(take(QByteArray::fromHex("BE030100"), true, &kept));
    QVERIFY(kept.groupWake.isEmpty());
    QVERIFY(take(QByteArray::fromHex("BE0201019F033743FF83E9574563245FE61FAC74"), true, &kept));
    QCOMPARE(kept.presence, QVector<QByteArray>{presence});
    // Malformed, or of a subtype it does not know: nothing.
    QVERIFY(!take(keyPacket.left(20), true, &kept));
    QVERIFY(!take(QByteArray::fromHex("BE0401"), true, &kept));
    QVERIFY(!take(QByteArray::fromHex("BE"), true, &kept));
    QVERIFY(!take(keyPacket, true, nullptr));
    QCOMPARE(kept.key, key);
}

void TestAirPushPreview::onlyTheOneClaimantOfAHashIsWoken()
{
    const QByteArray other(16, '\x01');
    QCOMPARE(onlyClaimant({{QStringLiteral("A"), {presence}}, {QStringLiteral("B"), {other}}}, presence),
             QStringLiteral("A"));
    QVERIFY(onlyClaimant({{QStringLiteral("A"), {presence}}, {QStringLiteral("B"), {other, presence}}}, presence)
                .isEmpty());
    QVERIFY(onlyClaimant({{QStringLiteral("A"), {other}}}, presence).isEmpty());
    QVERIFY(onlyClaimant({{QStringLiteral("A"), {presence}}}, QByteArray()).isEmpty());
}

void TestAirPushPreview::aGroupMessageWakesEachAwayContactWhoAloneClaimsAMemberAway()
{
    // The member of the contract's case, peerKey, is A's; two more of A's, one claimed by B and C both (a replay),
    // one connected now, one whose contact cannot be woken.
    const auto memberKey = [](char c) { return QByteArray(32, c); };
    const QByteArray mine2 = memberKey('\x02');
    const QByteArray replayed = memberKey('\x03');
    const QByteArray connected = memberKey('\x04');
    const QByteArray asleep = memberKey('\x05');
    const QVector<Claims> sets{
        {QStringLiteral("A"), {presence, presenceHash(chatId, mine2)}},
        {QStringLiteral("B"), {presenceHash(chatId, replayed)}},
        {QStringLiteral("C"), {presenceHash(chatId, replayed), presenceHash(chatId, connected)}},
        {QStringLiteral("D"), {presenceHash(chatId, asleep)}},
    };
    const QVector<GroupWakeTarget> targets = groupWakeTargets(
        chatId, {peerKey, mine2, replayed, connected, asleep}, sets,
        [&connected](const QByteArray& member) { return member == connected; },
        [](const QString& who) { return who != QStringLiteral("D"); });
    QCOMPARE(targets.size(), 1);
    QCOMPARE(targets.first().contact, QStringLiteral("A"));
    QCOMPARE(targets.first().member, mine2);
}

QTEST_GUILESS_MAIN(TestAirPushPreview)
#include "airpushpreview_test.moc"
