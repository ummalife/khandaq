// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupHiddenList.h"

#import "OCTGroupPhoto.h"
#import "OCTToxConstants.h"

static const uint8_t kOCTGroupHiddenListMagic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTGroupHiddenListVersion = 0x02;
static const NSUInteger kOCTGroupHiddenListHead = 8;

const uint8_t kOCTGroupHiddenListPacketState = 0x6D;
const NSUInteger kOCTGroupHiddenListStateLength = 18;
const uint8_t kOCTGroupHiddenListFlagChange = 0x01;
const uint64_t kOCTGroupHiddenListClockSlackSeconds = 300;
const NSTimeInterval kOCTGroupHiddenListJoinDelaySeconds = 5;
const NSTimeInterval kOCTGroupHiddenListJoinJitterSeconds = 6;
const NSTimeInterval kOCTGroupHiddenListChangeSeconds = 30;

NSString *const kOCTGroupHiddenListReasonNotThisPacket = @"notThisPacket";
NSString *const kOCTGroupHiddenListReasonLength = @"length";
NSString *const kOCTGroupHiddenListReasonTime = @"time";
NSString *const kOCTGroupHiddenListReasonHidden = @"hidden";
NSString *const kOCTGroupHiddenListReasonRole = @"role";
NSString *const kOCTGroupHiddenListReasonCommunity = @"community";
NSString *const kOCTGroupHiddenListReasonFuture = @"future";

NSString *const kOCTGroupHiddenListLineHid = @"hid";
NSString *const kOCTGroupHiddenListLineShowed = @"showed";

#pragma mark - The state and what is read

@implementation OCTGroupHiddenListState

- (instancetype)initWithSetAt:(uint64_t)setAt hidden:(BOOL)hidden
{
    self = [super init];
    if (self) {
        _setAt = setAt;
        _hidden = hidden;
    }
    return self;
}

- (id)copyWithZone:(NSZone *)zone
{
    return self;
}

- (BOOL)isEqual:(id)object
{
    if (! [object isKindOfClass:[OCTGroupHiddenListState class]]) {
        return NO;
    }
    OCTGroupHiddenListState *other = object;
    return other.setAt == self.setAt && other.hidden == self.hidden;
}

- (NSUInteger)hash
{
    return (NSUInteger)(self.setAt * 2u + (self.hidden ? 1u : 0u));
}

- (NSString *)description
{
    return [NSString stringWithFormat:@"<OCTGroupHiddenListState %llu %@>", self.setAt, self.hidden ? @"hidden" : @"shown"];
}

@end

@interface OCTGroupHiddenListStateRead ()
@property (nonatomic, strong, readwrite, nullable) OCTGroupHiddenListState *state;
@property (nonatomic, assign, readwrite) BOOL change;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@end

@implementation OCTGroupHiddenListStateRead

+ (instancetype)dropped:(NSString *)reason
{
    OCTGroupHiddenListStateRead *read = [self new];
    read.reason = reason;
    return read;
}

@end

@interface OCTGroupHiddenListStateOutcome ()
@property (nonatomic, copy, readwrite) NSString *outcome;
@property (nonatomic, copy, readwrite, nullable) NSString *reason;
@property (nonatomic, strong, readwrite, nullable) OCTGroupHiddenListState *held;
@property (nonatomic, copy, readwrite, nullable) NSString *line;
@end

@implementation OCTGroupHiddenListStateOutcome

+ (instancetype)outcome:(NSString *)outcome
                 reason:(nullable NSString *)reason
                   held:(nullable OCTGroupHiddenListState *)held
                   line:(nullable NSString *)line
{
    OCTGroupHiddenListStateOutcome *out = [self new];
    out.outcome = outcome;
    out.reason = reason;
    out.held = held;
    out.line = line;
    return out;
}

- (BOOL)taken
{
    return [self.outcome isEqualToString:@"newer"];
}

@end

#pragma mark - The pace of a setter's changes (rule 15)

@interface OCTGroupHiddenListChangePace ()
@property (nonatomic, assign) BOOL sentOnce;
@property (nonatomic, assign) int64_t sentAtMs;
@property (nonatomic, strong, nullable) OCTGroupHiddenListState *waiting;
@end

@implementation OCTGroupHiddenListChangePace

+ (int64_t)spanMs
{
    return (int64_t)(kOCTGroupHiddenListChangeSeconds * 1000);
}

- (BOOL)changeAtMs:(int64_t)nowMs state:(OCTGroupHiddenListState *)state
{
    const int64_t span = [OCTGroupHiddenListChangePace spanMs];
    if (! self.sentOnce || nowMs - self.sentAtMs >= span || nowMs < self.sentAtMs) {
        self.sentOnce = YES;
        self.sentAtMs = nowMs;
        self.waiting = nil;
        return YES;
    }
    self.waiting = state;
    return NO;
}

- (int64_t)dueAtMs
{
    return self.waiting ? self.sentAtMs + [OCTGroupHiddenListChangePace spanMs] : -1;
}

- (nullable OCTGroupHiddenListState *)takeDueAtMs:(int64_t)nowMs
{
    const int64_t span = [OCTGroupHiddenListChangePace spanMs];
    if (! self.waiting || nowMs < self.sentAtMs + span) {
        return nil;
    }
    OCTGroupHiddenListState *due = self.waiting;
    self.waiting = nil;
    self.sentAtMs = self.sentAtMs + span;
    return due;
}

- (void)drop
{
    self.waiting = nil;
}

@end

#pragma mark - What the screens show (sections 5 and 6)

@implementation OCTGroupHiddenListRow

- (instancetype)initWithKey:(NSString *)key role:(NSInteger)role old:(BOOL)old
{
    self = [super init];
    if (self) {
        _key = [key copy];
        _role = role;
        _old = old;
    }
    return self;
}

@end

@interface OCTGroupHiddenListView ()
@property (nonatomic, assign, readwrite) BOOL hidden;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *list;
@property (nonatomic, assign, readwrite) BOOL oldHeading;
@property (nonatomic, assign, readwrite) BOOL othersLine;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *mentions;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *contactsOffer;
@property (nonatomic, assign, readwrite) BOOL peerLines;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *roleLines;
@property (nonatomic, assign, readwrite) BOOL ownLines;
@property (nonatomic, copy, readwrite) NSArray<NSString *> *namedAuthors;
@property (nonatomic, assign, readwrite) BOOL controlOffered;
@property (nonatomic, assign, readwrite) BOOL controlOn;
@property (nonatomic, assign, readwrite) BOOL controlEnabled;
@end

@implementation OCTGroupHiddenListView
@end

@implementation OCTGroupHiddenList

#pragma mark - The packet (section 3)

+ (NSData *)statePacketWithFlags:(uint8_t)flags setAt:(uint64_t)setAt hidden:(uint8_t)hidden
{
    NSMutableData *data = [NSMutableData dataWithCapacity:kOCTGroupHiddenListStateLength];
    [data appendBytes:kOCTGroupHiddenListMagic length:sizeof(kOCTGroupHiddenListMagic)];
    [data appendBytes:&kOCTGroupHiddenListVersion length:1];
    [data appendBytes:&kOCTGroupHiddenListPacketState length:1];
    [data appendBytes:&flags length:1];
    uint8_t number[8];
    for (int i = 0; i < 8; i++) {
        number[i] = (uint8_t)(setAt >> (56 - 8 * i));
    }
    [data appendBytes:number length:8];
    [data appendBytes:&hidden length:1];
    return data;
}

+ (NSData *)statePacketWithChange:(BOOL)change state:(OCTGroupHiddenListState *)state
{
    return [self statePacketWithFlags:change ? kOCTGroupHiddenListFlagChange : 0 setAt:state.setAt hidden:state.hidden ? 1 : 0];
}

+ (BOOL)isHiddenListPacket:(nullable NSData *)data
{
    if (data.length < kOCTGroupHiddenListHead) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    return memcmp(bytes, kOCTGroupHiddenListMagic, sizeof(kOCTGroupHiddenListMagic)) == 0
           && bytes[6] == kOCTGroupHiddenListVersion
           && bytes[7] == kOCTGroupHiddenListPacketState;
}

+ (OCTGroupHiddenListStateRead *)readState:(NSData *)data
{
    if (! [self isHiddenListPacket:data]) {
        return [OCTGroupHiddenListStateRead dropped:kOCTGroupHiddenListReasonNotThisPacket];
    }
    if (data.length != kOCTGroupHiddenListStateLength) {
        return [OCTGroupHiddenListStateRead dropped:kOCTGroupHiddenListReasonLength];
    }
    const uint8_t *bytes = data.bytes;
    const uint8_t flags = bytes[8];
    uint64_t setAt = 0;
    for (int i = 0; i < 8; i++) {
        setAt = (setAt << 8) | bytes[9 + i];
    }
    const uint8_t hidden = bytes[17];
    if (setAt == 0) {
        return [OCTGroupHiddenListStateRead dropped:kOCTGroupHiddenListReasonTime];
    }
    if (hidden > 1) {
        return [OCTGroupHiddenListStateRead dropped:kOCTGroupHiddenListReasonHidden];
    }
    OCTGroupHiddenListStateRead *read = [OCTGroupHiddenListStateRead new];
    read.state = [[OCTGroupHiddenListState alloc] initWithSetAt:setAt hidden:hidden == 1];
    read.change = (flags & kOCTGroupHiddenListFlagChange) != 0;
    return read;
}

#pragma mark - The state (section 2)

+ (NSComparisonResult)compareState:(OCTGroupHiddenListState *)a withState:(OCTGroupHiddenListState *)b
{
    if (a.setAt != b.setAt) {
        return a.setAt < b.setAt ? NSOrderedAscending : NSOrderedDescending;
    }
    if (a.hidden == b.hidden) {
        return NSOrderedSame;
    }
    return a.hidden ? NSOrderedDescending : NSOrderedAscending;
}

+ (OCTGroupHiddenListStateOutcome *)takeStateWithHeld:(nullable OCTGroupHiddenListState *)held
                                               packet:(NSData *)packet
                                           senderRole:(NSInteger)senderRole
                                            community:(BOOL)community
                                                  now:(uint64_t)now
{
    if (community) {
        return [OCTGroupHiddenListStateOutcome outcome:@"dropped" reason:kOCTGroupHiddenListReasonCommunity held:held line:nil];
    }
    OCTGroupHiddenListStateRead *read = [self readState:packet];
    if (! read.state) {
        return [OCTGroupHiddenListStateOutcome outcome:@"dropped" reason:read.reason held:held line:nil];
    }
    if (! [OCTGroupPhoto isManagerRole:senderRole]) {
        return [OCTGroupHiddenListStateOutcome outcome:@"dropped" reason:kOCTGroupHiddenListReasonRole held:held line:nil];
    }
    // Unsigned, as the reference: a time with its top bit set is far ahead, never before 1970.
    if (read.state.setAt > now + kOCTGroupHiddenListClockSlackSeconds) {
        return [OCTGroupHiddenListStateOutcome outcome:@"dropped" reason:kOCTGroupHiddenListReasonFuture held:held line:nil];
    }
    OCTGroupHiddenListState *state = read.state;
    if (! held || [self compareState:state withState:held] == NSOrderedDescending) {
        return [OCTGroupHiddenListStateOutcome outcome:@"newer"
                                                reason:nil
                                                  held:state
                                                  line:[self lineOfChange:read.change before:held after:state]];
    }
    if ([self compareState:state withState:held] == NSOrderedSame) {
        return [OCTGroupHiddenListStateOutcome outcome:@"same" reason:nil held:held line:nil];
    }
    return [OCTGroupHiddenListStateOutcome outcome:@"older" reason:nil held:held line:nil];
}

+ (nullable NSString *)lineOfChange:(BOOL)change
                             before:(nullable OCTGroupHiddenListState *)before
                              after:(OCTGroupHiddenListState *)after
{
    const BOOL wasHidden = before != nil && before.hidden;
    if (! change || after.hidden == wasHidden) {
        return nil;
    }
    return after.hidden ? kOCTGroupHiddenListLineHid : kOCTGroupHiddenListLineShowed;
}

+ (uint64_t)setAtForHeld:(nullable OCTGroupHiddenListState *)held now:(uint64_t)now
{
    if (! held) {
        return now;
    }
    return MAX(now, held.setAt + 1);
}

#pragma mark - What travels (section 4)

+ (BOOL)sendsAtJoinWithCommunity:(BOOL)community ourRole:(NSInteger)ourRole held:(nullable OCTGroupHiddenListState *)held
{
    return ! community && [OCTGroupPhoto isManagerRole:ourRole] && held != nil;
}

+ (int64_t)secondSendMsForDrawMs:(int64_t)drawMs
{
    const int64_t jitter = (int64_t)(kOCTGroupHiddenListJoinJitterSeconds * 1000);
    return (int64_t)(kOCTGroupHiddenListJoinDelaySeconds * 1000) + MAX((int64_t)0, MIN(jitter, drawMs));
}

#pragma mark - What is shown (sections 5 and 6)

+ (BOOL)hiddenFromCommunity:(BOOL)community ourRole:(NSInteger)ourRole held:(nullable OCTGroupHiddenListState *)held
{
    return ! community && held != nil && held.hidden && ! [OCTGroupPhoto isManagerRole:ourRole];
}

+ (BOOL)showsInHiddenView:(BOOL)hiddenView manager:(BOOL)manager you:(BOOL)you
{
    return ! hiddenView || you || manager;
}

+ (BOOL)mentionableInHiddenView:(BOOL)hiddenView manager:(BOOL)manager author:(BOOL)author
{
    return ! hiddenView || author || manager;
}

+ (BOOL)offersContactInHiddenView:(BOOL)hiddenView manager:(BOOL)manager
{
    return ! hiddenView || manager;
}

+ (BOOL)writesPeerLinesInHiddenView:(BOOL)hiddenView
{
    return ! hiddenView;
}

+ (BOOL)writesRoleLineInHiddenView:(BOOL)hiddenView newRole:(NSInteger)newRole
{
    return ! hiddenView || newRole == OCTToxGroupRoleModerator;
}

+ (BOOL)switchOfferedWithCommunity:(BOOL)community ourRole:(NSInteger)ourRole
{
    return ! community && [OCTGroupPhoto isManagerRole:ourRole];
}

+ (OCTGroupHiddenListView *)viewWithCommunity:(BOOL)community
                                      ourRole:(NSInteger)ourRole
                                         held:(nullable OCTGroupHiddenListState *)held
                                    connected:(BOOL)connected
                                          you:(NSString *)you
                                         rows:(NSArray<OCTGroupHiddenListRow *> *)rows
                                      authors:(NSArray<NSString *> *)authors
{
    const BOOL hiddenView = [self hiddenFromCommunity:community ourRole:ourRole held:held];
    NSString *own = [OCTGroupPhoto keyOf:you];
    NSMutableSet<NSString *> *wrote = [NSMutableSet set];
    for (NSString *author in authors) {
        [wrote addObject:[OCTGroupPhoto keyOf:author]];
    }
    NSMutableArray<NSString *> *list = [NSMutableArray array];
    NSMutableArray<NSString *> *mentions = [NSMutableArray array];
    NSMutableArray<NSString *> *contacts = [NSMutableArray array];
    BOOL oldHeading = NO;
    for (OCTGroupHiddenListRow *row in rows) {
        NSString *key = [OCTGroupPhoto keyOf:row.key];
        const BOOL isYou = [key isEqualToString:own];
        const BOOL manager = [OCTGroupPhoto isManagerRole:row.role];
        if ([self showsInHiddenView:hiddenView manager:manager you:isYou]) {
            [list addObject:key];
            oldHeading = oldHeading || row.old;
        }
        if (isYou) {
            continue;
        }
        if ([self mentionableInHiddenView:hiddenView manager:manager author:[wrote containsObject:key]]) {
            [mentions addObject:key];
        }
        if ([self offersContactInHiddenView:hiddenView manager:manager]) {
            [contacts addObject:key];
        }
    }
    NSMutableArray<NSString *> *roleLines = [NSMutableArray array];
    const NSInteger roles[3] = {OCTToxGroupRoleModerator, OCTToxGroupRoleUser, OCTToxGroupRoleObserver};
    NSArray<NSString *> *names = @[@"moderator", @"member", @"observer"];
    for (NSUInteger i = 0; i < 3; i++) {
        if ([self writesRoleLineInHiddenView:hiddenView newRole:roles[i]]) {
            [roleLines addObject:names[i]];
        }
    }
    OCTGroupHiddenListView *view = [OCTGroupHiddenListView new];
    view.hidden = hiddenView;
    view.list = list;
    view.oldHeading = oldHeading;
    view.othersLine = list.count < rows.count;
    view.mentions = [mentions sortedArrayUsingSelector:@selector(compare:)];
    view.contactsOffer = [contacts sortedArrayUsingSelector:@selector(compare:)];
    view.peerLines = [self writesPeerLinesInHiddenView:hiddenView];
    view.roleLines = roleLines;
    view.ownLines = YES;
    view.namedAuthors = [wrote.allObjects sortedArrayUsingSelector:@selector(compare:)];
    view.controlOffered = [self switchOfferedWithCommunity:community ourRole:ourRole];
    view.controlOn = view.controlOffered && held != nil && held.hidden;
    view.controlEnabled = view.controlOffered && connected;
    return view;
}

@end
