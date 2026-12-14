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
 */
class TestAirCameraShot : public QObject
{
    Q_OBJECT

private slots:
    void aVideoFitsTheBoxInItsOwnProportions();
    void aVideoIsCodedAsACirclesPicturesAre();
    void theTimeSaysWhatIsLeftOfTenMinutes();
    void aVideoOfTheCameraIsAnMp4OfItsSize();
};

void TestAirCameraShot::aVideoFitsTheBoxInItsOwnProportions()
{
    using Air::CameraShot::videoSize;
    // A camera of 720p as it is; a larger one made smaller to the box, in its proportions.
    QCOMPARE(videoSize(QSize(1280, 720)), QSize(1280, 720));
    QCOMPARE(videoSize(QSize(1920, 1080)), QSize(1280, 720));
    QCOMPARE(videoSize(QSize(3840, 2160)), QSize(1280, 720));
    // 4:3: its height reaches the box first.
    QCOMPARE(videoSize(QSize(1600, 1200)), QSize(960, 720));
    // Never larger than the camera's; odd sides down to even ones.
    QCOMPARE(videoSize(QSize(640, 480)), QSize(640, 480));
    QCOMPARE(videoSize(QSize(641, 481)), QSize(640, 480));
    QCOMPARE(videoSize(QSize(1281, 721)), QSize(1278, 720));
    // A camera taller than wide: the box turned.
    QCOMPARE(videoSize(QSize(720, 1280)), QSize(720, 1280));
    QCOMPARE(videoSize(QSize(1080, 1920)), QSize(720, 1280));
    // A square in the short side.
    QCOMPARE(videoSize(QSize(1080, 1080)), QSize(720, 720));
    // No picture, no size.
    QVERIFY(!videoSize(QSize(1, 1)).isValid());
    QVERIFY(!videoSize(QSize()).isValid());
}

void TestAirCameraShot::aVideoIsCodedAsACirclesPicturesAre()
{
    const AirCircleEncoder::Format format = Air::CameraShot::videoFormat(QSize(1920, 1080));
    QCOMPARE(format.width, 1280);
    QCOMPARE(format.height, 720);
    QCOMPARE(format.kbps, Air::CameraShot::videoKbps);
    QCOMPARE(format.maxKbps, Air::CameraShot::videoMaxKbps);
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
    // A circle's stays as it was: 480 by 480.
    const AirCircleEncoder::VideoSettings circle = AirCircleEncoder::videoSettings(Air::VideoMessage::videoKbps);
    QCOMPARE(circle.width, 480);
    QCOMPARE(circle.height, 480);
    QCOMPARE(circle.maxBitrateKbps, Air::VideoMessage::videoMaxKbps);
    // Ten minutes at the peak, and the sound, stay under the 200 MiB every receiver takes.
    const qint64 tenMinutes = (Air::CameraShot::videoMaxKbps + Air::VideoMessage::audioKbps) * qint64{1000} / 8
                              * (Air::CameraShot::maxVideoMs / 1000);
    QVERIFY2(tenMinutes < 200 * 1024 * 1024, qPrintable(QString::number(tenMinutes)));
    // An odd side or no rate: x264 is not opened.
    AirCircleEncoder::Format odd = format;
    odd.width = 1279;
    QVERIFY(!AirCircleEncoder::videoSettings(odd).open);
}

void TestAirCameraShot::theTimeSaysWhatIsLeftOfTenMinutes()
{
    QCOMPARE(Air::CameraShot::maxVideoMs, qint64{600000});
    QCOMPARE(Air::CameraShot::timeText(0), QStringLiteral("0:00 / 10:00"));
    QCOMPARE(Air::CameraShot::timeText(5400), QStringLiteral("0:05 / 10:00"));
    QCOMPARE(Air::CameraShot::timeText(61000), QStringLiteral("1:01 / 10:00"));
    QCOMPARE(Air::CameraShot::timeText(700000), QStringLiteral("10:00 / 10:00"));
}

void TestAirCameraShot::aVideoOfTheCameraIsAnMp4OfItsSize()
{
    const AirCircleEncoder::Format format = Air::CameraShot::videoFormat(QSize(1600, 1200));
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

QTEST_GUILESS_MAIN(TestAirCameraShot)
#include "aircamerashot_test.moc"
