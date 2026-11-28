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

// KHANDAQ (parity 28.11.2026): the cases of Android's AirLongTextTest (#247) that the desktop has,
// and the edges of its rule: an entry of the transcript shows at most Air::longTextMaxChars of its
// words, cut where a reader expects a cut.

#include "src/model/air/airlongtext.h"

#include <QtTest/QtTest>

using namespace Air;

namespace {
/** A ZWJ sequence of 8 chars. */
const QString family = QString::fromUtf8("\xF0\x9F\x91\xA8\xE2\x80\x8D\xF0\x9F\x91\xA9\xE2\x80\x8D"
                                         "\xF0\x9F\x91\xA7");
/** e and a combining acute. */
const QString eAcute = QStringLiteral("é");
/** The flag of two regional indicators. */
const QString flag = QString::fromUtf8("\xF0\x9F\x87\xB7\xF0\x9F\x87\xBA");
const QChar ellipsis(0x2026);

/** count paragraphs of about length chars, each a line of words with its number. */
QString paragraphs(int count, int length)
{
    QString text;
    for (int i = 0; i < count; ++i) {
        if (i > 0) {
            text += QLatin1Char('\n');
        }
        QString line = QStringLiteral("p%1").arg(i);
        while (line.size() < length - 6) {
            line += QStringLiteral(" words");
        }
        text += line;
    }
    return text;
}

QString repeated(const QString& part, int times)
{
    QString out;
    out.reserve(part.size() * times);
    for (int i = 0; i < times; ++i) {
        out += part;
    }
    return out;
}

QString withoutEllipsis(const QString& shown)
{
    return shown.endsWith(ellipsis) ? shown.left(shown.size() - 1) : shown;
}
} // namespace

class TestAirLongText : public QObject
{
    Q_OBJECT
private slots:
    void aTextThatFitsIsShownWholeAndAsItIs();
    void aLongTextShowsItsStartCutAtTheLastLineBreakNearTheLimit();
    void withoutLineBreaksTheCutFallsAtTheLastSpace();
    void withoutWhiteSpaceTheCutKeepsEveryCharacterWhole();
    void aNoBreakSpaceOrASpaceUnderAMarkIsNoPlaceToCut();
    void theTextGoesOnAtTheIndentOfItsLine();
    void anEllipsisSaysOnlyThatMoreWordsFollow();
    void everyCutMovesOn();
};

void TestAirLongText::aTextThatFitsIsShownWholeAndAsItIs()
{
    const QString text = paragraphs(29, 100);
    QVERIFY(text.size() <= longTextMaxChars);
    QVERIFY(!isLongText(text));
    QCOMPARE(longTextShown(text), text);
    QCOMPARE(longTextShown(QString()), QString());
    QCOMPARE(longTextHead(text).end, text.size());
    QVERIFY(!isLongText(QString(longTextMaxChars, QLatin1Char('a'))));
    QVERIFY(isLongText(QString(longTextMaxChars + 1, QLatin1Char('a'))));
    QCOMPARE(longTextMinChars, 2250);
}

void TestAirLongText::aLongTextShowsItsStartCutAtTheLastLineBreakNearTheLimit()
{
    // 45,000 chars, as the note that froze the phones.
    const QString text = paragraphs(450, 100);
    QVERIFY(isLongText(text));
    const QString shown = longTextShown(text);
    QVERIFY(shown.endsWith(ellipsis));
    const QString start = withoutEllipsis(shown);
    QVERIFY(start.size() <= longTextMaxChars);
    QVERIFY(start.size() >= longTextMinChars);
    QVERIFY(text.startsWith(start));
    QCOMPARE(text.at(start.size()), QLatin1Char('\n'));
    // The last whole paragraph that fits: the next line break is past the limit.
    QVERIFY(text.indexOf(QLatin1Char('\n'), start.size() + 1) > longTextMaxChars);
    QCOMPARE(longTextHead(text).end, start.size());
    QCOMPARE(longTextHead(text).next, start.size() + 1);
}

void TestAirLongText::withoutLineBreaksTheCutFallsAtTheLastSpace()
{
    const QString text = repeated(QStringLiteral("word "), 2000).trimmed();
    const QString start = withoutEllipsis(longTextShown(text));
    QVERIFY(text.startsWith(start));
    QVERIFY(start.endsWith(QStringLiteral("word")));
    QCOMPARE(text.at(start.size()), QLatin1Char(' '));
    QVERIFY(start.size() > longTextMaxChars - 5);
}

void TestAirLongText::withoutWhiteSpaceTheCutKeepsEveryCharacterWhole()
{
    QCOMPARE(family.size(), 8);
    const QString families = repeated(family, 1000);
    const QString familyStart = withoutEllipsis(longTextShown(families));
    QVERIFY(familyStart.size() <= longTextMaxChars);
    QCOMPARE(familyStart.size() % family.size(), 0);
    QVERIFY(families.startsWith(familyStart));

    const QString accents = repeated(eAcute, 2000);
    QCOMPARE(withoutEllipsis(longTextShown(accents)).size() % eAcute.size(), 0);

    // The two halves of a flag stay together, paired from the start of the text as Unicode pairs
    // them, a lone half before the flags too.
    const QString flags = repeated(flag, 1000);
    QCOMPARE(withoutEllipsis(longTextShown(flags)).size() % flag.size(), 0);
    const QString oddFlags = flag.left(2) + flags;
    QCOMPARE(withoutEllipsis(longTextShown(oddFlags)).size() % flag.size(), 0);

    // A face in two code units is never cut between them.
    const QString face = QString::fromUtf8("\xF0\x9F\x98\x80");
    const QString faceAtTheLimit = QString(longTextMaxChars - 1, QLatin1Char('x')) + face
                                   + QString(100, QLatin1Char('y'));
    QCOMPARE(longTextHead(faceAtTheLimit).end, longTextMaxChars - 1);
}

void TestAirLongText::aNoBreakSpaceOrASpaceUnderAMarkIsNoPlaceToCut()
{
    // A no-break space keeps its words together, as Java's Character.isWhitespace has it.
    const QString bound = repeated(QStringLiteral("a "), 2000);
    QCOMPARE(longTextHead(bound).end, longTextMaxChars);
    // A combining mark over a space makes it a character of its own.
    const QString marked = repeated(QStringLiteral("a ́"), 1500);
    const LongTextCut cut = longTextHead(marked);
    QVERIFY(cut.end <= longTextMaxChars);
    QCOMPARE(cut.end, cut.next);
    QVERIFY(marked.at(cut.end - 1) != QLatin1Char(' '));
}

void TestAirLongText::theTextGoesOnAtTheIndentOfItsLine()
{
    const QString text = QString(2500, QLatin1Char('c')) + QStringLiteral("\n    indented line ")
                         + QString(700, QLatin1Char('d'));
    const LongTextCut cut = longTextHead(text);
    QCOMPARE(cut.end, 2500);
    QVERIFY(text.mid(cut.next).startsWith(QStringLiteral("    indented line")));
}

void TestAirLongText::anEllipsisSaysOnlyThatMoreWordsFollow()
{
    // Nothing but white space after the start: it shows without an ellipsis, Read more all the
    // same, as on the phones.
    const QString text = QString(2999, QLatin1Char('a')) + QString(5000, QLatin1Char(' '));
    QVERIFY(isLongText(text));
    QCOMPARE(longTextShown(text), QString(2999, QLatin1Char('a')));
}

void TestAirLongText::everyCutMovesOn()
{
    const QString texts[] = {QString(5000, QLatin1Char(' ')) + QLatin1Char('x'),
                             repeated(QStringLiteral("\n \n"), 3000),
                             repeated(family + QLatin1Char(' '), 900), repeated(eAcute, 5000),
                             repeated(QStringLiteral("\r\n"), 4000) + QStringLiteral("end")};
    for (const QString& text : texts) {
        int from = 0;
        while (from < text.size()) {
            const LongTextCut part = longTextCut(text, from, 800, 400);
            QVERIFY(part.next > from);
            QVERIFY(part.end <= part.next);
            from = part.next;
        }
        QVERIFY(longTextShown(text).size() <= longTextMaxChars + 1);
    }
}

QTEST_GUILESS_MAIN(TestAirLongText)
#include "airlongtext_test.moc"
