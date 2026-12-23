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
 * Pure; GroupFileSignatureTests runs the file-* vectors of ngc_histsync_vectors.py against it. The same rules as
 * Android's GroupFileSignature.java.
 */

FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignaturePreimageLength;
/// The name field of a BEGIN and of a 01 11, and the most bytes of a name the pre-image takes.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureNameField;
/// The most bytes of the tail of a BEGIN: its 15 bytes and a poster of 12,288 (docs/LARGE-FILES.md section 11.3).
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureMaxTail;
/// A file's id and each hash of the pre-image.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileSignatureHashLength;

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

/**
 * The SHA-256 of the plain bytes of the file kept at `path`, read 4 MiB at a time, never whole in memory: through
 * OCTSpaceFiles for a file of the open second space, which keeps it sealed. Nil when it cannot be read. Off the main
 * thread.
 */
+ (nullable NSData *)sha256OfStoredFileAtPath:(NSString *)path NS_SWIFT_NAME(sha256(storedFileAtPath:));

@end

NS_ASSUME_NONNULL_END
