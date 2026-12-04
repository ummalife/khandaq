/*
    Copyright © 2014-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include <QtGlobal>

#ifdef QTOX_PLATFORM_EXT

class Settings;
class QString;
namespace Platform {
bool setAutorun(const Settings& settings, bool on);
bool getAutorun(const Settings& settings);
#ifdef Q_OS_MACOS
// KHANDAQ (task 19C, SYS-03): the launch agent that starts Khandaq with the Mac, written at `file`. It runs
// `program -p profile`, as the start with Windows and Linux does, so the current profile opens by itself where it
// can; with no current profile it runs the program alone. setAutorun writes it in ~/Library/LaunchAgents.
bool writeLaunchAgent(const QString& file, const QString& program, const QString& profile, bool on);
// KHANDAQ (task 19C, SYS-03): a launch agent written by an older version runs the program with no profile. Once a
// profile is open, an agent at `file` that is ours (its label and `program`), starts Khandaq (RunAtLoad) and names
// no profile (-p) is written again with `profile`; any other agent, or none, is left as it is. True when written.
bool migrateLaunchAgent(const QString& file, const QString& program, const QString& profile);
// The migration above for the agent in ~/Library/LaunchAgents and the program that runs now.
void migrateAutorun(const Settings& settings);
#endif
}

#endif // QTOX_PLATFORM_EXT
