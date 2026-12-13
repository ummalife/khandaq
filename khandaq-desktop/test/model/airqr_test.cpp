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

// KHANDAQ (parity CNT-03): what the codes of a picture give, against every vector of
// tools/links/qr_vectors.json, read where the repository keeps it; how a picture is opened and
// searched, with a decoder of the test's own; and what quirc reads of the codes the app draws.

#include "src/model/air/airqr.h"
#include "src/model/air/airyou.h"

#include <QBuffer>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QPainter>
#include <QPolygonF>
#include <QTemporaryDir>
#include <QTransform>
#include <QtEndian>
#include <QtTest/QtTest>

#include <atomic>
#include <memory>
#include <tuple>

#ifndef KHANDAQ_QR_VECTORS
#error "KHANDAQ_QR_VECTORS names tools/links/qr_vectors.json (cmake/Testing.cmake)"
#endif

using Air::QrOutcome;
using Kind = QrOutcome::Kind;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_QR_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/** An outcome in the words of the reference. */
QJsonObject asJson(const QrOutcome& outcome)
{
    QJsonObject out;
    const auto put = [&out](const char* key, const QString& value) {
        out.insert(QLatin1String(key), value);
    };
    switch (outcome.kind) {
    case Kind::Link:
        put("outcome", QStringLiteral("link"));
        put("kind", outcome.link.kind);
        put("canonical", outcome.link.canonical);
        break;
    case Kind::Id:
        put("outcome", QStringLiteral("id"));
        put("tox_id", outcome.value);
        break;
    case Kind::Key:
        put("outcome", QStringLiteral("key"));
        put("key", outcome.value);
        break;
    case Kind::Damaged:
        put("outcome", QStringLiteral("refused"));
        put("message", QStringLiteral("damaged"));
        break;
    case Kind::Update:
        put("outcome", QStringLiteral("refused"));
        put("message", QStringLiteral("update"));
        break;
    case Kind::NotKhandaq:
        put("outcome", QStringLiteral("not_khandaq"));
        break;
    case Kind::NoCode:
        put("outcome", QStringLiteral("no_code"));
        break;
    case Kind::NoPicture:
    case Kind::Unreadable:
    case Kind::TooLarge:
    case Kind::Cancelled:
        put("outcome", QStringLiteral("not of the codes"));
        break;
    }
    return out;
}

QImage picture(int width, int height, const QColor& color = Qt::white)
{
    QImage image(width, height, QImage::Format_RGB32);
    image.fill(color);
    return image;
}

QImage codeOf(const QByteArray& words, int moduleSide = 5)
{
    return Air::qrImage(Air::qrModules(QString::fromUtf8(words)), moduleSide);
}

/** Every pixel lighter or darker by up to by, the same in each run. */
QImage noisy(const QImage& image, int by)
{
    QImage gray = image.convertToFormat(QImage::Format_Grayscale8);
    quint32 random = 20261201;
    for (int y = 0; y < gray.height(); ++y) {
        uchar* const line = gray.scanLine(y);
        for (int x = 0; x < gray.width(); ++x) {
            random = random * 1664525u + 1013904223u;
            const quint32 drawn = (random >> 16) % static_cast<quint32>(2 * by + 1);
            const int change = static_cast<int>(drawn) - by;
            line[x] = static_cast<uchar>(qBound(0, line[x] + change, 255));
        }
    }
    return gray;
}

/** A BMP whose header says it is width by height, and that ends there. */
QByteArray bmpHeader(qint32 width, qint32 height)
{
    QByteArray bytes(54, '\0');
    const auto put = [&bytes](int at, quint32 value) {
        qToLittleEndian(value, reinterpret_cast<uchar*>(bytes.data() + at));
    };
    bytes[0] = 'B';
    bytes[1] = 'M';
    put(2, 54);
    put(10, 54);
    put(14, 40);
    put(18, static_cast<quint32>(width));
    put(22, static_cast<quint32>(height));
    bytes[26] = 1;
    bytes[28] = 24;
    return bytes;
}
} // namespace

class TestAirQr : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void theCodesOfAPictureGiveWhatEveryClientGives();
    void theLimitsAreThoseOfTheContract();
    void theLinkOfACodeIsKeptAndNothingElse();
    void aPassOverTheSlowestPictureIsShort();
    void aFileOpensByWhatItIs();
    void aPictureThatIsTooLargeIsNotDecoded();
    void aLongPictureIsScaledDown();
    void aClearPictureIsReadOnWhite();
    void anInvertedOrNoisyCodeIsReadInALaterPass();
    void theFirstPassThatSaysSomethingEndsIt();
    void anotherCodeOnThePictureDoesNotHideOurs();
    void aPictureLetGoOfIsReadNoFurther();
    void noPassBeginsTooLate();
    void aCancelledReadDecodesNothing();
    void theCodesTheAppDrawsAreRead();
    void aCodeIsReadHoweverItIsPictured_data();
    void aCodeIsReadHoweverItIsPictured();
    void aScreenFullOfOtherThingsHidesNoCode();
    void whatIsNoCodeGivesNone_data();
    void whatIsNoCodeGivesNone();

private:
    QString keep(const QString& name, const QByteArray& bytes);

    std::unique_ptr<QTemporaryDir> folder;
    QString address;
    QByteArray link;
    std::atomic<bool> cancelled{false};
};

void TestAirQr::init()
{
    folder.reset(new QTemporaryDir());
    QVERIFY(folder->isValid());
    cancelled = false;
    for (const QJsonValue& value : vectors().value(QStringLiteral("cases")).toArray()) {
        const QJsonObject vector = value.toObject();
        const QString text = vector.value(QStringLiteral("texts")).toArray().first().toString();
        if (vector.value(QStringLiteral("id")) == QStringLiteral("bare-id")) {
            address = text;
        } else if (vector.value(QStringLiteral("id")) == QStringLiteral("person")) {
            link = text.toUtf8();
        }
    }
    QCOMPARE(address.size(), Links::toxIdHexChars);
    QVERIFY(!link.isEmpty());
}

QString TestAirQr::keep(const QString& name, const QByteArray& bytes)
{
    const QString path = folder->filePath(name);
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size()) {
        return QString();
    }
    return path;
}

void TestAirQr::theCodesOfAPictureGiveWhatEveryClientGives()
{
    const QJsonArray cases = vectors().value(QStringLiteral("cases")).toArray();
    QVERIFY(cases.size() >= 30);
    for (const QJsonValue& value : cases) {
        const QJsonObject vector = value.toObject();
        QStringList texts;
        for (const QJsonValue& text : vector.value(QStringLiteral("texts")).toArray()) {
            texts.append(text.toString());
        }
        const QJsonObject got = asJson(Air::readCodes(texts));
        QVERIFY2(got == vector.value(QStringLiteral("expect")).toObject(),
                 qPrintable(vector.value(QStringLiteral("id")).toString() + QStringLiteral(": ")
                            + QString::fromUtf8(
                                QJsonDocument(got).toJson(QJsonDocument::Compact))));
    }
}

void TestAirQr::theLinkOfACodeIsKeptAndNothingElse()
{
    // KHANDAQ (APP-07): the word of a link of ours, for a form that reads links itself; what a code
    // not ours says (a Wi-Fi password) is never kept.
    const QJsonArray cases = vectors().value(QStringLiteral("cases")).toArray();
    for (const QJsonValue& value : cases) {
        const QJsonObject vector = value.toObject();
        QStringList texts;
        for (const QJsonValue& text : vector.value(QStringLiteral("texts")).toArray()) {
            texts.append(text.toString());
        }
        const Air::QrOutcome outcome = Air::readCodes(texts);
        const QString id = vector.value(QStringLiteral("id")).toString();
        const bool ours = outcome.kind == Kind::Link || outcome.kind == Kind::Damaged
                          || outcome.kind == Kind::Update;
        QVERIFY2(outcome.text.isEmpty() != ours, qPrintable(id));
        if (outcome.kind == Kind::Link) {
            QVERIFY2(texts.join(QLatin1Char('\n')).contains(outcome.text), qPrintable(id));
            QCOMPARE(Links::findLink(outcome.text).canonical, outcome.link.canonical);
        }
    }
    // A link of an appearance, whose kind this parser stops at: Update, and its word kept whole.
    const QString body = QStringLiteral("1.eyJ0aGVtZSI6InNhbmQifQ");
    const QString look = QStringLiteral("https://khandaq.org/a#") + body + QLatin1Char('.')
                         + Links::linkCheck(QStringLiteral("a"), body);
    const Air::QrOutcome appearance =
        Air::readCodes({QStringLiteral("My look: ") + look, QStringLiteral("WIFI:S:home;P:x;;")});
    QCOMPARE(appearance.kind, Kind::Update);
    QCOMPARE(appearance.text, look);
    QVERIFY(Air::readCodes({QStringLiteral("WIFI:S:home;T:WPA;P:secret;;")}).text.isEmpty());
}

void TestAirQr::theLimitsAreThoseOfTheContract()
{
    QCOMPARE(qint64(vectors().value(QStringLiteral("max_pixels")).toDouble()), Air::qrMaxPixels);
    QCOMPARE(vectors().value(QStringLiteral("max_side")).toInt(), Air::qrMaxSide);
}

/**
 * A pass of quirc cannot be cut short, and a picture may be made to be slow: one corner pattern and
 * eight more at the end of each of its sides are the 64 grids quirc goes through at the most. For
 * each it walks a spiral round the place of an alignment pattern, as wide as the longer side of the
 * picture at the most, fills a region twice, and fits the grid to the picture.
 *
 * Measured on 01.12.2026, seconds of CPU of one pass on an Apple M1 Max, with quirc changed to walk
 * the whole spiral for every grid, in the middle of the picture, and to fill a black block of 3/4
 * of its side afterwards: 4.7 at 4096, 1.9 at 3072, 1.4 at 2560, 0.9 at 2048. By calculation, not
 * measured, a block of the whole picture makes it 1.7 at 2560 and 2.4 at 3072; two seconds are what
 * a pass may take. The slowest picture a search found for quirc as it is took 0.9 at 4096 and 0.55
 * at 2560.
 */
void TestAirQr::aPassOverTheSlowestPictureIsShort()
{
    constexpr qint64 grids = 64;
    const qint64 walked = grids * Air::qrMaxSide * Air::qrMaxSide;
    QVERIFY(walked <= qint64(420) * 1000 * 1000);

    QImage slow(Air::qrMaxSide, Air::qrMaxSide, QImage::Format_Grayscale8);
    slow.fill(Qt::white);
    const auto corner = [&slow](int left, int top) {
        for (int y = 0; y < 7; ++y) {
            for (int x = 0; x < 7; ++x) {
                const bool ring = x == 0 || y == 0 || x == 6 || y == 6;
                const bool stone = x > 1 && x < 5 && y > 1 && y < 5;
                if (ring || stone) {
                    slow.setPixel(left + x, top + y, qRgb(0, 0, 0));
                }
            }
        }
    };
    corner(2, 2);
    for (int i = 0; i < 8; ++i) {
        corner(Air::qrMaxSide - 14 * (1 + i % 2), 2 + 14 * (i / 2));
        corner(2 + 14 * (i % 2), Air::qrMaxSide - 14 * (1 + i / 2));
    }
    QVERIFY(Air::readQr(slow, Air::qrDecode(), cancelled).kind == Kind::NoCode);
}

/** A picture under any name; no other file, whatever its name, and nothing that is no file. */
void TestAirQr::aFileOpensByWhatItIs()
{
    QBuffer png;
    QVERIFY(png.open(QIODevice::WriteOnly));
    QVERIFY(picture(40, 30).save(&png, "PNG"));
    Kind refused = Kind::NoCode;
    const QString named = keep(QStringLiteral("picture.txt"), png.data());
    QCOMPARE(Air::loadQrPicture(named, &refused).size(), QSize(40, 30));

    const QByteArray svg("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"9\" height=\"9\"/>");
    for (const QString& path :
         {keep(QStringLiteral("words.png"), QByteArrayLiteral("no picture")),
          keep(QStringLiteral("drawing.svg"), svg), keep(QStringLiteral("empty.png"), QByteArray()),
          keep(QStringLiteral("cut.png"), png.data().left(40)), folder->path(),
          folder->filePath(QStringLiteral("missing.png"))}) {
        refused = Kind::NoCode;
        QVERIFY2(Air::loadQrPicture(path, &refused).isNull(), qPrintable(path));
        QVERIFY2(refused == Kind::Unreadable, qPrintable(path));
    }
}

void TestAirQr::aPictureThatIsTooLargeIsNotDecoded()
{
    Kind refused = Kind::NoCode;
    // Of more pixels than that (16384 squared) Qt itself gives no size.
    const QString huge = keep(QStringLiteral("huge.bmp"), bmpHeader(10000, 10000));
    QVERIFY(Air::loadQrPicture(huge, &refused).isNull());
    QVERIFY(refused == Kind::TooLarge);
    // A file larger than qrMaxFileBytes is not read, whatever its header says.
    QBuffer png;
    QVERIFY(png.open(QIODevice::WriteOnly));
    QVERIFY(picture(40, 30).save(&png, "PNG"));
    const QString padded = keep(QStringLiteral("padded.png"), png.data());
    QVERIFY(QFile::resize(padded, Air::qrMaxFileBytes + 1));
    refused = Kind::NoCode;
    QVERIFY(Air::loadQrPicture(padded, &refused).isNull());
    QVERIFY(refused == Kind::TooLarge);
    QVERIFY(QFile::resize(padded, png.data().size() + 1024));
    QCOMPARE(Air::loadQrPicture(padded, &refused).size(), QSize(40, 30));
    // One of the clipboard or of the screen is held to the same.
    int asked = 0;
    const QrOutcome outcome = Air::readQr(QImage(8000, 5001, QImage::Format_Grayscale8),
                                          [&asked](const QImage&) {
                                              ++asked;
                                              return QVector<QByteArray>();
                                          },
                                          cancelled);
    QVERIFY(outcome.kind == Kind::TooLarge);
    QCOMPARE(asked, 0);
    const auto none = [](const QImage&) { return QVector<QByteArray>(); };
    QVERIFY(Air::readQr(QImage(), none, cancelled).kind == Kind::Unreadable);
}

void TestAirQr::aLongPictureIsScaledDown()
{
    QBuffer png;
    QVERIFY(png.open(QIODevice::WriteOnly));
    QVERIFY(picture(Air::qrMaxSide * 2, 100).save(&png, "PNG"));
    Kind refused = Kind::NoCode;
    const QImage loaded =
        Air::loadQrPicture(keep(QStringLiteral("long.png"), png.data()), &refused);
    QCOMPARE(loaded.size(), QSize(Air::qrMaxSide, 50));
    QSize seen;
    std::ignore = Air::readQr(picture(Air::qrMaxSide * 2, 100),
                              [&seen](const QImage& gray) {
                                  if (seen.isEmpty()) {
                                      seen = gray.size();
                                  }
                                  return QVector<QByteArray>();
                              },
                              cancelled);
    QCOMPARE(seen, QSize(Air::qrMaxSide, 50));
}

/** Black on nothing, as a code copied from a page is, is not black on black. */
void TestAirQr::aClearPictureIsReadOnWhite()
{
    QImage clear(20, 20, QImage::Format_ARGB32);
    clear.fill(Qt::transparent);
    clear.setPixelColor(3, 3, Qt::black);
    clear.setDevicePixelRatio(2);
    bool first = true;
    std::ignore = Air::readQr(clear,
                              [&first](const QImage& gray) {
                                  if (first) {
                                      first = false;
                                      [&gray] {
                                          QCOMPARE(gray.format(), QImage::Format_Grayscale8);
                                          QCOMPARE(gray.size(), QSize(20, 20));
                                          QCOMPARE(qGray(gray.pixel(0, 0)), 255);
                                          QCOMPARE(qGray(gray.pixel(19, 19)), 255);
                                          QCOMPARE(qGray(gray.pixel(3, 3)), 0);
                                      }();
                                  }
                                  return QVector<QByteArray>();
                              },
                              cancelled);
    QVERIFY(!first);
}

void TestAirQr::anInvertedOrNoisyCodeIsReadInALaterPass()
{
    // White on black: the second pass sees it.
    const QrOutcome inverted = Air::readQr(picture(200, 200, Qt::black),
                                           [this](const QImage& gray) {
                                               return qGray(gray.pixel(0, 0)) == 255
                                                          ? QVector<QByteArray>{link}
                                                          : QVector<QByteArray>();
                                           },
                                           cancelled);
    QVERIFY(inverted.kind == Kind::Link);
    // A large photo is tried at half the size, upright and inverted; a small one is not.
    QVector<QPair<QSize, int>> passes;
    const auto note = [&passes](const QImage& gray) {
        passes.append({gray.size(), qGray(gray.pixel(0, 0))});
        return QVector<QByteArray>();
    };
    QVERIFY(Air::readQr(picture(1000, 600), note, cancelled).kind == Kind::NoCode);
    const QVector<QPair<QSize, int>> all{{QSize(1000, 600), 255},
                                         {QSize(1000, 600), 0},
                                         {QSize(500, 300), 255},
                                         {QSize(500, 300), 0}};
    QCOMPARE(passes, all);
    passes.clear();
    QVERIFY(Air::readQr(picture(200, 200), note, cancelled).kind == Kind::NoCode);
    QCOMPARE(passes.size(), 2);
}

void TestAirQr::theFirstPassThatSaysSomethingEndsIt()
{
    int asked = 0;
    const QrOutcome outcome = Air::readQr(picture(1000, 1000),
                                          [this, &asked](const QImage&) {
                                              ++asked;
                                              return QVector<QByteArray>{address.toLatin1()};
                                          },
                                          cancelled);
    QVERIFY(outcome.kind == Kind::Id);
    QCOMPARE(outcome.value, address);
    QCOMPARE(asked, 1);
}

/** A code of a shop, or bytes that are no text, beside ours; alone, they are not of Khandaq. */
void TestAirQr::anotherCodeOnThePictureDoesNotHideOurs()
{
    const QByteArray shop("https://shop.example/");
    const QByteArray bytes("\xff\xfe\x00\x01", 4);
    QVERIFY(Air::readQr(picture(100, 100),
                        [this, shop, bytes](const QImage&) {
                            return QVector<QByteArray>{shop, bytes, link};
                        },
                        cancelled)
                .kind
            == Kind::Link);
    QVERIFY(Air::readQr(picture(100, 100),
                        [shop, bytes](const QImage&) { return QVector<QByteArray>{bytes, shop}; },
                        cancelled)
                .kind
            == Kind::NotKhandaq);
    // Found in a later pass, ours is not hidden by what an earlier one found.
    int pass = 0;
    QVERIFY(Air::readQr(picture(100, 100),
                        [this, shop, &pass](const QImage&) {
                            return QVector<QByteArray>{++pass == 1 ? shop : link};
                        },
                        cancelled)
                .kind
            == Kind::Link);
}

void TestAirQr::aPictureLetGoOfIsReadNoFurther()
{
    int asked = 0;
    const QrOutcome outcome = Air::readQr(picture(1000, 1000),
                                          [this, &asked](const QImage&) {
                                              ++asked;
                                              cancelled = true;
                                              return QVector<QByteArray>{link};
                                          },
                                          cancelled);
    QVERIFY(outcome.kind == Kind::Cancelled);
    QCOMPARE(asked, 1);
    QVERIFY(!outcome.found());
}

void TestAirQr::noPassBeginsTooLate()
{
    int asked = 0;
    const auto count = [&asked](const QImage&) {
        ++asked;
        return QVector<QByteArray>();
    };
    QVERIFY(Air::readQr(picture(1000, 1000), count, cancelled, 0).kind == Kind::NoCode);
    QCOMPARE(asked, 1);
    asked = 0;
    QVERIFY(Air::readQr(picture(1000, 1000), count, cancelled).kind == Kind::NoCode);
    QCOMPARE(asked, 4);
}

/** Those of every vector, side by side as they are listed; a text too long for one is left out. */
void TestAirQr::theCodesTheAppDrawsAreRead()
{
    int drawn = 0;
    for (const QJsonValue& value : vectors().value(QStringLiteral("cases")).toArray()) {
        const QJsonObject vector = value.toObject();
        QVector<QImage> codes;
        QSize size(0, 0);
        bool drawable = true;
        for (const QJsonValue& text : vector.value(QStringLiteral("texts")).toArray()) {
            const QByteArray words = text.toString().toUtf8();
            const QImage code = codeOf(words, 4);
            drawable = drawable && !code.isNull() && !words.contains('\0');
            codes.append(code);
            size = QSize(size.width() + code.width() + 40, qMax(size.height(), code.height()));
        }
        if (!drawable || codes.isEmpty()) {
            continue;
        }
        QImage all = picture(size.width(), size.height());
        QPainter painter(&all);
        int x = 0;
        for (const QImage& code : codes) {
            painter.drawImage(x, 0, code);
            x += code.width() + 40;
        }
        painter.end();
        ++drawn;
        const QJsonObject got = asJson(Air::readQr(all, Air::qrDecode(), cancelled));
        QVERIFY2(got == vector.value(QStringLiteral("expect")).toObject(),
                 qPrintable(vector.value(QStringLiteral("id")).toString() + QStringLiteral(": ")
                            + QString::fromUtf8(
                                QJsonDocument(got).toJson(QJsonDocument::Compact))));
    }
    QVERIFY2(drawn >= 25, qPrintable(QString::number(drawn)));
}

void TestAirQr::aCodeIsReadHoweverItIsPictured_data()
{
    QTest::addColumn<QImage>("pictured");
    const QImage code = codeOf(link);
    QVERIFY(!code.isNull());
    QTest::newRow("as drawn") << code;
    QImage inverted = code;
    inverted.invertPixels();
    QTest::newRow("inverted") << inverted;
    QTest::newRow("in a mirror") << code.mirrored(true, false);
    for (const int angle : {17, 45, 90, 180, 250}) {
        QTest::newRow(qPrintable(QStringLiteral("turned by %1").arg(angle)))
            << code.transformed(QTransform().rotate(angle), Qt::SmoothTransformation);
    }
    const qreal w = code.width();
    const qreal h = code.height();
    QTransform aslant;
    const QVector<QPointF> straight{QPointF(0, 0), QPointF(w, 0), QPointF(w, h), QPointF(0, h)};
    const QVector<QPointF> seen{QPointF(0, 0), QPointF(w, 0.06 * h), QPointF(0.97 * w, h),
                                QPointF(0.04 * w, 0.95 * h)};
    QVERIFY(QTransform::quadToQuad(QPolygonF(straight), QPolygonF(seen), aslant));
    QTest::newRow("from the side") << code.transformed(aslant, Qt::SmoothTransformation);
    QTest::newRow("noisy") << noisy(code, 60);
    QTest::newRow("smaller") << code.scaled(code.size() * 3 / 5, Qt::KeepAspectRatio,
                                            Qt::SmoothTransformation);
    QTest::newRow("larger") << code.scaled(code.size() * 7, Qt::KeepAspectRatio,
                                           Qt::SmoothTransformation);
    QImage page = picture(2400, 1800, QColor(0xf4, 0xf1, 0xe8));
    QPainter painter(&page);
    painter.drawImage(1500, 1100, code);
    painter.end();
    QTest::newRow("on a page") << page;
    QBuffer jpeg;
    QVERIFY(jpeg.open(QIODevice::WriteOnly));
    QVERIFY(code.save(&jpeg, "JPEG", 30));
    Kind refused = Kind::NoCode;
    const QImage loaded =
        Air::loadQrPicture(keep(QStringLiteral("code.jpg"), jpeg.data()), &refused);
    QVERIFY(!loaded.isNull());
    QTest::newRow("in a poor JPEG") << loaded;
}

void TestAirQr::aCodeIsReadHoweverItIsPictured()
{
    QFETCH(QImage, pictured);
    const QrOutcome outcome = Air::readQr(pictured, Air::qrDecode(), cancelled);
    QVERIFY2(outcome.kind == Kind::Link,
             qPrintable(QString::number(static_cast<int>(outcome.kind))));
    QCOMPARE(outcome.link.canonical, Links::parseLink(QString::fromUtf8(link)).canonical);
}

/** Text has runs like those of the corners of a code, and far more of them than quirc took. */
void TestAirQr::aScreenFullOfOtherThingsHidesNoCode()
{
    QImage screen = picture(1600, 1200);
    QPainter painter(&screen);
    for (int y = 10; y < 700; y += 20) {
        for (int x = 10; x < 1560; x += 40) {
            for (const QPoint& bar : {QPoint(0, 2), QPoint(4, 6), QPoint(12, 2)}) {
                painter.fillRect(x + bar.x(), y, bar.y(), 8, Qt::black);
            }
        }
    }
    painter.drawImage(1100, 760, codeOf(link, 4));
    painter.end();
    QVERIFY(Air::qrDecode()(screen.convertToFormat(QImage::Format_Grayscale8)).contains(link));
}

void TestAirQr::whatIsNoCodeGivesNone_data()
{
    QTest::addColumn<QImage>("pictured");
    QTest::newRow("a pixel") << picture(1, 1);
    QTest::newRow("a line") << picture(3000, 1);
    QTest::newRow("white") << picture(900, 900);
    QTest::newRow("noise") << noisy(picture(900, 700, QColor(128, 128, 128)), 127);
    const QImage code = codeOf(link);
    QImage covered = code;
    QPainter painter(&covered);
    const QSize half = code.size() / 2;
    painter.fillRect(QRect(QPoint(half.width() / 2, half.height() / 2), half), Qt::white);
    painter.end();
    QTest::newRow("a code half covered") << covered;
    QTest::newRow("half a code") << code.copy(0, 0, code.width(), code.height() * 3 / 5);
    // The three corners of a code far apart, with nothing between them.
    QImage corners = picture(2000, 2000);
    painter.begin(&corners);
    for (const QPoint& at : {QPoint(10, 10), QPoint(1960, 10), QPoint(10, 1960)}) {
        painter.fillRect(QRect(at, QSize(14, 14)), Qt::black);
        painter.fillRect(QRect(at + QPoint(2, 2), QSize(10, 10)), Qt::white);
        painter.fillRect(QRect(at + QPoint(4, 4), QSize(6, 6)), Qt::black);
    }
    painter.end();
    QTest::newRow("corners alone") << corners;
}

void TestAirQr::whatIsNoCodeGivesNone()
{
    QFETCH(QImage, pictured);
    QVERIFY(Air::readQr(pictured, Air::qrDecode(), cancelled).kind == Kind::NoCode);
}

/** Cancelled before it began: no pass, and nothing found. */
void TestAirQr::aCancelledReadDecodesNothing()
{
    cancelled = true;
    int asked = 0;
    const QrOutcome outcome = Air::readQr(codeOf(link),
                                          [&asked](const QImage&) {
                                              ++asked;
                                              return QVector<QByteArray>();
                                          },
                                          cancelled);
    QVERIFY(outcome.kind == Kind::Cancelled);
    QCOMPARE(asked, 0);
}

QTEST_GUILESS_MAIN(TestAirQr)
#include "airqr_test.moc"
