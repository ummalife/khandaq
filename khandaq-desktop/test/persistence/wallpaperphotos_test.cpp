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

// KHANDAQ (task 16, stage 3, part 3): the folder of a profile's photos (design/DESIGN.md, "Your photo", where it lives
// and the sweep): under the local application data, named by the public key, left out of backups (the mark read back
// on macOS; the location elsewhere); a photo written through <id>.jpg.part and a rename before the document; a crash
// between the rename and the document cleaned by the next sweep; the sweep against the vectors on real files; the
// owner file beside the folder, which a profile removed unopened or renamed follows; and nothing logged with a path,
// a file name or an id.

#include "src/model/air/airphoto.h"
#include "src/persistence/paths.h"
#include "src/persistence/wallpaperphotos.h"
#include "src/platform/backupexclusion.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QUuid>
#include <QtTest/QtTest>

#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif

namespace {
const QString publicKey = QStringLiteral("a1b2c3d4").repeated(8);
const QString firstId = QStringLiteral("0123456789abcdef");
const QString secondId = QStringLiteral("fedcba9876543210");

QJsonObject documentNaming(const QString& id)
{
    QJsonObject entry{{QStringLiteral("kind"), QStringLiteral("photo")}, {QStringLiteral("photo"), id}};
    return QJsonObject{{QStringLiteral("background"), entry}};
}

QStringList namesIn(const QString& folder)
{
    return QDir(folder).entryList(QDir::AllEntries | QDir::NoDotAndDotDot | QDir::Hidden | QDir::System,
                                  QDir::Name);
}

bool writeFile(const QString& path, const QByteArray& bytes = QByteArrayLiteral("x"))
{
    QDir().mkpath(QFileInfo(path).absolutePath());
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size();
}

QString readFile(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()).trimmed() : QString();
}

/** Every message the code under test logs while one lives. */
QStringList* heard = nullptr;
QtMessageHandler before = nullptr;
void listen(QtMsgType type, const QMessageLogContext& context, const QString& message)
{
    if (heard) {
        heard->append(message);
    }
    if (before) {
        before(type, context, message);
    }
}
} // namespace

class TestWallpaperPhotos : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void theFolderIsTheLocalDataNamedByThePublicKey();
    void aPortableCopyKeepsItsPhotosBesideItsProfiles();
    void anEarlierCopysPhotosComeOverItsOwnOnly();
    void photosAnInstalledKhandaqMayUseAreCopiedNotMoved();
    void fromAnotherVolumeThePhotosAreCopiedThenRemoved();
    void aPhotoIsWrittenThroughItsPartBeforeTheDocument();
    void theFolderIsLeftOutOfBackups();
    void aCrashBetweenTheRenameAndTheDocumentIsSweptAtTheNextOpening();
    void theSweepIsTheVectorsOnRealFiles();
    void aProfileRemovedUnopenedTakesItsFolder();
    void aRenamedProfileKeepsItsFolder();
    void nothingIsLoggedWithAPathOrAnId();

private:
    std::unique_ptr<QTemporaryDir> root;
    QString folder;
};

void TestWallpaperPhotos::init()
{
    root.reset(new QTemporaryDir);
    QVERIFY(root->isValid());
    folder = WallpaperPhotos::folderOf(root->filePath(QStringLiteral("wallpapers")), publicKey);
}

void TestWallpaperPhotos::cleanup()
{
    root.reset();
}

void TestWallpaperPhotos::theFolderIsTheLocalDataNamedByThePublicKey()
{
    const QString base = QStandardPaths::writableLocation(QStandardPaths::AppLocalDataLocation);
    QCOMPARE(WallpaperPhotos::systemRoot(), QDir(base).filePath(QStringLiteral("wallpapers")));
    const Paths installed(Paths::Portable::NonPortable);
    QCOMPARE(WallpaperPhotos::root(installed), WallpaperPhotos::systemRoot());
    QCOMPARE(QFileInfo(folder).fileName(), publicKey.toUpper());
    QCOMPARE(WallpaperPhotos::ownerOf(folder), folder + QStringLiteral(".owner"));
    WallpaperPhotos photos;
    QVERIFY(photos.pathOf(firstId).isEmpty());
    photos.open(folder, QStringLiteral("Amina.tox"));
    QCOMPARE(photos.pathOf(firstId), QDir(folder).filePath(QStringLiteral("0123456789abcdef.jpg")));
    QVERIFY(photos.pathOf(QStringLiteral("../../etc")).isEmpty());
    // Opening makes no folder: the first photo does.
    QVERIFY(!QFileInfo::exists(folder));
    photos.close();
    QVERIFY(photos.folder().isEmpty());
}

void TestWallpaperPhotos::aPortableCopyKeepsItsPhotosBesideItsProfiles()
{
    // KHANDAQ (13.12.2026): beside its profiles and settings, never in the local application data.
    const Paths portable(Paths::Portable::Portable);
    const QString photos = WallpaperPhotos::root(portable);
    QCOMPARE(photos, QDir(portable.getAppDataDirPath()).filePath(QStringLiteral("wallpapers")));
    QCOMPARE(QDir::cleanPath(QFileInfo(photos).absolutePath()),
             QDir::cleanPath(QDir(portable.getSettingsDirPath()).absolutePath()));
    QVERIFY(photos != WallpaperPhotos::systemRoot());
}

void TestWallpaperPhotos::anEarlierCopysPhotosComeOverItsOwnOnly()
{
    const QString earlier = root->filePath(QStringLiteral("local/wallpapers"));
    const QString beside = root->filePath(QStringLiteral("copy/wallpapers"));
    const QString from = WallpaperPhotos::folderOf(earlier, publicKey);
    const QString otherKey = QStringLiteral("0f1e2d3c").repeated(8);
    const QString other = WallpaperPhotos::folderOf(earlier, otherKey);
    QVERIFY(writeFile(QDir(from).filePath(firstId + QStringLiteral(".jpg")), "first"));
    QVERIFY(writeFile(QDir(from).filePath(secondId + QStringLiteral(".jpg")), "second"));
    QVERIFY(writeFile(QDir(from).filePath(firstId + QStringLiteral(".jpg.part")), "half"));
    QVERIFY(writeFile(WallpaperPhotos::ownerOf(from), "Amina.tox\n"));
    // Another key of the same file name (another copy's profile) and a folder of another owner.
    QVERIFY(writeFile(QDir(other).filePath(firstId + QStringLiteral(".jpg")), "theirs"));
    QVERIFY(writeFile(WallpaperPhotos::ownerOf(other), "Amina.tox\n"));

    // Of another owner: nothing comes.
    QVERIFY(WallpaperPhotos::bringOver(earlier, beside, publicKey, QStringLiteral("Bilal.tox"), false));
    QVERIFY(!QFileInfo::exists(beside));
    // The same root: nothing to do.
    QVERIFY(WallpaperPhotos::bringOver(earlier, earlier, publicKey, QStringLiteral("Amina.tox"), false));
    QVERIFY(QFileInfo::exists(from));

    QVERIFY(WallpaperPhotos::bringOver(earlier, beside, publicKey, QStringLiteral("Amina.tox"), false));
    const QString to = WallpaperPhotos::folderOf(beside, publicKey);
    QCOMPARE(readFile(QDir(to).filePath(firstId + QStringLiteral(".jpg"))), QStringLiteral("first"));
    QCOMPARE(readFile(QDir(to).filePath(secondId + QStringLiteral(".jpg"))), QStringLiteral("second"));
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(to)), QStringLiteral("Amina.tox"));
    // Moved: nothing of it stays where it was; the other key's folder is not touched.
    QVERIFY(!QFileInfo::exists(from));
    QVERIFY(!QFileInfo::exists(WallpaperPhotos::ownerOf(from)));
    QCOMPARE(namesIn(other), QStringList{firstId + QStringLiteral(".jpg")});
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(other)), QStringLiteral("Amina.tox"));
    QCOMPARE(namesIn(beside), (QStringList{publicKey.toUpper(), publicKey.toUpper() + QStringLiteral(".owner")}));

    // A folder of the key already beside the copy: what lies in the local data again stays there.
    QVERIFY(writeFile(QDir(from).filePath(firstId + QStringLiteral(".jpg")), "again"));
    QVERIFY(writeFile(WallpaperPhotos::ownerOf(from), "Amina.tox\n"));
    QVERIFY(WallpaperPhotos::bringOver(earlier, beside, publicKey, QStringLiteral("Amina.tox"), false));
    QCOMPARE(readFile(QDir(from).filePath(firstId + QStringLiteral(".jpg"))), QStringLiteral("again"));
    QCOMPARE(readFile(QDir(to).filePath(firstId + QStringLiteral(".jpg"))), QStringLiteral("first"));
}

void TestWallpaperPhotos::photosAnInstalledKhandaqMayUseAreCopiedNotMoved()
{
    const QString earlier = root->filePath(QStringLiteral("local/wallpapers"));
    const QString beside = root->filePath(QStringLiteral("copy/wallpapers"));
    const QString from = WallpaperPhotos::folderOf(earlier, publicKey);
    QVERIFY(writeFile(QDir(from).filePath(firstId + QStringLiteral(".jpg")), "first"));
    QVERIFY(writeFile(QDir(from).filePath(secondId + QStringLiteral(".jpg.part")), "half"));
    QVERIFY(writeFile(WallpaperPhotos::ownerOf(from), "Amina.tox\n"));
    QVERIFY(WallpaperPhotos::bringOver(earlier, beside, publicKey, QStringLiteral("Amina.tox"), true));
    const QString to = WallpaperPhotos::folderOf(beside, publicKey);
    QCOMPARE(namesIn(to), QStringList{firstId + QStringLiteral(".jpg")});
    QCOMPARE(readFile(QDir(to).filePath(firstId + QStringLiteral(".jpg"))), QStringLiteral("first"));
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(to)), QStringLiteral("Amina.tox"));
    // The installed Khandaq's folder stays as it was, its owner file with it.
    QCOMPARE(namesIn(from), (QStringList{firstId + QStringLiteral(".jpg"), secondId + QStringLiteral(".jpg.part")}));
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(from)), QStringLiteral("Amina.tox"));
    // Which of the two it is: an installed profile's file of that name.
    QVERIFY(!WallpaperPhotos::installedHas(QString()));
    QVERIFY(!WallpaperPhotos::installedHas(QUuid::createUuid().toString(QUuid::WithoutBraces)
                                           + QStringLiteral(".tox")));
}

void TestWallpaperPhotos::fromAnotherVolumeThePhotosAreCopiedThenRemoved()
{
    // A portable copy on a stick: no rename holds between it and the local application data.
    const auto system = WallpaperPhotos::renameFolder;
    WallpaperPhotos::renameFolder = [](const QString&, const QString&) { return false; };
    const QString earlier = root->filePath(QStringLiteral("local/wallpapers"));
    const QString beside = root->filePath(QStringLiteral("stick/wallpapers"));
    const QString from = WallpaperPhotos::folderOf(earlier, publicKey);
    QVERIFY(writeFile(QDir(from).filePath(firstId + QStringLiteral(".jpg")), "first"));
    QVERIFY(writeFile(QDir(from).filePath(secondId + QStringLiteral(".jpg.part")), "half"));
    QVERIFY(writeFile(WallpaperPhotos::ownerOf(from), "Amina.tox\n"));
    const bool brought =
        WallpaperPhotos::bringOver(earlier, beside, publicKey, QStringLiteral("Amina.tox"), false);
    WallpaperPhotos::renameFolder = system;
    QVERIFY(brought);
    const QString to = WallpaperPhotos::folderOf(beside, publicKey);
    QCOMPARE(namesIn(to), QStringList{firstId + QStringLiteral(".jpg")});
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(to)), QStringLiteral("Amina.tox"));
    // Surely the copy's: nothing of it stays where it was.
    QVERIFY(!QFileInfo::exists(from));
    QVERIFY(!QFileInfo::exists(WallpaperPhotos::ownerOf(from)));
}

void TestWallpaperPhotos::aPhotoIsWrittenThroughItsPartBeforeTheDocument()
{
    WallpaperPhotos photos;
    photos.open(folder, QStringLiteral("Amina.tox"));
    const QByteArray bytes(4096, '\x5a');
    int documents = 0;
    bool documentAfterFile = true;
    QVERIFY(photos.store(firstId, bytes, [&] {
        // The document is written once, after the file has its name, and nothing partial is left.
        ++documents;
        documentAfterFile = documentAfterFile
                            && QFileInfo(QDir(folder).filePath(QStringLiteral("0123456789abcdef.jpg"))).size() == 4096
                            && !QFileInfo::exists(QDir(folder).filePath(QStringLiteral("0123456789abcdef.jpg.part")));
    }));
    QCOMPARE(documents, 1);
    QVERIFY(documentAfterFile);
    QVERIFY(photos.has(firstId));
    QCOMPARE(namesIn(folder), QStringList{QStringLiteral("0123456789abcdef.jpg")});
    // The owner file beside it names the profile's file, and no key.
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(folder)), QStringLiteral("Amina.tox"));
    // Nothing is written for no id, no bytes, or no profile open.
    bool called = false;
    QVERIFY(!photos.store(QStringLiteral("not-an-id"), bytes, [&] { called = true; }));
    QVERIFY(!photos.store(secondId, QByteArray(), [&] { called = true; }));
    photos.close();
    QVERIFY(!photos.store(secondId, bytes, [&] { called = true; }));
    QVERIFY(!called);
}

void TestWallpaperPhotos::theFolderIsLeftOutOfBackups()
{
    WallpaperPhotos photos;
    photos.open(folder, QStringLiteral("Amina.tox"));
    QVERIFY(photos.store(firstId, QByteArray(100, 'x'), nullptr));
    if (BackupExclusion::hasMark()) {
        // macOS: Time Machine's mark, read back from the folder.
        QVERIFY(BackupExclusion::isExcluded(folder));
    } else {
        // Windows and Linux have no mark: the folder lies under the local application data.
        QVERIFY(WallpaperPhotos::systemRoot().startsWith(
            QStandardPaths::writableLocation(QStandardPaths::AppLocalDataLocation)));
    }
}

void TestWallpaperPhotos::aCrashBetweenTheRenameAndTheDocumentIsSweptAtTheNextOpening()
{
    WallpaperPhotos photos;
    photos.open(folder, QStringLiteral("Amina.tox"));
    QVERIFY(photos.store(firstId, QByteArray(100, 'x'), nullptr));
    // The app stops after the rename, before the document named it; and a partial write of another.
    QVERIFY(photos.store(secondId, QByteArray(100, 'y'), nullptr));
    QVERIFY(writeFile(QDir(folder).filePath(QStringLiteral("00000000000000ff.jpg.part"))));
    photos.close();
    // The next opening sweeps against the document as it was written: only the first photo.
    WallpaperPhotos next;
    next.open(folder, QStringLiteral("Amina.tox"));
    next.sweep([] { return documentNaming(firstId); });
    QCOMPARE(namesIn(folder), QStringList{QStringLiteral("0123456789abcdef.jpg")});
}

void TestWallpaperPhotos::theSweepIsTheVectorsOnRealFiles()
{
    QFile file(QString::fromUtf8(KHANDAQ_THEME_VECTORS));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QJsonArray sweeps = QJsonDocument::fromJson(file.readAll())
                                  .object()
                                  .value(QStringLiteral("backgrounds"))
                                  .toObject()
                                  .value(QStringLiteral("photo"))
                                  .toObject()
                                  .value(QStringLiteral("sweeps"))
                                  .toArray();
    QVERIFY(!sweeps.isEmpty());
    int index = 0;
    for (const QJsonValue& value : sweeps) {
        const QJsonObject item = value.toObject();
        const QString at = WallpaperPhotos::folderOf(root->filePath(QStringLiteral("sweep%1").arg(index++)),
                                                     publicKey);
        QVERIFY(QDir().mkpath(at));
        QStringList names;
        for (const QJsonValue& name : item.value(QStringLiteral("names")).toArray()) {
            names.append(name.toString());
        }
        // Two spellings of a name are one file where the file system ignores case.
        QStringList made;
        for (const QString& name : names) {
            if (QFileInfo::exists(QDir(at).filePath(name))) {
                continue;
            }
            QVERIFY(writeFile(QDir(at).filePath(name)));
            made.append(name);
        }
        QStringList kept = namesIn(at);
        WallpaperPhotos photos;
        photos.open(at, QStringLiteral("Amina.tox"));
        const QJsonObject document = item.value(QStringLiteral("document")).toObject();
        photos.sweep([&document] { return document; });
        QStringList deleted;
        for (const QJsonValue& name : item.value(QStringLiteral("delete")).toArray()) {
            deleted.append(name.toString());
        }
        for (const QString& name : deleted) {
            kept.removeAll(name);
        }
        QCOMPARE(namesIn(at), kept);
    }
}

/**
 * A profile removed without being opened (from the login screen, an encrypted one whose password is forgotten among
 * them) takes the folder its owner file names; another profile's stays.
 */
void TestWallpaperPhotos::aProfileRemovedUnopenedTakesItsFolder()
{
    const QString photosRoot = root->filePath(QStringLiteral("wallpapers"));
    WallpaperPhotos amina;
    amina.open(folder, QStringLiteral("Amina.tox"));
    QVERIFY(amina.store(firstId, QByteArray(10, 'a'), nullptr));
    amina.close();
    const QString other = WallpaperPhotos::folderOf(photosRoot, QStringLiteral("b").repeated(64));
    WallpaperPhotos omar;
    omar.open(other, QStringLiteral("Omar.tox"));
    QVERIFY(omar.store(secondId, QByteArray(10, 'o'), nullptr));
    QVERIFY(WallpaperPhotos::removeOwnedBy(photosRoot, QStringLiteral("Amina.tox")).isEmpty());
    QVERIFY(!QFileInfo::exists(folder));
    QVERIFY(!QFileInfo::exists(WallpaperPhotos::ownerOf(folder)));
    QVERIFY(QFileInfo::exists(QDir(other).filePath(QStringLiteral("fedcba9876543210.jpg"))));
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(other)), QStringLiteral("Omar.tox"));
}

void TestWallpaperPhotos::aRenamedProfileKeepsItsFolder()
{
    const QString photosRoot = root->filePath(QStringLiteral("wallpapers"));
    WallpaperPhotos photos;
    photos.open(folder, QStringLiteral("Amina.tox"));
    QVERIFY(photos.store(firstId, QByteArray(10, 'a'), nullptr));
    WallpaperPhotos::renameOwner(photosRoot, QStringLiteral("Amina.tox"), QStringLiteral("Home.tox"));
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(folder)), QStringLiteral("Home.tox"));
    // Removing the old name takes nothing; the new one takes the folder.
    QVERIFY(WallpaperPhotos::removeOwnedBy(photosRoot, QStringLiteral("Amina.tox")).isEmpty());
    QVERIFY(QFileInfo::exists(folder));
    // Opening fixes an owner file gone or naming another.
    QVERIFY(QFile::remove(WallpaperPhotos::ownerOf(folder)));
    photos.open(folder, QStringLiteral("Home.tox"));
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(folder)), QStringLiteral("Home.tox"));
    photos.rename(QStringLiteral("Work.tox"));
    QCOMPARE(readFile(WallpaperPhotos::ownerOf(folder)), QStringLiteral("Work.tox"));
    QVERIFY(WallpaperPhotos::removeOwnedBy(photosRoot, QStringLiteral("Work.tox")).isEmpty());
    QVERIFY(!QFileInfo::exists(folder));
}

void TestWallpaperPhotos::nothingIsLoggedWithAPathOrAnId()
{
    QStringList messages;
    heard = &messages;
    before = qInstallMessageHandler(listen);
    {
        WallpaperPhotos photos;
        photos.store(firstId, QByteArray(10, 'x'), nullptr); // no profile open
        // A folder that cannot be made: a file stands where it should be.
        QVERIFY(writeFile(folder));
        photos.open(folder, QStringLiteral("Amina.tox"));
        photos.store(firstId, QByteArray(10, 'x'), nullptr);
        QVERIFY(QFile::remove(folder));
        // A sweep that cannot remove what it must: a folder it cannot enter.
        QVERIFY(photos.store(firstId, QByteArray(10, 'x'), nullptr));
        const QString locked = QDir(folder).filePath(QStringLiteral("held"));
        QVERIFY(writeFile(QDir(locked).filePath(QStringLiteral("inside.jpg"))));
        QFile::setPermissions(locked, QFileDevice::ReadOwner);
        photos.sweep([] { return documentNaming(firstId); });
        QFile::setPermissions(locked, QFileDevice::ReadOwner | QFileDevice::WriteOwner | QFileDevice::ExeOwner);
        WallpaperPhotos::removeFolder(folder);
    }
    qInstallMessageHandler(before);
    heard = nullptr;
    QVERIFY(!messages.isEmpty());
    for (const QString& message : messages) {
        QVERIFY2(!message.contains(root->path()) && !message.contains(publicKey, Qt::CaseInsensitive)
                     && !message.contains(firstId) && !message.contains(QStringLiteral(".jpg"))
                     && !message.contains(QStringLiteral("Amina")),
                 qPrintable(QStringLiteral("logged: ") + message.left(40)));
    }
}

int main(int argc, char* argv[])
{
    // The local application data of the test's own home: nothing of a person's is touched.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QCoreApplication app(argc, argv);
    TestWallpaperPhotos test;
    return QTest::qExec(&test, argc, argv);
}

#include "wallpaperphotos_test.moc"
