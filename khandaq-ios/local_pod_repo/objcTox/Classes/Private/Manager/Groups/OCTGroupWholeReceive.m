// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeReceive.h"
#import "OCTGroupWholeReceiver.h"

/// A notice of a receiver, its group, and the author of each text it names that a map held, held no more.
@interface OCTGroupWholeDue : NSObject

@property (nonatomic, copy, readonly) NSString *group;
@property (nonatomic, strong, readonly) OCTGroupWholeNotice *notice;
/// For each row of the notice, in its order, the member whose text a map held; NSNull for a text no map held.
@property (nonatomic, copy, readonly) NSArray *held;

- (instancetype)initWithGroup:(NSString *)group notice:(OCTGroupWholeNotice *)notice held:(NSArray *)held;

@end

@implementation OCTGroupWholeDue

- (instancetype)initWithGroup:(NSString *)group notice:(OCTGroupWholeNotice *)notice held:(NSArray *)held
{
    self = [super init];
    if (self) {
        _group = [group copy];
        _notice = notice;
        _held = [held copy];
    }
    return self;
}

@end

@interface OCTGroupWholeReceive ()

/// The receiver of each group a map of which waits, by the group's chat id in lower case.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTGroupWholeReceiver *> *receivers;
/// The author of each text a map took, by its row: its notification is held.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, NSString *> *held;
/// A pass of the timer was asked for and has not run.
@property (nonatomic, assign) BOOL timerSet;

@end

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the live path of the wholes of a group, as Android's
/// GroupWholeReceive.
@implementation OCTGroupWholeReceive

- (instancetype)initWithPlatform:(id<OCTGroupWholeReceivePlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
        _receivers = [NSMutableDictionary new];
        _held = [NSMutableDictionary new];
    }
    return self;
}

- (void)map:(NSData *)data groupId:(NSString *)groupId fromMember:(NSString *)member
{
    if (! self.platform || data.length == 0 || groupId.length == 0 || member.length == 0) {
        return;
    }
    NSString *group = groupId.lowercaseString;
    OCTGroupWholeReceiver *receiver = self.receivers[group];
    if (! receiver) {
        __weak typeof(self) weakSelf = self;
        receiver = [[OCTGroupWholeReceiver alloc] initWithGroupId:group signingKey:^NSData *(NSString *memberKey) {
            return [weakSelf.platform wholeSigningKeyOfMember:memberKey groupId:group];
        }];
        self.receivers[group] = receiver;
    }
    NSArray<OCTGroupWholeDue *> *due = [self take:[receiver map:data fromMember:member at:[self now]] group:group];
    if ([receiver firstEnd] < 0) {
        [self.receivers removeObjectForKey:group];
    }
    [self schedule];
    [self act:due inHand:nil];
}

- (BOOL)takesText:(NSString *)words groupId:(NSString *)groupId fromMember:(NSString *)member
{
    OCTGroupWholeReceiver *receiver = groupId.length > 0 ? self.receivers[groupId.lowercaseString] : nil;
    if (! receiver || ! self.platform || member.length == 0) {
        return NO;
    }
    return [receiver takes:[self bytesOfWords:words] fromMember:member at:[self now]];
}

- (void)text:(NSString *)words row:(NSString *)row groupId:(NSString *)groupId fromMember:(NSString *)member
{
    NSString *group = groupId.lowercaseString;
    OCTGroupWholeReceiver *receiver = group.length > 0 ? self.receivers[group] : nil;
    if (! receiver || ! self.platform || row.length == 0 || member.length == 0) {
        return;
    }
    self.held[row] = member;
    NSArray<OCTGroupWholeDue *> *due = [self take:[receiver text:[self bytesOfWords:words]
                                                              row:row
                                                       fromMember:member
                                                               at:[self now]]
                                            group:group];
    if ([receiver firstEnd] < 0) {
        [self.receivers removeObjectForKey:group];
    }
    [self act:due inHand:row];
}

- (BOOL)holdsRow:(nullable NSString *)row
{
    return row.length > 0 && self.held[row] != nil;
}

- (void)ends
{
    const int64_t now = [self now];
    NSMutableArray<OCTGroupWholeDue *> *due = [NSMutableArray new];
    for (NSString *group in [self.receivers.allKeys sortedArrayUsingSelector:@selector(compare:)]) {
        [due addObjectsFromArray:[self take:[self.receivers[group] ends:now] group:group]];
    }
    [self.receivers removeAllObjects];
    [self.held removeAllObjects];
    [self act:due inHand:nil];
}

#pragma mark - Private

- (int64_t)now
{
    return [self.platform wholeNowMs];
}

/// The UTF-8 of words as toxcore gave them, which the parts' lengths count.
- (NSData *)bytesOfWords:(NSString *)words
{
    return [words dataUsingEncoding:NSUTF8StringEncoding] ?: [NSData data];
}

/// The pass of the timer: the maps past their 60 s end, and the timer is set for the next.
- (void)timer
{
    self.timerSet = NO;
    const int64_t now = [self now];
    NSMutableArray<OCTGroupWholeDue *> *due = [NSMutableArray new];
    for (NSString *group in [self.receivers.allKeys sortedArrayUsingSelector:@selector(compare:)]) {
        OCTGroupWholeReceiver *receiver = self.receivers[group];
        [due addObjectsFromArray:[self take:[receiver tick:now] group:group]];
        if ([receiver firstEnd] < 0) {
            [self.receivers removeObjectForKey:group];
        }
    }
    [self schedule];
    [self act:due inHand:nil];
}

/// The timer is set for the first map to end, when one waits and the timer is not set.
- (void)schedule
{
    id<OCTGroupWholeReceivePlatform> platform = self.platform;
    if (self.timerSet || ! platform) {
        return;
    }
    int64_t first = -1;
    for (OCTGroupWholeReceiver *receiver in self.receivers.allValues) {
        const int64_t end = [receiver firstEnd];
        if (end >= 0 && (first < 0 || end < first)) {
            first = end;
        }
    }
    if (first < 0) {
        return;
    }
    self.timerSet = YES;
    __weak typeof(self) weakSelf = self;
    [platform wholeAfterMs:MAX(0, first - [platform wholeNowMs]) run:^{
        [weakSelf timer];
    }];
}

/// What the notices of a group ask, each with the authors of the texts it names that a map held, held no more.
- (NSArray<OCTGroupWholeDue *> *)take:(NSArray<OCTGroupWholeNotice *> *)notices group:(NSString *)group
{
    NSMutableArray<OCTGroupWholeDue *> *due = [NSMutableArray arrayWithCapacity:notices.count];
    for (OCTGroupWholeNotice *notice in notices) {
        NSMutableArray *held = [NSMutableArray arrayWithCapacity:notice.rows.count];
        for (NSString *row in notice.rows) {
            NSString *member = self.held[row];
            [held addObject:member ?: (id)[NSNull null]];
            [self.held removeObjectForKey:row];
        }
        [due addObject:[[OCTGroupWholeDue alloc] initWithGroup:group notice:notice held:held]];
    }
    return due;
}

/**
 * What the notices ask, in their order: a whole binds its rows and notifies; a text of its own a map held notifies
 * as it would have, but for `row`, the text in hand, which the receive path notifies itself. A row gone notifies
 * nothing, and a whole whose rows do not bind gives its texts back, each a message of its own.
 */
- (void)act:(NSArray<OCTGroupWholeDue *> *)due inHand:(nullable NSString *)row
{
    id<OCTGroupWholeReceivePlatform> platform = self.platform;
    if (! platform) {
        return;
    }
    for (OCTGroupWholeDue *d in due) {
        NSArray<NSString *> *rows = d.notice.rows;
        id author = d.held.firstObject;
        if (d.notice.words != nil && d.notice.map != nil && [author isKindOfClass:[NSString class]]
            && [platform wholeBindRows:rows groupId:d.group author:author words:d.notice.words map:d.notice.map]) {
            [platform wholeNotifyRows:rows groupId:d.group whole:YES];
            continue;
        }
        for (NSUInteger i = 0; i < rows.count; i++) {
            if ([rows[i] isEqualToString:row] || ! [d.held[i] isKindOfClass:[NSString class]]) {
                continue;
            }
            if ([platform wholeRowStored:rows[i]]) {
                [platform wholeNotifyRows:@[rows[i]] groupId:d.group whole:NO];
            }
        }
    }
}

@end
