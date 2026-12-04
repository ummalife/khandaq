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

#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"

#include <QtTest/QtTest>

#include <initializer_list>

using namespace Air;

namespace {
// The vectors of khandaq-android-trifa MessagePacketFormatTest.java, which builds the packets.
const QByteArray anchorHash =
    QByteArray::fromHex("00112233445566778899AABBCCDDEEFF0123456789ABCDEFFEDCBA9876543210");
const QByteArray authorKey =
    QByteArray::fromHex("A1A2A3A4A5A6A7A8A9AAABACADAEAFB0B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0");
const QByteArray wireMessageId = QByteArray::fromHex("0A0B0C0D");
/** 1700000000 seconds, 0x6553F100. */
constexpr quint32 stamp = 1700000000;
const QByteArray stampBytes = QByteArray::fromHex("6553F100");
const QByteArray ngcHeader = QByteArray::fromHex("667788113435");
const QByteArray kq = QByteArray("KQ\x01", 3);

QByteArray bytes(std::initializer_list<int> values)
{
    QByteArray out;
    for (const int value : values) {
        out.append(static_cast<char>(value));
    }
    return out;
}

QByteArray friendHead(int id)
{
    return bytes({id}) + kq;
}

QByteArray groupHead(int id)
{
    return ngcHeader + bytes({1, id});
}

QByteArray utf8(const QString& text)
{
    return text.toUtf8();
}

MessageEffect readPacket(const QByteArray& packet, bool group)
{
    MessageEffect effect;
    const bool ok = group ? readGroupPacket(packet, &effect) : readFriendPacket(packet, &effect);
    if (!ok) {
        // A sign that nothing was read: no packet makes an edit without words.
        effect.kind = MessageEffect::Kind::Edit;
        effect.text.clear();
        effect.anchorId.clear();
    }
    return effect;
}

bool accepted(const QByteArray& packet, bool group)
{
    MessageEffect effect;
    return group ? readGroupPacket(packet, &effect) : readFriendPacket(packet, &effect);
}

bool routedAsFriendMark(const QByteArray& packet)
{
    return isFriendMarkPacket(reinterpret_cast<const uint8_t*>(packet.constData()),
                              static_cast<size_t>(packet.size()));
}

bool routedAsGroupMark(const QByteArray& packet)
{
    return isGroupMarkPacket(reinterpret_cast<const uint8_t*>(packet.constData()),
                             static_cast<size_t>(packet.size()));
}
} // namespace

/**
 * The shared minimum (redesign stage 3, item 10): the edits, deletions and reactions Android sends,
 * the lossless packets 186, 187 and 188 between two people and the NGC custom packets 0x41, 0x42
 * and 0x43 in a group, read from the exact bytes HelperMessageEdit, HelperMessageDelete and
 * HelperMessageReaction build (MessagePacketFormatTest). A packet of another version, length or
 * kind is dropped, as khandaq-ios AirPacketTests checks. Then the marks they leave on an entry.
 */
class TestAirMessageMarks : public QObject
{
    Q_OBJECT
private slots:
    void friendEdit186IsIdMagicVersionHashTimeAndTheNewText();
    void friendEditTakesOneTo1300BytesOfWords();
    void friendDelete187IsFortyBytesForATextAndFortyOneForAFile();
    void friendReaction188CarriesAnchorTimeActionAndTheEmoji();
    void aFriendPacketOfAnotherShapeIsDropped();
    void groupEdit0x41IsTheNgcHeaderMessageIdTimeAndTheNewText();
    void groupDelete0x42IsSixteenBytesForATextAndFortyFiveForAFile();
    void groupReaction0x43PadsTheMessageIdAndNamesTheAuthor();
    void aGroupPacketOfAnotherShapeIsDropped();
    void theRoutingTakesOnlyTheseSixPackets();
    void seen189MatchesTheSharedVectors();
    void seen189OfAnotherShapeIsDropped();
    void groupIdsAreFourBytesBigEndian();
    void onePersonHasOneReaction();
    void reactionsAreCapped();
    void theReactionsReadAsEmojiWithTheirCounts();
    void theLatestEditWins();
    void entriesAreKeptUnderTheirConversation();
    void theQuickReactionsAreTheSevenOfThePhones();
    void ourReaction188IsWhatTheDemoContactSends();
    void ourReaction0x43PadsTheIdAndNamesTheAuthor();
    void aReactionTheOthersWouldDropIsNotBuilt();
    void aFileReactionFromIosNamesNoAuthor();
    void ourReactionIsKeptUnderOwn();
    void ourEdit186IsWhatHelperMessageEditBuilds();
    void ourEdit0x41IsWhatHelperMessageEditBuilds();
    void fileReplies191And0x45MatchTheSharedVectors();
    void aFileReplyOfAnotherShapeIsDropped();
    void fileRepliesGoTheirOwnWay();
    void fileRepliesWaitTwoMinutesSixtyFourAtMost();
    void aFileReplyHeadEndsExactlyWithItsFooter();
    void theReplyOfAFileStaysAfterARestart();
    void aCancelledSendStaysAsLongAsTheHistory();
    void anEditThatWaitsForTheContactStaysAfterARestart();
    void anEditThatWaitsForTheGroupStaysAfterARestart();
    void anEditGoesAgainAboutHalfAMinuteLater();
    void whoConfirmedOurTextStaysAfterARestart();
    void aGroupReactionNoNewerThanTheNewestChangesNothingAfterARestartToo();
    void ourReactionsOnAMessageGoWithTimesThatGrow();
    void hideEmojiOfLivingBeingsTakesTheFacesOutOfTheQuickReactions();
};

void TestAirMessageMarks::friendEdit186IsIdMagicVersionHashTimeAndTheNewText()
{
    const QString text = QStringLiteral("Hi é");
    const MessageEffect edit =
        readPacket(friendHead(186) + anchorHash + stampBytes + utf8(text), false);
    QCOMPARE(edit.kind, MessageEffect::Kind::Edit);
    QCOMPARE(edit.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(edit.anchorId, anchorHash);
    QCOMPARE(edit.time, stamp);
    QCOMPARE(edit.text, text);
    QVERIFY(edit.author.isEmpty());
}

void TestAirMessageMarks::friendEditTakesOneTo1300BytesOfWords()
{
    const QByteArray longest(1300, 'a');
    const QByteArray packet = friendHead(186) + anchorHash + stampBytes + longest;
    QCOMPARE(packet.size(), 40 + 1300);
    QCOMPARE(readPacket(packet, false).text.size(), 1300);
    QVERIFY(!accepted(packet + "a", false));
    // No words, or only spaces, is no edit.
    QVERIFY(!accepted(friendHead(186) + anchorHash + stampBytes, false));
    QVERIFY(!accepted(friendHead(186) + anchorHash + stampBytes + "  ", false));
    // Cyrillic letters take two bytes each.
    QCOMPARE(readPacket(friendHead(186) + anchorHash + stampBytes + utf8(QStringLiteral("Исправил")), false)
                 .text,
             QStringLiteral("Исправил"));
}

void TestAirMessageMarks::friendDelete187IsFortyBytesForATextAndFortyOneForAFile()
{
    const QByteArray text = friendHead(187) + anchorHash + stampBytes;
    QCOMPARE(text.size(), 40);
    const MessageEffect textDelete = readPacket(text, false);
    QCOMPARE(textDelete.kind, MessageEffect::Kind::Delete);
    QCOMPARE(textDelete.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(textDelete.anchorId, anchorHash);
    QCOMPARE(textDelete.time, stamp);

    // A file is anchored on its Tox file id, after the anchor type 2.
    const QByteArray file = friendHead(187) + bytes({2}) + anchorHash + stampBytes;
    QCOMPARE(file.size(), 41);
    const MessageEffect fileDelete = readPacket(file, false);
    QCOMPARE(fileDelete.kind, MessageEffect::Kind::Delete);
    QCOMPARE(fileDelete.anchor, MessageEffect::Anchor::File);
    QCOMPARE(fileDelete.anchorId, anchorHash);
    QCOMPARE(fileDelete.time, stamp);

    // The time is four bytes, big-endian.
    QCOMPARE(readPacket(friendHead(187) + anchorHash + bytes({1, 2, 3, 4}), false).time,
             quint32{0x01020304});
}

void TestAirMessageMarks::friendReaction188CarriesAnchorTimeActionAndTheEmoji()
{
    const QString heart = QStringLiteral("❤️");
    const QByteArray emoji = utf8(heart);
    const QByteArray add =
        friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({1, emoji.size()}) + emoji;
    QCOMPARE(add.size(), 43 + emoji.size());
    const MessageEffect reaction = readPacket(add, false);
    QCOMPARE(reaction.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(reaction.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(reaction.anchorId, anchorHash);
    QCOMPARE(reaction.time, stamp);
    QCOMPARE(reaction.emoji, heart);
    QVERIFY(reaction.add);

    // Taking one's own reaction back: action 0, and the emoji only informs.
    const QByteArray removal =
        friendHead(188) + bytes({2}) + anchorHash + stampBytes + bytes({0, 1, '*'});
    QCOMPARE(removal.size(), 44);
    const MessageEffect taken = readPacket(removal, false);
    QCOMPARE(taken.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(taken.anchor, MessageEffect::Anchor::File);
    QVERIFY(!taken.add);

    // One to sixteen bytes of emoji.
    const QByteArray sixteen(16, 'a');
    QVERIFY(accepted(friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({1, 16}) + sixteen,
                     false));
    QVERIFY(!accepted(friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({1, 17})
                          + sixteen + "a",
                      false));
}

void TestAirMessageMarks::aFriendPacketOfAnotherShapeIsDropped()
{
    // Another version.
    QVERIFY(!accepted(bytes({186, 'K', 'Q', 2}) + anchorHash + bytes({0, 0, 0, 1, 'x'}), false));
    // A delete of 39 bytes, or of 41 that names no file.
    QVERIFY(!accepted(friendHead(187) + anchorHash + bytes({0, 0, 1}), false));
    QVERIFY(!accepted(friendHead(187) + bytes({1}) + anchorHash + stampBytes, false));
    QVERIFY(!accepted(friendHead(187) + anchorHash + stampBytes + bytes({0, 0}), false));
    // An anchor of an unknown kind, an emoji of no bytes, a length that does not match.
    QVERIFY(!accepted(friendHead(188) + bytes({3}) + anchorHash + stampBytes + bytes({1, 1, 'A'}),
                      false));
    QVERIFY(!accepted(friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({1, 0, 'A'}),
                      false));
    QVERIFY(!accepted(friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({1, 4, 'A'}),
                      false));
    // An action that is neither add nor remove.
    QVERIFY(!accepted(friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({2, 1, 'A'}),
                      false));
    // An added emoji that would turn the line around it, or break it.
    QVERIFY(!accepted(friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({1, 3})
                          + utf8(QString(QChar(0x202E))),
                      false));
    QVERIFY(!accepted(friendHead(188) + bytes({1}) + anchorHash + stampBytes + bytes({1, 1, '\n'}),
                      false));
    // Other ids, a foreign mark, and too short to hold anything.
    QVERIFY(!accepted(friendHead(185) + anchorHash + stampBytes + "x", false));
    QVERIFY(!accepted(bytes({186, 'K', 'R', 1}) + anchorHash + stampBytes + "x", false));
    QVERIFY(!accepted(friendHead(186), false));
    QVERIFY(!accepted(QByteArray(), false));
}

void TestAirMessageMarks::groupEdit0x41IsTheNgcHeaderMessageIdTimeAndTheNewText()
{
    const MessageEffect edit = readPacket(groupHead(0x41) + wireMessageId + stampBytes + "ok", true);
    QCOMPARE(edit.kind, MessageEffect::Kind::Edit);
    QCOMPARE(edit.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(edit.anchorId, wireMessageId);
    QCOMPARE(edit.time, stamp);
    QCOMPARE(edit.text, QStringLiteral("ok"));

    const QByteArray longest = groupHead(0x41) + wireMessageId + stampBytes + QByteArray(1300, 'a');
    QCOMPARE(longest.size(), 16 + 1300);
    QVERIFY(accepted(longest, true));
    QVERIFY(!accepted(longest + "a", true));
    QVERIFY(!accepted(groupHead(0x41) + wireMessageId + stampBytes, true));
}

void TestAirMessageMarks::groupDelete0x42IsSixteenBytesForATextAndFortyFiveForAFile()
{
    const QByteArray text = groupHead(0x42) + wireMessageId + stampBytes;
    QCOMPARE(text.size(), 16);
    const MessageEffect textDelete = readPacket(text, true);
    QCOMPARE(textDelete.kind, MessageEffect::Kind::Delete);
    QCOMPARE(textDelete.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(textDelete.anchorId, wireMessageId);
    QCOMPARE(textDelete.time, stamp);

    const QByteArray file = groupHead(0x42) + bytes({2}) + anchorHash + stampBytes;
    QCOMPARE(file.size(), 45);
    const MessageEffect fileDelete = readPacket(file, true);
    QCOMPARE(fileDelete.kind, MessageEffect::Kind::Delete);
    QCOMPARE(fileDelete.anchor, MessageEffect::Anchor::File);
    QCOMPARE(fileDelete.anchorId, anchorHash);
    QCOMPARE(fileDelete.time, stamp);
}

void TestAirMessageMarks::groupReaction0x43PadsTheMessageIdAndNamesTheAuthor()
{
    const QByteArray emoji = utf8(QStringLiteral("👍"));
    QByteArray padded = wireMessageId;
    padded.append(QByteArray(28, '\0'));
    const QByteArray add = groupHead(0x43) + bytes({1}) + padded + authorKey + stampBytes
                           + bytes({1, emoji.size()}) + emoji;
    QCOMPARE(add.size(), 79 + emoji.size());
    const MessageEffect reaction = readPacket(add, true);
    QCOMPARE(reaction.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(reaction.anchor, MessageEffect::Anchor::Text);
    // The message id, without the zeros that pad it to the field.
    QCOMPARE(reaction.anchorId, wireMessageId);
    QCOMPARE(reaction.author, authorKey);
    QCOMPARE(reaction.time, stamp);
    QCOMPARE(reaction.emoji, QStringLiteral("👍"));
    QVERIFY(reaction.add);

    // A file is anchored on its whole 32-byte id; the action stands at byte 77.
    const QByteArray file =
        groupHead(0x43) + bytes({2}) + anchorHash + authorKey + stampBytes + bytes({0, 1, '*'});
    QCOMPARE(file.size(), 80);
    QCOMPARE(file.at(77), '\0');
    const MessageEffect taken = readPacket(file, true);
    QCOMPARE(taken.anchor, MessageEffect::Anchor::File);
    QCOMPARE(taken.anchorId, anchorHash);
    QCOMPARE(taken.author, authorKey);
    QVERIFY(!taken.add);
}

void TestAirMessageMarks::aGroupPacketOfAnotherShapeIsDropped()
{
    const QByteArray edit =
        groupHead(0x41) + wireMessageId + stampBytes + utf8(QStringLiteral("Исправил"));
    QVERIFY(accepted(edit, true));
    // Fifteen bytes, a foreign magic, another version.
    QVERIFY(!accepted(edit.left(15), true));
    QByteArray foreign = edit;
    foreign[0] = 0x67;
    QVERIFY(!accepted(foreign, true));
    QByteArray version = edit;
    version[6] = 2;
    QVERIFY(!accepted(version, true));
    // A delete of 20 bytes, and one whose file anchor is not marked as a file.
    QVERIFY(!accepted(groupHead(0x42) + wireMessageId + stampBytes + bytes({0, 0, 0, 0}), true));
    QVERIFY(!accepted(groupHead(0x42) + bytes({1}) + anchorHash + stampBytes, true));
    // A reaction cut short, of another id, or on an anchor of an unknown kind.
    const QByteArray emoji = utf8(QStringLiteral("👍"));
    const QByteArray reaction = groupHead(0x43) + bytes({1}) + anchorHash + authorKey + stampBytes
                                + bytes({1, emoji.size()}) + emoji;
    QVERIFY(accepted(reaction, true));
    QVERIFY(!accepted(reaction.left(79), true));
    QByteArray otherId = reaction;
    otherId[7] = 0x44;
    QVERIFY(!accepted(otherId, true));
    QByteArray unknownAnchor = reaction;
    unknownAnchor[8] = 3;
    QVERIFY(!accepted(unknownAnchor, true));
    // Id 0 is what Android keeps for a message still on its way: it names nothing.
    QVERIFY(!accepted(groupHead(0x41) + bytes({0, 0, 0, 0}) + stampBytes + "ok", true));
    QVERIFY(!accepted(groupHead(0x42) + bytes({0, 0, 0, 0}) + stampBytes, true));
}

void TestAirMessageMarks::theRoutingTakesOnlyTheseSixPackets()
{
    for (const int id : {186, 187, 188}) {
        QVERIFY(routedAsFriendMark(friendHead(id)));
    }
    // toxext (172), the group invitation (184) and the packets after them go their own way.
    for (const int id : {172, 184, 185, 189}) {
        QVERIFY(!routedAsFriendMark(friendHead(id)));
    }
    QVERIFY(!routedAsFriendMark(QByteArray()));

    for (const int id : {0x41, 0x42, 0x43}) {
        QVERIFY(routedAsGroupMark(groupHead(id)));
    }
    // The NGC file packets share the magic with other ids; a header cut short is nothing.
    for (const int id : {0x11, 0x40, 0x44}) {
        QVERIFY(!routedAsGroupMark(groupHead(id)));
    }
    QVERIFY(!routedAsGroupMark(groupHead(0x41).left(7)));
    QByteArray otherVersion = groupHead(0x41);
    otherVersion[6] = 2;
    QVERIFY(!routedAsGroupMark(otherVersion));
}

void TestAirMessageMarks::seen189MatchesTheSharedVectors()
{
    // KHANDAQ (0.2.57): the test vectors of the read receipts protocol, which Android and iOS
    // build and read byte for byte too.
    QByteArray countingId;
    for (int i = 0; i < 32; ++i) {
        countingId.append(static_cast<char>(i));
    }
    const QByteArray textVector = QByteArray::fromHex(
        "BD4B510101000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F6553F100");
    const QByteArray fileVector = QByteArray::fromHex(
        "BD4B510102FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF00000000");
    QCOMPARE(textVector.size(), 41);
    QCOMPARE(fileVector.size(), 41);

    SeenReceipt text;
    text.anchor = MessageEffect::Anchor::Text;
    text.anchorId = countingId;
    text.time = 0x6553F100;
    QCOMPARE(seenPacket(text), textVector);

    SeenReceipt file;
    file.anchor = MessageEffect::Anchor::File;
    file.anchorId = QByteArray(32, '\xFF');
    file.time = 0;
    QCOMPARE(seenPacket(file), fileVector);

    SeenReceipt read;
    QVERIFY(readSeenPacket(textVector, &read));
    QCOMPARE(read.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(read.anchorId, countingId);
    QCOMPARE(read.time, quint32{0x6553F100});
    QVERIFY(readSeenPacket(fileVector, &read));
    QCOMPARE(read.anchor, MessageEffect::Anchor::File);
    QCOMPARE(read.anchorId, QByteArray(32, '\xFF'));
    QCOMPARE(read.time, quint32{0});

    // An id of another size makes no packet.
    text.anchorId = countingId.left(31);
    QVERIFY(seenPacket(text).isEmpty());

    // The receipt goes its own way, not as an edit, deletion or reaction.
    const auto data = reinterpret_cast<const uint8_t*>(textVector.constData());
    QVERIFY(isSeenPacket(data, static_cast<size_t>(textVector.size())));
    QVERIFY(!routedAsFriendMark(textVector));
    QVERIFY(!isSeenPacket(data, 0));
}

void TestAirMessageMarks::seen189OfAnotherShapeIsDropped()
{
    const QByteArray good = QByteArray::fromHex(
        "BD4B510101000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F6553F100");
    SeenReceipt read;
    read.anchorId = QByteArrayLiteral("untouched");
    QVERIFY(readSeenPacket(good, &read));

    const auto rejected = [](const QByteArray& packet) {
        SeenReceipt receipt;
        receipt.anchorId = QByteArrayLiteral("untouched");
        const bool ok = readSeenPacket(packet, &receipt);
        return !ok && receipt.anchorId == QByteArrayLiteral("untouched");
    };
    // Length: one byte short, one byte more, nothing.
    QVERIFY(rejected(good.left(40)));
    QVERIFY(rejected(good + bytes({0})));
    QVERIFY(rejected(QByteArray()));
    // The file vector as v1 of the SPEC misprinted it, with an id of 28 bytes: 37 bytes in all. It
    // still takes the way of a receipt, never toxext's, and is dropped there.
    const QByteArray misprinted =
        QByteArray::fromHex("BD4B510102") + QByteArray(28, '\xFF') + QByteArray(4, '\0');
    QCOMPARE(misprinted.size(), 37);
    QVERIFY(rejected(misprinted));
    QVERIFY(isSeenPacket(reinterpret_cast<const uint8_t*>(misprinted.constData()),
                         static_cast<size_t>(misprinted.size())));
    // Id and magic.
    for (const int at : {0, 1, 2}) {
        QByteArray other = good;
        other[at] = static_cast<char>(other.at(at) ^ 0x01);
        QVERIFY(rejected(other));
    }
    // Version.
    for (const int version : {0, 2, 255}) {
        QByteArray other = good;
        other[3] = static_cast<char>(version);
        QVERIFY(rejected(other));
    }
    // Anchor type.
    for (const int type : {0, 3, 255}) {
        QByteArray other = good;
        other[4] = static_cast<char>(type);
        QVERIFY(rejected(other));
    }
}

void TestAirMessageMarks::groupIdsAreFourBytesBigEndian()
{
    QCOMPARE(groupWireId(0x0A0B0C0D), wireMessageId);
    QCOMPARE(groupWireId(0xDEADBEEF), QByteArray::fromHex("DEADBEEF"));
    QCOMPARE(groupWireId(1), QByteArray::fromHex("00000001"));
}

void TestAirMessageMarks::onePersonHasOneReaction()
{
    EntryMarks marks;
    QVERIFY(marks.react(QStringLiteral("amina"), QStringLiteral("👍"), true));
    QVERIFY(!marks.react(QStringLiteral("amina"), QStringLiteral("👍"), true));
    QVERIFY(marks.react(QStringLiteral("yusuf"), QStringLiteral("👍"), true));
    QCOMPARE(marks.reactions.size(), 1);
    QCOMPARE(marks.reactions.first().actors,
             (QStringList{QStringLiteral("amina"), QStringLiteral("yusuf")}));

    // A new one takes the place of the old.
    QVERIFY(marks.react(QStringLiteral("amina"), QStringLiteral("❤️"), true));
    QCOMPARE(marks.reactions.size(), 2);
    QCOMPARE(marks.reactions.at(0).actors, QStringList{QStringLiteral("yusuf")});
    QCOMPARE(marks.reactions.at(1).emoji, QStringLiteral("❤️"));

    // A removal takes it back, whatever emoji it names; nothing to take back changes nothing.
    QVERIFY(marks.react(QStringLiteral("amina"), QStringLiteral("*"), false));
    QVERIFY(!marks.react(QStringLiteral("amina"), QStringLiteral("*"), false));
    QVERIFY(marks.react(QStringLiteral("yusuf"), QStringLiteral("*"), false));
    QVERIFY(marks.isEmpty());
}

void TestAirMessageMarks::reactionsAreCapped()
{
    EntryMarks marks;
    for (int i = 0; i < EntryMarks::maxEmoji + 3; ++i) {
        marks.react(QStringLiteral("actor%1").arg(i), QString(QChar(0x41 + i)), true);
    }
    QCOMPARE(marks.reactions.size(), EntryMarks::maxEmoji);

    EntryMarks crowd;
    for (int i = 0; i < EntryMarks::maxActors + 5; ++i) {
        crowd.react(QStringLiteral("actor%1").arg(i), QStringLiteral("👍"), true);
    }
    QCOMPARE(crowd.reactions.first().actors.size(), EntryMarks::maxActors);
}

void TestAirMessageMarks::theReactionsReadAsEmojiWithTheirCounts()
{
    EntryMarks marks;
    QCOMPARE(marks.reactionsText(), QString());
    marks.react(QStringLiteral("amina"), QStringLiteral("❤️"), true);
    marks.react(QStringLiteral("yusuf"), QStringLiteral("❤️"), true);
    marks.react(QStringLiteral("omar"), QStringLiteral("👍"), true);
    QCOMPARE(marks.reactionsText(), QStringLiteral("❤️ 2  👍"));
}

void TestAirMessageMarks::theLatestEditWins()
{
    EntryMarks marks;
    // A message never edited takes any edit.
    QVERIFY(marks.acceptsEdit(0, QStringLiteral("new"), QStringLiteral("old")));
    marks.edited = true;
    marks.editedAt = 100;
    // An older edit, or the same one again, changes nothing; a newer one does.
    QVERIFY(!marks.acceptsEdit(99, QStringLiteral("older"), QStringLiteral("shown")));
    QVERIFY(!marks.acceptsEdit(100, QStringLiteral("shown"), QStringLiteral("shown")));
    QVERIFY(marks.acceptsEdit(100, QStringLiteral("other"), QStringLiteral("shown")));
    QVERIFY(marks.acceptsEdit(101, QStringLiteral("shown"), QStringLiteral("shown")));
}

void TestAirMessageMarks::entriesAreKeptUnderTheirConversation()
{
    const QString chat =
        QStringLiteral("56A1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString other =
        QStringLiteral("0000ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString sender =
        QStringLiteral("A1A2A3A4A5A6A7A8A9AAABACADAEAFB0B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0");
    const QString text = textEntryKey(chat, sender, 1700000000123);
    const QString file = fileEntryKey(chat, anchorHash);

    // Under a hash of the conversation, never its key or the author's.
    QVERIFY(text.startsWith(entryKeyPrefix(chat)));
    QVERIFY(file.startsWith(entryKeyPrefix(chat)));
    QVERIFY(!textEntryKey(other, sender, 1700000000123).startsWith(entryKeyPrefix(chat)));
    QVERIFY(!text.contains(sender, Qt::CaseInsensitive) && !text.contains(chat, Qt::CaseInsensitive));
    QCOMPARE(text.size(), 65);
    QCOMPARE(file.size(), 65);

    // The same entry gives the same key, whatever the case of the keys; another gives another.
    QCOMPARE(textEntryKey(chat.toLower(), sender.toLower(), 1700000000123), text);
    QVERIFY(textEntryKey(chat, sender, 1700000000124) != text);
    QVERIFY(fileEntryKey(chat, authorKey) != file);
    QVERIFY(text != file);
}

/**
 * KHANDAQ (task 19C, SET-03): with Hide emoji of living beings on, the quick reactions lose the
 * faces and keep the heart, the hands and the fire, in their order, as on the phones.
 */
void TestAirMessageMarks::hideEmojiOfLivingBeingsTakesTheFacesOutOfTheQuickReactions()
{
    QCOMPARE(quickReactions(false), quickReactions());
    const QStringList all = quickReactions();
    const QStringList kept = quickReactions(true);
    QCOMPARE(kept, (QStringList{all.at(0), all.at(1), all.at(2), all.at(6)}));
    for (int i = 3; i <= 5; ++i) {
        QVERIFY(isLivingQuickReaction(all.at(i)));
    }
    QVERIFY(!isLivingQuickReaction(all.at(0)));
    QVERIFY(!isLivingQuickReaction(all.at(1)));
}

void TestAirMessageMarks::theQuickReactionsAreTheSevenOfThePhones()
{
    const QStringList quick = quickReactions();
    QCOMPARE(quick.size(), 7);
    // The heart keeps its variation selector.
    QCOMPARE(utf8(quick.at(0)), QByteArray::fromHex("E29DA4EFB88F"));
    QCOMPARE(utf8(quick.at(1)), QByteArray::fromHex("F09F918D"));
    QCOMPARE(utf8(quick.at(2)), QByteArray::fromHex("F09F918E"));
    QCOMPARE(utf8(quick.at(3)), QByteArray::fromHex("F09F9882"));
    QCOMPARE(utf8(quick.at(4)), QByteArray::fromHex("F09F98AE"));
    QCOMPARE(utf8(quick.at(5)), QByteArray::fromHex("F09F98A2"));
    QCOMPARE(utf8(quick.at(6)), QByteArray::fromHex("F09F94A5"));
    // Each one goes, and comes back as it went.
    using Anchor = MessageEffect::Anchor;
    for (const QString& emoji : quick) {
        const QByteArray friendPacket =
            friendReactionPacket(Anchor::Text, anchorHash, stamp, emoji, true);
        const MessageEffect sent = readPacket(friendPacket, false);
        QCOMPARE(sent.kind, MessageEffect::Kind::Reaction);
        QCOMPARE(sent.emoji, emoji);
        const QByteArray groupPacket =
            groupReactionPacket(Anchor::Text, wireMessageId, authorKey, stamp, emoji, true);
        const MessageEffect inGroup = readPacket(groupPacket, true);
        QCOMPARE(inGroup.kind, MessageEffect::Kind::Reaction);
        QCOMPARE(inGroup.emoji, emoji);
    }
}

void TestAirMessageMarks::ourReaction188IsWhatTheDemoContactSends()
{
    // infra/demo-contact/khandaq_demo.c send_reaction: 188 'K' 'Q' 1, the kind of anchor, its id,
    // the time, the action, the length of the emoji and the emoji.
    const QString heart = quickReactions().at(0);
    const QByteArray emoji = utf8(heart);
    const QByteArray add =
        friendReactionPacket(MessageEffect::Anchor::Text, anchorHash, stamp, heart, true);
    QCOMPARE(add, friendHead(188) + bytes({1}) + anchorHash + stampBytes
                      + bytes({1, emoji.size()}) + emoji);
    QCOMPARE(add.size(), 43 + emoji.size());
    const MessageEffect reaction = readPacket(add, false);
    QCOMPARE(reaction.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(reaction.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(reaction.anchorId, anchorHash);
    QCOMPARE(reaction.time, stamp);
    QCOMPARE(reaction.emoji, heart);
    QVERIFY(reaction.add);

    // Taken back from a file: action 0 and "*", whichever emoji it was.
    const QByteArray removal =
        friendReactionPacket(MessageEffect::Anchor::File, anchorHash, stamp, heart, false);
    QCOMPARE(removal, friendHead(188) + bytes({2}) + anchorHash + stampBytes + bytes({0, 1, '*'}));
    QCOMPARE(friendReactionPacket(MessageEffect::Anchor::File, anchorHash, stamp, QString(), false),
             removal);
    const MessageEffect taken = readPacket(removal, false);
    QCOMPARE(taken.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(taken.anchor, MessageEffect::Anchor::File);
    QVERIFY(!taken.add);
}

void TestAirMessageMarks::ourReaction0x43PadsTheIdAndNamesTheAuthor()
{
    const QString thumb = quickReactions().at(1);
    const QByteArray emoji = utf8(thumb);
    QByteArray padded = wireMessageId;
    padded.append(QByteArray(28, '\0'));
    const QByteArray add = groupReactionPacket(MessageEffect::Anchor::Text, wireMessageId,
                                               authorKey, stamp, thumb, true);
    QCOMPARE(add, groupHead(0x43) + bytes({1}) + padded + authorKey + stampBytes
                      + bytes({1, emoji.size()}) + emoji);
    QCOMPARE(add.size(), 79 + emoji.size());
    const MessageEffect reaction = readPacket(add, true);
    QCOMPARE(reaction.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(reaction.anchorId, wireMessageId);
    QCOMPARE(reaction.author, authorKey);
    QCOMPARE(reaction.time, stamp);
    QCOMPARE(reaction.emoji, thumb);
    QVERIFY(reaction.add);

    const QByteArray file = groupReactionPacket(MessageEffect::Anchor::File, anchorHash, authorKey,
                                                stamp, thumb, false);
    QCOMPARE(file, groupHead(0x43) + bytes({2}) + anchorHash + authorKey + stampBytes
                       + bytes({0, 1, '*'}));
    const MessageEffect taken = readPacket(file, true);
    QCOMPARE(taken.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(taken.anchor, MessageEffect::Anchor::File);
    QCOMPARE(taken.anchorId, anchorHash);
    QCOMPARE(taken.author, authorKey);
    QVERIFY(!taken.add);
}

void TestAirMessageMarks::aReactionTheOthersWouldDropIsNotBuilt()
{
    using Anchor = MessageEffect::Anchor;
    const QString heart = quickReactions().at(0);
    const auto toFriend = [](const QByteArray& id, const QString& emoji) {
        return friendReactionPacket(Anchor::Text, id, stamp, emoji, true);
    };
    // Between two people: a 32-byte id, and 1 to 16 bytes of a readable emoji.
    QVERIFY(toFriend(anchorHash.left(31), heart).isEmpty());
    QVERIFY(toFriend(wireMessageId, heart).isEmpty());
    QVERIFY(toFriend(anchorHash, QString()).isEmpty());
    QVERIFY(toFriend(anchorHash, QString(17, QLatin1Char('a'))).isEmpty());
    QVERIFY(toFriend(anchorHash, QStringLiteral("a\nb")).isEmpty());
    QVERIFY(!toFriend(anchorHash, QString(16, QLatin1Char('a'))).isEmpty());
    // In a group: a text by its 4-byte id but 0, a file by its 32-byte one, and an author.
    const auto toGroup = [](Anchor anchor, const QByteArray& id, const QByteArray& author,
                            const QString& emoji) {
        return groupReactionPacket(anchor, id, author, stamp, emoji, true);
    };
    QVERIFY(toGroup(Anchor::Text, anchorHash, authorKey, heart).isEmpty());
    QVERIFY(toGroup(Anchor::Text, QByteArray(4, '\0'), authorKey, heart).isEmpty());
    QVERIFY(toGroup(Anchor::File, wireMessageId, authorKey, heart).isEmpty());
    QVERIFY(toGroup(Anchor::Text, wireMessageId, authorKey.left(31), heart).isEmpty());
    QVERIFY(toGroup(Anchor::Text, wireMessageId, QByteArray(32, '\0'), heart).isEmpty());
    QVERIFY(toGroup(Anchor::Text, wireMessageId, authorKey, QString()).isEmpty());
    QVERIFY(!toGroup(Anchor::Text, wireMessageId, authorKey, heart).isEmpty());
}

void TestAirMessageMarks::aFileReactionFromIosNamesNoAuthor()
{
    // iOS puts 32 zero bytes where the author of a file goes (OCTSubmanagerGroupsImpl): the
    // reaction is taken, by the file's id alone.
    const QByteArray emoji = utf8(quickReactions().at(1));
    const QByteArray zeros(32, '\0');
    const MessageEffect file = readPacket(groupHead(0x43) + bytes({2}) + anchorHash + zeros
                                              + stampBytes + bytes({1, emoji.size()}) + emoji,
                                          true);
    QCOMPARE(file.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(file.anchor, MessageEffect::Anchor::File);
    QCOMPARE(file.anchorId, anchorHash);
    QVERIFY(file.author.isEmpty());
    QVERIFY(file.add);

    // A text is told apart by whose it is: its zeros stay, and match no message.
    QByteArray padded = wireMessageId;
    padded.append(QByteArray(28, '\0'));
    const MessageEffect text = readPacket(groupHead(0x43) + bytes({1}) + padded + zeros + stampBytes
                                              + bytes({1, emoji.size()}) + emoji,
                                          true);
    QCOMPARE(text.kind, MessageEffect::Kind::Reaction);
    QCOMPARE(text.author, zeros);
}

void TestAirMessageMarks::ourReactionIsKeptUnderOwn()
{
    const QString own = ownReactionActor();
    QCOMPARE(own, QStringLiteral("-OWN-"));
    // No hashed key of a person (LocalStore::hashedKey) gives it.
    QVERIFY(!QRegularExpression(QStringLiteral("^[0-9a-f]*$")).match(own).hasMatch());
    const QString heart = quickReactions().at(0);
    const QString fire = quickReactions().at(6);
    EntryMarks marks;
    QVERIFY(marks.emojiOf(own).isEmpty());
    QVERIFY(marks.react(QStringLiteral("abc"), heart, true));
    QVERIFY(marks.emojiOf(own).isEmpty());
    QCOMPARE(marks.emojiOf(QStringLiteral("abc")), heart);
    QVERIFY(marks.react(own, fire, true));
    QCOMPARE(marks.emojiOf(own), fire);
    // Another emoji takes the place of ours; the person's stays.
    QVERIFY(marks.react(own, heart, true));
    QCOMPARE(marks.emojiOf(own), heart);
    QCOMPARE(marks.emojiOf(QStringLiteral("abc")), heart);
    QVERIFY(marks.react(own, heart, false));
    QVERIFY(marks.emojiOf(own).isEmpty());
}

/**
 * KHANDAQ (28.11.2026): our edit between two people is the packet 186 MessagePacketFormatTest
 * expects of HelperMessageEdit.buildFriendEditPacket, and readFriendPacket reads it back.
 */
void TestAirMessageMarks::ourEdit186IsWhatHelperMessageEditBuilds()
{
    const QString text = QStringLiteral("Hi é");
    const QByteArray packet = friendEditPacket(anchorHash, stamp, text);
    QCOMPARE(packet, friendHead(186) + anchorHash + stampBytes + utf8(text));
    const MessageEffect read = readPacket(packet, false);
    QCOMPARE(read.kind, MessageEffect::Kind::Edit);
    QCOMPARE(read.anchor, MessageEffect::Anchor::Text);
    QCOMPARE(read.anchorId, anchorHash);
    QCOMPARE(read.time, stamp);
    QCOMPARE(read.text, text);
    QVERIFY(routedAsFriendMark(packet));

    // One to 1300 bytes of words, the head of a reply among them, and a 32-byte id only.
    const QString longest(editTextLimitBytes, QLatin1Char('a'));
    QCOMPARE(friendEditPacket(anchorHash, stamp, longest).size(), 40 + 1300);
    QVERIFY(friendEditPacket(anchorHash, stamp, longest + QLatin1Char('a')).isEmpty());
    // Two bytes a letter: 651 of them are 1302 bytes.
    QVERIFY(friendEditPacket(anchorHash, stamp, QString(651, QChar(0x0436))).isEmpty());
    QVERIFY(friendEditPacket(anchorHash, stamp, QString()).isEmpty());
    QVERIFY(friendEditPacket(anchorHash, stamp, QStringLiteral(" \n ")).isEmpty());
    QVERIFY(friendEditPacket(anchorHash.left(31), stamp, QStringLiteral("x")).isEmpty());
    QVERIFY(friendEditPacket(QByteArray(), stamp, QStringLiteral("x")).isEmpty());

    // An edit of a reply carries its head as it was, then the new words.
    const QString reply = QStringLiteral("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n"
                                         "[KQ/end]\nAt six then");
    QCOMPARE(readPacket(friendEditPacket(anchorHash, stamp, reply), false).text, reply);
}

void TestAirMessageMarks::ourEdit0x41IsWhatHelperMessageEditBuilds()
{
    const QByteArray packet = groupEditPacket(wireMessageId, stamp, QStringLiteral("ok"));
    QCOMPARE(packet, groupHead(0x41) + wireMessageId + stampBytes + "ok");
    const MessageEffect read = readPacket(packet, true);
    QCOMPARE(read.kind, MessageEffect::Kind::Edit);
    QCOMPARE(read.anchorId, wireMessageId);
    QCOMPARE(read.time, stamp);
    QCOMPARE(read.text, QStringLiteral("ok"));
    QVERIFY(routedAsGroupMark(packet));

    const QString longest(editTextLimitBytes, QLatin1Char('a'));
    QCOMPARE(groupEditPacket(wireMessageId, stamp, longest).size(), 16 + 1300);
    QVERIFY(groupEditPacket(wireMessageId, stamp, longest + QLatin1Char('a')).isEmpty());
    QVERIFY(groupEditPacket(QByteArray::fromHex("0A0B0C"), stamp, QStringLiteral("ok")).isEmpty());
    QVERIFY(groupEditPacket(wireMessageId, stamp, QString()).isEmpty());
    // Id 0 is a message still on its way: nobody would find it.
    QVERIFY(groupEditPacket(QByteArray(4, '\0'), stamp, QStringLiteral("ok")).isEmpty());
}

/**
 * KHANDAQ (28.11.2026): a file sent as a reply, the vectors of SPEC 28.11 (item 2) that iOS and
 * Android build and read too: file id 00..1F, time 1795867200, and the head of the reply.
 */
void TestAirMessageMarks::fileReplies191And0x45MatchTheSharedVectors()
{
    QByteArray countingId;
    for (int i = 0; i < 32; ++i) {
        countingId.append(static_cast<char>(i));
    }
    const QString head =
        QStringLiteral("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]\n");
    QCOMPARE(head.toUtf8().size(), 62);
    const QByteArray friendVector = QByteArray::fromHex(
        "bf4b510102000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b517c"
        "34327c41314232433344347c313739353836373230303030307c416d696e615d0a53656520796f7520617420"
        "666976650a5b4b512f656e645d0a");
    const QByteArray groupVector = QByteArray::fromHex(
        "667788113435014502000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac24"
        "05b4b517c34327c41314232433344347c313739353836373230303030307c416d696e615d0a53656520796f"
        "7520617420666976650a5b4b512f656e645d0a");
    QCOMPARE(friendVector.size(), 103);
    QCOMPARE(groupVector.size(), 107);

    FileReply reply;
    reply.fileId = countingId;
    reply.time = 1795867200;
    reply.head = head;
    QCOMPARE(friendFileReplyPacket(reply), friendVector);
    QCOMPARE(groupFileReplyPacket(reply), groupVector);

    FileReply read;
    QVERIFY(readFriendFileReplyPacket(friendVector, &read));
    QCOMPARE(read.fileId, countingId);
    QCOMPARE(read.time, quint32{1795867200});
    QCOMPARE(read.head, head);
    read = FileReply();
    QVERIFY(readGroupFileReplyPacket(groupVector, &read));
    QCOMPARE(read.fileId, countingId);
    QCOMPARE(read.time, quint32{1795867200});
    QCOMPARE(read.head, head);

    // The Cyrillic vector: a name and a quote of two bytes a letter.
    FileReply cyrillic;
    cyrillic.fileId = countingId;
    cyrillic.time = 1795867200;
    cyrillic.head = QStringLiteral("[KQ|7|0F0E0D0C|1795867260000|Самина]\nНа месте\n[KQ/end]\n");
    QCOMPARE(cyrillic.head.toUtf8().size(), 68);
    const QByteArray cyrillicVector = QByteArray::fromHex(
        "bf4b510102000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b517c"
        "377c30463045304430437c313739353836373236303030307cd0a1d0b0d0bcd0b8d0bdd0b05d0ad09dd0b020"
        "d0bcd0b5d181d182d0b50a5b4b512f656e645d0a");
    QCOMPARE(friendFileReplyPacket(cyrillic), cyrillicVector);
    QVERIFY(readFriendFileReplyPacket(cyrillicVector, &read));
    QCOMPARE(read.head, cyrillic.head);

    // The head is what Air::replyHead writes for the reply.
    ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("A1B2C3D4");
    meta.timeMs = 1795867200000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("See you at five");
    QCOMPARE(replyHead(meta), head);
    QVERIFY(isFileReplyHead(head));
}

void TestAirMessageMarks::aFileReplyOfAnotherShapeIsDropped()
{
    const QByteArray fileId = anchorHash;
    const QByteArray head =
        utf8(QStringLiteral("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]\n"));
    const QByteArray good = bytes({191}) + kq + bytes({2}) + fileId + stampBytes + head;
    const QByteArray goodGroup = groupHead(0x45) + bytes({2}) + fileId + stampBytes + head;
    FileReply read;
    QVERIFY(readFriendFileReplyPacket(good, &read));
    QVERIFY(readGroupFileReplyPacket(goodGroup, &read));

    const auto rejected = [](const QByteArray& packet, bool group) {
        FileReply reply;
        reply.head = QStringLiteral("untouched");
        const bool ok = group ? readGroupFileReplyPacket(packet, &reply)
                              : readFriendFileReplyPacket(packet, &reply);
        return !ok && reply.head == QStringLiteral("untouched");
    };
    for (const bool group : {false, true}) {
        const QByteArray packet = group ? goodGroup : good;
        const int typeAt = group ? 8 : 4;
        // Another version, another anchor type, nothing after the time.
        QByteArray other = packet;
        other[group ? 6 : 3] = 2;
        QVERIFY(rejected(other, group));
        for (const int type : {0, 1, 3}) {
            other = packet;
            other[typeAt] = static_cast<char>(type);
            QVERIFY(rejected(other, group));
        }
        QVERIFY(rejected(packet.left(typeAt + 1 + 32 + 4), group));
        QVERIFY(rejected(packet.left(typeAt + 10), group));
        // A head of more than 1300 bytes.
        QVERIFY(rejected(packet + QByteArray(1300, ' '), group));
        // Words of its own after the head, a head that is no reply, a reply of the older form.
        QVERIFY(rejected(packet + "and words", group));
        QVERIFY(rejected(packet.left(typeAt + 1 + 32 + 4) + "plain words", group));
        QVERIFY(rejected(packet.left(typeAt + 1 + 32 + 4) + "[KQ|42|A1B2C3D4|1795867200000|Amina]\nquote",
                         group));
        QVERIFY(rejected(packet.left(typeAt + 1 + 32 + 4) + "[KQ|m|ABCDEF12:amina][KQ/m]\n", group));
    }
    // KHANDAQ (28.11.2026, review): nor a line break or spaces after the head
    // (aFileReplyHeadEndsExactlyWithItsFooter).
    QVERIFY(rejected(good + "\n ", false));
    QVERIFY(rejected(goodGroup + " ", true));
    // The other packet's id.
    QVERIFY(rejected(groupHead(0x45) + bytes({2}) + fileId + stampBytes + head, false));
    QVERIFY(rejected(good, true));

    // Nothing is built that the others would drop.
    FileReply reply;
    reply.fileId = fileId;
    reply.head = QString::fromUtf8(head);
    QVERIFY(!friendFileReplyPacket(reply).isEmpty());
    reply.fileId = fileId.left(31);
    QVERIFY(friendFileReplyPacket(reply).isEmpty());
    QVERIFY(groupFileReplyPacket(reply).isEmpty());
    reply.fileId = fileId;
    reply.head = QString::fromUtf8(head) + QStringLiteral("words");
    QVERIFY(friendFileReplyPacket(reply).isEmpty());
    reply.head.clear();
    QVERIFY(groupFileReplyPacket(reply).isEmpty());
}

void TestAirMessageMarks::fileRepliesGoTheirOwnWay()
{
    const QByteArray friendPacket = bytes({191}) + kq + bytes({2}) + anchorHash + stampBytes + "x";
    const QByteArray groupPacket = groupHead(0x45) + bytes({2}) + anchorHash + stampBytes + "x";
    const auto data = [](const QByteArray& packet) {
        return reinterpret_cast<const uint8_t*>(packet.constData());
    };
    const auto size = [](const QByteArray& packet) { return static_cast<size_t>(packet.size()); };
    QVERIFY(isFriendFileReplyPacket(data(friendPacket), size(friendPacket)));
    QVERIFY(!routedAsFriendMark(friendPacket));
    QVERIFY(!isSeenPacket(data(friendPacket), size(friendPacket)));
    QVERIFY(!isFriendFileReplyPacket(data(friendPacket), 0));
    QVERIFY(isGroupFileReplyPacket(data(groupPacket), size(groupPacket)));
    QVERIFY(!routedAsGroupMark(groupPacket));
    // The edits, deletions, reactions and files of a group are not file replies.
    for (const int id : {0x11, 0x12, 0x41, 0x42, 0x43, 0x44, 0x46}) {
        const QByteArray other = groupHead(id) + bytes({2}) + anchorHash + stampBytes + "x";
        QVERIFY(!isGroupFileReplyPacket(data(other), size(other)));
    }
    QVERIFY(!isGroupFileReplyPacket(data(groupPacket), 7));
}

void TestAirMessageMarks::fileRepliesWaitTwoMinutesSixtyFourAtMost()
{
    FileReplyWaits waits;
    const QByteArray amina = QByteArray(32, 'a');
    const QByteArray bilal = QByteArray(32, 'b');
    const QString head = QStringLiteral("[KQ|1|AB|2|Amina]\nquote\n[KQ/end]\n");
    waits.keep(amina, anchorHash, head, 1000);
    // Only for that sender and that file.
    QVERIFY(waits.take(bilal, anchorHash, 2000).isEmpty());
    QVERIFY(waits.take(amina, authorKey, 2000).isEmpty());
    QCOMPARE(waits.take(amina, anchorHash, 2000), head);
    // Taken once.
    QVERIFY(waits.take(amina, anchorHash, 2000).isEmpty());

    // Two minutes, and not a moment longer.
    waits.keep(amina, anchorHash, head, 1000);
    QCOMPARE(waits.size(1000 + FileReplyWaits::keepMs - 1), 1);
    QVERIFY(waits.take(amina, anchorHash, 1000 + FileReplyWaits::keepMs).isEmpty());
    // Offered again, the file waits from the newer reply on.
    waits.keep(amina, anchorHash, head, 1000);
    waits.keep(amina, anchorHash, head + QStringLiteral(" "), 50000);
    QCOMPARE(waits.size(50000), 1);
    QCOMPARE(waits.take(amina, anchorHash, 50000 + FileReplyWaits::keepMs - 1),
             head + QStringLiteral(" "));

    // At most 64: the oldest give way.
    for (int i = 0; i < FileReplyWaits::limit + 6; ++i) {
        QByteArray fileId(32, '\0');
        fileId[0] = static_cast<char>(i);
        waits.keep(bilal, fileId, head, 3000 + i);
    }
    QCOMPARE(waits.size(4000), FileReplyWaits::limit);
    QByteArray first(32, '\0');
    QVERIFY(waits.take(bilal, first, 4000).isEmpty());
    QByteArray last(32, '\0');
    last[0] = static_cast<char>(FileReplyWaits::limit + 5);
    QCOMPARE(waits.take(bilal, last, 4000), head);
    // A clock that went back keeps nothing it cannot age.
    QCOMPARE(waits.size(10), 0);
}

/** KHANDAQ (28.11.2026): the reply a file was sent as is kept on this device, under its entry. */
/**
 * KHANDAQ (28.11.2026, review, SPEC 28.11 item 2 as settled for all three clients): the head of a
 * file's reply ends exactly with "[KQ/end]" and one line feed. Anything else is dropped, read in
 * 191 or 0x45 or kept, and nothing of the kind is built; the three vectors of the spec still read
 * (fileReplies191And0x45MatchTheSharedVectors).
 */
void TestAirMessageMarks::aFileReplyHeadEndsExactlyWithItsFooter()
{
    const QString head =
        QStringLiteral("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]\n");
    QVERIFY(isFileReplyHead(head));
    const QString withoutEnd = head.left(head.size() - 1);
    const QStringList others{
        // No footer at all.
        QStringLiteral("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n"),
        // The footer without its line feed, and with a carriage return before it.
        withoutEnd,
        withoutEnd + QStringLiteral("\r\n"),
        // A space after it, a line after it, an empty line after it.
        head + QLatin1Char(' '),
        head + QStringLiteral("and words\n"),
        head + QLatin1Char('\n'),
    };
    const QByteArray friendStart = bytes({191}) + kq + bytes({2}) + anchorHash + stampBytes;
    const QByteArray groupStart = groupHead(0x45) + bytes({2}) + anchorHash + stampBytes;
    const QString chat =
        QStringLiteral("56A1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString key = fileReplyKey(chat, anchorHash, QString());
    LocalStore store;
    for (const QString& other : others) {
        QVERIFY2(!isFileReplyHead(other), qPrintable(other));
        FileReply read;
        read.head = QStringLiteral("untouched");
        QVERIFY(!readFriendFileReplyPacket(friendStart + utf8(other), &read));
        QVERIFY(!readGroupFileReplyPacket(groupStart + utf8(other), &read));
        QCOMPARE(read.head, QStringLiteral("untouched"));
        FileReply reply;
        reply.fileId = anchorHash;
        reply.head = other;
        QVERIFY(friendFileReplyPacket(reply).isEmpty());
        QVERIFY(groupFileReplyPacket(reply).isEmpty());
        QVERIFY(!store.setFileReply(key, other));
    }
    QVERIFY(store.fileReply(key).isEmpty());

    // The head as it is reads whole, in both packets.
    FileReply read;
    QVERIFY(readFriendFileReplyPacket(friendStart + utf8(head), &read));
    QCOMPARE(read.head, head);
    QVERIFY(readGroupFileReplyPacket(groupStart + utf8(head), &read));
    QCOMPARE(read.head, head);
    QVERIFY(store.setFileReply(key, head));
}

void TestAirMessageMarks::theReplyOfAFileStaysAfterARestart()
{
    const QString chat =
        QStringLiteral("56A1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString other =
        QStringLiteral("0000ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString member = QString::fromLatin1(authorKey.toHex().toUpper());
    const QString key = fileReplyKey(chat, anchorHash, QString());
    const QString elsewhere = fileReplyKey(other, anchorHash, QString());
    const QString head = QStringLiteral("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n"
                                        "[KQ/end]\n");
    LocalStore store;
    QVERIFY(store.setFileReply(key, head));
    QVERIFY(!store.setFileReply(key, head));
    QVERIFY(store.setFileReply(elsewhere, head));
    QVERIFY(store.fileReply(fileReplyKey(chat, authorKey, QString())).isEmpty());
    // KHANDAQ (28.11.2026, review): a file of a member with the id of ours is another file: its
    // reply is kept apart, and ours stays.
    const QString theirs = fileReplyKey(chat, anchorHash, member);
    QVERIFY(theirs != key);
    QVERIFY(store.fileReply(theirs).isEmpty());
    const QString theirHead =
        QStringLiteral("[KQ|7|0F0E0D0C|1795867260000|Yusuf]\nAt six\n[KQ/end]\n");
    QVERIFY(store.setFileReply(theirs, theirHead));
    QCOMPARE(store.fileReply(key), head);
    QCOMPARE(store.fileReply(theirs), theirHead);
    QCOMPARE(fileReplyKey(chat, anchorHash, member.toLower()), theirs);

    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::currentDateTimeUtc());
    QCOMPARE(reloaded.fileReply(key), head);
    QCOMPARE(reloaded.fileReply(elsewhere), head);

    // Nothing but the head of a reply alone, under an entry key.
    QVERIFY(!store.setFileReply(QStringLiteral("not an entry"), head));
    QVERIFY(!store.setFileReply(key, head + QStringLiteral("words")));
    QVERIFY(!store.setFileReply(key, QStringLiteral("plain words")));
    QCOMPARE(store.fileReply(key), head);

    // An empty head forgets it; the conversation removed takes its own, an erased history all.
    QVERIFY(store.setFileReply(key, QString()));
    QVERIFY(store.fileReply(key).isEmpty());
    QVERIFY(store.setFileReply(key, head));
    QVERIFY(store.forget(chat));
    QVERIFY(store.fileReply(key).isEmpty());
    QVERIFY(store.fileReply(theirs).isEmpty());
    QCOMPARE(store.fileReply(elsewhere), head);
    QVERIFY(store.forgetEntries());
    QVERIFY(store.fileReply(elsewhere).isEmpty());
}

/**
 * KHANDAQ (inbox #106, PARITY MED-12): a file of ours cancelled while it went into a group is marked
 * under its entry key, across a restart too, so that a member who asks for it later gets nothing.
 * The mark stays as long as the history of the group: leaving the group keeps it, since its members
 * ask for what they miss once it is joined again; clearing that history takes it, erasing all
 * history takes all. A group keeps the newest cancelledSendLimit.
 */
void TestAirMessageMarks::aCancelledSendStaysAsLongAsTheHistory()
{
    const QString group =
        QStringLiteral("56A1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString other =
        QStringLiteral("0000ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString key = fileEntryKey(group, anchorHash);
    const QString elsewhere = fileEntryKey(other, anchorHash);
    LocalStore store;
    QVERIFY(!store.isSendCancelled(key));
    QVERIFY(store.markSendCancelled(key));
    QVERIFY(!store.markSendCancelled(key));
    QVERIFY(store.markSendCancelled(elsewhere));
    QVERIFY(!store.markSendCancelled(QStringLiteral("not an entry")));
    QVERIFY(store.isSendCancelled(key));
    QVERIFY(!store.isSendCancelled(fileEntryKey(group, authorKey)));

    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::currentDateTimeUtc());
    QVERIFY(reloaded.isSendCancelled(key));
    QVERIFY(reloaded.isSendCancelled(elsewhere));
    QVERIFY(!reloaded.isSendCancelled(fileEntryKey(group, authorKey)));

    store.forgetGroup(group);
    QVERIFY(store.isSendCancelled(key));
    QVERIFY(store.forgetGroupHistory(group));
    QVERIFY(!store.isSendCancelled(key));
    QVERIFY(store.isSendCancelled(elsewhere));
    QVERIFY(store.forgetEntries());
    QVERIFY(!store.isSendCancelled(elsewhere));

    LocalStore many;
    QVERIFY(many.markSendCancelled(elsewhere));
    QStringList keys;
    for (int i = 0; i <= LocalStore::cancelledSendLimit; ++i) {
        QByteArray fileId(32, '\x5a');
        fileId[0] = static_cast<char>(i & 0xff);
        fileId[1] = static_cast<char>((i >> 8) & 0xff);
        keys.append(fileEntryKey(group, fileId));
        QVERIFY(many.markSendCancelled(keys.last()));
    }
    QVERIFY(!many.isSendCancelled(keys.first()));
    QVERIFY(many.isSendCancelled(keys.at(1)));
    QVERIFY(many.isSendCancelled(keys.last()));
    // Another group keeps its own.
    QVERIFY(many.isSendCancelled(elsewhere));

    // KHANDAQ (inbox #106, task 14): ours sent again after its cancel loses its mark, after a
    // restart too.
    LocalStore again;
    QVERIFY(again.markSendCancelled(key));
    QVERIFY(again.clearSendCancelled(key));
    QVERIFY(!again.clearSendCancelled(key));
    QVERIFY(!again.isSendCancelled(key));
    LocalStore againReloaded;
    againReloaded.load(again.save(), QDateTime::currentDateTimeUtc());
    QVERIFY(!againReloaded.isSendCancelled(key));
    QVERIFY(againReloaded.markSendCancelled(key));
}

/**
 * KHANDAQ (28.11.2026): an edit saved while the contact is offline waits for them (Android
 * edit_pending), across a restart too: the newest edit of each text, nothing but edits 186, at most
 * pendingEditLimit, and none once the contact is removed.
 */
void TestAirMessageMarks::anEditThatWaitsForTheContactStaysAfterARestart()
{
    const QString contact =
        QStringLiteral("56A1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString other =
        QStringLiteral("0000ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QByteArray first = friendEditPacket(anchorHash, stamp, QStringLiteral("See you at six"));
    const QByteArray newer = friendEditPacket(anchorHash, stamp + 1, QStringLiteral("At seven"));
    const QByteArray otherText = friendEditPacket(authorKey, stamp, QStringLiteral("Bring tea"));
    LocalStore store;
    QVERIFY(store.pendingEdits(contact).isEmpty());
    QVERIFY(store.keepPendingEdit(contact, first));
    QVERIFY(!store.keepPendingEdit(contact, first));
    QVERIFY(store.keepPendingEdit(contact, otherText));
    // The newest edit of a text takes the place of the one that waited, and goes last.
    QVERIFY(store.keepPendingEdit(contact, newer));
    QVector<LocalStore::PendingEdit> edits = store.pendingEdits(contact);
    QCOMPARE(edits.size(), 2);
    QCOMPARE(edits.at(0).wireId, authorKey);
    QCOMPARE(edits.at(0).packet, otherText);
    QCOMPARE(edits.at(1).wireId, anchorHash);
    QCOMPARE(edits.at(1).packet, newer);
    QVERIFY(store.pendingEdits(other).isEmpty());
    // Nothing but an edit 186 waits: a reaction, a group edit or a cut packet does not.
    QVERIFY(!store.keepPendingEdit(contact, friendReactionPacket(MessageEffect::Anchor::Text,
                                                                 anchorHash, stamp,
                                                                 quickReactions().at(0), true)));
    QVERIFY(!store.keepPendingEdit(contact, groupEditPacket(wireMessageId, stamp,
                                                            QStringLiteral("Words"))));
    QVERIFY(!store.keepPendingEdit(contact, newer.left(40)));
    QVERIFY(!store.keepPendingEdit(contact, QByteArray()));
    QCOMPARE(store.pendingEdits(contact).size(), 2);

    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::currentDateTimeUtc());
    edits = reloaded.pendingEdits(contact);
    QCOMPARE(edits.size(), 2);
    QCOMPARE(edits.at(0).packet, otherText);
    QCOMPARE(edits.at(1).wireId, anchorHash);
    QCOMPARE(edits.at(1).packet, newer);

    // One that went waits no more; the contact removed takes the rest along.
    QVERIFY(reloaded.dropPendingEdit(contact, anchorHash));
    QVERIFY(!reloaded.dropPendingEdit(contact, anchorHash));
    QCOMPARE(reloaded.pendingEdits(contact).size(), 1);
    QVERIFY(reloaded.forget(contact));
    QVERIFY(reloaded.pendingEdits(contact).isEmpty());

    // Past pendingEditLimit the oldest goes.
    LocalStore many;
    for (int i = 0; i <= LocalStore::pendingEditLimit; ++i) {
        QByteArray id(32, '\0');
        id[0] = static_cast<char>(i + 1);
        QVERIFY(many.keepPendingEdit(contact, friendEditPacket(id, stamp, QStringLiteral("x"))));
    }
    edits = many.pendingEdits(contact);
    QCOMPARE(edits.size(), LocalStore::pendingEditLimit);
    QCOMPARE(static_cast<int>(edits.first().wireId.at(0)), 2);
}

/**
 * KHANDAQ (28.11.2026, review): an edit that no member of a group got, the group not connected
 * when it was saved, waits for the group (Android GroupMessage.edit_pending), by the id toxcore
 * gave the text, across a restart too: the newest edit of each text, nothing but edits 0x41, at
 * most pendingEditLimit, apart from a contact's, and none once the group is left.
 */
void TestAirMessageMarks::anEditThatWaitsForTheGroupStaysAfterARestart()
{
    const QString group =
        QStringLiteral("9F1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C0");
    const QString other =
        QStringLiteral("0000ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QByteArray otherId = QByteArray::fromHex("01020304");
    const QByteArray first =
        groupEditPacket(wireMessageId, stamp, QStringLiteral("See you at six"));
    const QByteArray newer = groupEditPacket(wireMessageId, stamp + 1, QStringLiteral("At seven"));
    const QByteArray otherText = groupEditPacket(otherId, stamp, QStringLiteral("Bring tea"));
    LocalStore store;
    QVERIFY(store.pendingGroupEdits(group).isEmpty());
    QVERIFY(store.keepPendingGroupEdit(group, first));
    QVERIFY(!store.keepPendingGroupEdit(group, first));
    QVERIFY(store.keepPendingGroupEdit(group, otherText));
    // The newest edit of a text takes the place of the one that waited, and goes last.
    QVERIFY(store.keepPendingGroupEdit(group, newer));
    QVector<LocalStore::PendingEdit> edits = store.pendingGroupEdits(group);
    QCOMPARE(edits.size(), 2);
    QCOMPARE(edits.at(0).wireId, otherId);
    QCOMPARE(edits.at(0).packet, otherText);
    QCOMPARE(edits.at(1).wireId, wireMessageId);
    QCOMPARE(edits.at(1).packet, newer);
    QVERIFY(store.pendingGroupEdits(other).isEmpty());
    // Nothing but an edit 0x41 waits: a reaction, a contact's edit or a cut packet does not; and
    // a group's edits are not a contact's.
    QVERIFY(!store.keepPendingGroupEdit(group, groupReactionPacket(MessageEffect::Anchor::Text,
                                                                   wireMessageId, authorKey,
                                                                   stamp, quickReactions().at(0),
                                                                   true)));
    QVERIFY(!store.keepPendingGroupEdit(group, friendEditPacket(anchorHash, stamp,
                                                                QStringLiteral("Words"))));
    QVERIFY(!store.keepPendingGroupEdit(group, newer.left(newer.size() - 8)));
    QVERIFY(!store.keepPendingGroupEdit(group, QByteArray()));
    QCOMPARE(store.pendingGroupEdits(group).size(), 2);
    QVERIFY(store.pendingEdits(group).isEmpty());
    QVERIFY(!store.keepPendingEdit(group, newer));

    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::currentDateTimeUtc());
    edits = reloaded.pendingGroupEdits(group);
    QCOMPARE(edits.size(), 2);
    QCOMPARE(edits.at(0).packet, otherText);
    QCOMPARE(edits.at(1).wireId, wireMessageId);
    QCOMPARE(edits.at(1).packet, newer);
    QVERIFY(reloaded.pendingEdits(group).isEmpty());

    // One that went waits no more; the group left takes the rest along, and the save with it.
    QVERIFY(reloaded.dropPendingGroupEdit(group, wireMessageId));
    QVERIFY(!reloaded.dropPendingGroupEdit(group, wireMessageId));
    QVERIFY(!reloaded.dropPendingGroupEdit(other, otherId));
    QCOMPARE(reloaded.pendingGroupEdits(group).size(), 1);
    QVERIFY(reloaded.forgetGroup(group.toLower()));
    QVERIFY(reloaded.pendingGroupEdits(group).isEmpty());
    LocalStore again;
    again.load(reloaded.save(), QDateTime::currentDateTimeUtc());
    QVERIFY(again.pendingGroupEdits(group).isEmpty());

    // The last one that went leaves no group behind in the save.
    LocalStore single;
    QVERIFY(single.keepPendingGroupEdit(group, first));
    QVERIFY(single.dropPendingGroupEdit(group, wireMessageId));
    QVERIFY(!single.save().contains("groupEdits"));

    // Past pendingEditLimit the oldest goes.
    LocalStore many;
    for (int i = 0; i <= LocalStore::pendingEditLimit; ++i) {
        QByteArray id(4, '\0');
        id[3] = static_cast<char>(i + 1);
        QVERIFY(many.keepPendingGroupEdit(group, groupEditPacket(id, stamp, QStringLiteral("x"))));
    }
    edits = many.pendingGroupEdits(group);
    QCOMPARE(edits.size(), LocalStore::pendingEditLimit);
    QCOMPARE(static_cast<int>(edits.first().wireId.at(3)), 2);
}

/**
 * KHANDAQ (28.11.2026, review): an edit toxcore refused while the person is online goes again
 * about half a minute later, a fifth more or less, whatever the draw.
 */
void TestAirMessageMarks::anEditGoesAgainAboutHalfAMinuteLater()
{
    QCOMPARE(editRetryMs(0.0), 24000);
    QCOMPARE(editRetryMs(0.5), 30000);
    QCOMPARE(editRetryMs(1.0), 36000);
    QCOMPARE(editRetryMs(-1.0), 24000);
    QCOMPARE(editRetryMs(2.0), 36000);
}

/**
 * KHANDAQ (30.11.2026): the members who confirmed a text of ours in a group (delivery receipts),
 * by LocalStore::hashedKey of their keys, under the text's entry key: each once, at most
 * groupConfirmersKept, as the phones keep three. They stay after a restart for the confirmedLimit
 * texts confirmed last; a group left takes its own along, an erased history all of them.
 */
void TestAirMessageMarks::whoConfirmedOurTextStaysAfterARestart()
{
    const QString chat =
        QStringLiteral("56A1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString other =
        QStringLiteral("0000ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString self = QString::fromLatin1(authorKey.toHex().toUpper());
    const QString key = textEntryKey(chat, self, 1700000000123);
    const QString elsewhere = textEntryKey(other, self, 1700000000123);
    const QString maryam = LocalStore::hashedKey(QString(64, QLatin1Char('A')));
    const QString yusuf = LocalStore::hashedKey(QString(64, QLatin1Char('B')));
    const QString amina = LocalStore::hashedKey(QString(64, QLatin1Char('C')));
    const QString bilal = LocalStore::hashedKey(QString(64, QLatin1Char('D')));

    // Each member once, three at most.
    QCOMPARE(groupConfirmersKept, 3);
    QStringList confirmers;
    QVERIFY(countConfirmer(&confirmers, maryam));
    QVERIFY(!countConfirmer(&confirmers, maryam));
    QVERIFY(countConfirmer(&confirmers, yusuf));
    QVERIFY(countConfirmer(&confirmers, amina));
    QVERIFY(!countConfirmer(&confirmers, bilal));
    QVERIFY(!countConfirmer(&confirmers, QString()));
    QCOMPARE(confirmers, (QStringList{maryam, yusuf, amina}));

    LocalStore store;
    QVERIFY(store.confirmers(key).isEmpty());
    QVERIFY(store.setConfirmers(key, {maryam}));
    QVERIFY(!store.setConfirmers(key, {maryam}));
    QVERIFY(store.setConfirmers(key, {maryam, yusuf}));
    QVERIFY(store.setConfirmers(elsewhere, {amina}));
    QCOMPARE(store.confirmers(key), (QStringList{maryam, yusuf}));
    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::currentDateTimeUtc());
    QCOMPARE(reloaded.confirmers(key), (QStringList{maryam, yusuf}));
    QCOMPARE(reloaded.confirmers(elsewhere), QStringList{amina});

    // Under an entry key only; hashes of keys only, each once, three at most.
    QVERIFY(!store.setConfirmers(QStringLiteral("not an entry"), {maryam}));
    QVERIFY(store.confirmers(QStringLiteral("not an entry")).isEmpty());
    QVERIFY(store.setConfirmers(
        key, {maryam, QStringLiteral("not a hash"), maryam.toUpper(), maryam, yusuf, amina, bilal}));
    QCOMPARE(store.confirmers(key), (QStringList{maryam, yusuf, amina}));

    // An empty list forgets them; the conversation removed takes its own along, an erased
    // history all.
    QVERIFY(store.setConfirmers(key, {}));
    QVERIFY(store.confirmers(key).isEmpty());
    LocalStore emptied;
    emptied.load(store.save(), QDateTime::currentDateTimeUtc());
    QVERIFY(emptied.confirmers(key).isEmpty());
    QCOMPARE(emptied.confirmers(elsewhere), QStringList{amina});
    QVERIFY(store.setConfirmers(key, {maryam}));
    QVERIFY(store.forget(chat));
    QVERIFY(store.confirmers(key).isEmpty());
    QCOMPARE(store.confirmers(elsewhere), QStringList{amina});
    QVERIFY(store.forgetEntries());
    QVERIFY(store.confirmers(elsewhere).isEmpty());
    QVERIFY(!store.save().contains("confirmers"));

    // The texts confirmed last are kept: past confirmedLimit the oldest goes, after a restart too.
    LocalStore many;
    for (int i = 0; i <= LocalStore::confirmedLimit; ++i) {
        QVERIFY(many.setConfirmers(textEntryKey(chat, self, 1700000000000 + i), {maryam}));
    }
    QVERIFY(many.confirmers(textEntryKey(chat, self, 1700000000000)).isEmpty());
    QCOMPARE(many.confirmers(textEntryKey(chat, self, 1700000000001)), QStringList{maryam});
    LocalStore manyReloaded;
    manyReloaded.load(many.save(), QDateTime::currentDateTimeUtc());
    QVERIFY(manyReloaded.confirmers(textEntryKey(chat, self, 1700000000000)).isEmpty());
    QCOMPARE(manyReloaded.confirmers(textEntryKey(chat, self, 1700000000001)), QStringList{maryam});
    QCOMPARE(manyReloaded.confirmers(
                 textEntryKey(chat, self, 1700000000000 + LocalStore::confirmedLimit)),
             QStringList{maryam});
}

/**
 * KHANDAQ (01.12.2026): a member's reaction in a group (0x43) carries its state and the time it was
 * sent, and toxcore may hand it over again later. The newest of each member wins: one sent before
 * the newest kept changes nothing, nor does a copy of the newest (its second and its state), a
 * removal included, also after a restart (LocalStore keeps the times). Another state in the second
 * of the newest goes as it came, as two quick taps of a build before 01.12.2026 come. A time of 0
 * is none: applied as react does. At most maxReactionTimes times, the oldest of a member with no
 * reaction now going first.
 */
void TestAirMessageMarks::aGroupReactionNoNewerThanTheNewestChangesNothingAfterARestartToo()
{
    const QString amina = QStringLiteral("amina");
    const QString yusuf = QStringLiteral("yusuf");
    EntryMarks marks;
    QVERIFY(marks.reactAt(amina, QStringLiteral("👍"), true, stamp));
    QVERIFY(!marks.reactAt(amina, QStringLiteral("👍"), true, stamp));
    QVERIFY(marks.reactAt(amina, QStringLiteral("❤️"), true, stamp + 5));
    QVERIFY(marks.reactAt(amina, QStringLiteral("*"), false, stamp + 9));
    // The copies of all three bring nothing back.
    QVERIFY(!marks.reactAt(amina, QStringLiteral("👍"), true, stamp));
    QVERIFY(!marks.reactAt(amina, QStringLiteral("❤️"), true, stamp + 5));
    QVERIFY(!marks.reactAt(amina, QStringLiteral("*"), false, stamp + 9));
    QVERIFY(marks.emojiOf(amina).isEmpty());
    QCOMPARE(marks.reactedAt.value(amina), stamp + 9);
    // What she took back is kept by its time.
    QVERIFY(!marks.isEmpty());
    // Each member has their own newest.
    QVERIFY(marks.reactAt(yusuf, QStringLiteral("👍"), true, stamp + 1));
    QCOMPARE(marks.emojiOf(yusuf), QStringLiteral("👍"));

    const QString chat =
        QStringLiteral("56A1ADE4B1C2D3E4F5061728394A5B6C7D8E9FA0B1C2D3E4F5061728394A5B6C");
    const QString key =
        textEntryKey(chat, QString::fromLatin1(authorKey.toHex().toUpper()), 1700000000123);
    LocalStore store;
    QVERIFY(store.setEntryMarks(key, marks));
    LocalStore reloaded;
    reloaded.load(store.save(), QDateTime::currentDateTimeUtc());
    EntryMarks kept = reloaded.entryMarks(key);
    QCOMPARE(kept, marks);
    QVERIFY(!kept.reactAt(amina, QStringLiteral("❤️"), true, stamp + 5));
    QVERIFY(!kept.reactAt(yusuf, QStringLiteral("*"), false, stamp));
    QVERIFY(kept.emojiOf(amina).isEmpty());
    QCOMPARE(kept.emojiOf(yusuf), QStringLiteral("👍"));
    QVERIFY(kept.reactAt(amina, QStringLiteral("❤️"), true, stamp + 10));
    QCOMPARE(kept.emojiOf(amina), QStringLiteral("❤️"));

    // A copy of a reaction that others followed under its emoji leaves their order as it is.
    EntryMarks order;
    QVERIFY(order.reactAt(amina, QStringLiteral("👍"), true, stamp));
    QVERIFY(order.reactAt(yusuf, QStringLiteral("👍"), true, stamp + 1));
    const EntryMarks before = order;
    QVERIFY(!order.reactAt(amina, QStringLiteral("👍"), true, stamp));
    QCOMPARE(order, before);
    // Two quick taps of a build before 01.12.2026 come in one second: the second, another state,
    // goes as it came, and its copy changes nothing.
    QVERIFY(order.reactAt(yusuf, QStringLiteral("*"), false, stamp + 1));
    QVERIFY(order.emojiOf(yusuf).isEmpty());
    QVERIFY(!order.reactAt(yusuf, QStringLiteral("*"), false, stamp + 1));
    QCOMPARE(order.reactedAt.value(yusuf), stamp + 1);
    QCOMPARE(order.emojiOf(amina), QStringLiteral("👍"));

    // A time of 0 is none: applied as react does, and no time is kept.
    EntryMarks timeless;
    QVERIFY(timeless.reactAt(amina, QStringLiteral("👍"), true, 0));
    QVERIFY(!timeless.reactAt(amina, QStringLiteral("👍"), true, 0));
    QVERIFY(timeless.reactAt(amina, QStringLiteral("*"), false, 0));
    QVERIFY(timeless.reactedAt.isEmpty());
    QVERIFY(timeless.isEmpty());

    EntryMarks crowd;
    QVERIFY(crowd.reactAt(amina, QStringLiteral("👍"), true, stamp - 1));
    for (int i = 1; i < EntryMarks::maxReactionTimes; ++i) {
        QVERIFY(crowd.reactAt(QStringLiteral("actor%1").arg(i), QStringLiteral("*"), false,
                              stamp + static_cast<quint32>(i)));
    }
    QCOMPARE(crowd.reactedAt.size(), EntryMarks::maxReactionTimes);
    QVERIFY(crowd.reactAt(yusuf, QStringLiteral("👍"), true, stamp + 100000));
    QCOMPARE(crowd.reactedAt.size(), EntryMarks::maxReactionTimes);
    QVERIFY(!crowd.reactedAt.contains(QStringLiteral("actor1")));
    QCOMPARE(crowd.reactedAt.value(amina), stamp - 1);
    QCOMPARE(crowd.reactedAt.value(yusuf), stamp + 100000);
}

/**
 * KHANDAQ (01.12.2026): our reactions on one message go with times that grow, quick taps in one
 * second too, so that the members tell each of them from a copy of the one before it
 * (EntryMarks::reactAt), late copies included.
 */
void TestAirMessageMarks::ourReactionsOnAMessageGoWithTimesThatGrow()
{
    QCOMPARE(nextReactionTime(0, stamp), stamp);
    QCOMPARE(nextReactionTime(stamp - 3, stamp), stamp);
    QCOMPARE(nextReactionTime(stamp, stamp), stamp + 1);
    QCOMPARE(nextReactionTime(stamp + 1, stamp), stamp + 2);
    QCOMPARE(nextReactionTime(0xFFFFFFFFu, stamp), stamp);

    // Three taps in one second, as the members see them: each counts, and its copy does not.
    const QString us = QStringLiteral("us");
    EntryMarks marks;
    const quint32 first = nextReactionTime(0, stamp);
    QVERIFY(marks.reactAt(us, QStringLiteral("👍"), true, first));
    const quint32 second = nextReactionTime(first, stamp);
    QVERIFY(marks.reactAt(us, QStringLiteral("*"), false, second));
    QVERIFY(!marks.reactAt(us, QStringLiteral("*"), false, second));
    const quint32 third = nextReactionTime(second, stamp);
    QVERIFY(marks.reactAt(us, QStringLiteral("❤️"), true, third));
    QCOMPARE(marks.emojiOf(us), QStringLiteral("❤️"));
    // The copies of the first two, come late, take nothing back.
    QVERIFY(!marks.reactAt(us, QStringLiteral("👍"), true, first));
    QVERIFY(!marks.reactAt(us, QStringLiteral("*"), false, second));
    QCOMPARE(marks.emojiOf(us), QStringLiteral("❤️"));
}

QTEST_GUILESS_MAIN(TestAirMessageMarks)
#include "airmessagemarks_test.moc"
