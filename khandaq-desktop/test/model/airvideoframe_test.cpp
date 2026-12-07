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

#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvoicedecoder.h"

#include <QColor>
#include <QFile>
#include <QTemporaryDir>
#include <QtTest/QtTest>

namespace {

const QString halves = QStringLiteral(":/videos/video-halves.mp4");
const QString turned = QStringLiteral(":/videos/video-turned.mp4");
/** KHANDAQ (task 26): a test circle, 480 square, 30 a second: 1 s of blue, then 1 s of sand. */
const QString circle = QStringLiteral(":/videos/circle-two-seconds.mp4");

/** The blue of the left half of the fixtures, against the sand of their right half. */
bool blue(const QImage& image, int x, int y)
{
    const QColor colour = image.pixelColor(x, y);
    return colour.blue() > colour.red() + 60;
}

bool sand(const QImage& image, int x, int y)
{
    const QColor colour = image.pixelColor(x, y);
    return colour.red() > colour.blue() + 60;
}

/** Writes bytes to name in dir; the path, or empty when it cannot. */
QString written(const QTemporaryDir& dir, const QString& name, const QByteArray& bytes)
{
    const QString path = dir.filePath(name);
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size()) {
        return QString();
    }
    return path;
}

QByteArray fixture(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

} // namespace

/**
 * KHANDAQ (parity 28.11.2026, inbox #34): the first picture of a video, which its entry shows as
 * the phones do. The fixtures are H.264 in MP4, which every build reads; a build without the MOV
 * demuxer or the H.264 decoder reads none, and says so.
 */
class TestAirVideoFrame : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void theFirstPictureComesInTheShapeTheVideoPlays();
    void thePictureFitsTheSizeAskedButIsNeverEnlarged();
    void aVideoRecordedUprightIsTurnedUpright();
    void whatIsNotAVideoTheBuildReadsHasNoPicture();
    void aCircleIsReadPictureByPictureAtItsFrameRate();
    void aReaderFitsItsPicturesToTheSizeAsked();
    void aReaderOpensNothingThatIsNotAVideoTheBuildReads();
    void theSoundOfACircleIsOneChannelOf16Bits();
};

void TestAirVideoFrame::init()
{
    if (!AirVideoFrame::canRead()) {
        QSKIP("This build's FFmpeg has no MOV demuxer or no H.264 decoder");
    }
}

void TestAirVideoFrame::theFirstPictureComesInTheShapeTheVideoPlays()
{
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(halves, QSize(480, 600));
    QCOMPARE(first.shape, QSize(320, 180));
    QCOMPARE(first.image.size(), QSize(320, 180));
    QVERIFY(blue(first.image, 40, 90));
    QVERIFY(sand(first.image, 280, 90));
}

void TestAirVideoFrame::thePictureFitsTheSizeAskedButIsNeverEnlarged()
{
    const AirVideoFrame::Picture small = AirVideoFrame::firstPicture(halves, QSize(160, 160));
    QCOMPARE(small.shape, QSize(320, 180));
    QCOMPARE(small.image.size(), QSize(160, 90));
    QVERIFY(blue(small.image, 20, 45));
    QVERIFY(sand(small.image, 140, 45));
    const AirVideoFrame::Picture large = AirVideoFrame::firstPicture(halves, QSize(2000, 2000));
    QCOMPARE(large.image.size(), QSize(320, 180));
}

/**
 * A phone held upright writes its pictures on their side and says so (display matrix -90 degrees):
 * the picture turns a quarter clockwise, so the left half of the stored picture is on top. The
 * sound track beside it is not what is read.
 */
void TestAirVideoFrame::aVideoRecordedUprightIsTurnedUpright()
{
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(turned, QSize(480, 600));
    QCOMPARE(first.shape, QSize(180, 320));
    QCOMPARE(first.image.size(), QSize(180, 320));
    QVERIFY(blue(first.image, 90, 40));
    QVERIFY(sand(first.image, 90, 280));
    const AirVideoFrame::Picture fitted = AirVideoFrame::firstPicture(turned, QSize(240, 160));
    QCOMPARE(fitted.shape, QSize(180, 320));
    QCOMPARE(fitted.image.size(), QSize(90, 160));
}

void TestAirVideoFrame::whatIsNotAVideoTheBuildReadsHasNoPicture()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray video = fixture(halves);
    QVERIFY(!video.isEmpty());
    const QStringList none{
        // No file there, words under a video's name, the start of a video, nothing at all.
        dir.filePath(QStringLiteral("gone.mp4")),
        written(dir, QStringLiteral("words.mp4"), QByteArrayLiteral("See you at five\n")),
        written(dir, QStringLiteral("cut.mp4"), video.left(video.size() / 3)),
        written(dir, QStringLiteral("empty.mp4"), QByteArray()),
    };
    for (const QString& path : none) {
        QVERIFY(!path.isEmpty());
        const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, QSize(480, 600));
        QVERIFY2(first.image.isNull(), qPrintable(path));
    }
    // Nothing is asked for.
    QVERIFY(AirVideoFrame::firstPicture(halves, QSize()).image.isNull());
    QVERIFY(AirVideoFrame::firstPicture(halves, QSize(0, 100)).image.isNull());
}

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle plays in its tile picture by
 * picture, each at its time in the file: 60 pictures at 30 a second, the blue of its first second,
 * then the sand of its second one, and the end after the last.
 */
void TestAirVideoFrame::aCircleIsReadPictureByPictureAtItsFrameRate()
{
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(circle, QSize(480, 480)));
    QCOMPARE(reader.frameRate(), 30.0);
    QCOMPARE(reader.shape(), QSize(480, 480));
    QVERIFY(qAbs(reader.lengthMs() - 2000) <= 50);
    QVector<qint64> times;
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    while (reader.next(&picture, &ms, &ended)) {
        QCOMPARE(picture.size(), QSize(480, 480));
        // The colour of each second, a picture or two of the encoder's blend aside.
        if (ms < 900) {
            QVERIFY2(blue(picture, 240, 240), qPrintable(QString::number(ms)));
        } else if (ms >= 1100) {
            QVERIFY2(sand(picture, 240, 240), qPrintable(QString::number(ms)));
        }
        times.append(ms);
    }
    QVERIFY(ended);
    QCOMPARE(times.size(), 60);
    for (int i = 0; i < times.size(); ++i) {
        // 1000 / 30 ms apart, from 0.
        QVERIFY2(qAbs(times.at(i) - qRound(i * 1000.0 / 30.0)) <= 1,
                 qPrintable(QString::number(times.at(i))));
    }
    // Past the end, nothing more.
    QVERIFY(!reader.next(&picture, &ms, &ended));
    QVERIFY(ended);
}

void TestAirVideoFrame::aReaderFitsItsPicturesToTheSizeAsked()
{
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(circle, QSize(240, 240)));
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, 0);
    QCOMPARE(picture.size(), QSize(240, 240));
    QVERIFY(blue(picture, 120, 120));
    // Never larger than the video plays.
    AirVideoFrame::Reader large;
    QVERIFY(large.open(circle, QSize(1000, 1000)));
    QVERIFY(large.next(&picture, &ms, &ended));
    QCOMPARE(picture.size(), QSize(480, 480));
}

void TestAirVideoFrame::aReaderOpensNothingThatIsNotAVideoTheBuildReads()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray video = fixture(circle);
    QVERIFY(!video.isEmpty());
    const QStringList none{
        dir.filePath(QStringLiteral("gone.mp4")),
        written(dir, QStringLiteral("words.mp4"), QByteArrayLiteral("See you at five\n")),
        written(dir, QStringLiteral("cut.mp4"), video.left(200)),
        written(dir, QStringLiteral("empty.mp4"), QByteArray()),
    };
    for (const QString& path : none) {
        QVERIFY(!path.isEmpty());
        AirVideoFrame::Reader reader;
        QVERIFY2(!reader.open(path, QSize(480, 480)), qPrintable(path));
        QImage picture;
        qint64 ms = -1;
        bool ended = false;
        QVERIFY(!reader.next(&picture, &ms, &ended));
    }
    AirVideoFrame::Reader reader;
    QVERIFY(!reader.open(circle, QSize()));
}

/**
 * KHANDAQ (task 26, section 5): the sound of a circle is read as a voice note's is, the AAC decoder's
 * floats turned into 16-bit samples here (the build has no resampler): its tone of 440 Hz at an
 * eighth of full strength, two seconds of one channel at 48 kHz, beside the picture.
 */
void TestAirVideoFrame::theSoundOfACircleIsOneChannelOf16Bits()
{
    if (!AirVoiceDecoder::canDecode()) {
        QSKIP("This build's FFmpeg has no AAC decoder");
    }
    AirVoiceDecoder::Pcm sound;
    QVERIFY(AirVoiceDecoder::decode(circle, &sound));
    QCOMPARE(sound.sampleRate, 48000);
    QVERIFY2(qAbs(sound.lengthMs() - 2000) <= 50, qPrintable(QString::number(sound.lengthMs())));
    int loudest = 0;
    int crossings = 0;
    const size_t from = 24000;
    const size_t to = 72000;
    QVERIFY(sound.samples.size() > to);
    for (size_t i = from; i < to; ++i) {
        loudest = qMax(loudest, qAbs(static_cast<int>(sound.samples[i])));
        if ((sound.samples[i - 1] < 0) != (sound.samples[i] < 0)) {
            ++crossings;
        }
    }
    QVERIFY2(loudest > 3000 && loudest < 5000, qPrintable(QString::number(loudest)));
    // 440 Hz for a second: 880 crossings of zero.
    QVERIFY2(qAbs(crossings - 880) <= 10, qPrintable(QString::number(crossings)));
}

QTEST_GUILESS_MAIN(TestAirVideoFrame)
#include "airvideoframe_test.moc"
