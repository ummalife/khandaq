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

#include <functional>

class IProfileInfo;
class QWidget;

/**
 * KHANDAQ (PRF-02, 12.12.2026): Export profile on the desktop (docs/PROFILE-BACKUP.md sections 7 and 8, W1 to W16):
 * the encrypted backup first and the .tox file under it; the sheet of the backup with its password twice under the
 * rule of every new password, Include files (on) and Include my photos (off, only while a photo of a wallpaper is
 * here); then where to save it, and a bar with Cancel while it is sealed off the main thread. A backup that did not
 * finish leaves no file. The password goes nowhere but into the key of the file.
 */
namespace AirBackup {

/** Export profile over anchor's window: exportTox is the way of the .tox file. */
void askExport(QWidget* anchor, IProfileInfo& info, const std::function<void()>& exportTox);

/**
 * The sheet of a backup (W5 to W13), over anchor's window. path, when given, is where the backup goes instead of
 * the dialog of the system (the walk of the screenshot hook and the tests).
 */
void askBackup(QWidget* anchor, IProfileInfo& info, const QString& path = QString());

} // namespace AirBackup
