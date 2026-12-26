// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 1): the signature of a group's file by its author.
 * The author's history-signing key signs this pre-image of 220 bytes, numbers big-endian:
 *
 *     "KQ-FILESIG-1" || group_id(32) || author_pub(32) || file_id(32) || ts(8) || size(8)
 *     || sha256(file)(32) || sha256(name)(32) || sha256(tail)(32)
 *
 * `file_id` the 32 bytes of the file's 01 11 or 01 12, `ts` its `created` (docs/LARGE-FILES.md section 12), `size` the
 * size its BEGIN says or the length of the bytes of a 01 11, `name` the bytes of its name field up to the first zero
 * byte (all 255 when it has none), `tail` every byte of its BEGIN after the first 315, at most 12,303 (none for a 01 11).
 * A record of the file (02 53, OCTGroupFileRecord) carries the hash of the tail, not always the tail: the pre-image is
 * made from that hash then.
 *
 * Pure but for the read of a kept file; GroupFileSignatureTests runs the pre-images of the file vectors of
 * ngc_histsync_vectors.py and its file-signature-basic against it. The same rules as Android's GroupFileSignature.java.
 */

FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignaturePreimageLength;
/// The name field of a BEGIN and of a 01 11, and the most bytes of a name the pre-image takes.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureNameField;
/// The most bytes of the tail of a BEGIN: its 15 bytes and a poster of 12,288 (docs/LARGE-FILES.md section 11.3).
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureMaxTail;
/// A file's id and each hash of the pre-image.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureHashLength;

/**
 * KHANDAQ (GRP-28, rule 2): the signature of a file of v1 its author sends right after each offer of it (its 01 11 or
 * BEGIN), to the members the offer went to, lossless:
 *
 *     magic(6) 66 77 88 11 34 35 | 02 | 52 | file_id(32) | ts(8, big-endian) | sha256(32) | sig(64)
 *
 * `ts` and `sha256` the time and the hash of the whole file the pre-image holds, `sig` the author's signature over it. A
 * client before this drops the packet by its version and id.
 */
FOUNDATION_EXPORT const uint8_t kOCTGroupFileSignaturePacketId;
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignaturePacketLength;
/// Rule 3: an offer of a member's file waits this long for the 02 52 its author sends right after it, and this many
/// offers of all the groups wait at most, the oldest going first.
FOUNDATION_EXPORT const int64_t kOCTGroupFileSignatureOfferKeptMs;
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureOffersMost;
/// The bytes of a kept file read at once for its hash, each piece in its own autorelease pool (main, 23.12.2026: the
/// memory of the app grows with what it reads whole, task 48). A file of the second space is sealed in pieces of this
/// size (kOCTSpaceFilesChunkSize).
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureHashPiece;

/// What a reader takes of a 02 52 (rule 3).
@interface OCTGroupFileSignaturePacket : NSObject

@property (nonatomic, copy, readonly) NSData *fileId;
/// Upper case, as a row keeps it (groupMsgIdHashHex).
@property (nonatomic, copy, readonly) NSString *fileIdHex;
@property (nonatomic, assign, readonly) uint64_t timestamp;
@property (nonatomic, copy, readonly) NSData *fileSha256;
@property (nonatomic, copy, readonly) NSData *signature;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// What an offer of a file of v1, its BEGIN or its 01 11, says of the file that the pre-image takes (rule 3).
@interface OCTGroupFileOffer : NSObject

@property (nonatomic, copy, readonly) NSData *fileId;
/// Upper case, as a row keeps it (groupMsgIdHashHex).
@property (nonatomic, copy, readonly) NSString *fileIdHex;
/// Its `created`: the time of its author's row, in seconds (docs/LARGE-FILES.md section 12).
@property (nonatomic, assign, readonly) uint64_t created;
/// The size its BEGIN says, or the length of the bytes of a 01 11.
@property (nonatomic, assign, readonly) uint64_t size;
/// The name field up to its first zero byte, all 255 bytes when it has none.
@property (nonatomic, copy, readonly) NSData *name;
/// Every byte of a BEGIN after its first 315, at most 12,303; none for a 01 11.
@property (nonatomic, copy, readonly) NSData *tail;
/// The SHA-256 of the bytes a 01 11 carries, at most 36,701; nil for a BEGIN, whose bytes come after it.
@property (nonatomic, copy, readonly, nullable) NSData *dataSha256;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

@interface OCTGroupFileSignature : NSObject

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/// The pre-image of rule 1 of a file whose BEGIN had `tail` (empty for a 01 11); nil for a field of the wrong size, a
/// name over 255 bytes or one holding a zero byte, a tail over 12,303 bytes.
+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                                  fileId:(NSData *)fileId
                               timestamp:(uint64_t)timestamp
                                    size:(uint64_t)size
                              fileSha256:(NSData *)fileSha256
                                    name:(NSData *)name
                                    tail:(NSData *)tail
    NS_SWIFT_NAME(preimage(groupId:authorKey:fileId:timestamp:size:fileSha256:name:tail:));

/// The same from the hash of the tail, as a record (02 53) carries it, whether it sends the tail or withholds it.
+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                                  fileId:(NSData *)fileId
                               timestamp:(uint64_t)timestamp
                                    size:(uint64_t)size
                              fileSha256:(NSData *)fileSha256
                                    name:(NSData *)name
                              tailSha256:(NSData *)tailSha256
    NS_SWIFT_NAME(preimage(groupId:authorKey:fileId:timestamp:size:fileSha256:name:tailSha256:));

/// Rule 2: the 02 52 of the file `fileId`; nil for a field of the wrong size.
+ (nullable NSData *)packetWithFileId:(NSData *)fileId
                            timestamp:(uint64_t)timestamp
                           fileSha256:(NSData *)fileSha256
                            signature:(NSData *)signature
    NS_SWIFT_NAME(packet(fileId:timestamp:fileSha256:signature:));
/// Whether a packet of a group is a 02 52, of the right length or not: it goes to no other reader.
+ (BOOL)isFileSignaturePacket:(NSData *)data NS_SWIFT_NAME(isFileSignature(_:));
/// The packet as a reader takes it; nil for one of another length, to drop it without a word.
+ (nullable OCTGroupFileSignaturePacket *)readPacket:(NSData *)data NS_SWIFT_NAME(read(_:));
/// Rule 3: what a BEGIN of v1 or a 01 11 says for the pre-image, with the hash of the bytes of a 01 11; nil for any other
/// packet, a BEGIN of v2 among them, and for a BEGIN whose tail is over 12,303 bytes.
+ (nullable OCTGroupFileOffer *)offerOfPacket:(NSData *)data NS_SWIFT_NAME(offer(of:));
/// The pre-image of rule 1 of the file an offer names, with the time and the hash its 02 52 says.
+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                                   offer:(OCTGroupFileOffer *)offer
                               timestamp:(uint64_t)timestamp
                              fileSha256:(NSData *)fileSha256
    NS_SWIFT_NAME(preimage(groupId:authorKey:offer:timestamp:fileSha256:));

/**
 * The SHA-256 of the plain bytes of the file kept at `path`, never whole in memory: kOCTGroupFileSignatureHashPiece at a
 * time, each piece in its own autorelease pool, through OCTSpaceFiles for a file of the open second space, which keeps it
 * sealed. One read of a file at a time: an ask for a file another read has under way waits for that read and takes its
 * hash. Nil when the file cannot be read, and once it is gone or `stop`, asked before each piece, says YES. Off the main
 * thread.
 */
+ (nullable NSData *)sha256OfStoredFileAtPath:(NSString *)path stop:(nullable BOOL (^)(void))stop
    NS_SWIFT_NAME(sha256(storedFileAtPath:stop:));
/// The same with no stop but the file gone.
+ (nullable NSData *)sha256OfStoredFileAtPath:(NSString *)path NS_SWIFT_NAME(sha256(storedFileAtPath:));
/**
 * A stop for sha256OfStoredFileAtPath:stop: that asks `gone` on the main queue, at most once a second and never waiting
 * for its answer: YES from its first YES on. For what only the main thread reads, as the rows of the profile.
 */
+ (BOOL (^)(void))stopAskingMainQueue:(BOOL (^)(void))gone NS_SWIFT_NAME(stopAskingMainQueue(_:));

@end

/**
 * Rule 3: the offers of members' files that came, BEGINs of v1 and 01 11s, by group, file and the key of the peer they
 * came from: each waits kOCTGroupFileSignatureOfferKeptMs for the 02 52 its author sends right after it, at most
 * kOCTGroupFileSignatureOffersMost of them, the oldest going first; an offer of a file from a peer takes the place of the
 * one before. A 02 52 that verified over its offer stays with it, for a row of the file made after the packet came: the
 * row of a member's file is made after its packets, on the main queue. Main thread, as everything of an instance.
 */
@interface OCTGroupFileOffers : NSObject

- (void)noteOffer:(OCTGroupFileOffer *)offer
          fromKey:(NSString *)fromKey
         groupKey:(NSString *)groupKey
            nowMs:(int64_t)nowMs NS_SWIFT_NAME(note(_:fromKey:groupKey:nowMs:));
/// The offer of the file `fileIdHex` from the peer of `fromKey` that waits; nil for none.
- (nullable OCTGroupFileOffer *)offerOfFileIdHex:(NSString *)fileIdHex
                                         fromKey:(NSString *)fromKey
                                        groupKey:(NSString *)groupKey
                                           nowMs:(int64_t)nowMs NS_SWIFT_NAME(offer(fileIdHex:fromKey:groupKey:nowMs:));
/// Rule 5: the tail of the BEGIN of the file `fileIdHex` from the peer of `fromKey` that waits, when it says `size`:
/// the tail its author's own BEGIN gives the row of the history nobody named. Empty for a BEGIN with no tail; nil for
/// none, for a 01 11 and for a BEGIN of another size (Android's GroupFileSignature.tailOfBegin).
- (nullable NSData *)tailOfBeginOfFileIdHex:(NSString *)fileIdHex
                                    fromKey:(NSString *)fromKey
                                   groupKey:(NSString *)groupKey
                                       size:(uint64_t)size
                                      nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(tailOfBegin(fileIdHex:fromKey:groupKey:size:nowMs:));
/// A 02 52 verified over `offer` stays with it while it is the offer that waits.
- (void)holdPacket:(OCTGroupFileSignaturePacket *)packet
           ofOffer:(OCTGroupFileOffer *)offer
           fromKey:(NSString *)fromKey
          groupKey:(NSString *)groupKey NS_SWIFT_NAME(hold(_:of:fromKey:groupKey:));
/// The 02 52 that stays with the offer of the file `fileIdHex` from the peer of `fromKey`; nil for none.
- (nullable OCTGroupFileSignaturePacket *)heldPacketOfFileIdHex:(NSString *)fileIdHex
                                                        fromKey:(NSString *)fromKey
                                                       groupKey:(NSString *)groupKey
                                                          nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(heldPacket(fileIdHex:fromKey:groupKey:nowMs:));
/// How many offers wait at nowMs.
- (NSUInteger)countAtMs:(int64_t)nowMs NS_SWIFT_NAME(count(atMs:));

@end

NS_ASSUME_NONNULL_END
