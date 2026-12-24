// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): a file of a serve of the history that may get a
 * record (02 53), as its row says it: a file of ours, or a member's that came first hand. Read with the row on the queue
 * of the profile's realm; the plan of its serve gives it its record. Android's GroupFileRecordServer.Entry.
 */
@interface OCTGroupFileRecordFile : NSObject

/// The row's unique identifier.
@property (nonatomic, copy) NSString *rowId;
/// Where the row stands among the rows of its serve: after every row of a lower `place`, then of a lower `placeAfter`.
@property (nonatomic, assign) double place;
@property (nonatomic, assign) double placeAfter;
@property (nonatomic, copy) NSData *fileId;
/// The author's key in the group.
@property (nonatomic, copy) NSData *authorKey;
/// A file of ours: our own signing key signed it.
@property (nonatomic, assign) BOOL ours;
/// The author's name as the history sends it, the 25 bytes of its 01 03 without the zeros after it.
@property (nonatomic, copy) NSData *authorName;
@property (nonatomic, assign) uint64_t size;
/// The name the row keeps, which tells a voice note.
@property (nonatomic, copy) NSString *fileName;
/// The names its BEGIN or 01 11 may have carried, the likeliest first: the record carries the one its signature verifies
/// over, else the first.
@property (nonatomic, copy) NSArray<NSData *> *names;
/// When its row says the file was sent, in seconds (docs/LARGE-FILES.md section 12): the ts of a record not signed.
@property (nonatomic, assign) uint64_t sentTs;
/// What the signature its row keeps covers, and the signature (OCTMessageFile fileSigTs, fileSha256, fileSig,
/// fileTailSha256 and fileTail): 0 and nil when it keeps none.
@property (nonatomic, assign) int64_t sigTs;
@property (nonatomic, copy, nullable) NSData *fileSha256;
@property (nonatomic, copy, nullable) NSData *signature;
@property (nonatomic, copy, nullable) NSData *tailSha256;
@property (nonatomic, copy, nullable) NSData *tail;
/// This device holds the whole file and serves it to a member that asks it alone (flag bit 1): a file of ours that a
/// 01 14 gets, or a member's that a 02 54 gets (OCTGroupFileHolderServe holdsFile:groupNumber:nowMs:).
@property (nonatomic, assign) BOOL holds;
/// The end of its row (02 68, docs/AUTO-DELETE.md section 8), right before its record; nil for none.
@property (nonatomic, copy, nullable) NSData *end;
/// When its row ends, in ms since 1970 (OCTMessageAbstract autoDeleteExpires); 0 for never.
@property (nonatomic, assign) int64_t expiresMs;
/// Of the long part of a long catch-up (docs/NETWORK.md C6 rule 36), older than the 130 minutes: its record goes signed
/// or not at all, and no bytes of the file go with it, not even a 01 03.
@property (nonatomic, assign) BOOL longCatchUp;

/// Its record as the plan of its serve made it; nil for none.
@property (nonatomic, copy, readonly, nullable) NSData *record;

@end

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records of one serve, each sent at most once,
 * as Android's GroupFileRecordServer.Plan. A file of v1 with its id and its author gets one, never a file of the member
 * the serve is for; those of the newest 64 files by ts, with their tails while all of them stay within 512 KiB
 * (OCTGroupFileRecord servedOfCandidates:session:). A record is signed only when the signature its row keeps verifies over
 * what the record says, its name among it, with the key of its author this device knows (ours, or the one learned live):
 * every member that knows that key drops a record it does not verify. In the 130 minutes a file of one packet, which goes
 * whole too (01 03), gets a signed record or none, and so does every file of the long part of a long catch-up after
 * them, under one cap with them. A new member's session gives one to each file of its window it does not send whole
 * (docs/DESIGN-history-new-members.md rule 9), every tail withheld. One serve uses it, on one queue.
 */
@interface OCTGroupFileRecordPlan : NSObject

/**
 * The records of `files`, given in the order their rows stand: of the serve of the 130 minutes and of the long part
 * that follows them (the files of its longCatchUp), or of a new member's session (`session`). `askerKey`: the key of
 * the member the serve is for. `signingKey`: the signing key of the author of a file whose row keeps a signature, nil
 * when this device knows none.
 */
+ (instancetype)planOfFiles:(NSArray<OCTGroupFileRecordFile *> *)files
                    groupId:(NSData *)groupId
                   askerKey:(nullable NSData *)askerKey
                    session:(BOOL)session
                 signingKey:(NSData *_Nullable (^)(OCTGroupFileRecordFile *file))signingKey
    NS_SWIFT_NAME(plan(files:groupId:askerKey:session:signingKey:));

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/// How many records are still to go.
@property (nonatomic, assign, readonly) NSUInteger left;

/// The file of the row `rowId` whose record is still to go, taken; nil when the serve has none for it, or it went.
- (nullable OCTGroupFileRecordFile *)takeFileOfRow:(NSString *)rowId NS_SWIFT_NAME(takeFile(ofRow:));

/// The files whose records are still to go before the place given (a lower `place`, then a lower `placeAfter`), oldest
/// first, taken.
- (NSArray<OCTGroupFileRecordFile *> *)takeFilesBeforePlace:(double)place after:(double)placeAfter
    NS_SWIFT_NAME(takeFiles(before:after:));

/// The files whose records are still to go, oldest first, taken.
- (NSArray<OCTGroupFileRecordFile *> *)takeFilesLeft;

/// The files of the long part of a long catch-up whose records are still to go, taken: a plan of their own, which the
/// long part sends each from in its place. What stays is of the 130 minutes.
- (OCTGroupFileRecordPlan *)takeLongCatchUp NS_SWIFT_NAME(takeLongCatchUp());

@end

NS_ASSUME_NONNULL_END
