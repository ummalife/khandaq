// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the fields of a group BEGIN, one after another to the end of the
 * packet, `type(1) | length(2) | value`, big-endian: after the poster of a tail of v1, after the header of a tail of
 * kind 00, after the 355 bytes of a BEGIN of v2. The first field of type 01 is the caption of the file, or the line of
 * a forward of it: `count(1)`, 1 to 14, then for each message `length(2)`, 1 to 1,372, and its bytes. The reference is
 * tools/large-files/build_large_file_vectors.py (fields_at, read_fields, caption_messages, read_caption,
 * caption_rows_ms); BeginCaptionFieldsTests runs its vectors. A writer (caption_field, poster_room, the BEGIN of v2
 * with its fields) for a file of ours, behind its switch (OCTGroupCaptionFields); BeginCaptionFieldsWriteTests runs
 * its vectors.
 */
FOUNDATION_EXPORT const NSUInteger kOCTBeginFieldHeader;
FOUNDATION_EXPORT const uint8_t kOCTBeginFieldCaption;
FOUNDATION_EXPORT const NSUInteger kOCTBeginCaptionMostMessages;
/// The most bytes of one message of a group, and of one message of a caption.
FOUNDATION_EXPORT const NSUInteger kOCTBeginCaptionMessageMostBytes;
/// The kind of a tail that holds fields alone: a file with no picture.
FOUNDATION_EXPORT const uint8_t kOCTBeginTailKindNone;
/// The most bytes of a tail of v1 a reader takes a field from: its header and 12,288.
FOUNDATION_EXPORT const NSUInteger kOCTBeginTailMostBytes;
/// The most bytes of a BEGIN of v2 with its fields that a sender writes (TOX_MAX_NGC_FILE_AND_HEADER_SIZE).
FOUNDATION_EXPORT const NSUInteger kOCTBeginV2MostBytes;

/// The caption a BEGIN, or the tail of a record of a file (02 53), carries in its fields.
@interface OCTBeginCaption : NSObject

/// Its messages in their order, each one message of the group as it would go there as a text: the block of a topic
/// opening each, the head of the text in the first.
@property (nonatomic, copy, readonly) NSArray<NSData *> *messages;
/// The words of each message, read as a text of the group is read (invalid UTF-8 as U+FFFD).
@property (nonatomic, copy, readonly) NSArray<NSString *> *texts;
/// The hash of the bytes it came in: every byte of a BEGIN of v1 after its first 315 (the tail its author signs), or
/// every byte of a BEGIN of v2 after its first 355.
@property (nonatomic, copy, readonly) NSData *tailSha256;

/// Where the fields of `begin` start; NSNotFound when it holds none to read: not a group BEGIN, a BEGIN of v2 that
/// section 3 does not take, or one of v1 whose tail is longer than kOCTBeginTailMostBytes, is ignored (tail(begin:)),
/// or is of kind 00 with a side, a length or a poster.
+ (NSUInteger)fieldsOffsetOfBegin:(NSData *)begin NS_SWIFT_NAME(fieldsOffset(begin:));

/// The fields in `data`, the first of each type, by type. A field whose header or value runs past the end ends the
/// reading: it and all after it are passed over, those before it stand.
+ (NSDictionary<NSNumber *, NSData *> *)fieldsOfData:(NSData *)data NS_SWIFT_NAME(fields(of:));

/// The messages of the value of a caption field; nil when it says nothing: a count of 0 or over 14, a message empty,
/// over 1,372 bytes or past the end of the value, or bytes left after the last message.
+ (nullable NSArray<NSData *> *)messagesOfCaptionValue:(NSData *)value NS_SWIFT_NAME(messages(captionValue:));

/// The caption `begin` carries in the first field of type 01; nil for none, and for one that says nothing.
+ (nullable OCTBeginCaption *)captionOfBegin:(NSData *)begin NS_SWIFT_NAME(caption(begin:));

/// The caption in the tail of the record of a file: what caption(begin:) says of the BEGIN the record stands for, its
/// id at 8 and its name at 44 (OCTBeginTail tailOfRecordWithFileId:name:tail:). nil for an id that is not 32 bytes, a
/// name over 255 bytes or no tail.
+ (nullable OCTBeginCaption *)captionOfRecordWithFileId:(NSData *)fileId
                                                   name:(NSData *)name
                                                   tail:(NSData *)tail
    NS_SWIFT_NAME(caption(recordFileId:name:tail:));

/// The times of the rows of the `count` messages of a caption, in ms: the row of the file plus 1 + j, j from 0, as the
/// author dates its own (docs/LONG-TEXTS.md 7.1).
+ (NSArray<NSNumber *> *)rowTimesMsOfFileRowMs:(int64_t)fileRowMs
                                         count:(NSUInteger)count NS_SWIFT_NAME(rowTimesMs(fileRowMs:count:));

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the field of a caption, type 01 (caption_field): its count, then each
/// message of the group as it would go there as a text, with its length; nil when it is never written: no message or
/// more than 14, a message empty or over 1,372 bytes.
+ (nullable NSData *)captionFieldOfMessages:(NSArray<NSData *> *)messages NS_SWIFT_NAME(captionField(messages:));

/// The most bytes the poster of a tail of v1 may take beside `field` (poster_room), so that the tail stays within
/// kOCTBeginTailMostBytes; -1 when there is no field, or the field alone passes that.
+ (NSInteger)posterRoomOfField:(nullable NSData *)field NS_SWIFT_NAME(posterRoom(field:));

/// A BEGIN of v2, its 355 bytes, with `field` after them; nil when there is no field, when `beginV2` is not 355 bytes,
/// and when it would pass kOCTBeginV2MostBytes, the most of a packet of a file.
+ (nullable NSData *)beginV2:(NSData *)beginV2 withField:(nullable NSData *)field NS_SWIFT_NAME(beginV2(_:withField:));

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): whether a caption of `messages`, each a message of the group
/// as it goes, has room in the fields of a BEGIN of `version`, as the way of a caption takes them
/// (OCTGroupCaptionFields): a field of at most 14 messages, which in a tail of v1 leaves its poster 0 bytes or more
/// (posterRoom(field:)), and which in a BEGIN of v2 stays within kOCTBeginV2MostBytes after its 355. NO for no messages
/// and for any other version. The preview of a send, its Send, for the block of the members its caption mentions
/// (GRP-38), and the edit of a caption that waits weigh a caption by it.
+ (BOOL)captionOfMessages:(nullable NSArray<NSData *> *)messages hasRoomInVersion:(uint8_t)version
    NS_SWIFT_NAME(captionHasRoom(messages:version:));

@end

/**
 * KHANDAQ (GRP-37): the captions of the BEGINs of members' files that came, by group, file and the key of the peer they
 * came from, for the row of the file made after its packets on the main queue (the transfer takes a BEGIN first): each
 * waits kOCTGroupFileSignatureOfferKeptMs, kOCTGroupFileSignatureOffersMost of them at most, the oldest going first; a
 * caption of a file from a peer takes the place of the one before. Main thread, as everything of an instance.
 */
@interface OCTBeginCaptions : NSObject

- (void)noteCaption:(OCTBeginCaption *)caption
          fileIdHex:(NSString *)fileIdHex
            fromKey:(NSString *)fromKey
           groupKey:(NSString *)groupKey
              nowMs:(int64_t)nowMs NS_SWIFT_NAME(note(_:fileIdHex:fromKey:groupKey:nowMs:));

/// The caption of the BEGIN of the file `fileIdHex` from the peer of `fromKey` that waits; nil for none.
- (nullable OCTBeginCaption *)captionOfFileIdHex:(NSString *)fileIdHex
                                         fromKey:(NSString *)fromKey
                                        groupKey:(NSString *)groupKey
                                           nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(caption(fileIdHex:fromKey:groupKey:nowMs:));

/// How many captions wait at nowMs.
- (NSUInteger)countAtMs:(int64_t)nowMs NS_SWIFT_NAME(count(atMs:));

@end

NS_ASSUME_NONNULL_END
