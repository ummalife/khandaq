// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (docs/NETWORK.md C6, GRP-32): the long catch-up of a public group's history, its rules apart from the packets
 * and the profile. A member back after more than 130 minutes asks two members at a time for the signed rows it missed,
 * up to a day back (rule 35); a member serves them newest first (rule 36); a row of the history older than 200 minutes
 * is taken back to a day and 5 minutes when its author's signature proves it (rule 38).
 *
 * Pure; GroupLongCatchUpTests runs the catchup-* cases of ngc_histsync_vectors.py against it. The same rules as
 * Android's NgcHistoryCatchUp.java.
 */

/// A row of the history is taken up to this age in seconds, as before the catch-up (rule 38).
FOUNDATION_EXPORT const uint64_t kOCTNgcHistoryCatchUpTakenSeconds;
/// A row older than that is taken up to this age, when its author's signature proves it.
FOUNDATION_EXPORT const uint64_t kOCTNgcHistoryCatchUpProvedTakenSeconds;
/// A row ahead of the clock is taken up to this many seconds ahead, proved or not.
FOUNDATION_EXPORT const uint64_t kOCTNgcHistoryCatchUpAheadSeconds;

/// What the age of a row of the history does to it (rule 38).
typedef NS_ENUM(NSInteger, OCTNgcHistoryCatchUpAge) {
    /// Too old, or too far ahead of the clock: dropped.
    OCTNgcHistoryCatchUpAgeDropped = 0,
    /// Within the 200 minutes: taken as before.
    OCTNgcHistoryCatchUpAgeTaken = 1,
    /// Older, up to a day and 5 minutes: taken only when its author's signature proves it (a 01 02 whose 02 02 verified
    /// before it, a 02 53 whose signature verifies).
    OCTNgcHistoryCatchUpAgeProved = 2,
};

@interface OCTNgcHistoryCatchUp : NSObject

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/// What the age of a row of the history at `timestamp` does to it at `now` (both Unix seconds).
+ (OCTNgcHistoryCatchUpAge)ageOfRowAt:(uint64_t)timestamp now:(uint64_t)now NS_SWIFT_NAME(age(ofRowAt:now:));

@end

NS_ASSUME_NONNULL_END
