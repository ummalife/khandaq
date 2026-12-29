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

#include "airchatlistmedia.h"

#include "src/chatlog/chatalbums.h"
#include "src/chatlog/chatfilelines.h"
#include "src/core/toxfile.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airchatlistline.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmodel.h"
#include "src/model/chatlogitem.h"
#include "src/widget/air/airstrings.h"

#include <QDateTime>

namespace {

using AirChatListMedia::Line;

/**
 * The run of an entry as the log keeps it, which tells a caption (ChatFileLines::isCaptionOf): its
 * author, under another name when nobody confirmed it (K-01), when it stands and whether it is a
 * text. The other names the transcript gives an author (ChatWidget::runKeyOf: ourselves without a
 * key, a forward kept in Saved Messages by whom it names) tell no caption apart.
 */
Air::RunKey keyOf(const ChatLogItem& item)
{
    const QString key = item.getSender().toString();
    return Air::RunKey(item.isAuthorUnconfirmed() ? QStringLiteral("unattributed:") + key : key,
                       item.getTimestamp(),
                       item.getContentType() == ChatLogItem::ContentType::message);
}

/** The words of the caption at item on the line (rules 1 to 4); empty for none. */
QString captionWords(const ChatLogItem& item)
{
    const QString& raw = item.getContentAsMessage().message.content;
    return Air::ChatListLine::words(AirStrings::messageWords(raw));
}

/**
 * The glyph of a photo, a video or a voice message and what it is (Air::fileKindOf with its size
 * and its id); false for a video message and any other file, whose line is their own.
 */
bool fileLineOf(const ToxFile& file, Line* line)
{
    const qint64 size = static_cast<qint64>(file.progress.getFileSize());
    switch (Air::fileKindOf(file.fileName, size, file.resumeFileId)) {
    case Air::FileKind::Photo:
        line->glyph = QStringLiteral("image");
        break;
    case Air::FileKind::Video:
        line->glyph = QStringLiteral("video");
        break;
    case Air::FileKind::Voice:
        line->glyph = QStringLiteral("mic");
        break;
    case Air::FileKind::Circle:
    case Air::FileKind::File:
        return false;
    }
    line->kind = AirStrings::fileKindWords(file.fileName);
    return true;
}

/**
 * The line of the album whose item or caption is the entry at last, as the transcript joins the
 * entries from first on (ChatAlbums): the glyph, what it holds and the words of its caption.
 * own: the tag of an item at last, which says what its album holds while it has no grid, alone;
 * false for an entry of no album.
 */
bool albumLineOf(const IChatLog& log, ChatLogIdx first, ChatLogIdx last, bool personChat,
                 const Air::Album::Tag* own, Line* line)
{
    ChatAlbums albums(log, personChat);
    albums.refresh(first, ChatLogIdx(last.get() + 1), QDateTime::currentMSecsSinceEpoch());
    const Air::Album::Grid* const grid = albums.gridOf(last);
    if (!grid && !own) {
        return false;
    }
    const Air::Album::Tag& shape = grid ? grid->shape : *own;
    line->glyph = QStringLiteral("images");
    line->kind = AirStrings::albumText(shape.count, shape.videos);
    if (grid && grid->caption >= 0) {
        line->caption = grid->caption;
        line->words = captionWords(log.at(ChatLogIdx(static_cast<size_t>(grid->caption))));
    }
    return true;
}

/** Whether an entry from first up to before last is an item of an album. */
bool anAlbumBefore(const IChatLog& log, ChatLogIdx first, ChatLogIdx last)
{
    for (ChatLogIdx idx = first; idx < last; ++idx) {
        const ChatLogItem& item = log.at(idx);
        if (item.getContentType() != ChatLogItem::ContentType::fileTransfer) {
            continue;
        }
        const QByteArray& id = item.getContentAsFile().file.resumeFileId;
        if (Air::Album::readTag(id, Air::Album::Where::File)) {
            return true;
        }
    }
    return false;
}

/**
 * The line of the photo or the video the text at last is the caption of, the entry the log shows
 * right before it (rule 10), by the rule of the transcript (ChatFileLines::isCaptionOf) and its
 * runs: nothing else between them, the same day; false for a text that is no caption.
 */
bool captionLineOf(const IChatLog& log, ChatLogIdx first, ChatLogIdx last, bool personChat,
                   bool groupChat, Line* line)
{
    ChatLogIdx before = last;
    do {
        if (before <= first) {
            return false;
        }
        before = ChatLogIdx(before.get() - 1);
    } while (!log.isShown(before));
    const ChatLogItem& fileItem = log.at(before);
    const ChatLogItem& item = log.at(last);
    if (fileItem.getContentType() != ChatLogItem::ContentType::fileTransfer) {
        return false;
    }
    const ToxFile& file = fileItem.getContentAsFile().file;
    // An item of an album takes the caption of its album alone (rule 11); a private message of a
    // group stands apart, and so does a reply, its quote over its words; a video message and any
    // other file take none (fileLineOf).
    if (Air::Album::readTag(file.resumeFileId, Air::Album::Where::File)
        || (groupChat && !log.privateEntry(before).isNull())
        || Air::readMessageText(item.getContentAsMessage().message.content).reply) {
        return false;
    }
    const Air::RunKey fileKey = keyOf(fileItem);
    if (Air::startsRun(keyOf(item), &fileKey)
        || !ChatFileLines::isCaptionOf(log, nullptr, personChat, groupChat, before, last, keyOf)
        || !fileLineOf(file, line)) {
        return false;
    }
    line->caption = static_cast<qint64>(last.get());
    line->words = captionWords(item);
    return true;
}
} // namespace

namespace AirChatListMedia {

QString Line::text() const
{
    return words.isEmpty() ? kind : words;
}

QString Line::spoken() const
{
    // The colon of a label and what it labels, written as AirStrings::groupRowWords writes the one
    // after a member's name: no string is new (docs/CHATLIST-LINE.md rule 12).
    return words.isEmpty() ? kind : kind + QStringLiteral(": ") + words;
}

bool lineOf(const IChatLog& log, ChatLogIdx first, ChatLogIdx last, bool personChat,
            bool groupChat, Line* line)
{
    // A message the delivery gave up on waits below the conversation, apart.
    if (!log.isShown(last)) {
        return false;
    }
    *line = Line();
    const ChatLogItem& item = log.at(last);
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::fileTransfer: {
        const ToxFile& file = item.getContentAsFile().file;
        Air::Album::Tag album;
        if (Air::Album::readTag(file.resumeFileId, Air::Album::Where::File, &album)) {
            return albumLineOf(log, first, last, personChat, &album, line);
        }
        return fileLineOf(file, line);
    }
    case ChatLogItem::ContentType::message: {
        // The caption of an album: between two people the text its tag names, whenever it came;
        // elsewhere a text after an item, by the time of the two (ChatAlbums).
        const QByteArray& wireId = item.getContentAsMessage().message.wireId;
        const bool tagged = Air::Album::readTag(wireId, Air::Album::Where::Text);
        const bool ofAnAlbum = personChat ? tagged : anAlbumBefore(log, first, last);
        if (ofAnAlbum && albumLineOf(log, first, last, personChat, nullptr, line)) {
            return true;
        }
        return captionLineOf(log, first, last, personChat, groupChat, line);
    }
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return false;
}

} // namespace AirChatListMedia
