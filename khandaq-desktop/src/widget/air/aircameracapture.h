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

#include "src/model/air/aircamerashot.h"

#include <QImage>
#include <QMutex>
#include <QObject>
#include <QPointer>
#include <QTimer>
#include <QWidget>

#include <cstdint>
#include <functional>
#include <memory>
#include <vector>

class IAudioControl;
class IAudioSource;
class QThread;
class VideoFrame;
class VideoSource;

/**
 * KHANDAQ (parity MED-07, docs/MESSAGE-MENU.md section 4.3): the camera of Camera in the attach
 * menu. Open, it takes the pictures of the camera of calls (CameraSource), keeps the latest for a
 * photo (still(), the camera's own picture, not mirrored) and a small one for the view (preview()).
 * startVideo() records from then on, as a circle is recorded (AirCircleRecorder): the microphone of
 * calls is the clock, and for each 30th of a second of its sound the latest picture, fitted into
 * the size of Air::CameraShot::videoSize, goes to x264 on a thread of its own, for at most
 * videoLimitMs(). The microphone is open only while a video records; the camera while open.
 */
class AirCameraCapture : public QObject
{
    Q_OBJECT
public:
    /** The camera: its pictures, and how to turn to another one. */
    struct Camera
    {
        VideoSource* source = nullptr;
        /** Whether there is a camera to open; null: whether there is a source. */
        std::function<bool()> present;
        /** Before the camera is opened: the device of Settings, when none is set up. */
        std::function<void()> prepare;
        /** Whether there is another camera to turn to. */
        std::function<bool()> canSwitch;
        /** Turns to the next camera. */
        std::function<void()> switchCamera;
        /** After the camera closed: the device of Settings again, for the next call. */
        std::function<void()> restore;
        /** KHANDAQ (task 55): Camera quality of Settings > Calls; null: HD. */
        std::function<Air::CameraQuality::Choice()> quality;
    };

    /** What a video hands over: the coded pictures and the sound, not yet a file. */
    struct Recorded
    {
        AirCircleEncoder::Video video;
        std::vector<int16_t> samples;
        int sampleRate = 0;
        qint64 durationMs = 0;
        /** The first picture of the video, for the composer. */
        QImage poster;
        bool fine = false;
    };

    /** A picture that does not come this long after the camera was opened: the camera failed. */
    static constexpr int firstPictureWaitMs = 8000;
    /** The longest side of the picture the view shows. */
    static constexpr int previewLongest = 640;

    /**
     * maxVideoMs: the most a video may last; KHANDAQ (task 55): 0 for that of its quality
     * (Air::CameraShot::videoLimitMs).
     */
    explicit AirCameraCapture(qint64 maxVideoMs = 0, QObject* parent = nullptr);
    ~AirCameraCapture() override;

    /** Subscribes to the camera's pictures; false with no source or when open already. */
    bool open(const Camera& camera);
    /** Ends a video with nothing handed over, and closes the camera. */
    void close();
    bool isOpen() const;
    /** The first picture came. */
    bool hasPicture() const;
    /** The latest picture, at most previewLongest on its longest side, not mirrored. */
    QImage preview() const;
    /** The latest picture as the camera gives it, not mirrored; null before the first. */
    QImage still() const;
    bool canSwitchCamera() const;
    void switchCamera();
    /** The camera did not open (CameraSource::openFailed), or gave no picture: says failed. */
    void fail();

    /** Records a video from now on, with microphone; false when not open or recording already. */
    bool startVideo(std::unique_ptr<IAudioSource> microphone);
    bool isRecording() const;
    /** The length of the sound taken so far: the time of the video. */
    qint64 elapsedMs() const;
    /**
     * KHANDAQ (task 55): the most the video being recorded, or the last one, may last: the
     * maxVideoMs given, else that of its quality (Air::CameraShot::videoLimitMs).
     */
    qint64 videoLimitMs() const;
    /**
     * Ends the video: the microphone closes, the pictures still with x264 are coded, then done gets
     * what was recorded (on the main thread). The camera stays open. False, and done is not
     * called, when no video was being recorded.
     */
    bool stopVideo(std::function<void(Recorded)> done);
    /** Ends the video and drops it; the camera stays open. */
    void cancelVideo();

    /** Takes frames of the microphone (interleaved, 16 bits); any thread. */
    void takeSound(const int16_t* pcm, size_t frames, uint8_t channels, uint32_t rate);
    /** Takes a picture of the camera; any thread. */
    void takePicture(const std::shared_ptr<VideoFrame>& frame);

signals:
    /** A new picture to show. */
    void pictureChanged();
    /** The camera gave no picture, or could not be opened. */
    void failed();
    /** Every tenth of a second while a video records. */
    void elapsedChanged(qint64 ms);
    /** The video reached videoLimitMs(): the microphone is closed, stopVideo() hands it over. */
    void limitReached();
    /** The microphone went away: the video ends as with Stop. */
    void lost();

private:
    class Coder;
    struct Planes;

    void tick();
    void closeMicrophone();

    const qint64 maxVideoMs;
    Camera camera;
    bool cameraOpen = false;
    QMetaObject::Connection pictures;
    QTimer firstPictureTimer;
    QTimer ticker;
    bool limitSaid = false;
    mutable QMutex lock;
    /** What the camera's thread hands over, under lock. */
    std::shared_ptr<VideoFrame> latestFrame;
    QImage shown;
    bool pictureQueued = false;
    bool acceptPictures = false;
    /** The video being recorded: its size, its limit, coder and sound, under lock. */
    QSize videoSize;
    qint64 limitMs;
    std::shared_ptr<const Planes> latestPlanes;
    QThread* coderThread = nullptr;
    Coder* coder = nullptr;
    std::vector<int16_t> samples;
    int sampleRate = 0;
    int64_t picturesDue = 0;
    bool full = false;
    QImage poster;
    std::vector<std::pair<QThread*, Coder*>> finishing;
    /** Last, so that it goes first: no frame comes once it is gone. */
    std::unique_ptr<IAudioSource> microphone;
};

/** The camera's picture: mirrored, as a person sees themself, fitted into the view. */
class AirCameraViewfinder : public QWidget
{
    Q_OBJECT
public:
    explicit AirCameraViewfinder(QWidget* parent = nullptr);
    void setPicture(const QImage& picture);
    /** The picture shown, mirrored; null before the first. */
    QImage shown() const;
    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    QImage mirrored;
};

/**
 * Camera of the attach menu on a computer: with no camera, a notice that says so; with the camera
 * refused by the system, its words and Open Settings; asked first where the system has not asked
 * yet. Else the camera's picture in a dialog, with Photo and Video to choose between, the shutter,
 * Switch camera when there is another, and Cancel. A photo, or a video once stopped (or at its
 * limit, Air::CameraShot::videoLimitMs), is written as media of the app and handed to done with a
 * picture of it; the dialog closes. The microphone is asked for as a video starts. Cancel gives
 * done nothing.
 */
namespace AirCameraShot {
/** What Camera hands over: the file written, whether it is a video, and a picture of it. */
struct Shot
{
    QString path;
    bool video = false;
    QImage picture;
};

void setCamera(const AirCameraCapture::Camera& camera);
AirCameraCapture::Camera camera();
/** The microphone videos record from; null: none. */
void setAudio(IAudioControl* audio);
/** The same from a maker of microphones: the seam of the tests. */
void setMicrophone(std::function<std::unique_ptr<IAudioSource>()> make);
/** The camera did not open: the dialog under way, if any, says so. */
void cameraFailed();
/** Whether there is a camera to open. */
bool hasCamera();
/** The folder photos and videos are written to (the app's media of the current space). */
void setMediaRoot(const QString& root);
QString mediaRoot();

/**
 * Opens it over anchor's window; done gets the shot, once. The dialog, or null when none opened
 * (a notice or a question of the system instead).
 */
QWidget* open(QWidget* anchor, std::function<void(const Shot&)> done);

/** Writes a photo of the camera: a JPEG of its pixels alone, under root/images; empty on failure. */
QString writePhoto(const QImage& picture, const QString& root);
/** Writes a video of the camera under root/videos (an MP4, AirCircleEncoder); empty on failure. */
QString writeVideo(const AirCameraCapture::Recorded& recorded, const QString& root);

#ifdef KHANDAQ_SCREENSHOT_HOOK
/**
 * Test builds only: a made-up camera (a moving picture of 1280 by 720, 30 a second) and a made-up
 * microphone (a tone), for the walks: the camera and the microphone of the computer are never
 * opened then, and the system is never asked.
 */
void useStandIns();
#endif
} // namespace AirCameraShot
