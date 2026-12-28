// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTYuvScale.h"

// KHANDAQ (task 55): not written yet; every answer refuses, so the tests of the scale fail.
@implementation OCTYuvScale

+ (NSArray<NSNumber *> *)startsFrom:(NSInteger)from to:(NSInteger)to
{
    return nil;
}

- (BOOL)scaleY:(const uint8_t *)y
       yRowBytes:(size_t)yRowBytes
            cbcr:(const uint8_t *)cbcr
    cbcrRowBytes:(size_t)cbcrRowBytes
       fromWidth:(NSInteger)fromWidth
      fromHeight:(NSInteger)fromHeight
            dstY:(uint8_t *)dstY
            dstU:(uint8_t *)dstU
            dstV:(uint8_t *)dstV
         toWidth:(NSInteger)toWidth
        toHeight:(NSInteger)toHeight
{
    return NO;
}

@end
