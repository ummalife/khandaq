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

// KHANDAQ (wave 1, 30.11.2026): the messages chosen in a conversation (spec-wave1 B, item 8): Select
// starts the choice, a click adds or takes away, the last one taken away ends it, and the bar
// offers what every chosen message allows.

#include "src/chatlog/chatselection.h"

#include <QSignalSpy>
#include <QtTest/QtTest>

#include <map>

namespace {
Air::MessageFacts text(bool ours)
{
    Air::MessageFacts facts;
    facts.ours = ours;
    facts.hasWords = true;
    facts.canReply = true;
    return facts;
}

Air::MessageFacts fileNotHere()
{
    Air::MessageFacts facts;
    facts.kind = Air::MessageKind::File;
    facts.here = false;
    return facts;
}

Air::MessageFacts photo()
{
    Air::MessageFacts facts;
    facts.kind = Air::MessageKind::Photo;
    return facts;
}
} // namespace

class TestChatSelection : public QObject
{
    Q_OBJECT
private slots:
    void selectStartsTheChoiceWithTheMessage();
    void aClickAddsOrTakesAwayAndTheLastOneEndsIt();
    void theChoiceIsInTheOrderOfTheConversation();
    void theChoiceGoesInTheOrderTheTranscriptShows();
    void aDeletedMessageLeavesTheChoice();
    void theBarOffersWhatEveryChosenMessageAllows();
    void copyJoinsTheWordsWithABlankLine();
};

void TestChatSelection::selectStartsTheChoiceWithTheMessage()
{
    ChatSelection selection;
    QSignalSpy changed(&selection, &ChatSelection::changed);
    QVERIFY(!selection.isActive());
    selection.start(ChatLogIdx(4));
    QVERIFY(selection.isActive());
    QVERIFY(selection.contains(ChatLogIdx(4)));
    QCOMPARE(selection.count(), 1);
    QCOMPARE(changed.count(), 1);
    // Select on a message already chosen changes nothing.
    selection.start(ChatLogIdx(4));
    QCOMPARE(changed.count(), 1);
    selection.start(ChatLogIdx(6));
    QCOMPARE(selection.count(), 2);
    selection.end();
    QVERIFY(!selection.isActive());
    QCOMPARE(selection.count(), 0);
    QCOMPARE(changed.count(), 3);
    // Ending what is not going on says nothing.
    selection.end();
    QCOMPARE(changed.count(), 3);
}

void TestChatSelection::aClickAddsOrTakesAwayAndTheLastOneEndsIt()
{
    ChatSelection selection;
    // A click outside a choice starts one.
    selection.toggle(ChatLogIdx(2));
    QVERIFY(selection.isActive());
    selection.toggle(ChatLogIdx(5));
    QCOMPARE(selection.count(), 2);
    selection.toggle(ChatLogIdx(2));
    QCOMPARE(selection.count(), 1);
    QVERIFY(!selection.contains(ChatLogIdx(2)));
    QVERIFY(selection.isActive());
    selection.toggle(ChatLogIdx(5));
    QVERIFY(!selection.isActive());
    QCOMPARE(selection.count(), 0);
}

void TestChatSelection::theChoiceIsInTheOrderOfTheConversation()
{
    ChatSelection selection;
    selection.start(ChatLogIdx(9));
    selection.toggle(ChatLogIdx(1));
    selection.toggle(ChatLogIdx(5));
    const std::vector<ChatLogIdx> expected{ChatLogIdx(1), ChatLogIdx(5), ChatLogIdx(9)};
    QVERIFY(selection.inOrder() == expected);
}

/**
 * KHANDAQ (30.11.2026, inbox #72, K-01 rule f): in a group a row relayed after newer ones stands
 * at its time (ChatWidget::standsBefore); the choice goes in that order, ties as by index.
 */
void TestChatSelection::theChoiceGoesInTheOrderTheTranscriptShows()
{
    ChatSelection selection;
    selection.start(ChatLogIdx(12));
    selection.toggle(ChatLogIdx(3));
    selection.toggle(ChatLogIdx(7));
    selection.toggle(ChatLogIdx(9));
    // Row 12 came last and stands between 3 and 7; 7 and 9 stand at one place.
    const std::map<ChatLogIdx, int> place{
        {ChatLogIdx(3), 0}, {ChatLogIdx(12), 1}, {ChatLogIdx(7), 2}, {ChatLogIdx(9), 2}};
    const auto shown = selection.inOrder([&place](ChatLogIdx idx, ChatLogIdx other) {
        return place.at(idx) < place.at(other);
    });
    const std::vector<ChatLogIdx> expected{ChatLogIdx(3), ChatLogIdx(12), ChatLogIdx(7),
                                           ChatLogIdx(9)};
    QVERIFY(shown == expected);
    // The order of the log stays what it was.
    const std::vector<ChatLogIdx> byIndex{ChatLogIdx(3), ChatLogIdx(7), ChatLogIdx(9),
                                          ChatLogIdx(12)};
    QVERIFY(selection.inOrder() == byIndex);
}

void TestChatSelection::aDeletedMessageLeavesTheChoice()
{
    ChatSelection selection;
    selection.start(ChatLogIdx(1));
    selection.toggle(ChatLogIdx(2));
    selection.forget(ChatLogIdx(7));
    QCOMPARE(selection.count(), 2);
    selection.forget(ChatLogIdx(1));
    QCOMPARE(selection.count(), 1);
    QVERIFY(selection.isActive());
    selection.forget(ChatLogIdx(2));
    QVERIFY(!selection.isActive());
}

void TestChatSelection::theBarOffersWhatEveryChosenMessageAllows()
{
    ChatSelection::Offer offer = ChatSelection::offerFor({text(true), text(false)});
    QVERIFY(offer.forward);
    QVERIFY(offer.remove);
    QVERIFY(offer.copy);
    // KHANDAQ (parity MSG-29): a file not here does not go on, but is deleted (it stops), and has
    // no words.
    offer = ChatSelection::offerFor({text(true), fileNotHere()});
    QVERIFY(!offer.forward);
    QVERIFY(offer.remove);
    QVERIFY(offer.copy);
    // Photos alone have no words to copy.
    offer = ChatSelection::offerFor({photo(), photo()});
    QVERIFY(offer.forward);
    QVERIFY(offer.remove);
    QVERIFY(!offer.copy);
    offer = ChatSelection::offerFor({});
    QVERIFY(!offer.forward && !offer.remove && !offer.copy);
}

void TestChatSelection::copyJoinsTheWordsWithABlankLine()
{
    QCOMPARE(ChatSelection::copiedText({QStringLiteral("One"), QString(), QStringLiteral("Two\nlines"),
                                        QStringLiteral("  ")}),
             QStringLiteral("One\n\nTwo\nlines"));
    QCOMPARE(ChatSelection::copiedText({}), QString());
}

QTEST_GUILESS_MAIN(TestChatSelection)
#include "chatselection_test.moc"
