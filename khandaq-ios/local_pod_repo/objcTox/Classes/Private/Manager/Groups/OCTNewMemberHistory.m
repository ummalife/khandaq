// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNewMemberHistory.h"
#import "OCTGroupFileRecord.h"
#import "OCTPushPreview.h"

static const uint8_t kOCTNewMemberHistoryMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTNewMemberHistoryVersion = 0x02;

const uint8_t kOCTNewMemberHistoryPacketRequest = 0x60;
const uint8_t kOCTNewMemberHistoryPacketAnswer = 0x61;
const uint8_t kOCTNewMemberHistoryPacketPreview = 0x62;
const uint8_t kOCTNewMemberHistoryPacketVoice = 0x63;
const uint8_t kOCTNewMemberHistoryPacketPart = 0x64;
const uint8_t kOCTNewMemberHistoryPacketEnd = 0x65;
const uint8_t kOCTNewMemberHistoryPacketSetting = 0x66;

const NSUInteger kOCTNewMemberHistoryRequestSize = 32;
const NSUInteger kOCTNewMemberHistoryAnswerSize = 27;
const NSUInteger kOCTNewMemberHistoryPreviewHeader = 376;
const NSUInteger kOCTNewMemberHistoryVoiceSize = 402;
const NSUInteger kOCTNewMemberHistoryPartHeader = 46;
const NSUInteger kOCTNewMemberHistoryEndSize = 23;
const NSUInteger kOCTNewMemberHistorySettingSize = 9;

const uint64_t kOCTNewMemberHistoryWindowSeconds = 604800;
const NSInteger kOCTNewMemberHistoryMostRows = 500;
const uint64_t kOCTNewMemberHistoryServeBytes = 8388608;
const uint64_t kOCTNewMemberHistoryWholeFileMax = 36701;
const uint64_t kOCTNewMemberHistoryPreviewMax = 36701;
const NSInteger kOCTNewMemberHistoryPreviewSideMax = 320;
const uint64_t kOCTNewMemberHistoryVoiceMax = 1048576;
const NSUInteger kOCTNewMemberHistoryChunkPayload = 36952;
const uint64_t kOCTNewMemberHistoryClockSlackSeconds = 300;
const NSTimeInterval kOCTNewMemberHistoryAnswerWait = 8.0;
const NSTimeInterval kOCTNewMemberHistoryStall = 30.0;
const NSInteger kOCTNewMemberHistoryServesPerAttempt = 3;
const NSInteger kOCTNewMemberHistoryProbesPerAttempt = 8;
const NSTimeInterval kOCTNewMemberHistoryAttemptLifetime = 24.0 * 3600.0;
const NSInteger kOCTNewMemberHistoryServesPerHour = 4;
const NSInteger kOCTNewMemberHistoryServesPerDay = 24;
const NSInteger kOCTNewMemberHistoryBatteryMinPercent = 30;
NSString *const kOCTNewMemberHistoryVoiceSuffix = @".file.m4a";
NSString *const kOCTNewMemberHistoryCommunityChatIdHex = @"CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F";

static const NSUInteger kOCTNewMemberHistoryNameBytes = 25;
static const NSUInteger kOCTNewMemberHistoryFilenameBytes = 255;
static const NSUInteger kOCTNewMemberHistoryKeyBytes = 32;

#pragma mark - Bytes

static void OCTNMHPutU16(NSMutableData *data, NSInteger value)
{
    uint8_t bytes[2] = {(uint8_t)((value >> 8) & 0xFF), (uint8_t)(value & 0xFF)};
    [data appendBytes:bytes length:2];
}

static void OCTNMHPutU32(NSMutableData *data, uint32_t value)
{
    uint8_t bytes[4] = {(uint8_t)(value >> 24), (uint8_t)(value >> 16), (uint8_t)(value >> 8), (uint8_t)value};
    [data appendBytes:bytes length:4];
}

static void OCTNMHPutU64(NSMutableData *data, uint64_t value)
{
    uint8_t bytes[8];
    for (int i = 0; i < 8; i++) {
        bytes[i] = (uint8_t)(value >> (56 - 8 * i));
    }
    [data appendBytes:bytes length:8];
}

static uint16_t OCTNMHU16(const uint8_t *bytes)
{
    return (uint16_t)(((uint16_t)bytes[0] << 8) | bytes[1]);
}

static uint32_t OCTNMHU32(const uint8_t *bytes)
{
    return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) | ((uint32_t)bytes[2] << 8) | (uint32_t)bytes[3];
}

static uint64_t OCTNMHU64(const uint8_t *bytes)
{
    uint64_t value = 0;
    for (int i = 0; i < 8; i++) {
        value = (value << 8) | bytes[i];
    }
    return value;
}

/// `size` bytes, zero padded: the exact bytes when they are 32, else zeros (a key or an id of another length is none).
static void OCTNMHPutFixedBytes(NSMutableData *data, NSData *_Nullable bytes, NSUInteger size)
{
    NSMutableData *field = [NSMutableData dataWithLength:size];
    if (bytes.length > 0) {
        memcpy(field.mutableBytes, bytes.bytes, MIN(size, bytes.length));
    }
    [data appendData:field];
}

/**
 * The UTF-8 of `text` in a field of `size` bytes, zero padded, as `01 02` and `01 03` carry names: cut on a whole
 * character (docs/NAMES.md §9), so a receiver never gets the first bytes of a letter.
 */
static void OCTNMHPutFixedText(NSMutableData *data, NSString *_Nullable text, NSUInteger size)
{
    NSData *raw = [text ?: @"" dataUsingEncoding:NSUTF8StringEncoding allowLossyConversion:YES] ?: [NSData data];
    NSUInteger length = MIN(size, raw.length);
    const uint8_t *bytes = raw.bytes;
    if (length < raw.length) {
        while (length > 0 && (bytes[length] & 0xC0) == 0x80) {
            length--;
        }
    }
    NSMutableData *field = [NSMutableData dataWithLength:size];
    if (length > 0) {
        memcpy(field.mutableBytes, bytes, length);
    }
    [data appendData:field];
}

/// The text of a field up to its first NUL; an invalid byte becomes U+FFFD, as the reference decodes it.
static NSString *OCTNMHText(const uint8_t *bytes, NSUInteger size)
{
    NSUInteger end = 0;
    while (end < size && bytes[end] != 0) {
        end++;
    }
    if (end == 0) {
        return @"";
    }
    NSString *text = [[NSString alloc] initWithBytes:bytes length:end encoding:NSUTF8StringEncoding];
    if (text) {
        return text;
    }
    // Lossy: every byte that does not start a valid sequence becomes U+FFFD.
    NSMutableString *lossy = [NSMutableString string];
    NSUInteger i = 0;
    while (i < end) {
        uint8_t lead = bytes[i];
        NSUInteger need = lead < 0x80 ? 0 : (lead >= 0xC2 && lead <= 0xDF) ? 1 : (lead >= 0xE0 && lead <= 0xEF) ? 2
                        : (lead >= 0xF0 && lead <= 0xF4) ? 3 : NSNotFound;
        if (need != NSNotFound && i + need < end) {
            NSString *piece = [[NSString alloc] initWithBytes:bytes + i length:need + 1 encoding:NSUTF8StringEncoding];
            if (piece) {
                [lossy appendString:piece];
                i += need + 1;
                continue;
            }
        }
        [lossy appendString:@"\uFFFD"];
        i++;
    }
    return lossy;
}

static int OCTNMHHexDigit(unichar c)
{
    if (c >= '0' && c <= '9') {
        return c - '0';
    }
    if (c >= 'a' && c <= 'f') {
        return c - 'a' + 10;
    }
    if (c >= 'A' && c <= 'F') {
        return c - 'A' + 10;
    }
    return -1;
}

static NSMutableData *OCTNMHHead(uint8_t packetId)
{
    NSMutableData *data = [NSMutableData dataWithBytes:kOCTNewMemberHistoryMagic length:sizeof(kOCTNewMemberHistoryMagic)];
    uint8_t head[2] = {kOCTNewMemberHistoryVersion, packetId};
    [data appendBytes:head length:2];
    return data;
}

#pragma mark - Values

@implementation OCTNewMemberHistoryRequest

- (instancetype)initWithSession:(uint32_t)session since:(uint64_t)since until:(uint64_t)until most:(NSInteger)most flags:(NSInteger)flags
{
    self = [super init];
    if (self) {
        _session = session;
        _since = since;
        _until = until;
        _most = most;
        _flags = flags;
    }
    return self;
}

@end

@implementation OCTNewMemberHistoryAnswer

- (instancetype)initWithSession:(uint32_t)session
                        verdict:(OCTNewMemberHistoryVerdict)verdict
                      coverFrom:(uint64_t)coverFrom
                           rows:(NSInteger)rows
                          bytes:(uint64_t)bytes
{
    self = [super init];
    if (self) {
        _session = session;
        _verdict = verdict;
        _coverFrom = coverFrom;
        _rows = rows;
        _bytes = bytes;
    }
    return self;
}

@end

@interface OCTNewMemberHistoryFileRow ()
- (instancetype)initWithSession:(uint32_t)session
                          msgId:(NSData *)msgId
                         author:(NSString *)author
                             ts:(uint64_t)ts
                           name:(NSString *)name
                       filename:(NSString *)filename NS_DESIGNATED_INITIALIZER;
@end

@implementation OCTNewMemberHistoryFileRow

- (instancetype)initWithSession:(uint32_t)session
                          msgId:(NSData *)msgId
                         author:(NSString *)author
                             ts:(uint64_t)ts
                           name:(NSString *)name
                       filename:(NSString *)filename
{
    self = [super init];
    if (self) {
        _session = session;
        _msgId = [msgId copy] ?: [NSData data];
        _author = [author.uppercaseString copy] ?: @"";
        _ts = ts;
        _name = [name copy] ?: @"";
        _filename = [filename copy] ?: @"";
    }
    return self;
}

@end

@implementation OCTNewMemberHistoryPreview

- (instancetype)initWithSession:(uint32_t)session
                          msgId:(NSData *)msgId
                         author:(NSString *)author
                             ts:(uint64_t)ts
                           name:(NSString *)name
                       filename:(NSString *)filename
                           size:(uint64_t)size
                          width:(NSInteger)width
                         height:(NSInteger)height
                           jpeg:(NSData *)jpeg
{
    self = [super initWithSession:session msgId:msgId author:author ts:ts name:name filename:filename];
    if (self) {
        _size = size;
        _width = width;
        _height = height;
        _jpeg = [jpeg copy] ?: [NSData data];
    }
    return self;
}

@end

@implementation OCTNewMemberHistoryVoice

- (instancetype)initWithSession:(uint32_t)session
                          msgId:(NSData *)msgId
                         author:(NSString *)author
                             ts:(uint64_t)ts
                           name:(NSString *)name
                       filename:(NSString *)filename
                           size:(uint32_t)size
                         chunks:(NSInteger)chunks
                         sha256:(NSData *)sha256
{
    self = [super initWithSession:session msgId:msgId author:author ts:ts name:name filename:filename];
    if (self) {
        _size = size;
        _chunks = chunks;
        _sha256 = [sha256 copy] ?: [NSData data];
    }
    return self;
}

@end

@interface OCTNewMemberHistoryPart ()
- (instancetype)initWithSession:(uint32_t)session msgId:(NSData *)msgId index:(NSInteger)index payload:(NSData *)payload NS_DESIGNATED_INITIALIZER;
@end

@implementation OCTNewMemberHistoryPart

- (instancetype)initWithSession:(uint32_t)session msgId:(NSData *)msgId index:(NSInteger)index payload:(NSData *)payload
{
    self = [super init];
    if (self) {
        _session = session;
        _msgId = [msgId copy];
        _index = index;
        _payload = [payload copy];
    }
    return self;
}

@end

@interface OCTNewMemberHistoryEnd ()
- (instancetype)initWithSession:(uint32_t)session status:(OCTNewMemberHistoryStatus)status rows:(NSInteger)rows newest:(uint64_t)newest NS_DESIGNATED_INITIALIZER;
@end

@implementation OCTNewMemberHistoryEnd

- (instancetype)initWithSession:(uint32_t)session status:(OCTNewMemberHistoryStatus)status rows:(NSInteger)rows newest:(uint64_t)newest
{
    self = [super init];
    if (self) {
        _session = session;
        _status = status;
        _rows = rows;
        _newest = newest;
    }
    return self;
}

@end

@implementation OCTNewMemberHistoryPeer

- (instancetype)initWithKey:(NSString *)key observer:(BOOL)observer online:(BOOL)online own:(BOOL)own
{
    self = [super init];
    if (self) {
        _key = [key copy] ?: @"";
        _observer = observer;
        _online = online;
        _own = own;
    }
    return self;
}

@end

@implementation OCTNewMemberHistoryRow

- (instancetype)initWithTs:(uint64_t)ts
                      text:(BOOL)text
                     bytes:(uint64_t)bytes
                  filename:(NSString *)filename
                   preview:(int64_t)preview
                 firstHand:(BOOL)firstHand
                privateRow:(BOOL)privateRow
                   deleted:(BOOL)deleted
                   pending:(BOOL)pending
                 hasAuthor:(BOOL)hasAuthor
                       tag:(id)tag
{
    self = [super init];
    if (self) {
        _ts = ts;
        _text = text;
        _bytes = bytes;
        _filename = [filename copy] ?: @"";
        _preview = preview;
        _firstHand = firstHand;
        _privateRow = privateRow;
        _deleted = deleted;
        _pending = pending;
        _hasAuthor = hasAuthor;
        _tag = tag;
    }
    return self;
}

@end

@interface OCTNewMemberHistoryPick ()
- (instancetype)initWithRow:(OCTNewMemberHistoryRow *)row form:(OCTNewMemberHistoryForm)form bytes:(uint64_t)bytes NS_DESIGNATED_INITIALIZER;
@end

@implementation OCTNewMemberHistoryPick

- (instancetype)initWithRow:(OCTNewMemberHistoryRow *)row form:(OCTNewMemberHistoryForm)form bytes:(uint64_t)bytes
{
    self = [super init];
    if (self) {
        _row = row;
        _form = form;
        _bytes = bytes;
    }
    return self;
}

@end

@interface OCTNewMemberHistorySelection ()
- (instancetype)initWithSend:(NSArray<OCTNewMemberHistoryPick *> *)send bytes:(uint64_t)bytes NS_DESIGNATED_INITIALIZER;
@end

@implementation OCTNewMemberHistorySelection

- (instancetype)initWithSend:(NSArray<OCTNewMemberHistoryPick *> *)send bytes:(uint64_t)bytes
{
    self = [super init];
    if (self) {
        _send = [send copy];
        _bytes = bytes;
    }
    return self;
}

@end

@implementation OCTNewMemberHistoryServerState

- (instancetype)init
{
    self = [super init];
    if (self) {
        _setting = OCTNewMemberHistorySettingUnknown;
        _battery = 100;
    }
    return self;
}

@end

@interface OCTNewMemberHistorySession ()
@property (atomic, assign, readwrite) NSInteger got;
@property (atomic, assign, readwrite) uint64_t bytes;
@property (atomic, assign, readwrite) uint64_t newest;
/// KHANDAQ (GRP-28): the records of files the session took.
@property (atomic, assign) NSUInteger records;
@end

@implementation OCTNewMemberHistorySession

- (instancetype)initWithServerKey:(NSString *)serverKey since:(uint64_t)since
{
    self = [super init];
    if (self) {
        _serverKey = [serverKey.uppercaseString copy] ?: @"";
        _since = since;
    }
    return self;
}

- (OCTNewMemberHistoryAccept)acceptFromPeerKey:(NSString *)peerKey timestamp:(uint64_t)ts now:(uint64_t)now
{
    BOOL fromServer = peerKey.length > 0 && [peerKey caseInsensitiveCompare:self.serverKey] == NSOrderedSame;
    return [OCTNewMemberHistory acceptWithSessionOpen:YES fromServer:fromServer since:self.since now:now timestamp:ts];
}

- (BOOL)fitsBytes:(uint64_t)bytes
{
    @synchronized(self) {
        return self.got < kOCTNewMemberHistoryMostRows && self.bytes + bytes <= kOCTNewMemberHistoryServeBytes;
    }
}

- (void)storedTimestamp:(uint64_t)ts bytes:(uint64_t)bytes
{
    @synchronized(self) {
        self.got = self.got + 1;
        self.bytes = self.bytes + bytes;
        self.newest = MAX(self.newest, ts);
    }
}

- (BOOL)takesRecord
{
    @synchronized(self) {
        if (self.records >= kOCTGroupFileRecordsAServe) {
            return NO;
        }
        self.records = self.records + 1;
        return YES;
    }
}

@end

#pragma mark - The rules

@implementation OCTNewMemberHistory

+ (NSData *)requestPacketWithSession:(uint32_t)session since:(uint64_t)since until:(uint64_t)until most:(NSInteger)most flags:(NSInteger)flags
{
    NSMutableData *data = OCTNMHHead(kOCTNewMemberHistoryPacketRequest);
    OCTNMHPutU32(data, session);
    OCTNMHPutU64(data, since);
    OCTNMHPutU64(data, until);
    OCTNMHPutU16(data, most);
    OCTNMHPutU16(data, flags);
    return data;
}

+ (NSData *)answerPacketWithSession:(uint32_t)session
                            verdict:(OCTNewMemberHistoryVerdict)verdict
                          coverFrom:(uint64_t)coverFrom
                               rows:(NSInteger)rows
                              bytes:(uint64_t)bytes
{
    NSMutableData *data = OCTNMHHead(kOCTNewMemberHistoryPacketAnswer);
    OCTNMHPutU32(data, session);
    uint8_t value = (uint8_t)verdict;
    [data appendBytes:&value length:1];
    OCTNMHPutU64(data, coverFrom);
    OCTNMHPutU16(data, rows);
    OCTNMHPutU32(data, (uint32_t)MIN(bytes, (uint64_t)UINT32_MAX));
    return data;
}

+ (void)putFileHead:(OCTNewMemberHistoryFileRow *)row into:(NSMutableData *)data
{
    OCTNMHPutU32(data, row.session);
    OCTNMHPutFixedBytes(data, row.msgId, kOCTNewMemberHistoryKeyBytes);
    OCTNMHPutFixedBytes(data, [self dataOfHex:row.author], kOCTNewMemberHistoryKeyBytes);
    OCTNMHPutU64(data, row.ts);
    OCTNMHPutFixedText(data, row.name, kOCTNewMemberHistoryNameBytes);
    OCTNMHPutFixedText(data, row.filename, kOCTNewMemberHistoryFilenameBytes);
}

+ (NSData *)previewPacket:(OCTNewMemberHistoryPreview *)preview
{
    NSMutableData *data = OCTNMHHead(kOCTNewMemberHistoryPacketPreview);
    [self putFileHead:preview into:data];
    OCTNMHPutU64(data, preview.size);
    OCTNMHPutU16(data, preview.width);
    OCTNMHPutU16(data, preview.height);
    [data appendData:preview.jpeg];
    return data;
}

+ (NSData *)voicePacket:(OCTNewMemberHistoryVoice *)voice
{
    NSMutableData *data = OCTNMHHead(kOCTNewMemberHistoryPacketVoice);
    [self putFileHead:voice into:data];
    OCTNMHPutU32(data, voice.size);
    OCTNMHPutU16(data, voice.chunks);
    OCTNMHPutFixedBytes(data, voice.sha256, 32);
    return data;
}

+ (NSData *)partPacketWithSession:(uint32_t)session
                            msgId:(NSData *)msgId
                            index:(NSInteger)index
                            bytes:(NSData *)bytes
                           offset:(NSUInteger)offset
                           length:(NSUInteger)length
{
    NSMutableData *data = OCTNMHHead(kOCTNewMemberHistoryPacketPart);
    OCTNMHPutU32(data, session);
    OCTNMHPutFixedBytes(data, msgId, kOCTNewMemberHistoryKeyBytes);
    OCTNMHPutU16(data, index);
    NSUInteger available = offset < bytes.length ? bytes.length - offset : 0;
    [data appendBytes:(const uint8_t *)bytes.bytes + MIN(offset, bytes.length) length:MIN(length, available)];
    return data;
}

+ (NSData *)endPacketWithSession:(uint32_t)session status:(OCTNewMemberHistoryStatus)status rows:(NSInteger)rows newest:(uint64_t)newest
{
    NSMutableData *data = OCTNMHHead(kOCTNewMemberHistoryPacketEnd);
    OCTNMHPutU32(data, session);
    uint8_t value = status == OCTNewMemberHistoryStatusComplete ? 0 : 1;
    [data appendBytes:&value length:1];
    OCTNMHPutU16(data, rows);
    OCTNMHPutU64(data, newest);
    return data;
}

+ (NSData *)settingPacketVisible:(BOOL)visible
{
    NSMutableData *data = OCTNMHHead(kOCTNewMemberHistoryPacketSetting);
    uint8_t value = visible ? 1 : 0;
    [data appendBytes:&value length:1];
    return data;
}

+ (BOOL)isPacket:(NSData *)data withId:(uint8_t)packetId
{
    if (data.length < 8) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    return memcmp(bytes, kOCTNewMemberHistoryMagic, sizeof(kOCTNewMemberHistoryMagic)) == 0
        && bytes[6] == kOCTNewMemberHistoryVersion && bytes[7] == packetId;
}

+ (BOOL)isNewMemberHistoryPacket:(NSData *)data
{
    if (data.length < 8) {
        return NO;
    }
    const uint8_t packetId = ((const uint8_t *)data.bytes)[7];
    return packetId >= kOCTNewMemberHistoryPacketRequest && packetId <= kOCTNewMemberHistoryPacketSetting
        && [self isPacket:data withId:packetId];
}

+ (OCTNewMemberHistoryRequest *)readRequest:(NSData *)data
{
    if (! [self isPacket:data withId:kOCTNewMemberHistoryPacketRequest] || data.length != kOCTNewMemberHistoryRequestSize) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    uint32_t session = OCTNMHU32(b + 8);
    uint16_t most = OCTNMHU16(b + 28);
    if (session == 0 || most == 0) {
        return nil;
    }
    return [[OCTNewMemberHistoryRequest alloc] initWithSession:session
                                                         since:OCTNMHU64(b + 12)
                                                         until:OCTNMHU64(b + 20)
                                                          most:MIN((NSInteger)most, kOCTNewMemberHistoryMostRows)
                                                         flags:OCTNMHU16(b + 30)];
}

+ (OCTNewMemberHistoryAnswer *)readAnswer:(NSData *)data
{
    if (! [self isPacket:data withId:kOCTNewMemberHistoryPacketAnswer] || data.length != kOCTNewMemberHistoryAnswerSize) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    uint8_t verdict = b[12];
    if (verdict > OCTNewMemberHistoryVerdictNothing) {
        return nil;
    }
    return [[OCTNewMemberHistoryAnswer alloc] initWithSession:OCTNMHU32(b + 8)
                                                      verdict:(OCTNewMemberHistoryVerdict)verdict
                                                    coverFrom:OCTNMHU64(b + 13)
                                                         rows:OCTNMHU16(b + 21)
                                                        bytes:OCTNMHU32(b + 23)];
}

+ (OCTNewMemberHistoryPreview *)readPreview:(NSData *)data
{
    if (! [self isPacket:data withId:kOCTNewMemberHistoryPacketPreview]
        || data.length < kOCTNewMemberHistoryPreviewHeader + 1
        || data.length > kOCTNewMemberHistoryPreviewHeader + kOCTNewMemberHistoryPreviewMax) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    NSString *filename = OCTNMHText(b + 109, kOCTNewMemberHistoryFilenameBytes);
    uint16_t width = OCTNMHU16(b + 372);
    uint16_t height = OCTNMHU16(b + 374);
    const uint8_t *jpeg = b + kOCTNewMemberHistoryPreviewHeader;
    NSUInteger jpegLength = data.length - kOCTNewMemberHistoryPreviewHeader;
    if (jpegLength < 3 || jpeg[0] != 0xFF || jpeg[1] != 0xD8 || jpeg[2] != 0xFF
        || width < 1 || width > kOCTNewMemberHistoryPreviewSideMax
        || height < 1 || height > kOCTNewMemberHistoryPreviewSideMax
        || ! [self isPhoto:filename]) {
        return nil;
    }
    return [[OCTNewMemberHistoryPreview alloc] initWithSession:OCTNMHU32(b + 8)
                                                         msgId:[data subdataWithRange:NSMakeRange(12, 32)]
                                                        author:[self upperHexOfData:[data subdataWithRange:NSMakeRange(44, 32)]]
                                                            ts:OCTNMHU64(b + 76)
                                                          name:OCTNMHText(b + 84, kOCTNewMemberHistoryNameBytes)
                                                      filename:filename
                                                          size:OCTNMHU64(b + 364)
                                                         width:width
                                                        height:height
                                                          jpeg:[data subdataWithRange:NSMakeRange(kOCTNewMemberHistoryPreviewHeader, jpegLength)]];
}

+ (OCTNewMemberHistoryVoice *)readVoice:(NSData *)data
{
    if (! [self isPacket:data withId:kOCTNewMemberHistoryPacketVoice] || data.length != kOCTNewMemberHistoryVoiceSize) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    NSString *filename = OCTNMHText(b + 109, kOCTNewMemberHistoryFilenameBytes);
    uint32_t size = OCTNMHU32(b + 364);
    uint16_t chunks = OCTNMHU16(b + 368);
    if (size < 1 || size > kOCTNewMemberHistoryVoiceMax || chunks != [self chunksOfSize:size] || ! [self isVoiceNote:filename]) {
        return nil;
    }
    return [[OCTNewMemberHistoryVoice alloc] initWithSession:OCTNMHU32(b + 8)
                                                       msgId:[data subdataWithRange:NSMakeRange(12, 32)]
                                                      author:[self upperHexOfData:[data subdataWithRange:NSMakeRange(44, 32)]]
                                                          ts:OCTNMHU64(b + 76)
                                                        name:OCTNMHText(b + 84, kOCTNewMemberHistoryNameBytes)
                                                    filename:filename
                                                        size:size
                                                      chunks:chunks
                                                      sha256:[data subdataWithRange:NSMakeRange(370, 32)]];
}

+ (OCTNewMemberHistoryPart *)readPart:(NSData *)data
{
    if (! [self isPacket:data withId:kOCTNewMemberHistoryPacketPart]
        || data.length < kOCTNewMemberHistoryPartHeader + 1
        || data.length > kOCTNewMemberHistoryPartHeader + kOCTNewMemberHistoryChunkPayload) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    return [[OCTNewMemberHistoryPart alloc] initWithSession:OCTNMHU32(b + 8)
                                                      msgId:[data subdataWithRange:NSMakeRange(12, 32)]
                                                      index:OCTNMHU16(b + 44)
                                                    payload:[data subdataWithRange:NSMakeRange(kOCTNewMemberHistoryPartHeader,
                                                                                              data.length - kOCTNewMemberHistoryPartHeader)]];
}

+ (OCTNewMemberHistoryEnd *)readEnd:(NSData *)data
{
    if (! [self isPacket:data withId:kOCTNewMemberHistoryPacketEnd] || data.length != kOCTNewMemberHistoryEndSize) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    if (b[12] > OCTNewMemberHistoryStatusStopped) {
        return nil;
    }
    return [[OCTNewMemberHistoryEnd alloc] initWithSession:OCTNMHU32(b + 8)
                                                    status:(OCTNewMemberHistoryStatus)b[12]
                                                      rows:OCTNMHU16(b + 13)
                                                    newest:OCTNMHU64(b + 15)];
}

+ (OCTNewMemberHistorySetting)readSetting:(NSData *)data
{
    if (! [self isPacket:data withId:kOCTNewMemberHistoryPacketSetting] || data.length != kOCTNewMemberHistorySettingSize) {
        return OCTNewMemberHistorySettingUnknown;
    }
    uint8_t value = ((const uint8_t *)data.bytes)[8];
    if (value > 1) {
        return OCTNewMemberHistorySettingUnknown;
    }
    return value == 1 ? OCTNewMemberHistorySettingVisible : OCTNewMemberHistorySettingHidden;
}

+ (NSInteger)chunksOfSize:(uint64_t)size
{
    return (NSInteger)((size + kOCTNewMemberHistoryChunkPayload - 1) / kOCTNewMemberHistoryChunkPayload);
}

+ (BOOL)isPhoto:(NSString *)filename
{
    NSRange dot = [filename rangeOfString:@"." options:NSBackwardsSearch];
    if (dot.location == NSNotFound || dot.location == 0) {
        return NO;
    }
    NSString *extension = [[filename substringFromIndex:dot.location + 1] lowercaseString];
    return [@[@"jpg", @"jpeg", @"png", @"gif", @"heic", @"heif", @"webp"] containsObject:extension];
}

+ (BOOL)isVoiceNote:(NSString *)filename
{
    // KHANDAQ (14.12.2026): the one rule of a voice note's name (OCTPushPreview isVoiceNoteName:).
    return [OCTPushPreview isVoiceNoteName:filename];
}

+ (BOOL)isCommunityChatId:(NSString *)chatIdHex
{
    return chatIdHex.length > 0 && [chatIdHex caseInsensitiveCompare:kOCTNewMemberHistoryCommunityChatIdHex] == NSOrderedSame;
}

+ (OCTNewMemberHistorySetting)settingAfterChatId:(NSString *)chatIdHex
                                     fromFounder:(BOOL)fromFounder
                                            data:(NSData *)data
                                            held:(OCTNewMemberHistorySetting)held
{
    if ([self isCommunityChatId:chatIdHex]) {
        return OCTNewMemberHistorySettingVisible;
    }
    if (! fromFounder) {
        return held;
    }
    OCTNewMemberHistorySetting value = [self readSetting:data];
    return value == OCTNewMemberHistorySettingUnknown ? held : value;
}

+ (NSArray<NSString *> *)candidatesOfPeers:(NSArray<OCTNewMemberHistoryPeer *> *)peers asked:(NSArray<NSString *> *)asked
{
    NSMutableSet<NSString *> *done = [NSMutableSet set];
    for (NSString *key in asked) {
        [done addObject:key.uppercaseString];
    }
    NSMutableOrderedSet<NSString *> *keys = [NSMutableOrderedSet orderedSet];
    for (OCTNewMemberHistoryPeer *peer in peers) {
        NSString *key = peer.key.uppercaseString;
        if (peer.online && ! peer.own && ! peer.observer && key.length == 64 && [self dataOfHex:key] != nil
            && ! [done containsObject:key]) {
            [keys addObject:key];
        }
    }
    // Upper-case hex of one length sorts as its bytes do.
    return [keys.array sortedArrayUsingSelector:@selector(compare:)];
}

+ (OCTNewMemberHistoryForm)formOfRow:(OCTNewMemberHistoryRow *)row
{
    if (row.text) {
        return OCTNewMemberHistoryFormText;
    }
    if (row.bytes <= kOCTNewMemberHistoryWholeFileMax) {
        return OCTNewMemberHistoryFormWhole;
    }
    if ([self isVoiceNote:row.filename]) {
        return row.bytes <= kOCTNewMemberHistoryVoiceMax ? OCTNewMemberHistoryFormVoice : OCTNewMemberHistoryFormSkip;
    }
    if ([self isPhoto:row.filename] && row.preview >= 0 && (uint64_t)row.preview <= kOCTNewMemberHistoryPreviewMax) {
        return OCTNewMemberHistoryFormPreview;
    }
    return OCTNewMemberHistoryFormSkip;
}

+ (OCTNewMemberHistorySelection *)selectRows:(NSArray<OCTNewMemberHistoryRow *> *)rows
                                       since:(uint64_t)since
                                       until:(uint64_t)until
                                        most:(NSInteger)most
                                         now:(uint64_t)now
{
    const uint64_t low = MAX(since, now > kOCTNewMemberHistoryWindowSeconds ? now - kOCTNewMemberHistoryWindowSeconds : 0);
    const uint64_t high = until != 0 ? until : now + kOCTNewMemberHistoryClockSlackSeconds;
    const NSInteger take = MIN(most, kOCTNewMemberHistoryMostRows);
    NSMutableArray<NSNumber *> *eligible = [NSMutableArray array];

    for (NSUInteger i = 0; i < rows.count; i++) {
        OCTNewMemberHistoryRow *row = rows[i];
        if (! row.firstHand || row.privateRow || row.deleted || row.pending || ! row.hasAuthor
            || row.ts < low || row.ts >= high || [self formOfRow:row] == OCTNewMemberHistoryFormSkip) {
            continue;
        }
        [eligible addObject:@(i)];
    }
    // Newest first: by the time on the row, then by the order stored, the later first.
    [eligible sortUsingComparator:^NSComparisonResult(NSNumber *a, NSNumber *b) {
        uint64_t ta = rows[a.unsignedIntegerValue].ts;
        uint64_t tb = rows[b.unsignedIntegerValue].ts;
        if (ta != tb) {
            return ta > tb ? NSOrderedAscending : NSOrderedDescending;
        }
        return [b compare:a];
    }];

    NSMutableArray<OCTNewMemberHistoryPick *> *kept = [NSMutableArray array];
    uint64_t total = 0;
    for (NSInteger n = 0; n < (NSInteger)eligible.count && n < take; n++) {
        OCTNewMemberHistoryRow *row = rows[eligible[n].unsignedIntegerValue];
        OCTNewMemberHistoryForm form = [self formOfRow:row];
        uint64_t size = form == OCTNewMemberHistoryFormPreview ? (uint64_t)row.preview : row.bytes;
        if (total + size > kOCTNewMemberHistoryServeBytes) {
            if (form == OCTNewMemberHistoryFormText) {
                break;
            }
            continue;
        }
        total += size;
        [kept addObject:[[OCTNewMemberHistoryPick alloc] initWithRow:row form:form bytes:size]];
    }
    return [[OCTNewMemberHistorySelection alloc] initWithSend:kept.reverseObjectEnumerator.allObjects bytes:total];
}

+ (OCTNewMemberHistoryVerdict)verdictOfState:(OCTNewMemberHistoryServerState *)s
{
    if (s.setting == OCTNewMemberHistorySettingHidden) {
        return OCTNewMemberHistoryVerdictHidden;
    }
    if (s.setting != OCTNewMemberHistorySettingVisible) {
        return OCTNewMemberHistoryVerdictUnknown;
    }
    BOOL phoneLow = s.phone && ! s.charging && (s.battery < kOCTNewMemberHistoryBatteryMinPercent || s.saver);
    if (s.servingNow || s.lastHour >= kOCTNewMemberHistoryServesPerHour || s.lastDay >= kOCTNewMemberHistoryServesPerDay
        || s.servedAskerToday || phoneLow) {
        return OCTNewMemberHistoryVerdictBusy;
    }
    return s.rowsInWindow == 0 ? OCTNewMemberHistoryVerdictNothing : OCTNewMemberHistoryVerdictServing;
}

+ (OCTNewMemberHistoryAccept)acceptWithSessionOpen:(BOOL)sessionOpen
                                        fromServer:(BOOL)fromServer
                                             since:(uint64_t)since
                                               now:(uint64_t)now
                                         timestamp:(uint64_t)ts
{
    if (! sessionOpen || ! fromServer) {
        return OCTNewMemberHistoryAcceptToday;
    }
    uint64_t low = since > kOCTNewMemberHistoryClockSlackSeconds ? since - kOCTNewMemberHistoryClockSlackSeconds : 0;
    return ts >= low && ts <= now + kOCTNewMemberHistoryClockSlackSeconds
        ? OCTNewMemberHistoryAcceptSession
        : OCTNewMemberHistoryAcceptDrop;
}

+ (OCTNewMemberHistoryRequest *)nextAfterRequest:(OCTNewMemberHistoryRequest *)request
                                          status:(OCTNewMemberHistoryStatus)status
                                             got:(NSInteger)got
                                          newest:(uint64_t)newest
                                      answerRows:(NSInteger)answerRows
                                       coverFrom:(uint64_t)coverFrom
                                      servesDone:(NSInteger)servesDone
                                      probesDone:(NSInteger)probesDone
{
    if (servesDone >= kOCTNewMemberHistoryServesPerAttempt || probesDone >= kOCTNewMemberHistoryProbesPerAttempt) {
        return nil;
    }
    NSInteger left = request.most - got;
    if (status != OCTNewMemberHistoryStatusComplete) {
        if (got == 0) {
            return request;
        }
        return left <= 0 ? nil : [[OCTNewMemberHistoryRequest alloc] initWithSession:request.session
                                                                                since:newest
                                                                                until:request.until
                                                                                 most:left
                                                                                flags:request.flags];
    }
    if (answerRows >= request.most || coverFrom <= request.since || left <= 0) {
        return nil;
    }
    return [[OCTNewMemberHistoryRequest alloc] initWithSession:request.session
                                                         since:request.since
                                                         until:coverFrom
                                                          most:left
                                                         flags:request.flags];
}

+ (NSString *)upperHexOfData:(NSData *)data
{
    const uint8_t *bytes = data.bytes;
    NSMutableString *hex = [NSMutableString stringWithCapacity:data.length * 2];
    for (NSUInteger i = 0; i < data.length; i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

+ (NSData *)dataOfHex:(NSString *)hex
{
    if (hex.length % 2 != 0) {
        return nil;
    }
    NSMutableData *data = [NSMutableData dataWithLength:hex.length / 2];
    uint8_t *out = data.mutableBytes;
    for (NSUInteger i = 0; i < hex.length; i += 2) {
        int high = OCTNMHHexDigit([hex characterAtIndex:i]);
        int low = OCTNMHHexDigit([hex characterAtIndex:i + 1]);
        if (high < 0 || low < 0) {
            return nil;
        }
        out[i / 2] = (uint8_t)((high << 4) | low);
    }
    return data;
}

@end
