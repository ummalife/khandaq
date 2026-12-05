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

#include "src/model/autolock.h"

#include <QSignalSpy>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 13.1): when the lock of an open window is due, on clocks the test
 * moves: the interval from leaving the screen or the screen turning off, the two clocks, idling, "immediately".
 */
class TestAutoLock : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void nothingIsDueWhileStopped();
    void immediatelyLocksAtLeavingAndNeverByIdling();
    void theIntervalCountsFromLeaving();
    void backInTimeLeavesItOpen();
    void backLateFindsItDue();
    void theWallClockMovedForwardLocksSooner();
    void theWallClockMovedBackKeepsNothingOpen();
    void theScreenTurningOffStartsTheInterval();
    void aSleepLongerThanTheIntervalLocksAtTheWake();
    void leavingTwiceCountsFromTheFirst();
    void idleForTheIntervalLocks();
    void itLooksAsOftenAsItNeeds();
    void dueOnceThenStopped();
    void anIntervalNotOfferedLocksAtOnce();
    void theTimerLooksByItself();

private:
    AutoLock& make(int interval);

    qint64 mono = 0;
    qint64 wall = 0;
    qint64 idle = 0;
    std::unique_ptr<AutoLock> autoLock;
    std::unique_ptr<QSignalSpy> due;
};

void TestAutoLock::init()
{
    mono = 5000;
    wall = 1700000000;
    idle = 0;
    due.reset();
    autoLock.reset();
}

AutoLock& TestAutoLock::make(int interval)
{
    AutoLock::Clocks clocks;
    clocks.mono = [this] { return mono; };
    clocks.wall = [this] { return wall; };
    clocks.idleMs = [this] { return idle; };
    autoLock.reset(new AutoLock(clocks, nullptr));
    autoLock->setInterval(interval);
    due.reset(new QSignalSpy(autoLock.get(), &AutoLock::due));
    return *autoLock;
}

void TestAutoLock::nothingIsDueWhileStopped()
{
    AutoLock& lock = make(0);
    lock.setWindowShown(false);
    lock.setScreenOn(false);
    idle = 3600 * 1000;
    lock.check();
    QCOMPARE(due->count(), 0);
    QCOMPARE(lock.nextLookMs(), 0);
    QVERIFY(!lock.watching());
}

void TestAutoLock::immediatelyLocksAtLeavingAndNeverByIdling()
{
    AutoLock& lock = make(0);
    lock.start();
    idle = 3600 * 1000;
    lock.check();
    QCOMPARE(due->count(), 0);
    QCOMPARE(lock.nextLookMs(), 0);
    lock.setWindowShown(false);
    QCOMPARE(due->count(), 1);

    lock.setWindowShown(true);
    lock.start();
    lock.setScreenOn(false);
    QCOMPARE(due->count(), 2);
}

void TestAutoLock::theIntervalCountsFromLeaving()
{
    AutoLock& lock = make(60);
    lock.start();
    lock.setWindowShown(false);
    mono += 59;
    wall += 59;
    lock.check();
    QCOMPARE(due->count(), 0);
    mono += 1;
    wall += 1;
    lock.check();
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::backInTimeLeavesItOpen()
{
    AutoLock& lock = make(60);
    lock.start();
    lock.setWindowShown(false);
    mono += 30;
    wall += 30;
    lock.setWindowShown(true);
    QCOMPARE(due->count(), 0);
    // Shown again, the time away counts no more: an hour later, with the person at the computer, nothing is due.
    mono += 3600;
    wall += 3600;
    lock.check();
    QCOMPARE(due->count(), 0);
    QVERIFY(lock.watching());
}

void TestAutoLock::backLateFindsItDue()
{
    AutoLock& lock = make(300);
    lock.start();
    lock.setWindowShown(false);
    // The timer did not run meanwhile (the computer slept): the window coming back finds it due.
    mono += 301;
    wall += 301;
    lock.setWindowShown(true);
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::theWallClockMovedForwardLocksSooner()
{
    AutoLock& lock = make(300);
    lock.start();
    lock.setWindowShown(false);
    mono += 1;
    wall += 86400;
    lock.check();
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::theWallClockMovedBackKeepsNothingOpen()
{
    AutoLock& lock = make(300);
    lock.start();
    lock.setWindowShown(false);
    wall -= 86400;
    mono += 299;
    lock.check();
    QCOMPARE(due->count(), 0);
    mono += 1;
    lock.check();
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::theScreenTurningOffStartsTheInterval()
{
    AutoLock& lock = make(300);
    lock.start();
    lock.setScreenOn(false);
    QCOMPARE(due->count(), 0);
    mono += 120;
    wall += 120;
    lock.setScreenOn(true);
    QCOMPARE(due->count(), 0);
    QVERIFY(lock.watching());
}

void TestAutoLock::aSleepLongerThanTheIntervalLocksAtTheWake()
{
    AutoLock& lock = make(300);
    lock.start();
    lock.setScreenOn(false);
    // The monotonic clock counts the sleep; no timer ran during it.
    mono += 4 * 3600;
    wall += 4 * 3600;
    lock.check();
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::leavingTwiceCountsFromTheFirst()
{
    AutoLock& lock = make(60);
    lock.start();
    lock.setWindowShown(false);
    mono += 40;
    wall += 40;
    lock.setScreenOn(false);
    mono += 20;
    wall += 20;
    lock.setScreenOn(true);
    // Still minimized: away for 60 s since the window left.
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::idleForTheIntervalLocks()
{
    AutoLock& lock = make(300);
    lock.start();
    idle = 300 * 1000 - 1;
    lock.check();
    QCOMPARE(due->count(), 0);
    idle = 300 * 1000;
    lock.check();
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::itLooksAsOftenAsItNeeds()
{
    AutoLock& lock = make(3600);
    lock.start();
    // On the screen: as Away does, at most every 15 s, sooner when the idling nearly reaches it.
    QCOMPARE(lock.nextLookMs(), 15000);
    idle = 3600 * 1000 - 4000;
    QCOMPARE(lock.nextLookMs(), 4000);
    idle = 0;
    // Away: when the interval runs out by the monotonic clock, and at least every minute for the wall clock.
    lock.setWindowShown(false);
    QCOMPARE(lock.nextLookMs(), 60000);
    mono += 3600 - 10;
    QCOMPARE(lock.nextLookMs(), 10000);
    mono += 9;
    QCOMPARE(lock.nextLookMs(), 1000);
    lock.stop();
    QCOMPARE(lock.nextLookMs(), 0);
}

void TestAutoLock::dueOnceThenStopped()
{
    AutoLock& lock = make(60);
    lock.start();
    idle = 60 * 1000;
    lock.check();
    lock.check();
    lock.setWindowShown(false);
    QCOMPARE(due->count(), 1);
    QVERIFY(!lock.watching());
    QCOMPARE(lock.nextLookMs(), 0);
    // Opened again with the person back: it watches from then.
    idle = 0;
    lock.setWindowShown(true);
    lock.start();
    QVERIFY(lock.watching());
    lock.check();
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::anIntervalNotOfferedLocksAtOnce()
{
    AutoLock& lock = make(45);
    QCOMPARE(lock.interval(), 0);
    lock.setInterval(900);
    QCOMPARE(lock.interval(), 900);
    lock.start();
    lock.setWindowShown(false);
    QCOMPARE(due->count(), 0);
    // Turned to "immediately" while away: due at once.
    lock.setInterval(0);
    QCOMPARE(due->count(), 1);
}

void TestAutoLock::theTimerLooksByItself()
{
    AutoLock& lock = make(60);
    idle = 60 * 1000 - 500;
    lock.start();
    QCOMPARE(lock.nextLookMs(), 1000);
    idle = 60 * 1000;
    QVERIFY(due->wait(5000));
    QCOMPARE(due->count(), 1);
}

QTEST_GUILESS_MAIN(TestAutoLock)
#include "autolock_test.moc"
