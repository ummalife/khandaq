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

#include "src/model/air/airreplytarget.h"

#include <QtTest/QtTest>

using namespace Air;

namespace {
const QString me =
    QStringLiteral("A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1AAAA0001");
const QString person =
    QStringLiteral("B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002");
const QString peerX =
    QStringLiteral("C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003");
const QString peerY =
    QStringLiteral("D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004");
constexpr qint64 t0 = 1795870000000LL;
constexpr qint64 hour = 3600000LL;

QString tail(const QString& key)
{
    return keyTail(key);
}

/** The head of a reply as readReplyHead gives it: the tail stands in authorKey. */
ReplyMeta head(qint64 localId, const QString& authorTail, qint64 timeMs, const QString& quote)
{
    ReplyMeta meta;
    meta.localId = localId;
    meta.authorKey = authorTail;
    meta.timeMs = timeMs;
    meta.authorName = QStringLiteral("someone");
    meta.words = quote;
    return meta;
}

ReplyRow row(qint64 localId, const QString& author, qint64 sentMs, qint64 receivedMs,
             const QString& words)
{
    ReplyRow made;
    made.localId = localId;
    made.authorTail = tail(author);
    made.sentMs = sentMs;
    made.receivedMs = receivedMs;
    made.words = words;
    return made;
}

DeletedTarget deletion(const QString& author, qint64 timeMs)
{
    DeletedTarget made;
    made.authorTail = tail(author);
    made.timeMs = timeMs;
    return made;
}
} // namespace

/**
 * KHANDAQ (28.11.2026, owner item 2): the cases of Android's ReplyTargetMatcherTest (abfe15f3),
 * the same inputs giving the same answers, and the quote of a message deleted here (inbox #10).
 * The rows of a chat with one person name the person as the author of what came in and us of
 * what we sent; those of a group, each member by the key the group knows them by.
 */
class TestAirReplyTarget : public QObject
{
    Q_OBJECT

private slots:
    void theQuoteOverThePersonsReplyFindsOurMessage();
    void theQuoteOfThePersonsOwnMessageFindsItWhoeverWroteTheTail();
    void aMessageThePersonGotLateIsFoundByItsArrival();
    void aGroupMessageThatCameLateIsFoundByItsSending();
    void aGroupMessageDatedHoursApartIsFoundByItsWords();
    void theAuthorOutranksSomeoneElseAtTheSameTime();
    void theNearestOfTheSameWordsWins();
    void onTheRepliersDeviceItsIdCountsWhenTheTimeAgrees();
    void aQuoteCutShortNamesTheMessageByItsStart();
    void theWordsAreComparedOnOneLine();
    void aQuoteOfAMessageDeletedHereSaysSo();
    void aMessageStillHereOutranksADeletion();
    void whatIsFoundNearTheTimeSettlesItOrNot();
    void theMessagesNearTheTimeFirstFindWhatAllOfThemFind();
};

void TestAirReplyTarget::theQuoteOverThePersonsReplyFindsOurMessage()
{
    const QVector<ReplyRow> chat{row(11, me, t0, 0, QStringLiteral("good morning")),
                                 row(12, person, t0 + 1000, t0 + 1200, QStringLiteral("morning!")),
                                 row(13, me, t0 + 60000, t0 + 61000,
                                     QStringLiteral("are you coming today?")),
                                 row(14, person, t0 + 90000, t0 + 90300,
                                     QStringLiteral("yes, at five"))};
    // The person's device answered our question: its id, our key as the author, its arrival there.
    QCOMPARE(findReplyTarget(chat, head(907, tail(me), t0 + 60700,
                                        QStringLiteral("are you coming today?"))),
             2);
}

void TestAirReplyTarget::theQuoteOfThePersonsOwnMessageFindsItWhoeverWroteTheTail()
{
    const QVector<ReplyRow> chat{row(21, me, t0, t0 + 500, QStringLiteral("see you")),
                                 row(22, person, t0 + 2000, t0 + 2400,
                                     QStringLiteral("the address is on the card")),
                                 row(23, me, t0 + 3000, t0 + 3600, QStringLiteral("ok"))};
    QCOMPARE(findReplyTarget(chat, head(5, tail(person), t0 + 2000,
                                        QStringLiteral("the address is on the card"))),
             1);
    // An older Android named the chat's other side, here us: the words still name the message,
    // though our "ok" is nearer in time.
    QCOMPARE(findReplyTarget(chat, head(5, tail(me), t0 + 2900,
                                        QStringLiteral("the address is on the card"))),
             1);
}

void TestAirReplyTarget::aMessageThePersonGotLateIsFoundByItsArrival()
{
    // Sent at t0, the person got it an hour later, the time their reply names.
    const QVector<ReplyRow> chat{
        row(31, me, t0, t0 + hour, QStringLiteral("call me when you are back"))};
    QCOMPARE(findReplyTarget(chat, head(4, tail(me), t0 + hour + 900, QStringLiteral("a photo"))),
             0);
    // Without the arrival the words still name it.
    const QVector<ReplyRow> noReceipt{
        row(31, me, t0, 0, QStringLiteral("call me when you are back"))};
    QCOMPARE(findReplyTarget(noReceipt, head(4, tail(me), t0 + hour + 900,
                                             QStringLiteral("call me when you are back"))),
             0);
    QCOMPARE(findReplyTarget(noReceipt,
                             head(4, tail(me), t0 + hour + 900, QStringLiteral("a photo"))),
             -1);
}

void TestAirReplyTarget::aGroupMessageThatCameLateIsFoundByItsSending()
{
    // History sync brought it three hours late: sent at t0, received at t0 + 3 h.
    const QVector<ReplyRow> group{
        row(41, peerX, t0 - 10000, t0 + 3 * hour, QStringLiteral("before")),
        row(42, peerY, t0, t0 + 3 * hour, QStringLiteral("the meeting moved to six")),
        row(43, peerX, t0 + 3 * hour, t0 + 3 * hour, QStringLiteral("after"))};
    QCOMPARE(findReplyTarget(group, head(3, tail(peerY), t0 + 400,
                                         QStringLiteral("the meeting moved to six"))),
             1);
}

void TestAirReplyTarget::aGroupMessageDatedHoursApartIsFoundByItsWords()
{
    const QVector<ReplyRow> group{
        row(51, peerY, t0, t0, QStringLiteral("the meeting moved to six")),
        row(52, peerX, t0 + 3 * hour, t0 + 3 * hour, QStringLiteral("fine"))};
    QCOMPARE(findReplyTarget(group, head(3, tail(peerY), t0 + 3 * hour,
                                         QStringLiteral("the meeting moved to six"))),
             0);
    // Too long ago, the same words are another message.
    QCOMPARE(findReplyTarget(group, head(3, tail(peerY), t0 + replySameWordsMs + 1,
                                         QStringLiteral("the meeting moved to six"))),
             -1);
}

void TestAirReplyTarget::theAuthorOutranksSomeoneElseAtTheSameTime()
{
    // A photo has no words: a quote of it carries a label in the replier's language.
    const QVector<ReplyRow> group{row(61, peerX, t0, t0, QString()),
                                  row(62, peerY, t0 + 900, t0 + 900, QStringLiteral("nice"))};
    QCOMPARE(findReplyTarget(group, head(3, tail(peerX), t0 + 1000, QStringLiteral("Photo"))), 0);
    // Without an author the nearest message wins.
    QCOMPARE(findReplyTarget(group, head(3, QString(), t0 + 1000, QStringLiteral("Photo"))), 1);
}

void TestAirReplyTarget::theNearestOfTheSameWordsWins()
{
    const QString ok = QStringLiteral("ok");
    const QVector<ReplyRow> group{row(71, peerX, t0 - 2 * hour, t0 - 2 * hour, ok),
                                  row(72, peerX, t0, t0, ok),
                                  row(73, peerX, t0 + 2 * hour, t0 + 2 * hour, ok)};
    QCOMPARE(findReplyTarget(group, head(3, tail(peerX), t0 + 1500, QStringLiteral("ok"))), 1);
    QCOMPARE(findReplyTarget(group, head(3, tail(peerX), t0 + 7 * hour, QStringLiteral("ok"))), 2);
}

void TestAirReplyTarget::onTheRepliersDeviceItsIdCountsWhenTheTimeAgrees()
{
    const QVector<ReplyRow> chat{row(81, me, t0, t0, QStringLiteral("same words")),
                                 row(82, me, t0 + 500, t0 + 500, QStringLiteral("same words"))};
    QCOMPARE(findReplyTarget(chat, head(81, tail(me), t0 + 600, QStringLiteral("same words"))), 0);
    // An id of another device, or of before the history was made anew, names another message.
    QCOMPARE(findReplyTarget(chat, head(81, tail(me), t0 + 500 + 12000,
                                        QStringLiteral("same words"))),
             1);
    // A reply with no time (an old quote) is found by its id alone, or not at all.
    QCOMPARE(findReplyTarget(chat, head(81, tail(me), 0, QStringLiteral("same words"))), 0);
    QCOMPARE(findReplyTarget(chat, head(0, QString(), 0, QStringLiteral("same words"))), -1);
    QCOMPARE(findReplyTarget({}, head(81, tail(me), t0, QStringLiteral("same words"))), -1);
}

void TestAirReplyTarget::aQuoteCutShortNamesTheMessageByItsStart()
{
    QString longText;
    while (longText.size() < 320) {
        longText.append(QStringLiteral("a long line of the plan for tomorrow, "));
    }
    const QString words = longText.trimmed();
    // As every client cuts a quote: 199 characters and an ellipsis.
    const QString quote = words.left(199).trimmed() + QChar(0x2026);
    QVERIFY(quoteSays(quote, words));
    QVERIFY(quoteSays(words, words));
    QVERIFY(!quoteSays(quote, QStringLiteral("a long line")));
    // The quote replyQuote cuts names the words it was cut from.
    QVERIFY(quoteSays(replyQuote(words), words));

    // A short message's own ellipsis is part of its words, not a cut.
    const QString wait = QStringLiteral("wait") + QChar(0x2026);
    QVERIFY(quoteSays(wait, wait));
    QVERIFY(!quoteSays(wait, QStringLiteral("waiting for you")));
    // No words, no match.
    QVERIFY(!quoteSays(QString(), QString()));
    QVERIFY(!quoteSays(QStringLiteral("hi"), QString()));
}

void TestAirReplyTarget::theWordsAreComparedOnOneLine()
{
    // A quote is one line on every client: line breaks are spaces there, control characters gone.
    QVERIFY(quoteSays(QStringLiteral("first line second line"),
                      QStringLiteral("first line\nsecond  line")));
    QVERIFY(quoteSays(QStringLiteral("first line second line"),
                      QStringLiteral("  first line\r\n\tsecond line \n")));
    QVERIFY(quoteSays(QStringLiteral("bell"),
                      QStringLiteral("be") + QChar(0x07) + QStringLiteral("ll")));
    QCOMPARE(replyOneLine(QStringLiteral("a  b")), QStringLiteral("a b"));
    // As Java tells white space: a no-break space and an information separator are spaces too.
    const QString separated = QStringLiteral("a") + QChar(0x00a0) + QStringLiteral("b")
                              + QChar(0x001f) + QStringLiteral("c");
    QCOMPARE(replyOneLine(separated), QStringLiteral("a b c"));
    // The markers of a reply never reach a quote (replyQuote takes them out).
    QVERIFY(quoteSays(QStringLiteral("say end"), QStringLiteral("say [KQ/end]end")));
}

void TestAirReplyTarget::aQuoteOfAMessageDeletedHereSaysSo()
{
    // KHANDAQ (inbox #10): Maryam deleted her message of t0, and a phone dated it 1.2 s later.
    const QVector<DeletedTarget> deleted{deletion(peerX, t0)};
    const ReplyMeta toIt = head(907, tail(peerX), t0 + 1200, QStringLiteral("the old address"));
    QVERIFY(replyTargetDeleted(toIt, deleted, {}));
    // A head that names nobody, as iOS wrote in groups.
    QVERIFY(replyTargetDeleted(head(907, QString(), t0 + 1200, QStringLiteral("the old address")),
                               deleted, {}));
    // Another author's message, one dated further than 5 s from it, or a head with no time.
    QVERIFY(!replyTargetDeleted(head(907, tail(peerY), t0 + 1200, QStringLiteral("hi")), deleted,
                                {}));
    QVERIFY(!replyTargetDeleted(head(907, tail(peerX), t0 + replySameTimeMs + 1,
                                     QStringLiteral("hi")),
                                deleted, {}));
    QVERIFY(!replyTargetDeleted(head(907, tail(peerX), 0, QStringLiteral("hi")), deleted, {}));
    QVERIFY(!replyTargetDeleted(toIt, {}, {}));
    // Someone else's message nearer in time is not the one quoted.
    QVERIFY(replyTargetDeleted(toIt, deleted,
                               {row(5, peerY, t0 + 1100, 0, QStringLiteral("unrelated"))}));
}

void TestAirReplyTarget::aMessageStillHereOutranksADeletion()
{
    // She sent two messages a moment apart and deleted the second.
    const QVector<DeletedTarget> deleted{deletion(peerX, t0 + 3000)};
    const QString words = QStringLiteral("see you at five");
    const QVector<ReplyRow> near{row(5, peerX, t0, 0, words)};
    // A quote of the one still here, dated nearer the deleted one: its words name it.
    QVERIFY(!replyTargetDeleted(head(907, tail(peerX), t0 + 2500, words), deleted, near));
    // Written on this device, its id names it.
    QVERIFY(!replyTargetDeleted(head(5, tail(peerX), t0 + 2500, QStringLiteral("Photo")), deleted,
                                near));
    // Otherwise the nearer of the two wins.
    QVERIFY(replyTargetDeleted(head(907, tail(peerX), t0 + 2500, QStringLiteral("typo")), deleted,
                               near));
    QVERIFY(!replyTargetDeleted(head(907, tail(peerX), t0 + 1000, QStringLiteral("typo")), deleted,
                                near));
}

/**
 * KHANDAQ (29.11.2026, review): a click reads the messages dated near the quoted time first. What
 * it finds there settles it when it bears the head's id, or says the words and is the author's:
 * nothing further away outranks it.
 */
void TestAirReplyTarget::whatIsFoundNearTheTimeSettlesItOrNot()
{
    const QString words = QStringLiteral("see you at five");
    const ReplyMeta quote = head(907, tail(peerX), t0, words);
    QVERIFY(replyTargetSettled(row(1, peerX, t0 + 4000, 0, words), quote));
    QVERIFY(replyTargetSettled(row(907, peerY, t0 - 5000, 0, QStringLiteral("Photo")), quote));
    // Its words and someone else's, or the author's and other words, may be outranked.
    QVERIFY(!replyTargetSettled(row(1, peerY, t0, 0, words), quote));
    QVERIFY(!replyTargetSettled(row(1, peerX, t0, 0, QStringLiteral("typo")), quote));
    QVERIFY(!replyTargetSettled(row(907, peerX, t0 + 6000, 0, QStringLiteral("typo")), quote));
    // A head that names nobody takes anyone's message of the words.
    QVERIFY(replyTargetSettled(row(1, peerY, t0, 0, words), head(907, QString(), t0, words)));
}

/**
 * KHANDAQ (29.11.2026, review): the messages dated within replySameTimeMs of the head first, and
 * the rest only when what they give does not settle it (ChatWidget::replyTargetIdx), find what
 * findReplyTarget finds among all of them, for chats and heads of every kind.
 */
void TestAirReplyTarget::theMessagesNearTheTimeFirstFindWhatAllOfThemFind()
{
    const QStringList authors{me, person, peerX, QString()};
    const QStringList said{QStringLiteral("see you at five"), QStringLiteral("ok"),
                           QStringLiteral("Photo"), QString()};
    const QVector<qint64> offsets{0,          1000,       -2500,      5000,       -5001,
                                  60000,      -3 * hour,  48 * hour,  -13 * 24 * hour,
                                  15 * 24 * hour};
    quint32 seed = 29112026;
    const auto next = [&seed](int below) {
        seed = seed * 1664525U + 1013904223U;
        return static_cast<int>((seed >> 8) % static_cast<quint32>(below));
    };
    for (int round = 0; round < 3000; ++round) {
        QVector<ReplyRow> rows;
        const int size = 1 + next(12);
        for (int i = 0; i < size; ++i) {
            rows.append(row(100 + i, authors.at(next(authors.size())),
                            t0 + offsets.at(next(offsets.size())), 0,
                            said.at(next(said.size()))));
        }
        const ReplyMeta quote =
            head(next(3) == 0 ? 100 + next(size + 2) : 907, tail(authors.at(next(authors.size()))),
                 t0, said.at(next(said.size())));
        // As the click reads them: in the order of the chat, near the time, then with the words.
        QVector<ReplyRow> near;
        QVector<int> nearAt;
        QVector<ReplyRow> wider;
        QVector<int> widerAt;
        for (int i = 0; i < rows.size(); ++i) {
            const qint64 distance = rows.at(i).distanceTo(quote.timeMs);
            if (distance <= replySameTimeMs) {
                near.append(rows.at(i));
                nearAt.append(i);
            }
            if (distance <= replySameTimeMs
                || (distance <= replySameWordsMs && quoteSays(quote.words, rows.at(i).words))) {
                wider.append(rows.at(i));
                widerAt.append(i);
            }
        }
        int found = findReplyTarget(near, quote);
        if (found >= 0 && replyTargetSettled(near.at(found), quote)) {
            found = nearAt.at(found);
        } else {
            found = findReplyTarget(wider, quote);
            found = found < 0 ? -1 : widerAt.at(found);
        }
        QCOMPARE(found, findReplyTarget(rows, quote));
    }
}

QTEST_GUILESS_MAIN(TestAirReplyTarget)
#include "airreplytarget_test.moc"
