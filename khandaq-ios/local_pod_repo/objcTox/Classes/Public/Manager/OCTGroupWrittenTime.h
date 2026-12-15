// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, version 6): a text of a group that waited on its author's
 * device, while the group took no text, says when it was written. Its words never change: its author sends the packet
 * 02 69 right after it, to the group, lossless, when toxcore took it more than 10 s after it was written; a member dates
 * the text by that time, never later than it came (tssent, which shownDateInterval reads), and keeps it where it came.
 * A client before this drops the packet and dates the text by when it came, as before.
 *
 *     magic(6) 66 77 88 11 34 35 | 02 | 69 | anchor(32): message id(4) + 28 zero bytes | written u64 (Unix ms)
 *
 * The packet and its rules are pure; GroupWrittenTimeTests runs the `written` cases of
 * tools/message-time-edit/time_edit_vectors.json against them. The same rules as Android's GroupWrittenTime.java and the
 * desktop's Air::WrittenTime.
 */

FOUNDATION_EXPORT const uint8_t kOCTGroupWrittenTimePacketId;
FOUNDATION_EXPORT const NSUInteger kOCTGroupWrittenTimePacketLength;
/// A text of ours that went more than this after it was written says when (rule 2).
FOUNDATION_EXPORT const int64_t kOCTGroupWrittenTimeWaitMs;
/// A packet that came before its text waits for it this long (rule 3).
FOUNDATION_EXPORT const int64_t kOCTGroupWrittenTimeHoldMs;
/// The packets of a group that wait for their texts at most, the oldest going first (rule 3).
FOUNDATION_EXPORT const NSUInteger kOCTGroupWrittenTimeHeldMost;
/// A time more than this before the text came is not believed (rule 5).
FOUNDATION_EXPORT const int64_t kOCTGroupWrittenTimeOldestMs;

/// What a reader takes of a packet: the id toxcore gave the text and when it was written.
@interface OCTGroupWrittenTimePacket : NSObject

@property (nonatomic, assign, readonly) uint32_t messageId;
@property (nonatomic, assign, readonly) int64_t writtenMs;

- (instancetype)initWithMessageId:(uint32_t)messageId writtenMs:(int64_t)writtenMs NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;

@end

@interface OCTGroupWrittenTime : NSObject

/// The packet of the text toxcore gave messageId, written at writtenMs.
+ (NSData *)packetWithMessageId:(uint32_t)messageId writtenMs:(int64_t)writtenMs
    NS_SWIFT_NAME(packet(messageId:writtenMs:));
/// Whether a packet of a group is a written time (02 69), of the right length or not: it goes to no other reader.
+ (BOOL)isWrittenTimePacket:(NSData *)data NS_SWIFT_NAME(isWrittenTime(_:));
/// The packet as a reader takes it; nil to drop it without a word (rules 1 and 5).
+ (nullable OCTGroupWrittenTimePacket *)readPacket:(NSData *)data NS_SWIFT_NAME(read(_:));

/// Whether a text of ours says when it was written: toxcore took it more than 10 s after (rule 2).
+ (BOOL)goesWithWrittenMs:(int64_t)writtenMs wentMs:(int64_t)wentMs NS_SWIFT_NAME(goes(writtenMs:wentMs:));

/**
 * Whether a member's text takes the time of a packet that came from fromKey (rules 3 to 5): only from the text's own
 * author, for its id, by a text that says no time of its own (sentMs 0: a record of the history keeps its record's,
 * and a second packet changes nothing), never a time more than 30 days before it came. One written after it came is
 * taken: the text is still dated by when it came (shownDateInterval). Keys in any case.
 */
+ (BOOL)textOfAuthorKey:(NSString *)authorKey
              messageId:(uint32_t)messageId
              arrivedMs:(int64_t)arrivedMs
                 sentMs:(int64_t)sentMs
       takesPacketFromKey:(NSString *)fromKey
                 packet:(OCTGroupWrittenTimePacket *)packet
    NS_SWIFT_NAME(takes(authorKey:messageId:arrivedMs:sentMs:fromKey:packet:));

/**
 * The packets that came before their texts, by group (rule 3): each waits 60 s, at most 64 a group, the oldest going
 * first, and is then forgotten. Main thread.
 */
- (void)holdPacket:(OCTGroupWrittenTimePacket *)packet
           fromKey:(NSString *)fromKey
          groupKey:(NSString *)groupKey
             nowMs:(int64_t)nowMs NS_SWIFT_NAME(hold(_:fromKey:groupKey:nowMs:));
/// The packet of authorKey that waits for the text with messageId in the group, out of the queue; nil for none.
- (nullable OCTGroupWrittenTimePacket *)takePacketOfAuthorKey:(NSString *)authorKey
                                                    messageId:(uint32_t)messageId
                                                     groupKey:(NSString *)groupKey
                                                        nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(take(authorKey:messageId:groupKey:nowMs:));
/// How many packets wait in the group at nowMs.
- (NSUInteger)heldInGroupKey:(NSString *)groupKey nowMs:(int64_t)nowMs NS_SWIFT_NAME(held(groupKey:nowMs:));

@end

NS_ASSUME_NONNULL_END
