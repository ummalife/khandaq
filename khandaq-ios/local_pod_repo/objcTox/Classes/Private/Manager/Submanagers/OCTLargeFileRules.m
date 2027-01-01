// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTLargeFileRules.h"
#import "OCTBeginCaption.h"

#import <CommonCrypto/CommonDigest.h>
#import <AVFoundation/AVFoundation.h>
#import <ImageIO/ImageIO.h>
#import <MobileCoreServices/MobileCoreServices.h>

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
const uint64_t kOCTLargeFileEarlierAndroidRefusesFromBytes = 209715200ULL;
const int64_t kOCTLargeFileTheirLimitCancelMs = 10000;
const uint8_t kOCTLargeFileStopPacketId = 0x15;
const NSUInteger kOCTLargeFileStopLength = 6 + 1 + 1 + 32;
// KHANDAQ (MED-16): the least a file needs free over its size (freeSpaceNeededForSize:).
static const uint64_t kOCTLargeFileSpaceMarginMinBytes = 100000000ULL;

static const uint8_t kOCTLargeFileMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTLargeFilePacketBegin = 0x12;
static const NSUInteger kOCTLargeFileNameField = 255;
// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of one packet, where created stands in it and in a BEGIN of
// v1, and the bytes before the file's in the one and before the tail in the other.
static const uint8_t kOCTLargeFilePacketSingle = 0x11;
static const NSUInteger kOCTLargeFileCreatedOffset = 6 + 1 + 1 + 32;
static const NSUInteger kOCTLargeFileSingleHeader = kOCTLargeFileCreatedOffset + 4 + kOCTLargeFileNameField;
static const NSUInteger kOCTLargeFileBeginV1Bytes = kOCTLargeFileSingleHeader + 8 + 4 + 4;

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

+ (BOOL)cancelledByTheirLimitOfSize:(uint64_t)sizeBytes
                           accepted:(BOOL)accepted
                      positionBytes:(uint64_t)positionBytes
                        offeredAtMs:(int64_t)offeredAtMs
                              nowMs:(int64_t)nowMs
{
    return sizeBytes >= kOCTLargeFileEarlierAndroidRefusesFromBytes && ! accepted && positionBytes == 0
           && offeredAtMs > 0 && nowMs >= offeredAtMs && nowMs - offeredAtMs <= kOCTLargeFileTheirLimitCancelMs;
}

+ (uint64_t)chunksForSize:(uint64_t)sizeBytes
{
    return (sizeBytes + kOCTLargeFileChunkPayload - 1) / kOCTLargeFileChunkPayload;
}

+ (uint64_t)freeSpaceNeededForSize:(uint64_t)sizeBytes
{
    // 5 % rounded down, sizeBytes * 5 / 100, without the product overflowing.
    const uint64_t fivePercent = sizeBytes / 100 * 5 + sizeBytes % 100 * 5 / 100;
    const uint64_t margin = MAX(fivePercent, kOCTLargeFileSpaceMarginMinBytes);
    return sizeBytes > UINT64_MAX - margin ? UINT64_MAX : sizeBytes + margin;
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

+ (uint32_t)createdOfSentMs:(int64_t)sentMs
{
    if (sentMs < 0 || sentMs / 1000 > (int64_t)UINT32_MAX) {
        return 0;
    }
    return (uint32_t)(sentMs / 1000);
}

+ (int64_t)createdSentMsOfPacket:(NSData *)packet
{
    if (packet.length < 8) {
        return 0;
    }
    const uint8_t *in = packet.bytes;
    if (memcmp(in, kOCTLargeFileMagic, sizeof(kOCTLargeFileMagic)) != 0 || in[6] != kOCTLargeFileVersionV1) {
        return 0;
    }
    const BOOL single = in[7] == kOCTLargeFilePacketSingle && packet.length > kOCTLargeFileSingleHeader;
    const BOOL begin = in[7] == kOCTLargeFilePacketBegin && packet.length >= kOCTLargeFileBeginV1Bytes;
    if (! single && ! begin) {
        return 0;
    }
    return (int64_t)OCTLargeFileU32(in + kOCTLargeFileCreatedOffset) * 1000;
}

+ (nullable NSData *)stopPacketWithVersion:(uint8_t)version msgId:(NSData *)msgId
{
    if ((version != kOCTLargeFileVersionV1 && version != kOCTLargeFileVersionV2) || msgId.length != 32) {
        return nil;
    }
    NSMutableData *stop = [NSMutableData dataWithLength:kOCTLargeFileStopLength];
    uint8_t *out = stop.mutableBytes;
    memcpy(out, kOCTLargeFileMagic, sizeof(kOCTLargeFileMagic));
    out[6] = version;
    out[7] = kOCTLargeFileStopPacketId;
    memcpy(out + 8, msgId.bytes, 32);
    return [stop copy];
}

+ (nullable NSData *)fileIdOfStopPacket:(NSData *)packet
{
    if (packet.length != kOCTLargeFileStopLength) {
        return nil;
    }
    const uint8_t *in = packet.bytes;
    if (memcmp(in, kOCTLargeFileMagic, sizeof(kOCTLargeFileMagic)) != 0
        || (in[6] != kOCTLargeFileVersionV1 && in[6] != kOCTLargeFileVersionV2) || in[7] != kOCTLargeFileStopPacketId) {
        return nil;
    }
    return [packet subdataWithRange:NSMakeRange(8, 32)];
}

@end


#pragma mark - KHANDAQ (task 24, D1): the tail of a BEGIN of v1

static const NSUInteger kOCTBeginV1Length = 315;
static const NSUInteger kOCTTailHeader = 15;
static const NSUInteger kOCTPosterMaxBytes = 12288;
static const NSUInteger kOCTPosterMaxSide = 160;
static const NSUInteger kOCTTailsKept = 512;
static const uint8_t kOCTFileMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};

@interface OCTBeginTail ()
@property (assign, nonatomic, readwrite) OCTBeginTailKind kind;
@property (assign, nonatomic, readwrite) NSInteger width;
@property (assign, nonatomic, readwrite) NSInteger height;
@property (assign, nonatomic, readwrite) uint32_t durationMs;
@property (copy, nonatomic, readwrite, nullable) NSData *poster;
@end

@implementation OCTBeginTail

+ (NSUInteger)beginV1Length
{
    return kOCTBeginV1Length;
}

+ (NSUInteger)posterMaxBytes
{
    return kOCTPosterMaxBytes;
}

+ (NSUInteger)posterMaxSide
{
    return kOCTPosterMaxSide;
}

static uint16_t OCTTailU16(const uint8_t *p)
{
    return (uint16_t)((p[0] << 8) | p[1]);
}

static uint32_t OCTTailU32(const uint8_t *p)
{
    return ((uint32_t)p[0] << 24) | ((uint32_t)p[1] << 16) | ((uint32_t)p[2] << 8) | (uint32_t)p[3];
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 3 and 4): whether the 32 bytes of the id of a file named name are
/// a circle's tag: an .mp4 whose id starts with "KQV" and version 1, its length 1 to 60 s and its side 1 to 2160; its
/// length and side then.
static BOOL OCTTailCircle(NSString *name, const uint8_t *fileId, uint32_t *lengthMs, NSInteger *side)
{
    if (![[name lowercaseString] hasSuffix:@".mp4"] || fileId[0] != 0x4B || fileId[1] != 0x51 || fileId[2] != 0x56
        || fileId[3] != 0x01) {
        return NO;
    }
    const uint32_t length = OCTTailU32(fileId + 4);
    const NSInteger sides = OCTTailU16(fileId + 8);
    if (length < 1000 || length > 60000 || sides < 1 || sides > 2160) {
        return NO;
    }
    *lengthMs = length;
    *side = sides;
    return YES;
}

/// KHANDAQ (task 47): whether a frame is nearly one colour, as the app's ChatFileMediaLoader.isBlank says
/// (docs/LARGE-FILES.md section 11.1): the spread of 0.299 R + 0.587 G + 0.114 B over a copy of it 32 pixels a side in
/// sRGB, each pixel of the copy the mean of its part of the frame, is under 6 of 255. A frame no copy of which can be
/// drawn is taken as it is.
static BOOL OCTTailFrameBlank(CGImageRef frame)
{
    enum { side = 32 };
    uint8_t pixels[side * side * 4];
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    if (space == NULL) {
        return NO;
    }
    CGContextRef context = CGBitmapContextCreate(pixels, side, side, 8, side * 4, space,
                                                 (CGBitmapInfo)kCGImageAlphaNoneSkipLast);
    CGColorSpaceRelease(space);
    if (context == NULL) {
        return NO;
    }
    CGContextSetInterpolationQuality(context, kCGInterpolationMedium);
    CGContextDrawImage(context, CGRectMake(0, 0, side, side), frame);
    CGContextRelease(context);
    double sum = 0;
    double squares = 0;
    for (NSUInteger at = 0; at < sizeof(pixels); at += 4) {
        const double brightness = 0.299 * pixels[at] + 0.587 * pixels[at + 1] + 0.114 * pixels[at + 2];
        sum += brightness;
        squares += brightness * brightness;
    }
    const double count = side * side;
    const double mean = sum / count;
    return sqrt(MAX(0.0, squares / count - mean * mean)) < 6;
}

/// KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): the cover of a circle lengthMs long, as the app shows it: the
/// frame a second in, or its middle when it is shorter than two seconds, decoded exactly there; its first frame when
/// that one is blank or cannot be read, or the length is not known; the blank one when the first frame cannot be read
/// either. A camera that has only just started gives the first frames of a circle dark. The caller releases it.
static CGImageRef OCTTailCoverCopy(AVAssetImageGenerator *generator, uint32_t lengthMs)
{
    const uint32_t atMs = MIN(1000u, lengthMs / 2);
    CGImageRef cover = NULL;
    if (atMs > 0) {
        generator.requestedTimeToleranceBefore = kCMTimeZero;
        generator.requestedTimeToleranceAfter = kCMTimeZero;
        cover = [generator copyCGImageAtTime:CMTimeMake(atMs, 1000) actualTime:NULL error:NULL];
        if (cover != NULL && !OCTTailFrameBlank(cover)) {
            return cover;
        }
    }
    generator.requestedTimeToleranceBefore = kCMTimePositiveInfinity;
    generator.requestedTimeToleranceAfter = kCMTimePositiveInfinity;
    CGImageRef first = [generator copyCGImageAtTime:kCMTimeZero actualTime:NULL error:NULL];
    if (first == NULL) {
        return cover;
    }
    if (cover != NULL) {
        CGImageRelease(cover);
    }
    return first;
}

/// The kind of a file by the letters after the last dot of its name (docs/LARGE-FILES.md 11.1, vectors fileKind).
static NSInteger OCTTailKindOfName(NSString *name)
{
    NSString *trimmed = [name stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    NSRange dot = [trimmed rangeOfString:@"." options:NSBackwardsSearch];
    if (dot.location == NSNotFound || dot.location == 0) {
        return 0;
    }
    NSString *ext = [[trimmed substringFromIndex:dot.location + 1] lowercaseString];
    // KHANDAQ (12.12.2026): avif too, as the vectors say; whether it is drawn is the app's (LargeFileRules.swift).
    if ([@[@"jpg", @"jpeg", @"png", @"gif", @"webp", @"heic", @"heif", @"avif"] containsObject:ext]) {
        return OCTBeginTailKindPhoto;
    }
    if ([@[@"mp4", @"mov", @"m4v", @"3gp", @"3gpp", @"webm", @"mkv", @"avi"] containsObject:ext]) {
        return OCTBeginTailKindVideo;
    }
    return 0;
}

+ (nullable NSData *)writeKind:(OCTBeginTailKind)kind
                         width:(NSInteger)width
                        height:(NSInteger)height
                    durationMs:(uint32_t)durationMs
                        poster:(nullable NSData *)poster
{
    if ((kind != OCTBeginTailKindPhoto && kind != OCTBeginTailKindVideo) || poster.length > kOCTPosterMaxBytes
        || (kind == OCTBeginTailKindPhoto && durationMs != 0)) {
        return nil;
    }
    if ((width == 0) != (height == 0) || width < 0 || height < 0 || width > 0xFFFF || height > 0xFFFF) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithCapacity:kOCTTailHeader + poster.length];
    const uint8_t head[] = {
        0x4B, 0x51, 0x4D, 0x01, (uint8_t)kind,
        (uint8_t)(width >> 8), (uint8_t)width, (uint8_t)(height >> 8), (uint8_t)height,
        (uint8_t)(durationMs >> 24), (uint8_t)(durationMs >> 16), (uint8_t)(durationMs >> 8), (uint8_t)durationMs,
        (uint8_t)(poster.length >> 8), (uint8_t)poster.length,
    };
    [out appendBytes:head length:sizeof(head)];
    if (poster.length > 0) {
        [out appendData:poster];
    }
    return out;
}

+ (nullable NSData *)writeKind:(NSInteger)kind
                         width:(NSInteger)width
                        height:(NSInteger)height
                    durationMs:(uint32_t)durationMs
                        poster:(nullable NSData *)poster
                        fields:(nullable NSData *)fields
{
    const BOOL picture = kind == OCTBeginTailKindPhoto || kind == OCTBeginTailKindVideo;
    if (fields == nil) {
        return picture ? [self writeKind:(OCTBeginTailKind)kind width:width height:height durationMs:durationMs
                                  poster:poster]
                       : nil;
    }
    NSData *head = nil;
    if (kind == kOCTBeginTailKindNone) {
        if (width != 0 || height != 0 || durationMs != 0 || poster.length > 0) {
            return nil;
        }
        const uint8_t none[] = {0x4B, 0x51, 0x4D, 0x01, kOCTBeginTailKindNone, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        head = [NSData dataWithBytes:none length:sizeof(none)];
    }
    else if (picture) {
        head = [self writeKind:(OCTBeginTailKind)kind width:width height:height durationMs:durationMs poster:poster];
    }
    if (head == nil || head.length + fields.length > kOCTBeginTailMostBytes) {
        return nil;
    }
    NSMutableData *tail = [head mutableCopy];
    [tail appendData:fields];
    return tail;
}

+ (nullable OCTBeginTail *)readBegin:(NSData *)begin
{
    const uint8_t *p = begin.bytes;
    if (begin.length <= kOCTBeginV1Length || memcmp(p, kOCTFileMagic, 6) != 0 || p[6] != 0x01 || p[7] != 0x12) {
        return nil;
    }
    const uint8_t *t = p + kOCTBeginV1Length;
    const NSUInteger size = begin.length - kOCTBeginV1Length;
    if (size < kOCTTailHeader || t[0] != 0x4B || t[1] != 0x51 || t[2] != 0x4D || t[3] != 0x01) {
        return nil;
    }
    if (t[4] != OCTBeginTailKindPhoto && t[4] != OCTBeginTailKindVideo) {
        return nil;
    }
    const NSInteger width = OCTTailU16(t + 5);
    const NSInteger height = OCTTailU16(t + 7);
    const uint32_t durationMs = OCTTailU32(t + 9);
    const NSUInteger posterLength = OCTTailU16(t + 13);
    if ((width == 0) != (height == 0) || (t[4] == OCTBeginTailKindPhoto && durationMs != 0)) {
        return nil;
    }
    if (posterLength > kOCTPosterMaxBytes || kOCTTailHeader + posterLength > size) {
        return nil;
    }
    OCTBeginTail *tail = [OCTBeginTail new];
    tail.kind = (OCTBeginTailKind)t[4];
    tail.width = width;
    tail.height = height;
    tail.durationMs = durationMs;
    NSData *poster = [begin subdataWithRange:NSMakeRange(kOCTBeginV1Length + kOCTTailHeader, posterLength)];
    tail.poster = (posterLength > 0 && [self posterDrawn:poster]) ? poster : nil;
    return tail;
}

+ (nullable OCTBeginTail *)tailOfBegin:(NSData *)begin
{
    OCTBeginTail *tail = [self readBegin:begin];
    if (tail == nil) {
        return nil;
    }
    const uint8_t *p = begin.bytes;
    NSUInteger end = 44;
    while (end < 44 + 255 && p[end] != 0) {
        end++;
    }
    NSString *name = [[NSString alloc] initWithBytes:p + 44 length:end - 44 encoding:NSUTF8StringEncoding] ?: @"";
    if (OCTTailKindOfName(name) != tail.kind) {
        return nil;
    }
    uint32_t lengthMs = 0;
    NSInteger side = 0;
    if (OCTTailCircle(name, p + 8, &lengthMs, &side)
        && (tail.durationMs != lengthMs || tail.width != side || tail.height != side)) {
        return nil;
    }
    return tail;
}

+ (nullable OCTBeginTail *)tailOfRecordWithFileId:(NSData *)fileId name:(NSData *)name tail:(NSData *)tail
{
    if (fileId.length != 32 || name.length > 255 || tail.length == 0) {
        return nil;
    }
    // The BEGIN the record stands for: the id at 8 and the name at 44 are all tail(begin:) reads of its 315 bytes.
    NSMutableData *begin = [NSMutableData dataWithLength:kOCTBeginV1Length];
    uint8_t *p = begin.mutableBytes;
    memcpy(p, kOCTFileMagic, sizeof(kOCTFileMagic));
    p[6] = 0x01;
    p[7] = 0x12;
    memcpy(p + 8, fileId.bytes, 32);
    if (name.length > 0) {
        memcpy(p + 44, name.bytes, name.length);
    }
    [begin appendData:tail];
    return [self tailOfBegin:begin];
}

+ (CGSize)jpegSides:(NSData *)data
{
    const uint8_t *p = data.bytes;
    NSUInteger i = 2;
    while (i + 9 <= data.length) {
        if (p[i] != 0xFF) {
            return CGSizeZero;
        }
        const uint8_t marker = p[i + 1];
        const NSUInteger length = OCTTailU16(p + i + 2);
        if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2) {
            return CGSizeMake(OCTTailU16(p + i + 7), OCTTailU16(p + i + 5));
        }
        if (marker == 0xDA) {
            return CGSizeZero;
        }
        i += 2 + length;
    }
    return CGSizeZero;
}

+ (NSArray<NSString *> *)jpegMarkers:(NSData *)data
{
    const uint8_t *d = data.bytes;
    const NSUInteger n = data.length;
    if (n < 2 || d[0] != 0xFF || d[1] != 0xD8) {
        return @[@"NOT-JPEG"];
    }
    NSDictionary<NSNumber *, NSString *> *names = @{@0xD8: @"SOI", @0xD9: @"EOI", @0xDA: @"SOS", @0xDB: @"DQT",
                                                   @0xC4: @"DHT", @0xDD: @"DRI", @0xFE: @"COM", @0xC0: @"SOF0",
                                                   @0xC1: @"SOF1", @0xC2: @"SOF2"};
    NSMutableArray<NSString *> *out = [NSMutableArray new];
    NSUInteger i = 0;
    while (i + 1 < n) {
        if (d[i] != 0xFF) {
            i++;
            continue;
        }
        const uint8_t marker = d[i + 1];
        if (marker == 0x00 || marker == 0xFF || (marker >= 0xD0 && marker <= 0xD7)) {
            i += (marker == 0xFF) ? 1 : 2;
            continue;
        }
        NSString *name = names[@(marker)];
        if (name == nil) {
            name = (marker >= 0xE0 && marker <= 0xEF) ? [NSString stringWithFormat:@"APP%d", marker - 0xE0]
                                                       : [NSString stringWithFormat:@"0x%02X", marker];
        }
        [out addObject:name];
        if (marker == 0xD8 || marker == 0xD9) {
            i += 2;
            if (marker == 0xD9) {
                break;
            }
            continue;
        }
        if (i + 4 > n) {
            break;
        }
        const NSUInteger length = OCTTailU16(d + i + 2);
        if (marker == 0xDA) {
            i += 2 + length;
            while (i + 1 < n && !(d[i] == 0xFF && d[i + 1] != 0x00 && !(d[i + 1] >= 0xD0 && d[i + 1] <= 0xD7))) {
                i++;
            }
            continue;
        }
        if (marker == 0xE0 && (i + 9 > n || memcmp(d + i + 4, "JFIF\0", 5) != 0)) {
            out[out.count - 1] = @"APP0-NOT-JFIF";
        }
        i += 2 + length;
    }
    return out;
}

+ (BOOL)posterDrawn:(nullable NSData *)data
{
    if (data.length < 4) {
        return NO;
    }
    NSArray<NSString *> *markers = [self jpegMarkers:data];
    NSSet<NSString *> *allowed = [NSSet setWithArray:@[@"SOI", @"APP0", @"DQT", @"SOF0", @"SOF1", @"SOF2", @"DHT",
                                                       @"DRI", @"SOS", @"EOI"]];
    if (![markers.lastObject isEqualToString:@"EOI"]) {
        return NO;
    }
    for (NSString *marker in markers) {
        if (![allowed containsObject:marker]) {
            return NO;
        }
    }
    const CGSize sides = [self jpegSides:data];
    return sides.width >= 1 && sides.height >= 1 && sides.width <= kOCTPosterMaxSide
           && sides.height <= kOCTPosterMaxSide;
}

/// The JPEG with every APPn but a JFIF APP0 and every comment taken out (an encoder may add EXIF or a profile).
static NSData *OCTTailCleanJpeg(NSData *data)
{
    const uint8_t *d = data.bytes;
    const NSUInteger n = data.length;
    if (n < 4 || d[0] != 0xFF || d[1] != 0xD8) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithBytes:d length:2];
    NSUInteger i = 2;
    while (i + 4 <= n && d[i] == 0xFF) {
        const uint8_t marker = d[i + 1];
        const NSUInteger length = OCTTailU16(d + i + 2);
        if (marker == 0xDA) {
            [out appendBytes:d + i length:n - i];
            return out;
        }
        if (i + 2 + length > n) {
            return nil;
        }
        const BOOL jfif = marker == 0xE0 && length >= 7 && memcmp(d + i + 4, "JFIF\0", 5) == 0;
        const BOOL drop = marker == 0xFE || (marker >= 0xE0 && marker <= 0xEF && !jfif);
        if (!drop) {
            [out appendBytes:d + i length:2 + length];
        }
        i += 2 + length;
    }
    return nil;
}

+ (nullable NSData *)posterOfImage:(CGImageRef)image
{
    return [self posterOfImage:image maxBytes:kOCTPosterMaxBytes];
}

+ (nullable NSData *)posterOfImage:(CGImageRef)image maxBytes:(NSUInteger)maxBytes
{
    if (image == NULL || CGImageGetWidth(image) < 1 || CGImageGetHeight(image) < 1 || maxBytes < 1) {
        return nil;
    }
    const size_t width = CGImageGetWidth(image);
    const size_t height = CGImageGetHeight(image);
    const double scale = MIN(1.0, (double)kOCTPosterMaxSide / MAX(width, height));
    const size_t w = MAX((size_t)1, (size_t)lround(width * scale));
    const size_t h = MAX((size_t)1, (size_t)lround(height * scale));
    CGColorSpaceRef space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    CGContextRef context = CGBitmapContextCreate(NULL, w, h, 8, 0, space,
                                                 kCGImageAlphaNoneSkipLast | kCGBitmapByteOrder32Big);
    CGColorSpaceRelease(space);
    if (context == NULL) {
        return nil;
    }
    CGContextSetInterpolationQuality(context, kCGInterpolationHigh);
    CGContextDrawImage(context, CGRectMake(0, 0, w, h), image);
    CGImageRef small = CGBitmapContextCreateImage(context);
    CGContextRelease(context);
    if (small == NULL) {
        return nil;
    }
    NSData *result = nil;
    for (NSNumber *quality in @[@0.8, @0.7, @0.6, @0.5, @0.4, @0.3]) {
        NSMutableData *bytes = [NSMutableData new];
        CGImageDestinationRef destination =
            CGImageDestinationCreateWithData((__bridge CFMutableDataRef)bytes, kUTTypeJPEG, 1, NULL);
        if (destination == NULL) {
            break;
        }
        NSDictionary *settings = @{(id)kCGImageDestinationLossyCompressionQuality: quality};
        CGImageDestinationAddImage(destination, small, (__bridge CFDictionaryRef)settings);
        const BOOL written = CGImageDestinationFinalize(destination);
        CFRelease(destination);
        NSData *clean = written ? OCTTailCleanJpeg(bytes) : nil;
        if (clean.length > 0 && clean.length <= MIN(maxBytes, kOCTPosterMaxBytes) && [self posterDrawn:clean]) {
            result = clean;
            break;
        }
    }
    CGImageRelease(small);
    return result;
}

+ (nullable NSData *)tailOfFileAtPath:(NSString *)path name:(NSString *)name
{
    return [self tailOfFileAtPath:path name:name fileId:nil];
}

+ (nullable NSData *)tailOfFileAtPath:(NSString *)path
                                 name:(NSString *)name
                               fileId:(nullable NSData *)fileId
{
    return [self tailOfFileAtPath:path name:name fileId:fileId posterMaxBytes:kOCTPosterMaxBytes];
}

+ (nullable NSData *)tailOfFileAtPath:(NSString *)path
                                 name:(NSString *)name
                               fileId:(nullable NSData *)fileId
                       posterMaxBytes:(NSUInteger)posterMaxBytes
{
    const NSInteger kind = OCTTailKindOfName(name);
    NSURL *url = [NSURL fileURLWithPath:path];
    if (kind == OCTBeginTailKindPhoto) {
        CGImageSourceRef source = CGImageSourceCreateWithURL((__bridge CFURLRef)url, NULL);
        if (source == NULL) {
            return nil;
        }
        NSDictionary *properties = CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(source, 0, NULL));
        NSInteger width = [properties[(id)kCGImagePropertyPixelWidth] integerValue];
        NSInteger height = [properties[(id)kCGImagePropertyPixelHeight] integerValue];
        const NSInteger orientation = [properties[(id)kCGImagePropertyOrientation] integerValue];
        if (orientation >= 5 && orientation <= 8) {
            const NSInteger turned = width;
            width = height;
            height = turned;
        }
        NSDictionary *options = @{(id)kCGImageSourceCreateThumbnailFromImageAlways: @YES,
                                  (id)kCGImageSourceCreateThumbnailWithTransform: @YES,
                                  (id)kCGImageSourceThumbnailMaxPixelSize: @(kOCTPosterMaxSide)};
        CGImageRef thumb = CGImageSourceCreateThumbnailAtIndex(source, 0, (__bridge CFDictionaryRef)options);
        CFRelease(source);
        NSData *poster = thumb ? [self posterOfImage:thumb maxBytes:posterMaxBytes] : nil;
        if (thumb) {
            CGImageRelease(thumb);
        }
        if (width < 1 || height < 1 || width > 0xFFFF || height > 0xFFFF) {
            width = 0;
            height = 0;
        }
        return [self writeKind:OCTBeginTailKindPhoto width:width height:height durationMs:0 poster:poster];
    }
    if (kind == OCTBeginTailKindVideo) {
        AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:nil];
        const Float64 seconds = CMTimeGetSeconds(asset.duration);
        const uint32_t durationMs = (isfinite(seconds) && seconds > 0) ? (uint32_t)MIN(seconds * 1000.0, 4294967295.0)
                                                                         : 0;
        NSInteger width = 0;
        NSInteger height = 0;
        AVAssetTrack *track = [asset tracksWithMediaType:AVMediaTypeVideo].firstObject;
        if (track != nil) {
            const CGSize shown = CGSizeApplyAffineTransform(track.naturalSize, track.preferredTransform);
            width = (NSInteger)lround(fabs(shown.width));
            height = (NSInteger)lround(fabs(shown.height));
        }
        if (width < 1 || height < 1 || width > 0xFFFF || height > 0xFFFF) {
            width = 0;
            height = 0;
        }
        AVAssetImageGenerator *generator = [AVAssetImageGenerator assetImageGeneratorWithAsset:asset];
        generator.appliesPreferredTrackTransform = YES;
        generator.maximumSize = CGSizeMake(kOCTPosterMaxSide, kOCTPosterMaxSide);
        // KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 4): a circle's tail says its tag's length and side, which a
        // receiver keeps (tailOfBegin drops a circle's tail that says another), and its poster is its cover, the
        // picture it shows once it is here, taken at the file's own length as the app takes it. Any other video's
        // poster is its first frame.
        uint32_t circleMs = 0;
        NSInteger circleSide = 0;
        const BOOL circle = fileId.length == 32 && OCTTailCircle(name, fileId.bytes, &circleMs, &circleSide);
        CGImageRef frame = circle ? OCTTailCoverCopy(generator, durationMs)
                                  : [generator copyCGImageAtTime:kCMTimeZero actualTime:NULL error:NULL];
        NSData *poster = frame ? [self posterOfImage:frame maxBytes:posterMaxBytes] : nil;
        if (frame) {
            CGImageRelease(frame);
        }
        if (circle) {
            return [self writeKind:OCTBeginTailKindVideo width:circleSide height:circleSide durationMs:circleMs
                            poster:poster];
        }
        return [self writeKind:OCTBeginTailKindVideo width:width height:height durationMs:durationMs poster:poster];
    }
    return nil;
}

static NSMutableDictionary<NSString *, id> *OCTTailStore(NSMutableArray<NSString *> **order, BOOL theirs)
{
    static NSMutableDictionary *theirsStore;
    static NSMutableDictionary *oursStore;
    static NSMutableArray *theirsOrder;
    static NSMutableArray *oursOrder;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        theirsStore = [NSMutableDictionary new];
        oursStore = [NSMutableDictionary new];
        theirsOrder = [NSMutableArray new];
        oursOrder = [NSMutableArray new];
    });
    *order = theirs ? theirsOrder : oursOrder;
    return theirs ? theirsStore : oursStore;
}

static void OCTTailPut(id value, NSString *key, BOOL theirs)
{
    @synchronized([OCTBeginTail class]) {
        NSMutableArray<NSString *> *order = nil;
        NSMutableDictionary *store = OCTTailStore(&order, theirs);
        [order removeObject:key];
        [order addObject:key];
        store[key] = value;
        while (order.count > kOCTTailsKept) {
            [store removeObjectForKey:order.firstObject];
            [order removeObjectAtIndex:0];
        }
    }
}

static id OCTTailGet(NSString *key, BOOL theirs)
{
    @synchronized([OCTBeginTail class]) {
        NSMutableArray<NSString *> *order = nil;
        return OCTTailStore(&order, theirs)[key];
    }
}

+ (void)keepTheirs:(nullable OCTBeginTail *)tail fileId:(nullable NSString *)fileId
{
    if (tail != nil && fileId.length > 0) {
        OCTTailPut(tail, fileId.lowercaseString, YES);
    }
}

+ (nullable OCTBeginTail *)theirsForFileId:(nullable NSString *)fileId
{
    return fileId.length > 0 ? OCTTailGet(fileId.lowercaseString, YES) : nil;
}

+ (void)keepOurs:(NSData *)tail path:(NSString *)path
{
    if (path.length > 0) {
        OCTTailPut([tail copy], path, NO);
    }
}

+ (nullable NSData *)oursForPath:(NSString *)path
{
    return path.length > 0 ? OCTTailGet(path, NO) : nil;
}

+ (void)forgetAll
{
    @synchronized([OCTBeginTail class]) {
        for (NSNumber *theirs in @[@YES, @NO]) {
            NSMutableArray<NSString *> *order = nil;
            [OCTTailStore(&order, theirs.boolValue) removeAllObjects];
            [order removeAllObjects];
        }
    }
}

@end
