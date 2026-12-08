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

#include "src/core/core.h"
#include "src/persistence/locklevel.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/profilelocker.h"
#include "src/persistence/wallpaperphotos.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QLockFile>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

/**
 * Profile::removeFiles, behind Delete at sign-in and a profile that did not start: the files of a
 * profile go only while nothing has it open, here or in another instance. The files are made in the
 * portable folder of the test, beside its binary, under a name no profile has.
 */
class TestProfileRemove : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanup();
    void closedProfileGoes();
    void profileOpenElsewhereStays();
    void profileOpenHereStays();
    void aProfileRemovedUnopenedTakesItsPhotos();

private:
    QStringList files();
    QString lockPath() const;

    std::unique_ptr<Paths> paths;
    const QString name = QStringLiteral("khandaq-test-removed-profile");
};

void TestProfileRemove::initTestCase()
{
    paths.reset(new Paths(Paths::Portable::Portable));
    // Never the folder of a real profile: the one beside the test binary.
    QVERIFY(paths->isPortable());
    QCOMPARE(QDir(paths->getSettingsDirPath()).canonicalPath(),
             QDir(QCoreApplication::applicationDirPath()).canonicalPath());
}

QStringList TestProfileRemove::files()
{
    const QString base = paths->getSettingsDirPath() + name;
    // KHANDAQ (task 18, D6): with its password sealed under the lock, at level 2.
    return {base + QStringLiteral(".tox"), base + QStringLiteral(".ini"), Profile::getDbPath(name, *paths),
            LockLevel::pathOf(paths->getSettingsDirPath(), name)};
}

QString TestProfileRemove::lockPath() const
{
    return ProfileLocker::lockPathFromName(name, *paths);
}

void TestProfileRemove::init()
{
    for (const QString& path : files()) {
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
        QVERIFY(file.write("not a real profile") > 0);
    }
    // KHANDAQ (task 14, desktop part 2, G6): and a copy its Saved Messages kept.
    const QDir saved(Profile::savedFilesFolder(name, *paths));
    QVERIFY(QDir().mkpath(saved.path()));
    QFile copy(saved.filePath(QStringLiteral("plan.pdf")));
    QVERIFY(copy.open(QIODevice::WriteOnly));
    QVERIFY(copy.write("a saved file") > 0);
}

void TestProfileRemove::cleanup()
{
    ProfileLocker::unlock();
    for (const QString& path : files()) {
        QFile::remove(path);
    }
    QFile::remove(lockPath());
    QDir(Profile::savedFilesFolder(name, *paths)).removeRecursively();
}

void TestProfileRemove::closedProfileGoes()
{
    QVERIFY(Profile::removeFiles(name, *paths).isEmpty());
    for (const QString& path : files()) {
        QVERIFY2(!QFile::exists(path), qPrintable(path));
    }
    // KHANDAQ (G6): the copies of its Saved Messages go with it.
    QVERIFY(!QFileInfo::exists(Profile::savedFilesFolder(name, *paths)));
    // The lock held while the files went goes with them.
    QVERIFY(!QFile::exists(lockPath()));
}

void TestProfileRemove::profileOpenElsewhereStays()
{
    // Another instance holds the lock, as ProfileLocker::lock() takes it.
    QLockFile other(lockPath());
    other.setStaleLockTime(0);
    QVERIFY(other.tryLock());
    QCOMPARE(Profile::removeFiles(name, *paths), files());
    for (const QString& path : files()) {
        QVERIFY2(QFile::exists(path), qPrintable(path));
    }
    const QString kept = Profile::savedFilesFolder(name, *paths) + QStringLiteral("/plan.pdf");
    QVERIFY(QFileInfo::exists(kept));
    other.unlock();
}

void TestProfileRemove::profileOpenHereStays()
{
    // Open in this instance: its lock is ours, and its files still stay.
    QVERIFY(ProfileLocker::lock(name, *paths));
    QCOMPARE(Profile::removeFiles(name, *paths), files());
    for (const QString& path : files()) {
        QVERIFY2(QFile::exists(path), qPrintable(path));
    }
    QVERIFY(ProfileLocker::hasLock());
    QCOMPARE(ProfileLocker::getCurLockName(), name);
}

/**
 * KHANDAQ (task 16, stage 3, part 3): the folder of its photos goes too, found by the owner file beside it; its key
 * may be inside an encrypted file whose password is forgotten ("Forgot password", then Delete). The folder lies in
 * a temporary folder of the test's own.
 */
void TestProfileRemove::aProfileRemovedUnopenedTakesItsPhotos()
{
    QTemporaryDir local;
    QVERIFY(local.isValid());
    const QString photosRoot = local.filePath(QStringLiteral("wallpapers"));
    // The file of an encrypted save starts with its magic: nothing of its key can be read.
    QFile save(paths->getSettingsDirPath() + name + Core::TOX_EXT);
    QVERIFY(save.open(QIODevice::WriteOnly));
    QVERIFY(save.write(QByteArrayLiteral("toxEsave") + QByteArray(80, '\x11')) > 0);
    save.close();
    const QString folder = WallpaperPhotos::folderOf(photosRoot, QStringLiteral("C0FFEE").repeated(10) + QStringLiteral("C0FE"));
    WallpaperPhotos photos;
    photos.open(folder, name + Core::TOX_EXT);
    QVERIFY(photos.store(QStringLiteral("0123456789abcdef"), QByteArray(100, 'x'), nullptr));
    photos.close();
    const QString other = WallpaperPhotos::folderOf(photosRoot, QStringLiteral("B").repeated(64));
    photos.open(other, QStringLiteral("another.tox"));
    QVERIFY(photos.store(QStringLiteral("fedcba9876543210"), QByteArray(100, 'y'), nullptr));
    photos.close();
    QVERIFY(Profile::removeFiles(name, *paths, photosRoot).isEmpty());
    QVERIFY(!QFileInfo::exists(folder));
    QVERIFY(!QFileInfo::exists(WallpaperPhotos::ownerOf(folder)));
    QVERIFY(QFileInfo::exists(QDir(other).filePath(QStringLiteral("fedcba9876543210.jpg"))));
    WallpaperPhotos::removeFolder(other);
}

QTEST_GUILESS_MAIN(TestProfileRemove)

#include "profileremove_test.moc"
