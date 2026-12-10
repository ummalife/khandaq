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

#include <functional>

class QColor;
class QWindow;

/**
 * KHANDAQ (SET-05): what the system draws of a window before the app paints it, in the app's theme
 * from the window's first frame.
 *
 * - Windows: the class of a Qt 5 window erases with the system's window colour, white in a dark
 *   system too, until Qt paints its first frame; and a title bar is light unless the app asks for
 *   the dark one. prepare() gives the window's class the ground of the theme (GCLP_HBRBACKGROUND)
 *   and asks DWM for the title bar of the theme (DWMWA_USE_IMMERSIVE_DARK_MODE: 20 since Windows 10
 *   version 2004, 19 on 1809 to 1909); dwmapi is resolved when it runs, and a Windows that takes
 *   neither keeps its title bar (nativeframe_win.cpp).
 * - macOS and Linux: nothing; the system draws the frame in its own appearance
 *   (nativeframe_other.cpp).
 */
namespace NativeFrame {
/** The DWM attribute that took the title bar of the theme, 20 or 19; 0 when none did, and elsewhere. */
int prepare(QWindow* window, bool dark, const QColor& ground);

/** What asks the system for a title bar through one attribute; true when the system took it. */
using TitleRequest = std::function<bool(int attribute, bool dark)>;
/**
 * Asks for the dark or the light title bar through 20, then through 19 when 20 is refused (a
 * Windows before version 2004); the attribute that took it, or 0. Only prepare() asks the system;
 * this is the order of the asking, on every system so that its tests run everywhere.
 */
int askTitle(const TitleRequest& request, bool dark);
} // namespace NativeFrame
