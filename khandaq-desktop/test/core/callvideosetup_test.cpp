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

// KHANDAQ (review of #240, 29.11.2026): what a frame of video has toxav change for its call, with
// the lock of the calls free while toxav works, and on the same call only.

#include "src/core/callvideosetup.h"

#include <QTest>

#include <cstdint>
#include <map>
#include <memory>
#include <vector>

namespace {
const uint32_t theFriend = 7;
using Air::CameraQuality::Choice;

/** A friend call as CallVideoSetup reads and marks one (ToxFriendCall). */
class Call
{
public:
    explicit Call(quint64 serial_)
        : serial{serial_}
    {}

    quint64 getSerial() const
    {
        return serial;
    }
    bool getVideoEnabled() const
    {
        return videoEnabled;
    }
    bool isActive() const
    {
        return active;
    }
    uint32_t getState() const
    {
        return state;
    }
    bool getNullVideoBitrate() const
    {
        return nullVideoBitrate;
    }
    void setNullVideoBitrate(bool value)
    {
        nullVideoBitrate = value;
    }
    bool getVideoBitrateCapped() const
    {
        return videoBitrateCapped;
    }
    void setVideoBitrateCapped(bool value)
    {
        videoBitrateCapped = value;
    }
    quint64 getVideoStops() const
    {
        return videoStops;
    }
    void countVideoStop()
    {
        ++videoStops;
    }
    bool getCameraOff() const
    {
        return cameraOff;
    }

    bool videoEnabled = true;
    bool active = true;
    uint32_t state = TOXAV_FRIEND_CALL_STATE_SENDING_A | TOXAV_FRIEND_CALL_STATE_SENDING_V
                     | TOXAV_FRIEND_CALL_STATE_ACCEPTING_A | TOXAV_FRIEND_CALL_STATE_ACCEPTING_V;
    bool nullVideoBitrate = false;
    bool videoBitrateCapped = false;
    quint64 videoStops = 0;
    bool cameraOff = false;

private:
    quint64 serial;
};

using Calls = std::map<uint32_t, std::unique_ptr<Call>>;

/**
 * Whether nobody holds lock, this thread included: a lock that is not recursive, as the test makes
 * it, takes no second lock from the thread that holds it.
 */
bool lockFree(QReadWriteLock& lock)
{
    if (!lock.tryLockForWrite()) {
        return false;
    }
    lock.unlock();
    return true;
}
} // namespace

class TestCallVideoSetup : public QObject
{
    Q_OBJECT
private slots:
    void toxavWorksWithTheLockFree();
    void theCapIsSetOnce();
    void aCapToxavDidNotTakeIsTriedAgain();
    void aCallEndedBetweenTheStepsLeavesTheNextOneItsCap();
    void aStoppedVideoRestartsBeforeItIsCapped();
    void aRestartToxavDidNotTakeHoldsTheFrame();
    void noFrameGoesWithoutACallSendingVideo();
    void stoppingMarksTheCallsWhoseVideoStopped();
    void aStopWhileTheVideoRestartsIsNotLost();
    void noFrameGoesWhileOurCameraIsOff();
    void stoppingOneCallLeavesTheOthers();
    void aSwitchToH264IsTakenOnce();
    void aSwitchBackAndForthIsTakenAgain();
    void aBitRateToxavDidNotTakeIsTriedAgain();
    void theNextCallStartsOnVp8();
    void aCallSendsTheRungOfItsRateWithinItsQuality();
    void aCameraOfFewerLinesSendsItsOwn();
    void withoutACallAFrameGoesAtTheLinesOfHd();
    void theCeilingIsThatOfTheQualityInForce();
    void slowEncodesTakeACallDownAndTheNextStartsAfresh();
    void theRateOfASwitchToH264CountsOnceTheSwitchIsTaken();
    void eachCallHasItsOwnLadder();
};

void TestCallVideoSetup::toxavWorksWithTheLockFree()
{
    // toxav calls back into CoreAV under the mutexes its functions wait for, and the callbacks
    // take the lock of the calls: none of them may run while it is held. Here toxav takes nothing,
    // so that nothing is marked either.
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    calls[theFriend]->nullVideoBitrate = true;

    bool restartFree = false;
    QVERIFY(!CallVideoSetup::prepare(
        lock, calls, theFriend,
        [&lock, &restartFree]() -> bool {
            restartFree = lockFree(lock);
            return false;
        },
        []() -> bool { return false; }));
    QVERIFY(restartFree);

    calls[theFriend]->nullVideoBitrate = false;
    bool capFree = false;
    QVERIFY(CallVideoSetup::prepare(
        lock, calls, theFriend, []() -> bool { return false; },
        [&lock, &capFree]() -> bool {
            capFree = lockFree(lock);
            return false;
        }));
    QVERIFY(capFree);

    bool stopFree = false;
    CallVideoSetup::stop(lock, calls, [&lock, &stopFree](uint32_t) -> bool {
        stopFree = lockFree(lock);
        return false;
    });
    QVERIFY(stopFree);
    QVERIFY(lockFree(lock));
}

void TestCallVideoSetup::theCapIsSetOnce()
{
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    int restarts = 0;
    int caps = 0;
    for (int frame = 0; frame < 3; ++frame) {
        QVERIFY(CallVideoSetup::prepare(
            lock, calls, theFriend,
            [&restarts]() -> bool {
                ++restarts;
                return true;
            },
            [&caps]() -> bool {
                ++caps;
                return true;
            }));
    }
    QCOMPARE(caps, 1);
    QCOMPARE(restarts, 0);
    QVERIFY(calls[theFriend]->videoBitrateCapped);
}

void TestCallVideoSetup::aCapToxavDidNotTakeIsTriedAgain()
{
    // toxav takes an encoder option only while the call runs and is not busy at that instant.
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    int caps = 0;
    const auto busyOnce = [&caps]() -> bool { return ++caps > 1; };
    const auto noRestart = []() -> bool { return true; };
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, noRestart, busyOnce));
    QVERIFY(!calls[theFriend]->videoBitrateCapped);
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, noRestart, busyOnce));
    QVERIFY(calls[theFriend]->videoBitrateCapped);
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, noRestart, busyOnce));
    QCOMPARE(caps, 2);
}

void TestCallVideoSetup::aCallEndedBetweenTheStepsLeavesTheNextOneItsCap()
{
    // The call ends while toxav takes the cap for it, and the friend calls again at once: the cap
    // went to the call that ended, or to none, and the call now has to have it all the same.
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    int caps = 0;
    const auto endAndCallAgain = [&lock, &calls, &caps]() -> bool {
        if (++caps == 1) {
            QWriteLocker locker{&lock};
            calls[theFriend].reset(new Call{2});
        }
        return true;
    };
    const auto noRestart = []() -> bool { return true; };
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, noRestart, endAndCallAgain));
    QCOMPARE(calls[theFriend]->getSerial(), quint64{2});
    QVERIFY(!calls[theFriend]->videoBitrateCapped);
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, noRestart, endAndCallAgain));
    QCOMPARE(caps, 2);
    QVERIFY(calls[theFriend]->videoBitrateCapped);

    // A call that ends then for good: the frame finds no call to mark, and the next no call.
    calls[theFriend].reset(new Call{3});
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, noRestart,
                                    [&lock, &calls]() -> bool {
                                        QWriteLocker locker{&lock};
                                        calls.erase(theFriend);
                                        return true;
                                    }));
    QVERIFY(calls.empty());
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend, noRestart, noRestart));
}

void TestCallVideoSetup::aStoppedVideoRestartsBeforeItIsCapped()
{
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    calls[theFriend]->nullVideoBitrate = true;
    std::vector<int> taken;
    const auto restart = [&taken]() -> bool {
        taken.push_back(1);
        return true;
    };
    const auto cap = [&taken]() -> bool {
        taken.push_back(2);
        return true;
    };
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, restart, cap));
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, restart, cap));
    QCOMPARE(taken, (std::vector<int>{1, 2}));
    QVERIFY(!calls[theFriend]->nullVideoBitrate);
    QVERIFY(calls[theFriend]->videoBitrateCapped);
}

void TestCallVideoSetup::aRestartToxavDidNotTakeHoldsTheFrame()
{
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    calls[theFriend]->nullVideoBitrate = true;
    int restarts = 0;
    int caps = 0;
    const auto refusedOnce = [&restarts]() -> bool { return ++restarts > 1; };
    const auto cap = [&caps]() -> bool {
        ++caps;
        return true;
    };
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend, refusedOnce, cap));
    QVERIFY(calls[theFriend]->nullVideoBitrate);
    QCOMPARE(caps, 0);
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, refusedOnce, cap));
    QCOMPARE(restarts, 2);
    QCOMPARE(caps, 1);
    QVERIFY(!calls[theFriend]->nullVideoBitrate);
}

void TestCallVideoSetup::noFrameGoesWithoutACallSendingVideo()
{
    QReadWriteLock lock;
    Calls calls;
    int asked = 0;
    const auto take = [&asked]() -> bool {
        ++asked;
        return true;
    };
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend, take, take));

    calls[theFriend].reset(new Call{1});
    calls[theFriend]->nullVideoBitrate = true;
    calls[theFriend]->videoEnabled = false;
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend, take, take));
    calls[theFriend]->videoEnabled = true;
    calls[theFriend]->active = false;
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend, take, take));
    calls[theFriend]->active = true;
    calls[theFriend]->state = TOXAV_FRIEND_CALL_STATE_SENDING_A | TOXAV_FRIEND_CALL_STATE_SENDING_V
                              | TOXAV_FRIEND_CALL_STATE_ACCEPTING_A;
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend, take, take));
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend + 1, take, take));
    QCOMPARE(asked, 0);
    QVERIFY(calls[theFriend]->nullVideoBitrate);
    QVERIFY(!calls[theFriend]->videoBitrateCapped);
}

void TestCallVideoSetup::stoppingMarksTheCallsWhoseVideoStopped()
{
    QReadWriteLock lock;
    Calls calls;
    calls[3].reset(new Call{1});
    calls[theFriend].reset(new Call{2});
    calls[9].reset(new Call{3});
    std::vector<uint32_t> stopped;
    CallVideoSetup::stop(lock, calls, [&lock, &calls, &stopped](uint32_t number) -> bool {
        stopped.push_back(number);
        if (number == 9) {
            // The call ends while toxav stops it, and another begins.
            QWriteLocker locker{&lock};
            calls[9].reset(new Call{4});
        }
        return number != 3;
    });
    QCOMPARE(stopped, (std::vector<uint32_t>{3, theFriend, 9}));
    QVERIFY(!calls[3]->nullVideoBitrate);
    QVERIFY(calls[theFriend]->nullVideoBitrate);
    QVERIFY(!calls[9]->nullVideoBitrate);
    QCOMPARE(calls[3]->videoStops, quint64{0});
    QCOMPARE(calls[theFriend]->videoStops, quint64{1});
    QCOMPARE(calls[9]->videoStops, quint64{0});
}

void TestCallVideoSetup::aStopWhileTheVideoRestartsIsNotLost()
{
    // The order of the review: a frame reads the video stopped and has toxav restart it, and the
    // settings have toxav stop it and mark it stopped before the frame marks the restart. Whichever
    // of the two toxav took last, the call stays marked stopped, and the next frame restarts it: a
    // restart marked over the stop would leave toxav at 0 for the rest of the call.
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    calls[theFriend]->nullVideoBitrate = true;
    int restarts = 0;
    int stops = 0;
    const auto stoppedMeanwhile = [&lock, &calls, &restarts, &stops]() -> bool {
        if (++restarts == 1) {
            CallVideoSetup::stop(lock, calls, [&stops](uint32_t) -> bool {
                ++stops;
                return true;
            });
        }
        return true;
    };
    const auto cap = []() -> bool { return true; };
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, stoppedMeanwhile, cap));
    QCOMPARE(stops, 1);
    QVERIFY(calls[theFriend]->nullVideoBitrate);
    QCOMPARE(calls[theFriend]->videoStops, quint64{1});

    // The next frame reads the stop, and its restart holds.
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, stoppedMeanwhile, cap));
    QCOMPARE(restarts, 2);
    QCOMPARE(stops, 1);
    QVERIFY(!calls[theFriend]->nullVideoBitrate);
}

void TestCallVideoSetup::noFrameGoesWhileOurCameraIsOff()
{
    // KHANDAQ (CALL-04, 13.12.2026): a frame on its way as our camera went off neither goes nor
    // restarts the video the camera's stop stopped; on again, the next frame restarts it.
    QReadWriteLock lock;
    Calls calls;
    calls[theFriend].reset(new Call{1});
    calls[theFriend]->cameraOff = true;
    calls[theFriend]->nullVideoBitrate = true;
    int asked = 0;
    const auto take = [&asked]() -> bool {
        ++asked;
        return true;
    };
    QVERIFY(!CallVideoSetup::prepare(lock, calls, theFriend, take, take));
    QCOMPARE(asked, 0);
    QVERIFY(calls[theFriend]->nullVideoBitrate);

    calls[theFriend]->cameraOff = false;
    QVERIFY(CallVideoSetup::prepare(lock, calls, theFriend, take, take));
    QCOMPARE(asked, 2);
    QVERIFY(!calls[theFriend]->nullVideoBitrate);
}

void TestCallVideoSetup::stoppingOneCallLeavesTheOthers()
{
    // KHANDAQ (CALL-04, 13.12.2026): the camera of one call stops that call's video alone, with the
    // lock free while toxav works, and marks it as stop() does.
    QReadWriteLock lock;
    Calls calls;
    calls[3].reset(new Call{1});
    calls[theFriend].reset(new Call{2});
    std::vector<uint32_t> stopped;
    bool free = false;
    QVERIFY(CallVideoSetup::stopOne(lock, calls, theFriend,
                                    [&lock, &stopped, &free](uint32_t number) -> bool {
                                        stopped.push_back(number);
                                        free = lockFree(lock);
                                        return true;
                                    }));
    QCOMPARE(stopped, (std::vector<uint32_t>{theFriend}));
    QVERIFY(free);
    QVERIFY(calls[theFriend]->nullVideoBitrate);
    QCOMPARE(calls[theFriend]->videoStops, quint64{1});
    QVERIFY(!calls[3]->nullVideoBitrate);
    QCOMPARE(calls[3]->videoStops, quint64{0});

    // toxav did not take it: nothing is marked; without a call nothing is asked.
    QVERIFY(!CallVideoSetup::stopOne(lock, calls, 3, [](uint32_t) -> bool { return false; }));
    QVERIFY(!calls[3]->nullVideoBitrate);
    int asked = 0;
    QVERIFY(!CallVideoSetup::stopOne(lock, calls, 11, [&asked](uint32_t) -> bool {
        ++asked;
        return true;
    }));
    QCOMPARE(asked, 0);
}

void TestCallVideoSetup::aSwitchToH264IsTakenOnce()
{
    // KHANDAQ (calls video, 30.11.2026): toxav tells the encoder of a call at the switch and again
    // every so often after: the next frame sets the bit rate of the switch, once.
    CallVideoSetup::EncoderSwitches switches;
    switches.forget(theFriend);
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_VP8);
    QVERIFY(!switches.take(theFriend));
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_CURRENT_BITRATE);
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264);
    QVERIFY(switches.take(theFriend));
    QVERIFY(!switches.take(theFriend));
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264);
    QVERIFY(!switches.take(theFriend));
    QVERIFY(!switches.take(theFriend + 1));
}

void TestCallVideoSetup::aSwitchBackAndForthIsTakenAgain()
{
    CallVideoSetup::EncoderSwitches switches;
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264_OMX_PI);
    QVERIFY(switches.take(theFriend));
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_VP8);
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264);
    QVERIFY(switches.take(theFriend));
    // Switched and back before a frame took it: nothing to take.
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H265);
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264);
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_VP8);
    QVERIFY(!switches.take(theFriend));
}

void TestCallVideoSetup::aBitRateToxavDidNotTakeIsTriedAgain()
{
    CallVideoSetup::EncoderSwitches switches;
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264);
    QVERIFY(switches.take(theFriend));
    switches.again(theFriend);
    QVERIFY(switches.take(theFriend));
    // Not after toxav went back to VP8.
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_VP8);
    switches.again(theFriend);
    QVERIFY(!switches.take(theFriend));
}

void TestCallVideoSetup::theNextCallStartsOnVp8()
{
    // A call on H.264 ended; the next one with the friend switches to H.264 too, without telling
    // VP8 first.
    CallVideoSetup::EncoderSwitches switches;
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264);
    QVERIFY(switches.take(theFriend));
    switches.forget(theFriend);
    switches.inUse(theFriend, TOXAV_CALL_COMM_ENCODER_IN_USE_H264);
    QVERIFY(switches.take(theFriend));
}

void TestCallVideoSetup::aCallSendsTheRungOfItsRateWithinItsQuality()
{
    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the ladder within the lines of
    // Camera quality, 720 in HD and 1080 in Full HD, with the proportions of the camera.
    CallVideoSetup::CallVideoQuality hd;
    hd.begin(theFriend, Choice::Hd, 600);
    QCOMPARE(hd.next(theFriend, QSize(1920, 1080), 0), QSize(1280, 720));
    hd.rate(theFriend, 4000);
    QCOMPARE(hd.next(theFriend, QSize(1920, 1080), 1), QSize(1280, 720));
    QCOMPARE(hd.next(theFriend, QSize(1920, 1080), 60000), QSize(1280, 720));
    CallVideoSetup::CallVideoQuality fullHd;
    fullHd.begin(theFriend, Choice::FullHd, 2000);
    QCOMPARE(fullHd.next(theFriend, QSize(1920, 1080), 0), QSize(1920, 1080));
    fullHd.rate(theFriend, 500);
    QCOMPARE(fullHd.next(theFriend, QSize(1920, 1080), 1), QSize(848, 480));
    // A call begins at 600 kbit/s: 720 lines, and up to 1080 when the rate holds.
    CallVideoSetup::CallVideoQuality starting;
    starting.begin(theFriend, Choice::FullHd, 600);
    QCOMPARE(starting.next(theFriend, QSize(1920, 1080), 0), QSize(1280, 720));
    starting.rate(theFriend, 1800);
    QCOMPARE(starting.next(theFriend, QSize(1920, 1080), 1), QSize(1280, 720));
    QCOMPARE(starting.next(theFriend, QSize(1920, 1080), 10001), QSize(1920, 1080));
}

void TestCallVideoSetup::aCameraOfFewerLinesSendsItsOwn()
{
    CallVideoSetup::CallVideoQuality quality;
    quality.begin(theFriend, Choice::FullHd, 4000);
    QCOMPARE(quality.next(theFriend, QSize(1280, 720), 0), QSize(1280, 720));
    // The other camera: what it gives, at once.
    QCOMPARE(quality.next(theFriend, QSize(640, 480), 1), QSize(640, 480));
    QCOMPARE(quality.next(theFriend, QSize(320, 240), 2), QSize(320, 240));
    // Sides toxav's H.264 takes.
    QCOMPARE(quality.next(theFriend, QSize(321, 241), 3), QSize(320, 240));
}

void TestCallVideoSetup::withoutACallAFrameGoesAtTheLinesOfHd()
{
    CallVideoSetup::CallVideoQuality quality;
    QCOMPARE(quality.next(theFriend, QSize(641, 481), 0), QSize(640, 480));
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 0), QSize(1280, 720));
    quality.begin(theFriend + 1, Choice::FullHd, 4000);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 1), QSize(1280, 720));
}

void TestCallVideoSetup::theCeilingIsThatOfTheQualityInForce()
{
    CallVideoSetup::CallVideoQuality quality;
    QCOMPARE(quality.ceilingKbps(theFriend, 1080), 2000);
    quality.begin(theFriend, Choice::FullHd, 600);
    QCOMPARE(quality.ceilingKbps(theFriend, 1080), 4000);
    // Full HD chosen, a camera of 720 lines: HD's.
    QCOMPARE(quality.ceilingKbps(theFriend, 720), 2000);
    quality.begin(theFriend, Choice::Hd, 600);
    QCOMPARE(quality.ceilingKbps(theFriend, 1080), 2000);
}

void TestCallVideoSetup::slowEncodesTakeACallDownAndTheNextStartsAfresh()
{
    CallVideoSetup::CallVideoQuality quality;
    quality.begin(theFriend, Choice::FullHd, 4000);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 0), QSize(1920, 1080));
    for (int i = 0; i < CallVideoLadder::encodesMeasured; ++i) {
        quality.encoded(theFriend, 50);
    }
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 1), QSize(1280, 720));
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 60000), QSize(1280, 720));
    // The next call with the friend: nothing of the slow encodes of the last.
    quality.begin(theFriend, Choice::FullHd, 4000);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 60001), QSize(1920, 1080));
    quality.begin(theFriend, Choice::Hd, 4000);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 60002), QSize(1280, 720));
}

void TestCallVideoSetup::theRateOfASwitchToH264CountsOnceTheSwitchIsTaken()
{
    CallVideoSetup::EncoderSwitches switches;
    CallVideoSetup::CallVideoQuality quality;
    quality.begin(theFriend, Choice::FullHd, 600);
    const auto told = [&switches, &quality](TOXAV_CALL_COMM_INFO info, int64_t number) {
        CallVideoSetup::told(switches, quality, theFriend, info, number);
    };
    told(TOXAV_CALL_COMM_ENCODER_CURRENT_BITRATE, 2000);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 0), QSize(1920, 1080));
    // toxav switches to H.264 and starts its encoder at 180 kbit/s: not the rate of the call, until
    // the next frame takes the switch and sets the rate of a call (CoreAV::sendCallVideo).
    told(TOXAV_CALL_COMM_ENCODER_IN_USE_H264, 0);
    told(TOXAV_CALL_COMM_ENCODER_CURRENT_BITRATE, 180);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 1), QSize(1920, 1080));
    QVERIFY(switches.take(theFriend));
    quality.rate(theFriend, 600);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 2), QSize(1280, 720));
    told(TOXAV_CALL_COMM_ENCODER_CURRENT_BITRATE, 500);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 3), QSize(848, 480));
    // What else toxav tells is no rate of the video sent.
    told(TOXAV_CALL_COMM_DECODER_CURRENT_BITRATE, 4000);
    told(TOXAV_CALL_COMM_NETWORK_ROUND_TRIP_MS, 4000);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 4), QSize(848, 480));
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 20000), QSize(848, 480));
}

void TestCallVideoSetup::eachCallHasItsOwnLadder()
{
    CallVideoSetup::CallVideoQuality quality;
    quality.begin(theFriend, Choice::FullHd, 2000);
    quality.begin(theFriend + 1, Choice::Hd, 2000);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 0), QSize(1920, 1080));
    QCOMPARE(quality.next(theFriend + 1, QSize(1920, 1080), 0), QSize(1280, 720));
    quality.rate(theFriend + 1, 300);
    QCOMPARE(quality.next(theFriend, QSize(1920, 1080), 1), QSize(1920, 1080));
    QCOMPARE(quality.next(theFriend + 1, QSize(1920, 1080), 1), QSize(848, 480));
}

QTEST_GUILESS_MAIN(TestCallVideoSetup)
#include "callvideosetup_test.moc"
