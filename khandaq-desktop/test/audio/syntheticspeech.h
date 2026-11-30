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

// KHANDAQ (calls audio, 30.11.2026): the synthetic speech and room of the tests of the sound of
// calls (echocanceller_test, openal_test), at 48 kHz.

#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <utility>
#include <vector>

namespace SyntheticSpeech {

const int rate = 48000;
const double pi = 3.14159265358979323846;

/** A linear congruential generator, so that every run hears the same sounds. */
class Random
{
public:
    explicit Random(uint32_t seed)
        : state{seed}
    {
    }
    /** Uniform in [-1, 1). */
    double next()
    {
        state = state * 1664525u + 1013904223u;
        return static_cast<double>(state >> 8) / 8388608.0 - 1.0;
    }
    /** Uniform in [0, 1). */
    double unit()
    {
        return (next() + 1) / 2;
    }

private:
    uint32_t state;
};

class Resonator
{
public:
    double run(double x, double freq, double bandwidth)
    {
        const double r = std::exp(-pi * bandwidth / rate);
        const double a1 = 2 * r * std::cos(2 * pi * freq / rate);
        const double a2 = -r * r;
        const double gain = (1 - r) * std::sqrt(1 - 2 * r * std::cos(4 * pi * freq / rate) + r * r);
        const double y = gain * x + a1 * y1 + a2 * y2;
        y2 = y1;
        y1 = y;
        return y;
    }

private:
    double y1 = 0;
    double y2 = 0;
};

/**
 * Speech of formants: voiced syllables on a pitch of 100 to 180 Hz, fricatives and pauses, of 80 to
 * 280 ms each, at about rms while it sounds.
 */
inline std::vector<double> speech(int samples, uint32_t seed, double rms)
{
    Random random(seed);
    std::vector<double> out(static_cast<size_t>(samples), 0.0);
    Resonator f1;
    Resonator f2;
    Resonator f3;
    double phase = 0;
    int i = 0;
    while (i < samples) {
        const double kind = random.unit();
        const int length = static_cast<int>((0.08 + 0.2 * random.unit()) * rate);
        const double pitch = 100 + 80 * random.unit();
        const double first = 350 + 400 * random.unit();
        const double second = 900 + 1300 * random.unit();
        const double hiss = 4500 + 2000 * random.unit();
        for (int k = 0; k < length && i < samples; ++k, ++i) {
            const double envelope = std::sin(pi * k / length);
            double value = 0;
            if (kind < 0.6) {
                double pulse = 0.02 * random.next();
                phase += pitch * (1 + 0.1 * std::sin(2 * pi * k / length)) / rate;
                if (phase >= 1) {
                    phase -= 1;
                    pulse += 1;
                }
                value = f1.run(pulse, first, 90) + 0.6 * f2.run(pulse, second, 120)
                        + 0.3 * f3.run(pulse, 2700, 160);
            } else if (kind < 0.8) {
                value = 0.15 * f3.run(random.next(), hiss, 2500);
            }
            out[static_cast<size_t>(i)] = envelope * value;
        }
    }
    double sum = 0;
    int sounding = 0;
    for (const double value : out) {
        if (value != 0) {
            sum += value * value;
            ++sounding;
        }
    }
    const double scale = rms / std::sqrt(sum / std::max(1, sounding));
    for (double& value : out) {
        value *= scale;
    }
    return out;
}

/**
 * The way from the speakers to the microphone: a direct path delayMs after the sound, then 600
 * reflections over 250 ms that die away by 60 dB in that time, the whole at gain.
 */
inline std::vector<std::pair<int, double>> roomTaps(int delayMs, double gain)
{
    Random random(5);
    const int delay = delayMs * rate / 1000;
    const int reverb = rate / 4;
    std::vector<std::pair<int, double>> taps;
    taps.push_back(std::make_pair(delay, 1.0));
    double energy = 1;
    for (int i = 0; i < 600; ++i) {
        const int at = static_cast<int>(random.unit() * reverb) + 1;
        const double tap = 0.6 * random.next() * std::exp(-6.9 * at / reverb);
        taps.push_back(std::make_pair(delay + at, tap));
        energy += tap * tap;
    }
    for (auto& tap : taps) {
        tap.second *= gain / std::sqrt(energy);
    }
    return taps;
}

inline std::vector<double> roomEcho(const std::vector<double>& played, int delayMs, double gain)
{
    std::vector<double> echo(played.size(), 0.0);
    for (const auto& tap : roomTaps(delayMs, gain)) {
        for (size_t i = static_cast<size_t>(tap.first); i < played.size(); ++i) {
            echo[i] += tap.second * played[i - static_cast<size_t>(tap.first)];
        }
    }
    return echo;
}

inline int16_t pcm(double value)
{
    return static_cast<int16_t>(std::max(-32768.0, std::min(32767.0, std::round(value))));
}

inline std::vector<int16_t> pcm(const std::vector<double>& values, int from, int count)
{
    std::vector<int16_t> out(static_cast<size_t>(count));
    for (int i = 0; i < count; ++i) {
        const int at = from + i;
        out[static_cast<size_t>(i)] = at >= 0 && at < static_cast<int>(values.size())
                                          ? pcm(values[static_cast<size_t>(at)])
                                          : 0;
    }
    return out;
}

inline double power(const std::vector<double>& values, int from, int to)
{
    double sum = 0;
    for (int i = from; i < to; ++i) {
        sum += values[static_cast<size_t>(i)] * values[static_cast<size_t>(i)];
    }
    return sum / std::max(1, to - from);
}

inline double decibels(double ratio)
{
    return 10 * std::log10(ratio);
}

} // namespace SyntheticSpeech
