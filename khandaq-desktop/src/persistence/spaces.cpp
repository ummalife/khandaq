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

#include "spaces.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QMutex>
#include <QMutexLocker>
#include <QSaveFile>

#include <sodium.h>

#include <atomic>

#ifndef Q_OS_WIN
#include <fcntl.h>
#include <unistd.h>
#endif

#ifndef KHANDAQ_SPACES
#define KHANDAQ_SPACES 0
#endif

namespace {
std::atomic<bool> enabledForTest{false};
std::atomic<bool> liveNow{false};

/** The plain folder of the live second space, read from the threads of files and settings too. */
QMutex& openFolderLock()
{
    static QMutex lock;
    return lock;
}

QString& openFolderNow()
{
    static QString folder;
    return folder;
}

void wipeBytes(QByteArray& bytes)
{
    if (!bytes.isEmpty()) {
        sodium_memzero(bytes.data(), static_cast<size_t>(bytes.size()));
    }
    bytes.clear();
}

bool lowerHex(const QString& text)
{
    for (const QChar c : text) {
        const ushort u = c.unicode();
        if (!((u >= '0' && u <= '9') || (u >= 'a' && u <= 'f'))) {
            return false;
        }
    }
    return true;
}

/** The rename of a new file made lasting where the system lets a folder be synced (not on Windows). */
void syncFolder(const QString& folder)
{
#ifdef Q_OS_WIN
    static_cast<void>(folder);
#else
    const QByteArray native = QFile::encodeName(folder);
    const int descriptor = ::open(native.constData(), O_RDONLY);
    if (descriptor >= 0) {
        ::fsync(descriptor);
        ::close(descriptor);
    }
#endif
}

QString spacesFolder(const QString& settingsFolder)
{
    return QDir(settingsFolder).filePath(Spaces::folderName());
}
} // namespace

namespace Spaces {
bool enabled()
{
    return KHANDAQ_SPACES != 0 || enabledForTest.load();
}

void setEnabledForTest(bool on)
{
    enabledForTest.store(on);
}

QString folderName()
{
    return QStringLiteral("spaces");
}

QString fileBase()
{
    return QStringLiteral("space");
}

QString keyFile()
{
    return QStringLiteral("key.bin");
}

QByteArray newId()
{
    return LockVault::randomBytes(idSize);
}

QString idText(const QByteArray& id)
{
    if (id.size() != idSize) {
        return {};
    }
    return QString::fromLatin1(id.toHex());
}

bool idOf(const QString& text, QByteArray& id)
{
    if (text.size() != 2 * idSize || !lowerHex(text)) {
        return false;
    }
    id = QByteArray::fromHex(text.toLatin1());
    return id.size() == idSize;
}

QString profileName(const QByteArray& id)
{
    const QString hex = idText(id);
    if (hex.isEmpty()) {
        return {};
    }
    return folderName() + QLatin1Char('/') + hex + QLatin1Char('/') + fileBase();
}

bool idOfName(const QString& name, QByteArray& id)
{
    const QStringList parts = name.split(QLatin1Char('/'));
    return parts.size() == 3 && parts.at(0) == folderName() && parts.at(2) == fileBase() && idOf(parts.at(1), id);
}

bool isSpaceName(const QString& name)
{
    QByteArray id;
    return idOfName(name, id);
}

QString folderOf(const QString& settingsFolder, const QByteArray& id)
{
    return QDir(spacesFolder(settingsFolder)).filePath(idText(id)) + QLatin1Char('/');
}

QString folderOfProfile(const QString& settingsFolder, const QString& name)
{
    QByteArray id;
    if (idOfName(name, id)) {
        return folderOf(settingsFolder, id);
    }
    return settingsFolder.endsWith(QLatin1Char('/')) ? settingsFolder : settingsFolder + QLatin1Char('/');
}

QStringList ids(const QString& settingsFolder)
{
    QStringList found;
    const QStringList folders =
        QDir(spacesFolder(settingsFolder)).entryList(QDir::Dirs | QDir::NoDotAndDotDot | QDir::Hidden, QDir::Name);
    for (const QString& folder : folders) {
        QByteArray id;
        if (idOf(folder, id)) {
            found.append(folder);
        }
    }
    return found;
}

bool present(const QString& settingsFolder)
{
    return !ids(settingsFolder).isEmpty();
}

bool removeAll(const QString& settingsFolder, const QByteArray& keep)
{
    const QString kept = idText(keep);
    QDir spaces(spacesFolder(settingsFolder));
    if (!spaces.exists()) {
        return true;
    }
    bool gone = true;
    const QFileInfoList entries =
        spaces.entryInfoList(QDir::AllEntries | QDir::NoDotAndDotDot | QDir::Hidden | QDir::System);
    for (const QFileInfo& entry : entries) {
        if (!kept.isEmpty() && entry.fileName() == kept) {
            continue;
        }
        const bool removed = entry.isDir() && !entry.isSymLink() ? QDir(entry.absoluteFilePath()).removeRecursively()
                                                                 : QFile::remove(entry.absoluteFilePath());
        gone = removed && gone;
    }
    return gone;
}

QString newSecret()
{
    QByteArray random = LockVault::randomBytes(32);
    const QString secret =
        QString::fromLatin1(random.toBase64(QByteArray::Base64UrlEncoding | QByteArray::OmitTrailingEquals));
    wipeBytes(random);
    return secret;
}

bool writeSecret(const QString& settingsFolder, const QByteArray& id, const LockVault::SecretKey& sk,
                 const QString& secret)
{
    if (id.size() != idSize || secret.isEmpty() || !LockVault::ready()) {
        return false;
    }
    const QString folder = folderOf(settingsFolder, id);
    if (!QDir().mkpath(folder)) {
        return false;
    }
    QByteArray plain = secret.toUtf8();
    const QByteArray sealed = LockVault::sealProfileSecret(sk, id, LockVault::randomBytes(LockVault::nonceSize), plain);
    wipeBytes(plain);
    if (sealed.isEmpty() || sealed.size() > maxKeyFileSize) {
        return false;
    }
    // A temporary file beside it, synced when committed, then renamed: a crash leaves the old file or the new one.
    QSaveFile file(QDir(folder).filePath(keyFile()));
    if (!file.open(QIODevice::WriteOnly)) {
        return false;
    }
    file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    if (file.write(sealed) != sealed.size() || !file.flush()) {
        file.cancelWriting();
        return false;
    }
    if (!file.commit()) {
        return false;
    }
    syncFolder(folder);
    return true;
}

bool readSecret(const QString& settingsFolder, const QByteArray& id, const LockVault::SecretKey& sk, QString& secret)
{
    if (id.size() != idSize || !LockVault::ready()) {
        return false;
    }
    QFile file(QDir(folderOf(settingsFolder, id)).filePath(keyFile()));
    if (!file.open(QIODevice::ReadOnly) || file.size() > maxKeyFileSize) {
        return false;
    }
    const QByteArray sealed = file.read(maxKeyFileSize + 1);
    if (sealed.size() > maxKeyFileSize) {
        return false;
    }
    QByteArray plain;
    if (!LockVault::openProfileSecret(sk, id, sealed, plain) || plain.isEmpty()) {
        wipeBytes(plain);
        return false;
    }
    secret = QString::fromUtf8(plain);
    wipeBytes(plain);
    return true;
}

bool live()
{
    return liveNow.load();
}

void setLive(bool on)
{
    liveNow.store(on);
}

QString openFolder()
{
    QMutexLocker locker(&openFolderLock());
    return openFolderNow();
}

void setOpenFolder(const QString& folder)
{
    QMutexLocker locker(&openFolderLock());
    openFolderNow() = folder;
}

QString mediaRoot(const QString& appDataDir)
{
    const QString open = openFolder();
    return open.isEmpty() ? appDataDir : open;
}

QString filesFolderOr(const QString& folder)
{
    const QString open = openFolder();
    return open.isEmpty() ? folder : open + QStringLiteral("files");
}
} // namespace Spaces
