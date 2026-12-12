/*
    Copyright © 2017-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "util/interface.h"

#include <QObject>

class ToxId;
namespace ProfileBackup {
struct Snapshot;
}

class IProfileInfo
{
public:
    enum class RenameResult {
        OK, EmptyName, ProfileAlreadyExists, Error
    };

    enum class SaveResult {
        OK, EmptyPath, NoWritePermission, Error
    };

    enum class SetAvatarResult {
        OK, EmptyPath, CanNotOpen, CanNotRead, TooLarge
    };

    IProfileInfo() = default;
    virtual ~IProfileInfo();
    IProfileInfo(const IProfileInfo&) = default;
    IProfileInfo& operator=(const IProfileInfo&) = default;
    IProfileInfo(IProfileInfo&&) = default;
    IProfileInfo& operator=(IProfileInfo&&) = default;

    virtual bool setPassword(const QString& password) = 0;
    virtual bool deletePassword() = 0;
    virtual bool isEncrypted() const = 0;

    virtual void copyId() const = 0;
    virtual ToxId getSelfId() const = 0;
    /** A new antispam: the ID changes and the old one stops taking new requests. */
    virtual void changeNospam() = 0;

    virtual QString getUsername() const = 0;
    virtual QString getStatusMessage() const = 0;
    virtual void setUsername(const QString& name) = 0;
    virtual void setStatusMessage(const QString& status) = 0;

    virtual QString getProfileName() const = 0;
    /** The folder the profile file is kept in. */
    virtual QString getProfileFolder() const = 0;
    virtual RenameResult renameProfile(const QString& name) = 0;
    virtual SaveResult exportProfile(const QString& path) const = 0;
    /**
     * KHANDAQ (PRF-02): what an encrypted backup of the open profile takes now
     * (ProfileBackup::gather); false where none can be made.
     */
    virtual bool backupSnapshot(ProfileBackup::Snapshot* snapshot)
    {
        (void)snapshot;
        return false;
    }
    /** Deletes the profile from this computer and goes to the login screen, after this call. */
    virtual void removeProfile() = 0;
    /** Goes to the login screen after this call; the next starts open it until a login. */
    virtual void logout() = 0;
    /** Logs out as logout() does, and the start window then moves in the profile file at path. */
    virtual void logoutToImport(const QString& path) = 0;

    virtual void copyQr(const QImage& image) const = 0;
    virtual SaveResult saveQr(const QImage& image, const QString& path) const = 0;

    virtual SetAvatarResult setAvatar(const QString& path) = 0;
    virtual void removeAvatar() = 0;

    DECLARE_SIGNAL(idChanged, const ToxId&);
    DECLARE_SIGNAL(usernameChanged, const QString&);
    DECLARE_SIGNAL(statusMessageChanged, const QString&);
};
