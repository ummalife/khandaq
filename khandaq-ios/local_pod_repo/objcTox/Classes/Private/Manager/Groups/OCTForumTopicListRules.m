// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopicListRules.h"

#import "OCTForumTopicRules.h"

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

/// What the rules below say for now, in place of an outcome or a reason of the vectors.
static NSString *const kOCTFTLNotYet = @"rules 9 and 16 to 25 are not here yet";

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

@implementation OCTForumTopicListRules

#pragma mark - A topic held (rules 16 to 20)

+ (OCTForumTopicHeld *)topicOfEvent:(OCTForumTopicEvent *)event author:(NSData *)author
{
    return [[OCTForumTopicHeld alloc] initWithOpenedAt:0 opener:nil namedAt:0 icon:nil title:nil stateAt:0 closed:NO];
}

+ (OCTForumTopicHeld *)merge:(nullable OCTForumTopicHeld *)held came:(OCTForumTopicHeld *)came
{
    return came;
}

+ (OCTForumTopicOffer *)offer:(NSMutableDictionary<NSString *, OCTForumTopicHeld *> *)held
                      topicId:(NSString *)topicId
                         came:(OCTForumTopicHeld *)came
{
    return [[OCTForumTopicOffer alloc] initWithOutcome:kOCTFTLNotYet gone:nil];
}

+ (uint64_t)writeAtForOp:(NSString *)op held:(nullable OCTForumTopicHeld *)held now:(uint64_t)nowSeconds
{
    return 0;
}

#pragma mark - Records and the digest (rules 23 to 25)

+ (nullable NSData *)recordOfTopic:(OCTForumTopicHeld *)topic topicId:(NSString *)topicId
{
    return nil;
}

+ (OCTForumTopicRecordRead *)readRecord:(NSData *)data from:(NSUInteger)from
{
    return [[OCTForumTopicRecordRead alloc] initWithTopicId:nil topic:nil reason:kOCTFTLNotYet length:0];
}

+ (NSData *)preimage:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    return [NSData data];
}

+ (NSData *)digest:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    return [NSData data];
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
    return [[OCTForumTopicTaking alloc] initWithOutcome:kOCTFTLNotYet reason:nil];
}

@end
