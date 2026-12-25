// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxReturnWatch.h"

#import <os/lock.h>
#import <stdlib.h>
#import <string.h>
#import <time.h>

/// The function of toxcore's network.c that reads its UDP socket, and the start of what it logs when that fails.
static const char *const kOCTToxUdpReadFunction = "receivepacket";
static const char *const kOCTToxUdpReadErrorPrefix = "unexpected error reading from socket: ";

static OCTToxReturnTimes OCTToxReturnTimesNone(void)
{
    const OCTToxReturnTimes times = {
        .sinceMarkMs = -1,
        .offlineMs = -1,
        .onlineMs = -1,
        .friendDropMs = -1,
        .friendUpMs = -1,
        .friendPacketMs = -1,
        .udpReadErrors = 0,
        .udpReadErrno = 0,
    };
    return times;
}

@interface OCTToxReturnWatch () {
    os_unfair_lock _lock;
    uint64_t (^_clockMs)(void);
    /// Under _lock.
    BOOL _marked;
    uint64_t _markMs;
    BOOL _offlineSinceMark;
    OCTToxReturnTimes _times;
}

@end

@implementation OCTToxReturnWatch

+ (OCTToxReturnWatch *)shared
{
    static OCTToxReturnWatch *watch;
    static dispatch_once_t once;

    dispatch_once(&once, ^{
        watch = [[OCTToxReturnWatch alloc] initWithClockMs:^uint64_t {
            return clock_gettime_nsec_np(CLOCK_MONOTONIC) / NSEC_PER_MSEC;
        }];
    });

    return watch;
}

- (instancetype)initWithClockMs:(uint64_t (^)(void))clockMs
{
    self = [super init];

    if (self) {
        _lock = OS_UNFAIR_LOCK_INIT;
        _clockMs = [clockMs copy];
        _times = OCTToxReturnTimesNone();
    }

    return self;
}

- (void)markWithSelfStatus:(OCTToxConnectionStatus)status
{
    os_unfair_lock_lock(&_lock);
    _marked = YES;
    _markMs = _clockMs();
    _offlineSinceMark = (status == OCTToxConnectionStatusNone);
    _times = OCTToxReturnTimesNone();
    os_unfair_lock_unlock(&_lock);
}

- (void)selfStatusChanged:(OCTToxConnectionStatus)status
{
    os_unfair_lock_lock(&_lock);

    if (_marked) {
        if (status == OCTToxConnectionStatusNone) {
            if (_times.offlineMs < 0) {
                _times.offlineMs = [self sinceMarkLocked];
            }
            _offlineSinceMark = YES;
        }
        else if (_offlineSinceMark && (_times.onlineMs < 0)) {
            _times.onlineMs = [self sinceMarkLocked];
        }
    }

    os_unfair_lock_unlock(&_lock);
}

- (void)friendLinkChanged:(BOOL)up
{
    os_unfair_lock_lock(&_lock);

    if (_marked) {
        int64_t *first = up ? &_times.friendUpMs : &_times.friendDropMs;
        if (*first < 0) {
            *first = [self sinceMarkLocked];
        }
    }

    os_unfair_lock_unlock(&_lock);
}

- (void)friendPacketCame
{
    os_unfair_lock_lock(&_lock);

    if (_marked && (_times.friendPacketMs < 0)) {
        _times.friendPacketMs = [self sinceMarkLocked];
    }

    os_unfair_lock_unlock(&_lock);
}

- (void)udpReadFailedWithError:(int)error
{
    os_unfair_lock_lock(&_lock);

    if (_marked) {
        if (_times.udpReadErrors == 0) {
            _times.udpReadErrno = error;
        }
        _times.udpReadErrors += 1;
    }

    os_unfair_lock_unlock(&_lock);
}

- (OCTToxReturnTimes)times
{
    os_unfair_lock_lock(&_lock);
    OCTToxReturnTimes times = _times;
    times.sinceMarkMs = _marked ? [self sinceMarkLocked] : -1;
    os_unfair_lock_unlock(&_lock);

    return times;
}

+ (BOOL)isUdpReadErrorOfFunction:(const char *)function message:(const char *)message error:(int *)error
{
    if ((function == NULL) || (message == NULL) || (strcmp(function, kOCTToxUdpReadFunction) != 0)) {
        return NO;
    }

    const size_t prefixLength = strlen(kOCTToxUdpReadErrorPrefix);

    if (strncmp(message, kOCTToxUdpReadErrorPrefix, prefixLength) != 0) {
        return NO;
    }

    if (error) {
        *error = (int)strtol(message + prefixLength, NULL, 10);
    }

    return YES;
}

#pragma mark - Private

/// Milliseconds since the mark, the clock read now; under _lock, once marked.
- (int64_t)sinceMarkLocked
{
    const uint64_t now = _clockMs();
    return (now > _markMs) ? (int64_t)(now - _markMs) : 0;
}

@end
