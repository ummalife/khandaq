// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3): the map of a whole, the packet 02 6E. A message of a text to a
 * group that holds more than one message of the group goes as its parts (7.2), and right before the first of them its
 * author sends the group this map, lossless: how many parts it goes as, the bytes of each, the SHA-256 of them put
 * together, and the author's signature over that, by its history-signing key of the group (the key of 02 51 and
 * 02 02). A member of this version puts the parts together into one message by it (7.4); every client before this
 * drops it by its version and id (DESIGN-ngc-signed-history-sync.md section 5).
 *
 *     magic(6) 66 77 88 11 34 35 | 02 | 6E | flags 0 | N, 2 to 16 | N x u16 big-endian, the bytes of each part |
 *     sha256(32) of the parts put together | sig(64)
 *
 * 106 + 2N bytes. sig is Ed25519 over "KQ-WHOLE-1" || group_id(32) || author_pub(32) || the bytes 8 to 41 + 2N of
 * the map. The bytes of a part are the UTF-8 toxcore takes for its words, without the block of a topic
 * (docs/DESIGN-group-topics.md 12.2). The packet is pure: LongTextVectorsTests holds it against the mapWrites and
 * mapReads of tools/long-texts/long_text_vectors.json, as Android's GroupWholeMap and the reference
 * (build_long_text_vectors.py, whole_map and read_map).
 */

FOUNDATION_EXPORT const uint8_t kOCTGroupWholeMapPacketId;
/// A map names 2 to 16 parts: a message of its own needs none.
FOUNDATION_EXPORT const NSUInteger kOCTGroupWholeMapCountMin;
FOUNDATION_EXPORT const NSUInteger kOCTGroupWholeMapCountMax;
/// A part holds at most one message of the group.
FOUNDATION_EXPORT const NSUInteger kOCTGroupWholeMapPartBytesMax;
/// The parts hold at most this many bytes in all: 4096 units of three bytes each and a head of 1372.
FOUNDATION_EXPORT const NSUInteger kOCTGroupWholeMapWholeBytesMax;

/// What a member takes of a map (7.4 rule 1): the bytes of each part, their hash, and what its author signed.
@interface OCTGroupWholeMapRead : NSObject

@property (nonatomic, copy, readonly) NSArray<NSNumber *> *lengths;
@property (nonatomic, copy, readonly) NSData *sha;
/// The bytes 8 to 41 + 2N of the map.
@property (nonatomic, copy, readonly) NSData *signedBytes;
@property (nonatomic, copy, readonly) NSData *signature;

- (instancetype)initWithLengths:(NSArray<NSNumber *> *)lengths
                            sha:(NSData *)sha
                    signedBytes:(NSData *)signedBytes
                      signature:(NSData *)signature NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

@interface OCTGroupWholeMap : NSObject

/// The length of a map of `count` parts.
+ (NSUInteger)lengthForCount:(NSUInteger)count NS_SWIFT_NAME(length(count:));

/**
 * What the map of these parts says and its author signs after the group and its key, the bytes 8 to 41 + 2N: the
 * flags, the count, the bytes of each part and the SHA-256 of them put together. nil for parts no map names: fewer
 * than 2 or more than 16, one of no bytes or of more than a message of the group, more than 13660 bytes in all.
 */
+ (nullable NSData *)signedBytesOfParts:(NSArray<NSData *> *)parts NS_SWIFT_NAME(signedBytes(of:));

/// What the author signs: the domain, the group's chat id, the author's key in the group and the signed bytes.
+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                             signedBytes:(NSData *)signedBytes NS_SWIFT_NAME(preimage(groupId:authorKey:signedBytes:));

/// The map of the signed bytes and their signature, or nil when either has the wrong size.
+ (nullable NSData *)packetWithSignedBytes:(NSData *)signedBytes
                                 signature:(NSData *)signature NS_SWIFT_NAME(packet(signedBytes:signature:));

/// Whether a packet of a group is a map (02 6E), of the right form or not: it goes nowhere else.
+ (BOOL)isWholeMapPacket:(NSData *)data NS_SWIFT_NAME(isWholeMap(_:));

/**
 * The map as a member takes it (7.4 rule 1), or nil to drop it: not of 106 + 2N bytes, with a flag, with a count
 * below 2 or above 16, with a part of no bytes or of more than a message of the group, with parts of more than 13660
 * bytes in all.
 */
+ (nullable OCTGroupWholeMapRead *)readPacket:(NSData *)data NS_SWIFT_NAME(read(_:));

/// Whether the author whose history-signing key is `signingKey` signed the map in the group (7.4 rule 2).
+ (BOOL)map:(OCTGroupWholeMapRead *)map
    verifiesWithGroupId:(NSData *)groupId
              authorKey:(NSData *)authorKey
             signingKey:(NSData *)signingKey NS_SWIFT_NAME(verifies(_:groupId:authorKey:signingKey:));

/**
 * Rule 2: whether a map of the member whose key in the group is `authorKey` is taken in the group. It is dropped when
 * that member's history-signing key is known here, `signingKey`, and the signature does not verify with it; a map
 * whose author's key is not known yet, nil, is taken unchecked: the group's connection says who sent it, as it says
 * who sent a text (OCTGroupWholeReceiver; GroupWholeMap.admits on Android).
 */
+ (BOOL)admits:(nullable OCTGroupWholeMapRead *)map
       groupId:(nullable NSData *)groupId
     authorKey:(nullable NSData *)authorKey
    signingKey:(nullable NSData *)signingKey NS_SWIFT_NAME(admits(_:groupId:authorKey:signingKey:));

@end

NS_ASSUME_NONNULL_END
