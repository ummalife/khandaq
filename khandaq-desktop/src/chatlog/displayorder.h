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
#include "util/strongtype.h"

#include <QtGlobal>

#include <vector>

/** A place in the order a transcript shows the entries of its log in (DisplayOrder). */
using DisplayPos = NamedType<size_t, struct DisplayPosTag, Orderable, UnderlyingAddable,
                             UnitlessDifferencable, Incrementable>;

/**
 * KHANDAQ (30.11.2026, inbox #72, K-01 rule f): the order a transcript shows the entries of its log
 * in, as places from begin() up to end(), one for each entry. A group shows its entries by their
 * time, then by their index (byTime): a row a member relays from the history of the group comes to
 * the log after the live ones that came since, and stands among the entries of its time, as on iOS
 * and Android. Any other conversation shows them as they came: a place is the index itself.
 *
 * The places of a group are found from the end of the log back, only as far as they are asked for.
 * The entries from readFrom() on that are not older than the newest of those before it are the last
 * of the order, sorted; one older than that among them waits (waiting()) until the order reaches
 * back far enough to place it. The newest time of the entries before readFrom() comes from the log
 * (IChatLog::newestTimeIn), which reads a history for those it does not hold and loads none of
 * them. The places found stay as the order reaches further back; an entry new to the log moves
 * those after it by one.
 */
class DisplayOrder
{
public:
    DisplayOrder(const IChatLog& log, bool byTime);

    /** Whether the order goes by the time of the entries (a group), not by their index. */
    bool byTime() const
    {
        return timeOrder;
    }
    /**
     * The entries before floor are out of the order (the transcript was cleared of them,
     * ChatWidget::clear): it starts at the first after them. The place of such an entry is its
     * index, as is that of any index the log does not hold.
     */
    void setFloor(ChatLogIdx floor);
    /** The first place: of the first entry of the log, or of the first after the floor. */
    DisplayPos begin() const;
    /** One past the last place: the end of the log. */
    DisplayPos end() const;
    /** The place of the entry at idx; the order reaches back as far as it needs for it. */
    DisplayPos posOf(ChatLogIdx idx) const;
    /** The entry at pos; the order reaches back as far as it needs for it. */
    ChatLogIdx idxAt(DisplayPos pos) const;
    /** pos moved by delta places, no further than begin() and end(). */
    DisplayPos clampedAdd(DisplayPos pos, int delta) const;
    /** Whether the entry at idx stands before the one at other. */
    bool standsBefore(ChatLogIdx idx, ChatLogIdx other) const;
    /** Whether the place of the entry at idx is found: posOf() reads nothing more for it. */
    bool placed(ChatLogIdx idx) const;
    /** The first place found; the order reaches back for those before it. */
    DisplayPos placedBegin() const;
    /** The first entry the order has read; it has read every one after it. */
    ChatLogIdx readFrom() const;
    /** The entries read that wait for a place before placedBegin(). */
    std::vector<ChatLogIdx> waiting() const;

    /** How many entries the order reads at a time as it reaches back. */
    static constexpr size_t readAhead = 100;

private:
    struct Key
    {
        qint64 timeMs;
        ChatLogIdx idx;

        bool operator<(const Key& other) const
        {
            return timeMs != other.timeMs ? timeMs < other.timeMs : idx < other.idx;
        }
    };

    /** Takes in what the log told of since, or starts again from its end. */
    void sync() const;
    /** Reads back from the entry at from, and places what may stand now. */
    void reachBack(ChatLogIdx from) const;
    /** readAhead entries before idx, no further back than the first. */
    ChatLogIdx stepBack(ChatLogIdx idx) const;
    Key keyOf(ChatLogIdx idx) const;
    bool isPlaced(const Key& key) const;

    const IChatLog& log;
    const bool timeOrder;
    ChatLogIdx floorIdx{0};

    // What the order knows of a group, as of the last sync(): the entries of [first, endIdx) are in
    // it; those from known on are in sorted (the last of the order) or in parked.
    mutable bool started = false;
    mutable ChatLogIdx first{0};
    mutable ChatLogIdx known{0};
    mutable ChatLogIdx endIdx{0};
    /** The newest time of the entries of [first, known); the lowest there is for none. */
    mutable qint64 floorMs = 0;
    mutable std::vector<Key> sorted;
    mutable std::vector<Key> parked;
};
