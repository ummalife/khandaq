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

#include "airlargefiles.h"
#include "src/model/air/airgroupfilequeue.h"
#include "src/model/air/airmedia.h"

#include <QCryptographicHash>
#include <QFile>
#include <QFileInfo>
#include <QImageReader>
#include <QStorageInfo>
#include <QtEndian>

#include <algorithm>
#include <cmath>
#include <iterator>
#include <limits>

namespace Air {
namespace LargeFiles {

namespace {
const char magic[6] = {'\x66', '\x77', '\x88', '\x11', '\x34', '\x35'};
constexpr quint8 pktSingle = 0x11;
constexpr quint8 pktBegin = 0x12;

qint64 ceilDiv(qint64 a, qint64 b)
{
    return (a + b - 1) / b;
}

void putU32(QByteArray& out, int at, quint32 value)
{
    qToBigEndian(value, reinterpret_cast<uchar*>(out.data() + at));
}

void putU64(QByteArray& out, int at, quint64 value)
{
    qToBigEndian(value, reinterpret_cast<uchar*>(out.data() + at));
}

quint32 readU32(const QByteArray& data, int at)
{
    return qFromBigEndian<quint32>(reinterpret_cast<const uchar*>(data.constData() + at));
}

quint64 readU64(const QByteArray& data, int at)
{
    return qFromBigEndian<quint64>(reinterpret_cast<const uchar*>(data.constData() + at));
}

/** The first n bytes of bytes, zero padded. */
QByteArray fitted(const QByteArray& bytes, int n)
{
    QByteArray out = bytes.left(n);
    out.append(QByteArray(n - out.size(), '\0'));
    return out;
}
} // namespace

Verdict personVerdict(qint64 sizeBytes)
{
    if (sizeBytes <= 0) {
        return Verdict::Empty;
    }
    return sizeBytes > capBytes ? Verdict::TooLarge : Verdict::Send;
}

Verdict groupVerdict(qint64 sizeBytes)
{
    if (sizeBytes <= 0) {
        return Verdict::Empty;
    }
    if (sizeBytes > capBytes) {
        return Verdict::TooLarge;
    }
    return sizeBytes <= v1GroupCapBytes ? Verdict::V1 : Verdict::V2;
}

qint64 chunks(qint64 sizeBytes)
{
    return ceilDiv(std::max<qint64>(0, sizeBytes), chunkPayload);
}

qint64 freeSpaceNeeded(qint64 sizeBytes)
{
    return sizeBytes + std::max(sizeBytes * 5 / 100, spaceMarginMinBytes);
}

bool hasRoom(qint64 sizeBytes, qint64 freeBytes)
{
    return sizeBytes <= 0 || freeBytes < 0 || freeBytes >= freeSpaceNeeded(sizeBytes);
}

qint64 freeBytesAt(const QString& path)
{
    if (path.isEmpty()) {
        return -1;
    }
    // A file that is not there yet is counted on the volume of its nearest folder that is. (QDir's
    // cdUp goes only to a folder that is there, so the path is walked up by its names.)
    const QFileInfo at(path);
    QString dir = at.isDir() ? at.absoluteFilePath() : at.absolutePath();
    while (!QFileInfo::exists(dir)) {
        const QString up = QFileInfo(dir).absolutePath();
        if (up == dir) {
            break;
        }
        dir = up;
    }
    const QStorageInfo storage(dir);
    if (!storage.isValid() || !storage.isReady()) {
        return -1;
    }
    return storage.bytesAvailable();
}

int percent(qint64 doneBytes, qint64 sizeBytes)
{
    if (sizeBytes <= 0) {
        return 0;
    }
    if (doneBytes >= sizeBytes) {
        return 100;
    }
    // done * 100 stays in a qint64 up to 92 PB.
    return static_cast<int>(std::min<qint64>(99, std::max<qint64>(0, doneBytes) * 100 / sizeBytes));
}

EtaWords etaWords(qint64 seconds)
{
    EtaWords words;
    if (seconds <= 45) {
        return words;
    }
    const qint64 minutes = (seconds + 30) / 60;
    if (minutes < 60) {
        words.kind = EtaWords::Kind::Minutes;
        words.minutes = std::max<qint64>(1, minutes);
    } else if (minutes < 24 * 60) {
        words.kind = EtaWords::Kind::HoursMinutes;
        words.hours = minutes / 60;
        words.minutes = minutes % 60;
    } else {
        words.kind = EtaWords::Kind::MoreThanDay;
    }
    return words;
}

qint64 etaSeconds(qint64 sizeBytes, qint64 doneBytes, double bytesPerSecond, qint64 elapsedSeconds)
{
    if (elapsedSeconds < etaAfterSeconds || bytesPerSecond <= 0.0) {
        return -1;
    }
    return static_cast<qint64>(
        std::ceil(static_cast<double>(std::max<qint64>(0, sizeBytes - doneBytes)) / bytesPerSecond));
}

double RateMeter::sample(qint64 bytesThisSecond)
{
    const double bytes = static_cast<double>(bytesThisSecond);
    speed = speed < 0.0 ? bytes : rateAlpha * bytes + (1.0 - rateAlpha) * speed;
    return speed;
}

double RateMeter::rate() const
{
    return std::max(0.0, speed);
}

TransferPass::Figures TransferPass::moving(qint64 nowMs, qint64 doneBytes, qint64 sizeBytes)
{
    if (!started || doneBytes < seenBytes || nowMs < seenAtMs) {
        started = true;
        startMs = nowMs;
        seenAtMs = nowMs;
        seenBytes = doneBytes;
        meter = RateMeter();
    }
    const qint64 gapMs = nowMs - seenAtMs;
    const qint64 seconds = gapMs / 1000;
    if (seconds >= 1) {
        const qint64 perSecond = std::llround(static_cast<double>(doneBytes - seenBytes) * 1000.0
                                              / static_cast<double>(gapMs));
        for (qint64 i = std::min<qint64>(seconds, mostSamplesAtOnce); i > 0; --i) {
            meter.sample(perSecond);
        }
        seenAtMs = nowMs;
        seenBytes = doneBytes;
    }
    Figures figures;
    figures.bytesPerSecond = meter.rate();
    figures.etaSeconds = figures.bytesPerSecond < stillBytesPerSecond
                             ? -1
                             : etaSeconds(sizeBytes, doneBytes, figures.bytesPerSecond,
                                          (nowMs - startMs) / 1000);
    return figures;
}

void TransferPass::stopped()
{
    started = false;
}

bool EntryRedraw::bytesCame(qint64 nowMs) const
{
    return drawnMs < 0 || nowMs - drawnMs >= bytesEveryMs || nowMs < drawnMs;
}

void EntryRedraw::drawn(qint64 nowMs, bool moving)
{
    drawnMs = nowMs;
    moves = moving;
}

bool EntryRedraw::onScreen(bool shown)
{
    const bool back = shown && !shownNow && moves;
    shownNow = shown;
    return back;
}

bool EntryRedraw::ticks() const
{
    return moves && shownNow;
}

bool EntryRedraw::tick(qint64 nowMs) const
{
    return ticks() && (nowMs - drawnMs >= stillEveryMs || nowMs < drawnMs);
}

qint64 noticeShownAtMs(qint64 textAtMs, qint64 beginAtMs)
{
    if (beginAtMs >= 0 && beginAtMs <= textAtMs + noticeHoldMs) {
        return -1;
    }
    return textAtMs + noticeHoldMs;
}

void NackWindow::progress(qint64 atMs)
{
    windowStartMs = atMs;
    sent.clear();
}

bool NackWindow::request(qint64 atMs)
{
    while (!sent.empty() && (sent.front() < windowStartMs || sent.front() <= atMs - nackWindowMs)) {
        sent.pop_front();
    }
    if (static_cast<int>(sent.size()) >= nackRequests) {
        return false;
    }
    sent.push_back(atMs);
    return true;
}

QByteArray fileSha256(const QString& path)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QByteArray();
    }
    QCryptographicHash hash(QCryptographicHash::Sha256);
    return hash.addData(&file) ? hash.result() : QByteArray();
}

QByteArray fileSha256(const QString& path, const std::atomic_bool& stop)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QByteArray();
    }
    constexpr qint64 piece = 4 * 1024 * 1024;
    QCryptographicHash hash(QCryptographicHash::Sha256);
    QByteArray buffer(static_cast<int>(piece), Qt::Uninitialized);
    while (!stop.load()) {
        const qint64 read = file.read(buffer.data(), piece);
        if (read < 0) {
            return QByteArray();
        }
        if (read == 0) {
            return file.atEnd() ? hash.result() : QByteArray();
        }
        hash.addData(buffer.constData(), static_cast<int>(read));
    }
    return QByteArray();
}

quint8 versionOf(qint64 sizeBytes)
{
    return sizeBytes > v1GroupCapBytes ? versionV2 : versionV1;
}

quint8 sendVersionOf(qint64 sizeBytes, bool v2Send)
{
    return sizeBytes < 1 || sizeBytes > groupSendCap(v2Send) ? 0 : versionOf(sizeBytes);
}

bool requestServes(quint8 requestVersion, qint64 sizeBytes)
{
    return sizeBytes > 0 && requestVersion == versionOf(sizeBytes);
}

bool looksLikeNotice(const QString& text)
{
    const int start = text.indexOf(QChar(0x2068));
    return start >= 0 && text.indexOf(QChar(0x2069)) > start
           && text.contains(QStringLiteral("Khandaq"));
}

bool tellsNotSent(bool askedByTap, quint64 bytesHere)
{
    return askedByTap && bytesHere == 0;
}

void NoticeBook::beginCame(const QString& key, qint64 atMs)
{
    if (begins.contains(key)) {
        return;
    }
    begins.insert(key, atMs);
    order.append(key);
    while (order.size() > remembered) {
        begins.remove(order.takeFirst());
    }
    if (store) {
        store(key);
    }
}

qint64 NoticeBook::beginAt(const QString& key) const
{
    const auto at = begins.constFind(key);
    if (at != begins.constEnd()) {
        return at.value();
    }
    return storedHas && storedHas(key) ? 0 : -1;
}

NoticeBook::Fate NoticeBook::textCame(const QString& key, const QString& text, qint64 atMs) const
{
    if (!looksLikeNotice(text)) {
        return Fate::Show;
    }
    return noticeShownAtMs(atMs, beginAt(key)) < 0 ? Fate::Hide : Fate::Hold;
}

NoticeBook::Fate NoticeBook::release(const QString& key, qint64 textAtMs) const
{
    return noticeShownAtMs(textAtMs, beginAt(key)) < 0 ? Fate::Hide : Fate::Show;
}

NoticeBook::Fate NoticeBook::syncedTextCame(const QString& key, const QString& text) const
{
    if (!looksLikeNotice(text)) {
        return Fate::Show;
    }
    return beginAt(key) >= 0 ? Fate::Hide : Fate::Show;
}

QString noticeKey(const QString& groupKey, const QString& senderKey, const QByteArray& noticeHash)
{
    return groupKey.toLower() + QLatin1Char('|') + senderKey.toLower() + QLatin1Char('|')
           + QString::fromLatin1(noticeHash.toHex());
}

QByteArray noticeHash(const QString& noticeText)
{
    return QCryptographicHash::hash(noticeText.toUtf8(), QCryptographicHash::Sha256)
        .left(noticeHashBytes);
}

QByteArray beginV2(const QByteArray& msgId, const QString& name, qint64 sizeBytes,
                   const QByteArray& fileSha256, const QByteArray& noticeHashBytesIn, quint32 flags)
{
    QByteArray out(beginV2Length, '\0');
    std::copy(std::begin(magic), std::end(magic), out.begin());
    out[6] = static_cast<char>(versionV2);
    out[7] = static_cast<char>(pktBegin);
    out.replace(8, 32, fitted(msgId, 32));
    putU32(out, 40, flags);
    out.replace(44, nameField, fitted(name.toUtf8(), nameField));
    putU64(out, 299, static_cast<quint64>(sizeBytes));
    putU32(out, 307, static_cast<quint32>(chunkPayload));
    putU32(out, 311, static_cast<quint32>(chunks(sizeBytes)));
    out.replace(315, 32, fitted(fileSha256, 32));
    out.replace(347, noticeHashBytes, fitted(noticeHashBytesIn, noticeHashBytes));
    return out;
}

quint32 createdOf(qint64 sentMs)
{
    if (sentMs < 0 || sentMs / 1000 > static_cast<qint64>(std::numeric_limits<quint32>::max())) {
        return 0;
    }
    return static_cast<quint32>(sentMs / 1000);
}

qint64 createdSentMs(const QByteArray& packet)
{
    if (packet.size() < 8 || !packet.startsWith(QByteArray(magic, sizeof(magic)))
        || static_cast<quint8>(packet.at(6)) != versionV1) {
        return 0;
    }
    const quint8 id = static_cast<quint8>(packet.at(7));
    const bool single = id == pktSingle && packet.size() > singleHeader;
    const bool begin = id == pktBegin && packet.size() >= beginV1Length;
    if (!single && !begin) {
        return 0;
    }
    return static_cast<qint64>(readU32(packet, createdOffset)) * 1000;
}

BeginV2 parseBeginV2(const QByteArray& data)
{
    BeginV2 begin;
    if (data.size() < beginV2Length || !data.startsWith(QByteArray(magic, sizeof(magic)))
        || static_cast<quint8>(data.at(6)) != versionV2
        || static_cast<quint8>(data.at(7)) != pktBegin) {
        return begin;
    }
    const quint64 size = readU64(data, 299);
    const quint32 payload = readU32(data, 307);
    const quint32 count = readU32(data, 311);
    if (size == 0 || size > static_cast<quint64>(capBytes)
        || payload != static_cast<quint32>(chunkPayload)
        || static_cast<qint64>(count) != chunks(static_cast<qint64>(size))) {
        return begin;
    }
    const QByteArray nameBytes = data.mid(44, nameField);
    const int end = nameBytes.indexOf('\0');
    begin.valid = true;
    begin.msgId = data.mid(8, 32);
    begin.flags = readU32(data, 40);
    begin.name = QString::fromUtf8(end < 0 ? nameBytes : nameBytes.left(end));
    begin.sizeBytes = static_cast<qint64>(size);
    begin.chunks = static_cast<qint64>(count);
    begin.fileSha256 = data.mid(315, 32);
    begin.noticeHash = data.mid(347, noticeHashBytes);
    return begin;
}

AutoDownload computerAutoDownload(AttachmentMode mode, qint64 limitBytes, qint64 sizeBytes,
                                  bool voiceNote, bool community)
{
    if (sizeBytes <= 0 || sizeBytes > capBytes) {
        return AutoDownload::Refuse;
    }
    if (community) {
        return AutoDownload::Tap;
    }
    if (voiceNote && sizeBytes <= voiceAutoBytes) {
        return AutoDownload::Auto;
    }
    qint64 most = capBytes;
    switch (mode) {
    case AttachmentMode::Never:
        return AutoDownload::Tap;
    case AttachmentMode::Small:
        most = std::min(limitBytes, capBytes);
        break;
    case AttachmentMode::Always:
        break;
    }
    return sizeBytes <= most ? AutoDownload::Auto : AutoDownload::Tap;
}

bool cancelledByTheirLimit(qint64 sizeBytes, bool accepted, qint64 positionBytes, qint64 offeredAtMs,
                           qint64 nowMs)
{
    return sizeBytes >= earlierAndroidRefusesFrom && !accepted && positionBytes <= 0
           && offeredAtMs > 0 && nowMs >= offeredAtMs && nowMs - offeredAtMs <= theirLimitCancelMs;
}

QByteArray reofferPacket(const QByteArray& fileId)
{
    if (fileId.size() != 32) {
        return QByteArray();
    }
    QByteArray packet;
    packet.append(static_cast<char>(reofferPacketId));
    packet.append('K');
    packet.append('Q');
    packet.append('\x01');
    packet.append(fileId);
    return packet;
}

QByteArray parseReoffer(const uint8_t* data, size_t length)
{
    if (data == nullptr || length != static_cast<size_t>(reofferLength)
        || data[0] != reofferPacketId || data[1] != 'K' || data[2] != 'Q' || data[3] != 1) {
        return QByteArray();
    }
    return QByteArray(reinterpret_cast<const char*>(data + 4), 32);
}

bool reofferServes(bool offeredToThem, bool here, bool same, bool cancelledHere,
                   bool friendNotBlocked, bool deletedHere)
{
    return offeredToThem && here && same && !cancelledHere && friendNotBlocked && !deletedHere;
}

bool ReofferBudget::answer(const QByteArray& fileId, qint64 nowMs)
{
    while (!answered.empty() && answered.front() <= nowMs - reofferWindowMs) {
        answered.pop_front();
    }
    const auto last = lastByFile.constFind(fileId);
    if ((last != lastByFile.constEnd() && nowMs - last.value() < reofferFileGapMs)
        || static_cast<int>(answered.size()) >= reofferWindowMax) {
        return false;
    }
    // A bound that changes no answer: a file answered a gap ago or more is free again anyway.
    if (lastByFile.size() > 256) {
        for (auto it = lastByFile.begin(); it != lastByFile.end();) {
            it = nowMs - it.value() >= reofferFileGapMs ? lastByFile.erase(it) : std::next(it);
        }
    }
    lastByFile.insert(fileId, nowMs);
    answered.push_back(nowMs);
    return true;
}

void ReofferAsks::ask(const QByteArray& fileId)
{
    for (Ask& kept : asks) {
        if (kept.fileId == fileId) {
            kept.askedMs = -1;
            kept.told = false;
            return;
        }
    }
    if (asks.size() >= limit) {
        asks.removeFirst();
    }
    Ask fresh;
    fresh.fileId = fileId;
    asks.append(fresh);
}

QVector<QByteArray> ReofferAsks::due() const
{
    QVector<QByteArray> ids;
    for (const Ask& kept : asks) {
        if (kept.askedMs < 0) {
            ids.append(kept.fileId);
        }
    }
    return ids;
}

void ReofferAsks::went(const QByteArray& fileId, qint64 nowMs)
{
    for (Ask& kept : asks) {
        if (kept.fileId == fileId) {
            kept.askedMs = nowMs;
            return;
        }
    }
}

QVector<QByteArray> ReofferAsks::unanswered(qint64 nowMs)
{
    QVector<QByteArray> ids;
    for (Ask& kept : asks) {
        if (kept.askedMs >= 0 && !kept.told && nowMs - kept.askedMs >= reofferWaitMs) {
            kept.told = true;
            ids.append(kept.fileId);
        }
    }
    return ids;
}

bool ReofferAsks::take(const QByteArray& fileId)
{
    for (int i = 0; i < asks.size(); ++i) {
        if (asks.at(i).fileId == fileId) {
            asks.removeAt(i);
            return true;
        }
    }
    return false;
}

bool ReofferAsks::isEmpty() const
{
    return asks.isEmpty();
}

bool longSendAsks(qint64 seconds)
{
    return seconds > longSendAskSeconds;
}

qint64 longSendSeconds(qint64 sizeBytes, int members, bool relayed)
{
    const qint64 size = std::max<qint64>(0, sizeBytes);
    qint64 seconds = ceilDiv(size * std::max(1, members), UploadPace::bytesPerSecond);
    if (relayed) {
        seconds = std::max(seconds, ceilDiv(size, UploadPace::relayedBytesPerSecond));
    }
    return seconds;
}

bool LongSendPlan::asks(int members, bool relayed) const
{
    return bytes > 0 && longSendAsks(longSendSeconds(bytes, members, relayed));
}

LongSendPlan longSendPlan(const QVector<qint64>& sizes, qint64 groupCap, qint64 personCap)
{
    LongSendPlan plan;
    for (const qint64 size : sizes) {
        if (size <= 0 || size > groupCap) {
            continue;
        }
        plan.bytes += size;
        plan.largest = std::max(plan.largest, size);
        plan.fitsPerson = plan.fitsPerson && size <= personCap;
    }
    return plan;
}

} // namespace LargeFiles
} // namespace Air

namespace Air {
namespace LargeFiles {

bool drawsPhoto(const QString& extension)
{
    const QString ext = extension.toLower();
    static const QStringList everyBuild{QStringLiteral("jpg"), QStringLiteral("jpeg"),
                                        QStringLiteral("png"), QStringLiteral("gif")};
    if (everyBuild.contains(ext)) {
        return true;
    }
    // Not cached: the plugins Qt finds are known once the application is made.
    static const QStringList byPlugin{QStringLiteral("webp"), QStringLiteral("heic"),
                                      QStringLiteral("heif"), QStringLiteral("avif")};
    return byPlugin.contains(ext) && QImageReader::supportedImageFormats().contains(ext.toLatin1());
}

bool drawsPhotoNamed(const QString& fileName)
{
    const QString name = fileName.trimmed();
    const int dot = name.lastIndexOf(QLatin1Char('.'));
    return dot > 0 && fileKindOf(name) == FileKind::Photo && drawsPhoto(name.mid(dot + 1));
}

TheirKind kindBeforeBytes(const QString& name)
{
    return kindBeforeBytes(name, drawsPhoto);
}

TheirKind kindBeforeBytes(const QString& name, const std::function<bool(const QString&)>& draws)
{
    static const QStringList photos{QStringLiteral("jpg"),  QStringLiteral("jpeg"),
                                    QStringLiteral("png"),  QStringLiteral("gif"),
                                    QStringLiteral("webp"), QStringLiteral("heic"),
                                    QStringLiteral("heif"), QStringLiteral("avif")};
    static const QStringList videos{QStringLiteral("mp4"),  QStringLiteral("mov"),
                                    QStringLiteral("m4v"),  QStringLiteral("3gp"),
                                    QStringLiteral("3gpp"), QStringLiteral("webm"),
                                    QStringLiteral("mkv"),  QStringLiteral("avi")};
    const QString trimmed = name.trimmed();
    const int dot = trimmed.lastIndexOf(QLatin1Char('.'));
    if (dot <= 0) {
        return TheirKind::File;
    }
    const QString ext = trimmed.mid(dot + 1).toLower();
    if (photos.contains(ext)) {
        return draws(ext) ? TheirKind::Photo : TheirKind::File;
    }
    return videos.contains(ext) ? TheirKind::Video : TheirKind::File;
}

QSize boxBeforeShape(TheirKind kind)
{
    switch (kind) {
    case TheirKind::Photo:
        return QSize(4, 3);
    case TheirKind::Video:
        return QSize(16, 9);
    case TheirKind::File:
        break;
    }
    return QSize();
}

StoppedNote stoppedNote(bool byYou, bool appClosed, bool senderOnline)
{
    if (byYou) {
        return StoppedNote::ByYou;
    }
    if (appClosed) {
        return StoppedNote::AppClosed;
    }
    return senderOnline ? StoppedNote::Silence : StoppedNote::SenderOffline;
}

} // namespace LargeFiles
} // namespace Air
