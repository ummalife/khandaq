// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTFileReplyPacket.h"

const uint8_t kOCTFileReplyPacketId = 191;
const uint8_t kOCTGroupFileReplyPacketType = 0x45;
const NSUInteger kOCTFileReplyHeaderMaxBytes = 1300;

static const uint8_t kOCTFileReplyVersion = 1;
static const uint8_t kOCTFileReplyAnchorFile = 2;
static const NSUInteger kOCTFileReplyIdLength = 32;
static const uint8_t kOCTFileReplyGroupMagic[6] = { 0x66, 0x77, 0x88, 0x11, 0x34, 0x35 };

/// [0] 191 [1] 'K' [2] 'Q' [3] version [4] anchor [5..36] file id [37..40] time [41..] header
static const NSUInteger kOCTFileReplyFriendHeaderOffset = 41;
/// [0..5] magic [6] version [7] 0x45 [8] anchor [9..40] msg_id [41..44] time [45..] header
static const NSUInteger kOCTFileReplyGroupHeaderOffset = 45;

static NSString *const kOCTReplyHeaderPrefix = @"[KQ|";
static NSString *const kOCTReplyHeaderSuffix = @"]";
static NSString *const kOCTReplyFooter = @"[KQ/end]";

static int OCTFileReplyHexValue(unichar character)
{
    if (character >= '0' && character <= '9') {
        return character - '0';
    }
    if (character >= 'A' && character <= 'F') {
        return character - 'A' + 10;
    }
    if (character >= 'a' && character <= 'f') {
        return character - 'a' + 10;
    }
    return -1;
}

/// The 32 bytes of 64 hex characters (either case) into `bytes`; NO for anything else.
static BOOL OCTFileReplyIdBytes(NSString *hex, uint8_t *bytes)
{
    if (hex.length != kOCTFileReplyIdLength * 2) {
        return NO;
    }
    for (NSUInteger i = 0; i < kOCTFileReplyIdLength; i++) {
        int high = OCTFileReplyHexValue([hex characterAtIndex:i * 2]);
        int low = OCTFileReplyHexValue([hex characterAtIndex:i * 2 + 1]);
        if (high < 0 || low < 0) {
            return NO;
        }
        bytes[i] = (uint8_t)((high << 4) | low);
    }
    return YES;
}

static NSString *OCTFileReplyIdHex(const uint8_t *bytes)
{
    NSMutableString *hex = [NSMutableString stringWithCapacity:kOCTFileReplyIdLength * 2];
    for (NSUInteger i = 0; i < kOCTFileReplyIdLength; i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

static void OCTFileReplyAppendTime(NSMutableData *packet, uint32_t time)
{
    const uint8_t bytes[4] = {
        (uint8_t)((time >> 24) & 0xFF), (uint8_t)((time >> 16) & 0xFF), (uint8_t)((time >> 8) & 0xFF), (uint8_t)(time & 0xFF)
    };
    [packet appendBytes:bytes length:sizeof(bytes)];
}

static uint32_t OCTFileReplyReadTime(const uint8_t *bytes)
{
    return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) | ((uint32_t)bytes[2] << 8) | (uint32_t)bytes[3];
}

/// A whole number as Swift's Int64(_:) reads one: an optional sign, then digits only, within 64 bits.
static BOOL OCTFileReplyIsInt64(NSString *text)
{
    NSData *utf8 = [text dataUsingEncoding:NSUTF8StringEncoding];
    const char *characters = utf8.bytes;
    NSUInteger length = utf8.length;
    NSUInteger index = 0;
    BOOL negative = NO;

    if (length > 0 && (characters[0] == '+' || characters[0] == '-')) {
        negative = (characters[0] == '-');
        index = 1;
    }
    if (index >= length) {
        return NO;
    }

    // Counted as a magnitude: 9223372036854775807, or one more below zero.
    const uint64_t limit = negative ? (uint64_t)INT64_MAX + 1 : (uint64_t)INT64_MAX;
    uint64_t value = 0;
    for (; index < length; index++) {
        if (characters[index] < '0' || characters[index] > '9') {
            return NO;
        }
        const uint64_t digit = (uint64_t)(characters[index] - '0');
        if (value > (limit - digit) / 10) {
            return NO;
        }
        value = value * 10 + digit;
    }
    return YES;
}

/// Whether `text` holds nothing a reader would show as words: white space, line breaks and control characters
/// only (MessageReplyHelper reads the body so: its control characters out, then trimmed).
static BOOL OCTFileReplyIsBlank(NSString *text)
{
    NSData *scalars = [text dataUsingEncoding:NSUTF32LittleEndianStringEncoding];
    const uint32_t *values = scalars.bytes;
    NSUInteger count = scalars.length / sizeof(uint32_t);
    NSCharacterSet *control = [NSCharacterSet controlCharacterSet];
    NSCharacterSet *space = [NSCharacterSet whitespaceAndNewlineCharacterSet];

    for (NSUInteger i = 0; i < count; i++) {
        const UTF32Char scalar = CFSwapInt32LittleToHost(values[i]);
        if (! [control longCharacterIsMember:scalar] && ! [space longCharacterIsMember:scalar]) {
            return NO;
        }
    }
    return YES;
}

@interface OCTFileReplyPacket ()

@property (copy, nonatomic, readwrite) NSString *fileIdHex;
@property (assign, nonatomic, readwrite) uint32_t time;
@property (copy, nonatomic, readwrite) NSString *header;

@end

@implementation OCTFileReplyPacket

+ (BOOL)isReplyHeader:(NSString *)header
{
    const NSUInteger bytes = [header lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
    if (bytes < 1 || bytes > kOCTFileReplyHeaderMaxBytes || ! [header hasPrefix:kOCTReplyHeaderPrefix]) {
        return NO;
    }

    // As MessageReplyHelper.parse reads a reply: its head ends at the first "]", the four fields between, the
    // local id and the time whole numbers; the footer after the head, and no body after the footer.
    NSRange headEnd = [header rangeOfString:kOCTReplyHeaderSuffix];
    if (headEnd.location == NSNotFound) {
        return NO;
    }
    NSString *head = [header substringWithRange:NSMakeRange(kOCTReplyHeaderPrefix.length,
                                                            headEnd.location - kOCTReplyHeaderPrefix.length)];
    NSArray<NSString *> *pieces = [head componentsSeparatedByString:@"|"];
    if (pieces.count < 4) {
        return NO;
    }
    NSCharacterSet *spaces = [NSCharacterSet whitespaceCharacterSet];
    if (! OCTFileReplyIsInt64([pieces[0] stringByTrimmingCharactersInSet:spaces])
        || ! OCTFileReplyIsInt64([pieces[2] stringByTrimmingCharactersInSet:spaces])) {
        return NO;
    }

    NSRange footer = [header rangeOfString:kOCTReplyFooter];
    if (footer.location == NSNotFound || footer.location < NSMaxRange(headEnd)) {
        return NO;
    }
    return OCTFileReplyIsBlank([header substringFromIndex:NSMaxRange(footer)]);
}

+ (NSData *)friendPacketWithFileIdHex:(NSString *)fileIdHex time:(uint32_t)time header:(NSString *)header
{
    uint8_t fileId[32];
    if (! OCTFileReplyIdBytes(fileIdHex, fileId) || ! [self isReplyHeader:header]) {
        return nil;
    }

    NSData *headerData = [header dataUsingEncoding:NSUTF8StringEncoding];
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTFileReplyFriendHeaderOffset + headerData.length];
    const uint8_t start[5] = { kOCTFileReplyPacketId, 'K', 'Q', kOCTFileReplyVersion, kOCTFileReplyAnchorFile };
    [packet appendBytes:start length:sizeof(start)];
    [packet appendBytes:fileId length:sizeof(fileId)];
    OCTFileReplyAppendTime(packet, time);
    [packet appendData:headerData];
    return packet;
}

+ (NSData *)groupPacketWithFileIdHex:(NSString *)fileIdHex time:(uint32_t)time header:(NSString *)header
{
    uint8_t fileId[32];
    if (! OCTFileReplyIdBytes(fileIdHex, fileId) || ! [self isReplyHeader:header]) {
        return nil;
    }

    NSData *headerData = [header dataUsingEncoding:NSUTF8StringEncoding];
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTFileReplyGroupHeaderOffset + headerData.length];
    [packet appendBytes:kOCTFileReplyGroupMagic length:sizeof(kOCTFileReplyGroupMagic)];
    const uint8_t start[3] = { kOCTFileReplyVersion, kOCTGroupFileReplyPacketType, kOCTFileReplyAnchorFile };
    [packet appendBytes:start length:sizeof(start)];
    [packet appendBytes:fileId length:sizeof(fileId)];
    OCTFileReplyAppendTime(packet, time);
    [packet appendData:headerData];
    return packet;
}

+ (instancetype)replyWithFriendBytes:(const uint8_t *)bytes length:(size_t)length
{
    if (bytes == NULL || length <= kOCTFileReplyFriendHeaderOffset
        || length > kOCTFileReplyFriendHeaderOffset + kOCTFileReplyHeaderMaxBytes) {
        return nil;
    }
    if (bytes[0] != kOCTFileReplyPacketId || bytes[1] != 'K' || bytes[2] != 'Q'
        || bytes[3] != kOCTFileReplyVersion || bytes[4] != kOCTFileReplyAnchorFile) {
        return nil;
    }
    return [self replyWithIdBytes:bytes + 5
                        timeBytes:bytes + 37
                      headerBytes:bytes + kOCTFileReplyFriendHeaderOffset
                     headerLength:length - kOCTFileReplyFriendHeaderOffset];
}

+ (instancetype)replyWithGroupPacket:(NSData *)packet
{
    const NSUInteger length = packet.length;
    if (! [self isGroupFileReplyPacket:packet] || length <= kOCTFileReplyGroupHeaderOffset
        || length > kOCTFileReplyGroupHeaderOffset + kOCTFileReplyHeaderMaxBytes) {
        return nil;
    }
    const uint8_t *bytes = packet.bytes;
    if (bytes[8] != kOCTFileReplyAnchorFile) {
        return nil;
    }
    return [self replyWithIdBytes:bytes + 9
                        timeBytes:bytes + 41
                      headerBytes:bytes + kOCTFileReplyGroupHeaderOffset
                     headerLength:length - kOCTFileReplyGroupHeaderOffset];
}

+ (BOOL)isGroupFileReplyPacket:(NSData *)packet
{
    if (packet.length < 8) {
        return NO;
    }
    const uint8_t *bytes = packet.bytes;
    return memcmp(bytes, kOCTFileReplyGroupMagic, sizeof(kOCTFileReplyGroupMagic)) == 0
           && bytes[6] == kOCTFileReplyVersion
           && bytes[7] == kOCTGroupFileReplyPacketType;
}

+ (instancetype)replyWithIdBytes:(const uint8_t *)idBytes
                       timeBytes:(const uint8_t *)timeBytes
                     headerBytes:(const uint8_t *)headerBytes
                    headerLength:(NSUInteger)headerLength
{
    NSString *header = [[NSString alloc] initWithBytes:headerBytes length:headerLength encoding:NSUTF8StringEncoding];
    if (! [self isReplyHeader:header]) {
        return nil;
    }

    OCTFileReplyPacket *reply = [self new];
    reply.fileIdHex = OCTFileReplyIdHex(idBytes);
    reply.time = OCTFileReplyReadTime(timeBytes);
    reply.header = header;
    return reply;
}

@end

@interface OCTFileReplyWaiting : NSObject

@property (copy, nonatomic) NSString *key;
@property (copy, nonatomic) NSString *header;
@property (assign, nonatomic) NSTimeInterval keptAt;

@end

@implementation OCTFileReplyWaiting
@end

@interface OCTFileReplyWaitingStore ()

@property (assign, nonatomic, readonly) NSTimeInterval lifetime;
@property (assign, nonatomic, readonly) NSUInteger capacity;
@property (copy, nonatomic, readonly) NSTimeInterval (^clock)(void);
/// Oldest first.
@property (strong, nonatomic, readonly) NSMutableArray<OCTFileReplyWaiting *> *waiting;

@end

@implementation OCTFileReplyWaitingStore

- (instancetype)init
{
    return [self initWithLifetime:120.0 capacity:64 clock:^NSTimeInterval {
        return [NSProcessInfo processInfo].systemUptime;
    }];
}

- (instancetype)initWithLifetime:(NSTimeInterval)lifetime capacity:(NSUInteger)capacity clock:(NSTimeInterval (^)(void))clock
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _lifetime = lifetime;
    _capacity = MAX(capacity, (NSUInteger)1);
    _clock = [clock copy];
    _waiting = [NSMutableArray new];
    return self;
}

- (NSUInteger)count
{
    @synchronized (self) {
        [self dropExpiredAt:self.clock()];
        return self.waiting.count;
    }
}

- (void)keepHeader:(NSString *)header forSenderKey:(NSString *)senderKey fileIdHex:(NSString *)fileIdHex
{
    NSString *key = [self keyForSenderKey:senderKey fileIdHex:fileIdHex];
    if (key == nil || header.length == 0) {
        return;
    }

    @synchronized (self) {
        const NSTimeInterval now = self.clock();
        [self dropExpiredAt:now];
        [self removeKey:key];
        while (self.waiting.count >= self.capacity) {
            [self.waiting removeObjectAtIndex:0];
        }

        OCTFileReplyWaiting *entry = [OCTFileReplyWaiting new];
        entry.key = key;
        entry.header = header;
        entry.keptAt = now;
        [self.waiting addObject:entry];
    }
}

- (NSString *)takeHeaderForSenderKey:(NSString *)senderKey fileIdHex:(NSString *)fileIdHex
{
    NSString *key = [self keyForSenderKey:senderKey fileIdHex:fileIdHex];
    if (key == nil) {
        return nil;
    }

    @synchronized (self) {
        [self dropExpiredAt:self.clock()];
        for (OCTFileReplyWaiting *entry in self.waiting) {
            if ([entry.key isEqualToString:key]) {
                NSString *header = entry.header;
                [self.waiting removeObject:entry];
                return header;
            }
        }
        return nil;
    }
}

#pragma mark - Private

- (NSString *)keyForSenderKey:(NSString *)senderKey fileIdHex:(NSString *)fileIdHex
{
    if (senderKey.length == 0 || fileIdHex.length == 0) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@|%@", senderKey.uppercaseString, fileIdHex.uppercaseString];
}

- (void)dropExpiredAt:(NSTimeInterval)now
{
    NSIndexSet *expired = [self.waiting indexesOfObjectsPassingTest:^BOOL (OCTFileReplyWaiting *entry, NSUInteger index, BOOL *stop) {
        return now - entry.keptAt > self.lifetime;
    }];
    [self.waiting removeObjectsAtIndexes:expired];
}

- (void)removeKey:(NSString *)key
{
    NSIndexSet *same = [self.waiting indexesOfObjectsPassingTest:^BOOL (OCTFileReplyWaiting *entry, NSUInteger index, BOOL *stop) {
        return [entry.key isEqualToString:key];
    }];
    [self.waiting removeObjectsAtIndexes:same];
}

@end
