// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupModeration.h"

#import "OCTGroupPhoto.h"
#import "OCTNewMemberHistory.h"
#import "OCTToxConstants.h"

static const uint8_t kOCTGroupModerationMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
/// The magic, the version and the id.
static const NSUInteger kOCTGroupModerationHead = 8;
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

/// The first `length` bytes of `data`, zero-padded to `length`.
static NSData *OCTGroupModerationPadded(NSData *data, NSUInteger length)
{
    NSMutableData *out = [NSMutableData dataWithLength:length];
    [out replaceBytesInRange:NSMakeRange(0, MIN(length, data.length)) withBytes:data.bytes];
    return out;
}

static BOOL OCTGroupModerationIsZero(const uint8_t *bytes, NSUInteger length)
{
    for (NSUInteger i = 0; i < length; i++) {
        if (bytes[i] != 0) {
            return NO;
        }
    }
    return YES;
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

static void OCTGroupModerationAppendU32(NSMutableData *data, uint32_t value)
{
    uint8_t bytes[4];
    OCTGroupModerationPutU32(bytes, value);
    [data appendBytes:bytes length:sizeof(bytes)];
}

static void OCTGroupModerationAppendByte(NSMutableData *data, uint8_t value)
{
    [data appendBytes:&value length:1];
}

static int64_t OCTGroupModerationMs(NSTimeInterval seconds)
{
    return (int64_t)(seconds * 1000.0);
}

/// `base` and the draw, the draw kept within 0 and `jitter` (rules 24 and 28).
static int64_t OCTGroupModerationDelayMs(int64_t base, int64_t jitter, int64_t drawMs)
{
    return base + MAX((int64_t)0, MIN(jitter, drawMs));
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

- (instancetype)init
{
    self = [super init];
    if (self) {
        _entries = @[];
    }
    return self;
}

+ (instancetype)dropped:(NSString *)reason
{
    OCTGroupModerationEntriesRead *read = [self new];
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

static NSString *OCTGroupModerationSlotOf(OCTGroupModerationEntry *entry)
{
    if (entry.kind == OCTGroupModerationKindDeletion) {
        return OCTGroupModerationDeletionSlot(entry.keyHex, entry.anchorKind, entry.anchor);
    }
    return OCTGroupModerationRegisterSlot(entry.kind, entry.keyHex);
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
    const BOOL deletion = entry.kind == OCTGroupModerationKindDeletion;
    NSMutableDictionary<NSString *, OCTGroupModerationEntry *> *pool = deletion ? self.deletions : self.registers;
    const NSInteger limit = deletion ? self.deletionsLimit : self.registersLimit;
    NSString *slot = OCTGroupModerationSlotOf(entry);
    OCTGroupModerationEntry *held = pool[slot];
    if (held) {
        if ([OCTGroupModeration isEntry:entry newerThan:held]) {
            pool[slot] = entry;
            return [OCTGroupModerationOffer outcome:kOCTGroupModerationTaken gone:nil];
        }
        return [OCTGroupModerationOffer outcome:([entry isEqual:held] ? kOCTGroupModerationSame : kOCTGroupModerationOlder)
                                           gone:nil];
    }
    pool[slot] = entry;
    if ((NSInteger)pool.count <= limit) {
        return [OCTGroupModerationOffer outcome:kOCTGroupModerationTaken gone:nil];
    }
    OCTGroupModerationEntry *gone = nil;
    for (OCTGroupModerationEntry *one in pool.objectEnumerator) {
        if (! gone || [OCTGroupModeration entry:one goesBefore:gone]) {
            gone = one;
        }
    }
    [pool removeObjectForKey:OCTGroupModerationSlotOf(gone)];
    if ([gone isEqual:entry]) {
        return [OCTGroupModerationOffer outcome:kOCTGroupModerationLimit gone:nil];
    }
    return [OCTGroupModerationOffer outcome:kOCTGroupModerationTaken gone:gone];
}

- (NSArray<OCTGroupModerationEntry *> *)entries
{
    NSMutableArray<OCTGroupModerationEntry *> *all = [NSMutableArray arrayWithCapacity:self.registers.count + self.deletions.count];
    [all addObjectsFromArray:self.registers.allValues];
    [all addObjectsFromArray:self.deletions.allValues];
    [all sortUsingSelector:@selector(compare:)];
    return [all copy];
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
    for (OCTGroupModerationEntry *entry in self.registers.objectEnumerator) {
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
    return [out copy];
}

- (NSArray<OCTGroupModerationEntry *> *)aboutKey:(NSString *)keyHex
{
    NSString *key = OCTGroupModerationUpper(keyHex);
    NSMutableArray<OCTGroupModerationEntry *> *out = [NSMutableArray array];
    OCTGroupModerationEntry *purge = [self purgeOfKey:key];
    if (purge) {
        [out addObject:purge];
    }
    for (OCTGroupModerationEntry *entry in self.deletions.objectEnumerator) {
        if ([entry.keyHex isEqualToString:key]) {
            [out addObject:entry];
        }
    }
    return [out copy];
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
/// The states in the order they came: each a peer and what it holds.
@property (nonatomic, strong) NSMutableArray<NSArray<NSString *> *> *queue;
@property (nonatomic, assign) NSUInteger left;
@property (nonatomic, copy, readwrite, nullable) NSString *waiting;
@end

@implementation OCTGroupModerationAsks

- (instancetype)init
{
    self = [super init];
    if (self) {
        _queue = [NSMutableArray array];
        _left = kOCTGroupModerationAsksPerJoin;
    }
    return self;
}

- (void)joined
{
    [self.queue removeAllObjects];
    self.left = kOCTGroupModerationAsksPerJoin;
    self.waiting = nil;
}

- (void)stateCameFromPeer:(NSString *)peer role:(NSInteger)role state:(NSString *)state
{
    if (! [OCTGroupPhoto isManagerRole:role]) {
        return;
    }
    NSIndexSet *earlier = [self.queue indexesOfObjectsPassingTest:^BOOL (NSArray<NSString *> *one, NSUInteger index, BOOL *stop) {
        return [one[0] isEqualToString:peer];
    }];
    [self.queue removeObjectsAtIndexes:earlier];
    [self.queue addObject:@[[peer copy], [state copy]]];
}

- (nullable NSString *)nextForCurrent:(NSString *)current
{
    if (self.waiting || self.left == 0) {
        return nil;
    }
    while (self.queue.count > 0) {
        NSArray<NSString *> *state = self.queue.firstObject;
        [self.queue removeObjectAtIndex:0];
        if ([state[1] isEqualToString:current]) {
            continue;
        }
        self.waiting = state[0];
        self.left -= 1;
        return self.waiting;
    }
    return nil;
}

- (void)endedForPeer:(NSString *)peer
{
    if (self.waiting && [peer isEqualToString:self.waiting]) {
        self.waiting = nil;
    }
}

@end

@interface OCTGroupModerationAnswerPace ()
@property (nonatomic, assign) NSUInteger limit;
/// The asks answered within the last 60 s, the oldest first: the peer and the time in ms of each.
@property (nonatomic, strong) NSMutableArray<NSString *> *peers;
@property (nonatomic, strong) NSMutableArray<NSNumber *> *times;
@end

@implementation OCTGroupModerationAnswerPace

- (instancetype)initWithCommunityFounder:(BOOL)communityFounder
{
    self = [super init];
    if (self) {
        _limit = communityFounder ? kOCTGroupModerationFounderAnswersPerMinute : kOCTGroupModerationAnswersPerMinute;
        _peers = [NSMutableArray array];
        _times = [NSMutableArray array];
    }
    return self;
}

- (BOOL)answerWithOurRole:(NSInteger)ourRole peer:(NSString *)peer nowMs:(int64_t)nowMs same:(BOOL)same
{
    if (! [OCTGroupPhoto isManagerRole:ourRole] || same) {
        return NO;
    }
    const int64_t span = OCTGroupModerationMs(kOCTGroupModerationAnswerPeerSeconds);
    while (self.times.count > 0 && nowMs - self.times.firstObject.longLongValue >= span) {
        [self.times removeObjectAtIndex:0];
        [self.peers removeObjectAtIndex:0];
    }
    if (self.times.count >= self.limit || [self.peers containsObject:peer]) {
        return NO;
    }
    [self.peers addObject:[peer copy]];
    [self.times addObject:@(nowMs)];
    return YES;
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
    return OCTGroupModerationDelayMs(self.afterSeconds * 1000, self.jitterSeconds * 1000, drawMs);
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

static BOOL OCTGroupModerationIsPacket(NSData *data, uint8_t packetId)
{
    return [OCTGroupModeration isModerationPacket:data] && ((const uint8_t *)data.bytes)[7] == packetId;
}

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

+ (nullable NSData *)fileAnchorOfHex:(nullable NSString *)fileIdHex
{
    NSData *anchor = [OCTGroupPhoto isChatId:fileIdHex] ? [OCTNewMemberHistory dataOfHex:fileIdHex] : nil;
    if (anchor.length != kOCTGroupModerationKeyLength || OCTGroupModerationIsZero(anchor.bytes, anchor.length)) {
        return nil;
    }
    return anchor;
}

+ (OCTGroupModerationEntryRead *)readEntry:(NSData *)data offset:(NSUInteger)offset
{
    if (offset > data.length || data.length - offset < kOCTGroupModerationEntryLength) {
        return [OCTGroupModerationEntryRead entry:nil reason:kOCTGroupModerationReasonLength];
    }
    OCTGroupModerationEntry *entry = [[OCTGroupModerationEntry alloc]
                                      initWithRaw:[data subdataWithRange:NSMakeRange(offset, kOCTGroupModerationEntryLength)]];
    const uint8_t *raw = [entry rawBytes];
    const uint8_t kind = raw[0];
    if (kind < OCTGroupModerationKindBan || kind > OCTGroupModerationKindDeletion) {
        return [OCTGroupModerationEntryRead entry:nil reason:kOCTGroupModerationReasonKind];
    }
    if (OCTGroupModerationIsZero(raw + 1, kOCTGroupModerationKeyLength)) {
        return [OCTGroupModerationEntryRead entry:nil reason:kOCTGroupModerationReasonKey];
    }
    if (entry.at == 0) {
        return [OCTGroupModerationEntryRead entry:nil reason:kOCTGroupModerationReasonTime];
    }
    const uint8_t anchorKind = raw[1 + kOCTGroupModerationKeyLength + 8];
    const uint8_t *anchor = raw + kOCTGroupModerationEntryLength - kOCTGroupModerationKeyLength;
    BOOL good;
    if (kind != OCTGroupModerationKindDeletion) {
        good = anchorKind == OCTGroupModerationAnchorKindNone && OCTGroupModerationIsZero(anchor, kOCTGroupModerationKeyLength);
    }
    else if (anchorKind == OCTGroupModerationAnchorKindText) {
        good = ! OCTGroupModerationIsZero(anchor, 4) && OCTGroupModerationIsZero(anchor + 4, kOCTGroupModerationKeyLength - 4);
    }
    else if (anchorKind == OCTGroupModerationAnchorKindFile) {
        good = ! OCTGroupModerationIsZero(anchor, kOCTGroupModerationKeyLength);
    }
    else {
        good = NO;
    }
    return good ? [OCTGroupModerationEntryRead entry:entry reason:nil]
                : [OCTGroupModerationEntryRead entry:nil reason:kOCTGroupModerationReasonAnchor];
}

#pragma mark - The packets (section 4)

+ (BOOL)isModerationPacket:(nullable NSData *)data
{
    if (data.length < kOCTGroupModerationHead) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    if (memcmp(bytes, kOCTGroupModerationMagic, sizeof(kOCTGroupModerationMagic)) != 0) {
        return NO;
    }
    return bytes[6] == kOCTGroupModerationVersion
           && (bytes[7] == kOCTGroupModerationPacketEntries || bytes[7] == kOCTGroupModerationPacketState);
}

+ (NSData *)entriesPacketWithFlags:(uint8_t)flags entries:(NSArray<OCTGroupModerationEntry *> *)entries
{
    NSParameterAssert(entries.count <= kOCTGroupModerationEntriesPerPacket);
    if (entries.count > kOCTGroupModerationEntriesPerPacket) {
        return [NSData data];
    }
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTGroupModerationEntriesHeadLength
                                                            + kOCTGroupModerationEntryLength * entries.count];
    [packet appendBytes:kOCTGroupModerationMagic length:sizeof(kOCTGroupModerationMagic)];
    OCTGroupModerationAppendByte(packet, kOCTGroupModerationVersion);
    OCTGroupModerationAppendByte(packet, kOCTGroupModerationPacketEntries);
    OCTGroupModerationAppendByte(packet, flags);
    OCTGroupModerationAppendByte(packet, (uint8_t)entries.count);
    for (OCTGroupModerationEntry *entry in entries) {
        [packet appendData:entry.bytes];
    }
    return packet;
}

+ (OCTGroupModerationEntriesRead *)readEntries:(NSData *)data
{
    if (! OCTGroupModerationIsPacket(data, kOCTGroupModerationPacketEntries)) {
        return [OCTGroupModerationEntriesRead dropped:kOCTGroupModerationReasonNotThisPacket];
    }
    if (data.length < kOCTGroupModerationEntriesHeadLength) {
        return [OCTGroupModerationEntriesRead dropped:kOCTGroupModerationReasonLength];
    }
    const uint8_t *bytes = data.bytes;
    const uint8_t flags = bytes[8];
    const NSUInteger count = bytes[9];
    if (count > kOCTGroupModerationEntriesPerPacket) {
        return [OCTGroupModerationEntriesRead dropped:kOCTGroupModerationReasonCount];
    }
    if (data.length != kOCTGroupModerationEntriesHeadLength + kOCTGroupModerationEntryLength * count) {
        return [OCTGroupModerationEntriesRead dropped:kOCTGroupModerationReasonLength];
    }
    NSMutableArray<OCTGroupModerationEntryRead *> *entries = [NSMutableArray arrayWithCapacity:count];
    for (NSUInteger i = 0; i < count; i++) {
        [entries addObject:[self readEntry:data offset:kOCTGroupModerationEntriesHeadLength + kOCTGroupModerationEntryLength * i]];
    }
    OCTGroupModerationEntriesRead *read = [OCTGroupModerationEntriesRead new];
    read.change = (flags & kOCTGroupModerationFlagChange) != 0;
    read.last = (flags & kOCTGroupModerationFlagLast) != 0;
    read.entries = entries;
    return read;
}

+ (NSData *)statePacketWithKind:(NSInteger)kind count:(NSInteger)count digest:(NSData *)digest
{
    NSParameterAssert(digest.length == kOCTGroupModerationKeyLength);
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTGroupModerationStateLength];
    [packet appendBytes:kOCTGroupModerationMagic length:sizeof(kOCTGroupModerationMagic)];
    OCTGroupModerationAppendByte(packet, kOCTGroupModerationVersion);
    OCTGroupModerationAppendByte(packet, kOCTGroupModerationPacketState);
    OCTGroupModerationAppendByte(packet, (uint8_t)kind);
    // The count as a u16, as Java's (short): its low 16 bits.
    const uint16_t count16 = (uint16_t)count;
    OCTGroupModerationAppendByte(packet, (uint8_t)(count16 >> 8));
    OCTGroupModerationAppendByte(packet, (uint8_t)count16);
    [packet appendData:OCTGroupModerationPadded(digest, kOCTGroupModerationKeyLength)];
    return packet;
}

+ (OCTGroupModerationStateRead *)readState:(NSData *)data
{
    if (! OCTGroupModerationIsPacket(data, kOCTGroupModerationPacketState)) {
        return [OCTGroupModerationStateRead dropped:kOCTGroupModerationReasonNotThisPacket];
    }
    if (data.length != kOCTGroupModerationStateLength) {
        return [OCTGroupModerationStateRead dropped:kOCTGroupModerationReasonLength];
    }
    const uint8_t *bytes = data.bytes;
    const uint8_t kind = bytes[8];
    if (kind != OCTGroupModerationStateKindState && kind != OCTGroupModerationStateKindAsk) {
        return [OCTGroupModerationStateRead dropped:kOCTGroupModerationReasonKind];
    }
    OCTGroupModerationStateRead *read = [OCTGroupModerationStateRead new];
    read.kind = kind;
    read.count = ((NSInteger)bytes[9] << 8) | (NSInteger)bytes[10];
    read.digest = [data subdataWithRange:NSMakeRange(11, kOCTGroupModerationKeyLength)];
    return read;
}

#pragma mark - Packet 162 of the founder (section 10.4)

+ (BOOL)isFounderPacket:(nullable NSData *)data
{
    if (data.length < sizeof(kOCTGroupModerationProofPrefix) + 1) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    if (memcmp(bytes, kOCTGroupModerationProofPrefix, sizeof(kOCTGroupModerationProofPrefix)) != 0) {
        return NO;
    }
    const uint8_t why = bytes[sizeof(kOCTGroupModerationProofPrefix)];
    return why == OCTGroupModerationWhyWord || why == OCTGroupModerationWhyRoleAsk || why == OCTGroupModerationWhyResult;
}

/// The prefix of packet 162 and the why.
+ (NSMutableData *)proofHeadOfWhy:(OCTGroupModerationWhy)why length:(NSUInteger)length
{
    NSMutableData *packet = [NSMutableData dataWithCapacity:length];
    [packet appendBytes:kOCTGroupModerationProofPrefix length:sizeof(kOCTGroupModerationProofPrefix)];
    OCTGroupModerationAppendByte(packet, (uint8_t)why);
    return packet;
}

+ (NSData *)wordPacketWithChatId:(NSData *)chatId admin:(uint8_t)admin
{
    NSParameterAssert(chatId.length == kOCTGroupModerationKeyLength);
    NSMutableData *packet = [self proofHeadOfWhy:OCTGroupModerationWhyWord length:kOCTGroupModerationWordLength];
    [packet appendData:OCTGroupModerationPadded(chatId, kOCTGroupModerationKeyLength)];
    OCTGroupModerationAppendByte(packet, admin);
    return packet;
}

+ (NSData *)roleAskPacketWithChatId:(NSData *)chatId member:(NSData *)member role:(uint8_t)role nonce:(uint32_t)nonce
{
    NSParameterAssert(chatId.length == kOCTGroupModerationKeyLength);
    NSParameterAssert(member.length == kOCTGroupModerationKeyLength);
    NSMutableData *packet = [self proofHeadOfWhy:OCTGroupModerationWhyRoleAsk length:kOCTGroupModerationRoleAskLength];
    [packet appendData:OCTGroupModerationPadded(chatId, kOCTGroupModerationKeyLength)];
    [packet appendData:OCTGroupModerationPadded(member, kOCTGroupModerationKeyLength)];
    OCTGroupModerationAppendByte(packet, role);
    OCTGroupModerationAppendU32(packet, nonce);
    return packet;
}

+ (NSData *)resultPacketWithNonce:(uint32_t)nonce result:(uint8_t)result
{
    NSMutableData *packet = [self proofHeadOfWhy:OCTGroupModerationWhyResult length:kOCTGroupModerationResultLength];
    OCTGroupModerationAppendU32(packet, nonce);
    OCTGroupModerationAppendByte(packet, result);
    return packet;
}

+ (OCTGroupModerationProofRead *)readProof:(NSData *)data
{
    if (! [self isFounderPacket:data]) {
        return [OCTGroupModerationProofRead dropped:kOCTGroupModerationReasonNotThisPacket];
    }
    const uint8_t *bytes = data.bytes;
    // What follows the prefix and the why.
    const NSUInteger at = sizeof(kOCTGroupModerationProofPrefix) + 1;
    const uint8_t why = bytes[at - 1];
    const NSUInteger size = why == OCTGroupModerationWhyWord ? kOCTGroupModerationWordLength
                            : why == OCTGroupModerationWhyRoleAsk ? kOCTGroupModerationRoleAskLength
                            : kOCTGroupModerationResultLength;
    if (data.length != size) {
        return [OCTGroupModerationProofRead dropped:kOCTGroupModerationReasonLength];
    }
    OCTGroupModerationProofRead *read = [OCTGroupModerationProofRead new];
    if (why == OCTGroupModerationWhyWord) {
        const uint8_t admin = bytes[at + kOCTGroupModerationKeyLength];
        if (admin > 1) {
            return [OCTGroupModerationProofRead dropped:kOCTGroupModerationReasonAdmin];
        }
        read.why = why;
        read.chatId = [data subdataWithRange:NSMakeRange(at, kOCTGroupModerationKeyLength)];
        read.admin = admin;
        return read;
    }
    read.why = why;
    if (why == OCTGroupModerationWhyRoleAsk) {
        read.chatId = [data subdataWithRange:NSMakeRange(at, kOCTGroupModerationKeyLength)];
        read.member = [data subdataWithRange:NSMakeRange(at + kOCTGroupModerationKeyLength, kOCTGroupModerationKeyLength)];
        read.role = bytes[at + 2 * kOCTGroupModerationKeyLength];
        read.nonce = OCTGroupModerationU32(bytes + at + 2 * kOCTGroupModerationKeyLength + 1);
        return read;
    }
    read.nonce = OCTGroupModerationU32(bytes + at);
    read.value = bytes[at + 4];
    return read;
}

#pragma mark - What a device holds (section 3)

+ (BOOL)isEntry:(OCTGroupModerationEntry *)entry newerThan:(OCTGroupModerationEntry *)held
{
    if (entry.at != held.at) {
        return entry.at > held.at;
    }
    return entry.kind == OCTGroupModerationKindBan && held.kind == OCTGroupModerationKindUnban;
}

+ (BOOL)entry:(OCTGroupModerationEntry *)a goesBefore:(OCTGroupModerationEntry *)b
{
    if (a.at != b.at) {
        return a.at < b.at;
    }
    return [a compare:b] == NSOrderedDescending;
}

+ (NSData *)digestOfEntries:(NSArray<OCTGroupModerationEntry *> *)entries
{
    NSMutableData *preimage = [[kOCTGroupModerationDigestLabel dataUsingEncoding:NSASCIIStringEncoding] mutableCopy];
    for (OCTGroupModerationEntry *entry in [entries sortedArrayUsingSelector:@selector(compare:)]) {
        [preimage appendData:entry.bytes];
    }
    return [OCTGroupPhoto sha256:preimage];
}

+ (BOOL)mayModerateWithActor:(NSInteger)actor target:(NSInteger)target
{
    if (actor == OCTToxGroupRoleFounder) {
        return target != OCTToxGroupRoleFounder;
    }
    if (actor == OCTToxGroupRoleModerator) {
        return target == OCTToxGroupRoleUser || target == OCTToxGroupRoleObserver;
    }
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
    if (! [OCTGroupPhoto isManagerRole:senderRole]) {
        return [OCTGroupModerationTaken outcome:kOCTGroupModerationDropped reason:kOCTGroupModerationReasonRole entry:nil gone:nil];
    }
    OCTGroupModerationEntryRead *read = [self readEntry:data offset:offset];
    OCTGroupModerationEntry *entry = read.entry;
    if (! entry) {
        return [OCTGroupModerationTaken outcome:kOCTGroupModerationPassedOver reason:read.reason entry:nil gone:nil];
    }
    if (entry.at > now + kOCTGroupModerationClockSlackSeconds) {
        return [OCTGroupModerationTaken outcome:kOCTGroupModerationDropped reason:kOCTGroupModerationReasonFuture entry:entry gone:nil];
    }
    if (senderKey && [entry.keyHex isEqualToString:OCTGroupModerationUpper(senderKey)]) {
        return [OCTGroupModerationTaken outcome:kOCTGroupModerationDropped reason:kOCTGroupModerationReasonSelf entry:entry gone:nil];
    }
    if (targetRole == OCTToxGroupRoleFounder) {
        return [OCTGroupModerationTaken outcome:kOCTGroupModerationDropped reason:kOCTGroupModerationReasonFounder entry:entry gone:nil];
    }
    if (senderRole == OCTToxGroupRoleModerator && targetRole == OCTToxGroupRoleModerator) {
        return [OCTGroupModerationTaken outcome:kOCTGroupModerationDropped
                                         reason:kOCTGroupModerationReasonModerator
                                          entry:entry
                                           gone:nil];
    }
    OCTGroupModerationOffer *offer = [store offer:entry];
    return [OCTGroupModerationTaken outcome:offer.outcome reason:nil entry:entry gone:offer.gone];
}

+ (uint64_t)writeAtWithKind:(OCTGroupModerationKind)kind heldAt:(uint64_t)heldAt now:(uint64_t)now
{
    if (kind == OCTGroupModerationKindDeletion || heldAt == 0) {
        return now;
    }
    const uint64_t after = heldAt + 1;
    return after > now ? after : now;
}

#pragma mark - What a device does with the entries (sections 6 and 7)

+ (BOOL)purgeTakesWithKey:(NSString *)purgeKey at:(uint64_t)at moment:(BOOL)moment author:(NSString *)author time:(uint64_t)time
{
    if (! [OCTGroupModerationUpper(purgeKey) isEqualToString:OCTGroupModerationUpper(author)]) {
        return NO;
    }
    return moment || time <= at;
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
    if ([what isEqualToString:kOCTGroupModerationWhatDelete]) {
        return [OCTGroupModerationAdmit admitted:YES reason:nil];
    }
    if (anchor && [store deletionOfKey:author anchorKind:anchorKind anchor:anchor]) {
        return [OCTGroupModerationAdmit admitted:NO reason:kOCTGroupModerationByDeletion];
    }
    const BOOL live = [way isEqualToString:kOCTGroupModerationWayLive];
    const uint64_t moment = live ? now : time;
    OCTGroupModerationEntry *purge = [store purgeOfKey:author];
    if (purge && purge.at >= moment) {
        return [OCTGroupModerationAdmit admitted:NO reason:kOCTGroupModerationByPurge];
    }
    OCTGroupModerationEntry *banOrUnban = [store registerOfKey:author];
    if (banOrUnban && banOrUnban.kind == OCTGroupModerationKindBan && (live || banOrUnban.at < moment)) {
        return [OCTGroupModerationAdmit admitted:NO reason:kOCTGroupModerationByBan];
    }
    return [OCTGroupModerationAdmit admitted:YES reason:nil];
}

+ (BOOL)entry:(OCTGroupModerationEntry *)entry
    takesRowOfAuthor:(nullable NSString *)author
              textId:(uint32_t)textId
           fileIdHex:(nullable NSString *)fileIdHex
                time:(uint64_t)time
              moment:(BOOL)moment
{
    // A row keeps its author's key in either case; "-1", none, or any other string is no key.
    const BOOL keyed = [OCTGroupPhoto isChatId:author];
    const BOOL theirs = keyed && [OCTGroupModerationUpper(author) isEqualToString:entry.keyHex];
    switch (entry.kind) {
        case OCTGroupModerationKindDeletion:
            if (entry.anchorKind == OCTGroupModerationAnchorKindText) {
                return theirs && textId != 0 && textId == entry.textId;
            }
            if (entry.anchorKind == OCTGroupModerationAnchorKindFile) {
                NSData *file = [self fileAnchorOfHex:fileIdHex];
                return file && [file isEqualToData:entry.anchor] && (theirs || ! keyed);
            }
            return NO;
        case OCTGroupModerationKindPurge:
            return keyed && [self purgeTakesWithKey:entry.keyHex at:entry.at moment:moment author:author time:time];
        case OCTGroupModerationKindBan:
        case OCTGroupModerationKindUnban:
            return NO;
    }
    return NO;
}

#pragma mark - How the entries travel (section 5)

+ (BOOL)sendsStateWithOurRole:(NSInteger)ourRole held:(NSInteger)held peerRole:(NSInteger)peerRole
{
    return [OCTGroupPhoto isManagerRole:ourRole] && held > 0 && peerRole != OCTToxGroupRoleObserver
           && peerRole != kOCTGroupModerationRoleNone;
}

+ (int64_t)stateDelayMsForDrawMs:(int64_t)drawMs
{
    return OCTGroupModerationDelayMs(OCTGroupModerationMs(kOCTGroupModerationJoinDelaySeconds),
                                     OCTGroupModerationMs(kOCTGroupModerationJoinJitterSeconds), drawMs);
}

+ (NSArray<NSData *> *)answerPacketsOfEntries:(NSArray<OCTGroupModerationEntry *> *)held
{
    NSArray<OCTGroupModerationEntry *> *sorted = [held sortedArrayUsingSelector:@selector(compare:)];
    NSMutableArray<NSData *> *out = [NSMutableArray array];
    NSUInteger start = 0;
    do {
        const NSUInteger end = MIN(sorted.count, start + kOCTGroupModerationEntriesPerPacket);
        const uint8_t flags = end == sorted.count ? kOCTGroupModerationFlagLast : 0;
        [out addObject:[self entriesPacketWithFlags:flags entries:[sorted subarrayWithRange:NSMakeRange(start, end - start)]]];
        start = end;
    } while (start < sorted.count);
    return [out copy];
}

+ (nullable OCTGroupModerationBanJoin *)banJoinWithOurRole:(NSInteger)ourRole banned:(BOOL)banned peerRole:(NSInteger)peerRole
{
    if (! [OCTGroupPhoto isManagerRole:ourRole] || ! banned
        || (peerRole != OCTToxGroupRoleUser && peerRole != OCTToxGroupRoleObserver)) {
        return nil;
    }
    if (ourRole == OCTToxGroupRoleFounder) {
        return [OCTGroupModerationBanJoin afterSeconds:(int64_t)kOCTGroupModerationFounderRemoveSeconds jitterSeconds:0];
    }
    return [OCTGroupModerationBanJoin afterSeconds:(int64_t)kOCTGroupModerationRemoveDelaySeconds
                                     jitterSeconds:(int64_t)kOCTGroupModerationRemoveJitterSeconds];
}

#pragma mark - Our own device (section 8)

+ (OCTGroupModerationSelfOutcome *)selfOutcomeWithOurKey:(BOOL)ourKey
                                                    kick:(BOOL)kick
                                              senderRole:(NSInteger)senderRole
                                                 ourRole:(NSInteger)ourRole
                                                 deleted:(BOOL)deleted
{
    OCTGroupModerationSelfOutcome *outcome = [OCTGroupModerationSelfOutcome new];
    if (! ourKey) {
        return outcome;
    }
    NSString *line;
    if (kick) {
        line = kOCTGroupModerationLineRemoved;
    }
    else {
        if (! [OCTGroupPhoto isManagerRole:senderRole] || ourRole == OCTToxGroupRoleFounder
            || (senderRole == OCTToxGroupRoleModerator && ourRole == OCTToxGroupRoleModerator)) {
            return outcome;
        }
        line = kOCTGroupModerationLineBanned;
    }
    outcome.leave = YES;
    outcome.line = line;
    outcome.joinAgain = [self refusesJoinWithLine:(deleted ? nil : line)] ? kOCTGroupModerationJoinRefused
                                                                           : kOCTGroupModerationJoinAllowed;
    outcome.byItself = @NO;
    return outcome;
}

+ (BOOL)refusesJoinWithLine:(nullable NSString *)line
{
    return [line isEqualToString:kOCTGroupModerationLineBanned];
}

#pragma mark - The screens (sections 2 and 9)

+ (nullable OCTGroupModerationSheet *)sheetWithConnected:(BOOL)connected
                                                 ourRole:(NSInteger)ourRole
                                                messages:(NSArray<OCTGroupModerationSheetMessage *> *)messages
{
    if (! [OCTGroupPhoto isManagerRole:ourRole] || ! connected || messages.count == 0) {
        return nil;
    }
    NSMutableArray<OCTGroupModerationSheetMessage *> *members = [NSMutableArray array];
    for (OCTGroupModerationSheetMessage *message in messages) {
        if (message.isPrivate || ! message.named) {
            return nil;
        }
        if (! message.author) {
            continue;
        }
        if (! [self mayModerateWithActor:ourRole target:message.role]) {
            return nil;
        }
        [members addObject:message];
    }
    if (members.count == 0) {
        return nil;
    }
    NSMutableArray<NSString *> *authors = [NSMutableArray array];
    for (OCTGroupModerationSheetMessage *member in members) {
        NSString *key = OCTGroupModerationUpper(member.author);
        if (! [authors containsObject:key]) {
            [authors addObject:key];
        }
    }
    const BOOL one = messages.count == 1;
    NSMutableArray<NSString *> *boxes = [NSMutableArray array];
    if (authors.count == 1) {
        if (one) {
            [boxes addObject:kOCTGroupModerationBoxReport];
        }
        [boxes addObject:kOCTGroupModerationBoxDeleteAll];
        [boxes addObject:kOCTGroupModerationBoxBan];
        OCTGroupModerationSheetMessage *first = members.firstObject;
        if (one && first.listed && first.role == OCTToxGroupRoleUser) {
            [boxes addObject:kOCTGroupModerationBoxMakeObserver];
        }
    }
    OCTGroupModerationSheet *sheet = [OCTGroupModerationSheet new];
    sheet.several = ! one;
    sheet.boxes = boxes;
    sheet.deletions = (NSInteger)members.count;
    sheet.own = (NSInteger)(messages.count - members.count);
    sheet.authors = authors.count == 1 ? authors : @[];
    return sheet;
}

+ (nullable NSString *)menuWithIsSelf:(BOOL)isSelf
                               banned:(BOOL)banned
                            connected:(BOOL)connected
                             keyKnown:(BOOL)keyKnown
                              ourRole:(NSInteger)ourRole
                           targetRole:(NSInteger)targetRole
{
    if (isSelf || ! [OCTGroupPhoto isManagerRole:ourRole] || ! connected || ! keyKnown) {
        return nil;
    }
    if (! [self mayModerateWithActor:ourRole target:targetRole]) {
        return nil;
    }
    return banned ? kOCTGroupModerationItemUnban : kOCTGroupModerationItemBan;
}

+ (NSInteger)banListRowWithOurRole:(NSInteger)ourRole banned:(NSInteger)banned
{
    return [OCTGroupPhoto isManagerRole:ourRole] && banned > 0 ? banned : 0;
}

+ (nullable NSString *)founderItemWithAdmin:(BOOL)admin
                                    checked:(BOOL)checked
                                    ourRole:(NSInteger)ourRole
                                     isSelf:(BOOL)isSelf
                                     listed:(BOOL)listed
                                 targetRole:(NSInteger)targetRole
{
    if (! admin || ! checked || ourRole != OCTToxGroupRoleModerator) {
        return nil;
    }
    if (isSelf || ! listed || targetRole == OCTToxGroupRoleFounder || targetRole == kOCTGroupModerationRoleNone) {
        return nil;
    }
    return targetRole == OCTToxGroupRoleModerator ? kOCTGroupModerationItemMakeMember : kOCTGroupModerationItemMakeModerator;
}

@end
