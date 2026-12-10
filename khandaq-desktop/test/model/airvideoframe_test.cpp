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

#include <cstdint>
#include <vector>

namespace {

const QString halves = QStringLiteral(":/videos/video-halves.mp4");
const QString turned = QStringLiteral(":/videos/video-turned.mp4");
/** KHANDAQ (task 26): a test circle, 480 square, 30 a second: 1 s of blue, then 1 s of sand. */
const QString circle = QStringLiteral(":/videos/circle-two-seconds.mp4");
/**
 * KHANDAQ (MED-04): six seconds of 320x180 at 10 a second, a colour each second, a key picture every
 * three; the sound 440 Hz on the left and 880 Hz on the right, at 44.1 kHz.
 */
const QString seconds = QStringLiteral(":/videos/video-six-seconds.mp4");
/** KHANDAQ (MED-04, step b): the same six seconds in H.265, as iOS sends a video. */
const QString secondsH265 = QStringLiteral(":/videos/video-six-seconds-h265.mp4");

/** The second of the six-second fixture a picture shows, by its colour; -1 for none of them. */
int secondOf(const QImage& image)
{
    if (image.isNull()) {
        return -1;
    }
    const QColor seen = image.pixelColor(image.width() / 2, image.height() / 2);
    const QColor colours[] = {QColor(0x2E, 0x86, 0xAB), QColor(0xF6, 0xC8, 0x5F),
                              QColor(0xC0, 0x39, 0x2B), QColor(0x27, 0xAE, 0x60),
                              QColor(0xFF, 0xFF, 0xFF), QColor(0x00, 0x00, 0x00)};
    for (int second = 0; second < 6; ++second) {
        const QColor& colour = colours[second];
        if (qAbs(seen.red() - colour.red()) + qAbs(seen.green() - colour.green())
                + qAbs(seen.blue() - colour.blue())
            < 60) {
            return second;
        }
    }
    return -1;
}

/** Zero crossings of one channel of interleaved samples, from frame from to frame to. */
int crossingsOf(const std::vector<int16_t>& samples, int channels, int channel, size_t from, size_t to)
{
    int crossings = 0;
    for (size_t i = from + 1; i < to; ++i) {
        const int16_t before = samples[(i - 1) * channels + channel];
        const int16_t now = samples[i * channels + channel];
        if ((before < 0) != (now < 0)) {
            ++crossings;
        }
    }
    return crossings;
}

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
    void aReaderWithThreadsReadsEveryPictureInOrder();
    void aSeekLandsOnThePictureOfThePlace();
    void aFastSeekLandsOnTheKeyPictureBefore();
    void aSeekPastTheEndLandsOnTheLastPicture();
    void aSeekBeforeTheFirstPictureWasTaken();
    void theSoundOfAVideoIsReadInItsTwoChannelsFromAnyPlace();
    void aVideoWithoutASoundHasNone();
    void aVideoInH265IsReadByEveryBuild();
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

/**
 * KHANDAQ (MED-04, 10.12.2026): the viewer reads a video with as many threads as the computer has;
 * its pictures still come one by one in their order, at their times.
 */
void TestAirVideoFrame::aReaderWithThreadsReadsEveryPictureInOrder()
{
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(seconds, QSize(320, 180), 0));
    QCOMPARE(reader.frameRate(), 10.0);
    QCOMPARE(reader.shape(), QSize(320, 180));
    QVERIFY2(qAbs(reader.lengthMs() - 6000) <= 50, qPrintable(QString::number(reader.lengthMs())));
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    int count = 0;
    while (reader.next(&picture, &ms, &ended)) {
        QCOMPARE(ms, qint64{count} * 100);
        QCOMPARE(secondOf(picture), count / 10);
        ++count;
    }
    QVERIFY(ended);
    QCOMPARE(count, 60);
}

/**
 * KHANDAQ (MED-04): a seek lands on the picture of the place, decoded on from the key picture before
 * it (every three seconds here, with B pictures between), forwards and back; the pictures go on from
 * there 100 ms apart.
 */
void TestAirVideoFrame::aSeekLandsOnThePictureOfThePlace()
{
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(seconds, QSize(320, 180), 0));
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    // The place, and the picture it lands on: half the time of a picture early counts as there.
    const QVector<QPair<qint64, qint64>> places{{4500, 4500}, {1000, 1000}, {2950, 2900},
                                                {0, 0},       {5240, 5200}, {3000, 3000},
                                                {1234, 1200}, {2999, 3000}};
    for (const auto& place : places) {
        QVERIFY2(reader.seek(place.first, true), qPrintable(QString::number(place.first)));
        QVERIFY(reader.next(&picture, &ms, &ended));
        QCOMPARE(ms, place.second);
        QCOMPARE(secondOf(picture), static_cast<int>(place.second / 1000));
        // And on from there.
        QVERIFY(reader.next(&picture, &ms, &ended));
        QCOMPARE(ms, place.second + 100);
        QCOMPARE(secondOf(picture), static_cast<int>((place.second + 100) / 1000));
    }
}

/** KHANDAQ (MED-04): a dragged bar shows the key picture before the place at once. */
void TestAirVideoFrame::aFastSeekLandsOnTheKeyPictureBefore()
{
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(seconds, QSize(320, 180), 0));
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    QVERIFY(reader.seek(4500, false));
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, qint64{3000});
    QCOMPARE(secondOf(picture), 3);
    QVERIFY(reader.seek(2500, false));
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, qint64{0});
    QCOMPARE(secondOf(picture), 0);
}

/**
 * KHANDAQ (MED-04): a place past the last picture shows the last one, and the file ends after it;
 * a seek back reads on from its place.
 */
void TestAirVideoFrame::aSeekPastTheEndLandsOnTheLastPicture()
{
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(seconds, QSize(320, 180), 0));
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    QVERIFY(reader.seek(60000, true));
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, qint64{5900});
    QCOMPARE(secondOf(picture), 5);
    QVERIFY(!reader.next(&picture, &ms, &ended));
    QVERIFY(ended);
    QVERIFY(reader.seek(1500, true));
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, qint64{1500});
    QCOMPARE(secondOf(picture), 1);
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, qint64{1600});
}

/** KHANDAQ (MED-04): a viewer may ask for a place before the first picture was taken. */
void TestAirVideoFrame::aSeekBeforeTheFirstPictureWasTaken()
{
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(seconds, QSize(160, 160), 1));
    QVERIFY(reader.seek(3200, true));
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, qint64{3200});
    QCOMPARE(secondOf(picture), 3);
    QCOMPARE(picture.size(), QSize(160, 90));
    // A reader with nothing open seeks nowhere.
    AirVideoFrame::Reader none;
    QVERIFY(!none.seek(1000, true));
}

/**
 * KHANDAQ (MED-04): the sound of a video is read as an audio file's is, a piece at a time from any
 * place, its two channels kept: 440 Hz on the left, 880 Hz on the right, 44.1 kHz.
 */
void TestAirVideoFrame::theSoundOfAVideoIsReadInItsTwoChannelsFromAnyPlace()
{
    if (!AirVoiceDecoder::canDecode()) {
        QSKIP("This build's FFmpeg has no AAC decoder");
    }
    AirVoiceDecoder::Stream stream;
    QVERIFY(stream.open(seconds, AirVoiceDecoder::Source::VideoSound));
    QCOMPARE(stream.sampleRate(), 44100);
    QCOMPARE(stream.channels(), 2);
    QVERIFY2(qAbs(stream.lengthMs() - 6000) <= 50, qPrintable(QString::number(stream.lengthMs())));
    std::vector<int16_t> samples;
    bool ended = false;
    QVERIFY(stream.read(44100, &samples, &ended));
    QCOMPARE(samples.size(), size_t{2 * 44100});
    // A second away from the start, where the encoder's first frame has settled.
    const int left = crossingsOf(samples, 2, 0, 4410, 44100);
    const int right = crossingsOf(samples, 2, 1, 4410, 44100);
    QVERIFY2(qAbs(left - 792) <= 12, qPrintable(QString::number(left)));
    QVERIFY2(qAbs(right - 1584) <= 16, qPrintable(QString::number(right)));
    // From the fourth second on: the same tones, and the file ends two seconds later.
    QVERIFY(stream.seek(4 * 44100));
    QCOMPARE(stream.position(), qint64{4 * 44100});
    samples.clear();
    QVERIFY(stream.read(10 * 44100, &samples, &ended));
    QVERIFY(ended);
    QVERIFY2(qAbs(static_cast<int>(samples.size() / 2) - 2 * 44100) <= 2048,
             qPrintable(QString::number(samples.size() / 2)));
    QVERIFY2(qAbs(crossingsOf(samples, 2, 0, 0, 44100) - 880) <= 12, "left after the seek");
    QVERIFY2(qAbs(crossingsOf(samples, 2, 1, 0, 44100) - 1760) <= 16, "right after the seek");
    // The circle's one channel stays one.
    AirVoiceDecoder::Stream round;
    QVERIFY(round.open(circle, AirVoiceDecoder::Source::VideoSound));
    QCOMPARE(round.channels(), 1);
    QCOMPARE(round.sampleRate(), 48000);
}

/** KHANDAQ (MED-04): a video with no sound track, or what is no video, has no sound to read. */
void TestAirVideoFrame::aVideoWithoutASoundHasNone()
{
    if (!AirVoiceDecoder::canDecode()) {
        QSKIP("This build's FFmpeg has no AAC decoder");
    }
    AirVoiceDecoder::Stream stream;
    QVERIFY(!stream.open(halves, AirVoiceDecoder::Source::VideoSound));
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString words = written(dir, QStringLiteral("words.mp4"), QByteArrayLiteral("Not a video\n"));
    QVERIFY(!words.isEmpty());
    QVERIFY(!stream.open(words, AirVoiceDecoder::Source::VideoSound));
    const QString cut = written(dir, QStringLiteral("cut.mp4"), fixture(seconds).left(300));
    QVERIFY(!cut.isEmpty());
    QVERIFY(!stream.open(cut, AirVoiceDecoder::Source::VideoSound));
}

/**
 * KHANDAQ (MED-04, step b): a video in H.265, as iOS sends one, is read by every build: its first
 * picture, every picture in its order with the colour of its second, a seek, and its sound. Windows
 * had no H.265 decoder, so such a video went to the system's player there.
 */
void TestAirVideoFrame::aVideoInH265IsReadByEveryBuild()
{
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(secondsH265, QSize(320, 180));
    QCOMPARE(first.shape, QSize(320, 180));
    QCOMPARE(secondOf(first.image), 0);
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(secondsH265, QSize(320, 180), 0));
    QImage picture;
    qint64 ms = -1;
    bool ended = false;
    int count = 0;
    while (reader.next(&picture, &ms, &ended)) {
        QCOMPARE(ms, qint64{count} * 100);
        QCOMPARE(secondOf(picture), count / 10);
        ++count;
    }
    QVERIFY(ended);
    QCOMPARE(count, 60);
    QVERIFY(reader.seek(4300, true));
    QVERIFY(reader.next(&picture, &ms, &ended));
    QCOMPARE(ms, qint64{4300});
    QCOMPARE(secondOf(picture), 4);
    AirVoiceDecoder::Stream sound;
    QVERIFY(sound.open(secondsH265, AirVoiceDecoder::Source::VideoSound));
    QCOMPARE(sound.channels(), 2);
}

QTEST_GUILESS_MAIN(TestAirVideoFrame)
#include "airvideoframe_test.moc"
