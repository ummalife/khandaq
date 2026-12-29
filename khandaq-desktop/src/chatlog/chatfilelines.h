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

#include "src/model/air/airconversation.h"
#include "src/model/air/airfileline.h"
#include "src/model/ichatlog.h"

#include <QString>

#include <functional>
#include <map>
#include <vector>

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the lines of the forwarded
 * files a transcript draws (Air::FileLine): which text of its log is the line of which file, read
 * from the ids the history keeps. A file draws "Forwarded from" and the name over itself from its
 * line; the line of a photo or a video with words stands under it as its caption, without the
 * header, and the line of any other file draws nothing. An album draws its own: its caption is its
 * line (ChatAlbums). Nothing of it is stored.
 */
class ChatFileLines
{
public:
    /**
     * personChat: a line joins by its tag; otherwise by the rule of a group (Saved Messages
     * too).
     */
    ChatFileLines(const IChatLog& log, bool personChat);

    /**
     * Reads the entries, which the log holds, in the order the transcript shows them, and joins
     * their lines.
     * @return The entries whose part changed since the last refresh: a file whose line came, went
     * or says other words, and a line that came or went
     */
    std::vector<ChatLogIdx> refresh(const std::vector<ChatLogIdx>& entries);
    /** Forgets every line, as for a transcript drawn anew. */
    void clear();

    /** The line of the file at idx; false for an entry that has none. */
    bool lineOf(ChatLogIdx idx, ChatLogIdx* line) const;
    /** The file whose line is the entry at idx; false for an entry that is no line. */
    bool fileOf(ChatLogIdx idx, ChatLogIdx* file) const;
    /** Every file with its line, by the file. */
    const std::map<ChatLogIdx, ChatLogIdx>& files() const;
    /**
     * KHANDAQ (inbox #171): whether the entry at idx is the line of a forwarded photo or video with
     * words, which stand under it as its caption, without the header its file shows.
     */
    bool isPictureLine(ChatLogIdx idx) const;

    /**
     * KHANDAQ (inbox #44; inbox #256, docs/CHATLIST-LINE.md rule 10): whether the text at idx of
     * log is the caption of the photo or the video at fileIdx, the entry shown right before it
     * (Air::isCaption), by what the two entries are: the transcript shows it in the run of the
     * photo, its author not named again (ChatWidget::isCaptionOf), and the line of the chat's row
     * reads it so (AirChatListMedia). An action, and a private message in the feed of a group, are
     * no caption. lines: the lines of the forwarded files the transcript draws, whose photo or
     * video takes the words of its line as its caption and no other; null for the list of chats,
     * which shows the line of a forward as its own (section 7 there). groupChat: a group's log.
     * keyOf: the run of an entry (ChatWidget::runKeyOf).
     */
    static bool isCaptionOf(const IChatLog& log, const ChatFileLines* lines, bool personChat,
                            bool groupChat, ChatLogIdx fileIdx, ChatLogIdx idx,
                            const std::function<Air::RunKey(const ChatLogItem&)>& keyOf);

    /** The row of an item as Air::FileLine reads it; false for one that is no file and no text. */
    static bool rowOf(const ChatLogItem& item, bool forOne, bool personChat,
                      Air::FileLine::Row* row);

private:
    QString partOf(ChatLogIdx idx) const;

    const IChatLog& log;
    const bool personChat;
    std::map<ChatLogIdx, ChatLogIdx> lineByFile;
    std::map<ChatLogIdx, ChatLogIdx> fileByLine;
    /** The words of each line, by the file it is of, as they were read. */
    std::map<ChatLogIdx, QString> words;
};
