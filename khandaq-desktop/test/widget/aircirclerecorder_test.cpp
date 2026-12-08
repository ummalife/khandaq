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

#include "src/widget/air/aircirclerecorder.h"

#include "audio/iaudiosource.h"
#include "src/model/air/aircircleencoder.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"

#include <QPainter>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cmath>
#include <cstring>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavutil/imgutils.h>
#pragma GCC diagnostic pop
}

/*
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 1, 2 and 9): the recording of a circle on the
 * desktop, from a camera and a microphone the test makes: test cards and a 440 Hz tone, never the
 * camera or the microphone of the computer.
 */

namespace {
using namespace Air::VideoMessage;

constexpr int rate = 48000;

/** The test card's colours: bands a square cut leaves out, and two halves a mirror swaps. */
const QColor band(0xd0, 0x20, 0x20);
const QColor leftHalf(0x20, 0x40, 0xc0);
const QColor rightHalf(0xf6, 0xc8, 0x5f);

/** A card of size: red bands at the sides, the centre square blue on its left, sand on its right. */
QImage card(const QSize& size)
{
    QImage image(size, QImage::Format_RGB888);
    image.fill(band);
    const int side = std::min(size.width(), size.height());
    const int left = (size.width() - side) / 2;
    const int top = (size.height() - side) / 2;
    QPainter painter(&image);
    painter.fillRect(left, top, side / 2, side, leftHalf);
    painter.fillRect(left + side / 2, top, side - side / 2, side, rightHalf);
    return image;
}

/** A camera of the test: it sends the cards it is given and counts who listens. */
class CardCamera : public VideoSource
{
public:
    void subscribe() override
    {
        ++subscribers;
        ++opened;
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
        if (av_image_alloc(frame->data, frame->linesize, rgb.width(), rgb.height(),
                           AV_PIX_FMT_RGB24, VideoFrame::dataAlignment)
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
    int opened = 0;
};

/** A microphone of the test: a 440 Hz tone, as much of it as it is asked for. */
class ToneMicrophone : public IAudioSource
{
public:
    explicit operator bool() const override
    {
        return true;
    }
    /** ms of the tone, in pieces of pieceMs (20 by default), as a microphone gives them. */
    void say(qint64 ms, uint8_t channels = 1, qint64 pieceMs = 20)
    {
        const size_t total = static_cast<size_t>(ms * rate / 1000);
        const size_t pieceSize = static_cast<size_t>(pieceMs * rate / 1000);
        std::vector<int16_t> piece(pieceSize * channels);
        for (size_t done = 0; done < total; done += pieceSize) {
            const size_t count = std::min(pieceSize, total - done);
            for (size_t i = 0; i < count; ++i) {
                const auto value = static_cast<int16_t>(
                    12000.0 * std::sin(2.0 * 3.14159265358979 * 440.0 * (said + i) / rate));
                for (uint8_t c = 0; c < channels; ++c) {
                    piece[i * channels + c] = value;
                }
            }
            said += count;
            emit frameAvailable(piece.data(), count, channels, rate);
        }
    }
    size_t said = 0;
};

AirCircleRecorder::Camera cameraOf(CardCamera* source, int* switches = nullptr,
                                   int* restores = nullptr)
{
    AirCircleRecorder::Camera camera;
    camera.source = source;
    camera.canSwitch = [switches] { return switches != nullptr; };
    if (switches) {
        camera.switchCamera = [switches] { ++*switches; };
    }
    camera.restore = [restores] {
        if (restores) {
            ++*restores;
        }
    };
    return camera;
}

/** Ends the recording and waits until the recorder handed what it recorded over. */
void finish(AirCircleRecorder& recorder, AirCircleRecorder::Recorded* result)
{
    bool done = false;
    const bool started = recorder.finish([&done, result](AirCircleRecorder::Recorded taken) {
        *result = std::move(taken);
        done = true;
    });
    QVERIFY(started);
    QTRY_VERIFY_WITH_TIMEOUT(done, 60000);
}
} // namespace

class TestAirCircleRecorder : public QObject
{
    Q_OBJECT
private slots:
    void nothingIsRecordedBeforeTheFirstPicture();
    void theMicrophoneIsTheClockOfThePictures();
    void theFileIsTheCentreSquareNotMirrored();
    void aMinuteStopsTheRecordingAndClosesTheDevices();
    void cancelClosesTheCameraAndTheMicrophoneAtOnce();
    void aCameraThatGivesNoPictureFails();
    void switchCameraGoesOnRecording();
    void oneRecordingAtATime();
};

void TestAirCircleRecorder::nothingIsRecordedBeforeTheFirstPicture()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    auto* const microphone = new ToneMicrophone;
    QObject owner;
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(microphone), cameraOf(&camera)));
    QCOMPARE(camera.subscribers, 1);
    QVERIFY(microphone->hearsEveryFrame());
    QVERIFY(!recorder.hasStarted());
    microphone->say(500);
    QCOMPARE(recorder.elapsedMs(), 0);
    QVERIFY(recorder.picture().isNull());
    QSignalSpy started(&recorder, &AirCircleRecorder::started);
    camera.push(card(QSize(640, 480)));
    QVERIFY(recorder.hasStarted());
    QTRY_COMPARE(started.count(), 1);
    microphone->say(300);
    QCOMPARE(recorder.elapsedMs(), 300);
    recorder.cancel();
}

void TestAirCircleRecorder::theMicrophoneIsTheClockOfThePictures()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    auto* const microphone = new ToneMicrophone;
    QObject owner;
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(microphone), cameraOf(&camera)));
    // One picture and 2.5 s of sound in stereo, in pieces of 100 ms (three 30ths of a second and
    // more each): a picture for each 30th of a second, the one picture repeated; the sound kept as
    // one channel.
    camera.push(card(QSize(640, 480)));
    microphone->say(2500, 2, 100);
    QCOMPARE(recorder.elapsedMs(), 2500);
    AirCircleRecorder::Recorded recorded;
    finish(recorder, &recorded);
    QVERIFY(recorded.fine);
    QCOMPARE(recorded.sampleRate, rate);
    QCOMPARE(recorded.durationMs, 2500);
    QCOMPARE(static_cast<int>(recorded.samples.size()), 120000);
    QCOMPARE(static_cast<int>(recorded.video.samples.size()), 75);
    QCOMPARE(recorded.video.lengthMs(), 2500);
    QCOMPARE(camera.subscribers, 0);
    QVERIFY(!recorder.isRecording());
}

void TestAirCircleRecorder::theFileIsTheCentreSquareNotMirrored()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    auto* const microphone = new ToneMicrophone;
    QObject owner;
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(microphone), cameraOf(&camera)));
    // A camera of 1280 by 720: the centre square, scaled to 480.
    camera.push(card(QSize(1280, 720)));
    const QImage shown = recorder.picture();
    QCOMPARE(shown.size(), QSize(480, 480));
    // Not mirrored in the picture the recorder keeps: the blue half on the left, no red band.
    const QColor left = shown.pixelColor(40, 240);
    const QColor right = shown.pixelColor(440, 240);
    QVERIFY2(left.blue() > 150 && left.red() < 80, qPrintable(left.name()));
    QVERIFY2(right.red() > 200 && right.blue() < 140, qPrintable(right.name()));
    microphone->say(1500);
    AirCircleRecorder::Recorded recorded;
    finish(recorder, &recorded);
    QVERIFY(recorded.fine);

    // The file: written as the form writes it, read back by the app's own player.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(fileName(QByteArray("\x01\x02\x03\x04", 4)));
    QCOMPARE(AirCircleEncoder::write(recorded.video, recorded.samples, recorded.sampleRate, path),
             AirCircleEncoder::Outcome::Written);
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, QSize(480, 480));
    QCOMPARE(first.shape, QSize(480, 480));
    const QColor fileLeft = first.image.pixelColor(40, 240);
    const QColor fileRight = first.image.pixelColor(440, 240);
    QVERIFY2(fileLeft.blue() > 150 && fileLeft.red() < 80, qPrintable(fileLeft.name()));
    QVERIFY2(fileRight.red() > 200 && fileRight.blue() < 140, qPrintable(fileRight.name()));
    // Its tag: the length of the file, 480; within 100 ms of the time recorded.
    const qint64 length = Air::videoLengthMs(path);
    QVERIFY(qAbs(length - recorded.durationMs) < 100);
    const Tag tag = readTag(writeTag(length, sidePx, QByteArray(randomBytes, '\x33')));
    QVERIFY(tag.circle);
    QCOMPARE(tag.side, 480);
}

void TestAirCircleRecorder::aMinuteStopsTheRecordingAndClosesTheDevices()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    int restores = 0;
    auto* const microphone = new ToneMicrophone;
    QObject owner;
    QSignalSpy limit(&recorder, &AirCircleRecorder::limitReached);
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(microphone),
                           cameraOf(&camera, nullptr, &restores)));
    camera.push(card(QSize(640, 480)));
    microphone->say(maxMs + 2000);
    QCOMPARE(recorder.elapsedMs(), maxMs);
    QVERIFY(stopsAt(recorder.elapsedMs()));
    // The minute is said on the next tick: the camera and the microphone close then.
    QTRY_COMPARE(limit.count(), 1);
    QCOMPARE(camera.subscribers, 0);
    QCOMPARE(restores, 1);
    QVERIFY(recorder.isRecording());
    AirCircleRecorder::Recorded recorded;
    finish(recorder, &recorded);
    QVERIFY(recorded.fine);
    QCOMPARE(recorded.durationMs, maxMs);
    QCOMPARE(static_cast<int>(recorded.video.samples.size()), maxMs * fps / 1000);
}

void TestAirCircleRecorder::cancelClosesTheCameraAndTheMicrophoneAtOnce()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    QPointer<ToneMicrophone> microphone(new ToneMicrophone);
    QObject owner;
    QSignalSpy ended(&recorder, &AirCircleRecorder::ended);
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(microphone.data()),
                           cameraOf(&camera)));
    camera.push(card(QSize(640, 480)));
    microphone->say(800);
    recorder.cancel();
    QCOMPARE(camera.subscribers, 0);
    QVERIFY(microphone.isNull());
    QVERIFY(!recorder.isRecording());
    QCOMPARE(ended.count(), 1);
    QCOMPARE(recorder.elapsedMs(), 0);
    // Nothing is handed over after a cancel, and a picture coming late is not taken.
    QVERIFY(!recorder.finish([](AirCircleRecorder::Recorded) { QFAIL("handed over"); }));
    camera.push(card(QSize(640, 480)));
    QVERIFY(recorder.picture().isNull());
    // The owner gone, a recording goes by itself.
    auto* const gone = new QObject;
    QVERIFY(recorder.start(gone, std::unique_ptr<IAudioSource>(new ToneMicrophone),
                           cameraOf(&camera)));
    delete gone;
    QTRY_VERIFY(!recorder.isRecording());
    QCOMPARE(camera.subscribers, 0);
}

void TestAirCircleRecorder::aCameraThatGivesNoPictureFails()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    QObject owner;
    QSignalSpy failed(&recorder, &AirCircleRecorder::failed);
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(new ToneMicrophone),
                           cameraOf(&camera)));
    recorder.cameraFailed();
    QCOMPARE(failed.count(), 1);
    // Whose recording it was goes with it: the recording is over by then.
    QCOMPARE(failed.at(0).value(0).value<QObject*>(), &owner);
    QVERIFY(!recorder.isRecording());
    QCOMPARE(camera.subscribers, 0);
    // A camera that failed once a picture came changes nothing.
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(new ToneMicrophone),
                           cameraOf(&camera)));
    camera.push(card(QSize(640, 480)));
    recorder.cameraFailed();
    QCOMPARE(failed.count(), 1);
    QVERIFY(recorder.isRecording());
    recorder.cancel();
}

void TestAirCircleRecorder::switchCameraGoesOnRecording()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    int switches = 0;
    auto* const microphone = new ToneMicrophone;
    QObject owner;
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(microphone),
                           cameraOf(&camera, &switches)));
    camera.push(card(QSize(640, 480)));
    microphone->say(600);
    QVERIFY(recorder.canSwitchCamera());
    recorder.switchCamera();
    QCOMPARE(switches, 1);
    // No picture for a moment: the latest repeats, the time goes on.
    microphone->say(600);
    QVERIFY(recorder.isRecording());
    QCOMPARE(recorder.elapsedMs(), 1200);
    AirCircleRecorder::Recorded recorded;
    finish(recorder, &recorded);
    QCOMPARE(static_cast<int>(recorded.video.samples.size()), 36);
    // Without a second camera there is nothing to switch.
    QVERIFY(recorder.start(&owner, std::unique_ptr<IAudioSource>(new ToneMicrophone),
                           cameraOf(&camera)));
    QVERIFY(!recorder.canSwitchCamera());
    recorder.cancel();
}

void TestAirCircleRecorder::oneRecordingAtATime()
{
    AirCircleRecorder recorder;
    CardCamera camera;
    QObject first;
    QObject second;
    QVERIFY(recorder.start(&first, std::unique_ptr<IAudioSource>(new ToneMicrophone),
                           cameraOf(&camera)));
    QVERIFY(!recorder.start(&second, std::unique_ptr<IAudioSource>(new ToneMicrophone),
                            cameraOf(&camera)));
    QVERIFY(recorder.isRecordingFor(&first));
    QVERIFY(!recorder.isRecordingFor(&second));
    QCOMPARE(camera.opened, 1);
    recorder.cancel();
    // Nothing to record from: a camera without a source, a microphone that is not there.
    QVERIFY(!recorder.start(&first, std::unique_ptr<IAudioSource>(new ToneMicrophone),
                            AirCircleRecorder::Camera()));
    QVERIFY(!recorder.start(&first, nullptr, cameraOf(&camera)));
    QVERIFY(!recorder.start(&first));
}

QTEST_MAIN(TestAirCircleRecorder)
#include "aircirclerecorder_test.moc"
