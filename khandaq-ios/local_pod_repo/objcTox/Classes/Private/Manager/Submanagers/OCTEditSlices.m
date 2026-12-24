// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTEditSlices.h"

const uint8_t kOCTFriendEditPacketId = 186;
const NSUInteger kOCTFriendEditV1Bytes = 1300;
const NSUInteger kOCTFriendEditV1HeaderBytes = 40;
const NSUInteger kOCTFriendEditV2HeaderBytes = 42;
const NSUInteger kOCTFriendEditSliceBytes = 1331;
const NSUInteger kOCTFriendEditCountMax = 16;
const NSUInteger kOCTFriendEditTextBytesMax = 1331 * 16;
const NSUInteger kOCTFriendEditAssembliesPerFriend = 2;
const NSUInteger kOCTFriendEditAssembliesAll = 16;
const int64_t kOCTFriendEditAssemblyIdleMs = 60000;

static const NSUInteger kOCTFriendEditHashBytes = 32;

static NSString *OCTEditSlicesHex(const uint8_t *bytes, NSUInteger length)
{
    NSMutableString *hex = [NSMutableString stringWithCapacity:length * 2];
    for (NSUInteger i = 0; i < length; i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

/// [186]['K']['Q'][version][hash 32][time u32 BE].
static NSMutableData *OCTEditSlicesHead(uint8_t version, NSData *hash, uint32_t editTime, NSUInteger room)
{
    NSMutableData *packet = [NSMutableData dataWithCapacity:room];
    const uint8_t head[4] = { kOCTFriendEditPacketId, 'K', 'Q', version };
    [packet appendBytes:head length:sizeof(head)];
    [packet appendData:hash];
    const uint8_t time[4] = {
        (uint8_t)(editTime >> 24), (uint8_t)(editTime >> 16), (uint8_t)(editTime >> 8), (uint8_t)editTime
    };
    [packet appendBytes:time length:sizeof(time)];
    return packet;
}

@interface OCTFriendEdit ()

- (instancetype)initWithVersion:(uint8_t)version hashHex:(NSString *)hashHex editTime:(uint32_t)editTime text:(NSString *)text;

@end

@implementation OCTFriendEdit

- (instancetype)initWithVersion:(uint8_t)version hashHex:(NSString *)hashHex editTime:(uint32_t)editTime text:(NSString *)text
{
    self = [super init];
    if (self) {
        _version = version;
        _msgv3HashHex = [hashHex copy];
        _editTime = editTime;
        _text = [text copy];
    }
    return self;
}

@end

@implementation OCTEditSlices

+ (nullable NSArray<NSData *> *)packetsWithHash:(NSData *)hash editTime:(uint32_t)editTime text:(NSString *)text
{
    if (hash.length != kOCTFriendEditHashBytes) {
        return nil;
    }
    NSData *words = [text dataUsingEncoding:NSUTF8StringEncoding allowLossyConversion:NO];
    if (words.length == 0 || words.length > kOCTFriendEditTextBytesMax) {
        return nil;
    }
    if (words.length <= kOCTFriendEditV1Bytes) {
        NSMutableData *packet = OCTEditSlicesHead(1, hash, editTime, kOCTFriendEditV1HeaderBytes + words.length);
        [packet appendData:words];
        return @[packet];
    }

    const NSUInteger count = (words.length + kOCTFriendEditSliceBytes - 1) / kOCTFriendEditSliceBytes;
    NSMutableArray<NSData *> *packets = [NSMutableArray arrayWithCapacity:count];
    const uint8_t *bytes = words.bytes;
    for (NSUInteger index = 0; index < count; index++) {
        const NSUInteger from = index * kOCTFriendEditSliceBytes;
        const NSUInteger length = MIN(kOCTFriendEditSliceBytes, words.length - from);
        NSMutableData *packet = OCTEditSlicesHead(2, hash, editTime, kOCTFriendEditV2HeaderBytes + length);
        const uint8_t numbers[2] = { (uint8_t)index, (uint8_t)count };
        [packet appendBytes:numbers length:sizeof(numbers)];
        [packet appendBytes:bytes + from length:length];
        [packets addObject:packet];
    }
    return packets;
}

@end

/// One edit of version 2 being put together.
@interface OCTEditSliceAssembly : NSObject

@property (assign, nonatomic) uint32_t friendNumber;
@property (assign, nonatomic) NSUInteger count;
@property (strong, nonatomic) NSMutableDictionary<NSNumber *, NSData *> *slices;
@property (assign, nonatomic) int64_t fedMs;

@end

@implementation OCTEditSliceAssembly
@end

@interface OCTEditSliceAssembler ()

@property (strong, nonatomic) NSMutableDictionary<NSString *, OCTEditSliceAssembly *> *assemblies;

@end

@implementation OCTEditSliceAssembler

- (instancetype)init
{
    self = [super init];
    if (self) {
        _assemblies = [NSMutableDictionary new];
    }
    return self;
}

- (NSUInteger)count
{
    @synchronized(self) {
        return self.assemblies.count;
    }
}

- (nullable OCTFriendEdit *)takePacket:(NSData *)packet friendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs
{
    const NSUInteger length = packet.length;
    const uint8_t *bytes = packet.bytes;
    if (length < 4 || bytes[0] != kOCTFriendEditPacketId || bytes[1] != 'K' || bytes[2] != 'Q') {
        return nil;
    }
    const uint32_t editTime = (length >= kOCTFriendEditV1HeaderBytes)
                              ? (((uint32_t)bytes[36] << 24) | ((uint32_t)bytes[37] << 16)
                                 | ((uint32_t)bytes[38] << 8) | (uint32_t)bytes[39])
                              : 0;

    if (bytes[3] == 1) {
        if (length < kOCTFriendEditV1HeaderBytes + 1 || length - kOCTFriendEditV1HeaderBytes > kOCTFriendEditV1Bytes) {
            return nil;
        }
        NSString *text = [[NSString alloc] initWithBytes:bytes + kOCTFriendEditV1HeaderBytes
                                                  length:length - kOCTFriendEditV1HeaderBytes
                                                encoding:NSUTF8StringEncoding];
        if (! text) {
            return nil;
        }
        return [[OCTFriendEdit alloc] initWithVersion:1
                                              hashHex:OCTEditSlicesHex(bytes + 4, kOCTFriendEditHashBytes)
                                             editTime:editTime
                                                 text:text];
    }

    if (bytes[3] != 2 || length < kOCTFriendEditV2HeaderBytes + 1) {
        return nil;
    }
    const NSUInteger index = bytes[40];
    const NSUInteger count = bytes[41];
    const NSUInteger sliceBytes = length - kOCTFriendEditV2HeaderBytes;
    if (count == 0 || count > kOCTFriendEditCountMax || index >= count || sliceBytes > kOCTFriendEditSliceBytes) {
        return nil;
    }

    NSString *hashHex = OCTEditSlicesHex(bytes + 4, kOCTFriendEditHashBytes);
    NSString *key = [NSString stringWithFormat:@"%u:%@:%u", friendNumber, hashHex, editTime];
    NSMutableData *words = nil;

    @synchronized(self) {
        [self dropIdleAtMs:nowMs];

        OCTEditSliceAssembly *assembly = self.assemblies[key];
        if (! assembly) {
            [self makeRoomForFriendNumber:friendNumber];
            assembly = [OCTEditSliceAssembly new];
            assembly.friendNumber = friendNumber;
            assembly.count = count;
            assembly.slices = [NSMutableDictionary new];
            self.assemblies[key] = assembly;
        }
        else if (assembly.count != count || assembly.slices[@(index)] != nil) {
            return nil;
        }
        assembly.slices[@(index)] = [packet subdataWithRange:NSMakeRange(kOCTFriendEditV2HeaderBytes, sliceBytes)];
        assembly.fedMs = nowMs;
        if (assembly.slices.count < assembly.count) {
            return nil;
        }

        [self.assemblies removeObjectForKey:key];
        words = [NSMutableData dataWithCapacity:assembly.count * kOCTFriendEditSliceBytes];
        for (NSUInteger i = 0; i < assembly.count; i++) {
            [words appendData:assembly.slices[@(i)]];
        }
    }

    NSString *text = [[NSString alloc] initWithData:words encoding:NSUTF8StringEncoding];
    if (! text) {
        return nil;
    }
    return [[OCTFriendEdit alloc] initWithVersion:2 hashHex:hashHex editTime:editTime text:text];
}

#pragma mark - Private, under the lock

- (void)dropIdleAtMs:(int64_t)nowMs
{
    for (NSString *key in [self.assemblies allKeys]) {
        if (nowMs - self.assemblies[key].fedMs >= kOCTFriendEditAssemblyIdleMs) {
            [self.assemblies removeObjectForKey:key];
        }
    }
}

/// A new edit pushes out the one fed longest ago: of its friend past their share, of anyone past all.
- (void)makeRoomForFriendNumber:(uint32_t)friendNumber
{
    while ([self countOfFriendNumber:friendNumber] >= kOCTFriendEditAssembliesPerFriend) {
        NSString *key = [self keyFedLongestAgoOfFriendNumber:@(friendNumber)];
        if (! key) {
            break;
        }
        [self.assemblies removeObjectForKey:key];
    }
    while (self.assemblies.count >= kOCTFriendEditAssembliesAll) {
        NSString *key = [self keyFedLongestAgoOfFriendNumber:nil];
        if (! key) {
            break;
        }
        [self.assemblies removeObjectForKey:key];
    }
}

- (NSUInteger)countOfFriendNumber:(uint32_t)friendNumber
{
    NSUInteger count = 0;
    for (OCTEditSliceAssembly *assembly in self.assemblies.allValues) {
        if (assembly.friendNumber == friendNumber) {
            count++;
        }
    }
    return count;
}

- (nullable NSString *)keyFedLongestAgoOfFriendNumber:(nullable NSNumber *)friendNumber
{
    NSString *found = nil;
    int64_t fedMs = INT64_MAX;
    for (NSString *key in self.assemblies) {
        OCTEditSliceAssembly *assembly = self.assemblies[key];
        if (friendNumber != nil && assembly.friendNumber != friendNumber.unsignedIntValue) {
            continue;
        }
        if (assembly.fedMs < fedMs) {
            fedMs = assembly.fedMs;
            found = key;
        }
    }
    return found;
}

@end
