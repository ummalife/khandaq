// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicListRules.h"

#import <CommonCrypto/CommonDigest.h>

#import "OCTForumTopicRules.h"
#import "OCTToxConstants.h"

const NSUInteger kOCTForumTopicLimitTopics = 100;
const uint64_t kOCTForumTopicClockSlackSeconds = 300;
NSString *const kOCTForumTopicDigestLabel = @"KQ topics 1";
const NSUInteger kOCTForumTopicRecordFixedSize = 67;
const NSUInteger kOCTForumTopicKeyBytes = 32;

NSString *const kOCTForumTopicOutcomeTaken = @"taken";
NSString *const kOCTForumTopicOutcomeUnchanged = @"unchanged";
NSString *const kOCTForumTopicOutcomeLimit = @"limit";
NSString *const kOCTForumTopicOutcomeDropped = @"dropped";
NSString *const kOCTForumTopicOutcomeNotEvent = @"notEvent";

const NSUInteger kOCTForumTopicPacketHead = 8;
const uint8_t kOCTForumTopicPacketVersion = 0x02;
const uint8_t kOCTForumTopicPacketId = 0x71;
const uint8_t kOCTForumTopicKindState = 0x01;
const uint8_t kOCTForumTopicKindAsk = 0x02;
const uint8_t kOCTForumTopicKindTopic = 0x03;
const NSUInteger kOCTForumTopicStateSize = 43;
const NSUInteger kOCTForumTopicTopicFixedSize = 77;
const NSUInteger kOCTForumTopicOffsetIconLength = 66;
const uint8_t kOCTForumTopicFlagLast = 0x01;
const NSUInteger kOCTForumTopicDigestBytes = 32;
const uint64_t kOCTForumTopicJoinDelaySeconds = 5;
const uint64_t kOCTForumTopicJoinJitterSeconds = 6;
const uint64_t kOCTForumTopicAskWaitSeconds = 10;
const NSUInteger kOCTForumTopicAsksPerJoin = 3;
const uint64_t kOCTForumTopicAnswerPeerSeconds = 60;
const NSUInteger kOCTForumTopicAnswersPerMinute = 10;

NSString *const kOCTForumTopicJoinNothing = @"nothing";
NSString *const kOCTForumTopicJoinState = @"state";
NSString *const kOCTForumTopicJoinList = @"list";

static const NSUInteger kOCTFTLIdBytes = 8;

static NSData *OCTFTLNone(void)
{
    static NSData *none;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        none = [NSData data];
    });
    return none;
}

static NSData *OCTFTLZeroKey(void)
{
    static NSData *zero;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        zero = [[NSMutableData dataWithLength:kOCTForumTopicKeyBytes] copy];
    });
    return zero;
}

/// Unsigned, byte by byte; a run that begins the other is the smaller.
static NSComparisonResult OCTFTLCompareBytes(NSData *a, NSData *b)
{
    const NSUInteger n = MIN(a.length, b.length);
    const int c = n == 0 ? 0 : memcmp(a.bytes, b.bytes, n);
    if (c != 0) {
        return c < 0 ? NSOrderedAscending : NSOrderedDescending;
    }
    if (a.length == b.length) {
        return NSOrderedSame;
    }
    return a.length < b.length ? NSOrderedAscending : NSOrderedDescending;
}

static NSComparisonResult OCTFTLCompareTimes(uint64_t a, uint64_t b)
{
    if (a == b) {
        return NSOrderedSame;
    }
    return a < b ? NSOrderedAscending : NSOrderedDescending;
}

static void OCTFTLAppendU64(NSMutableData *out, uint64_t value)
{
    uint8_t bytes[8];
    for (NSUInteger i = 0; i < 8; i++) {
        bytes[i] = (uint8_t)(value >> (56 - 8 * i));
    }
    [out appendBytes:bytes length:sizeof(bytes)];
}

static uint64_t OCTFTLU64(const uint8_t *bytes)
{
    uint64_t value = 0;
    for (NSUInteger i = 0; i < 8; i++) {
        value = (value << 8) | bytes[i];
    }
    return value;
}

static BOOL OCTFTLAllZero(const uint8_t *bytes, NSUInteger length)
{
    for (NSUInteger i = 0; i < length; i++) {
        if (bytes[i] != 0) {
            return NO;
        }
    }
    return YES;
}

/// The 8 bytes of a topic id; nil for one that is no topic id.
static NSData *OCTFTLIdBytes(NSString *topicId)
{
    if (! [OCTForumTopicRules isTopicId:topicId]) {
        return nil;
    }
    uint8_t bytes[kOCTFTLIdBytes];
    for (NSUInteger i = 0; i < kOCTFTLIdBytes; i++) {
        unsigned value = 0;
        for (NSUInteger k = 0; k < 2; k++) {
            const unichar c = [topicId characterAtIndex:2 * i + k];
            value = (value << 4) | (unsigned)(c <= '9' ? c - '0' : c - 'a' + 10);
        }
        bytes[i] = (uint8_t)value;
    }
    return [NSData dataWithBytes:bytes length:sizeof(bytes)];
}

/// A topic id as a block writes it: 16 small hex digits.
static NSString *OCTFTLIdHex(const uint8_t *bytes)
{
    static const char digits[] = "0123456789abcdef";
    char out[2 * kOCTFTLIdBytes + 1];
    for (NSUInteger i = 0; i < kOCTFTLIdBytes; i++) {
        out[2 * i] = digits[(bytes[i] >> 4) & 0x0F];
        out[2 * i + 1] = digits[bytes[i] & 0x0F];
    }
    out[2 * kOCTFTLIdBytes] = '\0';
    return [NSString stringWithUTF8String:out];
}

/// The bytes the rules compare two names of one time by: icon length, icon, title length and title.
static NSData *OCTFTLNamedBytes(OCTForumTopicHeld *topic)
{
    NSMutableData *out = [NSMutableData dataWithCapacity:2 + topic.icon.length + topic.title.length];
    const uint8_t iconLength = (uint8_t)topic.icon.length;
    const uint8_t titleLength = (uint8_t)topic.title.length;
    [out appendBytes:&iconLength length:1];
    [out appendData:topic.icon];
    [out appendBytes:&titleLength length:1];
    [out appendData:topic.title];
    return out;
}

/// A title and an icon that rule 6 takes.
static BOOL OCTFTLNameOk(NSData *icon, NSData *title)
{
    NSString *iconText = [OCTForumTopicRules textOfUtf8:icon];
    return [OCTForumTopicRules titleOfBytes:title] != nil && iconText != nil && [OCTForumTopicRules iconOk:iconText];
}

/// A role of toxcore that manages the group: a founder's or a moderator's; -1, a role not known, is none.
static BOOL OCTFTLIsManager(NSInteger role)
{
    return role == OCTToxGroupRoleFounder || role == OCTToxGroupRoleModerator;
}

#pragma mark - A topic held

@implementation OCTForumTopicHeld

- (instancetype)initWithOpenedAt:(uint64_t)openedAt
                          opener:(nullable NSData *)opener
                         namedAt:(uint64_t)namedAt
                            icon:(nullable NSData *)icon
                           title:(nullable NSData *)title
                         stateAt:(uint64_t)stateAt
                          closed:(BOOL)closed
{
    self = [super init];
    if (self) {
        _openedAt = openedAt;
        _opener = (openedAt == 0 || opener.length != kOCTForumTopicKeyBytes) ? OCTFTLZeroKey() : [opener copy];
        _namedAt = namedAt;
        _icon = (namedAt == 0 || icon == nil) ? OCTFTLNone() : [icon copy];
        _title = (namedAt == 0 || title == nil) ? OCTFTLNone() : [title copy];
        _stateAt = stateAt;
        _closed = stateAt != 0 && closed;
    }
    return self;
}

- (BOOL)opened
{
    return self.openedAt != 0;
}

- (BOOL)named
{
    return self.namedAt != 0;
}

- (BOOL)stated
{
    return self.stateAt != 0;
}

- (nullable NSString *)titleText
{
    return self.named ? [OCTForumTopicRules titleOfBytes:self.title] : nil;
}

- (NSString *)iconText
{
    return [OCTForumTopicRules textOfUtf8:self.icon] ?: @"";
}

- (BOOL)isEqual:(id)object
{
    if (object == self) {
        return YES;
    }
    if (! [object isKindOfClass:[OCTForumTopicHeld class]]) {
        return NO;
    }
    OCTForumTopicHeld *other = object;
    return self.openedAt == other.openedAt && [self.opener isEqualToData:other.opener] && self.namedAt == other.namedAt
           && [self.icon isEqualToData:other.icon] && [self.title isEqualToData:other.title]
           && self.stateAt == other.stateAt && self.closed == other.closed;
}

- (NSUInteger)hash
{
    NSUInteger h = (NSUInteger)(self.openedAt ^ (self.openedAt >> 32));
    h = 31 * h + self.opener.hash;
    h = 31 * h + (NSUInteger)(self.namedAt ^ (self.namedAt >> 32));
    h = 31 * h + self.icon.hash;
    h = 31 * h + self.title.hash;
    h = 31 * h + (NSUInteger)(self.stateAt ^ (self.stateAt >> 32));
    return 31 * h + (self.closed ? 1 : 0);
}

- (NSString *)description
{
    // The times and the lengths alone: a title and a key are never logged.
    return [NSString stringWithFormat:@"<OCTForumTopicHeld opened %llu named %llu (%lu, %lu) state %llu%@>",
            (unsigned long long)self.openedAt, (unsigned long long)self.namedAt, (unsigned long)self.icon.length,
            (unsigned long)self.title.length, (unsigned long long)self.stateAt, self.closed ? @" closed" : @""];
}

@end

@implementation OCTForumTopicOffer

- (instancetype)initWithOutcome:(NSString *)outcome gone:(nullable NSString *)gone
{
    self = [super init];
    if (self) {
        _outcome = [outcome copy];
        _gone = [gone copy];
    }
    return self;
}

@end

@implementation OCTForumTopicRecordRead

- (instancetype)initWithTopicId:(nullable NSString *)topicId
                          topic:(nullable OCTForumTopicHeld *)topic
                         reason:(nullable NSString *)reason
                         length:(NSUInteger)length
{
    self = [super init];
    if (self) {
        _topicId = [topicId copy];
        _topic = topic;
        _reason = [reason copy];
        _length = length;
    }
    return self;
}

@end

@implementation OCTForumTopicTaking

- (instancetype)initWithOutcome:(NSString *)outcome reason:(nullable NSString *)reason
{
    self = [super init];
    if (self) {
        _outcome = [outcome copy];
        _reason = [reason copy];
    }
    return self;
}

- (BOOL)taken
{
    return [self.outcome isEqualToString:kOCTForumTopicOutcomeTaken];
}

@end

#pragma mark - The packet 02 71 and how the list travels

@interface OCTForumTopicPacketRead ()

- (instancetype)initWithKind:(uint8_t)kind
                       count:(NSUInteger)count
                      digest:(nullable NSData *)digest
                        last:(BOOL)last
                     topicId:(nullable NSString *)topicId
                       topic:(nullable OCTForumTopicHeld *)topic
                      reason:(nullable NSString *)reason;

+ (instancetype)dropped:(NSString *)reason;

@end

@implementation OCTForumTopicPacketRead

- (instancetype)initWithKind:(uint8_t)kind
                       count:(NSUInteger)count
                      digest:(nullable NSData *)digest
                        last:(BOOL)last
                     topicId:(nullable NSString *)topicId
                       topic:(nullable OCTForumTopicHeld *)topic
                      reason:(nullable NSString *)reason
{
    self = [super init];
    if (self) {
        _kind = kind;
        _count = count;
        _digest = [digest copy];
        _last = last;
        _topicId = [topicId copy];
        _topic = topic;
        _reason = [reason copy];
    }
    return self;
}

+ (instancetype)dropped:(NSString *)reason
{
    return [[self alloc] initWithKind:0 count:0 digest:nil last:NO topicId:nil topic:nil reason:reason];
}

@end

@implementation OCTForumTopicAsking

- (nullable NSString *)stateFrom:(NSString *)manager role:(NSInteger)role theirs:(NSString *)theirs ours:(NSString *)ours
{
    return nil;
}

- (nullable NSString *)settled:(NSString *)ours
{
    return nil;
}

@end

@implementation OCTForumTopicAnswerPace

- (BOOL)answersPeer:(NSString *)peer now:(uint64_t)nowSeconds
{
    return NO;
}

@end

@implementation OCTForumTopicListRules

#pragma mark - A topic held (rules 16 to 20)

+ (OCTForumTopicHeld *)topicOfEvent:(OCTForumTopicEvent *)event author:(NSData *)author
{
    NSData *icon = [event.icon dataUsingEncoding:NSUTF8StringEncoding] ?: OCTFTLNone();
    NSData *title = [event.title dataUsingEncoding:NSUTF8StringEncoding] ?: OCTFTLNone();
    if ([event.op isEqualToString:kOCTForumTopicOpNew]) {
        return [[OCTForumTopicHeld alloc] initWithOpenedAt:event.at
                                                    opener:author
                                                   namedAt:event.at
                                                      icon:icon
                                                     title:title
                                                   stateAt:event.at
                                                    closed:NO];
    }
    if ([event.op isEqualToString:kOCTForumTopicOpEdit]) {
        return [[OCTForumTopicHeld alloc] initWithOpenedAt:0 opener:nil namedAt:event.at icon:icon title:title stateAt:0 closed:NO];
    }
    return [[OCTForumTopicHeld alloc] initWithOpenedAt:0
                                                opener:nil
                                               namedAt:0
                                                  icon:nil
                                                 title:nil
                                               stateAt:event.at
                                                closed:[event.op isEqualToString:kOCTForumTopicOpClose]];
}

/// The smaller openedAt; of two equal, the smaller key.
+ (BOOL)openedNewer:(OCTForumTopicHeld *)held came:(OCTForumTopicHeld *)came
{
    if (! came.opened || ! held.opened) {
        return came.opened && ! held.opened;
    }
    const NSComparisonResult at = OCTFTLCompareTimes(came.openedAt, held.openedAt);
    return at == NSOrderedAscending || (at == NSOrderedSame && OCTFTLCompareBytes(came.opener, held.opener) == NSOrderedAscending);
}

/// The greater namedAt; of two equal, the greater bytes of icon length, icon, title length and title.
+ (BOOL)namedNewer:(OCTForumTopicHeld *)held came:(OCTForumTopicHeld *)came
{
    if (! came.named || ! held.named) {
        return came.named && ! held.named;
    }
    const NSComparisonResult at = OCTFTLCompareTimes(came.namedAt, held.namedAt);
    return at == NSOrderedDescending
           || (at == NSOrderedSame && OCTFTLCompareBytes(OCTFTLNamedBytes(came), OCTFTLNamedBytes(held)) == NSOrderedDescending);
}

/// The greater stateAt; of two equal, closed.
+ (BOOL)stateNewer:(OCTForumTopicHeld *)held came:(OCTForumTopicHeld *)came
{
    if (! came.stated || ! held.stated) {
        return came.stated && ! held.stated;
    }
    const NSComparisonResult at = OCTFTLCompareTimes(came.stateAt, held.stateAt);
    return at == NSOrderedDescending || (at == NSOrderedSame && came.closed && ! held.closed);
}

+ (OCTForumTopicHeld *)merge:(nullable OCTForumTopicHeld *)held came:(OCTForumTopicHeld *)came
{
    if (held == nil) {
        return came;
    }
    OCTForumTopicHeld *opened = [self openedNewer:held came:came] ? came : held;
    OCTForumTopicHeld *named = [self namedNewer:held came:came] ? came : held;
    OCTForumTopicHeld *state = [self stateNewer:held came:came] ? came : held;
    return [[OCTForumTopicHeld alloc] initWithOpenedAt:opened.openedAt
                                                opener:opened.opener
                                               namedAt:named.namedAt
                                                  icon:named.icon
                                                 title:named.title
                                               stateAt:state.stateAt
                                                closed:state.closed];
}

/// Rule 19: of two topics held, whether `a` goes before `b` past the limit: one not opened before any opened, then the
/// greater openedAt, then the greater id.
+ (BOOL)goesFirst:(NSString *)a than:(NSString *)b held:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    OCTForumTopicHeld *ta = held[a];
    OCTForumTopicHeld *tb = held[b];
    if (ta.opened != tb.opened) {
        return ! ta.opened;
    }
    const NSComparisonResult at = ta.opened ? OCTFTLCompareTimes(ta.openedAt, tb.openedAt) : NSOrderedSame;
    if (at != NSOrderedSame) {
        return at == NSOrderedDescending;
    }
    return [a compare:b options:NSLiteralSearch] == NSOrderedDescending;
}

+ (OCTForumTopicOffer *)offer:(NSMutableDictionary<NSString *, OCTForumTopicHeld *> *)held
                      topicId:(NSString *)topicId
                         came:(OCTForumTopicHeld *)came
{
    OCTForumTopicHeld *was = held[topicId];
    OCTForumTopicHeld *merged = [self merge:was came:came];
    if (was != nil && [merged isEqual:was]) {
        return [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeUnchanged gone:nil];
    }
    held[topicId] = merged;
    if (was == nil && held.count > kOCTForumTopicLimitTopics) {
        NSString *gone = nil;
        for (NSString *one in held) {
            if (gone == nil || [self goesFirst:one than:gone held:held]) {
                gone = one;
            }
        }
        [held removeObjectForKey:gone];
        return [gone isEqualToString:topicId]
            ? [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeLimit gone:nil]
            : [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeTaken gone:gone];
    }
    return [[OCTForumTopicOffer alloc] initWithOutcome:kOCTForumTopicOutcomeTaken gone:nil];
}

+ (uint64_t)writeAtForOp:(NSString *)op held:(nullable OCTForumTopicHeld *)held now:(uint64_t)nowSeconds
{
    if ([op isEqualToString:kOCTForumTopicOpNew] || held == nil) {
        return nowSeconds;
    }
    const uint64_t part = [op isEqualToString:kOCTForumTopicOpEdit] ? held.namedAt : held.stateAt;
    const uint64_t next = part + 1;
    return nowSeconds >= next ? nowSeconds : next;
}

#pragma mark - Records and the digest (rules 23 to 25)

+ (nullable NSData *)recordOfTopic:(OCTForumTopicHeld *)topic topicId:(NSString *)topicId
{
    NSData *idBytes = OCTFTLIdBytes(topicId);
    if (idBytes == nil) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithCapacity:kOCTForumTopicRecordFixedSize + topic.icon.length + topic.title.length];
    const uint8_t iconLength = (uint8_t)topic.icon.length;
    const uint8_t titleLength = (uint8_t)topic.title.length;
    const uint8_t closed = topic.closed ? 1 : 0;
    [out appendData:idBytes];
    OCTFTLAppendU64(out, topic.openedAt);
    [out appendData:topic.opener];
    OCTFTLAppendU64(out, topic.namedAt);
    [out appendBytes:&iconLength length:1];
    [out appendData:topic.icon];
    [out appendBytes:&titleLength length:1];
    [out appendData:topic.title];
    OCTFTLAppendU64(out, topic.stateAt);
    [out appendBytes:&closed length:1];
    return out;
}

+ (OCTForumTopicRecordRead *)readRecord:(NSData *)data from:(NSUInteger)from
{
    // id 8, openedAt 8, opener 32, namedAt 8, then the icon's length.
    const NSUInteger iconLengthAt = kOCTFTLIdBytes + 8 + kOCTForumTopicKeyBytes + 8;
    if (from > data.length || data.length - from < kOCTForumTopicRecordFixedSize) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"length" length:0];
    }
    const uint8_t *b = (const uint8_t *)data.bytes + from;
    const NSUInteger available = data.length - from;
    const NSUInteger iconLength = b[iconLengthAt];
    if (available < kOCTForumTopicRecordFixedSize + iconLength) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"length" length:0];
    }
    const NSUInteger titleLength = b[iconLengthAt + 1 + iconLength];
    const NSUInteger length = kOCTForumTopicRecordFixedSize + iconLength + titleLength;
    if (available < length) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"length" length:0];
    }
    const uint64_t openedAt = OCTFTLU64(b + kOCTFTLIdBytes);
    NSData *opener = [NSData dataWithBytes:b + kOCTFTLIdBytes + 8 length:kOCTForumTopicKeyBytes];
    const uint64_t namedAt = OCTFTLU64(b + kOCTFTLIdBytes + 8 + kOCTForumTopicKeyBytes);
    NSData *icon = [NSData dataWithBytes:b + iconLengthAt + 1 length:iconLength];
    NSData *title = [NSData dataWithBytes:b + iconLengthAt + 2 + iconLength length:titleLength];
    const uint64_t stateAt = OCTFTLU64(b + iconLengthAt + 2 + iconLength + titleLength);
    const uint8_t closed = b[length - 1];

    if (OCTFTLAllZero(b, kOCTFTLIdBytes)) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"id" length:length];
    }
    if ((openedAt == 0) != OCTFTLAllZero(opener.bytes, kOCTForumTopicKeyBytes)) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"opened" length:length];
    }
    if (namedAt == 0 ? (iconLength > 0 || titleLength > 0) : ! OCTFTLNameOk(icon, title)) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"named" length:length];
    }
    if (closed > 1 || (stateAt == 0 && closed == 1)) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"state" length:length];
    }
    if (openedAt == 0 && namedAt == 0 && stateAt == 0) {
        return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:@"empty" length:length];
    }
    OCTForumTopicHeld *topic = [[OCTForumTopicHeld alloc] initWithOpenedAt:openedAt
                                                                    opener:opener
                                                                   namedAt:namedAt
                                                                      icon:icon
                                                                     title:title
                                                                   stateAt:stateAt
                                                                    closed:closed == 1];
    return [[OCTForumTopicRecordRead alloc] initWithTopicId:OCTFTLIdHex(b) topic:topic reason:nil length:length];
}

+ (NSData *)preimage:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    NSMutableData *out = [[kOCTForumTopicDigestLabel dataUsingEncoding:NSASCIIStringEncoding] mutableCopy];
    NSArray<NSString *> *ids = [held.allKeys sortedArrayUsingComparator:^NSComparisonResult(NSString *a, NSString *b) {
        return [a compare:b options:NSLiteralSearch];
    }];
    for (NSString *topicId in ids) {
        NSData *record = [self recordOfTopic:held[topicId] topicId:topicId];
        if (record != nil) {
            [out appendData:record];
        }
    }
    return out;
}

+ (NSData *)digest:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    NSData *preimage = [self preimage:held];
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(preimage.bytes, (CC_LONG)preimage.length, digest);
    return [NSData dataWithBytes:digest length:sizeof(digest)];
}

#pragma mark - What is taken (rule 9)

+ (OCTForumTopicTaking *)takeEvent:(OCTForumTopicEventRead *)read
                    privateMessage:(BOOL)privateMessage
                              edit:(BOOL)edit
                           history:(BOOL)history
                       authorNamed:(BOOL)authorNamed
                              role:(NSInteger)role
                               now:(uint64_t)nowSeconds
{
    if (read.event == nil) {
        return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTForumTopicOutcomeNotEvent reason:read.reason];
    }
    if (privateMessage) {
        return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTForumTopicOutcomeDropped reason:@"private"];
    }
    if (edit) {
        return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTForumTopicOutcomeDropped reason:@"edit"];
    }
    if (history && ! authorNamed) {
        return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTForumTopicOutcomeDropped reason:@"confirmed"];
    }
    if (! OCTFTLIsManager(role)) {
        return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTForumTopicOutcomeDropped reason:@"role"];
    }
    // Unsigned, as the reference compares: now + 300 wraps as a u64 does.
    if (read.event.at > nowSeconds + kOCTForumTopicClockSlackSeconds) {
        return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTForumTopicOutcomeDropped reason:@"future"];
    }
    return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTForumTopicOutcomeTaken reason:nil];
}

#pragma mark - The packet 02 71 (rules 22 to 27)

+ (BOOL)isPacket:(nullable NSData *)data
{
    return NO;
}

+ (OCTForumTopicPacketRead *)readPacket:(nullable NSData *)data
{
    return [OCTForumTopicPacketRead dropped:@"not here yet"];
}

+ (NSData *)statePacketOfKind:(uint8_t)kind count:(NSUInteger)count digest:(NSData *)digest
{
    return [NSData data];
}

+ (nullable NSData *)topicPacketLast:(BOOL)last topicId:(NSString *)topicId topic:(OCTForumTopicHeld *)topic
{
    return nil;
}

+ (NSArray<NSData *> *)answer:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    return @[];
}

+ (NSString *)stateKeyOfCount:(NSUInteger)count digest:(nullable NSData *)digest
{
    return @"";
}

+ (OCTForumTopicTaking *)takePacket:(OCTForumTopicPacketRead *)read role:(NSInteger)role now:(uint64_t)nowSeconds
{
    return [[OCTForumTopicTaking alloc] initWithOutcome:@"not here yet" reason:nil];
}

#pragma mark - How the list travels (rules 29 to 31 and 41)

+ (NSString *)atJoinWithOurRole:(NSInteger)ourRole held:(NSUInteger)held peerRole:(NSInteger)peerRole community:(BOOL)community
{
    return @"not here yet";
}

+ (BOOL)sendsWithOurRole:(NSInteger)ourRole held:(NSUInteger)held community:(BOOL)community
{
    return NO;
}

+ (int64_t)joinDelayMsForJitterMs:(int64_t)jitterMs
{
    return 0;
}

+ (BOOL)answersAskWithOurRole:(NSInteger)ourRole
                         held:(NSUInteger)held
                    community:(BOOL)community
                         same:(BOOL)same
                         pace:(OCTForumTopicAnswerPace *)pace
                         peer:(NSString *)peer
                          now:(uint64_t)nowSeconds
{
    return NO;
}

@end
