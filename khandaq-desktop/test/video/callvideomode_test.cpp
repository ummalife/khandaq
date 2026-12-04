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

// KHANDAQ (calls video, 30.11.2026): the size of the camera in a call (CallVideoMode).

#include "src/video/callvideomode.h"

#include <QtTest/QtTest>

namespace {
/** The modes of a laptop's camera, as avfoundation lists them: 1080p first. */
QVector<VideoMode> laptopCamera()
{
    return {VideoMode(1920, 1080, 0, 0, 30.0f), VideoMode(1920, 1080, 0, 0, 15.0f),
            VideoMode(1280, 720, 0, 0, 30.0f),  VideoMode(1280, 720, 0, 0, 15.0f),
            VideoMode(640, 480, 0, 0, 60.0f),   VideoMode(640, 480, 0, 0, 30.0f),
            VideoMode(320, 240, 0, 0, 30.0f)};
}

QString shown(const VideoMode& mode)
{
    const double fps = static_cast<double>(mode.FPS);
    return QStringLiteral("%1x%2 at %3").arg(mode.width).arg(mode.height).arg(fps);
}
} // namespace

class TestCallVideoMode : public QObject
{
    Q_OBJECT
private slots:
    void aCameraOpensAt640x480At30();
    void elseAt720pAt30();
    void elseTheLargestWithin720pAt24OrMore();
    void elseTheSmallestThereIs();
    void theSettingsShowTheModeACallOpens();
    void noModesLeaveItToTheDevice();
    void aFrameGoesNoLargerThan720p_data();
    void aFrameGoesNoLargerThan720p();
};

void TestCallVideoMode::aCameraOpensAt640x480At30()
{
    // Not 1080p, the first the device lists, nor 640x480 at 60.
    const VideoMode mode = CallVideoMode::preferred(laptopCamera());
    QCOMPARE(shown(mode), shown(VideoMode(640, 480, 0, 0, 30.0f)));
}

void TestCallVideoMode::elseAt720pAt30()
{
    QVector<VideoMode> modes = laptopCamera();
    modes.remove(4, 2);
    QCOMPARE(shown(CallVideoMode::preferred(modes)), shown(VideoMode(1280, 720, 0, 0, 30.0f)));
}

void TestCallVideoMode::elseTheLargestWithin720pAt24OrMore()
{
    // 1080p goes over, 720p is too slow; of 800x600 the rate nearest 30.
    const QVector<VideoMode> modes{VideoMode(1920, 1080, 0, 0, 30.0f),
                                   VideoMode(1280, 720, 0, 0, 10.0f),
                                   VideoMode(800, 600, 0, 0, 24.0f),
                                   VideoMode(800, 600, 0, 0, 29.97f),
                                   VideoMode(352, 288, 0, 0, 30.0f),
                                   VideoMode(1024, 576, 0, 0, 120.0f)};
    QCOMPARE(shown(CallVideoMode::preferred(modes)), shown(VideoMode(800, 600, 0, 0, 29.97f)));
}

void TestCallVideoMode::elseTheSmallestThereIs()
{
    // Nothing fits: the smallest, which the frames are scaled down from.
    const QVector<VideoMode> modes{VideoMode(3840, 2160, 0, 0, 30.0f),
                                   VideoMode(1920, 1080, 0, 0, 30.0f)};
    QCOMPARE(shown(CallVideoMode::preferred(modes)), shown(VideoMode(1920, 1080, 0, 0, 30.0f)));
}

void TestCallVideoMode::noModesLeaveItToTheDevice()
{
    const VideoMode none = CallVideoMode::preferred(QVector<VideoMode>());
    QCOMPARE(none.width, 0);
    QCOMPARE(none.height, 0);
}

void TestCallVideoMode::aFrameGoesNoLargerThan720p_data()
{
    QTest::addColumn<QSize>("size");
    QTest::addColumn<QSize>("sent");
    QTest::newRow("1080p") << QSize(1920, 1080) << QSize(1280, 720);
    QTest::newRow("720p") << QSize(1280, 720) << QSize(1280, 720);
    QTest::newRow("4:3 at 1080") << QSize(1440, 1080) << QSize(960, 720);
    QTest::newRow("768p") << QSize(1366, 768) << QSize(1280, 718);
    QTest::newRow("4K") << QSize(4096, 2160) << QSize(1280, 674);
    QTest::newRow("portrait") << QSize(1080, 1920) << QSize(404, 720);
    QTest::newRow("VGA") << QSize(640, 480) << QSize(640, 480);
}

void TestCallVideoMode::aFrameGoesNoLargerThan720p()
{
    QFETCH(QSize, size);
    QFETCH(QSize, sent);
    QCOMPARE(CallVideoMode::capped(size), sent);
}

void TestCallVideoMode::theSettingsShowTheModeACallOpens()
{
    // KHANDAQ (calls, VI5 of docs/DESIGN-call-quality.md): with no mode saved, Settings > Calls shows
    // the mode a call opens, by its index in the list, and saves nothing: it picked the middle of the
    // list (1280x720 at 15 here) and saved it as the person's choice.
    QCOMPARE(CallVideoMode::preferredIndex(laptopCamera()), 5);
    QCOMPARE(shown(laptopCamera()[CallVideoMode::preferredIndex(laptopCamera())]),
             shown(CallVideoMode::preferred(laptopCamera())));
    QCOMPARE(CallVideoMode::preferredIndex({}), -1);
}

QTEST_GUILESS_MAIN(TestCallVideoMode)
#include "callvideomode_test.moc"
