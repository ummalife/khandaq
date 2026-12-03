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

// KHANDAQ (01.12.2026, #102): the rules of the bubbles of a conversation (design/DESIGN.md,
// "Bubbles: the conversation on every client"): the run a message stands in, with its radii and the
// gap over it, the widths, where the meta stands, the large emoji, and the fills of the item that
// draws a bubble, in both themes.

#include "src/chatlog/airbubble.h"
#include "src/chatlog/airbubbleitem.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFont>
#include <QGraphicsScene>
#include <QImage>
#include <QPainter>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <initializer_list>
#include <memory>

using AirBubble::Corners;
using AirBubble::Fill;
using AirBubble::Place;
using AirBubble::RunEntry;
using AirBubble::Stands;
using AirTokens::Color;

namespace {
const QDateTime start(QDate(2026, 11, 30), QTime(14, 0));

/** A message of author, seconds after the first one. */
RunEntry message(const QString& author, bool own, int seconds)
{
    RunEntry entry;
    entry.key = Air::RunKey(author, start.addSecs(seconds));
    entry.own = own;
    return entry;
}

RunEntry theirs(int seconds)
{
    return message(QStringLiteral("amina"), false, seconds);
}

RunEntry ours(int seconds)
{
    return message(QString(), true, seconds);
}

RunEntry other(Stands stands)
{
    RunEntry entry;
    entry.stands = stands;
    return entry;
}

Place placed(const RunEntry& entry, const RunEntry& above, const RunEntry& below,
             bool rightToLeft = false)
{
    return AirBubble::placeOf(entry, &above, &below, rightToLeft);
}

QString fromCodePoints(std::initializer_list<uint> codePoints)
{
    QString text;
    for (const uint codePoint : codePoints) {
        text += QString::fromUcs4(&codePoint, 1);
    }
    return text;
}

Corners corners(qreal topLeft, qreal topRight, qreal bottomRight, qreal bottomLeft)
{
    Corners result;
    result.topLeft = topLeft;
    result.topRight = topRight;
    result.bottomRight = bottomRight;
    result.bottomLeft = bottomLeft;
    return result;
}

/** Shows no dialog: a Settings needs someone to report to, and the test has nobody to ask. */
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};
} // namespace

class TestAirBubble : public QObject
{
    Q_OBJECT
public:
    explicit TestAirBubble(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void theCornersOfARunFaceItsNeighboursOnTheAuthorsSide();
    void theCornersAreMirroredInARightToLeftInterface();
    void aMarkAndAServiceLineEndARun();
    void aRunIsOneAuthorOneSideOneDayAndLessThanFiveMinutes();
    void everyKindOfMessageTakesPart();
    void someStandAlone();
    void theGapOverALine();
    void aRadiusIsAtMostHalfOfTheBox();
    void theColumnIsTheWholeLog();
    void theWidestBubble();
    void theMetaEndsTheLastLineOrTakesItsOwn();
    void aBodyThatIsNotWordsKeepsClearOfTheMeta();
    void aMessageThatComesStartsLowerThanItsPlace();
    void oneToThreeEmojiAreLarge_data();
    void oneToThreeEmojiAreLarge();
    void theColoursOfABubbleByItsFill();
    void theItemDrawsTheFillOfItsStateInBothThemes();
    void theItemFillsItsOutlineOnly();
    void theFillComesAndGoesInTheScene();

private:
    void useTheme(bool dark);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
};

void TestAirBubble::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (!home.isEmpty() && folder.startsWith(home + QLatin1Char('/'))) {
        settings.reset(new Settings(messages));
    }
}

void TestAirBubble::cleanupTestCase()
{
    settings.reset();
}

void TestAirBubble::useTheme(bool dark)
{
    settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    QCOMPARE(AirStyle::instance().isDark(), dark);
}

/** First, middle, last, single: 6 on the author's side towards a neighbour, 16 everywhere else. */
void TestAirBubble::theCornersOfARunFaceItsNeighboursOnTheAuthorsSide()
{
    const RunEntry mark = other(Stands::Mark);

    // Theirs at the start edge, the left one.
    Place place = placed(theirs(60), mark, theirs(120));
    QCOMPARE(place.joinsAbove, false);
    QCOMPARE(place.joinsBelow, true);
    QVERIFY(place.corners == corners(16, 16, 16, 6));
    place = placed(theirs(60), theirs(0), theirs(120));
    QVERIFY(place.joinsAbove && place.joinsBelow);
    QVERIFY(place.corners == corners(6, 16, 16, 6));
    place = placed(theirs(60), theirs(0), ours(120));
    QVERIFY(place.joinsAbove && !place.joinsBelow);
    QVERIFY(place.corners == corners(6, 16, 16, 16));
    place = placed(theirs(60), ours(0), ours(120));
    QVERIFY(!place.joinsAbove && !place.joinsBelow);
    QVERIFY(place.corners == corners(16, 16, 16, 16));

    // Ours at the end edge, the right one.
    place = placed(ours(60), theirs(0), ours(120));
    QVERIFY(place.corners == corners(16, 16, 6, 16));
    place = placed(ours(60), ours(0), ours(120));
    QVERIFY(place.corners == corners(16, 6, 6, 16));
    place = placed(ours(60), ours(0), theirs(120));
    QVERIFY(place.corners == corners(16, 6, 16, 16));

    // At an end of the log there is nothing to face.
    const RunEntry only = ours(0);
    place = AirBubble::placeOf(only, nullptr, nullptr, false);
    QVERIFY(!place.joinsAbove && !place.joinsBelow);
    QVERIFY(place.corners == corners(16, 16, 16, 16));
    QCOMPARE(place.gapAbove, 0);
}

/** The author's side is the right one for theirs and the left one for ours. */
void TestAirBubble::theCornersAreMirroredInARightToLeftInterface()
{
    Place place = placed(theirs(60), theirs(0), theirs(120), true);
    QVERIFY(place.corners == corners(16, 6, 6, 16));
    place = placed(ours(60), ours(0), theirs(120), true);
    QVERIFY(place.corners == corners(6, 16, 16, 16));
    place = placed(ours(60), theirs(0), ours(120), true);
    QVERIFY(place.corners == corners(16, 16, 16, 6));
}

void TestAirBubble::aMarkAndAServiceLineEndARun()
{
    for (const Stands stands : {Stands::Mark, Stands::Service}) {
        const RunEntry between = other(stands);
        const Place place = placed(theirs(60), between, between);
        QVERIFY(!place.joinsAbove && !place.joinsBelow);
        QCOMPARE(place.gapAbove, 8);
        QVERIFY(place.corners == corners(16, 16, 16, 16));
    }
}

void TestAirBubble::aRunIsOneAuthorOneSideOneDayAndLessThanFiveMinutes()
{
    // Less than five minutes after the one before: 4:59, not 5:00.
    QVERIFY(placed(theirs(299), theirs(0), ours(300)).joinsAbove);
    QVERIFY(!placed(theirs(300), theirs(0), ours(301)).joinsAbove);
    // Each from the one before, not from the first of the run.
    QVERIFY(placed(theirs(500), theirs(250), theirs(750)).joinsAbove);
    QVERIFY(placed(theirs(500), theirs(250), theirs(750)).joinsBelow);
    // Another author of the same side, as in a group.
    const RunEntry another = message(QStringLiteral("yusuf"), false, 60);
    QVERIFY(!placed(another, theirs(0), theirs(120)).joinsAbove);
    QVERIFY(!placed(another, theirs(0), theirs(120)).joinsBelow);
    // Ours under another key of ours is not told apart by its side alone.
    const RunEntry oldKey = message(QStringLiteral("our old key"), true, 60);
    QVERIFY(!placed(oldKey, ours(0), ours(120)).joinsAbove);
    // One author on two sides (our words before and after a key is known as ours) is no run.
    const RunEntry moved = message(QStringLiteral("amina"), true, 60);
    QVERIFY(!placed(moved, theirs(0), theirs(120)).joinsAbove);
    // Another day.
    RunEntry before = theirs(0);
    before.key.date = QDateTime(QDate(2026, 11, 30), QTime(23, 59));
    RunEntry after = theirs(0);
    after.key.date = QDateTime(QDate(2026, 12, 1), QTime(0, 1));
    QVERIFY(!placed(after, before, ours(0)).joinsAbove);
}

/** Until now a file ended a run. */
void TestAirBubble::everyKindOfMessageTakesPart()
{
    RunEntry file = theirs(60);
    file.key.isText = false;
    QVERIFY(placed(file, theirs(0), theirs(120)).joinsAbove);
    QVERIFY(placed(file, theirs(0), theirs(120)).joinsBelow);
    RunEntry ourFile = ours(60);
    ourFile.key.isText = false;
    QVERIFY(placed(ours(120), ourFile, theirs(130)).joinsAbove);
}

/** A private message, one without a confirmed author and a large emoji: a run of one. */
void TestAirBubble::someStandAlone()
{
    RunEntry alone = theirs(60);
    alone.alone = true;
    const Place place = placed(alone, theirs(0), theirs(120));
    QVERIFY(!place.joinsAbove && !place.joinsBelow);
    QVERIFY(place.corners == corners(16, 16, 16, 16));
    QCOMPARE(place.gapAbove, 8);
    // Nor do its neighbours reach over it.
    QVERIFY(!placed(theirs(120), alone, theirs(180)).joinsAbove);
    QVERIFY(!placed(theirs(0), ours(0), alone).joinsBelow);
}

void TestAirBubble::theGapOverALine()
{
    QCOMPARE(placed(theirs(60), theirs(0), ours(120)).gapAbove, 2);
    QCOMPARE(placed(theirs(60), ours(0), ours(120)).gapAbove, 8);
    QCOMPARE(AirBubble::gapBetween(Stands::Bubble, Stands::Bubble, true), 2);
    QCOMPARE(AirBubble::gapBetween(Stands::Bubble, Stands::Bubble, false), 8);
    for (const Stands stands : {Stands::Mark, Stands::Service}) {
        QCOMPARE(AirBubble::gapBetween(Stands::Bubble, stands, false), 8);
        QCOMPARE(AirBubble::gapBetween(stands, Stands::Bubble, false), 8);
        QCOMPARE(AirBubble::gapBetween(Stands::Mark, stands, false), 8);
    }
    // Service lines one after another.
    QCOMPARE(AirBubble::gapBetween(Stands::Service, Stands::Service, false), 2);
}

void TestAirBubble::aRadiusIsAtMostHalfOfTheBox()
{
    const Corners run = corners(6, 16, 16, 6);
    QVERIFY(AirBubble::fitted(run, QSizeF(200, 60)) == run);
    QVERIFY(AirBubble::fitted(run, QSizeF(200, 20)) == corners(6, 10, 10, 6));
    QVERIFY(AirBubble::fitted(run, QSizeF(10, 60)) == corners(5, 5, 5, 5));
    // The outline fills the box and leaves its corners out.
    const QRectF box(10, 20, 200, 60);
    const QPainterPath path = AirBubble::pathOf(box, run);
    QCOMPARE(path.boundingRect(), box);
    QVERIFY(path.contains(box.center()));
    QVERIFY(!path.contains(box.topRight() + QPointF(-2, 2)));
    QVERIFY(!path.contains(box.topLeft() + QPointF(0.5, 0.5)));
    QVERIFY(path.contains(box.topLeft() + QPointF(4, 4)));
    QVERIFY(!path.contains(box.bottomRight() + QPointF(-4, -4)));
    QVERIFY(path.contains(box.bottomLeft() + QPointF(4, -4)));
}

void TestAirBubble::theColumnIsTheWholeLog()
{
    AirBubble::Column column = AirBubble::columnOf(400);
    QCOMPARE(column.start, 0.0);
    QCOMPARE(column.width, 400.0);
    column = AirBubble::columnOf(760);
    QCOMPARE(column.start, 0.0);
    QCOMPARE(column.width, 760.0);
    // KHANDAQ (inbox #138): a wide window too, ours at its end edge and theirs at its start edge
    // as in Telegram; it was 760 in the middle, and both sides stood in the middle of the window.
    for (const qreal width : {1200.0, 1568.0, 3440.0}) {
        column = AirBubble::columnOf(width);
        QCOMPARE(column.start, 0.0);
        QCOMPARE(column.width, width);
    }
    column = AirBubble::columnOf(0);
    QCOMPARE(column.start, 0.0);
    QCOMPARE(column.width, 0.0);
}

void TestAirBubble::theWidestBubble()
{
    // 0.8 of a narrow column, rounded down.
    QCOMPARE(AirBubble::widestOf(401, 1.0, 0), 320.0);
    QCOMPARE(AirBubble::widestOf(649, 1.0, 0), 519.0);
    // 520 of a wide one, in proportion with the message size.
    QCOMPARE(AirBubble::widestOf(760, 1.0, 0), 520.0);
    QCOMPARE(AirBubble::widestOf(760, 0.8, 0), 416.0);
    QCOMPARE(AirBubble::widestOf(760, 2.0, 0), 608.0);
    // The tile beside it is not counted.
    QCOMPARE(AirBubble::tileRoom(), 36.0);
    QCOMPARE(AirBubble::widestOf(760, 1.0, 36), 520.0);
    QCOMPARE(AirBubble::widestOf(401, 1.0, 36), 320.0);
    // It never runs past the margins of the column, nor past the tile.
    QCOMPARE(AirBubble::widestOf(150, 1.0, 0), 118.0);
    QCOMPARE(AirBubble::widestOf(200, 1.0, 36), 132.0);
    QCOMPARE(AirBubble::widestOf(20, 1.0, 0), 0.0);

    QFont standard;
    standard.setPointSizeF(12);
    QFont twice = standard;
    twice.setPointSizeF(24);
    QCOMPARE(AirBubble::scaleOf(standard, standard), 1.0);
    QVERIFY(qAbs(AirBubble::scaleOf(twice, standard) - 2.0) < 0.1);
}

void TestAirBubble::theMetaEndsTheLastLineOrTakesItsOwn()
{
    // A short text: the bubble grows for the meta beside it.
    AirBubble::Fit fit = AirBubble::fitText(60, 60, true, 40, 496);
    QVERIFY(fit.metaShares);
    QCOMPARE(fit.inner, 108.0);
    // A long text with a short last line: the bubble is as wide as its text.
    fit = AirBubble::fitText(400, 100, true, 40, 496);
    QVERIFY(fit.metaShares);
    QCOMPARE(fit.inner, 400.0);
    // The last line leaves 8 and the meta free, to the pixel.
    fit = AirBubble::fitText(448, 448, true, 40, 496);
    QVERIFY(fit.metaShares);
    QCOMPARE(fit.inner, 496.0);
    fit = AirBubble::fitText(449, 449, true, 40, 496);
    QVERIFY(!fit.metaShares);
    QCOMPARE(fit.inner, 449.0);
    // A last paragraph against the interface ends at the far edge.
    fit = AirBubble::fitText(60, 60, false, 40, 496);
    QVERIFY(!fit.metaShares);
    QCOMPARE(fit.inner, 60.0);
    // A meta wider than the text on a line of its own widens the bubble.
    fit = AirBubble::fitText(20, 20, false, 40, 496);
    QCOMPARE(fit.inner, 40.0);
    // Nothing to place.
    fit = AirBubble::fitText(60, 60, true, 0, 496);
    QCOMPARE(fit.inner, 60.0);
}

void TestAirBubble::aBodyThatIsNotWordsKeepsClearOfTheMeta()
{
    AirBubble::Fit fit = AirBubble::fitBody(200, 40, 496);
    QVERIFY(fit.metaShares);
    QCOMPARE(fit.inner, 248.0);
    fit = AirBubble::fitBody(460, 40, 496);
    QVERIFY(!fit.metaShares);
    QCOMPARE(fit.inner, 460.0);
    fit = AirBubble::fitBody(900, 40, 496);
    QVERIFY(!fit.metaShares);
    QCOMPARE(fit.inner, 496.0);
}

/**
 * Theirs 8; ours its own height and the gap to the field, at most 64, and the log that scrolled for
 * ours with it, by no more than that.
 */
void TestAirBubble::aMessageThatComesStartsLowerThanItsPlace()
{
    QCOMPARE(AirBubble::riseOf(false, 36, 12), 8.0);
    QCOMPARE(AirBubble::riseOf(false, 400, 300), 8.0);
    QCOMPARE(AirBubble::riseOf(true, 36, 12), 48.0);
    QCOMPARE(AirBubble::riseOf(true, 52, 12), 64.0);
    QCOMPARE(AirBubble::riseOf(true, 400, 12), 64.0);
    QCOMPARE(AirBubble::riseOf(true, 36, 300), 64.0);

    QCOMPARE(AirBubble::logRiseOf(true, 44, 48), 44.0);
    QCOMPARE(AirBubble::logRiseOf(true, 408, 64), 64.0);
    // A short conversation does not scroll, and one whose lines went over its top does not either.
    QCOMPARE(AirBubble::logRiseOf(true, 0, 64), 0.0);
    QCOMPARE(AirBubble::logRiseOf(true, -20, 64), 0.0);
    QCOMPARE(AirBubble::logRiseOf(false, 44, 8), 0.0);
}

void TestAirBubble::oneToThreeEmojiAreLarge_data()
{
    QTest::addColumn<QString>("words");
    QTest::addColumn<int>("count");

    const QString grin = fromCodePoints({0x1F600});
    const QString thumb = fromCodePoints({0x1F44D});
    const QString heart = fromCodePoints({0x2764, 0xFE0F});
    const QString family =
        fromCodePoints({0x1F468, 0x200D, 0x1F469, 0x200D, 0x1F467, 0x200D, 0x1F466});

    QTest::newRow("one") << grin << 1;
    QTest::newRow("two") << grin + thumb << 2;
    QTest::newRow("three") << grin + heart + thumb << 3;
    QTest::newRow("four") << grin + grin + grin + grin << 0;
    QTest::newRow("bare heart, as the pack writes it") << fromCodePoints({0x2764}) << 1;
    QTest::newRow("a heart asked for as text") << fromCodePoints({0x2764, 0xFE0E}) << 0;
    QTest::newRow("joined") << family << 1;
    QTest::newRow("three joined") << family + family + family << 3;
    QTest::newRow("heart on fire") << fromCodePoints({0x2764, 0xFE0F, 0x200D, 0x1F525}) << 1;
    QTest::newRow("a joiner with nothing after it") << grin + fromCodePoints({0x200D}) << 0;
    QTest::newRow("skin tone") << fromCodePoints({0x1F44D, 0x1F3FD}) << 1;
    QTest::newRow("skin tone and the sign of a person")
        << fromCodePoints({0x1F3CB, 0x1F3FD, 0x200D, 0x2640, 0xFE0F}) << 1;
    QTest::newRow("flag") << fromCodePoints({0x1F1F9, 0x1F1F7}) << 1;
    QTest::newRow("two flags")
        << fromCodePoints({0x1F1F9, 0x1F1F7, 0x1F1E6, 0x1F1FF}) << 2;
    QTest::newRow("a letter of a flag alone") << fromCodePoints({0x1F1F9}) << 0;
    QTest::newRow("subdivision flag")
        << fromCodePoints({0x1F3F4, 0xE0067, 0xE0062, 0xE0065, 0xE006E, 0xE0067, 0xE007F}) << 1;
    QTest::newRow("keycap") << fromCodePoints({0x31, 0xFE0F, 0x20E3}) << 1;
    QTest::newRow("digit") << QStringLiteral("1") << 0;
    QTest::newRow("letter") << QStringLiteral("a") << 0;
    QTest::newRow("a letter after one") << grin + QLatin1Char('a') << 0;
    QTest::newRow("a space between two") << grin + QLatin1Char(' ') + grin << 0;
    QTest::newRow("white space around one") << QStringLiteral(" %1\n").arg(grin) << 1;
    QTest::newRow("a sign that is none by itself") << fromCodePoints({0x2122}) << 0;
    QTest::newRow("a sign asked for as an emoji") << fromCodePoints({0x2122, 0xFE0F}) << 1;
    QTest::newRow("smiley of characters") << QStringLiteral(":)") << 0;
    QTest::newRow("empty") << QString() << 0;
    QTest::newRow("long") << QString(400, QLatin1Char('a')) << 0;
}

void TestAirBubble::oneToThreeEmojiAreLarge()
{
    QFETCH(QString, words);
    QFETCH(int, count);
    QCOMPARE(AirBubble::largeEmojiCount(words), count);
}

/** Two inks a bubble; a mention and a private message have the inks of the other side. */
void TestAirBubble::theColoursOfABubbleByItsFill()
{
    const AirBubble::Inks own = AirBubble::inksOf(Fill::Own);
    QVERIFY(own.fill == Color::BubbleOwn);
    QVERIFY(own.selected == Color::BubbleOwnSelected);
    QVERIFY(own.plate == Color::BubbleOwnPlate);
    QVERIFY(own.ink == Color::BubbleOwnInk);
    QVERIFY(own.meta == Color::BubbleOwnMeta);
    QVERIFY(own.link == Color::BubbleOwnLink);
    QVERIFY(own.seen == Color::MarkSeen);
    QVERIFY(own.transit == Color::Transit);
    QVERIFY(own.danger == Color::Danger);

    const AirBubble::Inks others = AirBubble::inksOf(Fill::Other);
    QVERIFY(others.fill == Color::BubbleOther);
    QVERIFY(others.selected == Color::BubbleOtherSelected);
    QVERIFY(others.plate == Color::BubbleOtherPlate);

    const AirBubble::Inks mention = AirBubble::inksOf(Fill::Mention);
    QVERIFY(mention.fill == Color::Selected);
    const AirBubble::Inks secret = AirBubble::inksOf(Fill::Private);
    QVERIFY(secret.fill == Color::PrivateSoft);
    for (const AirBubble::Inks& inks : {mention, secret}) {
        QVERIFY(inks.selected == Color::BubbleOtherSelected);
        QVERIFY(inks.plate == Color::BubbleOther);
        QVERIFY(inks.ink == others.ink);
        QVERIFY(inks.meta == others.meta);
        QVERIFY(inks.link == others.link);
    }

    const AirBubble::Inks media = AirBubble::mediaInks();
    QVERIFY(media.fill == Color::MediaShade);
    QVERIFY(media.meta == Color::FixedWhite);
    QVERIFY(media.seen == Color::MediaSeen);
    QVERIFY(media.transit == Color::MediaTransit);
    QVERIFY(media.danger == Color::MediaDanger);
    const AirBubble::Inks service = AirBubble::serviceInks();
    QVERIFY(service.fill == Color::ServicePlate);
    QVERIFY(service.meta == Color::Ink2);
    QVERIFY(service.seen == Color::MarkSeen);
}

/** At rest, with its menu open or chosen, lit; the same in both themes by their own colours. */
void TestAirBubble::theItemDrawsTheFillOfItsStateInBothThemes()
{
    if (!settings) {
        QSKIP("the home of the test could not be made");
    }
    const AirStyle& air = AirStyle::instance();
    for (const bool dark : {false, true}) {
        useTheme(dark);
        if (QTest::currentTestFailed()) {
            return;
        }
        for (const Fill fill : {Fill::Own, Fill::Other, Fill::Mention, Fill::Private}) {
            const AirBubble::Inks inks = AirBubble::inksOf(fill);
            // Out of a scene it changes at once.
            AirBubbleItem bubble(-2);
            bubble.setFill(inks.fill, inks.selected);
            QCOMPARE(bubble.fill(), air.color(inks.fill));
            bubble.setHeld(true);
            QVERIFY(bubble.isHeld());
            QCOMPARE(bubble.fill(), air.color(inks.selected));
            bubble.setHeld(false);
            QCOMPARE(bubble.fill(), air.color(inks.fill));
            bubble.setLight(1.0);
            QCOMPARE(bubble.fill(), air.color(inks.selected));
            bubble.setLight(0.0);
            QCOMPARE(bubble.fill(), air.color(inks.fill));
        }
        // A large emoji and the veil over a picture draw only while they are selected.
        AirBubbleItem veil(0.2);
        veil.setFill(Color::Scrim, Color::Scrim, false);
        QCOMPARE(veil.fill().alpha(), 0);
        veil.setHeld(true);
        QCOMPARE(veil.fill(), air.color(Color::Scrim));
    }
}

/** No border, no shadow, no tail: the ground stays as it is outside the four radii. */
void TestAirBubble::theItemFillsItsOutlineOnly()
{
    const AirStyle& air = AirStyle::instance();
    QGraphicsScene scene(0, 0, 120, 60);
    auto* const bubble = new AirBubbleItem(-2);
    scene.addItem(bubble);
    bubble->setFill(Color::BubbleOwn, Color::BubbleOwnSelected);
    bubble->setBox(QRectF(10, 10, 100, 40), corners(16, 16, 6, 16));
    QCOMPARE(bubble->box(), QRectF(10, 10, 100, 40));
    QCOMPARE(bubble->outline().boundingRect(), QRectF(10, 10, 100, 40));
    QVERIFY(bubble->corners() == corners(16, 16, 6, 16));

    QImage shot(120, 60, QImage::Format_ARGB32_Premultiplied);
    shot.fill(air.color(Color::Bg));
    QPainter painter(&shot);
    scene.render(&painter, QRectF(shot.rect()), scene.sceneRect());
    painter.end();
    const QColor fill = air.color(Color::BubbleOwn);
    const QColor ground = air.color(Color::Bg);
    QCOMPARE(shot.pixelColor(60, 30), fill);
    // To its edges and not past them.
    QCOMPARE(shot.pixelColor(10, 30), fill);
    QCOMPARE(shot.pixelColor(109, 30), fill);
    QCOMPARE(shot.pixelColor(60, 10), fill);
    QCOMPARE(shot.pixelColor(60, 49), fill);
    QCOMPARE(shot.pixelColor(9, 30), ground);
    QCOMPARE(shot.pixelColor(110, 30), ground);
    QCOMPARE(shot.pixelColor(60, 9), ground);
    QCOMPARE(shot.pixelColor(60, 50), ground);
    // 3 in from each corner: outside a radius of 16, inside one of 6.
    QCOMPARE(shot.pixelColor(13, 13), ground);
    QCOMPARE(shot.pixelColor(106, 13), ground);
    QCOMPARE(shot.pixelColor(13, 46), ground);
    QCOMPARE(shot.pixelColor(106, 46), fill);
}

/** In the tap time, ending where it goes; it moves with its line. */
void TestAirBubble::theFillComesAndGoesInTheScene()
{
    const AirStyle& air = AirStyle::instance();
    QGraphicsScene scene;
    auto* const bubble = new AirBubbleItem(-2);
    scene.addItem(bubble);
    bubble->setBox(QRectF(10, 20, 100, 30), AirBubble::sameCorners(16));
    QVERIFY(bubble->corners() == AirBubble::sameCorners(15));
    bubble->moveBy(0, 5);
    QCOMPARE(bubble->box(), QRectF(10, 25, 100, 30));
    bubble->setFill(Color::BubbleOwn, Color::BubbleOwnSelected);
    bubble->setHeld(true);
    QTRY_COMPARE(bubble->fill(), air.color(Color::BubbleOwnSelected));
    bubble->setHeld(false);
    QTRY_COMPARE(bubble->fill(), air.color(Color::BubbleOwn));
}

int main(int argc, char* argv[])
{
    // The bubbles need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The themes need a Settings, which reads and writes the settings of the home folder: the test
    // gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestAirBubble test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airbubble_test.moc"
