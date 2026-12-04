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

#include "src/model/air/airresumelog.h"

#include "src/model/chatlogitem.h"

#include <vector>

namespace Air {
namespace Resume {

namespace {
bool isMessage(const ChatLogItem& item)
{
    return item.getContentType() != ChatLogItem::ContentType::systemMessage;
}

std::vector<IChatLog::DatedPlace> datedIn(const IChatLog& log, qint64 fromMs, qint64 toMs)
{
    std::vector<IChatLog::DatedPlace> places;
    log.entriesDated(fromMs, toMs, isMessage,
                     [&places](const IChatLog::DatedPlace& at, const ChatLogItem&) { places.push_back(at); });
    return places;
}
} // namespace

bool findEntry(const IChatLog& log, const Place& place, ChatLogIdx* idx)
{
    if (place.atEnd || place.time <= 0 || idx == nullptr) {
        return false;
    }
    bool numbered = false;
    const ChatLogIdx kept(static_cast<size_t>(place.anchor.toULongLong(&numbered)));
    const std::vector<IChatLog::DatedPlace> sameTime = datedIn(log, place.time, place.time);
    if (!sameTime.empty()) {
        // Its time first: an index moves when a message before it is deleted, a time does not. Of
        // several of that time, the one at the index kept, else the first in the order of the log.
        *idx = log.idxOf(sameTime.front());
        if (numbered && sameTime.size() > 1) {
            for (const IChatLog::DatedPlace& at : sameTime) {
                const ChatLogIdx found = log.idxOf(at);
                if (found == kept) {
                    *idx = found;
                    break;
                }
            }
        }
        return *idx >= log.getFirstIdx() && *idx < log.getNextIdx();
    }
    // It went (section 5): the newest message before it, as near as it may be.
    constexpr qint64 hourMs = 60LL * 60 * 1000;
    for (const qint64 reach : {hourMs, 24 * hourMs, 31 * 24 * hourMs}) {
        const std::vector<IChatLog::DatedPlace> before = datedIn(log, place.time - reach, place.time);
        if (!before.empty()) {
            *idx = log.idxOf(before.back());
            return *idx >= log.getFirstIdx() && *idx < log.getNextIdx();
        }
    }
    return false;
}

} // namespace Resume
} // namespace Air
