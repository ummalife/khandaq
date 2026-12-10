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

#include "src/platform/nativeframe.h"
#include "src/widget/nativeframeguard.h"

#include <QApplication>
#include <QColor>
#include <QEvent>
#include <QVector>
#include <QWidget>
#include <QWindow>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (SET-05): every window of the app gets the ground and the title bar of the theme before
 * the system shows it, and again when the theme changes (NativeFrameGuard). What a window gets is
 * recorded here instead of asking the system; nativeframe_test asks Windows itself.
 */
namespace {
struct Prepared
{
    QWindow* window;
    bool dark;
    QColor ground;
    /** Whether the system showed the window before it was prepared. */
    bool shownBefore;
};

const QColor darkGround(0x10, 0x12, 0x16);
const QColor lightGround(0xF6, 0xF7, 0xF9);
} // namespace

class TestNativeFrameGuard : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void aWindowIsPreparedBeforeTheSystemShowsIt();
    void aWindowIsPreparedOnTheSideOfTheTheme();
    void aWidgetInsideAWindowIsNoWindow();
    void aNativeWindowMadeAnewIsPreparedAgain();
    void aWindowMadeBeforeTheGuardIsPreparedWhenItShows();
    void aNativeWidgetInsideAWindowIsNoWindow();
    void everyWindowAgainWhenTheThemeChanges();
    void aWindowNotMadeYetIsLeftAlone();
    void noWindowAfterTheGuardWent();
    void theTitleBarIsAskedThroughTwentyThenNineteen();
    void elsewhereTheSystemIsAskedNothing();

private:
    std::unique_ptr<NativeFrameGuard> guard();

    bool dark = true;
    QVector<Prepared> prepared;
};

std::unique_ptr<NativeFrameGuard> TestNativeFrameGuard::guard()
{
    return std::unique_ptr<NativeFrameGuard>(new NativeFrameGuard(
        [this] { return dark; }, [](bool isDark) { return isDark ? darkGround : lightGround; }, nullptr,
        [this](QWindow* window, bool isDark, const QColor& ground) {
            prepared.append({window, isDark, ground, window != nullptr && window->isVisible()});
        }));
}

void TestNativeFrameGuard::init()
{
    dark = true;
    prepared.clear();
}

/** The Windows start window showed white for a moment in a dark system: it is prepared first. */
void TestNativeFrameGuard::aWindowIsPreparedBeforeTheSystemShowsIt()
{
    const auto frames = guard();
    QWidget window;
    window.resize(320, 240);
    window.show();
    QVERIFY(!prepared.isEmpty());
    QCOMPARE(prepared.first().window, window.windowHandle());
    QVERIFY2(!prepared.first().shownBefore, "the window was on the screen before its ground");
    QVERIFY(prepared.first().dark);
    QCOMPARE(prepared.first().ground, darkGround);
}

void TestNativeFrameGuard::aWindowIsPreparedOnTheSideOfTheTheme()
{
    dark = false;
    const auto frames = guard();
    QWidget window;
    window.show();
    QVERIFY(!prepared.isEmpty());
    QVERIFY(!prepared.last().dark);
    QCOMPARE(prepared.last().ground, lightGround);
}

void TestNativeFrameGuard::aWidgetInsideAWindowIsNoWindow()
{
    const auto frames = guard();
    QWidget window;
    QWidget* const inside = new QWidget(&window);
    inside->hide();
    window.show();
    const int count = prepared.size();
    inside->show();
    QCOMPARE(prepared.size(), count);
    for (const Prepared& one : prepared) {
        QCOMPARE(one.window, window.windowHandle());
    }
}

/** Qt makes a native window anew when the kind of a window changes; the new one is prepared too. */
void TestNativeFrameGuard::aNativeWindowMadeAnewIsPreparedAgain()
{
    const auto frames = guard();
    QWidget window;
    window.show();
    const int count = prepared.size();
    QEvent changed(QEvent::WinIdChange);
    QCoreApplication::sendEvent(&window, &changed);
    QCOMPARE(prepared.size(), count + 1);
    QCOMPARE(prepared.last().window, window.windowHandle());
}

/** A window whose native window was made before the guard came is prepared when it shows. */
void TestNativeFrameGuard::aWindowMadeBeforeTheGuardIsPreparedWhenItShows()
{
    QWidget window;
    window.winId();
    const auto frames = guard();
    QVERIFY(prepared.isEmpty());
    window.show();
    QVERIFY(!prepared.isEmpty());
    QCOMPARE(prepared.first().window, window.windowHandle());
    QVERIFY(!prepared.first().shownBefore);
}

/** A widget with a native window of its own inside a window (a video, a map) is part of the window. */
void TestNativeFrameGuard::aNativeWidgetInsideAWindowIsNoWindow()
{
    const auto frames = guard();
    QWidget window;
    QWidget* const inside = new QWidget(&window);
    inside->setAttribute(Qt::WA_NativeWindow);
    window.show();
    QVERIFY(inside->windowHandle() != nullptr);
    for (const Prepared& one : prepared) {
        QVERIFY(one.window != inside->windowHandle());
    }
    frames->prepareAll();
    for (const Prepared& one : prepared) {
        QVERIFY(one.window != inside->windowHandle());
    }
}

void TestNativeFrameGuard::everyWindowAgainWhenTheThemeChanges()
{
    const auto frames = guard();
    QWidget first;
    QWidget second;
    first.show();
    second.show();
    prepared.clear();
    dark = false;
    frames->prepareAll();
    QVector<QWindow*> windows;
    for (const Prepared& one : prepared) {
        QVERIFY(!one.dark);
        QCOMPARE(one.ground, lightGround);
        windows.append(one.window);
    }
    QVERIFY(windows.contains(first.windowHandle()));
    QVERIFY(windows.contains(second.windowHandle()));
}

void TestNativeFrameGuard::aWindowNotMadeYetIsLeftAlone()
{
    const auto frames = guard();
    QWidget never;
    frames->prepareAll();
    QVERIFY(prepared.isEmpty());
    QVERIFY(!never.testAttribute(Qt::WA_WState_Created));
    QVERIFY(never.windowHandle() == nullptr);
}

void TestNativeFrameGuard::noWindowAfterTheGuardWent()
{
    guard().reset();
    QWidget window;
    window.show();
    QVERIFY(prepared.isEmpty());
}

void TestNativeFrameGuard::theTitleBarIsAskedThroughTwentyThenNineteen()
{
    QVector<QPair<int, bool>> asked;
    // Windows 10 version 2004 and later take 20.
    QCOMPARE(NativeFrame::askTitle(
                 [&asked](int attribute, bool isDark) {
                     asked.append({attribute, isDark});
                     return attribute == 20;
                 },
                 true),
             20);
    QCOMPARE(asked, (QVector<QPair<int, bool>>{{20, true}}));
    // 1809 to 1909 refuse 20 and take 19.
    asked.clear();
    QCOMPARE(NativeFrame::askTitle(
                 [&asked](int attribute, bool isDark) {
                     asked.append({attribute, isDark});
                     return attribute == 19;
                 },
                 false),
             19);
    QCOMPARE(asked, (QVector<QPair<int, bool>>{{20, false}, {19, false}}));
    // An older Windows takes neither, and its title bar stays as it is.
    asked.clear();
    QCOMPARE(NativeFrame::askTitle(
                 [&asked](int attribute, bool isDark) {
                     asked.append({attribute, isDark});
                     return false;
                 },
                 true),
             0);
    QCOMPARE(asked.size(), 2);
}

void TestNativeFrameGuard::elsewhereTheSystemIsAskedNothing()
{
#ifdef Q_OS_WIN
    QSKIP("Windows draws the frame: nativeframe_test asks it");
#else
    QWidget window;
    window.show();
    QCOMPARE(NativeFrame::prepare(window.windowHandle(), true, darkGround), 0);
    QCOMPARE(NativeFrame::prepare(nullptr, false, lightGround), 0);
#endif
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestNativeFrameGuard test;
    return QTest::qExec(&test, argc, argv);
}

#include "nativeframeguard_test.moc"
