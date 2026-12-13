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

#include "src/persistence/paths.h"

#include <ctime>

#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QTemporaryDir>
#include <QtTest/QtTest>
#include <QString>
#include <QStandardPaths>

#ifndef KHANDAQ_SOURCE
#error "KHANDAQ_SOURCE names the folder of khandaq-desktop (cmake/Testing.cmake)"
#endif


class TestPaths : public QObject
{
    Q_OBJECT
private slots:
    void constructAuto();
    void constructPortable();
    void constructNonPortable();
    void aTestWithAHomeOfItsOwnKeepsTheSettingsThere();
    void noCodeOfTheAppTurnsTheTestModeOn();
#if PATHS_VERSION_TCS_COMPLIANT
    void checkPathsNonPortable();
    void checkPathsPortable();
#endif
private:
    static void verifyqToxPath(const QString& testPath, const QString& basePath, const QString& subPath);
};

namespace {
#if PATHS_VERSION_TCS_COMPLIANT
const QLatin1String globalSettingsFile{"khandaq.ini"};
const QLatin1String profileFolder{"profiles"};
const QLatin1String themeFolder{"themes"};
const QLatin1String avatarsFolder{"avatars"};
const QLatin1String transfersFolder{"transfers"};
const QLatin1String screenshotsFolder{"screenshots"};
#endif // PATHS_VERSION_TCS_COMPLIANT
const QString sep{QDir::separator()};
}

/**
 * @brief Verifies construction in auto mode
 */
void TestPaths::constructAuto()
{
    Paths paths{Paths::Portable::Auto};
    // auto detection should succeed
    // the test environment should not provide a `khandaq.ini`
    QVERIFY(paths.isPortable() == false);
}

/**
 * @brief Verifies construction in portable mode
 */
void TestPaths::constructPortable()
{
    Paths paths{Paths::Portable::Portable};
    // portable construction should succeed even though khandaq.ini doesn't exist
    QVERIFY(paths.isPortable() == true);
}

/**
 * @brief Verifies construction in non-portable mode
 */
void TestPaths::constructNonPortable()
{
    Paths paths{Paths::Portable::NonPortable};
    // Non portable should succeed
    // the test environment should not provide a `khandaq.ini`
    QVERIFY(paths.isPortable() == false);
}

/**
 * @brief Helper to verify qTox specific paths
 */
void TestPaths::verifyqToxPath(const QString& testPath, const QString& basePath, const QString& subPath)
{
    const QString expectPath = basePath % sep % subPath;
    QVERIFY(testPath == expectPath);
}

#if PATHS_VERSION_TCS_COMPLIANT
/**
 * @brief Check generated paths against expected values in non-portable mode
 */
void TestPaths::checkPathsNonPortable()
{
    Paths * paths = Paths::makePaths(Paths::Portable::NonPortable);
    QVERIFY(paths != nullptr);
    // Need non-portable environment to match our test cases
    QVERIFY(paths->isPortable() == false);

    // TODO(sudden6): write robust tests for Tox paths given by Tox Client Standard
    QString avatarDir{paths->getAvatarsDir()};
    QString toxSaveDir{paths->getToxSaveDir()};

    // avatars directory must be one level below toxsave to follow TCS
    QVERIFY(avatarDir.contains(toxSaveDir));

    const QString appData{QStandardPaths::writableLocation(QStandardPaths::AppDataLocation)};
    const QString appConfig{QStandardPaths::writableLocation(QStandardPaths::AppConfigLocation)};


    verifyqToxPath(paths->getProfilesDir(), appData, profileFolder % sep);
    verifyqToxPath(paths->getGlobalSettingsPath(), appConfig, globalSettingsFile);
    verifyqToxPath(paths->getScreenshotsDir(), appData, screenshotsFolder % sep);
    verifyqToxPath(paths->getTransfersDir(), appData, transfersFolder % sep);

    QStringList themeFolders{};
    themeFolders += QStandardPaths::locate(QStandardPaths::AppDataLocation, themeFolder,
                                           QStandardPaths::LocateDirectory);

    // look for themes beside the qTox binary with lowest priority
    const QString curPath{qApp->applicationDirPath()};
    themeFolders += curPath % sep % themeFolder % sep;

    QVERIFY(paths->getThemeDirs() == themeFolders);
}

/**
 * @brief Check generated paths against expected values in portable mode
 */
void TestPaths::checkPathsPortable()
{
    Paths * paths = Paths::makePaths(Paths::Portable::Portable);
    QVERIFY(paths != nullptr);
    // Need portable environment to match our test cases
    QVERIFY(paths->isPortable() == true);

    const QString basePath{qApp->applicationDirPath()};

    const QString avatarDir{paths->getAvatarsDir()};
    verifyqToxPath(avatarDir, basePath, profileFolder % sep % avatarsFolder % sep);

    const QString toxSaveDir{paths->getToxSaveDir()};
    verifyqToxPath(toxSaveDir, basePath, profileFolder % sep);

    // avatars directory must be one level below toxsave to follow TCS
    QVERIFY(avatarDir.contains(toxSaveDir));

    verifyqToxPath(paths->getProfilesDir(), basePath, profileFolder % sep);
    verifyqToxPath(paths->getGlobalSettingsPath(), basePath, globalSettingsFile);
    verifyqToxPath(paths->getScreenshotsDir(), basePath, screenshotsFolder % sep);
    verifyqToxPath(paths->getTransfersDir(), basePath, transfersFolder % sep);

    // look for themes beside the qTox binary with lowest priority
    const QString curPath{qApp->applicationDirPath()};
    QStringList themeFolders{curPath % sep % themeFolder % sep};

    QVERIFY(paths->getThemeDirs() == themeFolders);
}
#endif

/**
 * KHANDAQ (13.12.2026): in a test, with QStandardPaths in its test mode and a HOME of its own, the settings stand in
 * that home on every system: on Windows too, whose home location never follows HOME (Paths' homeFolder), so the
 * tests with a home of their own run there instead of skipping.
 */
void TestPaths::aTestWithAHomeOfItsOwnKeepsTheSettingsThere()
{
    QTemporaryDir home;
    QVERIFY(home.isValid());
    const QByteArray homeBefore = qgetenv("HOME");
    const bool testModeBefore = QStandardPaths::isTestModeEnabled();
    qputenv("HOME", QFile::encodeName(home.path()));
    QStandardPaths::setTestModeEnabled(true);
    const QString settings = QDir::cleanPath(Paths(Paths::Portable::NonPortable).getSettingsDirPath());
    QStandardPaths::setTestModeEnabled(testModeBefore);
    qputenv("HOME", homeBefore);
    const QString root = QDir::cleanPath(home.path());
    QVERIFY2(settings.startsWith(root + QLatin1Char('/')), qPrintable(settings + QStringLiteral(" is not in ") + root));
}

/**
 * KHANDAQ (13.12.2026): the test mode of QStandardPaths is the tests' alone. Paths takes a test's HOME on Windows only
 * in it, so a call of the app that turned it on would move the profiles of a person whose HOME is set (Git Bash).
 */
void TestPaths::noCodeOfTheAppTurnsTheTestModeOn()
{
    // KHANDAQ (13.12.2026): the sources are read where the build took them. The tests run elsewhere (a package of
    // them copied to a Windows computer) have none to read: skipped, with the reason. A folder there that is not
    // the tree of the app (empty, or the sources moved) would hide the check: it fails.
    const QDir tree(QStringLiteral(KHANDAQ_SOURCE));
    if (!tree.exists()) {
        QSKIP(qPrintable(QStringLiteral("No sources at %1, where the build took them").arg(tree.path())));
    }
    const QString marker = tree.filePath(QStringLiteral("src/persistence/paths.cpp"));
    QVERIFY2(QFileInfo::exists(marker),
             qPrintable(QStringLiteral("%1 is there but is not the tree of the app: no %2").arg(tree.path(), marker)));
    const QString source = tree.filePath(QStringLiteral("src"));
    int read = 0;
    QDirIterator files(source, {QStringLiteral("*.cpp"), QStringLiteral("*.h"), QStringLiteral("*.mm")}, QDir::Files,
                       QDirIterator::Subdirectories);
    while (files.hasNext()) {
        QFile file(files.next());
        QVERIFY2(file.open(QIODevice::ReadOnly), qPrintable(file.fileName()));
        QVERIFY2(!file.readAll().contains("setTestModeEnabled"), qPrintable(file.fileName()));
        ++read;
    }
    QVERIFY2(read > 100, qPrintable(QString::number(read)));
}

QTEST_GUILESS_MAIN(TestPaths)
#include "paths_test.moc"
