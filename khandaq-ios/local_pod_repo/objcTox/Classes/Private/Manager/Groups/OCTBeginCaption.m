// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTBeginCaption.h"
#import "OCTGroupFileSignature.h"
#import "OCTLargeFileRules.h"
#import "OCTNgcHistSig.h"
#import "OCTTox+Private.h"

const NSUInteger kOCTBeginFieldHeader = 3;
const uint8_t kOCTBeginFieldCaption = 0x01;
const NSUInteger kOCTBeginCaptionMostMessages = 14;
const NSUInteger kOCTBeginCaptionMessageMostBytes = 1372;
const uint8_t kOCTBeginTailKindNone = 0x00;
const NSUInteger kOCTBeginTailMostBytes = 15 + 12288;
const NSUInteger kOCTBeginV2MostBytes = 37000;

static const uint8_t kOCTBeginCaptionMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
/// A BEGIN of v1 before its tail, and the header of a tail (docs/LARGE-FILES.md section 11.3).
static const NSUInteger kOCTBeginCaptionV1Length = 315;
static const NSUInteger kOCTBeginCaptionTailHeader = 15;

@interface OCTBeginCaption ()
@property (nonatomic, copy, readwrite) NSArray<NSData *> *messages;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *texts;
@property (nonatomic, copy, readwrite) NSData *tailSha256;
@end

@implementation OCTBeginCaption

+ (NSUInteger)fieldsOffsetOfBegin:(NSData *)begin
{
    const uint8_t *p = begin.bytes;
    if (begin.length < 8 || memcmp(p, kOCTBeginCaptionMagic, sizeof(kOCTBeginCaptionMagic)) != 0 || p[7] != 0x12) {
        return NSNotFound;
    }
    if (p[6] == kOCTLargeFileVersionV2) {
        return [OCTLargeFileRules parseBeginV2:begin] ? kOCTLargeFileBeginV2Length : NSNotFound;
    }
    if (p[6] != kOCTLargeFileVersionV1 || begin.length < kOCTBeginCaptionV1Length + kOCTBeginCaptionTailHeader) {
        return NSNotFound;
    }
    const uint8_t *t = p + kOCTBeginCaptionV1Length;
    if (t[0] != 0x4B || t[1] != 0x51 || t[2] != 0x4D || t[3] != 0x01
        || begin.length - kOCTBeginCaptionV1Length > kOCTBeginTailMostBytes) {
        return NSNotFound;
    }
    if (t[4] == kOCTBeginTailKindNone) {
        for (NSUInteger i = 5; i < kOCTBeginCaptionTailHeader; i++) {
            if (t[i] != 0) {
                return NSNotFound;
            }
        }
        return kOCTBeginCaptionV1Length + kOCTBeginCaptionTailHeader;
    }
    if (! [OCTBeginTail tailOfBegin:begin]) {
        return NSNotFound;
    }
    return kOCTBeginCaptionV1Length + kOCTBeginCaptionTailHeader + (((NSUInteger)t[13] << 8) | t[14]);
}

+ (NSDictionary<NSNumber *, NSData *> *)fieldsOfData:(NSData *)data
{
    NSMutableDictionary<NSNumber *, NSData *> *fields = [NSMutableDictionary new];
    const uint8_t *p = data.bytes;
    const NSUInteger n = data.length;
    NSUInteger i = 0;
    while (i + kOCTBeginFieldHeader <= n) {
        const NSUInteger length = ((NSUInteger)p[i + 1] << 8) | p[i + 2];
        if (i + kOCTBeginFieldHeader + length > n) {
            break;
        }
        NSNumber *type = @(p[i]);
        if (! fields[type]) {
            fields[type] = [data subdataWithRange:NSMakeRange(i + kOCTBeginFieldHeader, length)];
        }
        i += kOCTBeginFieldHeader + length;
    }
    return fields;
}

+ (nullable NSArray<NSData *> *)messagesOfCaptionValue:(NSData *)value
{
    const uint8_t *p = value.bytes;
    const NSUInteger n = value.length;
    if (n == 0 || p[0] < 1 || p[0] > kOCTBeginCaptionMostMessages) {
        return nil;
    }
    NSMutableArray<NSData *> *messages = [NSMutableArray arrayWithCapacity:p[0]];
    NSUInteger i = 1;
    for (NSUInteger m = 0; m < p[0]; m++) {
        const NSUInteger length = i + 2 <= n ? (((NSUInteger)p[i] << 8) | p[i + 1]) : 0;
        if (length < 1 || length > kOCTBeginCaptionMessageMostBytes || i + 2 + length > n) {
            return nil;
        }
        [messages addObject:[value subdataWithRange:NSMakeRange(i + 2, length)]];
        i += 2 + length;
    }
    return i == n ? messages : nil;
}

+ (nullable OCTBeginCaption *)captionOfBegin:(NSData *)begin
{
    const NSUInteger at = [self fieldsOffsetOfBegin:begin];
    if (at == NSNotFound) {
        return nil;
    }
    NSData *fields = [begin subdataWithRange:NSMakeRange(at, begin.length - at)];
    NSData *value = [self fieldsOfData:fields][@(kOCTBeginFieldCaption)];
    NSArray<NSData *> *messages = value ? [self messagesOfCaptionValue:value] : nil;
    if (! messages) {
        return nil;
    }
    const BOOL v2 = ((const uint8_t *)begin.bytes)[6] == kOCTLargeFileVersionV2;
    const NSUInteger after = v2 ? kOCTLargeFileBeginV2Length : kOCTBeginCaptionV1Length;
    NSMutableArray<NSString *> *texts = [NSMutableArray arrayWithCapacity:messages.count];
    for (NSData *message in messages) {
        [texts addObject:OCTToxStringFromUTF8BytesLossy(message.bytes, message.length)];
    }
    OCTBeginCaption *caption = [OCTBeginCaption new];
    caption.messages = messages;
    caption.texts = texts;
    NSData *tail = [begin subdataWithRange:NSMakeRange(after, begin.length - after)];
    caption.tailSha256 = OCTNgcHistSigSha256(tail) ?: [NSData data];
    return caption;
}

+ (nullable OCTBeginCaption *)captionOfRecordWithFileId:(NSData *)fileId name:(NSData *)name tail:(NSData *)tail
{
    if (fileId.length != 32 || name.length > 255 || tail.length == 0) {
        return nil;
    }
    // The BEGIN the record stands for, as OCTBeginTail tailOfRecordWithFileId:name:tail: makes it: the id at 8 and the
    // name at 44 are all a reader of its first 315 bytes looks at.
    NSMutableData *begin = [NSMutableData dataWithLength:kOCTBeginCaptionV1Length];
    uint8_t *p = begin.mutableBytes;
    memcpy(p, kOCTBeginCaptionMagic, sizeof(kOCTBeginCaptionMagic));
    p[6] = kOCTLargeFileVersionV1;
    p[7] = 0x12;
    memcpy(p + 8, fileId.bytes, 32);
    if (name.length > 0) {
        memcpy(p + 44, name.bytes, name.length);
    }
    [begin appendData:tail];
    return [self captionOfBegin:begin];
}

+ (NSArray<NSNumber *> *)rowTimesMsOfFileRowMs:(int64_t)fileRowMs count:(NSUInteger)count
{
    NSMutableArray<NSNumber *> *times = [NSMutableArray arrayWithCapacity:count];
    for (NSUInteger j = 0; j < count; j++) {
        [times addObject:@(fileRowMs + 1 + (int64_t)j)];
    }
    return times;
}

+ (nullable NSData *)captionFieldOfMessages:(NSArray<NSData *> *)messages
{
    if (messages.count < 1 || messages.count > kOCTBeginCaptionMostMessages) {
        return nil;
    }
    NSUInteger length = 1;
    for (NSData *message in messages) {
        if (! [message isKindOfClass:[NSData class]] || message.length < 1
            || message.length > kOCTBeginCaptionMessageMostBytes) {
            return nil;
        }
        length += 2 + message.length;
    }
    NSMutableData *field = [NSMutableData dataWithCapacity:kOCTBeginFieldHeader + length];
    const uint8_t head[] = {kOCTBeginFieldCaption, (uint8_t)(length >> 8), (uint8_t)length, (uint8_t)messages.count};
    [field appendBytes:head length:sizeof(head)];
    for (NSData *message in messages) {
        const uint8_t size[] = {(uint8_t)(message.length >> 8), (uint8_t)message.length};
        [field appendBytes:size length:sizeof(size)];
        [field appendData:message];
    }
    return field;
}

+ (NSInteger)posterRoomOfField:(nullable NSData *)field
{
    if (field == nil) {
        return -1;
    }
    const NSInteger room = (NSInteger)[OCTBeginTail posterMaxBytes] - (NSInteger)field.length;
    return room < 0 ? -1 : room;
}

+ (nullable NSData *)beginV2:(NSData *)beginV2 withField:(nullable NSData *)field
{
    if (beginV2.length != kOCTLargeFileBeginV2Length || field == nil
        || beginV2.length + field.length > kOCTBeginV2MostBytes) {
        return nil;
    }
    NSMutableData *begin = [beginV2 mutableCopy];
    [begin appendData:field];
    return begin;
}

+ (BOOL)captionOfMessages:(nullable NSArray<NSData *> *)messages hasRoomInVersion:(uint8_t)version
{
    NSData *field = messages.count > 0 ? [OCTBeginCaption captionFieldOfMessages:messages] : nil;
    if (field == nil) {
        return NO;
    }
    if (version == kOCTLargeFileVersionV1) {
        return [OCTBeginCaption posterRoomOfField:field] >= 0;
    }
    return version == kOCTLargeFileVersionV2 && kOCTLargeFileBeginV2Length + field.length <= kOCTBeginV2MostBytes;
}

@end

/// A caption that waits: when it came here.
@interface OCTBeginCaptionCame : NSObject
@property (nonatomic, strong) OCTBeginCaption *caption;
@property (nonatomic, assign) int64_t atMs;
@end

@implementation OCTBeginCaptionCame
@end

@interface OCTBeginCaptions ()
/// The captions that wait, by group, file and peer, and their keys in the order they came.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTBeginCaptionCame *> *came;
@property (nonatomic, strong) NSMutableArray<NSString *> *order;
@end

@implementation OCTBeginCaptions

- (instancetype)init
{
    self = [super init];
    if (self) {
        _came = [NSMutableDictionary new];
        _order = [NSMutableArray new];
    }
    return self;
}

+ (nullable NSString *)keyOfFileIdHex:(NSString *)fileIdHex fromKey:(NSString *)fromKey groupKey:(NSString *)groupKey
{
    if (fileIdHex.length == 0 || fromKey.length == 0 || groupKey.length == 0) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@|%@|%@", groupKey.uppercaseString, fileIdHex.uppercaseString,
                                      fromKey.uppercaseString];
}

- (void)noteCaption:(OCTBeginCaption *)caption
          fileIdHex:(NSString *)fileIdHex
            fromKey:(NSString *)fromKey
           groupKey:(NSString *)groupKey
              nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    NSString *key = [self.class keyOfFileIdHex:fileIdHex fromKey:fromKey groupKey:groupKey];
    if (! key || ! caption) {
        return;
    }
    if (self.came[key]) {
        [self.came removeObjectForKey:key];
        [self.order removeObject:key];
    }
    while (self.order.count >= kOCTGroupFileSignatureOffersMost) {
        [self.came removeObjectForKey:self.order.firstObject];
        [self.order removeObjectAtIndex:0];
    }
    OCTBeginCaptionCame *came = [OCTBeginCaptionCame new];
    came.caption = caption;
    came.atMs = nowMs;
    self.came[key] = came;
    [self.order addObject:key];
}

- (nullable OCTBeginCaption *)captionOfFileIdHex:(NSString *)fileIdHex
                                         fromKey:(NSString *)fromKey
                                        groupKey:(NSString *)groupKey
                                           nowMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    NSString *key = [self.class keyOfFileIdHex:fileIdHex fromKey:fromKey groupKey:groupKey];
    return key ? self.came[key].caption : nil;
}

- (NSUInteger)countAtMs:(int64_t)nowMs
{
    [self forgetAtMs:nowMs];
    return self.came.count;
}

/// The captions that came more than kOCTGroupFileSignatureOfferKeptMs ago go, and so do those more than that after
/// now: the clock was set back since.
- (void)forgetAtMs:(int64_t)nowMs
{
    NSMutableArray<NSString *> *gone = nil;
    for (NSString *key in self.order) {
        const int64_t at = self.came[key].atMs;
        const int64_t since = nowMs >= at ? nowMs - at : at - nowMs;
        if (since > kOCTGroupFileSignatureOfferKeptMs) {
            if (! gone) {
                gone = [NSMutableArray new];
            }
            [gone addObject:key];
        }
    }
    if (gone) {
        [self.came removeObjectsForKeys:gone];
        [self.order removeObjectsInArray:gone];
    }
}

@end
