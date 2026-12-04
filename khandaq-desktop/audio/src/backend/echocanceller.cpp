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

#include "echocanceller.h"

#include <speex/speex_echo.h>
#include <speex/speex_preprocess.h>
#include <speex/speex_resampler.h>

#include <algorithm>
#include <cmath>
#include <limits>

namespace {
/** The sound a source holds ahead of the microphone: more than the 16 buffers it queues at most. */
constexpr int roomMs = 2000;
/**
 * How far a source's sound may be from where its queue says it plays before it moves there. The
 * queue and the capture are read at the grain of the devices, some 10 to 20 ms each, and every
 * move costs the filter what it learnt of the way of the echo.
 */
constexpr int driftMs = 60;
/** The residual echo the preprocessor takes out: SpeexDSP's own levels, in dB. */
constexpr spx_int32_t echoSuppressDb = -40;
constexpr spx_int32_t echoSuppressActiveDb = -15;
/**
 * KHANDAQ (calls audio, 30.11.2026): the most the preprocessor takes a steady noise down by (a fan, a
 * hum), in dB. At 0 dB it took nothing: a fan at -45 dBFS went out at -47. The bench of the
 * canceller (avq/desktop-fix) takes it to -59 at -20 dB, the near end within 0.6 dB as at 0; -25 dB
 * takes it 1 dB further with more of the warble a deep suppression leaves.
 */
constexpr spx_int32_t noiseSuppressDb = -20;
/**
 * KHANDAQ (calls audio, 30.11.2026): the loudness the preprocessor's AGC brings speech to, and the
 * most it raises it by. Before, a call went out as loud as the microphone gave it: -38 LUFS from a
 * quiet one, -18 from a loud one. agc_bench (avq/desktop-fix) brings microphones at -42 to -10 dBFS
 * to -24 to -21 LUFS, the -23 to -20 the phones send at, with no sample clipped. The level is
 * SpeexDSP's own (SPEEX_PREPROCESS_SET_AGC_LEVEL, a loudness of its weighting on the scale of
 * 32768, 8000 by default); 20 dB of gain at most keeps a microphone left far from the mouth from
 * bringing the room up with it.
 */
constexpr float agcLevel = 27000.0f;
constexpr spx_int32_t agcMaxGainDb = 20;
/**
 * KHANDAQ (calls audio, 30.11.2026): the AGC raises its gain only on a frame that comes after the
 * dips of speech: the loudest frame of the last 500 ms at least speechSwingDb over the quietest of
 * the last 240 ms. SpeexDSP takes a noise it has not learnt yet for speech: a fan at -43 dBFS from
 * the start of a call went out 15 dB louder than without the AGC, and one that started during a
 * call 20 dB louder, until the next word. A steady noise has no such dips; syllables have them
 * several times a second. The AGC takes its gain down, and holds it, as it would.
 */
constexpr double speechSwingDb = 10;
constexpr int swingWindowMs = 500;
constexpr int dipWindowMs = 240;

int16_t sample(int32_t value)
{
    return static_cast<int16_t>(
        std::max<int32_t>(std::numeric_limits<int16_t>::min(),
                          std::min<int32_t>(std::numeric_limits<int16_t>::max(), value)));
}

/** The power of a frame, in dB over one square unit of a sample. */
double frameDb(const std::vector<int16_t>& data)
{
    double sum = 1;
    for (const int16_t value : data) {
        sum += static_cast<double>(value) * value;
    }
    return 10 * std::log10(sum / static_cast<double>(std::max<size_t>(1, data.size())));
}

/** The frames of data, channels interleaved, mixed down to one channel into mono. */
void mixDown(const int16_t* data, int frames, unsigned channels, std::vector<int16_t>& mono)
{
    mono.resize(static_cast<size_t>(frames));
    const int32_t count = static_cast<int32_t>(channels);
    for (int i = 0; i < frames; ++i) {
        int32_t sum = 0;
        for (unsigned c = 0; c < channels; ++c) {
            sum += data[static_cast<size_t>(i) * channels + c];
        }
        mono[static_cast<size_t>(i)] = static_cast<int16_t>(sum / count);
    }
}
} // namespace

void EchoCanceller::EchoDeleter::operator()(SpeexEchoState_* state) const
{
    speex_echo_state_destroy(state);
}

void EchoCanceller::PreprocessDeleter::operator()(SpeexPreprocessState_* state) const
{
    speex_preprocess_state_destroy(state);
}

void EchoCanceller::ResamplerDeleter::operator()(SpeexResamplerState_* state) const
{
    speex_resampler_destroy(state);
}

EchoCanceller::EchoCanceller(int rate_, int frame_, int tailMs)
    : rate{rate_}
    , frame{frame_}
    , tail{tailMs * rate_ / 1000}
    , room{static_cast<int64_t>(roomMs) * rate_ / 1000}
    , drift{static_cast<int64_t>(driftMs) * rate_ / 1000}
    , mono(static_cast<size_t>(frame_))
    , mixed(static_cast<size_t>(frame_))
    , far(static_cast<size_t>(frame_))
    , cleaned(static_cast<size_t>(frame_))
{
    makeStates();
}

EchoCanceller::~EchoCanceller() = default;

void EchoCanceller::makeStates()
{
    preprocess.reset();
    levels.clear();
    echo.reset(speex_echo_state_init(frame, tail));
    if (!echo) {
        return;
    }
    spx_int32_t sampling = rate;
    speex_echo_ctl(echo.get(), SPEEX_ECHO_SET_SAMPLING_RATE, &sampling);
    preprocess.reset(speex_preprocess_state_init(frame, rate));
    if (!preprocess) {
        echo.reset();
        return;
    }
    spx_int32_t off = 0;
    spx_int32_t echoDb = echoSuppressDb;
    spx_int32_t echoActiveDb = echoSuppressActiveDb;
    float level = agcLevel;
    spx_int32_t maxGain = agcMaxGainDb;
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_AGC_LEVEL, &level);
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_AGC_MAX_GAIN, &maxGain);
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_DEREVERB, &off);
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_ECHO_SUPPRESS, &echoDb);
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_ECHO_SUPPRESS_ACTIVE,
                         &echoActiveDb);
    applyProcessing();
}

void EchoCanceller::setProcessing(bool cancelEcho, bool reduceNoise, bool levelVoice)
{
    cancelsEcho = cancelEcho;
    reducesNoise = reduceNoise;
    levelsVoice = levelVoice;
    applyProcessing();
}

void EchoCanceller::applyProcessing()
{
    if (!preprocess) {
        return;
    }
    // The preprocessor applies its gains only with its noise suppression on: they take out the
    // noise down to noiseSuppressDb, and the echo the filter left. With the noise reduction off but
    // the echo canceller on, it stays on at 0 dB of noise, so that the echo the filter left goes.
    spx_int32_t denoise = (reducesNoise || cancelsEcho) ? 1 : 0;
    spx_int32_t noiseDb = reducesNoise ? noiseSuppressDb : 0;
    spx_int32_t agc = levelsVoice ? 1 : 0;
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_DENOISE, &denoise);
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_NOISE_SUPPRESS, &noiseDb);
    // Its AGC brings speech to agcLevel.
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_AGC, &agc);
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_ECHO_STATE,
                         cancelsEcho ? echo.get() : nullptr);
}

bool EchoCanceller::isValid() const
{
    return echo && preprocess;
}

size_t EchoCanceller::slot(int64_t at) const
{
    return static_cast<size_t>(at % room);
}

void EchoCanceller::move(Source& source, int64_t by) const
{
    std::vector<int16_t>& sound = source.sound;
    const int64_t end = std::min(source.writeAt, readAt + room);
    if (by < 0) {
        for (int64_t at = readAt; at < end; ++at) {
            const int16_t value = sound[slot(at)];
            sound[slot(at)] = 0;
            if (at + by >= readAt) {
                sound[slot(at + by)] = value;
            }
        }
    } else if (by > 0) {
        for (int64_t at = end - 1; at >= readAt; --at) {
            const int16_t value = sound[slot(at)];
            sound[slot(at)] = 0;
            if (at + by < readAt + room) {
                sound[slot(at + by)] = value;
            }
        }
    }
}

void EchoCanceller::playback(unsigned source, const int16_t* data, int frames, unsigned channels,
                             int sourceRate, int64_t delay)
{
    if (!isValid() || !data || frames <= 0 || channels == 0 || sourceRate <= 0) {
        return;
    }
    Source& state = sources[source];
    if (state.sound.empty()) {
        state.sound.assign(static_cast<size_t>(room), 0);
    }
    mixDown(data, frames, channels, played);
    const int16_t* sound = played.data();
    int64_t count = frames;
    if (sourceRate != rate) {
        if (!state.resampler || state.rate != sourceRate) {
            int error = 0;
            state.resampler.reset(speex_resampler_init(1, static_cast<spx_uint32_t>(sourceRate),
                                                       static_cast<spx_uint32_t>(rate),
                                                       SPEEX_RESAMPLER_QUALITY_VOIP, &error));
            state.rate = sourceRate;
            if (!state.resampler) {
                return;
            }
        }
        spx_uint32_t taken = static_cast<spx_uint32_t>(frames);
        spx_uint32_t given =
            static_cast<spx_uint32_t>(static_cast<int64_t>(frames) * rate / sourceRate + 64);
        resampled.resize(given);
        speex_resampler_process_int(state.resampler.get(), 0, played.data(), &taken,
                                    resampled.data(), &given);
        sound = resampled.data();
        count = given;
    }

    const int64_t due = readAt + std::max<int64_t>(0, delay);
    if (state.writeAt < 0) {
        state.writeAt = due;
    } else if (state.writeAt > due + drift || state.writeAt + drift < due) {
        // KHANDAQ (review of #240, 29.11.2026): the source plays earlier or later than its sound
        // stood: its clock runs ahead of the capture's or falls behind, its device skipped or
        // stalled, or its queue ran dry and it plays again after a gap. What it has still to play of
        // what it queued ends where this buffer starts, and its sound moves there; after a gap that
        // sound played before the next captured frame, and nothing is left to move. Before, the
        // sound went, and its echo came through until it had played: some 40 to 340 ms.
        move(state, due - state.writeAt);
        state.writeAt = due;
    }
    const int64_t end = std::min(state.writeAt + count, readAt + room);
    for (int64_t at = std::max(state.writeAt, readAt); at < end; ++at) {
        state.sound[slot(at)] = sound[at - state.writeAt];
    }
    state.writeAt += count;
}

int64_t EchoCanceller::queueDelay(std::deque<int>& queued, int held, int processed, int offset,
                                  int heard, int sourceRate, int captureRate)
{
    const size_t waiting = static_cast<size_t>(std::max(0, held - std::max(0, processed)));
    while (queued.size() > waiting) {
        queued.pop_front();
    }
    int64_t ahead = 0;
    for (const int frames : queued) {
        ahead += std::max(0, frames);
    }
    ahead = std::max<int64_t>(0, ahead - std::max(0, offset));
    return std::max(0, heard) + ahead * std::max(0, captureRate) / std::max(1, sourceRate);
}

void EchoCanceller::forget(unsigned source)
{
    sources.erase(source);
}

void EchoCanceller::capture(int16_t* data, unsigned channels)
{
    if (!isValid() || !data || channels == 0) {
        return;
    }
    // The far end that goes with this frame, taken out of the sound of the sources.
    std::fill(mixed.begin(), mixed.end(), 0);
    for (auto& entry : sources) {
        Source& source = entry.second;
        if (source.sound.empty()) {
            continue;
        }
        for (int i = 0; i < frame; ++i) {
            int16_t& held = source.sound[slot(readAt + i)];
            mixed[static_cast<size_t>(i)] += held;
            held = 0;
        }
    }
    for (int i = 0; i < frame; ++i) {
        far[static_cast<size_t>(i)] = sample(mixed[static_cast<size_t>(i)]);
    }
    readAt += frame;

    mixDown(data, frame, channels, mono);
    if (cancelsEcho) {
        speex_echo_cancellation(echo.get(), mono.data(), far.data(), cleaned.data());
    } else {
        std::copy(mono.begin(), mono.end(), cleaned.begin());
    }
    if (levelsVoice) {
        holdAgcOutsideSpeech();
    }
    speex_preprocess_run(preprocess.get(), cleaned.data());
    for (int i = 0; i < frame; ++i) {
        for (unsigned c = 0; c < channels; ++c) {
            data[static_cast<size_t>(i) * channels + c] = cleaned[static_cast<size_t>(i)];
        }
    }
}

/**
 * KHANDAQ (calls audio, 30.11.2026): lets the AGC raise its gain on this frame only when the frames
 * before it dip as speech does (speechSwingDb); else it may go no higher than it is.
 */
void EchoCanceller::holdAgcOutsideSpeech()
{
    const size_t swingFrames = static_cast<size_t>(std::max(1, swingWindowMs * rate / 1000 / frame));
    const size_t dipFrames = static_cast<size_t>(std::max(1, dipWindowMs * rate / 1000 / frame));
    levels.push_back(frameDb(cleaned));
    while (levels.size() > swingFrames) {
        levels.pop_front();
    }
    const double loudest = *std::max_element(levels.begin(), levels.end());
    const double quietest =
        *std::min_element(levels.end()
                              - static_cast<std::ptrdiff_t>(std::min(dipFrames, levels.size())),
                          levels.end());
    const bool speech = levels.size() == swingFrames && loudest - quietest >= speechSwingDb;
    spx_int32_t most = agcMaxGainDb;
    if (!speech) {
        spx_int32_t now = 0;
        speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_GET_AGC_GAIN, &now);
        most = std::min(most, now);
    }
    speex_preprocess_ctl(preprocess.get(), SPEEX_PREPROCESS_SET_AGC_MAX_GAIN, &most);
}

void EchoCanceller::reset()
{
    makeStates();
    sources.clear();
    readAt = 0;
}
