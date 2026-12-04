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
#include <QtGlobal>

/**
 * KHANDAQ (task 18, D2; docs/DESIGN-spaces.md section 6, "Clocks"): the two readings the running
 * clock of the lock is made of. The desktop reads them itself rather than through QElapsedTimer,
 * which may leave sleep out.
 *
 * - The monotonic time, in seconds, of a clock that counts sleep: macOS mach_continuous_time, Linux
 *   CLOCK_BOOTTIME, Windows GetTickCount64.
 * - The id of this boot: macOS kern.bootsessionuuid, Linux /proc/sys/kernel/random/boot_id, Windows
 *   the boot time (the wall time less GetTickCount64) to the minute, which moves when the wall clock
 *   is set: the running clock then takes it for a new boot, which only pauses a wait.
 */
namespace BootClock {
qint64 monotonicSeconds();
QByteArray bootId();
} // namespace BootClock
