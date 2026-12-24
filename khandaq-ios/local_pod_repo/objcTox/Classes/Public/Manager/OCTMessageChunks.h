// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.3): a text to a person longer than one Tox message goes whole, in chunks: the
 * friend custom lossless packets 182, [182][message id 8][index u16 BE][count u16 BE][1 to 1360 bytes of the payload].
 * The payload is [msgV3 hash 32][sent, unix seconds, u32 BE][the text, UTF-8], cut in its order, and the message id is
 * the first 8 bytes of the hash. The receiver takes the text as a msgV3 text with that hash and time: its receipt comes
 * as for any msgV3 text, and a copy sent again is dropped by its hash. Android's MessageChunker is the other side;
 * AntidoteTests holds this one to tools/long-texts/long_text_vectors.json. Android acknowledges every chunk it takes
 * with 183, which no sender reads: this client neither sends nor reads it.
 */
FOUNDATION_EXPORT const uint8_t kOCTMessageChunkPacketId;
FOUNDATION_EXPORT const uint8_t kOCTMessageChunkAckPacketId;
/// [182][message id 8][index u16][count u16].
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkHeaderBytes;
/// The most of a payload one chunk carries: 1373, the most a lossless packet carries, less the header.
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkBytesMax;
/// What a sender puts in every chunk but the last.
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkSendBytes;
/// The most chunks of one text.
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkCountMax;
/// [hash 32][sent u32] in front of the text.
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkPayloadPrefixBytes;
/// The longest payload of one text, its prefix included: 1 MiB.
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkPayloadBytesMax;
/// Texts being put together at once, of one friend and in all.
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkAssembliesPerFriend;
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkAssembliesAll;
/// The bytes all the texts being put together hold at most: 8 MiB.
FOUNDATION_EXPORT const NSUInteger kOCTMessageChunkHeldBytesMax;
/// A text being put together that is fed nothing for longer than this is dropped.
FOUNDATION_EXPORT const int64_t kOCTMessageChunkAssemblyIdleMs;

/// A text put together from its chunks.
@interface OCTChunkedText : NSObject

/// Its msgV3 hash, 64 hex digits in upper case.
@property (copy, nonatomic, readonly) NSString *msgv3HashHex;
/// When it was sent, unix seconds; 0 for the bare text of an earlier sender, which carries no time.
@property (assign, nonatomic, readonly) uint32_t sent;
@property (copy, nonatomic, readonly) NSString *text;

- (instancetype)init NS_UNAVAILABLE;

@end

@interface OCTMessageChunks : NSObject

/**
 * The packets 182 of `text` under the msgV3 hash `hash` (32 bytes), sent at `sent`, in their order, with `chunkBytes` of
 * the payload in every one but the last. nil for a hash of another length, a chunk of no bytes or of more than
 * kOCTMessageChunkBytesMax, words that are not Unicode, or a payload longer than kOCTMessageChunkPayloadBytesMax or of
 * more than kOCTMessageChunkCountMax chunks.
 */
+ (nullable NSArray<NSData *> *)packetsWithHash:(NSData *)hash
                                           sent:(uint32_t)sent
                                           text:(NSString *)text
                                     chunkBytes:(NSUInteger)chunkBytes
    NS_SWIFT_NAME(packets(hash:sent:text:chunkBytes:));

/// Whether chunks carry `text`: its payload is at most kOCTMessageChunkPayloadBytesMax.
+ (BOOL)canCarryText:(NSString *)text NS_SWIFT_NAME(canCarry(text:));

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * The texts being put together from their chunks, by friend and message id (docs/LONG-TEXTS.md 4.3, the receiver's rules
 * 1 to 5). A packet shorter than the header, with a count of 0 or of more than kOCTMessageChunkCountMax, an index not below
 * its count, or no chunk or a chunk longer than kOCTMessageChunkBytesMax is dropped; so is a chunk whose count differs
 * from the first one's and one held already. A new text pushes out the one fed longest ago, of its friend first, past
 * kOCTMessageChunkAssembliesPerFriend of theirs or kOCTMessageChunkAssembliesAll in all; a text over
 * kOCTMessageChunkPayloadBytesMax, or one that would take the bytes held past kOCTMessageChunkHeldBytesMax, is dropped;
 * so is one fed nothing for longer than kOCTMessageChunkAssemblyIdleMs, and a whole one whose words are not UTF-8. A
 * whole payload that opens with its message id and is at least kOCTMessageChunkPayloadPrefixBytes long is the hash, the
 * time and the words; any other is an earlier sender's bare text, its hash SHA-256 of the message id and the payload.
 * Any thread.
 */
@interface OCTMessageChunkAssembler : NSObject

/// One packet 182 of `friendNumber`, at `nowMs` of a steady clock: the text once its last chunk came, else nil.
- (nullable OCTChunkedText *)takePacket:(NSData *)packet friendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs
    NS_SWIFT_NAME(take(packet:friendNumber:atMs:));

/// How many texts are being put together now.
@property (assign, nonatomic, readonly) NSUInteger count;
/// The bytes of their chunks.
@property (assign, nonatomic, readonly) NSUInteger heldBytes;

@end

NS_ASSUME_NONNULL_END
