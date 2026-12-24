// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.2): the edit of a text to a person, the friend custom lossless packet 186. An
 * edit of up to kOCTFriendEditV1Bytes of UTF-8 goes as version 1, [186]['K']['Q'][1][msgV3 hash 32][edit time, unix
 * seconds, u32 BE][the new text]; a longer one as version 2, [186]['K']['Q'][2][hash 32][time u32][index][count][a slice
 * of 1 to kOCTFriendEditSliceBytes bytes of the new text's UTF-8], cut every kOCTFriendEditSliceBytes bytes, through a
 * character where one falls there, in up to kOCTFriendEditCountMax packets sent at once, in order. A client before this
 * version reads only version 1: an edit longer than kOCTFriendEditV1Bytes reaches only clients of this version (6.3).
 * Android's EditSlices and HelperMessageEdit are the other side; AntidoteTests holds both to
 * tools/long-texts/long_text_vectors.json.
 */
FOUNDATION_EXPORT const uint8_t kOCTFriendEditPacketId;
/// The longest new text of version 1, in bytes.
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditV1Bytes;
/// The header of version 1, and of version 2.
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditV1HeaderBytes;
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditV2HeaderBytes;
/// The longest slice of version 2, and the most packets of one edit.
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditSliceBytes;
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditCountMax;
/// The longest new text version 2 carries: 16 slices of 1331 bytes.
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditTextBytesMax;
/// Edits of version 2 being put together at once, of one friend and in all.
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditAssembliesPerFriend;
FOUNDATION_EXPORT const NSUInteger kOCTFriendEditAssembliesAll;
/// An edit being put together that is fed nothing for this long is dropped.
FOUNDATION_EXPORT const int64_t kOCTFriendEditAssemblyIdleMs;

/// An edit as its packets carry it.
@interface OCTFriendEdit : NSObject

/// 1 or 2.
@property (assign, nonatomic, readonly) uint8_t version;
/// The msgV3 hash of the text it changes, 64 hex digits in upper case.
@property (copy, nonatomic, readonly) NSString *msgv3HashHex;
/// When it was made, unix seconds.
@property (assign, nonatomic, readonly) uint32_t editTime;
/// The new text.
@property (copy, nonatomic, readonly) NSString *text;

- (instancetype)init NS_UNAVAILABLE;

@end

@interface OCTEditSlices : NSObject

/**
 * The packets of the edit to the text of the msgV3 hash `hash` (32 bytes) whose new words are `text`, made at
 * `editTime`: one of version 1 up to kOCTFriendEditV1Bytes, else those of version 2. nil for a hash of another length,
 * no words, words that are not Unicode, or more than kOCTFriendEditTextBytesMax bytes of them.
 */
+ (nullable NSArray<NSData *> *)packetsWithHash:(NSData *)hash editTime:(uint32_t)editTime text:(NSString *)text
    NS_SWIFT_NAME(packets(hash:editTime:text:));

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * The edits of the packets 186 a friend sends (docs/LONG-TEXTS.md 6.2, the receiver's rules 1 to 4). Version 1 is taken
 * at once: at least one byte and at most kOCTFriendEditV1Bytes of UTF-8. Version 2 is put together by friend, hash and
 * time: a packet shorter than kOCTFriendEditV2HeaderBytes and one byte, with a count of 0 or of more than
 * kOCTFriendEditCountMax, an index not below its count or a slice longer than kOCTFriendEditSliceBytes is dropped; so is a
 * slice whose count differs from the first one's and one held already, an edit whose words are not UTF-8, and one fed
 * nothing for kOCTFriendEditAssemblyIdleMs. A new edit pushes out the one fed longest ago, of its friend past
 * kOCTFriendEditAssembliesPerFriend of theirs, of anyone past kOCTFriendEditAssembliesAll in all. Any other version is
 * not read. Any thread.
 */
@interface OCTEditSliceAssembler : NSObject

/// One packet 186 of `friendNumber`, at `nowMs` of a steady clock: the edit once it is whole, else nil.
- (nullable OCTFriendEdit *)takePacket:(NSData *)packet friendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs
    NS_SWIFT_NAME(take(packet:friendNumber:atMs:));

/// How many edits of version 2 are being put together now.
@property (assign, nonatomic, readonly) NSUInteger count;

@end

NS_ASSUME_NONNULL_END
