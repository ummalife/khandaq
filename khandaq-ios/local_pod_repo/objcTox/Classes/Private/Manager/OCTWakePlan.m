// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTWakePlan.h"

#import <CommonCrypto/CommonHMAC.h>

static NSString *const kWakeRelay = @"https://push.khandaq.org";
static NSString *const kTokenPrefix = @"https://push.khandaq.org/toxfcm/fcm.php?";
static NSString *const kRoutePrefix = @"https://push.khandaq.org/wake?";
static const NSUInteger kMaxBytes = 1372;
static const int64_t kSecond = 1000;
static const int64_t kMinute = 60 * kSecond;
static const int64_t kHour = 60 * kMinute;
static const int64_t kDay = 24 * kHour;
static const int64_t kSlotsMs[] = {
    0, 45 * kSecond, 2 * kMinute, 5 * kMinute, 12 * kMinute, 30 * kMinute, kHour, 2 * kHour, 4 * kHour, 6 * kHour,
};
static const NSInteger kSlotCount = sizeof(kSlotsMs) / sizeof(kSlotsMs[0]);
static const int64_t kCoalesceMs = 45 * kSecond;
static const int64_t kRetryMs = 60 * kSecond;
static const int64_t kBackoffFirstMs = kMinute;
static const int64_t kBackoffMaxMs = 2 * kHour;
static const int64_t kAddressDays = 180;
static const int64_t kCallTtlSeconds = 3600;

@interface OCTWakeAddress ()

- (instancetype)initWithKind:(OCTWakeAddressKind)kind identifier:(NSString *)identifier capability:(NSString *)capability;

@end

@implementation OCTWakeAddress

- (instancetype)initWithKind:(OCTWakeAddressKind)kind identifier:(NSString *)identifier capability:(NSString *)capability
{
    self = [super init];
    if (self) {
        _kind = kind;
        _identifier = [identifier copy];
        _capability = [capability copy];
    }
    return self;
}

- (NSString *)description
{
    // Never the route id, the token or the capability (the logs take descriptions).
    return self.kind == OCTWakeAddressKindRoute ? @"<OCTWakeAddress route>" : @"<OCTWakeAddress token>";
}

@end

/// Every character of `text` in `allowed`, and `text` from `least` to `most` characters long.
static BOOL OCTWakeAll(NSString *text, NSCharacterSet *allowed, NSUInteger least, NSUInteger most)
{
    if (text.length < least || text.length > most) {
        return NO;
    }
    return [text rangeOfCharacterFromSet:[allowed invertedSet]].location == NSNotFound;
}

static NSCharacterSet *OCTWakeCharacters(NSString *extra)
{
    NSMutableCharacterSet *set = [NSMutableCharacterSet characterSetWithCharactersInString:
                                  @"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"];
    [set addCharactersInString:extra];
    return set;
}

/// %XX of two hex digits each, as the relay's query parser reads them; anything else after a % refuses (nil), and so
/// do bytes that are not UTF-8.
static NSString *OCTWakePercentDecoded(NSString *value)
{
    NSMutableData *out = [NSMutableData data];
    NSUInteger at = 0;
    while (at < value.length) {
        unichar c = [value characterAtIndex:at];
        if (c == '%') {
            if (at + 3 > value.length) {
                return nil;
            }
            NSString *pair = [value substringWithRange:NSMakeRange(at + 1, 2)];
            if (! OCTWakeAll(pair, [NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdefABCDEF"], 2, 2)) {
                return nil;
            }
            unsigned int byte = 0;
            [[NSScanner scannerWithString:pair] scanHexInt:&byte];
            uint8_t one = (uint8_t)byte;
            [out appendBytes:&one length:1];
            at += 3;
        }
        else {
            // The address is ASCII by A2.
            uint8_t one = (uint8_t)c;
            [out appendBytes:&one length:1];
            at += 1;
        }
    }
    return [[NSString alloc] initWithData:out encoding:NSUTF8StringEncoding];
}

/// A JSON string of `text`, as Python's json.dumps writes one (ASCII, \uXXXX past it and for control characters).
static NSString *OCTWakeJSONString(NSString *text)
{
    NSMutableString *out = [NSMutableString stringWithString:@"\""];
    for (NSUInteger index = 0; index < text.length; index++) {
        unichar c = [text characterAtIndex:index];
        switch (c) {
            case '"':
                [out appendString:@"\\\""];
                break;
            case '\\':
                [out appendString:@"\\\\"];
                break;
            case '\n':
                [out appendString:@"\\n"];
                break;
            case '\r':
                [out appendString:@"\\r"];
                break;
            case '\t':
                [out appendString:@"\\t"];
                break;
            case '\b':
                [out appendString:@"\\b"];
                break;
            case '\f':
                [out appendString:@"\\f"];
                break;
            default:
                if (c < 0x20 || c > 0x7E) {
                    [out appendFormat:@"\\u%04x", c];
                }
                else {
                    [out appendFormat:@"%C", c];
                }
        }
    }
    [out appendString:@"\""];
    return out;
}

@implementation OCTWakeRules

+ (NSArray<NSNumber *> *)slotsMs
{
    NSMutableArray<NSNumber *> *slots = [NSMutableArray array];
    for (NSInteger index = 0; index < kSlotCount; index++) {
        [slots addObject:@(kSlotsMs[index])];
    }
    return slots;
}

+ (int64_t)coalesceMs
{
    return kCoalesceMs;
}

+ (int64_t)retryMs
{
    return kRetryMs;
}

+ (int64_t)backoffFirstMs
{
    return kBackoffFirstMs;
}

+ (int64_t)backoffMaxMs
{
    return kBackoffMaxMs;
}

+ (int64_t)addressDays
{
    return kAddressDays;
}

+ (int64_t)callTtlSeconds
{
    return kCallTtlSeconds;
}

+ (NSUInteger)maxBytes
{
    return kMaxBytes;
}

+ (NSString *)wakeURL
{
    return [kWakeRelay stringByAppendingString:@"/wake"];
}

+ (nullable OCTWakeAddress *)addressFromText:(nullable NSString *)text refusal:(NSString *_Nullable *_Nullable)refusal
{
    NSData *bytes = [text dataUsingEncoding:NSUTF8StringEncoding];
    if (bytes == nil) {
        if (refusal) {
            *refusal = @"utf8";
        }
        return nil;
    }
    return [self addressFromBytes:bytes refusal:refusal];
}

+ (nullable OCTWakeAddress *)addressFromBytes:(nullable NSData *)bytes refusal:(NSString *_Nullable *_Nullable)refusal
{
    NSString *why = nil;
    OCTWakeAddress *address = [self readBytes:bytes why:&why];
    if (refusal) {
        *refusal = why;
    }
    return address;
}

+ (nullable OCTWakeAddress *)readBytes:(nullable NSData *)bytes why:(NSString **)why
{
    // A1.
    if (bytes.length == 0 || bytes.length > kMaxBytes) {
        *why = @"size";
        return nil;
    }
    NSString *text = [[NSString alloc] initWithData:bytes encoding:NSUTF8StringEncoding];
    if (text == nil) {
        *why = @"utf8";
        return nil;
    }
    // A2.
    NSMutableCharacterSet *printable = [NSMutableCharacterSet characterSetWithRange:NSMakeRange(0x21, 0x7E - 0x21 + 1)];
    [printable removeCharactersInString:@"@\\#"];
    if ([text rangeOfCharacterFromSet:[printable invertedSet]].location != NSNotFound) {
        *why = @"character";
        return nil;
    }
    // A3.
    OCTWakeAddressKind kind;
    if ([text hasPrefix:kTokenPrefix]) {
        kind = OCTWakeAddressKindToken;
    }
    else if ([text hasPrefix:kRoutePrefix]) {
        kind = OCTWakeAddressKindRoute;
    }
    else {
        *why = @"prefix";
        return nil;
    }
    // A4.
    NSString *query = [text substringFromIndex:[text rangeOfString:@"?"].location + 1];
    NSMutableDictionary<NSString *, NSString *> *pairs = [NSMutableDictionary dictionary];
    for (NSString *pair in [query componentsSeparatedByString:@"&"]) {
        NSRange equals = [pair rangeOfString:@"="];
        if (equals.location == NSNotFound || equals.location == 0) {
            *why = @"query";
            return nil;
        }
        NSString *name = [pair substringToIndex:equals.location];
        if (pairs[name] != nil) {
            *why = @"twice";
            return nil;
        }
        pairs[name] = [pair substringFromIndex:equals.location + 1];
    }
    if (kind == OCTWakeAddressKindToken && (pairs[@"id"] == nil || pairs[@"r"] != nil)) {
        *why = @"shape";
        return nil;
    }
    if (kind == OCTWakeAddressKindRoute && (pairs[@"r"] == nil || pairs[@"id"] != nil)) {
        *why = @"shape";
        return nil;
    }
    // A5.
    NSString *identifier;
    if (kind == OCTWakeAddressKindRoute) {
        identifier = pairs[@"r"];
        if (! OCTWakeAll(identifier, [NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdef"], 32, 32)) {
            *why = @"route";
            return nil;
        }
    }
    else {
        identifier = OCTWakePercentDecoded(pairs[@"id"]);
        if (identifier == nil || ! OCTWakeAll(identifier, OCTWakeCharacters(@"_-:."), 10, 4096)) {
            *why = @"token";
            return nil;
        }
    }
    // A6; A7: every other pair is ignored.
    NSString *capability = pairs[@"cap"];
    if (capability != nil && ! OCTWakeAll(capability, OCTWakeCharacters(@"_-"), 16, 256)) {
        *why = @"cap";
        return nil;
    }
    return [[OCTWakeAddress alloc] initWithKind:kind identifier:identifier capability:capability ?: @""];
}

+ (NSData *)bodyForAddress:(OCTWakeAddress *)address sender:(NSString *)sender
{
    NSMutableString *body = [NSMutableString stringWithString:
                             (address.kind == OCTWakeAddressKindRoute) ? @"{\"r\":" : @"{\"token\":"];
    [body appendString:OCTWakeJSONString(address.identifier)];
    [body appendString:@",\"sender\":"];
    [body appendString:OCTWakeJSONString(sender)];
    if (address.capability.length > 0) {
        [body appendString:@",\"cap\":"];
        [body appendString:OCTWakeJSONString(address.capability)];
    }
    [body appendString:@"}"];
    return [body dataUsingEncoding:NSUTF8StringEncoding];
}

+ (NSString *)preimageForAddress:(OCTWakeAddress *)address sender:(NSString *)sender timestamp:(int64_t)timestamp
{
    return [NSString stringWithFormat:@"%@\n%@\n%lld", address.identifier, sender, (long long)timestamp];
}

+ (NSString *)signatureWithSecret:(NSString *)secret
                          address:(OCTWakeAddress *)address
                           sender:(NSString *)sender
                        timestamp:(int64_t)timestamp
{
    NSData *key = [secret dataUsingEncoding:NSUTF8StringEncoding];
    NSData *message = [[self preimageForAddress:address sender:sender timestamp:timestamp] dataUsingEncoding:NSUTF8StringEncoding];
    unsigned char digest[CC_SHA256_DIGEST_LENGTH];
    CCHmac(kCCHmacAlgSHA256, key.bytes, key.length, message.bytes, message.length, digest);
    NSMutableString *hex = [NSMutableString stringWithCapacity:CC_SHA256_DIGEST_LENGTH * 2];
    for (int index = 0; index < CC_SHA256_DIGEST_LENGTH; index++) {
        [hex appendFormat:@"%02x", digest[index]];
    }
    return hex;
}

+ (OCTWakeMeaning)meaningOfStatus:(NSInteger)status
{
    if (status >= 200 && status <= 299) {
        return OCTWakeMeaningThrough;
    }
    if (status == 429) {
        return OCTWakeMeaningAddressBackoff;
    }
    if (status == 401 || status == 403) {
        return OCTWakeMeaningProfileBackoff;
    }
    if (status == 400 || status == 404 || status == 410) {
        return OCTWakeMeaningDead;
    }
    if (status < 0) {
        return OCTWakeMeaningNone;
    }
    return OCTWakeMeaningUsed;
}

+ (NSString *)nameOfMeaning:(OCTWakeMeaning)meaning
{
    switch (meaning) {
        case OCTWakeMeaningThrough:
            return @"through";
        case OCTWakeMeaningAddressBackoff:
            return @"address_backoff";
        case OCTWakeMeaningProfileBackoff:
            return @"profile_backoff";
        case OCTWakeMeaningDead:
            return @"dead";
        case OCTWakeMeaningUsed:
            return @"used";
        case OCTWakeMeaningNone:
            return @"none";
    }
    return @"none";
}

+ (int64_t)backoffMsForStrikes:(NSInteger)strikes
{
    NSInteger shift = MIN(MAX(strikes, (NSInteger)1) - 1, (NSInteger)20);
    return MIN(kBackoffFirstMs << shift, kBackoffMaxMs);
}

+ (int64_t)missMsForMisses:(NSInteger)misses
{
    NSInteger shift = MIN(MAX(misses, (NSInteger)1) - 1, (NSInteger)20);
    return MIN(kRetryMs << shift, kBackoffMaxMs);
}

+ (NSInteger)slotToSendFromNewest:(int64_t)newest now:(int64_t)now nextSlot:(NSInteger)nextSlot
{
    if (nextSlot >= kSlotCount) {
        return -1;
    }
    int64_t age = now - newest;
    if (age < kSlotsMs[nextSlot]) {
        return -1;
    }
    NSInteger slot = nextSlot;
    while (slot + 1 < kSlotCount && age >= kSlotsMs[slot + 1]) {
        slot += 1;
    }
    return slot;
}

@end

/// What the plan knows of one contact: the facts, then the schedule, in memory only (W9).
@interface OCTWakeContact : NSObject

@property (nonatomic, assign) BOOL online;
@property (nonatomic, assign) int64_t waiting;
@property (nonatomic, assign) int64_t call;
/// When the address came, 0 for none.
@property (nonatomic, assign) int64_t addressAt;
@property (nonatomic, assign) BOOL dead;

@property (nonatomic, assign) int64_t newest;
@property (nonatomic, assign) NSInteger nextSlot;
@property (nonatomic, assign) BOOL hasThrough;
@property (nonatomic, assign) int64_t lastThrough;
// The address's waits (W7): a new message does not end them; an answer, a new packet 181 or a start does.
@property (nonatomic, assign) NSInteger strikes;
@property (nonatomic, assign) int64_t blockedUntil;
/// No answer, in a row.
@property (nonatomic, assign) NSInteger misses;
@property (nonatomic, assign) int64_t retryAt;

/// W8: a wake of the contact is in flight, for `pendingSlot` (-1: outside the plan) of the episode of `pendingNewest`.
@property (nonatomic, assign) BOOL inFlight;
@property (nonatomic, assign) NSInteger pendingSlot;
@property (nonatomic, assign) int64_t pendingNewest;

@end

@implementation OCTWakeContact

- (void)forgetSchedule
{
    self.newest = 0;
    self.nextSlot = 0;
    self.hasThrough = NO;
    self.lastThrough = 0;
    self.strikes = 0;
    self.blockedUntil = 0;
    self.misses = 0;
    self.retryAt = 0;
    self.inFlight = NO;
}

@end

@interface OCTWakePlan ()

@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTWakeContact *> *people;
@property (nonatomic, assign) NSInteger authStrikes;
@property (nonatomic, assign) int64_t authUntil;

@end

@implementation OCTWakePlan

- (instancetype)init
{
    self = [super init];
    if (self) {
        _people = [NSMutableDictionary dictionary];
    }
    return self;
}

- (OCTWakeContact *)contact:(NSString *)key
{
    OCTWakeContact *contact = self.people[key];
    if (contact == nil) {
        contact = [OCTWakeContact new];
        self.people[key] = contact;
    }
    return contact;
}

- (void)setContact:(NSString *)key online:(BOOL)online
{
    [self contact:key].online = online;
}

- (void)setContact:(NSString *)key waitingSince:(int64_t)ms
{
    [self contact:key].waiting = ms;
}

- (void)setContact:(NSString *)key callSince:(int64_t)ms
{
    [self contact:key].call = ms;
}

- (void)setContact:(NSString *)key addressCameAt:(int64_t)ms
{
    OCTWakeContact *contact = [self contact:key];
    contact.addressAt = ms;
    contact.dead = NO;
    contact.strikes = 0;
    contact.blockedUntil = 0;
    contact.misses = 0;
    contact.retryAt = 0;
}

- (void)setContact:(NSString *)key addressAt:(int64_t)ms dead:(BOOL)dead
{
    OCTWakeContact *contact = [self contact:key];
    contact.addressAt = ms;
    contact.dead = dead;
}

- (void)removeContact:(NSString *)key
{
    [self.people removeObjectForKey:key];
}

- (void)restart
{
    for (OCTWakeContact *contact in self.people.allValues) {
        [contact forgetSchedule];
    }
    self.authStrikes = 0;
    self.authUntil = 0;
    self.nodeOnline = NO;
}

- (NSArray<NSString *> *)contacts
{
    return [self.people.allKeys sortedArrayUsingSelector:@selector(compare:)];
}

- (BOOL)usable:(OCTWakeContact *)contact at:(int64_t)now
{
    return contact.addressAt != 0 && ! contact.dead && now - contact.addressAt < kAddressDays * kDay;
}

- (BOOL)canWakeContact:(NSString *)key at:(int64_t)now
{
    OCTWakeContact *contact = self.people[key];
    return contact != nil && [self usable:contact at:now];
}

- (BOOL)isDeadContact:(NSString *)key
{
    return self.people[key].dead;
}

/// The newest thing that waits for them, or 0 when the schedule ends (W6); a newer one starts the slots again (W4).
- (int64_t)openEpisode:(OCTWakeContact *)contact
{
    int64_t newest = MAX(contact.waiting, contact.call);
    if (contact.online || newest == 0) {
        contact.newest = 0;
        contact.nextSlot = 0;
        return 0;
    }
    if (newest > contact.newest) {
        contact.newest = newest;
        contact.nextSlot = 0;
    }
    return newest;
}

- (nullable NSString *)nextDueAt:(int64_t)now
{
    for (NSString *key in [self contacts]) {
        OCTWakeContact *contact = self.people[key];
        if (contact.inFlight) {
            continue;
        }
        if ([self openEpisode:contact] == 0 || ! self.nodeOnline || ! [self usable:contact at:now]) {
            continue;
        }
        if (now < self.authUntil || now < contact.blockedUntil || now < contact.retryAt) {
            continue;
        }
        NSInteger slot = [OCTWakeRules slotToSendFromNewest:contact.newest now:now nextSlot:contact.nextSlot];
        if (slot < 0) {
            continue;
        }
        // W5: the relay would coalesce it.
        if (contact.hasThrough && now - contact.lastThrough < kCoalesceMs) {
            contact.nextSlot = slot + 1;
            continue;
        }
        contact.inFlight = YES;
        contact.pendingSlot = slot;
        contact.pendingNewest = contact.newest;
        return key;
    }
    return nil;
}

- (void)answer:(OCTWakeMeaning)meaning forContact:(NSString *)key at:(int64_t)now
{
    OCTWakeContact *contact = self.people[key];
    if (contact == nil || ! contact.inFlight) {
        return;
    }
    contact.inFlight = NO;
    // A slot of an episode that ended or began again meanwhile moves nothing of the new one.
    BOOL sameEpisode = (contact.pendingSlot >= 0 && contact.newest == contact.pendingNewest);
    if (meaning != OCTWakeMeaningNone) {
        // An answer: the relay is there, the waits of no answer end.
        contact.misses = 0;
        contact.retryAt = 0;
    }
    switch (meaning) {
        case OCTWakeMeaningThrough:
            if (sameEpisode) {
                contact.nextSlot = contact.pendingSlot + 1;
            }
            contact.hasThrough = YES;
            contact.lastThrough = now;
            contact.strikes = 0;
            self.authStrikes = 0;
            break;
        case OCTWakeMeaningUsed:
            if (sameEpisode) {
                contact.nextSlot = contact.pendingSlot + 1;
            }
            break;
        case OCTWakeMeaningAddressBackoff:
            contact.strikes += 1;
            contact.blockedUntil = now + [OCTWakeRules backoffMsForStrikes:contact.strikes];
            break;
        case OCTWakeMeaningProfileBackoff:
            self.authStrikes += 1;
            self.authUntil = now + [OCTWakeRules backoffMsForStrikes:self.authStrikes];
            break;
        case OCTWakeMeaningDead:
            contact.dead = YES;
            break;
        case OCTWakeMeaningNone:
            // The address's, as 429's: it holds a wake outside the plan and a new message too.
            contact.misses += 1;
            contact.retryAt = now + [OCTWakeRules missMsForMisses:contact.misses];
            break;
    }
}

- (BOOL)mayWakeOutsideThePlan:(NSString *)key at:(int64_t)now
{
    OCTWakeContact *contact = self.people[key];
    return contact != nil && ! contact.inFlight && self.nodeOnline && [self usable:contact at:now]
           && now >= self.authUntil && now >= contact.blockedUntil && now >= contact.retryAt;
}

- (void)beginWakeOutsideThePlan:(NSString *)key
{
    OCTWakeContact *contact = self.people[key];
    contact.inFlight = YES;
    contact.pendingSlot = -1;
    contact.pendingNewest = contact.newest;
}

- (void)answerOutsideThePlan:(OCTWakeMeaning)meaning forContact:(NSString *)key at:(int64_t)now
{
    [self answer:meaning forContact:key at:now];
}

- (nullable NSNumber *)nextCheckAfter:(int64_t)now
{
    NSNumber *best = nil;
    for (OCTWakeContact *contact in self.people.allValues) {
        if (contact.inFlight || contact.online || MAX(contact.waiting, contact.call) == 0 || ! self.nodeOnline
            || ! [self usable:contact at:now]) {
            continue;
        }
        if (contact.newest == 0 || contact.nextSlot >= kSlotCount) {
            continue;
        }
        int64_t at = MAX(MAX(contact.newest + kSlotsMs[contact.nextSlot], contact.retryAt),
                         MAX(contact.blockedUntil, self.authUntil));
        at = MAX(at, now + 1);
        if (best == nil || at < best.longLongValue) {
            best = @(at);
        }
    }
    return best;
}

@end
