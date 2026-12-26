// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeMap.h"
#import "OCTNgcHistSig.h"

const uint8_t kOCTGroupWholeMapPacketId = 0x6E;
const NSUInteger kOCTGroupWholeMapCountMin = 2;
const NSUInteger kOCTGroupWholeMapCountMax = 16;
const NSUInteger kOCTGroupWholeMapPartBytesMax = 1372;
const NSUInteger kOCTGroupWholeMapWholeBytesMax = 13660;

static const NSUInteger kHeadLength = 8;
/// The flags and the count, after the head; then the bytes of each part.
static const NSUInteger kLengthsAt = 10;
static const NSUInteger kShaLength = 32;
static const NSUInteger kKeyLength = 32;
static const char kDomain[] = "KQ-WHOLE-1";

@implementation OCTGroupWholeMapRead

- (instancetype)initWithLengths:(NSArray<NSNumber *> *)lengths
                            sha:(NSData *)sha
                    signedBytes:(NSData *)signedBytes
                      signature:(NSData *)signature
{
    self = [super init];
    if (self) {
        _lengths = [lengths copy];
        _sha = [sha copy];
        _signedBytes = [signedBytes copy];
        _signature = [signature copy];
    }
    return self;
}

@end

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3): the map 02 6E, as Android's GroupWholeMap makes and reads it.
@implementation OCTGroupWholeMap

+ (NSUInteger)lengthForCount:(NSUInteger)count
{
    return kLengthsAt + 2 * count + kShaLength + kOCTNgcHistSigSignatureSize;
}

+ (nullable NSData *)signedBytesOfParts:(NSArray<NSData *> *)parts
{
    if (parts.count < kOCTGroupWholeMapCountMin || parts.count > kOCTGroupWholeMapCountMax) {
        return nil;
    }
    NSUInteger all = 0;
    NSMutableData *joined = [NSMutableData new];
    NSMutableData *signedBytes = [NSMutableData new];
    const uint8_t flagsAndCount[2] = {0, (uint8_t)parts.count};
    [signedBytes appendBytes:flagsAndCount length:sizeof(flagsAndCount)];
    for (NSData *part in parts) {
        if (part.length < 1 || part.length > kOCTGroupWholeMapPartBytesMax) {
            return nil;
        }
        all += part.length;
        const uint8_t length[2] = {(uint8_t)(part.length >> 8), (uint8_t)(part.length & 0xFF)};
        [signedBytes appendBytes:length length:sizeof(length)];
        [joined appendData:part];
    }
    NSData *sha = all <= kOCTGroupWholeMapWholeBytesMax ? OCTNgcHistSigSha256(joined) : nil;
    if (sha.length != kShaLength) {
        return nil;
    }
    [signedBytes appendData:sha];
    return signedBytes;
}

+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId
                               authorKey:(NSData *)authorKey
                             signedBytes:(NSData *)signedBytes
{
    if (groupId.length != kKeyLength || authorKey.length != kKeyLength || ! signedBytes) {
        return nil;
    }
    NSMutableData *preimage = [NSMutableData dataWithBytes:kDomain length:strlen(kDomain)];
    [preimage appendData:groupId];
    [preimage appendData:authorKey];
    [preimage appendData:signedBytes];
    return preimage;
}

+ (nullable NSData *)packetWithSignedBytes:(NSData *)signedBytes signature:(NSData *)signature
{
    if (signedBytes.length < 2 || signature.length != kOCTNgcHistSigSignatureSize) {
        return nil;
    }
    const NSUInteger count = ((const uint8_t *)signedBytes.bytes)[1];
    if (signedBytes.length != 2 + 2 * count + kShaLength) {
        return nil;
    }
    const uint8_t head[8] = {
        0x66, 0x77, 0x88, 0x11, 0x34, 0x35, kOCTNgcHistSigVersionSigned, kOCTGroupWholeMapPacketId,
    };
    NSMutableData *packet = [NSMutableData dataWithCapacity:[self lengthForCount:count]];
    [packet appendBytes:head length:sizeof(head)];
    [packet appendData:signedBytes];
    [packet appendData:signature];
    return packet;
}

+ (BOOL)isWholeMapPacket:(NSData *)data
{
    return OCTNgcHistSigIsSignedPacket(data.bytes, (NSInteger)data.length, kOCTGroupWholeMapPacketId);
}

+ (nullable OCTGroupWholeMapRead *)readPacket:(NSData *)data
{
    if (! [self isWholeMapPacket:data] || data.length < kLengthsAt) {
        return nil;
    }
    const uint8_t *bytes = data.bytes;
    const NSUInteger count = bytes[kHeadLength + 1];
    if (bytes[kHeadLength] != 0 || count < kOCTGroupWholeMapCountMin || count > kOCTGroupWholeMapCountMax ||
        data.length != [self lengthForCount:count]) {
        return nil;
    }
    NSMutableArray<NSNumber *> *lengths = [NSMutableArray arrayWithCapacity:count];
    NSUInteger all = 0;
    for (NSUInteger i = 0; i < count; i++) {
        const NSUInteger length = ((NSUInteger)bytes[kLengthsAt + 2 * i] << 8) | bytes[kLengthsAt + 2 * i + 1];
        if (length < 1 || length > kOCTGroupWholeMapPartBytesMax) {
            return nil;
        }
        all += length;
        [lengths addObject:@(length)];
    }
    if (all > kOCTGroupWholeMapWholeBytesMax) {
        return nil;
    }
    const NSUInteger shaAt = kLengthsAt + 2 * count;
    const NSUInteger signatureAt = shaAt + kShaLength;
    return [[OCTGroupWholeMapRead alloc]
        initWithLengths:lengths
                    sha:[data subdataWithRange:NSMakeRange(shaAt, kShaLength)]
            signedBytes:[data subdataWithRange:NSMakeRange(kHeadLength, signatureAt - kHeadLength)]
              signature:[data subdataWithRange:NSMakeRange(signatureAt, data.length - signatureAt)]];
}

+ (BOOL)map:(OCTGroupWholeMapRead *)map
    verifiesWithGroupId:(NSData *)groupId
              authorKey:(NSData *)authorKey
             signingKey:(NSData *)signingKey
{
    NSData *preimage = map ? [self preimageWithGroupId:groupId authorKey:authorKey signedBytes:map.signedBytes] : nil;
    return preimage != nil && OCTNgcHistSigVerify(preimage, map.signature, signingKey);
}

+ (BOOL)admits:(nullable OCTGroupWholeMapRead *)map
       groupId:(nullable NSData *)groupId
     authorKey:(nullable NSData *)authorKey
    signingKey:(nullable NSData *)signingKey
{
    if (map == nil) {
        return NO;
    }
    if (signingKey == nil) {
        return YES;
    }
    return groupId != nil && authorKey != nil
           && [self map:map verifiesWithGroupId:groupId authorKey:authorKey signingKey:signingKey];
}

@end
