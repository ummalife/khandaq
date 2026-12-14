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

#include "src/widget/air/aircallwindow.h"

#include "src/model/air/aircallontop.h"
#include "src/model/names/namerules.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/video/videoframe.h"
#include "src/video/videosource.h"
#include "src/widget/air/aircallparts.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

extern "C" {
#include <libavutil/frame.h>
#include <libavutil/imgutils.h>
}

#include <QAccessible>
#include <QApplication>
#include <QDir>
#include <QFile>
#include <QPainter>
#include <QScreen>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <cstring>
#include <memory>

using AirTokens::Color;
using Phase = AirCallBand::Phase;

namespace {
/** Their video in a test: the cards it is given, and a stop when told. */
class CardSource : public VideoSource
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
    void push(const QSize& size, const QColor& tone)
    {
        QImage card(size, QImage::Format_RGB888);
        card.fill(tone);
        QPainter painter(&card);
        painter.fillRect(0, 0, size.width() / 8, size.height(), QColor(0xff, 0xc8, 0x3c));
        painter.end();
        AVFrame* frame = av_frame_alloc();
        QVERIFY(frame != nullptr);
        frame->width = card.width();
        frame->height = card.height();
        frame->format = AV_PIX_FMT_RGB24;
        if (av_image_alloc(frame->data, frame->linesize, card.width(), card.height(),
                           AV_PIX_FMT_RGB24, VideoFrame::dataAlignment)
            < 0) {
            av_frame_free(&frame);
            QFAIL("No room for a frame");
        }
        for (int y = 0; y < card.height(); ++y) {
            std::memcpy(frame->data[0] + y * frame->linesize[0], card.constScanLine(y),
                        static_cast<size_t>(card.width()) * 3);
        }
        emit frameAvailable(std::make_shared<VideoFrame>(id, frame, true));
    }
    void stop()
    {
        emit sourceStopped();
    }

    int subscribers = 0;
};

class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/**
 * Khandaq's window of the test, the band of a call in it, and the small window that follows them;
 * whether Khandaq is the active program is the test's to say, and the places are kept here.
 */
struct Rig
{
    Rig()
        : band(&main)
        , onTop(main)
    {
        main.setObjectName(QStringLiteral("mainOfTheTest"));
        main.resize(400, 300);
        onTop.setActiveProbe([this] { return active; });
        onTop.setCanStayOnTop(true);
        AirCallOnTop::Store store;
        store.places = [this] { return places; };
        store.lastScreen = [this] { return last; };
        store.keep = [this](const QString& screen, const QPoint& at) {
            places.insert(screen, at);
            last = screen;
            ++keeps;
        };
        onTop.setStore(store);
        AirTile::Face face;
        face.title = QStringLiteral("Amina Rahman");
        face.tone = 3;
        band.setFace(face);
        onTop.setCall(&band);
        main.show();
    }

    /** Whether the small window shows once the rule was followed. */
    bool shown()
    {
        QCoreApplication::processEvents();
        onTop.follow();
        return onTop.shown();
    }

    AirCallWindow* small()
    {
        return onTop.smallWindow();
    }

    AirCallControl* control(const char* name)
    {
        return small() ? small()->findChild<AirCallControl*>(QLatin1String(name)) : nullptr;
    }

    /** A press and a release in the middle of its top edge, or a drag from there by by. */
    void press(const QPoint& by = QPoint(), bool drag = false)
    {
        AirCallWindow* const window = small();
        QVERIFY(window != nullptr);
        const QPoint from(window->width() / 2, 4);
        const QPoint global = window->mapToGlobal(from);
        const auto send = [window](QEvent::Type type, const QPoint& at, Qt::MouseButtons buttons) {
            const Qt::MouseButton button =
                type == QEvent::MouseMove ? Qt::NoButton : Qt::LeftButton;
            QMouseEvent event(type, window->mapFromGlobal(at), at, button, buttons, Qt::NoModifier);
            QApplication::sendEvent(window, &event);
        };
        send(QEvent::MouseButtonPress, global, Qt::LeftButton);
        if (drag) {
            send(QEvent::MouseMove, global + by / 2, Qt::LeftButton);
            send(QEvent::MouseMove, global + by, Qt::LeftButton);
        }
        send(QEvent::MouseButtonRelease, global + (drag ? by : QPoint()), Qt::NoButton);
    }

    QWidget main;
    AirCallBand band;
    AirCallOnTop onTop;
    bool active = true;
    AirCallOnTop::Places places;
    QString last;
    int keeps = 0;
};

QRect workArea()
{
    return QGuiApplication::primaryScreen()->availableGeometry();
}

QString screenKey()
{
    QScreen* const screen = QGuiApplication::primaryScreen();
    return Air::CallOnTop::screenKey(screen->name(), screen->geometry().size());
}
} // namespace

/** KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md): the small window of a call. */
class TestAirCallWindow : public QObject
{
    Q_OBJECT
public:
    explicit TestAirCallWindow(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void itShowsByTheRule();
    void itFollowsTheWindowAndTheCallByItself();
    void itsControlsAreTheCallsOwn();
    void whileOursRingsItSaysCalling();
    void aClickBringsTheWindowBack();
    void aDragMovesItAndItsPlaceIsKeptPerScreen();
    void theFirstPlaceIsTheTopEndCorner();
    void aPlaceTheSystemChangedAtTheShowingIsSetAgain();
    void theVideoOfAVideoCall();
    void itTakesTheirVideoOnlyWhileItShows();
    void itSaysWhoAndHowLong();
    void rightToLeftReadsFromTheOtherEdge();
    void aPressThatTakesKhandaqToTheFrontLeavesItThere();
    void itIsTheSameInLightAndDark();
    void itTakesNoFocusAndStaysOnTop();
    void screenshots();

private:
    void useTheme(bool dark);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
};

void TestAirCallWindow::initTestCase()
{
    qRegisterMetaType<AirCallBand*>("AirCallBand*");
    // A Settings reads and writes the settings file of this computer's Khandaq: made only when that
    // file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (!home.isEmpty() && folder.startsWith(home + QLatin1Char('/'))) {
        settings.reset(new Settings(messages));
    } else {
        qWarning() << "The settings would not stay in the test's home:" << folder;
    }
}

void TestAirCallWindow::cleanupTestCase()
{
    settings.reset();
}

void TestAirCallWindow::useTheme(bool dark)
{
    QVERIFY(settings != nullptr);
    settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
    AirStyle::instance().follow(*settings, style, nullptr);
    QCOMPARE(AirStyle::instance().isDark(), dark);
}

void TestAirCallWindow::itShowsByTheRule()
{
    Rig rig;
    QVERIFY(!rig.shown());
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    // Khandaq in front: none.
    QVERIFY(!rig.shown());
    // Another program in front.
    rig.active = false;
    QVERIFY(rig.shown());
    rig.active = true;
    QVERIFY(!rig.shown());
    // Minimised, even while another window of Khandaq is active.
    rig.main.showMinimized();
    QVERIFY(rig.shown());
    rig.main.showNormal();
    QVERIFY(!rig.shown());
    // Hidden in the tray.
    rig.main.hide();
    QVERIFY(rig.shown());
    // The lock up, the setting off, a system that cannot.
    rig.onTop.setLocked(true);
    QVERIFY(!rig.onTop.shown());
    rig.onTop.setLocked(false);
    QVERIFY(rig.shown());
    rig.onTop.setEnabled(false);
    QVERIFY(!rig.shown());
    rig.onTop.setEnabled(true);
    QVERIFY(rig.shown());
    rig.onTop.setCanStayOnTop(false);
    QVERIFY(!rig.shown());
    rig.onTop.setCanStayOnTop(true);
    QVERIFY(rig.shown());
    // Theirs ringing, waiting for them, no call: none; ours ringing: it.
    rig.band.setPhase(Phase::Incoming, QStringLiteral("Amina"));
    QVERIFY(!rig.shown());
    rig.band.setPhase(Phase::Waiting, QStringLiteral("Amina"));
    QVERIFY(!rig.shown());
    rig.band.setPhase(Phase::Outgoing, QStringLiteral("Amina"));
    QVERIFY(rig.shown());
    rig.band.setPhase(Phase::None);
    QVERIFY(!rig.shown());
    // No call to follow.
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    QVERIFY(rig.shown());
    rig.onTop.setCall(nullptr);
    QVERIFY(!rig.shown());
}

void TestAirCallWindow::itFollowsTheWindowAndTheCallByItself()
{
    // Without being asked: the window's states, the call's phase, a band that goes.
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    QTest::qWait(20);
    QVERIFY(!rig.onTop.shown());
    rig.main.showMinimized();
    QTRY_VERIFY(rig.onTop.shown());
    rig.main.showNormal();
    QTRY_VERIFY(!rig.onTop.shown());
    rig.main.hide();
    QTRY_VERIFY(rig.onTop.shown());
    rig.band.setPhase(Phase::None);
    QTRY_VERIFY(!rig.onTop.shown());
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    QTRY_VERIFY(rig.onTop.shown());
    // The lock hides it at once, before the lock covers the windows.
    rig.onTop.setLocked(true);
    QVERIFY(!rig.onTop.shown());
}

void TestAirCallWindow::itsControlsAreTheCallsOwn()
{
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.active = false;
    QVERIFY(rig.shown());
    AirCallControl* const microphone = rig.control("callWindowMicrophone");
    AirCallControl* const camera = rig.control("callWindowCamera");
    AirCallControl* const end = rig.control("callWindowEnd");
    QVERIFY(microphone && camera && end);
    // An audio call: the microphone and End.
    QVERIFY(microphone->isVisibleTo(rig.small()));
    QVERIFY(!camera->isVisibleTo(rig.small()));
    QVERIFY(end->isVisibleTo(rig.small()));
    QVERIFY(microphone->isSmall());
    QCOMPARE(microphone->size(), QSize(36, 36));

    QSignalSpy microphoneToggles(&rig.band, &AirCallBand::microphoneToggled);
    QSignalSpy cameraToggles(&rig.band, &AirCallBand::cameraToggled);
    QSignalSpy ends(&rig.band, &AirCallBand::endRequested);
    microphone->click();
    QCOMPARE(microphoneToggles.count(), 1);
    // The switch turns when the call says so.
    QVERIFY(!microphone->isEngaged());
    QCOMPARE(microphone->toolTip(), AirStrings::text(AirStrings::Text::CallMicMute));
    rig.band.setMuted(true, false);
    QVERIFY(microphone->isEngaged());
    QCOMPARE(microphone->toolTip(), AirStrings::text(AirStrings::Text::CallMicUnmute));
    QAccessibleInterface* const said = QAccessible::queryAccessibleInterface(microphone);
    QCOMPARE(said->text(QAccessible::Name), QStringLiteral("Microphone"));
    QVERIFY(!said->state().checked);

    // A video call: the camera too.
    rig.band.setVideo(true, false);
    QTRY_VERIFY(camera->isVisibleTo(rig.small()));
    QCOMPARE(camera->toolTip(), QStringLiteral("Turn the camera off"));
    QVERIFY(QAccessible::queryAccessibleInterface(camera)->state().checked);
    camera->click();
    QCOMPARE(cameraToggles.count(), 1);
    rig.band.setVideo(true, true);
    QVERIFY(camera->isEngaged());
    QCOMPARE(camera->toolTip(), QStringLiteral("Turn the camera on"));
    QVERIFY(!QAccessible::queryAccessibleInterface(camera)->state().checked);
    QCOMPARE(QAccessible::queryAccessibleInterface(camera)->text(QAccessible::Name),
             QStringLiteral("Camera"));

    end->click();
    QCOMPARE(ends.count(), 1);
    QCOMPARE(QAccessible::queryAccessibleInterface(end)->text(QAccessible::Name),
             QStringLiteral("End"));
    // None of them is pressed by the band unless the call is on.
    rig.band.setPhase(Phase::Incoming, QStringLiteral("Amina"));
    rig.band.toggleCamera();
    rig.band.toggleMicrophone();
    QCOMPARE(cameraToggles.count(), 1);
    QCOMPARE(microphoneToggles.count(), 1);
}

void TestAirCallWindow::whileOursRingsItSaysCalling()
{
    Rig rig;
    rig.band.setPhase(Phase::Outgoing, QStringLiteral("Amina"));
    rig.active = false;
    QVERIFY(rig.shown());
    QVERIFY(!rig.control("callWindowMicrophone")->isVisibleTo(rig.small()));
    QVERIFY(!rig.control("callWindowCamera")->isVisibleTo(rig.small()));
    QVERIFY(rig.control("callWindowEnd")->isVisibleTo(rig.small()));
    QCOMPARE(rig.small()->timeShown(), QStringLiteral("Calling"));
    QSignalSpy ends(&rig.band, &AirCallBand::endRequested);
    rig.control("callWindowEnd")->click();
    QCOMPARE(ends.count(), 1);
    // Answered: the time.
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.band.setSeconds(65);
    QCOMPARE(rig.small()->timeShown(), AirStrings::durationText(65));
}

void TestAirCallWindow::aClickBringsTheWindowBack()
{
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.main.showMinimized();
    QVERIFY(rig.shown());
    QSignalSpy opens(&rig.onTop, &AirCallOnTop::openRequested);
    rig.press();
    QCOMPARE(opens.count(), 1);
    QCOMPARE(opens.first().first().value<AirCallBand*>(), &rig.band);
    // A press on a control is not a click on the window.
    rig.control("callWindowMicrophone")->click();
    QCOMPARE(opens.count(), 1);
    // A drag is not either.
    rig.press(QPoint(-40, 30), true);
    QCOMPARE(opens.count(), 1);
    // Khandaq's window back in front: it goes.
    rig.main.showNormal();
    QVERIFY(!rig.shown());
}

void TestAirCallWindow::aDragMovesItAndItsPlaceIsKeptPerScreen()
{
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.active = false;
    QVERIFY(rig.shown());
    const QPoint first = rig.small()->pos();
    rig.press(QPoint(-200, 250), true);
    QCOMPARE(rig.small()->pos(), first + QPoint(-200, 250));
    QCOMPARE(rig.keeps, 1);
    QCOMPARE(rig.last, screenKey());
    const QRect area = workArea();
    QScreen* const screen = QGuiApplication::primaryScreen();
    QCOMPARE(rig.places.value(screenKey()), first + QPoint(-200, 250) - screen->geometry().topLeft());

    // Shown again: where it was let go.
    rig.active = true;
    QVERIFY(!rig.shown());
    rig.active = false;
    QVERIFY(rig.shown());
    QCOMPARE(rig.small()->pos(), first + QPoint(-200, 250));

    // Let go past the edge: moved whole into the work area, and kept so.
    rig.press(QPoint(2000, 2000), true);
    const QPoint inside(area.right() + 1 - rig.small()->width(), area.bottom() + 1 - rig.small()->height());
    QCOMPARE(rig.small()->pos(), inside);
    QCOMPARE(rig.places.value(screenKey()), inside - screen->geometry().topLeft());

    // A place of a screen that is not here is no place: the screen of the window.
    rig.places.clear();
    rig.places.insert(QStringLiteral("Gone 1920x1080"), QPoint(5, 5));
    rig.last = QStringLiteral("Gone 1920x1080");
    rig.active = true;
    QVERIFY(!rig.shown());
    rig.active = false;
    QVERIFY(rig.shown());
    QCOMPARE(rig.small()->pos(), Air::CallOnTop::firstPlace(area, rig.small()->size(), false));
}

void TestAirCallWindow::theFirstPlaceIsTheTopEndCorner()
{
    {
        Rig rig;
        rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
        rig.active = false;
        QVERIFY(rig.shown());
        const QRect area = workArea();
        QCOMPARE(rig.small()->size(), QSize(280, 64));
        QCOMPARE(rig.small()->pos(), QPoint(area.right() + 1 - 16 - 280, area.top() + 16));
    }
    {
        // In a language read from the right: the top left corner.
        QGuiApplication::setLayoutDirection(Qt::RightToLeft);
        Rig rig;
        rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
        rig.active = false;
        QVERIFY(rig.shown());
        QCOMPARE(rig.small()->pos(), workArea().topLeft() + QPoint(16, 16));
        QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    }
}

void TestAirCallWindow::aPlaceTheSystemChangedAtTheShowingIsSetAgain()
{
    // A window manager that puts the window in a corner of its own as it maps it (openbox did, in
    // the top left corner): the window goes back to its place.
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.active = false;
    QVERIFY(rig.shown());
    const QPoint place = rig.small()->pos();
    rig.small()->move(0, 0);
    QTRY_COMPARE(rig.small()->pos(), place);
}

void TestAirCallWindow::theVideoOfAVideoCall()
{
    CardSource theirs;
    Rig rig;
    rig.band.setVideo(true, false);
    rig.band.setRemoteVideo(&theirs);
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    QVERIFY(!rig.shown());
    // Their video is taken only while the window shows.
    QCOMPARE(theirs.subscribers, 0);
    rig.active = false;
    QVERIFY(rig.shown());
    QCOMPARE(theirs.subscribers, 1);
    // Before their first picture: 320 by 180, their tile.
    QCOMPARE(rig.small()->size(), QSize(320, 180));
    QVERIFY(!rig.small()->showsPicture());
    // A picture of a phone held upright: the window takes its shape.
    theirs.push(QSize(720, 1280), QColor(0x1f, 0x5c, 0x66));
    QTRY_VERIFY(rig.small()->showsPicture());
    QTRY_COMPARE(rig.small()->size(), QSize(180, 320));
    // Its controls stand in the middle of the bottom edge.
    const AirCallControl* const end = rig.control("callWindowEnd");
    QCOMPARE(end->geometry().bottom(), 320 - 12 - 1);
    // Their camera off: their tile, the window keeps its shape.
    theirs.stop();
    QTRY_VERIFY(!rig.small()->showsPicture());
    QCOMPARE(rig.small()->size(), QSize(180, 320));
    // Hidden: their video let go.
    rig.active = true;
    QVERIFY(!rig.shown());
    QCOMPARE(theirs.subscribers, 0);
    // The call ended: an audio call's size the next time.
    rig.band.setVideo(false, false);
    rig.band.setRemoteVideo(nullptr);
    rig.active = false;
    QVERIFY(rig.shown());
    QCOMPARE(rig.small()->size(), QSize(280, 64));
}

void TestAirCallWindow::itTakesTheirVideoOnlyWhileItShows()
{
    // The window alone, with a video call that is on: their video is subscribed while it shows.
    CardSource theirs;
    QWidget main;
    AirCallBand band(&main);
    band.setVideo(true, false);
    band.setRemoteVideo(&theirs);
    band.setPhase(Phase::Active, QStringLiteral("Amina"));
    AirCallWindow small;
    small.setCall(&band);
    QCOMPARE(theirs.subscribers, 0);
    small.show();
    QCOMPARE(theirs.subscribers, 1);
    small.hide();
    QCOMPARE(theirs.subscribers, 0);
    // A call that changes while it is hidden takes nothing either.
    band.setSeconds(3);
    QCOMPARE(theirs.subscribers, 0);
    small.show();
    QCOMPARE(theirs.subscribers, 1);
    small.setCall(nullptr);
    QCOMPARE(theirs.subscribers, 0);
}

void TestAirCallWindow::itSaysWhoAndHowLong()
{
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.band.setSeconds(7);
    rig.active = false;
    QVERIFY(rig.shown());
    const QString title = QStringLiteral("Call with %1").arg(Names::isolate(QStringLiteral("Amina Rahman")));
    QCOMPARE(rig.small()->windowTitle(), title);
    QCOMPARE(rig.small()->accessibleName(), title);
    QCOMPARE(rig.small()->accessibleDescription(), AirStrings::durationText(7));
    QCOMPARE(rig.small()->nameShown(), QStringLiteral("Amina Rahman"));
    rig.band.setSeconds(8);
    QCOMPARE(rig.small()->accessibleDescription(), AirStrings::durationText(8));
    // A new name of theirs.
    AirTile::Face face = rig.band.face();
    face.title = QStringLiteral("Amina R.");
    rig.band.setFace(face);
    QCOMPARE(rig.small()->nameShown(), QStringLiteral("Amina R."));
}

void TestAirCallWindow::rightToLeftReadsFromTheOtherEdge()
{
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.active = false;
    QVERIFY(rig.shown());
    const AirCallControl* const microphone = rig.control("callWindowMicrophone");
    const AirCallControl* const end = rig.control("callWindowEnd");
    // From the start edge: the microphone, then End, at the end edge of an audio call.
    QVERIFY(microphone->x() < end->x());
    QCOMPARE(end->geometry().right(), 280 - 12 - 1);
    rig.small()->setLayoutDirection(Qt::RightToLeft);
    QVERIFY(microphone->x() > end->x());
    QCOMPARE(end->x(), 12);
    // A video call: the row in the middle, End last from the start.
    rig.band.setVideo(true, false);
    QTRY_VERIFY(rig.control("callWindowCamera")->isVisibleTo(rig.small()));
    const AirCallControl* const camera = rig.control("callWindowCamera");
    QVERIFY(microphone->x() > camera->x());
    QVERIFY(camera->x() > end->x());

    // The name stands at the start edge: its white letters in the right half, then in the left.
    const auto nameSpan = [&rig]() {
        const QImage picture = rig.small()->grab().toImage();
        const qreal dpr = picture.devicePixelRatio();
        int first = picture.width();
        int last = -1;
        for (int y = qRound(14 * dpr); y < qRound(30 * dpr); ++y) {
            for (int x = 0; x < picture.width(); ++x) {
                if (qGray(picture.pixel(x, y)) > 200) {
                    first = qMin(first, x);
                    last = qMax(last, x);
                }
            }
        }
        return qMakePair(first / dpr, last / dpr);
    };
    // In a language read from the right the application reads so too, as Translator sets it.
    QGuiApplication::setLayoutDirection(Qt::RightToLeft);
    rig.small()->setLayoutDirection(Qt::RightToLeft);
    const QPair<qreal, qreal> rightToLeft = nameSpan();
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);
    QVERIFY2(rightToLeft.first > 160 && rightToLeft.second > 290,
             qPrintable(QStringLiteral("%1 to %2").arg(rightToLeft.first).arg(rightToLeft.second)));
    rig.small()->setLayoutDirection(Qt::LeftToRight);
    const QPair<qreal, qreal> leftToRight = nameSpan();
    QVERIFY2(leftToRight.first < 30 && leftToRight.second < 160,
             qPrintable(QStringLiteral("%1 to %2").arg(leftToRight.first).arg(leftToRight.second)));
}

void TestAirCallWindow::aPressThatTakesKhandaqToTheFrontLeavesItThere()
{
    // A system that makes the program of a pressed window the active one: Khandaq is not in front
    // for it until the person works in its window.
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.active = false;
    QVERIFY(rig.shown());
    QTest::mousePress(rig.control("callWindowMicrophone"), Qt::LeftButton);
    QTest::mouseRelease(rig.control("callWindowMicrophone"), Qt::LeftButton);
    rig.active = true;
    emit qApp->applicationStateChanged(Qt::ApplicationActive);
    QVERIFY(rig.shown());
    // A key in Khandaq's window: in front.
    QTest::keyClick(&rig.main, Qt::Key_A);
    QVERIFY(!rig.shown());

    // Let go and taken again: as any activation.
    rig.active = false;
    emit qApp->applicationStateChanged(Qt::ApplicationInactive);
    QVERIFY(rig.shown());
    QTest::mousePress(rig.control("callWindowEnd"), Qt::LeftButton);
    rig.active = true;
    emit qApp->applicationStateChanged(Qt::ApplicationActive);
    QVERIFY(rig.shown());
    rig.active = false;
    emit qApp->applicationStateChanged(Qt::ApplicationInactive);
    rig.active = true;
    emit qApp->applicationStateChanged(Qt::ApplicationActive);
    QVERIFY(!rig.shown());

    // Long after a press, an activation is the person's.
    rig.active = false;
    emit qApp->applicationStateChanged(Qt::ApplicationInactive);
    QVERIFY(rig.shown());
    QTest::mousePress(rig.control("callWindowMicrophone"), Qt::LeftButton);
    QTest::qWait(1100);
    rig.active = true;
    emit qApp->applicationStateChanged(Qt::ApplicationActive);
    QVERIFY(!rig.shown());
}

void TestAirCallWindow::itIsTheSameInLightAndDark()
{
    if (!settings) {
        QSKIP("No home of the test's own for the settings");
    }
    QImage pictures[2];
    for (const bool dark : {false, true}) {
        useTheme(dark);
        Rig rig;
        rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
        rig.band.setSeconds(42);
        rig.active = false;
        QVERIFY(rig.shown());
        pictures[dark ? 1 : 0] = rig.small()->grab().toImage();
        // The ground of the call screens, dark in both themes.
        const QImage& picture = pictures[dark ? 1 : 0];
        const qreal dpr = picture.devicePixelRatio();
        QCOMPARE(picture.pixelColor(qRound(60 * dpr), qRound(60 * dpr)).rgb(),
                 AirStyle::darkColor(Color::LockTop).rgb());
    }
    // All but the person's tile, which takes their tone of the theme as the list does.
    const int tileEnd = qRound(60 * pictures[0].devicePixelRatio());
    const QRect rest(tileEnd, 0, pictures[0].width() - tileEnd, pictures[0].height());
    QCOMPARE(pictures[0].copy(rest), pictures[1].copy(rest));
}

void TestAirCallWindow::itTakesNoFocusAndStaysOnTop()
{
    Rig rig;
    rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
    rig.active = false;
    QVERIFY(rig.shown());
    const Qt::WindowFlags flags = rig.small()->windowFlags();
    QVERIFY(flags.testFlag(Qt::WindowStaysOnTopHint));
    QVERIFY(flags.testFlag(Qt::FramelessWindowHint));
    QVERIFY(flags.testFlag(Qt::WindowDoesNotAcceptFocus));
    QCOMPARE(rig.small()->windowType(), Qt::Tool);
    QVERIFY(rig.small()->testAttribute(Qt::WA_ShowWithoutActivating));
    QVERIFY(rig.small()->testAttribute(Qt::WA_MacAlwaysShowToolWindow));
    // A window of its own, which a minimised Khandaq window does not take along.
    QVERIFY(rig.small()->parentWidget() == nullptr);
    QCOMPARE(rig.small()->focusPolicy(), Qt::NoFocus);
    for (const char* name : {"callWindowMicrophone", "callWindowCamera", "callWindowEnd"}) {
        QCOMPARE(rig.control(name)->focusPolicy(), Qt::NoFocus);
    }
}

void TestAirCallWindow::screenshots()
{
    // KHANDAQ_CALL_WINDOW_SHOTS names a folder: the small window in its states, to look at.
    const QString folder = qEnvironmentVariable("KHANDAQ_CALL_WINDOW_SHOTS");
    if (folder.isEmpty() || !settings) {
        QSKIP("KHANDAQ_CALL_WINDOW_SHOTS names no folder for the pictures");
    }
    QDir().mkpath(folder);
    const auto save = [&folder](QWidget* window, const QString& name) {
        QVERIFY(window->grab().save(QDir(folder).filePath(name + QStringLiteral(".png"))));
    };
    for (const bool dark : {false, true}) {
        useTheme(dark);
        const QString theme = dark ? QStringLiteral("dark") : QStringLiteral("light");
        for (const bool rightToLeft : {false, true}) {
            const QString direction = rightToLeft ? QStringLiteral("rtl") : QStringLiteral("ltr");
            {
                Rig rig;
                rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
                rig.band.setSeconds(754);
                rig.active = false;
                QVERIFY(rig.shown());
                rig.small()->setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
                save(rig.small(), QStringLiteral("%1-%2-audio").arg(theme, direction));
                rig.band.setMuted(true, false);
                save(rig.small(), QStringLiteral("%1-%2-audio-muted").arg(theme, direction));
                rig.band.setPhase(Phase::Outgoing, QStringLiteral("Amina"));
                save(rig.small(), QStringLiteral("%1-%2-calling").arg(theme, direction));
            }
            for (const QSize& picture : {QSize(1280, 720), QSize(720, 1280), QSize()}) {
                // Their video outlives the window that shows it, as a call's does.
                CardSource theirs;
                Rig rig;
                rig.band.setVideo(true, picture.isEmpty());
                rig.band.setRemoteVideo(&theirs);
                rig.band.setPhase(Phase::Active, QStringLiteral("Amina"));
                rig.band.setSeconds(65);
                rig.active = false;
                QVERIFY(rig.shown());
                rig.small()->setLayoutDirection(rightToLeft ? Qt::RightToLeft : Qt::LeftToRight);
                if (!picture.isEmpty()) {
                    theirs.push(picture, QColor(0x1f, 0x5c, 0x66));
                    QTRY_VERIFY(rig.small()->showsPicture());
                    QTRY_COMPARE(rig.small()->size(), Air::CallOnTop::videoSize(picture));
                }
                const QString shape = picture.isEmpty() ? QStringLiteral("no-picture-camera-off")
                                      : picture.width() > picture.height() ? QStringLiteral("landscape")
                                                                           : QStringLiteral("portrait");
                save(rig.small(), QStringLiteral("%1-%2-video-%3").arg(theme, direction, shape));
            }
        }
    }
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // A Settings reads and writes the settings of the home folder: the test gets a home of its own.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    AirStyle::installFonts();
    TestAirCallWindow test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "aircallwindow_test.moc"
