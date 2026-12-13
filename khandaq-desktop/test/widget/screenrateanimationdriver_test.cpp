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

#include "src/widget/screenrateanimationdriver.h"

#include <QVariantAnimation>
#include <QWindow>
#include <QtTest/QtTest>

#include <limits>
#include <memory>

/**
 * KHANDAQ (APP-10): the app's animations once a frame of the window in front, Qt's 16 ms timer
 * under a power saver, reduced motion, a screen of 60 Hz or no window on screen, and nothing at
 * rest. The frames come from QWindow::requestUpdate: on macOS Qt's display link, here (offscreen)
 * Qt's timer of its own, which steps the same way.
 */
class TestScreenRateAnimationDriver : public QObject
{
    Q_OBJECT
private slots:
    void aScreenFasterThanSixtyHertzIsFollowed_data();
    void aScreenFasterThanSixtyHertzIsFollowed();
    void theWindowsFramesStepTheAnimationAndTheWindowNeverSeesThem();
    void qtsTimerStepsWhenTheScreenIsNotFollowed_data();
    void qtsTimerStepsWhenTheScreenIsNotFollowed();
    void aRunningDriverTakesAPowerSaverWithinASecond();
    void theWindowGoesAndTheTimerEndsTheAnimation();
    void atRestTheDriverDoesNotRun();
};

namespace {
/** A window that counts the frames it is given itself. */
class CountingWindow : public QWindow
{
public:
    int frames = 0;

protected:
    bool event(QEvent* event) override
    {
        if (event->type() == QEvent::UpdateRequest) {
            ++frames;
        }
        return QWindow::event(event);
    }
};

std::unique_ptr<CountingWindow> shownWindow()
{
    std::unique_ptr<CountingWindow> window(new CountingWindow);
    window->resize(200, 200);
    window->show();
    return window;
}

/** An animation of duration milliseconds, its steps counted in steps. */
std::unique_ptr<QVariantAnimation> animation(int duration, int& steps)
{
    std::unique_ptr<QVariantAnimation> made(new QVariantAnimation);
    made->setStartValue(0.0);
    made->setEndValue(1.0);
    made->setDuration(duration);
    QObject::connect(made.get(), &QVariantAnimation::valueChanged, [&steps] { ++steps; });
    return made;
}
} // namespace

void TestScreenRateAnimationDriver::aScreenFasterThanSixtyHertzIsFollowed_data()
{
    QTest::addColumn<qreal>("rate");
    QTest::addColumn<bool>("slowed");
    QTest::addColumn<bool>("followed");
    QTest::newRow("unknown") << 0.0 << false << false;
    QTest::newRow("not a number") << std::numeric_limits<qreal>::quiet_NaN() << false << false;
    QTest::newRow("59.94 Hz") << 59.94 << false << false;
    QTest::newRow("60 Hz") << 60.0 << false << false;
    QTest::newRow("75 Hz") << 75.0 << false << true;
    QTest::newRow("120 Hz") << 120.0 << false << true;
    QTest::newRow("144 Hz") << 144.0 << false << true;
    QTest::newRow("120 Hz, slowed") << 120.0 << true << false;
}

void TestScreenRateAnimationDriver::aScreenFasterThanSixtyHertzIsFollowed()
{
    QFETCH(qreal, rate);
    QFETCH(bool, slowed);
    QFETCH(bool, followed);
    QCOMPARE(ScreenRateAnimationDriver::followsScreen(rate, slowed), followed);
}

void TestScreenRateAnimationDriver::theWindowsFramesStepTheAnimationAndTheWindowNeverSeesThem()
{
    const std::unique_ptr<CountingWindow> window = shownWindow();
    QTRY_VERIFY(window->isExposed());
    QWindow* const front = window.get();
    ScreenRateAnimationDriver driver([] { return 120.0; }, [] { return false; },
                                     [front] { return front; });
    driver.install();
    int steps = 0;
    const std::unique_ptr<QVariantAnimation> fade = animation(300, steps);
    QSignalSpy finished(fade.get(), &QVariantAnimation::finished);
    fade->start();
    QTRY_VERIFY(driver.isRunning());
    QCOMPARE(driver.steppingWindow(), front);
    QCOMPARE(driver.timerInterval(), ScreenRateAnimationDriver::frameWait);
    QTRY_COMPARE_WITH_TIMEOUT(finished.count(), 1, 5000);
    QCOMPARE(fade->currentValue().toDouble(), 1.0);
    QVERIFY(steps > 2);
    // The frames were the driver's: the window never repainted itself whole for one.
    QTRY_VERIFY(!driver.isRunning());
    QTest::qWait(50);
    QCOMPARE(window->frames, 0);
    QCOMPARE(driver.steppingWindow(), nullptr);
    QCOMPARE(driver.timerInterval(), 0);
}

void TestScreenRateAnimationDriver::qtsTimerStepsWhenTheScreenIsNotFollowed_data()
{
    QTest::addColumn<qreal>("rate");
    QTest::addColumn<bool>("slowed");
    QTest::addColumn<bool>("hasWindow");
    QTest::addColumn<bool>("shown");
    QTest::newRow("a power saver or reduced motion") << 120.0 << true << true << true;
    QTest::newRow("a screen of 60 Hz") << 60.0 << false << true << true;
    QTest::newRow("no window in front") << 120.0 << false << false << false;
    QTest::newRow("a window not on screen") << 120.0 << false << true << false;
}

void TestScreenRateAnimationDriver::qtsTimerStepsWhenTheScreenIsNotFollowed()
{
    QFETCH(qreal, rate);
    QFETCH(bool, slowed);
    QFETCH(bool, hasWindow);
    QFETCH(bool, shown);
    std::unique_ptr<CountingWindow> window(new CountingWindow);
    window->resize(200, 200);
    if (shown) {
        window->show();
        QTRY_VERIFY(window->isExposed());
    }
    QWindow* const front = hasWindow ? window.get() : nullptr;
    ScreenRateAnimationDriver driver([rate] { return rate; }, [slowed] { return slowed; },
                                     [front] { return front; });
    driver.install();
    int steps = 0;
    const std::unique_ptr<QVariantAnimation> fade = animation(200, steps);
    QSignalSpy finished(fade.get(), &QVariantAnimation::finished);
    fade->start();
    QTRY_VERIFY(driver.isRunning());
    QCOMPARE(driver.steppingWindow(), nullptr);
    QCOMPARE(driver.timerInterval(), ScreenRateAnimationDriver::qtInterval);
    QTRY_COMPARE_WITH_TIMEOUT(finished.count(), 1, 5000);
    QCOMPARE(fade->currentValue().toDouble(), 1.0);
    QCOMPARE(window->frames, 0);
}

void TestScreenRateAnimationDriver::aRunningDriverTakesAPowerSaverWithinASecond()
{
    const std::unique_ptr<CountingWindow> window = shownWindow();
    QTRY_VERIFY(window->isExposed());
    QWindow* const front = window.get();
    bool slowed = false;
    ScreenRateAnimationDriver driver([] { return 120.0; }, [&slowed] { return slowed; },
                                     [front] { return front; });
    driver.install();
    int steps = 0;
    const std::unique_ptr<QVariantAnimation> spinner = animation(400, steps);
    spinner->setLoopCount(-1);
    spinner->start();
    QTRY_COMPARE(driver.steppingWindow(), front);
    slowed = true;
    QTRY_COMPARE_WITH_TIMEOUT(driver.timerInterval(), ScreenRateAnimationDriver::qtInterval, 3000);
    QCOMPARE(driver.steppingWindow(), nullptr);
    slowed = false;
    QTRY_COMPARE_WITH_TIMEOUT(driver.steppingWindow(), front, 3000);
    QCOMPARE(driver.timerInterval(), ScreenRateAnimationDriver::frameWait);
    spinner->stop();
    QTRY_VERIFY(!driver.isRunning());
}

void TestScreenRateAnimationDriver::theWindowGoesAndTheTimerEndsTheAnimation()
{
    std::unique_ptr<CountingWindow> window = shownWindow();
    QTRY_VERIFY(window->isExposed());
    QWindow* front = window.get();
    ScreenRateAnimationDriver driver([] { return 120.0; }, [] { return false; },
                                     [&front] { return front; });
    driver.install();
    int steps = 0;
    const std::unique_ptr<QVariantAnimation> fade = animation(600, steps);
    QSignalSpy finished(fade.get(), &QVariantAnimation::finished);
    fade->start();
    QTRY_COMPARE(driver.steppingWindow(), window.get());
    front = nullptr;
    window.reset();
    QTRY_COMPARE_WITH_TIMEOUT(driver.timerInterval(), ScreenRateAnimationDriver::qtInterval, 1000);
    QCOMPARE(driver.steppingWindow(), nullptr);
    QTRY_COMPARE_WITH_TIMEOUT(finished.count(), 1, 5000);
    QCOMPARE(fade->currentValue().toDouble(), 1.0);
}

void TestScreenRateAnimationDriver::atRestTheDriverDoesNotRun()
{
    int asked = 0;
    ScreenRateAnimationDriver driver(
        [&asked] {
            ++asked;
            return 120.0;
        },
        [] { return false; }, [] { return nullptr; });
    driver.install();
    QTest::qWait(100);
    QVERIFY(!driver.isRunning());
    QCOMPARE(driver.timerInterval(), 0);
    QCOMPARE(asked, 0);
}

QTEST_MAIN(TestScreenRateAnimationDriver)
#include "screenrateanimationdriver_test.moc"
