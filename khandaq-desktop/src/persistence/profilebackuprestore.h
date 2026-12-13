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

#include <QString>
#include <QStringList>

#include <functional>

/**
 * KHANDAQ (PRF-02, 12.12.2026): a backup restored on the desktop (docs/PROFILE-BACKUP.md sections 6 and 10.2). The
 * file is read to its end and every section checked while what it holds is written into a staging folder in the
 * folder of the profiles, as the desktop keeps a profile: the Tox save under the new profile's password (or plain
 * without one), the history in a database of schema 19, the profile's own settings file (contacts' aliases and notes,
 * the marks of the chats and messages in the local store, favourites, pins, hidden members, names in groups, the
 * appearance with the per-chat map), the person's picture, the photos of wallpapers, the files of Saved Messages, and
 * the files of chats under names of their own for the download folder. Nothing of the profiles here is touched
 * before all of it is staged; then it is swapped in: as a profile of its own, or in place of the profile of the same
 * ID, whose files are put back when the swap fails. A refusal, Cancel or a failure leaves the computer as it was.
 * The backup's password is never kept and never becomes the profile's.
 */
namespace ProfileBackup {

/** What the restore shows of a backup once its password opened it (W21, W22). */
struct Summary
{
    qint64 madeMs = 0;
    /** "android", "ios" or "desktop". */
    QString client;
    QString app;
    /** The name the profile had on the device that made it (empty from Android). */
    QString name;
    Counts counts;
    /** The ID the identity holds, 76 hexadecimal characters in upper case, and the name it gives its contacts. */
    QString id;
    QString selfName;
    qint64 fileBytes = 0;

    /** The public key of the ID, 64 hexadecimal characters in upper case. */
    QString publicKey() const;
};

/**
 * What the first bytes of the file at path refuse before a password is asked: not_backup, android_v1 (version 1,
 * which only Android reads), newer, damaged (a header cut short or out of range); none for a version 2 backup.
 */
Refusal checkHead(const QString& path);

/**
 * The header, the password (Argon2id: run it off the main thread), then meta and the identity, which toxcore loads
 * without network. wrong_password says nothing past the header was read.
 */
Refusal openBackup(const QString& path, const QString& password, Summary* summary);

/** Where a restore stages and where it puts what it restores. */
struct Place
{
    /** The folder of the profiles, ending with a separator (Paths::getSettingsDirPath). */
    QString profilesDir;
    /** The folders of the photos of wallpapers (WallpaperPhotos::root). */
    QString photosRoot;
    /** Where the files of chats go, as files that came (the download folder of Settings). */
    QString filesFolder;
    /** The longest side of the screen in pixels, at which the photos of wallpapers are kept. */
    int screenLongest = 0;
};

struct Request
{
    QString path;
    QString backupPassword;
    /** The name of the files of the profile restored: unique here, or the profile it replaces. */
    QString profileName;
    /** The password of the profile restored; empty for one without (the desktop allows it). */
    QString profilePassword;
    /** profileName is the profile of the same ID here, and the backup takes its place. */
    bool replace = false;
    /** The lock file of profileName (ProfileLocker::lockPathFromName): a replace waits for no one holding it. */
    QString lockPath;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): the moment the ends of messages are judged at, Unix
     * ms; 0 for the clock when the restore starts. A test gives the moment of the vectors.
     */
    qint64 nowMs = 0;
};

struct Outcome
{
    /** Empty code: restored and swapped in. space: needBytes and freeBytes say how much. */
    Refusal refusal;
    qint64 needBytes = 0;
    qint64 freeBytes = 0;
    /** The look was not restored: a newer version made it (W27). */
    bool lookNewer = false;
    /** Files the history names by their hash did not come with it: Include files was off (W27). */
    bool filesLeftOut = false;
    /** Messages of a kind a newer version writes, left out (W27). */
    int newerMessages = 0;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 3): messages whose end had passed, which
     * the restore wrote nowhere.
     */
    int autoDeleted = 0;
};

/**
 * Restores the backup of request into the profiles of place. progress, given how far the file is read from 0 to 1,
 * returns false to cancel. Blocks: run it off the main thread.
 */
Outcome restore(const Place& place, const Request& request, const std::function<bool(double)>& progress);

/**
 * The profile here that holds publicKey, among names (the profiles of the start window): known when the restore
 * began from it (knownName with knownKey); a profile without a password by its save; another by the owner file of
 * its folder of wallpapers. Empty when none is known to hold it.
 */
QString profileWithKey(const Place& place, const QStringList& names, const QString& publicKey,
                       const QString& knownName = QString(), const QString& knownKey = QString());

} // namespace ProfileBackup
