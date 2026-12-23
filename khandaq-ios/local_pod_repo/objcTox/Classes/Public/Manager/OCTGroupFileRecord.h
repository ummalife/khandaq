// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 4): the record of a group's file in the history,
 * 02 53: 499 bytes and the tail of the file's BEGIN, numbers big-endian.
 *
 *     magic(6) 66 77 88 11 34 35 | 02 | 53 | file_id(32) | author_pub(32) | ts(8) | author name(25, zero padded)
 *     | flags(1) | size(8) | sha256(32) | sig(64) | name(255, zero padded) | sha256(tail)(32) | n(2) | tail(n)
 *
 * Flags: bit 0, signed (sha256 and sig hold; zeros when not); bit 1, the member that sends it holds the whole file and
 * serves it (rule 7); bit 2, the tail is withheld: its hash goes, n is 0 and nothing follows. The other bits are 0 when
 * sent and ignored when read. Every client before this drops the packet by its version and id.
 *
 * Pure; GroupFileRecordTests runs the file-record-* vectors of ngc_histsync_vectors.py against it. The same rules as
 * Android's GroupFileRecord.java.
 */

FOUNDATION_EXPORT const uint8_t kOCTGroupFileRecordPacketId;
/// A record without its tail.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileRecordHeaderLength;
FOUNDATION_EXPORT const uint8_t kOCTGroupFileRecordFlagSigned;
FOUNDATION_EXPORT const uint8_t kOCTGroupFileRecordFlagHolds;
FOUNDATION_EXPORT const uint8_t kOCTGroupFileRecordFlagWithheld;
/// One serve carries at most this many records (rule 4); a new member's session takes no more from its server.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileRecordsAServe;
/// The tails of the records of one serve stay within this many bytes, 512 KiB (rule 4).
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileRecordTailsAServe;

/// What one file of a serve gets (rule 4): no record, a record of a file without a tail, one with its tail, or one that
/// withholds it.
typedef NS_ENUM(NSInteger, OCTGroupFileRecordServed) {
    OCTGroupFileRecordServedNone = 0,
    OCTGroupFileRecordServedBare = 1,
    OCTGroupFileRecordServedTail = 2,
    OCTGroupFileRecordServedWithheld = 3,
};

/// A file a serve may give a record, as the cap of rule 4 weighs it.
@interface OCTGroupFileRecordCandidate : NSObject

/// The ts of its record.
@property (nonatomic, assign, readonly) uint64_t timestamp;
/// The length of the tail of its BEGIN the record would send, 0 for none.
@property (nonatomic, assign, readonly) NSUInteger tailLength;
@property (nonatomic, assign, readonly) BOOL isSigned;
/// Of the long catch-up of docs/NETWORK.md C6, which sends signed records only. iOS has no long catch-up yet; the
/// serve-cap cases have one.
@property (nonatomic, assign, readonly) BOOL longCatchUp;

- (instancetype)initWithTimestamp:(uint64_t)timestamp
                       tailLength:(NSUInteger)tailLength
                         isSigned:(BOOL)isSigned
                      longCatchUp:(BOOL)longCatchUp NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// What a record proves of its author (rule 5; section 4.4, rule 2).
typedef NS_ENUM(NSInteger, OCTGroupFileRecordProof) {
    /// Nobody signed it, or a member whose signing key this device never learned did.
    OCTGroupFileRecordProofNotProved = 0,
    /// Its author's signature verifies over its fields: its row is the author's.
    OCTGroupFileRecordProofProved = 1,
    /// Signed, and the signature does not verify with the key this device learned for its author: it is dropped.
    OCTGroupFileRecordProofForged = 2,
};

/// A record as a reader takes it.
@interface OCTGroupFileRecordPacket : NSObject

@property (nonatomic, copy, readonly) NSData *fileId;
/// Upper case, as a row keeps it (OCTMessageFile.groupMsgIdHashHex).
@property (nonatomic, copy, readonly) NSString *fileIdHex;
@property (nonatomic, copy, readonly) NSData *authorKey;
/// Upper case, as the history keeps an author's key.
@property (nonatomic, copy, readonly) NSString *authorKeyHex;
@property (nonatomic, assign, readonly) uint64_t timestamp;
/// The author's name field up to its first zero byte.
@property (nonatomic, copy, readonly) NSData *authorName;
/// The bits of its flags this client knows.
@property (nonatomic, assign, readonly) uint8_t flags;
@property (nonatomic, assign, readonly) uint64_t size;
/// The hash of the file and its author's signature; nil when the record is not signed.
@property (nonatomic, copy, readonly, nullable) NSData *fileSha256;
@property (nonatomic, copy, readonly, nullable) NSData *signature;
/// The name field up to its first zero byte, all 255 bytes when it has none: the bytes the signature covers.
@property (nonatomic, copy, readonly) NSData *name;
@property (nonatomic, copy, readonly) NSData *tailSha256;
/// The tail that came: none when it is withheld or the file has none.
@property (nonatomic, copy, readonly) NSData *tail;
@property (nonatomic, assign, readonly) BOOL isSigned;
@property (nonatomic, assign, readonly) BOOL holds;
@property (nonatomic, assign, readonly) BOOL withheld;
/// The name its row shows, read as the name of a BEGIN is: its UTF-8, "file" when it has none or it is no UTF-8.
@property (nonatomic, copy, readonly) NSString *displayName;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

@interface OCTGroupFileRecord : NSObject

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/**
 * The record, or nil when a field has the wrong size or the tail does not agree with its hash and the flags: never a
 * record that a reader drops. `fileSha256` and `signature` go only when `flags` say signed (zeros when not); `name` is
 * the name field up to its first zero byte (it holds none), at most 255 bytes; `tailSha256` the hash of the tail of the
 * file's BEGIN, of no bytes when it has none; `tail` the tail that goes: that tail, or none when it is withheld (bit 2)
 * or there is none.
 */
+ (nullable NSData *)packetWithFileId:(NSData *)fileId
                            authorKey:(NSData *)authorKey
                            timestamp:(uint64_t)timestamp
                           authorName:(NSData *)authorName
                                flags:(uint8_t)flags
                                 size:(uint64_t)size
                           fileSha256:(nullable NSData *)fileSha256
                            signature:(nullable NSData *)signature
                                 name:(NSData *)name
                           tailSha256:(NSData *)tailSha256
                                 tail:(NSData *)tail
    NS_SWIFT_NAME(packet(fileId:authorKey:timestamp:authorName:flags:size:fileSha256:signature:name:tailSha256:tail:));

/// Whether a packet of a group is a record of a file (02 53), of the right length or not: it goes to no other reader.
+ (BOOL)isFileRecordPacket:(NSData *)data NS_SWIFT_NAME(isFileRecord(_:));

/**
 * The record as a reader takes it, or nil to drop it (rule 5): a length other than 499 and n, an n over 12,303, a
 * withheld tail with an n other than 0 or the hash of no bytes, a tail that came whose bytes do not have its hash.
 */
+ (nullable OCTGroupFileRecordPacket *)readPacket:(NSData *)data NS_SWIFT_NAME(read(_:));

/// Whether a record says a size a file of v1 can have (rule 5): 1 byte to 200 MiB.
+ (BOOL)takesSize:(uint64_t)size NS_SWIFT_NAME(takesSize(_:));

/**
 * What each file of one serve gets, in the order given, as OCTGroupFileRecordServed numbers (rule 4, the serve-cap cases
 * of section 9): the newest 64 by ts get a record, those of the same ts in the order given, of which those of the long
 * catch-up only when signed. The newest of them carry their tails while all the tails of the serve stay within 512 KiB;
 * from the first whose tail would pass that, every older one withholds its tail. A new member's session (`session`)
 * withholds every tail. A file without a tail is bare and spends nothing. Android's GroupFileRecord.ofServe.
 */
+ (NSArray<NSNumber *> *)servedOfCandidates:(NSArray<OCTGroupFileRecordCandidate *> *)candidates
                                    session:(BOOL)session NS_SWIFT_NAME(served(_:session:));

@end

NS_ASSUME_NONNULL_END
