// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeRelayed.h"
#import "OCTGroupWholeReceiver.h"
#import "OCTNgcHistSig.h"
#import "OCTNgcHskStore.h"

/// The key of the author in the group, after the map.
static const NSUInteger kKeySize = 32;
/// A message id, after the key, one for each part.
static const NSUInteger kIdSize = 4;
/// The head of a packet of the history: magic(6), its layer and its id.
static const NSUInteger kHeadSize = 8;
/// Where a row of the history (01 02) says the message id of its text, and its author's key right after.
static const NSUInteger kRowIdAt = kHeadSize;
static const NSUInteger kRowAuthorAt = kRowIdAt + kIdSize;
/// A row of the history: magic(6) 66 77 88 11 34 35, layer 01, id 02 (OCTNgcGroupHistSync).
static const uint8_t kRowHead[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02};

@implementation OCTGroupWholeRelayedRow

- (instancetype)initWithRow:(NSString *)row words:(NSData *)words free:(BOOL)free
{
    self = [super init];
    if (self) {
        _row = [row copy];
        _words = [words copy];
        _free = free;
    }
    return self;
}

@end

@interface OCTGroupWholeRelayedRead ()

- (instancetype)initWithMap:(NSData *)map
                       says:(OCTGroupWholeMapRead *)says
                     author:(NSString *)author
                        ids:(NSArray<NSString *> *)ids NS_DESIGNATED_INITIALIZER;

@end

@implementation OCTGroupWholeRelayedRead

- (instancetype)initWithMap:(NSData *)map
                       says:(OCTGroupWholeMapRead *)says
                     author:(NSString *)author
                        ids:(NSArray<NSString *> *)ids
{
    self = [super init];
    if (self) {
        _map = [map copy];
        _says = says;
        _author = [author copy];
        _ids = [ids copy];
    }
    return self;
}

@end

/// A map kept: what it says, and when it came.
@interface OCTGroupWholeRelayedKept : NSObject

@property (nonatomic, strong, readonly) OCTGroupWholeRelayedRead *read;
@property (nonatomic, assign, readonly) int64_t at;

- (instancetype)initWithRead:(OCTGroupWholeRelayedRead *)read at:(int64_t)at;

@end

@implementation OCTGroupWholeRelayedKept

- (instancetype)initWithRead:(OCTGroupWholeRelayedRead *)read at:(int64_t)at
{
    self = [super init];
    if (self) {
        _read = read;
        _at = at;
    }
    return self;
}

@end

@interface OCTGroupWholeRelayed ()

/// The maps kept of each group, in the order they came, by the group's chat id in lower case.
@property (nonatomic, strong, readonly)
    NSMutableDictionary<NSString *, NSMutableArray<OCTGroupWholeRelayedKept *> *> *kept;

@end

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the maps of the history of a group, as Android's
/// GroupWholeRelayed.
@implementation OCTGroupWholeRelayed

- (instancetype)initWithPlatform:(id<OCTGroupWholeRelayedPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
        _kept = [NSMutableDictionary new];
    }
    return self;
}

+ (nullable NSData *)packetWithMap:(nullable NSData *)map
                            author:(nullable NSString *)author
                               ids:(nullable NSArray<NSString *> *)ids
{
    OCTGroupWholeMapRead *says = map != nil ? [OCTGroupWholeMap readPacket:map] : nil;
    NSData *key = [OCTNgcHskStore dataFromHex:author];
    if (says == nil || key.length != kKeySize || ids.count != says.lengths.count) {
        return nil;
    }
    NSMutableData *packet = [NSMutableData dataWithData:map];
    [packet appendData:key];
    for (NSString *messageId in ids) {
        NSData *bytes = [OCTNgcHskStore dataFromHex:messageId];
        if (bytes.length != kIdSize) {
            return nil;
        }
        [packet appendData:bytes];
    }
    return packet;
}

+ (nullable OCTGroupWholeRelayedRead *)readPacket:(nullable NSData *)data
{
    if (data.length < kHeadSize + 2) {
        return nil;
    }
    const NSUInteger count = ((const uint8_t *)data.bytes)[kHeadSize + 1];
    const NSUInteger size = [OCTGroupWholeMap lengthForCount:count];
    if (data.length != size + kKeySize + kIdSize * count) {
        return nil;
    }
    NSData *map = [data subdataWithRange:NSMakeRange(0, size)];
    OCTGroupWholeMapRead *says = [OCTGroupWholeMap readPacket:map];
    if (says == nil) {
        return nil;
    }
    NSMutableArray<NSString *> *ids = [NSMutableArray arrayWithCapacity:count];
    for (NSUInteger i = 0; i < count; i++) {
        [ids addObject:[OCTNgcHskStore hexFromData:[data subdataWithRange:NSMakeRange(size + kKeySize + kIdSize * i,
                                                                                      kIdSize)]]];
    }
    NSString *author = [OCTNgcHskStore hexFromData:[data subdataWithRange:NSMakeRange(size, kKeySize)]];
    return [[OCTGroupWholeRelayedRead alloc] initWithMap:map says:says author:author.uppercaseString ids:ids];
}

+ (BOOL)isHistoryRowPacket:(nullable NSData *)data
{
    return data.length >= kHeadSize && memcmp(data.bytes, kRowHead, kHeadSize) == 0;
}

- (void)relayed:(NSData *)data groupId:(NSString *)groupId
{
    id<OCTGroupWholeRelayedPlatform> platform = self.platform;
    OCTGroupWholeRelayedRead *read = [OCTGroupWholeRelayed readPacket:data];
    NSData *groupKey = [OCTNgcHskStore dataFromHex:groupId];
    if (platform == nil || read == nil || groupKey.length != kKeySize) {
        return;
    }
    NSString *group = groupId.lowercaseString;
    // Who served it says nothing of who wrote it: the author's own key alone does (7.5).
    NSData *signingKey = [platform wholeSigningKeyOfMember:read.author groupId:group];
    if (signingKey == nil
        || ! [OCTGroupWholeMap map:read.says
               verifiesWithGroupId:groupKey
                         authorKey:[OCTNgcHskStore dataFromHex:read.author]
                        signingKey:signingKey]) {
        return;
    }
    const int64_t now = [platform wholeNowMs];
    @synchronized(self) {
        [self sweep:now];
        NSMutableArray<OCTGroupWholeRelayedKept *> *kept = self.kept[group];
        if (kept == nil) {
            kept = [NSMutableArray new];
            self.kept[group] = kept;
        }
        if (kept.count >= kOCTGroupWholeReceiverMapsPerGroup) {
            [kept removeObjectAtIndex:0];
        }
        OCTGroupWholeRelayedKept *map = [[OCTGroupWholeRelayedKept alloc] initWithRead:read at:now];
        [kept addObject:map];
        [self look:map in:kept group:group platform:platform];
        if (kept.count == 0) {
            [self.kept removeObjectForKey:group];
        }
    }
}

- (void)historyRow:(NSData *)data groupId:(NSString *)groupId
{
    if (! [OCTGroupWholeRelayed isHistoryRowPacket:data] || data.length < kRowAuthorAt + kKeySize) {
        return;
    }
    [self historyOfAuthor:[OCTNgcHskStore hexFromData:[data subdataWithRange:NSMakeRange(kRowAuthorAt, kKeySize)]]
                messageId:[OCTNgcHskStore hexFromData:[data subdataWithRange:NSMakeRange(kRowIdAt, kIdSize)]]
                  groupId:groupId];
}

- (void)historyOfAuthor:(NSString *)author messageId:(NSString *)messageId groupId:(NSString *)groupId
{
    id<OCTGroupWholeRelayedPlatform> platform = self.platform;
    if (platform == nil || author.length == 0 || messageId.length == 0 || groupId.length == 0) {
        return;
    }
    NSString *group = groupId.lowercaseString;
    NSString *member = author.uppercaseString;
    NSString *text = messageId.lowercaseString;
    const int64_t now = [platform wholeNowMs];
    @synchronized(self) {
        [self sweep:now];
        NSMutableArray<OCTGroupWholeRelayedKept *> *kept = self.kept[group];
        if (kept == nil) {
            return;
        }
        for (OCTGroupWholeRelayedKept *map in [kept copy]) {
            if ([map.read.author isEqualToString:member] && [map.read.ids containsObject:text]) {
                [self look:map in:kept group:group platform:platform];
            }
        }
        if (kept.count == 0) {
            [self.kept removeObjectForKey:group];
        }
    }
}

- (void)ends
{
    @synchronized(self) {
        [self.kept removeAllObjects];
    }
}

#pragma mark - Private

/// Under the lock: the maps past their 60 s go, in every group.
- (void)sweep:(int64_t)now
{
    for (NSString *group in [self.kept allKeys]) {
        NSMutableArray<OCTGroupWholeRelayedKept *> *kept = self.kept[group];
        for (OCTGroupWholeRelayedKept *map in [kept copy]) {
            if (map.at + kOCTGroupWholeReceiverMapWaitMs <= now) {
                [kept removeObjectIdenticalTo:map];
            }
        }
        if (kept.count == 0) {
            [self.kept removeObjectForKey:group];
        }
    }
}

/**
 * Under the lock: `map` looks for a text of its author under each of its ids. While one is missing it waits on. Once
 * it holds them all it is done, and they are bound as a whole when each is free, they open with one block or with
 * none, and their lengths and the SHA-256 of them put together, without their blocks, are the map's.
 */
- (void)look:(OCTGroupWholeRelayedKept *)map
          in:(NSMutableArray<OCTGroupWholeRelayedKept *> *)kept
       group:(NSString *)group
    platform:(id<OCTGroupWholeRelayedPlatform>)platform
{
    OCTGroupWholeRelayedRead *read = map.read;
    NSMutableArray<OCTGroupWholeRelayedRow *> *found = [NSMutableArray arrayWithCapacity:read.ids.count];
    for (NSString *messageId in read.ids) {
        OCTGroupWholeRelayedRow *row = [platform wholeTextOfAuthor:read.author messageId:messageId groupId:group];
        if (row == nil) {
            return;
        }
        [found addObject:row];
    }
    [kept removeObjectIdenticalTo:map];

    NSMutableArray<NSString *> *rows = [NSMutableArray arrayWithCapacity:found.count];
    NSMutableArray<NSData *> *texts = [NSMutableArray arrayWithCapacity:found.count];
    NSMutableData *joined = [NSMutableData new];
    for (NSUInteger i = 0; i < found.count; i++) {
        OCTGroupWholeRelayedRow *row = found[i];
        if (! row.free) {
            return;
        }
        NSData *words = row.words;
        const NSUInteger blockBytes = [OCTGroupWholeReceiver blockBytesOfText:words];
        if (words.length - blockBytes != read.says.lengths[i].unsignedIntegerValue) {
            return;
        }
        [joined appendData:[words subdataWithRange:NSMakeRange(blockBytes, words.length - blockBytes)]];
        [rows addObject:row.row];
        [texts addObject:words];
    }
    // The words of the whole are none unless one block of a topic, or none, opens every text (wordsOfTexts).
    NSString *words = [OCTGroupWholeReceiver wordsOfTexts:texts];
    if (words == nil || ! [OCTNgcHistSigSha256(joined) isEqualToData:read.says.sha]) {
        return;
    }
    [platform wholeBindRows:rows groupId:group author:read.author words:words map:read.map];
}

@end
