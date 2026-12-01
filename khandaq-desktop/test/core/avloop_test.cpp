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

// KHANDAQ (power, 01.12.2026): toxav iterates while there is a call and rests without one (AvLoop).
// The calls here come and go as CoreAV's do: a person's from the Core thread, ours from the GUI
// thread, and their end from either or from the loop itself. The "Core thread" adds a call and
// wakes the loop after, in the order of CoreAV::callCallback and CoreAV::startCall.

#include "src/core/avloop.h"

#include <QMutex>
#include <QMutexLocker>
#include <QSemaphore>
#include <QThread>
#include <QtTest/QtTest>

#include <atomic>
#include <functional>
#include <set>
#include <thread>

namespace {
/** toxav with no call to iterate: the interval it answers (toxav_iteration_interval). */
constexpr unsigned idleMs = 200;
/** toxav with a call. */
constexpr unsigned callMs = 5;

/** CoreAV as the loop sees it: the calls under a lock, and toxav to iterate. */
class FakeAv
{
public:
    FakeAv()
    {
        loop = new AvLoop([this]() { return hasCalls(); }, [this]() { return iterate(); });
        loop->moveToThread(&thread);
        QObject::connect(&thread, &QThread::finished, loop, &AvLoop::stop);
        QObject::connect(&thread, &QThread::started, loop, &AvLoop::wake);
        thread.start();
        // CoreAV's thread iterates once as it starts.
        while (iterations == 0) {
            QThread::msleep(1);
        }
    }

    ~FakeAv()
    {
        end();
        delete loop;
    }

    /** CoreAV::~CoreAV: its thread ends. */
    void end()
    {
        thread.exit(0);
        thread.wait();
    }

    FakeAv(const FakeAv&) = delete;
    FakeAv& operator=(const FakeAv&) = delete;

    /** CoreAV::callCallback, CoreAV::startCall: adds, then wakes. From any thread. */
    void add(int call)
    {
        {
            QMutexLocker locker(&lock);
            calls.insert(call);
        }
        loop->wake();
    }

    /** CoreAV::cancelCall, or stateCallback with the end of one. From any thread. */
    void remove(int call)
    {
        QMutexLocker locker(&lock);
        calls.erase(call);
    }

    bool hasCalls()
    {
        QMutexLocker locker(&lock);
        return !calls.empty();
    }

    /** Asked on the thread of the loop, after what was posted to it. */
    bool isRunning()
    {
        bool running = false;
        QMetaObject::invokeMethod(
            loop, [this, &running]() { running = loop->isRunning(); },
            Qt::BlockingQueuedConnection);
        return running;
    }

    /** Asked on this thread, after end(). */
    bool isRunningAfterTheEnd() const
    {
        return loop->isRunning();
    }

    /** Whether nothing is iterated any more. */
    bool rests()
    {
        if (!QTest::qWaitFor([this]() { return !isRunning(); }, 2000)) {
            return false;
        }
        const int before = iterations;
        QTest::qWait(static_cast<int>(idleMs) + 100);
        return iterations == before && !isRunning();
    }

    unsigned iterate()
    {
        ++iterations;
        if (during) {
            during();
        }
        return hasCalls() ? callMs : idleMs;
    }

    std::atomic<int> iterations{0};
    /** What happens inside an iteration, on the thread of the loop; set with the loop at rest. */
    std::function<void()> during;

private:
    QThread thread;
    QMutex lock;
    std::set<int> calls;
    AvLoop* loop = nullptr;
};
} // namespace

class TestAvLoop : public QObject
{
    Q_OBJECT
private slots:
    void itRestsWithoutACall();
    void anIncomingCallStartsIt();
    void anOutgoingCallStartsItWhileItRings();
    void aSecondCallRightAfterTheFirst();
    void aSecondCallOverTheFirst();
    void theEndWhileItDials();
    void aCallThatComesAsTheLoopFindsNone();
    void itStopsWithItsThread();
};

void TestAvLoop::itRestsWithoutACall()
{
    FakeAv av;
    QVERIFY(av.rests());
    QCOMPARE(av.iterations.load(), 1);
}

void TestAvLoop::anIncomingCallStartsIt()
{
    FakeAv av;
    QVERIFY(av.rests());
    // The invite comes on the Core thread (tox_iterate, handle_msi_packet).
    std::thread core([&av]() { av.add(1); });
    core.join();
    QTRY_VERIFY(av.iterations > 10);
    QVERIFY(av.isRunning());
    av.remove(1);
    QVERIFY(av.rests());
}

void TestAvLoop::anOutgoingCallStartsItWhileItRings()
{
    FakeAv av;
    QVERIFY(av.rests());
    const int before = av.iterations;
    // From the GUI thread; the other side answers later, so the loop is there before any frame.
    av.add(1);
    QVERIFY(av.isRunning());
    QVERIFY(av.iterations > before);
    av.remove(1);
    QVERIFY(av.rests());
}

void TestAvLoop::aSecondCallRightAfterTheFirst()
{
    FakeAv av;
    QVERIFY(av.rests());
    for (int call = 1; call <= 200; ++call) {
        av.add(call);
        QVERIFY(av.isRunning());
        av.remove(call);
        // The next one is added while the loop may or may not have seen the end of this one.
        if (call % 3 == 0) {
            QTest::qWait(static_cast<int>(callMs));
        }
    }
    av.add(1000);
    QVERIFY(av.isRunning());
    const int before = av.iterations;
    QTRY_VERIFY(av.iterations > before + 10);
    av.remove(1000);
    QVERIFY(av.rests());
}

void TestAvLoop::aSecondCallOverTheFirst()
{
    FakeAv av;
    QVERIFY(av.rests());
    av.add(1);
    av.add(2);
    av.remove(1);
    QTest::qWait(5 * static_cast<int>(callMs));
    QVERIFY(av.isRunning());
    const int before = av.iterations;
    QTRY_VERIFY(av.iterations > before + 10);
    av.remove(2);
    QVERIFY(av.rests());
}

void TestAvLoop::theEndWhileItDials()
{
    FakeAv av;
    QVERIFY(av.rests());
    // Cancelled before the loop looked: the wake finds no call, and nothing goes on.
    av.add(1);
    av.remove(1);
    QVERIFY(av.rests());
    // Ended inside an iteration, as when the other side went offline (check_peer_offline_status).
    av.during = [&av]() { av.remove(2); };
    av.add(2);
    QVERIFY(av.rests());
    QVERIFY(!av.hasCalls());
}

void TestAvLoop::aCallThatComesAsTheLoopFindsNone()
{
    // The call comes after the last iteration and before the loop looks for calls, or right after
    // it looked: the first is seen, the second has its wake still to come.
    QSemaphore iterating;
    QSemaphore added;
    std::atomic<bool> first{true};
    FakeAv av;
    QVERIFY(av.rests());
    av.during = [&iterating, &added, &first]() {
        if (first.exchange(false)) {
            iterating.release();
            added.acquire();
        }
    };
    av.add(1);
    QVERIFY(iterating.tryAcquire(1, 2000));
    av.remove(1);
    av.add(2);
    added.release();
    QTRY_VERIFY(av.iterations > 10);
    QVERIFY(av.isRunning());
    av.remove(2);
    QVERIFY(av.rests());
    // And many times from another thread, while the loop rests and wakes.
    for (int round = 0; round < 200; ++round) {
        std::thread core([&av]() {
            av.add(3);
            av.remove(3);
            av.add(4);
        });
        core.join();
        QVERIFY(av.isRunning());
        av.remove(4);
    }
    QVERIFY(av.rests());
}

void TestAvLoop::itStopsWithItsThread()
{
    // A call still there as the thread ends: the loop stops on its thread, so that its timer is not
    // stopped from another one later (QObject::killTimer).
    FakeAv av;
    av.add(1);
    QTRY_VERIFY(av.iterations > 5);
    av.end();
    QVERIFY(!av.isRunningAfterTheEnd());
    const int before = av.iterations;
    QTest::qWait(10 * static_cast<int>(callMs));
    QCOMPARE(av.iterations.load(), before);
}

QTEST_GUILESS_MAIN(TestAvLoop)
#include "avloop_test.moc"
