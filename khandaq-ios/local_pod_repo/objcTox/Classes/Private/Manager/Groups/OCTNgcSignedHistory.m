// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcSignedHistory.h"
#import "OCTGroupFileSignature.h"
#import "OCTGroupWholeMap.h"
#import "OCTNgcHistSig.h"
#import "OCTNgcHskStore.h"
#import "OCTNgcHskDirectory.h"
#import "OCTLogging.h"
#import "OCTTox+Private.h"

static NSString *const kVerifiedRowPrefix = @"kqhistver_";
/** KHANDAQ (inbox #72): what the author's live copy proved; never read as a verdict (see the header). */
static NSString *const kLiveCopyRowPrefix = @"kqhistlive_";
/** KHANDAQ (inbox #88): the file rows the author's own copy made; never read as a verdict either. */
static NSString *const kAuthorFileRowPrefix = @"kqhistownfile_";

NSString *const kOCTNgcSignedHistoryVerdictStoredNotification = @"kOCTNgcSignedHistoryVerdictStoredNotification";

@interface OCTNgcSignedHistory ()
@property (nonatomic, copy) OCTNgcSignedHistorySendPrivateBlock sendPrivateBlock;
@property (nonatomic, copy) OCTNgcSignedHistoryGroupIdBlock groupIdBlock;
@property (nonatomic, copy) OCTNgcSignedHistorySelfGroupPubBlock selfGroupPubBlock;
@property (nonatomic, copy) OCTNgcSignedHistorySelfToxPubBlock selfToxPubBlock;
@property (nonatomic, copy) OCTNgcSignedHistoryGetValueBlock getValueBlock;
@property (nonatomic, copy) OCTNgcSignedHistorySetValueBlock setValueBlock;

/** groupId(lowercase) -> secret key, resolved outside the database queue by -prepareKeyForGroupNumber:. */
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSData *> *secByGroup;
/** KHANDAQ (GRP-28): groupId(lowercase) -> the public key of that secret key, resolved with it. */
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSData *> *pubByGroup;

/**
 * groupId(lowercase) -> NEW verdict rows written for that group this run.
 *
 * KHANDAQ (audit 2026-08-20): a verified signature is not a licence to write an unbounded number of
 * permanent rows. The signature proves who authored a record; it says nothing about how MANY records
 * an author may assert. A group member who has announced a key can sign any number of synthetic
 * records with their OWN key — every one of them verifies — and each distinct message id (four
 * attacker-chosen bytes) would otherwise become another permanent row in the profile store. The
 * unsigned 0x01 packet that inserts the message is bounded on Android by NgcHistorySyncBudget; this
 * path had no bound on either platform. Same cap and same reasoning as
 * NgcHistorySyncBudget.MAX_VERDICTS_PER_GROUP_PER_SESSION, kept in step deliberately.
 */
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *verdictCountByGroup;

/** Groups with a verdict refresh already scheduled. See kOCTNgcVerdictRefreshDebounce. */
@property (nonatomic, strong) NSMutableSet<NSString *> *pendingVerdictRefresh;
@end

/** Matches NgcHistorySyncBudget.MAX_VERDICTS_PER_GROUP_PER_SESSION on Android. */
static const NSUInteger kOCTNgcMaxVerdictsPerGroupPerSession = 5000;

/**
 * KHANDAQ (audit 2026-08-20): how long verdict refreshes are collapsed before the chat is told.
 *
 * Matches the 900 ms debounce Android uses in HelperGroup.schedule_group_verified_refresh. Without
 * it, every accepted signed-history packet posted its own notification, and the chat controller
 * reloads rows on the MAIN THREAD in response — so a peer re-sending signed records at line rate
 * turned into one main-thread table reload per packet, which is a frozen UI rather than merely
 * wasted work. A verdict is not urgent: it removes a marker from a row already on screen.
 */
static const NSTimeInterval kOCTNgcVerdictRefreshDebounce = 0.9;

@implementation OCTNgcSignedHistory

- (instancetype)initWithSendPrivateBlock:(OCTNgcSignedHistorySendPrivateBlock)sendPrivateBlock
                            groupIdBlock:(OCTNgcSignedHistoryGroupIdBlock)groupIdBlock
                       selfGroupPubBlock:(OCTNgcSignedHistorySelfGroupPubBlock)selfGroupPubBlock
                         selfToxPubBlock:(OCTNgcSignedHistorySelfToxPubBlock)selfToxPubBlock
                           getValueBlock:(OCTNgcSignedHistoryGetValueBlock)getValueBlock
                           setValueBlock:(OCTNgcSignedHistorySetValueBlock)setValueBlock
{
    self = [super init];
    if (self) {
        _sendPrivateBlock = [sendPrivateBlock copy];
        _groupIdBlock = [groupIdBlock copy];
        _selfGroupPubBlock = [selfGroupPubBlock copy];
        _selfToxPubBlock = [selfToxPubBlock copy];
        _getValueBlock = [getValueBlock copy];
        _setValueBlock = [setValueBlock copy];
        _secByGroup = [NSMutableDictionary dictionary];
        _pubByGroup = [NSMutableDictionary dictionary];
        _verdictCountByGroup = [NSMutableDictionary dictionary];
        _pendingVerdictRefresh = [NSMutableSet set];
    }
    return self;
}

/** Four bytes big-endian — the same value and width the unsigned packet carries. */
static NSData *msgIdData(uint32_t messageId)
{
    uint8_t bytes[4] = {
        (uint8_t)((messageId >> 24) & 0xFF), (uint8_t)((messageId >> 16) & 0xFF),
        (uint8_t)((messageId >> 8) & 0xFF), (uint8_t)(messageId & 0xFF),
    };
    return [NSData dataWithBytes:bytes length:sizeof(bytes)];
}

/**
 * Exactly 25 bytes: truncated or null-padded, as the wire format fixes it. KHANDAQ (names, docs/NAMES.md §9): truncated
 * on a character's boundary, never inside a letter.
 */
static NSData *peerNameField(NSString *peerName)
{
    NSMutableData *out = [NSMutableData dataWithLength:kOCTNgcHistSigPeerNameSize];
    NSData *raw = [peerName dataUsingEncoding:NSUTF8StringEncoding];
    if (raw.length > 0) {
        NSUInteger length = raw.length > kOCTNgcHistSigPeerNameSize
            ? [OCTTox utf8LengthOfMessage:peerName fittingLength:kOCTNgcHistSigPeerNameSize]
            : raw.length;
        [out replaceBytesInRange:NSMakeRange(0, length) withBytes:raw.bytes length:length];
    }
    return out;
}

- (BOOL)prepareKeyForGroupNumber:(uint32_t)groupNumber
{
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    NSString *ownerToxPub = self.selfToxPubBlock ? self.selfToxPubBlock() : nil;
    if (groupId.length == 0 || ownerToxPub == nil) {
        return NO;
    }

    NSData *pub = nil;
    NSData *sec = nil;
    if (! [OCTNgcHskStore ensureKeypairForGroup:groupId
                                  currentToxPub:ownerToxPub
                                       getBlock:self.getValueBlock
                                       setBlock:self.setValueBlock
                                         outPub:&pub
                                         outSec:&sec]) {
        OCTLogInfo(@"signedHistory: no signing key for group %u; rows will go out unsigned", groupNumber);
        return NO;
    }

    @synchronized(self) {
        self.secByGroup[groupId.lowercaseString] = sec;
        self.pubByGroup[groupId.lowercaseString] = pub;
    }
    return YES;
}

#pragma mark - emitting

- (nullable NSData *)buildSignedTextForGroupNumber:(uint32_t)groupNumber
                                      authorPubHex:(nullable NSString *)authorPubHex
                                         messageId:(uint32_t)messageId
                                         timestamp:(uint64_t)timestampSeconds
                                          peerName:(nullable NSString *)peerName
                                              text:(nullable NSString *)text
{
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    NSString *selfGroupPub = self.selfGroupPubBlock ? self.selfGroupPubBlock(groupNumber) : nil;
    NSString *ownerToxPub = self.selfToxPubBlock ? self.selfToxPubBlock() : nil;
    if (groupId.length == 0 || selfGroupPub.length == 0 || ownerToxPub == nil || text == nil) {
        return nil;
    }

    // Only our own rows. A signature is a claim about who wrote something, and this is the only
    // claim we are in a position to make.
    if (authorPubHex.length == 0
        || [authorPubHex caseInsensitiveCompare:selfGroupPub] != NSOrderedSame) {
        return nil;
    }

    NSData *textUtf8 = [text dataUsingEncoding:NSUTF8StringEncoding];
    if (textUtf8.length == 0 || textUtf8.length > kOCTNgcHistSigMaxTextBytes) {
        return nil;
    }

    NSData *groupIdData = [OCTNgcHskStore dataFromHex:groupId];
    NSData *authorPub = [OCTNgcHskStore dataFromHex:authorPubHex];
    NSData *msgId = msgIdData(messageId);
    NSData *preimage = OCTNgcHistSigHistPreimage(groupIdData, authorPub, msgId, timestampSeconds, textUtf8);
    if (preimage == nil) {
        return nil;
    }

    NSData *sec = nil;
    @synchronized(self) {
        sec = self.secByGroup[groupId.lowercaseString];
    }
    if (sec == nil) {
        // -prepareKeyForGroupNumber: was not called, or found no key. Deliberately NOT resolved here:
        // this runs inside the database's own queue and reaching the store would deadlock it.
        return nil;
    }

    NSData *signature = OCTNgcHistSigSign(preimage, sec);
    if (signature == nil) {
        return nil;
    }

    return OCTNgcHistSigBuildSignedText(msgId, authorPub, timestampSeconds,
                                        peerNameField(peerName), textUtf8, signature);
}

- (BOOL)sendSignedTextToGroupNumber:(uint32_t)groupNumber
                             peerId:(uint32_t)peerId
                       authorPubHex:(nullable NSString *)authorPubHex
                          messageId:(uint32_t)messageId
                          timestamp:(uint64_t)timestampSeconds
                           peerName:(nullable NSString *)peerName
                               text:(nullable NSString *)text
{
    NSData *packet = [self buildSignedTextForGroupNumber:groupNumber
                                            authorPubHex:authorPubHex
                                               messageId:messageId
                                               timestamp:timestampSeconds
                                                peerName:peerName
                                                    text:text];
    if (packet == nil) {
        // Not an error: most rows in a sync are other people's, and those are not ours to sign.
        return NO;
    }
    return self.sendPrivateBlock && self.sendPrivateBlock(groupNumber, peerId, packet);
}

#pragma mark - the author's signature of a text, sent with it (GRP-27)

/** KHANDAQ (GRP-27): the pre-image of section 4.3, or nil for a field of the wrong size or words a copy cannot carry. */
static NSData *_Nullable livePreimage(NSString *_Nullable groupId,
                                      NSString *_Nullable authorPubHex,
                                      uint32_t messageId,
                                      uint64_t timestampSeconds,
                                      NSString *_Nullable text)
{
    NSData *groupIdData = [OCTNgcHskStore dataFromHex:groupId];
    NSData *authorPub = [OCTNgcHskStore dataFromHex:authorPubHex];
    NSData *textUtf8 = [text dataUsingEncoding:NSUTF8StringEncoding];
    if (groupIdData.length != kOCTNgcHistSigGroupIdSize || authorPub.length != kOCTNgcHistSigPubKeySize
        || textUtf8.length == 0 || textUtf8.length > kOCTNgcHistSigMaxTextBytes) {
        return nil;
    }
    return OCTNgcHistSigHistPreimage(groupIdData, authorPub, msgIdData(messageId), timestampSeconds, textUtf8);
}

- (nullable NSData *)liveSignatureForGroupNumber:(uint32_t)groupNumber
                                       messageId:(uint32_t)messageId
                                       timestamp:(uint64_t)timestampSeconds
                                            text:(nullable NSString *)text
{
    if (! [self prepareKeyForGroupNumber:groupNumber]) {
        return nil;
    }
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    NSString *selfGroupPub = self.selfGroupPubBlock ? self.selfGroupPubBlock(groupNumber) : nil;
    NSData *preimage = livePreimage(groupId, selfGroupPub, messageId, timestampSeconds, text);
    if (preimage == nil) {
        return nil;
    }
    NSData *sec = nil;
    @synchronized(self) {
        sec = self.secByGroup[groupId.lowercaseString];
    }
    return sec ? OCTNgcHistSigSign(preimage, sec) : nil;
}

- (nullable NSData *)wholeMapSignatureForGroupNumber:(uint32_t)groupNumber signedBytes:(nullable NSData *)signedBytes
{
    if (signedBytes.length == 0 || ! [self prepareKeyForGroupNumber:groupNumber]) {
        return nil;
    }
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    NSString *selfGroupPub = self.selfGroupPubBlock ? self.selfGroupPubBlock(groupNumber) : nil;
    NSData *preimage = [OCTGroupWholeMap preimageWithGroupId:[OCTNgcHskStore dataFromHex:groupId] ?: [NSData data]
                                                   authorKey:[OCTNgcHskStore dataFromHex:selfGroupPub] ?: [NSData data]
                                                 signedBytes:signedBytes];
    if (preimage == nil) {
        return nil;
    }
    NSData *sec = nil;
    @synchronized(self) {
        sec = self.secByGroup[groupId.lowercaseString];
    }
    return sec ? OCTNgcHistSigSign(preimage, sec) : nil;
}

- (nullable NSData *)ownFileSignatureOfPreimage:(nullable NSData *)preimage groupIdHex:(nullable NSString *)groupIdHex
{
    if (preimage.length != kOCTGroupFileSignaturePreimageLength || groupIdHex.length == 0) {
        return nil;
    }
    NSData *sec = nil;
    @synchronized(self) {
        sec = self.secByGroup[groupIdHex.lowercaseString];
    }
    return sec ? OCTNgcHistSigSign(preimage, sec) : nil;
}

- (nullable NSData *)ownSigningKeyForGroupIdHex:(nullable NSString *)groupIdHex
{
    if (groupIdHex.length == 0) {
        return nil;
    }
    @synchronized(self) {
        return self.pubByGroup[groupIdHex.lowercaseString];
    }
}

- (nullable NSData *)learnedSigningKeyForGroupNumber:(uint32_t)groupNumber authorPubHex:(nullable NSString *)authorPubHex
{
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    if (groupId.length == 0 || authorPubHex.length == 0 || self.getValueBlock == nil) {
        return nil;
    }
    NSString *dirRow = [OCTNgcHskDirectory rowKeyWithGroupId:groupId peerGroupPubHex:authorPubHex];
    OCTNgcHskRecord *known = [OCTNgcHskDirectory decodeRecord:dirRow ? self.getValueBlock(dirRow) : nil];
    return known.hskPub.length == kOCTNgcHistSigPubKeySize ? known.hskPub : nil;
}

- (OCTGroupFileRecordProof)proofOfFileRecord:(nullable OCTGroupFileRecordPacket *)record
                                 groupNumber:(uint32_t)groupNumber
{
    if (! record.isSigned || record.fileSha256 == nil || record.signature == nil) {
        return OCTGroupFileRecordProofNotProved;
    }
    NSData *signingKey = [self learnedSigningKeyForGroupNumber:groupNumber authorPubHex:record.authorKeyHex];
    if (signingKey == nil) {
        return OCTGroupFileRecordProofNotProved;
    }
    NSData *groupId = [OCTNgcHskStore dataFromHex:self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil];
    NSData *preimage = [OCTGroupFileSignature preimageWithGroupId:groupId ?: [NSData data]
                                                        authorKey:record.authorKey
                                                           fileId:record.fileId
                                                        timestamp:record.timestamp
                                                             size:record.size
                                                       fileSha256:record.fileSha256
                                                             name:record.name
                                                       tailSha256:record.tailSha256];
    // A key learned for the author, and nothing it verifies: the record is not the author's (section 4.4, rule 2).
    return preimage != nil && OCTNgcHistSigVerify(preimage, record.signature, signingKey) ? OCTGroupFileRecordProofProved
                                                                                         : OCTGroupFileRecordProofForged;
}

- (BOOL)liveSignature:(nullable NSData *)signature
    verifiesForGroupNumber:(uint32_t)groupNumber
              authorPubHex:(nullable NSString *)authorPubHex
                 messageId:(uint32_t)messageId
                 timestamp:(uint64_t)timestampSeconds
                      text:(nullable NSString *)text
                signingKey:(nullable NSData *)signingKey
{
    if (signature.length != kOCTNgcHistSigSignatureSize || signingKey.length != kOCTNgcHistSigPubKeySize) {
        return NO;
    }
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    NSData *preimage = livePreimage(groupId, authorPubHex, messageId, timestampSeconds, text);
    return preimage != nil && OCTNgcHistSigVerify(preimage, signature, signingKey);
}

- (nullable NSData *)buildKeptSignedTextWithAuthorPubHex:(nullable NSString *)authorPubHex
                                               messageId:(uint32_t)messageId
                                               timestamp:(uint64_t)timestampSeconds
                                               signature:(nullable NSData *)signature
                                                peerName:(nullable NSString *)peerName
                                                    text:(nullable NSString *)text
{
    NSData *authorPub = [OCTNgcHskStore dataFromHex:authorPubHex];
    NSData *textUtf8 = [text dataUsingEncoding:NSUTF8StringEncoding];
    if (authorPub.length != kOCTNgcHistSigPubKeySize || signature.length != kOCTNgcHistSigSignatureSize
        || textUtf8.length == 0 || textUtf8.length > kOCTNgcHistSigMaxTextBytes) {
        return nil;
    }
    return OCTNgcHistSigBuildSignedText(msgIdData(messageId), authorPub, timestampSeconds, peerNameField(peerName),
                                        textUtf8, signature);
}

#pragma mark - verdict store

/**
 * Claims one NEW verdict row for a group, or refuses once the group is at its per-run cap.
 *
 * Claim-on-use rather than check-then-record: the caller writes immediately after, and a check that
 * did not consume would bound nothing. Refusing simply leaves the message marked unverified, which
 * is what it already shows before any verdict arrives — the honest outcome, not a new failure state.
 */
/**
 * Tells the chat to re-render this group's rows, at most once per debounce window.
 *
 * Mirrors HelperGroup.schedule_group_verified_refresh on Android, including its 900 ms window. The
 * "already pending" set is what makes it a debounce rather than a delay: a burst of verdicts in the
 * same group produces exactly one reload, and the reload happens after the burst rather than during
 * it.
 */
- (void)scheduleVerdictRefreshForGroupId:(nullable NSString *)groupId
{
    NSString *key = groupId.lowercaseString;
    if (key.length == 0) {
        return;
    }

    @synchronized (self.pendingVerdictRefresh) {
        if ([self.pendingVerdictRefresh containsObject:key]) {
            return;
        }
        [self.pendingVerdictRefresh addObject:key];
    }

    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTNgcVerdictRefreshDebounce * NSEC_PER_SEC)),
                   dispatch_get_main_queue(), ^{
        typeof(self) strongSelf = weakSelf;
        if (strongSelf != nil) {
            @synchronized (strongSelf.pendingVerdictRefresh) {
                [strongSelf.pendingVerdictRefresh removeObject:key];
            }
        }
        [[NSNotificationCenter defaultCenter] postNotificationName:kOCTNgcSignedHistoryVerdictStoredNotification
                                                            object:groupId];
    });
}

- (BOOL)claimVerdictSlotForGroupId:(nullable NSString *)groupId
{
    NSString *key = groupId.lowercaseString ?: @"";
    @synchronized(self) {
        NSUInteger used = self.verdictCountByGroup[key].unsignedIntegerValue;
        if (used >= kOCTNgcMaxVerdictsPerGroupPerSession) {
            return NO;
        }
        self.verdictCountByGroup[key] = @(used + 1);
    }
    return YES;
}

- (nullable NSString *)verifiedRowKeyForGroupId:(NSString *)groupId
                                          msgId:(NSData *)msgId
                                      authorPub:(NSData *)authorPub
{
    if (groupId.length == 0 || msgId.length == 0 || authorPub.length == 0) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@%@|%@|%@", kVerifiedRowPrefix, groupId.lowercaseString,
            [OCTNgcHskStore hexFromData:msgId], [OCTNgcHskStore hexFromData:authorPub]];
}

/**
 * What a verdict is worth. The signature covers group, author, msg_id, timestamp AND sha256(text),
 * so the verdict has to carry the last two: msg_id is four attacker-chosen bytes, and a verdict
 * stored as a bare "1" under (group, msg_id, author) — which is what this used to be — would let a
 * genuinely signed record vouch for a later unsigned row that merely reuses those bytes with a
 * different body. That is exactly the impersonation this feature exists to stop. Same string Android
 * stores (NgcSignedHistory.verdictValue), so the two platforms can be read side by side.
 */
static NSString *_Nullable verdictValue(uint64_t timestampSeconds, NSData *_Nullable textUtf8)
{
    NSData *hash = OCTNgcHistSigSha256(textUtf8);
    if (hash == nil) {
        return nil;
    }
    return [NSString stringWithFormat:@"%llu:%@", (unsigned long long)timestampSeconds,
            [OCTNgcHskStore hexFromData:hash]];
}

/**
 * KHANDAQ (inbox #65, 29.11.2026): whether a stored verdict covers this exact text, by the hash after
 * its colon; the time before it is not compared. A row another member relayed carries the time that
 * member received the text (the sync serves its own row), never the author's, so the exact match on
 * "seconds:hash" left every relayed row "Author not confirmed" for good once its author's signed copy
 * had come in. The time was never what made a verdict worth something: the author's own copy hands
 * that time to every member, as Android matches it since #355 (author, message id and exact text).
 * The string stored stays verdictValue's, so a verdict of an older build reads the same here.
 */
static BOOL verdictCoversText(NSString *_Nullable stored, NSData *_Nullable textUtf8)
{
    NSData *hash = OCTNgcHistSigSha256(textUtf8);
    if (hash == nil || stored == nil) {
        return NO;
    }
    NSRange colon = [stored rangeOfString:@":"];
    if (colon.location == NSNotFound) {
        return NO;
    }
    return [[stored substringFromIndex:NSMaxRange(colon)] isEqualToString:[OCTNgcHskStore hexFromData:hash]];
}

- (BOOL)isAuthorVerifiedForGroupId:(nullable NSString *)groupId
                         messageId:(uint32_t)messageId
                      authorPubHex:(nullable NSString *)authorPubHex
                              text:(nullable NSString *)text
{
    NSData *authorPub = [OCTNgcHskStore dataFromHex:authorPubHex];
    if (groupId.length == 0 || authorPub.length != kOCTNgcHistSigPubKeySize || text == nil) {
        return NO;
    }
    NSString *row = [self verifiedRowKeyForGroupId:groupId
                                             msgId:msgIdData(messageId)
                                         authorPub:authorPub];
    if (row == nil) {
        return NO;
    }
    // Re-derived from the row being rendered, never trusted from the store: finding *something*
    // under the key is not evidence, matching what the signature covered is.
    return verdictCoversText(self.getValueBlock(row), [text dataUsingEncoding:NSUTF8StringEncoding]);
}

#pragma mark - live copy

- (nullable NSString *)liveCopyRowKeyForGroupId:(nullable NSString *)groupId
                                      messageId:(uint32_t)messageId
                                   authorPubHex:(nullable NSString *)authorPubHex
{
    NSData *authorPub = [OCTNgcHskStore dataFromHex:authorPubHex];
    if (groupId.length == 0 || authorPub.length != kOCTNgcHistSigPubKeySize) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@%@|%@|%@", kLiveCopyRowPrefix, groupId.lowercaseString,
            [OCTNgcHskStore hexFromData:msgIdData(messageId)], [OCTNgcHskStore hexFromData:authorPub]];
}

/**
 * The SHA-256 of the words, hex: what the live copy proved. No time and no colon, unlike a verdict's
 * "seconds:hash", so verdictCoversText could never take it for one either.
 */
static NSString *_Nullable liveCopyValue(NSString *_Nullable text)
{
    NSData *hash = text.length > 0 ? OCTNgcHistSigSha256([text dataUsingEncoding:NSUTF8StringEncoding]) : nil;
    return hash == nil ? nil : [OCTNgcHskStore hexFromData:hash];
}

- (BOOL)recordLiveCopyProofForGroupId:(nullable NSString *)groupId
                            messageId:(uint32_t)messageId
                         authorPubHex:(nullable NSString *)authorPubHex
                                 text:(nullable NSString *)text
{
    NSString *row = [self liveCopyRowKeyForGroupId:groupId messageId:messageId authorPubHex:authorPubHex];
    NSString *value = liveCopyValue(text);
    if (row == nil || value == nil) {
        return NO;
    }

    // The author's send retries, and the copies NGC hands over again, prove what is proved already: no
    // write and no redraw. No budget either, unlike the verdicts: a new row needs a live text from the
    // author's own peer that matches a row the history kept, and a live text that matches none adds a
    // whole message instead, so these rows never outgrow the messages.
    if ([value isEqualToString:self.getValueBlock(row) ?: @""]) {
        return YES;
    }
    if (! self.setValueBlock(row, value)) {
        return NO;
    }
    OCTLogInfo(@"signedHistory: the author's own copy proved a relayed row msgid=%u", messageId);
    // The row is on screen without its author's name, and nothing in the message object changed.
    [self scheduleVerdictRefreshForGroupId:groupId];
    return YES;
}

- (BOOL)isAuthorProvedByLiveCopyForGroupId:(nullable NSString *)groupId
                                 messageId:(uint32_t)messageId
                              authorPubHex:(nullable NSString *)authorPubHex
                                      text:(nullable NSString *)text
{
    NSString *row = [self liveCopyRowKeyForGroupId:groupId messageId:messageId authorPubHex:authorPubHex];
    NSString *value = liveCopyValue(text);
    // Re-hashed from the row being rendered, as for a verdict.
    return row != nil && value != nil && [value isEqualToString:self.getValueBlock(row) ?: @""];
}

#pragma mark - the author's own file

- (nullable NSString *)authorFileRowKeyForGroupId:(nullable NSString *)groupId
                                     msgIdHashHex:(nullable NSString *)msgIdHashHex
                                     authorPubHex:(nullable NSString *)authorPubHex
{
    NSData *authorPub = [OCTNgcHskStore dataFromHex:authorPubHex];
    NSData *msgIdHash = [OCTNgcHskStore dataFromHex:msgIdHashHex];
    if (groupId.length == 0 || authorPub.length != kOCTNgcHistSigPubKeySize || msgIdHash.length != 32) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@%@|%@|%@", kAuthorFileRowPrefix, groupId.lowercaseString,
            [OCTNgcHskStore hexFromData:msgIdHash], [OCTNgcHskStore hexFromData:authorPub]];
}

- (BOOL)recordAuthorRelayedFileForGroupId:(nullable NSString *)groupId
                             msgIdHashHex:(nullable NSString *)msgIdHashHex
                             authorPubHex:(nullable NSString *)authorPubHex
                                    rowId:(nullable NSString *)rowId
{
    NSString *row = [self authorFileRowKeyForGroupId:groupId msgIdHashHex:msgIdHashHex authorPubHex:authorPubHex];
    // One row for each file row the history made, which its budget bounds: no budget of its own, as for a live copy.
    if (row == nil || rowId.length == 0 || ! self.setValueBlock(row, rowId)) {
        return NO;
    }
    OCTLogInfo(@"signedHistory: the author's own copy made a relayed file row");
    [self scheduleVerdictRefreshForGroupId:groupId];
    return YES;
}

- (BOOL)isFileRowRelayedByAuthorForGroupId:(nullable NSString *)groupId
                              msgIdHashHex:(nullable NSString *)msgIdHashHex
                              authorPubHex:(nullable NSString *)authorPubHex
                                     rowId:(nullable NSString *)rowId
{
    NSString *row = [self authorFileRowKeyForGroupId:groupId msgIdHashHex:msgIdHashHex authorPubHex:authorPubHex];
    return row != nil && rowId.length > 0 && [rowId isEqualToString:self.getValueBlock(row) ?: @""];
}

- (OCTNgcDowngradeDecision)downgradeDecisionForGroupNumber:(uint32_t)groupNumber
                                              authorPubHex:(nullable NSString *)authorPubHex
                                                 messageId:(uint32_t)messageId
                                                      text:(nullable NSString *)text
{
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    if (groupId.length == 0 || authorPubHex.length == 0) {
        // Nothing to look the author up by. Accepting matches today's behaviour exactly; refusing
        // here would drop history for a reason that has nothing to do with the finding.
        return OCTNgcDowngradeDecisionAcceptLegacy;
    }

    BOOL verified = [self isAuthorVerifiedForGroupId:groupId
                                           messageId:messageId
                                        authorPubHex:authorPubHex
                                                text:text];

    NSString *dirRow = [OCTNgcHskDirectory rowKeyWithGroupId:groupId peerGroupPubHex:authorPubHex];
    OCTNgcHskRecord *known = [OCTNgcHskDirectory decodeRecord:dirRow ? self.getValueBlock(dirRow) : nil];

    return OCTNgcHistoryDowngradeDecide(known, verified,
                                        (uint64_t)([[NSDate date] timeIntervalSince1970] * 1000.0));
}

- (OCTNgcDowngradeDecision)downgradeDecisionForUnsignableRecordInGroupNumber:(uint32_t)groupNumber
                                                               authorPubHex:(nullable NSString *)authorPubHex
{
    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    if (groupId.length == 0 || authorPubHex.length == 0) {
        // Same reasoning as above: nothing to look the author up by, so this is not the place to
        // start dropping history.
        return OCTNgcDowngradeDecisionAcceptLegacy;
    }

    NSString *dirRow = [OCTNgcHskDirectory rowKeyWithGroupId:groupId peerGroupPubHex:authorPubHex];
    OCTNgcHskRecord *known = [OCTNgcHskDirectory decodeRecord:dirRow ? self.getValueBlock(dirRow) : nil];

    // verified:NO is not a shortcut, it is the fact: no signed form of this record exists.
    return OCTNgcHistoryDowngradeDecide(known, NO,
                                        (uint64_t)([[NSDate date] timeIntervalSince1970] * 1000.0));
}

#pragma mark - receiving

- (BOOL)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber
                                     peerId:(uint32_t)peerId
                                       data:(nullable NSData *)data
{
    if (! OCTNgcHistSigIsSignedPacket(data.bytes, (NSInteger)data.length,
                                      kOCTNgcHistSigPktSignedText)) {
        return NO;
    }

    OCTNgcHistSigSignedText *st = OCTNgcHistSigParseSignedText(data.bytes, (NSInteger)data.length);
    if (st == nil) {
        // Ours by magic and type but malformed: consumed, so it cannot fall into the 0x01 arms.
        return YES;
    }

    NSString *groupId = self.groupIdBlock ? self.groupIdBlock(groupNumber) : nil;
    NSData *groupIdData = [OCTNgcHskStore dataFromHex:groupId];
    if (groupIdData.length != kOCTNgcHistSigGroupIdSize) {
        return YES;
    }

    // The author is a claim in the packet — that IS the defect being fixed — so it is worth
    // something only once the signature over it checks out against the key we learned for that
    // author from a live announcement.
    NSString *authorHex = [OCTNgcHskStore hexFromData:st.authorPub];
    NSString *dirRow = [OCTNgcHskDirectory rowKeyWithGroupId:groupId peerGroupPubHex:authorHex];
    OCTNgcHskRecord *known = [OCTNgcHskDirectory decodeRecord:dirRow ? self.getValueBlock(dirRow) : nil];
    if (known.hskPub.length != kOCTNgcHistSigPubKeySize) {
        // Never heard this author announce a key, so there is nothing to check against. Not a
        // failure — just an author we cannot vouch for yet.
        return YES;
    }

    NSData *preimage = OCTNgcHistSigHistPreimage(groupIdData, st.authorPub, st.msgId,
                                                 st.timestamp, st.textUtf8);
    if (! OCTNgcHistSigVerify(preimage, st.signature, known.hskPub)) {
        OCTLogInfo(@"signedHistory: BAD SIGNATURE from peer %u in group %u", peerId, groupNumber);
        return YES;
    }

    NSString *row = [self verifiedRowKeyForGroupId:groupId msgId:st.msgId authorPub:st.authorPub];
    NSString *verdict = verdictValue(st.timestamp, st.textUtf8);
    if (row != nil && verdict != nil) {
        NSString *existing = self.getValueBlock(row);
        if ([verdict isEqualToString:existing ?: @""]) {
            // Already recorded, byte for byte. Every history sync re-serves the same rows, so in a
            // busy group this is the common case: no write, no budget, no UI rebind.
            return YES;
        }
        // Only a genuinely NEW row is charged: overwriting a key that already exists cannot grow the
        // store, and charging it would let honest re-syncs spend a budget that exists for storage
        // growth alone. See verdictCountByGroup for what this bounds and why.
        if (existing == nil && ! [self claimVerdictSlotForGroupId:groupId]) {
            OCTLogInfo(@"signedHistory: verdict budget exhausted for group %u", groupNumber);
            return YES;
        }
        self.setValueBlock(row, verdict);
        OCTLogInfo(@"signedHistory: verified a row in group %u", groupNumber);
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): the row names its author now: an event in it is read again.
        if (self.verdictStoredBlock) {
            self.verdictStoredBlock(groupId, st.msgId, authorHex,
                                    [[NSString alloc] initWithData:st.textUtf8 encoding:NSUTF8StringEncoding]);
        }
        // The row this proves is already on screen wearing the unverified marker; nothing else will
        // tell the chat to look again, because the verdict is not part of the message object.
        [self scheduleVerdictRefreshForGroupId:groupId];
    }
    return YES;
}

@end
