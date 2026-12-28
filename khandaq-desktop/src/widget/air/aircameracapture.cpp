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

#include "aircameracapture.h"

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosource.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/platform/mediaaccess.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"

#include <QBuffer>
#include <QDebug>
#include <QFont>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFutureWatcher>
#include <QHBoxLayout>
#include <QLabel>
#include <QMutexLocker>
#include <QPainter>
#include <QThread>
#include <QVBoxLayout>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <limits>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavutil/frame.h>
#include <libavutil/imgutils.h>
#include <libavutil/pixfmt.h>
#pragma GCC diagnostic pop
}

namespace {
constexpr int tickMs = 100;
using Text = AirStrings::Text;
} // namespace

// Bound to references (qMax, QCOMPARE): C++11 wants them defined once.
constexpr int AirCameraCapture::firstPictureWaitMs;
constexpr int AirCameraCapture::previewLongest;

/** A picture as x264 takes it: 4:2:0 planes of the video's size, side by side. */
struct AirCameraCapture::Planes
{
    std::vector<uint8_t> y;
    std::vector<uint8_t> u;
    std::vector<uint8_t> v;
};

/** x264 on a thread of its own: the pictures of one video, in their order. */
class AirCameraCapture::Coder : public QObject
{
public:
    explicit Coder(const AirCircleEncoder::Format& format)
        : track(format)
        , width(format.width)
    {
    }
    ~Coder() override;

    void add(const std::shared_ptr<const Planes>& planes)
    {
        if (failed) {
            return;
        }
        failed = !track.add(planes->y.data(), width, planes->u.data(), width / 2, planes->v.data(), width / 2);
    }

    AirCircleEncoder::VideoTrack track;
    const int width;
    bool failed = false;
};

AirCameraCapture::Coder::~Coder() = default;

AirCameraCapture::AirCameraCapture(qint64 maxVideoMs_, QObject* parent)
    : QObject(parent)
    , maxVideoMs(maxVideoMs_)
    , limitMs(maxVideoMs_ > 0 ? maxVideoMs_
                              : Air::CameraShot::videoLimitMs(Air::CameraQuality::Choice::Hd,
                                                              Air::LargeFiles::groupV2Send))
{
    ticker.setInterval(tickMs);
    connect(&ticker, &QTimer::timeout, this, &AirCameraCapture::tick);
    firstPictureTimer.setSingleShot(true);
    firstPictureTimer.setInterval(firstPictureWaitMs);
    connect(&firstPictureTimer, &QTimer::timeout, this, [this] {
        if (!hasPicture()) {
            fail();
        }
    });
}

AirCameraCapture::~AirCameraCapture()
{
    close();
    for (const auto& pending : finishing) {
        pending.first->quit();
        pending.first->wait();
        delete pending.second;
        delete pending.first;
    }
}

bool AirCameraCapture::open(const Camera& camera_)
{
    if (cameraOpen || !camera_.source) {
        return false;
    }
    camera = camera_;
    {
        QMutexLocker locker(&lock);
        latestFrame.reset();
        shown = QImage();
        pictureQueued = false;
        acceptPictures = true;
    }
    if (camera.prepare) {
        camera.prepare();
    }
    // The pictures come on the camera's thread; they are made ready there.
    pictures = connect(camera.source, &VideoSource::frameAvailable, this,
                       [this](std::shared_ptr<VideoFrame> frame) { takePicture(frame); },
                       Qt::DirectConnection);
    camera.source->subscribe();
    cameraOpen = true;
    firstPictureTimer.start();
    return true;
}

void AirCameraCapture::close()
{
    cancelVideo();
    {
        QMutexLocker locker(&lock);
        acceptPictures = false;
        latestFrame.reset();
    }
    firstPictureTimer.stop();
    if (!cameraOpen) {
        return;
    }
    cameraOpen = false;
    disconnect(pictures);
    if (camera.source) {
        camera.source->unsubscribe();
    }
    if (camera.restore) {
        camera.restore();
    }
    camera = Camera();
}

bool AirCameraCapture::isOpen() const
{
    return cameraOpen;
}

bool AirCameraCapture::hasPicture() const
{
    QMutexLocker locker(&lock);
    return latestFrame != nullptr;
}

QImage AirCameraCapture::preview() const
{
    QMutexLocker locker(&lock);
    return shown;
}

QImage AirCameraCapture::still() const
{
    std::shared_ptr<VideoFrame> frame;
    {
        QMutexLocker locker(&lock);
        frame = latestFrame;
    }
    if (!frame) {
        return QImage();
    }
    // The camera's own picture, as it gives it: never mirrored, never scaled.
    return frame->toQImage().convertToFormat(QImage::Format_RGB32);
}

bool AirCameraCapture::canSwitchCamera() const
{
    return cameraOpen && camera.switchCamera && camera.canSwitch && camera.canSwitch();
}

void AirCameraCapture::switchCamera()
{
    if (canSwitchCamera()) {
        // The pictures stop for a moment: the latest one repeats in a video meanwhile.
        camera.switchCamera();
    }
}

void AirCameraCapture::fail()
{
    if (!cameraOpen) {
        return;
    }
    qWarning() << "The camera of the attach menu gave no picture";
    close();
    emit failed();
}

bool AirCameraCapture::startVideo(std::unique_ptr<IAudioSource> given)
{
    if (!cameraOpen || !given || !*given || isRecording()) {
        return false;
    }
    std::shared_ptr<VideoFrame> frame;
    {
        QMutexLocker locker(&lock);
        frame = latestFrame;
    }
    if (!frame) {
        return false;
    }
    // KHANDAQ (task 55): in Camera quality of Settings > Calls, and for as long as it allows.
    const QSize size = frame->getSourceDimensions().size();
    const Air::CameraQuality::Choice quality =
        camera.quality ? camera.quality() : Air::CameraQuality::Choice::Hd;
    const AirCircleEncoder::Format format = Air::CameraShot::videoFormat(size, quality);
    const Air::CameraQuality::Choice inForce =
        Air::CameraQuality::acting(quality, std::min(size.width(), size.height()));
    const qint64 limit =
        maxVideoMs > 0 ? maxVideoMs
                       : Air::CameraShot::videoLimitMs(inForce, Air::LargeFiles::groupV2Send);
    std::unique_ptr<Coder> made(new Coder(format));
    if (!made->track.isOpen()) {
        return false;
    }
    auto* const thread = new QThread;
    thread->setObjectName(QStringLiteral("Camera coder"));
    made->moveToThread(thread);
    thread->start();
    {
        QMutexLocker locker(&lock);
        videoSize = QSize(format.width, format.height);
        limitMs = limit;
        latestPlanes.reset();
        samples.clear();
        sampleRate = 0;
        picturesDue = 0;
        full = false;
        poster = QImage();
        coderThread = thread;
        coder = made.release();
    }
    microphone = std::move(given);
    microphone->setEveryFrame(true);
    // The frame lives only during the signal, on the audio thread: it is copied there.
    connect(microphone.get(), &IAudioSource::frameAvailable, this,
            [this](const int16_t* pcm, size_t frames, uint8_t channels, uint32_t rate) {
                takeSound(pcm, frames, channels, rate);
            },
            Qt::DirectConnection);
    connect(microphone.get(), &IAudioSource::invalidated, this,
            [this] {
                if (isRecording() && microphone) {
                    closeMicrophone();
                    emit lost();
                }
            },
            Qt::QueuedConnection);
    limitSaid = false;
    ticker.start();
    emit elapsedChanged(0);
    return true;
}

bool AirCameraCapture::isRecording() const
{
    QMutexLocker locker(&lock);
    return coder != nullptr;
}

qint64 AirCameraCapture::videoLimitMs() const
{
    QMutexLocker locker(&lock);
    return limitMs;
}

qint64 AirCameraCapture::elapsedMs() const
{
    QMutexLocker locker(&lock);
    if (sampleRate <= 0) {
        return 0;
    }
    return static_cast<qint64>(samples.size()) * 1000 / sampleRate;
}

void AirCameraCapture::closeMicrophone()
{
    // Its last frame may be waiting for the lock: it goes first.
    microphone.reset();
}

bool AirCameraCapture::stopVideo(std::function<void(Recorded)> done)
{
    if (!isRecording()) {
        return false;
    }
    closeMicrophone();
    ticker.stop();
    auto recorded = std::make_shared<Recorded>();
    QThread* thread = nullptr;
    Coder* ending = nullptr;
    {
        QMutexLocker locker(&lock);
        std::swap(thread, coderThread);
        std::swap(ending, coder);
        recorded->samples.swap(samples);
        recorded->sampleRate = sampleRate;
        recorded->durationMs =
            sampleRate > 0 ? static_cast<qint64>(recorded->samples.size()) * 1000 / sampleRate : 0;
        recorded->poster = poster;
        sampleRate = 0;
        videoSize = QSize();
        latestPlanes.reset();
        full = false;
    }
    // The coder ends after the pictures it was given; its thread goes once it is done.
    finishing.emplace_back(thread, ending);
    QMetaObject::invokeMethod(
        ending,
        [this, thread, ending, recorded, done] {
            const bool fine = !ending->failed && ending->track.finish();
            recorded->video = ending->track.take();
            recorded->fine = fine && !recorded->video.samples.empty() && !recorded->samples.empty();
            QMetaObject::invokeMethod(
                this,
                [this, thread, ending, recorded, done] {
                    const auto at = std::find(finishing.begin(), finishing.end(), std::make_pair(thread, ending));
                    if (at != finishing.end()) {
                        finishing.erase(at);
                    }
                    thread->quit();
                    thread->wait();
                    delete ending;
                    delete thread;
                    done(std::move(*recorded));
                },
                Qt::QueuedConnection);
        },
        Qt::QueuedConnection);
    return true;
}

void AirCameraCapture::cancelVideo()
{
    closeMicrophone();
    ticker.stop();
    QThread* thread = nullptr;
    Coder* dropped = nullptr;
    {
        QMutexLocker locker(&lock);
        std::swap(thread, coderThread);
        std::swap(dropped, coder);
        std::vector<int16_t>().swap(samples);
        sampleRate = 0;
        videoSize = QSize();
        latestPlanes.reset();
        full = false;
        poster = QImage();
    }
    if (thread) {
        thread->quit();
        thread->wait();
        delete dropped;
        delete thread;
    }
}

void AirCameraCapture::takeSound(const int16_t* pcm, size_t frames, uint8_t channels, uint32_t rate)
{
    if (!pcm || frames == 0 || channels == 0 || rate == 0) {
        return;
    }
    QMutexLocker locker(&lock);
    // Before the first picture of the video nothing is recorded yet; past its end nothing more is.
    if (!latestPlanes || full || !coder) {
        return;
    }
    if (sampleRate == 0) {
        sampleRate = static_cast<int>(rate);
    }
    // One rate for the whole video, as the encoder writes it.
    if (static_cast<int>(rate) != sampleRate) {
        return;
    }
    const auto* const plane = reinterpret_cast<const uint8_t*>(pcm);
    AirVoiceDecoder::appendMono(&plane, AirVoiceDecoder::SampleKind::S16, false, channels,
                                static_cast<int>(frames), &samples);
    const auto most = static_cast<size_t>(limitMs * sampleRate / 1000);
    if (samples.size() >= most) {
        samples.resize(most);
        full = true;
    }
    // A picture for each 30th of a second the sound has reached: the latest one.
    const int64_t due =
        (static_cast<int64_t>(samples.size()) * Air::VideoMessage::fps + sampleRate - 1) / sampleRate;
    const std::shared_ptr<const Planes> planes = latestPlanes;
    Coder* const to = coder;
    while (picturesDue < due) {
        ++picturesDue;
        QMetaObject::invokeMethod(to, [to, planes] { to->add(planes); }, Qt::QueuedConnection);
    }
}

void AirCameraCapture::takePicture(const std::shared_ptr<VideoFrame>& frame)
{
    if (!frame) {
        return;
    }
    QSize video;
    bool wantsPoster = false;
    {
        QMutexLocker locker(&lock);
        if (!acceptPictures) {
            return;
        }
        video = videoSize;
        wantsPoster = coder != nullptr && poster.isNull();
    }
    const QSize whole = frame->getSourceDimensions().size();
    if (whole.width() < 2 || whole.height() < 2) {
        return;
    }
    // The view's picture, small: the camera's own is kept whole for a photo.
    const QSize small = whole.scaled(QSize(previewLongest, previewLongest), Qt::KeepAspectRatio);
    const QImage image = frame->toQImage(small).convertToFormat(QImage::Format_RGB32);
    std::shared_ptr<Planes> planes;
    if (video.isValid()) {
        // The whole picture fitted into the video's size, as 4:2:0 planes of its own.
        const AVFrame* const fitted = frame->getAVFrame(video, AV_PIX_FMT_YUV420P, false);
        if (fitted && fitted->width == video.width() && fitted->height == video.height()) {
            planes = std::make_shared<Planes>();
            const int width = video.width();
            const int height = video.height();
            planes->y.resize(static_cast<size_t>(width * height));
            planes->u.resize(static_cast<size_t>(width / 2 * height / 2));
            planes->v.resize(static_cast<size_t>(width / 2 * height / 2));
            for (int row = 0; row < height; ++row) {
                std::memcpy(planes->y.data() + row * width, fitted->data[0] + row * fitted->linesize[0],
                            static_cast<size_t>(width));
            }
            for (int row = 0; row < height / 2; ++row) {
                std::memcpy(planes->u.data() + row * (width / 2), fitted->data[1] + row * fitted->linesize[1],
                            static_cast<size_t>(width / 2));
                std::memcpy(planes->v.data() + row * (width / 2), fitted->data[2] + row * fitted->linesize[2],
                            static_cast<size_t>(width / 2));
            }
        }
    }
    bool say = false;
    {
        QMutexLocker locker(&lock);
        if (!acceptPictures) {
            return;
        }
        latestFrame = frame;
        shown = image;
        if (planes && coder) {
            latestPlanes = planes;
            if (wantsPoster && poster.isNull()) {
                poster = image;
            }
        }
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
                                      if (cameraOpen) {
                                          firstPictureTimer.stop();
                                          emit pictureChanged();
                                      }
                                  },
                                  Qt::QueuedConnection);
    }
}

void AirCameraCapture::tick()
{
    if (!isRecording()) {
        ticker.stop();
        return;
    }
    emit elapsedChanged(elapsedMs());
    bool reached;
    {
        QMutexLocker locker(&lock);
        reached = full;
    }
    if (reached && !limitSaid) {
        limitSaid = true;
        closeMicrophone();
        emit limitReached();
    }
}

// ---- The view ------------------------------------------------------------------------------------

AirCameraViewfinder::AirCameraViewfinder(QWidget* parent)
    : QWidget(parent)
{
    setAttribute(Qt::WA_OpaquePaintEvent);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Expanding);
}

void AirCameraViewfinder::setPicture(const QImage& picture)
{
    // As a person sees themself in a mirror; the photo and the video are not mirrored.
    mirrored = picture.mirrored(true, false);
    update();
}

QImage AirCameraViewfinder::shown() const
{
    return mirrored;
}

QSize AirCameraViewfinder::sizeHint() const
{
    return QSize(480, 270);
}

void AirCameraViewfinder::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    // The camera's own dark around its picture, as the QR camera's (AirQrViewfinder).
    painter.fillRect(rect(), AirStyle::darkColor(AirTokens::Color::Bg));
    if (mirrored.isNull()) {
        return;
    }
    const QSize fitted = mirrored.size().scaled(size(), Qt::KeepAspectRatio);
    const QRect target(QPoint((width() - fitted.width()) / 2, (height() - fitted.height()) / 2), fitted);
    painter.setRenderHint(QPainter::SmoothPixmapTransform);
    painter.drawImage(target, mirrored);
}

// ---- Camera of the attach menu -------------------------------------------------------------------

namespace {
struct Devices
{
    AirCameraCapture::Camera camera;
    std::function<std::unique_ptr<IAudioSource>()> microphone;
    QString mediaRoot;
    /** A walk put the stand-ins in: the devices of the computer never take their place again. */
    bool standIns = false;
};

Devices& devices()
{
    static Devices made;
    return made;
}

/** The dialog under way: one at a time, as the camera of calls is one. */
QPointer<AirCameraCapture>& currentCapture()
{
    static QPointer<AirCameraCapture> capture;
    return capture;
}

void explainCamera(QWidget* anchor)
{
    AirDialog::confirm(anchor, AirStrings::text(Text::QrCameraDeniedTitle), AirStrings::text(Text::CameraShotDenied),
                       AirStrings::text(Text::CallOpenSettings), AirDialog::Verb::Ink,
                       [] { MediaAccess::openSettings(MediaAccess::Device::Camera); });
}

void explainMicrophone(QWidget* anchor)
{
    AirDialog::confirm(anchor, AirStrings::text(Text::CallMicTitle), AirStrings::text(Text::CameraShotMicDenied),
                       AirStrings::text(Text::CallOpenSettings), AirDialog::Verb::Ink,
                       [] { MediaAccess::openSettings(MediaAccess::Device::Microphone); });
}

AirCameraShot::Shot shotOf(const QString& path, bool video, const QImage& picture)
{
    AirCameraShot::Shot shot;
    shot.path = path;
    shot.video = video;
    shot.picture = picture;
    return shot;
}

/** The controls of the dialog, under the view. */
struct Controls
{
    AirCameraViewfinder* view = nullptr;
    AirSegment* kind = nullptr;
    QLabel* time = nullptr;
    AirIconButton* switchCamera = nullptr;
    AirButton* shutter = nullptr;
};

QWidget* showCamera(QWidget* anchor, const std::function<void(const AirCameraShot::Shot&)>& done)
{
    const AirCameraCapture::Camera camera = devices().camera;
    AirDialog* const dialog = AirDialog::notice(anchor, AirStrings::text(Text::AttachCamera), QString());
    if (!dialog) {
        return nullptr;
    }
    dialog->setObjectName(QStringLiteral("cameraShot"));
    dialog->setVerb(AirStrings::text(Text::Cancel));
    auto* const content = new QWidget();
    auto* const column = new QVBoxLayout(content);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(AirTokens::Space::s12);
    auto controls = std::make_shared<Controls>();
    controls->view = new AirCameraViewfinder(content);
    controls->view->setObjectName(QStringLiteral("cameraShotView"));
    controls->view->setMinimumSize(480, 270);
    column->addWidget(controls->view, 1);
    auto* const row = new QHBoxLayout();
    row->setSpacing(AirTokens::Space::s12);
    controls->kind = new AirSegment(content);
    controls->kind->setObjectName(QStringLiteral("cameraShotKind"));
    controls->time = new QLabel(content);
    controls->time->setObjectName(QStringLiteral("cameraShotTime"));
    controls->time->hide();
    controls->switchCamera = new AirIconButton(QStringLiteral("refresh"), content);
    controls->switchCamera->setObjectName(QStringLiteral("cameraShotSwitch"));
    controls->switchCamera->setToolTip(AirStrings::text(Text::CircleSwitchCamera));
    controls->switchCamera->setAccessibleName(AirStrings::text(Text::CircleSwitchCamera));
    controls->shutter = new AirButton(AirButton::Kind::Ink, content);
    controls->shutter->setObjectName(QStringLiteral("cameraShotShutter"));
    controls->shutter->setText(AirStrings::text(Text::CameraShotPhoto));
    controls->shutter->setEnabled(false);
    row->addWidget(controls->kind);
    row->addWidget(controls->time);
    row->addStretch(1);
    row->addWidget(controls->switchCamera);
    row->addWidget(controls->shutter);
    column->addLayout(row);
    dialog->setContent(content);
    dialog->addFocusable(controls->kind);
    dialog->addFocusable(controls->switchCamera);
    dialog->addFocusable(controls->shutter);

    auto* const capture = new AirCameraCapture(0, dialog);
    currentCapture() = capture;
    const QPointer<AirDialog> shown(dialog);
    const auto shutterText = [controls, capture] {
        const bool video = controls->kind->current() == 1;
        controls->shutter->setText(AirStrings::text(capture->isRecording() ? Text::CameraShotStop
                                                    : video                ? Text::CameraShotVideo
                                                                           : Text::CameraShotPhoto));
        controls->kind->setEnabled(!capture->isRecording());
        controls->time->setVisible(capture->isRecording());
        controls->switchCamera->setVisible(capture->canSwitchCamera());
    };
    controls->kind->setChoices(2, [shutterText](int) { shutterText(); });
    controls->kind->setTexts({AirStrings::text(Text::CameraShotPhoto), AirStrings::text(Text::CameraShotVideo)});
    controls->kind->choice(0)->setObjectName(QStringLiteral("cameraShotPhoto"));
    controls->kind->choice(1)->setObjectName(QStringLiteral("cameraShotVideo"));
    controls->kind->setCurrent(0);
    shutterText();
    QObject::connect(capture, &AirCameraCapture::pictureChanged, controls->view, [controls, capture] {
        controls->view->setPicture(capture->preview());
        controls->shutter->setEnabled(true);
    });
    // None there, held by another app, or failing: the dialog says so and closes with OK.
    QObject::connect(capture, &AirCameraCapture::failed, dialog, [shown, controls] {
        if (!shown) {
            return;
        }
        shown->setMessage(AirStrings::text(Text::QrCameraFailed));
        shown->setVerb(AirStrings::text(Text::Ok));
        controls->shutter->setEnabled(false);
        controls->kind->setEnabled(false);
        controls->switchCamera->hide();
    });
    QObject::connect(capture, &AirCameraCapture::elapsedChanged, controls->time,
                     [controls, capture](qint64 ms) {
                         controls->time->setText(
                             Air::CameraShot::timeText(ms, capture->videoLimitMs()));
                     });
    QObject::connect(controls->switchCamera, &QAbstractButton::clicked, capture, &AirCameraCapture::switchCamera);

    // A video that stops, by Stop, at its limit or as its microphone goes, is written and goes.
    const auto stop = [shown, controls, capture, done, shutterText] {
        controls->shutter->setEnabled(false);
        const QString root = devices().mediaRoot;
        const bool stopped = capture->stopVideo([shown, controls, done, root](AirCameraCapture::Recorded recorded) {
            auto* const writing = new QFutureWatcher<QString>(controls->shutter);
            QObject::connect(writing, &QFutureWatcher<QString>::finished, controls->shutter,
                             [shown, controls, done, writing, recorded] {
                                 writing->deleteLater();
                                 const QString path = writing->result();
                                 if (path.isEmpty()) {
                                     if (shown) {
                                         shown->setMessage(AirStrings::text(Text::CameraShotVideoFailed));
                                     }
                                     controls->shutter->setEnabled(true);
                                     return;
                                 }
                                 if (shown) {
                                     shown->cancel();
                                 }
                                 if (done) {
                                     done(shotOf(path, true, recorded.poster));
                                 }
                             });
            const auto kept = std::make_shared<AirCameraCapture::Recorded>(std::move(recorded));
            writing->setFuture(QtConcurrent::run([kept, root] { return AirCameraShot::writeVideo(*kept, root); }));
        });
        if (stopped) {
            shutterText();
        }
    };
    QObject::connect(capture, &AirCameraCapture::limitReached, dialog, stop);
    QObject::connect(capture, &AirCameraCapture::lost, dialog, stop);

    const auto startVideo = [shown, capture, shutterText] {
        const auto made = devices().microphone;
        std::unique_ptr<IAudioSource> microphone = made ? made() : nullptr;
        if (!microphone || !capture->startVideo(std::move(microphone))) {
            if (shown) {
                shown->setMessage(AirStrings::text(Text::CameraShotVideoFailed));
            }
            return;
        }
        if (shown) {
            shown->setMessage(QString());
        }
        shutterText();
    };
    QObject::connect(controls->shutter, &QAbstractButton::clicked, dialog,
                     [shown, controls, capture, done, stop, startVideo] {
                         if (capture->isRecording()) {
                             stop();
                             return;
                         }
                         if (controls->kind->current() == 0) {
                             const QImage picture = capture->still();
                             if (picture.isNull()) {
                                 return;
                             }
                             const QString path = AirCameraShot::writePhoto(picture, devices().mediaRoot);
                             if (path.isEmpty()) {
                                 if (shown) {
                                     shown->setMessage(AirStrings::text(Text::StartPhotoFailedTitle));
                                 }
                                 return;
                             }
                             if (shown) {
                                 shown->cancel();
                             }
                             if (done) {
                                 done(shotOf(path, false, picture));
                             }
                             return;
                         }
                         // A video: the microphone too, asked for where the system has not yet.
                         using MediaAccess::Device;
                         using MediaAccess::State;
                         switch (MediaAccess::state(Device::Microphone)) {
                         case State::Granted:
                             startVideo();
                             return;
                         case State::Undecided:
                             MediaAccess::ask(Device::Microphone, controls->shutter, [shown, startVideo](bool granted) {
                                 if (!shown) {
                                     return;
                                 }
                                 if (granted) {
                                     startVideo();
                                 } else {
                                     explainMicrophone(shown);
                                 }
                             });
                             return;
                         case State::Denied:
                             if (shown) {
                                 explainMicrophone(shown);
                             }
                             return;
                         }
                     });
    // Closed by Cancel, Esc or a shot: the camera closes, a video under way is dropped.
    QObject::connect(dialog, &AirDialog::finished, capture, [capture](bool) { capture->close(); });
    if (!capture->open(camera)) {
        capture->fail();
    }
    return dialog;
}
} // namespace

#ifdef KHANDAQ_SCREENSHOT_HOOK
namespace {
/**
 * A made-up camera: 1280 by 720, 30 a second, bands that move and a square that goes round. Its
 * pictures are drawn and handed over on a thread of their own, as a camera's come on the thread of
 * its device, so the window's thread stays as free as with a camera.
 */
class StandInCamera : public VideoSource
{
public:
    StandInCamera()
    {
        thread.setObjectName(QStringLiteral("Stand-in camera"));
        ticker.setInterval(33);
        QObject::connect(&ticker, &QTimer::timeout, &ticker, [this] { push(); }, Qt::DirectConnection);
        ticker.moveToThread(&thread);
        thread.start();
    }
    ~StandInCamera() override
    {
        QMetaObject::invokeMethod(&ticker, [this] { ticker.stop(); }, Qt::BlockingQueuedConnection);
        thread.quit();
        thread.wait();
    }
    void subscribe() override
    {
        if (++subscribers == 1) {
            QMetaObject::invokeMethod(&ticker, [this] { ticker.start(); }, Qt::QueuedConnection);
        }
    }
    void unsubscribe() override
    {
        if (subscribers > 0 && --subscribers == 0) {
            QMetaObject::invokeMethod(&ticker, [this] { ticker.stop(); }, Qt::QueuedConnection);
        }
    }

private:
    void push()
    {
        constexpr int width = 1280;
        constexpr int height = 720;
        QImage picture(width, height, QImage::Format_RGB888);
        QPainter painter(&picture);
        for (int band = 0; band < 8; ++band) {
            painter.fillRect(QRect(band * width / 8, 0, width / 8, height),
                             QColor::fromHsv((band * 45 + count * 2) % 360, 120, 200));
        }
        const int x = static_cast<int>(width / 2 + 300 * std::cos(count / 15.0)) - 60;
        const int y = static_cast<int>(height / 2 + 200 * std::sin(count / 15.0)) - 60;
        painter.fillRect(QRect(x, y, 120, 120), AirStyle::darkColor(AirTokens::Color::FixedWhite));
        // The left half says so, so that a mirror is seen in the view and not in the file.
        painter.setPen(AirStyle::darkColor(AirTokens::Color::FixedBlack));
        painter.setFont(QFont(QStringLiteral("Helvetica"), 64, QFont::Bold));
        painter.drawText(QRect(0, 0, width / 2, height / 3), Qt::AlignCenter, QStringLiteral("LEFT"));
        painter.end();
        ++count;
        AVFrame* frame = av_frame_alloc();
        if (!frame) {
            return;
        }
        frame->width = width;
        frame->height = height;
        frame->format = AV_PIX_FMT_RGB24;
        if (av_image_alloc(frame->data, frame->linesize, width, height, AV_PIX_FMT_RGB24,
                           VideoFrame::dataAlignment)
            < 0) {
            av_frame_free(&frame);
            return;
        }
        for (int row = 0; row < height; ++row) {
            std::memcpy(frame->data[0] + row * frame->linesize[0], picture.constScanLine(row),
                        static_cast<size_t>(width) * 3);
        }
        emit frameAvailable(std::make_shared<VideoFrame>(id, frame, true));
    }

    QThread thread;
    QTimer ticker;
    std::atomic<int> subscribers{0};
    int count = 0;
};

/**
 * A made-up microphone: a soft tone at 48 kHz, as much of it as the time that went by since it last spoke, as a
 * device gives what it heard: a busy window that wakes it late loses no sound, and a video runs as long as it was
 * recorded.
 */
class StandInMicrophone : public IAudioSource
{
public:
    StandInMicrophone()
    {
        ticker.setInterval(20);
        QObject::connect(&ticker, &QTimer::timeout, &ticker, [this] { say(); });
        clock.start();
        ticker.start();
    }
    explicit operator bool() const override
    {
        return true;
    }

private:
    void say()
    {
        constexpr uint32_t rate = 48000;
        const auto due = static_cast<size_t>(clock.elapsed() * rate / 1000);
        if (due <= said) {
            return;
        }
        std::vector<int16_t> piece(due - said);
        for (size_t i = 0; i < piece.size(); ++i) {
            piece[i] = static_cast<int16_t>(4000.0 * std::sin(2.0 * 3.14159265358979 * 440.0 * (said + i) / rate));
        }
        said = due;
        emit frameAvailable(piece.data(), piece.size(), 1, rate);
    }

    QTimer ticker;
    QElapsedTimer clock;
    size_t said = 0;
};
} // namespace

void AirCameraShot::useStandIns()
{
    // Never destroyed: its thread runs until the app ends, as a device's would.
    static StandInCamera* const camera = new StandInCamera();
    AirCameraCapture::Camera made;
    made.source = camera;
    made.present = [] { return true; };
    devices().camera = made;
    devices().microphone = []() -> std::unique_ptr<IAudioSource> {
        return std::unique_ptr<IAudioSource>(new StandInMicrophone());
    };
    devices().standIns = true;
    // The system is never asked: the stand-ins need nothing of it.
    MediaAccess::setStateForShots(MediaAccess::Device::Camera, MediaAccess::State::Granted);
    MediaAccess::setStateForShots(MediaAccess::Device::Microphone, MediaAccess::State::Granted);
}
#endif

void AirCameraShot::setCamera(const AirCameraCapture::Camera& camera)
{
    if (devices().standIns) {
        return;
    }
    devices().camera = camera;
}

AirCameraCapture::Camera AirCameraShot::camera()
{
    return devices().camera;
}

void AirCameraShot::setAudio(IAudioControl* audio)
{
    if (devices().standIns) {
        return;
    }
    if (!audio) {
        devices().microphone = nullptr;
        return;
    }
    devices().microphone = [audio]() -> std::unique_ptr<IAudioSource> { return audio->makeSource(); };
}

void AirCameraShot::setMicrophone(std::function<std::unique_ptr<IAudioSource>()> make)
{
    if (devices().standIns) {
        return;
    }
    devices().microphone = std::move(make);
}

void AirCameraShot::cameraFailed()
{
    if (AirCameraCapture* const capture = currentCapture().data()) {
        if (capture->isOpen() && !capture->hasPicture()) {
            capture->fail();
        }
    }
}

bool AirCameraShot::hasCamera()
{
    const AirCameraCapture::Camera& camera = devices().camera;
    if (camera.source == nullptr) {
        return false;
    }
    return camera.present ? camera.present() : true;
}

void AirCameraShot::setMediaRoot(const QString& root)
{
    devices().mediaRoot = root;
}

QString AirCameraShot::mediaRoot()
{
    return devices().mediaRoot;
}

QWidget* AirCameraShot::open(QWidget* anchor, std::function<void(const Shot&)> done)
{
    if (!hasCamera()) {
        return AirDialog::notice(anchor, AirStrings::text(Text::QrNoCameraTitle), AirStrings::text(Text::QrNoCamera));
    }
    using MediaAccess::Device;
    using MediaAccess::State;
    switch (MediaAccess::state(Device::Camera)) {
    case State::Granted:
        return showCamera(anchor, done);
    case State::Undecided: {
        const QPointer<QWidget> guard(anchor);
        MediaAccess::ask(Device::Camera, anchor, [guard, done](bool granted) {
            if (!guard) {
                return;
            }
            if (granted) {
                showCamera(guard, done);
            } else {
                explainCamera(guard);
            }
        });
        return nullptr;
    }
    case State::Denied:
        explainCamera(anchor);
        return nullptr;
    }
    return nullptr;
}

QString AirCameraShot::writePhoto(const QImage& picture, const QString& root)
{
    if (picture.isNull() || root.isEmpty()) {
        return QString();
    }
    // KHANDAQ (MED-25, docs/MEDIA-METADATA.md): the pixels alone: Qt's JPEG writer adds nothing of
    // a camera, a place or a time; and it goes through the cleaner and its name as any photo.
    QByteArray jpeg;
    QBuffer buffer(&jpeg);
    if (!buffer.open(QIODevice::WriteOnly)
        || !picture.convertToFormat(QImage::Format_RGB32).save(&buffer, "JPG", Air::CameraShot::photoQuality)) {
        return QString();
    }
    return Air::MediaClean::writeCleaned(root + QStringLiteral("images"), jpeg);
}

QString AirCameraShot::writeVideo(const AirCameraCapture::Recorded& recorded, const QString& root)
{
    if (!recorded.fine || root.isEmpty()) {
        return QString();
    }
    const QString folder = root + QStringLiteral("videos");
    if (!QDir().mkpath(folder)) {
        return QString();
    }
    // Named as a cleaned video is, video_ and eight random hex digits (MED-25), never by the time.
    const QString path = folder + QLatin1Char('/') + Air::MediaClean::mediaName(QStringLiteral("video"), QStringLiteral("mp4"));
    const AirCircleEncoder::Outcome written = AirCircleEncoder::write(
        recorded.video, recorded.samples, recorded.sampleRate, path, std::numeric_limits<qint64>::max());
    if (written != AirCircleEncoder::Outcome::Written) {
        return QString();
    }
    // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 8): media of the app's own is cleaned as a circle is; the
    // encoder writes no place, no device and no date, so this changes nothing unless the encoder does.
    if (!Air::MediaClean::cleanFile(path)) {
        QFile::remove(path);
        return QString();
    }
    return path;
}
