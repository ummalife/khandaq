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


// KHANDAQ (inbox #114): the search of a conversation by docs/CHAT-SEARCH.md (Air::ChatSearch, Air::ChatSearchFolding)
// against every case of tools/chat-search/chat_search_vectors.json, read where the repository keeps it, as iOS's
// ChatSearchVectorsTests and Android's tests read it: the white space, the folding, the places, the messages found.
#include "src/model/air/airchatsearch.h"
#include "src/model/air/airchatsearchfolding.h"
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>
#ifndef KHANDAQ_CHAT_SEARCH_VECTORS
#error "KHANDAQ_CHAT_SEARCH_VECTORS names tools/chat-search/chat_search_vectors.json (Testing.cmake)"
#endif

namespace {
QJsonObject vectors()
{
    QFile file(qEnvironmentVariable("KHANDAQ_CHAT_SEARCH_VECTORS",
                                    QStringLiteral(KHANDAQ_CHAT_SEARCH_VECTORS)));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}
} // namespace

class TestAirChatSearch : public QObject
{
    Q_OBJECT
private slots:
    void theWhiteSpaceIsUnicodes();
    void lettersFoldByTheTableWhateverTheSystem();
    void theTableFoldsWhatTheSystemDoesNotKnow();
    void everyQueryFindsItsPlaces();
    void theMessagesAreFoundTheNewestFirst();
    void aCorpusStandsAsTheTranscriptDoes();
    void aCancelledLookGivesUp();
    void theStepsSayWhereTheyStand();
};

void TestAirChatSearch::theWhiteSpaceIsUnicodes()
{
    const QJsonArray kept = vectors().value(QStringLiteral("whiteSpace")).toArray();
    QCOMPARE(kept.size(), 25);
    for (const QJsonValue& one : kept) {
        QVERIFY2(Air::ChatSearch::isWhiteSpace(static_cast<char32_t>(one.toInt())),
                 qPrintable(QString::number(one.toInt(), 16)));
    }
    QVERIFY(!Air::ChatSearch::isWhiteSpace(U'a'));
    QVERIFY(!Air::ChatSearch::isWhiteSpace(0x200B)); // a zero width space is no white space
}

void TestAirChatSearch::lettersFoldByTheTableWhateverTheSystem()
{
    const QJsonArray cases = vectors().value(QStringLiteral("fold")).toArray();
    QVERIFY(cases.size() >= 20);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString a = one.value(QStringLiteral("a")).toString();
        const QString b = one.value(QStringLiteral("b")).toString();
        const bool same = Air::ChatSearchFolding::fold(a) == Air::ChatSearchFolding::fold(b);
        QVERIFY2(same == one.value(QStringLiteral("same")).toBool(), qPrintable(a + QStringLiteral(" and ") + b));
    }
}

/**
 * Section 2, rule 3: "a client folds by this table, not by its system, wherever the two differ". Qt 5.15 has the
 * letters of Unicode 13; the table, those of 15.1: the capitals of Unicode 14 (Vithkuqi past the Basic Multilingual
 * Plane, a Glagolitic letter, an old Polish o) fold here all the same, a surrogate pair to a surrogate pair.
 */
void TestAirChatSearch::theTableFoldsWhatTheSystemDoesNotKnow()
{
    const QString vithkuqiCapital = QString::fromUcs4(U"\U00010570");
    const QString vithkuqiSmall = QString::fromUcs4(U"\U00010597");
    QCOMPARE(Air::ChatSearchFolding::fold(vithkuqiCapital), vithkuqiSmall);
    QCOMPARE(Air::ChatSearchFolding::fold(QString::fromUcs4(U"Ⱟ")), QString::fromUcs4(U"ⱟ"));
    QCOMPARE(Air::ChatSearchFolding::fold(QString::fromUcs4(U"Ꟁ")), QString::fromUcs4(U"ꟁ"));
    // In words: each place in UTF-16 code units, two for a letter past the plane.
    const QString words = QStringLiteral("a ") + vithkuqiCapital + QStringLiteral(" b ") + vithkuqiSmall;
    QCOMPARE(Air::ChatSearch::places(vithkuqiSmall, words), (QVector<QPair<int, int>>{{2, 2}, {7, 2}}));
    // A surrogate left alone stays as it is, and so does the length.
    const QString lone = QStringLiteral("A") + QChar(0xD801) + QStringLiteral("B");
    QCOMPARE(Air::ChatSearchFolding::fold(lone), QStringLiteral("a") + QChar(0xD801) + QStringLiteral("b"));
}

void TestAirChatSearch::everyQueryFindsItsPlaces()
{
    const QJsonArray cases = vectors().value(QStringLiteral("match")).toArray();
    QVERIFY(cases.size() >= 20);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QByteArray name = one.value(QStringLiteral("name")).toString().toUtf8();
        const QString query = one.value(QStringLiteral("query")).toString();
        const QString words = one.value(QStringLiteral("words")).toString();
        const QJsonValue expected = one.value(QStringLiteral("places"));
        if (expected.isNull()) {
            QVERIFY2(Air::ChatSearch::queryOf(query).isEmpty(), name.constData());
            QVERIFY2(Air::ChatSearch::places(query, words).isEmpty(), name.constData());
            continue;
        }
        QVERIFY2(!Air::ChatSearch::queryOf(query).isEmpty(), name.constData());
        QVector<QPair<int, int>> want;
        for (const QJsonValue& place : expected.toArray()) {
            const QJsonArray two = place.toArray();
            want.append(qMakePair(two.at(0).toInt(), two.at(1).toInt()));
        }
        QVERIFY2(Air::ChatSearch::places(query, words) == want, name.constData());
    }
}

void TestAirChatSearch::theMessagesAreFoundTheNewestFirst()
{
    const QJsonObject all = vectors();
    const QString counter = all.value(QStringLiteral("words")).toObject().value(QStringLiteral("counter")).toString();
    QCOMPARE(counter, QStringLiteral("%1 of %2"));
    const QJsonArray cases = all.value(QStringLiteral("steps")).toArray();
    QVERIFY(cases.size() >= 5);
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString query = one.value(QStringLiteral("query")).toString();
        const QJsonArray messages = one.value(QStringLiteral("messages")).toArray();
        // As the client looks through a conversation: its log the oldest first, a line of the service never in it
        // (IChatLog::searchedWords), the older part of it held by a history, not the log, or nothing of it; a person's
        // transcript, then a group's, by the time of each.
        for (const int unheldCount : {0, (messages.size() + 1) / 2}) {
            for (const bool byTime : {false, true}) {
                const QByteArray name = QStringLiteral("%1, %2 not held%3")
                                            .arg(one.value(QStringLiteral("name")).toString())
                                            .arg(unheldCount)
                                            .arg(byTime ? QStringLiteral(", by time") : QString())
                                            .toUtf8();
                QVector<Air::ChatSearch::Entry> unheld;
                QVector<Air::ChatSearch::Entry> held;
                QVector<int> indexOf;
                for (int index = messages.size() - 1; index >= 0; --index) {
                    const QJsonObject message = messages.at(index).toObject();
                    if (message.value(QStringLiteral("kind")).toString() == QStringLiteral("service")) {
                        continue;
                    }
                    const int logIndex = messages.size() - 1 - index;
                    Air::ChatSearch::Entry entry;
                    entry.timeMs = 1000 * logIndex;
                    entry.held = logIndex >= unheldCount;
                    // A row of the history counts apart from the indexes of the log.
                    entry.order = entry.held ? logIndex : 5000 + logIndex;
                    entry.words = message.value(QStringLiteral("words")).toString();
                    (entry.held ? held : unheld).append(entry);
                    indexOf.append(index);
                }
                QVERIFY2(Air::ChatSearch::fold(unheld, {}), name.constData());
                QVERIFY2(Air::ChatSearch::fold(held, {}), name.constData());
                const Air::ChatSearch::Corpus corpus = Air::ChatSearch::corpusOf(unheld, held, byTime);
                QVector<int> places;
                QVERIFY2(Air::ChatSearch::find(corpus, query, {}, &places), name.constData());
                QList<int> found;
                for (const int place : places) {
                    found.append(indexOf.at(place));
                }
                const QJsonValue expect = one.value(QStringLiteral("expect"));
                if (expect.isNull()) {
                    QVERIFY2(Air::ChatSearch::queryOf(query).isEmpty(), name.constData());
                    QVERIFY2(found.isEmpty(), name.constData());
                    continue;
                }
                if (expect.isString()) {
                    QVERIFY2(found.isEmpty(), name.constData());
                    continue;
                }
                QList<int> want;
                for (const QJsonValue& index : expect.toObject().value(QStringLiteral("found")).toArray()) {
                    want.append(index.toInt());
                }
                QVERIFY2(found == want, name.constData());
                const QJsonArray counters = expect.toObject().value(QStringLiteral("counter")).toArray();
                for (int place = 0; place < counters.size(); ++place) {
                    QCOMPARE(counter.arg(place + 1).arg(found.size()), counters.at(place).toString());
                }
            }
        }
    }
}

namespace {
Air::ChatSearch::Entry entryOf(qint64 timeMs, qint64 order, bool held, const QString& words)
{
    Air::ChatSearch::Entry entry;
    entry.timeMs = timeMs;
    entry.order = order;
    entry.held = held;
    entry.words = words;
    return entry;
}

QStringList wordsOf(const Air::ChatSearch::Corpus& corpus)
{
    QStringList words;
    for (const Air::ChatSearch::Entry& entry : corpus) {
        words.append(entry.words);
    }
    return words;
}
} // namespace

/**
 * A person's transcript stands its entries as they came: the history's before the log's; a group's by their time, then
 * as they came (DisplayOrder): a row a member relayed late stands at its time, among the history's rows too.
 */
void TestAirChatSearch::aCorpusStandsAsTheTranscriptDoes()
{
    const QVector<Air::ChatSearch::Entry> unheld{entryOf(300, 10, false, QStringLiteral("row 10")),
                                                 entryOf(100, 11, false, QStringLiteral("row 11")),
                                                 entryOf(400, 12, false, QStringLiteral("row 12"))};
    const QVector<Air::ChatSearch::Entry> held{entryOf(500, 3, true, QStringLiteral("entry 3")),
                                               entryOf(200, 4, true, QStringLiteral("entry 4")),
                                               entryOf(400, 5, true, QStringLiteral("entry 5")),
                                               entryOf(600, 6, true, QStringLiteral("entry 6"))};
    QCOMPARE(wordsOf(Air::ChatSearch::corpusOf(unheld, held, false)),
             QStringList({QStringLiteral("row 10"), QStringLiteral("row 11"), QStringLiteral("row 12"),
                          QStringLiteral("entry 3"), QStringLiteral("entry 4"), QStringLiteral("entry 5"),
                          QStringLiteral("entry 6")}));
    // By time; at one time a row of the history before an entry of the log.
    const Air::ChatSearch::Corpus group = Air::ChatSearch::corpusOf(unheld, held, true);
    QCOMPARE(wordsOf(group), QStringList({QStringLiteral("row 11"), QStringLiteral("entry 4"), QStringLiteral("row 10"),
                                          QStringLiteral("row 12"), QStringLiteral("entry 5"), QStringLiteral("entry 3"),
                                          QStringLiteral("entry 6")}));
    for (int at = 1; at < group.size(); ++at) {
        QVERIFY(Air::ChatSearch::standsBefore(group.at(at - 1), group.at(at), true));
        QVERIFY(!Air::ChatSearch::standsBefore(group.at(at), group.at(at - 1), true));
    }
    // The newest first: in a group, the newest by time.
    QVector<int> found;
    QVERIFY(Air::ChatSearch::find(group, QStringLiteral("ENTRY"), {}, &found));
    QCOMPARE(found, QVector<int>({6, 5, 4, 1}));
}

void TestAirChatSearch::aCancelledLookGivesUp()
{
    QVector<Air::ChatSearch::Entry> entries;
    for (int i = 0; i < 1000; ++i) {
        entries.append(entryOf(i, i, true, QStringLiteral("Needle %1").arg(i)));
    }
    const std::function<bool()> cancelled = [] { return true; };
    QVector<Air::ChatSearch::Entry> kept = entries;
    QVERIFY(!Air::ChatSearch::fold(kept, cancelled));
    QVector<int> found{7};
    QVERIFY(!Air::ChatSearch::find(entries, QStringLiteral("needle"), cancelled, &found));
    QVERIFY(found.isEmpty());
    QVERIFY(Air::ChatSearch::fold(entries, [] { return false; }));
    QVERIFY(Air::ChatSearch::find(entries, QStringLiteral("needle"), [] { return false; }, &found));
    QCOMPARE(found.size(), 1000);
    QCOMPARE(found.first(), 999);
    // A query that looks for nothing finds nothing, and is no cancelled look.
    QVERIFY(Air::ChatSearch::find(entries, QStringLiteral(" 　"), cancelled, &found));
    QVERIFY(found.isEmpty());
}

void TestAirChatSearch::theStepsSayWhereTheyStand()
{
    Air::ChatSearch::Steps steps;
    QVERIFY(!steps.saysNothingFound());
    QVERIFY(!steps.canGoOlder());
    QVERIFY(!steps.canGoNewer());
    steps.hasQuery = true;
    steps.looking = true;
    // Nothing is said while it is looked for.
    QVERIFY(!steps.saysNothingFound());
    steps.looking = false;
    QVERIFY(steps.saysNothingFound());
    steps.count = 3;
    steps.current = 0;
    QVERIFY(!steps.saysNothingFound());
    QVERIFY(steps.canGoOlder());
    QVERIFY(!steps.canGoNewer());
    steps.current = 2;
    QVERIFY(!steps.canGoOlder());
    QVERIFY(steps.canGoNewer());
    // Found as they came, after none was: up goes to the newest.
    steps.current = -1;
    QVERIFY(steps.canGoOlder());
    QVERIFY(!steps.canGoNewer());
}

QTEST_GUILESS_MAIN(TestAirChatSearch)
#include "airchatsearch_test.moc"
