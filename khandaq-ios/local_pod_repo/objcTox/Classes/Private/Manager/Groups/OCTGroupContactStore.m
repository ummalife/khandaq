// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTGroupContactStore.h"
#import "OCTRealmManager.h"
#import "OCTTox.h"

const NSTimeInterval kOCTGroupContactOfferLifetime = 30.0 * 24.0 * 3600.0;
const NSUInteger kOCTGroupContactAnsweredOffersMax = 256;

BOOL OCTGroupContactSendPacket(OCTTox *tox, OCTToxGroupNumber groupNumber, uint32_t peerId, OCTGroupContactPacketKind kind, NSString *nonceHex)
{
    NSData *packet = [OCTGroupContactExchange packetWithKind:kind addressHex:tox.userAddress ?: @"" nonceHex:nonceHex];
    if (packet == nil) {
        return NO;
    }
    return [tox groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId lossless:YES error:nil];
}

NSString *OCTGroupContactLocalizedString(NSString *key, NSString *fallback, NSString *argument)
{
    // The one argument goes in by replacement, not as a format: the string is the app's, the argument a name
    // someone chose.
    NSString *text = [[NSBundle mainBundle] localizedStringForKey:key value:fallback table:nil];
    if ([text rangeOfString:@"%@"].location == NSNotFound) {
        text = fallback;
    }
    return [text stringByReplacingOccurrencesOfString:@"%@" withString:argument ?: @""];
}

// The rows of the key/value table, one namespace each.
static NSString *const kOCTGroupContactOutPrefix = @"kqgcout|";
static NSString *const kOCTGroupContactInPrefix = @"kqgcin|";
static NSString *const kOCTGroupContactLinkPrefix = @"kqgclink|";
static NSString *const kOCTGroupContactNamePrefix = @"kqgcname|";
// KHANDAQ (#48 packet copies): kqgcans|<group>|<member>|<nonce>, lower case, the time it was answered.
static NSString *const kOCTGroupContactAnsweredPrefix = @"kqgcans|";
// KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md): kqgcclaim|<group>|<member>, a claim no client of before reads;
// a link of kqgclink carries "v" 1 once its contact confirmed it. kqgcdeny|<group>|<member>|<contact>: when that
// contact said no about that member.
static NSString *const kOCTGroupContactClaimPrefix = @"kqgcclaim|";
static NSString *const kOCTGroupContactDenialPrefix = @"kqgcdeny|";
// KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): kqgcoutc|<group>|<member>, an offer to a contact (63)
// in a row of its own, which a client of before never reads, so that it never goes from one as an offer 61 to a key a
// contact may have named falsely. One offer per member all the same: writing one row of a member removes the other.
static NSString *const kOCTGroupContactOutToContactPrefix = @"kqgcoutc|";
// KHANDAQ (GRP-23): kqgcinv|<group>|<contact>, when toxcore took our invitation of that contact to that group.
static NSString *const kOCTGroupContactInvitationPrefix = @"kqgcinv|";

static NSString *OCTGroupContactString(NSDictionary *fields, NSString *key)
{
    id value = fields[key];
    return [value isKindOfClass:[NSString class]] ? value : @"";
}

static NSTimeInterval OCTGroupContactTime(NSDictionary *fields, NSString *key)
{
    id value = fields[key];
    return [value isKindOfClass:[NSNumber class]] ? [value doubleValue] : 0;
}

/// KHANDAQ (SEC-08): a row of kqgclink its contact confirmed.
static BOOL OCTGroupContactConfirmed(NSDictionary *fields)
{
    return OCTGroupContactTime(fields, @"v") > 0;
}

@implementation OCTGroupContactPendingOffer

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting
                                silent:(BOOL)silent
            invitedContactPublicKeyHex:(nullable NSString *)invitedContactPublicKeyHex
{
    self = [super init];
    if (self) {
        _groupChatIdHex = [groupChatIdHex.lowercaseString copy];
        _memberPublicKeyHex = [memberPublicKeyHex.lowercaseString copy];
        _memberName = [memberName copy];
        _nonceHex = [nonceHex.lowercaseString copy];
        _sentAt = sentAt;
        _waiting = waiting;
        _silent = silent;
        _invitedContactPublicKeyHex = [(invitedContactPublicKeyHex ?: @"").uppercaseString copy];
    }
    return self;
}

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting
                                silent:(BOOL)silent
{
    return [self initWithGroupChatIdHex:groupChatIdHex
                     memberPublicKeyHex:memberPublicKeyHex
                             memberName:memberName
                               nonceHex:nonceHex
                                 sentAt:sentAt
                                waiting:waiting
                                 silent:silent
             invitedContactPublicKeyHex:nil];
}

- (OCTGroupContactPacketKind)kind
{
    return self.invitedContactPublicKeyHex.length > 0
        ? OCTGroupContactPacketKindOfferToContact
        : OCTGroupContactPacketKindOffer;
}

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting
{
    return [self initWithGroupChatIdHex:groupChatIdHex
                     memberPublicKeyHex:memberPublicKeyHex
                             memberName:memberName
                               nonceHex:nonceHex
                                 sentAt:sentAt
                                waiting:waiting
                                 silent:NO];
}

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
{
    return [self initWithGroupChatIdHex:groupChatIdHex
                     memberPublicKeyHex:memberPublicKeyHex
                             memberName:memberName
                               nonceHex:nonceHex
                                 sentAt:sentAt
                                waiting:NO];
}

@end

@implementation OCTGroupContactIncomingOffer

- (instancetype)initWithContactAddressHex:(NSString *)contactAddressHex
                                 nonceHex:(NSString *)nonceHex
                           groupChatIdHex:(NSString *)groupChatIdHex
                                groupName:(NSString *)groupName
                       memberPublicKeyHex:(NSString *)memberPublicKeyHex
                               memberName:(NSString *)memberName
                               receivedAt:(NSTimeInterval)receivedAt
{
    self = [super init];
    if (self) {
        _contactAddressHex = [contactAddressHex.uppercaseString copy];
        _contactPublicKeyHex = [[_contactAddressHex substringToIndex:MIN((NSUInteger)64, _contactAddressHex.length)] copy];
        _nonceHex = [nonceHex.lowercaseString copy];
        _groupChatIdHex = [groupChatIdHex.lowercaseString copy];
        _groupName = [groupName copy];
        _memberPublicKeyHex = [memberPublicKeyHex.lowercaseString copy];
        _memberName = [memberName copy];
        _receivedAt = receivedAt;
    }
    return self;
}

- (OCTGroupContactOffer *)offer
{
    return [[OCTGroupContactOffer alloc] initWithMemberName:self.memberName
                                                  groupName:self.groupName
                                             groupChatIdHex:self.groupChatIdHex
                                         memberPublicKeyHex:self.memberPublicKeyHex];
}

@end

@implementation OCTGroupContactLink

- (instancetype)initWithContactPublicKeyHex:(NSString *)contactPublicKeyHex contactAddressHex:(nullable NSString *)contactAddressHex
{
    self = [super init];
    if (self) {
        _contactPublicKeyHex = [contactPublicKeyHex.uppercaseString copy];
        _contactAddressHex = contactAddressHex.length > 0 ? [contactAddressHex.uppercaseString copy] : nil;
    }
    return self;
}

@end

@implementation OCTGroupContactClaim

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                   contactPublicKeyHex:(NSString *)contactPublicKeyHex
                     contactAddressHex:(nullable NSString *)contactAddressHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                           acceptWaits:(BOOL)acceptWaits
                        madeByExchange:(BOOL)madeByExchange
                                 since:(NSTimeInterval)since
                             confirmed:(BOOL)confirmed
                            selfKeyHex:(NSString *)selfKeyHex
{
    self = [super init];
    if (self) {
        _groupChatIdHex = [groupChatIdHex.lowercaseString copy];
        _memberPublicKeyHex = [memberPublicKeyHex.lowercaseString copy];
        _contactPublicKeyHex = [contactPublicKeyHex.uppercaseString copy];
        _contactAddressHex = contactAddressHex.length > 0 ? [contactAddressHex.uppercaseString copy] : nil;
        _memberName = [memberName ?: @"" copy];
        _nonceHex = [(nonceHex ?: @"").lowercaseString copy];
        _acceptWaits = acceptWaits;
        _madeByExchange = madeByExchange;
        _since = since;
        _confirmed = confirmed;
        _selfKeyHex = [(selfKeyHex ?: @"").uppercaseString copy];
    }
    return self;
}

@end

@interface OCTGroupContactStore ()

@property (nonatomic, strong, readonly) OCTRealmManager *realmManager;

@end

@implementation OCTGroupContactStore

- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager
{
    self = [super init];
    if (self) {
        _realmManager = realmManager;
    }
    return self;
}

#pragma mark - Rows

+ (NSString *)memberKeyWithPrefix:(NSString *)prefix member:(NSString *)memberPublicKeyHex group:(NSString *)groupChatIdHex
{
    return [NSString stringWithFormat:@"%@%@|%@", prefix, groupChatIdHex.lowercaseString, memberPublicKeyHex.lowercaseString];
}

+ (NSString *)contactKeyWithPrefix:(NSString *)prefix contact:(NSString *)contactPublicKeyHex
{
    return [prefix stringByAppendingString:contactPublicKeyHex.uppercaseString];
}

- (void)write:(NSDictionary *)fields forKey:(NSString *)key
{
    NSData *json = [NSJSONSerialization dataWithJSONObject:fields options:0 error:nil];
    NSString *value = json ? [[NSString alloc] initWithData:json encoding:NSUTF8StringEncoding] : nil;
    if (value.length > 0) {
        [self.realmManager setNgcValue:value forKey:key];
    }
}

+ (nullable NSDictionary *)fieldsFromValue:(nullable NSString *)value
{
    NSData *data = [value dataUsingEncoding:NSUTF8StringEncoding];
    if (data.length == 0) {
        return nil;
    }
    id fields = [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];
    return [fields isKindOfClass:[NSDictionary class]] ? fields : nil;
}

- (nullable NSDictionary *)fieldsForKey:(NSString *)key
{
    return [OCTGroupContactStore fieldsFromValue:[self.realmManager ngcValueForKey:key]];
}

#pragma mark - Offers we sent

+ (nullable OCTGroupContactPendingOffer *)pendingOfferFromFields:(nullable NSDictionary *)fields
{
    if (fields == nil) {
        return nil;
    }
    OCTGroupContactPendingOffer *offer = [[OCTGroupContactPendingOffer alloc]
            initWithGroupChatIdHex:OCTGroupContactString(fields, @"g")
                memberPublicKeyHex:OCTGroupContactString(fields, @"k")
                        memberName:OCTGroupContactString(fields, @"n")
                          nonceHex:OCTGroupContactString(fields, @"o")
                            sentAt:OCTGroupContactTime(fields, @"t")
                           waiting:OCTGroupContactTime(fields, @"w") > 0
                            silent:OCTGroupContactTime(fields, @"q") > 0
        invitedContactPublicKeyHex:OCTGroupContactString(fields, @"c")];
    if (offer.groupChatIdHex.length != 64 || offer.memberPublicKeyHex.length != 64 || offer.nonceHex.length != 16) {
        return nil;
    }
    return offer;
}

/// The rows of the offers we sent: those of Add to contacts and of section 7, then those to a contact (GRP-23).
+ (NSArray<NSString *> *)pendingOfferPrefixes
{
    return @[kOCTGroupContactOutPrefix, kOCTGroupContactOutToContactPrefix];
}

+ (NSString *)pendingOfferKeyOfOffer:(OCTGroupContactPendingOffer *)offer
{
    NSString *prefix = offer.kind == OCTGroupContactPacketKindOfferToContact
        ? kOCTGroupContactOutToContactPrefix
        : kOCTGroupContactOutPrefix;
    return [self memberKeyWithPrefix:prefix member:offer.memberPublicKeyHex group:offer.groupChatIdHex];
}

/// The key of the row that holds our offer to that member of that group, of either kind, and its fields; nil for none.
/// The caller holds the lock.
- (nullable NSString *)pendingOfferKeyForMember:(NSString *)memberPublicKeyHex
                                        inGroup:(NSString *)groupChatIdHex
                                         fields:(NSDictionary *_Nullable *_Nullable)fields
{
    for (NSString *prefix in [OCTGroupContactStore pendingOfferPrefixes]) {
        NSString *key = [OCTGroupContactStore memberKeyWithPrefix:prefix
                                                           member:memberPublicKeyHex
                                                            group:groupChatIdHex];
        NSDictionary *found = [self fieldsForKey:key];
        if (found != nil) {
            if (fields) {
                *fields = found;
            }
            return key;
        }
    }
    return nil;
}

/// The rows of the offers we sent, of both kinds: of that group (its chat id and "|"), or of every group for "".
- (NSDictionary<NSString *, NSString *> *)pendingOfferRowsWithGroupPrefix:(NSString *)groupPrefix
{
    NSMutableDictionary<NSString *, NSString *> *rows = [NSMutableDictionary dictionary];
    for (NSString *prefix in [OCTGroupContactStore pendingOfferPrefixes]) {
        NSString *rowPrefix = [prefix stringByAppendingString:groupPrefix];
        [rows addEntriesFromDictionary:[self.realmManager ngcValuesWithKeyPrefix:rowPrefix]];
    }
    return rows;
}

+ (BOOL)isAlive:(OCTGroupContactPendingOffer *)offer at:(NSTimeInterval)now
{
    return now - offer.sentAt < kOCTGroupContactOfferLifetime;
}

/// The lock of the offers we sent, whichever store reads them (a store is made where it is needed; the rows are one
/// table). objcTox hands both answers to an offer over on the main queue, one after the other; the lock keeps reading
/// an offer and dropping it one step for any caller all the same.
static NSObject *OCTGroupContactPendingOffersLock(void)
{
    static NSObject *lock;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        lock = [NSObject new];
    });
    return lock;
}

- (void)savePendingOffer:(OCTGroupContactPendingOffer *)offer
{
    NSString *key = [OCTGroupContactStore pendingOfferKeyOfOffer:offer];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        // One offer per member: the row of the other kind goes (GRP-23).
        for (NSString *prefix in [OCTGroupContactStore pendingOfferPrefixes]) {
            NSString *other = [OCTGroupContactStore memberKeyWithPrefix:prefix
                                                                 member:offer.memberPublicKeyHex
                                                                  group:offer.groupChatIdHex];
            if (! [other isEqualToString:key]) {
                [self.realmManager removeNgcValueForKey:other];
            }
        }
        [self writePendingOffer:offer forKey:key];
    }
}

/// The row of an offer; the caller holds the lock. An offer that went has no "w": the rows written before offers could
/// wait read as offers that went.
- (void)writePendingOffer:(OCTGroupContactPendingOffer *)offer forKey:(NSString *)key
{
    NSMutableDictionary *fields = [@{
        @"g": offer.groupChatIdHex,
        @"k": offer.memberPublicKeyHex,
        @"n": offer.memberName ?: @"",
        @"o": offer.nonceHex,
        @"t": @(offer.sentAt),
    } mutableCopy];
    if (offer.waiting) {
        fields[@"w"] = @1;
    }
    if (offer.silent) {
        fields[@"q"] = @1;
    }
    if (offer.invitedContactPublicKeyHex.length > 0) {
        fields[@"c"] = offer.invitedContactPublicKeyHex;
    }
    [self write:fields forKey:key];
}

- (nullable OCTGroupContactPendingOffer *)takePendingOfferToMember:(NSString *)memberPublicKeyHex
                                                           inGroup:(NSString *)groupChatIdHex
                                                          nonceHex:(NSString *)nonceHex
                                                                at:(NSTimeInterval)now
{
    NSString *member = memberPublicKeyHex.lowercaseString;
    NSString *group = groupChatIdHex.lowercaseString;
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSDictionary *fields = nil;
        NSString *key = [self pendingOfferKeyForMember:member inGroup:group fields:&fields];
        OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:fields];
        if (offer == nil) {
            return nil;
        }
        if (! [OCTGroupContactStore isAlive:offer at:now]) {
            [self.realmManager removeNgcValueForKey:key];
            return nil;
        }
        // An offer that waits has not gone: nothing can answer it yet (DESIGN-contact-ids.md §3).
        if (offer.waiting
            || ! [offer.memberPublicKeyHex isEqualToString:member]
            || ! [offer.groupChatIdHex isEqualToString:group]
            || ! [offer.nonceHex isEqualToString:nonceHex.lowercaseString]) {
            return nil;
        }
        [self.realmManager removeNgcValueForKey:key];
        return offer;
    }
}

- (nullable OCTGroupContactPendingOffer *)takePendingOfferWithNonceHex:(NSString *)nonceHex at:(NSTimeInterval)now
{
    NSString *wanted = nonceHex.lowercaseString;
    if (wanted.length != 16) {
        return nil;
    }
    @synchronized(OCTGroupContactPendingOffersLock()) {
        // KHANDAQ (GRP-23, section 13): only an offer 61 asked its member to become a contact. A request marked with
        // the nonce of an offer to a contact (63, kqgcoutc) is an ordinary request, and that offer stays for its
        // accept.
        NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactOutPrefix];
        for (NSString *key in rows) {
            OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[OCTGroupContactStore fieldsFromValue:rows[key]]];
            if (offer == nil || offer.waiting || offer.kind != OCTGroupContactPacketKindOffer
                || ! [offer.nonceHex isEqualToString:wanted]) {
                continue;
            }
            [self.realmManager removeNgcValueForKey:key];
            return [OCTGroupContactStore isAlive:offer at:now] ? offer : nil;
        }
        return nil;
    }
}

- (void)removePendingOfferToMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    @synchronized(OCTGroupContactPendingOffersLock()) {
        for (NSString *prefix in [OCTGroupContactStore pendingOfferPrefixes]) {
            [self.realmManager removeNgcValueForKey:[OCTGroupContactStore memberKeyWithPrefix:prefix
                                                                                       member:memberPublicKeyHex
                                                                                        group:groupChatIdHex]];
        }
    }
}

- (nullable OCTGroupContactPendingOffer *)pendingOfferToMember:(NSString *)memberPublicKeyHex
                                                       inGroup:(NSString *)groupChatIdHex
                                                            at:(NSTimeInterval)now
{
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSDictionary *fields = nil;
        NSString *key = [self pendingOfferKeyForMember:memberPublicKeyHex inGroup:groupChatIdHex fields:&fields];
        OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:fields];
        if (offer != nil && ! [OCTGroupContactStore isAlive:offer at:now]) {
            [self.realmManager removeNgcValueForKey:key];
            return nil;
        }
        return offer;
    }
}

- (NSArray<OCTGroupContactPendingOffer *> *)pendingOffersInGroup:(NSString *)groupChatIdHex at:(NSTimeInterval)now
{
    NSString *groupPrefix = [groupChatIdHex.lowercaseString stringByAppendingString:@"|"];
    NSMutableArray<OCTGroupContactPendingOffer *> *offers = [NSMutableArray array];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSDictionary<NSString *, NSString *> *rows = [self pendingOfferRowsWithGroupPrefix:groupPrefix];
        for (NSString *key in rows) {
            OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[OCTGroupContactStore fieldsFromValue:rows[key]]];
            if (offer == nil) {
                continue;
            }
            if (! [OCTGroupContactStore isAlive:offer at:now]) {
                [self.realmManager removeNgcValueForKey:key];
                continue;
            }
            [offers addObject:offer];
        }
    }
    return offers;
}

- (BOOL)markWaitingOfferSentToMember:(NSString *)memberPublicKeyHex
                             inGroup:(NSString *)groupChatIdHex
                            nonceHex:(NSString *)nonceHex
                              sentAt:(NSTimeInterval)sentAt
{
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSDictionary *fields = nil;
        NSString *key = [self pendingOfferKeyForMember:memberPublicKeyHex inGroup:groupChatIdHex fields:&fields];
        OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:fields];
        if (offer == nil || ! offer.waiting || ! [offer.nonceHex isEqualToString:nonceHex.lowercaseString]) {
            return NO;
        }
        OCTGroupContactPendingOffer *sent = [[OCTGroupContactPendingOffer alloc]
                initWithGroupChatIdHex:offer.groupChatIdHex
                    memberPublicKeyHex:offer.memberPublicKeyHex
                            memberName:offer.memberName
                              nonceHex:offer.nonceHex
                                sentAt:sentAt
                               waiting:NO
                                silent:offer.silent
            invitedContactPublicKeyHex:offer.invitedContactPublicKeyHex];
        [self writePendingOffer:sent forKey:key];
        return YES;
    }
}

- (void)removeWaitingOffersInGroup:(NSString *)groupChatIdHex
{
    NSString *groupPrefix = [groupChatIdHex.lowercaseString stringByAppendingString:@"|"];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSDictionary<NSString *, NSString *> *rows = [self pendingOfferRowsWithGroupPrefix:groupPrefix];
        for (NSString *key in rows) {
            OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[OCTGroupContactStore fieldsFromValue:rows[key]]];
            if (offer.waiting) {
                [self.realmManager removeNgcValueForKey:key];
            }
        }
    }
}

#pragma mark - Our invitations of contacts (GRP-23)

+ (nullable NSString *)invitationKeyOfContact:(NSString *)contactPublicKeyHex toGroup:(NSString *)groupChatIdHex
{
    if (contactPublicKeyHex.length != 64 || groupChatIdHex.length != 64) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@%@|%@", kOCTGroupContactInvitationPrefix, groupChatIdHex.lowercaseString,
            contactPublicKeyHex.uppercaseString];
}

- (void)noteInvitationOfContact:(NSString *)contactPublicKeyHex
                        toGroup:(NSString *)groupChatIdHex
                             at:(NSTimeInterval)now
{
    NSString *key = [OCTGroupContactStore invitationKeyOfContact:contactPublicKeyHex toGroup:groupChatIdHex];
    if (key == nil) {
        return;
    }
    @synchronized(OCTGroupContactPendingOffersLock()) {
        // The records that can start nothing any more go; they are of this device alone, and a few at most.
        NSDictionary<NSString *, NSString *> *rows =
            [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactInvitationPrefix];
        for (NSString *old in rows) {
            const NSTimeInterval at = rows[old].doubleValue;
            if (at <= 0 || now - at >= kOCTGroupMemberProofInvitationLifetime) {
                [self.realmManager removeNgcValueForKey:old];
            }
        }
        [self.realmManager setNgcValue:[NSString stringWithFormat:@"%.6f", now] forKey:key];
    }
}

- (BOOL)invitationOfContact:(NSString *)contactPublicKeyHex
                    toGroup:(NSString *)groupChatIdHex
                  invitedAt:(nullable NSTimeInterval *)invitedAt
{
    NSString *key = [OCTGroupContactStore invitationKeyOfContact:contactPublicKeyHex toGroup:groupChatIdHex];
    NSString *value = key != nil ? [self.realmManager ngcValueForKey:key] : nil;
    if (value.length == 0) {
        return NO;
    }
    if (invitedAt) {
        *invitedAt = value.doubleValue;
    }
    return YES;
}

- (void)removeInvitationOfContact:(NSString *)contactPublicKeyHex toGroup:(NSString *)groupChatIdHex
{
    NSString *key = [OCTGroupContactStore invitationKeyOfContact:contactPublicKeyHex toGroup:groupChatIdHex];
    if (key != nil) {
        [self.realmManager removeNgcValueForKey:key];
    }
}

- (void)forgetInvitationsInGroup:(NSString *)groupChatIdHex
{
    if (groupChatIdHex.length != 64) {
        return;
    }
    NSString *group = groupChatIdHex.lowercaseString;
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSString *records = [NSString stringWithFormat:@"%@%@|", kOCTGroupContactInvitationPrefix, group];
        NSString *offers = [NSString stringWithFormat:@"%@%@|", kOCTGroupContactOutToContactPrefix, group];
        for (NSString *prefix in @[records, offers]) {
            for (NSString *key in [[self.realmManager ngcValuesWithKeyPrefix:prefix] allKeys]) {
                [self.realmManager removeNgcValueForKey:key];
            }
        }
    }
}

- (void)forgetInvitationsOfContact:(NSString *)contactPublicKeyHex
{
    if (contactPublicKeyHex.length != 64) {
        return;
    }
    NSString *contact = contactPublicKeyHex.uppercaseString;
    NSString *suffix = [@"|" stringByAppendingString:contact];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        for (NSString *key in [[self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactInvitationPrefix] allKeys]) {
            if ([key hasSuffix:suffix]) {
                [self.realmManager removeNgcValueForKey:key];
            }
        }
        NSDictionary<NSString *, NSString *> *rows =
            [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactOutToContactPrefix];
        for (NSString *key in rows) {
            NSDictionary *fields = [OCTGroupContactStore fieldsFromValue:rows[key]];
            OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:fields];
            if (offer == nil || [offer.invitedContactPublicKeyHex isEqualToString:contact]) {
                [self.realmManager removeNgcValueForKey:key];
            }
        }
    }
}

#pragma mark - Offers we received

- (void)saveIncomingOffer:(OCTGroupContactIncomingOffer *)offer
{
    [self write:@{
        @"a": offer.contactAddressHex,
        @"o": offer.nonceHex,
        @"g": offer.groupChatIdHex,
        @"gn": offer.groupName ?: @"",
        @"k": offer.memberPublicKeyHex,
        @"n": offer.memberName ?: @"",
        @"t": @(offer.receivedAt),
    } forKey:[OCTGroupContactStore contactKeyWithPrefix:kOCTGroupContactInPrefix contact:offer.contactPublicKeyHex]];
}

- (nullable OCTGroupContactIncomingOffer *)incomingOfferFromContact:(NSString *)contactPublicKeyHex
{
    if (contactPublicKeyHex.length == 0) {
        return nil;
    }
    NSDictionary *fields = [self fieldsForKey:[OCTGroupContactStore contactKeyWithPrefix:kOCTGroupContactInPrefix contact:contactPublicKeyHex]];
    if (fields == nil) {
        return nil;
    }
    OCTGroupContactIncomingOffer *offer = [[OCTGroupContactIncomingOffer alloc] initWithContactAddressHex:OCTGroupContactString(fields, @"a")
                                                                                                 nonceHex:OCTGroupContactString(fields, @"o")
                                                                                           groupChatIdHex:OCTGroupContactString(fields, @"g")
                                                                                                groupName:OCTGroupContactString(fields, @"gn")
                                                                                       memberPublicKeyHex:OCTGroupContactString(fields, @"k")
                                                                                               memberName:OCTGroupContactString(fields, @"n")
                                                                                               receivedAt:OCTGroupContactTime(fields, @"t")];
    if (! [OCTGroupContactExchange isValidAddressHex:offer.contactAddressHex]
        || ! [offer.contactPublicKeyHex isEqualToString:contactPublicKeyHex.uppercaseString]
        || offer.nonceHex.length != 16) {
        return nil;
    }
    return offer;
}

- (void)removeIncomingOfferFromContact:(NSString *)contactPublicKeyHex
{
    if (contactPublicKeyHex.length == 0) {
        return;
    }
    [self.realmManager removeNgcValueForKey:[OCTGroupContactStore contactKeyWithPrefix:kOCTGroupContactInPrefix contact:contactPublicKeyHex]];
}

#pragma mark - Offers we answered

+ (nullable NSString *)answeredKeyForMember:(NSString *)memberPublicKeyHex group:(NSString *)groupChatIdHex nonce:(NSString *)nonceHex
{
    if (memberPublicKeyHex.length != 64 || groupChatIdHex.length != 64 || nonceHex.length != 16) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@%@|%@|%@", kOCTGroupContactAnsweredPrefix, groupChatIdHex.lowercaseString,
                                      memberPublicKeyHex.lowercaseString, nonceHex.lowercaseString];
}

/// The lock of the answered offers, whichever store writes them: the bound reads them all after each write.
static NSObject *OCTGroupContactAnsweredOffersLock(void)
{
    static NSObject *lock;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        lock = [NSObject new];
    });
    return lock;
}

- (void)markOfferAnsweredFromMember:(NSString *)memberPublicKeyHex
                            inGroup:(NSString *)groupChatIdHex
                           nonceHex:(NSString *)nonceHex
                                 at:(NSTimeInterval)now
{
    NSString *key = [OCTGroupContactStore answeredKeyForMember:memberPublicKeyHex group:groupChatIdHex nonce:nonceHex];
    if (key == nil) {
        return;
    }
    @synchronized(OCTGroupContactAnsweredOffersLock()) {
        [self.realmManager setNgcValue:[NSString stringWithFormat:@"%.6f", now] forKey:key];
        NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactAnsweredPrefix];
        if (rows.count <= kOCTGroupContactAnsweredOffersMax) {
            return;
        }
        // The oldest answers go first; the one just kept never does.
        NSMutableArray<NSString *> *older = [[rows allKeys] mutableCopy];
        [older removeObject:key];
        [older sortUsingComparator:^NSComparisonResult(NSString *a, NSString *b) {
            double at = [rows[a] doubleValue];
            double bt = [rows[b] doubleValue];
            return at < bt ? NSOrderedAscending : (at > bt ? NSOrderedDescending : [a compare:b]);
        }];
        NSUInteger extra = rows.count - kOCTGroupContactAnsweredOffersMax;
        for (NSUInteger index = 0; index < extra && index < older.count; index++) {
            [self.realmManager removeNgcValueForKey:older[index]];
        }
    }
}

- (BOOL)isOfferAnsweredFromMember:(NSString *)memberPublicKeyHex
                          inGroup:(NSString *)groupChatIdHex
                         nonceHex:(NSString *)nonceHex
{
    NSString *key = [OCTGroupContactStore answeredKeyForMember:memberPublicKeyHex group:groupChatIdHex nonce:nonceHex];
    return key != nil && [self.realmManager ngcValueForKey:key].length > 0;
}

- (void)answerIncomingOfferFromContact:(NSString *)contactPublicKeyHex at:(NSTimeInterval)now
{
    OCTGroupContactIncomingOffer *offer = [self incomingOfferFromContact:contactPublicKeyHex];
    if (offer != nil) {
        [self markOfferAnsweredFromMember:offer.memberPublicKeyHex inGroup:offer.groupChatIdHex nonceHex:offer.nonceHex at:now];
    }
    [self removeIncomingOfferFromContact:contactPublicKeyHex];
}

#pragma mark - Members known as contacts

- (void)saveLink:(OCTGroupContactLink *)link forMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    if (link.contactPublicKeyHex.length != 64 || memberPublicKeyHex.length != 64 || groupChatIdHex.length != 64) {
        return;
    }
    [self write:@{
        @"c": link.contactPublicKeyHex,
        @"a": link.contactAddressHex ?: @"",
        @"v": @1,
    } forKey:[OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactLinkPrefix member:memberPublicKeyHex group:groupChatIdHex]];
}

- (nullable OCTGroupContactLink *)linkForMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    if (memberPublicKeyHex.length != 64 || groupChatIdHex.length != 64) {
        return nil;
    }
    NSDictionary *fields = [self fieldsForKey:[OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactLinkPrefix
                                                                                 member:memberPublicKeyHex
                                                                                  group:groupChatIdHex]];
    NSString *contact = OCTGroupContactString(fields, @"c");
    // KHANDAQ (SEC-08): a link only, which its contact confirmed.
    if (contact.length != 64 || ! OCTGroupContactConfirmed(fields)) {
        return nil;
    }
    NSString *address = OCTGroupContactString(fields, @"a");
    BOOL addressHolds = [OCTGroupContactExchange isValidAddressHex:address]
        && [[address substringToIndex:64] caseInsensitiveCompare:contact] == NSOrderedSame;
    return [[OCTGroupContactLink alloc] initWithContactPublicKeyHex:contact contactAddressHex:addressHolds ? address : nil];
}

- (NSDictionary<NSString *, NSString *> *)contactKeysByMemberInGroup:(NSString *)groupChatIdHex
{
    NSMutableDictionary<NSString *, NSString *> *contacts = [NSMutableDictionary dictionary];
    if (groupChatIdHex.length != 64) {
        return contacts;
    }
    NSString *prefix = [NSString stringWithFormat:@"%@%@|", kOCTGroupContactLinkPrefix, groupChatIdHex.lowercaseString];
    NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:prefix];
    for (NSString *key in rows) {
        NSString *member = [key substringFromIndex:prefix.length];
        // As linkForMember:inGroup: reads a row: a link only, which its contact confirmed.
        NSDictionary *fields = [OCTGroupContactStore fieldsFromValue:rows[key]];
        NSString *contact = OCTGroupContactString(fields, @"c");
        if (member.length == 64 && contact.length == 64 && OCTGroupContactConfirmed(fields)) {
            contacts[member] = contact.uppercaseString;
        }
    }
    return contacts;
}

- (NSDictionary<NSString *, NSArray<NSString *> *> *)membersByGroupForContact:(NSString *)contactPublicKeyHex
{
    NSMutableDictionary<NSString *, NSMutableArray<NSString *> *> *members = [NSMutableDictionary dictionary];
    if (contactPublicKeyHex.length != 64) {
        return members;
    }
    NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactLinkPrefix];
    for (NSString *key in rows) {
        NSDictionary *fields = [OCTGroupContactStore fieldsFromValue:rows[key]];
        NSString *contact = OCTGroupContactString(fields, @"c");
        if (contact.length != 64 || [contact caseInsensitiveCompare:contactPublicKeyHex] != NSOrderedSame
            || ! OCTGroupContactConfirmed(fields)) {
            continue;
        }
        // kqgclink|<group>|<member>
        NSArray<NSString *> *parts = [[key substringFromIndex:kOCTGroupContactLinkPrefix.length] componentsSeparatedByString:@"|"];
        if (parts.count != 2 || parts[0].length != 64 || parts[1].length != 64) {
            continue;
        }
        NSString *group = parts[0].lowercaseString;
        if (members[group] == nil) {
            members[group] = [NSMutableArray array];
        }
        [members[group] addObject:parts[1].lowercaseString];
    }
    return members;
}

#pragma mark - Claims and their proof

/// The lock of the claims and links, whichever store writes them: an answer and a packet of the group may come together.
static NSObject *OCTGroupContactClaimsLock(void)
{
    static NSObject *lock;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        lock = [NSObject new];
    });
    return lock;
}

/// The claim or the link a row holds; `key` names the group and the member after `prefix`.
+ (nullable OCTGroupContactClaim *)claimFromKey:(NSString *)key value:(nullable NSString *)value prefix:(NSString *)prefix
{
    NSArray<NSString *> *parts = [[key substringFromIndex:prefix.length] componentsSeparatedByString:@"|"];
    NSDictionary *fields = [self fieldsFromValue:value];
    NSString *contact = OCTGroupContactString(fields, @"c");
    if (parts.count != 2 || parts[0].length != 64 || parts[1].length != 64 || contact.length != 64) {
        return nil;
    }
    NSString *address = OCTGroupContactString(fields, @"a");
    BOOL addressHolds = [OCTGroupContactExchange isValidAddressHex:address]
        && [[address substringToIndex:64] caseInsensitiveCompare:contact] == NSOrderedSame;
    BOOL link = [prefix isEqualToString:kOCTGroupContactLinkPrefix];
    return [[OCTGroupContactClaim alloc] initWithGroupChatIdHex:parts[0]
                                             memberPublicKeyHex:parts[1]
                                            contactPublicKeyHex:contact
                                              contactAddressHex:addressHolds ? address : nil
                                                     memberName:OCTGroupContactString(fields, @"n")
                                                       nonceHex:OCTGroupContactString(fields, @"o")
                                                    acceptWaits:OCTGroupContactTime(fields, @"w") > 0
                                                 madeByExchange:OCTGroupContactTime(fields, @"m") > 0
                                                          since:OCTGroupContactTime(fields, @"s")
                                                      confirmed:link && OCTGroupContactConfirmed(fields)
                                                     selfKeyHex:OCTGroupContactString(fields, @"k")];
}

/// The fields a claim or a link is written with.
+ (NSDictionary *)fieldsOfClaim:(OCTGroupContactClaim *)claim confirmed:(BOOL)confirmed selfKeyHex:(nullable NSString *)selfKeyHex
{
    NSMutableDictionary *fields = [NSMutableDictionary dictionary];
    fields[@"c"] = claim.contactPublicKeyHex;
    fields[@"a"] = claim.contactAddressHex ?: @"";
    if (claim.memberName.length > 0) {
        fields[@"n"] = claim.memberName;
    }
    if (claim.nonceHex.length > 0) {
        fields[@"o"] = claim.nonceHex;
    }
    if (claim.acceptWaits) {
        fields[@"w"] = @1;
    }
    if (claim.madeByExchange && ! confirmed) {
        fields[@"m"] = @1;
    }
    if (claim.since > 0) {
        fields[@"s"] = @(claim.since);
    }
    if (confirmed) {
        fields[@"v"] = @1;
        if (selfKeyHex.length == 64) {
            fields[@"k"] = selfKeyHex.uppercaseString;
        }
    }
    return fields;
}

- (nullable OCTGroupContactClaim *)recordForMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    if (memberPublicKeyHex.length != 64 || groupChatIdHex.length != 64) {
        return nil;
    }
    for (NSString *prefix in @[kOCTGroupContactClaimPrefix, kOCTGroupContactLinkPrefix]) {
        NSString *key = [OCTGroupContactStore memberKeyWithPrefix:prefix member:memberPublicKeyHex group:groupChatIdHex];
        OCTGroupContactClaim *claim = [OCTGroupContactStore claimFromKey:key value:[self.realmManager ngcValueForKey:key] prefix:prefix];
        if (claim != nil) {
            return claim;
        }
    }
    return nil;
}

- (BOOL)saveClaim:(OCTGroupContactClaim *)claim at:(NSTimeInterval)now
{
    if (claim.groupChatIdHex.length != 64 || claim.memberPublicKeyHex.length != 64 || claim.contactPublicKeyHex.length != 64) {
        return NO;
    }
    @synchronized(OCTGroupContactClaimsLock()) {
        NSTimeInterval deniedAgo = [self deniedAgoOfMember:claim.memberPublicKeyHex
                                                   inGroup:claim.groupChatIdHex
                                                 byContact:claim.contactPublicKeyHex
                                                        at:now];
        if (! [OCTGroupMemberProof keptOnArrivalDeniedAgo:deniedAgo]) {
            return NO;
        }
        OCTGroupContactLink *link = [self linkForMember:claim.memberPublicKeyHex inGroup:claim.groupChatIdHex];
        if (link != nil && [link.contactPublicKeyHex caseInsensitiveCompare:claim.contactPublicKeyHex] == NSOrderedSame) {
            return NO;
        }
        [self write:[OCTGroupContactStore fieldsOfClaim:claim confirmed:NO selfKeyHex:nil]
             forKey:[OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactClaimPrefix
                                                       member:claim.memberPublicKeyHex
                                                        group:claim.groupChatIdHex]];
        // A member kept before the proof is this claim from now on.
        NSString *linkKey = [OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactLinkPrefix
                                                               member:claim.memberPublicKeyHex
                                                                group:claim.groupChatIdHex];
        NSDictionary *before = [self fieldsForKey:linkKey];
        if (before != nil && ! OCTGroupContactConfirmed(before)) {
            [self.realmManager removeNgcValueForKey:linkKey];
        }
        return YES;
    }
}

- (NSArray<OCTGroupContactClaim *> *)claimsOfContact:(NSString *)contactPublicKeyHex
{
    NSMutableArray<OCTGroupContactClaim *> *claims = [NSMutableArray array];
    if (contactPublicKeyHex.length != 64) {
        return claims;
    }
    for (NSString *prefix in @[kOCTGroupContactClaimPrefix, kOCTGroupContactLinkPrefix]) {
        NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:prefix];
        for (NSString *key in rows) {
            OCTGroupContactClaim *claim = [OCTGroupContactStore claimFromKey:key value:rows[key] prefix:prefix];
            if (claim != nil && ! claim.confirmed
                && [claim.contactPublicKeyHex caseInsensitiveCompare:contactPublicKeyHex] == NSOrderedSame) {
                [claims addObject:claim];
            }
        }
    }
    return claims;
}

- (NSArray<OCTGroupContactClaim *> *)linksInGroup:(NSString *)groupChatIdHex
{
    NSMutableArray<OCTGroupContactClaim *> *links = [NSMutableArray array];
    if (groupChatIdHex.length != 64) {
        return links;
    }
    NSString *prefix = [NSString stringWithFormat:@"%@%@|", kOCTGroupContactLinkPrefix, groupChatIdHex.lowercaseString];
    NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:prefix];
    for (NSString *key in rows) {
        OCTGroupContactClaim *link = [OCTGroupContactStore claimFromKey:key value:rows[key] prefix:kOCTGroupContactLinkPrefix];
        if (link.confirmed) {
            [links addObject:link];
        }
    }
    return links;
}

- (void)confirmClaim:(OCTGroupContactClaim *)claim selfKeyHex:(nullable NSString *)selfKeyHex
{
    @synchronized(OCTGroupContactClaimsLock()) {
        [self write:[OCTGroupContactStore fieldsOfClaim:claim confirmed:YES selfKeyHex:selfKeyHex]
             forKey:[OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactLinkPrefix
                                                       member:claim.memberPublicKeyHex
                                                        group:claim.groupChatIdHex]];
        [self.realmManager removeNgcValueForKey:[OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactClaimPrefix
                                                                                   member:claim.memberPublicKeyHex
                                                                                    group:claim.groupChatIdHex]];
    }
}

- (void)dropClaimForMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    if (memberPublicKeyHex.length != 64 || groupChatIdHex.length != 64) {
        return;
    }
    @synchronized(OCTGroupContactClaimsLock()) {
        [self.realmManager removeNgcValueForKey:[OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactClaimPrefix
                                                                                   member:memberPublicKeyHex
                                                                                    group:groupChatIdHex]];
        NSString *linkKey = [OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactLinkPrefix
                                                               member:memberPublicKeyHex
                                                                group:groupChatIdHex];
        NSDictionary *before = [self fieldsForKey:linkKey];
        if (before != nil && ! OCTGroupContactConfirmed(before)) {
            [self.realmManager removeNgcValueForKey:linkKey];
        }
    }
}

/// Writes the link of that member again with `change` made to its fields; nothing when it is no link.
- (void)changeLinkOfMember:(NSString *)memberPublicKeyHex
                   inGroup:(NSString *)groupChatIdHex
                    change:(void (^)(NSMutableDictionary *fields))change
{
    if (memberPublicKeyHex.length != 64 || groupChatIdHex.length != 64) {
        return;
    }
    @synchronized(OCTGroupContactClaimsLock()) {
        NSString *key = [OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactLinkPrefix member:memberPublicKeyHex group:groupChatIdHex];
        NSDictionary *before = [self fieldsForKey:key];
        if (before == nil || ! OCTGroupContactConfirmed(before)) {
            return;
        }
        NSMutableDictionary *fields = [before mutableCopy];
        change(fields);
        if (! [fields isEqualToDictionary:before]) {
            [self write:fields forKey:key];
        }
    }
}

- (void)setAcceptWaits:(BOOL)acceptWaits forMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    [self changeLinkOfMember:memberPublicKeyHex inGroup:groupChatIdHex change:^(NSMutableDictionary *fields) {
        if (acceptWaits) {
            fields[@"w"] = @1;
        }
        else {
            [fields removeObjectForKey:@"w"];
        }
    }];
}

- (void)setSelfKeyHex:(NSString *)selfKeyHex forLinkOfMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    if (selfKeyHex.length != 64) {
        return;
    }
    [self changeLinkOfMember:memberPublicKeyHex inGroup:groupChatIdHex change:^(NSMutableDictionary *fields) {
        fields[@"k"] = selfKeyHex.uppercaseString;
    }];
}

- (void)setAddressHex:(NSString *)addressHex forLinkOfMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
{
    if (! [OCTGroupContactExchange isValidAddressHex:addressHex]) {
        return;
    }
    [self changeLinkOfMember:memberPublicKeyHex inGroup:groupChatIdHex change:^(NSMutableDictionary *fields) {
        NSString *contact = OCTGroupContactString(fields, @"c");
        if ([[addressHex substringToIndex:64] caseInsensitiveCompare:contact] == NSOrderedSame) {
            fields[@"a"] = addressHex.uppercaseString;
        }
    }];
}

- (BOOL)fillAddressHex:(NSString *)addressHex
             ofContact:(NSString *)contactPublicKeyHex
             forMember:(NSString *)memberPublicKeyHex
               inGroup:(NSString *)groupChatIdHex
                filled:(nullable BOOL *)filled
{
    if (filled) {
        *filled = NO;
    }
    if (! [OCTGroupContactExchange isValidAddressHex:addressHex] || contactPublicKeyHex.length != 64
        || [[addressHex substringToIndex:64] caseInsensitiveCompare:contactPublicKeyHex] != NSOrderedSame) {
        return NO;
    }
    @synchronized(OCTGroupContactClaimsLock()) {
        for (NSString *prefix in @[kOCTGroupContactClaimPrefix, kOCTGroupContactLinkPrefix]) {
            NSString *key = [OCTGroupContactStore memberKeyWithPrefix:prefix member:memberPublicKeyHex group:groupChatIdHex];
            NSDictionary *before = [self fieldsForKey:key];
            NSString *contact = OCTGroupContactString(before, @"c");
            if (before == nil || [contact caseInsensitiveCompare:contactPublicKeyHex] != NSOrderedSame) {
                continue;
            }
            if (OCTGroupContactString(before, @"a").length > 0) {
                return NO;
            }
            NSMutableDictionary *fields = [before mutableCopy];
            fields[@"a"] = addressHex.uppercaseString;
            [self write:fields forKey:key];
            if (filled) {
                *filled = YES;
            }
            return [prefix isEqualToString:kOCTGroupContactLinkPrefix] && OCTGroupContactConfirmed(before);
        }
    }
    return NO;
}

- (void)pruneClaimsAt:(NSTimeInterval)now
{
    @synchronized(OCTGroupContactClaimsLock()) {
        NSDictionary<NSString *, NSString *> *claims = [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactClaimPrefix];
        for (NSString *key in claims) {
            OCTGroupContactClaim *claim = [OCTGroupContactStore claimFromKey:key value:claims[key] prefix:kOCTGroupContactClaimPrefix];
            if (claim == nil || (claim.since > 0 && now - claim.since >= kOCTGroupMemberProofClaimLifetime)) {
                [self.realmManager removeNgcValueForKey:key];
            }
        }
    }
    NSDictionary<NSString *, NSString *> *links = [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactLinkPrefix];
    for (NSString *key in links) {
        OCTGroupContactClaim *link = [OCTGroupContactStore claimFromKey:key value:links[key] prefix:kOCTGroupContactLinkPrefix];
        if (link.confirmed && link.acceptWaits && link.since > 0 && now - link.since >= kOCTGroupMemberProofClaimLifetime) {
            [self setAcceptWaits:NO forMember:link.memberPublicKeyHex inGroup:link.groupChatIdHex];
        }
    }
}

- (void)removeClaimsOfContact:(NSString *)contactPublicKeyHex
{
    for (OCTGroupContactClaim *claim in [self claimsOfContact:contactPublicKeyHex]) {
        [self dropClaimForMember:claim.memberPublicKeyHex inGroup:claim.groupChatIdHex];
    }
}

- (void)removeClaimsInGroup:(NSString *)groupChatIdHex
{
    if (groupChatIdHex.length != 64) {
        return;
    }
    @synchronized(OCTGroupContactClaimsLock()) {
        NSString *prefix = [NSString stringWithFormat:@"%@%@|", kOCTGroupContactClaimPrefix, groupChatIdHex.lowercaseString];
        for (NSString *key in [[self.realmManager ngcValuesWithKeyPrefix:prefix] allKeys]) {
            [self.realmManager removeNgcValueForKey:key];
        }
    }
}

+ (nullable NSString *)denialKeyOfMember:(NSString *)memberPublicKeyHex
                                 inGroup:(NSString *)groupChatIdHex
                               byContact:(NSString *)contactPublicKeyHex
{
    if (memberPublicKeyHex.length != 64 || groupChatIdHex.length != 64 || contactPublicKeyHex.length != 64) {
        return nil;
    }
    return [NSString stringWithFormat:@"%@%@|%@|%@", kOCTGroupContactDenialPrefix, groupChatIdHex.lowercaseString,
            memberPublicKeyHex.lowercaseString, contactPublicKeyHex.uppercaseString];
}

- (void)noteDenialOfMember:(NSString *)memberPublicKeyHex
                   inGroup:(NSString *)groupChatIdHex
                 byContact:(NSString *)contactPublicKeyHex
                        at:(NSTimeInterval)now
{
    NSString *key = [OCTGroupContactStore denialKeyOfMember:memberPublicKeyHex inGroup:groupChatIdHex byContact:contactPublicKeyHex];
    if (key != nil) {
        [self.realmManager setNgcValue:[NSString stringWithFormat:@"%.6f", now] forKey:key];
    }
}

- (NSTimeInterval)deniedAgoOfMember:(NSString *)memberPublicKeyHex
                            inGroup:(NSString *)groupChatIdHex
                          byContact:(NSString *)contactPublicKeyHex
                                 at:(NSTimeInterval)now
{
    NSString *key = [OCTGroupContactStore denialKeyOfMember:memberPublicKeyHex inGroup:groupChatIdHex byContact:contactPublicKeyHex];
    NSString *value = key != nil ? [self.realmManager ngcValueForKey:key] : nil;
    if (value.length == 0) {
        return -1;
    }
    return MAX(0, now - value.doubleValue);
}

- (void)saveMemberName:(NSString *)memberName forContact:(NSString *)contactPublicKeyHex
{
    if (memberName.length == 0 || contactPublicKeyHex.length != 64) {
        return;
    }
    [self.realmManager setNgcValue:memberName forKey:[OCTGroupContactStore contactKeyWithPrefix:kOCTGroupContactNamePrefix contact:contactPublicKeyHex]];
}

- (nullable NSString *)memberNameForContact:(NSString *)contactPublicKeyHex
{
    if (contactPublicKeyHex.length != 64) {
        return nil;
    }
    NSString *name = [self.realmManager ngcValueForKey:[OCTGroupContactStore contactKeyWithPrefix:kOCTGroupContactNamePrefix contact:contactPublicKeyHex]];
    return name.length > 0 ? name : nil;
}

@end
