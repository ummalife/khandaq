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

#include "airtimestretch.h"

#include <algorithm>
#include <cmath>

namespace Air {

// C++11 wants a definition once the value is bound to a reference.
constexpr double TimeStretch::overlapMs;

namespace {

/** The tempos the lengths of a sequence and of a seek window are set between, as SoundTouch has. */
constexpr double lowTempo = 0.5;
constexpr double topTempo = 2.0;
/** The sequence at those tempos, ms. */
constexpr double sequenceAtLow = 90.0;
constexpr double sequenceAtTop = 40.0;
/** The seek window at those tempos, ms. */
constexpr double seekAtLow = 20.0;
constexpr double seekAtTop = 15.0;

constexpr double slowest = 0.25;
constexpr double fastest = 4.0;

/** The value at tempo on the line through (lowTempo, atLow) and (topTempo, atTop), within them. */
double between(double tempo, double atLow, double atTop)
{
    const double slope = (atTop - atLow) / (topTempo - lowTempo);
    const double value = atLow + slope * (tempo - lowTempo);
    return qBound(qMin(atLow, atTop), value, qMax(atLow, atTop));
}

int framesOf(double ms, int rate)
{
    return qMax(1, static_cast<int>(std::lround(ms * rate / 1000.0)));
}
} // namespace

double TimeStretch::sequenceMs(double tempo)
{
    return between(tempo, sequenceAtLow, sequenceAtTop);
}

double TimeStretch::seekMs(double tempo)
{
    return between(tempo, seekAtLow, seekAtTop);
}

void TimeStretch::reset(int sampleRate, int channels, double tempo)
{
    rate = qMax(1, sampleRate);
    channelCount = channels == 2 ? 2 : 1;
    speed = std::isfinite(tempo) ? qBound(slowest, tempo, fastest) : 1.0;
    overlap = framesOf(overlapMs, rate);
    // A sequence holds its overlap at each end and something between them.
    sequence = qMax(framesOf(sequenceMs(speed), rate), 2 * overlap + 1);
    seekWindow = framesOf(seekMs(speed), rate);
    nominalSkip = speed * (sequence - overlap);
    const int wholeSkip = static_cast<int>(nominalSkip + 0.5);
    needed = qMax(wholeSkip + overlap, sequence) + seekWindow;
    skipFraction = 0;
    beginning = true;
    ended = false;
    input.clear();
    inputHead = 0;
    tail.clear();
    output.clear();
    outputHead = 0;
}

double TimeStretch::tempo() const
{
    return speed;
}

int TimeStretch::channels() const
{
    return channelCount;
}

bool TimeStretch::passes() const
{
    return speed == 1.0;
}

int TimeStretch::sequenceFrames() const
{
    return sequence;
}

int TimeStretch::seekFrames() const
{
    return seekWindow;
}

int TimeStretch::overlapFrames() const
{
    return overlap;
}

void TimeStretch::put(const int16_t* frames, size_t count)
{
    if (ended || !frames || count == 0) {
        return;
    }
    const size_t samples = count * static_cast<size_t>(channelCount);
    if (passes()) {
        output.insert(output.end(), frames, frames + samples);
        return;
    }
    input.reserve(input.size() + samples);
    for (size_t index = 0; index < samples; ++index) {
        input.push_back(static_cast<float>(frames[index]));
    }
    process();
}

void TimeStretch::finish()
{
    if (ended) {
        return;
    }
    ended = true;
    if (passes()) {
        return;
    }
    // Silence after the input lets its last frames reach a sequence; once fewer than needed are
    // left, every frame of the input has been skipped past, so it is out.
    const size_t silence = static_cast<size_t>(needed) * static_cast<size_t>(channelCount);
    input.insert(input.end(), silence, 0.0f);
    process();
    for (const float value : tail) {
        push(value);
    }
    tail.clear();
    input.clear();
    inputHead = 0;
}

size_t TimeStretch::available() const
{
    return (output.size() - outputHead) / static_cast<size_t>(channelCount);
}

size_t TimeStretch::take(std::vector<int16_t>* out, size_t most)
{
    const size_t frames = qMin(most, available());
    if (frames == 0 || !out) {
        return 0;
    }
    const size_t samples = frames * static_cast<size_t>(channelCount);
    const auto from = output.begin() + static_cast<std::ptrdiff_t>(outputHead);
    out->insert(out->end(), from, from + static_cast<std::ptrdiff_t>(samples));
    outputHead += samples;
    if (outputHead == output.size()) {
        output.clear();
        outputHead = 0;
    } else if (outputHead > (1u << 16)) {
        output.erase(output.begin(), output.begin() + static_cast<std::ptrdiff_t>(outputHead));
        outputHead = 0;
    }
    return frames;
}

size_t TimeStretch::inputFrames() const
{
    return input.size() / static_cast<size_t>(channelCount) - inputHead;
}

void TimeStretch::push(float value)
{
    const long rounded = std::lround(value);
    output.push_back(static_cast<int16_t>(qBound(-32768L, rounded, 32767L)));
}

int TimeStretch::bestOffset(const float* head) const
{
    // The normalised cross-correlation of the end of the last sequence with the input at each
    // offset, a little in favour of the middle of the window, as SoundTouch weighs it.
    const int width = overlap * channelCount;
    double best = -1e30;
    int bestAt = 0;
    for (int offset = 0; offset < seekWindow; ++offset) {
        const float* const at = head + offset * channelCount;
        double correlation = 0;
        double energy = 0;
        for (int index = 0; index < width; ++index) {
            const double sample = static_cast<double>(at[index]);
            correlation += static_cast<double>(tail[static_cast<size_t>(index)]) * sample;
            energy += sample * sample;
        }
        double score = correlation / std::sqrt(energy < 1e-9 ? 1.0 : energy);
        const double fromMiddle = static_cast<double>(2 * offset - seekWindow) / seekWindow;
        score = (score + 0.1) * (1.0 - 0.25 * fromMiddle * fromMiddle);
        if (score > best) {
            best = score;
            bestAt = offset;
        }
    }
    return bestAt;
}

void TimeStretch::process()
{
    const size_t ch = static_cast<size_t>(channelCount);
    while (inputFrames() >= static_cast<size_t>(needed)) {
        const float* const head = input.data() + inputHead * ch;
        int offset = 0;
        if (beginning) {
            // Nothing to fade in over: the first sequence starts as it is.
            beginning = false;
            for (size_t index = 0; index < static_cast<size_t>(overlap) * ch; ++index) {
                push(head[index]);
            }
        } else {
            offset = bestOffset(head);
            const float* const at = head + static_cast<size_t>(offset) * ch;
            for (int frame = 0; frame < overlap; ++frame) {
                const float rising = static_cast<float>(frame) / static_cast<float>(overlap);
                for (size_t channel = 0; channel < ch; ++channel) {
                    const size_t index = static_cast<size_t>(frame) * ch + channel;
                    push(tail[index] * (1.0f - rising) + at[index] * rising);
                }
            }
        }
        // The middle of the sequence as it is, and its end kept for the next one to fade in over.
        const float* const middle = head + static_cast<size_t>(offset + overlap) * ch;
        const size_t middleSamples = static_cast<size_t>(sequence - 2 * overlap) * ch;
        for (size_t index = 0; index < middleSamples; ++index) {
            push(middle[index]);
        }
        const float* const end = middle + middleSamples;
        tail.assign(end, end + static_cast<size_t>(overlap) * ch);

        skipFraction += nominalSkip;
        const int skip = static_cast<int>(skipFraction);
        skipFraction -= skip;
        inputHead += static_cast<size_t>(skip);
    }
    // What was skipped past goes, now and then rather than at every sequence.
    if (inputHead > static_cast<size_t>(rate)) {
        input.erase(input.begin(), input.begin() + static_cast<std::ptrdiff_t>(inputHead * ch));
        inputHead = 0;
    }
}

} // namespace Air
