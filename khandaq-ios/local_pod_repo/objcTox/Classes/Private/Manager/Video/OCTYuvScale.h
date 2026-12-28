// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): a frame of the call's camera made smaller for the ladder
 * (OCTCallVideoLadder), as Android's YuvScale: the camera's NV12 (a plane of luma, then Cb and Cr woven at half the
 * size) written as the three tight planes toxav takes (I420), every pixel the mean of the two by two pixels of the
 * source around its centre, which is close to the mean of all it covers at the steps of the ladder (2/3 and 4/9). The
 * columns and the rows each pixel reads are worked out once for each pair of sizes. Not for more than one thread at a
 * time.
 */
@interface OCTYuvScale : NSObject

/// For each of `to` pixels, the first of the two pixels of `from` around its centre: floor((i + 1/2) * from / to -
/// 1/2), within the line. Nil for sizes it does not take (`from` under 2, `to` under 1 or over `from`).
+ (nullable NSArray<NSNumber *> *)startsFrom:(NSInteger)from to:(NSInteger)to NS_SWIFT_NAME(starts(from:to:));

/**
 * The NV12 frame of `fromWidth` by `fromHeight` (even sides, 4 or more): its luma at `y`, `yRowBytes` a row, its Cb and
 * Cr woven at `cbcr`, `cbcrRowBytes` a row; written at `toWidth` by `toHeight` (even, no larger) into `dstY`, `dstU`
 * and `dstV`, toWidth * toHeight bytes and a quarter of that each. Returns NO and writes nothing for sizes it does not
 * take.
 */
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
    NS_SWIFT_NAME(scale(y:yRowBytes:cbcr:cbcrRowBytes:fromWidth:fromHeight:dstY:dstU:dstV:toWidth:toHeight:));

@end

NS_ASSUME_NONNULL_END
