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

#include "src/model/air/aircallontop.h"

#include <QtTest/QtTest>

using Air::CallOnTop::Call;
using Air::CallOnTop::Scene;

Q_DECLARE_METATYPE(Call)

/**
 * KHANDAQ (CALL-04, 13.12.2026): the rule of docs/CALL-ON-TOP.md section 2, its 14 cases as the
 * contract's table has them, and the size and the place of section 1.
 */
class TestAirCallOnTop : public QObject
{
    Q_OBJECT
private slots:
    void theCasesOfTheContract_data();
    void theCasesOfTheContract();
    void eachClauseHidesIt();
    void waylandCannotStayOnTop();
    void theAudioWindow();
    void theVideoWindowTakesTheShapeOfTheirPicture_data();
    void theVideoWindowTakesTheShapeOfTheirPicture();
    void theFirstPlaceIsTheTopEndCorner();
    void aPlaceIsKeptInsideTheWorkArea();
    void aScreenIsKeptByItsNameAndSize();
};

namespace {
/** Khandaq's window as a row of the contract's table says it: its state and whether Khandaq is active. */
enum class Window
{
    Shown,
    Minimised,
    Hidden,
};

Scene sceneOf(Call call, Window window, bool active, bool locked, bool enabled, bool canStay)
{
    Scene scene;
    scene.call = call;
    scene.windowShown = window == Window::Shown;
    scene.active = active;
    scene.locked = locked;
    scene.enabled = enabled;
    scene.canStayOnTop = canStay;
    return scene;
}
} // namespace

Q_DECLARE_METATYPE(Window)

void TestAirCallOnTop::theCasesOfTheContract_data()
{
    QTest::addColumn<Call>("call");
    QTest::addColumn<Window>("window");
    QTest::addColumn<bool>("active");
    QTest::addColumn<bool>("locked");
    QTest::addColumn<bool>("enabled");
    QTest::addColumn<bool>("canStay");
    QTest::addColumn<bool>("shows");
    // The rows of the table of section 2, in its order; case 13 is a call that ends (two rows).
    QTest::newRow("1 no call") << Call::None << Window::Minimised << false << false << true << true << false;
    QTest::newRow("2 in front") << Call::On << Window::Shown << true << false << true << true << false;
    QTest::newRow("3 minimised") << Call::On << Window::Minimised << false << false << true << true << true;
    QTest::newRow("4 another program in front") << Call::On << Window::Shown << false << false << true << true << true;
    QTest::newRow("5 hidden in the tray") << Call::On << Window::Hidden << false << false << true << true << true;
    QTest::newRow("6 minimised, another window of Khandaq in front") << Call::On << Window::Minimised << true << false << true << true << true;
    QTest::newRow("7 ours rings") << Call::Ours << Window::Shown << false << false << true << true << true;
    QTest::newRow("8 theirs rings") << Call::Theirs << Window::Minimised << false << false << true << true << false;
    QTest::newRow("9 waiting for them") << Call::Waiting << Window::Minimised << false << false << true << true << false;
    QTest::newRow("10 the lock is up") << Call::On << Window::Minimised << false << true << true << true << false;
    QTest::newRow("11 the setting is off") << Call::On << Window::Minimised << false << false << false << true << false;
    QTest::newRow("12 Wayland") << Call::On << Window::Minimised << false << false << true << false << false;
    QTest::newRow("13 on") << Call::On << Window::Minimised << false << false << true << true << true;
    QTest::newRow("13 then ended") << Call::None << Window::Minimised << false << false << true << true << false;
    QTest::newRow("14 a picture in front of the shown window") << Call::On << Window::Shown << true << false << true << true << false;
}

void TestAirCallOnTop::theCasesOfTheContract()
{
    QFETCH(Call, call);
    QFETCH(Window, window);
    QFETCH(bool, active);
    QFETCH(bool, locked);
    QFETCH(bool, enabled);
    QFETCH(bool, canStay);
    QFETCH(bool, shows);
    QCOMPARE(Air::CallOnTop::shows(sceneOf(call, window, active, locked, enabled, canStay)), shows);
}

void TestAirCallOnTop::eachClauseHidesIt()
{
    // From a scene that shows it, each clause of section 2 alone takes it away.
    const Scene showing = sceneOf(Call::On, Window::Minimised, false, false, true, true);
    QVERIFY(Air::CallOnTop::shows(showing));
    for (const Call call : {Call::None, Call::Theirs, Call::Waiting}) {
        Scene scene = showing;
        scene.call = call;
        QVERIFY(!Air::CallOnTop::shows(scene));
    }
    Scene inFront = showing;
    inFront.windowShown = true;
    QVERIFY(Air::CallOnTop::shows(inFront));
    inFront.active = true;
    QVERIFY(!Air::CallOnTop::shows(inFront));
    Scene locked = showing;
    locked.locked = true;
    QVERIFY(!Air::CallOnTop::shows(locked));
    Scene off = showing;
    off.enabled = false;
    QVERIFY(!Air::CallOnTop::shows(off));
    Scene wayland = showing;
    wayland.canStayOnTop = false;
    QVERIFY(!Air::CallOnTop::shows(wayland));
}

void TestAirCallOnTop::waylandCannotStayOnTop()
{
    QVERIFY(!Air::CallOnTop::canStayOnTop(QStringLiteral("wayland")));
    QVERIFY(!Air::CallOnTop::canStayOnTop(QStringLiteral("wayland-egl")));
    for (const char* platform : {"cocoa", "windows", "xcb", "offscreen"}) {
        QVERIFY(Air::CallOnTop::canStayOnTop(QLatin1String(platform)));
    }
}

void TestAirCallOnTop::theAudioWindow()
{
    QCOMPARE(Air::CallOnTop::audioSize(), QSize(280, 64));
}

void TestAirCallOnTop::theVideoWindowTakesTheShapeOfTheirPicture_data()
{
    QTest::addColumn<QSize>("picture");
    QTest::addColumn<QSize>("window");
    QTest::newRow("before the first picture") << QSize() << QSize(320, 180);
    QTest::newRow("16:9") << QSize(1280, 720) << QSize(320, 180);
    QTest::newRow("4:3") << QSize(640, 480) << QSize(320, 240);
    QTest::newRow("square") << QSize(480, 480) << QSize(320, 320);
    QTest::newRow("9:16 of a phone") << QSize(720, 1280) << QSize(180, 320);
    QTest::newRow("3:4") << QSize(480, 640) << QSize(240, 320);
    QTest::newRow("a wide band, never under 180") << QSize(1920, 400) << QSize(320, 180);
    QTest::newRow("a tall band, never under 180") << QSize(300, 1600) << QSize(180, 320);
}

void TestAirCallOnTop::theVideoWindowTakesTheShapeOfTheirPicture()
{
    QFETCH(QSize, picture);
    QFETCH(QSize, window);
    QCOMPARE(Air::CallOnTop::videoSize(picture), window);
}

void TestAirCallOnTop::theFirstPlaceIsTheTopEndCorner()
{
    // A screen of 1440 by 900 whose work area leaves 25 at the top to a menu bar.
    const QRect area(0, 25, 1440, 875);
    QCOMPARE(Air::CallOnTop::edgeGap(), 16);
    QCOMPARE(Air::CallOnTop::firstPlace(area, QSize(280, 64), false), QPoint(1144, 41));
    QCOMPARE(Air::CallOnTop::firstPlace(area, QSize(280, 64), true), QPoint(16, 41));
    // A second screen to the left of the first.
    const QRect left(-1920, 0, 1920, 1040);
    QCOMPARE(Air::CallOnTop::firstPlace(left, QSize(320, 180), false), QPoint(-336, 16));
    QCOMPARE(Air::CallOnTop::firstPlace(left, QSize(320, 180), true), QPoint(-1904, 16));
}

void TestAirCallOnTop::aPlaceIsKeptInsideTheWorkArea()
{
    const QRect area(0, 25, 1440, 875);
    const QSize size(320, 180);
    QCOMPARE(Air::CallOnTop::keptInside(area, size, QPoint(600, 400)), QPoint(600, 400));
    // Past the right and the bottom edges, under the menu bar, past the left edge.
    QCOMPARE(Air::CallOnTop::keptInside(area, size, QPoint(1300, 850)), QPoint(1120, 720));
    QCOMPARE(Air::CallOnTop::keptInside(area, size, QPoint(-40, 0)), QPoint(0, 25));
    // Right at the edges, it stays.
    QCOMPARE(Air::CallOnTop::keptInside(area, size, QPoint(1120, 720)), QPoint(1120, 720));
    // A work area smaller than the window: its top left corner.
    QCOMPARE(Air::CallOnTop::keptInside(QRect(10, 10, 200, 100), size, QPoint(50, 50)),
             QPoint(10, 10));
}

void TestAirCallOnTop::aScreenIsKeptByItsNameAndSize()
{
    QCOMPARE(Air::CallOnTop::screenKey(QStringLiteral("Built-in Retina Display"), QSize(1512, 982)),
             QStringLiteral("Built-in Retina Display 1512x982"));
    QVERIFY(Air::CallOnTop::screenKey(QStringLiteral("DELL"), QSize(1920, 1080))
            != Air::CallOnTop::screenKey(QStringLiteral("DELL"), QSize(2560, 1440)));
}

QTEST_GUILESS_MAIN(TestAirCallOnTop)
#include "aircallontop_test.moc"
