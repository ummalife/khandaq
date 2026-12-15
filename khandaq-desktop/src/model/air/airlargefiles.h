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

#pragma once

#include "src/core/khandaqlimits.h"
#include "src/model/air/airpreferences.h"

#include <QByteArray>
#include <QHash>
#include <QString>
#include <QSize>
#include <QStringList>
#include <QVector>
#include <QtGlobal>

#include <atomic>

#include <deque>
#include <functional>

/**
 * KHANDAQ (task 14): the numbers of docs/LARGE-FILES.md, as tools/large-files says them in
 * large_file_vectors.json, which airlargefiles_test runs: the verdict of a size, the chunks of a
 * group file, the room a file needs, the percent, the speed and the time left with their words, the
 * rule of the notice for old members, the window of the requests for missing chunks, the v2 BEGIN
 * and the question before a long send. Android has the same in LargeFileRules.java.
 */
namespace Air {
namespace LargeFiles {

/** The cap of a file, to a person and in a group (section 2): 2 GiB. */
constexpr qint64 capBytes = static_cast<qint64>(KHANDAQ_MAX_FILE_TRANSFER_BYTES);
/** The most a group file of v1 weighs, which every client takes: 200 MiB. */
constexpr qint64 v1GroupCapBytes = static_cast<qint64>(KHANDAQ_V1_FILE_TRANSFER_BYTES);
/** The payload of a chunk of a group file, of v1 and v2. */
constexpr qint64 chunkPayload = 36952;
static_assert(chunkPayload == static_cast<qint64>(NGC_CHUNK_PAYLOAD_MAX),
              "a chunk of the contract is the largest a packet of toxcore carries");

/**
 * Section 3: receiving and sending v2 ship in one release, and a member takes v2 only once every
 * client does. Until the last commit of the series this build sends no group file over 200 MiB: a
 * constant of the build, not a setting, as LargeFileRules.GROUP_V2_SEND on Android.
 */
constexpr bool groupV2Send = false;

/** The largest group file a build sends: the cap with v2 sending on, the v1 cap with it off. */
constexpr qint64 groupSendCap(bool v2Send)
{
    return v2Send ? capBytes : v1GroupCapBytes;
}

/** The largest group file this build sends. */
constexpr qint64 groupSendCapBytes = groupSendCap(groupV2Send);

constexpr qint64 noticeHoldMs = 10000;
constexpr int nackRequests = 24;
constexpr qint64 nackWindowMs = 10 * 60 * 1000;
constexpr int nackIndices = 256;
constexpr double rateAlpha = 0.3;
constexpr qint64 etaAfterSeconds = 3;
constexpr qint64 spaceMarginMinBytes = 100000000;
/** Task 24, D2 (section 3): a send to a group asks first when it takes longer than this. */
constexpr qint64 longSendAskSeconds = 15 * 60;

constexpr quint8 versionV1 = 0x01;
constexpr quint8 versionV2 = 0x02;
constexpr int nameField = 255;
constexpr int noticeHashBytes = 8;
/** A v2 BEGIN: the 319 bytes of a v1 BEGIN, the SHA-256 of the file and the notice's hash. */
constexpr int beginV2Length = 6 + 1 + 1 + 32 + 4 + nameField + 8 + 4 + 4 + 32 + noticeHashBytes;

/** What becomes of a file of a size, to a person or to a group (vectors verdicts). */
enum class Verdict
{
    Empty,
    TooLarge,
    /** To a person: it goes. */
    Send,
    /** To a group, as every client takes it. */
    V1,
    /** To a group, as the v2 offer with the notice for old members. */
    V2,
};

Verdict personVerdict(qint64 sizeBytes);
Verdict groupVerdict(qint64 sizeBytes);

/** The chunks of a group file: 58,116 for 2 GiB. */
qint64 chunks(qint64 sizeBytes);

/** The free space a file needs before it is accepted or copied: its size and max(5 %, 100 MB). */
qint64 freeSpaceNeeded(qint64 sizeBytes);
/** Whether freeBytes (-1: not known) leaves room for a file of sizeBytes: an unknown room does. */
bool hasRoom(qint64 sizeBytes, qint64 freeBytes);
/** The bytes free where path is, or on the volume of its nearest folder that is there; -1 unknown. */
qint64 freeBytesAt(const QString& path);

/** Percent done: the floor, and never 100 before the last byte. */
int percent(qint64 doneBytes, qint64 sizeBytes);

/** The words of a time left (vectors etaWords); hours and minutes fill them. */
struct EtaWords
{
    enum class Kind
    {
        LessThanMinute,
        Minutes,
        HoursMinutes,
        MoreThanDay,
    };
    Kind kind = Kind::LessThanMinute;
    qint64 hours = 0;
    qint64 minutes = 0;
};

/** 45 s or less: less than a minute; otherwise whole minutes, rounded half up. */
EtaWords etaWords(qint64 seconds);

/** Seconds left, or -1 while there are none to show: the first 3 s of a pass, and a speed of 0. */
qint64 etaSeconds(qint64 sizeBytes, qint64 doneBytes, double bytesPerSecond, qint64 elapsedSeconds);

/**
 * The speed of a transfer: an exponential average of samples a second apart, the first taken as it
 * is; a second with nothing is a sample of 0. One meter a pass: a resume starts a new one.
 */
class RateMeter
{
public:
    /** The speed after the bytes of one more second. */
    double sample(qint64 bytesThisSecond);
    /** The speed so far, 0 before the first sample. */
    double rate() const;

private:
    double speed = -1.0;
};

/**
 * KHANDAQ (task 14, desktop part 2, section 6): the speed and the time left of one file under way,
 * as its entry shows them (Android TransferRates). One pass from the first bytes seen moving until
 * the file stops, so a resume starts a new one, as does a fall of its bytes. The bytes between two
 * looks count evenly for each whole second between them, so a second with nothing is a sample of 0.
 * The time left shows from 3 s into the pass, while the speed is 1 kB/s or more.
 */
class TransferPass
{
public:
    /** The seconds of one gap counted at most: 30 samples of 0 leave 0.002 % of a speed. */
    static constexpr int mostSamplesAtOnce = 30;
    /** A speed under 1 kB/s is as good as 0 for the time left. */
    static constexpr double stillBytesPerSecond = 1000.0;

    struct Figures
    {
        /** Bytes a second, 0 before the first second of a pass. */
        double bytesPerSecond = 0.0;
        /** Seconds left, or -1 while there is none to show. */
        qint64 etaSeconds = -1;
    };

    /** The file stands at doneBytes of sizeBytes at nowMs (a steady clock), moving. */
    Figures moving(qint64 nowMs, qint64 doneBytes, qint64 sizeBytes);
    /** It stopped: its next bytes start a new pass. */
    void stopped();

private:
    bool started = false;
    qint64 startMs = 0;
    qint64 seenAtMs = 0;
    qint64 seenBytes = 0;
    RateMeter meter;
};

/**
 * KHANDAQ (task 14, desktop part 2, section 6): when the entry of a file under way is drawn again
 * (Android EntryRefresh). The bytes its transfer reports draw it at most twice a second; while none
 * come, it is drawn once a second, and only while it is on screen, so its speed falls and its time
 * left goes; one back on screen is drawn at once. Nothing runs for a file that does not move.
 */
class EntryRedraw
{
public:
    static constexpr qint64 bytesEveryMs = 500;
    static constexpr qint64 stillEveryMs = 1000;

    /** Its transfer says bytes came at nowMs (a steady clock): whether it is drawn now. */
    bool bytesCame(qint64 nowMs) const;
    /** It was drawn at nowMs, its file moving or not. */
    void drawn(qint64 nowMs, bool moving);
    /** It came on screen, or went off it: whether it is drawn now, back on screen and moving. */
    bool onScreen(bool shown);
    /** Whether its clock of a second runs: its file moves and it is on screen. */
    bool ticks() const;
    /** Its clock at nowMs: whether it is drawn now, nothing having drawn it for a second. */
    bool tick(qint64 nowMs) const;

private:
    qint64 drawnMs = -1;
    bool moves = false;
    bool shownNow = false;
};

/**
 * When a group text whose hash a v2 BEGIN named is shown: -1 when it is hidden (its BEGIN came
 * before it, or within 10 s after it), otherwise 10 s after it came. beginAtMs is -1 while no
 * BEGIN came.
 */
qint64 noticeShownAtMs(qint64 textAtMs, qint64 beginAtMs);

/**
 * KHANDAQ (task 14, desktop part 2, section 3): whether a group text reads like the notice for old
 * members in any language: a name isolated (U+2068 before U+2069) and "Khandaq", as Android reads
 * it (LargeFileNotices.looksLikeNotice). Only such a text is held back for its BEGIN.
 */
bool looksLikeNotice(const QString& text);

/**
 * KHANDAQ (task 14, desktop part 2): whether a group file a tap asked for (Accept, Download again,
 * a file of Khandaq Community over 200 MiB) and that was given up says its sender did not send it,
 * in the words of section 10: nothing of it came, so they may hold it no more, or be away. One that
 * came in part, or was not that file, says so on its entry only.
 */
bool tellsNotSent(bool askedByTap, quint64 bytesHere);

/**
 * KHANDAQ (task 14, desktop part 2, section 3): the v2 BEGINs that named a notice, by noticeKey,
 * and what becomes of a group text: shown, hidden as the notice of a file this member gets, or held
 * for noticeHoldMs. The newest `remembered` of this run with their time (steady ms); those of
 * earlier runs are asked of storedHas, and every one is given to store, so a text that history sync
 * brings later is hidden too.
 */
class NoticeBook
{
public:
    enum class Fate
    {
        Show,
        Hide,
        Hold,
    };
    static constexpr int remembered = 512;

    /** A BEGIN of key came at atMs. */
    void beginCame(const QString& key, qint64 atMs);
    /** A live text of the sender of key, of these words, came at atMs. */
    Fate textCame(const QString& key, const QString& text, qint64 atMs) const;
    /** A text held, noticeHoldMs after textAtMs: hidden when its BEGIN came meanwhile. */
    Fate release(const QString& key, qint64 textAtMs) const;
    /** A text history sync brought: hidden when its BEGIN came at any time, else shown at once. */
    Fate syncedTextCame(const QString& key, const QString& text) const;

    std::function<bool(const QString&)> storedHas;
    std::function<void(const QString&)> store;

private:
    /** When the BEGIN of key came: its time in this run, 0 for one of an earlier run, -1 none. */
    qint64 beginAt(const QString& key) const;

    QHash<QString, qint64> begins;
    QStringList order;
};

/** The key of a notice: the group (its chat id), the sender's key in it, and the notice's hash. */
QString noticeKey(const QString& groupKey, const QString& senderKey, const QByteArray& noticeHash);

/**
 * The REQUESTs one receiver sends for one file: at most 24 in a window of 10 minutes that starts
 * again at each progress, a missing chunk that came.
 */
class NackWindow
{
public:
    void progress(qint64 atMs);
    /** Whether a REQUEST may go now; one that may is counted. */
    bool request(qint64 atMs);

private:
    std::deque<qint64> sent;
    qint64 windowStartMs = 0;
};

/**
 * KHANDAQ (task 14, desktop part 2): the SHA-256 of the file at path, read in pieces; empty when it
 * cannot be read. Reads: off the main thread.
 */
QByteArray fileSha256(const QString& path);
/**
 * KHANDAQ (task 14, desktop part 2): as fileSha256, read in pieces of 4 MiB, given up (empty) once
 * stop is set: a file of 2 GiB is not read to its end for a core that goes.
 */
QByteArray fileSha256(const QString& path, const std::atomic_bool& stop);

/**
 * KHANDAQ (task 14, desktop part 2, section 3): the version a group file of sizeBytes goes as: 1 up
 * to 200 MiB, 2 above it (Android NgcGroupFileTransfer.versionOf).
 */
quint8 versionOf(qint64 sizeBytes);
/**
 * The version a group file of ours goes as, 0 when it does not go: over 200 MiB only with v2Send
 * (groupV2Send), and never over the cap (Android NgcGroupFileTransfer.sendVersionOf).
 */
quint8 sendVersionOf(qint64 sizeBytes, bool v2Send);
/** Whether a REQUEST of requestVersion asks for a file of ours of sizeBytes: its version only. */
bool requestServes(quint8 requestVersion, qint64 sizeBytes);

/** The first 8 bytes of SHA-256 over the UTF-8 bytes of the notice, exactly as it is sent. */
QByteArray noticeHash(const QString& noticeText);

/**
 * A v2 BEGIN (02 12): the layout of v1 with the hash of the whole file and the hash of the notice
 * after it. The name is cut at 255 bytes, as v1 cuts it.
 */
QByteArray beginV2(const QByteArray& msgId, const QString& name, qint64 sizeBytes,
                   const QByteArray& fileSha256, const QByteArray& noticeHash, quint32 flags);

// ---- KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the time a group's file was sent ----

/** Where created stands in a 01 11 and a 01 12: right after the message id. */
constexpr int createdOffset = 6 + 1 + 1 + 32;
/** The header of a 01 11 before the file's bytes: magic, version, id, msgId, created, name. */
constexpr int singleHeader = createdOffset + 4 + nameField;
/** A BEGIN of v1 without the tail of section 11.3: the header, size, chunkPayload, chunks. */
constexpr int beginV1Length = singleHeader + 8 + 4 + 4;

/**
 * What a sender writes in created of every packet that starts a file of a group: the whole seconds
 * of the moment its own row of the file is dated by (sentMs); 0, no time, before 1970 or past what
 * four bytes hold. A forward is a new row, so it carries the time of the forward (vectors
 * createdWrite).
 */
quint32 createdOf(qint64 sentMs);

/**
 * The time a group's file says it was sent, in milliseconds, 0 for none (vectors createdRead): the
 * created of a 01 11 holding one byte of file at least, or of a BEGIN of v1 of its 315 bytes or
 * more. A CHUNK, a REQUEST, a BEGIN of v2, whose offset 40 holds its flags, and a packet cut short
 * say none; so does 0, an older sender's.
 */
qint64 createdSentMs(const QByteArray& packet);

/** A v2 BEGIN as it came; valid is false for a packet that is not one or that the rules refuse. */
struct BeginV2
{
    bool valid = false;
    QByteArray msgId;
    quint32 flags = 0;
    QString name;
    qint64 sizeBytes = 0;
    qint64 chunks = 0;
    QByteArray fileSha256;
    QByteArray noticeHash;
};

/**
 * A v2 BEGIN read: not valid for a size of 0 or over the cap, or a chunk payload or a number of
 * chunks that does not match its size. Bits of the flags not known are ignored.
 */
BeginV2 parseBeginV2(const QByteArray& data);

/**
 * Section 8: an earlier Android refuses a file of a person from 200 MiB on, at its offer (its
 * incoming cap was >=), and a cancel of ours within theirLimitCancelMs of the offer is that refusal.
 */
constexpr qint64 earlierAndroidRefusesFrom = v1GroupCapBytes;
constexpr qint64 theirLimitCancelMs = 10000;

/**
 * Whether the person's cancel of our file is their Khandaq refusing its size: a file an earlier
 * Android does not take, not accepted, no byte gone, cancelled within 10 s of its offer. A later
 * cancel, or one after a byte, is the person's own. offeredAtMs is -1 when not known.
 */
bool cancelledByTheirLimit(qint64 sizeBytes, bool accepted, qint64 positionBytes, qint64 offeredAtMs,
                           qint64 nowMs);

/** Section 2: whether a file of theirs comes by itself, waits for a tap, or is refused at its offer. */
enum class AutoDownload
{
    Auto,
    Tap,
    /** Empty, or over the cap. */
    Refuse,
};

/** The most a voice note weighs and still comes by itself under every choice: 4 MiB. */
constexpr qint64 voiceAutoBytes = 4LL * 1024 * 1024;

/**
 * Section 2, "Automatic download", on a computer, for a person's file and a group file alike
 * (vectors autoDownload, device "computer"): Never takes voice notes alone, Small up to limitBytes
 * (at most the cap), Always up to the cap; a voice note (by its name, voiceNote) of up to 4 MiB
 * comes under every choice; Khandaq Community's waits for a tap. A file of exactly the limit comes.
 */
AutoDownload computerAutoDownload(AttachmentMode mode, qint64 limitBytes, qint64 sizeBytes,
                                  bool voiceNote, bool community);

/**
 * KHANDAQ (inbox #106, section 10): asking a person for a file again. The ask is a friend lossless
 * packet, A4 4B 51 01 and the Tox file id, 36 bytes (reofferPacket); the sender offers the file
 * again under its id only when reofferServes says so and its budget of that person allows it
 * (ReofferBudget). An ask that no offer answered within reofferWaitMs is said so on the asker's
 * side.
 */
constexpr quint8 reofferPacketId = 164;
constexpr qint64 reofferFileGapMs = 60000;
constexpr qint64 reofferWindowMs = 10 * 60 * 1000;
constexpr int reofferWindowMax = 8;
constexpr qint64 reofferWaitMs = 30000;
constexpr int reofferLength = 4 + 32;

/** The ask for the file of Tox file id fileId (32 bytes); empty for another id. */
QByteArray reofferPacket(const QByteArray& fileId);
/** The Tox file id an ask names; empty for any other packet. */
QByteArray parseReoffer(const uint8_t* data, size_t length);

/**
 * Whether the sender offers the file again: one it offered to that person, still at its path as it
 * went (its size and its last change), not one it cancelled itself, to a person still its friend
 * and not blocked, and not one whose message it deleted from its own history.
 */
bool reofferServes(bool offeredToThem, bool here, bool same, bool cancelledHere,
                   bool friendNotBlocked, bool deletedHere);

/**
 * The asks of one person the sender answers: one file once in reofferFileGapMs at most, and
 * reofferWindowMax asks in reofferWindowMs in all. Times of a steady clock.
 */
class ReofferBudget
{
public:
    /** Whether the ask for fileId at nowMs is answered; one that is is counted. */
    bool answer(const QByteArray& fileId, qint64 nowMs);

private:
    QHash<QByteArray, qint64> lastByFile;
    std::deque<qint64> answered;
};

/**
 * The files of one person asked for again, by Tox file id, on the asker's side: each ask goes while
 * the person is online (due, then went), at once or once they are back. One that no offer answered
 * within reofferWaitMs of its ask is said once (unanswered), and an offer of it later is still
 * taken (take). A tap on one asked for already asks once more; past limit asks the oldest goes.
 */
class ReofferAsks
{
public:
    static constexpr int limit = 64;

    void ask(const QByteArray& fileId);
    /** The ids whose ask has yet to go. */
    QVector<QByteArray> due() const;
    /** The ask for fileId went at nowMs. */
    void went(const QByteArray& fileId, qint64 nowMs);
    /** The files whose ask no offer answered by nowMs, each once. */
    QVector<QByteArray> unanswered(qint64 nowMs);
    /** Whether fileId was asked for; its ask ends. */
    bool take(const QByteArray& fileId);
    bool isEmpty() const;

private:
    struct Ask
    {
        QByteArray fileId;
        qint64 askedMs = -1;
        bool told = false;
    };
    QVector<Ask> asks;
};

/**
 * KHANDAQ (task 24, D2, section 3): whether a send to a group that takes seconds at the pace of the
 * sender (longSendSeconds) asks first: when it takes more than 15 minutes, whatever the size of its
 * files.
 */
bool longSendAsks(qint64 seconds);

/**
 * The seconds a send to a group of sizeBytes in all takes at the pace of the sender (UploadPace):
 * its packets once a member, to members (at least 1), and once over the relays when one of them is
 * reached over a relay. An estimate: the members and the relays change while it goes.
 */
qint64 longSendSeconds(qint64 sizeBytes, int members, bool relayed);

/**
 * KHANDAQ (task 14, desktop part 2, section 3): what a send to a group is, by the sizes of its
 * files (Android GroupLongSend.Plan). A file over the group's cap, or of no size, is refused by the
 * send itself: it neither asks nor counts.
 */
struct LongSendPlan
{
    /** The bytes of the files that go. */
    qint64 bytes = 0;
    /** The largest of them. */
    qint64 largest = 0;
    /** Whether every one of them fits a personal chat. */
    bool fitsPerson = true;

    /**
     * Task 24, D2: whether the send asks first, to members (at least 1), over a relay to one of
     * them or not (longSendAsks of longSendSeconds); a send of nothing never asks.
     */
    bool asks(int members, bool relayed) const;
};

LongSendPlan longSendPlan(const QVector<qint64>& sizes, qint64 groupCap, qint64 personCap);

/** KHANDAQ (task 24, docs/LARGE-FILES.md 11.1): a file of theirs before its bytes, by its name. */
enum class TheirKind
{
    Photo,
    Video,
    File,
};

/**
 * By the letters after the last dot of the name, in any case (vectors: fileKind). KHANDAQ
 * (12.12.2026, section 11.1): a photo is one only where this computer draws it (drawsPhoto), a file
 * with its name otherwise: an AVIF, a HEIC, a HEIF or a WebP where Qt has no reader for it here.
 */
TheirKind kindBeforeBytes(const QString& name);

/** As kindBeforeBytes(name) on a computer that draws the photos of the extensions draws takes. */
TheirKind kindBeforeBytes(const QString& name, const std::function<bool(const QString&)>& draws);

/**
 * KHANDAQ (12.12.2026, docs/LARGE-FILES.md section 11.1): whether this computer draws a photo of
 * this extension (in any case, without its dot): jpg, jpeg, png and gif in every build; webp, heic,
 * heif and avif only where Qt reads them here, through an image format plugin (the macOS build has
 * HEIF and WebP, the Windows build neither, none has AVIF).
 */
bool drawsPhoto(const QString& extension);

/** Whether a file of this name is a photo by its extension (fileKindOf) this computer draws. */
bool drawsPhotoNamed(const QString& fileName);

/** The box of a photo or a video whose shape is not known yet, width by height; empty: a file. */
QSize boxBeforeShape(TheirKind kind);

/** KHANDAQ (task 24, section 11.2): why a file of theirs stopped coming (vectors: stoppedNote). */
enum class StoppedNote
{
    ByYou,
    AppClosed,
    SenderOffline,
    Silence,
};

StoppedNote stoppedNote(bool byYou, bool appClosed, bool senderOnline);

} // namespace LargeFiles
} // namespace Air
