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

// KHANDAQ (calls audio, 30.11.2026): the OpenAL backend of calls as a whole, on a loopback device
// of OpenAL Soft (ALC_SOFT_loopback): what it plays renders into the test, never to the speakers,
// and the microphone is what the test makes of it, a room and a device of the test's latency later.
// No microphone and no speaker of the machine is opened.

#include "audio/iaudiosettings.h"
#include "audio/src/backend/alsink.h"
#include "audio/src/backend/openal.h"
#include "test/audio/syntheticspeech.h"

#include <QtTest/QtTest>

#include <AL/alext.h>

#include <atomic>
#include <chrono>
#include <deque>
#include <functional>
#include <memory>
#include <thread>
#include <tuple>
#include <utility>
#include <vector>

namespace {
using namespace SyntheticSpeech;
/** The frame of the capture and of a call: 20 ms. */
const int frame = 960;

class FakeAudioSettings : public IAudioSettings
{
public:
    QString getInDev() const override
    {
        return {};
    }
    void setInDev(const QString& deviceSpecifier) override
    {
        std::ignore = deviceSpecifier;
    }
    bool getAudioInDevEnabled() const override
    {
        return true;
    }
    void setAudioInDevEnabled(bool enabled) override
    {
        std::ignore = enabled;
    }
    QString getOutDev() const override
    {
        return {};
    }
    void setOutDev(const QString& deviceSpecifier) override
    {
        std::ignore = deviceSpecifier;
    }
    bool getAudioOutDevEnabled() const override
    {
        return true;
    }
    void setAudioOutDevEnabled(bool enabled) override
    {
        std::ignore = enabled;
    }
    qreal getAudioInGainDecibel() const override
    {
        return gainDb;
    }
    void setAudioInGainDecibel(qreal dB) override
    {
        std::ignore = dB;
    }
    qreal getAudioThreshold() const override
    {
        return threshold;
    }
    void setAudioThreshold(qreal percent) override
    {
        threshold = percent;
    }
    int getOutVolume() const override
    {
        return 100;
    }
    int getOutVolumeMin() const override
    {
        return 0;
    }
    int getOutVolumeMax() const override
    {
        return 100;
    }
    void setOutVolume(int volume) override
    {
        std::ignore = volume;
    }
    int getAudioBitrate() const override
    {
        return 64;
    }
    void setAudioBitrate(int bitrate) override
    {
        std::ignore = bitrate;
    }
    bool getEnableTestSound() const override
    {
        return false;
    }
    void setEnableTestSound(bool newValue) override
    {
        std::ignore = newValue;
    }
    bool getEchoCancellation() const override
    {
        return echo;
    }
    void setEchoCancellation(bool enabled) override
    {
        std::ignore = enabled;
    }
    bool getNoiseReduction() const override
    {
        return noise;
    }
    void setNoiseReduction(bool enabled) override
    {
        std::ignore = enabled;
    }
    bool getAutoMicLevel() const override
    {
        return level;
    }
    void setAutoMicLevel(bool enabled) override
    {
        std::ignore = enabled;
    }
    QString getSoundSet() const override
    {
        return soundSet;
    }
    QMetaObject::Connection connectTo_inDevChanged(QObject*, Slot_inDevChanged) const override
    {
        return {};
    }
    QMetaObject::Connection
    connectTo_audioInDevEnabledChanged(QObject*, Slot_audioInDevEnabledChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_outDevChanged(QObject*, Slot_outDevChanged) const override
    {
        return {};
    }
    QMetaObject::Connection
    connectTo_audioOutDevEnabledChanged(QObject*, Slot_audioOutDevEnabledChanged) const override
    {
        return {};
    }
    QMetaObject::Connection
    connectTo_audioInGainDecibelChanged(QObject*, Slot_audioInGainDecibelChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_audioThresholdChanged(QObject*,
                                                            Slot_audioThresholdChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_outVolumeChanged(QObject*, Slot_outVolumeChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_audioBitrateChanged(QObject*, Slot_audioBitrateChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_enableTestSoundChanged(QObject*,
                                                             Slot_enableTestSoundChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_echoCancellationChanged(QObject*,
                                                              Slot_echoCancellationChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_noiseReductionChanged(QObject*,
                                                            Slot_noiseReductionChanged) const override
    {
        return {};
    }
    QMetaObject::Connection connectTo_autoMicLevelChanged(QObject*, Slot_autoMicLevelChanged) const override
    {
        return {};
    }

    // The rows of Settings > Calls the processing of a call follows.
    bool echo = true;
    bool noise = true;
    bool level = true;
    qreal threshold = 0;
    qreal gainDb = 0;
    QString soundSet;
};

/** What the capture device of the test is: a tag OpenAL is never handed. */
char microphoneTag;

/**
 * The backend with the output on a loopback device and a microphone the test fills (hear). The
 * timer of the audio thread reads no microphone: step does, on the test's thread.
 */
class LoopbackAudio : public OpenAL
{
public:
    explicit LoopbackAudio(IAudioSettings& settings_, bool timersRun_ = false)
        : OpenAL(settings_)
    {
        QMutexLocker locker(&audioLock);
        timersRun = timersRun_;
    }

    ~LoopbackAudio() override
    {
        // The base's cleanupInput would close the tag as a device.
        QMutexLocker locker(&audioLock);
        cleanupMicrophone();
    }

    static bool available()
    {
        return alcIsExtensionPresent(nullptr, "ALC_SOFT_loopback") != ALC_FALSE;
    }

    /** The microphone hears these samples next, the same on each channel. */
    void hear(const std::vector<int16_t>& mono)
    {
        QMutexLocker locker(&audioLock);
        for (const int16_t sample : mono) {
            for (int c = 0; c < inputChannels; ++c) {
                microphone.push_back(sample);
            }
        }
    }

    /** What the output device plays next, as many samples as asked; the clock goes on as long. */
    std::vector<int16_t> render(int samples)
    {
        std::vector<int16_t> out(static_cast<size_t>(samples), 0);
        if (renderSamples && alOutDev) {
            renderSamples(alOutDev, out.data(), samples);
        }
        rendered += samples;
        return out;
    }

    /** What a sink has queued in OpenAL and not played yet, in buffers. */
    int pendingBuffers(const IAudioSink& sink)
    {
        QMutexLocker locker(&audioLock);
        const ALuint sid = static_cast<const AlSink&>(sink).getSourceId();
        ALint queued = 0;
        ALint processed = 0;
        alGetSourcei(sid, AL_BUFFERS_QUEUED, &queued);
        alGetSourcei(sid, AL_BUFFERS_PROCESSED, &processed);
        return queued - processed;
    }

    /** Whether the backend wants the tick that reads the microphone and starts what calls held. */
    bool wantsCaptureTicks()
    {
        QMutexLocker locker(&audioLock);
        return captureTicks;
    }

    /** Whether the backend wants the tick that looks for the chat sounds that ended. */
    bool wantsSoundTicks()
    {
        QMutexLocker locker(&audioLock);
        return soundTicks;
    }

    /** The timers of the audio thread, asked there after what was posted to it: capture, sounds. */
    std::pair<bool, bool> timersActive()
    {
        std::pair<bool, bool> active;
        QMetaObject::invokeMethod(
            this,
            [this, &active]() {
                active = std::make_pair(captureTimer.isActive(), cleanupTimer.isActive());
            },
            Qt::BlockingQueuedConnection);
        return active;
    }

    void lookForEndedSounds()
    {
        cleanupSound();
    }

    /** The sinks the backend looks at for the end of their chat sound. */
    size_t sinksWithASound()
    {
        QMutexLocker locker(&audioLock);
        return soundSinks.size();
    }

    /** One tick of the audio thread: the microphone is read when it holds a frame. */
    void step()
    {
        doAudio();
    }

    /** The latency the output device reports; the backend's own reading while it is negative. */
    int64_t reportedLatency = 0;

    int64_t baseLatency()
    {
        QMutexLocker locker(&audioLock);
        return OpenAL::outputLatency();
    }

    bool readsDeviceClock() const
    {
        return deviceInteger64 != nullptr;
    }

protected:
    void cleanupInput() override
    {
        cleanupMicrophone();
    }

    void captureSamples(ALCdevice* device, int16_t* buffer, ALCsizei samples) override
    {
        std::ignore = device;
        const size_t count = static_cast<size_t>(samples) * static_cast<size_t>(inputChannels);
        for (size_t i = 0; i < count; ++i) {
            buffer[i] = microphone.empty() ? 0 : microphone.front();
            if (!microphone.empty()) {
                microphone.pop_front();
            }
        }
    }

    ALCint capturedSamples() override
    {
        return static_cast<ALCint>(microphone.size() / static_cast<size_t>(std::max(1, inputChannels)));
    }

    int64_t outputLatency() override
    {
        return reportedLatency >= 0 ? reportedLatency : OpenAL::outputLatency();
    }

    /** The playout buffers of calls go by what the device rendered. */
    int64_t playoutClockMs() override
    {
        return rendered * 1000 / rate;
    }

private:
    bool initInput(const QString& deviceName) override
    {
        std::ignore = deviceName;
        // As OpenAL::initInput opens the capture: stereo, 48 kHz, 20 ms frames.
        inputChannels = 2;
        AUDIO_FRAME_SAMPLE_COUNT_TOTAL = AUDIO_FRAME_SAMPLE_COUNT_PER_CHANNEL * 2;
        inputBuffer = new int16_t[AUDIO_FRAME_SAMPLE_COUNT_TOTAL];
        alInDev = reinterpret_cast<ALCdevice*>(&microphoneTag);
        setInputGain(settings.getAudioInGainDecibel());
        setInputThreshold(settings.getAudioThreshold());
        return true;
    }

    bool initOutput(const QString& deviceName) override
    {
        std::ignore = deviceName;
        auto openLoopback = reinterpret_cast<LPALCLOOPBACKOPENDEVICESOFT>(
            alcGetProcAddress(nullptr, "alcLoopbackOpenDeviceSOFT"));
        renderSamples = reinterpret_cast<LPALCRENDERSAMPLESSOFT>(
            alcGetProcAddress(nullptr, "alcRenderSamplesSOFT"));
        if (!openLoopback || !renderSamples) {
            return false;
        }
        alOutDev = openLoopback(nullptr);
        if (!alOutDev) {
            return false;
        }
        const ALCint attributes[] = {ALC_FORMAT_CHANNELS_SOFT,
                                     ALC_MONO_SOFT,
                                     ALC_FORMAT_TYPE_SOFT,
                                     ALC_SHORT_SOFT,
                                     ALC_FREQUENCY,
                                     48000,
                                     0};
        alOutContext = alcCreateContext(alOutDev, attributes);
        if (!alOutContext || !alcMakeContextCurrent(alOutContext)) {
            return false;
        }
        findDeviceClock();
        outputInitialized = true;
        return true;
    }

    void cleanupMicrophone()
    {
        alInDev = nullptr;
        delete[] inputBuffer;
        inputBuffer = nullptr;
        microphone.clear();
    }

    std::deque<int16_t> microphone;
    LPALCRENDERSAMPLESSOFT renderSamples = nullptr;
    int64_t rendered = 0;
};

/**
 * A call through the backend, frame by frame: the far end goes to a call sink as toxav gives it,
 * each tick the device plays a frame, the room takes it to the microphone delayMs later (the output
 * device's latency and the air), and the microphone is read. before(index) runs before each frame.
 */
class Call
{
public:
    Call(LoopbackAudio& audio_, int delayMs, double gain)
        : audio{audio_}
        , taps{roomTaps(delayMs, gain)}
        , sink{audio_.makeCallSink()}
        , source{audio_.makeSource()}
    {
        QObject::connect(
            source.get(), &IAudioSource::frameAvailable, source.get(),
            [this](const int16_t* pcm, size_t samples, uint8_t channels, uint32_t rate_) {
                std::ignore = rate_;
                for (size_t i = 0; i < samples; ++i) {
                    sent.push_back(pcm[i * channels]);
                }
            },
            Qt::DirectConnection);
    }

    bool ready() const
    {
        return sink && source;
    }

    /** The near end, which the microphone hears over the room, from the next run on. */
    std::vector<double> near;

    void run(const std::vector<double>& far, const std::function<void(int)>& before)
    {
        const int frames = static_cast<int>(far.size()) / frame;
        Random noise(3);
        // A buffer ahead of the one that plays, as toxav keeps the queue: a source that ran dry
        // would start each buffer afresh, with OpenAL's fade in.
        std::vector<int16_t> buffer = pcm(far, 0, frame);
        sink->playAudioBuffer(buffer.data(), frame, 1, rate);
        for (int index = 0; index < frames; ++index) {
            buffer = pcm(far, (index + 1) * frame, frame);
            sink->playAudioBuffer(buffer.data(), frame, 1, rate);
            before(index);
            for (const int16_t sample : audio.render(frame)) {
                played.push_back(sample);
            }
            std::vector<int16_t> heard(static_cast<size_t>(frame));
            for (int i = 0; i < frame; ++i) {
                const size_t at = static_cast<size_t>(index * frame + i);
                double value = 20 * 1.732 * noise.next();
                if (at < near.size()) {
                    value += near[at];
                }
                for (const auto& tap : taps) {
                    if (at >= static_cast<size_t>(tap.first)) {
                        value += tap.second * played[at - static_cast<size_t>(tap.first)];
                    }
                }
                microphone.push_back(value);
                heard[static_cast<size_t>(i)] = pcm(value);
            }
            audio.hear(heard);
            audio.step();
        }
    }

    /** What the microphone sent, a frame earlier, where the microphone heard it. */
    std::vector<double> out() const
    {
        std::vector<double> aligned(microphone.size(), 0.0);
        for (size_t i = frame; i < sent.size() && i - frame < aligned.size(); ++i) {
            aligned[i - frame] = sent[i];
        }
        return aligned;
    }

    LoopbackAudio& audio;
    std::vector<std::pair<int, double>> taps;
    std::unique_ptr<IAudioSink> sink;
    std::unique_ptr<IAudioSource> source;
    std::vector<double> played;
    std::vector<double> microphone;
    std::vector<double> sent;
};

QString measured(double value)
{
    return QString::number(value, 'f', 2);
}
} // namespace

class TestOpenAL : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theCancellerHearsTheLatencyOfTheOutput();
    void aChatSoundDuringACallIsTakenOut_data();
    void aChatSoundDuringACallIsTakenOut();
    void aLoopingToneGoesRound();
    void theLatencyOfTheOutputIsRead();
    void theGainOfTheSettingsGoesBeforeTheAgc();
    void noiseAndLevelWorkWithTheEchoCancellerOff();
    void aCallSinkKeepsItsTargetQueued();
    void theThresholdSendsAWordWhole();
    void theMicrophoneTicksOnlyWithAListener();
    void aCallTicksWithoutAMicrophone();
    void aSecondCallRightAfterTheFirstTicks();
    void anotherMicrophoneKeepsTheTicksOfItsListener();
    void aChatSoundTicksUntilItEnds();
    void theTimersFollowTheTicks();
    void aSinkThatGoesAfterItsDeviceIsForgotten();
    void aSoundEndsWithItsDevice();
    void theOutputClosesWithTheLastSinkOfIt();
    void aMicrophoneGoesAfterTheFrameItIsGiven();
};

void TestOpenAL::initTestCase()
{
    Q_INIT_RESOURCE(audio_res);
    if (!LoopbackAudio::available()) {
        QSKIP("OpenAL has no loopback device (ALC_SOFT_loopback)");
    }
}

void TestOpenAL::theCancellerHearsTheLatencyOfTheOutput()
{
    // The device plays a sample 450 ms after OpenAL mixes it and says 430: past the 400 ms of the
    // filter's tail, unless the canceller puts the far end where the device plays it.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    audio.reportedLatency = 430 * rate / 1000;
    Call call(audio, 450, 0.5);
    QVERIFY(call.ready());
    const std::vector<double> far = speech(10 * rate, 11, 4000);
    call.run(far, [](int) {});
    const std::vector<double> out = call.out();
    const double echoDown = decibels(power(call.microphone, 6 * rate, 10 * rate - frame)
                                     / power(out, 6 * rate, 10 * rate - frame));
    qInfo("echo down %s dB", qPrintable(measured(echoDown)));
    QVERIFY2(echoDown > 20, qPrintable(measured(echoDown)));
}

void TestOpenAL::aChatSoundDuringACallIsTakenOut_data()
{
    // Every set of chat sounds (docs/SOUNDS.md, rule 15): the canceller hears what the sink plays.
    QTest::addColumn<QString>("set");
    for (const QString& set :
         {QStringLiteral("drops"), QStringLiteral("clicks"), QStringLiteral("wood"),
          QStringLiteral("paper"), QStringLiteral("bubbles")}) {
        QTest::newRow(qPrintable(set)) << set;
    }
}

void TestOpenAL::aChatSoundDuringACallIsTakenOut()
{
    // The far end talks for 6 s, then is still while a message comes in once a second: the sound of
    // it from the speakers goes back to the far end unless the canceller hears it too.
    QFETCH(QString, set);
    FakeAudioSettings settings;
    settings.soundSet = set;
    LoopbackAudio audio(settings);
    audio.reportedLatency = 40 * rate / 1000;
    Call call(audio, 60, 0.5);
    QVERIFY(call.ready());
    std::unique_ptr<IAudioSink> chat = audio.makeSink();
    QVERIFY(chat);
    std::vector<double> far = speech(11 * rate, 21, 4000);
    std::fill(far.begin() + 6 * rate, far.end(), 0.0);
    const int framesPerSecond = rate / frame;
    std::vector<int> sounds;
    call.run(far, [&chat, &sounds, &settings](int index) {
        if (index >= 6 * framesPerSecond && index % framesPerSecond == framesPerSecond / 2) {
            chat->playMono16Sound(IAudioSink::Sound::MessageIn, settings.getSoundSet());
            sounds.push_back(index * frame);
        }
    });
    const std::vector<double> out = call.out();
    double mic = 0;
    double left = 0;
    for (const int at : sounds) {
        // The sound and its echo in the room, from 60 ms on.
        mic += power(call.microphone, at, at + rate * 2 / 5);
        left += power(out, at, at + rate * 2 / 5);
    }
    const double soundDown = decibels(mic / left);
    qInfo("%d sounds; their echo down %s dB", static_cast<int>(sounds.size()),
          qPrintable(measured(soundDown)));
    QVERIFY(sounds.size() >= 4);
    QVERIFY2(soundDown > 15, qPrintable(measured(soundDown)));
}

void TestOpenAL::aLoopingToneGoesRound()
{
    // A second call rings while one goes on: its tone of 4 s loops (Widget::refreshCallTone). Its
    // echo goes in its second round as in its first.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    audio.reportedLatency = 40 * rate / 1000;
    Call call(audio, 60, 0.5);
    QVERIFY(call.ready());
    std::unique_ptr<IAudioSink> tone = audio.makeSink();
    QVERIFY(tone);
    std::vector<double> far = speech(12 * rate, 31, 4000);
    std::fill(far.begin() + 5 * rate, far.end(), 0.0);
    const int start = 5 * rate / frame;
    call.run(far, [&tone](int index) {
        if (index == start) {
            tone->playMono16Sound(IAudioSink::Sound::CallWaiting, QString());
            tone->startLoop();
        }
    });
    const std::vector<double> out = call.out();
    const int first = start * frame;
    const int second = first + 4 * rate;
    const double firstDown = decibels(power(call.microphone, first + rate / 5, second)
                                      / power(out, first + rate / 5, second));
    const double secondDown = decibels(power(call.microphone, second, second + 2 * rate - frame)
                                       / power(out, second, second + 2 * rate - frame));
    qInfo("the tone's echo down %s dB in its first round, %s dB in its second",
          qPrintable(measured(firstDown)), qPrintable(measured(secondDown)));
    QVERIFY2(firstDown > 15, qPrintable(measured(firstDown)));
    QVERIFY2(secondDown > 15, qPrintable(measured(secondDown)));
    tone->stopLoop();
}

void TestOpenAL::theLatencyOfTheOutputIsRead()
{
    // OpenAL Soft says the latency of its devices (ALC_SOFT_device_clock); what it says is a
    // latency, not a stray number.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSink> sink = audio.makeSink();
    QVERIFY(sink);
    QVERIFY(audio.readsDeviceClock());
    const int64_t latency = audio.baseLatency();
    qInfo("the loopback device says %lld samples", static_cast<long long>(latency));
    QVERIFY(latency >= 0);
    QVERIFY(latency < rate);
}

void TestOpenAL::theGainOfTheSettingsGoesBeforeTheAgc()
{
    // KHANDAQ (calls audio, 30.11.2026): the near end speaks into a call while the other side is
    // still, with the gain of the settings at 0 and at +12 dB. The AGC brings both to its loudness;
    // the gain went after it before, and took the call 12 dB over.
    std::vector<double> loudnessOut;
    for (const qreal gainDb : {0.0, 12.0}) {
        FakeAudioSettings settings;
        settings.gainDb = gainDb;
        LoopbackAudio audio(settings);
        audio.reportedLatency = 40 * rate / 1000;
        Call call(audio, 60, 0.5);
        QVERIFY(call.ready());
        call.near = speech(10 * rate, 51, 1000);
        std::fill(call.near.begin(), call.near.begin() + rate, 0.0);
        call.run(std::vector<double>(10 * rate, 0.0), [](int) {});
        loudnessOut.push_back(loudness(call.out(), 5 * rate, 10 * rate - frame));
        qInfo("gain %s dB: the call goes out at %s LUFS (%s in)", qPrintable(measured(gainDb)),
              qPrintable(measured(loudnessOut.back())),
              qPrintable(measured(loudness(call.microphone, 5 * rate, 10 * rate - frame))));
    }
    QVERIFY2(std::fabs(loudnessOut[1] - loudnessOut[0]) < 3,
             qPrintable(measured(loudnessOut[1] - loudnessOut[0])));
}

void TestOpenAL::noiseAndLevelWorkWithTheEchoCancellerOff()
{
    // KHANDAQ (calls, CALL-05): with Echo cancellation off, a call's microphone went out as it came:
    // the noise reduction and the level went with the echo canceller. Now each follows its row: a fan
    // goes down with Noise reduction on, a quiet voice comes up with the level on, and with all three
    // off the microphone goes as it is.
    const int samples = 10 * rate;
    std::vector<double> near = speech(samples, 77, 260);
    std::fill(near.begin(), near.begin() + 6 * rate, 0.0);
    Random random(9);
    std::vector<double> fanAndVoice(near.size());
    double hum = 0;
    for (size_t i = 0; i < fanAndVoice.size(); ++i) {
        hum = 0.9 * hum + 0.1 * random.next();
        fanAndVoice[i] = near[i] + 1700 * hum;
    }
    struct Rows
    {
        bool noise;
        bool level;
    };
    std::vector<double> fanDown;
    std::vector<double> voiceUp;
    for (const Rows rows : {Rows{true, false}, Rows{false, true}, Rows{false, false}}) {
        FakeAudioSettings settings;
        settings.echo = false;
        settings.noise = rows.noise;
        settings.level = rows.level;
        LoopbackAudio audio(settings);
        audio.reportedLatency = 40 * rate / 1000;
        Call call(audio, 60, 0.0);
        QVERIFY(call.ready());
        call.near = rows.noise ? fanAndVoice : near;
        call.run(std::vector<double>(samples, 0.0), [](int) {});
        const std::vector<double> out = call.out();
        fanDown.push_back(rows.noise ? decibels(power(call.microphone, 3 * rate, 6 * rate)
                                                / (power(out, 3 * rate, 6 * rate) + 1e-12))
                                     : 0.0);
        voiceUp.push_back(loudness(out, 7 * rate, samples - frame)
                          - loudness(call.microphone, 7 * rate, samples - frame));
        qInfo("echo off, noise %d, level %d: the fan down %s dB, the voice up %s LU", rows.noise ? 1 : 0,
              rows.level ? 1 : 0, qPrintable(measured(fanDown.back())),
              qPrintable(measured(voiceUp.back())));
    }
    QVERIFY2(fanDown[0] > 10, qPrintable(measured(fanDown[0])));
    QVERIFY2(voiceUp[1] > 6, qPrintable(measured(voiceUp[1])));
    QVERIFY2(std::fabs(voiceUp[2]) < 1, qPrintable(measured(voiceUp[2])));
}

void TestOpenAL::aCallSinkKeepsItsTargetQueued()
{
    // KHANDAQ (calls audio, 30.11.2026): the playout buffer between toxav and OpenAL. A call's
    // first frame waits for the target (40 ms on a steady network), and starts once it waited that
    // long, though no frame comes after it. The burst after a stall then leaves 300 ms queued: the
    // speech plays whole, and the pause after it takes the queue back to the target.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSink> sink = audio.makeCallSink();
    QVERIFY(sink);
    const std::vector<int16_t> loud = pcm(speech(frame, 41, 4000), 0, frame);
    const std::vector<int16_t> quiet(static_cast<size_t>(frame), 0);

    sink->playAudioBuffer(loud.data(), frame, 1, rate);
    QCOMPARE(audio.pendingBuffers(*sink), 0);
    audio.render(frame);
    audio.step();
    QCOMPARE(audio.pendingBuffers(*sink), 0);
    audio.render(frame);
    audio.step();
    QCOMPARE(audio.pendingBuffers(*sink), 1);

    // On time for 8 s, and the source never runs dry; then the network stands still for 300 ms, and
    // what it held comes at once.
    int dry = 0;
    for (int i = 0; i < 400; ++i) {
        sink->playAudioBuffer(loud.data(), frame, 1, rate);
        audio.render(frame);
        audio.step();
        dry += audio.pendingBuffers(*sink) == 0 ? 1 : 0;
    }
    QCOMPARE(dry, 0);
    for (int i = 0; i < 15; ++i) {
        audio.render(frame);
        audio.step();
    }
    for (int i = 0; i < 15; ++i) {
        sink->playAudioBuffer(loud.data(), frame, 1, rate);
    }
    int least = 16;
    for (int i = 0; i < 100; ++i) {
        sink->playAudioBuffer(loud.data(), frame, 1, rate);
        audio.render(frame);
        audio.step();
        least = std::min(least, audio.pendingBuffers(*sink));
    }
    qInfo("queued through the speech after the burst: %d buffers at least", least);
    QVERIFY2(least >= 12, qPrintable(QString::number(least)));
    for (int i = 0; i < 150; ++i) {
        sink->playAudioBuffer(quiet.data(), frame, 1, rate);
        audio.render(frame);
        audio.step();
    }
    const int left = audio.pendingBuffers(*sink);
    qInfo("queued after the pause: %d buffers", left);
    QVERIFY2(left <= 4, qPrintable(QString::number(left)));
    QVERIFY(left >= 1);
}

void TestOpenAL::theThresholdSendsAWordWhole()
{
    // KHANDAQ (calls audio, 30.11.2026): with the threshold of the microphone at 5 %, a word comes
    // after a second of silence, its first 3 frames under the threshold. A call gets the 5 frames
    // before its first loud one (its soft start among them) first, then the word, then 300 ms of
    // what follows; a voice note gets every frame, once. Before, the call lost the start of the
    // word and got 250 ms after it, by a timer.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSource> call = audio.makeSource();
    std::unique_ptr<IAudioSource> note = audio.makeSource();
    QVERIFY(call && note);
    note->setEveryFrame(true);
    audio.setInputThreshold(0.05);
    std::vector<int> toCall;
    std::vector<int> toNote;
    QObject::connect(
        call.get(), &IAudioSource::frameAvailable, call.get(),
        [&toCall](const int16_t* pcm, size_t, uint8_t, uint32_t) { toCall.push_back(pcm[0]); },
        Qt::DirectConnection);
    QObject::connect(
        note.get(), &IAudioSource::frameAvailable, note.get(),
        [&toNote](const int16_t* pcm, size_t, uint8_t, uint32_t) { toNote.push_back(pcm[0]); },
        Qt::DirectConnection);
    const int silent = 0;
    const int soft = 500;
    const int loud = 3000;
    std::vector<int> levels(50, silent);
    levels.insert(levels.end(), 3, soft);
    levels.insert(levels.end(), 20, loud);
    levels.insert(levels.end(), 30, silent);
    for (const int level : levels) {
        audio.hear(std::vector<int16_t>(static_cast<size_t>(frame), static_cast<int16_t>(level)));
        audio.step();
    }
    std::vector<int> word{silent, silent, soft, soft, soft};
    word.insert(word.end(), 20, loud);
    word.insert(word.end(), 15, silent);
    QCOMPARE(toCall, word);
    QCOMPARE(toNote, levels);
}

// KHANDAQ (power, 01.12.2026): the audio thread ticks only while there is audio.

void TestOpenAL::theMicrophoneTicksOnlyWithAListener()
{
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    QVERIFY(!audio.wantsCaptureTicks());
    QVERIFY(!audio.wantsSoundTicks());
    std::unique_ptr<IAudioSource> call = audio.makeSource();
    QVERIFY(call);
    QVERIFY(audio.wantsCaptureTicks());
    std::unique_ptr<IAudioSource> note = audio.makeSource();
    QVERIFY(note);
    call.reset();
    QVERIFY(audio.wantsCaptureTicks());
    note.reset();
    QVERIFY(!audio.wantsCaptureTicks());
    // A call that rings has its sink and plays nothing: no tick for it yet.
    const std::unique_ptr<IAudioSink> ringing = audio.makeCallSink();
    QVERIFY(ringing);
    QVERIFY(!audio.wantsCaptureTicks());
}

void TestOpenAL::aCallTicksWithoutAMicrophone()
{
    // No microphone, as with one that is off or that another app holds: what the call holds at its
    // start still has to play, which the tick does (doOutput).
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSink> sink = audio.makeCallSink();
    QVERIFY(sink);
    const std::vector<int16_t> far(static_cast<size_t>(frame), 2000);
    sink->playAudioBuffer(far.data(), frame, 1, rate);
    QVERIFY(audio.wantsCaptureTicks());
    QCOMPARE(audio.pendingBuffers(*sink), 0);
    for (int i = 0; i < 20 && audio.pendingBuffers(*sink) == 0; ++i) {
        std::ignore = audio.render(frame);
        audio.step();
    }
    QVERIFY(audio.pendingBuffers(*sink) > 0);
    sink.reset();
    QVERIFY(!audio.wantsCaptureTicks());
}

void TestOpenAL::aSecondCallRightAfterTheFirstTicks()
{
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    const std::vector<int16_t> far(static_cast<size_t>(frame), 2000);
    for (int call = 0; call < 2; ++call) {
        std::unique_ptr<IAudioSink> sink = audio.makeCallSink();
        std::unique_ptr<IAudioSource> source = audio.makeSource();
        QVERIFY(sink && source);
        QVERIFY(audio.wantsCaptureTicks());
        sink->playAudioBuffer(far.data(), frame, 1, rate);
        source.reset();
        QVERIFY(audio.wantsCaptureTicks());
        sink.reset();
        QVERIFY(!audio.wantsCaptureTicks());
    }
}

void TestOpenAL::anotherMicrophoneKeepsTheTicksOfItsListener()
{
    // A call takes a new source of the new microphone as it loses the old one (ToxCallAudio).
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSource> source = audio.makeSource();
    QVERIFY(source);
    std::unique_ptr<IAudioSource> next;
    QObject::connect(
        source.get(), &IAudioSource::invalidated, source.get(),
        [&audio, &next]() { next = audio.makeSource(); }, Qt::DirectConnection);
    audio.reinitInput(QStringLiteral("another"));
    QVERIFY(next);
    QVERIFY(audio.wantsCaptureTicks());
    next.reset();
    QVERIFY(!audio.wantsCaptureTicks());
}

void TestOpenAL::aChatSoundTicksUntilItEnds()
{
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSink> chat = audio.makeSink();
    QVERIFY(chat);
    QVERIFY(!audio.wantsSoundTicks());
    QSignalSpy finished(static_cast<AlSink*>(chat.get()), &AlSink::finishedPlaying);
    chat->playMono16Sound(IAudioSink::Sound::NewMessage, QString());
    QVERIFY(audio.wantsSoundTicks());
    QVERIFY(!audio.wantsCaptureTicks());
    audio.lookForEndedSounds();
    QVERIFY(audio.wantsSoundTicks());
    // Two seconds of the device: past the end of the sound.
    for (int i = 0; i < 100; ++i) {
        std::ignore = audio.render(frame);
    }
    audio.lookForEndedSounds();
    QCOMPARE(finished.count(), 1);
    QVERIFY(!audio.wantsSoundTicks());
    // One that goes while it plays takes its ticks along.
    chat->playMono16Sound(IAudioSink::Sound::NewMessage, QString());
    QVERIFY(audio.wantsSoundTicks());
    chat.reset();
    QVERIFY(!audio.wantsSoundTicks());
}

void TestOpenAL::theTimersFollowTheTicks()
{
    using Active = std::pair<bool, bool>;
    FakeAudioSettings settings;
    LoopbackAudio audio(settings, true);
    QCOMPARE(audio.timersActive(), Active(false, false));
    std::unique_ptr<IAudioSource> source = audio.makeSource();
    QVERIFY(source);
    QCOMPARE(audio.timersActive(), Active(true, false));
    // The timer reads the microphone by itself: a frame of it comes.
    std::atomic<int> heard{0};
    QObject::connect(
        source.get(), &IAudioSource::volumeAvailable, source.get(), [&heard](qreal) { ++heard; },
        Qt::DirectConnection);
    audio.hear(std::vector<int16_t>(static_cast<size_t>(frame), 3000));
    QTRY_VERIFY(heard > 0);
    source.reset();
    QCOMPARE(audio.timersActive(), Active(false, false));
    std::unique_ptr<IAudioSink> chat = audio.makeSink();
    QVERIFY(chat);
    chat->playMono16Sound(IAudioSink::Sound::NewMessage, QString());
    QCOMPARE(audio.timersActive(), Active(false, true));
    chat.reset();
    QCOMPARE(audio.timersActive(), Active(false, false));
}

// 01.12.2026: another output device while a chat sound plays.

void TestOpenAL::aSinkThatGoesAfterItsDeviceIsForgotten()
{
    // As AVForm does when another device is chosen while the test sound plays: the device goes, and
    // the sink with it, before the backend looks for the sounds that ended.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSink> sink = audio.makeSink();
    QVERIFY(sink);
    sink->playMono16Sound(IAudioSink::Sound::Test, QString());
    QCOMPARE(audio.sinksWithASound(), size_t{1});
    QVERIFY(audio.reinitOutput(QStringLiteral("another")));
    QVERIFY(!*sink);
    sink = audio.makeSink();
    QVERIFY(sink);
    QCOMPARE(audio.sinksWithASound(), size_t{0});
    QVERIFY(!audio.wantsSoundTicks());
    audio.lookForEndedSounds();
    // The new one plays and ends as any other.
    QSignalSpy finished(static_cast<AlSink*>(sink.get()), &AlSink::finishedPlaying);
    sink->playMono16Sound(IAudioSink::Sound::Test, QString());
    QCOMPARE(audio.sinksWithASound(), size_t{1});
    for (int i = 0; i < 100; ++i) {
        std::ignore = audio.render(frame);
    }
    audio.lookForEndedSounds();
    QCOMPARE(finished.count(), 1);
    QCOMPARE(audio.sinksWithASound(), size_t{0});
}

void TestOpenAL::aSoundEndsWithItsDevice()
{
    // Widget lets its sink of the notifications go when the sound ended: one that lost its device
    // is told so too, or no notification sounds after. The new device numbers its sources from the
    // start, so a sink that plays there may have the number of the one that went.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSink> notification = audio.makeSink();
    QVERIFY(notification);
    QSignalSpy finished(static_cast<AlSink*>(notification.get()), &AlSink::finishedPlaying);
    notification->playMono16Sound(IAudioSink::Sound::NewMessage, QString());
    QVERIFY(audio.reinitOutput(QStringLiteral("another")));
    std::unique_ptr<IAudioSink> tone = audio.makeSink();
    QVERIFY(tone);
    QSignalSpy toneFinished(static_cast<AlSink*>(tone.get()), &AlSink::finishedPlaying);
    tone->playMono16Sound(IAudioSink::Sound::IncomingCall, QString());
    tone->startLoop();
    QVERIFY(audio.wantsSoundTicks());
    audio.lookForEndedSounds();
    QCOMPARE(finished.count(), 1);
    QCOMPARE(toneFinished.count(), 0);
    QCOMPARE(audio.sinksWithASound(), size_t{1});
    audio.lookForEndedSounds();
    QCOMPARE(finished.count(), 1);
    notification.reset();
    QCOMPARE(audio.sinksWithASound(), size_t{1});
    tone.reset();
    QCOMPARE(audio.sinksWithASound(), size_t{0});
    QVERIFY(!audio.wantsSoundTicks());
}

void TestOpenAL::theOutputClosesWithTheLastSinkOfIt()
{
    // A sink of the device that went does not keep the new one open.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSink> gone = audio.makeSink();
    QVERIFY(gone);
    gone->playMono16Sound(IAudioSink::Sound::NewMessage, QString());
    QVERIFY(audio.reinitOutput(QStringLiteral("another")));
    std::unique_ptr<IAudioSink> sink = audio.makeSink();
    QVERIFY(sink);
    QVERIFY(audio.isOutputReady());
    sink.reset();
    QVERIFY(!audio.isOutputReady());
    // And its end, told with no device open, reaches nothing of OpenAL.
    QSignalSpy finished(static_cast<AlSink*>(gone.get()), &AlSink::finishedPlaying);
    audio.lookForEndedSounds();
    QCOMPARE(finished.count(), 1);
    QVERIFY(!audio.wantsSoundTicks());
    gone.reset();
    sink = audio.makeSink();
    QVERIFY(sink && audio.isOutputReady());
}

QTEST_GUILESS_MAIN(TestOpenAL)
void TestOpenAL::aMicrophoneGoesAfterTheFrameItIsGiven()
{
    // KHANDAQ (calls, 04.12.2026): the audio thread gives a frame to each microphone with the
    // backend's lock held (doAudio), and a microphone leaves the backend under that lock
    // (destroySource): one that goes on another thread while its frame is being given, as a call's
    // at a hang-up, goes only once the frame was taken, and no frame comes to it after. A call's
    // Microphone (ToxCallAudio) lets its source go before itself, so the audio thread never posts a
    // frame to a call that went.
    FakeAudioSettings settings;
    LoopbackAudio audio(settings);
    std::unique_ptr<IAudioSource> source = audio.makeSource();
    QVERIFY(source);
    source->setEveryFrame(true);
    std::atomic<bool> giving{false};
    std::atomic<bool> given{false};
    std::atomic<int> frames{0};
    QObject::connect(
        source.get(), &IAudioSource::frameAvailable, source.get(),
        [&giving, &given, &frames](const int16_t*, size_t, uint8_t, uint32_t) {
            ++frames;
            giving = true;
            std::this_thread::sleep_for(std::chrono::milliseconds(300));
            given = true;
        },
        Qt::DirectConnection);
    audio.hear(std::vector<int16_t>(static_cast<size_t>(frame), 3000));
    std::thread audioThread([&audio]() { audio.step(); });
    const bool started = QTest::qWaitFor([&giving]() { return giving.load(); }, 5000);
    if (started) {
        source.reset();
    }
    const bool taken = given;
    audioThread.join();
    QVERIFY(started);
    QVERIFY2(taken, "the microphone went while its frame was being given");
    QCOMPARE(frames.load(), 1);
}

#include "openal_test.moc"
