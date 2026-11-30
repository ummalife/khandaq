// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallMediaStats.h"

#include <math.h>
#include <stdatomic.h>

static const NSTimeInterval kOCTCallMediaReportPeriod = 10.0;

@implementation OCTCallMediaStats
{
    _Atomic(uint32_t) _counters[OCTCallMediaCounterCount];
    NSTimeInterval _lastReport;
}

+ (instancetype)sharedStats
{
    static OCTCallMediaStats *shared;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        shared = [[OCTCallMediaStats alloc] initWithReportPeriod:kOCTCallMediaReportPeriod];
    });
    return shared;
}

- (instancetype)initWithReportPeriod:(NSTimeInterval)reportPeriod
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _reportPeriod = reportPeriod;
    _lastReport = NAN;
    for (NSInteger i = 0; i < OCTCallMediaCounterCount; i++) {
        atomic_init(&_counters[i], 0);
    }
    return self;
}

- (void)add:(uint32_t)amount to:(OCTCallMediaCounter)counter
{
    OCTCallMediaStatsAdd(self, counter, amount);
}

- (uint32_t)valueOf:(OCTCallMediaCounter)counter
{
    if ((counter < 0) || (counter >= OCTCallMediaCounterCount)) {
        return 0;
    }
    return atomic_load_explicit(&_counters[counter], memory_order_relaxed);
}

void OCTCallMediaStatsAdd(OCTCallMediaStats *__unsafe_unretained stats, OCTCallMediaCounter counter, uint32_t amount)
{
    if ((stats == nil) || (counter < 0) || (counter >= OCTCallMediaCounterCount) || (amount == 0)) {
        return;
    }
    atomic_fetch_add_explicit(&stats->_counters[counter], amount, memory_order_relaxed);
}

void OCTCallMediaStatsSet(OCTCallMediaStats *__unsafe_unretained stats, OCTCallMediaCounter counter, uint32_t value)
{
    if ((stats == nil) || (counter < 0) || (counter >= OCTCallMediaCounterCount)) {
        return;
    }
    atomic_store_explicit(&stats->_counters[counter], value, memory_order_relaxed);
}

- (NSString *)takeReportAt:(NSTimeInterval)now droppedFrames:(uint32_t *)droppedFrames
{
    if (droppedFrames) {
        *droppedFrames = 0;
    }
    if (isnan(_lastReport)) {
        _lastReport = now;
        return nil;
    }
    NSTimeInterval span = now - _lastReport;
    if (span < _reportPeriod) {
        return nil;
    }
    _lastReport = now;

    uint32_t v[OCTCallMediaCounterCount];
    for (NSInteger i = 0; i < OCTCallMediaCounterCount; i++) {
        v[i] = atomic_exchange_explicit(&_counters[i], 0, memory_order_relaxed);
    }

    uint32_t frames = v[OCTCallMediaCounterAudioSent] + v[OCTCallMediaCounterAudioDroppedBusy] +
                      v[OCTCallMediaCounterAudioFailed] + v[OCTCallMediaCounterAudioDroppedStale] +
                      v[OCTCallMediaCounterVideoSent] +
                      v[OCTCallMediaCounterVideoDroppedBusy] + v[OCTCallMediaCounterVideoFailed] +
                      v[OCTCallMediaCounterAudioReceived];
    if (frames == 0) {
        return nil;
    }

    if (droppedFrames) {
        *droppedFrames = v[OCTCallMediaCounterAudioDroppedBusy] + v[OCTCallMediaCounterAudioDroppedStale] +
                         v[OCTCallMediaCounterVideoDroppedBusy];
    }

    return [NSString stringWithFormat:
            @"call media over %.0f s: audio sent %u (after busy %u), dropped busy %u, failed %u, "
            @"dropped as too old %u; "
            @"video sent %u (after busy %u), dropped busy %u, failed %u; toxav iterations %u; "
            @"playout received %u, target %u ms, depth %u ms, shed %u (not quiet %u), inserted %u, underruns %u",
            span,
            v[OCTCallMediaCounterAudioSent], v[OCTCallMediaCounterAudioSentAfterBusy],
            v[OCTCallMediaCounterAudioDroppedBusy], v[OCTCallMediaCounterAudioFailed],
            v[OCTCallMediaCounterAudioDroppedStale],
            v[OCTCallMediaCounterVideoSent], v[OCTCallMediaCounterVideoSentAfterBusy],
            v[OCTCallMediaCounterVideoDroppedBusy], v[OCTCallMediaCounterVideoFailed],
            v[OCTCallMediaCounterToxAVIterations],
            v[OCTCallMediaCounterAudioReceived], v[OCTCallMediaCounterPlayoutTargetMs],
            v[OCTCallMediaCounterPlayoutDepthMs], v[OCTCallMediaCounterPlayoutShed],
            v[OCTCallMediaCounterPlayoutForcedShed], v[OCTCallMediaCounterPlayoutInserted],
            v[OCTCallMediaCounterPlayoutUnderruns]];
}

@end
