/*
    Copyright © 2021 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "src/chatlog/chatline.h"
#include "src/model/ichatlog.h"

#include <QDateTime>

#include <vector>
#include <map>

/**
 * Helper class to keep track of what we're currently rendering and in what order
 * Some constraints that may not be obvious
 *   * Rendered views are not always contiguous. When we clear the chatlog
 *   ongoing file transfers are not removed or else we would have no way to stop
 *   them. If history is loaded after this point then we could actually be
 *   inserting elements both before and in the middle of our existing rendered
 *   items
 *   * We need to be able to go from ChatLogIdx to rendered row index. E.g. if
 *   an SQL query is made for search, we need to map the result back to the
 *   displayed row to send it
 *   * We need to be able to map rows back to ChatLogIdx in order to decide where
 *   to insert newly added messages
 *   * Not all rendered lines will have an associated ChatLogIdx, date lines for
 *   example are not clearly at any ChatLogIdx
 *   * Need to track date messages to ensure that if messages are inserted above
 *   the current position the date line is moved appropriately
 *
 * The class is designed to be used like a vector over the currently rendered
 * items, but with some tweaks for ensuring items tied to the current view are
 * moved correctly (selection indexes, removal of associated date lines,
 * mappings of ChatLogIdx -> ChatLine::Ptr, etc.)
 */
class ChatLineStorage
{

    struct IdxInfo
    {
        size_t linePos;
        QDateTime timestamp;
    };
    /**
     * KHANDAQ (30.11.2026, inbox #72, K-01 rule f): where the line of an entry stands: by its time,
     * then by its index, in the transcript of a group (byTime); by its index alone in any other,
     * whose places all carry the time 0.
     */
    struct Place
    {
        qint64 timeMs;
        ChatLogIdx idx;

        bool operator<(const Place& other) const
        {
            return timeMs != other.timeMs ? timeMs < other.timeMs : idx < other.idx;
        }
    };
    using Lines_t = std::vector<ChatLine::Ptr>;
    using DateLineMap_t = std::map<ChatLine::Ptr, QDateTime>;
    using IdxInfoMap_t = std::map<Place, IdxInfo>;

public:
    // Types to conform with other containers
    using size_type = Lines_t::size_type;
    using reference = Lines_t::reference;
    using const_reference = Lines_t::const_reference;
    using const_iterator = Lines_t::const_iterator;
    using iterator = Lines_t::iterator;


public:
    /**
     * KHANDAQ (30.11.2026, inbox #72): byTime stands the lines of the entries by their time, as
     * the transcript of a group shows them (DisplayOrder); otherwise by their index.
     */
    explicit ChatLineStorage(bool byTime = false);

    iterator insertChatMessage(ChatLogIdx idx, QDateTime timestamp, ChatLine::Ptr line);
    iterator insertDateLine(QDateTime timestamp, ChatLine::Ptr line);

    /** The lowest index of the entries drawn. */
    ChatLogIdx firstIdx() const { return placeTimes.begin()->first; }

    /** The highest index of the entries drawn. */
    ChatLogIdx lastIdx() const { return placeTimes.rbegin()->first; }

    /**
     * KHANDAQ (30.11.2026, inbox #72): the entry whose line stands first; firstIdx() but in the
     * storage of a group, where a row relayed after newer ones stands at its time.
     */
    ChatLogIdx frontIdx() const { return idxInfoMap.begin()->first.idx; }

    /** KHANDAQ (30.11.2026, inbox #72): the entry whose line stands last. */
    ChatLogIdx backIdx() const { return idxInfoMap.rbegin()->first.idx; }

    /**
     * KHANDAQ (30.11.2026, inbox #72): whether the line of the entry at idx, dated timestamp,
     * would stand after every line of an entry drawn; true while there is none.
     */
    bool standsLast(ChatLogIdx idx, const QDateTime& timestamp) const;

    /** KHANDAQ (30.11.2026, inbox #72): the entries drawn, in the order their lines stand. */
    std::vector<ChatLogIdx> entries() const;

    bool contains(ChatLogIdx idx) const { return placeTimes.find(idx) != placeTimes.end(); }

    bool contains(QDateTime timestamp) const;

    /** The day marks with the time of the first line of their day. */
    const DateLineMap_t& dateLines() const
    {
        return dateMap;
    }

    iterator find(ChatLogIdx idx);
    iterator find(ChatLine::Ptr line);

    const_reference operator[](size_type idx) const { return lines[idx]; }

    const_reference operator[](ChatLogIdx idx) const
    {
        return lines[idxInfoMap.at(Place{placeTimes.at(idx), idx}).linePos];
    }

    size_type size() const { return lines.size(); }

    iterator begin() { return lines.begin(); }
    iterator end() { return lines.end(); }

    bool empty() const { return lines.empty(); }

    bool hasIndexedMessage() const { return !idxInfoMap.empty(); }

    void clear()
    {
        idxInfoMap.clear();
        placeTimes.clear();
        dateMap.clear();
        return lines.clear();
    }

    reference front() { return lines.front(); }
    reference back() { return lines.back(); }

    void erase(ChatLogIdx idx);
    iterator erase(iterator it);

private:
    iterator equivalentLineIterator(IdxInfoMap_t::iterator it);

    IdxInfoMap_t::iterator equivalentInfoIterator(iterator it);

    IdxInfoMap_t::iterator infoIteratorForIdx(ChatLogIdx idx_);

    iterator adjustItForDate(iterator it, QDateTime timestamp);

    /** The place the line of the entry at idx, dated timestamp, takes. */
    Place placeFor(ChatLogIdx idx, const QDateTime& timestamp) const;

    void incrementLinePosAfter(IdxInfoMap_t::iterator it);
    void decrementLinePosAfter(IdxInfoMap_t::iterator it);
    bool shouldRemovePreviousLine(iterator prevIt, iterator it);

    std::vector<ChatLine::Ptr> lines;
    std::map<ChatLine::Ptr, QDateTime> dateMap;
    IdxInfoMap_t idxInfoMap;
    /** KHANDAQ (30.11.2026, inbox #72): the time of the place of each entry drawn, by its index. */
    std::map<ChatLogIdx, qint64> placeTimes;
    bool byTime = false;
};
