// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupFileSources.h"

const NSUInteger kOCTGroupFileSourcesHoldersKept = 8;
const uint64_t kOCTGroupFileSourcesHoldersKeptMs = 24ull * 3600ull * 1000ull;

/// The most files kept, the least used going first.
static const NSUInteger kOCTGroupFileSourcesFilesKept = 1024;

uint64_t OCTGroupFileSourcesNowMs(void)
{
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    return now > 0 ? (uint64_t)(now * 1000.0) : 0;
}

/// What this device knows in this run of where the bytes of one file come from.
@interface OCTGroupFileSourcesFile : NSObject

@property (nonatomic, copy) NSString *author;
/// The member whose record made the row or named it, when that record said it holds the file.
@property (nonatomic, copy, nullable) NSString *relayer;
/// The other members whose records said they hold it, in the order they came.
@property (nonatomic, strong) NSMutableArray<NSString *> *holders;
/// When the first of them said so, or -1.
@property (nonatomic, assign) int64_t firstMs;
/// The members that sent bytes of the file with another hash.
@property (nonatomic, strong) NSMutableSet<NSString *> *wrong;
/// The members silent for a minute since the file was last asked from its first source.
@property (nonatomic, strong) NSMutableSet<NSString *> *silent;
/// The member asked now, or nil.
@property (nonatomic, copy, nullable) NSString *asked;
/// Whether no source was left the last time one was looked for.
@property (nonatomic, assign) BOOL stopped;
/// The member all the bytes here came from; nil for none here, or bytes from before this run.
@property (nonatomic, copy, nullable) NSString *bytesFrom;
/// Whether the group's moderation keeps the file out (docs/GROUP-MODERATION.md rule 36): it has no source then.
@property (nonatomic, assign) BOOL keptOut;

@end

@implementation OCTGroupFileSourcesFile

- (instancetype)initWithAuthor:(NSString *)author
{
    self = [super init];
    if (self) {
        _author = [author copy];
        _holders = [NSMutableArray array];
        _firstMs = -1;
        _wrong = [NSMutableSet set];
        _silent = [NSMutableSet set];
    }
    return self;
}

@end

static NSString *OCTGroupFileSourcesUpper(NSString *s)
{
    return [s uppercaseStringWithLocale:[NSLocale localeWithLocaleIdentifier:@"en_US_POSIX"]];
}

static BOOL OCTGroupFileSourcesHas(id<NSFastEnumeration> members, NSString *member)
{
    for (NSString *m in members) {
        if ([m caseInsensitiveCompare:member] == NSOrderedSame) {
            return YES;
        }
    }
    return NO;
}

@interface OCTGroupFileSources ()

/// The files by key, and their keys, the least used first.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupFileSourcesFile *> *files;
@property (nonatomic, strong) NSMutableArray<NSString *> *used;

@end

@implementation OCTGroupFileSources

- (instancetype)init
{
    self = [super init];
    if (self) {
        _files = [NSMutableDictionary dictionary];
        _used = [NSMutableArray array];
    }
    return self;
}

#pragma mark - The order (ngc_histsync_vectors.sources_of)

+ (NSArray<NSString *> *)orderOfSigned:(BOOL)isSigned
                                author:(NSString *)author
                               relayer:(nullable NSString *)relayer
                          relayerHolds:(BOOL)relayerHolds
                               holders:(NSArray<NSString *> *)holders
{
    NSMutableArray<NSString *> *out = [NSMutableArray arrayWithObject:author];
    if (! isSigned) {
        return out;
    }
    NSMutableArray<NSString *> *named = [NSMutableArray array];
    if (relayerHolds && relayer) {
        [named addObject:relayer];
    }
    [named addObjectsFromArray:holders];
    NSMutableArray<NSString *> *kept = [NSMutableArray array];
    for (NSString *member in named) {
        if ([member caseInsensitiveCompare:author] != NSOrderedSame && ! OCTGroupFileSourcesHas(kept, member)
            && kept.count < kOCTGroupFileSourcesHoldersKept) {
            [kept addObject:member];
        }
    }
    if (relayerHolds && relayer && [relayer caseInsensitiveCompare:author] != NSOrderedSame && kept.count > 0) {
        [out insertObject:kept.firstObject atIndex:0];
        [kept removeObjectAtIndex:0];
    }
    [out addObjectsFromArray:kept];
    return out;
}

+ (NSArray<NSString *> *)sourcesOfOrder:(NSArray<NSString *> *)order
                                inGroup:(BOOL (^)(NSString *member))inGroup
                                  wrong:(NSArray<NSString *> *)wrong
                                 silent:(NSArray<NSString *> *)silent
                                current:(nullable NSString *)current
{
    NSMutableArray<NSString *> *out = [NSMutableArray array];
    for (NSString *member in order) {
        if (! OCTGroupFileSourcesHas(wrong, member) && ! OCTGroupFileSourcesHas(silent, member) && inGroup(member)) {
            [out addObject:member];
        }
    }
    for (NSUInteger i = 0; current && i < out.count; i++) {
        if ([out[i] caseInsensitiveCompare:current] == NSOrderedSame) {
            NSString *first = out[i];
            [out removeObjectAtIndex:i];
            [out insertObject:first atIndex:0];
            break;
        }
    }
    return out;
}

#pragma mark - A file's sources in this run

- (void)recordCameInGroupNumber:(uint32_t)groupNumber
                      fileIdHex:(NSString *)fileIdHex
                   authorKeyHex:(NSString *)authorKeyHex
                   senderKeyHex:(NSString *)senderKeyHex
                          holds:(BOOL)holds
                    madeOrNamed:(BOOL)madeOrNamed
                          nowMs:(uint64_t)nowMs
{
    if (! holds || fileIdHex.length == 0 || authorKeyHex.length == 0 || senderKeyHex.length == 0) {
        return;
    }
    NSString *member = OCTGroupFileSourcesUpper(senderKeyHex);
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:authorKeyHex];
        [self forgetOldHoldersOf:s nowMs:nowMs];
        if ([member isEqualToString:s.author] || [member isEqualToString:s.relayer] || [s.holders containsObject:member]) {
            return;
        }
        if (madeOrNamed && ! s.relayer) {
            s.relayer = member;
        }
        else if (s.holders.count < kOCTGroupFileSourcesHoldersKept) {
            [s.holders addObject:member];
        }
        else {
            return;
        }
        if (s.firstMs < 0) {
            s.firstMs = (int64_t)nowMs;
        }
    }
}

- (nullable NSString *)pickInGroupNumber:(uint32_t)groupNumber
                               fileIdHex:(NSString *)fileIdHex
                            authorKeyHex:(NSString *)authorKeyHex
                                 inGroup:(BOOL (^)(NSString *member))inGroup
                                   nowMs:(uint64_t)nowMs
{
    NSArray<NSString *> *now = [self sourcesNowInGroupNumber:groupNumber
                                                   fileIdHex:fileIdHex
                                                authorKeyHex:authorKeyHex
                                                     inGroup:inGroup
                                                       nowMs:nowMs];
    NSString *source = now.firstObject;
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:authorKeyHex];
        s.asked = source;
        s.stopped = source == nil;
    }
    return source;
}

- (BOOL)hasSourceInGroupNumber:(uint32_t)groupNumber
                     fileIdHex:(NSString *)fileIdHex
                  authorKeyHex:(NSString *)authorKeyHex
                       inGroup:(BOOL (^)(NSString *member))inGroup
                         nowMs:(uint64_t)nowMs
{
    return [self sourcesNowInGroupNumber:groupNumber
                               fileIdHex:fileIdHex
                            authorKeyHex:authorKeyHex
                                 inGroup:inGroup
                                   nowMs:nowMs].count > 0;
}

- (nullable NSString *)askedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
{
    @synchronized (self) {
        return [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil].asked;
    }
}

- (BOOL)stoppedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
{
    @synchronized (self) {
        return [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil].stopped;
    }
}

- (void)silentInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
{
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil];
        if (s.asked) {
            [s.silent addObject:s.asked];
            s.asked = nil;
        }
    }
}

- (void)askedAgainInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
{
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil];
        [s.silent removeAllObjects];
        s.asked = nil;
        s.stopped = NO;
    }
}

- (NSArray<NSString *> *)filesOfGroupNumber:(uint32_t)groupNumber memberKeyHex:(NSString *)memberKeyHex
{
    if (memberKeyHex.length == 0) {
        return @[];
    }
    NSString *prefix = [NSString stringWithFormat:@"%u|", groupNumber];
    NSString *member = OCTGroupFileSourcesUpper(memberKeyHex);
    NSMutableArray<NSString *> *out = [NSMutableArray array];
    @synchronized (self) {
        for (NSString *key in self.used) {
            OCTGroupFileSourcesFile *s = self.files[key];
            if ([key hasPrefix:prefix] && ! [s.wrong containsObject:member]
                && ([member isEqualToString:s.author] || [member isEqualToString:s.relayer]
                    || [s.holders containsObject:member])) {
                [out addObject:[key substringFromIndex:prefix.length]];
            }
        }
    }
    return out;
}

- (BOOL)notAskedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex fromKeyHex:(NSString *)fromKeyHex
{
    if (fromKeyHex.length == 0) {
        return NO;
    }
    @synchronized (self) {
        NSString *asked = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil].asked;
        return asked != nil && ! [asked isEqualToString:OCTGroupFileSourcesUpper(fromKeyHex)];
    }
}

- (void)bytesComeInGroupNumber:(uint32_t)groupNumber
                     fileIdHex:(NSString *)fileIdHex
                  authorKeyHex:(NSString *)authorKeyHex
                    fromKeyHex:(NSString *)fromKeyHex
                     bytesHere:(BOOL)bytesHere
{
    if (fromKeyHex.length == 0 || authorKeyHex.length == 0) {
        return;
    }
    NSString *from = OCTGroupFileSourcesUpper(fromKeyHex);
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:authorKeyHex];
        s.bytesFrom = (! bytesHere || [from isEqualToString:s.bytesFrom]) ? from : nil;
    }
}

- (BOOL)otherBytesInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex thanKeyHex:(NSString *)memberKeyHex
{
    if (memberKeyHex.length == 0) {
        return NO;
    }
    @synchronized (self) {
        NSString *bytesFrom = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil].bytesFrom;
        return bytesFrom != nil && ! [bytesFrom isEqualToString:OCTGroupFileSourcesUpper(memberKeyHex)];
    }
}

- (void)bytesDroppedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
{
    @synchronized (self) {
        [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil].bytesFrom = nil;
    }
}

- (nullable NSString *)bytesFromInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
{
    @synchronized (self) {
        return [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil].bytesFrom;
    }
}

- (nullable NSString *)wrongBytesInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex
{
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil];
        NSString *from = s.bytesFrom;
        s.bytesFrom = nil;
        if (from) {
            [s.wrong addObject:from];
            if ([from isEqualToString:s.asked]) {
                s.asked = nil;
            }
        }
        return from;
    }
}

- (BOOL)holderAskedInGroupNumber:(uint32_t)groupNumber fileIdHex:(NSString *)fileIdHex memberKeyHex:(NSString *)memberKeyHex
{
    if (memberKeyHex.length == 0) {
        return NO;
    }
    NSString *member = OCTGroupFileSourcesUpper(memberKeyHex);
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil];
        return s && ! s.keptOut && ! [member isEqualToString:s.author] && [member isEqualToString:s.asked]
               && ([member isEqualToString:s.relayer] || [s.holders containsObject:member]);
    }
}

- (void)keptOut:(BOOL)keptOut
  inGroupNumber:(uint32_t)groupNumber
      fileIdHex:(NSString *)fileIdHex
   authorKeyHex:(NSString *)authorKeyHex
{
    @synchronized (self) {
        // A file whose sources nobody kept has none to give back once it is no longer kept out.
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber
                                                   fileIdHex:fileIdHex
                                                      author:keptOut ? authorKeyHex : nil];
        s.keptOut = keptOut;
    }
}

#pragma mark - Private

- (NSArray<NSString *> *)sourcesNowInGroupNumber:(uint32_t)groupNumber
                                       fileIdHex:(NSString *)fileIdHex
                                    authorKeyHex:(NSString *)authorKeyHex
                                         inGroup:(BOOL (^)(NSString *member))inGroup
                                           nowMs:(uint64_t)nowMs
{
    NSArray<NSString *> *order;
    NSArray<NSString *> *wrong = @[];
    NSArray<NSString *> *silent = @[];
    NSString *current = nil;
    @synchronized (self) {
        OCTGroupFileSourcesFile *s = [self fileOfGroupNumber:groupNumber fileIdHex:fileIdHex author:nil];
        if (! s) {
            order = authorKeyHex.length > 0 ? @[OCTGroupFileSourcesUpper(authorKeyHex)] : @[];
        }
        else if (s.keptOut) {
            order = @[];
        }
        else {
            [self forgetOldHoldersOf:s nowMs:nowMs];
            order = [OCTGroupFileSources orderOfSigned:YES
                                                author:s.author
                                               relayer:s.relayer
                                          relayerHolds:s.relayer != nil
                                               holders:[s.holders copy]];
            wrong = s.wrong.allObjects;
            silent = s.silent.allObjects;
            current = s.asked;
        }
    }
    // Outside the lock: whether a member is in the group is asked of toxcore.
    return [OCTGroupFileSources sourcesOfOrder:order inGroup:inGroup wrong:wrong silent:silent current:current];
}

/// The file's sources, made with `author` when none are kept and it is given; the file is the most used now. Under the
/// lock.
- (nullable OCTGroupFileSourcesFile *)fileOfGroupNumber:(uint32_t)groupNumber
                                              fileIdHex:(NSString *)fileIdHex
                                                 author:(nullable NSString *)author
{
    if (fileIdHex.length == 0) {
        return nil;
    }
    NSString *key = [NSString stringWithFormat:@"%u|%@", groupNumber, OCTGroupFileSourcesUpper(fileIdHex)];
    OCTGroupFileSourcesFile *s = self.files[key];
    if (s) {
        [self.used removeObject:key];
        [self.used addObject:key];
        return s;
    }
    if (author.length == 0) {
        return nil;
    }
    s = [[OCTGroupFileSourcesFile alloc] initWithAuthor:OCTGroupFileSourcesUpper(author)];
    self.files[key] = s;
    [self.used addObject:key];
    while (self.used.count > kOCTGroupFileSourcesFilesKept) {
        [self.files removeObjectForKey:self.used.firstObject];
        [self.used removeObjectAtIndex:0];
    }
    return s;
}

/// Holders that said so 24 hours ago or more are forgotten, the relayer with them. Under the lock.
- (void)forgetOldHoldersOf:(OCTGroupFileSourcesFile *)s nowMs:(uint64_t)nowMs
{
    if (s.firstMs >= 0 && (int64_t)nowMs - s.firstMs >= (int64_t)kOCTGroupFileSourcesHoldersKeptMs) {
        s.relayer = nil;
        [s.holders removeAllObjects];
        s.firstMs = -1;
    }
}

@end
