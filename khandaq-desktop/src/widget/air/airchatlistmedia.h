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

#include "src/model/ichatlog.h"

#include <QString>

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): what the line under a chat's name says of
 * a photo, a video, a voice message or an album it shows: the glyph of its kind (rule 9), what it
 * is ("Photo", "Album: 5 photos"), and the words of the caption the conversation shows with it as
 * one message, in their place, whichever of the two is the last (rules 10 and 11). The caption is
 * found by the rule of the transcript (ChatFileLines::isCaptionOf, ChatAlbums), among the entries
 * the list reads of the log, which ChatHistory holds in memory.
 */
namespace AirChatListMedia {

/** The line of a picture, a voice message or an album. */
struct Line
{
    /** The glyph of its kind, by the name of its icon (img/air): image, video, mic or images. */
    QString glyph;
    /**
     * What it is, in the language of the app: "Photo", "Video", "Voice message", "Album: 5
     * photos".
     */
    QString kind;
    /**
     * The words of its caption on one line (rules 1 to 4); empty for none, and for a caption with
     * no words, whose picture says what it is (rule 3).
     */
    QString words;
    /** The entry of its caption, a ChatLogIdx; -1 for none. */
    qint64 caption = -1;

    /** What the line shows after the glyph: the words, else what it is. */
    QString text() const;
    /**
     * What a screen reader hears (rule 12): what it is, then the words, as a label and what it
     * labels; what it is alone without words.
     */
    QString spoken() const;
};

/**
 * The line of the entry at last of log, the newest one its row shows: a photo, a video, a voice
 * message, an item of an album, or the caption of a picture or of an album; false for any other
 * entry, whose line is its own, as before. first: the oldest entry it may read. personChat: a chat
 * with a person, whose captions join as its transcript joins them; groups and Saved Messages go by
 * the rule of a group (groupChat: a group's, whose private messages are no caption).
 */
bool lineOf(const IChatLog& log, ChatLogIdx first, ChatLogIdx last, bool personChat,
            bool groupChat, Line* line);

} // namespace AirChatListMedia
