// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcHistoryCatchUp.h"

const uint64_t kOCTNgcHistoryCatchUpTakenSeconds = 200 * 60;
const uint64_t kOCTNgcHistoryCatchUpProvedTakenSeconds = 24 * 60 * 60 + 5 * 60;
const uint64_t kOCTNgcHistoryCatchUpAheadSeconds = 5 * 60;
const int64_t kOCTNgcHistoryCatchUpNoRequest = -2;
const int64_t kOCTNgcHistoryCatchUpPlain = -1;
const NSTimeInterval kOCTNgcHistoryCatchUpLongPartGap = 30 * 60;
const NSUInteger kOCTNgcHistoryCatchUpTrackedMembers = 2000;
const NSUInteger kOCTNgcHistoryCatchUpLongRows = 500;
const NSUInteger kOCTNgcHistoryCatchUpLongBytes = 512 * 1024;
const NSUInteger kOCTNgcHistoryCatchUpLongPartRead = 4 * 500;
const NSTimeInterval kOCTNgcHistoryCatchUpGap = 30 * 60;
const NSTimeInterval kOCTNgcHistoryCatchUpStartDelay = 10;
const NSTimeInterval kOCTNgcHistoryCatchUpAskWait = 60;
const NSTimeInterval kOCTNgcHistoryCatchUpPrivateAbsence = 60;
const NSTimeInterval kOCTNgcHistoryCatchUpPrivateTakeWait = 60;

/// The request (01 01): magic(6) | 01 | 01, and since(8, big-endian) after them in its long form.
static const uint8_t kOCTNgcHistoryCatchUpMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const NSUInteger kOCTNgcHistoryCatchUpPlainLength = 8;
static const NSUInteger kOCTNgcHistoryCatchUpLongLength = 16;
/// How far back a long request asks, and the minutes a serve sends of its own (rules 35 and 36).
static const uint64_t kOCTNgcHistoryCatchUpDaySeconds = 24 * 60 * 60;
static const NSTimeInterval kOCTNgcHistoryCatchUpRecentSeconds = 130 * 60;
/// A history text (01 02): magic(6) | 01 | 02 | id(4) | the author's key(32) | ...
static const NSUInteger kOCTNgcHistoryCatchUpTextAuthorAt = 12;
static const NSUInteger kOCTNgcHistoryCatchUpTextAuthorLength = 32;
/// How long before its newest row a client asks from, the members it asks at a time, and the most pairs (rule 35).
static const uint64_t kOCTNgcHistoryCatchUpSinceBeforeNewest = 5 * 60;
static const NSUInteger kOCTNgcHistoryCatchUpAskedAtOnce = 2;
static const NSUInteger kOCTNgcHistoryCatchUpAskedPairs = 3;

@implementation OCTNgcHistoryCatchUp

+ (OCTNgcHistoryCatchUpAge)ageOfRowAt:(uint64_t)timestamp now:(uint64_t)now
{
    // Unsigned on both sides: a time of 8 bytes with its top bit set is far ahead, not before 1970.
    if (timestamp > now) {
        return timestamp - now <= kOCTNgcHistoryCatchUpAheadSeconds ? OCTNgcHistoryCatchUpAgeTaken
                                                                     : OCTNgcHistoryCatchUpAgeDropped;
    }

    const uint64_t age = now - timestamp;

    if (age <= kOCTNgcHistoryCatchUpTakenSeconds) {
        return OCTNgcHistoryCatchUpAgeTaken;
    }

    return age <= kOCTNgcHistoryCatchUpProvedTakenSeconds ? OCTNgcHistoryCatchUpAgeProved
                                                          : OCTNgcHistoryCatchUpAgeDropped;
}

+ (int64_t)sinceOfRequest:(NSData *)data now:(uint64_t)now
{
    const uint8_t *bytes = data.bytes;

    if (data.length < kOCTNgcHistoryCatchUpPlainLength
        || memcmp(bytes, kOCTNgcHistoryCatchUpMagic, sizeof(kOCTNgcHistoryCatchUpMagic)) != 0
        || bytes[6] != 0x01 || bytes[7] != 0x01) {
        return kOCTNgcHistoryCatchUpNoRequest;
    }

    if (data.length != kOCTNgcHistoryCatchUpLongLength) {
        return kOCTNgcHistoryCatchUpPlain;
    }

    uint64_t since = 0;

    for (NSUInteger i = kOCTNgcHistoryCatchUpPlainLength; i < kOCTNgcHistoryCatchUpLongLength; i++) {
        since = (since << 8) | bytes[i];
    }

    if (since > now) {
        return kOCTNgcHistoryCatchUpPlain;
    }

    const uint64_t dayBack = now > kOCTNgcHistoryCatchUpDaySeconds ? now - kOCTNgcHistoryCatchUpDaySeconds : 0;
    return (int64_t)MAX(since, dayBack);
}

+ (BOOL)isDueAfter:(NSNumber *)last gap:(NSTimeInterval)gap now:(NSTimeInterval)now
{
    if (last == nil) {
        return YES;
    }

    const NSTimeInterval since = now - last.doubleValue;
    return since < 0 || since >= gap;
}

+ (BOOL)claimLongPartOfMember:(NSString *)member
                          now:(NSTimeInterval)now
                    longParts:(NSMutableDictionary<NSString *, NSNumber *> *)longParts
{
    if (member.length == 0 || longParts == nil
        || ! [self isDueAfter:longParts[member] gap:kOCTNgcHistoryCatchUpLongPartGap now:now]) {
        return NO;
    }

    if (longParts.count >= kOCTNgcHistoryCatchUpTrackedMembers && longParts[member] == nil) {
        NSSet<NSString *> *over = [longParts keysOfEntriesPassingTest:^BOOL (NSString *key, NSNumber *last,
                                                                              BOOL *stop) {
            return [self isDueAfter:last gap:kOCTNgcHistoryCatchUpLongPartGap now:now];
        }];
        [longParts removeObjectsForKeys:over.allObjects];

        if (longParts.count >= kOCTNgcHistoryCatchUpTrackedMembers) {
            return NO;
        }
    }

    longParts[member] = @(now);
    return YES;
}

+ (NSString *)authorOfHistoryText:(NSData *)packet
{
    if (packet.length < kOCTNgcHistoryCatchUpTextAuthorAt + kOCTNgcHistoryCatchUpTextAuthorLength) {
        return nil;
    }

    const uint8_t *bytes = packet.bytes;

    if (memcmp(bytes, kOCTNgcHistoryCatchUpMagic, sizeof(kOCTNgcHistoryCatchUpMagic)) != 0
        || bytes[6] != 0x01 || bytes[7] != 0x02) {
        return nil;
    }

    NSMutableString *hex = [NSMutableString stringWithCapacity:2 * kOCTNgcHistoryCatchUpTextAuthorLength];

    for (NSUInteger i = 0; i < kOCTNgcHistoryCatchUpTextAuthorLength; i++) {
        [hex appendFormat:@"%02X", bytes[kOCTNgcHistoryCatchUpTextAuthorAt + i]];
    }

    return hex;
}

+ (NSData *)longRequestWithSince:(uint64_t)since
{
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTNgcHistoryCatchUpLongLength];
    const uint8_t request[] = {0x01, 0x01};
    [packet appendBytes:kOCTNgcHistoryCatchUpMagic length:sizeof(kOCTNgcHistoryCatchUpMagic)];
    [packet appendBytes:request length:sizeof(request)];

    for (NSInteger shift = 56; shift >= 0; shift -= 8) {
        const uint8_t byte = (uint8_t)(since >> shift);
        [packet appendBytes:&byte length:1];
    }

    return packet;
}

+ (int64_t)sinceOfNewestRowAt:(NSTimeInterval)newest now:(NSTimeInterval)now
{
    if (newest <= 0 || now - newest <= kOCTNgcHistoryCatchUpRecentSeconds) {
        return kOCTNgcHistoryCatchUpPlain;
    }

    // In whole seconds, as the request carries them.
    const int64_t fromNewest = (int64_t)floor(newest) - (int64_t)kOCTNgcHistoryCatchUpSinceBeforeNewest;
    const int64_t dayBack = (int64_t)floor(now) - (int64_t)kOCTNgcHistoryCatchUpDaySeconds;
    return MAX(MAX(fromNewest, dayBack), 0);
}

+ (BOOL)mayStartCatchUpFrom:(int64_t)since
                  lastStart:(NSNumber *)lastStart
                        now:(NSTimeInterval)now
                  sincesRun:(NSSet<NSNumber *> *)sincesRun
{
    return ! [sincesRun containsObject:@(since)] && [self isDueAfter:lastStart gap:kOCTNgcHistoryCatchUpGap now:now];
}

+ (BOOL)rowAnswersCatchUpAt:(uint64_t)timestamp now:(uint64_t)now
{
    return timestamp < now && now - timestamp > (uint64_t)kOCTNgcHistoryCatchUpRecentSeconds;
}

+ (int64_t)privateSinceOfNewestRowAt:(NSTimeInterval)newest readAt:(NSTimeInterval)readAt
{
    if (newest <= 0 || readAt - newest <= kOCTNgcHistoryCatchUpPrivateAbsence) {
        return kOCTNgcHistoryCatchUpPlain;
    }

    // In whole seconds, as the request carries them.
    const int64_t fromNewest = (int64_t)floor(newest) - (int64_t)kOCTNgcHistoryCatchUpSinceBeforeNewest;
    const int64_t dayBack = (int64_t)floor(readAt) - (int64_t)kOCTNgcHistoryCatchUpDaySeconds;
    return MAX(MAX(fromNewest, dayBack), 0);
}

+ (BOOL)mayStartPrivateCatchUpAfter:(NSNumber *)lastStart now:(NSTimeInterval)now
{
    return [self isDueAfter:lastStart gap:kOCTNgcHistoryCatchUpGap now:now];
}

+ (BOOL)privateTakesRowAt:(uint64_t)timestamp since:(uint64_t)since waited:(NSTimeInterval)waited now:(uint64_t)now
{
    // Unsigned on both sides, as ageOfRowAt:now: reads a time: one with its top bit set is far ahead.
    return waited >= 0 && waited <= kOCTNgcHistoryCatchUpPrivateTakeWait && timestamp >= since
        && (timestamp <= now || timestamp - now <= kOCTNgcHistoryCatchUpAheadSeconds);
}

@end

/**
 * One catch-up of a group (rule 35): the members it asked with the long request, two at a time, and its end. The client
 * asks the pair -nextPairOf:knows: gives, looks 60 s on (-look) and asks the next one while it goes on; a row from a
 * member it asked ends it (-answerFrom:).
 */
@interface OCTNgcHistoryCatchUpAsking : NSObject

/// The since of its long request, in Unix seconds.
@property (nonatomic, assign, readonly) uint64_t since;
/// KHANDAQ (docs/NETWORK.md rule 74): whether it is of a private group: a row taken from a member it asked answers it,
/// whatever its age (privateRowCameInGroupNumber:from:), and no row of rowCameInGroupNumber:from:at: does.
@property (nonatomic, assign, readonly) BOOL privateGroup;
@property (nonatomic, assign) OCTNgcHistoryCatchUpEnd end;
@property (nonatomic, assign) NSUInteger pairs;
/// The members it asked, upper case.
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *asked;

- (instancetype)initWithSince:(uint64_t)since privateGroup:(BOOL)privateGroup;
- (NSArray<NSString *> *)nextPairOf:(NSArray<NSString *> *)online knows:(BOOL (^)(NSString *member))knows;
- (OCTNgcHistoryCatchUpEnd)look;
- (BOOL)answerFrom:(nullable NSString *)member;

@end

@implementation OCTNgcHistoryCatchUpAsking

- (instancetype)initWithSince:(uint64_t)since privateGroup:(BOOL)privateGroup
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _since = since;
    _privateGroup = privateGroup;
    _end = OCTNgcHistoryCatchUpEndAsking;
    _asked = [NSMutableSet set];
    return self;
}

/// The next pair: of the members `online` in the order listed, the first two whose history-signing key this device
/// `knows` and that it did not ask yet, upper case. None ends it.
- (NSArray<NSString *> *)nextPairOf:(NSArray<NSString *> *)online knows:(BOOL (^)(NSString *member))knows
{
    NSMutableArray<NSString *> *pair = [NSMutableArray array];

    if (self.end != OCTNgcHistoryCatchUpEndAsking) {
        return pair;
    }

    for (NSString *member in online) {
        NSString *key = member.uppercaseString;

        if (key.length > 0 && ! [self.asked containsObject:key] && ! [pair containsObject:key] && knows(member)) {
            [pair addObject:key];

            if (pair.count == kOCTNgcHistoryCatchUpAskedAtOnce) {
                break;
            }
        }
    }

    if (pair.count == 0) {
        self.end = OCTNgcHistoryCatchUpEndNoOneLeft;
        return pair;
    }

    [self.asked addObjectsFromArray:pair];
    self.pairs++;
    return pair;
}

/// 60 s after a pair was asked: its end, or OCTNgcHistoryCatchUpEndAsking when the next pair is to be asked.
- (OCTNgcHistoryCatchUpEnd)look
{
    if (self.end == OCTNgcHistoryCatchUpEndAsking && self.pairs >= kOCTNgcHistoryCatchUpAskedPairs) {
        self.end = OCTNgcHistoryCatchUpEndThreePairs;
    }

    return self.end;
}

/// A row older than 130 minutes its author's signature proves came from `member`, or in a private group a row taken
/// from it: whether it ended it.
- (BOOL)answerFrom:(NSString *)member
{
    if (self.end != OCTNgcHistoryCatchUpEndAsking || member.length == 0
        || ! [self.asked containsObject:member.uppercaseString]) {
        return NO;
    }

    self.end = OCTNgcHistoryCatchUpEndAnswered;
    return YES;
}

@end

/**
 * KHANDAQ (docs/NETWORK.md rule 74): a member a catch-up of a private group asked, from its since, and when the request
 * to it went or the last row from it was taken (Unix seconds).
 */
@interface OCTNgcHistoryCatchUpWindow : NSObject

@property (nonatomic, assign, readonly) uint64_t since;
@property (nonatomic, assign) NSTimeInterval lastAt;

- (instancetype)initWithSince:(uint64_t)since lastAt:(NSTimeInterval)lastAt;

@end

@implementation OCTNgcHistoryCatchUpWindow

- (instancetype)initWithSince:(uint64_t)since lastAt:(NSTimeInterval)lastAt
{
    self = [super init];

    if (self) {
        _since = since;
        _lastAt = lastAt;
    }

    return self;
}

@end

/// A group's catch-ups this run.
@interface OCTNgcHistoryCatchUpGroup : NSObject

/// The sinces it started one for.
@property (nonatomic, strong, readonly) NSMutableSet<NSNumber *> *sinces;
/// When it started the last one (Unix seconds), nil for none.
@property (nonatomic, strong, nullable) NSNumber *lastStart;
/// The newest row as a look that found nobody to ask read it (Unix seconds), 0 for none: the next looks start from it.
@property (nonatomic, assign) NSTimeInterval keptNewest;
/// The one going on, nil for none.
@property (nonatomic, strong, nullable) OCTNgcHistoryCatchUpAsking *asking;

@end

@implementation OCTNgcHistoryCatchUpGroup

- (instancetype)init
{
    self = [super init];

    if (self) {
        _sinces = [NSMutableSet set];
    }

    return self;
}

@end

@interface OCTNgcHistoryCatchUpClient ()

@property (nonatomic, weak, readonly) id<OCTNgcHistoryCatchUpDevice> device;
@property (nonatomic, strong, readonly) NSMutableDictionary<NSNumber *, OCTNgcHistoryCatchUpGroup *> *groups;
/// The groups a look to start is due in: one for all the requests meanwhile.
@property (nonatomic, strong, readonly) NSMutableSet<NSNumber *> *due;
/// KHANDAQ (docs/NETWORK.md rule 74): the members asked in private groups, by group and key (windowKeyOfGroupNumber:).
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTNgcHistoryCatchUpWindow *> *windows;

@end

@implementation OCTNgcHistoryCatchUpClient

- (instancetype)initWithDevice:(id<OCTNgcHistoryCatchUpDevice>)device
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _device = device;
    _groups = [NSMutableDictionary dictionary];
    _due = [NSMutableSet set];
    _windows = [NSMutableDictionary dictionary];
    return self;
}

- (void)requestedInGroupNumber:(uint32_t)groupNumber
{
    id<OCTNgcHistoryCatchUpDevice> device = self.device;

    if (! device || [self.due containsObject:@(groupNumber)]) {
        return;
    }

    [self.due addObject:@(groupNumber)];
    // GRP-32: read now, before a member can answer; the rows the serves of the 130 minutes bring are newer. Rule 74:
    // the moment of the read, by which a private group's row is old.
    const NSTimeInterval newestRow = [device catchUpNewestRowOfGroupNumber:groupNumber];
    const NSTimeInterval readAt = [device catchUpNow];
    __weak typeof(self) weakSelf = self;
    [device catchUpSchedule:^{
        [weakSelf.due removeObject:@(groupNumber)];
        [weakSelf startInGroupNumber:groupNumber newestRow:newestRow readAt:readAt];
    } after:kOCTNgcHistoryCatchUpStartDelay];
}

- (void)rowCameInGroupNumber:(uint32_t)groupNumber from:(NSString *)member at:(uint64_t)timestamp
{
    id<OCTNgcHistoryCatchUpDevice> device = self.device;
    OCTNgcHistoryCatchUpAsking *asking = self.groups[@(groupNumber)].asking;

    if (! device || ! asking || asking.privateGroup
        || ! [OCTNgcHistoryCatchUp rowAnswersCatchUpAt:timestamp now:(uint64_t)MAX(0.0, [device catchUpNow])]) {
        return;
    }

    if ([asking answerFrom:member]) {
        [self endedInGroupNumber:groupNumber asking:asking];
    }
}

- (BOOL)takesPrivateRowInGroupNumber:(uint32_t)groupNumber from:(NSString *)member at:(uint64_t)timestamp
{
    id<OCTNgcHistoryCatchUpDevice> device = self.device;
    OCTNgcHistoryCatchUpWindow *window = member.length > 0
        ? self.windows[[self windowKeyOfGroupNumber:groupNumber member:member]] : nil;

    if (! device || ! window) {
        return NO;
    }

    const NSTimeInterval now = [device catchUpNow];
    return [OCTNgcHistoryCatchUp privateTakesRowAt:timestamp
                                             since:window.since
                                            waited:now - window.lastAt
                                               now:(uint64_t)MAX(0.0, now)];
}

- (void)privateRowCameInGroupNumber:(uint32_t)groupNumber from:(NSString *)member
{
    id<OCTNgcHistoryCatchUpDevice> device = self.device;

    if (! device || member.length == 0) {
        return;
    }

    self.windows[[self windowKeyOfGroupNumber:groupNumber member:member]].lastAt = [device catchUpNow];
    OCTNgcHistoryCatchUpAsking *asking = self.groups[@(groupNumber)].asking;

    if (asking.privateGroup && [asking answerFrom:member]) {
        [self endedInGroupNumber:groupNumber asking:asking];
    }
}

/// The key of a member asked in a group, in windows.
- (NSString *)windowKeyOfGroupNumber:(uint32_t)groupNumber member:(NSString *)member
{
    return [NSString stringWithFormat:@"%u|%@", groupNumber, member.uppercaseString];
}

/// The look 10 s after the first request of a group; `newestRow` is its newest row as that request went, read at
/// `readAt`.
- (void)startInGroupNumber:(uint32_t)groupNumber newestRow:(NSTimeInterval)newestRow readAt:(NSTimeInterval)readAt
{
    id<OCTNgcHistoryCatchUpDevice> device = self.device;
    OCTNgcHistoryCatchUpGroup *group = self.groups[@(groupNumber)];

    if (! device || group.asking != nil) {
        return;
    }

    // KHANDAQ (docs/NETWORK.md rule 74): a private group, from its newest row as it was read.
    const BOOL publicGroup = [device catchUpIsPublicGroupNumber:groupNumber];
    const BOOL privateGroup = ! publicGroup && [device catchUpIsPrivateGroupNumber:groupNumber];

    if (! publicGroup && ! privateGroup) {
        return;
    }

    const NSTimeInterval now = [device catchUpNow];
    // A look that found nobody to ask kept the row it read: the rows that came after it are newer than the absence.
    const NSTimeInterval kept = group.keptNewest;
    const NSTimeInterval from = (kept > 0 && newestRow > 0) ? MIN(newestRow, kept) : newestRow;
    const int64_t since = privateGroup ? [OCTNgcHistoryCatchUp privateSinceOfNewestRowAt:from readAt:readAt]
                                       : [OCTNgcHistoryCatchUp sinceOfNewestRowAt:from now:now];

    if (since == kOCTNgcHistoryCatchUpPlain
        || ! (privateGroup ? [OCTNgcHistoryCatchUp mayStartPrivateCatchUpAfter:group.lastStart now:now]
                           : [OCTNgcHistoryCatchUp mayStartCatchUpFrom:since lastStart:group.lastStart now:now
                                                             sincesRun:group.sinces ?: [NSSet set]])) {
        return;
    }

    if (! group) {
        group = [OCTNgcHistoryCatchUpGroup new];
        self.groups[@(groupNumber)] = group;
    }

    if (privateGroup) {
        // The windows of the catch-ups before it, 30 minutes back at least, are long closed.
        NSString *prefix = [NSString stringWithFormat:@"%u|", groupNumber];
        NSSet<NSString *> *closed = [self.windows keysOfEntriesPassingTest:^BOOL (NSString *key,
                                                                                  OCTNgcHistoryCatchUpWindow *window,
                                                                                  BOOL *stop) {
            return [key hasPrefix:prefix];
        }];
        [self.windows removeObjectsForKeys:closed.allObjects];
    }

    // Going on before the first pair is asked: its answer may come at once.
    OCTNgcHistoryCatchUpAsking *asking = [[OCTNgcHistoryCatchUpAsking alloc] initWithSince:(uint64_t)since
                                                                              privateGroup:privateGroup];
    group.asking = asking;

    if (! [self askNextInGroupNumber:groupNumber asking:asking device:device]) {
        group.asking = nil;
        group.keptNewest = from;
        [device catchUpOfGroupNumber:groupNumber endedWith:asking.end pairs:asking.pairs];
        return;
    }

    group.keptNewest = 0;
    group.lastStart = @(now);
    [group.sinces addObject:@(since)];
}

/// Asks the next pair of a catch-up and looks 60 s on; NO when nobody was left to ask.
- (BOOL)askNextInGroupNumber:(uint32_t)groupNumber
                      asking:(OCTNgcHistoryCatchUpAsking *)asking
                      device:(id<OCTNgcHistoryCatchUpDevice>)device
{
    NSArray<NSString *> *pair = [asking nextPairOf:[device catchUpOnlineMembersOfGroupNumber:groupNumber] ?: @[]
                                             knows:^BOOL (NSString *member) {
        return [device catchUpKnowsMember:member inGroupNumber:groupNumber];
    }];

    if (pair.count == 0) {
        return NO;
    }

    for (NSString *member in pair) {
        if (asking.privateGroup) {
            // KHANDAQ (docs/NETWORK.md rule 74): open before the request goes, as its rows may come at once.
            self.windows[[self windowKeyOfGroupNumber:groupNumber member:member]] =
                [[OCTNgcHistoryCatchUpWindow alloc] initWithSince:asking.since lastAt:[device catchUpNow]];
        }

        [device catchUpAskMember:member inGroupNumber:groupNumber since:asking.since];
    }

    __weak typeof(self) weakSelf = self;
    [device catchUpSchedule:^{
        [weakSelf lookInGroupNumber:groupNumber asking:asking];
    } after:kOCTNgcHistoryCatchUpAskWait];
    return YES;
}

- (void)lookInGroupNumber:(uint32_t)groupNumber asking:(OCTNgcHistoryCatchUpAsking *)asking
{
    id<OCTNgcHistoryCatchUpDevice> device = self.device;

    if (! device || self.groups[@(groupNumber)].asking != asking) {
        return;
    }

    if ([asking look] == OCTNgcHistoryCatchUpEndAsking
        && [self askNextInGroupNumber:groupNumber asking:asking device:device]) {
        return;
    }

    [self endedInGroupNumber:groupNumber asking:asking];
}

/// The catch-up `asking` ended: the group has none going on, once.
- (void)endedInGroupNumber:(uint32_t)groupNumber asking:(OCTNgcHistoryCatchUpAsking *)asking
{
    OCTNgcHistoryCatchUpGroup *group = self.groups[@(groupNumber)];

    if (group.asking != asking) {
        return;
    }

    group.asking = nil;
    [self.device catchUpOfGroupNumber:groupNumber endedWith:asking.end pairs:asking.pairs];
}

@end

@interface OCTNgcHistoryLongPart ()

@property (nonatomic, assign, readwrite) BOOL full;
@property (nonatomic, assign, readwrite) NSUInteger texts;
@property (nonatomic, assign, readwrite) NSUInteger bytes;
@property (nonatomic, assign, readwrite) NSUInteger files;

@end

@implementation OCTNgcHistoryLongPart

- (instancetype)initWithAskerPubHex:(NSString *)askerPubHex
                              since:(uint64_t)since
                                now:(NSTimeInterval)now
                          firstSeen:(NSTimeInterval)firstSeen
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _askerPubHex = [askerPubHex copy];
    _now = now;
    _after = MAX((NSTimeInterval)since, firstSeen);
    _until = now - kOCTNgcHistoryCatchUpRecentSeconds;
    _readsRows = askerPubHex.length > 0 && firstSeen > 0 && _after < _until;
    _holdsFiles = YES;
    return self;
}

- (instancetype)initPrivateWithAskerPubHex:(NSString *)askerPubHex
                                     since:(uint64_t)since
                                       now:(NSTimeInterval)now
                                 firstSeen:(NSTimeInterval)firstSeen
{
    self = [self initWithAskerPubHex:askerPubHex since:since now:now firstSeen:firstSeen];

    if (! self) {
        return nil;
    }

    // KHANDAQ (docs/NETWORK.md rule 74): up to now. KHANDAQ (GRP-28): its files too, each as its signed record alone.
    _until = now;
    _readsRows = askerPubHex.length > 0 && firstSeen > 0 && _after < _until;
    return self;
}

- (BOOL)takesTextAt:(NSTimeInterval)timestamp
       authorPubHex:(NSString *)authorPubHex
             served:(BOOL)served
             edited:(BOOL)edited
         signedCopy:(BOOL)signedCopy
              bytes:(NSUInteger)bytes
{
    if (! self.readsRows || self.full || timestamp <= self.after || timestamp > self.until) {
        return NO;
    }

    if (! served || edited || ! signedCopy || authorPubHex.length == 0
        || [authorPubHex caseInsensitiveCompare:self.askerPubHex] == NSOrderedSame) {
        return NO;
    }

    if (self.texts >= kOCTNgcHistoryCatchUpLongRows || bytes > kOCTNgcHistoryCatchUpLongBytes - self.bytes) {
        self.full = YES;
        return NO;
    }

    self.texts++;
    self.bytes += bytes;
    return YES;
}

- (BOOL)takesFileAt:(NSTimeInterval)timestamp
       authorPubHex:(NSString *)authorPubHex
             served:(BOOL)served
             edited:(BOOL)edited
{
    if (! self.readsRows || ! self.holdsFiles || timestamp <= self.after || timestamp > self.until) {
        return NO;
    }

    if (! served || edited || authorPubHex.length == 0
        || [authorPubHex caseInsensitiveCompare:self.askerPubHex] == NSOrderedSame) {
        return NO;
    }

    self.files++;
    return YES;
}

@end
