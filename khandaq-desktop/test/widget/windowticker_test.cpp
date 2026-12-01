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

// KHANDAQ (power, 01.12.2026): what is looked up only to be seen in a window ticks at its pace
// while the window shows, at a slower one while it is hidden or minimized, and at once as it comes
// back (WindowTicker: the band of no network, the look of the system).

#include "src/widget/windowticker.h"

#include <QApplication>
#include <QElapsedTimer>
#include <QSignalSpy>
#include <QWidget>
#include <QtTest/QtTest>

#include <memory>

namespace {
constexpr int shownMs = 20;
/** Longer than any test waits: a tick of a hidden window comes of something else. */
constexpr int neverMs = 60000;
} // namespace

class TestWindowTicker : public QObject
{
    Q_OBJECT
private slots:
    void itTicksAtTheShownPaceWithoutAWindow();
    void aShownWindowTicksAtItsPace();
    void aHiddenWindowTicksSlowly();
    void aWindowThatComesBackTicksAtOnce();
    void aMinimizedWindowIsHidden();
    void anotherWindowTakesOver();
    void aWindowThatGoesLeavesItTicking();
};

void TestWindowTicker::itTicksAtTheShownPaceWithoutAWindow()
{
    WindowTicker ticker(shownMs, neverMs);
    QSignalSpy ticks(&ticker, &WindowTicker::tick);
    QTest::qWait(5 * shownMs);
    QCOMPARE(ticks.count(), 0);
    ticker.follow(nullptr);
    QTRY_VERIFY(ticks.count() >= 5);
}

void TestWindowTicker::aShownWindowTicksAtItsPace()
{
    QWidget window;
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    WindowTicker ticker(shownMs, neverMs);
    QSignalSpy ticks(&ticker, &WindowTicker::tick);
    ticker.follow(&window);
    QElapsedTimer clock;
    clock.start();
    QTRY_VERIFY(ticks.count() >= 10);
    QVERIFY(clock.elapsed() >= 5 * shownMs);
}

void TestWindowTicker::aHiddenWindowTicksSlowly()
{
    QWidget window;
    WindowTicker ticker(5, 400);
    QSignalSpy ticks(&ticker, &WindowTicker::tick);
    ticker.follow(&window);
    QElapsedTimer clock;
    clock.start();
    QTRY_COMPARE(ticks.count(), 1);
    QVERIFY2(clock.elapsed() >= 300, qPrintable(QString::number(clock.elapsed())));
    // Hidden after it showed, as a window of which nobody sees the first tick.
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    QTRY_VERIFY(ticks.count() >= 10);
    window.hide();
    QTest::qWait(50);
    const int before = ticks.count();
    QTest::qWait(200);
    QCOMPARE(ticks.count(), before);
    QTRY_COMPARE(ticks.count(), before + 1);
}

void TestWindowTicker::aWindowThatComesBackTicksAtOnce()
{
    QWidget window;
    WindowTicker ticker(neverMs, neverMs);
    QSignalSpy ticks(&ticker, &WindowTicker::tick);
    ticker.follow(&window);
    QTest::qWait(100);
    QCOMPARE(ticks.count(), 0);
    for (int round = 1; round <= 3; ++round) {
        window.show();
        QTRY_COMPARE(ticks.count(), round);
        // Once for a showing.
        QTest::qWait(100);
        QCOMPARE(ticks.count(), round);
        window.hide();
        QTest::qWait(100);
        QCOMPARE(ticks.count(), round);
    }
}

void TestWindowTicker::aMinimizedWindowIsHidden()
{
    QWidget window;
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    WindowTicker ticker(shownMs, neverMs);
    QSignalSpy ticks(&ticker, &WindowTicker::tick);
    ticker.follow(&window);
    QTRY_VERIFY(ticks.count() >= 3);
    window.setWindowState(window.windowState() | Qt::WindowMinimized);
    if (!window.isMinimized()) {
        QSKIP("The platform does not minimize a window");
    }
    QTest::qWait(50);
    const int before = ticks.count();
    QTest::qWait(10 * shownMs);
    QCOMPARE(ticks.count(), before);
    window.setWindowState(window.windowState() & ~Qt::WindowMinimized);
    QTRY_VERIFY(ticks.count() >= before + 3);
}

void TestWindowTicker::anotherWindowTakesOver()
{
    // The sign-in window, then the main one (AirStyle::follow).
    QWidget first;
    QWidget second;
    first.show();
    second.show();
    QVERIFY(QTest::qWaitForWindowExposed(&second));
    WindowTicker ticker(shownMs, neverMs);
    QSignalSpy ticks(&ticker, &WindowTicker::tick);
    ticker.follow(&first);
    ticker.follow(&second);
    first.hide();
    QTest::qWait(50);
    const int before = ticks.count();
    QTRY_VERIFY(ticks.count() >= before + 3);
    second.hide();
    QTest::qWait(50);
    const int hidden = ticks.count();
    first.show();
    QTest::qWait(5 * shownMs);
    QCOMPARE(ticks.count(), hidden);
}

void TestWindowTicker::aWindowThatGoesLeavesItTicking()
{
    std::unique_ptr<QWidget> window(new QWidget());
    window->show();
    QVERIFY(QTest::qWaitForWindowExposed(window.get()));
    WindowTicker ticker(shownMs, neverMs);
    QSignalSpy ticks(&ticker, &WindowTicker::tick);
    ticker.follow(window.get());
    window.reset();
    QTest::qWait(50);
    const int before = ticks.count();
    QTRY_VERIFY(ticks.count() >= before + 3);
}

int main(int argc, char* argv[])
{
    // CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestWindowTicker test;
    return QTest::qExec(&test, argc, argv);
}

#include "windowticker_test.moc"
