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

#include "backupexclusion.h"

// Windows and Linux have no system rule to mark: the folder lies under the local application data, which on Windows
// does not roam.
namespace BackupExclusion {
bool exclude(const QString&)
{
    return true;
}

bool isExcluded(const QString&)
{
    return false;
}

bool hasMark()
{
    return false;
}
} // namespace BackupExclusion
