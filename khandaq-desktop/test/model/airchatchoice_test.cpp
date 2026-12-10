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

// KHANDAQ (parity CNT-07, 10.12.2026): several chats of the list chosen to be deleted with one
// question, as on iOS (ChatListController, select mode), with the clicks and keys of a computer.

#include "src/model/air/airchatchoice.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

using namespace Air;

namespace {
const QString amina = QStringLiteral("f:AA");
const QString bilal = QStringLiteral("f:BB");
const QString book = QStringLiteral("c:CC");
const QString omar = QStringLiteral("f:DD");
const QString umar = QStringLiteral("f:EE");
/** The rows that can be chosen, in the order the list shows them. */
const QStringList rows{amina, bilal, book, omar, umar};

Entry entryOf(EntryKind kind)
{
    Entry entry;
    entry.id = QStringLiteral("x");
    entry.kind = kind;
    return entry;
}
} // namespace

class TestAirChatChoice : public QObject
{
    Q_OBJECT
private slots:
    void conversationsGroupsAndSavedMessagesCanBeChosen();
    void theRowsWhoseMenuHasSelectCanBeChosen();
    void selectStartsWithTheRow();
    void aClickTakesInAndTakesAway();
    void theLastTakenAwayEndsTheChoice();
    void shiftTakesInTheRunFromTheLastOne();
    void shiftUpwardsToo();
    void shiftKeepsTheAnchor();
    void shiftWithNothingChosenTakesTheRowAlone();
    void aRowTakenAwayIsWhereShiftStarts();
    void shiftFromAnAnchorGoneTakesTheRowAlone();
    void aRowNotInTheListIsNotTakenIn();
    void theChosenComeInTheOrderOfTheList();
    void aChatGoneLeavesTheChoice();
    void noChatLeftEndsTheChoice();
    void endForgetsEverything();
};

void TestAirChatChoice::conversationsGroupsAndSavedMessagesCanBeChosen()
{
    QVERIFY(isChoosable(entryOf(EntryKind::Direct)));
    QVERIFY(isChoosable(entryOf(EntryKind::Group)));
    Entry community = entryOf(EntryKind::Group);
    community.pinned = true;
    QVERIFY(isChoosable(community));
    QVERIFY(isChoosable(entryOf(EntryKind::Saved)));
    // A contact with no conversation yet has nothing to delete.
    QVERIFY(!isChoosable(entryOf(EntryKind::Contact)));
}

/**
 * The `row` cases of tools/message-menu (docs/MESSAGE-MENU.md 5.1): a row can be chosen exactly when
 * its menu has Select.
 */
void TestAirChatChoice::theRowsWhoseMenuHasSelectCanBeChosen()
{
    QFile file(QStringLiteral(KHANDAQ_MESSAGE_MENU_VECTORS));
    QVERIFY2(file.open(QIODevice::ReadOnly), qPrintable(file.fileName()));
    const QJsonArray cases =
        QJsonDocument::fromJson(file.readAll()).object().value(QStringLiteral("cases")).toObject().value(
            QStringLiteral("row")).toArray();
    QVERIFY(cases.size() >= 10);
    QSet<QString> kinds;
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QJsonObject facts = item.value(QStringLiteral("facts")).toObject();
        const QString kind = facts.value(QStringLiteral("kind")).toString();
        Entry entry;
        entry.id = QStringLiteral("x");
        if (kind == QLatin1String("person")) {
            entry.kind = EntryKind::Direct;
        } else if (kind == QLatin1String("contact")) {
            entry.kind = EntryKind::Contact;
        } else if (kind == QLatin1String("group")) {
            entry.kind = EntryKind::Group;
        } else if (kind == QLatin1String("community")) {
            entry.kind = EntryKind::Group;
            entry.pinned = true;
        } else if (kind == QLatin1String("saved")) {
            entry.kind = EntryKind::Saved;
        } else {
            QFAIL(qPrintable(QStringLiteral("a kind this test does not know: ") + kind));
        }
        entry.pinIndex = facts.value(QStringLiteral("pinned")).toBool() ? 0 : -1;
        entry.isFavorite = facts.value(QStringLiteral("favorite")).toBool();
        const bool select =
            item.value(QStringLiteral("expect")).toArray().contains(QStringLiteral("select"));
        QVERIFY2(isChoosable(entry) == select, qPrintable(item.value(QStringLiteral("name")).toString()));
        kinds.insert(kind);
    }
    QCOMPARE(kinds.size(), 5);
}

void TestAirChatChoice::selectStartsWithTheRow()
{
    ChatChoice choice;
    QVERIFY(!choice.isActive());
    QCOMPARE(choice.count(), 0);
    choice.start(bilal);
    QVERIFY(choice.isActive());
    QCOMPARE(choice.count(), 1);
    QVERIFY(choice.contains(bilal));
    QCOMPARE(choice.anchor(), bilal);
    // Select on a chat chosen already changes nothing; on another, it takes it in.
    choice.start(bilal);
    QCOMPARE(choice.count(), 1);
    choice.start(book);
    QCOMPARE(choice.inOrder(rows), (QStringList{bilal, book}));
}

void TestAirChatChoice::aClickTakesInAndTakesAway()
{
    ChatChoice choice;
    choice.toggle(amina);
    QVERIFY(choice.isActive());
    choice.toggle(omar);
    QCOMPARE(choice.inOrder(rows), (QStringList{amina, omar}));
    choice.toggle(amina);
    QCOMPARE(choice.inOrder(rows), (QStringList{omar}));
    QVERIFY(choice.isActive());
    QCOMPARE(choice.anchor(), amina);
}

void TestAirChatChoice::theLastTakenAwayEndsTheChoice()
{
    ChatChoice choice;
    choice.start(book);
    choice.toggle(book);
    QVERIFY(!choice.isActive());
    QCOMPARE(choice.count(), 0);
    QVERIFY(choice.anchor().isEmpty());
}

void TestAirChatChoice::shiftTakesInTheRunFromTheLastOne()
{
    ChatChoice choice;
    choice.start(bilal);
    choice.extend(omar, rows);
    QCOMPARE(choice.inOrder(rows), (QStringList{bilal, book, omar}));
}

void TestAirChatChoice::shiftUpwardsToo()
{
    ChatChoice choice;
    choice.start(umar);
    choice.extend(bilal, rows);
    QCOMPARE(choice.inOrder(rows), (QStringList{bilal, book, omar, umar}));
}

void TestAirChatChoice::shiftKeepsTheAnchor()
{
    ChatChoice choice;
    choice.start(book);
    choice.extend(umar, rows);
    QCOMPARE(choice.anchor(), book);
    // A second Shift-click goes from the same row, and takes away nothing chosen before.
    choice.extend(amina, rows);
    QCOMPARE(choice.inOrder(rows), rows);
    QCOMPARE(choice.anchor(), book);
}

void TestAirChatChoice::shiftWithNothingChosenTakesTheRowAlone()
{
    ChatChoice choice;
    choice.extend(omar, rows);
    QVERIFY(choice.isActive());
    QCOMPARE(choice.inOrder(rows), (QStringList{omar}));
    QCOMPARE(choice.anchor(), omar);
}

void TestAirChatChoice::aRowTakenAwayIsWhereShiftStarts()
{
    ChatChoice choice;
    choice.start(amina);
    choice.toggle(omar);
    choice.toggle(omar);
    QCOMPARE(choice.anchor(), omar);
    choice.extend(umar, rows);
    QCOMPARE(choice.inOrder(rows), (QStringList{amina, omar, umar}));
}

void TestAirChatChoice::shiftFromAnAnchorGoneTakesTheRowAlone()
{
    ChatChoice choice;
    choice.start(amina);
    // Amina's chat went meanwhile: the run has no row to start from.
    const QStringList left{bilal, book, omar, umar};
    choice.extend(omar, left);
    QCOMPARE(choice.inOrder(rows), (QStringList{amina, omar}));
    QCOMPARE(choice.anchor(), omar);
}

void TestAirChatChoice::aRowNotInTheListIsNotTakenIn()
{
    ChatChoice choice;
    choice.start(amina);
    choice.extend(QStringLiteral("saved"), rows);
    QCOMPARE(choice.inOrder(rows), (QStringList{amina}));
    QCOMPARE(choice.anchor(), amina);
}

void TestAirChatChoice::theChosenComeInTheOrderOfTheList()
{
    ChatChoice choice;
    choice.start(umar);
    choice.toggle(amina);
    choice.toggle(book);
    QCOMPARE(choice.inOrder(rows), (QStringList{amina, book, umar}));
    // Ids the order does not hold are not given.
    QCOMPARE(choice.inOrder(QStringList{book, umar}), (QStringList{book, umar}));
}

void TestAirChatChoice::aChatGoneLeavesTheChoice()
{
    ChatChoice choice;
    choice.start(amina);
    choice.toggle(book);
    choice.toggle(umar);
    choice.keep(QStringList{bilal, book, omar, umar});
    QVERIFY(choice.isActive());
    QCOMPARE(choice.count(), 2);
    QCOMPARE(choice.inOrder(rows), (QStringList{book, umar}));
}

void TestAirChatChoice::noChatLeftEndsTheChoice()
{
    ChatChoice choice;
    choice.start(amina);
    choice.toggle(bilal);
    choice.keep(QStringList{book, omar});
    QVERIFY(!choice.isActive());
    QCOMPARE(choice.count(), 0);
    // Keeping rows with no choice going on starts none.
    choice.keep(rows);
    QVERIFY(!choice.isActive());
}

void TestAirChatChoice::endForgetsEverything()
{
    ChatChoice choice;
    choice.start(amina);
    choice.extend(omar, rows);
    choice.end();
    QVERIFY(!choice.isActive());
    QCOMPARE(choice.count(), 0);
    QVERIFY(choice.anchor().isEmpty());
    QVERIFY(choice.inOrder(rows).isEmpty());
}

QTEST_GUILESS_MAIN(TestAirChatChoice)
#include "airchatchoice_test.moc"
