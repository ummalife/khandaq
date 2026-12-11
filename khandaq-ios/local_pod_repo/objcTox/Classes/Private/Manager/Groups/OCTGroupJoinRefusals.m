// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupJoinRefusals.h"

static const NSInteger kOCTGroupJoinRetryDelays = 4;
static const int64_t kOCTGroupJoinRetryDelaysMs[kOCTGroupJoinRetryDelays] = {
    20 * 1000, 60 * 1000, 3 * 60 * 1000, 10 * 60 * 1000,
};

/// One group's run of refusals.
@interface OCTGroupJoinRefusal : NSObject
@property (nonatomic, assign) OCTGroupRefusal reason;
/// The refusals for that reason, one after another.
@property (nonatomic, assign) NSInteger times;
/// When it is tried again; negative: not by itself.
@property (nonatomic, assign) int64_t dueMs;
@end

@implementation OCTGroupJoinRefusal
@end

@interface OCTGroupJoinRefusals ()
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupJoinRefusal *> *refusals;
@end

@implementation OCTGroupJoinRefusals

+ (NSArray<NSNumber *> *)retryDelaysMs
{
    NSMutableArray<NSNumber *> *delays = [NSMutableArray arrayWithCapacity:kOCTGroupJoinRetryDelays];

    for (NSInteger index = 0; index < kOCTGroupJoinRetryDelays; index++) {
        [delays addObject:@(kOCTGroupJoinRetryDelaysMs[index])];
    }

    return delays;
}

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _refusals = [NSMutableDictionary dictionary];

    return self;
}

- (BOOL)noteChatIdHex:(NSString *)chatIdHex reason:(OCTGroupRefusal)reason member:(BOOL)member nowMs:(int64_t)nowMs
{
    NSString *key = chatIdHex.lowercaseString;

    if (key.length == 0) {
        return NO;
    }

    @synchronized (self) {
        OCTGroupJoinRefusal *refusal = self.refusals[key];

        if (! refusal) {
            refusal = [OCTGroupJoinRefusal new];
            self.refusals[key] = refusal;
        }

        const BOOL first = refusal.times == 0 || refusal.reason != reason;
        refusal.times = first ? 1 : MIN(refusal.times + 1, kOCTGroupJoinRetryDelays);
        refusal.reason = reason;
        refusal.dueMs = (reason == OCTGroupRefusalInvalidPassword && ! member)
            ? -1
            : nowMs + kOCTGroupJoinRetryDelaysMs[refusal.times - 1];

        return first;
    }
}

- (BOOL)holdsChatIdHex:(NSString *)chatIdHex
{
    NSString *key = chatIdHex.lowercaseString;

    if (key.length == 0) {
        return NO;
    }

    @synchronized (self) {
        return self.refusals[key] != nil;
    }
}

- (NSArray<NSString *> *)takeDueAtMs:(int64_t)nowMs
{
    NSMutableArray<NSString *> *due = [NSMutableArray array];

    @synchronized (self) {
        [self.refusals enumerateKeysAndObjectsUsingBlock:^(NSString *key, OCTGroupJoinRefusal *refusal, BOOL *stop) {
            if (refusal.dueMs < 0 || nowMs < refusal.dueMs) {
                return;
            }

            // A try nobody answers: nobody who could is online.
            refusal.dueMs = nowMs + kOCTGroupJoinRetryDelaysMs[kOCTGroupJoinRetryDelays - 1];
            [due addObject:key];
        }];
    }

    [due sortUsingSelector:@selector(compare:)];
    return due;
}

- (int64_t)dueMsForChatIdHex:(NSString *)chatIdHex
{
    NSString *key = chatIdHex.lowercaseString;

    if (key.length == 0) {
        return -1;
    }

    @synchronized (self) {
        OCTGroupJoinRefusal *refusal = self.refusals[key];
        return refusal ? refusal.dueMs : -1;
    }
}

- (int64_t)nextDueMs
{
    int64_t next = -1;

    @synchronized (self) {
        for (OCTGroupJoinRefusal *refusal in self.refusals.allValues) {
            if (refusal.dueMs >= 0 && (next < 0 || refusal.dueMs < next)) {
                next = refusal.dueMs;
            }
        }
    }

    return next;
}

- (NSInteger)timesForChatIdHex:(NSString *)chatIdHex
{
    NSString *key = chatIdHex.lowercaseString;

    if (key.length == 0) {
        return 0;
    }

    @synchronized (self) {
        return self.refusals[key].times;
    }
}

- (void)forgetChatIdHex:(NSString *)chatIdHex
{
    NSString *key = chatIdHex.lowercaseString;

    if (key.length == 0) {
        return;
    }

    @synchronized (self) {
        [self.refusals removeObjectForKey:key];
    }
}

@end
