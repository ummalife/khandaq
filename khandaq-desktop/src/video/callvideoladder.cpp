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

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <iterator>

constexpr int CallVideoLadder::kbpsFor1080;
constexpr int CallVideoLadder::kbpsFor720;
constexpr int CallVideoLadder::upMarginPercent;
constexpr qint64 CallVideoLadder::upHoldMs;
constexpr int CallVideoLadder::slowEncodeMs;
constexpr int CallVideoLadder::encodesMeasured;

namespace {
/** The rungs, from the top. */
constexpr int rungs[] = {1080, 720, 480};
constexpr int rungCount = static_cast<int>(sizeof(rungs) / sizeof(rungs[0]));

bool isRung(int side)
{
    return std::find(std::begin(rungs), std::end(rungs), side) != std::end(rungs);
}

/**
 * The top rung of a camera whose frames have side lines: the highest rung not above it; a camera
 * of fewer lines than the lowest rung is its own top.
 */
int topOf(int side)
{
    for (const int rung : rungs) {
        if (side >= rung) {
            return rung;
        }
    }
    return side;
}

/** The rung above rung, 0 for none. */
int above(int rung)
{
    for (int i = rungCount - 1; i > 0; --i) {
        if (rungs[i] == rung) {
            return rungs[i - 1];
        }
    }
    return 0;
}

/** The rung below rung, 0 for none. */
int below(int rung)
{
    for (int i = 0; i < rungCount - 1; ++i) {
        if (rungs[i] == rung) {
            return rungs[i + 1];
        }
    }
    return 0;
}
} // namespace

int CallVideoLadder::rungFor(qint64 kbps)
{
    if (kbps < kbpsFor720) {
        return 480;
    }
    return kbps < kbpsFor1080 ? 720 : 1080;
}

qint64 CallVideoLadder::upKbps(int rung)
{
    const qint64 threshold = rung >= 1080 ? kbpsFor1080 : kbpsFor720;
    return threshold * (100 + upMarginPercent) / 100;
}

QSize CallVideoLadder::size(const QSize& frame, int shortSide)
{
    const int side = std::min(frame.width(), frame.height());
    if (shortSide <= 0 || shortSide >= side) {
        return frame;
    }
    const int longSide = std::max(frame.width(), frame.height());
    // In floats and rounded half up as Math.round of Android does, to give the sizes it gives.
    const float sixteenths = static_cast<float>(longSide) * static_cast<float>(shortSide)
                             / static_cast<float>(side) / 16.0f;
    const int rounded = static_cast<int>(std::floor(static_cast<double>(sixteenths) + 0.5));
    const int scaled = std::max(16, rounded * 16);
    return frame.width() >= frame.height() ? QSize(scaled, shortSide) : QSize(shortSide, scaled);
}

int CallVideoLadder::shortSide(int frameShortSide, qint64 kbps, qint64 nowMs)
{
    const int top = std::min(topOf(frameShortSide), encodeCap);
    const int wanted = std::min(top, rungFor(kbps));
    if (current == 0 || wanted < current || (!isRung(current) && current < top)) {
        // The first frame of a call, down, or a camera of fewer lines than the ladder giving way
        // to a larger one: at once.
        step(wanted);
        return current;
    }
    const int next = above(current);
    if (next == 0 || next > top || kbps < upKbps(next)) {
        aboveSince = -1;
        return current;
    }
    if (aboveSince < 0) {
        aboveSince = nowMs;
    } else if (nowMs - aboveSince >= upHoldMs) {
        step(next);
    }
    return current;
}

void CallVideoLadder::encoded(qint64 ms)
{
    if (current == 0) {
        return;
    }
    const size_t at = static_cast<size_t>(encodeNext);
    encodeSum += ms - encodes[at];
    encodes[at] = ms;
    encodeNext = (encodeNext + 1) % encodesMeasured;
    if (encodeCount < encodesMeasured) {
        ++encodeCount;
    }
    if (encodeCount == encodesMeasured
        && encodeSum > static_cast<qint64>(slowEncodeMs) * encodesMeasured) {
        const int lower = below(current);
        if (lower != 0) {
            encodeCap = lower;
            step(lower);
        } else {
            forgetEncodes();
        }
    }
}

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
