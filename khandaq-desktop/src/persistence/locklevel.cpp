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

#include "locklevel.h"

#include "credentialstore.h"

#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QSaveFile>

#include <sodium.h>

#ifndef Q_OS_WIN
#include <fcntl.h>
#include <unistd.h>
#endif

namespace {
using namespace LockVault;

void wipeBytes(QByteArray& bytes)
{
    if (!bytes.isEmpty()) {
        sodium_memzero(bytes.data(), static_cast<size_t>(bytes.size()));
    }
    bytes.clear();
}

void wipeText(QString& text)
{
    text.fill(QChar(0));
    text.clear();
}

/** The main space's id: 16 zero bytes (DESIGN-spaces.md 5.4). */
QByteArray mainSpaceId()
{
    return QByteArray(spaceIdSize, '\0');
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

/** Whether the file of profile holds password under sk: what was written reads back the same. */
bool readsBack(const QString& folder, const QString& profile, const SecretKey& sk, const QString& password)
{
    QString back;
    const bool same = LockLevel::read(folder, profile, sk, back) && back == password;
    wipeText(back);
    return same;
}
} // namespace

namespace LockLevel {
QString fileSuffix()
{
    return QStringLiteral(".lockkey");
}

QString pathOf(const QString& folder, const QString& profile)
{
    return QDir(folder).filePath(profile + fileSuffix());
}

bool isOn(const QString& folder, const QString& profile)
{
    return !profile.isEmpty() && QFileInfo(pathOf(folder, profile)).isFile();
}

QStringList profiles(const QString& folder)
{
    QStringList names;
    const QFileInfoList files =
        QDir(folder).entryInfoList(QStringList{QStringLiteral("*") + fileSuffix()}, QDir::Files, QDir::Name);
    for (const QFileInfo& file : files) {
        const QString name = file.fileName();
        names.append(name.left(name.size() - fileSuffix().size()));
    }
    return names;
}

bool copyAllowed(const QString& folder, const QString& profile)
{
    return !isOn(folder, profile);
}

CopyStore systemStore()
{
    CopyStore store;
    store.supported = CredentialStore::isSupported();
    store.load = [](const QString& profile, QString& password) { return CredentialStore::load(profile, password); };
    store.save = [](const QString& profile, const QString& password) {
        return CredentialStore::save(profile, password);
    };
    store.remove = [](const QString& profile) { return CredentialStore::remove(profile); };
    return store;
}

bool write(const QString& folder, const QString& profile, const SecretKey& sk, const QString& password)
{
    if (profile.isEmpty() || password.isEmpty() || !ready()) {
        return false;
    }
    QByteArray plain = password.toUtf8();
    const QByteArray sealed = sealProfileSecret(sk, mainSpaceId(), randomBytes(nonceSize), plain);
    wipeBytes(plain);
    if (sealed.isEmpty() || sealed.size() > maxFileSize) {
        return false;
    }
    // A temporary file beside it, synced to the disk when committed, then renamed over the old one: a crash leaves
    // the old file or the new one, never a part.
    QSaveFile file(pathOf(folder, profile));
    if (!file.open(QIODevice::WriteOnly)) {
        qWarning() << "Lock level: the key file could not be opened for writing";
        return false;
    }
    file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    if (file.write(sealed) != sealed.size() || !file.flush()) {
        file.cancelWriting();
        qWarning() << "Lock level: the key file could not be written";
        return false;
    }
    if (!file.commit()) {
        qWarning() << "Lock level: the key file could not be committed";
        return false;
    }
    syncFolder(folder);
    return true;
}

bool read(const QString& folder, const QString& profile, const SecretKey& sk, QString& password)
{
    QFile file(pathOf(folder, profile));
    if (profile.isEmpty() || !ready() || !file.open(QIODevice::ReadOnly) || file.size() > maxFileSize) {
        return false;
    }
    const QByteArray sealed = file.read(maxFileSize + 1);
    if (sealed.size() > maxFileSize) {
        return false;
    }
    QByteArray plain;
    if (!openProfileSecret(sk, mainSpaceId(), sealed, plain) || plain.isEmpty()) {
        wipeBytes(plain);
        return false;
    }
    password = QString::fromUtf8(plain);
    wipeBytes(plain);
    return true;
}

bool remove(const QString& folder, const QString& profile)
{
    const QString path = pathOf(folder, profile);
    return !QFileInfo::exists(path) || QFile::remove(path);
}

bool rename(const QString& folder, const QString& from, const QString& to)
{
    const QString source = pathOf(folder, from);
    if (!QFileInfo::exists(source)) {
        return true;
    }
    const QString target = pathOf(folder, to);
    if (QFileInfo::exists(target) && !QFile::remove(target)) {
        return false;
    }
    return QFile::rename(source, target);
}

bool turnOn(const QString& folder, const QString& profile, const SecretKey& sk, const QString& password,
            const CopyStore& store)
{
    // First a way in that needs no copy: the file, written and read back under the SK.
    if (!write(folder, profile, sk, password) || !readsBack(folder, profile, sk, password)) {
        remove(folder, profile);
        return false;
    }
    // Then the copy goes, and is never written again (copyAllowed).
    if (store.supported && store.remove && !store.remove(profile)) {
        // The copy is still there: back to level 1 as it was.
        remove(folder, profile);
        return false;
    }
    return true;
}

bool turnOff(const QString& folder, const QString& profile, const SecretKey& sk, bool autoLogin,
             const CopyStore& store)
{
    QString password;
    const bool opened = LockLevel::read(folder, profile, sk, password);
    if (opened && autoLogin && store.supported && store.save && store.load) {
        // The copy that lets the profile log in by itself comes back, and is read back, before the file goes.
        QString back;
        const bool kept = store.save(profile, password) && store.load(profile, back) && back == password;
        wipeText(back);
        if (!kept) {
            // Level 2 stays, and with it no copy: one that came half way goes again.
            if (store.remove) {
                store.remove(profile);
            }
            wipeText(password);
            return false;
        }
    }
    wipeText(password);
    return remove(folder, profile);
}
} // namespace LockLevel
