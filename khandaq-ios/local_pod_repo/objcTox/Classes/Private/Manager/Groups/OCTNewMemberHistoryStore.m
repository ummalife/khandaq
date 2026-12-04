// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNewMemberHistoryStore.h"

static NSString *const kOCTNewMemberHistoryStorePrefix = @"kqnmh_";
static NSString *const kOCTNewMemberHistoryStoreHeld = @"kqnmh_held_";
static NSString *const kOCTNewMemberHistoryStoreOwn = @"kqnmh_own_";
static NSString *const kOCTNewMemberHistoryStoreJoined = @"kqnmh_joined_";
static NSString *const kOCTNewMemberHistoryStoreAttempt = @"kqnmh_attempt_";
static NSString *const kOCTNewMemberHistoryStoreServes = @"kqnmh_serves";
static NSString *const kOCTNewMemberHistoryStoreServed = @"kqnmh_served_";
static NSString *const kOCTNewMemberHistoryStorePreview = @"kqnmh_preview_";

static const NSTimeInterval kOCTNewMemberHistoryStoreHour = 3600.0;
static const NSTimeInterval kOCTNewMemberHistoryStoreDay = 86400.0;

@interface OCTNewMemberHistoryStore ()
@property (nonatomic, copy, readonly) OCTNewMemberHistoryStoreGetBlock getBlock;
@property (nonatomic, copy, readonly) OCTNewMemberHistoryStoreSetBlock setBlock;
@property (nonatomic, copy, readonly) OCTNewMemberHistoryStoreRemoveBlock removeBlock;
@property (nonatomic, copy, readonly) OCTNewMemberHistoryStorePrefixBlock prefixBlock;
@end

@implementation OCTNewMemberHistoryStore

+ (NSString *)rowPrefix
{
    return kOCTNewMemberHistoryStorePrefix;
}

- (instancetype)initWithGetBlock:(OCTNewMemberHistoryStoreGetBlock)getBlock
                        setBlock:(OCTNewMemberHistoryStoreSetBlock)setBlock
                     removeBlock:(OCTNewMemberHistoryStoreRemoveBlock)removeBlock
                     prefixBlock:(OCTNewMemberHistoryStorePrefixBlock)prefixBlock
{
    self = [super init];
    if (self) {
        _getBlock = [getBlock copy];
        _setBlock = [setBlock copy];
        _removeBlock = [removeBlock copy];
        _prefixBlock = [prefixBlock copy];
    }
    return self;
}

/// A chat id, a member's key or a message id as the rows name them: upper case, nothing but hex digits; "" otherwise.
+ (NSString *)hexName:(nullable NSString *)value
{
    NSString *upper = value.uppercaseString ?: @"";
    if (upper.length == 0 || [OCTNewMemberHistory dataOfHex:upper] == nil) {
        return @"";
    }
    return upper;
}

- (nullable NSString *)rowKey:(NSString *)prefix chatId:(nullable NSString *)chatIdHex
{
    NSString *group = [OCTNewMemberHistoryStore hexName:chatIdHex];
    return group.length > 0 ? [prefix stringByAppendingString:group] : nil;
}

- (nullable NSString *)memberRowKey:(NSString *)prefix chatId:(nullable NSString *)chatIdHex member:(nullable NSString *)member
{
    NSString *group = [OCTNewMemberHistoryStore hexName:chatIdHex];
    NSString *name = [OCTNewMemberHistoryStore hexName:member];
    return group.length > 0 && name.length > 0 ? [NSString stringWithFormat:@"%@%@_%@", prefix, group, name] : nil;
}

- (nullable NSString *)rowValueOfKey:(nullable NSString *)key
{
    return key ? self.getBlock(key) : nil;
}

#pragma mark - The setting

- (OCTNewMemberHistorySetting)settingOf:(nullable NSString *)value
{
    if ([value isEqualToString:@"1"]) {
        return OCTNewMemberHistorySettingVisible;
    }
    if ([value isEqualToString:@"0"]) {
        return OCTNewMemberHistorySettingHidden;
    }
    return OCTNewMemberHistorySettingUnknown;
}

- (OCTNewMemberHistorySetting)heldForChatId:(NSString *)chatIdHex
{
    if ([OCTNewMemberHistory isCommunityChatId:chatIdHex]) {
        return OCTNewMemberHistorySettingVisible;
    }
    return [self settingOf:[self rowValueOfKey:[self rowKey:kOCTNewMemberHistoryStoreHeld chatId:chatIdHex]]];
}

- (void)hold:(OCTNewMemberHistorySetting)value forChatId:(NSString *)chatIdHex
{
    NSString *key = [self rowKey:kOCTNewMemberHistoryStoreHeld chatId:chatIdHex];
    if (! key || (value != OCTNewMemberHistorySettingVisible && value != OCTNewMemberHistorySettingHidden)) {
        return;
    }
    self.setBlock(key, value == OCTNewMemberHistorySettingVisible ? @"1" : @"0");
}

- (OCTNewMemberHistorySetting)ownForChatId:(NSString *)chatIdHex
{
    return [self settingOf:[self rowValueOfKey:[self rowKey:kOCTNewMemberHistoryStoreOwn chatId:chatIdHex]]];
}

- (void)chooseVisible:(BOOL)visible forChatId:(NSString *)chatIdHex
{
    NSString *own = [self rowKey:kOCTNewMemberHistoryStoreOwn chatId:chatIdHex];
    NSString *held = [self rowKey:kOCTNewMemberHistoryStoreHeld chatId:chatIdHex];
    if (! own || ! held) {
        return;
    }
    NSString *value = visible ? @"1" : @"0";
    self.setBlock(own, value);
    self.setBlock(held, value);
}

#pragma mark - The join and the attempt

- (void)joinedChatId:(NSString *)chatIdHex at:(NSTimeInterval)now newMember:(BOOL)newMember
{
    NSString *joined = [self rowKey:kOCTNewMemberHistoryStoreJoined chatId:chatIdHex];
    NSString *attempt = [self rowKey:kOCTNewMemberHistoryStoreAttempt chatId:chatIdHex];
    if (! joined || ! attempt) {
        return;
    }
    self.setBlock(joined, [NSString stringWithFormat:@"%llu", (unsigned long long)MAX(0.0, floor(now))]);
    if (newMember) {
        self.setBlock(attempt, [NSString stringWithFormat:@"%.3f", now]);
    }
    else {
        self.removeBlock(attempt);
    }
}

- (uint64_t)joinedAtForChatId:(NSString *)chatIdHex
{
    NSString *value = [self rowValueOfKey:[self rowKey:kOCTNewMemberHistoryStoreJoined chatId:chatIdHex]];
    long long joined = value.longLongValue;
    return joined > 0 ? (uint64_t)joined : 0;
}

- (NSTimeInterval)attemptSinceForChatId:(NSString *)chatIdHex
{
    NSString *value = [self rowValueOfKey:[self rowKey:kOCTNewMemberHistoryStoreAttempt chatId:chatIdHex]];
    double since = value.doubleValue;
    return since > 0 ? since : 0;
}

- (void)attemptOverForChatId:(NSString *)chatIdHex
{
    NSString *key = [self rowKey:kOCTNewMemberHistoryStoreAttempt chatId:chatIdHex];
    if (key) {
        self.removeBlock(key);
    }
}

- (NSArray<NSString *> *)attempts
{
    NSMutableArray<NSString *> *groups = [NSMutableArray array];
    for (NSString *key in self.prefixBlock(kOCTNewMemberHistoryStoreAttempt)) {
        NSString *group = [key substringFromIndex:kOCTNewMemberHistoryStoreAttempt.length];
        if (group.length > 0) {
            [groups addObject:group];
        }
    }
    return [groups sortedArrayUsingSelector:@selector(compare:)];
}

- (void)forgetChatId:(NSString *)chatIdHex
{
    NSString *group = [OCTNewMemberHistoryStore hexName:chatIdHex];
    if (group.length == 0) {
        return;
    }
    @synchronized(self) {
        for (NSString *prefix in @[kOCTNewMemberHistoryStoreHeld, kOCTNewMemberHistoryStoreOwn,
                                   kOCTNewMemberHistoryStoreJoined, kOCTNewMemberHistoryStoreAttempt]) {
            self.removeBlock([prefix stringByAppendingString:group]);
        }
        for (NSString *prefix in @[kOCTNewMemberHistoryStoreServed, kOCTNewMemberHistoryStorePreview]) {
            NSString *groupPrefix = [NSString stringWithFormat:@"%@%@_", prefix, group];
            for (NSString *key in self.prefixBlock(groupPrefix)) {
                self.removeBlock(key);
            }
        }
    }
}

#pragma mark - The serves

- (NSArray<NSNumber *> *)servesAt:(NSTimeInterval)now
{
    NSMutableArray<NSNumber *> *times = [NSMutableArray array];
    for (NSString *part in [[self rowValueOfKey:kOCTNewMemberHistoryStoreServes] ?: @"" componentsSeparatedByString:@","]) {
        NSScanner *scanner = [NSScanner scannerWithString:part];
        double time = 0;
        // A damaged entry counts as no serve.
        if (! [scanner scanDouble:&time] || ! scanner.isAtEnd || time <= 0) {
            continue;
        }
        if (now - time < kOCTNewMemberHistoryStoreDay && time <= now + kOCTNewMemberHistoryStoreHour) {
            [times addObject:@(time)];
        }
    }
    return times;
}

- (NSInteger)servesWithin:(NSTimeInterval)window at:(NSTimeInterval)now
{
    NSInteger count = 0;
    for (NSNumber *time in [self servesAt:now]) {
        if (now - time.doubleValue < window) {
            count++;
        }
    }
    return count;
}

- (NSInteger)servesInLastHourAt:(NSTimeInterval)now
{
    return [self servesWithin:kOCTNewMemberHistoryStoreHour at:now];
}

- (NSInteger)servesInLastDayAt:(NSTimeInterval)now
{
    return [self servesWithin:kOCTNewMemberHistoryStoreDay at:now];
}

- (BOOL)servedMember:(NSString *)memberKey inChatId:(NSString *)chatIdHex at:(NSTimeInterval)now
{
    double time = [self rowValueOfKey:[self memberRowKey:kOCTNewMemberHistoryStoreServed chatId:chatIdHex member:memberKey]].doubleValue;
    return time > 0 && now - time < kOCTNewMemberHistoryStoreDay && time <= now + kOCTNewMemberHistoryStoreHour;
}

- (void)recordServeOfMember:(NSString *)memberKey inChatId:(NSString *)chatIdHex at:(NSTimeInterval)now
{
    @synchronized(self) {
        NSMutableArray<NSString *> *parts = [NSMutableArray array];
        for (NSNumber *time in [self servesAt:now]) {
            [parts addObject:[NSString stringWithFormat:@"%.3f", time.doubleValue]];
        }
        [parts addObject:[NSString stringWithFormat:@"%.3f", now]];
        self.setBlock(kOCTNewMemberHistoryStoreServes, [parts componentsJoinedByString:@","]);

        NSString *key = [self memberRowKey:kOCTNewMemberHistoryStoreServed chatId:chatIdHex member:memberKey];
        if (key) {
            self.setBlock(key, [NSString stringWithFormat:@"%.3f", now]);
        }
        // The marks of members served over a day ago say nothing more: they go.
        NSDictionary<NSString *, NSString *> *marks = self.prefixBlock(kOCTNewMemberHistoryStoreServed);
        for (NSString *served in marks) {
            double time = marks[served].doubleValue;
            if (! [served isEqualToString:key] && (time <= 0 || now - time >= kOCTNewMemberHistoryStoreDay)) {
                self.removeBlock(served);
            }
        }
    }
}

#pragma mark - Previews

- (BOOL)isPreviewInChatId:(NSString *)chatIdHex msgId:(NSString *)msgIdHex
{
    return [[self rowValueOfKey:[self memberRowKey:kOCTNewMemberHistoryStorePreview chatId:chatIdHex member:msgIdHex]] isEqualToString:@"1"];
}

- (void)markPreview:(BOOL)preview inChatId:(NSString *)chatIdHex msgId:(NSString *)msgIdHex
{
    NSString *key = [self memberRowKey:kOCTNewMemberHistoryStorePreview chatId:chatIdHex member:msgIdHex];
    if (! key) {
        return;
    }
    if (preview) {
        self.setBlock(key, @"1");
    }
    else {
        self.removeBlock(key);
    }
}

@end
