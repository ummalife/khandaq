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

namespace Air {

/**
 * KHANDAQ (MED-18): a file of a member the person stopped here (Decline or Cancel) stays stopped
 * whatever of it was on its way. The core drops what comes of such a file after the stop
 * (Core::stopGroupFile) until a tap asks for it again (Core::fetchGroupFile); what it handed on to
 * the main thread before the stop reaches the window after it, and goes as step says.
 */
namespace GroupFileStop {

/** What of a file of a member reaches the main thread, which the core handed on as it came. */
enum class Reached
{
    /** Its BEGIN, at once or in its turn after what came of it before, or its wait for a tap. */
    Offer,
    /** The file whole: in one packet, put together of its chunks, or relayed from the history. */
    Whole,
    /** The file written where the files of its group go, which makes its entry Ready. */
    Written,
};

/** What the main thread does with what reached it. */
enum class Step
{
    /** It goes as it came: the entry of the file is made, moves or ends by it. */
    Goes,
    /** It makes no entry and moves none, and the bytes it brought go. */
    Dropped,
    /** The file written goes, and its entry stays as the stop left it. */
    Removed,
};

/**
 * What the main thread does with what reached it of a file of a member. stoppedHere: the person
 * stopped the file here and did not ask for it again (Core::groupFileStopped). Of such a file
 * nothing makes an entry, moves one or keeps a file: its entry stays as the stop left it.
 */
Step step(Reached reached, bool stoppedHere);

} // namespace GroupFileStop
} // namespace Air
