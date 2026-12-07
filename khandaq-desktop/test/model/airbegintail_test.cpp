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

// KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the tail of a BEGIN of v1
// (Air::BeginTail) against the vectors of tools/large-files/large_file_vectors.json, and the tail of
// a photo and a video of ours made from their pictures.

#include "src/model/air/airbegintail.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airvideoframe.h"

#include <QFile>
#include <QImage>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#ifndef KHANDAQ_LARGE_FILE_VECTORS
#error "KHANDAQ_LARGE_FILE_VECTORS names tools/large-files/large_file_vectors.json (cmake/Testing.cmake)"
#endif

using Air::LargeFiles::TheirKind;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_LARGE_FILE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QString kindName(TheirKind kind)
{
    switch (kind) {
    case TheirKind::Photo:
        return QStringLiteral("photo");
    case TheirKind::Video:
        return QStringLiteral("video");
    case TheirKind::File:
        break;
    }
    return QStringLiteral("file");
}

TheirKind kindOf(const QString& name)
{
    return name == QLatin1String("photo")   ? TheirKind::Photo
           : name == QLatin1String("video") ? TheirKind::Video
                                            : TheirKind::File;
}

QByteArray hex(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}
} // namespace

class TestAirBeginTail : public QObject
{
    Q_OBJECT
private slots:
    void cleanup();
    void aTailIsWrittenByteForByte();
    void aSenderWritesWhatTheCapLets();
    void aPosterIsCheckedBeforeAnyDecoder();
    void aReceiverIgnoresATailThatDoesNotHold();
    void aPhotoOfOursGivesItsShapeAndAPoster();
    void aVideoOfOursGivesItsShapeLengthAndPoster();
    void theTailsAreKeptByFileIdUpToTheLimit();
};

void TestAirBeginTail::cleanup()
{
    Air::BeginTail::Kept::clear();
}

void TestAirBeginTail::aTailIsWrittenByteForByte()
{
    const QJsonObject begin = vectors().value(QStringLiteral("beginTail")).toObject();
    QVERIFY2(!begin.isEmpty(), KHANDAQ_LARGE_FILE_VECTORS);
    const QByteArray poster = hex(begin.value(QStringLiteral("posterHex")));
    const QByteArray tail = Air::BeginTail::write(
        kindOf(begin.value(QStringLiteral("kind")).toString()),
        QSize(begin.value(QStringLiteral("width")).toInt(),
              begin.value(QStringLiteral("height")).toInt()),
        static_cast<qint64>(begin.value(QStringLiteral("durationMs")).toDouble()), poster);
    QCOMPARE(tail.toHex(), begin.value(QStringLiteral("expectTailHex")).toString().toLatin1());
    const QByteArray whole = hex(begin.value(QStringLiteral("expectHex")));
    QCOMPARE(whole.size(), begin.value(QStringLiteral("expectLength")).toInt());
    QCOMPARE(whole.mid(Air::BeginTail::beginV1Length), tail);
    const Air::BeginTail::Tail read = Air::BeginTail::of(whole);
    QVERIFY(read.valid);
    QCOMPARE(read.kind, TheirKind::Video);
    QCOMPARE(read.shape, QSize(1920, 1080));
    QCOMPARE(read.durationMs, qint64(3723000));
    QCOMPARE(read.poster, poster);
}

void TestAirBeginTail::aSenderWritesWhatTheCapLets()
{
    const QJsonArray all = vectors().value(QStringLiteral("beginTailWrite")).toArray();
    QVERIFY2(all.size() >= 5, KHANDAQ_LARGE_FILE_VECTORS);
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        const QByteArray tail = Air::BeginTail::write(
            kindOf(one.value(QStringLiteral("kind")).toString()),
            QSize(one.value(QStringLiteral("width")).toInt(),
                  one.value(QStringLiteral("height")).toInt()),
            static_cast<qint64>(one.value(QStringLiteral("durationMs")).toDouble()),
            QByteArray(one.value(QStringLiteral("posterLength")).toInt(), '\0'));
        const QJsonValue expect = one.value(QStringLiteral("expectLength"));
        if (expect.isNull()) {
            const QString said =
                QString::fromUtf8(QJsonDocument(one).toJson(QJsonDocument::Compact));
            QVERIFY2(tail.isEmpty(), qPrintable(said));
        } else {
            QCOMPARE(tail.size(), expect.toInt());
        }
    }
}

void TestAirBeginTail::aPosterIsCheckedBeforeAnyDecoder()
{
    const QJsonArray all = vectors().value(QStringLiteral("posterChecks")).toArray();
    QVERIFY2(all.size() >= 4, KHANDAQ_LARGE_FILE_VECTORS);
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        const QString what = one.value(QStringLiteral("what")).toString();
        const QByteArray data = hex(one.value(QStringLiteral("hex")));
        QStringList markers;
        for (const QJsonValue& marker : one.value(QStringLiteral("expectMarkers")).toArray()) {
            markers << marker.toString();
        }
        QCOMPARE(Air::Photo::jpegMarkers(data), markers);
        const QJsonArray sides = one.value(QStringLiteral("expectSides")).toArray();
        QCOMPARE(Air::BeginTail::jpegSides(data), QSize(sides.at(0).toInt(), sides.at(1).toInt()));
        const bool drawn = one.value(QStringLiteral("expectDrawn")).toBool();
        QVERIFY2(Air::BeginTail::posterDrawn(data) == drawn, qPrintable(what));
        // What fails a check never reaches the decoder: nothing is drawn of it.
        QVERIFY2(Air::BeginTail::posterPicture(data).isNull() == !drawn, qPrintable(what));
    }
}

void TestAirBeginTail::aReceiverIgnoresATailThatDoesNotHold()
{
    const QJsonArray all = vectors().value(QStringLiteral("beginTailRead")).toArray();
    QVERIFY2(all.size() >= 22, KHANDAQ_LARGE_FILE_VECTORS);
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        const QString what = one.value(QStringLiteral("what")).toString();
        const Air::BeginTail::Tail tail = Air::BeginTail::of(hex(one.value(QStringLiteral("hex"))));
        const QJsonValue expect = one.value(QStringLiteral("expect"));
        if (expect.isNull()) {
            QVERIFY2(!tail.valid, qPrintable(what));
            continue;
        }
        const QJsonObject said = expect.toObject();
        QVERIFY2(tail.valid, qPrintable(what));
        QCOMPARE(kindName(tail.kind), said.value(QStringLiteral("kind")).toString());
        const int width = said.value(QStringLiteral("width")).toInt();
        QCOMPARE(tail.shape, width > 0 ? QSize(width, said.value(QStringLiteral("height")).toInt())
                                       : QSize());
        QCOMPARE(tail.durationMs,
                 static_cast<qint64>(said.value(QStringLiteral("durationMs")).toDouble()));
        const QJsonValue poster = said.value(QStringLiteral("posterHex"));
        QVERIFY2(tail.poster == (poster.isNull() ? QByteArray() : hex(poster)), qPrintable(what));
    }
}

void TestAirBeginTail::aPhotoOfOursGivesItsShapeAndAPoster()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    // A noisy photo of 1200 by 900: its poster fits 160 px and the cap, with nothing but pixels.
    QImage photo(1200, 900, QImage::Format_RGB32);
    quint32 seed = 7;
    for (int y = 0; y < photo.height(); ++y) {
        auto* const row = reinterpret_cast<QRgb*>(photo.scanLine(y));
        for (int x = 0; x < photo.width(); ++x) {
            seed = seed * 1664525u + 1013904223u;
            row[x] = qRgb(static_cast<int>(seed >> 24), static_cast<int>(seed >> 16) & 0xFF,
                          static_cast<int>(seed >> 8) & 0xFF);
        }
    }
    const QString path = dir.filePath(QStringLiteral("IMG_2041.png"));
    QVERIFY(photo.save(path));
    const QByteArray bytes = Air::BeginTail::ofFile(path, QStringLiteral("IMG_2041.png"));
    QVERIFY(!bytes.isEmpty());
    QByteArray begin(Air::BeginTail::beginV1Length, '\0');
    begin.replace(0, 8, QByteArrayLiteral("\x66\x77\x88\x11\x34\x35\x01\x12"));
    begin.replace(44, 12, QByteArrayLiteral("IMG_2041.png"));
    const Air::BeginTail::Tail tail = Air::BeginTail::of(begin + bytes);
    QVERIFY(tail.valid);
    QCOMPARE(tail.kind, TheirKind::Photo);
    QCOMPARE(tail.shape, QSize(1200, 900));
    QCOMPARE(tail.durationMs, qint64(0));
    QVERIFY(!tail.poster.isEmpty());
    QVERIFY(tail.poster.size() <= Air::BeginTail::posterMaxBytes);
    QVERIFY(Air::Photo::jpegIsClean(tail.poster));
    QCOMPARE(Air::BeginTail::jpegSides(tail.poster), QSize(160, 120));
    // A file is not a picture: it has no tail.
    QVERIFY(Air::BeginTail::ofFile(path, QStringLiteral("notes.pdf")).isEmpty());
}

void TestAirBeginTail::aVideoOfOursGivesItsShapeLengthAndPoster()
{
    if (!AirVideoFrame::canRead()) {
        QSKIP("This build's FFmpeg reads no video");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("VID_20261207_0900.mp4"));
    QVERIFY(QFile::copy(QStringLiteral(":/videos/video-turned.mp4"), path));
    const QByteArray bytes = Air::BeginTail::ofFile(path, QStringLiteral("VID_20261207_0900.mp4"));
    QVERIFY(!bytes.isEmpty());
    QByteArray begin(Air::BeginTail::beginV1Length, '\0');
    begin.replace(0, 8, QByteArrayLiteral("\x66\x77\x88\x11\x34\x35\x01\x12"));
    begin.replace(44, 21, QByteArrayLiteral("VID_20261207_0900.mp4"));
    const Air::BeginTail::Tail tail = Air::BeginTail::of(begin + bytes);
    QVERIFY(tail.valid);
    QCOMPARE(tail.kind, TheirKind::Video);
    // Recorded upright: 180 by 320 as it plays.
    QCOMPARE(tail.shape, QSize(180, 320));
    QVERIFY(tail.durationMs > 0);
    QVERIFY(Air::BeginTail::posterDrawn(tail.poster));
    const QSize sides = Air::BeginTail::jpegSides(tail.poster);
    QVERIFY(sides.height() <= Air::BeginTail::posterMaxSide && sides.height() > sides.width());
}

void TestAirBeginTail::theTailsAreKeptByFileIdUpToTheLimit()
{
    Air::BeginTail::Tail tail;
    tail.valid = true;
    tail.kind = TheirKind::Video;
    tail.durationMs = 5000;
    const auto idOf = [](int n) {
        QByteArray id(32, '\0');
        qToBigEndian(static_cast<quint32>(n), reinterpret_cast<uchar*>(id.data()));
        return id;
    };
    for (int n = 0; n <= Air::BeginTail::Kept::limit; ++n) {
        Air::BeginTail::Kept::keep(idOf(n), tail);
    }
    QVERIFY(!Air::BeginTail::Kept::of(idOf(0)).valid);
    QCOMPARE(Air::BeginTail::Kept::of(idOf(Air::BeginTail::Kept::limit)).durationMs, qint64(5000));
    Air::BeginTail::Kept::keepOurs(idOf(1), QByteArrayLiteral("KQM"));
    QCOMPARE(Air::BeginTail::Kept::ours(idOf(1)), QByteArrayLiteral("KQM"));
    QVERIFY(Air::BeginTail::Kept::ours(idOf(2)).isEmpty());
}

QTEST_GUILESS_MAIN(TestAirBeginTail)
#include "airbegintail_test.moc"
