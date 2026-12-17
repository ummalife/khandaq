// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupPhotos.h"

#import "OCTGroupPhoto.h"
#import "OCTLogging.h"
#import "OCTNewMemberHistory.h"
#import "OCTToxConstants.h"

/// The asks for the JPEG of the state held (rule 21).
@interface OCTGroupPhotoAsks : NSObject
@property (nonatomic, strong) OCTGroupPhotoState *state;
/// The peers that sent that state, by key, in the order they sent it.
@property (nonatomic, strong) NSMutableOrderedSet<NSString *> *senders;
@property (nonatomic, strong) NSMutableSet<NSString *> *asked;
/// The peer asked now, whose answer is waited for 10 s.
@property (nonatomic, copy, nullable) NSString *out;
@property (nonatomic, copy, nullable) dispatch_block_t waitCancel;
/// The JPEG of a change is on its way to the group: the first ask waits for it (rule 19).
@property (nonatomic, copy, nullable) dispatch_block_t graceCancel;
@end

@implementation OCTGroupPhotoAsks

- (instancetype)initWithState:(OCTGroupPhotoState *)state
{
    self = [super init];
    if (self) {
        _state = state;
        _senders = [NSMutableOrderedSet orderedSet];
        _asked = [NSMutableSet set];
    }
    return self;
}

- (void)stop
{
    if (self.waitCancel) {
        self.waitCancel();
    }
    self.waitCancel = nil;
    if (self.graceCancel) {
        self.graceCancel();
    }
    self.graceCancel = nil;
    self.out = nil;
}

@end

@interface OCTGroupPhotos ()
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupPhotoAsks *> *asks;
/// The times (s) a group's JPEGs were taken, for the 20 a day of rule 23.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<NSNumber *> *> *taken;
@property (nonatomic, strong) NSMutableDictionary<NSString *, dispatch_block_t> *budgetWaits;
/// A group's state whose JPEG this device could not decode (rule 24): not asked for again.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupPhotoState *> *undecodable;
/// When we last answered an ask of a member of a group (s), by "<chat id>|<key>" (rule 25).
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *lastAnswer;
/// The times (s) we answered an ask, over all groups (rule 25).
@property (nonatomic, strong) NSMutableArray<NSNumber *> *answered;
/// When a change of ours last went to the group (ms), and the one held back for the 30 s (rule 26).
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *changeSentMs;
@property (nonatomic, strong) NSMutableDictionary<NSString *, dispatch_block_t> *changeWaits;
@end

@implementation OCTGroupPhotos

- (instancetype)initWithPlatform:(id<OCTGroupPhotosPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
        _asks = [NSMutableDictionary dictionary];
        _taken = [NSMutableDictionary dictionary];
        _budgetWaits = [NSMutableDictionary dictionary];
        _undecodable = [NSMutableDictionary dictionary];
        _lastAnswer = [NSMutableDictionary dictionary];
        _answered = [NSMutableArray array];
        _changeSentMs = [NSMutableDictionary dictionary];
        _changeWaits = [NSMutableDictionary dictionary];
    }
    return self;
}

+ (BOOL)isGroupPhotoPacket:(NSData *)data
{
    return [OCTGroupPhoto packetIdOf:data] != 0;
}

- (uint64_t)nowS
{
    const int64_t ms = [self.platform groupPhotoNowMs];
    return ms > 0 ? (uint64_t)(ms / 1000) : 0;
}

+ (BOOL)isCommunity:(NSString *)chatId
{
    return [OCTNewMemberHistory isCommunityChatId:chatId];
}

- (BOOL)hasJpegOfChatId:(NSString *)chatId held:(nullable OCTGroupPhotoState *)held
{
    return held.hasPhoto && [self.platform groupPhotoJpegOfChatId:chatId].length > 0;
}

#pragma mark - The packets

/// The chat id toxcore gives the group, upper case; nil for none and for anything that is not 64 ASCII hex digits, which
/// nothing of the photo is read, kept or sent for.
- (nullable NSString *)chatIdOfGroupNumber:(uint32_t)groupNumber
{
    NSString *chatId = [self.platform groupPhotoChatIdOfGroupNumber:groupNumber];
    return [OCTGroupPhoto isChatId:chatId] ? chatId.uppercaseString : nil;
}

- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    const uint8_t packetId = [OCTGroupPhoto packetIdOf:data];
    NSString *chatId = [self chatIdOfGroupNumber:groupNumber];

    if (! platform || packetId == 0 || ! chatId) {
        return;
    }

    NSString *peerKey = [OCTGroupPhoto keyOf:[platform groupPhotoKeyOfPeer:peerId group:groupNumber]];

    if (packetId == kOCTGroupPhotoPacketState) {
        NSInteger role = [platform groupPhotoRoleOfPeer:peerId group:groupNumber];
        [self takeState:data chatId:chatId groupNumber:groupNumber peerId:peerId peerKey:peerKey role:role];
    }
    else if (packetId == kOCTGroupPhotoPacketAsk) {
        [self answer:data chatId:chatId groupNumber:groupNumber peerKey:peerKey];
    }
    else {
        [self takePhoto:data chatId:chatId groupNumber:groupNumber peerKey:peerKey];
    }
}

- (void)takeState:(NSData *)data
           chatId:(NSString *)chatId
      groupNumber:(uint32_t)groupNumber
           peerId:(uint32_t)peerId
          peerKey:(NSString *)peerKey
             role:(NSInteger)role
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    OCTGroupPhotoState *held = [platform groupPhotoStateOfChatId:chatId];
    OCTGroupPhotoStateOutcome *out = [OCTGroupPhoto takeStateWithHeld:held
                                                            havePhoto:[self hasJpegOfChatId:chatId held:held]
                                                               packet:data
                                                           senderRole:role
                                                            community:[OCTGroupPhotos isCommunity:chatId]
                                                                  now:[self nowS]];
    switch (out.outcome) {
        case OCTGroupPhotoStateOutcomeNewer: {
            if (! [platform groupPhotoPutState:out.held jpeg:nil chatId:chatId]) {
                OCTLogWarn(@"group photo: group %u, a newer state not written", groupNumber);
                return;
            }
            OCTLogInfo(@"group photo: group %u, newer state: %@%@", groupNumber, out.held.hasPhoto ? @"photo" : @"removed",
                       out.change ? @", a change" : @"");
            [self stopAsksOfChatId:chatId];
            if (out.wantPhoto && peerKey.length > 0) {
                OCTGroupPhotoAsks *asks = [[OCTGroupPhotoAsks alloc] initWithState:out.held];
                self.asks[chatId] = asks;
                [asks.senders addObject:peerKey];
                if (out.change) {
                    // Rule 19: its JPEG follows it to the group; an ask goes only if it does not come.
                    __weak typeof(self) weakSelf = self;
                    __weak OCTGroupPhotoAsks *weakAsks = asks;
                    asks.graceCancel = [platform groupPhotoAfter:kOCTGroupPhotoAskWaitSeconds run:^{
                        weakAsks.graceCancel = nil;
                        [weakSelf askNextOfChatId:chatId];
                    }];
                }
                else {
                    [self askNextOfChatId:chatId];
                }
            }
            if (out.change) {
                [platform groupPhotoLineInGroup:groupNumber peerId:peerId removed:! out.held.hasPhoto];
            }
            break;
        }
        case OCTGroupPhotoStateOutcomeSame: {
            if (out.wantPhoto && peerKey.length > 0) {
                OCTGroupPhotoAsks *asks = self.asks[chatId];
                if (! asks || ! [asks.state isEqual:out.held]) {
                    [self stopAsksOfChatId:chatId];
                    asks = [[OCTGroupPhotoAsks alloc] initWithState:out.held];
                    self.asks[chatId] = asks;
                }
                [asks.senders addObject:peerKey];
                [self askNextOfChatId:chatId];
            }
            break;
        }
        case OCTGroupPhotoStateOutcomeDropped:
            OCTLogInfo(@"group photo: group %u, a state dropped: %@", groupNumber, out.reason);
            break;
        case OCTGroupPhotoStateOutcomeOlder:
            break;
    }
}

/// The asks of the group's state end: a new state, its JPEG here, a change of ours or the group gone.
- (void)stopAsksOfChatId:(NSString *)chatId
{
    OCTGroupPhotoAsks *old = self.asks[chatId];
    [self.asks removeObjectForKey:chatId];
    [old stop];
}

/// Asks the next sender of the state held for its JPEG, when one is missing and none is asked now (rule 21).
- (void)askNextOfChatId:(NSString *)chatId
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    OCTGroupPhotoAsks *asks = self.asks[chatId];
    if (! asks || ! platform) {
        return;
    }
    OCTGroupPhotoState *held = [platform groupPhotoStateOfChatId:chatId];
    if (! held || ! [asks.state isEqual:held] || [self hasJpegOfChatId:chatId held:held]
        || [held isEqual:self.undecodable[chatId]]) {
        [self stopAsksOfChatId:chatId];
        return;
    }
    if (asks.out || asks.graceCancel) {
        return;
    }
    const int64_t groupNumber = [platform groupPhotoGroupNumberOfChatId:chatId];
    if (groupNumber < 0 || [platform groupPhotoSelfRole:(uint32_t)groupNumber] == OCTToxGroupRoleObserver) {
        return;
    }
    const uint64_t now = [self nowS];
    NSMutableArray<NSNumber *> *times = [self takenTimesOfChatId:chatId now:now];
    if (times.count >= kOCTGroupPhotoTakesPerDay) {
        [self waitForBudgetOfChatId:chatId times:times now:now];
        return;
    }
    NSMutableSet<NSString *> *online = [NSMutableSet set];
    for (NSString *key in asks.senders) {
        if ([platform groupPhotoPeerOfKey:key group:(uint32_t)groupNumber] >= 0) {
            [online addObject:key];
        }
    }
    NSString *next = [OCTGroupPhoto nextAskFromSenders:asks.senders.array asked:asks.asked online:online];
    if (! next) {
        return;
    }
    [asks.asked addObject:next];
    asks.out = next;
    const int64_t peerId = [platform groupPhotoPeerOfKey:next group:(uint32_t)groupNumber];
    const BOOL sent = peerId >= 0 && [platform groupPhotoSendToPeer:(uint32_t)peerId
                                                              group:(uint32_t)groupNumber
                                                             packet:[OCTGroupPhoto askPacketWithDigest:held.digest]];
    OCTLogInfo(@"group photo: group %u, ask %lu%@", (uint32_t)groupNumber, (unsigned long)asks.asked.count,
               sent ? @"" : @", not sent");
    __weak typeof(self) weakSelf = self;
    __weak OCTGroupPhotoAsks *weakAsks = asks;
    asks.waitCancel = [platform groupPhotoAfter:kOCTGroupPhotoAskWaitSeconds run:^{
        OCTGroupPhotoAsks *still = weakAsks;
        still.waitCancel = nil;
        if (still && [next isEqualToString:still.out ?: @""]) {
            still.out = nil;
            [weakSelf askNextOfChatId:chatId];
        }
    }];
}

/// The times of the group's JPEGs taken in the last 24 hours, the older ones forgotten.
- (NSMutableArray<NSNumber *> *)takenTimesOfChatId:(NSString *)chatId now:(uint64_t)now
{
    NSMutableArray<NSNumber *> *times = self.taken[chatId];
    if (! times) {
        times = [NSMutableArray array];
        self.taken[chatId] = times;
    }
    NSIndexSet *old = [times indexesOfObjectsPassingTest:^BOOL (NSNumber *t, NSUInteger index, BOOL *stop) {
        return (int64_t)now - t.longLongValue >= 86400;
    }];
    [times removeObjectsAtIndexes:old];
    return times;
}

/// Rule 23: once the 24 hours allow, the asks of the state held begin again from none.
- (void)waitForBudgetOfChatId:(NSString *)chatId times:(NSArray<NSNumber *> *)times now:(uint64_t)now
{
    if (self.budgetWaits[chatId] || times.count == 0) {
        return;
    }
    int64_t oldest = INT64_MAX;
    for (NSNumber *t in times) {
        oldest = MIN(oldest, t.longLongValue);
    }
    const int64_t delay = MAX((int64_t)1, oldest + 86400 - (int64_t)now);
    OCTLogInfo(@"group photo: the 20 of a day are spent, asks wait %lld s", delay);
    __weak typeof(self) weakSelf = self;
    self.budgetWaits[chatId] = [self.platform groupPhotoAfter:(NSTimeInterval)delay run:^{
        __strong typeof(weakSelf) self = weakSelf;
        if (! self) {
            return;
        }
        [self.budgetWaits removeObjectForKey:chatId];
        OCTGroupPhotoAsks *asks = self.asks[chatId];
        [asks stop];
        [asks.asked removeAllObjects];
        [self askNextOfChatId:chatId];
    }];
}

- (void)takePhoto:(NSData *)data chatId:(NSString *)chatId groupNumber:(uint32_t)groupNumber peerKey:(NSString *)peerKey
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    OCTGroupPhotoState *held = [platform groupPhotoStateOfChatId:chatId];
    const uint64_t now = [self nowS];
    OCTGroupPhotoPhotoOutcome *out = [OCTGroupPhoto takePhotoWithHeld:held
                                                            havePhoto:[self hasJpegOfChatId:chatId held:held]
                                                               packet:data
                                                              takenAt:[self takenTimesOfChatId:chatId now:now]
                                                                  now:now];
    OCTGroupPhotoAsks *asks = self.asks[chatId];

    if (out.outcome == OCTGroupPhotoPhotoOutcomeTaken) {
        [[self takenTimesOfChatId:chatId now:now] addObject:@(now)];
        if (! [platform groupPhotoDecodes:out.read.jpeg]) {
            // Rule 24: counted, and the state stays without a picture.
            self.undecodable[chatId] = held;
            OCTLogInfo(@"group photo: group %u, a photo that does not decode dropped", groupNumber);
            [self stopAsksOfChatId:chatId];
            return;
        }
        if (! [platform groupPhotoPutState:held jpeg:out.read.jpeg chatId:chatId]) {
            OCTLogWarn(@"group photo: group %u, a photo not written", groupNumber);
            return;
        }
        OCTLogInfo(@"group photo: group %u, photo taken", groupNumber);
        [self stopAsksOfChatId:chatId];
    }
    else if (out.outcome == OCTGroupPhotoPhotoOutcomeAskNext) {
        if (asks && [peerKey isEqualToString:asks.out ?: @""]) {
            [asks stop];
            [self askNextOfChatId:chatId];
        }
    }
    else if ([out.reason isEqualToString:kOCTGroupPhotoReasonBudget]) {
        OCTLogInfo(@"group photo: group %u, a photo dropped: budget", groupNumber);
        [asks stop];
        [self waitForBudgetOfChatId:chatId times:[self takenTimesOfChatId:chatId now:now] now:now];
    }
    else if (! [out.reason isEqualToString:kOCTGroupPhotoReasonAlreadyHeld]) {
        OCTLogInfo(@"group photo: group %u, a photo dropped: %@", groupNumber, out.reason);
    }
}

- (void)answer:(NSData *)data chatId:(NSString *)chatId groupNumber:(uint32_t)groupNumber peerKey:(NSString *)peerKey
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    OCTGroupPhotoState *held = [platform groupPhotoStateOfChatId:chatId];
    const uint64_t now = [self nowS];
    NSIndexSet *old = [self.answered indexesOfObjectsPassingTest:^BOOL (NSNumber *t, NSUInteger index, BOOL *stop) {
        return (int64_t)now - t.longLongValue >= 60;
    }];
    [self.answered removeObjectsAtIndexes:old];
    NSString *peer = [NSString stringWithFormat:@"%@|%@", chatId, peerKey];
    OCTGroupPhotoAnswer *out = [OCTGroupPhoto answerAsk:data
                                                   held:held
                                              havePhoto:[self hasJpegOfChatId:chatId held:held]
                                              community:[OCTGroupPhotos isCommunity:chatId]
                                                ourRole:[platform groupPhotoSelfRole:groupNumber]
                                       lastAnswerToPeer:self.lastAnswer[peer]
                                             answeredAt:self.answered
                                                    now:now];
    if (out.outcome == OCTGroupPhotoAnswerSilent) {
        OCTLogInfo(@"group photo: group %u, an ask not answered: %@", groupNumber, out.reason);
        return;
    }
    NSData *wanted = [OCTGroupPhoto readAsk:data];
    NSData *jpeg = out.outcome == OCTGroupPhotoAnswerPhoto ? [platform groupPhotoJpegOfChatId:chatId] : nil;
    const int64_t peerId = peerKey.length > 0 ? [platform groupPhotoPeerOfKey:peerKey group:groupNumber] : -1;
    if (! wanted || peerId < 0) {
        return;
    }
    self.lastAnswer[peer] = @(now);
    [self.answered addObject:@(now)];
    const BOOL sent = [platform groupPhotoSendToPeer:(uint32_t)peerId
                                               group:groupNumber
                                              packet:[OCTGroupPhoto photoPacketWithDigest:wanted jpeg:jpeg]];
    OCTLogInfo(@"group photo: group %u, an ask answered: %@%@", groupNumber, jpeg ? @"photo" : @"not held",
               sent ? @"" : @", not sent");
}

#pragma mark - A peer that joins (rule 20)

- (void)peerJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    NSString *chatId = [self chatIdOfGroupNumber:groupNumber];
    if (! platform || ! chatId || [OCTGroupPhotos isCommunity:chatId]) {
        return;
    }
    NSString *peerKey = [OCTGroupPhoto keyOf:[platform groupPhotoKeyOfPeer:peerId group:groupNumber]];
    if (peerKey.length == 0 || [peerKey isEqualToString:[OCTGroupPhoto keyOf:[platform groupPhotoSelfKey:groupNumber]]]) {
        return;
    }
    const NSTimeInterval delay = kOCTGroupPhotoJoinDelaySeconds
                                 + [platform groupPhotoRandom:(uint32_t)(kOCTGroupPhotoJoinJitterSeconds * 1000) + 1] / 1000.0;
    __weak typeof(self) weakSelf = self;
    [platform groupPhotoAfter:delay run:^{
        [weakSelf serveJoinOfChatId:chatId peerKey:peerKey];
    }];
}

- (void)serveJoinOfChatId:(NSString *)chatId peerKey:(NSString *)peerKey
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    const int64_t groupNumber = [platform groupPhotoGroupNumberOfChatId:chatId];
    const int64_t peerId = groupNumber < 0 ? -1 : [platform groupPhotoPeerOfKey:peerKey group:(uint32_t)groupNumber];
    if (! platform || peerId < 0) {
        return;
    }
    const uint32_t group = (uint32_t)groupNumber;
    const NSInteger ourRole = [platform groupPhotoSelfRole:group];
    OCTGroupPhotoState *held = [platform groupPhotoStateOfChatId:chatId];
    if (! [OCTGroupPhoto isManagerRole:ourRole] || ! held) {
        return;
    }
    NSString *ourKey = [OCTGroupPhoto keyOf:[platform groupPhotoSelfKey:group]];
    NSMutableArray<NSString *> *managers = [NSMutableArray arrayWithObject:ourKey];
    for (NSNumber *peer in [platform groupPhotoPeersOnline:group]) {
        if ([OCTGroupPhoto isManagerRole:[platform groupPhotoRoleOfPeer:peer.unsignedIntValue group:group]]) {
            NSString *key = [OCTGroupPhoto keyOf:[platform groupPhotoKeyOfPeer:peer.unsignedIntValue group:group]];
            if (key.length > 0) {
                [managers addObject:key];
            }
        }
    }
    OCTGroupPhotoJoin *join = [OCTGroupPhoto joinWithCommunity:[OCTGroupPhotos isCommunity:chatId]
                                                       ourRole:ourRole
                                                      peerRole:[platform groupPhotoRoleOfPeer:(uint32_t)peerId group:group]
                                                          held:held
                                                     havePhoto:[self hasJpegOfChatId:chatId held:held]
                                                        ourKey:ourKey
                                                managersOnline:managers];
    if (join.state) {
        [platform groupPhotoSendToPeer:(uint32_t)peerId group:group packet:[OCTGroupPhoto statePacketWithChange:NO state:held]];
    }
    if (join.photo) {
        NSData *jpeg = [platform groupPhotoJpegOfChatId:chatId];
        if (jpeg.length > 0) {
            [platform groupPhotoSendToPeer:(uint32_t)peerId
                                     group:group
                                    packet:[OCTGroupPhoto photoPacketWithDigest:held.digest jpeg:jpeg]];
        }
    }
    OCTLogInfo(@"group photo: group %u, a peer joined: state %d, photo %d", group, join.state, join.photo);
}

#pragma mark - A change made here (rules 13, 19 and 26)

- (NSInteger)allowedForChatId:(NSString *)chatId
{
    // Anything but a chat id is no group of the photo (docs/GROUP-PHOTO.md rule 29): nothing is asked of it.
    if (! [OCTGroupPhoto isChatId:chatId] || [OCTGroupPhotos isCommunity:chatId]) {
        return OCTGroupPhotoResultNotAllowed;
    }
    NSString *upper = chatId.uppercaseString;
    id<OCTGroupPhotosPlatform> platform = self.platform;
    const int64_t groupNumber = [platform groupPhotoGroupNumberOfChatId:upper];
    if (! platform || groupNumber < 0 || ! [platform groupPhotoConnected:(uint32_t)groupNumber]) {
        return OCTGroupPhotoResultNotConnected;
    }
    return [OCTGroupPhoto isManagerRole:[platform groupPhotoSelfRole:(uint32_t)groupNumber]]
           ? OCTGroupPhotoResultDone : OCTGroupPhotoResultNotAllowed;
}

- (NSInteger)changeChatId:(NSString *)chatId jpeg:(nullable NSData *)jpeg
{
    const NSInteger allowed = [self allowedForChatId:chatId];
    if (allowed != OCTGroupPhotoResultDone) {
        return allowed;
    }
    NSString *upper = chatId.uppercaseString;
    id<OCTGroupPhotosPlatform> platform = self.platform;
    OCTGroupPhotoState *held = [platform groupPhotoStateOfChatId:upper];
    const uint64_t setAt = [OCTGroupPhoto setAtForHeld:held now:[self nowS]];
    OCTGroupPhotoState *state = jpeg.length > 0 ? [OCTGroupPhotoState photo:jpeg setAt:setAt] : [OCTGroupPhotoState removedAt:setAt];
    if (! [platform groupPhotoPutState:state jpeg:jpeg.length > 0 ? jpeg : nil chatId:upper]) {
        return OCTGroupPhotoResultFailed;
    }
    [self stopAsksOfChatId:upper];
    [self.undecodable removeObjectForKey:upper];
    const int64_t groupNumber = [platform groupPhotoGroupNumberOfChatId:upper];
    OCTLogInfo(@"group photo: group %lld, our change: %@", groupNumber, jpeg.length > 0 ? @"photo" : @"removed");
    if (groupNumber >= 0) {
        [platform groupPhotoLineInGroup:(uint32_t)groupNumber peerId:-1 removed:jpeg.length == 0];
    }
    [self sendChangeWhenAllowedOfChatId:upper];
    return OCTGroupPhotoResultDone;
}

/// Rule 26: one change a group in 30 s; a change made sooner goes when they end, the last one alone.
- (void)sendChangeWhenAllowedOfChatId:(NSString *)chatId
{
    if (self.changeWaits[chatId]) {
        return;
    }
    NSNumber *last = self.changeSentMs[chatId];
    const int64_t waitMs = last ? last.longLongValue + (int64_t)(kOCTGroupPhotoChangeSeconds * 1000) - [self.platform groupPhotoNowMs] : 0;
    if (waitMs <= 0) {
        [self sendChangeOfChatId:chatId];
        return;
    }
    __weak typeof(self) weakSelf = self;
    self.changeWaits[chatId] = [self.platform groupPhotoAfter:waitMs / 1000.0 run:^{
        __strong typeof(weakSelf) self = weakSelf;
        [self.changeWaits removeObjectForKey:chatId];
        [self sendChangeOfChatId:chatId];
    }];
}

- (void)sendChangeOfChatId:(NSString *)chatId
{
    id<OCTGroupPhotosPlatform> platform = self.platform;
    const int64_t groupNumber = [platform groupPhotoGroupNumberOfChatId:chatId];
    OCTGroupPhotoState *held = [platform groupPhotoStateOfChatId:chatId];
    if (! platform || groupNumber < 0 || ! held || ! [OCTGroupPhoto isManagerRole:[platform groupPhotoSelfRole:(uint32_t)groupNumber]]) {
        return;
    }
    const uint32_t group = (uint32_t)groupNumber;
    self.changeSentMs[chatId] = @([platform groupPhotoNowMs]);
    BOOL sent = [platform groupPhotoSendToGroup:group packet:[OCTGroupPhoto statePacketWithChange:YES state:held]];
    if (held.hasPhoto) {
        NSData *jpeg = [platform groupPhotoJpegOfChatId:chatId];
        if (jpeg.length > 0) {
            sent = [platform groupPhotoSendToGroup:group packet:[OCTGroupPhoto photoPacketWithDigest:held.digest jpeg:jpeg]] && sent;
        }
    }
    OCTLogInfo(@"group photo: group %u, our change went: %d", group, sent);
}

#pragma mark - Gone

- (void)forgetChatId:(NSString *)chatId
{
    if (! [OCTGroupPhoto isChatId:chatId]) {
        return;
    }
    NSString *upper = chatId.uppercaseString;
    [self stopAsksOfChatId:upper];
    dispatch_block_t budget = self.budgetWaits[upper];
    if (budget) {
        budget();
    }
    [self.budgetWaits removeObjectForKey:upper];
    dispatch_block_t change = self.changeWaits[upper];
    if (change) {
        change();
    }
    [self.changeWaits removeObjectForKey:upper];
    [self.taken removeObjectForKey:upper];
    [self.undecodable removeObjectForKey:upper];
    [self.changeSentMs removeObjectForKey:upper];
    NSString *prefix = [upper stringByAppendingString:@"|"];
    for (NSString *peer in self.lastAnswer.allKeys) {
        if ([peer hasPrefix:prefix]) {
            [self.lastAnswer removeObjectForKey:peer];
        }
    }
}

@end
