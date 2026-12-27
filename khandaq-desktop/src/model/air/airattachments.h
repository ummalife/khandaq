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

#include "src/model/air/airchatgallery.h"

#include <QByteArray>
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
    /**
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md): its Tox file id: the tag of a circle or of an album,
     * and what finds its entry in the log and its auto-delete.
     */
    QByteArray fileId;
    /**
     * KHANDAQ (MED-29, section 5): where its bytes are, as its entry reads them. Ours is done: its
     * copy for sending is its own file here.
     */
    ChatGallery::Transfer transfer = ChatGallery::Transfer::Done;
    /** KHANDAQ (MED-29, section 5): how many of its bytes are here, for the progress of one. */
    qint64 moved = 0;
    /** KHANDAQ (MED-29, MED-11): a file of Khandaq Community held here before its Show. */
    bool held = false;
    /** KHANDAQ (MED-29, section 5): its author as its entry in a group names them; else empty. */
    QString authorName;
};

/** A file of the log as an attachment; authorName as its entry names its author. */
Attachment attachmentOf(qint64 order, qint64 timeMs, const QString& author, const ToxFile& file,
                        const QString& authorName = QString());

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
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 3): the tab of a file as the log here draws it:
 * ChatGallery::tabOf with the image formats of Qt on this computer (LargeFiles::drawsPhoto).
 */
ChatGallery::Tab galleryTabOf(const Attachment& file);

/**
 * The files of a conversation as they are asked for, page by page: each page starts where the one
 * before it ended, so that a file that comes meanwhile is in none of them twice (reload shows it).
 * KHANDAQ (MED-29): each in its tab of the gallery; the folders of MSG-14 went with it.
 */
class AttachmentList
{
public:
    /**
     * At most count files before place, the newest first; fewer when there are no more. KHANDAQ
     * (MED-29): failed, when given, is set when the store could not be read: what came is then not
     * the files.
     */
    using Read = std::function<QVector<Attachment>(const AttachmentPlace& place, int count,
                                                   bool* failed)>;
    /** KHANDAQ (MED-29): the tab a file stands in. */
    using TabOf = std::function<ChatGallery::Tab(const Attachment& file)>;

    static constexpr int pageSize = 200;
    /** The pages one call reads: a conversation of photos alone holds the window no longer. */
    static constexpr int pagesAtOnce = 5;

    explicit AttachmentList(Read read, TabOf tabOf = galleryTabOf);

    /** Those read so far. */
    const QVector<Attachment>& of(AttachmentKind kind) const;
    /** Reads on for more of kind, until the conversation ends or pagesAtOnce are read. */
    void loadMore(AttachmentKind kind, int count);
    /** KHANDAQ (MED-29): those of tab read so far. */
    const QVector<Attachment>& of(ChatGallery::Tab tab) const;
    /** KHANDAQ (MED-29): reads on for more of tab, until the end or pagesAtOnce are read. */
    void loadMore(ChatGallery::Tab tab, int count);
    /** KHANDAQ (MED-29, section 2): reads on until count files are read, the end or a failure. */
    void readAsFarAs(int count);
    /** KHANDAQ (MED-29): how many files were read, of every tab. */
    int rowsRead() const;
    /** Whether every file of the conversation is read. */
    bool atEnd() const;
    /** KHANDAQ (MED-29, section 3): a read failed; nothing more is read until reload. */
    bool failed() const;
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
