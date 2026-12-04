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
#include <map>
#include <memory>
#include <vector>

struct SpeexEchoState_;
struct SpeexPreprocessState_;
struct SpeexResamplerState_;

/**
 * KHANDAQ (parity 28.11.2026, calls #240): takes the sound of a call out of the microphone, as the
 * voice processing of the phones does (Android records a call with the VOICE_COMMUNICATION preset,
 * iOS through the voice processing unit). Without it what the other side says comes back to them
 * from our speakers through our microphone.
 *
 * SpeexDSP's adaptive filter (MDF) learns the way from the speakers to the microphone and takes its
 * estimate of the echo out; its preprocessor then takes out the echo the filter left, and a steady
 * noise by up to 20 dB, and brings speech to some -22 LUFS, raising it only on what dips as speech
 * does (KHANDAQ, calls audio, 30.11.2026). The preprocessor gives each frame out one frame later:
 * the microphone of a call is 20 ms later with it.
 *
 * The far end it learns from is what the sources of a call play, and the chat sounds that play
 * meanwhile (KHANDAQ, calls audio, 30.11.2026), each where it plays: a buffer plays after what its
 * source queued before it and the latency of the output device, and the backend says how long that
 * is. It works in mono at the rate of the capture; a stereo microphone is mixed down and goes out
 * the same on both channels; a source at another rate is resampled.
 *
 * Not thread safe: the backend calls it under its audio lock.
 */
class EchoCanceller
{
public:
    /**
     * rate: the rate of the capture; frame: the samples of a channel in each captured frame;
     * tailMs: how long after a sound plays its echo still comes, the delays of the devices
     * included.
     */
    EchoCanceller(int rate, int frame, int tailMs);
    ~EchoCanceller();
    EchoCanceller(const EchoCanceller&) = delete;
    EchoCanceller& operator=(const EchoCanceller&) = delete;
    EchoCanceller(EchoCanceller&&) = delete;
    EchoCanceller& operator=(EchoCanceller&&) = delete;

    /** False when SpeexDSP made no states; capture then leaves the microphone as it is. */
    bool isValid() const;
    /**
     * A buffer that source plays: frames samples of each of channels, interleaved, at sourceRate.
     * It starts to play delay samples (at the rate of the capture) after the next captured frame
     * starts. Its sound goes on from where the source's last buffer ended while that is within
     * 60 ms of where delay puts it, so that the coarse reading of a queue moves nothing; after a gap
     * in what the source plays, or a drift of its clock, it goes where delay says, and what the
     * source had still to play of its sound moves with it, to end where this buffer starts.
     */
    void playback(unsigned source, const int16_t* data, int frames, unsigned channels,
                  int sourceRate, int64_t delay);
    /** A source that plays no more: what it still had to play goes. */
    void forget(unsigned source);
    /**
     * Takes the echo out of a captured frame, in place: the frame samples of each of channels,
     * interleaved.
     */
    void capture(int16_t* data, unsigned channels);
    /**
     * KHANDAQ (calls, CALL-05): what capture does, row by row of Settings > Calls: take the echo
     * out, take a steady noise down, bring the voice to its loudness. All three by default; with
     * the echo off, the noise and the level still work on the microphone as it is.
     */
    void setProcessing(bool cancelEcho, bool reduceNoise, bool levelVoice);
    /** Forgets the echo it learnt, the sources and the sound they had to play. */
    void reset();

    /**
     * KHANDAQ (review of #240, 29.11.2026): the delay of playback (see playback) of a buffer that an
     * OpenAL source of a call queues now, from what the backend reads of the source and of the
     * capture. queued: the frames of each buffer the source queued before, at sourceRate, the
     * oldest first. held: the buffers OpenAL holds (AL_BUFFERS_QUEUED, at most the 16 of the
     * backend); processed: those of them that played, the first (AL_BUFFERS_PROCESSED); offset: the
     * frames OpenAL played of the first that did not (AL_SAMPLE_OFFSET, read once the played ones
     * are taken out); heard: the samples the capture holds from where the next captured frame
     * starts (ALC_CAPTURE_SAMPLES). The buffer plays after what the source has still to play, and
     * the microphone hears what plays now heard samples after that start. queued then keeps the
     * buffers that did not play, the newest, as many as OpenAL holds: a queue that ran dry plays the
     * buffer at once, and a count that missed a buffer, or kept one OpenAL took back, is right again.
     */
    static int64_t queueDelay(std::deque<int>& queued, int held, int processed, int offset,
                              int heard, int sourceRate, int captureRate);

private:
    struct EchoDeleter
    {
        void operator()(SpeexEchoState_* state) const;
    };
    struct PreprocessDeleter
    {
        void operator()(SpeexPreprocessState_* state) const;
    };
    struct ResamplerDeleter
    {
        void operator()(SpeexResamplerState_* state) const;
    };

    /** The sound a source has to play, by the sample of the capture it goes with. */
    struct Source
    {
        std::vector<int16_t> sound;
        /** The sample of the capture its next buffer goes on at; -1 before its first one. */
        int64_t writeAt = -1;
        int rate = 0;
        std::unique_ptr<SpeexResamplerState_, ResamplerDeleter> resampler;
    };

    void makeStates();
    /** The preprocessor's switches for the rows of setProcessing. */
    void applyProcessing();
    void holdAgcOutsideSpeech();
    size_t slot(int64_t at) const;
    /**
     * What source has still to play, by samples later (earlier while by is negative): what goes
     * before the next captured frame has played, what goes past the room is lost, and where it was
     * is silence.
     */
    void move(Source& source, int64_t by) const;

    const int rate;
    const int frame;
    const int tail;
    const int64_t room;
    const int64_t drift;
    std::unique_ptr<SpeexEchoState_, EchoDeleter> echo;
    std::unique_ptr<SpeexPreprocessState_, PreprocessDeleter> preprocess;
    /** The sample of the capture the next captured frame starts at. */
    int64_t readAt = 0;
    std::map<unsigned, Source> sources;
    std::vector<int16_t> mono;
    std::vector<int32_t> mixed;
    std::vector<int16_t> far;
    std::vector<int16_t> cleaned;
    std::vector<int16_t> played;
    std::vector<int16_t> resampled;
    /** KHANDAQ (calls audio, 30.11.2026): the power of the last frames out of the filter, in dB. */
    std::deque<double> levels;
    bool cancelsEcho = true;
    bool reducesNoise = true;
    bool levelsVoice = true;
};
