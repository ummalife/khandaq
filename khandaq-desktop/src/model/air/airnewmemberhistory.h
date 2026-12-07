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

#include <QByteArray>
#include <QHash>
#include <QString>
#include <QVector>
#include <QtGlobal>

namespace Air {

/**
 * KHANDAQ (inbox #137, 04.12.2026): the history a new member of a group gets when its founder
 * allows it, the one rule of every Khandaq client (docs/DESIGN-history-new-members.md; its cases,
 * tools/history/new_member_history_vectors.json, are run by test_airnewmemberhistory). A port of
 * Android's NewMemberHistory, under the same names.
 *
 * Pure: the packets of section 4 and the choices of sections 1 to 3 and 5. What toxcore, the
 * history and the clock say comes in from the caller. A packet that is read gives a struct whose
 * ok is false when a receiver drops it (rule 26).
 */
namespace NewMemberHistory {

/** The NGC custom packets of Khandaq start so (DESIGN-ngc-signed-history-sync.md). */
constexpr quint8 magic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr int magicSize = 6;
constexpr quint8 version = 0x02;
constexpr quint8 pktRequest = 0x60;
constexpr quint8 pktAnswer = 0x61;
constexpr quint8 pktPreview = 0x62;
constexpr quint8 pktVoice = 0x63;
constexpr quint8 pktPart = 0x64;
constexpr quint8 pktEnd = 0x65;
constexpr quint8 pktSetting = 0x66;

/** The sizes of section 4: whole packets, or the header before the bytes of a preview or a part. */
constexpr int requestSize = 32;
constexpr int answerSize = 27;
constexpr int previewHeader = 376;
constexpr int voiceSize = 402;
constexpr int partHeader = 46;
constexpr int endSize = 23;
constexpr int settingSize = 9;

constexpr qint64 windowSeconds = 604800;
constexpr int mostRows = 500;
constexpr qint64 serveBytes = 8388608;
constexpr int wholeFileMax = 36701;
constexpr int previewMax = 36701;
constexpr int previewSideMax = 320;
constexpr int voiceMax = 1048576;
constexpr int chunkPayload = 36952;
constexpr qint64 clockSlackSeconds = 300;
constexpr qint64 answerWaitMs = 8000;
constexpr qint64 stallMs = 30000;
constexpr int servesPerAttempt = 3;
constexpr int probesPerAttempt = 8;
constexpr qint64 attemptMs = 24LL * 3600000LL;
constexpr int servesPerHour = 4;
constexpr int servesPerDay = 24;
constexpr int batteryMinPercent = 30;
/** The end of the name of a voice note (rule 9). */
constexpr char voiceSuffix[] = ".file.m4a";
/** The photo kind of docs/PUSH_PREVIEWS.md, in lower case. */
constexpr const char* photoExtensions[] = {"jpg", "jpeg", "png", "gif", "heic", "heif", "webp"};
constexpr int photoExtensionCount = 7;

/** A name and a filename go as UTF-8 cut at so many bytes, zero padded (01 02, 01 03). */
constexpr int nameBytes = 25;
constexpr int filenameBytes = 255;

/** The verdict of 02 61 (rule 17). */
constexpr int verdictServing = 0;
constexpr int verdictHidden = 1;
constexpr int verdictUnknown = 2;
constexpr int verdictBusy = 3;
constexpr int verdictNothing = 4;

/** The status of 02 65. */
constexpr int statusComplete = 0;
constexpr int statusStopped = 1;
/** Not on the wire: a serve that ended with no 02 65 (rule 18). */
constexpr int statusCut = 2;

/** The setting a member holds: unknown until the founder is heard (rule 3). */
constexpr int settingUnknown = -1;
constexpr int settingHidden = 0;
constexpr int settingVisible = 1;

/** What accept says of a history row. */
constexpr int acceptToday = 0;
constexpr int acceptSession = 1;
constexpr int acceptDrop = 2;

/** How a row of a serve goes (rule 9); formNone: it does not. */
constexpr int formNone = -1;
constexpr int formText = 0;
constexpr int formWhole = 1;
constexpr int formVoice = 2;
constexpr int formPreview = 3;

// ---- packets (section 4) ----

/** 02 60: what a new member asks for. ok: read, or asked by next. */
struct Request
{
    bool ok = false;
    quint32 session = 0;
    qint64 since = 0;
    qint64 until = 0;
    /** 1 to 500: a larger number is taken as 500. */
    int most = 0;
    int flags = 0;
};

/** 02 61: the verdict of a member asked. */
struct Answer
{
    bool ok = false;
    quint32 session = 0;
    int verdict = verdictUnknown;
    qint64 coverFrom = 0;
    int rows = 0;
    qint64 bytes = 0;
};

/** What 02 62 and 02 63 share: whose file it was, when, and its name. */
struct FileRow
{
    bool ok = false;
    quint32 session = 0;
    /** The 32-byte id the group file had. */
    QByteArray msgId;
    /** The author's key in the group, 32 bytes. */
    QByteArray author;
    qint64 ts = 0;
    QString name;
    QString filename;
};

/** 02 62: the preview of a picture; size is the picture's. */
struct Preview : FileRow
{
    qint64 size = 0;
    int width = 0;
    int height = 0;
    QByteArray jpeg;
};

/** 02 63: a voice note whose parts follow. */
struct Voice : FileRow
{
    int size = 0;
    int chunks = 0;
    QByteArray sha256;
};

/** 02 64: a part of a voice note. */
struct Part
{
    bool ok = false;
    quint32 session = 0;
    QByteArray msgId;
    int index = 0;
    QByteArray payload;
};

/** 02 65: the end of a serve. */
struct End
{
    bool ok = false;
    quint32 session = 0;
    int status = statusComplete;
    int rows = 0;
    qint64 newest = 0;
};

QByteArray request(quint32 session, qint64 since, qint64 until, int most, int flags);
QByteArray answer(quint32 session, int verdictCode, qint64 coverFrom, int rows, qint64 bytes);
/** msgId and author go as their first 32 bytes, zero padded. */
QByteArray preview(const Preview& row);
QByteArray voice(const Voice& row);
/** The bytes of payload from offset, length of them (as QByteArray::mid takes them). */
QByteArray part(quint32 session, const QByteArray& msgId, int index, const QByteArray& payload,
                int offset, int length);
QByteArray end(quint32 session, int status, int rows, qint64 newest);
QByteArray setting(bool visible);

/** UTF-8 cut at size bytes before a character, zero padded, as 01 02 and 01 03 carry names. */
QByteArray fixed(const QString& text, int size);

/** Whether the packet starts with the magic, version 2 and that packet id. */
bool is(const QByteArray& packet, quint8 packetId);
/** Whether the packet is one of this contract (02 60 to 02 66). */
bool isOurs(const QByteArray& packet);

Request readRequest(const QByteArray& packet);
Answer readAnswer(const QByteArray& packet);
Preview readPreview(const QByteArray& packet);
Voice readVoice(const QByteArray& packet);
Part readPart(const QByteArray& packet);
End readEnd(const QByteArray& packet);
/** The value of a 02 66, or settingUnknown when it is dropped. */
int readSetting(const QByteArray& packet);

/** How many parts a voice note of size bytes goes in. */
int chunksOf(qint64 size);
bool isPhoto(const QString& filename);
bool isVoiceNote(const QString& filename);

/**
 * KHANDAQ (inbox #137, 04.12.2026): a voice note under way (rule 32), not in Android's
 * NewMemberHistory but in its client: the head that came, the bytes of its parts so far and the
 * index of the part that comes next.
 */
struct VoiceAssembly
{
    Voice head;
    QByteArray bytes;
    int nextIndex = 0;
};

/** What takePart did with a part. */
constexpr int partTaken = 0;
/** The last part came and the SHA-256 matches: bytes is the voice note. */
constexpr int partWhole = 1;
/** Out of order, of another size, or the SHA-256 does not match: the note is dropped. */
constexpr int partDropped = 2;
/** A part of another voice note: the one under way stays. */
constexpr int partIgnored = 3;

/** Whether the bytes are the voice note the head announced: its size and its SHA-256. */
bool voiceMatches(const Voice& head, const QByteArray& whole);
/**
 * Takes a part (read, of the session) into the note under way: in order, every part but the last
 * chunkPayload bytes, the last one the rest; the whole note is checked by voiceMatches.
 */
int takePart(VoiceAssembly* assembly, const Part& piece);

// ---- the setting (section 1) ----

/**
 * What a member holds after a 02 66 from a peer that is, or is not, the founder (rules 4 and 6):
 * Khandaq Community (its chat id of 32 bytes) is Visible whatever any packet says.
 */
int settingAfter(const QByteArray& groupChatId, bool fromFounder, const QByteArray& packet,
                 int held);

// ---- the candidates (rule 15) ----

/** A peer of the group as the new member sees it; key: its key in the group, in hexadecimal. */
struct Peer
{
    QString key;
    bool observer = false;
    bool online = false;
    bool own = false;
};

/**
 * The keys to ask, in upper-case hexadecimal and in order: online, not ours, not observers, not
 * asked yet; the lowest key first.
 */
QVector<QString> candidates(const QVector<Peer>& peers, const QVector<QString>& asked);

// ---- what a server sends (rules 9 to 12) ----

/** A row the server holds, as the rules need it. */
struct Row
{
    qint64 ts = 0;
    bool text = false;
    /** UTF-8 bytes of a text, or the size of a file. */
    qint64 bytes = 0;
    QString filename;
    /** The bytes of the preview the server can make of a picture, or -1 when it cannot. */
    qint64 preview = -1;
    bool firstHand = false;
    bool privateRow = false;
    bool deleted = false;
    bool pending = false;
    bool hasAuthor = false;
    /** Whatever the caller needs back: the id of the row in the history. */
    qint64 tag = 0;
};

/** A row picked for a serve, and how it goes. */
struct Pick
{
    Row row;
    int form = formNone;
    qint64 bytes = 0;
};

/** What a serve sends, oldest first, and its bytes. */
struct Selection
{
    QVector<Pick> send;
    qint64 bytes = 0;
};

/** How a row goes (rule 9), or formNone when it does not. */
int formOf(const Row& row);

/**
 * The rows of a serve (rules 9 to 12): the newest `most` of the window, walked from the newest
 * while they fit in 8 MiB (a file that does not is left out, a text that does not ends the walk),
 * oldest first. rows come in the order the server stored them.
 */
Selection select(const QVector<Row>& rows, qint64 since, qint64 until, int most,
                 qint64 nowSeconds);

// ---- the server's verdict (rules 17 and 22) ----

/** What a member knows of itself when it is asked. */
struct ServerState
{
    int setting = settingUnknown;
    bool servingNow = false;
    int lastHour = 0;
    int lastDay = 0;
    bool servedAskerToday = false;
    bool phone = false;
    bool charging = false;
    int battery = 100;
    bool saver = false;
    int rowsInWindow = 0;
};

int verdict(const ServerState& state);

// ---- the new member's side (rules 19 and 27) ----

/**
 * Whether a history row is taken under the window of an open session, dropped, or left to today's
 * rules (rule 27).
 */
int accept(bool sessionOpen, bool fromServer, qint64 since, qint64 nowSeconds, qint64 ts);

/**
 * KHANDAQ (05.12.2026, QA): the environment variable that leaves a new member of a Debug build with
 * a serve as the only source of the history: set (to anything but empty or "0"), that run asks
 * nobody for the history of the last 130 minutes (01 01, Core::requestGroupHistory), answers
 * nobody's (NewMemberHistoryService::onHistoryAsked), and drops every text (01 02) and file (01 03)
 * of the history that no open serve took (acceptOfNoServeHere), so a live check sees only what a
 * serve brought, on either side of it.
 */
constexpr char qaNoRecentSyncVariable[] = "KHANDAQ_QA_NO_RECENT_SYNC";

/**
 * Whether a build of this kind leaves the history to the serve for this value of
 * qaNoRecentSyncVariable: only a Debug build (debugBuild) with a value set. A Release build never
 * does, whatever the environment says.
 */
bool qaSkipsRecentSync(bool debugBuild, const QByteArray& value);

/**
 * qaSkipsRecentSync for this build (a Debug build is one without NDEBUG) and the environment of
 * this process.
 */
bool qaSkipsRecentSyncHere();

/**
 * What a history row that no open serve takes is given in this run (accept said acceptToday, or
 * no serve is open): acceptToday, as ever, or acceptDrop when qaSkipsRecentSyncHere says so.
 */
int acceptOfNoServeHere();

/**
 * What the new member asks the next candidate after a serve (rule 19); ok is false when the
 * attempt is done. status is statusComplete, statusStopped or statusCut.
 */
Request next(const Request& current, int status, int got, qint64 newest, int answerRows,
             qint64 coverFrom, int servesDone, int probesDone);

/**
 * KHANDAQ (05.12.2026, inbox #137): the serves of the new member as the node judges their rows
 * (rule 27), by the chat id of the group. The node opens a session itself, on its own thread, when
 * the 02 61 that serves the 02 60 it sent comes (answered): the server sends its first rows right
 * after its answer, and toxcore may hand them over in the same iteration, before the service on
 * the thread of the window has read the answer. Opened by the service alone, that first row was
 * judged with no session open, and the oldest row of a serve, older than 200 minutes, was lost.
 * The service mirrors the session (open keeps it with what it took) and closes it. One the service
 * never mirrors, its wait for the answer being over, goes after answerWaitMs.
 */
class ServeSessions
{
public:
    /**
     * The node sent this request (02 60) to server at nowMs (a monotonic clock): the answer
     * awaited in the group, in place of any awaited before.
     */
    void asked(const QByteArray& chatId, const QByteArray& server, const Request& request,
               qint64 nowMs);
    /**
     * An answer (02 61) of member came at nowMs. One to the request awaited from that member ends
     * the wait; when it serves within answerWaitMs, its session opens, its window from the
     * request's since, unless the service holds another open. True when it opened.
     */
    bool answered(const QByteArray& chatId, const QByteArray& member, const Answer& answer,
                  qint64 nowMs);
    /**
     * The service took a serve (rule 18): the session open already under that server and id stays
     * as it is, with what it took; any other opens in its place.
     */
    void open(const QByteArray& chatId, const QByteArray& server, quint32 session, qint64 since);
    /** The session with that id, open in the group, closes. */
    void close(const QByteArray& chatId, quint32 session);
    /**
     * What accept says of a row relayer relayed in the group, of time ts and that many bytes, at
     * nowMs and nowSeconds, within the session's own bounds (rule 30): a row past them is dropped.
     */
    int accepts(const QByteArray& chatId, const QByteArray& relayer, qint64 nowMs,
                qint64 nowSeconds, qint64 ts, qint64 bytes);
    /**
     * A row accepts took under the session of the group was kept: counted. The id of the session;
     * 0 when none is open.
     */
    quint32 kept(const QByteArray& chatId, qint64 bytes);
    /** The key of the server of the session open in the group at nowMs; empty when none is. */
    QByteArray server(const QByteArray& chatId, qint64 nowMs);
    /** Whether no session is open in any group. */
    bool isEmpty() const;

private:
    struct Awaited
    {
        QByteArray server;
        quint32 session = 0;
        qint64 since = 0;
        qint64 askedMs = 0;
    };
    struct Open
    {
        QByteArray server;
        quint32 session = 0;
        qint64 since = 0;
        int rows = 0;
        qint64 bytes = 0;
        bool mirrored = false;
        qint64 openedMs = 0;
    };
    /** The session open in the group; one the service did not mirror in time is closed first. */
    Open* live(const QByteArray& chatId, qint64 nowMs);

    QHash<QByteArray, Awaited> awaited;
    QHash<QByteArray, Open> sessions;
};

} // namespace NewMemberHistory
} // namespace Air
