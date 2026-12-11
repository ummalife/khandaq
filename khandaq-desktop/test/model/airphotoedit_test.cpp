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

// KHANDAQ (parity MED-02, 10.12.2026): the crop and the turns of a photo before it goes (Air::PhotoEdit): the
// geometry of the turns, the proportions and the frame's drags and keys; the picture of an edit probed pixel by
// pixel; the file that goes: upright from its EXIF orientation, as large as the phones send an edit, with its pixels
// and the photo's RGB colour profile alone (no EXIF, GPS place, camera nor comment of the photo chosen), under the
// photo's own name in a folder of its own, and the photo chosen never written. Every picture is made by the test.

#include "src/model/air/airphoto.h"
#include "src/model/air/airphotoedit.h"

#include <QBuffer>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QImageReader>
#include <QImageWriter>
#include <QPainter>
#include <QRegularExpression>
#include <QTemporaryDir>
#include <QtEndian>
#include <QtGlobal>
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
#include <QColorSpace>
#endif
#include <QtTest/QtTest>

#include <cstdlib>

namespace Edits = Air::PhotoEdit;
using Edits::Edit;
using Edits::Grip;
using Edits::Ratio;

namespace {

const QRgb red = qRgb(255, 0, 0);
const QRgb green = qRgb(0, 200, 0);
const QRgb blue = qRgb(0, 0, 255);
const QRgb white = qRgb(255, 255, 255);

/** A picture of four quarters: red at the top left, green at the top right, blue at the bottom left, white. */
QImage quarters(const QSize& size)
{
    QImage picture(size, QImage::Format_RGB32);
    QPainter painter(&picture);
    const int halfWidth = size.width() / 2;
    const int halfHeight = size.height() / 2;
    painter.fillRect(QRect(0, 0, halfWidth, halfHeight), QColor(red));
    painter.fillRect(QRect(halfWidth, 0, size.width() - halfWidth, halfHeight), QColor(green));
    painter.fillRect(QRect(0, halfHeight, halfWidth, size.height() - halfHeight), QColor(blue));
    painter.fillRect(QRect(halfWidth, halfHeight, size.width() - halfWidth, size.height() - halfHeight),
                     QColor(white));
    return picture;
}

bool near(QRgb a, QRgb b, int tolerance)
{
    return std::abs(qRed(a) - qRed(b)) <= tolerance && std::abs(qGreen(a) - qGreen(b)) <= tolerance
           && std::abs(qBlue(a) - qBlue(b)) <= tolerance;
}

QByteArray plainJpeg(const QImage& picture, int quality = 95)
{
    QByteArray bytes;
    QBuffer buffer(&bytes);
    buffer.open(QIODevice::WriteOnly);
    QImageWriter writer(&buffer, QByteArrayLiteral("jpg"));
    writer.setQuality(quality);
    writer.write(picture);
    return bytes;
}

void putShort(QByteArray& into, int at, quint16 value)
{
    qToLittleEndian<quint16>(value, reinterpret_cast<uchar*>(into.data()) + at);
}

void putLong(QByteArray& into, int at, quint32 value)
{
    qToLittleEndian<quint32>(value, reinterpret_cast<uchar*>(into.data()) + at);
}

QByteArray segmentOf(uchar marker, const QByteArray& body)
{
    QByteArray segment;
    segment.append(static_cast<char>(0xFF));
    segment.append(static_cast<char>(marker));
    segment.append(static_cast<char>(((body.size() + 2) >> 8) & 0xFF));
    segment.append(static_cast<char>((body.size() + 2) & 0xFF));
    return segment + body;
}

/** EXIF written by the test, little endian: the orientation, a camera ("TestCam") and a GPS place (55 N). */
QByteArray exifSegment(int orientation)
{
    QByteArray tiff(200, '\0');
    tiff[0] = 'I';
    tiff[1] = 'I';
    putShort(tiff, 2, 42);
    putLong(tiff, 4, 8);
    int at = 8;
    putShort(tiff, at, 3);
    at += 2;
    const auto entry = [&tiff, &at](quint16 tag, quint16 type, quint32 count, quint32 value) {
        putShort(tiff, at, tag);
        putShort(tiff, at + 2, type);
        putLong(tiff, at + 4, count);
        putLong(tiff, at + 8, value);
        at += 12;
    };
    const int make = 8 + 2 + 3 * 12 + 4;
    const int gps = make + 8;
    entry(0x010F, 2, 8, static_cast<quint32>(make));
    entry(0x0112, 3, 1, static_cast<quint32>(orientation));
    entry(0x8825, 4, 1, static_cast<quint32>(gps));
    putLong(tiff, at, 0);
    tiff.replace(make, 8, QByteArray("TestCam\0", 8));
    at = gps;
    putShort(tiff, at, 2);
    at += 2;
    const int latitude = gps + 2 + 2 * 12 + 4;
    entry(0x0001, 2, 2, static_cast<quint32>('N'));
    entry(0x0002, 5, 3, static_cast<quint32>(latitude));
    putLong(tiff, at, 0);
    const quint32 parts[] = {55, 1, 45, 1, 0, 1};
    for (int index = 0; index < 6; ++index) {
        putLong(tiff, latitude + 4 * index, parts[index]);
    }
    tiff.truncate(latitude + 24);
    return segmentOf(0xE1, QByteArray("Exif\0\0", 6) + tiff);
}

/** A JPEG of picture with EXIF (orientation, camera, GPS), an ICC profile and a comment after its APP0. */
QByteArray jpegWithMetadata(const QImage& picture, int orientation)
{
    const QByteArray plain = plainJpeg(picture);
    const int app0 = 4 + ((static_cast<uchar>(plain.at(4)) << 8) | static_cast<uchar>(plain.at(5)));
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    const QByteArray icc = QColorSpace(QColorSpace::SRgb).iccProfile();
#else
    QByteArray icc(128, '\0');
    icc.replace(36, 4, "acsp");
#endif
    QByteArray extra = exifSegment(orientation);
    if (!icc.isEmpty()) {
        extra += segmentOf(0xE2, QByteArray("ICC_PROFILE\0\x01\x01", 14) + icc);
    }
    extra += segmentOf(0xFE, QByteArrayLiteral("a comment the camera wrote"));
    return plain.left(app0) + extra + plain.mid(app0);
}

bool writeFile(const QString& path, const QByteArray& bytes)
{
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size();
}

QByteArray readFile(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

QImage decoded(const QByteArray& bytes)
{
    QImage picture;
    picture.loadFromData(bytes);
    return picture;
}

} // namespace

class TestAirPhotoEdit : public QObject
{
    Q_OBJECT

private slots:
    void turnsSwapTheSidesAndCarryAFrame();
    void fourTurnsComeBackAndTheRatioTurnsWithTheFrame();
    void aRatioIsTheLargestFrameOfItWhereTheFrameWas();
    void aFreeFrameIsDraggedByItsEdgesCornersAndInside();
    void aHeldFrameKeepsItsRatio();
    void theArrowsMoveAndResizeTheFrameOnThePicture();
    void anEditOfNothingChangesNothing();
    void thePictureOfAnEditIsTurnedLeftAndCutPixelForPixel();
    void whatGoesIsAJpegOfThePixelsAtMost2560();
    void aPhotoOnItsSideIsReadUprightAndWrittenUprightWithItsProfileAlone();
    void aDisplayP3PhotoKeepsItsProfileAndItsPixels();
    void aProfileGoesInPartsAndOnlyAWholeRgbOne();
    void anEditIsWrittenUnderThePhotosNameInAFolderOfItsOwn();
    void onlyJpegAndPngAreEdited();
    void aPhotoThatCannotBeReadSaysItsStep();
};

void TestAirPhotoEdit::turnsSwapTheSidesAndCarryAFrame()
{
    QCOMPARE(Edits::turnedSize(QSize(40, 30), 0), QSize(40, 30));
    QCOMPARE(Edits::turnedSize(QSize(40, 30), 1), QSize(30, 40));
    QCOMPARE(Edits::turnedSize(QSize(40, 30), 2), QSize(40, 30));
    QCOMPARE(Edits::turnedSize(QSize(40, 30), 3), QSize(30, 40));
    // The whole picture stays whole; its top left quarter goes to the bottom left once turned to the left.
    QCOMPARE(Edits::turnedLeft(QRect(0, 0, 40, 30), QSize(40, 30)), QRect(0, 0, 30, 40));
    QCOMPARE(Edits::turnedLeft(QRect(0, 0, 20, 15), QSize(40, 30)), QRect(0, 20, 15, 20));
    // The pixel at the top right is at the top left.
    QCOMPARE(Edits::turnedLeft(QRect(39, 0, 1, 1), QSize(40, 30)), QRect(0, 0, 1, 1));
    QCOMPARE(Edits::turnedLeft(QRect(5, 7, 11, 3), QSize(40, 30)), QRect(7, 24, 3, 11));
}

void TestAirPhotoEdit::fourTurnsComeBackAndTheRatioTurnsWithTheFrame()
{
    const QSize upright(4000, 3000);
    Edit edit = Edits::withRatio(Edit(), Ratio::FourThree, upright);
    edit.crop = QRect(100, 200, 1200, 900);
    const Edit start = edit;
    Edit once = Edits::turned(edit, upright);
    QCOMPARE(once.turns, 1);
    QCOMPARE(once.ratio, Ratio::ThreeFour);
    QCOMPARE(once.crop, QRect(200, 4000 - 100 - 1200, 900, 1200));
    QCOMPARE(Edits::frameOf(once, upright).size(), QSize(900, 1200));
    for (int i = 0; i < 3; ++i) {
        once = Edits::turned(once, upright);
    }
    QCOMPARE(once, start);
    // The proportions that do not turn stay; Free stays free and a frame of none stays none.
    QCOMPARE(Edits::turnedRatio(Ratio::Square), Ratio::Square);
    QCOMPARE(Edits::turnedRatio(Ratio::Original), Ratio::Original);
    QCOMPARE(Edits::turnedRatio(Ratio::SixteenNine), Ratio::NineSixteen);
    QCOMPARE(Edits::turnedRatio(Ratio::NineSixteen), Ratio::SixteenNine);
    const Edit plain = Edits::turned(Edit(), upright);
    QVERIFY(plain.crop.isNull());
    QCOMPARE(Edits::frameOf(plain, upright), QRect(0, 0, 3000, 4000));
}

void TestAirPhotoEdit::aRatioIsTheLargestFrameOfItWhereTheFrameWas()
{
    const QSize upright(4000, 3000);
    QCOMPARE(Edits::frameOf(Edits::withRatio(Edit(), Ratio::Original, upright), upright), QRect(0, 0, 4000, 3000));
    QCOMPARE(Edits::withRatio(Edit(), Ratio::Square, upright).crop, QRect(500, 0, 3000, 3000));
    QCOMPARE(Edits::withRatio(Edit(), Ratio::SixteenNine, upright).crop, QRect(0, 375, 4000, 2250));
    // 3000 * 9 / 16 = 1687.5, half up.
    QCOMPARE(Edits::withRatio(Edit(), Ratio::NineSixteen, upright).crop, QRect(1156, 0, 1688, 3000));
    QCOMPARE(Edits::withRatio(Edit(), Ratio::ThreeFour, upright).crop, QRect(875, 0, 2250, 3000));
    // Centred where the frame was, kept on the picture.
    Edit moved;
    moved.crop = QRect(3000, 0, 1000, 1000);
    QCOMPARE(Edits::withRatio(moved, Ratio::Square, upright).crop, QRect(1000, 0, 3000, 3000));
    moved.crop = QRect(0, 0, 400, 300);
    QCOMPARE(Edits::withRatio(moved, Ratio::SixteenNine, upright).crop, QRect(0, 0, 4000, 2250));
    // Of the picture as turned: Original of a picture turned once is 3:4.
    Edit turnedOnce;
    turnedOnce.turns = 1;
    QCOMPARE(Edits::frameOf(Edits::withRatio(turnedOnce, Ratio::Original, upright), upright),
             QRect(0, 0, 3000, 4000));
    QCOMPARE(Edits::withRatio(turnedOnce, Ratio::Square, upright).crop, QRect(0, 500, 3000, 3000));
    // Free lets the frame be.
    moved.crop = QRect(10, 20, 30, 40);
    QCOMPARE(Edits::withRatio(moved, Ratio::Free, upright).crop, QRect(10, 20, 30, 40));
    QCOMPARE(Edits::valueOf(Ratio::Free, upright), 0.0);
    QCOMPARE(Edits::valueOf(Ratio::Original, QSize(300, 200)), 1.5);
}

void TestAirPhotoEdit::aFreeFrameIsDraggedByItsEdgesCornersAndInside()
{
    const QSize bounds(1000, 800);
    const QRect frame(100, 100, 500, 400);
    QCOMPARE(Edits::dragged(frame, Grip::Inside, QPoint(50, -30), bounds, 0), QRect(150, 70, 500, 400));
    // Never off the picture.
    QCOMPARE(Edits::dragged(frame, Grip::Inside, QPoint(-500, 900), bounds, 0), QRect(0, 400, 500, 400));
    QCOMPARE(Edits::dragged(frame, Grip::Right, QPoint(100, 77), bounds, 0), QRect(100, 100, 600, 400));
    QCOMPARE(Edits::dragged(frame, Grip::Left, QPoint(-300, 0), bounds, 0), QRect(0, 100, 600, 400));
    QCOMPARE(Edits::dragged(frame, Grip::Top, QPoint(0, 50), bounds, 0), QRect(100, 150, 500, 350));
    QCOMPARE(Edits::dragged(frame, Grip::Bottom, QPoint(0, 900), bounds, 0), QRect(100, 100, 500, 700));
    QCOMPARE(Edits::dragged(frame, Grip::BottomRight, QPoint(-100, -50), bounds, 0), QRect(100, 100, 400, 350));
    QCOMPARE(Edits::dragged(frame, Grip::TopLeft, QPoint(20, 30), bounds, 0), QRect(120, 130, 480, 370));
    // Never under the least side: an edge pulled past the other stops short of it.
    QCOMPARE(Edits::dragged(frame, Grip::Right, QPoint(-1000, 0), bounds, 0),
             QRect(100, 100, Edits::leastSide, 400));
    QCOMPARE(Edits::dragged(frame, Grip::TopRight, QPoint(-1000, 1000), bounds, 0),
             QRect(100, 500 - Edits::leastSide, Edits::leastSide, Edits::leastSide));
    QCOMPARE(Edits::dragged(frame, Grip::Left, QPoint(1000, 0), bounds, 0),
             QRect(600 - Edits::leastSide, 100, Edits::leastSide, 400));
    QCOMPARE(Edits::dragged(frame, Grip::Top, QPoint(0, 1000), bounds, 0),
             QRect(100, 500 - Edits::leastSide, 500, Edits::leastSide));
    // A press that holds nothing moves nothing.
    QCOMPARE(Edits::dragged(frame, Grip::None, QPoint(10, 10), bounds, 0), frame);
}

void TestAirPhotoEdit::aHeldFrameKeepsItsRatio()
{
    const QSize bounds(1600, 1200);
    const QRect square(400, 300, 400, 400);
    // A corner leads by the side that moved further, the opposite corner stays.
    QCOMPARE(Edits::dragged(square, Grip::BottomRight, QPoint(100, 20), bounds, 1.0), QRect(400, 300, 500, 500));
    QCOMPARE(Edits::dragged(square, Grip::TopLeft, QPoint(10, 100), bounds, 1.0), QRect(500, 400, 300, 300));
    // As far as the picture goes from the corner that stays.
    QCOMPARE(Edits::dragged(square, Grip::BottomRight, QPoint(2000, 0), bounds, 1.0), QRect(400, 300, 900, 900));
    // An edge keeps the middle of the other two.
    QCOMPARE(Edits::dragged(square, Grip::Right, QPoint(200, 0), bounds, 1.0), QRect(400, 200, 600, 600));
    QCOMPARE(Edits::dragged(square, Grip::Top, QPoint(0, -100), bounds, 1.0), QRect(350, 200, 500, 500));
    // 16:9 from a corner: 640 wide is 360 high.
    const QRect wide(0, 0, 320, 180);
    const QRect grown = Edits::dragged(wide, Grip::BottomRight, QPoint(320, 0), bounds, 16.0 / 9.0);
    QCOMPARE(grown, QRect(0, 0, 640, 360));
    // Never under the least side either way.
    const QRect small = Edits::dragged(wide, Grip::BottomRight, QPoint(-400, -400), bounds, 16.0 / 9.0);
    QCOMPARE(small.height(), Edits::leastSide);
    QCOMPARE(small.width(), qRound(Edits::leastSide * 16.0 / 9.0));
}

void TestAirPhotoEdit::theArrowsMoveAndResizeTheFrameOnThePicture()
{
    const QSize bounds(1000, 800);
    QCOMPARE(Edits::keyStep(bounds), 8);
    QCOMPARE(Edits::keyStep(QSize(40, 30)), 1);
    const QRect frame(100, 100, 500, 400);
    QCOMPARE(Edits::moved(frame, QPoint(8, 0), bounds), QRect(108, 100, 500, 400));
    QCOMPARE(Edits::moved(frame, QPoint(0, -800), bounds), QRect(100, 0, 500, 400));
    QCOMPARE(Edits::moved(frame, QPoint(800, 800), bounds), QRect(500, 400, 500, 400));
    // Free: the right edge or the bottom one.
    QCOMPARE(Edits::resized(frame, QPoint(-80, 0), bounds, 0), QRect(100, 100, 420, 400));
    QCOMPARE(Edits::resized(frame, QPoint(0, 80), bounds, 0), QRect(100, 100, 500, 480));
    // Held: the bottom right corner follows the side that changed, shrinking too.
    const QRect square(100, 100, 400, 400);
    QCOMPARE(Edits::resized(square, QPoint(-80, 0), bounds, 1.0), QRect(100, 100, 320, 320));
    QCOMPARE(Edits::resized(square, QPoint(0, 80), bounds, 1.0), QRect(100, 100, 480, 480));
    QCOMPARE(Edits::resized(square, QPoint(0, 8000), bounds, 1.0), QRect(100, 100, 700, 700));
}

void TestAirPhotoEdit::anEditOfNothingChangesNothing()
{
    const QSize upright(400, 300);
    QVERIFY(Edits::changesNothing(Edit(), upright));
    Edit whole;
    whole.crop = QRect(0, 0, 400, 300);
    whole.ratio = Ratio::Original;
    QVERIFY(Edits::changesNothing(whole, upright));
    Edit turnedOnce;
    turnedOnce.turns = 1;
    QVERIFY(!Edits::changesNothing(turnedOnce, upright));
    Edit cut;
    cut.crop = QRect(0, 0, 399, 300);
    QVERIFY(!Edits::changesNothing(cut, upright));
    // Four turns are none.
    Edit round = Edit();
    for (int i = 0; i < 4; ++i) {
        round = Edits::turned(round, upright);
    }
    QVERIFY(Edits::changesNothing(round, upright));
}

void TestAirPhotoEdit::thePictureOfAnEditIsTurnedLeftAndCutPixelForPixel()
{
    const QImage picture = quarters(QSize(40, 30));
    QCOMPARE(Edits::applied(picture, Edit()), picture);
    Edit edit;
    edit.turns = 1;
    const QImage turned = Edits::applied(picture, edit);
    QCOMPARE(turned.size(), QSize(30, 40));
    // Turned to the left: the top right quarter (green) is at the top left, the top left one (red) at the bottom
    // left, the bottom right one (white) at the top right, the bottom left one (blue) at the bottom right.
    QCOMPARE(turned.pixel(2, 2), green);
    QCOMPARE(turned.pixel(2, 37), red);
    QCOMPARE(turned.pixel(27, 2), white);
    QCOMPARE(turned.pixel(27, 37), blue);
    // Every pixel where the turn puts it.
    for (int y = 0; y < 30; ++y) {
        for (int x = 0; x < 40; ++x) {
            QCOMPARE(turned.pixel(y, 39 - x), picture.pixel(x, y));
        }
    }
    // Cut after the turn: the top left quarter of the turned picture is green alone.
    edit.crop = QRect(0, 0, 15, 20);
    const QImage cut = Edits::applied(picture, edit);
    QCOMPARE(cut.size(), QSize(15, 20));
    for (int y = 0; y < 20; ++y) {
        for (int x = 0; x < 15; ++x) {
            QCOMPARE(cut.pixel(x, y), green);
        }
    }
    // Two turns: upside down.
    Edit half;
    half.turns = 2;
    const QImage down = Edits::applied(picture, half);
    QCOMPARE(down.size(), QSize(40, 30));
    QCOMPARE(down.pixel(2, 2), white);
    QCOMPARE(down.pixel(37, 27), red);
    // Three: to the right.
    Edit right;
    right.turns = 3;
    const QImage toRight = Edits::applied(picture, right);
    QCOMPARE(toRight.pixel(2, 2), blue);
    QCOMPARE(toRight.pixel(27, 2), red);
}

void TestAirPhotoEdit::whatGoesIsAJpegOfThePixelsAtMost2560()
{
    // Larger than an edit goes: its longer side comes down to 2560, as Android's crop writes one.
    const QImage picture = quarters(QSize(6000, 1000));
    Edit edit;
    const QByteArray bytes = Edits::encoded(picture, edit);
    QVERIFY(Air::Photo::jpegIsClean(bytes));
    QImageReader reader;
    QBuffer buffer;
    buffer.setData(bytes);
    QVERIFY(buffer.open(QIODevice::ReadOnly));
    reader.setDevice(&buffer);
    QCOMPARE(reader.format(), QByteArray("jpeg"));
    QCOMPARE(reader.size(), QSize(Edits::longestSide, 427));
    // A crop smaller than that goes at its own size, never enlarged; its pixels as they were.
    edit.crop = QRect(2900, 450, 200, 100);
    const QImage small = decoded(Edits::encoded(picture, edit));
    QCOMPARE(small.size(), QSize(200, 100));
    QVERIFY(near(small.pixel(10, 10), red, 24));
    QVERIFY(near(small.pixel(190, 10), green, 24));
    QVERIFY(near(small.pixel(10, 90), blue, 24));
    QVERIFY(near(small.pixel(190, 90), white, 24));
    // Nothing to encode, nothing goes.
    QVERIFY(Edits::encoded(QImage(), Edit()).isEmpty());
}

void TestAirPhotoEdit::aPhotoOnItsSideIsReadUprightAndWrittenUprightWithItsProfileAlone()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    // Stored on its side, 400 by 300, with orientation 6: upright it is 300 by 400, the stored top left at the top
    // right.
    const QImage stored = quarters(QSize(400, 300));
    const QString path = folder.filePath(QStringLiteral("IMG_0042.jpg"));
    const QByteArray source = jpegWithMetadata(stored, 6);
    QVERIFY(writeFile(path, source));
    QVERIFY(source.contains("TestCam"));
    QVERIFY(source.contains("a comment the camera wrote"));
    Edits::Step step = Edits::Step::Open;
    QByteArray icc;
    const QImage upright = Edits::read(path, &step, &icc);
    QCOMPARE(step, Edits::Step::None);
    QCOMPARE(upright.size(), QSize(300, 400));
    QVERIFY(near(upright.pixel(290, 10), red, 40));
    QVERIFY(near(upright.pixel(10, 10), blue, 40));
    QVERIFY(!upright.hasAlphaChannel());
    QVERIFY(upright.textKeys().isEmpty());
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    QVERIFY(!upright.colorSpace().isValid());
    // The photo's RGB profile is what the edit carries.
    QCOMPARE(icc, QColorSpace(QColorSpace::SRgb).iccProfile());
#endif

    // Its right half (red over green, upright) turned once to the left: 400 wide, 150 high, red at the left.
    Edit edit;
    edit.crop = QRect(150, 0, 150, 400);
    edit = Edits::turned(edit, upright.size());
    const QString out = Edits::write(upright, edit, folder.filePath(QStringLiteral("images")), path, &step, icc);
    QCOMPARE(step, Edits::Step::None);
    QVERIFY(!out.isEmpty());
    const QByteArray bytes = readFile(out);
    // The profile and nothing else of the photo: no EXIF (orientation, camera, place), no comment.
    QStringList markers = Air::Photo::jpegMarkers(bytes);
    QVERIFY(!markers.contains(QStringLiteral("APP1")));
    QVERIFY(!markers.contains(QStringLiteral("COM")));
    QVERIFY(!bytes.contains("Exif"));
    QVERIFY(!bytes.contains("TestCam"));
    QVERIFY(!bytes.contains("a comment the camera wrote"));
    QCOMPARE(Edits::iccOfData(bytes), icc);
    // Every other marker is one of a file with nothing but its pixels.
    QCOMPARE(markers.count(QStringLiteral("APP2")), icc.isEmpty() ? 0 : 1);
    markers.removeAll(QStringLiteral("APP2"));
    const QStringList pixelsOnly{QStringLiteral("SOI"), QStringLiteral("APP0"), QStringLiteral("DQT"),
                                 QStringLiteral("SOF0"), QStringLiteral("SOF1"), QStringLiteral("SOF2"),
                                 QStringLiteral("DHT"), QStringLiteral("DRI"), QStringLiteral("SOS"),
                                 QStringLiteral("EOI")};
    for (const QString& marker : markers) {
        QVERIFY2(pixelsOnly.contains(marker), qPrintable(markers.join(QLatin1Char(' '))));
    }
    // What a reader shows of it is what was edited, upright: nothing turns it again.
    QImageReader reader(out);
    reader.setAutoTransform(true);
    QCOMPARE(reader.transformation(), QImageIOHandler::TransformationNone);
    const QImage sent = reader.read();
    QCOMPARE(sent.size(), QSize(400, 150));
    QVERIFY(near(sent.pixel(10, 75), red, 40));
    QVERIFY(near(sent.pixel(390, 75), green, 40));
    // The photo chosen is never written.
    QCOMPARE(readFile(path), source);
    // Without a profile nothing of one is written.
    const QString plain = Edits::write(upright, edit, folder.filePath(QStringLiteral("images")), path, &step);
    QVERIFY(Air::Photo::jpegIsClean(readFile(plain)));
}

/**
 * A Display P3 photo keeps its pixels and its profile, so it shows the colours it had: turned to sRGB and written
 * without its profile, its red would be another (as the contract of the metadata of a photo wants, MEDIA-METADATA).
 */
void TestAirPhotoEdit::aDisplayP3PhotoKeepsItsProfileAndItsPixels()
{
#if QT_VERSION < QT_VERSION_CHECK(5, 14, 0)
    QSKIP("No colour spaces in this Qt: the profile is carried as bytes, read by the other tests");
#else
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QByteArray p3 = QColorSpace(QColorSpace::DisplayP3).iccProfile();
    QVERIFY(!p3.isEmpty());
    QImage picture(320, 240, QImage::Format_RGB32);
    picture.fill(qRgb(200, 40, 40));
    const QByteArray plain = plainJpeg(picture);
    const int app0 = 4 + ((static_cast<uchar>(plain.at(4)) << 8) | static_cast<uchar>(plain.at(5)));
    const QString path = folder.filePath(QStringLiteral("p3.jpg"));
    QVERIFY(writeFile(path, plain.left(app0) + segmentOf(0xE2, QByteArray("ICC_PROFILE\0\x01\x01", 14) + p3)
                                + plain.mid(app0)));
    // Turned to sRGB this red is another: the test means something.
    QImage converted = picture.copy();
    converted.setColorSpace(QColorSpace(QColorSpace::DisplayP3));
    converted.convertToColorSpace(QColorSpace(QColorSpace::SRgb));
    QVERIFY(!near(converted.pixel(10, 10), qRgb(200, 40, 40), 10));

    QByteArray icc;
    const QImage upright = Edits::read(path, nullptr, &icc);
    QCOMPARE(icc, p3);
    QVERIFY(near(upright.pixel(10, 10), qRgb(200, 40, 40), 8));
    Edit edit;
    edit.crop = QRect(0, 0, 100, 100);
    const QString out = Edits::write(upright, edit, folder.filePath(QStringLiteral("images")), path, nullptr, icc);
    QVERIFY(!out.isEmpty());
    const QByteArray bytes = readFile(out);
    QCOMPARE(Edits::iccOfData(bytes), p3);
    const QImage sent(out);
    QCOMPARE(sent.colorSpace(), QColorSpace(QColorSpace::DisplayP3));
    QVERIFY(near(sent.pixel(50, 50), qRgb(200, 40, 40), 8));

    // A PNG's profile (iCCP) goes the same way.
    QImage png = picture.copy();
    png.setColorSpace(QColorSpace(QColorSpace::DisplayP3));
    const QString pngPath = folder.filePath(QStringLiteral("p3.png"));
    QVERIFY(png.save(pngPath));
    if (!readFile(pngPath).contains("iCCP")) {
        QSKIP("This Qt writes no iCCP into a PNG");
    }
    const QByteArray fromPng = Edits::iccOf(pngPath);
    QVERIFY(!fromPng.isEmpty());
    QCOMPARE(QColorSpace::fromIccProfile(fromPng), QColorSpace(QColorSpace::DisplayP3));
#endif
}

/**
 * A profile larger than one segment is written in parts and read back whole; a profile of another colour space than
 * RGB, or one with a part missing, is not carried.
 */
void TestAirPhotoEdit::aProfileGoesInPartsAndOnlyAWholeRgbOne()
{
    const auto profile = [](int size, const char* space) {
        QByteArray icc(size, '\x5a');
        qToBigEndian<quint32>(static_cast<quint32>(size), reinterpret_cast<uchar*>(icc.data()));
        icc.replace(16, 4, space);
        icc.replace(36, 4, "acsp");
        return icc;
    };
    const QByteArray jpeg = plainJpeg(quarters(QSize(64, 48)));
    const QByteArray large = profile(100000, "RGB ");
    const QByteArray written = Edits::withIcc(jpeg, large);
    QCOMPARE(Air::Photo::jpegMarkers(written).count(QStringLiteral("APP2")), 2);
    QCOMPARE(Air::Photo::jpegMarkers(written).mid(0, 4),
             (QStringList{QStringLiteral("SOI"), QStringLiteral("APP0"), QStringLiteral("APP2"), QStringLiteral("APP2")}));
    QCOMPARE(Edits::iccOfData(written), large);
    QCOMPARE(QImage::fromData(written).size(), QSize(64, 48));
    // Nothing for nothing.
    QCOMPARE(Edits::withIcc(jpeg, QByteArray()), jpeg);
    QVERIFY(Edits::iccOfData(jpeg).isEmpty());
    // Of another colour space: not carried.
    QVERIFY(Edits::iccOfData(Edits::withIcc(jpeg, profile(3000, "CMYK"))).isEmpty());
    QCOMPARE(Edits::iccOfData(Edits::withIcc(jpeg, profile(3000, "RGB "))), profile(3000, "RGB "));
    // A part missing: the first of two alone.
    const QByteArray firstOnly = jpeg.left(20)
                                 + segmentOf(0xE2, QByteArray("ICC_PROFILE\0\x01\x02", 14) + large.left(65519))
                                 + jpeg.mid(20);
    QVERIFY(Edits::iccOfData(firstOnly).isEmpty());
    // Larger than the most that is carried.
    QVERIFY(Edits::iccOfData(Edits::withIcc(jpeg, profile(Edits::iccMostBytes + 1, "RGB "))).isEmpty());
}

void TestAirPhotoEdit::anEditIsWrittenUnderThePhotosNameInAFolderOfItsOwn()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QString images = folder.filePath(QStringLiteral("images"));
    const QImage picture = quarters(QSize(64, 48));
    Edit edit;
    edit.crop = QRect(0, 0, 32, 24);
    const QString chosen = folder.filePath(QStringLiteral("Screenshot 2026-12-10.png"));
    const QString first = Edits::write(picture, edit, images, chosen);
    const QString second = Edits::write(picture, edit, images, chosen);
    QVERIFY(!first.isEmpty());
    QVERIFY(!second.isEmpty());
    QVERIFY(first != second);
    for (const QString& path : {first, second}) {
        const QFileInfo info(path);
        QCOMPARE(info.fileName(), QStringLiteral("Screenshot 2026-12-10.jpg"));
        QCOMPARE(QDir::cleanPath(info.absoluteDir().absolutePath() + QStringLiteral("/..")), QDir::cleanPath(images));
        QVERIFY(QRegularExpression(QStringLiteral("^edit-[0-9a-f]{16}$")).match(info.absoluteDir().dirName()).hasMatch());
        QCOMPARE(decoded(readFile(path)).size(), QSize(32, 24));
    }
    // A photo with no name before its suffix goes under the name the desktop gives a picture it makes.
    QCOMPARE(QFileInfo(Edits::write(picture, edit, images, folder.filePath(QStringLiteral(".png")))).fileName(),
             QStringLiteral("Khandaq_Image.jpg"));

    // Discarded: the file and its folder go; nothing else is ever removed.
    QVERIFY(Edits::discard(first));
    QVERIFY(!QFileInfo::exists(first));
    QVERIFY(!QFileInfo::exists(QFileInfo(first).absolutePath()));
    QVERIFY(QFileInfo::exists(second));
    QVERIFY(writeFile(chosen, QByteArrayLiteral("the photo chosen")));
    QVERIFY(!Edits::discard(chosen));
    QVERIFY(QFileInfo::exists(chosen));
    // A folder that cannot be made writes nothing.
    QVERIFY(writeFile(folder.filePath(QStringLiteral("blocked")), QByteArrayLiteral("a file, not a folder")));
    Edits::Step step = Edits::Step::None;
    QVERIFY(Edits::write(picture, edit, folder.filePath(QStringLiteral("blocked")), chosen, &step).isEmpty());
    QCOMPARE(step, Edits::Step::Write);
}

void TestAirPhotoEdit::onlyJpegAndPngAreEdited()
{
    for (const char* const name : {"a.jpg", "b.JPEG", "c.png", "d.Png"}) {
        QVERIFY2(Edits::editable(QLatin1String(name)), name);
    }
    for (const char* const name : {"moving.gif", "clip.mp4", "phone.heic", "notes.txt", "jpg", "png."}) {
        QVERIFY2(!Edits::editable(QLatin1String(name)), name);
    }
}

void TestAirPhotoEdit::aPhotoThatCannotBeReadSaysItsStep()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    Edits::Step step = Edits::Step::None;
    QVERIFY(Edits::read(folder.filePath(QStringLiteral("none-here.jpg")), &step).isNull());
    QCOMPARE(step, Edits::Step::Open);
    const QString text = folder.filePath(QStringLiteral("text.png"));
    QVERIFY(writeFile(text, QByteArrayLiteral("this is no picture at all")));
    QVERIFY(Edits::read(text, &step).isNull());
    QCOMPARE(step, Edits::Step::Decode);
    // A picture larger than the editor reads is read smaller, never enlarged.
    const QString large = folder.filePath(QStringLiteral("large.png"));
    QVERIFY(quarters(QSize(6000, 3000)).save(large));
    const QImage read = Edits::read(large, &step);
    QCOMPARE(step, Edits::Step::None);
    QCOMPARE(read.size(), QSize(Edits::readLongest, Edits::readLongest / 2));
    const QString small = folder.filePath(QStringLiteral("small.png"));
    QVERIFY(quarters(QSize(30, 20)).save(small));
    QCOMPARE(Edits::read(small).size(), QSize(30, 20));
}

QTEST_GUILESS_MAIN(TestAirPhotoEdit)
#include "airphotoedit_test.moc"
