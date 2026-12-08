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

#include "spacefiles.h"

#include "lockvault.h"
#include "spaces.h"

#include "src/core/toxencrypt.h"

#include <QDateTime>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <QSet>
#include <QtEndian>

#include <sodium.h>

namespace {
/** The first bytes of a sealed file. */
const QByteArray fileMagic = QByteArrayLiteral("KHQSF001");
const QString manifestFile = QStringLiteral("manifest");
/**
 * Before the plain bytes of each chunk: the file's random id (16 bytes, the same in each of its chunks), the chunk's
 * index (8 bytes, big-endian) and whether it is the last (1 byte). A chunk of another file, out of its order, or a file
 * cut short opens nothing.
 */
constexpr int fileIdSize = 16;
constexpr int chunkHeader = fileIdSize + 9;
/** No manifest is larger: a path and two numbers for each file. */
constexpr qint64 maxManifest = 16 * 1024 * 1024;

void wipeBytes(QByteArray& bytes)
{
    if (!bytes.isEmpty()) {
        sodium_memzero(bytes.data(), static_cast<size_t>(bytes.size()));
    }
    bytes.clear();
}

qint64 maxSealedChunk()
{
    return SpaceFiles::chunkSize + chunkHeader + ToxEncrypt::getMinBytes();
}

QByteArray headerOf(const QByteArray& fileId, quint64 index, bool last)
{
    QByteArray header = fileId + QByteArray(9, '\0');
    qToBigEndian(index, reinterpret_cast<uchar*>(header.data() + fileIdSize));
    header[fileIdSize + 8] = last ? '\1' : '\0';
    return header;
}

QString randomName()
{
    return QString::fromLatin1(LockVault::randomBytes(16).toHex());
}

qint64 modifiedOf(const QFileInfo& info)
{
    return info.lastModified().toMSecsSinceEpoch();
}

/** The path of rel inside folder, or empty when rel leads out of it. */
QString inside(const QString& folder, const QString& rel)
{
    if (rel.isEmpty() || QDir::isAbsolutePath(rel)) {
        return QString();
    }
    const QString base = QDir::cleanPath(folder);
    const QString path = QDir::cleanPath(base + QLatin1Char('/') + rel);
    return path.startsWith(base + QLatin1Char('/')) ? path : QString();
}

bool commitOwnerOnly(QSaveFile& file)
{
    file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    return file.commit();
}
} // namespace

namespace SpaceFiles {
QString openFolder(const QString& spaceFolder)
{
    return QDir(spaceFolder).filePath(QStringLiteral("open")) + QLatin1Char('/');
}

QString storeFolder(const QString& spaceFolder)
{
    return QDir(spaceFolder).filePath(QStringLiteral("store")) + QLatin1Char('/');
}

bool seal(const ToxEncrypt& key, const QString& plainPath, const QString& sealedPath)
{
    QFile in(plainPath);
    if (!in.open(QIODevice::ReadOnly)) {
        return false;
    }
    QSaveFile out(sealedPath);
    if (!out.open(QIODevice::WriteOnly) || out.write(fileMagic) != fileMagic.size()) {
        return false;
    }
    const QByteArray fileId = LockVault::randomBytes(fileIdSize);
    QByteArray current = in.read(chunkSize);
    quint64 index = 0;
    for (;;) {
        if (in.error() != QFileDevice::NoError) {
            wipeBytes(current);
            out.cancelWriting();
            return false;
        }
        QByteArray next = in.atEnd() ? QByteArray() : in.read(chunkSize);
        const bool last = next.isEmpty();
        QByteArray plain = headerOf(fileId, index, last) + current;
        const QByteArray sealed = key.encrypt(plain);
        wipeBytes(plain);
        wipeBytes(current);
        uchar length[4];
        qToBigEndian(static_cast<quint32>(sealed.size()), length);
        if (sealed.isEmpty() || out.write(reinterpret_cast<const char*>(length), 4) != 4
            || out.write(sealed) != sealed.size()) {
            wipeBytes(next);
            out.cancelWriting();
            return false;
        }
        if (last) {
            break;
        }
        current = next;
        ++index;
    }
    return commitOwnerOnly(out);
}

bool unseal(const ToxEncrypt& key, const QString& sealedPath, const QString& plainPath)
{
    QFile in(sealedPath);
    if (!in.open(QIODevice::ReadOnly) || in.read(fileMagic.size()) != fileMagic) {
        return false;
    }
    QSaveFile out(plainPath);
    if (!out.open(QIODevice::WriteOnly)) {
        return false;
    }
    quint64 expected = 0;
    QByteArray fileId;
    for (;;) {
        const QByteArray length = in.read(4);
        if (length.size() != 4) {
            // The end came before the last chunk: cut short.
            out.cancelWriting();
            return false;
        }
        const quint32 size = qFromBigEndian<quint32>(reinterpret_cast<const uchar*>(length.constData()));
        if (size > maxSealedChunk()) {
            out.cancelWriting();
            return false;
        }
        const QByteArray sealed = in.read(size);
        QByteArray plain = sealed.size() == static_cast<int>(size) ? key.decrypt(sealed) : QByteArray();
        if (fileId.isEmpty() && plain.size() >= chunkHeader) {
            fileId = plain.left(fileIdSize);
        }
        if (plain.size() < chunkHeader || plain.left(fileIdSize) != fileId
            || qFromBigEndian<quint64>(reinterpret_cast<const uchar*>(plain.constData() + fileIdSize)) != expected) {
            wipeBytes(plain);
            out.cancelWriting();
            return false;
        }
        const bool last = plain.at(fileIdSize + 8) == '\1';
        const QByteArray body = plain.mid(chunkHeader);
        wipeBytes(plain);
        if (out.write(body) != body.size()) {
            out.cancelWriting();
            return false;
        }
        if (last) {
            // Nothing may follow the last chunk.
            if (!in.atEnd()) {
                out.cancelWriting();
                return false;
            }
            break;
        }
        ++expected;
    }
    return commitOwnerOnly(out);
}

bool readManifest(const ToxEncrypt& key, const QString& storeFolder, Manifest& manifest)
{
    manifest.clear();
    QFile file(QDir(storeFolder).filePath(manifestFile));
    if (!file.exists()) {
        return true;
    }
    if (!file.open(QIODevice::ReadOnly) || file.size() > maxManifest) {
        return false;
    }
    QByteArray plain = key.decrypt(file.read(maxManifest + 1));
    const QJsonDocument document = QJsonDocument::fromJson(plain);
    wipeBytes(plain);
    if (!document.isObject()) {
        return false;
    }
    const QJsonObject files = document.object().value(QStringLiteral("files")).toObject();
    for (auto it = files.begin(); it != files.end(); ++it) {
        const QJsonObject value = it.value().toObject();
        Entry entry;
        entry.name = value.value(QStringLiteral("n")).toString();
        entry.size = static_cast<qint64>(value.value(QStringLiteral("s")).toDouble(-1));
        entry.modified = static_cast<qint64>(value.value(QStringLiteral("m")).toDouble(-1));
        if (entry.name.size() == 32 && QByteArray::fromHex(entry.name.toLatin1()).size() == 16) {
            manifest.insert(it.key(), entry);
        }
    }
    return true;
}

bool writeManifest(const ToxEncrypt& key, const QString& storeFolder, const Manifest& manifest)
{
    QJsonObject files;
    for (auto it = manifest.begin(); it != manifest.end(); ++it) {
        QJsonObject value;
        value.insert(QStringLiteral("n"), it.value().name);
        value.insert(QStringLiteral("s"), static_cast<double>(it.value().size));
        value.insert(QStringLiteral("m"), static_cast<double>(it.value().modified));
        files.insert(it.key(), value);
    }
    QJsonObject root;
    root.insert(QStringLiteral("files"), files);
    QByteArray plain = QJsonDocument(root).toJson(QJsonDocument::Compact);
    const QByteArray sealed = key.encrypt(plain);
    wipeBytes(plain);
    if (sealed.isEmpty() || !QDir().mkpath(storeFolder)) {
        return false;
    }
    QSaveFile file(QDir(storeFolder).filePath(manifestFile));
    if (!file.open(QIODevice::WriteOnly) || file.write(sealed) != sealed.size()) {
        file.cancelWriting();
        return false;
    }
    return commitOwnerOnly(file);
}

int keep(const ToxEncrypt& key, const QString& spaceFolder, bool final, Seen* seen)
{
    const QString open = openFolder(spaceFolder);
    const QString store = storeFolder(spaceFolder);
    Manifest manifest;
    if (!readManifest(key, store, manifest) || !QDir().mkpath(store)) {
        return -1;
    }
    int changed = 0;
    QSet<QString> present;
    const QDir base(open);
    QDirIterator files(open, QDir::Files | QDir::Hidden | QDir::NoSymLinks, QDirIterator::Subdirectories);
    while (files.hasNext()) {
        const QString path = files.next();
        const QFileInfo info(path);
        const QString rel = base.relativeFilePath(path);
        present.insert(rel);
        const QPair<qint64, qint64> now(info.size(), modifiedOf(info));
        const Entry entry = manifest.value(rel);
        const bool sealedAlready = entry.size == now.first && entry.modified == now.second
                                   && QFileInfo::exists(store + entry.name);
        const QPair<qint64, qint64> before = seen ? seen->value(rel, qMakePair(qint64(-1), qint64(-1))) : now;
        if (seen) {
            seen->insert(rel, now);
        }
        // A file still being written waits for a pass that finds it as the last one did, or for the end.
        if (sealedAlready || (!final && before != now)) {
            continue;
        }
        const QString name = entry.name.isEmpty() ? randomName() : entry.name;
        if (seal(key, path, store + name)) {
            manifest.insert(rel, Entry{name, now.first, now.second});
            ++changed;
        }
    }
    // A file deleted in the space goes from its store too.
    for (auto it = manifest.begin(); it != manifest.end();) {
        if (present.contains(it.key())) {
            ++it;
            continue;
        }
        QFile::remove(store + it.value().name);
        it = manifest.erase(it);
        ++changed;
    }
    if (seen) {
        for (auto it = seen->begin(); it != seen->end();) {
            it = present.contains(it.key()) ? std::next(it) : seen->erase(it);
        }
    }
    if (changed > 0 && !writeManifest(key, store, manifest)) {
        return -1;
    }
    return changed;
}

int restore(const ToxEncrypt& key, const QString& spaceFolder)
{
    const QString open = openFolder(spaceFolder);
    Manifest manifest;
    if (!readManifest(key, storeFolder(spaceFolder), manifest)) {
        return -1;
    }
    int restored = 0;
    for (auto it = manifest.begin(); it != manifest.end(); ++it) {
        const QString path = inside(open, it.key());
        if (path.isEmpty() || !QDir().mkpath(QFileInfo(path).absolutePath())
            || !unseal(key, storeFolder(spaceFolder) + it.value().name, path)) {
            continue;
        }
        // Its time as it was sealed, so that the next pass finds it unchanged.
        QFile file(path);
        if (file.open(QIODevice::ReadWrite)) {
            file.setFileTime(QDateTime::fromMSecsSinceEpoch(it.value().modified), QFileDevice::FileModificationTime);
        }
        ++restored;
    }
    return restored;
}

bool removeOpen(const QString& spaceFolder)
{
    QDir open(openFolder(spaceFolder));
    return !open.exists() || open.removeRecursively();
}

void removeEveryOpen(const QString& settingsFolder)
{
    for (const QString& text : Spaces::ids(settingsFolder)) {
        QByteArray id;
        if (Spaces::idOf(text, id)) {
            removeOpen(Spaces::folderOf(settingsFolder, id));
        }
    }
}
} // namespace SpaceFiles
