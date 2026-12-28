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

#include "src/model/air/aircameraquality.h"
#include "src/video/callvideoladder.h"

#include <QMutex>
#include <QMutexLocker>
#include <QReadLocker>
#include <QReadWriteLock>
#include <QSize>
#include <QWriteLocker>
#include <QtGlobal>

#include <tox/toxav.h>

#include <algorithm>
#include <cstdint>
#include <map>
#include <set>
#include <utility>
#include <vector>

/**
 * KHANDAQ (review of #240, 29.11.2026): how CoreAV has toxav change the video of a friend call, from
 * the thread of the camera (CoreAV::sendCallVideo) and from the settings (CoreAV::sendNoVideo): with
 * CoreAV::callsLock free while toxav works.
 *
 * toxav calls CoreAV back under its own mutexes, and the callbacks take callsLock: on the Core
 * thread, in tox_iterate under Core's lock, under toxav's av->mutex (a call, the state of a call,
 * the audio of a group); on the CoreAV thread, in toxav_iterate, under the call's toxav_call_mutex
 * (its audio and video frames). toxav's functions wait for those mutexes: toxav_option_set and
 * toxav_video_set_bit_rate for av->mutex, and CoreAV calls them under Core's lock, which
 * tox_iterate holds; toxav_video_send_frame for the call's toxav_call_mutex. Called under
 * callsLock, each could wait for a thread that waits for callsLock, and the camera, the network,
 * the sound of the call and the window stood still.
 *
 * So callsLock is held to read what a call needs and to mark what toxav took, and let go between.
 * A call is marked only while it is still the one that was read (getSerial): one that ended and
 * began again with the same friend in between is another, whose own frames have toxav take it.
 * And a restart is marked only while the video was not stopped since the read (getVideoStops): the
 * stop may have come after the restart in toxav.
 *
 * Calls is CoreAV's map of friend numbers to their calls (CoreAV::ToxFriendCallPtr).
 */
namespace CallVideoSetup {

/** What toxav took for a call. */
enum class Taken
{
    /** The video it had stopped goes again: ToxCall::setNullVideoBitrate(false). */
    Restart,
    /** It holds the video to the ceiling of the call: ToxCall::setVideoBitrateCapped(true). */
    Cap,
    /** It stopped the video: ToxCall::setNullVideoBitrate(true) and ToxCall::countVideoStop(). */
    Stop,
};

/** A call as a step read it under lock: which call it was, and how often its video had stopped. */
struct Seen
{
    /** ToxCall::getSerial. */
    quint64 serial;
    /** ToxCall::getVideoStops. */
    quint64 stops;
};

/**
 * Under lock: marks the call of friendNum with what toxav took, if it is still the call seen. A
 * restart is marked only while toxav stopped the video no more since: the stop of the settings
 * between the read and the mark may have come after the restart in toxav, and then the video is
 * stopped, and the next frame restarts it (prepare). Returns whether the call was marked.
 */
template <typename Calls>
bool mark(QReadWriteLock& lock, Calls& calls, uint32_t friendNum, const Seen& seen, Taken taken)
{
    QWriteLocker locker{&lock};
    const auto it = calls.find(friendNum);
    if (it == calls.end() || it->second->getSerial() != seen.serial) {
        return false;
    }
    auto& call = *it->second;
    switch (taken) {
    case Taken::Restart:
        if (call.getVideoStops() != seen.stops) {
            return false;
        }
        call.setNullVideoBitrate(false);
        break;
    case Taken::Cap:
        call.setVideoBitrateCapped(true);
        break;
    case Taken::Stop:
        call.setNullVideoBitrate(true);
        call.countVideoStop();
        break;
    }
    return true;
}

/**
 * Before a frame of video to friendNum goes: whether it goes, which needs a call sending video now
 * (video on, active, the other side accepting video). What toxav has still to take for that call, it
 * takes first, with lock free: restart() the video toxav stopped (stop), and while that fails the
 * frame does not go; cap() the most toxav takes the video to. Each says whether toxav took it; what
 * toxav did not take, the next frame tries again.
 */
template <typename Calls, typename Restart, typename Cap>
bool prepare(QReadWriteLock& lock, Calls& calls, uint32_t friendNum, Restart restart, Cap cap)
{
    Seen seen{0, 0};
    bool restarting = false;
    bool capping = false;
    {
        QReadLocker locker{&lock};
        const auto it = calls.find(friendNum);
        if (it == calls.end()) {
            return false;
        }
        const auto& call = *it->second;
        // KHANDAQ (CALL-04, 13.12.2026): nor while our camera is off in the call: a frame that was
        // on its way as the camera went off would restart the video stop() stopped.
        if (!call.getVideoEnabled() || !call.isActive() || call.getCameraOff()
            || !(call.getState() & TOXAV_FRIEND_CALL_STATE_ACCEPTING_V)) {
            return false;
        }
        seen = Seen{call.getSerial(), call.getVideoStops()};
        restarting = call.getNullVideoBitrate();
        capping = !call.getVideoBitrateCapped();
    }
    if (restarting) {
        if (!restart()) {
            return false;
        }
        mark(lock, calls, friendNum, seen, Taken::Restart);
    }
    if (capping && cap()) {
        mark(lock, calls, friendNum, seen, Taken::Cap);
    }
    return true;
}

/**
 * KHANDAQ (CALL-04, 13.12.2026): has toxav stop the video of the call of friendNum alone,
 * stopVideo(friendNum) with lock free, and marks it as stop() does. Returns whether toxav stopped
 * it; false without a call.
 */
template <typename Calls, typename Stop>
bool stopOne(QReadWriteLock& lock, Calls& calls, uint32_t friendNum, Stop stopVideo)
{
    Seen seen{0, 0};
    {
        QReadLocker locker{&lock};
        const auto it = calls.find(friendNum);
        if (it == calls.end()) {
            return false;
        }
        seen = Seen{it->second->getSerial(), it->second->getVideoStops()};
    }
    if (!stopVideo(friendNum)) {
        return false;
    }
    mark(lock, calls, friendNum, seen, Taken::Stop);
    return true;
}

/**
 * Has toxav stop the video of every call, stopVideo(friendNum) for each with lock free, and marks
 * the calls whose video it stopped, so that their next frame has it start again (prepare).
 */
template <typename Calls, typename Stop>
void stop(QReadWriteLock& lock, Calls& calls, Stop stopVideo)
{
    std::vector<std::pair<uint32_t, Seen>> sending;
    {
        QReadLocker locker{&lock};
        for (const auto& entry : calls) {
            sending.push_back(std::make_pair(
                entry.first, Seen{entry.second->getSerial(), entry.second->getVideoStops()}));
        }
    }
    for (const auto& one : sending) {
        if (stopVideo(one.first)) {
            mark(lock, calls, one.first, one.second, Taken::Stop);
        }
    }
}

/**
 * KHANDAQ (calls video, 30.11.2026): the calls whose video toxav switched to H.264. toxav switches
 * when the other side says it decodes H.264, and starts that encoder at 180 kbit/s
 * (VIDEO_BITRATE_INITIAL_VALUE_H264), under a third of what the call had: blocks for as long as its
 * bandwidth control takes to climb back. It tells the encoder of a call through its call_comm
 * callback, under the call's mutex: the switch is noted here, under a lock that holds nothing else,
 * and the next frame of the call sets CoreAV::VIDEO_DEFAULT_BITRATE with every lock free
 * (CoreAV::sendCallVideo).
 */
class EncoderSwitches
{
public:
    /** toxav's call_comm callback: what the video of friendNum is encoded with now. */
    void inUse(uint32_t friendNum, TOXAV_CALL_COMM_INFO info)
    {
        bool h264 = false;
        switch (info) {
        case TOXAV_CALL_COMM_ENCODER_IN_USE_H264:
        case TOXAV_CALL_COMM_ENCODER_IN_USE_H264_OMX_PI:
            h264 = true;
            break;
        case TOXAV_CALL_COMM_ENCODER_IN_USE_VP8:
        case TOXAV_CALL_COMM_ENCODER_IN_USE_H265:
            break;
        default:
            return;
        }
        QMutexLocker locker{&lock};
        // A call starts on VP8 (forget); toxav tells the encoder again every so often.
        bool& was = h264s[friendNum];
        if (h264 && !was) {
            switched.insert(friendNum);
        } else if (!h264) {
            switched.erase(friendNum);
        }
        was = h264;
    }

    /** Whether the video of friendNum went to H.264 since the last take, which this one is. */
    bool take(uint32_t friendNum)
    {
        QMutexLocker locker{&lock};
        return switched.erase(friendNum) > 0;
    }

    /** What a take found toxav did not take: the next frame tries again, while still on H.264. */
    void again(uint32_t friendNum)
    {
        QMutexLocker locker{&lock};
        const auto it = h264s.find(friendNum);
        if (it != h264s.end() && it->second) {
            switched.insert(friendNum);
        }
    }

    /** A call with friendNum begins: its video starts on VP8. */
    void forget(uint32_t friendNum)
    {
        QMutexLocker locker{&lock};
        h264s.erase(friendNum);
        switched.erase(friendNum);
    }

    /**
     * KHANDAQ (task 55): whether a switch of friendNum to H.264 waits for a frame to take it: the
     * 180 kbit/s toxav starts the encoder at until then is not the rate of the call.
     */
    bool pending(uint32_t friendNum)
    {
        QMutexLocker locker{&lock};
        return switched.count(friendNum) > 0;
    }

private:
    QMutex lock;
    std::map<uint32_t, bool> h264s;
    std::set<uint32_t> switched;
};

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the picture of each call: Camera
 * quality as it was when the call began, the rate toxav reported last and the ladder of the size
 * (CallVideoLadder). The thread of the camera asks for the size of each frame (next), tells how
 * long its encode took (encoded) and reads the most the video climbs to (ceilingKbps); toxav's
 * call_comm callback tells the rate (told). Under a lock that holds nothing else, taken with
 * CoreAV::callsLock held or free.
 */
class CallVideoQuality
{
public:
    /** A call with friendNum begins in chosen, its video at kbps: its ladder starts afresh. */
    void begin(uint32_t friendNum, Air::CameraQuality::Choice chosen, qint64 kbps)
    {
        QMutexLocker locker{&lock};
        Call& call = calls[friendNum];
        call.chosen = chosen;
        call.kbps = kbps;
        call.ladder.reset();
    }

    /** The rate toxav sends the video of friendNum at now, in kbit/s. */
    void rate(uint32_t friendNum, qint64 kbps)
    {
        QMutexLocker locker{&lock};
        const auto it = calls.find(friendNum);
        if (it != calls.end()) {
            it->second.kbps = kbps;
        }
    }

    /**
     * The size a frame of size goes at to friendNum at nowMs, a clock that only goes on: the rung
     * of the ladder within the lines of the quality, with even sides (as toxav's H.264 needs).
     * Without a call, at the lines of HD at most.
     */
    QSize next(uint32_t friendNum, const QSize& size, qint64 nowMs)
    {
        using Air::CameraQuality::callLines;
        const int side = std::min(size.width(), size.height());
        QSize sent;
        {
            QMutexLocker locker{&lock};
            const auto it = calls.find(friendNum);
            if (it == calls.end()) {
                sent = CallVideoLadder::size(
                    size, std::min(side, callLines(Air::CameraQuality::Choice::Hd)));
            } else {
                Call& call = it->second;
                const int lines = std::min(side, callLines(call.chosen));
                sent = CallVideoLadder::size(size, call.ladder.shortSide(lines, call.kbps, nowMs));
            }
        }
        return QSize(sent.width() & ~1, sent.height() & ~1);
    }

    /** How long the encode of the frame just sent to friendNum took, in ms. */
    void encoded(uint32_t friendNum, qint64 ms)
    {
        QMutexLocker locker{&lock};
        const auto it = calls.find(friendNum);
        if (it != calls.end()) {
            it->second.ladder.encoded(ms);
        }
    }

    /**
     * The most the video of friendNum climbs to, in kbit/s, from a camera of lines on its short
     * side: that of the quality in force (Air::CameraQuality::acting); without a call, of HD.
     */
    int ceilingKbps(uint32_t friendNum, int lines) const
    {
        using Air::CameraQuality::Choice;
        QMutexLocker locker{&lock};
        const auto it = calls.find(friendNum);
        const Choice chosen = it == calls.end() ? Choice::Hd : it->second.chosen;
        return Air::CameraQuality::callCeilingKbps(Air::CameraQuality::acting(chosen, lines));
    }

private:
    struct Call
    {
        Air::CameraQuality::Choice chosen = Air::CameraQuality::Choice::Hd;
        qint64 kbps = 0;
        CallVideoLadder ladder;
    };

    mutable QMutex lock;
    std::map<uint32_t, Call> calls;
};

/**
 * KHANDAQ (task 55): toxav's call_comm callback, under toxav's mutexes: the encoder of friendNum
 * (EncoderSwitches::inUse) and the rate of its video, but for the 180 kbit/s of a switch to H.264
 * not taken yet (EncoderSwitches::pending).
 */
inline void told(EncoderSwitches& switches, CallVideoQuality& quality, uint32_t friendNum,
                 TOXAV_CALL_COMM_INFO info, int64_t number)
{
    switches.inUse(friendNum, info);
    if (info == TOXAV_CALL_COMM_ENCODER_CURRENT_BITRATE && !switches.pending(friendNum)) {
        quality.rate(friendNum, number);
    }
}

} // namespace CallVideoSetup
