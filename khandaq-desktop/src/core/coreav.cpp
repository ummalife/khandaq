/*
    Copyright © 2013 by Maxim Biro <nurupo.contributions@gmail.com>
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

#include "coreav.h"
#include "core.h"
#include "audio/iaudiosettings.h"
#include "src/core/avloop.h"
#include "src/core/callvideosetup.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/persistence/igroupsettings.h"
#include "src/video/corevideosource.h"
#include "src/video/ivideosettings.h"
#include "src/video/videoframe.h"
#include "util/compatiblerecursivemutex.h"
#include "util/toxcoreerrorparser.h"

#include <QCoreApplication>
#include <QDebug>
#include <QThread>
#include <QtConcurrent/QtConcurrentRun>

#include <tox/toxav.h>

#include <algorithm>
#include <cassert>
#include <chrono>
#include <vector>

/**
 * @fn void CoreAV::avInvite(uint32_t friendId, bool video)
 * @brief Sent when a friend calls us.
 * @param friendId Id of friend in call list.
 * @param video False if chat is audio only, true audio and video.
 *
 * @fn void CoreAV::avStart(uint32_t friendId, bool video)
 * @brief Sent when a call we initiated has started.
 * @param friendId Id of friend in call list.
 * @param video False if chat is audio only, true audio and video.
 *
 * @fn void CoreAV::avEnd(uint32_t friendId)
 * @brief Sent when a call was ended by the peer.
 * @param friendId Id of friend in call list.
 *
 * @var CoreAV::VIDEO_DEFAULT_BITRATE
 * @brief Where the video of a call starts, in kbit/s. KHANDAQ (parity 28.11.2026, calls #240):
 * 600, as on iOS (OCTVideoBitRateAdapter); it was 2500, more than a mobile link carries.
 *
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the most toxav takes the video of a
 * call to as it adapts to the link is the ceiling of Camera quality in force, 2000 kbit/s in HD
 * and 4000 in Full HD, as on the phones (CallVideoSetup::CallVideoQuality::ceilingKbps); it was
 * iOS's 1200 before. toxav's own climb stops at 2700 whatever the ceiling.
 */

/**
 * @var std::atomic_flag CoreAV::threadSwitchLock
 * @brief This flag is to be acquired before switching in a blocking way between the UI and CoreAV
 * thread.
 *
 * The CoreAV thread must have priority for the flag, other threads should back off or release it
 * quickly.
 * CoreAV needs to interface with three threads, the toxcore/Core thread that fires non-payload
 * toxav callbacks, the toxav/CoreAV thread that fires AV payload callbacks and manages
 * most of CoreAV's members, and the UI thread, which calls our [start/answer/cancel]Call functions
 * and which we call via signals.
 * When the UI calls us, we switch from the UI thread to the CoreAV thread to do the processing,
 * when toxcore fires a non-payload av callback, we do the processing in the CoreAV thread and then
 * switch to the UI thread to send it a signal. Both switches block both threads, so this would
 * deadlock.
 */

CoreAV::CoreAV(std::unique_ptr<ToxAV, ToxAVDeleter> toxav_, CompatibleRecursiveMutex& toxCoreLock,
               IAudioSettings& audioSettings_, IGroupSettings& groupSettings_,
               IVideoSettings& videoSettings_, CameraSource& cameraSource_)
    : audio{nullptr}
    , toxav{std::move(toxav_)}
    , coreavThread{new QThread{this}}
    , loop{new AvLoop{[this]() { return hasCalls(); }, [this]() { return process(); }, this}}
    , coreLock{toxCoreLock}
    , audioSettings{audioSettings_}
    , groupSettings{groupSettings_}
    , videoSettings{videoSettings_}
    , cameraSource{cameraSource_}
{
    assert(coreavThread);
    assert(loop);

    coreavThread->setObjectName("qTox CoreAV");
    moveToThread(coreavThread.get());

    connectCallbacks();

    connect(coreavThread.get(), &QThread::finished, loop, &AvLoop::stop);
    connect(coreavThread.get(), &QThread::started, loop, &AvLoop::wake);
}

void CoreAV::connectCallbacks()
{
    toxav_callback_call(toxav.get(), CoreAV::callCallback, this);
    toxav_callback_call_state(toxav.get(), CoreAV::stateCallback, this);
    toxav_callback_audio_bit_rate(toxav.get(), CoreAV::audioBitrateCallback, this);
    toxav_callback_video_bit_rate(toxav.get(), CoreAV::videoBitrateCallback, this);
    toxav_callback_audio_receive_frame(toxav.get(), CoreAV::audioFrameCallback, this);
    toxav_callback_video_receive_frame(toxav.get(), CoreAV::videoFrameCallback, this);
    toxav_callback_call_comm(toxav.get(), CoreAV::callCommCallback, this);
}

/**
 * @brief Factory method for CoreAV
 * @param core pointer to the Tox instance
 * @return CoreAV instance on success, {} on failure
 */
CoreAV::CoreAVPtr CoreAV::makeCoreAV(Tox* core, CompatibleRecursiveMutex& toxCoreLock,
                                     IAudioSettings& audioSettings, IGroupSettings& groupSettings,
                                     IVideoSettings& videoSettings, CameraSource& cameraSource)
{
    Toxav_Err_New err;
    std::unique_ptr<ToxAV, ToxAVDeleter> toxav{toxav_new(core, &err)};
    switch (err) {
    case TOXAV_ERR_NEW_OK:
        break;
    case TOXAV_ERR_NEW_MALLOC:
        qCritical() << "Failed to allocate resources for ToxAV";
        return {};
    case TOXAV_ERR_NEW_MULTIPLE:
        qCritical() << "Attempted to create multiple ToxAV instances";
        return {};
    case TOXAV_ERR_NEW_NULL:
        qCritical() << "Unexpected NULL parameter";
        return {};
    }

    assert(toxav != nullptr);

    return CoreAVPtr{new CoreAV{std::move(toxav), toxCoreLock, audioSettings,
        groupSettings, videoSettings, cameraSource}};
}

/**
 * @brief Set the audio backend
 * @param audio The audio backend to use
 * @note This must be called before starting CoreAV and audio must outlive CoreAV
 */
void CoreAV::setAudio(IAudioControl& newAudio)
{
    audio.exchange(&newAudio);
}

/**
 * @brief Get the audio backend used
 * @return Pointer to the audio backend
 * @note This is needed only for the case CoreAV needs to restart and the restarting class doesn't
 * have access to the audio backend and wants to keep it the same.
 */
IAudioControl* CoreAV::getAudio()
{
    return audio;
}

CoreAV::~CoreAV()
{
    /* Gracefully leave calls and group calls to avoid deadlocks in destructor */
    // KHANDAQ (01.12.2026): by their numbers, as each takes itself out of its map, and the CoreAV
    // and Core threads may still end one meanwhile.
    std::vector<uint32_t> friendNums;
    std::vector<int> groupNums;
    {
        QReadLocker locker{&callsLock};
        for (const auto& call : calls) {
            friendNums.push_back(call.first);
        }
        for (const auto& call : groupCalls) {
            groupNums.push_back(call.first);
        }
    }
    for (const uint32_t friendNum : friendNums) {
        cancelCall(friendNum);
    }
    for (const int groupNum : groupNums) {
        leaveGroupCall(groupNum);
    }

    assert(calls.empty());
    assert(groupCalls.empty());

    coreavThread->exit(0);
    coreavThread->wait();
}

/**
 * @brief Starts the CoreAV main loop that calls toxav's main loop
 */
void CoreAV::start()
{
    coreavThread->start();
}

/** Iterates toxav once, and returns in how many ms it wants to be iterated again (AvLoop). */
unsigned CoreAV::process()
{
    assert(QThread::currentThread() == coreavThread.get());
    toxav_iterate(toxav.get());
    return toxav_iteration_interval(toxav.get());
}

/**
 * KHANDAQ (power, 01.12.2026): whether toxav has a call to iterate (AvLoop), ringing or going on.
 */
bool CoreAV::hasCalls() const
{
    QReadLocker locker{&callsLock};
    return !calls.empty();
}

bool CoreAV::anyCall() const
{
    QReadLocker locker{&callsLock};
    return !calls.empty() || !groupCalls.empty();
}

bool CoreAV::anyFriendCall() const
{
    QReadLocker locker{&callsLock};
    return !calls.empty();
}

/**
 * @brief Checks the call status for a Tox friend.
 * @param f the friend to check
 * @return true, if call is started for the friend, false otherwise
 */
bool CoreAV::isCallStarted(const Friend* f) const
{
    QReadLocker locker{&callsLock};
    return f && (calls.find(f->getId()) != calls.end());
}

/**
 * @brief Checks the call status for a Tox group.
 * @param g the group to check
 * @return true, if call is started for the group, false otherwise
 */
bool CoreAV::isCallStarted(const Group* g) const
{
    QReadLocker locker{&callsLock};
    return g && (groupCalls.find(g->getId()) != groupCalls.end());
}

/**
 * @brief Checks the call status for a Tox friend.
 * @param f the friend to check
 * @return true, if call is active for the friend, false otherwise
 */
bool CoreAV::isCallActive(const Friend* f) const
{
    QReadLocker locker{&callsLock};
    auto it = calls.find(f->getId());
    if (it == calls.end()) {
        return false;
    }
    return isCallStarted(f) && it->second->isActive();
}

/**
 * @brief Checks the call status for a Tox group.
 * @param g the group to check
 * @return true, if the call is active for the group, false otherwise
 */
bool CoreAV::isCallActive(const Group* g) const
{
    QReadLocker locker{&callsLock};
    auto it = groupCalls.find(g->getId());
    if (it == groupCalls.end()) {
        return false;
    }
    return isCallStarted(g) && it->second->isActive();
}

bool CoreAV::isCallVideoEnabled(const Friend* f) const
{
    QReadLocker locker{&callsLock};
    auto it = calls.find(f->getId());
    return isCallStarted(f) && it->second->getVideoEnabled();
}

bool CoreAV::answerCall(uint32_t friendNum, bool video)
{
    return answerCall(friendNum, video, nullptr);
}

bool CoreAV::answerCall(uint32_t friendNum, bool video, CallError* error)
{
    // KHANDAQ (review of #240, 29.11.2026): Core's lock first, as the Core thread holds it when toxav
    // calls CoreAV back; toxav with callsLock free, for those callbacks take callsLock under the
    // mutexes toxav waits for here (CallVideoSetup); and callsLock only to find the call and to mark
    // or drop it. startCall and cancelCall go the same way.
    QMutexLocker coreLocker{&coreLock};

    qDebug() << QString("Answering call %1").arg(friendNum);
    bool ringing = false;
    {
        QReadLocker locker{&callsLock};
        ringing = calls.find(friendNum) != calls.end();
    }
    if (!ringing) {
        // The person hung up between the ring and the answer: the toxav thread ended the call.
        qWarning() << QString("Can't answer call %1, it is over").arg(friendNum);
        if (error) {
            error->kind = CallError::Kind::NotCalling;
            error->code = 0;
        }
        return false;
    }
    Toxav_Err_Answer err;

    const uint32_t videoBitrate = video ? VIDEO_DEFAULT_BITRATE : 0;
    if (toxav_answer(toxav.get(), friendNum, audioSettings.getAudioBitrate(),
                     videoBitrate, &err)) {
        QWriteLocker locker{&callsLock};
        const auto it = calls.find(friendNum);
        // A call the CoreAV thread ended right after the answer (the person went offline) is gone
        // from calls: its end comes after the answer (stateCallback), as it did before.
        if (it != calls.end()) {
            it->second->setActive(true);
        }
        return true;
    } else {
        qWarning() << "Failed to answer call with error" << err;
        if (error) {
            error->kind = err == TOXAV_ERR_ANSWER_FRIEND_NOT_CALLING ? CallError::Kind::NotCalling
                                                                     : CallError::Kind::Toxav;
            error->code = static_cast<int>(err);
        }
        Toxav_Err_Call_Control controlErr;
        toxav_call_control(toxav.get(), friendNum, TOXAV_CALL_CONTROL_CANCEL, &controlErr);
        PARSE_ERR(controlErr);
        QWriteLocker locker{&callsLock};
        calls.erase(friendNum);
        return false;
    }
}

bool CoreAV::startCall(uint32_t friendNum, bool video)
{
    return startCall(friendNum, video, nullptr);
}

bool CoreAV::startCall(uint32_t friendNum, bool video, CallError* error)
{
    // KHANDAQ (review of #240, 29.11.2026): in the order of answerCall.
    QMutexLocker coreLocker{&coreLock};

    qDebug() << QString("Starting call with %1").arg(friendNum);
    bool inCall = false;
    {
        QReadLocker locker{&callsLock};
        inCall = calls.find(friendNum) != calls.end();
    }
    if (inCall) {
        qWarning() << QString("Can't start call with %1, we're already in this call!").arg(friendNum);
        if (error) {
            error->kind = CallError::Kind::AlreadyInCall;
            error->code = 0;
        }
        return false;
    }

    uint32_t videoBitrate = video ? VIDEO_DEFAULT_BITRATE : 0;
    Toxav_Err_Call err;
    toxav_call(toxav.get(), friendNum, audioSettings.getAudioBitrate(), videoBitrate,
                    &err);
    if (!PARSE_ERR(err)) {
        if (error) {
            error->kind = err == TOXAV_ERR_CALL_FRIEND_ALREADY_IN_CALL ? CallError::Kind::AlreadyInCall
                          : err == TOXAV_ERR_CALL_FRIEND_NOT_CONNECTED ? CallError::Kind::Offline
                                                                       : CallError::Kind::Toxav;
            error->code = static_cast<int>(err);
        }
        return false;
    }

    // Audio backend must be set before making a call
    assert(audio != nullptr);
    ToxFriendCallPtr call = ToxFriendCallPtr(new ToxFriendCall(friendNum, video,
        *this, *audio, cameraSource));
    // Call object must be owned by this thread or there will be locking problems with Audio
    call->moveToThread(thread());
    assert(call != nullptr);
    // No call of this friend came in meanwhile: callCallback runs under Core's lock.
    QWriteLocker locker{&callsLock};
    // KHANDAQ (calls video, 30.11.2026): the video of the call starts on VP8.
    encoderSwitches.forget(friendNum);
    // KHANDAQ (task 55): in Camera quality as it is now, to the end of the call.
    callQuality.begin(friendNum, videoSettings.getCameraQuality(), VIDEO_DEFAULT_BITRATE);
    calls.emplace(friendNum, std::move(call));
    locker.unlock();
    loop->wake();
    return true;
}

bool CoreAV::cancelCall(uint32_t friendNum)
{
    // KHANDAQ (review of #240, 29.11.2026): in the order of answerCall. toxav_call_control waits for
    // the call's toxav_call_mutex, which the CoreAV thread holds while a frame of the call waits for
    // callsLock (toxav.c:356, 675): the call leaves calls once toxav has ended it.
    QMutexLocker coreLocker{&coreLock};

    qDebug() << QString("Cancelling call with %1").arg(friendNum);
    Toxav_Err_Call_Control err;
    toxav_call_control(toxav.get(), friendNum, TOXAV_CALL_CONTROL_CANCEL, &err);
    if (!PARSE_ERR(err)) {
        return false;
    }

    {
        QWriteLocker locker{&callsLock};
        calls.erase(friendNum);
    }

    emit avEnd(friendNum);
    return true;
}

void CoreAV::timeoutCall(uint32_t friendNum)
{
    // KHANDAQ (review of #240, 29.11.2026): without callsLock, which cancelCall takes after Core's
    // lock.
    if (!cancelCall(friendNum)) {
        qWarning() << QString("Failed to timeout call with %1").arg(friendNum);
        return;
    }
    qDebug() << "Call with friend" << friendNum << "timed out";
}

/**
 * @brief Send audio frame to a friend
 * @param callId Id of friend in call list.
 * @param pcm An array of audio samples (Pulse-code modulation).
 * @param samples Number of samples in this frame.
 * @param chans Number of audio channels.
 * @param rate Audio sampling rate used in this frame.
 * @return False only on error, but not if there's nothing to send.
 */
bool CoreAV::sendCallAudio(uint32_t callId, const int16_t* pcm, size_t samples, uint8_t chans,
                           uint32_t rate) const
{
    QReadLocker locker{&callsLock};

    auto it = calls.find(callId);
    if (it == calls.end()) {
        return false;
    }

    ToxFriendCall const& call = *it->second;

    if (call.getMuteMic() || !call.isActive()
        || !(call.getState() & TOXAV_FRIEND_CALL_STATE_ACCEPTING_A)) {
        return true;
    }

    // TOXAV_ERR_SEND_FRAME_SYNC means toxav failed to lock, retry 5 times in this case
    Toxav_Err_Send_Frame err;
    int retries = 0;
    do {
        if (!toxav_audio_send_frame(toxav.get(), callId, pcm, samples, chans, rate, &err)) {
            if (err == TOXAV_ERR_SEND_FRAME_SYNC) {
                ++retries;
                QThread::usleep(500);
            } else {
                qDebug() << "toxav_audio_send_frame error: " << err;
            }
        }
    } while (err == TOXAV_ERR_SEND_FRAME_SYNC && retries < 5);
    if (err == TOXAV_ERR_SEND_FRAME_SYNC) {
        qDebug() << "toxav_audio_send_frame error: Lock busy, dropping frame";
    }

    return true;
}

void CoreAV::sendCallVideo(uint32_t callId, std::shared_ptr<VideoFrame> vframe)
{
    // We might be running in the FFmpeg thread and holding the CameraSource lock
    // So be careful not to deadlock with anything while toxav locks in toxav_video_send_frame
    // KHANDAQ (review of #240, 29.11.2026): nor does any toxav function here run under callsLock,
    // for toxav calls back into CoreAV under the mutexes it waits for (CallVideoSetup).
    // KHANDAQ (task 55): the lines of the camera, on the short side of its frames.
    const QSize source = vframe->getSourceDimensions().size();
    const int lines = std::min(source.width(), source.height());
    const bool sending = CallVideoSetup::prepare(
        callsLock, calls, callId,
        [this, callId]() -> bool {
            qDebug() << "Restarting video stream to friend" << callId;
            QMutexLocker coreLocker{&coreLock};
            Toxav_Err_Bit_Rate_Set err;
            toxav_video_set_bit_rate(toxav.get(), callId, VIDEO_DEFAULT_BITRATE, &err);
            if (!PARSE_ERR(err)) {
                return false;
            }
            // KHANDAQ (task 55): the ladder goes on from the rate the video starts again at.
            callQuality.rate(callId, VIDEO_DEFAULT_BITRATE);
            return true;
        },
        // KHANDAQ (parity 28.11.2026, calls #240): toxav takes an encoder option only while the
        // call runs, and only when the call is not busy at that instant; a frame that finds it busy
        // leaves it to the next one.
        // KHANDAQ (task 55): the ceiling of Camera quality in force on the lines of the camera.
        [this, callId, lines]() -> bool {
            const int ceiling = callQuality.ceilingKbps(callId, lines);
            QMutexLocker coreLocker{&coreLock};
            TOXAV_ERR_OPTION_SET err;
            if (!toxav_option_set(toxav.get(), callId, TOXAV_ENCODER_VIDEO_MAX_BITRATE, ceiling,
                                  &err)) {
                return false;
            }
            qDebug() << "Video to friend" << callId << "goes up to" << ceiling << "kbit/s";
            return true;
        });
    if (!sending) {
        return;
    }

    // KHANDAQ (calls video, 30.11.2026): toxav started H.264 at 180 kbit/s; the video goes on
    // from where a call starts it, and the bandwidth control from there.
    if (encoderSwitches.take(callId)) {
        QMutexLocker coreLocker{&coreLock};
        Toxav_Err_Bit_Rate_Set err;
        if (toxav_video_set_bit_rate(toxav.get(), callId, VIDEO_DEFAULT_BITRATE, &err)) {
            // KHANDAQ (task 55): and the ladder from there (CallVideoSetup::told).
            callQuality.rate(callId, VIDEO_DEFAULT_BITRATE);
            qDebug() << "Video to friend" << callId << "starts H.264 at" << VIDEO_DEFAULT_BITRATE
                     << "kbit/s";
        } else {
            encoderSwitches.again(callId);
        }
    }

    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the whole picture of the camera at
    // the lines of the ladder of the call within Camera quality; no frame is fitted into 1280x720
    // and none is cropped.
    using std::chrono::duration_cast;
    using std::chrono::milliseconds;
    using std::chrono::steady_clock;
    const qint64 nowMs =
        duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
    ToxYUVFrame frame = vframe->toToxYUVFrame(callQuality.next(callId, source, nowMs));

    if (!frame) {
        return;
    }

    // TOXAV_ERR_SEND_FRAME_SYNC means toxav failed to lock, retry 5 times in this case
    // We don't want to be dropping iframes because of some lock held by toxav_iterate
    Toxav_Err_Send_Frame err;
    int retries = 0;
    do {
        // KHANDAQ (task 55): the send encodes the frame; how long it took tells the ladder.
        const steady_clock::time_point began = steady_clock::now();
        if (toxav_video_send_frame(toxav.get(), callId, frame.width, frame.height, frame.y,
                                   frame.u, frame.v, &err)) {
            callQuality.encoded(callId,
                                duration_cast<milliseconds>(steady_clock::now() - began).count());
        } else {
            if (err == TOXAV_ERR_SEND_FRAME_SYNC) {
                ++retries;
                QThread::usleep(500);
            } else {
                qDebug() << "toxav_video_send_frame error: " << err;
            }
        }
    } while (err == TOXAV_ERR_SEND_FRAME_SYNC && retries < 5);
    if (err == TOXAV_ERR_SEND_FRAME_SYNC) {
        qDebug() << "toxav_video_send_frame error: Lock busy, dropping frame";
    }
}

/**
 * @brief Toggles the mute state of the call's input (microphone).
 * @param f The friend assigned to the call
 */
void CoreAV::toggleMuteCallInput(const Friend* f)
{
    QWriteLocker locker{&callsLock};

    auto it = calls.find(f->getId());
    if (f && (it != calls.end())) {
        ToxCall& call = *it->second;
        call.setMuteMic(!call.getMuteMic());
    }
}

/**
 * @brief Toggles the mute state of the call's output (speaker).
 * @param f The friend assigned to the call
 */
void CoreAV::toggleMuteCallOutput(const Friend* f)
{
    QWriteLocker locker{&callsLock};

    auto it = calls.find(f->getId());
    if (f && (it != calls.end())) {
        ToxCall& call = *it->second;
        call.setMuteVol(!call.getMuteVol());
    }
}

/**
 * @brief Called from Tox API when group call receives audio data.
 *
 * @param[in] tox          the Tox object
 * @param[in] group        the group number
 * @param[in] peer         the peer number
 * @param[in] data         the audio data to playback
 * @param[in] samples      the audio samples
 * @param[in] channels     the audio channels
 * @param[in] sample_rate  the audio sample rate
 * @param[in] core         the qTox Core class
 */
void CoreAV::groupCallCallback(void* tox, uint32_t group, uint32_t peer, const int16_t* data,
                               unsigned samples, uint8_t channels, uint32_t sample_rate, void* core)
{
    /*
     * Currently group call audio decoding is handled in the Tox thread by c-toxcore,
     * so we can be sure that this function is always called from the Core thread.
     * To change this, an API change in c-toxcore is needed and this function probably must be
     * changed.
     * See https://github.com/TokTok/c-toxcore/issues/1364 for details.
     */

    std::ignore = tox;
    Core* c = static_cast<Core*>(core);
    CoreAV* cav = c->getAv();

    QReadLocker locker{&cav->callsLock};

    const ToxPk peerPk = c->getGroupPeerPk(group, peer);
    // KHANDAQ (GRP-09): the voice of a member hidden here is not played
    // (docs/DESIGN-group-mentions-hidden.md 3.3 rule 6).
    if (cav->groupSettings.getHiddenMembers().contains(peerPk.toString())) {
        return;
    }

    auto it = cav->groupCalls.find(group);
    if (it == cav->groupCalls.end()) {
        return;
    }

    ToxGroupCall& call = *it->second;

    if (call.getMuteVol() || !call.isActive()) {
        return;
    }

    call.playAudioBuffer(peerPk, data, samples, channels, sample_rate);
}

/**
 * @brief Called from core to make sure the source for that peer is invalidated when they leave.
 * @param group Group Index
 * @param peer Peer Index
 */
void CoreAV::invalidateGroupCallPeerSource(const Group& group, ToxPk peerPk)
{
    QWriteLocker locker{&callsLock};

    auto it = groupCalls.find(group.getId());
    if (it == groupCalls.end()) {
        return;
    }
    it->second->removePeer(peerPk);
}

/**
 * @brief Get a call's video source.
 * @param friendNum Id of friend in call list.
 * @return Video surface to show
 */
VideoSource* CoreAV::getVideoSourceFromCall(int friendNum) const
{
    QReadLocker locker{&callsLock};

    auto it = calls.find(friendNum);
    if (it == calls.end()) {
        qWarning() << "CoreAV::getVideoSourceFromCall: No such call, possibly cancelled";
        return nullptr;
    }

    return it->second->getVideoSource();
}

/**
 * @brief Starts a call in an existing AV groupchat.
 * @note Call from the GUI thread.
 * @param groupId Id of group to join
 */
void CoreAV::joinGroupCall(const Group& group)
{
    QWriteLocker locker{&callsLock};

    qDebug() << QString("Joining group call %1").arg(group.getId());

    // Audio backend must be set before starting a call
    assert(audio != nullptr);

    ToxGroupCallPtr groupcall = ToxGroupCallPtr(new ToxGroupCall{group, *this, *audio});
    // Call Objects must be owned by CoreAV or there will be locking problems with Audio
    groupcall->moveToThread(thread());
    assert(groupcall != nullptr);
    auto ret = groupCalls.emplace(group.getId(), std::move(groupcall));
    if (ret.second == false) {
        qWarning() << "This group call already exists, not joining!";
        return;
    }
    ret.first->second->setActive(true);
}

/**
 * @brief Will not leave the group, just stop the call.
 * @note Call from the GUI thread.
 * @param groupId Id of group to leave
 */
void CoreAV::leaveGroupCall(int groupNum)
{
    QWriteLocker locker{&callsLock};

    qDebug() << QString("Leaving group call %1").arg(groupNum);

    groupCalls.erase(groupNum);
}

bool CoreAV::sendGroupCallAudio(int groupNum, const int16_t* pcm, size_t samples, uint8_t chans,
                                uint32_t rate) const
{
    QReadLocker locker{&callsLock};

    std::map<int, ToxGroupCallPtr>::const_iterator it = groupCalls.find(groupNum);
    if (it == groupCalls.end()) {
        return false;
    }

    if (!it->second->isActive() || it->second->getMuteMic()) {
        return true;
    }

    if (toxav_group_send_audio(toxav_get_tox(toxav.get()), groupNum, pcm, samples, chans, rate) != 0)
        qDebug() << "toxav_group_send_audio error";

    return true;
}

/**
 * @brief Mutes or unmutes the group call's input (microphone).
 * @param g The group
 * @param mute True to mute, false to unmute
 */
void CoreAV::muteCallInput(const Group* g, bool mute)
{
    QWriteLocker locker{&callsLock};

    auto it = groupCalls.find(g->getId());
    if (g && (it != groupCalls.end())) {
        it->second->setMuteMic(mute);
    }
}

/**
 * @brief Mutes or unmutes the group call's output (speaker).
 * @param g The group
 * @param mute True to mute, false to unmute
 */
void CoreAV::muteCallOutput(const Group* g, bool mute)
{
    QWriteLocker locker{&callsLock};

    auto it = groupCalls.find(g->getId());
    if (g && (it != groupCalls.end())) {
        it->second->setMuteVol(mute);
    }
}

/**
 * @brief Returns the group calls input (microphone) state.
 * @param groupId The group id to check
 * @return true when muted, false otherwise
 */
bool CoreAV::isGroupCallInputMuted(const Group* g) const
{
    QReadLocker locker{&callsLock};

    if (!g) {
        return false;
    }

    const uint32_t groupId = g->getId();
    auto it = groupCalls.find(groupId);
    return (it != groupCalls.end()) && it->second->getMuteMic();
}

/**
 * @brief Returns the group calls output (speaker) state.
 * @param groupId The group id to check
 * @return true when muted, false otherwise
 */
bool CoreAV::isGroupCallOutputMuted(const Group* g) const
{
    QReadLocker locker{&callsLock};

    if (!g) {
        return false;
    }

    const uint32_t groupId = g->getId();
    auto it = groupCalls.find(groupId);
    return (it != groupCalls.end()) && it->second->getMuteVol();
}

/**
 * @brief Returns the calls input (microphone) mute state.
 * @param f The friend to check
 * @return true when muted, false otherwise
 */
bool CoreAV::isCallInputMuted(const Friend* f) const
{
    QReadLocker locker{&callsLock};

    if (!f) {
        return false;
    }
    const uint32_t friendId = f->getId();
    auto it = calls.find(friendId);
    return (it != calls.end()) && it->second->getMuteMic();
}

/**
 * @brief Returns the calls output (speaker) mute state.
 * @param friendId The friend to check
 * @return true when muted, false otherwise
 */
bool CoreAV::isCallOutputMuted(const Friend* f) const
{
    QReadLocker locker{&callsLock};

    if (!f) {
        return false;
    }
    const uint32_t friendId = f->getId();
    auto it = calls.find(friendId);
    return (it != calls.end()) && it->second->getMuteVol();
}

/**
 * @brief Signal to all peers that we're not sending video anymore.
 * @note The next frame sent cancels this.
 */
void CoreAV::sendNoVideo()
{
    // We don't change the audio bitrate, but we signal that we're not sending video anymore
    qDebug() << "CoreAV: Signaling end of video sending";
    // KHANDAQ (review of #240, 29.11.2026): with callsLock free while toxav works, as for a frame
    // (CallVideoSetup).
    CallVideoSetup::stop(callsLock, calls,
                         [this](uint32_t friendNum) -> bool { return stopVideoTo(friendNum); });
}

bool CoreAV::stopVideoTo(uint32_t friendNum)
{
    // KHANDAQ (review of #240, 29.11.2026): under Core's lock, as the restart of a frame: toxav
    // tells the other side through tox, which tox_iterate works on meanwhile.
    QMutexLocker coreLocker{&coreLock};
    Toxav_Err_Bit_Rate_Set err;
    toxav_video_set_bit_rate(toxav.get(), friendNum, 0, &err);
    return PARSE_ERR(err);
}

bool CoreAV::setCallCameraOff(uint32_t friendNum, bool off)
{
    {
        QWriteLocker locker{&callsLock};
        const auto it = calls.find(friendNum);
        if (it == calls.end() || !it->second->getVideoEnabled()) {
            return false;
        }
        if (it->second->getCameraOff() == off) {
            return true;
        }
        // Marked first, under the lock prepare reads it under: a frame on its way now goes no
        // more, nor restarts the video stopped below.
        it->second->setCameraOff(off);
    }
    qDebug() << "CoreAV: our camera" << (off ? "off" : "on") << "in the call with" << friendNum;
    if (off) {
        // With callsLock free while toxav works (CallVideoSetup). On: the next frame restarts it.
        CallVideoSetup::stopOne(callsLock, calls, friendNum,
                                [this](uint32_t num) -> bool { return stopVideoTo(num); });
    }
    return true;
}

bool CoreAV::isCallCameraOff(uint32_t friendNum) const
{
    QReadLocker locker{&callsLock};
    const auto it = calls.find(friendNum);
    return it != calls.end() && it->second->getCameraOff();
}

void CoreAV::callCallback(ToxAV* toxav, uint32_t friendNum, bool audio, bool video, void* vSelf)
{
    CoreAV* self = static_cast<CoreAV*>(vSelf);

    QWriteLocker locker{&self->callsLock};

    // Audio backend must be set before receiving a call
    assert(self->audio != nullptr);
    ToxFriendCallPtr call = ToxFriendCallPtr(new ToxFriendCall{friendNum, video,
        *self, *self->audio, self->cameraSource});
    // Call object must be owned by CoreAV thread or there will be locking problems with Audio
    call->moveToThread(self->thread());
    assert(call != nullptr);

    // KHANDAQ (calls video, 30.11.2026): the video of the call starts on VP8.
    self->encoderSwitches.forget(friendNum);
    auto it = self->calls.emplace(friendNum, std::move(call));
    if (it.second) {
        // KHANDAQ (task 55): in Camera quality as it is now, to the end of the call.
        self->callQuality.begin(friendNum, self->videoSettings.getCameraQuality(),
                                VIDEO_DEFAULT_BITRATE);
    }
    if (it.second == false) {
        // KHANDAQ (review of #240, 29.11.2026): toxav with callsLock free, as in answerCall.
        locker.unlock();
        qWarning() << QString("Rejecting call invite from %1, we're already in that call!").arg(friendNum);
        Toxav_Err_Call_Control err;
        toxav_call_control(toxav, friendNum, TOXAV_CALL_CONTROL_CANCEL, &err);
        PARSE_ERR(err);
        return;
    }
    qDebug() << QString("Received call invite from %1").arg(friendNum);

    // We don't get a state callback when answering, so fill the state ourselves in advance
    int state = 0;
    if (audio)
        state |= TOXAV_FRIEND_CALL_STATE_SENDING_A | TOXAV_FRIEND_CALL_STATE_ACCEPTING_A;
    if (video)
        state |= TOXAV_FRIEND_CALL_STATE_SENDING_V | TOXAV_FRIEND_CALL_STATE_ACCEPTING_V;
    it.first->second->setState(static_cast<TOXAV_FRIEND_CALL_STATE>(state));

    // Must explicitely unlock, because a deadlock can happen via ChatForm/Audio
    locker.unlock();

    self->loop->wake();
    emit self->avInvite(friendNum, video);
}

void CoreAV::stateCallback(ToxAV* toxav, uint32_t friendNum, uint32_t state, void* vSelf)
{
    std::ignore = toxav;
    CoreAV* self = static_cast<CoreAV*>(vSelf);

    // we must unlock this lock before emitting any signals
    QWriteLocker locker{&self->callsLock};

    auto it = self->calls.find(friendNum);
    if (it == self->calls.end()) {
        qWarning() << QString("stateCallback called, but call %1 is already dead").arg(friendNum);
        return;
    }

    ToxFriendCall& call = *it->second;

    if (state & TOXAV_FRIEND_CALL_STATE_ERROR) {
        qWarning() << "Call with friend" << friendNum << "died of unnatural causes!";
        self->calls.erase(friendNum);
        locker.unlock();
        emit self->avEnd(friendNum, true);
    } else if (state & TOXAV_FRIEND_CALL_STATE_FINISHED) {
        qDebug() << "Call with friend" << friendNum << "finished quietly";
        self->calls.erase(friendNum);
        locker.unlock();
        emit self->avEnd(friendNum);
    } else {
        // If our state was null, we started the call and were still ringing
        if (!call.getState() && state) {
            call.setActive(true);
            bool videoEnabled = call.getVideoEnabled();
            call.setState(static_cast<TOXAV_FRIEND_CALL_STATE>(state));
            locker.unlock();
            emit self->avStart(friendNum, videoEnabled);
        } else if ((call.getState() & TOXAV_FRIEND_CALL_STATE_SENDING_V)
                   && !(state & TOXAV_FRIEND_CALL_STATE_SENDING_V)) {
            qDebug() << "Friend" << friendNum << "stopped sending video";
            if (call.getVideoSource()) {
                call.getVideoSource()->stopSource();
            }

            call.setState(static_cast<TOXAV_FRIEND_CALL_STATE>(state));
        } else if (!(call.getState() & TOXAV_FRIEND_CALL_STATE_SENDING_V)
                   && (state & TOXAV_FRIEND_CALL_STATE_SENDING_V)) {
            // Workaround toxav sometimes firing callbacks for "send last frame" -> "stop sending
            // video"
            // out of orders (even though they were sent in order by the other end).
            // We simply stop the videoSource from emitting anything while the other end says it's
            // not sending
            if (call.getVideoSource()) {
                call.getVideoSource()->restartSource();
            }

            call.setState(static_cast<TOXAV_FRIEND_CALL_STATE>(state));
        }
    }
}

// This is only a dummy implementation for now
void CoreAV::bitrateCallback(ToxAV* toxav, uint32_t friendNum, uint32_t arate, uint32_t vrate,
                             void* vSelf)
{
    CoreAV* self = static_cast<CoreAV*>(vSelf);
    std::ignore = self;
    std::ignore = toxav;

    qDebug() << "Recommended bitrate with" << friendNum << " is now " << arate << "/" << vrate
             << ", ignoring it";
}

// This is only a dummy implementation for now
void CoreAV::audioBitrateCallback(ToxAV* toxav, uint32_t friendNum, uint32_t rate, void* vSelf)
{
    CoreAV* self = static_cast<CoreAV*>(vSelf);
    std::ignore = self;
    std::ignore = toxav;

    qDebug() << "Recommended audio bitrate with" << friendNum << " is now " << rate << ", ignoring it";
}

// This is only a dummy implementation for now
void CoreAV::videoBitrateCallback(ToxAV* toxav, uint32_t friendNum, uint32_t rate, void* vSelf)
{
    CoreAV* self = static_cast<CoreAV*>(vSelf);
    std::ignore = self;
    std::ignore = toxav;

    qDebug() << "Recommended video bitrate with" << friendNum << " is now " << rate << ", ignoring it";
}

/**
 * KHANDAQ (calls video, 30.11.2026): what toxav tells of a call. It runs under toxav's mutexes, on
 * the thread of the camera or of CoreAV: it only notes which encoder the video uses
 * (CallVideoSetup::EncoderSwitches), for the next frame.
 */
void CoreAV::callCommCallback(ToxAV* toxAV, uint32_t friendNum, TOXAV_CALL_COMM_INFO info,
                              int64_t number, void* vSelf)
{
    std::ignore = toxAV;
    CoreAV* self = static_cast<CoreAV*>(vSelf);
    // KHANDAQ (task 55): the encoder in use, and the rate of the video for its ladder.
    CallVideoSetup::told(self->encoderSwitches, self->callQuality, friendNum, info, number);
}

void CoreAV::audioFrameCallback(ToxAV* toxAV, uint32_t friendNum, const int16_t* pcm, size_t sampleCount,
                                uint8_t channels, uint32_t samplingRate, void* vSelf)
{
    std::ignore = toxAV;
    CoreAV* self = static_cast<CoreAV*>(vSelf);
    // This callback should come from the CoreAV thread
    assert(QThread::currentThread() == self->coreavThread.get());
    QReadLocker locker{&self->callsLock};

    auto it = self->calls.find(friendNum);
    if (it == self->calls.end()) {
        return;
    }

    ToxFriendCall& call = *it->second;

    if (call.getMuteVol()) {
        return;
    }

    call.playAudioBuffer(pcm, sampleCount, channels, samplingRate);
}

void CoreAV::videoFrameCallback(ToxAV* toxAV, uint32_t friendNum, uint16_t w, uint16_t h,
                                const uint8_t* y, const uint8_t* u, const uint8_t* v,
                                int32_t ystride, int32_t ustride, int32_t vstride, void* vSelf)
{
    std::ignore = toxAV;
    auto self = static_cast<CoreAV*>(vSelf);
    // This callback should come from the CoreAV thread
    assert(QThread::currentThread() == self->coreavThread.get());
    QReadLocker locker{&self->callsLock};

    auto it = self->calls.find(friendNum);
    if (it == self->calls.end()) {
        return;
    }

    CoreVideoSource* videoSource = it->second->getVideoSource();
    if (!videoSource) {
        return;
    }

    vpx_image frame;
    frame.d_h = h;
    frame.d_w = w;
    frame.planes[0] = const_cast<uint8_t*>(y);
    frame.planes[1] = const_cast<uint8_t*>(u);
    frame.planes[2] = const_cast<uint8_t*>(v);
    frame.stride[0] = ystride;
    frame.stride[1] = ustride;
    frame.stride[2] = vstride;

    videoSource->pushFrame(&frame);
}
