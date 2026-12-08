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

#include "autolock.h"

#include "src/model/air/airautoaway.h"
#include "src/persistence/locktries.h"
#include "src/platform/bootclock.h"
#ifdef QTOX_PLATFORM_EXT
#include "src/platform/timer.h"
#endif

#include <QDateTime>

#include <algorithm>
#include <utility>

namespace {
/** While away, it looks at least this often, so that a wall clock moved forward locks within a minute. */
constexpr qint64 awayLookMs = 60 * 1000;
constexpr qint64 shortestLookMs = 1000;

AutoLock::Clocks systemClocks()
{
    AutoLock::Clocks clocks;
    clocks.mono = [] { return BootClock::monotonicSeconds(); };
    clocks.wall = [] { return QDateTime::currentSecsSinceEpoch(); };
    clocks.idleMs = []() -> qint64 {
#ifdef KHANDAQ_SCREENSHOT_HOOK
        // Test builds only: a walk in a session nobody touches (a remote one) finds the system idle for hours, and the
        // lock would close again at once after the PIN the walk types into the window, which the system never sees.
        if (qEnvironmentVariableIsSet("KHANDAQ_SHOT_NO_IDLE")) {
            return 0;
        }
#endif
#ifdef QTOX_PLATFORM_EXT
        return static_cast<qint64>(Platform::getIdleTime());
#else
        return 0;
#endif
    };
    return clocks;
}
} // namespace

AutoLock::AutoLock(QObject* parent)
    : AutoLock(systemClocks(), parent)
{}

AutoLock::AutoLock(Clocks clocks_, QObject* parent)
    : QObject(parent)
    , clocks(std::move(clocks_))
{
    timer.setSingleShot(true);
    connect(&timer, &QTimer::timeout, this, &AutoLock::check);
}

void AutoLock::setInterval(int value)
{
    seconds = LockTries::autolockIntervals().contains(value) ? value : 0;
    check();
}

int AutoLock::interval() const
{
    return seconds;
}

void AutoLock::start()
{
    started = true;
    counting = false;
    update();
}

void AutoLock::stop()
{
    started = false;
    counting = false;
    timer.stop();
}

bool AutoLock::watching() const
{
    return started;
}

void AutoLock::setWindowShown(bool shown)
{
    windowShown = shown;
    update();
}

void AutoLock::setScreenOn(bool on)
{
    screenOn = on;
    update();
}

bool AutoLock::away() const
{
    return !windowShown || !screenOn;
}

void AutoLock::update()
{
    if (!started) {
        return;
    }
    if (away() && !counting) {
        counting = true;
        leftWall = clocks.wall();
        leftMono = clocks.mono();
    }
    check();
    if (started && !away()) {
        // Back before the interval ran out: nothing is due, and the next leaving starts it again.
        counting = false;
        schedule();
    }
}

void AutoLock::check()
{
    if (!started) {
        timer.stop();
        return;
    }
    bool isDue = false;
    if (counting) {
        // The screen turning off starts the interval as leaving does (13.1): it does not lock by itself.
        isDue = LockTries::autolockDue(seconds, leftWall, true, leftMono, clocks.wall(), true, clocks.mono(), !screenOn,
                                       false);
    } else if (seconds > 0) {
        isDue = clocks.idleMs() >= static_cast<qint64>(seconds) * 1000;
    }
    if (isDue) {
        stop();
        emit due();
        return;
    }
    schedule();
}

int AutoLock::nextLookMs() const
{
    if (!started) {
        return 0;
    }
    if (counting) {
        const qint64 left = (static_cast<qint64>(seconds) - (clocks.mono() - leftMono)) * 1000;
        return static_cast<int>(std::max(shortestLookMs, std::min(left, awayLookMs)));
    }
    if (seconds == 0) {
        return 0;
    }
    const qint64 threshold = static_cast<qint64>(seconds) * 1000;
    const qint64 idle = std::min(std::max<qint64>(0, clocks.idleMs()), threshold);
    return Air::AutoAway::nextLookMs(static_cast<quint32>(threshold), static_cast<quint32>(idle), false);
}

void AutoLock::schedule()
{
    const int ms = nextLookMs();
    if (ms <= 0) {
        timer.stop();
    } else {
        timer.start(ms);
    }
}
