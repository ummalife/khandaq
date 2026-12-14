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

#include "callwindow.h"

#include <QGuiApplication>
#include <QWindow>

#include <windows.h>

namespace {
/** A window of the offscreen platform of the tests has no HWND. */
HWND handleOf(QWindow* window)
{
    if (window == nullptr || QGuiApplication::platformName() != QLatin1String("windows")) {
        return nullptr;
    }
    return reinterpret_cast<HWND>(window->winId());
}
} // namespace

// Qt::WindowStaysOnTopHint makes the window topmost and Qt::Tool a tool window without a button on the
// taskbar; Qt::WindowDoesNotAcceptFocus does not mark it WS_EX_NOACTIVATE (seen on the Windows node,
// 14.12.2026), which keeps a click on it from making Khandaq the active program: set here.
void CallWindow::keepOverOthers(QWindow* window)
{
    const HWND handle = handleOf(window);
    if (handle == nullptr) {
        return;
    }
    const LONG_PTR extended = GetWindowLongPtrW(handle, GWL_EXSTYLE);
    if ((extended & WS_EX_NOACTIVATE) == 0) {
        SetWindowLongPtrW(handle, GWL_EXSTYLE, extended | WS_EX_NOACTIVATE);
    }
}

QString CallWindow::nativeState(QWindow* window)
{
    const HWND handle = handleOf(window);
    if (handle == nullptr) {
        return QString();
    }
    const LONG_PTR extended = GetWindowLongPtrW(handle, GWL_EXSTYLE);
    return QStringLiteral("topmost %1 toolwindow %2 noactivate %3")
        .arg((extended & WS_EX_TOPMOST) != 0)
        .arg((extended & WS_EX_TOOLWINDOW) != 0)
        .arg((extended & WS_EX_NOACTIVATE) != 0);
}
