/*
    Copyright © 2019 by The qTox Project Contributors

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

#include "src/core/toxcall.h"
#include "audio/audio.h"
#include "src/core/coreav.h"
#include "src/core/toxcallaudio.h"
#include "src/model/group.h"
#include "src/persistence/settings.h"
#include "src/video/camerasource.h"
#include "src/video/corevideosource.h"
#include <QThread>
#include <QTimer>
#include <QtConcurrent/QtConcurrent>

#include <atomic>

namespace {
// KHANDAQ (review of #240, 29.11.2026): the serial of the last call made (ToxCall::getSerial).
std::atomic<quint64> lastCallSerial{0};
} // namespace

/**
 * @var uint32_t ToxCall::callId
 * @brief Could be a friendNum or groupNum, must uniquely identify the call. Do not modify!
 *
 * @var bool ToxCall::inactive
 * @brief True while we're not participating. (stopped group call, ringing but hasn't started yet,
 * ...)
 *
 * @var bool ToxFriendCall::videoEnabled
 * @brief True if our user asked for a video call, sending and recieving.
 *
 * @var bool ToxFriendCall::nullVideoBitrate
 * @brief True if our video bitrate is zero, i.e. if the device is closed.
 *
 * @var TOXAV_FRIEND_CALL_STATE ToxFriendCall::state
 * @brief State of the peer (not ours!)
 *
 * @var QMap ToxGroupCall::peers
 * @brief Keeps sources for users in group calls.
 */

ToxCall::ToxCall(bool VideoEnabled_, CoreAV& av_, IAudioControl& audio_)
    : av{&av_}
    , audio(audio_)
    , videoEnabled{VideoEnabled_}
    , serial{++lastCallSerial}
{}

ToxCall::~ToxCall()
{
    if (videoEnabled) {
        QObject::disconnect(videoInConn);
    }
}

bool ToxCall::isActive() const
{
    return active;
}

void ToxCall::setActive(bool value)
{
    active = value;
}

bool ToxCall::getMuteVol() const
{
    return muteVol;
}

void ToxCall::setMuteVol(bool value)
{
    muteVol = value;
}

bool ToxCall::getMuteMic() const
{
    return muteMic;
}

void ToxCall::setMuteMic(bool value)
{
    muteMic = value;
}

bool ToxCall::getVideoEnabled() const
{
    return videoEnabled;
}

void ToxCall::setVideoEnabled(bool value)
{
    videoEnabled = value;
}

bool ToxCall::getNullVideoBitrate() const
{
    return nullVideoBitrate;
}

void ToxCall::setNullVideoBitrate(bool value)
{
    nullVideoBitrate = value;
}

bool ToxCall::getVideoBitrateCapped() const
{
    return videoBitrateCapped;
}

void ToxCall::setVideoBitrateCapped(bool value)
{
    videoBitrateCapped = value;
}

bool ToxCall::getCameraOff() const
{
    return cameraOff;
}

quint64 ToxCall::getVideoStops() const
{
    return videoStops;
}

void ToxCall::countVideoStop()
{
    ++videoStops;
}

quint64 ToxCall::getSerial() const
{
    return serial;
}

CoreVideoSource* ToxCall::getVideoSource() const
{
    return videoSource;
}

void ToxCallDeleter::operator()(ToxCall* call) const
{
    if (call == nullptr) {
        return;
    }
    call->gone = true;
    QThread* const home = call->thread();
    if (home == nullptr || !home->isRunning()) {
        delete call;
        return;
    }
    // A thread that ends deletes what was left to its loop (QThread's finish): CoreAV's destructor
    // waits for its thread after it ended its calls.
    call->deleteLater();
}

ToxFriendCall::ToxFriendCall(uint32_t friendNum, bool VideoEnabled, CoreAV& av_,
    IAudioControl& audio_, CameraSource& cameraSource_)
    : ToxCall(VideoEnabled, av_, audio_)
    , sink(audio_.makeCallSink())
    , friendId{friendNum}
    , cameraSource{cameraSource_}
{
    // KHANDAQ (calls audio, 30.11.2026): a copy of each frame, not the backend's buffer, and a new
    // source when another microphone is chosen. A child of the call, it goes to CoreAV's thread
    // with it, where the frames are sent.
    const ToxCallAudio::Send send = [this](const int16_t* pcm, size_t samples, uint8_t chans,
                                           uint32_t rate) {
        if (gone) {
            return;
        }
        av->sendCallAudio(friendId, pcm, samples, chans, rate);
    };
    microphone.reset(new ToxCallAudio::Microphone(audio, send, this));

    if (sink) {
        audioSinkInvalid = sink->connectTo_invalidated(this, [this]() { onAudioSinkInvalidated(); });
    }

    // register video
    if (videoEnabled) {
        videoSource = new CoreVideoSource();

        if (cameraSource.isNone()) {
            cameraSource.setupDefault();
        }
        cameraSource.subscribe();
        connectCamera();
    }
}

ToxFriendCall::~ToxFriendCall()
{
    // KHANDAQ (CALL-04, 13.12.2026): a camera turned off was let go already.
    if (videoEnabled && !cameraOff) {
        cameraSource.unsubscribe();
    }
    QObject::disconnect(audioSinkInvalid);
}

void ToxFriendCall::connectCamera()
{
    CoreAV* const coreAv = av;
    const uint32_t friendNum = friendId;
    videoInConn = QObject::connect(&cameraSource, &VideoSource::frameAvailable,
                                   [coreAv, friendNum](std::shared_ptr<VideoFrame> frame) {
                                       coreAv->sendCallVideo(friendNum, frame);
                                   });
    if (!videoInConn) {
        qDebug() << "Video connection not working";
    }
}

void ToxFriendCall::setCameraOff(bool off)
{
    if (!videoEnabled || cameraOff == off) {
        return;
    }
    cameraOff = off;
    if (off) {
        QObject::disconnect(videoInConn);
        cameraSource.unsubscribe();
        return;
    }
    cameraSource.subscribe();
    connectCamera();
}

void ToxFriendCall::onAudioSinkInvalidated()
{
    auto newSink = audio.makeCallSink();

    if (newSink) {
        audioSinkInvalid = newSink->connectTo_invalidated(this, [this]() { onAudioSinkInvalidated(); });
    }

    sink = std::move(newSink);
}

TOXAV_FRIEND_CALL_STATE ToxFriendCall::getState() const
{
    return state;
}

void ToxFriendCall::setState(const TOXAV_FRIEND_CALL_STATE& value)
{
    state = value;
}

void ToxFriendCall::playAudioBuffer(const int16_t* data, int samples, unsigned channels,
                                    int sampleRate) const
{
    if (sink) {
        sink->playAudioBuffer(data, samples, channels, sampleRate);
    }
}

ToxGroupCall::ToxGroupCall(const Group& group_, CoreAV& av_, IAudioControl& audio_)
    : ToxCall(false, av_, audio_)
    , group{group_}
{
    // register audio
    // KHANDAQ (calls audio, 30.11.2026): a copy of each frame, not the backend's buffer, and a new
    // source when another microphone is chosen: before, a group call went on with the one that
    // went, silent. A child of the call, it goes to CoreAV's thread with it.
    const ToxCallAudio::Send send = [this](const int16_t* pcm, size_t samples, uint8_t chans,
                                           uint32_t rate) {
        // Gone: the group may be gone as well (ToxCallDeleter).
        if (gone || group.getPeersCount() <= 1) {
            return;
        }

        av->sendGroupCallAudio(group.getId(), pcm, samples, chans, rate);
    };
    microphone.reset(new ToxCallAudio::Microphone(audio, send, this));
}

ToxGroupCall::~ToxGroupCall()
{
    // disconnect all Qt connections
    clearPeers();
}


void ToxGroupCall::onAudioSinkInvalidated(ToxPk peerId)
{
    removePeer(peerId);
    addPeer(peerId);
}

void ToxGroupCall::removePeer(ToxPk peerId)
{
    const auto& source = peers.find(peerId);
    if (source == peers.cend()) {
        qDebug() << "Peer:" << peerId.toString() << "does not have a source, can't remove";
        return;
    }

    peers.erase(source);
    QObject::disconnect(sinkInvalid[peerId]);
    sinkInvalid.erase(peerId);
}

void ToxGroupCall::addPeer(ToxPk peerId)
{
    std::unique_ptr<IAudioSink> newSink = audio.makeCallSink();

    QMetaObject::Connection con;

    if (newSink) {
         con = newSink->connectTo_invalidated(this, [this, peerId]() { onAudioSinkInvalidated(peerId); });
    }

    peers.emplace(peerId, std::move(newSink));
    sinkInvalid.insert({peerId, con});
}

bool ToxGroupCall::havePeer(ToxPk peerId)
{
    const auto& source = peers.find(peerId);
    return source != peers.cend();
}

void ToxGroupCall::clearPeers()
{
    peers.clear();
    for (auto con : sinkInvalid) {
        QObject::disconnect(con.second);
    }

    sinkInvalid.clear();
}

void ToxGroupCall::playAudioBuffer(const ToxPk& peer, const int16_t* data, int samples,
                                   unsigned channels, int sampleRate)
{
    if (!havePeer(peer)) {
        addPeer(peer);
    }
    const auto& source = peers.find(peer);
    if (source->second) {
        source->second->playAudioBuffer(data, samples, channels, sampleRate);
    }
}
