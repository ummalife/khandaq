// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// The most files whose STOPs are kept: past it the least used goes.
FOUNDATION_EXPORT const NSUInteger kOCTNgcFileStopsFilesMost;
/// The most members a file keeps the STOPs of.
FOUNDATION_EXPORT const NSUInteger kOCTNgcFileStopsMembersMost;
/// The most answers kept: past it the least used goes.
FOUNDATION_EXPORT const NSUInteger kOCTNgcFileStopsAnswersMost;
/// The least time between two answers to a BEGIN of one file from one member, in ms.
FOUNDATION_EXPORT const uint64_t kOCTNgcFileStopsAnswerGapMs;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the STOPs (0x15) of group files, in memory, as Android's
 * NgcFileStops.
 *
 * A sender keeps the members that stopped a file it sends: its sends of the file go to them no more, until they ask
 * for it again. A receiver keeps when it last answered a BEGIN of a file stopped or deleted here, so that it answers
 * once in kOCTNgcFileStopsAnswerGapMs by file and sender. A file is keyed by its group and message, a member by its
 * key, the case of either playing no part.
 *
 * All of it is bounded: past kOCTNgcFileStopsFilesMost files the least used goes, a file keeps the STOPs of
 * kOCTNgcFileStopsMembersMost members at most, and the answers are kOCTNgcFileStopsAnswersMost at most. Each look at a
 * file counts as a use. Thread-safe.
 */
@interface OCTNgcFileStops : NSObject

/// The member stopped the file: YES when it had not. Nothing is kept of no file, no member, or past the most.
- (BOOL)stopFile:(nullable NSString *)file member:(nullable NSString *)member NS_SWIFT_NAME(stop(file:member:));

/// The member asks for the file again: its STOP goes. YES when it had stopped it.
- (BOOL)asksFile:(nullable NSString *)file member:(nullable NSString *)member NS_SWIFT_NAME(asks(file:member:));

/// Whether the member stopped the file.
- (BOOL)hasFile:(nullable NSString *)file member:(nullable NSString *)member NS_SWIFT_NAME(has(file:member:));

/// Whether any member stopped the file.
- (BOOL)anyOfFile:(nullable NSString *)file NS_SWIFT_NAME(hasAny(file:));

/**
 * Whether a BEGIN of the file stopped or deleted here, from the member, is answered at `nowMs`: once in
 * kOCTNgcFileStopsAnswerGapMs by file and member. An answer given counts from then on.
 */
- (BOOL)mayAnswerFile:(nullable NSString *)file member:(nullable NSString *)member atMs:(uint64_t)nowMs
    NS_SWIFT_NAME(mayAnswer(file:member:atMs:));

@end

NS_ASSUME_NONNULL_END
