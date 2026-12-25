// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTForumTopicListRules.h"

@class RLMRealm;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5 rules 16 to 21): the topics this device holds for each group, among
 * the profile's values (OCTNgcKeyValue): kOCTForumTopicHeldPrefix and the group's chat id in upper case, and as its value
 * the records of its topics (OCTForumTopicListRules, rule 23) in the order of their ids, in hex: 100 topics at most,
 * some 52,000 characters. One read and one write of one value, whatever the rows of the group, and no table of its own.
 * What changes them goes through offerTopic: or offerTopics:, in a write of the realm manager, so one offer at a time,
 * the topics of packets that come together in one write. The topics held stand apart from the messages: clearing the
 * history, deleting an event and a purge leave them, and leaving the group or deleting its chat forgets them (rule 21).
 * The profile's backup carries none: they come from a manager of the group at the next join. The same as Android's
 * ForumTopicBook.java, which keeps them in a table.
 */

/// "kqfth_": the topics held for a group, among the profile's values, before its chat id in upper case.
FOUNDATION_EXPORT NSString *const kOCTForumTopicHeldPrefix;

@interface OCTForumTopicBook : NSObject

/// The value that holds the topics of the group `groupId` (64 hex digits of either case); nil for any other id.
+ (nullable NSString *)keyOfGroupId:(nullable NSString *)groupId NS_SWIFT_NAME(key(ofGroupId:));

/// The records of `held` in the order of their ids, in hex: what the value of a group holds.
+ (NSString *)valueOfHeld:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held NS_SWIFT_NAME(value(of:));

/// The topics of such a value, by id; those before a record that does not read, which a value never holds.
+ (NSDictionary<NSString *, OCTForumTopicHeld *> *)heldOfValue:(nullable NSString *)value NS_SWIFT_NAME(held(ofValue:));

/// The topics held for the group, by id, as `realm` holds them now; none for a group id that is none.
+ (NSDictionary<NSString *, OCTForumTopicHeld *> *)heldOfGroupId:(nullable NSString *)groupId
                                                           realm:(RLMRealm *)realm NS_SWIFT_NAME(held(ofGroupId:realm:));

/// Rules 18 and 19, in the write open now: `topic` merged into what the profile holds for the topic `topicId` of the
/// group, within the limit, and the value written as the outcome says: what went for it goes in the same write, so that
/// it never holds more than 100. Unchanged, and nothing written, for an id of a group or of a topic that is none.
+ (OCTForumTopicOffer *)offerTopic:(OCTForumTopicHeld *)topic
                           topicId:(NSString *)topicId
                           groupId:(NSString *)groupId
                             realm:(RLMRealm *)realm NS_SWIFT_NAME(offer(_:topicId:groupId:realm:));

/// Rules 18 and 19, in the write open now: each of `topics` offered in turn, `topics[i]` for `topicIds[i]`, as
/// offerTopic:topicId:groupId:realm: offers one after another, with the value read once and written once when any was
/// taken. The outcome of each, in their order: unchanged for an id of a topic that is none, and for every one for an id
/// of a group that is none or lists of two lengths.
+ (NSArray<OCTForumTopicOffer *> *)offerTopics:(NSArray<OCTForumTopicHeld *> *)topics
                                      topicIds:(NSArray<NSString *> *)topicIds
                                       groupId:(NSString *)groupId
                                         realm:(RLMRealm *)realm NS_SWIFT_NAME(offer(_:topicIds:groupId:realm:));

/// Rule 21, in the write open now: what the profile holds for the group is forgotten. YES when it held some.
+ (BOOL)forgetGroupId:(nullable NSString *)groupId realm:(RLMRealm *)realm NS_SWIFT_NAME(forget(groupId:realm:));

@end

NS_ASSUME_NONNULL_END
