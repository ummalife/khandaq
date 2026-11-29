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

#include "src/model/air/airvoiceseek.h"

#include <QtTest/QtTest>

#include <limits>

namespace Seek = Air::VoiceSeek;

class TestAirVoiceSeek : public QObject
{
    Q_OBJECT
private slots:
    void theTrackRunsFromTheStartEdgeInsideTheInset();
    void aPointOffTheTrackStandsAtItsEnd();
    void aWaveWithoutATrackHasNoShare();
    void theKnobStandsWhereItsSharePoints();
    void aShareIsATimeOfTheNote();
    void aTimeIsAShareOfTheNote();
    void theArrowsStepFiveSecondsWithinTheNote();
    void theArrowsFollowTheDirectionOfTheInterface();
};

void TestAirVoiceSeek::theTrackRunsFromTheStartEdgeInsideTheInset()
{
    // A wave 200 px wide with a track of 182 px between 9 px of each edge.
    QCOMPARE(Seek::shareAt(9, 200, 9, false), 0.0);
    QCOMPARE(Seek::shareAt(100, 200, 9, false), 0.5);
    QCOMPARE(Seek::shareAt(191, 200, 9, false), 1.0);
    QCOMPARE(Seek::shareAt(54.5, 200, 9, false), 0.25);
    // In Arabic the note starts at the right edge.
    QCOMPARE(Seek::shareAt(191, 200, 9, true), 0.0);
    QCOMPARE(Seek::shareAt(54.5, 200, 9, true), 0.75);
    QCOMPARE(Seek::shareAt(9, 200, 9, true), 1.0);
    // Without an inset the track is the wave.
    QCOMPARE(Seek::shareAt(50, 200, 0, false), 0.25);
}

void TestAirVoiceSeek::aPointOffTheTrackStandsAtItsEnd()
{
    QCOMPARE(Seek::shareAt(3, 200, 9, false), 0.0);
    QCOMPARE(Seek::shareAt(-40, 200, 9, false), 0.0);
    QCOMPARE(Seek::shareAt(197, 200, 9, false), 1.0);
    QCOMPARE(Seek::shareAt(400, 200, 9, false), 1.0);
    QCOMPARE(Seek::shareAt(400, 200, 9, true), 0.0);
    QCOMPARE(Seek::shareAt(-40, 200, 9, true), 1.0);
    QCOMPARE(Seek::shareAt(std::numeric_limits<double>::quiet_NaN(), 200, 9, false), 0.0);
}

void TestAirVoiceSeek::aWaveWithoutATrackHasNoShare()
{
    QCOMPARE(Seek::shareAt(10, 18, 9, false), 0.0);
    QCOMPARE(Seek::shareAt(10, 12, 9, true), 0.0);
    QCOMPARE(Seek::shareAt(10, 0, 0, false), 0.0);
    // Its knob stays at the start, whatever the share.
    QCOMPARE(Seek::knobX(0.5, 12, 9, false), 9.0);
    QCOMPARE(Seek::knobX(0.5, 12, 9, true), 3.0);
}

void TestAirVoiceSeek::theKnobStandsWhereItsSharePoints()
{
    QCOMPARE(Seek::knobX(0, 200, 9, false), 9.0);
    QCOMPARE(Seek::knobX(0.5, 200, 9, false), 100.0);
    QCOMPARE(Seek::knobX(1, 200, 9, false), 191.0);
    QCOMPARE(Seek::knobX(0, 200, 9, true), 191.0);
    QCOMPARE(Seek::knobX(0.25, 200, 9, true), 145.5);
    // Never past the ends of the track, and at its start for what is no share.
    QCOMPARE(Seek::knobX(-1, 200, 9, false), 9.0);
    QCOMPARE(Seek::knobX(7, 200, 9, false), 191.0);
    QCOMPARE(Seek::knobX(std::numeric_limits<double>::quiet_NaN(), 200, 9, true), 191.0);
    // The pointer finds the knob where it stands.
    for (const double share : {0.0, 0.1, 0.37, 0.5, 0.92, 1.0}) {
        for (const bool rightToLeft : {false, true}) {
            QCOMPARE(Seek::shareAt(Seek::knobX(share, 240, 9, rightToLeft), 240, 9, rightToLeft),
                     share);
        }
    }
}

void TestAirVoiceSeek::aShareIsATimeOfTheNote()
{
    QCOMPARE(Seek::positionAt(0.3, 40000), qint64{12000});
    QCOMPARE(Seek::positionAt(0, 40000), qint64{0});
    QCOMPARE(Seek::positionAt(1, 40000), qint64{40000});
    QCOMPARE(Seek::positionAt(0.5, 42501), qint64{21251});
    QCOMPARE(Seek::positionAt(1.5, 40000), qint64{40000});
    QCOMPARE(Seek::positionAt(-0.5, 40000), qint64{0});
    QCOMPARE(Seek::positionAt(std::numeric_limits<double>::quiet_NaN(), 40000), qint64{0});
    QCOMPARE(Seek::positionAt(std::numeric_limits<double>::infinity(), 40000), qint64{0});
    // A note whose length is not known has no time to go to.
    QCOMPARE(Seek::positionAt(0.5, -1), qint64{0});
    QCOMPARE(Seek::positionAt(0.5, 0), qint64{0});
}

void TestAirVoiceSeek::aTimeIsAShareOfTheNote()
{
    QCOMPARE(Seek::shareOf(10000, 40000), 0.25);
    QCOMPARE(Seek::shareOf(0, 40000), 0.0);
    QCOMPARE(Seek::shareOf(40000, 40000), 1.0);
    QCOMPARE(Seek::shareOf(50000, 40000), 1.0);
    QCOMPARE(Seek::shareOf(-10, 40000), 0.0);
    QCOMPARE(Seek::shareOf(10000, -1), 0.0);
    QCOMPARE(Seek::shareOf(-10000, -1), 0.0);
    QCOMPARE(Seek::shareOf(10000, 0), 0.0);
    QCOMPARE(Seek::positionAt(Seek::shareOf(12345, 40000), 40000), qint64{12345});
}

void TestAirVoiceSeek::theArrowsStepFiveSecondsWithinTheNote()
{
    QCOMPARE(Seek::stepMs, qint64{5000});
    QCOMPARE(Seek::stepped(12000, 1, 40000), qint64{17000});
    QCOMPARE(Seek::stepped(12000, -1, 40000), qint64{7000});
    QCOMPARE(Seek::stepped(12000, 2, 40000), qint64{22000});
    QCOMPARE(Seek::stepped(37000, 1, 40000), qint64{40000});
    QCOMPARE(Seek::stepped(3000, -1, 40000), qint64{0});
    QCOMPARE(Seek::stepped(40000, 1, 40000), qint64{40000});
    QCOMPARE(Seek::stepped(0, -1, 40000), qint64{0});
    QCOMPARE(Seek::stepped(12000, 1, -1), qint64{0});
    QCOMPARE(Seek::stepped(12000, -1, 0), qint64{0});
}

void TestAirVoiceSeek::theArrowsFollowTheDirectionOfTheInterface()
{
    QCOMPARE(Seek::arrowSteps(Qt::Key_Right, false), 1);
    QCOMPARE(Seek::arrowSteps(Qt::Key_Left, false), -1);
    QCOMPARE(Seek::arrowSteps(Qt::Key_Left, true), 1);
    QCOMPARE(Seek::arrowSteps(Qt::Key_Right, true), -1);
    QCOMPARE(Seek::arrowSteps(Qt::Key_Up, false), 0);
    QCOMPARE(Seek::arrowSteps(Qt::Key_Down, true), 0);
    QCOMPARE(Seek::arrowSteps(Qt::Key_Space, false), 0);
}

QTEST_GUILESS_MAIN(TestAirVoiceSeek)
#include "airvoiceseek_test.moc"
