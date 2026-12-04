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

#include "lockstore.h"

#include "credentialstore.h"
#include "lockvault.h"

#include <QDir>
#include <QFile>
#include <QSaveFile>

namespace {
// Names no profile can take: a profile's name never holds ':' (Air::profileFileName).
const QString keyName = QStringLiteral("lock:state-key");
const QString copyName = QStringLiteral("lock:state-copy");
const QString stateFile = QStringLiteral("lock.state");
const QString keyFile = QStringLiteral("lock.state-key");
constexpr int keyBytes = 32;

bool writeFile(const QString& path, const QByteArray& bytes)
{
    QSaveFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size() && file.commit();
}

QByteArray readFile(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}
} // namespace

LockStore::LockStore(const QString& folder_, const Place& place_, bool eraseOn_)
    : folder(folder_)
    , place(place_)
    , eraseOn(eraseOn_)
{}

LockStore LockStore::inFolder(const QString& folder, bool eraseOn)
{
    Place place;
    if (CredentialStore::isSupported()) {
        place.load = [](const QString& name, QString& value) { return CredentialStore::load(name, value); };
        place.save = [](const QString& name, const QString& value) { return CredentialStore::save(name, value); };
    }
    return LockStore(folder, place, eraseOn);
}

QString LockStore::statePath() const
{
    return QDir(folder).filePath(stateFile);
}

QByteArray LockStore::key(bool make)
{
    if (place.load && place.save) {
        QString stored;
        if (place.load(keyName, stored)) {
            const QByteArray key = QByteArray::fromBase64(stored.toLatin1());
            if (key.size() == keyBytes) {
                return key;
            }
        }
        if (!make) {
            return {};
        }
        const QByteArray made = LockVault::randomBytes(keyBytes);
        return place.save(keyName, QString::fromLatin1(made.toBase64())) ? made : QByteArray();
    }
    const QString path = QDir(folder).filePath(keyFile);
    const QByteArray key = readFile(path);
    if (key.size() == keyBytes || !make) {
        return key.size() == keyBytes ? key : QByteArray();
    }
    const QByteArray made = LockVault::randomBytes(keyBytes);
    return writeFile(path, made) ? made : QByteArray();
}

LockTries::Lock LockStore::load()
{
    LockTries::Lock lock(eraseOn);
    const QByteArray record = readFile(statePath());
    bool copyRead = false;
    QString copy;
    if (place.load && place.load(copyName, copy)) {
        copyRead = true;
    }
    if (record.isEmpty() && !copyRead) {
        return lock;
    }
    const bool recordRead = !record.isEmpty() && LockTries::deserialize(record, key(false), lock);
    if (!recordRead) {
        lock = LockTries::failedRecord(eraseOn);
    }
    if (copyRead) {
        LockTries::takeCopy(QByteArray::fromBase64(copy.toLatin1()), lock, recordRead);
    }
    return lock;
}

bool LockStore::save(const LockTries::Lock& lock)
{
    const QByteArray mac = key(true);
    if (mac.isEmpty() || !QDir().mkpath(folder) || !writeFile(statePath(), LockTries::serialize(lock, mac))) {
        return false;
    }
    if (place.save) {
        place.save(copyName, QString::fromLatin1(LockTries::copyBytes(lock).toBase64()));
    }
    return true;
}
