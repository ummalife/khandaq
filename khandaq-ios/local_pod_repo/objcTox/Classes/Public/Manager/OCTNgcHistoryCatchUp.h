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
 * The rules are pure; the client (OCTNgcHistoryCatchUpClient) keeps the catch-ups this device asks for, through a
 * device of its own. GroupLongCatchUpTests runs the catchup-* cases of ngc_histsync_vectors.py against them. The same
 * rules as Android's NgcHistoryCatchUp.java, and the client as its NgcHistoryCatchUpClient.java.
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
/// A client starts a catch-up of a group at most once in this time (rule 35).
FOUNDATION_EXPORT const NSTimeInterval kOCTNgcHistoryCatchUpGap;
/// How long after a request for the history a client looks whether to start one: the members that came with it are
/// listed by then, and the requests meanwhile are looked at once.
FOUNDATION_EXPORT const NSTimeInterval kOCTNgcHistoryCatchUpStartDelay;
/// How long a client waits for an answer from the pair it asked before it asks the next.
FOUNDATION_EXPORT const NSTimeInterval kOCTNgcHistoryCatchUpAskWait;
/// KHANDAQ (docs/NETWORK.md rule 74): how old in seconds a client's newest row in a private group was as it read it
/// before it asks there: a member that hears nothing from another for 58 s stops sending to it (rule 73).
FOUNDATION_EXPORT const NSTimeInterval kOCTNgcHistoryCatchUpPrivateAbsence;
/// KHANDAQ (rule 74): how long in seconds a member asked in a private group may serve after the request to it or the
/// last row taken from it.
FOUNDATION_EXPORT const NSTimeInterval kOCTNgcHistoryCatchUpPrivateTakeWait;

/// How a catch-up of a group ended (rule 35).
typedef NS_ENUM(NSInteger, OCTNgcHistoryCatchUpEnd) {
    /// Going on.
    OCTNgcHistoryCatchUpEndAsking = 0,
    /// A row older than 130 minutes, its author's signature proving it, came from a member it asked; in a private group
    /// the first row taken from a member it asked, whatever its age (rule 74).
    OCTNgcHistoryCatchUpEndAnswered = 1,
    /// Three pairs were asked.
    OCTNgcHistoryCatchUpEndThreePairs = 2,
    /// No member online whose key is known was left to ask.
    OCTNgcHistoryCatchUpEndNoOneLeft = 3,
};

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

/// The long request (rule 35): magic(6) | 01 | 01 | since(8, big-endian Unix seconds).
+ (NSData *)longRequestWithSince:(uint64_t)since NS_SWIFT_NAME(longRequest(since:));

/**
 * The since of a client's long request in a group (rule 35), in Unix seconds, or kOCTNgcHistoryCatchUpPlain: the time
 * of its newest row there (`newest`, 0 or less for none) when it is more than 130 minutes old at `now`, less 5 minutes,
 * at most a day back.
 */
+ (int64_t)sinceOfNewestRowAt:(NSTimeInterval)newest now:(NSTimeInterval)now NS_SWIFT_NAME(since(newestRowAt:now:));

/**
 * Whether a client starts a catch-up of a group for `since` at `now` (rule 35): once in 30 minutes after the last one
 * it started there (`lastStart`, nil for none; one ahead of the clock holds nothing back), and once a run for one since
 * (`sincesRun`): in a group nobody wrote in, the newest row stays, and since with it.
 */
+ (BOOL)mayStartCatchUpFrom:(int64_t)since
                  lastStart:(nullable NSNumber *)lastStart
                        now:(NSTimeInterval)now
                  sincesRun:(NSSet<NSNumber *> *)sincesRun
    NS_SWIFT_NAME(mayStartCatchUp(from:lastStart:now:sincesRun:));

/// Whether a row its author's signature proves, dated `timestamp`, answers a catch-up at `now`: past 130 minutes.
+ (BOOL)rowAnswersCatchUpAt:(uint64_t)timestamp now:(uint64_t)now NS_SWIFT_NAME(rowAnswersCatchUp(at:now:));

/**
 * KHANDAQ (docs/NETWORK.md rule 74): the since of a client's long request in a private group, in Unix seconds, or
 * kOCTNgcHistoryCatchUpPlain: the time of its newest row there (`newest`, 0 or less for none) when it was more than
 * 60 s old at `readAt`, the moment the client read it, less 5 minutes, at most a day back. The 130 minutes are no
 * bound here.
 */
+ (int64_t)privateSinceOfNewestRowAt:(NSTimeInterval)newest readAt:(NSTimeInterval)readAt
    NS_SWIFT_NAME(privateSince(newestRowAt:readAt:));

/**
 * KHANDAQ (rule 74): whether a client starts a catch-up of a private group at `now`: once in 30 minutes after the last
 * one it started there (`lastStart`, nil for none; one ahead of the clock holds nothing back), whatever its since:
 * once a run for one since does not hold there, as a member away again from a group nobody wrote in has the same
 * since.
 */
+ (BOOL)mayStartPrivateCatchUpAfter:(nullable NSNumber *)lastStart now:(NSTimeInterval)now
    NS_SWIFT_NAME(mayStartPrivateCatchUp(lastStart:now:));

/**
 * KHANDAQ (rule 74): whether a client takes a row of the history dated `timestamp` in a private group, a 01 02 or its
 * 02 02, from a member its catch-up there asked from `since`: `waited` seconds after the request to that member or the
 * last row taken from it, at most 60, and below 0 when the clock was set back since (not taken); its time from since
 * on and at most 5 minutes ahead of `now` (Unix seconds). A 01 02 is taken only with its 02 02 verified, and no file
 * there.
 */
+ (BOOL)privateTakesRowAt:(uint64_t)timestamp since:(uint64_t)since waited:(NSTimeInterval)waited now:(uint64_t)now
    NS_SWIFT_NAME(privateTakesRow(at:since:waited:now:));

@end

/// What the client of the long catch-up reads and does beyond its state (rule 35): the history sync's, or a test's.
@protocol OCTNgcHistoryCatchUpDevice <NSObject>

/// The clock, Unix seconds.
- (NSTimeInterval)catchUpNow;

/// Whether the group is public: the history is served there.
- (BOOL)catchUpIsPublicGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(catchUpIsPublic(groupNumber:));

/// KHANDAQ (docs/NETWORK.md rule 74): whether the group's privacy reads as private: its long catch-up asks there too.
- (BOOL)catchUpIsPrivateGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(catchUpIsPrivate(groupNumber:));

/// The time of the newest text or file of the group here, of either direction, neither private nor a system line
/// (Unix seconds); 0 for none.
- (NSTimeInterval)catchUpNewestRowOfGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(catchUpNewestRow(groupNumber:));

/// The keys of the members of the group online now, ours left out, in the order toxcore lists them.
- (NSArray<NSString *> *)catchUpOnlineMembersOfGroupNumber:(uint32_t)groupNumber
    NS_SWIFT_NAME(catchUpOnlineMembers(groupNumber:));

/// Whether this device learned the member's history-signing key in the group (OCTNgcHskDirectory).
- (BOOL)catchUpKnowsMember:(NSString *)member inGroupNumber:(uint32_t)groupNumber
    NS_SWIFT_NAME(catchUpKnows(member:groupNumber:));

/// Sends the member the long request from `since`.
- (void)catchUpAskMember:(NSString *)member inGroupNumber:(uint32_t)groupNumber since:(uint64_t)since
    NS_SWIFT_NAME(catchUpAsk(member:groupNumber:since:));

/// A catch-up of the group ended so, after so many pairs.
- (void)catchUpOfGroupNumber:(uint32_t)groupNumber endedWith:(OCTNgcHistoryCatchUpEnd)end pairs:(NSUInteger)pairs
    NS_SWIFT_NAME(catchUpEnded(groupNumber:end:pairs:));

/// Runs `block` on the client's one queue, `delay` seconds on.
- (void)catchUpSchedule:(dispatch_block_t)block after:(NSTimeInterval)delay NS_SWIFT_NAME(catchUpSchedule(_:after:));

@end

/**
 * The client of the long catch-up (rule 35). When this device asks members of a public group for its history and its
 * newest row there as it asks is more than 130 minutes old, it asks two members online whose history-signing key it
 * knows with the long request, and the next two 60 s on while no answer came, three pairs at most; once in 30 minutes
 * for a group, and once a run for one since. A catch-up that finds nobody to ask has not started, and its look keeps
 * the row it read: a later look starts from the older of that row and its own, as the rows the serves of the 130
 * minutes brought in between are newer than the absence; the row kept goes once a catch-up starts (GRP-32). The
 * members it asks got the plain request with the others: within the 20 s of that serve, theirs sends the long part
 * alone (rule 36). A group is kept by its number, as the history sync keeps the rest of a group's state.
 *
 * KHANDAQ (docs/NETWORK.md rule 74): in a private group it asks at the same moments when its newest row there was more
 * than 60 s old as it read it, once in 30 minutes whatever its since; a look that finds nobody to ask keeps the row it
 * read there too. Only a member it asked may serve it there, while 60 s did not pass since the request to that member
 * or the last row taken from it (takesPrivateRowInGroupNumber:from:at:); the first row taken ends the catch-up
 * (privateRowCameInGroupNumber:from:), and the members asked go on.
 *
 * Every call is on the device's one queue (the main thread for the history sync); the device is kept weakly.
 */
@interface OCTNgcHistoryCatchUpClient : NSObject

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

- (instancetype)initWithDevice:(id<OCTNgcHistoryCatchUpDevice>)device NS_DESIGNATED_INITIALIZER;

/**
 * A request for the history goes to a member of the group: the group's newest row is read now, before a member can
 * answer, and whether to start a catch-up from it is looked at 10 s on (GRP-32). The rows the serves of the 130 minutes
 * bring meanwhile are newer than the absence; the requests that come meanwhile read nothing. In a private group the
 * row's age as it was read decides (rule 74): what rule 73 or a live text bring meanwhile is no answer.
 */
- (void)requestedInGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(requested(groupNumber:));

/**
 * A row of the history dated `timestamp`, its author's signature proving it (a 01 02 whose 02 02 verified, or a 02 53
 * that verifies, stored or already here), came from `member`, the member that served it. One older than 130 minutes
 * is the answer of a catch-up of the group that asked the member: it ends as it comes, before a look that is due.
 */
- (void)rowCameInGroupNumber:(uint32_t)groupNumber from:(nullable NSString *)member at:(uint64_t)timestamp
    NS_SWIFT_NAME(rowCame(groupNumber:from:at:));

/**
 * KHANDAQ (docs/NETWORK.md rule 74): whether a row of the history dated `timestamp` in a private group, a 01 02 or its
 * 02 02, is taken from `member`: only from a member a catch-up there asked, while 60 s did not pass since the request
 * to it or the last row taken from it, from that catch-up's since to 5 minutes ahead. A 01 02 is taken only with its
 * 02 02 verified (the history sync asks that).
 */
- (BOOL)takesPrivateRowInGroupNumber:(uint32_t)groupNumber from:(nullable NSString *)member at:(uint64_t)timestamp
    NS_SWIFT_NAME(takesPrivateRow(groupNumber:from:at:));

/**
 * KHANDAQ (rule 74): a row takesPrivateRowInGroupNumber:from:at: let in came from `member`, its 02 02 verified, stored
 * or already here: the member may serve 60 s more, and the catch-up that asked it ends as it comes, as by an answer of
 * rule 35; the members asked go on.
 */
- (void)privateRowCameInGroupNumber:(uint32_t)groupNumber from:(nullable NSString *)member
    NS_SWIFT_NAME(privateRowCame(groupNumber:from:));

@end

/**
 * The long part of one serve to one member (rule 36), its texts offered newest first: those dated after the later of
 * since and the time this device first saw the member, and 130 minutes old or older; never the member's own, an edited
 * one, or one the serve does not send (private, second-hand, ending); only with its 02 02, at most 500 texts and 512
 * KiB of their 01 02 and 02 02: the texts stop at the first that would pass either. Its files go on after them, by the
 * same rules but the 02 02: each is offered to the one cap of the serve (GRP-28, OCTGroupFileRecordPlan), where only a
 * signed record of it goes, alone, and no bytes of it.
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

/**
 * KHANDAQ (docs/NETWORK.md rule 74): what a member serves to the long request in a private group: the rows a long part
 * holds, up to `now` with no bound of 130 minutes, as no serve of them comes before it. KHANDAQ (GRP-28): its files go
 * among its texts, each in its place, and on once its texts are full; only a signed record of each goes, alone, under
 * a cap of their own (OCTGroupFileRecordPlan), and no bytes of it.
 */
- (instancetype)initPrivateWithAskerPubHex:(nullable NSString *)askerPubHex
                                     since:(uint64_t)since
                                       now:(NSTimeInterval)now
                                 firstSeen:(NSTimeInterval)firstSeen
    NS_SWIFT_NAME(init(privateAskerPubHex:since:now:firstSeen:));

@property (nonatomic, copy, readonly, nullable) NSString *askerPubHex;
@property (nonatomic, assign, readonly) NSTimeInterval now;

/// Whether a row can be in it: NO for a member never seen, or no time between the later of since and its first sight
/// and the 130 minutes. A serve reads no row then.
@property (nonatomic, assign, readonly) BOOL readsRows;
/// Its rows are dated after this, the later of since and the first sight (Unix seconds) ...
@property (nonatomic, assign, readonly) NSTimeInterval after;
/// ... and at this or before: 130 minutes before `now`; `now` for the part of a private group.
@property (nonatomic, assign, readonly) NSTimeInterval until;
/// Whether it holds files: YES, of a public group and (GRP-28, rule 74) of a private one.
@property (nonatomic, assign, readonly) BOOL holdsFiles;

/// Whether its texts are full: no later one goes.
@property (nonatomic, assign, readonly) BOOL full;
/// The texts it took, and the bytes of their 01 02 and 02 02.
@property (nonatomic, assign, readonly) NSUInteger texts;
@property (nonatomic, assign, readonly) NSUInteger bytes;
/// The files it took, which the cap of the serve weighs with those of the 130 minutes.
@property (nonatomic, assign, readonly) NSUInteger files;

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

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the next newest file of the group, dated
 * `timestamp`, by `authorPubHex`: whether it is in the long part, by the rules of a text but its 02 02 and the caps of
 * the texts, so also once they are full. `served`: as for a text.
 */
- (BOOL)takesFileAt:(NSTimeInterval)timestamp
       authorPubHex:(nullable NSString *)authorPubHex
             served:(BOOL)served
             edited:(BOOL)edited
    NS_SWIFT_NAME(takesFile(at:author:served:edited:));

@end

NS_ASSUME_NONNULL_END
