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
 * What OCTForumTopics needs of the app: its clock, toxcore, what the session knows of the rows of a group, and the write
 * of the profile. Called on the thread that stores the row, the main thread, never in a write of the realm manager (a
 * call of toxcore there could wait for the queue that the callback holding toxcore waits for). Groups by their chat id
 * in upper case, members by their key in the group, 64 hex digits. A role is an OCTToxGroupRole, -1 when toxcore cannot
 * say: the member is not online, or the group is not there.
 */
@protocol OCTForumTopicsPlatform <NSObject>

- (int64_t)forumTopicNowMs NS_SWIFT_NAME(forumTopicNowMs());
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
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9 of 12.3 and 12.5): the topics of the groups on this device as
 * their events come: an event is taken as its row is stored, whichever way it came, or when a row of the history comes
 * to name its author, with the role toxcore gives its author at that moment; the topic it sets goes to what the profile
 * holds (OCTForumTopicBook), and its row is kept as an event taken. The rules are OCTForumTopicListRules'. A text that
 * is no event costs a look at its start, nothing else: a group without topics pays nothing more for them. Main thread
 * only, as toxcore's callbacks of objcTox. Logs say what happened, never a title, a key or a topic id. The events as
 * Android's ForumTopics.java takes them.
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

@end

NS_ASSUME_NONNULL_END
