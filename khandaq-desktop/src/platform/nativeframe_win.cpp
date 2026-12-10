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

#include "nativeframe.h"

#include <QColor>
#include <QHash>
#include <QWindow>

#include <windows.h>

namespace {
using SetAttributeFunction = HRESULT(WINAPI*)(HWND window, DWORD attribute, LPCVOID value, DWORD size);

/** dwmapi's DwmSetWindowAttribute, resolved when it runs, as capture_win.cpp resolves its function. */
SetAttributeFunction setAttribute()
{
    static const SetAttributeFunction function = []() -> SetAttributeFunction {
        const HMODULE dwm = LoadLibraryW(L"dwmapi.dll");
        if (dwm == nullptr) {
            return nullptr;
        }
        // Through void (*)(), which GCC's -Wcast-function-type takes for the type of any function.
        return reinterpret_cast<SetAttributeFunction>(
            reinterpret_cast<void (*)()>(GetProcAddress(dwm, "DwmSetWindowAttribute")));
    }();
    return function;
}

/**
 * One brush for each ground, kept as long as the app runs: a window class goes on erasing with the
 * brush it was given after the theme changed.
 */
HBRUSH brushOf(QRgb ground)
{
    static QHash<QRgb, HBRUSH> brushes;
    const auto found = brushes.constFind(ground);
    if (found != brushes.constEnd()) {
        return found.value();
    }
    const HBRUSH brush = CreateSolidBrush(RGB(qRed(ground), qGreen(ground), qBlue(ground)));
    if (brush != nullptr) {
        brushes.insert(ground, brush);
    }
    return brush;
}
} // namespace

int NativeFrame::prepare(QWindow* window, bool dark, const QColor& ground)
{
    if (window == nullptr) {
        return 0;
    }
    const HWND handle = reinterpret_cast<HWND>(window->winId());
    // The brush of the class: every window of the class erases with it from now on, until Qt paints.
    if (ground.isValid()) {
        if (const HBRUSH brush = brushOf(ground.rgb())) {
            SetClassLongPtrW(handle, GCLP_HBRBACKGROUND, reinterpret_cast<LONG_PTR>(brush));
        }
    }
    const SetAttributeFunction function = setAttribute();
    if (function == nullptr) {
        return 0;
    }
    const int taken = askTitle(
        [function, handle](int attribute, bool isDark) {
            const BOOL value = isDark ? TRUE : FALSE;
            return SUCCEEDED(function(handle, static_cast<DWORD>(attribute), &value, sizeof value));
        },
        dark);
    // A title bar already on the screen is drawn again with its frame.
    if (taken != 0 && IsWindowVisible(handle)) {
        SetWindowPos(handle, nullptr, 0, 0, 0, 0,
                     SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED);
    }
    return taken;
}
