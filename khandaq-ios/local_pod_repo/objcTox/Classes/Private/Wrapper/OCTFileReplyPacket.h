// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// KHANDAQ (28.11.2026): the lossless custom packet id, between two friends, of the reply a file carries.
extern const uint8_t kOCTFileReplyPacketId;
/// KHANDAQ (28.11.2026): the NGC custom packet type, after the Khandaq magic and version, of the reply a group file
/// carries.
extern const uint8_t kOCTGroupFileReplyPacketType;
/// KHANDAQ (28.11.2026): the longest reply header either packet carries, in UTF-8 bytes.
extern const NSUInteger kOCTFileReplyHeaderMaxBytes;

/**
 * KHANDAQ (28.11.2026): the reply a file sent with the reply bar open carries: a voice note, a photo, a video or a
 * document that answers a message. The reply of a text lives in its text; a file has none, so the reply goes in a
 * packet of its own, which the Android and desktop clients send and read byte for byte the same
 * (groups-2811 SPEC, protocol v1):
 *
 *   one to one, lossless packet 191:
 *     [0] 191   [1] 'K'   [2] 'Q'   [3] version 1   [4] anchor 2 (a file)   [5..36] the Tox file id
 *     [37..40] time, seconds since 1970, u32 big endian   [41..] the reply header, UTF-8, 1..1300 bytes
 *
 *   group, NGC custom packet 0x45 (lossless):
 *     [0..5] 66 77 88 11 34 35   [6] version 1   [7] 0x45   [8] anchor 2 (a file)
 *     [9..40] the msg_id of the file's 0x11 or 0x12 packet   [41..44] time   [45..] the reply header
 *
 * The header is exactly the one a text reply carries with an empty body (MessageReplyHelper encode with an empty
 * body): "[KQ|<local id>|<key tail>|<time ms>|<name>]\n<preview>\n[KQ/end]\n". A packet whose header does not read
 * as a reply, or does not end exactly with "[KQ/end]\n", is not one, nor is one of any other version, anchor or
 * length. The time is information only.
 */
@interface OCTFileReplyPacket : NSObject

/// The file id, or the group file's msg_id: 64 uppercase hex characters.
@property (copy, nonatomic, readonly) NSString *fileIdHex;
@property (assign, nonatomic, readonly) uint32_t time;
@property (copy, nonatomic, readonly) NSString *header;

/**
 * Whether `header` is a reply header with an empty body: "[KQ|", a local id and a time that are whole numbers, the
 * "[KQ/end]" footer and one "\n" at its very end, and 1..1300 bytes of UTF-8.
 */
+ (BOOL)isReplyHeader:(nullable NSString *)header;

/// The one-to-one packet (191), nil when the file id is not 64 hex characters or the header is not a reply header.
+ (nullable NSData *)friendPacketWithFileIdHex:(NSString *)fileIdHex time:(uint32_t)time header:(NSString *)header;

/// The group packet (0x45), nil when the msg_id is not 64 hex characters or the header is not a reply header.
+ (nullable NSData *)groupPacketWithFileIdHex:(NSString *)fileIdHex time:(uint32_t)time header:(NSString *)header;

/// The reply a one-to-one packet carries, nil for anything else.
+ (nullable instancetype)replyWithFriendBytes:(const uint8_t *)bytes length:(size_t)length;

/// The reply a group packet carries, nil for anything else.
+ (nullable instancetype)replyWithGroupPacket:(NSData *)packet;

/// Whether a group packet is of this kind (the Khandaq magic, version 1 and 0x45), well formed or not.
+ (BOOL)isGroupFileReplyPacket:(NSData *)packet;

@end

/**
 * KHANDAQ (28.11.2026): the replies that came before the file they belong to: a group file whose live packet is still
 * being stored, or one whose BEGIN has not come. Each is kept two minutes, by its sender's key and the file id, and at
 * most 64 of them, the oldest going first. Main thread, as the Realm the rows live in.
 */
@interface OCTFileReplyWaitingStore : NSObject

/// 120 seconds and 64 replies, on the system uptime.
- (instancetype)init;

/// `clock` gives the time in seconds; only its differences count.
- (instancetype)initWithLifetime:(NSTimeInterval)lifetime
                        capacity:(NSUInteger)capacity
                           clock:(NSTimeInterval (^)(void))clock NS_DESIGNATED_INITIALIZER;

/// Keeps the header until the row of the file appears; a header kept before for the same file is replaced.
- (void)keepHeader:(NSString *)header forSenderKey:(NSString *)senderKey fileIdHex:(NSString *)fileIdHex;

/// The header kept for the file and its sender, taken out of the store; nil when none is, or it has expired.
- (nullable NSString *)takeHeaderForSenderKey:(NSString *)senderKey fileIdHex:(NSString *)fileIdHex;

/// How many replies wait now.
@property (assign, nonatomic, readonly) NSUInteger count;

@end

NS_ASSUME_NONNULL_END
