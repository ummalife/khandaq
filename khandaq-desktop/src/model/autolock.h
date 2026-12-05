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

#pragma once

#include <QObject>
#include <QTimer>

#include <functional>

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 13.1, SEC-07): when the lock of an open window is due.
 *
 * The interval starts when the window leaves the screen (minimized, or hidden to the tray) or the screen turns off
 * (the session locked, the computer going to sleep), and the lock is due once the monotonic clock, which counts
 * sleep, or the wall clock has counted it, whichever is first (LockTries::autolockDue): early, never late. Coming
 * back before that starts nothing over late: the lock simply is not due. With the window on the screen, the person
 * idle for the interval makes it due as well, where the system says how long nobody touched the computer.
 * "Immediately" (0) locks at the leaving, never by idling.
 *
 * It watches only while started: a lock exists and the window is open. Once due it says so once and stops.
 */
class AutoLock final : public QObject
{
    Q_OBJECT
public:
    struct Clocks
    {
        /** The monotonic time in seconds, of a clock that counts sleep. */
        std::function<qint64()> mono;
        /** The wall time in seconds. */
        std::function<qint64()> wall;
        /** How long nobody touched the computer, in milliseconds; 0 where the system does not say. */
        std::function<qint64()> idleMs;
    };

    /** On the system's clocks: BootClock, the wall clock and Platform::getIdleTime. */
    explicit AutoLock(QObject* parent = nullptr);
    AutoLock(Clocks clocks, QObject* parent);

    /** One of LockTries::autolockIntervals(), in seconds; another value locks at once. */
    void setInterval(int seconds);
    int interval() const;

    /** Watches from now: the window was opened, or a lock was set while it is open. */
    void start();
    /** Watches no more: the window locked, or no lock is left. */
    void stop();
    bool watching() const;

    /** Whether the window is on the screen: shown and not minimized. Kept while stopped too. */
    void setWindowShown(bool shown);
    /** Whether the screen is on: false from the session locked or the computer going to sleep. */
    void setScreenOn(bool on);
    /** Looks now: the computer woke, or the timer. */
    void check();

    /** When it looks next, in milliseconds; 0 when it does not. */
    int nextLookMs() const;

signals:
    /** The lock is due. */
    void due();

private:
    void update();
    void schedule();
    bool away() const;

    Clocks clocks;
    int seconds = 60;
    bool started = false;
    bool windowShown = true;
    bool screenOn = true;
    /** Away since leftWall and leftMono: the interval runs. */
    bool counting = false;
    qint64 leftWall = 0;
    qint64 leftMono = 0;
    QTimer timer;
};
