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

class QWindow;

/**
 * KHANDAQ (task 18, D11; docs/DESIGN-spaces.md 9.7): a window kept out of screenshots and screen
 * recordings, where the system lets an app ask for it.
 *
 * - Windows: SetWindowDisplayAffinity with WDA_EXCLUDEFROMCAPTURE (Windows 10 version 2004 and
 *   later), WDA_MONITOR before it, which shows the window black; user32 resolved when it runs
 *   (capture_win.cpp).
 * - macOS: the sharing type of the window's NSWindow set to none (capture_osx.mm). Captures made
 *   through ScreenCaptureKit on recent macOS may not keep to it, which the setting's words allow for.
 * - Linux and the rest: no system lets an app ask; canExclude() says so and the setting is not shown
 *   (capture_other.cpp).
 */
namespace Capture {
/** Whether this computer lets the app keep its windows out of captures. */
bool canExclude();
/** Keeps window out of screenshots and screen recordings, or lets it back in. */
void setExcluded(QWindow* window, bool excluded);
} // namespace Capture
