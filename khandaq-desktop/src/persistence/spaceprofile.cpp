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

#include "spaceprofile.h"

#include "profile.h"
#include "profilefile.h"
#include "settings.h"
#include "spacefiles.h"
#include "spaces.h"

#include "src/core/core.h"
#include "src/core/toxencrypt.h"
#include "src/model/air/airstart.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QSaveFile>

#include <sodium.h>

#include <memory>

namespace {
void wipeBytes(QByteArray& bytes)
{
    if (!bytes.isEmpty()) {
        sodium_memzero(bytes.data(), static_cast<size_t>(bytes.size()));
    }
    bytes.clear();
}
} // namespace

namespace SpaceProfile {
Profile* open(Settings& settings, const LockVault::SlotContents& slot, CameraSource& cameraSource,
              IMessageBoxManager& messageBoxManager, Failure* failure)
{
    const auto failed = [&settings, failure](Failure why) -> Profile* {
        if (failure) {
            *failure = why;
        }
        closed(settings);
        return nullptr;
    };
    if (failure) {
        *failure = Failure::None;
    }
    // What the main space queued for the global settings is written before they stop being written.
    settings.sync();
    Spaces::setLive(true);
    const QString folder = settings.getPaths().getSettingsDirPath();
    const QString name = Spaces::profileName(slot.spaceId);
    QString secret;
    if (slot.kind != 2 || name.isEmpty() || !Spaces::readSecret(folder, slot.spaceId, slot.sk, secret)) {
        return failed(Failure::Key);
    }
    Air::OpenFailure why;
    Profile* profile = nullptr;
    if (QFileInfo::exists(Spaces::folderOf(folder, slot.spaceId) + Spaces::fileBase() + Core::TOX_EXT)) {
        profile = Profile::loadProfile(name, secret, settings, nullptr, cameraSource, messageBoxManager, &why);
    } else {
        // The first opening: a new Tox ID, its account of its own (3.1).
        profile = Profile::createProfile(name, secret, settings, nullptr, cameraSource, messageBoxManager, &why);
    }
    secret.fill(QChar(0));
    secret.clear();
    if (!profile) {
        return failed(Failure::Profile);
    }
    // KHANDAQ (task 18, D9; DESIGN-spaces.md 3.1, F12): its files back from its store into its plain folder, where its
    // window writes and reads them while it is open.
    const QString spaceFolder = Spaces::folderOf(folder, slot.spaceId);
    SpaceFiles::removeOpen(spaceFolder);
    if (profile->getPasskey()) {
        SpaceFiles::restore(*profile->getPasskey(), spaceFolder);
    }
    Spaces::setOpenFolder(SpaceFiles::openFolder(spaceFolder));
    // Its folder of files is there before the first one comes, which is taken only where it can be written.
    QDir().mkpath(Spaces::filesFolderOr(QString()));
    return profile;
}

void closed(Settings& settings, const QString& spaceFolder, const std::shared_ptr<const ToxEncrypt>& key)
{
    // KHANDAQ (task 18, D9): every plain file sealed, then no plain copy stays.
    Spaces::setOpenFolder(QString());
    if (!spaceFolder.isEmpty()) {
        if (key) {
            SpaceFiles::keep(*key, spaceFolder, true);
        }
        SpaceFiles::removeOpen(spaceFolder);
    }
    // The space's own saves are done; the global settings in memory, which the space may have changed, are read
    // again as the main space left them on disk.
    settings.sync();
    settings.reloadGlobal();
    Spaces::setLive(false);
}

bool importSave(const QString& path, const QString& password, const QString& settingsFolder, const QByteArray& id,
                const QString& secret)
{
    if (secret.isEmpty() || id.size() != Spaces::idSize) {
        return false;
    }
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly) || file.size() > ProfileFile::maxBytes) {
        return false;
    }
    const QByteArray data = file.read(ProfileFile::maxBytes + 1);
    if (data.isEmpty() || data.size() > ProfileFile::maxBytes) {
        return false;
    }
    QByteArray plain;
    if (ToxEncrypt::isEncrypted(data)) {
        const std::unique_ptr<ToxEncrypt> key = ToxEncrypt::makeToxEncrypt(password, data);
        if (!key) {
            return false;
        }
        plain = key->decrypt(data);
    } else {
        plain = data;
    }
    const std::unique_ptr<ToxEncrypt> spaceKey = ToxEncrypt::makeToxEncrypt(secret);
    const QByteArray sealed = spaceKey && !plain.isEmpty() ? spaceKey->encrypt(plain) : QByteArray();
    wipeBytes(plain);
    if (sealed.isEmpty()) {
        return false;
    }
    const QString folder = Spaces::folderOf(settingsFolder, id);
    if (!QDir().mkpath(folder)) {
        return false;
    }
    QSaveFile save(folder + Spaces::fileBase() + Core::TOX_EXT);
    if (!save.open(QIODevice::WriteOnly)) {
        return false;
    }
    save.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    if (save.write(sealed) != sealed.size()) {
        save.cancelWriting();
        return false;
    }
    return save.commit();
}
} // namespace SpaceProfile
