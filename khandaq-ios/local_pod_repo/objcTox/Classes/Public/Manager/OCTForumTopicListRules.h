// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTForumTopicEvent;
@class OCTForumTopicEventRead;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5 and rule 9 of 12.3): the topics that a device holds for a group, as
 * tools/topics/build_topic_vectors.py has them and tools/topics/topic_vectors.json holds them: a topic held and which of
 * two of its parts is newer, the limit of 100, the time an event is written at, the record of a topic and the digest of
 * what is held, and whether an event is taken. Foundation, CommonCrypto and the rules of OCTForumTopicRules alone, so
 * ForumTopicListVectorTests runs them against the vectors with macOS xctest too: OCTForumTopics runs them as the rows of
 * a group are stored, OCTForumTopicBook keeps what they decide. The same rules as Android's ForumTopicListRules.java. A
 * topic id is 16 small hex digits, as a block writes it.
 *
 *     record   id(8) | openedAt u64 | opener(32) | namedAt u64 | iconLength u8 | icon | titleLength u8 | title
 *              | stateAt u64 | closed u8
 *
 * Numbers are big-endian and unsigned: a time with the top bit set is in the future, not before 1970.
 */

/// The most topics a device holds for a group (rule 19).
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicLimitTopics;
/// How far past now, in seconds, the at of an event may be (rule 9).
FOUNDATION_EXPORT const uint64_t kOCTForumTopicClockSlackSeconds;
/// "KQ topics 1": what the preimage of the digest starts with (rule 25).
FOUNDATION_EXPORT NSString *const kOCTForumTopicDigestLabel;
/// The bytes of a record but its icon and its title (rule 23): 67.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicRecordFixedSize;
/// The bytes of a key in the group, of the opener of a topic.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicKeyBytes;

/// What an offer, an event or a packet comes to, as the vectors name it.
FOUNDATION_EXPORT NSString *const kOCTForumTopicOutcomeTaken;
FOUNDATION_EXPORT NSString *const kOCTForumTopicOutcomeUnchanged;
FOUNDATION_EXPORT NSString *const kOCTForumTopicOutcomeLimit;
FOUNDATION_EXPORT NSString *const kOCTForumTopicOutcomeDropped;
FOUNDATION_EXPORT NSString *const kOCTForumTopicOutcomeNotEvent;

/**
 * A topic held (rule 16): three parts, each unknown while its time is 0. The times are Unix seconds, unsigned. The icon
 * and the title are their UTF-8 bytes, both empty while the name is unknown, the icon empty for none too. A part unknown
 * holds nothing else: the opener all zero, the state open.
 */
@interface OCTForumTopicHeld : NSObject

@property (nonatomic, assign, readonly) uint64_t openedAt;
/// The key in the group of whoever opened it, 32 bytes; all zero while it is unknown.
@property (nonatomic, copy, readonly) NSData *opener;
@property (nonatomic, assign, readonly) uint64_t namedAt;
@property (nonatomic, copy, readonly) NSData *icon;
@property (nonatomic, copy, readonly) NSData *title;
@property (nonatomic, assign, readonly) uint64_t stateAt;
@property (nonatomic, assign, readonly) BOOL closed;

@property (nonatomic, readonly) BOOL opened;
@property (nonatomic, readonly) BOOL named;
@property (nonatomic, readonly) BOOL stated;
/// The title as text; nil while the name is unknown.
@property (nonatomic, readonly, nullable) NSString *titleText;
/// The icon as text, "" for none.
@property (nonatomic, readonly) NSString *iconText;

/// A part whose time is 0 keeps nothing else: an opener that is not 32 bytes is none, and a state unknown is open.
- (instancetype)initWithOpenedAt:(uint64_t)openedAt
                          opener:(nullable NSData *)opener
                         namedAt:(uint64_t)namedAt
                            icon:(nullable NSData *)icon
                           title:(nullable NSData *)title
                         stateAt:(uint64_t)stateAt
                          closed:(BOOL)closed NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// What an offer of a topic came to (rules 18 and 19): taken, unchanged or limit, and the topic that went for it.
@interface OCTForumTopicOffer : NSObject

@property (nonatomic, copy, readonly) NSString *outcome;
/// The id of the topic that went to make room, when one did.
@property (nonatomic, copy, readonly, nullable) NSString *gone;

- (instancetype)initWithOutcome:(NSString *)outcome gone:(nullable NSString *)gone NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// A record read (rule 24): its id and its topic, or why it does not read.
@interface OCTForumTopicRecordRead : NSObject

@property (nonatomic, copy, readonly, nullable) NSString *topicId;
@property (nonatomic, strong, readonly, nullable) OCTForumTopicHeld *topic;
/// length (the bytes do not hold the whole record), id, opened, named, state or empty; nil when it reads.
@property (nonatomic, copy, readonly, nullable) NSString *reason;
/// The bytes the record takes, when the bytes hold it whole; 0 otherwise.
@property (nonatomic, assign, readonly) NSUInteger length;

- (instancetype)initWithTopicId:(nullable NSString *)topicId
                          topic:(nullable OCTForumTopicHeld *)topic
                         reason:(nullable NSString *)reason
                         length:(NSUInteger)length NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/// Whether an event or a packet is taken, and if not, why, as the vectors name it.
@interface OCTForumTopicTaking : NSObject

@property (nonatomic, copy, readonly) NSString *outcome;
@property (nonatomic, copy, readonly, nullable) NSString *reason;
@property (nonatomic, readonly) BOOL taken;

- (instancetype)initWithOutcome:(NSString *)outcome reason:(nullable NSString *)reason NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

@interface OCTForumTopicListRules : NSObject

#pragma mark - A topic held (rules 16 to 20)

/// Rule 17: what an event sets, with its at and its author's key (32 bytes): new all three parts (opened by its author,
/// named, open), edit the name, close and open the state.
+ (OCTForumTopicHeld *)topicOfEvent:(OCTForumTopicEvent *)event author:(NSData *)author NS_SWIFT_NAME(topic(of:author:));

/// Rule 18, part by part: a part known beats one unknown; opened, the smaller openedAt, then the smaller key; named, the
/// greater namedAt, then the greater bytes of icon length, icon, title length and title; the state, the greater
/// stateAt, then closed. `came` itself when nothing is held.
+ (OCTForumTopicHeld *)merge:(nullable OCTForumTopicHeld *)held came:(OCTForumTopicHeld *)came NS_SWIFT_NAME(merge(_:came:));

/// Rules 18 and 19: `came` merged into what `held` holds for `topicId`, `held` changed as the outcome says. When a
/// topic new here makes 101, the one with the greatest openedAt goes, an unknown one counted above any, of two equal the
/// greater id; when that is the one just offered, the outcome is limit and nothing is taken.
+ (OCTForumTopicOffer *)offer:(NSMutableDictionary<NSString *, OCTForumTopicHeld *> *)held
                      topicId:(NSString *)topicId
                         came:(OCTForumTopicHeld *)came NS_SWIFT_NAME(offer(_:topicId:came:));

/// Rule 20: the at of an event that this device writes: now for new and with nothing held; else max(now, part + 1), the
/// part being the time this device holds of what the event sets (the name for edit, the state for close and open).
+ (uint64_t)writeAtForOp:(NSString *)op held:(nullable OCTForumTopicHeld *)held now:(uint64_t)nowSeconds
    NS_SWIFT_NAME(writeAt(op:held:now:));

#pragma mark - Records and the digest (rules 23 to 25)

/// Rule 23: the record of a topic, a part unknown written as zeros; nil for an id that is no topic id.
+ (nullable NSData *)recordOfTopic:(OCTForumTopicHeld *)topic topicId:(NSString *)topicId NS_SWIFT_NAME(record(of:topicId:));

/// Rule 24: the record that starts at `from`, its lengths checked against the bytes there.
+ (OCTForumTopicRecordRead *)readRecord:(NSData *)data from:(NSUInteger)from NS_SWIFT_NAME(readRecord(_:from:));

/// Rule 25: the label, then each record held in the order of their ids.
+ (NSData *)preimage:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held NS_SWIFT_NAME(preimage(_:));

/// Rule 25: SHA-256 of the preimage.
+ (NSData *)digest:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held NS_SWIFT_NAME(digest(_:));

#pragma mark - What is taken (rule 9)

/**
 * Rule 9, in its order: it reads (rule 7); it is no private message; it is the first text of its message, never an
 * edit's; from the history, a row that names its author; its author's role now is a founder's or a moderator's, which
 * needs the author online (a role not known, -1, is no manager's); its at at most now + 300, compared unsigned.
 */
+ (OCTForumTopicTaking *)takeEvent:(OCTForumTopicEventRead *)read
                    privateMessage:(BOOL)privateMessage
                              edit:(BOOL)edit
                           history:(BOOL)history
                       authorNamed:(BOOL)authorNamed
                              role:(NSInteger)role
                               now:(uint64_t)nowSeconds
    NS_SWIFT_NAME(takeEvent(_:privateMessage:edit:history:authorNamed:role:now:));

@end

NS_ASSUME_NONNULL_END
