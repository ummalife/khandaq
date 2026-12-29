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

// KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): the ladder of a call's picture. The
// rate toxav reports picks the short side of what is sent, 1080, 720 or 480, never above the
// camera's: below 1500 kbit/s 720, below 600 480. Down is at once; up is one rung at a time, only
// after the rate stayed at the rung's threshold and a fifth more for ten seconds, counted again
// after every step. A mean of more than 40 ms over the last 30 encodes takes one rung down for the
// rest of the call. The vectors are those of the phones (CallVideoLadderTest on Android).

#include "src/video/callvideoladder.h"

#include <QtTest/QtTest>

namespace {
constexpr int fullHd = 1080;

/** The rung after the rate kbps held from from for ten seconds and a millisecond. */
int climb(CallVideoLadder& ladder, qint64 from, qint64 kbps)
{
    ladder.shortSide(fullHd, kbps, from);
    return ladder.shortSide(fullHd, kbps, from + CallVideoLadder::upHoldMs + 1);
}
} // namespace

class TestCallVideoLadder : public QObject
{
    Q_OBJECT
private slots:
    void theRateAloneGivesTheRung();
    void theFirstFrameTakesTheRungOfTheRateAtOnce();
    void downIsAtOnceAndMayTakeTwoRungs();
    void upWaitsTenSecondsAtTheThresholdAndItsMargin();
    void aRateOverTheThresholdButUnderItsMarginNeverClimbs();
    void aDipUnderTheMarginStartsTheTenSecondsAgain();
    void upIsOneRungAtATimeAndEachStepStartsTheTenSecondsAgain();
    void aStepDownStartsTheTenSecondsAgain();
    void theCameraIsTheTop();
    void aCameraOfFewerLinesThanTheLadderGivesWayToALargerOneAtOnce();
    void slowEncodesTakeOneRungDownForTheRestOfTheCall();
    void aMeanOf40MsIsNotSlow();
    void theEncodesOfAnotherRungDoNotCount();
    void theRungsKeepTheProportionsOnSidesOf16();
};

void TestCallVideoLadder::theRateAloneGivesTheRung()
{
    QCOMPARE(CallVideoLadder::rungFor(0), 480);
    QCOMPARE(CallVideoLadder::rungFor(599), 480);
    QCOMPARE(CallVideoLadder::rungFor(600), 720);
    QCOMPARE(CallVideoLadder::rungFor(1499), 720);
    QCOMPARE(CallVideoLadder::rungFor(1500), 1080);
    QCOMPARE(CallVideoLadder::rungFor(4000), 1080);
    // A step up waits for the threshold and a fifth more.
    QCOMPARE(CallVideoLadder::upKbps(1080), qint64(1800));
    QCOMPARE(CallVideoLadder::upKbps(720), qint64(720));
}

void TestCallVideoLadder::theFirstFrameTakesTheRungOfTheRateAtOnce()
{
    QCOMPARE(CallVideoLadder().shortSide(fullHd, 600, 0), 720);
    QCOMPARE(CallVideoLadder().shortSide(fullHd, 2000, 0), 1080);
    QCOMPARE(CallVideoLadder().shortSide(fullHd, 300, 0), 480);
}

void TestCallVideoLadder::downIsAtOnceAndMayTakeTwoRungs()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 2000, 0), 1080);
    QCOMPARE(ladder.shortSide(fullHd, 1499, 1), 720);
    CallVideoLadder other;
    QCOMPARE(other.shortSide(fullHd, 2000, 0), 1080);
    QCOMPARE(other.shortSide(fullHd, 599, 1), 480);
}

void TestCallVideoLadder::upWaitsTenSecondsAtTheThresholdAndItsMargin()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 600, 0), 720);
    for (qint64 t = 1; t < 10001; t += 100) {
        QCOMPARE(ladder.shortSide(fullHd, 1800, t), 720);
    }
    // The rate came to 1800 at 1 ms: ten seconds later, not before.
    QCOMPARE(ladder.shortSide(fullHd, 1800, 10000), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1800, 10001), 1080);
}

void TestCallVideoLadder::aRateOverTheThresholdButUnderItsMarginNeverClimbs()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 600, 0), 720);
    for (qint64 t = 1; t <= 60000; t += 100) {
        QCOMPARE(ladder.shortSide(fullHd, 1799, t), 720);
    }
    CallVideoLadder low;
    QCOMPARE(low.shortSide(fullHd, 500, 0), 480);
    for (qint64 t = 1; t <= 60000; t += 100) {
        QCOMPARE(low.shortSide(fullHd, 719, t), 480);
    }
}

void TestCallVideoLadder::aDipUnderTheMarginStartsTheTenSecondsAgain()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 600, 0), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1800, 1), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1800, 6000), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1700, 6050), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1800, 6100), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1800, 12000), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1800, 16099), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1800, 16100), 1080);
}

void TestCallVideoLadder::upIsOneRungAtATimeAndEachStepStartsTheTenSecondsAgain()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 500, 0), 480);
    QCOMPARE(ladder.shortSide(fullHd, 3000, 1), 480);
    QCOMPARE(ladder.shortSide(fullHd, 3000, 10001), 720);
    // The rate stayed over 1800 all along: 1080 still waits ten seconds from the step.
    QCOMPARE(ladder.shortSide(fullHd, 3000, 10002), 720);
    QCOMPARE(ladder.shortSide(fullHd, 3000, 20001), 720);
    QCOMPARE(ladder.shortSide(fullHd, 3000, 20002), 1080);
}

void TestCallVideoLadder::aStepDownStartsTheTenSecondsAgain()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 2000, 0), 1080);
    QCOMPARE(ladder.shortSide(fullHd, 1400, 1), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1900, 2), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1900, 10001), 720);
    QCOMPARE(ladder.shortSide(fullHd, 1900, 10002), 1080);
}

void TestCallVideoLadder::theCameraIsTheTop()
{
    CallVideoLadder hd;
    for (qint64 t = 0; t <= 60000; t += 100) {
        QCOMPARE(hd.shortSide(720, 5000, t), 720);
    }
    CallVideoLadder vga;
    for (qint64 t = 0; t <= 60000; t += 100) {
        QCOMPARE(vga.shortSide(480, 5000, t), 480);
        QCOMPARE(vga.shortSide(480, 100, t), 480);
    }
    QCOMPARE(CallVideoLadder().shortSide(360, 100, 0), 360);
    // A smaller camera (the other one) is its own top at once.
    CallVideoLadder turned;
    QCOMPARE(turned.shortSide(fullHd, 2000, 0), 1080);
    QCOMPARE(turned.shortSide(720, 2000, 1), 720);
}

void TestCallVideoLadder::aCameraOfFewerLinesThanTheLadderGivesWayToALargerOneAtOnce()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(360, 3000, 0), 360);
    QCOMPARE(ladder.shortSide(360, 3000, 20000), 360);
    // The other camera has 1080 lines: the rung of the rate at once, as for a first frame.
    QCOMPARE(ladder.shortSide(fullHd, 3000, 20001), 1080);
}

void TestCallVideoLadder::slowEncodesTakeOneRungDownForTheRestOfTheCall()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 3000, 0), 1080);
    for (int i = 0; i < CallVideoLadder::encodesMeasured - 1; ++i) {
        ladder.encoded(50);
    }
    // 29 encodes say nothing yet.
    QCOMPARE(ladder.shortSide(fullHd, 3000, 1), 1080);
    ladder.encoded(50);
    QCOMPARE(ladder.shortSide(fullHd, 3000, 2), 720);
    for (qint64 t = 3; t <= 120000; t += 100) {
        QCOMPARE(ladder.shortSide(fullHd, 3000, t), 720);
    }
    // The 30 after the step are measured again: still slow, one rung more.
    for (int i = 0; i < CallVideoLadder::encodesMeasured; ++i) {
        ladder.encoded(45);
    }
    QCOMPARE(ladder.shortSide(fullHd, 3000, 120001), 480);
    // A new call starts afresh.
    ladder.reset();
    QCOMPARE(ladder.shortSide(fullHd, 3000, 0), 1080);
}

void TestCallVideoLadder::aMeanOf40MsIsNotSlow()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 3000, 0), 1080);
    for (int i = 0; i < 3 * CallVideoLadder::encodesMeasured; ++i) {
        ladder.encoded(i % 2 == 0 ? 30 : 50);
    }
    QCOMPARE(ladder.shortSide(fullHd, 3000, 1), 1080);
    // The last 30: a mean over 40.
    ladder.encoded(80);
    QCOMPARE(ladder.shortSide(fullHd, 3000, 2), 720);
}

void TestCallVideoLadder::theEncodesOfAnotherRungDoNotCount()
{
    CallVideoLadder ladder;
    QCOMPARE(ladder.shortSide(fullHd, 3000, 0), 1080);
    for (int i = 0; i < 20; ++i) {
        ladder.encoded(60);
    }
    QCOMPARE(ladder.shortSide(fullHd, 1000, 1), 720);
    for (int i = 0; i < 10; ++i) {
        ladder.encoded(60);
    }
    QCOMPARE(ladder.shortSide(fullHd, 1000, 2), 720);
    // The rate takes it up again: nothing capped it.
    QCOMPARE(climb(ladder, 3, 3000), 1080);
}

void TestCallVideoLadder::theRungsKeepTheProportionsOnSidesOf16()
{
    QCOMPARE(CallVideoLadder::size(QSize(1920, 1080), 720), QSize(1280, 720));
    QCOMPARE(CallVideoLadder::size(QSize(1920, 1080), 480), QSize(848, 480));
    QCOMPARE(CallVideoLadder::size(QSize(1080, 1920), 480), QSize(480, 848));
    QCOMPARE(CallVideoLadder::size(QSize(1080, 1920), 720), QSize(720, 1280));
    QCOMPARE(CallVideoLadder::size(QSize(1280, 720), 480), QSize(848, 480));
    QCOMPARE(CallVideoLadder::size(QSize(1280, 720), 720), QSize(1280, 720));
    QCOMPARE(CallVideoLadder::size(QSize(1920, 1080), 1080), QSize(1920, 1080));
    QCOMPARE(CallVideoLadder::size(QSize(640, 480), 480), QSize(640, 480));
    QCOMPARE(CallVideoLadder::upHoldMs, qint64(10000));
    QCOMPARE(CallVideoLadder::slowEncodeMs, 40);
    QCOMPARE(CallVideoLadder::encodesMeasured, 30);
}

QTEST_GUILESS_MAIN(TestCallVideoLadder)
#include "callvideoladder_test.moc"
