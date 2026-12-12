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


#pragma once

#include "src/core/core.h"
#include "src/core/toxencrypt.h"

#include "src/net/avatarbroadcaster.h"

#include "src/persistence/history.h"
#include "src/persistence/wallpaperphotos.h"
#include "src/net/bootstrapnodeupdater.h"

#include <QByteArray>
#include <QObject>
#include <QPixmap>
#include <QString>
#include <QVector>
#include <memory>

class Settings;
class QCommandLineParser;
class ToxPk;
class CameraSource;
class IMessageBoxManager;
namespace Air {
struct OpenFailure;
}

class Profile : public QObject
{
    Q_OBJECT

public:
    /**
     * Opens the profile kept in name.tox. On failure it returns nullptr and, when failure is given,
     * says why as the start window tells it (E20). withoutProxy turns the proxy of the profile's
     * network settings off before toxcore starts, for a profile whose proxy did not work.
     */
    static Profile* loadProfile(const QString& name, const QString& password, Settings& settings,
                                const QCommandLineParser* parser, CameraSource& cameraSource,
                                IMessageBoxManager& messageBoxManager,
                                Air::OpenFailure* failure = nullptr, bool withoutProxy = false);
    /**
     * Makes a profile kept in name.tox, encrypted with password when there is one. selfName is the
     * name its contacts see; without it they see name. On failure it returns nullptr, leaves no
     * file of the profile behind and, when failure is given, says why.
     */
    static Profile* createProfile(const QString& name, const QString& password, Settings& settings,
                                  const QCommandLineParser* parser, CameraSource& cameraSource,
                                  IMessageBoxManager& messageBoxManager,
                                  Air::OpenFailure* failure = nullptr,
                                  const QString& selfName = QString());
    ~Profile();

    Core& getCore() const;
    QString getName() const;

    void startCore();
    bool isEncrypted() const;
    QString setPassword(const QString& newPassword);
    const ToxEncrypt* getPasskey() const;
    /** The key, for work that runs later: it lives as long as that work holds it. */
    std::shared_ptr<const ToxEncrypt> getSharedPasskey() const;

    QPixmap loadAvatar();
    QPixmap loadAvatar(const ToxPk& owner);
    QByteArray loadAvatarData(const ToxPk& owner);
    void setAvatar(QByteArray pic);
    void setFriendAvatar(const ToxPk& owner, QByteArray pic);
    QByteArray getAvatarHash(const ToxPk& owner);
    void removeSelfAvatar();
    void removeFriendAvatar(const ToxPk& owner);
    bool isHistoryEnabled();
    History* getHistory();

    QStringList remove();

    bool rename(QString newName);

    static const QStringList getAllProfileNames(Settings& settings);

    static bool exists(QString name, Paths& paths);
    static bool isEncrypted(QString name, Paths& paths);
    /**
     * KHANDAQ (task 18, X4): whether password opens the file of the profile name. The file is decrypted
     * and what came out is wiped at once; the profile is not loaded. False for a file without a password,
     * one that cannot be read and a wrong password.
     */
    static bool passwordOpens(const QString& name, const QString& password, Paths& paths);
    static QString getDbPath(const QString& profileName, Paths& paths);
    /**
     * KHANDAQ (PRF-02): the name of the file in the avatars folder that keeps the picture of owner for the profile
     * whose own key is self: the key in upper case for a profile without a password, a keyed hash of it for one with
     * (avatarPath). A restore writes the profile's own picture there before the profile opens.
     */
    static QString avatarFileName(const ToxPk& owner, const ToxPk& self, bool withPassword);
    /**
     * Deletes the files of a profile that is not open: name.tox, name.ini and name.db. Returns the
     * files that stayed; a profile open in this or another Khandaq keeps all of them.
     * KHANDAQ (task 16, stage 3, part 3): and the folder of its photos under photosRoot whose owner
     * file names it (WallpaperPhotos::removeOwnedBy); the local application data unless a test gives
     * its own.
     */
    static QStringList removeFiles(const QString& name, Paths& paths,
                                   const QString& photosRoot = WallpaperPhotos::root());
    /**
     * KHANDAQ (task 14, desktop part 2, G6): the folder of the copies of the files of Saved
     * Messages of the profile name, beside its files: it goes and is renamed with them.
     */
    static QString savedFilesFolder(const QString& name, Paths& paths);

signals:
    void selfAvatarChanged(const QPixmap& pixmap);
    // emit on any change, including default avatar. Used by those that don't care about active on default avatar.
    void friendAvatarChanged(const ToxPk& friendPk, const QPixmap& pixmap);
    // emit on a set of avatar, including identicon, used by those two care about active for default, so can't use friendAvatarChanged
    void friendAvatarSet(const ToxPk& friendPk, const QPixmap& pixmap);
    // emit on set to default, used by those that modify on active
    void friendAvatarRemoved(const ToxPk& friendPk);
    void coreChanged(Core& core);
    /** KHANDAQ (G6): the profile took newName (rename), its files and folders with it. */
    void renamed(const QString& newName);

public slots:
    void onRequestSent(const ToxPk& friendPk, const QString& message);

private slots:
    void loadDatabase(QString password, IMessageBoxManager& messageBoxManager);
    void saveAvatar(const ToxPk& owner, const QByteArray& avatar);
    void removeAvatar(const ToxPk& owner);
    void onSaveToxSave();
    // TODO(sudden6): use ToxPk instead of friendId
    void onAvatarOfferReceived(uint32_t friendId, uint32_t fileId, const QByteArray& avatarHash, uint64_t filesize);

private:
    Profile(const QString& name_, std::unique_ptr<ToxEncrypt> passkey_, Paths& paths_,
        Settings &settings_);
    static QStringList getFilesByExt(QString extension, Settings& settings);
    QString avatarPath(const ToxPk& owner, bool forceUnencrypted = false);
    QString avatarsFolder() const;
    bool saveToxSave(QByteArray data);
    /** Starts toxcore and toxav for the profile; false, with why in failure, when they did not. */
    bool initCore(const QByteArray& toxsave, Settings& s, bool isNewProfile,
                  CameraSource& cameraSource, Air::OpenFailure& failure);

private:
    std::unique_ptr<AvatarBroadcaster> avatarBroadcaster;
    std::unique_ptr<Core> core;
    std::unique_ptr<CoreAV> coreAv;
    QString name;
    /** The name a new profile gives its contacts, when it is not the name of its file. */
    QString initialUsername;
    // Shared: a save queued for the settings thread holds the key it was given (Settings::savePersonal), so a key
    // that changes meanwhile is freed only once that save is done.
    std::shared_ptr<const ToxEncrypt> passkey;
    std::shared_ptr<RawDatabase> database;
    std::shared_ptr<History> history;
    bool isRemoved;
    bool encrypted = false;
    static QStringList profiles;
    std::unique_ptr<BootstrapNodeUpdater> bootstrapNodes;
    Paths& paths;
    Settings& settings;
};
