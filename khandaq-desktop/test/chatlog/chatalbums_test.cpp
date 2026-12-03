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

#include "src/chatlog/chatalbums.h"
#include "src/model/air/airalbum.h"
#include "src/model/chatlogitem.h"
#include "src/model/ichatlog.h"

#include <QtTest/QtTest>

#include <vector>

namespace {
const ToxPk them(QByteArray(32, '\x11'));
const ToxPk other(QByteArray(32, '\x22'));
const qint64 t0 = 1764500000000;

/** KHANDAQ (30.11.2026): a log of rows held in memory, as the transcript reads one. */
class RowsLog final : public IChatLog
{
public:
    const ChatLogItem& at(ChatLogIdx idx) const override
    {
        return items.at(idx.get());
    }
    SearchResult searchForward(SearchPos, const QString&, const ParameterSearch&) const override
    {
        return SearchResult();
    }
    SearchResult searchBackward(SearchPos, const QString&, const ParameterSearch&) const override
    {
        return SearchResult();
    }
    ChatLogIdx getFirstIdx() const override
    {
        return ChatLogIdx(0);
    }
    ChatLogIdx getNextIdx() const override
    {
        return ChatLogIdx(items.size());
    }
    std::vector<DateChatLogIdxPair> getDateIdxs(const QDate&, size_t) const override
    {
        return {};
    }
    void addSystemMessage(const SystemMessage&) override {}
    bool isShown(ChatLogIdx idx) const override
    {
        return !gone.contains(static_cast<int>(idx.get()));
    }

    void file(const ToxPk& author, const QByteArray& id, qint64 timeMs)
    {
        ToxFile file;
        file.fileName = QStringLiteral("photo%1.jpg").arg(items.size());
        file.resumeFileId = id;
        file.direction = ToxFile::RECEIVING;
        ChatLogFile row;
        row.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
        row.file = file;
        items.emplace_back(author, QStringLiteral("them"), row);
    }

    void text(const ToxPk& author, const QString& words, qint64 timeMs,
              const QByteArray& wireId = QByteArray(), bool action = false)
    {
        Message message;
        message.isAction = action;
        message.content = words;
        message.timestamp = QDateTime::fromMSecsSinceEpoch(timeMs);
        message.wireId = wireId;
        ChatLogMessage row;
        row.state = MessageState::complete;
        row.message = message;
        items.emplace_back(author, QStringLiteral("them"), row);
    }

    std::vector<ChatLogItem> items;
    QSet<int> gone;
};

Air::Album::Tag shapeOf(int count, bool hasCaption, int videos = 0)
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray::fromHex("0102030405060708");
    tag.count = count;
    tag.videos = videos;
    tag.hasCaption = hasCaption;
    return tag;
}

QByteArray itemId(int index, int count, bool hasCaption = false, int videos = 0)
{
    Air::Album::Tag tag = shapeOf(count, hasCaption, videos);
    tag.index = index;
    return Air::Album::makeTag(tag, QByteArray(16, '\x7f'));
}

QByteArray captionId(int count)
{
    Air::Album::Tag tag = shapeOf(count, true);
    tag.index = -1;
    return Air::Album::makeTag(tag, QByteArray(16, '\x3c'));
}

std::vector<ChatLogIdx> idxs(std::initializer_list<size_t> values)
{
    std::vector<ChatLogIdx> out;
    for (const size_t value : values) {
        out.emplace_back(value);
    }
    return out;
}
} // namespace

class TestChatAlbums : public QObject
{
    Q_OBJECT

private slots:
    void itemsOfAPersonJoinAtTheEarliest();
    void theCaptionOfAPersonComesByItsTag();
    void theGroupCaptionIsThePlainTextAfterTheLastItem();
    void theGroupCaptionIsOfAConfirmedAuthor();
    void aMovingAlbumWaitsThenShowsWhatIsHere();
    void anEntryTheLogLeavesOutIsNoItem();
    void whatChangedIsWhatTheTranscriptDrawsAgain();
    void fifteenToAPersonAreOneEntry();
    void twentyInAGroupAreOneEntry();
};

/** Items in the order 2, 0, 1 by row: one grid at the earliest row by time, the others hidden. */
void TestChatAlbums::itemsOfAPersonJoinAtTheEarliest()
{
    RowsLog log;
    log.file(them, itemId(2, 3), t0 + 2000);
    log.file(them, itemId(0, 3), t0);
    log.file(them, itemId(1, 3), t0 + 1000);
    ChatAlbums albums(log, true);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 3000);

    const Air::Album::Grid* const grid = albums.gridAt(ChatLogIdx(1));
    QVERIFY(grid);
    QCOMPARE(grid->cells, (QVector<qint64>{1, 2, 0}));
    QVERIFY(!albums.gridAt(ChatLogIdx(0)));
    QVERIFY(albums.hides(ChatLogIdx(0)));
    QVERIFY(!albums.hides(ChatLogIdx(1)));
    QVERIFY(albums.hides(ChatLogIdx(2)));
    QCOMPARE(albums.anchorOf(ChatLogIdx(0)), ChatLogIdx(1));
    QCOMPARE(albums.anchorOf(ChatLogIdx(2)), ChatLogIdx(1));
    QCOMPARE(albums.gridOf(ChatLogIdx(2)), grid);
}

/** A person's caption is the text whose msgV3 id is the caption tag, wherever it stands. */
void TestChatAlbums::theCaptionOfAPersonComesByItsTag()
{
    RowsLog log;
    log.text(them, QStringLiteral("Sea"), t0 - 500, captionId(2));
    log.file(them, itemId(0, 2, true), t0);
    log.file(them, itemId(1, 2, true), t0 + 1000);
    log.text(them, QStringLiteral("and the next one"), t0 + 1500);
    ChatAlbums albums(log, true);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 2000);

    const Air::Album::Grid* const grid = albums.gridAt(ChatLogIdx(1));
    QVERIFY(grid);
    QCOMPARE(grid->caption, qint64(0));
    QVERIFY(albums.hides(ChatLogIdx(0)));
    QVERIFY(!albums.hides(ChatLogIdx(3)));
    QCOMPARE(albums.anchorOf(ChatLogIdx(0)), ChatLogIdx(1));
}

/**
 * In a group a text has no id of its sender: the caption is the author's first plain text up to
 * 5 s after the last item, and an action is none.
 */
void TestChatAlbums::theGroupCaptionIsThePlainTextAfterTheLastItem()
{
    RowsLog log;
    log.file(them, itemId(0, 2, true), t0);
    log.file(them, itemId(1, 2, true), t0 + 1000);
    log.text(them, QStringLiteral("waves"), t0 + 2000, QByteArray(), true);
    log.text(other, QStringLiteral("nice"), t0 + 2500);
    log.text(them, QStringLiteral("At the sea"), t0 + 3000);
    ChatAlbums albums(log, false);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 4000);

    const Air::Album::Grid* const grid = albums.gridAt(ChatLogIdx(0));
    QVERIFY(grid);
    QCOMPARE(grid->caption, qint64(4));
    QVERIFY(albums.hides(ChatLogIdx(4)));
    QVERIFY(!albums.hides(ChatLogIdx(2)));
    QVERIFY(!albums.hides(ChatLogIdx(3)));

    // Without the flag the same text stays a message of its own.
    RowsLog plain;
    plain.file(them, itemId(0, 2), t0);
    plain.file(them, itemId(1, 2), t0 + 1000);
    plain.text(them, QStringLiteral("At the sea"), t0 + 3000);
    ChatAlbums noCaption(plain, false);
    noCaption.refresh(ChatLogIdx(0), plain.getNextIdx(), t0 + 4000);
    QVERIFY(noCaption.gridAt(ChatLogIdx(0)));
    QCOMPARE(noCaption.gridAt(ChatLogIdx(0))->caption, qint64(-1));
    QVERIFY(!noCaption.hides(ChatLogIdx(2)));
}

/**
 * KHANDAQ (01.12.2026): a text whose author is not confirmed (K-01) is nobody's caption until its
 * author confirms it, and a photo like that is in no album of the member it names.
 */
void TestChatAlbums::theGroupCaptionIsOfAConfirmedAuthor()
{
    RowsLog log;
    log.file(them, itemId(0, 2, true), t0);
    log.file(them, itemId(1, 2, true), t0 + 1000);
    log.text(them, QStringLiteral("At the sea"), t0 + 3000);
    log.items.back().setAuthorUnconfirmed(true);
    ChatAlbums albums(log, false);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 4000);
    const Air::Album::Grid* grid = albums.gridAt(ChatLogIdx(0));
    QVERIFY(grid);
    QCOMPARE(grid->caption, qint64(-1));
    QVERIFY(!albums.hides(ChatLogIdx(2)));

    // Its author confirms it: the next reading takes it under the album.
    log.items.back().setAuthorUnconfirmed(false);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 5000);
    grid = albums.gridAt(ChatLogIdx(0));
    QVERIFY(grid);
    QCOMPARE(grid->caption, qint64(2));
    QVERIFY(albums.hides(ChatLogIdx(2)));

    // A photo nobody confirms stands apart from theirs.
    const qint64 quiet = t0 + 600000;
    RowsLog mixed;
    mixed.file(them, itemId(0, 2, true), t0);
    mixed.file(them, itemId(1, 2, true), t0 + 1000);
    mixed.items.back().setAuthorUnconfirmed(true);
    mixed.text(them, QStringLiteral("At the sea"), t0 + 3000);
    ChatAlbums apart(mixed, false);
    apart.refresh(ChatLogIdx(0), mixed.getNextIdx(), quiet);
    QVERIFY(!apart.hides(ChatLogIdx(1)));
    QVERIFY(!apart.hides(ChatLogIdx(2)));

    // Two like that are one album of nobody, without a caption.
    mixed.items.front().setAuthorUnconfirmed(true);
    apart.refresh(ChatLogIdx(0), mixed.getNextIdx(), quiet);
    grid = apart.gridAt(ChatLogIdx(0));
    QVERIFY(grid);
    QCOMPARE(grid->caption, qint64(-1));
    QVERIFY(apart.hides(ChatLogIdx(1)));
    QVERIFY(!apart.hides(ChatLogIdx(2)));
}

/**
 * Two of three items, the last moved just now: an empty cell and the time it turns quiet; 90 s
 * later the grid holds what is here.
 */
void TestChatAlbums::aMovingAlbumWaitsThenShowsWhatIsHere()
{
    RowsLog log;
    log.file(them, itemId(0, 3), t0);
    log.file(them, itemId(2, 3), t0 + 1000);
    ChatAlbums albums(log, true);
    albums.moved(ChatLogIdx(0), t0);
    albums.moved(ChatLogIdx(1), t0 + 1000);

    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 2000);
    QVERIFY(albums.gridAt(ChatLogIdx(0)));
    QCOMPARE(albums.gridAt(ChatLogIdx(0))->cells, (QVector<qint64>{0, -1, 1}));
    QCOMPARE(albums.quietAtMs(), t0 + 1000 + Air::Album::quietMs);

    const std::vector<ChatLogIdx> changed =
        albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 1000 + Air::Album::quietMs);
    QCOMPARE(albums.gridAt(ChatLogIdx(0))->cells, (QVector<qint64>{0, 1}));
    QCOMPARE(albums.gridAt(ChatLogIdx(0))->items, (QVector<qint64>{0, -1, 1}));
    QCOMPARE(albums.quietAtMs(), qint64(-1));
    QCOMPARE(changed, idxs({0}));
}

/** A row the log leaves out (deleted, cancelled) is no item: one item left draws no grid. */
void TestChatAlbums::anEntryTheLogLeavesOutIsNoItem()
{
    RowsLog log;
    log.file(them, itemId(0, 2), t0);
    log.file(them, itemId(1, 2), t0 + 1000);
    log.gone.insert(1);
    ChatAlbums albums(log, true);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 200000);
    QVERIFY(!albums.gridAt(ChatLogIdx(0)));
    QVERIFY(!albums.hides(ChatLogIdx(0)));
    QVERIFY(!albums.gridOf(ChatLogIdx(0)));
}

/**
 * refresh names the entries whose part changed: the earlier anchor when an item comes before it
 * in time, the new item, and nothing when nothing changed.
 */
void TestChatAlbums::whatChangedIsWhatTheTranscriptDrawsAgain()
{
    RowsLog log;
    log.file(them, itemId(1, 2), t0 + 1000);
    ChatAlbums albums(log, true);
    QCOMPARE(albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 200000),
             std::vector<ChatLogIdx>());

    log.file(them, itemId(0, 2), t0);
    QCOMPARE(albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 200000), idxs({0, 1}));
    QVERIFY(albums.hides(ChatLogIdx(0)));
    QVERIFY(albums.gridAt(ChatLogIdx(1)));

    QCOMPARE(albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 200000),
             std::vector<ChatLogIdx>());

    // A copy of an item: hidden, and a part of the album.
    log.file(them, itemId(0, 2), t0 + 5000);
    QCOMPARE(albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 200000), idxs({2}));
    QVERIFY(albums.hides(ChatLogIdx(2)));
    QCOMPARE(albums.anchorOf(ChatLogIdx(2)), ChatLogIdx(1));
    QCOMPARE(albums.gridAt(ChatLogIdx(1))->copies, (QVector<qint64>{2}));
}

/**
 * KHANDAQ (task 14, 03.12.2026): 15 photos and videos to a person, come in a shuffled order with
 * their caption among them, are one entry at the earliest item, its cells in index order.
 */
void TestChatAlbums::fifteenToAPersonAreOneEntry()
{
    const int order[] = {3, 0, 14, 7, 1, 12, 5, 9, 2, 11, 6, 13, 4, 10, 8};
    RowsLog log;
    QVector<qint64> rowOfIndex(15, -1);
    for (const int index : order) {
        if (index == 9) {
            log.text(them, QStringLiteral("The whole trip"), t0 + 500, captionId(15));
        }
        rowOfIndex[index] = static_cast<qint64>(log.items.size());
        log.file(them, itemId(index, 15, true, 5), t0 + 1000 * index);
    }
    const qint64 caption = 7;
    ChatAlbums albums(log, true);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 200000);

    const ChatLogIdx anchor(static_cast<size_t>(rowOfIndex.at(0)));
    const Air::Album::Grid* const grid = albums.gridAt(anchor);
    QVERIFY(grid);
    QCOMPARE(grid->shape.count, 15);
    QCOMPARE(grid->shape.videos, 5);
    QCOMPARE(grid->cells, rowOfIndex);
    QCOMPARE(grid->caption, caption);
    for (size_t row = 0; row < log.items.size(); ++row) {
        QCOMPARE(albums.hides(ChatLogIdx(row)), ChatLogIdx(row) != anchor);
        QCOMPARE(albums.anchorOf(ChatLogIdx(row)), anchor);
    }
}

/**
 * KHANDAQ (task 14, 03.12.2026): 20 in a group, 7 of them videos, with the words of another member
 * between them, one item sent again under its id, and the caption after the last: one entry, the
 * copy hidden, the words of the other member where they stand.
 */
void TestChatAlbums::twentyInAGroupAreOneEntry()
{
    RowsLog log;
    QVector<qint64> rowOfIndex(20, -1);
    QVector<qint64> theirs;
    for (int index = 0; index < 20; ++index) {
        rowOfIndex[index] = static_cast<qint64>(log.items.size());
        log.file(them, itemId(index, 20, true, 7), t0 + 600 * index);
        if (index % 6 == 5) {
            theirs.append(static_cast<qint64>(log.items.size()));
            log.text(other, QStringLiteral("nice"), t0 + 600 * index + 300);
        }
    }
    const qint64 caption = static_cast<qint64>(log.items.size());
    log.text(them, QStringLiteral("Twenty of the trip"), t0 + 600 * 19 + 2000);
    const qint64 copy = static_cast<qint64>(log.items.size());
    log.file(them, itemId(4, 20, true, 7), t0 + 60000);
    ChatAlbums albums(log, false);
    albums.refresh(ChatLogIdx(0), log.getNextIdx(), t0 + 200000);

    const Air::Album::Grid* const grid = albums.gridAt(ChatLogIdx(0));
    QVERIFY(grid);
    QCOMPARE(grid->shape.count, 20);
    QCOMPARE(grid->shape.videos, 7);
    QCOMPARE(grid->cells, rowOfIndex);
    QCOMPARE(grid->caption, caption);
    QCOMPARE(grid->copies, QVector<qint64>{copy});
    for (size_t row = 1; row < log.items.size(); ++row) {
        QCOMPARE(albums.hides(ChatLogIdx(row)), !theirs.contains(static_cast<qint64>(row)));
    }
}

QTEST_GUILESS_MAIN(TestChatAlbums)
#include "chatalbums_test.moc"
