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

#pragma once

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include <src/core/toxpk.h>
#include <tox/toxav.h>

#include <QMap>
#include <QMetaObject>
#include <QtGlobal>

#include <atomic>
#include <cstdint>
#include <memory>

class QTimer;
class AudioFilterer;
class CoreVideoSource;
class CoreAV;
class Group;
class CameraSource;
namespace ToxCallAudio {
class Microphone;
}

class ToxCall : public QObject
{
    Q_OBJECT

protected:
    ToxCall() = delete;
    ToxCall(bool VideoEnabled, CoreAV& av, IAudioControl& audio);
    ~ToxCall();

public:
    ToxCall(const ToxCall& other) = delete;
    ToxCall(ToxCall&& other) = delete;

    ToxCall& operator=(const ToxCall& other) = delete;
    ToxCall& operator=(ToxCall&& other) = delete;

    bool isActive() const;
    void setActive(bool value);

    bool getMuteVol() const;
    void setMuteVol(bool value);

    bool getMuteMic() const;
    void setMuteMic(bool value);

    bool getVideoEnabled() const;
    void setVideoEnabled(bool value);

    bool getNullVideoBitrate() const;
    void setNullVideoBitrate(bool value);

    bool getVideoBitrateCapped() const;
    void setVideoBitrateCapped(bool value);
    /**
     * KHANDAQ (CALL-04, 13.12.2026): our camera was turned off in this video call: no frame of ours
     * goes (CallVideoSetup::prepare) and the camera is let go (ToxFriendCall::setCameraOff).
     */
    bool getCameraOff() const;

    /**
     * KHANDAQ (review of #240, 29.11.2026): how many times toxav stopped the video of this call
     * (CallVideoSetup::stop). A restart toxav took marks the video going only while toxav stopped it
     * no more since the frame read the call (CallVideoSetup::mark).
     */
    quint64 getVideoStops() const;
    void countVideoStop();

    /**
     * KHANDAQ (review of #240, 29.11.2026): which call this is of all the calls of this run. The
     * number of a friend does not tell a call with them from the next one, nor does the address of
     * a call, which the next one can get (CallVideoSetup).
     */
    quint64 getSerial() const;

    CoreVideoSource* getVideoSource() const;

protected:
    bool active{false};
    CoreAV* av{nullptr};
    // audio
    IAudioControl& audio;
    bool muteMic{false};
    bool muteVol{false};
    // video
    CoreVideoSource* videoSource{nullptr};
    QMetaObject::Connection videoInConn;
    bool videoEnabled{false};
    bool nullVideoBitrate{false};
    // KHANDAQ (parity 28.11.2026, calls #240): whether toxav took the ceiling of the call's video.
    bool videoBitrateCapped{false};
    // KHANDAQ (review of #240, 29.11.2026): getVideoStops.
    quint64 videoStops{0};
    // KHANDAQ (CALL-04, 13.12.2026): getCameraOff.
    bool cameraOff{false};
    // KHANDAQ (calls audio, 30.11.2026): the microphone of the call, made by the friend or group call.
    std::unique_ptr<ToxCallAudio::Microphone> microphone;
    const quint64 serial;
    // KHANDAQ (calls, 04.12.2026): the call left CoreAV's calls (ToxCallDeleter); what its microphone
    // posted before it went is sent nowhere.
    std::atomic<bool> gone{false};

    friend struct ToxCallDeleter;
};

/**
 * KHANDAQ (calls, 04.12.2026): lets a call go on the thread it lives on, CoreAV's, which delivers
 * the frames its microphone posts to it (ToxCallAudio::relay). CoreAV takes a call out of its calls
 * on the thread that hangs up, or on Core's when the other side does; deleted there, a call could go
 * while CoreAV's thread delivered a frame to it, and that thread crashed (SIGSEGV in QObject::event
 * right after a hang-up). The call is marked gone at once and deleted by the event
 * loop of its thread, after what was posted to it before; on a thread without a running loop,
 * where nothing is delivered, at once.
 */
struct ToxCallDeleter
{
    void operator()(ToxCall* call) const;
};

class ToxFriendCall : public ToxCall
{
    Q_OBJECT
public:
    ToxFriendCall() = delete;
    ToxFriendCall(uint32_t friendNum, bool VideoEnabled, CoreAV& av_, IAudioControl& audio_, CameraSource& cameraSource);
    ToxFriendCall(ToxFriendCall&& other) = delete;
    ToxFriendCall& operator=(ToxFriendCall&& other) = delete;
    ~ToxFriendCall();

    TOXAV_FRIEND_CALL_STATE getState() const;
    void setState(const TOXAV_FRIEND_CALL_STATE& value);

    /**
     * KHANDAQ (CALL-04, 13.12.2026): turns our camera off or on in a video call. Off disconnects its
     * frames from the call and lets the camera go (the call's subscription ends); on subscribes
     * again and connects them. Nothing for a call without video, or when it is already so.
     */
    void setCameraOff(bool off);

    void playAudioBuffer(const int16_t* data, int samples, unsigned channels, int sampleRate) const;

private slots:
    void onAudioSinkInvalidated();

private:
    /** Our camera's frames go to the call. */
    void connectCamera();

    QMetaObject::Connection audioSinkInvalid;
    TOXAV_FRIEND_CALL_STATE state{TOXAV_FRIEND_CALL_STATE_NONE};
    std::unique_ptr<IAudioSink> sink;
    uint32_t friendId;
    CameraSource& cameraSource;
};

class ToxGroupCall : public ToxCall
{
    Q_OBJECT
public:
    ToxGroupCall() = delete;
    ToxGroupCall(const Group& group_, CoreAV& av_, IAudioControl& audio_);
    ToxGroupCall(ToxGroupCall&& other) = delete;
    ~ToxGroupCall();

    ToxGroupCall& operator=(ToxGroupCall&& other) = delete;
    void removePeer(ToxPk peerId);

    void playAudioBuffer(const ToxPk& peer, const int16_t* data, int samples, unsigned channels,
                         int sampleRate);

private:
    void addPeer(ToxPk peerId);
    bool havePeer(ToxPk peerId);
    void clearPeers();

    std::map<ToxPk, std::unique_ptr<IAudioSink>> peers;
    std::map<ToxPk, QMetaObject::Connection> sinkInvalid;
    const Group& group;

private slots:
    void onAudioSinkInvalidated(ToxPk peerId);
};
