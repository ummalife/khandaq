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

#include "src/model/air/airownsent.h"
#include "src/model/air/airmessagemarks.h"

#include <QCryptographicHash>
#include <QtTest/QtTest>

using Air::OwnGroupKeys;
using Air::RelayedText;

namespace {
const QByteArray group(32, 'g');
const QByteArray otherGroup(32, 'h');
const QByteArray oldKey(32, 'o');
const QByteArray olderKey(32, 'p');
const QByteArray currentKey(32, 'c');
const QByteArray strangerKey(32, 'm');
constexpr quint32 messageId = 0x0A0B0C0D;

/** Our key in a group, the n-th: 32 bytes no other n gives. */
QByteArray keyNumber(int n)
{
    QByteArray key(32, 'k');
    key[0] = static_cast<char>(n & 0xFF);
    key[1] = static_cast<char>((n >> 8) & 0xFF);
    return key;
}
} // namespace

/**
 * KHANDAQ (inbox #74): the ledger of the texts we sent and the keys we had in each group, which
 * alone prove a text relayed under one of our old keys ours (K-01: the key alone never does).
 */
class TestAirOwnSent : public QObject
{
    Q_OBJECT
private slots:
    void aRelayedTextIsOursWhenAllFourConditionsHold();
    void eachConditionFailingAloneMakesItNotOurs();
    void theLedgerKeepsTheHashOfTheBytesThatWentAndNeverTheWords();
    void anEntryKeepsItsSecondAndThePartsOfALongTextApart();
    void theIdOfAGroupTextReadsBackFromItsBytes();
    void aGroupKeepsItsNewestKeysAndTellsTheFirst();
    void ourCurrentKeyIsNoneOfThoseWeHadBefore();
    void aStartTakesTheKeysKeptAsTheOldest();
};

void TestAirOwnSent::aRelayedTextIsOursWhenAllFourConditionsHold()
{
    const QByteArray words =
        QStringLiteral("\u0627\u0644\u0633\u0644\u0627\u0645 \U0001F600, see you at five")
            .toUtf8();
    const Air::OwnSentText entry = Air::ownSentText(group, messageId, oldKey, words, 1795867200);
    QVERIFY(entry.isValid());
    QCOMPARE(Air::classifyRelayedText(true, true, &entry, group, messageId, oldKey, words),
             RelayedText::Ours);
}

/**
 * Spec B2 and B3, each of the four conditions failing while the others hold: a text that was not
 * relayed, or under a key that is not one we had, is none of the ledger's business (B5, B6); one
 * under a key we had that the ledger does not prove, by its group, its id, the key it went under
 * or its bytes, is nobody's.
 */
void TestAirOwnSent::eachConditionFailingAloneMakesItNotOurs()
{
    const QByteArray words = QByteArrayLiteral("Salam");
    const Air::OwnSentText entry = Air::ownSentText(group, messageId, oldKey, words, 1795867200);

    // 1. It came live, not relayed.
    QCOMPARE(Air::classifyRelayedText(false, true, &entry, group, messageId, oldKey, words),
             RelayedText::NotOurs);
    // 2. Its key is not one we had in the group before the one we have now.
    QCOMPARE(Air::classifyRelayedText(true, false, &entry, group, messageId, oldKey, words),
             RelayedText::NotOurs);
    // 3. The ledger holds no such text: none at all, of another group, under another id, or under
    // another key of ours.
    QCOMPARE(Air::classifyRelayedText(true, true, nullptr, group, messageId, oldKey, words),
             RelayedText::Unproved);
    const Air::OwnSentText elsewhere =
        Air::ownSentText(otherGroup, messageId, oldKey, words, 1795867200);
    QCOMPARE(Air::classifyRelayedText(true, true, &elsewhere, group, messageId, oldKey, words),
             RelayedText::Unproved);
    const Air::OwnSentText anotherId =
        Air::ownSentText(group, messageId + 1, oldKey, words, 1795867200);
    QCOMPARE(Air::classifyRelayedText(true, true, &anotherId, group, messageId, oldKey, words),
             RelayedText::Unproved);
    const Air::OwnSentText anotherKey =
        Air::ownSentText(group, messageId, olderKey, words, 1795867200);
    QCOMPARE(Air::classifyRelayedText(true, true, &anotherKey, group, messageId, oldKey, words),
             RelayedText::Unproved);
    Air::OwnSentText broken = entry;
    broken.sha256.chop(1);
    QCOMPARE(Air::classifyRelayedText(true, true, &broken, group, messageId, oldKey, words),
             RelayedText::Unproved);
    // Nor does an entry that is none, even where the text names the same: the id 0, no group.
    Air::OwnSentText noId = entry;
    noId.messageId = 0;
    QCOMPARE(Air::classifyRelayedText(true, true, &noId, group, 0, oldKey, words),
             RelayedText::Unproved);
    Air::OwnSentText noGroup = entry;
    noGroup.chatId.clear();
    QCOMPARE(Air::classifyRelayedText(true, true, &noGroup, QByteArray(), messageId, oldKey, words),
             RelayedText::Unproved);
    // 4. Its bytes are not those that went: one more, one less, another case, other words.
    for (const QByteArray& other :
         {QByteArrayLiteral("Salam "), QByteArrayLiteral("Sala"), QByteArrayLiteral("salam"),
          QByteArrayLiteral("Hello"), QByteArray()}) {
        QCOMPARE(Air::classifyRelayedText(true, true, &entry, group, messageId, oldKey, other),
                 RelayedText::Unproved);
    }
    // No words prove nothing, whatever an entry says it hashed.
    Air::OwnSentText ofNothing = entry;
    ofNothing.sha256 = Air::ownSentHash(QByteArray());
    QCOMPARE(
        Air::classifyRelayedText(true, true, &ofNothing, group, messageId, oldKey, QByteArray()),
        RelayedText::Unproved);
}

/**
 * Spec D2: the SHA-256 of the exact bytes, a reply header and a mention block before the words
 * included; nothing else of them. An entry needs a chat id, an id, a key and bytes.
 */
void TestAirOwnSent::theLedgerKeepsTheHashOfTheBytesThatWentAndNeverTheWords()
{
    const QByteArray words = QByteArrayLiteral("[KQ|42|A1B2C3D4|1795867200000|Maryam]\n"
                                               "See you at five\n[KQ/end]\nInsha'Allah");
    const Air::OwnSentText entry = Air::ownSentText(group, messageId, oldKey, words, 1795867200);
    QVERIFY(entry.isValid());
    QCOMPARE(entry.chatId, group);
    QCOMPARE(entry.messageId, messageId);
    QCOMPARE(entry.author, oldKey);
    QCOMPARE(entry.sentSecs, qint64{1795867200});
    QCOMPARE(entry.sha256, QCryptographicHash::hash(words, QCryptographicHash::Sha256));
    QCOMPARE(entry.sha256.size(), 32);
    QVERIFY(!entry.sha256.contains(QByteArrayLiteral("five")));
    // The words alone, without the header they went with, are other bytes.
    QVERIFY(Air::ownSentHash(QByteArrayLiteral("Insha'Allah")) != entry.sha256);

    QVERIFY(!Air::ownSentText(QByteArray(), messageId, oldKey, words, 1).isValid());
    QVERIFY(!Air::ownSentText(QByteArray(32, '\0'), messageId, oldKey, words, 1).isValid());
    QVERIFY(!Air::ownSentText(group.left(31), messageId, oldKey, words, 1).isValid());
    QVERIFY(!Air::ownSentText(group, 0, oldKey, words, 1).isValid());
    QVERIFY(!Air::ownSentText(group, messageId, QByteArray(32, '\0'), words, 1).isValid());
    QVERIFY(!Air::ownSentText(group, messageId, oldKey + 'x', words, 1).isValid());
    QVERIFY(!Air::ownSentText(group, messageId, oldKey, QByteArray(), 1).isValid());
    QCOMPARE(Air::ownSentText(group, messageId, oldKey, words, -5).sentSecs, qint64{0});
}

void TestAirOwnSent::anEntryKeepsItsSecondAndThePartsOfALongTextApart()
{
    const Air::OwnSentText first =
        Air::ownSentText(group, 0x0A0B0C0D, oldKey, QByteArrayLiteral("Part 1"), 1795867200);
    const Air::OwnSentText second =
        Air::ownSentText(group, 0x0A0B0C0E, oldKey, QByteArrayLiteral("Part 2"), 1795867200);
    // As a relayed text has its time (Air::syncedTextTimeMs): the last three digits of the id.
    QCOMPARE(Air::ownSentTimeMs(first), qint64{1795867200} * 1000 + 0x0A0B0C0D % 1000);
    QVERIFY(Air::ownSentTimeMs(first) != Air::ownSentTimeMs(second));
}

void TestAirOwnSent::theIdOfAGroupTextReadsBackFromItsBytes()
{
    QCOMPARE(Air::groupMessageIdOf(Air::groupWireId(0x0A0B0C0D)), quint32{0x0A0B0C0D});
    QCOMPARE(Air::groupMessageIdOf(Air::groupWireId(0xFFFFFFFF)), quint32{0xFFFFFFFF});
    QCOMPARE(Air::groupMessageIdOf(QByteArray::fromHex("0a0b0c")), quint32{0});
    QCOMPARE(Air::groupMessageIdOf(QByteArray(32, 'f')), quint32{0});
    QCOMPARE(Air::groupMessageIdOf(QByteArray()), quint32{0});
}

/** Spec D1: by the chat id, the newest Air::ownGroupKeysLimit; each told once. */
void TestAirOwnSent::aGroupKeepsItsNewestKeysAndTellsTheFirst()
{
    OwnGroupKeys keys;
    QCOMPARE(keys.note(group, keyNumber(0)), OwnGroupKeys::Noted::FirstOfGroup);
    QCOMPARE(keys.note(group, keyNumber(0)), OwnGroupKeys::Noted::Nothing);
    QCOMPARE(keys.note(group, keyNumber(1)), OwnGroupKeys::Noted::Key);
    QCOMPARE(keys.note(otherGroup, keyNumber(1)), OwnGroupKeys::Noted::FirstOfGroup);
    QCOMPARE(keys.note(group, QByteArray(32, '\0')), OwnGroupKeys::Noted::Nothing);
    QCOMPARE(keys.note(group, keyNumber(2).left(31)), OwnGroupKeys::Noted::Nothing);
    QCOMPARE(keys.note(QByteArray(), keyNumber(2)), OwnGroupKeys::Noted::Nothing);

    for (int n = 2; n < Air::ownGroupKeysLimit + 5; ++n) {
        QCOMPARE(keys.note(group, keyNumber(n)), OwnGroupKeys::Noted::Key);
    }
    const QByteArray newest = keyNumber(Air::ownGroupKeysLimit + 4);
    const QVector<QByteArray> before = keys.previous(group, newest);
    QCOMPARE(before.size(), Air::ownGroupKeysLimit - 1);
    // The oldest went first; the newest stay, the oldest of them first.
    QCOMPARE(before.first(), keyNumber(5));
    QVERIFY(!keys.isOwn(group, keyNumber(4)));
    QVERIFY(keys.isOwn(group, keyNumber(5)));
    QVERIFY(keys.isOwn(group, newest));
    // Another group keeps its own.
    QVERIFY(keys.isOwn(otherGroup, keyNumber(1)));
    QVERIFY(!keys.isOwn(otherGroup, keyNumber(5)));
}

/** Spec B6: the key we have now is ours as it always was, never one we had before. */
void TestAirOwnSent::ourCurrentKeyIsNoneOfThoseWeHadBefore()
{
    OwnGroupKeys keys;
    keys.note(group, olderKey);
    keys.note(group, oldKey);
    keys.note(group, currentKey);
    QVERIFY(keys.isPrevious(group, oldKey, currentKey));
    QVERIFY(keys.isPrevious(group, olderKey, currentKey));
    QVERIFY(!keys.isPrevious(group, currentKey, currentKey));
    QVERIFY(!keys.isPrevious(group, strangerKey, currentKey));
    QVERIFY(!keys.isPrevious(otherGroup, oldKey, currentKey));
    QCOMPARE(keys.previous(group, currentKey), (QVector<QByteArray>{olderKey, oldKey}));
    // While the group is not there (no key now), every key we had in it is one we had.
    QCOMPARE(keys.previous(group, QByteArray()),
             (QVector<QByteArray>{olderKey, oldKey, currentKey}));
    QVERIFY(keys.previous(otherGroup, currentKey).isEmpty());
}

/**
 * What the history kept comes before what this run noted, and what this run noted that it did not
 * keep is told back, for the history to keep.
 */
void TestAirOwnSent::aStartTakesTheKeysKeptAsTheOldest()
{
    OwnGroupKeys keys;
    keys.note(group, currentKey);
    keys.note(otherGroup, keyNumber(7));
    QHash<QByteArray, QVector<QByteArray>> kept;
    kept.insert(group, {olderKey, oldKey, QByteArray(5, 'x')});
    kept.insert(otherGroup, {keyNumber(7)});
    kept.insert(QByteArray(3, 'z'), {oldKey});

    const QHash<QByteArray, QVector<QByteArray>> notKept = keys.restore(kept);
    QCOMPARE(notKept.size(), 1);
    QCOMPARE(notKept.value(group), QVector<QByteArray>{currentKey});
    QCOMPARE(keys.previous(group, currentKey), (QVector<QByteArray>{olderKey, oldKey}));
    QVERIFY(keys.isOwn(otherGroup, keyNumber(7)));
    QVERIFY(!keys.isOwn(QByteArray(3, 'z'), oldKey));
    // Noted again after the start: nothing new.
    QCOMPARE(keys.note(group, oldKey), OwnGroupKeys::Noted::Nothing);

    // Over the limit, the oldest of those kept go first.
    OwnGroupKeys many;
    many.note(group, currentKey);
    QVector<QByteArray> lots;
    for (int n = 0; n < Air::ownGroupKeysLimit; ++n) {
        lots.append(keyNumber(n));
    }
    many.restore({{group, lots}});
    QVERIFY(!many.isOwn(group, keyNumber(0)));
    QVERIFY(many.isOwn(group, keyNumber(1)));
    QVERIFY(many.isOwn(group, currentKey));
    QCOMPARE(many.previous(group, currentKey).size(), Air::ownGroupKeysLimit - 1);
}

QTEST_GUILESS_MAIN(TestAirOwnSent)
#include "airownsent_test.moc"
