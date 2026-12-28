// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcFileStops.h"

const NSUInteger kOCTNgcFileStopsFilesMost = 64;
const NSUInteger kOCTNgcFileStopsMembersMost = 512;
const NSUInteger kOCTNgcFileStopsAnswersMost = 256;
const uint64_t kOCTNgcFileStopsAnswerGapMs = 5000;

// KHANDAQ (MED-16): red before the change that follows: the API the tests name, no behaviour.
@implementation OCTNgcFileStops

- (BOOL)stopFile:(nullable NSString *)file member:(nullable NSString *)member
{
    return NO;
}

- (BOOL)asksFile:(nullable NSString *)file member:(nullable NSString *)member
{
    return NO;
}

- (BOOL)hasFile:(nullable NSString *)file member:(nullable NSString *)member
{
    return NO;
}

- (BOOL)anyOfFile:(nullable NSString *)file
{
    return NO;
}

- (BOOL)mayAnswerFile:(nullable NSString *)file member:(nullable NSString *)member atMs:(uint64_t)nowMs
{
    return NO;
}

@end
