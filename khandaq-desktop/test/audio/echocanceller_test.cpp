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

// KHANDAQ (parity 28.11.2026, calls #240): the echo canceller of calls on synthetic speech. The far
// end plays into a room (a direct path and a decaying tail of reflections), what comes back is in
// the microphone with the near end and some noise, and what the canceller makes of it is measured:
// how much of the echo goes, and how much of the near end stays.

#include "audio/src/backend/echocanceller.h"

#include <speex/speex_resampler.h>

#include <QElapsedTimer>
#include <QtTest/QtTest>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <deque>
#include <functional>
#include <vector>

namespace {
const int rate = 48000;
/** The frame of the capture, as the backend's: 20 ms. */
const int frame = 960;
const int tailMs = 400;
const double pi = 3.14159265358979323846;

/** A linear congruential generator, so that every run hears the same sounds. */
class Random
{
public:
    explicit Random(uint32_t seed)
        : state{seed}
    {}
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
std::vector<double> speech(int samples, uint32_t seed, double rms)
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
std::vector<double> roomEcho(const std::vector<double>& played, int delayMs, double gain)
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
    std::vector<double> echo(played.size(), 0.0);
    const double scale = gain / std::sqrt(energy);
    for (const auto& tap : taps) {
        const double weight = scale * tap.second;
        for (size_t i = static_cast<size_t>(tap.first); i < played.size(); ++i) {
            echo[i] += weight * played[i - static_cast<size_t>(tap.first)];
        }
    }
    return echo;
}

int16_t pcm(double value)
{
    return static_cast<int16_t>(std::max(-32768.0, std::min(32767.0, std::round(value))));
}

std::vector<int16_t> pcm(const std::vector<double>& values, int from, int count)
{
    std::vector<int16_t> out(static_cast<size_t>(count));
    for (int i = 0; i < count; ++i) {
        const int at = from + i;
        out[static_cast<size_t>(i)] =
            at >= 0 && at < static_cast<int>(values.size()) ? pcm(values[static_cast<size_t>(at)]) : 0;
    }
    return out;
}

double power(const std::vector<double>& values, int from, int to)
{
    double sum = 0;
    for (int i = from; i < to; ++i) {
        sum += values[static_cast<size_t>(i)] * values[static_cast<size_t>(i)];
    }
    return sum / std::max(1, to - from);
}

double decibels(double ratio)
{
    return 10 * std::log10(ratio);
}

double correlation(const std::vector<double>& a, const std::vector<double>& b, int from, int to)
{
    double ab = 0;
    double aa = 0;
    double bb = 0;
    for (int i = from; i < to; ++i) {
        const double x = a[static_cast<size_t>(i)];
        const double y = b[static_cast<size_t>(i)];
        ab += x * y;
        aa += x * x;
        bb += y * y;
    }
    return ab / std::sqrt(aa * bb + 1e-12);
}

/** The microphone: the echo, the near end and a noise at about -64 dBFS. */
std::vector<double> microphone(const std::vector<double>& echo, const std::vector<double>& near)
{
    Random random(3);
    std::vector<double> mic(echo.size());
    for (size_t i = 0; i < mic.size(); ++i) {
        mic[i] = echo[i] + near[i] + 20 * 1.732 * random.next();
    }
    return mic;
}

/**
 * What the canceller makes of the microphone, frame by frame, the first of channels, a frame earlier
 * so that it stands where the microphone does. Before each frame, play(index) gives it what plays.
 * Every channel hears the same; aStereoMicrophoneIsMixedDown has them differ.
 */
std::vector<double> cancel(EchoCanceller& canceller, const std::vector<double>& mic,
                           unsigned channels, const std::function<void(int)>& play)
{
    const int frames = static_cast<int>(mic.size()) / frame;
    std::vector<double> out(mic.size(), 0.0);
    std::vector<int16_t> buffer(static_cast<size_t>(frame) * channels);
    for (int index = 0; index < frames; ++index) {
        play(index);
        for (int i = 0; i < frame; ++i) {
            const int16_t value = pcm(mic[static_cast<size_t>(index * frame + i)]);
            for (unsigned c = 0; c < channels; ++c) {
                buffer[static_cast<size_t>(i) * channels + c] = value;
            }
        }
        canceller.capture(buffer.data(), channels);
        for (int i = 0; i < frame; ++i) {
            const size_t first = static_cast<size_t>(i) * channels;
            const int at = index * frame + i - frame;
            if (at >= 0) {
                out[static_cast<size_t>(at)] = buffer[first];
            }
        }
    }
    return out;
}

/** The far end in 20 ms buffers of a 48 kHz source, each played delay samples after it is given. */
std::function<void(int)> buffers(EchoCanceller& canceller, const std::vector<double>& far,
                                 int64_t delay)
{
    return [&canceller, &far, delay](int index) {
        const std::vector<int16_t> buffer = pcm(far, index * frame, frame);
        canceller.playback(1, buffer.data(), frame, 1, rate, delay);
    };
}

QString measured(double value)
{
    return QString::number(value, 'f', 2);
}
} // namespace

class TestEchoCanceller : public QObject
{
    Q_OBJECT
private slots:
    void theEchoGoesAndTheNearEndStays();
    void aBufferQueuedAheadGoesWhereItPlays();
    void aSourceAtAnotherRateIsResampled();
    void aGapInThePlaybackIsFollowed();
    void aCoarseReadingOfTheQueueMovesNothing();
    void theSoundQueuedMovesWhenItPlaysEarlier();
    void theSoundQueuedMovesWhenItPlaysLater();
    void theQueueSaysWhenABufferPlays();
    void aSkipReadFromTheQueueIsFollowed();
    void aStereoMicrophoneIsMixedDown();
};

void TestEchoCanceller::theEchoGoesAndTheNearEndStays()
{
    // 0-10 s the far end alone, 10-13 s the near end alone, 13-18 s both, 18-20 s the far end.
    const int samples = 20 * rate;
    std::vector<double> far = speech(samples, 11, 4000);
    std::vector<double> near = speech(samples, 77, 3000);
    for (int i = 0; i < samples; ++i) {
        if (i >= 10 * rate && i < 13 * rate) {
            far[static_cast<size_t>(i)] = 0;
        }
        if (i < 10 * rate || i >= 18 * rate) {
            near[static_cast<size_t>(i)] = 0;
        }
    }
    const std::vector<double> mic = microphone(roomEcho(far, 60, 0.5), near);

    EchoCanceller canceller(rate, frame, tailMs);
    QVERIFY(canceller.isValid());
    QElapsedTimer timer;
    timer.start();
    const std::vector<double> out = cancel(canceller, mic, 2, buffers(canceller, far, 0));
    qInfo("%d frames in %lld ms", samples / frame, static_cast<long long>(timer.elapsed()));

    // After six seconds of the far end the echo is down by more than 25 dB (about 36).
    const double echoDown = decibels(power(mic, 6 * rate, 10 * rate) / power(out, 6 * rate, 10 * rate));
    qInfo("echo down %s dB, in the first 2 s %s dB", qPrintable(measured(echoDown)),
          qPrintable(measured(decibels(power(mic, 0, 2 * rate) / power(out, 0, 2 * rate)))));
    QVERIFY2(echoDown > 25, qPrintable(measured(echoDown)));

    // The near end alone comes out as it went in.
    const int alone = 10 * rate + rate / 2;
    const double nearGain = decibels(power(out, alone, 13 * rate) / power(mic, alone, 13 * rate));
    const double nearAlike = correlation(out, near, alone, 13 * rate);
    qInfo("near end alone: %s dB, correlation %s", qPrintable(measured(nearGain)),
          qPrintable(QString::number(nearAlike, 'f', 4)));
    QVERIFY2(std::fabs(nearGain) < 1, qPrintable(measured(nearGain)));
    QVERIFY2(nearAlike > 0.95, qPrintable(QString::number(nearAlike, 'f', 4)));

    // Both talking: what comes out is the near end, more than what went in.
    const double talkIn = correlation(mic, near, 14 * rate, 18 * rate);
    const double talkOut = correlation(out, near, 14 * rate, 18 * rate);
    qInfo("both talking: correlation with the near end %s in, %s out",
          qPrintable(QString::number(talkIn, 'f', 4)), qPrintable(QString::number(talkOut, 'f', 4)));
    QVERIFY2(talkOut > 0.9, qPrintable(QString::number(talkOut, 'f', 4)));
    QVERIFY(talkOut > talkIn + 0.05);
}

void TestEchoCanceller::aBufferQueuedAheadGoesWhereItPlays()
{
    // Each buffer plays 500 ms after it is given: its echo comes 560 ms after it, past the tail of
    // the filter, unless its sound stands where it plays.
    const int samples = 10 * rate;
    const std::vector<double> far = speech(samples, 21, 4000);
    const int64_t queued = rate / 2;
    std::vector<double> played(far.size(), 0.0);
    std::copy(far.begin(), far.end() - queued, played.begin() + queued);
    const std::vector<double> mic = microphone(roomEcho(played, 60, 0.5), std::vector<double>(far.size(), 0.0));

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(canceller, mic, 2, buffers(canceller, far, queued));
    const double echoDown = decibels(power(mic, 6 * rate, 9 * rate) / power(out, 6 * rate, 9 * rate));
    qInfo("echo down %s dB", qPrintable(measured(echoDown)));
    QVERIFY2(echoDown > 25, qPrintable(measured(echoDown)));
}

void TestEchoCanceller::aSourceAtAnotherRateIsResampled()
{
    // A 24 kHz source: the device plays it resampled to 48 kHz (here by SpeexDSP at its best, the
    // canceller resamples at the quality of calls), and its echo comes back at 48 kHz.
    const int samples = 10 * rate;
    const int sourceRate = rate / 2;
    const int sourceFrame = frame / 2;
    const std::vector<int16_t> speech48 = pcm(speech(samples, 31, 4000), 0, samples);
    int error = 0;
    SpeexResamplerState* down = speex_resampler_init(1, rate, sourceRate, 10, &error);
    SpeexResamplerState* up = speex_resampler_init(1, sourceRate, rate, 10, &error);
    if (!down || !up) {
        QFAIL("no resampler");
    }
    std::vector<int16_t> far(static_cast<size_t>(samples / 2) + 64);
    spx_uint32_t taken = static_cast<spx_uint32_t>(samples);
    spx_uint32_t given = static_cast<spx_uint32_t>(far.size());
    speex_resampler_process_int(down, 0, speech48.data(), &taken, far.data(), &given);
    far.resize(given);
    std::vector<int16_t> played16(static_cast<size_t>(samples) + 64);
    taken = static_cast<spx_uint32_t>(far.size());
    given = static_cast<spx_uint32_t>(played16.size());
    speex_resampler_process_int(up, 0, far.data(), &taken, played16.data(), &given);
    speex_resampler_destroy(down);
    speex_resampler_destroy(up);
    std::vector<double> played(static_cast<size_t>(samples), 0.0);
    for (size_t i = 0; i < played.size() && i < given; ++i) {
        played[i] = played16[i];
    }
    const std::vector<double> mic = microphone(roomEcho(played, 60, 0.5), std::vector<double>(played.size(), 0.0));

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(
        canceller, mic, 1,
        [&canceller, &far](int index) {
            std::vector<int16_t> buffer(static_cast<size_t>(sourceFrame), 0);
            for (int i = 0; i < sourceFrame; ++i) {
                const size_t at = static_cast<size_t>(index * sourceFrame + i);
                buffer[static_cast<size_t>(i)] = at < far.size() ? far[at] : 0;
            }
            canceller.playback(7, buffer.data(), sourceFrame, 1, sourceRate, 0);
        });
    const double echoDown = decibels(power(mic, 6 * rate, 9 * rate) / power(out, 6 * rate, 9 * rate));
    qInfo("echo down %s dB", qPrintable(measured(echoDown)));
    QVERIFY2(echoDown > 20, qPrintable(measured(echoDown)));
}

void TestEchoCanceller::aGapInThePlaybackIsFollowed()
{
    // The source plays for 6 s, gives nothing for 500 ms (its queue runs dry and the speakers are
    // silent), then plays on. Had its sound gone on from where it stopped, it would stand 500 ms
    // before it plays, past the tail of the filter.
    const int samples = 10 * rate;
    const int gapFrom = 6 * rate / frame;
    const int gapFrames = rate / 2 / frame;
    const std::vector<double> far = speech(samples, 41, 4000);
    std::vector<double> played(far.size(), 0.0);
    for (int index = 0; index * frame < samples; ++index) {
        if (index >= gapFrom && index < gapFrom + gapFrames) {
            continue;
        }
        const int source = index < gapFrom ? index : index - gapFrames;
        for (int i = 0; i < frame; ++i) {
            played[static_cast<size_t>(index * frame + i)] = far[static_cast<size_t>(source * frame + i)];
        }
    }
    const std::vector<double> mic = microphone(roomEcho(played, 60, 0.5), std::vector<double>(far.size(), 0.0));

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(
        canceller, mic, 2,
        [&canceller, &far](int index) {
            if (index >= gapFrom && index < gapFrom + gapFrames) {
                return;
            }
            const int source = index < gapFrom ? index : index - gapFrames;
            const std::vector<int16_t> buffer = pcm(far, source * frame, frame);
            canceller.playback(1, buffer.data(), frame, 1, rate, 0);
        });
    const int after = (gapFrom + gapFrames) * frame;
    const double before = decibels(power(mic, after - 2 * rate, after - rate) / power(out, after - 2 * rate, after - rate));
    const double echoDown = decibels(power(mic, after, after + 3 * rate / 2) / power(out, after, after + 3 * rate / 2));
    qInfo("echo down %s dB before the gap, %s dB in the 1.5 s after it", qPrintable(measured(before)),
          qPrintable(measured(echoDown)));
    QVERIFY2(echoDown > 20, qPrintable(measured(echoDown)));
}

void TestEchoCanceller::aCoarseReadingOfTheQueueMovesNothing()
{
    // Each buffer plays 100 ms after it is given, but the queue is read to 25 ms either way, as the
    // devices give their positions: the sound goes on where the last buffer ended all the same.
    const int samples = 10 * rate;
    const std::vector<double> far = speech(samples, 51, 4000);
    const int64_t queued = rate / 10;
    std::vector<double> played(far.size(), 0.0);
    std::copy(far.begin(), far.end() - queued, played.begin() + queued);
    const std::vector<double> mic = microphone(roomEcho(played, 60, 0.5), std::vector<double>(far.size(), 0.0));

    EchoCanceller canceller(rate, frame, tailMs);
    Random jitter(9);
    const int64_t coarse = rate / 40;
    const std::vector<double> out = cancel(
        canceller, mic, 2,
        [&canceller, &far, &jitter](int index) {
            const std::vector<int16_t> buffer = pcm(far, index * frame, frame);
            const int64_t read = queued + static_cast<int64_t>(jitter.next() * static_cast<double>(coarse));
            canceller.playback(1, buffer.data(), frame, 1, rate, read);
        });
    const double echoDown = decibels(power(mic, 6 * rate, 9 * rate) / power(out, 6 * rate, 9 * rate));
    qInfo("echo down %s dB", qPrintable(measured(echoDown)));
    QVERIFY2(echoDown > 25, qPrintable(measured(echoDown)));
}

void TestEchoCanceller::theSoundQueuedMovesWhenItPlaysEarlier()
{
    // KHANDAQ (review of #240, 29.11.2026): each buffer plays 300 ms after it is given, until at 6 s
    // the device goes on 100 ms further into what it holds, as one whose clock ran ahead of the
    // capture's has gone by then: its queue reads 200 ms from there. What the source had queued
    // plays 100 ms earlier than its sound stood, past the 60 ms the sound goes on by: the sound moves
    // there with it. Had it gone, the echo of the 200 ms the device still held would come through.
    const int samples = 10 * rate;
    const std::vector<double> far = speech(samples, 61, 4000);
    const int64_t queued = 3 * rate / 10;
    const int64_t early = rate / 10;
    const int from = 6 * rate / frame;
    std::vector<double> played(far.size(), 0.0);
    for (int i = 0; i < samples; ++i) {
        const int64_t at = i - queued + (i < from * frame ? 0 : early);
        if (at >= 0 && at < samples) {
            played[static_cast<size_t>(i)] = far[static_cast<size_t>(at)];
        }
    }
    const std::vector<double> mic = microphone(roomEcho(played, 60, 0.5), std::vector<double>(far.size(), 0.0));

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(
        canceller, mic, 2,
        [&canceller, &far](int index) {
            const std::vector<int16_t> buffer = pcm(far, index * frame, frame);
            canceller.playback(1, buffer.data(), frame, 1, rate, index < from ? queued : queued - early);
        });
    const int at = from * frame;
    const double before = decibels(power(mic, at - 2 * rate, at) / power(out, at - 2 * rate, at));
    const double held = decibels(power(mic, at, at + rate / 5) / power(out, at, at + rate / 5));
    const double after = decibels(power(mic, at, at + rate) / power(out, at, at + rate));
    qInfo("echo down %s dB before, %s dB while the 200 ms held play, %s dB in the second after",
          qPrintable(measured(before)), qPrintable(measured(held)), qPrintable(measured(after)));
    QVERIFY2(held > 15, qPrintable(measured(held)));
    QVERIFY2(after > 20, qPrintable(measured(after)));
}

void TestEchoCanceller::theSoundQueuedMovesWhenItPlaysLater()
{
    // KHANDAQ (review of #240, 29.11.2026): each buffer plays 300 ms after it is given, until at 6 s
    // the device stops for 100 ms and then plays on what it holds, as one whose clock fell behind the
    // capture's: its queue reads 400 ms from there. What the source had queued plays 100 ms later
    // than its sound stood, and the sound moves there with it. Had it gone, the echo of the 300 ms
    // the device held would come through; had it stayed, the filter would have to learn the room
    // again, 100 ms longer, while they play.
    const int samples = 10 * rate;
    const std::vector<double> far = speech(samples, 71, 4000);
    const int64_t queued = 3 * rate / 10;
    const int64_t late = rate / 10;
    const int from = 6 * rate / frame;
    std::vector<double> played(far.size(), 0.0);
    for (int i = 0; i < samples; ++i) {
        if (i >= from * frame && i < from * frame + late) {
            continue;
        }
        const int64_t at = i - queued - (i < from * frame ? 0 : late);
        if (at >= 0 && at < samples) {
            played[static_cast<size_t>(i)] = far[static_cast<size_t>(at)];
        }
    }
    const std::vector<double> mic = microphone(roomEcho(played, 60, 0.5), std::vector<double>(far.size(), 0.0));

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(
        canceller, mic, 2,
        [&canceller, &far](int index) {
            const std::vector<int16_t> buffer = pcm(far, index * frame, frame);
            canceller.playback(1, buffer.data(), frame, 1, rate, index < from ? queued : queued + late);
        });
    const int at = from * frame + late;
    const double before = decibels(power(mic, at - 2 * rate, at - late) / power(out, at - 2 * rate, at - late));
    const double held = decibels(power(mic, at, at + rate * 3 / 10) / power(out, at, at + rate * 3 / 10));
    const double after = decibels(power(mic, at, at + rate) / power(out, at, at + rate));
    qInfo("echo down %s dB before, %s dB while the 300 ms held play, %s dB in the second after",
          qPrintable(measured(before)), qPrintable(measured(held)), qPrintable(measured(after)));
    QVERIFY2(held > 15, qPrintable(measured(held)));
    QVERIFY2(after > 20, qPrintable(measured(after)));
}

void TestEchoCanceller::theQueueSaysWhenABufferPlays()
{
    // KHANDAQ (review of #240, 29.11.2026): when a buffer that an OpenAL source queues plays, from
    // its queue as the backend reads it (EchoCanceller::queueDelay), in buffers of 20 ms.
    std::deque<int> queued{frame, frame, frame};
    // Three that did not play: it plays after them.
    QCOMPARE(EchoCanceller::queueDelay(queued, 3, 0, 0, 0, rate, rate), int64_t{3 * frame});
    // One of them played, and OpenAL gives it back: two to go.
    QCOMPARE(EchoCanceller::queueDelay(queued, 3, 1, 0, 0, rate, rate), int64_t{2 * frame});
    QCOMPARE(queued.size(), size_t{2});
    // A quarter of the first played.
    QCOMPARE(EchoCanceller::queueDelay(queued, 2, 0, frame / 4, 0, rate, rate),
             int64_t{2 * frame - frame / 4});
    // The capture holds 300 samples from where its next frame starts: the microphone hears the
    // buffer that much later.
    QCOMPARE(EchoCanceller::queueDelay(queued, 2, 0, frame / 4, 300, rate, rate),
             int64_t{2 * frame - frame / 4 + 300});
    // A source at 24 kHz: a frame of it is two of the capture.
    std::deque<int> slow{frame / 2, frame / 2};
    QCOMPARE(EchoCanceller::queueDelay(slow, 2, 0, frame / 8, 0, rate / 2, rate),
             int64_t{2 * frame - frame / 4});
    // The 16 buffers the backend lets a source queue, two of them played: the 14 newest stay.
    std::deque<int> full;
    int64_t newest = 0;
    for (int i = 1; i <= 16; ++i) {
        full.push_back(i);
        newest += i > 2 ? i : 0;
    }
    QCOMPARE(EchoCanceller::queueDelay(full, 16, 2, 0, 0, rate, rate), newest);
    QCOMPARE(full.size(), size_t{14});
    QCOMPARE(full.front(), 3);
    // The queue ran dry: all of it played, and the buffer plays at once.
    QCOMPARE(EchoCanceller::queueDelay(queued, 2, 2, 0, 300, rate, rate), int64_t{300});
    QVERIFY(queued.empty());
    // OpenAL holds none of what was counted: the source stopped and its buffers were taken back.
    std::deque<int> stopped{frame, frame};
    QCOMPARE(EchoCanceller::queueDelay(stopped, 0, 0, 0, 0, rate, rate), int64_t{0});
    QVERIFY(stopped.empty());
    // A buffer OpenAL holds that the count missed (it went with an error pending): the count is
    // short by it until it plays, and right from then on.
    std::deque<int> missed{frame, frame};
    QCOMPARE(EchoCanceller::queueDelay(missed, 3, 0, 0, 0, rate, rate), int64_t{2 * frame});
    QCOMPARE(EchoCanceller::queueDelay(missed, 3, 1, 0, 0, rate, rate), int64_t{2 * frame});
    QCOMPARE(missed.size(), size_t{2});
}

void TestEchoCanceller::aSkipReadFromTheQueueIsFollowed()
{
    // KHANDAQ (review of #240, 29.11.2026): the far end through an OpenAL source as the backend
    // feeds it, read from its queue as playAudioBuffer reads it (queueDelay). The source gets 15
    // buffers of 20 ms 300 samples into the first captured frame and plays them at once, then one
    // more 700 samples into each frame, when the capture holds 700 samples of it: it holds 15 of
    // them then, one short of the 16 the backend lets it have, and none is dropped. At 6 s the
    // device skips 100 ms of what it holds, and the next reading of the queue shows it: what the
    // device held plays 100 ms earlier than its sound stood, and its echo has to go all the same.
    const int samples = 9 * rate;
    const int firstAt = 300;
    const int nextAt = 700;
    const int skipAt = 6 * rate;
    const int skip = rate / 10;
    const size_t limit = 16;
    const std::vector<double> far = speech(samples + 16 * frame, 197, 4000);

    // What playAudioBuffer reads before it queues a buffer.
    struct Reading
    {
        int index;
        int buffer;
        int held;
        int processed;
        int offset;
        int heard;
    };
    std::vector<Reading> readings;
    std::deque<int> device;
    int donePlaying = 0;
    int playedOfFirst = 0;
    bool started = false;
    int given = 0;
    int dropped = 0;
    int mostProcessed = 0;
    std::vector<double> played(static_cast<size_t>(samples), 0.0);
    for (int s = 0; s < samples; ++s) {
        const int heard = s % frame;
        const int index = s / frame;
        if (heard == (index == 0 ? firstAt : nextAt)) {
            for (int n = index == 0 ? 15 : 1; n > 0; --n, ++given) {
                if (donePlaying == 0 && device.size() >= limit) {
                    ++dropped;
                    continue;
                }
                const bool playing = static_cast<size_t>(donePlaying) < device.size();
                readings.push_back(Reading{index, given, static_cast<int>(device.size()), donePlaying,
                                           playing ? playedOfFirst : 0, heard});
                mostProcessed = std::max(mostProcessed, donePlaying);
                device.erase(device.begin(), device.begin() + donePlaying);
                donePlaying = 0;
                device.push_back(given);
                started = true;
            }
        }
        if (s == skipAt) {
            for (int n = 0; n < skip && static_cast<size_t>(donePlaying) < device.size(); ++n) {
                if (++playedOfFirst == frame) {
                    playedOfFirst = 0;
                    ++donePlaying;
                }
            }
        }
        if (!started || static_cast<size_t>(donePlaying) >= device.size()) {
            continue;
        }
        const int buffer = device[static_cast<size_t>(donePlaying)];
        played[static_cast<size_t>(s)] = far[static_cast<size_t>(buffer * frame + playedOfFirst)];
        if (++playedOfFirst == frame) {
            playedOfFirst = 0;
            ++donePlaying;
        }
    }
    const std::vector<double> mic =
        microphone(roomEcho(played, 60, 0.5), std::vector<double>(played.size(), 0.0));

    EchoCanceller canceller(rate, frame, tailMs);
    std::deque<int> queued;
    size_t next = 0;
    const std::vector<double> out =
        cancel(canceller, mic, 2, [&canceller, &far, &readings, &queued, &next](int index) {
            for (; next < readings.size() && readings[next].index == index; ++next) {
                const Reading& reading = readings[next];
                const int64_t delay =
                    EchoCanceller::queueDelay(queued, reading.held, reading.processed,
                                              reading.offset, reading.heard, rate, rate);
                const std::vector<int16_t> buffer = pcm(far, reading.buffer * frame, frame);
                canceller.playback(1, buffer.data(), frame, 1, rate, delay);
                queued.push_back(frame);
            }
        });
    // What the device held after it went on, while it plays.
    const int from = skipAt + rate / 50;
    const int to = skipAt + rate * 9 / 50;
    const double before = decibels(power(mic, skipAt - 2 * rate, skipAt) / power(out, skipAt - 2 * rate, skipAt));
    const double held = decibels(power(mic, from, to) / power(out, from, to));
    const double after = decibels(power(mic, skipAt + rate / 2, skipAt + 3 * rate / 2)
                                  / power(out, skipAt + rate / 2, skipAt + 3 * rate / 2));
    qInfo("%d buffers dropped, at most %d played between two readings; echo down %s dB before, %s dB "
          "while what the device held plays, %s dB later",
          dropped, mostProcessed, qPrintable(measured(before)), qPrintable(measured(held)),
          qPrintable(measured(after)));
    QCOMPARE(dropped, 0);
    QVERIFY2(mostProcessed > 5, qPrintable(QString::number(mostProcessed)));
    QVERIFY2(held > 15, qPrintable(measured(held)));
    QVERIFY2(after > 20, qPrintable(measured(after)));
}

void TestEchoCanceller::aStereoMicrophoneIsMixedDown()
{
    // KHANDAQ (review of #240, 29.11.2026): the two channels of a stereo microphone hear the room
    // each in their own way. The canceller takes the echo out of their mix, as out of a mono
    // microphone that heard the mix, and gives out the same on both.
    const int samples = 8 * rate;
    const std::vector<double> far = speech(samples, 81, 4000);
    const std::vector<double> silence(far.size(), 0.0);
    const std::vector<double> left = microphone(roomEcho(far, 60, 0.5), silence);
    const std::vector<double> right = microphone(roomEcho(far, 75, 0.3), silence);

    EchoCanceller stereo(rate, frame, tailMs);
    EchoCanceller mono(rate, frame, tailMs);
    std::vector<int16_t> both(static_cast<size_t>(frame) * 2);
    std::vector<int16_t> mixed(static_cast<size_t>(frame));
    std::vector<double> mixedIn(far.size(), 0.0);
    std::vector<double> out(far.size(), 0.0);
    int differ = 0;
    bool alike = true;
    bool asMono = true;
    for (int index = 0; index < samples / frame; ++index) {
        const std::vector<int16_t> buffer = pcm(far, index * frame, frame);
        stereo.playback(1, buffer.data(), frame, 1, rate, 0);
        mono.playback(1, buffer.data(), frame, 1, rate, 0);
        for (int i = 0; i < frame; ++i) {
            const size_t at = static_cast<size_t>(index * frame + i);
            const int16_t l = pcm(left[at]);
            const int16_t r = pcm(right[at]);
            differ += l != r ? 1 : 0;
            both[2 * static_cast<size_t>(i)] = l;
            both[2 * static_cast<size_t>(i) + 1] = r;
            // Their mean, rounded toward zero, as the canceller mixes them.
            mixed[static_cast<size_t>(i)] = static_cast<int16_t>((static_cast<int32_t>(l) + r) / 2);
            mixedIn[at] = mixed[static_cast<size_t>(i)];
        }
        stereo.capture(both.data(), 2);
        mono.capture(mixed.data(), 1);
        for (int i = 0; i < frame; ++i) {
            const size_t first = 2 * static_cast<size_t>(i);
            alike = alike && both[first] == both[first + 1];
            asMono = asMono && both[first] == mixed[static_cast<size_t>(i)];
            // A frame earlier, where the microphone stands (cancel).
            const int at = index * frame + i - frame;
            if (at >= 0) {
                out[static_cast<size_t>(at)] = both[first];
            }
        }
    }
    QVERIFY2(differ > samples / 2, qPrintable(QString::number(differ)));
    QVERIFY(alike);
    QVERIFY(asMono);
    const int end = samples - frame;
    const double echoDown = decibels(power(mixedIn, 4 * rate, end) / power(out, 4 * rate, end));
    qInfo("the channels differ in %d of %d samples; echo down %s dB from their mix", differ, samples,
          qPrintable(measured(echoDown)));
    QVERIFY2(echoDown > 20, qPrintable(measured(echoDown)));
}

QTEST_GUILESS_MAIN(TestEchoCanceller)
#include "echocanceller_test.moc"
