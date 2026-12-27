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
#include "src/model/air/airmedia.h"
#include "src/model/message.h"

#include <QSet>

#include <tuple>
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

Attachment attachmentOf(qint64 order, qint64 timeMs, const QString& author, const ToxFile& file,
                        const QString& authorName)
{
    // KHANDAQ (MED-29, level 2): its id, its transfer and its author's name not yet.
    std::ignore = authorName;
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
    // KHANDAQ (MED-29, level 2): every file in Files yet.
    std::ignore = file;
    return ChatGallery::Tab::Files;
}

constexpr int AttachmentList::pageSize;
constexpr int AttachmentList::pagesAtOnce;

AttachmentList::AttachmentList(Read read_, TabOf tabOf_)
    : read{std::move(read_)}
{
    // KHANDAQ (MED-29, level 2): no tabs yet.
    std::ignore = tabOf_;
}

const QVector<Attachment>& AttachmentList::of(AttachmentKind kind) const
{
    return kind == AttachmentKind::Voice ? voice : kind == AttachmentKind::Audio ? audio : files;
}

void AttachmentList::loadMore(AttachmentKind kind, int count)
{
    const int wanted = of(kind).size() + count;
    for (int page = 0; page < pagesAtOnce && !ended && of(kind).size() < wanted; ++page) {
        const QVector<Attachment> got = read(next, pageSize, nullptr);
        for (const Attachment& attachment : got) {
            switch (attachmentKind(attachment.name)) {
            case AttachmentKind::File:
                files.append(attachment);
                break;
            case AttachmentKind::Audio:
                audio.append(attachment);
                break;
            case AttachmentKind::Voice:
                voice.append(attachment);
                break;
            }
        }
        ended = got.size() < pageSize;
        if (!got.isEmpty()) {
            next = AttachmentPlace(got.last());
        }
    }
}

const QVector<Attachment>& AttachmentList::of(ChatGallery::Tab tab) const
{
    // KHANDAQ (MED-29, level 2): no tabs yet.
    std::ignore = tab;
    static const QVector<Attachment> none;
    return none;
}

void AttachmentList::loadMore(ChatGallery::Tab tab, int count)
{
    // Reads nothing, and so ends.
    std::ignore = tab;
    std::ignore = count;
    ended = true;
}

void AttachmentList::readAsFarAs(int count)
{
    std::ignore = count;
}

int AttachmentList::rowsRead() const
{
    return 0;
}

bool AttachmentList::atEnd() const
{
    return ended;
}

bool AttachmentList::failed() const
{
    return false;
}

void AttachmentList::reload()
{
    files.clear();
    audio.clear();
    voice.clear();
    next = AttachmentPlace();
    ended = false;
}

} // namespace Air
