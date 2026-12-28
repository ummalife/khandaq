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
// KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the size of Camera quality, HD or Full
// HD, as on the phones; no frame is fitted into 1280x720 any more (the ladder's, CallVideoLadder).

#include "src/video/callvideomode.h"

#include <QtTest/QtTest>

namespace {
using Air::CameraQuality::Choice;

/** The modes of a laptop's camera, as avfoundation lists them: 1080p first. */
QVector<VideoMode> laptopCamera()
{
    return {VideoMode(1920, 1080, 0, 0, 30.0f), VideoMode(1920, 1080, 0, 0, 15.0f),
            VideoMode(1280, 720, 0, 0, 30.0f),  VideoMode(1280, 720, 0, 0, 15.0f),
            VideoMode(640, 480, 0, 0, 60.0f),   VideoMode(640, 480, 0, 0, 30.0f),
            VideoMode(320, 240, 0, 0, 30.0f)};
}

/** The laptop's camera without the modes of height. */
QVector<VideoMode> laptopCameraWithout(int height)
{
    QVector<VideoMode> modes;
    for (const VideoMode& mode : laptopCamera()) {
        if (mode.height != height) {
            modes.append(mode);
        }
    }
    return modes;
}

QString shown(const VideoMode& mode)
{
    const double fps = static_cast<double>(mode.FPS);
    return QStringLiteral("%1x%2 at %3").arg(mode.width).arg(mode.height).arg(fps);
}

QString opens(const QVector<VideoMode>& modes, Choice quality)
{
    return shown(CallVideoMode::preferred(modes, quality));
}
} // namespace

class TestCallVideoMode : public QObject
{
    Q_OBJECT
private slots:
    void inHdACameraOpensAt720pAt30();
    void inFullHdAt1080pAt30();
    void withoutThatSizeTheNextOfItsQuality();
    void eachSizeAtTheRateNearest30Of24To60();
    void elseTheLargestWithinTheBoxOfTheQuality();
    void elseTheSmallestThereIs();
    void noModesLeaveItToTheDevice();
    void theIndexIsThatOfTheMode();
    void fullHdIsOnOfferWhereTheCameraOpensAt1080Lines();
    void theBoxesOfTheQualities();
};

void TestCallVideoMode::inHdACameraOpensAt720pAt30()
{
    // Not 1080p, the first the device lists, nor 640x480, which a call opened at before.
    QCOMPARE(opens(laptopCamera(), Choice::Hd), shown(VideoMode(1280, 720, 0, 0, 30.0f)));
}

void TestCallVideoMode::inFullHdAt1080pAt30()
{
    QCOMPARE(opens(laptopCamera(), Choice::FullHd), shown(VideoMode(1920, 1080, 0, 0, 30.0f)));
}

void TestCallVideoMode::withoutThatSizeTheNextOfItsQuality()
{
    QCOMPARE(opens(laptopCameraWithout(720), Choice::Hd), shown(VideoMode(640, 480, 0, 0, 30.0f)));
    QCOMPARE(opens(laptopCameraWithout(1080), Choice::FullHd),
             shown(VideoMode(1280, 720, 0, 0, 30.0f)));
    QCOMPARE(opens(laptopCameraWithout(1080).mid(2), Choice::FullHd),
             shown(VideoMode(640, 480, 0, 0, 30.0f)));
}

void TestCallVideoMode::eachSizeAtTheRateNearest30Of24To60()
{
    // 1080p at 15 fps is too slow for a call: Full HD opens at 720p.
    const QVector<VideoMode> slow{VideoMode(1920, 1080, 0, 0, 15.0f),
                                  VideoMode(1280, 720, 0, 0, 30.0f)};
    QCOMPARE(opens(slow, Choice::FullHd), shown(VideoMode(1280, 720, 0, 0, 30.0f)));
    // A camera of 25 and 50 fps opens at 25; one of 60 fps only, at 60.
    const QVector<VideoMode> pal{VideoMode(1920, 1080, 0, 0, 50.0f),
                                 VideoMode(1920, 1080, 0, 0, 25.0f),
                                 VideoMode(1920, 1080, 0, 0, 120.0f)};
    QCOMPARE(opens(pal, Choice::FullHd), shown(VideoMode(1920, 1080, 0, 0, 25.0f)));
    const QVector<VideoMode> fast{VideoMode(1280, 720, 0, 0, 60.0f)};
    QCOMPARE(opens(fast, Choice::Hd), shown(VideoMode(1280, 720, 0, 0, 60.0f)));
}

void TestCallVideoMode::elseTheLargestWithinTheBoxOfTheQuality()
{
    // 1440p goes over either box, 720p is too slow; of the rest the largest within the box.
    const QVector<VideoMode> modes{VideoMode(2560, 1440, 0, 0, 30.0f),
                                   VideoMode(1280, 720, 0, 0, 10.0f),
                                   VideoMode(1600, 900, 0, 0, 25.0f),
                                   VideoMode(800, 600, 0, 0, 24.0f),
                                   VideoMode(800, 600, 0, 0, 29.97f),
                                   VideoMode(352, 288, 0, 0, 30.0f),
                                   VideoMode(1024, 576, 0, 0, 120.0f)};
    QCOMPARE(opens(modes, Choice::FullHd), shown(VideoMode(1600, 900, 0, 0, 25.0f)));
    // Of 800x600 the rate nearest 30.
    QCOMPARE(opens(modes, Choice::Hd), shown(VideoMode(800, 600, 0, 0, 29.97f)));
}

void TestCallVideoMode::elseTheSmallestThereIs()
{
    // Nothing fits: the smallest, which the ladder takes down to the lines of the quality.
    const QVector<VideoMode> modes{VideoMode(3840, 2160, 0, 0, 30.0f),
                                   VideoMode(2560, 1440, 0, 0, 30.0f)};
    QCOMPARE(opens(modes, Choice::Hd), shown(VideoMode(2560, 1440, 0, 0, 30.0f)));
    QCOMPARE(opens(modes, Choice::FullHd), shown(VideoMode(2560, 1440, 0, 0, 30.0f)));
}

void TestCallVideoMode::noModesLeaveItToTheDevice()
{
    for (const Choice quality : {Choice::Hd, Choice::FullHd}) {
        const VideoMode none = CallVideoMode::preferred(QVector<VideoMode>(), quality);
        QCOMPARE(none.width, 0);
        QCOMPARE(none.height, 0);
        QCOMPARE(CallVideoMode::preferredIndex(QVector<VideoMode>(), quality), -1);
    }
}

void TestCallVideoMode::theIndexIsThatOfTheMode()
{
    QCOMPARE(CallVideoMode::preferredIndex(laptopCamera(), Choice::Hd), 2);
    QCOMPARE(CallVideoMode::preferredIndex(laptopCamera(), Choice::FullHd), 0);
    QCOMPARE(CallVideoMode::preferredIndex(laptopCameraWithout(720), Choice::Hd), 3);
}

void TestCallVideoMode::fullHdIsOnOfferWhereTheCameraOpensAt1080Lines()
{
    QVERIFY(CallVideoMode::givesFullHd(laptopCamera()));
    QVERIFY(CallVideoMode::givesFullHd({VideoMode(1920, 1080, 0, 0, 60.0f)}));
    // 4:3 at 1080 lines is Full HD too.
    QVERIFY(CallVideoMode::givesFullHd({VideoMode(1440, 1080, 0, 0, 30.0f)}));
    QVERIFY(!CallVideoMode::givesFullHd(laptopCameraWithout(1080)));
    QVERIFY(!CallVideoMode::givesFullHd({VideoMode(1920, 1080, 0, 0, 15.0f),
                                         VideoMode(1280, 720, 0, 0, 30.0f)}));
    QVERIFY(!CallVideoMode::givesFullHd(QVector<VideoMode>()));
}

void TestCallVideoMode::theBoxesOfTheQualities()
{
    QCOMPARE(CallVideoMode::box(Choice::Hd), QSize(1280, 720));
    QCOMPARE(CallVideoMode::box(Choice::FullHd), QSize(1920, 1080));
}

QTEST_GUILESS_MAIN(TestCallVideoMode)
#include "callvideomode_test.moc"
