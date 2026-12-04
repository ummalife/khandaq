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
#include "test/audio/syntheticspeech.h"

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
using namespace SyntheticSpeech;
/** The frame of the capture, as the backend's: 20 ms. */
const int frame = 960;
const int tailMs = 400;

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
    void aSteadyNoiseGoesDown();
    void aNoiseThatStartsIsNotRaised();
    void eachRowTurnsItsPartOff();
    void everyMicrophoneGoesOutAlike_data();
    void everyMicrophoneGoesOutAlike();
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

    // The near end alone comes out alike, at the loudness of the AGC (KHANDAQ, calls audio,
    // 30.11.2026: before the AGC, as loud as it went in). The AGC weighs this synthetic speech some
    // 3.5 LU under real speech, which agc_bench has go out at -22 to -21 LUFS.
    const int alone = 10 * rate + rate / 2;
    const double nearLoudness = loudness(out, alone, 13 * rate);
    const double nearAlike = correlation(out, near, alone, 13 * rate);
    qInfo("near end alone: %s LUFS (%s in), correlation %s", qPrintable(measured(nearLoudness)),
          qPrintable(measured(loudness(mic, alone, 13 * rate))),
          qPrintable(QString::number(nearAlike, 'f', 4)));
    QVERIFY2(nearLoudness > -27 && nearLoudness < -22, qPrintable(measured(nearLoudness)));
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

void TestEchoCanceller::aSteadyNoiseGoesDown()
{
    // KHANDAQ (calls audio, 30.11.2026): a fan at about -45 dBFS by the microphone while the other
    // side is still; the near end speaks from 6 s on. The fan goes down by more than 10 dB (about
    // 18; 0.4 at 0 dB), and the AGC raises it none before the speech.
    const int samples = 10 * rate;
    std::vector<double> near = speech(samples, 77, 3000);
    std::fill(near.begin(), near.begin() + 6 * rate, 0.0);
    Random random(9);
    std::vector<double> mic(near.size());
    double hum = 0;
    for (size_t i = 0; i < mic.size(); ++i) {
        // a low-passed noise, as a fan's
        hum = 0.9 * hum + 0.1 * random.next();
        mic[i] = near[i] + 1700 * hum;
    }
    const std::vector<double> silence(near.size(), 0.0);

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(canceller, mic, 2, buffers(canceller, silence, 0));
    const double fanIn = decibels(power(mic, 3 * rate, 6 * rate) / (32768.0 * 32768.0));
    const double fanDown = decibels(power(mic, 3 * rate, 6 * rate) / power(out, 3 * rate, 6 * rate));
    qInfo("the fan at %s dBFS goes down %s dB", qPrintable(measured(fanIn)),
          qPrintable(measured(fanDown)));
    QVERIFY2(fanDown > 10, qPrintable(measured(fanDown)));

    // The near end over it goes out at the loudness of the AGC, and further over the fan than it came.
    const double speechOverFanIn = loudness(mic, 6 * rate, samples) - fanIn;
    const double speechOverFanOut = loudness(out, 6 * rate, samples)
                                    - decibels(power(out, 3 * rate, 6 * rate) / (32768.0 * 32768.0));
    qInfo("the near end %s LU over the fan in, %s out", qPrintable(measured(speechOverFanIn)),
          qPrintable(measured(speechOverFanOut)));
    QVERIFY2(speechOverFanOut > speechOverFanIn + 5, qPrintable(measured(speechOverFanOut)));
}

void TestEchoCanceller::aNoiseThatStartsIsNotRaised()
{
    // KHANDAQ (calls audio, 30.11.2026): a fan at about -43 dBFS that starts 3 s into a still call.
    // SpeexDSP takes it for speech until it learns it, and its AGC raised it by up to 20 dB, to
    // -26 dBFS; it goes out no louder than it came, give or take what the noise suppression has not
    // learnt yet.
    const int samples = 8 * rate;
    Random random(9);
    std::vector<double> mic(static_cast<size_t>(samples));
    double hum = 0;
    for (size_t i = 0; i < mic.size(); ++i) {
        hum = 0.9 * hum + 0.1 * random.next();
        mic[i] = (static_cast<int>(i) < 3 * rate ? 30 : 1700) * hum;
    }
    const std::vector<double> silence(mic.size(), 0.0);

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(canceller, mic, 1, buffers(canceller, silence, 0));
    const double fanIn = decibels(power(mic, 4 * rate, 8 * rate - frame) / (32768.0 * 32768.0));
    double loudest = -200;
    for (int at = 3 * rate; at + rate / 2 <= samples - frame; at += rate / 2) {
        loudest = std::max(loudest, decibels(power(out, at, at + rate / 2) / (32768.0 * 32768.0)));
    }
    qInfo("the fan at %s dBFS goes out at %s dBFS at most (in 500 ms)", qPrintable(measured(fanIn)),
          qPrintable(measured(loudest)));
    QVERIFY2(loudest < fanIn + 5, qPrintable(measured(loudest)));
}

void TestEchoCanceller::eachRowTurnsItsPartOff()
{
    // KHANDAQ (calls, CALL-05): the rows of Settings > Calls. A fan at about -45 dBFS while the other
    // side is still: it goes down with the noise reduction on, with the echo canceller on or off, and
    // stays with it off; with all three off the microphone goes as it came.
    const int samples = 6 * rate;
    Random random(9);
    std::vector<double> mic(static_cast<size_t>(samples));
    double hum = 0;
    for (size_t i = 0; i < mic.size(); ++i) {
        hum = 0.9 * hum + 0.1 * random.next();
        mic[i] = 1700 * hum;
    }
    const std::vector<double> silence(mic.size(), 0.0);
    struct Rows
    {
        bool echo;
        bool noise;
        bool level;
    };
    std::vector<double> down;
    for (const Rows rows : {Rows{true, true, false}, Rows{false, true, false}, Rows{true, false, false},
                            Rows{false, false, false}}) {
        EchoCanceller canceller(rate, frame, tailMs);
        canceller.setProcessing(rows.echo, rows.noise, rows.level);
        const std::vector<double> out = cancel(canceller, mic, 1, buffers(canceller, silence, 0));
        down.push_back(decibels(power(mic, 3 * rate, 6 * rate - frame)
                                / (power(out, 3 * rate, 6 * rate - frame) + 1e-12)));
        qInfo("echo %d, noise %d, level %d: the fan down %s dB", rows.echo ? 1 : 0, rows.noise ? 1 : 0,
              rows.level ? 1 : 0, qPrintable(measured(down.back())));
    }
    QVERIFY2(down[0] > 10, qPrintable(measured(down[0])));
    QVERIFY2(down[1] > 10, qPrintable(measured(down[1])));
    QVERIFY2(std::fabs(down[2]) < 3, qPrintable(measured(down[2])));
    QVERIFY2(std::fabs(down[3]) < 0.5, qPrintable(measured(down[3])));
}

void TestEchoCanceller::everyMicrophoneGoesOutAlike_data()
{
    // A microphone the near end speaks into at 2 to 64 times the level of another, each over a fan
    // 30 dB under the speech, as agc_bench has them (avq/desktop-fix).
    QTest::addColumn<double>("rms");
    QTest::newRow("-42 dBFS") << 260.0;
    QTest::newRow("-36 dBFS") << 520.0;
    QTest::newRow("-26 dBFS") << 1640.0;
    QTest::newRow("-16 dBFS") << 5200.0;
    QTest::newRow("-10 dBFS") << 10400.0;
}

void TestEchoCanceller::everyMicrophoneGoesOutAlike()
{
    // KHANDAQ (calls audio, 30.11.2026): the AGC brings a call to the same loudness from any of them
    // (-27 to -22 LUFS for this synthetic speech, which it weighs some 3.5 LU under real speech; from
    // -42 to -9 LUFS in), clips no sample, and the fan in a pause after the speech stands no nearer
    // the speech than it came.
    QFETCH(double, rms);
    const int samples = 14 * rate;
    std::vector<double> near = speech(samples, 41, rms);
    std::fill(near.begin(), near.begin() + rate, 0.0);
    std::fill(near.begin() + 12 * rate, near.end(), 0.0);
    Random random(13);
    std::vector<double> mic(near.size());
    double hum = 0;
    // The fan of the hum below is 0.132 of its amplitude, RMS.
    const double fan = rms / 31.6 / 0.132;
    for (size_t i = 0; i < mic.size(); ++i) {
        hum = 0.9 * hum + 0.1 * random.next();
        mic[i] = near[i] + fan * hum;
    }
    const std::vector<double> silence(near.size(), 0.0);

    EchoCanceller canceller(rate, frame, tailMs);
    const std::vector<double> out = cancel(canceller, mic, 2, buffers(canceller, silence, 0));
    const double in = loudness(mic, 6 * rate, 12 * rate);
    const double speechOut = loudness(out, 6 * rate, 12 * rate);
    int clipped = 0;
    for (const double value : out) {
        clipped += std::fabs(value) >= 32767 ? 1 : 0;
    }
    const int pause = 12 * rate + rate / 2;
    const double fanUnderIn = in - decibels(power(mic, pause, samples - frame) / (32768.0 * 32768.0));
    const double fanUnderOut =
        speechOut - decibels(power(out, pause, samples - frame) / (32768.0 * 32768.0) + 1e-12);
    qInfo("%s LUFS in, %s out; %d clipped; the fan in the pause %s LU under the speech in, %s out",
          qPrintable(measured(in)), qPrintable(measured(speechOut)), clipped,
          qPrintable(measured(fanUnderIn)), qPrintable(measured(fanUnderOut)));
    QVERIFY2(speechOut > -27 && speechOut < -22, qPrintable(measured(speechOut)));
    QCOMPARE(clipped, 0);
    QVERIFY2(fanUnderOut > fanUnderIn, qPrintable(measured(fanUnderOut)));
}

QTEST_GUILESS_MAIN(TestEchoCanceller)
#include "echocanceller_test.moc"
