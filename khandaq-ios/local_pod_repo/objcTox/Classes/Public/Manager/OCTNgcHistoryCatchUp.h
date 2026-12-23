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

/// What a server makes of a request for the history that is none (+sinceOfRequest:now:).
FOUNDATION_EXPORT const int64_t kOCTNgcHistoryCatchUpNoRequest;
/// Of the plain request: the 130 minutes alone.
FOUNDATION_EXPORT const int64_t kOCTNgcHistoryCatchUpPlain;
/// How long after a long part to a member the next one goes (rule 36).
FOUNDATION_EXPORT const NSTimeInterval kOCTNgcHistoryCatchUpLongPartGap;
/// The members whose last long part a server keeps the time of.
FOUNDATION_EXPORT const NSUInteger kOCTNgcHistoryCatchUpTrackedMembers;
/// The texts of a long part, and the bytes of their 01 02 and 02 02 (rule 36).
FOUNDATION_EXPORT const NSUInteger kOCTNgcHistoryCatchUpLongRows;
FOUNDATION_EXPORT const NSUInteger kOCTNgcHistoryCatchUpLongBytes;
/// The rows a server reads for a long part, newest first: 4 times its texts, for them and the rows its checks leave
/// out (unsigned, edited, the asker's own). Of a busier day the rows before them do not go (rule 36, known).
FOUNDATION_EXPORT const NSUInteger kOCTNgcHistoryCatchUpLongPartRead;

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

/**
 * What a server makes of a request for the history at `now` (Unix seconds, rule 35): kOCTNgcHistoryCatchUpNoRequest,
 * kOCTNgcHistoryCatchUpPlain, or the since of its long form in Unix seconds. Exactly 16 bytes are the long form, any
 * other length from 8 on the plain one, as old servers read it. since is unsigned: one after `now` asks for nothing
 * older, the plain form; one more than a day back counts as a day back.
 */
+ (int64_t)sinceOfRequest:(NSData *)data now:(uint64_t)now NS_SWIFT_NAME(since(ofRequest:now:));

/**
 * Whether a serve that last went at `last` (Unix seconds; nil: never) goes again at `now`, `gap` seconds after it. A
 * last time ahead of the clock, as after the clock was put back, holds nothing back.
 */
+ (BOOL)isDueAfter:(nullable NSNumber *)last gap:(NSTimeInterval)gap now:(NSTimeInterval)now
    NS_SWIFT_NAME(isDue(after:gap:now:));

/**
 * Claims the long part of a serve to `member` at `now` (rule 36): 30 minutes after the last one to it, whose time
 * `longParts` keeps by member. The map is never cleared, which would give every member in it another long part at
 * once: when it holds kOCTNgcHistoryCatchUpTrackedMembers members, the ones whose 30 minutes are over make room, and
 * while none are, a member not in it gets none.
 */
+ (BOOL)claimLongPartOfMember:(NSString *)member
                          now:(NSTimeInterval)now
                    longParts:(NSMutableDictionary<NSString *, NSNumber *> *)longParts
    NS_SWIFT_NAME(claimLongPart(of:now:longParts:));

/// The author's key in the group a history text (01 02) names, upper case; nil for a packet of another kind.
+ (nullable NSString *)authorOfHistoryText:(nullable NSData *)packet;

@end

/**
 * The long part of one serve to one member (rule 36), its texts offered newest first: those dated after the later of
 * since and the time this device first saw the member, and 130 minutes old or older; never the member's own, an edited
 * one, or one the serve does not send (private, second-hand, ending); only with its 02 02, at most 500 texts and 512
 * KiB of their 01 02 and 02 02: the texts stop at the first that would pass either. iOS serves no record of a file
 * (02 53) yet: a long part of iOS holds texts alone.
 */
@interface OCTNgcHistoryLongPart : NSObject

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/**
 * The long part to the member `askerPubHex` of a long request from `since` at `now` (Unix seconds), whom this device
 * first saw online in the group at `firstSeen` (0 or less: never).
 */
- (instancetype)initWithAskerPubHex:(nullable NSString *)askerPubHex
                              since:(uint64_t)since
                                now:(NSTimeInterval)now
                          firstSeen:(NSTimeInterval)firstSeen NS_DESIGNATED_INITIALIZER;

@property (nonatomic, copy, readonly, nullable) NSString *askerPubHex;
@property (nonatomic, assign, readonly) NSTimeInterval now;

/// Whether a row can be in it: NO for a member never seen, or no time between the later of since and its first sight
/// and the 130 minutes. A serve reads no row then.
@property (nonatomic, assign, readonly) BOOL readsRows;
/// Its rows are dated after this, the later of since and the first sight (Unix seconds) ...
@property (nonatomic, assign, readonly) NSTimeInterval after;
/// ... and at this or before: 130 minutes before `now`.
@property (nonatomic, assign, readonly) NSTimeInterval until;

/// Whether its texts are full: no later one goes.
@property (nonatomic, assign, readonly) BOOL full;
/// The texts it took, and the bytes of their 01 02 and 02 02.
@property (nonatomic, assign, readonly) NSUInteger texts;
@property (nonatomic, assign, readonly) NSUInteger bytes;

/**
 * The next newest text of the group, dated `timestamp`, by `authorPubHex`: whether it goes. `served`: a serve sends it
 * at all (not private, a system line, waiting, restored or second-hand, and not ending in 60 s or less); `signedCopy`:
 * its 02 02 goes before it; `bytes`: of its 01 02 and 02 02.
 */
- (BOOL)takesTextAt:(NSTimeInterval)timestamp
       authorPubHex:(nullable NSString *)authorPubHex
             served:(BOOL)served
             edited:(BOOL)edited
         signedCopy:(BOOL)signedCopy
              bytes:(NSUInteger)bytes
    NS_SWIFT_NAME(takesText(at:author:served:edited:signedCopy:bytes:));

@end

NS_ASSUME_NONNULL_END
