// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicDated.h"

@implementation OCTForumTopicDated

+ (NSArray *)indexedProperties
{
    return @[@"second"];
}

+ (NSArray *)requiredProperties
{
    return @[@"uniqueIdentifier", @"chatUniqueIdentifier", @"messageUniqueIdentifier"];
}

+ (NSDictionary *)defaultPropertyValues
{
    return @{
               @"uniqueIdentifier" : [[NSUUID UUID] UUIDString],
               @"chatUniqueIdentifier" : @"",
               @"messageUniqueIdentifier" : @"",
    };
}

+ (NSString *)identifierOfMessage:(NSString *)messageUniqueIdentifier time:(OCTForumTopicDatedTime)time
{
    return [NSString stringWithFormat:@"%@|%ld", messageUniqueIdentifier, (long)time];
}

@end
