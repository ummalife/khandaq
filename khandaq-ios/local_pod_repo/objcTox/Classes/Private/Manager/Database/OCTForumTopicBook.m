// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicBook.h"

NSString *const kOCTForumTopicHeldPrefix = @"kqfth_";

@implementation OCTForumTopicBook

+ (nullable NSString *)keyOfGroupId:(nullable NSString *)groupId
{
    return nil;
}

+ (NSString *)valueOfHeld:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    return @"";
}

+ (NSDictionary<NSString *, OCTForumTopicHeld *> *)heldOfValue:(nullable NSString *)value
{
    return @{};
}

+ (NSDictionary<NSString *, OCTForumTopicHeld *> *)heldOfGroupId:(nullable NSString *)groupId realm:(RLMRealm *)realm
{
    return @{};
}

+ (OCTForumTopicOffer *)offerTopic:(OCTForumTopicHeld *)topic
                           topicId:(NSString *)topicId
                           groupId:(NSString *)groupId
                             realm:(RLMRealm *)realm
{
    return [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeUnchanged gone:nil];
}

+ (BOOL)forgetGroupId:(nullable NSString *)groupId realm:(RLMRealm *)realm
{
    return NO;
}

@end
