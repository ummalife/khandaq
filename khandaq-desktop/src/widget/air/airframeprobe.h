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

#ifdef KHANDAQ_SCREENSHOT_HOOK

#include <QVector>

class QString;
class QWidget;

/**
 * KHANDAQ (APP-10, 14.12.2026), test builds only: how evenly the app's animations are stepped on
 * this computer, and what this computer offers to step them by. For the walks of Windows and Linux,
 * where Qt 5 steps every animation from its timer of 16 ms (ScreenRateAnimationDriver is macOS's).
 */
namespace AirFrameProbe {

/** The steps of animations as they came, and what they say against a screen of periodMs. */
struct Steps
{
    /** Steps in all, and seconds of animation they span. */
    int steps = 0;
    double seconds = 0.0;
    /** The gaps between steps in milliseconds. */
    double minMs = 0.0;
    double medianMs = 0.0;
    double p95Ms = 0.0;
    double maxMs = 0.0;
    /**
     * Frames of the screen, a period each from the first step on, no step fell in: one frame
     * shown twice.
     */
    int missedFrames = 0;
    /** Steps beyond the first in a frame of the screen: steps never seen. */
    int doubledSteps = 0;
};

/**
 * The times of steps (nanoseconds, in order) against a screen of periodMs, its frames counted from
 * the first step on: what Steps says of them. Fewer than two times say nothing but their count.
 */
Steps measure(const QVector<qint64>& stepNs, double periodMs);

/**
 * Runs an animation of ms milliseconds runs times, one after another, as Qt steps it, then samples
 * a precise timer at the period of the window's screen and at 144 Hz's and, on Windows, what DWM
 * and DXGI say of the screen's frames (DwmFlush, IDXGIOutput::WaitForVBlank, in a thread of their
 * own, loaded as the app runs). Writes all of it to path, one "key: value" line each; the walk goes
 * on meanwhile and should wait for it.
 */
void run(QWidget* window, const QString& path, int ms, int runs);

} // namespace AirFrameProbe

#endif
