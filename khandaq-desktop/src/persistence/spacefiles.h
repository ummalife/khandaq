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

#include <QHash>
#include <QMap>
#include <QPair>
#include <QString>

class ToxEncrypt;

/**
 * KHANDAQ (task 18, D9; docs/DESIGN-spaces.md 3.1, F12): the files of the second space, in its folder and encrypted.
 *
 * While the space is open, what its window writes and reads (files that came by themselves, voice notes, video
 * messages, pasted pictures, the copies of Saved Messages, the photos of chat backgrounds, the files of groups) is in
 * the plain folder open/ of the space, as temporary copies (3.1: "temporary copies in the space's folder, removed when
 * it closes"). Every file there is kept encrypted in store/, with the profile's key as the avatars are (ToxEncrypt), in
 * chunks so that a file of any size is read and written in bounded memory: a file whose content stood still since the
 * last pass is sealed while the space is open, every one when it closes, and then open/ is removed. Opening the space
 * brings them back from store/. Whatever stopped the app with the space open, the next start removes open/ before
 * anything else, so no plain copy outlives the session that made it; a file not sealed by then is lost with it.
 *
 * store/ holds files of random names and an encrypted manifest of their paths: nothing there names a file, a contact
 * or a chat. Nothing here logs a path or a name.
 */
namespace SpaceFiles {
/** The plain folder of a space folder while it is open, ending with "/". */
QString openFolder(const QString& spaceFolder);
/** The encrypted folder of a space folder, ending with "/". */
QString storeFolder(const QString& spaceFolder);

/** The plain bytes in one sealed chunk, at most. */
constexpr qint64 chunkSize = 1024 * 1024;

/** The file at plainPath sealed with key into sealedPath, whole or not at all. */
bool seal(const ToxEncrypt& key, const QString& plainPath, const QString& sealedPath);
/** The file sealedPath opened with key into plainPath, whole or not at all: false for any chunk that does not open,
 * comes out of its order, or is missing at the end. */
bool unseal(const ToxEncrypt& key, const QString& sealedPath, const QString& plainPath);

/** What the manifest keeps of a file: its name in store/, and its size and time when it was sealed. */
struct Entry
{
    Entry() = default;
    Entry(const QString& name_, qint64 size_, qint64 modified_)
        : name(name_)
        , size(size_)
        , modified(modified_)
    {
    }
    QString name;
    qint64 size = -1;
    qint64 modified = -1;
};
using Manifest = QMap<QString, Entry>;

/** The manifest of storeFolder; an empty one when there is none, false when it does not open. */
bool readManifest(const ToxEncrypt& key, const QString& storeFolder, Manifest& manifest);
/** The manifest written whole or not at all. */
bool writeManifest(const ToxEncrypt& key, const QString& storeFolder, const Manifest& manifest);

/** What a pass of keep() saw of each plain file (its size and time), so that the next pass knows it stood still. */
using Seen = QHash<QString, QPair<qint64, qint64>>;

/**
 * The plain files of the space sealed into its store: every new or changed one when final, else those that stood
 * still since the pass before (seen); a file gone from open/ goes from store/. The number of files sealed or removed,
 * -1 when the manifest does not open.
 */
int keep(const ToxEncrypt& key, const QString& spaceFolder, bool final, Seen* seen = nullptr);

/** Every file of the store back as its plain copy in open/, at its path; one that does not open is left out. The
 * number brought back, -1 when the manifest does not open. */
int restore(const ToxEncrypt& key, const QString& spaceFolder);

/** open/ of the space removed; true when nothing of it is left. */
bool removeOpen(const QString& spaceFolder);
/** open/ of every space of settingsFolder removed: the first thing a start does. */
void removeEveryOpen(const QString& settingsFolder);
} // namespace SpaceFiles
