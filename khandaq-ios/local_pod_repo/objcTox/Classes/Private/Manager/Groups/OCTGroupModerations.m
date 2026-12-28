// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupModerations.h"

#import "OCTGroupPhoto.h"
#import "OCTLogging.h"
#import "OCTNewMemberHistory.h"
#import "OCTToxConstants.h"

static NSString *const kOCTGroupModerationsRowPrefix = @"kqmod_";

/// The chat id as the rows, the asks and the waits name a group: upper case; nil for anything that is not 64 ASCII hex
/// digits.
static NSString *_Nullable OCTGroupModerationsChatIdOf(NSString *_Nullable chatId)
{
    return [OCTGroupPhoto isChatId:chatId] ? chatId.uppercaseString : nil;
}

/// An anchor as an entry names one: 32 bytes, not all zero; nil names nothing.
static NSData *_Nullable OCTGroupModerationsAnchorOf(NSData *_Nullable anchor)
{
    if (anchor.length != kOCTGroupModerationKeyLength) {
        return nil;
    }
    const uint8_t *bytes = anchor.bytes;
    for (NSUInteger i = 0; i < anchor.length; i++) {
        if (bytes[i] != 0) {
            return anchor;
        }
    }
    return nil;
}

/// Rules 32, 36 and 37 against `held`, the entries of a group with some, for a message of `author`, a key: the anchor
/// `what` names (a text's or a file's), its time as the rules compare it, unsigned, as Android's Long.compareUnsigned.
static OCTGroupModerationAdmit *OCTGroupModerationsAdmitOf(OCTGroupModerationStore *held,
                                                          NSString *author,
                                                          NSString *way,
                                                          NSString *what,
                                                          NSData *_Nullable anchor,
                                                          int64_t timeMs,
                                                          uint64_t nowS)
{
    OCTGroupModerationAnchorKind anchorKind = OCTGroupModerationAnchorKindNone;
    if ([what isEqualToString:kOCTGroupModerationWhatMessage]) {
        anchorKind = OCTGroupModerationAnchorKindText;
    }
    else if ([what isEqualToString:kOCTGroupModerationWhatFile]) {
        anchorKind = OCTGroupModerationAnchorKindFile;
    }
    NSData *named = anchorKind == OCTGroupModerationAnchorKindNone ? nil : OCTGroupModerationsAnchorOf(anchor);
    return [OCTGroupModeration admitsWithStore:held
                                        author:[OCTGroupPhoto keyOf:author]
                                    anchorKind:anchorKind
                                        anchor:named
                                           way:way
                                          what:what
                                          time:(uint64_t)(timeMs / 1000)
                                           now:nowS];
}

/// A deletion or a purge takes rows; a ban and an unban take none (rule 32).
static BOOL OCTGroupModerationsTakesRows(OCTGroupModerationEntry *entry)
{
    return entry.kind == OCTGroupModerationKindDeletion || entry.kind == OCTGroupModerationKindPurge;
}

/// A state as the asks of rule 25 compare it: its count and its digest.
static NSString *OCTGroupModerationsStateOf(NSInteger count, NSData *_Nullable digest)
{
    return [NSString stringWithFormat:@"%ld:%@", (long)count, [OCTNewMemberHistory upperHexOfData:digest ?: [NSData data]]];
}

/// A copy of a store to change: the entries of a store within its limits, each in its own place.
static OCTGroupModerationStore *OCTGroupModerationsCopy(OCTGroupModerationStore *store)
{
    OCTGroupModerationStore *copy = [OCTGroupModerationStore new];
    for (OCTGroupModerationEntry *entry in store.entries) {
        [copy offer:entry];
    }
    return copy;
}

#pragma mark - An action

/// One entry of an action, before its `at`, which the writer sets from what it holds (rule 13).
@interface OCTGroupModerationWanted : NSObject
@property (nonatomic, assign) OCTGroupModerationKind kind;
/// Upper case; empty for none.
@property (nonatomic, copy) NSString *key;
@property (nonatomic, assign) OCTGroupModerationAnchorKind anchorKind;
/// 32 bytes.
@property (nonatomic, copy) NSData *anchor;
@end

@implementation OCTGroupModerationWanted
@end

@interface OCTGroupModerationAction ()
@property (nonatomic, strong) NSMutableArray<OCTGroupModerationWanted *> *wanted;
@end

@implementation OCTGroupModerationAction

- (instancetype)init
{
    self = [super init];
    if (self) {
        _wanted = [NSMutableArray array];
    }
    return self;
}

- (instancetype)addKind:(OCTGroupModerationKind)kind
                 author:(NSString *)author
             anchorKind:(OCTGroupModerationAnchorKind)anchorKind
                 anchor:(nullable NSData *)anchor
{
    OCTGroupModerationWanted *wanted = [OCTGroupModerationWanted new];
    wanted.kind = kind;
    wanted.key = [OCTGroupPhoto keyOf:author];
    wanted.anchorKind = anchorKind;
    wanted.anchor = anchor ?: [NSMutableData dataWithLength:kOCTGroupModerationKeyLength];
    [self.wanted addObject:wanted];
    return self;
}

- (instancetype)deleteTextOfAuthor:(NSString *)author textId:(uint32_t)textId
{
    return [self addKind:OCTGroupModerationKindDeletion
                  author:author
              anchorKind:OCTGroupModerationAnchorKindText
                  anchor:[OCTGroupModeration textAnchorOfId:textId]];
}

- (instancetype)deleteFileOfAuthor:(NSString *)author fileId:(NSData *)fileId
{
    // Of any other length, 32 zero bytes, which no entry reads as.
    NSData *anchor = fileId.length == kOCTGroupModerationKeyLength ? [fileId copy]
                                                                   : [NSMutableData dataWithLength:kOCTGroupModerationKeyLength];
    return [self addKind:OCTGroupModerationKindDeletion author:author anchorKind:OCTGroupModerationAnchorKindFile anchor:anchor];
}

- (instancetype)purgeOfAuthor:(NSString *)author
{
    return [self addKind:OCTGroupModerationKindPurge author:author anchorKind:OCTGroupModerationAnchorKindNone anchor:nil];
}

- (instancetype)banOfAuthor:(NSString *)author
{
    return [self addKind:OCTGroupModerationKindBan author:author anchorKind:OCTGroupModerationAnchorKindNone anchor:nil];
}

- (instancetype)unbanOfAuthor:(NSString *)author
{
    return [self addKind:OCTGroupModerationKindUnban author:author anchorKind:OCTGroupModerationAnchorKindNone anchor:nil];
}

- (NSUInteger)count
{
    return self.wanted.count;
}

- (OCTGroupModerationKind)kindAtIndex:(NSUInteger)index
{
    return self.wanted[index].kind;
}

- (NSString *)keyAtIndex:(NSUInteger)index
{
    return self.wanted[index].key;
}

- (nullable OCTGroupModerationEntry *)entryAtIndex:(NSUInteger)index
                                             store:(OCTGroupModerationStore *)store
                                               now:(uint64_t)now
{
    OCTGroupModerationWanted *wanted = self.wanted[index];
    NSData *key = wanted.key.length == 2 * kOCTGroupModerationKeyLength ? [OCTNewMemberHistory dataOfHex:wanted.key] : nil;
    if (key.length != kOCTGroupModerationKeyLength) {
        return nil;
    }
    OCTGroupModerationEntry *before = nil;
    if (wanted.kind == OCTGroupModerationKindPurge) {
        before = [store purgeOfKey:wanted.key];
    }
    else if (wanted.kind != OCTGroupModerationKindDeletion) {
        before = [store registerOfKey:wanted.key];
    }
    const uint64_t at = [OCTGroupModeration writeAtWithKind:wanted.kind heldAt:(before ? before.at : 0) now:now];
    return [[OCTGroupModerationEntry alloc] initWithKind:wanted.kind
                                                     key:key
                                                      at:at
                                              anchorKind:wanted.anchorKind
                                                  anchor:wanted.anchor];
}

@end

#pragma mark - A snapshot for a walk of rows (rule 37)

@interface OCTGroupModerationServe ()
/// The store of the group when the snapshot was made: one the runtime published, which is never changed again.
@property (nonatomic, strong, readonly) OCTGroupModerationStore *held;
- (instancetype)initWithHeld:(OCTGroupModerationStore *)held NS_DESIGNATED_INITIALIZER;
@end

@implementation OCTGroupModerationServe

- (instancetype)initWithHeld:(OCTGroupModerationStore *)held
{
    self = [super init];
    if (self) {
        _held = held;
    }
    return self;
}

- (BOOL)servesAuthor:(nullable NSString *)author
                what:(NSString *)what
              anchor:(nullable NSData *)anchor
              timeMs:(int64_t)timeMs
{
    if (! [OCTGroupPhoto isChatId:author]) {
        return YES;
    }
    // A row held is asked of at its own time: no clock is read.
    return OCTGroupModerationsAdmitOf(self.held, author, kOCTGroupModerationWayHeld, what, anchor, timeMs, 0).admitted;
}

@end

#pragma mark - The runtime

@interface OCTGroupModerations ()
/// The entries of each group as every thread reads them: a store put here is never changed again. Guarded by itself.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTGroupModerationStore *> *views;
// Everything below is the main thread's alone.
/// The asks of a joiner (rule 25), the one that waits for its answer, and the pace of the answers (rule 27).
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTGroupModerationAsks *> *asks;
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, dispatch_block_t> *askWaits;
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTGroupModerationAnswerPace *> *paces;
@end

@implementation OCTGroupModerations

- (instancetype)initWithPlatform:(id<OCTGroupModerationsPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
        _views = [NSMutableDictionary dictionary];
        _asks = [NSMutableDictionary dictionary];
        _askWaits = [NSMutableDictionary dictionary];
        _paces = [NSMutableDictionary dictionary];
    }
    return self;
}

+ (NSString *)rowPrefix
{
    return kOCTGroupModerationsRowPrefix;
}

- (uint64_t)nowS
{
    const int64_t ms = [self.platform moderationNowMs];
    return ms > 0 ? (uint64_t)(ms / 1000) : 0;
}

#pragma mark - The entries held (rules 11, 16 and 73)

- (NSString *)rowOfChatId:(NSString *)chatId
{
    return [kOCTGroupModerationsRowPrefix stringByAppendingString:chatId];
}

/// The store of a group as it is now, read from its row once. Never change what this returns.
- (OCTGroupModerationStore *)viewOfChatId:(NSString *)chatId
{
    @synchronized (self.views) {
        OCTGroupModerationStore *shown = self.views[chatId];
        if (! shown) {
            shown = [self loadChatId:chatId];
            self.views[chatId] = shown;
        }
        return shown;
    }
}

- (void)publish:(OCTGroupModerationStore *)store chatId:(NSString *)chatId
{
    @synchronized (self.views) {
        self.views[chatId] = store;
    }
}

- (OCTGroupModerationStore *)loadChatId:(NSString *)chatId
{
    OCTGroupModerationStore *store = [OCTGroupModerationStore new];
    NSString *kept = [self.platform moderationValueForKey:[self rowOfChatId:chatId]];
    if (! kept) {
        return store;
    }
    NSData *bytes = [[NSData alloc] initWithBase64EncodedString:kept options:0];
    if (! bytes) {
        OCTLogInfo(@"moderation: a row of entries that does not read");
        return store;
    }
    // Each entry as it reads (rule 18); what does not read, and a tail shorter than an entry, is passed over.
    for (NSUInteger at = 0; at + kOCTGroupModerationEntryLength <= bytes.length; at += kOCTGroupModerationEntryLength) {
        OCTGroupModerationEntry *entry = [OCTGroupModeration readEntry:bytes offset:at].entry;
        if (entry) {
            [store offer:entry];
        }
    }
    return store;
}

/// The entries of a store in ascending order of their bytes, 74 each, in Base64; none: no row.
- (BOOL)save:(OCTGroupModerationStore *)store chatId:(NSString *)chatId
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    if (! platform) {
        return NO;
    }
    NSArray<OCTGroupModerationEntry *> *entries = store.entries;
    if (entries.count == 0) {
        [platform moderationRemoveValueForKey:[self rowOfChatId:chatId]];
        return YES;
    }
    NSMutableData *bytes = [NSMutableData dataWithCapacity:entries.count * kOCTGroupModerationEntryLength];
    for (OCTGroupModerationEntry *entry in entries) {
        [bytes appendData:entry.bytes];
    }
    return [platform moderationSetValue:[bytes base64EncodedStringWithOptions:0] forKey:[self rowOfChatId:chatId]];
}

- (NSArray<OCTGroupModerationEntry *> *)heldForChatId:(nullable NSString *)chatId
{
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    return upper ? [self viewOfChatId:upper].entries : @[];
}

- (BOOL)isBannedKey:(nullable NSString *)key chatId:(nullable NSString *)chatId
{
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    return upper && [OCTGroupPhoto isChatId:key] && [[self viewOfChatId:upper] isBanned:key];
}

- (NSArray<OCTGroupModerationEntry *> *)bansForChatId:(nullable NSString *)chatId
{
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    return upper ? [self viewOfChatId:upper].bans : @[];
}

#pragma mark - What the entries keep out (rules 32, 36 and 37)

- (BOOL)admitsLiveOfChatId:(nullable NSString *)chatId
                    author:(nullable NSString *)author
                      what:(NSString *)what
                    anchor:(nullable NSData *)anchor
{
    return [self admitsOfChatId:chatId author:author way:kOCTGroupModerationWayLive what:what anchor:anchor timeMs:0];
}

- (BOOL)admitsHistoryOfChatId:(nullable NSString *)chatId
                       author:(nullable NSString *)author
                         what:(NSString *)what
                       anchor:(nullable NSData *)anchor
                       timeMs:(int64_t)timeMs
{
    return [self admitsOfChatId:chatId author:author way:kOCTGroupModerationWayHistory what:what anchor:anchor timeMs:timeMs];
}

- (BOOL)servesOfChatId:(nullable NSString *)chatId
                author:(nullable NSString *)author
                  what:(NSString *)what
                anchor:(nullable NSData *)anchor
                timeMs:(int64_t)timeMs
{
    return [self admitsOfChatId:chatId author:author way:kOCTGroupModerationWayHeld what:what anchor:anchor timeMs:timeMs];
}

- (nullable OCTGroupModerationServe *)serveOfChatId:(nullable NSString *)chatId
{
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    if (! upper) {
        return nil;
    }
    OCTGroupModerationStore *held = [self viewOfChatId:upper];
    return held.count > 0 ? [[OCTGroupModerationServe alloc] initWithHeld:held] : nil;
}

/// Rules 32, 36 and 37 against the entries held for the group: a message of no group or no key is never out.
- (BOOL)admitsOfChatId:(nullable NSString *)chatId
                author:(nullable NSString *)author
                   way:(NSString *)way
                  what:(NSString *)what
                anchor:(nullable NSData *)anchor
                timeMs:(int64_t)timeMs
{
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    if (! upper) {
        return YES;
    }
    // Read on any thread, a row at a time where history is served: with nothing held, nothing more is read.
    OCTGroupModerationStore *held = [self viewOfChatId:upper];
    if (held.count == 0 || ! [OCTGroupPhoto isChatId:author]) {
        return YES;
    }
    OCTGroupModerationAdmit *admit = OCTGroupModerationsAdmitOf(held, author, way, what, anchor, timeMs, [self nowS]);
    // A serve asks of each row it reads: what it leaves out is not logged.
    if (! admit.admitted && ! [way isEqualToString:kOCTGroupModerationWayHeld]) {
        OCTLogInfo(@"moderation: %@ %@ kept out by %@", way, what, admit.reason);
    }
    return admit.admitted;
}

#pragma mark - The packets (rules 14, 20, 21, 25 and 27)

- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    if (! platform || ! [OCTGroupModeration isModerationPacket:data]) {
        return;
    }
    NSString *chatId = OCTGroupModerationsChatIdOf([platform moderationChatIdOfGroupNumber:groupNumber]);
    if (! chatId) {
        return;
    }
    // The sender as toxcore gives it at the packet's moment (rules 14 and 21).
    const NSInteger role = [platform moderationRoleOfPeer:peerId group:groupNumber];
    NSString *key = [OCTGroupPhoto keyOf:[platform moderationKeyOfPeer:peerId group:groupNumber]];
    if (key.length == 0) {
        return;
    }
    const uint8_t *bytes = data.bytes;
    if (bytes[7] == kOCTGroupModerationPacketEntries) {
        [self takeEntries:data chatId:chatId groupNumber:groupNumber senderKey:key senderRole:role];
    }
    else {
        [self takeState:data chatId:chatId groupNumber:groupNumber peerId:peerId senderKey:key senderRole:role];
    }
}

- (void)takeEntries:(NSData *)data
             chatId:(NSString *)chatId
        groupNumber:(uint32_t)groupNumber
          senderKey:(NSString *)senderKey
         senderRole:(NSInteger)senderRole
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    OCTGroupModerationEntriesRead *read = [OCTGroupModeration readEntries:data];
    if (read.dropped) {
        OCTLogInfo(@"moderation: group %u, entries dropped: %@", groupNumber, read.reason);
        return;
    }
    OCTGroupModerationStore *working = OCTGroupModerationsCopy([self viewOfChatId:chatId]);
    NSString *selfKey = [OCTGroupPhoto keyOf:[platform moderationSelfKey:groupNumber]];
    const uint64_t now = [self nowS];
    NSMutableDictionary<NSString *, NSNumber *> *roles = [NSMutableDictionary dictionary];
    NSMutableArray<OCTGroupModerationEntry *> *taken = [NSMutableArray array];
    for (NSUInteger i = 0; i < read.entries.count; i++) {
        OCTGroupModerationEntry *entry = read.entries[i].entry;
        const NSInteger target = entry ? [self roleOfKey:entry.keyHex chatId:chatId groupNumber:groupNumber selfKey:selfKey known:roles]
                                       : kOCTGroupModerationRoleNone;
        OCTGroupModerationTaken *outcome = [OCTGroupModeration takeWithSenderRole:senderRole
                                                                         senderKey:senderKey
                                                                        targetRole:target
                                                                              data:data
                                                                            offset:kOCTGroupModerationEntriesHeadLength
                                                                                   + kOCTGroupModerationEntryLength * i
                                                                               now:now
                                                                             store:working];
        if (outcome.taken) {
            [taken addObject:outcome.entry];
        }
    }
    if (taken.count > 0) {
        if (! [self save:working chatId:chatId]) {
            OCTLogWarn(@"moderation: group %u, entries not written", groupNumber);
            return;
        }
        [self publish:working chatId:chatId];
        OCTLogInfo(@"moderation: group %u, entries taken %lu of %lu, held %ld", groupNumber, (unsigned long)taken.count,
                   (unsigned long)read.entries.count, (long)working.count);
        BOOL bannedUs = NO;
        for (OCTGroupModerationEntry *entry in taken) {
            if (OCTGroupModerationsTakesRows(entry)) {
                [platform moderationApplyEntry:entry chatId:chatId moment:read.change];
            }
            else if (entry.kind == OCTGroupModerationKindBan && [entry.keyHex isEqualToString:selfKey]) {
                bannedUs = YES;
            }
            else if (entry.kind == OCTGroupModerationKindBan) {
                [platform moderationBanHeldKey:entry.keyHex chatId:chatId];
            }
        }
        if (bannedUs) {
            [self bannedOurselvesChatId:chatId groupNumber:groupNumber senderRole:senderRole];
        }
        [platform moderationChangedOfChatId:chatId];
    }
    // Rule 25: the last packet of the answer that our ask waits for.
    if (read.last) {
        [self answerEndedChatId:chatId groupNumber:groupNumber senderKey:senderKey];
    }
}

/// The role of an entry's key (rules 1 and 14): ours for our own key, else the member's; once a packet.
- (NSInteger)roleOfKey:(NSString *)key
                chatId:(NSString *)chatId
           groupNumber:(uint32_t)groupNumber
               selfKey:(NSString *)selfKey
                 known:(NSMutableDictionary<NSString *, NSNumber *> *)known
{
    NSNumber *role = known[key];
    if (role) {
        return role.integerValue;
    }
    const NSInteger read = [key isEqualToString:selfKey] ? [self.platform moderationSelfRole:groupNumber]
                                                         : [self.platform moderationMemberRoleOfKey:key chatId:chatId];
    known[key] = @(read);
    return read;
}

- (void)takeState:(NSData *)data
           chatId:(NSString *)chatId
      groupNumber:(uint32_t)groupNumber
           peerId:(uint32_t)peerId
        senderKey:(NSString *)senderKey
       senderRole:(NSInteger)senderRole
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    OCTGroupModerationStateRead *read = [OCTGroupModeration readState:data];
    if (read.dropped) {
        OCTLogInfo(@"moderation: group %u, a state dropped: %@", groupNumber, read.reason);
        return;
    }
    OCTGroupModerationStore *held = [self viewOfChatId:chatId];
    if (read.kind == OCTGroupModerationStateKindState) {
        // Rule 21: the state is a manager's; any other is dropped. Rule 25: compared when its turn comes.
        if (! [OCTGroupPhoto isManagerRole:senderRole]) {
            return;
        }
        [[self asksOfChatId:chatId] stateCameFromPeer:senderKey role:senderRole state:OCTGroupModerationsStateOf(read.count, read.digest)];
        [self askNextChatId:chatId groupNumber:groupNumber];
        return;
    }
    // Rule 27: an ask, answered by a manager within its pace, unless it holds what we hold.
    const BOOL same = read.count == held.count && [read.digest isEqualToData:held.digest];
    if (! [[self paceOfChatId:chatId groupNumber:groupNumber] answerWithOurRole:[platform moderationSelfRole:groupNumber]
                                                                           peer:senderKey
                                                                          nowMs:[platform moderationNowMs]
                                                                           same:same]) {
        return;
    }
    NSArray<NSData *> *answer = [OCTGroupModeration answerPacketsOfEntries:held.entries];
    NSUInteger sent = 0;
    for (NSData *packet in answer) {
        if ([platform moderationSendToPeer:peerId group:groupNumber packet:packet]) {
            sent++;
        }
    }
    OCTLogInfo(@"moderation: group %u, an answer of %ld entries, sent %lu of %lu", groupNumber, (long)held.count,
               (unsigned long)sent, (unsigned long)answer.count);
}

- (OCTGroupModerationAsks *)asksOfChatId:(NSString *)chatId
{
    OCTGroupModerationAsks *asks = self.asks[chatId];
    if (! asks) {
        asks = [OCTGroupModerationAsks new];
        self.asks[chatId] = asks;
    }
    return asks;
}

- (OCTGroupModerationAnswerPace *)paceOfChatId:(NSString *)chatId groupNumber:(uint32_t)groupNumber
{
    OCTGroupModerationAnswerPace *pace = self.paces[chatId];
    if (! pace) {
        const BOOL communityFounder = [OCTNewMemberHistory isCommunityChatId:chatId]
            && [self.platform moderationSelfRole:groupNumber] == OCTToxGroupRoleFounder;
        pace = [[OCTGroupModerationAnswerPace alloc] initWithCommunityFounder:communityFounder];
        self.paces[chatId] = pace;
    }
    return pace;
}

- (void)cancelAskWaitOfChatId:(NSString *)chatId
{
    dispatch_block_t cancel = self.askWaits[chatId];
    [self.askWaits removeObjectForKey:chatId];
    if (cancel) {
        cancel();
    }
}

/// Rule 25: the next manager whose state differs from what is held now, asked once the one before ended.
- (void)askNextChatId:(NSString *)chatId groupNumber:(uint32_t)groupNumber
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    // Rule 26: what an observer sends, toxcore drops: it never asks.
    if (! platform || [platform moderationSelfRole:groupNumber] == OCTToxGroupRoleObserver) {
        return;
    }
    OCTGroupModerationAsks *asks = [self asksOfChatId:chatId];
    OCTGroupModerationStore *held = [self viewOfChatId:chatId];
    NSString *asked = [asks nextForCurrent:OCTGroupModerationsStateOf(held.count, held.digest)];
    if (! asked) {
        return;
    }
    const int64_t peerId = [platform moderationPeerOfKey:asked group:groupNumber];
    NSData *ask = [OCTGroupModeration statePacketWithKind:OCTGroupModerationStateKindAsk count:held.count digest:held.digest];
    const BOOL sent = peerId >= 0 && [platform moderationSendToPeer:(uint32_t)peerId group:groupNumber packet:ask];
    OCTLogInfo(@"moderation: group %u, an ask sent %d", groupNumber, sent);
    if (! sent) {
        // Gone, or not sent: nothing will answer it, and the next one is asked now.
        [asks endedForPeer:asked];
        [self askNextChatId:chatId groupNumber:groupNumber];
        return;
    }
    [self cancelAskWaitOfChatId:chatId];
    __weak typeof(self) weakSelf = self;
    self.askWaits[chatId] = [platform moderationAfter:kOCTGroupModerationAskWaitSeconds run:^{
        OCTGroupModerations *strongSelf = weakSelf;
        if (! strongSelf) {
            return;
        }
        [strongSelf.askWaits removeObjectForKey:chatId];
        [asks endedForPeer:asked];
        const int64_t number = [strongSelf.platform moderationGroupNumberOfChatId:chatId];
        if (number >= 0) {
            [strongSelf askNextChatId:chatId groupNumber:(uint32_t)number];
        }
    }];
}

- (void)answerEndedChatId:(NSString *)chatId groupNumber:(uint32_t)groupNumber senderKey:(NSString *)senderKey
{
    OCTGroupModerationAsks *asks = self.asks[chatId];
    if (! asks || ! [senderKey isEqualToString:asks.waiting]) {
        return;
    }
    [self cancelAskWaitOfChatId:chatId];
    [asks endedForPeer:senderKey];
    [self askNextChatId:chatId groupNumber:groupNumber];
}

- (void)selfJoinedGroupNumber:(uint32_t)groupNumber
{
    NSString *chatId = OCTGroupModerationsChatIdOf([self.platform moderationChatIdOfGroupNumber:groupNumber]);
    if (! chatId) {
        return;
    }
    [self cancelAskWaitOfChatId:chatId];
    [[self asksOfChatId:chatId] joined];
}

#pragma mark - A peer that joins (rules 24 and 28)

- (void)peerJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    [self peerCameGroupNumber:groupNumber peerId:peerId join:YES];
}

- (void)madeMemberGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    [self peerCameGroupNumber:groupNumber peerId:peerId join:NO];
}

- (void)peerCameGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId join:(BOOL)join
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    NSString *chatId = OCTGroupModerationsChatIdOf([platform moderationChatIdOfGroupNumber:groupNumber]);
    // With no entry held there is no ban to keep and no state to send (rules 24 and 28): nothing more is asked of toxcore,
    // whatever the number of members online.
    if (! platform || ! chatId || [self viewOfChatId:chatId].count == 0) {
        return;
    }
    NSString *key = [OCTGroupPhoto keyOf:[platform moderationKeyOfPeer:peerId group:groupNumber]];
    if (key.length == 0) {
        return;
    }
    // Our role and theirs as toxcore gives them at the join; one made member is a member by the event itself.
    const NSInteger ourRole = [platform moderationSelfRole:groupNumber];
    const NSInteger peerRole = join ? [platform moderationRoleOfPeer:peerId group:groupNumber] : OCTToxGroupRoleUser;
    OCTGroupModerationStore *held = [self viewOfChatId:chatId];
    __weak typeof(self) weakSelf = self;
    if (join) {
        OCTGroupModerationBanJoin *ban = [OCTGroupModeration banJoinWithOurRole:ourRole banned:[held isBanned:key] peerRole:peerRole];
        if (ban) {
            // At once, and again right before the removal: the first can come before its toxcore knows our role.
            [self sendBanChatId:chatId groupNumber:groupNumber key:key];
            const int64_t delayMs = [ban removeDelayMsForDrawMs:[platform moderationRandom:(uint32_t)(ban.jitterSeconds * 1000) + 1]];
            [platform moderationAfter:delayMs / 1000.0 run:^{
                [weakSelf removeBannedChatId:chatId key:key];
            }];
        }
    }
    if ([OCTGroupModeration sendsStateWithOurRole:ourRole held:held.count peerRole:peerRole]) {
        const uint32_t jitterMs = (uint32_t)(kOCTGroupModerationJoinJitterSeconds * 1000);
        const int64_t delayMs = [OCTGroupModeration stateDelayMsForDrawMs:[platform moderationRandom:jitterMs + 1]];
        [platform moderationAfter:delayMs / 1000.0 run:^{
            [weakSelf sendStateChatId:chatId key:key];
        }];
    }
}

- (void)sendBanChatId:(NSString *)chatId groupNumber:(uint32_t)groupNumber key:(NSString *)key
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    OCTGroupModerationEntry *ban = [[self viewOfChatId:chatId] registerOfKey:key];
    const int64_t peerId = platform ? [platform moderationPeerOfKey:key group:groupNumber] : -1;
    if (! ban || ban.kind != OCTGroupModerationKindBan || peerId < 0) {
        return;
    }
    const BOOL sent = [platform moderationSendToPeer:(uint32_t)peerId
                                               group:groupNumber
                                              packet:[OCTGroupModeration entriesPacketWithFlags:0 entries:@[ban]]];
    OCTLogInfo(@"moderation: group %u, a ban to a peer that joined sent %d", groupNumber, sent);
}

- (void)removeBannedChatId:(NSString *)chatId key:(NSString *)key
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    const int64_t groupNumber = platform ? [platform moderationGroupNumberOfChatId:chatId] : -1;
    const int64_t peerId = groupNumber < 0 ? -1 : [platform moderationPeerOfKey:key group:(uint32_t)groupNumber];
    if (peerId < 0) {
        return;
    }
    // Still a manager, still banned here, still a member or an observer.
    if (! [OCTGroupModeration banJoinWithOurRole:[platform moderationSelfRole:(uint32_t)groupNumber]
                                          banned:[[self viewOfChatId:chatId] isBanned:key]
                                        peerRole:[platform moderationRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber]]) {
        return;
    }
    [self sendBanChatId:chatId groupNumber:(uint32_t)groupNumber key:key];
    const BOOL removed = [platform moderationRemovePeer:(uint32_t)peerId group:(uint32_t)groupNumber];
    OCTLogInfo(@"moderation: group %lld, a banned peer that joined removed %d", groupNumber, removed);
}

- (void)sendStateChatId:(NSString *)chatId key:(NSString *)key
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    const int64_t groupNumber = platform ? [platform moderationGroupNumberOfChatId:chatId] : -1;
    const int64_t peerId = groupNumber < 0 ? -1 : [platform moderationPeerOfKey:key group:(uint32_t)groupNumber];
    if (peerId < 0) {
        return;
    }
    OCTGroupModerationStore *held = [self viewOfChatId:chatId];
    if (! [OCTGroupModeration sendsStateWithOurRole:[platform moderationSelfRole:(uint32_t)groupNumber]
                                               held:held.count
                                           peerRole:[platform moderationRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber]]) {
        return;
    }
    NSData *state = [OCTGroupModeration statePacketWithKind:OCTGroupModerationStateKindState count:held.count digest:held.digest];
    const BOOL sent = [platform moderationSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:state];
    OCTLogInfo(@"moderation: group %lld, the state of %ld entries to a peer that joined sent %d", groupNumber,
               (long)held.count, sent);
}

#pragma mark - An action made here (rules 1, 3, 8, 13, 23 and 43)

- (OCTGroupModerationActionResult)moderateChatId:(nullable NSString *)chatId action:(OCTGroupModerationAction *)action
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    if (! platform || ! upper || action.count == 0) {
        return OCTGroupModerationActionResultNotAllowed;
    }
    const int64_t groupNumber = [platform moderationGroupNumberOfChatId:upper];
    if (groupNumber < 0) {
        return OCTGroupModerationActionResultNotAllowed;
    }
    const NSInteger ourRole = [platform moderationSelfRole:(uint32_t)groupNumber];
    if (! [OCTGroupPhoto isManagerRole:ourRole]) {
        return OCTGroupModerationActionResultNotAllowed;
    }
    if (! [platform moderationConnected:(uint32_t)groupNumber]) {
        return OCTGroupModerationActionResultNotConnected;
    }
    NSString *selfKey = [OCTGroupPhoto keyOf:[platform moderationSelfKey:(uint32_t)groupNumber]];
    for (NSUInteger i = 0; i < action.count; i++) {
        NSString *key = [action keyAtIndex:i];
        if ([key isEqualToString:selfKey]
            || ! [OCTGroupModeration mayModerateWithActor:ourRole target:[platform moderationMemberRoleOfKey:key chatId:upper]]) {
            return OCTGroupModerationActionResultNotAllowed;
        }
    }
    return [self makeChatId:upper groupNumber:(uint32_t)groupNumber action:action];
}

- (OCTGroupModerationActionResult)makeChatId:(NSString *)chatId
                                 groupNumber:(uint32_t)groupNumber
                                      action:(OCTGroupModerationAction *)action
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    OCTGroupModerationStore *working = OCTGroupModerationsCopy([self viewOfChatId:chatId]);
    const uint64_t now = [self nowS];
    NSMutableArray<OCTGroupModerationEntry *> *made = [NSMutableArray array];
    for (NSUInteger i = 0; i < action.count; i++) {
        OCTGroupModerationEntry *entry = [action entryAtIndex:i store:working now:now];
        if (! entry || ! [OCTGroupModeration readEntry:entry.bytes offset:0].entry) {
            return OCTGroupModerationActionResultFailed;
        }
        if ([working offer:entry].taken) {
            [made addObject:entry];
        }
    }
    if (made.count == 0) {
        return OCTGroupModerationActionResultDone;
    }
    if (! [self save:working chatId:chatId]) {
        return OCTGroupModerationActionResultFailed;
    }
    [self publish:working chatId:chatId];
    // KHANDAQ (docs/NETWORK.md rule 74): each ban made holds here now.
    for (OCTGroupModerationEntry *entry in made) {
        if (entry.kind == OCTGroupModerationKindBan) {
            [platform moderationBanHeldKey:entry.keyHex chatId:chatId];
        }
    }
    // Rule 23: to the group with bit 0, 18 to a packet, at once.
    NSUInteger sent = 0;
    NSUInteger packets = 0;
    for (NSUInteger from = 0; from < made.count; from += kOCTGroupModerationEntriesPerPacket) {
        NSArray<OCTGroupModerationEntry *> *part = [made subarrayWithRange:NSMakeRange(from, MIN(made.count - from,
                                                                                                 kOCTGroupModerationEntriesPerPacket))];
        packets++;
        if ([platform moderationSendToGroup:groupNumber
                                     packet:[OCTGroupModeration entriesPacketWithFlags:kOCTGroupModerationFlagChange entries:part]]) {
            sent++;
        }
    }
    OCTLogInfo(@"moderation: group %u, our action: %lu entries, sent %lu of %lu", groupNumber, (unsigned long)made.count,
               (unsigned long)sent, (unsigned long)packets);
    [platform moderationChangedOfChatId:chatId];
    // Sections 6 and 7: what the deletions and the purge take from the rows here goes right after, so that a purge of
    // many rows keeps neither the packets nor the person waiting.
    NSArray<OCTGroupModerationEntry *> *ours = [made copy];
    __weak id<OCTGroupModerationsPlatform> weakPlatform = platform;
    [platform moderationAfter:0 run:^{
        id<OCTGroupModerationsPlatform> later = weakPlatform;
        for (OCTGroupModerationEntry *entry in ours) {
            if (OCTGroupModerationsTakesRows(entry)) {
                [later moderationApplyEntry:entry chatId:chatId moment:YES];
            }
        }
    }];
    return OCTGroupModerationActionResultDone;
}

- (void)removeBannedOfChatId:(nullable NSString *)chatId action:(OCTGroupModerationAction *)action
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    const int64_t groupNumber = platform && upper ? [platform moderationGroupNumberOfChatId:upper] : -1;
    if (groupNumber < 0) {
        return;
    }
    OCTGroupModerationStore *held = [self viewOfChatId:upper];
    for (NSUInteger i = 0; i < action.count; i++) {
        NSString *key = [action keyAtIndex:i];
        const BOOL banned = [action kindAtIndex:i] == OCTGroupModerationKindBan && [held isBanned:key];
        const int64_t peerId = banned ? [platform moderationPeerOfKey:key group:(uint32_t)groupNumber] : -1;
        if (peerId >= 0) {
            const BOOL removed = [platform moderationRemovePeer:(uint32_t)peerId group:(uint32_t)groupNumber];
            OCTLogInfo(@"moderation: group %lld, a member we banned removed %d", groupNumber, removed);
        }
    }
}

#pragma mark - Our own device (rules 39 to 41)

- (void)removedGroupNumber:(uint32_t)groupNumber
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    NSString *chatId = OCTGroupModerationsChatIdOf([platform moderationChatIdOfGroupNumber:groupNumber]);
    if (! platform || ! chatId) {
        return;
    }
    OCTGroupModerationSelfOutcome *outcome = [OCTGroupModeration selfOutcomeWithOurKey:YES
                                                                                  kick:YES
                                                                            senderRole:kOCTGroupModerationRoleNone
                                                                               ourRole:[platform moderationSelfRole:groupNumber]
                                                                               deleted:NO];
    if (! outcome.leave) {
        return;
    }
    [self keepLine:outcome.line chatId:chatId];
    OCTLogInfo(@"moderation: group %u, %@", groupNumber, outcome.line);
    [platform moderationLeaveChatId:chatId];
    [platform moderationChangedOfChatId:chatId];
}

- (void)bannedOurselvesChatId:(NSString *)chatId groupNumber:(uint32_t)groupNumber senderRole:(NSInteger)senderRole
{
    id<OCTGroupModerationsPlatform> platform = self.platform;
    OCTGroupModerationSelfOutcome *outcome = [OCTGroupModeration selfOutcomeWithOurKey:YES
                                                                                  kick:NO
                                                                            senderRole:senderRole
                                                                               ourRole:[platform moderationSelfRole:groupNumber]
                                                                               deleted:NO];
    if (! outcome.leave) {
        return;
    }
    [self keepLine:outcome.line chatId:chatId];
    OCTLogInfo(@"moderation: group %u, %@", groupNumber, outcome.line);
    [platform moderationLeaveChatId:chatId];
}

- (void)keepLine:(nullable NSString *)line chatId:(NSString *)chatId
{
    if (line && ! [self.platform moderationKeepLine:line chatId:chatId]) {
        OCTLogWarn(@"moderation: the line of a group not written");
    }
}

- (nullable NSString *)lineForChatId:(nullable NSString *)chatId
{
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    NSString *line = upper ? [self.platform moderationLineOfChatId:upper] : nil;
    return [line isEqualToString:kOCTGroupModerationLineRemoved] || [line isEqualToString:kOCTGroupModerationLineBanned] ? line : nil;
}

- (BOOL)refusesJoinOfChatId:(nullable NSString *)chatId
{
    return [OCTGroupModeration refusesJoinWithLine:[self lineForChatId:chatId]];
}

#pragma mark - Gone (rule 74)

- (void)forgetChatId:(nullable NSString *)chatId
{
    NSString *upper = OCTGroupModerationsChatIdOf(chatId);
    if (! upper) {
        return;
    }
    [self cancelAskWaitOfChatId:upper];
    [self.asks removeObjectForKey:upper];
    [self.paces removeObjectForKey:upper];
    [self.platform moderationRemoveValueForKey:[self rowOfChatId:upper]];
    @synchronized (self.views) {
        [self.views removeObjectForKey:upper];
    }
    [self.platform moderationChangedOfChatId:upper];
}

@end
