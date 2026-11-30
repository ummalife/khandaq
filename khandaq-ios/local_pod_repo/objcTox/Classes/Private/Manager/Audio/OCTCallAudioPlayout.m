// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallAudioPlayout.h"
#import "TPCircularBuffer.h"

#include <math.h>
#include <stdatomic.h>

// The controller's constants, in ms (sim_playout.py, class Playout, has the same ones; tuned there against Wi-Fi,
// LTE and TCP-relay network profiles).
static const double kOCTPlayoutMarginMs = 10.0;
static const double kOCTPlayoutMinTargetMs = 20.0;
static const double kOCTPlayoutMaxTargetMs = 300.0;
static const double kOCTPlayoutHardCapMs = 500.0;
static const double kOCTPlayoutHoldMs = 10000.0;
static const double kOCTPlayoutDecayMsPerSecond = 5.0;
static const double kOCTPlayoutUnderrunStepMs = 20.0;
static const double kOCTPlayoutStreamPauseMs = 1000.0;
static const double kOCTPlayoutBucketMs = 500.0;
static const double kOCTPlayoutForceAfterMs = 1000.0;
static const double kOCTPlayoutForceExcessFrames = 3.0;
static const double kOCTPlayoutForcedSpacingMs = 100.0;
static const double kOCTPlayoutInsertSpacingMs = 100.0;
static const double kOCTPlayoutShedExcessFrames = 1.0;
// A frame is quiet under -40 dBFS RMS: a pause in speech, what is left of it after the other side's noise
// suppression. Dropping or repeating such a frame is not heard.
static const double kOCTPlayoutQuietRms = 328.0;
// The crossfade over a dropped frame: 5 ms.
static const double kOCTPlayoutCrossfadeSeconds = 0.005;
// The ring: a second at 48 kHz (more at lower rates), twice the hard cap; toxav's frames are at most 120 ms.
static const double kOCTPlayoutRingSeconds = 1.0;
static const double kOCTPlayoutRingRate = 48000.0;
static const int32_t kOCTPlayoutScratchFrames = 8192;

typedef NS_ENUM(NSInteger, OCTPlayoutAction) {
    OCTPlayoutActionWrite,
    OCTPlayoutActionShed,
    OCTPlayoutActionInsert,
};

@implementation OCTCallAudioPlayout
{
    TPCircularBuffer _ring;
    BOOL _ringReady;
    OCTCallMediaStats *_stats;
    SInt16 *_scratch;               // the frame with the crossfade applied
    SInt16 *_shedHead;              // the start of the first frame dropped since the last one written
    int32_t _shedHeadFrames;
    BOOL _crossfadePending;

    // Shared with the render thread.
    atomic_bool _started;           // a frame was queued since the start or the last reset
    atomic_bool _resetPending;      // the producer starts its state over at its next frame...
    _Atomic(uint32_t) _pendingRate; // ...at this rate, Hz
    _Atomic(uint32_t) _underruns;   // render thread only adds
    BOOL _inUnderrun;               // render thread only

    // Producer only.
    BOOL _hasLastArrival;
    double _lastArrival;
    double _deficit;
    double _needPeak;
    double _holdUntil;
    BOOL _hasPeakUpdate;
    double _lastPeakUpdate;
    uint32_t _seenUnderruns;
    BOOL _hasBucket;
    double _bucketStart;
    double _currentMin;
    BOOL _hasPreviousMin;
    double _previousMin;
    BOOL _hasExcessSince;
    double _excessSince;
    double _lastForced;
    double _lastInsert;
}

- (instancetype)initWithSampleRate:(double)sampleRate stats:(OCTCallMediaStats *)stats
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _sampleRate = (sampleRate > 0) ? sampleRate : kOCTPlayoutRingRate;
    _stats = stats;
    const double ringRate = MAX(_sampleRate, kOCTPlayoutRingRate);
    _ringReady = TPCircularBufferInit(&_ring, (int32_t)(ringRate * kOCTPlayoutRingSeconds) * (int32_t)sizeof(SInt16));
    _scratch = calloc(kOCTPlayoutScratchFrames, sizeof(SInt16));
    _shedHead = calloc(kOCTPlayoutScratchFrames, sizeof(SInt16));
    atomic_init(&_started, false);
    atomic_init(&_resetPending, false);
    atomic_init(&_pendingRate, (uint32_t)lrint(_sampleRate));
    atomic_init(&_underruns, 0);
    [self resetControllerState];
    _seenUnderruns = 0;
    return self;
}

- (void)dealloc
{
    if (_ringReady) {
        TPCircularBufferCleanup(&_ring);
    }
    free(_scratch);
    free(_shedHead);
}

#pragma mark - Render (real-time thread)

UInt32 OCTCallAudioPlayoutRender(OCTCallAudioPlayout *__unsafe_unretained playout, SInt16 *output, UInt32 frames)
{
    if ((output == NULL) || (frames == 0)) {
        return 0;
    }
    const UInt32 wanted = frames * (UInt32)sizeof(SInt16);
    UInt32 copied = 0;
    if ((playout != nil) && playout->_ringReady) {
        int32_t available = 0;
        void *tail = TPCircularBufferTail(&playout->_ring, &available);
        if ((tail != NULL) && (available > 0)) {
            copied = MIN((UInt32)available, wanted) & ~(UInt32)1;
            memcpy(output, tail, copied);
            TPCircularBufferConsume(&playout->_ring, (int32_t)copied);
        }
    }
    if (copied < wanted) {
        memset((uint8_t *)output + copied, 0, wanted - copied);
        if ((playout != nil) && atomic_load_explicit(&playout->_started, memory_order_relaxed)) {
            if (! playout->_inUnderrun) {
                playout->_inUnderrun = YES;
                atomic_fetch_add_explicit(&playout->_underruns, 1, memory_order_relaxed);
            }
        }
    }
    else if (playout != nil) {
        playout->_inUnderrun = NO;
    }
    return copied / (UInt32)sizeof(SInt16);
}

- (UInt32)renderInto:(SInt16 *)output frames:(UInt32)frames
{
    return OCTCallAudioPlayoutRender(self, output, frames);
}

#pragma mark - Reset

- (void)resetWithSampleRate:(double)sampleRate
{
    if (sampleRate > 0) {
        atomic_store_explicit(&_pendingRate, (uint32_t)lrint(sampleRate), memory_order_relaxed);
    }
    if (_ringReady) {
        // The consumer's operation: safe while the render callback is stopped, whatever the producer does.
        TPCircularBufferClear(&_ring);
    }
    _inUnderrun = NO;
    atomic_store_explicit(&_started, false, memory_order_relaxed);
    atomic_store_explicit(&_resetPending, true, memory_order_release);
}

// Producer only.
- (void)resetControllerState
{
    _hasLastArrival = NO;
    _lastArrival = 0;
    _deficit = 0;
    _needPeak = 0;
    _holdUntil = 0;
    _hasPeakUpdate = NO;
    _lastPeakUpdate = 0;
    _seenUnderruns = atomic_load_explicit(&_underruns, memory_order_relaxed);
    _hasBucket = NO;
    _bucketStart = 0;
    _currentMin = INFINITY;
    _hasPreviousMin = NO;
    _previousMin = INFINITY;
    _hasExcessSince = NO;
    _excessSince = 0;
    _lastForced = -1e9;
    _lastInsert = -1e9;
    _crossfadePending = NO;
    _targetMs = kOCTPlayoutMinTargetMs;
}

#pragma mark - Producer

- (double)depthMs
{
    if (! _ringReady) {
        return 0;
    }
    int32_t space = 0;
    TPCircularBufferHead(&_ring, &space);
    int32_t queuedBytes = MAX(0, _ring.length - space);
    return (double)queuedBytes / (double)sizeof(SInt16) * 1000.0 / _sampleRate;
}

- (uint32_t)underrunEpisodes
{
    return atomic_load_explicit(&_underruns, memory_order_relaxed);
}

static BOOL OCTPlayoutIsQuiet(const SInt16 *pcm, int32_t frames)
{
    int64_t sum = 0;
    for (int32_t i = 0; i < frames; i++) {
        sum += (int64_t)pcm[i] * (int64_t)pcm[i];
    }
    return sqrt((double)sum / (double)frames) < kOCTPlayoutQuietRms;
}

- (void)enqueuePCM:(const SInt16 *)pcm frames:(int32_t)frames at:(NSTimeInterval)nowSeconds
{
    if ((pcm == NULL) || (frames <= 0) || (! _ringReady)) {
        return;
    }
    if (atomic_exchange_explicit(&_resetPending, false, memory_order_acquire)) {
        _sampleRate = (double)atomic_load_explicit(&_pendingRate, memory_order_relaxed);
        [self resetControllerState];
    }

    const double now = nowSeconds * 1000.0;
    const double frameMs = (double)frames * 1000.0 / _sampleRate;
    const double depth = self.depthMs;
    const BOOL quiet = OCTPlayoutIsQuiet(pcm, frames);
    const BOOL started = atomic_load_explicit(&_started, memory_order_relaxed);

    // 1. Jitter: the Lindley deficit of the arrivals against the frame clock. A pause of a second or more is a
    //    stream that stopped and started again (muted, on hold), not jitter.
    if (_hasLastArrival) {
        const double gap = now - _lastArrival;
        if (gap >= kOCTPlayoutStreamPauseMs) {
            _deficit = 0;
        }
        else {
            _deficit = MIN(kOCTPlayoutMaxTargetMs, MAX(0.0, _deficit + gap - frameMs));
        }
    }
    _lastArrival = now;
    _hasLastArrival = YES;

    // 2. The need: the peak deficit, held, then let down; each time the speaker ran dry adds a step.
    if (! _hasPeakUpdate) {
        _lastPeakUpdate = now;
        _hasPeakUpdate = YES;
    }
    const double sinceUpdate = now - _lastPeakUpdate;
    _lastPeakUpdate = now;
    if (_deficit >= _needPeak) {
        _needPeak = _deficit;
        _holdUntil = now + kOCTPlayoutHoldMs;
    }
    else if (now > _holdUntil) {
        _needPeak = MAX(_deficit, _needPeak - kOCTPlayoutDecayMsPerSecond * sinceUpdate / 1000.0);
    }
    const uint32_t underruns = atomic_load_explicit(&_underruns, memory_order_relaxed);
    if (underruns != _seenUnderruns) {
        const uint32_t fresh = underruns - _seenUnderruns;
        _needPeak = MIN(kOCTPlayoutMaxTargetMs, _needPeak + kOCTPlayoutUnderrunStepMs * fresh);
        _holdUntil = now + kOCTPlayoutHoldMs;
        _seenUnderruns = underruns;
        OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterPlayoutUnderruns, fresh);
    }
    const double target = MIN(kOCTPlayoutMaxTargetMs, MAX(kOCTPlayoutMinTargetMs, _needPeak + kOCTPlayoutMarginMs));
    _targetMs = target;

    // 3. The trough: the lowest depth seen before an arrival over the last one or two buckets.
    if (! _hasBucket) {
        _bucketStart = now;
        _hasBucket = YES;
    }
    if (now - _bucketStart >= kOCTPlayoutBucketMs) {
        _previousMin = _currentMin;
        _hasPreviousMin = YES;
        _currentMin = INFINITY;
        _bucketStart = now;
    }
    _currentMin = MIN(_currentMin, depth);

    OCTPlayoutAction action = OCTPlayoutActionWrite;
    BOOL forcedShed = NO;
    if (started && (depth >= kOCTPlayoutHardCapMs)) {
        action = OCTPlayoutActionShed;
        forcedShed = ! quiet;
    }
    else if (started && _hasPreviousMin) {
        const double trough = MIN(_currentMin, _previousMin);
        const double excess = trough - target;
        if (excess >= kOCTPlayoutShedExcessFrames * frameMs) {
            if (! _hasExcessSince) {
                _excessSince = now;
                _hasExcessSince = YES;
            }
            const BOOL forced = ((excess >= kOCTPlayoutForceExcessFrames * frameMs) ||
                                 (now - _excessSince >= kOCTPlayoutForceAfterMs)) &&
                                (now - _lastForced >= kOCTPlayoutForcedSpacingMs);
            if (quiet || forced) {
                action = OCTPlayoutActionShed;
                if (! quiet) {
                    forcedShed = YES;
                    _lastForced = now;
                }
            }
        }
        else {
            _hasExcessSince = NO;
            if ((target - trough >= frameMs) && quiet && (now - _lastInsert >= kOCTPlayoutInsertSpacingMs)) {
                action = OCTPlayoutActionInsert;
                _lastInsert = now;
            }
        }
    }

    OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterAudioReceived, 1);

    if (action == OCTPlayoutActionShed) {
        _shedFrames++;
        OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterPlayoutShed, 1);
        if (forcedShed) {
            _forcedShedFrames++;
            OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterPlayoutForcedShed, 1);
        }
        _currentMin -= frameMs;
        if (_hasPreviousMin) {
            _previousMin -= frameMs;
        }
        if (! _crossfadePending) {
            // What would have followed the last frame written: the next one written fades in from it.
            _shedHeadFrames = MIN(frames, MIN(kOCTPlayoutScratchFrames,
                                              (int32_t)(_sampleRate * kOCTPlayoutCrossfadeSeconds)));
            memcpy(_shedHead, pcm, (size_t)_shedHeadFrames * sizeof(SInt16));
            _crossfadePending = YES;
        }
        [self publishGauges:target];
        return;
    }

    [self writeFrame:pcm frames:frames];
    atomic_store_explicit(&_started, true, memory_order_relaxed);

    if (action == OCTPlayoutActionInsert) {
        _insertedFrames++;
        OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterPlayoutInserted, 1);
        [self writeFrame:pcm frames:frames];
        _currentMin += frameMs;
        if (_hasPreviousMin) {
            _previousMin += frameMs;
        }
    }
    [self publishGauges:target];
}

- (void)writeFrame:(const SInt16 *)pcm frames:(int32_t)frames
{
    const SInt16 *source = pcm;
    if (_crossfadePending && (frames <= kOCTPlayoutScratchFrames)) {
        memcpy(_scratch, pcm, (size_t)frames * sizeof(SInt16));
        const int32_t fade = MIN(_shedHeadFrames, frames);
        for (int32_t i = 0; i < fade; i++) {
            const double w = (double)(i + 1) / (double)(fade + 1);
            _scratch[i] = (SInt16)lrint((1.0 - w) * _shedHead[i] + w * pcm[i]);
        }
        source = _scratch;
    }
    _crossfadePending = NO;
    if (! TPCircularBufferProduceBytes(&_ring, source, frames * (int32_t)sizeof(SInt16))) {
        // Only past the hard cap, which sheds first: counted as a frame dropped whatever it held.
        _shedFrames++;
        _forcedShedFrames++;
        OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterPlayoutShed, 1);
        OCTCallMediaStatsAdd(_stats, OCTCallMediaCounterPlayoutForcedShed, 1);
    }
}

- (void)publishGauges:(double)target
{
    OCTCallMediaStatsSet(_stats, OCTCallMediaCounterPlayoutTargetMs, (uint32_t)lrint(target));
    OCTCallMediaStatsSet(_stats, OCTCallMediaCounterPlayoutDepthMs, (uint32_t)lrint(self.depthMs));
}

@end
