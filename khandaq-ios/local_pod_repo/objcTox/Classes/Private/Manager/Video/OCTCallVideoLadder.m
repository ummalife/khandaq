// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallVideoLadder.h"

static const int64_t kOCTLadderKbpsFor1080 = 1500;
static const int64_t kOCTLadderKbpsFor720 = 600;
static const int64_t kOCTLadderUpMarginPercent = 20;
static const int64_t kOCTLadderUpHoldMs = 10000;
static const int64_t kOCTLadderSlowEncodeMs = 40;
enum {
    kOCTLadderEncodesMeasured = 30,
    kOCTLadderRungCount = 3,
};
/// The rungs, highest first.
static const NSInteger kOCTLadderRungs[kOCTLadderRungCount] = {1080, 720, 480};

@interface OCTCallVideoLadder ()
{
    NSInteger _current;
    NSInteger _encodeCap;
    int64_t _aboveSince;
    int64_t _encodes[kOCTLadderEncodesMeasured];
    NSInteger _encodeCount;
    NSInteger _encodeNext;
    int64_t _encodeSum;
}
@end

@implementation OCTCallVideoLadder

+ (int64_t)kbpsFor1080
{
    return kOCTLadderKbpsFor1080;
}

+ (int64_t)kbpsFor720
{
    return kOCTLadderKbpsFor720;
}

+ (int64_t)upMarginPercent
{
    return kOCTLadderUpMarginPercent;
}

+ (int64_t)upHoldMs
{
    return kOCTLadderUpHoldMs;
}

+ (int64_t)slowEncodeMs
{
    return kOCTLadderSlowEncodeMs;
}

+ (NSInteger)encodesMeasured
{
    return kOCTLadderEncodesMeasured;
}

- (instancetype)init
{
    self = [super init];
    if (! self) {
        return nil;
    }
    [self resetLocked];
    return self;
}

#pragma mark - The rungs

+ (NSInteger)rungForKbps:(int64_t)kbps
{
    if (kbps < kOCTLadderKbpsFor720) {
        return 480;
    }
    return (kbps < kOCTLadderKbpsFor1080) ? 720 : 1080;
}

+ (int64_t)upKbpsForRung:(NSInteger)rung
{
    const int64_t threshold = (rung >= 1080) ? kOCTLadderKbpsFor1080 : kOCTLadderKbpsFor720;
    return threshold * (100 + kOCTLadderUpMarginPercent) / 100;
}

+ (CGSize)sizeForWidth:(NSInteger)width height:(NSInteger)height shortSide:(NSInteger)shortSide
{
    const NSInteger side = MIN(width, height);
    if ((shortSide <= 0) || (shortSide >= side)) {
        return CGSizeMake(width, height);
    }
    const NSInteger longSide = MAX(width, height);
    // As Android works it out, in float: the long side for `shortSide`, to the nearest 16.
    const float sixteens = (float)longSide * (float)shortSide / (float)side / 16.0f;
    const NSInteger scaled = MAX(16, (NSInteger)floorf(sixteens + 0.5f) * 16);
    return (width >= height) ? CGSizeMake(scaled, shortSide) : CGSizeMake(shortSide, scaled);
}

static BOOL OCTLadderIsRung(NSInteger side)
{
    for (NSInteger i = 0; i < kOCTLadderRungCount; i++) {
        if (kOCTLadderRungs[i] == side) {
            return YES;
        }
    }
    return NO;
}

/// The highest rung a frame of `side` lines gives; `side` itself under the lowest.
static NSInteger OCTLadderTop(NSInteger side)
{
    for (NSInteger i = 0; i < kOCTLadderRungCount; i++) {
        if (side >= kOCTLadderRungs[i]) {
            return kOCTLadderRungs[i];
        }
    }
    return side;
}

/// The rung over `rung`; 0 over the highest or over a size that is no rung.
static NSInteger OCTLadderAbove(NSInteger rung)
{
    for (NSInteger i = kOCTLadderRungCount - 1; i > 0; i--) {
        if (kOCTLadderRungs[i] == rung) {
            return kOCTLadderRungs[i - 1];
        }
    }
    return 0;
}

/// The rung under `rung`; 0 under the lowest or under a size that is no rung.
static NSInteger OCTLadderBelow(NSInteger rung)
{
    for (NSInteger i = 0; i < kOCTLadderRungCount - 1; i++) {
        if (kOCTLadderRungs[i] == rung) {
            return kOCTLadderRungs[i + 1];
        }
    }
    return 0;
}

#pragma mark - A call

- (NSInteger)shortSideForFrameShortSide:(NSInteger)frameShortSide kbps:(int64_t)kbps nowMs:(int64_t)nowMs
{
    @synchronized(self) {
        const NSInteger top = MIN(OCTLadderTop(frameShortSide), _encodeCap);
        const NSInteger wanted = MIN(top, [OCTCallVideoLadder rungForKbps:kbps]);
        if ((_current == 0) || (wanted < _current) || (! OCTLadderIsRung(_current) && (_current < top))) {
            [self stepLocked:wanted];
            return _current;
        }
        const NSInteger next = OCTLadderAbove(_current);
        if ((next == 0) || (next > top) || (kbps < [OCTCallVideoLadder upKbpsForRung:next])) {
            _aboveSince = -1;
            return _current;
        }
        if (_aboveSince < 0) {
            _aboveSince = nowMs;
        }
        else if ((nowMs - _aboveSince) >= kOCTLadderUpHoldMs) {
            [self stepLocked:next];
        }
        return _current;
    }
}

- (void)encoded:(int64_t)ms
{
    @synchronized(self) {
        if (_current == 0) {
            return;
        }
        _encodeSum += ms - _encodes[_encodeNext];
        _encodes[_encodeNext] = ms;
        _encodeNext = (_encodeNext + 1) % kOCTLadderEncodesMeasured;
        if (_encodeCount < kOCTLadderEncodesMeasured) {
            _encodeCount++;
        }
        if ((_encodeCount == kOCTLadderEncodesMeasured)
            && (_encodeSum > kOCTLadderSlowEncodeMs * kOCTLadderEncodesMeasured)) {
            const NSInteger lower = OCTLadderBelow(_current);
            if (lower != 0) {
                _encodeCap = lower;
                [self stepLocked:lower];
            }
            else {
                [self forgetEncodesLocked];
            }
        }
    }
}

- (void)reset
{
    @synchronized(self) {
        [self resetLocked];
    }
}

#pragma mark - Private, under the lock

- (void)resetLocked
{
    _current = 0;
    _encodeCap = NSIntegerMax;
    _aboveSince = -1;
    [self forgetEncodesLocked];
}

- (void)stepLocked:(NSInteger)rung
{
    if (rung != _current) {
        _current = rung;
        [self forgetEncodesLocked];
    }
    _aboveSince = -1;
}

- (void)forgetEncodesLocked
{
    memset(_encodes, 0, sizeof(_encodes));
    _encodeCount = 0;
    _encodeNext = 0;
    _encodeSum = 0;
}

@end
