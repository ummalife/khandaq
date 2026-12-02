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

@implementation OCTGroupContactPendingOffer

- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting
{
    self = [super init];
    if (self) {
        _groupChatIdHex = [groupChatIdHex.lowercaseString copy];
        _memberPublicKeyHex = [memberPublicKeyHex.lowercaseString copy];
        _memberName = [memberName copy];
        _nonceHex = [nonceHex.lowercaseString copy];
        _sentAt = sentAt;
        _waiting = waiting;
    }
    return self;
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
    OCTGroupContactPendingOffer *offer = [[OCTGroupContactPendingOffer alloc] initWithGroupChatIdHex:OCTGroupContactString(fields, @"g")
                                                                                  memberPublicKeyHex:OCTGroupContactString(fields, @"k")
                                                                                          memberName:OCTGroupContactString(fields, @"n")
                                                                                            nonceHex:OCTGroupContactString(fields, @"o")
                                                                                              sentAt:OCTGroupContactTime(fields, @"t")
                                                                                             waiting:OCTGroupContactTime(fields, @"w") > 0];
    if (offer.groupChatIdHex.length != 64 || offer.memberPublicKeyHex.length != 64 || offer.nonceHex.length != 16) {
        return nil;
    }
    return offer;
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
    NSString *key = [OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactOutPrefix
                                                       member:offer.memberPublicKeyHex
                                                        group:offer.groupChatIdHex];
    @synchronized(OCTGroupContactPendingOffersLock()) {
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
    [self write:fields forKey:key];
}

- (nullable OCTGroupContactPendingOffer *)takePendingOfferToMember:(NSString *)memberPublicKeyHex
                                                           inGroup:(NSString *)groupChatIdHex
                                                          nonceHex:(NSString *)nonceHex
                                                                at:(NSTimeInterval)now
{
    NSString *member = memberPublicKeyHex.lowercaseString;
    NSString *group = groupChatIdHex.lowercaseString;
    NSString *key = [OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactOutPrefix member:member group:group];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[self fieldsForKey:key]];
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
        NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:kOCTGroupContactOutPrefix];
        for (NSString *key in rows) {
            OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[OCTGroupContactStore fieldsFromValue:rows[key]]];
            if (offer == nil || offer.waiting || ! [offer.nonceHex isEqualToString:wanted]) {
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
        [self.realmManager removeNgcValueForKey:[OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactOutPrefix
                                                                                   member:memberPublicKeyHex
                                                                                    group:groupChatIdHex]];
    }
}

- (nullable OCTGroupContactPendingOffer *)pendingOfferToMember:(NSString *)memberPublicKeyHex
                                                       inGroup:(NSString *)groupChatIdHex
                                                            at:(NSTimeInterval)now
{
    NSString *key = [OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactOutPrefix member:memberPublicKeyHex group:groupChatIdHex];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[self fieldsForKey:key]];
        if (offer != nil && ! [OCTGroupContactStore isAlive:offer at:now]) {
            [self.realmManager removeNgcValueForKey:key];
            return nil;
        }
        return offer;
    }
}

- (NSArray<OCTGroupContactPendingOffer *> *)pendingOffersInGroup:(NSString *)groupChatIdHex at:(NSTimeInterval)now
{
    NSString *prefix = [NSString stringWithFormat:@"%@%@|", kOCTGroupContactOutPrefix, groupChatIdHex.lowercaseString];
    NSMutableArray<OCTGroupContactPendingOffer *> *offers = [NSMutableArray array];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:prefix];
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
    NSString *key = [OCTGroupContactStore memberKeyWithPrefix:kOCTGroupContactOutPrefix member:memberPublicKeyHex group:groupChatIdHex];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[self fieldsForKey:key]];
        if (offer == nil || ! offer.waiting || ! [offer.nonceHex isEqualToString:nonceHex.lowercaseString]) {
            return NO;
        }
        [self writePendingOffer:[[OCTGroupContactPendingOffer alloc] initWithGroupChatIdHex:offer.groupChatIdHex
                                                                         memberPublicKeyHex:offer.memberPublicKeyHex
                                                                                 memberName:offer.memberName
                                                                                   nonceHex:offer.nonceHex
                                                                                     sentAt:sentAt
                                                                                    waiting:NO]
                         forKey:key];
        return YES;
    }
}

- (void)removeWaitingOffersInGroup:(NSString *)groupChatIdHex
{
    NSString *prefix = [NSString stringWithFormat:@"%@%@|", kOCTGroupContactOutPrefix, groupChatIdHex.lowercaseString];
    @synchronized(OCTGroupContactPendingOffersLock()) {
        NSDictionary<NSString *, NSString *> *rows = [self.realmManager ngcValuesWithKeyPrefix:prefix];
        for (NSString *key in rows) {
            OCTGroupContactPendingOffer *offer = [OCTGroupContactStore pendingOfferFromFields:[OCTGroupContactStore fieldsFromValue:rows[key]]];
            if (offer.waiting) {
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
    if (contact.length != 64) {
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
        // As linkForMember:inGroup: reads a row.
        NSString *contact = OCTGroupContactString([OCTGroupContactStore fieldsFromValue:rows[key]], @"c");
        if (member.length == 64 && contact.length == 64) {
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
        NSString *contact = OCTGroupContactString([OCTGroupContactStore fieldsFromValue:rows[key]], @"c");
        if (contact.length != 64 || [contact caseInsensitiveCompare:contactPublicKeyHex] != NSOrderedSame) {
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
