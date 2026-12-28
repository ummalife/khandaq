// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <CoreGraphics/CoreGraphics.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): the ladder of a call's video, the same numbers on every
 * client (Android's CallVideoLadder). The rate the video is sent at picks the short side of the frames sent, 1080, 720
 * or 480 lines, never above the camera's: below 1500 kbit/s 720, below 600 480. Down is at once and may take two
 * rungs. Up is one rung at a time, only after the rate has stayed at the next rung's threshold and a fifth more for ten
 * seconds; every step, either way, starts those ten seconds again, so a rate that wavers about a threshold does not
 * change the size each time (each change is a new size at the receiver). A mean of more than 40 ms over the last 30
 * encodes takes one rung down for the rest of the call. Any thread: its state is kept under a lock.
 */
@interface OCTCallVideoLadder : NSObject

/// At this rate and above, 1080 lines; below it 720 (kbit/s).
@property (class, nonatomic, readonly) int64_t kbpsFor1080;
/// At this rate and above, 720 lines; below it 480 (kbit/s).
@property (class, nonatomic, readonly) int64_t kbpsFor720;
/// A step up waits for the next rung's threshold and this share more (percent).
@property (class, nonatomic, readonly) int64_t upMarginPercent;
/// And for that rate held this long, counted from the last step (ms).
@property (class, nonatomic, readonly) int64_t upHoldMs;
/// A mean encode over this (ms), over encodesMeasured encodes, is slow.
@property (class, nonatomic, readonly) int64_t slowEncodeMs;
@property (class, nonatomic, readonly) NSInteger encodesMeasured;

/// The rung the rate alone asks for.
+ (NSInteger)rungForKbps:(int64_t)kbps NS_SWIFT_NAME(rung(forKbps:));

/// The rate a step up to `rung` waits for: its threshold and a fifth more.
+ (int64_t)upKbpsForRung:(NSInteger)rung NS_SWIFT_NAME(upKbps(forRung:));

/// The size of a frame of `width` by `height` with `shortSide` lines, its proportions kept and its long side on a
/// multiple of 16; its own size when it has no more lines than that.
+ (CGSize)sizeForWidth:(NSInteger)width height:(NSInteger)height shortSide:(NSInteger)shortSide
    NS_SWIFT_NAME(size(width:height:shortSide:));

/// The lines of the frame about to be sent: `frameShortSide` of the camera, `kbps` the rate the video goes at now,
/// `nowMs` a clock that only goes on.
- (NSInteger)shortSideForFrameShortSide:(NSInteger)frameShortSide kbps:(int64_t)kbps nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(shortSide(frame:kbps:nowMs:));

/// How long the encode of the frame just sent took, ms.
- (void)encoded:(int64_t)ms;

/// A new call, or its video again: the ladder starts afresh.
- (void)reset;

@end

NS_ASSUME_NONNULL_END
