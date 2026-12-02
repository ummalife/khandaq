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

#include <QtGlobal>

#include <algorithm>

namespace Air {
/**
 * KHANDAQ (power, 01.12.2026): when to look next whether nobody is at the computer. It was asked
 * every second, for a status that changes after minutes.
 */
namespace AutoAway {
/**
 * At most this late, whatever changed meanwhile: the setting, the status, a computer that slept.
 */
constexpr int longestMs = 15 * 1000;
/** While away by itself: the status is back this soon after the person is. */
constexpr int returnMs = 5 * 1000;
constexpr int shortestMs = 1000;

/**
 * @param thresholdMs idle time that means away; 0 for never
 * @param idleMs idle time now
 * @param away the status is Away by itself
 */
inline int nextLookMs(quint32 thresholdMs, quint32 idleMs, bool away)
{
    if (away) {
        return returnMs;
    }
    if (thresholdMs == 0) {
        return longestMs;
    }
    if (idleMs >= thresholdMs) {
        // It holds already, for a status that takes none of it now.
        return shortestMs;
    }
    const quint32 left = thresholdMs - idleMs;
    return static_cast<int>(
        std::min<quint32>(std::max<quint32>(left, shortestMs), longestMs));
}
} // namespace AutoAway
} // namespace Air
