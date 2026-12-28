// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallVideoLadder.h"

// KHANDAQ (task 55): not written yet; every answer refuses, so the tests of the ladder fail.
@implementation OCTCallVideoLadder

+ (int64_t)kbpsFor1080
{
    return 0;
}

+ (int64_t)kbpsFor720
{
    return 0;
}

+ (int64_t)upMarginPercent
{
    return 0;
}

+ (int64_t)upHoldMs
{
    return 0;
}

+ (int64_t)slowEncodeMs
{
    return 0;
}

+ (NSInteger)encodesMeasured
{
    return 0;
}

+ (NSInteger)rungForKbps:(int64_t)kbps
{
    return 0;
}

+ (int64_t)upKbpsForRung:(NSInteger)rung
{
    return 0;
}

+ (CGSize)sizeForWidth:(NSInteger)width height:(NSInteger)height shortSide:(NSInteger)shortSide
{
    return CGSizeZero;
}

- (NSInteger)shortSideForFrameShortSide:(NSInteger)frameShortSide kbps:(int64_t)kbps nowMs:(int64_t)nowMs
{
    return 0;
}

- (void)encoded:(int64_t)ms
{
}

- (void)reset
{
}

@end
