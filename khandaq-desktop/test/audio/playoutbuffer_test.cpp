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

// KHANDAQ (calls audio, 30.11.2026): how much of the other side of a call the backend keeps queued
// (PlayoutBuffer): a target from the jitter, a cap, the excess dropped on quiet frames only, and no
// latency kept for good after the worst burst.

#include "audio/src/backend/playoutbuffer.h"

#include <QtTest/QtTest>

#include <algorithm>
#include <cstdint>
#include <vector>

namespace {
using Decision = PlayoutBuffer::Decision;
const int frameMs = 20;
const double loud = 0.1;
const double quiet = 0.0005;

/**
 * A source that OpenAL plays as the test says: frames go to it as the buffer decides, what is held
 * starts when it says, and it plays 20 ms of what it has each 20 ms.
 */
class Source
{
public:
    /** A frame arrives at nowMs; the source played up to nowMs first. */
    Decision arrive(int64_t nowMs, double level)
    {
        play(nowMs);
        const Decision decision = buffer.arrive(nowMs, frameMs, pendingMs, heldMs, level);
        switch (decision) {
        case Decision::Queue:
            pendingMs += frameMs;
            break;
        case Decision::Hold:
            heldMs += frameMs;
            break;
        case Decision::Drop:
            ++dropped;
            break;
        }
        if (buffer.release(nowMs, heldMs)) {
            pendingMs += heldMs;
            heldMs = 0;
            ++starts;
        }
        return decision;
    }

    void play(int64_t nowMs)
    {
        if (lastMs >= 0 && pendingMs > 0) {
            pendingMs = std::max<int64_t>(0, pendingMs - (nowMs - lastMs));
        }
        lastMs = nowMs;
    }

    PlayoutBuffer buffer;
    int pendingMs = 0;
    int heldMs = 0;
    int dropped = 0;
    int starts = 0;
    int64_t lastMs = -1;
};
} // namespace

class TestPlayoutBuffer : public QObject
{
    Q_OBJECT
private slots:
    void aCallStartsWithTheTargetHeld();
    void theTargetFollowsTheJitterAndForgetsIt();
    void theTargetHasACap();
    void theExcessGoesOnQuietFramesOnly();
    void theQueueNeverHoldsMoreThanTheCap();
    void theBurstAfterAStallStartsAtOnce();
    void aLoneFrameStartsOnceItWaitedTheTarget();
};

void TestPlayoutBuffer::aCallStartsWithTheTargetHeld()
{
    // Frames on time: the first waits, the second makes the 40 ms of the target, and both start.
    Source source;
    QCOMPARE(source.arrive(0, loud), Decision::Hold);
    QCOMPARE(source.starts, 0);
    QCOMPARE(source.arrive(20, loud), Decision::Hold);
    QCOMPARE(source.starts, 1);
    QCOMPARE(source.pendingMs, 40);
    QCOMPARE(source.arrive(40, loud), Decision::Queue);
    QCOMPARE(source.buffer.targetMs(), PlayoutBuffer::minTargetMs);
}

void TestPlayoutBuffer::theTargetFollowsTheJitterAndForgetsIt()
{
    // For 6 s every tenth frame comes 100 ms late (and those after it with it); then 12 s on time.
    Source source;
    int64_t at = 0;
    int late = 0;
    for (int i = 0; i < 300; ++i, at += frameMs) {
        if (i % 10 == 5) {
            late = 100;
        }
        source.arrive(at + late, loud);
        late = std::max(0, late - frameMs);
    }
    const int jittery = source.buffer.targetMs();
    qInfo("the target after the jitter: %d ms", jittery);
    QVERIFY2(jittery >= 100 && jittery <= 140, qPrintable(QString::number(jittery)));
    for (int i = 0; i < 600; ++i, at += frameMs) {
        source.arrive(at, loud);
    }
    qInfo("the target 12 s later: %d ms", source.buffer.targetMs());
    QCOMPARE(source.buffer.targetMs(), PlayoutBuffer::minTargetMs);
}

void TestPlayoutBuffer::theTargetHasACap()
{
    // Stalls of a second every 3 s: the target goes no further than 240 ms.
    Source source;
    int64_t at = 0;
    for (int i = 0; i < 600; ++i, at += frameMs) {
        const int64_t stall = (at % 3000) < 1000 ? 1000 - (at % 3000) : 0;
        source.arrive(at + stall, loud);
    }
    QCOMPARE(source.buffer.targetMs(), PlayoutBuffer::maxTargetMs);
}

void TestPlayoutBuffer::theExcessGoesOnQuietFramesOnly()
{
    // A burst left 200 ms queued on a steady network (a target of 40): the speech goes on whole,
    // the quiet frames after it take the queue back to the target, one frame in two at most.
    Source source;
    int64_t at = 0;
    source.arrive(at, loud);
    at += frameMs;
    source.arrive(at, loud);
    source.pendingMs = 200;
    std::vector<Decision> speech;
    for (int i = 0; i < 150; ++i) {
        at += frameMs;
        speech.push_back(source.arrive(at, loud));
    }
    QVERIFY(std::count(speech.begin(), speech.end(), Decision::Drop) == 0);
    QVERIFY(source.pendingMs >= 180);
    std::vector<Decision> pause;
    for (int i = 0; i < 40; ++i) {
        at += frameMs;
        pause.push_back(source.arrive(at, quiet));
    }
    for (size_t i = 1; i < pause.size(); ++i) {
        QVERIFY(!(pause[i] == Decision::Drop && pause[i - 1] == Decision::Drop));
    }
    qInfo("queued after the pause: %d ms, %d quiet frames dropped", source.pendingMs, source.dropped);
    QVERIFY(source.pendingMs <= source.buffer.targetMs() + frameMs + frameMs);
    QVERIFY(source.pendingMs >= source.buffer.targetMs());
}

void TestPlayoutBuffer::theQueueNeverHoldsMoreThanTheCap()
{
    // Speech that comes faster than it plays: past 320 ms queued, a frame goes, loud as it is.
    Source source;
    int64_t at = 0;
    source.arrive(at, loud);
    source.arrive(at, loud);
    for (int i = 0; i < 40; ++i) {
        at += 5;
        source.arrive(at, loud);
        QVERIFY(source.pendingMs <= PlayoutBuffer::capMs);
    }
    QVERIFY(source.dropped > 0);
}

void TestPlayoutBuffer::theBurstAfterAStallStartsAtOnce()
{
    // The network stood still for 400 ms on a call with a target of about 120: the source ran dry,
    // and the frames of the stall come at once, late. They play with less than the target held, for
    // the burst fills the queue itself.
    Source source;
    int64_t at = 0;
    int late = 0;
    for (int i = 0; i < 300; ++i, at += frameMs) {
        if (i % 10 == 5) {
            late = 100;
        }
        source.arrive(at + late, loud);
        late = std::max(0, late - frameMs);
    }
    for (int i = 0; i < 50; ++i, at += frameMs) {
        source.arrive(at, loud);
    }
    QVERIFY(source.buffer.targetMs() >= 100);
    QVERIFY(!source.buffer.holding());
    const int starts = source.starts;
    const int64_t resume = at + 400;
    QCOMPARE(source.arrive(resume, loud), Decision::Hold);
    QCOMPARE(source.starts, starts);
    QCOMPARE(source.arrive(resume, loud), Decision::Hold);
    QCOMPARE(source.starts, starts + 1);
    QVERIFY(source.pendingMs < source.buffer.targetMs());
}

void TestPlayoutBuffer::aLoneFrameStartsOnceItWaitedTheTarget()
{
    // The other side's microphone opens: one frame, then nothing for a while. It plays once it
    // waited the target, not never.
    Source source;
    QCOMPARE(source.arrive(0, loud), Decision::Hold);
    QVERIFY(!source.buffer.release(30, source.heldMs));
    QVERIFY(source.buffer.release(40, source.heldMs));
}

QTEST_GUILESS_MAIN(TestPlayoutBuffer)
#include "playoutbuffer_test.moc"
