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

#include <cstdint>
#include <deque>
#include <utility>

/**
 * KHANDAQ (calls audio, 30.11.2026): how much of the other side of a call the backend keeps queued
 * in OpenAL. Before, a source started with whatever came, so that every late frame was a gap, and
 * the queue only ever grew: after a burst the call kept its latency to the end.
 *
 * The target is what the late frames of the last 8 s need: how much later than its time the latest
 * of them came (the 95th percentile of the delay of each frame over the least of them), and a frame
 * for the decoding pace of toxav, from 40 to 240 ms. A source that ran dry starts again once as
 * much as the target is held, or once it held that long; at once when what comes is later than the
 * target (the burst after a stall, which fills the queue itself). When the queue stayed more than a
 * frame over the target for 2 s, quiet frames go, one in two at most, until it is back; it never
 * holds more than 320 ms (as many as the 16 buffers of the backend).
 *
 * Chosen by playout_sim.py (calls audio, 30.11.2026) on the survey's Wi-Fi, LTE and TCP relay.
 *
 * Pure: the backend tells it the time and the queue. Not thread safe.
 */
class PlayoutBuffer
{
public:
    enum class Decision
    {
        /** The frame goes to OpenAL. */
        Queue,
        /** The frame waits: the source ran dry and starts again with the target held. */
        Hold,
        /** The frame goes: the queue has more than it needs, or is full. */
        Drop,
    };

    static constexpr int minTargetMs = 40;
    static constexpr int maxTargetMs = 240;
    static constexpr int capMs = 320;
    static constexpr int jitterWindowMs = 8000;
    static constexpr int excessWindowMs = 2000;

    /**
     * A frame of frameMs arrived at nowMs. pendingMs: what OpenAL has still to play of the source;
     * heldMs: what waits here; level: the RMS of the frame, 1 at full scale.
     */
    Decision arrive(int64_t nowMs, int frameMs, int pendingMs, int heldMs, double level);
    /** Whether what is held starts to play now (see the class). */
    bool release(int64_t nowMs, int heldMs);
    /** Whether the source waits to start. */
    bool holding() const;
    /** What the queue is to hold, in ms. */
    int targetMs() const;
    /** The source starts afresh: a call that starts, or a device that changed. */
    void reset();

private:
    bool quiet(double level, int64_t nowMs);

    /** The ms of sound of all the frames that arrived, from the first. */
    int64_t receivedMs = 0;
    /** The time of the first frame; -1 before it. */
    int64_t startMs = -1;
    /** Each frame's arrival and how late it came for its place in the sound (from the first). */
    std::deque<std::pair<int64_t, int64_t>> lateness;
    /** Each frame's arrival and the queue it found, pending and held. */
    std::deque<std::pair<int64_t, int>> depths;
    int target = minTargetMs;
    bool waiting = true;
    /** The frame that came while the source waits came later than the target: no use to wait. */
    bool late = false;
    int64_t waitingSinceMs = -1;
    int64_t lastDropMs = -1000000;
    /** The level of the quiet frames: down at once, up 1 dB a second. */
    double floor = 1;
    int64_t floorAtMs = -1;
};
