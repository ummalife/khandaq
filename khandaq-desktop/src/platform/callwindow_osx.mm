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

#include "callwindow.h"

#include <QGuiApplication>
#include <QWindow>

#import <AppKit/AppKit.h>

void CallWindow::keepOverOthers(QWindow* window)
{
    // A window of the offscreen platform of the tests has no NSWindow.
    if (window == nullptr || QGuiApplication::platformName() != QLatin1String("cocoa")) {
        return;
    }
    @autoreleasepool {
        NSView* const view = static_cast<NSView*>(reinterpret_cast<void*>(window->winId()));
        NSWindow* const native = [view window];
        if (native == nil) {
            return;
        }
        native.collectionBehavior = native.collectionBehavior
                                    | NSWindowCollectionBehaviorCanJoinAllSpaces
                                    | NSWindowCollectionBehaviorFullScreenAuxiliary;
        native.hidesOnDeactivate = NO;
        if ([native isKindOfClass:[NSPanel class]]) {
            NSPanel* const panel = static_cast<NSPanel*>(native);
            panel.styleMask = panel.styleMask | NSWindowStyleMaskNonactivatingPanel;
            panel.floatingPanel = YES;
            panel.becomesKeyOnlyIfNeeded = YES;
        }
    }
}

QString CallWindow::nativeState(QWindow* window)
{
    if (window == nullptr || QGuiApplication::platformName() != QLatin1String("cocoa")) {
        return QString();
    }
    @autoreleasepool {
        NSView* const view = static_cast<NSView*>(reinterpret_cast<void*>(window->winId()));
        NSWindow* const native = [view window];
        if (native == nil) {
            return QString();
        }
        const NSWindowCollectionBehavior behavior = native.collectionBehavior;
        return QStringLiteral("level %1 nonactivating %2 allSpaces %3 fullScreenAuxiliary %4 hidesOnDeactivate %5")
            .arg(static_cast<long>(native.level))
            .arg((native.styleMask & NSWindowStyleMaskNonactivatingPanel) != 0)
            .arg((behavior & NSWindowCollectionBehaviorCanJoinAllSpaces) != 0)
            .arg((behavior & NSWindowCollectionBehaviorFullScreenAuxiliary) != 0)
            .arg(native.hidesOnDeactivate != NO);
    }
}
