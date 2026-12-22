// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupHiddenLists.h"

#import "OCTGroupPhoto.h"
#import "OCTLogging.h"
#import "OCTNewMemberHistory.h"

static NSString *const kOCTGroupHiddenListRowPrefix = @"kqhl_";

@interface OCTGroupHiddenLists ()
/// The pace of our changes to each group (rule 15), and the wait of the one held back.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupHiddenListChangePace *> *paces;
@property (nonatomic, strong) NSMutableDictionary<NSString *, dispatch_block_t> *paceWaits;
@end

@implementation OCTGroupHiddenLists

- (instancetype)initWithPlatform:(id<OCTGroupHiddenListsPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
        _paces = [NSMutableDictionary dictionary];
        _paceWaits = [NSMutableDictionary dictionary];
    }
    return self;
}

+ (NSString *)rowPrefix
{
    return kOCTGroupHiddenListRowPrefix;
}

/// The chat id as the store and the waits name a group: upper case; nil for anything that is not 64 ASCII hex digits.
+ (nullable NSString *)chatIdOf:(nullable NSString *)chatId
{
    return [OCTGroupPhoto isChatId:chatId] ? chatId.uppercaseString : nil;
}

+ (BOOL)isCommunity:(NSString *)chatId
{
    return [OCTNewMemberHistory isCommunityChatId:chatId];
}

- (uint64_t)nowS
{
    const int64_t ms = [self.platform hiddenListNowMs];
    return ms > 0 ? (uint64_t)(ms / 1000) : 0;
}

#pragma mark - The store (rule 27)

- (nullable OCTGroupHiddenListState *)heldForChatId:(nullable NSString *)chatId
{
    NSString *upper = [OCTGroupHiddenLists chatIdOf:chatId];
    if (! upper || [OCTGroupHiddenLists isCommunity:upper]) {
        return nil;
    }
    NSString *value = [self.platform hiddenListValueForKey:[kOCTGroupHiddenListRowPrefix stringByAppendingString:upper]];
    // "<setAt>:<0 or 1>"; anything else is no state.
    NSArray<NSString *> *parts = [value componentsSeparatedByString:@":"];
    if (parts.count != 2 || parts[0].length == 0 || parts[0].length > 20) {
        return nil;
    }
    NSCharacterSet *digits = [NSCharacterSet characterSetWithCharactersInString:@"0123456789"];
    if ([parts[0] rangeOfCharacterFromSet:digits.invertedSet].location != NSNotFound) {
        return nil;
    }
    NSScanner *scanner = [NSScanner scannerWithString:parts[0]];
    unsigned long long setAt = 0;
    if (! [scanner scanUnsignedLongLong:&setAt] || ! scanner.isAtEnd || setAt == 0) {
        return nil;
    }
    if (! [parts[1] isEqualToString:@"0"] && ! [parts[1] isEqualToString:@"1"]) {
        return nil;
    }
    return [[OCTGroupHiddenListState alloc] initWithSetAt:(uint64_t)setAt hidden:[parts[1] isEqualToString:@"1"]];
}

- (BOOL)hold:(OCTGroupHiddenListState *)state chatId:(NSString *)chatId
{
    NSString *value = [NSString stringWithFormat:@"%llu:%d", (unsigned long long)state.setAt, state.hidden ? 1 : 0];
    return [self.platform hiddenListSetValue:value forKey:[kOCTGroupHiddenListRowPrefix stringByAppendingString:chatId]];
}

- (BOOL)hiddenFromChatId:(nullable NSString *)chatId ourRole:(NSInteger)ourRole
{
    NSString *upper = [OCTGroupHiddenLists chatIdOf:chatId];
    return upper && [OCTGroupHiddenList hiddenFromCommunity:[OCTGroupHiddenLists isCommunity:upper]
                                                    ourRole:ourRole
                                                       held:[self heldForChatId:upper]];
}

#pragma mark - The packets (rules 8 to 12)

- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTGroupHiddenListsPlatform> platform = self.platform;
    NSString *chatId = [OCTGroupHiddenLists chatIdOf:[platform hiddenListChatIdOfGroupNumber:groupNumber]];
    if (! platform || ! chatId || ! [OCTGroupHiddenList isHiddenListPacket:data]) {
        return;
    }
    // The role as toxcore gives it at the packet's moment (rule 8).
    const NSInteger role = [platform hiddenListRoleOfPeer:peerId group:groupNumber];
    OCTGroupHiddenListState *held = [self heldForChatId:chatId];
    OCTGroupHiddenListStateOutcome *out = [OCTGroupHiddenList takeStateWithHeld:held
                                                                         packet:data
                                                                     senderRole:role
                                                                      community:[OCTGroupHiddenLists isCommunity:chatId]
                                                                            now:[self nowS]];
    if (! out.taken) {
        if ([out.outcome isEqualToString:@"dropped"]) {
            OCTLogInfo(@"hidden list: group %u, a state dropped: %@", groupNumber, out.reason);
        }
        return;
    }
    if (! [self hold:out.held chatId:chatId]) {
        OCTLogWarn(@"hidden list: group %u, a newer state not written", groupNumber);
        return;
    }
    OCTLogInfo(@"hidden list: group %u, newer state: %@%@", groupNumber, out.held.hidden ? @"hidden" : @"shown",
               out.line ? @", a line" : @"");
    if (out.line) {
        [platform hiddenListLineInGroup:groupNumber peerId:peerId hidden:out.held.hidden];
    }
    [platform hiddenListChangedOfChatId:chatId];
}

#pragma mark - A peer that joins (rule 14)

- (void)peerJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTGroupHiddenListsPlatform> platform = self.platform;
    NSString *chatId = [OCTGroupHiddenLists chatIdOf:[platform hiddenListChatIdOfGroupNumber:groupNumber]];
    if (! platform || ! chatId || [OCTGroupHiddenLists isCommunity:chatId]) {
        return;
    }
    OCTGroupHiddenListState *held = [self heldForChatId:chatId];
    if (! [OCTGroupHiddenList sendsAtJoinWithCommunity:NO ourRole:[platform hiddenListSelfRole:groupNumber] held:held]) {
        return;
    }
    // At once: before the newcomer has looked at the list.
    const BOOL sent = [platform hiddenListSendToPeer:peerId
                                               group:groupNumber
                                              packet:[OCTGroupHiddenList statePacketWithChange:NO state:held]];
    OCTLogInfo(@"hidden list: group %u, a peer joined: sent now %d", groupNumber, sent);
    NSString *peerKey = [OCTGroupPhoto keyOf:[platform hiddenListKeyOfPeer:peerId group:groupNumber]];
    if (peerKey.length == 0) {
        return;
    }
    // Again later: the first may have come before the newcomer's toxcore knew our role.
    const int64_t draw = [platform hiddenListRandom:(uint32_t)(kOCTGroupHiddenListJoinJitterSeconds * 1000) + 1];
    const int64_t delayMs = [OCTGroupHiddenList secondSendMsForDrawMs:draw];
    __weak typeof(self) weakSelf = self;
    [platform hiddenListAfter:delayMs / 1000.0 run:^{
        [weakSelf sendAgainToChatId:chatId peerKey:peerKey];
    }];
}

- (void)sendAgainToChatId:(NSString *)chatId peerKey:(NSString *)peerKey
{
    id<OCTGroupHiddenListsPlatform> platform = self.platform;
    const int64_t groupNumber = [platform hiddenListGroupNumberOfChatId:chatId];
    const int64_t peerId = groupNumber < 0 ? -1 : [platform hiddenListPeerOfKey:peerKey group:(uint32_t)groupNumber];
    if (! platform || peerId < 0) {
        return;
    }
    const uint32_t group = (uint32_t)groupNumber;
    OCTGroupHiddenListState *held = [self heldForChatId:chatId];
    if (! [OCTGroupHiddenList sendsAtJoinWithCommunity:[OCTGroupHiddenLists isCommunity:chatId]
                                               ourRole:[platform hiddenListSelfRole:group]
                                                  held:held]) {
        return;
    }
    const BOOL sent = [platform hiddenListSendToPeer:(uint32_t)peerId
                                               group:group
                                              packet:[OCTGroupHiddenList statePacketWithChange:NO state:held]];
    OCTLogInfo(@"hidden list: group %u, a peer joined: sent again %d", group, sent);
}

#pragma mark - A change made here (rules 2, 7, 13, 15 and 26)

- (OCTGroupHiddenListResult)allowedForChatId:(nullable NSString *)chatId
{
    NSString *upper = [OCTGroupHiddenLists chatIdOf:chatId];
    id<OCTGroupHiddenListsPlatform> platform = self.platform;
    if (! upper || ! platform || [OCTGroupHiddenLists isCommunity:upper]) {
        return OCTGroupHiddenListResultNotAllowed;
    }
    const int64_t groupNumber = [platform hiddenListGroupNumberOfChatId:upper];
    if (groupNumber < 0 || ! [OCTGroupPhoto isManagerRole:[platform hiddenListSelfRole:(uint32_t)groupNumber]]) {
        return OCTGroupHiddenListResultNotAllowed;
    }
    return [platform hiddenListConnected:(uint32_t)groupNumber] ? OCTGroupHiddenListResultDone
                                                                 : OCTGroupHiddenListResultNotConnected;
}

- (OCTGroupHiddenListResult)changeChatId:(nullable NSString *)chatId hidden:(BOOL)hidden
{
    const OCTGroupHiddenListResult allowed = [self allowedForChatId:chatId];
    if (allowed != OCTGroupHiddenListResultDone) {
        return allowed;
    }
    NSString *upper = [OCTGroupHiddenLists chatIdOf:chatId];
    id<OCTGroupHiddenListsPlatform> platform = self.platform;
    OCTGroupHiddenListState *held = [self heldForChatId:upper];
    if ((held != nil && held.hidden) == hidden) {
        // What the switch asks for is what is held already: nothing changes, nothing goes.
        return OCTGroupHiddenListResultDone;
    }
    OCTGroupHiddenListState *state = [[OCTGroupHiddenListState alloc] initWithSetAt:[OCTGroupHiddenList setAtForHeld:held now:[self nowS]]
                                                                             hidden:hidden];
    if (! [self hold:state chatId:upper]) {
        return OCTGroupHiddenListResultFailed;
    }
    const int64_t groupNumber = [platform hiddenListGroupNumberOfChatId:upper];
    OCTLogInfo(@"hidden list: group %lld, our change: %@", groupNumber, hidden ? @"hidden" : @"shown");
    if (groupNumber >= 0 && [OCTGroupHiddenList lineOfChange:YES before:held after:state]) {
        [platform hiddenListLineInGroup:(uint32_t)groupNumber peerId:-1 hidden:hidden];
    }
    [platform hiddenListChangedOfChatId:upper];
    [self sendWhenAllowed:state chatId:upper];
    return OCTGroupHiddenListResultDone;
}

/// Rule 15: one change a group in 30 s; a change made sooner goes when they end, the last one alone.
- (void)sendWhenAllowed:(OCTGroupHiddenListState *)state chatId:(NSString *)chatId
{
    OCTGroupHiddenListChangePace *pace = self.paces[chatId];
    if (! pace) {
        pace = [OCTGroupHiddenListChangePace new];
        self.paces[chatId] = pace;
    }
    const int64_t now = [self.platform hiddenListNowMs];
    if ([pace changeAtMs:now state:state]) {
        [self sendChange:state chatId:chatId];
        return;
    }
    if (self.paceWaits[chatId]) {
        return;
    }
    const int64_t span = (int64_t)(kOCTGroupHiddenListChangeSeconds * 1000);
    const int64_t waitMs = MAX((int64_t)0, MIN(span, [pace dueAtMs] - now));
    __weak typeof(self) weakSelf = self;
    __weak OCTGroupHiddenListChangePace *weakPace = pace;
    self.paceWaits[chatId] = [self.platform hiddenListAfter:waitMs / 1000.0 run:^{
        __strong typeof(weakSelf) strongSelf = weakSelf;
        OCTGroupHiddenListChangePace *waiting = weakPace;
        if (! strongSelf || ! waiting) {
            return;
        }
        [strongSelf.paceWaits removeObjectForKey:chatId];
        // The wait is the end of the 30 s, whatever the wall clock did meanwhile.
        OCTGroupHiddenListState *due = [waiting takeDueAtMs:MAX([strongSelf.platform hiddenListNowMs], [waiting dueAtMs])];
        if (due) {
            [strongSelf sendChange:due chatId:chatId];
        }
    }];
}

- (void)sendChange:(OCTGroupHiddenListState *)state chatId:(NSString *)chatId
{
    id<OCTGroupHiddenListsPlatform> platform = self.platform;
    const int64_t groupNumber = [platform hiddenListGroupNumberOfChatId:chatId];
    OCTGroupHiddenListState *held = [self heldForChatId:chatId];
    if (! platform || groupNumber < 0 || ! held || [OCTGroupHiddenList compareState:state withState:held] == NSOrderedAscending
        || ! [OCTGroupPhoto isManagerRole:[platform hiddenListSelfRole:(uint32_t)groupNumber]]) {
        // Gone, no longer ours to send, or a newer state of another founder or moderator came meanwhile.
        return;
    }
    const BOOL sent = [platform hiddenListSendToGroup:(uint32_t)groupNumber
                                               packet:[OCTGroupHiddenList statePacketWithChange:YES state:state]];
    OCTLogInfo(@"hidden list: group %lld, our change went: %d", groupNumber, sent);
}

#pragma mark - Gone (rule 28)

- (void)forgetChatId:(nullable NSString *)chatId
{
    NSString *upper = [OCTGroupHiddenLists chatIdOf:chatId];
    if (! upper) {
        return;
    }
    dispatch_block_t wait = self.paceWaits[upper];
    if (wait) {
        wait();
    }
    [self.paceWaits removeObjectForKey:upper];
    [self.paces removeObjectForKey:upper];
    [self.platform hiddenListRemoveValueForKey:[kOCTGroupHiddenListRowPrefix stringByAppendingString:upper]];
    [self.platform hiddenListChangedOfChatId:upper];
}

@end
