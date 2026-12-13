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

#include "wallpaperphotos.h"

#include "src/model/air/airphoto.h"
#include "src/persistence/paths.h"
#include "src/platform/backupexclusion.h"

#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QMutexLocker>
#include <QSaveFile>
#include <QStandardPaths>

namespace {
const QString ownerEnding = QStringLiteral(".owner");
const QString partEnding = QStringLiteral(".part");

/** What an owner file names; empty when it cannot be read. */
QString ownerIn(const QString& file)
{
    QFile owner(file);
    if (!owner.open(QIODevice::ReadOnly)) {
        return QString();
    }
    // A name is short: more than this is no owner file of ours.
    return QString::fromUtf8(owner.read(4096)).trimmed();
}

bool writeOwner(const QString& file, const QString& toxFile)
{
    QSaveFile owner(file);
    return owner.open(QIODevice::WriteOnly) && owner.write(toxFile.toUtf8() + '\n') >= 0
           && owner.commit();
}

bool removeEntry(const QFileInfo& entry)
{
    if (entry.isDir() && !entry.isSymLink()) {
        return QDir(entry.absoluteFilePath()).removeRecursively();
    }
    return QFile::remove(entry.absoluteFilePath());
}
} // namespace

std::function<bool(const QString& from, const QString& to)> WallpaperPhotos::renameFolder =
    [](const QString& from, const QString& to) { return QDir().rename(from, to); };

QString WallpaperPhotos::root(const Paths& paths)
{
    // A portable copy keeps its photos beside its profiles, as everything of it, never in the
    // local application data of the person whose computer it runs on.
    if (paths.isPortable()) {
        return QDir(paths.getAppDataDirPath()).filePath(QStringLiteral("wallpapers"));
    }
    return systemRoot();
}

bool WallpaperPhotos::installedHas(const QString& toxFile)
{
    return !toxFile.isEmpty()
           && QFileInfo::exists(QDir(Paths::systemSettingsDirPath()).filePath(toxFile));
}

bool WallpaperPhotos::bringOver(const QString& oldRoot, const QString& newRoot,
                                const QString& publicKey, const QString& toxFile, bool shared)
{
    if (oldRoot.isEmpty() || newRoot.isEmpty() || toxFile.isEmpty()
        || QDir::cleanPath(QDir(oldRoot).absolutePath())
               == QDir::cleanPath(QDir(newRoot).absolutePath())) {
        return true;
    }
    const QString from = folderOf(oldRoot, publicKey);
    const QString to = folderOf(newRoot, publicKey);
    if (from.isEmpty() || !QFileInfo(from).isDir() || ownerIn(ownerOf(from)) != toxFile
        || QFileInfo::exists(to)) {
        return true;
    }
    if (!QDir().mkpath(newRoot)) {
        qWarning() << "Wallpaper photos: the folder of a portable copy could not be made";
        return false;
    }
    // Surely the copy's: the same volume renames it at once, owner file and all.
    if (!shared && renameFolder && renameFolder(from, to)) {
        if (!QFile::rename(ownerOf(from), ownerOf(to))) {
            writeOwner(ownerOf(to), toxFile);
            QFile::remove(ownerOf(from));
        }
        return true;
    }
    // Another volume, or a folder an installed Khandaq may use: its photos are copied, one by one.
    bool copied = QDir().mkpath(to);
    const QFileInfoList photos = QDir(from).entryInfoList(QDir::Files | QDir::Hidden);
    for (const QFileInfo& photo : photos) {
        if (!copied) {
            break;
        }
        if (photo.isSymLink() || photo.fileName().endsWith(partEnding)) {
            continue;
        }
        copied = QFile::copy(photo.absoluteFilePath(), QDir(to).filePath(photo.fileName()));
    }
    copied = copied && writeOwner(ownerOf(to), toxFile);
    if (!copied) {
        qWarning() << "Wallpaper photos: the photos of a portable copy could not be brought over";
        removeFolder(to);
        return false;
    }
    if (!shared && !removeFolder(from)) {
        qWarning() << "Wallpaper photos: the folder they were brought from stays";
    }
    return true;
}

QString WallpaperPhotos::systemRoot()
{
    const QString base = QStandardPaths::writableLocation(QStandardPaths::AppLocalDataLocation);
    return base.isEmpty() ? QString() : QDir(base).filePath(QStringLiteral("wallpapers"));
}

QString WallpaperPhotos::folderOf(const QString& root, const QString& publicKey)
{
    if (root.isEmpty() || publicKey.isEmpty()) {
        return QString();
    }
    return QDir(root).filePath(publicKey.toUpper());
}

QString WallpaperPhotos::ownerOf(const QString& folder)
{
    return QDir::cleanPath(folder) + ownerEnding;
}

bool WallpaperPhotos::removeFolder(const QString& folder)
{
    if (folder.isEmpty()) {
        return true;
    }
    bool gone = true;
    QDir photos(folder);
    if (photos.exists() && !photos.removeRecursively()) {
        gone = false;
    }
    const QString owner = ownerOf(folder);
    if (QFile::exists(owner) && !QFile::remove(owner)) {
        gone = false;
    }
    if (!gone) {
        qWarning() << "Wallpaper photos: a profile's folder could not be removed";
    }
    return gone;
}

QStringList WallpaperPhotos::removeOwnedBy(const QString& root, const QString& toxFile)
{
    QStringList left;
    if (root.isEmpty() || toxFile.isEmpty()) {
        return left;
    }
    const QDir dir(root);
    const QFileInfoList owners =
        dir.entryInfoList({QStringLiteral("*") + ownerEnding}, QDir::Files | QDir::Hidden);
    for (const QFileInfo& owner : owners) {
        if (ownerIn(owner.absoluteFilePath()) != toxFile) {
            continue;
        }
        const QString folder = owner.absoluteFilePath().chopped(ownerEnding.size());
        if (!removeFolder(folder)) {
            left.append(folder);
        }
    }
    return left;
}

void WallpaperPhotos::renameOwner(const QString& root, const QString& oldToxFile,
                                  const QString& newToxFile)
{
    if (root.isEmpty() || oldToxFile.isEmpty() || newToxFile.isEmpty()) {
        return;
    }
    const QFileInfoList owners =
        QDir(root).entryInfoList({QStringLiteral("*") + ownerEnding}, QDir::Files | QDir::Hidden);
    for (const QFileInfo& owner : owners) {
        if (ownerIn(owner.absoluteFilePath()) == oldToxFile
            && !writeOwner(owner.absoluteFilePath(), newToxFile)) {
            qWarning() << "Wallpaper photos: an owner file could not be written";
        }
    }
}

void WallpaperPhotos::mark(const QString& at, const QString& toxFile) const
{
    if (!toxFile.isEmpty() && ownerIn(ownerOf(at)) != toxFile && !writeOwner(ownerOf(at), toxFile)) {
        qWarning() << "Wallpaper photos: an owner file could not be written";
    }
    if (!BackupExclusion::exclude(at)) {
        qWarning() << "Wallpaper photos: the folder could not be left out of backups";
    }
}

void WallpaperPhotos::open(const QString& folder, const QString& toxFile)
{
    QMutexLocker locker(&lock);
    path = folder;
    owner = toxFile;
    if (!path.isEmpty() && QFileInfo(path).isDir()) {
        mark(path, owner);
    }
}

void WallpaperPhotos::rename(const QString& toxFile)
{
    QMutexLocker locker(&lock);
    owner = toxFile;
    if (!path.isEmpty() && QFileInfo(path).isDir()) {
        mark(path, owner);
    }
}

void WallpaperPhotos::close()
{
    QMutexLocker locker(&lock);
    path.clear();
    owner.clear();
}

QString WallpaperPhotos::folder() const
{
    QMutexLocker locker(&lock);
    return path;
}

QString WallpaperPhotos::pathOf(const QString& id) const
{
    const QString at = folder();
    if (at.isEmpty() || !Air::Photo::isId(id)) {
        return QString();
    }
    return QDir(at).filePath(Air::Photo::fileName(id));
}

bool WallpaperPhotos::has(const QString& id) const
{
    const QString file = pathOf(id);
    return !file.isEmpty() && QFileInfo(file).isFile();
}

bool WallpaperPhotos::store(const QString& id, const QByteArray& jpeg,
                            const std::function<void()>& written)
{
    QMutexLocker locker(&lock);
    if (path.isEmpty() || !Air::Photo::isId(id) || jpeg.isEmpty()) {
        qWarning() << "Wallpaper photos: no folder to write a photo into";
        return false;
    }
    const bool made = !QFileInfo(path).isDir();
    if (made && !QDir().mkpath(path)) {
        qWarning() << "Wallpaper photos: the folder could not be made";
        return false;
    }
    mark(path, owner);
    const QDir dir(path);
    const QString file = dir.filePath(Air::Photo::fileName(id));
    const QString part = file + partEnding;
    QFile out(part);
    if (!out.open(QIODevice::WriteOnly | QIODevice::Truncate) || out.write(jpeg) != jpeg.size()
        || !out.flush()) {
        out.close();
        QFile::remove(part);
        qWarning() << "Wallpaper photos: writing a photo of" << jpeg.size() << "bytes failed";
        return false;
    }
    out.close();
    if (!QFile::rename(part, file)) {
        QFile::remove(part);
        qWarning() << "Wallpaper photos: renaming a photo of" << jpeg.size() << "bytes failed";
        return false;
    }
    if (written) {
        written();
    }
    return true;
}

void WallpaperPhotos::sweep(const std::function<QJsonObject()>& document)
{
    QMutexLocker locker(&lock);
    if (path.isEmpty() || !QFileInfo(path).isDir()) {
        return;
    }
    const QDir dir(path);
    const QFileInfoList entries =
        dir.entryInfoList(QDir::AllEntries | QDir::NoDotAndDotDot | QDir::Hidden | QDir::System);
    QStringList names;
    for (const QFileInfo& entry : entries) {
        names.append(entry.fileName());
    }
    const QStringList doomed = Air::Photo::toDelete(document ? document() : QJsonObject(), names);
    int failed = 0;
    for (const QString& name : doomed) {
        if (!removeEntry(QFileInfo(dir.filePath(name)))) {
            ++failed;
        }
    }
    if (failed > 0) {
        qWarning() << "Wallpaper photos: the sweep could not remove" << failed << "files";
    }
}
