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

#include <QByteArray>
#include <QString>
#include <QStringList>

/**
 * KHANDAQ (task 18, D7; docs/DESIGN-spaces.md 3.1, 3.3, 9.11): where the second space of this computer lives. A space
 * is a profile of its own, kept in spaces/<id>/ of the settings folder, where <id> is 16 random bytes as 32 lowercase
 * hex characters and nothing derived from a name or a Tox ID. Its files take the name "space" there, so the profile's
 * name is the relative path spaces/<id>/space: every file a profile keeps beside its .tox lands in the space's folder,
 * and the listing of profiles, which reads only the settings folder itself, never sees it.
 *
 * A space's profile is never the current profile of the global settings, never in the system's credential store, and
 * while it is the live space the log takes no line at all and the global settings are not written (live()).
 *
 * Its profile secret (the password of its files) is random and kept only in its key.bin, sealed under the space's SK
 * with the space id in the associated data (5.4), the format of LockVault::sealProfileSecret.
 *
 * Everything of the second space sits behind the build switch (cmake -DSPACES=ON, off by default): with it off,
 * enabled() is false and nothing makes a space.
 */
namespace Spaces {
/** The build switch of the second space (KHANDAQ_SPACES); a test may turn it on for itself. */
bool enabled();
/** Tests only: the switch as a test needs it. */
void setEnabledForTest(bool on);

constexpr int idSize = LockVault::spaceIdSize;
/** No key.bin is larger: a profile secret is short. */
constexpr int maxKeyFileSize = 4096;

/** The folder of the spaces in the settings folder. */
QString folderName();
/** The name the files of a space's profile take in its folder. */
QString fileBase();
/** The file of the profile secret in a space's folder. */
QString keyFile();

/** A new space id: 16 random bytes. */
QByteArray newId();
/** The id as its folder is named: 32 lowercase hex characters; empty for an id of another size. */
QString idText(const QByteArray& id);
/** The id a folder name stands for; false for anything but 32 lowercase hex characters. */
bool idOf(const QString& text, QByteArray& id);

/** The profile name of the space id: spaces/<id>/space, relative to the settings folder. */
QString profileName(const QByteArray& id);
/** Whether name is the profile name of a space, and only then: spaces/<32 lowercase hex>/space. */
bool isSpaceName(const QString& name);
/** The id in the profile name of a space; false for any other name. */
bool idOfName(const QString& name, QByteArray& id);

/** The folder of the space id in settingsFolder, ending with "/". */
QString folderOf(const QString& settingsFolder, const QByteArray& id);
/**
 * The folder a profile keeps its files in: the space's folder for a space's name, else settingsFolder itself. Ends
 * with "/".
 */
QString folderOfProfile(const QString& settingsFolder, const QString& name);

/** The ids of the space folders in settingsFolder, sorted, as their folders name them. */
QStringList ids(const QString& settingsFolder);
/** Whether settingsFolder holds a space folder. */
bool present(const QString& settingsFolder);
/**
 * Every folder under spaces/ removed, but the one of keep when it is given; true when nothing else is left there.
 */
bool removeAll(const QString& settingsFolder, const QByteArray& keep = QByteArray());

/** A random profile secret for a new space: 32 random bytes as unpadded base64url. */
QString newSecret();
/**
 * secret sealed under sk into the key.bin of the space id, whole or not at all (a temporary file, synced, then
 * renamed), readable by this user only; the folder is made when it is not there.
 */
bool writeSecret(const QString& settingsFolder, const QByteArray& id, const LockVault::SecretKey& sk,
                 const QString& secret);
/** The secret in the key.bin of the space id; false for no file, one too large, a damaged one or another SK. */
bool readSecret(const QString& settingsFolder, const QByteArray& id, const LockVault::SecretKey& sk, QString& secret);

/**
 * Whether a second space is the live space now (3.3): from just before its profile is read until its profile is gone
 * and the global settings are read again. Meanwhile the log takes no line (9.11) and the global settings, which the
 * main space reads, are not written.
 */
bool live();
void setLive(bool on);

/**
 * KHANDAQ (task 18, D9; DESIGN-spaces.md 3.1): the plain folder (SpaceFiles::openFolder) of the live second space, set
 * once its files are back in it and cleared when it closes; empty while the main space is open.
 */
QString openFolder();
void setOpenFolder(const QString& folder);
/** The folder of the app's own media (voice notes, video messages, pasted pictures): appDataDir, or the live second
 * space's plain folder. */
QString mediaRoot(const QString& appDataDir);
/** Where a file that comes by itself goes: folder, or in the live second space its own files folder, never the
 * person's Downloads (3.1). */
QString filesFolderOr(const QString& folder);
} // namespace Spaces
