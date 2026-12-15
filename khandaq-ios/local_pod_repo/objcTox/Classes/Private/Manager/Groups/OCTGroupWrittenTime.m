// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWrittenTime.h"

const uint8_t kOCTGroupWrittenTimePacketId = 0x69;
const NSUInteger kOCTGroupWrittenTimePacketLength = 48;
const int64_t kOCTGroupWrittenTimeWaitMs = 10000;
const int64_t kOCTGroupWrittenTimeHoldMs = 60000;
const NSUInteger kOCTGroupWrittenTimeHeldMost = 64;
const int64_t kOCTGroupWrittenTimeOldestMs = 30LL * 24 * 60 * 60 * 1000;

static const uint8_t kVersion = 2;
static const uint8_t kNgcMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const NSUInteger kHeadLength = 8;
static const NSUInteger kAnchorLength = 32;
static const NSUInteger kIdLength = 4;

@implementation OCTGroupWrittenTimePacket

- (instancetype)initWithMessageId:(uint32_t)messageId writtenMs:(int64_t)writtenMs
{
    self = [super init];
    if (self) {
        _messageId = messageId;
        _writtenMs = writtenMs;
    }
    return self;
}

@end

/// A packet that came before its text: whose, and when it came here.
@interface OCTGroupWrittenTimeHeld : NSObject
@property (nonatomic, copy) NSString *fromKey;
@property (nonatomic, strong) OCTGroupWrittenTimePacket *packet;
@property (nonatomic, assign) int64_t heldAtMs;
@end

@implementation OCTGroupWrittenTimeHeld
@end

@interface OCTGroupWrittenTime ()
/// The packets that wait for their texts, by group key (upper case), the oldest first.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<OCTGroupWrittenTimeHeld *> *> *waiting;
@end

@implementation OCTGroupWrittenTime

- (instancetype)init
{
    self = [super init];
    if (self) {
        _waiting = [NSMutableDictionary new];
    }
    return self;
}

#pragma mark - The packet (rules 1 and 5)

+ (NSData *)packetWithMessageId:(uint32_t)messageId writtenMs:(int64_t)writtenMs
{
    NSMutableData *made = [NSMutableData dataWithCapacity:kOCTGroupWrittenTimePacketLength];
    [made appendBytes:kNgcMagic length:sizeof(kNgcMagic)];
    const uint8_t head[2] = {kVersion, kOCTGroupWrittenTimePacketId};
    [made appendBytes:head length:sizeof(head)];
    const uint8_t idBytes[4] = {(uint8_t)(messageId >> 24), (uint8_t)(messageId >> 16), (uint8_t)(messageId >> 8),
                                (uint8_t)messageId};
    [made appendBytes:idBytes length:sizeof(idBytes)];
    [made increaseLengthBy:kAnchorLength - kIdLength];
    const uint64_t written = (uint64_t)writtenMs;
    uint8_t writtenBytes[8];
    for (int i = 0; i < 8; i++) {
        writtenBytes[i] = (uint8_t)(written >> (56 - 8 * i));
    }
    [made appendBytes:writtenBytes length:sizeof(writtenBytes)];
    return made;
}

+ (BOOL)isWrittenTimePacket:(NSData *)data
{
    if (data.length < kHeadLength) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    return memcmp(bytes, kNgcMagic, sizeof(kNgcMagic)) == 0 && bytes[6] == kVersion
           && bytes[7] == kOCTGroupWrittenTimePacketId;
}

+ (nullable OCTGroupWrittenTimePacket *)readPacket:(NSData *)data
{
    if (data.length != kOCTGroupWrittenTimePacketLength || ! [self isWrittenTimePacket:data]) {
        return nil;
    }
    const uint8_t *bytes = data.bytes;
    BOOL zero = YES;
    for (NSUInteger i = kHeadLength; i < kHeadLength + kAnchorLength; i++) {
        if (bytes[i] == 0) {
            continue;
        }
        zero = NO;
        // The last 28 bytes of the anchor of a text are zero.
        if (i >= kHeadLength + kIdLength) {
            return nil;
        }
    }
    uint64_t written = 0;
    for (NSUInteger i = 0; i < 8; i++) {
        written = (written << 8) | bytes[kHeadLength + kAnchorLength + i];
    }
    // 0 says nothing; a time past the range of int64_t is no time of this world.
    if (zero || written == 0 || written > (uint64_t)INT64_MAX) {
        return nil;
    }
    const uint32_t messageId = ((uint32_t)bytes[kHeadLength] << 24) | ((uint32_t)bytes[kHeadLength + 1] << 16)
                               | ((uint32_t)bytes[kHeadLength + 2] << 8) | (uint32_t)bytes[kHeadLength + 3];
    return [[OCTGroupWrittenTimePacket alloc] initWithMessageId:messageId writtenMs:(int64_t)written];
}

#pragma mark - Ours (rule 2)

+ (BOOL)goesWithWrittenMs:(int64_t)writtenMs wentMs:(int64_t)wentMs
{
    return writtenMs > 0 && wentMs - writtenMs > kOCTGroupWrittenTimeWaitMs;
}

#pragma mark - Theirs (rules 3 to 5)

+ (BOOL)textOfAuthorKey:(NSString *)authorKey
              messageId:(uint32_t)messageId
              arrivedMs:(int64_t)arrivedMs
                 sentMs:(int64_t)sentMs
       takesPacketFromKey:(NSString *)fromKey
                 packet:(OCTGroupWrittenTimePacket *)packet
{
    return authorKey.length > 0 && fromKey.length > 0 && [fromKey caseInsensitiveCompare:authorKey] == NSOrderedSame
           && packet.messageId == messageId && packet.writtenMs > 0 && sentMs <= 0
           && arrivedMs - packet.writtenMs <= kOCTGroupWrittenTimeOldestMs;
}

- (void)holdPacket:(OCTGroupWrittenTimePacket *)packet
           fromKey:(NSString *)fromKey
          groupKey:(NSString *)groupKey
             nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    if (fromKey.length == 0 || groupKey.length == 0) {
        return;
    }
    NSString *group = groupKey.uppercaseString;
    NSMutableArray<OCTGroupWrittenTimeHeld *> *queue = self.waiting[group];
    if (! queue) {
        queue = [NSMutableArray new];
        self.waiting[group] = queue;
    }
    while (queue.count >= kOCTGroupWrittenTimeHeldMost) {
        [queue removeObjectAtIndex:0];
    }
    OCTGroupWrittenTimeHeld *held = [OCTGroupWrittenTimeHeld new];
    held.fromKey = fromKey;
    held.packet = packet;
    held.heldAtMs = nowMs;
    [queue addObject:held];
}

- (nullable OCTGroupWrittenTimePacket *)takePacketOfAuthorKey:(NSString *)authorKey
                                                    messageId:(uint32_t)messageId
                                                     groupKey:(NSString *)groupKey
                                                        nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    NSString *group = groupKey.uppercaseString;
    NSMutableArray<OCTGroupWrittenTimeHeld *> *queue = self.waiting[group];
    for (NSUInteger i = 0; i < queue.count; i++) {
        OCTGroupWrittenTimeHeld *held = queue[i];
        if (held.packet.messageId == messageId && [held.fromKey caseInsensitiveCompare:authorKey] == NSOrderedSame) {
            [queue removeObjectAtIndex:i];
            if (queue.count == 0) {
                [self.waiting removeObjectForKey:group];
            }
            return held.packet;
        }
    }
    return nil;
}

- (NSUInteger)heldInGroupKey:(NSString *)groupKey nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    return self.waiting[groupKey.uppercaseString].count;
}

/// Packets whose text did not come within 60 s are gone, and so is a group with none left.
- (void)forgetAtMs:(int64_t)nowMs
{
    for (NSString *group in self.waiting.allKeys) {
        NSMutableArray<OCTGroupWrittenTimeHeld *> *queue = self.waiting[group];
        while (queue.count > 0 && nowMs - queue.firstObject.heldAtMs > kOCTGroupWrittenTimeHoldMs) {
            [queue removeObjectAtIndex:0];
        }
        if (queue.count == 0) {
            [self.waiting removeObjectForKey:group];
        }
    }
}

@end
