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

// KHANDAQ (calls audio, 30.11.2026): how a call takes the frames of its microphone
// (ToxCallAudio::relay). The microphone here is as the backend's: one buffer, written again after
// each frame, on a thread of its own; the call takes the frames on its thread, later.

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/core/toxcallaudio.h"

#include <QCoreApplication>
#include <QMutex>
#include <QMutexLocker>
#include <QSet>
#include <QThread>
#include <QtTest/QtTest>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <memory>
#include <thread>
#include <vector>

#if defined(__has_feature)
#if __has_feature(thread_sanitizer)
#define TOXCALLAUDIO_TEST_TSAN 1
#endif
#endif
#if defined(__SANITIZE_THREAD__)
#define TOXCALLAUDIO_TEST_TSAN 1
#endif
#ifdef TOXCALLAUDIO_TEST_TSAN
extern "C" void __tsan_acquire(void* address);
extern "C" void __tsan_release(void* address);
#endif

namespace {
const size_t frameSamples = 960;

/**
 * ThreadSanitizer sees none of the handing over Qt does between threads (the Qt the test runs with
 * is not built with it): the test tells it where a frame is handed over, once its signal posted it
 * (handOver) and when the call's thread delivers it (TakingOver). What the audio thread writes
 * after it posted a frame is still seen against what the call reads.
 */
#ifdef TOXCALLAUDIO_TEST_TSAN
int handover = 0;
#endif

void handOver()
{
#ifdef TOXCALLAUDIO_TEST_TSAN
    __tsan_release(&handover);
#endif
}

class TakingOver : public QObject
{
public:
    bool eventFilter(QObject*, QEvent*) override
    {
#ifdef TOXCALLAUDIO_TEST_TSAN
        __tsan_acquire(&handover);
#endif
        return false;
    }
};

/**
 * A microphone with the backend's one buffer: frame n of it is n in every sample. Right after the
 * signal the buffer is written again, as the next capture does, with what no frame holds.
 */
class BufferMicrophone : public IAudioSource
{
public:
    operator bool() const override
    {
        return true;
    }

    /** Says frames frames on the thread it is called on, pause apart. */
    void say(int frames, uint8_t channels,
             std::chrono::microseconds pause = std::chrono::microseconds{0})
    {
        buffer.assign(frameSamples * channels, 0);
        for (int n = 0; n < frames; ++n) {
            std::fill(buffer.begin(), buffer.end(), static_cast<int16_t>(n));
            emit frameAvailable(buffer.data(), frameSamples, channels, 48000);
            handOver();
            std::fill(buffer.begin(), buffer.end(), static_cast<int16_t>(-1));
            std::this_thread::sleep_for(pause);
        }
    }

    std::vector<int16_t> buffer;
};

/** A microphone of a device, which goes when another one is chosen (OpenAL::reinitInput). */
class DeviceMicrophone : public BufferMicrophone
{
public:
    explicit DeviceMicrophone(int& alive_)
        : alive(alive_)
    {
        ++alive;
    }
    ~DeviceMicrophone() override
    {
        --alive;
    }
    void unplug()
    {
        emit invalidated();
    }

private:
    int& alive;
};

/** Audio that makes microphones of a device, or none when it has no device. */
class FakeAudio : public IAudioControl
{
public:
    void setOutputVolume(qreal) override {}
    qreal maxOutputVolume() const override
    {
        return 1;
    }
    qreal minOutputVolume() const override
    {
        return 0;
    }
    qreal minInputGain() const override
    {
        return 0;
    }
    qreal maxInputGain() const override
    {
        return 0;
    }
    qreal inputGain() const override
    {
        return 0;
    }
    void setInputGain(qreal) override {}
    qreal minInputThreshold() const override
    {
        return 0;
    }
    qreal maxInputThreshold() const override
    {
        return 0;
    }
    qreal getInputThreshold() const override
    {
        return 0;
    }
    void setInputThreshold(qreal) override {}
    void reinitInput(const QString&) override {}
    bool reinitOutput(const QString&) override
    {
        return true;
    }
    bool isOutputReady() const override
    {
        return true;
    }
    QStringList outDeviceNames() override
    {
        return QStringList();
    }
    QStringList inDeviceNames() override
    {
        return QStringList();
    }
    std::unique_ptr<IAudioSink> makeSink() override
    {
        return std::unique_ptr<IAudioSink>();
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>();
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        if (!device) {
            return std::unique_ptr<IAudioSource>();
        }
        made.push_back(new DeviceMicrophone(alive));
        return std::unique_ptr<IAudioSource>(made.back());
    }

    bool device = true;
    /** Every microphone made, the ones gone too: only made.back() may be alive. */
    std::vector<DeviceMicrophone*> made;
    int alive = 0;
};

/**
 * KHANDAQ (calls, 04.12.2026): audio that speaks on a thread of its own, as OpenAL does: each frame
 * is given to each microphone under its lock, and a microphone leaves it under the same lock
 * (OpenAL::doAudio, OpenAL::destroySource), so one that goes waits for the frame it is given.
 */
class SpeakingAudio : public FakeAudio
{
public:
    SpeakingAudio()
        : speaker([this]() { speak(); })
    {
    }
    ~SpeakingAudio() override
    {
        ended = true;
        speaker.join();
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        std::unique_ptr<Voice> voice(new Voice(*this));
        QMutexLocker locker(&lock);
        voices.insert(voice.get());
        return std::unique_ptr<IAudioSource>(voice.release());
    }
    int openVoices()
    {
        QMutexLocker locker(&lock);
        return voices.size();
    }

    /** The frames given so far, to every microphone. */
    std::atomic<int> given{0};

private:
    class Voice : public BufferMicrophone
    {
    public:
        explicit Voice(SpeakingAudio& audio_)
            : audio(audio_)
        {
        }
        ~Voice() override
        {
            QMutexLocker locker(&audio.lock);
            audio.voices.remove(this);
        }

    private:
        SpeakingAudio& audio;
    };

    void speak()
    {
        const std::vector<int16_t> pcm(frameSamples, 1000);
        while (!ended) {
            {
                QMutexLocker locker(&lock);
                for (Voice* const voice : voices) {
                    emit voice->frameAvailable(pcm.data(), frameSamples, 1, 48000);
                    ++given;
                }
            }
            std::this_thread::sleep_for(std::chrono::microseconds(500));
        }
    }

    QMutex lock;
    QSet<Voice*> voices;
    std::atomic<bool> ended{false};
    std::thread speaker;
};

/** A call: frames are posted to it, its thread is the test's. */
class Call : public QObject
{
public:
    Call()
    {
        installEventFilter(&takingOver);
    }

private:
    TakingOver takingOver;
};

/**
 * What a call got, frame by frame: the first sample, whether every sample was the same (read one
 * by one, so that ThreadSanitizer sees each read), the thread it came on.
 */
struct Taken
{
    size_t size() const
    {
        return firsts.size();
    }
    /** Whether frame n came as frame said of the microphone, whole. */
    bool came(size_t n, int said) const
    {
        return firsts[n] == said && whole[n];
    }

    std::vector<int> firsts;
    std::vector<bool> whole;
    std::vector<size_t> samples;
    std::vector<uint8_t> channels;
    std::vector<QThread*> threads;
};

ToxCallAudio::Send taking(Taken& taken)
{
    return [&taken](const int16_t* pcm, size_t samples, uint8_t channels, uint32_t) {
        const size_t count = samples * channels;
        bool whole = true;
        for (size_t i = 1; i < count; ++i) {
            whole = whole && pcm[i] == pcm[0];
        }
        taken.firsts.push_back(pcm[0]);
        taken.whole.push_back(whole);
        taken.samples.push_back(count);
        taken.channels.push_back(channels);
        taken.threads.push_back(QThread::currentThread());
    };
}
} // namespace

class TestToxCallAudio : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void eachFrameComesWhole();
    void framesTakenWhileTheMicrophoneSpeaks();
    void theFramesGoWithTheCall();
    void noMicrophoneConnectsNothing();
    void aStereoFrameGoesInOneChannel();
    void aNewMicrophoneSendsAsTheFirst();
    void noMicrophoneLeavesTheCallSilent();
    void theMicrophoneGoesToTheThreadOfItsCall();
    void framesGoNowhereOnceTheCallWent();
};

void TestToxCallAudio::initTestCase()
{
    // As Nexus does: the arguments of frameAvailable can be queued, as the calls did before.
    qRegisterMetaType<uint8_t>("uint8_t");
    qRegisterMetaType<uint32_t>("uint32_t");
    qRegisterMetaType<const int16_t*>("const int16_t*");
    qRegisterMetaType<size_t>("size_t");
}

void TestToxCallAudio::eachFrameComesWhole()
{
    // The microphone says 50 frames on its thread while the call's thread is busy; the call takes
    // them after. Each comes as it was said, once and in order, on the call's thread: before, the
    // call read the buffer by then, which held what the next capture wrote.
    Call call;
    Taken taken;
    BufferMicrophone microphone;
    QVERIFY(ToxCallAudio::relay(&microphone, call, taking(taken)));
    std::thread([&microphone]() { microphone.say(50, 2); }).join();
    QCOMPARE(taken.size(), size_t{0});
    QCoreApplication::processEvents();
    QCOMPARE(taken.size(), size_t{50});
    for (size_t n = 0; n < taken.size(); ++n) {
        QVERIFY2(taken.came(n, static_cast<int>(n)), qPrintable(QStringLiteral("frame %1").arg(n)));
        QCOMPARE(taken.samples[n], frameSamples);
        QCOMPARE(taken.channels[n], uint8_t{1});
        QCOMPARE(taken.threads[n], QThread::currentThread());
    }
}

void TestToxCallAudio::framesTakenWhileTheMicrophoneSpeaks()
{
    // The call takes the frames while the microphone says the next ones, as in a call: none of them
    // comes torn, twice or out of order. Before, the call read the buffer the audio thread wrote
    // (a data race, which ThreadSanitizer reports on this test).
    Call call;
    Taken taken;
    BufferMicrophone microphone;
    QVERIFY(ToxCallAudio::relay(&microphone, call, taking(taken)));
    constexpr int frames = 400;
    const std::chrono::microseconds apart{1000};
    std::thread audio([&microphone, apart]() { microphone.say(frames, 1, apart); });
    const auto allTaken = [&taken]() { return taken.size() >= static_cast<size_t>(frames); };
    QVERIFY(QTest::qWaitFor(allTaken, 20000));
    audio.join();
    QCoreApplication::processEvents();
    QCOMPARE(taken.size(), static_cast<size_t>(frames));
    for (size_t n = 0; n < taken.size(); ++n) {
        QVERIFY2(taken.came(n, static_cast<int>(n)), qPrintable(QStringLiteral("frame %1").arg(n)));
    }
}

void TestToxCallAudio::theFramesGoWithTheCall()
{
    // A call that ends with frames posted to it takes none of them, and the frames said after it
    // go nowhere: what the call sends with is gone with it.
    Taken taken;
    BufferMicrophone microphone;
    {
        Call call;
        QVERIFY(ToxCallAudio::relay(&microphone, call, taking(taken)));
        std::thread([&microphone]() { microphone.say(3, 1); }).join();
    }
    std::thread([&microphone]() { microphone.say(3, 1); }).join();
    QCoreApplication::processEvents();
    QCOMPARE(taken.size(), size_t{0});
}

void TestToxCallAudio::noMicrophoneConnectsNothing()
{
    Call call;
    Taken taken;
    QVERIFY(!ToxCallAudio::relay(nullptr, call, taking(taken)));
}

void TestToxCallAudio::aStereoFrameGoesInOneChannel()
{
    // The capture is stereo: the call sends one channel, the mean of the two, sample by sample.
    Call call;
    BufferMicrophone microphone;
    std::vector<int16_t> mono;
    std::vector<uint8_t> channels;
    QVERIFY(ToxCallAudio::relay(&microphone, call,
                                [&mono, &channels](const int16_t* pcm, size_t samples,
                                                   uint8_t chans, uint32_t) {
                                    mono.assign(pcm, pcm + samples * chans);
                                    channels.push_back(chans);
                                }));
    const std::vector<int16_t> stereo{1000, 3000, -3, -4, 32767, 32767, -32768, -32768, 0, 5};
    emit microphone.frameAvailable(stereo.data(), stereo.size() / 2, 2, 48000);
    QCoreApplication::processEvents();
    QCOMPARE(channels, std::vector<uint8_t>{1});
    QCOMPARE(mono, (std::vector<int16_t>{2000, -3, 32767, -32768, 2}));
}

void TestToxCallAudio::aNewMicrophoneSendsAsTheFirst()
{
    // Another microphone is chosen during a call: the source of the first goes, the call takes a
    // new one and sends its frames as it sent the first's. Before, a group call went on with the
    // source that went, and sent nothing more.
    FakeAudio audio;
    Taken taken;
    ToxCallAudio::Microphone microphone(audio, taking(taken), nullptr);
    QCOMPARE(audio.made.size(), size_t{1});
    QCOMPARE(microphone.source(), static_cast<IAudioSource*>(audio.made[0]));
    DeviceMicrophone* const first = audio.made[0];
    std::thread([first]() { first->say(3, 1); }).join();
    QCoreApplication::processEvents();
    QCOMPARE(taken.size(), size_t{3});

    first->unplug();
    QCoreApplication::processEvents();
    QCOMPARE(audio.made.size(), size_t{2});
    QCOMPARE(audio.alive, 1);
    QCOMPARE(microphone.source(), static_cast<IAudioSource*>(audio.made[1]));
    DeviceMicrophone* const second = audio.made[1];
    std::thread([second]() { second->say(4, 1); }).join();
    QCoreApplication::processEvents();
    QCOMPARE(taken.size(), size_t{7});
    for (size_t n = 0; n < 4; ++n) {
        QVERIFY2(taken.came(3 + n, static_cast<int>(n)),
                 qPrintable(QStringLiteral("frame %1 of the new microphone").arg(n)));
    }

    // And again: the new one goes as the first did.
    second->unplug();
    QCoreApplication::processEvents();
    QCOMPARE(audio.made.size(), size_t{3});
    QCOMPARE(audio.alive, 1);
    DeviceMicrophone* const third = audio.made[2];
    std::thread([third]() { third->say(2, 1); }).join();
    QCoreApplication::processEvents();
    QCOMPARE(taken.size(), size_t{9});
}

void TestToxCallAudio::noMicrophoneLeavesTheCallSilent()
{
    // Audio without a microphone: the call goes on without one.
    FakeAudio audio;
    audio.device = false;
    Taken taken;
    ToxCallAudio::Microphone microphone(audio, taking(taken), nullptr);
    QVERIFY(!microphone.source());
    QCOMPARE(taken.size(), size_t{0});
}

void TestToxCallAudio::theMicrophoneGoesToTheThreadOfItsCall()
{
    // CoreAV makes a call on one thread and moves it to its own, where the frames are sent: the
    // microphone of the call goes with it.
    FakeAudio audio;
    std::vector<QThread*> threads;
    std::atomic<int> sent{0};
    const ToxCallAudio::Send send = [&threads, &sent](const int16_t*, size_t, uint8_t, uint32_t) {
        threads.push_back(QThread::currentThread());
        ++sent;
    };
    QThread coreavThread;
    coreavThread.start();
    std::unique_ptr<QObject> call(new QObject);
    std::unique_ptr<ToxCallAudio::Microphone> microphone(
        new ToxCallAudio::Microphone(audio, send, call.get()));
    // As the microphone, its filter is a child of the call and goes with it.
    TakingOver* const takingOver = new TakingOver;
    takingOver->setParent(call.get());
    microphone->installEventFilter(takingOver);
    call->moveToThread(&coreavThread);
    DeviceMicrophone* const first = audio.made[0];
    std::thread([first]() { first->say(3, 1); }).join();
    QVERIFY(QTest::qWaitFor([&sent]() { return sent >= 3; }, 5000));
    coreavThread.quit();
    coreavThread.wait();
    microphone.reset();
    QCOMPARE(threads.size(), size_t{3});
    for (QThread* const thread : threads) {
        QCOMPARE(thread, &coreavThread);
    }
}

void TestToxCallAudio::framesGoNowhereOnceTheCallWent()
{
    // KHANDAQ (calls, 04.12.2026): a call goes on its own thread (ToxCallDeleter) while the audio
    // thread gives frames to its microphone, as at a hang-up. The microphone lets its source go
    // before itself, and the source leaves the audio under the lock the frames are given under: the
    // audio thread finishes the frame it posts to the call and posts none after, so it never posts
    // to a call that went. What was posted and not taken yet goes with the call, on its thread.
    SpeakingAudio audio;
    QThread callThread;
    callThread.start();
    std::atomic<int> sent{0};
    std::atomic<bool> went{false};
    std::atomic<int> sentAfter{0};
    auto* const microphone = new ToxCallAudio::Microphone(
        audio,
        [&sent, &went, &sentAfter](const int16_t*, size_t, uint8_t, uint32_t) {
            ++sent;
            if (went) {
                ++sentAfter;
            }
        },
        nullptr);
    microphone->moveToThread(&callThread);
    // On the call's thread, as the microphone goes, its source already gone.
    QObject::connect(microphone, &QObject::destroyed, [&went]() { went = true; });
    QVERIFY(QTest::qWaitFor([&sent]() { return sent >= 100; }, 10000));
    const int givenBefore = audio.given;
    microphone->deleteLater();
    QVERIFY(QTest::qWaitFor([&went]() { return went.load(); }, 5000));
    QCOMPARE(audio.openVoices(), 0);
    const int givenAtTheEnd = audio.given;
    std::this_thread::sleep_for(std::chrono::milliseconds(50));
    callThread.quit();
    callThread.wait();
    QCOMPARE(audio.given.load(), givenAtTheEnd);
    QCOMPARE(sentAfter.load(), 0);
    QVERIFY(givenAtTheEnd >= givenBefore);
}

QTEST_GUILESS_MAIN(TestToxCallAudio)
#include "toxcallaudio_test.moc"
