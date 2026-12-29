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

#include "src/widget/air/aircameracapture.h"

#include "audio/iaudiosource.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideoframe.h"
#include "src/platform/mediaaccess.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"

#include <QDir>
#include <QLabel>
#include <QPainter>
#include <QRegularExpression>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <cstring>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavutil/frame.h>
#include <libavutil/imgutils.h>
#include <libavutil/pixfmt.h>
#pragma GCC diagnostic pop
}

/**
 * KHANDAQ (parity MED-07, docs/MESSAGE-MENU.md section 4.3): Camera of the attach menu, from a camera
 * and a microphone of the test. The camera of the computer is never opened.
 */
namespace {
using Text = AirStrings::Text;

/** A camera of the test: the pictures it is given. */
class CardCamera : public VideoSource
{
public:
    void subscribe() override
    {
        ++subscribers;
    }
    void unsubscribe() override
    {
        --subscribers;
    }
    void push(const QImage& picture)
    {
        const QImage rgb = picture.convertToFormat(QImage::Format_RGB888);
        AVFrame* frame = av_frame_alloc();
        QVERIFY(frame != nullptr);
        frame->width = rgb.width();
        frame->height = rgb.height();
        frame->format = AV_PIX_FMT_RGB24;
        if (av_image_alloc(frame->data, frame->linesize, rgb.width(), rgb.height(), AV_PIX_FMT_RGB24,
                           VideoFrame::dataAlignment)
            < 0) {
            av_frame_free(&frame);
            QFAIL("No room for a frame");
        }
        for (int y = 0; y < rgb.height(); ++y) {
            std::memcpy(frame->data[0] + y * frame->linesize[0], rgb.constScanLine(y),
                        static_cast<size_t>(rgb.width()) * 3);
        }
        emit frameAvailable(std::make_shared<VideoFrame>(id, frame, true));
    }

    int subscribers = 0;
};

/** A microphone of the test: a 440 Hz tone, as much of it as it is asked for. */
class ToneMicrophone : public IAudioSource
{
public:
    explicit operator bool() const override
    {
        return true;
    }
    void say(qint64 ms)
    {
        constexpr uint32_t rate = 48000;
        const size_t total = static_cast<size_t>(ms * rate / 1000);
        const size_t pieceSize = rate / 50;
        std::vector<int16_t> piece(pieceSize);
        for (size_t done = 0; done < total; done += pieceSize) {
            const size_t count = std::min(pieceSize, total - done);
            for (size_t i = 0; i < count; ++i) {
                piece[i] = static_cast<int16_t>(12000.0 * std::sin(2.0 * 3.14159265358979 * 440.0 * (said + i) / rate));
            }
            said += count;
            emit frameAvailable(piece.data(), count, 1, rate);
        }
    }
    size_t said = 0;
};

/** A picture of 1280 by 720 whose left half is red and right half blue: a mirror shows. */
QImage halves(int width = 1280, int height = 720)
{
    QImage picture(width, height, QImage::Format_RGB32);
    QPainter painter(&picture);
    painter.fillRect(QRect(0, 0, width / 2, height), QColor(220, 20, 20));
    painter.fillRect(QRect(width / 2, 0, width - width / 2, height), QColor(20, 20, 220));
    return picture;
}

bool reddish(QRgb pixel)
{
    return qRed(pixel) > 150 && qBlue(pixel) < 90;
}

bool bluish(QRgb pixel)
{
    return qBlue(pixel) > 150 && qRed(pixel) < 90;
}

AirDialog* shownDialog(QWidget* window)
{
    for (AirDialog* const dialog : window->findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

QString wordsOf(QWidget* dialog)
{
    QStringList words;
    for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
        if (label->isVisible() && !label->text().isEmpty()) {
            words << label->text();
        }
    }
    return words.join(QStringLiteral(" | "));
}

QAbstractButton* buttonSaying(QWidget* dialog, const QString& text)
{
    for (QAbstractButton* const button : dialog->findChildren<QAbstractButton*>()) {
        if (button->isVisible() && button->text() == text) {
            return button;
        }
    }
    return nullptr;
}

QString said(Text text)
{
    return AirStrings::text(text);
}
} // namespace

class TestAirCameraCapture : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void aPhotoIsTheCamerasPictureNotMirrored();
    void aPhotoIsWrittenWithItsPixelsAlone();
    void aVideoRecordsFromTheMicrophonesClock();
    void aVideoStopsAtItsLongest();
    void aVideoOfFullHdHas1080LinesAndItsOwnLimit();
    void theDialogTakesAPhotoAndCloses();
    void theDialogRecordsAVideoAndCloses();
    void theDialogSaysTheLimitOfFullHd();
    void theViewIsMirrored();
    void noCameraIsSaid();
    void aCameraTheSystemRefusesSaysHowToAllowIt();
    void aMicrophoneTheSystemRefusesSaysHowToAllowIt();
    void aCameraWithoutPicturesHasFailed();
    void cancelClosesTheCameraAndGivesNothing();

private:
    std::unique_ptr<QWidget> window;
    std::unique_ptr<CardCamera> camera;
    QPointer<ToneMicrophone> microphone;
    std::unique_ptr<QTemporaryDir> media;
    int prepared = 0;
    int restored = 0;
};

void TestAirCameraCapture::init()
{
    window.reset(new QWidget());
    window->resize(900, 800);
    window->show();
    QVERIFY(QTest::qWaitForWindowExposed(window.get()));
    camera.reset(new CardCamera());
    media.reset(new QTemporaryDir());
    QVERIFY(media->isValid());
    prepared = 0;
    restored = 0;
    AirCameraCapture::Camera given;
    given.source = camera.get();
    given.present = [] { return true; };
    given.prepare = [this] { ++prepared; };
    given.restore = [this] { ++restored; };
    AirCameraShot::setCamera(given);
    AirCameraShot::setMicrophone([this]() -> std::unique_ptr<IAudioSource> {
        auto* const made = new ToneMicrophone();
        microphone = made;
        return std::unique_ptr<IAudioSource>(made);
    });
    AirCameraShot::setMediaRoot(media->path() + QLatin1Char('/'));
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return MediaAccess::State::Granted; },
                                   [](MediaAccess::Device) { return true; });
}

void TestAirCameraCapture::cleanup()
{
    AirCameraShot::setCamera(AirCameraCapture::Camera());
    AirCameraShot::setMicrophone(nullptr);
    MediaAccess::setSystemForTests(nullptr, nullptr);
    window.reset();
    camera.reset();
    media.reset();
}

void TestAirCameraCapture::aPhotoIsTheCamerasPictureNotMirrored()
{
    AirCameraCapture capture;
    QVERIFY(capture.open(AirCameraShot::camera()));
    QCOMPARE(prepared, 1);
    QCOMPARE(camera->subscribers, 1);
    QVERIFY(capture.still().isNull());
    QSignalSpy shown(&capture, &AirCameraCapture::pictureChanged);
    camera->push(halves());
    QTRY_VERIFY(!shown.isEmpty());
    QVERIFY(capture.hasPicture());
    // The camera's picture whole, its left on the left.
    const QImage still = capture.still();
    QCOMPARE(still.size(), QSize(1280, 720));
    QVERIFY(reddish(still.pixel(100, 360)));
    QVERIFY(bluish(still.pixel(1180, 360)));
    // The view's, small, not mirrored either: the view mirrors it.
    const QImage preview = capture.preview();
    QCOMPARE(preview.size(), QSize(640, 360));
    QVERIFY(reddish(preview.pixel(50, 180)));
    capture.close();
    QCOMPARE(camera->subscribers, 0);
    QCOMPARE(restored, 1);
    QVERIFY(!capture.isOpen());
}

void TestAirCameraCapture::aPhotoIsWrittenWithItsPixelsAlone()
{
    const QString path = AirCameraShot::writePhoto(halves(), AirCameraShot::mediaRoot());
    QVERIFY(!path.isEmpty());
    QCOMPARE(QFileInfo(path).dir().dirName(), QStringLiteral("images"));
    QVERIFY2(QRegularExpression(QStringLiteral("^photo_[0-9a-f]{8}\\.jpg$")).match(QFileInfo(path).fileName()).hasMatch(),
             qPrintable(QFileInfo(path).fileName()));
    QFile file(path);
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QByteArray bytes = file.readAll();
    // A JPEG, with no Exif, no XMP and no comment: APP1 and COM never stand in it.
    QVERIFY(bytes.startsWith(QByteArray::fromHex("FFD8")));
    QVERIFY(!bytes.contains(QByteArray::fromHex("FFE1")));
    QVERIFY(!bytes.contains(QByteArray("Exif")));
    QVERIFY(!bytes.contains(QByteArray("http://ns.adobe.com/xap")));
    const QImage read(path);
    QCOMPARE(read.size(), QSize(1280, 720));
    QVERIFY(reddish(read.pixel(100, 360)));
    QVERIFY(bluish(read.pixel(1180, 360)));
    QVERIFY(AirCameraShot::writePhoto(QImage(), AirCameraShot::mediaRoot()).isEmpty());
}

void TestAirCameraCapture::aVideoRecordsFromTheMicrophonesClock()
{
    AirCameraCapture capture;
    QVERIFY(capture.open(AirCameraShot::camera()));
    // No picture yet: nothing to fit a video to.
    auto* const early = new ToneMicrophone();
    QVERIFY(!capture.startVideo(std::unique_ptr<IAudioSource>(early)));
    camera->push(halves(1920, 1080));
    QTRY_VERIFY(capture.hasPicture());
    auto* const tone = new ToneMicrophone();
    QVERIFY(capture.startVideo(std::unique_ptr<IAudioSource>(tone)));
    QVERIFY(capture.isRecording());
    QVERIFY(!capture.startVideo(std::unique_ptr<IAudioSource>(new ToneMicrophone())));
    // Its first picture of the video, then two seconds of sound: a picture each 30th of them.
    camera->push(halves(1920, 1080));
    QTest::qWait(50);
    tone->say(2000);
    QCOMPARE(capture.elapsedMs(), qint64{2000});
    bool handed = false;
    AirCameraCapture::Recorded got;
    QVERIFY(capture.stopVideo([&](AirCameraCapture::Recorded recorded) {
        handed = true;
        got = std::move(recorded);
    }));
    QVERIFY(!capture.isRecording());
    // The camera stays open after a video.
    QVERIFY(capture.isOpen());
    QCOMPARE(camera->subscribers, 1);
    QTRY_VERIFY_WITH_TIMEOUT(handed, 20000);
    QVERIFY(got.fine);
    QCOMPARE(got.durationMs, qint64{2000});
    QCOMPARE(got.video.width, 1280);
    QCOMPARE(got.video.height, 720);
    QCOMPARE(static_cast<int>(got.video.samples.size()), 60);
    QVERIFY(!got.poster.isNull());
    QVERIFY(reddish(got.poster.pixel(20, got.poster.height() / 2)));

    const QString path = AirCameraShot::writeVideo(got, AirCameraShot::mediaRoot());
    QVERIFY(!path.isEmpty());
    QCOMPARE(QFileInfo(path).dir().dirName(), QStringLiteral("videos"));
    QVERIFY2(QRegularExpression(QStringLiteral("^video_[0-9a-f]{8}\\.mp4$")).match(QFileInfo(path).fileName()).hasMatch(),
             qPrintable(QFileInfo(path).fileName()));
    const qint64 length = Air::videoLengthMs(path);
    QVERIFY2(qAbs(length - 2000) < 100, qPrintable(QString::number(length)));
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, QSize(320, 320));
    QCOMPARE(first.shape, QSize(1280, 720));
    // Not mirrored in the file: its left is red.
    QVERIFY(!first.image.isNull());
    QVERIFY(reddish(first.image.pixel(10, first.image.height() / 2)));
    // Nothing of a camera, a place or a time in the file.
    QFile file(path);
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QByteArray bytes = file.readAll();
    QVERIFY(!bytes.contains(QByteArray("udta")));
    QVERIFY(!bytes.contains(QByteArray("\xA9xyz")));
    capture.close();
    QCOMPARE(camera->subscribers, 0);
}

void TestAirCameraCapture::aVideoStopsAtItsLongest()
{
    AirCameraCapture capture(1000);
    QVERIFY(capture.open(AirCameraShot::camera()));
    camera->push(halves());
    QTRY_VERIFY(capture.hasPicture());
    auto* const tone = new ToneMicrophone();
    QVERIFY(capture.startVideo(std::unique_ptr<IAudioSource>(tone)));
    camera->push(halves());
    QTest::qWait(50);
    QSignalSpy limit(&capture, &AirCameraCapture::limitReached);
    tone->say(1500);
    QCOMPARE(capture.elapsedMs(), qint64{1000});
    QTRY_COMPARE(limit.count(), 1);
    bool handed = false;
    qint64 duration = 0;
    QVERIFY(capture.stopVideo([&](AirCameraCapture::Recorded recorded) {
        handed = true;
        duration = recorded.durationMs;
    }));
    QTRY_VERIFY_WITH_TIMEOUT(handed, 20000);
    QCOMPARE(duration, qint64{1000});
}

void TestAirCameraCapture::aVideoOfFullHdHas1080LinesAndItsOwnLimit()
{
    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): Full HD of Settings > Calls,
    // from a camera of 1080 lines: 1920 by 1080, for five minutes while the build sends no group
    // file over 200 MiB.
    AirCameraCapture::Camera fullHd = AirCameraShot::camera();
    fullHd.quality = [] { return Air::CameraQuality::Choice::FullHd; };
    AirCameraCapture capture;
    QVERIFY(capture.open(fullHd));
    camera->push(halves(1920, 1080));
    QTRY_VERIFY(capture.hasPicture());
    auto* const tone = new ToneMicrophone();
    QVERIFY(capture.startVideo(std::unique_ptr<IAudioSource>(tone)));
    QCOMPARE(capture.videoLimitMs(),
             Air::LargeFiles::groupV2Send ? qint64{600000} : qint64{300000});
    camera->push(halves(1920, 1080));
    QTest::qWait(50);
    tone->say(1000);
    bool handed = false;
    AirCameraCapture::Recorded got;
    QVERIFY(capture.stopVideo([&](AirCameraCapture::Recorded recorded) {
        handed = true;
        got = std::move(recorded);
    }));
    QTRY_VERIFY_WITH_TIMEOUT(handed, 20000);
    QVERIFY(got.fine);
    QCOMPARE(got.video.width, 1920);
    QCOMPARE(got.video.height, 1080);
    QCOMPARE(static_cast<int>(got.video.samples.size()), 30);
    capture.close();
    // A camera of 720 lines: a video of HD, for ten minutes.
    AirCameraCapture hd;
    QVERIFY(hd.open(fullHd));
    camera->push(halves(1280, 720));
    QTRY_VERIFY(hd.hasPicture());
    QVERIFY(hd.startVideo(std::unique_ptr<IAudioSource>(new ToneMicrophone())));
    QCOMPARE(hd.videoLimitMs(), qint64{600000});
    hd.cancelVideo();
    hd.close();
    QCOMPARE(camera->subscribers, 0);
}

void TestAirCameraCapture::theDialogTakesAPhotoAndCloses()
{
    QList<AirCameraShot::Shot> given;
    QWidget* const dialog =
        AirCameraShot::open(window.get(), [&given](const AirCameraShot::Shot& shot) { given.append(shot); });
    QVERIFY(dialog);
    QCOMPARE(dialog->objectName(), QStringLiteral("cameraShot"));
    QCOMPARE(camera->subscribers, 1);
    auto* const shutter = dialog->findChild<QAbstractButton*>(QStringLiteral("cameraShotShutter"));
    QVERIFY(shutter);
    QCOMPARE(shutter->text(), said(Text::CameraShotPhoto));
    // Nothing to take before the first picture.
    QVERIFY(!shutter->isEnabled());
    camera->push(halves());
    QTRY_VERIFY(shutter->isEnabled());
    shutter->click();
    QCOMPARE(given.size(), 1);
    QVERIFY(!given.first().video);
    QVERIFY(QFileInfo::exists(given.first().path));
    QCOMPARE(given.first().picture.size(), QSize(1280, 720));
    QCOMPARE(camera->subscribers, 0);
    QCOMPARE(restored, 1);
    QTRY_VERIFY(shownDialog(window.get()) == nullptr);
}

void TestAirCameraCapture::theDialogRecordsAVideoAndCloses()
{
    QList<AirCameraShot::Shot> given;
    QWidget* const dialog =
        AirCameraShot::open(window.get(), [&given](const AirCameraShot::Shot& shot) { given.append(shot); });
    QVERIFY(dialog);
    camera->push(halves());
    auto* const shutter = dialog->findChild<QAbstractButton*>(QStringLiteral("cameraShotShutter"));
    auto* const video = dialog->findChild<QAbstractButton*>(QStringLiteral("cameraShotVideo"));
    auto* const time = dialog->findChild<QLabel*>(QStringLiteral("cameraShotTime"));
    QVERIFY(shutter && video && time);
    QTRY_VERIFY(shutter->isEnabled());
    video->click();
    QCOMPARE(shutter->text(), said(Text::CameraShotVideo));
    QVERIFY(!time->isVisible());
    shutter->click();
    // Recording: the shutter stops it, the time runs, the choice waits.
    QCOMPARE(shutter->text(), said(Text::CameraShotStop));
    QVERIFY(time->isVisible());
    QVERIFY(microphone);
    camera->push(halves());
    QTest::qWait(50);
    microphone->say(1500);
    const qint64 limit = Air::CameraShot::videoLimitMs(Air::CameraQuality::Choice::Hd,
                                                       Air::LargeFiles::groupV2Send);
    QTRY_COMPARE(time->text(), Air::CameraShot::timeText(1500, limit));
    shutter->click();
    QTRY_COMPARE_WITH_TIMEOUT(given.size(), 1, 20000);
    QVERIFY(given.first().video);
    QVERIFY(given.first().path.endsWith(QStringLiteral(".mp4")));
    const qint64 length = Air::videoLengthMs(given.first().path);
    QVERIFY2(qAbs(length - 1500) < 100, qPrintable(QString::number(length)));
    QVERIFY(!given.first().picture.isNull());
    QCOMPARE(camera->subscribers, 0);
    QTRY_VERIFY(shownDialog(window.get()) == nullptr);
}

void TestAirCameraCapture::theDialogSaysTheLimitOfFullHd()
{
    AirCameraCapture::Camera fullHd = AirCameraShot::camera();
    fullHd.quality = [] { return Air::CameraQuality::Choice::FullHd; };
    AirCameraShot::setCamera(fullHd);
    QWidget* const dialog = AirCameraShot::open(window.get(), [](const AirCameraShot::Shot&) {});
    QVERIFY(dialog);
    camera->push(halves(1920, 1080));
    auto* const shutter = dialog->findChild<QAbstractButton*>(QStringLiteral("cameraShotShutter"));
    auto* const video = dialog->findChild<QAbstractButton*>(QStringLiteral("cameraShotVideo"));
    auto* const time = dialog->findChild<QLabel*>(QStringLiteral("cameraShotTime"));
    QVERIFY(shutter && video && time);
    QTRY_VERIFY(shutter->isEnabled());
    video->click();
    shutter->click();
    QCOMPARE(shutter->text(), said(Text::CameraShotStop));
    QCOMPARE(time->text(), Air::LargeFiles::groupV2Send ? QStringLiteral("0:00 / 10:00")
                                                        : QStringLiteral("0:00 / 5:00"));
    QAbstractButton* const cancel = buttonSaying(dialog, said(Text::Cancel));
    QVERIFY(cancel);
    cancel->click();
    QCOMPARE(camera->subscribers, 0);
}

void TestAirCameraCapture::theViewIsMirrored()
{
    QWidget* const dialog = AirCameraShot::open(window.get(), [](const AirCameraShot::Shot&) {});
    QVERIFY(dialog);
    auto* const view = dialog->findChild<AirCameraViewfinder*>(QStringLiteral("cameraShotView"));
    QVERIFY(view);
    camera->push(halves());
    QTRY_VERIFY(!view->shown().isNull());
    // As a person sees themself: the left of the camera on the right.
    QVERIFY(bluish(view->shown().pixel(20, view->shown().height() / 2)));
    QVERIFY(reddish(view->shown().pixel(view->shown().width() - 20, view->shown().height() / 2)));
}

void TestAirCameraCapture::noCameraIsSaid()
{
    AirCameraCapture::Camera none;
    none.source = camera.get();
    none.present = [] { return false; };
    AirCameraShot::setCamera(none);
    QVERIFY(!AirCameraShot::hasCamera());
    QWidget* const dialog = AirCameraShot::open(window.get(), [](const AirCameraShot::Shot&) {});
    QVERIFY(dialog);
    QVERIFY(wordsOf(dialog).contains(said(Text::QrNoCamera)));
    QCOMPARE(camera->subscribers, 0);
    AirCameraShot::setCamera(AirCameraCapture::Camera());
    QVERIFY(!AirCameraShot::hasCamera());
}

void TestAirCameraCapture::aCameraTheSystemRefusesSaysHowToAllowIt()
{
    MediaAccess::setSystemForTests([](MediaAccess::Device) { return MediaAccess::State::Denied; },
                                   [](MediaAccess::Device) { return false; });
    QVERIFY(AirCameraShot::open(window.get(), [](const AirCameraShot::Shot&) {}) == nullptr);
    AirDialog* const dialog = shownDialog(window.get());
    QVERIFY(dialog);
    QVERIFY(wordsOf(dialog).contains(said(Text::CameraShotDenied)));
    QVERIFY(buttonSaying(dialog, said(Text::CallOpenSettings)));
    QCOMPARE(camera->subscribers, 0);
}

void TestAirCameraCapture::aMicrophoneTheSystemRefusesSaysHowToAllowIt()
{
    MediaAccess::setSystemForTests(
        [](MediaAccess::Device device) {
            return device == MediaAccess::Device::Camera ? MediaAccess::State::Granted : MediaAccess::State::Denied;
        },
        [](MediaAccess::Device) { return false; });
    QWidget* const dialog = AirCameraShot::open(window.get(), [](const AirCameraShot::Shot&) {});
    QVERIFY(dialog);
    camera->push(halves());
    auto* const shutter = dialog->findChild<QAbstractButton*>(QStringLiteral("cameraShotShutter"));
    auto* const video = dialog->findChild<QAbstractButton*>(QStringLiteral("cameraShotVideo"));
    QTRY_VERIFY(shutter->isEnabled());
    video->click();
    shutter->click();
    // Nothing records; the words say how to allow the microphone.
    QVERIFY(!microphone);
    QCOMPARE(shutter->text(), said(Text::CameraShotVideo));
    bool explained = false;
    for (AirDialog* const shown : window->findChildren<AirDialog*>()) {
        explained = explained || (shown->isVisible() && wordsOf(shown).contains(said(Text::CameraShotMicDenied))
                                  && buttonSaying(shown, said(Text::CallOpenSettings)));
    }
    QVERIFY(explained);
}

void TestAirCameraCapture::aCameraWithoutPicturesHasFailed()
{
    AirCameraCapture capture;
    QSignalSpy failed(&capture, &AirCameraCapture::failed);
    QVERIFY(capture.open(AirCameraShot::camera()));
    QTRY_COMPARE_WITH_TIMEOUT(failed.count(), 1, AirCameraCapture::firstPictureWaitMs + 2000);
    QVERIFY(!capture.isOpen());
    QCOMPARE(camera->subscribers, 0);

    QWidget* const dialog = AirCameraShot::open(window.get(), [](const AirCameraShot::Shot&) {});
    QVERIFY(dialog);
    AirCameraShot::cameraFailed();
    QTRY_VERIFY(wordsOf(dialog).contains(said(Text::QrCameraFailed)));
    QVERIFY(buttonSaying(dialog, said(Text::Ok)));
    QCOMPARE(camera->subscribers, 0);
}

void TestAirCameraCapture::cancelClosesTheCameraAndGivesNothing()
{
    int given = 0;
    QWidget* const dialog = AirCameraShot::open(window.get(), [&given](const AirCameraShot::Shot&) { ++given; });
    QVERIFY(dialog);
    camera->push(halves());
    QAbstractButton* const cancel = buttonSaying(dialog, said(Text::Cancel));
    QVERIFY(cancel);
    cancel->click();
    QCOMPARE(camera->subscribers, 0);
    QCOMPARE(restored, 1);
    QCOMPARE(given, 0);
    QVERIFY(QDir(AirCameraShot::mediaRoot() + QStringLiteral("images")).entryList(QDir::Files).isEmpty());
}

QTEST_MAIN(TestAirCameraCapture)
#include "aircameracapture_test.moc"
