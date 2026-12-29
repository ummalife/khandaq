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

#include <QSize>
#include <QtGlobal>

#include <array>
#include <limits>

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): the ladder of a call's picture, the
 * same numbers on every client (CallVideoLadder on Android, OCTCallVideoLadder on iOS). The rate
 * toxav reports picks the short side of the frames sent, 1080, 720 or 480 lines, never above the
 * camera's: below 1500 kbit/s 720, below 600 480. Down is at once and may take two rungs. Up is
 * one rung at a time, only after the rate has stayed at the next rung's threshold and a fifth more
 * for ten seconds; every step, either way, starts those ten seconds again, so a rate that wavers
 * about a threshold does not change the size each time (each change is a new size at the
 * receiver). A mean of more than 40 ms over the last 30 encodes takes one rung down for the rest
 * of the call. The frames of one call come one after another (CallVideoSetup::CallVideoQuality
 * holds the ladder under its lock); reset() starts the next call afresh.
 */
class CallVideoLadder
{
public:
    /** At this rate and above, 1080 lines; below it 720. */
    static constexpr int kbpsFor1080 = 1500;
    /** At this rate and above, 720 lines; below it 480. */
    static constexpr int kbpsFor720 = 600;
    /** A step up waits for the next rung's threshold and this share more. */
    static constexpr int upMarginPercent = 20;
    /** And for that rate held this long, counted from the last step. */
    static constexpr qint64 upHoldMs = 10000;
    /** A mean encode over this, over encodesMeasured encodes, is slow. */
    static constexpr int slowEncodeMs = 40;
    static constexpr int encodesMeasured = 30;

    /** The rung the rate alone asks for. */
    static int rungFor(qint64 kbps);
    /** The rate a step up to rung waits for: its threshold and a fifth more. */
    static qint64 upKbps(int rung);
    /**
     * The size of a frame of size frame with shortSide lines, its proportions kept and its long
     * side on a multiple of 16; its own size when it has no more lines than that.
     */
    static QSize size(const QSize& frame, int shortSide);

    /**
     * The lines of the frame about to be sent: frameShortSide of the camera, kbps the rate toxav
     * reported last, nowMs a clock that only goes on.
     */
    int shortSide(int frameShortSide, qint64 kbps, qint64 nowMs);
    /** How long the encode of the frame just sent took. */
    void encoded(qint64 ms);
    /** A new call. */
    void reset();

private:
    void step(int rung);
    void forgetEncodes();

    /** The rung of the frames sent; 0 before the first frame of a call. */
    int current = 0;
    /** The highest rung the encode time allows. */
    int encodeCap = std::numeric_limits<int>::max();
    /** Since when the rate has been at the next rung's threshold and its margin; -1 while not. */
    qint64 aboveSince = -1;
    std::array<qint64, encodesMeasured> encodes{};
    int encodeCount = 0;
    int encodeNext = 0;
    qint64 encodeSum = 0;
};
