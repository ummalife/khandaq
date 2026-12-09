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
#include <QWidget>
#include <QWindow>
#include <QtTest/QtTest>

#include <windows.h>

/**
 * KHANDAQ (SET-05), Windows only: what Windows itself holds for a window of the app. The class of a
 * Qt 5 window erased with the system's window colour, white in a dark system too, before the first
 * frame; the title bar stayed light. Real windows of the session the test runs in, no profile and no
 * network: the class's brush is read back (GetClassLongPtr), and the title bar where DWM lets it be
 * read (DwmGetWindowAttribute; a session without a desktop of its own, as an ssh one, has no DWM,
 * and then only what prepare() was told is checked).
 */
namespace {
const QColor darkGround(0x10, 0x12, 0x16);
const QColor lightGround(0xF6, 0xF7, 0xF9);

/** The colour of the brush the window's class erases with; invalid for no solid brush. */
QColor classGround(QWindow* window)
{
    const HWND handle = reinterpret_cast<HWND>(window->winId());
    const HBRUSH brush = reinterpret_cast<HBRUSH>(GetClassLongPtrW(handle, GCLP_HBRBACKGROUND));
    LOGBRUSH logical{};
    if (brush == nullptr || GetObjectW(brush, sizeof logical, &logical) != sizeof logical
        || logical.lbStyle != BS_SOLID) {
        return QColor();
    }
    return QColor(GetRValue(logical.lbColor), GetGValue(logical.lbColor), GetBValue(logical.lbColor));
}

using GetAttributeFunction = HRESULT(WINAPI*)(HWND window, DWORD attribute, PVOID value, DWORD size);
using SetAttributeFunction = HRESULT(WINAPI*)(HWND window, DWORD attribute, LPCVOID value, DWORD size);
using CompositionFunction = HRESULT(WINAPI*)(BOOL* enabled);

template <typename Function>
Function dwm(const char* name)
{
    const HMODULE module = LoadLibraryW(L"dwmapi.dll");
    return module == nullptr ? nullptr
                             : reinterpret_cast<Function>(reinterpret_cast<void (*)()>(GetProcAddress(module, name)));
}

/** 1 for a dark title bar, 0 for a light one, -1 where DWM does not say. */
int darkTitle(QWindow* window, int attribute)
{
    const GetAttributeFunction get = dwm<GetAttributeFunction>("DwmGetWindowAttribute");
    BOOL value = FALSE;
    if (get == nullptr
        || FAILED(get(reinterpret_cast<HWND>(window->winId()), static_cast<DWORD>(attribute), &value, sizeof value))) {
        return -1;
    }
    return value ? 1 : 0;
}

bool composed()
{
    const CompositionFunction enabled = dwm<CompositionFunction>("DwmIsCompositionEnabled");
    BOOL on = FALSE;
    return enabled != nullptr && SUCCEEDED(enabled(&on)) && on;
}
} // namespace

class TestNativeFrame : public QObject
{
    Q_OBJECT
private slots:
    void aQtWindowErasesWithTheSystemsColourUnlessPrepared();
    void thePreparedClassErasesWithTheGroundOfTheTheme();
    void theTitleBarFollowsTheTheme();
    void theStartWindowHasTheDarkGroundBeforeItsFirstFrame();
};

/** What the app had before: nothing; a Qt 5 window erases with COLOR_WINDOW, white in a dark Windows too. */
void TestNativeFrame::aQtWindowErasesWithTheSystemsColourUnlessPrepared()
{
    QWidget window;
    window.winId();
    const COLORREF system = GetSysColor(COLOR_WINDOW);
    qInfo() << "class brush of a Qt window before any guard:" << classGround(window.windowHandle());
    QCOMPARE(classGround(window.windowHandle()), QColor(GetRValue(system), GetGValue(system), GetBValue(system)));
}

void TestNativeFrame::thePreparedClassErasesWithTheGroundOfTheTheme()
{
    QWidget window;
    window.winId();
    NativeFrame::prepare(window.windowHandle(), true, darkGround);
    QCOMPARE(classGround(window.windowHandle()), darkGround);
    // Every window of the class erases with it: the one made next too.
    QWidget next;
    next.winId();
    QCOMPARE(classGround(next.windowHandle()), darkGround);
    NativeFrame::prepare(window.windowHandle(), false, lightGround);
    QCOMPARE(classGround(window.windowHandle()), lightGround);
}

void TestNativeFrame::theTitleBarFollowsTheTheme()
{
    QWidget window;
    window.winId();
    // An ssh session has no desktop DWM composes, and Windows takes and gives back the attribute there all the same
    // (Windows Server 2022, 09.12.2026).
    qInfo() << "DWM composes this session:" << composed();
    if (dwm<SetAttributeFunction>("DwmSetWindowAttribute") == nullptr) {
        QSKIP("this Windows has no DwmSetWindowAttribute: the order of the asking is nativeframeguard_test's");
    }
    const int dark = NativeFrame::prepare(window.windowHandle(), true, darkGround);
    QVERIFY2(dark == 20 || dark == 19, qPrintable(QString::number(dark)));
    const int readDark = darkTitle(window.windowHandle(), dark);
    qInfo() << "DwmGetWindowAttribute after the dark title:" << readDark;
    QVERIFY(readDark == 1 || readDark == -1);
    QCOMPARE(NativeFrame::prepare(window.windowHandle(), false, lightGround), dark);
    const int readLight = darkTitle(window.windowHandle(), dark);
    QVERIFY(readLight == 0 || readLight == -1);
}

/**
 * The path of the app: the guard AppManager installs prepares the start window when it shows, so
 * its class erases with the dark ground before Qt paints the first frame.
 */
void TestNativeFrame::theStartWindowHasTheDarkGroundBeforeItsFirstFrame()
{
    QColor groundAtShow;
    {
        // The class as Qt made it, whatever the tests before did to it.
        QWidget made;
        made.winId();
        SetClassLongPtrW(reinterpret_cast<HWND>(made.windowHandle()->winId()), GCLP_HBRBACKGROUND,
                         reinterpret_cast<LONG_PTR>(GetSysColorBrush(COLOR_WINDOW)));

        NativeFrameGuard guard([] { return true; }, [](bool isDark) { return isDark ? darkGround : lightGround; },
                               nullptr);
        QWidget start;
        start.resize(480, 360);
        start.show();
        groundAtShow = classGround(start.windowHandle());
    }
    QCOMPARE(groundAtShow, darkGround);
}

int main(int argc, char* argv[])
{
    QApplication app(argc, argv);
    TestNativeFrame test;
    return QTest::qExec(&test, argc, argv);
}

#include "nativeframe_test.moc"
