// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupContactExchange.h"

#import <CommonCrypto/CommonDigest.h>

const NSUInteger kOCTGroupContactPacketLength = 54;
NSString *const kOCTGroupContactRequestMarkerPrefix = @"[KQ|c|";

NSNotificationName const kOCTGroupContactAddedNotification = @"kOCTGroupContactAddedNotification";
NSString *const kOCTGroupContactAddedNameKey = @"name";
NSString *const kOCTGroupContactAddedPublicKeyKey = @"publicKey";

const uint8_t kOCTGroupInviteMemberPacketId = 162;
const NSUInteger kOCTGroupInviteMemberPacketLength = 69;

NSNotificationName const kOCTGroupInviteMemberNotification = @"kOCTGroupInviteMemberNotification";
NSString *const kOCTGroupInviteMemberReasonKey = @"reason";
NSString *const kOCTGroupInviteMemberGroupChatIdKey = @"groupChatId";
NSString *const kOCTGroupInviteMemberPublicKeyKey = @"memberPublicKey";
NSString *const kOCTGroupInviteMemberContactPublicKeyKey = @"contactPublicKey";

static const uint8_t kOCTGroupInviteMemberVersion = 1;
/// The id, the magic, the version and the reason come before the group's chat id, which the sender's key follows.
static const NSUInteger kOCTGroupInviteMemberHeaderLength = 5;
static const NSUInteger kOCTGroupInviteMemberKeyLength = 32;

/// The header of every Khandaq NGC packet, then the version of this one.
static const uint8_t kOCTGroupContactHeader[7] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01};
static const NSUInteger kOCTGroupContactHeaderLength = 8;
static const NSUInteger kOCTGroupContactAddressLength = 38;
static const NSUInteger kOCTGroupContactNonceLength = 8;
/// The part of an address its checksum covers: the key (32) and the nospam (4).
static const NSUInteger kOCTGroupContactCheckedLength = 36;

static NSString *OCTGroupContactHex(const uint8_t *bytes, NSUInteger length, BOOL upper)
{
    static const char lowerDigits[] = "0123456789abcdef";
    static const char upperDigits[] = "0123456789ABCDEF";
    const char *digits = upper ? upperDigits : lowerDigits;
    NSMutableString *hex = [NSMutableString stringWithCapacity:length * 2];
    for (NSUInteger i = 0; i < length; i++) {
        [hex appendFormat:@"%c%c", digits[bytes[i] >> 4], digits[bytes[i] & 0x0F]];
    }
    return hex;
}

static int OCTGroupContactNibble(unichar c)
{
    if (c >= '0' && c <= '9') {
        return c - '0';
    }
    if (c >= 'a' && c <= 'f') {
        return c - 'a' + 10;
    }
    if (c >= 'A' && c <= 'F') {
        return c - 'A' + 10;
    }
    return -1;
}

/// The bytes of exactly `length` bytes of hex, nil for anything else.
static NSData *OCTGroupContactBytes(NSString *hex, NSUInteger length)
{
    if (hex.length != length * 2) {
        return nil;
    }
    NSMutableData *data = [NSMutableData dataWithLength:length];
    uint8_t *bytes = data.mutableBytes;
    for (NSUInteger i = 0; i < length; i++) {
        int high = OCTGroupContactNibble([hex characterAtIndex:2 * i]);
        int low = OCTGroupContactNibble([hex characterAtIndex:2 * i + 1]);
        if (high < 0 || low < 0) {
            return nil;
        }
        bytes[i] = (uint8_t)((high << 4) | low);
    }
    return data;
}

/// The checksum of a Tox address, as toxcore's address_checksum computes it: the first 36 bytes XORed into two,
/// byte by byte in turn.
static BOOL OCTGroupContactChecksumHolds(const uint8_t *address)
{
    uint8_t check[2] = {0, 0};
    for (NSUInteger i = 0; i < kOCTGroupContactCheckedLength; i++) {
        check[i % 2] ^= address[i];
    }
    return check[0] == address[kOCTGroupContactCheckedLength] && check[1] == address[kOCTGroupContactCheckedLength + 1];
}

/// The kinds of the exchange: 61, 62 and, since GRP-23, 63.
static BOOL OCTGroupContactKnowsKind(uint8_t kind)
{
    return kind == OCTGroupContactPacketKindOffer || kind == OCTGroupContactPacketKindAccept
        || kind == OCTGroupContactPacketKindOfferToContact;
}

@implementation OCTGroupContactPacket

- (instancetype)initWithKind:(OCTGroupContactPacketKind)kind addressHex:(NSString *)addressHex nonceHex:(NSString *)nonceHex
{
    self = [super init];
    if (self) {
        _kind = kind;
        _addressHex = [addressHex.uppercaseString copy];
        _publicKeyHex = [[_addressHex substringToIndex:MIN((NSUInteger)64, _addressHex.length)] copy];
        _nonceHex = [nonceHex.lowercaseString copy];
    }
    return self;
}

@end

@implementation OCTGroupContactOffer

- (instancetype)initWithMemberName:(NSString *)memberName
                         groupName:(NSString *)groupName
                    groupChatIdHex:(NSString *)groupChatIdHex
                memberPublicKeyHex:(NSString *)memberPublicKeyHex
{
    self = [super init];
    if (self) {
        _memberName = [memberName copy];
        _groupName = [groupName copy];
        _groupChatIdHex = [groupChatIdHex.lowercaseString copy];
        _memberPublicKeyHex = [memberPublicKeyHex.lowercaseString copy];
    }
    return self;
}

@end

@implementation OCTGroupContactExchange

+ (nullable NSData *)packetWithKind:(OCTGroupContactPacketKind)kind addressHex:(NSString *)addressHex nonceHex:(NSString *)nonceHex
{
    if (! OCTGroupContactKnowsKind(kind)) {
        return nil;
    }
    NSData *address = OCTGroupContactBytes(addressHex, kOCTGroupContactAddressLength);
    NSData *nonce = OCTGroupContactBytes(nonceHex, kOCTGroupContactNonceLength);
    if (address == nil || nonce == nil || ! OCTGroupContactChecksumHolds(address.bytes)) {
        return nil;
    }

    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTGroupContactPacketLength];
    [packet appendBytes:kOCTGroupContactHeader length:sizeof(kOCTGroupContactHeader)];
    const uint8_t pktId = (uint8_t)kind;
    [packet appendBytes:&pktId length:1];
    [packet appendData:address];
    [packet appendData:nonce];
    return packet;
}

+ (BOOL)isContactPacket:(NSData *)data
{
    if (data.length < kOCTGroupContactHeaderLength) {
        return NO;
    }
    const uint8_t *bytes = data.bytes;
    // The header holds the version 01: a 63 of version 02 is the voice note of the history for new members.
    if (memcmp(bytes, kOCTGroupContactHeader, sizeof(kOCTGroupContactHeader)) != 0) {
        return NO;
    }
    return OCTGroupContactKnowsKind(bytes[7]);
}

+ (nullable OCTGroupContactPacket *)parsePacket:(NSData *)data
{
    if (data.length != kOCTGroupContactPacketLength || ! [self isContactPacket:data]) {
        return nil;
    }
    const uint8_t *bytes = data.bytes;
    const uint8_t *address = bytes + kOCTGroupContactHeaderLength;
    if (! OCTGroupContactChecksumHolds(address)) {
        return nil;
    }
    NSString *addressHex = OCTGroupContactHex(address, kOCTGroupContactAddressLength, YES);
    NSString *nonceHex = OCTGroupContactHex(address + kOCTGroupContactAddressLength, kOCTGroupContactNonceLength, NO);
    return [[OCTGroupContactPacket alloc] initWithKind:(OCTGroupContactPacketKind)bytes[7] addressHex:addressHex nonceHex:nonceHex];
}

+ (BOOL)isValidAddressHex:(NSString *)addressHex
{
    NSData *address = OCTGroupContactBytes(addressHex, kOCTGroupContactAddressLength);
    return address != nil && OCTGroupContactChecksumHolds(address.bytes);
}

+ (NSString *)randomNonceHex
{
    uint8_t nonce[kOCTGroupContactNonceLength];
    arc4random_buf(nonce, sizeof(nonce));
    return OCTGroupContactHex(nonce, sizeof(nonce), NO);
}

+ (NSString *)requestMessageWithNonceHex:(NSString *)nonceHex text:(NSString *)text
{
    return [NSString stringWithFormat:@"%@%@]\n%@", kOCTGroupContactRequestMarkerPrefix, nonceHex.lowercaseString, text ?: @""];
}

+ (nullable NSString *)nonceHexInRequestMessage:(nullable NSString *)message
{
    NSUInteger prefixLength = kOCTGroupContactRequestMarkerPrefix.length;
    NSUInteger nonceLength = 2 * kOCTGroupContactNonceLength;
    if (! [message hasPrefix:kOCTGroupContactRequestMarkerPrefix] || message.length < prefixLength + nonceLength + 1) {
        return nil;
    }
    NSString *nonceHex = [message substringWithRange:NSMakeRange(prefixLength, nonceLength)];
    if (OCTGroupContactBytes(nonceHex, kOCTGroupContactNonceLength) == nil
        || [message characterAtIndex:prefixLength + nonceLength] != ']') {
        return nil;
    }
    return nonceHex.lowercaseString;
}

+ (nullable NSString *)requestMessageWithoutMarker:(nullable NSString *)message
{
    if (! [message hasPrefix:kOCTGroupContactRequestMarkerPrefix]) {
        return message;
    }
    NSRange lineEnd = [message rangeOfCharacterFromSet:[NSCharacterSet newlineCharacterSet]];
    if (lineEnd.location == NSNotFound) {
        return @"";
    }
    NSString *rest = [message substringFromIndex:NSMaxRange(lineEnd)];
    // A request written on Windows ends its marker line with CR LF.
    while ([rest hasPrefix:@"\n"] || [rest hasPrefix:@"\r"]) {
        rest = [rest substringFromIndex:1];
    }
    return rest;
}

@end

@implementation OCTGroupInviteMemberPacket

- (instancetype)initWithReason:(OCTGroupInviteMemberReason)reason
                groupChatIdHex:(NSString *)groupChatIdHex
            memberPublicKeyHex:(NSString *)memberPublicKeyHex
{
    self = [super init];
    if (self) {
        _reason = reason;
        _groupChatIdHex = [groupChatIdHex copy];
        _memberPublicKeyHex = [memberPublicKeyHex copy];
    }
    return self;
}

+ (BOOL)isKnownReason:(uint8_t)reason
{
    return reason == OCTGroupInviteMemberReasonJoined || reason == OCTGroupInviteMemberReasonAlreadyMember;
}

+ (nullable NSData *)packetWithReason:(OCTGroupInviteMemberReason)reason
                       groupChatIdHex:(NSString *)groupChatIdHex
                   memberPublicKeyHex:(NSString *)memberPublicKeyHex
{
    if (! [self isKnownReason:reason]) {
        return nil;
    }
    NSData *group = OCTGroupContactBytes(groupChatIdHex, kOCTGroupInviteMemberKeyLength);
    NSData *member = OCTGroupContactBytes(memberPublicKeyHex, kOCTGroupInviteMemberKeyLength);
    if (group == nil || member == nil) {
        return nil;
    }

    const uint8_t header[kOCTGroupInviteMemberHeaderLength] = {kOCTGroupInviteMemberPacketId, 'K', 'Q', kOCTGroupInviteMemberVersion,
                                                               (uint8_t)reason};
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTGroupInviteMemberPacketLength];
    [packet appendBytes:header length:sizeof(header)];
    [packet appendData:group];
    [packet appendData:member];
    return packet;
}

+ (nullable instancetype)parseBytes:(const uint8_t *)bytes length:(size_t)length
{
    if (bytes == NULL || length != kOCTGroupInviteMemberPacketLength) {
        return nil;
    }
    if (bytes[0] != kOCTGroupInviteMemberPacketId || bytes[1] != 'K' || bytes[2] != 'Q' || bytes[3] != kOCTGroupInviteMemberVersion) {
        return nil;
    }
    if (! [self isKnownReason:bytes[4]]) {
        return nil;
    }
    const uint8_t *group = bytes + kOCTGroupInviteMemberHeaderLength;
    NSString *groupChatIdHex = OCTGroupContactHex(group, kOCTGroupInviteMemberKeyLength, YES);
    NSString *memberPublicKeyHex = OCTGroupContactHex(group + kOCTGroupInviteMemberKeyLength, kOCTGroupInviteMemberKeyLength, YES);
    return [[self alloc] initWithReason:(OCTGroupInviteMemberReason)bytes[4]
                         groupChatIdHex:groupChatIdHex
                     memberPublicKeyHex:memberPublicKeyHex];
}

@end

#pragma mark - The proof of a member (SEC-08, GRP-21)

const NSUInteger kOCTGroupMemberProofPacketLength = 37;
const NSTimeInterval kOCTGroupMemberProofClaimLifetime = 30.0 * 24.0 * 60.0 * 60.0;
const NSTimeInterval kOCTGroupMemberProofQuietInterval = 24.0 * 60.0 * 60.0;
const NSTimeInterval kOCTGroupMemberProofAnswerWindow = 60.0;
const NSUInteger kOCTGroupMemberProofAnswerLimit = 30;
const NSTimeInterval kOCTGroupMemberProofInvitationLifetime = 30.0 * 24.0 * 60.0 * 60.0;

static const uint8_t kOCTGroupMemberProofVersion = 1;
static const NSUInteger kOCTGroupMemberProofSubjectLength = 32;
static const char kOCTGroupMemberProofPrefix[] = "KQ member proof 1";

static BOOL OCTGroupMemberProofKnowsWhy(uint8_t why)
{
    return why == OCTGroupMemberProofWhyQuestion || why == OCTGroupMemberProofWhyYes || why == OCTGroupMemberProofWhyNo;
}

@implementation OCTGroupMemberProofPacket

- (instancetype)initWithWhy:(OCTGroupMemberProofWhy)why subject:(NSData *)subject
{
    self = [super init];
    if (self) {
        _why = why;
        _subject = [subject copy];
    }
    return self;
}

@end

@implementation OCTGroupMemberProof

+ (nullable NSData *)subjectWithChatIdHex:(NSString *)chatIdHex memberPublicKeyHex:(NSString *)memberPublicKeyHex
{
    NSData *chatId = OCTGroupContactBytes(chatIdHex, kOCTGroupMemberProofSubjectLength);
    NSData *member = OCTGroupContactBytes(memberPublicKeyHex, kOCTGroupMemberProofSubjectLength);
    if (chatId == nil || member == nil) {
        return nil;
    }
    NSMutableData *input = [NSMutableData dataWithBytes:kOCTGroupMemberProofPrefix
                                                 length:sizeof(kOCTGroupMemberProofPrefix) - 1];
    [input appendData:chatId];
    [input appendData:member];
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256(input.bytes, (CC_LONG)input.length, digest);
    return [NSData dataWithBytes:digest length:CC_SHA256_DIGEST_LENGTH];
}

+ (nullable NSData *)packetWithWhy:(OCTGroupMemberProofWhy)why subject:(NSData *)subject
{
    if (subject.length != kOCTGroupMemberProofSubjectLength || ! OCTGroupMemberProofKnowsWhy(why)) {
        return nil;
    }
    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTGroupMemberProofPacketLength];
    const uint8_t header[5] = {kOCTGroupInviteMemberPacketId, 'K', 'Q', kOCTGroupMemberProofVersion, why};
    [packet appendBytes:header length:sizeof(header)];
    [packet appendData:subject];
    return packet;
}

+ (nullable OCTGroupMemberProofPacket *)parseBytes:(const uint8_t *)bytes length:(size_t)length
{
    if (bytes == NULL || length != kOCTGroupMemberProofPacketLength || bytes[0] != kOCTGroupInviteMemberPacketId
        || bytes[1] != 'K' || bytes[2] != 'Q' || bytes[3] != kOCTGroupMemberProofVersion
        || ! OCTGroupMemberProofKnowsWhy(bytes[4])) {
        return nil;
    }
    return [[OCTGroupMemberProofPacket alloc] initWithWhy:(OCTGroupMemberProofWhy)bytes[4]
                                                  subject:[NSData dataWithBytes:bytes + 5
                                                                         length:kOCTGroupMemberProofSubjectLength]];
}

+ (BOOL)answersYesToSubject:(NSData *)subject heldGroups:(NSDictionary<NSString *, NSArray<NSString *> *> *)heldGroups
{
    if (subject.length != kOCTGroupMemberProofSubjectLength) {
        return NO;
    }
    for (NSString *chatIdHex in heldGroups) {
        for (NSString *key in heldGroups[chatIdHex]) {
            if ([[self subjectWithChatIdHex:chatIdHex memberPublicKeyHex:key] isEqualToData:subject]) {
                return YES;
            }
        }
    }
    return NO;
}

+ (OCTGroupMemberProofClaimActions)actionsForEvent:(OCTGroupMemberProofEvent)event
                                           contact:(BOOL)contact
                                            linked:(BOOL)linked
                                      offerMatches:(BOOL)offerMatches
                                    claimWithoutId:(BOOL)claimWithoutId
{
    switch (event) {
        case OCTGroupMemberProofEventOffer:
            if (! contact) {
                return OCTGroupMemberProofClaimActionCard;
            }
            if (linked) {
                return OCTGroupMemberProofClaimActionAcceptNow | OCTGroupMemberProofClaimActionKeepId;
            }
            return OCTGroupMemberProofClaimActionClaim | OCTGroupMemberProofClaimActionAcceptWaits
                | OCTGroupMemberProofClaimActionAsk;
        case OCTGroupMemberProofEventCardAccept:
            if (linked) {
                return OCTGroupMemberProofClaimActionAcceptNow | OCTGroupMemberProofClaimActionKeepId;
            }
            return OCTGroupMemberProofClaimActionAcceptNow | OCTGroupMemberProofClaimActionClaim
                | OCTGroupMemberProofClaimActionAsk
                | (contact ? 0 : (OCTGroupMemberProofClaimActionRequest | OCTGroupMemberProofClaimActionMadeByExchange));
        case OCTGroupMemberProofEventAccept:
            if (! offerMatches) {
                return claimWithoutId ? OCTGroupMemberProofClaimActionFillId : 0;
            }
            if (! contact) {
                // The offer waits for their own request with its nonce: an accept adds nobody.
                return 0;
            }
            if (linked) {
                return OCTGroupMemberProofClaimActionTakeOffer | OCTGroupMemberProofClaimActionKeepId;
            }
            return OCTGroupMemberProofClaimActionTakeOffer | OCTGroupMemberProofClaimActionClaim
                | OCTGroupMemberProofClaimActionAsk;
        case OCTGroupMemberProofEventRequest:
            if (! offerMatches) {
                return OCTGroupMemberProofClaimActionPlainRequest;
            }
            return OCTGroupMemberProofClaimActionTakeOffer | OCTGroupMemberProofClaimActionAddContact
                | OCTGroupMemberProofClaimActionClaim | OCTGroupMemberProofClaimActionMadeByExchange
                | OCTGroupMemberProofClaimActionAsk;
    }
    return 0;
}

+ (OCTGroupMemberProofAnswerActions)actionsForAnswerYes:(BOOL)yes
                                            acceptWaits:(BOOL)acceptWaits
                                           memberOnline:(BOOL)memberOnline
                                         madeByExchange:(BOOL)madeByExchange
                                             otherLinks:(BOOL)otherLinks
                                                idKnown:(BOOL)idKnown
{
    if (! yes) {
        return OCTGroupMemberProofAnswerActionDrop | OCTGroupMemberProofAnswerActionQuiet
            | (madeByExchange && ! otherLinks ? OCTGroupMemberProofAnswerActionRemoveContact : 0);
    }
    OCTGroupMemberProofAnswerActions actions = OCTGroupMemberProofAnswerActionLink;
    if (idKnown) {
        actions |= OCTGroupMemberProofAnswerActionKeepId;
    }
    if (acceptWaits) {
        actions |= memberOnline ? OCTGroupMemberProofAnswerActionAcceptNow : OCTGroupMemberProofAnswerActionAcceptStillWaits;
    }
    return actions;
}

+ (BOOL)mayAskOnline:(BOOL)online askedThisConnection:(BOOL)askedThisConnection linked:(BOOL)linked
{
    return online && ! askedThisConnection && ! linked;
}

+ (BOOL)keptOnArrivalDeniedAgo:(NSTimeInterval)deniedAgo
{
    return deniedAgo < 0 || deniedAgo >= kOCTGroupMemberProofQuietInterval;
}

+ (BOOL)keptLineExists:(BOOL)exists confirmed:(BOOL)confirmed since:(NSTimeInterval)since
{
    return exists && ! confirmed && since == 0;
}

+ (BOOL)reofferLinked:(BOOL)linked
              contact:(BOOL)contact
          keptSelfKey:(NSString *)keptSelfKey
           selfKeyNow:(NSString *)selfKeyNow
     keptSelfKeyAfter:(NSString *_Nullable *_Nullable)keptSelfKeyAfter
{
    NSString *kept = keptSelfKey ?: @"";
    if (! linked || ! contact) {
        if (keptSelfKeyAfter) {
            *keptSelfKeyAfter = kept;
        }
        return NO;
    }
    NSString *now = (selfKeyNow ?: @"").uppercaseString;
    if (keptSelfKeyAfter) {
        *keptSelfKeyAfter = now;
    }
    return kept.length > 0 && [kept caseInsensitiveCompare:now] != NSOrderedSame;
}

+ (OCTGroupMemberProofClaimActions)actionsForOfferToContact:(BOOL)contact linked:(BOOL)linked
{
    if (! contact) {
        return 0;
    }
    return [self actionsForEvent:OCTGroupMemberProofEventOffer
                         contact:YES
                          linked:linked
                    offerMatches:NO
                  claimWithoutId:NO];
}

+ (BOOL)startsOfferToContactWithWhy:(uint8_t)why
                           recorded:(BOOL)recorded
                         invitedAgo:(NSTimeInterval)invitedAgo
                             linked:(BOOL)linked
                         offerWaits:(BOOL)offerWaits
                            blocked:(BOOL)blocked
                             hidden:(BOOL)hidden
                        takesRecord:(nullable BOOL *)takesRecord
{
    // Why 02 leaves the record waiting for a why 01; the first why 01 takes it, whatever follows.
    const BOOL takes = why == OCTGroupInviteMemberReasonJoined && recorded;
    if (takesRecord) {
        *takesRecord = takes;
    }
    const BOOL kept = invitedAgo < kOCTGroupMemberProofInvitationLifetime;
    return takes && kept && ! (linked || offerWaits || blocked || hidden);
}

@end

@interface OCTGroupMemberProofAnswerGate ()

@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<NSNumber *> *> *answered;

@end

@implementation OCTGroupMemberProofAnswerGate

- (instancetype)init
{
    self = [super init];
    if (self) {
        _answered = [NSMutableDictionary dictionary];
    }
    return self;
}

- (BOOL)admitContact:(NSString *)contactPublicKeyHex at:(NSTimeInterval)now
{
    @synchronized(self) {
        NSString *contact = contactPublicKeyHex.uppercaseString;
        NSMutableArray<NSNumber *> *recent = [NSMutableArray array];
        for (NSNumber *at in self.answered[contact]) {
            if (now - at.doubleValue < kOCTGroupMemberProofAnswerWindow) {
                [recent addObject:at];
            }
        }
        if (recent.count >= kOCTGroupMemberProofAnswerLimit) {
            self.answered[contact] = recent;
            return NO;
        }
        [recent addObject:@(now)];
        // The windows of the others are long over by then: start again rather than grow.
        if (self.answered[contact] == nil && self.answered.count >= 1024) {
            [self.answered removeAllObjects];
        }
        self.answered[contact] = recent;
        return YES;
    }
}

@end

