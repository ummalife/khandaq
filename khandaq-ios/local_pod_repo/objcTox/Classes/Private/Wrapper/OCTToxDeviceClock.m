// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxDeviceClock.h"

#import <time.h>

@implementation OCTToxSystemDeviceClock

+ (instancetype)shared
{
    static OCTToxSystemDeviceClock *clock;
    static dispatch_once_t once;

    dispatch_once(&once, ^{
        clock = [OCTToxSystemDeviceClock new];
    });

    return clock;
}

- (uint64_t)sleepCountingMs
{
    return clock_gettime_nsec_np(CLOCK_MONOTONIC) / NSEC_PER_MSEC;
}

- (uint64_t)uptimeMs
{
    return clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / NSEC_PER_MSEC;
}

@end

uint64_t OCTToxCoreTimeMs(id<OCTToxDeviceClock> clock)
{
    return [clock sleepCountingMs];
}
