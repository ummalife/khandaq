// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupWholeMap.h"

const uint8_t kOCTGroupWholeMapPacketId = 0x6E;
const NSUInteger kOCTGroupWholeMapCountMin = 2;
const NSUInteger kOCTGroupWholeMapCountMax = 16;
const NSUInteger kOCTGroupWholeMapPartBytesMax = 1372;
const NSUInteger kOCTGroupWholeMapWholeBytesMax = 13660;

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

/// KHANDAQ (task 50, MSG-44): the red check of the map. Nothing is made or read yet.
@implementation OCTGroupWholeMap

+ (NSUInteger)lengthForCount:(NSUInteger)count
{
    return 0;
}

+ (nullable NSData *)signedBytesOfParts:(NSArray<NSData *> *)parts
{
    return nil;
}

+ (nullable NSData *)preimageWithGroupId:(NSData *)groupId authorKey:(NSData *)authorKey signedBytes:(NSData *)signedBytes
{
    return nil;
}

+ (nullable NSData *)packetWithSignedBytes:(NSData *)signedBytes signature:(NSData *)signature
{
    return nil;
}

+ (BOOL)isWholeMapPacket:(NSData *)data
{
    return NO;
}

+ (nullable OCTGroupWholeMapRead *)readPacket:(NSData *)data
{
    return nil;
}

+ (BOOL)map:(OCTGroupWholeMapRead *)map
    verifiesWithGroupId:(NSData *)groupId
              authorKey:(NSData *)authorKey
             signingKey:(NSData *)signingKey
{
    return NO;
}

@end
