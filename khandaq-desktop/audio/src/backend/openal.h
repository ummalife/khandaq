/*
    Copyright © 2014-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/


#pragma once

#include "alsink.h"
#include "alsource.h"
#include "playoutbuffer.h"
#include "voicegate.h"
#include "audio/iaudiocontrol.h"
#include "util/compatiblerecursivemutex.h"

#include <deque>
#include <map>
#include <memory>
#include <unordered_set>
#include <vector>

#include <atomic>
#include <cmath>
#include <cstdint>

#include <QByteArray>
#include <QElapsedTimer>
#include <QMutex>
#include <QObject>
#include <QTimer>

#include <cassert>

#include <AL/al.h>
#include <AL/alc.h>
// KHANDAQ (calls audio, 30.11.2026): ALC_SOFT_device_clock (the latency of the output), and
// ALC_ALL_DEVICES_SPECIFIER of older versions of OpenAL.
#include <AL/alext.h>

// KHANDAQ (calls audio, 30.11.2026): the headers of the OpenAL of the Windows build
// (openal-soft-tox) predate ALC_SOFT_device_clock: what this backend uses of it, as OpenAL Soft's
// alext.h declares it. Whether a device has it is asked at run time (OpenAL::findDeviceClock);
// without it the latency is estimated.
#ifndef ALC_SOFT_device_clock
#define ALC_SOFT_device_clock 1
typedef int64_t ALCint64SOFT;
#define ALC_DEVICE_LATENCY_SOFT 0x1601
typedef void(ALC_APIENTRY* LPALCGETINTEGER64VSOFT)(ALCdevice* device, ALCenum pname, ALsizei size,
                                                   ALCint64SOFT* values);
#endif

class EchoCanceller;
class IAudioSettings;

class OpenAL : public IAudioControl
{
    Q_OBJECT

public:
    OpenAL(IAudioSettings& _settings);
    virtual ~OpenAL();

    qreal maxOutputVolume() const
    {
        return 1;
    }
    qreal minOutputVolume() const
    {
        return 0;
    }
    void setOutputVolume(qreal volume);

    qreal minInputGain() const;
    qreal maxInputGain() const;

    qreal inputGain() const;
    void setInputGain(qreal dB);

    qreal minInputThreshold() const;
    qreal maxInputThreshold() const;

    qreal getInputThreshold() const;
    void setInputThreshold(qreal normalizedThreshold);

    void reinitInput(const QString& inDevDesc);
    bool reinitOutput(const QString& outDevDesc);

    bool isOutputReady() const;

    QStringList outDeviceNames();
    QStringList inDeviceNames();

    std::unique_ptr<IAudioSink> makeSink();
    std::unique_ptr<IAudioSink> makeCallSink();
    void destroySink(AlSink& sink);
    void forgetSink(AlSink& sink);

    std::unique_ptr<IAudioSource> makeSource();
    void destroySource(AlSource& source);

    void startLoop(uint sourceId);
    void stopLoop(uint sourceId);
    void playMono16Sound(AlSink& sink, const IAudioSink::Sound& sound, const QString& set);

    void playAudioBuffer(uint sourceId, const int16_t* data, int samples, unsigned channels,
                         int sampleRate);
protected:
    static void checkAlError() noexcept;
    static void checkAlcError(ALCdevice* device) noexcept;

    qreal inputGainFactor() const;
    virtual void cleanupInput();
    virtual void cleanupOutput();

    bool autoInitInput();
    bool autoInitOutput();

    bool initInput(const QString& deviceName, uint32_t channels);

    void doAudio();
    void cleanupSound();
    /**
     * Both timers tick only for something; called with audioLock held (updateTicks, applyTicks).
     */
    void updateTicks();

    virtual void doInput();
    virtual void doOutput();
    virtual void captureSamples(ALCdevice* device, int16_t* buffer, ALCsizei samples);
    /** KHANDAQ (calls audio, 30.11.2026): the samples the capture holds, read (ALC_CAPTURE_SAMPLES). */
    virtual ALCint capturedSamples();
    /**
     * KHANDAQ (calls audio, 30.11.2026): how long after OpenAL mixes a sample the output device
     * plays it, in samples of the capture: ALC_DEVICE_LATENCY_SOFT of ALC_SOFT_device_clock, or one
     * period of the mixer (ALC_REFRESH), which a device holds at least, without it.
     */
    virtual int64_t outputLatency();
    void findDeviceClock();
    /** KHANDAQ (calls audio, 30.11.2026): the clock of the playout buffers of calls, in ms. */
    virtual int64_t playoutClockMs();

private:
    virtual bool initInput(const QString& deviceName);
    virtual bool initOutput(const QString& deviceName);

    void cleanupBuffers(uint sourceId);
    void applyTicks();

    std::unique_ptr<IAudioSink> newSink(bool call);
    void addCallSource(uint sourceId);
    void removeCallSource(uint sourceId);
    void setEchoCancellation(bool enabled);
    void setNoiseReduction(bool enabled);
    void setAutoMicLevel(bool enabled);
    void restartEchoCanceller();
    bool cancelsEcho() const;
    bool processesCall() const;
    bool processesAnything() const;
    void applyProcessing();
    void holdBack(bool closed);
    void referenceChatSounds();
    void forgetChatSound(uint sourceId);
    void queueBuffer(uint sourceId, const int16_t* data, int samples, unsigned channels,
                     int sampleRate);
    void playCallBuffer(uint sourceId, const int16_t* data, int samples, unsigned channels,
                        int sampleRate);
    int queuedCallMs(uint sourceId, int sampleRate);
    void releaseHeld(uint sourceId, int64_t nowMs);

    qreal getVolume();

protected:
    IAudioSettings& settings;
    QThread* audioThread;
    mutable CompatibleRecursiveMutex audioLock;
    QString inDev{};
    QString outDev{};

    ALCdevice* alInDev = nullptr;
    QTimer captureTimer;
    QTimer cleanupTimer;
    /** What the timers should do now, as last asked of the audio thread. */
    bool captureTicks = false;
    bool soundTicks = false;
    /** A test that ticks by itself keeps the timers still. */
    bool timersRun = true;

    ALCdevice* alOutDev = nullptr;
    ALCcontext* alOutContext = nullptr;

    bool outputInitialized = false;

    // Qt containers need copy operators, so use stdlib containers
    std::unordered_set<AlSink*> sinks;
    std::unordered_set<AlSink*> soundSinks;
    std::unordered_set<AlSource*> sources;

    int inputChannels = 0;
    qreal gain = 0;
    qreal gainFactor = 1;
    static constexpr qreal minInGain = -30;
    static constexpr qreal maxInGain = 30;
    qreal inputThreshold = 0;
    // KHANDAQ (calls audio, 30.11.2026): the threshold of the microphone, and the frames it held
    // back while closed, the oldest first, which go first when it opens. Before, a QTimer of 250 ms
    // held it open, and what came before the first loud frame of a word never went.
    VoiceGate voiceGate;
    std::deque<std::vector<int16_t>> heldBack;
    const qreal minInThreshold = 0.0;
    const qreal maxInThreshold = 0.4;
    int16_t* inputBuffer = nullptr;

    // KHANDAQ (parity 28.11.2026, calls #240): the echo canceller of calls.
    /** The sources that play the other side of a call: the frames of each buffer they queued. */
    std::map<uint, std::deque<int>> callSources;
    /**
     * KHANDAQ (review of #240, 29.11.2026): the sources of the sinks made for a call
     * (makeCallSink). Each plays the other side of the call from the first buffer it plays: a call
     * that rings plays none, and the test of the microphone or a voice note meanwhile go without the
     * echo canceller, as outside a call.
     */
    std::unordered_set<uint> callSinks;
    std::unique_ptr<EchoCanceller> echoCanceller;
    bool echoCancellation = true;
    // KHANDAQ (calls, CALL-05): the rows of Settings > Calls the processing of a call also follows.
    bool noiseReduction = true;
    bool autoMicLevel = true;

    /**
     * KHANDAQ (calls audio, 30.11.2026): a chat sound a source plays (playMono16Sound). While a
     * call plays, the echo canceller hears it as it plays (referenceChatSounds): before, it came
     * back to the other side as an echo.
     */
    struct ChatSound
    {
        /** The sound, 48 kHz mono 16-bit, as the source plays it. */
        QByteArray pcm;
        /** The sample of the sound the source played at the last reading (AL_SAMPLE_OFFSET). */
        ALint offset = 0;
        /** The samples of the loops it played whole before (a looping tone). */
        int64_t looped = 0;
        /** The sample, loops counted, up to which the echo canceller has the sound. */
        int64_t fed = 0;
    };
    std::map<uint, ChatSound> chatSounds;
    std::vector<int16_t> chatSoundChunk;
    /** alcGetInteger64vSOFT of the output device, when it has ALC_SOFT_device_clock. */
    LPALCGETINTEGER64VSOFT deviceInteger64 = nullptr;

    /**
     * KHANDAQ (calls audio, 30.11.2026): what the source of the other side of a call keeps queued
     * (PlayoutBuffer), and the frames that wait for it to start.
     */
    struct CallPlayout
    {
        struct Frame
        {
            std::vector<int16_t> pcm;
            int samples;
            unsigned channels;
            int sampleRate;
        };
        PlayoutBuffer buffer;
        std::deque<Frame> held;
        int heldMs = 0;
    };
    std::map<uint, CallPlayout> callPlayouts;
    QElapsedTimer playoutClock;
};
