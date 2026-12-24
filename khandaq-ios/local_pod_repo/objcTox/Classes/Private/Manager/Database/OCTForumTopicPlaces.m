// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicPlaces.h"
#import "OCTChat.h"
#import "OCTForumTopicDated.h"
#import "OCTForumTopicRules.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageFile.h"
#import "OCTMessageText.h"
#import "OCTNgcKeyValue.h"

#import <Realm/Realm.h>

const NSUInteger kOCTForumTopicLatestRows = 32;
const int64_t kOCTForumTopicLatestWithinMs = 6000;
const int64_t kOCTForumTopicQuotedWithinMs = 5000;
NSString *const kOCTForumTopicLabelPrefix = @"kqftg_";
NSString *const kOCTForumTopicWalkPrefix = @"kqftp_";
const NSUInteger kOCTForumTopicRowsPerWalk = 1000;

/// The latest time in ms a row may say: past it a time is none (MessageReplyHelper.replyDateMs).
static const double kOCTFTLatestMs = 9.0e18;

static id<OCTForumTopicPlacer> sOCTForumTopicPlacer;
/// The groups this device knows to have topics, by the unique identifier of their chat (task 48).
static NSMutableSet<NSString *> *sOCTForumTopicKnown;
static NSUInteger sOCTForumTopicQueries;

/// A time of a row in ms as a reply carries it (MessageReplyHelper.replyDateMs): 0 for none.
static int64_t OCTFTMs(NSTimeInterval interval)
{
    const double ms = interval * 1000.0;
    if (! isfinite(ms) || ms < 1.0 || ms >= kOCTFTLatestMs) {
        return 0;
    }
    return (int64_t)ms;
}

/// `value` divided by `by` (positive), rounded down.
static int64_t OCTFTFloorDiv(int64_t value, int64_t by)
{
    int64_t quotient = value / by;
    if (value % by != 0 && value < 0) {
        quotient--;
    }
    return quotient;
}

/// Whether a time of `row` (when it was stored here, sent, received) lies within `withinMs` of `timeMs`.
static BOOL OCTFTDatedWithin(OCTMessageAbstract *row, int64_t timeMs, int64_t withinMs)
{
    const int64_t times[] = {OCTFTMs(row.dateInterval), OCTFTMs(row.tssent), OCTFTMs(row.tsrcvd)};
    for (size_t index = 0; index < sizeof(times) / sizeof(times[0]); index++) {
        if (times[index] > 0 && llabs(times[index] - timeMs) <= withinMs) {
            return YES;
        }
    }
    return NO;
}

/// Where `row` stands in the order of the chat (OCTMessageAbstract chatOrderSortDescriptorsAscending:).
static NSTimeInterval OCTFTOrderTime(OCTMessageAbstract *row)
{
    return row.sortTimestamp > 0 ? row.sortTimestamp : row.dateInterval;
}

/// The time `time` of the row `messageId` of the chat `chatId` kept as `ms` says, in the write open now: a record of its
/// second, none for no time. A record is written only when it changes.
static void OCTFTKeepTime(RLMRealm *realm, NSString *chatId, NSString *messageId, OCTForumTopicDatedTime time, int64_t ms)
{
    NSString *key = [OCTForumTopicDated identifierOfMessage:messageId time:time];
    OCTForumTopicDated *held = [OCTForumTopicDated objectInRealm:realm forPrimaryKey:key];
    if (ms <= 0) {
        if (held != nil) {
            [realm deleteObject:held];
        }
        return;
    }
    const int64_t second = OCTFTFloorDiv(ms, 1000);
    if (held != nil) {
        if (held.second != second) {
            held.second = second;
        }
        if (! [held.chatUniqueIdentifier isEqualToString:chatId]) {
            held.chatUniqueIdentifier = chatId;
        }
        return;
    }
    OCTForumTopicDated *dated = [OCTForumTopicDated new];
    dated.uniqueIdentifier = key;
    dated.second = second;
    dated.chatUniqueIdentifier = chatId;
    dated.messageUniqueIdentifier = messageId;
    [realm addObject:dated];
}

@implementation OCTForumTopicPlaces

+ (void)initialize
{
    if (self == [OCTForumTopicPlaces class]) {
        sOCTForumTopicKnown = [NSMutableSet new];
    }
}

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
    @synchronized(self) {
        return sOCTForumTopicQueries;
    }
}

+ (void)resetQueries
{
    @synchronized(self) {
        sOCTForumTopicQueries = 0;
    }
}

/// One query of the profile made to place a row or to keep its times, as the tests count them.
+ (void)countQuery
{
    @synchronized(self) {
        sOCTForumTopicQueries++;
    }
}

#pragma mark - The walk of the rows stored before a label

// Red (GRP-16, task 48): the walk is not here yet; the label keeps the times of the rows stored before in its write.

+ (NSUInteger)rowsWalked
{
    return 0;
}

+ (NSUInteger)mostRowsWalkedInOneWrite
{
    return 0;
}

+ (NSTimeInterval)longestWalkWrite
{
    return 0;
}

+ (NSUInteger)timesWritten
{
    return 0;
}

+ (BOOL)walksWaitInRealm:(RLMRealm *)realm
{
    return NO;
}

+ (BOOL)takeWalkWantedOfChat:(NSString *)chatUniqueIdentifier
{
    return NO;
}

+ (BOOL)keepTimesOfWaitingRowsInRealm:(RLMRealm *)realm
{
    return NO;
}

+ (NSString *)labelKeyOfChat:(OCTChat *)chat
{
    if (chat == nil || chat.isInvalidated || ! chat.isGroup || chat.groupChatIdHex.length == 0) {
        return nil;
    }
    return [kOCTForumTopicLabelPrefix stringByAppendingString:chat.groupChatIdHex.uppercaseString];
}

+ (void)readGroupsWithTopicsInRealm:(RLMRealm *)realm
{
    if (realm == nil) {
        return;
    }
    NSMutableSet<NSString *> *chats = [NSMutableSet new];
    RLMResults *labels = [OCTNgcKeyValue objectsInRealm:realm
                                                  where:@"uniqueIdentifier BEGINSWITH %@", kOCTForumTopicLabelPrefix];
    for (OCTNgcKeyValue *label in labels) {
        if (label.value.length > 0) {
            [chats addObject:[label.value copy]];
        }
    }
    @synchronized(self) {
        [sOCTForumTopicKnown unionSet:chats];
    }
}

+ (BOOL)knowsTopicsOfChat:(NSString *)chatUniqueIdentifier
{
    if (chatUniqueIdentifier.length == 0) {
        return NO;
    }
    @synchronized(self) {
        return [sOCTForumTopicKnown containsObject:chatUniqueIdentifier];
    }
}

+ (void)forgetGroupsForTest
{
    @synchronized(self) {
        [sOCTForumTopicKnown removeAllObjects];
    }
}

#pragma mark - Where a row stands

+ (void)placeRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat realm:(RLMRealm *)realm
{
    if (row == nil || chat == nil || chat.isInvalidated || ! chat.isGroup || realm == nil) {
        return;
    }
    // The one place a row is given (rule 34): nothing moves it after this.
    row.forumTopic = [self placeOfRow:row inChat:chat realm:realm];
}

/// Where `row`, about to be added in the write open now, stands: the id of its topic, nil for General and for none. The
/// label of its group and the times of its rows are kept on the way, when the group has topics.
+ (nullable NSString *)placeOfRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat realm:(RLMRealm *)realm
{
    if (row.groupSystemMessage) {
        // A line of this device is no message of the group: in no topic, and no time of it is kept.
        return nil;
    }
    NSString *chatId = chat.uniqueIdentifier;
    NSString *own = row.groupPrivateMessage ? nil : [self topicCarriedByRow:row];
    if (! [self knowsTopicsOfChat:chatId]) {
        if (own == nil) {
            // A row of no topic in a group of none: General, with nothing read and nothing kept (task 48). The message
            // it quotes and the file of its caption are rows of its group, which stand in General.
            return nil;
        }
        [self labelChat:chat realm:realm];
    }
    // A private message too: the quote over a reply finds it first, and that reply stands as a text.
    [self keepTimesOfRow:row chat:chatId realm:realm];
    if (row.groupPrivateMessage) {
        return nil;
    }
    if (row.messageFile != nil) {
        return own;
    }
    NSString *text = row.messageText.text;
    if (text == nil) {
        return nil;
    }
    OCTForumTopicMessage *message = [OCTForumTopicMessage new];
    message.kind = OCTForumTopicKindText;
    message.text = text;
    id<OCTForumTopicPlacer> placer = self.placer;
    // An event is the caption and the line of no file, and no reply.
    if (placer != nil && [OCTForumTopicRules readEvent:text].event == nil) {
        NSArray<OCTMessageAbstract *> *latest = [self latestRowsBeforeRow:row inChat:chatId realm:realm];
        OCTMessageAbstract *file = latest.count > 0 ? [placer fileOfText:row amongLatest:latest inChat:chat] : nil;
        if (file != nil) {
            // Rule 33: where its file stands, as the row of the file keeps it (rule 34), never by what its id names.
            return [OCTForumTopicRules isTopicId:file.forumTopic] ? file.forumTopic : nil;
        }
        const int64_t quotedMs = [placer quotedTimeMsOfText:text];
        if (quotedMs > 0) {
            NSArray<OCTMessageAbstract *> *dated = [self rowsOfChat:chatId
                                                        datedNearMs:quotedMs
                                                           withinMs:kOCTForumTopicQuotedWithinMs
                                                              realm:realm];
            OCTMessageAbstract *quoted = dated.count > 0 ? [placer messageQuotedBy:row amongDated:dated inChat:chat] : nil;
            if (quoted != nil) {
                message.quotedStandsIn = [OCTForumTopicRules isTopicId:quoted.forumTopic] ? quoted.forumTopic
                                                                                         : kOCTForumTopicGeneral;
            }
        }
    }
    NSString *standsIn = [OCTForumTopicRules standsIn:message];
    return [OCTForumTopicRules isTopicId:standsIn] ? standsIn : nil;
}

/// The topic `row` carries of its own: a file's by its id, a text's by its block or its event; nil for none.
+ (nullable NSString *)topicCarriedByRow:(OCTMessageAbstract *)row
{
    if (row.messageFile != nil) {
        return [OCTForumTopicRules fileTopicOfId:row.messageFile.groupMsgIdHashHex inGroup:YES];
    }
    NSString *text = row.messageText.text;
    if (text.length == 0) {
        return nil;
    }
    return [OCTForumTopicRules readBlock:text].topic ?: [OCTForumTopicRules readEvent:text].event.topic;
}

/// The group of `chat` known to have topics from now on, in the write open now: its label among the profile's values,
/// and the times of its rows stored before, once.
+ (void)labelChat:(OCTChat *)chat realm:(RLMRealm *)realm
{
    NSString *chatId = chat.uniqueIdentifier;
    NSString *key = [self labelKeyOfChat:chat];
    if (key != nil) {
        OCTNgcKeyValue *label = [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key];
        if (label == nil) {
            label = [OCTNgcKeyValue new];
            label.uniqueIdentifier = key;
            label.value = chatId;
            [realm addObject:label];
        }
        else if (! [label.value isEqualToString:chatId]) {
            // The group came back as another chat: its label names the chat of now.
            label.value = chatId;
        }
    }
    [self countQuery];
    RLMResults *before = [OCTMessageAbstract objectsInRealm:realm
                                                      where:@"chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                                      chatId];
    for (OCTMessageAbstract *row in before) {
        [self keepTimesOfRow:row chat:chatId realm:realm];
    }
    @synchronized(self) {
        [sOCTForumTopicKnown addObject:chatId];
    }
}

/// The rows of the chat the chat shows before `row` within kOCTForumTopicLatestWithinMs and in the second after it
/// (the second a time of a row is kept in), the latest first, at most kOCTForumTopicLatestRows: those whose caption or
/// line it may be. Read through the index of the chat of a row.
+ (NSArray<OCTMessageAbstract *> *)latestRowsBeforeRow:(OCTMessageAbstract *)row
                                                inChat:(NSString *)chatId
                                                 realm:(RLMRealm *)realm
{
    const NSTimeInterval at = OCTFTOrderTime(row);
    const NSTimeInterval within = (NSTimeInterval)kOCTForumTopicLatestWithinMs / 1000.0;
    [self countQuery];
    // The bounds go as numbers of their own: a %f of NSPredicate is a float, whose steps are 128 s at today's times.
    RLMResults *near = [OCTMessageAbstract objectsInRealm:realm
                                                    where:@"chatUniqueIdentifier == %@ AND groupSystemMessage == NO "
                                                          @"AND sortTimestamp >= %@ AND sortTimestamp <= %@",
                                                          chatId, @(at - within), @(at + 1.0)];
    near = [near sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:NO]];
    NSMutableArray<OCTMessageAbstract *> *latest = [NSMutableArray new];
    for (OCTMessageAbstract *one in near) {
        if (latest.count >= kOCTForumTopicLatestRows) {
            break;
        }
        [latest addObject:one];
    }
    return latest;
}

#pragma mark - The times kept

/// The times of `row` kept as they stand now, in the write open now: when it was stored here, sent and received.
+ (void)keepTimesOfRow:(OCTMessageAbstract *)row chat:(NSString *)chatId realm:(RLMRealm *)realm
{
    NSString *messageId = row.uniqueIdentifier;
    if (messageId.length == 0 || chatId.length == 0) {
        return;
    }
    OCTFTKeepTime(realm, chatId, messageId, OCTForumTopicDatedTimeStored, OCTFTMs(row.dateInterval));
    OCTFTKeepTime(realm, chatId, messageId, OCTForumTopicDatedTimeSent, OCTFTMs(row.tssent));
    OCTFTKeepTime(realm, chatId, messageId, OCTForumTopicDatedTimeReceived, OCTFTMs(row.tsrcvd));
}

+ (void)keepTimesOfRow:(OCTMessageAbstract *)row realm:(RLMRealm *)realm
{
    if (row == nil || row.isInvalidated || row.groupSystemMessage || realm == nil) {
        return;
    }
    NSString *chatId = row.chatUniqueIdentifier;
    if (! [self knowsTopicsOfChat:chatId]) {
        return;
    }
    [self keepTimesOfRow:row chat:chatId realm:realm];
}

+ (void)removeTimesOfMessages:(NSArray<OCTMessageAbstract *> *)messages realm:(RLMRealm *)realm
{
    if (messages == nil || realm == nil) {
        return;
    }
    // An array or the results of a query alike.
    id<NSFastEnumeration> rows = messages;
    NSMutableArray<OCTForumTopicDated *> *gone = [NSMutableArray new];
    for (OCTMessageAbstract *message in rows) {
        if (message.isInvalidated || ! [self knowsTopicsOfChat:message.chatUniqueIdentifier]) {
            continue;
        }
        for (NSInteger time = OCTForumTopicDatedTimeStored; time <= OCTForumTopicDatedTimeReceived; time++) {
            NSString *key = [OCTForumTopicDated identifierOfMessage:message.uniqueIdentifier
                                                               time:(OCTForumTopicDatedTime)time];
            OCTForumTopicDated *held = [OCTForumTopicDated objectInRealm:realm forPrimaryKey:key];
            if (held != nil) {
                [gone addObject:held];
            }
        }
    }
    if (gone.count > 0) {
        [realm deleteObjects:gone];
    }
}

+ (void)forgetRowsOfChat:(OCTChat *)chat removingLabel:(BOOL)removingLabel realm:(RLMRealm *)realm
{
    NSString *chatId = (chat == nil || chat.isInvalidated) ? nil : chat.uniqueIdentifier;
    if (chatId.length == 0 || realm == nil) {
        return;
    }
    if ([self knowsTopicsOfChat:chatId]) {
        RLMResults *left = [OCTForumTopicDated objectsInRealm:realm where:@"chatUniqueIdentifier == %@", chatId];
        if (left.count > 0) {
            [realm deleteObjects:left];
        }
    }
    if (! removingLabel) {
        // Rule 21: a history cleared keeps what the group holds of its topics.
        return;
    }
    NSString *key = [self labelKeyOfChat:chat];
    OCTNgcKeyValue *label = key != nil ? [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key] : nil;
    if (label != nil) {
        [realm deleteObject:label];
    }
    @synchronized(self) {
        [sOCTForumTopicKnown removeObject:chatId];
    }
}

+ (NSArray<OCTMessageAbstract *> *)rowsOfChat:(NSString *)chatUniqueIdentifier
                                  datedNearMs:(int64_t)timeMs
                                     withinMs:(int64_t)withinMs
                                        realm:(RLMRealm *)realm
{
    if (chatUniqueIdentifier.length == 0 || realm == nil || timeMs <= 0 || (double)timeMs >= kOCTFTLatestMs
        || withinMs < 0 || withinMs > kOCTForumTopicQuotedWithinMs) {
        return @[];
    }
    const int64_t first = OCTFTFloorDiv(timeMs - withinMs, 1000);
    const int64_t last = OCTFTFloorDiv(timeMs + withinMs, 1000);
    NSMutableArray<NSNumber *> *seconds = [NSMutableArray new];
    for (int64_t second = first; second <= last; second++) {
        [seconds addObject:@(second)];
    }
    [self countQuery];
    // By the index of the seconds, of every group: the chat is told apart here, as an index of it would read the rows
    // through the chat (task 48).
    RLMResults *dated = [OCTForumTopicDated objectsInRealm:realm where:@"second IN %@", seconds];
    NSMutableOrderedSet<NSString *> *ids = [NSMutableOrderedSet new];
    for (OCTForumTopicDated *one in dated) {
        if ([one.chatUniqueIdentifier isEqualToString:chatUniqueIdentifier]) {
            [ids addObject:one.messageUniqueIdentifier];
        }
    }
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    for (NSString *messageId in ids) {
        OCTMessageAbstract *row = [OCTMessageAbstract objectInRealm:realm forPrimaryKey:messageId];
        // A second is read whole; the while itself is kept to the ms.
        if (row != nil && ! row.isInvalidated && OCTFTDatedWithin(row, timeMs, withinMs)) {
            [rows addObject:row];
        }
    }
    [rows sortUsingComparator:^NSComparisonResult (OCTMessageAbstract *one, OCTMessageAbstract *other) {
        const NSTimeInterval oneAt = OCTFTOrderTime(one);
        const NSTimeInterval otherAt = OCTFTOrderTime(other);
        if (oneAt != otherAt) {
            return oneAt < otherAt ? NSOrderedAscending : NSOrderedDescending;
        }
        if (one.dateInterval != other.dateInterval) {
            return one.dateInterval < other.dateInterval ? NSOrderedAscending : NSOrderedDescending;
        }
        return NSOrderedSame;
    }];
    return rows;
}

@end
