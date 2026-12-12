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

#include <QObject>
#include "util/interface.h"
#include "src/core/toxpk.h"
#include "iprofileinfo.h"

class Core;
class QFile;
class QPoint;
class Profile;
class Settings;
class Nexus;

class ProfileInfo : public QObject, public IProfileInfo
{
    Q_OBJECT
public:
    ProfileInfo(Core* core_, Profile* profile_, Settings& settings, Nexus& nexus);

    bool setPassword(const QString& password) override;
    bool deletePassword() override;
    bool isEncrypted() const override;

    void copyId() const override;
    ToxId getSelfId() const override;
    void changeNospam() override;

    QString getUsername() const override;
    QString getStatusMessage() const override;
    void setUsername(const QString& name) override;
    void setStatusMessage(const QString& status) override;

    QString getProfileName() const override;
    QString getProfileFolder() const override;
    RenameResult renameProfile(const QString& name) override;
    SaveResult exportProfile(const QString& path) const override;
    bool backupSnapshot(ProfileBackup::Snapshot* snapshot) override;
    void removeProfile() override;
    void logout() override;
    void logoutToImport(const QString& path) override;

    void copyQr(const QImage& image) const override;
    SaveResult saveQr(const QImage& image, const QString& path) const override;

    SetAvatarResult setAvatar(const QString& path) override;
    void removeAvatar() override;
    /**
     * KHANDAQ (beta ideas 2026-11-20): the picture at path made a profile photo as setAvatar makes
     * it (a PNG, scaled to 256 px and down until Tox can send it), without setting it: the photo
     * chosen at first launch is read before there is a profile to take it.
     */
    static SetAvatarResult readAvatar(const QString& path, QByteArray& avatar);
    /**
     * KHANDAQ (PRF-02): the same for a picture already read, the person's own picture in a backup that is restored
     * (src/persistence/profilebackuprestore.cpp): decoded and written again, never kept as it came.
     */
    static SetAvatarResult readAvatarData(const QByteArray& data, QByteArray& avatar);

    SIGNAL_IMPL(ProfileInfo, idChanged, const ToxId& id)
    SIGNAL_IMPL(ProfileInfo, usernameChanged, const QString& name)
    SIGNAL_IMPL(ProfileInfo, statusMessageChanged, const QString& message)

private:
    void storePassword(const QString& password);
    bool passwordLocked() const;
    static IProfileInfo::SetAvatarResult createAvatarFromFile(QFile& file, QByteArray& avatar);
    static IProfileInfo::SetAvatarResult byteArrayToPng(QByteArray inData, QByteArray& outPng);
    static IProfileInfo::SetAvatarResult scalePngToAvatar(QByteArray& avatar);
    Profile* const profile;
    Core* const core;
    Settings& settings;
    Nexus& nexus;
};
