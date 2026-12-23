// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11): another member's text with its author's signature.
 * Right after each text it sends to a group, and again after it edits one, a client that signs its history sends
 *
 *     magic(6) 66 77 88 11 34 35 | 02 | 51 | msg_id(4) | ts(8, big-endian) | sig(64)
 *
 * to the group, lossless (rule 1): `msg_id` the id toxcore gave the text, `ts` the time its own row of the text holds in
 * whole seconds (the time its own 02 02 of the row carries), `sig` its history-signing key's signature over the pre-image
 * of section 4.3 of its key, that id, that time and the words. A member that knows the author's key keeps `ts` and `sig`
 * with the text it got live from that member with that id when the signature verifies over its words (rule 2), and a
 * serve of the row sends them as the author's 02 02 (rule 3). A client before this drops the packet by its version and
 * id (rule 6).
 *
 * The packet, the signatures that wait for their texts and the ones kept that wait to be written are pure;
 * GroupLiveSignatureTests runs the vectors live-signature-basic and live-signature-ts-32-bit of ngc_histsync_vectors.py
 * against them. The same rules as Android's GroupLiveSignature.java.
 */

FOUNDATION_EXPORT const uint8_t kOCTGroupLiveSignaturePacketId;
FOUNDATION_EXPORT const NSUInteger kOCTGroupLiveSignaturePacketLength;
FOUNDATION_EXPORT const NSUInteger kOCTGroupLiveSignatureSignatureLength;
/// A signature that came before its text waits for it this long (rule 2).
FOUNDATION_EXPORT const int64_t kOCTGroupLiveSignatureHoldMs;
/// The signatures of a group that wait for their texts at most, the oldest going first (rule 2).
FOUNDATION_EXPORT const NSUInteger kOCTGroupLiveSignatureHeldMost;
/// The texts of one member under one id that a signature is checked against, the newest first (as Android's ROWS_MOST).
FOUNDATION_EXPORT const NSUInteger kOCTGroupLiveSignatureRowsMost;
/// The signatures kept within this time go into the profile in one write (main, 23.12.2026: a stream of small writes
/// into the encrypted profile is what makes its memory grow, task 48).
FOUNDATION_EXPORT const NSTimeInterval kOCTGroupLiveSignatureWriteWindow;

/// What a reader takes of a packet: the id toxcore gave the text, the time its author's row holds, the signature.
@interface OCTGroupLiveSignaturePacket : NSObject

@property (nonatomic, assign, readonly) uint32_t messageId;
@property (nonatomic, assign, readonly) uint64_t timestamp;
@property (nonatomic, copy, readonly) NSData *signature;

- (instancetype)initWithMessageId:(uint32_t)messageId
                        timestamp:(uint64_t)timestamp
                        signature:(NSData *)signature NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

/// A signature kept for a row, which waits to be written: the row, the words it verified over, the signature.
@interface OCTGroupLiveSignatureKept : NSObject

@property (nonatomic, copy, readonly) NSString *rowId;
@property (nonatomic, copy, readonly) NSString *words;
@property (nonatomic, strong, readonly) OCTGroupLiveSignaturePacket *packet;

- (instancetype)init NS_UNAVAILABLE;

@end

@interface OCTGroupLiveSignature : NSObject

/// The packet of the text toxcore gave messageId, its row at `timestamp`; nil for a signature of another length.
+ (nullable NSData *)packetWithMessageId:(uint32_t)messageId timestamp:(uint64_t)timestamp signature:(NSData *)signature
    NS_SWIFT_NAME(packet(messageId:timestamp:signature:));
/// Whether a packet of a group is a live signature (02 51), of the right length or not: it goes to no other reader.
+ (BOOL)isLiveSignaturePacket:(NSData *)data NS_SWIFT_NAME(isLiveSignature(_:));
/// The packet as a reader takes it; nil for one of another length, to drop it without a word.
+ (nullable OCTGroupLiveSignaturePacket *)readPacket:(NSData *)data NS_SWIFT_NAME(read(_:));

/**
 * The signatures that came before their texts, by group (rule 2): each waits 60 s, at most 64 a group, the oldest going
 * first, and is then forgotten. Main thread, as everything of an instance.
 */
- (void)holdPacket:(OCTGroupLiveSignaturePacket *)packet
           fromKey:(NSString *)fromKey
          groupKey:(NSString *)groupKey
             nowMs:(int64_t)nowMs NS_SWIFT_NAME(hold(_:fromKey:groupKey:nowMs:));
/// The signatures of authorKey that wait for a text with messageId in the group, the oldest first; they stay until taken.
- (NSArray<OCTGroupLiveSignaturePacket *> *)packetsOfAuthorKey:(NSString *)authorKey
                                                     messageId:(uint32_t)messageId
                                                      groupKey:(NSString *)groupKey
                                                         nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(packets(authorKey:messageId:groupKey:nowMs:));
/// The signature its text took: out of the queue.
- (void)takePacket:(OCTGroupLiveSignaturePacket *)packet groupKey:(NSString *)groupKey NS_SWIFT_NAME(take(_:groupKey:));
/// How many signatures wait in the group at nowMs.
- (NSUInteger)heldInGroupKey:(NSString *)groupKey nowMs:(int64_t)nowMs NS_SWIFT_NAME(held(groupKey:nowMs:));

/**
 * A signature that verified over the words of a row, kept until the next write of the kept ones; one the row kept before
 * and nobody wrote yet gives it its place (rule 2: a row keeps one signature). YES when it is the first that waits: the
 * caller writes them all within kOCTGroupLiveSignatureWriteWindow.
 */
- (BOOL)keepPacket:(OCTGroupLiveSignaturePacket *)packet rowId:(NSString *)rowId words:(NSString *)words
    NS_SWIFT_NAME(keep(_:rowId:words:));
/// Every signature kept since the last write, out of the store, one a row.
- (NSArray<OCTGroupLiveSignatureKept *> *)takeKept NS_SWIFT_NAME(takeKept());
/// How many kept signatures wait to be written.
- (NSUInteger)keptCount;

@end

NS_ASSUME_NONNULL_END
