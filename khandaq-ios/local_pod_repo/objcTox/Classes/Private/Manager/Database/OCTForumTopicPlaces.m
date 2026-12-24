// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicPlaces.h"
#import "OCTChat.h"
#import "OCTMessageAbstract.h"

#import <Realm/Realm.h>

// KHANDAQ (GRP-16, red before the code): the shapes are here; nothing is placed, kept or read yet.

const NSUInteger kOCTForumTopicLatestRows = 32;
const int64_t kOCTForumTopicQuotedWithinMs = 5000;
NSString *const kOCTForumTopicLabelPrefix = @"kqftg_";

static id<OCTForumTopicPlacer> sOCTForumTopicPlacer;

@implementation OCTForumTopicPlaces

+ (id<OCTForumTopicPlacer>)placer
{
    @synchronized(self) {
        return sOCTForumTopicPlacer;
    }
}

+ (void)setPlacer:(id<OCTForumTopicPlacer>)placer
{
    @synchronized(self) {
        sOCTForumTopicPlacer = placer;
    }
}

+ (NSUInteger)queries
{
    return 0;
}

+ (void)resetQueries
{}

+ (NSString *)labelKeyOfChat:(OCTChat *)chat
{
    return nil;
}

+ (void)readGroupsWithTopicsInRealm:(RLMRealm *)realm
{}

+ (BOOL)knowsTopicsOfChat:(NSString *)chatUniqueIdentifier
{
    return NO;
}

+ (void)forgetGroupsForTest
{}

+ (void)placeRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat realm:(RLMRealm *)realm
{}

+ (void)keepTimesOfRow:(OCTMessageAbstract *)row realm:(RLMRealm *)realm
{}

+ (void)removeTimesOfMessages:(NSArray<OCTMessageAbstract *> *)messages realm:(RLMRealm *)realm
{}

+ (void)forgetRowsOfChat:(OCTChat *)chat removingLabel:(BOOL)removingLabel realm:(RLMRealm *)realm
{}

+ (NSArray<OCTMessageAbstract *> *)rowsOfChat:(NSString *)chatUniqueIdentifier
                                  datedNearMs:(int64_t)timeMs
                                     withinMs:(int64_t)withinMs
                                        realm:(RLMRealm *)realm
{
    return @[];
}

@end
