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

// KHANDAQ (MED-04, 10.12.2026): a video plays in the viewer of the app, as on the phones: at once,
// with Play and Pause, the bar of its place and the time, the volume and mute, the keys, and Open in
// another app. The video is the six seconds of generated colours and tones of the fixtures; nothing
// touches the sound of the computer (the output keeps what it is handed) or its player (the viewer
// hands its files to the test).

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideoplayback.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/air/airvoiceseek.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airvideocontrols.h"
#include "src/widget/air/airvideoplayer.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "test/widget/openfiles.h"

#include <QAccessible>
#include <QApplication>
#include <QColor>
#include <QDir>
#include <QFile>
#include <QImage>
#include <QMenu>
#include <QMouseEvent>
#include <QPointer>
#include <QPushButton>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QUrl>
#include <QtTest/QtTest>

#include <cmath>
#include <cstdint>
#include <memory>
#include <vector>

/** An output that plays nothing and keeps what it is handed, as it was handed. */
class KeptVideoSink : public QObject, public IAudioSink
{
    Q_OBJECT
public:
    KeptVideoSink()
    {
        ++alive;
    }
    ~KeptVideoSink() override
    {
        --alive;
    }

    void playAudioBuffer(const int16_t* data, int samples, unsigned channels, int rate) const override
    {
        if (data && samples > 0 && channels > 0) {
            heard.insert(heard.end(), data, data + samples * static_cast<int>(channels));
            heardChannels = static_cast<int>(channels);
            heardRate = rate;
        }
    }
    void playMono16Sound(const IAudioSink::Sound&, const QString&) override {}
    void startLoop() override {}
    void stopLoop() override {}
    operator bool() const override
    {
        return true;
    }

    SIGNAL_IMPL(KeptVideoSink, finishedPlaying, void)
    SIGNAL_IMPL(KeptVideoSink, invalidated, void)

    static int alive;
    static std::vector<int16_t> heard;
    static int heardChannels;
    static int heardRate;
};

int KeptVideoSink::alive = 0;
std::vector<int16_t> KeptVideoSink::heard;
int KeptVideoSink::heardChannels = 0;
int KeptVideoSink::heardRate = 0;

namespace {
class KeptVideoAudio : public IAudioControl
{
public:
    void setOutputVolume(qreal value) override
    {
        outputVolumeSet = value;
    }
    qreal maxOutputVolume() const override
    {
        return 1;
    }
    qreal minOutputVolume() const override
    {
        return 0;
    }
    qreal minInputGain() const override
    {
        return 0;
    }
    qreal maxInputGain() const override
    {
        return 0;
    }
    qreal inputGain() const override
    {
        return 0;
    }
    void setInputGain(qreal) override {}
    qreal minInputThreshold() const override
    {
        return 0;
    }
    qreal maxInputThreshold() const override
    {
        return 0;
    }
    qreal getInputThreshold() const override
    {
        return 0;
    }
    void setInputThreshold(qreal) override {}
    void reinitInput(const QString&) override {}
    bool reinitOutput(const QString&) override
    {
        return true;
    }
    bool isOutputReady() const override
    {
        return true;
    }
    QStringList outDeviceNames() override
    {
        return QStringList();
    }
    QStringList inDeviceNames() override
    {
        return QStringList();
    }
    std::unique_ptr<IAudioSink> makeSink() override
    {
        return std::unique_ptr<IAudioSink>(new KeptVideoSink);
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>(new KeptVideoSink);
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        return std::unique_ptr<IAudioSource>();
    }

    /** The output's own volume, which the viewer never sets: -1 while it is untouched. */
    qreal outputVolumeSet = -1;
};

/** The second of the fixture a picture shows, by its colour; -1 for none of them. */
int secondOf(const QImage& image)
{
    if (image.isNull()) {
        return -1;
    }
    const QColor seen = image.pixelColor(image.width() / 2, image.height() / 2);
    const QColor colours[] = {QColor(0x2E, 0x86, 0xAB), QColor(0xF6, 0xC8, 0x5F),
                              QColor(0xC0, 0x39, 0x2B), QColor(0x27, 0xAE, 0x60),
                              QColor(0xFF, 0xFF, 0xFF), QColor(0x00, 0x00, 0x00)};
    for (int second = 0; second < 6; ++second) {
        const QColor& colour = colours[second];
        if (qAbs(seen.red() - colour.red()) + qAbs(seen.green() - colour.green())
                + qAbs(seen.blue() - colour.blue())
            < 60) {
            return second;
        }
    }
    return -1;
}

/**
 * How strong the left channel handed from frame from on is: its root mean square. The tone of the
 * fixture, a sine at an eighth of full strength, has 2896 (4096 over the square root of 2); its
 * peaks are not a measure, as the AAC of 64 kbit/s overshoots them.
 */
int strengthFrom(size_t from)
{
    const std::vector<int16_t>& heard = KeptVideoSink::heard;
    const size_t channels = static_cast<size_t>(qMax(1, KeptVideoSink::heardChannels));
    double sum = 0;
    size_t count = 0;
    for (size_t i = from * channels; i < heard.size(); i += channels) {
        sum += static_cast<double>(heard[i]) * heard[i];
        ++count;
    }
    return count ? static_cast<int>(std::lround(std::sqrt(sum / count))) : 0;
}

AirVideoPlayer& player()
{
    return AirVideoPlayer::instance();
}

void sendMouse(QWidget* widget, QEvent::Type type, const QPoint& at)
{
    QMouseEvent event(type, at, widget->mapToGlobal(at), Qt::LeftButton,
                      type == QEvent::MouseButtonRelease ? Qt::NoButton : Qt::LeftButton,
                      Qt::NoModifier);
    QApplication::sendEvent(widget, &event);
}
} // namespace

class TestAirVideoViewer : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanup();

    void aVideoOpensPlayingWithItsControlsAndSound();
    void spaceAndAClickPauseAndPlay();
    void theArrowsMoveItFiveSecondsAsTheLanguageReads();
    void theBarTakenShowsWhereItIsAndLetGoPlaysOn();
    void aPausedVideoStaysPausedWhereTheBarIsLetGo();
    void theVolumeIsTheSamplesAndMuteStopsTheSound();
    void atItsEndItStandsAndPlaysAgainFromTheStart();
    void aVideoPagedToWaitsForPlay();
    void escClosesTheViewerAndStopsTheVideo();
    void aVideoClosedLetsGoOfItsFile();
    void openInAnotherAppHandsItToTheSystem();
    void aVideoTheBuildDoesNotReadGoesToTheSystem();
    void aScreenReaderHearsTheControls();
    void oneSoundAtATimeWithTheCircles();
    void theControlsRestWhileItPlaysUntouched();
    void theKeysGoToTheViewerNotToSave();
    void aVideoOpenedRightAfterAnotherHasItsSound();

private:
    /** A viewer of paths, on index; waits until it shows. */
    ImageViewerWidget* show(const QStringList& paths, int index = 0);
    /** Takes shots of the viewer into KHANDAQ_VIDEO_VIEWER_SHOTS when it is set. */
    void shoot(ImageViewerWidget* viewer, const QString& name);

    QTemporaryDir dir;
    QString clip;
    QString still;
    KeptVideoAudio audio;
    QList<QUrl> handed;
    QPointer<ImageViewerWidget> shown;
};

void TestAirVideoViewer::initTestCase()
{
    QVERIFY(dir.isValid());
    clip = dir.filePath(QStringLiteral("holiday clip.mp4"));
    QVERIFY(QFile::copy(QStringLiteral(":/videos/video-six-seconds.mp4"), clip));
    still = dir.filePath(QStringLiteral("dunes.png"));
    QImage picture(QSize(320, 180), QImage::Format_RGB32);
    picture.fill(QColor(0x20, 0x80, 0x40));
    QVERIFY(picture.save(still, "PNG"));
    ImageViewerWidget::setSystemOpener([this](const QUrl& url) {
        handed.append(url);
        return true;
    });
    player().setAudio(&audio);
}

void TestAirVideoViewer::init()
{
    if (!AirVideoFrame::canRead() || !AirVoiceDecoder::canDecode()) {
        QSKIP("This build's FFmpeg reads no video or no AAC");
    }
    handed.clear();
    KeptVideoSink::heard.clear();
    player().setMuted(false);
    player().setVolume(Air::VideoPlayback::fullVolume);
}

void TestAirVideoViewer::cleanup()
{
    if (shown) {
        delete shown;
    }
    player().close();
    QApplication::setLayoutDirection(Qt::LeftToRight);
}

ImageViewerWidget* TestAirVideoViewer::show(const QStringList& paths, int index)
{
    shown = new ImageViewerWidget(paths, index, QString());
    if (!QTest::qWaitForWindowExposed(shown)) {
        return nullptr;
    }
    return shown;
}

void TestAirVideoViewer::shoot(ImageViewerWidget* viewer, const QString& name)
{
    const QString shots = qEnvironmentVariable("KHANDAQ_VIDEO_VIEWER_SHOTS");
    if (shots.isEmpty() || !viewer) {
        return;
    }
    QDir().mkpath(shots);
    QTest::qWait(60);
    viewer->grab().save(QDir(shots).filePath(name + QStringLiteral(".png")));
}

/**
 * The viewer opened on a video plays it at once: its controls at the bottom say Pause and the
 * time, its pictures move on at their times, and its sound goes to the output, both channels, at
 * the rate of the file. The output's own volume (that of calls) is never set.
 */
void TestAirVideoViewer::aVideoOpensPlayingWithItsControlsAndSound()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    AirVideoControls* const controls = viewer->videoControls();
    QVERIFY(controls);
    QTRY_VERIFY(player().isReady());
    QCOMPARE(player().path(), clip);
    QVERIFY(player().isPlaying());
    QVERIFY(player().hasSound());
    QTRY_VERIFY(controls->isVisible());
    QCOMPARE(controls->playButton()->text(), AirStrings::text(AirStrings::Text::VideoPause));
    QCOMPARE(controls->placeBar()->maximum(), player().lengthMs());
    QVERIFY2(qAbs(player().lengthMs() - 6000) <= 50, qPrintable(QString::number(player().lengthMs())));
    QVERIFY(controls->timeText().endsWith(QStringLiteral(" / ") + AirStrings::durationText(6)));
    QTRY_VERIFY_WITH_TIMEOUT(player().positionMs() >= 1300, 5000);
    QTRY_COMPARE(secondOf(viewer->videoPicture()), static_cast<int>(player().positionMs() / 1000));
    QVERIFY(controls->timeText().startsWith(AirStrings::durationText(player().positionMs() / 1000)));
    shoot(viewer, QStringLiteral("1-playing"));
    QVERIFY(KeptVideoSink::alive == 1);
    QCOMPARE(KeptVideoSink::heardChannels, 2);
    QCOMPARE(KeptVideoSink::heardRate, 44100);
    // The tone of the file at its strength: a sine of an eighth of the whole.
    QVERIFY2(qAbs(strengthFrom(0) - 2896) <= 290, qPrintable(QString::number(strengthFrom(0))));
    QVERIFY(handed.isEmpty());
    QCOMPARE(audio.outputVolumeSet, -1.0);
    // The sound is never far ahead of the picture: a second at most, in whole halves of one.
    const qint64 handedMs =
        static_cast<qint64>(KeptVideoSink::heard.size() / 2) * 1000 / KeptVideoSink::heardRate;
    QVERIFY2(handedMs <= player().positionMs() + 1600,
             qPrintable(QStringLiteral("%1 handed at %2").arg(handedMs).arg(player().positionMs())));
}

/** Space pauses it where it is and plays it on from there; so does a click on the picture. */
void TestAirVideoViewer::spaceAndAClickPauseAndPlay()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY_WITH_TIMEOUT(player().positionMs() >= 600, 5000);
    QTest::keyClick(viewer, Qt::Key_Space);
    QVERIFY(!player().isPlaying());
    QCOMPARE(KeptVideoSink::alive, 0);
    const qint64 at = player().positionMs();
    QCOMPARE(viewer->videoControls()->playButton()->text(),
             AirStrings::text(AirStrings::Text::VideoPlay));
    QTest::qWait(400);
    QCOMPARE(player().positionMs(), at);
    shoot(viewer, QStringLiteral("2-paused"));
    QTest::keyClick(viewer, Qt::Key_Space);
    QVERIFY(player().isPlaying());
    QTRY_VERIFY(player().positionMs() > at + 200);
    // A click on the picture: the middle of the screen.
    QTest::qWait(QApplication::doubleClickInterval());
    const QPoint middle = viewer->rect().center();
    QTest::mouseClick(viewer, Qt::LeftButton, Qt::NoModifier, middle);
    QVERIFY(!player().isPlaying());
    QVERIFY(viewer->isVisible());
    QTest::mouseClick(viewer, Qt::LeftButton, Qt::NoModifier, middle);
    QVERIFY(player().isPlaying());
}

/**
 * Right moves it 5 s on and Left 5 s back, never past either end; in Arabic, where its bar runs
 * from the right, Left moves it on. Paused, it stays paused at the new place, its picture there.
 */
void TestAirVideoViewer::theArrowsMoveItFiveSecondsAsTheLanguageReads()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isReady());
    QTest::keyClick(viewer, Qt::Key_Space);
    QVERIFY(!player().isPlaying());
    const qint64 from = player().positionMs();
    QTest::keyClick(viewer, Qt::Key_Right);
    QCOMPARE(player().positionMs(), qMin(from + 5000, player().lengthMs()));
    QVERIFY(!player().isPlaying());
    QTRY_COMPARE(secondOf(viewer->videoPicture()), static_cast<int>(player().positionMs() / 1000));
    QTest::keyClick(viewer, Qt::Key_Left);
    QCOMPARE(player().positionMs(), qMax<qint64>(0, qMin(from + 5000, player().lengthMs()) - 5000));
    QTest::keyClick(viewer, Qt::Key_Left);
    QCOMPARE(player().positionMs(), qint64{0});
    QTRY_COMPARE(secondOf(viewer->videoPicture()), 0);

    viewer->setLayoutDirection(Qt::RightToLeft);
    QTest::keyClick(viewer, Qt::Key_Left);
    QCOMPARE(player().positionMs(), qint64{5000});
    QTRY_COMPARE(secondOf(viewer->videoPicture()), 5);
    shoot(viewer, QStringLiteral("3-right-to-left"));
    QTest::keyClick(viewer, Qt::Key_Right);
    QCOMPARE(player().positionMs(), qint64{0});
    QVERIFY(!player().isPlaying());
}

/**
 * The bar taken: the sound stops and the picture follows the knob (the key picture before it, at
 * once); let go, it is at the place exactly and plays on, as it played when the bar was taken.
 */
void TestAirVideoViewer::theBarTakenShowsWhereItIsAndLetGoPlaysOn()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isReady());
    QTRY_VERIFY(viewer->videoControls()->isVisible());
    AirVideoSlider* const bar = viewer->videoControls()->placeBar();
    QTRY_VERIFY(bar->width() > 100);
    // It plays with its sound before the bar is taken.
    QTRY_COMPARE(KeptVideoSink::alive, 1);
    QTRY_VERIFY(player().positionMs() > 200);
    const auto pointAt = [bar](double share) {
        const qreal x = Air::VoiceSeek::knobX(share, bar->width(), Air::VoiceSeek::heldKnobPx / 2.0,
                                              bar->layoutDirection() == Qt::RightToLeft);
        return QPoint(qRound(x), bar->height() / 2);
    };
    sendMouse(bar, QEvent::MouseButtonPress, pointAt(0.25));
    QVERIFY(player().isHeld());
    QVERIFY(player().isPlaying());
    QCOMPARE(KeptVideoSink::alive, 0);
    sendMouse(bar, QEvent::MouseMove, pointAt(0.75));
    // 4.5 s: the key picture of the third second shows while the bar is held.
    QTRY_COMPARE(secondOf(viewer->videoPicture()), 3);
    const qint64 held = player().positionMs();
    QVERIFY2(qAbs(held - 4500) <= 60, qPrintable(QString::number(held)));
    QTest::qWait(300);
    QCOMPARE(player().positionMs(), held);
    shoot(viewer, QStringLiteral("4-bar-held"));
    sendMouse(bar, QEvent::MouseButtonRelease, pointAt(0.75));
    QVERIFY(!player().isHeld());
    QVERIFY(player().isPlaying());
    QTRY_COMPARE(secondOf(viewer->videoPicture()), 4);
    QTRY_VERIFY(player().positionMs() > held + 100);
    QTRY_COMPARE(KeptVideoSink::alive, 1);
}

/** A paused video stays paused where the bar is let go, its picture there. */
void TestAirVideoViewer::aPausedVideoStaysPausedWhereTheBarIsLetGo()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isReady());
    player().pause();
    QTRY_VERIFY(viewer->videoControls()->isVisible());
    AirVideoSlider* const bar = viewer->videoControls()->placeBar();
    QTRY_VERIFY(bar->width() > 100);
    const QPoint middle(bar->width() / 2, bar->height() / 2);
    sendMouse(bar, QEvent::MouseButtonPress, middle);
    sendMouse(bar, QEvent::MouseButtonRelease, middle);
    QVERIFY(!player().isPlaying());
    const qint64 at = player().positionMs();
    QVERIFY2(qAbs(at - 3000) <= 60, qPrintable(QString::number(at)));
    // The picture of the place: the first at it or after, half the time of a picture early counting.
    const qint64 picture = (qMax<qint64>(0, at - 50) + 99) / 100 * 100;
    QTRY_COMPARE(secondOf(viewer->videoPicture()), static_cast<int>(picture / 1000));
    QTest::qWait(300);
    QVERIFY(!player().isPlaying());
    QCOMPARE(KeptVideoSink::alive, 0);
}

/**
 * Down lowers the volume by a tenth, and the samples handed are the file's times the square of it;
 * M mutes: no sound goes out and the pictures go on; M again brings the sound back at its volume.
 */
void TestAirVideoViewer::theVolumeIsTheSamplesAndMuteStopsTheSound()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isReady());
    QTRY_VERIFY(!KeptVideoSink::heard.empty());
    for (int i = 0; i < 5; ++i) {
        QTest::keyClick(viewer, Qt::Key_Down);
    }
    QCOMPARE(player().volume(), 50);
    QCOMPARE(viewer->videoControls()->volumeBar()->value(), qint64{50});
    // The volume of the output (of calls too) is never touched.
    QCOMPARE(audio.outputVolumeSet, -1.0);
    // The sound from the new volume on: a quarter of the tone's strength.
    const size_t from = KeptVideoSink::heard.size() / 2;
    QTRY_VERIFY(KeptVideoSink::heard.size() / 2 > from + 22050);
    QVERIFY2(qAbs(strengthFrom(from) - 724) <= 72, qPrintable(QString::number(strengthFrom(from))));

    QTest::keyClick(viewer, Qt::Key_M);
    QVERIFY(player().isMuted());
    QCOMPARE(KeptVideoSink::alive, 0);
    QCOMPARE(viewer->videoControls()->soundButton()->text(),
             AirStrings::text(AirStrings::Text::VideoUnmute));
    shoot(viewer, QStringLiteral("5-muted"));
    const size_t silent = KeptVideoSink::heard.size();
    const qint64 at = player().positionMs();
    QTRY_VERIFY(player().positionMs() > at + 300);
    QCOMPARE(KeptVideoSink::heard.size(), silent);
    // The volume stays where it was: Unmute goes back to it.
    QCOMPARE(viewer->videoControls()->volumeBar()->value(), qint64{50});
    QTest::keyClick(viewer, Qt::Key_M);
    QVERIFY(!player().isMuted());
    QTRY_COMPARE(KeptVideoSink::alive, 1);
    QTRY_VERIFY(KeptVideoSink::heard.size() > silent);
    QCOMPARE(player().volume(), 50);
    QTest::keyClick(viewer, Qt::Key_Up);
    QCOMPARE(player().volume(), 60);
}

/**
 * At its end it stands there, paused, the time saying its length; Play then goes from the start,
 * as on the phones.
 */
void TestAirVideoViewer::atItsEndItStandsAndPlaysAgainFromTheStart()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isReady());
    QSignalSpy ended(&player(), &AirVideoPlayer::ended);
    player().seek(5400);
    QTRY_VERIFY_WITH_TIMEOUT(ended.count() == 1, 5000);
    QVERIFY(!player().isPlaying());
    QCOMPARE(player().positionMs(), player().lengthMs());
    QCOMPARE(secondOf(viewer->videoPicture()), 5);
    QVERIFY(viewer->videoControls()->isVisible());
    QCOMPARE(viewer->videoControls()->timeText(),
             QStringLiteral("%1 / %1").arg(AirStrings::durationText(6)));
    shoot(viewer, QStringLiteral("6-ended"));
    QTest::keyClick(viewer, Qt::Key_Space);
    QVERIFY(player().isPlaying());
    QVERIFY(player().positionMs() < 1000);
    QTRY_COMPARE(secondOf(viewer->videoPicture()), 0);
    QTRY_VERIFY(player().positionMs() > 100);
}

/**
 * In an album, a video paged to stands as its first picture with the mark of a video, as a photo
 * does, and the arrows page past it; Space starts it, and then its controls show.
 */
void TestAirVideoViewer::aVideoPagedToWaitsForPlay()
{
    ImageViewerWidget* const viewer = show({still, clip});
    QVERIFY(viewer);
    QVERIFY(player().path().isEmpty());
    QTest::keyClick(viewer, Qt::Key_Right);
    QCOMPARE(viewer->shownPath(), clip);
    QTRY_VERIFY(player().isReady());
    QVERIFY(!player().isPlaying());
    QWidget* const marks = viewer->findChild<QWidget*>(QStringLiteral("videoMarks"));
    QVERIFY(marks);
    QTRY_VERIFY(marks->isVisible());
    QVERIFY(!viewer->videoControls()->isVisible());
    QVERIFY(viewer->videoPicture().isNull());
    QTest::keyClick(viewer, Qt::Key_Left);
    QCOMPARE(viewer->shownPath(), still);
    QVERIFY(player().path().isEmpty());
    QTest::keyClick(viewer, Qt::Key_PageDown);
    QCOMPARE(viewer->shownPath(), clip);
    QTRY_VERIFY(player().isReady());
    QTest::keyClick(viewer, Qt::Key_Space);
    QVERIFY(player().isPlaying());
    QVERIFY(!marks->isVisible());
    QTRY_VERIFY(viewer->videoControls()->isVisible());
    QTRY_VERIFY(!viewer->videoPicture().isNull());
    // Started, the arrows move it, and Page Up pages.
    QTest::keyClick(viewer, Qt::Key_Right);
    QCOMPARE(viewer->shownPath(), clip);
    QVERIFY(player().positionMs() >= 5000);
    QTest::keyClick(viewer, Qt::Key_PageUp);
    QCOMPARE(viewer->shownPath(), still);
    QVERIFY(player().path().isEmpty());
}

/** Esc closes the viewer, and the video stops with it. */
void TestAirVideoViewer::escClosesTheViewerAndStopsTheVideo()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isPlaying() && player().isReady());
    QTest::keyClick(viewer, Qt::Key_Escape);
    QTRY_VERIFY(!shown);
    QVERIFY(player().path().isEmpty());
    QCOMPARE(KeptVideoSink::alive, 0);
    // As it closes, not when it is deleted later: the sound stops with the window.
    ImageViewerWidget* const again = show({clip});
    QVERIFY(again);
    QTRY_VERIFY(player().isPlaying() && player().isReady());
    QTRY_COMPARE(KeptVideoSink::alive, 1);
    again->close();
    QVERIFY(shown);
    QVERIFY(player().path().isEmpty());
    QCOMPARE(KeptVideoSink::alive, 0);
}

/**
 * KHANDAQ (13.12.2026): a video closed lets go of its file, at once or as the read under way ends,
 * also when it closes right after it opened. The result of the last read kept the file's reader
 * and sound, and with them the file, open after the viewer closed: Windows removes no file that is
 * open.
 */
void TestAirVideoViewer::aVideoClosedLetsGoOfItsFile()
{
    // KHANDAQ (13.12.2026): a read under way of a video closed ends by itself, which may take
    // seconds where the machine is emulated (the Linux image on an ARM Mac).
    constexpr int letGoMs = 20000;
    const QString copy = dir.filePath(QStringLiteral("market clip.mp4"));
    QFile::remove(copy);
    QVERIFY(QFile::copy(clip, copy));
    QVERIFY(QFile::setPermissions(copy, QFile::ReadOwner | QFile::WriteOwner));
    player().open(copy, QSize(640, 360), true);
    QTRY_VERIFY(player().isPlaying() && player().isReady());
    // While it plays its file is open, which the check sees.
    QVERIFY(openHere(copy));
    player().close();
    QTRY_VERIFY_WITH_TIMEOUT(!openHere(copy), letGoMs);
    // Closed while it stands paused, its pictures read ahead and no read under way to end.
    player().open(copy, QSize(640, 360), false);
    QTRY_VERIFY(player().isReady());
    QTest::qWait(300);
    QVERIFY(!player().isPlaying());
    QVERIFY(openHere(copy));
    player().close();
    QTRY_VERIFY_WITH_TIMEOUT(!openHere(copy), letGoMs);
    // Closed soon after it opened, while it is read. The read is seen to hold the file first: right
    // after the open it may not have opened it yet, and "let go" was seen before it held it (the
    // Linux image under load).
    for (int round = 0; round < 5; ++round) {
        const QString said = QStringLiteral("round %1").arg(round);
        player().open(copy, QSize(640, 360), true);
        QTRY_VERIFY2_WITH_TIMEOUT(openHere(copy), qPrintable(said), letGoMs);
        player().close();
        QTRY_VERIFY2_WITH_TIMEOUT(!openHere(copy), qPrintable(said), letGoMs);
    }
    QVERIFY(QFile::remove(copy));
}

/**
 * More offers Open in another app, which hands the video to the system's player and closes the
 * viewer; a right click on the video offers the same.
 */
void TestAirVideoViewer::openInAnotherAppHandsItToTheSystem()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(viewer->videoControls()->isVisible());
    viewer->videoControls()->moreButton()->click();
    QMenu* menu = nullptr;
    QTRY_VERIFY((menu = viewer->findChild<QMenu*>(QStringLiteral("videoMenu"))) != nullptr);
    QTRY_VERIFY(menu->isVisible());
    const QList<QAction*> actions = menu->actions();
    QCOMPARE(actions.size(), 1);
    QCOMPARE(actions.first()->text(), AirStrings::text(AirStrings::Text::VideoOpenElsewhere));
    shoot(viewer, QStringLiteral("7-more"));
    actions.first()->trigger();
    QCOMPARE(handed, QList<QUrl>{QUrl::fromLocalFile(clip)});
    QTRY_VERIFY(!shown);
    QVERIFY(player().path().isEmpty());

    ImageViewerWidget* const again = show({clip});
    QVERIFY(again);
    QContextMenuEvent right(QContextMenuEvent::Mouse, again->rect().center(),
                            again->mapToGlobal(again->rect().center()));
    QApplication::sendEvent(again, &right);
    QTRY_VERIFY(again->findChild<QMenu*>(QStringLiteral("videoMenu")) != nullptr);
}

/** A file this build reads no picture of is no video it plays: a click hands it to the system. */
void TestAirVideoViewer::aVideoTheBuildDoesNotReadGoesToTheSystem()
{
    const QString words = dir.filePath(QStringLiteral("notes.mp4"));
    QFile file(words);
    QVERIFY(file.open(QIODevice::WriteOnly));
    file.write("Not a video at all\n");
    file.close();
    QVERIFY(!ImageViewerWidget::playsHere(words));
    QVERIFY(ImageViewerWidget::playsHere(clip));
    ImageViewerWidget* const viewer = show({words});
    QVERIFY(viewer);
    QVERIFY(player().path().isEmpty());
    QVERIFY(!viewer->videoControls()->isVisible());
    QTest::qWait(QApplication::doubleClickInterval());
    QTest::mouseClick(viewer, Qt::LeftButton, Qt::NoModifier, viewer->rect().center());
    QCOMPARE(handed, QList<QUrl>{QUrl::fromLocalFile(words)});
}

/** A screen reader hears the buttons by their names and the bar as a slider of the time. */
void TestAirVideoViewer::aScreenReaderHearsTheControls()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isReady());
    QTest::keyClick(viewer, Qt::Key_Space);
    player().seek(5000);
    AirVideoControls* const controls = viewer->videoControls();
    QTRY_COMPARE(controls->placeBar()->value(), qint64{5000});
    QAccessibleInterface* const bar = QAccessible::queryAccessibleInterface(controls->placeBar());
    QVERIFY(bar);
    QCOMPARE(bar->role(), QAccessible::Slider);
    QCOMPARE(bar->text(QAccessible::Name), AirStrings::text(AirStrings::Text::VideoPosition));
    QCOMPARE(bar->text(QAccessible::Value),
             AirStrings::text(AirStrings::Text::VoicePositionOfLength)
                 .arg(AirStrings::durationText(5), AirStrings::durationText(6)));
    QAccessibleValueInterface* const value = bar->valueInterface();
    QVERIFY(value);
    QCOMPARE(value->currentValue().toLongLong(), 5LL);
    value->setCurrentValue(2);
    QCOMPARE(player().positionMs(), qint64{2000});
    const QList<QAbstractButton*> buttons{controls->playButton(), controls->soundButton(),
                                          controls->moreButton()};
    const QStringList names{AirStrings::text(AirStrings::Text::VideoPlay),
                            AirStrings::text(AirStrings::Text::VideoMute),
                            AirStrings::text(AirStrings::Text::VideoMore)};
    for (int i = 0; i < buttons.size(); ++i) {
        QAccessibleInterface* const button = QAccessible::queryAccessibleInterface(buttons.at(i));
        QVERIFY(button);
        QCOMPARE(button->text(QAccessible::Name), names.at(i));
    }
    QAccessibleInterface* const volume = QAccessible::queryAccessibleInterface(controls->volumeBar());
    QCOMPARE(volume->text(QAccessible::Name), AirStrings::text(AirStrings::Text::VideoVolume));
    QCOMPARE(volume->text(QAccessible::Value), QStringLiteral("100%"));
}

/**
 * One sound at a time: a circle that starts with sound pauses the video (a voice note does the same
 * by the same rule), and the video that plays on stops the circle and the voice notes, which ends a
 * chain of them (task 29).
 */
void TestAirVideoViewer::oneSoundAtATimeWithTheCircles()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    QTRY_VERIFY(player().isReady());
    QVERIFY(player().isPlaying());
    // With its sound: the piece read before it plays is in hand when it plays again.
    QTRY_COMPARE(KeptVideoSink::alive, 1);
    const QString circle = dir.filePath(QStringLiteral("circle_3a0c0002.mp4"));
    QVERIFY(QFile::exists(circle)
            || QFile::copy(QStringLiteral(":/videos/circle-two-seconds.mp4"), circle));
    AirCirclePlayer& circles = AirCirclePlayer::instance();
    // A tap on the circle: it plays from the start with sound.
    circles.toggle(circle, QByteArray(), false);
    QCOMPARE(circles.mode(circle), AirCirclePlayer::Mode::Sound);
    QVERIFY(!player().isPlaying());
    // KHANDAQ (task 29): the stop a video with sound asks of the voice notes is what cuts a chain of
    // voice notes and circles in the conversation (ChatWidget::cutChain), so none starts after it.
    QSignalSpy voicesStopped(&AirVoicePlayer::instance(), &AirVoicePlayer::stopped);
    QTest::keyClick(viewer, Qt::Key_Space);
    QVERIFY(player().isPlaying());
    QTRY_VERIFY_WITH_TIMEOUT(voicesStopped.count() >= 1, 1000);
    // At once, with the video's sound: the circle would end by itself only after its 2 s.
    QTRY_COMPARE_WITH_TIMEOUT(circles.mode(circle), AirCirclePlayer::Mode::Rest, 1000);
    QCOMPARE(KeptVideoSink::alive, 1);
    circles.stopAll();
}

/**
 * The controls rest after 3 s of a video that plays untouched, and the pointer brings them back;
 * paused, they stay.
 */
void TestAirVideoViewer::theControlsRestWhileItPlaysUntouched()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    AirVideoControls* const controls = viewer->videoControls();
    QTRY_VERIFY(controls->isVisible());
    QTRY_VERIFY(player().isReady() && player().isPlaying());
    // Past the rest of the controls; the video plays its six seconds meanwhile.
    QTRY_VERIFY_WITH_TIMEOUT(!controls->isVisible(), Air::VideoPlayback::controlsRestMs + 1500);
    QVERIFY(player().isPlaying());
    shoot(viewer, QStringLiteral("8-controls-rested"));
    QTest::mouseMove(viewer, viewer->rect().center() + QPoint(10, 10));
    QTRY_VERIFY(controls->isVisible());
    QTest::keyClick(viewer, Qt::Key_Space);
    QVERIFY(!player().isPlaying());
    QTest::qWait(Air::VideoPlayback::controlsRestMs + 500);
    QVERIFY(controls->isVisible());
}

/**
 * The keyboard is the viewer's: Space typed where the focus is plays and pauses the video. Save
 * held the focus and took Space, which opened its file dialog; Tab still reaches it.
 */
void TestAirVideoViewer::theKeysGoToTheViewerNotToSave()
{
    ImageViewerWidget* const viewer = show({clip});
    QVERIFY(viewer);
    viewer->activateWindow();
    QTRY_VERIFY(viewer->isActiveWindow());
    QTRY_VERIFY(player().isReady() && player().isPlaying());
    QPushButton* save = nullptr;
    for (QPushButton* const button : viewer->findChildren<QPushButton*>()) {
        if (button->accessibleName() == AirStrings::text(AirStrings::Text::AlbumSaveItem)) {
            save = button;
        }
    }
    QVERIFY(save);
    QWidget* const focus = QApplication::focusWidget();
    QVERIFY2(focus != save, "Save holds the focus");
    QVERIFY(focus == viewer);
    QCOMPARE(save->focusPolicy(), Qt::TabFocus);
    QTest::keyClick(focus, Qt::Key_Space);
    QVERIFY(!player().isPlaying());
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Space);
    QVERIFY(player().isPlaying());
}

/**
 * A video opened while the sound of the one before is still read has its own sound: the read of
 * the closed one ended, and the new one read its piece then. It stayed silent.
 */
void TestAirVideoViewer::aVideoOpenedRightAfterAnotherHasItsSound()
{
    for (int round = 0; round < 6; ++round) {
        ImageViewerWidget* const first = show({clip});
        QVERIFY(first);
        QTRY_VERIFY(player().isReady());
        // Closed at once: the first piece of its sound is being read now, or about to be.
        delete shown;
        QVERIFY(player().path().isEmpty());
        ImageViewerWidget* const next = show({clip});
        QVERIFY(next);
        QTRY_VERIFY(player().isReady() && player().isPlaying());
        QTRY_COMPARE(KeptVideoSink::alive, 1);
        delete shown;
    }
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirVideoViewer test;
    return QTest::qExec(&test, argc, argv);
}

#include "airvideoviewer_test.moc"
