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

#include <QtGlobal>

#include <cstddef>
#include <cstdint>
#include <vector>

namespace Air {

/**
 * KHANDAQ (media speed, 30.11.2026): sound played faster with its pitch kept, so that a voice
 * stays the voice it is (WSOLA, as TDStretch of SoundTouch does it). The output is cut from the
 * input in sequences tens of milliseconds long; each sequence starts where the input looks most
 * like the end of the one before (the cross-correlation within a seek window), and the two are
 * cross-faded over a short overlap. A sequence takes as long as it did, so the pitch stays; the
 * input moves on by tempo times the output between them, so the whole goes tempo times as fast.
 * At tempo 1 the input passes untouched, sample for sample.
 *
 * The audio output of the desktop (OpenAL of calls) and its FFmpeg (no libavfilter, no atempo)
 * keep no pitch of their own, so the player of voice notes stretches the sound itself.
 */
class TimeStretch
{
public:
    /** The overlap of two sequences. */
    static constexpr double overlapMs = 8.0;

    /** The sequence for tempo, as SoundTouch sets it: 65 ms at 1.25 down to 40 ms at 2. */
    static double sequenceMs(double tempo);
    /** The seek window for tempo, as SoundTouch sets it: 17.5 ms at 1.25 down to 15 ms at 2. */
    static double seekMs(double tempo);

    /**
     * Starts over for frames of channels (1 or 2) interleaved at sampleRate, to play tempo times
     * as fast (a quarter to four times); what was inside is dropped.
     */
    void reset(int sampleRate, int channels, double tempo);

    double tempo() const;
    int channels() const;
    /** The input passes untouched: tempo 1. */
    bool passes() const;

    /** Takes count frames of the input. */
    void put(const int16_t* frames, size_t count);
    /**
     * The input has ended: what is still inside comes out, the last sequence followed by the
     * silence it took to get it out. Input put after it is ignored until reset.
     */
    void finish();

    /** The frames of the output ready to take. */
    size_t available() const;
    /** Appends up to most frames of the output to out, interleaved; how many it appended. */
    size_t take(std::vector<int16_t>* out, size_t most);

    /** The lengths in frames at the rate and tempo of the last reset. */
    int sequenceFrames() const;
    int seekFrames() const;
    int overlapFrames() const;

private:
    void process();
    /** Where in the seek window the next sequence starts, in frames from the head of the input. */
    int bestOffset(const float* input) const;
    size_t inputFrames() const;
    /** Appends one sample of the output, rounded and clipped to 16 bits. */
    void push(float value);

    int rate = 0;
    int channelCount = 1;
    double speed = 1.0;
    int sequence = 0;
    int seekWindow = 0;
    int overlap = 0;
    /** The input frames between two sequences, tempo times the output of one. */
    double nominalSkip = 0;
    /** What the whole skips so far fell short of the nominal ones, so the error never grows. */
    double skipFraction = 0;
    /** Frames of the input needed before a sequence can be cut. */
    int needed = 0;
    bool beginning = true;
    bool ended = false;
    /** The input, interleaved; the frames before inputHead are used. */
    std::vector<float> input;
    size_t inputHead = 0;
    /** The end of the last sequence, which the next one fades in over. */
    std::vector<float> tail;
    std::vector<int16_t> output;
    size_t outputHead = 0;
};

} // namespace Air
