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

#include "src/platform/systemappearance.h"

#include <QtTest/QtTest>

#include <CoreFoundation/CoreFoundation.h>
#include <objc/message.h>
#include <objc/runtime.h>

/**
 * KHANDAQ (SET-05, 13.12.2026): on macOS the system's light or dark is read whatever the app chose
 * for itself. A profile's light or dark mode puts an appearance of its own on NSApp
 * (setApplicationAppearance), and NSApp's effective appearance is then the profile's: read so, the
 * lock and the screens before a profile took the profile's mode for the system's.
 */
class TestSystemAppearance : public QObject
{
    Q_OBJECT
private slots:
    void theSystemsModeIsReadWhateverTheAppChose();
};

namespace {
/** The global AppleInterfaceStyle, as System Settings writes it: Dark, or none for light. */
bool systemStyleDark()
{
    const CFPropertyListRef value =
        CFPreferencesCopyAppValue(CFSTR("AppleInterfaceStyle"), kCFPreferencesAnyApplication);
    bool dark = false;
    if (value != nullptr) {
        dark = CFGetTypeID(value) == CFStringGetTypeID()
               && CFStringCompare(static_cast<CFStringRef>(value), CFSTR("Dark"),
                                  kCFCompareCaseInsensitive)
                      == kCFCompareEqualTo;
        CFRelease(value);
    }
    return dark;
}
} // namespace

void TestSystemAppearance::theSystemsModeIsReadWhateverTheAppChose()
{
    // NSApp as Cocoa makes it: the test runs offscreen, where Qt makes none.
    using Send = void* (*)(void*, SEL);
    void* const applicationClass = reinterpret_cast<void*>(objc_getClass("NSApplication"));
    const SEL shared = sel_registerName("sharedApplication");
    void* const application = reinterpret_cast<Send>(objc_msgSend)(applicationClass, shared);
    QVERIFY(application != nullptr);
    const bool system = systemStyleDark();
    // The app takes light, then dark, for itself: the system's mode stays the answer either way.
    SystemAppearance::setApplicationAppearance(SystemAppearance::Appearance::Light);
    QCOMPARE(SystemAppearance::prefersDark(), system);
    SystemAppearance::setApplicationAppearance(SystemAppearance::Appearance::Dark);
    QCOMPARE(SystemAppearance::prefersDark(), system);
    SystemAppearance::setApplicationAppearance(SystemAppearance::Appearance::System);
}

QTEST_GUILESS_MAIN(TestSystemAppearance)
#include "systemappearance_test.moc"
