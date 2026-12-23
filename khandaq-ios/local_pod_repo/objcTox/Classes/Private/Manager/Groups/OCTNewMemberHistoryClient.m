// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNewMemberHistoryClient.h"
#import "OCTLogging.h"

#import <CommonCrypto/CommonDigest.h>

/// A voice note under way (rule 32).
@interface OCTNewMemberHistoryVoiceAssembly : NSObject
@property (nonatomic, strong) OCTNewMemberHistoryVoice *head;
@property (nonatomic, strong) NSMutableData *bytes;
@property (nonatomic, assign) NSInteger next;
@end

@implementation OCTNewMemberHistoryVoiceAssembly
@end

/// One attempt of one group (rules 16 to 20).
@interface OCTNewMemberHistoryAttempt : NSObject
@property (nonatomic, copy) NSString *chatIdHex;
@property (nonatomic, strong) NSMutableSet<NSString *> *asked;
@property (nonatomic, strong, nullable) OCTNewMemberHistoryRequest *request;
/// The key asked and not answered yet.
@property (nonatomic, copy, nullable) NSString *asking;
@property (nonatomic, strong, nullable) OCTNewMemberHistorySession *session;
@property (nonatomic, assign) NSInteger servesDone;
@property (nonatomic, assign) NSInteger probesDone;
@property (nonatomic, assign) NSInteger answerRows;
@property (nonatomic, assign) uint64_t coverFrom;
/// The timer that counts is the one of this number: a later one replaces it, as a cancel.
@property (nonatomic, assign) NSUInteger timer;
@property (nonatomic, assign) BOOL scheduled;
@property (nonatomic, strong, nullable) OCTNewMemberHistoryVoiceAssembly *voice;
@end

@implementation OCTNewMemberHistoryAttempt
@end

@interface OCTNewMemberHistoryClient ()
@property (nonatomic, strong, readonly) OCTNewMemberHistoryStore *store;
/// By chat id, upper case. Touched on the main thread.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTNewMemberHistoryAttempt *> *attempts;
@end

@implementation OCTNewMemberHistoryClient

- (instancetype)initWithStore:(OCTNewMemberHistoryStore *)store
{
    self = [super init];
    if (self) {
        _store = store;
        _attempts = [NSMutableDictionary dictionary];
    }
    return self;
}

#pragma mark - What the submanager tells

- (void)joinedChatId:(NSString *)chatIdHex newMember:(BOOL)newMember
{
    if (chatIdHex.length == 0) {
        return;
    }
    [self.store joinedChatId:chatIdHex at:[self now] newMember:newMember];
    [self onMain:^{
        // A group made or held again here has no attempt; a new join starts one afresh (rule 8).
        [self drop:chatIdHex.uppercaseString];
    }];
}

- (void)leftChatId:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return;
    }
    [self.store forgetChatId:chatIdHex];
    [self onMain:^{
        [self drop:chatIdHex.uppercaseString];
    }];
}

- (void)peersChangedInGroupNumber:(uint32_t)groupNumber
{
    [self onMain:^{
        NSString *chatIdHex = [self chatIdOfGroupNumber:groupNumber];
        if (chatIdHex) {
            [self wake:chatIdHex];
        }
    }];
}

- (void)peerLeftGroupNumber:(uint32_t)groupNumber peerKey:(NSString *)peerKey
{
    if (peerKey.length == 0) {
        return;
    }
    NSString *key = peerKey.uppercaseString;
    [self onMain:^{
        NSString *chatIdHex = [self chatIdOfGroupNumber:groupNumber];
        OCTNewMemberHistoryAttempt *attempt = chatIdHex ? self.attempts[chatIdHex] : nil;
        if (! attempt) {
            return;
        }
        if (attempt.session && [key isEqualToString:attempt.session.serverKey]) {
            [self ended:attempt status:OCTNewMemberHistoryStatusCut];
        }
        else if (! attempt.session && [key isEqualToString:attempt.asking]) {
            [self askNext:attempt];
        }
    }];
}

- (void)handlePacket:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    if (data.length < 8) {
        return;
    }
    NSData *copy = [data copy];
    [self onMain:^{
        [self packet:copy groupNumber:groupNumber peerId:peerId];
    }];
}

- (OCTNewMemberHistorySession *)openSessionForChatId:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return nil;
    }
    @synchronized(self.attempts) {
        return self.attempts[chatIdHex.uppercaseString].session;
    }
}

#pragma mark - OCTNgcGroupHistSyncSessionWindow

- (OCTNewMemberHistoryAccept)sessionWindowAcceptInGroupNumber:(uint32_t)groupNumber
                                                       peerId:(uint32_t)peerId
                                                    timestamp:(uint64_t)timestamp
{
    OCTNewMemberHistorySession *session = [self openSessionForChatId:[self chatIdOfGroupNumber:groupNumber]];
    if (! session) {
        return OCTNewMemberHistoryAcceptToday;
    }
    NSString *peerKey = self.peerKeyBlock ? self.peerKeyBlock(groupNumber, peerId) : nil;
    return [session acceptFromPeerKey:peerKey timestamp:timestamp now:(uint64_t)MAX(0.0, [self now])];
}

- (BOOL)sessionWindowFitsInGroupNumber:(uint32_t)groupNumber bytes:(uint64_t)bytes
{
    OCTNewMemberHistorySession *session = [self openSessionForChatId:[self chatIdOfGroupNumber:groupNumber]];
    return session != nil && [session fitsBytes:bytes];
}

- (void)sessionWindowStored:(OCTMessageAbstract *)message
                     inChat:(OCTChat *)chat
                groupNumber:(uint32_t)groupNumber
                     peerId:(uint32_t)peerId
                  timestamp:(uint64_t)timestamp
                      bytes:(uint64_t)bytes
{
    NSString *chatIdHex = [self chatIdOfGroupNumber:groupNumber];
    OCTNewMemberHistorySession *session = [self openSessionForChatId:chatIdHex];
    NSString *peerKey = self.peerKeyBlock ? self.peerKeyBlock(groupNumber, peerId) : nil;
    if (! session || peerKey.length == 0 || [peerKey caseInsensitiveCompare:session.serverKey] != NSOrderedSame) {
        return;
    }
    [session storedTimestamp:timestamp bytes:bytes];
    if (self.rowReadBlock && message && chat) {
        self.rowReadBlock(message, chat);
    }
    [self onMain:^{
        OCTNewMemberHistoryAttempt *attempt = self.attempts[chatIdHex];
        if (attempt.session == session) {
            [self stallTimer:attempt];
        }
    }];
}

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4; Android's recordCame): a record from the
/// session's server is taken up to the 64 of a serve, and is a packet of the session that keeps it from stalling (rule
/// 18). One from anyone else, or with no session open, is a record of the 130 minutes.
- (BOOL)sessionWindowTakesRecordInGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    NSString *chatIdHex = [self chatIdOfGroupNumber:groupNumber];
    OCTNewMemberHistorySession *session = [self openSessionForChatId:chatIdHex];
    NSString *peerKey = self.peerKeyBlock ? self.peerKeyBlock(groupNumber, peerId) : nil;
    if (! session || peerKey.length == 0 || [peerKey caseInsensitiveCompare:session.serverKey] != NSOrderedSame) {
        return YES;
    }
    if (! [session takesRecord]) {
        return NO;
    }
    [self onMain:^{
        OCTNewMemberHistoryAttempt *attempt = self.attempts[chatIdHex];
        if (attempt.session == session) {
            [self stallTimer:attempt];
        }
    }];
    return YES;
}

#pragma mark - The attempt

- (void)wake:(NSString *)chatIdHex
{
    NSTimeInterval since = [self.store attemptSinceForChatId:chatIdHex];
    if (since <= 0) {
        return;
    }
    if ([self now] - since > kOCTNewMemberHistoryAttemptLifetime) {
        OCTLogInfo(@"new member history: the attempt of %@ is a day old, over", [chatIdHex substringToIndex:8]);
        [self over:chatIdHex];
        return;
    }
    OCTNewMemberHistoryAttempt *attempt = self.attempts[chatIdHex];
    if (! attempt) {
        attempt = [OCTNewMemberHistoryAttempt new];
        attempt.chatIdHex = chatIdHex;
        attempt.asked = [NSMutableSet set];
        @synchronized(self.attempts) {
            self.attempts[chatIdHex] = attempt;
        }
    }
    if (attempt.session || attempt.asking || attempt.scheduled) {
        return;
    }
    attempt.scheduled = YES;
    // 5 + random(0..6) s after a peer comes online (rule 16).
    NSTimeInterval delay = 5.0 + arc4random_uniform(6001) / 1000.0;
    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;
        attempt.scheduled = NO;
        if (self && self.attempts[chatIdHex] == attempt && ! attempt.session && ! attempt.asking) {
            [self askNext:attempt];
        }
    });
}

- (void)askNext:(OCTNewMemberHistoryAttempt *)attempt
{
    attempt.timer++;
    attempt.asking = nil;
    if (attempt.probesDone >= kOCTNewMemberHistoryProbesPerAttempt || attempt.servesDone >= kOCTNewMemberHistoryServesPerAttempt) {
        [self over:attempt.chatIdHex];
        return;
    }
    int64_t groupNumber = self.groupNumberForChatIdBlock ? self.groupNumberForChatIdBlock(attempt.chatIdHex) : -1;
    if (groupNumber < 0 || groupNumber > UINT32_MAX
        || (self.selfIsObserverBlock && self.selfIsObserverBlock((uint32_t)groupNumber))) {
        // Not connected, or an observer that cannot ask: it waits for the next peer (rule 15).
        return;
    }
    NSArray<OCTNewMemberHistoryPeer *> *peers = self.peersBlock ? self.peersBlock((uint32_t)groupNumber) : @[];
    NSArray<NSString *> *keys = [OCTNewMemberHistory candidatesOfPeers:peers asked:attempt.asked.allObjects];
    if (keys.count == 0) {
        return;
    }
    if (! attempt.request) {
        uint64_t now = (uint64_t)MAX(0.0, [self now]);
        attempt.request = [[OCTNewMemberHistoryRequest alloc] initWithSession:[self newSession]
                                                                        since:now > kOCTNewMemberHistoryWindowSeconds ? now - kOCTNewMemberHistoryWindowSeconds : 0
                                                                        until:0
                                                                         most:kOCTNewMemberHistoryMostRows
                                                                        flags:0];
    }
    NSString *key = keys.firstObject;
    [attempt.asked addObject:key];
    attempt.probesDone++;
    attempt.asking = key;
    OCTNewMemberHistoryRequest *r = attempt.request;
    NSData *packet = [OCTNewMemberHistory requestPacketWithSession:r.session since:r.since until:r.until most:r.most flags:r.flags];
    BOOL sent = self.sendBlock ? self.sendBlock((uint32_t)groupNumber, key, packet) : NO;
    OCTLogInfo(@"new member history: asked %@ in %@, ask %ld, sent %d", [key substringToIndex:8],
               [attempt.chatIdHex substringToIndex:8], (long)attempt.probesDone, sent);

    // No answer in 8 s: the next candidate (rule 17).
    NSUInteger timer = attempt.timer;
    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTNewMemberHistoryAnswerWait * NSEC_PER_SEC)),
                   dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;
        if (self && attempt.timer == timer && [key isEqualToString:attempt.asking] && ! attempt.session) {
            [self askNext:attempt];
        }
    });
}

- (uint32_t)newSession
{
    uint32_t session = 0;
    while (session == 0) {
        session = arc4random();
    }
    return session;
}

- (void)packet:(NSData *)data groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    NSString *chatIdHex = [self chatIdOfGroupNumber:groupNumber];
    OCTNewMemberHistoryAttempt *attempt = chatIdHex ? self.attempts[chatIdHex] : nil;
    NSString *peerKey = self.peerKeyBlock ? self.peerKeyBlock(groupNumber, peerId).uppercaseString : nil;
    if (! attempt || ! attempt.request || peerKey.length == 0) {
        return;
    }
    const uint8_t packetId = ((const uint8_t *)data.bytes)[7];
    BOOL fromServer = attempt.session && [peerKey isEqualToString:attempt.session.serverKey];

    if (packetId == kOCTNewMemberHistoryPacketAnswer) {
        [self answer:attempt peerKey:peerKey answer:[OCTNewMemberHistory readAnswer:data]];
    }
    else if (packetId == kOCTNewMemberHistoryPacketPreview && fromServer) {
        [self preview:attempt groupNumber:groupNumber peerId:peerId preview:[OCTNewMemberHistory readPreview:data]];
    }
    else if (packetId == kOCTNewMemberHistoryPacketVoice && fromServer) {
        [self voice:attempt voice:[OCTNewMemberHistory readVoice:data]];
    }
    else if (packetId == kOCTNewMemberHistoryPacketPart && fromServer) {
        [self part:attempt groupNumber:groupNumber peerId:peerId part:[OCTNewMemberHistory readPart:data]];
    }
    else if (packetId == kOCTNewMemberHistoryPacketEnd && fromServer) {
        OCTNewMemberHistoryEnd *end = [OCTNewMemberHistory readEnd:data];
        if (end && end.session == attempt.request.session) {
            [self ended:attempt status:end.status];
        }
    }
}

- (void)answer:(OCTNewMemberHistoryAttempt *)attempt peerKey:(NSString *)peerKey answer:(OCTNewMemberHistoryAnswer *)answer
{
    if (! answer || attempt.session || ! [peerKey isEqualToString:attempt.asking] || answer.session != attempt.request.session) {
        return;
    }
    attempt.timer++;
    attempt.asking = nil;
    OCTLogInfo(@"new member history: %@ answered %ld in %@, rows %ld", [peerKey substringToIndex:8], (long)answer.verdict,
               [attempt.chatIdHex substringToIndex:8], (long)answer.rows);
    switch (answer.verdict) {
        case OCTNewMemberHistoryVerdictServing: {
            OCTNewMemberHistorySession *session = [[OCTNewMemberHistorySession alloc] initWithServerKey:peerKey
                                                                                                  since:attempt.request.since];
            @synchronized(self.attempts) {
                attempt.session = session;
            }
            attempt.servesDone++;
            attempt.answerRows = answer.rows;
            attempt.coverFrom = answer.coverFrom;
            [self stallTimer:attempt];
            break;
        }
        case OCTNewMemberHistoryVerdictHidden:
            [self over:attempt.chatIdHex];
            break;
        default:
            [self askNext:attempt];
            break;
    }
}

- (void)ended:(OCTNewMemberHistoryAttempt *)attempt status:(OCTNewMemberHistoryStatus)status
{
    attempt.timer++;
    OCTNewMemberHistorySession *session = attempt.session;
    @synchronized(self.attempts) {
        attempt.session = nil;
    }
    attempt.voice = nil;
    NSInteger got = session.got;
    uint64_t newest = session.newest;
    OCTNewMemberHistoryRequest *next = [OCTNewMemberHistory nextAfterRequest:attempt.request
                                                                      status:status
                                                                         got:got
                                                                      newest:newest
                                                                  answerRows:attempt.answerRows
                                                                   coverFrom:attempt.coverFrom
                                                                  servesDone:attempt.servesDone
                                                                  probesDone:attempt.probesDone];
    OCTLogInfo(@"new member history: serve over in %@, status %ld, got %ld, next %d", [attempt.chatIdHex substringToIndex:8],
               (long)status, (long)got, next != nil);
    if (! next) {
        [self over:attempt.chatIdHex];
        return;
    }
    attempt.request = next;
    [self askNext:attempt];
}

/// No packet of the session for 30 s: the serve is cut (rule 18).
- (void)stallTimer:(OCTNewMemberHistoryAttempt *)attempt
{
    NSUInteger timer = ++attempt.timer;
    OCTNewMemberHistorySession *session = attempt.session;
    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTNewMemberHistoryStall * NSEC_PER_SEC)),
                   dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;
        if (self && session && attempt.timer == timer && attempt.session == session) {
            [self ended:attempt status:OCTNewMemberHistoryStatusCut];
        }
    });
}

- (void)over:(NSString *)chatIdHex
{
    [self.store attemptOverForChatId:chatIdHex];
    [self drop:chatIdHex];
}

- (void)drop:(NSString *)chatIdHex
{
    OCTNewMemberHistoryAttempt *attempt = nil;
    @synchronized(self.attempts) {
        attempt = self.attempts[chatIdHex];
        [self.attempts removeObjectForKey:chatIdHex];
        attempt.session = nil;
    }
    // Its timers find it gone.
    attempt.timer++;
}

#pragma mark - The files of a session (rules 31 and 32)

- (void)preview:(OCTNewMemberHistoryAttempt *)attempt
    groupNumber:(uint32_t)groupNumber
         peerId:(uint32_t)peerId
        preview:(OCTNewMemberHistoryPreview *)preview
{
    if (! preview || preview.session != attempt.request.session) {
        return;
    }
    [self stallTimer:attempt];
    if (! [self takes:attempt timestamp:preview.ts] || ! [attempt.session fitsBytes:preview.jpeg.length] || ! self.storeFileBlock) {
        return;
    }
    OCTMessageAbstract *stored = self.storeFileBlock(groupNumber, peerId, preview, preview.jpeg);
    if (stored) {
        [self.store markPreview:YES inChatId:attempt.chatIdHex msgId:[OCTNewMemberHistory upperHexOfData:preview.msgId]];
    }
}

- (void)voice:(OCTNewMemberHistoryAttempt *)attempt voice:(OCTNewMemberHistoryVoice *)voice
{
    if (! voice || voice.session != attempt.request.session) {
        return;
    }
    [self stallTimer:attempt];
    if (! [self takes:attempt timestamp:voice.ts] || ! [attempt.session fitsBytes:voice.size]) {
        attempt.voice = nil;
        return;
    }
    OCTNewMemberHistoryVoiceAssembly *assembly = [OCTNewMemberHistoryVoiceAssembly new];
    assembly.head = voice;
    assembly.bytes = [NSMutableData dataWithCapacity:voice.size];
    attempt.voice = assembly;
}

- (void)part:(OCTNewMemberHistoryAttempt *)attempt
 groupNumber:(uint32_t)groupNumber
      peerId:(uint32_t)peerId
        part:(OCTNewMemberHistoryPart *)part
{
    if (! part || part.session != attempt.request.session) {
        return;
    }
    [self stallTimer:attempt];
    OCTNewMemberHistoryVoiceAssembly *assembly = attempt.voice;
    if (! assembly || ! [assembly.head.msgId isEqualToData:part.msgId]) {
        return;
    }
    NSUInteger expected = MIN(kOCTNewMemberHistoryChunkPayload, (NSUInteger)assembly.head.size - assembly.bytes.length);
    if (part.index != assembly.next || part.payload.length != expected) {
        // Out of order, or a part of the wrong size: the note is dropped (rule 26).
        attempt.voice = nil;
        return;
    }
    [assembly.bytes appendData:part.payload];
    assembly.next++;
    if (assembly.next < assembly.head.chunks) {
        return;
    }
    attempt.voice = nil;

    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(assembly.bytes.bytes, (CC_LONG)assembly.bytes.length, digest);
    if (! [[NSData dataWithBytes:digest length:sizeof(digest)] isEqualToData:assembly.head.sha256]) {
        OCTLogInfo(@"new member history: a voice note dropped, its SHA-256 does not match");
        return;
    }
    if (self.storeFileBlock) {
        self.storeFileBlock(groupNumber, peerId, assembly.head, assembly.bytes);
    }
}

- (BOOL)takes:(OCTNewMemberHistoryAttempt *)attempt timestamp:(uint64_t)ts
{
    return [OCTNewMemberHistory acceptWithSessionOpen:attempt.session != nil
                                           fromServer:YES
                                                since:attempt.session.since
                                                  now:(uint64_t)MAX(0.0, [self now])
                                            timestamp:ts] == OCTNewMemberHistoryAcceptSession;
}

#pragma mark - Helpers

- (NSTimeInterval)now
{
    return self.clockBlock ? self.clockBlock() : [[NSDate date] timeIntervalSince1970];
}

- (nullable NSString *)chatIdOfGroupNumber:(uint32_t)groupNumber
{
    NSString *chatIdHex = self.chatIdForGroupNumberBlock ? self.chatIdForGroupNumberBlock(groupNumber) : nil;
    return chatIdHex.length == 64 ? chatIdHex.uppercaseString : nil;
}

- (void)onMain:(dispatch_block_t)block
{
    if ([NSThread isMainThread]) {
        block();
    }
    else {
        dispatch_async(dispatch_get_main_queue(), block);
    }
}

@end
