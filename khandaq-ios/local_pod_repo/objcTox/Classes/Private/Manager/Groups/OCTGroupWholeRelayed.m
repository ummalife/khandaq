// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeRelayed.h"
#import "OCTNgcHskStore.h"

/// The key of the author in the group, after the map.
static const NSUInteger kKeySize = 32;
/// A message id, after the key, one for each part.
static const NSUInteger kIdSize = 4;
/// The head of a packet of the history: magic(6), its layer and its id.
static const NSUInteger kHeadSize = 8;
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

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the maps of the history of a group, as Android's
/// GroupWholeRelayed. Its packet is written and read; it keeps no map yet.
@implementation OCTGroupWholeRelayed

- (instancetype)initWithPlatform:(id<OCTGroupWholeRelayedPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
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
}

- (void)historyRow:(NSData *)data groupId:(NSString *)groupId
{
}

- (void)historyOfAuthor:(NSString *)author messageId:(NSString *)messageId groupId:(NSString *)groupId
{
}

- (void)ends
{
}

@end
