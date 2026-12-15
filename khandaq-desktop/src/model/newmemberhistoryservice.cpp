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

#include "newmemberhistoryservice.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDebug>
#include <QElapsedTimer>
#include <QFile>
#include <QImage>
#include <QImageReader>
#include <QImageWriter>
#include <QRandomGenerator>

#include <algorithm>

namespace NMH = Air::NewMemberHistory;

namespace {
/** The rows of the last 130 minutes a member asks with 01 01 (rule 37, section 0). */
constexpr qint64 recentWindowMs = 130LL * 60 * 1000;

/** A file's bytes when it has at most `most` of them; empty otherwise or when it cannot be read. */
QByteArray fileBytes(const QString& path, qint64 most)
{
    QFile file(path);
    if (path.isEmpty() || !file.open(QIODevice::ReadOnly) || file.size() < 1
        || file.size() > most) {
        return QByteArray();
    }
    const QByteArray bytes = file.readAll();
    return bytes.size() == file.size() ? bytes : QByteArray();
}

/**
 * KHANDAQ (15.12.2026): whether the file of a row is still the one it kept: as long as the row
 * says, and, where its stamp is known, not changed since it came whole or went
 * (Air::isSameSource). A file changed since, or another one at its path, is not.
 */
bool stillItsFile(const NewMemberHistoryService::ServedRow& row)
{
    const ToxFile::Stamp now = Air::fileStampAt(row.filePath);
    if (row.fileStamp.modifiedMs >= 0) {
        return Air::isSameSource(row.fileStamp, row.fileSize, now);
    }
    return now.bytes >= 0 && now.bytes == row.fileSize;
}

/**
 * The preview of a picture (rule 9): a JPEG of at most previewSideMax on its longest side and at
 * most previewMax bytes, its sides in width and height; empty when the picture cannot be read or
 * not made that small.
 */
QByteArray previewOf(const QString& path, int* width, int* height)
{
    QImageReader reader(path);
    reader.setAutoTransform(true);
    QImage image = reader.read();
    if (image.isNull()) {
        return QByteArray();
    }
    if (image.width() > NMH::previewSideMax || image.height() > NMH::previewSideMax) {
        image = image.scaled(NMH::previewSideMax, NMH::previewSideMax, Qt::KeepAspectRatio,
                             Qt::SmoothTransformation);
    }
    // A JPEG keeps no transparency: what shows through a picture shows white.
    if (image.hasAlphaChannel()) {
        // Every pixel is written below.
        QImage flat(image.size(), QImage::Format_RGB32);
        for (int y = 0; y < image.height(); ++y) {
            for (int x = 0; x < image.width(); ++x) {
                const QRgb pixel = image.pixel(x, y);
                const int alpha = qAlpha(pixel);
                const int red = (qRed(pixel) * alpha + 255 * (255 - alpha)) / 255;
                const int green = (qGreen(pixel) * alpha + 255 * (255 - alpha)) / 255;
                const int blue = (qBlue(pixel) * alpha + 255 * (255 - alpha)) / 255;
                flat.setPixel(x, y, qRgb(red, green, blue));
            }
        }
        image = flat;
    }
    for (int quality = 85; quality >= 25; quality -= 15) {
        QByteArray jpeg;
        QBuffer buffer(&jpeg);
        buffer.open(QIODevice::WriteOnly);
        QImageWriter writer(&buffer, "jpeg");
        writer.setQuality(quality);
        if (!writer.write(image)) {
            return QByteArray();
        }
        // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 4): what Qt writes of the text of the picture (a
        // comment of its source) goes: the preview of a photo is media too.
        QByteArray clean;
        if (!Air::MediaClean::strip(jpeg, &clean)) {
            return QByteArray();
        }
        if (clean.size() <= NMH::previewMax) {
            *width = image.width();
            *height = image.height();
            return clean;
        }
    }
    return QByteArray();
}

QString keyHex(const ToxPk& key)
{
    return key.toString().toUpper();
}
} // namespace

/** A serve under way: of 02 60 (the window a new member asked) or of 01 01 (130 minutes). */
struct NewMemberHistoryService::Job
{
    int group = -1;
    QByteArray chatId;
    ToxPk asker;
    /** A serve of 01 01: no session, no end, and the pace of rule 37. */
    bool recent = false;
    quint32 session = 0;
    QVector<ServedRow> rows;
    QVector<int> forms;
    /** The row that goes now, and the packets it goes as. */
    int row = -1;
    QVector<QByteArray> packets;
    int packet = 0;
    int sent = 0;
    qint64 newest = 0;
    bool over = false;
};

/** An open session of a new member (rules 18, 19, 27 and 30). */
struct NewMemberHistoryService::Session
{
    ToxPk server;
    QString serverHex;
    qint64 since = 0;
    int got = 0;
    qint64 bytes = 0;
    qint64 newest = 0;
};

/** One attempt of a new member (rules 16 to 20). */
struct NewMemberHistoryService::Attempt
{
    QByteArray chatId;
    QVector<QString> asked;
    NMH::Request request;
    QString asking;
    std::unique_ptr<Session> session;
    int servesDone = 0;
    int probesDone = 0;
    int answerRows = 0;
    qint64 coverFrom = 0;
    /** A timer that went off after the attempt moved on is not this one's. */
    int timerGeneration = 0;
    bool scheduled = false;
    bool voiceOn = false;
    NMH::VoiceAssembly voice;
};

NewMemberHistoryService::NewMemberHistoryService(ICoreNewMemberHistory& net_,
                                                 Air::LocalStore& store_, StoreChanged changed_,
                                                 RowSource rows_, MarksSince marksSince_,
                                                 QObject* parent)
    : QObject(parent)
    , net{net_}
    , store{store_}
    , storeChanged{std::move(changed_)}
    , rows{std::move(rows_)}
    , marksSince{std::move(marksSince_)}
{
    clock.start();
}

NewMemberHistoryService::~NewMemberHistoryService() = default;

void NewMemberHistoryService::setTiming(const Timing& newTiming)
{
    timing = newTiming;
}

bool NewMemberHistoryService::serving() const
{
    return serve != nullptr;
}

// ---- the packets ----

void NewMemberHistoryService::onPacket(int group, const ToxPk& member, const QByteArray& packet,
                                       bool fromFounder)
{
    const QByteArray chatId = net.historyGroupChatId(group);
    if (chatId.isEmpty() || member.isEmpty() || !NMH::isOurs(packet)) {
        return;
    }
    const quint8 packetId = static_cast<quint8>(packet.at(NMH::magicSize + 1));
    if (packetId == NMH::pktSetting) {
        const int held = store.newMemberHistoryHeld(chatId);
        const int after = NMH::settingAfter(chatId, fromFounder, packet, held);
        if (after != held) {
            qDebug() << "History for new members: the founder of a group says"
                     << (after == NMH::settingVisible ? "Visible" : "Hidden");
            store.holdNewMemberHistory(chatId, after);
            saved();
        }
        return;
    }
    if (packetId == NMH::pktRequest) {
        const NMH::Request request = NMH::readRequest(packet);
        if (request.ok && !net.historySelfObserver(group)) {
            answerRequest(group, chatId, member, request);
        }
        return;
    }
    // Held while the packet is handled: an attempt over goes from the table on the way (over).
    const std::shared_ptr<Attempt> held = attempts.value(chatId);
    if (!held || !held->request.ok) {
        return;
    }
    Attempt& attempt = *held;
    const QString memberHex = keyHex(member);
    const bool fromServer = attempt.session && attempt.session->serverHex == memberHex;
    switch (packetId) {
    case NMH::pktAnswer:
        onAnswer(attempt, member, NMH::readAnswer(packet));
        return;
    case NMH::pktPreview:
        if (fromServer) {
            onPreview(attempt, group, NMH::readPreview(packet));
        }
        return;
    case NMH::pktVoice:
        if (fromServer) {
            onVoice(attempt, NMH::readVoice(packet));
        }
        return;
    case NMH::pktPart:
        if (fromServer) {
            onPart(attempt, group, NMH::readPart(packet));
        }
        return;
    case NMH::pktEnd: {
        const NMH::End end = NMH::readEnd(packet);
        if (end.ok && fromServer && end.session == attempt.request.session) {
            ended(attempt, end.status);
        }
        return;
    }
    default:
        return;
    }
}

// ---- the server (sections 2 and 3, rule 37) ----

void NewMemberHistoryService::onHistoryAsked(int group, const ToxPk& asker)
{
    const QByteArray chatId = net.historyGroupChatId(group);
    if (chatId.isEmpty() || asker.isEmpty() || !net.historyGroupPublic(group)) {
        return;
    }
    // KHANDAQ (05.12.2026, QA): a Debug run whose history is left to the serve answers nobody's
    // 01 01 either, so a new member it serves gets the rows of the serve alone.
    if (NMH::qaSkipsRecentSyncHere()) {
        qDebug() << "History of the last 130 minutes: not served to" << asker.toString().left(8)
                 << "of group" << group << ":" << NMH::qaNoRecentSyncVariable
                 << "is set in this Debug build";
        return;
    }
    // A repeat of the same member within 20 s is not served again (iOS
    // kOCTNgcHistRequestCooldown).
    const qint64 now = clock.elapsed();
    const QByteArray key = chatId + asker.getByteArray();
    const auto last = recentAsks.constFind(key);
    if (last != recentAsks.constEnd() && now - last.value() < timing.recentRepeatMs) {
        return;
    }
    recentAsks.insert(key, now);
    // What a member asks grows with the members met: the answers of the oldest are let go.
    if (recentAsks.size() > 512) {
        for (auto it = recentAsks.begin(); it != recentAsks.end();) {
            it = now - it.value() >= timing.recentRepeatMs ? recentAsks.erase(it) : std::next(it);
        }
    }
    const qint64 nowAt = nowMs();
    const QVector<ServedRow> stored =
        rows ? rows(chatId, nowAt - recentWindowMs, nowAt + NMH::clockSlackSeconds * 1000, 0)
             : QVector<ServedRow>();
    std::shared_ptr<Job> job = std::make_shared<Job>();
    job->group = group;
    job->chatId = chatId;
    job->asker = asker;
    job->recent = true;
    for (const ServedRow& row : stored) {
        // A text as 01 02, a file of at most 36,701 bytes as 01 03; nothing else.
        if (!row.isFile) {
            job->rows.append(row);
            job->forms.append(NMH::formText);
        } else if (row.fileSize > 0 && row.fileSize <= Air::syncFileMaxBytes) {
            job->rows.append(row);
            job->forms.append(NMH::formWhole);
        }
    }
    if (job->rows.isEmpty()) {
        return;
    }
    qDebug() << "History of the last 130 minutes: serving" << job->rows.size() << "rows of group"
             << group << "to" << asker.toString().left(8);
    runJob(job);
}

void NewMemberHistoryService::answerRequest(int group, const QByteArray& chatId,
                                            const ToxPk& asker, const NMH::Request& request)
{
    const qint64 now = nowMs();
    const qint64 nowSeconds = now / 1000;
    const int setting = heldSetting(chatId);
    QVector<ServedRow> stored;
    NMH::Selection selection;
    if (setting == NMH::settingVisible && rows) {
        const qint64 from = std::max(request.since, nowSeconds - NMH::windowSeconds);
        const qint64 until =
            request.until > 0 ? request.until : nowSeconds + NMH::clockSlackSeconds;
        // Every first-hand row of the window: select() takes the newest 500 of those it may send
        // (rule 11), as the vectors have it.
        stored = rows(chatId, from * 1000, until * 1000, 0);
        selection = NMH::select(rowsOf(stored), request.since, request.until, request.most,
                                nowSeconds);
    }
    const QString askerHex = keyHex(asker);
    NMH::ServerState state;
    state.setting = setting;
    state.servingNow = serve != nullptr;
    state.lastHour = store.newMemberHistoryServesWithin(now, 3600LL * 1000);
    state.lastDay = store.newMemberHistoryServesWithin(now, 24LL * 3600 * 1000);
    state.servedAskerToday = store.newMemberHistoryServedToday(chatId, askerHex, now);
    // A computer: no battery of a phone to spare (rule 22).
    state.phone = false;
    state.rowsInWindow = selection.send.size();
    const int verdict = NMH::verdict(state);
    const bool serving = verdict == NMH::verdictServing;
    const QByteArray answer =
        NMH::answer(request.session, verdict, serving ? coverFrom(chatId) : 0,
                    serving ? selection.send.size() : 0, serving ? selection.bytes : 0);
    const ICoreNewMemberHistory::Sent sent = net.sendHistoryPacket(group, asker, answer);
    qDebug() << "History for new members: asked by" << asker.toString().left(8) << "in group"
             << group << "verdict" << verdict << "rows" << (serving ? selection.send.size() : 0)
             << "answered" << (sent == ICoreNewMemberHistory::Sent::Ok);
    if (!serving || sent != ICoreNewMemberHistory::Sent::Ok) {
        return;
    }
    store.newMemberHistoryServed(chatId, askerHex, now);
    saved();
    std::shared_ptr<Job> job = std::make_shared<Job>();
    job->group = group;
    job->chatId = chatId;
    job->asker = asker;
    job->session = request.session;
    for (const NMH::Pick& pick : selection.send) {
        const int at = static_cast<int>(pick.row.tag);
        if (at >= 0 && at < stored.size()) {
            job->rows.append(stored.at(at));
            job->forms.append(pick.form);
        }
    }
    serve = job;
    runJob(job);
}

QVector<NMH::Row> NewMemberHistoryService::rowsOf(const QVector<ServedRow>& stored) const
{
    QVector<NMH::Row> out;
    out.reserve(stored.size());
    for (int i = 0; i < stored.size(); ++i) {
        const ServedRow& served = stored.at(i);
        NMH::Row row;
        row.ts = served.timeMs / 1000;
        row.text = !served.isFile;
        row.bytes = served.isFile ? served.fileSize : served.text.toUtf8().size();
        row.filename = served.fileName;
        // As Android: the preview of a picture is reckoned at its most; it is made when it goes.
        row.preview = served.isFile && NMH::isPhoto(served.fileName) ? NMH::previewMax : -1;
        // Only first-hand rows come from the history, finished and with their author.
        row.firstHand = true;
        row.hasAuthor = served.author.size() == 32;
        row.tag = i;
        out.append(row);
    }
    return out;
}

qint64 NewMemberHistoryService::coverFrom(const QByteArray& chatId) const
{
    // Rule 21: when this device joined the group, and never before the first run that kept marks
    // (rule 37): nothing before then is first-hand here.
    const qint64 joined = store.newMemberHistoryJoinedAt(chatId) / 1000;
    const qint64 marked = marksSince ? marksSince() : 0;
    const qint64 from = std::max(joined, marked);
    return from > 0 ? from : nowMs() / 1000;
}

QVector<QByteArray> NewMemberHistoryService::packetsOf(const Job& job, const ServedRow& row,
                                                       int form) const
{
    const quint32 time = static_cast<quint32>(std::max<qint64>(0, row.timeMs / 1000));
    QVector<QByteArray> out;
    // KHANDAQ (task 31): its end first, in the same order, private as the row.
    if (!row.endBefore.isEmpty()) {
        out.append(row.endBefore);
    }
    // KHANDAQ (15.12.2026): a file that is no longer the one its row kept goes as one that cannot
    // be read: not at all.
    const QString path = form == NMH::formText || stillItsFile(row) ? row.filePath : QString();
    switch (form) {
    case NMH::formText: {
        // The desktop does not sign: its own texts go as 01 02 only (rule 37).
        const QByteArray packet =
            Air::syncTextPacket(row.messageId, row.author, time, row.authorName, row.text);
        if (!packet.isEmpty()) {
            out.append(packet);
        }
        break;
    }
    case NMH::formWhole: {
        QByteArray bytes = fileBytes(path, Air::syncFileMaxBytes);
        // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): a photo or a video goes on to a new member clean, as a
        // forward does; one that cannot be cleaned does not go.
        if (Air::MediaClean::isMediaName(row.fileName)) {
            QByteArray clean;
            bytes = Air::MediaClean::strip(bytes, &clean) ? clean : QByteArray();
        }
        const QByteArray packet = Air::syncFilePacket(row.fileId, row.author, time,
                                                      row.authorName, row.fileName, bytes);
        if (!packet.isEmpty()) {
            out.append(packet);
        }
        break;
    }
    case NMH::formVoice: {
        const QByteArray bytes = fileBytes(path, NMH::voiceMax);
        if (bytes.isEmpty() || row.fileId.size() != 32) {
            break;
        }
        NMH::Voice head;
        head.session = job.session;
        head.msgId = row.fileId;
        head.author = row.author;
        head.ts = time;
        head.name = row.authorName;
        head.filename = row.fileName;
        head.size = bytes.size();
        head.chunks = NMH::chunksOf(bytes.size());
        head.sha256 = QCryptographicHash::hash(bytes, QCryptographicHash::Sha256);
        out.append(NMH::voice(head));
        for (int index = 0, at = 0; at < bytes.size(); ++index, at += NMH::chunkPayload) {
            const int length = std::min(NMH::chunkPayload, bytes.size() - at);
            out.append(NMH::part(job.session, row.fileId, index, bytes, at, length));
        }
        break;
    }
    case NMH::formPreview: {
        int width = 0;
        int height = 0;
        const QByteArray jpeg = previewOf(path, &width, &height);
        if (jpeg.isEmpty() || row.fileId.size() != 32) {
            break;
        }
        NMH::Preview preview;
        preview.session = job.session;
        preview.msgId = row.fileId;
        preview.author = row.author;
        preview.ts = time;
        preview.name = row.authorName;
        preview.filename = row.fileName;
        preview.size = row.fileSize;
        preview.width = width;
        preview.height = height;
        preview.jpeg = jpeg;
        out.append(NMH::preview(preview));
        break;
    }
    default:
        break;
    }
    return out;
}

void NewMemberHistoryService::runJob(const std::shared_ptr<Job>& job)
{
    if (job->over) {
        return;
    }
    // The next packet of the row that goes, or the next row that has any.
    while (job->packet >= job->packets.size()) {
        ++job->row;
        if (job->row >= job->rows.size()) {
            finishJob(job, false);
            return;
        }
        job->packets = packetsOf(*job, job->rows.at(job->row), job->forms.at(job->row));
        job->packet = 0;
    }
    int delayMs = 0;
    if (job->packet == 0) {
        delayMs = job->recent ? randomMs(timing.recentLeastMs, timing.recentSpreadMs)
                              : randomMs(timing.rowLeastMs, timing.rowSpreadMs);
    } else {
        // A part of a voice note, at the pace of the group files (rule 23).
        const int bytes = job->packets.at(job->packet).size();
        const int rate = net.historyPeerOverRelay(job->group, job->asker)
                             ? timing.relayedBytesPerSecond
                             : timing.directBytesPerSecond;
        delayMs = rate > 0 ? static_cast<int>(static_cast<qint64>(bytes) * 1000 / rate) : 0;
    }
    sendStep(job, job->packets.at(job->packet), delayMs, 0);
}

void NewMemberHistoryService::sendStep(const std::shared_ptr<Job>& job, const QByteArray& packet,
                                       int delayMs, int tries)
{
    QTimer::singleShot(std::max(0, delayMs), this, [this, job, packet, tries] {
        if (job->over) {
            return;
        }
        // KHANDAQ (11.12.2026, rule 38): the rows of the last 130 minutes go only while the group
        // is public: one made private while they go gets no more of them.
        if (job->recent && !net.historyGroupPublic(job->group)) {
            finishJob(job, true);
            return;
        }
        switch (net.sendHistoryPacket(job->group, job->asker, packet)) {
        case ICoreNewMemberHistory::Sent::Ok:
            ++job->packet;
            if (job->packet >= job->packets.size()) {
                ++job->sent;
                job->newest = std::max(job->newest, job->rows.at(job->row).timeMs / 1000);
            }
            runJob(job);
            return;
        case ICoreNewMemberHistory::Sent::Refused:
            // Its queue is full: again in a second, ten times, then the serve stops (rule 23).
            if (tries < timing.retries) {
                sendStep(job, packet, timing.retryMs, tries + 1);
            } else {
                finishJob(job, true);
            }
            return;
        case ICoreNewMemberHistory::Sent::Gone:
            // The member left: nobody to tell.
            job->over = true;
            if (serve == job) {
                serve.reset();
            }
            emit serveEnded(job->chatId, job->asker, NMH::statusStopped, job->sent);
            return;
        }
    });
}

void NewMemberHistoryService::finishJob(const std::shared_ptr<Job>& job, bool stopped)
{
    job->over = true;
    const int status = stopped ? NMH::statusStopped : NMH::statusComplete;
    if (!job->recent) {
        net.sendHistoryPacket(job->group, job->asker,
                              NMH::end(job->session, status, job->sent, job->newest));
        if (serve == job) {
            serve.reset();
        }
        qDebug() << "History for new members: served" << job->sent << "rows of group"
                 << job->group << "status" << status;
    }
    emit serveEnded(job->chatId, job->asker, status, job->sent);
}

// ---- the new member (sections 3 and 5) ----

void NewMemberHistoryService::onJoinedAsNewMember(int group, const QByteArray& chatId)
{
    std::ignore = group;
    // A join the next start makes again of a group not synced yet is the same join.
    if (chatId.isEmpty() || store.newMemberHistoryJoinedAt(chatId) > 0) {
        return;
    }
    store.newMemberHistoryJoined(chatId, nowMs());
    saved();
    qDebug() << "History for new members: joined a group as a new member; an attempt waits";
}

void NewMemberHistoryService::onLeft(const QByteArray& chatId)
{
    store.forgetNewMemberHistory(chatId);
    saved();
    drop(chatId);
}

void NewMemberHistoryService::onPeerCameOnline(int group, const ToxPk& member)
{
    const QByteArray chatId = net.historyGroupChatId(group);
    if (chatId.isEmpty()) {
        return;
    }
    wake(chatId);
    if (!member.isEmpty() && net.historySelfFounder(group)
        && !Air::Community::isCommunity(chatId)
        && store.newMemberHistoryOwn(chatId) != NMH::settingUnknown) {
        tellSettingLater(group, chatId, member);
    }
}

void NewMemberHistoryService::onPeersChanged(int group)
{
    const QByteArray chatId = net.historyGroupChatId(group);
    const std::shared_ptr<Attempt> held = attempts.value(chatId);
    if (chatId.isEmpty() || !held) {
        return;
    }
    Attempt& attempt = *held;
    const QString watched = attempt.session ? attempt.session->serverHex : attempt.asking;
    if (watched.isEmpty()) {
        // Waiting for a member online: one may have come.
        wake(chatId);
        return;
    }
    bool here = false;
    for (const NMH::Peer& peer : net.historyPeers(group)) {
        if (peer.online && peer.key.toUpper() == watched) {
            here = true;
            break;
        }
    }
    if (here) {
        return;
    }
    // The server left: the serve is cut (rule 18); the member asked left: the next (rule 17).
    if (attempt.session) {
        ended(attempt, NMH::statusCut);
    } else {
        askNext(attempt);
    }
}

void NewMemberHistoryService::wake(const QByteArray& chatId)
{
    const qint64 since = store.newMemberHistoryAttemptSince(chatId);
    if (since <= 0) {
        return;
    }
    if (nowMs() - since > NMH::attemptMs) {
        over(chatId);
        return;
    }
    std::shared_ptr<Attempt>& slot = attempts[chatId];
    if (!slot) {
        slot = std::make_shared<Attempt>();
        slot->chatId = chatId;
    }
    Attempt& attempt = *slot;
    if (attempt.session || !attempt.asking.isEmpty() || attempt.scheduled) {
        return;
    }
    attempt.scheduled = true;
    const std::shared_ptr<Attempt> held = slot;
    QTimer::singleShot(randomMs(timing.askLeastMs, timing.askSpreadMs), this, [this, held] {
        held->scheduled = false;
        if (attempts.value(held->chatId) == held && !held->session && held->asking.isEmpty()) {
            askNext(*held);
        }
    });
}

void NewMemberHistoryService::askNext(Attempt& attempt)
{
    ++attempt.timerGeneration;
    attempt.asking.clear();
    if (attempt.probesDone >= NMH::probesPerAttempt || attempt.servesDone >= NMH::servesPerAttempt) {
        over(attempt.chatId);
        return;
    }
    const int group = net.historyGroupNumber(attempt.chatId);
    // Not connected, or an observer that cannot ask: it waits for the next member (rule 15).
    if (group < 0 || net.historySelfObserver(group)) {
        return;
    }
    const QVector<QString> keys = NMH::candidates(net.historyPeers(group), attempt.asked);
    if (keys.isEmpty()) {
        return;
    }
    if (!attempt.request.ok) {
        quint32 session = 0;
        while (session == 0) {
            session = QRandomGenerator::global()->generate();
        }
        attempt.request.ok = true;
        attempt.request.session = session;
        attempt.request.since = nowMs() / 1000 - NMH::windowSeconds;
        attempt.request.until = 0;
        attempt.request.most = NMH::mostRows;
        attempt.request.flags = 0;
    }
    const QString key = keys.first().toUpper();
    attempt.asked.append(key);
    ++attempt.probesDone;
    attempt.asking = key;
    const NMH::Request& r = attempt.request;
    net.sendHistoryPacket(group, ToxPk(QByteArray::fromHex(key.toLatin1())),
                          NMH::request(r.session, r.since, r.until, r.most, r.flags));
    qDebug() << "History for new members: asked" << key.left(8) << "of group" << group
             << "probe" << attempt.probesDone;
    const QByteArray chatId = attempt.chatId;
    const int generation = attempt.timerGeneration;
    QTimer::singleShot(timing.answerWaitMs, this, [this, chatId, generation, key] {
        const std::shared_ptr<Attempt> held = attempts.value(chatId);
        if (held && held->timerGeneration == generation && held->asking == key
            && !held->session) {
            askNext(*held);
        }
    });
}

void NewMemberHistoryService::onAnswer(Attempt& attempt, const ToxPk& member,
                                       const NMH::Answer& answer)
{
    if (!answer.ok || attempt.session || keyHex(member) != attempt.asking
        || answer.session != attempt.request.session) {
        return;
    }
    ++attempt.timerGeneration;
    attempt.asking.clear();
    switch (answer.verdict) {
    case NMH::verdictServing: {
        const int group = net.historyGroupNumber(attempt.chatId);
        if (group < 0) {
            return;
        }
        attempt.session.reset(new Session);
        attempt.session->server = member;
        attempt.session->serverHex = keyHex(member);
        attempt.session->since = attempt.request.since;
        ++attempt.servesDone;
        attempt.answerRows = answer.rows;
        attempt.coverFrom = answer.coverFrom;
        net.openHistorySession(group, member, attempt.request.session, attempt.request.since);
        qDebug() << "History for new members: a serve of" << answer.rows << "rows opens";
        restartStall(attempt);
        return;
    }
    case NMH::verdictHidden:
        over(attempt.chatId);
        return;
    default:
        askNext(attempt);
        return;
    }
}

void NewMemberHistoryService::onSessionRowTaken(int group, quint32 session, qint64 time,
                                                qint64 bytes)
{
    const std::shared_ptr<Attempt> held = attempts.value(net.historyGroupChatId(group));
    if (!held) {
        return;
    }
    Attempt& attempt = *held;
    if (!attempt.session || attempt.request.session != session) {
        return;
    }
    stored(attempt, time, bytes);
    restartStall(attempt);
}

void NewMemberHistoryService::stored(Attempt& attempt, qint64 time, qint64 bytes)
{
    if (!attempt.session) {
        return;
    }
    ++attempt.session->got;
    attempt.session->bytes += bytes;
    attempt.session->newest = std::max(attempt.session->newest, time);
}

bool NewMemberHistoryService::sessionFits(const Attempt& attempt, qint64 bytes) const
{
    return attempt.session && attempt.session->got < NMH::mostRows
           && attempt.session->bytes + bytes <= NMH::serveBytes;
}

bool NewMemberHistoryService::inSessionWindow(const Attempt& attempt, qint64 ts) const
{
    return attempt.session
           && NMH::accept(true, true, attempt.session->since, nowMs() / 1000, ts)
                  == NMH::acceptSession;
}

void NewMemberHistoryService::onPreview(Attempt& attempt, int group, const NMH::Preview& preview)
{
    if (!preview.ok || preview.session != attempt.request.session) {
        return;
    }
    restartStall(attempt);
    if (!inSessionWindow(attempt, preview.ts) || !sessionFits(attempt, preview.jpeg.size())) {
        return;
    }
    // Marked first, so that the row it makes is known as a preview when it shows (rule 31).
    store.markNewMemberHistoryPreview(attempt.chatId, preview.msgId);
    emit servedRow(group, preview.author, preview.msgId, attempt.session->serverHex);
    if (net.deliverHistoryFile(group, ToxPk(preview.author), preview.filename, preview.jpeg,
                               QDateTime::fromSecsSinceEpoch(preview.ts), preview.msgId, true)) {
        // KHANDAQ (05.12.2026): a row stored from the serve, as its texts and files (rule 19).
        stored(attempt, preview.ts, preview.jpeg.size());
    } else {
        store.unmarkNewMemberHistoryPreview(attempt.chatId, preview.msgId);
    }
    saved();
}

void NewMemberHistoryService::onVoice(Attempt& attempt, const NMH::Voice& voice)
{
    if (!voice.ok || voice.session != attempt.request.session) {
        return;
    }
    restartStall(attempt);
    attempt.voiceOn = inSessionWindow(attempt, voice.ts) && sessionFits(attempt, voice.size);
    attempt.voice = NMH::VoiceAssembly();
    if (attempt.voiceOn) {
        attempt.voice.head = voice;
    }
}

void NewMemberHistoryService::onPart(Attempt& attempt, int group, const NMH::Part& piece)
{
    if (!piece.ok || piece.session != attempt.request.session) {
        return;
    }
    restartStall(attempt);
    if (!attempt.voiceOn) {
        return;
    }
    switch (NMH::takePart(&attempt.voice, piece)) {
    case NMH::partWhole: {
        attempt.voiceOn = false;
        const NMH::Voice head = attempt.voice.head;
        const QByteArray whole = attempt.voice.bytes;
        attempt.voice = NMH::VoiceAssembly();
        emit servedRow(group, head.author, head.msgId, attempt.session->serverHex);
        if (net.deliverHistoryFile(group, ToxPk(head.author), head.filename, whole,
                                   QDateTime::fromSecsSinceEpoch(head.ts), head.msgId, false)) {
            // KHANDAQ (05.12.2026): a row stored from the serve, as its texts and files (rule 19).
            stored(attempt, head.ts, whole.size());
        }
        return;
    }
    case NMH::partDropped:
        // Out of order, of another size, or its SHA-256 does not match (rule 26).
        qDebug() << "History for new members: a voice note of the serve dropped";
        attempt.voiceOn = false;
        attempt.voice = NMH::VoiceAssembly();
        return;
    default:
        return;
    }
}

void NewMemberHistoryService::restartStall(Attempt& attempt)
{
    const int generation = ++attempt.timerGeneration;
    const QByteArray chatId = attempt.chatId;
    QTimer::singleShot(timing.stallMs, this, [this, chatId, generation] {
        const std::shared_ptr<Attempt> held = attempts.value(chatId);
        if (held && held->timerGeneration == generation && held->session) {
            ended(*held, NMH::statusCut);
        }
    });
}

void NewMemberHistoryService::ended(Attempt& attempt, int status)
{
    ++attempt.timerGeneration;
    const int group = net.historyGroupNumber(attempt.chatId);
    if (group >= 0) {
        net.closeHistorySession(group, attempt.request.session);
    }
    const int got = attempt.session ? attempt.session->got : 0;
    const qint64 newest = attempt.session ? attempt.session->newest : 0;
    attempt.session.reset();
    attempt.voiceOn = false;
    attempt.voice = NMH::VoiceAssembly();
    const NMH::Request following =
        NMH::next(attempt.request, status, got, newest, attempt.answerRows, attempt.coverFrom,
                  attempt.servesDone, attempt.probesDone);
    qDebug() << "History for new members: a serve is over, status" << status << "got" << got
             << (following.ok ? "; the next member is asked" : "; done");
    if (!following.ok) {
        over(attempt.chatId);
        return;
    }
    attempt.request = following;
    askNext(attempt);
}

void NewMemberHistoryService::over(const QByteArray chatId)
{
    store.newMemberHistoryAttemptOver(chatId);
    saved();
    drop(chatId);
    emit attemptOver(chatId);
}

void NewMemberHistoryService::drop(const QByteArray chatId)
{
    const std::shared_ptr<Attempt> held = attempts.take(chatId);
    if (!held) {
        return;
    }
    ++held->timerGeneration;
    if (held->session) {
        const int group = net.historyGroupNumber(chatId);
        if (group >= 0) {
            net.closeHistorySession(group, held->request.session);
        }
    }
}

// ---- the setting (section 1) ----

int NewMemberHistoryService::heldSetting(const QByteArray& chatId) const
{
    if (Air::Community::isCommunity(chatId)) {
        return NMH::settingVisible;
    }
    // The founder's own choice on this device is what it holds itself.
    const int own = store.newMemberHistoryOwn(chatId);
    return own != NMH::settingUnknown ? own : store.newMemberHistoryHeld(chatId);
}

void NewMemberHistoryService::onSettingChosen(const QByteArray& chatId, bool visible)
{
    const int group = net.historyGroupNumber(chatId);
    if (group < 0 || Air::Community::isCommunity(chatId) || !net.historySelfFounder(group)) {
        return;
    }
    store.chooseNewMemberHistory(chatId, visible);
    saved();
    const ICoreNewMemberHistory::Sent sent =
        net.sendHistoryPacketToGroup(group, NMH::setting(visible));
    qDebug() << "History for new members: the founder chose" << (visible ? "Visible" : "Hidden")
             << "told" << (sent == ICoreNewMemberHistory::Sent::Ok);
}

void NewMemberHistoryService::tellSettingLater(int group, const QByteArray& chatId,
                                               const ToxPk& member)
{
    QTimer::singleShot(randomMs(timing.askLeastMs, timing.askSpreadMs), this,
                       [this, group, chatId, member] {
                           const int own = store.newMemberHistoryOwn(chatId);
                           if (net.historyGroupChatId(group) != chatId
                               || !net.historySelfFounder(group) || own == NMH::settingUnknown) {
                               return;
                           }
                           net.sendHistoryPacket(group, member,
                                                 NMH::setting(own == NMH::settingVisible));
                       });
}

// ---- helpers ----

void NewMemberHistoryService::saved()
{
    if (storeChanged) {
        storeChanged();
    }
}

int NewMemberHistoryService::randomMs(int least, int spread) const
{
    return least + (spread > 0 ? static_cast<int>(QRandomGenerator::global()->bounded(spread + 1))
                               : 0);
}

qint64 NewMemberHistoryService::nowMs()
{
    return QDateTime::currentMSecsSinceEpoch();
}
