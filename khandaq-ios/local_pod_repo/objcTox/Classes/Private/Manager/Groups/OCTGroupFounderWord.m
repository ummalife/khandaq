// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupFounderWord.h"

#import "OCTGroupContactExchange.h"
#import "OCTGroupModeration.h"
#import "OCTGroupPhoto.h"
#import "OCTLogging.h"
#import "OCTNewMemberHistory.h"

const NSTimeInterval kOCTGroupFounderWordWaitSeconds = 10 * 60;
const NSUInteger kOCTGroupFounderWordNonceDraws = 16;

/// A key or a chat id as the word names it: upper case; nil for anything that is not 64 ASCII hex digits.
static NSString *_Nullable OCTGroupFounderWordIdOf(NSString *_Nullable value)
{
    return [OCTGroupPhoto isChatId:value] ? value.uppercaseString : nil;
}

/// A word that waits for toxcore to give the founder of its group.
@interface OCTGroupFounderWordWait : NSObject
@property (nonatomic, copy) NSString *contact;
@property (nonatomic, copy, nullable) dispatch_block_t expiry;
@end

@implementation OCTGroupFounderWordWait
@end

/// The question of member proof about the founder of a group, out for the word of one contact.
@interface OCTGroupFounderWordCheck : NSObject
@property (nonatomic, copy) NSString *contact;
@property (nonatomic, copy) NSString *chatId;
@property (nonatomic, copy) NSData *subject;
@property (nonatomic, copy, nullable) dispatch_block_t timeout;
@end

@implementation OCTGroupFounderWordCheck
@end

/// A change of role asked of the founder's contact, until its answer or the end of its wait.
@interface OCTGroupFounderWordAsked : NSObject
@property (nonatomic, copy) NSString *contact;
@property (nonatomic, copy) void (^answer)(OCTGroupFounderWordOutcome outcome);
@property (nonatomic, copy, nullable) dispatch_block_t timeout;
@end

@implementation OCTGroupFounderWordAsked
@end

static void OCTGroupFounderWordCancel(dispatch_block_t _Nullable cancel)
{
    if (cancel) {
        cancel();
    }
}

@interface OCTGroupFounderWord ()

/// By group: the contact whose word stands.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSString *> *standing;
/// By group: the one word that waits for its founder.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupFounderWordWait *> *waiting;
/// By contact and group: the question out.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTGroupFounderWordCheck *> *checks;
/// By nonce: the changes of role asked.
@property (nonatomic, strong) NSMutableDictionary<NSNumber *, OCTGroupFounderWordAsked *> *asks;

@end

@implementation OCTGroupFounderWord

- (instancetype)initWithPlatform:(id<OCTGroupFounderWordPlatform>)platform
{
    self = [super init];
    if (self) {
        _platform = platform;
        _standing = [NSMutableDictionary dictionary];
        _waiting = [NSMutableDictionary dictionary];
        _checks = [NSMutableDictionary dictionary];
        _asks = [NSMutableDictionary dictionary];
    }
    return self;
}

#pragma mark - What the rest of the app calls

- (BOOL)packet:(nullable NSData *)data friendNumber:(OCTToxFriendNumber)friendNumber
{
    if (! [OCTGroupModeration isFounderPacket:data]) {
        return NO;
    }
    OCTGroupModerationProofRead *read = [OCTGroupModeration readProof:data];
    if (read.dropped) {
        OCTLogInfo(@"a founder's packet dropped: %@", read.reason);
        return YES;
    }
    NSString *contact = OCTGroupFounderWordIdOf([self.platform founderWordKeyOfFriend:friendNumber]);
    if (! contact) {
        OCTLogInfo(@"a founder's packet from no contact, dropped");
        return YES;
    }
    if (read.why == OCTGroupModerationWhyWord) {
        NSString *chatId = read.chatId ? OCTGroupFounderWordIdOf([OCTNewMemberHistory upperHexOfData:read.chatId]) : nil;
        if (! chatId) {
            return YES;
        }
        if (read.admin == 1) {
            [self givenByContact:contact chatId:chatId];
        }
        else {
            [self dropContact:contact chatId:chatId];
            OCTLogInfo(@"a founder's word taken back");
        }
    }
    else if (read.why == OCTGroupModerationWhyResult) {
        [self resultOfContact:contact nonce:read.nonce value:read.value];
    }
    // A why 07 asks nothing of an app (rule 52): it is the founder's to read.
    return YES;
}

- (void)answeredContact:(nullable NSString *)contactKey subject:(nullable NSData *)subject yes:(BOOL)yes
{
    NSString *contact = OCTGroupFounderWordIdOf(contactKey);
    if (! contact || ! subject) {
        return;
    }
    for (NSString *key in self.checks.allKeys) {
        OCTGroupFounderWordCheck *check = self.checks[key];
        if (! [check.contact isEqualToString:contact] || ! [check.subject isEqualToData:subject]) {
            continue;
        }
        [self.checks removeObjectForKey:key];
        OCTGroupFounderWordCancel(check.timeout);
        if (yes) {
            self.standing[check.chatId] = contact;
            OCTLogInfo(@"a founder's word stands");
        }
        else {
            [self unstandChatId:check.chatId contact:contact];
            OCTLogInfo(@"a founder's word was not confirmed: it goes");
        }
        return;
    }
}

- (void)contactWent:(nullable NSString *)contactKey
{
    NSString *contact = OCTGroupFounderWordIdOf(contactKey);
    if (! contact) {
        return;
    }
    for (NSString *chatId in self.waiting.allKeys) {
        OCTGroupFounderWordWait *wait = self.waiting[chatId];
        if ([wait.contact isEqualToString:contact]) {
            [self.waiting removeObjectForKey:chatId];
            OCTGroupFounderWordCancel(wait.expiry);
        }
    }
    for (NSString *key in self.checks.allKeys) {
        OCTGroupFounderWordCheck *check = self.checks[key];
        if ([check.contact isEqualToString:contact]) {
            [self.checks removeObjectForKey:key];
            OCTGroupFounderWordCancel(check.timeout);
        }
    }
    for (NSString *chatId in self.standing.allKeys) {
        if ([self.standing[chatId] isEqualToString:contact]) {
            [self.standing removeObjectForKey:chatId];
        }
    }
}

- (void)peerCameGroupNumber:(uint32_t)groupNumber
{
    id<OCTGroupFounderWordPlatform> platform = self.platform;
    for (NSString *chatId in self.waiting.allKeys) {
        OCTGroupFounderWordWait *wait = self.waiting[chatId];
        if (! wait) {
            continue;
        }
        const int64_t held = [platform founderWordGroupNumberOfChatId:chatId];
        if (held < 0 || [platform founderWordFriendOfKey:wait.contact] < 0) {
            [self dropWaitingChatId:chatId];
            OCTLogInfo(@"a founder's word that waited: its group or its contact went, dropped");
            continue;
        }
        if (held != (int64_t)groupNumber) {
            continue;
        }
        NSString *founder = OCTGroupFounderWordIdOf([platform founderWordFounderKeyOfGroup:groupNumber]);
        if (! founder) {
            continue;
        }
        [self dropWaitingChatId:chatId];
        [self checkContact:wait.contact chatId:chatId founder:founder];
    }
}

- (void)groupGoneChatId:(nullable NSString *)chatIdHex
{
    NSString *chatId = OCTGroupFounderWordIdOf(chatIdHex);
    if (! chatId) {
        return;
    }
    [self dropWaitingChatId:chatId];
    for (NSString *key in self.checks.allKeys) {
        OCTGroupFounderWordCheck *check = self.checks[key];
        if ([check.chatId isEqualToString:chatId]) {
            [self.checks removeObjectForKey:key];
            OCTGroupFounderWordCancel(check.timeout);
        }
    }
    [self.standing removeObjectForKey:chatId];
}

- (BOOL)standsForChatId:(nullable NSString *)chatIdHex
{
    NSString *chatId = OCTGroupFounderWordIdOf(chatIdHex);
    return chatId && self.standing[chatId] != nil;
}

- (void)askChatId:(nullable NSString *)chatIdHex
           member:(nullable NSString *)memberKey
             role:(NSInteger)role
           answer:(void (^)(OCTGroupFounderWordOutcome outcome))answer
{
    id<OCTGroupFounderWordPlatform> platform = self.platform;
    NSString *chatId = OCTGroupFounderWordIdOf(chatIdHex);
    NSString *contact = chatId ? self.standing[chatId] : nil;
    NSString *member = OCTGroupFounderWordIdOf(memberKey);
    NSData *chatIdBytes = chatId ? [OCTNewMemberHistory dataOfHex:chatId] : nil;
    NSData *memberBytes = member ? [OCTNewMemberHistory dataOfHex:member] : nil;
    const int64_t friendNumber = contact ? [platform founderWordFriendOfKey:contact] : -1;
    const int64_t nonce = chatIdBytes && memberBytes && friendNumber >= 0 ? [self freeNonce] : -1;
    NSData *packet = nonce >= 0 ? [OCTGroupModeration roleAskPacketWithChatId:chatIdBytes
                                                                       member:memberBytes
                                                                         role:(uint8_t)role
                                                                        nonce:(uint32_t)nonce]
                                : nil;
    if (! packet || ! [platform founderWordSend:packet toFriend:(OCTToxFriendNumber)friendNumber]) {
        OCTLogInfo(@"a change of role asked of the founder did not go");
        [self tell:answer outcome:OCTGroupFounderWordOutcomeFailed];
        return;
    }
    OCTGroupFounderWordAsked *asked = [OCTGroupFounderWordAsked new];
    asked.contact = contact;
    asked.answer = answer;
    NSNumber *key = @((uint32_t)nonce);
    __weak typeof(self) weakSelf = self;
    __weak OCTGroupFounderWordAsked *weakAsked = asked;
    asked.timeout = [platform founderWordAfter:kOCTGroupModerationRoleAnswerSeconds run:^{
        [weakSelf askOfNonce:key ended:weakAsked];
    }];
    self.asks[key] = asked;
}

#pragma mark - The word

/// "You are my admin": asked about at once, or waits for toxcore to give the founder.
- (void)givenByContact:(NSString *)contact chatId:(NSString *)chatId
{
    id<OCTGroupFounderWordPlatform> platform = self.platform;
    const int64_t groupNumber = [platform founderWordGroupNumberOfChatId:chatId];
    if (groupNumber < 0) {
        OCTLogInfo(@"a founder's word about a group not held, dropped");
        return;
    }
    // One word for a group waits: a newer one takes its place.
    [self dropWaitingChatId:chatId];
    NSString *founder = OCTGroupFounderWordIdOf([platform founderWordFounderKeyOfGroup:(uint32_t)groupNumber]);
    if (! founder) {
        OCTGroupFounderWordWait *wait = [OCTGroupFounderWordWait new];
        wait.contact = contact;
        __weak typeof(self) weakSelf = self;
        __weak OCTGroupFounderWordWait *weakWait = wait;
        wait.expiry = [platform founderWordAfter:kOCTGroupFounderWordWaitSeconds run:^{
            [weakSelf waitOfChatId:chatId ended:weakWait];
        }];
        self.waiting[chatId] = wait;
        return;
    }
    [self checkContact:contact chatId:chatId founder:founder];
}

/// The question of member proof about the founder, to the contact of the word.
- (void)checkContact:(NSString *)contact chatId:(NSString *)chatId founder:(NSString *)founder
{
    id<OCTGroupFounderWordPlatform> platform = self.platform;
    NSString *key = [NSString stringWithFormat:@"%@:%@", contact, chatId];
    OCTGroupFounderWordCheck *old = self.checks[key];
    if (old) {
        [self.checks removeObjectForKey:key];
        OCTGroupFounderWordCancel(old.timeout);
    }
    NSData *subject = [OCTGroupMemberProof subjectWithChatIdHex:chatId memberPublicKeyHex:founder];
    NSData *question = subject ? [OCTGroupMemberProof packetWithWhy:OCTGroupMemberProofWhyQuestion subject:subject] : nil;
    const int64_t friendNumber = [platform founderWordFriendOfKey:contact];
    if (! question || friendNumber < 0 || ! [platform founderWordSend:question toFriend:(OCTToxFriendNumber)friendNumber]) {
        // No question, no answer: as a no.
        [self unstandChatId:chatId contact:contact];
        OCTLogInfo(@"the question about a founder did not go");
        return;
    }
    OCTGroupFounderWordCheck *check = [OCTGroupFounderWordCheck new];
    check.contact = contact;
    check.chatId = chatId;
    check.subject = subject;
    __weak typeof(self) weakSelf = self;
    __weak OCTGroupFounderWordCheck *weakCheck = check;
    check.timeout = [platform founderWordAfter:kOCTGroupModerationWordCheckSeconds run:^{
        [weakSelf checkOfKey:key ended:weakCheck];
    }];
    self.checks[key] = check;
}

#pragma mark - The ends of the waits

// The timers hold the word weakly and reach it only through these: a word let go of, with its session, is told
// nothing more, and an item taken away or replaced since is passed over.

/// The 10 minutes of a word that waits for its founder.
- (void)waitOfChatId:(NSString *)chatId ended:(nullable OCTGroupFounderWordWait *)wait
{
    if (wait && self.waiting[chatId] == wait) {
        [self.waiting removeObjectForKey:chatId];
        OCTLogInfo(@"a founder's word waited 10 minutes, dropped");
    }
}

/// The 10 s of the question about a founder.
- (void)checkOfKey:(NSString *)key ended:(nullable OCTGroupFounderWordCheck *)check
{
    if (check && self.checks[key] == check) {
        [self.checks removeObjectForKey:key];
        [self unstandChatId:check.chatId contact:check.contact];
        OCTLogInfo(@"no answer about a founder in 10 s: the word goes");
    }
}

/// The 10 s of a change of role asked of the founder.
- (void)askOfNonce:(NSNumber *)key ended:(nullable OCTGroupFounderWordAsked *)asked
{
    if (asked && self.asks[key] == asked) {
        [self.asks removeObjectForKey:key];
        OCTLogInfo(@"the founder did not answer a change of role");
        [self tell:asked.answer outcome:OCTGroupFounderWordOutcomeNoAnswer];
    }
}

#pragma mark - The word's items

/// The contact's word for the group goes: the one that waits, the question out and the one that stands.
- (void)dropContact:(NSString *)contact chatId:(NSString *)chatId
{
    if ([self.waiting[chatId].contact isEqualToString:contact]) {
        [self dropWaitingChatId:chatId];
    }
    NSString *key = [NSString stringWithFormat:@"%@:%@", contact, chatId];
    OCTGroupFounderWordCheck *check = self.checks[key];
    if (check) {
        [self.checks removeObjectForKey:key];
        OCTGroupFounderWordCancel(check.timeout);
    }
    [self unstandChatId:chatId contact:contact];
}

- (void)dropWaitingChatId:(NSString *)chatId
{
    OCTGroupFounderWordWait *wait = self.waiting[chatId];
    if (wait) {
        [self.waiting removeObjectForKey:chatId];
        OCTGroupFounderWordCancel(wait.expiry);
    }
}

/// The word of that contact for the group stands no more; another contact's stays.
- (void)unstandChatId:(NSString *)chatId contact:(NSString *)contact
{
    if ([self.standing[chatId] isEqualToString:contact]) {
        [self.standing removeObjectForKey:chatId];
    }
}

#pragma mark - A change of role asked

/// A nonce of 32 bits that no change of role asked waits with; -1 when none was found.
- (int64_t)freeNonce
{
    for (NSUInteger i = 0; i < kOCTGroupFounderWordNonceDraws; i++) {
        const uint32_t nonce = [self.platform founderWordNonce];
        if (! self.asks[@(nonce)]) {
            return nonce;
        }
    }
    return -1;
}

- (void)resultOfContact:(NSString *)contact nonce:(uint32_t)nonce value:(NSInteger)value
{
    NSNumber *key = @(nonce);
    OCTGroupFounderWordAsked *asked = self.asks[key];
    if (! asked || ! [asked.contact isEqualToString:contact]) {
        OCTLogInfo(@"an answer of the founder that nothing waits for, dropped");
        return;
    }
    [self.asks removeObjectForKey:key];
    OCTGroupFounderWordCancel(asked.timeout);
    [self tell:asked.answer
       outcome:value == OCTGroupModerationResultDone ? OCTGroupFounderWordOutcomeDone
               : value == OCTGroupModerationResultNotInGroup ? OCTGroupFounderWordOutcomeNotHere
               : OCTGroupFounderWordOutcomeFailed];
}

- (void)tell:(void (^)(OCTGroupFounderWordOutcome outcome))answer outcome:(OCTGroupFounderWordOutcome)outcome
{
    [self.platform founderWordOnMain:^{
        answer(outcome);
    }];
}

@end
