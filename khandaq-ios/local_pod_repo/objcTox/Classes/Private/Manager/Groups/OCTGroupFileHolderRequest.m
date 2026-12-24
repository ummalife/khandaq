// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupFileHolderRequest.h"

const uint8_t kOCTGroupFileHolderRequestPacketId = 0x54;
const NSUInteger kOCTGroupFileHolderRequestHeaderLength = 44;
const NSUInteger kOCTGroupFileHolderRequestListedMost = 256;

static const uint8_t kOCTGroupFileHolderRequestMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTGroupFileHolderRequestVersion = 0x02;
static const NSUInteger kAtFileId = 8;
static const NSUInteger kAtCount = 40;
static const NSUInteger kFileIdLength = 32;
static const NSUInteger kChunkLength = 4;

static uint32_t OCTGroupFileHolderRequestU32(const uint8_t *bytes)
{
    return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) | ((uint32_t)bytes[2] << 8) | (uint32_t)bytes[3];
}

static void OCTGroupFileHolderRequestPutU32(uint8_t *out, uint32_t value)
{
    out[0] = (uint8_t)(value >> 24);
    out[1] = (uint8_t)(value >> 16);
    out[2] = (uint8_t)(value >> 8);
    out[3] = (uint8_t)value;
}

@implementation OCTGroupFileHolderRequest

+ (nullable NSData *)packetWithFileId:(NSData *)fileId chunks:(NSArray<NSNumber *> *)chunks
{
    if (fileId.length != kFileIdLength || chunks == nil || chunks.count > kOCTGroupFileHolderRequestListedMost) {
        return nil;
    }
    NSMutableData *packet = [NSMutableData dataWithLength:kOCTGroupFileHolderRequestHeaderLength
                                                          + kChunkLength * chunks.count];
    uint8_t *out = packet.mutableBytes;
    memcpy(out, kOCTGroupFileHolderRequestMagic, sizeof(kOCTGroupFileHolderRequestMagic));
    out[6] = kOCTGroupFileHolderRequestVersion;
    out[7] = kOCTGroupFileHolderRequestPacketId;
    memcpy(out + kAtFileId, fileId.bytes, kFileIdLength);
    OCTGroupFileHolderRequestPutU32(out + kAtCount, (uint32_t)chunks.count);
    NSUInteger at = kOCTGroupFileHolderRequestHeaderLength;
    for (NSNumber *chunk in chunks) {
        const long long index = chunk.longLongValue;
        if (index < 0 || index > (long long)UINT32_MAX) {
            return nil;
        }
        OCTGroupFileHolderRequestPutU32(out + at, (uint32_t)index);
        at += kChunkLength;
    }
    return packet;
}

+ (BOOL)isHolderRequestPacket:(NSData *)data
{
    if (data.length < 8) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    return memcmp(bytes, kOCTGroupFileHolderRequestMagic, sizeof(kOCTGroupFileHolderRequestMagic)) == 0
           && bytes[6] == kOCTGroupFileHolderRequestVersion && bytes[7] == kOCTGroupFileHolderRequestPacketId;
}

+ (nullable NSData *)fileIdOfPacket:(NSData *)data
{
    if (! [self isHolderRequestPacket:data] || data.length < kOCTGroupFileHolderRequestHeaderLength) {
        return nil;
    }
    return [data subdataWithRange:NSMakeRange(kAtFileId, kFileIdLength)];
}

+ (nullable NSIndexSet *)readPacket:(NSData *)data totalChunks:(NSUInteger)totalChunks
{
    if (! [self isHolderRequestPacket:data] || data.length < kOCTGroupFileHolderRequestHeaderLength) {
        return nil;
    }
    const uint8_t *bytes = data.bytes;
    const uint64_t count = OCTGroupFileHolderRequestU32(bytes + kAtCount);
    if (count > kOCTGroupFileHolderRequestListedMost
        || (uint64_t)data.length != kOCTGroupFileHolderRequestHeaderLength + kChunkLength * count) {
        return nil;
    }
    NSMutableIndexSet *listed = [NSMutableIndexSet indexSet];
    if (count == 0) {
        return listed;
    }
    for (uint64_t k = 0; k < count; k++) {
        const uint32_t chunk = OCTGroupFileHolderRequestU32(bytes + kOCTGroupFileHolderRequestHeaderLength + kChunkLength * k);
        if ((uint64_t)chunk < (uint64_t)totalChunks) {
            [listed addIndex:(NSUInteger)chunk];
        }
    }
    return listed.count > 0 ? listed : nil;
}

@end
