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

#include "displayorder.h"

#include <algorithm>
#include <iterator>
#include <limits>

namespace {
/** The time before every other: the newest of no entries. */
constexpr qint64 noTime = std::numeric_limits<qint64>::min();
} // namespace

constexpr size_t DisplayOrder::readAhead;

DisplayOrder::DisplayOrder(const IChatLog& log_, bool byTime_)
    : log{log_}
    , timeOrder{byTime_}
{
}

void DisplayOrder::setFloor(ChatLogIdx floor)
{
    if (floor == floorIdx) {
        return;
    }
    floorIdx = floor;
    started = false;
}

DisplayPos DisplayOrder::begin() const
{
    if (!timeOrder) {
        return DisplayPos(std::max(log.getFirstIdx(), floorIdx).get());
    }
    sync();
    return DisplayPos(first.get());
}

DisplayPos DisplayOrder::end() const
{
    if (!timeOrder) {
        return DisplayPos(log.getNextIdx().get());
    }
    sync();
    return DisplayPos(endIdx.get());
}

DisplayPos DisplayOrder::posOf(ChatLogIdx idx) const
{
    if (!timeOrder) {
        return DisplayPos(idx.get());
    }
    sync();
    if (idx < first || idx >= endIdx) {
        return DisplayPos(idx.get());
    }
    const Key key = keyOf(idx);
    while (!isPlaced(key)) {
        reachBack(stepBack(std::min(idx, known)));
    }
    const auto at = std::lower_bound(sorted.begin(), sorted.end(), key);
    return placedBegin() + static_cast<size_t>(std::distance(sorted.begin(), at));
}

ChatLogIdx DisplayOrder::idxAt(DisplayPos pos) const
{
    if (!timeOrder) {
        return ChatLogIdx(pos.get());
    }
    sync();
    if (pos.get() < first.get() || pos.get() >= endIdx.get()) {
        return ChatLogIdx(pos.get());
    }
    while (pos < placedBegin()) {
        reachBack(stepBack(known));
    }
    return sorted[pos - placedBegin()].idx;
}

DisplayPos DisplayOrder::clampedAdd(DisplayPos pos, int delta) const
{
    const DisplayPos low = begin();
    const DisplayPos high = end();
    if (delta < 0) {
        const size_t back = static_cast<size_t>(-static_cast<qint64>(delta));
        return pos.get() < low.get() + back ? low : pos - back;
    }
    const size_t ahead = static_cast<size_t>(delta);
    return pos.get() + ahead > high.get() ? high : pos + ahead;
}

bool DisplayOrder::standsBefore(ChatLogIdx idx, ChatLogIdx other) const
{
    if (!timeOrder) {
        return idx < other;
    }
    return keyOf(idx) < keyOf(other);
}

bool DisplayOrder::placed(ChatLogIdx idx) const
{
    if (!timeOrder) {
        return true;
    }
    sync();
    if (idx < known || idx >= endIdx) {
        return false;
    }
    return isPlaced(keyOf(idx));
}

DisplayPos DisplayOrder::placedBegin() const
{
    if (!timeOrder) {
        return begin();
    }
    sync();
    return DisplayPos(endIdx.get() - sorted.size());
}

ChatLogIdx DisplayOrder::readFrom() const
{
    if (!timeOrder) {
        return ChatLogIdx(begin().get());
    }
    sync();
    return known;
}

std::vector<ChatLogIdx> DisplayOrder::waiting() const
{
    std::vector<ChatLogIdx> entries;
    if (!timeOrder) {
        return entries;
    }
    sync();
    entries.reserve(parked.size());
    for (const Key& key : parked) {
        entries.push_back(key.idx);
    }
    return entries;
}

void DisplayOrder::sync() const
{
    const ChatLogIdx logFirst = std::max(log.getFirstIdx(), floorIdx);
    const ChatLogIdx logEnd = std::max(log.getNextIdx(), logFirst);
    if (!started || logFirst != first || logEnd < endIdx) {
        // From the end of the log back: nothing placed yet, all of it before.
        started = true;
        first = logFirst;
        known = logEnd;
        endIdx = logEnd;
        floorMs = known > first ? log.newestTimeIn(first, known) : noTime;
        sorted.clear();
        parked.clear();
        return;
    }
    // A new entry stands among the last when it is not older than those not read: a row relayed
    // older than that waits for the order to reach back to it.
    for (ChatLogIdx i = endIdx; i < logEnd; ++i) {
        const Key key = keyOf(i);
        if (key.timeMs >= floorMs) {
            sorted.insert(std::upper_bound(sorted.begin(), sorted.end(), key), key);
        } else {
            parked.push_back(key);
        }
    }
    endIdx = logEnd;
}

void DisplayOrder::reachBack(ChatLogIdx from) const
{
    from = std::max(from, first);
    if (from >= known) {
        return;
    }
    const qint64 floorNow = from > first ? log.newestTimeIn(first, from) : noTime;
    // A history loads those it does not hold at once, from the first asked for on (ChatHistory).
    std::vector<Key> joining;
    for (ChatLogIdx i = from; i < known; ++i) {
        const Key key = keyOf(i);
        if (key.timeMs >= floorNow) {
            joining.push_back(key);
        } else {
            parked.push_back(key);
        }
    }
    // Those that waited and stand after every entry still not read now.
    const auto stay = std::partition(parked.begin(), parked.end(),
                                     [floorNow](const Key& key) { return key.timeMs < floorNow; });
    joining.insert(joining.end(), stay, parked.end());
    parked.erase(stay, parked.end());
    std::sort(joining.begin(), joining.end());
    // They stand before those placed already; merged all the same, whatever the log said of the
    // time of the entries not read.
    std::vector<Key> merged;
    merged.reserve(sorted.size() + joining.size());
    std::merge(joining.begin(), joining.end(), sorted.begin(), sorted.end(),
               std::back_inserter(merged));
    sorted.swap(merged);
    known = from;
    floorMs = floorNow;
}

ChatLogIdx DisplayOrder::stepBack(ChatLogIdx idx) const
{
    const size_t room = idx > first ? idx - first : 0;
    return idx - std::min(readAhead, room);
}

DisplayOrder::Key DisplayOrder::keyOf(ChatLogIdx idx) const
{
    return Key{IChatLog::timeMsOf(log.at(idx).getTimestamp()), idx};
}

bool DisplayOrder::isPlaced(const Key& key) const
{
    return key.idx >= known && key.timeMs >= floorMs;
}
