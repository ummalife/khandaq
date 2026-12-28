// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupFileHolderServe.h"
#import "OCTGroupFileHolderRequest.h"
#import "OCTLogging.h"

const int64_t kOCTGroupFileHolderDaySeconds = 24 * 3600;
const NSUInteger kOCTGroupFileHolderWholeServesADay = 2;

/// The most entries each memory keeps, the least used going first.
static const NSUInteger kOCTGroupFileHolderKeptMost = 1024;

static NSString *OCTGroupFileHolderHex(NSData *data)
{
    const uint8_t *bytes = data.bytes;
    NSMutableString *hex = [NSMutableString stringWithCapacity:2 * data.length];
    for (NSUInteger i = 0; i < data.length; i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

static NSString *OCTGroupFileHolderUpper(NSString *s)
{
    return [s uppercaseStringWithLocale:[NSLocale localeWithLocaleIdentifier:@"en_US_POSIX"]] ?: @"";
}

static NSString *OCTGroupFileHolderShortId(NSString *fileIdHex)
{
    return [fileIdHex substringToIndex:MIN((NSUInteger)8, fileIdHex.length)];
}

@implementation OCTGroupFileHolderCase
@end

@implementation OCTGroupFileHolderFile

- (instancetype)init
{
    self = [super init];
    if (self) {
        _fileIdHex = @"";
    }
    return self;
}

@end

/// A memory of at most kOCTGroupFileHolderKeptMost entries, the least used going first.
@interface OCTGroupFileHolderKept : NSObject
@property (nonatomic, strong) NSMutableDictionary<NSString *, id> *entries;
@property (nonatomic, strong) NSMutableArray<NSString *> *used;
@end

@implementation OCTGroupFileHolderKept

- (instancetype)init
{
    self = [super init];
    if (self) {
        _entries = [NSMutableDictionary dictionary];
        _used = [NSMutableArray array];
    }
    return self;
}

- (nullable id)objectForKey:(NSString *)key
{
    id object = self.entries[key];
    if (object) {
        [self.used removeObject:key];
        [self.used addObject:key];
    }
    return object;
}

- (void)setObject:(id)object forKey:(NSString *)key
{
    if (self.entries[key]) {
        [self.used removeObject:key];
    }
    self.entries[key] = object;
    [self.used addObject:key];
    while (self.used.count > kOCTGroupFileHolderKeptMost) {
        [self.entries removeObjectForKey:self.used.firstObject];
        [self.used removeObjectAtIndex:0];
    }
}

@end

@interface OCTGroupFileHolderServe ()

/// Whether the bytes of a file had the signed hash in this run: group|file|sha256.
@property (nonatomic, strong) OCTGroupFileHolderKept *checked;
/// The files whose bytes are read for a request now: group|file|sha256.
@property (nonatomic, strong) NSMutableSet<NSString *> *hashing;
/// When each file went whole to each member in the last day: group|file|member, the times in ms.
@property (nonatomic, strong) OCTGroupFileHolderKept *wholeSent;
/// The last serve of another member's file (group|file|member) and where it goes, while it goes.
@property (nonatomic, copy, nullable) NSString *servingKey;
@property (nonatomic, copy, nullable) NSString *servingFileIdHex;
@property (nonatomic, assign) uint32_t servingGroupNumber;
@property (nonatomic, assign) uint32_t servingPeerId;

@end

@implementation OCTGroupFileHolderServe

- (instancetype)init
{
    self = [super init];
    if (self) {
        _checked = [OCTGroupFileHolderKept new];
        _hashing = [NSMutableSet set];
        _wholeSent = [OCTGroupFileHolderKept new];
        _nowMsBlock = ^uint64_t {
            const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
            return now > 0 ? (uint64_t)(now * 1000.0) : 0;
        };
    }
    return self;
}

#pragma mark - The answer (ngc_histsync_vectors.holder_answer)

+ (OCTGroupFileHolderAnswer)answerOfCase:(OCTGroupFileHolderCase *)c
{
    if (! c.alone) {
        return OCTGroupFileHolderAnswerNothing;
    }
    // KHANDAQ (GRP-28, docs/NETWORK.md rule 74): in a group whose privacy reads as private and whose history for new
    // members it does not hold Visible, a file signed after the time this device first ran with that condition goes,
    // its own too, only to a member it first saw there before the file and does not hold banned.
    if (c.privateGroup && ! c.visible && c.ruleBeforeSeconds > 0
        && (! c.seen || c.seenBeforeSeconds <= 0 || c.banned)) {
        return OCTGroupFileHolderAnswerNothing;
    }
    if (c.own) {
        return OCTGroupFileHolderAnswerAuthor;
    }
    if (! c.signature || ! c.signedHashHere || c.ageSeconds >= kOCTGroupFileHolderDaySeconds) {
        return OCTGroupFileHolderAnswerNothing;
    }
    if (c.privateFile || c.deleted || c.restored || c.ends || ! c.takes) {
        return OCTGroupFileHolderAnswerNothing;
    }
    if (c.serving != OCTGroupFileHolderServingNothing) {
        return c.serving == OCTGroupFileHolderServingThis ? OCTGroupFileHolderAnswerJoins : OCTGroupFileHolderAnswerNothing;
    }
    if (c.asksWhole) {
        return c.wholeSent < kOCTGroupFileHolderWholeServesADay ? OCTGroupFileHolderAnswerWhole : OCTGroupFileHolderAnswerNothing;
    }
    return c.wholeSent > 0 ? OCTGroupFileHolderAnswerChunks : OCTGroupFileHolderAnswerNothing;
}

#pragma mark - A request

- (void)takeRequest:(NSData *)packet groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTGroupFileHolderDevice> device = self.device;
    NSData *fileId = [OCTGroupFileHolderRequest fileIdOfPacket:packet];
    NSString *memberKey = [device holderMemberKeyOfGroupNumber:groupNumber peerId:peerId];

    if (! device || ! fileId || memberKey.length == 0) {
        return;
    }

    OCTGroupFileHolderFile *file = [device holderFileOfGroupNumber:groupNumber
                                                         fileIdHex:OCTGroupFileHolderHex(fileId)
                                                             nowMs:self.nowMsBlock()];
    if (! file) {
        return;
    }

    NSIndexSet *asked = [OCTGroupFileHolderRequest readPacket:packet totalChunks:file.totalChunks];
    if (! asked) {
        OCTLogInfo(@"NGC group file %@: a request to a holder it cannot read, dropped",
                   OCTGroupFileHolderShortId(file.fileIdHex));
        return;
    }
    [self handleFile:file
         groupNumber:groupNumber
              peerId:peerId
           memberKey:memberKey
               asked:asked
             request:packet
        mayHashFirst:YES];
}

- (BOOL)answersOwnFile:(OCTGroupFileHolderFile *)file
           groupNumber:(uint32_t)groupNumber
             memberKey:(nullable NSString *)memberKey
{
    OCTGroupFileHolderCase *c = [OCTGroupFileHolderCase new];
    c.alone = YES;
    c.own = YES;
    [self setPrivateFactsOfCase:c sigTs:file.sigTs groupNumber:groupNumber memberKey:memberKey];
    return [OCTGroupFileHolderServe answerOfCase:c] == OCTGroupFileHolderAnswerAuthor;
}

- (BOOL)holdsFile:(OCTGroupFileHolderFile *)file groupNumber:(uint32_t)groupNumber nowMs:(uint64_t)nowMs
{
    if (! file || file.own) {
        return NO;
    }
    OCTGroupFileHolderCase *c = [self caseOfFile:file nowMs:nowMs];
    c.asksWhole = YES;
    NSNumber *checked = [self checkedFileIdHex:file.fileIdHex groupNumber:groupNumber sha256:file.fileSha256 ?: [NSData data]];
    c.signedHashHere = c.signature && ! [checked isEqual:@NO] && file.whole;
    return [OCTGroupFileHolderServe answerOfCase:c] == OCTGroupFileHolderAnswerWhole;
}

- (nullable NSNumber *)checkedFileIdHex:(NSString *)fileIdHex groupNumber:(uint32_t)groupNumber sha256:(NSData *)sha256
{
    NSString *key = [self checkedKeyOfGroupNumber:groupNumber fileIdHex:fileIdHex sha256:sha256];
    if (! key) {
        return nil;
    }
    @synchronized (self) {
        return [self.checked objectForKey:key];
    }
}

- (void)setChecked:(BOOL)good fileIdHex:(NSString *)fileIdHex groupNumber:(uint32_t)groupNumber sha256:(NSData *)sha256
{
    NSString *key = [self checkedKeyOfGroupNumber:groupNumber fileIdHex:fileIdHex sha256:sha256];
    if (! key) {
        return;
    }
    @synchronized (self) {
        [self.checked setObject:@(good) forKey:key];
    }
}

#pragma mark - Private

- (void)handleFile:(OCTGroupFileHolderFile *)file
       groupNumber:(uint32_t)groupNumber
            peerId:(uint32_t)peerId
         memberKey:(NSString *)memberKey
             asked:(NSIndexSet *)asked
           request:(NSData *)request
      mayHashFirst:(BOOL)mayHashFirst
{
    id<OCTGroupFileHolderDevice> device = self.device;
    const uint64_t nowMs = self.nowMsBlock();
    const BOOL whole = asked.count == 0;
    NSString *key = [NSString stringWithFormat:@"%u|%@|%@", groupNumber, OCTGroupFileHolderUpper(file.fileIdHex),
                     OCTGroupFileHolderUpper(memberKey)];
    OCTGroupFileHolderCase *c = [self caseOfFile:file nowMs:nowMs];
    c.asksWhole = whole;
    [self setPrivateFactsOfCase:c sigTs:file.sigTs groupNumber:groupNumber memberKey:memberKey];
    const BOOL here = c.signature && file.whole;
    NSNumber *checked = nil;
    OCTGroupFileHolderAnswer answer = OCTGroupFileHolderAnswerNothing;

    @synchronized (self) {
        NSString *checkedKey = [self checkedKeyOfGroupNumber:groupNumber fileIdHex:file.fileIdHex sha256:file.fileSha256];
        checked = (c.signature && checkedKey) ? [self.checked objectForKey:checkedKey] : nil;
        c.signedHashHere = here && checked.boolValue;
        if (self.servingKey && ! [device holderServesFileIdHex:self.servingFileIdHex
                                                   groupNumber:self.servingGroupNumber
                                                        peerId:self.servingPeerId]) {
            self.servingKey = nil;
            self.servingFileIdHex = nil;
        }
        c.serving = ! self.servingKey ? OCTGroupFileHolderServingNothing
                                      : ([key isEqualToString:self.servingKey] ? OCTGroupFileHolderServingThis
                                                                               : OCTGroupFileHolderServingOther);
        NSMutableArray<NSNumber *> *times = [self wholeTimesOfKey:key nowMs:nowMs];
        c.wholeSent = times.count;
        answer = [OCTGroupFileHolderServe answerOfCase:c];
        // Decided and handed over at once: one member's file at a time.
        if (answer == OCTGroupFileHolderAnswerWhole || answer == OCTGroupFileHolderAnswerChunks
            || (answer == OCTGroupFileHolderAnswerJoins && ! whole)) {
            if (answer == OCTGroupFileHolderAnswerWhole) {
                [times addObject:@(nowMs)];
            }
            self.servingKey = key;
            self.servingFileIdHex = file.fileIdHex;
            self.servingGroupNumber = groupNumber;
            self.servingPeerId = peerId;
            OCTLogInfo(@"NGC group file %@: serves it to peer %u%@%@", OCTGroupFileHolderShortId(file.fileIdHex), peerId,
                       whole ? @" whole" : [NSString stringWithFormat:@" chunks=%lu", (unsigned long)asked.count],
                       answer == OCTGroupFileHolderAnswerJoins ? @" (joins its serve)" : @"");
            [device holderServeFile:file groupNumber:groupNumber peerId:peerId chunks:whole ? nil : asked];
        }
    }

    if (answer == OCTGroupFileHolderAnswerAuthor) {
        NSMutableData *asRequest = [request mutableCopy];
        uint8_t *bytes = asRequest.mutableBytes;
        bytes[6] = 0x01;
        bytes[7] = 0x14;
        [device holderAnswerAsAuthorWithGroupNumber:groupNumber peerId:peerId request:asRequest];
    }
    else if (answer == OCTGroupFileHolderAnswerNothing && mayHashFirst && here && ! checked) {
        c.signedHashHere = YES;
        if ([OCTGroupFileHolderServe answerOfCase:c] != OCTGroupFileHolderAnswerNothing) {
            [self hashFile:file groupNumber:groupNumber peerId:peerId memberKey:memberKey asked:asked request:request];
        }
    }
}

/// Bytes this run did not read are read first, once at a time, and the request is answered after.
- (void)hashFile:(OCTGroupFileHolderFile *)file
     groupNumber:(uint32_t)groupNumber
          peerId:(uint32_t)peerId
       memberKey:(NSString *)memberKey
           asked:(NSIndexSet *)asked
         request:(NSData *)request
{
    id<OCTGroupFileHolderDevice> device = self.device;
    NSString *hashKey = [self checkedKeyOfGroupNumber:groupNumber fileIdHex:file.fileIdHex sha256:file.fileSha256];

    @synchronized (self) {
        if (! hashKey || [self.hashing containsObject:hashKey]) {
            return;
        }
        [self.hashing addObject:hashKey];
    }

    __weak typeof(self) weakSelf = self;
    const BOOL started = [device holderHashFile:file then:^(BOOL good) {
        __strong typeof(weakSelf) self = weakSelf;
        if (! self) {
            return;
        }
        @synchronized (self) {
            [self.hashing removeObject:hashKey];
            [self.checked setObject:@(good) forKey:hashKey];
        }
        if (! good) {
            OCTLogInfo(@"NGC group file %@: the bytes here do not have the signed hash, not served",
                       OCTGroupFileHolderShortId(file.fileIdHex));
            return;
        }
        id<OCTGroupFileHolderDevice> now = self.device;
        // The member may have gone while the file was read, and its row may have changed.
        NSString *memberNow = [now holderMemberKeyOfGroupNumber:groupNumber peerId:peerId];
        if (! memberNow || [memberNow caseInsensitiveCompare:memberKey] != NSOrderedSame) {
            return;
        }
        OCTGroupFileHolderFile *again = [now holderFileOfGroupNumber:groupNumber
                                                           fileIdHex:file.fileIdHex
                                                               nowMs:self.nowMsBlock()];
        if (again) {
            [self handleFile:again
                 groupNumber:groupNumber
                      peerId:peerId
                   memberKey:memberKey
                       asked:asked
                     request:request
                mayHashFirst:NO];
        }
    }];

    if (! started) {
        @synchronized (self) {
            [self.hashing removeObject:hashKey];
        }
    }
}

/**
 * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): what rule 7 weighs in a group whose privacy reads as private and whose
 * history for new members this device does not hold Visible, for the member of `memberKey` and a file signed at
 * `sigTs`: the first sight of that member there, a ban of it, and the time this device first ran with that condition,
 * which is read, and written at the first such case, there alone. Main thread.
 */
- (void)setPrivateFactsOfCase:(OCTGroupFileHolderCase *)c
                        sigTs:(int64_t)sigTs
                  groupNumber:(uint32_t)groupNumber
                    memberKey:(nullable NSString *)memberKey
{
    id<OCTGroupFileHolderDevice> device = self.device;

    c.privateGroup = [device holderPrivateGroupOfGroupNumber:groupNumber];
    c.visible = c.privateGroup && [device holderVisibleOfGroupNumber:groupNumber];
    if (! c.privateGroup || c.visible) {
        return;
    }
    c.ruleBeforeSeconds = sigTs - [device holderPrivateRuleSince];
    const NSTimeInterval firstSight = memberKey.length > 0
        ? [device holderFirstSightOfGroupNumber:groupNumber memberKey:memberKey] : 0;
    c.seen = firstSight > 0;
    c.seenBeforeSeconds = c.seen ? sigTs - (int64_t)floor(firstSight) : 0;
    c.banned = memberKey.length > 0 && [device holderBannedOfGroupNumber:groupNumber memberKey:memberKey];
}

/// What a 02 54 does not change: the file's own facts (rule 7).
- (OCTGroupFileHolderCase *)caseOfFile:(OCTGroupFileHolderFile *)file nowMs:(uint64_t)nowMs
{
    OCTGroupFileHolderCase *c = [OCTGroupFileHolderCase new];
    c.alone = YES;
    c.own = file.own;
    if (c.own) {
        return c;
    }
    c.signature = file.signature && file.fileSha256.length == 32 && file.signedName.length > 0 && file.tail != nil;
    c.ageSeconds = (int64_t)(nowMs / 1000) - file.sigTs;
    c.privateFile = file.privateFile;
    c.deleted = file.deleted;
    c.restored = file.restored;
    c.ends = file.ends;
    c.takes = file.takes;
    return c;
}

/// The times of the last day the file went whole to the member, older ones dropped. Under the lock.
- (NSMutableArray<NSNumber *> *)wholeTimesOfKey:(NSString *)key nowMs:(uint64_t)nowMs
{
    NSMutableArray<NSNumber *> *times = [self.wholeSent objectForKey:key];
    if (! times) {
        times = [NSMutableArray array];
        [self.wholeSent setObject:times forKey:key];
    }
    const uint64_t dayMs = (uint64_t)kOCTGroupFileHolderDaySeconds * 1000ull;
    NSIndexSet *old = [times indexesOfObjectsPassingTest:^BOOL (NSNumber *at, NSUInteger idx, BOOL *stop) {
        return nowMs >= at.unsignedLongLongValue && nowMs - at.unsignedLongLongValue >= dayMs;
    }];
    [times removeObjectsAtIndexes:old];
    return times;
}

- (nullable NSString *)checkedKeyOfGroupNumber:(uint32_t)groupNumber
                                     fileIdHex:(NSString *)fileIdHex
                                        sha256:(nullable NSData *)sha256
{
    if (fileIdHex.length == 0 || sha256.length == 0) {
        return nil;
    }
    return [NSString stringWithFormat:@"%u|%@|%@", groupNumber, OCTGroupFileHolderUpper(fileIdHex),
            OCTGroupFileHolderHex(sha256)];
}

@end
