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
    /** KHANDAQ (task 18, D3): the observers of the screen going off and coming back, retained. */
    NSMutableArray* workspaceObservers = nil;
    NSMutableArray* distributedObservers = nil;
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

        // KHANDAQ (task 18, D3): the screen off for the person and back, which the auto-lock counts from.
        NSNotificationCenter* const workspace = [[NSWorkspace sharedWorkspace] notificationCenter];
        source->workspaceObservers = [[NSMutableArray alloc] init];
        for (NSNotificationName name in @[NSWorkspaceWillSleepNotification, NSWorkspaceScreensDidSleepNotification,
                                          NSWorkspaceSessionDidResignActiveNotification]) {
            [source->workspaceObservers addObject:[workspace addObserverForName:name
                                                                         object:nil
                                                                          queue:nil
                                                                     usingBlock:^(NSNotification*) {
                                                                       emit watch->screenOff();
                                                                     }]];
        }
        for (NSNotificationName name in @[NSWorkspaceScreensDidWakeNotification,
                                          NSWorkspaceSessionDidBecomeActiveNotification]) {
            [source->workspaceObservers addObject:[workspace addObserverForName:name
                                                                         object:nil
                                                                          queue:nil
                                                                     usingBlock:^(NSNotification*) {
                                                                       emit watch->screenOn();
                                                                     }]];
        }
        // The screen locked by the person, by its lock screen or its screensaver's password: on the distributed
        // center, delivered on the main queue.
        NSDistributedNotificationCenter* const distributed = [NSDistributedNotificationCenter defaultCenter];
        source->distributedObservers = [[NSMutableArray alloc] init];
        [source->distributedObservers addObject:[distributed addObserverForName:@"com.apple.screenIsLocked"
                                                                         object:nil
                                                                          queue:[NSOperationQueue mainQueue]
                                                                     usingBlock:^(NSNotification*) {
                                                                       emit watch->screenOff();
                                                                     }]];
        [source->distributedObservers addObject:[distributed addObserverForName:@"com.apple.screenIsUnlocked"
                                                                         object:nil
                                                                          queue:[NSOperationQueue mainQueue]
                                                                     usingBlock:^(NSNotification*) {
                                                                       emit watch->screenOn();
                                                                     }]];
    }
}

SleepWatch::~SleepWatch()
{
    @autoreleasepool {
        [[[NSWorkspace sharedWorkspace] notificationCenter] removeObserver:source->observer];
        [source->observer release];
        for (id observer in source->workspaceObservers) {
            [[[NSWorkspace sharedWorkspace] notificationCenter] removeObserver:observer];
        }
        [source->workspaceObservers release];
        for (id observer in source->distributedObservers) {
            [[NSDistributedNotificationCenter defaultCenter] removeObserver:observer];
        }
        [source->distributedObservers release];
    }
}
