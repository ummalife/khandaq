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

#include "aircirclerecorder.h"

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosource.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"

#include <QDebug>
#include <QMutexLocker>
#include <QThread>

#include <algorithm>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavutil/pixfmt.h>
#include <libswscale/swscale.h>
#pragma GCC diagnostic pop
}

namespace {
constexpr int tickMs = 100;
constexpr int side = Air::VideoMessage::sidePx;
constexpr int chromaSide = side / 2;
} // namespace

// Bound to references (qMax, QCOMPARE): C++11 wants them defined once.
constexpr int AirCircleRecorder::firstPictureWaitMs;

/** A picture as x264 takes it: the centre square of the camera's, 4:2:0, 480 by 480. */
struct AirCircleRecorder::Picture
{
    std::vector<uint8_t> y = std::vector<uint8_t>(static_cast<size_t>(side * side));
    std::vector<uint8_t> u = std::vector<uint8_t>(static_cast<size_t>(chromaSide * chromaSide));
    std::vector<uint8_t> v = std::vector<uint8_t>(static_cast<size_t>(chromaSide * chromaSide));
};

/** x264 on a thread of its own: the pictures of one recording, in their order. */
class AirCircleRecorder::Coder : public QObject
{
public:
    Coder()
        : track(Air::VideoMessage::videoKbps)
    {
    }

    void add(const std::shared_ptr<const Picture>& picture)
    {
        if (failed) {
            return;
        }
        failed = !track.add(picture->y.data(), side, picture->u.data(), chromaSide,
                            picture->v.data(), chromaSide);
    }

    AirCircleEncoder::VideoTrack track;
    bool failed = false;
};

AirCircleRecorder& AirCircleRecorder::instance()
{
    static AirCircleRecorder recorder;
    return recorder;
}

AirCircleRecorder::AirCircleRecorder(QObject* parent)
    : QObject(parent)
{
    ticker.setInterval(tickMs);
    connect(&ticker, &QTimer::timeout, this, &AirCircleRecorder::tick);
    firstPictureTimer.setSingleShot(true);
    firstPictureTimer.setInterval(firstPictureWaitMs);
    connect(&firstPictureTimer, &QTimer::timeout, this, &AirCircleRecorder::cameraFailed);
}

AirCircleRecorder::~AirCircleRecorder()
{
    cancel();
    for (const auto& pending : finishing) {
        pending.first->quit();
        pending.first->wait();
        delete pending.second;
        delete pending.first;
    }
    sws_freeContext(toSquare);
    sws_freeContext(toImage);
}

void AirCircleRecorder::setAudio(IAudioControl* audio_)
{
    if (audio == audio_) {
        return;
    }
    cancel();
    audio = audio_;
}

void AirCircleRecorder::setCamera(const Camera& camera_)
{
    cancel();
    camera = camera_;
}

bool AirCircleRecorder::hasDevices() const
{
    return audio != nullptr && camera.source != nullptr;
}

bool AirCircleRecorder::start(QObject* owner)
{
#ifdef KHANDAQ_SCREENSHOT_HOOK
    if (testDevices) {
        if (!owner || isRecording()) {
            return false;
        }
        auto made = testDevices();
        return start(owner, std::move(made.first), made.second);
    }
#endif
    if (!hasDevices() || !owner || isRecording()) {
        return false;
    }
    std::unique_ptr<IAudioSource> made = audio->makeSource();
    if (!made || !*made) {
        return false;
    }
    return start(owner, std::move(made), camera);
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
void AirCircleRecorder::setTestDevices(
    std::function<std::pair<std::unique_ptr<IAudioSource>, Camera>()> make)
{
    testDevices = std::move(make);
}
#endif

bool AirCircleRecorder::start(QObject* owner, std::unique_ptr<IAudioSource> microphone,
                              const Camera& camera_)
{
    if (!owner || !microphone || !camera_.source || isRecording()) {
        return false;
    }
    std::unique_ptr<Coder> made(new Coder);
    if (!made->track.isOpen()) {
        return false;
    }
    {
        QMutexLocker locker(&lock);
        latest.reset();
        shown = QImage();
        samples.clear();
        sampleRate = 0;
        picturesDue = 0;
        full = false;
        acceptPictures = true;
        pictureQueued = false;
    }
    ++generation;
    auto* const thread = new QThread;
    thread->setObjectName(QStringLiteral("Circle coder"));
    made->moveToThread(thread);
    thread->start();
    {
        QMutexLocker locker(&lock);
        coderThread = thread;
        coder = made.release();
    }

    active = true;
    limitSaid = false;
    startedSaid = false;
    recordingFor = owner;
    recordingCamera = camera_;
    listen(std::move(microphone));
    if (recordingCamera.prepare) {
        recordingCamera.prepare();
    }
    // The pictures come on the camera's thread; they are scaled there.
    pictures = connect(recordingCamera.source, &VideoSource::frameAvailable, this,
                       [this](std::shared_ptr<VideoFrame> frame) { takePicture(frame); },
                       Qt::DirectConnection);
    recordingCamera.source->subscribe();
    cameraOpen = true;
    firstPictureTimer.start();
    ticker.start();
    emit elapsedChanged(0);
    return true;
}

void AirCircleRecorder::listen(std::unique_ptr<IAudioSource> given)
{
    source = std::move(given);
    source->setEveryFrame(true);
    // The frame lives only during the signal, on the audio thread: it is copied there.
    connect(source.get(), &IAudioSource::frameAvailable, this,
            [this](const int16_t* pcm, size_t frames, uint8_t channels, uint32_t rate) {
                takeSound(pcm, frames, channels, rate);
            },
            Qt::DirectConnection);
    const quint64 recording = generation;
    connect(source.get(), &IAudioSource::invalidated, this, [this, recording] { reopen(recording); },
            Qt::QueuedConnection);
}

void AirCircleRecorder::reopen(quint64 recording)
{
    if (!active || generation != recording || !source) {
        return;
    }
    std::unique_ptr<IAudioSource> made;
    if (audio) {
        made = audio->makeSource();
    }
    if (made && *made) {
        listen(std::move(made));
        return;
    }
    closeDevices();
    emit lost();
}

bool AirCircleRecorder::isRecording() const
{
    return active;
}

bool AirCircleRecorder::isRecordingFor(const QObject* owner) const
{
    return active && owner && recordingFor.data() == owner;
}

bool AirCircleRecorder::hasStarted() const
{
    QMutexLocker locker(&lock);
    return active && latest != nullptr;
}

qint64 AirCircleRecorder::elapsedMs() const
{
    QMutexLocker locker(&lock);
    if (sampleRate <= 0) {
        return 0;
    }
    return static_cast<qint64>(samples.size()) * 1000 / sampleRate;
}

QImage AirCircleRecorder::picture() const
{
    QMutexLocker locker(&lock);
    return shown;
}

bool AirCircleRecorder::canSwitchCamera() const
{
    return active && cameraOpen && recordingCamera.switchCamera && recordingCamera.canSwitch
           && recordingCamera.canSwitch();
}

void AirCircleRecorder::switchCamera()
{
    if (canSwitchCamera()) {
        // The pictures stop for a moment: the latest one repeats meanwhile.
        recordingCamera.switchCamera();
    }
}

void AirCircleRecorder::cameraFailed()
{
    if (!active || hasStarted()) {
        return;
    }
    qWarning() << "A video message could not be recorded: the camera gave no picture";
    // cancel() forgets whose recording it was and says ended, on which its form closes the live
    // circle: the owner goes with failed, or no form would know the words are its own.
    QObject* const owner = recordingFor.data();
    cancel();
    emit failed(owner);
}

bool AirCircleRecorder::finish(std::function<void(Recorded)> done)
{
    if (!active) {
        return false;
    }
    closeDevices();
    auto recorded = std::make_shared<Recorded>();
    QThread* const thread = coderThread;
    Coder* const ending = coder;
    {
        QMutexLocker locker(&lock);
        coderThread = nullptr;
        coder = nullptr;
        recorded->samples.swap(samples);
        recorded->sampleRate = sampleRate;
        recorded->durationMs =
            sampleRate > 0
                ? static_cast<qint64>(recorded->samples.size()) * 1000 / sampleRate
                : 0;
        sampleRate = 0;
        latest.reset();
        full = false;
    }
    // The coder ends after the pictures it was given; its thread goes once it is done.
    finishing.emplace_back(thread, ending);
    QMetaObject::invokeMethod(
        ending,
        [this, thread, ending, recorded, done] {
            const bool fine = !ending->failed && ending->track.finish();
            recorded->video = ending->track.take();
            recorded->fine = fine && !recorded->video.samples.empty();
            QMetaObject::invokeMethod(
                this,
                [this, thread, ending, recorded, done] {
                    const auto at = std::find(finishing.begin(), finishing.end(),
                                              std::make_pair(thread, ending));
                    if (at != finishing.end()) {
                        finishing.erase(at);
                    }
                    thread->quit();
                    thread->wait();
                    delete ending;
                    delete thread;
                    if (!recorded->fine) {
                        qWarning() << "A video message could not be recorded: the pictures";
                    }
                    done(std::move(*recorded));
                },
                Qt::QueuedConnection);
        },
        Qt::QueuedConnection);
    end();
    return true;
}

void AirCircleRecorder::cancel()
{
    if (!active) {
        return;
    }
    closeDevices();
    {
        QMutexLocker locker(&lock);
        std::vector<int16_t>().swap(samples);
        sampleRate = 0;
        latest.reset();
        shown = QImage();
        full = false;
    }
    QThread* thread = nullptr;
    Coder* dropped = nullptr;
    {
        QMutexLocker locker(&lock);
        std::swap(thread, coderThread);
        std::swap(dropped, coder);
    }
    if (thread) {
        thread->quit();
        thread->wait();
        delete dropped;
        delete thread;
    }
    end();
}

void AirCircleRecorder::takeSound(const int16_t* pcm, size_t frames, uint8_t channels,
                                  uint32_t rate)
{
    if (!pcm || frames == 0 || channels == 0 || rate == 0) {
        return;
    }
    QMutexLocker locker(&lock);
    // Before the first picture nothing is recorded yet; past the minute nothing more is.
    if (!latest || full || !coder) {
        return;
    }
    if (sampleRate == 0) {
        sampleRate = static_cast<int>(rate);
        samples.reserve(static_cast<size_t>(Air::VideoMessage::maxMs * sampleRate / 1000));
    }
    // One rate for the whole recording, as the encoder writes it.
    if (static_cast<int>(rate) != sampleRate) {
        return;
    }
    const auto* const plane = reinterpret_cast<const uint8_t*>(pcm);
    AirVoiceDecoder::appendMono(&plane, AirVoiceDecoder::SampleKind::S16, false, channels,
                                static_cast<int>(frames), &samples);
    const size_t most = static_cast<size_t>(Air::VideoMessage::maxMs * sampleRate / 1000);
    if (samples.size() >= most) {
        samples.resize(most);
        full = true;
    }
    // A picture for each 30th of a second the sound has reached: the latest one.
    const int64_t due = (static_cast<int64_t>(samples.size()) * Air::VideoMessage::fps
                         + sampleRate - 1)
                        / sampleRate;
    const std::shared_ptr<const Picture> picture = latest;
    Coder* const to = coder;
    while (picturesDue < due) {
        ++picturesDue;
        QMetaObject::invokeMethod(to, [to, picture] { to->add(picture); }, Qt::QueuedConnection);
    }
}

void AirCircleRecorder::takePicture(const std::shared_ptr<VideoFrame>& frame)
{
    if (!frame) {
        return;
    }
    {
        QMutexLocker locker(&lock);
        if (!acceptPictures) {
            return;
        }
    }
    // The whole picture in 4:2:0 first, then its centre square scaled to 480: the offsets of a
    // square inside a planar picture are plain sums.
    const AVFrame* const whole = frame->getAVFrame(QSize(), AV_PIX_FMT_YUV420P, false);
    if (!whole || whole->width < 2 || whole->height < 2) {
        return;
    }
    const int square = std::min(whole->width, whole->height) & ~1;
    const int left = ((whole->width - square) / 2) & ~1;
    const int top = ((whole->height - square) / 2) & ~1;
    const uint8_t* const from[4] = {
        whole->data[0] + top * whole->linesize[0] + left,
        whole->data[1] + (top / 2) * whole->linesize[1] + left / 2,
        whole->data[2] + (top / 2) * whole->linesize[2] + left / 2,
        nullptr,
    };
    const int fromStrides[4] = {whole->linesize[0], whole->linesize[1], whole->linesize[2], 0};

    auto picture = std::make_shared<Picture>();
    QImage image(side, side, QImage::Format_RGB32);
    {
        QMutexLocker scaling(&scaleLock);
        toSquare = sws_getCachedContext(toSquare, square, square, AV_PIX_FMT_YUV420P, side, side,
                                        AV_PIX_FMT_YUV420P, SWS_BILINEAR, nullptr, nullptr,
                                        nullptr);
        toImage = sws_getCachedContext(toImage, side, side, AV_PIX_FMT_YUV420P, side, side,
                                       AV_PIX_FMT_RGB32, SWS_BILINEAR, nullptr, nullptr, nullptr);
        if (!toSquare || !toImage || image.isNull()) {
            return;
        }
        uint8_t* const to[4] = {picture->y.data(), picture->u.data(), picture->v.data(), nullptr};
        const int toStrides[4] = {side, chromaSide, chromaSide, 0};
        sws_scale(toSquare, from, fromStrides, 0, square, to, toStrides);
        const uint8_t* const squareFrom[4] = {picture->y.data(), picture->u.data(),
                                              picture->v.data(), nullptr};
        uint8_t* const imageTo[4] = {image.bits(), nullptr, nullptr, nullptr};
        const int imageStrides[4] = {static_cast<int>(image.bytesPerLine()), 0, 0, 0};
        sws_scale(toImage, squareFrom, toStrides, 0, side, imageTo, imageStrides);
    }
    bool say = false;
    {
        QMutexLocker locker(&lock);
        if (!acceptPictures) {
            return;
        }
        latest = picture;
        shown = image;
        say = !pictureQueued;
        pictureQueued = true;
    }
    if (say) {
        QMetaObject::invokeMethod(this,
                                  [this] {
                                      {
                                          QMutexLocker locker(&lock);
                                          pictureQueued = false;
                                      }
                                      if (active) {
                                          emit pictureChanged();
                                      }
                                  },
                                  Qt::QueuedConnection);
    }
}

void AirCircleRecorder::tick()
{
    if (!active) {
        ticker.stop();
        return;
    }
    // The form that showed the recording is gone: nobody can send it.
    if (!recordingFor) {
        cancel();
        return;
    }
    if (!startedSaid && hasStarted()) {
        startedSaid = true;
        firstPictureTimer.stop();
        emit started();
    }
    emit elapsedChanged(elapsedMs());
    bool reached;
    {
        QMutexLocker locker(&lock);
        reached = full;
    }
    if (reached && !limitSaid) {
        // The ticker goes on: a form closed while it waits still lets it go.
        limitSaid = true;
        closeDevices();
        emit limitReached();
    }
}

void AirCircleRecorder::closeDevices()
{
    // The microphone first: its last frame may be waiting for the lock.
    source.reset();
    {
        QMutexLocker locker(&lock);
        acceptPictures = false;
    }
    if (cameraOpen) {
        cameraOpen = false;
        disconnect(pictures);
        if (recordingCamera.source) {
            recordingCamera.source->unsubscribe();
        }
        if (recordingCamera.restore) {
            recordingCamera.restore();
        }
    }
    firstPictureTimer.stop();
}

void AirCircleRecorder::end()
{
    ticker.stop();
    firstPictureTimer.stop();
    active = false;
    recordingFor = nullptr;
    recordingCamera = Camera();
    emit ended();
}
