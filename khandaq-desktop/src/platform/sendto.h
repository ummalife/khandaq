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

/**
 * KHANDAQ (parity SYS-01): Khandaq in the Send to menu of a file on Windows, a shortcut Khandaq.lnk
 * in the person's SendTo folder that starts the program with the files chosen; the installer puts
 * it there, and Settings puts a portable copy's there or takes it away. Windows runs the shortcut
 * with the files as arguments, and a start with files shares them (Air::Share). Other systems have
 * no such menu: their Open with is declared to the system (the Info.plist of macOS, the .desktop
 * file of Linux).
 */
namespace SendTo {

/** Whether the system has a Send to menu Khandaq can stand in: Windows. */
bool isSupported();

/**
 * The folder of the menu: the person's SendTo; empty where there is none. Test builds
 * (KHANDAQ_SCREENSHOT_HOOK) take KHANDAQ_SHOT_SENDTO instead when it is set, so that a walk never
 * writes into the menu of the computer it runs on.
 */
QString folder();

/** The shortcut of Khandaq in folder. */
QString shortcutPath(const QString& folder);

/** Whether the shortcut in folder is there and starts program. */
bool isOn(const QString& folder, const QString& program);

/**
 * Puts the shortcut to program in folder, in place of any there, or takes Khandaq's away; true
 * when it is as asked.
 */
bool setOn(const QString& folder, const QString& program, bool on);

} // namespace SendTo
