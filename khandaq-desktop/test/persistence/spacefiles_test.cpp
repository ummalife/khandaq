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

#include "src/core/toxencrypt.h"
#include "src/persistence/lockvault.h"
#include "src/persistence/spacefiles.h"
#include "src/persistence/spaces.h"

#include <QDateTime>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QFileInfo>
#include <QTemporaryDir>
#include <QtEndian>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D9; docs/DESIGN-spaces.md 3.1, F12): the files of the second space, encrypted with its profile's
 * key in chunks: sealed and opened whole, refused when a chunk is changed, moved, missing or under another key; kept
 * from open/ into store/ as they stand still, every one at the end; brought back at the next opening; and no plain copy
 * outlives a start.
 */
namespace {
QByteArray bytesOf(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

void write(const QString& path, const QByteArray& bytes)
{
    QDir().mkpath(QFileInfo(path).absolutePath());
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Truncate));
    QCOMPARE(file.write(bytes), static_cast<qint64>(bytes.size()));
}

/** Bytes no one would mistake for another file's, of a given size. */
QByteArray pattern(qint64 size, char seed)
{
    QByteArray bytes(static_cast<int>(size), '\0');
    for (int i = 0; i < bytes.size(); ++i) {
        bytes[i] = static_cast<char>((i * 131 + seed) & 0xff);
    }
    return bytes;
}

/** Every file under folder, relative to it, sorted. */
QStringList filesUnder(const QString& folder)
{
    QStringList found;
    QDirIterator it(folder, QDir::Files | QDir::Hidden, QDirIterator::Subdirectories);
    const QDir base(folder);
    while (it.hasNext()) {
        found.append(base.relativeFilePath(it.next()));
    }
    found.sort();
    return found;
}

/** The sealed chunks of a file: each one's 4-byte length and bytes, after the magic. */
QList<QByteArray> chunksOf(const QByteArray& sealed)
{
    QList<QByteArray> chunks;
    int at = 8;
    while (at + 4 <= sealed.size()) {
        const quint32 size = qFromBigEndian<quint32>(reinterpret_cast<const uchar*>(sealed.constData() + at));
        chunks.append(sealed.mid(at, 4 + static_cast<int>(size)));
        at += 4 + static_cast<int>(size);
    }
    return chunks;
}
} // namespace

class TestSpaceFiles : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void aFileOfAnySizeComesBackWhole();
    void aChangedMovedOrMissingChunkOpensNothing();
    void aChunkPastTheCapIsNotRead();
    void anotherKeyOpensNothing();
    void theStoreNamesNoFileAndHoldsNoPlainByte();
    void aFileStillBeingWrittenWaitsForTheNextPass();
    void theEndKeepsEveryFileAndADeletedOneGoes();
    void anOpeningBringsEveryFileBack();
    void aStartRemovesEveryPlainCopy();
    void theMediaOfTheLiveSpaceGoIntoItsFolder();

private:
    std::unique_ptr<ToxEncrypt> key;
    std::unique_ptr<QTemporaryDir> folder;
    QString space;
};

void TestSpaceFiles::initTestCase()
{
    QVERIFY(LockVault::ready());
    key = ToxEncrypt::makeToxEncrypt(QStringLiteral("a secret of the space"));
    QVERIFY(key);
}

void TestSpaceFiles::init()
{
    folder.reset(new QTemporaryDir);
    QVERIFY(folder->isValid());
    space = Spaces::folderOf(folder->path(), QByteArray(Spaces::idSize, '\x44'));
    QVERIFY(QDir().mkpath(space));
    Spaces::setOpenFolder(QString());
}

void TestSpaceFiles::aFileOfAnySizeComesBackWhole()
{
    const qint64 chunk = SpaceFiles::chunkSize;
    for (const qint64 size : {qint64(0), qint64(1), chunk - 1, chunk, chunk + 1, 3 * chunk + 5}) {
        const QString plain = QDir(folder->path()).filePath(QStringLiteral("plain"));
        const QString sealed = QDir(folder->path()).filePath(QStringLiteral("sealed"));
        const QString back = QDir(folder->path()).filePath(QStringLiteral("back"));
        const QByteArray bytes = pattern(size, 7);
        write(plain, bytes);
        QVERIFY(SpaceFiles::seal(*key, plain, sealed));
        // One chunk for each chunkSize of it, and one for nothing at all.
        QCOMPARE(chunksOf(bytesOf(sealed)).size(), static_cast<int>(size == 0 ? 1 : (size + chunk - 1) / chunk));
        QVERIFY(SpaceFiles::unseal(*key, sealed, back));
        QCOMPARE(bytesOf(back), bytes);
    }
}

void TestSpaceFiles::aChangedMovedOrMissingChunkOpensNothing()
{
    const QString plain = QDir(folder->path()).filePath(QStringLiteral("plain"));
    const QString sealed = QDir(folder->path()).filePath(QStringLiteral("sealed"));
    const QString back = QDir(folder->path()).filePath(QStringLiteral("back"));
    write(plain, pattern(2 * SpaceFiles::chunkSize + 10, 3));
    QVERIFY(SpaceFiles::seal(*key, plain, sealed));
    const QByteArray whole = bytesOf(sealed);
    const QList<QByteArray> chunks = chunksOf(whole);
    QCOMPARE(chunks.size(), 3);
    const QByteArray magic = whole.left(8);

    QByteArray changed = whole;
    changed[whole.size() / 2] = static_cast<char>(changed.at(whole.size() / 2) ^ 1);
    const QByteArray moved = magic + chunks.at(1) + chunks.at(0) + chunks.at(2);
    const QByteArray cut = magic + chunks.at(0) + chunks.at(1);
    const QByteArray more = whole + chunks.at(2);
    const QByteArray noMagic = QByteArrayLiteral("KHQSF999") + whole.mid(8);
    // The first chunk of another file sealed with the same key, at the same place.
    QVERIFY(SpaceFiles::seal(*key, plain, sealed));
    const QByteArray otherFile = magic + chunksOf(bytesOf(sealed)).at(0) + chunks.at(1) + chunks.at(2);
    for (const QByteArray& bad : {changed, moved, cut, more, noMagic, otherFile, QByteArray()}) {
        write(sealed, bad);
        QFile::remove(back);
        QVERIFY(!SpaceFiles::unseal(*key, sealed, back));
        // Nothing half opened is left.
        QVERIFY(!QFileInfo::exists(back));
    }
}

/** A chunk longer than any seal makes is refused before it is read, even when its key would open it. */
void TestSpaceFiles::aChunkPastTheCapIsNotRead()
{
    const QByteArray header = LockVault::randomBytes(16) + QByteArray(8, '\0') + QByteArray(1, '\1');
    const QByteArray big = key->encrypt(header + pattern(SpaceFiles::chunkSize + 1, 6));
    QVERIFY(!big.isEmpty());
    uchar length[4];
    qToBigEndian(static_cast<quint32>(big.size()), length);
    const QString sealed = QDir(folder->path()).filePath(QStringLiteral("sealed"));
    const QString back = QDir(folder->path()).filePath(QStringLiteral("back"));
    write(sealed, QByteArrayLiteral("KHQSF001") + QByteArray(reinterpret_cast<const char*>(length), 4) + big);
    QVERIFY(!SpaceFiles::unseal(*key, sealed, back));
    QVERIFY(!QFileInfo::exists(back));
    // The same chunk within the cap opens: the refusal is the cap's.
    const QByteArray small = key->encrypt(header + pattern(SpaceFiles::chunkSize, 6));
    qToBigEndian(static_cast<quint32>(small.size()), length);
    write(sealed, QByteArrayLiteral("KHQSF001") + QByteArray(reinterpret_cast<const char*>(length), 4) + small);
    QVERIFY(SpaceFiles::unseal(*key, sealed, back));
    QCOMPARE(bytesOf(back), pattern(SpaceFiles::chunkSize, 6));
}

void TestSpaceFiles::anotherKeyOpensNothing()
{
    const QString plain = QDir(folder->path()).filePath(QStringLiteral("plain"));
    const QString sealed = QDir(folder->path()).filePath(QStringLiteral("sealed"));
    write(plain, pattern(1000, 1));
    QVERIFY(SpaceFiles::seal(*key, plain, sealed));
    const std::unique_ptr<ToxEncrypt> other = ToxEncrypt::makeToxEncrypt(QStringLiteral("another secret"));
    QVERIFY(other);
    QVERIFY(!SpaceFiles::unseal(*other, sealed, QDir(folder->path()).filePath(QStringLiteral("back"))));
    SpaceFiles::Manifest manifest;
    manifest.insert(QStringLiteral("voice/a.m4a"), SpaceFiles::Entry{QString(32, QLatin1Char('a')), 3, 4});
    QVERIFY(SpaceFiles::writeManifest(*key, SpaceFiles::storeFolder(space), manifest));
    SpaceFiles::Manifest read;
    QVERIFY(SpaceFiles::readManifest(*key, SpaceFiles::storeFolder(space), read));
    QCOMPARE(read.keys(), manifest.keys());
    QVERIFY(!SpaceFiles::readManifest(*other, SpaceFiles::storeFolder(space), read));
}

void TestSpaceFiles::theStoreNamesNoFileAndHoldsNoPlainByte()
{
    const QString open = SpaceFiles::openFolder(space);
    const QByteArray secret = QByteArrayLiteral("the words of a voice note of Amina");
    write(open + QStringLiteral("voice/Amina note.m4a"), secret);
    write(open + QStringLiteral("files/contract of Bilal.pdf"), pattern(5000, 9) + secret);
    QCOMPARE(SpaceFiles::keep(*key, space, true), 2);
    const QString store = SpaceFiles::storeFolder(space);
    for (const QString& file : filesUnder(store)) {
        QVERIFY2(!file.contains(QStringLiteral("Amina")) && !file.contains(QStringLiteral("Bilal"))
                     && !file.contains(QStringLiteral("voice")) && !file.contains(QStringLiteral(".m4a")),
                 qPrintable(file));
        const QByteArray bytes = bytesOf(store + file);
        QVERIFY2(!bytes.contains(secret) && !bytes.contains("Amina") && !bytes.contains("voice/"), qPrintable(file));
#ifndef Q_OS_WIN
        QCOMPARE(QFileInfo(store + file).permissions() & (QFileDevice::ReadGroup | QFileDevice::ReadOther),
                 QFileDevice::Permissions());
#endif
    }
    QCOMPARE(filesUnder(store).size(), 3);
}

void TestSpaceFiles::aFileStillBeingWrittenWaitsForTheNextPass()
{
    const QString open = SpaceFiles::openFolder(space);
    SpaceFiles::Seen seen;
    write(open + QStringLiteral("files/growing.bin"), pattern(100, 1));
    // The first pass sees it for the first time: it waits.
    QCOMPARE(SpaceFiles::keep(*key, space, false, &seen), 0);
    // It grew meanwhile: it waits again.
    write(open + QStringLiteral("files/growing.bin"), pattern(200, 1));
    QCOMPARE(SpaceFiles::keep(*key, space, false, &seen), 0);
    // It stood still since the last pass: sealed.
    QCOMPARE(SpaceFiles::keep(*key, space, false, &seen), 1);
    // Unchanged: nothing more to do.
    QCOMPARE(SpaceFiles::keep(*key, space, false, &seen), 0);
    SpaceFiles::Manifest manifest;
    QVERIFY(SpaceFiles::readManifest(*key, SpaceFiles::storeFolder(space), manifest));
    QCOMPARE(manifest.value(QStringLiteral("files/growing.bin")).size, qint64(200));
}

void TestSpaceFiles::theEndKeepsEveryFileAndADeletedOneGoes()
{
    const QString open = SpaceFiles::openFolder(space);
    const QString store = SpaceFiles::storeFolder(space);
    write(open + QStringLiteral("images/pasted.png"), pattern(300, 2));
    write(open + QStringLiteral("voice/note.m4a"), pattern(400, 3));
    SpaceFiles::Seen seen;
    // At the end every file is kept, still or not.
    QCOMPARE(SpaceFiles::keep(*key, space, true, &seen), 2);
    QCOMPARE(SpaceFiles::keep(*key, space, true, &seen), 0);
    // Changed: sealed again under the same name; deleted: gone from the store.
    SpaceFiles::Manifest before;
    QVERIFY(SpaceFiles::readManifest(*key, store, before));
    write(open + QStringLiteral("images/pasted.png"), pattern(301, 2));
    QVERIFY(QFile::remove(open + QStringLiteral("voice/note.m4a")));
    QCOMPARE(SpaceFiles::keep(*key, space, true, &seen), 2);
    SpaceFiles::Manifest after;
    QVERIFY(SpaceFiles::readManifest(*key, store, after));
    QCOMPARE(after.keys(), QStringList{QStringLiteral("images/pasted.png")});
    QCOMPARE(after.value(QStringLiteral("images/pasted.png")).name, before.value(QStringLiteral("images/pasted.png")).name);
    QVERIFY(!QFileInfo::exists(store + before.value(QStringLiteral("voice/note.m4a")).name));
    QCOMPARE(filesUnder(store).size(), 2);
}

void TestSpaceFiles::anOpeningBringsEveryFileBack()
{
    const QString open = SpaceFiles::openFolder(space);
    const QByteArray big = pattern(2 * SpaceFiles::chunkSize + 3, 4);
    write(open + QStringLiteral("files/big.bin"), big);
    write(open + QStringLiteral("saved/a note.txt"), QByteArrayLiteral("kept"));
    write(open + QStringLiteral("wallpapers/ABCD/photo.jpg"), pattern(700, 5));
    QCOMPARE(SpaceFiles::keep(*key, space, true), 3);
    const QStringList files = filesUnder(open);
    QVERIFY(SpaceFiles::removeOpen(space));
    QVERIFY(!QFileInfo::exists(open));

    QCOMPARE(SpaceFiles::restore(*key, space), 3);
    QCOMPARE(filesUnder(open), files);
    QCOMPARE(bytesOf(open + QStringLiteral("files/big.bin")), big);
    QCOMPARE(bytesOf(open + QStringLiteral("saved/a note.txt")), QByteArrayLiteral("kept"));
    // As they were: nothing to seal again.
    QCOMPARE(SpaceFiles::keep(*key, space, true), 0);
    // A sealed file damaged since stays out; the others come.
    SpaceFiles::Manifest manifest;
    QVERIFY(SpaceFiles::readManifest(*key, SpaceFiles::storeFolder(space), manifest));
    write(SpaceFiles::storeFolder(space) + manifest.value(QStringLiteral("saved/a note.txt")).name, "damaged");
    QVERIFY(SpaceFiles::removeOpen(space));
    QCOMPARE(SpaceFiles::restore(*key, space), 2);
    QVERIFY(!QFileInfo::exists(open + QStringLiteral("saved/a note.txt")));
    // Paths that lead out of the folder are not followed.
    manifest.insert(QStringLiteral("../../escaped.bin"), manifest.value(QStringLiteral("files/big.bin")));
    QVERIFY(SpaceFiles::writeManifest(*key, SpaceFiles::storeFolder(space), manifest));
    QVERIFY(SpaceFiles::removeOpen(space));
    SpaceFiles::restore(*key, space);
    QVERIFY(!QFileInfo::exists(QDir(space).filePath(QStringLiteral("../escaped.bin"))));
    QVERIFY(!QFileInfo::exists(QDir(space).filePath(QStringLiteral("../../escaped.bin"))));
}

void TestSpaceFiles::aStartRemovesEveryPlainCopy()
{
    const QString other = Spaces::folderOf(folder->path(), QByteArray(Spaces::idSize, '\x55'));
    write(SpaceFiles::openFolder(space) + QStringLiteral("files/a.bin"), "a");
    write(SpaceFiles::openFolder(other) + QStringLiteral("voice/b.m4a"), "b");
    write(SpaceFiles::storeFolder(space) + QStringLiteral("kept"), "sealed");
    write(QDir(space).filePath(QStringLiteral("key.bin")), "key");
    SpaceFiles::removeEveryOpen(folder->path());
    QVERIFY(!QFileInfo::exists(SpaceFiles::openFolder(space)));
    QVERIFY(!QFileInfo::exists(SpaceFiles::openFolder(other)));
    QVERIFY(QFileInfo::exists(SpaceFiles::storeFolder(space) + QStringLiteral("kept")));
    QVERIFY(QFileInfo::exists(QDir(space).filePath(QStringLiteral("key.bin"))));
}

void TestSpaceFiles::theMediaOfTheLiveSpaceGoIntoItsFolder()
{
    const QString appData = QStringLiteral("/data/khandaq/");
    const QString downloads = QStringLiteral("/home/amina/Downloads");
    QCOMPARE(Spaces::mediaRoot(appData), appData);
    QCOMPARE(Spaces::filesFolderOr(downloads), downloads);
    QVERIFY(Spaces::openFolder().isEmpty());
    Spaces::setOpenFolder(SpaceFiles::openFolder(space));
    QCOMPARE(Spaces::mediaRoot(appData), SpaceFiles::openFolder(space));
    QCOMPARE(Spaces::filesFolderOr(downloads), SpaceFiles::openFolder(space) + QStringLiteral("files"));
    QCOMPARE(Spaces::filesFolderOr(QString()), SpaceFiles::openFolder(space) + QStringLiteral("files"));
    Spaces::setOpenFolder(QString());
    QCOMPARE(Spaces::mediaRoot(appData), appData);
}

QTEST_GUILESS_MAIN(TestSpaceFiles)
#include "spacefiles_test.moc"
