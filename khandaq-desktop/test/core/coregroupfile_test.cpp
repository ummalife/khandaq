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

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"
#include "src/core/core.h"
#include "src/core/khandaqlimits.h"
#include "src/model/air/airbegintail.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"

#include <QCryptographicHash>
#include <QDateTime>
#include <QFileInfo>
#include <QFuture>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QImage>
#include <QMutexLocker>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtEndian>
#include <QtTest/QtTest>

#include <tox/tox.h>

// KHANDAQ (task 14, desktop part 2): the key a file and a notice name, as the spies read it.
Q_DECLARE_METATYPE(ToxPk)

#include <chrono>

namespace {
constexpr qint64 payload = static_cast<qint64>(NGC_CHUNK_PAYLOAD_MAX);

// The clock of Core::checkGroupFileArrivals.
qint64 steadyNowMs()
{
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

// The packets of a chunked file as Android lays them out (NgcGroupFileTransfer.buildBeginPacket
// and buildChunkPacket): magic, version and packet id, the msg id, then big-endian numbers.
QByteArray ngcPacket(char packetId, const QByteArray& msgId, int size)
{
    QByteArray packet(size, '\0');
    const char head[] = {'\x66', '\x77', '\x88', '\x11', '\x34', '\x35', '\x01'};
    packet.replace(0, static_cast<int>(sizeof(head)), head, static_cast<int>(sizeof(head)));
    packet[7] = packetId;
    packet.replace(8, msgId.size(), msgId);
    return packet;
}

QByteArray beginPacket(const QByteArray& msgId, const QString& name, qint64 size)
{
    QByteArray packet = ngcPacket('\x12', msgId, static_cast<int>(NGC_FILE_BEGIN_SIZE));
    // A zero create_ts(4) at 40, then the name at 44, padded with zeros to 255 bytes.
    const QByteArray utf8 = name.toUtf8();
    packet.replace(44, utf8.size(), utf8);
    qToBigEndian(static_cast<quint64>(size), packet.data() + 299);
    qToBigEndian(static_cast<quint32>(payload), packet.data() + 307);
    qToBigEndian(static_cast<quint32>((size + payload - 1) / payload), packet.data() + 311);
    return packet;
}

QByteArray chunkPacket(const QByteArray& msgId, const QByteArray& file, int index)
{
    const QByteArray bytes =
        file.mid(static_cast<int>(index * payload), static_cast<int>(payload));
    QByteArray packet =
        ngcPacket('\x13', msgId, static_cast<int>(NGC_FILE_CHUNK_HEADER_SIZE) + bytes.size());
    qToBigEndian(static_cast<quint32>(index), packet.data() + 40);
    qToBigEndian(static_cast<quint32>(bytes.size()), packet.data() + 44);
    packet.replace(static_cast<int>(NGC_FILE_CHUNK_HEADER_SIZE), bytes.size(), bytes);
    return packet;
}

// KHANDAQ (MED-17): a file of one packet as it comes live (0x11, to the group): the msg id, a zero
// create_ts at 40, the name at 44, padded with zeros to 255 bytes, then the bytes.
QByteArray filePacket(const QByteArray& msgId, const QString& name, const QByteArray& bytes)
{
    QByteArray packet =
        ngcPacket('\x11', msgId, static_cast<int>(NGC_FILE_HEADER_SIZE) + bytes.size());
    const QByteArray utf8 = name.toUtf8();
    packet.replace(44, utf8.size(), utf8);
    packet.replace(static_cast<int>(NGC_FILE_HEADER_SIZE), bytes.size(), bytes);
    return packet;
}

// A file a member relays from the history of the group (0x03, only privately): the msg id, the
// key it names for the author, its time, a name of 25 bytes nobody reads, the file name, then the
// bytes (core.cpp, NGC_SYNC_FILE_HEADER_SIZE).
constexpr int syncHeaderSize = 6 + 1 + 1 + 32 + 32 + 4 + 25 + 255;

QByteArray syncPacket(const QByteArray& msgId, const QByteArray& author, const QString& name,
                      const QByteArray& bytes)
{
    QByteArray packet = ngcPacket('\x03', msgId, syncHeaderSize + bytes.size());
    packet.replace(40, author.size(), author);
    qToBigEndian(static_cast<quint32>(QDateTime::currentSecsSinceEpoch()), packet.data() + 72);
    const QByteArray utf8 = name.toUtf8();
    packet.replace(101, utf8.size(), utf8);
    packet.replace(syncHeaderSize, bytes.size(), bytes);
    return packet;
}

void hand(Core& core, int group, uint32_t peer, const QByteArray& packet, bool isPrivate)
{
    core.handleNgcFileTransferPacket(static_cast<uint32_t>(group), peer,
                                     reinterpret_cast<const uint8_t*>(packet.constData()),
                                     static_cast<size_t>(packet.size()), isPrivate);
}

// Where the receiver assembles a chunked file of group (core.cpp, the BEGIN of
// handleNgcFileTransferPacket); KHANDAQ (15.12.2026): named by its group too.
QString scratchPath(int group, const QByteArray& msgId)
{
    return QStandardPaths::writableLocation(QStandardPaths::AppDataLocation)
           + QStringLiteral("/ngc_files/") + QString::number(group) + QLatin1Char('-')
           + QString::fromLatin1(msgId.toHex()) + QStringLiteral(".part");
}

// KHANDAQ (task 14, desktop part 2): where its part goes once whole (Core::groupFileArrived).
QString wholePath(int group, const QByteArray& msgId)
{
    return QStandardPaths::writableLocation(QStandardPaths::AppDataLocation)
           + QStringLiteral("/ngc_files/") + QString::number(group) + QLatin1Char('-')
           + QString::fromLatin1(msgId.toHex()) + QStringLiteral(".whole");
}

// The bytes of a file handed over by its path, as the window takes them; the file goes, as there.
QByteArray takeWhole(const QList<QVariant>& args)
{
    QFile whole(args.at(3).toString());
    if (!whole.open(QIODevice::ReadOnly)) {
        return QByteArray();
    }
    const QByteArray bytes = whole.readAll();
    whole.close();
    whole.remove();
    return bytes;
}
} // namespace

// 0.2.56: what the window's thread sees of a file it sends into a group, on cores that are never
// started: a group founded here is all there is, and nothing goes out. A file of more than one
// packet is queued and its chunks are left to the loop of the node; their order and pace are
// Air::GroupFileQueue's and Air::UploadPace's (airgroupfilequeue_test). The packets of a file
// that comes are handed to the core as toxcore's callbacks would, from a member that is not there.
class TestCoreGroupFile : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanupTestCase();
    void aFileOfSeveralChunksIsQueuedForTheLoop();
    void aGroupThatIsNotConnectedRefusesTheFile();
    void aFileThatWaitsForAnotherIsRefusedOnceTheGroupIsNotConnected();
    void aFileOfOnePacketWaitsForAMember();
    void theFilesOfOursGoAsThePhonesReadThem();
    void aFileThatCannotBeReadIsRefused();
    void aChunkedFileThatComesPrivatelyArrives();
    void aChunkedFileThatComesBothWaysArrivesOnce();
    void aFileOfOneGroupNeverStandsForAFileOfAnother();
    void theTailOfAFileIsKeptForTheMemberWhoBeganIt();
    void theFilesOfTwoGroupsUnderOneMsgIdComeTogetherApart();
    void aRelayedFileThatNamesUsIsDroppedWithoutBurningItsId();
    void aRelayedFileInAGroupThatIsNotPublicIsDropped();
    void theFilesSeenGoWithTheCore();
    void aChunkedFileShowsFromItsBegin();
    void aBeginThatComesAgainChangesNothing();
    void aBeginOfAFileShownBeforeIsDroppedWithWhatCameOfIt();
    void aFileWhoseSenderStaysAwayIsGivenUpUntilItComesAgain();
    void aRequestForAFileThatIsNotOursIsDropped();
    void aFileOfOursThatIsCancelledGoesToNobody();
    void aFileSentAsAReplyKeepsItsReply();
    void aFileOfAMemberFollowsTheChoiceOfDownloads();
    void aFileOfOnePacketFollowsTheChoiceOfDownloads();
    void aFileStoppedHereKeepsNothingAndComesNoMore();
    void aFileStoppedHereIsSaidStoppedUntilATapAsksForItAgain();
    void aFileAskedForAgainIsAssembledFromWhatItsEntryKnows();
    void aFileOfV2ComesCheckedByItsHashAndNamesItsNotice();
    void nothingOver200MiBLeavesWithV2SendingOff();
    void aFileOfOursOver200MiBGoesAsV2OnceItsHashIsRead();
    void anOldClientDropsEveryPacketOfV2AndReadsTheNotice();
    void aNoticeGoesOnceForAFileAlsoAfterARestart();
    void aFileOfOursOfV2FromTheHistoryIsReadAgainForItsHash();
    void aFileOfOursOfOnePacketIsKeptForAMemberWhoAsks();
    void aPhotoOfOursCarriesItsTailAndATailOfTheirsIsKept();
    void everyPacketThatStartsAFileOfOursSaysTheTimeOfItsRow();
    void aFileOfAMemberSaysWhenItWasSentNeverAfterItCame();

private:
    ToxCorePtr makeCore();
    QString writeFile(const QString& name, qint64 size);
    /** KHANDAQ (task 14): a file of size bytes that takes no room on the disk. */
    QString sparseFile(const QString& name, qint64 size);
    /** The notice the window words, in English, as the phones send it. */
    static QString noticeWords(const QString& fileName, qint64 size);
    QByteArray fileBytes(qint64 size);

    QTemporaryDir dir;
    MockSettings settings;
    MockBootstrapListGenerator nodes;
};

ToxCorePtr TestCoreGroupFile::makeCore()
{
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    return Core::makeToxCore(QByteArray(), settings, nodes, &error);
}

QString TestCoreGroupFile::writeFile(const QString& name, qint64 size)
{
    const QString path = dir.filePath(name);
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly)) {
        return QString();
    }
    file.write(fileBytes(size));
    return path;
}

QString TestCoreGroupFile::sparseFile(const QString& name, qint64 size)
{
    const QString path = dir.filePath(name);
    QFile file(path);
    if (!file.open(QIODevice::WriteOnly) || !file.resize(size)) {
        return QString();
    }
    return path;
}

QString TestCoreGroupFile::noticeWords(const QString& fileName, qint64 size)
{
    return QStringLiteral("%1 (%2 MB): update Khandaq to get this file.")
        .arg(QStringLiteral("\u2068") + fileName + QStringLiteral("\u2069"))
        .arg(size / 1000000);
}

QByteArray TestCoreGroupFile::fileBytes(qint64 size)
{
    QByteArray bytes(static_cast<int>(size), '\0');
    for (int i = 0; i < bytes.size(); ++i) {
        bytes[i] = static_cast<char>(i % 251);
    }
    return bytes;
}

void TestCoreGroupFile::initTestCase()
{
    // KHANDAQ (task 14, desktop part 2): the spies read the key a file and a notice name.
    qRegisterMetaType<ToxPk>("ToxPk");
    QVERIFY(dir.isValid());
    // The files that come are assembled under the app's data: the tests keep theirs apart.
    QStandardPaths::setTestModeEnabled(true);
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);
}

void TestCoreGroupFile::cleanupTestCase()
{
    const QString data = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    QDir(data + QStringLiteral("/ngc_files")).removeRecursively();
    // And the folders test mode made for it, as far up as they are empty.
    QDir().rmpath(data);
}

void TestCoreGroupFile::aFileOfSeveralChunksIsQueuedForTheLoop()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const qint64 size = 3 * payload + 5;
    const QString path = writeFile(QStringLiteral("video.mp4"), size);
    QVERIFY(!path.isEmpty());
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);
    QSignalSpy sent(core.get(), &Core::groupFileSent);
    QSignalSpy failed(core.get(), &Core::groupFileSendFailed);
    QSignalSpy offered(core.get(), &Core::groupFileOffered);

    QByteArray queued;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("video.mp4"), path, QString(),
                                        &queued));

    // The window's thread queued the file; its BEGIN and its chunks wait for the loop.
    QCOMPARE(started.count(), 1);
    const QList<QVariant> args = started.takeFirst();
    QCOMPARE(args.at(0).toInt(), group);
    QCOMPARE(args.at(1).toString(), QStringLiteral("video.mp4"));
    QCOMPARE(args.at(2).toString(), path);
    QCOMPARE(args.at(3).toLongLong(), size);
    QCOMPARE(args.at(4).toByteArray().size(), 32);
    QCOMPARE(sent.count(), 0);
    QCOMPARE(failed.count(), 0);
    // KHANDAQ (inbox #44): the words sent with it wait for its BEGIN by the id it is queued as.
    QCOMPARE(queued, args.at(4).toByteArray());
    QCOMPARE(offered.count(), 0);
}

void TestCoreGroupFile::aGroupThatIsNotConnectedRefusesTheFile()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Disconnect disconnectError;
    QVERIFY(tox_group_disconnect(core->getTox(), static_cast<uint32_t>(group), &disconnectError));
    const QString path = writeFile(QStringLiteral("refused.bin"), 2 * payload);
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);
    QSignalSpy sent(core.get(), &Core::groupFileSent);

    // As before: the person is told at once that the group is not connected.
    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("refused.bin"), path));
    QCOMPARE(started.count(), 0);
    QCOMPARE(sent.count(), 0);

    // Nothing of it waits either: the next file is refused the same.
    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("refused.bin"), path));
    QCOMPARE(started.count(), 0);

    // KHANDAQ (29.11.2026): and a file of one packet, which waits only for a member of a group
    // that takes it.
    const QString note = writeFile(QStringLiteral("note.txt"), 100);
    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("note.txt"), note));
    QVERIFY(!core->sendGroupFile(group, QStringLiteral("note.txt"), note, fileBytes(100)));
    QCOMPARE(started.count(), 0);
    QCOMPARE(sent.count(), 0);
}

void TestCoreGroupFile::aFileThatWaitsForAnotherIsRefusedOnceTheGroupIsNotConnected()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QString first = writeFile(QStringLiteral("first.bin"), 2 * payload);
    const QString second = writeFile(QStringLiteral("second.bin"), 2 * payload);
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);

    // Both wait for the loop, the second for the chunks of the first.
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("first.bin"), first));
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("second.bin"), second));
    QCOMPARE(started.count(), 2);
    QVERIFY(started.at(0).at(4).toByteArray() != started.at(1).at(4).toByteArray());

    // A file chosen once the group is not connected is refused at once, though it would wait.
    Tox_Err_Group_Disconnect disconnectError;
    QVERIFY(tox_group_disconnect(core->getTox(), static_cast<uint32_t>(group), &disconnectError));
    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("second.bin"), second));
    QCOMPARE(started.count(), 2);
}

void TestCoreGroupFile::aFileOfOnePacketWaitsForAMember()
{
    // KHANDAQ (29.11.2026, owner: the files sent from the desktop did not reach the phones of a
    // group): nobody else is in a group founded here, and toxcore would take the packet for
    // nobody and say it went. A file of one packet waits for a member then, as one of more
    // packets does: chosen by its path or handed over whole by the window.
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const qint64 size = static_cast<qint64>(NGC_SINGLE_PKT_MAX_FILESIZE);
    const QString note = writeFile(QStringLiteral("note.txt"), size);
    const QString voice = writeFile(QStringLiteral("voice.m4a"), 1234);
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);
    QSignalSpy sent(core.get(), &Core::groupFileSent);
    QSignalSpy failed(core.get(), &Core::groupFileSendFailed);

    // KHANDAQ (inbox #44): the words of a Send wait for each by the id it waits as.
    QByteArray noteQueued;
    QByteArray voiceQueued;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("note.txt"), note, QString(),
                                        &noteQueued));
    QVERIFY(core->sendGroupFile(group, QStringLiteral("voice.m4a"), voice, fileBytes(1234),
                                QString(), &voiceQueued));

    QCOMPARE(sent.count(), 0);
    QCOMPARE(failed.count(), 0);
    QCOMPARE(started.count(), 2);
    QCOMPARE(started.at(0).at(0).toInt(), group);
    QCOMPARE(started.at(0).at(1).toString(), QStringLiteral("note.txt"));
    QCOMPARE(started.at(0).at(2).toString(), note);
    QCOMPARE(started.at(0).at(3).toLongLong(), size);
    QCOMPARE(started.at(0).at(4).toByteArray().size(), 32);
    QCOMPARE(started.at(1).at(1).toString(), QStringLiteral("voice.m4a"));
    QCOMPARE(started.at(1).at(2).toString(), voice);
    QCOMPARE(started.at(1).at(3).toLongLong(), qint64{1234});
    QVERIFY(started.at(1).at(4).toByteArray() != started.at(0).at(4).toByteArray());
    QCOMPARE(noteQueued, started.at(0).at(4).toByteArray());
    QCOMPARE(voiceQueued, started.at(1).at(4).toByteArray());
}

void TestCoreGroupFile::theFilesOfOursGoAsThePhonesReadThem()
{
    // KHANDAQ (29.11.2026, owner: the files sent from the desktop did not reach the phones of a
    // group): the bytes a file of ours goes as, held against the TRIfA layout that the receivers
    // of Android (NgcGroupFileTransfer) and iOS (OCTNgcGroupFileTransfer) read, built apart from
    // any client for the same files: one of one packet (0x11), and one of a BEGIN (0x12) and two
    // chunks (0x13), the last one short. Each digest is of a whole packet.
    QByteArray fileId(32, '\0');
    for (int i = 0; i < fileId.size(); ++i) {
        fileId[i] = static_cast<char>(i);
    }
    QByteArray note(16, '\0');
    for (int i = 0; i < note.size(); ++i) {
        note[i] = static_cast<char>((i * 7 + 3) % 256);
    }
    QByteArray photo(37001, '\0');
    for (int i = 0; i < photo.size(); ++i) {
        photo[i] = static_cast<char>((i * 31 + 11) % 251);
    }
    const QString notePath = dir.filePath(QStringLiteral("vector-note.bin"));
    const QString photoPath = dir.filePath(QStringLiteral("vector-photo.bin"));
    for (const auto& file : {qMakePair(notePath, note), qMakePair(photoPath, photo)}) {
        QFile out(file.first);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QCOMPARE(out.write(file.second), static_cast<qint64>(file.second.size()));
    }
    const auto digests = [](const QList<QByteArray>& packets) -> QStringList {
        QStringList hashes;
        for (const QByteArray& packet : packets) {
            hashes.append(QString::fromLatin1(
                QCryptographicHash::hash(packet, QCryptographicHash::Sha256).toHex()));
        }
        return hashes;
    };

    const QList<QByteArray> notePackets =
        Core::groupFilePackets(fileId, QStringLiteral("note.txt"), notePath);
    QCOMPARE(notePackets.size(), 1);
    QCOMPARE(notePackets.at(0).size(), static_cast<int>(NGC_FILE_HEADER_SIZE) + note.size());
    QCOMPARE(digests(notePackets),
             QStringList{QStringLiteral(
                 "c2ccbc2bd5b305716ed2913f232bb667cf8d70e3a26043d7f8da21362acb5d6e")});

    const QList<QByteArray> photoPackets =
        Core::groupFilePackets(fileId, QStringLiteral("photo.jpg"), photoPath);
    QCOMPARE(photoPackets.size(), 3);
    QCOMPARE(photoPackets.at(0).size(), static_cast<int>(NGC_FILE_BEGIN_SIZE));
    QCOMPARE(photoPackets.at(1).size(), static_cast<int>(NGC_MAX_PACKET_SIZE));
    QCOMPARE(photoPackets.at(2).size(), static_cast<int>(NGC_FILE_CHUNK_HEADER_SIZE) + 49);
    QCOMPARE(digests(photoPackets),
             (QStringList{
                 QStringLiteral("db2d20ccc472357ae6e1b489579fd3566b66a2d10faced52810aafd4de8e741c"),
                 QStringLiteral("93c9d4f05b80942220fd3b3a0fca4ab2a4a92cbd9201362cbf72d44cd0e71827"),
                 QStringLiteral("7493337e6b4636b12bc459605031d901783be7dd0a9b5e7c39fa2469ac2c32d7")}));
}

void TestCoreGroupFile::aFileThatCannotBeReadIsRefused()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);

    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("gone.bin"),
                                         dir.filePath(QStringLiteral("gone.bin"))));
    const QString empty = writeFile(QStringLiteral("empty.bin"), 0);
    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("empty.bin"), empty));
    // A group that is not there takes no file either.
    const QString path = writeFile(QStringLiteral("nowhere.bin"), 2 * payload);
    QVERIFY(!core->sendGroupFileFromPath(group + 1, QStringLiteral("nowhere.bin"), path));
    QCOMPARE(started.count(), 0);
}

void TestCoreGroupFile::aChunkedFileThatComesPrivatelyArrives()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'p');
    const QByteArray file = fileBytes(2 * payload + 1234);
    QSignalSpy received(core.get(), &Core::groupFileArrived);

    // Android sends a large file to each member alone: its BEGIN and every chunk.
    hand(*core, group, peer, beginPacket(msgId, QStringLiteral("clip.mp4"), file.size()), true);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), true);
    hand(*core, group, peer, chunkPacket(msgId, file, 1), true);
    QCOMPARE(received.count(), 0);
    hand(*core, group, peer, chunkPacket(msgId, file, 2), true);

    QCOMPARE(received.count(), 1);
    const QList<QVariant> args = received.takeFirst();
    QCOMPARE(args.at(0).toInt(), group);
    QCOMPARE(args.at(2).toString(), QStringLiteral("clip.mp4"));
    QCOMPARE(args.at(4).toLongLong(), static_cast<qint64>(file.size()));
    QCOMPARE(args.at(6).toByteArray(), msgId);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
    // KHANDAQ (task 14, desktop part 2): handed over by the file it came together in, beside where
    // its part was, never read into memory.
    QCOMPARE(args.at(3).toString(), wholePath(group, msgId));
    QCOMPARE(takeWhole(args), file);
}

/**
 * KHANDAQ (15.12.2026): a file of one group and a file of another under the same msg id each come
 * together in a part of their own: the BEGIN of the second takes nothing of what came of the first,
 * which ends whole as it was sent, and the part of the second stays as its BEGIN made it.
 */
void TestCoreGroupFile::theFilesOfTwoGroupsUnderOneMsgIdComeTogetherApart()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int first = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    const int second =
        core->createGroup(QStringLiteral("Other files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(first >= 0);
    QVERIFY(second >= 0 && second != first);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t firstPeer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(first), &selfError) + 1;
    const uint32_t secondPeer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(second), &selfError) + 1;
    const QByteArray msgId(32, 'g');
    const QByteArray file = fileBytes(2 * payload + 1234);
    const qint64 otherSize = payload + 99;
    QSignalSpy received(core.get(), &Core::groupFileArrived);

    hand(*core, first, firstPeer, beginPacket(msgId, QStringLiteral("plan.pdf"), file.size()),
         true);
    hand(*core, first, firstPeer, chunkPacket(msgId, file, 0), true);
    hand(*core, second, secondPeer, beginPacket(msgId, QStringLiteral("plan.pdf"), otherSize),
         true);
    QCOMPARE(QFileInfo(scratchPath(second, msgId)).size(), otherSize);
    hand(*core, first, firstPeer, chunkPacket(msgId, file, 1), true);
    hand(*core, first, firstPeer, chunkPacket(msgId, file, 2), true);

    QCOMPARE(received.count(), 1);
    const QList<QVariant> args = received.takeFirst();
    QCOMPARE(args.at(0).toInt(), first);
    QCOMPARE(args.at(3).toString(), wholePath(first, msgId));
    QCOMPARE(takeWhole(args), file);
    QCOMPARE(QFileInfo(scratchPath(second, msgId)).size(), otherSize);
    core->stopGroupFile(second, msgId);
    QVERIFY(!QFile::exists(scratchPath(second, msgId)));
}

/**
 * KHANDAQ (15.12.2026): what a BEGIN says of a file before its bytes (its tail) is kept for the
 * member who began it: a BEGIN under its id from another member of the group, or from a member of
 * another group, changes nothing of it; one from its member again does.
 */
void TestCoreGroupFile::theTailOfAFileIsKeptForTheMemberWhoBeganIt()
{
    Air::BeginTail::Kept::clear();
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    const int other =
        core->createGroup(QStringLiteral("Other files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QVERIFY(other >= 0 && other != group);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t self =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError);
    const uint32_t otherSelf =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(other), &selfError);
    const QByteArray videoId(32, 'v');
    const auto begin = [&videoId](const QSize& shape) {
        return beginPacket(videoId, QStringLiteral("lesson.mp4"), 3 * payload)
               + Air::BeginTail::write(Air::LargeFiles::TheirKind::Video, shape, 60000,
                                       QByteArray());
    };
    hand(*core, group, self + 1, begin(QSize(1920, 1080)), false);
    QCOMPARE(Air::BeginTail::Kept::of(videoId).shape, QSize(1920, 1080));
    hand(*core, group, self + 2, begin(QSize(640, 480)), false);
    hand(*core, other, otherSelf + 1, begin(QSize(320, 240)), false);
    QCOMPARE(Air::BeginTail::Kept::of(videoId).shape, QSize(1920, 1080));
    hand(*core, group, self + 1, begin(QSize(1280, 720)), false);
    QCOMPARE(Air::BeginTail::Kept::of(videoId).shape, QSize(1280, 720));
    Air::BeginTail::Kept::clear();
}

/**
 * KHANDAQ (15.12.2026): a file that came in one group stands for no file of another group under the
 * same msg id: each comes, once, in its own group.
 */
void TestCoreGroupFile::aFileOfOneGroupNeverStandsForAFileOfAnother()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    const int other =
        core->createGroup(QStringLiteral("Other files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QVERIFY(other >= 0 && other != group);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t self =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError);
    const uint32_t otherSelf =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(other), &selfError);
    core->setGroupFileRule(Air::AttachmentMode::Small, Air::smallAttachmentDefault);
    QSignalSpy received(core.get(), &Core::groupFileReceived);
    const QByteArray msgId(32, 's');
    hand(*core, other, otherSelf + 1, filePacket(msgId, QStringLiteral("a.txt"), fileBytes(10)),
         false);
    hand(*core, group, self + 1, filePacket(msgId, QStringLiteral("b.txt"), fileBytes(20)), false);
    hand(*core, group, self + 1, filePacket(msgId, QStringLiteral("b.txt"), fileBytes(20)), false);
    QCOMPARE(received.count(), 2);
    QCOMPARE(received.at(0).at(0).toInt(), other);
    QCOMPARE(received.at(1).at(0).toInt(), group);
    QCOMPARE(received.at(1).at(3).toByteArray(), fileBytes(20));
}

void TestCoreGroupFile::aChunkedFileThatComesBothWaysArrivesOnce()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'q');
    const QByteArray file = fileBytes(2 * payload + 77);
    const QByteArray begin = beginPacket(msgId, QStringLiteral("photo.jpg"), file.size());
    QSignalSpy received(core.get(), &Core::groupFileArrived);

    // Both copies of the BEGIN open one assembly, and both copies of a chunk fill one place.
    hand(*core, group, peer, begin, false);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), true);
    hand(*core, group, peer, begin, true);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), false);
    hand(*core, group, peer, chunkPacket(msgId, file, 2), false);
    QCOMPARE(received.count(), 0);
    hand(*core, group, peer, chunkPacket(msgId, file, 1), true);
    QCOMPARE(received.count(), 1);
    QCOMPARE(takeWhole(received.at(0)), file);

    // The copies that come after it change nothing, and a late BEGIN opens no assembly again.
    hand(*core, group, peer, chunkPacket(msgId, file, 2), true);
    hand(*core, group, peer, chunkPacket(msgId, file, 1), false);
    hand(*core, group, peer, begin, true);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
    for (int chunk = 0; chunk < 3; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), true);
    }
    QCOMPARE(received.count(), 1);
}

void TestCoreGroupFile::aRelayedFileThatNamesUsIsDroppedWithoutBurningItsId()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'r');
    const QByteArray bytes = fileBytes(2000);
    const QByteArray ourGroupKey = core->getGroupSelfPublicKey(group).getByteArray();
    QCOMPARE(ourGroupKey.size(), 32);
    const QByteArray member(32, '\x5a');
    // The key each file names, as the window gets it.
    QVector<ToxPk> senders;
    QVector<bool> relayed;
    QVector<bool> proved;
    connect(core.get(), &Core::groupFileReceived, this,
            [&](int, const ToxPk& sender, const QString&, const QByteArray& data, const QDateTime&,
                bool wasSynced, const QByteArray& id, bool authorProved) {
                QCOMPARE(data, bytes);
                QCOMPARE(id, msgId);
                senders.append(sender);
                relayed.append(wasSynced);
                proved.append(authorProved);
            },
            Qt::DirectConnection);

    // Every member sees our key in the group: a record that names it is a forgery, or our own file
    // echoed back. So is one that names our Tox key, and one that names nobody.
    hand(*core, group, peer, syncPacket(msgId, ourGroupKey, QStringLiteral("x.png"), bytes), true);
    hand(*core, group, peer,
         syncPacket(msgId, core->getSelfPublicKey().getByteArray(), QStringLiteral("x.png"), bytes),
         true);
    hand(*core, group, peer,
         syncPacket(msgId, QByteArray(32, '\0'), QStringLiteral("x.png"), bytes), true);
    QVERIFY(senders.isEmpty());

    // None of them burnt the id: the record of the member who wrote it comes, and only once.
    hand(*core, group, peer, syncPacket(msgId, member, QStringLiteral("photo.png"), bytes), true);
    hand(*core, group, peer, syncPacket(msgId, member, QStringLiteral("photo.png"), bytes), true);
    QCOMPARE(senders, (QVector<ToxPk>{ToxPk(member)}));
    QCOMPARE(relayed, (QVector<bool>{true}));
    // KHANDAQ (05.12.2026, K-01): the member who relayed it is not the author it names: nothing
    // proves that author, and its entry says "Author not confirmed".
    QCOMPARE(proved, (QVector<bool>{false}));
}

/**
 * KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): a file of the history (01 03)
 * in a group that is not public is dropped without burning its id; in a public group it comes.
 */
void TestCoreGroupFile::aRelayedFileInAGroupThatIsNotPublicIsDropped()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int closed = core->createGroup(QStringLiteral("Family"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    const int open = core->createGroup(QStringLiteral("Open"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(closed >= 0);
    QVERIFY(open >= 0);
    QVector<int> groups;
    connect(core.get(), &Core::groupFileReceived, this,
            [&groups](int group, const ToxPk&, const QString&, const QByteArray&, const QDateTime&,
                      bool, const QByteArray&, bool) { groups.append(group); },
            Qt::DirectConnection);
    const QByteArray msgId(32, 'p');
    const QByteArray member(32, '\x5a');
    const QByteArray bytes = fileBytes(2000);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t closedPeer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(closed), &selfError) + 1;
    const uint32_t openPeer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(open), &selfError) + 1;
    hand(*core, closed, closedPeer, syncPacket(msgId, member, QStringLiteral("a.png"), bytes),
         true);
    QVERIFY(groups.isEmpty());
    hand(*core, open, openPeer, syncPacket(msgId, member, QStringLiteral("a.png"), bytes), true);
    QCOMPARE(groups, QVector<int>{open});
}

void TestCoreGroupFile::theFilesSeenGoWithTheCore()
{
    const QByteArray msgId(32, 't');
    const QByteArray member(32, '\x5b');
    const QByteArray bytes = fileBytes(1500);
    const QByteArray chunked = fileBytes(2 * payload + 10);
    const QByteArray chunkedId(32, 'u');
    for (int profile = 0; profile < 2; ++profile) {
        ToxCorePtr core = makeCore();
        QVERIFY(core);
        const int group =
            core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
        QVERIFY(group >= 0);
        Tox_Err_Group_Self_Query selfError;
        const uint32_t self =
            tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError);
        const uint32_t peer = self + 1;
        QSignalSpy received(core.get(), &Core::groupFileReceived);
        // Each profile signed in, one after the other in one run of the app, gets the file: the
        // first one's msg ids are not the second one's.
        hand(*core, group, peer, syncPacket(msgId, member, QStringLiteral("a.png"), bytes), true);
        hand(*core, group, peer, syncPacket(msgId, member, QStringLiteral("a.png"), bytes), true);
        QCOMPARE(received.count(), 1);
        // A file half come when the core goes leaves no scratch file behind.
        hand(*core, group, peer, beginPacket(chunkedId, QStringLiteral("clip.mp4"), chunked.size()),
             true);
        hand(*core, group, peer, chunkPacket(chunkedId, chunked, 0), true);
        QVERIFY(QFile::exists(scratchPath(group, chunkedId)));
        core.reset();
        QVERIFY(!QFile::exists(scratchPath(group, chunkedId)));
    }
}

void TestCoreGroupFile::aChunkedFileShowsFromItsBegin()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'v');
    const QByteArray file = fileBytes(3 * payload);
    const QByteArray begin = beginPacket(msgId, QStringLiteral("talk.m4a"), file.size());
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    QSignalSpy progress(core.get(), &Core::groupFileArrivalProgress);
    QSignalSpy failed(core.get(), &Core::groupFileArrivalFailed);
    QSignalSpy received(core.get(), &Core::groupFileArrived);

    // Its entry shows from its BEGIN, before any chunk: one whose chunks are all lost shows too.
    hand(*core, group, peer, begin, false);
    QCOMPARE(started.count(), 1);
    const QList<QVariant> args = started.takeFirst();
    QCOMPARE(args.at(0).toInt(), group);
    QCOMPARE(args.at(2).toString(), QStringLiteral("talk.m4a"));
    QCOMPARE(args.at(3).toLongLong(), static_cast<qint64>(file.size()));
    QCOMPARE(args.at(4).toByteArray(), msgId);
    // Its BEGIN again, as a resend leads with it, changes nothing.
    hand(*core, group, peer, begin, true);
    QCOMPARE(started.count(), 0);

    // What came of it is told a few times a second.
    QTest::qWait(300);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), false);
    QCOMPARE(progress.count(), 1);
    QCOMPARE(progress.at(0).at(0).toByteArray(), msgId);
    QCOMPARE(progress.at(0).at(1).toLongLong(), payload);
    hand(*core, group, peer, chunkPacket(msgId, file, 1), false);
    QCOMPARE(progress.count(), 1);
    hand(*core, group, peer, chunkPacket(msgId, file, 2), true);
    QCOMPARE(received.count(), 1);
    QCOMPARE(received.at(0).at(6).toByteArray(), msgId);
    QCOMPARE(failed.count(), 0);
}

void TestCoreGroupFile::aBeginThatComesAgainChangesNothing()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'y');
    const QByteArray file = fileBytes(3 * payload + 17);
    const QByteArray begin = beginPacket(msgId, QStringLiteral("song.mp3"), file.size());
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    QSignalSpy failed(core.get(), &Core::groupFileArrivalFailed);
    QSignalSpy received(core.get(), &Core::groupFileArrived);

    // 0.2.57: Android leads every resend with the BEGIN of the file. One that comes while the
    // file does keeps what came of it: the chunk that came before it is not needed again.
    hand(*core, group, peer, begin, false);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), false);
    hand(*core, group, peer, begin, true);
    QCOMPARE(started.count(), 1);
    for (int chunk = 1; chunk < 4; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), true);
    }
    QCOMPARE(received.count(), 1);
    QCOMPARE(takeWhole(received.at(0)), file);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));

    // One that comes once the file is here opens nothing: no entry, no scratch file, and the
    // chunks of its resend make no second copy of the file and end no entry as not come.
    hand(*core, group, peer, begin, true);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
    for (int chunk = 0; chunk < 4; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), true);
    }
    hand(*core, group, peer, begin, false);
    QCOMPARE(started.count(), 1);
    QCOMPARE(received.count(), 1);
    QCOMPARE(failed.count(), 0);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
}

/**
 * KHANDAQ (01.12.2026): after a restart the core knows no file that came before, so a BEGIN of one
 * that comes again opens it. The window drops it, as the group showed it already
 * (Widget::groupFileShownBefore), and the core with it: what came of it goes with its scratch
 * file, no chunk of it is asked for or given up, and its BEGIN and chunks that come again in this
 * run open nothing.
 */
void TestCoreGroupFile::aBeginOfAFileShownBeforeIsDroppedWithWhatCameOfIt()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'z');
    const QByteArray file = fileBytes(3 * payload);
    const QByteArray begin = beginPacket(msgId, QStringLiteral("song.mp3"), file.size());
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    QSignalSpy failed(core.get(), &Core::groupFileArrivalFailed);
    QSignalSpy received(core.get(), &Core::groupFileArrived);
    hand(*core, group, peer, begin, true);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), true);
    QCOMPARE(started.count(), 1);
    QVERIFY(QFile::exists(scratchPath(group, msgId)));

    core->dropGroupFileArrival(group, msgId);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
    hand(*core, group, peer, begin, true);
    for (int chunk = 0; chunk < 3; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), true);
    }
    core->checkGroupFileArrivals(steadyNowMs() + 3 * 60 * 1000);
    QCOMPARE(started.count(), 1);
    QCOMPARE(received.count(), 0);
    QCOMPARE(failed.count(), 0);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
}

void TestCoreGroupFile::aFileWhoseSenderStaysAwayIsGivenUpUntilItComesAgain()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'w');
    const QByteArray file = fileBytes(2 * payload + 9);
    const QByteArray begin = beginPacket(msgId, QStringLiteral("scan.pdf"), file.size());
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    QSignalSpy failed(core.get(), &Core::groupFileArrivalFailed);
    QSignalSpy received(core.get(), &Core::groupFileArrived);
    hand(*core, group, peer, begin, false);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), false);
    QVERIFY(QFile::exists(scratchPath(group, msgId)));
    const qint64 nowMs = steadyNowMs();

    // Its sender is not in the group (it left, or toxcore dropped it): it is not asked, and the
    // file waits for it a while, though nothing comes.
    core->checkGroupFileArrivals(nowMs + 60 * 1000);
    core->checkGroupFileArrivals(nowMs + 90 * 1000);
    QCOMPARE(failed.count(), 0);
    QVERIFY(QFile::exists(scratchPath(group, msgId)));

    // Then it is given up, and what came of it goes.
    core->checkGroupFileArrivals(nowMs + 2 * 60 * 1000 + 1000);
    QCOMPARE(failed.count(), 1);
    QCOMPARE(failed.at(0).at(0).toByteArray(), msgId);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
    hand(*core, group, peer, chunkPacket(msgId, file, 1), false);
    hand(*core, group, peer, chunkPacket(msgId, file, 2), false);
    core->checkGroupFileArrivals(nowMs + 3 * 60 * 1000);
    QCOMPARE(received.count(), 0);
    QCOMPARE(failed.count(), 1);

    // Its id is not burnt: sent again from its BEGIN, it comes.
    hand(*core, group, peer, begin, true);
    QCOMPARE(started.count(), 2);
    for (int chunk = 0; chunk < 3; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), true);
    }
    QCOMPARE(received.count(), 1);
    QCOMPARE(takeWhole(received.at(0)), file);
    QCOMPARE(failed.count(), 1);
}

void TestCoreGroupFile::aRequestForAFileThatIsNotOursIsDropped()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QString path = writeFile(QStringLiteral("ours.bin"), 3 * payload);
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);
    QSignalSpy failed(core.get(), &Core::groupFileSendFailed);
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("ours.bin"), path));
    QCOMPARE(started.count(), 1);
    const QByteArray ours = started.at(0).at(4).toByteArray();

    // In the list form of iOS, the bitmap of Android and Android's whole file; for a file of
    // nobody here, one of ours from a member toxcore cannot name, and cut short.
    QByteArray list = ngcPacket('\x14', QByteArray(32, 'x'), 44 + 8);
    qToBigEndian(quint32{2}, list.data() + 40);
    qToBigEndian(quint32{0}, list.data() + 44);
    qToBigEndian(quint32{1}, list.data() + 48);
    QByteArray bitmap = ngcPacket('\x14', ours, 45);
    qToBigEndian(quint32{3}, bitmap.data() + 40);
    bitmap[44] = '\x07';
    for (const bool isPrivate : {true, false}) {
        hand(*core, group, peer, list, isPrivate);
        hand(*core, group, peer, bitmap, isPrivate);
        hand(*core, group, peer, bitmap.left(44), isPrivate);
        hand(*core, group, peer, bitmap.left(30), isPrivate);
    }
    // Nothing of our file changed: it waits for the loop as it did.
    QCOMPARE(failed.count(), 0);
    QCOMPARE(started.count(), 1);
}

/**
 * KHANDAQ (inbox #106, PARITY MED-12): a file of ours the person cancels while it goes, a chunked
 * one and one of one packet that waits for a member alike, stops, once. The window is told nothing
 * of it: it made the entry say so. A member who asks for it afterwards, whole or in part, gets
 * nothing, and the history is not asked for it either, as it is for a file of ours the core no
 * longer holds (sentGroupFileWanted). Nothing is sent to the group: the phones do the same.
 */
void TestCoreGroupFile::aFileOfOursThatIsCancelledGoesToNobody()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QString video = writeFile(QStringLiteral("wrong video.mp4"), 3 * payload + 5);
    const QString note = writeFile(QStringLiteral("wrong note.txt"), 100);
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);
    QSignalSpy sent(core.get(), &Core::groupFileSent);
    QSignalSpy failed(core.get(), &Core::groupFileSendFailed);
    QSignalSpy waiting(core.get(), &Core::groupFileSendWaiting);
    QSignalSpy wanted(core.get(), &Core::sentGroupFileWanted);
    QByteArray chunked;
    QByteArray single;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("wrong video.mp4"), video, QString(),
                                        &chunked));
    QVERIFY(core->sendGroupFile(group, QStringLiteral("wrong note.txt"), note, fileBytes(100),
                                QString(), &single));
    QCOMPARE(started.count(), 2);

    QVERIFY(core->cancelGroupFileSend(chunked));
    QVERIFY(core->cancelGroupFileSend(single));
    // Once, and only a file that goes.
    QVERIFY(!core->cancelGroupFileSend(chunked));
    QVERIFY(!core->cancelGroupFileSend(QByteArray(32, 'z')));
    QVERIFY(!core->cancelGroupFileSend(QByteArray()));
    QCOMPARE(sent.count(), 0);
    QCOMPARE(failed.count(), 0);

    // Asked for again, whole and in part, privately and to the group: nothing comes of it.
    const auto request = [](const QByteArray& fileId) {
        QByteArray bitmap = ngcPacket('\x14', fileId, 45);
        qToBigEndian(quint32{4}, bitmap.data() + 40);
        bitmap[44] = '\x0f';
        return bitmap;
    };
    for (const QByteArray& fileId : {chunked, single}) {
        for (const bool isPrivate : {true, false}) {
            hand(*core, group, peer, request(fileId), isPrivate);
        }
    }
    QCOMPARE(wanted.count(), 0);
    // While a file of ours that the core does not hold is asked of the history, as before.
    const QByteArray elsewhere(32, 'q');
    hand(*core, group, peer, request(elsewhere), true);
    QCOMPARE(wanted.count(), 1);
    QCOMPARE(wanted.at(0).at(0).toInt(), group);
    QCOMPARE(wanted.at(0).at(2).toByteArray(), elsewhere);
    QCOMPARE(sent.count(), 0);
    QCOMPARE(failed.count(), 0);
    QCOMPARE(waiting.count(), 0);
}

/**
 * KHANDAQ (28.11.2026): a file of ours sent as a reply (SPEC 28.11, item 2) keeps the head of the
 * reply from the window's thread to the entry the window makes of it, a file of one packet and a
 * chunked one alike (its 0x45 goes to the group after the 0x11 or the BEGIN). A 0x45 from a member
 * toxcore cannot name, or from ourselves, tells the window nothing.
 */
void TestCoreGroupFile::aFileSentAsAReplyKeepsItsReply()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Air::ReplyMeta meta;
    meta.localId = 42;
    meta.authorKey = QStringLiteral("A1B2C3D4");
    meta.timeMs = 1795867200000;
    meta.authorName = QStringLiteral("Amina");
    meta.words = QStringLiteral("See you at five");
    const QString head = Air::replyHead(meta);
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);
    QSignalSpy sent(core.get(), &Core::groupFileSent);

    const QString note =
        writeFile(QStringLiteral("note.txt"), static_cast<qint64>(NGC_SINGLE_PKT_MAX_FILESIZE));
    // KHANDAQ (29.11.2026): nobody else is in the group, so the file of one packet waits for a
    // member as the chunked one does (aFileOfOnePacketWaitsForAMember), its reply with it.
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("note.txt"), note, head));
    QCOMPARE(started.count(), 1);
    QCOMPARE(started.at(0).at(5).toString(), head);
    const QString video = writeFile(QStringLiteral("video.mp4"), 3 * payload + 5);
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("video.mp4"), video, head));
    QCOMPARE(started.count(), 2);
    QCOMPARE(started.at(1).at(5).toString(), head);
    // One sent as no reply carries none.
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("note.txt"), note));
    QCOMPARE(started.count(), 3);
    QVERIFY(started.at(2).at(5).toString().isEmpty());
    QCOMPARE(sent.count(), 0);

    Air::FileReply reply;
    reply.fileId = started.at(0).at(4).toByteArray();
    reply.time = 1795867200;
    reply.head = head;
    const QByteArray packet = Air::groupFileReplyPacket(reply);
    QVERIFY(!packet.isEmpty());
    QSignalSpy replied(core.get(), &Core::groupFileReplyReceived);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t self =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError);
    for (const uint32_t peer : {self, self + 1}) {
        core->handleGroupFileReply(static_cast<uint32_t>(group), peer,
                                   reinterpret_cast<const uint8_t*>(packet.constData()),
                                   static_cast<size_t>(packet.size()));
    }
    QCOMPARE(replied.count(), 0);
}

/**
 * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): a file of a member comes by itself
 * as the choice of Download attachments has it, as a person's does: under Small up to its size,
 * under Always up to the cap of v1, under Never only a voice note of up to 4 MiB. The rest waits for
 * a tap and keeps nothing (groupFileWaitsTap).
 */
void TestCoreGroupFile::aFileOfAMemberFollowsTheChoiceOfDownloads()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const uint32_t g = static_cast<uint32_t>(group);
    // A new installation: Small, 200 MB.
    QVERIFY(core->groupFileComesByItself(g, QStringLiteral("a.pdf"), 200000000));
    QVERIFY(!core->groupFileComesByItself(g, QStringLiteral("a.pdf"), 200000001));
    core->setGroupFileRule(Air::AttachmentMode::Always, 0);
    QVERIFY(core->groupFileComesByItself(g, QStringLiteral("a.pdf"), 209715200));
    core->setGroupFileRule(Air::AttachmentMode::Never, Air::smallAttachmentDefault);
    QVERIFY(!core->groupFileComesByItself(g, QStringLiteral("a.pdf"), 1000));
    QVERIFY(core->groupFileComesByItself(g, QStringLiteral("x.file.m4a"), 1000000));
    QVERIFY(!core->groupFileComesByItself(g, QStringLiteral("x.file.m4a"), 4 * 1024 * 1024 + 1));
    core->setGroupFileRule(Air::AttachmentMode::Small, 1000000);
    QVERIFY(core->groupFileComesByItself(g, QStringLiteral("a.pdf"), 1000000));
    QVERIFY(!core->groupFileComesByItself(g, QStringLiteral("a.pdf"), 1000001));
}

/**
 * KHANDAQ (MED-17, X-5, docs/LARGE-FILES.md section 2): a file of a member of one packet, live or
 * relayed from the history, follows the choice of downloads as a file of chunks does: under Never
 * it keeps nothing and its entry waits for a tap (groupFileWaitsTap, groupFileWaitsTapRelayed); a
 * voice note of up to 4 MiB still comes, and under Small a small file comes.
 */
void TestCoreGroupFile::aFileOfOnePacketFollowsTheChoiceOfDownloads()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    QSignalSpy received(core.get(), &Core::groupFileReceived);
    QSignalSpy waits(core.get(), &Core::groupFileWaitsTap);
    QSignalSpy relayedWaits(core.get(), &Core::groupFileWaitsTapRelayed);
    const QByteArray member(32, '\x4d');
    const QByteArray bytes = fileBytes(1000);

    core->setGroupFileRule(Air::AttachmentMode::Never, Air::smallAttachmentDefault);
    hand(*core, group, peer, filePacket(QByteArray(32, '1'), QStringLiteral("note.pdf"), bytes),
         false);
    hand(*core, group, peer, syncPacket(QByteArray(32, '2'), member, QStringLiteral("photo.png"),
                                        bytes),
         true);
    QCOMPARE(received.count(), 0);
    QCOMPARE(waits.count(), 1);
    QCOMPARE(waits.at(0).at(0).toInt(), group);
    QCOMPARE(waits.at(0).at(2).toString(), QStringLiteral("note.pdf"));
    QCOMPARE(waits.at(0).at(3).toLongLong(), qint64{1000});
    QCOMPARE(waits.at(0).at(4).toByteArray(), QByteArray(32, '1'));
    QCOMPARE(relayedWaits.count(), 1);
    QCOMPARE(relayedWaits.at(0).at(1).value<ToxPk>(), ToxPk(member));
    QCOMPARE(relayedWaits.at(0).at(2).toString(), QStringLiteral("photo.png"));
    QCOMPARE(relayedWaits.at(0).at(4).toByteArray(), QByteArray(32, '2'));
    QVERIFY(relayedWaits.at(0).at(5).toDateTime().isValid());
    // Another member than its author relayed it.
    QVERIFY(!relayedWaits.at(0).at(6).toBool());
    // A voice note comes under every choice.
    hand(*core, group, peer, filePacket(QByteArray(32, '3'), QStringLiteral("a.file.m4a"), bytes),
         false);
    QCOMPARE(received.count(), 1);

    // Under Small, the first choice, they come.
    core->setGroupFileRule(Air::AttachmentMode::Small, Air::smallAttachmentDefault);
    hand(*core, group, peer, filePacket(QByteArray(32, '4'), QStringLiteral("b.pdf"), bytes),
         false);
    hand(*core, group, peer, syncPacket(QByteArray(32, '5'), member, QStringLiteral("c.png"),
                                        bytes),
         true);
    QCOMPARE(received.count(), 3);
    QCOMPARE(waits.count(), 1);
    QCOMPARE(relayedWaits.count(), 1);
}

/**
 * KHANDAQ (inbox #106, task 14): Cancel on a file of a member that comes: what came of it goes with
 * its scratch file, its chunks are dropped, and a BEGIN of it again makes no entry in this run.
 */
void TestCoreGroupFile::aFileStoppedHereKeepsNothingAndComesNoMore()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 's');
    const QByteArray file = fileBytes(3 * payload + 5);
    const QByteArray begin = beginPacket(msgId, QStringLiteral("talk.mp3"), file.size());
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    QSignalSpy received(core.get(), &Core::groupFileArrived);
    hand(*core, group, peer, begin, false);
    hand(*core, group, peer, chunkPacket(msgId, file, 0), false);
    QCOMPARE(started.count(), 1);
    QVERIFY(QFile::exists(scratchPath(group, msgId)));

    core->stopGroupFile(group, msgId);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
    for (int chunk = 1; chunk < 4; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), false);
    }
    hand(*core, group, peer, begin, false);
    for (int chunk = 0; chunk < 4; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), false);
    }
    QCOMPARE(started.count(), 1);
    QCOMPARE(received.count(), 0);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
}

/**
 * KHANDAQ (MED-18): what the core handed on of a file before the person stopped it here, its BEGIN
 * that made its entry, reaches the window after the stop: the core says the file is stopped, of
 * that group and that file alone, until a tap asks for it again.
 */
void TestCoreGroupFile::aFileStoppedHereIsSaidStoppedUntilATapAsksForItAgain()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    const int other =
        core->createGroup(QStringLiteral("Other files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QVERIFY(other >= 0 && other != group);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray msgId(32, 'h');
    const QByteArray file = fileBytes(2 * payload + 9);
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    hand(*core, group, peer, beginPacket(msgId, QStringLiteral("notes.pdf"), file.size()), false);
    QCOMPARE(started.count(), 1);
    QVERIFY(!core->groupFileStopped(group, msgId));

    core->stopGroupFile(group, msgId);
    QVERIFY(core->groupFileStopped(group, msgId));
    QVERIFY(!core->groupFileStopped(other, msgId));
    QVERIFY(!core->groupFileStopped(group, QByteArray(32, 'i')));
    QVERIFY(!core->groupFileStopped(-1, msgId));
    QVERIFY(!core->groupFileStopped(group, QByteArray()));

    const ToxPk sender(QByteArray(32, '\x0d'));
    const Core::GroupFileFetch fetch =
        core->fetchGroupFile(group, sender, msgId, QStringLiteral("notes.pdf"), file.size());
    QVERIFY(fetch.started);
    QVERIFY(!core->groupFileStopped(group, msgId));
}

/**
 * KHANDAQ (inbox #106, task 14): Accept or Download again makes the assembly of a file from what its
 * entry knows, its name, its size and its sender, whose chunks alone it takes (audit F-5), and asks
 * that sender for it; the scratch file is its size. One over the cap of v1, of no known sender or
 * of no size is not fetched; one stopped here comes again once fetched.
 */
void TestCoreGroupFile::aFileAskedForAgainIsAssembledFromWhatItsEntryKnows()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QByteArray msgId(32, 'f');
    const ToxPk sender(QByteArray(32, '\x0c'));
    const qint64 size = 2 * payload + 17;

    QVERIFY(!core->fetchGroupFile(group, ToxPk(), msgId, QStringLiteral("a.zip"), size).started);
    QVERIFY(!core->fetchGroupFile(group, sender, msgId, QStringLiteral("a.zip"), 0).started);
    // KHANDAQ (task 14, desktop part 2): one over the cap; a file of v2 up to it is fetched
    // (aFileOfV2ComesCheckedByItsHashAndNamesItsNotice).
    QVERIFY(!core->fetchGroupFile(group, sender, msgId, QStringLiteral("a.zip"),
                                  Air::LargeFiles::capBytes + 1)
                 .started);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));

    core->stopGroupFile(group, msgId);
    const Core::GroupFileFetch fetch =
        core->fetchGroupFile(group, sender, msgId, QStringLiteral("a.zip"), size);
    QVERIFY(fetch.started);
    QCOMPARE(fetch.neededBytes, qint64{0});
    QCOMPARE(QFileInfo(scratchPath(group, msgId)).size(), size);
    // Asked again while it comes, it goes on as it is.
    QVERIFY(core->fetchGroupFile(group, sender, msgId, QStringLiteral("a.zip"), size).started);

    // A chunk of anyone but its sender is not taken: the peer here is not that sender.
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    QSignalSpy received(core.get(), &Core::groupFileArrived);
    const QByteArray file = fileBytes(size);
    for (int chunk = 0; chunk < 3; ++chunk) {
        hand(*core, group, peer, chunkPacket(msgId, file, chunk), true);
    }
    QCOMPARE(received.count(), 0);

    core->stopGroupFile(group, msgId);
    QVERIFY(!QFile::exists(scratchPath(group, msgId)));
}

/**
 * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): a file of v2 (02 12, 02 13)
 * comes as v1 does, its chunks of v2 alone, and is checked whole by the SHA-256 its BEGIN gave, off
 * the thread of the node, before it is handed over; one that is not that file is given up and
 * leaves nothing. Its BEGIN names the notice for old members its sender sends with it.
 */
void TestCoreGroupFile::aFileOfV2ComesCheckedByItsHashAndNamesItsNotice()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray file = fileBytes(2 * payload + 333);
    const QByteArray sha = QCryptographicHash::hash(file, QCryptographicHash::Sha256);
    const QByteArray notice = Air::LargeFiles::noticeHash(QStringLiteral("a notice"));
    const auto inV2 = [](QByteArray packet) {
        packet[6] = static_cast<char>(Air::LargeFiles::versionV2);
        return packet;
    };
    QSignalSpy named(core.get(), &Core::groupFileNoticeNamed);
    QSignalSpy arrived(core.get(), &Core::groupFileArrived);
    QSignalSpy failed(core.get(), &Core::groupFileArrivalFailed);

    const QByteArray good(32, 'w');
    hand(*core, group, peer,
         Air::LargeFiles::beginV2(good, QStringLiteral("film.mkv"), file.size(), sha, notice, 0),
         true);
    // Its sender is not one toxcore names here: no notice is named by nobody.
    QCOMPARE(named.count(), 0);
    QVERIFY(QFile::exists(scratchPath(group, good)));
    // A chunk of v1 under its id is not one of it.
    for (int chunk = 0; chunk < 3; ++chunk) {
        hand(*core, group, peer, chunkPacket(good, file, chunk), true);
    }
    QTest::qWait(50);
    QCOMPARE(arrived.count(), 0);
    for (int chunk = 0; chunk < 3; ++chunk) {
        hand(*core, group, peer, inV2(chunkPacket(good, file, chunk)), true);
    }
    QTRY_COMPARE(arrived.count(), 1);
    QCOMPARE(arrived.at(0).at(2).toString(), QStringLiteral("film.mkv"));
    QCOMPARE(arrived.at(0).at(6).toByteArray(), good);
    QCOMPARE(takeWhole(arrived.at(0)), file);
    QCOMPARE(failed.count(), 0);

    // Bytes that are not the file its BEGIN named: given up, nothing left of them.
    const QByteArray bad(32, 'x');
    QByteArray other = file;
    other[5] = static_cast<char>(other.at(5) ^ 0x01);
    hand(*core, group, peer,
         Air::LargeFiles::beginV2(bad, QStringLiteral("film.mkv"), file.size(), sha, notice, 0),
         true);
    for (int chunk = 0; chunk < 3; ++chunk) {
        hand(*core, group, peer, inV2(chunkPacket(bad, other, chunk)), true);
    }
    QTRY_COMPARE(failed.count(), 1);
    QCOMPARE(failed.at(0).at(0).toByteArray(), bad);
    QCOMPARE(arrived.count(), 1);
    QVERIFY(!QFile::exists(wholePath(group, bad)));
    QVERIFY(!QFile::exists(scratchPath(group, bad)));

    // A BEGIN of v2 of a member toxcore names: its notice is named, by its hash and that member.
    const uint32_t self =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError);
    hand(*core, group, self,
         Air::LargeFiles::beginV2(QByteArray(32, 'y'), QStringLiteral("film.mkv"), file.size(),
                                  sha, notice, 0),
         false);
    QCOMPARE(named.count(), 1);
    QCOMPARE(named.at(0).at(0).toInt(), group);
    QCOMPARE(qvariant_cast<ToxPk>(named.at(0).at(1)), core->getGroupSelfPublicKey(group));
    QCOMPARE(named.at(0).at(2).toByteArray(), notice);

    // A file of a member over 200 MiB that waits for a tap is fetched on it, up to the cap, as one
    // of v2: its part of its size is made (sparse), and a file over the cap is not asked for.
    const QByteArray big(32, 'z');
    const qint64 bigSize = Air::LargeFiles::v1GroupCapBytes + 1;
    const ToxPk member(QByteArray(32, '\x6d'));
    QVERIFY(core->fetchGroupFile(group, member, big, QStringLiteral("course.mp4"), bigSize).started);
    QCOMPARE(QFileInfo(scratchPath(group, big)).size(), bigSize);
    core->stopGroupFile(group, big);
    QVERIFY(!QFile::exists(scratchPath(group, big)));
    QVERIFY(!core->fetchGroupFile(group, member, QByteArray(32, 'Z'), QStringLiteral("disk.img"),
                                  Air::LargeFiles::capBytes + 1)
                 .started);
}

namespace {
/** KHANDAQ (task 14): the gate of a client of before v2 (the desktop before #764, iOS, Android). */
bool oldClientTakes(const QByteArray& packet)
{
    static const char magic[] = {'\x66', '\x77', '\x88', '\x11', '\x34', '\x35'};
    return packet.size() >= 8 && memcmp(packet.constData(), magic, sizeof(magic)) == 0
           && static_cast<uint8_t>(packet.at(6)) == 0x01;
}

/** A file just over the limit of v1, 200 MiB and one byte. */
constexpr qint64 overV1 = Air::LargeFiles::v1GroupCapBytes + 1;
} // namespace

/**
 * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): until v2 sending is on, no
 * file over 200 MiB leaves this computer, by any way: a Send, an item of an album, Send again or a
 * member's request after a restart.
 */
void TestCoreGroupFile::nothingOver200MiBLeavesWithV2SendingOff()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    QVERIFY(!core->groupV2SendOn);
    core->setGroupFileNotices(&TestCoreGroupFile::noticeWords,
                              [](const QByteArray&) { return false; });
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QString path = sparseFile(QStringLiteral("off.mp4"), overV1);
    QVERIFY(!path.isEmpty());
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);

    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("off.mp4"), path));
    QVERIFY(!core->queueGroupAlbumItem(group, QStringLiteral("off.mp4"), path, QString(),
                                       QByteArray(32, 'o')));
    const QByteArray chatId =
        core->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    core->restoreSentGroupFile(group, chatId, QByteArray(32, 'r'), QStringLiteral("off.mp4"), path,
                               overV1);
    QCOMPARE(started.count(), 0);
    QVERIFY(core->outgoingGroupFiles.isEmpty());
    QVERIFY(!core->sentGroupFiles.contains(QByteArray(32, 'r')));
    QVERIFY(core->groupFileHashJobs.isEmpty());
    QCOMPARE(Air::LargeFiles::sendVersionOf(overV1, false), quint8{0});
    // A file of 200 MiB still goes, as v1.
    const QString edge = sparseFile(QStringLiteral("edge.mp4"), Air::LargeFiles::v1GroupCapBytes);
    QByteArray queued;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("edge.mp4"), edge, QString(),
                                        &queued));
    QCOMPARE(core->outgoingGroupFiles.value(queued).version, quint8{1});
    // A video waits for the tail of its BEGIN first (task 24, D1), here one that says its kind.
    const auto inQueue = [&core, &queued] {
        QMutexLocker ml{&core->coreLoopLock};
        return core->groupFileQueue.contains(queued);
    };
    QTRY_VERIFY_WITH_TIMEOUT(inQueue(), 20000);
}

/**
 * KHANDAQ (task 14, desktop part 2): with v2 sending on, a file over 200 MiB shows at once, is
 * read for its hash off the node's thread, and then waits in the queue with its BEGIN of v2, which
 * names its hash and that of its notice; its chunks are of v2.
 */
void TestCoreGroupFile::aFileOfOursOver200MiBGoesAsV2OnceItsHashIsRead()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    core->groupV2SendOn = true;
    core->setGroupFileNotices(&TestCoreGroupFile::noticeWords,
                              [](const QByteArray&) { return false; });
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QString path = sparseFile(QStringLiteral("course.mp4"), overV1);
    QVERIFY(!path.isEmpty());
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);

    QByteArray queued;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("course.mp4"), path, QString(),
                                        &queued));
    QCOMPARE(started.count(), 1);
    const QString notice = noticeWords(QStringLiteral("course.mp4"), overV1);
    {
        QMutexLocker ml{&core->coreLoopLock};
        const Core::OutgoingGroupFile& send = core->outgoingGroupFiles.value(queued);
        QCOMPARE(send.version, Air::LargeFiles::versionV2);
        QCOMPARE(send.noticeText, notice);
        QCOMPARE(send.noticeHash, Air::LargeFiles::noticeHash(notice));
        QVERIFY(send.noticeDue);
    }
    const auto hashed = [&core, &queued] {
        QMutexLocker ml{&core->coreLoopLock};
        return core->groupFileQueue.contains(queued);
    };
    QTRY_VERIFY_WITH_TIMEOUT(hashed(), 20000);
    const QByteArray sha = Air::LargeFiles::fileSha256(path);
    QCOMPARE(core->outgoingGroupFiles.value(queued).fileSha256, sha);

    // Its packets, as they go to toxcore.
    const QByteArray begin = Core::groupFilePacket(queued, QStringLiteral("course.mp4"), path, -1,
                                                   Air::LargeFiles::versionV2, sha,
                                                   Air::LargeFiles::noticeHash(notice));
    QCOMPARE(begin, Air::LargeFiles::beginV2(queued, QStringLiteral("course.mp4"), overV1, sha,
                                             Air::LargeFiles::noticeHash(notice), 0));
    QCOMPARE(begin.size(), Air::LargeFiles::beginV2Length);
    const int last = static_cast<int>(Air::LargeFiles::chunks(overV1)) - 1;
    for (const int chunk : {0, last}) {
        const QByteArray packet = Core::groupFilePacket(queued, QStringLiteral("course.mp4"), path,
                                                        chunk, Air::LargeFiles::versionV2, sha,
                                                        QByteArray());
        QCOMPARE(static_cast<uint8_t>(packet.at(6)), Air::LargeFiles::versionV2);
        QCOMPARE(static_cast<uint8_t>(packet.at(7)), uint8_t{0x13});
        QCOMPARE(qFromBigEndian<quint32>(packet.constData() + 40), static_cast<quint32>(chunk));
    }
    // A BEGIN of v2 without its hashes is never built.
    QVERIFY(Core::groupFilePacket(queued, QStringLiteral("course.mp4"), path, -1,
                                  Air::LargeFiles::versionV2, QByteArray(), QByteArray())
                .isEmpty());

    // Cancelled while its hash is read, it goes to nobody.
    QByteArray cancelled;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("course.mp4"), path, QString(),
                                        &cancelled));
    QVERIFY(core->cancelGroupFileSend(cancelled));
    const auto allRead = [&core] {
        QMutexLocker ml{&core->coreLoopLock};
        for (const QFuture<void>& job : core->groupFileHashJobs) {
            if (!job.isFinished()) {
                return false;
            }
        }
        return true;
    };
    QTRY_VERIFY_WITH_TIMEOUT(allRead(), 20000);
    QVERIFY(!core->groupFileQueue.contains(cancelled));
    QVERIFY(!core->outgoingGroupFiles.contains(cancelled));

    // Without words for its notice no file over 200 MiB goes.
    core->setGroupFileNotices({}, {});
    QVERIFY(!core->sendGroupFileFromPath(group, QStringLiteral("course.mp4"), path));
}

/**
 * KHANDAQ (task 14, desktop part 2, section 3): a member whose Khandaq takes no v2 drops its BEGIN
 * and every chunk at its gate, and keeps nothing of them; it reads the notice, an ordinary text
 * of the group that goes right after the first BEGIN, and only then.
 */
void TestCoreGroupFile::anOldClientDropsEveryPacketOfV2AndReadsTheNotice()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    core->groupV2SendOn = true;
    core->setGroupFileNotices(&TestCoreGroupFile::noticeWords,
                              [](const QByteArray&) { return false; });
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QString path = sparseFile(QStringLiteral("lecture.mp4"), overV1);
    QByteArray queued;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("lecture.mp4"), path, QString(),
                                        &queued));
    const auto hashed = [&core, &queued] {
        QMutexLocker ml{&core->coreLoopLock};
        return core->groupFileQueue.contains(queued);
    };
    QTRY_VERIFY_WITH_TIMEOUT(hashed(), 20000);
    const Core::OutgoingGroupFile kept = core->outgoingGroupFiles.value(queued);

    // Every packet of it is of version 2: a gate of before drops each.
    QVERIFY(!oldClientTakes(Core::groupFilePacket(queued, kept.fileName, path, -1,
                                                  kept.version, kept.fileSha256,
                                                  kept.noticeHash)));
    for (int chunk = 0; chunk < static_cast<int>(Air::LargeFiles::chunks(overV1)); chunk += 997) {
        QVERIFY(!oldClientTakes(Core::groupFilePacket(queued, kept.fileName, path, chunk,
                                                      kept.version, kept.fileSha256,
                                                      QByteArray())));
    }
    // A file of v1 passes the same gate: the gate is the one of before.
    const QString small = writeFile(QStringLiteral("small.bin"), 2 * payload);
    QVERIFY(oldClientTakes(Core::groupFilePacket(queued, QStringLiteral("small.bin"), small, -1, 1,
                                                 QByteArray(), QByteArray())));

    // The notice goes only after a BEGIN that went: one the group refuses sends none.
    QSignalSpy notices(core.get(), &Core::groupFileNoticeSent);
    Tox_Err_Group_Disconnect disconnectError;
    QVERIFY(tox_group_disconnect(core->getTox(), static_cast<uint32_t>(group), &disconnectError));
    {
        QMutexLocker ml{&core->coreLoopLock};
        Core::OutgoingGroupFile& send = core->outgoingGroupFiles[queued];
        QVERIFY(!core->sendGroupFileBegin(send, queued));
        QVERIFY(send.noticeDue);
    }
    QCOMPARE(notices.count(), 0);
    Tox_Err_Group_Reconnect reconnectError;
    QVERIFY(tox_group_reconnect(core->getTox(), static_cast<uint32_t>(group), &reconnectError));

    // Its first BEGIN goes, and the notice right after it, as an ordinary text, before the
    // members are told of its entry (groupFileOffered, after which its caption goes), as Android
    // sends them; a BEGIN again (members that came, a member that asked) sends none.
    QStringList order;
    connect(core.get(), &Core::groupFileOffered, this,
            [&order](int, const QByteArray&) { order.append(QStringLiteral("BEGIN")); });
    QString told;
    connect(core.get(), &Core::groupFileNoticeSent, this,
            [&order, &told](int, const ToxPk&, const QByteArray&, const QByteArray&,
                            const QString& text) {
                order.append(QStringLiteral("notice"));
                told = text;
            });
    {
        QMutexLocker ml{&core->coreLoopLock};
        Core::OutgoingGroupFile& send = core->outgoingGroupFiles[queued];
        QVERIFY(core->sendGroupFileBegin(send, queued));
        QVERIFY(core->sendGroupFileBegin(send, queued));
        QVERIFY(!send.noticeDue);
    }
    QCOMPARE(order, (QStringList{QStringLiteral("notice"), QStringLiteral("BEGIN"),
                                 QStringLiteral("BEGIN")}));
    QCOMPARE(notices.count(), 1);
    QCOMPARE(told, kept.noticeText);
    QVERIFY(Air::LargeFiles::looksLikeNotice(told));
    QCOMPARE(Air::LargeFiles::noticeHash(told), kept.noticeHash);
}

/**
 * KHANDAQ (task 14, desktop part 2): the window says whether the notice of a file went before,
 * also in a run before (Air::LocalStore::hasNoticeSent): Send again of it then sends none.
 */
void TestCoreGroupFile::aNoticeGoesOnceForAFileAlsoAfterARestart()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    core->groupV2SendOn = true;
    const QByteArray noticed(32, 'n');
    core->setGroupFileNotices(&TestCoreGroupFile::noticeWords,
                              [noticed](const QByteArray& fileId) { return fileId == noticed; });
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QString path = sparseFile(QStringLiteral("again.mp4"), overV1);
    QVERIFY(core->queueGroupAlbumItem(group, QStringLiteral("again.mp4"), path, QString(),
                                      noticed));
    QVERIFY(core->queueGroupAlbumItem(group, QStringLiteral("again.mp4"), path, QString(),
                                      QByteArray(32, 'f')));
    QMutexLocker ml{&core->coreLoopLock};
    QVERIFY(!core->outgoingGroupFiles.value(noticed).noticeDue);
    QVERIFY(core->outgoingGroupFiles.value(QByteArray(32, 'f')).noticeDue);
    // Its BEGIN names the notice all the same.
    QCOMPARE(core->outgoingGroupFiles.value(noticed).noticeHash,
             Air::LargeFiles::noticeHash(noticeWords(QStringLiteral("again.mp4"), overV1)));
}

/**
 * KHANDAQ (task 14, desktop part 2): a file of ours of v2 that a member asks for after a restart
 * is kept again with its hash read again and the hash of its notice as the app words it, and no
 * notice goes with it.
 */
void TestCoreGroupFile::aFileOfOursOfV2FromTheHistoryIsReadAgainForItsHash()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    core->groupV2SendOn = true;
    core->setGroupFileNotices(&TestCoreGroupFile::noticeWords,
                              [](const QByteArray&) { return false; });
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QString path = sparseFile(QStringLiteral("history.mp4"), overV1);
    const QByteArray fileId(32, 'h');
    const QByteArray chatId =
        core->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    core->restoreSentGroupFile(group, chatId, fileId, QStringLiteral("history.mp4"), path, overV1);
    const auto kept = [&core, &fileId] {
        QMutexLocker ml{&core->coreLoopLock};
        return core->sentGroupFiles.value(fileId);
    };
    QCOMPARE(kept().version, Air::LargeFiles::versionV2);
    QVERIFY(!kept().noticeDue);
    QCOMPARE(kept().noticeHash,
             Air::LargeFiles::noticeHash(noticeWords(QStringLiteral("history.mp4"), overV1)));
    QTRY_COMPARE_WITH_TIMEOUT(kept().fileSha256, Air::LargeFiles::fileSha256(path), 20000);
    // A REQUEST of v1 asks for no file of ours of v2, nor one of v2 for a file of v1.
    QVERIFY(!Air::LargeFiles::requestServes(1, overV1));
    QVERIFY(Air::LargeFiles::requestServes(2, overV1));
    QVERIFY(!Air::LargeFiles::requestServes(2, Air::LargeFiles::v1GroupCapBytes));
}

/**
 * KHANDAQ (X-5, docs/LARGE-FILES.md section 2): a file of ours of one packet is kept for a member
 * who asks for it again, as a file of chunks is: in Khandaq Community a member keeps nothing of it
 * until a tap, and the tap asks. What goes then is a BEGIN and one chunk, read again from its path,
 * so its bytes are not kept, and one without a path is not kept at all. One of the history is kept
 * when asked for, as a file of chunks is.
 */
void TestCoreGroupFile::aFileOfOursOfOnePacketIsKeptForAMemberWhoAsks()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QByteArray chatId =
        core->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    const qint64 size = static_cast<qint64>(NGC_SINGLE_PKT_MAX_FILESIZE);
    const QString note = writeFile(QStringLiteral("note.txt"), size);
    const auto keeps = [&core](const QByteArray& fileId) {
        QMutexLocker ml{&core->coreLoopLock};
        return core->sentGroupFiles.contains(fileId);
    };
    const auto kept = [&core](const QByteArray& fileId) {
        QMutexLocker ml{&core->coreLoopLock};
        return core->sentGroupFiles.value(fileId);
    };

    // From the history, asked for by a member.
    const QByteArray fromHistory(32, 'n');
    core->restoreSentGroupFile(group, chatId, fromHistory, QStringLiteral("note.txt"), note, size);
    QVERIFY(keeps(fromHistory));
    QCOMPARE(kept(fromHistory).localPath, note);
    QCOMPARE(kept(fromHistory).size, size);
    QVERIFY(kept(fromHistory).data.isEmpty());
    QCOMPARE(Air::GroupFileQueue::chunkCount(size), 1);

    // As it went, whole in its packet: kept without its bytes.
    Core::OutgoingGroupFile went;
    went.group = group;
    went.chatId = chatId;
    went.fileName = QStringLiteral("note.txt");
    went.localPath = note;
    went.size = size;
    went.data = fileBytes(size);
    const QByteArray sent(32, 'w');
    {
        QMutexLocker ml{&core->coreLoopLock};
        core->keepSentGroupFile(sent, went, 1);
    }
    QVERIFY(keeps(sent));
    QVERIFY(kept(sent).data.isEmpty());
    QCOMPARE(kept(sent).localPath, note);
    // One handed over by the window without a path has nothing to give again.
    went.localPath.clear();
    const QByteArray pathless(32, 'p');
    {
        QMutexLocker ml{&core->coreLoopLock};
        core->keepSentGroupFile(pathless, went, 2);
    }
    QVERIFY(!keeps(pathless));
}

/**
 * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): a photo of ours of v1 in chunks waits
 * for the tail of its BEGIN, made from its picture, and its BEGIN carries it; a file has none. The
 * tail of a BEGIN of theirs is kept for its entry by its id; one whose kind is not that of the name
 * is not.
 */
void TestCoreGroupFile::aPhotoOfOursCarriesItsTailAndATailOfTheirsIsKept()
{
    Air::BeginTail::Kept::clear();
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    // A photo of 800 by 600 over one packet: noise does not compress.
    QImage photo(800, 600, QImage::Format_RGB32);
    quint32 seed = 11;
    for (int y = 0; y < photo.height(); ++y) {
        auto* const row = reinterpret_cast<QRgb*>(photo.scanLine(y));
        for (int x = 0; x < photo.width(); ++x) {
            seed = seed * 1664525u + 1013904223u;
            row[x] = qRgb(static_cast<int>(seed >> 24), static_cast<int>(seed >> 16) & 0xFF,
                          static_cast<int>(seed >> 8) & 0xFF);
        }
    }
    const QString path = dir.filePath(QStringLiteral("IMG_2041.png"));
    QVERIFY(photo.save(path));
    QVERIFY(QFileInfo(path).size() > static_cast<qint64>(NGC_SINGLE_PKT_MAX_FILESIZE));
    QByteArray queued;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("IMG_2041.png"), path, QString(),
                                        &queued));
    const auto inQueue = [&core](const QByteArray& id) {
        QMutexLocker ml{&core->coreLoopLock};
        return core->groupFileQueue.contains(id);
    };
    QTRY_VERIFY_WITH_TIMEOUT(inQueue(queued), 20000);
    const QByteArray begin =
        Core::groupFilePacket(queued, QStringLiteral("IMG_2041.png"), path, -1,
                              Air::LargeFiles::versionV1, QByteArray(), QByteArray());
    QVERIFY(begin.size() > Air::BeginTail::beginV1Length);
    const Air::BeginTail::Tail ours = Air::BeginTail::of(begin);
    QVERIFY(ours.valid);
    QCOMPARE(ours.kind, Air::LargeFiles::TheirKind::Photo);
    QCOMPARE(ours.shape, QSize(800, 600));
    QVERIFY(Air::BeginTail::posterDrawn(ours.poster));
    // A file goes at once, its BEGIN as before.
    const QString notes = sparseFile(QStringLiteral("notes.pdf"), 3 * payload);
    QByteArray file;
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("notes.pdf"), notes, QString(),
                                        &file));
    QVERIFY(inQueue(file));
    const QByteArray fileBegin =
        Core::groupFilePacket(file, QStringLiteral("notes.pdf"), notes, -1,
                              Air::LargeFiles::versionV1, QByteArray(), QByteArray());
    QCOMPARE(fileBegin.size(), static_cast<int>(NGC_FILE_BEGIN_SIZE));
    // A file chosen right after a photo waits for the photo's tail: the order of a send stays.
    QByteArray second;
    QByteArray after;
    {
        QMutexLocker ml{&core->coreLoopLock};
        QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("IMG_2042.png"), path, QString(),
                                            &second));
        QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("notes.pdf"), notes, QString(),
                                            &after));
        const QList<Core::TailWait> waits = core->groupFileTails.value(group);
        QCOMPARE(waits.size(), 2);
        QCOMPARE(waits.at(0).fileId, second);
        QCOMPARE(waits.at(1).fileId, after);
        QVERIFY(waits.at(1).ready);
        QVERIFY(!core->groupFileQueue.contains(after));
    }
    QTRY_VERIFY_WITH_TIMEOUT(inQueue(second) && inQueue(after), 20000);
    {
        QMutexLocker ml{&core->coreLoopLock};
        QVERIFY(!core->groupFileTails.contains(group));
    }

    // Theirs: the tail of a BEGIN is kept by its id before its entry is made.
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    const QByteArray poster = ours.poster;
    const QByteArray tail = Air::BeginTail::write(Air::LargeFiles::TheirKind::Video,
                                                  QSize(1920, 1080), 3723000, poster);
    const QByteArray videoId(32, 'd');
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    hand(*core, group, peer, beginPacket(videoId, QStringLiteral("lesson.mp4"), 3 * payload) + tail,
         false);
    QCOMPARE(started.count(), 1);
    const Air::BeginTail::Tail kept = Air::BeginTail::Kept::of(videoId);
    QVERIFY(kept.valid);
    QCOMPARE(kept.shape, QSize(1920, 1080));
    QCOMPARE(kept.durationMs, qint64(3723000));
    QCOMPARE(kept.poster, poster);
    // A video's tail on a file of another kind says nothing.
    const QByteArray pdfId(32, 'e');
    hand(*core, group, peer, beginPacket(pdfId, QStringLiteral("notes.pdf"), 3 * payload) + tail,
         false);
    QVERIFY(!Air::BeginTail::Kept::of(pdfId).valid);
    Air::BeginTail::Kept::clear();
}

namespace {
/** KHANDAQ (GRP-24): a case of tools/large-files/large_file_vectors.json. */
QJsonObject largeFileVector(const char* name)
{
    QFile file(QStringLiteral(KHANDAQ_LARGE_FILE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object().value(QLatin1String(name)).toObject();
}

qint64 numberIn(const QJsonObject& object, const char* name)
{
    return static_cast<qint64>(object.value(QLatin1String(name)).toDouble());
}

QByteArray hexIn(const QJsonObject& object, const char* name)
{
    return QByteArray::fromHex(object.value(QLatin1String(name)).toString().toLatin1());
}

/** The created a packet that starts a file says, in seconds. */
quint32 createdIn(const QByteArray& packet)
{
    return qFromBigEndian<quint32>(packet.constData() + Air::LargeFiles::createdOffset);
}
} // namespace

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): every packet that starts a file of ours says
 * when its row says it was sent, byte for byte as the vectors (singleCreated, beginCreated) lay it
 * out: its 0x11, its BEGIN, a BEGIN to a member who asked; the same time in the BEGIN of the file
 * when it goes, when it is sent again under its id and when the history gives it back after a
 * restart, never the moment a packet goes.
 */
void TestCoreGroupFile::everyPacketThatStartsAFileOfOursSaysTheTimeOfItsRow()
{
    const QJsonObject single = largeFileVector("singleCreated");
    const QJsonObject begin = largeFileVector("beginCreated");
    QVERIFY2(!single.isEmpty() && !begin.isEmpty(), KHANDAQ_LARGE_FILE_VECTORS);
    Core::OutgoingGroupFile voice;
    voice.fileName = single.value(QStringLiteral("name")).toString();
    voice.data = hexIn(single, "dataHex");
    voice.size = voice.data.size();
    voice.sentMs = numberIn(single, "sentMs");
    QCOMPARE(Core::groupFileSingleOf(voice, hexIn(single, "msgIdHex")).toHex(),
             single.value(QStringLiteral("expectHex")).toString().toLatin1());

    Core::OutgoingGroupFile lesson;
    lesson.fileName = begin.value(QStringLiteral("name")).toString();
    lesson.size = numberIn(begin, "size");
    lesson.version = 1;
    lesson.sentMs = numberIn(begin, "sentMs");
    const QByteArray lessonId = hexIn(begin, "msgIdHex");
    const QByteArray lessonBegin = Core::groupFileBeginOf(lesson, lessonId);
    // Its 315 bytes; a tail of section 11.3 a test before kept for this id may follow them.
    QCOMPARE(lessonBegin.left(static_cast<int>(NGC_FILE_BEGIN_SIZE)).toHex(),
             begin.value(QStringLiteral("expectHex")).toString().toLatin1());
    Core::GroupFileResend asked;
    asked.fileId = lessonId;
    asked.fileName = lesson.fileName;
    asked.size = lesson.size;
    asked.version = 1;
    asked.sentMs = lesson.sentMs;
    QCOMPARE(Core::groupFileBeginOf(asked), lessonBegin);
    // The static packets the tests read say the same.
    const QString voicePath = dir.filePath(QStringLiteral("created-voice.opus"));
    {
        QFile out(voicePath);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QCOMPARE(out.write(voice.data), static_cast<qint64>(voice.data.size()));
    }
    QCOMPARE(Core::groupFilePackets(hexIn(single, "msgIdHex"), voice.fileName, voicePath,
                                    voice.sentMs),
             QList<QByteArray>{Core::groupFileSingleOf(voice, hexIn(single, "msgIdHex"))});

    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    const QByteArray chatId = core->getGroupPersistentId(static_cast<uint32_t>(group)).getByteArray();
    QSignalSpy started(core.get(), &Core::groupFileSendStarted);
    // A file chosen now: its entry and its packets say when it was chosen.
    const QString talk = writeFile(QStringLiteral("created-talk.m4a"), 2 * payload);
    QByteArray queued;
    const qint64 before = QDateTime::currentMSecsSinceEpoch();
    QVERIFY(core->sendGroupFileFromPath(group, QStringLiteral("talk.m4a"), talk, QString(),
                                        &queued));
    const qint64 after = QDateTime::currentMSecsSinceEpoch();
    QCOMPARE(started.count(), 1);
    const qint64 chosen = started.at(0).at(6).toLongLong();
    QVERIFY(chosen >= before && chosen <= after);
    {
        QMutexLocker ml{&core->coreLoopLock};
        const Core::OutgoingGroupFile& send = core->outgoingGroupFiles[queued];
        QCOMPARE(send.sentMs, chosen);
        QCOMPARE(createdIn(Core::groupFileBeginOf(send, queued)), Air::LargeFiles::createdOf(chosen));
    }
    // Sent again under its id an hour after its row: the time of the row.
    const qint64 anHourAgo = before - 3600 * 1000;
    const QString again = writeFile(QStringLiteral("created-again.m4a"), 2 * payload);
    const QByteArray againId(32, '\x5a');
    QVERIFY(core->queueGroupAlbumItem(group, QStringLiteral("again.m4a"), again, QString(), againId,
                                      anHourAgo));
    QCOMPARE(started.count(), 2);
    QCOMPARE(started.at(1).at(6).toLongLong(), anHourAgo);
    {
        QMutexLocker ml{&core->coreLoopLock};
        const Core::OutgoingGroupFile& send = core->outgoingGroupFiles[againId];
        QCOMPARE(createdIn(Core::groupFileBeginOf(send, againId)),
                 Air::LargeFiles::createdOf(anHourAgo));
    }
    // Given back by the history after a restart, for a member who asks for it: the time of its row.
    const QString kept = writeFile(QStringLiteral("created-kept.m4a"), 2 * payload);
    const QByteArray keptId(32, '\x6b');
    core->restoreSentGroupFile(group, chatId, keptId, QStringLiteral("kept.m4a"), kept, 2 * payload,
                               QString(), anHourAgo);
    {
        QMutexLocker ml{&core->coreLoopLock};
        QVERIFY(core->sentGroupFiles.contains(keptId));
        QCOMPARE(core->sentGroupFiles.value(keptId).sentMs, anHourAgo);
        QCOMPARE(createdIn(Core::groupFileBeginOf(core->sentGroupFiles.value(keptId), keptId)),
                 Air::LargeFiles::createdOf(anHourAgo));
    }
}

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a member is told with when its first
 * packet says it was sent, never later than it came (sentMs): from its 0x11, from its BEGIN, from
 * one that waits for a tap; 0 for a packet that says none, and a clock of the sender's that runs
 * ahead is taken as now.
 */
void TestCoreGroupFile::aFileOfAMemberSaysWhenItWasSentNeverAfterItCame()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Files"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    Tox_Err_Group_Self_Query selfError;
    const uint32_t peer =
        tox_group_self_get_peer_id(core->getTox(), static_cast<uint32_t>(group), &selfError) + 1;
    QSignalSpy received(core.get(), &Core::groupFileReceived);
    QSignalSpy started(core.get(), &Core::groupFileArrivalStarted);
    QSignalSpy waits(core.get(), &Core::groupFileWaitsTap);
    const qint64 sentSeconds = QDateTime::currentSecsSinceEpoch() - 71 * 60;
    const auto said = [](QByteArray packet, qint64 seconds) {
        qToBigEndian(static_cast<quint32>(seconds), packet.data() + Air::LargeFiles::createdOffset);
        return packet;
    };

    hand(*core, group, peer,
         said(filePacket(QByteArray(32, 'a'), QStringLiteral("voice.opus"), fileBytes(6)),
              sentSeconds),
         false);
    QCOMPARE(received.count(), 1);
    QCOMPARE(received.at(0).at(8).toLongLong(), sentSeconds * 1000);
    hand(*core, group, peer,
         said(beginPacket(QByteArray(32, 'b'), QStringLiteral("talk.m4a"), 3 * payload), sentSeconds),
         false);
    QCOMPARE(started.count(), 1);
    QCOMPARE(started.at(0).at(5).toLongLong(), sentSeconds * 1000);
    // An older sender's 0 says no time.
    hand(*core, group, peer, filePacket(QByteArray(32, 'c'), QStringLiteral("old.txt"), fileBytes(9)),
         false);
    QCOMPARE(received.count(), 2);
    QCOMPARE(received.at(1).at(8).toLongLong(), qint64{0});
    // A sender's clock ten minutes ahead: never later than it came.
    const qint64 before = QDateTime::currentMSecsSinceEpoch();
    hand(*core, group, peer,
         said(beginPacket(QByteArray(32, 'd'), QStringLiteral("ahead.m4a"), 3 * payload),
              QDateTime::currentSecsSinceEpoch() + 600),
         false);
    QCOMPARE(started.count(), 2);
    const qint64 ahead = started.at(1).at(5).toLongLong();
    QVERIFY(ahead >= before && ahead <= QDateTime::currentMSecsSinceEpoch());
    // One left to a tap says it too.
    core->setGroupFileRule(Air::AttachmentMode::Never, Air::smallAttachmentDefault);
    hand(*core, group, peer,
         said(filePacket(QByteArray(32, 'e'), QStringLiteral("note.pdf"), fileBytes(1000)),
              sentSeconds),
         false);
    QCOMPARE(waits.count(), 1);
    QCOMPARE(waits.at(0).at(5).toLongLong(), sentSeconds * 1000);
}

QTEST_GUILESS_MAIN(TestCoreGroupFile)
#include "coregroupfile_test.moc"
