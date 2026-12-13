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

#include "lockerase.h"

#include "locklevel.h"

#include "credentialstore.h"
#include "locksession.h"
#include "paths.h"
#include "wallpaperphotos.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QSaveFile>
#include <QSettings>

namespace {
/** The lock: the vault, its binding, the state of the tries and its key where no credential store keeps it. */
const QStringList lockFiles{QStringLiteral("lock.vault"), QStringLiteral("lock.pepper"), QStringLiteral("lock.state"),
                            QStringLiteral("lock.state-key")};
/** The copies of the state of the tries in the credential store (LockStore). */
const QStringList lockCredentials{QStringLiteral("lock:state-key"), QStringLiteral("lock:state-copy")};
const QString globalSettings = QStringLiteral("khandaq.ini");

/** What a portable copy keeps beside the program, by name, besides the files of each profile. */
const QStringList portableFiles{QStringLiteral("khandaq.log"),           QStringLiteral("khandaq.log.1"),
                                QStringLiteral("bootstrapNodes.json"),   QStringLiteral("bootstrapNodes.backup.json"),
                                QStringLiteral("pending-link.json")};
const QStringList portableFolders{QStringLiteral("avatars"),         QStringLiteral("voice"),
                                  QStringLiteral("images"),          QStringLiteral("held-files"),
                                  QStringLiteral("update-manifest"), QStringLiteral("spaces"),
                                  QStringLiteral("screenshots"),     QStringLiteral("transfers"),
                                  QStringLiteral("profiles")};
/** The files of a profile beside its .tox, and the folder of its saved files. */
const QStringList profileEndings{QStringLiteral(".tox"),    QStringLiteral(".db"),     QStringLiteral(".db-wal"),
                                 QStringLiteral(".db-shm"), QStringLiteral(".ini"),    QStringLiteral(".lock"),
                                 QStringLiteral(".saved"),  LockLevel::fileSuffix()};

/**
 * A folder that is surely the app's own and none of the person's: absolute, not a root nor the home folder, and with
 * a part named khandaq. Under the home folder the part is looked for below it only: a home that is itself named
 * khandaq (a user of that name) would otherwise make ~/.cache the app's. A folder that fails is never emptied.
 */
bool ownFolder(const QString& path)
{
    if (path.isEmpty()) {
        return false;
    }
    const QString clean = QDir::cleanPath(QDir(path).absolutePath());
    const QString home = QDir::cleanPath(QDir::homePath());
    if (QDir(clean).isRoot() || clean == home) {
        return false;
    }
    const QString underHome = home + QLatin1Char('/');
    const QString looked = clean.startsWith(underHome) ? clean.mid(underHome.size()) : clean;
    // split() alone: SkipEmptyParts moved in Qt 5.14, and an empty part names nothing.
    for (const QString& part : looked.split(QLatin1Char('/'))) {
        if (part.compare(QLatin1String("khandaq"), Qt::CaseInsensitive) == 0) {
            return true;
        }
    }
    return false;
}

/** Removes a file or a folder with what it holds; true when nothing of it is left. */
bool removeEntry(const QString& path)
{
    const QFileInfo info(path);
    if (!info.exists() && !info.isSymLink()) {
        return true;
    }
    if (info.isDir() && !info.isSymLink()) {
        return QDir(path).removeRecursively();
    }
    return QFile::remove(path);
}

void removeInto(const QString& path, QStringList& left)
{
    if (!removeEntry(path)) {
        left.append(path);
    }
}

void forget(const LockErase::Folders& folders, const QString& name)
{
    if (folders.forgetCredential) {
        folders.forgetCredential(name);
    }
}

/** The lock goes: first of all, at begin and again at finish. */
void removeLock(const LockErase::Folders& folders, QStringList& left)
{
    const QDir settings(folders.settings);
    for (const QString& name : lockFiles) {
        removeInto(settings.filePath(name), left);
    }
    // KHANDAQ (task 18, D6): the profiles' passwords sealed under the lock go with it.
    for (const QString& profile : LockLevel::profiles(folders.settings)) {
        removeInto(LockLevel::pathOf(folders.settings, profile), left);
    }
    for (const QString& name : lockCredentials) {
        forget(folders, name);
    }
}

/** Every entry of an own folder but the marker. */
void emptyFolder(const QString& folder, QStringList& left)
{
    const QDir dir(folder);
    const QFileInfoList entries =
        dir.entryInfoList(QDir::AllEntries | QDir::NoDotAndDotDot | QDir::Hidden | QDir::System);
    for (const QFileInfo& entry : entries) {
        if (entry.fileName() == LockErase::markerFile) {
            continue;
        }
        removeInto(entry.absoluteFilePath(), left);
    }
}

/** In a folder that is not only the app's: what the app makes there, by name. */
void eraseByName(const QString& folder, const QStringList& names, QStringList& left)
{
    const QDir dir(folder);
    for (const QString& name : names) {
        for (const QString& ending : profileEndings) {
            removeInto(dir.filePath(name + ending), left);
        }
    }
    for (const QString& file : portableFiles) {
        removeInto(dir.filePath(file), left);
    }
    for (const QString& sub : portableFolders) {
        removeInto(dir.filePath(sub), left);
    }
    removeInto(dir.filePath(globalSettings), left);
}

/** A portable copy keeps saying so in its global settings, as the copy beside the program it is. */
void stayPortable(const QString& folder)
{
    QSettings portable(QDir(folder).filePath(globalSettings), QSettings::IniFormat);
    portable.setIniCodec("UTF-8");
    portable.beginGroup(QStringLiteral("Advanced"));
    portable.setValue(QStringLiteral("makeToxPortable"), true);
    portable.endGroup();
    portable.sync();
}
} // namespace

namespace LockErase {
const QString markerFile = QStringLiteral("erase.pending");

Folders foldersOf(Paths& paths)
{
    Folders folders;
    folders.settings = paths.getSettingsDirPath();
    folders.appData = paths.getAppDataDirPath();
    folders.appCache = paths.getAppCacheDirPath();
    folders.wallpapers = WallpaperPhotos::root(paths);
    folders.portable = paths.isPortable();
    folders.forgetCredential = [](const QString& name) {
        if (CredentialStore::isSupported()) {
            CredentialStore::remove(name);
        }
    };
    return folders;
}

QStringList profiles(const QString& settingsFolder)
{
    QStringList names;
    const QFileInfoList files =
        QDir(settingsFolder).entryInfoList({QStringLiteral("*.tox")}, QDir::Files, QDir::Name | QDir::IgnoreCase);
    for (const QFileInfo& file : files) {
        names.append(file.completeBaseName());
    }
    return names;
}

bool begin(const Folders& folders)
{
    if (folders.settings.isEmpty() || !QDir().mkpath(folders.settings)) {
        return false;
    }
    // The marker first: a start that finds it finishes the erase, whatever stops this one.
    QSaveFile marker(QDir(folders.settings).filePath(markerFile));
    if (!marker.open(QIODevice::WriteOnly) || marker.write("erase\n") < 0 || !marker.commit()) {
        return false;
    }
    // Then the lock: from now on nothing opens a profile.
    QStringList left;
    removeLock(folders, left);
    return true;
}

bool pending(const QString& settingsFolder)
{
    return !settingsFolder.isEmpty() && QFile::exists(QDir(settingsFolder).filePath(markerFile));
}

QStringList finish(const Folders& folders)
{
    QStringList left;
    removeLock(folders, left);
    const QStringList names = profiles(folders.settings);
    for (const QString& name : names) {
        // The password kept for logging in by itself goes with its profile.
        forget(folders, name);
    }
    // A folder that is the app's own is emptied whole; one beside the program (portable) or one that is not surely
    // the app's loses what the app makes there, by name.
    QStringList done;
    for (const QString& folder : {folders.settings, folders.appData, folders.appCache}) {
        const QString clean = QDir::cleanPath(QDir(folder).absolutePath());
        if (folder.isEmpty() || done.contains(clean)) {
            continue;
        }
        done.append(clean);
        if (!folders.portable && ownFolder(folder)) {
            emptyFolder(folder, left);
        } else {
            eraseByName(folder, names, left);
        }
    }
    // KHANDAQ (task 16, stage 3, part 3): every profile's photos, wherever the local application data is; a photo
    // that outlived the erase would break its promise. KHANDAQ (13.12.2026): a portable copy's lie beside its
    // profiles, in its data folder, whatever that folder is called.
    const bool beside =
        folders.portable && !folders.wallpapers.isEmpty() && !folders.appData.isEmpty()
        && QDir::cleanPath(QDir(folders.wallpapers).absolutePath())
               == QDir::cleanPath(QDir(folders.appData).absoluteFilePath(QStringLiteral("wallpapers")));
    if (beside || ownFolder(folders.wallpapers)) {
        removeInto(folders.wallpapers, left);
    }
    if (folders.portable) {
        stayPortable(folders.settings);
    }
    // The marker last, once nothing is left: a start that finds it tries again.
    if (left.isEmpty()) {
        removeInto(QDir(folders.settings).filePath(markerFile), left);
    }
    return left;
}
} // namespace LockErase
