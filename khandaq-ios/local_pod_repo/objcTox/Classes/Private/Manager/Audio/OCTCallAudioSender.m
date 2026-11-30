// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallAudioSender.h"
#import "OCTToxAV+Private.h"
#import "TPCircularBuffer.h"

#include <stdatomic.h>

// 10 chunks of 20 ms: a sender that fell further behind than this sends the newest 200 ms and drops the rest.
static const NSUInteger kOCTCallAudioMaxPendingChunks = 10;
// The ring holds a second: it is full only when the queue is stuck, and then the pushes are dropped and counted.
static const double kOCTCallAudioRingSeconds = 1.0;
// A busy toxav (its lock held at that instant) gets a chunk again this many times, this far apart, within one
// drain; after that the chunk stays first in line and the queue comes back to it shortly.
static const NSUInteger kOCTCallAudioSendAttempts = 4;
static const useconds_t kOCTCallAudioSendRetryPauseUs = 500;
static const int64_t kOCTCallAudioRetryDelayNs = 2 * NSEC_PER_MSEC;

@implementation OCTCallAudioSender
{
    TPCircularBuffer _ring;
    BOOL _ringReady;
    dispatch_queue_t _queue;
    dispatch_source_t _wake;
    OCTCallAudioSendBlock _sendBlock;
    OCTCallMediaStats *_stats;
    atomic_bool _stopped;
    // Used on _queue only.
    BOOL _headWasBusy;
    BOOL _retryScheduled;
}

- (instancetype)initWithSampleRate:(double)sampleRate
                             stats:(OCTCallMediaStats *)stats
                         sendBlock:(OCTCallAudioSendBlock)sendBlock
{
    self = [super init];
    if (! self) {
        return nil;
    }

    _sampleRate = sampleRate;
    _chunkFrames = MAX((int32_t)1, (int32_t)(sampleRate / 50.0));
    _maxPendingChunks = kOCTCallAudioMaxPendingChunks;
    _sendBlock = [sendBlock copy];
    _stats = stats;
    atomic_init(&_stopped, false);

    int32_t ringBytes = MAX((int32_t)(sampleRate * kOCTCallAudioRingSeconds) * (int32_t)sizeof(SInt16),
                            _chunkFrames * (int32_t)sizeof(SInt16) * (int32_t)(kOCTCallAudioMaxPendingChunks + 1));
    _ringReady = TPCircularBufferInit(&_ring, ringBytes);

    dispatch_queue_attr_t attr = dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL,
                                                                         QOS_CLASS_USER_INTERACTIVE, 0);
    _queue = dispatch_queue_create("me.khandaq.objcTox.CallAudioSend", attr);
    _wake = dispatch_source_create(DISPATCH_SOURCE_TYPE_DATA_ADD, 0, 0, _queue);

    __weak OCTCallAudioSender *weakSelf = self;
    dispatch_source_set_event_handler(_wake, ^{
        [weakSelf drain];
    });
    dispatch_resume(_wake);

    return self;
}

- (void)dealloc
{
    dispatch_source_cancel(_wake);
    if (_ringReady) {
        TPCircularBufferCleanup(&_ring);
    }
}

void OCTCallAudioSenderPush(OCTCallAudioSender *__unsafe_unretained sender, const SInt16 *pcm, UInt32 frames)
{
    if ((sender == nil) || (pcm == NULL) || (frames == 0) || (! sender->_ringReady) ||
        atomic_load_explicit(&sender->_stopped, memory_order_relaxed)) {
        return;
    }

    int32_t bytes = (int32_t)(frames * sizeof(SInt16));
    if (! TPCircularBufferProduceBytes(&sender->_ring, pcm, bytes)) {
        int32_t chunkBytes = sender->_chunkFrames * (int32_t)sizeof(SInt16);
        OCTCallMediaStatsAdd(sender->_stats, OCTCallMediaCounterAudioDroppedStale,
                             (uint32_t)MAX((int32_t)1, bytes / chunkBytes));
    }
    // Wakes the queue: an atomic add and a wake-up request on a source made beforehand, nothing allocated.
    dispatch_source_merge_data(sender->_wake, 1);
}

- (void)pushPCM:(const SInt16 *)pcm frames:(UInt32)frames
{
    OCTCallAudioSenderPush(self, pcm, frames);
}

- (void)drainNow
{
    dispatch_sync(_queue, ^{
        [self drain];
    });
}

- (void)stop
{
    atomic_store_explicit(&_stopped, true, memory_order_relaxed);
    dispatch_async(_queue, ^{
        [self drain];
    });
}

// On _queue.
- (void)drain
{
    if (! _ringReady) {
        return;
    }

    const int32_t chunkBytes = _chunkFrames * (int32_t)sizeof(SInt16);

    if (atomic_load_explicit(&_stopped, memory_order_relaxed)) {
        TPCircularBufferClear(&_ring);
        return;
    }

    while (YES) {
        int32_t available = 0;
        SInt16 *tail = TPCircularBufferTail(&_ring, &available);
        int32_t chunks = available / chunkBytes;
        if ((tail == NULL) || (chunks == 0)) {
            return;
        }

        if ((NSUInteger)chunks > _maxPendingChunks) {
            // Fell behind: the oldest chunks go, the newest 200 ms are sent.
            int32_t stale = chunks - (int32_t)_maxPendingChunks;
            TPCircularBufferConsume(&_ring, stale * chunkBytes);
            OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterAudioDroppedStale, (uint32_t)stale);
            _headWasBusy = NO;
            continue;
        }

        OCTCallAudioSendBlock send = _sendBlock;
        const int32_t frames = _chunkFrames;
        const double rate = _sampleRate;
        __block OCTCallMediaSendResult result = OCTCallMediaSendResultFailed;
        NSUInteger attempts = [OCTToxAV attemptWhileBusy:^BOOL {
            result = send(tail, frames, rate);
            return result == OCTCallMediaSendResultBusy;
        } maxAttempts:kOCTCallAudioSendAttempts pauseMicroseconds:kOCTCallAudioSendRetryPauseUs];

        if (result == OCTCallMediaSendResultBusy) {
            // Still busy: the chunk stays first in line.
            _headWasBusy = YES;
            [self scheduleRetry];
            return;
        }

        if (result == OCTCallMediaSendResultSent) {
            OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterAudioSent, 1);
            if (_headWasBusy || (attempts > 1)) {
                OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterAudioSentAfterBusy, 1);
            }
        }
        else if (result == OCTCallMediaSendResultFailed) {
            OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterAudioFailed, 1);
        }
        _headWasBusy = NO;
        TPCircularBufferConsume(&_ring, chunkBytes);
    }
}

// On _queue.
- (void)scheduleRetry
{
    if (_retryScheduled) {
        return;
    }
    _retryScheduled = YES;
    __weak OCTCallAudioSender *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, kOCTCallAudioRetryDelayNs), _queue, ^{
        OCTCallAudioSender *strongSelf = weakSelf;
        if (! strongSelf) {
            return;
        }
        strongSelf->_retryScheduled = NO;
        [strongSelf drain];
    });
}

@end
