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

#include "src/persistence/lockerase.h"
#include "src/persistence/locksession.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QSettings>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D10; docs/DESIGN-spaces.md 11, 13.3): Erase everything, in its two steps. The first takes the
 * lock after its marker and nothing else; the second, at the next start, everything the app keeps, and leaves the app
 * at its first start. A step that stops anywhere leaves no lock that opens a profile half erased, and the next start
 * finishes. Files the person keeps elsewhere stay, and so does the program of a portable copy.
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

void write(const QString& path, const QByteArray& bytes = QByteArrayLiteral("data"))
{
    QDir().mkpath(QFileInfo(path).absolutePath());
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly));
    file.write(bytes);
}

/** What a folder holds, its sub-folders' files as paths under it. */
QStringList entries(const QString& folder)
{
    QStringList found;
    QDirIterator it(folder, QDir::AllEntries | QDir::NoDotAndDotDot | QDir::Hidden | QDir::System,
                    QDirIterator::Subdirectories);
    while (it.hasNext()) {
        found.append(QDir(folder).relativeFilePath(it.next()));
    }
    found.sort();
    return found;
}
} // namespace

class TestLockErase : public QObject
{
    Q_OBJECT
public:
    explicit TestLockErase(const QString& home_)
        : home(home_)
    {
    }

private slots:
    void init();
    void cleanup();
    void theProfilesAreTheToxFilesOfTheFolder();
    void theFirstStepTakesTheLockAfterItsMarkerAndNothingElse();
    void withoutItsMarkerNothingIsTouched();
    void theSecondStepEmptiesTheAppsFoldersAndKeepsThePersonsFiles();
    void aStopAfterTheMarkerIsFinishedAtTheNextStart();
    void whatCouldNotGoKeepsTheMarker();
    void aPortableCopyKeepsItsProgramAndStaysPortable();
    void anEraseLeavesNoPhoto();
    void aPortableCopysPhotosGoFromBesideItsProfiles();
    void aFolderNotSurelyTheAppsLosesOnlyWhatTheAppMade();
    void aHomeNamedKhandaqMakesNoFolderUnderItTheApps();
    void theAppComesBackToItsFirstStart();

private:
    /** A computer with two profiles, a lock, the global settings and what the app keeps of them. */
    void fill();
    LockErase::Folders folders();

    const QString home;
    std::unique_ptr<QTemporaryDir> root;
    QString settings;
    QString data;
    QString cache;
    QString downloads;
    QStringList forgotten;
};

void TestLockErase::init()
{
    root.reset(new QTemporaryDir);
    QVERIFY(root->isValid());
    settings = root->filePath(QStringLiteral("config/khandaq"));
    data = root->filePath(QStringLiteral("share/Khandaq/Khandaq"));
    cache = root->filePath(QStringLiteral("cache/Khandaq/Khandaq"));
    downloads = root->filePath(QStringLiteral("Downloads"));
    forgotten.clear();
}

void TestLockErase::cleanup()
{
    for (const QString& folder : {settings, data, cache}) {
        QFile::setPermissions(QDir(folder).filePath(QStringLiteral("avatars")),
                              QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
        QFile::setPermissions(folder, QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
    }
    root.reset();
}

LockErase::Folders TestLockErase::folders()
{
    LockErase::Folders made;
    made.settings = settings;
    made.appData = data;
    made.appCache = cache;
    // Kept off the system's credential store: the names it would remove are written down.
    made.forgetCredential = [this](const QString& name) { forgotten.append(name); };
    return made;
}

void TestLockErase::fill()
{
    const QDir config(settings);
    for (const QString& name : {QStringLiteral("Amina"), QStringLiteral("work")}) {
        write(config.filePath(name + QStringLiteral(".tox")));
        write(config.filePath(name + QStringLiteral(".db")));
        write(config.filePath(name + QStringLiteral(".ini")));
        write(config.filePath(name + QStringLiteral(".saved/note.txt")));
    }
    write(config.filePath(QStringLiteral("khandaq.ini")), "[General]\ncurrentProfile=Amina\n");
    write(config.filePath(QStringLiteral("avatars/ABC.png")));
    write(config.filePath(QStringLiteral("bootstrapNodes.json")));
    write(config.filePath(QStringLiteral("pending-link.json")));
    write(config.filePath(QStringLiteral("spaces/0123/key.bin")));
    // KHANDAQ (task 18, D6): a profile at level 2, its password sealed under the lock.
    write(config.filePath(QStringLiteral("Amina.lockkey")));
    for (const QString& name : {QStringLiteral("lock.vault"), QStringLiteral("lock.pepper"),
                                QStringLiteral("lock.state"), QStringLiteral("lock.state-key")}) {
        write(config.filePath(name));
    }
    write(QDir(data).filePath(QStringLiteral("voice/note.opus")));
    write(QDir(data).filePath(QStringLiteral("images/paste.png")));
    write(QDir(cache).filePath(QStringLiteral("khandaq.log")));
    write(QDir(cache).filePath(QStringLiteral("held-files/Amina/trip.pdf")));
    write(QDir(cache).filePath(QStringLiteral("update-manifest/manifest.json")));
    // The person's own, received into a folder they chose.
    write(QDir(downloads).filePath(QStringLiteral("trip.pdf")));
}

void TestLockErase::theProfilesAreTheToxFilesOfTheFolder()
{
    fill();
    QCOMPARE(LockErase::profiles(settings), (QStringList{QStringLiteral("Amina"), QStringLiteral("work")}));
    QVERIFY(LockErase::profiles(downloads).isEmpty());
}

void TestLockErase::theFirstStepTakesTheLockAfterItsMarkerAndNothingElse()
{
    fill();
    const QStringList before = entries(settings);
    QVERIFY(!LockErase::pending(settings));
    QVERIFY(LockErase::begin(folders()));
    QVERIFY(LockErase::pending(settings));
    QVERIFY(!LockSession::exists(settings));
    QStringList expected = before;
    // The lock, and the passwords sealed under it (D6).
    for (const QString& name : {QStringLiteral("lock.vault"), QStringLiteral("lock.pepper"),
                                QStringLiteral("lock.state"), QStringLiteral("lock.state-key"),
                                QStringLiteral("Amina.lockkey")}) {
        expected.removeAll(name);
    }
    expected.append(LockErase::markerFile);
    expected.sort();
    QCOMPARE(entries(settings), expected);
    QVERIFY(forgotten.contains(QStringLiteral("lock:state-key")));
    QVERIFY(forgotten.contains(QStringLiteral("lock:state-copy")));
    QVERIFY(!forgotten.contains(QStringLiteral("Amina")));
}

void TestLockErase::withoutItsMarkerNothingIsTouched()
{
#ifdef Q_OS_WIN
    QSKIP("A folder's permissions do not stop a file on Windows");
#endif
    fill();
    const QStringList before = entries(settings);
    // A folder that takes no new file: the marker cannot be written.
    QVERIFY(QFile::setPermissions(settings, QFileDevice::ReadOwner | QFileDevice::ExeOwner));
    QVERIFY(!LockErase::begin(folders()));
    QVERIFY(QFile::setPermissions(settings,
                                  QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner));
    QCOMPARE(entries(settings), before);
    QVERIFY(QFile::exists(QDir(settings).filePath(QStringLiteral("lock.vault"))));
    QVERIFY(forgotten.isEmpty());
}

void TestLockErase::theSecondStepEmptiesTheAppsFoldersAndKeepsThePersonsFiles()
{
    fill();
    write(QDir(settings).filePath(QStringLiteral("something.new")));
    QVERIFY(LockErase::begin(folders()));
    QVERIFY(LockErase::finish(folders()).isEmpty());
    QVERIFY(entries(settings).isEmpty());
    QVERIFY(entries(data).isEmpty());
    QVERIFY(entries(cache).isEmpty());
    QVERIFY(!LockErase::pending(settings));
    QCOMPARE(entries(downloads), QStringList{QStringLiteral("trip.pdf")});
    QVERIFY(forgotten.contains(QStringLiteral("Amina")));
    QVERIFY(forgotten.contains(QStringLiteral("work")));
}

void TestLockErase::aStopAfterTheMarkerIsFinishedAtTheNextStart()
{
    fill();
    // The marker is there and the lock is not gone yet: the first step stopped between the two.
    write(QDir(settings).filePath(LockErase::markerFile), "erase\n");
    QVERIFY(LockErase::pending(settings));
    QVERIFY(LockErase::finish(folders()).isEmpty());
    QVERIFY(!LockSession::exists(settings));
    QVERIFY(entries(settings).isEmpty());
    QVERIFY(!LockErase::pending(settings));
    // The lock's copies in the credential store went too, before anything of a profile.
    const int lockCopy = forgotten.indexOf(QStringLiteral("lock:state-copy"));
    const int profileKept = forgotten.indexOf(QStringLiteral("Amina"));
    QVERIFY(lockCopy >= 0);
    QVERIFY(forgotten.contains(QStringLiteral("lock:state-key")));
    QVERIFY(profileKept > lockCopy);
}

void TestLockErase::whatCouldNotGoKeepsTheMarker()
{
#ifdef Q_OS_WIN
    QSKIP("A folder's permissions do not stop a file on Windows");
#endif
    fill();
    QVERIFY(LockErase::begin(folders()));
    const QString avatars = QDir(settings).filePath(QStringLiteral("avatars"));
    QVERIFY(QFile::setPermissions(avatars, QFileDevice::ReadOwner | QFileDevice::ExeOwner));
    const QStringList left = LockErase::finish(folders());
    QVERIFY(!left.isEmpty());
    // The lock went first, and the next start tries again.
    QVERIFY(!LockSession::exists(settings));
    QVERIFY(LockErase::pending(settings));
    QVERIFY(QFile::setPermissions(avatars, QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner));
    QVERIFY(LockErase::finish(folders()).isEmpty());
    QVERIFY(!LockErase::pending(settings));
}

void TestLockErase::aPortableCopyKeepsItsProgramAndStaysPortable()
{
    // Beside the program, every folder is the program's; a folder named for the app is what it may well be in.
    const QString program = root->filePath(QStringLiteral("Programs/Khandaq"));
    settings = program;
    data = program;
    cache = program;
    fill();
    write(QDir(program).filePath(QStringLiteral("khandaq.exe")), "program");
    write(QDir(program).filePath(QStringLiteral("Qt5Core.dll")), "library");
    LockErase::Folders portable = folders();
    portable.portable = true;
    QVERIFY(LockErase::begin(portable));
    QVERIFY(LockErase::finish(portable).isEmpty());
    QCOMPARE(entries(program), (QStringList{QStringLiteral("Qt5Core.dll"), QStringLiteral("khandaq.exe"),
                                            QStringLiteral("khandaq.ini")}));
    QSettings kept(QDir(program).filePath(QStringLiteral("khandaq.ini")), QSettings::IniFormat);
    QCOMPARE(kept.allKeys(), QStringList{QStringLiteral("Advanced/makeToxPortable")});
    QVERIFY(kept.value(QStringLiteral("Advanced/makeToxPortable")).toBool());
}

/**
 * KHANDAQ (task 16, stage 3, part 3): every profile's photos go, from the local application data, which on Windows and
 * in a portable copy lies outside the settings, the data and the cache; a folder not surely the app's stays.
 */
void TestLockErase::anEraseLeavesNoPhoto()
{
    for (const bool portable : {false, true}) {
        const QString photos = root->filePath(portable ? QStringLiteral("local/Khandaq/Khandaq/wallpapers-portable")
                                                       : QStringLiteral("local/Khandaq/Khandaq/wallpapers"));
        const QString key = QStringLiteral("A1B2C3D4").repeated(8);
        write(QDir(photos).filePath(key + QStringLiteral("/0123456789abcdef.jpg")), "a photo");
        write(QDir(photos).filePath(key + QStringLiteral(".owner")), "Amina.tox\n");
        fill();
        LockErase::Folders made = folders();
        made.wallpapers = photos;
        made.portable = portable;
        QVERIFY(LockErase::begin(made));
        QVERIFY(LockErase::finish(made).isEmpty());
        QVERIFY2(!QFileInfo::exists(photos), portable ? "portable" : "installed");
    }
    // A folder no part of which is named for the app is never taken whole.
    const QString elsewhere = root->filePath(QStringLiteral("elsewhere/wallpapers"));
    write(QDir(elsewhere).filePath(QStringLiteral("keep.txt")));
    LockErase::Folders made = folders();
    made.wallpapers = elsewhere;
    QVERIFY(LockErase::begin(made));
    QVERIFY(LockErase::finish(made).isEmpty());
    QCOMPARE(entries(elsewhere), QStringList{QStringLiteral("keep.txt")});
}

/**
 * KHANDAQ (13.12.2026): a portable copy keeps its photos beside its profiles, in its data folder, which the erase takes
 * whatever the copy's folder is called; the local application data of the computer it runs on is not touched.
 */
void TestLockErase::aPortableCopysPhotosGoFromBesideItsProfiles()
{
    const QString program = root->filePath(QStringLiteral("Apps/Travel copy"));
    settings = program;
    data = program;
    cache = program;
    fill();
    write(QDir(program).filePath(QStringLiteral("khandaq.exe")), "program");
    const QString key = QStringLiteral("A1B2C3D4").repeated(8);
    const QString photos = QDir(program).filePath(QStringLiteral("wallpapers"));
    write(QDir(photos).filePath(key + QStringLiteral("/0123456789abcdef.jpg")), "a photo");
    write(QDir(photos).filePath(key + QStringLiteral(".owner")), "Amina.tox\n");
    // An installed Khandaq's photos on the same computer.
    const QString installed = root->filePath(QStringLiteral("local/Khandaq/Khandaq/wallpapers"));
    write(QDir(installed).filePath(key + QStringLiteral("/fedcba9876543210.jpg")), "its photo");
    LockErase::Folders portable = folders();
    portable.portable = true;
    portable.wallpapers = photos;
    QVERIFY(LockErase::begin(portable));
    QVERIFY(LockErase::finish(portable).isEmpty());
    QVERIFY(!QFileInfo::exists(photos));
    QCOMPARE(entries(program), (QStringList{QStringLiteral("khandaq.exe"), QStringLiteral("khandaq.ini")}));
    QCOMPARE(entries(QDir(installed).filePath(key)), QStringList{QStringLiteral("fedcba9876543210.jpg")});
    // Installed, the same folder name beside a folder not named for the app is not taken.
    write(QDir(photos).filePath(QStringLiteral("keep.txt")));
    LockErase::Folders notPortable = folders();
    notPortable.wallpapers = photos;
    QVERIFY(LockErase::begin(notPortable));
    QVERIFY(LockErase::finish(notPortable).isEmpty());
    QCOMPARE(entries(photos), QStringList{QStringLiteral("keep.txt")});
}

void TestLockErase::aFolderNotSurelyTheAppsLosesOnlyWhatTheAppMade()
{
    settings = root->filePath(QStringLiteral("odd-place"));
    data = settings;
    cache = settings;
    fill();
    write(QDir(settings).filePath(QStringLiteral("letter.txt")), "the person's");
    QVERIFY(LockErase::begin(folders()));
    QVERIFY(LockErase::finish(folders()).isEmpty());
    QCOMPARE(entries(settings), QStringList{QStringLiteral("letter.txt")});
}

/**
 * A user named khandaq, whose home is .../khandaq: the caches and data of every app sit under it. With the names of
 * the app missing, Qt's cache and data folders are ~/.cache and ~/.local/share themselves: they lose only what the app
 * made there, and the person's files stay. The settings folder below the home, named for the app, is emptied whole.
 */
void TestLockErase::aHomeNamedKhandaqMakesNoFolderUnderItTheApps()
{
    const QByteArray homeBefore = qgetenv("HOME");
    const QString userHome = root->filePath(QStringLiteral("home/khandaq"));
    QVERIFY(QDir().mkpath(userHome));
    qputenv("HOME", QFile::encodeName(userHome));
    const bool homeTaken = QDir::cleanPath(QDir::homePath()) == QDir::cleanPath(userHome);
#ifdef Q_OS_WIN
    // KHANDAQ (13.12.2026): HOME does not move the home of Windows (the user's profile): the folders of a home
    // named khandaq are those of Linux and macOS.
    if (!homeTaken) {
        qputenv("HOME", homeBefore);
        QSKIP("HOME does not move the home on Windows");
    }
#endif
    settings = QDir(userHome).filePath(QStringLiteral(".config/khandaq"));
    cache = QDir(userHome).filePath(QStringLiteral(".cache"));
    data = QDir(userHome).filePath(QStringLiteral(".local/share"));
    fill();
    write(QDir(cache).filePath(QStringLiteral("browser/cache.bin")), "another app's");
    write(QDir(data).filePath(QStringLiteral("recently-used.xbel")), "the person's");
    const bool begun = LockErase::begin(folders());
    const QStringList left = LockErase::finish(folders());
    qputenv("HOME", homeBefore);
    QVERIFY(homeTaken);
    QVERIFY(begun);
    QVERIFY(left.isEmpty());
    QVERIFY(entries(settings).isEmpty());
    QCOMPARE(entries(cache), (QStringList{QStringLiteral("browser"), QStringLiteral("browser/cache.bin")}));
    QCOMPARE(entries(data), QStringList{QStringLiteral("recently-used.xbel")});
}

void TestLockErase::theAppComesBackToItsFirstStart()
{
    // The test's home holds the folders of the Khandaq of this computer: the test runs only there.
    Paths paths;
    const QString folder = QDir::cleanPath(paths.getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The folders would not stay in the test's home");
    }
    QuietMessages messages;
    {
        Settings before(messages);
        QVERIFY(LockSetup::make(before.getPaths().getSettingsDirPath(), QStringLiteral("482915"),
                                LockVault::Format::Six)
                    .written);
        write(QDir(before.getPaths().getSettingsDirPath()).filePath(QStringLiteral("Amina.tox")));
        before.setCurrentProfile(QStringLiteral("Amina"));
        before.saveGlobal();
    }
    Settings settingsNow(messages);
    QCOMPARE(settingsNow.getCurrentProfile(), QStringLiteral("Amina"));
    LockErase::Folders here = LockErase::foldersOf(settingsNow.getPaths());
    here.forgetCredential = [this](const QString& name) { forgotten.append(name); };
    QVERIFY(LockErase::begin(here));
    QVERIFY(LockErase::finish(here).isEmpty());
    settingsNow.reloadGlobal();
    QVERIFY(settingsNow.getCurrentProfile().isEmpty());
    QVERIFY(LockErase::profiles(here.settings).isEmpty());
    QVERIFY(!LockSession::exists(here.settings));
    QVERIFY(!QFile::exists(QDir(here.settings).filePath(QStringLiteral("khandaq.ini"))));
}

int main(int argc, char* argv[])
{
    // The settings of the last test live in the home folder: the test gets a home of its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("XDG_CONFIG_HOME", QFile::encodeName(QDir(home.path()).filePath(QStringLiteral(".config"))));
        QStandardPaths::setTestModeEnabled(true);
    }
    // Settings needs a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestLockErase test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "lockerase_test.moc"
