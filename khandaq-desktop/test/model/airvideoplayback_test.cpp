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

#include "src/model/air/airvideoplayback.h"

#include <QtTest/QtTest>

#include <cstdint>
#include <limits>
#include <vector>

namespace Play = Air::VideoPlayback;

/**
 * KHANDAQ (MED-04, 10.12.2026): the rules of the desktop's video viewer, as the phones' bars have
 * them (MediaSeek on Android and iOS): a start, the bar let go, the volume, and the keys.
 */
class TestAirVideoPlayback : public QObject
{
    Q_OBJECT
private slots:
    void aPlaceNearTheEndCountsAsPlayedOut();
    void aStartGoesOnFromThePlaceOrFromTheBeginning();
    void theBarLetGoPlaysOnlyWhatPlayedAndStopped();
    void theVolumeStepsWithinItsRange();
    void theGainIsTheSquareOfTheVolumeAndNothingMuted();
    void theGainScalesTheSamplesAndKeepsThemWhole();
    void theKeysOfTheViewer();
    void theArrowsFollowTheDirectionOfTheInterface();
    void aKeyWithAModifierIsLeftAlone();
};

void TestAirVideoPlayback::aPlaceNearTheEndCountsAsPlayedOut()
{
    QVERIFY(Play::atEnd(10000, 10000));
    QVERIFY(Play::atEnd(9600, 10000));
    QVERIFY(!Play::atEnd(9599, 10000));
    QVERIFY(Play::atEnd(12000, 10000));
    // At the start, or with no length known, nothing is played out.
    QVERIFY(!Play::atEnd(0, 10000));
    QVERIFY(!Play::atEnd(9800, -1));
    QVERIFY(!Play::atEnd(9800, 0));
}

void TestAirVideoPlayback::aStartGoesOnFromThePlaceOrFromTheBeginning()
{
    QCOMPARE(Play::startAt(4200, 10000), qint64{4200});
    QCOMPARE(Play::startAt(0, 10000), qint64{0});
    QCOMPARE(Play::startAt(-5, 10000), qint64{0});
    // Played out: from the beginning, so Play after the end shows the video again.
    QCOMPARE(Play::startAt(10000, 10000), qint64{0});
    QCOMPARE(Play::startAt(9700, 10000), qint64{0});
    QCOMPARE(Play::startAt(9599, 10000), qint64{9599});
    // A length not known yet keeps the place.
    QCOMPARE(Play::startAt(42000, -1), qint64{42000});
}

void TestAirVideoPlayback::theBarLetGoPlaysOnlyWhatPlayedAndStopped()
{
    // It played as the bar was taken and came to its end meanwhile: it plays on from the bar.
    QVERIFY(Play::resumes(true, false));
    // It plays on by itself.
    QVERIFY(!Play::resumes(true, true));
    // A paused video stays paused where the bar was let go.
    QVERIFY(!Play::resumes(false, false));
    QVERIFY(!Play::resumes(false, true));
}

void TestAirVideoPlayback::theVolumeStepsWithinItsRange()
{
    QCOMPARE(Play::volumeStepped(50, 1), 60);
    QCOMPARE(Play::volumeStepped(50, -1), 40);
    QCOMPARE(Play::volumeStepped(95, 1), 100);
    QCOMPARE(Play::volumeStepped(100, 3), 100);
    QCOMPARE(Play::volumeStepped(5, -1), 0);
    QCOMPARE(Play::volumeStepped(0, -2), 0);
    QCOMPARE(Play::volumeStepped(250, 0), 100);
    QCOMPARE(Play::volumeStepped(-40, 1), 10);
}

void TestAirVideoPlayback::theGainIsTheSquareOfTheVolumeAndNothingMuted()
{
    QCOMPARE(Play::gainOf(100, false), 1.0);
    QCOMPARE(Play::gainOf(50, false), 0.25);
    QCOMPARE(Play::gainOf(10, false), 0.01);
    QCOMPARE(Play::gainOf(0, false), 0.0);
    QCOMPARE(Play::gainOf(100, true), 0.0);
    QCOMPARE(Play::gainOf(160, false), 1.0);
    QCOMPARE(Play::gainOf(-20, false), 0.0);
}

void TestAirVideoPlayback::theGainScalesTheSamplesAndKeepsThemWhole()
{
    const std::vector<int16_t> source = {0, 1000, -1000, std::numeric_limits<int16_t>::max(),
                                         std::numeric_limits<int16_t>::min(), 3};
    std::vector<int16_t> samples = source;
    Play::applyGain(samples.data(), samples.size(), 1.0);
    QVERIFY(samples == source);

    Play::applyGain(samples.data(), samples.size(), 0.25);
    const std::vector<int16_t> quarter = {0, 250, -250, 8192, -8192, 1};
    QVERIFY(samples == quarter);

    samples = source;
    Play::applyGain(samples.data(), samples.size(), 0.0);
    QVERIFY(samples == std::vector<int16_t>(source.size(), 0));

    // Never louder than the file, and nothing out of a gain that is no number.
    samples = source;
    Play::applyGain(samples.data(), samples.size(), 2.0);
    QVERIFY(samples == source);
    Play::applyGain(samples.data(), samples.size(), std::numeric_limits<double>::quiet_NaN());
    QVERIFY(samples == source);
    Play::applyGain(nullptr, 4, 0.5);
}

void TestAirVideoPlayback::theKeysOfTheViewer()
{
    QCOMPARE(Play::keyOf(Qt::Key_Escape, Qt::NoModifier, false), Play::Key::Close);
    QCOMPARE(Play::keyOf(Qt::Key_Space, Qt::NoModifier, false), Play::Key::PlayPause);
    QCOMPARE(Play::keyOf(Qt::Key_MediaTogglePlayPause, Qt::NoModifier, false),
             Play::Key::PlayPause);
    QCOMPARE(Play::keyOf(Qt::Key_MediaPlay, Qt::NoModifier, false), Play::Key::PlayPause);
    QCOMPARE(Play::keyOf(Qt::Key_MediaPause, Qt::NoModifier, false), Play::Key::PlayPause);
    QCOMPARE(Play::keyOf(Qt::Key_Right, Qt::NoModifier, false), Play::Key::Later);
    QCOMPARE(Play::keyOf(Qt::Key_Left, Qt::NoModifier, false), Play::Key::Earlier);
    QCOMPARE(Play::keyOf(Qt::Key_Up, Qt::NoModifier, false), Play::Key::Louder);
    QCOMPARE(Play::keyOf(Qt::Key_Down, Qt::NoModifier, false), Play::Key::Quieter);
    QCOMPARE(Play::keyOf(Qt::Key_M, Qt::NoModifier, false), Play::Key::Mute);
    QCOMPARE(Play::keyOf(Qt::Key_PageUp, Qt::NoModifier, false), Play::Key::PreviousItem);
    QCOMPARE(Play::keyOf(Qt::Key_PageDown, Qt::NoModifier, false), Play::Key::NextItem);
    QCOMPARE(Play::keyOf(Qt::Key_A, Qt::NoModifier, false), Play::Key::None);
    QCOMPARE(Play::keyOf(Qt::Key_Return, Qt::NoModifier, false), Play::Key::None);
    // The arrows of the keypad are arrows.
    QCOMPARE(Play::keyOf(Qt::Key_Right, Qt::KeypadModifier, false), Play::Key::Later);
}

void TestAirVideoPlayback::theArrowsFollowTheDirectionOfTheInterface()
{
    // In Arabic the bar runs from the right: Left moves the video on, as a slider does there.
    QCOMPARE(Play::keyOf(Qt::Key_Left, Qt::NoModifier, true), Play::Key::Later);
    QCOMPARE(Play::keyOf(Qt::Key_Right, Qt::NoModifier, true), Play::Key::Earlier);
    // Up is louder in either direction.
    QCOMPARE(Play::keyOf(Qt::Key_Up, Qt::NoModifier, true), Play::Key::Louder);
}

void TestAirVideoPlayback::aKeyWithAModifierIsLeftAlone()
{
    QCOMPARE(Play::keyOf(Qt::Key_Left, Qt::ControlModifier, false), Play::Key::None);
    QCOMPARE(Play::keyOf(Qt::Key_Space, Qt::ShiftModifier, false), Play::Key::None);
    QCOMPARE(Play::keyOf(Qt::Key_M, Qt::MetaModifier, false), Play::Key::None);
    QCOMPARE(Play::keyOf(Qt::Key_Escape, Qt::AltModifier, false), Play::Key::None);
}

QTEST_GUILESS_MAIN(TestAirVideoPlayback)
#include "airvideoplayback_test.moc"
