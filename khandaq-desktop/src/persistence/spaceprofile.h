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

#include "lockvault.h"

#include <QString>

#include <memory>

class CameraSource;
class IMessageBoxManager;
class Profile;
class ToxEncrypt;
class QCommandLineParser;
class Settings;

/**
 * KHANDAQ (task 18, D8; docs/DESIGN-spaces.md 3.3, 5.5, 5.7): the second space's profile opened and closed, as Nexus
 * switches to it and back. The main space's profile is gone before open() is called: one live space at a time.
 *
 * open() makes the space live before anything of it is read (the log takes no line, the global settings are not
 * written: Spaces::live), reads its secret from its key.bin under the slot's SK, and opens its profile with it, or
 * makes it with a new Tox ID the first time. closed(), once its profile is gone, reads the global settings again as the
 * main space left them, and only then is the space no longer live.
 */
namespace SpaceProfile {
enum class Failure
{
    None,
    /** No key.bin that opens under the slot's SK. */
    Key,
    /** The profile did not open or could not be made. */
    Profile,
};

/** The profile of the space the slot holds; null on failure, with the space not live. */
Profile* open(Settings& settings, const LockVault::SlotContents& slot, CameraSource& cameraSource,
              IMessageBoxManager& messageBoxManager, Failure* failure = nullptr);

/**
 * The space's profile is gone: KHANDAQ (task 18, D9) its plain files sealed into its store with key (when given) and
 * its plain folder removed, then the global settings read again, and only then the space no longer live.
 */
void closed(Settings& settings, const QString& spaceFolder = QString(),
            const std::shared_ptr<const ToxEncrypt>& key = std::shared_ptr<const ToxEncrypt>());

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 3.1): the profile file at path (no larger than ProfileFile::maxBytes), opened
 * with password when it is encrypted, written as the save of the space id in settingsFolder under secret, so that its
 * Tox ID becomes the space's account. The file at path is only read. False, with nothing written, on any failure.
 */
bool importSave(const QString& path, const QString& password, const QString& settingsFolder, const QByteArray& id,
                const QString& secret);
} // namespace SpaceProfile
