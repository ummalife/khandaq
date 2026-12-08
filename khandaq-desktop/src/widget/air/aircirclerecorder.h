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

#include "src/model/air/aircircleencoder.h"

#include <QImage>
#include <QMutex>
#include <QObject>
#include <QPointer>
#include <QTimer>

#include <cstdint>
#include <functional>
#include <memory>
#include <utility>
#include <vector>

class IAudioControl;
class IAudioSource;
class QThread;
class VideoFrame;
class VideoSource;
struct SwsContext;

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 1 and 2): the video message being recorded on
 * the desktop, one at a time for the whole app. The pictures come from the camera of calls
 * (CameraSource: AVFoundation, DirectShow or V4L2 through FFmpeg), the sound from the microphone of
 * calls and voice notes (IAudioControl, every frame heard).
 *
 * The microphone is the clock: the recording starts with the first picture, the sound heard after
 * it is kept, and for each 30th of a second of it the latest picture (the centre square of the
 * camera's, 480 by 480, not mirrored) goes to x264 on a thread of its own. So a camera that gives
 * fewer pictures repeats them, and the pictures last as long as the sound. At a minute the
 * recording is full: the camera and the microphone close and finish() hands it over.
 *
 * The camera and the microphone are open only while it records: finish() and cancel() close them
 * at once.
 */
class AirCircleRecorder : public QObject
{
    Q_OBJECT
public:
    /** What a recording hands over: the coded pictures and the sound, not yet a file. */
    struct Recorded
    {
        AirCircleEncoder::Video video;
        std::vector<int16_t> samples;
        int sampleRate = 0;
        /** The length the tag says: that of the sound. */
        qint64 durationMs = 0;
        /** The pictures could be coded. */
        bool fine = false;
    };

    /** The camera: its pictures, and how to turn to another one (null: there is no other). */
    struct Camera
    {
        VideoSource* source = nullptr;
        /** Before the camera is opened: the device of Settings, when none is set up. */
        std::function<void()> prepare;
        /** Whether there is another camera to turn to. */
        std::function<bool()> canSwitch;
        /** Turns to the next camera; the recording goes on. */
        std::function<void()> switchCamera;
        /** After the camera closed: the device of Settings again, for the next call. */
        std::function<void()> restore;
    };

    /** A picture that does not come this long after the camera was opened: the camera failed. */
    static constexpr int firstPictureWaitMs = 8000;

    static AirCircleRecorder& instance();
    explicit AirCircleRecorder(QObject* parent = nullptr);
    ~AirCircleRecorder() override;

    /** The microphone to record from; null cancels a recording. */
    void setAudio(IAudioControl* audio);
    /** The camera to record from; one with no source cancels a recording. */
    void setCamera(const Camera& camera);
    bool hasDevices() const;

    /**
     * Starts a circle for owner, the form that shows it; false when one is being recorded already
     * or the microphone or the camera gives nothing.
     */
    bool start(QObject* owner);
    /** The same from given sources: the seam of the tests. */
    bool start(QObject* owner, std::unique_ptr<IAudioSource> microphone, const Camera& camera);
    bool isRecording() const;
    bool isRecordingFor(const QObject* owner) const;
    /** The first picture came: the recording and its time run. */
    bool hasStarted() const;
    /** The length of the sound taken so far: the time of the recording. */
    qint64 elapsedMs() const;
    /** The latest picture, 480 by 480 and not mirrored; null before the first. */
    QImage picture() const;
    /** Whether Switch camera can be offered. */
    bool canSwitchCamera() const;
    /** Turns to the next camera; the recording goes on. */
    void switchCamera();
    /** The camera could not be opened (CameraSource::openFailed): a recording waiting fails. */
    void cameraFailed();

    /**
     * Ends the recording: the camera and the microphone close at once, the pictures still with x264
     * are coded, then done gets what was recorded (on the main thread). False, and done is not
     * called, when nothing was being recorded.
     */
    bool finish(std::function<void(Recorded)> done);
    /** Ends the recording and drops it. */
    void cancel();

    /**
     * Takes frames of the microphone (interleaved, 16 bits); any thread. Nothing before the first
     * picture, nothing past a minute.
     */
    void takeSound(const int16_t* pcm, size_t frames, uint8_t channels, uint32_t rate);
    /** Takes a picture of the camera; any thread. */
    void takePicture(const std::shared_ptr<VideoFrame>& frame);

#ifdef KHANDAQ_SCREENSHOT_HOOK
    /**
     * Test builds only: start() takes its sources from make() instead of the devices, for the
     * walks and shots that record from a computer without them. Null: the devices again.
     */
    void setTestDevices(
        std::function<std::pair<std::unique_ptr<IAudioSource>, Camera>()> make);
#endif

signals:
    /** Every tenth of a second while it records, and once as it starts. */
    void elapsedChanged(qint64 ms);
    /** The first picture came: the circle shows the camera and the time runs. */
    void started();
    /** A new picture to show. */
    void pictureChanged();
    /** A minute: the camera and the microphone are closed, finish() hands it over. */
    void limitReached();
    /**
     * The microphone went away and no other one opens: it is closed, and the recording ends as
     * with Stop.
     */
    void lost();
    /**
     * The camera gave no picture: nothing can be recorded. owner is the one the recording was for;
     * the recording is over by then (ended came first), so owner is how it knows the words are its.
     */
    void failed(QObject* owner);
    /** A recording stopped: finished, cancelled, failed, or its form is gone. */
    void ended();

private:
    class Coder;
    struct Picture;

    void listen(std::unique_ptr<IAudioSource> given);
    void reopen(quint64 recording);
    void tick();
    void closeDevices();
    void end();

    IAudioControl* audio = nullptr;
    Camera camera;
    Camera recordingCamera;
    bool active = false;
    bool cameraOpen = false;
    QPointer<QObject> recordingFor;
    QTimer ticker;
    QTimer firstPictureTimer;
    bool limitSaid = false;
    bool startedSaid = false;
    quint64 generation = 0;
    QThread* coderThread = nullptr;
    Coder* coder = nullptr;
    QMetaObject::Connection pictures;
    /** Coders still finishing a recording handed over, with their threads. */
    std::vector<std::pair<QThread*, Coder*>> finishing;
    /** What the audio and camera threads write, under lock. */
    mutable QMutex lock;
    std::shared_ptr<const Picture> latest;
    /** Pictures are taken: from start() until the camera closes. */
    bool acceptPictures = false;
    /** A pictureChanged is on its way to the main thread. */
    bool pictureQueued = false;
    QImage shown;
    std::vector<int16_t> samples;
    int sampleRate = 0;
    /** Pictures handed to the coder so far: one for each 30th of a second of sound. */
    int64_t picturesDue = 0;
    bool full = false;
    /** The scaler of the pictures, used by the camera's thread. */
    QMutex scaleLock;
    SwsContext* toSquare = nullptr;
    SwsContext* toImage = nullptr;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    std::function<std::pair<std::unique_ptr<IAudioSource>, Camera>()> testDevices;
#endif
    /** Last, so that it goes first: no frame comes once it is gone. */
    std::unique_ptr<IAudioSource> source;
};
