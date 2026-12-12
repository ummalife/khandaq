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

#include <QByteArray>
#include <QVector>
#include <QtGlobal>

/**
 * KHANDAQ (task 18, D2): the wrong tries of the lock and the device's running clock, as section 6 of
 * docs/DESIGN-spaces.md says them, ported from tools/spaces/spaces_reference.py (Tries, RunningClock,
 * Lock, autolock_due) and held to tools/spaces/spaces_vectors.json. Times are seconds. The waits
 * and the budget count the running time, never the wall clock; nothing here reads a clock: the
 * caller gives the boot id and the monotonic time (BootClock), and the wall time where it is asked.
 */
namespace LockTries {

/** The tries of the last day that are kept, and how many of them make every try wait an hour. */
constexpr int keptWrongTimes = 20;
constexpr int budgetTries = 20;
constexpr qint64 budgetWindow = 24 * 3600;
constexpr qint64 longWait = 3600;
constexpr int eraseAfter = 10;
constexpr int remainingFrom = 7;

/** The wait after the n-th wrong try in a row: none for 1 to 4, then 30 s, 1, 5, 15, 30 min, then 1 h. */
qint64 stepWait(int n);

/** What an attempt came to. remaining is -1 when the lock says nothing of the tries left. */
struct Attempt
{
    bool accepted = false;
    int n = 0;
    qint64 wait = 0;
    bool erase = false;
    int remaining = -1;
    /** The running time of the attempt. */
    qint64 running = 0;
};

/** The device's counter: n wrong tries in a row, the times of the last 20, and the time until which a
 * try is refused. */
class Tries
{
public:
    explicit Tries(bool eraseOn = false);
    /** A try at the running time at; a try during a wait is refused and counts for nothing. */
    Attempt attempt(qint64 at, bool right);
    /**
     * KHANDAQ (K5, X-2; docs/DESIGN-spaces.md 6, 7.3): the tries left before the erase that the lock says from the
     * seventh wrong try in a row with erasing on, through the whole wait that follows; -1 when it says nothing.
     */
    int remaining() const;

    bool eraseOn;
    int n = 0;
    QVector<qint64> wrongTimes;
    qint64 until = 0;
};

/** The running time: what the monotonic clock of each boot counted, boots one after another. */
class RunningClock
{
public:
    qint64 now(const QByteArray& boot, qint64 mono);
    /** At every try, each time the lock screen shows or leaves, and about once a minute while it is up. */
    qint64 write(const QByteArray& boot, qint64 mono);

    bool hasBoot = false;
    QByteArray boot;
    qint64 monoBase = 0;
    qint64 base = 0;
    qint64 written = 0;
};

/** The counter on the running clock, as the client keeps them. The wall time is taken and not used. */
class Lock
{
public:
    explicit Lock(bool eraseOn = false);
    Attempt attempt(const QByteArray& boot, qint64 mono, qint64 wall, bool right);
    /** The lock screen shown, or its minute tick: what is left of the wait; running gets the running time. */
    qint64 show(const QByteArray& boot, qint64 mono, qint64 wall, qint64* running = nullptr);

    RunningClock clock;
    Tries tries;
};

/** The intervals of auto-lock the settings offer, in seconds (13.1). */
const QVector<int>& autolockIntervals();

/**
 * Whether a space that went to the background at (leftWall, leftMono) is locked now: when either
 * clock counted the interval, at screen off when that locks, and always on a new boot (a monotonic
 * time that is not known). An interval the settings do not offer locks at once.
 */
bool autolockDue(int interval, qint64 leftWall, bool leftMonoKnown, qint64 leftMono, qint64 nowWall,
                 bool nowMonoKnown, qint64 nowMono, bool screenOff, bool lockAtScreenOff);

/** The lock as bytes, with an HMAC-SHA-256 under key. */
QByteArray serialize(const Lock& lock, const QByteArray& key);

/**
 * The lock read from bytes; false when they are no record or the HMAC does not hold. A record that
 * fails counts as n = 5 (section 6): the caller does that with failedRecord().
 */
bool deserialize(const QByteArray& bytes, const QByteArray& key, Lock& lock);

/** What stands for a record that failed its HMAC: n = 5, nothing else known. */
Lock failedRecord(bool eraseOn);

/** The copy kept in a second place: n, the end of the wait and the running time written last. */
QByteArray copyBytes(const Lock& lock);

/**
 * The copy taken into the lock read from the record: the larger n and end of the wait, and the smaller
 * running time written last. When there was no record to read (none, or one that failed), the copy's
 * running time is taken as it is: a failed record knows no time, and counting from 0 against the
 * copy's end of the wait would make a wait as long as all the running time before it. False when the
 * copy is no copy.
 */
bool takeCopy(const QByteArray& copy, Lock& lock, bool recordRead);

} // namespace LockTries
