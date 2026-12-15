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

// KHANDAQ (task 14): the numbers of docs/LARGE-FILES.md (Air::LargeFiles) against every vector of
// tools/large-files/large_file_vectors.json, read where the repository keeps it, as Android's
// LargeFileRulesTest reads it. The cases of automatic download on a computer are airpreferences'.

#include "src/model/air/airlargefiles.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airgroupfilequeue.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airpreferences.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QImageReader>
#include <QtTest/QtTest>

#ifndef KHANDAQ_LARGE_FILE_VECTORS
#error "KHANDAQ_LARGE_FILE_VECTORS names tools/large-files/large_file_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air::LargeFiles;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_LARGE_FILE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray cases(const QString& name)
{
    const QJsonArray all = vectors().value(name).toArray();
    // Every section has cases; one that is gone or empty is a vectors file not read.
    if (all.isEmpty()) {
        qWarning() << "no cases of" << name << "in" << KHANDAQ_LARGE_FILE_VECTORS;
    }
    return all;
}

qint64 numberIn(const QJsonObject& object, const QString& name)
{
    return static_cast<qint64>(object.value(name).toDouble());
}

QString verdictName(Verdict verdict)
{
    switch (verdict) {
    case Verdict::Empty:
        return QStringLiteral("empty");
    case Verdict::TooLarge:
        return QStringLiteral("tooLarge");
    case Verdict::Send:
        return QStringLiteral("send");
    case Verdict::V1:
        return QStringLiteral("v1");
    case Verdict::V2:
        return QStringLiteral("v2");
    }
    return QString();
}

/** The words of a time as the vectors write them: ["minutes", 16], ["hoursMinutes", 9, 6]. */
QJsonArray wordsOf(const EtaWords& words)
{
    switch (words.kind) {
    case EtaWords::Kind::LessThanMinute:
        return QJsonArray{QStringLiteral("lessThanMinute")};
    case EtaWords::Kind::Minutes:
        return QJsonArray{QStringLiteral("minutes"), static_cast<double>(words.minutes)};
    case EtaWords::Kind::HoursMinutes:
        return QJsonArray{QStringLiteral("hoursMinutes"), static_cast<double>(words.hours),
                          static_cast<double>(words.minutes)};
    case EtaWords::Kind::MoreThanDay:
        return QJsonArray{QStringLiteral("moreThanDay")};
    }
    return QJsonArray();
}
} // namespace

class TestAirLargeFiles : public QObject
{
    Q_OBJECT
private slots:
    void aFileOfTheirsBeforeItsBytesAndWhyItStopped();
    void anAvifIsAPhotoOnlyWhereThisComputerDecodesIt();
    void aHeicHeifOrWebpIsAPhotoOnlyWhereThisComputerDrawsIt();
    void constantsAreThoseOfTheVectors();
    void capsAreSaidInDecimalUnits();
    void verdicts();
    void chunks();
    void percent();
    void freeSpace();
    void ratesAndTimeLeft();
    void timeLeftInWords();
    void noticeIsHiddenOrShownLater();
    void requestsForMissingChunks();
    void beginV2IsWrittenAndRead();
    void beginV2RefusesWhatTheRulesRefuse();
    void longSend();
    void groupFilesStayAtTheV1CapWhileV2SendingIsOff();
    void aCancelAtOnceOfALargeFileIsTheirLimit();
    void aComputerTakesByItselfWhatItsChoiceAllows();
    void aComputerHasOneChoiceInItsOrderWithItsDefault();
    void aPersonAsksForAFileAgain();
    void anAskForAFileAgainWaitsForItsPerson();
    void aNoticeForOldMembersIsHiddenOnlyWhereItsFileCame();
    void aFileATapAskedForThatNeverCameSaysItsSenderDidNotSendIt();
    void aPassSaysItsTimeLeftFromThreeSecondsWhileItMoves();
    void anEntryIsDrawnTwiceASecondAndByItsClockOnlyOnScreen();
    void aLongSendIsPlannedByTheFilesThatGo();
    void theVersionOfAFileFollowsItsSizeAndTheSwitch();
    void theNoticesThatWentAreKeptAcrossARestart();
    void aSenderWritesTheSecondsOfItsRowAndAForwardItsOwnTime();
    void aReceiverReadsTheTimeOnlyFromThePacketsThatStartAFile();
};

/**
 * KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF photo (photo_*.avif, MEDIA-METADATA.md)
 * came as a file on every client. It is a photo where this computer decodes it (an image format
 * plugin for AVIF; Qt 5 has none of its own), a file with its name otherwise, never a box that
 * stays empty.
 */
namespace {
/** A computer that draws every photo format (as the vectors read). */
bool drawsEvery(const QString&)
{
    return true;
}

/** A computer with no image format plugin: the formats of every build alone. */
bool drawsTheBuiltIns(const QString& extension)
{
    static const QStringList builtIns{QStringLiteral("jpg"), QStringLiteral("jpeg"),
                                      QStringLiteral("png"), QStringLiteral("gif")};
    return builtIns.contains(extension);
}
} // namespace

void TestAirLargeFiles::anAvifIsAPhotoOnlyWhereThisComputerDecodesIt()
{
    using Air::LargeFiles::TheirKind;
    using Air::LargeFiles::kindBeforeBytes;
    const QString avif = QStringLiteral("photo_7f3a91c0.avif");
    QCOMPARE(kindBeforeBytes(avif, drawsEvery), TheirKind::Photo);
    QCOMPARE(kindBeforeBytes(QStringLiteral(" Holiday.AVIF "), drawsEvery), TheirKind::Photo);
    QCOMPARE(kindBeforeBytes(avif, drawsTheBuiltIns), TheirKind::File);
    QCOMPARE(kindBeforeBytes(QStringLiteral("notes.avif.txt"), drawsEvery), TheirKind::File);
    // This computer, as Qt says it here.
    const bool drawn = Air::LargeFiles::drawsPhoto(QStringLiteral("avif"));
    QCOMPARE(drawn, QImageReader::supportedImageFormats().contains(QByteArrayLiteral("avif")));
    QCOMPARE(kindBeforeBytes(avif), drawn ? TheirKind::Photo : TheirKind::File);
    // A name by its kind, as the push previews say it (docs/PUSH_PREVIEWS.md).
    QCOMPARE(Air::fileKindOf(QStringLiteral("photo_7f3a91c0.avif")), Air::FileKind::Photo);
}

/**
 * KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): a HEIC photo came as the line of a file on a Mac,
 * whose Qt reads it (qmacheif), while the phones showed it: the entry took png, jpg and gif alone.
 * A HEIC, a HEIF or a WebP is a photo where this computer draws it, before and after its bytes, a
 * file with its name where it does not (the Windows build has no image format plugin).
 */
void TestAirLargeFiles::aHeicHeifOrWebpIsAPhotoOnlyWhereThisComputerDrawsIt()
{
    using Air::LargeFiles::TheirKind;
    for (const QString& name :
         {QStringLiteral("IMG_0001.HEIC"), QStringLiteral("photo_9b0a4ceb.heic"),
          QStringLiteral("scan.heif"), QStringLiteral("sticker.webp")}) {
        QCOMPARE(Air::LargeFiles::kindBeforeBytes(name, drawsEvery), TheirKind::Photo);
        QCOMPARE(Air::LargeFiles::kindBeforeBytes(name, drawsTheBuiltIns), TheirKind::File);
    }
    for (const QString& name : {QStringLiteral("a.jpg"), QStringLiteral("b.JPEG"),
                                QStringLiteral("c.png"), QStringLiteral("d.gif")}) {
        QCOMPARE(Air::LargeFiles::kindBeforeBytes(name, drawsTheBuiltIns), TheirKind::Photo);
        QVERIFY(Air::LargeFiles::drawsPhotoNamed(name));
    }
    // This computer, as Qt says it here, before its bytes and once they are here.
    const QList<QByteArray> formats = QImageReader::supportedImageFormats();
    for (const QString& extension : {QStringLiteral("heic"), QStringLiteral("heif"),
                                     QStringLiteral("webp"), QStringLiteral("avif")}) {
        const bool read = formats.contains(extension.toLatin1());
        QCOMPARE(Air::LargeFiles::drawsPhoto(extension), read);
        QCOMPARE(Air::LargeFiles::drawsPhoto(extension.toUpper()), read);
        QCOMPARE(Air::LargeFiles::drawsPhotoNamed(QStringLiteral("photo.") + extension), read);
        QCOMPARE(Air::LargeFiles::kindBeforeBytes(QStringLiteral("photo.") + extension),
                 read ? TheirKind::Photo : TheirKind::File);
    }
#ifdef Q_OS_MACOS
    // The Mac's Qt reads HEIF and WebP (qmacheif, qwebp), as the build ships them.
    QVERIFY(Air::LargeFiles::drawsPhoto(QStringLiteral("heic")));
    QVERIFY(Air::LargeFiles::drawsPhoto(QStringLiteral("webp")));
#endif
    // Not a photo by its name: no picture, whatever Qt reads.
    QVERIFY(!Air::LargeFiles::drawsPhotoNamed(QStringLiteral("scan.tiff")));
    QVERIFY(!Air::LargeFiles::drawsPhotoNamed(QStringLiteral("notes.heic.txt")));
    QVERIFY(!Air::LargeFiles::drawsPhotoNamed(QStringLiteral(".heic")));
}

/**
 * KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a file of theirs before its bytes, by its
 * name, and the box it stands in; why one stopped, by the first that holds.
 */
void TestAirLargeFiles::aFileOfTheirsBeforeItsBytesAndWhyItStopped()
{
    const QJsonArray kinds = vectors().value(QStringLiteral("fileKind")).toArray();
    QVERIFY(kinds.size() >= 20);
    for (const QJsonValue& value : kinds) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        // The vectors are those of a client that draws every photo format
        // (aHeicHeifOrWebpIsAPhotoOnlyWhereThisComputerDrawsIt).
        const Air::LargeFiles::TheirKind kind = Air::LargeFiles::kindBeforeBytes(name, drawsEvery);
        const QString words = kind == Air::LargeFiles::TheirKind::Photo   ? QStringLiteral("photo")
                              : kind == Air::LargeFiles::TheirKind::Video ? QStringLiteral("video")
                                                                          : QStringLiteral("file");
        QCOMPARE(words, expect.value(QStringLiteral("kind")).toString());
        const QSize box = Air::LargeFiles::boxBeforeShape(kind);
        const QJsonValue want = expect.value(QStringLiteral("box"));
        if (want.isNull()) {
            QVERIFY2(box.isEmpty(), qPrintable(name));
        } else {
            QCOMPARE(box, QSize(want.toArray().at(0).toInt(), want.toArray().at(1).toInt()));
        }
    }
    const QJsonArray notes = vectors().value(QStringLiteral("stoppedNote")).toArray();
    QVERIFY(notes.size() >= 6);
    for (const QJsonValue& value : notes) {
        const QJsonObject one = value.toObject();
        const Air::LargeFiles::StoppedNote note = Air::LargeFiles::stoppedNote(
            one.value(QStringLiteral("byYou")).toBool(),
            one.value(QStringLiteral("appClosed")).toBool(),
            one.value(QStringLiteral("senderOnline")).toBool());
        using Note = Air::LargeFiles::StoppedNote;
        const QString words = note == Note::ByYou           ? QStringLiteral("byYou")
                              : note == Note::AppClosed     ? QStringLiteral("appClosed")
                              : note == Note::SenderOffline ? QStringLiteral("senderOffline")
                                                            : QStringLiteral("silence");
        QCOMPARE(words, one.value(QStringLiteral("expect")).toString());
    }
}

void TestAirLargeFiles::constantsAreThoseOfTheVectors()
{
    const QJsonObject constants = vectors().value(QStringLiteral("constants")).toObject();
    QVERIFY2(!constants.isEmpty(), KHANDAQ_LARGE_FILE_VECTORS);
    QCOMPARE(numberIn(constants, QStringLiteral("capBytes")), capBytes);
    QCOMPARE(numberIn(constants, QStringLiteral("v1GroupCapBytes")), v1GroupCapBytes);
    QCOMPARE(numberIn(constants, QStringLiteral("chunkPayload")), chunkPayload);
    QCOMPARE(numberIn(constants, QStringLiteral("noticeHoldMs")), noticeHoldMs);
    QCOMPARE(numberIn(constants, QStringLiteral("nackRequests")), static_cast<qint64>(nackRequests));
    QCOMPARE(numberIn(constants, QStringLiteral("nackWindowMs")), nackWindowMs);
    QCOMPARE(numberIn(constants, QStringLiteral("nackIndices")), static_cast<qint64>(nackIndices));
    QCOMPARE(constants.value(QStringLiteral("rateAlpha")).toDouble(), rateAlpha);
    QCOMPARE(numberIn(constants, QStringLiteral("etaAfterSeconds")), etaAfterSeconds);
    QCOMPARE(numberIn(constants, QStringLiteral("spaceMarginMinBytes")), spaceMarginMinBytes);
    QCOMPARE(numberIn(constants, QStringLiteral("voiceAutoBytes")), Air::voiceNoteByItselfBytes);
    QCOMPARE(numberIn(constants, QStringLiteral("longSendAskSeconds")), longSendAskSeconds);
    QCOMPARE(numberIn(constants, QStringLiteral("paceBytesPerSecond")),
             Air::UploadPace::bytesPerSecond);
    QCOMPARE(numberIn(constants, QStringLiteral("relayPaceBytesPerSecond")),
             Air::UploadPace::relayedBytesPerSecond);
    // The cap of the transport is the cap of the contract.
    QCOMPARE(static_cast<qint64>(KHANDAQ_MAX_FILE_TRANSFER_BYTES), capBytes);
}

void TestAirLargeFiles::capsAreSaidInDecimalUnits()
{
    for (const QJsonValue& row : cases(QStringLiteral("shownBytes"))) {
        const QJsonObject c = row.toObject();
        QCOMPARE(Air::shownLimitBytes(static_cast<std::uint64_t>(numberIn(c, QStringLiteral("cap")))),
                 numberIn(c, QStringLiteral("expect")));
    }
    // A person is told 2 GB, a group 200 MB while v2 sending is off.
    QCOMPARE(Air::fileLimitShownBytes, 2000LL * 1000 * 1000);
    QCOMPARE(Air::groupFileLimitShownBytes, 200LL * 1000 * 1000);
}

void TestAirLargeFiles::verdicts()
{
    const QJsonArray all = cases(QStringLiteral("verdicts"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        const qint64 size = numberIn(c, QStringLiteral("size"));
        const QJsonObject expect = c.value(QStringLiteral("expect")).toObject();
        QCOMPARE(verdictName(personVerdict(size)), expect.value(QStringLiteral("person")).toString());
        QCOMPARE(verdictName(groupVerdict(size)), expect.value(QStringLiteral("group")).toString());
    }
}

void TestAirLargeFiles::chunks()
{
    const QJsonArray all = cases(QStringLiteral("chunks"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        QCOMPARE(Air::LargeFiles::chunks(numberIn(c, QStringLiteral("size"))),
                 numberIn(c, QStringLiteral("expect")));
    }
}

void TestAirLargeFiles::percent()
{
    const QJsonArray all = cases(QStringLiteral("percent"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        QCOMPARE(static_cast<qint64>(Air::LargeFiles::percent(numberIn(c, QStringLiteral("done")),
                                                             numberIn(c, QStringLiteral("size")))),
                 numberIn(c, QStringLiteral("expect")));
    }
}

void TestAirLargeFiles::freeSpace()
{
    const QJsonArray all = cases(QStringLiteral("freeSpace"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        const qint64 size = numberIn(c, QStringLiteral("size"));
        const qint64 needed = numberIn(c, QStringLiteral("expect"));
        QCOMPARE(freeSpaceNeeded(size), needed);
        QVERIFY(hasRoom(size, needed));
        QVERIFY(!hasRoom(size, needed - 1));
    }
    // A room not known is no reason to refuse a file.
    QVERIFY(hasRoom(1000, -1));
    // The volume a file goes to is known before the file is.
    const qint64 free = freeBytesAt(QDir::temp().filePath(QStringLiteral("not/there/yet.bin")));
    QVERIFY(free > 0);
}

void TestAirLargeFiles::ratesAndTimeLeft()
{
    const QJsonArray rates = cases(QStringLiteral("rates"));
    QVERIFY(!rates.isEmpty());
    for (const QJsonValue& row : rates) {
        const QJsonObject c = row.toObject();
        RateMeter meter;
        QCOMPARE(meter.rate(), 0.0);
        const QJsonArray samples = c.value(QStringLiteral("samples")).toArray();
        const QJsonArray expect = c.value(QStringLiteral("expect")).toArray();
        for (int i = 0; i < samples.size(); ++i) {
            const double speed = meter.sample(static_cast<qint64>(samples.at(i).toDouble()));
            QVERIFY2(qAbs(speed - expect.at(i).toDouble()) < 1e-6, qPrintable(QString::number(speed)));
        }
    }
    const QJsonArray eta = cases(QStringLiteral("eta"));
    QVERIFY(!eta.isEmpty());
    for (const QJsonValue& row : eta) {
        const QJsonObject c = row.toObject();
        const qint64 seconds =
            etaSeconds(numberIn(c, QStringLiteral("size")), numberIn(c, QStringLiteral("done")),
                       c.value(QStringLiteral("rate")).toDouble(),
                       numberIn(c, QStringLiteral("elapsedSeconds")));
        const QJsonValue expect = c.value(QStringLiteral("expect"));
        QCOMPARE(seconds, expect.isNull() ? -1 : static_cast<qint64>(expect.toDouble()));
    }
}

void TestAirLargeFiles::timeLeftInWords()
{
    const QJsonArray all = cases(QStringLiteral("etaWords"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        QCOMPARE(wordsOf(etaWords(numberIn(c, QStringLiteral("seconds")))),
                 c.value(QStringLiteral("expect")).toArray());
    }
}

void TestAirLargeFiles::noticeIsHiddenOrShownLater()
{
    const QJsonArray all = cases(QStringLiteral("notice"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        const QJsonValue begin = c.value(QStringLiteral("beginAtMs"));
        const qint64 shownAt = noticeShownAtMs(numberIn(c, QStringLiteral("textAtMs")),
                                               begin.isNull() ? -1 : static_cast<qint64>(begin.toDouble()));
        const QJsonObject expect = c.value(QStringLiteral("expect")).toObject();
        if (expect.value(QStringLiteral("shown")).toBool()) {
            QCOMPARE(shownAt, numberIn(expect, QStringLiteral("atMs")));
        } else {
            QCOMPARE(shownAt, qint64{-1});
        }
    }
}

void TestAirLargeFiles::requestsForMissingChunks()
{
    const QJsonArray all = cases(QStringLiteral("nack"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        NackWindow window;
        QJsonArray answers;
        for (const QJsonValue& event : c.value(QStringLiteral("events")).toArray()) {
            const QJsonArray e = event.toArray();
            const qint64 at = static_cast<qint64>(e.at(0).toDouble());
            if (e.at(1).toString() == QLatin1String("progress")) {
                window.progress(at);
            } else {
                answers.append(window.request(at));
            }
        }
        QCOMPARE(answers, c.value(QStringLiteral("expect")).toArray());
    }
}

void TestAirLargeFiles::beginV2IsWrittenAndRead()
{
    const QJsonObject c = vectors().value(QStringLiteral("beginV2")).toObject();
    QVERIFY2(!c.isEmpty(), KHANDAQ_LARGE_FILE_VECTORS);
    const QByteArray msgId = QByteArray::fromHex(c.value(QStringLiteral("msgIdHex")).toString().toLatin1());
    const QByteArray sha = QByteArray::fromHex(c.value(QStringLiteral("sha256Hex")).toString().toLatin1());
    const QString notice = c.value(QStringLiteral("noticeText")).toString();
    const QByteArray hash = noticeHash(notice);
    QCOMPARE(hash.toHex(), c.value(QStringLiteral("expectNoticeHashHex")).toString().toLatin1());
    const QByteArray packet = beginV2(msgId, c.value(QStringLiteral("name")).toString(),
                                      numberIn(c, QStringLiteral("size")), sha, hash, 0);
    QCOMPARE(static_cast<qint64>(packet.size()), numberIn(c, QStringLiteral("expectLength")));
    QCOMPARE(packet.toHex(), c.value(QStringLiteral("expectHex")).toString().toLatin1());

    const BeginV2 read = parseBeginV2(packet);
    QVERIFY(read.valid);
    QCOMPARE(read.msgId, msgId);
    QCOMPARE(read.name, c.value(QStringLiteral("name")).toString());
    QCOMPARE(read.sizeBytes, numberIn(c, QStringLiteral("size")));
    QCOMPARE(read.chunks, Air::LargeFiles::chunks(read.sizeBytes));
    QCOMPARE(read.fileSha256, sha);
    QCOMPARE(read.noticeHash, hash);
    QCOMPARE(read.flags, quint32{0});

    // Bits of the flags not known are ignored.
    QByteArray flagged = packet;
    flagged[43] = '\x01';
    QVERIFY(parseBeginV2(flagged).valid);
    QCOMPARE(parseBeginV2(flagged).flags, quint32{1});
    // A name of more than 255 bytes is cut at 255, as v1 cuts it.
    const QString longName = QString(300, QLatin1Char('a'));
    QCOMPARE(parseBeginV2(beginV2(msgId, longName, 300000000, sha, hash, 0)).name, longName.left(255));
}

void TestAirLargeFiles::beginV2RefusesWhatTheRulesRefuse()
{
    const QByteArray id(32, '\x07');
    const QByteArray sha(32, '\x09');
    const QByteArray hash(8, '\x01');
    QVERIFY(parseBeginV2(beginV2(id, QStringLiteral("a"), capBytes, sha, hash, 0)).valid);
    QVERIFY(!parseBeginV2(beginV2(id, QStringLiteral("a"), capBytes + 1, sha, hash, 0)).valid);
    QVERIFY(!parseBeginV2(beginV2(id, QStringLiteral("a"), 0, sha, hash, 0)).valid);
    QByteArray packet = beginV2(id, QStringLiteral("a"), 300000000, sha, hash, 0);
    QVERIFY(!parseBeginV2(packet.left(beginV2Length - 1)).valid);
    // A number of chunks that does not match the size.
    QByteArray chunksOff = packet;
    chunksOff[314] = static_cast<char>(chunksOff.at(314) + 1);
    QVERIFY(!parseBeginV2(chunksOff).valid);
    // Another chunk payload.
    QByteArray payloadOff = packet;
    payloadOff[310] = static_cast<char>(payloadOff.at(310) + 1);
    QVERIFY(!parseBeginV2(payloadOff).valid);
    // A BEGIN of v1 is no v2 BEGIN.
    QByteArray v1 = packet;
    v1[6] = '\x01';
    QVERIFY(!parseBeginV2(v1).valid);
}

void TestAirLargeFiles::longSend()
{
    // KHANDAQ (task 24, D2): a send asks by the time it takes, vectors longSendAsk.
    const QJsonArray all = cases(QStringLiteral("longSendAsk"));
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& row : all) {
        const QJsonObject c = row.toObject();
        const QJsonObject expect = c.value(QStringLiteral("expect")).toObject();
        const qint64 size = numberIn(c, QStringLiteral("size"));
        const int members = static_cast<int>(numberIn(c, QStringLiteral("members")));
        const bool relayed = c.value(QStringLiteral("relayed")).toBool();
        const qint64 seconds = longSendSeconds(size, members, relayed);
        QCOMPARE(seconds, numberIn(expect, QStringLiteral("seconds")));
        QCOMPARE(longSendAsks(seconds), expect.value(QStringLiteral("ask")).toBool());
        QCOMPARE(wordsOf(etaWords(seconds)), expect.value(QStringLiteral("words")).toArray());
        // The plan of a send of that size asks the same.
        const LongSendPlan plan = longSendPlan({size}, capBytes, capBytes);
        QCOMPARE(plan.asks(members, relayed), expect.value(QStringLiteral("ask")).toBool());
    }
}

void TestAirLargeFiles::groupFilesStayAtTheV1CapWhileV2SendingIsOff()
{
    // Section 3: v2 goes and comes in one release; until then no group file over 200 MiB goes.
    QVERIFY(!groupV2Send);
    QCOMPARE(groupSendCapBytes, v1GroupCapBytes);
    QCOMPARE(groupSendCap(true), capBytes);
    QCOMPARE(v1GroupCapBytes, 200LL * 1024 * 1024);
}

/**
 * Section 8: an earlier Android cancels a file of 200 MiB or more at its offer. Only such a cancel,
 * before an accept and a byte and within 10 s of the offer, says their Khandaq's limit; any other
 * is the person's own.
 */
void TestAirLargeFiles::aCancelAtOnceOfALargeFileIsTheirLimit()
{
    const qint64 offered = 1700000000000;
    const qint64 large = v1GroupCapBytes;
    QVERIFY(cancelledByTheirLimit(large, false, 0, offered, offered));
    QVERIFY(cancelledByTheirLimit(capBytes, false, 0, offered, offered + theirLimitCancelMs));
    // A file every Khandaq takes is cancelled by the person.
    QVERIFY(!cancelledByTheirLimit(large - 1, false, 0, offered, offered + 100));
    // Accepted, a byte gone, too late, or an offer not known.
    QVERIFY(!cancelledByTheirLimit(large, true, 0, offered, offered + 100));
    QVERIFY(!cancelledByTheirLimit(large, false, 1, offered, offered + 100));
    QVERIFY(!cancelledByTheirLimit(large, false, 0, offered, offered + theirLimitCancelMs + 1));
    QVERIFY(!cancelledByTheirLimit(large, false, 0, -1, offered));
    // A clock that went back.
    QVERIFY(!cancelledByTheirLimit(large, false, 0, offered, offered - 1));
}

/**
 * KHANDAQ (SET-10, section 2, "The choice", vectors downloadChoice): one choice of a computer, for a person's file and
 * a group file alike: Never, Small files, Always as the settings page shows them, Small files by default with its size
 * at 200 MB, a field of 1 to 4000 MB of 1,000,000 bytes.
 */
void TestAirLargeFiles::aComputerHasOneChoiceInItsOrderWithItsDefault()
{
    const QJsonObject computer =
        vectors().value(QStringLiteral("downloadChoice")).toObject().value(QStringLiteral("computer")).toObject();
    const QJsonArray choices = computer.value(QStringLiteral("choices")).toArray();
    const auto modeOf = [](const QString& word) {
        return word == QLatin1String("never")   ? Air::AttachmentMode::Never
               : word == QLatin1String("small") ? Air::AttachmentMode::Small
                                                : Air::AttachmentMode::Always;
    };
    QCOMPARE(choices.size(), 3);
    for (int i = 0; i < choices.size(); ++i) {
        QVERIFY(Air::attachmentModesInOrder[i] == modeOf(choices.at(i).toString()));
    }
    QVERIFY(Air::attachmentMode(Air::autoSaveDefault, Air::smallAttachmentDefault)
            == modeOf(computer.value(QStringLiteral("default")).toString()));
    QCOMPARE(Air::smallAttachmentDefault,
             static_cast<qint64>(computer.value(QStringLiteral("smallDefaultBytes")).toDouble()));
    QCOMPARE(Air::smallAttachmentMinMegabytes, computer.value(QStringLiteral("smallMinMegabytes")).toInt());
    QCOMPARE(Air::smallAttachmentMaxMegabytes, computer.value(QStringLiteral("smallMaxMegabytes")).toInt());
    QCOMPARE(Air::bytesPerMegabyte, static_cast<qint64>(computer.value(QStringLiteral("megabyteBytes")).toDouble()));
}

/**
 * Section 2, "Automatic download": the cases of a computer, a person's file and a group file alike
 * (KHANDAQ inbox #106: the desktop wrote every group file as it came). The phone's are Android's
 * and iOS's.
 */
void TestAirLargeFiles::aComputerTakesByItselfWhatItsChoiceAllows()
{
    int computer = 0;
    for (const QJsonValue& row : cases(QStringLiteral("autoDownload"))) {
        const QJsonObject c = row.toObject();
        if (c.value(QStringLiteral("device")).toString() != QLatin1String("computer")) {
            continue;
        }
        ++computer;
        const QString choice = c.value(QStringLiteral("choice")).toString();
        const Air::AttachmentMode mode = choice == QLatin1String("never")
                                             ? Air::AttachmentMode::Never
                                             : choice == QLatin1String("small")
                                                   ? Air::AttachmentMode::Small
                                                   : Air::AttachmentMode::Always;
        const AutoDownload got = computerAutoDownload(
            mode, numberIn(c, QStringLiteral("limit")), numberIn(c, QStringLiteral("size")),
            c.value(QStringLiteral("voice")).toBool(), c.value(QStringLiteral("community")).toBool());
        const QString expect = c.value(QStringLiteral("expect")).toString();
        const QString said = got == AutoDownload::Auto  ? QStringLiteral("auto")
                             : got == AutoDownload::Tap ? QStringLiteral("tap")
                                                        : QStringLiteral("refuse");
        QVERIFY2(said == expect, QJsonDocument(c).toJson(QJsonDocument::Compact).constData());
    }
    QVERIFY(computer >= 7);
    // Empty and over the cap are refused at the offer; a voice note over 4 MiB is a file.
    QCOMPARE(computerAutoDownload(Air::AttachmentMode::Always, 0, 0, false, false),
             AutoDownload::Refuse);
    QCOMPARE(computerAutoDownload(Air::AttachmentMode::Always, 0, capBytes + 1, false, false),
             AutoDownload::Refuse);
    QCOMPARE(computerAutoDownload(Air::AttachmentMode::Never, 0, voiceAutoBytes + 1, true, false),
             AutoDownload::Tap);
    QCOMPARE(voiceAutoBytes, Air::voiceNoteByItselfBytes);
}

/**
 * KHANDAQ (inbox #106, section 10): the ask for a file again, what the sender answers and how
 * often, against the vectors reofferPacket, reofferParse, reofferServes and reofferBudget.
 */
void TestAirLargeFiles::aPersonAsksForAFileAgain()
{
    const QJsonObject all = vectors();
    const QJsonObject constants = all.value(QStringLiteral("constants")).toObject();
    QCOMPARE(numberIn(constants, QStringLiteral("reofferPacketId")),
             static_cast<qint64>(reofferPacketId));
    QCOMPARE(numberIn(constants, QStringLiteral("reofferFileGapMs")), reofferFileGapMs);
    QCOMPARE(numberIn(constants, QStringLiteral("reofferWindowMs")), reofferWindowMs);
    QCOMPARE(numberIn(constants, QStringLiteral("reofferWindowMax")),
             static_cast<qint64>(reofferWindowMax));
    QCOMPARE(numberIn(constants, QStringLiteral("reofferWaitMs")), reofferWaitMs);

    const QJsonObject packet = all.value(QStringLiteral("reofferPacket")).toObject();
    const QByteArray fileId =
        QByteArray::fromHex(packet.value(QStringLiteral("fileIdHex")).toString().toLatin1());
    QCOMPARE(reofferPacket(fileId).toHex(),
             packet.value(QStringLiteral("expectHex")).toString().toLatin1());
    QVERIFY(reofferPacket(fileId.left(31)).isEmpty());

    const QJsonArray parses = cases(QStringLiteral("reofferParse"));
    QVERIFY(!parses.isEmpty());
    for (const QJsonValue& row : parses) {
        const QJsonObject c = row.toObject();
        const QByteArray bytes =
            QByteArray::fromHex(c.value(QStringLiteral("hex")).toString().toLatin1());
        const QByteArray got = parseReoffer(reinterpret_cast<const uint8_t*>(bytes.constData()),
                                            static_cast<size_t>(bytes.size()));
        const QJsonValue expect = c.value(QStringLiteral("expect"));
        QCOMPARE(got.toHex(), expect.isNull() ? QByteArray() : expect.toString().toLatin1());
    }

    const QJsonArray serves = cases(QStringLiteral("reofferServes"));
    QVERIFY(serves.size() >= 7);
    for (const QJsonValue& row : serves) {
        const QJsonObject c = row.toObject();
        const auto flag = [&c](const char* name) { return c.value(QLatin1String(name)).toBool(); };
        QCOMPARE(reofferServes(flag("offeredToThem"), flag("here"), flag("same"),
                               flag("cancelledHere"), flag("friend"), flag("deletedHere")),
                 flag("expect"));
    }

    const QJsonArray budgets = cases(QStringLiteral("reofferBudget"));
    QVERIFY(!budgets.isEmpty());
    for (const QJsonValue& row : budgets) {
        const QJsonObject c = row.toObject();
        ReofferBudget budget;
        QJsonArray answers;
        for (const QJsonValue& event : c.value(QStringLiteral("events")).toArray()) {
            const QJsonArray e = event.toArray();
            answers.append(budget.answer(e.at(1).toString().toUtf8(),
                                         static_cast<qint64>(e.at(0).toDouble())));
        }
        QCOMPARE(answers, c.value(QStringLiteral("expect")).toArray());
    }
}

/**
 * KHANDAQ (inbox #106, section 10): the asker's side. An ask goes once, while its person is online;
 * one no offer answered in reofferWaitMs is said once; an offer of it later is still taken; a tap
 * asks once more.
 */
void TestAirLargeFiles::anAskForAFileAgainWaitsForItsPerson()
{
    const QByteArray video(32, '\x0a');
    const QByteArray photo(32, '\x0b');
    ReofferAsks asks;
    QVERIFY(asks.isEmpty());
    asks.ask(video);
    asks.ask(photo);
    // The person is away: nothing went, and nothing is said however long it waits.
    QCOMPARE(asks.due(), (QVector<QByteArray>{video, photo}));
    QVERIFY(asks.unanswered(10 * reofferWaitMs).isEmpty());

    // Both went at 1000; the photo is offered before the wait ends, the video is not.
    asks.went(video, 1000);
    asks.went(photo, 1000);
    QVERIFY(asks.due().isEmpty());
    QVERIFY(asks.take(photo));
    QVERIFY(!asks.take(photo));
    QVERIFY(asks.unanswered(1000 + reofferWaitMs - 1).isEmpty());
    QCOMPARE(asks.unanswered(1000 + reofferWaitMs), QVector<QByteArray>{video});
    // Said once; an offer of it later is still taken.
    QVERIFY(asks.unanswered(1000 + 2 * reofferWaitMs).isEmpty());
    QVERIFY(!asks.isEmpty());

    // A tap asks once more, and its wait starts again.
    asks.ask(video);
    QCOMPARE(asks.due(), QVector<QByteArray>{video});
    asks.went(video, 100000);
    QVERIFY(asks.unanswered(100000 + reofferWaitMs - 1).isEmpty());
    QCOMPARE(asks.unanswered(100000 + reofferWaitMs), QVector<QByteArray>{video});
    QVERIFY(asks.take(video));
    QVERIFY(asks.isEmpty());

    // A bound: past the limit the oldest ask goes.
    for (int i = 0; i <= ReofferAsks::limit; ++i) {
        asks.ask(QByteArray(31, '\x01') + static_cast<char>(i));
    }
    // A copy of the limit: QCOMPARE takes a reference, which the constant of the class has no storage for.
    QCOMPARE(asks.due().size(), static_cast<int>(ReofferAsks::limit));
    QVERIFY(!asks.take(QByteArray(31, '\x01') + static_cast<char>(0)));
    QVERIFY(asks.take(QByteArray(31, '\x01') + static_cast<char>(ReofferAsks::limit)));
}

/**
 * KHANDAQ (task 14, desktop part 2, section 3): a group text that reads like the notice for old
 * members, an isolated name and "Khandaq", is hidden when the v2 BEGIN that named it came before it
 * or within 10 s after it, and shown 10 s after it came otherwise; any other text is shown at once.
 * A text history sync brings is hidden when its BEGIN came at any time, of this run or of one
 * before.
 */
void TestAirLargeFiles::aNoticeForOldMembersIsHiddenOnlyWhereItsFileCame()
{
    const QString notice = QStringLiteral("\u2068lecture.mp4\u2069 (1.2 GB): update Khandaq to get "
                                          "this file.");
    QVERIFY(looksLikeNotice(notice));
    QVERIFY(!looksLikeNotice(QStringLiteral("lecture.mp4 (1.2 GB): update Khandaq")));
    QVERIFY(!looksLikeNotice(QStringLiteral("\u2068lecture.mp4\u2069 (1.2 GB): update")));
    QVERIFY(!looksLikeNotice(QStringLiteral("\u2069lecture.mp4\u2068 Khandaq")));

    QStringList stored;
    NoticeBook book;
    book.store = [&stored](const QString& kept) { stored.append(kept); };
    book.storedHas = [&stored](const QString& asked) { return stored.contains(asked); };
    const QByteArray hash = noticeHash(notice);
    const QString key = noticeKey(QStringLiteral("AB12"), QStringLiteral("CD34"), hash);
    QCOMPARE(key, QStringLiteral("ab12|cd34|") + QString::fromLatin1(hash.toHex()));

    // No BEGIN yet: held, and shown once 10 s passed without one; a plain text never waits.
    QCOMPARE(book.textCame(key, notice, 1000), NoticeBook::Fate::Hold);
    QCOMPARE(book.release(key, 1000), NoticeBook::Fate::Show);
    QCOMPARE(book.textCame(key, QStringLiteral("Salam"), 1000), NoticeBook::Fate::Show);
    QCOMPARE(book.syncedTextCame(key, notice), NoticeBook::Fate::Show);

    // Its BEGIN within 10 s after it: hidden at the release; any text of it after its BEGIN at
    // once.
    book.beginCame(key, 11000);
    QCOMPARE(book.release(key, 1000), NoticeBook::Fate::Hide);
    QCOMPARE(book.textCame(key, notice, 12000), NoticeBook::Fate::Hide);
    QCOMPARE(book.syncedTextCame(key, notice), NoticeBook::Fate::Hide);
    QCOMPARE(stored, QStringList{key});
    // Its BEGIN more than 10 s after it: shown.
    const QString late = noticeKey(QStringLiteral("ab12"), QStringLiteral("ef56"), hash);
    book.beginCame(late, 11001);
    QCOMPARE(book.release(late, 1000), NoticeBook::Fate::Show);

    // A run after: the BEGIN of the run before still hides what history sync brings.
    NoticeBook next;
    next.storedHas = [&stored](const QString& asked) { return stored.contains(asked); };
    QCOMPARE(next.syncedTextCame(key, notice), NoticeBook::Fate::Hide);
    QCOMPARE(next.textCame(key, notice, 50000), NoticeBook::Fate::Hide);
}

void TestAirLargeFiles::aFileATapAskedForThatNeverCameSaysItsSenderDidNotSendIt()
{
    // Nothing of it came: its sender may hold it no more, or be away.
    QVERIFY(tellsNotSent(true, 0));
    // One that came in part, or whose hash was not its own, says so on its entry only.
    QVERIFY(!tellsNotSent(true, 1));
    QVERIFY(!tellsNotSent(true, Air::LargeFiles::v1GroupCapBytes + 1));
    // One that came by itself, without a tap, says nothing either.
    QVERIFY(!tellsNotSent(false, 0));
}

void TestAirLargeFiles::aPassSaysItsTimeLeftFromThreeSecondsWhileItMoves()
{
    const qint64 size = 100000000;
    TransferPass pass;
    QCOMPARE(pass.moving(0, 0, size).etaSeconds, qint64{-1});
    QCOMPARE(pass.moving(0, 0, size).bytesPerSecond, 0.0);
    // 1 MB a second: a speed from the first second, a time left only from the third.
    TransferPass::Figures figures = pass.moving(1000, 1000000, size);
    QCOMPARE(figures.bytesPerSecond, 1000000.0);
    QCOMPARE(figures.etaSeconds, qint64{-1});
    QCOMPARE(pass.moving(2000, 2000000, size).etaSeconds, qint64{-1});
    figures = pass.moving(3000, 3000000, size);
    QCOMPARE(figures.etaSeconds, qint64{97});
    // Two seconds with nothing are two samples of 0.
    figures = pass.moving(5000, 3000000, size);
    QCOMPARE(figures.bytesPerSecond, 1000000.0 * 0.7 * 0.7);
    // Long still, its speed under 1 kB/s: no time left, where a falling speed would grow it.
    figures = pass.moving(5000 + 30000, 3000000, size);
    QVERIFY(figures.bytesPerSecond < TransferPass::stillBytesPerSecond);
    QCOMPARE(figures.etaSeconds, qint64{-1});
    // A resume is a new pass: fewer bytes than before, or after it stopped.
    QCOMPARE(pass.moving(40000, 2000000, size).bytesPerSecond, 0.0);
    pass.moving(41000, 3000000, size);
    pass.moving(42000, 4000000, size);
    QVERIFY(pass.moving(43000, 5000000, size).etaSeconds >= 0);
    pass.stopped();
    QCOMPARE(pass.moving(44000, 5000000, size).etaSeconds, qint64{-1});
    QCOMPARE(pass.moving(45000, 6000000, size).etaSeconds, qint64{-1});
}

void TestAirLargeFiles::anEntryIsDrawnTwiceASecondAndByItsClockOnlyOnScreen()
{
    EntryRedraw redraw;
    // The bytes of its transfer: drawn at most twice a second.
    QVERIFY(redraw.bytesCame(0));
    redraw.drawn(0, true);
    QVERIFY(!redraw.bytesCame(499));
    QVERIFY(redraw.bytesCame(EntryRedraw::bytesEveryMs));
    // Off screen its clock does not run.
    QVERIFY(!redraw.ticks());
    QVERIFY(!redraw.tick(5000));
    // Back on screen, moving: drawn at once, then once a second while nothing draws it.
    QVERIFY(redraw.onScreen(true));
    redraw.drawn(100, true);
    QVERIFY(redraw.ticks());
    QVERIFY(!redraw.tick(1099));
    QVERIFY(redraw.tick(1100));
    QVERIFY(!redraw.onScreen(true));
    // Off screen again: nothing runs.
    QVERIFY(!redraw.onScreen(false));
    QVERIFY(!redraw.ticks());
    QVERIFY(!redraw.tick(9000));
    // A file that does not move has no clock, on screen or not.
    redraw.drawn(9000, false);
    QVERIFY(!redraw.onScreen(true));
    QVERIFY(!redraw.ticks());
    QVERIFY(!redraw.tick(20000));
}

void TestAirLargeFiles::aLongSendIsPlannedByTheFilesThatGo()
{
    // KHANDAQ (task 14, desktop part 2, section 3): a file over the group's cap, or of no size, is
    // refused by the send itself: it neither asks nor counts.
    const qint64 big = 600000000;
    LongSendPlan plan = longSendPlan({0, 1000, big, capBytes + 1}, capBytes, capBytes);
    QCOMPARE(plan.bytes, 1000 + big);
    QCOMPARE(plan.largest, big);
    QVERIFY(plan.asks(1, false));
    QVERIFY(plan.fitsPerson);
    // A file the group does not take is refused and asks nothing.
    plan = longSendPlan({big}, v1GroupCapBytes, capBytes);
    QCOMPARE(plan.bytes, qint64{0});
    QVERIFY(!plan.asks(1000, true));
    // KHANDAQ (task 24, D2): the files of a send count together, and so do the members: a video of
    // 155.1 MB goes to 3 members in under 15 minutes, to 4 it asks, and to one over a relay too;
    // so does a send of three files that alone would not.
    plan = longSendPlan({155100000}, v1GroupCapBytes, capBytes);
    QVERIFY(!plan.asks(3, false));
    QVERIFY(plan.asks(4, false));
    QVERIFY(plan.asks(1, true));
    plan = longSendPlan({60000000, 60000000, 60000000}, v1GroupCapBytes, capBytes);
    QVERIFY(!longSendPlan({60000000}, v1GroupCapBytes, capBytes).asks(7, false));
    QVERIFY(plan.asks(3, false));
    // Nobody online counts as one member, and a send of nothing never asks.
    QVERIFY(!longSendPlan({471859200}, capBytes, capBytes).asks(0, false));
    QVERIFY(longSendPlan({471859201}, capBytes, capBytes).asks(0, false));
    QVERIFY(!LongSendPlan{}.asks(1000, true));
    // One a personal chat does not take: the send offers no personal chat.
    plan = longSendPlan({big, capBytes + 1}, 2 * capBytes, capBytes);
    QVERIFY(plan.asks(1, false));
    QVERIFY(!plan.fitsPerson);
}

void TestAirLargeFiles::theVersionOfAFileFollowsItsSizeAndTheSwitch()
{
    // KHANDAQ (task 14, desktop part 2, section 3), as Android's versionOf and sendVersionOf.
    QCOMPARE(versionOf(v1GroupCapBytes), versionV1);
    QCOMPARE(versionOf(v1GroupCapBytes + 1), versionV2);
    QCOMPARE(sendVersionOf(v1GroupCapBytes, false), versionV1);
    QCOMPARE(sendVersionOf(v1GroupCapBytes + 1, false), quint8{0});
    QCOMPARE(sendVersionOf(v1GroupCapBytes + 1, true), versionV2);
    QCOMPARE(sendVersionOf(capBytes, true), versionV2);
    QCOMPARE(sendVersionOf(capBytes + 1, true), quint8{0});
    QCOMPARE(sendVersionOf(0, true), quint8{0});
    // A REQUEST is of the version of its file.
    QVERIFY(requestServes(versionV1, 1000));
    QVERIFY(!requestServes(versionV2, 1000));
    QVERIFY(requestServes(versionV2, v1GroupCapBytes + 1));
    QVERIFY(!requestServes(versionV1, v1GroupCapBytes + 1));
    QVERIFY(!requestServes(versionV1, 0));
}

void TestAirLargeFiles::theNoticesThatWentAreKeptAcrossARestart()
{
    // KHANDAQ (task 14, desktop part 2): Send again after a restart sends no second notice.
    const QDateTime now = QDateTime::currentDateTimeUtc();
    Air::LocalStore store;
    const QString sent = QString::fromLatin1(QByteArray(32, 's').toHex());
    QVERIFY(store.markNoticeSent(sent));
    QVERIFY(!store.markNoticeSent(sent));
    Air::LocalStore again;
    again.load(store.save(), now);
    QVERIFY(again.hasNoticeSent(sent));
    QVERIFY(!again.hasNoticeSent(QString::fromLatin1(QByteArray(32, 't').toHex())));
    // The newest are kept, hashed: the key itself is not in the store.
    QVERIFY(!store.save().contains(sent.toLatin1()));
    for (int i = 0; i < Air::LocalStore::noticeSentLimit; ++i) {
        again.markNoticeSent(QString::number(i));
    }
    QVERIFY(!again.hasNoticeSent(sent));
    QVERIFY(again.hasNoticeSent(QString::number(Air::LocalStore::noticeSentLimit - 1)));
}

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): createdWrite, what a sender writes in created
 * for the moment its row of the file is dated by: its whole seconds, 0 out of what four bytes hold;
 * a forward, a new row, the time of the forward, never of the file it forwards.
 */
void TestAirLargeFiles::aSenderWritesTheSecondsOfItsRowAndAForwardItsOwnTime()
{
    int cases = 0;
    for (const QJsonValue& value : vectors().value(QStringLiteral("createdWrite")).toArray()) {
        const QJsonObject c = value.toObject();
        const QString what = c.value(QStringLiteral("what")).toString();
        const quint32 created = static_cast<quint32>(numberIn(c, QStringLiteral("expectCreated")));
        QVERIFY2(createdOf(numberIn(c, QStringLiteral("sentMs"))) == created, qPrintable(what));
        if (!c.value(QStringLiteral("originalSentMs")).isNull()) {
            QVERIFY2(createdOf(numberIn(c, QStringLiteral("originalSentMs"))) != created,
                     qPrintable(what));
        }
        ++cases;
    }
    QCOMPARE(cases, 7);
    // Four bytes cut a second past what they hold to 1, and one before 1970 to 4294967295: no time
    // either (at the edges of the vectors, -1 ms and 2^32 s, the cut gives 0 even so).
    QCOMPARE(createdOf(-1000), quint32{0});
    QCOMPARE(createdOf(Q_INT64_C(4294967297000)), quint32{0});
}

/**
 * KHANDAQ (GRP-24): createdRead, the time a packet says a file was sent: a 01 11 with a byte of
 * file, a BEGIN of v1 of its 315 bytes or more; none from a CHUNK, a BEGIN of v2, a packet cut
 * short, another magic, or a 0.
 */
void TestAirLargeFiles::aReceiverReadsTheTimeOnlyFromThePacketsThatStartAFile()
{
    int cases = 0;
    for (const QJsonValue& value : vectors().value(QStringLiteral("createdRead")).toArray()) {
        const QJsonObject c = value.toObject();
        const QString what = c.value(QStringLiteral("what")).toString();
        const QByteArray packet = QByteArray::fromHex(c.value(QStringLiteral("hex")).toString().toLatin1());
        const qint64 sentMs = c.value(QStringLiteral("expectSentMs")).isNull()
                                  ? 0
                                  : numberIn(c, QStringLiteral("expectSentMs"));
        QVERIFY2(createdSentMs(packet) == sentMs, qPrintable(what));
        ++cases;
    }
    QCOMPARE(cases, 10);
    for (const char* name : {"singleCreated", "beginCreated"}) {
        const QJsonObject c = vectors().value(QLatin1String(name)).toObject();
        const QByteArray packet = QByteArray::fromHex(c.value(QStringLiteral("expectHex")).toString().toLatin1());
        QCOMPARE(createdSentMs(packet), numberIn(c, QStringLiteral("expectSentMs")));
        QCOMPARE(createdOf(numberIn(c, QStringLiteral("sentMs"))),
                 static_cast<quint32>(numberIn(c, QStringLiteral("expectCreated"))));
    }
}

QTEST_GUILESS_MAIN(TestAirLargeFiles)
#include "airlargefiles_test.moc"
