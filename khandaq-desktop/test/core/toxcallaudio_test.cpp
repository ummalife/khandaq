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

#include "audio/iaudiosource.h"
#include "src/core/toxcallaudio.h"

#include <QCoreApplication>
#include <QThread>
#include <QtTest/QtTest>

#include <algorithm>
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
        QCOMPARE(taken.samples[n], frameSamples * 2);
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

QTEST_GUILESS_MAIN(TestToxCallAudio)
#include "toxcallaudio_test.moc"
