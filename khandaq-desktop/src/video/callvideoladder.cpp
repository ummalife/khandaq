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

#include "src/video/callvideoladder.h"

constexpr int CallVideoLadder::kbpsFor1080;
constexpr int CallVideoLadder::kbpsFor720;
constexpr int CallVideoLadder::upMarginPercent;
constexpr qint64 CallVideoLadder::upHoldMs;
constexpr int CallVideoLadder::slowEncodeMs;
constexpr int CallVideoLadder::encodesMeasured;

// Declared with the behaviour the app had: no ladder, the frames of the camera go as they are.

int CallVideoLadder::rungFor(qint64)
{
    return 0;
}

qint64 CallVideoLadder::upKbps(int)
{
    return 0;
}

QSize CallVideoLadder::size(const QSize& frame, int)
{
    return frame;
}

int CallVideoLadder::shortSide(int frameShortSide, qint64, qint64)
{
    return frameShortSide;
}

void CallVideoLadder::encoded(qint64) {}

void CallVideoLadder::reset()
{
    current = 0;
    encodeCap = std::numeric_limits<int>::max();
    aboveSince = -1;
    forgetEncodes();
}

void CallVideoLadder::step(int rung)
{
    if (rung != current) {
        current = rung;
        forgetEncodes();
    }
    aboveSince = -1;
}

void CallVideoLadder::forgetEncodes()
{
    encodes.fill(0);
    encodeCount = 0;
    encodeNext = 0;
    encodeSum = 0;
}
