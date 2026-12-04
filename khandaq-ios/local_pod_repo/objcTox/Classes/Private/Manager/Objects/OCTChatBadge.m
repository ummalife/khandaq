// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTChatBadge.h"

@implementation OCTChatBadge

+ (NSArray *)indexedProperties
{
    return @[@"chatUniqueIdentifier", @"messageUniqueIdentifier"];
}

+ (NSArray *)requiredProperties
{
    return @[@"uniqueIdentifier", @"chatUniqueIdentifier", @"messageUniqueIdentifier", @"actor", @"emoji"];
}

+ (NSDictionary *)defaultPropertyValues
{
    return @{
               @"uniqueIdentifier" : [[NSUUID UUID] UUIDString],
               @"chatUniqueIdentifier" : @"",
               @"messageUniqueIdentifier" : @"",
               @"actor" : @"",
               @"emoji" : @"",
    };
}

+ (NSString *)identifierForKind:(OCTChatBadgeKind)kind
        messageUniqueIdentifier:(NSString *)messageUniqueIdentifier
                          actor:(NSString *)actor
{
    return [NSString stringWithFormat:@"%ld:%@:%@", (long)kind, messageUniqueIdentifier, actor ?: @""];
}

@end
