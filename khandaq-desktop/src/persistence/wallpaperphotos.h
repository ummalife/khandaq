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

#include <QByteArray>
#include <QJsonObject>
#include <QMutex>
#include <QSet>
#include <QString>
#include <QStringList>

#include <functional>

class Paths;

/**
 * KHANDAQ (task 16, stage 3, part 3): the folder of a profile's photos (design/DESIGN.md, "Your
 * photo"): wallpapers/<the profile's public key, upper case hex> under the local application data
 * (QStandardPaths::AppLocalDataLocation: on Windows the local application data, which does not
 * roam), left out of Time Machine on macOS; a portable copy keeps the folder wallpapers beside its
 * profiles, in its own data folder (13.12.2026). A photo is written as <id>.jpg.part and renamed to
 * <id>.jpg, and the document is written while the folder is held, so the sweep, which takes the
 * folder too, never comes between them; the sweep deletes every name the document does not keep.
 *
 * Beside each folder lies <folder>.owner, holding the name of its profile's .tox file and no key, so
 * that a profile removed without being opened (from the login screen, its password forgotten) takes
 * its folder with it. Nothing here logs a path, a file name or an id: at most the step that failed
 * and a size in bytes.
 */
class WallpaperPhotos
{
public:
    /**
     * Where the folders of every profile lie: wallpapers in the data folder of a portable copy,
     * beside its profiles, as everything of it; else systemRoot.
     */
    static QString root(const Paths& paths);
    /**
     * wallpapers under the local application data: an installed Khandaq's root, and where a
     * portable copy kept its photos before 13.12.2026.
     */
    static QString systemRoot();
    /** Whether an installed Khandaq has a profile whose .tox file is toxFile (its settings folder). */
    static bool installedHas(const QString& toxFile);
    /**
     * KHANDAQ (13.12.2026): the photos an earlier version of a portable copy left in oldRoot (the
     * local application data) come into newRoot (beside the copy's profiles): the folder of
     * publicKey whose owner file names toxFile, when newRoot has no folder of that key yet. It moves,
     * owner file and all; when shared (an installed Khandaq has a profile of that file name, whose
     * folder it may be: installedHas), its photos are copied, a partial .part left out, and the
     * folder stays. A folder of any other owner or key is not touched. False when something could
     * not come; nothing then stays half made in newRoot. The sweep of the opening follows, as
     * always.
     */
    static bool bringOver(const QString& oldRoot, const QString& newRoot, const QString& publicKey,
                          const QString& toxFile, bool shared);
    /**
     * How bringOver renames a folder (QDir::rename); a test stands in for another volume, where no
     * rename holds and the photos are copied, then removed from where they were.
     */
    static std::function<bool(const QString& from, const QString& to)> renameFolder;
    /** The folder of a profile in root: its public key in upper case hexadecimal. */
    static QString folderOf(const QString& root, const QString& publicKey);
    /** The owner file beside a folder: "<folder>.owner". */
    static QString ownerOf(const QString& folder);
    /** Removes a folder with all it holds and its owner file; true when nothing of them is left. */
    static bool removeFolder(const QString& folder);
    /**
     * Removes every folder of root whose owner file names toxFile (a profile's .tox file name), with
     * that owner file: a profile removed without being opened. Returns what could not go.
     */
    static QStringList removeOwnedBy(const QString& root, const QString& toxFile);
    /** Every owner file of root that names oldToxFile names newToxFile: a profile renamed. */
    static void renameOwner(const QString& root, const QString& oldToxFile,
                            const QString& newToxFile);

    /**
     * The profile opened: its folder and its .tox file name. Where the folder is, its owner file is
     * written again when it is missing or names another, and its backup mark set again.
     */
    void open(const QString& folder, const QString& toxFile);
    /** The profile renamed while it is open: its owner file names the new file. */
    void rename(const QString& toxFile);
    /** The profile closed: no folder until the next opens. */
    void close();
    /** The folder of the profile open; empty when none is. */
    QString folder() const;
    /** The file of an id in the folder; empty when no profile is open or the id is not one. */
    QString pathOf(const QString& id) const;
    /** Whether the file of an id is in the folder. */
    bool has(const QString& id) const;
    /**
     * The file of a new photo: the folder made when it is not there yet (with its owner file and its
     * backup mark), jpeg written as <id>.jpg.part and renamed to <id>.jpg, then written() (the
     * document) while the folder is still held. False, with nothing of the file left and written()
     * not called, when it could not be written.
     */
    bool store(const QString& id, const QByteArray& jpeg, const std::function<void()>& written);
    /**
     * The sweep (derive.photos_to_delete): every name of the folder that is not "<id>.jpg" for an id
     * document() names is deleted, a partial file, another spelling or any other file included.
     * document is asked while the folder is held.
     */
    void sweep(const std::function<QJsonObject()>& document);

private:
    /** Writes the owner file and the backup mark of a folder that exists. */
    void mark(const QString& at, const QString& toxFile) const;

    mutable QMutex lock;
    QString path;
    QString owner;
};
