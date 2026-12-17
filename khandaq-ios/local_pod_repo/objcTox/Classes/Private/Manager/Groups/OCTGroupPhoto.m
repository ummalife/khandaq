// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupPhoto.h"

#import "OCTToxConstants.h"

#import <CommonCrypto/CommonDigest.h>
#import <ImageIO/ImageIO.h>

static const uint8_t kOCTGroupPhotoMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTGroupPhotoVersion = 0x02;
static const NSUInteger kOCTGroupPhotoHead = 8;
static const NSUInteger kOCTGroupPhotoDigestLength = 32;
static const int64_t kOCTGroupPhotoDaySeconds = 86400;
static const int64_t kOCTGroupPhotoMinuteSeconds = 60;

const uint8_t kOCTGroupPhotoPacketState = 0x6A;
const uint8_t kOCTGroupPhotoPacketAsk = 0x6B;
const uint8_t kOCTGroupPhotoPacketPhoto = 0x6C;
const NSUInteger kOCTGroupPhotoStateLength = 53;
const NSUInteger kOCTGroupPhotoAskLength = 40;
const NSUInteger kOCTGroupPhotoPhotoHead = 40;
const NSUInteger kOCTGroupPhotoMaxBytes = 36701;
const NSUInteger kOCTGroupPhotoSide = 512;
const NSUInteger kOCTGroupPhotoSideMax = 1024;
const NSUInteger kOCTGroupPhotoSourceSideMin = 64;
const uint64_t kOCTGroupPhotoClockSlackSeconds = 300;
const NSTimeInterval kOCTGroupPhotoJoinDelaySeconds = 5;
const NSTimeInterval kOCTGroupPhotoJoinJitterSeconds = 6;
const NSTimeInterval kOCTGroupPhotoAskWaitSeconds = 10;
const NSUInteger kOCTGroupPhotoAsksPerState = 3;
const NSUInteger kOCTGroupPhotoTakesPerDay = 20;
const uint64_t kOCTGroupPhotoAnswerPeerSeconds = 60;
const NSUInteger kOCTGroupPhotoAnswersPerMinute = 30;
const NSTimeInterval kOCTGroupPhotoChangeSeconds = 30;
const uint8_t kOCTGroupPhotoFlagChange = 0x01;

NSString *const kOCTGroupPhotoReasonNotThisPacket = @"notThisPacket";
NSString *const kOCTGroupPhotoReasonLength = @"length";
NSString *const kOCTGroupPhotoReasonTime = @"time";
NSString *const kOCTGroupPhotoReasonSize = @"size";
NSString *const kOCTGroupPhotoReasonRemovalMismatch = @"removalMismatch";
NSString *const kOCTGroupPhotoReasonHash = @"hash";
NSString *const kOCTGroupPhotoReasonNotJpeg = @"notJpeg";
NSString *const kOCTGroupPhotoReasonHashMismatch = @"hashMismatch";
NSString *const kOCTGroupPhotoReasonSides = @"sides";
NSString *const kOCTGroupPhotoReasonUndecodable = @"undecodable";
NSString *const kOCTGroupPhotoReasonRole = @"role";
NSString *const kOCTGroupPhotoReasonCommunity = @"community";
NSString *const kOCTGroupPhotoReasonFuture = @"future";
NSString *const kOCTGroupPhotoReasonAlreadyHeld = @"alreadyHeld";
NSString *const kOCTGroupPhotoReasonNotTheStateHeld = @"notTheStateHeld";
NSString *const kOCTGroupPhotoReasonBudget = @"budget";
NSString *const kOCTGroupPhotoReasonPeerPace = @"peerPace";
NSString *const kOCTGroupPhotoReasonPace = @"pace";
NSString *const kOCTGroupPhotoReasonCannotSend = @"cannotSend";

static BOOL OCTGroupPhotoIsZero(NSData *digest)
{
    const uint8_t *bytes = digest.bytes;
    for (NSUInteger i = 0; i < digest.length; i++) {
        if (bytes[i] != 0) {
            return NO;
        }
    }
    return YES;
}

static NSData *OCTGroupPhotoZeroDigest(void)
{
    static NSData *zero;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        zero = [NSMutableData dataWithLength:kOCTGroupPhotoDigestLength];
    });
    return zero;
}

static uint16_t OCTGroupPhotoU16(const uint8_t *d, NSUInteger at)
{
    return (uint16_t)(((uint16_t)d[at] << 8) | d[at + 1]);
}

/// The times less than `span` seconds before now; signed, so a time after now counts too, as in the reference.
static NSUInteger OCTGroupPhotoWithin(NSArray<NSNumber *> *times, uint64_t now, int64_t span)
{
    NSUInteger count = 0;
    for (NSNumber *t in times) {
        if ((int64_t)now - t.longLongValue < span) {
            count++;
        }
    }
    return count;
}

#pragma mark - The state and what is read

@implementation OCTGroupPhotoState

- (instancetype)initWithSetAt:(uint64_t)setAt size:(uint32_t)size digest:(NSData *)digest
{
    self = [super init];
    if (self) {
        _setAt = setAt;
        _size = size;
        _digest = [digest copy];
    }
    return self;
}

+ (instancetype)removedAt:(uint64_t)setAt
{
    return [[self alloc] initWithSetAt:setAt size:0 digest:OCTGroupPhotoZeroDigest()];
}

+ (instancetype)photo:(NSData *)jpeg setAt:(uint64_t)setAt
{
    return [[self alloc] initWithSetAt:setAt size:(uint32_t)jpeg.length digest:[OCTGroupPhoto sha256:jpeg]];
}

- (BOOL)hasPhoto
{
    return self.size > 0;
}

- (id)copyWithZone:(NSZone *)zone
{
    return self;
}

- (BOOL)isEqual:(id)object
{
    if (! [object isKindOfClass:[OCTGroupPhotoState class]]) {
        return NO;
    }
    OCTGroupPhotoState *other = object;
    return other.setAt == self.setAt && other.size == self.size && [other.digest isEqualToData:self.digest];
}

- (NSUInteger)hash
{
    return (NSUInteger)(self.setAt * 31u + self.size) ^ self.digest.hash;
}

/// Never the digest: logs hold no hash (rule 33).
- (NSString *)description
{
    return [NSString stringWithFormat:@"<OCTGroupPhotoState %@>", self.hasPhoto ? @"photo" : @"removed"];
}

@end

@interface OCTGroupPhotoStateRead ()
@property (nonatomic, strong, readwrite, nullable) OCTGroupPhotoState *state;
@property (nonatomic, assign, readwrite) BOOL change;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupPhotoStateRead
@end

@interface OCTGroupPhotoPhotoRead ()
@property (nonatomic, copy, readwrite, nullable) NSData *digest;
@property (nonatomic, copy, readwrite, nullable) NSData *jpeg;
@property (nonatomic, assign, readwrite) NSUInteger width;
@property (nonatomic, assign, readwrite) NSUInteger height;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupPhotoPhotoRead

+ (instancetype)dropped:(NSString *)reason
{
    OCTGroupPhotoPhotoRead *read = [self new];
    read.reason = reason;
    return read;
}

- (BOOL)held
{
    return self.jpeg.length > 0;
}

@end

@interface OCTGroupPhotoStateOutcome ()
@property (nonatomic, assign, readwrite) OCTGroupPhotoStateOutcomeKind outcome;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@property (nonatomic, strong, readwrite, nullable) OCTGroupPhotoState *held;
@property (nonatomic, assign, readwrite) BOOL change;
@property (nonatomic, assign, readwrite) BOOL wantPhoto;
@property (nonatomic, assign, readwrite) BOOL photoGone;
@end

@implementation OCTGroupPhotoStateOutcome

+ (instancetype)outcome:(OCTGroupPhotoStateOutcomeKind)outcome reason:(nullable NSString *)reason held:(nullable OCTGroupPhotoState *)held
{
    OCTGroupPhotoStateOutcome *out = [self new];
    out.outcome = outcome;
    out.reason = reason;
    out.held = held;
    return out;
}

- (NSString *)name
{
    switch (self.outcome) {
        case OCTGroupPhotoStateOutcomeNewer:
            return @"newer";
        case OCTGroupPhotoStateOutcomeSame:
            return @"same";
        case OCTGroupPhotoStateOutcomeOlder:
            return @"older";
        case OCTGroupPhotoStateOutcomeDropped:
            return @"dropped";
    }
    return @"dropped";
}

@end

@interface OCTGroupPhotoPhotoOutcome ()
@property (nonatomic, assign, readwrite) OCTGroupPhotoPhotoOutcomeKind outcome;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@property (nonatomic, strong, readwrite, nullable) OCTGroupPhotoPhotoRead *read;
@end

@implementation OCTGroupPhotoPhotoOutcome

+ (instancetype)outcome:(OCTGroupPhotoPhotoOutcomeKind)outcome reason:(nullable NSString *)reason read:(nullable OCTGroupPhotoPhotoRead *)read
{
    OCTGroupPhotoPhotoOutcome *out = [self new];
    out.outcome = outcome;
    out.reason = reason;
    out.read = read;
    return out;
}

- (NSString *)name
{
    switch (self.outcome) {
        case OCTGroupPhotoPhotoOutcomeTaken:
            return @"taken";
        case OCTGroupPhotoPhotoOutcomeAskNext:
            return @"askNext";
        case OCTGroupPhotoPhotoOutcomeDropped:
            return @"dropped";
    }
    return @"dropped";
}

@end

@interface OCTGroupPhotoAnswer ()
@property (nonatomic, assign, readwrite) OCTGroupPhotoAnswerKind outcome;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupPhotoAnswer

+ (instancetype)answer:(OCTGroupPhotoAnswerKind)outcome reason:(nullable NSString *)reason
{
    OCTGroupPhotoAnswer *out = [self new];
    out.outcome = outcome;
    out.reason = reason;
    return out;
}

- (NSString *)name
{
    switch (self.outcome) {
        case OCTGroupPhotoAnswerPhoto:
            return @"photo";
        case OCTGroupPhotoAnswerNotHeld:
            return @"notHeld";
        case OCTGroupPhotoAnswerSilent:
            return @"silent";
    }
    return @"silent";
}

@end

@interface OCTGroupPhotoJoin ()
@property (nonatomic, assign, readwrite) BOOL state;
@property (nonatomic, assign, readwrite) BOOL photo;
@end

@implementation OCTGroupPhotoJoin
@end

@implementation OCTGroupPhoto

#pragma mark - The packets (section 4)

+ (NSMutableData *)headWithId:(uint8_t)packetId capacity:(NSUInteger)capacity
{
    NSMutableData *data = [NSMutableData dataWithCapacity:capacity];
    [data appendBytes:kOCTGroupPhotoMagic length:sizeof(kOCTGroupPhotoMagic)];
    [data appendBytes:&kOCTGroupPhotoVersion length:1];
    [data appendBytes:&packetId length:1];
    return data;
}

+ (uint8_t)packetIdOf:(NSData *)data
{
    if (data.length < kOCTGroupPhotoHead) {
        return 0;
    }
    const uint8_t *bytes = data.bytes;
    if (memcmp(bytes, kOCTGroupPhotoMagic, sizeof(kOCTGroupPhotoMagic)) != 0 || bytes[6] != kOCTGroupPhotoVersion) {
        return 0;
    }
    const uint8_t packetId = bytes[7];
    return (packetId == kOCTGroupPhotoPacketState || packetId == kOCTGroupPhotoPacketAsk || packetId == kOCTGroupPhotoPacketPhoto)
           ? packetId : 0;
}

+ (NSData *)statePacketWithFlags:(uint8_t)flags setAt:(uint64_t)setAt size:(uint32_t)size digest:(NSData *)digest
{
    NSMutableData *data = [self headWithId:kOCTGroupPhotoPacketState capacity:kOCTGroupPhotoStateLength];
    [data appendBytes:&flags length:1];
    uint8_t number[8];
    for (int i = 0; i < 8; i++) {
        number[i] = (uint8_t)(setAt >> (56 - 8 * i));
    }
    [data appendBytes:number length:8];
    for (int i = 0; i < 4; i++) {
        number[i] = (uint8_t)(size >> (24 - 8 * i));
    }
    [data appendBytes:number length:4];
    [data appendData:digest];
    return data;
}

+ (NSData *)statePacketWithChange:(BOOL)change state:(OCTGroupPhotoState *)state
{
    return [self statePacketWithFlags:change ? kOCTGroupPhotoFlagChange : 0 setAt:state.setAt size:state.size digest:state.digest];
}

+ (NSData *)askPacketWithDigest:(NSData *)digest
{
    NSMutableData *data = [self headWithId:kOCTGroupPhotoPacketAsk capacity:kOCTGroupPhotoAskLength];
    [data appendData:digest];
    return data;
}

+ (NSData *)photoPacketWithDigest:(NSData *)digest jpeg:(nullable NSData *)jpeg
{
    NSMutableData *data = [self headWithId:kOCTGroupPhotoPacketPhoto capacity:kOCTGroupPhotoPhotoHead + jpeg.length];
    [data appendData:digest];
    if (jpeg) {
        [data appendData:jpeg];
    }
    return data;
}

+ (OCTGroupPhotoStateRead *)readState:(NSData *)data
{
    OCTGroupPhotoStateRead *read = [OCTGroupPhotoStateRead new];
    if ([self packetIdOf:data] != kOCTGroupPhotoPacketState) {
        read.reason = kOCTGroupPhotoReasonNotThisPacket;
        return read;
    }
    if (data.length != kOCTGroupPhotoStateLength) {
        read.reason = kOCTGroupPhotoReasonLength;
        return read;
    }
    const uint8_t *bytes = data.bytes;
    const uint8_t flags = bytes[8];
    uint64_t setAt = 0;
    for (int i = 0; i < 8; i++) {
        setAt = (setAt << 8) | bytes[9 + i];
    }
    uint64_t size = 0;
    for (int i = 0; i < 4; i++) {
        size = (size << 8) | bytes[17 + i];
    }
    NSData *digest = [data subdataWithRange:NSMakeRange(21, kOCTGroupPhotoDigestLength)];
    if (setAt == 0) {
        read.reason = kOCTGroupPhotoReasonTime;
        return read;
    }
    if (size > kOCTGroupPhotoMaxBytes) {
        read.reason = kOCTGroupPhotoReasonSize;
        return read;
    }
    if ((size == 0) != OCTGroupPhotoIsZero(digest)) {
        read.reason = kOCTGroupPhotoReasonRemovalMismatch;
        return read;
    }
    read.state = [[OCTGroupPhotoState alloc] initWithSetAt:setAt size:(uint32_t)size digest:digest];
    read.change = (flags & kOCTGroupPhotoFlagChange) != 0;
    return read;
}

+ (nullable NSString *)askReason:(NSData *)data
{
    if ([self packetIdOf:data] != kOCTGroupPhotoPacketAsk) {
        return kOCTGroupPhotoReasonNotThisPacket;
    }
    if (data.length != kOCTGroupPhotoAskLength) {
        return kOCTGroupPhotoReasonLength;
    }
    if (OCTGroupPhotoIsZero([data subdataWithRange:NSMakeRange(kOCTGroupPhotoHead, kOCTGroupPhotoDigestLength)])) {
        return kOCTGroupPhotoReasonHash;
    }
    return nil;
}

+ (nullable NSData *)readAsk:(NSData *)data
{
    return [self askReason:data] ? nil : [data subdataWithRange:NSMakeRange(kOCTGroupPhotoHead, kOCTGroupPhotoDigestLength)];
}

+ (BOOL)startsAsJpeg:(NSData *)jpeg
{
    const uint8_t *d = jpeg.bytes;
    return jpeg.length >= 3 && d[0] == 0xFF && d[1] == 0xD8 && d[2] == 0xFF;
}

+ (OCTGroupPhotoPhotoRead *)readPhoto:(NSData *)data
{
    if ([self packetIdOf:data] != kOCTGroupPhotoPacketPhoto) {
        return [OCTGroupPhotoPhotoRead dropped:kOCTGroupPhotoReasonNotThisPacket];
    }
    if (data.length < kOCTGroupPhotoPhotoHead || data.length > kOCTGroupPhotoPhotoHead + kOCTGroupPhotoMaxBytes) {
        return [OCTGroupPhotoPhotoRead dropped:kOCTGroupPhotoReasonLength];
    }
    NSData *digest = [data subdataWithRange:NSMakeRange(kOCTGroupPhotoHead, kOCTGroupPhotoDigestLength)];
    if (OCTGroupPhotoIsZero(digest)) {
        return [OCTGroupPhotoPhotoRead dropped:kOCTGroupPhotoReasonHash];
    }
    NSData *jpeg = [data subdataWithRange:NSMakeRange(kOCTGroupPhotoPhotoHead, data.length - kOCTGroupPhotoPhotoHead)];
    OCTGroupPhotoPhotoRead *read = [OCTGroupPhotoPhotoRead new];
    if (jpeg.length == 0) {
        read.digest = digest;
        read.jpeg = jpeg;
        return read;
    }
    if (! [self startsAsJpeg:jpeg]) {
        return [OCTGroupPhotoPhotoRead dropped:kOCTGroupPhotoReasonNotJpeg];
    }
    if (! [[self sha256:jpeg] isEqualToData:digest]) {
        return [OCTGroupPhotoPhotoRead dropped:kOCTGroupPhotoReasonHashMismatch];
    }
    NSUInteger width = 0;
    NSUInteger height = 0;
    if (! [self jpegSidesOf:jpeg width:&width height:&height]) {
        return [OCTGroupPhotoPhotoRead dropped:kOCTGroupPhotoReasonUndecodable];
    }
    if (width < 1 || width > kOCTGroupPhotoSideMax || height < 1 || height > kOCTGroupPhotoSideMax) {
        return [OCTGroupPhotoPhotoRead dropped:kOCTGroupPhotoReasonSides];
    }
    read.digest = digest;
    read.jpeg = jpeg;
    read.width = width;
    read.height = height;
    return read;
}

+ (BOOL)isFrameHeader:(uint8_t)marker
{
    return marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
}

+ (BOOL)jpegSidesOf:(NSData *)jpeg width:(nullable NSUInteger *)width height:(nullable NSUInteger *)height
{
    if (! [self startsAsJpeg:jpeg]) {
        return NO;
    }
    const uint8_t *d = jpeg.bytes;
    const NSUInteger length = jpeg.length;
    NSUInteger i = 2;
    while (i + 4 <= length) {
        if (d[i] != 0xFF) {
            return NO;
        }
        const uint8_t marker = d[i + 1];
        if (marker == 0xFF) {
            i += 1;
            continue;
        }
        if (marker == 0x01 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
            i += 2;
            continue;
        }
        if (marker == 0xD9 || marker == 0xDA) {
            return NO;
        }
        const NSUInteger segment = OCTGroupPhotoU16(d, i + 2);
        if (segment < 2) {
            return NO;
        }
        if ([self isFrameHeader:marker]) {
            if (i + 9 > length) {
                return NO;
            }
            if (height) {
                *height = OCTGroupPhotoU16(d, i + 5);
            }
            if (width) {
                *width = OCTGroupPhotoU16(d, i + 7);
            }
            return YES;
        }
        i += 2 + segment;
    }
    return NO;
}

#pragma mark - The state a member holds (sections 3 and 5)

+ (NSComparisonResult)compareState:(OCTGroupPhotoState *)a withState:(OCTGroupPhotoState *)b
{
    if (a.setAt != b.setAt) {
        return a.setAt > b.setAt ? NSOrderedDescending : NSOrderedAscending;
    }
    // Unsigned, byte by byte from the first: a photo wins over a removal of the same second (rule 12).
    const NSUInteger length = MIN(a.digest.length, b.digest.length);
    const int byBytes = memcmp(a.digest.bytes, b.digest.bytes, length);
    if (byBytes != 0) {
        return byBytes > 0 ? NSOrderedDescending : NSOrderedAscending;
    }
    if (a.digest.length != b.digest.length) {
        return a.digest.length > b.digest.length ? NSOrderedDescending : NSOrderedAscending;
    }
    return NSOrderedSame;
}

+ (BOOL)isManagerRole:(NSInteger)role
{
    return role == OCTToxGroupRoleFounder || role == OCTToxGroupRoleModerator;
}

+ (OCTGroupPhotoStateOutcome *)takeStateWithHeld:(nullable OCTGroupPhotoState *)held
                                       havePhoto:(BOOL)havePhoto
                                          packet:(NSData *)packet
                                      senderRole:(NSInteger)senderRole
                                       community:(BOOL)community
                                             now:(uint64_t)now
{
    if (community) {
        return [OCTGroupPhotoStateOutcome outcome:OCTGroupPhotoStateOutcomeDropped reason:kOCTGroupPhotoReasonCommunity held:held];
    }
    OCTGroupPhotoStateRead *read = [self readState:packet];
    if (! read.state) {
        return [OCTGroupPhotoStateOutcome outcome:OCTGroupPhotoStateOutcomeDropped reason:read.reason held:held];
    }
    if (! [self isManagerRole:senderRole]) {
        return [OCTGroupPhotoStateOutcome outcome:OCTGroupPhotoStateOutcomeDropped reason:kOCTGroupPhotoReasonRole held:held];
    }
    if (read.state.setAt > now + kOCTGroupPhotoClockSlackSeconds) {
        return [OCTGroupPhotoStateOutcome outcome:OCTGroupPhotoStateOutcomeDropped reason:kOCTGroupPhotoReasonFuture held:held];
    }
    OCTGroupPhotoState *state = read.state;
    if (! held || [self compareState:state withState:held] == NSOrderedDescending) {
        OCTGroupPhotoStateOutcome *out = [OCTGroupPhotoStateOutcome outcome:OCTGroupPhotoStateOutcomeNewer reason:nil held:state];
        out.change = read.change;
        out.wantPhoto = state.hasPhoto;
        out.photoGone = held != nil && held.hasPhoto;
        return out;
    }
    if ([self compareState:state withState:held] == NSOrderedSame) {
        OCTGroupPhotoStateOutcome *out = [OCTGroupPhotoStateOutcome outcome:OCTGroupPhotoStateOutcomeSame reason:nil held:held];
        out.wantPhoto = held.hasPhoto && ! havePhoto;
        return out;
    }
    return [OCTGroupPhotoStateOutcome outcome:OCTGroupPhotoStateOutcomeOlder reason:nil held:held];
}

+ (uint64_t)setAtForHeld:(nullable OCTGroupPhotoState *)held now:(uint64_t)now
{
    if (! held) {
        return now;
    }
    return MAX(now, held.setAt + 1);
}

+ (OCTGroupPhotoPhotoOutcome *)takePhotoWithHeld:(nullable OCTGroupPhotoState *)held
                                       havePhoto:(BOOL)havePhoto
                                          packet:(NSData *)packet
                                         takenAt:(NSArray<NSNumber *> *)takenAt
                                             now:(uint64_t)now
{
    OCTGroupPhotoPhotoRead *read = [self readPhoto:packet];
    if (read.reason) {
        return [OCTGroupPhotoPhotoOutcome outcome:OCTGroupPhotoPhotoOutcomeDropped reason:read.reason read:nil];
    }
    if (! held || ! held.hasPhoto || ! [held.digest isEqualToData:read.digest]) {
        return [OCTGroupPhotoPhotoOutcome outcome:OCTGroupPhotoPhotoOutcomeDropped reason:kOCTGroupPhotoReasonNotTheStateHeld read:nil];
    }
    if (! read.held) {
        return [OCTGroupPhotoPhotoOutcome outcome:OCTGroupPhotoPhotoOutcomeAskNext reason:nil read:read];
    }
    if (havePhoto) {
        return [OCTGroupPhotoPhotoOutcome outcome:OCTGroupPhotoPhotoOutcomeDropped reason:kOCTGroupPhotoReasonAlreadyHeld read:nil];
    }
    if (read.jpeg.length != held.size) {
        return [OCTGroupPhotoPhotoOutcome outcome:OCTGroupPhotoPhotoOutcomeDropped reason:kOCTGroupPhotoReasonSize read:nil];
    }
    if (OCTGroupPhotoWithin(takenAt, now, kOCTGroupPhotoDaySeconds) >= kOCTGroupPhotoTakesPerDay) {
        return [OCTGroupPhotoPhotoOutcome outcome:OCTGroupPhotoPhotoOutcomeDropped reason:kOCTGroupPhotoReasonBudget read:nil];
    }
    return [OCTGroupPhotoPhotoOutcome outcome:OCTGroupPhotoPhotoOutcomeTaken reason:nil read:read];
}

+ (OCTGroupPhotoAnswer *)answerAsk:(NSData *)packet
                              held:(nullable OCTGroupPhotoState *)held
                         havePhoto:(BOOL)havePhoto
                         community:(BOOL)community
                           ourRole:(NSInteger)ourRole
                  lastAnswerToPeer:(nullable NSNumber *)lastAnswerToPeer
                        answeredAt:(NSArray<NSNumber *> *)answeredAt
                               now:(uint64_t)now
{
    NSString *reason = [self askReason:packet];
    if (reason) {
        return [OCTGroupPhotoAnswer answer:OCTGroupPhotoAnswerSilent reason:reason];
    }
    if (community || ourRole == OCTToxGroupRoleObserver) {
        return [OCTGroupPhotoAnswer answer:OCTGroupPhotoAnswerSilent reason:kOCTGroupPhotoReasonCannotSend];
    }
    if (lastAnswerToPeer && (int64_t)now - lastAnswerToPeer.longLongValue < (int64_t)kOCTGroupPhotoAnswerPeerSeconds) {
        return [OCTGroupPhotoAnswer answer:OCTGroupPhotoAnswerSilent reason:kOCTGroupPhotoReasonPeerPace];
    }
    if (OCTGroupPhotoWithin(answeredAt, now, kOCTGroupPhotoMinuteSeconds) >= kOCTGroupPhotoAnswersPerMinute) {
        return [OCTGroupPhotoAnswer answer:OCTGroupPhotoAnswerSilent reason:kOCTGroupPhotoReasonPace];
    }
    if (! held || ! [held.digest isEqualToData:[self readAsk:packet]] || ! havePhoto) {
        return [OCTGroupPhotoAnswer answer:OCTGroupPhotoAnswerNotHeld reason:nil];
    }
    return [OCTGroupPhotoAnswer answer:OCTGroupPhotoAnswerPhoto reason:nil];
}

+ (OCTGroupPhotoJoin *)joinWithCommunity:(BOOL)community
                                 ourRole:(NSInteger)ourRole
                                peerRole:(NSInteger)peerRole
                                    held:(nullable OCTGroupPhotoState *)held
                               havePhoto:(BOOL)havePhoto
                                  ourKey:(nullable NSString *)ourKey
                          managersOnline:(NSArray<NSString *> *)managersOnline
{
    OCTGroupPhotoJoin *join = [OCTGroupPhotoJoin new];
    if (community || ! [self isManagerRole:ourRole] || ! held) {
        return join;
    }
    NSString *lowest = nil;
    for (NSString *key in managersOnline) {
        NSString *upper = [self keyOf:key];
        if (! lowest || [upper compare:lowest options:NSLiteralSearch] == NSOrderedAscending) {
            lowest = upper;
        }
    }
    join.state = YES;
    join.photo = peerRole == OCTToxGroupRoleObserver && held.hasPhoto && havePhoto
                 && [[self keyOf:ourKey] isEqualToString:lowest ?: @""];
    return join;
}

+ (nullable NSString *)nextAskFromSenders:(NSArray<NSString *> *)senders
                                    asked:(NSSet<NSString *> *)asked
                                   online:(NSSet<NSString *> *)online
{
    if (asked.count >= kOCTGroupPhotoAsksPerState) {
        return nil;
    }
    for (NSString *peer in senders) {
        if (! [asked containsObject:peer] && [online containsObject:peer]) {
            return peer;
        }
    }
    return nil;
}

+ (NSInteger)ladderStepForSizes:(NSArray<NSNumber *> *)sizes
{
    for (NSUInteger i = 0; i < sizes.count; i++) {
        if (sizes[i].unsignedIntegerValue <= kOCTGroupPhotoMaxBytes) {
            return (NSInteger)i;
        }
    }
    return -1;
}

+ (NSArray<NSArray<NSNumber *> *> *)ladder
{
    return @[@[@512, @85], @[@512, @75], @[@512, @65], @[@512, @55], @[@384, @65], @[@320, @60], @[@256, @55]];
}

+ (NSData *)sha256:(NSData *)data
{
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(data.bytes, (CC_LONG)data.length, digest);
    return [NSData dataWithBytes:digest length:sizeof(digest)];
}

+ (NSString *)keyOf:(nullable NSString *)key
{
    return key ? key.uppercaseString : @"";
}

+ (BOOL)isChatId:(nullable NSString *)chatId
{
    if (! [chatId isKindOfClass:[NSString class]] || chatId.length != 64) {
        return NO;
    }
    for (NSUInteger i = 0; i < 64; i++) {
        // ASCII ranges, not a test of digits: those of other scripts (U+0663) are no hex.
        const unichar c = [chatId characterAtIndex:i];
        if (! ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
            return NO;
        }
    }
    return YES;
}

#pragma mark - The picture (section 2)

+ (BOOL)decodes:(NSData *)jpeg
{
    if (jpeg.length == 0) {
        return NO;
    }
    CGImageSourceRef source = CGImageSourceCreateWithData((__bridge CFDataRef)jpeg, NULL);
    if (! source) {
        return NO;
    }
    BOOL decoded = NO;
    if (CGImageSourceGetCount(source) > 0) {
        // The sides first, as rule 9 says; a picture whose properties name none is not decoded.
        NSDictionary *properties = CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(source, 0, NULL));
        NSInteger width = [properties[(NSString *)kCGImagePropertyPixelWidth] integerValue];
        NSInteger height = [properties[(NSString *)kCGImagePropertyPixelHeight] integerValue];
        if (width >= 1 && width <= (NSInteger)kOCTGroupPhotoSideMax && height >= 1 && height <= (NSInteger)kOCTGroupPhotoSideMax) {
            NSDictionary *options = @{ (NSString *)kCGImageSourceShouldCacheImmediately: @YES };
            CGImageRef image = CGImageSourceCreateImageAtIndex(source, 0, (__bridge CFDictionaryRef)options);
            if (image) {
                decoded = CGImageGetWidth(image) > 0 && CGImageGetHeight(image) > 0;
                CGImageRelease(image);
            }
        }
    }
    CFRelease(source);
    return decoded;
}

#if TARGET_OS_IPHONE

+ (nullable UIImage *)imageWithData:(NSData *)data
{
    return data.length > 0 ? [UIImage imageWithData:data] : nil;
}

/// The middle square of the picture at `side` pixels, upright (drawInRect: applies its orientation), sRGB, over white.
+ (nullable UIImage *)square:(UIImage *)image side:(CGFloat)side
{
    const CGSize size = image.size;
    const CGFloat shorter = MIN(size.width, size.height);
    if (shorter <= 0 || side <= 0) {
        return nil;
    }
    UIGraphicsImageRendererFormat *format = [UIGraphicsImageRendererFormat preferredFormat];
    format.scale = 1;
    format.opaque = YES;
    format.preferredRange = UIGraphicsImageRendererFormatRangeStandard;
    UIGraphicsImageRenderer *renderer = [[UIGraphicsImageRenderer alloc] initWithSize:CGSizeMake(side, side) format:format];
    const CGFloat k = side / shorter;
    const CGRect drawn = CGRectMake(-(size.width - shorter) / 2 * k, -(size.height - shorter) / 2 * k, size.width * k, size.height * k);
    return [renderer imageWithActions:^(UIGraphicsImageRendererContext *context) {
        [[UIColor whiteColor] setFill];
        UIRectFill(CGRectMake(0, 0, side, side));
        [image drawInRect:drawn];
    }];
}

+ (nullable NSData *)jpegForImage:(nullable UIImage *)image
                            clean:(NSData *_Nullable (^_Nullable)(NSData *jpeg))clean
                           result:(OCTGroupPhotoResult *_Nullable)result
{
    if (result) {
        *result = OCTGroupPhotoResultUnusable;
    }
    if (! image) {
        return nil;
    }
    // The person's picture in pixels: its points times its scale.
    const CGFloat shorterPixels = MIN(image.size.width, image.size.height) * MAX(image.scale, 1);
    if (shorterPixels < kOCTGroupPhotoSourceSideMin) {
        if (result) {
            *result = OCTGroupPhotoResultTooSmall;
        }
        return nil;
    }
    UIImage *source = image;
    if (image.scale != 1 && image.CGImage) {
        // Pixels, not points, so a side is never scaled up.
        source = [UIImage imageWithCGImage:image.CGImage scale:1 orientation:image.imageOrientation];
    }
    for (NSArray<NSNumber *> *step in [self ladder]) {
        const CGFloat side = floor(MIN(step[0].doubleValue, shorterPixels));
        @autoreleasepool {
            UIImage *square = [self square:source side:side];
            NSData *jpeg = square ? UIImageJPEGRepresentation(square, step[1].doubleValue / 100.0) : nil;
            if (jpeg && clean) {
                jpeg = clean(jpeg);
            }
            if (jpeg.length > 0 && jpeg.length <= kOCTGroupPhotoMaxBytes && [self startsAsJpeg:jpeg]) {
                if (result) {
                    *result = OCTGroupPhotoResultDone;
                }
                return jpeg;
            }
        }
    }
    return nil;
}

#endif

@end
