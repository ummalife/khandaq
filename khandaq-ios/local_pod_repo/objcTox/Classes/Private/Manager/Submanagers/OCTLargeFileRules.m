// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTLargeFileRules.h"

#import <CommonCrypto/CommonDigest.h>

const uint64_t kOCTLargeFileCapBytes = 2147483648ULL;
const uint64_t kOCTLargeFileV1GroupCapBytes = 209715200ULL;
const uint32_t kOCTLargeFileChunkPayload = 36952;
const uint8_t kOCTLargeFileVersionV1 = 0x01;
const uint8_t kOCTLargeFileVersionV2 = 0x02;
const NSUInteger kOCTLargeFileBeginV2Length = 6 + 1 + 1 + 32 + 4 + 255 + 8 + 4 + 4 + 32 + 8;
const NSUInteger kOCTLargeFileNoticeHashLength = 8;
const int64_t kOCTLargeFileNoticeHoldMs = 10000;
const NSUInteger kOCTLargeFileNackRequests = 24;
const uint64_t kOCTLargeFileNackWindowMs = 600000;

static const uint8_t kOCTLargeFileMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTLargeFilePacketBegin = 0x12;
static const NSUInteger kOCTLargeFileNameField = 255;

@interface OCTLargeFileBeginV2 ()

@property (nonatomic, copy, readwrite) NSData *msgId;
@property (nonatomic, readwrite) uint32_t flags;
@property (nonatomic, copy, readwrite) NSString *name;
@property (nonatomic, readwrite) uint64_t sizeBytes;
@property (nonatomic, readwrite) uint32_t chunks;
@property (nonatomic, copy, readwrite) NSData *fileSha256;
@property (nonatomic, copy, readwrite) NSData *noticeHash;

@end

@implementation OCTLargeFileBeginV2
@end

/// The first `length` bytes of `bytes`, zero padded.
static void OCTLargeFilePut(uint8_t *out, NSData *bytes, NSUInteger length)
{
    memset(out, 0, length);
    memcpy(out, bytes.bytes, MIN(bytes.length, length));
}

static void OCTLargeFilePutU32(uint8_t *out, uint32_t value)
{
    out[0] = (uint8_t)(value >> 24);
    out[1] = (uint8_t)(value >> 16);
    out[2] = (uint8_t)(value >> 8);
    out[3] = (uint8_t)value;
}

static void OCTLargeFilePutU64(uint8_t *out, uint64_t value)
{
    OCTLargeFilePutU32(out, (uint32_t)(value >> 32));
    OCTLargeFilePutU32(out + 4, (uint32_t)value);
}

static uint32_t OCTLargeFileU32(const uint8_t *in)
{
    return ((uint32_t)in[0] << 24) | ((uint32_t)in[1] << 16) | ((uint32_t)in[2] << 8) | (uint32_t)in[3];
}

static uint64_t OCTLargeFileU64(const uint8_t *in)
{
    return ((uint64_t)OCTLargeFileU32(in) << 32) | (uint64_t)OCTLargeFileU32(in + 4);
}

@implementation OCTLargeFileNackWindow {
    NSMutableArray<NSNumber *> *_sentAtMs;
    uint64_t _windowStartMs;
}

- (instancetype)init
{
    self = [super init];
    if (self) {
        _sentAtMs = [NSMutableArray new];
    }
    return self;
}

- (void)progressAtMs:(uint64_t)atMs
{
    _windowStartMs = atMs;
    [_sentAtMs removeAllObjects];
}

- (BOOL)requestAtMs:(uint64_t)atMs
{
    const int64_t now = (int64_t)atMs;
    const int64_t start = (int64_t)_windowStartMs;
    const int64_t window = (int64_t)kOCTLargeFileNackWindowMs;
    NSIndexSet *gone = [_sentAtMs indexesOfObjectsPassingTest:^BOOL (NSNumber *sent, NSUInteger index, BOOL *stop) {
        const int64_t at = sent.longLongValue;
        return at < start || at <= now - window;
    }];
    [_sentAtMs removeObjectsAtIndexes:gone];
    if (_sentAtMs.count >= kOCTLargeFileNackRequests) {
        return NO;
    }
    [_sentAtMs addObject:@(now)];
    return YES;
}

@end

@implementation OCTLargeFileRules

+ (BOOL)withinCap:(uint64_t)sizeBytes
{
    return sizeBytes <= kOCTLargeFileCapBytes;
}

+ (uint64_t)chunksForSize:(uint64_t)sizeBytes
{
    return (sizeBytes + kOCTLargeFileChunkPayload - 1) / kOCTLargeFileChunkPayload;
}

+ (NSData *)noticeHashOfText:(NSString *)noticeText
{
    NSData *utf8 = [noticeText dataUsingEncoding:NSUTF8StringEncoding] ?: [NSData data];
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(utf8.bytes, (CC_LONG)utf8.length, digest);
    return [NSData dataWithBytes:digest length:kOCTLargeFileNoticeHashLength];
}

+ (NSData *)beginV2WithMsgId:(NSData *)msgId
                        name:(NSString *)name
                        size:(uint64_t)sizeBytes
                  fileSha256:(NSData *)fileSha256
                  noticeHash:(NSData *)noticeHash
                       flags:(uint32_t)flags
{
    NSMutableData *packet = [NSMutableData dataWithLength:kOCTLargeFileBeginV2Length];
    uint8_t *out = packet.mutableBytes;
    memcpy(out, kOCTLargeFileMagic, sizeof(kOCTLargeFileMagic));
    out[6] = kOCTLargeFileVersionV2;
    out[7] = kOCTLargeFilePacketBegin;
    OCTLargeFilePut(out + 8, msgId, 32);
    OCTLargeFilePutU32(out + 40, flags);
    OCTLargeFilePut(out + 44, [name dataUsingEncoding:NSUTF8StringEncoding] ?: [NSData data], kOCTLargeFileNameField);
    OCTLargeFilePutU64(out + 299, sizeBytes);
    OCTLargeFilePutU32(out + 307, kOCTLargeFileChunkPayload);
    OCTLargeFilePutU32(out + 311, (uint32_t)[self chunksForSize:sizeBytes]);
    OCTLargeFilePut(out + 315, fileSha256, 32);
    OCTLargeFilePut(out + 347, noticeHash, kOCTLargeFileNoticeHashLength);
    return [packet copy];
}

+ (nullable NSData *)sha256OfFileAtPath:(NSString *)path
{
    return [self sha256OfFileAtPath:path stop:nil];
}

+ (uint8_t)sendVersionOfSize:(uint64_t)sizeBytes v2SendOn:(BOOL)v2SendOn
{
    if (sizeBytes == 0 || sizeBytes > kOCTLargeFileCapBytes) {
        return 0;
    }
    if (sizeBytes <= kOCTLargeFileV1GroupCapBytes) {
        return kOCTLargeFileVersionV1;
    }
    return v2SendOn ? kOCTLargeFileVersionV2 : 0;
}

+ (nullable NSData *)sha256OfFileAtPath:(NSString *)path stop:(nullable BOOL (^)(void))stop
{
    NSFileHandle *handle = [NSFileHandle fileHandleForReadingAtPath:path];
    if (! handle) {
        return nil;
    }
    CC_SHA256_CTX context;
    CC_SHA256_Init(&context);
    while (YES) {
        @autoreleasepool {
            NSError *error = nil;
            NSData *piece = [handle readDataUpToLength:4 * 1024 * 1024 error:&error];
            if (error) {
                [handle closeFile];
                return nil;
            }
            if (piece.length == 0) {
                break;
            }
            if (stop && stop()) {
                [handle closeFile];
                return nil;
            }
            CC_SHA256_Update(&context, piece.bytes, (CC_LONG)piece.length);
        }
    }
    [handle closeFile];
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256_Final(digest, &context);
    return [NSData dataWithBytes:digest length:sizeof(digest)];
}

+ (nullable OCTLargeFileBeginV2 *)parseBeginV2:(NSData *)data
{
    if (data.length < kOCTLargeFileBeginV2Length) {
        return nil;
    }
    const uint8_t *in = data.bytes;
    if (memcmp(in, kOCTLargeFileMagic, sizeof(kOCTLargeFileMagic)) != 0 || in[6] != kOCTLargeFileVersionV2
        || in[7] != kOCTLargeFilePacketBegin) {
        return nil;
    }
    const uint64_t size = OCTLargeFileU64(in + 299);
    const uint32_t payload = OCTLargeFileU32(in + 307);
    const uint32_t count = OCTLargeFileU32(in + 311);
    if (size == 0 || size > kOCTLargeFileCapBytes || payload != kOCTLargeFileChunkPayload
        || (uint64_t)count != [self chunksForSize:size]) {
        return nil;
    }
    NSUInteger nameLength = 0;
    while (nameLength < kOCTLargeFileNameField && in[44 + nameLength] != 0) {
        nameLength++;
    }
    NSString *name = [[NSString alloc] initWithBytes:in + 44 length:nameLength encoding:NSUTF8StringEncoding];

    OCTLargeFileBeginV2 *begin = [OCTLargeFileBeginV2 new];
    begin.msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    begin.flags = OCTLargeFileU32(in + 40);
    begin.name = name ?: @"";
    begin.sizeBytes = size;
    begin.chunks = count;
    begin.fileSha256 = [data subdataWithRange:NSMakeRange(315, 32)];
    begin.noticeHash = [data subdataWithRange:NSMakeRange(347, kOCTLargeFileNoticeHashLength)];
    return begin;
}

@end
