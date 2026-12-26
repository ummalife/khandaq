// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md section 12): the wire of the topics inside a group, as its reference
 * tools/topics/build_topic_vectors.py reads and writes it and tools/topics/topic_vectors.json holds it: the block that
 * every message of a topic opens with (12.2), the event that opens, renames, closes or reopens one (12.3), the topic that
 * the id of a file carries (12.4) and where a message stands (12.8). A text is read by its code points, as the reference
 * reads it. The same rules as Android's ForumTopicRules.java; Foundation only, so ForumTopicVectorTests runs them against
 * the vectors with macOS xctest too. "Forum topic" in the code: the NGC topic of a group is its name, and keeps its word.
 */

/// "[KQ|t|": the block of a text of a topic starts so (rule 1).
FOUNDATION_EXPORT NSString *const kOCTForumTopicBlockPrefix;
/// "[KQ|tc|": an event starts so (rule 6).
FOUNDATION_EXPORT NSString *const kOCTForumTopicEventPrefix;
/// The digits of a topic id in a text: 16 of 0 to 9 and a to f, not all 0.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicIdDigits;
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicTitleMaxBytes;
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicIconMaxBytes;
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicAtMaxDigits;

FOUNDATION_EXPORT NSString *const kOCTForumTopicOpNew;
FOUNDATION_EXPORT NSString *const kOCTForumTopicOpEdit;
FOUNDATION_EXPORT NSString *const kOCTForumTopicOpClose;
FOUNDATION_EXPORT NSString *const kOCTForumTopicOpOpen;

/// Where a private message stands (rule 33): in no topic, nor in General.
FOUNDATION_EXPORT NSString *const kOCTForumTopicNone;
/// Where a message that names no topic stands.
FOUNDATION_EXPORT NSString *const kOCTForumTopicGeneral;

/// The kinds of a message of a group as rule 33 tells them apart.
typedef NS_ENUM(NSInteger, OCTForumTopicKind) {
    OCTForumTopicKindText = 0,
    OCTForumTopicKindFile = 1,
    /// The caption of a photo or an album.
    OCTForumTopicKindCaption = 2,
    /// The line of a forwarded file.
    OCTForumTopicKindForwardLine = 3,
    OCTForumTopicKindEdit = 4,
    OCTForumTopicKindReaction = 5,
    OCTForumTopicKindDeletion = 6,
};

/// What a text says of its block (rule 4).
@interface OCTForumTopicBlock : NSObject

/// The topic, 16 small hex digits; nil when the text opens with no block.
@property (nonatomic, copy, readonly, nullable) NSString *topic;
/// The first check that fails, as the vectors name it (prefix, length, hex, zero); nil when it reads.
@property (nonatomic, copy, readonly, nullable) NSString *reason;
/// What follows the block and the line feed right after it; the text whole when it opens with none.
@property (nonatomic, copy, readonly) NSString *rest;

- (instancetype)initWithTopic:(nullable NSString *)topic
                       reason:(nullable NSString *)reason
                         rest:(NSString *)rest NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// What an event says (rule 6).
@interface OCTForumTopicEvent : NSObject

@property (nonatomic, copy, readonly) NSString *topic;
@property (nonatomic, copy, readonly) NSString *op;
/// When it was made, in Unix seconds, unsigned.
@property (nonatomic, assign, readonly) uint64_t at;
/// The icon, "" for none; always "" for close and open.
@property (nonatomic, copy, readonly) NSString *icon;
/// The title of new and edit; nil for close and open.
@property (nonatomic, copy, readonly, nullable) NSString *title;

- (instancetype)initWithTopic:(NSString *)topic
                           op:(NSString *)op
                           at:(uint64_t)at
                         icon:(NSString *)icon
                        title:(nullable NSString *)title NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// A text read as an event: the event, or why it is none.
@interface OCTForumTopicEventRead : NSObject

@property (nonatomic, strong, readonly, nullable) OCTForumTopicEvent *event;
/// The first check that fails (prefix, end, fields, id, op, at, icon, title); nil for an event.
@property (nonatomic, copy, readonly, nullable) NSString *reason;

- (instancetype)initWithEvent:(nullable OCTForumTopicEvent *)event
                       reason:(nullable NSString *)reason NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// A message of a group as rule 33 reads it.
@interface OCTForumTopicMessage : NSObject

@property (nonatomic, assign) BOOL isPrivate;
@property (nonatomic, assign) OCTForumTopicKind kind;
/// Its text: a text's, a caption's, a line's.
@property (nonatomic, copy, nullable) NSString *text;
/// A file's id; a caption's and a line's, that of their file.
@property (nonatomic, copy, nullable) NSString *fileId;
/// An edit, a reaction, a deletion: where the message they name stands.
@property (nonatomic, copy, nullable) NSString *targetStandsIn;
/// A reply whose quoted message is here: where that one stands; nil for none here, and for no reply.
@property (nonatomic, copy, nullable) NSString *quotedStandsIn;

@end

@interface OCTForumTopicRules : NSObject

#pragma mark - The block (12.2)

/// Rule 4: a text is of a topic when it starts with "[KQ|t|", then exactly 16 characters of 0 to 9 and a to f, not all
/// 0, then "]". Anything else is no block, and the text is read whole.
+ (OCTForumTopicBlock *)readBlock:(nullable NSString *)text NS_SWIFT_NAME(readBlock(_:));

/// The text without its block, as every reader reads it (rule 4); the text as it is when it opens with none.
+ (nullable NSString *)withoutBlock:(nullable NSString *)text NS_SWIFT_NAME(withoutBlock(_:));

/// Rule 1: the block of `topic`, its line feed, then the message as it is written without one; nil for no topic id.
+ (nullable NSString *)writeBlockOfTopic:(NSString *)topic text:(NSString *)text NS_SWIFT_NAME(writeBlock(topic:text:));

/// A topic id as a text writes it: 16 small hex digits, not all 0.
+ (BOOL)isTopicId:(nullable NSString *)identifier NS_SWIFT_NAME(isTopicId(_:));

/// Rule 5: whether a search that found `text` by `needle` (a part of the text, ASCII letters of either case) finds it by
/// more than its block. A text that opens with no block is found as it was.
+ (BOOL)findsOutsideBlock:(nullable NSString *)text needle:(nullable NSString *)needle NS_SWIFT_NAME(findsOutsideBlock(_:needle:));

#pragma mark - The event (12.3)

/// Rule 7: a text is an event when it starts with "[KQ|tc|" and what stands between its "[KQ|" and its first "]" is 6
/// fields split by "|", each as rule 6 says. What follows the "]" is not read, and a text that opens with a block is
/// never one.
+ (OCTForumTopicEventRead *)readEvent:(nullable NSString *)text NS_SWIFT_NAME(readEvent(_:));

/// Rule 6: an event, its line feed and its sentence. Close and open carry no icon and no title; their sentence holds
/// `heldTitle`, the title this device holds, or `unnamed` with none. `sentenceTemplate` is the line of section 7 for the
/// op in the writer's language, "%1" where the title goes. nil for no event.
+ (nullable NSString *)writeEventOfTopic:(NSString *)topic
                                      op:(NSString *)op
                                      at:(uint64_t)at
                                    icon:(NSString *)icon
                                   title:(nullable NSString *)title
                                sentence:(NSString *)sentenceTemplate
                                 unnamed:(NSString *)unnamed
                               heldTitle:(nullable NSString *)heldTitle
    NS_SWIFT_NAME(writeEvent(topic:op:at:icon:title:sentence:unnamed:heldTitle:));

/// Rule 6: the sentence of an event for an older client: the title, or `unnamed` with none, with "[KQ/end]" taken out
/// until none is left, where the template says "%1".
+ (NSString *)sentence:(NSString *)sentenceTemplate
                 title:(nullable NSString *)title
               unnamed:(NSString *)unnamed NS_SWIFT_NAME(sentence(_:title:unnamed:));

/// Whether an op names a topic: new and edit carry its icon and its title.
+ (BOOL)opNames:(NSString *)op NS_SWIFT_NAME(opNames(_:));

/// An icon as the text holds it: empty, or at most 64 bytes in UTF-8 of code points that are no control character and
/// no U+FFFD, one of them at least U+0080, each one below U+0080 one of # * 0 to 9 (a keycap).
+ (BOOL)iconOk:(NSString *)icon NS_SWIFT_NAME(iconOk(_:));

/// A title's bytes as a title: 1 to 128 bytes of valid UTF-8 with no control character; else nil.
+ (nullable NSString *)titleOfBytes:(NSData *)raw NS_SWIFT_NAME(title(ofBytes:));

/// UTF-8 as Unicode says it is well formed (its table 3-7): no overlong form, no surrogate, nothing past U+10FFFF, no
/// sequence cut short.
+ (BOOL)validUtf8:(NSData *)bytes NS_SWIFT_NAME(validUtf8(_:));

/// The text of bytes that validUtf8: takes, every code point as it is (a U+FEFF that opens them too); nil for others.
+ (nullable NSString *)textOfUtf8:(NSData *)raw NS_SWIFT_NAME(text(ofUtf8:));

/// base64url without padding (RFC 4648 section 5).
+ (NSString *)base64url:(NSData *)raw NS_SWIFT_NAME(base64url(_:));

/// Unpadded base64url, canonical: what encodes back to the same characters; else nil.
+ (nullable NSData *)dataOfBase64url:(NSString *)text NS_SWIFT_NAME(data(ofBase64url:));

#pragma mark - The files (12.4)

/// Rule 14: the topic that a file of a group stands in by its id (hex of either case): in a topic tag ("KQT", version
/// 1, the id not all 0), or in an album, forward or circle tag that reads as its document says, with the bit of rule 13
/// set and an id there that is not all 0. nil for General: any other id, a topic tag of another version too, and every
/// id outside a group (a person's chat, Saved Messages).
+ (nullable NSString *)fileTopicOfId:(nullable NSString *)fileIdHex inGroup:(BOOL)group NS_SWIFT_NAME(fileTopic(ofId:inGroup:));

/// KHANDAQ (GRP-16 stage 3) Rules 12 and 13: the id that a file of ours takes in the topic `topic`, made from the id it
/// would take in General (hex of either case), which reads as its document says: an album's item keeps its tag, with
/// bit 2 of its flags and the topic in bytes 16 to 23; a forwarded file keeps its tag, with bit 0 of byte 13 and the
/// topic in bytes 14 to 21; a circle keeps its tag, with bit 1 of its flags and the topic in bytes 20 to 27. Any other
/// id becomes the topic tag: "KQT", version 1, the topic, then the 20 bytes the id ends with. Upper-case hex, as the
/// rows keep the id of a file. The id as it is for no topic (General), for one that is no topic id, and for an id that
/// is not 32 bytes of hex. Android's ForumTopicRules.fileIdIn.
+ (nullable NSString *)fileIdIn:(nullable NSString *)fileIdHex
                          topic:(nullable NSString *)topic NS_SWIFT_NAME(fileIdIn(_:topic:));

#pragma mark - Where a message stands (12.8)

/// Rule 33: where a message of the group stands, by the first of these that applies: none for a private message; an
/// edit, a deletion, a reaction where the message that they name stands; a file in the topic of its id, else in General,
/// and its caption or its line where the id of that file says (OCTForumTopicPlaces puts a caption whose file is here
/// where the row of the file stands); an event in the topic that it names; a reply where the message that it quotes
/// stands, when that message is here; a text in the topic of its block, else in General. Returns kOCTForumTopicNone,
/// kOCTForumTopicGeneral or the topic id.
+ (NSString *)standsIn:(OCTForumTopicMessage *)message NS_SWIFT_NAME(standsIn(_:));

@end

NS_ASSUME_NONNULL_END
