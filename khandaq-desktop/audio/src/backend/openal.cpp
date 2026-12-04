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

#include "openal.h"
#include "echocanceller.h"

#include "audio/iaudiosettings.h"

#include <QDebug>
#include <QFile>
#include <QMutexLocker>
#include <QPointer>
#include <QThread>
#include <QWaitCondition>
#include <QtMath>

#include <algorithm>
#include <cassert>
#include <cmath>

namespace {
void applyGain(int16_t* buffer, uint32_t bufferSize, qreal gainFactor)
{
    for (quint32 i = 0; i < bufferSize; ++i) {
        // gain amplification with clipping to 16-bit boundaries
        buffer[i] =
            qBound<int16_t>(std::numeric_limits<int16_t>::min(), qRound(buffer[i] * gainFactor),
                            std::numeric_limits<int16_t>::max());
    }
}

/** KHANDAQ (calls audio, 30.11.2026): the RMS of a frame, 1 at full scale. */
double frameLevel(const int16_t* data, size_t count)
{
    if (count == 0) {
        return 0;
    }
    double sum = 0;
    for (size_t i = 0; i < count; ++i) {
        sum += static_cast<double>(data[i]) * data[i];
    }
    return std::sqrt(sum / static_cast<double>(count)) / 32768.0;
}

/**
 * @class OpenAL
 * @brief Provides the OpenAL audio backend
 *
 * @var BUFFER_COUNT
 * @brief Number of buffers to use per audio source
 *
 * @var AUDIO_CHANNELS
 * @brief Ideally, we'd auto-detect, but that's a sane default
 */

const unsigned int BUFFER_COUNT = 16;
const uint32_t AUDIO_CHANNELS = 2;
/**
 * KHANDAQ (parity 28.11.2026, calls #240): how long after the speakers play a sound its echo still
 * comes to the microphone: the output and capture delays of the devices (some 30 to 150 ms with
 * OpenAL Soft) and the reflections of a room that count.
 */
const int ECHO_TAIL_MS = 400;
/**
 * KHANDAQ (calls audio, 30.11.2026): how far ahead of where a chat sound plays the echo canceller
 * has it: past the frame the capture gives next, while the capture is read every 10 ms.
 */
const int64_t CHAT_SOUND_AHEAD_MS = 80;
} // namespace

constexpr qreal OpenAL::minInGain;
constexpr qreal OpenAL::maxInGain;

OpenAL::OpenAL(IAudioSettings& _settings)
    : settings{_settings}
    , audioThread{new QThread}
{
    // initialize OpenAL error stack
    alGetError();
    alcGetError(nullptr);
    playoutClock.start();

    echoCancellation = settings.getEchoCancellation();
    settings.connectTo_echoCancellationChanged(this,
                                              [this](bool enabled) { setEchoCancellation(enabled); });
    noiseReduction = settings.getNoiseReduction();
    settings.connectTo_noiseReductionChanged(this,
                                            [this](bool enabled) { setNoiseReduction(enabled); });
    autoMicLevel = settings.getAutoMicLevel();
    settings.connectTo_autoMicLevelChanged(this,
                                          [this](bool enabled) { setAutoMicLevel(enabled); });

    audioThread->setObjectName("qTox Audio");
    QObject::connect(audioThread, &QThread::finished, &captureTimer, &QTimer::stop);
    QObject::connect(audioThread, &QThread::finished, &cleanupTimer, &QTimer::stop);
    QObject::connect(audioThread, &QThread::finished, audioThread, &QThread::deleteLater);

    moveToThread(audioThread);

    connect(&captureTimer, &QTimer::timeout, this, &OpenAL::doAudio);
    captureTimer.setInterval(AUDIO_FRAME_DURATION / 2);
    captureTimer.setSingleShot(false);
    captureTimer.moveToThread(audioThread);

    cleanupTimer.setInterval(1000);
    cleanupTimer.setSingleShot(false);
    connect(&cleanupTimer, &QTimer::timeout, this, &OpenAL::cleanupSound);
    cleanupTimer.moveToThread(audioThread);

    audioThread->start();
}

OpenAL::~OpenAL()
{
    audioThread->exit();
    audioThread->wait();
    cleanupInput();
    cleanupOutput();
}

void OpenAL::checkAlError() noexcept
{
    const ALenum al_err = alGetError();
    if (al_err != AL_NO_ERROR)
        qWarning("OpenAL error: %d", al_err);
}

void OpenAL::checkAlcError(ALCdevice* device) noexcept
{
    const ALCenum alc_err = alcGetError(device);
    if (alc_err)
        qWarning("OpenAL error: %d", alc_err);
}

/**
 * @brief Set the master output volume.
 *
 * @param[in] volume   the master volume (between 0 and 1)
 */
void OpenAL::setOutputVolume(qreal volume)
{
    QMutexLocker locker(&audioLock);

    volume = std::max(0.0, std::min(volume, 1.0));

    alListenerf(AL_GAIN, static_cast<ALfloat>(volume));
    checkAlError();
}

/**
 * @brief The minimum gain value for an input device.
 *
 * @return minimum gain value in dB
 */
qreal OpenAL::minInputGain() const
{
    QMutexLocker locker(&audioLock);
    return minInGain;
}

/**
 * @brief The maximum gain value for an input device.
 *
 * @return maximum gain value in dB
 */
qreal OpenAL::maxInputGain() const
{
    QMutexLocker locker(&audioLock);
    return maxInGain;
}

/**
 * @brief The minimum threshold value for an input device.
 *
 * @return minimum normalized threshold
 */
qreal OpenAL::minInputThreshold() const
{
    QMutexLocker locker(&audioLock);
    return minInThreshold;
}

/**
 * @brief The maximum normalized threshold value for an input device.
 *
 * @return maximum normalized threshold
 */
qreal OpenAL::maxInputThreshold() const
{
    QMutexLocker locker(&audioLock);
    return maxInThreshold;
}

void OpenAL::reinitInput(const QString& inDevDesc)
{
    QMutexLocker locker(&audioLock);

    const auto bakSources = sources;
    sources.clear();

    cleanupInput();
    initInput(inDevDesc);
    // KHANDAQ (parity 28.11.2026, calls #240): another microphone hears the speakers its own way.
    if (!callSources.empty()) {
        restartEchoCanceller();
    }
    updateTicks();

    locker.unlock();
    // this must happen outside `audioLock`, to avoid a deadlock when
    // a slot on AlSource::invalidate tries to create a new source immedeately.
    for (auto& source : bakSources) {
        source->kill();
    }
}

bool OpenAL::reinitOutput(const QString& outDevDesc)
{
    QMutexLocker locker(&audioLock);

    const auto bakSinks = sinks;

    sinks.clear();
    // KHANDAQ (parity 28.11.2026, calls #240): the sources go with the device, and a call makes its
    // sinks again on the new one.
    while (!callSources.empty()) {
        removeCallSource(callSources.begin()->first);
    }
    callSinks.clear();
    while (!chatSounds.empty()) {
        forgetChatSound(chatSounds.begin()->first);
    }

    cleanupOutput();
    const bool result = initOutput(outDevDesc);
    updateTicks();

    locker.unlock();
    // this must happen outside `audioLock`, to avoid a deadlock when
    // a slot on AlSink::invalidate tries to create a new source immedeately.
    for (auto& sink : bakSinks) {
        sink->kill();
    }

    return result;
}

/**
 * @brief Allocates ressources for a new audio output
 * @return AudioSink on success, nullptr on failure
 */
std::unique_ptr<IAudioSink> OpenAL::makeSink()
{
    return newSink(false);
}

/**
 * @brief Allocates ressources for the audio output of the other side of a call: the echo canceller
 *        takes what it plays out of the microphone.
 * @return AudioSink on success, nullptr on failure
 */
std::unique_ptr<IAudioSink> OpenAL::makeCallSink()
{
    return newSink(true);
}

std::unique_ptr<IAudioSink> OpenAL::newSink(bool call)
{
    QMutexLocker locker(&audioLock);

    if (!autoInitOutput()) {
        qWarning("Failed to subscribe to audio output device.");
        return {};
    }

    ALuint sid;
    alGenSources(1, &sid);

    auto const sink = new AlSink(*this, sid);
    if (sink == nullptr) {
        return {};
    }

    sinks.insert(sink);
    if (call) {
        callSinks.insert(sid);
    }
    qDebug() << "Audio source" << sid << "created. Sources active:" << sinks.size();

    return std::unique_ptr<IAudioSink>{sink};
}

/**
 * @brief Must be called by the destructor of AlSink to remove the internal ressources.
 *        If no sinks are opened, the output is closed afterwards.
 * @param sink Audio sink to remove.
 */
void OpenAL::destroySink(AlSink& sink)
{
    QMutexLocker locker(&audioLock);

    soundSinks.erase(&sink);
    if (sinks.erase(&sink) == 0) {
        // Its source went with the device (reinitOutput): the number may be another's by now.
        qWarning() << "Destroying non-existent sink";
        updateTicks();
        return;
    }

    const uint sid = sink.getSourceId();
    removeCallSource(sid);
    callSinks.erase(sid);
    callPlayouts.erase(sid);
    forgetChatSound(sid);

    if (alIsSource(sid)) {
        // stop playing, marks all buffers as processed
        alSourceStop(sid);
        cleanupBuffers(sid);
        qDebug() << "Audio source" << sid << "deleted. Sources active:" << sinks.size();
    } else {
        qWarning() << "Trying to delete invalid audio source" << sid;
    }

    if (sinks.empty()) {
        cleanupOutput();
    }
    updateTicks();
}

/**
 * @brief Must be called by the destructor of an AlSink whose device went (AlSink::kill): its source
 *        went with it, but the sound it played may not have been told to have ended yet
 *        (cleanupSound).
 */
void OpenAL::forgetSink(AlSink& sink)
{
    QMutexLocker locker(&audioLock);
    soundSinks.erase(&sink);
    updateTicks();
}

/**
 * @brief Subscribe to capture sound from the opened input device.
 *
 * If the input device is not open, it will be opened before capturing.
 */
std::unique_ptr<IAudioSource> OpenAL::makeSource()
{
    QMutexLocker locker(&audioLock);

    if (!autoInitInput()) {
        qWarning("Failed to subscribe to audio input device.");
        return {};
    }

    auto const source = new AlSource(*this);
    if (source == nullptr) {
        return {};
    }

    sources.insert(source);
    updateTicks();

    qDebug() << "Subscribed to audio input device [" << sources.size() << "subscriptions ]";

    return std::unique_ptr<IAudioSource>{source};
}

/**
 * @brief Unsubscribe from capturing from an opened input device.
 *
 * If the input device has no more subscriptions, it will be closed.
 */
void OpenAL::destroySource(AlSource& source)
{
    QMutexLocker locker(&audioLock);

    const auto s = sources.find(&source);
    if (s == sources.end()) {
        qWarning() << "Destroyed non-existent source";
        return;
    }

    sources.erase(s);

    qDebug() << "Unsubscribed from audio input device [" << sources.size() << "subscriptions left ]";

    if (sources.empty()) {
        cleanupInput();
    }
    updateTicks();
}

/**
 * @brief Initialize audio input device, if not initialized.
 *
 * @return true, if device was initialized; false otherwise
 */
bool OpenAL::autoInitInput()
{
    return alInDev ? true : initInput(settings.getInDev());
}

/**
 * @brief Initialize audio output device, if not initialized.
 *
 * @return true, if device was initialized; false otherwise
 */
bool OpenAL::autoInitOutput()
{
    return alOutDev ? true : initOutput(settings.getOutDev());
}

bool OpenAL::initInput(const QString& deviceName)
{
    return initInput(deviceName, AUDIO_CHANNELS);
}

bool OpenAL::initInput(const QString& deviceName, uint32_t channels)
{
    if (!settings.getAudioInDevEnabled()) {
        return false;
    }

    qDebug() << "Opening audio input" << deviceName;
    assert(!alInDev);

    // TODO: Try to actually detect if our audio source is stereo
    inputChannels = channels;
    int stereoFlag = inputChannels == 1 ? AL_FORMAT_MONO16 : AL_FORMAT_STEREO16;
    const int bytesPerSample = 2;
    const int safetyFactor = 2; // internal OpenAL ring buffer. must be larger than our inputBuffer
                                // to avoid the ring from overwriting itself between captures.
    AUDIO_FRAME_SAMPLE_COUNT_TOTAL = AUDIO_FRAME_SAMPLE_COUNT_PER_CHANNEL * inputChannels;
    const ALCsizei ringBufSize = AUDIO_FRAME_SAMPLE_COUNT_TOTAL * bytesPerSample * safetyFactor;

    const QByteArray qDevName = deviceName.toUtf8();
    const ALchar* tmpDevName = qDevName.isEmpty() ? nullptr : qDevName.constData();
    alInDev = alcCaptureOpenDevice(tmpDevName, AUDIO_SAMPLE_RATE, stereoFlag, ringBufSize);

    // Restart the capture if necessary
    if (!alInDev) {
        qWarning() << "Failed to initialize audio input device:" << deviceName;
        return false;
    }

    inputBuffer = new int16_t[AUDIO_FRAME_SAMPLE_COUNT_TOTAL];
    setInputGain(settings.getAudioInGainDecibel());
    setInputThreshold(settings.getAudioThreshold());

    qDebug() << "Opened audio input" << deviceName;
    alcCaptureStart(alInDev);

    return true;
}

/**
 * @brief Open an audio output device
 */
bool OpenAL::initOutput(const QString& deviceName)
{
    // there should be no sinks when initializing the output
    assert(sinks.size() == 0);

    outputInitialized = false;
    if (!settings.getAudioOutDevEnabled())
        return false;

    qDebug() << "Opening audio output" << deviceName;
    assert(!alOutDev);

    const QByteArray qDevName = deviceName.toUtf8();
    const ALchar* tmpDevName = qDevName.isEmpty() ? nullptr : qDevName.constData();
    alOutDev = alcOpenDevice(tmpDevName);

    if (!alOutDev) {
        qWarning() << "Cannot open audio output device" << deviceName;
        return false;
    }

    qDebug() << "Opened audio output" << deviceName;
    alOutContext = alcCreateContext(alOutDev, nullptr);
    checkAlcError(alOutDev);

    if (!alcMakeContextCurrent(alOutContext)) {
        qWarning() << "Cannot create audio output context";
        return false;
    }

    // init master volume
    alListenerf(AL_GAIN, settings.getOutVolume() * 0.01f);
    checkAlError();

    findDeviceClock();

    outputInitialized = true;
    return true;
}

/**
 * @brief Play a 48kHz mono 16bit PCM sound
 */
void OpenAL::playMono16Sound(AlSink& sink, const IAudioSink::Sound& sound, const QString& set)
{
    const uint sourceId = sink.getSourceId();
    QFile sndFile(IAudioSink::getSound(sound, set));
    if (!sndFile.exists()) {
        qDebug() << "Trying to open non-existent sound file";
        return;
    }

    sndFile.open(QIODevice::ReadOnly);
    const QByteArray data{sndFile.readAll()};
    if (data.isEmpty()) {
        qDebug() << "Sound file contained no data";
        return;
    }

    QMutexLocker locker(&audioLock);

    // interrupt possibly playing sound, we don't buffer here
    alSourceStop(sourceId);

    ALint processed = 0;
    alGetSourcei(sourceId, AL_BUFFERS_PROCESSED, &processed);
    alSourcei(sourceId, AL_LOOPING, AL_FALSE);

    ALuint bufid;
    if (processed == 0) {
        // create new buffer
        alGenBuffers(1, &bufid);
    } else {
        // we only reserve space for one buffer
        assert(processed == 1);
        // unqueue all processed buffers
        alSourceUnqueueBuffers(sourceId, processed, &bufid);
    }

    alBufferData(bufid, AL_FORMAT_MONO16, data.constData(), data.size(), AUDIO_SAMPLE_RATE);
    alSourcei(sourceId, AL_BUFFER, bufid);
    alSourcePlay(sourceId);
    soundSinks.insert(&sink);
    updateTicks();

    // KHANDAQ (calls audio, 30.11.2026): the sound it played before stopped; a call hears this one,
    // as read from the file of its set.
    forgetChatSound(sourceId);
    chatSounds[sourceId].pcm = data;
    referenceChatSounds();
}

void OpenAL::cleanupSound()
{
    QMutexLocker locker(&audioLock);

    auto sinkIt = soundSinks.begin();
    while (sinkIt != soundSinks.end()) {
        auto sink = *sinkIt;
        // A sink that is not among the sinks lost its device (reinitOutput), and its sound ended
        // with it; its source is none now, or another sink's of the new device.
        ALint state = AL_STOPPED;
        if (sinks.count(sink) != 0) {
            alGetSourcei(sink->getSourceId(), AL_SOURCE_STATE, &state);
        }
        if (state != AL_PLAYING) {
            sinkIt = soundSinks.erase(sinkIt);
            emit sink->finishedPlaying();
        } else {
            ++sinkIt;
        }
    }
    updateTicks();
}

/**
 * KHANDAQ (power, 01.12.2026): the audio thread ticks only for something: every 10 ms while the
 * microphone has a listener or a call plays (doAudio, which starts what a call held too), and every
 * second while a chat sound plays (cleanupSound). Both ticked from the start of the app to its end,
 * a hundred times a second with nothing to do. Called with audioLock held, on any thread, after a
 * change of what it reads; the timers are the audio thread's, so they change there.
 */
void OpenAL::updateTicks()
{
    const bool capture = (alInDev && !sources.empty())
                         || (alOutDev && outputInitialized && !callPlayouts.empty());
    const bool sounds = !soundSinks.empty();
    if (capture == captureTicks && sounds == soundTicks) {
        return;
    }
    captureTicks = capture;
    soundTicks = sounds;
    QMetaObject::invokeMethod(this, &OpenAL::applyTicks, Qt::QueuedConnection);
}

void OpenAL::applyTicks()
{
    QMutexLocker locker(&audioLock);
    const auto apply = [](QTimer& timer, bool run) {
        if (run && !timer.isActive()) {
            timer.start();
        } else if (!run) {
            timer.stop();
        }
    };
    apply(captureTimer, captureTicks && timersRun);
    apply(cleanupTimer, soundTicks && timersRun);
}

void OpenAL::playAudioBuffer(uint sourceId, const int16_t* data, int samples, unsigned channels,
                             int sampleRate)
{
    assert(channels == 1 || channels == 2);
    QMutexLocker locker(&audioLock);

    if (!(alOutDev && outputInitialized))
        return;

    // KHANDAQ (calls audio, 30.11.2026): the other side of a call goes through its playout buffer.
    if (callSinks.count(sourceId) != 0) {
        playCallBuffer(sourceId, data, samples, channels, sampleRate);
        return;
    }
    queueBuffer(sourceId, data, samples, channels, sampleRate);
}

/**
 * KHANDAQ (calls audio, 30.11.2026): a frame of the other side of a call: queued, held until the
 * source has enough to start, or dropped, as its PlayoutBuffer says; and what was held starts.
 */
void OpenAL::playCallBuffer(uint sourceId, const int16_t* data, int samples, unsigned channels,
                            int sampleRate)
{
    if (!data || samples <= 0 || sampleRate <= 0) {
        return;
    }
    CallPlayout& playout = callPlayouts[sourceId];
    updateTicks();
    const int64_t now = playoutClockMs();
    const int frameMs = static_cast<int>(int64_t{samples} * 1000 / sampleRate);
    const size_t count = static_cast<size_t>(samples) * channels;
    const PlayoutBuffer::Decision decision =
        playout.buffer.arrive(now, frameMs, queuedCallMs(sourceId, sampleRate), playout.heldMs,
                              frameLevel(data, count));
    switch (decision) {
    case PlayoutBuffer::Decision::Queue:
        queueBuffer(sourceId, data, samples, channels, sampleRate);
        break;
    case PlayoutBuffer::Decision::Hold:
        playout.held.push_back(CallPlayout::Frame{std::vector<int16_t>(data, data + count), samples,
                                                  channels, sampleRate});
        playout.heldMs += frameMs;
        break;
    case PlayoutBuffer::Decision::Drop:
        break;
    }
    releaseHeld(sourceId, now);
}

/** KHANDAQ (calls audio, 30.11.2026): what the source of a call has still to play, in ms. */
int OpenAL::queuedCallMs(uint sourceId, int sampleRate)
{
    const auto call = callSources.find(sourceId);
    if (call == callSources.end()) {
        return 0;
    }
    ALint queued = 0, offset = 0, state = AL_STOPPED;
    alGetSourcei(sourceId, AL_BUFFERS_QUEUED, &queued);
    alGetSourcei(sourceId, AL_SAMPLE_OFFSET, &offset);
    alGetSourcei(sourceId, AL_SOURCE_STATE, &state);
    alGetError();
    if (state != AL_PLAYING) {
        // A source that ran dry stops: what it still lists, it played.
        return 0;
    }
    // The offset counts from the first buffer of the queue, the played ones it still holds too.
    return static_cast<int>(
        EchoCanceller::queueDelay(call->second, queued, 0, offset, 0, sampleRate, 1000));
}

/** KHANDAQ (calls audio, 30.11.2026): the frames held for a source of a call start, if it is time. */
void OpenAL::releaseHeld(uint sourceId, int64_t nowMs)
{
    const auto it = callPlayouts.find(sourceId);
    if (it == callPlayouts.end()) {
        return;
    }
    CallPlayout& playout = it->second;
    if (!playout.buffer.release(nowMs, playout.heldMs)) {
        return;
    }
    std::deque<CallPlayout::Frame> held;
    held.swap(playout.held);
    playout.heldMs = 0;
    for (const CallPlayout::Frame& frame : held) {
        queueBuffer(sourceId, frame.pcm.data(), frame.samples, frame.channels, frame.sampleRate);
    }
}

void OpenAL::queueBuffer(uint sourceId, const int16_t* data, int samples, unsigned channels,
                         int sampleRate)
{
    ALuint bufids[BUFFER_COUNT];
    ALint processed = 0, queued = 0;
    alGetSourcei(sourceId, AL_BUFFERS_PROCESSED, &processed);
    alGetSourcei(sourceId, AL_BUFFERS_QUEUED, &queued);
    alSourcei(sourceId, AL_LOOPING, AL_FALSE);

    if (processed == 0) {
        if (static_cast<ALuint>(queued) >= BUFFER_COUNT) {
            // reached limit, drop audio
            return;
        }
        // create new buffer if none got free and we're below the limit
        alGenBuffers(1, bufids);
    } else {
        // unqueue all processed buffers
        alSourceUnqueueBuffers(sourceId, processed, bufids);
        // delete all but the first buffer, reuse first for new data
        alDeleteBuffers(processed - 1, bufids + 1);
    }

    // KHANDAQ (review of #240, 29.11.2026): the sink of a call plays the call from its first buffer.
    if (callSinks.count(sourceId) != 0 && callSources.count(sourceId) == 0) {
        addCallSource(sourceId);
    }

    // KHANDAQ (parity 28.11.2026, calls #240): the buffer of a call plays after what its source still
    // has queued, and the microphone hears it then: the echo canceller learns from it there.
    const auto call = callSources.find(sourceId);
    int64_t delay = 0;
    if (call != callSources.end()) {
        ALint offset = 0;
        alGetSourcei(sourceId, AL_SAMPLE_OFFSET, &offset);
        // The microphone has heard the samples it holds since the frame it gives next.
        const ALint heard = alInDev ? capturedSamples() : 0;
        alGetError();
        // KHANDAQ (review of #240, 29.11.2026): counted out of OpenAL, where a test reaches it.
        // KHANDAQ (calls audio, 30.11.2026): and the device plays what OpenAL mixed its latency
        // later: unseen, that latency took the tail of the filter, and at 450 ms the echo went by.
        delay = EchoCanceller::queueDelay(call->second, queued, processed, offset, heard,
                                          sampleRate, static_cast<int>(AUDIO_SAMPLE_RATE))
                + outputLatency();
    }

    alBufferData(bufids[0], (channels == 1) ? AL_FORMAT_MONO16 : AL_FORMAT_STEREO16, data,
                 samples * 2 * channels, sampleRate);
    alSourceQueueBuffers(sourceId, 1, bufids);

    if (call != callSources.end() && alGetError() == AL_NO_ERROR) {
        call->second.push_back(samples);
        if (echoCancellation && echoCanceller) {
            echoCanceller->playback(sourceId, data, samples, channels, sampleRate, delay);
        }
    }

    ALint state;
    alGetSourcei(sourceId, AL_SOURCE_STATE, &state);
    if (state != AL_PLAYING) {
        alSourcePlay(sourceId);
    }
}

/**
 * @brief Close active audio input device.
 */
void OpenAL::cleanupInput()
{
    if (!alInDev)
        return;

    qDebug() << "Closing audio input";
    alcCaptureStop(alInDev);
    if (alcCaptureCloseDevice(alInDev) == ALC_TRUE) {
        alInDev = nullptr;
    } else {
        qWarning() << "Failed to close input";
    }

    delete[] inputBuffer;
    // KHANDAQ (calls audio, 30.11.2026): what the threshold held back was of this microphone.
    voiceGate.reset();
    heldBack.clear();
}

/**
 * @brief Close active audio output device
 */
void OpenAL::cleanupOutput()
{
    outputInitialized = false;
    deviceInteger64 = nullptr;
    // KHANDAQ (calls audio, 30.11.2026): what waited to play goes with the device.
    callPlayouts.clear();

    if (alOutDev) {
        if (!alcMakeContextCurrent(nullptr)) {
            qWarning("Failed to clear audio context");
        }

        alcDestroyContext(alOutContext);
        alOutContext = nullptr;

        qDebug() << "Closing audio output";
        if (alcCloseDevice(alOutDev)) {
            alOutDev = nullptr;
        } else {
            qWarning("Failed to close output");
        }
    }
}

/**
 * @brief Called by doCapture to calculate volume of the audio buffer
 *
 * @param[in] buf   the current audio buffer
 *
 * @return normalized volume between 0-1
 */
qreal OpenAL::getVolume()
{
    const quint32 samples = AUDIO_FRAME_SAMPLE_COUNT_TOTAL;
    const qreal rootTwo = 1.414213562; // sqrt(2), but sqrt is not constexpr
    // calculate volume as the root mean squared of amplitudes in the sample
    qreal sumOfSquares = 0;
    for (quint32 i = 0; i < samples; i++) {
        auto sample = static_cast<qreal>(inputBuffer[i]) / std::numeric_limits<int16_t>::max();
        sumOfSquares += std::pow(sample, 2);
    }
    const qreal rms = std::sqrt(sumOfSquares / samples);
    // our calculated normalized volume could possibly be above 1 because our RMS assumes a sinusoidal wave
    const qreal normalizedVolume = std::min(rms * rootTwo, 1.0);
    return normalizedVolume;
}

/**
 * @brief handles recording of audio frames
 */
void OpenAL::doInput()
{
    const ALint curSamples = capturedSamples();
    if (curSamples < static_cast<ALint>(AUDIO_FRAME_SAMPLE_COUNT_PER_CHANNEL)) {
        return;
    }

    // KHANDAQ (calls audio, 30.11.2026): the chat sounds that play, before the frame they echo in.
    referenceChatSounds();

    captureSamples(alInDev, inputBuffer, AUDIO_FRAME_SAMPLE_COUNT_PER_CHANNEL);

    // KHANDAQ (calls audio, 30.11.2026): the gain of the settings goes before the echo canceller,
    // whose AGC then brings a call to its loudness; after it, the gain took a call off that again.
    applyGain(inputBuffer, AUDIO_FRAME_SAMPLE_COUNT_TOTAL, gainFactor);

    // KHANDAQ (parity 28.11.2026, calls #240): while a call plays, the microphone goes without what
    // the speakers play of it; outside a call, and while one only rings, the test of the microphone
    // and a voice note get it as it is.
    // KHANDAQ (calls, CALL-05): and with its noise taken down and its level brought up, each as its
    // row says, the echo canceller on or off.
    if (processesCall()) {
        echoCanceller->capture(inputBuffer, static_cast<unsigned>(inputChannels));
    }

    auto volume = getVolume();
    // KHANDAQ (calls audio, 30.11.2026): what goes of the frame (VoiceGate): nothing while the gate
    // is closed, this frame while it is open, and the frames held back first when it opens.
    const int going = voiceGate.frame(volume, inputThreshold);
    if (!voiceGate.isOpen()) {
        volume = 0;
    }

    // NOTE(sudden6): this loop probably doesn't scale too well with many sources
    for (auto source : sources) {
        emit source->volumeAvailable(volume);
    }

    const size_t first =
        heldBack.size() - std::min(heldBack.size(), static_cast<size_t>(std::max(0, going - 1)));
    // NOTE(sudden6): this loop probably doesn't scale too well with many sources
    for (auto source : sources) {
        // KHANDAQ (0.2.60): a voice note hears the quiet frames too (IAudioSource::setEveryFrame),
        // each once: the frames held back went to it already.
        if (!source->hearsEveryFrame()) {
            if (going == 0) {
                continue;
            }
            for (size_t i = first; i < heldBack.size(); ++i) {
                const int16_t* const held = heldBack[i].data();
                emit source->frameAvailable(held, AUDIO_FRAME_SAMPLE_COUNT_PER_CHANNEL,
                                            inputChannels, AUDIO_SAMPLE_RATE);
            }
        }
        emit source->frameAvailable(inputBuffer, AUDIO_FRAME_SAMPLE_COUNT_PER_CHANNEL, inputChannels,
                                    AUDIO_SAMPLE_RATE);
    }
    holdBack(going == 0);
}

/**
 * KHANDAQ (calls audio, 30.11.2026): keeps the frame just read among the held back ones while the
 * gate is closed (as many as VoiceGate::lookbackFrames, their buffers used again), and lets them go
 * once it went.
 */
void OpenAL::holdBack(bool closed)
{
    if (!closed) {
        heldBack.clear();
        return;
    }
    std::vector<int16_t> frame;
    if (heldBack.size() >= static_cast<size_t>(VoiceGate::lookbackFrames)) {
        frame = std::move(heldBack.front());
        heldBack.pop_front();
    }
    frame.assign(inputBuffer, inputBuffer + AUDIO_FRAME_SAMPLE_COUNT_TOTAL);
    heldBack.push_back(std::move(frame));
}

/**
 * KHANDAQ (calls audio, 30.11.2026): what a source of a call held starts once it waited the target,
 * though no frame comes after it.
 */
void OpenAL::doOutput()
{
    const int64_t now = playoutClockMs();
    for (auto& entry : callPlayouts) {
        if (!entry.second.held.empty()) {
            releaseHeld(entry.first, now);
        }
    }
}

/**
 * @brief Called on the captureTimer events to capture audio
 */
void OpenAL::doAudio()
{
    QMutexLocker lock(&audioLock);

    // KHANDAQ (calls audio, 30.11.2026): the output section starts what calls held.
    if (alOutDev && outputInitialized && !callPlayouts.empty()) {
        doOutput();
    }

    // Input section
    if (alInDev && !sources.empty()) {
        doInput();
    }
}

void OpenAL::captureSamples(ALCdevice* device, int16_t* buffer, ALCsizei samples)
{
    alcCaptureSamples(device, buffer, samples);
}

/** KHANDAQ (calls audio, 30.11.2026): finds how to read the latency of the output device. */
void OpenAL::findDeviceClock()
{
    deviceInteger64 = nullptr;
    if (alcIsExtensionPresent(alOutDev, "ALC_SOFT_device_clock") != ALC_FALSE) {
        deviceInteger64 = reinterpret_cast<LPALCGETINTEGER64VSOFT>(
            alcGetProcAddress(alOutDev, "alcGetInteger64vSOFT"));
    }
    qDebug() << "Audio output latency" << outputLatency() << "samples"
             << (deviceInteger64 ? "(ALC_SOFT_device_clock)" : "(one period of the mixer)");
}

ALCint OpenAL::capturedSamples()
{
    ALCint samples = 0;
    alcGetIntegerv(alInDev, ALC_CAPTURE_SAMPLES, 1, &samples);
    return samples;
}

int64_t OpenAL::outputLatency()
{
    if (!alOutDev) {
        return 0;
    }
    const int64_t rate = AUDIO_SAMPLE_RATE;
    if (deviceInteger64) {
        ALCint64SOFT nanoseconds = 0;
        alcGetError(alOutDev);
        deviceInteger64(alOutDev, ALC_DEVICE_LATENCY_SOFT, 1, &nanoseconds);
        if (alcGetError(alOutDev) == ALC_NO_ERROR && nanoseconds >= 0) {
            return static_cast<int64_t>(nanoseconds) * rate / 1000000000;
        }
    }
    ALCint refresh = 0;
    alcGetIntegerv(alOutDev, ALC_REFRESH, 1, &refresh);
    alcGetError(alOutDev);
    return refresh > 0 ? rate / refresh : 0;
}

/**
 * @brief Returns true if the output device is open
 */
int64_t OpenAL::playoutClockMs()
{
    return playoutClock.elapsed();
}

bool OpenAL::isOutputReady() const
{
    QMutexLocker locker(&audioLock);
    return alOutDev && outputInitialized;
}

QStringList OpenAL::outDeviceNames()
{
    QStringList list;
    const ALchar* pDeviceList = (alcIsExtensionPresent(nullptr, "ALC_ENUMERATE_ALL_EXT") != AL_FALSE)
                                    ? alcGetString(nullptr, ALC_ALL_DEVICES_SPECIFIER)
                                    : alcGetString(nullptr, ALC_DEVICE_SPECIFIER);

    if (pDeviceList) {
        while (*pDeviceList) {
            auto len = strlen(pDeviceList);
            list << QString::fromUtf8(pDeviceList, len);
            pDeviceList += len + 1;
        }
    }

    return list;
}

QStringList OpenAL::inDeviceNames()
{
    QStringList list;
    const ALchar* pDeviceList = alcGetString(nullptr, ALC_CAPTURE_DEVICE_SPECIFIER);

    if (pDeviceList) {
        while (*pDeviceList) {
            auto len = strlen(pDeviceList);
            list << QString::fromUtf8(pDeviceList, len);
            pDeviceList += len + 1;
        }
    }

    return list;
}

/**
 * @brief Free all buffers that finished playing on a source
 * @param sourceId where to remove the buffers from
 */
void OpenAL::cleanupBuffers(uint sourceId)
{
    // unqueue all buffers from the source
    ALint processed = 0;
    alGetSourcei(sourceId, AL_BUFFERS_PROCESSED, &processed);
    std::vector<ALuint> bufids;
    // should never be out of range, just to be sure
    assert(processed >= 0);
    bufids.resize(processed);
    alSourceUnqueueBuffers(sourceId, processed, bufids.data());
    // delete all buffers
    alDeleteBuffers(processed, bufids.data());
}

/**
 * @brief The sound of a source is the other side of a call from now on. A call that starts starts
 *        the echo canceller afresh: the echo of the last one is no guide to this one.
 */
void OpenAL::addCallSource(uint sourceId)
{
    if (callSources.empty()) {
        restartEchoCanceller();
    }
    callSources[sourceId].clear();
}

void OpenAL::removeCallSource(uint sourceId)
{
    if (callSources.erase(sourceId) != 0 && echoCanceller) {
        echoCanceller->forget(sourceId);
    }
}

void OpenAL::setEchoCancellation(bool enabled)
{
    QMutexLocker locker(&audioLock);
    if (enabled == echoCancellation) {
        return;
    }
    echoCancellation = enabled;
    // The filter learnt nothing while it was off: it starts afresh.
    if (enabled && !callSources.empty()) {
        restartEchoCanceller();
    }
    applyProcessing();
}

/** KHANDAQ (calls, CALL-05): Noise reduction of Settings > Calls, from the next frame of a call. */
void OpenAL::setNoiseReduction(bool enabled)
{
    QMutexLocker locker(&audioLock);
    noiseReduction = enabled;
    if (!echoCanceller && !callSources.empty()) {
        restartEchoCanceller();
    }
    applyProcessing();
}

/** KHANDAQ (calls, CALL-05): Automatic microphone level of Settings > Calls, likewise. */
void OpenAL::setAutoMicLevel(bool enabled)
{
    QMutexLocker locker(&audioLock);
    autoMicLevel = enabled;
    if (!echoCanceller && !callSources.empty()) {
        restartEchoCanceller();
    }
    applyProcessing();
}

void OpenAL::restartEchoCanceller()
{
    if (!processesAnything()) {
        return;
    }
    if (echoCanceller) {
        echoCanceller->reset();
    } else {
        echoCanceller.reset(new EchoCanceller(static_cast<int>(AUDIO_SAMPLE_RATE),
                                              static_cast<int>(AUDIO_FRAME_SAMPLE_COUNT_PER_CHANNEL),
                                              ECHO_TAIL_MS));
    }
    applyProcessing();
    if (!echoCanceller->isValid()) {
        qWarning() << "The echo canceller could not start; calls go without it";
    }
}

/** KHANDAQ (calls, CALL-05): the rows of Settings > Calls, handed to the processing of a call. */
void OpenAL::applyProcessing()
{
    if (echoCanceller) {
        echoCanceller->setProcessing(echoCancellation, noiseReduction, autoMicLevel);
    }
}

/** KHANDAQ (calls, CALL-05): whether a call's microphone is to be processed at all. */
bool OpenAL::processesAnything() const
{
    return echoCancellation || noiseReduction || autoMicLevel;
}

/** KHANDAQ (calls audio, 30.11.2026): whether the microphone goes through the echo canceller now. */
bool OpenAL::cancelsEcho() const
{
    return echoCancellation && echoCanceller && !callSources.empty();
}

/** KHANDAQ (calls, CALL-05): whether the microphone of a call goes through the processing now. */
bool OpenAL::processesCall() const
{
    return processesAnything() && echoCanceller && !callSources.empty();
}

/**
 * KHANDAQ (calls audio, 30.11.2026): gives the echo canceller the chat sounds that play, each from
 * where it plays to CHAT_SOUND_AHEAD_MS past it, where the microphone hears them: the samples the
 * capture holds and the latency of the output later. A looping tone goes round. A sound that played
 * to its end keeps what the canceller has of it, for its echo still comes; one stopped before goes
 * (forgetChatSound).
 */
void OpenAL::referenceChatSounds()
{
    if (chatSounds.empty()) {
        return;
    }
    const bool cancelling = cancelsEcho() && echoCanceller->isValid();
    const int64_t ahead = CHAT_SOUND_AHEAD_MS * AUDIO_SAMPLE_RATE / 1000;
    int64_t heard = 0;
    int64_t latency = 0;
    if (cancelling) {
        heard = alInDev ? capturedSamples() : 0;
        latency = outputLatency();
    }
    for (auto it = chatSounds.begin(); it != chatSounds.end();) {
        const uint sourceId = it->first;
        ChatSound& sound = it->second;
        ALint state = 0;
        ALint offset = 0;
        ALint looping = AL_FALSE;
        alGetSourcei(sourceId, AL_SOURCE_STATE, &state);
        alGetSourcei(sourceId, AL_SAMPLE_OFFSET, &offset);
        alGetSourcei(sourceId, AL_LOOPING, &looping);
        const int64_t length = sound.pcm.size() / 2;
        if (state != AL_PLAYING || length == 0) {
            it = chatSounds.erase(it);
            continue;
        }
        if (offset < sound.offset) {
            sound.looped += length;
        }
        sound.offset = offset;
        const int64_t playing = sound.looped + offset;
        const int64_t from = std::max(sound.fed, playing);
        const int64_t to = looping != AL_FALSE ? playing + ahead : std::min(length, playing + ahead);
        if (!cancelling || to <= from) {
            sound.fed = std::max(sound.fed, playing);
            ++it;
            continue;
        }
        const auto* samples = reinterpret_cast<const int16_t*>(sound.pcm.constData());
        chatSoundChunk.resize(static_cast<size_t>(to - from));
        for (int64_t at = from; at < to; ++at) {
            chatSoundChunk[static_cast<size_t>(at - from)] = samples[at % length];
        }
        echoCanceller->playback(sourceId, chatSoundChunk.data(), static_cast<int>(to - from), 1,
                                static_cast<int>(AUDIO_SAMPLE_RATE),
                                heard + latency + (from - playing));
        sound.fed = to;
        ++it;
    }
    alGetError();
}

/** KHANDAQ (calls audio, 30.11.2026): a chat sound stopped: what it had still to play goes. */
void OpenAL::forgetChatSound(uint sourceId)
{
    if (chatSounds.erase(sourceId) != 0 && echoCanceller) {
        echoCanceller->forget(sourceId);
    }
}

void OpenAL::startLoop(uint sourceId)
{
    QMutexLocker locker(&audioLock);
    alSourcei(sourceId, AL_LOOPING, AL_TRUE);
}

void OpenAL::stopLoop(uint sourceId)
{
    QMutexLocker locker(&audioLock);
    alSourcei(sourceId, AL_LOOPING, AL_FALSE);
    alSourceStop(sourceId);
    cleanupBuffers(sourceId);
    forgetChatSound(sourceId);
}

qreal OpenAL::inputGain() const
{
    return gain;
}

qreal OpenAL::getInputThreshold() const
{
    return inputThreshold;
}

qreal OpenAL::inputGainFactor() const
{
    return gainFactor;
}

void OpenAL::setInputGain(qreal dB)
{
    gain = qBound(minInGain, dB, maxInGain);
    gainFactor = qPow(10.0, (gain / 20.0));
}

void OpenAL::setInputThreshold(qreal normalizedThreshold)
{
    inputThreshold = normalizedThreshold;
}
