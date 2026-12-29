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
#include <time.h>

const NSUInteger kOCTForumTopicLatestRows = 32;
const int64_t kOCTForumTopicLatestWithinMs = 6000;
const int64_t kOCTForumTopicQuotedWithinMs = 5000;
NSString *const kOCTForumTopicLabelPrefix = @"kqftg_";
NSString *const kOCTForumTopicWalkPrefix = @"kqftp_";
const NSUInteger kOCTForumTopicRowsPerWalk = 1000;

/// The latest time in ms a row may say: past it a time is none (MessageReplyHelper.replyDateMs).
static const double kOCTFTLatestMs = 9.0e18;
/// The rows of a group one pass of a walk through them reads for its next writes, at most: a walk of n rows passes
/// through them n / kOCTFTRowsPerWalkPass times and once more, whatever its writes.
static const NSUInteger kOCTFTRowsPerWalkPass = 10000;

/// What a pass of a walk through the rows of its group read for its next writes: the ids of the rows after the one its
/// record named, in the order of the walk, and how far its writes went in them.
@interface OCTForumTopicWalkPass : NSObject
/// The profile and the chat of the walk, and the value of its record its next write goes on from.
@property (copy, nonatomic) NSString *profile;
@property (copy, nonatomic) NSString *chatId;
@property (copy, nonatomic) NSString *record;
@property (copy, nonatomic) NSArray<NSString *> *ids;
@property (assign, nonatomic) NSUInteger next;
/// Whether no row of the group came after the last of `ids` as the pass went through them.
@property (assign, nonatomic) BOOL last;
@end

@implementation OCTForumTopicWalkPass
@end

static id<OCTForumTopicPlacer> sOCTForumTopicPlacer;
/// The keys of the members hidden here as the app gave them last, in upper case: never changed, only put in its place.
static NSSet<NSString *> *sOCTForumTopicHiddenKeys;
/// The groups this device knows to have topics, by the unique identifier of their chat (task 48).
static NSMutableSet<NSString *> *sOCTForumTopicKnown;
/// The groups whose label a write put since the realm manager last looked: the walk of their rows waits for it.
static NSMutableSet<NSString *> *sOCTForumTopicWalksWanted;
static NSUInteger sOCTForumTopicQueries;
static NSUInteger sOCTForumTopicRowsWalked;
static NSUInteger sOCTForumTopicMostRowsWalked;
static NSTimeInterval sOCTForumTopicLongestWalkWrite;
static NSUInteger sOCTForumTopicTimesWritten;
static NSUInteger sOCTForumTopicWalkPasses;
static BOOL sOCTForumTopicRecordsWalkedRows;
static NSMutableArray<NSString *> *sOCTForumTopicWalkedRowIds;
/// The pass the next write of a walk goes on with, nil when none: read again when it does not go on from its record.
static OCTForumTopicWalkPass *sOCTForumTopicWalkPass;
#if DEBUG
/// The reads of the rows of a group through the index of its chat the places made, as the tests count them.
static NSUInteger sOCTForumTopicChatReads;
#endif

/// One read of the rows of a group through the index of its chat, every row of the group read for it: counted for the
/// tests in a Debug build, and in a Release build neither counted nor paid for.
static inline void OCTFTCountChatRead(void)
{
#if DEBUG
    @synchronized([OCTForumTopicPlaces class]) {
        sOCTForumTopicChatReads++;
    }
#endif
}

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
/// second, none for no time. A record is written only when it changes: whether it was (added, changed or removed).
static BOOL OCTFTKeepTime(RLMRealm *realm, NSString *chatId, NSString *messageId, OCTForumTopicDatedTime time, int64_t ms)
{
    NSString *key = [OCTForumTopicDated identifierOfMessage:messageId time:time];
    OCTForumTopicDated *held = [OCTForumTopicDated objectInRealm:realm forPrimaryKey:key];
    if (ms <= 0) {
        if (held != nil) {
            [realm deleteObject:held];
            return YES;
        }
        return NO;
    }
    const int64_t second = OCTFTFloorDiv(ms, 1000);
    if (held != nil) {
        BOOL changed = NO;
        if (held.second != second) {
            held.second = second;
            changed = YES;
        }
        if (! [held.chatUniqueIdentifier isEqualToString:chatId]) {
            held.chatUniqueIdentifier = chatId;
            changed = YES;
        }
        return changed;
    }
    OCTForumTopicDated *dated = [OCTForumTopicDated new];
    dated.uniqueIdentifier = key;
    dated.second = second;
    dated.chatUniqueIdentifier = chatId;
    dated.messageUniqueIdentifier = messageId;
    [realm addObject:dated];
    return YES;
}

/// The order of a walk: the ids of the rows as they are written, character by character.
static NSComparisonResult OCTFTWalkOrder(NSString *one, NSString *other)
{
    return [one compare:other options:NSLiteralSearch];
}

/// The id of the last row a walk went over as its record `record` says it ("<rows walked>|<the id of the last one>",
/// "0|" before its first write), nil before its first write; `walked` the rows it went over.
static NSString *OCTFTWalkRecordLastId(NSString *record, NSUInteger *walked)
{
    *walked = 0;
    const NSRange bar = record != nil ? [record rangeOfString:@"|"] : NSMakeRange(NSNotFound, 0);
    if (bar.location == NSNotFound) {
        return nil;
    }
    const long long count = [record substringToIndex:bar.location].longLongValue;
    *walked = count > 0 ? (NSUInteger)count : 0;
    NSString *lastId = [record substringFromIndex:NSMaxRange(bar)];
    return lastId.length > 0 ? lastId : nil;
}

/// The order of the latest rows before a text, the latest first: the order of the chat
/// (OCTMessageAbstract chatOrderSortDescriptorsAscending:NO, by sortTimestamp, then dateInterval), then, of rows of the
/// same two times, which that order leaves as Realm finds them, the order of a walk of their ids. One order for both
/// reads of them, through the chat while the walk of the group waits and by the times kept once it ended: the same rows
/// in the same order either way.
static NSComparisonResult OCTFTLatestFirst(OCTMessageAbstract *one, OCTMessageAbstract *other)
{
    if (one.sortTimestamp != other.sortTimestamp) {
        return one.sortTimestamp > other.sortTimestamp ? NSOrderedAscending : NSOrderedDescending;
    }
    if (one.dateInterval != other.dateInterval) {
        return one.dateInterval > other.dateInterval ? NSOrderedAscending : NSOrderedDescending;
    }
    return OCTFTWalkOrder(one.uniqueIdentifier, other.uniqueIdentifier);
}

/// The first kOCTForumTopicLatestRows of `rows` in the order of the latest rows (OCTFTLatestFirst).
static NSArray<OCTMessageAbstract *> *OCTFTLatestOf(NSMutableArray<OCTMessageAbstract *> *rows)
{
    [rows sortUsingComparator:^NSComparisonResult (OCTMessageAbstract *one, OCTMessageAbstract *other) {
        return OCTFTLatestFirst(one, other);
    }];
    const NSUInteger most = kOCTForumTopicLatestRows;
    if (rows.count > most) {
        [rows removeObjectsInRange:NSMakeRange(most, rows.count - most)];
    }
    return rows;
}

@implementation OCTForumTopicPlaces

+ (void)initialize
{
    if (self == [OCTForumTopicPlaces class]) {
        sOCTForumTopicKnown = [NSMutableSet new];
        sOCTForumTopicWalksWanted = [NSMutableSet new];
        sOCTForumTopicWalkedRowIds = [NSMutableArray new];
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

+ (NSSet<NSString *> *)hiddenAuthorKeys
{
    @synchronized(self) {
        return sOCTForumTopicHiddenKeys ?: [NSSet set];
    }
}

+ (void)setHiddenAuthorKeys:(NSSet<NSString *> *)hiddenAuthorKeys
{
    NSMutableSet<NSString *> *keys = [NSMutableSet setWithCapacity:hiddenAuthorKeys.count];
    for (NSString *key in hiddenAuthorKeys) {
        if (key.length > 0) {
            [keys addObject:key.uppercaseString];
        }
    }
    NSSet<NSString *> *snapshot = [keys copy];
    @synchronized(self) {
        sOCTForumTopicHiddenKeys = snapshot;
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
        sOCTForumTopicRowsWalked = 0;
        sOCTForumTopicMostRowsWalked = 0;
        sOCTForumTopicLongestWalkWrite = 0;
        sOCTForumTopicTimesWritten = 0;
        sOCTForumTopicWalkPasses = 0;
        [sOCTForumTopicWalkedRowIds removeAllObjects];
#if DEBUG
        sOCTForumTopicChatReads = 0;
#endif
    }
}

#if DEBUG
+ (NSUInteger)chatReads
{
    @synchronized(self) {
        return sOCTForumTopicChatReads;
    }
}
#endif

/// One query of the profile made to place a row or to keep its times, as the tests count them.
+ (void)countQuery
{
    @synchronized(self) {
        sOCTForumTopicQueries++;
    }
}

#pragma mark - The walk of the rows stored before a label

+ (NSUInteger)rowsWalked
{
    @synchronized(self) {
        return sOCTForumTopicRowsWalked;
    }
}

+ (NSUInteger)mostRowsWalkedInOneWrite
{
    @synchronized(self) {
        return sOCTForumTopicMostRowsWalked;
    }
}

+ (NSTimeInterval)longestWalkWrite
{
    @synchronized(self) {
        return sOCTForumTopicLongestWalkWrite;
    }
}

+ (NSUInteger)timesWritten
{
    @synchronized(self) {
        return sOCTForumTopicTimesWritten;
    }
}

+ (NSUInteger)walkPasses
{
    @synchronized(self) {
        return sOCTForumTopicWalkPasses;
    }
}

+ (BOOL)recordsWalkedRows
{
    @synchronized(self) {
        return sOCTForumTopicRecordsWalkedRows;
    }
}

+ (void)setRecordsWalkedRows:(BOOL)recordsWalkedRows
{
    @synchronized(self) {
        sOCTForumTopicRecordsWalkedRows = recordsWalkedRows;
    }
}

+ (NSArray<NSString *> *)walkedRowIds
{
    @synchronized(self) {
        return [sOCTForumTopicWalkedRowIds copy];
    }
}

/// One pass of a walk through the rows of a group, as the tests count them.
+ (void)countWalkPass
{
    @synchronized(self) {
        sOCTForumTopicWalkPasses++;
    }
}

/// `count` times of rows written, as the tests count them.
+ (void)countTimesWritten:(NSUInteger)count
{
    if (count == 0) {
        return;
    }
    @synchronized(self) {
        sOCTForumTopicTimesWritten += count;
    }
}

/// The records of the walks that wait in `realm`, each of a group whose label was put after rows of it were stored.
+ (RLMResults<OCTNgcKeyValue *> *)waitingWalksInRealm:(RLMRealm *)realm
{
    return [OCTNgcKeyValue objectsInRealm:realm where:@"uniqueIdentifier BEGINSWITH %@", kOCTForumTopicWalkPrefix];
}

/// The record of the walk of the rows of the chat `chatId`, nil when none waits.
+ (nullable OCTNgcKeyValue *)walkOfChat:(NSString *)chatId realm:(RLMRealm *)realm
{
    return [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:[kOCTForumTopicWalkPrefix stringByAppendingString:chatId]];
}

+ (BOOL)walksWaitInRealm:(RLMRealm *)realm
{
    return realm != nil && [self waitingWalksInRealm:realm].count > 0;
}

+ (BOOL)takeWalkWantedOfChat:(NSString *)chatUniqueIdentifier
{
    if (chatUniqueIdentifier.length == 0) {
        return NO;
    }
    @synchronized(self) {
        if (! [sOCTForumTopicWalksWanted containsObject:chatUniqueIdentifier]) {
            return NO;
        }
        [sOCTForumTopicWalksWanted removeObject:chatUniqueIdentifier];
        return YES;
    }
}

/// The walk of the rows of the chat `chatId` stored until now asked for, in the write open now: its record, from the
/// first row, unless one waits already. The realm manager starts it once the write is in.
+ (void)askWalkOfChat:(NSString *)chatId realm:(RLMRealm *)realm
{
    if ([self walkOfChat:chatId realm:realm] == nil) {
        OCTNgcKeyValue *walk = [OCTNgcKeyValue new];
        walk.uniqueIdentifier = [kOCTForumTopicWalkPrefix stringByAppendingString:chatId];
        walk.value = @"0|";
        [realm addObject:walk];
    }
    @synchronized(self) {
        [sOCTForumTopicWalksWanted addObject:chatId];
    }
}

/// The profile of `realm`, by its file.
+ (NSString *)profileOfRealm:(RLMRealm *)realm
{
    RLMRealmConfiguration *configuration = realm.configuration;
    return configuration.fileURL.path ?: (configuration.inMemoryIdentifier ?: @"");
}

/// One pass through the rows of the group of the chat `chatId`: the ids of the rows after `afterId` (from the first
/// when nil) in the order of the walk, kOCTFTRowsPerWalkPass of them at most, the lowest kept as it goes; `last` says
/// whether no row came after them.
+ (NSArray<NSString *> *)idsOfRowsOfChat:(NSString *)chatId
                                   after:(nullable NSString *)afterId
                                   realm:(RLMRealm *)realm
                                    last:(BOOL *)last
{
    [self countWalkPass];
    RLMResults<OCTMessageAbstract *> *rows = [OCTMessageAbstract objectsInRealm:realm
                                                                          where:@"chatUniqueIdentifier == %@ "
                                                                                @"AND groupSystemMessage == NO",
                                                                                chatId];
    const NSUInteger most = kOCTFTRowsPerWalkPass;
    NSComparator order = ^NSComparisonResult(NSString *one, NSString *other) {
        return OCTFTWalkOrder(one, other);
    };
    NSMutableArray<NSString *> *ids = [NSMutableArray arrayWithCapacity:2 * most];
    // Once the ids were cut to the lowest `most`, the highest of them: a row past it is not among the next ones.
    NSString *bound = nil;
    BOOL beyond = NO;
    for (OCTMessageAbstract *row in rows) {
        @autoreleasepool {
            NSString *rowId = row.uniqueIdentifier;
            if (rowId.length == 0 || (afterId != nil && OCTFTWalkOrder(rowId, afterId) != NSOrderedDescending)) {
                continue;
            }
            if (bound != nil && OCTFTWalkOrder(rowId, bound) != NSOrderedAscending) {
                beyond = YES;
                continue;
            }
            [ids addObject:rowId];
            if (ids.count >= 2 * most) {
                [ids sortUsingComparator:order];
                [ids removeObjectsInRange:NSMakeRange(most, ids.count - most)];
                bound = ids.lastObject;
                beyond = YES;
            }
        }
    }
    [ids sortUsingComparator:order];
    if (ids.count > most) {
        [ids removeObjectsInRange:NSMakeRange(most, ids.count - most)];
        beyond = YES;
    }
    *last = ! beyond;
    return [ids copy];
}

/// The rows the next write of the walk of the chat `chatId` takes, for the value `record` of its record: those the pass
/// read before when its writes went on from that value and it has some left or is the last, else read now by a pass
/// through the rows of the group after the row the record names.
+ (OCTForumTopicWalkPass *)passOfWalkOfChat:(NSString *)chatId
                                     record:(nullable NSString *)record
                                    profile:(NSString *)profile
                                      realm:(RLMRealm *)realm
{
    NSString *value = record ?: @"";
    @synchronized(self) {
        OCTForumTopicWalkPass *kept = sOCTForumTopicWalkPass;
        if (kept != nil && [kept.profile isEqualToString:profile] && [kept.chatId isEqualToString:chatId]
            && [kept.record isEqualToString:value] && (kept.next < kept.ids.count || kept.last)) {
            return kept;
        }
    }
    NSUInteger walked = 0;
    NSString *afterId = OCTFTWalkRecordLastId(value, &walked);
    BOOL last = NO;
    OCTForumTopicWalkPass *pass = [OCTForumTopicWalkPass new];
    pass.profile = profile;
    pass.chatId = chatId;
    pass.record = value;
    pass.ids = [self idsOfRowsOfChat:chatId after:afterId realm:realm last:&last];
    pass.next = 0;
    pass.last = last;
    return pass;
}

/// The pass of a walk its next write goes on with: `pass` from `next` on, for the value `record` of its record; none
/// when `pass` is nil.
+ (void)keepWalkPass:(nullable OCTForumTopicWalkPass *)pass record:(nullable NSString *)record next:(NSUInteger)next
{
    OCTForumTopicWalkPass *kept = nil;
    if (pass != nil && record != nil) {
        kept = [OCTForumTopicWalkPass new];
        kept.profile = pass.profile;
        kept.chatId = pass.chatId;
        kept.record = record;
        kept.ids = pass.ids;
        kept.next = next;
        kept.last = pass.last;
    }
    @synchronized(self) {
        sOCTForumTopicWalkPass = kept;
    }
}

+ (BOOL)keepTimesOfWaitingRowsInRealm:(RLMRealm *)realm
{
    if (realm == nil || realm.inWriteTransaction) {
        return NO;
    }
    BOOL more = NO;
    @autoreleasepool {
        // The walk and the rows its write takes, read before the write: a pass through the rows of its group, outside
        // the write, when the one read before does not go on from its record.
        OCTNgcKeyValue *waiting = [self waitingWalksInRealm:realm].firstObject;
        if (waiting == nil) {
            return NO;
        }
        NSString *chatId = [waiting.uniqueIdentifier substringFromIndex:kOCTForumTopicWalkPrefix.length];
        NSString *profile = [self profileOfRealm:realm];
        OCTForumTopicWalkPass *pass = [self passOfWalkOfChat:chatId record:waiting.value profile:profile realm:realm];
        const BOOL records = self.recordsWalkedRows;
        const uint64_t began = clock_gettime_nsec_np(CLOCK_UPTIME_RAW);
        [realm beginWriteTransaction];
        OCTNgcKeyValue *walk = [self walkOfChat:chatId realm:realm];
        if (walk == nil) {
            // Gone meanwhile with the rows of its chat; another may wait.
            more = [self waitingWalksInRealm:realm].count > 0;
            [realm cancelWriteTransaction];
            return more;
        }
        if (! [walk.value isEqualToString:pass.record]) {
            // Another write moved the walk meanwhile: its rows are read again, in this write, from its record as it is.
            pass = [self passOfWalkOfChat:chatId record:walk.value profile:profile realm:realm];
        }
        NSUInteger walkedBefore = 0;
        NSString *lastId = OCTFTWalkRecordLastId(walk.value, &walkedBefore);
        const NSUInteger from = MIN(pass.next, pass.ids.count);
        const NSUInteger end = MIN(pass.ids.count, from + kOCTForumTopicRowsPerWalk);
        // The rows of this write, in the order of the walk: the order the record goes on by.
        NSArray<NSString *> *batch = [pass.ids subarrayWithRange:NSMakeRange(from, end - from)];
        NSMutableArray<NSString *> *went = records ? [NSMutableArray arrayWithCapacity:batch.count] : nil;
        NSUInteger walked = 0;
        NSUInteger written = 0;
        for (NSString *rowId in batch) {
            @autoreleasepool {
                OCTMessageAbstract *row = [OCTMessageAbstract objectInRealm:realm forPrimaryKey:rowId];
                // A row deleted since the pass is not walked.
                if (row == nil || row.isInvalidated || row.groupSystemMessage
                    || ! [row.chatUniqueIdentifier isEqualToString:chatId]) {
                    continue;
                }
                written += [self keepTimesOfRow:row chat:chatId realm:realm];
                walked++;
                [went addObject:rowId];
            }
        }
        const BOOL ends = end >= pass.ids.count && pass.last;
        NSString *record = nil;
        if (ends) {
            [realm deleteObject:walk];
        }
        else {
            record = [NSString stringWithFormat:@"%lu|%@", (unsigned long)(walkedBefore + walked),
                                                batch.lastObject ?: (lastId ?: @"")];
            walk.value = record;
        }
        more = [self waitingWalksInRealm:realm].count > 0;
        NSError *error = nil;
        if (! [realm commitWriteTransaction:&error]) {
            if (realm.inWriteTransaction) {
                [realm cancelWriteTransaction];
            }
            [self keepWalkPass:nil record:nil next:0];
            return NO;
        }
        const NSTimeInterval took = (NSTimeInterval)(clock_gettime_nsec_np(CLOCK_UPTIME_RAW) - began) / 1e9;
        [self keepWalkPass:(ends ? nil : pass) record:record next:end];
        @synchronized(self) {
            sOCTForumTopicRowsWalked += walked;
            sOCTForumTopicMostRowsWalked = MAX(sOCTForumTopicMostRowsWalked, walked);
            sOCTForumTopicLongestWalkWrite = MAX(sOCTForumTopicLongestWalkWrite, took);
            sOCTForumTopicTimesWritten += written;
            if (went != nil) {
                [sOCTForumTopicWalkedRowIds addObjectsFromArray:went];
            }
        }
    }
    return more;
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
        // A walk of the profile goes on from its record alone: what a pass read before the profile opened is not taken.
        sOCTForumTopicWalkPass = nil;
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
        [sOCTForumTopicWalksWanted removeAllObjects];
        sOCTForumTopicWalkPass = nil;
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
        if ([self hidesAuthorOfRow:row]) {
            // Rules 8, 33 and 42: a row of a member hidden here gives no group topics. It stands in General, out of
            // sight, whatever it carries; an event of theirs is still taken by the role of its author (rule 9), and a
            // topic taken labels the group (OCTRealmManager offerForumTopic:topicId:groupId:markingRow:).
            return nil;
        }
        [self labelChat:chat realm:realm];
    }
    // A private message too: the quote over a reply finds it first, and that reply stands as a text.
    [self countTimesWritten:[self keepTimesOfRow:row chat:chatId realm:realm]];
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

/// Whether `row` is a row of a member hidden here, by the keys the app gave last (hiddenAuthorKeys), as the chat hides one
/// (AirHiddenMembers.hides): the key the row keeps of its author, matched in any case, which is a text's of the history
/// on its text, a file's on its file, and a live text's on the row itself (groupPrivatePeerPubkey names the author of a
/// row of someone else). Never a row of ours, nor one that keeps no key.
+ (BOOL)hidesAuthorOfRow:(OCTMessageAbstract *)row
{
    NSSet<NSString *> *keys = self.hiddenAuthorKeys;
    if (keys.count == 0 || [row isOutgoing]) {
        return NO;
    }
    NSString *key = row.messageText.groupSenderPubkey;
    if (key.length == 0) {
        key = row.messageFile.groupSenderPubkey;
    }
    if (key.length == 0) {
        key = row.groupPrivatePeerPubkey;
    }
    return key.length > 0 && [keys containsObject:key.uppercaseString];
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
/// and the walk of its rows stored before asked for, which keeps their times in writes of its own (task 48). A label
/// that names the chat already asked for it as it was put.
+ (void)labelChat:(OCTChat *)chat realm:(RLMRealm *)realm
{
    NSString *chatId = chat.uniqueIdentifier;
    NSString *key = [self labelKeyOfChat:chat];
    OCTNgcKeyValue *label = key != nil ? [OCTNgcKeyValue objectInRealm:realm forPrimaryKey:key] : nil;
    const BOOL labelled = label != nil && [label.value isEqualToString:chatId];
    if (key != nil && label == nil) {
        label = [OCTNgcKeyValue new];
        label.uniqueIdentifier = key;
        label.value = chatId;
        [realm addObject:label];
    }
    else if (label != nil && ! labelled) {
        // The group came back as another chat: its label names the chat of now.
        label.value = chatId;
    }
    if (! labelled) {
        [self askWalkOfChat:chatId realm:realm];
    }
    @synchronized(self) {
        [sOCTForumTopicKnown addObject:chatId];
    }
}

/// The rows of the chat the chat shows before `row` within kOCTForumTopicLatestWithinMs and in the second after it
/// (the second a time of a row is kept in), the latest first, at most kOCTForumTopicLatestRows: those whose caption or
/// line it may be, rows of the same two times by their ids (OCTFTLatestFirst). Read by the index of the seconds of the
/// times kept, as the rows near the time a reply names are: each row of a group with topics stands in the order of its
/// chat within the second of a time of it kept (each add of a row of a group in OCTRealmManager: a row of the history
/// where it came, in the second it keeps as received; -sortTimestampOfSyncedRowAt:inChat: there for a text of ours the
/// history brings back and a row of it made ours). While the walk of the group waits, a row stored before its label
/// may keep no time yet: read through the index of the chat of a row, as before, in the same order.
+ (NSArray<OCTMessageAbstract *> *)latestRowsBeforeRow:(OCTMessageAbstract *)row
                                                inChat:(NSString *)chatId
                                                 realm:(RLMRealm *)realm
{
    const NSTimeInterval at = OCTFTOrderTime(row);
    const NSTimeInterval within = (NSTimeInterval)kOCTForumTopicLatestWithinMs / 1000.0;
    const NSTimeInterval from = at - within;
    const NSTimeInterval to = at + 1.0;
    const int64_t fromMs = OCTFTMs(from);
    const int64_t toMs = OCTFTMs(to);
    [self countQuery];
    NSMutableArray<OCTMessageAbstract *> *latest = [NSMutableArray new];
    if (chatId.length > 0 && fromMs > 0 && toMs > 0 && [self walkOfChat:chatId realm:realm] == nil) {
        // The rows the query through the chat below finds: read by the seconds of the while, the chat and the while
        // to the ms told apart here.
        NSArray<OCTMessageAbstract *> *kept = [self rowsOfChat:chatId
                                                keptFromSecond:OCTFTFloorDiv(fromMs, 1000)
                                                      toSecond:OCTFTFloorDiv(toMs, 1000)
                                                         realm:realm];
        for (OCTMessageAbstract *one in kept) {
            if ([one.chatUniqueIdentifier isEqualToString:chatId] && ! one.groupSystemMessage
                && one.sortTimestamp >= from && one.sortTimestamp <= to) {
                [latest addObject:one];
            }
        }
        return OCTFTLatestOf(latest);
    }
    OCTFTCountChatRead();
    // The bounds go as numbers of their own: a %f of NSPredicate is a float, whose steps are 128 s at today's times.
    RLMResults *near = [OCTMessageAbstract objectsInRealm:realm
                                                    where:@"chatUniqueIdentifier == %@ AND groupSystemMessage == NO "
                                                          @"AND sortTimestamp >= %@ AND sortTimestamp <= %@",
                                                          chatId, @(from), @(to)];
    near = [near sortedResultsUsingDescriptors:[OCTMessageAbstract chatOrderSortDescriptorsAscending:NO]];
    // The first kOCTForumTopicLatestRows by the order of the chat and each next row of the same two times as the last
    // of them: the rows of the same times where they end are all there for their ids to tell apart.
    OCTMessageAbstract *last = nil;
    for (OCTMessageAbstract *one in near) {
        if (latest.count >= kOCTForumTopicLatestRows
            && (one.sortTimestamp != last.sortTimestamp || one.dateInterval != last.dateInterval)) {
            break;
        }
        [latest addObject:one];
        last = one;
    }
    return OCTFTLatestOf(latest);
}

#pragma mark - The times kept

/// The times of `row` kept as they stand now, in the write open now: when it was stored here, sent and received. The
/// records written, a time kept already not written again.
+ (NSUInteger)keepTimesOfRow:(OCTMessageAbstract *)row chat:(NSString *)chatId realm:(RLMRealm *)realm
{
    NSString *messageId = row.uniqueIdentifier;
    if (messageId.length == 0 || chatId.length == 0) {
        return 0;
    }
    NSUInteger written = 0;
    written += OCTFTKeepTime(realm, chatId, messageId, OCTForumTopicDatedTimeStored, OCTFTMs(row.dateInterval)) ? 1 : 0;
    written += OCTFTKeepTime(realm, chatId, messageId, OCTForumTopicDatedTimeSent, OCTFTMs(row.tssent)) ? 1 : 0;
    written += OCTFTKeepTime(realm, chatId, messageId, OCTForumTopicDatedTimeReceived, OCTFTMs(row.tsrcvd)) ? 1 : 0;
    return written;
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
    [self countTimesWritten:[self keepTimesOfRow:row chat:chatId realm:realm]];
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
    // The walk of its rows has none left to walk.
    OCTNgcKeyValue *walk = [self walkOfChat:chatId realm:realm];
    if ([self knowsTopicsOfChat:chatId] || walk != nil) {
        RLMResults *left = [OCTForumTopicDated objectsInRealm:realm where:@"chatUniqueIdentifier == %@", chatId];
        if (left.count > 0) {
            [realm deleteObjects:left];
        }
    }
    if (walk != nil) {
        [realm deleteObject:walk];
    }
    @synchronized(self) {
        [sOCTForumTopicWalksWanted removeObject:chatId];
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
    [self countQuery];
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    if ([self walkOfChat:chatUniqueIdentifier realm:realm] != nil) {
        // The walk of the group waits (task 48): the times of rows stored before its label may be kept not yet. Its
        // rows are read through the rows of the group, by the same times, the seconds whole: the record of the walk and
        // the rows are of the same snapshot.
        NSNumber *from = @((double)first);
        NSNumber *to = @((double)(last + 1));
        OCTFTCountChatRead();
        RLMResults *near = [OCTMessageAbstract objectsInRealm:realm
                                                        where:@"chatUniqueIdentifier == %@ AND groupSystemMessage == NO "
                                                              @"AND ((dateInterval >= %@ AND dateInterval < %@) "
                                                              @"OR (tssent >= %@ AND tssent < %@) "
                                                              @"OR (tsrcvd >= %@ AND tsrcvd < %@))",
                                                              chatUniqueIdentifier, from, to, from, to, from, to];
        for (OCTMessageAbstract *row in near) {
            if (OCTFTDatedWithin(row, timeMs, withinMs)) {
                [rows addObject:row];
            }
        }
    }
    else {
        NSArray<OCTMessageAbstract *> *kept = [self rowsOfChat:chatUniqueIdentifier
                                                keptFromSecond:first
                                                      toSecond:last
                                                         realm:realm];
        for (OCTMessageAbstract *row in kept) {
            // A second is read whole; the while itself is kept to the ms.
            if (OCTFTDatedWithin(row, timeMs, withinMs)) {
                [rows addObject:row];
            }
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

/// The rows of the chat `chatId` of which a time is kept in a second from `first` to `last`, each once: by the index of
/// the seconds, of every group, the chat told apart here, as an index of it would read the rows through the chat (task
/// 48). A row gone since its times were kept is none.
+ (NSArray<OCTMessageAbstract *> *)rowsOfChat:(NSString *)chatId
                               keptFromSecond:(int64_t)first
                                     toSecond:(int64_t)last
                                        realm:(RLMRealm *)realm
{
    NSMutableArray<NSNumber *> *seconds = [NSMutableArray new];
    for (int64_t second = first; second <= last; second++) {
        [seconds addObject:@(second)];
    }
    RLMResults *dated = [OCTForumTopicDated objectsInRealm:realm where:@"second IN %@", seconds];
    NSMutableOrderedSet<NSString *> *ids = [NSMutableOrderedSet new];
    for (OCTForumTopicDated *one in dated) {
        if ([one.chatUniqueIdentifier isEqualToString:chatId]) {
            [ids addObject:one.messageUniqueIdentifier];
        }
    }
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray arrayWithCapacity:ids.count];
    for (NSString *messageId in ids) {
        OCTMessageAbstract *row = [OCTMessageAbstract objectInRealm:realm forPrimaryKey:messageId];
        if (row != nil && ! row.isInvalidated) {
            [rows addObject:row];
        }
    }
    return rows;
}

@end
