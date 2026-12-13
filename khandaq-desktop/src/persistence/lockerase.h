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
#include <QStringList>

#include <functional>

class Paths;

/**
 * KHANDAQ (task 18, D10; docs/DESIGN-spaces.md 6, 11, 13.3): Erase everything. The lock is the computer's, so the
 * erase is too: every profile of the settings folder and everything the app keeps of them, the second spaces, the
 * lock, Khandaq's entries in the system's credential store, the global settings and the app's data and caches.
 * Nothing on the network is touched, and nothing the person saved in a folder of their own.
 *
 * In two steps, so that no crash or loss of power leaves a lock that opens a profile half erased:
 * - begin, at once: a marker that an erase is under way, then the lock itself. From then nothing opens a profile.
 * - finish, at the next start, before anything of a profile is read: the rest, the marker last. A start that finds
 *   the marker finishes it again, whatever stopped the last one.
 *
 * Where the folders are the app's own they are emptied whole. A portable copy keeps its data beside the program,
 * so there only what the app makes goes, by name, and the portable copy stays portable; so too in a folder that is
 * not surely the app's (no part of its path is named khandaq, below the home folder when it is under it).
 */
namespace LockErase {
/** The marker of an erase under way, in the settings folder. */
extern const QString markerFile;

/** Where the app keeps what it has. */
struct Folders
{
    QString settings;
    QString appData;
    QString appCache;
    /**
     * KHANDAQ (task 16, stage 3, part 3): the folders of every profile's photos (WallpaperPhotos::root: under the
     * local application data, which on Windows lies outside the three above; KHANDAQ (13.12.2026) a portable copy's
     * in its data folder, beside its profiles). Removed whole when it is surely the app's own: a portable copy's
     * wallpapers in its data folder, or a folder of the app's name.
     */
    QString wallpapers;
    /** The folders are those of the program itself (a portable copy). */
    bool portable = false;
    /** Removes an entry of the system's credential store by its name. */
    std::function<void(const QString& name)> forgetCredential;
};

/** The app's folders as paths has them, the system's credential store with them. */
Folders foldersOf(Paths& paths);

/** The names of the profiles of the settings folder, sorted. */
QStringList profiles(const QString& settingsFolder);

/**
 * The first step: the marker, then the lock (the vault, its binding, the state of the tries and its copies). False,
 * and nothing touched, when the marker could not be written.
 */
bool begin(const Folders& folders);

/** Whether an erase is under way. */
bool pending(const QString& settingsFolder);

/** The second step, before anything of a profile is read: what could not be removed, empty when all went. */
QStringList finish(const Folders& folders);
} // namespace LockErase
