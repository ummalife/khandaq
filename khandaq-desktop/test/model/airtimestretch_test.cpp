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

#include "src/model/air/airtimestretch.h"

#include <QtTest/QtTest>

#include <cmath>
#include <cstdlib>
#include <vector>

using Air::TimeStretch;

namespace {

constexpr double pi = 3.14159265358979323846;
constexpr int rate = 48000;

/** seconds of a tone of hertz at amplitude, one channel. */
std::vector<int16_t> tone(double hertz, double seconds, double amplitude = 8000.0)
{
    std::vector<int16_t> samples(static_cast<size_t>(seconds * rate));
    for (size_t index = 0; index < samples.size(); ++index) {
        const double time = static_cast<double>(index) / rate;
        const double value = amplitude * std::sin(2.0 * pi * hertz * time);
        samples[index] = static_cast<int16_t>(std::lround(value));
    }
    return samples;
}

/** Two channels, interleaved. */
std::vector<int16_t> interleaved(const std::vector<int16_t>& left,
                                 const std::vector<int16_t>& right)
{
    std::vector<int16_t> frames;
    for (size_t index = 0; index < left.size(); ++index) {
        frames.push_back(left[index]);
        frames.push_back(right[index]);
    }
    return frames;
}

/** The whole of frames played tempo times as fast, put in pieces of piece frames. */
std::vector<int16_t> stretched(const std::vector<int16_t>& frames, int channels, double tempo,
                               size_t piece = 1000)
{
    TimeStretch stretch;
    stretch.reset(rate, channels, tempo);
    std::vector<int16_t> out;
    const size_t total = frames.size() / static_cast<size_t>(channels);
    for (size_t at = 0; at < total; at += piece) {
        const size_t count = qMin(piece, total - at);
        stretch.put(frames.data() + at * static_cast<size_t>(channels), count);
        stretch.take(&out, stretch.available());
    }
    stretch.finish();
    stretch.take(&out, stretch.available());
    return out;
}

/** The frequency of one channel over count frames from from, by its rising zero crossings. */
double frequencyOf(const std::vector<int16_t>& frames, int channels, int channel, size_t from,
                   size_t count)
{
    int crossings = 0;
    const size_t step = static_cast<size_t>(channels);
    for (size_t index = from + 1; index < from + count; ++index) {
        const int16_t before = frames[(index - 1) * step + static_cast<size_t>(channel)];
        const int16_t now = frames[index * step + static_cast<size_t>(channel)];
        if (before < 0 && now >= 0) {
            ++crossings;
        }
    }
    return static_cast<double>(crossings) * rate / static_cast<double>(count);
}

/**
 * The quietest 10 ms of one channel over count frames from from, as its RMS, in steps of 5 ms: two
 * sequences joined out of phase cancel where they meet, and the tone dips there.
 */
double quietestOf(const std::vector<int16_t>& frames, int channels, int channel, size_t from,
                  size_t count)
{
    const size_t window = rate / 100;
    const size_t step = static_cast<size_t>(channels);
    double quietest = 1e30;
    for (size_t at = from; at + window <= from + count; at += window / 2) {
        double sum = 0;
        for (size_t index = at; index < at + window; ++index) {
            const double sample = frames[index * step + static_cast<size_t>(channel)];
            sum += sample * sample;
        }
        quietest = qMin(quietest, std::sqrt(sum / static_cast<double>(window)));
    }
    return quietest;
}

/** The largest step from one sample to the next of one channel over count frames from from. */
int largestStep(const std::vector<int16_t>& frames, int channels, int channel, size_t from,
                size_t count)
{
    int largest = 0;
    const size_t step = static_cast<size_t>(channels);
    for (size_t index = from + 1; index < from + count; ++index) {
        const int before = frames[(index - 1) * step + static_cast<size_t>(channel)];
        const int now = frames[index * step + static_cast<size_t>(channel)];
        largest = qMax(largest, std::abs(now - before));
    }
    return largest;
}

} // namespace

class TestAirTimeStretch : public QObject
{
    Q_OBJECT
private slots:
    void atTheNormalSpeedTheSoundPassesUntouched();
    void theLengthsFollowSoundTouchForSpeech();
    void aFasterSoundIsShorterByItsSpeed_data();
    void aFasterSoundIsShorterByItsSpeed();
    void aFasterToneKeepsItsPitchAndHasNoClicks_data();
    void aFasterToneKeepsItsPitchAndHasNoClicks();
    void whatTheSoundSaysComesFasterByItsSpeed();
    void twoChannelsKeepTheirPitchAndTheirSides();
    void aResetDropsWhatWasInside();
};

void TestAirTimeStretch::atTheNormalSpeedTheSoundPassesUntouched()
{
    std::vector<int16_t> frames = tone(440, 0.5);
    frames[7] = -32768;
    frames[8] = 32767;
    TimeStretch stretch;
    stretch.reset(rate, 1, 1.0);
    QVERIFY(stretch.passes());
    QCOMPARE(stretched(frames, 1, 1.0), frames);
    // A frame at a time, as well.
    QCOMPARE(stretched(frames, 1, 1.0, 1), frames);
}

void TestAirTimeStretch::theLengthsFollowSoundTouchForSpeech()
{
    TimeStretch stretch;
    stretch.reset(rate, 1, 1.25);
    QVERIFY(!stretch.passes());
    QCOMPARE(stretch.tempo(), 1.25);
    // 65 ms, 17.5 ms and 8 ms at 1.25x; 40 ms and 15 ms at 2x.
    QCOMPARE(stretch.sequenceFrames(), 3120);
    QCOMPARE(stretch.seekFrames(), 840);
    QCOMPARE(stretch.overlapFrames(), 384);
    stretch.reset(rate, 2, 2.0);
    QCOMPARE(stretch.channels(), 2);
    QCOMPARE(stretch.sequenceFrames(), 1920);
    QCOMPARE(stretch.seekFrames(), 720);
    QCOMPARE(TimeStretch::sequenceMs(1.5), 90.0 + (40.0 - 90.0) / 1.5 * 1.0);
    // Past the ends of the range the lengths stay at its ends; past four times nothing goes.
    QCOMPARE(TimeStretch::sequenceMs(3.0), 40.0);
    QCOMPARE(TimeStretch::seekMs(0.25), 20.0);
    stretch.reset(rate, 1, 9.0);
    QCOMPARE(stretch.tempo(), 4.0);
}

void TestAirTimeStretch::aFasterSoundIsShorterByItsSpeed_data()
{
    QTest::addColumn<double>("tempo");
    QTest::newRow("1.25") << 1.25;
    QTest::newRow("1.5") << 1.5;
    QTest::newRow("2") << 2.0;
}

void TestAirTimeStretch::aFasterSoundIsShorterByItsSpeed()
{
    QFETCH(double, tempo);
    const std::vector<int16_t> frames = tone(220, 3.0);
    const std::vector<int16_t> out = stretched(frames, 1, tempo);
    const double expected = static_cast<double>(frames.size()) / tempo;
    const double got = static_cast<double>(out.size());
    // The silence that brings the last sequence out is at most a tenth of a second.
    QVERIFY2(got >= expected - 0.02 * rate && got <= expected + 0.1 * rate,
             qPrintable(QStringLiteral("%1 frames for %2").arg(got).arg(expected)));
}

void TestAirTimeStretch::aFasterToneKeepsItsPitchAndHasNoClicks_data()
{
    QTest::addColumn<double>("tempo");
    QTest::addColumn<double>("hertz");
    QTest::newRow("1.25, 440 Hz") << 1.25 << 440.0;
    QTest::newRow("1.5, 440 Hz") << 1.5 << 440.0;
    QTest::newRow("2, 440 Hz") << 2.0 << 440.0;
    QTest::newRow("1.25, 150 Hz, a low voice") << 1.25 << 150.0;
    QTest::newRow("2, 150 Hz, a low voice") << 2.0 << 150.0;
}

void TestAirTimeStretch::aFasterToneKeepsItsPitchAndHasNoClicks()
{
    QFETCH(double, tempo);
    QFETCH(double, hertz);
    const std::vector<int16_t> frames = tone(hertz, 4.0);
    const std::vector<int16_t> out = stretched(frames, 1, tempo);
    // One second from the middle: the pitch is the tone's, not tempo times it as a resampling
    // would make it.
    const size_t middle = out.size() / 2 - rate / 2;
    const double heard = frequencyOf(out, 1, 0, middle, rate);
    QVERIFY2(qAbs(heard - hertz) <= hertz * 0.01,
             qPrintable(QStringLiteral("%1 Hz for %2 Hz").arg(heard).arg(hertz)));
    // The sequences meet where the tone goes on: no step larger than the tone itself makes.
    const double toneStep = 8000.0 * 2.0 * std::sin(pi * hertz / rate);
    const int largest = largestStep(out, 1, 0, rate / 10, out.size() - rate / 5);
    QVERIFY2(largest <= toneStep * 1.25,
             qPrintable(QStringLiteral("step %1, the tone's %2").arg(largest).arg(toneStep)));
    // Nor a dip: each joint finds the tone where it goes on, so it keeps its strength.
    const double quietest = quietestOf(out, 1, 0, rate / 10, out.size() - rate / 5);
    const double toneRms = 8000.0 / std::sqrt(2.0);
    QVERIFY2(quietest >= toneRms * 0.85,
             qPrintable(QStringLiteral("RMS %1, the tone's %2").arg(quietest).arg(toneRms)));
}

void TestAirTimeStretch::whatTheSoundSaysComesFasterByItsSpeed()
{
    // A voice of 200 Hz in syllables four times a second: at 1.5x it says six a second, at its
    // pitch.
    std::vector<int16_t> frames(static_cast<size_t>(6 * rate));
    for (size_t index = 0; index < frames.size(); ++index) {
        const double time = static_cast<double>(index) / rate;
        const double syllables = 0.5 - 0.5 * std::cos(2.0 * pi * 4.0 * time);
        frames[index] = static_cast<int16_t>(
            std::lround(12000.0 * syllables * std::sin(2.0 * pi * 200.0 * time)));
    }
    const std::vector<int16_t> out = stretched(frames, 1, 1.5);
    // The loudness over 10 ms, around its mean: its rising crossings are the syllables.
    const size_t window = rate / 100;
    std::vector<double> loudness;
    for (size_t at = 0; at + window <= out.size(); at += window) {
        double sum = 0;
        for (size_t index = at; index < at + window; ++index) {
            sum += static_cast<double>(out[index]) * out[index];
        }
        loudness.push_back(std::sqrt(sum / window));
    }
    double mean = 0;
    for (const double value : loudness) {
        mean += value;
    }
    mean /= static_cast<double>(loudness.size());
    // The output is four seconds long: two and a half of them, from the first one on.
    QVERIFY(loudness.size() >= 360);
    int syllables = 0;
    for (size_t index = 101; index <= 350; ++index) {
        if (loudness[index - 1] < mean && loudness[index] >= mean) {
            ++syllables;
        }
    }
    QVERIFY2(syllables >= 14 && syllables <= 16, qPrintable(QString::number(syllables)));
    const double heard = frequencyOf(out, 1, 0, rate, 2 * rate);
    QVERIFY2(qAbs(heard - 200.0) < 200.0 * 0.03, qPrintable(QString::number(heard)));
}

void TestAirTimeStretch::twoChannelsKeepTheirPitchAndTheirSides()
{
    const std::vector<int16_t> frames = interleaved(tone(440, 3.0), tone(660, 3.0, 6000.0));
    const std::vector<int16_t> out = stretched(frames, 2, 1.5);
    const size_t outFrames = out.size() / 2;
    QVERIFY(qAbs(static_cast<double>(outFrames) - 2.0 * rate) < 0.1 * rate);
    const size_t middle = outFrames / 2 - rate / 4;
    QVERIFY(qAbs(frequencyOf(out, 2, 0, middle, rate / 2) - 440.0) <= 440.0 * 0.02);
    QVERIFY(qAbs(frequencyOf(out, 2, 1, middle, rate / 2) - 660.0) <= 660.0 * 0.02);
    // Each side keeps its own loudness.
    int left = 0;
    int right = 0;
    for (size_t index = middle; index < middle + rate / 2; ++index) {
        left = qMax(left, std::abs(static_cast<int>(out[index * 2])));
        right = qMax(right, std::abs(static_cast<int>(out[index * 2 + 1])));
    }
    QVERIFY2(left > 7600 && left <= 8100, qPrintable(QString::number(left)));
    QVERIFY2(right > 5600 && right <= 6100, qPrintable(QString::number(right)));
}

void TestAirTimeStretch::aResetDropsWhatWasInside()
{
    TimeStretch stretch;
    stretch.reset(rate, 1, 1.5);
    const std::vector<int16_t> frames = tone(440, 0.5);
    stretch.put(frames.data(), frames.size());
    QVERIFY(stretch.available() > 0);
    stretch.reset(rate, 1, 1.5);
    QCOMPARE(stretch.available(), size_t{0});
    // Nothing comes out of nothing, and an input after the end is not taken.
    stretch.finish();
    std::vector<int16_t> out;
    stretch.take(&out, 100000);
    for (const int16_t sample : out) {
        QCOMPARE(sample, int16_t{0});
    }
    stretch.put(frames.data(), frames.size());
    QCOMPARE(stretch.available(), size_t{0});
}

QTEST_GUILESS_MAIN(TestAirTimeStretch)
#include "airtimestretch_test.moc"
