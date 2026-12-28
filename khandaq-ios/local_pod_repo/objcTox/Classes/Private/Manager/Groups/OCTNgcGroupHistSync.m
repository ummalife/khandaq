// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcGroupHistSync.h"
#import "OCTGroupFileRecord.h"
#import "OCTSpaceFiles.h"
#import "OCTNgcSignedHistory.h"
#import "OCTNgcHistSig.h"
#import "OCTTox+Private.h"
#import "OCTToxConstants.h"
#import "OCTManagerConstants.h"
#import "OCTLogging.h"
#import "OCTChat.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTMessageFile.h"
#import "OCTFileTools.h"
#import "OCTNgcHistoryCatchUp.h"
#import <toxcore/tox.h>

static const uint8_t kOCTNgcHistMagic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
static const uint8_t kOCTNgcHistLayer = 0x01;
static const uint8_t kOCTNgcHistPktRequest = 0x01;
static const uint8_t kOCTNgcHistPktSyncMsg = 0x02;
static const uint8_t kOCTNgcHistPktSyncFile = 0x03;
static const uint8_t kOCTNgcHistPktDeliveryReceipt = 0x04;

static const size_t kOCTNgcHistSyncMsgHeader = 6 + 1 + 1 + 4 + 32 + 4 + 25;
static const size_t kOCTNgcHistSyncFileHeader = 6 + 1 + 1 + 32 + 32 + 4 + 25 + 255;
static const size_t kOCTNgcHistMaxPeerNameBytes = 25;
static const size_t kOCTNgcHistMaxFilenameBytes = 255;

static size_t OCTNgcHistLengthWithoutCutLetter(const uint8_t *bytes, size_t length);
static const size_t kOCTNgcHistMagicLength = 6;
static const size_t kOCTNgcHistMaxFilePayload = 36701;
static const NSTimeInterval kOCTNgcHistRequestCooldown = 20.0;

// KHANDAQ (internal audit 2026-08-22): bounds on what history sync may cost this run.
//
// The iOS side had NONE. A member of a public group could send private 0x01/0x02/0x03 records with a
// valid header, a timestamp inside the accepted window and a fresh message id, each one a new Realm
// row and up to ~36 KiB written; repeated at NGC lossless speed that is hundreds of megabytes a
// minute into the victim's profile, with nothing to stop it before the device runs out of space.
// Android has bounded this since audit2 (NgcHistorySyncBudget).
//
// Two budgets, both per session and per group, deliberately not persisted: they bound what ONE RUN
// can be made to ingest, which is the flooding case, without inventing a lifetime quota that would
// eventually refuse a legitimately long-lived group. Android additionally seeds a persistent row
// count from the database; iOS has no row-count block on this class, so the row budget here counts
// rows accepted THIS SESSION. That is a smaller claim than Android's and it is written down rather
// than glossed over — it still bounds the attack, which is a burst, not a slow accumulation.
static const NSUInteger kOCTNgcHistBudgetMaxRowsPerGroupPerSession = 5000;
static const NSUInteger kOCTNgcHistBudgetMaxBytesPerGroupPerSession = 8 * 1024 * 1024;

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): what a file of the history does to the row the
/// record of that file made.
typedef NS_ENUM(NSInteger, OCTNgcHistRecordFill) {
    /// Nothing: a voice note of a new member's session makes no row where its file has one, as on Android.
    OCTNgcHistRecordFillNone = 0,
    /// The bytes of a 01 03.
    OCTNgcHistRecordFillBytes = 1,
    /// The picture of a preview 02 62 of a new member's session (docs/DESIGN-history-new-members.md rule 31).
    OCTNgcHistRecordFillPreview = 2,
};

@interface OCTNgcGroupHistSync () <OCTNgcHistoryCatchUpDevice>
@property (nonatomic, strong) NSMutableDictionary<NSNumber *, NSNumber *> *budgetRows;
@property (nonatomic, strong) NSMutableDictionary<NSNumber *, NSNumber *> *budgetBytes;
@property (nonatomic, strong) NSLock *budgetLock;
@property (nonatomic, copy) OCTNgcGroupHistSyncSendPrivatePacketBlock sendPrivatePacketBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncPeerPublicKeyBlock peerPublicKeyBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncPeerNameBlock peerNameForPeerIdBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncDefaultPeerNameBlock defaultPeerNameBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncSelfPublicKeyBlock selfPublicKeyBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncPeerIdForPublicKeyBlock peerIdForPublicKeyBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncIsPublicGroupBlock isPublicGroupBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncSelfPeerIdBlock selfPeerIdBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncPeerIdsBlock peerIdsBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncChatForGroupBlock chatForGroupBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncMessagesToSyncBlock messagesToSyncBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncMessageExistsBlock messageExistsBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncFileExistsBlock fileExistsBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncInsertSyncedMessageBlock insertSyncedMessageBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncInsertSyncedFileBlock insertSyncedFileBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncIncomingFilesDirectoryBlock incomingFilesDirectoryBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncFileUTIBlock fileUTIBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncIsBlockedPeerBlock isBlockedPeerBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncDeliveryReceiptBlock deliveryReceiptBlock;
@property (nonatomic, copy) OCTNgcGroupHistSyncFileSyncConfirmationBlock fileSyncConfirmationBlock;
/// The queue that sends a serve a packet at a time. KHANDAQ (GRP-33): it waits for the main thread as each packet of a
/// row is asked of again (servesPacket:groupNumber:), so the main thread never waits for it: nothing goes onto it but
/// by dispatch_async and dispatch_after, and nothing waits for what it runs.
@property (nonatomic, strong) dispatch_queue_t syncQueue;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *lastServedRequestTimes;
/// KHANDAQ (docs/NETWORK.md C6 rule 36): when a long part last went to a member, by the key of lastServedRequestTimes
/// (OCTNgcHistoryCatchUp claimLongPartOfMember:now:longParts:); on the sync queue only.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *lastLongPartTimes;
/// KHANDAQ (task 19A, PWR-02): when a join last served the group's other members, by group number (systemUptime); on
/// the sync queue only.
@property (nonatomic, strong) NSMutableDictionary<NSNumber *, NSNumber *> *lastJoinServeAllTimes;
@end

/// KHANDAQ (task 19A, PWR-02): the members a join does not bring are served by the joins of a group at most once in this
/// time; the member who comes is served at each join.
static const NSTimeInterval kOCTNgcJoinServeAllInterval = 30.0;

@implementation OCTNgcHistoryServePacket

+ (instancetype)packetOfNoRow:(NSData *)packet
{
    return [[self alloc] initWithPacket:packet author:nil what:nil anchor:nil timeMs:0];
}

- (instancetype)initWithPacket:(NSData *)packet
                        author:(nullable NSString *)author
                          what:(nullable NSString *)what
                        anchor:(nullable NSData *)anchor
                        timeMs:(int64_t)timeMs
{
    self = [super init];

    if (self) {
        _packet = [packet copy];
        _author = [author copy];
        _what = [what copy];
        _anchor = [anchor copy];
        _timeMs = timeMs;
    }

    return self;
}

@end

@implementation OCTNgcGroupHistSync

#pragma mark - History sync budget

- (void)ensureBudgetState
{
    if (self.budgetLock == nil) {
        @synchronized(self) {
            if (self.budgetLock == nil) {
                self.budgetRows = [NSMutableDictionary dictionary];
                self.budgetBytes = [NSMutableDictionary dictionary];
                self.budgetLock = [[NSLock alloc] init];
            }
        }
    }
}

/// Would accepting one more record of `bytes` stay inside this group's budget for this run?
- (BOOL)budgetFitsGroupNumber:(uint32_t)groupNumber addingBytes:(NSUInteger)bytes
{
    [self ensureBudgetState];
    NSNumber *key = @(groupNumber);
    [self.budgetLock lock];
    NSUInteger rows = self.budgetRows[key].unsignedIntegerValue;
    NSUInteger used = self.budgetBytes[key].unsignedIntegerValue;
    [self.budgetLock unlock];

    if (rows >= kOCTNgcHistBudgetMaxRowsPerGroupPerSession) {
        OCTLogInfo(@"histSync: group %u has taken its row budget for this run (%lu) — dropping",
                   groupNumber, (unsigned long)rows);
        return NO;
    }
    if (used + bytes > kOCTNgcHistBudgetMaxBytesPerGroupPerSession) {
        OCTLogInfo(@"histSync: group %u has taken its byte budget for this run (%lu) — dropping",
                   groupNumber, (unsigned long)used);
        return NO;
    }
    return YES;
}

/// Charge the budget. Called where the row is ACTUALLY written, never before — a record dropped by
/// the dedup check or by a later guard must not cost anything, or a busy honest group would exhaust
/// its own budget on rows it already had.
- (void)budgetRecordGroupNumber:(uint32_t)groupNumber bytes:(NSUInteger)bytes
{
    [self ensureBudgetState];
    NSNumber *key = @(groupNumber);
    [self.budgetLock lock];
    self.budgetRows[key] = @(self.budgetRows[key].unsignedIntegerValue + 1);
    self.budgetBytes[key] = @(self.budgetBytes[key].unsignedIntegerValue + bytes);
    [self.budgetLock unlock];
}


- (instancetype)initWithSendPrivatePacketBlock:(OCTNgcGroupHistSyncSendPrivatePacketBlock)sendPrivatePacketBlock
                          peerPublicKeyBlock:(OCTNgcGroupHistSyncPeerPublicKeyBlock)peerPublicKeyBlock
                            peerNameForPeerIdBlock:(OCTNgcGroupHistSyncPeerNameBlock)peerNameForPeerIdBlock
                           defaultPeerNameBlock:(OCTNgcGroupHistSyncDefaultPeerNameBlock)defaultPeerNameBlock
                         selfPublicKeyBlock:(OCTNgcGroupHistSyncSelfPublicKeyBlock)selfPublicKeyBlock
                    peerIdForPublicKeyBlock:(OCTNgcGroupHistSyncPeerIdForPublicKeyBlock)peerIdForPublicKeyBlock
                           isPublicGroupBlock:(OCTNgcGroupHistSyncIsPublicGroupBlock)isPublicGroupBlock
                              selfPeerIdBlock:(OCTNgcGroupHistSyncSelfPeerIdBlock)selfPeerIdBlock
                                 peerIdsBlock:(OCTNgcGroupHistSyncPeerIdsBlock)peerIdsBlock
                           chatForGroupBlock:(OCTNgcGroupHistSyncChatForGroupBlock)chatForGroupBlock
                        messagesToSyncBlock:(OCTNgcGroupHistSyncMessagesToSyncBlock)messagesToSyncBlock
                           messageExistsBlock:(OCTNgcGroupHistSyncMessageExistsBlock)messageExistsBlock
                             fileExistsBlock:(OCTNgcGroupHistSyncFileExistsBlock)fileExistsBlock
                    insertSyncedMessageBlock:(OCTNgcGroupHistSyncInsertSyncedMessageBlock)insertSyncedMessageBlock
                       insertSyncedFileBlock:(OCTNgcGroupHistSyncInsertSyncedFileBlock)insertSyncedFileBlock
                  incomingFilesDirectoryBlock:(OCTNgcGroupHistSyncIncomingFilesDirectoryBlock)incomingFilesDirectoryBlock
                               fileUTIBlock:(OCTNgcGroupHistSyncFileUTIBlock)fileUTIBlock
                        isBlockedPeerBlock:(OCTNgcGroupHistSyncIsBlockedPeerBlock)isBlockedPeerBlock
                   deliveryReceiptBlock:(OCTNgcGroupHistSyncDeliveryReceiptBlock)deliveryReceiptBlock
              fileSyncConfirmationBlock:(OCTNgcGroupHistSyncFileSyncConfirmationBlock)fileSyncConfirmationBlock
{
    NSParameterAssert(sendPrivatePacketBlock);
    NSParameterAssert(peerPublicKeyBlock);
    NSParameterAssert(selfPublicKeyBlock);
    NSParameterAssert(peerIdForPublicKeyBlock);
    NSParameterAssert(isPublicGroupBlock);
    NSParameterAssert(selfPeerIdBlock);
    NSParameterAssert(peerIdsBlock);
    NSParameterAssert(chatForGroupBlock);
    NSParameterAssert(messagesToSyncBlock);
    NSParameterAssert(messageExistsBlock);
    NSParameterAssert(fileExistsBlock);
    NSParameterAssert(insertSyncedMessageBlock);
    NSParameterAssert(insertSyncedFileBlock);
    NSParameterAssert(incomingFilesDirectoryBlock);
    NSParameterAssert(fileUTIBlock);
    NSParameterAssert(isBlockedPeerBlock);
    NSParameterAssert(deliveryReceiptBlock);
    NSParameterAssert(fileSyncConfirmationBlock);

    self = [super init];

    if (! self) {
        return nil;
    }

    _sendPrivatePacketBlock = [sendPrivatePacketBlock copy];
    _peerPublicKeyBlock = [peerPublicKeyBlock copy];
    _peerNameForPeerIdBlock = [peerNameForPeerIdBlock copy];
    _defaultPeerNameBlock = [defaultPeerNameBlock copy];
    _selfPublicKeyBlock = [selfPublicKeyBlock copy];
    _peerIdForPublicKeyBlock = [peerIdForPublicKeyBlock copy];
    _isPublicGroupBlock = [isPublicGroupBlock copy];
    _selfPeerIdBlock = [selfPeerIdBlock copy];
    _peerIdsBlock = [peerIdsBlock copy];
    _chatForGroupBlock = [chatForGroupBlock copy];
    _messagesToSyncBlock = [messagesToSyncBlock copy];
    _messageExistsBlock = [messageExistsBlock copy];
    _fileExistsBlock = [fileExistsBlock copy];
    _insertSyncedMessageBlock = [insertSyncedMessageBlock copy];
    _insertSyncedFileBlock = [insertSyncedFileBlock copy];
    _incomingFilesDirectoryBlock = [incomingFilesDirectoryBlock copy];
    _fileUTIBlock = [fileUTIBlock copy];
    _isBlockedPeerBlock = [isBlockedPeerBlock copy];
    _deliveryReceiptBlock = [deliveryReceiptBlock copy];
    _fileSyncConfirmationBlock = [fileSyncConfirmationBlock copy];
    _syncQueue = dispatch_queue_create("ngc-group-hist-sync", DISPATCH_QUEUE_SERIAL);
    _lastServedRequestTimes = [NSMutableDictionary new];
    _lastLongPartTimes = [NSMutableDictionary new];
    _catchUp = [[OCTNgcHistoryCatchUpClient alloc] initWithDevice:self];

    return self;
}

#pragma mark - Public

- (void)handleIncomingPrivatePacketWithGroupNumber:(uint32_t)groupNumber
                                            peerId:(uint32_t)peerId
                                              data:(NSData *)data
{
    if (data.length < 8 || ! [self packetMatchesMagic:data]) {
        return;
    }

    const uint8_t *bytes = data.bytes;

    // KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): the 130 minutes are public groups only, both
    // ways. In a group that is not public a row (01 02, 02 02, 01 03) is dropped without a word, unless it comes from
    // the server of a new member's open session (rule 27), which serves a private group whose founder made the
    // history Visible (rule 14). The signed copy (02 02) is judged here, before its handler records a verdict for it.
    if (OCTNgcHistSigIsSignedPacket(bytes, (NSInteger)data.length, kOCTNgcHistSigPktSignedText)) {
        OCTNgcHistSigSignedText *signedText = OCTNgcHistSigParseSignedText(bytes, (NSInteger)data.length);

        if (! [self takesHistoryRowInGroupNumber:groupNumber peerId:peerId timestamp:signedText.timestamp]) {
            return;
        }
    }

    // KHANDAQ (external audit #2, finding 1, step 4): signed records carry version 0x02 and would be
    // thrown away by the layer check below, which knows only 0x01 — the whole receiving half would be
    // dead code. Dispatch them first: the handler recognises its own packets by magic + version +
    // pktid, so nothing that belongs to the 0x01 arms can be swallowed here, and a MALFORMED 0x02
    // packet is consumed rather than falling through into length arithmetic written for another
    // format. With signedHistory unset this is a message to nil and the old path is untouched.
    if ([self.signedHistory handleIncomingPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the record of a file (02 53), which a member
    // serves us alone; one of any length goes no further.
    if ([OCTGroupFileRecord isFileRecordPacket:data]) {
        [self handleIncomingFileRecordWithGroupNumber:groupNumber peerId:peerId data:data];
        return;
    }

    if (bytes[6] != kOCTNgcHistLayer) {
        return;
    }

    uint32_t selfPeerId = self.selfPeerIdBlock(groupNumber);

    if (selfPeerId > 0 && peerId == selfPeerId) {
        return;
    }

    switch (bytes[7]) {
        case kOCTNgcHistPktRequest:
            [self handleHistoryRequestWithGroupNumber:groupNumber peerId:peerId data:data];
            break;
        case kOCTNgcHistPktSyncMsg:
            [self handleIncomingSyncMessageWithGroupNumber:groupNumber peerId:peerId data:data];
            break;
        case kOCTNgcHistPktSyncFile:
            [self handleIncomingSyncFileWithGroupNumber:groupNumber peerId:peerId data:data];
            break;
        case kOCTNgcHistPktDeliveryReceipt:
            [self handleIncomingDeliveryReceiptWithGroupNumber:groupNumber peerId:peerId data:data];
            break;
        default:
            break;
    }
}

- (void)handlePeerJoinedWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    const BOOL publicGroup = self.isPublicGroupBlock(groupNumber);

    if (! publicGroup && ! [self isPrivateGroupNumber:groupNumber]) {
        return;
    }

    uint32_t selfPeerId = self.selfPeerIdBlock(groupNumber);

    if (selfPeerId > 0 && peerId == selfPeerId) {
        return;
    }

    // KHANDAQ (docs/NETWORK.md C6 rule 35, GRP-32): whether to ask for the rows past the 130 minutes too is looked at
    // 10 s on, from the newest row as it is now: before the request below goes, so before a member can answer.
    [self.catchUp requestedInGroupNumber:groupNumber];

    // KHANDAQ (docs/NETWORK.md rule 74): in a private group that look is all: no 01 01 of 8 bytes goes there, and no
    // serve of the 130 minutes.
    if (! publicGroup) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    dispatch_async(self.syncQueue, ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        uint32_t delaySeconds = 1 + arc4random_uniform(7);
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delaySeconds * NSEC_PER_SEC)), self.syncQueue, ^{
            [self sendHistoryRequestToPeerWithGroupNumber:groupNumber peerId:peerId];
            [self syncHistoryToPeerWithGroupNumber:groupNumber peerId:peerId];
            // KHANDAQ (task 19A, PWR-02): the member who came is served at each join, as before; the others once for
            // all the joins of the group in kOCTNgcJoinServeAllInterval, as Android's resync serves them. Each join served
            // every member online: a list built and sent for each of them, for each member who came.
            if ([self takeJoinServeAllForGroupNumber:groupNumber]) {
                [self syncHistoryToAllPeersWithGroupNumber:groupNumber excludingPeerId:peerId];
            }
        });
    });
}

/// Whether a join may serve the group's other members now: the first in kOCTNgcJoinServeAllInterval. On the sync queue.
- (BOOL)takeJoinServeAllForGroupNumber:(uint32_t)groupNumber
{
    if (! self.lastJoinServeAllTimes) {
        self.lastJoinServeAllTimes = [NSMutableDictionary dictionary];
    }

    const NSTimeInterval now = [NSProcessInfo processInfo].systemUptime;
    NSNumber *last = self.lastJoinServeAllTimes[@(groupNumber)];

    if (last != nil && now - last.doubleValue < kOCTNgcJoinServeAllInterval) {
        return NO;
    }

    self.lastJoinServeAllTimes[@(groupNumber)] = @(now);
    return YES;
}

- (void)handleGroupConnectedWithGroupNumber:(uint32_t)groupNumber
{
    [self scheduleBroadcastHistoryToAllPeersWithGroupNumber:groupNumber];
}

- (void)sendDeliveryReceiptForMessageId:(uint32_t)messageId
                            groupNumber:(uint32_t)groupNumber
                           senderPeerId:(uint32_t)senderPeerId
{
    if (messageId == 0 || senderPeerId == 0) {
        return;
    }

    [self sendDeliveryReceiptWithGroupNumber:groupNumber peerId:senderPeerId messageId:messageId];
}

- (void)scheduleBroadcastHistoryToAllPeersWithGroupNumber:(uint32_t)groupNumber
{
    if (! self.isPublicGroupBlock(groupNumber)) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    dispatch_async(self.syncQueue, ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        uint32_t delaySeconds = 1 + arc4random_uniform(4);
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delaySeconds * NSEC_PER_SEC)), self.syncQueue, ^{
            [self syncHistoryToAllPeersWithGroupNumber:groupNumber excludingPeerId:UINT32_MAX];
        });
    });
}

#pragma mark - Private

- (BOOL)packetMatchesMagic:(NSData *)data
{
    if (data.length < kOCTNgcHistMagicLength) {
        return NO;
    }

    return memcmp(data.bytes, kOCTNgcHistMagic, kOCTNgcHistMagicLength) == 0;
}

/// The clock in Unix seconds, 0 before 1970.
static uint64_t OCTNgcHistNow(void)
{
    return (uint64_t)MAX(0.0, [[NSDate date] timeIntervalSince1970]);
}

/// KHANDAQ (docs/NETWORK.md C6 rule 38): whether the author's signed copy (02 02) of this text, its id and its words,
/// verified here before it: the verdict the anti-downgrade gate reads as AcceptVerified.
- (BOOL)isTextProvedInGroupNumber:(uint32_t)groupNumber
                     authorPubHex:(NSString *)authorPubHex
                        messageId:(uint32_t)messageId
                             text:(NSString *)text
{
    return self.signedHistory != nil
        && [self.signedHistory downgradeDecisionForGroupNumber:groupNumber
                                                  authorPubHex:authorPubHex
                                                     messageId:messageId
                                                          text:text] == OCTNgcDowngradeDecisionAcceptVerified;
}

- (BOOL)isTimestampValid:(uint32_t)timestamp
{
    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];

    if (timestamp > (uint32_t)now + (60 * 5)) {
        return NO;
    }

    if (timestamp < (uint32_t)now - (60 * 200)) {
        return NO;
    }

    return YES;
}

- (void)handleHistoryRequestWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId data:(NSData *)data
{
    if (! self.isPublicGroupBlock(groupNumber)) {
        [self handlePrivateHistoryRequestWithGroupNumber:groupNumber peerId:peerId data:data];
        return;
    }

    // KHANDAQ (docs/NETWORK.md C6 rules 35 and 36): the since of a long request, 16 bytes exactly, or the plain one.
    const int64_t since = [OCTNgcHistoryCatchUp sinceOfRequest:data now:OCTNgcHistNow()];
    __weak typeof(self) weakSelf = self;

    dispatch_async(self.syncQueue, ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        // KHANDAQ (audit F-6): each request makes us rebuild and re-send the WHOLE history to that
        // peer, and nothing stopped one peer from asking in a loop. An honest client asks once per
        // join, so ignore repeats from the same peer inside a short window. Serialised on syncQueue.
        // Keyed on the STABLE pubkey: NGC re-issues peer ids on leave/rejoin, so a peer-id key handed
        // a rejoin loop a fresh full dump every time. Fall back to the peer id while the roster has
        // not resolved the key yet, so an honest request is never dropped for lack of one.
        NSString *requestPubkey = [self.peerPublicKeyBlock(groupNumber, peerId) uppercaseString];
        NSString *requestKey = requestPubkey.length > 0
            ? [NSString stringWithFormat:@"%u:%@", groupNumber, requestPubkey]
            : [NSString stringWithFormat:@"%u:id%u", groupNumber, peerId];
        NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
        // KHANDAQ (docs/NETWORK.md C6 rule 36): a last serve ahead of the clock, as after the clock was put back, holds
        // nothing back. The long part of a long request goes 30 minutes after the last one to the member, by its key
        // alone; within the 20 s it goes alone.
        const BOOL recent = [OCTNgcHistoryCatchUp isDueAfter:self.lastServedRequestTimes[requestKey]
                                                         gap:kOCTNgcHistRequestCooldown
                                                         now:now];
        const BOOL longPart = since >= 0 && requestPubkey.length > 0
            && [OCTNgcHistoryCatchUp claimLongPartOfMember:requestKey now:now longParts:self.lastLongPartTimes];

        if (! recent && ! longPart) {
            OCTLogInfo(@"NGC hist request throttled group=%u peer=%u", groupNumber, peerId);
            return;
        }

        if (recent) {
            if (self.lastServedRequestTimes.count > 256) {
                // keep the bookkeeping bounded (one entry per peer per group)
                [self.lastServedRequestTimes removeAllObjects];
            }

            self.lastServedRequestTimes[requestKey] = @(now);
        }

        [self syncHistoryToPeerWithGroupNumber:groupNumber
                                        peerId:peerId
                                        recent:recent
                                     longSince:longPart ? since : kOCTNgcHistoryCatchUpPlain
                                   askerPubHex:requestPubkey];
    });
}

/**
 * KHANDAQ (docs/NETWORK.md rule 74): a member's request for the history in a private group: only the long form, 16
 * bytes exactly, gets anything here, never the 8 bytes, which wake a connection. Served to a member this device first
 * saw in the group and does not hold banned (servesPrivateCatchUpBlock), once in 30 minutes, the times of the long
 * parts of C6 rule 36 counting (lastLongPartTimes): the signed texts it missed, after since up to now and after that
 * first sight, newest first, each 02 02 right before its 01 02, and (GRP-28) the signed record of each of its files
 * alone, in its place (historyPrivatePartPacketsForGroupBlock).
 */
- (void)handlePrivateHistoryRequestWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId data:(NSData *)data
{
    const int64_t since = [OCTNgcHistoryCatchUp sinceOfRequest:data now:OCTNgcHistNow()];

    if (since < 0 || ! [self isPrivateGroupNumber:groupNumber] || ! self.servesPrivateCatchUpBlock) {
        return;
    }

    const uint32_t selfPeerId = self.selfPeerIdBlock(groupNumber);
    NSString *askerPubHex = [self.peerPublicKeyBlock(groupNumber, peerId) uppercaseString];

    if ((selfPeerId > 0 && peerId == selfPeerId) || askerPubHex.length == 0
        || ! self.servesPrivateCatchUpBlock(groupNumber, askerPubHex)) {
        OCTLogInfo(@"NGC hist request of a private group from a member not seen here, or banned, group=%u peer=%u",
                   groupNumber, peerId);
        return;
    }

    __weak typeof(self) weakSelf = self;

    dispatch_async(self.syncQueue, ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        NSString *requestKey = [NSString stringWithFormat:@"%u:%@", groupNumber, askerPubHex];

        if (! [OCTNgcHistoryCatchUp claimLongPartOfMember:requestKey
                                                      now:[[NSDate date] timeIntervalSince1970]
                                                longParts:self.lastLongPartTimes]) {
            OCTLogInfo(@"NGC hist request of a private group throttled group=%u peer=%u", groupNumber, peerId);
            return;
        }

        [self syncPrivateHistoryToPeerWithGroupNumber:groupNumber
                                               peerId:peerId
                                                since:(uint64_t)since
                                          askerPubHex:askerPubHex];
    });
}

/// KHANDAQ (rule 74): the serve of a private group to the member `peerId`, of the key `askerPubHex`, as a serve of the
/// 130 minutes goes: made on the main queue, where the group's chat is read, and sent a packet at a time from the
/// sync's queue, each packet of a row asked of again as it goes (GRP-33).
- (void)syncPrivateHistoryToPeerWithGroupNumber:(uint32_t)groupNumber
                                         peerId:(uint32_t)peerId
                                          since:(uint64_t)since
                                    askerPubHex:(NSString *)askerPubHex
{
    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || ! [self isPrivateGroupNumber:groupNumber] || ! self.historyPrivatePartPacketsForGroupBlock) {
            return;
        }

        NSArray<OCTNgcHistoryServePacket *> *packets =
            self.historyPrivatePartPacketsForGroupBlock(groupNumber, askerPubHex, since,
                                                        [[NSDate date] timeIntervalSince1970]);
        OCTLogInfo(@"NGC hist serve of a private group group=%u peer=%u packets=%lu", groupNumber, peerId,
                   (unsigned long)packets.count);

        if (packets.count == 0) {
            return;
        }

        dispatch_async(self.syncQueue, ^{
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            for (OCTNgcHistoryServePacket *served in packets) {
                uint32_t delayMs = 50 + arc4random_uniform(51);
                usleep(delayMs * 1000);

                if (! [self servesPacket:served groupNumber:groupNumber]) {
                    continue;
                }

                self.sendPrivatePacketBlock(groupNumber, peerId, served.packet, NULL);
            }
        });
    });
}

- (void)sendHistoryRequestToPeerWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    uint8_t bytes[] = {
        kOCTNgcHistMagic[0], kOCTNgcHistMagic[1], kOCTNgcHistMagic[2],
        kOCTNgcHistMagic[3], kOCTNgcHistMagic[4], kOCTNgcHistMagic[5],
        kOCTNgcHistLayer,
        kOCTNgcHistPktRequest,
    };
    NSData *packet = [NSData dataWithBytes:bytes length:sizeof(bytes)];

    self.sendPrivatePacketBlock(groupNumber, peerId, packet, NULL);
}

#pragma mark - OCTNgcHistoryCatchUpDevice

- (NSTimeInterval)catchUpNow
{
    return [[NSDate date] timeIntervalSince1970];
}

- (BOOL)catchUpIsPublicGroupNumber:(uint32_t)groupNumber
{
    return self.isPublicGroupBlock(groupNumber);
}

- (BOOL)catchUpIsPrivateGroupNumber:(uint32_t)groupNumber
{
    return [self isPrivateGroupNumber:groupNumber];
}

/// KHANDAQ (docs/NETWORK.md rule 74): whether the group's privacy reads as private (isPrivateGroupBlock).
- (BOOL)isPrivateGroupNumber:(uint32_t)groupNumber
{
    return self.isPrivateGroupBlock != nil && self.isPrivateGroupBlock(groupNumber);
}

/// KHANDAQ (rule 74): whether a row dated `timestamp`, a 01 02 or its 02 02, is taken from `peerId` in a private group:
/// from a member its long catch-up asked, within that member's window (OCTNgcHistoryCatchUpClient). The window first:
/// only a catch-up of a private group opens one, so a row of a public group never has its group's privacy read here.
- (BOOL)takesPrivateRowInGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId timestamp:(uint64_t)timestamp
{
    if (! self.catchUp
        || ! [self.catchUp takesPrivateRowInGroupNumber:groupNumber
                                                   from:self.peerPublicKeyBlock(groupNumber, peerId)
                                                     at:timestamp]) {
        return NO;
    }

    return [self isPrivateGroupNumber:groupNumber];
}

- (NSTimeInterval)catchUpNewestRowOfGroupNumber:(uint32_t)groupNumber
{
    return self.newestHistoryRowBlock ? self.newestHistoryRowBlock(groupNumber) : 0;
}

- (NSArray<NSString *> *)catchUpOnlineMembersOfGroupNumber:(uint32_t)groupNumber
{
    return (self.onlineMemberKeysBlock ? self.onlineMemberKeysBlock(groupNumber) : nil) ?: @[];
}

- (BOOL)catchUpKnowsMember:(NSString *)member inGroupNumber:(uint32_t)groupNumber
{
    return [self.signedHistory learnedSigningKeyForGroupNumber:groupNumber authorPubHex:member] != nil;
}

- (void)catchUpAskMember:(NSString *)member inGroupNumber:(uint32_t)groupNumber since:(uint64_t)since
{
    const uint32_t peerId = self.peerIdForPublicKeyBlock(groupNumber, member);
    // toxcore gives 0 for a key it does not know, and 0 is a peer id too: the request goes to that member alone.
    NSString *key = self.peerPublicKeyBlock(groupNumber, peerId);

    if (key.length == 0 || [key caseInsensitiveCompare:member] != NSOrderedSame) {
        return;
    }

    NSData *request = [OCTNgcHistoryCatchUp longRequestWithSince:since];
    const BOOL sent = self.sendPrivatePacketBlock(groupNumber, peerId, request, NULL);
    OCTLogInfo(@"histSync: long request group %u peer %u since %llu sent=%d", groupNumber, peerId, since, sent);
}

- (void)catchUpOfGroupNumber:(uint32_t)groupNumber endedWith:(OCTNgcHistoryCatchUpEnd)end pairs:(NSUInteger)pairs
{
    OCTLogInfo(@"histSync: catch-up group %u end %ld pairs %lu", groupNumber, (long)end, (unsigned long)pairs);
}

- (void)catchUpSchedule:(dispatch_block_t)block after:(NSTimeInterval)delay
{
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)), dispatch_get_main_queue(), block);
}

/// KHANDAQ (docs/NETWORK.md C6 rule 35): a row dated `timestamp` its author's signature proves came from `peerId`.
- (void)catchUpRowCameInGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId timestamp:(uint64_t)timestamp
{
    if (self.catchUp && [OCTNgcHistoryCatchUp rowAnswersCatchUpAt:timestamp now:OCTNgcHistNow()]) {
        [self.catchUp rowCameInGroupNumber:groupNumber from:self.peerPublicKeyBlock(groupNumber, peerId) at:timestamp];
    }
}

- (void)syncHistoryToAllPeersWithGroupNumber:(uint32_t)groupNumber excludingPeerId:(uint32_t)excludePeerId
{
    uint32_t selfPeerId = self.selfPeerIdBlock(groupNumber);

    for (NSNumber *peerNumber in self.peerIdsBlock(groupNumber)) {
        uint32_t peerId = peerNumber.unsignedIntValue;

        if (peerId == selfPeerId || peerId == excludePeerId) {
            continue;
        }

        [self syncHistoryToPeerWithGroupNumber:groupNumber peerId:peerId];
    }
}

- (void)syncHistoryToPeerWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    [self syncHistoryToPeerWithGroupNumber:groupNumber
                                    peerId:peerId
                                    recent:YES
                                 longSince:kOCTNgcHistoryCatchUpPlain
                               askerPubHex:nil];
}

/// KHANDAQ (docs/NETWORK.md C6 rule 36): the 130 minutes when `recent`, then the long part of a long request from
/// `longSince` (kOCTNgcHistoryCatchUpPlain: none) to the member with the key `askerPubHex`.
- (void)syncHistoryToPeerWithGroupNumber:(uint32_t)groupNumber
                                  peerId:(uint32_t)peerId
                                  recent:(BOOL)recent
                               longSince:(int64_t)longSince
                             askerPubHex:(nullable NSString *)askerPubHex
{
    uint32_t selfPeerId = self.selfPeerIdBlock(groupNumber);

    if (selfPeerId > 0 && peerId == selfPeerId) {
        return;
    }

    if (! self.historySyncPacketsForGroupBlock) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        // KHANDAQ (rule 38): every serve of the 130 minutes comes here (a request, a member who joins or comes back,
        // the group connecting, a broadcast after a send): none in a group that is not public, whichever path asked.
        // On the main queue: the block reads the chat of the group, which is not read from this sync's queue.
        if (! self.isPublicGroupBlock(groupNumber)) {
            return;
        }

        NSArray<OCTNgcHistoryServePacket *> *packets = @[];

        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): a serve with a long part is made whole
        // by its block, the 130 minutes first when `recent`, so that the records of the files of both take one cap.
        if (longSince >= 0 && askerPubHex.length > 0 && self.historyLongPartPacketsForGroupBlock) {
            const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
            packets = self.historyLongPartPacketsForGroupBlock(groupNumber, recent, askerPubHex, (uint64_t)longSince,
                                                               now);
            OCTLogInfo(@"NGC hist serve with a long part group=%u peer=%u recent=%d packets=%lu", groupNumber, peerId,
                       recent, (unsigned long)packets.count);
        }
        else if (recent) {
            packets = self.historySyncPacketsForGroupBlock(groupNumber, peerId);
        }

        if (packets.count == 0) {
            return;
        }

        dispatch_async(self.syncQueue, ^{
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            for (OCTNgcHistoryServePacket *served in packets) {
                uint32_t delayMs = 50 + arc4random_uniform(51);
                usleep(delayMs * 1000);

                // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): an entry taken since the serve was
                // made keeps out what is left of the rows it keeps out.
                if (! [self servesPacket:served groupNumber:groupNumber]) {
                    continue;
                }

                self.sendPrivatePacketBlock(groupNumber, peerId, served.packet, NULL);
            }
        });
    });
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): whether a packet of a serve still goes, by the
/// entries held now (servesPacketBlock), asked on the main thread, where the moderation is read: at once there, else
/// waited for from the sync's queue. The main thread never waits for that queue (syncQueue), so this cannot deadlock,
/// as the hops of OCTNewMemberHistoryServer. A packet of no row is not asked of.
- (BOOL)servesPacket:(OCTNgcHistoryServePacket *)packet groupNumber:(uint32_t)groupNumber
{
    if (! packet.what) {
        return YES;
    }

    __block BOOL serves = YES;
    dispatch_block_t ask = ^{
        if (self.servesPacketBlock) {
            serves = self.servesPacketBlock(groupNumber, packet);
        }
    };

    if ([NSThread isMainThread]) {
        ask();
    }
    else {
        dispatch_sync(dispatch_get_main_queue(), ask);
    }

    return serves;
}

- (nullable NSData *)buildSyncPacketForMessage:(OCTMessageAbstract *)message groupNumber:(uint32_t)groupNumber
{
    return [self buildSyncPacketForMessage:message groupNumber:groupNumber signedTwin:NULL];
}

- (nullable NSData *)buildSyncPacketForMessage:(OCTMessageAbstract *)message
                                    groupNumber:(uint32_t)groupNumber
                                     signedTwin:(NSData **)signedTwin
{
    // Clear it up front so every early return below leaves the caller with "no twin" rather than
    // with whatever its variable happened to hold — a stale twin would be attached to the WRONG row.
    if (signedTwin != NULL) {
        *signedTwin = nil;
    }

    // KHANDAQ (audit): a private member-to-member message is stored in the GROUP chat and is only
    // separated from the timeline by this flag, so any selection that forgets it turns a 1:1 thread
    // into a group broadcast. Refuse here as well as in the query (OCTRealmManager), and before the
    // text/file split so the file payload of a private row cannot leave either.
    if (message.groupPrivateMessage) {
        return nil;
    }

    // KHANDAQ (audit): system lines (join/leave/create) are written locally by every client for
    // itself; serving ours would show up on peers as an ordinary message from us.
    if (message.groupSystemMessage) {
        return nil;
    }

    // KHANDAQ (0.2.56): nor a message still waiting in the outbox: it goes live, with its id, once somebody
    // is there (OCTRealmManager -groupHistorySyncPacketsForGroupNumber:packetFromMessage:).
    if (message.groupPendingSend) {
        return nil;
    }

    if (message.messageText) {
        return [self buildSyncMessagePacketForMessage:message groupNumber:groupNumber signedTwin:signedTwin];
    }

    if (message.messageFile) {
        // No signed form for files exists yet (§4 covers text only), so a file row travels unsigned
        // and *signedTwin stays nil — never a text twin left over from the previous row.
        return [self buildSyncFilePacketForMessage:message groupNumber:groupNumber];
    }

    return nil;
}

- (nullable NSData *)buildSyncMessagePacketForMessage:(OCTMessageAbstract *)message
                                          groupNumber:(uint32_t)groupNumber
                                           signedTwin:(NSData **)signedTwin
{
    OCTMessageText *messageText = message.messageText;

    if (! messageText || messageText.text.length == 0) {
        return nil;
    }

    // KHANDAQ (audit F-6): only a genuinely OUTGOING row may leave under OUR OWN key. A history-synced
    // row is someone else's message, and its groupSenderPeerId is 0 whenever the author was not in our
    // roster at insert time — offline, already left, or a pubkey an attacker made up. Claiming self
    // there re-broadcast that row to the whole group signed-by-implication as ours (the receivers drop
    // packets carrying their own key, so this was the ONLY way to forge a message as us).
    //
    // KHANDAQ (audit F-6, round 4): never re-serve a synced TEXT row at all. The only author identity we
    // keep for one is the VOLATILE groupSenderPeerId captured at insert time, and NGC re-issues peer ids
    // on leave/rejoin — so resolving it here could hand the row to the whole group under a DIFFERENT,
    // currently present member's key. That is an honest client minting exactly the forged attribution
    // this finding is about. We cannot verify the author of a second-hand text row, so we do not pass it
    // on; the peers that received the message live still serve it, which is where history comes from.
    uint32_t senderPeerId = message.groupSenderPeerId;

    if (message.groupHistorySync) {
        return nil;
    }

    // KHANDAQ (inbox #74, spec B2): nor a text of ours that the history brought back under a key we had in the group
    // before (OCTRealmManager -addGroupOwnRelayedMessageWithText:...): it went once, under that key, and it never goes
    // again. Served, it would go under the key we have now: a second message of ours, with an old id.
    if (senderPeerId == 0 && messageText.groupSenderPubkey.length > 0) {
        return nil;
    }

    // KHANDAQ (0.2.63): a member's text goes under the key frozen on its row when it came live
    // (groupTextSenderPubkeyToFreeze), as a file goes under its own (#170). The peer number on the row
    // is volatile: NGC gives a freed number to the next member who comes, so resolving it here served the text
    // of a member who had gone under the key of whoever holds that number now (in QA-Live of 0.2.63 the
    // founder came back with the old number of a member). Only a row with no key of its own goes by its
    // number: ours (0) under our key, one from before the freeze under the key of the number's holder.
    NSString *keptPubkeyHex = message.groupPrivatePeerPubkey;
    NSString *senderPubkeyHex = keptPubkeyHex.length > 0
        ? keptPubkeyHex.uppercaseString
        : (senderPeerId == 0 ? self.selfPublicKeyBlock(groupNumber) : self.peerPublicKeyBlock(groupNumber, senderPeerId));

    // A whole key or nothing: 32 bytes of it are copied into the packet.
    if (senderPubkeyHex.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE) {
        return nil;
    }

    NSString *peerName = messageText.groupPeerName.length > 0
        ? messageText.groupPeerName
        : [self peerNameForKeptPubkeyHex:keptPubkeyHex senderPeerId:senderPeerId groupNumber:groupNumber];

    // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 6): with the moment the row is dated by here, a
    // member's text that waited by when its 02 69 said it was written, as a file goes (01 03); ours and every other text
    // by dateInterval, as before. The signed twin takes the same time.
    return [self buildSyncMessagePacketForMessageText:messageText
                                       senderPubkeyHex:senderPubkeyHex
                                              peerName:peerName
                                         dateInterval:[message shownDateInterval]
                                          groupNumber:groupNumber
                                           signedTwin:signedTwin];
}

- (nullable NSData *)buildSyncMessagePacketForMessageText:(OCTMessageText *)messageText
                                           senderPubkeyHex:(NSString *)senderPubkeyHex
                                                  peerName:(NSString *)peerName
                                             dateInterval:(NSTimeInterval)dateInterval
                                              groupNumber:(uint32_t)groupNumber
                                               signedTwin:(NSData **)signedTwin
{
    // Read the body ONCE. Everything below — the bytes that go on the wire and the bytes that get
    // signed — comes from this one local, so the signature cannot end up covering a different string
    // than the one that was actually sent.
    NSString *text = messageText.text;
    NSData *textData = [text dataUsingEncoding:NSUTF8StringEncoding];

    if (! textData || textData.length == 0 || textData.length > 37000) {
        return nil;
    }

    size_t totalLength = kOCTNgcHistSyncMsgHeader + textData.length;

    if (totalLength > 40000) {
        return nil;
    }

    NSMutableData *packet = [NSMutableData dataWithLength:totalLength];
    uint8_t *bytes = packet.mutableBytes;

    memcpy(bytes, kOCTNgcHistMagic, kOCTNgcHistMagicLength);
    bytes[6] = kOCTNgcHistLayer;
    bytes[7] = kOCTNgcHistPktSyncMsg;

    uint32_t messageId = messageText.messageId;
    bytes[8] = (uint8_t)((messageId >> 24) & 0xFF);
    bytes[9] = (uint8_t)((messageId >> 16) & 0xFF);
    bytes[10] = (uint8_t)((messageId >> 8) & 0xFF);
    bytes[11] = (uint8_t)(messageId & 0xFF);

    uint8_t *senderKey = [OCTTox hexStringToBin:senderPubkeyHex];

    if (! senderKey) {
        return nil;
    }

    memcpy(bytes + 12, senderKey, MIN((size_t)32, TOX_GROUP_PEER_PUBLIC_KEY_SIZE));
    free(senderKey);

    uint32_t timestamp = (uint32_t)dateInterval;
    bytes[44] = (uint8_t)((timestamp >> 24) & 0xFF);
    bytes[45] = (uint8_t)((timestamp >> 16) & 0xFF);
    bytes[46] = (uint8_t)((timestamp >> 8) & 0xFF);
    bytes[47] = (uint8_t)(timestamp & 0xFF);

    [self writePaddedUTF8String:peerName
                         maxBytes:kOCTNgcHistMaxPeerNameBytes
                          atOffset:48
                         inBuffer:bytes];

    memcpy(bytes + kOCTNgcHistSyncMsgHeader, textData.bytes, textData.length);

    // KHANDAQ (external audit #2, finding 1, step 4): the signed twin is minted HERE, from the very
    // locals that were just serialised above — senderPubkeyHex, messageId, dateInterval, peerName,
    // text — and nowhere else. Resolving any of them a second time is the failure this placement
    // exists to prevent: the author goes through the volatile groupSenderPeerId (NGC re-issues peer
    // ids on leave/rejoin) and peerName through the live roster, so a second pass can legitimately
    // answer differently and we would be signing a row we never sent.
    //
    // The timestamp is handed over at FULL width on purpose. The packet above transmits only its low
    // four bytes; signing that truncation would produce a signature no other platform reconstructs.
    //
    // Only reached once the unsigned packet is complete, so signing can never suppress or alter the
    // copy that actually inserts the row on the far side.
    if (signedTwin != NULL && self.signedHistory) {
        *signedTwin = [self.signedHistory buildSignedTextForGroupNumber:groupNumber
                                                           authorPubHex:senderPubkeyHex
                                                              messageId:messageId
                                                              timestamp:(uint64_t)dateInterval
                                                               peerName:peerName
                                                                   text:text];

        // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 3): a member's text whose author's
        // signature this device kept (02 51) goes with the author's signed copy, made of that signature and the time it
        // carries, the same key, id, name and words as the packet above. Only a row of the author's we got live keeps one
        // (rule 2), and an edit of its words dropped it (-[OCTMessageAbstract applyEditWithText:editedAt:]).
        if (*signedTwin == nil && messageText.authorSig != nil) {
            *signedTwin = [self.signedHistory buildKeptSignedTextWithAuthorPubHex:senderPubkeyHex
                                                                        messageId:messageId
                                                                        timestamp:(uint64_t)messageText.authorSigTs
                                                                        signature:messageText.authorSig
                                                                         peerName:peerName
                                                                             text:text];
        }
    }

    return packet;
}

- (nullable NSData *)buildSyncFilePacketForMessage:(OCTMessageAbstract *)message
                                       groupNumber:(uint32_t)groupNumber
{
    OCTMessageFile *messageFile = message.messageFile;

    if (! messageFile || messageFile.fileType != OCTMessageFileTypeReady) {
        return nil;
    }

    if (messageFile.groupMsgIdHashHex.length == 0 || messageFile.fileSize == 0 || messageFile.fileSize > kOCTNgcHistMaxFilePayload) {
        return nil;
    }

    NSString *filePath = [messageFile filePath];

    if (filePath.length == 0) {
        return nil;
    }

    // KHANDAQ (task 18, I8): a file of the second space is read in memory.
    NSData *fileData = [OCTSpaceFiles dataOfFileAtPath:filePath];

    if (! fileData || fileData.length == 0 || fileData.length > kOCTNgcHistMaxFilePayload) {
        return nil;
    }

    // KHANDAQ (#170): attribute the served file to its REAL author. The old resolve went through the
    // VOLATILE groupSenderPeerId (NGC reuses peer ids across leave/rejoin), and any unresolved sender
    // (peerId 0 — e.g. a sync-inserted file whose author was offline at insert time) was served under
    // OUR OWN key. The receiver then saw a "new" message from us and stored a duplicate bubble.
    // Prefer the pubkey frozen at receipt (#82); claim self only for genuinely outgoing rows; if the
    // author cannot be determined reliably, do not serve the file at all.
    uint32_t senderPeerId = message.groupSenderPeerId;
    NSString *senderPubkeyHex = messageFile.groupSenderPubkey;

    // KHANDAQ (audit F-6, round 5): NEVER re-serve a second-hand file, matching the synced-TEXT rule
    // above and Android's was_synced skip. The author pubkey frozen on a synced row is an UNSIGNED claim
    // made by the peer that synced it to us; we cannot check it, so passing the file on would make us
    // corroborate that claim to the whole group (and bump the row's sync_confirmations on Android
    // receivers). Round 4 still served such a row while its claimed author was in the live peer list —
    // that tests presence, not authorship, and an attacker simply names a member who is present, so it
    // is gone. We only hand out history we received first-hand: live rows and our own.
    if (message.groupHistorySync) {
        return nil;
    }

    if (senderPubkeyHex.length == 0) {
        if (senderPeerId == 0) {
            // no frozen pubkey + peer id 0 => our own outgoing file
            senderPubkeyHex = self.selfPublicKeyBlock(groupNumber);
        }
        else {
            // legacy incoming row without frozen pubkey — best-effort volatile resolve
            senderPubkeyHex = self.peerPublicKeyBlock(groupNumber, senderPeerId);
        }
    }

    OCTLogInfo(@"NGC sync-file serve hash=%@ name=%@ senderPeerId=%u", messageFile.groupMsgIdHashHex, messageFile.fileName, senderPeerId);

    // KHANDAQ (0.2.63): a whole key or nothing: 32 bytes of it are copied into the packet.
    if (senderPubkeyHex.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE) {
        return nil;
    }

    size_t totalLength = kOCTNgcHistSyncFileHeader + fileData.length;

    if (totalLength > 40000) {
        return nil;
    }

    NSMutableData *packet = [NSMutableData dataWithLength:totalLength];
    uint8_t *bytes = packet.mutableBytes;

    memcpy(bytes, kOCTNgcHistMagic, kOCTNgcHistMagicLength);
    bytes[6] = kOCTNgcHistLayer;
    bytes[7] = kOCTNgcHistPktSyncFile;

    uint8_t *msgIdHash = [OCTTox hexStringToBin:messageFile.groupMsgIdHashHex];

    if (! msgIdHash) {
        return nil;
    }

    memcpy(bytes + 8, msgIdHash, MIN((size_t)32, 32));
    free(msgIdHash);

    uint8_t *senderKey = [OCTTox hexStringToBin:senderPubkeyHex];

    if (! senderKey) {
        return nil;
    }

    memcpy(bytes + 40, senderKey, MIN((size_t)32, TOX_GROUP_PEER_PUBLIC_KEY_SIZE));
    free(senderKey);

    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a member by when it said it was sent, as it is shown.
    uint32_t timestamp = (uint32_t)[message shownDateInterval];
    bytes[72] = (uint8_t)((timestamp >> 24) & 0xFF);
    bytes[73] = (uint8_t)((timestamp >> 16) & 0xFF);
    bytes[74] = (uint8_t)((timestamp >> 8) & 0xFF);
    bytes[75] = (uint8_t)(timestamp & 0xFF);

    NSData *peerName = [self fileAuthorNameOfMessage:message groupNumber:groupNumber];
    memcpy(bytes + 76, peerName.bytes, MIN(peerName.length, kOCTNgcHistMaxPeerNameBytes));

    // KHANDAQ (0.2.57): on whole characters, its extension kept (OCTToxFileNameBytes): cut in the middle of a letter,
    // the name did not read back as UTF-8 and came as "file".
    NSString *fileName = messageFile.fileName.length > 0 ? messageFile.fileName : @"file";
    NSData *fileNameBytes = OCTToxFileNameBytes(fileName);
    memcpy(bytes + 101, fileNameBytes.bytes, MIN(fileNameBytes.length, kOCTNgcHistMaxFilenameBytes));

    memcpy(bytes + kOCTNgcHistSyncFileHeader, fileData.bytes, fileData.length);

    return packet;
}

- (NSData *)fileAuthorNameOfMessage:(OCTMessageAbstract *)message groupNumber:(uint32_t)groupNumber
{
    OCTMessageFile *messageFile = message.messageFile;
    // KHANDAQ (0.2.63): under the name frozen on the row when it came (#82), as a text goes; it was the name of
    // whoever holds the row's peer number now, the author's own only until NGC gave that number to another.
    NSString *peerName = messageFile.groupPeerName.length > 0
        ? messageFile.groupPeerName
        : [self peerNameForKeptPubkeyHex:messageFile.groupSenderPubkey
                            senderPeerId:(uint32_t)message.groupSenderPeerId
                             groupNumber:groupNumber];
    NSMutableData *field = [NSMutableData dataWithLength:kOCTNgcHistMaxPeerNameBytes];
    [self writePaddedUTF8String:peerName maxBytes:kOCTNgcHistMaxPeerNameBytes atOffset:0 inBuffer:field.mutableBytes];
    const uint8_t *bytes = field.bytes;
    NSUInteger length = field.length;
    while (length > 0 && bytes[length - 1] == 0) {
        length--;
    }
    field.length = length;
    return field;
}

- (void)handleIncomingSyncMessageWithGroupNumber:(uint32_t)groupNumber
                                          peerId:(uint32_t)peerId
                                            data:(NSData *)data
{
    if (data.length <= kOCTNgcHistSyncMsgHeader) {
        return;
    }

    const uint8_t *bytes = data.bytes;
    NSString *senderPubkeyHex = [[OCTTox binToHexString:(uint8_t *)(bytes + 12) length:32] uppercaseString];

    if ([self isSelfPubkeyHex:senderPubkeyHex groupNumber:groupNumber]) {
        return;
    }

    uint32_t messageId = ((uint32_t)bytes[8] << 24) | ((uint32_t)bytes[9] << 16) | ((uint32_t)bytes[10] << 8) | (uint32_t)bytes[11];
    uint32_t timestamp = ((uint32_t)bytes[44] << 24) | ((uint32_t)bytes[45] << 16) | ((uint32_t)bytes[46] << 8) | (uint32_t)bytes[47];

    // KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 27): from the server of a new member's open session,
    // the session's window in place of the 200 minutes; any other row keeps them.
    const OCTNewMemberHistoryAccept window = [self sessionWindowForGroupNumber:groupNumber peerId:peerId timestamp:timestamp];
    const BOOL sessionRow = window == OCTNewMemberHistoryAcceptSession;
    // KHANDAQ (docs/NETWORK.md rule 74): in a private group, a row of its long catch-up, from a member it asked while
    // that is open, from its since on.
    const BOOL privateRow = ! sessionRow && window != OCTNewMemberHistoryAcceptDrop
        && [self takesPrivateRowInGroupNumber:groupNumber peerId:peerId timestamp:timestamp];
    // KHANDAQ (docs/NETWORK.md C6 rule 38): a row of the long catch-up, older than 200 minutes, is taken back to 24
    // hours and 5 minutes when its author's signed copy (02 02) verified before it, checked once its text is read.
    // KHANDAQ (rule 74): one of a private group only so, whatever its age.
    const BOOL catchUpRow = privateRow
        || (! sessionRow && [OCTNgcHistoryCatchUp ageOfRowAt:timestamp now:OCTNgcHistNow()]
            == OCTNgcHistoryCatchUpAgeProved);

    if (window == OCTNewMemberHistoryAcceptDrop
        || (! sessionRow && ! catchUpRow && ! [self isTimestampValid:timestamp])) {
        return;
    }

    // KHANDAQ (rule 38): in a group that is not public only a row of the open session is taken, and (rule 74) one of
    // the long catch-up of a private group.
    if (! sessionRow && ! privateRow && ! self.isPublicGroupBlock(groupNumber)) {
        return;
    }

    NSString *peerName = [self peerNameFromBytes:bytes + 48 length:kOCTNgcHistMaxPeerNameBytes];
    NSData *textData = [data subdataWithRange:NSMakeRange(kOCTNgcHistSyncMsgHeader, data.length - kOCTNgcHistSyncMsgHeader)];
    NSString *text = [[NSString alloc] initWithData:textData encoding:NSUTF8StringEncoding];

    if (text.length == 0 || textData.length > 37000) {
        return;
    }

    // KHANDAQ (docs/NETWORK.md C6 rule 38): a row of the long catch-up only with its author's signature.
    if (catchUpRow && ! [self isTextProvedInGroupNumber:groupNumber authorPubHex:senderPubkeyHex messageId:messageId
                                                    text:text]) {
        OCTLogInfo(@"histSync: a row older than 200 minutes that no signature proves, group %u msgid %u", groupNumber,
                   messageId);
        return;
    }

    // KHANDAQ (inbox #74): one of our own texts, under a key we had in the group before this join? Every join gives us
    // a new key, and the members hand our old texts back under the old one. Only the ledger of what we sent says a text
    // is ours, never the key (K-01: every member saw it); one of ours is stored as ours there, and the rest of this
    // handler is not for it. A text under a key of ours that the ledger does not hold goes on unproved: no receipt,
    // and never shown under that key (isGroupMessageAttributable).
    BOOL unproved = NO;
    if (self.ownRelayedTextBlock) {
        OCTNgcGroupHistSyncOwnText own = self.ownRelayedTextBlock(groupNumber, peerId, senderPubkeyHex, messageId, textData, text);

        if (own == OCTNgcGroupHistSyncOwnTextTaken) {
            return;
        }
        if (own == OCTNgcGroupHistSyncOwnTextUnproved) {
            unproved = YES;
        }
    }

    // KHANDAQ (external audit 2026-08-21, K-01) — the anti-downgrade gate.
    //
    // Offsets 12 and 48 of this packet are an author pubkey and a display name nobody signed; the
    // transport authenticates the SYNCING peer only. Signed history (0x02) fixes that for records
    // carrying a signature, but accepting the unsigned form unconditionally means an attacker simply
    // omits the signed twin. So once this author's key has been learned from a live announcement in
    // this group, an unsigned record claiming them is refused.
    //
    // It sits ABOVE the dedup, the insert and the delivery receipt on purpose. Receipting a forgery
    // tells the forger it landed, and the dedup path issues a receipt of its own.
    //
    // With signedHistory nil the behaviour is byte-for-byte what it was, so the whole rule stays
    // behind the single wiring point in OCTSubmanagerGroupsImpl.
    //
    // KHANDAQ (inbox #65, 29.11.2026): keep the row, withhold the name, as a 0x03 file record has
    // since the internal audit of 2026-08-22. Only an author signs its own rows, so the copy any
    // other member relays is unsigned, and refusing it lost the text for good for every author with
    // a fresh key: the signed copy comes only from the author's own peer, while both of us are in the
    // group within the 200 minutes a record lives. A member who had been away saw a reply quoting a
    // message that never reached them. The forgery K-01 is about, a third party claiming somebody
    // else's authorship, is answered where the row is rendered, as for files: a rejected row never
    // renders as its claimed author (OCTNgcHistoryDowngradeRendersAsClaimedAuthor, and iOS passes
    // syncerIsAuthor:NO), so it shows as of an author not confirmed until the author's signed copy
    // proves it (the verdict refresh). What the gate kept from such a row it still keeps: neither
    // the dedup's receipt nor the insert's goes out for a row nobody proved.
    //
    // KHANDAQ (K-01, inbox #72, 30.11.2026): nor for a row of an author whose key went stale
    // (AcceptKeyStale) that another member relays. The author may have lost the key, so the row is
    // kept, and it renders as of an author not confirmed (KQ-03): only a signature over the row or
    // the author relaying it proves the author, and the receipt told the author that a copy anybody
    // could have made had landed. Which member relayed it counts only once the author's peer is
    // known, so that half of the gate is asked below. The author's own relayed copy keeps both
    // receipts, as the transport proved who sent it, and since inbox #88 it names the row too
    // (authorRelayedTextBlock), as on Android (syncerIsAuthor). Android sends no receipt for a copy
    // another member relays either (#411, GroupTextReceipts.forHistoryCopy).
    BOOL hasDowngradeDecision = NO;
    OCTNgcDowngradeDecision decision = OCTNgcDowngradeDecisionAcceptLegacy;
    if (self.signedHistory) {
        decision = [self.signedHistory downgradeDecisionForGroupNumber:groupNumber
                                                          authorPubHex:senderPubkeyHex
                                                             messageId:messageId
                                                                  text:text];
        hasDowngradeDecision = YES;
        if (decision == OCTNgcDowngradeDecisionAcceptVerified && privateRow) {
            // KHANDAQ (docs/NETWORK.md rule 74): taken, stored or already here, it keeps the member's catch-up open 60
            // s more, and the first ends the catch-up.
            [self.catchUp privateRowCameInGroupNumber:groupNumber from:self.peerPublicKeyBlock(groupNumber, peerId)];
        }
        else if (decision == OCTNgcDowngradeDecisionAcceptVerified) {
            // KHANDAQ (docs/NETWORK.md C6 rule 35): older than 130 minutes, stored or already here, it answers the
            // catch-up that asked the member who served it.
            [self catchUpRowCameInGroupNumber:groupNumber peerId:peerId timestamp:timestamp];
        }
        if (decision == OCTNgcDowngradeDecisionReject) {
            OCTLogInfo(@"histSync: unsigned history for an author that signs will not be attributed, "
                       @"group %u msgid %u", groupNumber, messageId);
            unproved = YES;
        }
    }

    uint32_t senderPeerId = self.peerIdForPublicKeyBlock(groupNumber, senderPubkeyHex);

    if (senderPeerId > 0 && self.isBlockedPeerBlock(groupNumber, senderPeerId)) {
        return;
    }

    // The second half of the gate (K-01, inbox #72): this copy is the author's own only when the
    // member who served it is the author's peer. An author not in the group (0) relayed nothing, and
    // toxcore's peer ids are arbitrary values, 0 among them. A rejected row stayed unproved above,
    // whoever relayed it.
    const BOOL syncerIsAuthor = senderPeerId > 0 && senderPeerId == peerId;

    if (hasDowngradeDecision && ! OCTNgcHistoryDowngradeRendersAsClaimedAuthor(decision, syncerIsAuthor)) {
        unproved = YES;
    }

    OCTChat *chat = self.chatForGroupBlock(groupNumber, YES);

    if (! chat) {
        return;
    }

    if (self.messageExistsBlock(chat, messageId, senderPeerId, senderPubkeyHex, peerName, text, (NSTimeInterval)timestamp)) {
        if (self.deliveryReceiptBlock && ! unproved) {
            self.deliveryReceiptBlock(chat, messageId, peerId);
        }
        // KHANDAQ (inbox #88): the author's own copy of a row another member relayed first names it where it stands.
        if (syncerIsAuthor && self.authorRelayedTextBlock) {
            self.authorRelayedTextBlock(chat, messageId, text, senderPubkeyHex);
        }
        return;
    }

    // KHANDAQ (inbox #137, rule 30): a row of a session is bounded by its session, not by the budget of the run.
    if (sessionRow ? ! [self.sessionWindow sessionWindowFitsInGroupNumber:groupNumber bytes:textData.length]
                   : ! [self budgetFitsGroupNumber:groupNumber addingBytes:text.length]) {
        return;
    }

    // KHANDAQ (task 31, version 2.1): the member whose serve brings this row, the only one whose relayed end names it.
    if (self.servedRowBlock) {
        self.servedRowBlock(chat, groupNumber, peerId, senderPubkeyHex, messageId, nil);
    }

    // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11 rule 5): the row keeps who relayed it, the member
    // toxcore names as the sender of this packet.
    OCTMessageAbstract *storedText = self.insertSyncedMessageBlock(chat,
                                                                   text,
                                                                   OCTToxMessageTypeNormal,
                                                                   senderPeerId,
                                                                   peerName,
                                                                   senderPubkeyHex,
                                                                   messageId,
                                                                   (NSTimeInterval)timestamp,
                                                                   self.peerPublicKeyBlock(groupNumber, peerId));
    if (sessionRow) {
        if (storedText) {
            [self.sessionWindow sessionWindowStored:storedText
                                             inChat:chat
                                        groupNumber:groupNumber
                                             peerId:peerId
                                          timestamp:timestamp
                                              bytes:textData.length];
        }
    }
    else {
        [self budgetRecordGroupNumber:groupNumber bytes:text.length];
    }

    // KHANDAQ (inbox #88): asked of the row just stored, so it keeps its author's name when the gate would decide
    // otherwise later: it asks again on every draw, and a key learned after this copy came turns Legacy into Reject.
    if (syncerIsAuthor && self.authorRelayedTextBlock) {
        self.authorRelayedTextBlock(chat, messageId, text, senderPubkeyHex);
    }

    // KHANDAQ (inbox #137, rule 29): a row of a session sends no receipt to anyone.
    if (senderPeerId > 0 && ! unproved && ! sessionRow) {
        [self sendDeliveryReceiptWithGroupNumber:groupNumber peerId:senderPeerId messageId:messageId];
    }
}

- (void)handleIncomingSyncFileWithGroupNumber:(uint32_t)groupNumber
                                       peerId:(uint32_t)peerId
                                         data:(NSData *)data
{
    if (data.length <= kOCTNgcHistSyncFileHeader) {
        return;
    }

    const uint8_t *bytes = data.bytes;
    NSString *msgIdHashHex = [[OCTTox binToHexString:(uint8_t *)(bytes + 8) length:32] uppercaseString];
    NSString *senderPubkeyHex = [[OCTTox binToHexString:(uint8_t *)(bytes + 40) length:32] uppercaseString];
    uint32_t timestamp = ((uint32_t)bytes[72] << 24) | ((uint32_t)bytes[73] << 16) | ((uint32_t)bytes[74] << 8) | (uint32_t)bytes[75];

    // KHANDAQ (inbox #137, rule 27): the window of a new member's open session, as for a text record.
    const OCTNewMemberHistoryAccept window = [self sessionWindowForGroupNumber:groupNumber peerId:peerId timestamp:timestamp];
    const BOOL sessionRow = window == OCTNewMemberHistoryAcceptSession;

    if (window == OCTNewMemberHistoryAcceptDrop || (! sessionRow && ! [self isTimestampValid:timestamp])) {
        return;
    }

    // KHANDAQ (rule 38): as for a text record.
    if (! sessionRow && ! self.isPublicGroupBlock(groupNumber)) {
        return;
    }

    NSString *peerName = [self peerNameFromBytes:bytes + 76 length:kOCTNgcHistMaxPeerNameBytes];
    NSString *fileName = [self peerNameFromBytes:bytes + 101 length:kOCTNgcHistMaxFilenameBytes];

    if ([fileName isEqualToString:@"peer"]) {
        fileName = @"file";
    }

    NSData *fileData = [data subdataWithRange:NSMakeRange(kOCTNgcHistSyncFileHeader, data.length - kOCTNgcHistSyncFileHeader)];

    if (fileData.length == 0 || fileData.length > kOCTNgcHistMaxFilePayload) {
        return;
    }

    [self storeSyncedFileWithGroupNumber:groupNumber
                                  peerId:peerId
                         senderPubkeyHex:senderPubkeyHex
                               timestamp:timestamp
                                peerName:peerName
                                fileName:fileName
                            msgIdHashHex:msgIdHashHex
                                fileData:fileData
                              sessionRow:sessionRow
                              recordFill:OCTNgcHistRecordFillBytes];
}

- (nullable OCTMessageAbstract *)storeNewMemberFileWithGroupNumber:(uint32_t)groupNumber
                                                            peerId:(uint32_t)peerId
                                                   senderPubkeyHex:(NSString *)senderPubkeyHex
                                                         timestamp:(uint64_t)timestamp
                                                          peerName:(nullable NSString *)peerName
                                                          fileName:(NSString *)fileName
                                                      msgIdHashHex:(NSString *)msgIdHashHex
                                                          fileData:(NSData *)fileData
{
    return [self storeNewMemberFileWithGroupNumber:groupNumber
                                            peerId:peerId
                                   senderPubkeyHex:senderPubkeyHex
                                         timestamp:timestamp
                                          peerName:peerName
                                          fileName:fileName
                                      msgIdHashHex:msgIdHashHex
                                          fileData:fileData
                                           preview:NO];
}

- (nullable OCTMessageAbstract *)storeNewMemberFileWithGroupNumber:(uint32_t)groupNumber
                                                            peerId:(uint32_t)peerId
                                                   senderPubkeyHex:(NSString *)senderPubkeyHex
                                                         timestamp:(uint64_t)timestamp
                                                          peerName:(nullable NSString *)peerName
                                                          fileName:(NSString *)fileName
                                                      msgIdHashHex:(NSString *)msgIdHashHex
                                                          fileData:(NSData *)fileData
                                                           preview:(BOOL)preview
{
    if (senderPubkeyHex.length != 64 || msgIdHashHex.length != 64 || fileName.length == 0 || fileData.length == 0) {
        return nil;
    }

    // The name as a field of `01 03` reads (peerNameFromBytes): a letter cut at the end of the field dropped, "peer" for
    // none.
    NSString *name = peerName ?: @"";
    while ([name hasSuffix:@"\uFFFD"]) {
        name = [name substringToIndex:name.length - 1];
    }

    return [self storeSyncedFileWithGroupNumber:groupNumber
                                         peerId:peerId
                                senderPubkeyHex:senderPubkeyHex.uppercaseString
                                      timestamp:timestamp
                                       peerName:name.length > 0 ? name : @"peer"
                                       fileName:fileName
                                   msgIdHashHex:msgIdHashHex.uppercaseString
                                       fileData:fileData
                                     sessionRow:YES
                                     recordFill:preview ? OCTNgcHistRecordFillPreview : OCTNgcHistRecordFillNone];
}

/**
 * A file record of the history, whole: stored as relayed under its author, once. `sessionRow` (inbox #137): a row of a
 * new member's open session, bounded by its session, not by the budget of the run, and read once it is stored.
 * `recordFill` (GRP-28): what it does to the row a record of its file made, which it fills in place of a row of its own.
 */
- (nullable OCTMessageAbstract *)storeSyncedFileWithGroupNumber:(uint32_t)groupNumber
                                                         peerId:(uint32_t)peerId
                                                senderPubkeyHex:(NSString *)senderPubkeyHex
                                                      timestamp:(uint64_t)timestamp
                                                       peerName:(NSString *)peerName
                                                       fileName:(NSString *)fileName
                                                   msgIdHashHex:(NSString *)msgIdHashHex
                                                       fileData:(NSData *)fileData
                                                     sessionRow:(BOOL)sessionRow
                                                     recordFill:(OCTNgcHistRecordFill)recordFill
{
    if ([self isSelfPubkeyHex:senderPubkeyHex groupNumber:groupNumber]) {
        return nil;
    }

    // KHANDAQ (audit round 3, F-03): the anti-downgrade gate, which guarded only the TEXT half.
    //
    // This handler read the claimed author out of offset 40 and walked straight to the insert, so the
    // exact claim refused outright as text ("this author, whose signing key we learned from a live
    // announcement, sent this") was accepted without question as a FILE — a row under that author's
    // pubkey, up to ~36 KiB into the encrypted store, and a notification. The Android twin had the
    // same hole; both are closed in the same change.
    //
    // A file record has no signed form to compare against, which is why this asks the unsignable
    // variant of the question rather than passing a text nobody sent. Above the dedup and the insert,
    // for the same reason the text gate is.
    // KHANDAQ (internal audit 2026-08-22): keep the row, withhold the name. Do not drop it.
    //
    // A 0x03 record can never be signed, so this decision was Reject for every author with a fresh
    // key — every up-to-date member of the group. Dropping meant a photo posted by a current client
    // never reached anyone who had been offline, and nothing reported it. The forgery this gate is
    // about is a third party claiming somebody else's authorship, and that is answered where the row
    // is rendered: OCTNgcHistoryDowngradeRendersAsClaimedAuthor now says NO for a rejected row as
    // well, and iOS always passes syncerIsAuthor:NO, so such a row is shown as relayed content of
    // unknown authorship rather than as the person it names, unless the author's own peer served
    // the copy that made it (inbox #88, authorRelayedFileBlock below).
    if (self.signedHistory) {
        OCTNgcDowngradeDecision fileDecision =
            [self.signedHistory downgradeDecisionForUnsignableRecordInGroupNumber:groupNumber
                                                                    authorPubHex:senderPubkeyHex];
        if (fileDecision == OCTNgcDowngradeDecisionReject) {
            OCTLogInfo(@"histSync: FILE history from an author that signs will not be attributed, "
                       @"group %u", groupNumber);
        }
    }

    OCTChat *chat = self.chatForGroupBlock(groupNumber, YES);

    if (! chat) {
        return nil;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): a file the group's moderation keeps out keeps nothing, the row
    // of a record that waits for its bytes included: it goes as a file deleted here goes (fileExistsBlock).
    if (self.fileKeptOutBlock && self.fileKeptOutBlock(chat, senderPubkeyHex, msgIdHashHex, timestamp)) {
        if (self.fileSyncConfirmationBlock) {
            self.fileSyncConfirmationBlock(chat, msgIdHashHex, peerId);
        }
        return nil;
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the row the record of this file made, when
    // it waits for these bytes, takes them; either way no second row of the file is made (below).
    OCTMessageAbstract *recordRow = [self fillRecordRowInChat:chat
                                                  groupNumber:groupNumber
                                                       peerId:peerId
                                              senderPubkeyHex:senderPubkeyHex
                                                    timestamp:timestamp
                                                 msgIdHashHex:msgIdHashHex
                                                     fileData:fileData
                                                   sessionRow:sessionRow
                                                   recordFill:recordFill];
    if (recordRow) {
        return recordRow;
    }

    if (self.fileExistsBlock(chat, msgIdHashHex)) {
        if (self.fileSyncConfirmationBlock) {
            self.fileSyncConfirmationBlock(chat, msgIdHashHex, peerId);
        }
        return nil;
    }

    NSString *directory = self.incomingFilesDirectoryBlock(groupNumber);

    if (directory.length == 0) {
        return nil;
    }

    // Before the write, not after: the disk cost is the point of the budget, and a file written and
    // then rejected has already been paid for.
    if (sessionRow ? ! [self.sessionWindow sessionWindowFitsInGroupNumber:groupNumber bytes:fileData.length]
                   : ! [self budgetFitsGroupNumber:groupNumber addingBytes:fileData.length]) {
        return nil;
    }

    // KHANDAQ (0.2.57): never a hidden name, never the name of a file a message of the group still names.
    NSSet<NSString *> *namesInUse = self.incomingFileNamesInUseBlock ? self.incomingFileNamesInUseBlock(groupNumber) : nil;
    NSString *filePath = [OCTFileTools createNewGroupFilePathInDirectory:directory fileName:fileName namesInUse:namesInUse];

    if (! [fileData writeToFile:filePath atomically:YES]) {
        return nil;
    }
    // KHANDAQ (task 18, I8; docs/DESIGN-spaces.md F12): in the open second space it is kept sealed.
    if ([OCTSpaceFiles isInSpace:filePath] && ! [OCTSpaceFiles sealInPlace:filePath]) {
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        return nil;
    }

    uint32_t senderPeerId = self.peerIdForPublicKeyBlock(groupNumber, senderPubkeyHex);

    if (senderPeerId > 0 && self.isBlockedPeerBlock(groupNumber, senderPeerId)) {
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        return nil;
    }

    NSString *fileUTI = self.fileUTIBlock(fileName);

    // KHANDAQ (task 31, version 2.1): as for a text, the member whose serve brings this file.
    if (self.servedRowBlock) {
        self.servedRowBlock(chat, groupNumber, peerId, senderPubkeyHex, 0, msgIdHashHex);
    }

    // KHANDAQ (GRP-27, section 11 rule 5): who relayed it, as for a text.
    OCTMessageAbstract *stored = self.insertSyncedFileBlock(chat,
                                                            fileName,
                                                            filePath,
                                                            (uint64_t)fileData.length,
                                                            fileUTI,
                                                            senderPeerId,
                                                            peerName,
                                                            senderPubkeyHex,
                                                            msgIdHashHex,
                                                            (NSTimeInterval)timestamp,
                                                            self.peerPublicKeyBlock(groupNumber, peerId));
    if (sessionRow) {
        if (stored) {
            [self.sessionWindow sessionWindowStored:stored
                                             inChat:chat
                                        groupNumber:groupNumber
                                             peerId:peerId
                                          timestamp:timestamp
                                              bytes:fileData.length];
        }
    }
    else {
        [self budgetRecordGroupNumber:groupNumber bytes:fileData.length];
    }

    // KHANDAQ (inbox #88, K-01): the row the author's own peer served names its author, as on Android, where the file
    // gate above withholds the name of a member who signs from every other copy. An author not in the group (0)
    // relayed nothing.
    if (stored && senderPeerId > 0 && senderPeerId == peerId && self.authorRelayedFileBlock) {
        self.authorRelayedFileBlock(chat, stored);
    }

    return stored;
}

#pragma mark - KHANDAQ (GRP-28) the record of a file (DESIGN-ngc-signed-history-sync.md section 12)

/// Whether a record is within the time a row of the history is taken in (rule 5): at most 200 minutes old and 5 minutes
/// ahead, in the 8 bytes it says its time in.
static BOOL OCTNgcHistRecordInWindow(uint64_t timestamp, uint64_t now)
{
    return timestamp <= now + 60 * 5 && timestamp + 60 * 200 >= now;
}

/// A record of a file (02 53) from `peerId` (rule 5): read and checked here as a row of the history is, then taken by
/// takeFileRecordBlock; its tail is charged to the budget of the run when it stored a row.
- (void)handleIncomingFileRecordWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId data:(NSData *)data
{
    OCTNgcGroupHistSyncTakeFileRecordBlock take = self.takeFileRecordBlock;
    OCTGroupFileRecordPacket *record = take ? [OCTGroupFileRecord readPacket:data] : nil;

    if (! record) {
        return;
    }

    uint32_t selfPeerId = self.selfPeerIdBlock(groupNumber);

    if (selfPeerId > 0 && peerId == selfPeerId) {
        return;
    }

    // Our own files are here, and no file of v1 has such a size.
    if ([self isSelfPubkeyHex:record.authorKeyHex groupNumber:groupNumber] || ! [OCTGroupFileRecord takesSize:record.size]) {
        return;
    }

    // An author blocked here brings nothing through the history, as a 01 03 of theirs does not.
    uint32_t authorPeerId = self.peerIdForPublicKeyBlock(groupNumber, record.authorKeyHex);

    if (authorPeerId > 0 && self.isBlockedPeerBlock(groupNumber, authorPeerId)) {
        return;
    }

    // As a row of the history (rules 27 and 38 of docs/DESIGN-history-new-members.md): the window of a new member's
    // open session from its server, at most 64 records a session; else the 200 minutes of a public group.
    const OCTNewMemberHistoryAccept window = [self sessionWindowForGroupNumber:groupNumber
                                                                        peerId:peerId
                                                                     timestamp:record.timestamp];
    const BOOL sessionRow = window == OCTNewMemberHistoryAcceptSession;
    const uint64_t now = (uint64_t)MAX(0.0, [[NSDate date] timeIntervalSince1970]);
    // KHANDAQ (GRP-28, docs/NETWORK.md rule 74): in a private group, a record of its long catch-up, from a member it
    // asked while that is open, from its since on, as a 01 02 of it is.
    const BOOL privateRow = ! sessionRow && window != OCTNewMemberHistoryAcceptDrop
        && [self takesPrivateRowInGroupNumber:groupNumber peerId:peerId timestamp:record.timestamp];
    // KHANDAQ (docs/NETWORK.md C6 rule 38): a record of the long catch-up, older than 200 minutes, is taken back to 24
    // hours and 5 minutes when it is signed and its signature verifies with the key this device learned for its author.
    // KHANDAQ (GRP-28, rule 74): one of a private group only so, whatever its age.
    const BOOL catchUpRow = privateRow
        || (! sessionRow && [OCTNgcHistoryCatchUp ageOfRowAt:record.timestamp now:now]
            == OCTNgcHistoryCatchUpAgeProved);

    if (window == OCTNewMemberHistoryAcceptDrop
        || (! sessionRow && ! catchUpRow && ! OCTNgcHistRecordInWindow(record.timestamp, now))) {
        return;
    }

    // KHANDAQ (rule 38): in a group that is not public only a record of the open session is taken, and (rule 74) one
    // of the long catch-up of a private group.
    if (! sessionRow && ! privateRow && ! self.isPublicGroupBlock(groupNumber)) {
        return;
    }

    // KHANDAQ (docs/NETWORK.md C6 rule 35): one older than 130 minutes that verifies, stored or already here, answers
    // the catch-up that asked the member who served it.
    const BOOL answers = [OCTNgcHistoryCatchUp rowAnswersCatchUpAt:record.timestamp now:now];
    const BOOL proved = (catchUpRow || answers)
        && [self.signedHistory proofOfFileRecord:record groupNumber:groupNumber] == OCTGroupFileRecordProofProved;

    if (catchUpRow && ! proved) {
        return;
    }

    if (sessionRow && ! [self sessionTakesRecordInGroupNumber:groupNumber peerId:peerId]) {
        return;
    }

    if (proved && privateRow) {
        // KHANDAQ (GRP-28, rule 74): taken, stored or already here, it keeps the member's catch-up open 60 s more, and
        // the first ends the catch-up, as a 01 02 of it does.
        [self.catchUp privateRowCameInGroupNumber:groupNumber from:self.peerPublicKeyBlock(groupNumber, peerId)];
    }
    else if (proved) {
        [self catchUpRowCameInGroupNumber:groupNumber peerId:peerId timestamp:record.timestamp];
    }

    const BOOL fits = sessionRow || [self budgetFitsGroupNumber:groupNumber addingBytes:record.tail.length];
    NSString *peerName = record.authorName.length > 0
        ? [self peerNameFromBytes:record.authorName.bytes length:record.authorName.length]
        : @"peer";
    const OCTNgcGroupHistSyncRecord came = take(groupNumber, peerId, record, peerName, sessionRow, fits);

    if (came == OCTNgcGroupHistSyncRecordStored && ! sessionRow) {
        [self budgetRecordGroupNumber:groupNumber bytes:record.tail.length];
    }

    OCTLogInfo(@"histSync: record %@ signed=%d withheld=%d tail=%lu: %ld", [record.fileIdHex substringToIndex:8],
               record.isSigned, record.withheld, (unsigned long)record.tail.length, (long)came);
}

/// Whether the open session of the group takes one more record from `peerId` (rule 4): at most 64 a session.
- (BOOL)sessionTakesRecordInGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    id<OCTNgcGroupHistSyncSessionWindow> window = self.sessionWindow;

    return ! [window respondsToSelector:@selector(sessionWindowTakesRecordInGroupNumber:peerId:)]
        || [window sessionWindowTakesRecordInGroupNumber:groupNumber peerId:peerId];
}

/**
 * The row the record of the file `msgIdHashHex` made, filled with `fileData` when it waits for them (rule 5): the bytes
 * of a 01 03, under the budget of the run or of the new member's session, or the picture of a session's preview. Written
 * under the name the row has, in the group's folder, as the file of a 01 03 is. Nil when no such row takes them.
 */
- (nullable OCTMessageAbstract *)fillRecordRowInChat:(OCTChat *)chat
                                         groupNumber:(uint32_t)groupNumber
                                              peerId:(uint32_t)peerId
                                     senderPubkeyHex:(NSString *)senderPubkeyHex
                                           timestamp:(uint64_t)timestamp
                                        msgIdHashHex:(NSString *)msgIdHashHex
                                            fileData:(NSData *)fileData
                                          sessionRow:(BOOL)sessionRow
                                          recordFill:(OCTNgcHistRecordFill)recordFill
{
    const BOOL preview = recordFill == OCTNgcHistRecordFillPreview;

    if (recordFill == OCTNgcHistRecordFillNone || ! self.recordRowBlock || ! self.fillRecordRowBlock) {
        return nil;
    }

    // An author blocked here brings no bytes into it, as a 01 03 of theirs makes no row.
    uint32_t authorPeerId = self.peerIdForPublicKeyBlock(groupNumber, senderPubkeyHex);

    if (authorPeerId > 0 && self.isBlockedPeerBlock(groupNumber, authorPeerId)) {
        return nil;
    }

    OCTMessageAbstract *row = self.recordRowBlock(chat, groupNumber, peerId, senderPubkeyHex, msgIdHashHex, fileData,
                                                  preview);
    NSString *fileName = row.messageFile.fileName;
    NSString *directory = row ? self.incomingFilesDirectoryBlock(groupNumber) : nil;

    if (fileName.length == 0 || directory.length == 0) {
        return nil;
    }

    // Before the write, as for a row of its own: a row of the session or of the run.
    if (sessionRow ? ! [self.sessionWindow sessionWindowFitsInGroupNumber:groupNumber bytes:fileData.length]
                   : ! [self budgetFitsGroupNumber:groupNumber addingBytes:fileData.length]) {
        return nil;
    }

    NSSet<NSString *> *namesInUse = self.incomingFileNamesInUseBlock ? self.incomingFileNamesInUseBlock(groupNumber) : nil;
    NSString *filePath = [OCTFileTools createNewGroupFilePathInDirectory:directory fileName:fileName namesInUse:namesInUse];

    if (! [fileData writeToFile:filePath atomically:YES]) {
        return nil;
    }

    if (([OCTSpaceFiles isInSpace:filePath] && ! [OCTSpaceFiles sealInPlace:filePath])
        || ! self.fillRecordRowBlock(row, groupNumber, peerId, filePath, fileData, preview)) {
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        return nil;
    }

    if (sessionRow) {
        [self.sessionWindow sessionWindowStored:row
                                         inChat:chat
                                    groupNumber:groupNumber
                                         peerId:peerId
                                      timestamp:timestamp
                                          bytes:fileData.length];
    }
    else {
        [self budgetRecordGroupNumber:groupNumber bytes:fileData.length];
    }

    return row;
}

/// KHANDAQ (rule 38): whether a row of the history sync from `peerId` is taken in the group at all: in a public group,
/// or from the server of the open session within its window. KHANDAQ (docs/NETWORK.md rule 74): or, in a private group,
/// from a member its long catch-up asked, within that member's window (a 02 02; its 01 02 asks the same).
- (BOOL)takesHistoryRowInGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId timestamp:(uint64_t)timestamp
{
    if (self.isPublicGroupBlock(groupNumber)) {
        return YES;
    }

    if ([self takesPrivateRowInGroupNumber:groupNumber peerId:peerId timestamp:timestamp]) {
        return YES;
    }

    return [self sessionWindowForGroupNumber:groupNumber peerId:peerId timestamp:timestamp] == OCTNewMemberHistoryAcceptSession;
}

/// KHANDAQ (inbox #137): what the open session of the group says of a row from `peerId`; Today without one.
- (OCTNewMemberHistoryAccept)sessionWindowForGroupNumber:(uint32_t)groupNumber
                                                    peerId:(uint32_t)peerId
                                                 timestamp:(uint64_t)timestamp
{
    id<OCTNgcGroupHistSyncSessionWindow> window = self.sessionWindow;

    return window ? [window sessionWindowAcceptInGroupNumber:groupNumber peerId:peerId timestamp:timestamp]
                  : OCTNewMemberHistoryAcceptToday;
}

- (void)handleIncomingDeliveryReceiptWithGroupNumber:(uint32_t)groupNumber
                                              peerId:(uint32_t)peerId
                                                data:(NSData *)data
{
    if (data.length < 12) {
        return;
    }

    const uint8_t *bytes = data.bytes;
    uint32_t messageId = ((uint32_t)bytes[8] << 24) | ((uint32_t)bytes[9] << 16) | ((uint32_t)bytes[10] << 8) | (uint32_t)bytes[11];
    OCTChat *chat = self.chatForGroupBlock(groupNumber, NO);

    if (! chat) {
        return;
    }

    if (self.deliveryReceiptBlock) {
        self.deliveryReceiptBlock(chat, messageId, peerId);
    }

    OCTLogInfo(@"NGC group delivery ack group=%u peer=%u messageId=%u", groupNumber, peerId, messageId);
}

- (void)sendDeliveryReceiptWithGroupNumber:(uint32_t)groupNumber
                                    peerId:(uint32_t)peerId
                                 messageId:(uint32_t)messageId
{
    __weak typeof(self) weakSelf = self;

    dispatch_async(self.syncQueue, ^{
        usleep(200 * 1000);

        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        uint8_t bytes[12];
        memcpy(bytes, kOCTNgcHistMagic, kOCTNgcHistMagicLength);
        bytes[6] = kOCTNgcHistLayer;
        bytes[7] = kOCTNgcHistPktDeliveryReceipt;
        bytes[8] = (uint8_t)((messageId >> 24) & 0xFF);
        bytes[9] = (uint8_t)((messageId >> 16) & 0xFF);
        bytes[10] = (uint8_t)((messageId >> 8) & 0xFF);
        bytes[11] = (uint8_t)(messageId & 0xFF);

        NSData *packet = [NSData dataWithBytes:bytes length:sizeof(bytes)];
        self.sendPrivatePacketBlock(groupNumber, peerId, packet, NULL);
    });
}

- (NSString *)peerNameForSenderPeerId:(uint32_t)senderPeerId groupNumber:(uint32_t)groupNumber
{
    if (senderPeerId == 0) {
        return self.defaultPeerNameBlock ? self.defaultPeerNameBlock() : @"peer";
    }

    NSString *name = self.peerNameForPeerIdBlock(groupNumber, senderPeerId);

    return name.length > 0 ? name : @"peer";
}

/**
 * KHANDAQ (0.2.63): the name an entry of the history goes under when its row kept no name. An entry that kept
 * its author's key goes by that key: the name the author has now while in the group, "peer" when not (the
 * lookup answers 0 then, and 0 alone would name us). The peer number on the row names whoever NGC gave it to
 * since the entry came, so only a row with no key of its own goes by it: ours (0), and one from before the
 * key was frozen.
 */
- (NSString *)peerNameForKeptPubkeyHex:(nullable NSString *)keptPubkeyHex
                          senderPeerId:(uint32_t)senderPeerId
                           groupNumber:(uint32_t)groupNumber
{
    if (keptPubkeyHex.length == 0) {
        return [self peerNameForSenderPeerId:senderPeerId groupNumber:groupNumber];
    }

    uint32_t peerIdNow = self.peerIdForPublicKeyBlock ? self.peerIdForPublicKeyBlock(groupNumber, keptPubkeyHex.uppercaseString) : 0;
    NSString *name = peerIdNow != 0 ? self.peerNameForPeerIdBlock(groupNumber, peerIdNow) : nil;

    return name.length > 0 ? name : @"peer";
}

- (BOOL)isSelfPubkeyHex:(NSString *)pubkeyHex groupNumber:(uint32_t)groupNumber
{
    NSString *selfPubkeyHex = [[self.selfPublicKeyBlock(groupNumber) uppercaseString] copy];

    return selfPubkeyHex.length > 0 && [pubkeyHex isEqualToString:selfPubkeyHex];
}

- (void)writePaddedUTF8String:(NSString *)string
                      maxBytes:(size_t)maxBytes
                       atOffset:(size_t)offset
                      inBuffer:(uint8_t *)bytes
{
    NSData *data = [string dataUsingEncoding:NSUTF8StringEncoding];
    // KHANDAQ (names, docs/NAMES.md §9, finding X-4): cut on a character's boundary. A raw cut at 25 bytes left the
    // first bytes of a letter, and the receiver lost the whole name for them.
    size_t length = data.length > maxBytes ? [OCTTox utf8LengthOfMessage:string fittingLength:maxBytes] : data.length;

    if (length > 0) {
        memcpy(bytes + offset, data.bytes, length);
    }
}

/**
 * KHANDAQ (names, docs/NAMES.md §9, finding X-4): the name in a field of `length` bytes: up to the first NUL, which is
 * padding, every byte of a full field; a letter an older sender cut at the end dropped, any other invalid byte U+FFFD
 * (the app cleans the name before it shows it). A name of one invalid byte came as nil and the row went under "peer".
 */
- (NSString *)peerNameFromBytes:(const uint8_t *)bytes length:(size_t)length
{
    const uint8_t *nul = memchr(bytes, 0, length);
    size_t end = nul ? (size_t)(nul - bytes) : length;
    end = OCTNgcHistLengthWithoutCutLetter(bytes, end);

    if (end == 0) {
        return @"peer";
    }

    NSString *name = OCTToxStringFromUTF8BytesLossy(bytes, end);

    return name.length > 0 ? name : @"peer";
}

/** `length` less the first bytes of a letter the field ends in: a lead byte whose continuation bytes are cut off. */
static size_t OCTNgcHistLengthWithoutCutLetter(const uint8_t *bytes, size_t length)
{
    size_t start = length;
    size_t continuations = 0;

    while (start > 0 && continuations < 3 && (bytes[start - 1] & 0xC0) == 0x80) {
        start--;
        continuations++;
    }

    if (start == 0) {
        return length;
    }

    uint8_t lead = bytes[start - 1];
    size_t needed = (lead >= 0xC2 && lead <= 0xDF) ? 1 : (lead >= 0xE0 && lead <= 0xEF) ? 2 : (lead >= 0xF0 && lead <= 0xF4) ? 3 : 0;

    return (needed > continuations) ? start - 1 : length;
}

@end
