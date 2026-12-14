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

#include <QString>

class QWindow;

/**
 * KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 5): what a system needs, past Qt's flags
 * (Qt::Tool, Qt::WindowStaysOnTopHint, Qt::WindowDoesNotAcceptFocus), to keep the small window of a
 * call over other programs.
 *
 * - macOS (callwindow_osx.mm): the panel does not make Khandaq the active program when it is pressed
 *   (NSWindowStyleMaskNonactivatingPanel), stays when Khandaq is not active, and stands on every
 *   desktop (Space) and over a program in full screen (NSWindowCollectionBehaviorCanJoinAllSpaces,
 *   NSWindowCollectionBehaviorFullScreenAuxiliary).
 * - Windows (callwindow_win.cpp): a click on it does not make Khandaq active (WS_EX_NOACTIVATE, which
 *   Qt::WindowDoesNotAcceptFocus does not set); Qt's flags do the rest.
 * - Linux (callwindow_other.cpp): Qt's flags do it all; nothing more.
 */
namespace CallWindow {
/** Called once the window has its native window, before it is first shown, and at every show. */
void keepOverOthers(QWindow* window);
/**
 * What the system holds for a window that shows, in words for the walks of test builds: on macOS its
 * level and how it joins Spaces and full screens, on Windows whether it is topmost, a tool window and
 * never activated; empty elsewhere.
 */
QString nativeState(QWindow* window);
} // namespace CallWindow
