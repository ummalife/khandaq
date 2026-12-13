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

#include "src/appmanager.h"
#include "src/core/core.h"
#include "src/core/toxencrypt.h"
#include "src/model/air/airnotifylevel.h"
#include "src/model/air/airstart.h"
#include "src/persistence/credentialstore.h"
#include "src/persistence/lockerase.h"
#include "src/persistence/locksession.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/lockvault.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/persistence/spacefiles.h"
#include "src/persistence/spaceprofile.h"
#include "src/persistence/spaces.h"
#include "src/video/camerasource.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QBuffer>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QImage>
#include <QSettings>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTemporaryFile>
#include <QtTest/QtTest>

#include <cstdio>
#include <functional>
#include <memory>

#ifdef Q_OS_WIN
#include <io.h>
#else
#include <unistd.h>
#endif

/**
 * KHANDAQ (task 18, D7; docs/DESIGN-spaces.md 3.1, 3.3, 5.4, 9.11): the second space's profile in spaces/<id>/ of the
 * settings folder: its names and folders, its key.bin, its files all in its folder and none listed, never the current
 * profile nor in the credential store, its settings of its own from the start, and a log that takes no line while it
 * is live.
 */
namespace {
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&, bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

const QString mainPin = QStringLiteral("482915");
const QString spacePin = QStringLiteral("915372");

LockVault::SecretKey keyOf(char fill)
{
    return LockVault::SecretKey::fromBytes(QByteArray(LockVault::keySize, fill));
}

QByteArray idOf(char fill)
{
    return QByteArray(Spaces::idSize, fill);
}

/** Every file under folder, relative to it, sorted. */
QStringList filesUnder(const QString& folder)
{
    QStringList found;
    QDirIterator it(folder, QDir::Files | QDir::Hidden | QDir::System, QDirIterator::Subdirectories);
    const QDir base(folder);
    while (it.hasNext()) {
        found.append(base.relativeFilePath(it.next()));
    }
    found.sort();
    return found;
}

QByteArray fileBytes(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

/** What stderr took while run ran: the app's log handler writes every line there first. */
QByteArray stderrOf(const std::function<void()>& run)
{
    QTemporaryFile capture;
    if (!capture.open()) {
        return QByteArray("capture failed");
    }
    std::fflush(stderr);
#ifdef Q_OS_WIN
    const int saved = _dup(_fileno(stderr));
    _dup2(static_cast<int>(capture.handle()), _fileno(stderr));
#else
    const int saved = dup(fileno(stderr));
    dup2(static_cast<int>(capture.handle()), fileno(stderr));
#endif
    run();
    std::fflush(stderr);
#ifdef Q_OS_WIN
    _dup2(saved, _fileno(stderr));
    _close(saved);
#else
    dup2(saved, fileno(stderr));
    close(saved);
#endif
    capture.seek(0);
    return capture.readAll();
}

/**
 * KHANDAQ (13.12.2026): the vault in folder opened with typed, as the session opens it: a vault
 * of Windows is bound to the pepper beside it (LockSession reads it), and an unlock without it
 * opens nothing there.
 */
bool unlockIn(const QString& folder, const QString& typed, LockVault::Opened& opened)
{
    QFile file(QDir(folder).filePath(LockSession::vaultFile));
    if (!file.open(QIODevice::ReadOnly)) {
        return false;
    }
    const QByteArray vault = file.readAll();
    QByteArray pepper;
    LockVault::Header header;
    if (LockVault::readHeader(vault, header) && header.binding == LockVault::Binding::Windows
        && !LockVault::windowsPepper(QDir(folder).filePath(LockSession::pepperFile), pepper)) {
        return false;
    }
    return LockVault::unlock(vault, typed, opened, pepper);
}
} // namespace

class TestSpaces : public QObject
{
    Q_OBJECT
public:
    explicit TestSpaces(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void namesOfASpace();
    void foldersOfASpace();
    void theSecretOpensOnlyWithItsKeyAndId();
    void aKeyFileIsNotReadPastItsCap();
    void removeAllKeepsTheOneGiven();
    void theSwitchIsOffUnlessTurnedOn();
    void aSpaceProfileLivesInItsFolder();
    void aSpaceIsNeitherListedNorCurrent();
    void aSpaceStartsAtOffWithScreenshotsBlocked();
    void aSpaceNeverReadsTheGlobalSettings();
    void aSpaceIsNeverInTheCredentialStore();
    void theGlobalSettingsStayWhileASpaceIsLive();
    void theLogTakesNoLineWhileASpaceIsLive();
    void aSpaceOpensWithItsSlotAndANewIdOfItsOwn();
    void aSpaceThatDoesNotOpenIsNotLive();
    void closingASpaceGivesBackTheGlobalSettingsOfTheMainOne();
    void anImportedProfileBecomesTheSpacesAccount();
    void aSpaceKeepsItsFilesSealedBetweenOpenings();

private:
    Profile* makeSpace(const QByteArray& id, const QString& secret);
    /** A lock in the settings folder with mainPin, and a second space with spacePin; the slot it opens. */
    bool makeSecondSpace(LockVault::Opened& opened);
    QString settingsFolder() const;

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<CameraSource> camera;
    Profile* profile = nullptr;
};

void TestSpaces::initTestCase()
{
    // Profiles are made where the settings of the Khandaq of this computer are: only when that folder lies in the home
    // of the test, so that no real profile is ever touched.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        // KHANDAQ (13.12.2026): on Windows the settings are in the AppData of the user who runs the test (Paths: its
        // home location), which no home of a test can hold: skipped there, with its reason, rather than failed.
#ifdef Q_OS_WIN
        QSKIP("On Windows the settings are in the user's own AppData, which a home of the test cannot hold");
#endif
        QFAIL(qPrintable(QStringLiteral("The settings would not stay in the test's home: ") + folder));
    }
    QVERIFY(QDir().mkpath(folder));
    QVERIFY(LockVault::ready());
}

void TestSpaces::init()
{
    QDir(settingsFolder()).removeRecursively();
    QVERIFY(QDir().mkpath(settingsFolder()));
    settings.reset(new Settings(messages));
    camera.reset(new CameraSource(*settings));
}

void TestSpaces::cleanup()
{
    delete profile;
    profile = nullptr;
    Spaces::setLive(false);
    Spaces::setOpenFolder(QString());
    Spaces::setEnabledForTest(false);
    camera.reset();
    settings.reset();
}

QString TestSpaces::settingsFolder() const
{
    return Paths().getSettingsDirPath();
}

Profile* TestSpaces::makeSpace(const QByteArray& id, const QString& secret)
{
    if (!Spaces::writeSecret(settingsFolder(), id, keyOf('k'), secret)) {
        return nullptr;
    }
    Air::OpenFailure failure;
    return Profile::createProfile(Spaces::profileName(id), secret, *settings, nullptr, *camera, messages, &failure);
}

void TestSpaces::namesOfASpace()
{
    const QByteArray id = QByteArray::fromHex("00112233445566778899aabbccddeeff");
    QCOMPARE(Spaces::idText(id), QStringLiteral("00112233445566778899aabbccddeeff"));
    QCOMPARE(Spaces::profileName(id), QStringLiteral("spaces/00112233445566778899aabbccddeeff/space"));
    QVERIFY(Spaces::isSpaceName(Spaces::profileName(id)));
    QByteArray back;
    QVERIFY(Spaces::idOfName(Spaces::profileName(id), back));
    QCOMPARE(back, id);

    // Only that form: upper case, another length, another file, a step up, a profile of the settings folder.
    for (const QString& other : {QStringLiteral("spaces/00112233445566778899AABBCCDDEEFF/space"),
                                 QStringLiteral("spaces/00112233445566778899aabbccddeef/space"),
                                 QStringLiteral("spaces/00112233445566778899aabbccddeeff0/space"),
                                 QStringLiteral("spaces/00112233445566778899aabbccddeeff/other"),
                                 QStringLiteral("spaces/../space"), QStringLiteral("spaces/space"),
                                 QStringLiteral("space"), QStringLiteral("Amina"),
                                 QStringLiteral("x/00112233445566778899aabbccddeeff/space"), QString()}) {
        QVERIFY2(!Spaces::isSpaceName(other), qPrintable(other));
    }
    QVERIFY(Spaces::idText(QByteArray(15, 'a')).isEmpty());
    QVERIFY(Spaces::profileName(QByteArray(17, 'a')).isEmpty());
    QCOMPARE(Spaces::newId().size(), Spaces::idSize);
    QVERIFY(Spaces::newId() != Spaces::newId());
    // A secret of 32 random bytes, as base64url without padding.
    const QString secret = Spaces::newSecret();
    QCOMPARE(secret.size(), 43);
    QVERIFY(secret != Spaces::newSecret());
}

void TestSpaces::foldersOfASpace()
{
    const QByteArray id = idOf('\x5a');
    const QString folder = QStringLiteral("/tmp/k/");
    QCOMPARE(Spaces::folderOf(folder, id), QStringLiteral("/tmp/k/spaces/") + Spaces::idText(id) + QStringLiteral("/"));
    QCOMPARE(Spaces::folderOfProfile(folder, Spaces::profileName(id)), Spaces::folderOf(folder, id));
    QCOMPARE(Spaces::folderOfProfile(folder, QStringLiteral("Amina")), folder);
    QCOMPARE(Spaces::folderOfProfile(QStringLiteral("/tmp/k"), QStringLiteral("Amina")), folder);

    // ids() lists folders named as ids only.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    QVERIFY(!Spaces::present(dir.path()));
    QVERIFY(QDir().mkpath(Spaces::folderOf(dir.path(), id)));
    QVERIFY(QDir().mkpath(QDir(dir.path()).filePath(QStringLiteral("spaces/not-a-space"))));
    QCOMPARE(Spaces::ids(dir.path()), QStringList{Spaces::idText(id)});
    QVERIFY(Spaces::present(dir.path()));
}

void TestSpaces::theSecretOpensOnlyWithItsKeyAndId()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray id = idOf('\x11');
    const QString secret = QStringLiteral("a secret of the space");
    QVERIFY(Spaces::writeSecret(dir.path(), id, keyOf('k'), secret));
    const QString path = QDir(Spaces::folderOf(dir.path(), id)).filePath(Spaces::keyFile());
    QVERIFY(QFileInfo(path).isFile());
#ifndef Q_OS_WIN
    const QFileDevice::Permissions others = QFileDevice::ReadGroup | QFileDevice::ReadOther;
    QCOMPARE(QFileInfo(path).permissions() & others, QFileDevice::Permissions());
#endif
    // KHQSKEY1, the nonce, then the sealed secret: nothing of it in the clear.
    const QByteArray bytes = fileBytes(path);
    QVERIFY(bytes.startsWith("KHQSKEY1"));
    QVERIFY(!bytes.contains(secret.toUtf8()));

    QString back;
    QVERIFY(Spaces::readSecret(dir.path(), id, keyOf('k'), back));
    QCOMPARE(back, secret);
    // Another SK, or the same file under another id (the id is in the associated data), opens nothing.
    QVERIFY(!Spaces::readSecret(dir.path(), id, keyOf('j'), back));
    const QByteArray other = idOf('\x12');
    QVERIFY(QDir().mkpath(Spaces::folderOf(dir.path(), other)));
    QVERIFY(QFile::copy(path, QDir(Spaces::folderOf(dir.path(), other)).filePath(Spaces::keyFile())));
    QVERIFY(!Spaces::readSecret(dir.path(), other, keyOf('k'), back));
    // A byte changed opens nothing.
    QByteArray damaged = bytes;
    damaged[damaged.size() - 1] = static_cast<char>(damaged.at(damaged.size() - 1) ^ 1);
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Truncate));
    file.write(damaged);
    file.close();
    QVERIFY(!Spaces::readSecret(dir.path(), id, keyOf('k'), back));
    // Nothing to seal.
    QVERIFY(!Spaces::writeSecret(dir.path(), id, keyOf('k'), QString()));
    QVERIFY(!Spaces::writeSecret(dir.path(), QByteArray(3, 'x'), keyOf('k'), secret));
}

void TestSpaces::aKeyFileIsNotReadPastItsCap()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray id = idOf('\x21');
    // A long secret is not written; one sealed whole past the cap is not read, though its key would open it.
    const QString longSecret(Spaces::maxKeyFileSize, QLatin1Char('s'));
    QVERIFY(!Spaces::writeSecret(dir.path(), id, keyOf('k'), longSecret));
    QVERIFY(QDir().mkpath(Spaces::folderOf(dir.path(), id)));
    const QByteArray sealed = LockVault::sealProfileSecret(keyOf('k'), id, LockVault::randomBytes(LockVault::nonceSize),
                                                           longSecret.toUtf8());
    QVERIFY(sealed.size() > Spaces::maxKeyFileSize);
    QFile file(QDir(Spaces::folderOf(dir.path(), id)).filePath(Spaces::keyFile()));
    QVERIFY(file.open(QIODevice::WriteOnly));
    QCOMPARE(file.write(sealed), static_cast<qint64>(sealed.size()));
    file.close();
    QString back;
    QVERIFY(!Spaces::readSecret(dir.path(), id, keyOf('k'), back));
    QVERIFY(back.isEmpty());
}

void TestSpaces::removeAllKeepsTheOneGiven()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray kept = idOf('\x31');
    const QByteArray gone = idOf('\x32');
    QVERIFY(Spaces::writeSecret(dir.path(), kept, keyOf('k'), QStringLiteral("one")));
    QVERIFY(Spaces::writeSecret(dir.path(), gone, keyOf('k'), QStringLiteral("two")));
    QFile stray(QDir(dir.path()).filePath(QStringLiteral("spaces/stray")));
    QVERIFY(stray.open(QIODevice::WriteOnly));
    stray.close();
    // A file of the settings folder itself is never touched.
    QFile own(QDir(dir.path()).filePath(QStringLiteral("Amina.tox")));
    QVERIFY(own.open(QIODevice::WriteOnly));
    own.close();

    QVERIFY(Spaces::removeAll(dir.path(), kept));
    QCOMPARE(Spaces::ids(dir.path()), QStringList{Spaces::idText(kept)});
    QVERIFY(!QFileInfo::exists(stray.fileName()));
    QVERIFY(QFileInfo::exists(own.fileName()));
    QVERIFY(Spaces::removeAll(dir.path()));
    QVERIFY(!Spaces::present(dir.path()));
    QVERIFY(QFileInfo::exists(own.fileName()));
    QVERIFY(Spaces::removeAll(QDir(dir.path()).filePath(QStringLiteral("none"))));
}

void TestSpaces::theSwitchIsOffUnlessTurnedOn()
{
    // The test build is configured as the release is: the second space off.
    QVERIFY(!Spaces::enabled());
    Spaces::setEnabledForTest(true);
    QVERIFY(Spaces::enabled());
    Spaces::setEnabledForTest(false);
    QVERIFY(!Spaces::enabled());
}

void TestSpaces::aSpaceProfileLivesInItsFolder()
{
    const QStringList before = filesUnder(settingsFolder());
    const QByteArray id = Spaces::newId();
    const QString secret = Spaces::newSecret();
    profile = makeSpace(id, secret);
    QVERIFY(profile);
    QCOMPARE(profile->getName(), Spaces::profileName(id));
    QVERIFY(profile->isEncrypted());
    // The photos of its chat backgrounds, too, in its folder, not with every profile's under the app's data.
    QVERIFY2(settings->getWallpaperPhotoFolder().startsWith(Spaces::folderOf(settingsFolder(), id)),
             qPrintable(settings->getWallpaperPhotoFolder()));
    // An avatar of its own, and one of a contact.
    QImage image(8, 8, QImage::Format_RGB32);
    image.fill(Qt::darkGreen);
    QByteArray png;
    QBuffer buffer(&png);
    QVERIFY(buffer.open(QIODevice::WriteOnly));
    QVERIFY(image.save(&buffer, "PNG"));
    profile->setAvatar(png);
    settings->savePersonal();
    settings->sync();
    delete profile;
    profile = nullptr;
    settings->sync();

    // Everything it wrote is in its folder; the settings folder itself has what it had, with the global settings and
    // the list of bootstrap nodes that ships with the app, the same whoever writes it.
    const QString inSpace = QStringLiteral("spaces/") + Spaces::idText(id) + QLatin1Char('/');
    const QStringList device{QStringLiteral("khandaq.ini"), QStringLiteral("bootstrapNodes.example.json")};
    QStringList outside;
    for (const QString& file : filesUnder(settingsFolder())) {
        if (!file.startsWith(inSpace) && !before.contains(file) && !device.contains(file)) {
            outside.append(file);
        }
    }
    QVERIFY2(outside.isEmpty(), qPrintable(outside.join(QLatin1Char(' '))));
    const QStringList own = filesUnder(Spaces::folderOf(settingsFolder(), id));
    for (const QString& file : {QStringLiteral("key.bin"), QStringLiteral("space.tox"), QStringLiteral("space.ini"),
                                QStringLiteral("space.db")}) {
        QVERIFY2(own.contains(file), qPrintable(own.join(QLatin1Char(' '))));
    }
    bool avatar = false;
    for (const QString& file : own) {
        avatar = avatar || file.startsWith(QStringLiteral("avatars/"));
    }
    QVERIFY2(avatar, qPrintable(own.join(QLatin1Char(' '))));
    QVERIFY(!QFileInfo::exists(QDir(settingsFolder()).filePath(QStringLiteral("avatars"))));
    // Its settings, save and avatar are encrypted.
    const QString folder = Spaces::folderOf(settingsFolder(), id);
    QVERIFY(ToxEncrypt::isEncrypted(fileBytes(folder + QStringLiteral("space.tox"))));
    QVERIFY(ToxEncrypt::isEncrypted(fileBytes(folder + QStringLiteral("space.ini"))));
    for (const QString& file : own) {
        if (file.startsWith(QStringLiteral("avatars/"))) {
            QVERIFY(ToxEncrypt::isEncrypted(fileBytes(folder + file)));
        }
    }

    // It opens again with its secret, with its avatar.
    Air::OpenFailure failure;
    profile = Profile::loadProfile(Spaces::profileName(id), secret, *settings, nullptr, *camera, messages, &failure);
    QVERIFY(profile);
    QCOMPARE(profile->loadAvatarData(profile->getCore().getSelfPublicKey()), png);
}

void TestSpaces::aSpaceIsNeitherListedNorCurrent()
{
    // A main profile first: the current one.
    Air::OpenFailure failure;
    profile =
        Profile::createProfile(QStringLiteral("Amina"), QString(), *settings, nullptr, *camera, messages, &failure);
    QVERIFY(profile);
    delete profile;
    profile = nullptr;
    settings->sync();
    QCOMPARE(settings->getCurrentProfile(), QStringLiteral("Amina"));
    const QByteArray globalBefore = fileBytes(QDir(settingsFolder()).filePath(QStringLiteral("khandaq.ini")));
    QVERIFY(!globalBefore.isEmpty());

    const QByteArray id = Spaces::newId();
    profile = makeSpace(id, Spaces::newSecret());
    QVERIFY(profile);
    settings->sync();
    // Not the current profile, not listed, not a profile to open by its name.
    QCOMPARE(settings->getCurrentProfile(), QStringLiteral("Amina"));
    QCOMPARE(Profile::getAllProfileNames(*settings), QStringList{QStringLiteral("Amina")});
    QCOMPARE(LockErase::profiles(settingsFolder()), QStringList{QStringLiteral("Amina")});
    QVERIFY(!Profile::exists(Spaces::profileName(id), settings->getPaths()));
    QVERIFY(Profile::exists(QStringLiteral("Amina"), settings->getPaths()));
    QVERIFY(!profile->rename(QStringLiteral("Other")));
    delete profile;
    profile = nullptr;
    settings->sync();
    // The global settings, which hold the current profile, are as the main profile left them.
    QCOMPARE(fileBytes(QDir(settingsFolder()).filePath(QStringLiteral("khandaq.ini"))), globalBefore);
}

void TestSpaces::aSpaceStartsAtOffWithScreenshotsBlocked()
{
    profile = makeSpace(Spaces::newId(), Spaces::newSecret());
    QVERIFY(profile);
    QCOMPARE(settings->getNotifyLevel(), Air::Notify::Level::Off);
    QVERIFY(settings->getBlockScreenshots());
    delete profile;
    profile = nullptr;
    // A profile of the settings folder keeps the defaults it had.
    Air::OpenFailure failure;
    profile =
        Profile::createProfile(QStringLiteral("Amina"), QString(), *settings, nullptr, *camera, messages, &failure);
    QVERIFY(profile);
    QVERIFY(settings->getNotifyLevel() != Air::Notify::Level::Off);
    QVERIFY(!settings->getBlockScreenshots());
}

void TestSpaces::aSpaceNeverReadsTheGlobalSettings()
{
    const QByteArray id = Spaces::newId();
    const QString secret = Spaces::newSecret();
    profile = makeSpace(id, secret);
    QVERIFY(profile);
    // No plain file of settings is made for it: its own comes encrypted with its first save.
    const QString ini = Spaces::folderOf(settingsFolder(), id) + QStringLiteral("space.ini");
    QVERIFY(!QFileInfo::exists(ini) || ToxEncrypt::isEncrypted(fileBytes(ini)));
    delete profile;
    profile = nullptr;
    settings->sync();
    QVERIFY(ToxEncrypt::isEncrypted(fileBytes(ini)));

    // Its file gone, it does not take what the global file holds, as a profile of the settings folder would.
    QVERIFY(QFile::remove(ini));
    settings->saveGlobal();
    settings->sync();
    {
        QSettings global(QDir(settingsFolder()).filePath(QStringLiteral("khandaq.ini")), QSettings::IniFormat);
        global.setValue(QStringLiteral("Privacy/lockInterval"), 1800);
        global.setValue(QStringLiteral("Notifications/notifyLevel"), static_cast<int>(Air::Notify::Level::Normal));
        global.sync();
    }
    Air::OpenFailure failure;
    profile = Profile::loadProfile(Spaces::profileName(id), secret, *settings, nullptr, *camera, messages, &failure);
    QVERIFY(profile);
    QCOMPARE(settings->getLockInterval(), 60);
    QCOMPARE(settings->getNotifyLevel(), Air::Notify::Level::Off);
}

void TestSpaces::aSpaceIsNeverInTheCredentialStore()
{
    // Refused before the system's store is reached: nothing is written, read or named there.
    const QString name = Spaces::profileName(Spaces::newId());
    QVERIFY(!CredentialStore::save(name, QStringLiteral("secret")));
    QString read = QStringLiteral("untouched");
    QVERIFY(!CredentialStore::load(name, read));
    QCOMPARE(read, QStringLiteral("untouched"));
    QVERIFY(CredentialStore::remove(name));
}

void TestSpaces::theGlobalSettingsStayWhileASpaceIsLive()
{
    const QString global = QDir(settingsFolder()).filePath(QStringLiteral("khandaq.ini"));
    settings->setLockErase(false);
    settings->saveGlobal();
    settings->sync();
    const QByteArray before = fileBytes(global);
    QVERIFY(!before.isEmpty());

    Spaces::setLive(true);
    settings->setLockErase(true);
    settings->saveGlobal();
    settings->sync();
    QCOMPARE(fileBytes(global), before);

    Spaces::setLive(false);
    settings->saveGlobal();
    settings->sync();
    QVERIFY(fileBytes(global) != before);
}

void TestSpaces::theLogTakesNoLineWhileASpaceIsLive()
{
    const QtMessageHandler previous = qInstallMessageHandler(AppManager::messageHandler());
    const QByteArray open = stderrOf([] { qWarning() << "khandaq-test-line-main"; });
    Spaces::setLive(true);
    const QByteArray quiet = stderrOf([] {
        qDebug() << "khandaq-test-line-space";
        qWarning() << "khandaq-test-line-space";
        qCritical() << "khandaq-test-line-space";
    });
    Spaces::setLive(false);
    const QByteArray after = stderrOf([] { qWarning() << "khandaq-test-line-after"; });
    qInstallMessageHandler(previous);

    QVERIFY2(open.contains("khandaq-test-line-main"), open.constData());
    QVERIFY2(quiet.isEmpty(), quiet.constData());
    QVERIFY2(after.contains("khandaq-test-line-after"), after.constData());
}

bool TestSpaces::makeSecondSpace(LockVault::Opened& opened)
{
    if (!LockSetup::make(settingsFolder(), mainPin, LockVault::Format::Six).written
        || LockSetup::makeSecond(settingsFolder(), spacePin).change != LockSetup::Change::Written) {
        return false;
    }
    return unlockIn(settingsFolder(), spacePin, opened) && opened.slot == 1;
}

void TestSpaces::aSpaceOpensWithItsSlotAndANewIdOfItsOwn()
{
    Spaces::setEnabledForTest(true);
    // The main profile, as at any start, then gone: one live space at a time.
    Air::OpenFailure failure;
    profile =
        Profile::createProfile(QStringLiteral("Amina"), QString(), *settings, nullptr, *camera, messages, &failure);
    QVERIFY(profile);
    const ToxPk mainKey = profile->getCore().getSelfPublicKey();
    delete profile;
    profile = nullptr;
    LockVault::Opened opened;
    QVERIFY(makeSecondSpace(opened));

    SpaceProfile::Failure why = SpaceProfile::Failure::Key;
    profile = SpaceProfile::open(*settings, opened.contents, *camera, messages, &why);
    QVERIFY(profile);
    QCOMPARE(why, SpaceProfile::Failure::None);
    QVERIFY(Spaces::live());
    QCOMPARE(profile->getName(), Spaces::profileName(opened.contents.spaceId));
    QVERIFY(profile->isEncrypted());
    // A Tox ID of its own, made at its first opening, and no name: none taken from the path of its folder.
    const ToxPk spaceKey = profile->getCore().getSelfPublicKey();
    QVERIFY(spaceKey != mainKey);
    QVERIFY2(profile->getCore().getUsername().isEmpty(), qPrintable(profile->getCore().getUsername()));
    QCOMPARE(settings->getCurrentProfile(), QStringLiteral("Amina"));
    delete profile;
    profile = nullptr;
    SpaceProfile::closed(*settings);
    QVERIFY(!Spaces::live());

    // Opened again, it is the same account.
    profile = SpaceProfile::open(*settings, opened.contents, *camera, messages, &why);
    QVERIFY(profile);
    QCOMPARE(profile->getCore().getSelfPublicKey(), spaceKey);
    delete profile;
    profile = nullptr;
    SpaceProfile::closed(*settings);
    QCOMPARE(Profile::getAllProfileNames(*settings), QStringList{QStringLiteral("Amina")});
}

void TestSpaces::aSpaceThatDoesNotOpenIsNotLive()
{
    Spaces::setEnabledForTest(true);
    LockVault::Opened opened;
    QVERIFY(makeSecondSpace(opened));
    // Another SK opens no key.bin.
    LockVault::SlotContents wrong;
    wrong.kind = 2;
    wrong.level = 2;
    wrong.spaceId = opened.contents.spaceId;
    wrong.sk = keyOf('w');
    SpaceProfile::Failure why = SpaceProfile::Failure::None;
    QVERIFY(!SpaceProfile::open(*settings, wrong, *camera, messages, &why));
    QCOMPARE(why, SpaceProfile::Failure::Key);
    QVERIFY(!Spaces::live());
    // Nor does the main space's kind of slot.
    LockVault::SlotContents mainKind;
    mainKind.kind = 1;
    mainKind.spaceId = opened.contents.spaceId;
    mainKind.sk = LockVault::SecretKey::fromBytes(opened.contents.sk.toByteArray());
    QVERIFY(!SpaceProfile::open(*settings, mainKind, *camera, messages, &why));
    QCOMPARE(why, SpaceProfile::Failure::Key);
    QVERIFY(!Spaces::live());
    // A save that does not open with its secret: the profile fails, and nothing is live.
    QFile save(Spaces::folderOf(settingsFolder(), opened.contents.spaceId) + QStringLiteral("space.tox"));
    QVERIFY(save.open(QIODevice::WriteOnly));
    save.write(QByteArray(200, 'x'));
    save.close();
    QVERIFY(!SpaceProfile::open(*settings, opened.contents, *camera, messages, &why));
    QCOMPARE(why, SpaceProfile::Failure::Profile);
    QVERIFY(!Spaces::live());
}

void TestSpaces::closingASpaceGivesBackTheGlobalSettingsOfTheMainOne()
{
    Spaces::setEnabledForTest(true);
    settings->setLockErase(false);
    settings->saveGlobal();
    settings->sync();
    LockVault::Opened opened;
    QVERIFY(makeSecondSpace(opened));
    profile = SpaceProfile::open(*settings, opened.contents, *camera, messages);
    QVERIFY(profile);
    // A setting of the computer changed in the second space lasts only while it is open.
    settings->setLockErase(true);
    settings->saveGlobal();
    delete profile;
    profile = nullptr;
    SpaceProfile::closed(*settings);
    QVERIFY(!settings->getLockErase());
}

void TestSpaces::anImportedProfileBecomesTheSpacesAccount()
{
    Spaces::setEnabledForTest(true);
    // A profile file with a password, made here.
    Air::OpenFailure failure;
    const QString donorPassword = QStringLiteral("donor password 1");
    profile = Profile::createProfile(QStringLiteral("Donor"), donorPassword, *settings, nullptr, *camera, messages,
                                     &failure);
    QVERIFY(profile);
    const ToxPk donorKey = profile->getCore().getSelfPublicKey();
    delete profile;
    profile = nullptr;
    QTemporaryDir outside;
    const QString file = QDir(outside.path()).filePath(QStringLiteral("Donor.tox"));
    QVERIFY(QFile::copy(QDir(settingsFolder()).filePath(QStringLiteral("Donor.tox")), file));
    const QByteArray fileBefore = fileBytes(file);

    QVERIFY(LockSetup::make(settingsFolder(), mainPin, LockVault::Format::Six).written);
    // A wrong password writes nothing.
    QCOMPARE(LockSetup::makeSecond(settingsFolder(), spacePin,
                                   [this, file](const QByteArray& id, const QString& secret) {
                                       return SpaceProfile::importSave(file, QStringLiteral("wrong"), settingsFolder(),
                                                                       id, secret);
                                   })
                 .change,
             LockSetup::Change::Failed);
    QVERIFY(!Spaces::present(settingsFolder()));
    const LockSetup::Second made =
        LockSetup::makeSecond(settingsFolder(), spacePin, [this, file, donorPassword](const QByteArray& id,
                                                                                      const QString& secret) {
            return SpaceProfile::importSave(file, donorPassword, settingsFolder(), id, secret);
        });
    QCOMPARE(made.change, LockSetup::Change::Written);
    // The file outside is as it was; the copy in the space opens only with the space's secret.
    QCOMPARE(fileBytes(file), fileBefore);
    LockVault::Opened opened;
    QVERIFY(unlockIn(settingsFolder(), spacePin, opened));
    QVERIFY(!Profile::passwordOpens(Spaces::profileName(made.id), donorPassword, settings->getPaths()));
    profile = SpaceProfile::open(*settings, opened.contents, *camera, messages);
    QVERIFY(profile);
    QCOMPARE(profile->getCore().getSelfPublicKey(), donorKey);
    delete profile;
    profile = nullptr;
    SpaceProfile::closed(*settings);
}

/**
 * KHANDAQ (task 18, D9; docs/DESIGN-spaces.md 3.1, F12): while the second space is open its media go into its plain
 * folder; when it closes they are sealed into its store and no plain copy stays; its next opening brings them back.
 */
void TestSpaces::aSpaceKeepsItsFilesSealedBetweenOpenings()
{
    Spaces::setEnabledForTest(true);
    LockVault::Opened opened;
    QVERIFY(makeSecondSpace(opened));
    const QString space = Spaces::folderOf(settingsFolder(), opened.contents.spaceId);
    const QString appData = QStringLiteral("/somewhere/of/the/app/");
    QCOMPARE(Spaces::mediaRoot(appData), appData);

    profile = SpaceProfile::open(*settings, opened.contents, *camera, messages);
    QVERIFY(profile);
    const QString open = Spaces::openFolder();
    QCOMPARE(open, SpaceFiles::openFolder(space));
    QCOMPARE(Spaces::mediaRoot(appData), open);
    QCOMPARE(Spaces::filesFolderOr(QStringLiteral("/home/amina/Downloads")), open + QStringLiteral("files"));
    // A voice note and a file that came, as the window writes them. A file that comes by itself is taken only where it
    // can be written: the folder of files is there at once.
    const QByteArray voice = QByteArrayLiteral("the voice note of the second space");
    QVERIFY(QDir().mkpath(open + QStringLiteral("voice")));
    QFile note(open + QStringLiteral("voice/voice_1.file.m4a"));
    QVERIFY(note.open(QIODevice::WriteOnly));
    note.write(voice);
    note.close();
    const QByteArray came = QByteArrayLiteral("a file that came to the second space");
    QFile file(open + QStringLiteral("files/came.txt"));
    QVERIFY(file.open(QIODevice::WriteOnly));
    file.write(came);
    file.close();
    const std::shared_ptr<const ToxEncrypt> key = profile->getSharedPasskey();
    QVERIFY(key);
    delete profile;
    profile = nullptr;
    SpaceProfile::closed(*settings, space, key);
    QVERIFY(Spaces::openFolder().isEmpty());
    QVERIFY(!Spaces::live());
    QCOMPARE(Spaces::mediaRoot(appData), appData);
    // No plain copy is left; what the store holds names nothing and says nothing in the clear.
    QVERIFY(!QFileInfo::exists(SpaceFiles::openFolder(space)));
    const QStringList sealed = filesUnder(SpaceFiles::storeFolder(space));
    QCOMPARE(sealed.size(), 3);
    for (const QString& name : sealed) {
        QVERIFY2(!name.contains(QStringLiteral("voice")) && !name.contains(QStringLiteral("came")), qPrintable(name));
        QVERIFY(!fileBytes(SpaceFiles::storeFolder(space) + name).contains(voice));
        QVERIFY(!fileBytes(SpaceFiles::storeFolder(space) + name).contains(came));
    }

    // The next opening brings it back where it was.
    profile = SpaceProfile::open(*settings, opened.contents, *camera, messages);
    QVERIFY(profile);
    QCOMPARE(fileBytes(Spaces::openFolder() + QStringLiteral("voice/voice_1.file.m4a")), voice);
    QCOMPARE(fileBytes(Spaces::openFolder() + QStringLiteral("files/came.txt")), came);
    const std::shared_ptr<const ToxEncrypt> again = profile->getSharedPasskey();
    delete profile;
    profile = nullptr;
    SpaceProfile::closed(*settings, space, again);
    QVERIFY(!QFileInfo::exists(SpaceFiles::openFolder(space)));
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The profiles and their settings go to a home of the test's own (CFFIXED_USER_HOME for the folders macOS gives).
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestSpaces test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "spaces_test.moc"
