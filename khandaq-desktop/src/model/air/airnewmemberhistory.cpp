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

#include "airnewmemberhistory.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airmedia.h"
#include "src/model/names/namerules.h"

#include <QCryptographicHash>
#include <QSet>

#include <algorithm>
#include <cstring>

namespace Air {
namespace NewMemberHistory {

namespace {
static_assert(sizeof(photoExtensions) / sizeof(photoExtensions[0])
                  == static_cast<size_t>(photoExtensionCount),
              "photoExtensionCount counts photoExtensions");

// The packet head: the magic, the version and the packet id.
constexpr int headSize = magicSize + 2;
// The fixed parts of 02 62 and 02 63, from the start of the packet.
constexpr int sessionAt = headSize;
constexpr int msgIdAt = sessionAt + 4;
constexpr int keyBytes = 32;
constexpr int authorAt = msgIdAt + keyBytes;
constexpr int tsAt = authorAt + keyBytes;
constexpr int nameAt = tsAt + 8;
constexpr int filenameAt = nameAt + nameBytes;
constexpr int fileTailAt = filenameAt + filenameBytes;
static_assert(fileTailAt + 12 == previewHeader, "02 62: the size, the width, the height");
static_assert(fileTailAt + 6 + keyBytes == voiceSize, "02 63: the size, the chunks, the SHA-256");
static_assert(msgIdAt + keyBytes + 2 == partHeader, "02 64: the msgId and the index");

quint8 byteAt(const QByteArray& packet, int at)
{
    return static_cast<quint8>(packet.at(at));
}

quint16 readU16(const QByteArray& packet, int at)
{
    return static_cast<quint16>((byteAt(packet, at) << 8) | byteAt(packet, at + 1));
}

quint32 readU32(const QByteArray& packet, int at)
{
    return (static_cast<quint32>(byteAt(packet, at)) << 24)
           | (static_cast<quint32>(byteAt(packet, at + 1)) << 16)
           | (static_cast<quint32>(byteAt(packet, at + 2)) << 8)
           | static_cast<quint32>(byteAt(packet, at + 3));
}

// A u64 of the wire as Java's long reads it: two's complement past 2^63.
qint64 readU64(const QByteArray& packet, int at)
{
    const quint64 high = readU32(packet, at);
    const quint64 low = readU32(packet, at + 4);
    return static_cast<qint64>((high << 32) | low);
}

void appendU8(QByteArray& out, int value)
{
    out.append(static_cast<char>(value & 0xFF));
}

void appendU16(QByteArray& out, int value)
{
    appendU8(out, value >> 8);
    appendU8(out, value);
}

void appendU32(QByteArray& out, quint32 value)
{
    out.append(static_cast<char>((value >> 24) & 0xFF));
    out.append(static_cast<char>((value >> 16) & 0xFF));
    out.append(static_cast<char>((value >> 8) & 0xFF));
    out.append(static_cast<char>(value & 0xFF));
}

void appendU64(QByteArray& out, qint64 value)
{
    const quint64 bits = static_cast<quint64>(value);
    appendU32(out, static_cast<quint32>(bits >> 32));
    appendU32(out, static_cast<quint32>(bits & 0xFFFFFFFFULL));
}

// The first 32 bytes, zero padded.
QByteArray key32(const QByteArray& bytes)
{
    QByteArray out = bytes.left(keyBytes);
    out.append(QByteArray(keyBytes - out.size(), '\0'));
    return out;
}

QByteArray packetHead(quint8 packetId, int size)
{
    QByteArray out;
    out.reserve(size);
    out.append(reinterpret_cast<const char*>(magic), magicSize);
    out.append(static_cast<char>(version));
    out.append(static_cast<char>(packetId));
    return out;
}

void fileHead(QByteArray& out, const FileRow& row)
{
    appendU32(out, row.session);
    out.append(key32(row.msgId));
    out.append(key32(row.author));
    appendU64(out, row.ts);
    out.append(fixed(row.name, nameBytes));
    out.append(fixed(row.filename, filenameBytes));
}

// A name the packet carries: UTF-8 up to its first zero byte.
QString unfixed(const QByteArray& packet, int from, int size)
{
    QByteArray raw = packet.mid(from, size);
    const int zero = raw.indexOf('\0');
    if (zero >= 0) {
        raw.truncate(zero);
    }
    return QString::fromUtf8(raw);
}

void readFileHead(const QByteArray& packet, FileRow& row)
{
    row.session = readU32(packet, sessionAt);
    row.msgId = packet.mid(msgIdAt, keyBytes);
    row.author = packet.mid(authorAt, keyBytes);
    row.ts = readU64(packet, tsAt);
    row.name = unfixed(packet, nameAt, nameBytes);
    row.filename = unfixed(packet, filenameAt, filenameBytes);
}

bool byTimeNewestFirst(const QVector<Row>& rows, int a, int b)
{
    const qint64 timeA = rows.at(a).ts;
    const qint64 timeB = rows.at(b).ts;
    if (timeA != timeB) {
        return timeA > timeB;
    }
    // The same time: the one stored later first.
    return a > b;
}
} // namespace

// ---- packets (section 4) ----

QByteArray request(quint32 session, qint64 since, qint64 until, int most, int flags)
{
    QByteArray out = packetHead(pktRequest, requestSize);
    appendU32(out, session);
    appendU64(out, since);
    appendU64(out, until);
    appendU16(out, most);
    appendU16(out, flags);
    return out;
}

QByteArray answer(quint32 session, int verdictCode, qint64 coverFrom, int rows, qint64 bytes)
{
    QByteArray out = packetHead(pktAnswer, answerSize);
    appendU32(out, session);
    appendU8(out, verdictCode);
    appendU64(out, coverFrom);
    appendU16(out, rows);
    appendU32(out, static_cast<quint32>(bytes & 0xFFFFFFFFLL));
    return out;
}

QByteArray preview(const Preview& row)
{
    QByteArray out = packetHead(pktPreview, previewHeader + row.jpeg.size());
    fileHead(out, row);
    appendU64(out, row.size);
    appendU16(out, row.width);
    appendU16(out, row.height);
    out.append(row.jpeg);
    return out;
}

QByteArray voice(const Voice& row)
{
    QByteArray out = packetHead(pktVoice, voiceSize);
    fileHead(out, row);
    appendU32(out, static_cast<quint32>(row.size));
    appendU16(out, row.chunks);
    out.append(key32(row.sha256));
    return out;
}

QByteArray part(quint32 session, const QByteArray& msgId, int index, const QByteArray& payload,
                int offset, int length)
{
    const QByteArray piece = payload.mid(offset, length);
    QByteArray out = packetHead(pktPart, partHeader + piece.size());
    appendU32(out, session);
    out.append(key32(msgId));
    appendU16(out, index);
    out.append(piece);
    return out;
}

QByteArray end(quint32 session, int status, int rows, qint64 newest)
{
    QByteArray out = packetHead(pktEnd, endSize);
    appendU32(out, session);
    appendU8(out, status);
    appendU16(out, rows);
    appendU64(out, newest);
    return out;
}

QByteArray setting(bool visible)
{
    QByteArray out = packetHead(pktSetting, settingSize);
    appendU8(out, visible ? settingVisible : settingHidden);
    return out;
}

QByteArray fixed(const QString& text, int size)
{
    if (size <= 0) {
        return QByteArray();
    }
    // Cut before a character, never inside one: half a character reads as U+FFFD on the other side.
    QByteArray out = Names::utf8Prefix(text, size);
    out.append(QByteArray(size - out.size(), '\0'));
    return out;
}

bool is(const QByteArray& packet, quint8 packetId)
{
    return packet.size() >= headSize
           && std::memcmp(packet.constData(), magic, static_cast<size_t>(magicSize)) == 0
           && byteAt(packet, magicSize) == version && byteAt(packet, magicSize + 1) == packetId;
}

bool isOurs(const QByteArray& packet)
{
    if (packet.size() < headSize) {
        return false;
    }
    const quint8 packetId = byteAt(packet, magicSize + 1);
    return is(packet, packetId) && packetId >= pktRequest && packetId <= pktSetting;
}

Request readRequest(const QByteArray& packet)
{
    Request out;
    if (!is(packet, pktRequest) || packet.size() != requestSize) {
        return out;
    }
    const quint32 session = readU32(packet, headSize);
    const int most = readU16(packet, headSize + 20);
    if (session == 0 || most == 0) {
        return out;
    }
    out.session = session;
    out.since = readU64(packet, headSize + 4);
    out.until = readU64(packet, headSize + 12);
    out.most = qMin(most, mostRows);
    out.flags = readU16(packet, headSize + 22);
    out.ok = true;
    return out;
}

Answer readAnswer(const QByteArray& packet)
{
    Answer out;
    if (!is(packet, pktAnswer) || packet.size() != answerSize) {
        return out;
    }
    const int verdictCode = byteAt(packet, headSize + 4);
    if (verdictCode > verdictNothing) {
        return out;
    }
    out.session = readU32(packet, headSize);
    out.verdict = verdictCode;
    out.coverFrom = readU64(packet, headSize + 5);
    out.rows = readU16(packet, headSize + 13);
    out.bytes = readU32(packet, headSize + 15);
    out.ok = true;
    return out;
}

Preview readPreview(const QByteArray& packet)
{
    Preview out;
    if (!is(packet, pktPreview) || packet.size() < previewHeader + 1
        || packet.size() > previewHeader + previewMax) {
        return out;
    }
    Preview row;
    readFileHead(packet, row);
    row.size = readU64(packet, fileTailAt);
    row.width = readU16(packet, fileTailAt + 8);
    row.height = readU16(packet, fileTailAt + 10);
    row.jpeg = packet.mid(previewHeader);
    // A JPEG starts with FF D8 FF.
    if (row.jpeg.size() < 3 || byteAt(row.jpeg, 0) != 0xFF || byteAt(row.jpeg, 1) != 0xD8
        || byteAt(row.jpeg, 2) != 0xFF || row.width < 1 || row.width > previewSideMax
        || row.height < 1 || row.height > previewSideMax || !isPhoto(row.filename)) {
        return out;
    }
    row.ok = true;
    return row;
}

Voice readVoice(const QByteArray& packet)
{
    Voice out;
    if (!is(packet, pktVoice) || packet.size() != voiceSize) {
        return out;
    }
    Voice row;
    readFileHead(packet, row);
    const qint64 size = readU32(packet, fileTailAt);
    row.chunks = readU16(packet, fileTailAt + 4);
    row.sha256 = packet.mid(fileTailAt + 6, keyBytes);
    if (size < 1 || size > voiceMax || row.chunks != chunksOf(size)
        || !isVoiceNote(row.filename)) {
        return out;
    }
    row.size = static_cast<int>(size);
    row.ok = true;
    return row;
}

Part readPart(const QByteArray& packet)
{
    Part out;
    if (!is(packet, pktPart) || packet.size() < partHeader + 1
        || packet.size() > partHeader + chunkPayload) {
        return out;
    }
    out.session = readU32(packet, sessionAt);
    out.msgId = packet.mid(msgIdAt, keyBytes);
    out.index = readU16(packet, msgIdAt + keyBytes);
    out.payload = packet.mid(partHeader);
    out.ok = true;
    return out;
}

End readEnd(const QByteArray& packet)
{
    End out;
    if (!is(packet, pktEnd) || packet.size() != endSize) {
        return out;
    }
    const int status = byteAt(packet, headSize + 4);
    if (status > statusStopped) {
        return out;
    }
    out.session = readU32(packet, headSize);
    out.status = status;
    out.rows = readU16(packet, headSize + 5);
    out.newest = readU64(packet, headSize + 7);
    out.ok = true;
    return out;
}

int readSetting(const QByteArray& packet)
{
    if (!is(packet, pktSetting) || packet.size() != settingSize) {
        return settingUnknown;
    }
    const int value = byteAt(packet, headSize);
    return value > settingVisible ? settingUnknown : value;
}

int chunksOf(qint64 size)
{
    return static_cast<int>((size + chunkPayload - 1) / chunkPayload);
}

bool isPhoto(const QString& filename)
{
    const int dot = filename.lastIndexOf(QLatin1Char('.'));
    if (dot <= 0) {
        return false;
    }
    const QString extension = filename.mid(dot + 1).toLower();
    for (const char* photo : photoExtensions) {
        if (extension == QLatin1String(photo)) {
            return true;
        }
    }
    return false;
}

bool isVoiceNote(const QString& filename)
{
    // KHANDAQ (14.12.2026): the one rule of a voice note's name (Air::isVoiceNote).
    return Air::isVoiceNote(filename);
}

bool voiceMatches(const Voice& head, const QByteArray& whole)
{
    return whole.size() == head.size && head.sha256.size() == keyBytes
           && QCryptographicHash::hash(whole, QCryptographicHash::Sha256) == head.sha256;
}

int takePart(VoiceAssembly* assembly, const Part& piece)
{
    if (assembly == nullptr || !assembly->head.ok || !piece.ok
        || piece.session != assembly->head.session || piece.msgId != assembly->head.msgId) {
        return partIgnored;
    }
    const int expected = qMin(chunkPayload, assembly->head.size - assembly->bytes.size());
    if (piece.index != assembly->nextIndex || piece.payload.size() != expected) {
        *assembly = VoiceAssembly();
        return partDropped;
    }
    assembly->bytes.append(piece.payload);
    ++assembly->nextIndex;
    if (assembly->nextIndex < assembly->head.chunks) {
        return partTaken;
    }
    if (!voiceMatches(assembly->head, assembly->bytes)) {
        *assembly = VoiceAssembly();
        return partDropped;
    }
    return partWhole;
}

// ---- the setting (section 1) ----

int settingAfter(const QByteArray& groupChatId, bool fromFounder, const QByteArray& packet,
                 int held)
{
    if (Community::isCommunity(groupChatId)) {
        return settingVisible;
    }
    if (!fromFounder) {
        return held;
    }
    const int value = readSetting(packet);
    return value == settingUnknown ? held : value;
}

// ---- the candidates (rule 15) ----

QVector<QString> candidates(const QVector<Peer>& peers, const QVector<QString>& asked)
{
    QSet<QString> done;
    for (const QString& key : asked) {
        done.insert(key.toUpper());
    }
    QVector<QString> keys;
    for (const Peer& peer : peers) {
        const QString key = peer.key.toUpper();
        if (peer.online && !peer.own && !peer.observer && key.size() == 2 * keyBytes
            && !done.contains(key) && !keys.contains(key)) {
            keys.append(key);
        }
    }
    // Upper-case hex of one length sorts as its bytes do.
    std::sort(keys.begin(), keys.end());
    return keys;
}

// ---- what a server sends (rules 9 to 12) ----

int formOf(const Row& row)
{
    if (row.text) {
        return formText;
    }
    if (row.bytes <= wholeFileMax) {
        return formWhole;
    }
    if (isVoiceNote(row.filename)) {
        return row.bytes <= voiceMax ? formVoice : formNone;
    }
    if (isPhoto(row.filename) && row.preview >= 0 && row.preview <= previewMax) {
        return formPreview;
    }
    return formNone;
}

Selection select(const QVector<Row>& rows, qint64 since, qint64 until, int most,
                 qint64 nowSeconds)
{
    const qint64 low = qMax(since, nowSeconds - windowSeconds);
    const qint64 high = until != 0 ? until : nowSeconds + clockSlackSeconds;
    const int take = qMin(most, mostRows);
    QVector<int> eligible;
    for (int i = 0; i < rows.size(); ++i) {
        const Row& row = rows.at(i);
        if (!row.firstHand || row.privateRow || row.deleted || row.pending || !row.hasAuthor
            || row.ts < low || row.ts >= high || formOf(row) == formNone) {
            continue;
        }
        eligible.append(i);
    }
    // Newest first: by the time on the row, then by the order stored, the later first.
    std::sort(eligible.begin(), eligible.end(),
              [&rows](int a, int b) { return byTimeNewestFirst(rows, a, b); });
    Selection out;
    for (int n = 0; n < eligible.size() && n < take; ++n) {
        Pick pick;
        pick.row = rows.at(eligible.at(n));
        pick.form = formOf(pick.row);
        pick.bytes = pick.form == formPreview ? pick.row.preview : pick.row.bytes;
        if (out.bytes + pick.bytes > serveBytes) {
            if (pick.form == formText) {
                break;
            }
            continue;
        }
        out.bytes += pick.bytes;
        out.send.append(pick);
    }
    std::reverse(out.send.begin(), out.send.end());
    return out;
}

// ---- the server's verdict (rules 17 and 22) ----

int verdict(const ServerState& state)
{
    if (state.setting == settingHidden) {
        return verdictHidden;
    }
    if (state.setting != settingVisible) {
        return verdictUnknown;
    }
    const bool phoneLow =
        state.phone && !state.charging && (state.battery < batteryMinPercent || state.saver);
    if (state.servingNow || state.lastHour >= servesPerHour || state.lastDay >= servesPerDay
        || state.servedAskerToday || phoneLow) {
        return verdictBusy;
    }
    return state.rowsInWindow == 0 ? verdictNothing : verdictServing;
}

// ---- the new member's side (rules 19 and 27) ----

int accept(bool sessionOpen, bool fromServer, qint64 since, qint64 nowSeconds, qint64 ts)
{
    if (!sessionOpen || !fromServer) {
        return acceptToday;
    }
    return ts >= since - clockSlackSeconds && ts <= nowSeconds + clockSlackSeconds ? acceptSession
                                                                                  : acceptDrop;
}

bool qaSkipsRecentSync(bool debugBuild, const QByteArray& value)
{
    return debugBuild && !value.isEmpty() && value != QByteArrayLiteral("0");
}

bool qaSkipsRecentSyncHere()
{
#ifdef NDEBUG
    constexpr bool debugBuild = false;
#else
    constexpr bool debugBuild = true;
#endif
    return qaSkipsRecentSync(debugBuild, qgetenv(qaNoRecentSyncVariable));
}

int acceptOfNoServeHere()
{
    return qaSkipsRecentSyncHere() ? acceptDrop : acceptToday;
}

Request next(const Request& current, int status, int got, qint64 newest, int answerRows,
             qint64 coverFrom, int servesDone, int probesDone)
{
    Request out;
    if (servesDone >= servesPerAttempt || probesDone >= probesPerAttempt) {
        return out;
    }
    const int left = current.most - got;
    if (status != statusComplete) {
        if (got == 0) {
            out = current;
            out.ok = true;
            return out;
        }
        if (left <= 0) {
            return out;
        }
        out = current;
        out.since = newest;
        out.most = left;
        out.ok = true;
        return out;
    }
    if (answerRows >= current.most || coverFrom <= current.since || left <= 0) {
        return out;
    }
    out = current;
    out.until = coverFrom;
    out.most = left;
    out.ok = true;
    return out;
}

void ServeSessions::asked(const QByteArray& chatId, const QByteArray& server,
                          const Request& request, qint64 nowMs)
{
    if (chatId.isEmpty() || server.isEmpty() || !request.ok || request.session == 0) {
        return;
    }
    Awaited wait;
    wait.server = server;
    wait.session = request.session;
    wait.since = request.since;
    wait.askedMs = nowMs;
    awaited.insert(chatId, wait);
}

bool ServeSessions::answered(const QByteArray& chatId, const QByteArray& member,
                             const Answer& answer, qint64 nowMs)
{
    const auto wait = awaited.constFind(chatId);
    if (wait == awaited.constEnd() || member.isEmpty() || member != wait->server || !answer.ok
        || answer.session != wait->session) {
        return false;
    }
    const Awaited asked = *wait;
    awaited.erase(wait);
    if (answer.verdict != verdictServing || nowMs - asked.askedMs > answerWaitMs) {
        return false;
    }
    const Open* const held = live(chatId, nowMs);
    if (held && held->mirrored) {
        return false;
    }
    Open opened;
    opened.server = asked.server;
    opened.session = asked.session;
    opened.since = asked.since;
    opened.openedMs = nowMs;
    sessions.insert(chatId, opened);
    return true;
}

void ServeSessions::open(const QByteArray& chatId, const QByteArray& server, quint32 session,
                         qint64 since)
{
    if (chatId.isEmpty() || server.isEmpty() || session == 0) {
        return;
    }
    awaited.remove(chatId);
    const auto held = sessions.find(chatId);
    if (held != sessions.end() && held->server == server && held->session == session) {
        held->mirrored = true;
        return;
    }
    Open opened;
    opened.server = server;
    opened.session = session;
    opened.since = since;
    opened.mirrored = true;
    sessions.insert(chatId, opened);
}

void ServeSessions::close(const QByteArray& chatId, quint32 session)
{
    const auto held = sessions.find(chatId);
    if (held != sessions.end() && held->session == session) {
        sessions.erase(held);
    }
}

int ServeSessions::accepts(const QByteArray& chatId, const QByteArray& relayer, qint64 nowMs,
                           qint64 nowSeconds, qint64 ts, qint64 bytes)
{
    const Open* const held = live(chatId, nowMs);
    if (!held) {
        return acceptToday;
    }
    const int verdictOfRow =
        accept(true, !relayer.isEmpty() && relayer == held->server, held->since, nowSeconds, ts);
    if (verdictOfRow == acceptSession
        && (held->rows >= mostRows || held->bytes + bytes > serveBytes)) {
        return acceptDrop;
    }
    return verdictOfRow;
}

quint32 ServeSessions::kept(const QByteArray& chatId, qint64 bytes)
{
    const auto held = sessions.find(chatId);
    if (held == sessions.end()) {
        return 0;
    }
    ++held->rows;
    held->bytes += bytes;
    return held->session;
}

QByteArray ServeSessions::server(const QByteArray& chatId, qint64 nowMs)
{
    const Open* const held = live(chatId, nowMs);
    return held ? held->server : QByteArray();
}

bool ServeSessions::isEmpty() const
{
    return sessions.isEmpty();
}

ServeSessions::Open* ServeSessions::live(const QByteArray& chatId, qint64 nowMs)
{
    const auto held = sessions.find(chatId);
    if (held == sessions.end()) {
        return nullptr;
    }
    if (!held->mirrored && nowMs - held->openedMs > answerWaitMs) {
        sessions.erase(held);
        return nullptr;
    }
    return &held.value();
}

} // namespace NewMemberHistory
} // namespace Air
