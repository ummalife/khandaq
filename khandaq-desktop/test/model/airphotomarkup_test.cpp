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

// KHANDAQ (parity MED-02, 11.12.2026): Draw and write before a photo goes (Air::PhotoMarkup), as Android's
// PhotoMarkupMath and PhotoMarkupView have it: the six colours and the halo of words, the width of a line and the size
// of words by the picture, the words as typed (trimmed, at most 120 characters, never half of one), the path of a line
// through the middle of its steps and the dot of a click, a point kept on the picture, the lines drawn on a copy probed
// pixel by pixel, the picture itself never drawn on, and the photo read at the size a drawing goes at. The words drawn
// need the fonts of a window: test_airphotoeditor has them. Every picture is made by the test.

#include "src/model/air/airphotoedit.h"
#include "src/model/air/airphotomarkup.h"

#include <QFont>
#include <QImageReader>
#include <QLineF>
#include <QPainter>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <cstdlib>

namespace Markup = Air::PhotoMarkup;
namespace Edits = Air::PhotoEdit;
using Markup::Colour;
using Markup::Mark;

namespace {

const QRgb white = qRgb(255, 255, 255);

bool near(QRgb a, QRgb b, int tolerance)
{
    return std::abs(qRed(a) - qRed(b)) <= tolerance && std::abs(qGreen(a) - qGreen(b)) <= tolerance
           && std::abs(qBlue(a) - qBlue(b)) <= tolerance;
}

QImage plain(const QSize& size, QRgb colour)
{
    QImage picture(size, QImage::Format_RGB32);
    picture.fill(colour);
    return picture;
}

Mark lineThrough(QRgb colour, const QSize& picture, const QVector<QPointF>& points)
{
    Mark mark = Markup::line(colour, picture, points.first());
    for (int i = 1; i < points.size(); ++i) {
        mark.points.append(points.at(i));
    }
    return mark;
}

} // namespace

class TestAirPhotoMarkup : public QObject
{
    Q_OBJECT

private slots:
    void theColoursAreAndroidsInTheirOrder();
    void theHaloStandsOutFromTheColour();
    void aLineAndWordsAreSizedByThePicture();
    void wordsAreTrimmedAndCutWholeAtTheirLimit();
    void wordsStartInTheMiddleOfThePicture();
    void aLineGoesThroughTheMiddleOfItsStepsAndAClickIsADot();
    void aPointIsKeptOnThePicture();
    void linesAreDrawnOnACopyOnly();
    void aDrawingIsReadAtTheSizeItGoesAt();
};

/** White, black, red, yellow, green, blue: the swatches of Android, its own colours. */
void TestAirPhotoMarkup::theColoursAreAndroidsInTheirOrder()
{
    const QVector<Colour> all = Markup::colours();
    QCOMPARE(all, (QVector<Colour>{Colour::White, Colour::Black, Colour::Red, Colour::Yellow, Colour::Green,
                                   Colour::Blue}));
    QCOMPARE(Markup::rgbOf(Colour::White), qRgb(0xff, 0xff, 0xff));
    QCOMPARE(Markup::rgbOf(Colour::Black), qRgb(0, 0, 0));
    QCOMPARE(Markup::rgbOf(Colour::Red), qRgb(0xe5, 0x39, 0x35));
    QCOMPARE(Markup::rgbOf(Colour::Yellow), qRgb(0xfd, 0xd8, 0x35));
    QCOMPARE(Markup::rgbOf(Colour::Green), qRgb(0x43, 0xa0, 0x47));
    QCOMPARE(Markup::rgbOf(Colour::Blue), qRgb(0x1e, 0x88, 0xe5));
    for (const Colour colour : all) {
        QCOMPARE(qAlpha(Markup::rgbOf(colour)), 255);
    }
}

/** Translucent white round a dark colour, translucent black round a light one, by Android's weights. */
void TestAirPhotoMarkup::theHaloStandsOutFromTheColour()
{
    const QRgb lightHalo = qRgba(255, 255, 255, 0xcc);
    const QRgb darkHalo = qRgba(0, 0, 0, 0xcc);
    QCOMPARE(Markup::haloOf(Markup::rgbOf(Colour::White)), darkHalo);
    QCOMPARE(Markup::haloOf(Markup::rgbOf(Colour::Yellow)), darkHalo);
    QCOMPARE(Markup::haloOf(Markup::rgbOf(Colour::Black)), lightHalo);
    QCOMPARE(Markup::haloOf(Markup::rgbOf(Colour::Red)), lightHalo);
    QCOMPARE(Markup::haloOf(Markup::rgbOf(Colour::Green)), lightHalo);
    QCOMPARE(Markup::haloOf(Markup::rgbOf(Colour::Blue)), lightHalo);
    // The edge: a weight of 128 000 is light, one less dark.
    QCOMPARE(Markup::haloOf(qRgb(4, 210, 31)), darkHalo);
    QCOMPARE(Markup::haloOf(qRgb(6, 215, 0)), lightHalo);
}

/** A line is a 150th of the longer side, at least 2; words a 16th, at least 12. */
void TestAirPhotoMarkup::aLineAndWordsAreSizedByThePicture()
{
    QCOMPARE(Markup::lineWidth(QSize(3000, 2000)), 20.0);
    QCOMPARE(Markup::lineWidth(QSize(2000, 3000)), 20.0);
    QCOMPARE(Markup::lineWidth(QSize(150, 90)), 2.0);
    QCOMPARE(Markup::lineWidth(QSize(450, 90)), 3.0);
    QCOMPARE(Markup::wordsSize(QSize(2560, 1920)), 160.0);
    QCOMPARE(Markup::wordsSize(QSize(1920, 2560)), 160.0);
    QCOMPARE(Markup::wordsSize(QSize(100, 50)), 12.0);
    QCOMPARE(Markup::wordsSize(QSize(320, 50)), 20.0);
    const Mark line = Markup::line(qRgb(1, 2, 3), QSize(3000, 2000), QPointF(5, 6));
    QCOMPARE(line.kind, Mark::Kind::Line);
    QCOMPARE(line.width, 20.0);
    QCOMPARE(line.colour, qRgb(1, 2, 3));
    QCOMPARE(line.points, QVector<QPointF>{QPointF(5, 6)});
}

/** The spaces and line breaks round the words go, a break inside is a space, and 120 characters at most. */
void TestAirPhotoMarkup::wordsAreTrimmedAndCutWholeAtTheirLimit()
{
    QCOMPARE(Markup::wordsOf(QStringLiteral("  Hello \n there\t ")), QStringLiteral("Hello   there"));
    QCOMPARE(Markup::wordsOf(QStringLiteral("one\r\ntwo")), QStringLiteral("one  two"));
    QCOMPARE(Markup::wordsOf(QStringLiteral(" \n\t ")), QString());
    QCOMPARE(Markup::wordsOf(QString(130, QLatin1Char('a'))), QString(120, QLatin1Char('a')));
    QCOMPARE(Markup::wordsOf(QString(120, QLatin1Char('a'))), QString(120, QLatin1Char('a')));
    // A character outside the basic plane across the limit goes whole.
    const QString smile = QString::fromUtf8("\xF0\x9F\x98\x80");
    QCOMPARE(smile.size(), 2);
    const QString across = QString(119, QLatin1Char('b')) + smile + QStringLiteral("c");
    QCOMPARE(Markup::wordsOf(across), QString(119, QLatin1Char('b')));
    const QString within = QString(118, QLatin1Char('b')) + smile + QStringLiteral("c");
    QCOMPARE(Markup::wordsOf(within), QString(118, QLatin1Char('b')) + smile);
    // Cut in the middle of the words, they lose the spaces at their new end.
    QCOMPARE(Markup::wordsOf(QString(119, QLatin1Char('d')) + QStringLiteral(" e")), QString(119, QLatin1Char('d')));
    // While typed: cut, its spaces kept.
    QCOMPARE(Markup::withinLimit(QStringLiteral(" x ")), QStringLiteral(" x "));
    QCOMPARE(Markup::withinLimit(QString(121, QLatin1Char(' '))), QString(120, QLatin1Char(' ')));
    QCOMPARE(Markup::withinLimit(QString(119, QLatin1Char('b')) + smile), QString(119, QLatin1Char('b')));
}

/** Words of the colour chosen, at the size of the picture, in its middle; nothing left is no words. */
void TestAirPhotoMarkup::wordsStartInTheMiddleOfThePicture()
{
    const Mark words = Markup::words(qRgb(9, 8, 7), QStringLiteral("  Salam  "), QSize(800, 600));
    QCOMPARE(words.kind, Mark::Kind::Words);
    QCOMPARE(words.text, QStringLiteral("Salam"));
    QCOMPARE(words.colour, qRgb(9, 8, 7));
    QCOMPARE(words.size, 50.0);
    QCOMPARE(words.at, QPointF(400, 300));
    QCOMPARE(Markup::words(qRgb(9, 8, 7), QStringLiteral("   "), QSize(800, 600)).text, QString());
    QCOMPARE(Markup::words(qRgb(9, 8, 7), QStringLiteral("x"), QSize(801, 601)).at, QPointF(400.5, 300.5));
}

/** From the first point to the last through the middle of each step; one point alone is a dot a hundredth long. */
void TestAirPhotoMarkup::aLineGoesThroughTheMiddleOfItsStepsAndAClickIsADot()
{
    QVERIFY(Markup::pathOf({}).isEmpty());

    const QPainterPath dot = Markup::pathOf({QPointF(10, 20)});
    QCOMPARE(dot.elementCount(), 2);
    QCOMPARE(QPointF(dot.elementAt(0)), QPointF(10, 20));
    QCOMPARE(dot.currentPosition(), QPointF(10.01, 20));

    const QVector<QPointF> points{QPointF(0, 0), QPointF(100, 0), QPointF(100, 100)};
    const QPainterPath path = Markup::pathOf(points);
    QCOMPARE(QPointF(path.elementAt(0)), QPointF(0, 0));
    QCOMPARE(path.currentPosition(), QPointF(100, 100));
    // Two curves: to the middle of each step, each led by the point before it; then a line to the last point.
    QCOMPARE(path.elementCount(), 1 + 2 * 3 + 1);
    QCOMPARE(path.elementAt(1).type, QPainterPath::CurveToElement);
    QCOMPARE(QPointF(path.elementAt(3)), QPointF(50, 0));
    QCOMPARE(QPointF(path.elementAt(6)), QPointF(100, 50));
    QCOMPARE(path.elementAt(7).type, QPainterPath::LineToElement);
    // It rounds the corner: through the middle of the curve from (50, 0) to (100, 50), never at the corner itself.
    qreal toMiddle = 1000;
    qreal toCorner = 1000;
    for (int i = 0; i <= 1000; ++i) {
        const QPointF at = path.pointAtPercent(i / 1000.0);
        toMiddle = std::min(toMiddle, QLineF(at, QPointF(87.5, 12.5)).length());
        toCorner = std::min(toCorner, QLineF(at, QPointF(100, 0)).length());
    }
    QVERIFY2(toMiddle < 0.5, qPrintable(QString::number(toMiddle)));
    QVERIFY2(toCorner > 15, qPrintable(QString::number(toCorner)));
}

/** A point off the picture comes back to its edge; one on it stays. */
void TestAirPhotoMarkup::aPointIsKeptOnThePicture()
{
    const QSize size(400, 300);
    QCOMPARE(Markup::keptOn(QPointF(-5, 10), size), QPointF(0, 10));
    QCOMPARE(Markup::keptOn(QPointF(405, -1), size), QPointF(400, 0));
    QCOMPARE(Markup::keptOn(QPointF(12.5, 301), size), QPointF(12.5, 300));
    QCOMPARE(Markup::keptOn(QPointF(200, 150), size), QPointF(200, 150));
}

/**
 * The lines in their colours where they went, round at their ends, the later over the earlier, cut at the picture's
 * edges; the picture itself stays as it was; an empty one makes none.
 */
void TestAirPhotoMarkup::linesAreDrawnOnACopyOnly()
{
    const QSize size(300, 150);
    const QImage picture = plain(size, white);
    const QRgb red = Markup::rgbOf(Colour::Red);
    const QRgb blue = Markup::rgbOf(Colour::Blue);
    // Width 2 on a picture this small: drawn wider for the probes.
    Mark across = lineThrough(red, size, {QPointF(20, 50), QPointF(150, 50), QPointF(280, 50)});
    across.width = 10;
    Mark down = lineThrough(blue, size, {QPointF(150, 0), QPointF(150, 150)});
    down.width = 10;
    Mark dot = Markup::line(red, size, QPointF(40, 120));
    dot.width = 12;
    // A line that runs off the picture is cut there.
    Mark off = lineThrough(blue, size, {QPointF(250, 120), QPointF(400, 120)});
    off.width = 10;

    const QImage drawn = Markup::drawn(picture, {across, down, dot, off}, QFont());
    QCOMPARE(drawn.size(), size);
    QVERIFY(near(drawn.pixel(60, 50), red, 2));
    QVERIFY(near(drawn.pixel(260, 52), red, 2));
    // The later over the earlier.
    QVERIFY(near(drawn.pixel(150, 50), blue, 2));
    QVERIFY(near(drawn.pixel(150, 100), blue, 2));
    // Round ends: the line reaches past its last point by half its width.
    QVERIFY(near(drawn.pixel(17, 50), red, 40));
    QVERIFY(near(drawn.pixel(12, 50), white, 2));
    // A click is a dot as wide as the line.
    QVERIFY(near(drawn.pixel(40, 120), red, 2));
    QVERIFY(near(drawn.pixel(44, 120), red, 40));
    QVERIFY(near(drawn.pixel(52, 120), white, 2));
    QVERIFY(near(drawn.pixel(299, 120), blue, 2));
    // Where nothing went.
    QVERIFY(near(drawn.pixel(60, 20), white, 2));
    QVERIFY(near(drawn.pixel(60, 80), white, 2));
    // The picture drawn on is a copy.
    QVERIFY(near(picture.pixel(60, 50), white, 0));
    QVERIFY(near(picture.pixel(150, 100), white, 0));

    QCOMPARE(Markup::drawn(picture, {}, QFont()), picture.convertToFormat(QImage::Format_RGB32));
    QVERIFY(Markup::drawn(QImage(), {across}, QFont()).isNull());
    // A picture with alpha keeps it.
    QImage clear(size, QImage::Format_ARGB32);
    clear.fill(Qt::transparent);
    const QImage onClear = Markup::drawn(clear, {across}, QFont());
    QVERIFY(onClear.hasAlphaChannel());
    QCOMPARE(qAlpha(onClear.pixel(60, 20)), 0);
    QCOMPARE(qAlpha(onClear.pixel(60, 50)), 255);
}

/**
 * Draw and write reads the photo at the size it goes at, the longer side 2560 (Android's MAX_SIDE_PX), upright, so the
 * copy is not scaled again; Crop and rotate still reads it at twice that.
 */
void TestAirPhotoMarkup::aDrawingIsReadAtTheSizeItGoesAt()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QString path = folder.filePath(QStringLiteral("large.jpg"));
    QVERIFY(plain(QSize(3000, 2400), white).save(path, "JPEG", 80));
    QByteArray icc;
    Edits::Step step = Edits::Step::Open;
    const QImage drawing = Edits::read(path, &step, &icc, Edits::longestSide);
    QCOMPARE(step, Edits::Step::None);
    QCOMPARE(drawing.size(), QSize(2560, 2048));
    QVERIFY(icc.isEmpty());
    QCOMPARE(Edits::read(path).size(), QSize(3000, 2400));
    // A smaller one is never enlarged.
    const QString small = folder.filePath(QStringLiteral("small.png"));
    QVERIFY(plain(QSize(640, 480), white).save(small, "PNG"));
    QCOMPARE(Edits::read(small, nullptr, nullptr, Edits::longestSide).size(), QSize(640, 480));
}

QTEST_GUILESS_MAIN(TestAirPhotoMarkup)
#include "airphotomarkup_test.moc"
