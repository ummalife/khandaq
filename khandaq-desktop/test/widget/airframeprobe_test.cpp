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

#include <QtTest/QtTest>

#ifdef KHANDAQ_SCREENSHOT_HOOK
#include "src/widget/air/airframeprobe.h"
#endif

/**
 * KHANDAQ (APP-10, 14.12.2026): what the walks' frame probe says of the steps of animations against
 * the frames of a screen (AirFrameProbe::measure), on which PARITY's numbers of Windows and Linux
 * stand. Test builds with the hook only, as the probe.
 */
class TestAirFrameProbe : public QObject
{
    Q_OBJECT
private slots:
    void stepsAgainstTheFramesOfAScreen_data();
    void stepsAgainstTheFramesOfAScreen();
    void twoStepsOrFewerSayOnlyTheirCount();
};

namespace {
constexpr double sixtyHzMs = 1000.0 / 60.0;

/** count steps every gapNs from 0. */
QVector<qint64> every(qint64 gapNs, int count)
{
    QVector<qint64> times;
    for (int at = 0; at < count; ++at) {
        times << at * gapNs;
    }
    return times;
}
} // namespace

void TestAirFrameProbe::stepsAgainstTheFramesOfAScreen_data()
{
    QTest::addColumn<QVector<qint64>>("steps");
    QTest::addColumn<int>("missed");
    QTest::addColumn<int>("doubled");
    QTest::addColumn<double>("medianMs");
    // One step a frame of 60 Hz: every frame has its step.
    QTest::newRow("in step with the screen") << every(16666667, 61) << 0 << 0 << 16.667;
    // Qt's 16 ms against 60 Hz: every 25th frame or so takes two steps, one never seen.
    QTest::newRow("Qt's 16 ms") << every(16000000, 63) << 0 << 3 << 16.0;
    // A timer of 17 ms: a frame now and then has none, the one before shown twice.
    QTest::newRow("a timer of 17 ms") << every(17000000, 59) << 1 << 0 << 17.0;
    // A gap of 50 ms in steps of a frame each: the two frames it spans have no step.
    QVector<qint64> gap = every(16666667, 30);
    for (int at = 0; at < 30; ++at) {
        gap << gap.at(29) + 50000000 + at * 16666667LL;
    }
    QTest::newRow("a gap of 50 ms") << gap << 2 << 0 << 16.667;
}

void TestAirFrameProbe::stepsAgainstTheFramesOfAScreen()
{
#ifdef KHANDAQ_SCREENSHOT_HOOK
    QFETCH(QVector<qint64>, steps);
    QFETCH(int, missed);
    QFETCH(int, doubled);
    QFETCH(double, medianMs);
    const AirFrameProbe::Steps found = AirFrameProbe::measure(steps, sixtyHzMs);
    QCOMPARE(found.steps, steps.size());
    QCOMPARE(found.missedFrames, missed);
    QCOMPARE(found.doubledSteps, doubled);
    QVERIFY2(qAbs(found.medianMs - medianMs) < 0.01, qPrintable(QString::number(found.medianMs)));
    QVERIFY(found.seconds > 0.9 && found.seconds < 1.1);
#else
    QSKIP("The frame probe is built with the screenshot hook only");
#endif
}

void TestAirFrameProbe::twoStepsOrFewerSayOnlyTheirCount()
{
#ifdef KHANDAQ_SCREENSHOT_HOOK
    const AirFrameProbe::Steps one = AirFrameProbe::measure({5}, sixtyHzMs);
    QCOMPARE(one.steps, 1);
    QCOMPARE(one.missedFrames, 0);
    QCOMPARE(one.seconds, 0.0);
    // Without a period nothing is counted against frames, the gaps all the same.
    const AirFrameProbe::Steps none = AirFrameProbe::measure(every(16000000, 10), 0.0);
    QCOMPARE(none.missedFrames, 0);
    QCOMPARE(none.doubledSteps, 0);
    QVERIFY(qAbs(none.maxMs - 16.0) < 0.01);
#else
    QSKIP("The frame probe is built with the screenshot hook only");
#endif
}

QTEST_GUILESS_MAIN(TestAirFrameProbe)
#include "airframeprobe_test.moc"
