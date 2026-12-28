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

#include "airattachments.h"

#include "src/core/toxfile.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/message.h"

#include <QSet>

#include <utility>

namespace Air {

AttachmentKind attachmentKind(const QString& fileName)
{
    if (isVoiceNote(fileName)) {
        return AttachmentKind::Voice;
    }
    // What the phones call audio by the type of the name (audio/*, public.audio).
    static const QSet<QString> audioEndings{
        QStringLiteral("aac"), QStringLiteral("ac3"), QStringLiteral("aif"),
        QStringLiteral("aifc"), QStringLiteral("aiff"), QStringLiteral("amr"),
        QStringLiteral("caf"), QStringLiteral("flac"), QStringLiteral("m4a"),
        QStringLiteral("m4b"), QStringLiteral("mid"), QStringLiteral("midi"),
        QStringLiteral("mka"), QStringLiteral("mp3"), QStringLiteral("oga"), QStringLiteral("ogg"),
        QStringLiteral("opus"), QStringLiteral("wav"), QStringLiteral("weba"),
        QStringLiteral("wma")};
    const int dot = fileName.lastIndexOf(QLatin1Char('.'));
    // A name that is nothing but its ending is a file (fileKindOf).
    const bool audio = dot > 0 && audioEndings.contains(fileName.mid(dot + 1).toLower());
    return audio ? AttachmentKind::Audio : AttachmentKind::File;
}

namespace {

/**
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 5): where the bytes of a file are, as its entry
 * reads them: theirs offered, under way (paused too, its progress kept), waiting for the connection
 * of the person, stopped, or declined here; ours is done.
 */
ChatGallery::Transfer transferOf(const ToxFile& file)
{
    if (file.direction == ToxFile::SENDING) {
        return ChatGallery::Transfer::Done;
    }
    switch (file.status) {
    case ToxFile::FINISHED:
        return ChatGallery::Transfer::Done;
    case ToxFile::INITIALIZING:
        return ChatGallery::Transfer::Offered;
    case ToxFile::TRANSMITTING:
        return ChatGallery::Transfer::Moving;
    case ToxFile::PAUSED:
        return file.connectionLost ? ChatGallery::Transfer::WaitsConnection
                                   : ChatGallery::Transfer::Moving;
    case ToxFile::BROKEN:
    case ToxFile::CANCELED:
        break;
    }
    return file.refusedHere ? ChatGallery::Transfer::Declined : ChatGallery::Transfer::Stopped;
}

} // namespace

Attachment attachmentOf(qint64 order, qint64 timeMs, const QString& author, const ToxFile& file,
                        const QString& authorName)
{
    Attachment attachment;
    attachment.order = order;
    attachment.timeMs = timeMs;
    attachment.shownMs = file.direction == ToxFile::RECEIVING && file.sentTime.isValid()
                             ? Air::shownTimeMs(false, file.sentTime.toMSecsSinceEpoch(), timeMs)
                             : timeMs;
    attachment.name = file.fileName;
    attachment.size = static_cast<qint64>(file.progress.getFileSize());
    attachment.ours = file.direction == ToxFile::SENDING;
    attachment.author = author;
    if (attachment.ours || file.status == ToxFile::FINISHED) {
        attachment.path = file.filePath;
    }
    attachment.fileId = file.resumeFileId;
    attachment.transfer = transferOf(file);
    attachment.moved = static_cast<qint64>(file.progress.getBytesSent());
    attachment.held = file.held;
    attachment.authorName = authorName;
    return attachment;
}

AttachmentPlace::AttachmentPlace(const Attachment& attachment)
    : timeMs{attachment.timeMs}
    , order{attachment.order}
{
}

bool standsBefore(const Attachment& one, const AttachmentPlace& place, bool byTime)
{
    if (byTime && one.timeMs != place.timeMs) {
        return one.timeMs < place.timeMs;
    }
    return one.order < place.order;
}

ChatGallery::Tab galleryTabOf(const Attachment& file)
{
    return ChatGallery::tabOf(file.name, file.size, file.fileId, LargeFiles::drawsPhoto).tab;
}

constexpr int AttachmentList::pageSize;
constexpr int AttachmentList::pagesAtOnce;

AttachmentList::AttachmentList(Read read_, TabOf tabOf_)
    : read{std::move(read_)}
    , tabOf{std::move(tabOf_)}
{
}

const QVector<Attachment>& AttachmentList::of(ChatGallery::Tab tab) const
{
    switch (tab) {
    case ChatGallery::Tab::Media:
        return media;
    case ChatGallery::Tab::Voice:
        return voice;
    case ChatGallery::Tab::Files:
        break;
    }
    return files;
}

void AttachmentList::loadMore(ChatGallery::Tab tab, int count)
{
    const int wanted = of(tab).size() + count;
    for (int page = 0; page < pagesAtOnce && !ended && !broke && of(tab).size() < wanted; ++page) {
        readPage();
    }
}

void AttachmentList::readAsFarAs(int count)
{
    while (!ended && !broke && rows < count) {
        readPage();
    }
}

int AttachmentList::rowsRead() const
{
    return rows;
}

void AttachmentList::readPage()
{
    bool failedNow = false;
    const QVector<Attachment> got = read ? read(next, pageSize, &failedNow) : QVector<Attachment>();
    if (failedNow) {
        broke = true;
        return;
    }
    for (const Attachment& attachment : got) {
        switch (tabOf ? tabOf(attachment) : galleryTabOf(attachment)) {
        case ChatGallery::Tab::Media:
            media.append(attachment);
            break;
        case ChatGallery::Tab::Files:
            files.append(attachment);
            break;
        case ChatGallery::Tab::Voice:
            voice.append(attachment);
            break;
        }
    }
    rows += got.size();
    ended = got.size() < pageSize;
    if (!got.isEmpty()) {
        next = AttachmentPlace(got.last());
    }
}

bool AttachmentList::atEnd() const
{
    return ended;
}

bool AttachmentList::failed() const
{
    return broke;
}

void AttachmentList::reload()
{
    media.clear();
    files.clear();
    voice.clear();
    next = AttachmentPlace();
    rows = 0;
    ended = false;
    broke = false;
}

} // namespace Air
