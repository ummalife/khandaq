// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupLiveSignature.h"

const uint8_t kOCTGroupLiveSignaturePacketId = 0x51;
const NSUInteger kOCTGroupLiveSignaturePacketLength = 84;
const NSUInteger kOCTGroupLiveSignatureSignatureLength = 64;
const int64_t kOCTGroupLiveSignatureHoldMs = 60000;
const NSUInteger kOCTGroupLiveSignatureHeldMost = 64;
const NSUInteger kOCTGroupLiveSignatureRowsMost = 8;
const NSTimeInterval kOCTGroupLiveSignatureWriteWindow = 1.0;

static const uint8_t kVersion = 2;
static const uint8_t kNgcMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const NSUInteger kHeadLength = 8;
static const NSUInteger kIdLength = 4;
static const NSUInteger kTimeLength = 8;

@implementation OCTGroupLiveSignaturePacket

- (instancetype)initWithMessageId:(uint32_t)messageId timestamp:(uint64_t)timestamp signature:(NSData *)signature
{
    self = [super init];
    if (self) {
        _messageId = messageId;
        _timestamp = timestamp;
        _signature = [signature copy];
    }
    return self;
}

@end

@interface OCTGroupLiveSignatureKept ()
- (instancetype)initWithRowId:(NSString *)rowId words:(NSString *)words packet:(OCTGroupLiveSignaturePacket *)packet;
@end

@implementation OCTGroupLiveSignatureKept

- (instancetype)initWithRowId:(NSString *)rowId words:(NSString *)words packet:(OCTGroupLiveSignaturePacket *)packet
{
    self = [super init];
    if (self) {
        _rowId = [rowId copy];
        _words = [words copy];
        _packet = packet;
    }
    return self;
}

@end

/// A signature that came before its text: whose, and when it came here.
@interface OCTGroupLiveSignatureHeld : NSObject
@property (nonatomic, copy) NSString *fromKey;
@property (nonatomic, strong) OCTGroupLiveSignaturePacket *packet;
@property (nonatomic, assign) int64_t heldAtMs;
@end

@implementation OCTGroupLiveSignatureHeld
@end

@interface OCTGroupLiveSignature ()
/// The signatures that wait for their texts, by group key (upper case), the oldest first.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<OCTGroupLiveSignatureHeld *> *> *waiting;
/// The signatures kept that wait to be written, by the row's unique identifier.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupLiveSignatureKept *> *kept;
@end

@implementation OCTGroupLiveSignature

- (instancetype)init
{
    self = [super init];
    if (self) {
        _waiting = [NSMutableDictionary new];
        _kept = [NSMutableDictionary new];
    }
    return self;
}

#pragma mark - The packet (rule 1)

+ (nullable NSData *)packetWithMessageId:(uint32_t)messageId timestamp:(uint64_t)timestamp signature:(NSData *)signature
{
    if (signature.length != kOCTGroupLiveSignatureSignatureLength) {
        return nil;
    }
    NSMutableData *made = [NSMutableData dataWithCapacity:kOCTGroupLiveSignaturePacketLength];
    [made appendBytes:kNgcMagic length:sizeof(kNgcMagic)];
    const uint8_t head[2] = {kVersion, kOCTGroupLiveSignaturePacketId};
    [made appendBytes:head length:sizeof(head)];
    const uint8_t idBytes[4] = {(uint8_t)(messageId >> 24), (uint8_t)(messageId >> 16), (uint8_t)(messageId >> 8),
                                (uint8_t)messageId};
    [made appendBytes:idBytes length:sizeof(idBytes)];
    // The time takes 8 bytes, big-endian: the 4 of 01 02 would move the signature.
    uint8_t timeBytes[8];
    for (int i = 0; i < 8; i++) {
        timeBytes[i] = (uint8_t)(timestamp >> (56 - 8 * i));
    }
    [made appendBytes:timeBytes length:sizeof(timeBytes)];
    [made appendData:signature];
    return made;
}

+ (BOOL)isLiveSignaturePacket:(NSData *)data
{
    if (data.length < kHeadLength) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    return memcmp(bytes, kNgcMagic, sizeof(kNgcMagic)) == 0 && bytes[6] == kVersion
           && bytes[7] == kOCTGroupLiveSignaturePacketId;
}

+ (nullable OCTGroupLiveSignaturePacket *)readPacket:(NSData *)data
{
    if (data.length != kOCTGroupLiveSignaturePacketLength || ! [self isLiveSignaturePacket:data]) {
        return nil;
    }
    const uint8_t *bytes = data.bytes;
    const uint32_t messageId = ((uint32_t)bytes[kHeadLength] << 24) | ((uint32_t)bytes[kHeadLength + 1] << 16)
                               | ((uint32_t)bytes[kHeadLength + 2] << 8) | (uint32_t)bytes[kHeadLength + 3];
    uint64_t timestamp = 0;
    for (NSUInteger i = 0; i < kTimeLength; i++) {
        timestamp = (timestamp << 8) | bytes[kHeadLength + kIdLength + i];
    }
    NSData *signature = [data subdataWithRange:NSMakeRange(kHeadLength + kIdLength + kTimeLength,
                                                           kOCTGroupLiveSignatureSignatureLength)];
    return [[OCTGroupLiveSignaturePacket alloc] initWithMessageId:messageId timestamp:timestamp signature:signature];
}

#pragma mark - The signatures that wait for their texts (rule 2)

- (void)holdPacket:(OCTGroupLiveSignaturePacket *)packet
           fromKey:(NSString *)fromKey
          groupKey:(NSString *)groupKey
             nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    if (fromKey.length == 0 || groupKey.length == 0) {
        return;
    }
    NSString *group = groupKey.uppercaseString;
    NSMutableArray<OCTGroupLiveSignatureHeld *> *queue = self.waiting[group];
    if (! queue) {
        queue = [NSMutableArray new];
        self.waiting[group] = queue;
    }
    while (queue.count >= kOCTGroupLiveSignatureHeldMost) {
        [queue removeObjectAtIndex:0];
    }
    OCTGroupLiveSignatureHeld *held = [OCTGroupLiveSignatureHeld new];
    held.fromKey = fromKey;
    held.packet = packet;
    held.heldAtMs = nowMs;
    [queue addObject:held];
}

- (NSArray<OCTGroupLiveSignaturePacket *> *)packetsOfAuthorKey:(NSString *)authorKey
                                                     messageId:(uint32_t)messageId
                                                      groupKey:(NSString *)groupKey
                                                         nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    NSMutableArray<OCTGroupLiveSignaturePacket *> *found = [NSMutableArray new];
    if (authorKey.length == 0 || groupKey.length == 0) {
        return found;
    }
    for (OCTGroupLiveSignatureHeld *held in self.waiting[groupKey.uppercaseString]) {
        if (held.packet.messageId == messageId && [held.fromKey caseInsensitiveCompare:authorKey] == NSOrderedSame) {
            [found addObject:held.packet];
        }
    }
    return found;
}

- (void)takePacket:(OCTGroupLiveSignaturePacket *)packet groupKey:(NSString *)groupKey
{
    if (groupKey.length == 0) {
        return;
    }
    NSString *group = groupKey.uppercaseString;
    NSMutableArray<OCTGroupLiveSignatureHeld *> *queue = self.waiting[group];
    for (NSUInteger i = 0; i < queue.count; i++) {
        if (queue[i].packet == packet) {
            [queue removeObjectAtIndex:i];
            break;
        }
    }
    if (queue && queue.count == 0) {
        [self.waiting removeObjectForKey:group];
    }
}

- (NSUInteger)heldInGroupKey:(NSString *)groupKey nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    return groupKey.length > 0 ? self.waiting[groupKey.uppercaseString].count : 0;
}

/// Signatures whose text did not come within 60 s are gone, and so is a group with none left.
- (void)forgetAtMs:(int64_t)nowMs
{
    for (NSString *group in self.waiting.allKeys) {
        NSMutableArray<OCTGroupLiveSignatureHeld *> *queue = self.waiting[group];
        while (queue.count > 0 && nowMs - queue.firstObject.heldAtMs > kOCTGroupLiveSignatureHoldMs) {
            [queue removeObjectAtIndex:0];
        }
        if (queue.count == 0) {
            [self.waiting removeObjectForKey:group];
        }
    }
}

#pragma mark - The signatures kept that wait to be written (main, 23.12.2026)

- (BOOL)keepPacket:(OCTGroupLiveSignaturePacket *)packet rowId:(NSString *)rowId words:(NSString *)words
{
    if (rowId.length == 0 || ! words) {
        return NO;
    }
    const BOOL first = self.kept.count == 0;
    self.kept[rowId] = [[OCTGroupLiveSignatureKept alloc] initWithRowId:rowId words:words packet:packet];
    return first;
}

- (NSArray<OCTGroupLiveSignatureKept *> *)takeKept
{
    NSArray<OCTGroupLiveSignatureKept *> *all = self.kept.allValues;
    [self.kept removeAllObjects];
    return all;
}

- (NSUInteger)keptCount
{
    return self.kept.count;
}

@end
