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

#include "sleepwatch.h"

#include <QWidget>

#import <AppKit/AppKit.h>

class SleepWatch::Source
{
public:
    /** What NSWorkspace's notification center returned for the observer, retained. */
    id observer = nil;
};

SleepWatch::SleepWatch(QWidget& window)
    : QObject(&window)
    , source(new Source)
{
    @autoreleasepool {
        // KHANDAQ (29.11.2026, C11): NSWorkspace posts its notifications to a center of its own,
        // never to the default one, and on the main thread; without a queue, the block runs on
        // the thread that posts, as the notification is posted.
        SleepWatch* const watch = this;
        source->observer = [[[[NSWorkspace sharedWorkspace] notificationCenter]
            addObserverForName:NSWorkspaceDidWakeNotification
                        object:nil
                         queue:nil
                    usingBlock:^(NSNotification*) {
                      emit watch->woke();
                    }] retain];
    }
}

SleepWatch::~SleepWatch()
{
    @autoreleasepool {
        [[[NSWorkspace sharedWorkspace] notificationCenter] removeObserver:source->observer];
        [source->observer release];
    }
}
