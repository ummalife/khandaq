// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

@class OCTChat;
@class OCTForumTopicHeld;
@class OCTForumTopicOffer;
@class OCTMessageAbstract;

NS_ASSUME_NONNULL_BEGIN

/**
 * What OCTForumTopics needs of the app: its clocks and its waits, toxcore, what the session knows of the rows of a
 * group, and the reads and the writes of the profile. Called on the thread that stores the row, the main thread, never in
 * a write of the realm manager (a call of toxcore there could wait for the queue that the callback holding toxcore waits
 * for). Groups by their chat id in upper case, members by their key in the group, 64 hex digits. A role is an
 * OCTToxGroupRole, -1 when toxcore cannot say: the member is not online, or the group is not there.
 */
@protocol OCTForumTopicsPlatform <NSObject>

- (int64_t)forumTopicNowMs NS_SWIFT_NAME(forumTopicNowMs());
/// A clock that does not go back, in ms, and goes on while the device sleeps: the pace of the answers (rule 31).
- (int64_t)forumTopicElapsedMs NS_SWIFT_NAME(forumTopicElapsedMs());
/// A number from 0 to bound - 1.
- (uint32_t)forumTopicRandom:(uint32_t)bound NS_SWIFT_NAME(forumTopicRandom(_:));
/// Runs `block` on the main thread `seconds` later; what it returns cancels it.
- (dispatch_block_t)forumTopicAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block NS_SWIFT_NAME(forumTopicAfter(_:run:));
/// The chat id of the group of the number, in upper case; nil when toxcore has none.
- (nullable NSString *)forumTopicChatIdOfGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicChatId(groupNumber:));
/// Our number in the group; -1 when toxcore has none.
- (int64_t)forumTopicSelfPeerId:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicSelfPeerId(_:));
- (NSInteger)forumTopicRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicRole(peer:group:));
- (nullable NSString *)forumTopicKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicKey(peer:group:));
/// The number of the member of that key while toxcore reaches it, confirmed; -1 otherwise.
- (int64_t)forumTopicPeerOfKey:(NSString *)key group:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicPeer(key:group:));
/// `packet` to that peer alone, private and lossless (rule 27); whether toxcore took it.
- (BOOL)forumTopicSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
    NS_SWIFT_NAME(forumTopicSend(peer:group:packet:));
/// The topics the profile holds for the group, by id (OCTRealmManager forumTopicsHeldOfGroupId:).
- (NSDictionary<NSString *, OCTForumTopicHeld *> *)forumTopicHeldOfChatId:(NSString *)chatId
    NS_SWIFT_NAME(forumTopicHeld(chatId:));
/// The topics of packets offered to what the profile holds for the group, `topics[i]` for `topicIds[i]`, one after
/// another in their order and in one write (OCTRealmManager offerForumTopics:topicIds:groupId:): the outcome of each,
/// with no write when none is taken; nil when the profile has no chat of the group or the write failed, which changed
/// nothing.
- (nullable NSArray<OCTForumTopicOffer *> *)forumTopicOfferTopics:(NSArray<OCTForumTopicHeld *> *)topics
                                                         topicIds:(NSArray<NSString *> *)topicIds
                                                           chatId:(NSString *)chatId
    NS_SWIFT_NAME(forumTopicOffer(topics:topicIds:chatId:));
/// The group's number in toxcore now; -1 when toxcore does not have it.
- (int64_t)forumTopicGroupNumberOfChatId:(NSString *)chatId NS_SWIFT_NAME(forumTopicGroupNumber(chatId:));
- (NSInteger)forumTopicSelfRole:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicSelfRole(_:));
/// Our key in the group now; nil when toxcore has none.
- (nullable NSString *)forumTopicSelfKey:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicSelfKey(_:));
/// The role now of the member of the key `key`, while toxcore reaches it; -1 otherwise.
- (NSInteger)forumTopicRoleOfKey:(NSString *)key group:(uint32_t)groupNumber NS_SWIFT_NAME(forumTopicRole(key:group:));
/// The key of its author that a member's row kept; nil for a row that kept none.
- (nullable NSString *)forumTopicAuthorKeyOfRow:(OCTMessageAbstract *)row NS_SWIFT_NAME(forumTopicAuthorKey(of:));
/// Whether a row of the history names its author: a signature or the author's own copy proved it
/// (OCTSubmanagerGroups isGroupMessageAttributable:inChat:).
- (BOOL)forumTopicRowNamesItsAuthor:(OCTMessageAbstract *)row inChat:(OCTChat *)chat
    NS_SWIFT_NAME(forumTopicRowNamesItsAuthor(_:in:));
/// `topic` offered to what the profile holds for the topic `topicId` of the group, and `row` kept as an event taken
/// unless the outcome is limit, in one write (OCTRealmManager offerForumTopic:topicId:groupId:markingRow:); nil when the
/// write failed, which leaves both as they were.
- (nullable OCTForumTopicOffer *)forumTopicOffer:(OCTForumTopicHeld *)topic
                                         topicId:(NSString *)topicId
                                          chatId:(NSString *)chatId
                                      markingRow:(OCTMessageAbstract *)row
    NS_SWIFT_NAME(forumTopicOffer(_:topicId:chatId:markingRow:));

@end

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9 of 12.3, 12.5 to 12.7): the topics of the groups on this device as
 * they come and go: an event is taken as its row is stored, whichever way it came, or when a row of the history comes to
 * name its author, with the role toxcore gives its author at that moment; the topic it sets goes to what the profile
 * holds (OCTForumTopicBook), and its row is kept as an event taken. The packet 02 71 comes by either path (rules 22 to
 * 27); a manager that holds topics tells a peer that joins (rule 29), a join of our own asks the managers whose states
 * differ (rule 30), and a manager answers the asks of others (rule 31). The topics of the packets of a group are written
 * together, in the order they came: at the topic with bit 0, a second after the first, or before anything reads what the
 * profile holds; leaving the group forgets them (rule 21). The rules are OCTForumTopicListRules'. A text that is no event
 * costs a look at its start, nothing else, a peer that joins and a member made member cost nothing in a group without
 * topics here (OCTForumTopicPlaces knowsTopicsOfChat:), and a join of our own nothing in a group no manager sent a state
 * of: a group without topics pays nothing more for them. Main thread only, as toxcore's callbacks of objcTox. Logs say
 * what happened, never a title, a key or a topic id. As Android's ForumTopics.java does it.
 */
@interface OCTForumTopics : NSObject

@property (nonatomic, weak, nullable) id<OCTForumTopicsPlatform> platform;

- (instancetype)initWithPlatform:(id<OCTForumTopicsPlatform>)platform NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/**
 * Rule 9 for `row`, a row of the group of `chat` just stored or come to name its author: the topic its event sets taken
 * into what the profile holds and the row kept as an event taken; `own` for a row of ours, whose author is this device
 * with its role in the group now. YES when it was taken now; NO for a row taken before, one that is no event, one the
 * rules drop, and one of a topic past the limit (rule 19), which stays a row not taken.
 */
- (BOOL)takeEventOfRow:(nullable OCTMessageAbstract *)row
                inChat:(nullable OCTChat *)chat
                   own:(BOOL)own NS_SWIFT_NAME(takeEvent(of:in:own:));

/// Whether a custom packet of a group is a 02 71, whatever its length.
+ (BOOL)isPacket:(nullable NSData *)data NS_SWIFT_NAME(isPacket(_:));

/// A 02 71 from a peer, by either path (rule 27), with its role as toxcore gives it now (rule 26).
- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
    NS_SWIFT_NAME(packet(_:groupNumber:peerId:));

/// Rule 29: toxcore's peer join in the group of `chat`, or a member made member from observer (`madeMember`), never
/// ourselves: a manager that holds topics tells them 5 to 11 s later.
- (void)peerJoinedChat:(nullable OCTChat *)chat
           groupNumber:(uint32_t)groupNumber
                peerId:(uint32_t)peerId
            madeMember:(BOOL)madeMember NS_SWIFT_NAME(peerJoined(chat:groupNumber:peerId:madeMember:));

/// Rule 30: a join of our own to the group of `chat`: the asks start again, three at most, for the states that come
/// from now on, and an ask still waiting is not waited for. Nothing for a group no manager sent a state of since our
/// last join, a group without topics here among them: the first state that comes starts its asks.
- (void)selfJoinedChat:(nullable OCTChat *)chat NS_SWIFT_NAME(selfJoined(chat:));

/// Rule 37: the title this device holds for the topic `topicId` of the group of `chatId`, for a push preview of ours;
/// nil for General, a topic not held and one held with no name. Nothing is read for General.
- (nullable NSString *)titleHeldOfTopic:(nullable NSString *)topicId chatId:(nullable NSString *)chatId
    NS_SWIFT_NAME(titleHeld(topicId:chatId:));

/// Rule 21: the group of `chatId` left or deleted here: its asks, its waits, the pace of its answers and the topics of
/// its packets not written yet are forgotten; what the profile holds goes with the realm manager.
- (void)forgetChatId:(nullable NSString *)chatId NS_SWIFT_NAME(forget(chatId:));

@end

NS_ASSUME_NONNULL_END
