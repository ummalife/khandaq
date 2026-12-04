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

#include "capture.h"

#include <QWindow>

#include <windows.h>

#ifndef WDA_NONE
#define WDA_NONE 0x00000000
#endif
#ifndef WDA_MONITOR
#define WDA_MONITOR 0x00000001
#endif
#ifndef WDA_EXCLUDEFROMCAPTURE
#define WDA_EXCLUDEFROMCAPTURE 0x00000011
#endif

namespace {
// user32 has it from Windows 7 on, and MinGW declares it only for a _WIN32_WINNT of 0x0601 or more:
// resolved when it runs, as sleepwatch_win.cpp resolves its functions.
using SetAffinityFunction = BOOL(WINAPI*)(HWND window, DWORD affinity);

SetAffinityFunction setAffinity()
{
    static const SetAffinityFunction function = []() -> SetAffinityFunction {
        const HMODULE user32 = GetModuleHandleW(L"user32.dll");
        if (user32 == nullptr) {
            return nullptr;
        }
        // Through void (*)(), which GCC's -Wcast-function-type takes for the type of any function.
        return reinterpret_cast<SetAffinityFunction>(
            reinterpret_cast<void (*)()>(GetProcAddress(user32, "SetWindowDisplayAffinity")));
    }();
    return function;
}
} // namespace

bool Capture::canExclude()
{
    return setAffinity() != nullptr;
}

void Capture::setExcluded(QWindow* window, bool excluded)
{
    const SetAffinityFunction function = setAffinity();
    if (window == nullptr || function == nullptr) {
        return;
    }
    const HWND handle = reinterpret_cast<HWND>(window->winId());
    if (!excluded) {
        function(handle, WDA_NONE);
        return;
    }
    // A Windows before 10 version 2004 refuses WDA_EXCLUDEFROMCAPTURE: the window is shown black
    // in captures there instead.
    if (!function(handle, WDA_EXCLUDEFROMCAPTURE)) {
        function(handle, WDA_MONITOR);
    }
}
