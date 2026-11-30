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

// KHANDAQ (30.11.2026, inbox #72, K-01 rule f): the order a transcript shows the entries of its log
// in (DisplayOrder): a group's by their time, then their index, a row relayed after newer ones
// among those of its time; any other conversation's as they came. The places are found from the
// end back, no further than asked, and stay as they are found.

#include "src/chatlog/displayorder.h"
#include "src/core/icoreidhandler.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/sessionchatlog.h"

#include <QtTest/QtTest>

#include <algorithm>
#include <limits>
#include <memory>
#include <random>
#include <tuple>
#include <vector>

namespace {

ToxPk keyOf(uint8_t fill)
{
    uint8_t bytes[ToxPk::size];
    std::fill(std::begin(bytes), std::end(bytes), fill);
    return ToxPk(bytes);
}

class SelfIdHandler : public ICoreIdHandler
{
public:
    ToxId getSelfId() const override
    {
        std::terminate();
        return ToxId();
    }

    ToxPk getSelfPublicKey() const override
    {
        return keyOf(0x05);
    }

    QString getUsername() const override
    {
        return QStringLiteral("Isa");
    }
};

/**
 * A log as the transcript reads it, which notes the entries read: the newest time of some entries
 * it gives without reading them, as a history does (ChatHistory::newestTimeIn).
 */
class ReadLog : public IChatLog
{
public:
    explicit ReadLog(const SessionChatLog& inner_)
        : inner{inner_}
    {
    }

    const ChatLogItem& at(ChatLogIdx idx) const override
    {
        lowestRead = std::min(lowestRead, idx);
        ++reads;
        return inner.at(idx);
    }
    SearchResult searchForward(SearchPos startIdx, const QString& phrase,
                               const ParameterSearch& parameter) const override
    {
        return inner.searchForward(startIdx, phrase, parameter);
    }
    SearchResult searchBackward(SearchPos startIdx, const QString& phrase,
                                const ParameterSearch& parameter) const override
    {
        return inner.searchBackward(startIdx, phrase, parameter);
    }
    ChatLogIdx getFirstIdx() const override
    {
        return inner.getFirstIdx();
    }
    ChatLogIdx getNextIdx() const override
    {
        return inner.getNextIdx();
    }
    std::vector<DateChatLogIdxPair> getDateIdxs(const QDate& startDate,
                                                size_t maxDates) const override
    {
        return inner.getDateIdxs(startDate, maxDates);
    }
    void addSystemMessage(const SystemMessage& message) override
    {
        std::ignore = message;
    }
    qint64 newestTimeIn(ChatLogIdx first, ChatLogIdx end) const override
    {
        return inner.newestTimeIn(first, end);
    }

    void forget()
    {
        lowestRead = ChatLogIdx(std::numeric_limits<size_t>::max());
        reads = 0;
    }

    mutable ChatLogIdx lowestRead{std::numeric_limits<size_t>::max()};
    mutable size_t reads = 0;

private:
    const SessionChatLog& inner;
};

constexpr qint64 minute = 60000LL;
/** 28.11.2026, 09:00 UTC. */
constexpr qint64 base = 1795856400000LL;

} // namespace

class TestDisplayOrder : public QObject
{
    Q_OBJECT

private slots:
    void init();

    void byIndexAPlaceIsTheIndex();
    void aGroupWhoseTimesGoUpStandsByIndex();
    void aRelayedRowStandsAmongTheEntriesOfItsTime();
    void aRowOlderThanThoseNotReadWaitsForThem();
    void aRowAtTheTimeOfTheNewestNotReadJoinsWithIt();
    void theOrderReadsBackOnlyAsFarAsAsked();
    void placesFoundStayAndANewEntryMovesThoseAfter();
    void theFloorLeavesOutTheEntriesBeforeIt();
    void anyTimesGiveTheOrderOfTimeThenIndex();

private:
    ChatLogIdx said(qint64 timeMs);
    /** The entries from floor on, by their time, then their index. */
    std::vector<ChatLogIdx> byTime(ChatLogIdx floor = ChatLogIdx(0)) const;
    /** The entries of order, place by place. */
    static std::vector<ChatLogIdx> wholeOrder(const DisplayOrder& order);

    SelfIdHandler idHandler;
    std::unique_ptr<FriendList> friendList;
    std::unique_ptr<GroupList> groupList;
    std::unique_ptr<SessionChatLog> inner;
    std::unique_ptr<ReadLog> log;
    /** The time of each entry said, by its index. */
    std::vector<qint64> times;
    const ToxPk maryam = keyOf(0x11);
};

void TestDisplayOrder::init()
{
    log.reset();
    friendList.reset(new FriendList());
    groupList.reset(new GroupList());
    inner.reset(new SessionChatLog(idHandler, *friendList, *groupList));
    log.reset(new ReadLog(*inner));
    times.clear();
}

ChatLogIdx TestDisplayOrder::said(qint64 timeMs)
{
    const ChatLogIdx idx = inner->getNextIdx();
    Message message;
    message.content = QStringLiteral("Entry %1").arg(idx.get());
    message.isAction = false;
    message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
    inner->onMessageReceived(maryam, message);
    times.push_back(timeMs);
    return idx;
}

std::vector<ChatLogIdx> TestDisplayOrder::byTime(ChatLogIdx floor) const
{
    std::vector<ChatLogIdx> entries;
    for (ChatLogIdx i = floor; i < inner->getNextIdx(); ++i) {
        entries.push_back(i);
    }
    const std::vector<qint64>& of = times;
    std::stable_sort(entries.begin(), entries.end(), [&of](ChatLogIdx a, ChatLogIdx b) {
        return of[a.get()] < of[b.get()];
    });
    return entries;
}

std::vector<ChatLogIdx> TestDisplayOrder::wholeOrder(const DisplayOrder& order)
{
    std::vector<ChatLogIdx> entries;
    for (DisplayPos pos = order.begin(); pos < order.end(); ++pos) {
        entries.push_back(order.idxAt(pos));
    }
    return entries;
}

/** A chat with one person: whatever the times, a place is the index, and nothing is read. */
void TestDisplayOrder::byIndexAPlaceIsTheIndex()
{
    for (int i = 0; i < 50; ++i) {
        said(base + ((i * 37) % 50) * minute);
    }
    DisplayOrder order(*log, false);
    log->forget();
    QVERIFY(!order.byTime());
    QCOMPARE(order.begin(), DisplayPos(0));
    QCOMPARE(order.end(), DisplayPos(50));
    for (size_t i = 0; i < 50; ++i) {
        QCOMPARE(order.idxAt(DisplayPos(i)), ChatLogIdx(i));
        QCOMPARE(order.posOf(ChatLogIdx(i)), DisplayPos(i));
        QVERIFY(order.placed(ChatLogIdx(i)));
    }
    QVERIFY(order.standsBefore(ChatLogIdx(3), ChatLogIdx(4)));
    QVERIFY(!order.standsBefore(ChatLogIdx(4), ChatLogIdx(3)));
    QVERIFY(order.waiting().empty());
    QCOMPARE(order.readFrom(), ChatLogIdx(0));
    QCOMPARE(order.placedBegin(), DisplayPos(0));
    QCOMPARE(order.clampedAdd(DisplayPos(10), -20), DisplayPos(0));
    QCOMPARE(order.clampedAdd(DisplayPos(10), 5), DisplayPos(15));
    QCOMPARE(order.clampedAdd(DisplayPos(40), 20), DisplayPos(50));
    QCOMPARE(log->reads, size_t{0});
}

/**
 * A group whose entries came in the order of their time, some at one time: the order of the
 * transcript is the order they came in, as it was before.
 */
void TestDisplayOrder::aGroupWhoseTimesGoUpStandsByIndex()
{
    for (int i = 0; i < 450; ++i) {
        said(base + (i / 3) * minute);
    }
    DisplayOrder order(*log, true);
    QVERIFY(order.byTime());
    QCOMPARE(order.begin(), DisplayPos(0));
    QCOMPARE(order.end(), DisplayPos(450));
    for (size_t back = 1; back <= 450; ++back) {
        const size_t i = 450 - back;
        QCOMPARE(order.idxAt(DisplayPos(i)), ChatLogIdx(i));
        QCOMPARE(order.posOf(ChatLogIdx(i)), DisplayPos(i));
    }
    QVERIFY(order.waiting().empty());
    // Live ones after: at the end, as they come.
    for (int i = 0; i < 5; ++i) {
        const ChatLogIdx live = said(base + 200 * minute);
        QCOMPARE(order.end(), DisplayPos(live.get() + 1));
        QCOMPARE(order.posOf(live), DisplayPos(live.get()));
    }
    for (size_t i = 0; i < 455; ++i) {
        QCOMPARE(order.idxAt(DisplayPos(i)), ChatLogIdx(i));
    }
}

/**
 * A row relayed after the live ones stands after the last entry before its time; one at the time of
 * another after it, which came first.
 */
void TestDisplayOrder::aRelayedRowStandsAmongTheEntriesOfItsTime()
{
    for (int i = 0; i < 300; ++i) {
        said(base + i * minute);
    }
    DisplayOrder order(*log, true);
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(299));

    const ChatLogIdx relayed = said(base + 150 * minute + 30000);
    QCOMPARE(order.end(), DisplayPos(301));
    QCOMPARE(order.posOf(relayed), DisplayPos(151));
    QCOMPARE(order.idxAt(DisplayPos(150)), ChatLogIdx(150));
    QCOMPARE(order.idxAt(DisplayPos(151)), relayed);
    QCOMPARE(order.idxAt(DisplayPos(152)), ChatLogIdx(151));
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(299));
    QVERIFY(order.standsBefore(relayed, ChatLogIdx(151)));
    QVERIFY(order.standsBefore(ChatLogIdx(150), relayed));

    const ChatLogIdx tied = said(base + 10 * minute);
    QCOMPARE(order.posOf(tied), DisplayPos(11));
    QCOMPARE(order.idxAt(DisplayPos(10)), ChatLogIdx(10));
    QVERIFY(order.standsBefore(ChatLogIdx(10), tied));
    QCOMPARE(wholeOrder(order), byTime());
    for (DisplayPos pos = order.begin(); pos < order.end(); ++pos) {
        QCOMPARE(order.posOf(order.idxAt(pos)), pos);
    }
}

/**
 * A row relayed from before the entries the order has not read yet waits, placed nowhere, until
 * the order reaches back to its time; so does it when the order starts after it came, as after a
 * restart.
 */
void TestDisplayOrder::aRowOlderThanThoseNotReadWaitsForThem()
{
    for (int i = 0; i < 1000; ++i) {
        said(base + i * minute);
    }
    DisplayOrder order(*log, true);
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(999));
    const ChatLogIdx relayed = said(base + 100 * minute + 30000);
    QVERIFY(!order.placed(relayed));
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(999));
    QCOMPARE(order.idxAt(order.end() - 2), ChatLogIdx(998));
    QVERIFY(!order.placed(relayed));
    const std::vector<ChatLogIdx> waiting = order.waiting();
    QVERIFY(std::find(waiting.begin(), waiting.end(), relayed) != waiting.end());

    QCOMPARE(order.posOf(relayed), DisplayPos(101));
    QVERIFY(order.placed(relayed));
    QVERIFY(order.waiting().empty());
    QCOMPARE(order.idxAt(DisplayPos(101)), relayed);
    QCOMPARE(order.idxAt(DisplayPos(1000)), ChatLogIdx(999));
    QCOMPARE(wholeOrder(order), byTime());

    DisplayOrder restarted(*log, true);
    QCOMPARE(restarted.idxAt(restarted.end() - 1), ChatLogIdx(999));
    QVERIFY(!restarted.placed(relayed));
    QCOMPARE(wholeOrder(restarted), byTime());
}

/**
 * A row relayed at the very time of the newest entry not read yet stands right after it: it is
 * placed as soon as the order reaches back to that entry, not later.
 */
void TestDisplayOrder::aRowAtTheTimeOfTheNewestNotReadJoinsWithIt()
{
    for (int i = 0; i < 300; ++i) {
        said(base + i * minute);
    }
    DisplayOrder order(*log, true);
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(299));
    const ChatLogIdx relayed = said(base + 99 * minute);
    QVERIFY(!order.placed(relayed));
    // Back to the entry at 100: the newest not read is the one at 99, of the time of the row.
    QCOMPARE(order.idxAt(DisplayPos(150)), ChatLogIdx(149));
    QCOMPARE(order.readFrom(), ChatLogIdx(100));
    QVERIFY(order.placed(relayed));
    QVERIFY(order.waiting().empty());
    QCOMPARE(order.placedBegin(), DisplayPos(100));
    QCOMPARE(order.idxAt(DisplayPos(100)), relayed);
    QCOMPARE(order.readFrom(), ChatLogIdx(100));
    QCOMPARE(wholeOrder(order), byTime());
}

/** The last places read the last entries of the log; one further back reads as far as it. */
void TestDisplayOrder::theOrderReadsBackOnlyAsFarAsAsked()
{
    for (int i = 0; i < 1000; ++i) {
        said(base + i * minute);
    }
    DisplayOrder order(*log, true);
    log->forget();
    QCOMPARE(order.end(), DisplayPos(1000));
    QCOMPARE(log->reads, size_t{0});
    QCOMPARE(order.idxAt(order.end() - 1), ChatLogIdx(999));
    QVERIFY(log->lowestRead >= ChatLogIdx(1000 - DisplayOrder::readAhead));
    QCOMPARE(order.posOf(ChatLogIdx(950)), DisplayPos(950));
    QVERIFY(log->lowestRead >= ChatLogIdx(1000 - DisplayOrder::readAhead));
    QCOMPARE(order.idxAt(DisplayPos(500)), ChatLogIdx(500));
    QVERIFY(log->lowestRead <= ChatLogIdx(500));
    QVERIFY(log->lowestRead >= ChatLogIdx(500 - DisplayOrder::readAhead));
    QVERIFY(log->reads <= 600);
}

/**
 * The places found stay as the order reaches further back; a row relayed among them moves those
 * after it by one, and a live one moves none.
 */
void TestDisplayOrder::placesFoundStayAndANewEntryMovesThoseAfter()
{
    for (int i = 0; i < 300; ++i) {
        said(base + i * minute);
    }
    const ChatLogIdx early = said(base + 20 * minute + 30000);
    DisplayOrder order(*log, true);
    std::vector<DisplayPos> places;
    for (size_t i = 250; i < 300; ++i) {
        places.push_back(order.posOf(ChatLogIdx(i)));
    }
    QCOMPARE(order.idxAt(order.begin()), ChatLogIdx(0));
    QCOMPARE(order.posOf(early), DisplayPos(21));
    for (size_t i = 250; i < 300; ++i) {
        QCOMPARE(order.posOf(ChatLogIdx(i)), places[i - 250]);
    }

    const ChatLogIdx relayed = said(base + 260 * minute + 30000);
    for (size_t i = 250; i < 300; ++i) {
        QCOMPARE(order.posOf(ChatLogIdx(i)), places[i - 250] + (i > 260 ? 1 : 0));
    }
    QCOMPARE(order.posOf(relayed), places[260 - 250] + 1);

    const ChatLogIdx live = said(base + 400 * minute);
    QCOMPARE(order.posOf(live), order.end() - 1);
    for (size_t i = 250; i < 300; ++i) {
        QCOMPARE(order.posOf(ChatLogIdx(i)), places[i - 250] + (i > 260 ? 1 : 0));
    }
    QCOMPARE(wholeOrder(order), byTime());
}

/** The entries before a clear are out of the order: it starts at the first after them. */
void TestDisplayOrder::theFloorLeavesOutTheEntriesBeforeIt()
{
    for (int i = 0; i < 300; ++i) {
        said(base + i * minute);
    }
    DisplayOrder group(*log, true);
    DisplayOrder person(*log, false);
    QCOMPARE(group.idxAt(group.end() - 1), ChatLogIdx(299));
    group.setFloor(ChatLogIdx(200));
    person.setFloor(ChatLogIdx(200));
    QCOMPARE(group.begin(), DisplayPos(200));
    QCOMPARE(person.begin(), DisplayPos(200));
    QCOMPARE(group.end(), DisplayPos(300));
    QCOMPARE(group.clampedAdd(DisplayPos(250), -100), DisplayPos(200));
    QCOMPARE(person.clampedAdd(DisplayPos(250), -100), DisplayPos(200));
    QCOMPARE(group.clampedAdd(DisplayPos(250), 100), DisplayPos(300));

    // Relayed from before every entry after the floor: the first of the group, the last with one
    // person.
    const ChatLogIdx relayed = said(base + 10 * minute);
    QCOMPARE(group.posOf(relayed), DisplayPos(200));
    QCOMPARE(group.idxAt(DisplayPos(200)), relayed);
    QCOMPARE(group.idxAt(DisplayPos(201)), ChatLogIdx(200));
    QCOMPARE(person.posOf(relayed), DisplayPos(300));
    QCOMPARE(wholeOrder(group), byTime(ChatLogIdx(200)));

    group.setFloor(ChatLogIdx(0));
    QCOMPARE(group.begin(), DisplayPos(0));
    QCOMPARE(group.posOf(relayed), DisplayPos(11));
    QCOMPARE(wholeOrder(group), byTime());
}

/**
 * Live entries and rows relayed at any time, the order asked here and there between them: the
 * places found are the last of the order of time, then index, and all of them are that order.
 */
void TestDisplayOrder::anyTimesGiveTheOrderOfTimeThenIndex()
{
    std::mt19937 random(20261130u);
    for (int round = 0; round < 40; ++round) {
        init();
        qint64 now = base;
        std::unique_ptr<DisplayOrder> order;
        const int count = 50 + static_cast<int>(random() % 400);
        for (int i = 0; i < count; ++i) {
            const unsigned kind = random() % 10;
            if (kind < 7 || inner->getNextIdx() == ChatLogIdx(0)) {
                now += static_cast<qint64>(random() % 3) * minute;
                said(now);
            } else {
                // Relayed: up to 200 minutes back, sometimes at the very time of an entry.
                const qint64 back = static_cast<qint64>(random() % 200) * minute
                                    + (kind == 9 ? 0 : static_cast<qint64>(random() % 60000));
                said(now - back);
            }
            if (!order && random() % 50 == 0) {
                order.reset(new DisplayOrder(*log, true));
            }
            if (!order || random() % 4 != 0) {
                continue;
            }
            const DisplayPos end = order->end();
            const size_t size = end - order->begin();
            if (random() % 2 == 0) {
                const size_t back = 1 + random() % std::min<size_t>(size, 150);
                std::ignore = order->idxAt(end - back);
            } else {
                std::ignore = order->posOf(ChatLogIdx(end.get() - 1 - random() % size));
            }
            // What is placed is the end of the order, whole.
            const std::vector<ChatLogIdx> expected = byTime();
            for (DisplayPos pos = order->placedBegin(); pos < order->end(); ++pos) {
                QCOMPARE(order->idxAt(pos), expected[pos.get()]);
            }
        }
        if (!order) {
            order.reset(new DisplayOrder(*log, true));
        }
        QCOMPARE(wholeOrder(*order), byTime());
        for (DisplayPos pos = order->begin(); pos < order->end(); ++pos) {
            QCOMPARE(order->posOf(order->idxAt(pos)), pos);
        }
        DisplayOrder restarted(*log, true);
        QCOMPARE(wholeOrder(restarted), byTime());
    }
}

QTEST_GUILESS_MAIN(TestDisplayOrder)
#include "displayorder_test.moc"
