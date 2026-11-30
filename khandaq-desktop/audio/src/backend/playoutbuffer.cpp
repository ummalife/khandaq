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

#include "playoutbuffer.h"

#include <algorithm>
#include <cmath>
#include <vector>

// Defined here too: QCOMPARE takes them by reference (C++11), and MinGW links them as such.
constexpr int PlayoutBuffer::minTargetMs;
constexpr int PlayoutBuffer::maxTargetMs;
constexpr int PlayoutBuffer::capMs;
constexpr int PlayoutBuffer::jitterWindowMs;
constexpr int PlayoutBuffer::excessWindowMs;

namespace {
/** A frame is quiet within 6 dB of the quietest of late, and always under -50 dBFS, never over -30. */
constexpr double quietOverFloor = 2.0;
constexpr double alwaysQuiet = 0.0031623;
constexpr double neverQuiet = 0.031623;
/** The quietest level rises 1 dB a second. */
constexpr double floorRisePerMs = 1.0 / 20000.0;
/** The late frames the target covers: all but the latest 5 %. */
constexpr double coveredShare = 0.95;
} // namespace

PlayoutBuffer::Decision PlayoutBuffer::arrive(int64_t nowMs, int frameMs, int pendingMs, int heldMs,
                                              double level)
{
    if (startMs < 0) {
        startMs = nowMs;
    }
    // How late the frame came for its place in the sound.
    lateness.emplace_back(nowMs, nowMs - startMs - receivedMs);
    receivedMs += frameMs;
    while (!lateness.empty() && lateness.front().first < nowMs - jitterWindowMs) {
        lateness.pop_front();
    }
    std::vector<int64_t> delays;
    delays.reserve(lateness.size());
    for (const auto& entry : lateness) {
        delays.push_back(entry.second);
    }
    const int64_t earliest = *std::min_element(delays.begin(), delays.end());
    const auto covered =
        delays.begin()
        + static_cast<std::ptrdiff_t>(coveredShare * static_cast<double>(delays.size() - 1));
    std::nth_element(delays.begin(), covered, delays.end());
    const int64_t jitter = *covered - earliest;
    target = static_cast<int>(
        std::max<int64_t>(minTargetMs, std::min<int64_t>(maxTargetMs, jitter + frameMs)));

    const bool isQuiet = quiet(level, nowMs);
    late = late || (waiting && lateness.back().second - earliest >= target);
    depths.emplace_back(nowMs, pendingMs + heldMs);
    while (!depths.empty() && depths.front().first < nowMs - excessWindowMs) {
        depths.pop_front();
    }

    if (!waiting && pendingMs <= 0) {
        // The source ran dry: it waits for the target.
        waiting = true;
        waitingSinceMs = -1;
    }
    if (waiting) {
        if (heldMs + frameMs > capMs) {
            return Decision::Drop;
        }
        if (waitingSinceMs < 0) {
            waitingSinceMs = nowMs;
        }
        return Decision::Hold;
    }
    if (pendingMs + frameMs > capMs) {
        lastDropMs = nowMs;
        return Decision::Drop;
    }
    if (isQuiet && nowMs - lastDropMs >= 2 * frameMs
        && nowMs - depths.front().first >= excessWindowMs - frameMs) {
        int least = depths.front().second;
        for (const auto& entry : depths) {
            least = std::min(least, entry.second);
        }
        if (least > target + frameMs) {
            lastDropMs = nowMs;
            return Decision::Drop;
        }
    }
    return Decision::Queue;
}

bool PlayoutBuffer::release(int64_t nowMs, int heldMs)
{
    if (!waiting || heldMs <= 0) {
        return false;
    }
    if (!late && heldMs < target && (waitingSinceMs < 0 || nowMs - waitingSinceMs < target)) {
        return false;
    }
    waiting = false;
    late = false;
    waitingSinceMs = -1;
    // What the queue held before it ran dry is no guide to what it holds now.
    depths.clear();
    return true;
}

bool PlayoutBuffer::holding() const
{
    return waiting;
}

int PlayoutBuffer::targetMs() const
{
    return target;
}

void PlayoutBuffer::reset()
{
    *this = PlayoutBuffer();
}

bool PlayoutBuffer::quiet(double level, int64_t nowMs)
{
    if (floorAtMs >= 0) {
        floor *= std::pow(10.0, floorRisePerMs * static_cast<double>(nowMs - floorAtMs));
    }
    floorAtMs = nowMs;
    floor = std::min(floor, level);
    const double line = std::max(alwaysQuiet, std::min(neverQuiet, floor * quietOverFloor));
    return level <= line;
}
