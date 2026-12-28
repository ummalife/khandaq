/*
    Copyright © 2015-2019 by The qTox Project Contributors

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

#include <QBuffer>
#include <QDebug>
#include <QDir>
#include <QFileInfo>
#include <QLockFile>
#include <QObject>
#include <QSaveFile>
#include <QThread>

#include <cassert>
#include <sodium.h>

#include "profile.h"
#include "locklevel.h"
#include "profilelocker.h"
#include "settings.h"
#include "spacefiles.h"
#include "spaces.h"
#include "src/core/core.h"
#include "src/core/coreav.h"
#include "src/core/corefile.h"
#include "src/model/air/airstart.h"
#include "src/model/air/airyou.h"
#include "src/model/names/namerules.h"
#include "src/net/avatarbroadcaster.h"
#include "src/net/bootstrapnodeupdater.h"
#include "src/nexus.h"
#include "src/widget/tool/identicon.h"
#include "src/widget/widget.h"
#include "src/widget/tool/imessageboxmanager.h"

namespace {
enum class LoadToxDataError
{
    OK = 0,
    FILE_NOT_FOUND,
    COULD_NOT_READ_FILE,
    FILE_IS_EMPTY,
    ENCRYPTED_NO_PASSWORD,
    COULD_NOT_DERIVE_KEY,
    DECRYPTION_FAILED,
    DECRYPT_UNENCRYPTED_FILE
};

enum class CreateToxDataError
{
    OK = 0,
    COULD_NOT_DERIVE_KEY,
    PROFILE_LOCKED,
    ALREADY_EXISTS,
    LOCK_FAILED
};

/**
 * Loads tox data from a file.
 * @param password The password to use to unlock the tox file.
 * @param filePath The path to the tox save file.
 * @param data A QByteArray reference where data will be stored.
 * @param error A LoadToxDataError enum value indicating operation result.
 * @return Pointer to the tox encryption key.
 */
std::unique_ptr<ToxEncrypt> loadToxData(const QString& password, const QString& filePath,
                                        QByteArray& data, LoadToxDataError& error)
{
    std::unique_ptr<ToxEncrypt> tmpKey;
    qint64 fileSize = 0;

    QFile saveFile(filePath);
    qDebug() << "Loading tox save " << filePath;

    if (!saveFile.exists()) {
        error = LoadToxDataError::FILE_NOT_FOUND;
        goto fail;
    }

    if (!saveFile.open(QIODevice::ReadOnly)) {
        error = LoadToxDataError::COULD_NOT_READ_FILE;
        goto fail;
    }

    fileSize = saveFile.size();
    if (fileSize <= 0) {
        error = LoadToxDataError::FILE_IS_EMPTY;
        goto fail;
    }

    data = saveFile.readAll();
    if (ToxEncrypt::isEncrypted(data)) {
        if (password.isEmpty()) {
            error = LoadToxDataError::ENCRYPTED_NO_PASSWORD;
            goto fail;
        }

        tmpKey = ToxEncrypt::makeToxEncrypt(password, data);
        if (!tmpKey) {
            error = LoadToxDataError::COULD_NOT_DERIVE_KEY;
            goto fail;
        }

        data = tmpKey->decrypt(data);
        if (data.isEmpty()) {
            error = LoadToxDataError::DECRYPTION_FAILED;
            goto fail;
        }
    }

    saveFile.close();
    error = LoadToxDataError::OK;
    return tmpKey;
fail:
    saveFile.close();
    return nullptr;
}

/**
 * Create a new tox data save file.
 * @param name The name to use for the new data file.
 * @param password The password to encrypt the data file with, if any.
 * @param error A CreateToxDataError enum value indicating operation result.
 * @return Pointer to the tox encryption key.
 */
std::unique_ptr<ToxEncrypt> createToxData(const QString& name, const QString& password,
                                          const QString& filePath, CreateToxDataError& error,
                                          Paths& paths)
{
    std::unique_ptr<ToxEncrypt> newKey;
    if (!password.isEmpty()) {
        newKey = ToxEncrypt::makeToxEncrypt(password);
        if (!newKey) {
            error = CreateToxDataError::COULD_NOT_DERIVE_KEY;
            return nullptr;
        }
    }

    if (ProfileLocker::hasLock()) {
        error = CreateToxDataError::PROFILE_LOCKED;
        return nullptr;
    }

    if (QFile::exists(filePath)) {
        error = CreateToxDataError::ALREADY_EXISTS;
        return nullptr;
    }

    if (!ProfileLocker::lock(name, paths)) {
        error = CreateToxDataError::LOCK_FAILED;
        return nullptr;
    }

    error = CreateToxDataError::OK;
    return newKey;
}

bool logLoadToxDataError(const LoadToxDataError& error, const QString& path)
{
    switch (error) {
    case LoadToxDataError::OK:
        return false;
    case LoadToxDataError::FILE_NOT_FOUND:
        qWarning() << "The tox save file " << path << " was not found";
        break;
    case LoadToxDataError::COULD_NOT_READ_FILE:
        qCritical() << "The tox save file " << path << " couldn't be opened";
        break;
    case LoadToxDataError::FILE_IS_EMPTY:
        qWarning() << "The tox save file" << path << " is empty!";
        break;
    case LoadToxDataError::ENCRYPTED_NO_PASSWORD:
        qCritical() << "The tox save file is encrypted, but we don't have a password!";
        break;
    case LoadToxDataError::COULD_NOT_DERIVE_KEY:
        qCritical() << "Failed to derive key of the tox save file";
        break;
    case LoadToxDataError::DECRYPTION_FAILED:
        qCritical() << "Failed to decrypt the tox save file";
        break;
    case LoadToxDataError::DECRYPT_UNENCRYPTED_FILE:
        qWarning() << "We have a password, but the tox save file is not encrypted";
        break;
    default:
        break;
    }
    return true;
}

/**
 * Why a save did not load, as the start window says it (E20). A password that does not open an
 * encrypted save and a save damaged after the encryption fail the same way; only a save too short
 * to hold anything is known to be damaged.
 */
Air::OpenFailure loadFailure(LoadToxDataError error, const QString& path)
{
    using Kind = Air::OpenFailure::Kind;
    const QString code = QStringLiteral("LoadToxDataError %1").arg(static_cast<int>(error));
    switch (error) {
    case LoadToxDataError::FILE_NOT_FOUND:
    case LoadToxDataError::COULD_NOT_READ_FILE:
        return Air::OpenFailure(Kind::NoAccess, code);
    case LoadToxDataError::FILE_IS_EMPTY:
    case LoadToxDataError::COULD_NOT_DERIVE_KEY:
        return Air::OpenFailure(Kind::Damaged, code);
    case LoadToxDataError::ENCRYPTED_NO_PASSWORD:
        return Air::OpenFailure(Kind::WrongPassword, code);
    case LoadToxDataError::DECRYPTION_FAILED:
        return Air::OpenFailure(QFileInfo(path).size() <= TOX_PASS_ENCRYPTION_EXTRA_LENGTH
                                    ? Kind::Damaged
                                    : Kind::WrongPassword,
                                code);
    case LoadToxDataError::OK:
    case LoadToxDataError::DECRYPT_UNENCRYPTED_FILE:
        break;
    }
    return Air::OpenFailure(Kind::Other, code);
}

bool logCreateToxDataError(const CreateToxDataError& error, const QString& userName)
{
    switch (error) {
    case CreateToxDataError::OK:
        return false;
    case CreateToxDataError::COULD_NOT_DERIVE_KEY:
        qCritical() << "Failed to derive key for the tox save";
        break;
    case CreateToxDataError::PROFILE_LOCKED:
        qCritical() << "Tried to create profile " << userName
                    << ", but another profile is already locked!";
        break;
    case CreateToxDataError::ALREADY_EXISTS:
        qCritical() << "Tried to create profile " << userName << ", but it already exists!";
        break;
    case CreateToxDataError::LOCK_FAILED:
        qWarning() << "Failed to lock profile " << userName;
        break;
    default:
        break;
    }
    return true;
}
} // namespace

/**
 * @class Profile
 * @brief Manages user profiles.
 *
 * @var bool Profile::newProfile
 * @brief True if this is a newly created profile, with no .tox save file yet.
 *
 * @var bool Profile::isRemoved
 * @brief True if the profile has been removed by remove().
 */

QStringList Profile::profiles;

bool Profile::initCore(const QByteArray& toxsave, Settings& s, bool isNewProfile,
                       CameraSource& cameraSource, Air::OpenFailure& failure)
{
    // KHANDAQ (redesign E20): a core that does not start is said under the field of the start
    // window. qTox emitted signals here that nothing was connected to yet, and the profile went on
    // without a core into the main window, which then failed on it.
    using Kind = Air::OpenFailure::Kind;
    if (toxsave.isEmpty() && !isNewProfile) {
        qCritical() << "Existing toxsave is empty";
        failure = Air::OpenFailure(Kind::Damaged, QStringLiteral("save empty"));
        return false;
    }

    if (!toxsave.isEmpty() && isNewProfile) {
        qCritical() << "New profile has toxsave data";
        failure = Air::OpenFailure(Kind::Other, QStringLiteral("new save"));
        return false;
    }

    bootstrapNodes = std::unique_ptr<BootstrapNodeUpdater>(
        new BootstrapNodeUpdater(s.getProxy(), paths));

    Core::ToxCoreErrors err = Core::ToxCoreErrors::FAILED_TO_START;
    core = Core::makeToxCore(toxsave, s, *bootstrapNodes, &err);
    if (!core) {
        const QString code = QStringLiteral("ToxCoreErrors %1").arg(static_cast<int>(err));
        switch (err) {
        case Core::ToxCoreErrors::BAD_PROXY:
            failure = Air::OpenFailure(Kind::BadProxy, code);
            break;
        case Core::ToxCoreErrors::INVALID_SAVE:
            failure = Air::OpenFailure(Kind::Damaged, code);
            break;
        case Core::ToxCoreErrors::ERROR_ALLOC:
        case Core::ToxCoreErrors::FAILED_TO_START:
            failure = Air::OpenFailure(Kind::Other, code);
            break;
        }

        qDebug() << "Failed to start Toxcore";
        return false;
    }

    coreAv = CoreAV::makeCoreAV(core->getTox(), core->getCoreLoopLock(), s, s, s, cameraSource);
    if (!coreAv) {
        qDebug() << "Failed to start ToxAV";
        core.reset();
        failure = Air::OpenFailure(Kind::Other, QStringLiteral("toxav"));
        return false;
    }

    // Tell Core that we run with AV before doing anything else
    core->setAv(coreAv.get());
    coreAv->start();

    if (isNewProfile) {
        // KHANDAQ (redesign E17): a new profile starts without a status line, as on the phones;
        // qTox wrote a joke into every new one. The name is the one typed on first launch (E19),
        // which the name of the profile file only follows. KHANDAQ (names, 30.11.2026, NAMES.md
        // §3.3, §3.4): a profile made without one takes the name of its file as the name rules
        // clean it, and none when nothing is left: Core::setUsername takes no name they refuse.
        // KHANDAQ (task 18, D8): a space takes no name from its file, whose name is the path of its folder: it starts
        // without one, as its contacts must learn nothing of it.
        const QString selfName = !initialUsername.isEmpty() ? initialUsername
                                 : Spaces::isSpaceName(name) ? QString()
                                                             : Names::sanitizeIncomingName(name);
        if (!selfName.isEmpty()) {
            core->setUsername(selfName);
        }
        onSaveToxSave();
    } else if (Air::isLegacyDefaultStatus(core->getStatusMessage())) {
        // The joke an older build wrote, never chosen by the person: cleared once, at load.
        qDebug() << "Clearing the default status message of an older build";
        core->setStatusMessage(QString());
        onSaveToxSave();
    }

    // save tox file when Core requests it
    connect(core.get(), &Core::saveRequest, this, &Profile::onSaveToxSave);
    // QA live F11: the groups whose leave is not done and saved yet are kept with the profile, and
    // a leave that the app closing or a crash cut short is finished now, before the groups load.
    connect(core.get(), &Core::pendingGroupLeavesChanged, this, [this](const QString& stored) {
        if (isRemoved) {
            return;
        }
        settings.setPendingGroupLeaves(stored);
        settings.savePersonal();
    });
    core->leaveStoredGroups(settings.getPendingGroupLeaves());
    // KHANDAQ (beta feedback 2026-11-22): the groups with a name of our own, kept with the profile:
    // the joins below and the groups that load take it, and a rename of the profile leaves it.
    connect(core.get(), &Core::groupSelfNamesChanged, this, [this](const QString& stored) {
        if (isRemoved) {
            return;
        }
        settings.setGroupSelfNames(stored);
        settings.savePersonal();
    });
    core->restoreGroupSelfNames(settings.getGroupSelfNames());
    // 0.2.56: toxcore saves a group joined by its ID only once it synced; until then the profile
    // keeps its chat id, and it is joined again now, before the groups load.
    connect(core.get(), &Core::unsyncedGroupJoinsChanged, this, [this](const QString& stored) {
        if (isRemoved) {
            return;
        }
        settings.setUnsyncedGroupJoins(stored);
        settings.savePersonal();
    });
    // KHANDAQ (parity GRP-05): with the passwords they were joined with.
    connect(core.get(), &Core::unsyncedGroupPasswordsChanged, this, [this](const QString& stored) {
        if (isRemoved) {
            return;
        }
        settings.setUnsyncedGroupPasswords(stored);
        settings.savePersonal();
    });
    // KHANDAQ (GRP-10): and those of them that wait for an invitation after Enter password.
    connect(core.get(), &Core::waitingGroupJoinsChanged, this, [this](const QString& stored) {
        if (isRemoved) {
            return;
        }
        settings.setWaitingGroupJoins(stored);
        settings.savePersonal();
    });
    core->rejoinStoredGroups(settings.getUnsyncedGroupJoins(),
                             settings.getUnsyncedGroupPasswords(), settings.getWaitingGroupJoins());
    // react to avatar changes
    connect(core.get(), &Core::friendAvatarRemoved, this, &Profile::removeAvatar);
    connect(core.get(), &Core::friendAvatarChanged, this, &Profile::setFriendAvatar);
    connect(core.get(), &Core::fileAvatarOfferReceived, this, &Profile::onAvatarOfferReceived,
            Qt::ConnectionType::QueuedConnection);
    // broadcast our own avatar
    avatarBroadcaster = std::unique_ptr<AvatarBroadcaster>(new AvatarBroadcaster(*core));
    // KHANDAQ (task 16, stage 3, part 3): the folder of the profile's photos, named by its public key, and the sweep
    // that runs at each opening.
    // KHANDAQ (task 18, D7): a space keeps them in its own folder, as everything of it.
    const QString photosRoot =
        Spaces::isSpaceName(name)
            ? SpaceFiles::openFolder(Spaces::folderOfProfile(paths.getSettingsDirPath(), name))
                  + QStringLiteral("wallpapers")
            : WallpaperPhotos::root(paths);
    const QString selfKey = core->getSelfPublicKey().toString();
    const QString toxFile = name + Core::TOX_EXT;
    // KHANDAQ (13.12.2026): a portable copy keeps its photos beside its profiles; what an earlier
    // version of it left in the local application data comes over at this opening, its own only.
    if (paths.isPortable() && !Spaces::isSpaceName(name)) {
        WallpaperPhotos::bringOver(WallpaperPhotos::systemRoot(), photosRoot, selfKey, toxFile,
                                   WallpaperPhotos::installedHas(toxFile));
    }
    s.openWallpaperPhotos(WallpaperPhotos::folderOf(photosRoot, selfKey), toxFile);
    return true;
}

Profile::Profile(const QString& name_, std::unique_ptr<ToxEncrypt> passkey_, Paths& paths_,
    Settings& settings_)
    : name{name_}
    , passkey{std::move(passkey_)}
    , isRemoved{false}
    , encrypted{passkey != nullptr}
    , paths{paths_}
    , settings{settings_}
{}

/**
 * @brief Locks and loads an existing profile and creates the associate Core* instance.
 * @param name Profile name.
 * @param password Profile password.
 * @return Returns a nullptr on error. Profile pointer otherwise.
 *
 * @note If the profile is already in use return nullptr.
 */
Profile* Profile::loadProfile(const QString& name, const QString& password, Settings& settings,
                              const QCommandLineParser* parser, CameraSource& cameraSource,
                              IMessageBoxManager& messageBoxManager, Air::OpenFailure* failure,
                              bool withoutProxy)
{
    using Kind = Air::OpenFailure::Kind;
    const auto fail = [failure](const Air::OpenFailure& why) -> Profile* {
        if (failure) {
            *failure = why;
        }
        return nullptr;
    };
    if (ProfileLocker::hasLock()) {
        qCritical() << "Tried to load profile " << name << ", but another profile is already locked!";
        return fail(Air::OpenFailure(Kind::Other, QStringLiteral("locked here")));
    }

    Paths& paths = settings.getPaths();
    if (!ProfileLocker::lock(name, paths)) {
        qWarning() << "Failed to lock profile " << name;
        return fail(Air::OpenFailure(Kind::InUse, QStringLiteral("lock")));
    }

    LoadToxDataError error;
    QByteArray toxsave = QByteArray();
    QString path = paths.getSettingsDirPath() + name + ".tox";
    std::unique_ptr<ToxEncrypt> tmpKey = loadToxData(password, path, toxsave, error);
    if (logLoadToxDataError(error, path)) {
        ProfileLocker::unlock();
        return fail(loadFailure(error, path));
    }

    Profile* p = new Profile(name, std::move(tmpKey), paths, settings);

    // Core settings are saved per profile, need to load them before starting Core
    constexpr bool isNewProfile = false;
    settings.updateProfileData(p, parser, isNewProfile);
    if (withoutProxy) {
        // The proxy of these network settings kept toxcore from starting: it goes, as the person
        // was told before asking for it.
        settings.setProxyType(Settings::ProxyType::ptNone);
    }

    Air::OpenFailure coreFailure;
    if (!p->initCore(toxsave, settings, isNewProfile, cameraSource, coreFailure)) {
        // Nothing of the profile is saved without a core: its files stay as they were.
        delete p;
        return fail(coreFailure);
    }
    p->loadDatabase(password, messageBoxManager);

    return p;
}

/**
 * @brief Creates a new profile and the associated Core* instance.
 * @param name Username.
 * @param password If password is not empty, the profile will be encrypted.
 * @return Returns a nullptr on error. Profile pointer otherwise.
 *
 * @note If the profile is already in use return nullptr.
 */
Profile* Profile::createProfile(const QString& name, const QString& password, Settings& settings,
                                const QCommandLineParser* parser, CameraSource& cameraSource,
                                IMessageBoxManager& messageBoxManager, Air::OpenFailure* failure,
                                const QString& selfName)
{
    CreateToxDataError error;
    Paths& paths = settings.getPaths();
    QString path = paths.getSettingsDirPath() + name + ".tox";
    std::unique_ptr<ToxEncrypt> tmpKey = createToxData(name, password, path, error, paths);

    if (logCreateToxDataError(error, name)) {
        if (failure) {
            *failure =
                Air::OpenFailure(Air::OpenFailure::Kind::Other,
                                 QStringLiteral("CreateToxDataError %1").arg(static_cast<int>(error)));
        }
        return nullptr;
    }

    settings.createPersonal(name);
    Profile* p = new Profile(name, std::move(tmpKey), paths, settings);
    p->initialUsername = selfName;

    constexpr bool isNewProfile = true;
    settings.updateProfileData(p, parser, isNewProfile);

    Air::OpenFailure coreFailure;
    if (!p->initCore(QByteArray(), settings, isNewProfile, cameraSource, coreFailure)) {
        // A profile that never started leaves nothing behind: its settings file goes too.
        delete p;
        removeFiles(name, paths);
        if (failure) {
            *failure = coreFailure;
        }
        return nullptr;
    }
    p->loadDatabase(password, messageBoxManager);
    return p;
}

Profile::~Profile()
{
    if (isRemoved) {
        // QA live F11: our leaves that wait for their notice are done before toxcore goes. Nothing
        // the core says reaches the removed profile any more: it saves nothing.
        if (core) {
            disconnect(core.get(), nullptr, this, nullptr);
            core->leavePendingGroupsNow();
            // KHANDAQ (task 18 S2): its loop ends before the members it reads and calls go, as below.
            core->stop();
        }
        settings.unloadPersonal(*this);
        return;
    }

    if (!core) {
        // Toxcore never started (initCore): there is nothing to save, and the files stay as they were.
        settings.unloadPersonal(*this);
        ProfileLocker::unlock();
        return;
    }

    // QA live F11: our leaves that wait for their notice are done now, and toxcore let go of the
    // groups, so that the save below holds none of them; only after it the profile stops keeping
    // their chat ids.
    core->leavePendingGroupsNow();
    // 0.2.56: our joins by ID that did not sync are read before the save, as the loop of the node
    // still turns. A group that syncs in between is then in both, and the next start keeps the one
    // in the save (Core::rejoinStoredGroups); read after the save, it was in neither, and lost.
    const QString unsyncedGroupJoins = core->getUnsyncedGroupJoins();
    const QString unsyncedGroupPasswords = core->getUnsyncedGroupPasswords();
    const QString waitingGroupJoins = core->getWaitingGroupJoins();
    onSaveToxSave();
    settings.setPendingGroupLeaves(core->getPendingGroupLeaves());
    // KHANDAQ (task 18 S2, 09.12.2026): the loop of the core ends here, once nothing more is read of it. The members go
    // in the reverse of their order, and the node list (bootstrapNodes) and the CoreAV go before the core, whose
    // destructor stopped the loop only then: offline, the loop read the node list every five seconds, and one read
    // that came after the list went called a pure virtual method on what was left of it, and the app aborted.
    core->stop();
    settings.setUnsyncedGroupJoins(unsyncedGroupJoins);
    settings.setUnsyncedGroupPasswords(unsyncedGroupPasswords);
    settings.setWaitingGroupJoins(waitingGroupJoins);
    settings.savePersonal();
    settings.sync();
    settings.unloadPersonal(*this);
    ProfileLocker::assertLock(paths);
    assert(ProfileLocker::getCurLockName() == name);
    ProfileLocker::unlock();
}

/**
 * @brief Lists all the files in the config dir with a given extension
 * @param extension Raw extension, e.g. "jpeg" not ".jpeg".
 * @return Vector of filenames.
 */
QStringList Profile::getFilesByExt(QString extension, Settings& settings)
{
    QDir dir(settings.getPaths().getSettingsDirPath());
    QStringList out;
    dir.setFilter(QDir::Files | QDir::NoDotAndDotDot);
    dir.setNameFilters(QStringList("*." + extension));
    QFileInfoList list = dir.entryInfoList();
    out.reserve(list.size());
    for (QFileInfo file : list) {
        out += file.completeBaseName();
    }

    return out;
}

/**
 * @brief Scan for profile, automatically importing them if needed.
 * @warning NOT thread-safe.
 */
const QStringList Profile::getAllProfileNames(Settings& settings)
{
    profiles.clear();
    QStringList toxfiles = getFilesByExt("tox", settings), inifiles = getFilesByExt("ini", settings);
    for (const QString& toxfile : toxfiles) {
        if (!inifiles.contains(toxfile)) {
            settings.createPersonal(toxfile);
        }

        profiles.append(toxfile);
    }
    return profiles;
}

Core& Profile::getCore() const
{
    Core* c = core.get();
    assert(c != nullptr);
    return *c;
}

QString Profile::getName() const
{
    return name;
}

/**
 * @brief Starts the Core thread
 */
void Profile::startCore()
{
    // kriby: code duplication belongs in initCore, but cannot yet due to Core/Profile coupling
    connect(core.get(), &Core::requestSent, this, &Profile::onRequestSent);
    emit coreChanged(*core);

    core->start();

    const ToxPk& selfPk = core->getSelfPublicKey();
    const QByteArray data = loadAvatarData(selfPk);
    if (data.isEmpty()) {
        qDebug() << "Self avatar not found, will broadcast empty avatar to friends";
    }
    // TODO(sudden6): moved here, because it crashes in the constructor
    // reason: Core::getInstance() returns nullptr, because it's not yet initialized
    // solution: kill Core::getInstance
    setAvatar(data);
}

/**
 * @brief Saves the profile's .tox save, encrypted if needed.
 * @warning Invalid on deleted profiles.
 */
void Profile::onSaveToxSave()
{
    QByteArray data = core->getToxSaveData();
    assert(data.size());
    saveToxSave(data);
}

// TODO(sudden6): handle this better maybe?
void Profile::onAvatarOfferReceived(uint32_t friendId, uint32_t fileId, const QByteArray& avatarHash, uint64_t filesize)
{
    // accept if we don't have it already
    const bool accept = getAvatarHash(core->getFriendPublicKey(friendId)) != avatarHash;
    core->getCoreFile()->handleAvatarOffer(friendId, fileId, accept, filesize);
}

/**
 * @brief Write the .tox save, encrypted if needed.
 * @param data Byte array of profile save.
 * @return true if successfully saved, false otherwise
 * @warning Invalid on deleted profiles.
 */
bool Profile::saveToxSave(QByteArray data)
{
    assert(!isRemoved);
    ProfileLocker::assertLock(paths);
    assert(ProfileLocker::getCurLockName() == name);

    QString path = paths.getSettingsDirPath() + name + ".tox";
    qDebug() << "Saving tox save to " << path;
    QSaveFile saveFile(path);
    if (!saveFile.open(QIODevice::WriteOnly)) {
        qCritical() << "Tox save file " << path << " couldn't be opened";
        return false;
    }

    if (encrypted) {
        data = passkey->encrypt(data);
        if (data.isEmpty()) {
            qCritical() << "Failed to encrypt, can't save!";
            saveFile.cancelWriting();
            return false;
        }
    }

    saveFile.write(data);

    // check if everything got written
    if (saveFile.flush()) {
        saveFile.commit();
    } else {
        saveFile.cancelWriting();
        qCritical() << "Failed to write, can't save!";
        return false;
    }
    return true;
}

/**
 * @brief Gets the path of the avatar file cached by this profile and corresponding to this owner
 * ID.
 * @param owner Path to avatar of friend with this PK will returned.
 * @param forceUnencrypted If true, return the path to the plaintext file even if this is an
 * encrypted profile.
 * @return Path to the avatar.
 */
QString Profile::avatarPath(const ToxPk& owner, bool forceUnencrypted)
{
    return avatarsFolder()
           + avatarFileName(owner, core->getSelfPublicKey(), encrypted && !forceUnencrypted);
}

QString Profile::avatarFileName(const ToxPk& owner, const ToxPk& self, bool withPassword)
{
    const QString ownerStr = owner.toString();
    if (!withPassword) {
        return ownerStr + ".png";
    }

    QByteArray idData = ownerStr.toUtf8();
    QByteArray pubkeyData = self.getByteArray();
    constexpr int hashSize = TOX_PUBLIC_KEY_SIZE;
    static_assert(hashSize >= crypto_generichash_BYTES_MIN && hashSize <= crypto_generichash_BYTES_MAX,
                  "Hash size not supported by libsodium");
    static_assert(hashSize >= crypto_generichash_KEYBYTES_MIN
                      && hashSize <= crypto_generichash_KEYBYTES_MAX,
                  "Key size not supported by libsodium");
    QByteArray hash(hashSize, 0);
    crypto_generichash(reinterpret_cast<uint8_t*>(hash.data()), hashSize, reinterpret_cast<uint8_t*>(idData.data()), idData.size(),
                       reinterpret_cast<uint8_t*>(pubkeyData.data()), pubkeyData.size());
    return QString::fromUtf8(hash.toHex()).toUpper() + ".png";
}

/**
 * KHANDAQ (task 18, D7; docs/DESIGN-spaces.md 3.1): the folder of the avatars this profile keeps, ending with "/": the
 * avatars folder of the settings folder, which every profile of the computer shares, or the one in a space's folder.
 */
QString Profile::avatarsFolder() const
{
    return Spaces::folderOfProfile(paths.getSettingsDirPath(), name) + QStringLiteral("avatars/");
}

/**
 * @brief Get our avatar from cache.
 * @return Avatar as QPixmap.
 */
QPixmap Profile::loadAvatar()
{
    return loadAvatar(core->getSelfPublicKey());
}

/**
 * @brief Get a contact's avatar from cache.
 * @param owner Friend PK to load avatar.
 * @return Avatar as QPixmap.
 */
QPixmap Profile::loadAvatar(const ToxPk& owner)
{
    QPixmap pic;
    if (settings.getShowIdenticons()) {

        const QByteArray avatarData = loadAvatarData(owner);
        if (avatarData.isEmpty()) {
            pic = QPixmap::fromImage(Identicon(owner.getByteArray()).toImage(16));
        } else {
            pic.loadFromData(avatarData);
        }

    } else {
        pic.loadFromData(loadAvatarData(owner));
    }

    return pic;
}

/**
 * @brief Get a contact's avatar from cache.
 * @param owner Friend PK to load avatar.
 * @return Avatar as QByteArray.
 */
QByteArray Profile::loadAvatarData(const ToxPk& owner)
{
    QString path = avatarPath(owner);
    bool avatarEncrypted = encrypted;
    // If the encrypted avatar isn't found, try loading the unencrypted one for the same ID
    if (avatarEncrypted && !QFile::exists(path)) {
        avatarEncrypted = false;
        path = avatarPath(owner, true);
    }

    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }

    QByteArray pic = file.readAll();
    if (avatarEncrypted && !pic.isEmpty()) {
        pic = passkey->decrypt(pic);
        if (pic.isEmpty()) {
            qWarning() << "Failed to decrypt avatar at" << path;
        }
    }

    return pic;
}

void Profile::loadDatabase(QString password, IMessageBoxManager& messageBoxManager)
{
    assert(core);

    if (isRemoved) {
        qDebug() << "Can't load database of removed profile";
        return;
    }

    QByteArray salt = core->getSelfPublicKey().getByteArray();
    if (salt.size() != TOX_PASS_SALT_LENGTH) {
        qWarning() << "Couldn't compute salt from public key" << name;
        messageBoxManager.showError(QObject::tr("Error"),
                       QObject::tr("Khandaq couldn't open your chat logs, they will be disabled."));
    }
    // At this point it's too early to load the personal settings (Nexus will do it), so we always
    // load
    // the history, and if it fails we can't change the setting now, but we keep a nullptr
    database = std::make_shared<RawDatabase>(getDbPath(name, settings.getPaths()),
        password, salt);
    if (database && database->isOpen()) {
        history.reset(new History(database, settings, messageBoxManager));
    } else {
        qWarning() << "Failed to open database for profile" << name;
        messageBoxManager.showError(QObject::tr("Error"),
                       QObject::tr("Khandaq couldn't open your chat logs, they will be disabled."));
    }
}

/**
 * @brief Sets our own avatar
 * @param pic Picture to use as avatar, if empty an Identicon will be used depending on settings
 */
void Profile::setAvatar(QByteArray pic)
{
    QPixmap pixmap;
    QByteArray avatarData;
    const ToxPk& selfPk = core->getSelfPublicKey();
    if (!pic.isEmpty()) {
        pixmap.loadFromData(pic);
        avatarData = pic;
    } else {
        if (settings.getShowIdenticons()) {
            const QImage identicon = Identicon(selfPk.getByteArray()).toImage(32);
            pixmap = QPixmap::fromImage(identicon);

        } else {
            pixmap.load(":/img/contact_dark.svg");
        }
    }

    saveAvatar(selfPk, avatarData);

    emit selfAvatarChanged(pixmap);
    avatarBroadcaster->setAvatar(avatarData);
    avatarBroadcaster->enableAutoBroadcast();
}


/**
 * @brief Sets a friends avatar
 * @param pic Picture to use as avatar, if empty an Identicon will be used depending on settings
 * @param owner pk of friend
 */
void Profile::setFriendAvatar(const ToxPk& owner, QByteArray pic)
{
    QPixmap pixmap;
    QByteArray avatarData;
    if (!pic.isEmpty()) {
        pixmap.loadFromData(pic);
        avatarData = pic;
        emit friendAvatarSet(owner, pixmap);
    } else if (settings.getShowIdenticons()) {
        const QImage identicon = Identicon(owner.getByteArray()).toImage(32);
        pixmap = QPixmap::fromImage(identicon);
        emit friendAvatarSet(owner, pixmap);
    } else {
        pixmap.load(":/img/contact_dark.svg");
        emit friendAvatarRemoved(owner);
    }
    friendAvatarChanged(owner, pixmap);
    saveAvatar(owner, avatarData);
}

/**
 * @brief Adds history message about friendship request attempt if history is enabled
 * @param friendPk Pk of a friend which request is destined to
 * @param message Friendship request message
 */
void Profile::onRequestSent(const ToxPk& friendPk, const QString& message)
{
    if (!isHistoryEnabled()) {
        return;
    }

    // An action line, read as "<your name> sent a request: ...": qTox offered "friendship" here,
    // a word the redesign's dictionary gives up for contact and request.
    //: Written into the history when you send a request; /me stands for your name
    const QString inviteStr = Core::tr("/me sent a request: \"%1\"").arg(message);
    const ToxPk selfPk = core->getSelfPublicKey();
    const QDateTime datetime = QDateTime::currentDateTime();
    const QString selfName = core->getUsername();
    history->addNewMessage(friendPk, inviteStr, selfPk, datetime, true, ExtensionSet(), selfName);
}

/**
 * @brief Save an avatar to cache.
 * @param pic Picture to save.
 * @param owner PK of avatar owner.
 */
void Profile::saveAvatar(const ToxPk& owner, const QByteArray& avatar)
{
    const bool needEncrypt = encrypted && !avatar.isEmpty();
    const QByteArray& pic = needEncrypt ? passkey->encrypt(avatar) : avatar;

    QString path = avatarPath(owner);
    QDir().mkpath(avatarsFolder());
    if (pic.isEmpty()) {
        QFile::remove(path);
    } else {
        QSaveFile file(path);
        if (!file.open(QIODevice::WriteOnly)) {
            qWarning() << "Tox avatar " << path << " couldn't be saved";
            return;
        }
        file.write(pic);
        file.commit();
    }
}

/**
 * @brief Get the tox hash of a cached avatar.
 * @param owner Friend PK to get hash.
 * @return Avatar tox hash.
 */
QByteArray Profile::getAvatarHash(const ToxPk& owner)
{
    QByteArray pic = loadAvatarData(owner);
    QByteArray avatarHash(TOX_HASH_LENGTH, 0);
    tox_hash(reinterpret_cast<uint8_t*>(avatarHash.data()), reinterpret_cast<uint8_t*>(pic.data()), pic.size());
    return avatarHash;
}

/**
 * @brief Removes our own avatar.
 */
void Profile::removeSelfAvatar()
{
    removeAvatar(core->getSelfPublicKey());
}

/**
 * @brief Removes friend avatar.
 */
void Profile::removeFriendAvatar(const ToxPk& owner)
{
    removeAvatar(owner);
}

/**
 * @brief Checks that the history is enabled in the settings, and loaded successfully for this
 * profile.
 * @return True if enabled, false otherwise.
 */
bool Profile::isHistoryEnabled()
{
    return settings.getEnableLogging() && history;
}

/**
 * @brief Get chat history.
 * @return May return a nullptr if the history failed to load.
 */
History* Profile::getHistory()
{
    return history.get();
}

/**
 * @brief Removes a cached avatar.
 * @param owner Friend PK whose avater to delete.
 */
void Profile::removeAvatar(const ToxPk& owner)
{
    QFile::remove(avatarPath(owner));
    if (owner == core->getSelfPublicKey()) {
        setAvatar({});
    } else {
        setFriendAvatar(owner, {});
    }
}

QString Profile::savedFilesFolder(const QString& name, Paths& paths)
{
    // KHANDAQ (task 18, D9): a space keeps them in its plain folder, sealed into its store (SpaceFiles).
    if (Spaces::isSpaceName(name)) {
        return SpaceFiles::openFolder(Spaces::folderOfProfile(paths.getSettingsDirPath(), name))
               + QStringLiteral("saved");
    }
    return paths.getSettingsDirPath() + name + QStringLiteral(".saved");
}

QStringList Profile::removeFiles(const QString& name, Paths& paths, const QString& photosRoot)
{
    const QString path = paths.getSettingsDirPath() + name;
    // KHANDAQ (task 18, D6): with its password sealed under the lock, when it was at level 2.
    const QStringList files{path + Core::TOX_EXT, path + QStringLiteral(".ini"), getDbPath(name, paths),
                            LockLevel::pathOf(paths.getSettingsDirPath(), name)};
    // The files go only while this lock is held, so no instance can open the profile meanwhile. As
    // in ProfileLocker::lock(), the lock of another instance is stale only once its process is gone.
    QLockFile lock(ProfileLocker::lockPathFromName(name, paths));
    lock.setStaleLockTime(0);
    const bool openHere = ProfileLocker::hasLock() && ProfileLocker::getCurLockName() == name;
    if (openHere || !lock.tryLock()) {
        qWarning() << "Not removing profile" << name << "while it is open";
        return files;
    }
    QStringList left;
    for (const QString& file : files) {
        if (QFile::exists(file) && !QFile::remove(file)) {
            qWarning() << "Could not remove file" << file;
            left.append(file);
        }
    }
    // KHANDAQ (task 14, desktop part 2, G6): and the copies its Saved Messages kept.
    QDir saved(savedFilesFolder(name, paths));
    if (saved.exists() && !saved.removeRecursively()) {
        qWarning() << "Could not remove the folder of saved files" << saved.path();
        left.append(saved.path());
    }
    // KHANDAQ (task 16, stage 3, part 3): and the folder of its photos, found by its owner file: the key that names
    // it may be inside an encrypted file whose password is forgotten.
    left += WallpaperPhotos::removeOwnedBy(
        photosRoot.isNull() ? WallpaperPhotos::root(paths) : photosRoot, name + Core::TOX_EXT);
    profiles.removeAll(name);
    return left;
}

bool Profile::exists(QString name, Paths& paths)
{
    // KHANDAQ (task 18, D7; DESIGN-spaces.md 3.3): a space is never a profile to open by its name (-p, the current
    // profile): it opens only through its PIN.
    if (Spaces::isSpaceName(name)) {
        return false;
    }
    QString path = paths.getSettingsDirPath() + name;
    return QFile::exists(path + ".tox");
}

/**
 * @brief Checks, if profile has a password.
 * @return True if we have a password set (doesn't check the actual file on disk).
 */
bool Profile::isEncrypted() const
{
    return encrypted;
}

/**
 * @brief Checks if profile is encrypted.
 * @note Checks the actual file on disk.
 * @param name Profile name.
 * @return True if profile is encrypted, false otherwise.
 */
bool Profile::isEncrypted(QString name, Paths& paths)
{
    uint8_t data[TOX_PASS_ENCRYPTION_EXTRA_LENGTH] = {0};
    QString path = paths.getSettingsDirPath() + name + ".tox";
    QFile saveFile(path);
    if (!saveFile.open(QIODevice::ReadOnly)) {
        qWarning() << "Couldn't open tox save " << path;
        return false;
    }

    saveFile.read(reinterpret_cast<char*>(data), TOX_PASS_ENCRYPTION_EXTRA_LENGTH);
    saveFile.close();

    return tox_is_data_encrypted(data);
}

bool Profile::passwordOpens(const QString& name, const QString& password, Paths& paths)
{
    if (password.isEmpty()) {
        return false;
    }
    QFile saveFile(paths.getSettingsDirPath() + name + ".tox");
    if (!saveFile.open(QIODevice::ReadOnly)) {
        return false;
    }
    const QByteArray data = saveFile.readAll();
    saveFile.close();
    if (!ToxEncrypt::isEncrypted(data)) {
        return false;
    }
    const std::unique_ptr<ToxEncrypt> key = ToxEncrypt::makeToxEncrypt(password, data);
    if (!key) {
        return false;
    }
    QByteArray plain = key->decrypt(data);
    const bool opens = !plain.isEmpty();
    if (opens) {
        // The saved profile, keys included: nothing of it outlives the answer.
        sodium_memzero(plain.data(), static_cast<size_t>(plain.size()));
    }
    return opens;
}

/**
 * @brief Removes the profile permanently.
 * Updates the profiles vector.
 * @return Vector of filenames that could not be removed.
 * @warning It is invalid to call loadToxSave or saveToxSave on a deleted profile.
 */
QStringList Profile::remove()
{
    if (isRemoved) {
        qWarning() << "Profile " << name << " is already removed!";
        return {};
    }
    isRemoved = true;

    qDebug() << "Removing profile" << name;
    for (int i = 0; i < profiles.size(); ++i) {
        if (profiles[i] == name) {
            profiles.removeAt(i);
            i--;
        }
    }
    QString path = paths.getSettingsDirPath() + name;
    ProfileLocker::unlock();

    QFile profileMain{path + ".tox"};
    QFile profileConfig{path + ".ini"};

    QStringList ret;

    if (!profileMain.remove() && profileMain.exists()) {
        ret.push_back(profileMain.fileName());
        qWarning() << "Could not remove file " << profileMain.fileName();
    }
    if (!profileConfig.remove() && profileConfig.exists()) {
        ret.push_back(profileConfig.fileName());
        qWarning() << "Could not remove file " << profileConfig.fileName();
    }

    QString dbPath = getDbPath(name, settings.getPaths());
    if (database && database->isOpen() && !database->remove() && QFile::exists(dbPath)) {
        ret.push_back(dbPath);
        qWarning() << "Could not remove file " << dbPath;
    }
    // KHANDAQ (task 14, desktop part 2, G6): and the copies its Saved Messages kept.
    QDir saved(savedFilesFolder(name, settings.getPaths()));
    if (saved.exists() && !saved.removeRecursively()) {
        ret.push_back(saved.path());
        qWarning() << "Could not remove the folder of saved files" << saved.path();
    }
    // KHANDAQ (task 16, stage 3, part 3): and the folder of its photos with its owner file.
    const QString photos = settings.getWallpaperPhotoFolder();
    if (!WallpaperPhotos::removeFolder(photos)) {
        ret.push_back(photos);
    }
    ret += WallpaperPhotos::removeOwnedBy(WallpaperPhotos::root(settings.getPaths()),
                                          name + Core::TOX_EXT);

    history.reset();
    database.reset();

    return ret;
}

/**
 * @brief Tries to rename the profile.
 * @param newName New name for the profile.
 * @return False on error, true otherwise.
 */
bool Profile::rename(QString newName)
{
    // KHANDAQ (task 18, D7): a space keeps the name of its folder; none takes the name of a space.
    if (Spaces::isSpaceName(name) || Spaces::isSpaceName(newName)) {
        return false;
    }
    QString path = paths.getSettingsDirPath() + name,
            newPath = paths.getSettingsDirPath() + newName;

    if (!ProfileLocker::lock(newName, paths)) {
        return false;
    }

    QFile::rename(path + ".tox", newPath + ".tox");
    QFile::rename(path + ".ini", newPath + ".ini");
    // KHANDAQ (task 18, D6): at level 2 its password sealed under the lock goes with it.
    if (!LockLevel::rename(paths.getSettingsDirPath(), name, newName)) {
        qWarning() << "Could not rename the key file of the lock";
    }
    if (database) {
        database->rename(newName);
    }
    // KHANDAQ (task 14, desktop part 2, G6): the copies of Saved Messages go with the profile.
    const QString saved = savedFilesFolder(name, paths);
    if (QFileInfo::exists(saved) && !QDir().rename(saved, savedFilesFolder(newName, paths))) {
        qWarning() << "Could not rename the folder of saved files";
    }
    // KHANDAQ (task 16, stage 3, part 3): the owner file of its photos' folder names the new file.
    WallpaperPhotos::renameOwner(WallpaperPhotos::root(paths), name + Core::TOX_EXT,
                                 newName + Core::TOX_EXT);
    settings.renameWallpaperPhotos(newName + Core::TOX_EXT);

    bool resetAutorun = settings.getAutorun();
    settings.setAutorun(false);
    settings.setCurrentProfile(newName);
    if (resetAutorun) {
        settings.setAutorun(true); // fixes -p flag in autostart command line
    }

    name = newName;
    emit renamed(newName);
    return true;
}

const ToxEncrypt* Profile::getPasskey() const
{
    return passkey.get();
}

std::shared_ptr<const ToxEncrypt> Profile::getSharedPasskey() const
{
    return passkey;
}

/**
 * @brief Changes the encryption password and re-saves everything with it
 * @param newPassword Password for encryption, if empty profile will be decrypted.
 * @param oldPassword Supply previous password if already encrypted or empty QString if not yet
 * encrypted.
 * @return Empty QString on success or error message on failure.
 */
QString Profile::setPassword(const QString& newPassword)
{
    std::shared_ptr<const ToxEncrypt> newpasskey;
    if (!newPassword.isEmpty()) {
        newpasskey = ToxEncrypt::makeToxEncrypt(newPassword);
        if (!newpasskey) {
            qCritical()
                << "Failed to derive key from password, the profile won't use the new password";
            // KHANDAQ (task 25, batch 0): a mark of the failure, never shown: ProfileInfo only asks
            // whether there is one, and You says its own words.
            return QStringLiteral(
                "Failed to derive key from password, the profile won't use the new password.");
        }
    }

    // KHANDAQ (task 18, X3): the avatars are read with the key they were written with, before it changes, and
    // written again below with the new one.
    QVector<ToxPk> avatarOwners{core->getSelfPublicKey()};
    for (const uint32_t friendId : core->getFriendList()) {
        avatarOwners.append(core->getFriendPublicKey(friendId));
    }
    QVector<QByteArray> avatars;
    QStringList oldAvatarPaths;
    avatars.reserve(avatarOwners.size());
    for (const ToxPk& owner : avatarOwners) {
        avatars.append(loadAvatarData(owner));
        oldAvatarPaths.append(avatarPath(owner));
    }

    // apply change: without a password the profile keeps no key at all
    passkey = std::move(newpasskey);
    encrypted = passkey != nullptr;

    // apply new encryption
    onSaveToxSave();

    bool dbSuccess = false;

    // TODO: ensure the database and the tox save file use the same password
    if (database) {
        dbSuccess = database->setPassword(newPassword);
    }

    QString error{};
    if (!dbSuccess) {
        error = QStringLiteral("Couldn't change database password, it may be corrupted or use the "
                               "old password.");
    }

    for (int i = 0; i < avatarOwners.size(); ++i) {
        saveAvatar(avatarOwners.at(i), avatars.at(i));
        // An encrypted avatar is kept under another name than a plain one: the copy under the old name goes.
        if (oldAvatarPaths.at(i) != avatarPath(avatarOwners.at(i))) {
            QFile::remove(oldAvatarPaths.at(i));
        }
    }

    // The personal settings follow the profile's key, so that the next start opens them with what it is asked.
    settings.savePersonal();
    return error;
}

/**
 * @brief Retrieves the path to the database file for a given profile.
 * @param profileName Profile name.
 * @return Path to database.
 */
QString Profile::getDbPath(const QString& profileName, Paths& paths)
{
    return paths.getSettingsDirPath() + profileName + ".db";
}
