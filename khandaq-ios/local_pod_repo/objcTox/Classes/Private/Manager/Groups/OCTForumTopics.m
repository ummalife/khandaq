// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTForumTopics.h"
#import "OCTChat.h"
#import "OCTForumTopicListRules.h"
#import "OCTForumTopicPlaces.h"
#import "OCTForumTopicRules.h"
#import "OCTGroupPhoto.h"
#import "OCTLogging.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTNewMemberHistory.h"

/// The 32 bytes of a key in the group, 64 hex digits of either case; nil for any other text.
static NSData *OCTFTKeyBytes(NSString *key)
{
    if (! [OCTGroupPhoto isChatId:key]) {
        return nil;
    }
    NSMutableData *out = [NSMutableData dataWithLength:kOCTForumTopicKeyBytes];
    uint8_t *bytes = out.mutableBytes;
    for (NSUInteger i = 0; i < kOCTForumTopicKeyBytes; i++) {
        unsigned value = 0;
        for (NSUInteger k = 0; k < 2; k++) {
            const unichar c = [key characterAtIndex:2 * i + k];
            value = (value << 4) | (unsigned)(c <= '9' ? c - '0' : (c | 0x20) - 'a' + 10);
        }
        bytes[i] = (uint8_t)value;
    }
    return out;
}

/// A key in the group as toxcore gives it, 64 hex digits, in upper case; nil for any other text.
static NSString *OCTFTKey(NSString *key)
{
    return [OCTGroupPhoto isChatId:key] ? key.uppercaseString : nil;
}

/// The chat id of the group of `chat` in upper case; nil for a chat that is no group's and an id that is no chat id.
static NSString *OCTFTChatIdOfChat(OCTChat *chat)
{
    NSString *chatId = (chat == nil || chat.isInvalidated || ! chat.isGroup) ? nil : chat.groupChatIdHex;
    return [OCTGroupPhoto isChatId:chatId] ? chatId.uppercaseString : nil;
}

/// The topics of the packets of a group not written yet (rule 26), in the order they came, and what cancels the wait
/// that writes them a second after the first.
@interface OCTForumTopicsPending : NSObject

@property (nonatomic, strong) NSMutableArray<NSString *> *topicIds;
@property (nonatomic, strong) NSMutableArray<OCTForumTopicHeld *> *topics;
@property (nonatomic, copy, nullable) dispatch_block_t waitCancel;

@end

@implementation OCTForumTopicsPending

- (instancetype)init
{
    self = [super init];
    if (self) {
        _topicIds = [NSMutableArray array];
        _topics = [NSMutableArray array];
    }
    return self;
}

@end

@interface OCTForumTopics ()

/// The asks of the join of our own to each group (rule 30), from the first state a manager sent after it.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTForumTopicAsking *> *asking;
/// What cancels the wait of the ask of each group that waits for its answer (rule 30).
@property (nonatomic, strong) NSMutableDictionary<NSString *, dispatch_block_t> *askWaits;
/// The pace of the answers of each group (rule 31).
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTForumTopicAnswerPace *> *paces;
/// The topics of the packets of each group not written yet (rule 26).
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTForumTopicsPending *> *pending;

@end

@implementation OCTForumTopics

- (instancetype)initWithPlatform:(id<OCTForumTopicsPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
        _asking = [NSMutableDictionary dictionary];
        _askWaits = [NSMutableDictionary dictionary];
        _paces = [NSMutableDictionary dictionary];
        _pending = [NSMutableDictionary dictionary];
    }
    return self;
}

- (BOOL)takeEventOfRow:(nullable OCTMessageAbstract *)row inChat:(nullable OCTChat *)chat own:(BOOL)own
{
    // What a text that is no event pays: this look at its start.
    NSString *text = (row == nil || row.isInvalidated) ? nil : row.messageText.text;
    if (! [text hasPrefix:kOCTForumTopicEventPrefix] || row.forumTopicTaken) {
        return NO;
    }
    id<OCTForumTopicsPlatform> platform = self.platform;
    NSString *chatId = (chat == nil || chat.isInvalidated || ! chat.isGroup) ? nil : chat.groupChatIdHex.uppercaseString;
    if (platform == nil || ! [OCTGroupPhoto isChatId:chatId]) {
        return NO;
    }
    OCTForumTopicEventRead *read = [OCTForumTopicRules readEvent:text];
    if (read.event == nil) {
        OCTLogInfo(@"forum topics: no event (%@)", read.reason);
        return NO;
    }

    // The author and its role as toxcore gives them at this moment: ours, or the key the member's row kept.
    const int64_t groupNumber = [platform forumTopicGroupNumberOfChatId:chatId];
    NSString *key = own ? (groupNumber >= 0 ? [platform forumTopicSelfKey:(uint32_t)groupNumber] : nil)
                        : [platform forumTopicAuthorKeyOfRow:row];
    NSInteger role = -1;
    if (groupNumber >= 0 && groupNumber <= UINT32_MAX) {
        if (own) {
            role = [platform forumTopicSelfRole:(uint32_t)groupNumber];
        }
        else if (key.length > 0) {
            role = [platform forumTopicRoleOfKey:key group:(uint32_t)groupNumber];
        }
    }
    const BOOL history = ! own && row.groupHistorySync;
    const BOOL named = history ? [platform forumTopicRowNamesItsAuthor:row inChat:chat] : YES;
    const int64_t nowMs = [platform forumTopicNowMs];
    const uint64_t nowSeconds = nowMs > 0 ? (uint64_t)(nowMs / 1000) : 0;
    OCTForumTopicTaking *taking = [OCTForumTopicListRules takeEvent:read
                                                     privateMessage:row.groupPrivateMessage
                                                               edit:NO
                                                            history:history
                                                        authorNamed:named
                                                               role:role
                                                                now:nowSeconds];
    if (! taking.taken) {
        OCTLogInfo(@"forum topics: event %@ dropped (%@)", read.event.op, taking.reason);
        return NO;
    }
    NSData *author = OCTFTKeyBytes(key);
    if (author == nil) {
        OCTLogInfo(@"forum topics: event %@ of an author with no key", read.event.op);
        return NO;
    }

    OCTForumTopicHeld *topic = [OCTForumTopicListRules topicOfEvent:read.event author:author];
    // The topics of packets that came before it go first.
    [self writePendingOfChatId:chatId];
    OCTForumTopicOffer *offer = [platform forumTopicOffer:topic topicId:read.event.topic chatId:chatId markingRow:row];
    if (offer == nil) {
        OCTLogWarn(@"forum topics: event %@ not written", read.event.op);
        return NO;
    }
    OCTLogInfo(@"forum topics: event %@ %@%@", read.event.op, offer.outcome, offer.gone != nil ? @", one went" : @"");
    return ! [offer.outcome isEqualToString:kOCTForumTopicOutcomeLimit];
}

#pragma mark - The packet 02 71 and how the list travels

+ (BOOL)isPacket:(nullable NSData *)data
{
    return [OCTForumTopicListRules isPacket:data];
}

- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTForumTopicsPlatform> platform = self.platform;
    if (platform == nil || ! [OCTForumTopicListRules isPacket:data]) {
        return;
    }
    NSString *chatId = [platform forumTopicChatIdOfGroupNumber:groupNumber];
    if (! [OCTGroupPhoto isChatId:chatId]) {
        return;
    }
    chatId = chatId.uppercaseString;
    // The sender's role and key as toxcore gives them at the packet's moment (rule 26).
    const NSInteger role = [platform forumTopicRoleOfPeer:peerId group:groupNumber];
    NSString *peerKey = OCTFTKey([platform forumTopicKeyOfPeer:peerId group:groupNumber]);
    OCTForumTopicPacketRead *read = [OCTForumTopicListRules readPacket:data];
    if (read.reason == nil && read.kind == kOCTForumTopicKindAsk) {
        [self answer:read chatId:chatId groupNumber:groupNumber peerId:peerId peerKey:peerKey];
        return;
    }
    OCTForumTopicTaking *taking = [OCTForumTopicListRules takePacket:read role:role now:[self nowSeconds]];
    if (! taking.taken || peerKey == nil) {
        OCTLogInfo(@"forum topics: group %u, a packet dropped (%@)", groupNumber,
                   taking.taken ? @"no key" : taking.reason);
        return;
    }
    if (read.kind == kOCTForumTopicKindState) {
        [self takeState:read chatId:chatId peerKey:peerKey role:role];
        return;
    }
    [self keepTopic:read chatId:chatId];
    OCTForumTopicAsking *asking = self.asking[chatId];
    if (read.last && asking.asked != nil && [peerKey isEqualToString:asking.asked]) {
        [self settleChatId:chatId];
    }
}

/// Rule 30: a manager's state, compared with what this device holds, and asked about when it differs. A state is no
/// topic: it labels nothing.
- (void)takeState:(OCTForumTopicPacketRead *)read
           chatId:(NSString *)chatId
          peerKey:(NSString *)peerKey
             role:(NSInteger)role
{
    NSDictionary<NSString *, OCTForumTopicHeld *> *held = [self heldOfChatId:chatId];
    OCTForumTopicAsking *asking = self.asking[chatId];
    if (asking == nil) {
        asking = [OCTForumTopicAsking new];
        self.asking[chatId] = asking;
    }
    NSString *who = [asking stateFrom:peerKey
                                 role:role
                               theirs:[OCTForumTopicListRules stateKeyOfCount:read.count digest:read.digest]
                                 ours:[OCTForumTopics stateOfHeld:held]];
    if (who != nil) {
        [self askChatId:chatId manager:who held:held];
    }
}

/// Rule 30: an ask to a manager whose state differs, with what this device holds, which waits 10 s at most for the
/// topic with bit 0; one that toxcore does not take is given up at once.
- (void)askChatId:(NSString *)chatId
          manager:(NSString *)managerKey
             held:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    id<OCTForumTopicsPlatform> platform = self.platform;
    [self cancelAskWaitOfChatId:chatId];
    const int64_t groupNumber = platform == nil ? -1 : [platform forumTopicGroupNumberOfChatId:chatId];
    const int64_t peerId = (groupNumber < 0 || groupNumber > UINT32_MAX)
                               ? -1
                               : [platform forumTopicPeerOfKey:managerKey group:(uint32_t)groupNumber];
    NSData *ask = [OCTForumTopicListRules statePacketOfKind:kOCTForumTopicKindAsk
                                                      count:held.count
                                                     digest:[OCTForumTopicListRules digest:held]];
    const BOOL sent = peerId >= 0 && peerId <= UINT32_MAX
                      && [platform forumTopicSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:ask];
    OCTLogInfo(@"forum topics: group %lld, an ask sent %d", groupNumber, sent);
    if (! sent) {
        [self settleChatId:chatId];
        return;
    }
    __weak typeof(self) weakSelf = self;
    self.askWaits[chatId] = [platform forumTopicAfter:(NSTimeInterval)kOCTForumTopicAskWaitSeconds run:^{
        [weakSelf settleChatId:chatId];
    }];
}

/// The ask waiting ended, answered or not: the next state that differs from what this device holds now is asked about.
- (void)settleChatId:(NSString *)chatId
{
    [self cancelAskWaitOfChatId:chatId];
    OCTForumTopicAsking *asking = self.asking[chatId];
    if (asking == nil) {
        return;
    }
    NSDictionary<NSString *, OCTForumTopicHeld *> *held = [self heldOfChatId:chatId];
    NSString *who = [asking settled:[OCTForumTopics stateOfHeld:held]];
    if (who != nil) {
        [self askChatId:chatId manager:who held:held];
    }
}

- (void)cancelAskWaitOfChatId:(NSString *)chatId
{
    dispatch_block_t cancel = self.askWaits[chatId];
    [self.askWaits removeObjectForKey:chatId];
    if (cancel != nil) {
        cancel();
    }
}

/// Rule 31: every topic held, to a peer that asked, unless the pace or what it holds says no.
- (void)answer:(OCTForumTopicPacketRead *)read
        chatId:(NSString *)chatId
   groupNumber:(uint32_t)groupNumber
        peerId:(uint32_t)peerId
       peerKey:(nullable NSString *)peerKey
{
    id<OCTForumTopicsPlatform> platform = self.platform;
    NSDictionary<NSString *, OCTForumTopicHeld *> *held = [self heldOfChatId:chatId];
    const BOOL same = read.count == held.count && [read.digest isEqualToData:[OCTForumTopicListRules digest:held]];
    if (peerKey == nil
        || ! [OCTForumTopicListRules answersAskWithOurRole:[platform forumTopicSelfRole:groupNumber]
                                                      held:held.count
                                                 community:[OCTNewMemberHistory isCommunityChatId:chatId]
                                                      same:same
                                                      pace:[self paceOfChatId:chatId]
                                                      peer:peerKey
                                                       now:[self elapsedSeconds]]) {
        OCTLogInfo(@"forum topics: group %u, an ask not answered", groupNumber);
        return;
    }
    const BOOL sent = [self send:[OCTForumTopicListRules answer:held] toPeer:peerId group:groupNumber];
    OCTLogInfo(@"forum topics: group %u, an ask answered: sent %d", groupNumber, sent);
}

/// Rule 26: a topic taken from a packet waits to be written with the others of its group: at the topic with bit 0, at
/// the hundredth, a second after the first, or before anything here reads what the profile holds for the group.
- (void)keepTopic:(OCTForumTopicPacketRead *)read chatId:(NSString *)chatId
{
    OCTForumTopicsPending *pending = self.pending[chatId];
    if (pending == nil) {
        pending = [OCTForumTopicsPending new];
        self.pending[chatId] = pending;
    }
    [pending.topicIds addObject:read.topicId];
    [pending.topics addObject:read.topic];
    if (read.last || pending.topicIds.count >= kOCTForumTopicLimitTopics) {
        [self writePendingOfChatId:chatId];
        return;
    }
    if (pending.waitCancel == nil) {
        __weak typeof(self) weakSelf = self;
        pending.waitCancel = [self.platform forumTopicAfter:1.0 run:^{
            [weakSelf writePendingOfChatId:chatId];
        }];
    }
}

/// The topics of the packets of the group not written yet, offered in their order in one write.
- (void)writePendingOfChatId:(NSString *)chatId
{
    OCTForumTopicsPending *pending = self.pending[chatId];
    if (pending == nil) {
        return;
    }
    [self.pending removeObjectForKey:chatId];
    if (pending.waitCancel != nil) {
        pending.waitCancel();
        pending.waitCancel = nil;
    }
    NSArray<OCTForumTopicOffer *> *offers = [self.platform forumTopicOfferTopics:[pending.topics copy]
                                                                        topicIds:[pending.topicIds copy]
                                                                          chatId:chatId];
    if (offers == nil) {
        OCTLogWarn(@"forum topics: %lu topics of packets not written", (unsigned long)pending.topicIds.count);
        return;
    }
    NSUInteger taken = 0;
    for (OCTForumTopicOffer *offer in offers) {
        if ([offer.outcome isEqualToString:kOCTForumTopicOutcomeTaken]) {
            taken += 1;
        }
    }
    OCTLogInfo(@"forum topics: %lu topics of packets written, %lu taken", (unsigned long)offers.count,
               (unsigned long)taken);
}

/// What the profile holds for the group, the topics of its packets written first.
- (NSDictionary<NSString *, OCTForumTopicHeld *> *)heldOfChatId:(NSString *)chatId
{
    [self writePendingOfChatId:chatId];
    return [self.platform forumTopicHeldOfChatId:chatId] ?: @{};
}

+ (NSString *)stateOfHeld:(NSDictionary<NSString *, OCTForumTopicHeld *> *)held
{
    return [OCTForumTopicListRules stateKeyOfCount:held.count digest:[OCTForumTopicListRules digest:held]];
}

- (OCTForumTopicAnswerPace *)paceOfChatId:(NSString *)chatId
{
    OCTForumTopicAnswerPace *pace = self.paces[chatId];
    if (pace == nil) {
        pace = [OCTForumTopicAnswerPace new];
        self.paces[chatId] = pace;
    }
    return pace;
}

/// Every packet in order, whatever toxcore takes of them; whether it took them all.
- (BOOL)send:(NSArray<NSData *> *)packets toPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    BOOL all = YES;
    for (NSData *packet in packets) {
        all = [self.platform forumTopicSendToPeer:peerId group:groupNumber packet:packet] && all;
    }
    return all;
}

- (uint64_t)nowSeconds
{
    const int64_t ms = [self.platform forumTopicNowMs];
    return ms > 0 ? (uint64_t)(ms / 1000) : 0;
}

- (uint64_t)elapsedSeconds
{
    const int64_t ms = [self.platform forumTopicElapsedMs];
    return ms > 0 ? (uint64_t)(ms / 1000) : 0;
}

#pragma mark - A peer that joins (rule 29) and a join of our own (rule 30)

- (void)peerJoinedChat:(nullable OCTChat *)chat
           groupNumber:(uint32_t)groupNumber
                peerId:(uint32_t)peerId
            madeMember:(BOOL)madeMember
{
    // Task 48: a group without topics here pays nothing for it, no call of toxcore and nothing to wait for.
    if (chat == nil || chat.isInvalidated || ! [OCTForumTopicPlaces knowsTopicsOfChat:chat.uniqueIdentifier]) {
        return;
    }
    id<OCTForumTopicsPlatform> platform = self.platform;
    NSString *chatId = OCTFTChatIdOfChat(chat);
    // Only a manager sends (rule 29), and it is one still when its turn comes (-atJoinOfChatId:peerKey:).
    if (platform == nil || chatId == nil || ! [OCTGroupPhoto isManagerRole:[platform forumTopicSelfRole:groupNumber]]) {
        return;
    }
    // Task 51: one made member other than ourselves, should toxcore give our role late.
    if (madeMember && (int64_t)peerId == [platform forumTopicSelfPeerId:groupNumber]) {
        return;
    }
    NSString *peerKey = OCTFTKey([platform forumTopicKeyOfPeer:peerId group:groupNumber]);
    if (peerKey == nil) {
        return;
    }
    // The wait lets the peer's toxcore learn our role first.
    const uint32_t jitterMs = [platform forumTopicRandom:(uint32_t)(kOCTForumTopicJoinJitterSeconds * 1000) + 1];
    const int64_t delayMs = [OCTForumTopicListRules joinDelayMsForJitterMs:jitterMs];
    __weak typeof(self) weakSelf = self;
    [platform forumTopicAfter:delayMs / 1000.0 run:^{
        [weakSelf atJoinOfChatId:chatId peerKey:peerKey];
    }];
}

/// Rule 29: what goes to the peer that joined, if it is still there and we still manage the group.
- (void)atJoinOfChatId:(NSString *)chatId peerKey:(NSString *)peerKey
{
    id<OCTForumTopicsPlatform> platform = self.platform;
    const int64_t groupNumber = platform == nil ? -1 : [platform forumTopicGroupNumberOfChatId:chatId];
    const int64_t peerId = (groupNumber < 0 || groupNumber > UINT32_MAX)
                               ? -1
                               : [platform forumTopicPeerOfKey:peerKey group:(uint32_t)groupNumber];
    if (peerId < 0 || peerId > UINT32_MAX) {
        return;
    }
    const uint32_t group = (uint32_t)groupNumber;
    const uint32_t peer = (uint32_t)peerId;
    NSDictionary<NSString *, OCTForumTopicHeld *> *held = [self heldOfChatId:chatId];
    NSString *what = [OCTForumTopicListRules atJoinWithOurRole:[platform forumTopicSelfRole:group]
                                                          held:held.count
                                                      peerRole:[platform forumTopicRoleOfPeer:peer group:group]
                                                     community:[OCTNewMemberHistory isCommunityChatId:chatId]];
    if ([what isEqualToString:kOCTForumTopicJoinState]) {
        NSData *state = [OCTForumTopicListRules statePacketOfKind:kOCTForumTopicKindState
                                                            count:held.count
                                                           digest:[OCTForumTopicListRules digest:held]];
        const BOOL sent = [platform forumTopicSendToPeer:peer group:group packet:state];
        OCTLogInfo(@"forum topics: group %u, a peer joined: the state sent %d", group, sent);
    }
    else if ([what isEqualToString:kOCTForumTopicJoinList]) {
        // An observer cannot ask: it gets what an answer carries, within the pace of the answers.
        const BOOL paced = [[self paceOfChatId:chatId] answersPeer:peerKey now:[self elapsedSeconds]];
        const BOOL sent = paced && [self send:[OCTForumTopicListRules answer:held] toPeer:peer group:group];
        OCTLogInfo(@"forum topics: group %u, an observer joined: every topic sent %d", group, sent);
    }
}

- (void)selfJoinedChat:(nullable OCTChat *)chat
{
    NSString *chatId = OCTFTChatIdOfChat(chat);
    // The asks begin at the first state a manager sends: with none since our last join, none are to start again.
    if (chatId == nil || self.asking[chatId] == nil) {
        return;
    }
    [self cancelAskWaitOfChatId:chatId];
    [self.asking removeObjectForKey:chatId];
}

#pragma mark - The title held (rule 37) and a group left (rule 21)

- (nullable NSString *)titleHeldOfTopic:(nullable NSString *)topicId chatId:(nullable NSString *)chatId
{
    if (self.platform == nil || ! [OCTForumTopicRules isTopicId:topicId] || ! [OCTGroupPhoto isChatId:chatId]) {
        return nil;
    }
    return [self heldOfChatId:chatId.uppercaseString][topicId].titleText;
}

- (void)forgetChatId:(nullable NSString *)chatId
{
    if (! [OCTGroupPhoto isChatId:chatId]) {
        return;
    }
    NSString *group = chatId.uppercaseString;
    [self cancelAskWaitOfChatId:group];
    [self.asking removeObjectForKey:group];
    [self.paces removeObjectForKey:group];
    OCTForumTopicsPending *pending = self.pending[group];
    [self.pending removeObjectForKey:group];
    if (pending.waitCancel != nil) {
        pending.waitCancel();
    }
}

@end
