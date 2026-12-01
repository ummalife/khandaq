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

#include "src/model/air/airalbum.h"
#include "src/model/ichatlog.h"

#include <QHash>
#include <QString>

#include <map>
#include <vector>

/**
 * KHANDAQ (30.11.2026): the albums a transcript draws as one entry (DESIGN-media-albums.md, 4.2):
 * which entries of its log make them (Air::Album::assemble), read from the ids the history keeps.
 * One line per item stays in the transcript: the line of the earliest item draws the grid and the
 * caption under it, and the lines of the other items, of a copy and of the caption draw nothing,
 * since others may have written between them in a group. Nothing of it is stored.
 */
class ChatAlbums
{
public:
    /** personChat: the caption joins by its msgV3 id; otherwise by the rule of a group. */
    ChatAlbums(const IChatLog& log, bool personChat);

    /**
     * Reads the entries from first up to end, which the log holds, and joins their albums as they
     * are at nowMs.
     * @return The entries whose part changed since the last refresh: an anchor that came, went or
     * draws another grid, and an entry hidden or shown again
     */
    std::vector<ChatLogIdx> refresh(ChatLogIdx first, ChatLogIdx end, qint64 nowMs);
    /**
     * KHANDAQ (30.11.2026, inbox #72): as above, for the entries in the order of the log; in a
     * group the lines drawn are those of a while, whose entries need not follow one another.
     */
    std::vector<ChatLogIdx> refresh(const std::vector<ChatLogIdx>& entries, qint64 nowMs);
    /** Something of the file at idx moved at nowMs: an offer, a chunk, its end. */
    void moved(ChatLogIdx idx, qint64 nowMs);
    /** Forgets every album and every movement, as for a transcript drawn anew. */
    void clear();

    /** The grid the entry at idx draws; null for an entry that is no album's anchor. */
    const Air::Album::Grid* gridAt(ChatLogIdx idx) const;
    /** The grid the entry at idx is part of: its anchor, an item, a copy, its caption; or null. */
    const Air::Album::Grid* gridOf(ChatLogIdx idx) const;
    /** The anchor of the grid the entry at idx is part of; idx itself for any other entry. */
    ChatLogIdx anchorOf(ChatLogIdx idx) const;
    /** Whether the entry at idx draws nothing, as part of a grid another entry draws. */
    bool hides(ChatLogIdx idx) const;
    /** When the next album still moving turns quiet, in ms since 1970; -1 for none. */
    qint64 quietAtMs() const;

    /** The row of the entry at idx as assemble reads it; false for one that is no row. */
    static bool rowOf(const IChatLog& log, ChatLogIdx idx, bool personChat, qint64 movedMs,
                      Air::Album::Row* row);
    /**
     * KHANDAQ (01.12.2026, inbox #109): the row of an item, whichever entry it is of: all but its
     * place. forOne: the item is a private message of a group.
     */
    static bool rowOf(const ChatLogItem& item, bool forOne, bool personChat, qint64 movedMs,
                      Air::Album::Row* row);

private:
    QString partOf(ChatLogIdx idx) const;

    const IChatLog& log;
    const bool personChat;
    Air::Album::Assembly assembly;
    /** The grids by their anchors, and every entry of a grid by its anchor. */
    std::map<ChatLogIdx, int> gridByAnchor;
    std::map<ChatLogIdx, ChatLogIdx> anchorByEntry;
    std::map<ChatLogIdx, bool> hidden;
    /** The last time a file of this run moved, by its entry. */
    QHash<size_t, qint64> movedMs;
};
