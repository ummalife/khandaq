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

#include <QString>
#include <QVector>

#include <functional>
#include <limits>

struct ToxFile;

namespace Air {

/**
 * KHANDAQ (parity MSG-14): the files of one conversation in one place, in the three folders of the
 * phones (iOS ChatAttachmentsController, Android attachment_filter_kind): files, audio and voice
 * notes, the newest first as the transcript stands them.
 */
enum class AttachmentKind
{
    /** Any file that is neither of the others, a photo and a video among them. */
    File,
    Audio,
    Voice,
};

/**
 * The folder of a file, by its name alone, in any case. A voice note (isVoiceNote) is audio too, by
 * its ending: it is asked first, so that it stands in one folder only.
 */
AttachmentKind attachmentKind(const QString& fileName);

/** A file of a conversation, sent or received. */
struct Attachment
{
    /** Where it came in the conversation: greater for one that came later. */
    qint64 order = 0;
    /** Its time, in milliseconds since 1970: where it stands among the others. */
    qint64 timeMs = 0;
    /**
     * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the moment its line says: of a file of a
     * member of a group when it says it was sent, never later than timeMs; else timeMs.
     */
    qint64 shownMs = 0;
    /** As it came: shown through Names. */
    QString name;
    qint64 size = 0;
    bool ours = false;
    /** The key of who sent it. */
    QString author;
    /**
     * Where it is whole on this computer: of ours whatever became of sending it, of theirs once all
     * of it came. Empty while it is not here. The file may have been moved or removed since.
     */
    QString path;
};

/** A file of the log as an attachment. */
Attachment attachmentOf(qint64 order, qint64 timeMs, const QString& author, const ToxFile& file);

/** A place in the files of a conversation: the ones a page gives stand before it. */
struct AttachmentPlace
{
    AttachmentPlace() = default;
    explicit AttachmentPlace(const Attachment& attachment);

    /** Nothing stands after the first place. */
    qint64 timeMs = std::numeric_limits<qint64>::max();
    qint64 order = std::numeric_limits<qint64>::max();
};

/**
 * Whether one stands before place in the transcript: by its time, then by how it came, in a group
 * (byTime), by how it came alone in any other conversation (DisplayOrder).
 */
bool standsBefore(const Attachment& one, const AttachmentPlace& place, bool byTime);

/**
 * The files of a conversation as they are asked for, page by page: each page starts where the one
 * before it ended, so that a file that comes meanwhile is in none of them twice (reload shows it).
 */
class AttachmentList
{
public:
    /** At most count files before place, the newest first; fewer when there are no more. */
    using Read = std::function<QVector<Attachment>(const AttachmentPlace& place, int count)>;

    static constexpr int pageSize = 200;
    /** The pages one call reads: a conversation of photos alone holds the window no longer. */
    static constexpr int pagesAtOnce = 5;

    explicit AttachmentList(Read read);

    /** Those read so far. */
    const QVector<Attachment>& of(AttachmentKind kind) const;
    /** Reads on for more of kind, until the conversation ends or pagesAtOnce are read. */
    void loadMore(AttachmentKind kind, int count);
    /** Whether every file of the conversation is read. */
    bool atEnd() const;
    /** Starts again from the newest. */
    void reload();

private:
    Read read;
    QVector<Attachment> files;
    QVector<Attachment> audio;
    QVector<Attachment> voice;
    AttachmentPlace next;
    bool ended = false;
};

} // namespace Air
