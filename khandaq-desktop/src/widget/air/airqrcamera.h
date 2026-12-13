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

#include "src/model/air/airqr.h"

#include <QElapsedTimer>
#include <QImage>
#include <QObject>
#include <QPointer>
#include <QTimer>
#include <QWidget>

#include <atomic>
#include <functional>
#include <memory>

class VideoFrame;
class VideoSource;

/**
 * KHANDAQ (parity CNT-03, wave 3; docs/LINKS.md section 7): a QR code read with the camera of calls.
 * The reader takes the pictures of a source, keeps the latest, and reads one at a time off the main
 * thread with the app's own reader (Air::readQr, quirc), at most every readEveryMs: a picture that
 * comes while one is read waits, and only the latest is read next. What a code gives that a form
 * takes (a link, an ID, a key, or a link of ours refused: damaged or of a newer version) stops it
 * and is told once (found). A code that is not ours is said (notOurs) and the reading goes on, as
 * on the phones' scanners. The picture is read as the camera gives it, never mirrored. A camera
 * that gives no picture for firstPictureWaitMs, or fails to open (fail), has failed, as a circle's
 * does (AirCircleRecorder).
 */
class AirQrCameraReader : public QObject
{
    Q_OBJECT
public:
    static constexpr int readEveryMs = 250;
    /** No further pass over one picture begins after this (Air::readQr). */
    static constexpr int passesMs = 1000;
    /** A picture that does not come this long after the camera was opened: the camera failed. */
    static constexpr int firstPictureWaitMs = 8000;

    explicit AirQrCameraReader(Air::QrDecode decode, QObject* parent = nullptr,
                               int everyMs = readEveryMs, int firstPictureMs = firstPictureWaitMs);
    ~AirQrCameraReader() override;

    /** Subscribes to the source; its pictures are taken on the reader's thread. */
    void start(VideoSource* source);
    /** Unsubscribes; a picture being read is let go of and told to nobody. */
    void stop();
    bool isRunning() const;
    /** How many pictures were handed to the reader off the main thread. */
    int picturesRead() const;
    /** Takes one picture, as a source's would be (the tests, and start's frames). */
    void takePicture(const QImage& picture);
    /** The camera did not open (CameraSource::openFailed): stops, and says failed. */
    void fail();

signals:
    /** A picture of the camera, as it came: the view mirrors it. */
    void picture(const QImage& picture);
    /** What a code gave that the form takes; the reader has stopped. */
    void found(const Air::QrOutcome& outcome);
    /** A picture held a code that is not ours; the reading goes on. */
    void notOurs();
    /** The camera gave no picture; the reader has stopped. */
    void failed();

private:
    /** What the camera's thread hands over: one picture at a time, and only while the reader reads. */
    struct Mailbox;

    void readLatest();

    Air::QrDecode decode;
    int everyMs;
    QPointer<VideoSource> source;
    QMetaObject::Connection frames;
    std::shared_ptr<Mailbox> mailbox;
    QImage latest;
    QElapsedTimer sinceRead;
    /** The next read, when a picture came sooner than everyMs after the last. */
    QTimer nextRead;
    QTimer firstPicture;
    /** The flag of the picture being read; none while nothing is. */
    std::shared_ptr<std::atomic<bool>> reading;
    int handed = 0;
    bool running = false;
};

/**
 * The camera's picture while it reads: mirrored, as a person sees themself, filling a square, with
 * the square a code goes in drawn over it and the rest a little darker.
 */
class AirQrViewfinder : public QWidget
{
    Q_OBJECT
public:
    explicit AirQrViewfinder(QWidget* parent = nullptr);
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
 * Camera of the QR menu (AirQrButton): the camera of calls, asked for as the system wants, its
 * picture over the window, and what it reads handed on as a picture's is.
 */
namespace AirQrCamera {
/** The camera to read from: the source of calls in the app, a made-up one in the tests and walks. */
struct Camera
{
    VideoSource* source = nullptr;
    /** Whether there is a camera to open; null: whether there is a source. */
    std::function<bool()> present;
    /** Before the source is opened: the device of Settings, when none is set up. */
    std::function<void()> prepare;
    /** After it closed. */
    std::function<void()> restore;
};
void setCamera(const Camera& camera);
Camera camera();
/** The camera did not open: the reading under way, if any, says so (AirQrCameraReader::fail). */
void cameraFailed();
/** Whether Camera of the menu has a camera to open. */
bool hasCamera();

/**
 * Over the window of anchor: with no camera, a notice that says so; with the camera refused by the
 * system, its words and Open Settings; asked first where the system has not asked yet. Else the
 * camera's picture in a dialog with Cancel, read until a code gives what a form takes, which done
 * gets as a picture's outcome, once; the camera closes with the dialog. Cancel gives done nothing.
 * A camera that gives no picture leaves the dialog up with words that say so.
 * The dialog, or null when none opened.
 */
QWidget* open(QWidget* anchor, const Air::QrDecode& decode,
              std::function<void(const Air::QrOutcome&)> done);
} // namespace AirQrCamera
