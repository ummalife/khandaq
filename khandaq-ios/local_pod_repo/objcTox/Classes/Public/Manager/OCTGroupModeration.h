// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): the rules of a group's moderation, with nothing of toxcore, the profile or
 * the screens: the packets `02 6F` and `02 70` and what a receiver reads from them (rules 17 to 21), the words of the
 * founder of Khandaq Community in packet 162 (rules 57 and 58), which entry is newer and what a device holds within its
 * limits (rules 12 and 16), the time a writer sets (rule 13), whether an entry is taken (rule 14), what travels at a
 * join, an ask and an answer (rules 24 to 28), what an entry keeps out (rules 31, 32, 36 and 37), what our device does
 * when it is removed or banned (rules 39 to 41), and what the sheet, the member menu and the ban list offer (rules 6 to
 * 10, 43 to 45 and 52). Every case of tools/groups/group_moderation_vectors.json that is an app's runs against it
 * (GroupModerationVectorTests). The same rules as Android's GroupModerationRules.java.
 *
 *     02 6F entries  10 + 74 * n bytes  magic(6) 66 77 88 11 34 35 | 02 | 6F | flags u8 | n u8 | n entries
 *     02 70 state    43 bytes           magic(6) | 02 | 70 | kind u8 | count u16 | digest (32)
 *     an entry       74 bytes           kind u8 | key (32) | at u64 | anchor kind u8 | anchor (32)
 *
 * Numbers are big-endian; `at` is unsigned (a value with the top bit set is in the future, not before 1970). Keys are
 * members' keys in the group, in hex of any case, compared in upper case. A role is an OCTToxGroupRole, or
 * kOCTGroupModerationRoleNone when toxcore does not give one (a peer it does not know yet, a group that we left).
 */

typedef NS_ENUM(NSInteger, OCTGroupModerationKind) {
    OCTGroupModerationKindBan = 1,
    OCTGroupModerationKindUnban = 2,
    OCTGroupModerationKindPurge = 3,
    OCTGroupModerationKindDeletion = 4,
};

typedef NS_ENUM(NSInteger, OCTGroupModerationAnchorKind) {
    /// A ban, an unban or a purge: 32 zero bytes.
    OCTGroupModerationAnchorKindNone = 0,
    /// A text: its id (not 0) in the first 4 bytes, 28 zero bytes after it.
    OCTGroupModerationAnchorKindText = 1,
    /// A file: its 32-byte id, not all zero.
    OCTGroupModerationAnchorKindFile = 2,
};

/// The kind of a `02 70` (rule 21).
typedef NS_ENUM(NSInteger, OCTGroupModerationStateKind) {
    /// A manager's count and digest.
    OCTGroupModerationStateKindState = 1,
    /// A joiner's own count and digest.
    OCTGroupModerationStateKindAsk = 2,
};

/// Packet 162 of the founder (section 10.4): why 06, 07 and 08.
typedef NS_ENUM(NSInteger, OCTGroupModerationWhy) {
    OCTGroupModerationWhyWord = 0x06,
    OCTGroupModerationWhyRoleAsk = 0x07,
    OCTGroupModerationWhyResult = 0x08,
};

/// The result of a why 08 (rule 57).
typedef NS_ENUM(NSInteger, OCTGroupModerationResult) {
    OCTGroupModerationResultDone = 0x00,
    OCTGroupModerationResultNotInGroup = 0x01,
    OCTGroupModerationResultNotAllowed = 0x02,
    OCTGroupModerationResultAlready = 0x03,
    OCTGroupModerationResultRefused = 0x04,
    OCTGroupModerationResultNotAdmin = 0x05,
    OCTGroupModerationResultTooMany = 0x06,
};

/// What an action made on this device came to (OCTGroupModerationAction), as Android's GroupModeration.Result.
typedef NS_ENUM(NSInteger, OCTGroupModerationActionResult) {
    OCTGroupModerationActionResultDone = 0,
    /// Not a founder or moderator of the group now, a member whom rule 1 keeps from us, our own key, nothing to do, or
    /// a group that we left (rules 1 and 3).
    OCTGroupModerationActionResultNotAllowed = 1,
    /// The group is not connected on this device (rule 3).
    OCTGroupModerationActionResultNotConnected = 2,
    /// The profile did not keep it, or an entry would not read (rule 18).
    OCTGroupModerationActionResultFailed = 3,
};

/// What a change of role asked of the founder came to (rule 52): OCTGroupFounderWord's answer, which the member's menu
/// tells.
typedef NS_ENUM(NSInteger, OCTGroupFounderWordOutcome) {
    /// Today's toast of a change of role, without its Undo.
    OCTGroupFounderWordOutcomeDone = 0,
    /// "%1 is not in the group now".
    OCTGroupFounderWordOutcomeNotHere = 1,
    /// The failure of a change of role of today: any other refusal, no word that stands, or toxcore took nothing.
    OCTGroupFounderWordOutcomeFailed = 2,
    /// "The founder did not answer": no why 08 in 10 s.
    OCTGroupFounderWordOutcomeNoAnswer = 3,
};

FOUNDATION_EXPORT const uint8_t kOCTGroupModerationVersion;
FOUNDATION_EXPORT const uint8_t kOCTGroupModerationPacketEntries;
FOUNDATION_EXPORT const uint8_t kOCTGroupModerationPacketState;
/// The magic, the version, the id, the flags and n.
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationEntriesHeadLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationEntryLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationKeyLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationEntriesPerPacket;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationStateLength;
/// Bit 0: a change, sent to the group when a manager acts (rule 23).
FOUNDATION_EXPORT const uint8_t kOCTGroupModerationFlagChange;
/// Bit 1: the last packet of an answer (rule 27).
FOUNDATION_EXPORT const uint8_t kOCTGroupModerationFlagLast;
/// The 15 ASCII bytes the digest starts with (rule 19).
FOUNDATION_EXPORT NSString *const kOCTGroupModerationDigestLabel;

FOUNDATION_EXPORT const uint64_t kOCTGroupModerationClockSlackSeconds;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationLimitRegisters;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationLimitDeletions;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationJoinDelaySeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationJoinJitterSeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationAskWaitSeconds;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationAsksPerJoin;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationAnswerPeerSeconds;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationAnswersPerMinute;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationFounderAnswersPerMinute;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationFounderRemoveSeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationRemoveDelaySeconds;
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationRemoveJitterSeconds;

FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationWordLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationRoleAskLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupModerationResultLength;
/// How long the app waits for member proof's answer about a founder's word (rule 51).
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationWordCheckSeconds;
/// How long the app waits for the founder's why 08 (rule 52).
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupModerationRoleAnswerSeconds;

/// A role that toxcore does not give: a peer it does not know yet, or a group that we left.
FOUNDATION_EXPORT const NSInteger kOCTGroupModerationRoleNone;

/// What an entry offered to a store comes to (rules 12, 14 and 16), as the vectors name it.
FOUNDATION_EXPORT NSString *const kOCTGroupModerationTaken;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationSame;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationOlder;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationLimit;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationDropped;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationPassedOver;

/// The reasons a packet is dropped, an entry passed over or not taken, as the vectors name them.
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonNotThisPacket;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonLength;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonCount;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonKind;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonKey;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonTime;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonAnchor;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonAdmin;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonRole;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonFuture;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonSelf;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonFounder;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationReasonModerator;

/// What keeps a message out (rule 36).
FOUNDATION_EXPORT NSString *const kOCTGroupModerationByDeletion;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationByPurge;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationByBan;

/// How a message comes (rule 36), or a row held that a serve would send (rule 37).
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWayLive;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWayHistory;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWayHeld;
/// What comes live from a member (rule 32).
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWhatMessage;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWhatFile;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWhatEdit;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWhatReaction;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationWhatDelete;

/// The lines of rules 39 and 40, and whether joining again is refused (rule 40).
FOUNDATION_EXPORT NSString *const kOCTGroupModerationLineRemoved;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationLineBanned;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationJoinAllowed;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationJoinRefused;

/// The boxes of the sheet (rule 7), the items of the member menu (rules 43 and 52).
FOUNDATION_EXPORT NSString *const kOCTGroupModerationBoxReport;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationBoxDeleteAll;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationBoxBan;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationBoxMakeObserver;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationItemBan;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationItemUnban;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationItemMakeModerator;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationItemMakeMember;

/// What a manager sends a banned peer that joins (rule 28).
FOUNDATION_EXPORT NSString *const kOCTGroupModerationSendAtJoin;
FOUNDATION_EXPORT NSString *const kOCTGroupModerationSendBeforeRemoval;

/// One entry, as its 74 bytes (rule 18). Entries compare as their bytes, unsigned (rules 16, 19 and 27). Immutable.
@interface OCTGroupModerationEntry : NSObject <NSCopying>

@property (nonatomic, assign, readonly) OCTGroupModerationKind kind;
/// 32 bytes.
@property (nonatomic, copy, readonly) NSData *key;
/// The key in upper-case hex, as the app keeps a member's key.
@property (nonatomic, copy, readonly) NSString *keyHex;
@property (nonatomic, assign, readonly) uint64_t at;
@property (nonatomic, assign, readonly) OCTGroupModerationAnchorKind anchorKind;
/// 32 bytes.
@property (nonatomic, copy, readonly) NSData *anchor;
@property (nonatomic, copy, readonly) NSString *anchorHex;
/// The id of the text a deletion names; 0 for any other entry.
@property (nonatomic, assign, readonly) uint32_t textId;
/// The 74 bytes.
@property (nonatomic, copy, readonly) NSData *bytes;
@property (nonatomic, copy, readonly) NSString *hex;
/// A ban or an unban: the register of its key (rule 12).
@property (nonatomic, assign, readonly) BOOL isRegister;

/// The entry of these fields, as a writer lays it out. The key and the anchor are taken as 32 bytes, zero-padded; the
/// fields are not checked (OCTGroupModeration readEntry does that).
- (instancetype)initWithKind:(OCTGroupModerationKind)kind
                         key:(NSData *)key
                          at:(uint64_t)at
                  anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                      anchor:(NSData *)anchor NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

+ (instancetype)banOfKey:(NSData *)key at:(uint64_t)at NS_SWIFT_NAME(ban(key:at:));
+ (instancetype)unbanOfKey:(NSData *)key at:(uint64_t)at NS_SWIFT_NAME(unban(key:at:));
+ (instancetype)purgeOfKey:(NSData *)key at:(uint64_t)at NS_SWIFT_NAME(purge(key:at:));
/// The deletion of a text by its id, the u32 of its `01 42` (rule 18).
+ (instancetype)deletionOfTextWithKey:(NSData *)key at:(uint64_t)at textId:(uint32_t)textId
    NS_SWIFT_NAME(deletionOfText(key:at:textId:));
/// The deletion of a file by its 32-byte id.
+ (instancetype)deletionOfFileWithKey:(NSData *)key at:(uint64_t)at fileId:(NSData *)fileId
    NS_SWIFT_NAME(deletionOfFile(key:at:fileId:));

/// By the 74 bytes, unsigned.
- (NSComparisonResult)compare:(OCTGroupModerationEntry *)other;

@end

/// An entry read, or the reason it is passed over: the first check of rule 20 that fails.
@interface OCTGroupModerationEntryRead : NSObject

@property (nonatomic, strong, readonly, nullable) OCTGroupModerationEntry *entry;
@property (nonatomic, copy, readonly, nullable) NSString *reason;

@end

/// What a receiver reads from a `02 6F`: its bits and its entries, or why it drops it (rule 20).
@interface OCTGroupModerationEntriesRead : NSObject

@property (nonatomic, assign, readonly) BOOL change;
@property (nonatomic, assign, readonly) BOOL last;
@property (nonatomic, copy, readonly) NSArray<OCTGroupModerationEntryRead *> *entries;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, assign, readonly) BOOL dropped;

@end

/// What a receiver reads from a `02 70`, or why it drops it (rule 20). The count is not checked.
@interface OCTGroupModerationStateRead : NSObject

/// An OCTGroupModerationStateKind; 0 when dropped.
@property (nonatomic, assign, readonly) NSInteger kind;
/// The u16 as it came.
@property (nonatomic, assign, readonly) NSInteger count;
@property (nonatomic, copy, readonly, nullable) NSData *digest;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, assign, readonly) BOOL dropped;

@end

/// What a receiver reads from packet 162 of why 06, 07 or 08, or why it drops it (rule 58).
@interface OCTGroupModerationProofRead : NSObject

/// An OCTGroupModerationWhy; 0 when dropped.
@property (nonatomic, assign, readonly) NSInteger why;
@property (nonatomic, copy, readonly, nullable) NSData *chatId;
/// Why 06: 1 you are my admin, 0 you are not.
@property (nonatomic, assign, readonly) NSInteger admin;
@property (nonatomic, copy, readonly, nullable) NSData *member;
/// Why 07: toxcore's number of the role asked, as it came.
@property (nonatomic, assign, readonly) NSInteger role;
@property (nonatomic, assign, readonly) uint32_t nonce;
/// Why 08: the result as it came.
@property (nonatomic, assign, readonly) NSInteger value;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, assign, readonly) BOOL dropped;
/// A why 08's result by its name; any value past the table is read as refused (rule 57).
@property (nonatomic, copy, readonly) NSString *result;

@end

/// What an entry offered to a store comes to (rules 12 and 16), and the entry that went for it.
@interface OCTGroupModerationOffer : NSObject

/// kOCTGroupModerationTaken, Same, Older or Limit.
@property (nonatomic, copy, readonly) NSString *outcome;
@property (nonatomic, strong, readonly, nullable) OCTGroupModerationEntry *gone;
@property (nonatomic, assign, readonly) BOOL taken;

@end

/**
 * The entries of one group on one device (rules 11, 12 and 16): ban, unban and purge together in one store of at most
 * 512, deletions in one of at most 256. A key's register is its ban or its unban; it has one purge; it has one deletion
 * of each anchor. Not thread-safe: one thread owns it.
 */
@interface OCTGroupModerationStore : NSObject

/// 512 and 256.
- (instancetype)init;
/// A store of other limits: for the tests of their order.
- (instancetype)initWithRegistersLimit:(NSInteger)registersLimit
                        deletionsLimit:(NSInteger)deletionsLimit NS_DESIGNATED_INITIALIZER;

/// An entry that passed every other check of rule 14: newer, the same, older, or past the limit.
- (OCTGroupModerationOffer *)offer:(OCTGroupModerationEntry *)entry NS_SWIFT_NAME(offer(_:));

/// Every entry held, in ascending order of its bytes (rules 19 and 27).
@property (nonatomic, copy, readonly) NSArray<OCTGroupModerationEntry *> *entries;
@property (nonatomic, assign, readonly) NSInteger count;
/// Rule 19, of the entries held.
@property (nonatomic, copy, readonly) NSData *digest;

/// The ban or the unban held for a key, or nil.
- (nullable OCTGroupModerationEntry *)registerOfKey:(NSString *)keyHex NS_SWIFT_NAME(register(key:));
- (nullable OCTGroupModerationEntry *)purgeOfKey:(NSString *)keyHex NS_SWIFT_NAME(purge(key:));
- (nullable OCTGroupModerationEntry *)deletionOfKey:(NSString *)keyHex
                                         anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                                             anchor:(NSData *)anchor NS_SWIFT_NAME(deletion(key:anchorKind:anchor:));
/// Whether a key is banned here: its register is a ban (rule 11).
- (BOOL)isBanned:(NSString *)keyHex NS_SWIFT_NAME(isBanned(_:));
/// The bans held, the newest first, of two at one second the smaller key first (rule 44).
@property (nonatomic, copy, readonly) NSArray<OCTGroupModerationEntry *> *bans;
/// The purge and the deletions held for a key: what keeps its messages out (rule 36).
- (NSArray<OCTGroupModerationEntry *> *)aboutKey:(NSString *)keyHex NS_SWIFT_NAME(about(key:));

@end

/// What an entry from a sender comes to (rule 14), and the entry it took or that went for it.
@interface OCTGroupModerationTaken : NSObject

/// kOCTGroupModerationTaken, Same, Older, Limit, Dropped or PassedOver.
@property (nonatomic, copy, readonly) NSString *outcome;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, strong, readonly, nullable) OCTGroupModerationEntry *entry;
@property (nonatomic, strong, readonly, nullable) OCTGroupModerationEntry *gone;
@property (nonatomic, assign, readonly) BOOL taken;

@end

/// Whether a message is stored (live or by history) or a row held is served, and the entry that keeps it out.
@interface OCTGroupModerationAdmit : NSObject

@property (nonatomic, assign, readonly) BOOL admitted;
/// kOCTGroupModerationByDeletion, ByPurge or ByBan; nil when admitted.
@property (nonatomic, copy, readonly, nullable) NSString *reason;

@end

/**
 * Rule 25, the asks of a joiner for one join of its own: at most three, one at a time, to the managers whose states
 * differ, in the order the states came, each compared with what is held when its turn comes. A state is named by what
 * the device compares (`count:digest`). Not thread-safe: one thread owns it.
 */
@interface OCTGroupModerationAsks : NSObject

/// Our own join: three asks again, nothing waits.
- (void)joined;
/// A state from a peer of a role; a manager's is kept to be asked in its turn, its earlier one replaced.
- (void)stateCameFromPeer:(NSString *)peer role:(NSInteger)role state:(NSString *)state
    NS_SWIFT_NAME(stateCame(peer:role:state:));
/// The manager to ask now, given what this device holds; nil while an ask waits, once three went, or when no state left
/// differs. The one returned waits for its answer.
- (nullable NSString *)nextForCurrent:(NSString *)current NS_SWIFT_NAME(next(current:));
/// The answer of the peer asked ended with its last packet, or its 10 s ran out.
- (void)endedForPeer:(NSString *)peer NS_SWIFT_NAME(ended(peer:));
@property (nonatomic, copy, readonly, nullable) NSString *waiting;

@end

/**
 * Rule 27, which asks are answered: at most one of a peer in any 60 s and at most 10 of a group (60 for the founder of
 * Khandaq Community); none whose count and digest are ours; only an ask answered counts. Times are in ms; one of these
 * per group, kept in memory. Not thread-safe: one thread owns it.
 */
@interface OCTGroupModerationAnswerPace : NSObject

- (instancetype)initWithCommunityFounder:(BOOL)communityFounder NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

- (BOOL)answerWithOurRole:(NSInteger)ourRole peer:(NSString *)peer nowMs:(int64_t)nowMs same:(BOOL)same
    NS_SWIFT_NAME(answer(ourRole:peer:nowMs:same:));

@end

/// Rule 28: the ban sent at the join and right before the removal, which comes after so many seconds.
@interface OCTGroupModerationBanJoin : NSObject

@property (nonatomic, assign, readonly) int64_t afterSeconds;
@property (nonatomic, assign, readonly) int64_t jitterSeconds;
/// kOCTGroupModerationSendAtJoin, then kOCTGroupModerationSendBeforeRemoval.
@property (nonatomic, copy, readonly) NSArray<NSString *> *sends;

/// The delay of the removal in ms, for a random draw of 0 to the jitter.
- (int64_t)removeDelayMsForDrawMs:(int64_t)drawMs NS_SWIFT_NAME(removeDelayMs(drawMs:));

@end

/// What our device does when toxcore removes us or a ban of our key is taken (rules 39 to 41).
@interface OCTGroupModerationSelfOutcome : NSObject

@property (nonatomic, assign, readonly) BOOL leave;
/// kOCTGroupModerationLineRemoved or LineBanned; nil when nothing is done.
@property (nonatomic, copy, readonly, nullable) NSString *line;
/// kOCTGroupModerationJoinAllowed or JoinRefused; nil when nothing is done.
@property (nonatomic, copy, readonly, nullable) NSString *joinAgain;
/// Whether the device joins again by itself, a BOOL; nil when nothing is done.
@property (nonatomic, strong, readonly, nullable) NSNumber *byItself;

@end

/// A message chosen for Delete, as the sheet sees it (rule 6).
@interface OCTGroupModerationSheetMessage : NSObject

/// The author's key; nil for ours.
@property (nonatomic, copy, readonly, nullable) NSString *author;
@property (nonatomic, assign, readonly) NSInteger role;
/// toxcore lists its author now.
@property (nonatomic, assign, readonly) BOOL listed;
/// Rule 18 can name it: a text whose id is not 0, a file with its 32-byte id.
@property (nonatomic, assign, readonly) BOOL named;
/// A message private to the group (a member's private message to us, or ours to them).
@property (nonatomic, assign, readonly) BOOL isPrivate;

- (instancetype)initWithAuthor:(nullable NSString *)author
                          role:(NSInteger)role
                        listed:(BOOL)listed
                         named:(BOOL)named
                     isPrivate:(BOOL)isPrivate NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)oursNamed:(BOOL)named NS_SWIFT_NAME(ours(named:));

@end

/// What the sheet shows (rule 7) and what Continue makes (rules 8 to 10).
@interface OCTGroupModerationSheet : NSObject

/// "Delete N messages?" rather than "Delete this message?".
@property (nonatomic, assign, readonly) BOOL several;
/// Its boxes, in their order: kOCTGroupModerationBoxReport, BoxDeleteAll, BoxBan, BoxMakeObserver.
@property (nonatomic, copy, readonly) NSArray<NSString *> *boxes;
/// How many members' messages Continue deletes for everyone.
@property (nonatomic, assign, readonly) NSInteger deletions;
/// How many of ours go by `01 42`.
@property (nonatomic, assign, readonly) NSInteger own;
/// The one author of the members' messages, upper case; empty with several (rule 10).
@property (nonatomic, copy, readonly) NSArray<NSString *> *authors;

@end

/**
 * What a manager does at once (rules 8, 10 and 43), in the order its entries go: the deletion of each message chosen,
 * Delete all from, Ban, or Unban. A member is named by their key in the group, in hex of any case. Each entry takes its
 * `at` when it is made, from what the device holds then (rule 13). As Android's GroupModeration.Action.
 */
@interface OCTGroupModerationAction : NSObject

/// The deletion of a member's text by its id, the u32 of its `01 42` (rule 18).
- (instancetype)deleteTextOfAuthor:(NSString *)author textId:(uint32_t)textId NS_SWIFT_NAME(deleteText(author:textId:));
/// The deletion of a member's file by its 32-byte id; any other length reads as no entry (rule 18).
- (instancetype)deleteFileOfAuthor:(NSString *)author fileId:(NSData *)fileId NS_SWIFT_NAME(deleteFile(author:fileId:));
/// Delete all from: every message of the group that the member sent up to now (rule 31).
- (instancetype)purgeOfAuthor:(NSString *)author NS_SWIFT_NAME(purge(author:));
- (instancetype)banOfAuthor:(NSString *)author NS_SWIFT_NAME(ban(author:));
- (instancetype)unbanOfAuthor:(NSString *)author NS_SWIFT_NAME(unban(author:));

@end

@interface OCTGroupModeration : NSObject

/// Packet 162 of the founder (section 10.4): its id, "KQ" and the version, then why.
@property (class, nonatomic, copy, readonly) NSData *proofPrefix;
/// The results of a why 08 as the vectors name them, by value (rule 57).
@property (class, nonatomic, copy, readonly) NSArray<NSString *> *resultNames;

// ---- an entry (rule 18) ----

/// A text's anchor: its id in the first 4 bytes, 28 zero bytes after it.
+ (NSData *)textAnchorOfId:(uint32_t)textId NS_SWIFT_NAME(textAnchor(textId:));
/// A file's anchor: its 32-byte id, from 64 hex digits of any case; nil for any other string, and for 32 zero bytes.
+ (nullable NSData *)fileAnchorOfHex:(nullable NSString *)fileIdHex NS_SWIFT_NAME(fileAnchor(hex:));
/// The 74 bytes at `offset`: an entry, or why it is passed over (rules 18 and 20). Fewer than 74 bytes there: length.
+ (OCTGroupModerationEntryRead *)readEntry:(NSData *)data offset:(NSUInteger)offset NS_SWIFT_NAME(readEntry(_:offset:));

// ---- the packets (section 4) ----

/// Whether a group's custom packet is this contract's: `02 6F` or `02 70`, whatever its length past the head.
+ (BOOL)isModerationPacket:(nullable NSData *)data NS_SWIFT_NAME(isModerationPacket(_:));
/// `02 6F`: the flags and at most 18 entries (rule 17).
+ (NSData *)entriesPacketWithFlags:(uint8_t)flags entries:(NSArray<OCTGroupModerationEntry *> *)entries
    NS_SWIFT_NAME(entriesPacket(flags:entries:));
+ (OCTGroupModerationEntriesRead *)readEntries:(NSData *)data NS_SWIFT_NAME(readEntries(_:));
/// `02 70`: a manager's state or a joiner's ask, its count and its digest (rule 21).
+ (NSData *)statePacketWithKind:(NSInteger)kind count:(NSInteger)count digest:(NSData *)digest
    NS_SWIFT_NAME(statePacket(kind:count:digest:));
+ (OCTGroupModerationStateRead *)readState:(NSData *)data NS_SWIFT_NAME(readState(_:));

// ---- packet 162 of the founder (section 10.4) ----

/// Whether a friend's packet 162 is one of the founder's words: why 06, 07 or 08, whatever its length.
+ (BOOL)isFounderPacket:(nullable NSData *)data NS_SWIFT_NAME(isFounderPacket(_:));
+ (NSData *)wordPacketWithChatId:(NSData *)chatId admin:(uint8_t)admin NS_SWIFT_NAME(wordPacket(chatId:admin:));
+ (NSData *)roleAskPacketWithChatId:(NSData *)chatId member:(NSData *)member role:(uint8_t)role nonce:(uint32_t)nonce
    NS_SWIFT_NAME(roleAskPacket(chatId:member:role:nonce:));
+ (NSData *)resultPacketWithNonce:(uint32_t)nonce result:(uint8_t)result NS_SWIFT_NAME(resultPacket(nonce:result:));
+ (OCTGroupModerationProofRead *)readProof:(NSData *)data NS_SWIFT_NAME(readProof(_:));

// ---- what a device holds (section 3) ----

/// Rule 12: the greater `at`, unsigned; at an equal `at` in a register, the ban.
+ (BOOL)isEntry:(OCTGroupModerationEntry *)entry newerThan:(OCTGroupModerationEntry *)held NS_SWIFT_NAME(isNewer(_:than:));
/// Rule 16: the smaller `at` goes first; of two at the same `at`, the one whose bytes are greater.
+ (BOOL)entry:(OCTGroupModerationEntry *)a goesBefore:(OCTGroupModerationEntry *)b NS_SWIFT_NAME(goesBefore(_:_:));
/// Rule 19: SHA-256 over the 15 bytes of the label, then every entry in ascending order of its bytes.
+ (NSData *)digestOfEntries:(NSArray<OCTGroupModerationEntry *> *)entries NS_SWIFT_NAME(digest(_:));
/// Rule 1, by roles: the founder anyone but the founder, a moderator a member or an observer.
+ (BOOL)mayModerateWithActor:(NSInteger)actor target:(NSInteger)target NS_SWIFT_NAME(mayModerate(actor:target:));
/**
 * Rule 14, in its order, for the 74 bytes at `offset` from a sender: its role (toxcore's now), its key, the role of the
 * entry's key (toxcore's now, else the one kept, rule 1), and this device's clock in seconds. A taken entry is in the
 * store.
 */
+ (OCTGroupModerationTaken *)takeWithSenderRole:(NSInteger)senderRole
                                       senderKey:(nullable NSString *)senderKey
                                      targetRole:(NSInteger)targetRole
                                            data:(NSData *)data
                                          offset:(NSUInteger)offset
                                             now:(uint64_t)now
                                           store:(OCTGroupModerationStore *)store
    NS_SWIFT_NAME(take(senderRole:senderKey:targetRole:data:offset:now:store:));
/// Rule 13: for a ban, an unban or a purge, after the `at` held for the same key (its register, its purge; 0 with
/// none); for a deletion, now.
+ (uint64_t)writeAtWithKind:(OCTGroupModerationKind)kind heldAt:(uint64_t)heldAt now:(uint64_t)now
    NS_SWIFT_NAME(writeAt(kind:heldAt:now:));

// ---- what a device does with the entries (sections 6 and 7) ----

/// Rule 31: whether a purge of a key up to `at` takes a message of the group. Taken at the moment of the action (bit 0),
/// every message of that key held then; any other way, those whose time on this device is at most `at`.
+ (BOOL)purgeTakesWithKey:(NSString *)purgeKey at:(uint64_t)at moment:(BOOL)moment author:(NSString *)author time:(uint64_t)time
    NS_SWIFT_NAME(purgeTakes(key:at:moment:author:time:));
/**
 * Rules 32, 36 and 37 for a message of the group by `author`: `way` live, history or held, `what` a message, a file, an
 * edit, a reaction or the author's own delete; the anchor names it (nil: none); `time` is its time on this device in
 * seconds, and live it is now.
 */
+ (OCTGroupModerationAdmit *)admitsWithStore:(OCTGroupModerationStore *)store
                                      author:(NSString *)author
                                  anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                                      anchor:(nullable NSData *)anchor
                                         way:(NSString *)way
                                        what:(NSString *)what
                                        time:(uint64_t)time
                                         now:(uint64_t)now
    NS_SWIFT_NAME(admits(store:author:anchorKind:anchor:way:what:time:now:));
/**
 * Rules 30, 31 and 34: whether an entry takes a message of the group held here, ours too, by what its row keeps: its
 * author's key (64 hex digits of any case; nil, or any other string, for a row that kept none), the id of its text (0
 * for a file), the id of its file in hex (nil for a text), and its time on this device in seconds, as the chat shows it.
 * A deletion takes the text of its key that its id names, and the file of its id whose row keeps its key or none; a
 * purge every message of its key, at the moment of the action (`moment`), else those whose time is at most its `at`; a
 * ban and an unban take none (rule 32).
 */
+ (BOOL)entry:(OCTGroupModerationEntry *)entry
    takesRowOfAuthor:(nullable NSString *)author
              textId:(uint32_t)textId
           fileIdHex:(nullable NSString *)fileIdHex
                time:(uint64_t)time
              moment:(BOOL)moment NS_SWIFT_NAME(takes(_:author:textId:fileIdHex:time:moment:));

// ---- how the entries travel (section 5) ----

/// Rule 24: a manager that holds an entry sends the state to a peer that joins and is not an observer.
+ (BOOL)sendsStateWithOurRole:(NSInteger)ourRole held:(NSInteger)held peerRole:(NSInteger)peerRole
    NS_SWIFT_NAME(sendsState(ourRole:held:peerRole:));
/// When the state goes to a peer that joins (rule 24), in ms, for a random draw of 0 to 6,000 ms.
+ (int64_t)stateDelayMsForDrawMs:(int64_t)drawMs NS_SWIFT_NAME(stateDelayMs(drawMs:));
/// Rule 27: every entry held, in ascending order of its bytes, 18 to a packet, the last with bit 1; with none, one
/// packet with no entry and bit 1.
+ (NSArray<NSData *> *)answerPacketsOfEntries:(NSArray<OCTGroupModerationEntry *> *)held NS_SWIFT_NAME(answerPackets(_:));
/// Rule 28: what a manager does at the join of a key banned here, whose role is member or observer; nil otherwise.
+ (nullable OCTGroupModerationBanJoin *)banJoinWithOurRole:(NSInteger)ourRole banned:(BOOL)banned peerRole:(NSInteger)peerRole
    NS_SWIFT_NAME(banJoin(ourRole:banned:peerRole:));

// ---- our own device (section 8) ----

/// Rules 39 to 41: a kick whose target is our own peer, or a ban of our own key from a sender of a role, while we hold a
/// role in the group; `deleted`: the person deleted the group since.
+ (OCTGroupModerationSelfOutcome *)selfOutcomeWithOurKey:(BOOL)ourKey
                                                    kick:(BOOL)kick
                                              senderRole:(NSInteger)senderRole
                                                 ourRole:(NSInteger)ourRole
                                                 deleted:(BOOL)deleted
    NS_SWIFT_NAME(selfOutcome(ourKey:kick:senderRole:ourRole:deleted:));
/// Rule 40: joining a group again is refused while it is kept with the line of a ban.
+ (BOOL)refusesJoinWithLine:(nullable NSString *)line NS_SWIFT_NAME(refusesJoin(line:));

// ---- the screens (sections 2 and 9) ----

/// Rules 6 to 10: the sheet and its boxes, or nil for today's question.
+ (nullable OCTGroupModerationSheet *)sheetWithConnected:(BOOL)connected
                                                 ourRole:(NSInteger)ourRole
                                                messages:(NSArray<OCTGroupModerationSheetMessage *> *)messages
    NS_SWIFT_NAME(sheet(connected:ourRole:messages:));
/// Rule 43: kOCTGroupModerationItemBan, or ItemUnban for a key banned here; nil for neither.
+ (nullable NSString *)menuWithIsSelf:(BOOL)isSelf
                               banned:(BOOL)banned
                            connected:(BOOL)connected
                             keyKnown:(BOOL)keyKnown
                              ourRole:(NSInteger)ourRole
                           targetRole:(NSInteger)targetRole
    NS_SWIFT_NAME(menu(isSelf:banned:connected:keyKnown:ourRole:targetRole:));
/// Rules 44 and 45: how many keys the row Banned shows, for a manager while one is banned here; 0: no row.
+ (NSInteger)banListRowWithOurRole:(NSInteger)ourRole banned:(NSInteger)banned NS_SWIFT_NAME(banListRow(ourRole:banned:));
/// Rules 51 and 52: kOCTGroupModerationItemMakeModerator or ItemMakeMember, while the founder's word stands (`admin`)
/// and was checked by member proof (`checked`) and toxcore gives us the role moderator; nil for neither.
+ (nullable NSString *)founderItemWithAdmin:(BOOL)admin
                                    checked:(BOOL)checked
                                    ourRole:(NSInteger)ourRole
                                     isSelf:(BOOL)isSelf
                                     listed:(BOOL)listed
                                 targetRole:(NSInteger)targetRole
    NS_SWIFT_NAME(founderItem(admin:checked:ourRole:isSelf:listed:targetRole:));

@end

NS_ASSUME_NONNULL_END
