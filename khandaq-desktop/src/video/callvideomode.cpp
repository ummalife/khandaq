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

#include <cmath>
#include <cstdint>
#include <functional>

namespace {
constexpr float wantedFps = 30.0f;
constexpr float leastFps = 24.0f;
constexpr float mostFps = 60.0f;

bool about30(const VideoMode& mode)
{
    return std::fabs(mode.FPS - wantedFps) < 1.0f;
}

bool fits(const VideoMode& mode)
{
    return mode.width > 0 && mode.height > 0 && mode.width <= CallVideoMode::maxWidth
           && mode.height <= CallVideoMode::maxHeight;
}

/** The first mode that passes, or -1. */
int find(const QVector<VideoMode>& modes, const std::function<bool(const VideoMode&)>& passes)
{
    for (int i = 0; i < modes.size(); ++i) {
        if (passes(modes[i])) {
            return i;
        }
    }
    return -1;
}
} // namespace

VideoMode CallVideoMode::preferred(const QVector<VideoMode>& modes)
{
    const int chosen = preferredIndex(modes);
    return chosen < 0 ? VideoMode() : modes[chosen];
}

int CallVideoMode::preferredIndex(const QVector<VideoMode>& modes)
{
    int chosen = find(modes, [](const VideoMode& mode) {
        return mode.width == 640 && mode.height == 480 && about30(mode);
    });
    if (chosen < 0) {
        chosen = find(modes, [](const VideoMode& mode) {
            return mode.width == 1280 && mode.height == 720 && about30(mode);
        });
    }
    if (chosen < 0) {
        // The largest that fits at 24 fps or more; of the same size, the rate nearest 30.
        for (int i = 0; i < modes.size(); ++i) {
            const VideoMode& mode = modes[i];
            if (!fits(mode) || mode.FPS < leastFps || mode.FPS > mostFps) {
                continue;
            }
            if (chosen < 0) {
                chosen = i;
                continue;
            }
            const VideoMode& best = modes[chosen];
            const int area = mode.width * mode.height;
            const int bestArea = best.width * best.height;
            if (area > bestArea
                || (area == bestArea
                    && std::fabs(mode.FPS - wantedFps) < std::fabs(best.FPS - wantedFps))) {
                chosen = i;
            }
        }
    }
    if (chosen < 0) {
        // Nothing fits: the smallest, which the frames are scaled down from (capped).
        for (int i = 0; i < modes.size(); ++i) {
            const VideoMode& mode = modes[i];
            if (mode.width <= 0 || mode.height <= 0 || mode.FPS > mostFps) {
                continue;
            }
            const VideoMode& least = chosen < 0 ? mode : modes[chosen];
            if (chosen < 0 || mode.width * mode.height < least.width * least.height) {
                chosen = i;
            }
        }
    }
    return chosen;
}

QSize CallVideoMode::capped(const QSize& size)
{
    if (size.width() <= maxWidth && size.height() <= maxHeight) {
        return size;
    }
    // The side over its bound the most sets the scale and goes at its bound; the other follows,
    // rounded down, in integers, which keep the first exactly at its bound.
    const int64_t width = size.width();
    const int64_t height = size.height();
    int64_t sentWidth = maxWidth;
    int64_t sentHeight = maxHeight;
    if (width * maxHeight >= height * maxWidth) {
        sentHeight = height * maxWidth / width;
    } else {
        sentWidth = width * maxHeight / height;
    }
    return QSize(static_cast<int>(sentWidth) & ~1, static_cast<int>(sentHeight) & ~1);
}

// KHANDAQ (task 55): declared with the behaviour the app had: the camera opens as before, never in
// Full HD.
VideoMode CallVideoMode::preferred(const QVector<VideoMode>& modes, Air::CameraQuality::Choice)
{
    return preferred(modes);
}

int CallVideoMode::preferredIndex(const QVector<VideoMode>& modes, Air::CameraQuality::Choice)
{
    return preferredIndex(modes);
}

bool CallVideoMode::givesFullHd(const QVector<VideoMode>&)
{
    return false;
}

QSize CallVideoMode::box(Air::CameraQuality::Choice)
{
    return QSize(maxWidth, maxHeight);
}
