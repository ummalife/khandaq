// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupModeration.h"

#import "OCTGroupPhoto.h"
#import "OCTNewMemberHistory.h"
#import "OCTToxConstants.h"

static const uint8_t kOCTGroupModerationProofPrefix[4] = {0xA2, 0x4B, 0x51, 0x01};

const uint8_t kOCTGroupModerationVersion = 0x02;
const uint8_t kOCTGroupModerationPacketEntries = 0x6F;
const uint8_t kOCTGroupModerationPacketState = 0x70;
const NSUInteger kOCTGroupModerationEntriesHeadLength = 10;
const NSUInteger kOCTGroupModerationEntryLength = 74;
const NSUInteger kOCTGroupModerationKeyLength = 32;
const NSUInteger kOCTGroupModerationEntriesPerPacket = 18;
const NSUInteger kOCTGroupModerationStateLength = 43;
const uint8_t kOCTGroupModerationFlagChange = 0x01;
const uint8_t kOCTGroupModerationFlagLast = 0x02;
NSString *const kOCTGroupModerationDigestLabel = @"KQ moderation 1";

const uint64_t kOCTGroupModerationClockSlackSeconds = 300;
const NSUInteger kOCTGroupModerationLimitRegisters = 512;
const NSUInteger kOCTGroupModerationLimitDeletions = 256;
const NSTimeInterval kOCTGroupModerationJoinDelaySeconds = 5;
const NSTimeInterval kOCTGroupModerationJoinJitterSeconds = 6;
const NSTimeInterval kOCTGroupModerationAskWaitSeconds = 10;
const NSUInteger kOCTGroupModerationAsksPerJoin = 3;
const NSTimeInterval kOCTGroupModerationAnswerPeerSeconds = 60;
const NSUInteger kOCTGroupModerationAnswersPerMinute = 10;
const NSUInteger kOCTGroupModerationFounderAnswersPerMinute = 60;
const NSTimeInterval kOCTGroupModerationFounderRemoveSeconds = 3;
const NSTimeInterval kOCTGroupModerationRemoveDelaySeconds = 5;
const NSTimeInterval kOCTGroupModerationRemoveJitterSeconds = 4;

const NSUInteger kOCTGroupModerationWordLength = 38;
const NSUInteger kOCTGroupModerationRoleAskLength = 74;
const NSUInteger kOCTGroupModerationResultLength = 10;
const NSTimeInterval kOCTGroupModerationWordCheckSeconds = 10;
const NSTimeInterval kOCTGroupModerationRoleAnswerSeconds = 10;

const NSInteger kOCTGroupModerationRoleNone = -1;

NSString *const kOCTGroupModerationTaken = @"taken";
NSString *const kOCTGroupModerationSame = @"same";
NSString *const kOCTGroupModerationOlder = @"older";
NSString *const kOCTGroupModerationLimit = @"limit";
NSString *const kOCTGroupModerationDropped = @"dropped";
NSString *const kOCTGroupModerationPassedOver = @"passedOver";

NSString *const kOCTGroupModerationReasonNotThisPacket = @"notThisPacket";
NSString *const kOCTGroupModerationReasonLength = @"length";
NSString *const kOCTGroupModerationReasonCount = @"count";
NSString *const kOCTGroupModerationReasonKind = @"kind";
NSString *const kOCTGroupModerationReasonKey = @"key";
NSString *const kOCTGroupModerationReasonTime = @"time";
NSString *const kOCTGroupModerationReasonAnchor = @"anchor";
NSString *const kOCTGroupModerationReasonAdmin = @"admin";
NSString *const kOCTGroupModerationReasonRole = @"role";
NSString *const kOCTGroupModerationReasonFuture = @"future";
NSString *const kOCTGroupModerationReasonSelf = @"self";
NSString *const kOCTGroupModerationReasonFounder = @"founder";
NSString *const kOCTGroupModerationReasonModerator = @"moderator";

NSString *const kOCTGroupModerationByDeletion = @"deletion";
NSString *const kOCTGroupModerationByPurge = @"purge";
NSString *const kOCTGroupModerationByBan = @"ban";

NSString *const kOCTGroupModerationWayLive = @"live";
NSString *const kOCTGroupModerationWayHistory = @"history";
NSString *const kOCTGroupModerationWayHeld = @"held";
NSString *const kOCTGroupModerationWhatMessage = @"message";
NSString *const kOCTGroupModerationWhatFile = @"file";
NSString *const kOCTGroupModerationWhatEdit = @"edit";
NSString *const kOCTGroupModerationWhatReaction = @"reaction";
NSString *const kOCTGroupModerationWhatDelete = @"delete";

NSString *const kOCTGroupModerationLineRemoved = @"removed";
NSString *const kOCTGroupModerationLineBanned = @"banned";
NSString *const kOCTGroupModerationJoinAllowed = @"allowed";
NSString *const kOCTGroupModerationJoinRefused = @"refused";

NSString *const kOCTGroupModerationBoxReport = @"report";
NSString *const kOCTGroupModerationBoxDeleteAll = @"deleteAll";
NSString *const kOCTGroupModerationBoxBan = @"ban";
NSString *const kOCTGroupModerationBoxMakeObserver = @"makeObserver";
NSString *const kOCTGroupModerationItemBan = @"ban";
NSString *const kOCTGroupModerationItemUnban = @"unban";
NSString *const kOCTGroupModerationItemMakeModerator = @"makeModerator";
NSString *const kOCTGroupModerationItemMakeMember = @"makeMember";

NSString *const kOCTGroupModerationSendAtJoin = @"atJoin";
NSString *const kOCTGroupModerationSendBeforeRemoval = @"beforeRemoval";

/// What a rule that is not written yet gives instead of its answer, and says.
static NSString *OCTGroupModerationNotYet(int rule)
{
    return [NSString stringWithFormat:@"docs/GROUP-MODERATION.md rule %d is not here yet", rule];
}

/// `length` bytes of `data` from `offset`, zero-padded to `length`.
static NSData *OCTGroupModerationPadded(NSData *data, NSUInteger length)
{
    NSMutableData *out = [NSMutableData dataWithLength:length];
    [out replaceBytesInRange:NSMakeRange(0, MIN(length, data.length)) withBytes:data.bytes];
    return out;
}

static uint64_t OCTGroupModerationU64(const uint8_t *bytes)
{
    uint64_t value = 0;
    for (int i = 0; i < 8; i++) {
        value = (value << 8) | bytes[i];
    }
    return value;
}

static uint32_t OCTGroupModerationU32(const uint8_t *bytes)
{
    return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) | ((uint32_t)bytes[2] << 8) | (uint32_t)bytes[3];
}

static void OCTGroupModerationPutU64(uint8_t *bytes, uint64_t value)
{
    for (int i = 0; i < 8; i++) {
        bytes[i] = (uint8_t)(value >> (56 - 8 * i));
    }
}

static void OCTGroupModerationPutU32(uint8_t *bytes, uint32_t value)
{
    bytes[0] = (uint8_t)(value >> 24);
    bytes[1] = (uint8_t)(value >> 16);
    bytes[2] = (uint8_t)(value >> 8);
    bytes[3] = (uint8_t)value;
}

#pragma mark - An entry (rule 18)

@interface OCTGroupModerationEntry ()
@property (nonatomic, copy) NSData *raw;
/// The 74 bytes as they are, unchecked (readEntry checks them).
- (instancetype)initWithRaw:(NSData *)raw NS_DESIGNATED_INITIALIZER;
@end

@implementation OCTGroupModerationEntry

- (instancetype)initWithKind:(OCTGroupModerationKind)kind
                         key:(NSData *)key
                          at:(uint64_t)at
                  anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                      anchor:(NSData *)anchor
{
    self = [super init];
    if (self) {
        NSMutableData *raw = [NSMutableData dataWithLength:kOCTGroupModerationEntryLength];
        uint8_t *bytes = raw.mutableBytes;
        bytes[0] = (uint8_t)kind;
        memcpy(bytes + 1, OCTGroupModerationPadded(key, kOCTGroupModerationKeyLength).bytes, kOCTGroupModerationKeyLength);
        OCTGroupModerationPutU64(bytes + 1 + kOCTGroupModerationKeyLength, at);
        bytes[1 + kOCTGroupModerationKeyLength + 8] = (uint8_t)anchorKind;
        memcpy(bytes + kOCTGroupModerationEntryLength - kOCTGroupModerationKeyLength,
               OCTGroupModerationPadded(anchor, kOCTGroupModerationKeyLength).bytes, kOCTGroupModerationKeyLength);
        _raw = [raw copy];
    }
    return self;
}

- (instancetype)initWithRaw:(NSData *)raw
{
    self = [super init];
    if (self) {
        _raw = [OCTGroupModerationPadded(raw, kOCTGroupModerationEntryLength) copy];
    }
    return self;
}

+ (instancetype)banOfKey:(NSData *)key at:(uint64_t)at
{
    return [[self alloc] initWithKind:OCTGroupModerationKindBan key:key at:at anchorKind:OCTGroupModerationAnchorKindNone
                               anchor:[NSData data]];
}

+ (instancetype)unbanOfKey:(NSData *)key at:(uint64_t)at
{
    return [[self alloc] initWithKind:OCTGroupModerationKindUnban key:key at:at anchorKind:OCTGroupModerationAnchorKindNone
                               anchor:[NSData data]];
}

+ (instancetype)purgeOfKey:(NSData *)key at:(uint64_t)at
{
    return [[self alloc] initWithKind:OCTGroupModerationKindPurge key:key at:at anchorKind:OCTGroupModerationAnchorKindNone
                               anchor:[NSData data]];
}

+ (instancetype)deletionOfTextWithKey:(NSData *)key at:(uint64_t)at textId:(uint32_t)textId
{
    return [[self alloc] initWithKind:OCTGroupModerationKindDeletion key:key at:at anchorKind:OCTGroupModerationAnchorKindText
                               anchor:[OCTGroupModeration textAnchorOfId:textId]];
}

+ (instancetype)deletionOfFileWithKey:(NSData *)key at:(uint64_t)at fileId:(NSData *)fileId
{
    return [[self alloc] initWithKind:OCTGroupModerationKindDeletion key:key at:at anchorKind:OCTGroupModerationAnchorKindFile
                               anchor:fileId];
}

- (const uint8_t *)rawBytes
{
    return self.raw.bytes;
}

- (OCTGroupModerationKind)kind
{
    return (OCTGroupModerationKind)[self rawBytes][0];
}

- (NSData *)key
{
    return [self.raw subdataWithRange:NSMakeRange(1, kOCTGroupModerationKeyLength)];
}

- (NSString *)keyHex
{
    return [OCTNewMemberHistory upperHexOfData:self.key];
}

- (uint64_t)at
{
    return OCTGroupModerationU64([self rawBytes] + 1 + kOCTGroupModerationKeyLength);
}

- (OCTGroupModerationAnchorKind)anchorKind
{
    return (OCTGroupModerationAnchorKind)[self rawBytes][1 + kOCTGroupModerationKeyLength + 8];
}

- (NSData *)anchor
{
    return [self.raw subdataWithRange:NSMakeRange(kOCTGroupModerationEntryLength - kOCTGroupModerationKeyLength,
                                                  kOCTGroupModerationKeyLength)];
}

- (NSString *)anchorHex
{
    return [OCTNewMemberHistory upperHexOfData:self.anchor];
}

- (uint32_t)textId
{
    if (self.kind != OCTGroupModerationKindDeletion || self.anchorKind != OCTGroupModerationAnchorKindText) {
        return 0;
    }
    return OCTGroupModerationU32([self rawBytes] + kOCTGroupModerationEntryLength - kOCTGroupModerationKeyLength);
}

- (NSData *)bytes
{
    return self.raw;
}

- (NSString *)hex
{
    return [OCTNewMemberHistory upperHexOfData:self.raw];
}

- (BOOL)isRegister
{
    return self.kind == OCTGroupModerationKindBan || self.kind == OCTGroupModerationKindUnban;
}

- (NSComparisonResult)compare:(OCTGroupModerationEntry *)other
{
    const int byBytes = memcmp([self rawBytes], [other rawBytes], kOCTGroupModerationEntryLength);
    if (byBytes == 0) {
        return NSOrderedSame;
    }
    return byBytes < 0 ? NSOrderedAscending : NSOrderedDescending;
}

- (id)copyWithZone:(NSZone *)zone
{
    return self;
}

- (BOOL)isEqual:(id)object
{
    if (! [object isKindOfClass:[OCTGroupModerationEntry class]]) {
        return NO;
    }
    return [((OCTGroupModerationEntry *)object).raw isEqualToData:self.raw];
}

- (NSUInteger)hash
{
    return self.raw.hash;
}

- (NSString *)description
{
    return [NSString stringWithFormat:@"<OCTGroupModerationEntry %ld %llu>", (long)self.kind, self.at];
}

@end

#pragma mark - What is read

@interface OCTGroupModerationEntryRead ()
@property (nonatomic, strong, readwrite, nullable) OCTGroupModerationEntry *entry;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupModerationEntryRead

+ (instancetype)entry:(nullable OCTGroupModerationEntry *)entry reason:(nullable NSString *)reason
{
    OCTGroupModerationEntryRead *read = [self new];
    read.entry = entry;
    read.reason = reason;
    return read;
}

@end

@interface OCTGroupModerationEntriesRead ()
@property (nonatomic, assign, readwrite) BOOL change;
@property (nonatomic, assign, readwrite) BOOL last;
@property (nonatomic, copy, readwrite) NSArray<OCTGroupModerationEntryRead *> *entries;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupModerationEntriesRead

+ (instancetype)dropped:(NSString *)reason
{
    OCTGroupModerationEntriesRead *read = [self new];
    read.entries = @[];
    read.reason = reason;
    return read;
}

- (BOOL)dropped
{
    return self.reason != nil;
}

@end

@interface OCTGroupModerationStateRead ()
@property (nonatomic, assign, readwrite) NSInteger kind;
@property (nonatomic, assign, readwrite) NSInteger count;
@property (nonatomic, copy, readwrite, nullable) NSData *digest;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupModerationStateRead

+ (instancetype)dropped:(NSString *)reason
{
    OCTGroupModerationStateRead *read = [self new];
    read.reason = reason;
    return read;
}

- (BOOL)dropped
{
    return self.reason != nil;
}

@end

@interface OCTGroupModerationProofRead ()
@property (nonatomic, assign, readwrite) NSInteger why;
@property (nonatomic, copy, readwrite, nullable) NSData *chatId;
@property (nonatomic, assign, readwrite) NSInteger admin;
@property (nonatomic, copy, readwrite, nullable) NSData *member;
@property (nonatomic, assign, readwrite) NSInteger role;
@property (nonatomic, assign, readwrite) uint32_t nonce;
@property (nonatomic, assign, readwrite) NSInteger value;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupModerationProofRead

+ (instancetype)dropped:(NSString *)reason
{
    OCTGroupModerationProofRead *read = [self new];
    read.reason = reason;
    return read;
}

- (BOOL)dropped
{
    return self.reason != nil;
}

- (NSString *)result
{
    NSArray<NSString *> *names = OCTGroupModeration.resultNames;
    if (self.value >= 0 && self.value < (NSInteger)names.count) {
        return names[(NSUInteger)self.value];
    }
    return names[(NSUInteger)OCTGroupModerationResultRefused];
}

@end

#pragma mark - What a device holds (section 3)

@interface OCTGroupModerationOffer ()
@property (nonatomic, copy, readwrite) NSString *outcome;
@property (nonatomic, strong, readwrite, nullable) OCTGroupModerationEntry *gone;
@end

@implementation OCTGroupModerationOffer

+ (instancetype)outcome:(NSString *)outcome gone:(nullable OCTGroupModerationEntry *)gone
{
    OCTGroupModerationOffer *offer = [self new];
    offer.outcome = outcome;
    offer.gone = gone;
    return offer;
}

- (BOOL)taken
{
    return [self.outcome isEqualToString:kOCTGroupModerationTaken];
}

@end

static NSString *OCTGroupModerationUpper(NSString *keyHex)
{
    return [OCTGroupPhoto keyOf:keyHex];
}

static NSString *OCTGroupModerationRegisterSlot(OCTGroupModerationKind kind, NSString *keyHex)
{
    return [(kind == OCTGroupModerationKindPurge ? @"p:" : @"r:") stringByAppendingString:OCTGroupModerationUpper(keyHex)];
}

static NSString *OCTGroupModerationDeletionSlot(NSString *keyHex, OCTGroupModerationAnchorKind anchorKind, NSData *anchor)
{
    return [NSString stringWithFormat:@"%@:%ld:%@", OCTGroupModerationUpper(keyHex), (long)anchorKind,
            [OCTNewMemberHistory upperHexOfData:anchor]];
}

@interface OCTGroupModerationStore ()
@property (nonatomic, assign) NSInteger registersLimit;
@property (nonatomic, assign) NSInteger deletionsLimit;
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupModerationEntry *> *registers;
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupModerationEntry *> *deletions;
@end

@implementation OCTGroupModerationStore

- (instancetype)init
{
    return [self initWithRegistersLimit:(NSInteger)kOCTGroupModerationLimitRegisters
                         deletionsLimit:(NSInteger)kOCTGroupModerationLimitDeletions];
}

- (instancetype)initWithRegistersLimit:(NSInteger)registersLimit deletionsLimit:(NSInteger)deletionsLimit
{
    self = [super init];
    if (self) {
        _registersLimit = registersLimit;
        _deletionsLimit = deletionsLimit;
        _registers = [NSMutableDictionary dictionary];
        _deletions = [NSMutableDictionary dictionary];
    }
    return self;
}

- (OCTGroupModerationOffer *)offer:(OCTGroupModerationEntry *)entry
{
    return [OCTGroupModerationOffer outcome:OCTGroupModerationNotYet(16) gone:nil];
}

- (NSArray<OCTGroupModerationEntry *> *)entries
{
    return @[];
}

- (NSInteger)count
{
    return (NSInteger)(self.registers.count + self.deletions.count);
}

- (NSData *)digest
{
    return [OCTGroupModeration digestOfEntries:self.entries];
}

- (nullable OCTGroupModerationEntry *)registerOfKey:(NSString *)keyHex
{
    return self.registers[OCTGroupModerationRegisterSlot(OCTGroupModerationKindBan, keyHex)];
}

- (nullable OCTGroupModerationEntry *)purgeOfKey:(NSString *)keyHex
{
    return self.registers[OCTGroupModerationRegisterSlot(OCTGroupModerationKindPurge, keyHex)];
}

- (nullable OCTGroupModerationEntry *)deletionOfKey:(NSString *)keyHex
                                         anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                                             anchor:(NSData *)anchor
{
    if (anchor.length != kOCTGroupModerationKeyLength) {
        return nil;
    }
    return self.deletions[OCTGroupModerationDeletionSlot(keyHex, anchorKind, anchor)];
}

- (BOOL)isBanned:(NSString *)keyHex
{
    OCTGroupModerationEntry *entry = [self registerOfKey:keyHex];
    return entry != nil && entry.kind == OCTGroupModerationKindBan;
}

- (NSArray<OCTGroupModerationEntry *> *)bans
{
    NSMutableArray<OCTGroupModerationEntry *> *out = [NSMutableArray array];
    for (OCTGroupModerationEntry *entry in self.registers.allValues) {
        if (entry.kind == OCTGroupModerationKindBan) {
            [out addObject:entry];
        }
    }
    [out sortUsingComparator:^NSComparisonResult (OCTGroupModerationEntry *a, OCTGroupModerationEntry *b) {
        if (a.at != b.at) {
            return a.at > b.at ? NSOrderedAscending : NSOrderedDescending;
        }
        return [a.keyHex compare:b.keyHex options:NSLiteralSearch];
    }];
    return out;
}

- (NSArray<OCTGroupModerationEntry *> *)aboutKey:(NSString *)keyHex
{
    NSString *key = OCTGroupModerationUpper(keyHex);
    NSMutableArray<OCTGroupModerationEntry *> *out = [NSMutableArray array];
    OCTGroupModerationEntry *purge = [self purgeOfKey:key];
    if (purge) {
        [out addObject:purge];
    }
    for (OCTGroupModerationEntry *entry in self.deletions.allValues) {
        if ([entry.keyHex isEqualToString:key]) {
            [out addObject:entry];
        }
    }
    return out;
}

@end

@interface OCTGroupModerationTaken ()
@property (nonatomic, copy, readwrite) NSString *outcome;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@property (nonatomic, strong, readwrite, nullable) OCTGroupModerationEntry *entry;
@property (nonatomic, strong, readwrite, nullable) OCTGroupModerationEntry *gone;
@end

@implementation OCTGroupModerationTaken

+ (instancetype)outcome:(NSString *)outcome
                 reason:(nullable NSString *)reason
                  entry:(nullable OCTGroupModerationEntry *)entry
                   gone:(nullable OCTGroupModerationEntry *)gone
{
    OCTGroupModerationTaken *taken = [self new];
    taken.outcome = outcome;
    taken.reason = reason;
    taken.entry = entry;
    taken.gone = gone;
    return taken;
}

- (BOOL)taken
{
    return [self.outcome isEqualToString:kOCTGroupModerationTaken];
}

@end

@interface OCTGroupModerationAdmit ()
@property (nonatomic, assign, readwrite) BOOL admitted;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupModerationAdmit

+ (instancetype)admitted:(BOOL)admitted reason:(nullable NSString *)reason
{
    OCTGroupModerationAdmit *admit = [self new];
    admit.admitted = admitted;
    admit.reason = reason;
    return admit;
}

@end

#pragma mark - How the entries travel (section 5)

@interface OCTGroupModerationAsks ()
@property (nonatomic, copy, readwrite, nullable) NSString *waiting;
@end

@implementation OCTGroupModerationAsks

- (void)joined
{
}

- (void)stateCameFromPeer:(NSString *)peer role:(NSInteger)role state:(NSString *)state
{
}

- (nullable NSString *)nextForCurrent:(NSString *)current
{
    return nil;
}

- (void)endedForPeer:(NSString *)peer
{
}

@end

@implementation OCTGroupModerationAnswerPace

- (instancetype)initWithCommunityFounder:(BOOL)communityFounder
{
    return [super init];
}

- (BOOL)answerWithOurRole:(NSInteger)ourRole peer:(NSString *)peer nowMs:(int64_t)nowMs same:(BOOL)same
{
    return NO;
}

@end

@interface OCTGroupModerationBanJoin ()
@property (nonatomic, assign, readwrite) int64_t afterSeconds;
@property (nonatomic, assign, readwrite) int64_t jitterSeconds;
@end

@implementation OCTGroupModerationBanJoin

+ (instancetype)afterSeconds:(int64_t)afterSeconds jitterSeconds:(int64_t)jitterSeconds
{
    OCTGroupModerationBanJoin *join = [self new];
    join.afterSeconds = afterSeconds;
    join.jitterSeconds = jitterSeconds;
    return join;
}

- (NSArray<NSString *> *)sends
{
    return @[kOCTGroupModerationSendAtJoin, kOCTGroupModerationSendBeforeRemoval];
}

- (int64_t)removeDelayMsForDrawMs:(int64_t)drawMs
{
    return -1;
}

@end

#pragma mark - Our own device (section 8)

@interface OCTGroupModerationSelfOutcome ()
@property (nonatomic, assign, readwrite) BOOL leave;
@property (nonatomic, copy, readwrite, nullable) NSString *line;
@property (nonatomic, copy, readwrite, nullable) NSString *joinAgain;
@property (nonatomic, strong, readwrite, nullable) NSNumber *byItself;
@end

@implementation OCTGroupModerationSelfOutcome
@end

#pragma mark - The screens (sections 2 and 9)

@implementation OCTGroupModerationSheetMessage

- (instancetype)initWithAuthor:(nullable NSString *)author
                          role:(NSInteger)role
                        listed:(BOOL)listed
                         named:(BOOL)named
                     isPrivate:(BOOL)isPrivate
{
    self = [super init];
    if (self) {
        _author = [author copy];
        _role = role;
        _listed = listed;
        _named = named;
        _isPrivate = isPrivate;
    }
    return self;
}

+ (instancetype)oursNamed:(BOOL)named
{
    return [[self alloc] initWithAuthor:nil role:kOCTGroupModerationRoleNone listed:YES named:named isPrivate:NO];
}

@end

@interface OCTGroupModerationSheet ()
@property (nonatomic, assign, readwrite) BOOL several;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *boxes;
@property (nonatomic, assign, readwrite) NSInteger deletions;
@property (nonatomic, assign, readwrite) NSInteger own;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *authors;
@end

@implementation OCTGroupModerationSheet
@end

#pragma mark - The rules

@implementation OCTGroupModeration

+ (NSData *)proofPrefix
{
    return [NSData dataWithBytes:kOCTGroupModerationProofPrefix length:sizeof(kOCTGroupModerationProofPrefix)];
}

+ (NSArray<NSString *> *)resultNames
{
    return @[@"done", @"notInGroup", @"notAllowed", @"already", @"refused", @"notAdmin", @"tooMany"];
}

#pragma mark - An entry (rule 18)

+ (NSData *)textAnchorOfId:(uint32_t)textId
{
    NSMutableData *anchor = [NSMutableData dataWithLength:kOCTGroupModerationKeyLength];
    OCTGroupModerationPutU32(anchor.mutableBytes, textId);
    return anchor;
}

+ (OCTGroupModerationEntryRead *)readEntry:(NSData *)data offset:(NSUInteger)offset
{
    return [OCTGroupModerationEntryRead entry:nil reason:OCTGroupModerationNotYet(20)];
}

#pragma mark - The packets (section 4)

+ (BOOL)isModerationPacket:(nullable NSData *)data
{
    return NO;
}

+ (NSData *)entriesPacketWithFlags:(uint8_t)flags entries:(NSArray<OCTGroupModerationEntry *> *)entries
{
    return [NSData data];
}

+ (OCTGroupModerationEntriesRead *)readEntries:(NSData *)data
{
    return [OCTGroupModerationEntriesRead dropped:OCTGroupModerationNotYet(20)];
}

+ (NSData *)statePacketWithKind:(NSInteger)kind count:(NSInteger)count digest:(NSData *)digest
{
    return [NSData data];
}

+ (OCTGroupModerationStateRead *)readState:(NSData *)data
{
    return [OCTGroupModerationStateRead dropped:OCTGroupModerationNotYet(20)];
}

#pragma mark - Packet 162 of the founder (section 10.4)

+ (BOOL)isFounderPacket:(nullable NSData *)data
{
    return NO;
}

+ (NSData *)wordPacketWithChatId:(NSData *)chatId admin:(uint8_t)admin
{
    return [NSData data];
}

+ (NSData *)roleAskPacketWithChatId:(NSData *)chatId member:(NSData *)member role:(uint8_t)role nonce:(uint32_t)nonce
{
    return [NSData data];
}

+ (NSData *)resultPacketWithNonce:(uint32_t)nonce result:(uint8_t)result
{
    return [NSData data];
}

+ (OCTGroupModerationProofRead *)readProof:(NSData *)data
{
    return [OCTGroupModerationProofRead dropped:OCTGroupModerationNotYet(58)];
}

#pragma mark - What a device holds (section 3)

+ (BOOL)isEntry:(OCTGroupModerationEntry *)entry newerThan:(OCTGroupModerationEntry *)held
{
    return NO;
}

+ (BOOL)entry:(OCTGroupModerationEntry *)a goesBefore:(OCTGroupModerationEntry *)b
{
    return NO;
}

+ (NSData *)digestOfEntries:(NSArray<OCTGroupModerationEntry *> *)entries
{
    return [NSData data];
}

+ (BOOL)mayModerateWithActor:(NSInteger)actor target:(NSInteger)target
{
    return NO;
}

+ (OCTGroupModerationTaken *)takeWithSenderRole:(NSInteger)senderRole
                                       senderKey:(nullable NSString *)senderKey
                                      targetRole:(NSInteger)targetRole
                                            data:(NSData *)data
                                          offset:(NSUInteger)offset
                                             now:(uint64_t)now
                                           store:(OCTGroupModerationStore *)store
{
    return [OCTGroupModerationTaken outcome:OCTGroupModerationNotYet(14) reason:nil entry:nil gone:nil];
}

+ (uint64_t)writeAtWithKind:(OCTGroupModerationKind)kind heldAt:(uint64_t)heldAt now:(uint64_t)now
{
    return 0;
}

#pragma mark - What a device does with the entries (sections 6 and 7)

+ (BOOL)purgeTakesWithKey:(NSString *)purgeKey at:(uint64_t)at moment:(BOOL)moment author:(NSString *)author time:(uint64_t)time
{
    return NO;
}

+ (OCTGroupModerationAdmit *)admitsWithStore:(OCTGroupModerationStore *)store
                                      author:(NSString *)author
                                  anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                                      anchor:(nullable NSData *)anchor
                                         way:(NSString *)way
                                        what:(NSString *)what
                                        time:(uint64_t)time
                                         now:(uint64_t)now
{
    return [OCTGroupModerationAdmit admitted:NO reason:OCTGroupModerationNotYet(36)];
}

#pragma mark - How the entries travel (section 5)

+ (BOOL)sendsStateWithOurRole:(NSInteger)ourRole held:(NSInteger)held peerRole:(NSInteger)peerRole
{
    return NO;
}

+ (int64_t)stateDelayMsForDrawMs:(int64_t)drawMs
{
    return -1;
}

+ (NSArray<NSData *> *)answerPacketsOfEntries:(NSArray<OCTGroupModerationEntry *> *)held
{
    return @[];
}

+ (nullable OCTGroupModerationBanJoin *)banJoinWithOurRole:(NSInteger)ourRole banned:(BOOL)banned peerRole:(NSInteger)peerRole
{
    return nil;
}

#pragma mark - Our own device (section 8)

+ (OCTGroupModerationSelfOutcome *)selfOutcomeWithOurKey:(BOOL)ourKey
                                                    kick:(BOOL)kick
                                              senderRole:(NSInteger)senderRole
                                                 ourRole:(NSInteger)ourRole
                                                 deleted:(BOOL)deleted
{
    return [OCTGroupModerationSelfOutcome new];
}

+ (BOOL)refusesJoinWithLine:(nullable NSString *)line
{
    return NO;
}

#pragma mark - The screens (sections 2 and 9)

+ (nullable OCTGroupModerationSheet *)sheetWithConnected:(BOOL)connected
                                                 ourRole:(NSInteger)ourRole
                                                messages:(NSArray<OCTGroupModerationSheetMessage *> *)messages
{
    return nil;
}

+ (nullable NSString *)menuWithIsSelf:(BOOL)isSelf
                               banned:(BOOL)banned
                            connected:(BOOL)connected
                             keyKnown:(BOOL)keyKnown
                              ourRole:(NSInteger)ourRole
                           targetRole:(NSInteger)targetRole
{
    return nil;
}

+ (NSInteger)banListRowWithOurRole:(NSInteger)ourRole banned:(NSInteger)banned
{
    return 0;
}

+ (nullable NSString *)founderItemWithAdmin:(BOOL)admin
                                    checked:(BOOL)checked
                                    ourRole:(NSInteger)ourRole
                                     isSelf:(BOOL)isSelf
                                     listed:(BOOL)listed
                                 targetRole:(NSInteger)targetRole
{
    return nil;
}

@end
