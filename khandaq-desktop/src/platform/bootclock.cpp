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

#include "bootclock.h"

#include <QDateTime>
#include <QFile>

#if defined(Q_OS_MAC)
#include <mach/mach_time.h>
#include <sys/sysctl.h>
#elif defined(Q_OS_WIN)
#include <windows.h>
#else
#include <time.h>
#endif

#if defined(Q_OS_WIN)
namespace {
// kernel32 has it from Vista on, and MinGW declares it only for a _WIN32_WINNT of 0x0600 or more:
// resolved when it runs, as sleepwatch_win.cpp resolves its functions.
using TickCount64Function = ULONGLONG(WINAPI*)();

/** Milliseconds since the boot, sleep included. */
quint64 ticks()
{
    static const TickCount64Function function = []() -> TickCount64Function {
        const HMODULE kernel32 = GetModuleHandleW(L"kernel32.dll");
        if (kernel32 == nullptr) {
            return nullptr;
        }
        // Through void (*)(), which GCC's -Wcast-function-type takes for the type of any function.
        return reinterpret_cast<TickCount64Function>(
            reinterpret_cast<void (*)()>(GetProcAddress(kernel32, "GetTickCount64")));
    }();
    return function != nullptr ? static_cast<quint64>(function()) : static_cast<quint64>(GetTickCount());
}
} // namespace
#endif

qint64 BootClock::monotonicSeconds()
{
#if defined(Q_OS_MAC)
    static const mach_timebase_info_data_t timebase = []() -> mach_timebase_info_data_t {
        mach_timebase_info_data_t info{0, 0};
        mach_timebase_info(&info);
        return info;
    }();
    if (timebase.denom == 0) {
        return 0;
    }
    const quint64 nanoseconds = mach_continuous_time() / timebase.denom * timebase.numer;
    return static_cast<qint64>(nanoseconds / 1000000000ULL);
#elif defined(Q_OS_WIN)
    return static_cast<qint64>(ticks() / 1000ULL);
#else
    timespec now{0, 0};
#ifdef CLOCK_BOOTTIME
    if (clock_gettime(CLOCK_BOOTTIME, &now) != 0)
#endif
    {
        clock_gettime(CLOCK_MONOTONIC, &now);
    }
    return static_cast<qint64>(now.tv_sec);
#endif
}

QByteArray BootClock::bootId()
{
#if defined(Q_OS_MAC)
    char id[128] = {};
    std::size_t size = sizeof id - 1;
    if (sysctlbyname("kern.bootsessionuuid", id, &size, nullptr, 0) != 0) {
        return {};
    }
    return QByteArray(id);
#elif defined(Q_OS_WIN)
    const qint64 bootSeconds = QDateTime::currentSecsSinceEpoch() - static_cast<qint64>(ticks() / 1000ULL);
    return QByteArray::number(bootSeconds / 60);
#else
    QFile file(QStringLiteral("/proc/sys/kernel/random/boot_id"));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    return file.readAll().trimmed();
#endif
}
