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

#include "src/video/callvideomode.h"

#include <algorithm>
#include <cmath>

namespace {
using Air::CameraQuality::Choice;

constexpr float wantedFps = 30.0f;
constexpr float leastFps = 24.0f;
constexpr float mostFps = 60.0f;

bool inRate(const VideoMode& mode)
{
    return mode.FPS >= leastFps && mode.FPS <= mostFps;
}

int area(const VideoMode& mode)
{
    return mode.width * mode.height;
}

/** Of two modes of one size, whether mode is nearer 30 fps than best. */
bool nearer30(const VideoMode& mode, const VideoMode& best)
{
    return std::fabs(mode.FPS - wantedFps) < std::fabs(best.FPS - wantedFps);
}

/** The mode of width x height at 24 to 60 fps nearest 30, or -1. */
int exactly(const QVector<VideoMode>& modes, int width, int height)
{
    int chosen = -1;
    for (int i = 0; i < modes.size(); ++i) {
        const VideoMode& mode = modes[i];
        if (mode.width != width || mode.height != height || !inRate(mode)) {
            continue;
        }
        if (chosen < 0 || nearer30(mode, modes[chosen])) {
            chosen = i;
        }
    }
    return chosen;
}

/** The largest mode within box at 24 to 60 fps; of the same size, the rate nearest 30; or -1. */
int largestWithin(const QVector<VideoMode>& modes, const QSize& box)
{
    int chosen = -1;
    for (int i = 0; i < modes.size(); ++i) {
        const VideoMode& mode = modes[i];
        if (mode.width <= 0 || mode.height <= 0 || mode.width > box.width()
            || mode.height > box.height() || !inRate(mode)) {
            continue;
        }
        if (chosen < 0 || area(mode) > area(modes[chosen])
            || (area(mode) == area(modes[chosen]) && nearer30(mode, modes[chosen]))) {
            chosen = i;
        }
    }
    return chosen;
}

/** The smallest mode of 60 fps or less, or -1. */
int smallest(const QVector<VideoMode>& modes)
{
    int chosen = -1;
    for (int i = 0; i < modes.size(); ++i) {
        const VideoMode& mode = modes[i];
        if (mode.width <= 0 || mode.height <= 0 || mode.FPS > mostFps) {
            continue;
        }
        if (chosen < 0 || area(mode) < area(modes[chosen])) {
            chosen = i;
        }
    }
    return chosen;
}
} // namespace

VideoMode CallVideoMode::preferred(const QVector<VideoMode>& modes, Choice quality)
{
    const int chosen = preferredIndex(modes, quality);
    return chosen < 0 ? VideoMode() : modes[chosen];
}

int CallVideoMode::preferredIndex(const QVector<VideoMode>& modes, Choice quality)
{
    const QSize sizes[] = {QSize(1920, 1080), QSize(1280, 720), QSize(640, 480)};
    const QSize top = box(quality);
    for (const QSize& size : sizes) {
        if (size.width() > top.width() || size.height() > top.height()) {
            continue;
        }
        const int chosen = exactly(modes, size.width(), size.height());
        if (chosen >= 0) {
            return chosen;
        }
    }
    const int within = largestWithin(modes, top);
    // Nothing fits: the smallest, which the ladder of a call takes down to the lines it sends.
    return within >= 0 ? within : smallest(modes);
}

bool CallVideoMode::givesFullHd(const QVector<VideoMode>& modes)
{
    const VideoMode mode = preferred(modes, Choice::FullHd);
    return std::min(mode.width, mode.height) >= 1080;
}

QSize CallVideoMode::box(Choice quality)
{
    return quality == Choice::FullHd ? QSize(1920, 1080) : QSize(1280, 720);
}
