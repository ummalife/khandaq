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

#include "airmedia.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airlocation.h"
#include "src/model/air/airvideomessage.h"

#include <QDateTime>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QIODevice>
#include <QRegularExpression>
#include <QSet>

#include <cmath>
#include <limits>

namespace Air {

namespace {
/** The fourth argument of a call row nobody answered; rows of older builds leave it empty. */
const char unansweredMark[] = "air:unanswered";

/**
 * KHANDAQ (01.12.2026, #102): the fourth argument of the row of an answered call, by who called;
 * rows of builds before 0.2.99 leave it empty.
 */
const char calledByUsMark[] = "air:outgoing";
const char calledByThemMark[] = "air:incoming";

constexpr quint32 fourcc(char a, char b, char c, char d)
{
    return (static_cast<quint32>(static_cast<uchar>(a)) << 24)
           | (static_cast<quint32>(static_cast<uchar>(b)) << 16)
           | (static_cast<quint32>(static_cast<uchar>(c)) << 8)
           | static_cast<quint32>(static_cast<uchar>(d));
}

quint32 big32(const uchar* bytes)
{
    return (static_cast<quint32>(bytes[0]) << 24) | (static_cast<quint32>(bytes[1]) << 16)
           | (static_cast<quint32>(bytes[2]) << 8) | static_cast<quint32>(bytes[3]);
}

quint64 big64(const uchar* bytes)
{
    return (static_cast<quint64>(big32(bytes)) << 32) | big32(bytes + 4);
}

struct Box
{
    qint64 start = 0;
    qint64 size = 0;
    quint32 type = 0;
    int header = 8;
};

/** The header of the box at offset, which must end by end. */
bool readBox(QIODevice& device, qint64 offset, qint64 end, Box* box)
{
    if (end - offset < 8 || !device.seek(offset)) {
        return false;
    }
    uchar head[16];
    if (device.read(reinterpret_cast<char*>(head), 8) != 8) {
        return false;
    }
    quint64 size = big32(head);
    int header = 8;
    if (size == 1) {
        // The size follows in 64 bits.
        if (end - offset < 16 || device.read(reinterpret_cast<char*>(head + 8), 8) != 8) {
            return false;
        }
        size = big64(head + 8);
        header = 16;
    } else if (size == 0) {
        // The box runs to the end of the file.
        size = static_cast<quint64>(end - offset);
    }
    if (size < static_cast<quint64>(header) || size > static_cast<quint64>(end - offset)) {
        return false;
    }
    box->start = offset;
    box->size = static_cast<qint64>(size);
    box->type = big32(head + 4);
    box->header = header;
    return true;
}

/** The movie length of an mvhd box in milliseconds, -1 when it is unknown. */
qint64 movieLength(QIODevice& device, const Box& box)
{
    const qint64 body = box.size - box.header;
    if (body < 4 || !device.seek(box.start + box.header)) {
        return -1;
    }
    uchar bytes[32];
    if (device.read(reinterpret_cast<char*>(bytes), 4) != 4) {
        return -1;
    }
    const bool wide = bytes[0] == 1;
    // Creation and modification times, then the time scale and the duration.
    const qint64 rest = wide ? 28 : 16;
    if (body < 4 + rest || device.read(reinterpret_cast<char*>(bytes), rest) != rest) {
        return -1;
    }
    const quint32 scale = big32(bytes + (wide ? 16 : 8));
    quint64 length = 0;
    if (wide) {
        length = big64(bytes + 20);
        if (length == std::numeric_limits<quint64>::max()) {
            return -1;
        }
    } else {
        length = big32(bytes + 12);
        if (length == std::numeric_limits<quint32>::max()) {
            return -1;
        }
    }
    if (scale == 0 || length > static_cast<quint64>(std::numeric_limits<qint64>::max()) / 1000) {
        return -1;
    }
    return static_cast<qint64>(length * 1000 / scale);
}

/** The length of an answered call: the seconds this build writes, or the text of older ones. */
qint64 callSeconds(const SystemMessage::Args& args)
{
    bool number = false;
    const qint64 seconds = args[2].toLongLong(&number);
    if (number && seconds >= 0) {
        return seconds;
    }
    // "Call duration: 1d02h 04m 12s": the units stay Latin letters in every language.
    static const QRegularExpression part(QStringLiteral("(\\d+)([dhms])"));
    qint64 total = 0;
    QRegularExpressionMatchIterator it = part.globalMatch(args[1]);
    while (it.hasNext()) {
        const QRegularExpressionMatch match = it.next();
        const qint64 amount = match.captured(1).toLongLong();
        const QChar unit = match.captured(2).at(0);
        total += amount
                 * (unit == QLatin1Char('d')   ? 86400
                    : unit == QLatin1Char('h') ? 3600
                    : unit == QLatin1Char('m') ? 60
                                               : 1);
    }
    return total;
}

/** Who called, by the row of an answered call. */
Caller callerOfAnswered(const SystemMessage::Args& args)
{
    if (args[3] == QLatin1String(calledByUsMark)) {
        return Caller::Us;
    }
    return args[3] == QLatin1String(calledByThemMark) ? Caller::Them : Caller::Unknown;
}

/**
 * KHANDAQ (0.2.91, from Widget): a dangerous way to find out whether a file can be written at
 * path: the file is made there and removed.
 */
bool canWriteAt(const QString& path)
{
    QFile probe(path);
    const bool writable = probe.open(QIODevice::WriteOnly);
    probe.remove();
    return writable;
}
} // namespace

bool isVoiceNote(const QString& fileName)
{
    // KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone";
    // tools/video-messages voiceNames): the one rule of every client. The second form is the name
    // Android keeps a voice note under when its own is taken already, and forwards it under
    // (".file.m4a", "_", 30 to 43 letters and digits, ".m4a"); its letters are the Latin ones
    // alone, as on every client, so no case-insensitive match, which takes some others for them.
    static const QString suffix = QStringLiteral(".file.m4a");
    static const QRegularExpression taken(
        QRegularExpression::anchoredPattern(
            QStringLiteral(".+\\.[Ff][Ii][Ll][Ee]\\.[Mm]4[Aa]_[A-Za-z0-9]{30,43}\\.[Mm]4[Aa]")),
        QRegularExpression::DotMatchesEverythingOption);
    const bool plain = fileName.size() > suffix.size()
                       && fileName.endsWith(suffix, Qt::CaseInsensitive);
    return plain || taken.match(fileName).hasMatch();
}

bool voiceNoteComesByItself(const QString& fileName, qint64 size)
{
    return isVoiceNote(fileName) && size > 0 && size <= voiceNoteByItselfBytes;
}

FileKind fileKindOf(const QString& fileName)
{
    if (isVoiceNote(fileName)) {
        return FileKind::Voice;
    }
    // The extensions of the push previews, which the phones name the same way. KHANDAQ (MED-29):
    // and 3gpp, the one the platforms of the phones report as a video type (docs/PUSH_PREVIEWS.md),
    // as the log reads it before its bytes (LargeFiles::kindBeforeBytes).
    static const QStringList videos{QStringLiteral("mp4"),  QStringLiteral("mov"),
                                    QStringLiteral("m4v"),  QStringLiteral("webm"),
                                    QStringLiteral("mkv"),  QStringLiteral("3gp"),
                                    QStringLiteral("3gpp"), QStringLiteral("avi")};
    static const QStringList photos{QStringLiteral("jpg"),  QStringLiteral("jpeg"),
                                    QStringLiteral("png"),  QStringLiteral("gif"),
                                    QStringLiteral("heic"), QStringLiteral("heif"),
                                    QStringLiteral("webp"), QStringLiteral("avif")};
    const int dot = fileName.lastIndexOf(QLatin1Char('.'));
    if (dot <= 0) {
        return FileKind::File;
    }
    const QString extension = fileName.mid(dot + 1).toLower();
    if (videos.contains(extension)) {
        return FileKind::Video;
    }
    return photos.contains(extension) ? FileKind::Photo : FileKind::File;
}

FileKind fileKindOf(const QString& fileName, qint64 size, const QByteArray& fileId)
{
    return VideoMessage::kindOf(fileName, size, fileId).kind;
}

bool isAudioFileName(const QString& fileName)
{
    if (fileKindOf(fileName) != FileKind::File) {
        return false;
    }
    static const QStringList audio{
        QStringLiteral("m4a"),  QStringLiteral("m4b"), QStringLiteral("aac"),  QStringLiteral("mp3"),
        QStringLiteral("wav"),  QStringLiteral("aif"), QStringLiteral("aiff"), QStringLiteral("aifc"),
        QStringLiteral("caf"),  QStringLiteral("flac"), QStringLiteral("ogg"), QStringLiteral("oga"),
        QStringLiteral("opus"), QStringLiteral("wma"), QStringLiteral("amr"),  QStringLiteral("mid"),
        QStringLiteral("midi")};
    const int dot = fileName.lastIndexOf(QLatin1Char('.'));
    return dot > 0 && audio.contains(fileName.mid(dot + 1).toLower());
}

bool isCaption(const RunKey& file, const QString& fileName, const RunKey& text, const QString& raw)
{
    if (file.isText || !text.isText || file.author != text.author || !file.date.isValid()
        || !text.date.isValid()) {
        return false;
    }
    const FileKind kind = fileKindOf(fileName);
    if (kind != FileKind::Photo && kind != FileKind::Video) {
        return false;
    }
    const qint64 apart = file.date.msecsTo(text.date);
    if (apart < 0 || apart > captionWindowMs) {
        return false;
    }
    Location place;
    if (messageLocation(raw, place)) {
        return false;
    }
    const QString words = plainMessageBody(raw);
    // KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a text forwarded right after a
    // picture stands under its own line "Forwarded from", never as the picture's caption.
    return !words.trimmed().isEmpty() && forwardHeaders(words).said.isEmpty();
}

QString voiceNoteFolder(const QString& appDataDir)
{
    return QDir(appDataDir).filePath(QStringLiteral("voice"));
}

QString videoMessageFolder(const QString& appDataDir)
{
    return QDir(appDataDir).filePath(QStringLiteral("circles"));
}

QString freeFilePath(const QString& folder, const QString& fileName,
                     const std::function<bool(const QString&)>& taken)
{
    // KHANDAQ (0.2.57): only the last part of the name counts: the file goes into folder.
    const QString name = QFileInfo(fileName).fileName();
    if (name.isEmpty()) {
        return QString();
    }
    const QDir dir(folder);
    const int dot = name.indexOf(QLatin1Char('.'));
    // A name that starts with its dot, or has none, takes the number at its end.
    const QString base = dot > 0 ? name.left(dot) : name;
    const QString rest = dot > 0 ? name.mid(dot) : QString();
    QString path = dir.filePath(name);
    for (int number = 1; taken && taken(path); ++number) {
        // At once: a "%1" in the name of a file stays as it is.
        path = dir.filePath(QStringLiteral("%1 (%2)%3").arg(base, QString::number(number), rest));
    }
    return path;
}

const char partFileSuffix[] = ".khandaq-part";

QString partFilePath(const QString& path)
{
    return path.isEmpty() ? QString() : path + QLatin1String(partFileSuffix);
}

bool isPartPath(const QString& path)
{
    const QLatin1String suffix(partFileSuffix);
    return path.size() > suffix.size() && path.endsWith(suffix);
}

QString wholeFilePath(const QString& path)
{
    const QLatin1String suffix(partFileSuffix);
    return isPartPath(path) ? path.left(path.size() - suffix.size()) : path;
}

QString freePartPath(const QString& path, const std::function<bool(const QString&)>& taken)
{
    const QFileInfo whole(wholeFilePath(path));
    const QString free = freeFilePath(whole.absolutePath(), whole.fileName(),
                                      [&taken](const QString& candidate) {
                                          return taken
                                                 && (taken(candidate)
                                                     || taken(partFilePath(candidate)));
                                      });
    return partFilePath(free);
}

QStringList withMoreFiles(const QStringList& listed, const QStringList& chosen)
{
    const auto fileOf = [](const QString& path) {
        return QDir::cleanPath(QFileInfo(path).absoluteFilePath());
    };
    QStringList files = listed;
    QSet<QString> known;
    for (const QString& path : listed) {
        known.insert(fileOf(path));
    }
    for (const QString& path : chosen) {
        if (path.isEmpty()) {
            continue;
        }
        const QString file = fileOf(path);
        if (!known.contains(file)) {
            known.insert(file);
            files.append(path);
        }
    }
    return files;
}

bool FileEntryState::isProblem() const
{
    return note == FileNote::DownloadStopped || note == FileNote::NotSent
           || note == FileNote::StoppedByYou || note == FileNote::StoppedSenderOffline
           || note == FileNote::StoppedSilence || note == FileNote::StoppedAppClosed;
}

FileEntryState fileEntryState(const FileFacts& facts)
{
    FileEntryState state;
    // A group file has nothing to answer: it arrives whole or not at all.
    const bool controls = !facts.group;
    // KHANDAQ (0.2.57): a transfer whose friend went offline waits, never fails: the bar stays at
    // what came, and only Cancel is offered until they are back.
    if (facts.waitsConnection && controls) {
        if (facts.status == ToxFile::TRANSMITTING || facts.status == ToxFile::PAUSED) {
            state.progress =
                std::isfinite(facts.progress) ? qBound(0.0, facts.progress, 1.0) : 0.0;
        }
        state.note = FileNote::WaitsConnection;
        state.actions = {FileAction::Cancel};
        return state;
    }
    switch (facts.status) {
    case ToxFile::INITIALIZING:
        if (facts.incoming) {
            // The size is on the line above; Accept is the whole question.
            // KHANDAQ (inbox #86): but not for a voice note: its Listen takes it (AirVoiceNote,
            // FileTransferWidget::acceptVoiceNote), and an Accept beside it was one button too
            // many. A voice note of the person can still be declined.
            if (controls) {
                state.actions = facts.voiceNote
                                    ? QVector<FileAction>{FileAction::Decline}
                                    : QVector<FileAction>{FileAction::Accept, FileAction::Decline};
            } else if (facts.held) {
                // Here already, in memory: there is nothing to decline from the sender, and
                // nothing to accept either (inbox #106): the tap shows it. A voice note's Listen
                // shows it.
                if (!facts.voiceNote) {
                    state.actions = {FileAction::Show};
                }
            } else {
                // KHANDAQ (inbox #106, task 14): a file of a member that waits for a tap, as the
                // downloads rule has it; a voice note's Listen takes it, as of a person.
                state.actions = facts.voiceNote
                                    ? QVector<FileAction>{FileAction::Decline}
                                    : QVector<FileAction>{FileAction::Accept, FileAction::Decline};
            }
        } else {
            state.note = facts.group ? FileNote::None : FileNote::WaitsAccept;
            if (controls) {
                state.actions = {FileAction::Cancel};
            }
        }
        break;
    case ToxFile::TRANSMITTING: {
        const double share = std::isfinite(facts.progress) ? qBound(0.0, facts.progress, 1.0) : 0.0;
        state.progress = share;
        if (facts.size > 0) {
            state.note = FileNote::Left;
            state.bytesLeft =
                static_cast<qint64>(std::ceil(static_cast<double>(facts.size) * (1.0 - share)));
            // KHANDAQ (task 14, desktop part 2, section 6): its time left, once there is one.
            if (facts.etaSeconds >= 0) {
                state.bytesDone =
                    facts.bytesDone >= 0 ? facts.bytesDone : facts.size - state.bytesLeft;
                state.bytesTotal = facts.size;
                state.bytesPerSecond = facts.bytesPerSecond;
                state.etaSeconds = facts.etaSeconds;
            }
        }
        if (controls) {
            state.actions = {FileAction::Pause, FileAction::Cancel};
        } else {
            // KHANDAQ (inbox #106, PARITY MED-12): ours into a group stops on Cancel, as on the
            // phones, and one of a member stops here (task 14); nobody pauses a group file.
            state.actions = {FileAction::Cancel};
        }
        break;
    }
    case ToxFile::PAUSED:
        // Nobody pauses a group file: ours waits for a member to send it to, and stops on Cancel
        // (inbox #106).
        if (facts.group && !facts.incoming) {
            // KHANDAQ (UX-1, 03.12.2026): while our own node is not online it waits for the node,
            // in transit, as a text does; nothing is known of the members then.
            state.note =
                nodeOnline(facts.network) ? FileNote::WaitsMembers : FileNote::WaitsOwnNode;
            state.network = facts.network;
            state.actions = {FileAction::Cancel};
            break;
        }
        // Only the side that paused can go on.
        if (facts.pausedHere) {
            state.note = FileNote::Paused;
            if (controls) {
                state.actions = {FileAction::Resume, FileAction::Cancel};
            }
        } else {
            state.note = FileNote::PausedThere;
            if (controls) {
                state.actions = {FileAction::Cancel};
            }
        }
        break;
    case ToxFile::BROKEN:
    case ToxFile::CANCELED:
        if (facts.incoming) {
            // KHANDAQ (inbox #36): one its sender cancelled tells so, instead of a stop to wonder at.
            // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): any other says why it stopped,
            // by the first that holds. KHANDAQ (MED-20): a file of a person goes on from what came
            // after a start, so only one of a group, of which nothing is kept, says that the app
            // closed.
            if (facts.cancelledThere && facts.status == ToxFile::CANCELED) {
                state.note = FileNote::CancelledThere;
            } else {
                switch (LargeFiles::stoppedNote(facts.status == ToxFile::CANCELED,
                                                facts.group && facts.stoppedAtClose,
                                                facts.senderOnline)) {
                case LargeFiles::StoppedNote::ByYou:
                    state.note = FileNote::StoppedByYou;
                    break;
                case LargeFiles::StoppedNote::SenderOffline:
                    state.note = FileNote::StoppedSenderOffline;
                    break;
                case LargeFiles::StoppedNote::AppClosed:
                    state.note = FileNote::StoppedAppClosed;
                    break;
                case LargeFiles::StoppedNote::Silence:
                    state.note = FileNote::StoppedSilence;
                    break;
                }
            }
            // KHANDAQ (inbox #106, task 14): a group file is asked for again from its sender, and
            // so is a file of a person (docs/LARGE-FILES.md section 10), but one its sender
            // cancelled.
            if (facts.group || !(facts.cancelledThere && facts.status == ToxFile::CANCELED)) {
                state.actions = {FileAction::DownloadAgain};
            }
        } else {
            state.note = FileNote::NotSent;
            if (facts.canSendAgain) {
                state.actions = {FileAction::SendAgain};
            }
        }
        break;
    case ToxFile::FINISHED:
        if (facts.here && !facts.voiceNote) {
            state.actions = {FileAction::Open, FileAction::ShowInFolder};
        }
        break;
    }
    return state;
}

EntryStatus fileStatus(ToxFile::FileStatus status, bool personOnline)
{
    switch (status) {
    case ToxFile::FINISHED:
        return EntryStatus::Delivered;
    case ToxFile::INITIALIZING:
        return personOnline ? EntryStatus::Sending : EntryStatus::Transit;
    case ToxFile::TRANSMITTING:
    case ToxFile::PAUSED:
        return EntryStatus::Sending;
    case ToxFile::BROKEN:
    case ToxFile::CANCELED:
        return EntryStatus::Failed;
    }
    return EntryStatus::None;
}

EntryStatus fileStatus(const ToxFile& file, bool personOnline)
{
    return fileStatus(file.connectionLost ? ToxFile::INITIALIZING : file.status, personOnline);
}

EntryStatus groupCircleStatus(ToxFile::FileStatus status)
{
    return status == ToxFile::PAUSED ? EntryStatus::Transit : EntryStatus::None;
}

bool isOffer(const ToxFile& file)
{
    return file.status == ToxFile::INITIALIZING && file.direction == ToxFile::RECEIVING
           && !file.connectionLost;
}

FileResume fileResume(const QByteArray& offerId, qint64 offerSize, const FileHere& here)
{
    FileResume resume;
    if (offerId.isEmpty() || offerId != here.id || offerSize != here.size || offerSize < 0) {
        return resume;
    }
    if (here.status == ToxFile::FINISHED) {
        resume.step = FileResume::Step::EndQuietly;
        resume.offset = qMax<qint64>(0, offerSize - 1);
        return resume;
    }
    if (here.refused) {
        resume.step = FileResume::Step::AskAgain;
        return resume;
    }
    if (!here.accepted) {
        resume.step = FileResume::Step::WaitInEntry;
        return resume;
    }
    resume.step = FileResume::Step::GoOn;
    if (!here.ownPart || here.bytes > offerSize) {
        // Never into a file that may not be what came of it.
        resume.newPath = true;
        return resume;
    }
    if (here.bytes > 0 && here.bytes < offerSize) {
        resume.offset = here.bytes;
    } else if (here.bytes == offerSize && offerSize > 0) {
        // All of it came, but its end did not: the last byte once more ends it as usual.
        resume.offset = offerSize - 1;
    }
    return resume;
}

ToxFile::Stamp fileStampAt(const QString& path)
{
    ToxFile::Stamp stamp;
    const QFileInfo info(path);
    if (path.isEmpty() || !info.isFile()) {
        return stamp;
    }
    stamp.bytes = info.size();
    const QDateTime modified = info.lastModified();
    stamp.modifiedMs = modified.isValid() ? modified.toMSecsSinceEpoch() : -1;
#if QT_VERSION >= QT_VERSION_CHECK(5, 10, 0)
    const QDateTime born = info.birthTime();
    stamp.bornMs = born.isValid() ? born.toMSecsSinceEpoch() : -1;
#endif
    return stamp;
}

bool fileUntouchedAt(const QString& path, qint64 bytes, qint64 modifiedMs)
{
    if (path.isEmpty() || bytes < 0 || modifiedMs < 0) {
        return false;
    }
    const ToxFile::Stamp now = fileStampAt(path);
    if (now.bytes != bytes || now.modifiedMs != modifiedMs) {
        return false;
    }
    // A disk that ignores the case finds it under another case of its name: the names decide.
    const QFileInfo info(path);
    return QDir(info.absolutePath())
        .entryList(QDir::Files | QDir::Hidden | QDir::System)
        .contains(info.fileName());
}

bool isOwnPart(const ToxFile::Stamp& recorded, const ToxFile::Stamp& now)
{
    if (now.bytes < 0 || recorded.bornMs != now.bornMs) {
        return false;
    }
    const bool cutKnown = recorded.bytes >= 0 && recorded.modifiedMs >= 0;
    if (cutKnown && (recorded.bytes != now.bytes || recorded.modifiedMs != now.modifiedMs)) {
        return false;
    }
    return recorded.bornMs >= 0 || cutKnown;
}

bool isSameSource(const ToxFile::Stamp& sent, qint64 size, const ToxFile::Stamp& now)
{
    return sent.modifiedMs >= 0 && now.bytes == size && now.modifiedMs == sent.modifiedMs
           && (sent.bornMs < 0 || now.bornMs == sent.bornMs);
}

bool downloadsRuleApplies(FileResume::Step step)
{
    return step == FileResume::Step::NewEntry || step == FileResume::Step::WaitInEntry;
}

OfferPlan offerPlan(const OfferFacts& facts)
{
    OfferPlan plan;
    if (facts.continued) {
        plan.resume.step =
            facts.refused ? FileResume::Step::AskAgain : FileResume::Step::WaitInEntry;
    } else if (facts.known) {
        // It goes on in its path only when that is still the part it left there, and no file that
        // came later goes there too; otherwise from the start under a free name beside it.
        FileHere here = facts.here;
        const ToxFile::Stamp partial = fileStampAt(facts.shownPath);
        here.bytes = here.accepted ? qMax<qint64>(0, partial.bytes) : 0;
        here.ownPart = here.accepted && isOwnPart(facts.shownStamp, partial)
                       && !facts.laterGoesThere;
        plan.resume = fileResume(facts.id, facts.size, here);
    }
    if (plan.resume.step == FileResume::Step::GoOn) {
        plan.goOnPath = facts.shownPath;
        plan.goOnPlaceChosen = facts.placeChosen;
        if (plan.resume.newPath) {
            const auto taken = [](const QString& name) { return QFileInfo::exists(name); };
            plan.goOnPath = freePartPath(facts.shownPath, taken);
        }
    }
    if (!downloadsRuleApplies(plan.resume.step) || facts.acceptFolder.isEmpty()
        || (facts.makeFolder && !QDir().mkpath(facts.acceptFolder))) {
        return plan;
    }
    // KHANDAQ (0.2.57): the first name where neither a file nor the part of one is: what comes is
    // written to its part (partFilePath) until it is whole.
    const QString path =
        freeFilePath(facts.acceptFolder, facts.fileName, [](const QString& candidate) {
            return QFileInfo::exists(candidate) || QFileInfo::exists(partFilePath(candidate));
        });
    // Do not automatically accept the file-transfer if the path is not writable.
    // The user can still accept it manually.
    if (!path.isEmpty() && canWriteAt(partFilePath(path))) {
        plan.acceptPath = path;
    } else {
        qWarning() << "Cannot write to " << path;
    }
    return plan;
}

qint64 mp4DurationMs(QIODevice& device)
{
    if (!device.isOpen() || device.isSequential()) {
        return -1;
    }
    const qint64 end = device.size();
    Box box;
    for (qint64 offset = 0; readBox(device, offset, end, &box); offset += box.size) {
        if (box.type != fourcc('m', 'o', 'o', 'v')) {
            continue;
        }
        const qint64 movieEnd = box.start + box.size;
        Box inner;
        for (qint64 at = box.start + box.header; readBox(device, at, movieEnd, &inner);
             at += inner.size) {
            if (inner.type == fourcc('m', 'v', 'h', 'd')) {
                return movieLength(device, inner);
            }
        }
        return -1;
    }
    return -1;
}

qint64 videoLengthMs(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? mp4DurationMs(file) : -1;
}

QString clockText(qint64 seconds)
{
    const qint64 total = qMax<qint64>(0, seconds);
    const qint64 hours = total / 3600;
    const qint64 minutes = (total % 3600) / 60;
    const qint64 rest = total % 60;
    const QLatin1Char zero('0');
    if (hours > 0) {
        return QStringLiteral("%1:%2:%3").arg(hours).arg(minutes, 2, 10, zero).arg(rest, 2, 10, zero);
    }
    return QStringLiteral("%1:%2").arg(minutes).arg(rest, 2, 10, zero);
}

bool callEntryOf(const SystemMessage& message, CallEntry* entry)
{
    CallEntry result;
    const bool unanswered = message.args[3] == QLatin1String(unansweredMark);
    switch (message.messageType) {
    case SystemMessageType::callEnd:
        result.outcome = CallOutcome::Answered;
        result.seconds = callSeconds(message.args);
        result.caller = callerOfAnswered(message.args);
        break;
    case SystemMessageType::unexpectedCallEnd:
        result.outcome = CallOutcome::CutOff;
        result.seconds = callSeconds(message.args);
        result.caller = callerOfAnswered(message.args);
        break;
    case SystemMessageType::outgoingCall:
        result.outcome = unanswered ? CallOutcome::NoAnswer : CallOutcome::Outgoing;
        result.caller = Caller::Us;
        break;
    case SystemMessageType::incomingCall:
        result.outcome = unanswered ? CallOutcome::Missed : CallOutcome::Incoming;
        result.caller = Caller::Them;
        break;
    default:
        return false;
    }
    if (entry) {
        *entry = result;
    }
    return true;
}

SystemMessage::Args answeredCallArgs(const QString& name, qint64 seconds, const QString& legacyText,
                                     Caller caller)
{
    QString mark;
    switch (caller) {
    case Caller::Us:
        mark = QLatin1String(calledByUsMark);
        break;
    case Caller::Them:
        mark = QLatin1String(calledByThemMark);
        break;
    case Caller::Unknown:
        break;
    }
    return {name, legacyText, QString::number(qMax<qint64>(0, seconds)), mark};
}

SystemMessage::Args unansweredCallArgs(const QString& name)
{
    return {name, QString(), QString(), QLatin1String(unansweredMark)};
}

} // namespace Air
