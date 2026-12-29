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

#include "src/model/air/aircamerashot.h"

#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideoframe.h"

#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <vector>

/**
 * KHANDAQ (parity MED-07, docs/MESSAGE-MENU.md section 4.3): the size, the rate and the length of a
 * video of the camera of the attach menu, and its pictures coded by the circle's encoder at a size of
 * their own, into an MP4 of that size.
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): in the Camera quality of Settings >
 * Calls, HD or Full HD.
 */
namespace {
using Air::CameraQuality::Choice;

/** pictures pictures that move, coded in format: what the track hands over. */
AirCircleEncoder::Video coded(const AirCircleEncoder::Format& format, int pictures)
{
    AirCircleEncoder::VideoTrack track(format);
    if (!track.isOpen()) {
        return AirCircleEncoder::Video();
    }
    const int width = format.width;
    const int height = format.height;
    std::vector<uint8_t> y(static_cast<size_t>(width * height));
    std::vector<uint8_t> u(static_cast<size_t>(width / 2 * height / 2), 90);
    std::vector<uint8_t> v(static_cast<size_t>(width / 2 * height / 2), 160);
    for (int picture = 0; picture < pictures; ++picture) {
        for (int row = 0; row < height; ++row) {
            for (int column = 0; column < width; ++column) {
                y[static_cast<size_t>(row * width + column)] =
                    static_cast<uint8_t>((column + row + picture * 8) & 0xFF);
            }
        }
        if (!track.add(y.data(), width, u.data(), width / 2, v.data(), width / 2)) {
            return AirCircleEncoder::Video();
        }
    }
    return track.finish() ? track.take() : AirCircleEncoder::Video();
}
} // namespace

class TestAirCameraShot : public QObject
{
    Q_OBJECT

private slots:
    void aVideoFitsTheBoxOfItsQualityInItsOwnProportions();
    void aVideoIsCodedAsACirclesPicturesAre();
    void fullHdIsCodedAtLevel4OnFourThreads();
    void theTimeSaysWhatIsLeftOfTheLimit();
    void aVideoStaysOneEveryGroupTakes();
    void aVideoOfTheCameraIsAnMp4OfItsSize();
    void aVideoOfFullHdIsAnMp4Of1080Lines();
};

void TestAirCameraShot::aVideoFitsTheBoxOfItsQualityInItsOwnProportions()
{
    using Air::CameraShot::videoSize;
    const Choice hd = Choice::Hd;
    // A camera of 720p as it is; a larger one made smaller to the box, in its proportions.
    QCOMPARE(videoSize(QSize(1280, 720), hd), QSize(1280, 720));
    QCOMPARE(videoSize(QSize(1920, 1080), hd), QSize(1280, 720));
    QCOMPARE(videoSize(QSize(3840, 2160), hd), QSize(1280, 720));
    // 4:3: its height reaches the box first.
    QCOMPARE(videoSize(QSize(1600, 1200), hd), QSize(960, 720));
    // Never larger than the camera's; odd sides down to even ones.
    QCOMPARE(videoSize(QSize(640, 480), hd), QSize(640, 480));
    QCOMPARE(videoSize(QSize(641, 481), hd), QSize(640, 480));
    QCOMPARE(videoSize(QSize(1281, 721), hd), QSize(1278, 720));
    // A camera taller than wide: the box turned.
    QCOMPARE(videoSize(QSize(720, 1280), hd), QSize(720, 1280));
    QCOMPARE(videoSize(QSize(1080, 1920), hd), QSize(720, 1280));
    // A square in the short side.
    QCOMPARE(videoSize(QSize(1080, 1080), hd), QSize(720, 720));
    // No picture, no size.
    QVERIFY(!videoSize(QSize(1, 1), hd).isValid());
    QVERIFY(!videoSize(QSize(), hd).isValid());
    // Full HD: the box of 1920 by 1080, turned as the camera is.
    const Choice fullHd = Choice::FullHd;
    QCOMPARE(videoSize(QSize(1920, 1080), fullHd), QSize(1920, 1080));
    QCOMPARE(videoSize(QSize(3840, 2160), fullHd), QSize(1920, 1080));
    QCOMPARE(videoSize(QSize(1600, 1200), fullHd), QSize(1440, 1080));
    QCOMPARE(videoSize(QSize(1080, 1920), fullHd), QSize(1080, 1920));
    QCOMPARE(videoSize(QSize(1440, 1440), fullHd), QSize(1080, 1080));
    // A camera of fewer lines: as in HD.
    QCOMPARE(videoSize(QSize(1280, 720), fullHd), QSize(1280, 720));
    QCOMPARE(videoSize(QSize(1280, 960), fullHd), QSize(960, 720));
}

void TestAirCameraShot::aVideoIsCodedAsACirclesPicturesAre()
{
    const AirCircleEncoder::Format format =
        Air::CameraShot::videoFormat(QSize(1920, 1080), Choice::Hd);
    QCOMPARE(format.width, 1280);
    QCOMPARE(format.height, 720);
    QCOMPARE(format.kbps, 2000);
    QCOMPARE(format.maxKbps, 2400);
    QCOMPARE(format.level, 31);
    QCOMPARE(format.threads, 1);
    const AirCircleEncoder::VideoSettings settings = AirCircleEncoder::videoSettings(format);
    QVERIFY(settings.open);
    QCOMPARE(settings.profileIdc, 77);
    QCOMPARE(settings.levelIdc, 31);
    QCOMPARE(settings.width, 1280);
    QCOMPARE(settings.height, 720);
    QCOMPARE(settings.fpsNum, 30);
    QCOMPARE(settings.bitrateKbps, 2000);
    QCOMPARE(settings.maxBitrateKbps, 2400);
    QCOMPARE(settings.bFrames, 0);
    QVERIFY(!settings.annexB);
    QCOMPARE(settings.threads, 1);
    // A circle's stays as it was: 480 by 480.
    const AirCircleEncoder::VideoSettings circle = AirCircleEncoder::videoSettings(Air::VideoMessage::videoKbps);
    QCOMPARE(circle.width, 480);
    QCOMPARE(circle.height, 480);
    QCOMPARE(circle.maxBitrateKbps, Air::VideoMessage::videoMaxKbps);
    QCOMPARE(circle.threads, 1);
    // An odd side or no rate: x264 is not opened.
    AirCircleEncoder::Format odd = format;
    odd.width = 1279;
    QVERIFY(!AirCircleEncoder::videoSettings(odd).open);
}

void TestAirCameraShot::fullHdIsCodedAtLevel4OnFourThreads()
{
    const AirCircleEncoder::Format format =
        Air::CameraShot::videoFormat(QSize(1920, 1080), Choice::FullHd);
    QCOMPARE(format.width, 1920);
    QCOMPARE(format.height, 1080);
    QCOMPARE(format.kbps, 4000);
    QCOMPARE(format.maxKbps, 4800);
    QCOMPARE(format.level, 40);
    QCOMPARE(format.threads, 4);
    const AirCircleEncoder::VideoSettings settings = AirCircleEncoder::videoSettings(format);
    QVERIFY(settings.open);
    QCOMPARE(settings.profileIdc, 77);
    QCOMPARE(settings.levelIdc, 40);
    QCOMPARE(settings.width, 1920);
    QCOMPARE(settings.height, 1080);
    QCOMPARE(settings.fpsNum, 30);
    QCOMPARE(settings.bitrateKbps, 4000);
    QCOMPARE(settings.maxBitrateKbps, 4800);
    QCOMPARE(settings.bFrames, 0);
    QCOMPARE(settings.threads, 4);
    // Full HD chosen, a camera of 720 lines: a video of HD.
    const AirCircleEncoder::Format hd =
        Air::CameraShot::videoFormat(QSize(1280, 720), Choice::FullHd);
    QCOMPARE(hd.width, 1280);
    QCOMPARE(hd.height, 720);
    QCOMPARE(hd.kbps, 2000);
    QCOMPARE(hd.maxKbps, 2400);
    QCOMPARE(hd.level, 31);
    QCOMPARE(hd.threads, 1);
}

void TestAirCameraShot::theTimeSaysWhatIsLeftOfTheLimit()
{
    using Air::CameraShot::videoLimitMs;
    QCOMPARE(videoLimitMs(Choice::Hd, false), qint64{600000});
    QCOMPARE(videoLimitMs(Choice::Hd, true), qint64{600000});
    // Full HD: five minutes while the build sends no group file over 200 MiB, ten with that on.
    QCOMPARE(videoLimitMs(Choice::FullHd, false), qint64{300000});
    QCOMPARE(videoLimitMs(Choice::FullHd, true), qint64{600000});
    QCOMPARE(Air::CameraShot::timeText(0, 600000), QStringLiteral("0:00 / 10:00"));
    QCOMPARE(Air::CameraShot::timeText(5400, 600000), QStringLiteral("0:05 / 10:00"));
    QCOMPARE(Air::CameraShot::timeText(61000, 600000), QStringLiteral("1:01 / 10:00"));
    QCOMPARE(Air::CameraShot::timeText(700000, 600000), QStringLiteral("10:00 / 10:00"));
    QCOMPARE(Air::CameraShot::timeText(0, 300000), QStringLiteral("0:00 / 5:00"));
    QCOMPARE(Air::CameraShot::timeText(299999, 300000), QStringLiteral("4:59 / 5:00"));
    QCOMPARE(Air::CameraShot::timeText(400000, 300000), QStringLiteral("5:00 / 5:00"));
}

void TestAirCameraShot::aVideoStaysOneEveryGroupTakes()
{
    // Section 8.3: without the sending of group files over 200 MiB, the limit times a quarter more
    // than the rate of the quality stays under them; so does the limit at the peak, with the sound.
    for (const Choice quality : {Choice::Hd, Choice::FullHd}) {
        const AirCircleEncoder::Format format =
            Air::CameraShot::videoFormat(QSize(1920, 1080), quality);
        const qint64 seconds = Air::CameraShot::videoLimitMs(quality, false) / 1000;
        const qint64 bytes = seconds * format.kbps * 1000 / 8 * 5 / 4;
        QVERIFY2(bytes < Air::LargeFiles::v1GroupCapBytes, qPrintable(QString::number(bytes)));
        const qint64 peak =
            (format.maxKbps + Air::VideoMessage::audioKbps) * qint64{1000} / 8 * seconds;
        QVERIFY2(peak < Air::LargeFiles::v1GroupCapBytes, qPrintable(QString::number(peak)));
    }
    // Ten minutes of Full HD would not: hence the five.
    const AirCircleEncoder::Format fullHd =
        Air::CameraShot::videoFormat(QSize(1920, 1080), Choice::FullHd);
    QVERIFY(qint64{600} * fullHd.kbps * 1000 / 8 * 5 / 4 > Air::LargeFiles::v1GroupCapBytes);
}

void TestAirCameraShot::aVideoOfTheCameraIsAnMp4OfItsSize()
{
    const AirCircleEncoder::Format format =
        Air::CameraShot::videoFormat(QSize(1600, 1200), Choice::Hd);
    AirCircleEncoder::VideoTrack track(format);
    QVERIFY(track.isOpen());
    const int width = format.width;
    const int height = format.height;
    std::vector<uint8_t> y(static_cast<size_t>(width * height));
    std::vector<uint8_t> u(static_cast<size_t>(width / 2 * height / 2), 90);
    std::vector<uint8_t> v(static_cast<size_t>(width / 2 * height / 2), 160);
    // Two seconds of a picture that moves.
    for (int picture = 0; picture < 60; ++picture) {
        for (int row = 0; row < height; ++row) {
            for (int column = 0; column < width; ++column) {
                y[static_cast<size_t>(row * width + column)] = static_cast<uint8_t>((column + row + picture * 8) & 0xFF);
            }
        }
        QVERIFY(track.add(y.data(), width, u.data(), width / 2, v.data(), width / 2));
    }
    // Planes narrower than the track's size are refused.
    QVERIFY(!track.add(y.data(), width - 2, u.data(), width / 2, v.data(), width / 2));
    QVERIFY(track.finish());
    const AirCircleEncoder::Video video = track.take();
    QCOMPARE(video.width, 960);
    QCOMPARE(video.height, 720);
    QCOMPARE(static_cast<int>(video.samples.size()), 60);

    std::vector<int16_t> samples(48000 * 2);
    for (size_t i = 0; i < samples.size(); ++i) {
        samples[i] = static_cast<int16_t>(8000.0 * std::sin(2.0 * 3.14159265358979 * 440.0 * i / 48000));
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("video_0000abcd.mp4"));
    QCOMPARE(AirCircleEncoder::write(video, samples, 48000, path, std::numeric_limits<qint64>::max()),
             AirCircleEncoder::Outcome::Written);
    const qint64 length = Air::videoLengthMs(path);
    QVERIFY2(qAbs(length - 2000) < 100, qPrintable(QString::number(length)));
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, QSize(160, 160));
    QCOMPARE(first.shape, QSize(960, 720));
    // Coded again at a lower rate, a video keeps its size.
    AirCircleEncoder::Video again;
    QVERIFY(AirCircleEncoder::recode(video, 800, &again));
    QCOMPARE(again.width, 960);
    QCOMPARE(again.height, 720);
    QCOMPARE(again.samples.size(), video.samples.size());
}

void TestAirCameraShot::aVideoOfFullHdIsAnMp4Of1080Lines()
{
    const AirCircleEncoder::Video video =
        coded(Air::CameraShot::videoFormat(QSize(1920, 1080), Choice::FullHd), 30);
    QCOMPARE(video.width, 1920);
    QCOMPARE(video.height, 1080);
    QCOMPARE(static_cast<int>(video.samples.size()), 30);
    std::vector<int16_t> samples(48000);
    for (size_t i = 0; i < samples.size(); ++i) {
        samples[i] =
            static_cast<int16_t>(8000.0 * std::sin(2.0 * 3.14159265358979 * 440.0 * i / 48000));
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("video_0000abce.mp4"));
    QCOMPARE(AirCircleEncoder::write(video, samples, 48000, path,
                                     std::numeric_limits<qint64>::max()),
             AirCircleEncoder::Outcome::Written);
    const qint64 length = Air::videoLengthMs(path);
    QVERIFY2(qAbs(length - 1000) < 100, qPrintable(QString::number(length)));
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, QSize(160, 160));
    QCOMPARE(first.shape, QSize(1920, 1080));
}

QTEST_GUILESS_MAIN(TestAirCameraShot)
#include "aircamerashot_test.moc"
