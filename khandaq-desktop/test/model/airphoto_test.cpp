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

// KHANDAQ (task 16, stage 3, part 3): Your photo against what every client reads (design/DESIGN.md, "Your photo"):
// the vectors backgrounds.photo whole (sizes, attempts, blurs, samples, stored, drawn, sweeps, entries, jpegs) and the
// constants of tokens.json; then the picture's way on pixels the test makes itself (a gradient, a checkerboard,
// noise, a picture with EXIF, a GPS place, a date, a camera, an ICC profile and a comment written by the test):
// upright at the kept size, never enlarged, laid on white, blurred with clamped edges at the sigma of its longer
// side, its samples following the blur, and written clean on the JPEG ladder under 1.5 MB.

#include "src/model/air/airphoto.h"
#include "src/model/air/airwallpaper.h"
#include "src/widget/air/airtokens.h"

#include <QBuffer>
#include <QFile>
#include <QImageReader>
#include <QImageWriter>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QPainter>
#include <QRandomGenerator>
#include <QTemporaryDir>
#include <QtEndian>
#include <QtGlobal>
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
#include <QColorSpace>
#endif
#include <QtTest/QtTest>

#include <cmath>
#include <cstdlib>

#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_DESIGN_TOKENS
#error "KHANDAQ_DESIGN_TOKENS names design/system/tokens.json (cmake/Testing.cmake)"
#endif

namespace Spec = AirTokens::Backgrounds;
namespace Photo = Air::Photo;
namespace Wallpaper = Air::Wallpaper;

namespace {

QJsonObject readJson(const char* path)
{
    QFile file(QString::fromUtf8(path));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonObject vectors()
{
    static const QJsonObject read = readJson(KHANDAQ_THEME_VECTORS);
    return read;
}

QJsonObject photoVectors()
{
    return vectors()
        .value(QStringLiteral("backgrounds"))
        .toObject()
        .value(QStringLiteral("photo"))
        .toObject();
}

QJsonArray photoCases(const char* name)
{
    return photoVectors().value(QLatin1String(name)).toArray();
}

int tolerance()
{
    return vectors().value(QStringLiteral("tolerance")).toInt(-1);
}

QRgb colourOf(const QString& hex)
{
    return QColor(hex).rgb();
}

QString hexOf(QRgb colour)
{
    return QColor::fromRgb(colour).name();
}

bool near(QRgb a, QRgb b, int within)
{
    return std::abs(qRed(a) - qRed(b)) <= within && std::abs(qGreen(a) - qGreen(b)) <= within
           && std::abs(qBlue(a) - qBlue(b)) <= within;
}

QSize sizeOf(const QJsonValue& pair)
{
    const QJsonArray sides = pair.toArray();
    return QSize(sides.at(0).toInt(), sides.at(1).toInt());
}

QJsonArray hexes(const QVector<QRgb>& colours)
{
    QJsonArray out;
    for (const QRgb colour : colours) {
        out.append(hexOf(colour));
    }
    return out;
}

/** What a conversation draws, as the vectors write it: {"scope", ...the entry as read}. */
QJsonObject drawnJson(const Wallpaper::Resolved& resolved)
{
    QJsonObject out = Wallpaper::toJson(resolved.entry);
    out.insert(QStringLiteral("scope"), resolved.chat ? QStringLiteral("chat") : QStringLiteral("all"));
    return out;
}

QStringList stringsOf(const QJsonValue& value)
{
    QStringList out;
    for (const QJsonValue& one : value.toArray()) {
        out.append(one.toString());
    }
    return out;
}

/** A clean JPEG of a picture, as the platform's writer makes it. */
QByteArray plainJpeg(const QImage& picture, int quality = 90)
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

/**
 * An APP1 EXIF segment written by the test: the orientation, a camera, a date and a GPS place (55 degrees north),
 * little endian.
 */
QByteArray exifSegment(int orientation)
{
    QByteArray tiff(200, '\0');
    tiff[0] = 'I';
    tiff[1] = 'I';
    putShort(tiff, 2, 42);
    putLong(tiff, 4, 8);
    // IFD0 at 8: four entries, sorted by tag.
    int at = 8;
    putShort(tiff, at, 4);
    at += 2;
    const auto entry = [&tiff, &at](quint16 tag, quint16 type, quint32 count, quint32 value) {
        putShort(tiff, at, tag);
        putShort(tiff, at + 2, type);
        putLong(tiff, at + 4, count);
        putLong(tiff, at + 8, value);
        at += 12;
    };
    const int make = 8 + 2 + 4 * 12 + 4;
    const int date = make + 8;
    const int gps = date + 20;
    entry(0x010F, 2, 8, static_cast<quint32>(make));                  // Make
    entry(0x0112, 3, 1, static_cast<quint32>(orientation));           // Orientation
    entry(0x0132, 2, 20, static_cast<quint32>(date));                 // DateTime
    entry(0x8825, 4, 1, static_cast<quint32>(gps));                   // the GPS IFD
    putLong(tiff, at, 0);
    tiff.replace(make, 8, QByteArray("TestCam\0", 8));
    tiff.replace(date, 20, QByteArray("2026:12:06 08:00:00\0", 20));
    // The GPS IFD: latitude reference and latitude (55/1, 45/1, 0/1).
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
    QByteArray body = QByteArray("Exif\0\0", 6) + tiff;
    QByteArray segment("\xFF\xE1", 2);
    segment.append(static_cast<char>(((body.size() + 2) >> 8) & 0xFF));
    segment.append(static_cast<char>((body.size() + 2) & 0xFF));
    return segment + body;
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

/** A JPEG of picture with EXIF (orientation, camera, date, GPS), a Display P3 ICC profile and a comment after APP0. */
QByteArray jpegWithMetadata(const QImage& picture, int orientation)
{
    const QByteArray plain = plainJpeg(picture);
    const int app0 = 4 + ((static_cast<uchar>(plain.at(4)) << 8) | static_cast<uchar>(plain.at(5)));
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    const QByteArray icc = QColorSpace(QColorSpace::DisplayP3).iccProfile();
#else
    // An ICC profile's header and nothing more: what a decoder of this Qt takes no notice of.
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

quint32 crc32Of(const QByteArray& bytes)
{
    quint32 crc = 0xffffffffu;
    for (const char byte : bytes) {
        crc ^= static_cast<uchar>(byte);
        for (int bit = 0; bit < 8; ++bit) {
            crc = (crc >> 1) ^ (0xedb88320u & (0u - (crc & 1u)));
        }
    }
    return ~crc;
}

void putBig32(QByteArray& into, quint32 value)
{
    for (int shift = 24; shift >= 0; shift -= 8) {
        into.append(static_cast<char>((value >> shift) & 0xffu));
    }
}

/** A PNG of a header and nothing more, the test's own: its size is all a reader can learn of it. */
QByteArray pngHeaderOnly(quint32 width, quint32 height)
{
    QByteArray png("\x89PNG\r\n\x1a\n", 8);
    QByteArray chunk("IHDR", 4);
    putBig32(chunk, width);
    putBig32(chunk, height);
    chunk.append(QByteArray("\x08\x02\x00\x00\x00", 5));
    putBig32(png, 13);
    png.append(chunk);
    putBig32(png, crc32Of(chunk));
    // A reader looks for the first data chunk before it says the size: an empty stream.
    const QByteArray data = QByteArray("IDAT", 4) + QByteArray("\x78\x9c\x03\x00\x00\x00\x00\x01", 8);
    putBig32(png, 8);
    png.append(data);
    putBig32(png, crc32Of(data));
    putBig32(png, 0);
    png.append("IEND", 4);
    putBig32(png, crc32Of(QByteArrayLiteral("IEND")));
    return png;
}

/** A gradient from colour a at the left to b at the right. */
QImage gradient(const QSize& size, const QColor& a, const QColor& b)
{
    QImage image(size, QImage::Format_RGB32);
    QPainter painter(&image);
    QLinearGradient fill(0, 0, size.width(), 0);
    fill.setColorAt(0, a);
    fill.setColorAt(1, b);
    painter.fillRect(image.rect(), fill);
    return image;
}

QImage checkerboard(const QSize& size, int square)
{
    QImage image(size, QImage::Format_RGB32);
    for (int y = 0; y < size.height(); ++y) {
        for (int x = 0; x < size.width(); ++x) {
            image.setPixel(x, y, ((x / square + y / square) % 2) ? qRgb(255, 255, 255) : qRgb(0, 0, 0));
        }
    }
    return image;
}
} // namespace

class TestAirPhoto : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theConstantsAreTokensJson();
    void sizesAreTheVectors();
    void sourcesAreTheVectors();
    void aWholeOnlyPictureAboveTheCapIsRefusedByItsHeader();
    void attemptsAreTheVectors();
    void theLadderTakesTheFirstThatFitsElseTheLast();
    void blursAreTheVectors();
    void samplesAreTheVectors();
    void storedSamplesAreTheVectors();
    void drawnIsTheVector();
    void sweepsAreTheVectors();
    void entriesAreTheVectors();
    void markersAreTheVectors();
    void aNewIdIsSixteenRandomLowerHexDigits();
    void exifOrientationSixComesOutUprightAtTheKeptSize();
    void aSmallPictureIsNeverEnlarged();
    void transparencyIsLaidOnWhite();
    void aPictureThatDoesNotDecodeSaysItsStep();
    void metadataIsNeverWritten();
    void aWideGamutPictureIsTurnedToSrgb();
    void aLargeNoisyPictureWalksTheLadder();
    void theBlurKeepsItsEdgesAndItsSigma();
    void theSamplesFollowTheBlur();
    void theStoredFileIsCutToFill();

private:
    QTemporaryDir folder;
};

void TestAirPhoto::initTestCase()
{
    QVERIFY2(!photoVectors().isEmpty(), KHANDAQ_THEME_VECTORS);
    QVERIFY(tolerance() >= 0);
    QVERIFY(folder.isValid());
}

void TestAirPhoto::theConstantsAreTokensJson()
{
    const QJsonObject photo = readJson(KHANDAQ_DESIGN_TOKENS)
                                  .value(QStringLiteral("backgrounds"))
                                  .toObject()
                                  .value(QStringLiteral("photo"))
                                  .toObject();
    QVERIFY(!photo.isEmpty());
    QCOMPARE(Spec::photoLongestSide, photo.value(QStringLiteral("longest-side")).toInt());
    QCOMPARE(Spec::photoQuality, photo.value(QStringLiteral("quality")).toInt());
    QCOMPARE(Spec::photoLeastQuality, photo.value(QStringLiteral("least-quality")).toInt());
    QCOMPARE(Spec::photoQualityStep, photo.value(QStringLiteral("quality-step")).toInt());
    QCOMPARE(Spec::photoMostBytes, photo.value(QStringLiteral("most-bytes")).toInt());
    QCOMPARE(Spec::photoShrink, photo.value(QStringLiteral("shrink")).toDouble());
    QCOMPARE(Spec::photoLeastSide, photo.value(QStringLiteral("least-side")).toInt());
    QCOMPARE(Spec::photoMostSourcePixels, photo.value(QStringLiteral("most-source-pixels")).toInt());
    QCOMPARE(Spec::photoSampleSide, photo.value(QStringLiteral("sample-side")).toInt());
    QCOMPARE(Spec::photoBlurPerMille, photo.value(QStringLiteral("blur-per-mille")).toDouble());
    const QJsonArray shares = photo.value(QStringLiteral("samples")).toArray();
    QCOMPARE(Spec::photoDarkestShare, shares.at(0).toDouble());
    QCOMPARE(Spec::photoLightestShare, shares.at(1).toDouble());
    QStringList markers;
    for (const char* const marker : Spec::photoMarkers) {
        markers.append(QLatin1String(marker));
    }
    QCOMPARE(markers, stringsOf(photo.value(QStringLiteral("markers"))));
}

void TestAirPhoto::sizesAreTheVectors()
{
    const QJsonArray cases = photoCases("sizes");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QSize size(item.value(QStringLiteral("width")).toInt(),
                         item.value(QStringLiteral("height")).toInt());
        const int orientation = item.value(QStringLiteral("orientation")).toInt();
        const int screen = item.value(QStringLiteral("screen")).toInt();
        const QString name = QStringLiteral("%1x%2 o%3 s%4")
                                 .arg(size.width())
                                 .arg(size.height())
                                 .arg(orientation)
                                 .arg(screen);
        QVERIFY2(Photo::orientedSize(size, orientation) == sizeOf(item.value(QStringLiteral("upright"))),
                 qPrintable(name));
        const QSize kept = Photo::keptSize(size, orientation, screen);
        QVERIFY2(kept == sizeOf(item.value(QStringLiteral("kept"))),
                 qPrintable(name + QStringLiteral(": %1x%2").arg(kept.width()).arg(kept.height())));
    }
}

void TestAirPhoto::sourcesAreTheVectors()
{
    const QJsonArray cases = photoCases("sources");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QSize size(item.value(QStringLiteral("width")).toInt(),
                         item.value(QStringLiteral("height")).toInt());
        const bool smaller = item.value(QStringLiteral("decodes_smaller")).toBool();
        QVERIFY2(Photo::tooLarge(size, smaller) == item.value(QStringLiteral("refused")).toBool(),
                 qPrintable(QStringLiteral("%1x%2 %3").arg(size.width()).arg(size.height()).arg(smaller)));
    }
}

/**
 * Qt's PNG reader decodes whole whatever size it is asked for: a PNG above 64 Mi pixels is refused by the size its
 * header gives, before anything is decoded; at the cap it is not. A JPEG, which the reader decodes at a smaller size,
 * is never refused for its size.
 */
void TestAirPhoto::aWholeOnlyPictureAboveTheCapIsRefusedByItsHeader()
{
    const QString above = folder.filePath(QStringLiteral("above.png"));
    const QString at = folder.filePath(QStringLiteral("at.png"));
    QVERIFY(writeFile(above, pngHeaderOnly(8192, 8193)));
    QVERIFY(writeFile(at, pngHeaderOnly(8192, 8192)));
    QCOMPARE(QImageReader(above).size(), QSize(8192, 8193));
    Photo::Step step = Photo::Step::None;
    QVERIFY(Photo::decode(above, 2532, &step).isNull());
    QCOMPARE(step, Photo::Step::TooLarge);
    // At the cap the reader is let at it (by its header alone here: the test makes no picture of 64 Mi pixels).
    QCOMPARE(QImageReader(at).size(), QSize(8192, 8192));
    QCOMPARE(QImageReader(at).format(), QByteArray("png"));
    QVERIFY(!Photo::tooLarge(QImageReader(at).size(), false));
    // A JPEG whose frame says 12000 by 9000: never refused for its size.
    QByteArray jpeg = plainJpeg(gradient(QSize(64, 48), Qt::red, Qt::blue));
    const int frame = jpeg.indexOf(QByteArray("\xff\xc0", 2));
    QVERIFY(frame > 0);
    jpeg[frame + 5] = static_cast<char>(9000 >> 8);
    jpeg[frame + 6] = static_cast<char>(9000 & 0xff);
    jpeg[frame + 7] = static_cast<char>(12000 >> 8);
    jpeg[frame + 8] = static_cast<char>(12000 & 0xff);
    const QString large = folder.filePath(QStringLiteral("large.jpg"));
    QVERIFY(writeFile(large, jpeg));
    QCOMPARE(QImageReader(large).size(), QSize(12000, 9000));
    Photo::decode(large, 2532, &step);
    QVERIFY(step != Photo::Step::TooLarge);
}

void TestAirPhoto::attemptsAreTheVectors()
{
    const QJsonArray cases = photoCases("attempts");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QSize kept(item.value(QStringLiteral("width")).toInt(),
                         item.value(QStringLiteral("height")).toInt());
        QVector<Photo::Attempt> want;
        for (const QJsonValue& one : item.value(QStringLiteral("attempts")).toArray()) {
            const QJsonObject attempt = one.toObject();
            want.append(Photo::Attempt(attempt.value(QStringLiteral("quality")).toInt(),
                                       QSize(attempt.value(QStringLiteral("width")).toInt(),
                                             attempt.value(QStringLiteral("height")).toInt())));
        }
        const QVector<Photo::Attempt> got = Photo::jpegAttempts(kept);
        QCOMPARE(got.size(), want.size());
        for (int index = 0; index < want.size(); ++index) {
            QVERIFY2(got.at(index) == want.at(index),
                     qPrintable(QStringLiteral("%1x%2 attempt %3: q%4 %5x%6")
                                    .arg(kept.width())
                                    .arg(kept.height())
                                    .arg(index)
                                    .arg(got.at(index).quality)
                                    .arg(got.at(index).size.width())
                                    .arg(got.at(index).size.height())));
        }
    }
}

/**
 * The ladder with an encoder that gives sizes and encodes nothing: each attempt is asked in order until one is at most
 * 1.5 MB, and the last is taken whatever its size.
 */
void TestAirPhoto::theLadderTakesTheFirstThatFitsElseTheLast()
{
    const QJsonObject item = photoCases("attempts").at(0).toObject();
    const QSize kept(item.value(QStringLiteral("width")).toInt(),
                     item.value(QStringLiteral("height")).toInt());
    const QVector<Photo::Attempt> attempts = Photo::jpegAttempts(kept);
    QVERIFY(attempts.size() > 7);
    for (int fits = 0; fits < attempts.size(); ++fits) {
        int asked = 0;
        const int chosen = Photo::chooseAttempt(attempts, [&asked, fits](const Photo::Attempt&) {
            return static_cast<qint64>(asked++ < fits ? Spec::photoMostBytes + 1 : Spec::photoMostBytes);
        });
        QCOMPARE(chosen, fits);
        QCOMPARE(asked, fits + 1);
    }
    int asked = 0;
    QCOMPARE(Photo::chooseAttempt(attempts,
                                  [&asked](const Photo::Attempt&) {
                                      ++asked;
                                      return static_cast<qint64>(Spec::photoMostBytes) * 4;
                                  }),
             attempts.size() - 1);
    QCOMPARE(asked, attempts.size());

    // encode() over a small picture with an encoder of sizes: the attempts it asks for are the ladder's, in order,
    // and what it returns is the first that fits.
    const QImage picture = gradient(QSize(1170, 2532) / 2, Qt::black, Qt::white);
    const QVector<Photo::Attempt> ladder = Photo::jpegAttempts(picture.size());
    QVector<Photo::Attempt> seen;
    const QByteArray written = Photo::encode(picture, [&seen](const QImage& sized, int quality) {
        seen.append(Photo::Attempt(quality, sized.size()));
        // Too large until the first shrink.
        const bool fits = sized.width() < 1170 / 2;
        return QByteArray(fits ? 1000 : Spec::photoMostBytes + 1, '\0');
    });
    QCOMPARE(written.size(), 1000);
    QVERIFY(seen.size() >= 7);
    for (int index = 0; index < seen.size(); ++index) {
        QVERIFY(seen.at(index) == ladder.at(index));
    }
    QCOMPARE(seen.size(), 7);
}

void TestAirPhoto::blursAreTheVectors()
{
    const QJsonArray cases = photoCases("blurs");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const double sigma = Photo::blurSigma(item.value(QStringLiteral("blur")).toInt(),
                                              item.value(QStringLiteral("longest")).toInt());
        QVERIFY2(std::fabs(sigma - item.value(QStringLiteral("sigma")).toDouble()) < 1e-6,
                 qPrintable(QString::number(sigma)));
    }
}

void TestAirPhoto::samplesAreTheVectors()
{
    const QJsonArray cases = photoCases("samples");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        QVector<QRgb> pixels;
        for (const QJsonValue& pixel : item.value(QStringLiteral("pixels")).toArray()) {
            pixels.append(colourOf(pixel.toString()));
        }
        const QVector<QRgb> got = Photo::samplesOf(pixels);
        const QStringList want = stringsOf(item.value(QStringLiteral("samples")));
        QCOMPARE(got.size(), 2);
        for (int index = 0; index < 2; ++index) {
            QVERIFY2(near(got.at(index), colourOf(want.at(index)), tolerance()),
                     qPrintable(QStringLiteral("%1 pixels, sample %2: %3, the vector %4")
                                    .arg(pixels.size())
                                    .arg(index)
                                    .arg(hexOf(got.at(index)), want.at(index))));
        }
    }
}

void TestAirPhoto::storedSamplesAreTheVectors()
{
    const QJsonArray cases = photoCases("stored");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QVector<QRgb> got = Wallpaper::storedSamples(item.value(QStringLiteral("entry")));
        const QJsonValue want = item.value(QStringLiteral("samples"));
        if (want.isNull()) {
            QVERIFY(got.isEmpty());
        } else {
            QCOMPARE(hexes(got), want.toArray());
        }
        // An entry read keeps them too, for Apply to write.
        QCOMPARE(hexes(Wallpaper::read(item.value(QStringLiteral("entry"))).samples),
                 want.isNull() ? QJsonArray() : want.toArray());
    }
}

void TestAirPhoto::drawnIsTheVector()
{
    const QJsonArray cases = photoCases("drawn");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        QSet<QString> present;
        for (const QString& id : stringsOf(item.value(QStringLiteral("photos")))) {
            present.insert(id);
        }
        const QJsonObject document = item.value(QStringLiteral("document")).toObject();
        const Wallpaper::Resolved got =
            Photo::drawn(document, item.value(QStringLiteral("chat")).toString(), present);
        QCOMPARE(drawnJson(got), item.value(QStringLiteral("background")).toObject());
    }
}

void TestAirPhoto::sweepsAreTheVectors()
{
    const QJsonArray cases = photoCases("sweeps");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        QCOMPARE(Photo::toDelete(item.value(QStringLiteral("document")).toObject(),
                                 stringsOf(item.value(QStringLiteral("names")))),
                 stringsOf(item.value(QStringLiteral("delete"))));
    }
}

void TestAirPhoto::entriesAreTheVectors()
{
    const QJsonArray cases = photoCases("entries");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QJsonObject want = item.value(QStringLiteral("entry")).toObject();
        QVector<QRgb> samples;
        for (const QString& hex : stringsOf(item.value(QStringLiteral("samples")))) {
            samples.append(colourOf(hex));
        }
        const QJsonValue replacedValue = item.value(QStringLiteral("replaced"));
        const Wallpaper::Entry replaced = Wallpaper::read(replacedValue);
        const Wallpaper::Entry entry =
            Photo::startEntry(want.value(QStringLiteral("photo")).toString(), samples,
                              replacedValue.isObject() ? &replaced : nullptr);
        QJsonObject got = Wallpaper::toJson(entry);
        got.insert(QStringLiteral("samples"), hexes(entry.samples));
        QCOMPARE(got, want);
    }
}

void TestAirPhoto::markersAreTheVectors()
{
    const QJsonArray cases = photoCases("jpegs");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QByteArray data =
            QByteArray::fromBase64(item.value(QStringLiteral("base64")).toString().toLatin1());
        QCOMPARE(Photo::jpegMarkers(data), stringsOf(item.value(QStringLiteral("markers"))));
        QCOMPARE(Photo::jpegIsClean(data), item.value(QStringLiteral("clean")).toBool());
    }
    QCOMPARE(Photo::jpegMarkers(QByteArrayLiteral("GIF89a")), QStringList{QStringLiteral("NOT-JPEG")});
}

void TestAirPhoto::aNewIdIsSixteenRandomLowerHexDigits()
{
    QSet<QString> ids;
    for (int index = 0; index < 64; ++index) {
        const QString id = Photo::newId();
        QVERIFY(Photo::isId(id));
        ids.insert(id);
    }
    // 64 bits each: two alike would mean the id is reused.
    QCOMPARE(ids.size(), 64);
    QCOMPARE(Photo::fileName(QStringLiteral("0123456789abcdef")), QStringLiteral("0123456789abcdef.jpg"));
    QVERIFY(!Photo::isId(QStringLiteral("0123456789ABCDEF")));
}

/**
 * A picture stored on its side with EXIF orientation 6 comes out upright, at the kept size: the corner the camera
 * wrote at the top left stands at the top right.
 */
void TestAirPhoto::exifOrientationSixComesOutUprightAtTheKeptSize()
{
    QImage stored(400, 300, QImage::Format_RGB32);
    stored.fill(qRgb(0, 0, 255));
    QPainter painter(&stored);
    painter.fillRect(QRect(0, 0, 100, 75), QColor(255, 0, 0));
    painter.end();
    const QString path = folder.filePath(QStringLiteral("turned.jpg"));
    QVERIFY(writeFile(path, jpegWithMetadata(stored, 6)));
    Photo::Step step = Photo::Step::Open;
    const QImage upright = Photo::decode(path, 2532, &step);
    QCOMPARE(step, Photo::Step::None);
    QCOMPARE(upright.size(), QSize(300, 400));
    QVERIFY(near(upright.pixel(300 - 20, 20), qRgb(255, 0, 0), 40));
    QVERIFY(near(upright.pixel(20, 20), qRgb(0, 0, 255), 40));
    // The screen's longer side keeps it smaller, still upright.
    const QImage smaller = Photo::decode(path, 200, &step);
    QCOMPARE(smaller.size(), QSize(150, 200));
    QVERIFY(near(smaller.pixel(150 - 10, 10), qRgb(255, 0, 0), 60));
}

void TestAirPhoto::aSmallPictureIsNeverEnlarged()
{
    const QString path = folder.filePath(QStringLiteral("small.png"));
    QVERIFY(gradient(QSize(300, 200), Qt::red, Qt::blue).save(path));
    QCOMPARE(Photo::decode(path, 2532).size(), QSize(300, 200));
    QCOMPARE(Photo::decode(path, 150).size(), QSize(150, 100));
}

void TestAirPhoto::transparencyIsLaidOnWhite()
{
    QImage clear(64, 64, QImage::Format_ARGB32);
    clear.fill(Qt::transparent);
    const QString path = folder.filePath(QStringLiteral("clear.png"));
    QVERIFY(clear.save(path));
    const QImage decoded = Photo::decode(path, 2532);
    QVERIFY(!decoded.hasAlphaChannel());
    QCOMPARE(decoded.pixel(10, 10), qRgb(255, 255, 255));
}

void TestAirPhoto::aPictureThatDoesNotDecodeSaysItsStep()
{
    Photo::Step step = Photo::Step::None;
    QVERIFY(Photo::decode(folder.filePath(QStringLiteral("none-here.jpg")), 2532, &step).isNull());
    QCOMPARE(step, Photo::Step::Open);
    const QString path = folder.filePath(QStringLiteral("text.jpg"));
    QVERIFY(writeFile(path, QByteArrayLiteral("this is no picture at all")));
    QVERIFY(Photo::decode(path, 2532, &step).isNull());
    QCOMPARE(step, Photo::Step::Decode);
    // A JPEG cut short after its header decodes to nothing either.
    const QByteArray whole = plainJpeg(gradient(QSize(200, 200), Qt::red, Qt::blue));
    QVERIFY(writeFile(path, whole.left(40)));
    QVERIFY(Photo::decode(path, 2532, &step).isNull());
    QCOMPARE(step, Photo::Step::Decode);
}

/**
 * A picture with EXIF (orientation, a GPS place, a date, a camera), an ICC profile and a comment is written with
 * nothing but its pixels, under 1.5 MB (derive.jpeg_is_clean on the bytes written).
 */
void TestAirPhoto::metadataIsNeverWritten()
{
    const QByteArray source = jpegWithMetadata(gradient(QSize(1600, 1200), QColor(200, 40, 40), QColor(20, 90, 200)), 1);
    QVERIFY(!Photo::jpegIsClean(source));
    QVERIFY(source.contains("Exif"));
    QVERIFY(source.contains("ICC_PROFILE"));
    const QString path = folder.filePath(QStringLiteral("camera.jpg"));
    QVERIFY(writeFile(path, source));
    const QImage picture = Photo::decode(path, 2532);
    QVERIFY(!picture.isNull());
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    QVERIFY(!picture.colorSpace().isValid());
#endif
    QVERIFY(picture.textKeys().isEmpty());
    const QByteArray written = Photo::encode(picture);
    QVERIFY(!written.isEmpty());
    QVERIFY(written.size() <= Spec::photoMostBytes);
    QVERIFY2(Photo::jpegIsClean(written), qPrintable(Photo::jpegMarkers(written).join(QLatin1Char(' '))));
    QVERIFY(!written.contains("Exif"));
    QVERIFY(!written.contains("ICC_PROFILE"));
    QVERIFY(!written.contains("TestCam"));
    QVERIFY(!written.contains("a comment the camera wrote"));
    // Even a picture that kept a colour space and text of its own is written clean.
    QImage carrying = gradient(QSize(320, 240), Qt::red, Qt::blue);
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    carrying.setColorSpace(QColorSpace(QColorSpace::DisplayP3));
#endif
    carrying.setText(QStringLiteral("Description"), QStringLiteral("a place"));
    const QByteArray clean = Photo::jpeg(carrying, 85);
    QVERIFY2(Photo::jpegIsClean(clean), qPrintable(Photo::jpegMarkers(clean).join(QLatin1Char(' '))));
}

/**
 * A picture in Display P3 (its ICC profile written by the test) is turned to sRGB as it is decoded, so the pixels
 * written without the profile show the colours it had.
 */
void TestAirPhoto::aWideGamutPictureIsTurnedToSrgb()
{
#if QT_VERSION < QT_VERSION_CHECK(5, 14, 0)
    QSKIP("Qt before 5.14 reads no colour space");
#else
    const QColorSpace p3(QColorSpace::DisplayP3);
    if (p3.iccProfile().isEmpty()) {
        QSKIP("No ICC profile of Display P3 here");
    }
    const QColor written(90, 200, 120);
    QImage flat(240, 160, QImage::Format_RGB32);
    flat.fill(written);
    const QByteArray plain = plainJpeg(flat, 95);
    const int app0 = 4 + ((static_cast<uchar>(plain.at(4)) << 8) | static_cast<uchar>(plain.at(5)));
    const QByteArray tagged =
        plain.left(app0) + segmentOf(0xE2, QByteArray("ICC_PROFILE\0\x01\x01", 14) + p3.iccProfile())
        + plain.mid(app0);
    const QString path = folder.filePath(QStringLiteral("wide.jpg"));
    QVERIFY(writeFile(path, tagged));
    const QImage decoded = Photo::decode(path, 2532);
    QVERIFY(!decoded.isNull());
    const QRgb want = p3.transformationToColorSpace(QColorSpace(QColorSpace::SRgb)).map(written).rgb();
    const QRgb got = decoded.pixel(120, 80);
    QVERIFY2(!near(want, written.rgb(), 6), "P3 and sRGB too close to tell apart");
    QVERIFY2(near(got, want, 6), qPrintable(QStringLiteral("%1, sRGB of P3 %2").arg(hexOf(got), hexOf(want))));
#endif
}

/** Noise does not compress: the ladder goes down the qualities and then the sizes until it fits. */
void TestAirPhoto::aLargeNoisyPictureWalksTheLadder()
{
    QImage noise(2560, 1920, QImage::Format_RGB32);
    QRandomGenerator random(16);
    for (int y = 0; y < noise.height(); ++y) {
        auto* const row = reinterpret_cast<QRgb*>(noise.scanLine(y));
        for (int x = 0; x < noise.width(); ++x) {
            row[x] = 0xff000000u | (random.generate() & 0xffffffu);
        }
    }
    QVector<Photo::Attempt> tried;
    const QByteArray written = Photo::encode(noise, [&tried](const QImage& sized, int quality) {
        tried.append(Photo::Attempt(quality, sized.size()));
        return Photo::jpeg(sized, quality);
    });
    const QVector<Photo::Attempt> ladder = Photo::jpegAttempts(noise.size());
    QVERIFY2(tried.size() > 6, qPrintable(QString::number(tried.size())));
    for (int index = 0; index < tried.size(); ++index) {
        QVERIFY(tried.at(index) == ladder.at(index));
    }
    QVERIFY(written.size() <= Spec::photoMostBytes || tried.size() == ladder.size());
    QVERIFY(Photo::jpegIsClean(written));
    QImage back;
    QVERIFY(back.loadFromData(written, "JPG"));
    QCOMPARE(back.size(), tried.last().size);
}

/**
 * A uniform picture stays uniform to its corners (the border pixels extend, nothing fades to black), and a step
 * spreads by the sigma of blur thousandths of the longer side.
 */
void TestAirPhoto::theBlurKeepsItsEdgesAndItsSigma()
{
    QImage uniform(200, 120, QImage::Format_RGB32);
    uniform.fill(qRgb(58, 123, 213));
    const QImage blurredUniform = Photo::blurred(uniform, 24);
    QCOMPARE(blurredUniform.size(), uniform.size());
    for (const QPoint at : {QPoint(0, 0), QPoint(199, 0), QPoint(0, 119), QPoint(199, 119), QPoint(100, 60)}) {
        QVERIFY2(near(blurredUniform.pixel(at), qRgb(58, 123, 213), 1),
                 qPrintable(QStringLiteral("%1,%2: %3").arg(at.x()).arg(at.y()).arg(hexOf(blurredUniform.pixel(at)))));
    }
    // Blur 0 is the picture itself.
    QCOMPARE(Photo::blurred(uniform, 0).cacheKey(), uniform.cacheKey());

    QImage step(800, 100, QImage::Format_RGB32);
    step.fill(Qt::black);
    QPainter painter(&step);
    painter.fillRect(QRect(400, 0, 400, 100), Qt::white);
    painter.end();
    const QImage spread = Photo::blurred(step, 12);
    const double sigma = Photo::blurSigma(12, 800);
    // For a Gaussian, the step rises from 15.87 % to 84.13 % over two sigmas.
    double low = -1;
    double high = -1;
    for (int x = 1; x < 800; ++x) {
        const double before = qRed(spread.pixel(x - 1, 50));
        const double now = qRed(spread.pixel(x, 50));
        const double lower = 255.0 * 0.1587;
        const double upper = 255.0 * 0.8413;
        if (low < 0 && now >= lower) {
            low = x - 1 + (lower - before) / std::max(1.0, now - before);
        }
        if (high < 0 && now >= upper) {
            high = x - 1 + (upper - before) / std::max(1.0, now - before);
        }
    }
    QVERIFY(low > 0 && high > low);
    QVERIFY2(std::fabs((high - low) - 2 * sigma) <= 0.12 * 2 * sigma,
             qPrintable(QStringLiteral("rise %1, two sigmas %2").arg(high - low).arg(2 * sigma)));
}

void TestAirPhoto::theSamplesFollowTheBlur()
{
    const QImage board = checkerboard(QSize(256, 256), 8);
    const QVector<QRgb> sharp = Photo::pictureSamples(board);
    QCOMPARE(sharp.size(), 2);
    QVERIFY(near(sharp.at(0), qRgb(0, 0, 0), 12));
    QVERIFY(near(sharp.at(1), qRgb(255, 255, 255), 12));
    const QVector<QRgb> soft = Photo::pictureSamples(Photo::blurred(board, 24));
    QCOMPARE(soft.size(), 2);
    QVERIFY2(qRed(soft.at(0)) > qRed(sharp.at(0)) + 40, qPrintable(hexOf(soft.at(0))));
    QVERIFY2(qRed(soft.at(1)) < qRed(sharp.at(1)) - 40, qPrintable(hexOf(soft.at(1))));
}

/** The stored file cut to a view: exactly its size in pixels, aspect-filled and centred, never stretched. */
void TestAirPhoto::theStoredFileIsCutToFill()
{
    // A picture of three bands across: the middle one green.
    QImage stored(900, 300, QImage::Format_RGB32);
    stored.fill(qRgb(255, 0, 0));
    QPainter painter(&stored);
    painter.fillRect(QRect(300, 0, 300, 300), QColor(0, 200, 0));
    painter.fillRect(QRect(600, 0, 300, 300), QColor(0, 0, 255));
    painter.end();
    const QString path = folder.filePath(QStringLiteral("stored.jpg"));
    QVERIFY(writeFile(path, Photo::jpeg(stored, 90)));
    // A tall view: the middle band fills it.
    const QImage tall = Photo::cut(path, QSize(200, 400));
    QCOMPARE(tall.size(), QSize(200, 400));
    QVERIFY(near(tall.pixel(10, 10), qRgb(0, 200, 0), 40));
    QVERIFY(near(tall.pixel(190, 390), qRgb(0, 200, 0), 40));
    // A wide view: all three bands, in their order.
    const QImage wide = Photo::cut(path, QSize(900, 200));
    QCOMPARE(wide.size(), QSize(900, 200));
    QVERIFY(near(wide.pixel(50, 100), qRgb(255, 0, 0), 40));
    QVERIFY(near(wide.pixel(850, 100), qRgb(0, 0, 255), 40));
    QVERIFY(Photo::cut(folder.filePath(QStringLiteral("gone.jpg")), QSize(10, 10)).isNull());
    const QImage fit = Photo::fitted(path, 450);
    QCOMPARE(fit.size(), QSize(450, 150));
}

QTEST_GUILESS_MAIN(TestAirPhoto)
#include "airphoto_test.moc"
