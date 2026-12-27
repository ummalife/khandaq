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
#include "src/core/toxfile.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/systemmessage.h"

#include <QByteArray>
#include <QString>
#include <QStringList>
#include <QVector>

#include <functional>

class QIODevice;

/**
 * Files, voice notes and calls as entries of the transcript (E8, E9), apart from any widget: what a
 * file entry says and offers in each state of its transfer, the length of a voice note, and the
 * call rows of the history read as one entry per call. The rules are those of design/DESIGN.md,
 * "Files, voice and calls on the phone", as khandaq-ios/Antidote/AirFileEntry.swift and
 * AirCalls.swift have them; the transfers stay Tox file transfers and the history keeps its rows.
 */
namespace Air {

// ---- files ----

/**
 * KHANDAQ (task 14): a cap as the words say it: counted in binary units, written in the decimal
 * units every size is shown in (200 MiB says "200 MB", 2 GiB "2 GB"). That is a little under the
 * cap, so no file the words allow is refused. A cap of no whole unit is said as it is. Android
 * works it out the same way (OutgoingFileLimit.shownBytes).
 */
constexpr qint64 shownLimitBytes(std::uint64_t capBytes)
{
    return (capBytes >= (1ULL << 30) && capBytes % (1ULL << 30) == 0)
               ? static_cast<qint64>(capBytes / (1ULL << 30) * 1000000000ULL)
               : ((capBytes >= (1ULL << 20) && capBytes % (1ULL << 20) == 0)
                      ? static_cast<qint64>(capBytes / (1ULL << 20) * 1000000ULL)
                      : static_cast<qint64>(capBytes));
}

/**
 * The most a file may weigh, as the clients say it: the cap of the transport
 * (KHANDAQ_MAX_FILE_TRANSFER_BYTES) in the words of shownLimitBytes, so a new cap changes the words
 * by itself. A person's file, sent and taken.
 */
constexpr qint64 fileLimitShownBytes = shownLimitBytes(KHANDAQ_MAX_FILE_TRANSFER_BYTES);
static_assert(fileLimitShownBytes == 2000LL * 1000 * 1000, "the words follow the cap of 2 GiB");

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): the most a group file this build sends may
 * weigh, as the clients say it: "200 MB" while v2 sending is off (LargeFiles::groupV2Send).
 */
constexpr qint64 groupFileLimitShownBytes =
    shownLimitBytes(static_cast<std::uint64_t>(LargeFiles::groupSendCapBytes));

/**
 * The voice note of the phones: a Tox file whose name ends in ".file.m4a", in any case. Only the
 * name says so; nothing about the file is trusted from it.
 */
bool isVoiceNote(const QString& fileName);

/**
 * KHANDAQ (inbox #86): the most a voice note of the person may weigh and still come by itself
 * whatever "Download attachments" says, as iOS takes one (VoiceMessageHelper
 * .maxAutoFetchVoiceNoteSize, 4 MiB). Android takes every voice note.
 */
constexpr qint64 voiceNoteByItselfBytes = LargeFiles::voiceAutoBytes;

/**
 * KHANDAQ (inbox #86): whether a file of the person comes by itself as a voice note whatever
 * "Download attachments" says, as on the phones: a voice note (isVoiceNote) of 1 byte up to
 * voiceNoteByItselfBytes. It goes to voiceNoteFolder, where Listen takes a voice note too.
 */
bool voiceNoteComesByItself(const QString& fileName, qint64 size);

/**
 * KHANDAQ (0.2.64): what a file is, as a notification says it on every client
 * (docs/PUSH_PREVIEWS.md, "Kinds from a file"): a voice note (isVoiceNote), a video, a photo, or
 * any other file.
 */
enum class FileKind
{
    File,
    Voice,
    Video,
    Photo,
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md): a video message, a "circle": an .mp4 whose file id
     * is a circle's tag (fileKindOf with the id). A notification and a reaction tell of it as of a
     * video (the push kind "video").
     */
    Circle,
};

/**
 * KHANDAQ (0.2.64): the kind of a file by its name alone, in any case: a video ends in mp4, mov,
 * m4v, webm, mkv, 3gp, 3gpp (MED-29) or avi, a photo in jpg, jpeg, png, gif, heic, heif or webp.
 * A name that is nothing but its extension is a file, as ".file.m4a" is no voice note. Nothing
 * about the file is trusted from it.
 */
FileKind fileKindOf(const QString& fileName);
/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 3): the kind of a file with its size and its
 * 32-byte file id: a circle when the id reads as one, the name ends in "mp4" in any case and the size
 * is 1 byte to the cap of a circle (Air::VideoMessage::kindOf); else what the name says.
 */
FileKind fileKindOf(const QString& fileName, qint64 size, const QByteArray& fileId);
/**
 * KHANDAQ (MSG-02, tools/replies `labelsOnTheWire`): whether a file is an audio file by its name
 * alone, as the phones tell it by the type their system gives the name (iOS UTType audio, Android
 * an audio MIME type): m4a, m4b, aac, mp3, wav, aif, aiff, aifc, caf, flac, ogg, oga, opus, wma, amr, mid or
 * midi, in any case. A voice note is a voice note first (fileKindOf), and whether this build can play
 * the file (AirVoiceDecoder::canReadAudioFile) does not count.
 */
bool isAudioFileName(const QString& fileName);

/**
 * KHANDAQ (inbox #44): how long after a photo or a video a text of its author may come and still be
 * its caption, on both phones (ChatCaptionHelper on Android, ChatGroupController.isCaption on iOS).
 */
constexpr qint64 captionWindowMs = 5000;

/**
 * KHANDAQ (inbox #44): whether the text right after a file in the transcript is that file's
 * caption, by the rule of both phones: the file is a photo or a video (fileKindOf), the text has
 * the same author (RunKey::author) and came 0 to captionWindowMs after it, and it has words of
 * its own (plainMessageBody) that are no shared place (messageLocation) and do not open with the
 * line of a forward (forwardHeaders, inbox #153). A phone draws a caption
 * inside the photo's bubble; the transcript keeps it an entry of its own, for a reply, an edit and
 * a copy, in the run of its photo: the author is not named again over it.
 * @param raw The text as it came, with any reply header and block of mentions
 */
bool isCaption(const RunKey& file, const QString& fileName, const RunKey& text,
               const QString& raw);

/**
 * The folder voice notes go to, in the data folder of the app (appDataDir): they are listened to,
 * not kept as files, so they come there without the question where to save them.
 */
QString voiceNoteFolder(const QString& appDataDir);
/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md): the folder video messages of a person go to when a tap
 * takes one, in the data folder of the app: they are watched in the app, not kept as files.
 */
QString videoMessageFolder(const QString& appDataDir);

/**
 * Where a received file goes when nobody is asked where: in folder under its own name, or, while a
 * file of that name is there (taken), with " (1)", " (2)" ... after the part before its first dot,
 * as the files accepted by themselves are named (Widget::acceptFileTransfer). The name is the
 * sender's, cleaned on Windows only (CoreFile::getCleanFileName): only its last part is taken, so
 * the file goes into folder whatever path it names.
 * @return The path; empty for an empty name.
 */
QString freeFilePath(const QString& folder, const QString& fileName,
                     const std::function<bool(const QString&)>& taken);

/**
 * KHANDAQ (0.2.57): a file of the person is written under a name of its own until all of it is
 * here: the path it goes to with this after it (partFilePath). Whole, it takes that path
 * (wholeFilePath); one that will not come leaves nothing behind, and one that may still go on
 * keeps what came under this name. Until all of it is here, nothing in its folder has its name.
 */
extern const char partFileSuffix[];
/** Where a file going to path is written until it is whole; empty for an empty path. */
QString partFilePath(const QString& path);
/** Whether a file is written at path until it is whole (partFilePath). */
bool isPartPath(const QString& path);
/** The path the file written at path goes to once whole: path itself unless it is a part. */
QString wholeFilePath(const QString& path);
/**
 * The part for a file that starts again beside the one at path (a part, or a file of an older
 * build written under its own name): the part of the first free name (freeFilePath) of the file
 * it goes to, where neither that file nor its part is taken. Empty for an empty name.
 */
QString freePartPath(const QString& path, const std::function<bool(const QString&)>& taken);

/**
 * KHANDAQ (beta feedback 2026-11-22): the files the dialog before sending lists once Add more chose
 * more: those listed, in their order, then each one chosen that is not among them yet, in the order
 * the system dialog gave them. A path written another way ("a/./b") is the same file.
 */
QStringList withMoreFiles(const QStringList& listed, const QStringList& chosen);

/** What a file entry offers, in the order it shows them. */
enum class FileAction
{
    Accept,
    Decline,
    Pause,
    Resume,
    Cancel,
    SendAgain,
    Open,
    ShowInFolder,
    /**
     * KHANDAQ (inbox #106): a file of Khandaq Community that is here already, held
     * (FileFacts::held), waits for a tap: the tap writes it where the files of the group go and
     * shows it. It was Accept, which said that the file still had to come. KHANDAQ (X-5): no file
     * is held since 10.12.2026; one of Khandaq Community waits for Accept, which fetches it.
     */
    Show,
    /**
     * KHANDAQ (inbox #106, task 14): a file of a member, or of a person, that stopped coming, was
     * declined or was cancelled here: the tap asks its sender for it again (packet 0x14 in a group,
     * 164 between two people), in the same entry.
     */
    DownloadAgain,
};

/** The line of words under the name. */
enum class FileNote
{
    None,
    /**
     * "900 MB left", while it moves; KHANDAQ (task 14, desktop part 2, section 6): with a time
     * left, "1.2 GB of 2.1 GB, 3.4 MB/s, 5 min left".
     */
    Left,
    /** We paused it. */
    Paused,
    /** The other side paused it: only they can go on. */
    PausedThere,
    /** Ours, offered and not yet accepted: "Waits for Yusuf to accept it". */
    WaitsAccept,
    /** Ours, into a group that has nobody to send it to now. */
    WaitsMembers,
    /**
     * KHANDAQ (UX-1, 03.12.2026): ours, into a group, while our own node is not online: it waits
     * in transit for the node, and nothing is known of the members (FileEntryState::network).
     */
    WaitsOwnNode,
    /**
     * Theirs stopped before the end, or was declined or cancelled here. It is asked for again
     * (FileAction::DownloadAgain): a group file from its sender with packet 0x14, a person's with
     * packet 164 (docs/LARGE-FILES.md section 10).
     */
    DownloadStopped,
    /**
     * KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): why theirs stopped, by the first that
     * holds: the person stopped or declined it here; its sender is offline now; nothing came from
     * its sender for the time the transfer waits. Each is asked for again as DownloadStopped is.
     */
    StoppedByYou,
    StoppedSenderOffline,
    StoppedSilence,
    /**
     * KHANDAQ (MED-20, docs/LARGE-FILES.md section 11.2): a file of a member that was under way
     * when the app was closed (FileFacts::stoppedAtClose): nothing of it is kept across a start.
     */
    StoppedAppClosed,
    /**
     * KHANDAQ (inbox #36): theirs, cancelled by its sender before the end. Nothing went wrong
     * here: it comes again only if they send it again.
     */
    CancelledThere,
    /** Ours stopped before the end. */
    NotSent,
    /**
     * KHANDAQ (0.2.57): the friend went offline in the middle of it; it goes on by itself, from
     * where it stopped, once they are back.
     */
    WaitsConnection,
};

/** What the entry knows about its transfer. */
struct FileFacts
{
    ToxFile::FileStatus status = ToxFile::INITIALIZING;
    bool incoming = false;
    bool pausedHere = false;
    bool pausedThere = false;
    qint64 size = 0;
    /** The share moved so far, 0 to 1. */
    double progress = 0;
    /**
     * KHANDAQ (task 14, desktop part 2, section 6): the speed of its pass and its time left
     * (LargeFiles::TransferPass); -1: none to show. What moved, in bytes; -1: only its share is
     * known.
     */
    double bytesPerSecond = 0;
    qint64 etaSeconds = -1;
    qint64 bytesDone = -1;
    /**
     * A group file: nobody pauses it. KHANDAQ (inbox #106, task 14): one of a member that waits
     * for a tap (Air::LargeFiles::computerAutoDownload) is accepted or declined here, one that
     * comes is cancelled here, and one that stopped is asked for again; nothing of it is said to
     * the group.
     */
    bool group = false;
    /** A voice note plays from its own row instead of opening. */
    bool voiceNote = false;
    /** The finished file is at its path on this computer. */
    bool here = false;
    /** Ours stopped, the file is still at its path and the person is online: it can go again. */
    bool canSendAgain = false;
    /** KHANDAQ (0.2.57): the friend went offline in the middle of it (ToxFile::connectionLost). */
    bool waitsConnection = false;
    /** KHANDAQ (inbox #36): theirs, and its sender cancelled it (ToxFile::cancelledThere). */
    bool cancelledThere = false;
    /**
     * KHANDAQ (task 24, section 11.2): the sender of theirs is online now (a person, or a member of
     * the group). Says why it stopped.
     */
    bool senderOnline = true;
    /**
     * KHANDAQ (MED-20, section 11.2): theirs, of a group, was under way when the app was closed
     * (ToxFile::stoppedAtClose).
     */
    bool stoppedAtClose = false;
    /**
     * KHANDAQ (0.2.57): a group file of someone else that came and waits for a tap to be written
     * (ToxFile::held); only Khandaq Community held its files, until X-5. Its action is Show.
     */
    bool held = false;
    /**
     * KHANDAQ (UX-1, 03.12.2026, head-and-field, "Our own node is off or connecting"): our own
     * node. While it is not online, ours into a group waits for it, not for its members.
     */
    NetworkState network = NetworkState::Direct;
};

struct FileEntryState
{
    /** The share moved, 0 to 1, for the bar; negative while nothing moves. */
    double progress = -1;
    FileNote note = FileNote::None;
    /** For FileNote::Left: what is still to come, in bytes. */
    qint64 bytesLeft = 0;
    /**
     * For FileNote::Left with a time left (etaSeconds >= 0): what moved, the size and the speed
     * (section 6).
     */
    qint64 bytesDone = 0;
    qint64 bytesTotal = 0;
    double bytesPerSecond = 0;
    qint64 etaSeconds = -1;
    /** For FileNote::WaitsOwnNode: the state of our own node, which the words follow. */
    NetworkState network = NetworkState::Direct;
    QVector<FileAction> actions;

    /** The note says that the transfer failed (in the danger colour) rather than how it goes. */
    bool isProblem() const;
};

FileEntryState fileEntryState(const FileFacts& facts);

/**
 * The mark of a file of ours: two checks once the person has all of it, a clock while it waits or
 * moves (amber while they are offline), red when it stopped.
 */
EntryStatus fileStatus(ToxFile::FileStatus status, bool personOnline);
/** The mark of a file; one that waits for its friend to come back waits as an offer does. */
EntryStatus fileStatus(const ToxFile& file, bool personOnline);
/**
 * KHANDAQ (MED-19, 14.12.2026): the mark of a circle of ours in a group, on the plate of its time:
 * the clock of transit while it waits in the group's queue for a member or for our own node
 * (PAUSED: FileNote::WaitsMembers, WaitsOwnNode), as a text that waits; none else, a group file
 * having no receipt. A file of ours in a person's chat has its mark already (fileStatus), the
 * clock while it waits for the person to take it (FileNote::WaitsAccept) among them.
 */
EntryStatus groupCircleStatus(ToxFile::FileStatus status);

/**
 * KHANDAQ (0.2.57): whether a file of the person is an offer the window answers (an entry, the
 * downloads rule, an alert): theirs and not yet accepted. One that waits for its sender is none:
 * CoreFile only shows again, in its entry, an offer whose sender went offline.
 */
bool isOffer(const ToxFile& file);

/**
 * KHANDAQ (0.2.57): what a file of theirs this side has is, for an offer of a file with its id
 * (fileResume): the id, the size and the state of its entry, whether it was accepted, and how much
 * of it the file it goes to holds.
 */
struct FileHere
{
    QByteArray id;
    qint64 size = 0;
    ToxFile::FileStatus status = ToxFile::INITIALIZING;
    /** It was accepted, and what came of it went to its path. */
    bool accepted = false;
    /** The bytes at its path; 0 when there is nothing there. */
    qint64 bytes = 0;
    /** The person cancelled or declined it (ToxFile::refusedHere). */
    bool refused = false;
    /**
     * What is at its path is what came of it (isOwnPart), and no later file goes there: only then
     * does it go on in that file.
     */
    bool ownPart = false;
};

/** What an offer does with the entry of the same file (fileResume). */
struct FileResume
{
    enum class Step
    {
        /** Another file: a new entry, as for any offer. */
        NewEntry,
        /**
         * All of it is here already, and its sender did not learn it before the connection went:
         * the last byte comes once more, so both sides end, and nothing here changes.
         */
        EndQuietly,
        /** It goes on in its entry by itself from offset, since it was accepted. */
        GoOn,
        /** It waits in its entry for Accept, or for the downloads rule, from the start. */
        WaitInEntry,
        /**
         * The person cancelled or declined it: it waits in its entry for their tap, from the
         * start, and never comes by itself. Declined again, its sender learns it.
         */
        AskAgain,
    };
    Step step = Step::NewEntry;
    /** Where it goes on from, in bytes: what toxcore seeks to before the accept. */
    qint64 offset = 0;
    /**
     * For GoOn: what is at its path may not be what came of it, so it goes on from the start under
     * a free name beside it (freePartPath), and that file stays as it is.
     */
    bool newPath = false;
};

/**
 * KHANDAQ (0.2.57): the standard resume of toxcore. The sender offers the file again with the same
 * id, kind, size and name; this side seeks to what it has before it accepts. Another id or another
 * size is another file. What is here goes on from its length; a file that is whole goes on from
 * its last byte, which comes once more. What is at its path goes on only when it is what came of
 * it (FileHere::ownPart); otherwise, or when it is longer than its size, it starts again under a
 * new name. One the person cancelled or declined waits for them.
 */
FileResume fileResume(const QByteArray& offerId, qint64 offerSize, const FileHere& here);

/**
 * KHANDAQ (0.2.57): the stamp of the file at path now (ToxFile::Stamp): its birth time, its length
 * and its last change; -1 for what the system does not tell, all of it when there is no file.
 */
ToxFile::Stamp fileStampAt(const QString& path);

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7, rule 2; the audit of MSG-34, D3): whether the
 * file the app left at path is still as it left it: there under that very name (a rename that
 * changes only the case of its letters is a rename, also on a disk that ignores the case), with
 * that length and that last change. Nothing to compare by: it is not.
 */
bool fileUntouchedAt(const QString& path, qint64 bytes, qint64 modifiedMs);

/**
 * KHANDAQ (0.2.57): whether the file at a path is the part a file of the person left there, from
 * the stamp recorded of it (recorded) and that of the path now (now, fileStampAt): the same file,
 * made when that one was, and, where its cut is known, as it was then. With nothing to tell it by,
 * it is not.
 */
bool isOwnPart(const ToxFile::Stamp& recorded, const ToxFile::Stamp& now);

/**
 * KHANDAQ (0.2.57): whether a file of ours is still the one that went (sent, its stamp when it was
 * offered): the same length as the offer (size), the same last change, and made when it was where
 * that is known. Only then does it go again under its Tox file id; without the last change that
 * went, it does not.
 */
bool isSameSource(const ToxFile::Stamp& sent, qint64 size, const ToxFile::Stamp& now);

/**
 * KHANDAQ (0.2.57): whether the downloads rule (autoAcceptFolder) may take an offer the window
 * answers with step: a new one, or one that waits in its entry as a new offer does. Never one the
 * person cancelled or declined: it comes only by their tap.
 */
bool downloadsRuleApplies(FileResume::Step step);

/**
 * KHANDAQ (0.2.91): what the window knows of an offer of a file of the person, for offerPlan: what
 * the offer says, the entry of the file from before, and the folder the downloads rule takes it to.
 */
struct OfferFacts
{
    /** Its Tox file id, size and name, as offered. */
    QByteArray id;
    qint64 size = 0;
    QString fileName;
    /** CoreFile took it as one that waited for its sender (ToxFile::continued), and refused or not. */
    bool continued = false;
    bool refused = false;
    /**
     * Its entry from before ended under the same id: here is what it was, all but what its path
     * holds (bytes, ownPart), with that path and the stamp of the file it left there.
     */
    bool known = false;
    FileHere here;
    QString shownPath;
    ToxFile::Stamp shownStamp;
    /** A file that came later goes to that path too (History::laterFileGoesTo). */
    bool laterGoesThere = false;
    /** KHANDAQ (15.12.2026): the person chose the place of that entry (ToxFile::placeChosen). */
    bool placeChosen = false;
    /** Where the downloads rule takes it (autoAcceptFolder); empty: it waits for Accept. */
    QString acceptFolder;
    /** That folder is made when it is not there: the one of voice notes (voiceNoteFolder). */
    bool makeFolder = false;
};

/** KHANDAQ (0.2.91): what the window does with an offer (offerPlan). */
struct OfferPlan
{
    FileResume resume;
    /** For FileResume::Step::GoOn: the part it goes on in. */
    QString goOnPath;
    /**
     * KHANDAQ (15.12.2026): for FileResume::Step::GoOn, the person chose that place
     * (OfferFacts::placeChosen): it stays theirs (CoreFile::resumeFileRecv).
     */
    bool goOnPlaceChosen = false;
    /** Where the downloads rule takes it (CoreFile::acceptFileRecvRequest); empty: nowhere. */
    QString acceptPath;
};

/**
 * KHANDAQ (0.2.91): what an offer of a file of the person goes on with (fileResume), from what the
 * path of its entry from before holds, and where the downloads rule takes it, where the folder
 * takes a file: under the first free name (freeFilePath). Reads the disk, which may wait for the
 * system as long as it likes (the privacy question of macOS for Downloads): on fileReads, never on
 * the main thread.
 */
OfferPlan offerPlan(const OfferFacts& facts);

// ---- voice notes ----

/**
 * The length of an MP4 or M4A file from its movie header (moov, mvhd), in milliseconds; -1 when
 * there is none or it cannot be read. Only box headers are read, so a large file costs no time.
 */
qint64 mp4DurationMs(QIODevice& device);

/**
 * KHANDAQ (01.12.2026, #102): the length of the video at path from its header, in milliseconds; -1
 * for a file that does not open or a format whose header is not read (mp4DurationMs). The box of a
 * video and the viewer of an album say it (task 14). Reads the file: off the main thread where it
 * can be.
 */
qint64 videoLengthMs(const QString& path);

/** "0:42", "12:05", "1:02:09": the length of a voice note or a call, in Latin digits. */
QString clockText(qint64 seconds);

// ---- calls ----

/** How a call went, as its entry says it. */
enum class CallOutcome
{
    /** "Call, 4:12". */
    Answered,
    /** Answered, then the link broke: "Call, 4:12, cut off". */
    CutOff,
    /** Theirs that nobody answered. */
    Missed,
    /** Ours that nobody answered. */
    NoAnswer,
    /** The start of one of our calls, as builds before this one wrote it. */
    Outgoing,
    /** The start of one of theirs, as builds before this one wrote it. */
    Incoming,
};

/** KHANDAQ (01.12.2026, #102): who called. */
enum class Caller
{
    /** An answered call in a row of a build before 0.2.99, which does not say. */
    Unknown,
    Us,
    Them,
};

struct CallEntry
{
    CallOutcome outcome = CallOutcome::Answered;
    /** How long it lasted, for Answered and CutOff. */
    qint64 seconds = 0;
    Caller caller = Caller::Unknown;
};

/** Whether a row of the history is a call; entry, when given, takes what it says. */
bool callEntryOf(const SystemMessage& message, CallEntry* entry);

/**
 * The row of a call that was answered. legacyText is what builds before this one show after the
 * name ("Call duration: 04m 12s"), so a history read by an older build still says it. KHANDAQ
 * (01.12.2026, #102): caller goes into the argument older builds leave empty, and do not read, in
 * the row of an answered call.
 */
SystemMessage::Args answeredCallArgs(const QString& name, qint64 seconds, const QString& legacyText,
                                     Caller caller);

/**
 * The row of a call nobody answered; it keeps the type of the way the call went (outgoingCall or
 * incomingCall), which older builds show as "Calling Yusuf" and "Yusuf calling".
 */
SystemMessage::Args unansweredCallArgs(const QString& name);

} // namespace Air
