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
 * KHANDAQ (task 16, stage 3, part 3): a folder left out of the system's backups (design/DESIGN.md,
 * "Your photo", where it lives). On macOS Time Machine's mark, sticky (CSBackupSetItemExcluded):
 * the folder keeps it wherever it moves. Windows and Linux have no system rule to mark.
 */
namespace BackupExclusion {
/** Marks the folder at path as left out of the system's backups; false when the system refused. True where there is no mark. */
bool exclude(const QString& path);
/** Whether the system's backups leave the folder at path out: on macOS the mark read back; false elsewhere. */
bool isExcluded(const QString& path);
/** Whether this system has a mark at all: macOS. */
bool hasMark();
} // namespace BackupExclusion
