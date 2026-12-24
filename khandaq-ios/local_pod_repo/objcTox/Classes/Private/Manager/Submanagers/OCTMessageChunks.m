// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTMessageChunks.h"

#import <CommonCrypto/CommonDigest.h>

const uint8_t kOCTMessageChunkPacketId = 182;
const uint8_t kOCTMessageChunkAckPacketId = 183;
const NSUInteger kOCTMessageChunkHeaderBytes = 13;
const NSUInteger kOCTMessageChunkBytesMax = 1360;
const NSUInteger kOCTMessageChunkSendBytes = 1024;
const NSUInteger kOCTMessageChunkCountMax = 4096;
const NSUInteger kOCTMessageChunkPayloadPrefixBytes = 36;
const NSUInteger kOCTMessageChunkPayloadBytesMax = 1024 * 1024;
const NSUInteger kOCTMessageChunkAssembliesPerFriend = 4;
const NSUInteger kOCTMessageChunkAssembliesAll = 24;
const NSUInteger kOCTMessageChunkHeldBytesMax = 8 * 1024 * 1024;
const int64_t kOCTMessageChunkAssemblyIdleMs = 120000;

static const NSUInteger kOCTMessageChunkHashBytes = 32;
static const NSUInteger kOCTMessageChunkIdBytes = 8;

static NSString *OCTMessageChunksHex(const uint8_t *bytes, NSUInteger length)
{
    NSMutableString *hex = [NSMutableString stringWithCapacity:length * 2];
    for (NSUInteger i = 0; i < length; i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

@interface OCTChunkedText ()

- (instancetype)initWithHashHex:(NSString *)hashHex sent:(uint32_t)sent text:(NSString *)text;

@end

@implementation OCTChunkedText

- (instancetype)initWithHashHex:(NSString *)hashHex sent:(uint32_t)sent text:(NSString *)text
{
    self = [super init];
    if (self) {
        _msgv3HashHex = [hashHex copy];
        _sent = sent;
        _text = [text copy];
    }
    return self;
}

@end

@implementation OCTMessageChunks

+ (nullable NSArray<NSData *> *)packetsWithHash:(NSData *)hash
                                           sent:(uint32_t)sent
                                           text:(NSString *)text
                                     chunkBytes:(NSUInteger)chunkBytes
{
    if (hash.length != kOCTMessageChunkHashBytes || chunkBytes == 0 || chunkBytes > kOCTMessageChunkBytesMax) {
        return nil;
    }
    NSData *words = [text dataUsingEncoding:NSUTF8StringEncoding allowLossyConversion:NO];
    if (! words) {
        return nil;
    }
    NSMutableData *payload = [NSMutableData dataWithCapacity:kOCTMessageChunkPayloadPrefixBytes + words.length];
    [payload appendData:hash];
    const uint8_t sentBytes[4] = {
        (uint8_t)(sent >> 24), (uint8_t)(sent >> 16), (uint8_t)(sent >> 8), (uint8_t)sent
    };
    [payload appendBytes:sentBytes length:sizeof(sentBytes)];
    [payload appendData:words];
    if (payload.length > kOCTMessageChunkPayloadBytesMax) {
        return nil;
    }
    const NSUInteger count = (payload.length + chunkBytes - 1) / chunkBytes;
    if (count > kOCTMessageChunkCountMax) {
        return nil;
    }

    NSMutableArray<NSData *> *packets = [NSMutableArray arrayWithCapacity:count];
    const uint8_t *hashBytes = hash.bytes;
    const uint8_t *payloadBytes = payload.bytes;
    for (NSUInteger index = 0; index < count; index++) {
        const NSUInteger from = index * chunkBytes;
        const NSUInteger bytes = MIN(chunkBytes, payload.length - from);
        NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTMessageChunkHeaderBytes + bytes];
        const uint8_t packetId = kOCTMessageChunkPacketId;
        [packet appendBytes:&packetId length:1];
        [packet appendBytes:hashBytes length:kOCTMessageChunkIdBytes];
        const uint8_t numbers[4] = {
            (uint8_t)(index >> 8), (uint8_t)index, (uint8_t)(count >> 8), (uint8_t)count
        };
        [packet appendBytes:numbers length:sizeof(numbers)];
        [packet appendBytes:payloadBytes + from length:bytes];
        [packets addObject:packet];
    }
    return packets;
}

+ (BOOL)canCarryText:(NSString *)text
{
    return kOCTMessageChunkPayloadPrefixBytes + [text lengthOfBytesUsingEncoding:NSUTF8StringEncoding]
           <= kOCTMessageChunkPayloadBytesMax;
}

/// A whole payload of the message id `messageId` as its text (rule 4), nil for words that are not UTF-8 (rule 5).
+ (nullable OCTChunkedText *)textOfPayload:(NSData *)payload messageId:(NSData *)messageId
{
    const uint8_t *bytes = payload.bytes;
    if (payload.length >= kOCTMessageChunkPayloadPrefixBytes
        && memcmp(bytes, messageId.bytes, kOCTMessageChunkIdBytes) == 0) {
        const uint32_t sent = ((uint32_t)bytes[32] << 24) | ((uint32_t)bytes[33] << 16)
                              | ((uint32_t)bytes[34] << 8) | (uint32_t)bytes[35];
        NSString *text = [[NSString alloc] initWithBytes:bytes + kOCTMessageChunkPayloadPrefixBytes
                                                  length:payload.length - kOCTMessageChunkPayloadPrefixBytes
                                                encoding:NSUTF8StringEncoding];
        if (! text) {
            return nil;
        }
        return [[OCTChunkedText alloc] initWithHashHex:OCTMessageChunksHex(bytes, kOCTMessageChunkHashBytes)
                                                  sent:sent
                                                  text:text];
    }

    // An earlier sender's bare text: a hash of what came, so that it is a msgV3 text too, and no time.
    NSString *text = [[NSString alloc] initWithData:payload encoding:NSUTF8StringEncoding];
    if (! text) {
        return nil;
    }
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256_CTX context;
    CC_SHA256_Init(&context);
    CC_SHA256_Update(&context, messageId.bytes, (CC_LONG)messageId.length);
    CC_SHA256_Update(&context, bytes, (CC_LONG)payload.length);
    CC_SHA256_Final(digest, &context);
    return [[OCTChunkedText alloc] initWithHashHex:OCTMessageChunksHex(digest, CC_SHA256_DIGEST_LENGTH) sent:0 text:text];
}

@end

/// One text being put together.
@interface OCTMessageChunkAssembly : NSObject

@property (assign, nonatomic) uint32_t friendNumber;
@property (assign, nonatomic) NSUInteger count;
@property (strong, nonatomic) NSMutableDictionary<NSNumber *, NSData *> *chunks;
@property (assign, nonatomic) NSUInteger bytes;
@property (assign, nonatomic) int64_t fedMs;

@end

@implementation OCTMessageChunkAssembly
@end

@interface OCTMessageChunkAssembler ()

@property (strong, nonatomic) NSMutableDictionary<NSString *, OCTMessageChunkAssembly *> *assemblies;
@property (assign, nonatomic) NSUInteger held;

@end

@implementation OCTMessageChunkAssembler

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

- (NSUInteger)heldBytes
{
    @synchronized(self) {
        return self.held;
    }
}

- (nullable OCTChunkedText *)takePacket:(NSData *)packet friendNumber:(uint32_t)friendNumber atMs:(int64_t)nowMs
{
    const NSUInteger length = packet.length;
    if (length < kOCTMessageChunkHeaderBytes) {
        return nil;
    }
    const uint8_t *bytes = packet.bytes;
    if (bytes[0] != kOCTMessageChunkPacketId) {
        return nil;
    }
    const NSUInteger index = ((NSUInteger)bytes[9] << 8) | (NSUInteger)bytes[10];
    const NSUInteger count = ((NSUInteger)bytes[11] << 8) | (NSUInteger)bytes[12];
    const NSUInteger chunkBytes = length - kOCTMessageChunkHeaderBytes;
    // Rule 1: every number here is the sender's; none is trusted before it is checked.
    if (count < 1 || count > kOCTMessageChunkCountMax || index >= count
        || chunkBytes < 1 || chunkBytes > kOCTMessageChunkBytesMax) {
        return nil;
    }

    NSData *messageId = [packet subdataWithRange:NSMakeRange(1, kOCTMessageChunkIdBytes)];
    NSString *key = [NSString stringWithFormat:@"%u:%@", friendNumber,
                     OCTMessageChunksHex(messageId.bytes, kOCTMessageChunkIdBytes)];
    NSMutableData *payload = nil;

    @synchronized(self) {
        [self dropIdleAtMs:nowMs];

        OCTMessageChunkAssembly *assembly = self.assemblies[key];
        if (! assembly) {
            [self makeRoomForFriendNumber:friendNumber];
            assembly = [OCTMessageChunkAssembly new];
            assembly.friendNumber = friendNumber;
            assembly.count = count;
            assembly.chunks = [NSMutableDictionary new];
            assembly.fedMs = nowMs;
            self.assemblies[key] = assembly;
        }
        else if (assembly.count != count) {
            // Rule 2: the count is part of what the text is; a chunk that says otherwise is not of it.
            return nil;
        }

        // Rule 3: a text over its bytes, or over the bytes of all, is dropped whole: half of it is kept by nobody.
        if (assembly.bytes + chunkBytes > kOCTMessageChunkPayloadBytesMax
            || self.held + chunkBytes > kOCTMessageChunkHeldBytesMax) {
            [self dropKey:key];
            return nil;
        }

        assembly.fedMs = nowMs;
        if (assembly.chunks[@(index)] == nil) {
            assembly.chunks[@(index)] = [packet subdataWithRange:NSMakeRange(kOCTMessageChunkHeaderBytes, chunkBytes)];
            assembly.bytes += chunkBytes;
            self.held += chunkBytes;
        }
        if (assembly.chunks.count < assembly.count) {
            return nil;
        }

        [self dropKey:key];
        payload = [NSMutableData dataWithCapacity:assembly.bytes];
        for (NSUInteger i = 0; i < assembly.count; i++) {
            [payload appendData:assembly.chunks[@(i)]];
        }
    }

    return [OCTMessageChunks textOfPayload:payload messageId:messageId];
}

#pragma mark - Private, under the lock

/// Returns whether there was one to drop.
- (BOOL)dropKey:(nullable NSString *)key
{
    OCTMessageChunkAssembly *assembly = key ? self.assemblies[key] : nil;
    if (! assembly) {
        return NO;
    }
    self.held -= assembly.bytes;
    [self.assemblies removeObjectForKey:key];
    return YES;
}

- (void)dropIdleAtMs:(int64_t)nowMs
{
    for (NSString *key in [self.assemblies allKeys]) {
        if (nowMs - self.assemblies[key].fedMs > kOCTMessageChunkAssemblyIdleMs) {
            [self dropKey:key];
        }
    }
}

/// A new text pushes out the one fed longest ago: of its friend past their share, of its friend first past all.
- (void)makeRoomForFriendNumber:(uint32_t)friendNumber
{
    while ([self countOfFriendNumber:friendNumber] >= kOCTMessageChunkAssembliesPerFriend) {
        if (! [self dropKey:[self keyFedLongestAgoOfFriendNumber:@(friendNumber)]]) {
            break;
        }
    }
    while (self.assemblies.count >= kOCTMessageChunkAssembliesAll) {
        NSString *key = [self keyFedLongestAgoOfFriendNumber:@(friendNumber)] ?: [self keyFedLongestAgoOfFriendNumber:nil];
        if (! [self dropKey:key]) {
            break;
        }
    }
}

- (NSUInteger)countOfFriendNumber:(uint32_t)friendNumber
{
    NSUInteger count = 0;
    for (OCTMessageChunkAssembly *assembly in self.assemblies.allValues) {
        if (assembly.friendNumber == friendNumber) {
            count++;
        }
    }
    return count;
}

/// The key of the text fed longest ago, of `friendNumber` or, for nil, of anyone.
- (nullable NSString *)keyFedLongestAgoOfFriendNumber:(nullable NSNumber *)friendNumber
{
    NSString *found = nil;
    int64_t fedMs = INT64_MAX;
    for (NSString *key in self.assemblies) {
        OCTMessageChunkAssembly *assembly = self.assemblies[key];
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
