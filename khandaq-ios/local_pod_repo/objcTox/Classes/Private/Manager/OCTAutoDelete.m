// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTAutoDelete.h"

const int64_t kOCTAutoDeleteMinute = 60;
const int64_t kOCTAutoDeleteHour = 60 * 60;
const int64_t kOCTAutoDeleteDay = 24 * 60 * 60;
const int64_t kOCTAutoDeleteWeek = 7 * 24 * 60 * 60;
const int64_t kOCTAutoDeleteMonth = 31 * 24 * 60 * 60;
const int64_t kOCTAutoDeleteYear = 365 * 24 * 60 * 60;
const int64_t kOCTAutoDeleteMinPeriod = 60;
const int64_t kOCTAutoDeleteMaxPeriod = 365 * 24 * 60 * 60;

const int64_t kOCTAutoDeleteServeMarginMs = 60000;
const int64_t kOCTAutoDeletePrivateBindMs = 60000;
const int64_t kOCTAutoDeleteRelayWindowMs = 60000;
const NSUInteger kOCTAutoDeleteKeptChanges = 16;
const NSUInteger kOCTAutoDeleteResendMost = 32;
const int64_t kOCTAutoDeleteResendWindowMs = 7LL * 24 * 60 * 60 * 1000;
const int64_t kOCTAutoDeleteUnconfirmedAfterMs = 60000;
const NSUInteger kOCTAutoDeletePendingPerContact = 64;

const uint8_t kOCTAutoDeleteTimerPacketId = 165;
const uint8_t kOCTAutoDeleteEndPacketId = 166;
const uint8_t kOCTAutoDeleteGroupEndPacketId = 0x68;
const NSUInteger kOCTAutoDeleteTimerPacketLength = 21;
const NSUInteger kOCTAutoDeleteEndPacketLength = 49;
const NSUInteger kOCTAutoDeleteGroupEndPacketLength = 85;

NSString *const kOCTAutoDeleteLineOurSet = @"ourSet";
NSString *const kOCTAutoDeleteLineOurOff = @"ourOff";
NSString *const kOCTAutoDeleteLineOurDefault = @"ourDefault";
NSString *const kOCTAutoDeleteLineTheirSet = @"theirSet";
NSString *const kOCTAutoDeleteLineTheirOff = @"theirOff";
NSString *const kOCTAutoDeleteLineTheirDefault = @"theirDefault";
NSString *const kOCTAutoDeleteLineOwnSet = @"ownSet";
NSString *const kOCTAutoDeleteLineOwnOff = @"ownOff";
NSString *const kOCTAutoDeleteLineOwnDefault = @"ownDefault";

NSString *const kOCTAutoDeleteBeginsContact = @"contact";
NSString *const kOCTAutoDeleteBeginsGroupCreated = @"groupCreated";
NSString *const kOCTAutoDeleteBeginsGroupJoined = @"groupJoined";

static const uint8_t kMagic1 = 'K';
static const uint8_t kMagic2 = 'Q';
static const uint8_t kPersonVersion = 1;
static const uint8_t kGroupVersion = 2;
static const uint8_t kNgcMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kFlagByReceiver = 0x01;
static const uint8_t kFlagDefault = 0x02;
static const NSUInteger kAnchorLength = 32;
static NSString *const kRoleObserver = @"observer";

#pragma mark - Big-endian helpers

static void OCTADPutU32(NSMutableData *data, uint32_t value)
{
    const uint8_t bytes[4] = {(uint8_t)(value >> 24), (uint8_t)(value >> 16), (uint8_t)(value >> 8), (uint8_t)value};
    [data appendBytes:bytes length:4];
}

static void OCTADPutU64(NSMutableData *data, uint64_t value)
{
    OCTADPutU32(data, (uint32_t)(value >> 32));
    OCTADPutU32(data, (uint32_t)value);
}

static uint32_t OCTADU32(const uint8_t *b)
{
    return ((uint32_t)b[0] << 24) | ((uint32_t)b[1] << 16) | ((uint32_t)b[2] << 8) | (uint32_t)b[3];
}

static uint64_t OCTADU64(const uint8_t *b)
{
    return ((uint64_t)OCTADU32(b) << 32) | (uint64_t)OCTADU32(b + 4);
}

static BOOL OCTADIsZero(const uint8_t *b, NSUInteger from, NSUInteger count)
{
    for (NSUInteger i = from; i < from + count; i++) {
        if (b[i] != 0) {
            return NO;
        }
    }
    return YES;
}

static NSString *OCTADHex(NSData *data)
{
    const uint8_t *bytes = data.bytes;
    NSMutableString *hex = [NSMutableString stringWithCapacity:data.length * 2];
    for (NSUInteger i = 0; i < data.length; i++) {
        [hex appendFormat:@"%02X", bytes[i]];
    }
    return hex;
}

#pragma mark - Value types

@implementation OCTAutoDeleteName

- (instancetype)initWithUnit:(NSString *)unit count:(int64_t)count
{
    self = [super init];
    if (self) {
        _unit = [unit copy];
        _count = count;
    }
    return self;
}

/// Of the same class by its name: the tests hold objcTox twice (keepChanges says why).
static BOOL OCTADSameClass(id a, id b)
{
    return [NSStringFromClass([a class]) isEqualToString:NSStringFromClass([b class])];
}

- (BOOL)isEqual:(id)object
{
    if (! OCTADSameClass(self, object)) {
        return NO;
    }
    OCTAutoDeleteName *other = object;
    return [other.unit isEqualToString:self.unit] && other.count == self.count;
}

- (NSUInteger)hash
{
    return self.unit.hash * 31 + (NSUInteger)self.count;
}

- (NSString *)description
{
    return [NSString stringWithFormat:@"%lld %@", (long long)self.count, self.unit];
}

@end

@implementation OCTAutoDeleteTimer

+ (OCTAutoDeleteTimer *)unset
{
    return [[OCTAutoDeleteTimer alloc] initWithPeriod:0 version:0 changer:OCTAutoDeleteChangerNobody atMs:0 byDefault:NO];
}

- (instancetype)initWithPeriod:(int64_t)period
                       version:(int64_t)version
                       changer:(OCTAutoDeleteChanger)changer
                          atMs:(int64_t)atMs
                     byDefault:(BOOL)byDefault
{
    self = [super init];
    if (self) {
        _period = period;
        _version = version;
        _changer = changer;
        _atMs = atMs;
        _byDefault = byDefault;
    }
    return self;
}

- (BOOL)isOn
{
    return self.period > 0;
}

- (BOOL)isEqual:(id)object
{
    if (! OCTADSameClass(self, object)) {
        return NO;
    }
    OCTAutoDeleteTimer *t = object;
    return t.period == self.period && t.version == self.version && t.changer == self.changer && t.atMs == self.atMs
           && t.byDefault == self.byDefault;
}

- (NSUInteger)hash
{
    return (NSUInteger)(self.period * 31 + self.version * 17 + self.atMs + self.changer * 7 + (self.byDefault ? 1 : 0));
}

- (NSString *)description
{
    return [NSString stringWithFormat:@"Timer{period=%lld, version=%lld, changer=%ld, at=%lld, default=%d}",
            (long long)self.period, (long long)self.version, (long)self.changer, (long long)self.atMs, self.byDefault];
}

@end

@interface OCTAutoDeleteTimerPacket ()
- (instancetype)initWithPeriod:(int64_t)period
                       version:(int64_t)version
                          atMs:(int64_t)atMs
                    byReceiver:(BOOL)byReceiver
                     byDefault:(BOOL)byDefault;
@end

@implementation OCTAutoDeleteTimerPacket

- (instancetype)initWithPeriod:(int64_t)period
                       version:(int64_t)version
                          atMs:(int64_t)atMs
                    byReceiver:(BOOL)byReceiver
                     byDefault:(BOOL)byDefault
{
    self = [super init];
    if (self) {
        _period = period;
        _version = version;
        _atMs = atMs;
        _byReceiver = byReceiver;
        _byDefault = byDefault;
    }
    return self;
}

@end

@implementation OCTAutoDeleteEndPacket

- (instancetype)initWithKind:(OCTAutoDeleteKind)kind
                      anchor:(NSData *)anchor
                      author:(nullable NSData *)author
                 sentSeconds:(int64_t)sentSeconds
                      period:(int64_t)period
{
    self = [super init];
    if (self) {
        _kind = kind;
        _anchor = [anchor copy];
        _author = [author copy];
        _sentSeconds = sentSeconds;
        _period = period;
    }
    return self;
}

- (NSString *)anchorHex
{
    return OCTADHex(self.anchor);
}

- (nullable NSString *)authorHex
{
    return self.author ? OCTADHex(self.author) : nil;
}

@end

@interface OCTAutoDeleteOutcome ()
- (instancetype)initWithHeld:(OCTAutoDeleteTimer *)held
                        line:(nullable NSString *)line
                       sends:(BOOL)sends
                   confirmed:(nullable NSNumber *)confirmed;
@end

@implementation OCTAutoDeleteOutcome

- (instancetype)initWithHeld:(OCTAutoDeleteTimer *)held
                        line:(nullable NSString *)line
                       sends:(BOOL)sends
                   confirmed:(nullable NSNumber *)confirmed
{
    self = [super init];
    if (self) {
        _held = held;
        _line = [line copy];
        _sends = sends;
        _confirmed = confirmed;
    }
    return self;
}

@end

@implementation OCTAutoDeleteChange

- (instancetype)initWithVersion:(int64_t)version period:(int64_t)period atMs:(int64_t)atMs
{
    return [self initWithVersion:version period:period atMs:atMs changer:OCTAutoDeleteChangerNobody byDefault:NO];
}

- (instancetype)initWithVersion:(int64_t)version
                         period:(int64_t)period
                           atMs:(int64_t)atMs
                        changer:(OCTAutoDeleteChanger)changer
                      byDefault:(BOOL)byDefault
{
    self = [super init];
    if (self) {
        _version = version;
        _period = period;
        _atMs = atMs;
        _changer = changer;
        _byDefault = byDefault;
    }
    return self;
}

@end

@implementation OCTAutoDeleteHeldEnd

- (instancetype)initWithFirstHand:(BOOL)firstHand expiresMs:(int64_t)expiresMs
{
    self = [super init];
    if (self) {
        _firstHand = firstHand;
        _expiresMs = expiresMs;
    }
    return self;
}

@end

@implementation OCTAutoDeleteOwn

- (instancetype)initWithIdentifier:(NSString *)identifier sentSeconds:(int64_t)sentSeconds expiresMs:(int64_t)expiresMs
{
    return [self initWithIdentifier:identifier sentSeconds:sentSeconds expiresMs:expiresMs isPrivate:NO];
}

- (instancetype)initWithIdentifier:(NSString *)identifier
                       sentSeconds:(int64_t)sentSeconds
                         expiresMs:(int64_t)expiresMs
                         isPrivate:(BOOL)isPrivate
{
    self = [super init];
    if (self) {
        _identifier = [identifier copy];
        _sentSeconds = sentSeconds;
        _expiresMs = expiresMs;
        _isPrivate = isPrivate;
    }
    return self;
}

@end

@implementation OCTAutoDeletePrivateText

- (instancetype)initWithArrivedMs:(int64_t)arrivedMs anchorHex:(nullable NSString *)anchorHex
{
    self = [super init];
    if (self) {
        _arrivedMs = arrivedMs;
        _anchorHex = [anchorHex.uppercaseString copy];
    }
    return self;
}

@end

#pragma mark - The rules

@implementation OCTAutoDelete

+ (NSArray<NSNumber *> *)offered
{
    return @[@0, @(kOCTAutoDeleteHour), @(kOCTAutoDeleteDay), @(kOCTAutoDeleteWeek), @(kOCTAutoDeleteMonth)];
}

+ (NSArray<NSNumber *> *)other
{
    const int64_t h = kOCTAutoDeleteHour, d = kOCTAutoDeleteDay, w = kOCTAutoDeleteWeek, m = kOCTAutoDeleteMonth;
    return @[@(2 * h), @(3 * h), @(6 * h), @(12 * h), @(2 * d), @(3 * d), @(4 * d), @(5 * d), @(6 * d), @(2 * w),
             @(3 * w), @(2 * m), @(3 * m), @(4 * m), @(5 * m), @(6 * m), @(7 * m), @(8 * m), @(9 * m), @(10 * m),
             @(11 * m), @(kOCTAutoDeleteYear)];
}

#pragma mark Periods

+ (BOOL)isValidPeriod:(int64_t)seconds
{
    return seconds >= kOCTAutoDeleteMinPeriod && seconds <= kOCTAutoDeleteMaxPeriod && seconds % kOCTAutoDeleteMinute == 0;
}

+ (OCTAutoDeleteName *)nameOfPeriod:(int64_t)seconds
{
    if (seconds == 0) {
        return [[OCTAutoDeleteName alloc] initWithUnit:@"off" count:0];
    }
    if (seconds % kOCTAutoDeleteDay == 0) {
        const int64_t days = seconds / kOCTAutoDeleteDay;
        if (days == 365) {
            return [[OCTAutoDeleteName alloc] initWithUnit:@"year" count:1];
        }
        if (days % 31 == 0) {
            return [[OCTAutoDeleteName alloc] initWithUnit:@"month" count:days / 31];
        }
        if (days % 7 == 0) {
            return [[OCTAutoDeleteName alloc] initWithUnit:@"week" count:days / 7];
        }
        return [[OCTAutoDeleteName alloc] initWithUnit:@"day" count:days];
    }
    if (seconds % kOCTAutoDeleteHour == 0) {
        return [[OCTAutoDeleteName alloc] initWithUnit:@"hour" count:seconds / kOCTAutoDeleteHour];
    }
    return [[OCTAutoDeleteName alloc] initWithUnit:@"minute" count:seconds / kOCTAutoDeleteMinute];
}

+ (OCTAutoDeleteName *)remainingUntil:(int64_t)expiresMs now:(int64_t)nowMs
{
    const int64_t left = (expiresMs - nowMs) / 1000;
    if (left >= kOCTAutoDeleteDay) {
        return [[OCTAutoDeleteName alloc] initWithUnit:@"day" count:left / kOCTAutoDeleteDay];
    }
    if (left >= kOCTAutoDeleteHour) {
        return [[OCTAutoDeleteName alloc] initWithUnit:@"hour" count:left / kOCTAutoDeleteHour];
    }
    return [[OCTAutoDeleteName alloc] initWithUnit:@"minute" count:MAX((int64_t)1, left / kOCTAutoDeleteMinute)];
}

#pragma mark Packets

+ (NSData *)timerPacketWithPeriod:(int64_t)period
                          version:(int64_t)version
                             atMs:(int64_t)atMs
                       byReceiver:(BOOL)byReceiver
                        byDefault:(BOOL)byDefault
{
    NSMutableData *data = [NSMutableData dataWithCapacity:kOCTAutoDeleteTimerPacketLength];
    const uint8_t head[4] = {kOCTAutoDeleteTimerPacketId, kMagic1, kMagic2, kPersonVersion};
    [data appendBytes:head length:4];
    OCTADPutU32(data, (uint32_t)period);
    OCTADPutU32(data, (uint32_t)version);
    OCTADPutU64(data, (uint64_t)atMs);
    const uint8_t flags = (byReceiver ? kFlagByReceiver : 0) | (byDefault ? kFlagDefault : 0);
    [data appendBytes:&flags length:1];
    return data;
}

+ (NSData *)timerPacketOfTimer:(OCTAutoDeleteTimer *)held
{
    return [self timerPacketWithPeriod:held.period
                               version:held.version
                                  atMs:held.atMs
                            byReceiver:(held.changer == OCTAutoDeleteChangerThem)
                             byDefault:held.byDefault];
}

+ (nullable OCTAutoDeleteTimerPacket *)readTimerPacket:(NSData *)data
{
    if (data.length != kOCTAutoDeleteTimerPacketLength) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    if (b[0] != kOCTAutoDeleteTimerPacketId || b[1] != kMagic1 || b[2] != kMagic2 || b[3] != kPersonVersion) {
        return nil;
    }
    const int64_t period = OCTADU32(b + 4);
    const int64_t version = OCTADU32(b + 8);
    const int64_t atMs = (int64_t)OCTADU64(b + 12);
    const uint8_t flags = b[20];
    if ((period != 0 && ! [self isValidPeriod:period]) || version == 0 || atMs == 0) {
        return nil;
    }
    return [[OCTAutoDeleteTimerPacket alloc] initWithPeriod:period
                                                    version:version
                                                       atMs:atMs
                                                 byReceiver:(flags & kFlagByReceiver) != 0
                                                  byDefault:(flags & kFlagDefault) != 0];
}

+ (nullable NSData *)endPacketWithKind:(OCTAutoDeleteKind)kind
                                anchor:(NSData *)anchor
                           sentSeconds:(int64_t)sentSeconds
                                period:(int64_t)period
{
    if (anchor.length != kAnchorLength) {
        return nil;
    }
    NSMutableData *data = [NSMutableData dataWithCapacity:kOCTAutoDeleteEndPacketLength];
    const uint8_t head[5] = {kOCTAutoDeleteEndPacketId, kMagic1, kMagic2, kPersonVersion, kind};
    [data appendBytes:head length:5];
    [data appendData:anchor];
    OCTADPutU64(data, (uint64_t)sentSeconds);
    OCTADPutU32(data, (uint32_t)period);
    return data;
}

+ (nullable OCTAutoDeleteEndPacket *)readEndPacket:(NSData *)data
{
    if (data.length != kOCTAutoDeleteEndPacketLength) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    if (b[0] != kOCTAutoDeleteEndPacketId || b[1] != kMagic1 || b[2] != kMagic2 || b[3] != kPersonVersion) {
        return nil;
    }
    const uint8_t kind = b[4];
    const int64_t sent = (int64_t)OCTADU64(b + 5 + kAnchorLength);
    const int64_t period = OCTADU32(b + 5 + kAnchorLength + 8);
    if ((kind != OCTAutoDeleteKindText && kind != OCTAutoDeleteKindFile) || OCTADIsZero(b, 5, kAnchorLength) || sent <= 0
        || ! [self isValidPeriod:period]) {
        return nil;
    }
    return [[OCTAutoDeleteEndPacket alloc] initWithKind:(OCTAutoDeleteKind)kind
                                                 anchor:[data subdataWithRange:NSMakeRange(5, kAnchorLength)]
                                                 author:nil
                                            sentSeconds:sent
                                                 period:period];
}

+ (nullable NSData *)groupEndPacketWithKind:(OCTAutoDeleteKind)kind
                                     anchor:(NSData *)anchor
                                     author:(NSData *)author
                                sentSeconds:(int64_t)sentSeconds
                                     period:(int64_t)period
{
    if (anchor.length != kAnchorLength || author.length != kAnchorLength) {
        return nil;
    }
    NSMutableData *data = [NSMutableData dataWithCapacity:kOCTAutoDeleteGroupEndPacketLength];
    [data appendBytes:kNgcMagic length:sizeof(kNgcMagic)];
    const uint8_t head[3] = {kGroupVersion, kOCTAutoDeleteGroupEndPacketId, kind};
    [data appendBytes:head length:3];
    [data appendData:anchor];
    [data appendData:author];
    OCTADPutU64(data, (uint64_t)sentSeconds);
    OCTADPutU32(data, (uint32_t)period);
    return data;
}

+ (nullable OCTAutoDeleteEndPacket *)readGroupEndPacket:(NSData *)data
{
    if (data.length != kOCTAutoDeleteGroupEndPacketLength) {
        return nil;
    }
    const uint8_t *b = data.bytes;
    if (memcmp(b, kNgcMagic, sizeof(kNgcMagic)) != 0 || b[6] != kGroupVersion || b[7] != kOCTAutoDeleteGroupEndPacketId) {
        return nil;
    }
    const uint8_t kind = b[8];
    const NSUInteger anchorAt = 9;
    const NSUInteger authorAt = anchorAt + kAnchorLength;
    const NSUInteger tailAt = authorAt + kAnchorLength;
    const int64_t sent = (int64_t)OCTADU64(b + tailAt);
    const int64_t period = OCTADU32(b + tailAt + 8);
    if ((kind != OCTAutoDeleteKindText && kind != OCTAutoDeleteKindFile && kind != OCTAutoDeleteKindPrivate)
        || OCTADIsZero(b, authorAt, kAnchorLength) || sent <= 0 || ! [self isValidPeriod:period]
        || OCTADIsZero(b, anchorAt, kAnchorLength)) {
        return nil;
    }
    // A text's anchor, of the group or private: its 4-byte id, then 28 zero bytes.
    if (kind != OCTAutoDeleteKindFile && ! OCTADIsZero(b, anchorAt + 4, kAnchorLength - 4)) {
        return nil;
    }
    return [[OCTAutoDeleteEndPacket alloc] initWithKind:(OCTAutoDeleteKind)kind
                                                 anchor:[data subdataWithRange:NSMakeRange(anchorAt, kAnchorLength)]
                                                 author:[data subdataWithRange:NSMakeRange(authorAt, kAnchorLength)]
                                            sentSeconds:sent
                                                 period:period];
}

+ (NSData *)textAnchorOfGroupMessageId:(uint32_t)messageId
{
    NSMutableData *data = [NSMutableData dataWithLength:kAnchorLength];
    uint8_t *b = data.mutableBytes;
    b[0] = (uint8_t)(messageId >> 24);
    b[1] = (uint8_t)(messageId >> 16);
    b[2] = (uint8_t)(messageId >> 8);
    b[3] = (uint8_t)messageId;
    return data;
}

+ (nullable NSData *)anchorFromHex:(nullable NSString *)hex
{
    if (hex.length != kAnchorLength * 2) {
        return nil;
    }
    NSMutableData *data = [NSMutableData dataWithLength:kAnchorLength];
    uint8_t *b = data.mutableBytes;
    for (NSUInteger i = 0; i < kAnchorLength; i++) {
        unsigned int value = 0;
        NSScanner *scanner = [NSScanner scannerWithString:[hex substringWithRange:NSMakeRange(i * 2, 2)]];
        if (! [scanner scanHexInt:&value] || ! scanner.isAtEnd) {
            return nil;
        }
        b[i] = (uint8_t)value;
    }
    return data;
}

+ (NSString *)hexOfData:(NSData *)data
{
    return OCTADHex(data);
}

#pragma mark Who may have a timer

+ (BOOL)offersTimerToPerson:(BOOL)person
                      saved:(BOOL)saved
                  community:(BOOL)community
                    contact:(BOOL)contact
                    blocked:(BOOL)blocked
                     member:(BOOL)member
                       role:(nullable NSString *)role
{
    if (saved || community) {
        return NO;
    }
    if (person) {
        return contact && ! blocked;
    }
    return member && ! [kRoleObserver isEqualToString:role];
}

#pragma mark The timer of a chat with a person

+ (NSString *)lineOfPeriod:(int64_t)period byDefault:(BOOL)byDefault ours:(BOOL)ours
{
    if (ours) {
        return period == 0 ? kOCTAutoDeleteLineOurOff : (byDefault ? kOCTAutoDeleteLineOurDefault : kOCTAutoDeleteLineOurSet);
    }
    return period == 0 ? kOCTAutoDeleteLineTheirOff : (byDefault ? kOCTAutoDeleteLineTheirDefault : kOCTAutoDeleteLineTheirSet);
}

+ (BOOL)isSameChange:(OCTAutoDeleteTimer *)a as:(OCTAutoDeleteTimer *)b
{
    return a.version == b.version && a.changer == b.changer && a.atMs == b.atMs;
}

+ (BOOL)change:(OCTAutoDeleteTimer *)candidate winsOver:(OCTAutoDeleteTimer *)held meKeyLower:(BOOL)meKeyLower
{
    if (held.version == 0) {
        return YES;
    }
    if (candidate.version != held.version) {
        return candidate.version > held.version;
    }
    if (candidate.atMs != held.atMs) {
        return candidate.atMs > held.atMs;
    }
    return candidate.changer != held.changer && ((candidate.changer == OCTAutoDeleteChangerMe) == meKeyLower);
}

+ (OCTAutoDeleteOutcome *)setHeld:(OCTAutoDeleteTimer *)held period:(int64_t)period nowMs:(int64_t)nowMs byDefault:(BOOL)byDefault
{
    if ((held.version == 0 && period == 0) || (held.version > 0 && period == held.period)) {
        return [[OCTAutoDeleteOutcome alloc] initWithHeld:held line:nil sends:NO confirmed:nil];
    }
    OCTAutoDeleteTimer *made = [[OCTAutoDeleteTimer alloc] initWithPeriod:period
                                                                  version:held.version + 1
                                                                  changer:OCTAutoDeleteChangerMe
                                                                     atMs:nowMs
                                                                byDefault:byDefault];
    return [[OCTAutoDeleteOutcome alloc] initWithHeld:made
                                                 line:[self lineOfPeriod:period byDefault:byDefault ours:YES]
                                                sends:YES
                                            confirmed:@NO];
}

+ (OCTAutoDeleteOutcome *)takeHeld:(OCTAutoDeleteTimer *)held packet:(NSData *)data meKeyLower:(BOOL)meKeyLower
{
    OCTAutoDeleteTimerPacket *read = [self readTimerPacket:data];
    if (! read) {
        return [[OCTAutoDeleteOutcome alloc] initWithHeld:held line:nil sends:NO confirmed:nil];
    }
    OCTAutoDeleteTimer *candidate =
        [[OCTAutoDeleteTimer alloc] initWithPeriod:read.period
                                           version:read.version
                                           changer:(read.byReceiver ? OCTAutoDeleteChangerMe : OCTAutoDeleteChangerThem)
                                              atMs:read.atMs
                                         byDefault:read.byDefault];
    if ([self isSameChange:candidate as:held]) {
        if (candidate.period != held.period) {
            return [[OCTAutoDeleteOutcome alloc] initWithHeld:held line:nil sends:NO confirmed:nil];
        }
        return [[OCTAutoDeleteOutcome alloc] initWithHeld:held line:nil sends:NO confirmed:@YES];
    }
    if ([self change:candidate winsOver:held meKeyLower:meKeyLower]) {
        NSString *line = [self lineOfPeriod:candidate.period
                                  byDefault:candidate.byDefault
                                       ours:(candidate.changer == OCTAutoDeleteChangerMe)];
        return [[OCTAutoDeleteOutcome alloc] initWithHeld:candidate line:line sends:YES confirmed:@YES];
    }
    return [[OCTAutoDeleteOutcome alloc] initWithHeld:held line:nil sends:YES confirmed:@NO];
}

+ (BOOL)isKey:(NSString *)ourKey lowerThan:(NSString *)theirKey
{
    return [ourKey.uppercaseString compare:theirKey.uppercaseString options:NSLiteralSearch] == NSOrderedAscending;
}

#pragma mark Our own timer in a group

+ (nullable NSString *)ownLineFromPeriod:(int64_t)heldPeriod toPeriod:(int64_t)period byDefault:(BOOL)byDefault
{
    if (period == heldPeriod) {
        return nil;
    }
    return period == 0 ? kOCTAutoDeleteLineOwnOff : (byDefault ? kOCTAutoDeleteLineOwnDefault : kOCTAutoDeleteLineOwnSet);
}

#pragma mark When a message goes

+ (int64_t)periodAtTimeMs:(int64_t)timeMs changes:(nullable NSArray<OCTAutoDeleteChange *> *)changes
{
    OCTAutoDeleteChange *best = nil;
    for (OCTAutoDeleteChange *change in changes) {
        if (change.atMs <= timeMs && (best == nil || change.version > best.version)) {
            best = change;
        }
    }
    return best ? best.period : 0;
}

+ (NSArray *)keepChanges:(nullable NSArray<OCTAutoDeleteChange *> *)changes
                   taken:(OCTAutoDeleteChange *)taken
{
    NSMutableArray<OCTAutoDeleteChange *> *all = [NSMutableArray arrayWithArray:changes ?: @[]];
    [all addObject:taken];
    [all sortWithOptions:NSSortStable usingComparator:^NSComparisonResult(OCTAutoDeleteChange *a, OCTAutoDeleteChange *b) {
        if (a.version != b.version) {
            return a.version < b.version ? NSOrderedAscending : NSOrderedDescending;
        }
        if (a.atMs != b.atMs) {
            return a.atMs < b.atMs ? NSOrderedAscending : NSOrderedDescending;
        }
        return NSOrderedSame;
    }];
    const NSUInteger from = all.count > kOCTAutoDeleteKeptChanges ? all.count - kOCTAutoDeleteKeptChanges : 0;
    return [all subarrayWithRange:NSMakeRange(from, all.count - from)];
}

+ (int64_t)personEndOurs:(BOOL)ours
                  timeMs:(int64_t)timeMs
               arrivedMs:(int64_t)arrivedMs
                     end:(nullable OCTAutoDeleteEndPacket *)end
                 changes:(nullable NSArray<OCTAutoDeleteChange *> *)changes
{
    if (end) {
        const int64_t sentMs = end.sentSeconds * 1000;
        const int64_t from = ours ? sentMs : MIN(sentMs, arrivedMs);
        return from + end.period * 1000;
    }
    const int64_t period = [self periodAtTimeMs:timeMs changes:changes];
    if (period == 0) {
        return 0;
    }
    return (ours ? timeMs : MIN(timeMs, arrivedMs)) + period * 1000;
}

+ (int64_t)groupEndOurs:(BOOL)ours arrivedMs:(int64_t)arrivedMs end:(nullable OCTAutoDeleteEndPacket *)end
{
    if (! end) {
        return 0;
    }
    const int64_t sentMs = end.sentSeconds * 1000;
    const int64_t from = ours ? sentMs : MIN(sentMs, arrivedMs);
    return from + end.period * 1000;
}

+ (BOOL)keepsExpires:(int64_t)expiresMs nowMs:(int64_t)nowMs
{
    return expiresMs == 0 || expiresMs > nowMs;
}

+ (BOOL)servesExpires:(int64_t)expiresMs nowMs:(int64_t)nowMs
{
    return expiresMs == 0 || expiresMs - nowMs > kOCTAutoDeleteServeMarginMs;
}

+ (OCTAutoDeleteHeldEnd *)takeEndHeld:(nullable OCTAutoDeleteHeldEnd *)held incoming:(OCTAutoDeleteHeldEnd *)incoming
{
    if (! held) {
        return incoming;
    }
    if (! held.firstHand && incoming.firstHand) {
        return incoming;
    }
    return held;
}

+ (NSArray *)resendOwn:(NSArray<OCTAutoDeleteOwn *> *)own nowMs:(int64_t)nowMs
{
    NSMutableArray<OCTAutoDeleteOwn *> *alive = [NSMutableArray new];
    for (OCTAutoDeleteOwn *m in own) {
        if (! m.isPrivate && m.sentSeconds * 1000 >= nowMs - kOCTAutoDeleteResendWindowMs
            && m.expiresMs - nowMs > kOCTAutoDeleteServeMarginMs) {
            [alive addObject:m];
        }
    }
    [alive sortWithOptions:NSSortStable usingComparator:^NSComparisonResult(OCTAutoDeleteOwn *a, OCTAutoDeleteOwn *b) {
        if (a.sentSeconds != b.sentSeconds) {
            return a.sentSeconds < b.sentSeconds ? NSOrderedAscending : NSOrderedDescending;
        }
        return [a.identifier compare:b.identifier options:NSLiteralSearch];
    }];
    const NSUInteger from = alive.count > kOCTAutoDeleteResendMost ? alive.count - kOCTAutoDeleteResendMost : 0;
    return [alive subarrayWithRange:NSMakeRange(from, alive.count - from)];
}

+ (NSInteger)bindPrivateEndAnchor:(NSString *)anchorHex
                        arrivedMs:(int64_t)arrivedMs
                        privately:(BOOL)privately
                        firstHand:(BOOL)firstHand
                            texts:(NSArray<OCTAutoDeletePrivateText *> *)texts
                      takesAnchor:(nullable BOOL *)takesAnchor
{
    if (takesAnchor) {
        *takesAnchor = NO;
    }
    if (! privately || ! firstHand || anchorHex.length == 0) {
        return -1;
    }
    NSString *anchor = anchorHex.uppercaseString;
    for (NSInteger i = (NSInteger)texts.count - 1; i >= 0; i--) {
        if ([texts[(NSUInteger)i].anchorHex isEqualToString:anchor]) {
            return i;
        }
    }
    for (NSInteger i = (NSInteger)texts.count - 1; i >= 0; i--) {
        OCTAutoDeletePrivateText *text = texts[(NSUInteger)i];
        const int64_t before = arrivedMs - text.arrivedMs;
        if (text.anchorHex == nil && before >= 0 && before <= kOCTAutoDeletePrivateBindMs) {
            if (takesAnchor) {
                *takesAnchor = YES;
            }
            return i;
        }
    }
    return -1;
}

+ (BOOL)takesGroupEndFrom:(NSString *)senderKey
                   author:(NSString *)authorKey
                privately:(BOOL)privately
                arrivedMs:(int64_t)arrivedMs
                 servedBy:(nullable NSString *)servedByKey
                 storedMs:(int64_t)storedMs
{
    if (senderKey.length == 0 || authorKey.length == 0) {
        return NO;
    }
    if ([senderKey caseInsensitiveCompare:authorKey] == NSOrderedSame) {
        return YES;
    }
    if (! privately || servedByKey.length == 0 || [servedByKey caseInsensitiveCompare:senderKey] != NSOrderedSame) {
        return NO;
    }
    const int64_t apart = arrivedMs >= storedMs ? arrivedMs - storedMs : storedMs - arrivedMs;
    return apart <= kOCTAutoDeleteRelayWindowMs;
}

#pragma mark A chat that begins

+ (nullable OCTAutoDeleteTimer *)defaultTimerBegins:(NSString *)begins defaultPeriod:(int64_t)defaultPeriod nowMs:(int64_t)nowMs
{
    if (defaultPeriod == 0 || ! [kOCTAutoDeleteBeginsContact isEqualToString:begins]) {
        return nil;
    }
    return [[OCTAutoDeleteTimer alloc] initWithPeriod:defaultPeriod
                                              version:1
                                              changer:OCTAutoDeleteChangerMe
                                                 atMs:nowMs
                                            byDefault:YES];
}

+ (int64_t)defaultOwnBegins:(NSString *)begins defaultPeriod:(int64_t)defaultPeriod
{
    if ([kOCTAutoDeleteBeginsGroupCreated isEqualToString:begins] || [kOCTAutoDeleteBeginsGroupJoined isEqualToString:begins]) {
        return defaultPeriod;
    }
    return 0;
}

@end
