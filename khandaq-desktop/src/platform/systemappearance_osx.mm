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

#include "systemappearance.h"

#include <QtGlobal>

#import <AppKit/AppKit.h>

bool SystemAppearance::prefersDark()
{
    @autoreleasepool {
        // KHANDAQ (SET-05, 13.12.2026): once a profile chose light or dark, NSApp carries that
        // appearance of its own (setApplicationAppearance) and its effective appearance is the
        // profile's: the system's is then the global AppleInterfaceStyle that System Settings
        // writes (Dark, or none for light). The lock and the screens before a profile asked it
        // and took the profile's mode for the system's.
        if (NSApp != nil && [NSApp appearance] != nil) {
            NSString* const style =
                [[NSUserDefaults standardUserDefaults] stringForKey:@"AppleInterfaceStyle"];
            return style != nil && [style caseInsensitiveCompare:@"Dark"] == NSOrderedSame;
        }
        // While the app follows the system, NSApp carries no appearance of its own, so its
        // effective appearance is the system's. Before NSApp exists the current one is the same.
        NSAppearance* appearance =
            NSApp != nil ? [NSApp effectiveAppearance] : [NSAppearance currentAppearance];
        if (appearance == nil) {
            return false;
        }
        NSAppearanceName best = [appearance
            bestMatchFromAppearancesWithNames:@[NSAppearanceNameAqua, NSAppearanceNameDarkAqua]];
        return [best isEqualToString:NSAppearanceNameDarkAqua];
    }
}

bool SystemAppearance::prefersReducedMotion()
{
    if (qEnvironmentVariableIntValue("KHANDAQ_REDUCE_MOTION") == 1) {
        return true;
    }
#ifdef KHANDAQ_SCREENSHOT_HOOK
    // The walk records the full motion even on a computer that asks for less of it.
    if (qEnvironmentVariableIntValue("KHANDAQ_SHOT_FULL_MOTION") == 1) {
        return false;
    }
#endif
    @autoreleasepool {
        return [[NSWorkspace sharedWorkspace] accessibilityDisplayShouldReduceMotion];
    }
}

bool SystemAppearance::prefersLessPower()
{
    if (qEnvironmentVariableIntValue("KHANDAQ_LOW_POWER") == 1) {
        return true;
    }
    if (@available(macOS 12.0, *)) {
        @autoreleasepool {
            return [[NSProcessInfo processInfo] isLowPowerModeEnabled];
        }
    }
    return false;
}

void SystemAppearance::setApplicationAppearance(Appearance appearance)
{
    @autoreleasepool {
        if (NSApp == nil) {
            return;
        }
        switch (appearance) {
        case Appearance::Light:
            [NSApp setAppearance:[NSAppearance appearanceNamed:NSAppearanceNameAqua]];
            break;
        case Appearance::Dark:
            [NSApp setAppearance:[NSAppearance appearanceNamed:NSAppearanceNameDarkAqua]];
            break;
        case Appearance::System:
            [NSApp setAppearance:nil];
            break;
        }
    }
}
