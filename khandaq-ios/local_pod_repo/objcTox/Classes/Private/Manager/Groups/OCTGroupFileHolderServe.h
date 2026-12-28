// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// The day a member serves another member's file from its signed time, in seconds.
FOUNDATION_EXPORT const int64_t kOCTGroupFileHolderDaySeconds;
/// The most times a member sends one file whole to one member in a day.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileHolderWholeServesADay;

/// What a member does with a 02 54 (ngc_histsync_vectors.holder_answer).
typedef NS_ENUM(NSInteger, OCTGroupFileHolderAnswer) {
    /// Nothing.
    OCTGroupFileHolderAnswerNothing = 0,
    /// Its BEGIN, then its chunks.
    OCTGroupFileHolderAnswerWhole = 1,
    /// The chunks asked.
    OCTGroupFileHolderAnswerChunks = 2,
    /// The chunks asked join the serve of this file to this member that runs.
    OCTGroupFileHolderAnswerJoins = 3,
    /// The file is its own: answered as its 01 14 is.
    OCTGroupFileHolderAnswerAuthor = 4,
};

/// What a member serves of another member's file now.
typedef NS_ENUM(NSInteger, OCTGroupFileHolderServing) {
    OCTGroupFileHolderServingNothing = 0,
    /// This file to this member.
    OCTGroupFileHolderServingThis = 1,
    /// Another file, or to another member.
    OCTGroupFileHolderServingOther = 2,
};

/// What decides the answer to one 02 54: the inputs of a holder-serve case of ngc_histsync_vectors.py.
@interface OCTGroupFileHolderCase : NSObject

/// It came to this member alone.
@property (nonatomic, assign) BOOL alone;
/// It asks for the whole file, else for chunks.
@property (nonatomic, assign) BOOL asksWhole;
/// The file is this member's own.
@property (nonatomic, assign) BOOL own;
/// This member keeps the author's signature over the name and the tail it would send.
@property (nonatomic, assign) BOOL signature;
/// The whole file is here with the signed hash.
@property (nonatomic, assign) BOOL signedHashHere;
/// The file's age by its signed time, in seconds.
@property (nonatomic, assign) int64_t ageSeconds;
@property (nonatomic, assign) BOOL privateFile;
/// Deleted here.
@property (nonatomic, assign) BOOL deleted;
/// Restored from a backup.
@property (nonatomic, assign) BOOL restored;
/// Its row ended by auto-delete, or ends in 60 s or less (docs/AUTO-DELETE.md section 8, rule 1).
@property (nonatomic, assign) BOOL ends;
/// Its downloads setting would take the file by itself now.
@property (nonatomic, assign) BOOL takes;
@property (nonatomic, assign) OCTGroupFileHolderServing serving;
/// The times this member sent this file whole to the member that asks in the last 24 hours.
@property (nonatomic, assign) NSUInteger wholeSent;
/// KHANDAQ (GRP-28, docs/NETWORK.md rule 74): the group's privacy reads as private.
@property (nonatomic, assign) BOOL privateGroup;
/// Its history for new members is held Visible here (docs/DESIGN-history-new-members.md rules 3, 4 and 14).
@property (nonatomic, assign) BOOL visible;
/// This member first saw the member that asks in the group, and by how many seconds before the file's signed time.
@property (nonatomic, assign) BOOL seen;
@property (nonatomic, assign) int64_t seenBeforeSeconds;
/// This member holds the member that asks banned there.
@property (nonatomic, assign) BOOL banned;
/// By how many seconds the time this device first ran with the condition of a private group comes before the file's
/// signed time.
@property (nonatomic, assign) int64_t ruleBeforeSeconds;

@end

/// A file of a group that a 02 54 asks for, as this device reads it on the main thread: what rule 7 weighs and what a
/// serve sends.
@interface OCTGroupFileHolderFile : NSObject

/// Its id, 64 hex digits.
@property (nonatomic, copy) NSString *fileIdHex;
/// A file of ours: asked as its author.
@property (nonatomic, assign) BOOL own;
@property (nonatomic, assign) uint64_t size;
/// Its chunks, as its BEGIN of v1 says them.
@property (nonatomic, assign) NSUInteger totalChunks;
/// The hash its author signed, 32 bytes, or nil.
@property (nonatomic, copy, nullable) NSData *fileSha256;
/// The author's signature this device keeps covers `signedName` and `tail`.
@property (nonatomic, assign) BOOL signature;
/// All its bytes are here, at `path`.
@property (nonatomic, assign) BOOL whole;
/// The time its author signed, in seconds. KHANDAQ (GRP-28, rule 7 in a private group): for a file of ours of v2, which
/// no one signs, the time its row shows.
@property (nonatomic, assign) int64_t sigTs;
@property (nonatomic, assign) BOOL privateFile;
@property (nonatomic, assign) BOOL deleted;
@property (nonatomic, assign) BOOL restored;
@property (nonatomic, assign) BOOL ends;
@property (nonatomic, assign) BOOL takes;
/// What a serve sends: the bytes at its path, the name and the tail its author signed.
@property (nonatomic, copy, nullable) NSString *path;
@property (nonatomic, copy, nullable) NSData *signedName;
@property (nonatomic, copy, nullable) NSData *tail;

@end

/// What a member reads to answer a 02 54 and how it sends: the app's (OCTSubmanagerGroupsImpl), or a test's own. Called on
/// the main thread.
@protocol OCTGroupFileHolderDevice <NSObject>

/// The key of the member of the peer, or nil when it cannot be read.
- (nullable NSString *)holderMemberKeyOfGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
    NS_SWIFT_NAME(holderMemberKey(groupNumber:peerId:));

/// The file of the group with that id, ours or a member's, a file of v1, as it is now; nil for none.
- (nullable OCTGroupFileHolderFile *)holderFileOfGroupNumber:(uint32_t)groupNumber
                                                   fileIdHex:(NSString *)fileIdHex
                                                       nowMs:(uint64_t)nowMs
    NS_SWIFT_NAME(holderFile(groupNumber:fileIdHex:nowMs:));

/// Reads the file for its signed hash off the main thread, then calls `then` on the main thread; NO when it cannot start.
- (BOOL)holderHashFile:(OCTGroupFileHolderFile *)file then:(void (^)(BOOL good))then NS_SWIFT_NAME(holderHash(file:then:));

/// Answers the request as the author answers its 01 14 (OCTNgcGroupFileTransfer).
- (void)holderAnswerAsAuthorWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId request:(NSData *)request
    NS_SWIFT_NAME(holderAnswerAsAuthor(groupNumber:peerId:request:));

/// Sends the file to the member of the peer alone: whole when `chunks` is nil, else the chunks asked.
- (void)holderServeFile:(OCTGroupFileHolderFile *)file
            groupNumber:(uint32_t)groupNumber
                 peerId:(uint32_t)peerId
                 chunks:(nullable NSIndexSet *)chunks
    NS_SWIFT_NAME(holderServe(file:groupNumber:peerId:chunks:));

/// Whether a send of the file to the peer is queued or runs.
- (BOOL)holderServesFileIdHex:(NSString *)fileIdHex groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
    NS_SWIFT_NAME(holderServes(fileIdHex:groupNumber:peerId:));

/// KHANDAQ (GRP-28, docs/NETWORK.md rule 74): whether the group's privacy reads as private.
- (BOOL)holderPrivateGroupOfGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(holderPrivateGroup(groupNumber:));

/// Whether this device holds the group's history for new members Visible.
- (BOOL)holderVisibleOfGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(holderVisible(groupNumber:));

/// When this device first saw the member of the key in the group, in Unix seconds; 0 for never, or forgotten at a
/// removal or a ban.
- (NSTimeInterval)holderFirstSightOfGroupNumber:(uint32_t)groupNumber memberKey:(NSString *)memberKey
    NS_SWIFT_NAME(holderFirstSight(groupNumber:memberKey:));

/// Whether this device holds the member of the key banned in the group.
- (BOOL)holderBannedOfGroupNumber:(uint32_t)groupNumber memberKey:(NSString *)memberKey
    NS_SWIFT_NAME(holderBanned(groupNumber:memberKey:));

/// When this device first ran with the condition of rule 7 in a private group, in Unix seconds, kept once: written now
/// when none is kept.
- (int64_t)holderPrivateRuleSince NS_SWIFT_NAME(holderPrivateRuleSince());

@end

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): a member serves another member's file it holds
 * on a request to it alone, 02 54 (OCTGroupFileHolderRequest), as the author does (docs/LARGE-FILES.md section 5): a BEGIN
 * with the author's file_id, its signed time as created, the name and the tail the signature covers, then the chunks, to
 * that member alone at the pace of a group's files. It never sends 02 52, the author's packet alone.
 *
 * It answers only while it keeps the author's signature over the name and the tail it would send and the whole file is
 * here with the signed hash, checked in this run (after a restart the file is hashed again before it goes); within a day
 * of the signed time; for a file not private, not deleted here and not restored from a backup, whose row has no
 * auto-delete end within 60 s; when its downloads setting would take that file by itself now; while it sends no other
 * member's file (the chunks asked by the member it sends this file to join that send); the whole file to one member at
 * most twice a day, and chunks only to a member it sent the file whole that day, counted in memory by the member's key.
 * Its own file it answers as its 01 14, for a file of v1. A 02 54 that came to the whole group is dropped by its caller.
 *
 * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): in a group whose privacy reads as private and whose history for new
 * members this device does not hold Visible, it answers, its own file too, only a member it first saw there before the
 * file's signed time and does not hold banned, for a file signed after the time this device first ran with that
 * condition; an earlier file as before. The author asks the same of a 01 14 of its own file
 * (answersOwnFile:groupNumber:memberKey:).
 *
 * Android's GroupFileHolderServe, as an object of the submanager: its memories are in this run, by group number, at
 * most 1024 entries each, the least used going first.
 */
@interface OCTGroupFileHolderServe : NSObject

@property (nonatomic, weak, nullable) id<OCTGroupFileHolderDevice> device;
/// Now, in ms since 1970; a test sets its own.
@property (nonatomic, copy) uint64_t (^nowMsBlock)(void);

/// What a member does with a 02 54 (rule 7).
+ (OCTGroupFileHolderAnswer)answerOfCase:(OCTGroupFileHolderCase *)c NS_SWIFT_NAME(answer(of:));

/// A 02 54 that came to us alone from the peer: answered as rule 7 says. Main thread.
- (void)takeRequest:(NSData *)packet groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
    NS_SWIFT_NAME(takeRequest(_:groupNumber:peerId:));

/**
 * KHANDAQ (GRP-28, rule 7 in a private group): whether this device answers the member of `memberKey` for its own file
 * `file`, whose `sigTs` is its signed time: NO only in a group whose privacy reads as private and whose history for new
 * members it does not hold Visible, for a file signed after the time it first ran with that condition, to a member it
 * did not first see there before that time or holds banned. Main thread.
 */
- (BOOL)answersOwnFile:(OCTGroupFileHolderFile *)file
           groupNumber:(uint32_t)groupNumber
             memberKey:(nullable NSString *)memberKey NS_SWIFT_NAME(answers(ownFile:groupNumber:memberKey:));

/**
 * Whether this device holds the whole file of another member and serves it to a member that asks it alone: the bit 1 of
 * the records it sends of it (rule 4). Bytes this run did not read are read when one asks, before they go.
 */
- (BOOL)holdsFile:(OCTGroupFileHolderFile *)file groupNumber:(uint32_t)groupNumber nowMs:(uint64_t)nowMs
    NS_SWIFT_NAME(holds(file:groupNumber:nowMs:));

/// Whether the bytes of the file had the hash `sha256` in this run: @YES, @NO, or nil when they were not read for it.
- (nullable NSNumber *)checkedFileIdHex:(NSString *)fileIdHex groupNumber:(uint32_t)groupNumber sha256:(NSData *)sha256
    NS_SWIFT_NAME(checked(fileIdHex:groupNumber:sha256:));

/// The bytes of the file had the hash `sha256`, or not, read in this run.
- (void)setChecked:(BOOL)good fileIdHex:(NSString *)fileIdHex groupNumber:(uint32_t)groupNumber sha256:(NSData *)sha256
    NS_SWIFT_NAME(setChecked(_:fileIdHex:groupNumber:sha256:));

@end

NS_ASSUME_NONNULL_END
