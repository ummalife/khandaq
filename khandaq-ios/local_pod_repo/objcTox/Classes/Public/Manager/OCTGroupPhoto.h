// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#if TARGET_OS_IPHONE
#import <UIKit/UIKit.h>
#endif

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md): the rules of a group's photo, with nothing of toxcore, the profile or the
 * screens: the three packets and what a receiver reads from them (rule 17), which state is newer (rule 12), the time a
 * setter writes (rule 13), what a state, a photo, an ask and a join come to (rules 14 to 25), whom a member asks next
 * (rule 21), the step of the ladder a sender keeps (rule 7) and the picture made from the person's square (rules 6 to
 * 8). Every case of tools/groups/group_photo_vectors.json runs against it (GroupPhotoVectorsTests); OCTGroupPhotos does
 * the rest. The same rules as Android's GroupPhotoRules.java.
 *
 *     02 6A state  53 bytes        magic(6) 66 77 88 11 34 35 | 02 | 6A | flags u8 | setAt u64 | size u32 | hash(32)
 *     02 6B ask    40 bytes        magic | 02 | 6B | hash(32)
 *     02 6C photo  40 + 0..36,701  magic | 02 | 6C | hash(32) | jpeg     (no jpeg: "I do not hold it")
 *
 * Numbers are big-endian; setAt is unsigned (a value with the top bit set is in the future, not before 1970).
 */

FOUNDATION_EXPORT const uint8_t kOCTGroupPhotoPacketState;
FOUNDATION_EXPORT const uint8_t kOCTGroupPhotoPacketAsk;
FOUNDATION_EXPORT const uint8_t kOCTGroupPhotoPacketPhoto;
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoStateLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoAskLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoPhotoHead;
/// The bytes of a group's photo at most (rule 5).
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoMaxBytes;
/// The side a sender writes at most, and the side a receiver takes at most (rules 5 and 9).
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoSide;
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoSideMax;
/// A picture whose shorter side is under this is "too small" (rule 6).
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoSourceSideMin;
FOUNDATION_EXPORT const uint64_t kOCTGroupPhotoClockSlackSeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupPhotoJoinDelaySeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupPhotoJoinJitterSeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupPhotoAskWaitSeconds;
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoAsksPerState;
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoTakesPerDay;
FOUNDATION_EXPORT const uint64_t kOCTGroupPhotoAnswerPeerSeconds;
FOUNDATION_EXPORT const NSUInteger kOCTGroupPhotoAnswersPerMinute;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupPhotoChangeSeconds;
FOUNDATION_EXPORT const uint8_t kOCTGroupPhotoFlagChange;

/// The reasons a packet, a state, a photo or an ask is dropped, as the vectors name them.
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonNotThisPacket;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonLength;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonTime;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonSize;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonRemovalMismatch;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonHash;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonNotJpeg;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonHashMismatch;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonSides;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonUndecodable;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonRole;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonCommunity;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonFuture;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonAlreadyHeld;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonNotTheStateHeld;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonBudget;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonPeerPace;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonPace;
FOUNDATION_EXPORT NSString *const kOCTGroupPhotoReasonCannotSend;

/// What a change of the photo made on this device came to (OCTSubmanagerGroups), as Android's GroupPhotos.Result.
typedef NS_ENUM(NSInteger, OCTGroupPhotoResult) {
    OCTGroupPhotoResultDone = 0,
    /// Not a founder or moderator of the group now, or Khandaq Community (rules 1 and 3).
    OCTGroupPhotoResultNotAllowed = 1,
    /// The group is not connected on this device (rule 2).
    OCTGroupPhotoResultNotConnected = 2,
    /// "This picture is too small." (rule 6)
    OCTGroupPhotoResultTooSmall = 3,
    /// "This picture could not be used." (rule 7)
    OCTGroupPhotoResultUnusable = 4,
    /// The profile did not keep it.
    OCTGroupPhotoResultFailed = 5,
};

typedef NS_ENUM(NSInteger, OCTGroupPhotoStateOutcomeKind) {
    OCTGroupPhotoStateOutcomeDropped = 0,
    OCTGroupPhotoStateOutcomeNewer = 1,
    OCTGroupPhotoStateOutcomeSame = 2,
    OCTGroupPhotoStateOutcomeOlder = 3,
};

typedef NS_ENUM(NSInteger, OCTGroupPhotoPhotoOutcomeKind) {
    OCTGroupPhotoPhotoOutcomeDropped = 0,
    OCTGroupPhotoPhotoOutcomeTaken = 1,
    /// "I do not hold it" from the peer asked: the next one is asked.
    OCTGroupPhotoPhotoOutcomeAskNext = 2,
};

typedef NS_ENUM(NSInteger, OCTGroupPhotoAnswerKind) {
    OCTGroupPhotoAnswerSilent = 0,
    OCTGroupPhotoAnswerPhoto = 1,
    OCTGroupPhotoAnswerNotHeld = 2,
};

/// A group's state of its photo (rule 10): setAt is unsigned; size 0 and a zero digest say the group has none.
@interface OCTGroupPhotoState : NSObject <NSCopying>

@property (nonatomic, assign, readonly) uint64_t setAt;
@property (nonatomic, assign, readonly) uint32_t size;
/// The SHA-256 of the JPEG, 32 bytes; 32 zero bytes for a removal.
@property (nonatomic, copy, readonly) NSData *digest;
@property (nonatomic, assign, readonly) BOOL hasPhoto;

- (instancetype)initWithSetAt:(uint64_t)setAt size:(uint32_t)size digest:(NSData *)digest NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
/// The removal of the photo at setAt.
+ (instancetype)removedAt:(uint64_t)setAt NS_SWIFT_NAME(removed(at:));
/// The state of a photo set at setAt.
+ (instancetype)photo:(NSData *)jpeg setAt:(uint64_t)setAt NS_SWIFT_NAME(photo(_:setAt:));

@end

/// A state packet as a receiver reads it: the state and its bit "a change", or the reason it is dropped.
@interface OCTGroupPhotoStateRead : NSObject
@property (nonatomic, strong, readonly, nullable) OCTGroupPhotoState *state;
@property (nonatomic, assign, readonly) BOOL change;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@end

/// A photo packet as a receiver reads it: its digest and JPEG (empty: "I do not hold it"), or the reason it is dropped.
@interface OCTGroupPhotoPhotoRead : NSObject
@property (nonatomic, copy, readonly, nullable) NSData *digest;
@property (nonatomic, copy, readonly, nullable) NSData *jpeg;
@property (nonatomic, assign, readonly) NSUInteger width;
@property (nonatomic, assign, readonly) NSUInteger height;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
/// Whether the sender holds the JPEG (a JPEG came).
@property (nonatomic, assign, readonly) BOOL held;
@end

/// What a member holds after a state packet (rules 12 to 15).
@interface OCTGroupPhotoStateOutcome : NSObject
@property (nonatomic, assign, readonly) OCTGroupPhotoStateOutcomeKind outcome;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, strong, readonly, nullable) OCTGroupPhotoState *held;
/// A change its setter sent at the moment of it, newer than what was held: the line of rule 37.
@property (nonatomic, assign, readonly) BOOL change;
@property (nonatomic, assign, readonly) BOOL wantPhoto;
@property (nonatomic, assign, readonly) BOOL photoGone;
/// The outcome as the vectors name it: newer, same, older or dropped.
@property (nonatomic, copy, readonly) NSString *name;
@end

/// Whether the JPEG of a photo packet is taken (rules 9, 17 and 23).
@interface OCTGroupPhotoPhotoOutcome : NSObject
@property (nonatomic, assign, readonly) OCTGroupPhotoPhotoOutcomeKind outcome;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, strong, readonly, nullable) OCTGroupPhotoPhotoRead *read;
/// taken, askNext or dropped.
@property (nonatomic, copy, readonly) NSString *name;
@end

/// What a member asked answers (rules 22 and 25).
@interface OCTGroupPhotoAnswer : NSObject
@property (nonatomic, assign, readonly) OCTGroupPhotoAnswerKind outcome;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
/// photo, notHeld or silent.
@property (nonatomic, copy, readonly) NSString *name;
@end

/// What a founder or moderator sends to a peer that joins (rule 20).
@interface OCTGroupPhotoJoin : NSObject
@property (nonatomic, assign, readonly) BOOL state;
@property (nonatomic, assign, readonly) BOOL photo;
@end

@interface OCTGroupPhoto : NSObject

// ---- the packets (section 4) ----

/// The id of a packet of this contract (0x6A, 0x6B, 0x6C), whatever its length past the head; 0 for any other.
+ (uint8_t)packetIdOf:(NSData *)data NS_SWIFT_NAME(packetId(of:));
+ (NSData *)statePacketWithFlags:(uint8_t)flags setAt:(uint64_t)setAt size:(uint32_t)size digest:(NSData *)digest
    NS_SWIFT_NAME(statePacket(flags:setAt:size:digest:));
+ (NSData *)statePacketWithChange:(BOOL)change state:(OCTGroupPhotoState *)state NS_SWIFT_NAME(statePacket(change:state:));
+ (NSData *)askPacketWithDigest:(NSData *)digest NS_SWIFT_NAME(askPacket(digest:));
/// `02 6C`: the JPEG whose SHA-256 is the digest, or nothing for "I do not hold it".
+ (NSData *)photoPacketWithDigest:(NSData *)digest jpeg:(nullable NSData *)jpeg NS_SWIFT_NAME(photoPacket(digest:jpeg:));

+ (OCTGroupPhotoStateRead *)readState:(NSData *)data NS_SWIFT_NAME(readState(_:));
/// The reason an ask is dropped; nil when it reads.
+ (nullable NSString *)askReason:(NSData *)data NS_SWIFT_NAME(askReason(_:));
/// The digest an ask wants; nil when it is dropped.
+ (nullable NSData *)readAsk:(NSData *)data NS_SWIFT_NAME(readAsk(_:));
+ (OCTGroupPhotoPhotoRead *)readPhoto:(NSData *)data NS_SWIFT_NAME(readPhoto(_:));
/// The width and height of the first frame header of a JPEG (rule 9); NO when there is none.
+ (BOOL)jpegSidesOf:(NSData *)jpeg width:(nullable NSUInteger *)width height:(nullable NSUInteger *)height
    NS_SWIFT_NAME(jpegSides(of:width:height:));

// ---- the state a member holds (sections 3 and 5) ----

/// Which of two states is newer (rule 12): the greater setAt, unsigned; then the greater digest, byte by byte, unsigned.
+ (NSComparisonResult)compareState:(OCTGroupPhotoState *)a withState:(OCTGroupPhotoState *)b NS_SWIFT_NAME(compare(_:_:));
/// Whether a role (OCTToxGroupRole) is founder or moderator.
+ (BOOL)isManagerRole:(NSInteger)role NS_SWIFT_NAME(isManager(role:));
/// `senderRole`: an OCTToxGroupRole as toxcore gives it now; -1 when toxcore cannot say. `now`: Unix seconds.
+ (OCTGroupPhotoStateOutcome *)takeStateWithHeld:(nullable OCTGroupPhotoState *)held
                                       havePhoto:(BOOL)havePhoto
                                          packet:(NSData *)packet
                                      senderRole:(NSInteger)senderRole
                                       community:(BOOL)community
                                             now:(uint64_t)now
    NS_SWIFT_NAME(takeState(held:havePhoto:packet:senderRole:community:now:));
/// The time a setter writes into a change (rule 13).
+ (uint64_t)setAtForHeld:(nullable OCTGroupPhotoState *)held now:(uint64_t)now NS_SWIFT_NAME(setAt(held:now:));
/// `takenAt`: the times (Unix seconds) the group's JPEGs were taken on this device.
+ (OCTGroupPhotoPhotoOutcome *)takePhotoWithHeld:(nullable OCTGroupPhotoState *)held
                                       havePhoto:(BOOL)havePhoto
                                          packet:(NSData *)packet
                                         takenAt:(NSArray<NSNumber *> *)takenAt
                                             now:(uint64_t)now
    NS_SWIFT_NAME(takePhoto(held:havePhoto:packet:takenAt:now:));
/// `ourRole`: an OCTToxGroupRole; `lastAnswerToPeer`: when we last answered this member of this group (nil: never);
/// `answeredAt`: the times we answered an ask, over all groups.
+ (OCTGroupPhotoAnswer *)answerAsk:(NSData *)packet
                              held:(nullable OCTGroupPhotoState *)held
                         havePhoto:(BOOL)havePhoto
                         community:(BOOL)community
                           ourRole:(NSInteger)ourRole
                  lastAnswerToPeer:(nullable NSNumber *)lastAnswerToPeer
                        answeredAt:(NSArray<NSNumber *> *)answeredAt
                               now:(uint64_t)now
    NS_SWIFT_NAME(answer(_:held:havePhoto:community:ourRole:lastAnswerToPeer:answeredAt:now:));
/// Keys in any case: they are compared in upper case.
+ (OCTGroupPhotoJoin *)joinWithCommunity:(BOOL)community
                                 ourRole:(NSInteger)ourRole
                                peerRole:(NSInteger)peerRole
                                    held:(nullable OCTGroupPhotoState *)held
                               havePhoto:(BOOL)havePhoto
                                  ourKey:(nullable NSString *)ourKey
                          managersOnline:(NSArray<NSString *> *)managersOnline
    NS_SWIFT_NAME(join(community:ourRole:peerRole:held:havePhoto:ourKey:managersOnline:));
/// Whom a member asks next (rule 21): the first sender, in the order they sent the state, not asked yet and online;
/// nobody once three were asked.
+ (nullable NSString *)nextAskFromSenders:(NSArray<NSString *> *)senders
                                    asked:(NSSet<NSString *> *)asked
                                   online:(NSSet<NSString *> *)online
    NS_SWIFT_NAME(nextAsk(senders:asked:online:));
/// The step a sender keeps (rule 7): the first whose JPEG fits; -1 when none does.
+ (NSInteger)ladderStepForSizes:(NSArray<NSNumber *> *)sizes NS_SWIFT_NAME(ladderStep(sizes:));
/// The steps of the ladder, in order: a side in pixels and a JPEG quality from 0 to 100, each a pair.
+ (NSArray<NSArray<NSNumber *> *> *)ladder;

+ (NSData *)sha256:(NSData *)data NS_SWIFT_NAME(sha256(_:));
/// A member's key in the group as it is compared here: upper case.
+ (NSString *)keyOf:(nullable NSString *)key NS_SWIFT_NAME(key(of:));
/// Whether `chatId` is a group's chat id as the photo takes one: exactly 64 ASCII hex digits, 0-9, a-f and A-F (never a
/// digit of another script). For any other id nothing of the photo is read, written, made, deleted or sent.
+ (BOOL)isChatId:(nullable NSString *)chatId NS_SWIFT_NAME(isChatId(_:));

// ---- the picture (section 2) ----

/// Whether the system decodes the JPEG (rules 9 and 24): CGImageSource, its sides read first, then one frame.
+ (BOOL)decodes:(NSData *)jpeg NS_SWIFT_NAME(decodes(_:));

#if TARGET_OS_IPHONE
/**
 * The JPEG of the person's square (rules 6 to 8): upright, sRGB, over white, its middle square scaled down (never up)
 * to the side of each step of the ladder and written by UIImageJPEGRepresentation with the step's quality / 100; the
 * first step whose JPEG, after `clean` (the app's cleaning of metadata, docs/MEDIA-METADATA.md section 4; nil keeps
 * the encoder's bytes), is at most 36,701 bytes is kept. `result` says Done, TooSmall (a shorter side under 64 px) or
 * Unusable (none fits, or no picture). Any thread.
 */
+ (nullable NSData *)jpegForImage:(nullable UIImage *)image
                            clean:(NSData *_Nullable (^_Nullable)(NSData *jpeg))clean
                           result:(OCTGroupPhotoResult *_Nullable)result
    NS_SWIFT_NAME(jpeg(for:clean:result:));
/// The same for the bytes of a picture (any format the system decodes).
+ (nullable UIImage *)imageWithData:(NSData *)data NS_SWIFT_NAME(image(with:));
#endif

@end

NS_ASSUME_NONNULL_END
