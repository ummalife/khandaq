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

// KHANDAQ (inbox #110, 04.12.2026): several pinned messages in a chat (design/DESIGN.md, "Pinned
// messages"): the 14 cases every client's model passes, then the store that keeps the pins and the
// one pin an earlier version reads.

#include "src/model/air/airchatpins.h"
#include "src/model/air/airlocalstore.h"
#include "src/widget/air/airstrings.h"

#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLocale>
#include <QtTest/QtTest>

using namespace Air;

namespace {
const QString maryam = QStringLiteral("11111111111111111111111111111111111111111111111111111111111111AA");
const QString bilal = QStringLiteral("22222222222222222222222222222222222222222222222222222222222222BB");
const QString chat = QStringLiteral("f:") + maryam;

const PinnedMessage pinA{1000, maryam};
const PinnedMessage pinB{2000, bilal};
const PinnedMessage pinC{3000, maryam};
const PinnedMessage pinX{9000, bilal};

/** P1 to P100, the pins of case 10, a second apart. */
PinnedMessage numbered(int number)
{
    return PinnedMessage{100000 + 1000 * number, maryam};
}

/** The pins pinned in turn, the plate on the latest, as after Pin. */
ChatPins pinned(const QVector<PinnedMessage>& list)
{
    ChatPins pins;
    for (const PinnedMessage& pin : list) {
        pins.pin(pin);
    }
    return pins;
}

/** The plate moved on by taps until it shows pin. */
void showOnPlate(ChatPins& pins, const PinnedMessage& pin)
{
    for (int tap = 0; tap < pins.count() && !(pins.shown() == pin); ++tap) {
        pins.tap();
    }
    QCOMPARE(pins.shown(), pin);
}

/** The title of the plate, as AirPinnedBar writes it. */
QString title(const ChatPins& pins)
{
    return AirStrings::pinnedTitle(pins.shownNumber(), pins.count());
}

QJsonObject fieldsOf(const PinnedMessage& pin)
{
    QJsonObject fields;
    fields.insert(QStringLiteral("date"), static_cast<double>(pin.timeMs));
    fields.insert(QStringLiteral("key"), pin.authorKey);
    return fields;
}

/**
 * A store as a version writes it: the list of the chat (none for an earlier version) and the one
 * pin where an earlier version keeps it (the old slot).
 */
QByteArray storedWith(const QVector<PinnedMessage>& list, const PinnedMessage& oldSlot)
{
    const QString key = LocalStore::hashedKey(chat);
    QJsonObject root;
    root.insert(QStringLiteral("version"), 1);
    if (!list.isEmpty()) {
        QJsonArray pins;
        for (const PinnedMessage& pin : list) {
            pins.append(fieldsOf(pin));
        }
        root.insert(QStringLiteral("pinLists"), QJsonObject{{key, pins}});
    }
    if (oldSlot.isPinned()) {
        root.insert(QStringLiteral("pins"), QJsonObject{{key, fieldsOf(oldSlot)}});
    }
    return QJsonDocument(root).toJson(QJsonDocument::Compact);
}

/** What the old slot of the chat holds in the stored form of store; isPinned false for nothing. */
PinnedMessage oldSlotIn(const LocalStore& store)
{
    const QJsonObject root = QJsonDocument::fromJson(store.save()).object();
    const QJsonValue kept = root.value(QStringLiteral("pins")).toObject().value(
        LocalStore::hashedKey(chat));
    if (!kept.isObject()) {
        return PinnedMessage();
    }
    const QJsonObject fields = kept.toObject();
    return PinnedMessage{static_cast<qint64>(fields.value(QStringLiteral("date")).toDouble(-1)),
                         fields.value(QStringLiteral("key")).toString()};
}

/** The store read back from what it saved, as after a restart. */
LocalStore reloaded(const LocalStore& store)
{
    LocalStore again;
    again.load(store.save(), QDateTime::currentDateTime());
    return again;
}
} // namespace

class TestAirChatPins : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();

    // The cases of design/DESIGN.md, "Pinned messages", by their numbers.
    void case01FirstPinShowsWithTheTitleOfOne();
    void case02SecondPinJoinsAfterTheFirst();
    void case03TapsGoToTheMessageAndOnToThePinBefore();
    void case04CrossOnTheLatestShowsThePinBefore();
    void case05CrossOnTheEarliestShowsTheLatest();
    void case06MenuUnpinOfAnotherKeepsThePlate();
    void case07MenuUnpinOfTheShownShowsTheLatest();
    void case08ADeletedMessageTakesItsPin();
    void case09ASecondPinOfTheSameMessageIsIgnored();
    void case10The101stTakesThePlaceOfTheEarliest();
    void case11AnOldSlotAloneBecomesTheList();
    void case12AnOldSlotPinnedAfterADowngradeJoinsAsTheLatest();
    void case13TheOldSlotHoldsTheLatestAfterEveryChange();
    void case14TheLastPinUnpinnedLeavesNoPlateAndNoOldSlot();

    void thePlateKeepsItsPinAcrossAReadOfTheStore();
    void theStoreKeepsThePinsOfEachChatAcrossARestart();
    void aContactForgottenOrAGroupLeftTakesItsPins();
};

void TestAirChatPins::initTestCase()
{
    // The numbers of the title in 0 to 9 (CNT-10): the language of the test is English.
    QLocale::setDefault(QLocale(QLocale::English, QLocale::UnitedStates));
}

void TestAirChatPins::case01FirstPinShowsWithTheTitleOfOne()
{
    ChatPins pins;
    QVERIFY(pins.isEmpty());
    QVERIFY(!pins.shown().isPinned());
    QCOMPARE(pins.shownNumber(), 0);

    QVERIFY(pins.pin(pinA));
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA}));
    QCOMPARE(pins.shown(), pinA);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message"));
}

void TestAirChatPins::case02SecondPinJoinsAfterTheFirst()
{
    ChatPins pins = pinned({pinA});
    QVERIFY(pins.pin(pinB));
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA, pinB}));
    QCOMPARE(pins.shown(), pinB);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 2 of 2"));
}

void TestAirChatPins::case03TapsGoToTheMessageAndOnToThePinBefore()
{
    ChatPins pins = pinned({pinA, pinB});
    QCOMPARE(pins.tap(), pinB);
    QCOMPARE(pins.shown(), pinA);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 1 of 2"));
    QCOMPARE(pins.tap(), pinA);
    QCOMPARE(pins.shown(), pinB);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 2 of 2"));
    // A tap moves the plate and leaves the pins as they are.
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA, pinB}));
    // One pin stays on the plate.
    ChatPins one = pinned({pinA});
    QCOMPARE(one.tap(), pinA);
    QCOMPARE(one.shown(), pinA);
    // No pin, no message to go to.
    ChatPins none;
    QVERIFY(!none.tap().isPinned());
}

void TestAirChatPins::case04CrossOnTheLatestShowsThePinBefore()
{
    ChatPins pins = pinned({pinA, pinB, pinC});
    QCOMPARE(pins.shown(), pinC);
    QVERIFY(pins.unpinShown());
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA, pinB}));
    QCOMPARE(pins.shown(), pinB);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 2 of 2"));
}

void TestAirChatPins::case05CrossOnTheEarliestShowsTheLatest()
{
    ChatPins pins = pinned({pinA, pinB, pinC});
    showOnPlate(pins, pinA);
    QVERIFY(pins.unpinShown());
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinB, pinC}));
    QCOMPARE(pins.shown(), pinC);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 2 of 2"));
}

void TestAirChatPins::case06MenuUnpinOfAnotherKeepsThePlate()
{
    ChatPins pins = pinned({pinA, pinB, pinC});
    showOnPlate(pins, pinB);
    QVERIFY(pins.unpin(pinC));
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA, pinB}));
    QCOMPARE(pins.shown(), pinB);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 2 of 2"));
    // A pin before the one shown goes: the plate keeps its pin, now number 1.
    QVERIFY(pins.unpin(pinA));
    QCOMPARE(pins.shown(), pinB);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message"));
    // A message not pinned has nothing to unpin.
    QVERIFY(!pins.unpin(pinX));
}

void TestAirChatPins::case07MenuUnpinOfTheShownShowsTheLatest()
{
    ChatPins pins = pinned({pinA, pinB, pinC});
    showOnPlate(pins, pinB);
    QVERIFY(pins.unpin(pinB));
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA, pinC}));
    QCOMPARE(pins.shown(), pinC);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 2 of 2"));
}

void TestAirChatPins::case08ADeletedMessageTakesItsPin()
{
    // The form unpins the pin of a message deleted, here or by its author, as Unpin of its menu.
    ChatPins pins = pinned({pinA, pinB, pinC});
    QVERIFY(pins.unpin(pinC));
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA, pinB}));
    QCOMPARE(pins.shown(), pinB);
    QCOMPARE(pins.count(), 2);
}

void TestAirChatPins::case09ASecondPinOfTheSameMessageIsIgnored()
{
    ChatPins pins = pinned({pinA});
    QVERIFY(!pins.pin(pinA));
    // The key of its author in another case is the same author.
    QVERIFY(!pins.pin(PinnedMessage{pinA.timeMs, maryam.toLower()}));
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA}));
    QVERIFY(pins.contains(PinnedMessage{pinA.timeMs, maryam.toLower()}));
    // A pin without a time names no message.
    QVERIFY(!pins.pin(PinnedMessage()));
    QCOMPARE(pins.count(), 1);
}

void TestAirChatPins::case10The101stTakesThePlaceOfTheEarliest()
{
    QCOMPARE(pinnedMessageLimit, 100);
    ChatPins pins;
    QVector<PinnedMessage> expected;
    for (int number = 1; number <= 100; ++number) {
        QVERIFY(pins.pin(numbered(number)));
        expected.append(numbered(number));
    }
    QCOMPARE(pins.list(), expected);
    QVERIFY(pins.pin(pinX));
    expected.removeFirst();
    expected.append(pinX);
    QCOMPARE(pins.list(), expected);
    QCOMPARE(pins.shown(), pinX);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 100 of 100"));

    // The store keeps as many, after a restart too.
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    for (int number = 1; number <= 100; ++number) {
        QVERIFY(store.pinMessage(chat, numbered(number)));
    }
    QVERIFY(store.pinMessage(chat, pinX));
    QCOMPARE(reloaded(store).pinnedMessages(chat), expected);
}

void TestAirChatPins::case11AnOldSlotAloneBecomesTheList()
{
    QCOMPARE(ChatPins::joined({}, pinA), (QVector<PinnedMessage>{pinA}));

    // The store of an earlier version: its one pin, and no list.
    LocalStore store;
    store.load(storedWith({}, pinA), QDateTime::currentDateTime());
    QCOMPARE(store.pinnedMessages(chat), (QVector<PinnedMessage>{pinA}));
    QCOMPARE(store.pinnedMessage(chat), pinA);
    QCOMPARE(oldSlotIn(store), pinA);
}

void TestAirChatPins::case12AnOldSlotPinnedAfterADowngradeJoinsAsTheLatest()
{
    QCOMPARE(ChatPins::joined({pinA, pinB}, pinC), (QVector<PinnedMessage>{pinA, pinB, pinC}));
    QCOMPARE(ChatPins::oldSlotOf({pinA, pinB, pinC}), pinC);
    // The old slot holding the latest pin of the list, as every save leaves it, adds nothing.
    QCOMPARE(ChatPins::joined({pinA, pinB}, pinB), (QVector<PinnedMessage>{pinA, pinB}));

    LocalStore store;
    store.load(storedWith({pinA, pinB}, pinC), QDateTime::currentDateTime());
    QCOMPARE(store.pinnedMessages(chat), (QVector<PinnedMessage>{pinA, pinB, pinC}));
    QCOMPARE(oldSlotIn(store), pinC);
    // And the plate shows it when the chat opens.
    ChatPins pins;
    pins.take(store.pinnedMessages(chat));
    QCOMPARE(pins.shown(), pinC);
    QCOMPARE(title(pins), QStringLiteral("Pinned Message 3 of 3"));
}

void TestAirChatPins::case13TheOldSlotHoldsTheLatestAfterEveryChange()
{
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    QVERIFY(!oldSlotIn(store).isPinned());
    const auto oldSlotIsTheLatest = [&store] {
        const QVector<PinnedMessage> list = store.pinnedMessages(chat);
        const PinnedMessage expected = list.isEmpty() ? PinnedMessage() : list.last();
        QCOMPARE(oldSlotIn(store), expected);
        QCOMPARE(store.pinnedMessage(chat), expected);
        QCOMPARE(oldSlotIn(reloaded(store)), expected);
    };

    QVERIFY(store.pinMessage(chat, pinA));
    oldSlotIsTheLatest();
    QVERIFY(store.pinMessage(chat, pinB));
    oldSlotIsTheLatest();
    QVERIFY(store.pinMessage(chat, pinC));
    oldSlotIsTheLatest();
    QCOMPARE(oldSlotIn(store), pinC);
    // Unpin of the latest: the one before it is the latest now.
    QVERIFY(store.unpinMessage(chat, pinC));
    oldSlotIsTheLatest();
    QCOMPARE(oldSlotIn(store), pinB);
    // Unpin of another leaves the latest where it was.
    QVERIFY(store.unpinMessage(chat, pinA));
    oldSlotIsTheLatest();
    QCOMPARE(oldSlotIn(store), pinB);
    QVERIFY(!store.unpinMessage(chat, pinA));
    // The list as the plate's model leaves it.
    QVERIFY(store.setPinnedMessages(chat, {pinC, pinA, pinB}));
    oldSlotIsTheLatest();
    QCOMPARE(oldSlotIn(store), pinB);
    QVERIFY(!store.setPinnedMessages(chat, {pinC, pinA, pinB}));
}

void TestAirChatPins::case14TheLastPinUnpinnedLeavesNoPlateAndNoOldSlot()
{
    ChatPins pins = pinned({pinA});
    QVERIFY(pins.unpinShown());
    QVERIFY(pins.isEmpty());
    QVERIFY(!pins.shown().isPinned());
    QCOMPARE(pins.shownNumber(), 0);
    QVERIFY(!pins.unpinShown());
    QVERIFY(!ChatPins::oldSlotOf({}).isPinned());

    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    QVERIFY(store.pinMessage(chat, pinA));
    QVERIFY(store.unpinMessage(chat, pinA));
    QVERIFY(store.pinnedMessages(chat).isEmpty());
    QVERIFY(!store.pinnedMessage(chat).isPinned());
    QVERIFY(!oldSlotIn(store).isPinned());
    const QJsonObject root = QJsonDocument::fromJson(store.save()).object();
    QVERIFY(!root.contains(QStringLiteral("pins")));
    QVERIFY(!root.contains(QStringLiteral("pinLists")));
    // The list emptied by the plate's model does the same.
    QVERIFY(store.pinMessage(chat, pinB));
    QVERIFY(store.setPinnedMessages(chat, {}));
    QVERIFY(!oldSlotIn(store).isPinned());
}

void TestAirChatPins::thePlateKeepsItsPinAcrossAReadOfTheStore()
{
    ChatPins pins = pinned({pinA, pinB, pinC});
    showOnPlate(pins, pinB);
    // The store, read again after a change the plate made, keeps the plate on its pin.
    pins.take({pinA, pinB, pinC});
    QCOMPARE(pins.shown(), pinB);
    // Its pin gone from the store: the latest.
    pins.take({pinA, pinC});
    QCOMPARE(pins.shown(), pinC);
    // The chat opens again: the latest.
    showOnPlate(pins, pinA);
    pins.showLatest();
    QCOMPARE(pins.shown(), pinC);
    // A list read is kept whole: what has no time or is there twice drops out.
    pins.take({pinA, PinnedMessage(), pinA, pinB});
    QCOMPARE(pins.list(), (QVector<PinnedMessage>{pinA, pinB}));
    pins.take({});
    QVERIFY(!pins.shown().isPinned());
}

void TestAirChatPins::theStoreKeepsThePinsOfEachChatAcrossARestart()
{
    const QString group = QStringLiteral("c:ABCDEF");
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    QVERIFY(store.pinMessage(chat, pinA));
    QVERIFY(store.pinMessage(chat, pinB));
    QVERIFY(store.pinMessage(group, pinC));
    QVERIFY(!store.pinMessage(QString(), pinA));
    QVERIFY(!store.setPinnedMessages(QString(), {pinA}));
    QVERIFY(store.pinnedMessages(QString()).isEmpty());

    const LocalStore again = reloaded(store);
    QCOMPARE(again.pinnedMessages(chat), (QVector<PinnedMessage>{pinA, pinB}));
    QCOMPARE(again.pinnedMessages(group), (QVector<PinnedMessage>{pinC}));
    // A store kept with more than the limit, or pins twice, reads as the model keeps them.
    QVector<PinnedMessage> many;
    for (int number = 1; number <= 101; ++number) {
        many.append(numbered(number));
    }
    many.append(numbered(101));
    LocalStore crowded;
    crowded.load(storedWith(many, PinnedMessage()), QDateTime::currentDateTime());
    const QVector<PinnedMessage> kept = crowded.pinnedMessages(chat);
    QCOMPARE(kept.size(), pinnedMessageLimit);
    QCOMPARE(kept.first(), numbered(2));
    QCOMPARE(kept.last(), numbered(101));
}

void TestAirChatPins::aContactForgottenOrAGroupLeftTakesItsPins()
{
    const QString groupKey = QStringLiteral("ABCDEF0123456789").repeated(4);
    const QString group = QStringLiteral("c:") + groupKey;
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    QVERIFY(store.pinMessage(chat, pinA));
    QVERIFY(store.pinMessage(chat, pinB));
    QVERIFY(store.pinMessage(group, pinA));
    QVERIFY(store.pinMessage(group, pinC));

    QVERIFY(store.forget(maryam));
    QVERIFY(store.pinnedMessages(chat).isEmpty());
    QCOMPARE(store.pinnedMessages(group).size(), 2);
    QVERIFY(store.forgetGroupHistory(groupKey));
    QVERIFY(store.pinnedMessages(group).isEmpty());
    QVERIFY(!QJsonDocument::fromJson(store.save()).object().contains(QStringLiteral("pins")));
}

QTEST_GUILESS_MAIN(TestAirChatPins)
#include "airchatpins_test.moc"
