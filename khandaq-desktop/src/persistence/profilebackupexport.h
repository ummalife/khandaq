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

#include "src/persistence/profilebackup.h"

#include <QByteArray>
#include <QDate>
#include <QDateTime>
#include <QHash>
#include <QJsonObject>
#include <QString>
#include <QVector>

#include <functional>

struct ToxFile;

class Profile;
class Settings;
class QIODevice;

/**
 * KHANDAQ (PRF-02, 12.12.2026): a backup of the open profile made on the desktop (docs/PROFILE-BACKUP.md sections 5,
 * 7 and 10.2). What goes in is taken at one moment on the main thread, where the profile's stores live (gather): the
 * Tox save as toxcore gives it, the person's picture, the block list, the appearance with the per-chat map, every
 * chat with a person, every group and Saved Messages, their marks from the local store and their history from the
 * database. The files are only named there; they are hashed, counted and sealed with the rest off the main thread
 * (write), into the place the person chose. Never in it: the lock, the second space, the settings of this computer,
 * the push addresses and the relays, the requests and invitations not answered, the files under way.
 */
namespace ProfileBackup {

/** A file a message names and whose bytes are here, by the line that names it. */
struct FileRef
{
    FileRef() = default;
    FileRef(int chat_, int line_, const QString& path_, qint64 size_);

    int chat = 0;
    int line = 0;
    QString path;
    qint64 size = 0;
};

/** A chat as the backup writes it: its first line, then its messages in the order of their t. */
struct ExportChat
{
    QJsonObject header;
    QVector<QJsonObject> lines;
};

struct Snapshot
{
    /** The name of the profile's files, and the version of this app. */
    QString name;
    QString app;
    qint64 madeMs = 0;
    QByteArray save;
    /** The person's own picture as the profile keeps it, PNG or JPEG; empty for none. */
    QByteArray avatar;
    QJsonObject profile;
    /** The document of the appearance as Export appearance reads it, and its photo's file when one is here. */
    QJsonObject document;
    QString lookPhotoPath;
    /** The wallpapers of chats by the chat's key, and the files of their photos. */
    QJsonObject chatLooks;
    QHash<QString, QString> chatPhotoPaths;
    QVector<ExportChat> chats;
    QVector<FileRef> files;

    /** What the sheet shows beside its switches: the bytes of the files here, of the photos of wallpapers. */
    qint64 filesBytes() const;
    qint64 photosBytes() const;
    bool hasPhotos() const;
};

/**
 * The profile section (docs/PROFILE-BACKUP.md 4.3) of the profile whose local store (Air::LocalStore) is
 * localStore: the keys it blocks, the default timer of auto-delete when it is on, and communityHintSeen
 * when Got it was pressed on the card of Khandaq Community (task 32).
 */
QJsonObject profileSection(const QByteArray& localStore, qint64 autoDeleteDefault);
/**
 * Takes what goes into a backup of profile, now. localStore: what the local store holds (AirLocal), which the
 * settings of the profile may not hold yet. Main thread.
 */
Snapshot gather(Profile& profile, Settings& settings, const QByteArray& localStore, const QString& app);

struct Choice
{
    bool includeFiles = true;
    bool includePhotos = false;
};

struct Made
{
    /** Empty code: the backup is whole in out. cancelled, or not_written (the device refused, a file changed). */
    Refusal refusal;
    qint64 fileBytes = 0;
};

/**
 * Seals a backup of snapshot into out with password: Argon2id with the cost a writer takes, a first pass that hashes
 * and counts the files, then every section in its order, the files read again as they are sealed (one that changed
 * between the two fails the backup). progress, from 0 to 1, returns false to cancel. Blocks: run it off the main
 * thread. salt and prefix: random when empty (tests give them).
 */
Made write(const Snapshot& snapshot, const Choice& choice, QIODevice* out, const QString& password,
           const std::function<bool(double)>& progress, const QByteArray& salt = QByteArray(),
           const QByteArray& prefix = QByteArray(), std::uint32_t passes = writePasses,
           std::uint32_t memoryKib = writeMemoryKib);

/**
 * KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): of the line of a file of a member of a group (gather), sentAt, when the
 * file said it was sent (ToxFile::sentTime), before t, when it came, where the line stands; nothing for any other.
 */
void putFileSentAt(QJsonObject& line, const ToxFile& file, qint64 t);

/**
 * KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): of the line of a text of a member of a group (gather), written, when its
 * author's 02 69 said it was written (text_messages.sent_at, History::HistMessage::sentAt), before t, when it came,
 * where the line stands; nothing for a text that said no time.
 */
void putTextWritten(QJsonObject& line, const QDateTime& written, qint64 t);

/** The name a backup is offered under: khandaq-backup-YYYY-MM-DD.kbk, the date of the backup (7.5). */
QString fileName(const QDate& date);

} // namespace ProfileBackup
