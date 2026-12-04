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

/*
 * KHANDAQ (inbox #123): the entry of a log a kept reading place stands at
 * (docs/DESIGN-resume-position.md section 5, section 7).
 */

#pragma once

#include "src/model/air/airresume.h"
#include "src/model/ichatlog.h"

namespace Air {
namespace Resume {

/**
 * The entry of log the place was kept at, found by its time without loading anything
 * (IChatLog::entriesDated): of the messages of that time, the one at the index kept, else the first
 * of them in the order of the log; none of that time (it went), the newest message before it, looked
 * for in an hour, a day, then a month before it. False for none: the place goes.
 */
bool findEntry(const IChatLog& log, const Place& place, ChatLogIdx* idx);

} // namespace Resume
} // namespace Air
