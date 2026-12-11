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

#include "src/model/air/aircircleencoder.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/air/airvoicedecoder.h"

#include <QFile>
#include <QProcess>
#include <QRegularExpression>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <random>

/*
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 2, 3 and 9): the circles the desktop writes,
 * from pictures and a tone the test makes (never a camera or a microphone): x264's settings, the
 * file the app's own player and Apple's reader (that of iOS) read, the tag that says its length and
 * side, the cap, and the encode made once more over it.
 */

namespace {
using namespace Air::VideoMessage;

constexpr double pi = 3.14159265358979323846;
constexpr int chroma = sidePx / 2;

/** The planes of one picture of 4:2:0. */
struct Planes
{
    std::vector<uint8_t> y = std::vector<uint8_t>(sidePx * sidePx);
    std::vector<uint8_t> u = std::vector<uint8_t>(chroma * chroma);
    std::vector<uint8_t> v = std::vector<uint8_t>(chroma * chroma);
};

/**
 * Picture i of a made-up scene: the left half dark blue, the right half sand (so a mirror would
 * show), and a white square that moves along the top.
 */
Planes scene(int i)
{
    Planes planes;
    for (int row = 0; row < sidePx; ++row) {
        for (int column = 0; column < sidePx; ++column) {
            const bool left = column < sidePx / 2;
            const bool square = row >= 40 && row < 120 && column >= (i * 4) % 400
                                && column < (i * 4) % 400 + 80;
            planes.y[row * sidePx + column] = square ? 235 : left ? 60 : 190;
        }
    }
    for (int row = 0; row < chroma; ++row) {
        for (int column = 0; column < chroma; ++column) {
            const bool left = column < chroma / 2;
            planes.u[row * chroma + column] = left ? 170 : 100;
            planes.v[row * chroma + column] = left ? 110 : 150;
        }
    }
    return planes;
}

/** A picture of noise, the hardest for an encoder: what fills the bit rate to its peak. */
Planes noise(std::mt19937& random)
{
    Planes planes;
    std::uniform_int_distribution<int> byte(16, 235);
    for (uint8_t& value : planes.y) {
        value = static_cast<uint8_t>(byte(random));
    }
    for (uint8_t& value : planes.u) {
        value = static_cast<uint8_t>(byte(random));
    }
    for (uint8_t& value : planes.v) {
        value = static_cast<uint8_t>(byte(random));
    }
    return planes;
}

/** Samples of a 440 Hz tone at half strength, one channel at rate. */
std::vector<int16_t> tone(int rate, size_t count)
{
    std::vector<int16_t> samples(count);
    for (size_t i = 0; i < count; ++i) {
        samples[i] = static_cast<int16_t>(16000.0 * std::sin(2.0 * pi * 440.0 * i / rate));
    }
    return samples;
}

double rms(const std::vector<int16_t>& samples)
{
    double sum = 0;
    for (const int16_t sample : samples) {
        sum += static_cast<double>(sample) * sample;
    }
    return samples.empty() ? 0 : std::sqrt(sum / samples.size());
}

/** count pictures of the scene, coded at kbps. */
AirCircleEncoder::Video codedScene(int count, int kbps = videoKbps)
{
    AirCircleEncoder::VideoTrack track(kbps);
    for (int i = 0; i < count; ++i) {
        const Planes planes = scene(i);
        if (!track.add(planes.y.data(), sidePx, planes.u.data(), chroma, planes.v.data(), chroma)) {
            return AirCircleEncoder::Video();
        }
    }
    return track.finish() ? track.take() : AirCircleEncoder::Video();
}

AirCircleEncoder::Video codedNoise(int count, int kbps = videoKbps)
{
    std::mt19937 random(26);
    AirCircleEncoder::VideoTrack track(kbps);
    for (int i = 0; i < count; ++i) {
        const Planes planes = noise(random);
        if (!track.add(planes.y.data(), sidePx, planes.u.data(), chroma, planes.v.data(), chroma)) {
            return AirCircleEncoder::Video();
        }
    }
    return track.finish() ? track.take() : AirCircleEncoder::Video();
}

QByteArray bytesOf(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

quint32 u32At(const QByteArray& bytes, int at)
{
    return (static_cast<quint32>(static_cast<uint8_t>(bytes[at])) << 24)
           | (static_cast<quint32>(static_cast<uint8_t>(bytes[at + 1])) << 16)
           | (static_cast<quint32>(static_cast<uint8_t>(bytes[at + 2])) << 8)
           | static_cast<quint32>(static_cast<uint8_t>(bytes[at + 3]));
}

/** The boxes at the top of a file, in their order. */
QStringList topBoxes(const QByteArray& bytes)
{
    QStringList boxes;
    int at = 0;
    while (at + 8 <= bytes.size()) {
        const quint32 size = u32At(bytes, at);
        boxes.append(QString::fromLatin1(bytes.mid(at + 4, 4)));
        if (size < 8) {
            break;
        }
        at += static_cast<int>(size);
    }
    return boxes;
}

/** The body of the first box of type inside bytes (searched anywhere), after its size and type. */
QByteArray boxBody(const QByteArray& bytes, const char* type)
{
    const int at = bytes.indexOf(QByteArray(type, 4));
    if (at < 4) {
        return QByteArray();
    }
    const quint32 size = u32At(bytes, at - 4);
    return bytes.mid(at + 4, static_cast<int>(size) - 8);
}

/** What the macOS reader of audio files (that of iOS) says of path; empty where there is none. */
QString appleSays(const QString& path)
{
    const QString tool = QStringLiteral("/usr/bin/afinfo");
    if (!QFile::exists(tool)) {
        return QString();
    }
    QProcess process;
    process.start(tool, {path});
    if (!process.waitForFinished(30000) || process.exitStatus() != QProcess::NormalExit
        || process.exitCode() != 0) {
        return QStringLiteral("unreadable");
    }
    return QString::fromUtf8(process.readAllStandardOutput());
}

/**
 * Whether AVFoundation (the framework the iPhone plays circles with) takes the whole file, its
 * pictures and its sound, by passing it through avconvert; -1 where there is no avconvert.
 */
int appleTakesWhole(const QString& path, const QString& out)
{
    const QString tool = QStringLiteral("/usr/bin/avconvert");
    if (!QFile::exists(tool)) {
        return -1;
    }
    QProcess process;
    process.start(tool, {QStringLiteral("--source"), path, QStringLiteral("--preset"),
                         QStringLiteral("PresetPassthrough"), QStringLiteral("--output"), out,
                         QStringLiteral("--replace")});
    if (!process.waitForFinished(60000) || process.exitStatus() != QProcess::NormalExit) {
        return 0;
    }
    return process.exitCode() == 0 && QFileInfo(out).size() > 0 ? 1 : 0;
}
} // namespace

class TestAirCircleEncoder : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void x264CodesAsTheContractSays();
    void aCircleIsH264AndAacInMp4ThePlayersRead();
    void itsTagSaysTheLengthAndTheSideOfTheFile();
    void aMinuteAtThePeakStaysUnderTheCap();
    void overTheCapItIsMadeOnceMoreAt600();
    void stillOverTheCapNothingIsWritten();
    void whatCannotBeWrittenLeavesNothing();
};

void TestAirCircleEncoder::initTestCase()
{
    if (!AirCircleEncoder::canEncode()) {
        QSKIP("This build cannot write circles");
    }
}

void TestAirCircleEncoder::x264CodesAsTheContractSays()
{
    const AirCircleEncoder::VideoSettings settings = AirCircleEncoder::videoSettings(videoKbps);
    QVERIFY(settings.open);
    QCOMPARE(settings.profileIdc, 77); // Main
    QCOMPARE(settings.levelIdc, 31);   // 3.1
    QCOMPARE(settings.width, 480);
    QCOMPARE(settings.height, 480);
    QCOMPARE(settings.fpsNum, 30);
    QCOMPARE(settings.fpsDen, 1);
    QCOMPARE(settings.bitrateKbps, 1000);
    QCOMPARE(settings.maxBitrateKbps, 1200);
    QCOMPARE(settings.bufferKbits, 1200);
    QCOMPARE(settings.bFrames, 0);
    QCOMPARE(settings.keyintMax, 60);
    QVERIFY(!settings.annexB);
    QVERIFY(!settings.repeatHeaders);
    QCOMPARE(settings.threads, 1);
    // Once more over the cap: 600 at its target, the peak in the same proportion.
    const AirCircleEncoder::VideoSettings again = AirCircleEncoder::videoSettings(retryVideoKbps);
    QVERIFY(again.open);
    QCOMPARE(again.bitrateKbps, 600);
    QCOMPARE(again.maxBitrateKbps, 720);
    QCOMPARE(again.profileIdc, 77);
}

void TestAirCircleEncoder::aCircleIsH264AndAacInMp4ThePlayersRead()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("circle_0a1b2c3d.mp4"));
    const AirCircleEncoder::Video video = codedScene(90);
    QCOMPARE(static_cast<int>(video.samples.size()), 90);
    QCOMPARE(video.lengthMs(), 3000);
    QVERIFY(video.keys.front());
    // A picture that needs no other every two seconds: 0 and 60.
    QCOMPARE(std::count(video.keys.begin(), video.keys.end(), true), 2L);
    QCOMPARE(AirCircleEncoder::write(video, tone(48000, 144000), 48000, path),
             AirCircleEncoder::Outcome::Written);
    QVERIFY(!QFile::exists(path + QStringLiteral(".part")));
    // With KHANDAQ_CIRCLE_SAMPLE naming a file, a copy for the readers outside the test (ffprobe).
    const QString sample = qEnvironmentVariable("KHANDAQ_CIRCLE_SAMPLE");
    if (!sample.isEmpty()) {
        QFile::remove(sample);
        QVERIFY(QFile::copy(path, sample));
    }

    // The index first, then the data; nothing else at the top, no metadata anywhere.
    const QByteArray bytes = bytesOf(path);
    QVERIFY(bytes.size() <= capBytes);
    QCOMPARE(topBoxes(bytes), (QStringList{QStringLiteral("ftyp"), QStringLiteral("moov"),
                                           QStringLiteral("mdat")}));
    // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 8): clean as it is written; the cleaning before it goes keeps it.
    QVERIFY(Air::MediaClean::isClean(bytes));
    QVERIFY(Air::MediaClean::cleanFile(path));
    QCOMPARE(bytesOf(path), bytes);
    QCOMPARE(bytes.mid(8, 4), QByteArray("isom"));
    const QByteArray moov = boxBody(bytes, "moov");
    QVERIFY(!moov.contains("udta"));
    QVERIFY(!moov.contains("meta"));
    QVERIFY(!moov.contains("\xa9" "too"));
    // mvhd: version 0, no creation or modification time.
    const QByteArray mvhd = boxBody(moov, "mvhd");
    QCOMPARE(u32At(mvhd, 4), 0u);
    QCOMPARE(u32At(mvhd, 8), 0u);
    // avc1 with its avcC: Main (77) at level 3.1 (31), lengths of 4 bytes; 480 by 480.
    const QByteArray avcC = boxBody(moov, "avcC");
    QVERIFY(avcC.size() > 7);
    QCOMPARE(static_cast<int>(static_cast<uint8_t>(avcC[1])), 77);
    QCOMPARE(static_cast<int>(static_cast<uint8_t>(avcC[3])), 31);
    QCOMPARE(static_cast<int>(static_cast<uint8_t>(avcC[4])) & 3, 3);
    QVERIFY(moov.contains("mp4a"));
    QVERIFY(moov.contains("esds"));

    // The app's own player: the pictures, square, 480, 30 a second, three seconds, upright and
    // not mirrored (the blue half on the left).
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(path, QSize(480, 480)));
    QCOMPARE(reader.shape(), QSize(480, 480));
    QCOMPARE(qRound(reader.frameRate()), 30);
    QVERIFY2(qAbs(reader.lengthMs() - 3000) < 100, qPrintable(QString::number(reader.lengthMs())));
    int pictures = 0;
    qint64 last = -1;
    QImage first;
    while (true) {
        QImage picture;
        qint64 ms = 0;
        bool ended = false;
        if (!reader.next(&picture, &ms, &ended)) {
            QVERIFY(ended);
            break;
        }
        if (first.isNull()) {
            first = picture;
        }
        QVERIFY(ms > last);
        last = ms;
        ++pictures;
    }
    QCOMPARE(pictures, 90);
    QVERIFY(qAbs(last - 2967) <= 34);
    const QColor left = first.pixelColor(60, 300);
    const QColor right = first.pixelColor(420, 300);
    QVERIFY2(left.blue() > left.red() && right.red() > right.blue(),
             qPrintable(left.name() + QLatin1Char(' ') + right.name()));
    // Its first picture as an entry shows it.
    const AirVideoFrame::Picture entry = AirVideoFrame::firstPicture(path, QSize(240, 240));
    QCOMPARE(entry.shape, QSize(480, 480));

    // The app's own reader of the sound: AAC of one channel at 48 kHz, three seconds of the tone.
    AirVoiceDecoder::Pcm pcm;
    QVERIFY(AirVoiceDecoder::decode(path, &pcm));
    QCOMPARE(pcm.sampleRate, 48000);
    QVERIFY2(qAbs(pcm.lengthMs() - 3000) < 100, qPrintable(QString::number(pcm.lengthMs())));
    QVERIFY(rms(pcm.samples) > 9000);
    QVERIFY(qAbs(Air::videoLengthMs(path) - 3000) < 100);

    // Apple's readers, those of the iPhone: the sound with its edit list, and the whole file.
    const QString apple = appleSays(path);
    if (!apple.isEmpty()) {
        QVERIFY2(apple.contains(QRegularExpression(QStringLiteral("1 ch,\\s+48000 Hz, aac "))),
                 qPrintable(apple));
        const QRegularExpressionMatch frames =
            QRegularExpression(QStringLiteral("audio (\\d+) valid frames \\+ (\\d+) priming"))
                .match(apple);
        QVERIFY2(frames.hasMatch(), qPrintable(apple));
        QCOMPARE(frames.captured(1).toInt(), 144000);
        // The encoder's priming, as the edit list says it: not Apple's guess of 2112, nor none.
        QCOMPARE(frames.captured(2).toInt(), 1024);
    }
    const int whole = appleTakesWhole(path, dir.filePath(QStringLiteral("passed.mov")));
    if (whole >= 0) {
        QCOMPARE(whole, 1);
    }
}

void TestAirCircleEncoder::itsTagSaysTheLengthAndTheSideOfTheFile()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("circle_00000001.mp4"));
    // 2.5 s of sound: the pictures last to the next 30th of a second.
    QCOMPARE(AirCircleEncoder::write(codedScene(75), tone(48000, 120000), 48000, path),
             AirCircleEncoder::Outcome::Written);
    const qint64 length = Air::videoLengthMs(path);
    QVERIFY2(qAbs(length - 2500) < 100, qPrintable(QString::number(length)));
    const QByteArray tag = writeTag(length, sidePx, QByteArray(randomBytes, '\x5a'));
    QCOMPARE(tag.size(), 32);
    QCOMPARE(tag.left(4), QByteArray("KQV\x01"));
    const Tag read = readTag(tag);
    QVERIFY(read.circle);
    QCOMPARE(read.durationMs, length);
    QCOMPARE(read.side, 480);
    // A circle by its id, name and size; the same file under an ordinary id stays a video.
    const qint64 size = QFileInfo(path).size();
    QVERIFY(kindOf(QStringLiteral("circle_00000001.mp4"), size, tag).isCircle());
    QVERIFY(!kindOf(QStringLiteral("circle_00000001.mp4"), size, QByteArray(32, '\x07')).isCircle());
    // What the BEGIN of a group file tells of it: the tag's length and side, exactly.
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, QSize(160, 160));
    QCOMPARE(first.shape, QSize(read.side, read.side));
}

void TestAirCircleEncoder::aMinuteAtThePeakStaysUnderTheCap()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("circle_0000ffff.mp4"));
    // A minute of noise: the bit rate at its peak all along, held by x264's buffer.
    const AirCircleEncoder::Video video = codedNoise(1800);
    QCOMPARE(static_cast<int>(video.samples.size()), 1800);
    QCOMPARE(AirCircleEncoder::write(video, tone(48000, 48000 * 60), 48000, path),
             AirCircleEncoder::Outcome::Written);
    const qint64 size = QFileInfo(path).size();
    QVERIFY2(size <= capBytes, qPrintable(QString::number(size)));
    QVERIFY2(size <= budgetBytes(maxMs, videoMaxKbps) + 200000, qPrintable(QString::number(size)));
    QCOMPARE(Air::videoLengthMs(path), maxMs);
    // With KHANDAQ_CIRCLE_SAMPLE_MINUTE naming a file, a copy for the players of the phones.
    const QString sample = qEnvironmentVariable("KHANDAQ_CIRCLE_SAMPLE_MINUTE");
    if (!sample.isEmpty()) {
        QFile::remove(sample);
        QVERIFY(QFile::copy(path, sample));
    }
}

void TestAirCircleEncoder::overTheCapItIsMadeOnceMoreAt600()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const AirCircleEncoder::Video video = codedNoise(120);
    const std::vector<int16_t> sound = tone(48000, 192000);
    const QString first = dir.filePath(QStringLiteral("circle_00000002.mp4"));
    QCOMPARE(AirCircleEncoder::write(video, sound, 48000, first), AirCircleEncoder::Outcome::Written);
    const qint64 full = QFileInfo(first).size();

    // A cap the first encode is over: the file is made again at 600 kbit/s, every picture kept.
    const QString again = dir.filePath(QStringLiteral("circle_00000003.mp4"));
    QCOMPARE(AirCircleEncoder::write(video, sound, 48000, again, full - 1),
             AirCircleEncoder::Outcome::Written);
    const qint64 lower = QFileInfo(again).size();
    QVERIFY2(lower < full * 3 / 4, qPrintable(QString::number(full) + QLatin1Char(' ')
                                              + QString::number(lower)));
    AirVideoFrame::Reader reader;
    QVERIFY(reader.open(again, QSize(480, 480)));
    int pictures = 0;
    QImage picture;
    qint64 ms = 0;
    bool ended = false;
    while (reader.next(&picture, &ms, &ended)) {
        ++pictures;
    }
    QCOMPARE(pictures, 120);

    AirCircleEncoder::Video recoded;
    QVERIFY(AirCircleEncoder::recode(video, retryVideoKbps, &recoded));
    QCOMPARE(recoded.samples.size(), video.samples.size());
    QVERIFY(recoded.keys.front());
}

void TestAirCircleEncoder::stillOverTheCapNothingIsWritten()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("circle_00000004.mp4"));
    QCOMPARE(AirCircleEncoder::write(codedNoise(60), tone(48000, 96000), 48000, path, 20000),
             AirCircleEncoder::Outcome::TooLarge);
    QVERIFY(!QFile::exists(path));
    QVERIFY(!QFile::exists(path + QStringLiteral(".part")));
}

void TestAirCircleEncoder::whatCannotBeWrittenLeavesNothing()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("circle_00000005.mp4"));
    const AirCircleEncoder::Video video = codedScene(30);
    QCOMPARE(AirCircleEncoder::write(AirCircleEncoder::Video(), tone(48000, 48000), 48000, path),
             AirCircleEncoder::Outcome::Failed);
    QCOMPARE(AirCircleEncoder::write(video, std::vector<int16_t>(), 48000, path),
             AirCircleEncoder::Outcome::Failed);
    QCOMPARE(AirCircleEncoder::write(video, tone(4000, 4000), 4000, path),
             AirCircleEncoder::Outcome::Failed);
    QVERIFY(!QFile::exists(path));
    QVERIFY(!QFile::exists(path + QStringLiteral(".part")));
    // A file of that name is there: it is not written over.
    {
        QFile taken(path);
        QVERIFY(taken.open(QIODevice::WriteOnly));
        taken.write("mine");
    }
    QCOMPARE(AirCircleEncoder::write(video, tone(48000, 48000), 48000, path),
             AirCircleEncoder::Outcome::Failed);
    QCOMPARE(bytesOf(path), QByteArray("mine"));
    // Nowhere to write.
    const QString nowhere = dir.filePath(QStringLiteral("no/such/folder/circle_00000006.mp4"));
    QCOMPARE(AirCircleEncoder::write(video, tone(48000, 48000), 48000, nowhere),
             AirCircleEncoder::Outcome::Failed);
    QVERIFY(!QFile::exists(nowhere + QStringLiteral(".part")));
    // A track adds nothing once finished, and takes no picture of a wrong stride.
    AirCircleEncoder::VideoTrack track;
    QVERIFY(track.isOpen());
    const Planes planes = scene(0);
    QVERIFY(!track.add(planes.y.data(), 100, planes.u.data(), chroma, planes.v.data(), chroma));
    QVERIFY(track.add(planes.y.data(), sidePx, planes.u.data(), chroma, planes.v.data(), chroma));
    QVERIFY(track.finish());
    QVERIFY(!track.add(planes.y.data(), sidePx, planes.u.data(), chroma, planes.v.data(), chroma));
    QCOMPARE(static_cast<int>(track.video().samples.size()), 1);
}

QTEST_GUILESS_MAIN(TestAirCircleEncoder)
#include "aircircleencoder_test.moc"
