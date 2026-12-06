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

#include <QFile>

#include <CoreServices/CoreServices.h>

namespace {
/** The folder as a file URL, or none; the caller releases it. */
CFURLRef urlOf(const QString& path)
{
    const QByteArray bytes = QFile::encodeName(path);
    return CFURLCreateFromFileSystemRepresentation(kCFAllocatorDefault,
                                                   reinterpret_cast<const UInt8*>(bytes.constData()),
                                                   bytes.size(), true);
}
} // namespace

namespace BackupExclusion {
bool exclude(const QString& path)
{
    CFURLRef const url = urlOf(path);
    if (!url) {
        return false;
    }
    // Sticky (excludeByPath false): the mark is the folder's own and moves with it.
    const OSStatus status = CSBackupSetItemExcluded(url, true, false);
    CFRelease(url);
    return status == noErr;
}

bool isExcluded(const QString& path)
{
    CFURLRef const url = urlOf(path);
    if (!url) {
        return false;
    }
    Boolean byPath = false;
    const Boolean excluded = CSBackupIsItemExcluded(url, &byPath);
    CFRelease(url);
    return excluded;
}

bool hasMark()
{
    return true;
}
} // namespace BackupExclusion
