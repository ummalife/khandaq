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

#include "airqrcamera.h"

#include "src/model/air/airfilesteps.h"
#include "src/platform/mediaaccess.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QDebug>
#include <QFutureWatcher>
#include <QMutex>
#include <QMutexLocker>
#include <QPainter>
#include <QPainterPath>
#include <QtConcurrent/QtConcurrentRun>

#include <utility>

using AirStrings::Text;
namespace Space = AirTokens::Space;

constexpr int AirQrCameraReader::readEveryMs;
constexpr int AirQrCameraReader::passesMs;
constexpr int AirQrCameraReader::firstPictureWaitMs;

struct AirQrCameraReader::Mailbox
{
    QMutex lock;
    /** Null once the reader has stopped: nothing is handed to it after. */
    AirQrCameraReader* reader = nullptr;
    /** A picture is on its way to the reader's thread. */
    bool waiting = false;
};

AirQrCameraReader::AirQrCameraReader(Air::QrDecode decode_, QObject* parent, int everyMs_,
                                     int firstPictureMs)
    : QObject(parent)
    , decode{std::move(decode_)}
    , everyMs{everyMs_}
{
    nextRead.setSingleShot(true);
    connect(&nextRead, &QTimer::timeout, this, &AirQrCameraReader::readLatest);
    firstPicture.setSingleShot(true);
    firstPicture.setInterval(firstPictureMs);
    connect(&firstPicture, &QTimer::timeout, this, &AirQrCameraReader::fail);
}

AirQrCameraReader::~AirQrCameraReader()
{
    stop();
}

void AirQrCameraReader::start(VideoSource* given)
{
    if (running || given == nullptr) {
        return;
    }
    source = given;
    running = true;
    sinceRead.invalidate();
    // The pictures come on the camera's thread: each is made a QImage there, and only one at a
    // time waits for the reader's thread, so a slow window drops pictures rather than piling them
    // up. The reader is handed a picture only under the mailbox's lock while it reads (stop closes
    // it), so a picture being made when it stops never reaches a reader that is gone.
    const auto box = std::make_shared<Mailbox>();
    box->reader = this;
    mailbox = box;
    frames = connect(
        given, &VideoSource::frameAvailable, this,
        [box](std::shared_ptr<VideoFrame> frame) {
            {
                const QMutexLocker locked(&box->lock);
                if (!frame || box->reader == nullptr || box->waiting) {
                    return;
                }
                box->waiting = true;
            }
            // toQImage shares the frame's buffer, which goes with the frame: a copy crosses threads.
            const QImage image = frame->toQImage().copy();
            const QMutexLocker locked(&box->lock);
            AirQrCameraReader* const reader = box->reader;
            if (reader == nullptr) {
                return;
            }
            QMetaObject::invokeMethod(
                reader,
                [reader, box, image] {
                    {
                        const QMutexLocker taken(&box->lock);
                        box->waiting = false;
                    }
                    if (reader->mailbox == box) {
                        reader->takePicture(image);
                    }
                },
                Qt::QueuedConnection);
        },
        Qt::DirectConnection);
    firstPicture.start();
    given->subscribe();
}

void AirQrCameraReader::stop()
{
    if (!running) {
        return;
    }
    running = false;
    disconnect(frames);
    if (mailbox) {
        const QMutexLocker locked(&mailbox->lock);
        mailbox->reader = nullptr;
    }
    mailbox.reset();
    // Read once into a plain pointer: GCC's -Wnull-dereference, an error in strict builds.
    if (VideoSource* const given = source.data()) {
        given->unsubscribe();
    }
    source.clear();
    nextRead.stop();
    firstPicture.stop();
    if (reading) {
        *reading = true;
        reading.reset();
    }
    latest = QImage();
}

void AirQrCameraReader::fail()
{
    if (!running) {
        return;
    }
    qWarning() << "The camera of the QR reader gave no picture";
    stop();
    emit failed();
}

bool AirQrCameraReader::isRunning() const
{
    return running;
}

int AirQrCameraReader::picturesRead() const
{
    return handed;
}

void AirQrCameraReader::takePicture(const QImage& given)
{
    if (!running || given.isNull()) {
        return;
    }
    firstPicture.stop();
    emit picture(given);
    latest = given;
    readLatest();
}

void AirQrCameraReader::readLatest()
{
    if (!running || reading || latest.isNull() || !decode) {
        return;
    }
    if (sinceRead.isValid() && sinceRead.elapsed() < everyMs) {
        if (!nextRead.isActive()) {
            nextRead.start(static_cast<int>(everyMs - sinceRead.elapsed()));
        }
        return;
    }
    const QImage image = latest;
    latest = QImage();
    const auto flag = std::make_shared<std::atomic<bool>>(false);
    reading = flag;
    ++handed;
    sinceRead.start();
    const Air::QrDecode decoder = decode;
    auto* const watcher = new QFutureWatcher<Air::QrOutcome>(this);
    connect(watcher, &QFutureWatcher<Air::QrOutcome>::finished, this, [this, watcher, flag] {
        watcher->deleteLater();
        if (*flag || reading != flag) {
            return;
        }
        reading.reset();
        const Air::QrOutcome outcome = watcher->result();
        using Kind = Air::QrOutcome::Kind;
        switch (outcome.kind) {
        case Kind::Link:
        case Kind::Id:
        case Kind::Key:
        case Kind::Damaged:
        case Kind::Update:
            stop();
            emit found(outcome);
            return;
        case Kind::NotKhandaq:
            emit notOurs();
            break;
        case Kind::NoCode:
        case Kind::NoPicture:
        case Kind::Unreadable:
        case Kind::TooLarge:
        case Kind::Cancelled:
            break;
        }
        readLatest();
    });
    watcher->setFuture(QtConcurrent::run(&Air::fileReads(), [image, decoder, flag]() {
        return Air::readQr(image, decoder, *flag, passesMs);
    }));
}

AirQrViewfinder::AirQrViewfinder(QWidget* parent)
    : QWidget(parent)
{
    setAccessibleName(AirStrings::text(Text::QrCameraTitle));
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
}

void AirQrViewfinder::setPicture(const QImage& picture)
{
    // Mirrored as a person sees themself; the reader reads the picture as it came.
    mirrored = picture.mirrored(true, false);
    update();
}

QImage AirQrViewfinder::shown() const
{
    return mirrored;
}

QSize AirQrViewfinder::sizeHint() const
{
    // The width of a dialog's words.
    const int side = AirTokens::Size::dialog - 2 * Space::s24;
    return QSize(side, side);
}

void AirQrViewfinder::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setRenderHint(QPainter::SmoothPixmapTransform);
    const QRectF box = rect();
    const qreal corner = Space::s12;
    QPainterPath outline;
    outline.addRoundedRect(box, corner, corner);
    painter.setClipPath(outline);
    painter.fillRect(box, AirStyle::darkColor(AirTokens::Color::Bg));
    if (!mirrored.isNull()) {
        // The picture fills the square, cut at its longer sides.
        const QSizeF scaled =
            QSizeF(mirrored.size()).scaled(box.size(), Qt::KeepAspectRatioByExpanding);
        QRectF target(QPointF(), scaled);
        target.moveCenter(box.center());
        painter.drawImage(target, mirrored);
    }
    // The square a code goes in, and the rest a little darker.
    const qreal side = box.width() * 0.62;
    const QRectF frame(box.center().x() - side / 2, box.center().y() - side / 2, side, side);
    QPainterPath around;
    around.addRect(box);
    QPainterPath inside;
    inside.addRoundedRect(frame, corner, corner);
    painter.fillPath(around.subtracted(inside), AirStyle::darkColor(AirTokens::Color::MediaShade));
    QPen pen(AirStyle::darkColor(AirTokens::Color::FixedWhite), 3);
    painter.setPen(pen);
    painter.setBrush(Qt::NoBrush);
    painter.drawRoundedRect(frame, corner, corner);
}

namespace {
AirQrCamera::Camera& current()
{
    static AirQrCamera::Camera camera;
    return camera;
}

/** The reading under way: one at a time, as the camera of calls is one. */
QPointer<AirQrCameraReader>& currentReader()
{
    static QPointer<AirQrCameraReader> reader;
    return reader;
}

void explainAccess(QWidget* anchor)
{
    AirDialog::confirm(anchor, AirStrings::text(Text::QrCameraDeniedTitle),
                       AirStrings::text(Text::QrCameraDenied),
                       AirStrings::text(Text::CallOpenSettings),
                       AirDialog::Verb::Ink,
                       [] { MediaAccess::openSettings(MediaAccess::Device::Camera); });
}

QWidget* showReading(QWidget* anchor, const Air::QrDecode& decode,
                     const std::function<void(const Air::QrOutcome&)>& done)
{
    const AirQrCamera::Camera camera = current();
    // The words under the title say what to do, and what the camera has seen of a code not ours.
    AirDialog* const dialog = AirDialog::notice(anchor, AirStrings::text(Text::QrCameraTitle),
                                                AirStrings::text(Text::QrCameraPoint));
    if (!dialog) {
        return nullptr;
    }
    dialog->setObjectName(QStringLiteral("qrCamera"));
    dialog->setVerb(AirStrings::text(Text::Cancel));
    auto* const view = new AirQrViewfinder();
    view->setObjectName(QStringLiteral("qrCameraView"));
    dialog->setContent(view);

    if (camera.prepare) {
        camera.prepare();
    }
    auto* const reader = new AirQrCameraReader(decode, dialog);
    QObject::connect(reader, &AirQrCameraReader::picture, view, &AirQrViewfinder::setPicture);
    QObject::connect(reader, &AirQrCameraReader::notOurs, dialog,
                     [dialog] { dialog->setMessage(AirStrings::text(Text::QrNoId)); });
    // None there, held by another app, or failing: the dialog says so and closes with OK.
    QObject::connect(reader, &AirQrCameraReader::failed, dialog, [dialog] {
        dialog->setMessage(AirStrings::text(Text::QrCameraFailed));
        dialog->setVerb(AirStrings::text(Text::Ok));
    });
    const QPointer<AirDialog> shown(dialog);
    QObject::connect(reader, &AirQrCameraReader::found, dialog,
                     [shown, done](const Air::QrOutcome& outcome) {
                         if (shown) {
                             shown->cancel();
                         }
                         if (done) {
                             done(outcome);
                         }
                     });
    QObject::connect(dialog, &AirDialog::finished, reader, [reader, camera](bool) {
        reader->stop();
        if (camera.restore) {
            camera.restore();
        }
    });
    currentReader() = reader;
    reader->start(camera.source);
    return dialog;
}
} // namespace

void AirQrCamera::setCamera(const Camera& camera)
{
    current() = camera;
}

AirQrCamera::Camera AirQrCamera::camera()
{
    return current();
}

void AirQrCamera::cameraFailed()
{
    if (AirQrCameraReader* const reader = currentReader().data()) {
        reader->fail();
    }
}

bool AirQrCamera::hasCamera()
{
    const Camera& camera = current();
    if (camera.source == nullptr) {
        return false;
    }
    return camera.present ? camera.present() : true;
}

QWidget* AirQrCamera::open(QWidget* anchor, const Air::QrDecode& decode,
                           std::function<void(const Air::QrOutcome&)> done)
{
    if (!hasCamera()) {
        return AirDialog::notice(anchor, AirStrings::text(Text::QrNoCameraTitle),
                                 AirStrings::text(Text::QrNoCamera));
    }
    using MediaAccess::Device;
    using MediaAccess::State;
    switch (MediaAccess::state(Device::Camera)) {
    case State::Granted:
        return showReading(anchor, decode, done);
    case State::Undecided: {
        const QPointer<QWidget> guard(anchor);
        MediaAccess::ask(Device::Camera, anchor, [guard, decode, done](bool granted) {
            if (!guard) {
                return;
            }
            if (granted) {
                showReading(guard, decode, done);
            } else {
                explainAccess(guard);
            }
        });
        return nullptr;
    }
    case State::Denied:
        explainAccess(anchor);
        return nullptr;
    }
    return nullptr;
}
