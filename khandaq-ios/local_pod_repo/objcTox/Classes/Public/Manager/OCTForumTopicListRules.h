// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTForumTopicEvent;
@class OCTForumTopicEventRead;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5 to 12.7 and rule 9 of 12.3): the topics that a device holds for a
 * group, as tools/topics/build_topic_vectors.py has them and tools/topics/topic_vectors.json holds them: a topic held and
 * which of two of its parts is newer, the limit of 100, the time an event is written at, the record of a topic and the
 * digest of what is held, whether an event or a packet is taken, the packet 02 71 as it reads and is written, and how the
 * list travels: what goes to a peer that joins, the asks of a join of our own and the pace of the answers. Foundation,
 * CommonCrypto and the rules of OCTForumTopicRules alone, so ForumTopicListVectorTests runs them against the vectors with
 * macOS xctest too: OCTForumTopics runs them as the rows of a group are stored and its packets come, OCTForumTopicBook
 * keeps what they decide. The same rules as Android's ForumTopicListRules.java. A topic id is 16 small hex digits, as a
 * block writes it.
 *
 *     record   id(8) | openedAt u64 | opener(32) | namedAt u64 | iconLength u8 | icon | titleLength u8 | title
 *              | stateAt u64 | closed u8
 *     02 71    magic(6) 66 77 88 11 34 35 | 02 | 71 | kind u8 | ...
 *       state or ask (01, 02)   count u16 | digest(32): 43 bytes
 *       a topic (03)            flags u8 | record: 77 bytes and its icon and its title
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

/// The packet 02 71 (rules 22 and 23): the bytes of its head, the magic, its version and its id; then its kind.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicPacketHead;
FOUNDATION_EXPORT const uint8_t kOCTForumTopicPacketVersion;
FOUNDATION_EXPORT const uint8_t kOCTForumTopicPacketId;
/// Its kinds: a manager's state, a member's ask, one topic held.
FOUNDATION_EXPORT const uint8_t kOCTForumTopicKindState;
FOUNDATION_EXPORT const uint8_t kOCTForumTopicKindAsk;
FOUNDATION_EXPORT const uint8_t kOCTForumTopicKindTopic;
/// The bytes of a state or an ask: 43.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicStateSize;
/// The bytes of a topic but its icon and its title: 77.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicTopicFixedSize;
/// Where a topic's icon length stands: its byte 66.
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicOffsetIconLength;
/// Bit 0 of a topic's flags: the last topic of an answer or of a list.
FOUNDATION_EXPORT const uint8_t kOCTForumTopicFlagLast;
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicDigestBytes;
/// Rule 29: what goes to a peer that joins waits 5 s and 0 to 6 s more.
FOUNDATION_EXPORT const uint64_t kOCTForumTopicJoinDelaySeconds;
FOUNDATION_EXPORT const uint64_t kOCTForumTopicJoinJitterSeconds;
/// Rule 30: an ask waits 10 s at most for its topic with bit 0, and a join of our own asks 3 times at most.
FOUNDATION_EXPORT const uint64_t kOCTForumTopicAskWaitSeconds;
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicAsksPerJoin;
/// Rule 31: one ask of a peer answered in any 60 s, and 10 of a group.
FOUNDATION_EXPORT const uint64_t kOCTForumTopicAnswerPeerSeconds;
FOUNDATION_EXPORT const NSUInteger kOCTForumTopicAnswersPerMinute;

/// What goes to a peer that joins (rule 29), as the vectors name it.
FOUNDATION_EXPORT NSString *const kOCTForumTopicJoinNothing;
FOUNDATION_EXPORT NSString *const kOCTForumTopicJoinState;
FOUNDATION_EXPORT NSString *const kOCTForumTopicJoinList;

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

/// A 02 71 read (rules 22 to 24): its kind with what it carries, or why it is dropped.
@interface OCTForumTopicPacketRead : NSObject

/// kOCTForumTopicKindState, kOCTForumTopicKindAsk or kOCTForumTopicKindTopic; 0 when it does not read.
@property (nonatomic, assign, readonly) uint8_t kind;
/// The count of a state or an ask; 0 otherwise.
@property (nonatomic, assign, readonly) NSUInteger count;
/// The digest of a state or an ask, 32 bytes; nil otherwise.
@property (nonatomic, copy, readonly, nullable) NSData *digest;
/// Bit 0 of a topic's flags: the last of an answer or of a list.
@property (nonatomic, assign, readonly) BOOL last;
@property (nonatomic, copy, readonly, nullable) NSString *topicId;
@property (nonatomic, strong, readonly, nullable) OCTForumTopicHeld *topic;
/// notThisPacket, length, kind, iconLength, titleLength or why its record does not read; nil when it reads.
@property (nonatomic, copy, readonly, nullable) NSString *reason;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

/**
 * Rule 30: the asks of a joiner for one join of its own. A manager's state that differs from what this device holds is
 * asked about, one ask at a time, in the order the states came, each compared with what it holds when its turn comes,
 * 3 at most for the join. The states and the managers are texts of the caller's (stateKeyOfCount:digest:, a key). One a
 * group, on one thread.
 */
@interface OCTForumTopicAsking : NSObject

/// The manager whose answer is awaited; nil when none is.
@property (nonatomic, copy, readonly, nullable) NSString *asked;

/// A state from `manager`, its role as toxcore gave it with the state: whom to ask now, or nil. While an ask waits, the
/// state waits its turn.
- (nullable NSString *)stateFrom:(NSString *)manager
                            role:(NSInteger)role
                          theirs:(NSString *)theirs
                            ours:(NSString *)ours NS_SWIFT_NAME(state(from:role:theirs:ours:));

/// The ask waiting ended, answered or not: whom to ask next, compared with what this device holds now, or nil.
- (nullable NSString *)settled:(NSString *)ours NS_SWIFT_NAME(settled(_:));

@end

/// Rule 31: the asks of a group that a manager answers: at most one of a peer in any 60 s and 10 of the group in any
/// 60 s; an ask past these is dropped, and only an ask answered counts. The seconds of a clock that does not go back.
/// One a group, on one thread.
@interface OCTForumTopicAnswerPace : NSObject

/// Whether an ask of `peer` now is answered, which counts it then.
- (BOOL)answersPeer:(NSString *)peer now:(uint64_t)nowSeconds NS_SWIFT_NAME(answers(peer:now:));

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

#pragma mark - The packet 02 71 (rules 22 to 27)

/// Whether a custom packet of a group is a 02 71: its magic, version 02 and id 71, whatever its length past its head.
+ (BOOL)isPacket:(nullable NSData *)data NS_SWIFT_NAME(isPacket(_:));

/// Rules 22 to 24: a packet as it reads, in the order of its checks.
+ (OCTForumTopicPacketRead *)readPacket:(nullable NSData *)data NS_SWIFT_NAME(readPacket(_:));

/// Rule 22: a state (a manager's) or an ask (a member's), with the count and the digest of what it holds.
+ (NSData *)statePacketOfKind:(uint8_t)kind count:(NSUInteger)count digest:(NSData *)digest
    NS_SWIFT_NAME(statePacket(kind:count:digest:));

/// Rule 23: one topic held, `last` for the last of an answer or a list; nil for an id that is no topic id.
+ (nullable NSData *)topicPacketLast:(BOOL)last topicId:(NSString *)topicId topic:(OCTForumTopicHeld *)topic
    NS_SWIFT_NAME(topicPacket(last:topicId:topic:));

/// Rule 31: every topic held, in ascending order of their ids, one to a packet, the last with bit 0.
+ (NSArray<NSData *> *)answer:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held NS_SWIFT_NAME(answer(_:));

/// A state as a joiner compares it (rule 30): its count and its digest, as one text.
+ (NSString *)stateKeyOfCount:(NSUInteger)count digest:(nullable NSData *)digest NS_SWIFT_NAME(stateKey(count:digest:));

/// Rule 26, for a state or a topic: only from a founder or a moderator as toxcore gives the sender now (-1, a role not
/// known, is none); one that reads; a topic each of whose times is at most now + 300, compared unsigned.
+ (OCTForumTopicTaking *)takePacket:(OCTForumTopicPacketRead *)read role:(NSInteger)role now:(uint64_t)nowSeconds
    NS_SWIFT_NAME(takePacket(_:role:now:));

#pragma mark - How the list travels (rules 29 to 31 and 41)

/// Rule 29: what a manager that holds topics sends to a peer that joins: every topic to an observer, which cannot ask,
/// the state to anyone else; nothing from a member, from one that holds none, or from the founder of Khandaq Community
/// (rule 41).
+ (NSString *)atJoinWithOurRole:(NSInteger)ourRole
                           held:(NSUInteger)held
                       peerRole:(NSInteger)peerRole
                      community:(BOOL)community NS_SWIFT_NAME(atJoin(ourRole:held:peerRole:community:));

/// Rules 29, 31 and 41: whether this device sends a state or topics of a group at all.
+ (BOOL)sendsWithOurRole:(NSInteger)ourRole held:(NSUInteger)held community:(BOOL)community
    NS_SWIFT_NAME(sends(ourRole:held:community:));

/// Rule 29: the wait before what goes to a peer that joins, in ms: 5 s and `jitterMs` of 0 to 6 s.
+ (int64_t)joinDelayMsForJitterMs:(int64_t)jitterMs NS_SWIFT_NAME(joinDelayMs(jitterMs:));

/// Rule 31: whether an ask is answered: by a manager that sends at all (rule 29), not one whose count and digest are
/// its own (`same`), within the pace.
+ (BOOL)answersAskWithOurRole:(NSInteger)ourRole
                         held:(NSUInteger)held
                    community:(BOOL)community
                         same:(BOOL)same
                         pace:(OCTForumTopicAnswerPace *)pace
                         peer:(NSString *)peer
                          now:(uint64_t)nowSeconds
    NS_SWIFT_NAME(answersAsk(ourRole:held:community:same:pace:peer:now:));

@end

NS_ASSUME_NONNULL_END
